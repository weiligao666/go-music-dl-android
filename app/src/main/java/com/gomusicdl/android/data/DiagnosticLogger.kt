package com.gomusicdl.android.data

import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import com.gomusicdl.android.BuildConfig
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

data class DiagnosticSummary(
    val entryCount: Int = 0,
    val totalBytes: Long = 0L,
    val hasCrashLog: Boolean = false,
    val lastCrashTimeText: String = "",
)

/**
 * Bounded, privacy-redacting ring-buffer & rolling-file diagnostic blackbox logger.
 *
 * - Non-blocking O(1) memory ring buffer + single-thread background rolling disk persistence
 *   (`diagnostic_current.log` + `diagnostic_prev.log`, max ~384 KB total).
 * - Global `Thread.UncaughtExceptionHandler` capturing device/ROM context, stack trace, and
 *   trailing breadcrumbs synchronously into `last_crash.log`.
 * - Automatic redaction of Cookie, Authorization, passwords, tokens, vkey, and URL credentials.
 */
object DiagnosticLogger {

    internal const val MAX_MEMORY_ENTRIES = 250
    internal const val MAX_LOG_FILE_BYTES = 192 * 1024L
    private const val MAX_CRASH_FILE_BYTES = 64 * 1024
    private const val MAX_SINGLE_MESSAGE_CHARS = 1200

    private const val DIAG_DIR_NAME = "diagnostics"
    private const val EXPORT_DIR_NAME = "diagnostic_exports"
    private const val CURRENT_LOG_NAME = "diagnostic_current.log"
    private const val PREV_LOG_NAME = "diagnostic_prev.log"
    private const val CRASH_LOG_NAME = "last_crash.log"

    private val HEADER_REDACT_REGEX = Regex(
        pattern = """(?i)\b(Cookie|Set-Cookie|Authorization|Proxy-Authorization)\s*:\s*([^\r\n]+)""",
    )
    private val URL_BASIC_AUTH_REGEX = Regex(
        pattern = """(https?://)([^/\s:@]+):([^/\s@]+)@""",
    )
    private val KEY_VALUE_REDACT_REGEX = Regex(
        pattern = """(?i)(["']?)\b(MUSIC_U|__csrf|SESSDATA|bili_jct|DedeUserID__ckMd5|qm_keyst|qqmusic_key|p_skey|skey|pt4_token|musickey|kw_token|session_key|access_token|refresh_token|token|password|passwd|pwd|secret|storePassword|keyPassword|decryptKey|vkey|sign|signature)\b(["']?\s*[=:]\s*["']?)([^"'\s;&,}\]]+)(["']?)""",
    )

    private val lock = Any()
    private val memoryRing = ArrayDeque<String>(MAX_MEMORY_ENTRIES + 4)

    @Volatile
    private var diagDir: File? = null

    @Volatile
    private var initialized = false

    private var previousExceptionHandler: Thread.UncaughtExceptionHandler? = null

