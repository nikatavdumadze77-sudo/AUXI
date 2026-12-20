package com.auxi.app.ui

import com.auxi.app.SelectedFile
import org.junit.Assert.assertEquals
import org.junit.Test

class FilePresentationTest {
    @Test fun duplicateSelectionsAppearOnceInOrder() {
        val first = SelectedFile(null, "notes.txt", "text/plain", 10)
        val other = first.copy(size = 20)
        assertEquals(listOf(first, other), distinctDisplayFiles(listOf(first, first.copy(), other)))
    }

    @Test fun typesUseReadableLabels() {
        assertEquals("Application", fileTypeLabel("application/vnd.android.package-archive"))
        assertEquals("Image", fileTypeLabel("image/jpeg"))
        assertEquals("File", fileTypeLabel("application/octet-stream"))
    }
}
