package com.auxi.app.transfer

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException

class PeerKeyMaterialTest {
    @Test
    fun peersDeriveMatchingAuthenticatedSessionKeys() {
        val sender = PeerKeyMaterial.generate()
        val receiver = PeerKeyMaterial.generate()
        val senderId = "0123456789abcdef"
        val receiverId = "fedcba9876543210"
        val senderSession = sender.establish(receiver.publicKey, senderId, receiverId)
        val receiverSession = receiver.establish(sender.publicKey, receiverId, senderId)

        assertTrue(receiverSession.matchesProof("sender", senderSession.proof("sender")))
        assertTrue(senderSession.matchesProof("receiver", receiverSession.proof("receiver")))
        assertTrue(senderSession.verificationCode().matches(Regex("[0-9]{6}")))
        assertTrue(senderSession.verificationCode() == receiverSession.verificationCode())
        assertFalse(senderSession.matchesProof("receiver", receiverSession.proof("sender")))
        assertTrue(sender.matchesFingerprint(sender.publicKey, sender.fingerprint))
        assertFalse(sender.matchesFingerprint(receiver.publicKey, sender.fingerprint))
    }

    @Test
    fun verificationCodeChangesWhenPeerIdentityChanges() {
        val local = PeerKeyMaterial.generate()
        val peerA = PeerKeyMaterial.generate()
        val peerB = PeerKeyMaterial.generate()

        val sessionA = local.establish(peerA.publicKey, "0123456789abcdef", "1111111111111111")
        val sessionB = local.establish(peerB.publicKey, "0123456789abcdef", "1111111111111111")

        assertFalse(sessionA.verificationCode() == sessionB.verificationCode())
    }

    @Test
    fun recordStreamsEncryptAndDecryptBothDirections() {
        val sender = PeerKeyMaterial.generate()
        val receiver = PeerKeyMaterial.generate()
        val senderSession = sender.establish(receiver.publicKey, "0123456789abcdef", "fedcba9876543210")
        val receiverSession = receiver.establish(sender.publicKey, "fedcba9876543210", "0123456789abcdef")
        val message = ByteArray(180_000) { (it % 239).toByte() }

        val senderWire = ByteArrayOutputStream()
        val (_, senderOutput) = senderSession.openStreams(ByteArrayInputStream(byteArrayOf()), senderWire, localIsSender = true)
        senderOutput.write(message, 0, 80_000)
        senderOutput.flush()
        senderOutput.write(message, 80_000, message.size - 80_000)
        senderOutput.close()
        val (receiverInput, _) = receiverSession.openStreams(ByteArrayInputStream(senderWire.toByteArray()), ByteArrayOutputStream(), localIsSender = false)
        assertArrayEquals(message, receiverInput.readBytes())

        val receiverWire = ByteArrayOutputStream()
        val (_, receiverOutput) = receiverSession.openStreams(ByteArrayInputStream(byteArrayOf()), receiverWire, localIsSender = false)
        receiverOutput.write(message.reversedArray())
        receiverOutput.close()
        val (senderInput, _) = senderSession.openStreams(ByteArrayInputStream(receiverWire.toByteArray()), ByteArrayOutputStream(), localIsSender = true)
        assertArrayEquals(message.reversedArray(), senderInput.readBytes())
    }

    @Test
    fun recordStreamRejectsModifiedCiphertext() {
        val sender = PeerKeyMaterial.generate()
        val receiver = PeerKeyMaterial.generate()
        val senderSession = sender.establish(receiver.publicKey, "0123456789abcdef", "fedcba9876543210")
        val receiverSession = receiver.establish(sender.publicKey, "fedcba9876543210", "0123456789abcdef")
        val wire = ByteArrayOutputStream()
        val (_, output) = senderSession.openStreams(ByteArrayInputStream(byteArrayOf()), wire, localIsSender = true)
        output.write("authenticated payload".toByteArray())
        output.close()
        val corrupted = wire.toByteArray().also { it[it.lastIndex] = (it.last().toInt() xor 0x01).toByte() }
        val (input, _) = receiverSession.openStreams(ByteArrayInputStream(corrupted), ByteArrayOutputStream(), localIsSender = false)

        try {
            input.readBytes()
            throw AssertionError("Modified ciphertext must fail authentication")
        } catch (_: IOException) {
            // Expected: GCM detects the changed ciphertext.
        }
    }
}
