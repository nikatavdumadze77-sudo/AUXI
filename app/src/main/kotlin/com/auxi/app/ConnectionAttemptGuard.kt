package com.auxi.app

/** Owns the lifetime of one pending activity-level connection timeout. */
internal class ConnectionAttemptGuard {
    private var generation = 0L
    private var active: Long? = null

    fun begin(): Long? {
        if (active != null) return null
        return (++generation).also { active = it }
    }

    fun isCurrent(token: Long): Boolean = active == token

    fun finish() {
        active = null
    }
}
