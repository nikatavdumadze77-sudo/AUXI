package com.auxi.app.discovery

/** Tracks one asynchronous receiver-group preparation at a time. */
internal class ReceiverGroupReadiness {
    private var generation = 0L
    private var preparing = false
    var ready: Boolean = false
        private set

    fun begin(): Long? {
        if (preparing || ready) return null
        preparing = true
        return ++generation
    }

    fun isCurrent(token: Long): Boolean = token == generation && (preparing || ready)

    fun markReady(token: Long): Boolean {
        if (!isCurrent(token) || ready) return false
        preparing = false
        ready = true
        return true
    }

    fun invalidate(): Boolean {
        val wasReady = ready
        generation++
        preparing = false
        ready = false
        return wasReady
    }

    fun currentToken(): Long? = generation.takeIf { preparing || ready }
}