    private val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "GoMusicDiagWriter").apply { isDaemon = true }
    }

    fun init(context: Context) {
        val appCtx = context.applicationContext ?: context
        synchronized(lock) {
            if (initialized) return
            initialized = true
            val dir = File(appCtx.filesDir, DIAG_DIR_NAME).apply { mkdirs() }
            diagDir = dir
            hydrateMemoryFromDiskLocked(dir)
            installUncaughtExceptionHandlerLocked()
        }
        val hasCrash = getCrashFile()?.exists() == true
        info(
            tag = "App",
            message = "Startup v${BuildConfig.VERSION_NAME}(${BuildConfig.VERSION_CODE}) " +
                "device=${Build.MANUFACTURER} ${Build.MODEL} " +
                "Android=${Build.VERSION.RELEASE}(SDK ${Build.VERSION.SDK_INT}) prevCrash=$hasCrash",
        )
    }

    internal fun initForTestDirectory(
        dir: File,
        installCrashHandler: Boolean = false,
    ) {
        synchronized(lock) {
            memoryRing.clear()
            dir.mkdirs()
            diagDir = dir
            initialized = true
            hydrateMemoryFromDiskLocked(dir)
            if (installCrashHandler) {
                installUncaughtExceptionHandlerLocked()
            }
        }
    }

    internal fun resetForTest() {
        synchronized(lock) {
            memoryRing.clear()
            diagDir = null
            initialized = false
        }
    }

    fun sanitize(raw: String): String {
        if (raw.isEmpty()) return ""
        var cleaned = raw
        cleaned = URL_BASIC_AUTH_REGEX.replace(cleaned, "$1***:***@")
        cleaned = HEADER_REDACT_REGEX.replace(cleaned, "$1: [REDACTED]")
        cleaned = KEY_VALUE_REDACT_REGEX.replace(cleaned, "$1$2$3***$5")
        if (cleaned.length > MAX_SINGLE_MESSAGE_CHARS) {
            cleaned = cleaned.take(MAX_SINGLE_MESSAGE_CHARS) + "...(truncated)"
        }
        return cleaned
    }

    fun info(tag: String, message: String) {
        record("I", tag, message, null)
    }

    fun warn(tag: String, message: String, throwable: Throwable? = null) {
        record("W", tag, message, throwable)
    }

    fun error(tag: String, message: String, throwable: Throwable? = null) {
        record("E", tag, message, throwable)
    }

    private fun record(level: String, tag: String, message: String, throwable: Throwable?) {
        val cleanTag = tag.trim().ifBlank { "App" }.take(28)
        val suffix = if (throwable != null) {
            " | ${throwable.javaClass.simpleName}: ${throwable.message.orEmpty()}"
        } else {
            ""
        }
        val cleanMsg = sanitize((message + suffix).replace('\r', ' ').replace('\n', ' ').trim())
        val line = "${formatTimestamp(System.currentTimeMillis())} [$level/$cleanTag] $cleanMsg"

        when (level) {
            "E" -> runCatching { Log.e("GoMusicDiag", "[$cleanTag] $cleanMsg") }
            "W" -> runCatching { Log.w("GoMusicDiag", "[$cleanTag] $cleanMsg") }
            else -> runCatching { Log.i("GoMusicDiag", "[$cleanTag] $cleanMsg") }
        }

        val targetDir: File?
        synchronized(lock) {
            while (memoryRing.size >= MAX_MEMORY_ENTRIES) {
                memoryRing.pollFirst()
            }
            memoryRing.addLast(line)
            targetDir = diagDir
        }

        if (targetDir != null) {
            runCatching {
                ioExecutor.execute {
                    appendLineToDisk(targetDir, line)
                }
            }
        }
    }

    private fun installUncaughtExceptionHandlerLocked() {
        val current = Thread.getDefaultUncaughtExceptionHandler()
        if (current === crashHandler) return
        previousExceptionHandler = current
        Thread.setDefaultUncaughtExceptionHandler(crashHandler)
    }

    private val crashHandler = Thread.UncaughtExceptionHandler { thread, throwable ->
        runCatching {
            recordUnhandledCrashSync(thread, throwable)
        }
        previousExceptionHandler?.uncaughtException(thread, throwable)
    }

    internal fun recordUnhandledCrashSync(
        thread: Thread,
        throwable: Throwable,
        maxLogFileBytes: Long = MAX_LOG_FILE_BYTES,
    ) {
        val now = System.currentTimeMillis()
        val timeText = formatTimestamp(now)
        val stack = sanitizeStackTrace(throwable)
        val recentTrail: List<String>
        val dir: File?
        synchronized(lock) {
            val crashLine = "$timeText [CRASH/${thread.name}] ${
                sanitize("${throwable.javaClass.name}: ${throwable.message.orEmpty()}")
            }"
            while (memoryRing.size >= MAX_MEMORY_ENTRIES) {
                memoryRing.pollFirst()
            }
            memoryRing.addLast(crashLine)
            recentTrail = memoryRing.toList().takeLast(60)
            dir = diagDir
            if (dir != null) {
                appendLineToDiskLocked(dir, crashLine, maxLogFileBytes)
            }
        }

        if (dir != null) {
            val report = buildString {
                appendLine("=== Go Music Unhandled Crash Report ===")
                appendLine("Time: $timeText")
                appendLine("Version: v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.BRAND})")
                appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
                appendLine("Thread: ${thread.name}")
                appendLine()
                appendLine("--- Stack Trace ---")
                appendLine(stack)
                appendLine()
                appendLine("--- Trailing Breadcrumbs (${recentTrail.size}) ---")
                recentTrail.forEach { appendLine(it) }
            }.take(MAX_CRASH_FILE_BYTES)

            runCatching {
                dir.mkdirs()
                File(dir, CRASH_LOG_NAME).writeText(report, Charsets.UTF_8)
            }
        }
    }

    private fun sanitizeStackTrace(throwable: Throwable): String {
        val sw = StringWriter()
        PrintWriter(sw).use { pw -> throwable.printStackTrace(pw) }
        val raw = sw.toString()
        return raw.lineSequence()
            .take(80)
            .joinToString("\n") { line -> sanitize(line) }
    }

    internal fun appendLineToDisk(
        dir: File,
        line: String,
        maxBytes: Long = MAX_LOG_FILE_BYTES,
    ) {
        synchronized(lock) {
            appendLineToDiskLocked(dir, line, maxBytes)
        }
    }

    private fun appendLineToDiskLocked(dir: File, line: String, maxBytes: Long) {
        runCatching {
            dir.mkdirs()
            val currentFile = File(dir, CURRENT_LOG_NAME)
            val payload = (line + "\n").toByteArray(Charsets.UTF_8)
            if (currentFile.exists() && currentFile.length() + payload.size > maxBytes) {
                val prevFile = File(dir, PREV_LOG_NAME)
                if (prevFile.exists()) prevFile.delete()
                if (!currentFile.renameTo(prevFile)) {
                    currentFile.copyTo(prevFile, overwrite = true)
                    currentFile.delete()
                }
            }
            FileOutputStream(currentFile, true).use { out ->
                out.write(payload)
                out.flush()
            }
        }
    }

    private fun hydrateMemoryFromDiskLocked(dir: File) {
        runCatching {
            val combined = mutableListOf<String>()
            val prevFile = File(dir, PREV_LOG_NAME)
            val curFile = File(dir, CURRENT_LOG_NAME)
            if (prevFile.exists() && prevFile.isFile) {
                combined.addAll(prevFile.readLines(Charsets.UTF_8).takeLast(MAX_MEMORY_ENTRIES))
            }
            if (curFile.exists() && curFile.isFile) {
                combined.addAll(curFile.readLines(Charsets.UTF_8).takeLast(MAX_MEMORY_ENTRIES))
            }
            memoryRing.clear()
            combined.filter { it.isNotBlank() }
                .takeLast(MAX_MEMORY_ENTRIES)
                .forEach { memoryRing.addLast(it) }
        }
    }

    private fun resolveDiagDir(context: Context?): File? {
        diagDir?.let { return it }
        if (context != null) {
            val dir = File(context.applicationContext.filesDir, DIAG_DIR_NAME).apply { mkdirs() }
            diagDir = dir
            return dir
        }
        return null
    }

    private fun getCrashFile(context: Context? = null): File? {
        val dir = resolveDiagDir(context) ?: return null
        return File(dir, CRASH_LOG_NAME)
    }

    fun getSummary(context: Context? = null): DiagnosticSummary {
        val dir = resolveDiagDir(context)
        val memCount = synchronized(lock) { memoryRing.size }
        if (dir == null) {
            return DiagnosticSummary(entryCount = memCount)
        }
        val curLen = File(dir, CURRENT_LOG_NAME).takeIf { it.exists() }?.length() ?: 0L
        val prevLen = File(dir, PREV_LOG_NAME).takeIf { it.exists() }?.length() ?: 0L
        val crashFile = File(dir, CRASH_LOG_NAME)
        val hasCrash = crashFile.exists() && crashFile.length() > 0L
        val crashLen = if (hasCrash) crashFile.length() else 0L
        val crashTime = if (hasCrash && crashFile.lastModified() > 0L) {
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date(crashFile.lastModified()))
        } else {
            ""
        }
        return DiagnosticSummary(
            entryCount = memCount,
            totalBytes = curLen + prevLen + crashLen,
            hasCrashLog = hasCrash,
            lastCrashTimeText = crashTime,
        )
    }

    internal fun recentEntriesSnapshot(): List<String> {
        return synchronized(lock) { memoryRing.toList() }
    }

    fun buildReportText(context: Context? = null, maxLines: Int = 400): String {
        val dir = resolveDiagDir(context)
        val crashText = dir?.let { File(it, CRASH_LOG_NAME) }
            ?.takeIf { it.exists() && it.isFile }
            ?.let { runCatching { it.readText(Charsets.UTF_8).trim() }.getOrDefault("") }
            .orEmpty()

        val diskLines = mutableListOf<String>()
        if (dir != null) {
            runCatching {
                val prev = File(dir, PREV_LOG_NAME)
                val cur = File(dir, CURRENT_LOG_NAME)
                if (prev.exists()) diskLines.addAll(prev.readLines(Charsets.UTF_8))
                if (cur.exists()) diskLines.addAll(cur.readLines(Charsets.UTF_8))
            }
        }
        val memLines = recentEntriesSnapshot()
        val effectiveLines = (if (diskLines.size >= memLines.size) diskLines else memLines)
            .filter { it.isNotBlank() }
            .takeLast(maxLines.coerceAtLeast(20))

        return buildString {
            appendLine("=== Go Music Android 诊断报告 ===")
            appendLine("导出时间: ${formatTimestamp(System.currentTimeMillis())}")
            appendLine("应用版本: v${BuildConfig.VERSION_NAME} (versionCode=${BuildConfig.VERSION_CODE}, build=${BuildConfig.BUILD_TYPE})")
            appendLine("包名: ${BuildConfig.APPLICATION_ID}")
            appendLine("设备型号: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.BRAND})")
            appendLine("系统版本: Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("脱敏策略: 已自动屏蔽 Cookie / Authorization / 密码 / Token / 签名参数")
            appendLine()

            if (crashText.isNotBlank()) {
                appendLine("================ 最近一次未捕获崩溃 ================")
                appendLine(crashText)
                appendLine()
            } else {
                appendLine("[崩溃记录] 未检测到未捕获崩溃")
                appendLine()
            }

            appendLine("================ 运行诊断日志（最近 ${effectiveLines.size} 条） ================")
            if (effectiveLines.isEmpty()) {
                appendLine("(暂无日志记录)")
            } else {
                effectiveLines.forEach { appendLine(it) }
            }
        }
    }

    fun exportReportFile(context: Context): Result<File> = runCatching {
        val exportDir = File(context.cacheDir, EXPORT_DIR_NAME).apply { mkdirs() }
        // Clean up older exported report files
        exportDir.listFiles()?.forEach { f ->
            if (f.isFile) runCatching { f.delete() }
        }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())
        val outFile = File(exportDir, "go-music-diagnostic-$stamp.txt")
        outFile.writeText(buildReportText(context, maxLines = 1200), Charsets.UTF_8)
        outFile
    }

    fun createShareReportIntent(context: Context, reportFile: File): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            reportFile,
        )
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Go Music Android v${BuildConfig.VERSION_NAME} 诊断日志")
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(sendIntent, "导出 / 分享诊断日志").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun clearAll(context: Context? = null) {
        val dir: File?
        synchronized(lock) {
            memoryRing.clear()
            dir = resolveDiagDir(context)
            if (dir != null) {
                runCatching { File(dir, CURRENT_LOG_NAME).delete() }
                runCatching { File(dir, PREV_LOG_NAME).delete() }
                runCatching { File(dir, CRASH_LOG_NAME).delete() }
            }
        }
        if (context != null) {
            runCatching {
                File(context.cacheDir, EXPORT_DIR_NAME).listFiles()?.forEach { it.delete() }
            }
        }
        info("Diag", "Diagnostic and crash logs cleared by user")
    }

    private fun formatTimestamp(epochMs: Long): String {
        return SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT).format(Date(epochMs))
    }
}
