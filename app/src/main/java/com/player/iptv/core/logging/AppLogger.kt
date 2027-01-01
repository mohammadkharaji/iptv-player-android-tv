package com.player.iptv.core.logging

import android.content.Context
import android.util.Log
import com.player.iptv.BuildConfig
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Lightweight rolling file logger for TV diagnostics.
 * Stores logs in external app-specific filesDir (`logs/app.log`) when available so they can be
 * read via `adb pull /sdcard/Android/data/<pkg>/files/logs/app.log` even on release builds.
 */
object AppLogger {
    private const val LOG_TAG = "IPTV_DIAG"
    private const val LOG_DIR_NAME = "logs"
    private const val LOG_FILE_NAME = "app.log"
    private const val PREV_LOG_FILE_NAME = "app.log.prev"
    private const val MAX_FILE_BYTES = 256L * 1024L

    private val lock = Any()
    private val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    private val passwordQueryRegex = Regex("""(?i)(password=)[^&\s]+""")
    private val usernameQueryRegex = Regex("""(?i)(username=)[^&\s]+""")
    private val streamCredPathRegex = Regex("""(/(?:live|movie|series)/)[^/\s]+/[^/\s]+/""")

    @Volatile
    private var logDir: File? = null

    @Volatile
    private var crashHandlerInstalled = false

    fun init(context: Context) {
        val appCtx = context.applicationContext
        val dir = appCtx.getExternalFilesDir(LOG_DIR_NAME) ?: File(appCtx.filesDir, LOG_DIR_NAME)
        initWithDirectory(dir)
        i(
            "App",
            "Logger initialized v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) path=${logFilePath()}",
        )
    }

    internal fun initWithDirectory(dir: File) {
        synchronized(lock) {
            if (!dir.exists()) {
                dir.mkdirs()
            }
            logDir = dir
        }
    }

    fun installCrashHandler() {
        synchronized(lock) {
            if (crashHandlerInstalled) return
            crashHandlerInstalled = true
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                runCatching {
                    e("CRASH", "Uncaught exception on thread=${thread.name}", throwable)
                }
                previous?.uncaughtException(thread, throwable)
            }
        }
    }

    fun i(
        tag: String,
        message: String,
    ) {
        log("I", tag, message, null)
    }

    fun w(
        tag: String,
        message: String,
        throwable: Throwable? = null,
    ) {
        log("W", tag, message, throwable)
    }

    fun e(
        tag: String,
        message: String,
        throwable: Throwable? = null,
    ) {
        log("E", tag, message, throwable)
    }

    fun logFilePath(): String {
        val dir = logDir ?: return ""
        return File(dir, LOG_FILE_NAME).absolutePath
    }

    fun readRecentLines(maxLines: Int = 200): String {
        if (maxLines <= 0) return ""
        val lines =
            synchronized(lock) {
                val dir = logDir ?: return ""
                val result = mutableListOf<String>()
                val prev = File(dir, PREV_LOG_FILE_NAME)
                val current = File(dir, LOG_FILE_NAME)
                if (prev.exists()) {
                    runCatching { result.addAll(prev.readLines(Charsets.UTF_8)) }
                }
                if (current.exists()) {
                    runCatching { result.addAll(current.readLines(Charsets.UTF_8)) }
                }
                if (result.size > maxLines) {
                    result.takeLast(maxLines)
                } else {
                    result
                }
            }
        return lines.joinToString("\n")
    }

    fun clear() {
        synchronized(lock) {
            val dir = logDir ?: return
            runCatching { File(dir, LOG_FILE_NAME).delete() }
            runCatching { File(dir, PREV_LOG_FILE_NAME).delete() }
        }
    }

    internal fun sanitize(raw: String): String {
        var text = passwordQueryRegex.replace(raw, "$1***")
        text = usernameQueryRegex.replace(text, "$1***")
        text = streamCredPathRegex.replace(text, "$1***/***/")
        return text
    }

    private fun log(
        level: String,
        tag: String,
        message: String,
        throwable: Throwable?,
    ) {
        val cleanMsg = sanitize(message)
        if (BuildConfig.DEBUG) {
            when (level) {
                "E" -> Log.e(LOG_TAG, "[$tag] $cleanMsg", throwable)
                "W" -> Log.w(LOG_TAG, "[$tag] $cleanMsg", throwable)
                else -> Log.i(LOG_TAG, "[$tag] $cleanMsg")
            }
        }
        val stack =
            throwable
                ?.let {
                    val sw = StringWriter()
                    it.printStackTrace(PrintWriter(sw))
                    "\n${sanitize(sw.toString().trimEnd())}"
                }.orEmpty()

        synchronized(lock) {
            val dir = logDir ?: return
            runCatching {
                if (!dir.exists()) dir.mkdirs()
                val file = File(dir, LOG_FILE_NAME)
                val ts = timeFormat.format(Date())
                val entry = "$ts $level/$tag [${Thread.currentThread().name}]: $cleanMsg$stack\n"
                if (file.exists() && file.length() + entry.length > MAX_FILE_BYTES) {
                    val prev = File(dir, PREV_LOG_FILE_NAME)
                    if (prev.exists()) prev.delete()
                    file.renameTo(prev)
                }
                file.appendText(entry, Charsets.UTF_8)
            }
        }
    }
}
