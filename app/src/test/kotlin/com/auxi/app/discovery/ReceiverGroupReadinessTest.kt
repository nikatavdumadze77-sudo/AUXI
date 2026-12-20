package com.auxi.app.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceiverGroupReadinessTest {
    @Test
    fun preparationDoesNotBecomeReadyUntilConfirmed() {
        val readiness = ReceiverGroupReadiness()
        val token = readiness.begin()!!
        assertFalse(readiness.ready)
        assertNull(readiness.begin())
        assertTrue(readiness.markReady(token))
        assertTrue(readiness.ready)
        assertFalse(readiness.markReady(token))
        assertNull(readiness.begin())
    }

    @Test
    fun cancellationRejectsLateCallbacks() {
        val readiness = ReceiverGroupReadiness()
        val oldToken = readiness.begin()!!
        assertFalse(readiness.invalidate())
        val newToken = readiness.begin()!!
        assertFalse(readiness.markReady(oldToken))
        assertFalse(readiness.ready)
        assertTrue(readiness.markReady(newToken))
        assertEquals(newToken, readiness.currentToken())
    }

    @Test
    fun losingReadyGroupAllowsFreshPreparation() {
        val readiness = ReceiverGroupReadiness()
        val token = readiness.begin()!!
        readiness.markReady(token)
        assertTrue(readiness.invalidate())
        assertFalse(readiness.ready)
        assertNull(readiness.currentToken())
        assertFalse(readiness.markReady(token))
        assertNotNull(readiness.begin())
    }
}
