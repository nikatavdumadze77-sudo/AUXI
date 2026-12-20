package com.auxi.app.transfer

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.net.wifi.p2p.WifiP2pInfo
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore
import android.util.Log
import com.auxi.app.IncomingFileStatus
import com.auxi.app.OfferedFile
import com.auxi.app.SelectedFile
import com.auxi.app.TransferProgress
import com.auxi.app.data.TransferHistorySink
import com.auxi.app.diagnostics.AuxiDiagnostics
import com.auxi.app.discovery.PeerDiscovery
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Collections
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Streams a manifest and file bytes over the negotiated Wi-Fi Direct group owner socket,
 * with ECDH + AES-256-GCM encryption, synchronized tap-wave handoff, per-file skip,
 * and on-the-fly SHA-256 verification.
 */
class TransferCoordinator(
    private val app: Context?,
    private val resolver: ContentResolver?,
    private val history: TransferHistorySink,
    private val listener: Listener
) {
    constructor(context: Context, history: TransferHistorySink, listener: Listener) :
        this(context.applicationContext, context.applicationContext.contentResolver, history, listener)
    interface Listener {
        fun onState(message: String)
        fun onConnected(peer: String)
        fun onPairingCode(code: String)
        fun onSenderWaveStart()
        fun onIncomingWaveStart()
        fun onIncomingOffer(peer: String, files: List<OfferedFile>, pairingCode: String, autoConfirm: Boolean)
        fun onIncomingFileStatusChanged(index: Int, status: IncomingFileStatus)
        fun onProgress(progress: TransferProgress)
        fun onCompleted(direction: String, totalBytes: Long, files: List<OfferedFile>)
        fun onFailure(message: String, cancelled: Boolean)
    }

    private val executor = Executors.newSingleThreadExecutor { task -> Thread(task, "AUXI-transfer").apply { isDaemon = true } }
    private val cancelled = TransferCancellation()
    @Volatile private var stateMachine = TransferStateMachine()
    @Volatile private var socket: Socket? = null
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var incomingDecision: ((Boolean) -> Unit)? = null
    @Volatile private var pairingDecision: ((Boolean) -> Unit)? = null
    @Volatile private var waveLatch: CountDownLatch? = null
    @Volatile private var customDestinationTree: Uri? = null
    @Volatile private var running = false
    @Volatile private var lastProgressAt = 0L
    private val rejectedIndices = Collections.synchronizedSet(mutableSetOf<Int>())

    fun setDestinationTree(treeUri: Uri?) {
        customDestinationTree = treeUri
    }

    fun startSender(
        info: WifiP2pInfo,
        files: List<SelectedFile>,
        localId: String,
        localKey: PeerKeyMaterial,
        peerLabel: String,
        targetPeerId: String,
        targetKeyFingerprint: String,
        pairedViaNfc: Boolean = false
    ) {
        if (!info.groupFormed || info.groupOwnerAddress == null) {
            listener.onFailure("Wi-Fi Direct did not provide a usable local connection. Return to Send and reconnect.", false)
            return
        }
        validateOutgoingFileSizes(files)?.let {
            listener.onFailure(it, false)
            return
        }
        if (!targetPeerId.matches(Regex("[0-9a-f]{16}"))) {
            listener.onFailure("The selected AUXI device identity could not be verified.", false)
            return
        }
        val validExpectedFp = targetKeyFingerprint.takeIf { it.matches(Regex("[0-9a-f]{30}")) }
        if (pairedViaNfc && validExpectedFp == null) {
            listener.onFailure("The NFC peer key fingerprint was missing or invalid.", false)
            return
        }
        if (!begin()) return
        executor.execute {
            var completedCallback: (() -> Unit)? = null
            var failureError: Exception? = null
            try {
                val client = openGroupSocket(
                    info,
                    if (info.isGroupOwner) "Waiting for $peerLabel to join…" else "Joining $peerLabel over Wi-Fi Direct…"
                )
                socket = client
                val result = runSenderOverSocket(
                    connected = client,
                    files = files,
                    localId = localId,
                    localKey = localKey,
                    peerLabel = peerLabel,
                    targetPeerId = targetPeerId,
                    targetKeyFingerprint = validExpectedFp.orEmpty(),
                    pairedViaNfc = pairedViaNfc,
                    deferCompletionCallback = true
                )
                completedCallback = { listener.onCompleted("SENT", result.first, result.second) }
            } catch (error: Exception) {
                markFailedOrCancelled()
                failureError = error
            } finally {
                cleanupSocket()
            }
            if (completedCallback != null) {
                completedCallback.invoke()
            } else if (failureError != null) {
                reportFailure(failureError)
            }
        }
    }

    internal fun runSenderOverSocket(
        connected: Socket,
        files: List<SelectedFile>,
        localId: String,
        localKey: PeerKeyMaterial,
        peerLabel: String,
        targetPeerId: String,
        targetKeyFingerprint: String,
        pairedViaNfc: Boolean,
        openStreamOverride: ((SelectedFile) -> InputStream?)? = null,
        deferCompletionCallback: Boolean = false
    ): Pair<Long, List<OfferedFile>> {
        if (stateMachine.phase == TransferPhase.IDLE) transition(TransferPhase.CONNECTING)
        var activeFile: SelectedFile? = null
        connected.use { sock ->
            validateOutgoingFileSizes(files)?.let { throw TransferException(it) }
            val rawInput = DataInputStream(sock.getInputStream())
            val rawOutput = DataOutputStream(sock.getOutputStream())
            writeIdentity(rawOutput, MSG_HELLO, localId, localKey)
            val remote = readIdentity(rawInput, MSG_WELCOME)
            if (remote.id != targetPeerId) {
                throw TransferException("The connected phone did not match the AUXI device you selected.")
            }
            if (targetKeyFingerprint.isNotEmpty() && !localKey.matchesFingerprint(remote.publicKey, targetKeyFingerprint)) {
                throw TransferException("The connected phone key did not match the AUXI device you selected.")
            }
            val session = localKey.establish(remote.publicKey, localId, remote.id)
            authenticate(rawInput, rawOutput, session, localIsSender = true)
            val (secureInput, secureOutput) = session.openStreams(sock.getInputStream(), sock.getOutputStream(), localIsSender = true)
            val input = DataInputStream(BufferedInputStream(secureInput, BUFFER_SIZE))
            val output = DataOutputStream(BufferedOutputStream(secureOutput, BUFFER_SIZE))
            listener.onConnected(peerLabel)

            if (!pairedViaNfc) {
                // Display the 6-digit verification code on sender passively; receiver confirms once via Accept/Decline.
                listener.onPairingCode(session.verificationCode())
                listener.onState("Waiting for receiver…")
            }
            output.writeInt(MSG_PAIR_ACCEPT)
            output.flush()

            transition(TransferPhase.PREPARING)
            var totalSize = files.sumOf { it.size }

            if (pairedViaNfc) {
                // Trigger sender's upward wave animation and wait for it to finish before signaling receiver
                val localWaveLatch = CountDownLatch(1)
                waveLatch = localWaveLatch
                listener.onSenderWaveStart()
                localWaveLatch.await(WAVE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                waveLatch = null
            }

            ensureActive()
            output.writeInt(if (pairedViaNfc) MSG_WAVE_HANDOFF else MSG_DIRECT_OFFER)
            output.writeInt(files.size)
            files.forEach {
                output.writeUTF(safeName(it.name))
                output.writeUTF(it.mimeType.ifBlank { "application/octet-stream" }.take(TransferProtocol.MAX_MIME_LENGTH))
                output.writeLong(it.size)
            }
            output.flush()

            transition(TransferPhase.WAITING_APPROVAL)
            if (input.readInt() != MSG_ACCEPT) throw TransferException("The receiver declined this transfer.")
            transition(TransferPhase.TRANSFERRING)

            var totalSent = 0L
            val completedFiles = mutableListOf<OfferedFile>()
            val speedMeter = RollingSpeedMeter()

            files.forEachIndexed { index, file ->
                ensureActive()
                activeFile = file
                val cleanName = safeName(file.name)
                val cleanMime = file.mimeType.ifBlank { "application/octet-stream" }.take(TransferProtocol.MAX_MIME_LENGTH)
                val fileSize = file.size

                output.writeInt(MSG_FILE_START)
                output.writeInt(index)
                output.writeUTF(cleanName)
                output.writeUTF(cleanMime)
                output.writeLong(fileSize)
                output.flush()

                val fileDecision = input.readInt()
                if (fileDecision == MSG_FILE_SKIP) {
                    totalSize -= fileSize
                    history.record(cleanName, cleanMime, fileSize, "SENT", peerLabel, "CANCELLED")
                    activeFile = null
                    return@forEachIndexed
                }
                if (fileDecision != MSG_FILE_ACCEPT) {
                    throw TransferException("Unexpected receiver response for $cleanName.")
                }

                val digest = MessageDigest.getInstance("SHA-256")
                val stream = openStreamOverride?.invoke(file)
                    ?: file.uri?.let { resolver?.openInputStream(it) }
                    ?: throw TransferException("$cleanName could not be opened.")
                var skippedMidFile = false
                var fileSent = 0L
                stream.use { source ->
                    var remaining = fileSize
                    val buffer = ByteArray(BUFFER_SIZE)
                    var sequence = 0
                    while (remaining > 0 && !cancelled.isCancelled) {
                        val count = source.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                        if (count < 0) throw TransferException("$cleanName changed while it was being sent.")
                        if (count == 0) continue
                        digest.update(buffer, 0, count)
                        output.writeInt(MSG_CHUNK)
                        output.writeInt(sequence)
                        output.writeInt(count)
                        output.write(buffer, 0, count)
                        output.flush()
                        val ackType = input.readInt()
                        if (ackType == MSG_FILE_SKIP) {
                            skippedMidFile = true
                            break
                        }
                        if (ackType != MSG_CHUNK_ACK || !TransferProtocol.acknowledgementMatches(input.readInt(), sequence)) {
                            throw TransferException("$cleanName lost a data chunk acknowledgement.")
                        }
                        sequence++
                        remaining -= count
                        fileSent += count
                        totalSent += count
                        val speed = speedMeter.update(totalSent)
                        publishProgress(
                            TransferProgress("Sending", cleanName, fileSent, fileSize, totalSent, totalSize, speed),
                            remaining == 0L
                        )
                    }
                    if (!skippedMidFile && !cancelled.isCancelled) requireSourceEnd(source, cleanName)
                }
                ensureActive()
                if (skippedMidFile) {
                    totalSize -= fileSize
                    totalSent -= fileSent
                    speedMeter.reset(totalSent)
                    history.record(cleanName, cleanMime, fileSize, "SENT", peerLabel, "CANCELLED")
                    activeFile = null
                    return@forEachIndexed
                }

                val sha256 = digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
                output.writeInt(MSG_FILE_END)
                output.writeUTF(sha256)
                output.flush()

                transition(TransferPhase.VERIFYING)
                if (input.readInt() != MSG_FILE_ACK || !input.readBoolean()) {
                    throw TransferException("$cleanName failed integrity verification on the receiving phone.")
                }
                completedFiles += OfferedFile(cleanName, cleanMime, fileSize, index, IncomingFileStatus.COMPLETED)
                history.record(cleanName, cleanMime, fileSize, "SENT", peerLabel, "COMPLETED", file.uri?.toString())
                activeFile = null
                if (index < files.lastIndex) transition(TransferPhase.TRANSFERRING)
                val speed = speedMeter.update(totalSent)
                publishProgress(TransferProgress("Sending", cleanName, fileSize, fileSize, totalSent, totalSize, speed), true)
            }

            output.writeInt(MSG_SESSION_DONE)
            output.flush()
            transition(TransferPhase.COMPLETED)
            val totalCompleted = completedFiles.sumOf { it.size }
            if (!deferCompletionCallback) {
                listener.onCompleted("SENT", totalCompleted, completedFiles)
            }
            return totalCompleted to completedFiles
        }
    }

    fun startReceiver(
        info: WifiP2pInfo,
        localId: String,
        localKey: PeerKeyMaterial,
        expectedSenderId: String?,
        expectedKeyFingerprint: String?,
        expectedSenderName: String?,
        pairedViaNfc: Boolean = false
    ) {
        if (!info.groupFormed || info.groupOwnerAddress == null) {
            listener.onFailure("Wi-Fi Direct did not provide a usable local connection. Return to Receive and reconnect.", false)
            return
        }
        val validExpectedId = expectedSenderId?.takeIf { it.matches(Regex("[0-9a-f]{16}")) }
        val validExpectedFp = expectedKeyFingerprint?.takeIf { it.matches(Regex("[0-9a-f]{30}")) }
        if (!begin()) return
        executor.execute {
            var completedCallback: (() -> Unit)? = null
            var failureError: Exception? = null
            try {
                val client = openGroupSocket(
                    info,
                    if (info.isGroupOwner) "Waiting for the sender to join…" else "Joining the sender’s local network…"
                )
                socket = client
                val result = runReceiverOverSocket(
                    connected = client,
                    localId = localId,
                    localKey = localKey,
                    expectedSenderId = validExpectedId,
                    expectedKeyFingerprint = validExpectedFp,
                    expectedSenderName = expectedSenderName,
                    pairedViaNfc = pairedViaNfc,
                    deferCompletionCallback = true
                )
                completedCallback = { listener.onCompleted("RECEIVED", result.first, result.second) }
            } catch (error: Exception) {
                markFailedOrCancelled()
                failureError = error
            } finally {
                incomingDecision = null
                cleanupSocket()
            }
            if (completedCallback != null) {
                completedCallback.invoke()
            } else if (failureError != null) {
                reportFailure(failureError)
            }
        }
    }

    internal fun runReceiverOverSocket(
        connected: Socket,
        localId: String,
        localKey: PeerKeyMaterial,
        expectedSenderId: String?,
        expectedKeyFingerprint: String?,
        expectedSenderName: String?,
        pairedViaNfc: Boolean,
        outputFactory: ((name: String, mime: String) -> Pair<OutputStream, () -> Unit>)? = null,
        deferCompletionCallback: Boolean = false
    ): Pair<Long, List<OfferedFile>> {
        if (stateMachine.phase == TransferPhase.IDLE) transition(TransferPhase.CONNECTING)
        var peerLabel = "AUXI"
        var activeName = ""
        var activeMime = "application/octet-stream"
        var activeSize = 0L
        rejectedIndices.clear()

        connected.use { sock ->
            val rawInput = DataInputStream(sock.getInputStream())
            val rawOutput = DataOutputStream(sock.getOutputStream())
            val remote = readIdentity(rawInput, MSG_HELLO)
            val senderId = remote.id
            if (expectedSenderId != null && !senderId.equals(expectedSenderId, ignoreCase = true)) {
                throw TransferException("The sender identity did not match nearby AUXI discovery.")
            }
            if (expectedKeyFingerprint != null && !localKey.matchesFingerprint(remote.publicKey, expectedKeyFingerprint)) {
                throw TransferException("The sender key did not match nearby AUXI discovery.")
            }
            writeIdentity(rawOutput, MSG_WELCOME, localId, localKey)
            val session = localKey.establish(remote.publicKey, localId, senderId)
            authenticate(rawInput, rawOutput, session, localIsSender = false)
            val (secureInput, secureOutput) = session.openStreams(sock.getInputStream(), sock.getOutputStream(), localIsSender = false)
            val input = DataInputStream(BufferedInputStream(secureInput, BUFFER_SIZE))
            val output = DataOutputStream(BufferedOutputStream(secureOutput, BUFFER_SIZE))

            val displayName = expectedSenderName?.takeIf { it.isNotBlank() } ?: "AUXI"
            peerLabel = "$displayName · AX-${senderId.takeLast(3).uppercase(Locale.ROOT)}"
            listener.onConnected(peerLabel)

            val pairingCode = session.verificationCode()
            if (!pairedViaNfc) {
                listener.onPairingCode(pairingCode)
            }
            when (input.readInt()) {
                MSG_PAIR_ACCEPT -> Unit
                MSG_PAIR_REJECT -> throw TransferException("The verification codes did not match. The transfer was cancelled.")
                else -> throw TransferException("The sender did not confirm the verification code.")
            }

            transition(TransferPhase.PREPARING)
            val handoffMsg = input.readInt()
            if (handoffMsg != MSG_WAVE_HANDOFF && handoffMsg != MSG_DIRECT_OFFER) {
                throw TransferException("The sender did not complete the connection handoff.")
            }
            val isNfcWave = handoffMsg == MSG_WAVE_HANDOFF

            val count = input.readInt()
            if (count !in 1..TransferProtocol.MAX_FILES) throw TransferException("The transfer contains an invalid number of files.")
            val offer = ArrayList<OfferedFile>(count)
            repeat(count) { idx ->
                val name = safeName(input.readUTF())
                val mime = input.readUTF().ifBlank { "application/octet-stream" }
                val size = input.readLong()
                offer += OfferedFile(name, mime, size, idx, IncomingFileStatus.PENDING)
            }
            TransferProtocol.validateManifest(offer.map { ManifestFile(it.name, it.mimeType, it.size) })?.let { throw TransferException(it) }

            transition(TransferPhase.WAITING_APPROVAL)
            val decision = CountDownLatch(1)
            var accepted = isNfcWave
            if (!isNfcWave) {
                incomingDecision = { ok -> accepted = ok; decision.countDown() }
            }
            if (isNfcWave) {
                listener.onIncomingWaveStart()
            }
            listener.onIncomingOffer(peerLabel, offer, pairingCode, isNfcWave)

            if (!isNfcWave) {
                if (!decision.await(OFFER_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                    incomingDecision = null
                    output.writeInt(MSG_REJECT)
                    output.flush()
                    throw TransferException("The transfer request expired.")
                }
                incomingDecision = null
                if (!accepted) {
                    output.writeInt(MSG_REJECT)
                    output.flush()
                    throw TransferException("The transfer was declined.")
                }
            } else {
                // Give wave animation a short window to expand if needed, or accept immediately
                // (UI hides incoming cards until wave expands)
            }

            output.writeInt(MSG_ACCEPT)
            output.flush()
            transition(TransferPhase.TRANSFERRING)

            var totalSize = offer.sumOf { it.size }
            var totalReceived = 0L
            val completedFiles = mutableListOf<OfferedFile>()
            val speedMeter = RollingSpeedMeter()

            for (idx in offer.indices) {
                ensureActive()
                if (input.readInt() != MSG_FILE_START) throw TransferException("The sender’s file stream was interrupted.")
                val fileIndex = input.readInt()
                val name = safeName(input.readUTF())
                val mime = input.readUTF().ifBlank { "application/octet-stream" }
                val size = input.readLong()
                val item = offer.getOrNull(fileIndex)
                if (item == null || name != item.name || size != item.size) {
                    throw TransferException("The file data does not match its transfer manifest.")
                }

                if (rejectedIndices.contains(fileIndex)) {
                    output.writeInt(MSG_FILE_SKIP)
                    output.flush()
                    totalSize -= size
                    listener.onIncomingFileStatusChanged(fileIndex, IncomingFileStatus.REJECTED)
                    history.record(name, mime, size, "RECEIVED", peerLabel, "CANCELLED")
                    continue
                }

                output.writeInt(MSG_FILE_ACCEPT)
                output.flush()

                activeName = name
                activeMime = mime
                activeSize = size
                listener.onIncomingFileStatusChanged(fileIndex, IncomingFileStatus.TRANSFERRING)

                val outputTarget = if (outputFactory != null) {
                    val (stream, cleanup) = outputFactory.invoke(name, mime)
                    OutputTarget(stream, null, cleanup)
                } else {
                    createOutputTarget(name, mime)
                }
                val targetStream = outputTarget.stream
                val cleanupPartial = outputTarget.cleanup
                var verified = false
                var skippedMidFile = false
                var fileReceived = 0L
                try {
                    val digest = MessageDigest.getInstance("SHA-256")
                    targetStream.use { target ->
                        val buffer = ByteArray(BUFFER_SIZE)
                        var remaining = size
                        var sequence = 0
                        while (remaining > 0 && !cancelled.isCancelled) {
                            if (input.readInt() != MSG_CHUNK) throw TransferException("$name has an invalid data chunk.")
                            val receivedSequence = input.readInt()
                            val countBytes = input.readInt()
                            TransferProtocol.validateChunk(receivedSequence, sequence, countBytes, remaining, buffer.size)?.let { throw TransferException(it) }
                            input.readFully(buffer, 0, countBytes)
                            if (rejectedIndices.contains(fileIndex)) {
                                skippedMidFile = true
                                output.writeInt(MSG_FILE_SKIP)
                                output.flush()
                                break
                            }
                            target.write(buffer, 0, countBytes)
                            digest.update(buffer, 0, countBytes)
                            remaining -= countBytes
                            fileReceived += countBytes
                            totalReceived += countBytes
                            output.writeInt(MSG_CHUNK_ACK)
                            output.writeInt(sequence++)
                            output.flush()
                            val speed = speedMeter.update(totalReceived)
                            publishProgress(
                                TransferProgress("Receiving", name, fileReceived, size, totalReceived, totalSize, speed),
                                remaining == 0L
                            )
                        }
                        target.flush()
                    }
                    ensureActive()
                    if (skippedMidFile) {
                        totalSize -= size
                        totalReceived -= fileReceived
                        speedMeter.reset(totalReceived)
                        cleanupPartial()
                        listener.onIncomingFileStatusChanged(fileIndex, IncomingFileStatus.REJECTED)
                        history.record(name, mime, size, "RECEIVED", peerLabel, "CANCELLED")
                        activeName = ""
                        continue
                    }

                    if (input.readInt() != MSG_FILE_END) throw TransferException("$name did not send its integrity digest.")
                    val expectedHash = input.readUTF().lowercase(Locale.ROOT)
                    if (!TransferProtocol.validSha256(expectedHash)) throw TransferException("Invalid SHA-256 digest for $name.")

                    transition(TransferPhase.VERIFYING)
                    val actualHash = digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
                    verified = actualHash.equals(expectedHash, ignoreCase = true)
                } catch (error: Exception) {
                    cleanupPartial()
                    throw error
                }

                output.writeInt(MSG_FILE_ACK)
                output.writeBoolean(verified)
                output.flush()
                if (!verified) {
                    cleanupPartial()
                    throw TransferException("$name did not pass SHA-256 verification and was removed.")
                }
                completedFiles += item.copy(status = IncomingFileStatus.COMPLETED)
                listener.onIncomingFileStatusChanged(fileIndex, IncomingFileStatus.COMPLETED)
                history.record(name, mime, size, "RECEIVED", peerLabel, "COMPLETED", outputTarget.savedUri)
                activeName = ""
                if (idx < offer.lastIndex) transition(TransferPhase.TRANSFERRING)
                val speed = speedMeter.update(totalReceived)
                publishProgress(TransferProgress("Receiving", name, size, size, totalReceived, totalSize, speed), true)
            }

            if (input.readInt() != MSG_SESSION_DONE) throw TransferException("The sender did not confirm transfer completion.")
            transition(TransferPhase.COMPLETED)
            val totalCompleted = completedFiles.sumOf { it.size }
            if (!deferCompletionCallback) {
                listener.onCompleted("RECEIVED", totalCompleted, completedFiles)
            }
            return totalCompleted to completedFiles
        }
    }

    fun notifySenderWaveCompleted() {
        waveLatch?.countDown()
    }

    fun rejectIncomingFile(index: Int) {
        rejectedIndices.add(index)
        listener.onIncomingFileStatusChanged(index, IncomingFileStatus.REJECTED)
    }

    fun respondToOffer(accepted: Boolean) {
        incomingDecision?.invoke(accepted)
    }

    fun respondToPairing(codesMatch: Boolean) {
        pairingDecision?.invoke(codesMatch)
    }

    fun cancel() {
        cancelled.cancel()
        waveLatch?.countDown()
        try { socket?.close() } catch (_: Exception) { }
        try { serverSocket?.close() } catch (_: Exception) { }
        incomingDecision?.invoke(false)
        pairingDecision?.invoke(false)
    }

    fun close() {
        cancel()
        executor.shutdownNow()
    }

    private data class OutputTarget(
        val stream: OutputStream,
        val savedUri: String?,
        val cleanup: () -> Unit
    )

    private fun createOutputTarget(name: String, mime: String): OutputTarget {
        val activeResolver = resolver ?: throw TransferException("No Android ContentResolver available.")
        val activeApp = app ?: throw TransferException("No Android Context available.")
        val tree = customDestinationTree
        if (tree != null) {
            val docUri = createUniqueDocument(activeResolver, tree, mime, name)
                ?: throw TransferException("Android could not create $name in the chosen folder.")
            val stream = activeResolver.openOutputStream(docUri, "w")
                ?: throw TransferException("Android could not open $name for writing.")
            return OutputTarget(stream, docUri.toString()) {
                try { DocumentsContract.deleteDocument(activeResolver, docUri) } catch (_: Exception) { }
            }
        }
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/AUXI")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = activeResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw TransferException("Could not create $name in Downloads/AUXI.")
            val rawStream = activeResolver.openOutputStream(uri, "w")
                ?: throw TransferException("Could not open $name in Downloads/AUXI.")
            val wrapped = object : OutputStream() {
                override fun write(b: Int) = rawStream.write(b)
                override fun write(b: ByteArray, off: Int, len: Int) = rawStream.write(b, off, len)
                override fun flush() = rawStream.flush()
                override fun close() {
                    rawStream.close()
                    val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                    try { activeResolver.update(uri, done, null, null) } catch (_: Exception) { }
                }
            }
            return OutputTarget(wrapped, uri.toString()) {
                try { activeResolver.delete(uri, null, null) } catch (_: Exception) { }
            }
        }
        val dir = File(activeApp.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: activeApp.filesDir, "AUXI").apply { mkdirs() }
        val file = uniqueLocalFile(dir, name)
        return OutputTarget(FileOutputStream(file), Uri.fromFile(file).toString()) {
            try { file.delete() } catch (_: Exception) { }
        }
    }

    private fun uniqueLocalFile(dir: File, originalName: String): File {
        var candidate = File(dir, originalName)
        if (!candidate.exists()) return candidate
        val dot = originalName.lastIndexOf('.')
        val stem = if (dot > 0) originalName.substring(0, dot) else originalName
        val ext = if (dot > 0) originalName.substring(dot) else ""
        var suffix = 1
        while (candidate.exists() && suffix < 10_000) {
            candidate = File(dir, "$stem ($suffix)$ext")
            suffix++
        }
        return candidate
    }

    private fun openGroupSocket(info: WifiP2pInfo, state: String): Socket {
        val ownerAddress = info.groupOwnerAddress ?: throw TransferException("Wi-Fi Direct did not provide a group-owner address.")
        val startMs = System.currentTimeMillis()
        return if (info.isGroupOwner) {
            listener.onState("Preparing the local Wi-Fi Direct connection…")
            AuxiDiagnostics.record(AuxiDiagnostics.Component.TCP, "TCP_SERVER_BIND", "port=${PeerDiscovery.PORT}")
            val server = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(PeerDiscovery.PORT))
                soTimeout = CONNECT_TIMEOUT_MS
            }
            serverSocket = server
            try {
                listener.onState(state)
                val accepted = server.accept().apply {
                    soTimeout = SOCKET_IDLE_TIMEOUT_MS
                    tcpNoDelay = true
                    keepAlive = true
                }
                AuxiDiagnostics.record(
                    AuxiDiagnostics.Component.TCP,
                    "TCP_SERVER_ACCEPTED",
                    "durationMs=${System.currentTimeMillis() - startMs}"
                )
                accepted
            } catch (e: Exception) {
                AuxiDiagnostics.recordError(AuxiDiagnostics.Component.TCP, "TCP_SERVER_ACCEPT_FAILED", throwable = e)
                throw e
            } finally {
                try { server.close() } catch (_: Exception) { }
                if (serverSocket === server) serverSocket = null
            }
        } else {
            listener.onState(state)
            AuxiDiagnostics.record(AuxiDiagnostics.Component.TCP, "TCP_CLIENT_CONNECTING", "owner=${ownerAddress.hostAddress} port=${PeerDiscovery.PORT}")
            connectWithRetry(ownerAddress, PeerDiscovery.PORT, CONNECT_TIMEOUT_MS.toLong()) {
                cancelled.isCancelled || Thread.currentThread().isInterrupted
            }.apply {
                soTimeout = SOCKET_IDLE_TIMEOUT_MS
                AuxiDiagnostics.record(
                    AuxiDiagnostics.Component.TCP,
                    "TCP_CLIENT_CONNECTED",
                    "durationMs=${System.currentTimeMillis() - startMs}"
                )
            }
        }
    }

    fun isRunning(): Boolean = running

    @Synchronized
    private fun begin(): Boolean {
        if (running) {
            listener.onFailure("Another transfer is still active.", false)
            return false
        }
        running = true
        cancelled.reset()
        rejectedIndices.clear()
        stateMachine = TransferStateMachine()
        transition(TransferPhase.CONNECTING)
        return true
    }

    private fun readIdentity(input: DataInputStream, expectedMessage: Int): RemoteIdentity {
        if (input.readInt() != expectedMessage || input.readInt() != PROTOCOL_VERSION) {
            throw TransferException("The nearby app did not complete the AUXI handshake.")
        }
        val id = input.readUTF().lowercase(Locale.ROOT)
        if (!id.matches(Regex("[0-9a-f]{16}"))) throw TransferException("The nearby device identity was invalid.")
        val keyLength = input.readInt()
        if (keyLength !in 64..512) throw TransferException("The nearby device supplied an invalid security key.")
        val publicKey = ByteArray(keyLength)
        input.readFully(publicKey)
        return RemoteIdentity(id, publicKey)
    }

    private fun writeIdentity(output: DataOutputStream, message: Int, id: String, keyMaterial: PeerKeyMaterial) {
        if (!id.matches(Regex("[0-9a-f]{16}"))) throw TransferException("The local AUXI identity is invalid.")
        val publicKey = keyMaterial.publicKey
        output.writeInt(message)
        output.writeInt(PROTOCOL_VERSION)
        output.writeUTF(id)
        output.writeInt(publicKey.size)
        output.write(publicKey)
        output.flush()
    }

    private fun authenticate(input: DataInputStream, output: DataOutputStream, session: SecurePeerSession, localIsSender: Boolean) {
        val localRole = if (localIsSender) "sender" else "receiver"
        val remoteRole = if (localIsSender) "receiver" else "sender"
        val proof = session.proof(localRole)
        output.writeInt(MSG_AUTH)
        output.writeUTF(localRole)
        output.writeInt(proof.size)
        output.write(proof)
        output.flush()
        if (input.readInt() != MSG_AUTH || input.readUTF() != remoteRole) {
            throw TransferException("The nearby phone could not confirm the encrypted AUXI connection.")
        }
        val proofLength = input.readInt()
        if (proofLength != 32) throw TransferException("The nearby phone sent an invalid connection proof.")
        val remoteProof = ByteArray(proofLength)
        input.readFully(remoteProof)
        if (!session.matchesProof(remoteRole, remoteProof)) {
            throw TransferException("The nearby phone failed encrypted connection authentication.")
        }
    }

    private fun createUniqueDocument(activeResolver: ContentResolver, treeUri: Uri, mime: String, originalName: String): Uri? {
        val treeId = DocumentsContract.getTreeDocumentId(treeUri)
        val root = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeId)
        val existing = mutableSetOf<String>()
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeId)
        try {
            activeResolver.query(childrenUri, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { cursor ->
                val column = cursor.getColumnIndex(Document.COLUMN_DISPLAY_NAME)
                if (column >= 0) while (cursor.moveToNext()) existing += cursor.getString(column).lowercase(Locale.ROOT)
            }
        } catch (_: Exception) {
        }
        val dot = originalName.lastIndexOf('.')
        val stem = if (dot > 0) originalName.substring(0, dot) else originalName
        val extension = if (dot > 0) originalName.substring(dot) else ""
        var candidate = originalName
        var suffix = 1
        while (candidate.lowercase(Locale.ROOT) in existing && suffix < 10_000) {
            candidate = "$stem ($suffix)$extension"
            suffix++
        }
        return DocumentsContract.createDocument(activeResolver, root, mime, candidate)
    }

    private fun reportFailure(error: Exception) {
        if (cancelled.isCancelled) {
            listener.onFailure("Transfer cancelled", true)
        } else {
            try { Log.w(TAG, "Transfer failed (${error.javaClass.simpleName}): ${error.message}", error) } catch (_: RuntimeException) { }
            val message = when (error) {
                is TransferException -> error.message ?: "Connection lost. Please try again."
                else -> "Connection lost. Please try again."
            }
            listener.onFailure(message, false)
        }
    }

    private fun ensureActive() {
        if (cancelled.isCancelled || Thread.currentThread().isInterrupted) throw TransferException("Transfer cancelled.")
    }

    private fun transition(next: TransferPhase) {
        if (!stateMachine.advance(next)) {
            try { Log.w(TAG, "Rejected transfer state change ${stateMachine.phase} -> $next") } catch (_: RuntimeException) { }
        }
    }

    private fun markFailedOrCancelled() {
        transition(if (cancelled.isCancelled) TransferPhase.CANCELLED else TransferPhase.FAILED)
    }

    private fun cleanupSocket() {
        incomingDecision = null
        pairingDecision = null
        waveLatch = null
        try { socket?.close() } catch (_: Exception) { }
        try { serverSocket?.close() } catch (_: Exception) { }
        socket = null
        serverSocket = null
        running = false
    }

    private fun publishProgress(progress: TransferProgress, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (force || now - lastProgressAt >= PROGRESS_INTERVAL_MS) {
            lastProgressAt = now
            listener.onProgress(progress)
        }
    }

    private fun safeName(raw: String): String =
        raw.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[\\u0000-\\u001f]"), "_")
            .take(TransferProtocol.MAX_NAME_LENGTH)
            .ifBlank { "AUXI-file" }

    private data class RemoteIdentity(val id: String, val publicKey: ByteArray)

    internal class TransferException(message: String) : Exception(message)

    /** Smooth rolling byte/sec speed estimator based solely on actual transferred bytes. */
    internal class RollingSpeedMeter(private val windowNanos: Long = 1_500_000_000L) {
        private val samples = ArrayDeque<Pair<Long, Long>>()
        private var startNanos = System.nanoTime()
        private var startBytes = 0L

        fun reset(totalBytes: Long = 0L) {
            samples.clear()
            startNanos = System.nanoTime()
            startBytes = totalBytes
        }

        fun update(totalBytes: Long, nowNanos: Long = System.nanoTime()): Long {
            samples.addLast(nowNanos to totalBytes)
            while (samples.size > 2 && nowNanos - samples.first().first > windowNanos) {
                samples.removeFirst()
            }
            val first = samples.first()
            val dt = (nowNanos - first.first).takeIf { it > 0L } ?: (nowNanos - startNanos).coerceAtLeast(1L)
            val db = (totalBytes - first.second).coerceAtLeast(0L)
            if (samples.size == 1 && db == 0L) {
                val totalDt = (nowNanos - startNanos).coerceAtLeast(1L)
                return (((totalBytes - startBytes).coerceAtLeast(0L) * 1_000_000_000.0) / totalDt.toDouble()).toLong().coerceAtLeast(0L)
            }
            return ((db * 1_000_000_000.0) / dt.toDouble()).toLong().coerceAtLeast(0L)
        }
    }

    companion object {
        private const val TAG = "AUXI.Transfer"
        private const val PROTOCOL_VERSION = 2
        private const val MSG_HELLO = 10
        private const val MSG_WELCOME = 11
        private const val MSG_AUTH = 12
        private const val MSG_WAVE_HANDOFF = 15
        private const val MSG_DIRECT_OFFER = 16
        private const val MSG_ACCEPT = 21
        private const val MSG_REJECT = 22
        private const val MSG_PAIR_ACCEPT = 23
        private const val MSG_PAIR_REJECT = 24
        private const val MSG_FILE_START = 30
        private const val MSG_FILE_ACK = 31
        private const val MSG_CHUNK = 32
        private const val MSG_CHUNK_ACK = 33
        private const val MSG_FILE_ACCEPT = 34
        private const val MSG_FILE_SKIP = 35
        private const val MSG_FILE_END = 36
        private const val MSG_SESSION_DONE = 40
        private const val BUFFER_SIZE = 256 * 1024
        private const val CONNECT_TIMEOUT_MS = 20_000
        private const val SOCKET_IDLE_TIMEOUT_MS = 240_000
        private const val OFFER_TIMEOUT_MS = 180_000L
        private const val WAVE_TIMEOUT_MS = 5_000L
        private const val PROGRESS_INTERVAL_MS = 100L

        /**
         * Connects a TCP client socket to the Wi-Fi Direct group owner with bounded backoff retries
         * so a client does not fail if the group owner ServerSocket or P2P route is still initializing.
         */
        internal fun connectWithRetry(
            address: InetAddress,
            port: Int,
            totalTimeoutMs: Long,
            isCancelled: () -> Boolean
        ): Socket {
            val deadline = System.currentTimeMillis() + totalTimeoutMs
            var backoffMs = 200L
            var attempt = 0
            var hadP2pAddress = false
            var lastError: Exception? = null
            while (!isCancelled()) {
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0L) break
                attempt++
                val localP2pAddr = findLocalP2pAddress()
                if (localP2pAddr != null) {
                    hadP2pAddress = true
                } else if (hadP2pAddress) {
                    AuxiDiagnostics.recordError(
                        AuxiDiagnostics.Component.TCP,
                        "TCP_P2P_INTERFACE_LOST",
                        "attempt=$attempt"
                    )
                    break
                }
                val attemptSocket = Socket()
                try {
                    if (localP2pAddr != null) {
                        attemptSocket.bind(InetSocketAddress(localP2pAddr, 0))
                    } else {
                        attemptSocket.bind(null)
                    }
                    attemptSocket.tcpNoDelay = true
                    attemptSocket.keepAlive = true
                    val attemptTimeout = minOf(remaining, 2_500L).toInt().coerceAtLeast(200)
                    attemptSocket.connect(InetSocketAddress(address, port), attemptTimeout)
                    return attemptSocket
                } catch (error: Exception) {
                    lastError = error
                    AuxiDiagnostics.recordError(
                        AuxiDiagnostics.Component.TCP,
                        "TCP_CONNECT_RETRY",
                        "attempt=$attempt",
                        error
                    )
                    try { attemptSocket.close() } catch (_: Exception) { }
                    if (isCancelled()) break
                    val sleepMs = minOf(backoffMs, (deadline - System.currentTimeMillis()).coerceAtLeast(0L))
                    if (sleepMs <= 0L) break
                    try {
                        Thread.sleep(sleepMs)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    }
                    backoffMs = (backoffMs * 2L).coerceAtMost(1_000L)
                }
            }
            if (isCancelled()) throw TransferException("Transfer cancelled.")
            throw TransferException(
                lastError?.message?.let { "Could not connect to the local Wi-Fi Direct socket ($it)." }
                    ?: "Could not connect to the local Wi-Fi Direct socket."
            )
        }

        private fun findLocalP2pAddress(): InetAddress? {
            return try {
                val interfaces = java.net.NetworkInterface.getNetworkInterfaces() ?: return null
                for (ni in Collections.list(interfaces)) {
                    if (!ni.isUp || ni.isLoopback) continue
                    if (!ni.name.startsWith("p2p", ignoreCase = true)) continue
                    for (addr in Collections.list(ni.inetAddresses)) {
                        if (addr is java.net.Inet4Address && addr.isSiteLocalAddress) {
                            return addr
                        }
                    }
                }
                null
            } catch (_: Exception) {
                null
            }
        }
    }
}
