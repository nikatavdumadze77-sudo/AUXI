package com.auxi.app.transfer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class TransferProtocolTest {
    @Test
    fun acceptsAValidMultiFileManifestIncludingEmptyFiles() {
        val files = listOf(
            ManifestFile("photo.jpg", "image/jpeg", 42_000),
            ManifestFile("empty.txt", "text/plain", 0)
        )

        assertNull(TransferProtocol.validateManifest(files))
    }

    @Test
    fun rejectsInvalidManifestNamesSizesAndCounts() {
        assertTrue(TransferProtocol.validateManifest(emptyList()) != null)
        assertTrue(TransferProtocol.validateManifest(listOf(ManifestFile(" ", "text/plain", 1))) != null)
        assertTrue(TransferProtocol.validateManifest(listOf(ManifestFile("x", "text/plain", -1))) != null)
        assertTrue(TransferProtocol.validateManifest(listOf(ManifestFile("x", "text/plain", TransferProtocol.MAX_FILE_SIZE + 1))) != null)
        val tooMany = List(TransferProtocol.MAX_FILES + 1) { ManifestFile("$it", "application/octet-stream", 0) }
        assertTrue(TransferProtocol.validateManifest(tooMany) != null)
    }

    @Test
    fun validatesChunkSequenceBoundsAndAcknowledgements() {
        assertNull(TransferProtocol.validateChunk(sequence = 3, expectedSequence = 3, count = 512, remaining = 900, maxChunkSize = 1024))
        assertTrue(TransferProtocol.validateChunk(2, 3, 512, 900, 1024) != null)
        assertTrue(TransferProtocol.validateChunk(3, 3, 0, 900, 1024) != null)
        assertTrue(TransferProtocol.validateChunk(3, 3, 1024, 900, 1024) != null)
        assertTrue(TransferProtocol.acknowledgementMatches(7, 7))
        assertFalse(TransferProtocol.acknowledgementMatches(6, 7))
    }

    @Test
    fun validatesHashesAndStreamsSha256WithoutLoadingEverything() {
        assertTrue(TransferProtocol.validSha256("a".repeat(64)))
        assertFalse(TransferProtocol.validSha256("a".repeat(63)))
        assertFalse(TransferProtocol.validSha256("z".repeat(64)))

        val empty = TransferProtocol.digestStream(ByteArrayInputStream(byteArrayOf()))
        val abc = TransferProtocol.digestStream(ByteArrayInputStream("abc".toByteArray()))
        assertEquals(0L, empty.size)
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", empty.sha256)
        assertEquals(3L, abc.size)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", abc.sha256)
    }

    @Test
    fun refusesOversizedDigestStreams() {
        try {
            TransferProtocol.digestStream(ByteArrayInputStream(byteArrayOf(1, 2, 3)), maxBytes = 2)
            throw AssertionError("Expected the stream size guard to reject the input")
        } catch (_: IllegalArgumentException) {
            // Expected: a stream cannot exceed the negotiated size bound.
        }
    }

    @Test
    fun stateMachineEnforcesApprovalTransferAndVerificationOrder() {
        val state = TransferStateMachine()
        assertTrue(state.advance(TransferPhase.CONNECTING))
        assertTrue(state.advance(TransferPhase.PREPARING))
        assertTrue(state.advance(TransferPhase.WAITING_APPROVAL))
        assertTrue(state.advance(TransferPhase.TRANSFERRING))
        assertTrue(state.advance(TransferPhase.VERIFYING))
        assertTrue(state.advance(TransferPhase.TRANSFERRING))
        assertTrue(state.advance(TransferPhase.VERIFYING))
        assertTrue(state.advance(TransferPhase.COMPLETED))
        assertFalse(state.advance(TransferPhase.TRANSFERRING))
        assertEquals(TransferPhase.COMPLETED, state.phase)
    }

    @Test
    fun cancellationCanBeResetForTheNextSession() {
        val cancellation = TransferCancellation()
        assertFalse(cancellation.isCancelled)
        cancellation.cancel()
        assertTrue(cancellation.isCancelled)
        cancellation.reset()
        assertFalse(cancellation.isCancelled)
    }

    @Test
    fun sessionWithAllFilesSkippedCanComplete() {
        val state = TransferStateMachine()
        assertTrue(state.advance(TransferPhase.CONNECTING))
        assertTrue(state.advance(TransferPhase.PREPARING))
        assertTrue(state.advance(TransferPhase.WAITING_APPROVAL))
        assertTrue(state.advance(TransferPhase.TRANSFERRING))
        assertTrue(state.advance(TransferPhase.COMPLETED))
    }

    @Test
    fun onlyIdsSeenByBothDiscoveryTransportsMatch() {
        val ble = listOf("0123456789abcdef", "aaaaaaaaaaaaaaaa")
        val wifi = listOf("aaaaaaaaaaaaaaaa", "bbbbbbbbbbbbbbbb")

        assertEquals(setOf("aaaaaaaaaaaaaaaa"), TransferProtocol.matchingPeerIds(ble, wifi))
    }
}
