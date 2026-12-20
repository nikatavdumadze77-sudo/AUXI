package com.auxi.app.transfer

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Ephemeral P-256 identity. Its truncated public-key hash is included in both discovery transports. */
class PeerKeyMaterial private constructor(private val keyPair: KeyPair) {
    val publicKey: ByteArray get() = keyPair.public.encoded.copyOf()
    val fingerprint: String by lazy { fingerprintOf(publicKey) }

    fun matchesFingerprint(encodedPublicKey: ByteArray, expectedHex: String): Boolean {
        if (!expectedHex.matches(FINGERPRINT_PATTERN)) return false
        val actual = fingerprintBytes(encodedPublicKey)
        val expected = decodeHex(expectedHex)
        return MessageDigest.isEqual(actual, expected)
    }

    fun establish(remoteEncodedPublicKey: ByteArray, localId: String, remoteId: String): SecurePeerSession {
        require(remoteEncodedPublicKey.size in 64..512) { "Invalid peer key length." }
        require(localId.matches(DEVICE_ID_PATTERN) && remoteId.matches(DEVICE_ID_PATTERN)) { "Invalid device identity." }
        val remote = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(remoteEncodedPublicKey))
        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(keyPair.private)
        agreement.doPhase(remote, true)
        val sharedSecret = agreement.generateSecret()
        val canonical = canonicalTranscript(localId, publicKey, remoteId, remoteEncodedPublicKey)
        val transcriptHash = MessageDigest.getInstance("SHA-256").digest(canonical)
        val extract = hmac(transcriptHash, sharedSecret)
        val confirmationKey = expand(extract, "AUXI v1 key confirmation")
        val senderToReceiver = expand(extract, "AUXI v1 sender to receiver")
        val receiverToSender = expand(extract, "AUXI v1 receiver to sender")
        sharedSecret.fill(0)
        extract.fill(0)
        return SecurePeerSession(transcriptHash, confirmationKey, senderToReceiver, receiverToSender)
    }

    companion object {
        const val FINGERPRINT_BYTES = 15
        private val FINGERPRINT_PATTERN = Regex("[0-9a-f]{30}")
        private val DEVICE_ID_PATTERN = Regex("[0-9a-f]{16}")

        fun generate(): PeerKeyMaterial {
            val generator = KeyPairGenerator.getInstance("EC")
            generator.initialize(ECGenParameterSpec("secp256r1"))
            return PeerKeyMaterial(generator.generateKeyPair())
        }

        private fun canonicalTranscript(localId: String, localKey: ByteArray, remoteId: String, remoteKey: ByteArray): ByteArray {
            val entries = listOf(localId to localKey, remoteId to remoteKey).sortedBy { it.first }
            val output = ByteArrayOutputStream()
            DataOutputStream(output).use { data ->
                data.write("AUXI-P256-v1".toByteArray(StandardCharsets.UTF_8))
                entries.forEach { (id, key) ->
                    data.writeUTF(id)
                    data.writeInt(key.size)
                    data.write(key)
                }
            }
            return output.toByteArray()
        }

        private fun fingerprintOf(encodedPublicKey: ByteArray): String =
            fingerprintBytes(encodedPublicKey).joinToString("") { "%02x".format(it) }

        private fun fingerprintBytes(encodedPublicKey: ByteArray): ByteArray =
            MessageDigest.getInstance("SHA-256").digest(encodedPublicKey).copyOf(FINGERPRINT_BYTES)

        private fun decodeHex(value: String): ByteArray = ByteArray(value.length / 2) { index ->
            value.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }

        private fun hmac(key: ByteArray, message: ByteArray): ByteArray {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(key, "HmacSHA256"))
            return mac.doFinal(message)
        }

        private fun expand(pseudorandomKey: ByteArray, info: String): ByteArray {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(pseudorandomKey, "HmacSHA256"))
            mac.update(info.toByteArray(StandardCharsets.UTF_8))
            mac.update(1.toByte())
            return mac.doFinal()
        }
    }
}

