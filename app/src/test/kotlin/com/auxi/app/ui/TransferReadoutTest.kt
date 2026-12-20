package com.auxi.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TransferReadoutTest {
    @Test fun reportsKnownProgressAndRemainingBytes() {
        val result = transferReadout(29, 100)
        assertEquals(29, result.percent)
        assertEquals(71L, result.remainingBytes)
    }

    @Test fun completionRequiresTheReportedTotal() {
        assertEquals(100, transferReadout(50, 50).percent)
        assertEquals(99, transferReadout(Long.MAX_VALUE - 1, Long.MAX_VALUE).percent)
    }

    @Test fun unknownOrInconsistentTotalsDoNotShowPercent() {
        for ((bytes, total) in listOf(0L to 0L, 12L to -1L, -1L to 20L, 21L to 20L)) {
            assertNull(transferReadout(bytes, total).percent)
            assertNull(transferReadout(bytes, total).remainingBytes)
        }
    }
}
