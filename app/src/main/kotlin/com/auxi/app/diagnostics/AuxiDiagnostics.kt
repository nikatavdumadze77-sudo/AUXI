package com.auxi.app.diagnostics

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedDeque

/**
 * Structured, thread-safe session diagnostics for NFC, BLE, Wi-Fi Direct, and TCP.
 * Persists recent events to filesDir/auxi_diag.log so small device logcat buffers never lose events.
 * Never logs cryptographic keys, private secrets, or file contents.
 */
object AuxiDiagnostics {
    private const val TAG = "AUXI.Diag"
    private const val MAX_EVENTS = 250
    private const val MAX_LOG_BYTES = 128 * 1024L

    enum class Component {
        SESSION, NFC, BLE, GATT, P2P, TCP, TRANSFER
    }

    data class Event(
        val timestampUtc: String,
        val elapsedMs: Long,
        val sessionId: String,
        val component: Component,
        val event: String,
        val detail: String = ""
    )

    private val events = ConcurrentLinkedDeque<Event>()
    @Volatile private var currentSessionId: String = "boot"
    @Volatile private var sessionStartMs: Long = System.currentTimeMillis()
    @Volatile private var logFile: File? = null
    private val fileLock = Any()

    fun init(context: Context) {
        try {
            val file = File(context.applicationContext.filesDir, "auxi_diag.log")
            logFile = file
            record(Component.SESSION, "DIAG_INIT", "file=${file.name}")
        } catch (_: Throwable) {
        }
    }

    fun startSession(trigger: String): String {
        val id = UUID.randomUUID().toString().replace("-", "").take(8)
        currentSessionId = id
        sessionStartMs = System.currentTimeMillis()
        record(Component.SESSION, "SESSION_START", "trigger=$trigger", id)
        return id
    }

    fun currentSession(): String = currentSessionId

    fun record(
        component: Component,
        event: String,
        detail: String = "",
        sessionId: String = currentSessionId
    ) {
        val now = System.currentTimeMillis()
        val elapsed = (now - sessionStartMs).coerceAtLeast(0L)
        val ts = formatUtc(now)
        val entry = Event(ts, elapsed, sessionId, component, event, detail)
        events.addLast(entry)
        while (events.size > MAX_EVENTS) {
            events.pollFirst()
        }
        val msg = "[$ts +${elapsed}ms] sid=$sessionId [${component.name}] $event" +
            if (detail.isNotBlank()) " | $detail" else ""
        appendToFile(msg)
        try {
            Log.i(TAG, msg)
        } catch (_: Throwable) {
            // Unit-test JVM fallback when android.util.Log is mocked/unavailable
        }
    }

    fun recordError(
        component: Component,
        event: String,
        detail: String = "",
        throwable: Throwable? = null,
        sessionId: String = currentSessionId
    ) {
        val errInfo = throwable?.let { "${it::class.java.simpleName}: ${it.message ?: "no message"}" }
        val combined = listOfNotNull(
            detail.takeIf { it.isNotBlank() },
            errInfo
        ).joinToString(" | ")
        val now = System.currentTimeMillis()
        val elapsed = (now - sessionStartMs).coerceAtLeast(0L)
        val ts = formatUtc(now)
        val entry = Event(ts, elapsed, sessionId, component, event, combined)
        events.addLast(entry)
        while (events.size > MAX_EVENTS) {
            events.pollFirst()
        }
        val msg = "[$ts +${elapsed}ms] sid=$sessionId [${component.name}] $event" +
            if (combined.isNotBlank()) " | $combined" else ""
        appendToFile(msg)
        try {
            Log.w(TAG, msg)
        } catch (_: Throwable) {
        }
    }

    fun recentEvents(): List<Event> = events.toList()

    fun dumpText(): String = events.joinToString("\n") { e ->
        val d = if (e.detail.isNotBlank()) " | ${e.detail}" else ""
        "[${e.timestampUtc} +${e.elapsedMs}ms] sid=${e.sessionId} [${e.component.name}] ${e.event}$d"
    }

    fun clear() {
        events.clear()
    }

    private fun appendToFile(line: String) {
        val file = logFile ?: return
        synchronized(fileLock) {
            try {
                if (file.exists() && file.length() > MAX_LOG_BYTES) {
                    val tail = file.readLines().takeLast(120).joinToString("\n")
                    file.writeText(if (tail.isNotEmpty()) "$tail\n" else "")
                }
                file.appendText(line + "\n")
            } catch (_: Throwable) {
            }
        }
    }

    private fun formatUtc(millis: Long): String {
        val sdf = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
        return sdf.format(Date(millis))
    }
}
