package com.ioniq.diag

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Thread-safe circular log buffer that captures log lines in memory for fast access
 * AND appends them to a size-capped disk session file so they survive process death.
 *
 * On Application.onCreate():
 *   1. Rotate session.log → previous_run.log (if it exists)
 *   2. Start a fresh session file
 *
 * During runtime:
 *   - Uses immutable thread-safe [DateTimeFormatter] (safe across BLE Binder, IO, and UI threads)
 *   - Rotates session.log in-flight if it exceeds [MAX_SESSION_BYTES] so multi-hour drives
 *     cannot grow the log file unboundedly on flash storage
 */
object LogBuffer {
    private const val MAX_LINES = 500
    internal const val MAX_SESSION_BYTES = 1_500_000L // ~1.5 MB cap per session log file

    private val memoryBuffer = ArrayDeque<String>(MAX_LINES)

    private val timeFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS", Locale.US)
    private val sessionHeaderFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US)

    private val _version = MutableStateFlow(0L)
    /** Increments on every appended or cleared entry so UI viewers can observe live updates. */
    val version: StateFlow<Long> = _version.asStateFlow()

    private var initialized = false
    private var sessionDir: File? = null
    private var writer: BufferedWriter? = null
    private var bytesWritten: Long = 0L

    /** Initialize disk-backed storage — call from Application.onCreate(). */
    fun initialize(context: Context) {
        synchronized(memoryBuffer) {
            if (initialized) return

            val logDir = File(context.filesDir, "logs")
            logDir.mkdirs()
            sessionDir = logDir

            rotateAndOpenSessionLocked(logDir, reason = "Session started")
            memoryBuffer.clear()
            initialized = true
            _version.value++
        }
    }

    private fun rotateAndOpenSessionLocked(logDir: File, reason: String) {
        val sessionFile = File(logDir, "session.log")
        val previousFile = File(logDir, "previous_run.log")

        try { writer?.close() } catch (_: Exception) {}
        writer = null

        if (sessionFile.exists() && sessionFile.length() > 0) {
            try {
                if (previousFile.exists()) previousFile.delete()
                sessionFile.renameTo(previousFile)
            } catch (_: Exception) {
                // best-effort rotation
            }
        }

        try {
            sessionFile.createNewFile()
            val bw = BufferedWriter(FileWriter(sessionFile, /* append = */ true))
            val header = "── $reason: ${LocalDateTime.now().format(sessionHeaderFmt)} ──\n"
            bw.write(header)
            bw.flush()
            writer = bw
            bytesWritten = header.length.toLong()
        } catch (_: Exception) {
            writer = null
            bytesWritten = 0L
        }
    }

    /** Append a log line — writes to both in-memory ring buffer AND session file. */
    fun append(priority: Int, tag: String?, message: String, throwable: Throwable? = null) {
        val ts = LocalTime.now().format(timeFmt)
        val p = when (priority) {
            android.util.Log.VERBOSE -> "V"
            android.util.Log.DEBUG -> "D"
            android.util.Log.INFO -> "I"
            android.util.Log.WARN -> "W"
            android.util.Log.ERROR -> "E"
            android.util.Log.ASSERT -> "F"
            else -> "?"
        }
        val tagStr = tag?.take(20) ?: "—"
        val line = "$ts $p/$tagStr: $message"

        val stackSuffix: String? = throwable?.let {
            "  " + it.stackTraceToString().lineSequence().take(10).joinToString("\n")
        }

        synchronized(memoryBuffer) {
            if (memoryBuffer.size >= MAX_LINES) memoryBuffer.removeFirst()
            memoryBuffer.addLast(line)
            if (stackSuffix != null) {
                if (memoryBuffer.size >= MAX_LINES) memoryBuffer.removeFirst()
                memoryBuffer.addLast(stackSuffix)
            }

            try {
                val dir = sessionDir
                if (dir != null && bytesWritten >= MAX_SESSION_BYTES) {
                    rotateAndOpenSessionLocked(dir, reason = "Session rotated (size cap)")
                }
                writer?.let {
                    it.write(line)
                    it.newLine()
                    bytesWritten += line.length + 1
                    if (stackSuffix != null) {
                        it.write(stackSuffix)
                        it.newLine()
                        bytesWritten += stackSuffix.length + 1
                    }
                    it.flush()
                }
            } catch (_: Exception) {
                // Swallow — never let logging crash the app
            }
            _version.value++
        }
    }

    /** Snapshot of the most recent in-memory log lines (newest last). */
    fun drain(): List<String> = synchronized(memoryBuffer) { memoryBuffer.toList() }

    /** Clear in-memory ring buffer (preserving disk logs for crash diagnostics). */
    fun clearMemory() {
        synchronized(memoryBuffer) {
            memoryBuffer.clear()
            _version.value++
        }
    }

    /**
     * Load previous run's log lines (the session file that rotated on the last startup).
     * Returns null if no previous run exists or it's unreadable.
     */
    fun getPreviousRunLogs(context: Context): List<String>? {
        val previousFile = File(context.filesDir, "logs/previous_run.log")
        if (!previousFile.exists() || previousFile.length() == 0L) return null
        return try {
            previousFile.readLines().takeLast(MAX_LINES).ifEmpty { null }
        } catch (_: Exception) {
            null
        }
    }

    /** Flush to disk immediately. */
    fun flush() {
        synchronized(memoryBuffer) {
            try {
                writer?.flush()
            } catch (_: Exception) { /* best effort */ }
        }
    }

    /** Internal Timber tree that forwards every log to the ring buffer + disk. */
    class TimberTree : timber.log.Timber.DebugTree() {
        override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
            append(priority, tag, message, t)
        }
    }
}
