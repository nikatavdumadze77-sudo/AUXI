package com.auxi.app.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AuxiDiagnosticsTest {
    @Before
    fun setUp() {
        AuxiDiagnostics.clear()
    }

    @Test
    fun startSessionCreatesUniqueEightCharIdAndRecordsStart() {
        val sid = AuxiDiagnostics.startSession("manual_connect")
        assertEquals(8, sid.length)
        assertEquals(sid, AuxiDiagnostics.currentSession())
        val events = AuxiDiagnostics.recentEvents()
        assertEquals(1, events.size)
        assertEquals(AuxiDiagnostics.Component.SESSION, events[0].component)
        assertEquals("SESSION_START", events[0].event)
        assertTrue(events[0].detail.contains("trigger=manual_connect"))
    }

    @Test
    fun recordAndDumpTextIncludeComponentEventAndDetail() {
        val sid = AuxiDiagnostics.startSession("nfc_tap")
        AuxiDiagnostics.record(AuxiDiagnostics.Component.NFC, "APDU_SELECT_RESP", "sw=9000", sid)
        AuxiDiagnostics.recordError(
            AuxiDiagnostics.Component.P2P,
            "P2P_CONNECT_FAILED",
            "reason=BUSY",
            IllegalStateException("busy"),
            sid
        )
        val dump = AuxiDiagnostics.dumpText()
        assertTrue(dump.contains("[NFC] APDU_SELECT_RESP | sw=9000"))
        assertTrue(dump.contains("[P2P] P2P_CONNECT_FAILED | reason=BUSY | IllegalStateException: busy"))
    }
}
