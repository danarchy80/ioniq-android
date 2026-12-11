package com.ioniq.diag

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.core.content.FileProvider
import com.ioniq.BuildConfig
import com.ioniq.data.model.VehicleTelemetry
import timber.log.Timber
import java.io.File

/**
 * Composes and launches a support email with the full diagnostic report attached
 * as a `.txt` file via [FileProvider] (avoiding Binder `TransactionTooLargeException`
 * when session + previous-run + logcat logs exceed Intent parcel limits).
 *
 * Falls back to inline text if file creation fails, and to clipboard copy only
 * when no email-capable app is installed.
 */
object SupportEmailSender {

    private const val DEFAULT_SUPPORT_EMAIL = "support@ioniq.app"
    private const val SUBJECT = "Ioniq OBD-II Support Request"
    private const val INLINE_FALLBACK_MAX_CHARS = 40_000

    sealed class Result {
        data object EmailClientLaunched : Result()
        data class CopiedToClipboard(val supportEmail: String, val fullBody: String) : Result()
    }

    fun launch(context: Context, telemetry: VehicleTelemetry? = null): Result {
        val diagnostics = try {
            SupportEmailCollector.collect(context, telemetry)
        } catch (e: Exception) {
            Timber.e(e, "Failed to collect diagnostics")
            "[Error collecting diagnostics: ${e.message}]"
        }

        val destination = BuildConfig.SUPPORT_EMAIL
            .takeIf { it.isNotBlank() && it != "unconfigured" }
            ?: DEFAULT_SUPPORT_EMAIL

        val attachmentUri = writeDiagnosticsAttachment(context, diagnostics)

        val emailBody = if (attachmentUri != null) {
            buildCompactPromptWithAttachmentNote(context, telemetry)
        } else {
            buildInlineBody(diagnostics.takeLast(INLINE_FALLBACK_MAX_CHARS))
        }

        val intent = Intent(Intent.ACTION_SEND).apply {
            type = if (attachmentUri != null) "text/plain" else "message/rfc822"
            putExtra(Intent.EXTRA_EMAIL, arrayOf(destination))
            putExtra(Intent.EXTRA_SUBJECT, SUBJECT)
            putExtra(Intent.EXTRA_TEXT, emailBody)
            if (attachmentUri != null) {
                putExtra(Intent.EXTRA_STREAM, attachmentUri)
                clipData = ClipData.newRawUri("ioniq-diagnostics.txt", attachmentUri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }

        val chooser = Intent.createChooser(intent, "Send support email via…").apply {
            if (context !is android.app.Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        return try {
            context.startActivity(chooser)
            Result.EmailClientLaunched
        } catch (e: ActivityNotFoundException) {
            Timber.w(e, "No email client available — copying diagnostics to clipboard")
            copyToClipboard(context, destination, buildInlineBody(diagnostics))
        } catch (e: Exception) {
            Timber.e(e, "Failed to launch email chooser — falling back to clipboard")
            copyToClipboard(context, destination, buildInlineBody(diagnostics))
        }
    }

    private fun writeDiagnosticsAttachment(context: Context, diagnostics: String): Uri? =
        try {
            val dir = File(context.cacheDir, "support").apply { mkdirs() }
            val file = File(dir, "ioniq-diagnostics.txt")
            file.writeText(diagnostics, Charsets.UTF_8)
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        } catch (e: Exception) {
            Timber.w(e, "Could not stage FileProvider attachment, falling back to inline body")
            null
        }

    private fun copyToClipboard(context: Context, destination: String, fullBody: String): Result {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clipLabel = "$SUBJECT — for $destination"
        val clipText = """
            To: $destination
            Subject: $SUBJECT

            $fullBody
        """.trimIndent()
        try {
            clipboard.setPrimaryClip(ClipData.newPlainText(clipLabel, clipText))
            Toast.makeText(
                context,
                "Diagnostics copied to clipboard — paste into any email to $destination",
                Toast.LENGTH_LONG
            ).show()
        } catch (e: Exception) {
            Timber.w(e, "Could not show clipboard toast")
        }
        return Result.CopiedToClipboard(destination, fullBody)
    }

    private fun buildCompactPromptWithAttachmentNote(
        context: Context,
        telemetry: VehicleTelemetry?
    ): String {
        val pkgInfo = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0)
        }.getOrNull()
        val version = pkgInfo?.versionName ?: "unknown"
        val socSummary = telemetry?.soc?.let { "%.1f%%".format(it) } ?: "N/A"
        return """
            ── Please describe your issue above this line ──

            ─────────── DIAGNOSTIC SUMMARY ───────────
            App: $version (${BuildConfig.BUILD_TYPE})
            Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})
            Latest SOC: $socSummary
            Full logs & crash diagnostics attached: ioniq-diagnostics.txt
        """.trimIndent()
    }

    private fun buildInlineBody(diagnostics: String): String = """
        ── Please describe your issue above this line ──

        ─────────── DIAGNOSTIC DATA (below) ───────────
        $diagnostics
    """.trimIndent()
}