class SecurePeerSession internal constructor(
    private val transcriptHash: ByteArray,
    private val confirmationKey: ByteArray,
    private val senderToReceiver: ByteArray,
    private val receiverToSender: ByteArray
) {
    fun verificationCode(): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(confirmationKey, "HmacSHA256"))
        mac.update(transcriptHash)
        val bytes = mac.doFinal("AUXI v1 out-of-band verification".toByteArray(StandardCharsets.UTF_8))
        val value = (ByteBuffer.wrap(bytes).int.toLong() and 0x7fffffffL) % 1_000_000L
        bytes.fill(0)
        return "%06d".format(Locale.ROOT, value)
    }

    fun proof(role: String): ByteArray {
        require(role == "sender" || role == "receiver")
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(confirmationKey, "HmacSHA256"))
        mac.update(transcriptHash)
        mac.update(role.toByteArray(StandardCharsets.UTF_8))
        return mac.doFinal()
    }

    fun matchesProof(role: String, actual: ByteArray): Boolean = MessageDigest.isEqual(proof(role), actual)

    fun openStreams(input: InputStream, output: OutputStream, localIsSender: Boolean): Pair<InputStream, OutputStream> =
        if (localIsSender) {
            SecureRecordInputStream(input, receiverToSender) to SecureRecordOutputStream(output, senderToReceiver)
        } else {
            SecureRecordInputStream(input, senderToReceiver) to SecureRecordOutputStream(output, receiverToSender)
        }
}

private class SecureRecordOutputStream(private val destination: OutputStream, private val key: ByteArray) : OutputStream() {
    private val pending = ByteArrayOutputStream(MAX_RECORD_BYTES)
    private var sequence = 0L

    override fun write(value: Int) {
        pending.write(value)
        if (pending.size() >= MAX_RECORD_BYTES) flushRecord()
    }

    override fun write(buffer: ByteArray, offset: Int, length: Int) {
        if (offset < 0 || length < 0 || length > buffer.size - offset) throw IndexOutOfBoundsException()
        var cursor = offset
        var remaining = length
        while (remaining > 0) {
            val count = minOf(remaining, MAX_RECORD_BYTES - pending.size())
            pending.write(buffer, cursor, count)
            cursor += count
            remaining -= count
            if (pending.size() == MAX_RECORD_BYTES) flushRecord()
        }
    }

    override fun flush() {
        flushRecord()
    }

    override fun close() {
        flush()
    }

    private fun flushRecord() {
        if (pending.size() == 0) return
        val plain = pending.toByteArray()
        pending.reset()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce(sequence)))
        cipher.updateAAD(sequenceBytes(sequence))
        val encrypted = cipher.doFinal(plain)
        DataOutputStream(destination).apply {
            writeInt(encrypted.size)
            write(encrypted)
            flush()
        }
        sequence++
        plain.fill(0)
    }
}

private class SecureRecordInputStream(source: InputStream, private val key: ByteArray) : InputStream() {
    private val input = DataInputStream(source)
    private var sequence = 0L
    private var clear = ByteArray(0)
    private var offset = 0

    override fun read(): Int {
        if (!ensureRecord()) return -1
        return clear[offset++].toInt() and 0xff
    }

    override fun read(buffer: ByteArray, destinationOffset: Int, length: Int): Int {
        if (destinationOffset < 0 || length < 0 || length > buffer.size - destinationOffset) throw IndexOutOfBoundsException()
        if (length == 0) return 0
        if (!ensureRecord()) return -1
        val count = minOf(length, clear.size - offset)
        clear.copyInto(buffer, destinationOffset, offset, offset + count)
        offset += count
        return count
    }

    override fun close() = input.close()

    private fun ensureRecord(): Boolean {
        while (offset >= clear.size) {
            val length = try { input.readInt() } catch (_: java.io.EOFException) { return false }
            if (length !in (GCM_TAG_BYTES + 1)..(MAX_RECORD_BYTES + GCM_TAG_BYTES)) {
                throw IOException("Invalid encrypted record length.")
            }
            val encrypted = ByteArray(length)
            input.readFully(encrypted)
            try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce(sequence)))
                cipher.updateAAD(sequenceBytes(sequence))
                clear = cipher.doFinal(encrypted)
            } catch (error: Exception) {
                throw IOException("Encrypted transfer data failed authentication.", error)
            } finally {
                encrypted.fill(0)
            }
            if (clear.isEmpty() || clear.size > MAX_RECORD_BYTES) throw IOException("Invalid encrypted record payload.")
            sequence++
            offset = 0
        }
        return true
    }
}

private fun nonce(sequence: Long): ByteArray = ByteBuffer.allocate(12).putInt(0).putLong(sequence).array()
private fun sequenceBytes(sequence: Long): ByteArray = ByteBuffer.allocate(8).putLong(sequence).array()

private const val MAX_RECORD_BYTES = 64 * 1024
private const val GCM_TAG_BYTES = 16
