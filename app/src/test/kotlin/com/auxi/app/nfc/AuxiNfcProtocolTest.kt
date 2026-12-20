package com.auxi.app.nfc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuxiNfcProtocolTest {
    @Test
    fun payloadEncodesAndDecodesCleanly() {
        val original = AuxiNfcPayload(
            peerId = "0123456789abcdef",
            keyFingerprint = "a1b2c3d4e5f60718293a4b5c6d7e8f",
            displayName = "auxi-def",
            wifiAddress = "02:11:22:33:44:55",
            wifiDeviceName = "Pixel 8",
            groupSsid = "DIRECT-ab-auxi",
            groupPassphrase = "passphrase123"
        )
        val encoded = original.encode()
        val decoded = AuxiNfcPayload.decode(encoded)
        assertNotNull(decoded)
        assertEquals(original, decoded)
    }

    @Test
    fun invalidPayloadsAreRejected() {
        assertNull(AuxiNfcPayload.decode(byteArrayOf()))
        assertNull(AuxiNfcPayload.decode("OTHER|0123456789abcdef|${"a".repeat(30)}|bWlsbwo|".toByteArray()))
        assertNull(AuxiNfcPayload.decode("AUXI1|short|${"a".repeat(30)}|bWlsbwo|".toByteArray()))
        assertNull(AuxiNfcPayload.decode("AUXI1|0123456789abcdef|badfp|bWlsbwo|".toByteArray()))
    }

    @Test
    fun apduCommandsAndStatusWordsMatchSpec() {
        assertTrue(AuxiApdu.isSelectAuxiAid(AuxiApdu.SELECT_APDU))
        assertFalse(AuxiApdu.isSelectAuxiAid(byteArrayOf(0x00, 0xA4.toByte(), 0x04, 0x00, 0x02, 0x01, 0x02)))
        assertTrue(AuxiApdu.isGetIdentity(AuxiApdu.GET_IDENTITY_APDU))
        assertFalse(AuxiApdu.isGetIdentity(AuxiApdu.SELECT_APDU))

        val okResp = "test".toByteArray() + AuxiApdu.SW_OK
        assertTrue(AuxiApdu.isSuccessResponse(okResp))
        assertEquals("9000", AuxiApdu.statusWordHex(okResp))
        assertEquals("6985", AuxiApdu.statusWordHex(AuxiApdu.SW_CONDITIONS_NOT_SATISFIED))
        assertEquals("6A82", AuxiApdu.statusWordHex(AuxiApdu.SW_FILE_NOT_FOUND))
        assertEquals("NONE", AuxiApdu.statusWordHex(byteArrayOf(0x90.toByte())))
        assertEquals("test", String(AuxiApdu.stripStatusWord(okResp)))
        assertFalse(AuxiApdu.isSuccessResponse(AuxiApdu.SW_CONDITIONS_NOT_SATISFIED))
    }
}
