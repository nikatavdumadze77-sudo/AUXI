package com.auxi.app

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.wifi.p2p.WifiP2pInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.auxi.app.data.HistoryStore
import com.auxi.app.diagnostics.AuxiDiagnostics
import com.auxi.app.discovery.PeerDiscovery
import com.auxi.app.nfc.AuxiNfcManager
import com.auxi.app.nfc.AuxiNfcPayload
import com.auxi.app.nfc.NfcAvailability
import com.auxi.app.transfer.TransferCoordinator
import com.auxi.app.transfer.validateOutgoingFileSizes
import com.auxi.app.ui.AuxiApp

class MainActivity : ComponentActivity() {
    private var selectedTab by mutableStateOf(SEND_TAB)
    private var visualStage by mutableStateOf(TransferVisualStage.IDLE)
    private var historyVisible by mutableStateOf(false)
    private var settingsVisible by mutableStateOf(false)
    private var pickerVisible by mutableStateOf(false)
    private var historyEntries by mutableStateOf<List<HistoryEntry>>(emptyList())
    private val selectedFiles = mutableStateListOf<SelectedFile>()
    private var pendingSharedUris: List<Uri> = emptyList()
    private var operationMessage by mutableStateOf<String?>(null)
    private val incomingFiles = mutableStateListOf<OfferedFile>()
    private var completedFiles by mutableStateOf<List<OfferedFile>>(emptyList())
    private var completedTotalBytes by mutableLongStateOf(0L)
    private var peers by mutableStateOf<List<AuxiPeer>>(emptyList())
    private var discoveryEnabled by mutableStateOf(false)
    private var discoveryMessage by mutableStateOf("Searching nearby…")
    private var discoveryError by mutableStateOf<String?>(null)
    private var selectedPeer by mutableStateOf<AuxiPeer?>(null)
    private var keptConnectedPeer by mutableStateOf<AuxiPeer?>(null)
    private var keptConnectionInfo: WifiP2pInfo? = null
    private var pendingConnectPeer: AuxiPeer? = null
    private var pendingConnectViaNfc = false
    private var pendingSendWithKeptPeer = false
    private var inSystemPicker = false
    private var nfcForeground = false
    private var autoPermissionPrompted = false
    private var connectedPeerLabel by mutableStateOf<String?>(null)
    private var connectRequested by mutableStateOf(false)
    private var pairedViaNfc by mutableStateOf(false)
    private var transportStarted = false
    private var transferActive by mutableStateOf(false)
    private var cancellationPending = false
    private var transferError by mutableStateOf<String?>(null)
    private var progress by mutableStateOf<TransferProgress?>(null)
    private var pairingCode by mutableStateOf<String?>(null)
    private var offerApprovalPending by mutableStateOf(false)
    private var publicName by mutableStateOf("auxi")
    private var needsFirstLaunchName by mutableStateOf(false)
    private var themeMode by mutableStateOf(AuxiThemeMode.DEFAULT)
    private var customColor1 by mutableStateOf(Color(0xFFB8252F))
    private var customColor2 by mutableStateOf(Color(0xFF2F5AF2))
    private var customSaveLabel by mutableStateOf<String?>(null)
    private var nfcAvailability by mutableStateOf(NfcAvailability.UNAVAILABLE)
    private var locationSettingsPending = false

    private lateinit var history: HistoryStore
    private lateinit var discovery: PeerDiscovery
    private lateinit var transfers: TransferCoordinator
    private lateinit var nfcManager: AuxiNfcManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private val connectionAttempt = ConnectionAttemptGuard()
    private var connectTimeout: Runnable? = null

    private fun clearConnectionTimeout() {
        connectTimeout?.let(mainHandler::removeCallbacks)
        connectTimeout = null
        connectionAttempt.finish()
    }

    private fun scheduleConnectionTimeout() {
        val token = connectionAttempt.begin() ?: return
        val task = Runnable {
            if (connectionAttempt.isCurrent(token) && connectRequested && !transportStarted) {
                clearConnectionTimeout()
                AuxiDiagnostics.recordError(
                    AuxiDiagnostics.Component.SESSION,
                    "P2P_CONNECT_TIMEOUT",
                    "peer=${selectedPeer?.id} viaNfc=$pairedViaNfc"
                )
                connectRequested = false
                visualStage = TransferVisualStage.IDLE
                transferError = "Could not form Wi-Fi Direct group. Check Wi-Fi and Location, then try again."
                discovery.disconnect()
            }
        }
        connectTimeout = task
        mainHandler.postDelayed(task, P2P_CONNECT_TIMEOUT_MS)
    }

