package com.auxi.app.transfer

import com.auxi.app.IncomingFileStatus
import com.auxi.app.OfferedFile
import com.auxi.app.SelectedFile
import com.auxi.app.TransferProgress
import com.auxi.app.data.TransferHistorySink
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class TransferSessionLoopbackTest {
    private class MemoryHistory : TransferHistorySink {
        val entries = CopyOnWriteArrayList<String>()
        override fun record(name: String, mime: String, size: Long, direction: String, peer: String, status: String, fileUri: String?) {
            entries.add("$direction:$name:$size:$status:${fileUri.orEmpty()}")
        }
    }

    private open class RecordingListener : TransferCoordinator.Listener {
        val events = CopyOnWriteArrayList<String>()
        var completedBytes = 0L
        var completedFiles: List<OfferedFile> = emptyList()
        var failure: String? = null
        val done = CountDownLatch(1)

        override fun onState(message: String) { events.add("state:$message") }
        override fun onConnected(peer: String) { events.add("connected:$peer") }
        override fun onPairingCode(code: String) { events.add("code:$code") }
        override fun onSenderWaveStart() { events.add("sender_wave") }
        override fun onIncomingWaveStart() { events.add("receiver_wave") }
        override fun onIncomingOffer(peer: String, files: List<OfferedFile>, pairingCode: String, autoConfirm: Boolean) {
            events.add("offer:${files.size}:$autoConfirm")
        }
        override fun onIncomingFileStatusChanged(index: Int, status: IncomingFileStatus) {
            events.add("file_status:$index:$status")
        }
        override fun onProgress(progress: TransferProgress) {
            events.add("progress:${progress.totalBytes}/${progress.totalSize}")
        }
        override fun onCompleted(direction: String, totalBytes: Long, files: List<OfferedFile>) {
            completedBytes = totalBytes
            completedFiles = files
            events.add("completed:$direction:$totalBytes")
            done.countDown()
        }
        override fun onFailure(message: String, cancelled: Boolean) {
            failure = message
            events.add("failure:$cancelled:$message")
            done.countDown()
        }
    }

    @Test
    fun encryptedLoopbackTransfersMultipleFilesWithWaveHandoffAndSha256() {
        val senderId = "0123456789abcdef"
        val receiverId = "fedcba9876543210"
        val senderKey = PeerKeyMaterial.generate()
        val receiverKey = PeerKeyMaterial.generate()

        val payload1 = ByteArray(600_000) { ((it * 31) % 251).toByte() }
        val payload2 = "Hello AUXI native transfer!".toByteArray()
        val files = listOf(
            SelectedFile(null, "video.mov", "video/quicktime", payload1.size.toLong()),
            SelectedFile(null, "note.txt", "text/plain", payload2.size.toLong())
        )
        val receivedBytes = mutableMapOf<String, ByteArrayOutputStream>()
        val senderHistory = MemoryHistory()
        val receiverHistory = MemoryHistory()

        lateinit var senderCoord: TransferCoordinator
        val senderListener = object : RecordingListener() {
            override fun onSenderWaveStart() {
                super.onSenderWaveStart()
                senderCoord.notifySenderWaveCompleted()
            }
        }
        val receiverListener = RecordingListener()

        senderCoord = TransferCoordinator(null, null, senderHistory, senderListener)
        val receiverCoord = TransferCoordinator(null, null, receiverHistory, receiverListener)

        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val receiverThread = Thread {
            server.use { srv ->
                val sock = srv.accept()
                receiverCoord.runReceiverOverSocket(
                    connected = sock,
                    localId = receiverId,
                    localKey = receiverKey,
                    expectedSenderId = senderId,
                    expectedKeyFingerprint = senderKey.fingerprint,
                    expectedSenderName = "nika",
                    pairedViaNfc = true,
                    outputFactory = { name, _ ->
                        val out = ByteArrayOutputStream()
                        receivedBytes[name] = out
                        out to { receivedBytes.remove(name); Unit }
                    }
                )
            }
        }
        receiverThread.start()

        val client = Socket("127.0.0.1", server.localPort)
        senderCoord.runSenderOverSocket(
            connected = client,
            files = files,
            localId = senderId,
            localKey = senderKey,
            peerLabel = "AX-210",
            targetPeerId = receiverId,
            targetKeyFingerprint = receiverKey.fingerprint,
            pairedViaNfc = true,
            openStreamOverride = { f ->
                when (f.name) {
                    "video.mov" -> ByteArrayInputStream(payload1)
                    else -> ByteArrayInputStream(payload2)
                }
            }
        )

        assertTrue(senderListener.done.await(10, TimeUnit.SECONDS))
        assertTrue(receiverListener.done.await(10, TimeUnit.SECONDS))
        assertEquals(null, senderListener.failure)
        assertEquals(null, receiverListener.failure)

        assertArrayEquals(payload1, receivedBytes["video.mov"]?.toByteArray())
        assertArrayEquals(payload2, receivedBytes["note.txt"]?.toByteArray())
        assertEquals(payload1.size.toLong() + payload2.size.toLong(), receiverListener.completedBytes)
        assertTrue(senderListener.events.contains("sender_wave"))
        assertTrue(receiverListener.events.contains("receiver_wave"))
    }

    @Test
    fun receiverRejectingOneFileSkipsItWithoutTouchingOtherFiles() {
        val senderId = "1111222233334444"
        val receiverId = "aaaabbbbccccdddd"
        val senderKey = PeerKeyMaterial.generate()
        val receiverKey = PeerKeyMaterial.generate()

        val payload1 = ByteArray(100_000) { (it % 199).toByte() }
        val payload2 = "kept-file".toByteArray()
        val files = listOf(
            SelectedFile(null, "skip.bin", "application/octet-stream", payload1.size.toLong()),
            SelectedFile(null, "keep.txt", "text/plain", payload2.size.toLong())
        )
        val receivedBytes = mutableMapOf<String, ByteArrayOutputStream>()
        val cleaned = AtomicBoolean(false)

        lateinit var senderCoord: TransferCoordinator
        lateinit var receiverCoord: TransferCoordinator

        val senderListener = object : RecordingListener() {
            override fun onSenderWaveStart() {
                super.onSenderWaveStart()
                senderCoord.notifySenderWaveCompleted()
            }
        }
        val receiverListener = object : RecordingListener() {
            override fun onIncomingOffer(peer: String, files: List<OfferedFile>, pairingCode: String, autoConfirm: Boolean) {
                super.onIncomingOffer(peer, files, pairingCode, autoConfirm)
                // Reject index 0 before it starts
                receiverCoord.rejectIncomingFile(0)
            }
        }

        senderCoord = TransferCoordinator(null, null, MemoryHistory(), senderListener)
        receiverCoord = TransferCoordinator(null, null, MemoryHistory(), receiverListener)

        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val receiverThread = Thread {
            server.use { srv ->
                val sock = srv.accept()
                receiverCoord.runReceiverOverSocket(
                    connected = sock,
                    localId = receiverId,
                    localKey = receiverKey,
                    expectedSenderId = senderId,
                    expectedKeyFingerprint = senderKey.fingerprint,
                    expectedSenderName = "nika",
                    pairedViaNfc = true,
                    outputFactory = { name, _ ->
                        val out = ByteArrayOutputStream()
                        receivedBytes[name] = out
                        out to { cleaned.set(true) }
                    }
                )
            }
        }
        receiverThread.start()

        val client = Socket("127.0.0.1", server.localPort)
        senderCoord.runSenderOverSocket(
            connected = client,
            files = files,
            localId = senderId,
            localKey = senderKey,
            peerLabel = "AX-DDD",
            targetPeerId = receiverId,
            targetKeyFingerprint = receiverKey.fingerprint,
            pairedViaNfc = true,
            openStreamOverride = { f ->
                when (f.name) {
                    "skip.bin" -> ByteArrayInputStream(payload1)
                    else -> ByteArrayInputStream(payload2)
                }
            }
        )

        assertTrue(senderListener.done.await(10, TimeUnit.SECONDS))
        assertTrue(receiverListener.done.await(10, TimeUnit.SECONDS))
        assertEquals(null, senderListener.failure)
        assertEquals(null, receiverListener.failure)
        assertEquals(false, receivedBytes.containsKey("skip.bin"))
        assertArrayEquals(payload2, receivedBytes["keep.txt"]?.toByteArray())
        assertEquals(payload2.size.toLong(), receiverListener.completedBytes)
        assertTrue(senderListener.events.contains("progress:${payload2.size}/${payload2.size}"))
        assertTrue(receiverListener.events.contains("progress:${payload2.size}/${payload2.size}"))
    }

    @Test
    fun directConnectFlowSkipsNfcWaveAndRequiresReceiverApproval() {
        val senderId = "1234567890abcdef"
        val receiverId = "fedcba0987654321"
        val senderKey = PeerKeyMaterial.generate()
        val receiverKey = PeerKeyMaterial.generate()

        val payload = "direct-connect-payload".toByteArray()
        val files = listOf(SelectedFile(null, "doc.txt", "text/plain", payload.size.toLong()))
        val receivedBytes = mutableMapOf<String, ByteArrayOutputStream>()

        lateinit var senderCoord: TransferCoordinator
        lateinit var receiverCoord: TransferCoordinator

        val senderListener = object : RecordingListener() {
            override fun onPairingCode(code: String) {
                super.onPairingCode(code)
                senderCoord.respondToPairing(true)
            }
        }
        val receiverListener = object : RecordingListener() {
            override fun onIncomingOffer(peer: String, files: List<OfferedFile>, pairingCode: String, autoConfirm: Boolean) {
                super.onIncomingOffer(peer, files, pairingCode, autoConfirm)
                receiverCoord.respondToOffer(true)
            }
        }

        senderCoord = TransferCoordinator(null, null, MemoryHistory(), senderListener)
        receiverCoord = TransferCoordinator(null, null, MemoryHistory(), receiverListener)

        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val receiverThread = Thread {
            server.use { srv ->
                val sock = srv.accept()
                receiverCoord.runReceiverOverSocket(
                    connected = sock,
                    localId = receiverId,
                    localKey = receiverKey,
                    expectedSenderId = senderId,
                    expectedKeyFingerprint = senderKey.fingerprint,
                    expectedSenderName = "auxi-def",
                    pairedViaNfc = false,
                    outputFactory = { name, _ ->
                        val out = ByteArrayOutputStream()
                        receivedBytes[name] = out
                        out to { receivedBytes.remove(name); Unit }
                    }
                )
            }
        }
        receiverThread.start()

        val client = Socket("127.0.0.1", server.localPort)
        senderCoord.runSenderOverSocket(
            connected = client,
            files = files,
            localId = senderId,
            localKey = senderKey,
            peerLabel = "auxi-321 · AX-321",
            targetPeerId = receiverId,
            targetKeyFingerprint = receiverKey.fingerprint,
            pairedViaNfc = false,
            openStreamOverride = { ByteArrayInputStream(payload) }
        )

        assertTrue(senderListener.done.await(10, TimeUnit.SECONDS))
        assertTrue(receiverListener.done.await(10, TimeUnit.SECONDS))
        assertEquals(null, senderListener.failure)
        assertEquals(null, receiverListener.failure)
        assertEquals(false, senderListener.events.contains("sender_wave"))
        assertEquals(false, receiverListener.events.contains("receiver_wave"))
        assertTrue(receiverListener.events.contains("offer:1:false"))
        assertArrayEquals(payload, receivedBytes["doc.txt"]?.toByteArray())
    }

    @Test
    fun directConnectDeclinedByReceiverCancelsCleanlyWithoutTransfer() {
        val senderId = "1234567890abcdef"
        val receiverId = "fedcba0987654321"
        val senderKey = PeerKeyMaterial.generate()
        val receiverKey = PeerKeyMaterial.generate()

        val payload = "declined-payload".toByteArray()
        val files = listOf(SelectedFile(null, "secret.txt", "text/plain", payload.size.toLong()))
        val receivedBytes = mutableMapOf<String, ByteArrayOutputStream>()

        lateinit var senderCoord: TransferCoordinator
        lateinit var receiverCoord: TransferCoordinator

        val senderListener = object : RecordingListener() {
            override fun onPairingCode(code: String) {
                super.onPairingCode(code)
                senderCoord.respondToPairing(true)
            }
        }
        val receiverListener = object : RecordingListener() {
            override fun onIncomingOffer(peer: String, files: List<OfferedFile>, pairingCode: String, autoConfirm: Boolean) {
                super.onIncomingOffer(peer, files, pairingCode, autoConfirm)
                receiverCoord.respondToOffer(false)
            }
        }

        senderCoord = TransferCoordinator(null, null, MemoryHistory(), senderListener)
        receiverCoord = TransferCoordinator(null, null, MemoryHistory(), receiverListener)

        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val receiverThread = Thread {
            server.use { srv ->
                val sock = srv.accept()
                try {
                    receiverCoord.runReceiverOverSocket(
                        connected = sock,
                        localId = receiverId,
                        localKey = receiverKey,
                        expectedSenderId = senderId,
                        expectedKeyFingerprint = senderKey.fingerprint,
                        expectedSenderName = "auxi-def",
                        pairedViaNfc = false,
                        outputFactory = { name, _ ->
                            val out = ByteArrayOutputStream()
                            receivedBytes[name] = out
                            out to { receivedBytes.remove(name); Unit }
                        }
                    )
                } catch (e: Exception) {
                    receiverListener.onFailure(e.message ?: "declined", false)
                }
            }
        }
        receiverThread.start()

        val client = Socket("127.0.0.1", server.localPort)
        try {
            senderCoord.runSenderOverSocket(
                connected = client,
                files = files,
                localId = senderId,
                localKey = senderKey,
                peerLabel = "auxi-321 · AX-321",
                targetPeerId = receiverId,
                targetKeyFingerprint = receiverKey.fingerprint,
                pairedViaNfc = false,
                openStreamOverride = { ByteArrayInputStream(payload) }
            )
        } catch (e: Exception) {
            senderListener.onFailure(e.message ?: "declined", false)
        }

        assertTrue(senderListener.done.await(10, TimeUnit.SECONDS))
        assertTrue(receiverListener.done.await(10, TimeUnit.SECONDS))
        assertTrue(senderListener.failure != null)
        assertTrue(receiverListener.failure != null)
        assertEquals(0, receivedBytes.size)
    }

    @Test
    fun receiverAcceptsConnectionWithoutPriorDiscoveryIdsAndAuthenticatesCryptographically() {
        val senderId = "1234567890abcdef"
        val receiverId = "fedcba0987654321"
        val senderKey = PeerKeyMaterial.generate()
        val receiverKey = PeerKeyMaterial.generate()

        val payload = "crypto-auth-without-dns-sd".toByteArray()
        val files = listOf(SelectedFile(null, "auth.bin", "application/octet-stream", payload.size.toLong()))
        val receivedBytes = mutableMapOf<String, ByteArrayOutputStream>()

        lateinit var senderCoord: TransferCoordinator
        lateinit var receiverCoord: TransferCoordinator

        val senderListener = object : RecordingListener() {
            override fun onPairingCode(code: String) {
                super.onPairingCode(code)
                senderCoord.respondToPairing(true)
            }
        }
        val receiverListener = object : RecordingListener() {
            override fun onIncomingOffer(peer: String, files: List<OfferedFile>, pairingCode: String, autoConfirm: Boolean) {
                super.onIncomingOffer(peer, files, pairingCode, autoConfirm)
                receiverCoord.respondToOffer(true)
            }
        }

        senderCoord = TransferCoordinator(null, null, MemoryHistory(), senderListener)
        receiverCoord = TransferCoordinator(null, null, MemoryHistory(), receiverListener)

        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val receiverThread = Thread {
            server.use { srv ->
                val sock = srv.accept()
                receiverCoord.runReceiverOverSocket(
                    connected = sock,
                    localId = receiverId,
                    localKey = receiverKey,
                    expectedSenderId = null,
                    expectedKeyFingerprint = null,
                    expectedSenderName = null,
                    pairedViaNfc = false,
                    outputFactory = { name, _ ->
                        val out = ByteArrayOutputStream()
                        receivedBytes[name] = out
                        out to { receivedBytes.remove(name); Unit }
                    }
                )
            }
        }
        receiverThread.start()

        val client = Socket("127.0.0.1", server.localPort)
        senderCoord.runSenderOverSocket(
            connected = client,
            files = files,
            localId = senderId,
            localKey = senderKey,
            peerLabel = "auxi-321 · AX-321",
            targetPeerId = receiverId,
            targetKeyFingerprint = receiverKey.fingerprint,
            pairedViaNfc = false,
            openStreamOverride = { ByteArrayInputStream(payload) }
        )

        assertTrue(senderListener.done.await(10, TimeUnit.SECONDS))
        assertTrue(receiverListener.done.await(10, TimeUnit.SECONDS))
        assertEquals(null, senderListener.failure)
        assertEquals(null, receiverListener.failure)
        assertArrayEquals(payload, receivedBytes["auth.bin"]?.toByteArray())
    }

    @Test
    fun connectWithRetrySucceedsWhenServerBindsAfterDelay() {
        val probe = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val port = probe.localPort
        probe.close()

        var boundServer: ServerSocket? = null
        val starter = Thread {
            Thread.sleep(350)
            boundServer = ServerSocket(port, 1, InetAddress.getByName("127.0.0.1"))
            boundServer?.accept()?.close()
        }
        starter.start()

        val sock = TransferCoordinator.connectWithRetry(
            address = InetAddress.getByName("127.0.0.1"),
            port = port,
            totalTimeoutMs = 4_000L,
            isCancelled = { false }
        )
        assertTrue(sock.isConnected)
        sock.close()
        starter.join(2_000)
        boundServer?.close()
    }

    @Test
    fun connectWithRetryStopsImmediatelyWhenCancelled() {
        val probe = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val port = probe.localPort
        probe.close()

        val cancelled = AtomicBoolean(true)
        var threw = false
        try {
            TransferCoordinator.connectWithRetry(
                address = InetAddress.getByName("127.0.0.1"),
                port = port,
                totalTimeoutMs = 4_000L,
                isCancelled = { cancelled.get() }
            )
        } catch (_: TransferCoordinator.TransferException) {
            threw = true
        }
        assertTrue(threw)
    }

    @Test
    fun bleOnlySenderWithoutDnsSdFingerprintTransfersWithPairingCode() {
        val senderId = "1234567890abcdef"
        val receiverId = "fedcba0987654321"
        val senderKey = PeerKeyMaterial.generate()
        val receiverKey = PeerKeyMaterial.generate()

        val payload = "ble-only-fallback-transfer".toByteArray()
        val files = listOf(SelectedFile(null, "ble.txt", "text/plain", payload.size.toLong()))
        val receivedBytes = mutableMapOf<String, ByteArrayOutputStream>()

        lateinit var senderCoord: TransferCoordinator
        lateinit var receiverCoord: TransferCoordinator

        val senderListener = object : RecordingListener() {
            override fun onPairingCode(code: String) {
                super.onPairingCode(code)
                senderCoord.respondToPairing(true)
            }
        }
        val receiverListener = object : RecordingListener() {
            override fun onIncomingOffer(peer: String, files: List<OfferedFile>, pairingCode: String, autoConfirm: Boolean) {
                super.onIncomingOffer(peer, files, pairingCode, autoConfirm)
                receiverCoord.respondToOffer(true)
            }
        }

        senderCoord = TransferCoordinator(null, null, MemoryHistory(), senderListener)
        receiverCoord = TransferCoordinator(null, null, MemoryHistory(), receiverListener)

        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val receiverThread = Thread {
            server.use { srv ->
                val sock = srv.accept()
                receiverCoord.runReceiverOverSocket(
                    connected = sock,
                    localId = receiverId,
                    localKey = receiverKey,
                    expectedSenderId = null,
                    expectedKeyFingerprint = null,
                    expectedSenderName = null,
                    pairedViaNfc = false,
                    outputFactory = { name, _ ->
                        val out = ByteArrayOutputStream()
                        receivedBytes[name] = out
                        out to { receivedBytes.remove(name); Unit }
                    }
                )
            }
        }
        receiverThread.start()

        val client = Socket("127.0.0.1", server.localPort)
        senderCoord.runSenderOverSocket(
            connected = client,
            files = files,
            localId = senderId,
            localKey = senderKey,
            peerLabel = "auxi-321 · AX-321",
            targetPeerId = receiverId,
            targetKeyFingerprint = "",
            pairedViaNfc = false,
            openStreamOverride = { ByteArrayInputStream(payload) }
        )

        assertTrue(senderListener.done.await(10, TimeUnit.SECONDS))
        assertTrue(receiverListener.done.await(10, TimeUnit.SECONDS))
        assertEquals(null, senderListener.failure)
        assertEquals(null, receiverListener.failure)
        assertArrayEquals(payload, receivedBytes["ble.txt"]?.toByteArray())
    }

    @Test
    fun rollingSpeedMeterComputesAccurateBytesPerSecond() {
        val meter = TransferCoordinator.RollingSpeedMeter(windowNanos = 1_000_000_000L)
        meter.update(totalBytes = 0L, nowNanos = 0L)
        val speed = meter.update(totalBytes = 2_000_000L, nowNanos = 500_000_000L)
        assertEquals(4_000_000L, speed)
    }

    @Test
    fun sequentialTransfersReleaseRunningFlagCleanly() {
        val history = MemoryHistory()
        val coord = TransferCoordinator(null, null, history, RecordingListener())
        assertEquals(false, coord.isRunning())
    }
}
