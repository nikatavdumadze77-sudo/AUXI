package com.auxi.app.ui

import com.auxi.app.TransferVisualStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VisualMotionTest {
    @Test fun orbitReturnsToItsStartingPointAfterOneTurn() {
        val start = orbitalPosition(2, 6, 100f, 88f)
        val end = orbitalPosition(2, 6, 100f, 88f, 360f)
        assertEquals(start.first, end.first, .001f)
        assertEquals(start.second, end.second, .001f)
    }
    @Test fun glowRequiresTransferAndProgress() {
        for (stage in TransferVisualStage.values()) {
            assertFalse(showTransferGlow(stage, false))
            assertEquals(stage == TransferVisualStage.TRANSFERRING, showTransferGlow(stage, true))
        }
    }

    @Test fun beamRequiresNfcAndWaveStage() {
        for (stage in TransferVisualStage.values()) {
            assertFalse(showNfcBeam(stage, false))
            assertEquals(stage == TransferVisualStage.TAP_OUTBOUND_WAVE ||
                stage == TransferVisualStage.TAP_INBOUND_WAVE, showNfcBeam(stage, true))
        }
    }

    @Test fun dragTracksPositionAndTurnsClockwiseInBothDirections() {
        val motion = NavigationMotion(0)
        motion.dragBy(.4f)
        assertEquals(.4f, motion.fraction, .001f)
        assertEquals(72f, motion.angle, .001f)
        motion.dragBy(-.2f)
        assertEquals(.2f, motion.fraction, .001f)
        assertTrue(motion.angle > 72f)
        motion.dragBy(2f)
        assertEquals(1f, motion.fraction, .001f)
    }

    @Test fun satelliteTargetsDoNotOverlapAtSupportedWidths() {
        for (width in listOf(180f, 240f, 280f, 360f)) {
            val count = if (width < 250f) 4 else 6
            val rx = minOf((width - 48f) / 2f, 108f)
            for (n in 1..count) for (i in 0 until n) for (j in i + 1 until n) {
                val a = orbitalPosition(i, n, rx, 58f)
                val b = orbitalPosition(j, n, rx, 58f)
                val dx = a.first - b.first
                val dy = a.second - b.second
                assertTrue("Overlapping targets at width $width", dx * dx + dy * dy >= 48f * 48f)
            }
        }
    }
}
