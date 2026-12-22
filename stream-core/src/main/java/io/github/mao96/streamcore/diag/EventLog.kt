package io.github.mao96.streamcore.diag

import android.content.Context
import io.github.mao96.streamcore.config.UrlBuilder
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * A small on-phone log of connection events, failures and crashes, kept across Stop and app
 * restarts so a field problem can be traced afterwards. Never uploaded: it leaves the phone only
 * when the user shares diagnostics. Stream keys and passwords are redacted before writing.
 */
object EventLog {
    private const val FILE = "events.log"
    private const val MAX_BYTES = 128 * 1024
    private const val KEEP_LINES = 800

    @Volatile private var file: File? = null
    @Volatile private var crashHandlerInstalled = false

    /** Call once per process (Application or the service); safe to call again. */
    @Synchronized
    fun init(context: Context) {
        if (file == null) file = File(context.applicationContext.filesDir, FILE)
        if (!crashHandlerInstalled) {
            crashHandlerInstalled = true
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { t, e ->
                runCatching { log("CRASH in ${t.name}: ${e.stackTraceToString().lines().take(25).joinToString("\n  ")}") }
                previous?.uncaughtException(t, e)
            }
        }
    }

    fun log(message: String) {
        val f = file ?: return
        val line = "${stamp()} ${clean(message)}\n"
        synchronized(this) {
            runCatching {
                f.appendText(line)
                if (f.length() > MAX_BYTES) f.writeText(trim(f.readLines(), KEEP_LINES).joinToString("\n", postfix = "\n"))
            }
        }
    }

    /** The last [lines] lines, oldest first. */
    fun tail(lines: Int = 150): List<String> = synchronized(this) {
        runCatching { file?.takeIf { it.exists() }?.readLines()?.takeLast(lines) }.getOrNull().orEmpty()
    }

    fun clear() = synchronized(this) { runCatching { file?.delete() } }

    /** Keeps the newest [keep] non-blank lines. */
    fun trim(lines: List<String>, keep: Int): List<String> = lines.filter { it.isNotBlank() }.takeLast(keep)

    /** Redacts credentials in any URL inside [text] and keeps it on one logical entry. */
    fun clean(text: String): String = UrlBuilder.redact(text).replace("\r", "")

    private fun stamp(): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
}
