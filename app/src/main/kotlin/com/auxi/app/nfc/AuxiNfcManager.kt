package com.auxi.app.nfc

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.nfc.NfcAdapter
import android.nfc.cardemulation.CardEmulation
import android.nfc.tech.IsoDep
import android.os.Bundle
import android.util.Log
import com.auxi.app.diagnostics.AuxiDiagnostics

/**
 * Manages hardware NFC capability detection, HCE receive state, and ReaderMode tag reading.
 */
class AuxiNfcManager(context: Context) {
    private val app = context.applicationContext
    private val adapter: NfcAdapter? = NfcAdapter.getDefaultAdapter(app)
    private val cardEmulation: CardEmulation? = adapter?.let {
        try { CardEmulation.getInstance(it) } catch (_: Exception) { null }
    }
    private val hceComponent = ComponentName(app, AuxiHceService::class.java)
    @Volatile private var readerModeActive = false
    @Volatile private var preferredServiceActive = false

    init {
        AuxiDiagnostics.record(
            AuxiDiagnostics.Component.NFC,
            "NFC_CAPABILITIES",
            "hasHardware=$hasHardware hasHce=$hasHceSupport avail=${availability()}"
        )
    }

    val hasHardware: Boolean
        get() = adapter != null && app.packageManager.hasSystemFeature(PackageManager.FEATURE_NFC)

    val hasHceSupport: Boolean
        get() = hasHardware && app.packageManager.hasSystemFeature(PackageManager.FEATURE_NFC_HOST_CARD_EMULATION)

    fun availability(): NfcAvailability = when {
        !hasHardware || adapter == null -> NfcAvailability.UNAVAILABLE
        !adapter.isEnabled -> NfcAvailability.DISABLED
        else -> NfcAvailability.READY
    }

    fun updateReceiveEmulation(activity: Activity?, active: Boolean, payload: AuxiNfcPayload?) {
        val avail = availability()
        val shouldActivate = active && avail == NfcAvailability.READY && hasHceSupport && payload != null
        AuxiHceService.receiveActive = shouldActivate
        AuxiHceService.activePayload = if (shouldActivate) payload else null
        if (activity != null && hasHceSupport) {
            try {
                if (shouldActivate) {
                    if (!preferredServiceActive) {
                        val preferred = cardEmulation?.setPreferredService(activity, hceComponent) ?: false
                        preferredServiceActive = preferred
                        AuxiDiagnostics.record(
                            AuxiDiagnostics.Component.NFC,
                            "HCE_RECEIVE_ENABLED",
                            "preferred=$preferred hasSsid=${!payload?.groupSsid.isNullOrBlank()} hasMac=${!payload?.wifiAddress.isNullOrBlank()}"
                        )
                    }
                } else {
                    if (preferredServiceActive) {
                        val unset = cardEmulation?.unsetPreferredService(activity) ?: false
                        preferredServiceActive = false
                        AuxiDiagnostics.record(
                            AuxiDiagnostics.Component.NFC,
                            "HCE_RECEIVE_DISABLED",
                            "unset=$unset"
                        )
                    } else if (active) {
                        AuxiDiagnostics.record(
                            AuxiDiagnostics.Component.NFC,
                            "HCE_RECEIVE_SKIPPED",
                            "avail=$avail hce=$hasHceSupport hasPayload=${payload != null}"
                        )
                    }
                }
            } catch (e: Exception) {
                Log.d(TAG, "Preferred HCE service update skipped", e)
                AuxiDiagnostics.recordError(AuxiDiagnostics.Component.NFC, "HCE_PREFERRED_ERROR", throwable = e)
            }
        }
    }

