package com.llme.app.data

import android.content.Context
import android.os.Build
import com.llme.app.BuildConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object DiagnosticLogger {
    private const val MAX_BYTES = 128 * 1024
    private val lock = Any()
    private val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    private fun logFile(context: Context): File {
        val dir = File(context.filesDir, "logs").apply { mkdirs() }
        return File(dir, "llme_diagnostic.log")
    }

    fun log(context: Context, tag: String, message: String) {
        synchronized(lock) {
            runCatching {
                val file = logFile(context)
                if (file.exists() && file.length() > MAX_BYTES) {
                    val tail = file.readText().takeLast(MAX_BYTES / 2)
                    file.writeText(tail)
                }
                val ts = fmt.format(Date())
                file.appendText("[$ts] [$tag] $message\n")
            }
        }
    }

    fun logError(context: Context, tag: String, message: String, err: Throwable? = null) {
        val detail = err?.let { " | ${it::class.simpleName}: ${it.message}" } ?: ""
        log(context, "ERR/$tag", "$message$detail")
    }

    fun prepareExportFile(context: Context, engineVersion: String): File {
        synchronized(lock) {
            val dir = File(context.filesDir, "logs").apply { mkdirs() }
            val exportFile = File(dir, "LLME_Diagnostic_Report.txt")
            val header = buildString {
                appendLine("=== LLME Diagnostic Log (Offline · Privacy Safe) ===")
                appendLine("App Version : ${BuildConfig.VERSION_NAME}")
                appendLine("Core Engine : $engineVersion")
                appendLine("Android     : ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                appendLine("Primary ABI : ${Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"}")
                appendLine("Generated   : ${fmt.format(Date())}")
                appendLine("====================================================")
                appendLine()
            }
            val body = runCatching {
                val f = logFile(context)
                if (f.exists()) f.readText() else "(No diagnostic events recorded yet.)\n"
            }.getOrDefault("(Unable to read local log.)\n")
            exportFile.writeText(header + body)
            return exportFile
        }
    }
}
