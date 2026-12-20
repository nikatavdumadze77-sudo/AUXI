package com.auxi.app.discovery

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.wifi.WpsInfo
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pDeviceList
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.net.wifi.p2p.nsd.WifiP2pDnsSdServiceInfo
import android.net.wifi.p2p.nsd.WifiP2pDnsSdServiceRequest
import android.os.Build
import android.os.Looper
import android.os.ParcelUuid
import android.provider.Settings
import android.util.Log
import com.auxi.app.AuxiPeer
import com.auxi.app.PeerConnectionState
import com.auxi.app.diagnostics.AuxiDiagnostics
import com.auxi.app.nfc.AuxiNfcPayload
import com.auxi.app.transfer.PeerKeyMaterial
import java.util.Base64
import java.util.UUID

/**
 * Foreground BLE + Wi-Fi Direct discovery and group formation.
 * - BLE advertises peerId + displayName and hosts a lightweight GATT server to exchange P2P group credentials.
 * - On Android 10+ (API 29+), Receiver hosts a Wi-Fi Direct group (createGroup) and Sender joins directly
 *   via WifiP2pConfig.Builder(networkName, passphrase) obtained from NFC or BLE GATT.
 * - Also maintains DNS-SD / raw P2P peer discovery as a compatibility fallback.
 */
class PeerDiscovery(context: Context, private val listener: Listener) {
    interface Listener {
        fun onDiscoveryState(message: String, receiverReady: Boolean, error: String? = null)
        fun onPeersChanged(peers: List<AuxiPeer>)
        fun onConnectionInfo(info: WifiP2pInfo, remotePeerId: String?, remoteKeyFingerprint: String?, remoteDisplayName: String?)
        fun onWifiDirectEnabled(enabled: Boolean)
        fun onGroupCredentialsReady(ssid: String, passphrase: String) = Unit
        fun onReceiverGroupReadinessChanged(ready: Boolean) = Unit
    }

    private val app = context.applicationContext
    private val identityPreferences = app.getSharedPreferences("auxi_identity", Context.MODE_PRIVATE)
    private val bluetoothManager: BluetoothManager? = app.getSystemService(BluetoothManager::class.java)
    private val bluetoothAdapter: BluetoothAdapter? = bluetoothManager?.adapter
    private val wifiManager = app.getSystemService(WifiP2pManager::class.java)
    private val serviceUuid = UUID.fromString("94de42f0-4a31-4d20-9b64-1f7778552a01")
    private val gattCredUuid = UUID.fromString("94de42f0-4a31-4d20-9b64-1f7778552a02")
    private val parcelUuid = ParcelUuid(serviceUuid)

    private val localId = identityPreferences.getString(KEY_DEVICE_ID, null)?.takeIf { it.matches(Regex("[0-9a-f]{16}")) }
        ?: UUID.randomUUID().toString().replace("-", "").take(16).lowercase().also { id ->
            identityPreferences.edit().putString(KEY_DEVICE_ID, id).apply()
        }
    private val defaultDisplayName = "auxi-${localId.takeLast(3).lowercase()}"
    @Volatile private var localDisplayName = sanitizeDisplayName(
        identityPreferences.getString(KEY_DISPLAY_NAME, null)
            ?.takeIf { it.isNotBlank() && it != "AUXI" && it != "nika" }
            ?: defaultDisplayName.also { identityPreferences.edit().putString(KEY_DISPLAY_NAME, it).apply() }
    )
    private val localKeyMaterial = PeerKeyMaterial.generate()

    private val seenBle = mutableMapOf<String, SeenBle>()
    private val seenWifi = mutableMapOf<String, SeenWifi>()
    private val seenRawP2pDevices = mutableMapOf<String, WifiP2pDevice>()
    private var pendingConnectPeer: AuxiPeer? = null
    private var connectRetryCount = 0

    private var channel: WifiP2pManager.Channel? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private var scanner: BluetoothLeScanner? = null
    private var gattServer: BluetoothGattServer? = null
    private var activeClientGatt: BluetoothGatt? = null
    private var localService: WifiP2pDnsSdServiceInfo? = null
    private var serviceRequest: WifiP2pDnsSdServiceRequest? = null
    private var scanning = false
    private var advertising = false
    private var wifiServiceReady = false
    private var wifiServiceScanning = false
    private var lastPublishedPeersSig: List<List<Any?>> = emptyList()
    private var receiverRegistered = false
    private var started = false
    private var connected = false
    private var connecting = false
    private var activePeerId: String? = null
    private var localWifiAddress: String? = null
    private var localWifiDeviceName: String? = null
    @Volatile private var localGroupSsid: String? = null
    @Volatile private var localGroupPassphrase: String? = null
    @Volatile private var receiverModeDesired = false
    @Volatile private var groupHasClients = false
    private val receiverReadiness = ReceiverGroupReadiness()
    val isReceiverGroupReady: Boolean get() = receiverReadiness.ready
    private var createGroupRetries = 0
    private var gattPauseScan = false
    private var connectionNotified = false
    @Volatile private var connectAttemptId = 0L
    private var lastFailure: Pair<String, String>? = null
    private val mainHandler = android.os.Handler(Looper.getMainLooper())

    private val refreshRunnable = object : Runnable {
        override fun run() {
            if (started && !connecting && !connected) {
                refreshWifiDiscovery()
                mainHandler.postDelayed(this, WIFI_REFRESH_INTERVAL_MS)
            }
        }
    }

    private data class SeenBle(val rssi: Int, val seenAt: Long, val displayName: String?, val device: BluetoothDevice)
    private data class SeenWifi(val device: WifiP2pDevice, val keyFingerprint: String, val displayName: String)