    fun enableSenderReaderMode(
        activity: Activity,
        onPeerTapped: (AuxiNfcPayload) -> Unit,
        onError: (String) -> Unit
    ) {
        val nfc = adapter ?: return
        if (!nfc.isEnabled || readerModeActive) return
        val flags = NfcAdapter.FLAG_READER_NFC_A or
            NfcAdapter.FLAG_READER_NFC_B or
            NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK
        val options = Bundle().apply {
            putInt(NfcAdapter.EXTRA_READER_PRESENCE_CHECK_DELAY, 3000)
        }
        try {
            nfc.enableReaderMode(activity, { tag ->
                val startMs = System.currentTimeMillis()
                val sid = AuxiDiagnostics.startSession("nfc_tap")
                val techs = tag.techList.joinToString()
                Log.i(TAG, "NFC tag discovered: $techs")
                AuxiDiagnostics.record(AuxiDiagnostics.Component.NFC, "TAG_DISCOVERED", "techs=$techs", sid)
                val isoDep = IsoDep.get(tag)
                if (isoDep == null) {
                    AuxiDiagnostics.recordError(AuxiDiagnostics.Component.NFC, "ISODEP_UNSUPPORTED", "techs=$techs", sessionId = sid)
                    activity.runOnUiThread {
                        onError("Could not read AUXI NFC tag. Keep both phones unlocked on AUXI and align rear NFC antennas.")
                    }
                    return@enableReaderMode
                }
                try {
                    isoDep.timeout = 3000
                    isoDep.connect()
                    val selectResp = isoDep.transceive(AuxiApdu.SELECT_APDU)
                    val selectSw = AuxiApdu.statusWordHex(selectResp)
                    AuxiDiagnostics.record(AuxiDiagnostics.Component.NFC, "APDU_SELECT_RESP", "sw=$selectSw len=${selectResp.size}", sid)
                    if (!AuxiApdu.isSuccessResponse(selectResp)) {
                        Log.w(TAG, "SELECT AID failed: sw=$selectSw")
                        val msg = when (selectSw) {
                            "6985" -> "Switch the other phone to Receive to pair via NFC."
                            "6A82" -> "Open AUXI Receive on the other phone before tapping."
                            else -> "NFC pairing rejected by the other phone (SW $selectSw)."
                        }
                        activity.runOnUiThread { onError(msg) }
                        return@enableReaderMode
                    }
                    val idResp = isoDep.transceive(AuxiApdu.GET_IDENTITY_APDU)
                    val idSw = AuxiApdu.statusWordHex(idResp)
                    val durationMs = System.currentTimeMillis() - startMs
                    AuxiDiagnostics.record(
                        AuxiDiagnostics.Component.NFC,
                        "APDU_IDENTITY_RESP",
                        "sw=$idSw len=${idResp.size} durationMs=$durationMs",
                        sid
                    )
                    if (!AuxiApdu.isSuccessResponse(idResp)) {
                        Log.w(TAG, "GET_IDENTITY failed: sw=$idSw")
                        activity.runOnUiThread { onError("Receiver is not ready for AUXI NFC pairing.") }
                        return@enableReaderMode
                    }
                    val payload = AuxiNfcPayload.decode(AuxiApdu.stripStatusWord(idResp))
                    if (payload != null) {
                        Log.i(TAG, "NFC identity received for peer=${payload.peerId} name=${payload.displayName}")
                        AuxiDiagnostics.record(
                            AuxiDiagnostics.Component.NFC,
                            "NFC_BOOTSTRAP_OK",
                            "peer=${payload.peerId} hasSsid=${!payload.groupSsid.isNullOrBlank()} hasMac=${!payload.wifiAddress.isNullOrBlank()} durationMs=$durationMs",
                            sid
                        )
                        activity.runOnUiThread { onPeerTapped(payload) }
                    } else {
                        Log.w(TAG, "Invalid AUXI NFC identity payload")
                        AuxiDiagnostics.recordError(AuxiDiagnostics.Component.NFC, "NFC_PAYLOAD_INVALID", sessionId = sid)
                        activity.runOnUiThread { onError("Invalid AUXI NFC identity payload.") }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "NFC IsoDep exchange failed: ${e.message}", e)
                    AuxiDiagnostics.recordError(AuxiDiagnostics.Component.NFC, "ISODEP_EXCHANGE_FAILED", throwable = e, sessionId = sid)
                    activity.runOnUiThread { onError("Hold phones together slightly longer to complete NFC tap.") }
                } finally {
                    try { isoDep.close() } catch (_: Exception) { }
                }
            }, flags, options)
            if (!readerModeActive) {
                readerModeActive = true
                AuxiDiagnostics.record(AuxiDiagnostics.Component.NFC, "READER_MODE_ENABLED")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not enable NFC reader mode", e)
            AuxiDiagnostics.recordError(AuxiDiagnostics.Component.NFC, "READER_MODE_ERROR", throwable = e)
        }
    }

    fun disableReaderMode(activity: Activity) {
        try {
            adapter?.disableReaderMode(activity)
            if (readerModeActive) {
                readerModeActive = false
                AuxiDiagnostics.record(AuxiDiagnostics.Component.NFC, "READER_MODE_DISABLED")
            }
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val TAG = "AUXI.NFC"
    }
}
