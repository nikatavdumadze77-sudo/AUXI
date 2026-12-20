package com.auxi.app.ui

import com.auxi.app.SelectedFile
import com.auxi.app.sameSelectedFile
import com.auxi.app.appendSelectedFiles
import com.auxi.app.mergePendingShares
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelectionIdentityTest {
    @Test fun pendingSharesKeepEarlierItemsAndPreserveOrder() {
        assertEquals(listOf("a", "b", "c"), mergePendingShares(listOf("a", "b"), listOf("b", "c")))
    }

    @Test fun incomingFilesPreserveExistingSelectionsAndIgnoreDuplicates() {
        val first = SelectedFile(null, "first.txt", "text/plain", 10)
        val second = SelectedFile(null, "second.txt", "text/plain", 20)
        val selection = mutableListOf(first)
        appendSelectedFiles(selection, listOf(first.copy(), second, second.copy()))
        assertEquals(listOf(first, second), selection)
        appendSelectedFiles(selection, emptyList())
        assertEquals(listOf(first, second), selection)
    }

    @Test fun matchingMetadataForUriLessFilesIsTheSameSelection() {
        val file = SelectedFile(null, "notes.txt", "text/plain", 10)
        assertTrue(sameSelectedFile(file, file.copy()))
    }

    @Test fun differentFilesAreNotMergedByNameAlone() {
        val file = SelectedFile(null, "notes.txt", "text/plain", 10)
        assertFalse(sameSelectedFile(file, file.copy(size = 11)))
    }
}