    private val p2pChannelListener: WifiP2pManager.ChannelListener = object : WifiP2pManager.ChannelListener {
        override fun onChannelDisconnected() {
            invalidateReceiverReadiness()
            Log.w(TAG, "WifiP2p channel disconnected; reinitializing")
            reportFailure("Wi-Fi Direct was interrupted. Reopen discovery to try again.", "channel_lost")
            channel = wifiManager?.initialize(app, Looper.getMainLooper(), this)
            if (started && receiverModeDesired) {
                mainHandler.post { if (started && receiverModeDesired) ensureReceiverGroupReady() }
            }
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val payload = result.scanRecord?.getServiceData(parcelUuid) ?: return
            if (payload.size < 9 || payload[0].toInt() != 1) return
            val id = payload.drop(1).take(8).joinToString("") { "%02x".format(it) }
            if (!id.matches(Regex("[0-9a-f]{16}")) || id == localId) return
            val mfgBytes = result.scanRecord?.getManufacturerSpecificData(BLE_MANUFACTURER_ID)
            val bleName = mfgBytes?.let {
                try { sanitizeDisplayName(String(it, Charsets.UTF_8)) } catch (_: Exception) { null }
            }
            val isNew = !seenBle.containsKey(id)
            val existingName = seenBle[id]?.displayName
            seenBle[id] = SeenBle(result.rssi, System.currentTimeMillis(), bleName ?: existingName, result.device)
            if (isNew) {
                AuxiDiagnostics.record(
                    AuxiDiagnostics.Component.BLE,
                    "BLE_PEER_DISCOVERED",
                    "peer=$id name=${bleName ?: existingName ?: "unknown"} rssi=${result.rssi}"
                )
            }
            if (lastFailure?.second?.startsWith("ble_") == true) {
                lastFailure = null
                publishStatus()
            }
            publishPeers()
        }

        override fun onScanFailed(errorCode: Int) {
            scanning = false
            Log.w(TAG, "BLE scan failed: code=$errorCode")
            AuxiDiagnostics.recordError(AuxiDiagnostics.Component.BLE, "BLE_SCAN_FAILED", "code=$errorCode")
            if (errorCode == SCAN_FAILED_ALREADY_STARTED) {
                scanning = true
                return
            }
            val explanation = when (errorCode) {
                SCAN_FAILED_APPLICATION_REGISTRATION_FAILED -> "Android could not register the Bluetooth scan."
                SCAN_FAILED_INTERNAL_ERROR -> "Bluetooth discovery encountered a system error."
                SCAN_FAILED_FEATURE_UNSUPPORTED -> "This phone does not support the required BLE scan mode."
                else -> "Bluetooth discovery could not start (code $errorCode)."
            }
            if (!wifiServiceReady) {
                reportFailure(explanation, "ble_scan_$errorCode")
            }
        }
    }

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
            advertising = true
            Log.i(TAG, "BLE advertising started")
            AuxiDiagnostics.record(AuxiDiagnostics.Component.BLE, "BLE_ADVERTISE_STARTED")
            if (lastFailure?.second?.startsWith("ble_") == true) {
                lastFailure = null
            }
            publishStatus()
        }

        override fun onStartFailure(errorCode: Int) {
            advertising = false
            Log.w(TAG, "BLE advertising failed: code=$errorCode")
            AuxiDiagnostics.recordError(AuxiDiagnostics.Component.BLE, "BLE_ADVERTISE_FAILED", "code=$errorCode")
            if (!wifiServiceReady) {
                reportFailure("AUXI could not make this phone discoverable over Bluetooth.", "ble_advertise_$errorCode")
            }
        }
    }

    private val gattServerCallback = object : BluetoothGattServerCallback() {
        override fun onCharacteristicReadRequest(
            device: BluetoothDevice,
            requestId: Int,
            offset: Int,
            characteristic: BluetoothGattCharacteristic
        ) {
            if (characteristic.uuid != gattCredUuid) {
                try { gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_FAILURE, offset, null) } catch (_: SecurityException) { }
                return
            }
            val payloadBytes = AuxiNfcPayload(
                peerId = localId,
                keyFingerprint = localKeyMaterial.fingerprint,
                displayName = localDisplayName,
                wifiAddress = localWifiAddress,
                wifiDeviceName = localWifiDeviceName,
                groupSsid = localGroupSsid,
                groupPassphrase = localGroupPassphrase
            ).encode()
            val slice = if (offset >= payloadBytes.size) ByteArray(0) else payloadBytes.copyOfRange(offset, payloadBytes.size)
            Log.i(TAG, "GATT read request from ${device.address} offset=$offset total=${payloadBytes.size} hasSsid=${!localGroupSsid.isNullOrBlank()}")
            try {
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, slice)
            } catch (_: SecurityException) {
            }
        }
    }

    private val p2pReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val enabled = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1) == WifiP2pManager.WIFI_P2P_STATE_ENABLED
                    Log.i(TAG, "WIFI_P2P_STATE_CHANGED_ACTION enabled=$enabled")
                    AuxiDiagnostics.record(AuxiDiagnostics.Component.P2P, "P2P_STATE_CHANGED", "enabled=$enabled")
                    listener.onWifiDirectEnabled(enabled)
                    if (!enabled) {
                        invalidateReceiverReadiness()
                        reportFailure("Turn on Wi-Fi to find nearby AUXI devices.", "wifi_disabled")
                    } else if (started && receiverModeDesired && !connecting) {
                        ensureReceiverGroupReady()
                    }
                }
                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    @Suppress("DEPRECATION")
                    val p2pInfo = if (Build.VERSION.SDK_INT >= 33) {
                        intent.getParcelableExtra(WifiP2pManager.EXTRA_WIFI_P2P_INFO, WifiP2pInfo::class.java)
                    } else {
                        intent.getParcelableExtra(WifiP2pManager.EXTRA_WIFI_P2P_INFO)
                    }
                    @Suppress("DEPRECATION")
                    val network = intent.getParcelableExtra<android.net.NetworkInfo>(WifiP2pManager.EXTRA_NETWORK_INFO)
                    val isConn = (p2pInfo?.groupFormed == true) || (network?.isConnected == true)
                    Log.i(TAG, "WIFI_P2P_CONNECTION_CHANGED_ACTION groupFormed=${p2pInfo?.groupFormed} netConn=${network?.isConnected} connecting=$connecting")
                    AuxiDiagnostics.record(
                        AuxiDiagnostics.Component.P2P,
                        "P2P_CONNECTION_CHANGED",
                        "groupFormed=${p2pInfo?.groupFormed} isGO=${p2pInfo?.isGroupOwner} netConn=${network?.isConnected} connecting=$connecting"
                    )
                    if (isConn) {
                        requestConnectionInfo()
                    } else {
                        val wasReady = receiverReadiness.ready
                        if (wasReady) invalidateReceiverReadiness()
                        connected = false
                        connectionNotified = false
                        groupHasClients = false
                        localGroupSsid = null
                        localGroupPassphrase = null
                        if (!connecting) {
                            activePeerId = null
                            publishPeers()
                        }
                        if (wasReady && receiverModeDesired && started && !connecting) {
                            scheduleReceiverGroupRecovery()
                        }
                    }
                }
                WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION -> {
                    val thisDevice = intent.getParcelableExtra<WifiP2pDevice>(WifiP2pManager.EXTRA_WIFI_P2P_DEVICE)
                    val addr = thisDevice?.deviceAddress
                    if (!addr.isNullOrBlank() && addr != "02:00:00:00:00:00") localWifiAddress = addr
                    val devName = thisDevice?.deviceName
                    if (!devName.isNullOrBlank()) localWifiDeviceName = devName
                }
                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> requestPeers()
            }
        }
    }

    init {
        if (wifiManager != null) channel = wifiManager.initialize(app, Looper.getMainLooper(), p2pChannelListener)
    }

    fun start() {
        if (started) {
            // Recover BLE if Bluetooth was toggled on after start()
            val adapter = bluetoothAdapter
            if (adapter != null && adapter.isEnabled && (!scanning || !advertising || gattServer == null)) {
                try {
                    startBle(adapter)
                } catch (_: Exception) {
                }
            }
            return
        }
        started = true
        lastFailure = null
        connecting = false
        connectionNotified = false
        seenBle.clear()
        seenWifi.clear()
        lastPublishedPeersSig = emptyList()
        registerReceiver()
        AuxiDiagnostics.record(AuxiDiagnostics.Component.P2P, "DISCOVERY_START", "sdk=${Build.VERSION.SDK_INT}")

        var bleIssue: Pair<String, String>? = null
        val adapter = bluetoothAdapter
        if (!app.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)) {
            bleIssue = "This phone does not support Bluetooth Low Energy." to "ble_unsupported"
        } else if (adapter == null) {
            bleIssue = "Bluetooth is unavailable on this phone." to "ble_unavailable"
        } else {
            try {
                if (!adapter.isEnabled) {
                    bleIssue = "Turn on Bluetooth for faster BLE discovery." to "bluetooth_disabled"
                } else {
                    startBle(adapter)
                }
            } catch (security: SecurityException) {
                bleIssue = "Allow Nearby devices access to discover AUXI phones." to "permission_revoked"
            } catch (error: Exception) {
                Log.w(TAG, "BLE discovery could not start", error)
                bleIssue = "Bluetooth discovery could not start." to "ble_error"
            }
        }

        val wifiOk = try {
            startWifiDirect()
        } catch (security: SecurityException) {
            reportFailure("Allow Nearby devices access to discover AUXI phones.", "permission_revoked")
            false
        } catch (error: Exception) {
            Log.w(TAG, "Wi-Fi Direct discovery could not start", error)
            reportFailure("Wi-Fi Direct discovery could not start. Check Wi-Fi and try again.", "discovery_error")
            false
        }

        if (wifiOk) {
            recoverWifiState()
            if (receiverModeDesired) ensureReceiverGroupReady()
        } else if (bleIssue != null && lastFailure == null) {
            reportFailure(bleIssue.first, bleIssue.second)
        }
    }

    fun stop() {
        if (!started) return
        started = false
        receiverModeDesired = false
        invalidateReceiverReadiness()
        mainHandler.removeCallbacks(refreshRunnable)
        closeClientGatt()
        try {
            scanner?.takeIf { scanning }?.stopScan(scanCallback)
            advertiser?.takeIf { advertising }?.stopAdvertising(advertiseCallback)
            gattServer?.close()
        } catch (_: SecurityException) {
        } catch (error: Exception) {
            Log.d(TAG, "Radio cleanup", error)
        }
        gattServer = null
        scanning = false
        advertising = false
        seenBle.clear()
        seenWifi.clear()
        lastPublishedPeersSig = emptyList()
        if (!connected) {
            try {
                channel?.let { ch ->
                    wifiManager?.stopPeerDiscovery(ch, noOpListener)
                    serviceRequest?.let { wifiManager?.removeServiceRequest(ch, it, noOpListener) }
                    localService?.let { wifiManager?.removeLocalService(ch, it, noOpListener) }
                }
            } catch (_: SecurityException) {
            }
            wifiServiceReady = false
            wifiServiceScanning = false
        }
        unregisterReceiver()
        listener.onPeersChanged(emptyList())
    }

    /**
     * Proactively creates a Wi-Fi Direct Group Owner on Android 10+ when in Receive mode
     * so SSID + passphrase can be handed off immediately over NFC or BLE GATT.
     */
    fun ensureReceiverGroupReady() {
        receiverModeDesired = true
        val manager = wifiManager ?: return
        val ch = channel ?: return
        if (!started) return
        val token = receiverReadiness.begin() ?: return
        mainHandler.postDelayed({
            if (isReceiverPreparationCurrent(token) && !receiverReadiness.ready) {
                failReceiverPreparation(token)
            }
        }, 15_000L)
        try {
            manager.requestGroupInfo(ch) { existing ->
                if (!isReceiverPreparationCurrent(token)) return@requestGroupInfo
                when {
                    recordReceiverGroup(existing, token) -> Unit
                    existing?.isGroupOwner == true -> readCreatedReceiverGroup(manager, ch, token, 4)
                    existing != null -> {
                        manager.removeGroup(ch, object : WifiP2pManager.ActionListener {
                            override fun onSuccess() {
                                mainHandler.postDelayed({ stopDiscoveryAndCreateGroup(manager, ch, token) }, 400L)
                            }
                            override fun onFailure(reason: Int) = stopDiscoveryAndCreateGroup(manager, ch, token)
                        })
                    }
                    else -> stopDiscoveryAndCreateGroup(manager, ch, token)
                }
            }
        } catch (error: SecurityException) {
            failReceiverPreparation(token)
            AuxiDiagnostics.recordError(AuxiDiagnostics.Component.P2P, "P2P_GROUP_INFO_SEC_ERR", throwable = error)
        }
    }

    private fun isReceiverPreparationCurrent(token: Long): Boolean =
        started && receiverModeDesired && receiverReadiness.isCurrent(token)

    private fun recordReceiverGroup(group: WifiP2pGroup?, token: Long): Boolean {
        if (!isReceiverPreparationCurrent(token) || group == null || !group.isGroupOwner ||
            (Build.VERSION.SDK_INT < 29 && localWifiAddress.isNullOrBlank()) ||
            group.networkName.isNullOrBlank() || group.passphrase.isNullOrBlank()
        ) return false
        val changed = localGroupSsid != group.networkName || localGroupPassphrase != group.passphrase
        localGroupSsid = group.networkName
        localGroupPassphrase = group.passphrase
        if (changed) listener.onGroupCredentialsReady(group.networkName, group.passphrase)
        if (receiverReadiness.markReady(token)) listener.onReceiverGroupReadinessChanged(true)
        return true
    }

    private fun readCreatedReceiverGroup(
        manager: WifiP2pManager, ch: WifiP2pManager.Channel, token: Long, retries: Int
    ) {
        if (!isReceiverPreparationCurrent(token)) return
        try {
            manager.requestGroupInfo(ch) { group ->
                if (!isReceiverPreparationCurrent(token)) return@requestGroupInfo
                if (!recordReceiverGroup(group, token)) {
                    if (retries > 0) {
                        mainHandler.postDelayed({ readCreatedReceiverGroup(manager, ch, token, retries - 1) }, 500L)
                    } else {
                        failReceiverPreparation(token)
                    }
                }
            }
        } catch (error: SecurityException) {
            failReceiverPreparation(token)
            AuxiDiagnostics.recordError(AuxiDiagnostics.Component.P2P, "P2P_GROUP_INFO_SEC_ERR", throwable = error)
        }
    }

    private fun stopDiscoveryAndCreateGroup(manager: WifiP2pManager, ch: WifiP2pManager.Channel, token: Long) {
        if (!isReceiverPreparationCurrent(token)) return
        try {
            manager.stopPeerDiscovery(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() = createGroupAttempt(manager, ch, token)
                override fun onFailure(reason: Int) = createGroupAttempt(manager, ch, token)
            })
        } catch (_: SecurityException) {
            failReceiverPreparation(token)
        }
    }

    private fun createGroupAttempt(manager: WifiP2pManager, ch: WifiP2pManager.Channel, token: Long) {
        if (!isReceiverPreparationCurrent(token)) return
        AuxiDiagnostics.record(AuxiDiagnostics.Component.P2P, "P2P_CREATE_GROUP", "attempt=${createGroupRetries + 1}")
        try {
            manager.createGroup(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    if (!isReceiverPreparationCurrent(token)) return
                    createGroupRetries = 0
                    AuxiDiagnostics.record(AuxiDiagnostics.Component.P2P, "P2P_CREATE_GROUP_OK")
                    readCreatedReceiverGroup(manager, ch, token, 4)
                    if (started && !connected && !connecting) {
                        mainHandler.postDelayed({ refreshWifiDiscovery() }, 600L)
                    }
                }
                override fun onFailure(reason: Int) {
                    if (!isReceiverPreparationCurrent(token)) return
                    AuxiDiagnostics.recordError(AuxiDiagnostics.Component.P2P, "P2P_CREATE_GROUP_FAILED", "reason=${reasonName(reason)} ($reason)")
                    if (reason == WifiP2pManager.BUSY && createGroupRetries < MAX_CREATE_GROUP_RETRIES) {
                        createGroupRetries++
                        mainHandler.postDelayed({ createGroupAttempt(manager, ch, token) }, 1200L)
                    } else {
                        failReceiverPreparation(token)
                    }
                }
            })
        } catch (error: SecurityException) {
            failReceiverPreparation(token)
            AuxiDiagnostics.recordError(AuxiDiagnostics.Component.P2P, "P2P_CREATE_GROUP_SEC_ERR", throwable = error)
        }
    }

    private fun failReceiverPreparation(token: Long) {
        if (receiverReadiness.isCurrent(token)) invalidateReceiverReadiness()
    }

    private fun invalidateReceiverReadiness() {
        createGroupRetries = 0
        if (receiverReadiness.invalidate()) listener.onReceiverGroupReadinessChanged(false)
    }

    private fun scheduleReceiverGroupRecovery() {
        mainHandler.postDelayed({
            if (receiverModeDesired && started && !connecting) ensureReceiverGroupReady()
        }, 400L)
    }

    fun leaveReceiverGroupIfIdle() {
        receiverModeDesired = false
        invalidateReceiverReadiness()
        if (groupHasClients || connecting) return
        val manager = wifiManager ?: return
        val ch = channel ?: return
        try {
            manager.removeGroup(ch, noOpListener)
        } catch (_: SecurityException) {
        }
        connected = false
        connectionNotified = false
        localGroupSsid = null
        localGroupPassphrase = null
    }

    fun connect(peer: AuxiPeer) {
        val manager = wifiManager
        val ch = channel
        if (manager == null || ch == null) {
            reportFailure("Wi-Fi Direct is unavailable on this phone.", "wifi_direct_unavailable")
            return
        }
        if (connecting && activePeerId == peer.id && activeClientGatt != null) {
            AuxiDiagnostics.record(AuxiDiagnostics.Component.GATT, "CONNECT_DEDUPED", "peer=${peer.id}")
            return
        }
        val attemptId = ++connectAttemptId
        connectRetryCount = 0
        pendingConnectPeer = null
        activePeerId = peer.id
        connecting = true
        lastFailure = null
        publishPeers()

        // 1. Direct group join (API 29+) if we already have SSID + passphrase (from NFC or GATT)
        if (Build.VERSION.SDK_INT >= 29 && !peer.groupSsid.isNullOrBlank() && !peer.groupPassphrase.isNullOrBlank()) {
            connectToGroupCredentials(manager, ch, peer, peer.groupSsid, peer.groupPassphrase, attemptId)
            return
        }

        // 2. If discovered via BLE (no SSID yet), query Receiver's BLE GATT server for group credentials
        val bleDevice = seenBle[peer.id]?.device
        if (Build.VERSION.SDK_INT >= 29 && bleDevice != null) {
            Log.i(TAG, "Fetching P2P credentials via BLE GATT from ${peer.displayName} (${bleDevice.address})")
            AuxiDiagnostics.record(AuxiDiagnostics.Component.GATT, "GATT_FETCH_START", "peer=${peer.id} attemptId=$attemptId")
            listener.onDiscoveryState("Handshaking with ${peer.displayName}…", false)
            fetchCredentialsViaGatt(bleDevice, peer, attemptsLeft = 2, attemptId = attemptId)
            return
        }

        // 3. Fallback: legacy WifiP2pDevice MAC address connect (API < 29 or raw P2P)
        val targetAddress = peer.wifiDevice?.deviceAddress
            ?: peer.wifiAddress
            ?: resolveWifiAddressForPeer(peer.id, peer.wifiDeviceName)
        if (targetAddress.isNullOrBlank()) {
            Log.i(TAG, "Deferring connect for peer=${peer.id} (${peer.displayName}); P2P address not resolved yet")
            pendingConnectPeer = peer
            listener.onDiscoveryState("Searching for ${peer.displayName} over Wi-Fi Direct…", false)
            refreshWifiDiscovery()
            return
        }
        initiateWifiConnect(manager, ch, peer, targetAddress, attemptId)
    }

    private fun pauseBleScanForGatt() {
        try {
            if (scanning) {
                scanner?.stopScan(scanCallback)
                scanning = false
                gattPauseScan = true
            }
        } catch (_: SecurityException) {
        }
    }

    private fun resumeBleScanAfterGatt() {
        if (!gattPauseScan || !started) return
        gattPauseScan = false
        try {
            val adapter = bluetoothAdapter
            if (adapter != null && adapter.isEnabled && scanner != null && !scanning) {
                val filter = ScanFilter.Builder().setServiceData(parcelUuid, byteArrayOf(1), byteArrayOf(0xff.toByte())).build()
                val scanSettings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
                scanner?.startScan(listOf(filter), scanSettings, scanCallback)
                scanning = true
            }
        } catch (_: SecurityException) {
        }
    }

    private fun fetchCredentialsViaGatt(device: BluetoothDevice, peer: AuxiPeer, attemptsLeft: Int, attemptId: Long) {
        if (attemptId != connectAttemptId || !connecting || connected) return
        closeClientGatt()
        pauseBleScanForGatt()
        var attemptDone = false
        val gattTimeout = Runnable {
            if (attemptDone || attemptId != connectAttemptId) return@Runnable
            attemptDone = true
            Log.w(TAG, "BLE GATT credential fetch timed out for ${peer.id}")
            AuxiDiagnostics.recordError(AuxiDiagnostics.Component.GATT, "GATT_TIMEOUT", "peer=${peer.id} attemptsLeft=$attemptsLeft attemptId=$attemptId")
            closeClientGatt()
            if (attemptsLeft > 0 && connecting && activePeerId == peer.id && attemptId == connectAttemptId) {
                mainHandler.postDelayed({ fetchCredentialsViaGatt(device, peer, attemptsLeft - 1, attemptId) }, 500L)
                return@Runnable
            }
            resumeBleScanAfterGatt()
            val fallbackAddr = peer.wifiDevice?.deviceAddress ?: peer.wifiAddress ?: resolveWifiAddressForPeer(peer.id, peer.wifiDeviceName)
            val manager = wifiManager
            val ch = channel
            if (manager != null && ch != null && !fallbackAddr.isNullOrBlank()) {
                initiateWifiConnect(manager, ch, peer, fallbackAddr, attemptId)
            } else {
                connecting = false
                activePeerId = null
                publishPeers()
                reportFailure("Could not reach ${peer.displayName} over BLE. Make sure ${peer.displayName} is on the Receive screen.", "gatt_timeout")
            }
        }
        mainHandler.postDelayed(gattTimeout, GATT_TIMEOUT_MS)

        try {
            activeClientGatt = device.connectGatt(app, false, object : BluetoothGattCallback() {
                override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                    mainHandler.post {
                        if (attemptDone || attemptId != connectAttemptId) {
                            try { gatt.close() } catch (_: SecurityException) { }
                            return@post
                        }
                        if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                            Log.i(TAG, "BLE GATT connected to ${device.address}, requesting MTU")
                            AuxiDiagnostics.record(AuxiDiagnostics.Component.GATT, "GATT_CONNECTED", "peer=${peer.id} attemptId=$attemptId")
                            try {
                                if (!gatt.requestMtu(256)) {
                                    mainHandler.postDelayed({
                                        if (!attemptDone && attemptId == connectAttemptId) {
                                            try { gatt.discoverServices() } catch (_: SecurityException) { }
                                        }
                                    }, 150L)
                                }
                            } catch (_: SecurityException) {
                            }
                        } else if (newState == BluetoothProfile.STATE_CONNECTED) {
                            AuxiDiagnostics.recordError(AuxiDiagnostics.Component.GATT, "GATT_CONNECT_ERROR", "status=$status attemptsLeft=$attemptsLeft attemptId=$attemptId")
                            attemptDone = true
                            mainHandler.removeCallbacks(gattTimeout)
                            try { gatt.close() } catch (_: SecurityException) { }
                            if (activeClientGatt === gatt) activeClientGatt = null
                            if (attemptsLeft > 0 && connecting && activePeerId == peer.id && attemptId == connectAttemptId) {
                                mainHandler.postDelayed({ fetchCredentialsViaGatt(device, peer, attemptsLeft - 1, attemptId) }, 700L)
                            } else {
                                resumeBleScanAfterGatt()
                                connecting = false
                                activePeerId = null
                                publishPeers()
                                reportFailure("Bluetooth connection to ${peer.displayName} failed (status $status). Try again.", "gatt_status_$status")
                            }
                        } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                            Log.d(TAG, "BLE GATT disconnected status=$status")
                            AuxiDiagnostics.record(AuxiDiagnostics.Component.GATT, "GATT_DISCONNECTED", "status=$status attemptsLeft=$attemptsLeft attemptId=$attemptId")
                            try { gatt.close() } catch (_: SecurityException) { }
                            if (activeClientGatt === gatt) activeClientGatt = null
                            if (!attemptDone && attemptId == connectAttemptId) {
                                attemptDone = true
                                mainHandler.removeCallbacks(gattTimeout)
                                if (attemptsLeft > 0 && connecting && activePeerId == peer.id) {
                                    mainHandler.postDelayed({ fetchCredentialsViaGatt(device, peer, attemptsLeft - 1, attemptId) }, 600L)
                                } else {
                                    resumeBleScanAfterGatt()
                                    connecting = false
                                    activePeerId = null
                                    publishPeers()
                                    reportFailure("Bluetooth disconnected before ${peer.displayName} responded (status $status).", "gatt_disconnected_$status")
                                }
                            }
                        }
                    }
                }

                override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
                    mainHandler.post {
                        if (attemptDone || attemptId != connectAttemptId) return@post
                        Log.d(TAG, "BLE GATT MTU=$mtu status=$status, discovering services")
                        AuxiDiagnostics.record(AuxiDiagnostics.Component.GATT, "GATT_MTU", "mtu=$mtu status=$status")
                        mainHandler.postDelayed({
                            if (!attemptDone && attemptId == connectAttemptId) {
                                try { gatt.discoverServices() } catch (_: SecurityException) { }
                            }
                        }, 150L)
                    }
                }

                override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                    mainHandler.post {
                        if (attemptDone || attemptId != connectAttemptId) return@post
                        val svc = gatt.getService(serviceUuid)
                        val char = svc?.getCharacteristic(gattCredUuid)
                        if (status != BluetoothGatt.GATT_SUCCESS || char == null) {
                            Log.w(TAG, "BLE GATT service/characteristic missing status=$status")
                            AuxiDiagnostics.recordError(AuxiDiagnostics.Component.GATT, "GATT_SERVICE_MISSING", "status=$status hasSvc=${svc != null}")
                            attemptDone = true
                            mainHandler.removeCallbacks(gattTimeout)
                            closeClientGatt()
                            if (attemptsLeft > 0 && connecting && activePeerId == peer.id && attemptId == connectAttemptId) {
                                mainHandler.postDelayed({ fetchCredentialsViaGatt(device, peer, attemptsLeft - 1, attemptId) }, 500L)
                            } else {
                                resumeBleScanAfterGatt()
                                connecting = false
                                activePeerId = null
                                publishPeers()
                                reportFailure("${peer.displayName} is not ready to receive. Switch ${peer.displayName} to Receive.", "gatt_no_service")
                            }
                            return@post
                        }
                        try {
                            gatt.readCharacteristic(char)
                        } catch (_: SecurityException) {
                        }
                    }
                }

                @Suppress("DEPRECATION")
                override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
                    if (Build.VERSION.SDK_INT < 33) {
                        val valueCopy = characteristic.value?.copyOf()
                        mainHandler.post {
                            if (attemptDone || attemptId != connectAttemptId) return@post
                            attemptDone = true
                            handleGattPayload(valueCopy, status, peer, device, attemptsLeft, attemptId, gattTimeout)
                        }
                    }
                }

                override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
                    val valueCopy = value.copyOf()
                    mainHandler.post {
                        if (attemptDone || attemptId != connectAttemptId) return@post
                        attemptDone = true
                        handleGattPayload(valueCopy, status, peer, device, attemptsLeft, attemptId, gattTimeout)
                    }
                }
            }, BluetoothDevice.TRANSPORT_LE)
        } catch (se: SecurityException) {
            attemptDone = true
            mainHandler.removeCallbacks(gattTimeout)
            resumeBleScanAfterGatt()
            connecting = false
            activePeerId = null
            publishPeers()
            reportFailure("Allow Nearby devices access to connect.", "ble_permission_revoked")
        }
    }

    private fun handleGattPayload(
        value: ByteArray?,
        status: Int,
        peer: AuxiPeer,
        device: BluetoothDevice,
        attemptsLeft: Int,
        attemptId: Long,
        gattTimeout: Runnable
    ) {
        mainHandler.removeCallbacks(gattTimeout)
        closeClientGatt()
        if (attemptId != connectAttemptId) return
        val parsed = if (status == BluetoothGatt.GATT_SUCCESS && value != null) AuxiNfcPayload.decode(value) else null
        if (parsed != null && !parsed.groupSsid.isNullOrBlank() && !parsed.groupPassphrase.isNullOrBlank()) {
            Log.i(TAG, "GATT credentials received for ${parsed.peerId}: ssid=${parsed.groupSsid}")
            AuxiDiagnostics.record(AuxiDiagnostics.Component.GATT, "GATT_CREDS_OK", "peer=${parsed.peerId} ssid=${parsed.groupSsid} attemptId=$attemptId")
            resumeBleScanAfterGatt()
            val manager = wifiManager ?: return
            val ch = channel ?: return
            val enriched = peer.copy(
                keyFingerprint = parsed.keyFingerprint,
                displayName = parsed.displayName,
                groupSsid = parsed.groupSsid,
                groupPassphrase = parsed.groupPassphrase
            )
            connectToGroupCredentials(manager, ch, enriched, parsed.groupSsid, parsed.groupPassphrase, attemptId)
        } else if (attemptsLeft > 0 && connecting && activePeerId == peer.id && attemptId == connectAttemptId) {
            Log.i(TAG, "GATT payload missing groupSsid (receiver group initializing); retrying")
            AuxiDiagnostics.record(AuxiDiagnostics.Component.GATT, "GATT_NO_SSID_RETRY", "status=$status attemptsLeft=$attemptsLeft")
            mainHandler.postDelayed({ fetchCredentialsViaGatt(device, peer, attemptsLeft - 1, attemptId) }, 700L)
        } else {
            resumeBleScanAfterGatt()
            connecting = false
            activePeerId = null
            publishPeers()
            reportFailure("${peer.displayName} is not on Receive or Wi-Fi Direct group is not ready.", "gatt_no_group")
        }
    }

    private fun closeClientGatt() {
        try {
            activeClientGatt?.disconnect()
            activeClientGatt?.close()
        } catch (_: SecurityException) {
        } catch (_: Exception) {
        }
        activeClientGatt = null
    }

    private fun prepareP2pForConnect(manager: WifiP2pManager, ch: WifiP2pManager.Channel, onReady: () -> Unit) {
        try {
            manager.stopPeerDiscovery(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() = removeStaleGroupIfAny(manager, ch, onReady)
                override fun onFailure(reason: Int) = removeStaleGroupIfAny(manager, ch, onReady)
            })
        } catch (_: SecurityException) {
            onReady()
        }
    }

    private fun removeStaleGroupIfAny(manager: WifiP2pManager, ch: WifiP2pManager.Channel, onReady: () -> Unit) {
        try {
            manager.requestGroupInfo(ch) { group ->
                if (group != null) {
                    AuxiDiagnostics.record(AuxiDiagnostics.Component.P2P, "P2P_CLEANUP_BEFORE_CONNECT", "isGO=${group.isGroupOwner}")
                    manager.removeGroup(ch, object : WifiP2pManager.ActionListener {
                        override fun onSuccess() {
                            mainHandler.postDelayed({ onReady() }, 350L)
                        }
                        override fun onFailure(reason: Int) {
                            onReady()
                        }
                    })
                } else {
                    onReady()
                }
            }
        } catch (_: SecurityException) {
            onReady()
        }
    }

    private fun connectToGroupCredentials(
        manager: WifiP2pManager,
        ch: WifiP2pManager.Channel,
        peer: AuxiPeer,
        ssid: String,
        passphrase: String,
        attemptId: Long
    ) {
        if (Build.VERSION.SDK_INT < 29) return
        prepareP2pForConnect(manager, ch) {
            if (attemptId != connectAttemptId || !connecting || activePeerId != peer.id) return@prepareP2pForConnect
            executeConnectToGroupCredentials(manager, ch, peer, ssid, passphrase, attemptId)
        }
    }

    private fun executeConnectToGroupCredentials(
        manager: WifiP2pManager,
        ch: WifiP2pManager.Channel,
        peer: AuxiPeer,
        ssid: String,
        passphrase: String,
        attemptId: Long
    ) {
        if (Build.VERSION.SDK_INT < 29 || attemptId != connectAttemptId) return
        try {
            val config = WifiP2pConfig.Builder()
                .setNetworkName(ssid)
                .setPassphrase(passphrase)
                .build()
            Log.i(TAG, "Connecting directly to P2P group ssid=$ssid peer=${peer.id}")
            AuxiDiagnostics.record(AuxiDiagnostics.Component.P2P, "P2P_CONNECT_BY_SSID", "ssid=$ssid attempt=${connectRetryCount + 1} attemptId=$attemptId")
            listener.onDiscoveryState("Joining ${peer.displayName} over Wi-Fi Direct…", false)
            manager.connect(ch, config, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    Log.i(TAG, "WifiP2pManager.connect(ssid=$ssid) onSuccess")
                    AuxiDiagnostics.record(AuxiDiagnostics.Component.P2P, "P2P_CONNECT_INITIATED", "ssid=$ssid attemptId=$attemptId")
                }
                override fun onFailure(reason: Int) {
                    if (attemptId != connectAttemptId) return
                    Log.w(TAG, "WifiP2pManager.connect(ssid=$ssid) failed: ${reasonName(reason)} ($reason)")
                    AuxiDiagnostics.recordError(AuxiDiagnostics.Component.P2P, "P2P_CONNECT_FAILED", "ssid=$ssid reason=${reasonName(reason)} ($reason)")
                    if (reason == WifiP2pManager.BUSY && connectRetryCount < MAX_CONNECT_BUSY_RETRIES) {
                        connectRetryCount++
                        mainHandler.postDelayed({
                            if (attemptId == connectAttemptId && connecting && activePeerId == peer.id) {
                                executeConnectToGroupCredentials(manager, ch, peer, ssid, passphrase, attemptId)
                            }
                        }, 1200L)
                        return
                    }
                    connecting = false
                    activePeerId = null
                    publishPeers()
                    reportFailure(connectionFailure(reason), "wifi_connect_$reason")
                }
            })
        } catch (se: SecurityException) {
            connecting = false
            activePeerId = null
            publishPeers()
            reportFailure("Allow Nearby devices access to connect.", "wifi_permission_revoked")
        }
    }

    private fun initiateWifiConnect(
        manager: WifiP2pManager,
        ch: WifiP2pManager.Channel,
        peer: AuxiPeer,
        targetAddress: String,
        attemptId: Long
    ) {
        prepareP2pForConnect(manager, ch) {
            if (attemptId != connectAttemptId || !connecting || activePeerId != peer.id) return@prepareP2pForConnect
            executeInitiateWifiConnect(manager, ch, peer, targetAddress, attemptId)
        }
    }

    private fun executeInitiateWifiConnect(
        manager: WifiP2pManager,
        ch: WifiP2pManager.Channel,
        peer: AuxiPeer,
        targetAddress: String,
        attemptId: Long
    ) {
        if (attemptId != connectAttemptId) return
        try {
            val config = WifiP2pConfig().apply {
                deviceAddress = targetAddress
                wps.setup = WpsInfo.PBC
                groupOwnerIntent = 15
            }
            connecting = true
            activePeerId = peer.id
            lastFailure = null
            publishPeers()
            Log.i(TAG, "Calling WifiP2pManager.connect(address=$targetAddress, peer=${peer.id}, attempt=${connectRetryCount + 1})")
            AuxiDiagnostics.record(AuxiDiagnostics.Component.P2P, "P2P_CONNECT_BY_MAC", "attempt=${connectRetryCount + 1} attemptId=$attemptId")
            listener.onDiscoveryState("Connecting to ${peer.label} over Wi-Fi Direct…", false)
            manager.connect(ch, config, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    Log.i(TAG, "WifiP2pManager.connect onSuccess (waiting for WIFI_P2P_CONNECTION_CHANGED_ACTION)")
                    AuxiDiagnostics.record(AuxiDiagnostics.Component.P2P, "P2P_CONNECT_MAC_INITIATED")
                }
                override fun onFailure(reason: Int) {
                    if (attemptId != connectAttemptId) return
                    Log.w(TAG, "WifiP2pManager.connect onFailure reason=${reasonName(reason)} ($reason)")
                    AuxiDiagnostics.recordError(AuxiDiagnostics.Component.P2P, "P2P_CONNECT_MAC_FAILED", "reason=${reasonName(reason)} ($reason)")
                    if (reason == WifiP2pManager.BUSY && connectRetryCount < MAX_CONNECT_BUSY_RETRIES) {
                        connectRetryCount++
                        mainHandler.postDelayed({
                            if (attemptId == connectAttemptId && connecting && activePeerId == peer.id) {
                                executeInitiateWifiConnect(manager, ch, peer, targetAddress, attemptId)
                            }
                        }, 1200L)
                        return
                    }
                    connecting = false
                    activePeerId = null
                    publishPeers()
                    reportFailure(connectionFailure(reason), "wifi_connect_$reason")
                }
            })
        } catch (security: SecurityException) {
            connecting = false
            activePeerId = null
            publishPeers()
            reportFailure("Allow Nearby devices access to connect.", "wifi_permission_revoked")
        }
    }

    fun refresh() {
        if (!started) {
            start()
            return
        }
        lastFailure = null
        AuxiDiagnostics.record(AuxiDiagnostics.Component.P2P, "DISCOVERY_REFRESH")
        try {
            val adapter = bluetoothAdapter
            if (adapter != null && adapter.isEnabled) {
                if (!advertising || !scanning || gattServer == null) {
                    startBle(adapter)
                }
            }
        } catch (_: SecurityException) {
        }
        refreshWifiDiscovery()
        recoverWifiState()
    }
    fun resolveWifiAddressForPeer(peerId: String, wifiDeviceName: String? = null): String? {
        seenWifi[peerId]?.device?.deviceAddress?.let { return it }
        if (!wifiDeviceName.isNullOrBlank()) {
            seenRawP2pDevices.values.firstOrNull {
                it.deviceName.equals(wifiDeviceName, ignoreCase = true)
            }?.deviceAddress?.let { return it }
        }
        return null
    }

    fun currentWifiAddress(): String? = localWifiAddress
    fun currentWifiDeviceName(): String? = localWifiDeviceName
    fun currentGroupSsid(): String? = localGroupSsid
    fun currentGroupPassphrase(): String? = localGroupPassphrase

    fun disconnect() {
        invalidateReceiverReadiness()
        connectAttemptId++
        closeClientGatt()
        try {
            channel?.let { ch ->
                if (connecting) wifiManager?.cancelConnect(ch, noOpListener)
                wifiManager?.removeGroup(ch, noOpListener)
            }
        } catch (_: SecurityException) {
        }
        connected = false
        connecting = false
        groupHasClients = false
        connectionNotified = false
        localGroupSsid = null
        localGroupPassphrase = null
        activePeerId = null
        if (started) {
            publishPeers()
            publishStatus()
        }
    }

    fun currentId(): String = localId
    fun currentDisplayName(): String = localDisplayName
    fun currentKeyMaterial(): PeerKeyMaterial = localKeyMaterial

    fun updateDisplayName(name: String): String {
        val safeName = sanitizeDisplayName(name)
        localDisplayName = safeName
        identityPreferences.edit().putString(KEY_DISPLAY_NAME, safeName).apply()
        return safeName
    }

    private fun startBle(adapter: BluetoothAdapter) {
        scanner = adapter.bluetoothLeScanner
        advertiser = adapter.bluetoothLeAdvertiser
        if (scanner == null || advertiser == null) {
            reportFailure("BLE scanning or advertising is not supported by this phone.", "ble_radio_unsupported")
            return
        }
        startGattServer()
        val payload = byteArrayOf(1) + localId.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val data = AdvertiseData.Builder().addServiceData(parcelUuid, payload).setIncludeDeviceName(false).build()
        val scanResponse = AdvertiseData.Builder()
            .addManufacturerData(BLE_MANUFACTURER_ID, localDisplayName.toByteArray(Charsets.UTF_8).take(24).toByteArray())
            .setIncludeDeviceName(false)
            .build()
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
            .setConnectable(true)
            .setTimeout(0)
            .build()
        advertiser?.startAdvertising(settings, data, scanResponse, advertiseCallback)
        val filter = ScanFilter.Builder().setServiceData(parcelUuid, byteArrayOf(1), byteArrayOf(0xff.toByte())).build()
        val scanSettings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner?.startScan(listOf(filter), scanSettings, scanCallback)
        scanning = true
        publishStatus()
    }

    private fun startGattServer() {
        try {
            gattServer?.close()
            val server = bluetoothManager?.openGattServer(app, gattServerCallback) ?: return
            val service = BluetoothGattService(serviceUuid, BluetoothGattService.SERVICE_TYPE_PRIMARY)
            val char = BluetoothGattCharacteristic(
                gattCredUuid,
                BluetoothGattCharacteristic.PROPERTY_READ,
                BluetoothGattCharacteristic.PERMISSION_READ
            )
            service.addCharacteristic(char)
            server.addService(service)
            gattServer = server
            Log.i(TAG, "BLE GATT server started")
        } catch (se: SecurityException) {
            Log.w(TAG, "BLE GATT server permission denied", se)
        } catch (e: Exception) {
            Log.w(TAG, "BLE GATT server failed", e)
        }
    }

    private fun startWifiDirect(): Boolean {
        val manager = wifiManager
        val ch = channel
        if (manager == null || ch == null || !app.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT)) {
            reportFailure("Wi-Fi Direct is not supported on this phone.", "wifi_direct_unsupported")
            return false
        }
        if (Build.VERSION.SDK_INT < 33 && !isLocationEnabled()) {
            reportFailure("Enable Location Services. Android requires Location Mode for Wi-Fi Direct service discovery.", "location_disabled")
            return false
        }
        val local = WifiP2pDnsSdServiceInfo.newInstance(
            "auxi", "_auxi._tcp", mapOf(
                "id" to localId,
                "pk" to localKeyMaterial.fingerprint,
                "n" to Base64.getUrlEncoder().withoutPadding().encodeToString(localDisplayName.toByteArray(Charsets.UTF_8)),
                "v" to "1",
                "port" to PORT.toString()
            )
        )
        localService = local
        manager.setDnsSdResponseListeners(
            ch,
            { _, _, _ -> },
            { _, record, device ->
                if (record["v"] == "1") {
                    val id = record["id"]?.lowercase()
                    val fingerprint = record["pk"]?.lowercase()
                    if (id != null && id.matches(Regex("[0-9a-f]{16}")) && id != localId && fingerprint?.matches(Regex("[0-9a-f]{30}")) == true) {
                        val decodedName = try { String(Base64.getUrlDecoder().decode(record["n"] ?: ""), Charsets.UTF_8) } catch (_: Exception) { "" }
                        val resolvedName = sanitizeDisplayName(decodedName)
                        seenWifi[id] = SeenWifi(device, fingerprint, resolvedName)
                        publishPeers()
                        val pending = pendingConnectPeer
                        if (pending != null && pending.id == id) {
                            pendingConnectPeer = null
                            connect(
                                pending.copy(
                                    wifiDevice = device,
                                    keyFingerprint = pending.keyFingerprint.ifEmpty { fingerprint },
                                    displayName = resolvedName,
                                    wifiAddress = device.deviceAddress,
                                    wifiDeviceName = device.deviceName
                                )
                            )
                        }
                    }
                }
            }
        )
        manager.clearLocalServices(ch, object : WifiP2pManager.ActionListener {
            override fun onSuccess() = registerWifiServiceAndDiscover(manager, ch, local)
            override fun onFailure(reason: Int) = registerWifiServiceAndDiscover(manager, ch, local)
        })
        return true
    }

    fun recoverWifiState() {
        val manager = wifiManager ?: return
        val ch = channel ?: return
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                manager.requestDeviceInfo(ch) { device ->
                    val addr = device?.deviceAddress
                    if (!addr.isNullOrBlank() && addr != "02:00:00:00:00:00") localWifiAddress = addr
                    val devName = device?.deviceName
                    if (!devName.isNullOrBlank()) localWifiDeviceName = devName
                }
                manager.requestNetworkInfo(ch) { netInfo ->
                    val isConn = netInfo?.isConnected == true
                    connected = isConn
                    if (isConn) {
                        connecting = false
                        requestConnectionInfo()
                    }
                }
            } else {
                requestConnectionInfo()
            }
            requestPeers()
        } catch (_: SecurityException) {
        }
    }

    private fun registerWifiServiceAndDiscover(manager: WifiP2pManager, ch: WifiP2pManager.Channel, local: WifiP2pDnsSdServiceInfo) {
        manager.addLocalService(ch, local, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                wifiServiceReady = true
                manager.clearServiceRequests(ch, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() = addRequestAndDiscover(manager, ch)
                    override fun onFailure(reason: Int) = addRequestAndDiscover(manager, ch)
                })
            }
            override fun onFailure(reason: Int) {
                reportFailure("This phone could not advertise AUXI over Wi-Fi Direct.", "wifi_advertise_$reason")
            }
        })
    }

    private fun addRequestAndDiscover(manager: WifiP2pManager, ch: WifiP2pManager.Channel) {
        val request = WifiP2pDnsSdServiceRequest.newInstance("_auxi._tcp")
        serviceRequest = request
        manager.addServiceRequest(ch, request, object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                manager.discoverPeers(ch, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() {
                        Log.i(TAG, "discoverPeers started")
                        mainHandler.postDelayed({
                            if (started && !connecting && !connected) {
                                triggerDiscoverServices(manager, ch)
                            }
                        }, 500L)
                    }
                    override fun onFailure(reason: Int) {
                        Log.w(TAG, "discoverPeers failed: ${reasonName(reason)} ($reason)")
                        if (reason == WifiP2pManager.BUSY) {
                            mainHandler.postDelayed({
                                if (started && !connecting && !connected) refreshWifiDiscovery()
                            }, 1200L)
                        }
                    }
                })
                mainHandler.removeCallbacks(refreshRunnable)
                mainHandler.postDelayed(refreshRunnable, WIFI_REFRESH_INTERVAL_MS)
            }
            override fun onFailure(reason: Int) {
                Log.w(TAG, "addServiceRequest failed: ${reasonName(reason)} ($reason)")
            }
        })
    }

    private fun triggerDiscoverServices(manager: WifiP2pManager, ch: WifiP2pManager.Channel) {
        try {
            manager.discoverServices(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    wifiServiceScanning = true
                    publishStatus()
                }
                override fun onFailure(reason: Int) {
                    Log.d(TAG, "discoverServices failed: ${reasonName(reason)}")
                }
            })
        } catch (_: SecurityException) {
        }
    }

    private fun requestPeers() {
        val manager = wifiManager ?: return
        val ch = channel ?: return
        try {
            manager.requestPeers(ch) { list: WifiP2pDeviceList ->
                seenRawP2pDevices.clear()
                list.deviceList.forEach { dev ->
                    if (!dev.deviceAddress.isNullOrBlank()) {
                        seenRawP2pDevices[dev.deviceAddress] = dev
                    }
                }
                val pending = pendingConnectPeer
                if (pending != null && !pending.wifiDeviceName.isNullOrBlank()) {
                    val matched = list.deviceList.firstOrNull {
                        it.deviceName.equals(pending.wifiDeviceName, ignoreCase = true)
                    }
                    if (matched != null) {
                        pendingConnectPeer = null
                        connect(pending.copy(wifiDevice = matched, wifiAddress = matched.deviceAddress))
                    }
                }
                publishPeers()
            }
        } catch (_: SecurityException) {
            reportFailure("Allow Nearby devices access to discover Wi-Fi peers.", "wifi_peers_permission")
        }
    }

    private fun requestConnectionInfo() {
        val manager = wifiManager ?: return
        val ch = channel ?: return
        val receiverToken = receiverReadiness.currentToken()
        val receiverWasReady = receiverReadiness.ready
        try {
            manager.requestConnectionInfo(ch) { info ->
                Log.i(TAG, "ConnectionInfo: groupFormed=${info.groupFormed}, isGroupOwner=${info.isGroupOwner}, ownerAddr=${info.groupOwnerAddress?.hostAddress}")
                AuxiDiagnostics.record(
                    AuxiDiagnostics.Component.P2P,
                    "P2P_CONN_INFO",
                    "groupFormed=${info.groupFormed} isGO=${info.isGroupOwner} owner=${info.groupOwnerAddress?.hostAddress}"
                )
                if (receiverWasReady && receiverToken != null &&
                    receiverReadiness.isCurrent(receiverToken) &&
                    (!info.groupFormed || !info.isGroupOwner || info.groupOwnerAddress == null)
                ) {
                    invalidateReceiverReadiness()
                    scheduleReceiverGroupRecovery()
                }
                if (info.groupFormed && info.groupOwnerAddress != null) {
                    try {
                        manager.requestGroupInfo(ch) { group ->
                            if (receiverToken != null && !receiverReadiness.isCurrent(receiverToken)) {
                                return@requestGroupInfo
                            }
                            if (receiverToken == null && receiverReadiness.currentToken() != null) {
                                return@requestGroupInfo
                            }
                            if (receiverToken != null && isReceiverPreparationCurrent(receiverToken)) {
                                if (!recordReceiverGroup(group, receiverToken) && receiverWasReady) {
                                    invalidateReceiverReadiness()
                                    scheduleReceiverGroupRecovery()
                                }
                            }
                            if (receiverToken == null && group != null && group.isGroupOwner && !group.networkName.isNullOrBlank() && !group.passphrase.isNullOrBlank()) {
                                localGroupSsid = group.networkName
                                localGroupPassphrase = group.passphrase
                                listener.onGroupCredentialsReady(group.networkName, group.passphrase)
                            }
                            val clientCount = group?.clientList?.size ?: 0
                            groupHasClients = clientCount > 0 || !info.isGroupOwner
                            Log.i(TAG, "GroupInfo: ssid=${group?.networkName}, clients=$clientCount, isGO=${info.isGroupOwner}")
                            AuxiDiagnostics.record(
                                AuxiDiagnostics.Component.P2P,
                                "P2P_GROUP_INFO",
                                "ssid=${group?.networkName} clients=$clientCount isGO=${info.isGroupOwner}"
                            )
                            if (info.isGroupOwner && clientCount == 0) {
                                // Receiver has formed its waiting group or last client left; allow next client notification
                                connected = false
                                connectionNotified = false
                                return@requestGroupInfo
                            }
                            connected = true
                            connecting = false
                            if (connectionNotified) return@requestGroupInfo
                            connectionNotified = true
                            val remoteAddress = if (info.isGroupOwner) group?.clientList?.firstOrNull()?.deviceAddress else group?.owner?.deviceAddress
                            val remote = remoteAddress?.let { address -> seenWifi.entries.firstOrNull { it.value.device.deviceAddress.equals(address, ignoreCase = true) } }
                            listener.onConnectionInfo(info, remote?.key, remote?.value?.keyFingerprint, remote?.value?.displayName)
                        }
                    } catch (_: SecurityException) {
                        reportFailure("Nearby devices access was removed. Reconnect to continue.", "wifi_group_permission")
                    }
                }
            }
        } catch (_: SecurityException) {
            reportFailure("Nearby devices access was removed. Reconnect to continue.", "wifi_info_permission")
        }
    }

    private fun refreshWifiDiscovery() {
        val manager = wifiManager ?: return
        val ch = channel ?: return
        try {
            manager.discoverPeers(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    if (wifiServiceReady) {
                        mainHandler.postDelayed({
                            if (started && !connecting && !connected) triggerDiscoverServices(manager, ch)
                        }, 500L)
                    }
                }
                override fun onFailure(reason: Int) {
                    Log.d(TAG, "refreshWifiDiscovery discoverPeers failed: ${reasonName(reason)}")
                }
            })
        } catch (_: SecurityException) {
        }
    }

    private fun publishPeers() {
        val cutoff = System.currentTimeMillis() - PEER_MAX_AGE_MS
        seenBle.entries.removeAll { it.value.seenAt < cutoff }
        val allIds = (seenWifi.keys + seenBle.keys).distinct()
        val peers = allIds.map { id ->
            val wifi = seenWifi[id]
            val ble = seenBle[id]
            val rssi = ble?.rssi ?: -65
            val name = wifi?.displayName ?: ble?.displayName ?: "auxi-${id.takeLast(3).lowercase()}"
            val state = when {
                activePeerId == id && connected -> PeerConnectionState.CONNECTED
                activePeerId == id && connecting -> PeerConnectionState.CONNECTING
                else -> PeerConnectionState.DISCOVERED
            }
            AuxiPeer(
                id = id,
                wifiDevice = wifi?.device,
                rssi = rssi,
                keyFingerprint = wifi?.keyFingerprint ?: "",
                displayName = name,
                wifiAddress = wifi?.device?.deviceAddress,
                wifiDeviceName = wifi?.device?.deviceName,
                connectionState = state
            )
        }.sortedByDescending { it.rssi }
        val signature = peers.map { listOf(it.id, it.displayName, it.rssi / 5, it.connectionState, it.wifiAddress != null) }
        if (signature != lastPublishedPeersSig) {
            lastPublishedPeersSig = signature
            listener.onPeersChanged(peers)
        }
    }

    private fun publishStatus() {
        if (connecting || connected) return
        lastFailure?.let { (message, error) ->
            listener.onDiscoveryState(message, false, error)
            return
        }
        val ready = scanning && advertising && wifiServiceReady && wifiServiceScanning
        listener.onDiscoveryState(if (ready) "AUXI is ready. Searching nearby…" else "Starting nearby discovery…", ready)
    }

    private fun reportFailure(message: String, error: String) {
        lastFailure = message to error
        listener.onDiscoveryState(message, false, error)
    }

    private fun isLocationEnabled(): Boolean = try {
        if (Build.VERSION.SDK_INT >= 28) {
            app.getSystemService(LocationManager::class.java)?.isLocationEnabled == true
        } else {
            @Suppress("DEPRECATION")
            Settings.Secure.getInt(app.contentResolver, Settings.Secure.LOCATION_MODE, Settings.Secure.LOCATION_MODE_OFF) != Settings.Secure.LOCATION_MODE_OFF
        }
    } catch (_: Exception) { false }

    private fun sanitizeDisplayName(name: String): String = name
        .replace(Regex("[\\u0000-\\u001f]"), " ")
        .trim()
        .take(MAX_DISPLAY_NAME_LENGTH)
        .ifBlank { "auxi" }

    private fun registerReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
        }
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(p2pReceiver, filter, Context.RECEIVER_EXPORTED)
        else @Suppress("DEPRECATION") app.registerReceiver(p2pReceiver, filter)
        receiverRegistered = true
    }

    private fun unregisterReceiver() {
        if (!receiverRegistered) return
        try { app.unregisterReceiver(p2pReceiver) } catch (_: IllegalArgumentException) { }
        receiverRegistered = false
    }

    private fun connectionFailure(reason: Int) = when (reason) {
        WifiP2pManager.BUSY -> "Wi-Fi Direct is busy (BUSY). Wait a moment and try again."
        WifiP2pManager.ERROR -> "Wi-Fi Direct connection error (ERROR). Check Wi-Fi and try again."
        WifiP2pManager.P2P_UNSUPPORTED -> "Wi-Fi Direct is not supported by this phone (P2P_UNSUPPORTED)."
        else -> "Wi-Fi Direct connection failed (reason=$reason). Try again."
    }

    private fun reasonName(reason: Int): String = when (reason) {
        WifiP2pManager.ERROR -> "ERROR"
        WifiP2pManager.P2P_UNSUPPORTED -> "P2P_UNSUPPORTED"
        WifiP2pManager.BUSY -> "BUSY"
        WifiP2pManager.NO_SERVICE_REQUESTS -> "NO_SERVICE_REQUESTS"
        else -> "UNKNOWN_$reason"
    }

    companion object {
        private const val TAG = "AUXI.Discovery"
        const val PORT = 8988
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_DISPLAY_NAME = "display_name"
        private const val MAX_DISPLAY_NAME_LENGTH = 24
        private const val PEER_MAX_AGE_MS = 25_000L
        private const val WIFI_REFRESH_INTERVAL_MS = 12_000L
        private const val GATT_TIMEOUT_MS = 4_500L
        private const val MAX_CONNECT_BUSY_RETRIES = 3
        private const val MAX_CREATE_GROUP_RETRIES = 3
        private const val BLE_MANUFACTURER_ID = 0x4158
        private val noOpListener = object : WifiP2pManager.ActionListener {
            override fun onSuccess() = Unit
            override fun onFailure(reason: Int) = Unit
        }
    }
}
