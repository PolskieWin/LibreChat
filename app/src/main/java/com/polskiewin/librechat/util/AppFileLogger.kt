package com.polskiewin.librechat.util

import android.content.Context
import android.os.Build
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Writes privacy-safe diagnostic and crash logs strictly inside app-private data storage
 * (`filesDir/logs/app.log` and `filesDir/logs/crash_last.txt`) without UI exposure.
 */
object AppFileLogger {
    private const val MAX_LOG_BYTES = 2L * 1024L * 1024L
    private const val LOG_FILE_NAME = "app.log"
    private const val BACKUP_LOG_NAME = "app.log.1"
    private const val CRASH_FILE_NAME = "crash_last.txt"

    private val lock = Any()
    private val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "LibreChatFileLogger").apply { isDaemon = true }
    }
    private val timestampFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat =
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    }

    @Volatile
    private var logsDir: File? = null

    fun init(context: Context) {
        val dir = File(context.filesDir, "logs")
        initWithDir(dir)
        val pkgInfo = runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0)
        }.getOrNull()
        val versionName = pkgInfo?.versionName ?: "unknown"
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkgInfo?.longVersionCode ?: 0L
        } else {
            @Suppress("DEPRECATION")
            (pkgInfo?.versionCode ?: 0).toLong()
        }
        i(
            "App",
            "Process start: LibreChat v$versionName ($versionCode) SDK=${Build.VERSION.SDK_INT} ABI=${Build.SUPPORTED_ABIS.firstOrNull().orEmpty()}"
        )
    }

    internal fun initWithDir(dir: File) {
        runCatching {
            if (!dir.exists()) dir.mkdirs()
            restrictToOwner(dir, executable = true)
            logsDir = dir
        }
    }

    fun i(tag: String, message: String) = enqueue("INFO", tag, message, null)
    fun w(tag: String, message: String, error: Throwable? = null) = enqueue("WARN", tag, message, error)
    fun e(tag: String, message: String, error: Throwable? = null) = enqueue("ERROR", tag, message, error)

    /**
     * Synchronously writes an uncaught exception + stacktrace before process termination.
     */
    fun logCrashSync(threadName: String, throwable: Throwable) {
        val dir = logsDir ?: return
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val stack = redactSensitive(sw.toString())
        val stamp = timestampFormat.get()?.format(Date()).orEmpty()
        val entry = "$stamp ERROR/Crash [$threadName] Uncaught ${throwable.javaClass.name}: ${redactSensitive(throwable.message.orEmpty())}\n$stack\n"

        synchronized(lock) {
            runCatching {
                if (!dir.exists()) dir.mkdirs()
                val crashFile = File(dir, CRASH_FILE_NAME)
                crashFile.writeText(entry, Charsets.UTF_8)
                restrictToOwner(crashFile, executable = false)
                appendLineLocked(dir, entry)
            }
        }
    }

    internal fun flushForTest(timeoutMs: Long = 2000L) {
        val latch = java.util.concurrent.CountDownLatch(1)
        ioExecutor.execute { latch.countDown() }
        runCatching { latch.await(timeoutMs, TimeUnit.MILLISECONDS) }
    }

    internal fun formatEntry(level: String, tag: String, message: String, error: Throwable? = null): String {
        val stamp = timestampFormat.get()?.format(Date()).orEmpty()
        val cleanTag = tag.replace(Regex("[^A-Za-z0-9_.-]"), "_").take(32)
        val cleanMsg = redactSensitive(message).replace('\r', ' ').take(4096)
        val sb = StringBuilder()
            .append(stamp)
            .append(' ')
            .append(level)
            .append('/')
            .append(cleanTag)
            .append(' ')
            .append(cleanMsg)
        if (error != null) {
            val sw = StringWriter()
            error.printStackTrace(PrintWriter(sw))
            sb.append('\n').append(redactSensitive(sw.toString()).take(8192))
        }
        sb.append('\n')
        return sb.toString()
    }

    internal fun redactSensitive(input: String): String {
        if (input.isEmpty()) return input
        var out = input
        out = out.replace(Regex("LCKEY1:[A-Za-z0-9+/=_-]+"), "LCKEY1:[REDACTED]")
        out = out.replace(Regex("LC1:[A-Za-z0-9+/=_-]{16,}"), "LC1:[REDACTED_TICKET]")
        out = out.replace(
            Regex("""(?i)(passphrase|recovery_phrase|seed|secret_blob|mnemonic)\s*[:=]\s*([^\s,;]+)"""),
            "$1=[REDACTED]"
        )
        return out
    }

    private fun enqueue(level: String, tag: String, message: String, error: Throwable?) {
        val dir = logsDir ?: return
        val formatted = formatEntry(level, tag, message, error)
        ioExecutor.execute {
            synchronized(lock) {
                runCatching {
                    if (!dir.exists()) dir.mkdirs()
                    appendLineLocked(dir, formatted)
                }
            }
        }
    }

    private fun appendLineLocked(dir: File, entry: String) {
        val logFile = File(dir, LOG_FILE_NAME)
        if (logFile.exists() && logFile.length() >= MAX_LOG_BYTES) {
            val backup = File(dir, BACKUP_LOG_NAME)
            if (backup.exists()) backup.delete()
            logFile.renameTo(backup)
        }
        FileOutputStream(logFile, true).use { fos ->
            fos.write(entry.toByteArray(Charsets.UTF_8))
        }
        restrictToOwner(logFile, executable = false)
    }

    private fun restrictToOwner(file: File, executable: Boolean) {
        file.setReadable(false, false)
        file.setReadable(true, true)
        file.setWritable(false, false)
        file.setWritable(true, true)
        if (executable) {
            file.setExecutable(false, false)
            file.setExecutable(true, true)
        }
    }
}
