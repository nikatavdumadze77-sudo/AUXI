package com.auxi.app.transfer

import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

data class ManifestFile(val name: String, val mimeType: String, val size: Long)
data class StreamDigest(val size: Long, val sha256: String)

enum class TransferPhase {
    IDLE, CONNECTING, PREPARING, WAITING_APPROVAL, TRANSFERRING, VERIFYING, COMPLETED, FAILED, CANCELLED
}

class TransferStateMachine {
    var phase: TransferPhase = TransferPhase.IDLE
        private set

    @Synchronized
    fun advance(next: TransferPhase): Boolean {
        if (next !in ALLOWED.getValue(phase)) return false
        phase = next
        return true
    }

    companion object {
        private val TERMINAL = setOf(TransferPhase.COMPLETED, TransferPhase.FAILED, TransferPhase.CANCELLED)
        private val ALLOWED = mapOf(
            TransferPhase.IDLE to setOf(TransferPhase.CONNECTING, TransferPhase.FAILED, TransferPhase.CANCELLED),
            TransferPhase.CONNECTING to setOf(TransferPhase.PREPARING, TransferPhase.WAITING_APPROVAL, TransferPhase.FAILED, TransferPhase.CANCELLED),
            TransferPhase.PREPARING to setOf(TransferPhase.WAITING_APPROVAL, TransferPhase.TRANSFERRING, TransferPhase.FAILED, TransferPhase.CANCELLED),
            TransferPhase.WAITING_APPROVAL to setOf(TransferPhase.TRANSFERRING, TransferPhase.FAILED, TransferPhase.CANCELLED),
            TransferPhase.TRANSFERRING to setOf(TransferPhase.VERIFYING, TransferPhase.COMPLETED, TransferPhase.FAILED, TransferPhase.CANCELLED),
            TransferPhase.VERIFYING to setOf(TransferPhase.TRANSFERRING, TransferPhase.COMPLETED, TransferPhase.FAILED, TransferPhase.CANCELLED),
            TransferPhase.COMPLETED to emptySet(),
            TransferPhase.FAILED to emptySet(),
            TransferPhase.CANCELLED to emptySet()
        )
    }
}

class TransferCancellation {
    private val cancelled = AtomicBoolean(false)
    val isCancelled: Boolean get() = cancelled.get()
    fun cancel() { cancelled.set(true) }
    fun reset() { cancelled.set(false) }
}

object TransferProtocol {
    const val MAX_FILES = 100
    const val MAX_FILE_SIZE = 8L * 1024 * 1024 * 1024 * 1024
    const val MAX_NAME_LENGTH = 240
    const val MAX_MIME_LENGTH = 256

    fun validateManifest(files: List<ManifestFile>): String? {
        if (files.isEmpty() || files.size > MAX_FILES) return "The transfer contains an invalid number of files."
        var total = 0L
        for (file in files) {
            if (file.name.isBlank() || file.name.length > MAX_NAME_LENGTH) return "The transfer manifest contains an invalid file name."
            if (file.mimeType.length > MAX_MIME_LENGTH) return "The transfer manifest contains an invalid file type."
            if (file.size < 0L || file.size > MAX_FILE_SIZE || total > Long.MAX_VALUE - file.size) {
                return "The transfer manifest contains an invalid file size."
            }
            total += file.size
        }
        return null
    }

    fun validateChunk(sequence: Int, expectedSequence: Int, count: Int, remaining: Long, maxChunkSize: Int): String? {
        if (sequence != expectedSequence) return "The file stream arrived out of order."
        if (count !in 1..maxChunkSize || count.toLong() > remaining) return "The file stream contains an invalid chunk size."
        return null
    }

    fun acknowledgementMatches(actual: Int, expected: Int): Boolean = actual == expected

    fun validSha256(value: String): Boolean = value.matches(Regex("[0-9a-fA-F]{64}"))

    fun digestStream(input: InputStream, maxBytes: Long = MAX_FILE_SIZE, onBytes: (Long) -> Unit = {}): StreamDigest {
        require(maxBytes >= 0L)
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(256 * 1024)
        var size = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            require(size <= maxBytes - read) { "Stream exceeds the maximum supported file size." }
            digest.update(buffer, 0, read)
            size += read
            onBytes(size)
        }
        val hex = digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
        return StreamDigest(size, hex)
    }

    fun matchingPeerIds(bleIds: Iterable<String>, wifiIds: Iterable<String>): Set<String> = bleIds.toSet().intersect(wifiIds.toSet())
}