    private val pickFilesLauncher = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        inSystemPicker = false
        val hadFiles = selectedFiles.isNotEmpty()
        if (uris.isNotEmpty()) {
            uris.distinct().forEach { uri ->
                try {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (_: Exception) { }
                if (selectedFiles.none { it.uri == uri }) {
                    readSelectedFile(uri)?.let(selectedFiles::add)
                }
            }
            progress = null
            transferError = null
        }
        val pendingPeer = pendingConnectPeer
        val pendingNfc = pendingConnectViaNfc
        pendingConnectPeer = null
        pendingConnectViaNfc = false
        val sendKept = pendingSendWithKeptPeer
        pendingSendWithKeptPeer = false
        if (selectedFiles.isNotEmpty()) {
            if (pendingPeer != null) {
                connectToPeer(pendingPeer, viaNfc = pendingNfc)
            } else if (sendKept && (!hadFiles || selectedFiles.isNotEmpty())) {
                startSendWithKeptPeer()
            }
        }
    }

    private val pickFolderLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        inSystemPicker = false
        if (tree != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    tree,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: Exception) { }
            transfers.setDestinationTree(tree)
            customSaveLabel = tree.lastPathSegment?.substringAfterLast(':') ?: "Custom folder"
            getSharedPreferences("auxi_prefs", MODE_PRIVATE).edit().putString("save_tree", tree.toString()).apply()
        }
    }

    private val enableBluetoothLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) {
            enableBluetoothAndStart()
        } else {
            discoveryEnabled = false
            discoveryMessage = "Turn on Bluetooth to discover nearby AUXI devices."
            discoveryError = "bluetooth_disabled"
        }
    }

    private val requestPermissionsLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (grants.isNotEmpty() && grants.values.all { it }) {
            enableBluetoothAndStart()
        } else {
            discoveryEnabled = false
            discoveryMessage = "Allow Nearby devices and Wi-Fi access to find AUXI phones."
            discoveryError = "permission_denied"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideStatusBar()
        if (Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }

        val idPrefs = getSharedPreferences("auxi_identity", MODE_PRIVATE)
        val appPrefs = getSharedPreferences("auxi_prefs", MODE_PRIVATE)
        themeMode = AuxiThemeMode.fromKey(appPrefs.getString("theme_mode", AuxiThemeMode.DEFAULT.key))
        customColor1 = Color(appPrefs.getInt("custom_color_1", 0xFFB8252F.toInt()))
        customColor2 = Color(appPrefs.getInt("custom_color_2", 0xFF2F5AF2.toInt()))
        needsFirstLaunchName = !idPrefs.getBoolean("display_name_set", false)

        AuxiDiagnostics.init(this)
        history = HistoryStore(this)
        nfcManager = AuxiNfcManager(this)
        nfcAvailability = nfcManager.availability()

        discovery = PeerDiscovery(this, object : PeerDiscovery.Listener {
            override fun onDiscoveryState(message: String, receiverReady: Boolean, error: String?) = onUi {
                discoveryMessage = message
                discoveryError = error
                if (connectRequested && !transportStarted && error != null &&
                    (error.startsWith("wifi_connect_") || error.startsWith("gatt_"))
                ) {
                    clearConnectionTimeout()
                    connectRequested = false
                    visualStage = TransferVisualStage.IDLE
                    transferError = message
                }
            }

            override fun onGroupCredentialsReady(ssid: String, passphrase: String) = onUi {
                updateNfcState()
            }

            override fun onReceiverGroupReadinessChanged(ready: Boolean) = onUi {
                updateNfcState()
            }

            override fun onPeersChanged(peers: List<AuxiPeer>) = onUi {
                this@MainActivity.peers = peers
                // If an NFC-paired peer without group/P2P info later gains Wi-Fi Direct info, connect once
                val pendingNfcPeer = selectedPeer
                if (connectRequested && !transportStarted && pairedViaNfc && pendingNfcPeer != null &&
                    pendingNfcPeer.groupSsid.isNullOrBlank() &&
                    pendingNfcPeer.wifiDevice == null && pendingNfcPeer.wifiAddress == null
                ) {
                    val resolved = peers.firstOrNull {
                        it.id == pendingNfcPeer.id &&
                            (it.wifiDevice != null || !it.wifiAddress.isNullOrBlank() || !it.groupSsid.isNullOrBlank())
                    }
                    if (resolved != null) {
                        selectedPeer = resolved
                        discovery.connect(resolved)
                    }
                }
            }

            override fun onConnectionInfo(
                info: WifiP2pInfo,
                remotePeerId: String?,
                remoteKeyFingerprint: String?,
                remoteDisplayName: String?
            ) = onUi {
                handleConnectionInfo(info, remotePeerId, remoteKeyFingerprint, remoteDisplayName)
            }

            override fun onWifiDirectEnabled(enabled: Boolean) = onUi {
                if (!enabled) {
                    discoveryMessage = "Turn on Wi-Fi to discover nearby AUXI devices."
                    discoveryError = "wifi_disabled"
                }
            }
        })

        transfers = TransferCoordinator(this, history, object : TransferCoordinator.Listener {
            override fun onState(message: String) = onUi {
                operationMessage = com.auxi.app.ui.friendlyOperationMessage(message)
            }

            override fun onConnected(peer: String) = onUi {
                connectedPeerLabel = if (selectedTab == SEND_TAB) {
                    selectedPeer?.displayName?.takeIf { it.isNotBlank() } ?: "Unknown device"
                } else "Unknown device"
                operationMessage = if (selectedTab == SEND_TAB) {
                    selectedPeer?.displayName?.let { "Connected to $it" } ?: "Connected"
                } else "Connected"
            }

            override fun onPairingCode(code: String) = onUi {
                pairingCode = code
            }

            override fun onSenderWaveStart() = onUi {
                pairingCode = null
                visualStage = TransferVisualStage.TAP_OUTBOUND_WAVE
            }

            override fun onIncomingWaveStart() = onUi {
                pairingCode = null
                visualStage = TransferVisualStage.TAP_INBOUND_WAVE
            }

            override fun onIncomingOffer(
                peer: String,
                files: List<OfferedFile>,
                pairingCode: String,
                autoConfirm: Boolean
            ) = onUi {
                // The callback label may contain an internal identifier.
                // The public display name is shown when it becomes available.
                connectedPeerLabel = connectedPeerLabel ?: "Unknown device"
                incomingFiles.clear()
                incomingFiles.addAll(files)
                if (!autoConfirm) {
                    this@MainActivity.pairingCode = pairingCode
                    offerApprovalPending = true
                }
            }

            override fun onIncomingFileStatusChanged(index: Int, status: IncomingFileStatus) = onUi {
                val pos = incomingFiles.indexOfFirst { it.index == index }
                if (pos >= 0) {
                    incomingFiles[pos] = incomingFiles[pos].copy(status = status)
                }
            }

            override fun onProgress(progress: TransferProgress) = onUi {
                this@MainActivity.progress = progress
                if (visualStage != TransferVisualStage.TRANSFERRING && visualStage != TransferVisualStage.COMPLETE) {
                    visualStage = TransferVisualStage.TRANSFERRING
                }
            }

            override fun onCompleted(direction: String, totalBytes: Long, files: List<OfferedFile>) = onUi {
                clearConnectionTimeout()
                cancellationPending = false
                transferActive = false
                connectRequested = false
                operationMessage = null
                transportStarted = false
                pairingCode = null
                offerApprovalPending = false
                completedFiles = files
                completedTotalBytes = totalBytes
                visualStage = TransferVisualStage.COMPLETE
                historyEntries = history.recent()
                if (direction == "SENT") {
                    // Keep the accepted Wi-Fi Direct connection alive for "Send more"
                    keptConnectedPeer = selectedPeer
                } else {
                    discovery.disconnect()
                    mainHandler.postDelayed({
                        if (selectedTab == RECEIVE_TAB && discoveryEnabled && !transferActive) {
                            discovery.ensureReceiverGroupReady()
                        }
                    }, 700L)
                }
                consumePendingShare()
            }

            override fun onFailure(message: String, cancelled: Boolean) = onUi {
                val locallyCancelled = cancellationPending
                clearConnectionTimeout()
                cancellationPending = false
                transferActive = false
                connectRequested = false
                operationMessage = null
                transportStarted = false
                pairingCode = null
                offerApprovalPending = false
                keptConnectedPeer = null
                keptConnectionInfo = null
                incomingFiles.clear()
                visualStage = TransferVisualStage.IDLE
                transferError = com.auxi.app.ui.cancellationNotice(message, cancelled, locallyCancelled) ?: message
                discovery.disconnect()
                if (selectedTab == RECEIVE_TAB && discoveryEnabled) {
                    mainHandler.postDelayed({
                        if (selectedTab == RECEIVE_TAB && discoveryEnabled && !transferActive) {
                            discovery.ensureReceiverGroupReady()
                        }
                    }, 700L)
                }
                consumePendingShare()
            }
        })

        appPrefs.getString("save_tree", null)?.let { saved ->
            try {
                val uri = Uri.parse(saved)
                transfers.setDestinationTree(uri)
                customSaveLabel = uri.lastPathSegment?.substringAfterLast(':') ?: "Custom folder"
            } catch (_: Exception) { }
        }

        publicName = discovery.currentDisplayName()
        if (savedInstanceState == null) {
            handleShareIntent(intent)
        } else {
            selectedTab = savedInstanceState.getInt("view_tab", SEND_TAB)
            pendingSharedUris = savedInstanceState.getStringArrayList("pending_share").orEmpty().map(Uri::parse)
            savedInstanceState.getParcelableArrayList<Bundle>("selected_files")?.forEach { item ->
                val uri = item.getString("uri")?.let(Uri::parse)
                if (uri != null) selectedFiles.add(SelectedFile(
                    uri, item.getString("name") ?: "AUXI file",
                    item.getString("mime") ?: "application/octet-stream", item.getLong("size", -1L),
                    item.getString("preview_package")
                ))
            }
            consumePendingShare()
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    pickerVisible -> closePicker()
                    historyVisible -> historyVisible = false
                    settingsVisible -> settingsVisible = false
                    visualStage == TransferVisualStage.COMPLETE -> resetToIdle()
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })

        setContent {
            AuxiApp(
                selectedTab = selectedTab,
                connecting = connectRequested && !transferActive,
                discovering = discoveryEnabled && !connectRequested && !transferActive,
                operationActive = transferActive,
                operationMessage = operationMessage,
                connectingName = selectedPeer?.displayName,
                visualStage = visualStage,
                nfcVisualActive = pairedViaNfc,
                selectedFiles = selectedFiles.toList(),
                incomingFiles = incomingFiles.toList(),
                completedFiles = completedFiles,
                completedTotalBytes = completedTotalBytes,
                peers = peers,
                keptConnectedPeer = keptConnectedPeer,
                connectedPeerLabel = connectedPeerLabel,
                discoveryError = discoveryError,
                discoveryMessage = discoveryMessage,
                transferError = transferError,
                progress = progress,
                pairingCode = pairingCode,
                isOfferApprovalPending = offerApprovalPending,
                publicName = publicName,
                shortDeviceId = "AX-${discovery.currentId().takeLast(3).uppercase()}",
                themeMode = themeMode,
                customColor1 = customColor1,
                customColor2 = customColor2,
                needsFirstLaunchName = needsFirstLaunchName,
                pickerVisible = pickerVisible,
                historyVisible = historyVisible,
                settingsVisible = settingsVisible,
                historyEntries = historyEntries,
                nfcAvailability = nfcAvailability,
                hasHce = nfcManager.hasHceSupport,
                customSaveLabel = customSaveLabel,
                onTab = { tab ->
                    if (tab != selectedTab && !connectRequested && !transferActive) {
                        selectedTab = tab
                        visualStage = TransferVisualStage.IDLE
                        transferError = null
                        if (tab == RECEIVE_TAB && discoveryEnabled) {
                            discovery.ensureReceiverGroupReady()
                        } else if (tab == SEND_TAB) {
                            discovery.leaveReceiverGroupIfIdle()
                        }
                        updateNfcState()
                    }
                },
                onSelectFiles = { launchFilePicker() },
                onConfirmPickerSelection = { chosen ->
                    pickerVisible = false
                    appendSelectedFiles(selectedFiles, chosen)
                    progress = null
                    transferError = null
                    val pendingPeer = pendingConnectPeer
                    val pendingNfc = pendingConnectViaNfc
                    pendingConnectPeer = null
                    pendingConnectViaNfc = false
                    val sendKept = pendingSendWithKeptPeer
                    pendingSendWithKeptPeer = false
                    if (selectedFiles.isNotEmpty()) {
                        if (pendingPeer != null) {
                            connectToPeer(pendingPeer, viaNfc = pendingNfc)
                        } else if (sendKept) {
                            startSendWithKeptPeer()
                        }
                    }
                },
                onOpenSystemDocuments = {
                    pickerVisible = false
                    inSystemPicker = true
                    pickFilesLauncher.launch(arrayOf("*/*"))
                },
                onClosePicker = { closePicker() },
                onRefreshPeers = {
                    if (!transferActive && !connectRequested) {
                        discovery.refresh()
                    }
                },
                onRemoveSelectedFile = { file ->
                    selectedFiles.remove(file)
                    progress = null
                },
                onRejectIncomingFile = { index -> transfers.rejectIncomingFile(index) },
                onConnectPeer = { peer -> connectToPeer(peer, viaNfc = false) },
                onSendWithKeptPeer = {
                    if (selectedFiles.isEmpty()) {
                        pendingSendWithKeptPeer = true
                        launchFilePicker()
                    } else {
                        startSendWithKeptPeer()
                    }
                },
                onConfirmPairing = {
                    pairingCode = null
                    transfers.respondToPairing(true)
                },
                onRejectPairing = {
                    pairingCode = null
                    transfers.respondToPairing(false)
                },
                onAcceptOffer = {
                    pairingCode = null
                    offerApprovalPending = false
                    transfers.respondToOffer(true)
                },
                onDeclineOffer = {
                    pairingCode = null
                    offerApprovalPending = false
                    transfers.respondToOffer(false)
                },
                onOutboundWaveFinished = {
                    transfers.notifySenderWaveCompleted()
                    if (transferActive && visualStage == TransferVisualStage.TAP_OUTBOUND_WAVE) {
                        visualStage = TransferVisualStage.TRANSFERRING
                    }
                },
                onInboundWaveExpanded = {
                    // Incoming file cards are now allowed to reveal; if transfer already started, transition cleanly
                },
                onCancelTransfer = {
                    if (!cancellationPending) {
                        clearConnectionTimeout()
                        cancellationPending = transferActive
                        transfers.cancel()
                        discovery.disconnect()
                        if (!cancellationPending) {
                            connectRequested = false
                            transportStarted = false
                            transferActive = false
                            visualStage = TransferVisualStage.IDLE
                            transferError = "You cancelled the transfer"
                        }
                    }
                },
                onSendMore = {
                    resetToIdle(keepSenderConnection = true)
                    selectedTab = SEND_TAB
                },
                onShareFilesFromReceive = {
                    discovery.disconnect()
                    resetToIdle(keepSenderConnection = false)
                    selectedTab = SEND_TAB
                },
                onBackToMenu = {
                    discovery.disconnect()
                    resetToIdle(keepSenderConnection = false)
                },
                onEditIdentity = ::updatePublicName,
                onOpenHistory = {
                    historyEntries = history.recent()
                    historyVisible = true
                },
                onOpenHistoryFile = ::openHistoryEntry,
                onCloseHistory = { historyVisible = false },
                onOpenSettings = {
                    nfcAvailability = nfcManager.availability()
                    settingsVisible = true
                },
                onCloseSettings = { settingsVisible = false },
                onSelectTheme = { mode ->
                    themeMode = mode
                    appPrefs.edit().putString("theme_mode", mode.key).apply()
                },
                onUpdateCustomColors = { c1, c2 ->
                    customColor1 = c1
                    customColor2 = c2
                    appPrefs.edit()
                        .putInt("custom_color_1", c1.toArgb())
                        .putInt("custom_color_2", c2.toArgb())
                        .apply()
                },
                onChooseSaveFolder = {
                    inSystemPicker = true
                    pickFolderLauncher.launch(null)
                },
                onResetSaveFolder = {
                    transfers.setDestinationTree(null)
                    customSaveLabel = null
                    appPrefs.edit().remove("save_tree").apply()
                },
                onOpenNfcSettings = { openSettings(Settings.ACTION_NFC_SETTINGS) },
                onResolveDiscoveryError = ::resolveDiscoveryError
            )
        }
    }

    override fun onResume() {
        super.onResume()
        nfcForeground = true
        hideStatusBar()
        inSystemPicker = false
        nfcAvailability = nfcManager.availability()
        if (locationSettingsPending) {
            locationSettingsPending = false
            discovery.stop()
        }
        if (!transferActive && !connectRequested) {
            requestDiscovery()
            discovery.recoverWifiState()
            if (selectedTab == RECEIVE_TAB && discoveryEnabled) {
                discovery.ensureReceiverGroupReady()
            }
        }
        updateNfcState()
    }

    override fun onPause() {
        nfcForeground = false
        nfcManager.disableReaderMode(this)
        nfcManager.updateReceiveEmulation(this, false, null)
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            updateNfcState()
        }
    }

    override fun onStop() {
        if (!inSystemPicker && !transferActive && !connectRequested) {
            discovery.stop()
        }
        super.onStop()
    }

    override fun onDestroy() {
        clearConnectionTimeout()
        mainHandler.removeCallbacksAndMessages(null)
        discovery.stop()
        transfers.close()
        history.close()
        super.onDestroy()
    }

    private fun resetToIdle(keepSenderConnection: Boolean = false) {
        visualStage = TransferVisualStage.IDLE
        transferError = null
        progress = null
        pairingCode = null
        offerApprovalPending = false
        if (!keepSenderConnection) {
            keptConnectedPeer = null
            keptConnectionInfo = null
            connectedPeerLabel = null
        }
        incomingFiles.clear()
        completedFiles = emptyList()
        completedTotalBytes = 0L
        updateNfcState()
    }

    private fun updateNfcState() {
        nfcAvailability = nfcManager.availability()
        if (!nfcForeground || nfcAvailability != NfcAvailability.READY) {
            nfcManager.disableReaderMode(this)
            nfcManager.updateReceiveEmulation(this, false, null)
            return
        }
        if (selectedTab == RECEIVE_TAB && visualStage == TransferVisualStage.IDLE && !transferActive) {
            nfcManager.disableReaderMode(this)
            if (!discoveryEnabled || !discovery.isReceiverGroupReady) {
                nfcManager.updateReceiveEmulation(this, false, null)
                return
            }
            val payload = AuxiNfcPayload(
                peerId = discovery.currentId(),
                keyFingerprint = discovery.currentKeyMaterial().fingerprint,
                displayName = publicName,
                wifiAddress = discovery.currentWifiAddress(),
                wifiDeviceName = discovery.currentWifiDeviceName(),
                groupSsid = discovery.currentGroupSsid(),
                groupPassphrase = discovery.currentGroupPassphrase()
            )
            nfcManager.updateReceiveEmulation(this, true, payload)
        } else if (selectedTab == SEND_TAB && visualStage == TransferVisualStage.IDLE && !transferActive) {
            nfcManager.updateReceiveEmulation(this, false, null)
            nfcManager.enableSenderReaderMode(
                activity = this,
                onPeerTapped = { payload ->
                    window.decorView.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
                    val existing = peers.firstOrNull { it.id == payload.peerId }
                    val resolvedAddress = payload.wifiAddress
                        ?: existing?.wifiAddress
                        ?: discovery.resolveWifiAddressForPeer(payload.peerId, payload.wifiDeviceName)
                    val targetPeer = existing?.copy(
                        viaNfc = true,
                        keyFingerprint = payload.keyFingerprint,
                        wifiAddress = resolvedAddress,
                        wifiDeviceName = payload.wifiDeviceName ?: existing.wifiDeviceName,
                        groupSsid = payload.groupSsid,
                        groupPassphrase = payload.groupPassphrase
                    ) ?: AuxiPeer(
                        id = payload.peerId,
                        wifiDevice = null,
                        rssi = -40,
                        keyFingerprint = payload.keyFingerprint,
                        displayName = payload.displayName,
                        wifiAddress = resolvedAddress,
                        wifiDeviceName = payload.wifiDeviceName,
                        groupSsid = payload.groupSsid,
                        groupPassphrase = payload.groupPassphrase,
                        connectionState = PeerConnectionState.SELECTED,
                        viaNfc = true
                    )
                    connectToPeer(targetPeer, viaNfc = true)
                },
                onError = { msg -> transferError = msg }
            )
        } else {
            nfcManager.disableReaderMode(this)
            nfcManager.updateReceiveEmulation(this, false, null)
        }
    }

    private fun requestDiscovery() {
        val missing = requiredPermissions().filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) {
            discoveryEnabled = false
            discoveryError = "permission_missing"
            discoveryMessage = "Allow Nearby devices access to find AUXI phones."
            if (!autoPermissionPrompted) {
                autoPermissionPrompted = true
                requestPermissionsLauncher.launch(missing.toTypedArray())
            }
            return
        }
        enableBluetoothAndStart()
    }

    private fun resolveDiscoveryError(errorCode: String) {
        when {
            errorCode.startsWith("permission") -> {
                val missing = requiredPermissions().filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
                if (missing.isNotEmpty()) requestPermissionsLauncher.launch(missing.toTypedArray())
            }
            errorCode == "bluetooth_disabled" -> {
                try {
                    enableBluetoothLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                } catch (_: Exception) {
                    openSettings(Settings.ACTION_BLUETOOTH_SETTINGS)
                }
            }
            errorCode == "wifi_disabled" -> openSettings(Settings.ACTION_WIFI_SETTINGS)
            errorCode == "location_disabled" -> {
                locationSettingsPending = true
                openSettings(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            }
            else -> requestDiscovery()
        }
    }

    private fun requiredPermissions(): Array<String> = when {
        Build.VERSION.SDK_INT >= 33 -> arrayOf(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_ADVERTISE,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.NEARBY_WIFI_DEVICES
        )
        Build.VERSION.SDK_INT >= 31 -> arrayOf(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_ADVERTISE,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.ACCESS_FINE_LOCATION
        )
        else -> arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    private fun enableBluetoothAndStart() {
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        discoveryEnabled = true
        discoveryError = null
        discoveryMessage = if (adapter != null && adapter.isEnabled) {
            "Searching nearby…"
        } else {
            "Searching via Wi-Fi Direct…"
        }
        discovery.start()
        if (selectedTab == RECEIVE_TAB) {
            discovery.ensureReceiverGroupReady()
        }
    }

    private fun launchFilePicker() {
        pickerVisible = true
    }

    private fun closePicker() {
        pickerVisible = false
        pendingConnectPeer = null
        pendingConnectViaNfc = false
        pendingSendWithKeptPeer = false
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("view_tab", selectedTab)
        outState.putStringArrayList("pending_share", ArrayList(pendingSharedUris.map(Uri::toString)))
        outState.putParcelableArrayList("selected_files", ArrayList(selectedFiles.mapNotNull { file ->
            val uri = file.uri ?: return@mapNotNull null
            Bundle().apply {
                putString("uri", uri.toString())
                putString("name", file.name)
                putString("mime", file.mimeType)
                putLong("size", file.size)
                putString("preview_package", file.previewPackageName)
            }
        }))
    }

    private fun handleShareIntent(intent: Intent?) {
        val action = intent?.action ?: return
        val incomingUris = when (action) {
            Intent.ACTION_SEND -> {
                val single = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                listOfNotNull(single)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val list = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                }
                list.orEmpty()
            }
            else -> emptyList()
        }
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return
        val clipUris = (0 until (intent.clipData?.itemCount ?: 0)).mapNotNull { index ->
            intent.clipData?.getItemAt(index)?.uri
        }
        val sharedUris = (incomingUris + clipUris).distinct()
        if (sharedUris.isEmpty()) return
        sharedUris.forEach { uri ->
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) { }
        }
        intent.action = Intent.ACTION_MAIN
        pendingSharedUris = mergePendingShares(pendingSharedUris, sharedUris)
        if (!connectRequested && !transferActive) consumePendingShare()
    }

    private fun consumePendingShare() {
        if (pendingSharedUris.isEmpty() || connectRequested || transferActive) return
        val files = pendingSharedUris.mapNotNull(::readSelectedFile)
        pendingSharedUris = emptyList()
        if (files.isEmpty()) return
        pickerVisible = false
        historyVisible = false
        settingsVisible = false
        selectedTab = SEND_TAB
        visualStage = TransferVisualStage.IDLE
        transferError = null
        progress = null
        appendSelectedFiles(selectedFiles, files)
    }

    private fun connectToPeer(peer: AuxiPeer, viaNfc: Boolean) {
        if (connectRequested || transferActive || transportStarted || (pendingConnectPeer != null && pickerVisible)) return
        if (selectedTab == SEND_TAB && selectedFiles.isEmpty()) {
            pendingConnectPeer = peer
            pendingConnectViaNfc = viaNfc
            if (viaNfc) {
                discoveryMessage = "NFC paired with ${peer.displayName} — select files to send"
            }
            launchFilePicker()
            return
        }
        validateOutgoingFileSizes(selectedFiles)?.let {
            transferError = it
            return
        }
        AuxiDiagnostics.startSession(if (viaNfc) "nfc_connect" else "manual_connect")
        AuxiDiagnostics.record(
            AuxiDiagnostics.Component.SESSION,
            "CONNECT_TO_PEER",
            "peer=${peer.id} viaNfc=$viaNfc hasSsid=${!peer.groupSsid.isNullOrBlank()} hasMac=${!peer.wifiAddress.isNullOrBlank()}"
        )
        clearConnectionTimeout()
        selectedPeer = peer
        pairedViaNfc = viaNfc
        connectRequested = true
        transportStarted = false
        transferActive = false
        transferError = null
        progress = null
        connectedPeerLabel = peer.displayName.ifBlank { "Unknown device" }
        scheduleConnectionTimeout()
        discovery.connect(peer)
    }

    private fun startSendWithKeptPeer() {
        val info = keptConnectionInfo
        val target = keptConnectedPeer
        if (info == null || target == null) {
            keptConnectedPeer = null
            keptConnectionInfo = null
            transferError = "Connection closed. Select a nearby device again."
            return
        }
        if (selectedFiles.isEmpty()) return
        validateOutgoingFileSizes(selectedFiles)?.let {
            transferError = it
            return
        }
        transportStarted = true
        transferActive = true
        transferError = null
        progress = null
        connectedPeerLabel = target.displayName.ifBlank { "Unknown device" }
        transfers.startSender(
            info = info,
            files = selectedFiles.toList(),
            localId = discovery.currentId(),
            localKey = discovery.currentKeyMaterial(),
            peerLabel = target.displayName.ifBlank { "Unknown device" },
            targetPeerId = target.id,
            targetKeyFingerprint = target.keyFingerprint,
            pairedViaNfc = false
        )
    }

    private fun handleConnectionInfo(
        info: WifiP2pInfo,
        remotePeerId: String?,
        remoteKeyFingerprint: String?,
        remoteDisplayName: String?
    ) {
        if (transportStarted) return
        if (selectedTab == SEND_TAB && connectRequested) {
            clearConnectionTimeout()
            val target = selectedPeer
            if (target == null || (remotePeerId != null && target.id != remotePeerId) ||
                (remoteKeyFingerprint != null && target.keyFingerprint.isNotEmpty() && target.keyFingerprint != remoteKeyFingerprint)
            ) {
                transferError = "Connected device did not match the selected peer."
                connectRequested = false
                discovery.disconnect()
                return
            }
            val resolvedFingerprint = target.keyFingerprint.ifEmpty { remoteKeyFingerprint.orEmpty() }
            val resolvedTarget = target.copy(keyFingerprint = resolvedFingerprint)
            selectedPeer = resolvedTarget
            keptConnectionInfo = info
            transportStarted = true
            transferActive = true
            connectedPeerLabel = resolvedTarget.displayName.ifBlank { "Unknown device" }
            transfers.startSender(
                info = info,
                files = selectedFiles.toList(),
                localId = discovery.currentId(),
                localKey = discovery.currentKeyMaterial(),
                peerLabel = resolvedTarget.displayName.ifBlank { "Unknown device" },
                targetPeerId = resolvedTarget.id,
                targetKeyFingerprint = resolvedFingerprint,
                pairedViaNfc = pairedViaNfc
            )
        } else if (selectedTab == RECEIVE_TAB && discoveryEnabled) {
            transportStarted = true
            transferActive = true
            transferError = null
            connectedPeerLabel = remoteDisplayName?.takeIf { it.isNotBlank() } ?: "Unknown device"
            transfers.startReceiver(
                info = info,
                localId = discovery.currentId(),
                localKey = discovery.currentKeyMaterial(),
                expectedSenderId = remotePeerId,
                expectedKeyFingerprint = remoteKeyFingerprint,
                expectedSenderName = remoteDisplayName,
                pairedViaNfc = pairedViaNfc
            )
        }
    }

    private fun readSelectedFile(uri: Uri): SelectedFile? = try {
        var name = "AUXI-file"
        var size = -1L
        contentResolver.query(
            uri,
            arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE),
            null,
            null,
            null
        )?.use { cursor ->
            if (!cursor.moveToFirst()) return null
            val nameIndex = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            val sizeIndex = cursor.getColumnIndex(android.provider.OpenableColumns.SIZE)
            if (nameIndex >= 0) name = cursor.getString(nameIndex) ?: name
            if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) size = cursor.getLong(sizeIndex)
        }
        if (name == "AUXI-file") name = uri.lastPathSegment?.substringAfterLast('/') ?: name
        SelectedFile(uri, name.take(240), contentResolver.getType(uri) ?: "application/octet-stream", size)
    } catch (_: Exception) {
        null
    }

    private fun openHistoryEntry(entry: HistoryEntry) {
        val uriString = entry.fileUri
        if (uriString.isNullOrBlank()) {
            android.widget.Toast.makeText(this, "File location is unavailable.", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val uri = Uri.parse(uriString)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, entry.mimeType.ifBlank { "*/*" })
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(intent)
        } catch (_: android.content.ActivityNotFoundException) {
            android.widget.Toast.makeText(this, "No app available to open this file type.", android.widget.Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            android.widget.Toast.makeText(this, "This file was moved or deleted.", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private fun updatePublicName(value: String) {
        val validated = DisplayNameValidator.validate(value)
        if (!validated.isValid) return
        publicName = discovery.updateDisplayName(validated.normalized)
        getSharedPreferences("auxi_identity", MODE_PRIVATE).edit().putBoolean("display_name_set", true).apply()
        needsFirstLaunchName = false
        if (!transferActive && !connectRequested && discoveryEnabled) {
            discovery.stop()
            discovery.start()
            if (selectedTab == RECEIVE_TAB) {
                discovery.ensureReceiverGroupReady()
            }
        }
        updateNfcState()
    }

    private fun openSettings(action: String) {
        try {
            startActivity(Intent(action))
        } catch (_: Exception) {
            discoveryError = "settings_unavailable"
        }
    }

    private fun hideStatusBar() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.statusBars())
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    private fun onUi(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else mainHandler.post(action)
    }

    companion object {
        private const val SEND_TAB = 0
        private const val RECEIVE_TAB = 1
        private const val P2P_CONNECT_TIMEOUT_MS = 35_000L
    }
}
