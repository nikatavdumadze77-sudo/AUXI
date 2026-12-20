package com.auxi.app.transfer

import com.auxi.app.SelectedFile
import java.io.ByteArrayInputStream
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class OutgoingFileSizesTest {
    private fun file(size: Long) = SelectedFile(null, "document", "application/octet-stream", size)

    @Test
    fun acceptsKnownSizesIncludingEmptyFiles() {
        assertNull(validateOutgoingFileSizes(listOf(file(0), file(12))))
    }

    @Test
    fun rejectsUnknownAndOversizedFilesBeforeTransfer() {
        assertTrue(validateOutgoingFileSizes(listOf(file(-1)))!!.contains("unknown"))
        assertTrue(validateOutgoingFileSizes(listOf(file(TransferProtocol.MAX_FILE_SIZE + 1))) != null)
        assertTrue(validateOutgoingFileSizes(emptyList()) != null)
        assertTrue(validateOutgoingFileSizes(List(TransferProtocol.MAX_FILES + 1) { file(0) }) != null)
    }

    @Test
    fun rejectsSourceThatGrewBeyondItsDeclaredLength() {
        val source = ByteArrayInputStream(byteArrayOf(1, 2))
        assertTrue(source.read() == 1)
        assertThrows(TransferCoordinator.TransferException::class.java) { requireSourceEnd(source, "document") }
    }

    @Test
    fun acceptsExactEndIncludingEmptySource() {
        requireSourceEnd(ByteArrayInputStream(byteArrayOf()), "empty")
        val source = ByteArrayInputStream(byteArrayOf(1))
        source.read()
        requireSourceEnd(source, "document")
    }
}
