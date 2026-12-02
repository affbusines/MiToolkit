package dev.mitoolkit.app

import android.content.Context
import android.util.Log
import timber.log.Timber
import java.io.File
import java.io.FileWriter
import java.io.PrintWriter
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Timber tree that writes logs to a file in app-private storage.
 * Used alongside DebugTree in debug builds.
 */
class FileLoggingTree(private val context: Context) : Timber.Tree() {

    private val logDir: File by lazy {
        File(context.filesDir, "logs").also { it.mkdirs() }
    }

    private val logFile: File by lazy {
        val date = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd"))
        File(logDir, "mitoolkit-$date.log")
    }

    override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
        if (priority < Log.INFO) return // Only INFO and above to file
        try {
            val levelLabel = when (priority) {
                Log.INFO -> "I"
                Log.WARN -> "W"
                Log.ERROR -> "E"
                Log.ASSERT -> "A"
                else -> "V"
            }
            val time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss.SSS"))
            PrintWriter(FileWriter(logFile, true)).use { pw ->
                pw.println("$time $levelLabel/${tag ?: "MiToolkit"}: $message")
                t?.let { pw.println("  Caused by: ${it.message}") }
            }
        } catch (_: Exception) {
            // Don't crash the app on log failure
        }
    }
}
