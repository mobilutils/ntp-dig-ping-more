package io.github.mobilutils.ntp_dig_ping_more.logging

import android.util.Log
import io.github.mobilutils.ntp_dig_ping_more.SensitiveHeaderHelper
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * Application-wide, thread-safe diagnostic logger backed by an in-memory rolling
 * buffer and a persistent rolling file (`filesDir/app-logs.log`).
 *
 * Design guarantees:
 *  - Never blocks callers (all disk writes run asynchronously on [Dispatchers.IO]).
 *  - Never throws into application/network logic.
 *  - Automatically redacts sensitive HTTP credentials (`Authorization`, `Proxy-Authorization`, `Cookie`, `Set-Cookie`).
 *  - Mirrors entries to Android `Log` under tag `ntp_dig/<CATEGORY>` so `adb logcat | grep ntp_dig` works.
 *  - Exposes reactive [StateFlow]s for the full `AppLogsScreen`, `MoreToolsScreen`, and `TopAppBar` Quick-Peek sheet.
 */
class AppLogger internal constructor(
    internal val logFile: File,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    loadExistingOnInit: Boolean = true,
) {

    companion object {
        /** Maximum number of entries kept in memory and persisted on disk. */
        const val MAX_ENTRIES = 2000

        /** Cap per-entry detail payloads (e.g. stacktraces, verbose dumps). */
        internal const val MAX_DETAILS_CHARS = 8192

        /** Tag prefix mirrored to Android system logcat. */
        const val LOGCAT_TAG_PREFIX = "ntp_dig/"

        private const val TIMESTAMP_FMT = "yyyy-MM-dd HH:mm:ss.SSS"

        private val HEADER_REGEX = Regex(
            """^\[(\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3})\] \[([A-Z]+)\] \[([A-Z0-9_]+)\] (.*)$"""
        )

        private val LINE_HEADER_REGEX = Regex(
            pattern = """^(\s*([A-Za-z0-9-]+)\s*:\s*)(.+)$"""
        )

        private val INLINE_BEARER_REGEX = Regex(
            pattern = """(?i)\b(Bearer|Basic|Digest)\s+[A-Za-z0-9._~+/=-]{6,}"""
        )

        @Volatile
        private var instance: AppLogger? = null

        @Volatile
        private var crashHandlerInstalled = false

        /**
         * Returns the process-wide [AppLogger] singleton.
         */
        fun getInstance(logFile: File): AppLogger {
            return instance ?: synchronized(this) {
                instance ?: AppLogger(logFile).also { instance = it }
            }
        }

        /** Returns the singleton if already initialized, or `null` otherwise. */
        fun getInstanceOrNull(): AppLogger? = instance

        /** Test-only reset of the singleton reference. */
        internal fun resetInstance() {
            synchronized(this) {
                instance = null
                crashHandlerInstalled = false
            }
        }

        // ── Static convenience helpers (safe no-ops when uninitialized) ──────

        fun d(category: LogCategory, message: String, details: String? = null) {
            instance?.d(category, message, details)
        }

        fun i(category: LogCategory, message: String, details: String? = null) {
            instance?.i(category, message, details)
        }

        fun w(category: LogCategory, message: String, details: String? = null, throwable: Throwable? = null) {
            instance?.w(category, message, details, throwable)
        }

        fun e(category: LogCategory, message: String, details: String? = null, throwable: Throwable? = null) {
            instance?.e(category, message, details, throwable)
        }

        /**
         * Redacts sensitive header values, `curl -H` secrets, and inline auth tokens before storing or exporting.
         */
        fun sanitizeSensitiveText(raw: String): String {
            val redactedLines = raw.lines().joinToString("\n") { line ->
                val curlMasked = SensitiveHeaderHelper.maskCurlCommandInText(line, mask = SensitiveHeaderHelper.JSON_MASK)
                val match = LINE_HEADER_REGEX.matchEntire(curlMasked)
                if (match != null && SensitiveHeaderHelper.isSensitiveHeaderName(match.groupValues[2])) {
                    val prefix = match.groupValues[1]
                    val value = match.groupValues[3].trim()
                    val schemeMatch = Regex("""^(Bearer|Basic|Digest)\s+.+$""", RegexOption.IGNORE_CASE).matchEntire(value)
                    if (schemeMatch != null) {
                        "$prefix${schemeMatch.groupValues[1]} [REDACTED]"
                    } else {
                        "$prefix[REDACTED]"
                    }
                } else {
                    curlMasked
                }
            }
            return INLINE_BEARER_REGEX.replace(redactedLines) { match ->
                "${match.groupValues[1]} [REDACTED]"
            }
        }

        internal fun parseDiskEntries(
            lines: List<String>,
            idGenerator: AtomicLong,
        ): List<LogEntry> {
            if (lines.isEmpty()) return emptyList()
            val parsed = ArrayList<LogEntry>(minOf(lines.size, MAX_ENTRIES))
            val formatter = SimpleDateFormat(TIMESTAMP_FMT, Locale.US)

            var currentHeader: MatchResult? = null
            val currentDetails = StringBuilder()

            fun flushCurrent() {
                val match = currentHeader ?: return
                val timeStr = match.groupValues[1]
                val level = LogLevel.fromLabel(match.groupValues[2]) ?: LogLevel.INFO
                val category = LogCategory.fromTag(match.groupValues[3]) ?: LogCategory.APP
                val message = match.groupValues[4]
                val ts = runCatching { formatter.parse(timeStr)?.time }.getOrNull() ?: 0L
                val details = currentDetails.toString().takeIf { it.isNotBlank() }
                parsed.add(
                    LogEntry(
                        id = idGenerator.incrementAndGet(),
                        timestampMs = ts,
                        formattedTime = timeStr,
                        level = level,
                        category = category,
                        message = message,
                        details = details,
                    )
                )
                currentHeader = null
                currentDetails.clear()
            }

            for (line in lines) {
                val headerMatch = HEADER_REGEX.matchEntire(line)
                if (headerMatch != null) {
                    flushCurrent()
                    currentHeader = headerMatch
                } else if (currentHeader != null && line.startsWith("    ")) {
                    if (currentDetails.isNotEmpty()) currentDetails.append('\n')
                    currentDetails.append(line.removePrefix("    "))
                } else if (currentHeader != null && line.isNotBlank()) {
                    if (currentDetails.isNotEmpty()) currentDetails.append('\n')
                    currentDetails.append(line)
                }
            }
            flushCurrent()

            return if (parsed.size > MAX_ENTRIES) {
                parsed.takeLast(MAX_ENTRIES)
            } else {
                parsed
            }
        }
    }

    // ── State ────────────────────────────────────────────────────────────────

    /** Master logging switch (`INFO`/`WARN`/`ERROR`). Defaults to `true`. */
    @Volatile
    var enabled: Boolean = true

    /** Verbose `DEBUG` trace switch. Defaults to `false`. */
    @Volatile
    var verboseEnabled: Boolean = false

    private val idCounter = AtomicLong(0L)
    private val buffer = ArrayDeque<LogEntry>(MAX_ENTRIES)
    private val writeScope = CoroutineScope(ioDispatcher + SupervisorJob())
    private val mutex = Mutex()
    private val pendingJobs = mutableSetOf<Job>()
    private var diskEntryCount = 0

    private val _entriesFlow = MutableStateFlow<List<LogEntry>>(emptyList())
    val entriesFlow: StateFlow<List<LogEntry>> = _entriesFlow.asStateFlow()

    private val _hasUnreadErrorFlow = MutableStateFlow(false)
    val hasUnreadErrorFlow: StateFlow<Boolean> = _hasUnreadErrorFlow.asStateFlow()

    private val _logFileSizeBytesFlow = MutableStateFlow(0L)
    val logFileSizeBytesFlow: StateFlow<Long> = _logFileSizeBytesFlow.asStateFlow()

    init {
        if (loadExistingOnInit) {
            trackJob(
                writeScope.launch {
                    loadFromDisk()
                }
            )
        }
    }

    // ── Public Logging API ───────────────────────────────────────────────────

    fun d(category: LogCategory, message: String, details: String? = null, force: Boolean = false) {
        log(LogLevel.DEBUG, category, message, details, force)
    }

    fun i(category: LogCategory, message: String, details: String? = null, force: Boolean = false) {
        log(LogLevel.INFO, category, message, details, force)
    }

    fun w(
        category: LogCategory,
        message: String,
        details: String? = null,
        throwable: Throwable? = null,
        force: Boolean = false,
    ) {
        log(LogLevel.WARN, category, message, combineDetails(details, throwable), force)
    }

    fun e(
        category: LogCategory,
        message: String,
        details: String? = null,
        throwable: Throwable? = null,
        force: Boolean = false,
    ) {
        log(LogLevel.ERROR, category, message, combineDetails(details, throwable), force)
    }

    /**
     * Records a log entry if logging is active for [level] (or when [force] is true).
     * Never blocks or throws.
     */
    fun log(
        level: LogLevel,
        category: LogCategory,
        message: String,
        details: String? = null,
        force: Boolean = false,
    ) {
        if (!force) {
            if (!enabled) return
            if (level == LogLevel.DEBUG && !verboseEnabled) return
        }

        val entry = createEntry(level, category, message, details)

        synchronized(buffer) {
            if (buffer.size >= MAX_ENTRIES) {
                buffer.removeFirst()
            }
            buffer.addLast(entry)
            _entriesFlow.value = buffer.toList()
        }

        if (level == LogLevel.ERROR) {
            _hasUnreadErrorFlow.value = true
        }

        mirrorToLogcat(entry)

        trackJob(
            writeScope.launch {
                runCatching {
                    mutex.withLock {
                        appendAndRollLocked(entry)
                    }
                }
            }
        )
    }

    /**
     * Updates logging switches from persisted/MDM [LoggingConfig].
     */
    fun applyConfig(config: LoggingConfig) {
        enabled = config.enabled
        verboseEnabled = config.verboseEnabled
    }

    /**
     * Returns an immutable snapshot of current in-memory log entries (oldest -> newest).
     */
    fun getEntries(): List<LogEntry> {
        synchronized(buffer) {
            return buffer.toList()
        }
    }

    /**
     * Clears the unread ERROR badge (called when the user opens the Quick-Peek sheet or App Logs screen).
     */
    fun markErrorsRead() {
        _hasUnreadErrorFlow.value = false
    }

    /**
     * Clears all in-memory and on-disk log entries and returns the previous snapshot for Undo.
     */
    fun clear(): List<LogEntry> {
        val previous = synchronized(buffer) {
            val copy = buffer.toList()
            buffer.clear()
            _entriesFlow.value = emptyList()
            copy
        }
        _hasUnreadErrorFlow.value = false
        _logFileSizeBytesFlow.value = 0L

        trackJob(
            writeScope.launch {
                runCatching {
                    mutex.withLock {
                        if (logFile.exists()) {
                            logFile.writeText("", Charsets.UTF_8)
                        }
                        diskEntryCount = 0
                        _logFileSizeBytesFlow.value = if (logFile.exists()) logFile.length() else 0L
                    }
                }
            }
        )
        return previous
    }

    /**
     * Restores a previously cleared snapshot (e.g. Snackbar Undo action).
     */
    fun restoreSnapshot(snapshot: List<LogEntry>) {
        if (snapshot.isEmpty()) return
        val restored: List<LogEntry>
        synchronized(buffer) {
            val combined = (snapshot + buffer.toList())
                .distinctBy { it.id }
                .sortedBy { it.id }
                .takeLast(MAX_ENTRIES)
            buffer.clear()
            combined.forEach { buffer.addLast(it) }
            restored = buffer.toList()
            _entriesFlow.value = restored
        }

        trackJob(
            writeScope.launch {
                runCatching {
                    mutex.withLock {
                        rewriteFileLocked(restored)
                    }
                }
            }
        )
    }

    /**
     * Installs a chained [Thread.UncaughtExceptionHandler] that synchronously persists
     * fatal exceptions before delegating to the previous handler.
     */
    fun installCrashHandler() {
        synchronized(AppLogger::class.java) {
            if (crashHandlerInstalled) return
            val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                runCatching {
                    logFatalCrashSync(thread.name, throwable)
                }
                previousHandler?.uncaughtException(thread, throwable)
            }
            crashHandlerInstalled = true
        }
    }

    /**
     * Synchronously records and flushes a fatal crash entry to disk.
     */
    internal fun logFatalCrashSync(threadName: String, throwable: Throwable) {
        val details = throwable.stackTraceToString()
        val entry = createEntry(
            level = LogLevel.ERROR,
            category = LogCategory.APP,
            message = "Uncaught exception on thread '$threadName': ${throwable::class.java.simpleName}: ${throwable.message ?: "(no message)"}",
            details = details,
        )

        synchronized(buffer) {
            if (buffer.size >= MAX_ENTRIES) {
                buffer.removeFirst()
            }
            buffer.addLast(entry)
            _entriesFlow.value = buffer.toList()
        }
        _hasUnreadErrorFlow.value = true
        mirrorToLogcat(entry)

        runBlocking {
            val locked = withTimeoutOrNull(500L) {
                mutex.withLock {
                    appendAndRollLocked(entry)
                    true
                }
            }
            if (locked != true) {
                runCatching { appendAndRollLocked(entry) }
            }
        }
    }

    /**
     * Test-only helper that awaits all currently queued async file I/O jobs.
     */
    internal suspend fun awaitIdle() {
        while (true) {
            val snapshot = synchronized(pendingJobs) { pendingJobs.toList() }
            if (snapshot.isEmpty()) break
            snapshot.forEach { it.join() }
        }
    }

    // ── Private helpers ──────────────────────────────────────────────────────

    private fun trackJob(job: Job) {
        synchronized(pendingJobs) {
            pendingJobs.add(job)
        }
        job.invokeOnCompletion {
            synchronized(pendingJobs) {
                pendingJobs.remove(job)
            }
        }
    }

    private fun createEntry(
        level: LogLevel,
        category: LogCategory,
        message: String,
        details: String?,
    ): LogEntry {
        val now = System.currentTimeMillis()
        val formattedTime = SimpleDateFormat(TIMESTAMP_FMT, Locale.US).format(Date(now))
        val cleanMessage = sanitizeSensitiveText(message)
            .replace('\r', ' ')
            .replace('\n', ' ')
            .trim()
        val cleanDetails = details
            ?.takeIf { it.isNotBlank() }
            ?.let { sanitizeSensitiveText(it) }
            ?.let { sanitized ->
                if (sanitized.length > MAX_DETAILS_CHARS) {
                    sanitized.take(MAX_DETAILS_CHARS) + "\n… [truncated]"
                } else {
                    sanitized
                }
            }
        return LogEntry(
            id = idCounter.incrementAndGet(),
            timestampMs = now,
            formattedTime = formattedTime,
            level = level,
            category = category,
            message = cleanMessage,
            details = cleanDetails,
        )
    }

    private fun combineDetails(details: String?, throwable: Throwable?): String? {
        val stack = throwable?.stackTraceToString()?.trimEnd()
        return when {
            details.isNullOrBlank() && stack.isNullOrBlank() -> null
            !details.isNullOrBlank() && !stack.isNullOrBlank() -> "$details\n$stack"
            !details.isNullOrBlank() -> details
            else -> stack
        }
    }

    private fun mirrorToLogcat(entry: LogEntry) {
        runCatching {
            val tag = "$LOGCAT_TAG_PREFIX${entry.category.tag}"
            val text = if (entry.details.isNullOrBlank()) {
                entry.message
            } else {
                "${entry.message} | ${entry.details.lineSequence().firstOrNull().orEmpty()}"
            }
            when (entry.level) {
                LogLevel.DEBUG -> Log.d(tag, text)
                LogLevel.INFO -> Log.i(tag, text)
                LogLevel.WARN -> Log.w(tag, text)
                LogLevel.ERROR -> Log.e(tag, text)
            }
        }
    }

    private suspend fun loadFromDisk() {
        runCatching {
            mutex.withLock {
                if (!logFile.exists()) {
                    _logFileSizeBytesFlow.value = 0L
                    return@withLock
                }
                val lines = logFile.readLines(Charsets.UTF_8)
                val diskIdGen = AtomicLong(0L)
                val diskEntries = parseDiskEntries(lines, diskIdGen)
                diskEntryCount = diskEntries.size
                _logFileSizeBytesFlow.value = logFile.length()

                if (diskEntries.isEmpty()) return@withLock

                synchronized(buffer) {
                    val liveEntries = buffer.toList()
                    // Re-assign sequential IDs so persisted entries always sort before live startup entries
                    val mergedRaw = (diskEntries + liveEntries).takeLast(MAX_ENTRIES)
                    idCounter.set(0L)
                    buffer.clear()
                    mergedRaw.forEach { old ->
                        buffer.addLast(old.copy(id = idCounter.incrementAndGet()))
                    }
                    _entriesFlow.value = buffer.toList()
                }
            }
        }
    }

    private fun appendAndRollLocked(entry: LogEntry) {
        logFile.parentFile?.mkdirs()
        logFile.appendText(entry.toFormattedBlock() + "\n", Charsets.UTF_8)
        diskEntryCount++

        if (diskEntryCount > MAX_ENTRIES) {
            val lines = logFile.readLines(Charsets.UTF_8)
            val parsed = parseDiskEntries(lines, AtomicLong(0L))
            if (parsed.size > MAX_ENTRIES) {
                rewriteFileLocked(parsed.takeLast(MAX_ENTRIES))
                return
            }
            diskEntryCount = parsed.size
        }
        _logFileSizeBytesFlow.value = logFile.length()
    }

    private fun rewriteFileLocked(entries: List<LogEntry>) {
        logFile.parentFile?.mkdirs()
        if (entries.isEmpty()) {
            logFile.writeText("", Charsets.UTF_8)
            diskEntryCount = 0
        } else {
            val content = entries.joinToString("\n") { it.toFormattedBlock() } + "\n"
            logFile.writeText(content, Charsets.UTF_8)
            diskEntryCount = entries.size
        }
        _logFileSizeBytesFlow.value = if (logFile.exists()) logFile.length() else 0L
    }
}
