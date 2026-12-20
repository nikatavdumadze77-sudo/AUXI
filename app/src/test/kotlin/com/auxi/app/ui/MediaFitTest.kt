package com.auxi.app.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaFitTest {
    @Test fun portraitAndLandscapeFitWithoutCropping() {
        for ((width, height) in listOf(1080 to 1920, 1920 to 1080, 1 to 1, 4000 to 500)) {
            val (w, h) = fitMedia(width, height, 320.dp, 420.dp)
            assertTrue(w.value <= 320f && h.value <= 420f)
            assertEquals(width.toFloat() / height, w.value / h.value, .001f)
        }
    }

    @Test fun smallLandscapeWindowStaysWithinBounds() {
        val (w, h) = fitMedia(1080, 1920, 480.dp, 110.dp)
        assertTrue(w.value <= 480f && h.value <= 110f)
        assertEquals(110f, h.value, .001f)
    }

    @Test fun veryTallMediaStillFits() {
        val (w, h) = fitMedia(1, 10000, 320.dp, 420.dp)
        assertTrue(w.value <= 320f && h.value <= 420.001f)
    }
}
