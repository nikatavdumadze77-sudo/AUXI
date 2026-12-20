package com.auxi.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionAttemptGuardTest {
    @Test
    fun duplicateAttemptCannotReplacePendingTimeout() {
        val guard = ConnectionAttemptGuard()
        val token = guard.begin()!!
        assertNull(guard.begin())
        assertTrue(guard.isCurrent(token))
    }

    @Test
    fun completedAttemptCannotExpireALaterAttempt() {
        val guard = ConnectionAttemptGuard()
        val old = guard.begin()!!
        guard.finish()
        assertFalse(guard.isCurrent(old))
        val current = guard.begin()!!
        assertFalse(guard.isCurrent(old))
        assertTrue(guard.isCurrent(current))
        guard.finish()
        assertFalse(guard.isCurrent(current))
    }
}
