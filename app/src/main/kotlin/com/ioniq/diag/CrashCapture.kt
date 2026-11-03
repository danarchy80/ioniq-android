package com.ioniq.diag

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Uncaught-exception capture that survives process death.
 *
 * Android writes FATAL stack traces to the system logcat, but the buffer
 * rotates quickly and the app's own LogBuffer only sees Timber lines — so a
 * crash typically leaves us with logs that stop right before the interesting
 * moment and no stack trace at all (exactly what happened with the
 * "crashing after a long while" poll-loop reports).
 *
 * This handler (installed first thing in Application.onCreate) writes the
 * full stack trace + thread info to BOTH:
 *   - files/logs/crash.log  (persisted, shown in support-email diagnostics)
 *   - LogBuffer             (flushed to the session file synchronously)
 * before delegating to the previous handler (system default → process death).
 */
object CrashCapture {

    private const val MAX_TRACE_LINES = 80

    fun install(context: Context) {
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
                val sb = StringBuilder()
                sb.append("═══ FATAL EXCEPTION ═══\n")
                sb.append("Time: $ts\n")
                sb.append("Thread: ${thread.name} (id=${thread.id})\n")
                sb.append("Process: ${android.os.Process.myPid()}\n")
                sb.append("${throwable.javaClass.name}: ${throwable.message}\n")
                throwable.stackTraceToString()
                    .lineSequence()
                    .take(MAX_TRACE_LINES)
                    .forEach { sb.append(it).append('\n') }
                val cause = throwable.cause
                if (cause != null && cause !== throwable) {
                    sb.append("Caused by: ${cause::class.java.name}: ${cause.message}\n")
                    cause.stackTraceToString()
                        .lineSequence()
                        .take(30)
                        .forEach { sb.append(it).append('\n') }
                }
                sb.append("═══ END FATAL EXCEPTION ═══\n")
                val text = sb.toString()

                // 1. Persistent crash file — overwritten per crash, read by
                //    SupportEmailCollector so the trace reaches support emails.
                val logDir = File(appContext.filesDir, "logs")
                logDir.mkdirs()
                File(logDir, "crash.log").writeText(text)

                // 2. LogBuffer → ring buffer + session file (flushed synchronously,
                //    so it lands in previous_run.log even though we're about to die).
                text.lineSequence().forEach { line ->
                    LogBuffer.append(android.util.Log.ASSERT, "CrashCapture", line.trim())
                }
            } catch (_: Throwable) {
                // Never let the handler itself fail — best effort only.
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    /** The last captured crash trace, or null if none on disk. */
    fun getLastCrash(context: Context): String? = try {
        val f = File(context.filesDir, "logs/crash.log")
        if (f.exists() && f.length() > 0) f.readText() else null
    } catch (_: Exception) {
        null
    }
}
