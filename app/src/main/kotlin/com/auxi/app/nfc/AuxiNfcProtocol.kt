package com.auxi.app.nfc

import java.nio.charset.StandardCharsets
import java.util.Base64

enum class NfcAvailability {
    UNAVAILABLE,
    DISABLED,
    READY
}

data class AuxiNfcPayload(
    val peerId: String,
    val keyFingerprint: String,
    val displayName: String,
    val wifiAddress: String? = null,
    val wifiDeviceName: String? = null,
    val groupSsid: String? = null,
    val groupPassphrase: String? = null
) {
    fun encode(): ByteArray {
        val encoder = Base64.getUrlEncoder().withoutPadding()
        val safeName = encoder.encodeToString(displayName.trim().take(24).ifBlank { "auxi" }.toByteArray(StandardCharsets.UTF_8))
        val mac = wifiAddress?.trim().orEmpty()
        val p2pName = wifiDeviceName?.trim()?.take(32)?.let {
            encoder.encodeToString(it.toByteArray(StandardCharsets.UTF_8))
        }.orEmpty()
        val ssid = groupSsid?.trim()?.take(64)?.let {
            encoder.encodeToString(it.toByteArray(StandardCharsets.UTF_8))
        }.orEmpty()
        val pass = groupPassphrase?.trim()?.take(64)?.let {
            encoder.encodeToString(it.toByteArray(StandardCharsets.UTF_8))
        }.orEmpty()
        return "AUXI1|$peerId|$keyFingerprint|$safeName|$mac|$p2pName|$ssid|$pass".toByteArray(StandardCharsets.UTF_8)
    }

    companion object {
        private val ID_REGEX = Regex("[0-9a-f]{16}")
        private val FP_REGEX = Regex("[0-9a-f]{30}")
        private val MAC_REGEX = Regex("([0-9a-fA-F]{2}:){5}[0-9a-fA-F]{2}")

        private fun decodeField(raw: String?, maxLen: Int): String? {
            if (raw.isNullOrBlank()) return null
            return try {
                String(Base64.getUrlDecoder().decode(raw), StandardCharsets.UTF_8)
                    .replace(Regex("[\\u0000-\\u001f]"), " ")
                    .trim()
                    .take(maxLen)
                    .ifBlank { null }
            } catch (_: Exception) {
                null
            }
        }

        fun decode(bytes: ByteArray): AuxiNfcPayload? {
            if (bytes.isEmpty() || bytes.size > 512) return null
            val raw = String(bytes, StandardCharsets.UTF_8)
            val parts = raw.split('|')
            if (parts.size < 4 || parts[0] != "AUXI1") return null
            val id = parts[1].lowercase()
            val fp = parts[2].lowercase()
            if (!id.matches(ID_REGEX) || !fp.matches(FP_REGEX)) return null
            val name = decodeField(parts[3], 24) ?: "auxi"
            val mac = parts.getOrNull(4)?.takeIf { it.matches(MAC_REGEX) }
            val p2pName = decodeField(parts.getOrNull(5), 32)
            val ssid = decodeField(parts.getOrNull(6), 64)
            val pass = decodeField(parts.getOrNull(7), 64)
            return AuxiNfcPayload(id, fp, name, mac, p2pName, ssid, pass)
        }
    }
}

object AuxiApdu {
    val AUXI_AID = byteArrayOf(0xF0.toByte(), 0x41, 0x55, 0x58, 0x49, 0x01)
    val SW_OK = byteArrayOf(0x90.toByte(), 0x00)
    val SW_CONDITIONS_NOT_SATISFIED = byteArrayOf(0x69, 0x85.toByte())
    val SW_INS_NOT_SUPPORTED = byteArrayOf(0x6D, 0x00)
    val SW_FILE_NOT_FOUND = byteArrayOf(0x6A, 0x82.toByte())

    val SELECT_APDU: ByteArray = byteArrayOf(
        0x00, 0xA4.toByte(), 0x04, 0x00,
        AUXI_AID.size.toByte()
    ) + AUXI_AID

    val GET_IDENTITY_APDU: ByteArray = byteArrayOf(
        0x80.toByte(), 0xCA.toByte(), 0x00, 0x00, 0x00
    )

    fun isSelectAuxiAid(apdu: ByteArray): Boolean {
        if (apdu.size < 5 + AUXI_AID.size) return false
        if (apdu[0] != 0x00.toByte() || apdu[1] != 0xA4.toByte() || apdu[2] != 0x04.toByte()) return false
        val lc = apdu[4].toInt() and 0xFF
        if (lc != AUXI_AID.size || apdu.size < 5 + lc) return false
        return apdu.sliceArray(5 until 5 + lc).contentEquals(AUXI_AID)
    }

    fun isGetIdentity(apdu: ByteArray): Boolean {
        return apdu.size >= 4 &&
            apdu[0] == 0x80.toByte() &&
            apdu[1] == 0xCA.toByte() &&
            apdu[2] == 0x00.toByte() &&
            apdu[3] == 0x00.toByte()
    }

    fun isSuccessResponse(response: ByteArray): Boolean {
        return response.size >= 2 &&
            response[response.size - 2] == SW_OK[0] &&
            response[response.size - 1] == SW_OK[1]
    }

    fun stripStatusWord(response: ByteArray): ByteArray {
        return if (response.size >= 2) response.copyOfRange(0, response.size - 2) else ByteArray(0)
    }

    fun statusWordHex(response: ByteArray): String {
        if (response.size < 2) return "NONE"
        return "%02X%02X".format(response[response.size - 2], response[response.size - 1])
    }
}
