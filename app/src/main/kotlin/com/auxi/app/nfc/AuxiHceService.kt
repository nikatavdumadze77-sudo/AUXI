package com.auxi.app.nfc

import android.nfc.cardemulation.HostApduService
import android.os.Bundle
import com.auxi.app.diagnostics.AuxiDiagnostics

/**
 * Host Card Emulation (HCE) service for AUXI out-of-band NFC pairing.
 * Active only when the app is in Receive mode and ready to accept an incoming tap.
 */
class AuxiHceService : HostApduService() {
    override fun processCommandApdu(commandApdu: ByteArray?, extras: Bundle?): ByteArray {
        if (commandApdu == null) {
            AuxiDiagnostics.recordError(AuxiDiagnostics.Component.NFC, "HCE_APDU_NULL")
            return AuxiApdu.SW_CONDITIONS_NOT_SATISFIED
        }
        val payload = activePayload
        if (!receiveActive || payload == null) {
            AuxiDiagnostics.record(
                AuxiDiagnostics.Component.NFC,
                "HCE_REJECT_NOT_READY",
                "receiveActive=$receiveActive hasPayload=${payload != null} cmdLen=${commandApdu.size}"
            )
            return AuxiApdu.SW_CONDITIONS_NOT_SATISFIED
        }
        return when {
            AuxiApdu.isSelectAuxiAid(commandApdu) -> {
                AuxiDiagnostics.record(
                    AuxiDiagnostics.Component.NFC,
                    "HCE_SELECT_AID_OK",
                    "peer=${payload.peerId} hasSsid=${!payload.groupSsid.isNullOrBlank()}"
                )
                AuxiApdu.SW_OK
            }
            AuxiApdu.isGetIdentity(commandApdu) -> {
                val encoded = payload.encode()
                AuxiDiagnostics.record(
                    AuxiDiagnostics.Component.NFC,
                    "HCE_GET_IDENTITY_OK",
                    "bytes=${encoded.size} hasSsid=${!payload.groupSsid.isNullOrBlank()} hasMac=${!payload.wifiAddress.isNullOrBlank()}"
                )
                encoded + AuxiApdu.SW_OK
            }
            else -> {
                val ins = commandApdu.getOrNull(1)?.let { "%02X".format(it) } ?: "--"
                AuxiDiagnostics.record(
                    AuxiDiagnostics.Component.NFC,
                    "HCE_UNSUPPORTED_INS",
                    "ins=$ins len=${commandApdu.size}"
                )
                AuxiApdu.SW_INS_NOT_SUPPORTED
            }
        }
    }

    override fun onDeactivated(reason: Int) {
        val label = when (reason) {
            DEACTIVATION_LINK_LOSS -> "LINK_LOSS"
            DEACTIVATION_DESELECTED -> "DESELECTED"
            else -> "UNKNOWN_$reason"
        }
        AuxiDiagnostics.record(AuxiDiagnostics.Component.NFC, "HCE_DEACTIVATED", "reason=$label")
    }

    companion object {
        @Volatile
        var receiveActive: Boolean = false

        @Volatile
        var activePayload: AuxiNfcPayload? = null
    }
}
