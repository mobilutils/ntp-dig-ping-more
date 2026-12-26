package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import android.os.Environment
import io.github.mobilutils.ntp_dig_ping_more.deviceinfo.SystemInfoRepository
import io.github.mobilutils.ntp_dig_ping_more.logging.LogExporter
import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet6Address
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

// ────────────────────────────────────────────────────────────────────
// Data models
// ────────────────────────────────────────────────────────────────────

/**
 * Parsed bulk configuration.
 *
 * @param outputFile  Optional expanded output file path (null = don't write to file).
 * @param commands    Ordered command map (key = command name, value = command string).
 * @param timeoutMs   Optional per-command timeout in milliseconds (null = use default 30s).
 * @param outputAsCsv Optional flag to output results as CSV (default false).
 * @param urlProxyPac Optional PAC script URL. When set, HTTP-based pseudo-commands
 *                    (checkcert, google-timesync) will route traffic through the
 *                    proxy resolved by this PAC script.
 * @param logProxy    Optional flag to enable proxy PAC logging for this batch.
 *                    When `true`, proxy events are logged regardless of the global
 *                    logging toggle. Batch-scoped — does not modify persisted settings.
 */
data class BulkConfig(
    val outputFile: String?,
    val commands: Map<String, String>,
    val timeoutMs: Long? = null,
    val outputAsCsv: Boolean = false,
    val urlProxyPac: String? = null,
    val fileProxyPac: String? = null,
    val logProxy: Boolean? = null,
    val dnsServer: String? = null,
)

/**
 * Canonical transport / application protocol for CSV telemetry.
 */
enum class BulkProtocol(val csvLabel: String) {
    UDP("UDP"),
    TCP("TCP"),
    ICMP("ICMP"),
    ICMPV6("ICMPv6"),
    DNS_UDP("DNS/UDP"),
    TLS("TLS"),
    HTTP("HTTP"),
    HTTPS("HTTPS"),
    ARP_ICMP("ARP/ICMP"),
    LOCAL("LOCAL"),
}

/**
 * Canonical `UPPER_SNAKE_CASE` condition codes emitted in the CSV `error_states` column.
 */
enum class BulkErrorState {
    // Warnings / non-fatal conditions
    CERT_EXPIRED,
    CERT_UNTRUSTED,
    CERT_EXPIRING_SOON,
    TLS_BYPASSED_INSECURE,
    SCHEME_CONFLICT_HTTP,
    NODATA,
    PACKET_LOSS_PARTIAL,
    MAX_HOPS_UNREACHED,
    ALL_PORTS_CLOSED,

    // DNS errors
    NO_AAAA,
    NO_A,
    NXDOMAIN,
    DNS_SERVER_ERROR,
    DNS_TIMEOUT,
    DNS_FAILURE,

    // Network / socket / timeout errors
    NO_NETWORK,
    NO_WIFI,
    NO_IPV6_NETWORK,
    NO_IPV4_NETWORK,
    NETWORK_UNREACHABLE,
    HOST_UNREACHABLE,
    CONNECT_REFUSED,
    CONNECT_RESET,
    CONNECT_TIMEOUT,
    READ_TIMEOUT,
    COMMAND_TIMEOUT,
    PACKET_LOSS_100,

    // Proxy / TLS / HTTP errors
    PROXY_PAC_ERROR,
    PROXY_CONNECT_FAILED,
    CERT_HOSTNAME_MISMATCH,
    TLS_HANDSHAKE_FAILED,
    TOO_MANY_REDIRECTS,

    // Input / execution / control errors
    PARSE_ERROR,
    UNKNOWN_COMMAND,
    INVALID_ARGS,
    PRESET_NOT_FOUND,
    EXECUTION_ERROR,
    CANCELLED;

    companion object {
        fun httpCode(code: Int): String = "HTTP_$code"
    }
}

/**
 * Structured per-command diagnostic telemetry consumed by [BulkCsvExporter].
 */
data class BulkCommandTelemetry(
    val tool: String,
    val hostname: String = "",
    val resolvedIp: String = "",
    val port: String = "",
    val protocol: BulkProtocol? = null,
    val networkType: String = "",
    val errorStates: List<String> = emptyList(),
    val returnedSummary: String = "",
    val toolParameters: String = "",
    val invokedCommand: String = "",
    val appliedGlobalParams: List<String> = emptyList(),
)

/**
 * Result of executing a single bulk command.
 */
sealed class BulkCommandResult {
    abstract val commandName: String
    abstract val command: String
    abstract val isProxyfied: Boolean
    abstract val isIpv6: Boolean
    abstract val originalCommand: String?
    open val isForcedIpv4: Boolean get() = false
    abstract val executedAtMs: Long
    abstract val durationMs: Long
    abstract val telemetry: BulkCommandTelemetry?

    fun withOriginalCommand(original: String?): BulkCommandResult =
        if (original == null) {
            this
        } else {
            when (this) {
                is BulkCommandSuccess -> copy(originalCommand = original)
                is BulkCommandError -> copy(originalCommand = original)
                is BulkCommandTimeout -> copy(originalCommand = original)
                is BulkCommandClosed -> copy(originalCommand = original)
                is BulkCommandWarning -> copy(originalCommand = original)
                is BulkCommandComment -> copy(originalCommand = original)
                is BulkCommandCancelled -> copy(originalCommand = original)
            }
        }

    fun withTelemetry(newTelemetry: BulkCommandTelemetry): BulkCommandResult = when (this) {
        is BulkCommandSuccess -> copy(telemetry = newTelemetry)
        is BulkCommandError -> copy(telemetry = newTelemetry)
        is BulkCommandTimeout -> copy(telemetry = newTelemetry)
        is BulkCommandClosed -> copy(telemetry = newTelemetry)
        is BulkCommandWarning -> copy(telemetry = newTelemetry)
        is BulkCommandComment -> copy(telemetry = newTelemetry)
        is BulkCommandCancelled -> copy(telemetry = newTelemetry)
    }

    fun withAppendedGlobalParams(extra: List<String>): BulkCommandResult {
        if (extra.isEmpty()) return this
        val current = telemetry ?: return this
        val merged = (current.appliedGlobalParams + extra).distinct()
        return withTelemetry(current.copy(appliedGlobalParams = merged))
    }
}

data class BulkCommandSuccess(
    override val commandName: String,
    override val command: String,
    val outputLines: List<String>,
    override val durationMs: Long,
    override val isProxyfied: Boolean = false,
    override val isIpv6: Boolean = false,
    override val originalCommand: String? = null,
    override val isForcedIpv4: Boolean = false,
    override val executedAtMs: Long = 0L,
    override val telemetry: BulkCommandTelemetry? = null,
) : BulkCommandResult()

data class BulkCommandError(
    override val commandName: String,
    override val command: String,
    val errorMessage: String,
    override val isProxyfied: Boolean = false,
    override val isIpv6: Boolean = false,
    override val originalCommand: String? = null,
    override val isForcedIpv4: Boolean = false,
    override val executedAtMs: Long = 0L,
    override val durationMs: Long = 0L,
    override val telemetry: BulkCommandTelemetry? = null,
) : BulkCommandResult()

data class BulkCommandTimeout(
    override val commandName: String,
    override val command: String,
    override val isProxyfied: Boolean = false,
    override val isIpv6: Boolean = false,
    override val originalCommand: String? = null,
    override val isForcedIpv4: Boolean = false,
    override val executedAtMs: Long = 0L,
    override val durationMs: Long = 0L,
    override val telemetry: BulkCommandTelemetry? = null,
) : BulkCommandResult()

data class BulkCommandClosed(
    override val commandName: String,
    override val command: String,
    val outputLines: List<String>,
    override val durationMs: Long,
    override val isProxyfied: Boolean = false,
    override val isIpv6: Boolean = false,
    override val originalCommand: String? = null,
    override val isForcedIpv4: Boolean = false,
    override val executedAtMs: Long = 0L,
    override val telemetry: BulkCommandTelemetry? = null,
) : BulkCommandResult()


/**
 * Result for commands that completed but surfaced a warning (e.g. expired/expiring/untrusted
 * certificate, partial ping packet loss, max hops unreached, HTTP >= 400, or DIG NODATA).
 */
data class BulkCommandWarning(
    override val commandName: String,
    override val command: String,
    val outputLines: List<String>,
    override val durationMs: Long,
    override val isProxyfied: Boolean = false,
    override val isIpv6: Boolean = false,
    override val originalCommand: String? = null,
    override val isForcedIpv4: Boolean = false,
    override val executedAtMs: Long = 0L,
    override val telemetry: BulkCommandTelemetry? = null,
) : BulkCommandResult()

/**
 * Result for comment pseudo-commands that display annotations in bulk action reports.
 * Comments are informational only and not accounted for as actions in report summaries.
 */
data class BulkCommandComment(
    override val commandName: String,
    override val command: String,
    val comment: String,
    override val isProxyfied: Boolean = false,
    override val isIpv6: Boolean = false,
    override val originalCommand: String? = null,
    override val isForcedIpv4: Boolean = false,
    override val executedAtMs: Long = 0L,
    override val durationMs: Long = 0L,
    override val telemetry: BulkCommandTelemetry? = null,
) : BulkCommandResult()

/**
 * Result for commands aborted when the user taps Stop.
 */
data class BulkCommandCancelled(
    override val commandName: String,
    override val command: String,
    override val isProxyfied: Boolean = false,
    override val isIpv6: Boolean = false,
    override val originalCommand: String? = null,
    override val isForcedIpv4: Boolean = false,
    override val executedAtMs: Long = 0L,
    override val durationMs: Long = 0L,
    override val telemetry: BulkCommandTelemetry? = null,
) : BulkCommandResult()

/** Progress callback emitted during bulk execution. */
data class BulkProgress(
    val currentIndex: Int,
    val totalCommands: Int,
    val currentCommandName: String,
    val currentCommand: String,
)

// ────────────────────────────────────────────────────────────────────
// JSON parser
// ────────────────────────────────────────────────────────────────────

object BulkConfigParser {

    /** Application context, set once by BulkActionsViewModel factory. Used for private-dir path expansion. */
    @Volatile
    internal var appContext: Context? = null

    /** When true, skip file existence checks during parse (for unit tests). Default: false. */
    @Volatile
    internal var skipFileValidation: Boolean = false

    /**
     * Parses a per-command timeout from the command string (`-m`/`--max-time` for `curl`,
     * `-t` for other commands). Returns the timeout in milliseconds, or null if not present.
     */
    fun extractCommandTimeout(cmd: String): Long? {
        val trimmed = cmd.trim()
        val firstWord = trimmed.split(Regex("\\s+")).firstOrNull()?.lowercase()
        if (firstWord == "curl") {
            return BulkCurlCommandParser.extractMaxTimeMs(trimmed)
        }
        val parts = trimmed.split(Regex("\\s+"))
        val tIdx = parts.lastIndexOf("-t")
        if (tIdx >= 0 && tIdx < parts.size - 1) {
            return parts[tIdx + 1].toLongOrNull()?.takeIf { it > 0 }?.let { it * 1000L }
        }
        return null
    }

    /**
     * Returns the outer coroutine `withTimeout` budget for [cmd].
     * For `curl`, adds a 1.5 s grace buffer so [CurlRepository] emits its own `curl: (28)`
     * timeout trace before the outer coroutine wrapper fires.
     */
    fun outerTimeoutWithGrace(cmd: String, commandTimeoutMs: Long): Long {
        val firstWord = cmd.trim().split(Regex("\\s+")).firstOrNull()?.lowercase()
        return if (firstWord == "curl") commandTimeoutMs + 1_500L else commandTimeoutMs
    }

    /**
     * Parses a JSON string into a [BulkConfig].
     *
     * Expected structure:
     * ```json
     * {
     *   "output-file": "~/Downloads/output.txt",
     *   "run": {
     *     "cmd1": "ping -c 4 google.com",
     *     "cmd2": "dig @1.1.1.1 example.com"
     *   }
     * }
     * ```
     */
    @Throws(IllegalArgumentException::class)
    fun parse(json: String): BulkConfig {
        val root = try {
            JSONObject(json)
        } catch (e: org.json.JSONException) {
            throw IllegalArgumentException("Malformed JSON: ${e.message}", e)
        }

        val outputFile = runCatching {
            val path = root.optString("output-file", "")
            if (path.isNullOrBlank()) null
            else expandTilde(path)
        }.getOrNull()

        val timeoutMs = runCatching {
            val seconds = root.optLong("timeout", 0L)
            if (seconds <= 0) null
            else seconds * 1000L
        }.getOrNull()

        val outputAsCsv = runCatching {
            resolveOutputAsCsv { key ->
                if (root.has(key)) root.optBoolean(key, false) else null
            }
        }.getOrDefault(false)

        val urlProxyPac = runCatching {
            val url = root.optString("url-proxypac", "")
            if (url.isNullOrBlank()) null else url.trim()
        }.getOrNull()

        val fileProxyPac = runCatching {
            val path = root.optString("file-proxypac", "")
            if (path.isNullOrBlank()) null else expandTilde(path.trim())
           }.getOrNull()

            // Mutual exclusion validation — throw if both are present
        if (!urlProxyPac.isNullOrBlank() && !fileProxyPac.isNullOrBlank()) {
            throw IllegalArgumentException(
                      "Cannot specify both 'url-proxypac' and 'file-proxypac'. They are mutually exclusive."
                    )
            }

             // Validate file-proxypac exists and is readable (parse-time validation, skippable in tests)
        if (!fileProxyPac.isNullOrBlank() && !skipFileValidation) {
            val file = java.io.File(fileProxyPac)
            if (!file.exists()) {
                throw IllegalArgumentException(
                              "file-proxypac file not found: $fileProxyPac. " +
                                  "Ensure the file exists and is readable by the app."
                         )
                     }
            if (!file.canRead()) {
                throw IllegalArgumentException(
                              "file-proxypac is not readable: $fileProxyPac. " +
                                  "The app cannot access /sdcard/Download/ directly. " +
                                  "Solutions:\n" +
                                  "   1. Move the .pac file to the app's private dir via ADB:\n" +
                                  "     adb shell run-as io.github.mobilutils.ntp_dig_ping_more cp /sdcard/Download/factorized_proxy.pac files/\n" +
                                  "     Then set \"file-proxypac\": \"files/factorized_proxy.pac\"\n" +
                                  "   2. Use url-proxypac instead (HTTP/HTTPS URL).\n" +
                                  "   3. When using the ADB script, it auto-copies /sdcard/ PAC files to the app's private dir."
                         )
                     }
             }

        val logProxy: Boolean? = if (root.has("log-proxy")) {
            runCatching { root.optBoolean("log-proxy", false) }.getOrNull()
        } else {
            null
        }

        val dnsServer: String? = if (root.has("dns-server") && !root.isNull("dns-server")) {
            val rawDns = root.optString("dns-server", "").trim()
            if (rawDns.isEmpty()) {
                null
            } else {
                if (DnsServerSpec.parse(rawDns, DnsServerSource.BULK_CONFIG) == null) {
                    throw IllegalArgumentException(
                        "Invalid 'dns-server' value: \"$rawDns\". Expected an IPv4 or IPv6 literal with optional :port (brackets required for IPv6 port)."
                    )
                }
                rawDns
            }
        } else {
            null
        }

        val runObj = root.optJSONObject("run")
            ?: throw IllegalArgumentException("Missing required 'run' object in configuration")

        val commands = mutableMapOf<String, String>()
        val keys = runObj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = runObj.getString(key).trim()
            if (value.isNotBlank()) {
                commands[key] = value
            }
        }

        return BulkConfig(outputFile, commands, timeoutMs, outputAsCsv, urlProxyPac, fileProxyPac, logProxy, dnsServer)
    }

    /**
     * Resolves the CSV output flag. Both spellings are accepted:
     * `output-as-csv` (documented, consistent with the other header keys) takes precedence,
     * `outputAsCsv` is kept as a backward-compatible alias. [readFlag] returns the boolean
     * value of a key (JSON `true` or the string `"true"`), or null when the key is absent.
     */
    internal fun resolveOutputAsCsv(readFlag: (String) -> Boolean?): Boolean =
        readFlag("output-as-csv") ?: readFlag("outputAsCsv") ?: false

    /** Expands `~` to the app's private files directory (no permissions needed on SDK 33+). */
    private fun expandTilde(path: String): String {
        if (!path.startsWith("~/")) return path
        val privateDir = appContext?.applicationContext?.filesDir?.absolutePath
             ?: Environment.getExternalStorageDirectory().absolutePath
        return "$privateDir${path.substring(1)}"
    }

    private val PROTECTED_APP_DIRS = setOf(
        "datastore",
        "shared_prefs",
        "databases",
        "code_cache",
        "no_backup",
    )

    private val PROTECTED_APP_FILES = setOf(
        "app-logs.log",
        "proxypac-logs.txt",
        ".running-tasks",
    )

    /**
     * Returns `true` if [file] resolves inside a protected app internal directory
     * (`datastore`, `shared_prefs`, `databases`, `code_cache`, `no_backup`) or targets
     * a protected internal state file (`app-logs.log`, `proxypac-logs.txt`, `.running-tasks`).
     */
    internal fun isProtectedOutputPath(file: File): Boolean {
        val canonical = runCatching { file.canonicalFile }.getOrElse { file.absoluteFile }
        val normalized = canonical.path.replace('\\', '/')
        val segments = normalized.split('/').filter { it.isNotEmpty() }
        val fileName = segments.lastOrNull() ?: return true
        if (fileName in PROTECTED_APP_FILES) return true
        if (segments.dropLast(1).any { it in PROTECTED_APP_DIRS }) return true
        val appDataDir = runCatching {
            appContext?.applicationContext?.filesDir?.parentFile?.canonicalPath?.replace('\\', '/')
        }.getOrNull()
        if (appDataDir != null) {
            val filesDirPath = "$appDataDir/files"
            if (normalized.startsWith("$appDataDir/") && !normalized.startsWith("$filesDirPath/")) {
                return true
            }
        }
        return false
    }

    /**
     * Validates whether [rawPath] can be written to. If not, suggests a fallback path.
     *
     * Validates already-existing files non-destructively (`exists() && isFile && canWrite()`)
     * and blocks canonical path traversal into protected app directories.
     *
     * @return `OutputFileValid(path)` if writable, or `OutputFileInvalid(original, suggested)` if not.
     */
    fun validateOutputFile(rawPath: String): OutputFileValidationResult {
        val expanded = expandTilde(rawPath)
        val targetFile = File(expanded)

        if (isProtectedOutputPath(targetFile)) {
            return OutputFileValidationResult.Invalid(rawPath, suggestFallbackPath(rawPath))
        }

        // If the target file already exists (e.g. re-running the same config), validate
        // non-destructively without calling createNewFile() or deleting the existing file.
        if (targetFile.exists()) {
            val canOverwrite = runCatching { targetFile.isFile && targetFile.canWrite() }.getOrDefault(false)
            return if (canOverwrite) {
                OutputFileValidationResult.Valid(expanded)
            } else {
                OutputFileValidationResult.Invalid(rawPath, suggestFallbackPath(rawPath))
            }
        }

        // Try to create parent dirs and probe writability for a new file
        val parent = targetFile.parentFile
        val canCreateDirs = parent == null || parent.exists() || parent.mkdirs()
        if (!canCreateDirs) {
            return OutputFileValidationResult.Invalid(rawPath, suggestFallbackPath(rawPath))
        }

        val canWrite = try {
            val created = targetFile.createNewFile()
            val writable = created && targetFile.canWrite()
            if (created) {
                runCatching { targetFile.delete() }
            }
            writable
        } catch (_: Exception) {
            false
        }

        return if (canWrite) {
            OutputFileValidationResult.Valid(expanded)
        } else {
            OutputFileValidationResult.Invalid(rawPath, suggestFallbackPath(rawPath))
        }
    }

    /** Suggests a fallback writable path using the app's private directory. */
    private fun suggestFallbackPath(rawPath: String): String {
        val privateDir = appContext?.applicationContext?.filesDir?.absolutePath
             ?: Environment.getExternalStorageDirectory().absolutePath
        val bulkDir = "$privateDir/BulkActions"
        val rawName = rawPath.replace('\\', '/').substringAfterLast('/').trim()
        val safeName = if (rawName.isEmpty() || rawName == "." || rawName == ".." || rawName in PROTECTED_APP_FILES) {
            "bulk-output.txt"
        } else {
            rawName
        }
        return "$bulkDir/$safeName"
    }

    /** Result of output file validation. */
    sealed class OutputFileValidationResult {
        data class Valid(val path: String) : OutputFileValidationResult()
        data class Invalid(val originalPath: String, val suggestedPath: String) : OutputFileValidationResult()
    }
}

// ────────────────────────────────────────────────────────────────────
// Command mapper & executor
// ────────────────────────────────────────────────────────────────────

/**
 * Executes bulk commands sequentially, mapping each to the appropriate tool.
 *
 * @param config      Parsed [BulkConfig].
 * @param cancellationToken  Optional cancellation token; if `isCancelled` becomes true,
 *                         execution stops and returns partial results.
 * @param onProgress  Callback for progress updates (invoked on the calling thread).
 * @return            List of [BulkCommandResult] in command order.
 */
class BulkActionsRepository(
    private val context: Context,
    private val digRepo: DigRepository = DigRepository(),
    private val ntpRepo: NtpRepository? = null,
    private val certRepo: HttpsCertRepository? = null,
    private val hostResolver: HostResolver = AndroidHostResolver(context),
    private val curlRepo: CurlRepository? = null,
) {

    private val bulkUserAgent: String by lazy {
        val versionName = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "1.0"
        "ntp_dig_ping_more/$versionName"
    }

    private val effectiveNtpRepo: NtpRepository by lazy {
        ntpRepo ?: NtpRepository(hostResolver)
    }

    private val effectiveCertRepo: HttpsCertRepository by lazy {
        certRepo ?: HttpsCertRepository(hostResolver = hostResolver)
    }

    private val effectiveCurlRepo: CurlRepository by lazy {
        curlRepo ?: CurlRepository(hostResolver = hostResolver, defaultUserAgent = bulkUserAgent)
    }

    private val timestampFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    /**
     * Lazily built [ProxyResolver] for the current bulk execution.
     * Set by [executeCommands] when [BulkConfig.urlProxyPac] is non-null;
     * reset to null at the start of every execution.
     */
    @Volatile
    private var bulkProxyResolver: ProxyResolver? = null

    /**
     * Batch-scoped custom DNS server parsed from [BulkConfig.dnsServer].
     * Takes precedence over App Settings and is overridden by per-command `--dns-server`.
     */
    @Volatile
    private var bulkDnsServer: DnsServerSpec? = null

    /** Batch-scoped `"log-proxy": true` flag for CSV `global_params` telemetry. */
    @Volatile
    private var bulkLogProxy: Boolean = false

    private fun currentNetworkType(): String =
        runCatching { LogExporter.detectActiveTransport(context) }.getOrDefault("Unknown")

    fun setupDnsServer(rawSpec: String?) {
        bulkDnsServer = rawSpec?.trim()?.takeIf { it.isNotEmpty() }?.let {
            DnsServerSpec.parse(it, DnsServerSource.BULK_CONFIG)
        }
    }

    fun clearDnsServer() {
        bulkDnsServer = null
    }

    private fun effectiveDnsSpec(cmdFlagSpec: DnsServerSpec?): DnsServerSpec? =
        cmdFlagSpec ?: bulkDnsServer

    private fun scopedHostResolver(cmdFlagSpec: DnsServerSpec?, timeoutMs: Long?): HostResolver {
        val spec = effectiveDnsSpec(cmdFlagSpec)
        return if (spec != null) {
            hostResolver.withDnsServer(spec, timeoutMs)
        } else {
            hostResolver
        }
    }

    private fun scopedProxyResolver(
        cmdFlagSpec: DnsServerSpec?,
        scopedResolver: HostResolver,
    ): ProxyResolver? {
        val base = bulkProxyResolver ?: return null
        return if (cmdFlagSpec != null) base.withHostResolver(scopedResolver) else base
    }

    /**
     * Creates a [ProxyResolver] backed by the given PAC URL.
     *
     * Uses [ProxyResolver.forStaticPacUrl] to create a resolver that evaluates
     * the PAC script directly without reading from or writing to the user's
     * persisted proxy settings.
     *
     * @param pacUrl        PAC script URL.
     * @param forceLogging  When `true`, proxy events are logged regardless of
     *                      the global logging toggle.
     */
    private fun buildProxyResolver(pacUrl: String, forceLogging: Boolean = false): ProxyResolver {
        val logger = io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyPacLogger.getInstance(
            logFile = context.filesDir.resolve("proxypac-logs.txt")
        )
        val batchHostResolver = if (bulkDnsServer != null) {
            hostResolver.withDnsServer(bulkDnsServer)
        } else {
            hostResolver
        }
        return ProxyResolver(
            settingsRepository = io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository(context),
            jsEngine = io.github.mobilutils.ntp_dig_ping_more.proxy.AndroidXJsEngine(context, hostResolver = batchHostResolver),
            staticPacUrl = pacUrl,
            logger = logger,
            forceLogging = forceLogging,
            appContext = context,
            hostResolver = batchHostResolver,
        )
    }

    /**
     * Sets up the proxy resolver for commands that support proxy routing
     * (`checkcert`, `google-timesync`).
     *
     * Call this before [executeSingleCommand] when a `url-proxypac` is defined
     * in the config. The resolver is used for the lifetime of the bulk execution
     * and should be cleared via [clearProxyResolver] when execution completes.
     *
     * @param pacUrl        PAC script URL (null = no proxy).
     * @param forceLogging  When `true`, proxy events are logged for this batch.
     */
    fun setupProxyResolver(pacUrl: String?, forceLogging: Boolean = false) {
        bulkLogProxy = forceLogging
        bulkProxyResolver = pacUrl?.let { buildProxyResolver(it, forceLogging) }
    }

    /**
     * Clears the proxy resolver. Call after bulk execution completes.
     */
    fun clearProxyResolver() {
        bulkProxyResolver = null
        bulkLogProxy = false
    }

    /**
     * Executes all commands in [config] sequentially.
     */
    suspend fun executeCommands(
        config: BulkConfig,
        cancellationToken: AtomicBoolean = AtomicBoolean(false),
        onProgress: ((BulkProgress) -> Unit)? = null,
    ): List<BulkCommandResult> {
        // Set up batch-scoped DNS server first so PAC resolver inherits it
        setupDnsServer(config.dnsServer)
        // Set up proxy resolver from whichever PAC source is available (url or file)
        val pacSource = config.urlProxyPac ?: config.fileProxyPac
        bulkLogProxy = config.logProxy == true
        bulkProxyResolver = pacSource?.let {
            buildProxyResolver(it, forceLogging = config.logProxy == true)
        }

        val results = mutableListOf<BulkCommandResult>()
        val commands = config.commands.toList()
        val total = commands.size
        val defaultTimeoutMs = config.timeoutMs ?: 30_000L

        try {
            commands.forEachIndexed { index, (name, cmd) ->
                val displayCmd = SensitiveHeaderHelper.maskCurlCommand(cmd)
                val startedAt = System.currentTimeMillis()
                if (cancellationToken.get()) {
                    results.add(
                        buildCancelledResult(
                            name = name,
                            displayCmd = displayCmd,
                            executedAtMs = startedAt,
                            durationMs = 0L,
                            networkType = currentNetworkType(),
                        )
                    )
                    return@forEachIndexed
                }

                onProgress?.invoke(BulkProgress(index, total, name, displayCmd))

                // Per-command timeout overrides config-level timeout
                val explicitCmdTimeoutMs = BulkConfigParser.extractCommandTimeout(cmd)
                val commandTimeoutMs = explicitCmdTimeoutMs ?: defaultTimeoutMs
                val outerTimeoutMs = BulkConfigParser.outerTimeoutWithGrace(cmd, commandTimeoutMs)
                val extraGlobalParams = buildList {
                    if (config.logProxy == true) add("log-proxy")
                    if (explicitCmdTimeoutMs != null || config.timeoutMs != null) {
                        add("timeout=${(commandTimeoutMs / 1000L).coerceAtLeast(1L)}s")
                    }
                }

                val finalResult = try {
                    val result = withTimeoutOrNull(outerTimeoutMs) {
                        executeSingleCommand(name, cmd, commandTimeoutMs)
                    }
                    if (result != null) {
                        result.withAppendedGlobalParams(extraGlobalParams)
                    } else {
                        buildTimeoutResult(
                            name = name,
                            displayCmd = displayCmd,
                            executedAtMs = startedAt,
                            durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
                            networkType = currentNetworkType(),
                            extraGlobalParams = extraGlobalParams,
                        )
                    }
                } catch (e: CancellationException) {
                    if (cancellationToken.get()) {
                        buildCancelledResult(
                            name = name,
                            displayCmd = displayCmd,
                            executedAtMs = startedAt,
                            durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
                            networkType = currentNetworkType(),
                            extraGlobalParams = extraGlobalParams,
                        )
                    } else {
                        throw e
                    }
                }
                results.add(finalResult)
            }
        } finally {
            clearProxyResolver()
            clearDnsServer()
        }

        return results
    }

    suspend fun executeSingleCommand(name: String, cmd: String, timeoutMs: Long? = null): BulkCommandResult {
        val trimmed = cmd.trim()
        val parts = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val prefix = parts.firstOrNull()?.lowercase(Locale.US) ?: ""
        val networkType = currentNetworkType()

        val dispatch: suspend () -> BulkCommandResult = {
            when (prefix) {
                "ping"            -> executePing(name, trimmed, parts, timeoutMs, impliedIpv6 = false, networkType = networkType)
                "ping6"           -> executePing(name, trimmed, parts, timeoutMs, impliedIpv6 = true, networkType = networkType)
                "dig"             -> executeDig(name, trimmed, timeoutMs, networkType = networkType)
                "ntp"             -> executeNtp(name, trimmed, timeoutMs, networkType = networkType)
                "port-scan"       -> executePortScan(name, trimmed, timeoutMs, networkType = networkType)
                "checkcert"       -> executeCheckcert(name, trimmed, timeoutMs, networkType = networkType)
                "curl"            -> executeCurl(name, trimmed, timeoutMs, networkType = networkType)
                "device-info"     -> executeDeviceInfo(name, trimmed, networkType = networkType)
                "tracert"         -> executeTracert(name, trimmed, timeoutMs, networkType = networkType)
                "google-timesync" -> executeGoogleTimeSync(name, trimmed, timeoutMs, networkType = networkType)
                "lan-scan"        -> executeLanScan(name, trimmed, timeoutMs, networkType = networkType)
                "sleep"           -> executeSleep(name, trimmed, timeoutMs, networkType = networkType)
                "comment"         -> executeComment(name, trimmed, networkType = networkType)
                else              -> executeUnknownCommand(name, trimmed, prefix, networkType = networkType)
            }
        }
        return if (timeoutMs != null) {
            withContext(DnsTimeoutBudget(timeoutMs)) { dispatch() }
        } else {
            dispatch()
        }
    }

    // ── ping / ping6 ───────────────────────────────────────────────────────

    private suspend fun executePing(
        name: String,
        cmd: String,
        rawParts: List<String>,
        timeoutMs: Long?,
        impliedIpv6: Boolean = false,
        networkType: String = "Unknown",
    ): BulkCommandResult {
        return withContext(Dispatchers.IO) {
            val startedAt = System.currentTimeMillis()
            val dnsParsed = when (val d = extractDnsServerFlag(rawParts)) {
                is DnsServerFlagParseResult.Success -> d
                is DnsServerFlagParseResult.Error -> return@withContext BulkCommandError(
                    commandName = name,
                    command = cmd,
                    errorMessage = d.message,
                    executedAtMs = startedAt,
                    durationMs = 0L,
                    telemetry = BulkCommandTelemetry(
                        tool = "ping",
                        protocol = if (impliedIpv6) BulkProtocol.ICMPV6 else BulkProtocol.ICMP,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                        returnedSummary = d.message,
                        toolParameters = extractRawFlags(rawParts),
                        invokedCommand = cmd,
                    ),
                )
            }
            val (parsedFamily, parts) = extractAddressFamilyFlags(dnsParsed.cleanParts)
            val addressFamily = when {
                parsedFamily == null -> null
                impliedIpv6 && parsedFamily == DnsAddressFamily.IPV4_ONLY -> null
                impliedIpv6 -> DnsAddressFamily.IPV6_ONLY
                else -> parsedFamily
            }
            if (addressFamily == null) {
                return@withContext BulkCommandError(
                    commandName = name,
                    command = cmd,
                    errorMessage = ERROR_CONFLICTING_IP_FAMILY,
                    executedAtMs = startedAt,
                    durationMs = 0L,
                    telemetry = BulkCommandTelemetry(
                        tool = "ping",
                        protocol = if (impliedIpv6) BulkProtocol.ICMPV6 else BulkProtocol.ICMP,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                        returnedSummary = ERROR_CONFLICTING_IP_FAMILY,
                        toolParameters = extractRawFlags(rawParts),
                        invokedCommand = cmd,
                    ),
                )
            }
            val hasIpv6 = addressFamily == DnsAddressFamily.IPV6_ONLY
            var forcedIpv4 = false
            var host = ""
            var toolParams = ""
            val baseProtocol = if (hasIpv6) BulkProtocol.ICMPV6 else BulkProtocol.ICMP
            try {
                // Parse -c count (default 4)
                val countIdx = parts.indexOf("-c")
                val count = if (countIdx >= 0 && countIdx < parts.size - 1) {
                    parts[countIdx + 1].toIntOrNull() ?: 4
                } else {
                    4
                }

                // Parse -t timeout (default 0 = no per-packet timeout)
                val timeoutIdx = parts.indexOf("-t")
                val timeout = if (timeoutIdx >= 0 && timeoutIdx < parts.size - 1) {
                    parts[timeoutIdx + 1].toIntOrNull() ?: 0
                } else {
                    0
                }

                // Host = first non-flag argument after skipping flag-value pairs
                val extractedHost = run {
                    var i = 1
                    val flags = setOf("-c", "-t", "-W", "-i", "-I", "-D", "-S", "-p", "-f", "-q", "-C", "-N", "-R", "-r", "-l", "-L", "-M", "-n", "-O", "-s", "-T", "-v")
                    while (i < parts.size) {
                        val tok = parts[i]
                        if (tok == "--") {
                            i++
                            break
                        }
                        if (tok in flags && i + 1 < parts.size) i += 2
                        else if (tok.startsWith("-")) i++
                        else break
                    }
                    parts.getOrNull(i)
                }

                val validatedHost = if (extractedHost.isNullOrBlank()) {
                    null
                } else {
                    HostValidator.validateTargetHost(extractedHost).getOrElse { err ->
                        val msg = err.message ?: "Invalid host '$extractedHost'"
                        return@withContext BulkCommandError(
                            commandName = name,
                            command = cmd,
                            errorMessage = msg,
                            isIpv6 = hasIpv6,
                            executedAtMs = startedAt,
                            durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
                            telemetry = BulkCommandTelemetry(
                                tool = "ping",
                                protocol = baseProtocol,
                                networkType = networkType,
                                errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                                returnedSummary = msg,
                                toolParameters = extractToolParametersForPing(rawParts, null),
                                invokedCommand = cmd,
                                appliedGlobalParams = buildGlobalParamsList(isIpv6 = hasIpv6),
                            ),
                        )
                    }
                }
                if (validatedHost == null) {
                    val msg = "Missing target host for ping"
                    return@withContext BulkCommandError(
                        commandName = name,
                        command = cmd,
                        errorMessage = msg,
                        isIpv6 = hasIpv6,
                        executedAtMs = startedAt,
                        durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
                        telemetry = BulkCommandTelemetry(
                            tool = "ping",
                            protocol = baseProtocol,
                            networkType = networkType,
                            errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                            returnedSummary = msg,
                            toolParameters = extractToolParametersForPing(rawParts, null),
                            invokedCommand = cmd,
                            appliedGlobalParams = buildGlobalParamsList(isIpv6 = hasIpv6),
                        ),
                    )
                }
                host = validatedHost
                toolParams = extractToolParametersForPing(rawParts, host)
                forcedIpv4 = DnsResolutionHelper.isEffectiveForcedIpv4(host, addressFamily)

                checkDeviceAddressFamily(
                    name = name,
                    cmd = cmd,
                    addressFamily = addressFamily,
                    tool = "ping",
                    hostname = host,
                    port = "",
                    protocol = baseProtocol,
                    networkType = networkType,
                    toolParameters = toolParams,
                    executedAtMs = startedAt,
                )?.let { return@withContext it }

                val t0 = System.currentTimeMillis()
                val scopedResolver = scopedHostResolver(dnsParsed.spec, timeoutMs)
                val activeDns = scopedResolver.safeActiveDnsServer()
                val literalAddr = DnsResolutionHelper.parseLiteralAddress(host)
                val inheritedDns = if (dnsParsed.spec == null && literalAddr == null) activeDns else null
                val globalParams = buildGlobalParamsList(
                    isIpv6 = hasIpv6,
                    isForcedIpv4 = forcedIpv4,
                    inheritedDns = inheritedDns,
                )

                val resolvedTarget = if (addressFamily != DnsAddressFamily.SYSTEM || literalAddr != null || activeDns != null) {
                    try {
                        scopedResolver.resolve(host, addressFamily)
                    } catch (e: NoIpv4NetworkException) {
                        return@withContext deviceAddressFamilyMissingError(
                            name = name,
                            cmd = cmd,
                            addressFamily = DnsAddressFamily.IPV4_ONLY,
                            tool = "ping",
                            hostname = host,
                            port = "",
                            protocol = BulkProtocol.ICMP,
                            networkType = networkType,
                            toolParameters = toolParams,
                            executedAtMs = startedAt,
                            durationMs = (System.currentTimeMillis() - t0).coerceAtLeast(0L),
                        )
                    } catch (e: NoIpv6NetworkException) {
                        return@withContext deviceAddressFamilyMissingError(
                            name = name,
                            cmd = cmd,
                            addressFamily = DnsAddressFamily.IPV6_ONLY,
                            tool = "ping",
                            hostname = host,
                            port = "",
                            protocol = BulkProtocol.ICMPV6,
                            networkType = networkType,
                            toolParameters = toolParams,
                            executedAtMs = startedAt,
                            durationMs = (System.currentTimeMillis() - t0).coerceAtLeast(0L),
                        )
                    } catch (e: UnknownHostException) {
                        val errState = classifyUnknownHostException(e)
                        val errMsg = e.message ?: ERROR_UNKNOWN_HOST
                        return@withContext BulkCommandError(
                            commandName = name,
                            command = cmd,
                            errorMessage = errMsg,
                            isIpv6 = hasIpv6,
                            isForcedIpv4 = forcedIpv4,
                            executedAtMs = startedAt,
                            durationMs = (System.currentTimeMillis() - t0).coerceAtLeast(0L),
                            telemetry = BulkCommandTelemetry(
                                tool = "ping",
                                hostname = host,
                                protocol = baseProtocol,
                                networkType = networkType,
                                errorStates = listOf(errState.name),
                                returnedSummary = errMsg,
                                toolParameters = toolParams,
                                invokedCommand = cmd,
                                appliedGlobalParams = globalParams,
                            ),
                        )
                    }
                } else {
                    null
                }
                val pingTarget = HostValidator.requireValidTargetHost(resolvedTarget?.hostAddress ?: host)
                val isIpv6Target = resolvedTarget is Inet6Address
                val effectiveProtocol = if (isIpv6Target || hasIpv6) BulkProtocol.ICMPV6 else BulkProtocol.ICMP

                val pingArgs = mutableListOf(if (isIpv6Target) "ping6" else "ping", "-c", count.toString())
                if (timeout > 0) {
                    pingArgs.add("-W")
                    pingArgs.add(timeout.toString())
                }
                pingArgs.add("--")
                pingArgs.add(pingTarget)

                val process = if (isIpv6Target) {
                    try {
                        ProcessBuilder(pingArgs).redirectErrorStream(true).start()
                    } catch (_: IOException) {
                        val fallbackArgs = mutableListOf("ping", "-6") + pingArgs.drop(1)
                        ProcessBuilder(fallbackArgs).redirectErrorStream(true).start()
                    }
                } else {
                    ProcessBuilder(pingArgs).redirectErrorStream(true).start()
                }
                val output = process.inputStream.bufferedReader().readLines()
                val exitCode = process.waitFor()
                val duration = (System.currentTimeMillis() - t0).coerceAtLeast(0L)

                val metrics = parsePingOutputMetrics(output)
                val resolvedIp = resolvedTarget?.hostAddress ?: metrics.resolvedIp.orEmpty()
                val isPartialLoss = metrics.packetLossPct != null &&
                    metrics.packetLossPct > 0.0 &&
                    metrics.packetLossPct < 100.0
                val isFullLoss = metrics.packetLossPct != null && metrics.packetLossPct >= 100.0

                val statusLabel = when {
                    isPartialLoss -> "WARNING - PARTIAL PACKET LOSS (${metrics.lossLabel})"
                    exitCode == 0 -> "SUCCESS"
                    else -> "FAILED"
                }
                val lines = buildList {
                    add("[${timestampFmt.format(LocalDateTime.now())}] $cmd")
                    add("[${timestampFmt.format(LocalDateTime.now())}] Status: $statusLabel (${duration}ms)")
                    if (activeDns != null && literalAddr == null && resolvedTarget?.hostAddress != null) {
                        add("Resolved $host -> ${resolvedTarget.hostAddress} via ${activeDns.formatTrace()}")
                    }
                    addAll(output)
                }

                when {
                    isPartialLoss -> {
                        val summary = buildString {
                            append("${metrics.lossLabel} packet loss")
                            metrics.rttSummary?.let { append(", rtt=$it ms") }
                        }
                        BulkCommandWarning(
                            commandName = name,
                            command = cmd,
                            outputLines = lines,
                            durationMs = duration,
                            isIpv6 = hasIpv6,
                            isForcedIpv4 = forcedIpv4,
                            executedAtMs = startedAt,
                            telemetry = BulkCommandTelemetry(
                                tool = "ping",
                                hostname = host,
                                resolvedIp = resolvedIp,
                                protocol = effectiveProtocol,
                                networkType = networkType,
                                errorStates = listOf(BulkErrorState.PACKET_LOSS_PARTIAL.name),
                                returnedSummary = summary,
                                toolParameters = toolParams,
                                invokedCommand = cmd,
                                appliedGlobalParams = globalParams,
                            ),
                        )
                    }
                    exitCode == 0 && !isFullLoss -> {
                        val summary = buildString {
                            append(metrics.lossLabel?.let { "$it packet loss" } ?: "0% packet loss")
                            metrics.rttSummary?.let { append(", rtt=$it ms") }
                        }
                        BulkCommandSuccess(
                            commandName = name,
                            command = cmd,
                            outputLines = lines,
                            durationMs = duration,
                            isIpv6 = hasIpv6,
                            isForcedIpv4 = forcedIpv4,
                            executedAtMs = startedAt,
                            telemetry = BulkCommandTelemetry(
                                tool = "ping",
                                hostname = host,
                                resolvedIp = resolvedIp,
                                protocol = effectiveProtocol,
                                networkType = networkType,
                                errorStates = emptyList(),
                                returnedSummary = summary,
                                toolParameters = toolParams,
                                invokedCommand = cmd,
                                appliedGlobalParams = globalParams,
                            ),
                        )
                    }
                    else -> {
                        val combinedOut = output.joinToString("\n")
                        val errState = classifyPingFailure(combinedOut, isFullLoss)
                        val errLine = lines.lastOrNull() ?: ERROR_UNKNOWN
                        BulkCommandError(
                            commandName = name,
                            command = cmd,
                            errorMessage = errLine,
                            isIpv6 = hasIpv6,
                            isForcedIpv4 = forcedIpv4,
                            executedAtMs = startedAt,
                            durationMs = duration,
                            telemetry = BulkCommandTelemetry(
                                tool = "ping",
                                hostname = host,
                                resolvedIp = resolvedIp,
                                protocol = effectiveProtocol,
                                networkType = networkType,
                                errorStates = listOf(errState.name),
                                returnedSummary = errLine,
                                toolParameters = toolParams,
                                invokedCommand = cmd,
                                appliedGlobalParams = globalParams,
                            ),
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val errMsg = e.message ?: ERROR_UNKNOWN
                BulkCommandError(
                    commandName = name,
                    command = cmd,
                    errorMessage = errMsg,
                    isIpv6 = hasIpv6,
                    isForcedIpv4 = forcedIpv4,
                    executedAtMs = startedAt,
                    durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
                    telemetry = BulkCommandTelemetry(
                        tool = "ping",
                        hostname = host,
                        protocol = baseProtocol,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.EXECUTION_ERROR.name),
                        returnedSummary = errMsg,
                        toolParameters = toolParams,
                        invokedCommand = cmd,
                        appliedGlobalParams = buildGlobalParamsList(isIpv6 = hasIpv6, isForcedIpv4 = forcedIpv4),
                    ),
                )
            }
        }
    }

    // ── dig ───────────────────────────────────────────────────────────────

    private suspend fun executeDig(
        name: String,
        cmd: String,
        timeoutMs: Long?,
        networkType: String = "Unknown",
    ): BulkCommandResult {
        return withContext(Dispatchers.IO) {
            val startedAt = System.currentTimeMillis()
            try {
                val t0 = System.currentTimeMillis()
                val parsed = when (val p = parseDigCommandFull(cmd)) {
                    is DigCommandParseResult.Success -> p
                    is DigCommandParseResult.Error -> return@withContext BulkCommandError(
                        commandName = name,
                        command = cmd,
                        errorMessage = p.message,
                        executedAtMs = startedAt,
                        durationMs = 0L,
                        telemetry = BulkCommandTelemetry(
                            tool = "dig",
                            protocol = BulkProtocol.DNS_UDP,
                            networkType = networkType,
                            errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                            returnedSummary = p.message,
                            toolParameters = extractRawFlags(cmd.split(Regex("\\s+"))),
                            invokedCommand = cmd,
                        ),
                    )
                }

                val fallbackSpec = if (!parsed.hasExplicitServer) {
                    bulkDnsServer ?: hostResolver.safeActiveDnsServer()
                } else {
                    null
                }
                val effectiveServer = when {
                    parsed.hasExplicitServer -> parsed.server
                    fallbackSpec != null -> fallbackSpec.displayString
                    else -> parsed.server
                }
                val effectiveSource = parsed.dnsServerSpec?.source ?: fallbackSpec?.source
                val (serverHost, serverPort) = parseDnsServerHostPort(effectiveServer)
                val toolParams = extractToolParametersForDig(cmd, parsed.fqdn)
                val globalParams = buildGlobalParamsList(
                    inheritedDns = if (!parsed.hasExplicitServer) fallbackSpec else null,
                )

                val result = if (effectiveSource != null) {
                    digRepo.resolve(effectiveServer, parsed.fqdn, parsed.recordTypes, effectiveSource)
                } else if (parsed.recordTypes == DigRecordType.DEFAULT_SELECTION) {
                    digRepo.resolve(effectiveServer, parsed.fqdn)
                } else {
                    digRepo.resolve(effectiveServer, parsed.fqdn, parsed.recordTypes)
                }
                val duration = (System.currentTimeMillis() - t0).coerceAtLeast(0L)

                val lines = buildList {
                    add("[${timestampFmt.format(LocalDateTime.now())}] $cmd")
                    when (result) {
                        is DigResult.Success -> {
                            add("[${timestampFmt.format(LocalDateTime.now())}] Status: SUCCESS (${duration}ms)")
                            add(";; SERVER: ${result.dnsServer}")
                            result.questionSections.forEach { add(";; QUESTION: $it") }
                            result.records.forEach { add(";; $it") }
                        }
                        is DigResult.NoMatchingRecords -> {
                            val typesLabel = result.queriedTypes.joinToString("/") { it.displayName }
                            add(
                                "[${timestampFmt.format(LocalDateTime.now())}] Status: NO RECORDS FOUND - " +
                                    "No matching $typesLabel records found for \"${result.fqdn}\" (${duration}ms)"
                            )
                            add(";; SERVER: ${result.dnsServer}")
                        }
                        is DigResult.NxDomain ->
                            add("[${timestampFmt.format(LocalDateTime.now())}] Status: NXDOMAIN (${duration}ms)")
                        is DigResult.DnsServerError ->
                            add("[${timestampFmt.format(LocalDateTime.now())}] Status: DNS ERROR - ${result.detail} (${duration}ms)")
                        is DigResult.NoNetwork ->
                            add("[${timestampFmt.format(LocalDateTime.now())}] Status: NO NETWORK (${duration}ms)")
                        is DigResult.Error ->
                            add("[${timestampFmt.format(LocalDateTime.now())}] Status: ERROR - ${result.message} (${duration}ms)")
                    }
                }

                when (result) {
                    is DigResult.Success -> {
                        val (resHost, resPort) = parseDnsServerHostPort(result.dnsServer.ifBlank { effectiveServer })
                        val firstAnswer = result.records.firstOrNull()?.replace(Regex("\\s+"), " ")
                        val summary = if (firstAnswer != null) {
                            "${result.records.size} record(s): $firstAnswer"
                        } else {
                            "${result.records.size} record(s)"
                        }
                        BulkCommandSuccess(
                            commandName = name,
                            command = cmd,
                            outputLines = lines,
                            durationMs = duration,
                            executedAtMs = startedAt,
                            telemetry = BulkCommandTelemetry(
                                tool = "dig",
                                hostname = parsed.fqdn,
                                resolvedIp = resHost,
                                port = resPort,
                                protocol = BulkProtocol.DNS_UDP,
                                networkType = networkType,
                                errorStates = emptyList(),
                                returnedSummary = summary,
                                toolParameters = toolParams,
                                invokedCommand = cmd,
                                appliedGlobalParams = globalParams,
                            ),
                        )
                    }
                    is DigResult.NoMatchingRecords -> {
                        val (resHost, resPort) = parseDnsServerHostPort(result.dnsServer.ifBlank { effectiveServer })
                        val typesLabel = result.queriedTypes.joinToString("/") { it.displayName }
                        BulkCommandWarning(
                            commandName = name,
                            command = cmd,
                            outputLines = lines,
                            durationMs = duration,
                            executedAtMs = startedAt,
                            telemetry = BulkCommandTelemetry(
                                tool = "dig",
                                hostname = parsed.fqdn,
                                resolvedIp = resHost,
                                port = resPort,
                                protocol = BulkProtocol.DNS_UDP,
                                networkType = networkType,
                                errorStates = listOf(BulkErrorState.NODATA.name),
                                returnedSummary = "NOERROR (0 $typesLabel records)",
                                toolParameters = toolParams,
                                invokedCommand = cmd,
                                appliedGlobalParams = globalParams,
                            ),
                        )
                    }
                    is DigResult.NxDomain -> BulkCommandError(
                        commandName = name,
                        command = cmd,
                        errorMessage = lines.lastOrNull() ?: ERROR_UNKNOWN,
                        executedAtMs = startedAt,
                        durationMs = duration,
                        telemetry = BulkCommandTelemetry(
                            tool = "dig",
                            hostname = parsed.fqdn,
                            resolvedIp = serverHost,
                            port = serverPort,
                            protocol = BulkProtocol.DNS_UDP,
                            networkType = networkType,
                            errorStates = listOf(BulkErrorState.NXDOMAIN.name),
                            returnedSummary = "NXDOMAIN: ${result.fqdn}",
                            toolParameters = toolParams,
                            invokedCommand = cmd,
                            appliedGlobalParams = globalParams,
                        ),
                    )
                    is DigResult.DnsServerError -> {
                        val errState = if (result.detail.contains("timed out", ignoreCase = true) ||
                            result.detail.contains("timeout", ignoreCase = true)
                        ) {
                            BulkErrorState.DNS_TIMEOUT
                        } else {
                            BulkErrorState.DNS_SERVER_ERROR
                        }
                        BulkCommandError(
                            commandName = name,
                            command = cmd,
                            errorMessage = lines.lastOrNull() ?: result.detail,
                            executedAtMs = startedAt,
                            durationMs = duration,
                            telemetry = BulkCommandTelemetry(
                                tool = "dig",
                                hostname = parsed.fqdn,
                                resolvedIp = serverHost,
                                port = serverPort,
                                protocol = BulkProtocol.DNS_UDP,
                                networkType = networkType,
                                errorStates = listOf(errState.name),
                                returnedSummary = result.detail,
                                toolParameters = toolParams,
                                invokedCommand = cmd,
                                appliedGlobalParams = globalParams,
                            ),
                        )
                    }
                    is DigResult.NoNetwork -> BulkCommandError(
                        commandName = name,
                        command = cmd,
                        errorMessage = lines.lastOrNull() ?: "NO NETWORK",
                        executedAtMs = startedAt,
                        durationMs = duration,
                        telemetry = BulkCommandTelemetry(
                            tool = "dig",
                            hostname = parsed.fqdn,
                            resolvedIp = serverHost,
                            port = serverPort,
                            protocol = BulkProtocol.DNS_UDP,
                            networkType = networkType,
                            errorStates = listOf(BulkErrorState.NO_NETWORK.name),
                            returnedSummary = "NO NETWORK",
                            toolParameters = toolParams,
                            invokedCommand = cmd,
                            appliedGlobalParams = globalParams,
                        ),
                    )
                    is DigResult.Error -> {
                        val errState = classifyDnsMessageError(result.message)
                        BulkCommandError(
                            commandName = name,
                            command = cmd,
                            errorMessage = lines.lastOrNull() ?: result.message,
                            executedAtMs = startedAt,
                            durationMs = duration,
                            telemetry = BulkCommandTelemetry(
                                tool = "dig",
                                hostname = parsed.fqdn,
                                resolvedIp = serverHost,
                                port = serverPort,
                                protocol = BulkProtocol.DNS_UDP,
                                networkType = networkType,
                                errorStates = listOf(errState.name),
                                returnedSummary = result.message,
                                toolParameters = toolParams,
                                invokedCommand = cmd,
                                appliedGlobalParams = globalParams,
                            ),
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val errMsg = e.message ?: ERROR_UNKNOWN
                BulkCommandError(
                    commandName = name,
                    command = cmd,
                    errorMessage = errMsg,
                    executedAtMs = startedAt,
                    durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
                    telemetry = BulkCommandTelemetry(
                        tool = "dig",
                        protocol = BulkProtocol.DNS_UDP,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.EXECUTION_ERROR.name),
                        returnedSummary = errMsg,
                        invokedCommand = cmd,
                    ),
                )
            }
        }
    }

    // ── ntp ─────────────────────────────────────────────────────────────────

    private fun checkDeviceAddressFamily(
        name: String,
        cmd: String,
        addressFamily: DnsAddressFamily,
        tool: String = "",
        hostname: String = "",
        port: String = "",
        protocol: BulkProtocol? = null,
        networkType: String = "Unknown",
        toolParameters: String = "",
        executedAtMs: Long = System.currentTimeMillis(),
        isProxyfied: Boolean = false,
    ): BulkCommandError? = when (addressFamily) {
        DnsAddressFamily.IPV6_ONLY ->
            if (!hostResolver.hasDeviceIpv6Address()) {
                deviceAddressFamilyMissingError(
                    name = name,
                    cmd = cmd,
                    addressFamily = addressFamily,
                    tool = tool,
                    hostname = hostname,
                    port = port,
                    protocol = protocol,
                    networkType = networkType,
                    toolParameters = toolParameters,
                    executedAtMs = executedAtMs,
                    isProxyfied = isProxyfied,
                )
            } else null
        DnsAddressFamily.IPV4_ONLY ->
            if (!hostResolver.hasDeviceIpv4Address()) {
                deviceAddressFamilyMissingError(
                    name = name,
                    cmd = cmd,
                    addressFamily = addressFamily,
                    tool = tool,
                    hostname = hostname,
                    port = port,
                    protocol = protocol,
                    networkType = networkType,
                    toolParameters = toolParameters,
                    executedAtMs = executedAtMs,
                    isProxyfied = isProxyfied,
                )
            } else null
        DnsAddressFamily.SYSTEM -> null
    }

    private fun deviceAddressFamilyMissingError(
        name: String,
        cmd: String,
        addressFamily: DnsAddressFamily,
        tool: String = "",
        hostname: String = "",
        port: String = "",
        protocol: BulkProtocol? = null,
        networkType: String = "Unknown",
        toolParameters: String = "",
        executedAtMs: Long = System.currentTimeMillis(),
        durationMs: Long = 0L,
        isProxyfied: Boolean = false,
    ): BulkCommandError = when (addressFamily) {
        DnsAddressFamily.IPV6_ONLY -> {
            val msg = "Device has no routable IPv6 address (only has an IPv4 address)"
            BulkCommandError(
                commandName = name,
                command = cmd,
                errorMessage = msg,
                isProxyfied = isProxyfied,
                isIpv6 = true,
                executedAtMs = executedAtMs,
                durationMs = durationMs,
                telemetry = BulkCommandTelemetry(
                    tool = tool.ifEmpty { detectCanonicalTool(cmd) },
                    hostname = hostname,
                    port = port,
                    protocol = protocol,
                    networkType = networkType,
                    errorStates = listOf(BulkErrorState.NO_IPV6_NETWORK.name),
                    returnedSummary = msg,
                    toolParameters = toolParameters,
                    invokedCommand = cmd,
                    appliedGlobalParams = buildGlobalParamsList(isIpv6 = true),
                ),
            )
        }
        DnsAddressFamily.IPV4_ONLY -> {
            val msg = "Device has no routable IPv4 address (only has an IPv6 address)"
            BulkCommandError(
                commandName = name,
                command = cmd,
                errorMessage = msg,
                isProxyfied = isProxyfied,
                isForcedIpv4 = true,
                executedAtMs = executedAtMs,
                durationMs = durationMs,
                telemetry = BulkCommandTelemetry(
                    tool = tool.ifEmpty { detectCanonicalTool(cmd) },
                    hostname = hostname,
                    port = port,
                    protocol = protocol,
                    networkType = networkType,
                    errorStates = listOf(BulkErrorState.NO_IPV4_NETWORK.name),
                    returnedSummary = msg,
                    toolParameters = toolParameters,
                    invokedCommand = cmd,
                    appliedGlobalParams = buildGlobalParamsList(isForcedIpv4 = true),
                ),
            )
        }
        DnsAddressFamily.SYSTEM -> BulkCommandError(
            commandName = name,
            command = cmd,
            errorMessage = ERROR_UNKNOWN,
            isProxyfied = isProxyfied,
            executedAtMs = executedAtMs,
            durationMs = durationMs,
        )
    }

    private suspend fun executeNtp(
        name: String,
        cmd: String,
        timeoutMs: Long?,
        networkType: String = "Unknown",
    ): BulkCommandResult {
        return withContext(Dispatchers.IO) {
            val startedAt = System.currentTimeMillis()
            val parsed = when (val p = parseNtpCommand(cmd)) {
                is NtpCommandParseResult.Error ->
                    return@withContext BulkCommandError(
                        commandName = name,
                        command = cmd,
                        errorMessage = p.message,
                        isIpv6 = p.isIpv6,
                        isForcedIpv4 = p.isForcedIpv4,
                        executedAtMs = startedAt,
                        durationMs = 0L,
                        telemetry = BulkCommandTelemetry(
                            tool = "ntp",
                            port = "123",
                            protocol = BulkProtocol.UDP,
                            networkType = networkType,
                            errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                            returnedSummary = p.message,
                            toolParameters = extractRawFlags(cmd.split(Regex("\\s+"))),
                            invokedCommand = cmd,
                            appliedGlobalParams = buildGlobalParamsList(isIpv6 = p.isIpv6, isForcedIpv4 = p.isForcedIpv4),
                        ),
                    )
                is NtpCommandParseResult.Success -> p
            }
            val addressFamily = parsed.addressFamily
            val hasIpv6 = parsed.isIpv6
            val forcedIpv4 = DnsResolutionHelper.isEffectiveForcedIpv4(parsed.server, addressFamily)
            val toolParams = extractToolParametersExcludingHost(cmd, parsed.server)
            try {
                checkDeviceAddressFamily(
                    name = name,
                    cmd = cmd,
                    addressFamily = addressFamily,
                    tool = "ntp",
                    hostname = parsed.server,
                    port = parsed.port.toString(),
                    protocol = BulkProtocol.UDP,
                    networkType = networkType,
                    toolParameters = toolParams,
                    executedAtMs = startedAt,
                )?.let { return@withContext it }

                val t0 = System.currentTimeMillis()
                val scopedResolver = scopedHostResolver(parsed.dnsServerSpec, timeoutMs)
                val activeDns = scopedResolver.safeActiveDnsServer()
                val literalAddr = DnsResolutionHelper.parseLiteralAddress(parsed.server)
                val inheritedDns = if (parsed.dnsServerSpec == null && literalAddr == null) activeDns else null
                val globalParams = buildGlobalParamsList(
                    isIpv6 = hasIpv6,
                    isForcedIpv4 = forcedIpv4,
                    inheritedDns = inheritedDns,
                )
                val repo = if (ntpRepo != null && parsed.dnsServerSpec == null && bulkDnsServer == null) {
                    ntpRepo
                } else {
                    NtpRepository(scopedResolver)
                }
                val result = when (addressFamily) {
                    DnsAddressFamily.IPV6_ONLY -> repo.query(parsed.server, parsed.port, true)
                    DnsAddressFamily.IPV4_ONLY -> repo.query(parsed.server, parsed.port, DnsAddressFamily.IPV4_ONLY)
                    DnsAddressFamily.SYSTEM -> repo.query(parsed.server, parsed.port, false)
                }
                val duration = (System.currentTimeMillis() - t0).coerceAtLeast(0L)

                val lines = buildList {
                    add("[${timestampFmt.format(LocalDateTime.now())}] $cmd")
                    when (result) {
                        is NtpResult.Success -> {
                            add("[${timestampFmt.format(LocalDateTime.now())}] Status: SUCCESS (${duration}ms)")
                            result.resolvedIp?.takeIf { it.isNotBlank() }?.let { add("  Resolved IP:  $it") }
                            add("  Server Time:  ${result.serverTime}")
                            add("  Clock Offset: ${result.offsetMs} ms")
                            add("  Round-Trip:   ${result.delayMs} ms")
                        }
                        is NtpResult.DnsFailure ->
                            when {
                                result.detail != null ->
                                    add("[${timestampFmt.format(LocalDateTime.now())}] Status: DNS FAILURE - ${result.detail} (${duration}ms)")
                                result.noAaaaRecord ->
                                    add("[${timestampFmt.format(LocalDateTime.now())}] Status: DNS FAILURE (AAAA) - No AAAA record found for \"${result.host}\" (${duration}ms)")
                                result.noARecord ->
                                    add("[${timestampFmt.format(LocalDateTime.now())}] Status: DNS FAILURE (A) - No A record found for \"${result.host}\" (${duration}ms)")
                                else ->
                                    add("[${timestampFmt.format(LocalDateTime.now())}] Status: DNS FAILURE - ${result.host} (${duration}ms)")
                            }
                        is NtpResult.Timeout ->
                            add("[${timestampFmt.format(LocalDateTime.now())}] Status: TIMEOUT - ${result.host} (${duration}ms)")
                        is NtpResult.NoNetwork ->
                            add("[${timestampFmt.format(LocalDateTime.now())}] Status: NO NETWORK (${duration}ms)")
                        is NtpResult.Error ->
                            add("[${timestampFmt.format(LocalDateTime.now())}] Status: ERROR - ${result.message} (${duration}ms)")
                    }
                }

                when (result) {
                    is NtpResult.Success -> BulkCommandSuccess(
                        commandName = name,
                        command = cmd,
                        outputLines = lines,
                        durationMs = duration,
                        isIpv6 = hasIpv6,
                        isForcedIpv4 = forcedIpv4,
                        executedAtMs = startedAt,
                        telemetry = BulkCommandTelemetry(
                            tool = "ntp",
                            hostname = parsed.server,
                            resolvedIp = result.resolvedIp.orEmpty(),
                            port = parsed.port.toString(),
                            protocol = BulkProtocol.UDP,
                            networkType = networkType,
                            errorStates = emptyList(),
                            returnedSummary = "offset=${result.offsetMs}ms rtt=${result.delayMs}ms",
                            toolParameters = toolParams,
                            invokedCommand = cmd,
                            appliedGlobalParams = globalParams,
                        ),
                    )
                    is NtpResult.DnsFailure -> {
                        val errState = classifyDnsMessageError(result.detail, result.noAaaaRecord, result.noARecord)
                        val errMsg = lines.lastOrNull() ?: ERROR_UNKNOWN
                        BulkCommandError(
                            commandName = name,
                            command = cmd,
                            errorMessage = errMsg,
                            isIpv6 = hasIpv6,
                            isForcedIpv4 = forcedIpv4,
                            executedAtMs = startedAt,
                            durationMs = duration,
                            telemetry = BulkCommandTelemetry(
                                tool = "ntp",
                                hostname = parsed.server,
                                port = parsed.port.toString(),
                                protocol = BulkProtocol.UDP,
                                networkType = networkType,
                                errorStates = listOf(errState.name),
                                returnedSummary = result.detail ?: errMsg,
                                toolParameters = toolParams,
                                invokedCommand = cmd,
                                appliedGlobalParams = globalParams,
                            ),
                        )
                    }
                    is NtpResult.Timeout -> BulkCommandError(
                        commandName = name,
                        command = cmd,
                        errorMessage = lines.lastOrNull() ?: "TIMEOUT",
                        isIpv6 = hasIpv6,
                        isForcedIpv4 = forcedIpv4,
                        executedAtMs = startedAt,
                        durationMs = duration,
                        telemetry = BulkCommandTelemetry(
                            tool = "ntp",
                            hostname = parsed.server,
                            port = parsed.port.toString(),
                            protocol = BulkProtocol.UDP,
                            networkType = networkType,
                            errorStates = listOf(BulkErrorState.READ_TIMEOUT.name),
                            returnedSummary = "TIMEOUT - ${result.host}",
                            toolParameters = toolParams,
                            invokedCommand = cmd,
                            appliedGlobalParams = globalParams,
                        ),
                    )
                    is NtpResult.NoNetwork -> BulkCommandError(
                        commandName = name,
                        command = cmd,
                        errorMessage = lines.lastOrNull() ?: "NO NETWORK",
                        isIpv6 = hasIpv6,
                        isForcedIpv4 = forcedIpv4,
                        executedAtMs = startedAt,
                        durationMs = duration,
                        telemetry = BulkCommandTelemetry(
                            tool = "ntp",
                            hostname = parsed.server,
                            port = parsed.port.toString(),
                            protocol = BulkProtocol.UDP,
                            networkType = networkType,
                            errorStates = listOf(BulkErrorState.NO_NETWORK.name),
                            returnedSummary = "NO NETWORK",
                            toolParameters = toolParams,
                            invokedCommand = cmd,
                            appliedGlobalParams = globalParams,
                        ),
                    )
                    is NtpResult.Error -> {
                        val errState = classifyGenericNetworkError(result.message)
                        BulkCommandError(
                            commandName = name,
                            command = cmd,
                            errorMessage = lines.lastOrNull() ?: result.message,
                            isIpv6 = hasIpv6,
                            isForcedIpv4 = forcedIpv4,
                            executedAtMs = startedAt,
                            durationMs = duration,
                            telemetry = BulkCommandTelemetry(
                                tool = "ntp",
                                hostname = parsed.server,
                                port = parsed.port.toString(),
                                protocol = BulkProtocol.UDP,
                                networkType = networkType,
                                errorStates = listOf(errState.name),
                                returnedSummary = result.message,
                                toolParameters = toolParams,
                                invokedCommand = cmd,
                                appliedGlobalParams = globalParams,
                            ),
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val errMsg = e.message ?: ERROR_UNKNOWN
                BulkCommandError(
                    commandName = name,
                    command = cmd,
                    errorMessage = errMsg,
                    isIpv6 = hasIpv6,
                    isForcedIpv4 = forcedIpv4,
                    executedAtMs = startedAt,
                    durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
                    telemetry = BulkCommandTelemetry(
                        tool = "ntp",
                        hostname = parsed.server,
                        port = parsed.port.toString(),
                        protocol = BulkProtocol.UDP,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.EXECUTION_ERROR.name),
                        returnedSummary = errMsg,
                        toolParameters = toolParams,
                        invokedCommand = cmd,
                        appliedGlobalParams = buildGlobalParamsList(isIpv6 = hasIpv6, isForcedIpv4 = forcedIpv4),
                    ),
                )
            }
        }
    }

    // ── port-scan (formerly nmap) ───────────────────────────────────────

    private suspend fun executePortScan(
        name: String,
        cmd: String,
        timeoutMs: Long?,
        networkType: String = "Unknown",
    ): BulkCommandResult {
        return withContext(Dispatchers.IO) {
            val startedAt = System.currentTimeMillis()
            val parsed = when (val p = parsePortScanCommand(cmd)) {
                is PortScanCommandParseResult.Error ->
                    return@withContext BulkCommandError(
                        commandName = name,
                        command = cmd,
                        errorMessage = p.message,
                        isIpv6 = p.isIpv6,
                        isForcedIpv4 = p.isForcedIpv4,
                        executedAtMs = startedAt,
                        durationMs = 0L,
                        telemetry = BulkCommandTelemetry(
                            tool = "port-scan",
                            protocol = BulkProtocol.TCP,
                            networkType = networkType,
                            errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                            returnedSummary = p.message,
                            toolParameters = extractRawFlags(cmd.split(Regex("\\s+"))),
                            invokedCommand = cmd,
                            appliedGlobalParams = buildGlobalParamsList(isIpv6 = p.isIpv6, isForcedIpv4 = p.isForcedIpv4),
                        ),
                    )
                is PortScanCommandParseResult.Success -> p
            }
            val addressFamily = parsed.addressFamily
            val hasIpv6 = parsed.isIpv6
            val host = parsed.host
            val forcedIpv4 = DnsResolutionHelper.isEffectiveForcedIpv4(host, addressFamily)
            val ports = parsed.ports
            val protocol = parsed.protocol
            val bulkProtocol = if (protocol == PortScannerProtocol.UDP) BulkProtocol.UDP else BulkProtocol.TCP
            val connectTimeout = parsed.connectTimeoutMs
            val toolParams = extractToolParametersExcludingHost(cmd, host)
            try {
                checkDeviceAddressFamily(
                    name = name,
                    cmd = cmd,
                    addressFamily = addressFamily,
                    tool = "port-scan",
                    hostname = host,
                    port = parsed.canonicalPortsSpec,
                    protocol = bulkProtocol,
                    networkType = networkType,
                    toolParameters = toolParams,
                    executedAtMs = startedAt,
                )?.let { return@withContext it }

                val t0 = System.currentTimeMillis()
                val scopedResolver = scopedHostResolver(parsed.dnsServerSpec, timeoutMs)
                val activeDns = scopedResolver.safeActiveDnsServer()
                val literalAddr = DnsResolutionHelper.parseLiteralAddress(host)
                val inheritedDns = if (parsed.dnsServerSpec == null && literalAddr == null) activeDns else null
                val globalParams = buildGlobalParamsList(
                    isIpv6 = hasIpv6,
                    isForcedIpv4 = forcedIpv4,
                    inheritedDns = inheritedDns,
                )

                // Resolve host before scanning (explicitly AAAA-only when --ipv6, A-only when --ipv4)
                val resolvedAddr = try {
                    scopedResolver.resolve(host, addressFamily)
                } catch (e: NoIpv4NetworkException) {
                    return@withContext deviceAddressFamilyMissingError(
                        name = name,
                        cmd = cmd,
                        addressFamily = DnsAddressFamily.IPV4_ONLY,
                        tool = "port-scan",
                        hostname = host,
                        port = parsed.canonicalPortsSpec,
                        protocol = bulkProtocol,
                        networkType = networkType,
                        toolParameters = toolParams,
                        executedAtMs = startedAt,
                        durationMs = (System.currentTimeMillis() - t0).coerceAtLeast(0L),
                    )
                } catch (e: NoIpv6NetworkException) {
                    return@withContext deviceAddressFamilyMissingError(
                        name = name,
                        cmd = cmd,
                        addressFamily = DnsAddressFamily.IPV6_ONLY,
                        tool = "port-scan",
                        hostname = host,
                        port = parsed.canonicalPortsSpec,
                        protocol = bulkProtocol,
                        networkType = networkType,
                        toolParameters = toolParams,
                        executedAtMs = startedAt,
                        durationMs = (System.currentTimeMillis() - t0).coerceAtLeast(0L),
                    )
                } catch (e: UnknownHostException) {
                    val errState = classifyUnknownHostException(e)
                    val errMsg = e.message ?: ERROR_UNKNOWN_HOST
                    return@withContext BulkCommandError(
                        commandName = name,
                        command = cmd,
                        errorMessage = errMsg,
                        isIpv6 = hasIpv6,
                        isForcedIpv4 = forcedIpv4,
                        executedAtMs = startedAt,
                        durationMs = (System.currentTimeMillis() - t0).coerceAtLeast(0L),
                        telemetry = BulkCommandTelemetry(
                            tool = "port-scan",
                            hostname = host,
                            port = parsed.canonicalPortsSpec,
                            protocol = bulkProtocol,
                            networkType = networkType,
                            errorStates = listOf(errState.name),
                            returnedSummary = errMsg,
                            toolParameters = toolParams,
                            invokedCommand = cmd,
                            appliedGlobalParams = globalParams,
                        ),
                    )
                }

                val openPorts = mutableListOf<Int>()
                val mutex = Mutex()

                // Limit concurrency to prevent OutOfMemory and Too Many Open Files errors
                val concurrencyLimit = 50
                val chunks = ports.chunked(concurrencyLimit)

                for (chunk in chunks) {
                    ensureActive()
                    val deferreds = chunk.map { port ->
                        async {
                            val isOpen = if (protocol == PortScannerProtocol.TCP) {
                                val socket = Socket()
                                try {
                                    socket.connect(InetSocketAddress(resolvedAddr, port), connectTimeout)
                                    true
                                } catch (_: Exception) {
                                    false
                                } finally {
                                    runCatching { socket.close() }
                                }
                            } else {
                                var ds: DatagramSocket? = null
                                try {
                                    ds = DatagramSocket().apply { soTimeout = connectTimeout }
                                    val buf = ByteArray(0)
                                    ds.send(DatagramPacket(buf, buf.size, resolvedAddr, port))
                                    val recvBuf = ByteArray(1024)
                                    ds.receive(DatagramPacket(recvBuf, recvBuf.size))
                                    true
                                } catch (_: Exception) {
                                    false
                                } finally {
                                    runCatching { ds?.close() }
                                }
                            }

                            mutex.withLock {
                                if (isOpen) {
                                    openPorts.add(port)
                                }
                            }
                        }
                    }
                    deferreds.awaitAll()
                }
                openPorts.sort()

                val duration = (System.currentTimeMillis() - t0).coerceAtLeast(0L)
                val lines = buildList {
                    add("[${timestampFmt.format(LocalDateTime.now())}] $cmd")
                    if (openPorts.isEmpty()) {
                        add("[${timestampFmt.format(LocalDateTime.now())}] Status: CLOSED (${duration}ms)")
                        add("  No open ports found.")
                    } else {
                        add("[${timestampFmt.format(LocalDateTime.now())}] Status: SUCCESS (${duration}ms)")
                        add("  Open ports: ${openPorts.joinToString(", ")}")
                    }
                }
                val resolvedIp = resolvedAddr.hostAddress.orEmpty()
                if (openPorts.isEmpty()) {
                    BulkCommandClosed(
                        commandName = name,
                        command = cmd,
                        outputLines = lines,
                        durationMs = duration,
                        isIpv6 = hasIpv6,
                        isForcedIpv4 = forcedIpv4,
                        executedAtMs = startedAt,
                        telemetry = BulkCommandTelemetry(
                            tool = "port-scan",
                            hostname = host,
                            resolvedIp = resolvedIp,
                            port = parsed.canonicalPortsSpec,
                            protocol = bulkProtocol,
                            networkType = networkType,
                            errorStates = listOf(BulkErrorState.ALL_PORTS_CLOSED.name),
                            returnedSummary = "No open ports (${parsed.canonicalPortsSpec})",
                            toolParameters = toolParams,
                            invokedCommand = cmd,
                            appliedGlobalParams = globalParams,
                        ),
                    )
                } else {
                    BulkCommandSuccess(
                        commandName = name,
                        command = cmd,
                        outputLines = lines,
                        durationMs = duration,
                        isIpv6 = hasIpv6,
                        isForcedIpv4 = forcedIpv4,
                        executedAtMs = startedAt,
                        telemetry = BulkCommandTelemetry(
                            tool = "port-scan",
                            hostname = host,
                            resolvedIp = resolvedIp,
                            port = parsed.canonicalPortsSpec,
                            protocol = bulkProtocol,
                            networkType = networkType,
                            errorStates = emptyList(),
                            returnedSummary = "Open ports: ${openPorts.joinToString(", ")}",
                            toolParameters = toolParams,
                            invokedCommand = cmd,
                            appliedGlobalParams = globalParams,
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val errMsg = e.message ?: ERROR_UNKNOWN
                BulkCommandError(
                    commandName = name,
                    command = cmd,
                    errorMessage = errMsg,
                    isIpv6 = hasIpv6,
                    isForcedIpv4 = forcedIpv4,
                    executedAtMs = startedAt,
                    durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
                    telemetry = BulkCommandTelemetry(
                        tool = "port-scan",
                        hostname = host,
                        port = parsed.canonicalPortsSpec,
                        protocol = bulkProtocol,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.EXECUTION_ERROR.name),
                        returnedSummary = errMsg,
                        toolParameters = toolParams,
                        invokedCommand = cmd,
                        appliedGlobalParams = buildGlobalParamsList(isIpv6 = hasIpv6, isForcedIpv4 = forcedIpv4),
                    ),
                )
            }
        }
    }

    // ── checkcert ────────────────────────────────────────────────────────

    private suspend fun executeCheckcert(
        name: String,
        cmd: String,
        timeoutMs: Long?,
        networkType: String = "Unknown",
    ): BulkCommandResult {
        return withContext(Dispatchers.IO) {
            val startedAt = System.currentTimeMillis()
            val rawParts = cmd.split(Regex("\\s+")).filter { it.isNotEmpty() }
            val dnsParsed = when (val d = extractDnsServerFlag(rawParts)) {
                is DnsServerFlagParseResult.Success -> d
                is DnsServerFlagParseResult.Error -> return@withContext BulkCommandError(
                    commandName = name,
                    command = cmd,
                    errorMessage = d.message,
                    isProxyfied = bulkProxyResolver != null,
                    executedAtMs = startedAt,
                    durationMs = 0L,
                    telemetry = BulkCommandTelemetry(
                        tool = "checkcert",
                        port = "443",
                        protocol = BulkProtocol.TLS,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                        returnedSummary = d.message,
                        toolParameters = extractRawFlags(rawParts),
                        invokedCommand = cmd,
                    ),
                )
            }
            val (addressFamily, parts) = extractAddressFamilyFlags(dnsParsed.cleanParts)
            if (addressFamily == null) {
                return@withContext BulkCommandError(
                    commandName = name,
                    command = cmd,
                    errorMessage = ERROR_CONFLICTING_IP_FAMILY,
                    executedAtMs = startedAt,
                    durationMs = 0L,
                    telemetry = BulkCommandTelemetry(
                        tool = "checkcert",
                        port = "443",
                        protocol = BulkProtocol.TLS,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                        returnedSummary = ERROR_CONFLICTING_IP_FAMILY,
                        toolParameters = extractRawFlags(rawParts),
                        invokedCommand = cmd,
                    ),
                )
            }
            val hasIpv6 = addressFamily == DnsAddressFamily.IPV6_ONLY
            var forcedIpv4 = false
            var host = ""
            var port = 443
            var toolParams = ""
            try {
                // Parse: checkcert [-p port] [-t timeout] [--ipv4|--ipv6] [--dns-server ip[:port]] host
                val portIdx = parts.indexOfFirst { it == "-p" }
                port = if (portIdx >= 0) parts.getOrNull(portIdx + 1)?.toIntOrNull() ?: 443 else 443
                val extractedHost = run {
                    var i = 1
                    val valueFlags = setOf("-p", "-t")
                    while (i < parts.size) {
                        if (parts[i] == "--") {
                            i++
                            break
                        }
                        if (parts[i] in valueFlags && i + 1 < parts.size) i += 2
                        else if (parts[i].startsWith("-")) i++
                        else break
                    }
                    parts.getOrNull(i)
                }
                val validatedHost = if (extractedHost.isNullOrBlank()) {
                    null
                } else {
                    HostValidator.validateTargetHost(extractedHost).getOrElse { err ->
                        val msg = err.message ?: "Invalid host '$extractedHost'"
                        return@withContext BulkCommandError(
                            commandName = name,
                            command = cmd,
                            errorMessage = msg,
                            isProxyfied = bulkProxyResolver != null,
                            isIpv6 = hasIpv6,
                            executedAtMs = startedAt,
                            durationMs = 0L,
                            telemetry = BulkCommandTelemetry(
                                tool = "checkcert",
                                port = port.toString(),
                                protocol = BulkProtocol.TLS,
                                networkType = networkType,
                                errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                                returnedSummary = msg,
                                toolParameters = extractRawFlags(rawParts),
                                invokedCommand = cmd,
                            ),
                        )
                    }
                }
                if (validatedHost == null) {
                    val msg = "Missing target host for checkcert"
                    return@withContext BulkCommandError(
                        commandName = name,
                        command = cmd,
                        errorMessage = msg,
                        isProxyfied = bulkProxyResolver != null,
                        isIpv6 = hasIpv6,
                        executedAtMs = startedAt,
                        durationMs = 0L,
                        telemetry = BulkCommandTelemetry(
                            tool = "checkcert",
                            port = port.toString(),
                            protocol = BulkProtocol.TLS,
                            networkType = networkType,
                            errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                            returnedSummary = msg,
                            toolParameters = extractRawFlags(rawParts),
                            invokedCommand = cmd,
                        ),
                    )
                }
                host = validatedHost
                toolParams = extractToolParametersExcludingHost(cmd, host)
                forcedIpv4 = DnsResolutionHelper.isEffectiveForcedIpv4(host, addressFamily)

                checkDeviceAddressFamily(
                    name = name,
                    cmd = cmd,
                    addressFamily = addressFamily,
                    tool = "checkcert",
                    hostname = host,
                    port = port.toString(),
                    protocol = BulkProtocol.TLS,
                    networkType = networkType,
                    toolParameters = toolParams,
                    executedAtMs = startedAt,
                    isProxyfied = bulkProxyResolver != null,
                )?.let { return@withContext it }

                val t0 = System.currentTimeMillis()
                val scopedResolver = scopedHostResolver(dnsParsed.spec, timeoutMs)
                val activeDns = scopedResolver.safeActiveDnsServer()
                val literalAddr = DnsResolutionHelper.parseLiteralAddress(host)
                val effectiveProxy = scopedProxyResolver(dnsParsed.spec, scopedResolver)
                val repo = if (certRepo != null && dnsParsed.spec == null && bulkDnsServer == null && effectiveProxy == null) {
                    certRepo
                } else {
                    HttpsCertRepository(proxyResolver = effectiveProxy, hostResolver = scopedResolver)
                }
                val result = repo.fetchCertificate(host, port, addressFamily)
                val duration = (System.currentTimeMillis() - t0).coerceAtLeast(0L)

                val isProxyfied = (bulkProxyResolver != null) || result.isProxyfied
                val inheritedDns = if (dnsParsed.spec == null && literalAddr == null && !isProxyfied) activeDns else null
                val globalParams = buildGlobalParamsList(
                    isIpv6 = hasIpv6,
                    isForcedIpv4 = forcedIpv4,
                    inheritedDns = inheritedDns,
                    isProxyfied = isProxyfied,
                    proxyTarget = result.proxyTarget,
                    logProxy = bulkLogProxy && isProxyfied,
                )

                val lines = mutableListOf<String>()
                var warningResult: BulkCommandWarning? = null
                var resolvedIp = if (isProxyfied) "via-proxy" else ""
                var errorStates: List<String> = emptyList()
                var returnedSummary = ""

                lines.add("[${timestampFmt.format(LocalDateTime.now())}] $cmd")
                when (result) {
                    is HttpsCertResult.Success -> {
                        val info = result.info
                        resolvedIp = info.resolvedIp?.takeIf { it.isNotBlank() } ?: resolvedIp
                        val isExpiringSoon = info.validityStatus == CertValidityStatus.EXPIRING_SOON ||
                            info.daysUntilExpiry in 0..30
                        if (isExpiringSoon) {
                            lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: WARNING - EXPIRING SOON (${info.daysUntilExpiry}d left) (${duration}ms)")
                            errorStates = listOf(BulkErrorState.CERT_EXPIRING_SOON.name)
                            returnedSummary = "CN=${info.subject.cn ?: "(none)"} expiring soon (${info.daysUntilExpiry}d)"
                        } else {
                            lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: SUCCESS (${duration}ms)")
                            returnedSummary = "CN=${info.subject.cn ?: "(none)"} valid (${info.daysUntilExpiry}d)"
                        }
                        if (resolvedIp.isNotBlank()) lines.add("  Resolved IP: $resolvedIp")
                        lines.add("  Subject: CN=${info.subject.cn}")
                        lines.add("  Issuer: CN=${info.issuer.cn}")
                        lines.add("  Valid: ${info.notBefore} to ${info.notAfter}")
                        lines.add("  Days until expiry: ${info.daysUntilExpiry}")
                        lines.add("  Serial: ${info.serialNumber}")
                        lines.add("  SHA256: ${info.sha256Fingerprint}")
                        if (isExpiringSoon) {
                            warningResult = BulkCommandWarning(name, cmd, lines, duration)
                        }
                    }
                    is HttpsCertResult.NoNetwork -> {
                        lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: NO NETWORK (${duration}ms)")
                        errorStates = listOf(BulkErrorState.NO_NETWORK.name)
                        returnedSummary = "NO NETWORK"
                    }
                    is HttpsCertResult.HostnameUnresolved -> {
                        when {
                            result.detail != null ->
                                lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: HOST UNRESOLVED - ${result.detail} (${duration}ms)")
                            result.noAaaaRecord ->
                                lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: HOST UNRESOLVED (AAAA) - No AAAA record found for \"${result.host}\" (${duration}ms)")
                            result.noARecord ->
                                lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: HOST UNRESOLVED (A) - No A record found for \"${result.host}\" (${duration}ms)")
                            else ->
                                lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: HOST UNRESOLVED - ${result.host} (${duration}ms)")
                        }
                        errorStates = listOf(classifyDnsMessageError(result.detail, result.noAaaaRecord, result.noARecord).name)
                        returnedSummary = result.detail ?: "Host unresolved: ${result.host}"
                    }
                    is HttpsCertResult.Timeout -> {
                        lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: TIMEOUT - ${result.host} (${duration}ms)")
                        errorStates = listOf(BulkErrorState.CONNECT_TIMEOUT.name)
                        returnedSummary = "TIMEOUT - ${result.host}"
                    }
                    is HttpsCertResult.CertExpired -> {
                        lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: CERT EXPIRED (${duration}ms)")
                        result.chain.firstOrNull()?.let { leaf ->
                            resolvedIp = leaf.resolvedIp?.takeIf { it.isNotBlank() } ?: resolvedIp
                            if (resolvedIp.isNotBlank()) lines.add("  Resolved IP: $resolvedIp")
                            lines.add("  Subject: CN=${leaf.subject.cn}")
                            lines.add("  Expired: ${leaf.notAfter}")
                            lines.add("  Days until expiry: ${leaf.daysUntilExpiry}")
                        }
                        errorStates = listOf(BulkErrorState.CERT_EXPIRED.name)
                        returnedSummary = result.reason.ifBlank { "Certificate expired" }
                        warningResult = BulkCommandWarning(name, cmd, lines, duration)
                    }
                    is HttpsCertResult.UntrustedChain -> {
                        lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: UNTRUSTED - ${result.reason} (${duration}ms)")
                        result.chain.firstOrNull()?.resolvedIp?.takeIf { it.isNotBlank() }?.let { ip ->
                            resolvedIp = ip
                            lines.add("  Resolved IP: $resolvedIp")
                        }
                        result.chain.forEachIndexed { index, ci ->
                            val tag = when {
                                index == 0 -> "[Leaf]"
                                index == result.chain.size - 1 -> "[Root]"
                                else -> "[Intermediate $index]"
                            }
                            lines.add("         $tag Subject: CN=${ci.subject.cn ?: "(none)"}")
                            lines.add("          Issuer:  CN=${ci.issuer.cn ?: "(none)"}")
                            lines.add("          Valid:          ${ci.notBefore} to ${ci.notAfter}")
                            lines.add("          SHA256:         ${ci.sha256Fingerprint}")
                            if (index < result.chain.size - 1) lines.add("               ---")
                        }
                        val leaf = result.chain.firstOrNull()
                        leaf?.let { lines.add("  Days until expiry: ${it.daysUntilExpiry}") }
                        errorStates = buildList {
                            add(BulkErrorState.CERT_UNTRUSTED.name)
                            if (leaf != null && (leaf.validityStatus == CertValidityStatus.EXPIRED || leaf.daysUntilExpiry < 0)) {
                                add(BulkErrorState.CERT_EXPIRED.name)
                            } else if (leaf != null && (leaf.validityStatus == CertValidityStatus.EXPIRING_SOON || leaf.daysUntilExpiry in 0..30)) {
                                add(BulkErrorState.CERT_EXPIRING_SOON.name)
                            }
                        }
                        returnedSummary = "UNTRUSTED: ${result.reason}"
                        warningResult = BulkCommandWarning(name, cmd, lines, duration)
                    }
                    is HttpsCertResult.Error -> {
                        lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: ERROR - ${result.message} (${duration}ms)")
                        errorStates = listOf(classifyTlsOrNetworkError(result.message).name)
                        returnedSummary = result.message
                    }
                    is HttpsCertResult.ProxyError -> {
                        lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: PROXY ERROR - ${result.reason} (${duration}ms)")
                        errorStates = listOf(BulkErrorState.PROXY_PAC_ERROR.name)
                        returnedSummary = "PROXY ERROR: ${result.reason}"
                    }
                    is HttpsCertResult.NoIpv6Network -> {
                        lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: ERROR - ${result.message} (${duration}ms)")
                        errorStates = listOf(BulkErrorState.NO_IPV6_NETWORK.name)
                        returnedSummary = result.message
                    }
                    is HttpsCertResult.NoIpv4Network -> {
                        lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: ERROR - ${result.message} (${duration}ms)")
                        errorStates = listOf(BulkErrorState.NO_IPV4_NETWORK.name)
                        returnedSummary = result.message
                    }
                }

                val telemetry = BulkCommandTelemetry(
                    tool = "checkcert",
                    hostname = host,
                    resolvedIp = resolvedIp,
                    port = port.toString(),
                    protocol = BulkProtocol.TLS,
                    networkType = networkType,
                    errorStates = errorStates,
                    returnedSummary = returnedSummary,
                    toolParameters = toolParams,
                    invokedCommand = cmd,
                    appliedGlobalParams = globalParams,
                )

                when {
                    warningResult != null -> warningResult.copy(
                        isProxyfied = isProxyfied,
                        isIpv6 = hasIpv6,
                        isForcedIpv4 = forcedIpv4,
                        executedAtMs = startedAt,
                        telemetry = telemetry,
                    )
                    result is HttpsCertResult.Success -> BulkCommandSuccess(
                        commandName = name,
                        command = cmd,
                        outputLines = lines,
                        durationMs = duration,
                        isProxyfied = isProxyfied,
                        isIpv6 = hasIpv6,
                        isForcedIpv4 = forcedIpv4,
                        executedAtMs = startedAt,
                        telemetry = telemetry,
                    )
                    else -> BulkCommandError(
                        commandName = name,
                        command = cmd,
                        errorMessage = lines.lastOrNull() ?: ERROR_UNKNOWN,
                        isProxyfied = isProxyfied,
                        isIpv6 = hasIpv6,
                        isForcedIpv4 = forcedIpv4,
                        executedAtMs = startedAt,
                        durationMs = duration,
                        telemetry = telemetry,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val errMsg = e.message ?: ERROR_UNKNOWN
                BulkCommandError(
                    commandName = name,
                    command = cmd,
                    errorMessage = errMsg,
                    isProxyfied = bulkProxyResolver != null,
                    isIpv6 = hasIpv6,
                    isForcedIpv4 = forcedIpv4,
                    executedAtMs = startedAt,
                    durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
                    telemetry = BulkCommandTelemetry(
                        tool = "checkcert",
                        hostname = host,
                        port = port.toString(),
                        protocol = BulkProtocol.TLS,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.EXECUTION_ERROR.name),
                        returnedSummary = errMsg,
                        toolParameters = toolParams,
                        invokedCommand = cmd,
                        appliedGlobalParams = buildGlobalParamsList(isIpv6 = hasIpv6, isForcedIpv4 = forcedIpv4),
                    ),
                )
            }
        }
    }

    // ── curl ────────────────────────────────────────────────────────────

    private suspend fun executeCurl(
        name: String,
        cmd: String,
        timeoutMs: Long?,
        networkType: String = "Unknown",
    ): BulkCommandResult {
        val startedAt = System.currentTimeMillis()
        val displayCmd = SensitiveHeaderHelper.maskCurlCommand(cmd)
        val defaultMaxSec = ((timeoutMs ?: 30_000L) / 1000L).toInt().coerceAtLeast(1)
        val parsed = when (val p = BulkCurlCommandParser.parse(cmd, defaultMaxSec)) {
            is BulkCurlParseResult.Error ->
                return BulkCommandError(
                    commandName = name,
                    command = displayCmd,
                    errorMessage = p.message,
                    isProxyfied = bulkProxyResolver != null,
                    executedAtMs = startedAt,
                    durationMs = 0L,
                    telemetry = BulkCommandTelemetry(
                        tool = "curl",
                        protocol = BulkProtocol.HTTPS,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                        returnedSummary = p.message,
                        toolParameters = extractToolParametersForCurl(displayCmd),
                        invokedCommand = displayCmd,
                    ),
                )
            is BulkCurlParseResult.Success -> p
        }

        val request = parsed.request
        val effectivePort = request.port ?: if (request.https) 443 else 80
        val effectiveProtocol = if (request.https) BulkProtocol.HTTPS else BulkProtocol.HTTP
        val toolParams = extractToolParametersForCurl(displayCmd, request.path)
        val fallbackForcedIpv4 = DnsResolutionHelper.isEffectiveForcedIpv4(request.host, request.effectiveDnsFamily)
        return withContext(Dispatchers.IO) {
            try {
                checkDeviceAddressFamily(
                    name = name,
                    cmd = displayCmd,
                    addressFamily = request.effectiveDnsFamily,
                    tool = "curl",
                    hostname = request.host,
                    port = effectivePort.toString(),
                    protocol = effectiveProtocol,
                    networkType = networkType,
                    toolParameters = toolParams,
                    executedAtMs = startedAt,
                    isProxyfied = bulkProxyResolver != null,
                )?.let { return@withContext it }

                val cmdFlagSpec = request.dnsServer?.let { DnsServerSpec.parse(it, DnsServerSource.COMMAND_FLAG) }
                val scopedResolver = scopedHostResolver(cmdFlagSpec, timeoutMs)
                val activeDns = scopedResolver.safeActiveDnsServer()
                val literalAddr = DnsResolutionHelper.parseLiteralAddress(request.host)
                val effectiveProxy = scopedProxyResolver(cmdFlagSpec, scopedResolver)
                val repo = if (curlRepo != null && cmdFlagSpec == null && bulkDnsServer == null && effectiveProxy == null) {
                    curlRepo
                } else {
                    CurlRepository(proxyResolver = effectiveProxy, hostResolver = scopedResolver, defaultUserAgent = bulkUserAgent)
                }

                val result = repo.execute(request)
                val isProxyfied = if (request.resolveRules.isNotEmpty()) {
                    result.proxyUsed
                } else {
                    (bulkProxyResolver != null) || result.proxyUsed
                }
                val proxyBypassed = result.proxyBypassedByResolve ||
                    (bulkProxyResolver != null && request.resolveRules.isNotEmpty() && !result.proxyUsed)
                val isIpv6 = if (request.resolveRules.isNotEmpty()) {
                    result.isIpv6
                } else {
                    request.forceIpv6
                }
                val isForcedIpv4 = if (request.resolveRules.isNotEmpty()) {
                    result.isForcedIpv4
                } else {
                    fallbackForcedIpv4
                }
                val inheritedDns = if (
                    cmdFlagSpec == null &&
                    literalAddr == null &&
                    !isProxyfied &&
                    request.resolveRules.isEmpty()
                ) {
                    activeDns
                } else {
                    null
                }
                val globalParams = buildGlobalParamsList(
                    isIpv6 = isIpv6,
                    isForcedIpv4 = isForcedIpv4,
                    inheritedDns = inheritedDns,
                    isProxyfied = isProxyfied,
                    proxyTarget = result.proxyTarget,
                    proxyBypassedByResolve = proxyBypassed,
                    logProxy = bulkLogProxy && (isProxyfied || bulkProxyResolver != null),
                )
                val resolvedIp = result.resolvedIp
                    ?: result.resolveOverrideIp
                    ?: if (isProxyfied) "via-proxy" else ""
                val formattedLines = BulkCurlCommandParser.formatLinesForBulk(result)

                if (result.curlExitCode != 0) {
                    val errText = if (formattedLines.isNotEmpty()) {
                        formattedLines.joinToString("\n")
                    } else {
                        "curl (${result.curlExitCode}) failed"
                    }
                    val firstErrorLine = result.lines.lastOrNull { it.kind == CurlLineKind.ERROR }?.text
                        ?: formattedLines.lastOrNull()
                        ?: errText
                    return@withContext BulkCommandError(
                        commandName = name,
                        command = displayCmd,
                        errorMessage = errText,
                        isProxyfied = isProxyfied,
                        isIpv6 = isIpv6,
                        isForcedIpv4 = isForcedIpv4,
                        executedAtMs = startedAt,
                        durationMs = result.durationMs,
                        telemetry = BulkCommandTelemetry(
                            tool = "curl",
                            hostname = request.host,
                            resolvedIp = resolvedIp,
                            port = effectivePort.toString(),
                            protocol = effectiveProtocol,
                            networkType = networkType,
                            errorStates = classifyCurlError(result),
                            returnedSummary = firstErrorLine,
                            toolParameters = toolParams,
                            invokedCommand = displayCmd,
                            appliedGlobalParams = globalParams,
                        ),
                    )
                }

                val httpStatus = result.httpStatus ?: 0
                val warningErrorStates = buildList {
                    if (parsed.secureConflictWarning != null) add(BulkErrorState.SCHEME_CONFLICT_HTTP.name)
                    if (result.tlsBypassedWarning) add(BulkErrorState.TLS_BYPASSED_INSECURE.name)
                    if (httpStatus >= 400) add(BulkErrorState.httpCode(httpStatus))
                }
                val hasWarning = warningErrorStates.isNotEmpty()

                val statusText = when {
                    parsed.secureConflictWarning != null -> "WARNING (${result.durationMs}ms)"
                    result.tlsBypassedWarning -> "WARNING - TLS bypassed with -k (${result.durationMs}ms)"
                    httpStatus >= 400 -> "WARNING - HTTP $httpStatus (${result.durationMs}ms)"
                    else -> "SUCCESS - HTTP $httpStatus (${result.durationMs}ms)"
                }

                val lines = buildList {
                    add("[${timestampFmt.format(LocalDateTime.now())}] $displayCmd")
                    add("[${timestampFmt.format(LocalDateTime.now())}] Status: $statusText")
                    parsed.secureConflictWarning?.let { add(it) }
                    if (result.tlsBypassedWarning) {
                        add("Warning: TLS certificate/hostname verification failed and was bypassed with -k")
                    }
                    addAll(formattedLines)
                }

                val summary = buildString {
                    append("HTTP $httpStatus")
                    if (result.tlsBypassedWarning) append(" (TLS bypassed -k)")
                    if (parsed.secureConflictWarning != null) append(" (--secure on http://)")
                }
                val telemetry = BulkCommandTelemetry(
                    tool = "curl",
                    hostname = request.host,
                    resolvedIp = resolvedIp,
                    port = effectivePort.toString(),
                    protocol = effectiveProtocol,
                    networkType = networkType,
                    errorStates = warningErrorStates,
                    returnedSummary = summary,
                    toolParameters = toolParams,
                    invokedCommand = displayCmd,
                    appliedGlobalParams = globalParams,
                )

                if (hasWarning) {
                    BulkCommandWarning(
                        commandName = name,
                        command = displayCmd,
                        outputLines = lines,
                        durationMs = result.durationMs,
                        isProxyfied = isProxyfied,
                        isIpv6 = isIpv6,
                        isForcedIpv4 = isForcedIpv4,
                        executedAtMs = startedAt,
                        telemetry = telemetry,
                    )
                } else {
                    BulkCommandSuccess(
                        commandName = name,
                        command = displayCmd,
                        outputLines = lines,
                        durationMs = result.durationMs,
                        isProxyfied = isProxyfied,
                        isIpv6 = isIpv6,
                        isForcedIpv4 = isForcedIpv4,
                        executedAtMs = startedAt,
                        telemetry = telemetry,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val errMsg = e.message ?: ERROR_UNKNOWN
                BulkCommandError(
                    commandName = name,
                    command = displayCmd,
                    errorMessage = errMsg,
                    isProxyfied = bulkProxyResolver != null,
                    isIpv6 = request.forceIpv6,
                    isForcedIpv4 = fallbackForcedIpv4,
                    executedAtMs = startedAt,
                    durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
                    telemetry = BulkCommandTelemetry(
                        tool = "curl",
                        hostname = request.host,
                        port = effectivePort.toString(),
                        protocol = effectiveProtocol,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.EXECUTION_ERROR.name),
                        returnedSummary = errMsg,
                        toolParameters = toolParams,
                        invokedCommand = displayCmd,
                        appliedGlobalParams = buildGlobalParamsList(
                            isIpv6 = request.forceIpv6,
                            isForcedIpv4 = fallbackForcedIpv4,
                        ),
                    ),
                )
            }
        }
    }

    // ── device-info ─────────────────────────────────────────────────────

    private suspend fun executeDeviceInfo(
        name: String,
        cmd: String,
        networkType: String = "Unknown",
    ): BulkCommandResult {
        return withContext(Dispatchers.IO) {
            val startedAt = System.currentTimeMillis()
            val parts = cmd.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (parts.any { it == "--dns-server" || it.startsWith("--dns-server=") }) {
                val msg = "--dns-server is not supported for 'device-info'"
                return@withContext BulkCommandError(
                    commandName = name,
                    command = cmd,
                    errorMessage = msg,
                    executedAtMs = startedAt,
                    durationMs = 0L,
                    telemetry = BulkCommandTelemetry(
                        tool = "device-info",
                        protocol = BulkProtocol.LOCAL,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                        returnedSummary = msg,
                        toolParameters = extractRawFlags(parts),
                        invokedCommand = cmd,
                    ),
                )
            }
            try {
                val t0 = System.currentTimeMillis()
                val repo = SystemInfoRepository(context)
                val di = repo.getDeviceInfo()
                val activeDnsOverride = bulkDnsServer ?: hostResolver.safeActiveDnsServer()
                val dur = (System.currentTimeMillis() - t0).coerceAtLeast(0L)

                val lines = buildList {
                    add("[${timestampFmt.format(LocalDateTime.now())}] $cmd")
                    add("[${timestampFmt.format(LocalDateTime.now())}] Status: SUCCESS (${dur}ms)")
                    add("  Device Name: ${di.deviceName}")
                    add("  Android Version: ${di.androidVersion}")
                    add("  API Level: ${di.apiLevel}")
                    add("  IPv4: ${di.ipv4Address ?: "N/A"}")
                    add("  IPv6: ${di.ipv6Address ?: "N/A"}")
                    add("  Subnet Mask: ${di.subnetMask ?: "N/A"}")
                    add("  Default Gateway: ${di.defaultGateway ?: "N/A"}")
                    add("  NTP Server: ${di.ntpServer ?: "N/A"}")
                    add("  DNS Servers: ${di.dnsServers?.joinToString(", ") ?: "N/A"}")
                    if (activeDnsOverride != null) {
                        add("  App DNS Override: ${activeDnsOverride.formatTrace()}")
                    }
                    add("  Carrier: ${di.carrierName ?: "N/A"}")
                    add("  Wi-Fi SSID: ${di.wifiSSID ?: "N/A"}")
                    add("  Battery Level: ${di.batteryLevel ?: "N/A"}%")
                    add("  Charging: ${di.isCharging ?: "N/A"}")
                    add("  Battery Health: ${di.batteryHealth ?: "N/A"}")
                    add("  Time Since Reboot: ${di.timeSinceReboot}")
                    if (di.imeiList.isEmpty()) {
                        add("  IMEI: ${di.imeiFallback ?: "N/A"}")
                    } else {
                        di.imeiList.forEachIndexed { index, imei ->
                            add("  IMEI Slot ${index + 1}: $imei")
                        }
                    }
                    add("  Serial: ${di.serialNumber ?: "N/A"}")
                    add("  ICCID: ${di.iccid ?: "N/A"}")
                    add("  Total RAM: ${di.totalRam ?: "N/A"}")
                    add("  Available RAM: ${di.availableRam ?: "N/A"}")
                    add("  Total Storage: ${di.totalStorage ?: "N/A"}")
                    add("  Available Storage: ${di.availableStorage ?: "N/A"}")
                    add("  CPU ABI: ${di.cpuAbi?.joinToString(", ") ?: "N/A"}")
                    add("  Active Network: ${di.activeNetworkType ?: "N/A"}")
                }
                val summary = "${di.deviceName} / Android ${di.androidVersion} (API ${di.apiLevel}) / ${di.activeNetworkType ?: "N/A"}"
                BulkCommandSuccess(
                    commandName = name,
                    command = cmd,
                    outputLines = lines,
                    durationMs = dur,
                    executedAtMs = startedAt,
                    telemetry = BulkCommandTelemetry(
                        tool = "device-info",
                        protocol = BulkProtocol.LOCAL,
                        networkType = networkType,
                        errorStates = emptyList(),
                        returnedSummary = summary,
                        toolParameters = extractRawFlags(parts),
                        invokedCommand = cmd,
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val errMsg = e.message ?: ERROR_UNKNOWN
                BulkCommandError(
                    commandName = name,
                    command = cmd,
                    errorMessage = errMsg,
                    executedAtMs = startedAt,
                    durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
                    telemetry = BulkCommandTelemetry(
                        tool = "device-info",
                        protocol = BulkProtocol.LOCAL,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.EXECUTION_ERROR.name),
                        returnedSummary = errMsg,
                        invokedCommand = cmd,
                    ),
                )
            }
        }
    }

    // ── tracert ─────────────────────────────────────────────────────────

    private suspend fun executeTracert(
        name: String,
        cmd: String,
        timeoutMs: Long?,
        networkType: String = "Unknown",
    ): BulkCommandResult {
        return withContext(Dispatchers.IO) {
            val startedAt = System.currentTimeMillis()
            val parsed = when (val p = parseTracertCommand(cmd)) {
                is TracertCommandParseResult.Error ->
                    return@withContext BulkCommandError(
                        commandName = name,
                        command = cmd,
                        errorMessage = p.message,
                        isIpv6 = p.isIpv6,
                        isForcedIpv4 = p.isForcedIpv4,
                        executedAtMs = startedAt,
                        durationMs = 0L,
                        telemetry = BulkCommandTelemetry(
                            tool = "tracert",
                            protocol = if (p.isIpv6) BulkProtocol.ICMPV6 else BulkProtocol.ICMP,
                            networkType = networkType,
                            errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                            returnedSummary = p.message,
                            toolParameters = extractRawFlags(cmd.split(Regex("\\s+"))),
                            invokedCommand = cmd,
                            appliedGlobalParams = buildGlobalParamsList(isIpv6 = p.isIpv6, isForcedIpv4 = p.isForcedIpv4),
                        ),
                    )
                is TracertCommandParseResult.Success -> p
            }
            val addressFamily = parsed.addressFamily
            val hasIpv6 = parsed.isIpv6
            val maxHops = parsed.maxHops
            val host = parsed.host
            val forcedIpv4 = DnsResolutionHelper.isEffectiveForcedIpv4(host, addressFamily)
            val toolParams = extractToolParametersExcludingHost(cmd, host)
            val baseProtocol = if (hasIpv6) BulkProtocol.ICMPV6 else BulkProtocol.ICMP
            try {
                checkDeviceAddressFamily(
                    name = name,
                    cmd = cmd,
                    addressFamily = addressFamily,
                    tool = "tracert",
                    hostname = host,
                    port = "",
                    protocol = baseProtocol,
                    networkType = networkType,
                    toolParameters = toolParams,
                    executedAtMs = startedAt,
                )?.let { return@withContext it }

                val t0 = System.currentTimeMillis()
                val scopedResolver = scopedHostResolver(parsed.dnsServerSpec, timeoutMs)
                val activeDns = scopedResolver.safeActiveDnsServer()
                val literalAddr = DnsResolutionHelper.parseLiteralAddress(host)
                val inheritedDns = if (parsed.dnsServerSpec == null && literalAddr == null) activeDns else null
                val globalParams = buildGlobalParamsList(
                    isIpv6 = hasIpv6,
                    isForcedIpv4 = forcedIpv4,
                    inheritedDns = inheritedDns,
                )

                val resolvedTarget = if (addressFamily != DnsAddressFamily.SYSTEM || literalAddr != null || activeDns != null) {
                    try {
                        scopedResolver.resolve(host, addressFamily)
                    } catch (e: NoIpv4NetworkException) {
                        return@withContext deviceAddressFamilyMissingError(
                            name = name,
                            cmd = cmd,
                            addressFamily = DnsAddressFamily.IPV4_ONLY,
                            tool = "tracert",
                            hostname = host,
                            port = "",
                            protocol = BulkProtocol.ICMP,
                            networkType = networkType,
                            toolParameters = toolParams,
                            executedAtMs = startedAt,
                            durationMs = (System.currentTimeMillis() - t0).coerceAtLeast(0L),
                        )
                    } catch (e: NoIpv6NetworkException) {
                        return@withContext deviceAddressFamilyMissingError(
                            name = name,
                            cmd = cmd,
                            addressFamily = DnsAddressFamily.IPV6_ONLY,
                            tool = "tracert",
                            hostname = host,
                            port = "",
                            protocol = BulkProtocol.ICMPV6,
                            networkType = networkType,
                            toolParameters = toolParams,
                            executedAtMs = startedAt,
                            durationMs = (System.currentTimeMillis() - t0).coerceAtLeast(0L),
                        )
                    } catch (e: UnknownHostException) {
                        val errState = classifyUnknownHostException(e)
                        val errMsg = e.message ?: ERROR_UNKNOWN_HOST
                        return@withContext BulkCommandError(
                            commandName = name,
                            command = cmd,
                            errorMessage = errMsg,
                            isIpv6 = hasIpv6,
                            isForcedIpv4 = forcedIpv4,
                            executedAtMs = startedAt,
                            durationMs = (System.currentTimeMillis() - t0).coerceAtLeast(0L),
                            telemetry = BulkCommandTelemetry(
                                tool = "tracert",
                                hostname = host,
                                protocol = baseProtocol,
                                networkType = networkType,
                                errorStates = listOf(errState.name),
                                returnedSummary = errMsg,
                                toolParameters = toolParams,
                                invokedCommand = cmd,
                                appliedGlobalParams = globalParams,
                            ),
                        )
                    }
                } else {
                    null
                }
                val pingTarget = HostValidator.requireValidTargetHost(resolvedTarget?.hostAddress ?: host)
                val isIpv6Target = resolvedTarget is Inet6Address
                val effectiveProtocol = if (isIpv6Target || hasIpv6) BulkProtocol.ICMPV6 else BulkProtocol.ICMP

                val out = mutableListOf<String>()
                var dstReached = false
                var reachedIp: String? = null
                var hops = 0

                out.add("[${timestampFmt.format(LocalDateTime.now())}] $cmd")
                if (activeDns != null && literalAddr == null && resolvedTarget?.hostAddress != null) {
                    out.add("Resolved $host -> ${resolvedTarget.hostAddress} via ${activeDns.formatTrace()}")
                }
                out.add("traceroute to $host, $maxHops hops max")

                val ttlIpRegex = Regex("""From (\S+).*[Tt]ime to live exceeded""")
                val hopLimitRegex = Regex("""From (\S+).*[Tt]ime exceeded:\s*[Hh]op limit""", RegexOption.IGNORE_CASE)
                val dstReplyRegex = Regex("""bytes from (\S+):""")
                val ttlAltRegex = Regex("""From (\S+):.*ttl""", RegexOption.IGNORE_CASE)

                for (ttl in 1..maxHops) {
                    ensureActive()
                    val num = ttl.toString().padStart(2)
                    try {
                        val proc = if (isIpv6Target) {
                            try {
                                ProcessBuilder(
                                    listOf("ping6", "-c", "1", "-t", ttl.toString(), "-W", "2", "--", pingTarget)
                                ).redirectErrorStream(true).start()
                            } catch (_: IOException) {
                                ProcessBuilder(
                                    listOf("ping", "-6", "-c", "1", "-t", ttl.toString(), "-W", "2", "--", pingTarget)
                                ).redirectErrorStream(true).start()
                            }
                        } else {
                            ProcessBuilder(
                                listOf("ping", "-c", "1", "-t", ttl.toString(), "-W", "2", "--", pingTarget)
                            ).redirectErrorStream(true).start()
                        }
                        val combined = proc.inputStream.bufferedReader().readText()
                        proc.waitFor()
                        val elapsed = (System.currentTimeMillis() - t0).coerceAtLeast(0L)

                        when {
                            ttlIpRegex.containsMatchIn(combined) -> {
                                val ip = ttlIpRegex.find(combined)!!.groupValues[1].trimEnd(':')
                                out.add("$num  $ip  ${elapsed} ms")
                                hops++
                            }
                            hopLimitRegex.containsMatchIn(combined) -> {
                                val ip = hopLimitRegex.find(combined)!!.groupValues[1].trimEnd(':')
                                out.add("$num  $ip  ${elapsed} ms")
                                hops++
                            }
                            dstReplyRegex.containsMatchIn(combined) -> {
                                val ip = dstReplyRegex.find(combined)!!.groupValues[1].trimEnd(':')
                                val rtt = Regex("""time[=<]([\d.]+) ms""").find(combined)
                                    ?.groupValues?.get(1)?.let { "$it ms" } ?: "${elapsed} ms"
                                out.add("$num  $ip  $rtt")
                                hops++
                                dstReached = true
                                reachedIp = ip
                                break
                            }
                            ttlAltRegex.containsMatchIn(combined) -> {
                                val ip = ttlAltRegex.find(combined)!!.groupValues[1].trimEnd(':')
                                out.add("$num  $ip  ${elapsed} ms")
                                hops++
                            }
                            else -> out.add("$num  * * *")
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        out.add("$num  * * *")
                    }
                }

                val dur = (System.currentTimeMillis() - t0).coerceAtLeast(0L)
                val resolvedIp = resolvedTarget?.hostAddress ?: reachedIp.orEmpty()
                if (dstReached) {
                    out.add("[${timestampFmt.format(LocalDateTime.now())}] Status: COMPLETE (${dur}ms)")
                    out.add("  Reachable hops: $hops, Destination reached: true")
                    BulkCommandSuccess(
                        commandName = name,
                        command = cmd,
                        outputLines = out,
                        durationMs = dur,
                        isIpv6 = hasIpv6,
                        isForcedIpv4 = forcedIpv4,
                        executedAtMs = startedAt,
                        telemetry = BulkCommandTelemetry(
                            tool = "tracert",
                            hostname = host,
                            resolvedIp = resolvedIp,
                            protocol = effectiveProtocol,
                            networkType = networkType,
                            errorStates = emptyList(),
                            returnedSummary = "$hops hop(s), destination reached",
                            toolParameters = toolParams,
                            invokedCommand = cmd,
                            appliedGlobalParams = globalParams,
                        ),
                    )
                } else {
                    out.add("[${timestampFmt.format(LocalDateTime.now())}] Status: WARNING - MAX HOPS UNREACHED (${dur}ms)")
                    out.add("  Reachable hops: $hops, Destination reached: false")
                    BulkCommandWarning(
                        commandName = name,
                        command = cmd,
                        outputLines = out,
                        durationMs = dur,
                        isIpv6 = hasIpv6,
                        isForcedIpv4 = forcedIpv4,
                        executedAtMs = startedAt,
                        telemetry = BulkCommandTelemetry(
                            tool = "tracert",
                            hostname = host,
                            resolvedIp = resolvedIp,
                            protocol = effectiveProtocol,
                            networkType = networkType,
                            errorStates = listOf(BulkErrorState.MAX_HOPS_UNREACHED.name),
                            returnedSummary = "$hops hop(s), destination not reached within $maxHops hops",
                            toolParameters = toolParams,
                            invokedCommand = cmd,
                            appliedGlobalParams = globalParams,
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val errMsg = e.message ?: ERROR_UNKNOWN
                BulkCommandError(
                    commandName = name,
                    command = cmd,
                    errorMessage = errMsg,
                    isIpv6 = hasIpv6,
                    isForcedIpv4 = forcedIpv4,
                    executedAtMs = startedAt,
                    durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
                    telemetry = BulkCommandTelemetry(
                        tool = "tracert",
                        hostname = host,
                        protocol = baseProtocol,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.EXECUTION_ERROR.name),
                        returnedSummary = errMsg,
                        toolParameters = toolParams,
                        invokedCommand = cmd,
                        appliedGlobalParams = buildGlobalParamsList(isIpv6 = hasIpv6, isForcedIpv4 = forcedIpv4),
                    ),
                )
            }
        }
    }

    // ── google-timesync ─────────────────────────────────────────────────

    private suspend fun executeGoogleTimeSync(
        name: String,
        cmd: String,
        timeoutMs: Long?,
        networkType: String = "Unknown",
    ): BulkCommandResult {
        return withContext(Dispatchers.IO) {
            val startedAt = System.currentTimeMillis()
            val rawParts = cmd.split(Regex("\\s+")).filter { it.isNotEmpty() }
            val dnsParsed = when (val d = extractDnsServerFlag(rawParts)) {
                is DnsServerFlagParseResult.Success -> d
                is DnsServerFlagParseResult.Error -> return@withContext BulkCommandError(
                    commandName = name,
                    command = cmd,
                    errorMessage = d.message,
                    isProxyfied = bulkProxyResolver != null,
                    executedAtMs = startedAt,
                    durationMs = 0L,
                    telemetry = BulkCommandTelemetry(
                        tool = "google-timesync",
                        protocol = BulkProtocol.HTTP,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                        returnedSummary = d.message,
                        toolParameters = extractRawFlags(rawParts),
                        invokedCommand = cmd,
                    ),
                )
            }
            val (addressFamily, cleanParts) = extractAddressFamilyFlags(dnsParsed.cleanParts)
            if (addressFamily == null) {
                return@withContext BulkCommandError(
                    commandName = name,
                    command = cmd,
                    errorMessage = ERROR_CONFLICTING_IP_FAMILY,
                    isProxyfied = bulkProxyResolver != null,
                    executedAtMs = startedAt,
                    durationMs = 0L,
                    telemetry = BulkCommandTelemetry(
                        tool = "google-timesync",
                        protocol = BulkProtocol.HTTP,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                        returnedSummary = ERROR_CONFLICTING_IP_FAMILY,
                        toolParameters = extractRawFlags(rawParts),
                        invokedCommand = cmd,
                    ),
                )
            }
            val hasIpv6 = addressFamily == DnsAddressFamily.IPV6_ONLY
            var forcedIpv4 = false
            val targetUrl = cleanParts.getOrNull(1)?.takeIf {
                it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
            } ?: GoogleTimeSyncRepository.DEFAULT_URL
            val uriParts = parseUrlEndpoint(targetUrl)
            val toolParams = extractToolParametersExcludingHost(cmd, targetUrl)
            try {
                forcedIpv4 = DnsResolutionHelper.isEffectiveForcedIpv4(targetUrl, addressFamily)
                checkDeviceAddressFamily(
                    name = name,
                    cmd = cmd,
                    addressFamily = addressFamily,
                    tool = "google-timesync",
                    hostname = uriParts.host,
                    port = uriParts.port.toString(),
                    protocol = uriParts.protocol,
                    networkType = networkType,
                    toolParameters = toolParams,
                    executedAtMs = startedAt,
                    isProxyfied = bulkProxyResolver != null,
                )?.let { return@withContext it }

                val t0 = System.currentTimeMillis()
                // Use proxy-aware + custom-DNS-scoped repo
                val scopedResolver = scopedHostResolver(dnsParsed.spec, timeoutMs)
                val activeDns = scopedResolver.safeActiveDnsServer()
                val literalAddr = DnsResolutionHelper.parseLiteralAddress(uriParts.host)
                val effectiveProxy = scopedProxyResolver(dnsParsed.spec, scopedResolver)
                val repo = GoogleTimeSyncRepository(proxyResolver = effectiveProxy, hostResolver = scopedResolver)
                val result = repo.fetchGoogleTime(targetUrl, addressFamily)
                val dur = (System.currentTimeMillis() - t0).coerceAtLeast(0L)

                val isProxyfied = (bulkProxyResolver != null) || result.isProxyfied
                val inheritedDns = if (dnsParsed.spec == null && literalAddr == null && !isProxyfied) activeDns else null
                val globalParams = buildGlobalParamsList(
                    isIpv6 = hasIpv6,
                    isForcedIpv4 = forcedIpv4,
                    inheritedDns = inheritedDns,
                    isProxyfied = isProxyfied,
                    proxyTarget = result.proxyTarget,
                    logProxy = bulkLogProxy && isProxyfied,
                )

                var resolvedIp = if (isProxyfied) "via-proxy" else ""
                var errorStates: List<String> = emptyList()
                var returnedSummary = ""

                val lines = buildList {
                    add("[${timestampFmt.format(LocalDateTime.now())}] $cmd")
                    when (result) {
                        is GoogleTimeSyncResult.Success -> {
                            resolvedIp = result.data.resolvedIp?.takeIf { it.isNotBlank() } ?: resolvedIp
                            add("[${timestampFmt.format(LocalDateTime.now())}] Status: SUCCESS (${dur}ms)")
                            if (resolvedIp.isNotBlank()) add("  Resolved IP:  $resolvedIp")
                            add("  Server Time:  ${java.util.Date(result.data.serverTimeMillis)}")
                            add("  RTT:          ${result.data.rttMillis} ms")
                            add("  Offset:       ${result.data.offsetMillis} ms")
                            add("  Corrected:    ${java.util.Date(result.data.correctedServerTimeMillis)}")
                            returnedSummary = "offset=${result.data.offsetMillis}ms rtt=${result.data.rttMillis}ms"
                        }
                        is GoogleTimeSyncResult.NoNetwork -> {
                            add("[${timestampFmt.format(LocalDateTime.now())}] Status: NO NETWORK (${dur}ms)")
                            errorStates = listOf(BulkErrorState.NO_NETWORK.name)
                            returnedSummary = "NO NETWORK"
                        }
                        is GoogleTimeSyncResult.Timeout -> {
                            add("[${timestampFmt.format(LocalDateTime.now())}] Status: TIMEOUT (${dur}ms)")
                            errorStates = listOf(BulkErrorState.READ_TIMEOUT.name)
                            returnedSummary = "TIMEOUT"
                        }
                        is GoogleTimeSyncResult.HttpError -> {
                            add("[${timestampFmt.format(LocalDateTime.now())}] Status: HTTP ${result.code} (${dur}ms)")
                            errorStates = listOf(BulkErrorState.httpCode(result.code))
                            returnedSummary = "HTTP ${result.code}"
                        }
                        is GoogleTimeSyncResult.ParseError -> {
                            add("[${timestampFmt.format(LocalDateTime.now())}] Status: PARSE ERROR - ${result.message} (${dur}ms)")
                            errorStates = listOf(BulkErrorState.PARSE_ERROR.name)
                            returnedSummary = result.message
                        }
                        is GoogleTimeSyncResult.Error -> {
                            add("[${timestampFmt.format(LocalDateTime.now())}] Status: ERROR - ${result.message} (${dur}ms)")
                            errorStates = listOf(classifyGenericNetworkError(result.message).name)
                            returnedSummary = result.message
                        }
                        is GoogleTimeSyncResult.ProxyError -> {
                            add("[${timestampFmt.format(LocalDateTime.now())}] Status: PROXY ERROR - ${result.reason} (${dur}ms)")
                            errorStates = listOf(BulkErrorState.PROXY_PAC_ERROR.name)
                            returnedSummary = "PROXY ERROR: ${result.reason}"
                        }
                    }
                }

                val telemetry = BulkCommandTelemetry(
                    tool = "google-timesync",
                    hostname = uriParts.host,
                    resolvedIp = resolvedIp,
                    port = uriParts.port.toString(),
                    protocol = uriParts.protocol,
                    networkType = networkType,
                    errorStates = errorStates,
                    returnedSummary = returnedSummary,
                    toolParameters = toolParams,
                    invokedCommand = cmd,
                    appliedGlobalParams = globalParams,
                )

                when (result) {
                    is GoogleTimeSyncResult.Success -> BulkCommandSuccess(
                        commandName = name,
                        command = cmd,
                        outputLines = lines,
                        durationMs = dur,
                        isProxyfied = isProxyfied,
                        isIpv6 = hasIpv6,
                        isForcedIpv4 = forcedIpv4,
                        executedAtMs = startedAt,
                        telemetry = telemetry,
                    )
                    else -> BulkCommandError(
                        commandName = name,
                        command = cmd,
                        errorMessage = lines.lastOrNull() ?: ERROR_UNKNOWN,
                        isProxyfied = isProxyfied,
                        isIpv6 = hasIpv6,
                        isForcedIpv4 = forcedIpv4,
                        executedAtMs = startedAt,
                        durationMs = dur,
                        telemetry = telemetry,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val errMsg = e.message ?: ERROR_UNKNOWN
                BulkCommandError(
                    commandName = name,
                    command = cmd,
                    errorMessage = errMsg,
                    isProxyfied = bulkProxyResolver != null,
                    isIpv6 = hasIpv6,
                    isForcedIpv4 = forcedIpv4,
                    executedAtMs = startedAt,
                    durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
                    telemetry = BulkCommandTelemetry(
                        tool = "google-timesync",
                        hostname = uriParts.host,
                        port = uriParts.port.toString(),
                        protocol = uriParts.protocol,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.EXECUTION_ERROR.name),
                        returnedSummary = errMsg,
                        toolParameters = toolParams,
                        invokedCommand = cmd,
                        appliedGlobalParams = buildGlobalParamsList(isIpv6 = hasIpv6, isForcedIpv4 = forcedIpv4),
                    ),
                )
            }
        }
    }

    // ── lan-scan ────────────────────────────────────────────────────────

    private suspend fun executeLanScan(
        name: String,
        cmd: String,
        timeoutMs: Long?,
        networkType: String = "Unknown",
    ): BulkCommandResult {
        return withContext(Dispatchers.IO) {
            val startedAt = System.currentTimeMillis()
            val rawParts = cmd.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            val dnsParsed = when (val d = extractDnsServerFlag(rawParts)) {
                is DnsServerFlagParseResult.Success -> d
                is DnsServerFlagParseResult.Error -> return@withContext BulkCommandError(
                    commandName = name,
                    command = cmd,
                    errorMessage = d.message,
                    executedAtMs = startedAt,
                    durationMs = 0L,
                    telemetry = BulkCommandTelemetry(
                        tool = "lan-scan",
                        protocol = BulkProtocol.ARP_ICMP,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                        returnedSummary = d.message,
                        toolParameters = extractRawFlags(rawParts),
                        invokedCommand = cmd,
                    ),
                )
            }
            val toolParams = extractRawFlags(rawParts)
            try {
                val t0 = System.currentTimeMillis()
                val repo = LanScannerRepository(context)
                val subnet = repo.getLocalSubnetInfo()
                    ?: return@withContext BulkCommandError(
                        commandName = name,
                        command = cmd,
                        errorMessage = ERROR_NO_WIFI,
                        executedAtMs = startedAt,
                        durationMs = (System.currentTimeMillis() - t0).coerceAtLeast(0L),
                        telemetry = BulkCommandTelemetry(
                            tool = "lan-scan",
                            protocol = BulkProtocol.ARP_ICMP,
                            networkType = networkType,
                            errorStates = listOf(BulkErrorState.NO_WIFI.name),
                            returnedSummary = ERROR_NO_WIFI,
                            toolParameters = toolParams,
                            invokedCommand = cmd,
                        ),
                    )

                val effectiveDns = effectiveDnsSpec(dnsParsed.spec) ?: hostResolver.safeActiveDnsServer()
                val inheritedDns = if (dnsParsed.spec == null) effectiveDns else null
                val globalParams = buildGlobalParamsList(inheritedDns = inheritedDns)
                var ptrFailed = false

                val out = mutableListOf<String>()
                out.add("[${timestampFmt.format(LocalDateTime.now())}] $cmd")
                out.add("[${timestampFmt.format(LocalDateTime.now())}] Subnet: ${subnet.cidr}")
                out.add("[${timestampFmt.format(LocalDateTime.now())}] Scanning up to 256 hosts…")

                val devices = mutableListOf<String>()
                val limit = minOf(subnet.numHosts, 256L).toInt()
                for (i in 0 until limit) {
                    ensureActive()
                    val ip = repo.longToIp(subnet.baseIp + i.toLong() + 1)
                    val rtt = repo.ping(ip)
                    if (rtt == null) continue
                    val mac = repo.getMacFromArpTable(ip)
                    val host = if (effectiveDns != null) {
                        if (ptrFailed) {
                            null
                        } else {
                            try {
                                repo.resolveHostname(ip, effectiveDns, timeoutMs)
                            } catch (e: CustomDnsResolutionException) {
                                ptrFailed = true
                                out.add("Warning: ${e.message}; skipping further PTR lookups")
                                null
                            }
                        }
                    } else {
                        repo.resolveHostname(ip)
                    }
                    val isRouter = (i == 0)

                    val info = buildString {
                        append(ip)
                        mac?.let { append(" MAC:$it") }
                        host?.let { append(" Host:$it") }
                        append(" RTT:${rtt}ms")
                        if (isRouter) append(" [ROUTER]")
                    }
                    devices.add(info)
                }

                val dur = (System.currentTimeMillis() - t0).coerceAtLeast(0L)
                out.add("[${timestampFmt.format(LocalDateTime.now())}] Status: COMPLETE (${dur}ms)")
                out.add("  Devices found: ${devices.size}")
                devices.forEach { out.add("  $it") }
                BulkCommandSuccess(
                    commandName = name,
                    command = cmd,
                    outputLines = out,
                    durationMs = dur,
                    executedAtMs = startedAt,
                    telemetry = BulkCommandTelemetry(
                        tool = "lan-scan",
                        hostname = subnet.cidr,
                        resolvedIp = subnet.ipAddress,
                        protocol = BulkProtocol.ARP_ICMP,
                        networkType = networkType,
                        errorStates = emptyList(),
                        returnedSummary = "${devices.size} device(s) found in ${subnet.cidr}",
                        toolParameters = toolParams,
                        invokedCommand = cmd,
                        appliedGlobalParams = globalParams,
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val errMsg = e.message ?: ERROR_UNKNOWN
                BulkCommandError(
                    commandName = name,
                    command = cmd,
                    errorMessage = errMsg,
                    executedAtMs = startedAt,
                    durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
                    telemetry = BulkCommandTelemetry(
                        tool = "lan-scan",
                        protocol = BulkProtocol.ARP_ICMP,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.EXECUTION_ERROR.name),
                        returnedSummary = errMsg,
                        toolParameters = toolParams,
                        invokedCommand = cmd,
                    ),
                )
            }
        }
    }

    // ── sleep ───────────────────────────────────────────────────────

    private suspend fun executeSleep(
        name: String,
        cmd: String,
        timeoutMs: Long?,
        networkType: String = "Unknown",
    ): BulkCommandResult {
        return withContext(Dispatchers.IO) {
            val t0 = System.currentTimeMillis()
            val parts = cmd.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            val toolParams = parts.drop(1).joinToString(" ")
            try {
                if (parts.any { it == "--dns-server" || it.startsWith("--dns-server=") }) {
                    val msg = "--dns-server is not supported for 'sleep'"
                    return@withContext BulkCommandError(
                        commandName = name,
                        command = cmd,
                        errorMessage = msg,
                        executedAtMs = t0,
                        durationMs = 0L,
                        telemetry = BulkCommandTelemetry(
                            tool = "sleep",
                            protocol = BulkProtocol.LOCAL,
                            networkType = networkType,
                            errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                            returnedSummary = msg,
                            toolParameters = toolParams,
                            invokedCommand = cmd,
                        ),
                    )
                }
                if (parts.size < 2 || parts[1].toIntOrNull() == null) {
                    val msg = "Invalid sleep argument. Expected: sleep N (integer)"
                    return@withContext BulkCommandError(
                        commandName = name,
                        command = cmd,
                        errorMessage = msg,
                        executedAtMs = t0,
                        durationMs = 0L,
                        telemetry = BulkCommandTelemetry(
                            tool = "sleep",
                            protocol = BulkProtocol.LOCAL,
                            networkType = networkType,
                            errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                            returnedSummary = msg,
                            toolParameters = toolParams,
                            invokedCommand = cmd,
                        ),
                    )
                }

                val n = parts[1].toInt()
                val actualSeconds = if (n > 3600) 3600 else if (n < 1) {
                    val msg = "Sleep duration must be between 1 and 3600 seconds"
                    return@withContext BulkCommandError(
                        commandName = name,
                        command = cmd,
                        errorMessage = msg,
                        executedAtMs = t0,
                        durationMs = 0L,
                        telemetry = BulkCommandTelemetry(
                            tool = "sleep",
                            protocol = BulkProtocol.LOCAL,
                            networkType = networkType,
                            errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                            returnedSummary = msg,
                            toolParameters = toolParams,
                            invokedCommand = cmd,
                        ),
                    )
                } else n

                var remaining = actualSeconds.toLong()

                while (remaining > 0) {
                    ensureActive()
                    delay(minOf(remaining, 1L) * 1000L)
                    remaining--
                }

                val durationMs = (System.currentTimeMillis() - t0).coerceAtLeast(0L)
                val summary = "Slept for $actualSeconds seconds (${durationMs}ms)"
                BulkCommandSuccess(
                    commandName = name,
                    command = cmd,
                    outputLines = listOf(summary),
                    durationMs = durationMs,
                    executedAtMs = t0,
                    telemetry = BulkCommandTelemetry(
                        tool = "sleep",
                        protocol = BulkProtocol.LOCAL,
                        networkType = networkType,
                        errorStates = emptyList(),
                        returnedSummary = summary,
                        toolParameters = toolParams,
                        invokedCommand = cmd,
                    ),
                )
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                val dur = (System.currentTimeMillis() - t0).coerceAtLeast(0L)
                BulkCommandTimeout(
                    commandName = name,
                    command = cmd,
                    executedAtMs = t0,
                    durationMs = dur,
                    telemetry = BulkCommandTelemetry(
                        tool = "sleep",
                        protocol = BulkProtocol.LOCAL,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.COMMAND_TIMEOUT.name),
                        returnedSummary = "Command timed out",
                        toolParameters = toolParams,
                        invokedCommand = cmd,
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val errMsg = e.message ?: ERROR_UNKNOWN
                BulkCommandError(
                    commandName = name,
                    command = cmd,
                    errorMessage = errMsg,
                    executedAtMs = t0,
                    durationMs = (System.currentTimeMillis() - t0).coerceAtLeast(0L),
                    telemetry = BulkCommandTelemetry(
                        tool = "sleep",
                        protocol = BulkProtocol.LOCAL,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.EXECUTION_ERROR.name),
                        returnedSummary = errMsg,
                        toolParameters = toolParams,
                        invokedCommand = cmd,
                    ),
                )
            }
        }
    }

    // ── comment ─────────────────────────────────────────────────────

    private fun executeComment(
        name: String,
        cmd: String,
        networkType: String = "Unknown",
    ): BulkCommandResult {
        val startedAt = System.currentTimeMillis()
        if (hasUnquotedDnsServerFlag(cmd)) {
            val msg = "--dns-server is not supported for 'comment'"
            return BulkCommandError(
                commandName = name,
                command = cmd,
                errorMessage = msg,
                executedAtMs = startedAt,
                durationMs = 0L,
                telemetry = BulkCommandTelemetry(
                    tool = "comment",
                    protocol = BulkProtocol.LOCAL,
                    networkType = networkType,
                    errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                    returnedSummary = msg,
                    invokedCommand = cmd,
                ),
            )
        }
        val commentRaw = cmd.replaceFirst(Regex("""(?i)^\s*comment\b\s*"""), "")
        val commentText = stripCommentQuotes(commentRaw)
        return BulkCommandComment(
            commandName = name,
            command = cmd,
            comment = commentText,
            executedAtMs = startedAt,
            durationMs = 0L,
            telemetry = BulkCommandTelemetry(
                tool = "comment",
                protocol = BulkProtocol.LOCAL,
                networkType = networkType,
                errorStates = emptyList(),
                returnedSummary = commentText,
                invokedCommand = cmd,
            ),
        )
    }

    // ── unknown command (safe allowlist policy, replaces executeRaw) ────────

    private fun executeUnknownCommand(
        name: String,
        cmd: String,
        prefix: String,
        networkType: String = "Unknown",
    ): BulkCommandResult {
        val startedAt = System.currentTimeMillis()
        val token = prefix.ifBlank { "(empty)" }
        val hint = didYouMeanHint(prefix)
        val message = buildString {
            append("Unknown command '$token'.")
            if (hint != null) {
                append(" Did you mean '$hint'?")
            } else {
                append(" Supported commands: ${SUPPORTED_COMMAND_LIST}.")
            }
        }
        return BulkCommandError(
            commandName = name,
            command = cmd,
            errorMessage = message,
            executedAtMs = startedAt,
            durationMs = 0L,
            telemetry = BulkCommandTelemetry(
                tool = token,
                protocol = BulkProtocol.LOCAL,
                networkType = networkType,
                errorStates = listOf(BulkErrorState.UNKNOWN_COMMAND.name),
                returnedSummary = message,
                toolParameters = cmd.trim().split(Regex("\\s+")).drop(1).joinToString(" "),
                invokedCommand = cmd,
            ),
        )
    }

    // ── Helpers ─────────────────────────────────────────────────────────

    /** Executes [block] with a 30s timeout; returns null on timeout. */
    private suspend fun <T> withTimeoutOrNull(timeoutMs: Long, block: suspend () -> T): T? {
        return try {
            withTimeout(timeoutMs) { block() }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            null
        } catch (e: CancellationException) {
            throw e // Don't swallow cancellation
        }
    }

    companion object {
        const val ERROR_UNKNOWN = "Unknown error"
        const val ERROR_UNKNOWN_HOST = "Unknown host"
        const val ERROR_NO_WIFI = "No active WiFi network found"
        const val ERROR_HOST_NOT_FOUND = "HOST NOT FOUND"
        const val ERROR_CONFLICTING_IP_FAMILY = "Cannot combine --ipv4 and --ipv6 flags on the same command"

        private val SUPPORTED_COMMANDS = listOf(
            "ping", "ping6", "dig", "ntp", "port-scan", "checkcert",
            "curl", "device-info", "tracert", "google-timesync",
            "lan-scan", "sleep", "comment",
        )
        private val SUPPORTED_COMMAND_LIST = SUPPORTED_COMMANDS.joinToString(", ")

        private val COMMAND_HINT_ALIASES = mapOf(
            "portscan" to "port-scan",
            "port_scan" to "port-scan",
            "nmap" to "port-scan",
            "scan" to "port-scan",
            "traceroute" to "tracert",
            "traceroute6" to "tracert",
            "trace" to "tracert",
            "mtr" to "tracert",
            "https-cert" to "checkcert",
            "httpscert" to "checkcert",
            "check-cert" to "checkcert",
            "cert" to "checkcert",
            "ssl" to "checkcert",
            "tls" to "checkcert",
            "devinfo" to "device-info",
            "deviceinfo" to "device-info",
            "device_info" to "device-info",
            "sysinfo" to "device-info",
            "timesync" to "google-timesync",
            "google-time" to "google-timesync",
            "googletimesync" to "google-timesync",
            "google_timesync" to "google-timesync",
            "lanscan" to "lan-scan",
            "lan_scan" to "lan-scan",
            "arp" to "lan-scan",
            "http" to "curl",
            "https" to "curl",
            "wget" to "curl",
            "fetch" to "curl",
            "nslookup" to "dig",
            "host" to "dig",
            "dns" to "dig",
            "ntpdate" to "ntp",
            "sntp" to "ntp",
            "wait" to "sleep",
            "pause" to "sleep",
            "note" to "comment",
            "echo" to "comment",
        )

        private val PING_VALUE_FLAGS = setOf(
            "-c", "-t", "-W", "-i", "-I", "-D", "-S", "-p", "-f",
            "-q", "-C", "-N", "-R", "-r", "-l", "-L", "-M", "-n", "-O", "-s", "-T", "-v",
        )

        private val PING_HEADER_IP_REGEX = Regex("""PING\s+\S+\s*\(([^)\s]+)\)""")
        private val PING_LOSS_REGEX = Regex("""(\d+(?:\.\d+)?)%\s+packet loss""")
        private val PING_RTT_REGEX =
            Regex("""(?:rtt|round-trip)\s+min/avg/max(?:/[a-z]+)?\s*=\s*([\d.]+/[\d.]+/[\d.]+)""")
        private val PING_SINGLE_RTT_REGEX = Regex("""time[=<]([\d.]+)\s*ms""")

        internal data class PingOutputMetrics(
            val resolvedIp: String?,
            val packetLossPct: Double?,
            val lossLabel: String?,
            val rttSummary: String?,
        )

        internal data class UrlEndpoint(
            val host: String,
            val port: Int,
            val protocol: BulkProtocol,
        )

        internal fun isFlagLikeHost(host: String): Boolean = host.trim().startsWith("-")

        internal fun detectCanonicalTool(cmd: String): String {
            val first = cmd.trim().split(Regex("\\s+"), limit = 2).firstOrNull()?.lowercase(Locale.US).orEmpty()
            return if (first == "ping6") "ping" else first
        }

        internal fun didYouMeanHint(rawPrefix: String): String? {
            val lower = rawPrefix.trim().lowercase(Locale.US)
            if (lower.isEmpty()) return null
            COMMAND_HINT_ALIASES[lower]?.let { return it }
            return SUPPORTED_COMMANDS
                .map { candidate -> candidate to levenshteinDistance(lower, candidate) }
                .filter { (_, dist) -> dist in 1..2 }
                .minByOrNull { (_, dist) -> dist }
                ?.first
        }

        private fun levenshteinDistance(a: String, b: String): Int {
            if (a == b) return 0
            if (a.isEmpty()) return b.length
            if (b.isEmpty()) return a.length
            var prev = IntArray(b.length + 1) { it }
            var curr = IntArray(b.length + 1)
            for (i in 1..a.length) {
                curr[0] = i
                for (j in 1..b.length) {
                    val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                    curr[j] = minOf(
                        curr[j - 1] + 1,
                        prev[j] + 1,
                        prev[j - 1] + cost,
                    )
                }
                val tmp = prev
                prev = curr
                curr = tmp
            }
            return prev[b.length]
        }

        internal fun parsePingOutputMetrics(output: List<String>): PingOutputMetrics {
            val resolvedIp = output.firstNotNullOfOrNull { line ->
                PING_HEADER_IP_REGEX.find(line)?.groupValues?.get(1)?.trim()
            }
            val lossMatch = output.firstNotNullOfOrNull { PING_LOSS_REGEX.find(it) }
            val lossStr = lossMatch?.groupValues?.get(1)
            val lossPct = lossStr?.toDoubleOrNull()
            val rttSummary = output.firstNotNullOfOrNull { line ->
                PING_RTT_REGEX.find(line)?.groupValues?.get(1)
            } ?: output.firstNotNullOfOrNull { line ->
                PING_SINGLE_RTT_REGEX.find(line)?.groupValues?.get(1)
            }
            return PingOutputMetrics(
                resolvedIp = resolvedIp,
                packetLossPct = lossPct,
                lossLabel = lossStr?.let { "$it%" },
                rttSummary = rttSummary,
            )
        }

        internal fun parseDnsServerHostPort(rawServer: String): Pair<String, String> {
            val trimmed = rawServer.trim().removePrefix("@")
            if (trimmed.isEmpty()) return "" to "53"
            DnsServerSpec.parse(trimmed, DnsServerSource.COMMAND_FLAG)?.let { spec ->
                return spec.host to spec.port.toString()
            }
            if (trimmed.startsWith("[")) {
                val closeIdx = trimmed.indexOf(']')
                if (closeIdx > 1) {
                    val host = trimmed.substring(1, closeIdx)
                    val suffix = trimmed.substring(closeIdx + 1)
                    val port = if (suffix.startsWith(":")) suffix.substring(1).ifBlank { "53" } else "53"
                    return host to port
                }
            }
            val colonCount = trimmed.count { it == ':' }
            if (colonCount == 1) {
                val idx = trimmed.indexOf(':')
                val host = trimmed.substring(0, idx)
                val port = trimmed.substring(idx + 1).toIntOrNull()?.toString() ?: "53"
                return host to port
            }
            return trimmed to "53"
        }

        internal fun parseUrlEndpoint(url: String): UrlEndpoint {
            return runCatching {
                val uri = URI(url)
                val isHttps = uri.scheme.equals("https", ignoreCase = true)
                val host = (uri.host ?: "").removePrefix("[").removeSuffix("]")
                val port = if (uri.port in 1..65535) uri.port else if (isHttps) 443 else 80
                UrlEndpoint(host, port, if (isHttps) BulkProtocol.HTTPS else BulkProtocol.HTTP)
            }.getOrElse {
                UrlEndpoint("clients2.google.com", 80, BulkProtocol.HTTP)
            }
        }

        internal fun buildGlobalParamsList(
            isIpv6: Boolean = false,
            isForcedIpv4: Boolean = false,
            inheritedDns: DnsServerSpec? = null,
            isProxyfied: Boolean = false,
            proxyTarget: String? = null,
            proxyBypassedByResolve: Boolean = false,
            logProxy: Boolean = false,
        ): List<String> = buildList {
            if (isIpv6) add("ipv6")
            if (isForcedIpv4) add("ipv4")
            if (inheritedDns != null) add("dns-server=${inheritedDns.displayString}")
            if (isProxyfied) {
                if (!proxyTarget.isNullOrBlank()) add("proxy=$proxyTarget") else add("proxy")
            }
            if (proxyBypassedByResolve) add("proxy-bypassed(--resolve)")
            if (logProxy) add("log-proxy")
        }

        internal fun buildCancelledResult(
            name: String,
            displayCmd: String,
            executedAtMs: Long,
            durationMs: Long,
            networkType: String = "Unknown",
            extraGlobalParams: List<String> = emptyList(),
        ): BulkCommandCancelled {
            val tool = detectCanonicalTool(displayCmd)
            return BulkCommandCancelled(
                commandName = name,
                command = displayCmd,
                executedAtMs = executedAtMs,
                durationMs = durationMs,
                telemetry = BulkCommandTelemetry(
                    tool = tool,
                    networkType = networkType,
                    errorStates = listOf(BulkErrorState.CANCELLED.name),
                    returnedSummary = "Cancelled by user",
                    invokedCommand = displayCmd,
                    appliedGlobalParams = extraGlobalParams,
                ),
            )
        }

        internal fun buildTimeoutResult(
            name: String,
            displayCmd: String,
            executedAtMs: Long,
            durationMs: Long,
            networkType: String = "Unknown",
            extraGlobalParams: List<String> = emptyList(),
        ): BulkCommandTimeout {
            val tool = detectCanonicalTool(displayCmd)
            return BulkCommandTimeout(
                commandName = name,
                command = displayCmd,
                executedAtMs = executedAtMs,
                durationMs = durationMs,
                telemetry = BulkCommandTelemetry(
                    tool = tool,
                    networkType = networkType,
                    errorStates = listOf(BulkErrorState.COMMAND_TIMEOUT.name),
                    returnedSummary = "Command timed out after ${durationMs}ms",
                    invokedCommand = displayCmd,
                    appliedGlobalParams = extraGlobalParams,
                ),
            )
        }

        internal fun extractRawFlags(parts: List<String>): String =
            parts.drop(1).filterNot { it == "--ipv6" || it == "--ipv4" }.joinToString(" ")

        internal fun extractToolParametersForPing(rawParts: List<String>, host: String?): String {
            var skippedHost = false
            return rawParts.drop(1).filter { tok ->
                when {
                    tok == "--ipv6" || tok == "--ipv4" -> false
                    host != null && !skippedHost && tok == host -> {
                        skippedHost = true
                        false
                    }
                    else -> true
                }
            }.joinToString(" ")
        }

        internal fun extractToolParametersExcludingHost(cmd: String, host: String): String {
            val parts = cmd.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            var skippedHost = false
            return parts.drop(1).filter { tok ->
                when {
                    tok == "--ipv6" || tok == "--ipv4" -> false
                    !skippedHost && tok == host -> {
                        skippedHost = true
                        false
                    }
                    else -> true
                }
            }.joinToString(" ")
        }

        internal fun extractToolParametersForDig(cmd: String, fqdn: String): String {
            val parts = cmd.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            var skippedFqdn = false
            return parts.drop(1).filter { tok ->
                if (!skippedFqdn && tok == fqdn) {
                    skippedFqdn = true
                    false
                } else {
                    true
                }
            }.joinToString(" ")
        }

        internal fun extractToolParametersForCurl(rawCmd: String, path: String = "/"): String {
            val maskedCmd = SensitiveHeaderHelper.maskCurlCommand(
                rawCmd,
                mask = SensitiveHeaderHelper.JSON_MASK,
            )
            val tokens = runCatching { BulkCurlCommandParser.tokenize(maskedCmd.trim()) }
                .getOrElse { maskedCmd.trim().split(Regex("\\s+")) }
            if (tokens.size <= 1) return ""
            val valueFlags = setOf(
                "-m", "--max-time", "-X", "--request", "-H", "--header",
                "-A", "--user-agent", "--resolve", "--dns-server",
            )
            val kept = mutableListOf<String>()
            var i = 1
            while (i < tokens.size) {
                val tok = tokens[i]
                when {
                    tok == "--ipv6" || tok == "--ipv4" || tok == "-4" || tok == "-6" -> i++
                    tok in valueFlags && i + 1 < tokens.size -> {
                        val v = tokens[i + 1]
                        val formattedVal = if (v.any { it.isWhitespace() }) "\"$v\"" else v
                        kept.add("$tok $formattedVal")
                        i += 2
                    }
                    tok.startsWith("-") -> {
                        kept.add(tok)
                        i++
                    }
                    else -> {
                        // Target URL/host omitted from tool_parameters; append non-root path below
                        i++
                    }
                }
            }
            if (path.isNotBlank() && path != "/") {
                kept.add("path=$path")
            }
            return kept.joinToString(" ")
        }

        internal fun classifyCustomDnsError(e: CustomDnsResolutionException): BulkErrorState = when {
            e.noAaaaRecord -> BulkErrorState.NO_AAAA
            e.noARecord -> BulkErrorState.NO_A
            e.reason.contains("NXDOMAIN", ignoreCase = true) -> BulkErrorState.NXDOMAIN
            e.reason.contains("timed out", ignoreCase = true) ||
                e.reason.contains("timeout", ignoreCase = true) ||
                e.cause is SocketTimeoutException -> BulkErrorState.DNS_TIMEOUT
            e.reason.startsWith("DNS ", ignoreCase = true) ||
                e.reason.contains("SERVFAIL", ignoreCase = true) ||
                e.reason.contains("REFUSED", ignoreCase = true) ||
                e.reason.contains("I/O error", ignoreCase = true) ||
                e.reason.contains("unreachable", ignoreCase = true) -> BulkErrorState.DNS_SERVER_ERROR
            else -> BulkErrorState.DNS_FAILURE
        }

        internal fun classifyUnknownHostException(e: UnknownHostException): BulkErrorState = when (e) {
            is CustomDnsResolutionException -> classifyCustomDnsError(e)
            is NoAaaaRecordException -> BulkErrorState.NO_AAAA
            is NoARecordException -> BulkErrorState.NO_A
            else -> classifyDnsMessageError(e.message)
        }

        internal fun classifyDnsMessageError(
            detail: String?,
            noAaaa: Boolean = false,
            noA: Boolean = false,
        ): BulkErrorState {
            if (noAaaa) return BulkErrorState.NO_AAAA
            if (noA) return BulkErrorState.NO_A
            val msg = detail.orEmpty()
            return when {
                msg.contains("No AAAA record", ignoreCase = true) -> BulkErrorState.NO_AAAA
                msg.contains("No A record", ignoreCase = true) -> BulkErrorState.NO_A
                msg.contains("NXDOMAIN", ignoreCase = true) -> BulkErrorState.NXDOMAIN
                msg.contains("timed out", ignoreCase = true) || msg.contains("timeout", ignoreCase = true) ->
                    BulkErrorState.DNS_TIMEOUT
                msg.contains("SERVFAIL", ignoreCase = true) ||
                    msg.contains("REFUSED", ignoreCase = true) ||
                    msg.contains("DNS server", ignoreCase = true) ||
                    msg.contains("Socket error", ignoreCase = true) -> BulkErrorState.DNS_SERVER_ERROR
                else -> BulkErrorState.DNS_FAILURE
            }
        }

        internal fun classifyPingFailure(combinedOut: String, isFullLoss: Boolean): BulkErrorState = when {
            combinedOut.contains("Network is unreachable", ignoreCase = true) -> BulkErrorState.NETWORK_UNREACHABLE
            combinedOut.contains("Destination Host Unreachable", ignoreCase = true) ||
                combinedOut.contains("Host Unreachable", ignoreCase = true) -> BulkErrorState.HOST_UNREACHABLE
            combinedOut.contains("unknown host", ignoreCase = true) ||
                combinedOut.contains("bad address", ignoreCase = true) ||
                combinedOut.contains("Name or service not known", ignoreCase = true) -> BulkErrorState.DNS_FAILURE
            isFullLoss -> BulkErrorState.PACKET_LOSS_100
            else -> BulkErrorState.PACKET_LOSS_100
        }

        internal fun classifyGenericNetworkError(message: String): BulkErrorState = when {
            message.contains("routable IPv6", ignoreCase = true) -> BulkErrorState.NO_IPV6_NETWORK
            message.contains("routable IPv4", ignoreCase = true) -> BulkErrorState.NO_IPV4_NETWORK
            message.contains("No AAAA record", ignoreCase = true) -> BulkErrorState.NO_AAAA
            message.contains("No A record", ignoreCase = true) -> BulkErrorState.NO_A
            message.contains("NXDOMAIN", ignoreCase = true) -> BulkErrorState.NXDOMAIN
            message.contains("DNS lookup", ignoreCase = true) -> classifyDnsMessageError(message)
            message.contains("Cannot resolve", ignoreCase = true) -> BulkErrorState.DNS_FAILURE
            message.contains("Connection refused", ignoreCase = true) -> BulkErrorState.CONNECT_REFUSED
            message.contains("Connection reset", ignoreCase = true) -> BulkErrorState.CONNECT_RESET
            message.contains("Network is unreachable", ignoreCase = true) -> BulkErrorState.NETWORK_UNREACHABLE
            message.contains("Host unreachable", ignoreCase = true) ||
                message.contains("No route to host", ignoreCase = true) -> BulkErrorState.HOST_UNREACHABLE
            message.contains("timed out", ignoreCase = true) || message.contains("timeout", ignoreCase = true) ->
                BulkErrorState.READ_TIMEOUT
            else -> BulkErrorState.EXECUTION_ERROR
        }

        internal fun classifyTlsOrNetworkError(message: String): BulkErrorState = when {
            message.contains("hostname", ignoreCase = true) && message.contains("mismatch", ignoreCase = true) ->
                BulkErrorState.CERT_HOSTNAME_MISMATCH
            message.contains("TLS", ignoreCase = true) || message.contains("SSL", ignoreCase = true) ||
                message.contains("handshake", ignoreCase = true) -> BulkErrorState.TLS_HANDSHAKE_FAILED
            else -> classifyGenericNetworkError(message)
        }

        internal fun classifyCurlError(result: CurlResult): List<String> {
            val errMsg = result.lines.lastOrNull { it.kind == CurlLineKind.ERROR }?.text
                ?: result.lines.lastOrNull()?.text.orEmpty()
            val code = when (result.curlExitCode) {
                2, 3 -> BulkErrorState.INVALID_ARGS
                5 -> if (errMsg.contains("PAC", ignoreCase = true)) {
                    BulkErrorState.PROXY_PAC_ERROR
                } else {
                    BulkErrorState.PROXY_CONNECT_FAILED
                }
                6 -> classifyDnsMessageError(errMsg)
                7 -> when {
                    errMsg.contains("routable IPv6", ignoreCase = true) -> BulkErrorState.NO_IPV6_NETWORK
                    errMsg.contains("routable IPv4", ignoreCase = true) -> BulkErrorState.NO_IPV4_NETWORK
                    errMsg.contains("proxy", ignoreCase = true) -> BulkErrorState.PROXY_CONNECT_FAILED
                    errMsg.contains("refused", ignoreCase = true) -> BulkErrorState.CONNECT_REFUSED
                    errMsg.contains("reset", ignoreCase = true) -> BulkErrorState.CONNECT_RESET
                    errMsg.contains("Network is unreachable", ignoreCase = true) -> BulkErrorState.NETWORK_UNREACHABLE
                    errMsg.contains("No route", ignoreCase = true) ||
                        errMsg.contains("Host unreachable", ignoreCase = true) -> BulkErrorState.HOST_UNREACHABLE
                    else -> BulkErrorState.CONNECT_REFUSED
                }
                28 -> if (errMsg.contains("connect", ignoreCase = true)) {
                    BulkErrorState.CONNECT_TIMEOUT
                } else {
                    BulkErrorState.READ_TIMEOUT
                }
                35 -> BulkErrorState.TLS_HANDSHAKE_FAILED
                47 -> BulkErrorState.TOO_MANY_REDIRECTS
                51, 60 -> if (errMsg.contains("hostname", ignoreCase = true) ||
                    errMsg.contains("subject", ignoreCase = true)
                ) {
                    BulkErrorState.CERT_HOSTNAME_MISMATCH
                } else {
                    BulkErrorState.TLS_HANDSHAKE_FAILED
                }
                56 -> if (errMsg.contains("reset", ignoreCase = true)) {
                    BulkErrorState.CONNECT_RESET
                } else {
                    BulkErrorState.EXECUTION_ERROR
                }
                else -> classifyGenericNetworkError(errMsg)
            }
            return listOf(code.name)
        }

        internal fun extractAddressFamilyFlags(parts: List<String>): Pair<DnsAddressFamily?, List<String>> {
            var hasIpv6 = false
            var hasIpv4 = false
            val cleanParts = ArrayList<String>(parts.size)
            for (tok in parts) {
                when (tok) {
                    "--ipv6" -> hasIpv6 = true
                    "--ipv4" -> hasIpv4 = true
                    else -> cleanParts.add(tok)
                }
            }
            val family = when {
                hasIpv4 && hasIpv6 -> null
                hasIpv6 -> DnsAddressFamily.IPV6_ONLY
                hasIpv4 -> DnsAddressFamily.IPV4_ONLY
                else -> DnsAddressFamily.SYSTEM
            }
            return family to cleanParts
        }

        internal sealed class DnsServerFlagParseResult {
            data class Success(
                val spec: DnsServerSpec?,
                val cleanParts: List<String>,
            ) : DnsServerFlagParseResult()

            data class Error(val message: String) : DnsServerFlagParseResult()
        }

        /**
         * Extracts `--dns-server <spec>` or `--dns-server=<spec>` from [parts],
         * validating the IP literal + optional port via [DnsServerSpec.parse].
         */
        internal fun extractDnsServerFlag(parts: List<String>): DnsServerFlagParseResult {
            var parsedSpec: DnsServerSpec? = null
            val clean = ArrayList<String>(parts.size)
            var i = 0
            while (i < parts.size) {
                val tok = parts[i]
                when {
                    tok == "--dns-server" -> {
                        if (parsedSpec != null) {
                            return DnsServerFlagParseResult.Error("Multiple --dns-server flags are not allowed")
                        }
                        val raw = parts.getOrNull(++i)?.trim()
                        if (raw.isNullOrEmpty()) {
                            return DnsServerFlagParseResult.Error("Missing argument for --dns-server")
                        }
                        val spec = DnsServerSpec.parse(raw, DnsServerSource.COMMAND_FLAG)
                            ?: return DnsServerFlagParseResult.Error(
                                "Invalid --dns-server value: \"$raw\" (expected IPv4 or IPv6 literal with optional :port)"
                            )
                        parsedSpec = spec
                    }
                    tok.startsWith("--dns-server=") -> {
                        if (parsedSpec != null) {
                            return DnsServerFlagParseResult.Error("Multiple --dns-server flags are not allowed")
                        }
                        val raw = tok.substringAfter('=').trim()
                        if (raw.isEmpty()) {
                            return DnsServerFlagParseResult.Error("Missing argument for --dns-server=")
                        }
                        val spec = DnsServerSpec.parse(raw, DnsServerSource.COMMAND_FLAG)
                            ?: return DnsServerFlagParseResult.Error(
                                "Invalid --dns-server value: \"$raw\" (expected IPv4 or IPv6 literal with optional :port)"
                            )
                        parsedSpec = spec
                    }
                    else -> clean.add(tok)
                }
                i++
            }
            return DnsServerFlagParseResult.Success(spec = parsedSpec, cleanParts = clean)
        }

        /**
         * Returns `true` if `cmd` contains an unquoted `--dns-server` flag token
         * (ignoring `--dns-server` appearing inside a quoted comment body).
         */
        internal fun hasUnquotedDnsServerFlag(cmd: String): Boolean {
            val rest = cmd.replaceFirst(Regex("""(?i)^\s*comment\b\s*"""), "")
            var inSingle = false
            var inDouble = false
            val token = StringBuilder()
            fun tokenMatchesFlag(t: String): Boolean =
                t == "--dns-server" || t.startsWith("--dns-server=")
            var i = 0
            while (i < rest.length) {
                val c = rest[i]
                when {
                    c == '\'' && !inDouble -> {
                        inSingle = !inSingle
                        token.clear()
                    }
                    c == '"' && !inSingle -> {
                        inDouble = !inDouble
                        token.clear()
                    }
                    !inSingle && !inDouble && c.isWhitespace() -> {
                        if (tokenMatchesFlag(token.toString())) return true
                        token.clear()
                    }
                    !inSingle && !inDouble -> {
                        token.append(c)
                    }
                }
                i++
            }
            return tokenMatchesFlag(token.toString())
        }

        internal sealed class PortScanCommandParseResult {
            data class Success(
                val host: String,
                val ports: List<Int>,
                val canonicalPortsSpec: String,
                val protocol: PortScannerProtocol,
                val connectTimeoutMs: Int,
                val isIpv6: Boolean,
                val isForcedIpv4: Boolean = false,
                val dnsServerSpec: DnsServerSpec? = null,
            ) : PortScanCommandParseResult() {
                internal val addressFamily: DnsAddressFamily
                    get() = when {
                        isIpv6 -> DnsAddressFamily.IPV6_ONLY
                        isForcedIpv4 -> DnsAddressFamily.IPV4_ONLY
                        else -> DnsAddressFamily.SYSTEM
                    }
            }

            data class Error(
                val message: String,
                val isIpv6: Boolean,
                val isForcedIpv4: Boolean = false,
            ) : PortScanCommandParseResult()
        }

        /**
         * Parses `port-scan [-p ports] [-u|--udp] [-t timeout] [--ipv4|--ipv6] [--dns-server ip[:port]] <host>`
         * or positional `port-scan [ports] <host>`.
         *
         * When `-p` is omitted:
         * - 1 positional arg -> treated as `<host>` with default port `22`.
         * - 2 positional args -> `<ports> <host>`, validated via [PortSpecParser].
         */
        internal fun parsePortScanCommand(cmd: String): PortScanCommandParseResult {
            val rawParts = cmd.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            val dnsParsed = when (val d = extractDnsServerFlag(rawParts)) {
                is DnsServerFlagParseResult.Success -> d
                is DnsServerFlagParseResult.Error ->
                    return PortScanCommandParseResult.Error(d.message, isIpv6 = false)
            }
            val (addressFamily, parts) = extractAddressFamilyFlags(dnsParsed.cleanParts)
            if (addressFamily == null) {
                return PortScanCommandParseResult.Error(ERROR_CONFLICTING_IP_FAMILY, isIpv6 = false)
            }
            val hasIpv6 = addressFamily == DnsAddressFamily.IPV6_ONLY
            val hasIpv4 = addressFamily == DnsAddressFamily.IPV4_ONLY

            var explicitPortsSpec: String? = null
            var protocol = PortScannerProtocol.TCP
            var explicitTimeoutSec: Int? = null
            val positional = mutableListOf<String>()

            var i = 1
            while (i < parts.size) {
                val tok = parts[i]
                when {
                    tok == "-p" || tok == "--ports" -> {
                        val rawPorts = parts.getOrNull(++i)
                            ?: return PortScanCommandParseResult.Error("Missing argument for $tok", hasIpv6, hasIpv4)
                        explicitPortsSpec = rawPorts
                    }
                    tok.startsWith("--ports=") -> {
                        explicitPortsSpec = tok.substringAfter('=')
                    }
                    tok == "-u" || tok == "--udp" -> {
                        protocol = PortScannerProtocol.UDP
                    }
                    tok == "-t" -> {
                        val rawT = parts.getOrNull(++i)
                            ?: return PortScanCommandParseResult.Error("Missing argument for -t", hasIpv6, hasIpv4)
                        explicitTimeoutSec = rawT.toIntOrNull()?.takeIf { it > 0 }
                            ?: return PortScanCommandParseResult.Error("Invalid timeout value '$rawT'", hasIpv6, hasIpv4)
                    }
                    tok == "--" -> {
                        positional.addAll(parts.subList(i + 1, parts.size))
                        break
                    }
                    tok.startsWith("-") -> {
                        return PortScanCommandParseResult.Error("Unsupported port-scan flag: $tok", hasIpv6, hasIpv4)
                    }
                    else -> {
                        positional.add(tok)
                    }
                }
                i++
            }

            val (portsSpec, rawHost) = if (explicitPortsSpec != null) {
                if (positional.size != 1) {
                    return PortScanCommandParseResult.Error(
                        "Usage: port-scan [-p ports] [-u|--udp] [-t timeout] [--ipv4|--ipv6] <host>",
                        hasIpv6,
                        hasIpv4,
                    )
                }
                explicitPortsSpec to positional[0]
            } else {
                when (positional.size) {
                    1 -> "22" to positional[0]
                    2 -> positional[0] to positional[1]
                    else -> return PortScanCommandParseResult.Error(
                        "Usage: port-scan [-p ports] [-u|--udp] [-t timeout] [--ipv4|--ipv6] <host>",
                        hasIpv6,
                        hasIpv4,
                    )
                }
            }

            val host = HostValidator.validateTargetHost(rawHost).getOrElse { err ->
                return PortScanCommandParseResult.Error(err.message ?: "Invalid host '$rawHost'", hasIpv6, hasIpv4)
            }

            val parsedPorts = when (val res = PortSpecParser.parse(portsSpec)) {
                is PortSpecParseResult.Valid -> res
                is PortSpecParseResult.Invalid -> {
                    return PortScanCommandParseResult.Error(res.error.toDiagnosticMessage(), hasIpv6, hasIpv4)
                }
            }

            val connectTimeoutMs = explicitTimeoutSec?.times(1000)
                ?: if (protocol == PortScannerProtocol.UDP) 1000 else 2000

            return PortScanCommandParseResult.Success(
                host = host,
                ports = parsedPorts.ports,
                canonicalPortsSpec = parsedPorts.canonicalSpec,
                protocol = protocol,
                connectTimeoutMs = connectTimeoutMs,
                isIpv6 = hasIpv6,
                isForcedIpv4 = hasIpv4,
                dnsServerSpec = dnsParsed.spec,
            )
        }

        internal sealed class NtpCommandParseResult {
            data class Success(
                val server: String,
                val port: Int,
                val isIpv6: Boolean,
                val isForcedIpv4: Boolean = false,
                val dnsServerSpec: DnsServerSpec? = null,
            ) : NtpCommandParseResult() {
                internal val addressFamily: DnsAddressFamily
                    get() = when {
                        isIpv6 -> DnsAddressFamily.IPV6_ONLY
                        isForcedIpv4 -> DnsAddressFamily.IPV4_ONLY
                        else -> DnsAddressFamily.SYSTEM
                    }
            }

            data class Error(
                val message: String,
                val isIpv6: Boolean,
                val isForcedIpv4: Boolean = false,
            ) : NtpCommandParseResult()
        }

        internal sealed class TracertCommandParseResult {
            data class Success(
                val host: String,
                val maxHops: Int,
                val isIpv6: Boolean,
                val isForcedIpv4: Boolean = false,
                val dnsServerSpec: DnsServerSpec? = null,
            ) : TracertCommandParseResult() {
                internal val addressFamily: DnsAddressFamily
                    get() = when {
                        isIpv6 -> DnsAddressFamily.IPV6_ONLY
                        isForcedIpv4 -> DnsAddressFamily.IPV4_ONLY
                        else -> DnsAddressFamily.SYSTEM
                    }
            }

            data class Error(
                val message: String,
                val isIpv6: Boolean,
                val isForcedIpv4: Boolean = false,
            ) : TracertCommandParseResult()
        }

        internal sealed class DigCommandParseResult {
            data class Success(
                val server: String,
                val fqdn: String,
                val recordTypes: List<DigRecordType> = DigRecordType.DEFAULT_SELECTION,
                val hasExplicitServer: Boolean = false,
                val dnsServerSpec: DnsServerSpec? = null,
            ) : DigCommandParseResult()

            data class Error(val message: String) : DigCommandParseResult()
        }

        /**
         * Parses `dig [@server] [--dns-server ip[:port]] [-t N] [--type MX,TXT] <fqdn> [TYPE...]` in any flag order.
         * Keeps `-t N` strictly for timeout seconds (failing fast if given a record type like `-t MX`)
         * and defaults to [DigRecordType.DEFAULT_SELECTION] (`A + AAAA`) when omitted.
         *
         * Co-occurring `@server` and `--dns-server` are normalized via [DnsServerSpec.parse]:
         * allowed if they resolve to the exact same `(address, port)`; fails fast on mismatch or FQDN `@server`.
         */
        internal fun parseDigCommandFull(cmd: String): DigCommandParseResult {
            val rawParts = cmd.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (rawParts.isEmpty()) return DigCommandParseResult.Error("Missing target FQDN for dig")

            val dnsParsed = when (val d = extractDnsServerFlag(rawParts)) {
                is DnsServerFlagParseResult.Success -> d
                is DnsServerFlagParseResult.Error -> return DigCommandParseResult.Error(d.message)
            }
            val parts = dnsParsed.cleanParts
            val flagDnsSpec = dnsParsed.spec

            var server: String? = null
            val positional = mutableListOf<String>()
            val explicitTypes = mutableListOf<DigRecordType>()

            fun parseTypeList(rawList: String): Result<List<DigRecordType>> {
                val items = rawList.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                if (items.isEmpty()) {
                    return Result.failure(IllegalArgumentException("Missing record types for --type"))
                }
                val resolved = mutableListOf<DigRecordType>()
                for (item in items) {
                    val mapped = DigRecordType.parseOrNull(item)
                        ?: return Result.failure(
                            IllegalArgumentException(
                                "Unsupported DIG record type '$item'. Supported: " +
                                    DigRecordType.entries.joinToString(", ") { it.displayName }
                            )
                        )
                    resolved.add(mapped)
                }
                return Result.success(resolved)
            }

            var i = 1
            while (i < parts.size) {
                val tok = parts[i]
                when {
                    tok == "-t" -> {
                        val rawTimeout = parts.getOrNull(++i)
                            ?: return DigCommandParseResult.Error("Missing timeout seconds for -t")
                        val seconds = rawTimeout.toIntOrNull()?.takeIf { it > 0 }
                        if (seconds == null) {
                            val hint = if (DigRecordType.parseOrNull(rawTimeout) != null) {
                                " (use --type $rawTimeout for record types)"
                            } else {
                                ""
                            }
                            return DigCommandParseResult.Error(
                                "Invalid -t timeout '$rawTimeout'$hint"
                            )
                        }
                    }
                    tok == "--type" || tok == "--types" -> {
                        val rawList = parts.getOrNull(++i)
                            ?: return DigCommandParseResult.Error("Missing record types for $tok")
                        val parsedTypes = parseTypeList(rawList)
                            .getOrElse { return DigCommandParseResult.Error(it.message ?: "Invalid record types") }
                        explicitTypes.addAll(parsedTypes)
                    }
                    tok.startsWith("--type=", ignoreCase = true) || tok.startsWith("--types=", ignoreCase = true) -> {
                        val rawList = tok.substringAfter('=')
                        val parsedTypes = parseTypeList(rawList)
                            .getOrElse { return DigCommandParseResult.Error(it.message ?: "Invalid record types") }
                        explicitTypes.addAll(parsedTypes)
                    }
                    tok.startsWith("@") -> {
                        val host = tok.substring(1).trim()
                        if (host.isEmpty()) {
                            return DigCommandParseResult.Error("Missing DNS server host after '@'")
                        }
                        val validServer = HostValidator.validateDnsServerHost(host).getOrElse { err ->
                            return DigCommandParseResult.Error(err.message ?: "Invalid DNS server '$host'")
                        }
                        server = validServer
                    }
                    tok == "--" -> {
                        positional.addAll(parts.subList(i + 1, parts.size))
                        break
                    }
                    tok.startsWith("-") -> {
                        return DigCommandParseResult.Error("Unknown option '$tok' for dig")
                    }
                    else -> {
                        positional.add(tok)
                    }
                }
                i++
            }

            val rawFqdn = positional.firstOrNull()
                ?: return DigCommandParseResult.Error("Missing target FQDN for dig")
            val fqdn = HostValidator.validateTargetHost(rawFqdn).getOrElse { err ->
                return DigCommandParseResult.Error(err.message ?: "Invalid FQDN '$rawFqdn'")
            }

            for (extra in positional.drop(1)) {
                val mapped = DigRecordType.parseOrNull(extra)
                    ?: return DigCommandParseResult.Error("Unexpected argument '$extra' in dig command")
                explicitTypes.add(mapped)
            }

            if (server != null && flagDnsSpec != null) {
                val atSpec = DnsServerSpec.parse(server, DnsServerSource.COMMAND_FLAG)
                if (atSpec == null || !atSpec.sameEndpointAs(flagDnsSpec)) {
                    return DigCommandParseResult.Error(
                        "Conflicting DNS servers in dig command: @$server and --dns-server ${flagDnsSpec.displayString}"
                    )
                }
            }

            val finalTypes = if (explicitTypes.isEmpty()) {
                DigRecordType.DEFAULT_SELECTION
            } else {
                DigRecordType.canonicalOrder(explicitTypes)
            }
            val effectiveServer = server ?: flagDnsSpec?.displayString ?: "8.8.8.8"
            return DigCommandParseResult.Success(
                server = effectiveServer,
                fqdn = fqdn,
                recordTypes = finalTypes,
                hasExplicitServer = server != null || flagDnsSpec != null,
                dnsServerSpec = flagDnsSpec,
            )
        }

        /**
         * Parses `dig [@server] [-t N] <fqdn>` or `dig <fqdn> [@server] [-t N]`
         * returning `(server, fqdn)` (preserved for legacy compatibility).
         */
        internal fun parseDigCommand(cmd: String): Pair<String, String> {
            val parts = cmd.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (parts.isEmpty()) return "8.8.8.8" to ""

            val args = mutableListOf<String>()
            var i = 1
            while (i < parts.size) {
                if (parts[i] == "-t" && i + 1 < parts.size) {
                    i += 2
                } else {
                    args.add(parts[i])
                    i++
                }
            }

            val serverIdx = args.indexOfFirst { it.startsWith("@") }
            return if (serverIdx >= 0 && (serverIdx > 0 || serverIdx + 1 < args.size)) {
                val serverHost = args[serverIdx].substring(1)
                val fqdn = if (serverIdx == 0) args[serverIdx + 1] else args[serverIdx - 1]
                serverHost to fqdn
            } else {
                "8.8.8.8" to (args.lastOrNull() ?: parts.last())
            }
        }

        /**
         * Parses `ntp [--ipv4|--ipv6] [-p port] [-t timeout] [server]` in any flag order.
         * Fails fast on missing/invalid `-p` / `--port` values.
         */
        internal fun parseNtpCommand(cmd: String): NtpCommandParseResult {
            val rawParts = cmd.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            val dnsParsed = when (val d = extractDnsServerFlag(rawParts)) {
                is DnsServerFlagParseResult.Success -> d
                is DnsServerFlagParseResult.Error ->
                    return NtpCommandParseResult.Error(d.message, isIpv6 = false)
            }
            val (addressFamily, parts) = extractAddressFamilyFlags(dnsParsed.cleanParts)
            if (addressFamily == null) {
                return NtpCommandParseResult.Error(ERROR_CONFLICTING_IP_FAMILY, isIpv6 = false)
            }
            val hasIpv6 = addressFamily == DnsAddressFamily.IPV6_ONLY
            val hasIpv4 = addressFamily == DnsAddressFamily.IPV4_ONLY

            var port = 123
            var server: String? = null
            var i = 1
            while (i < parts.size) {
                val tok = parts[i]
                when {
                    tok == "-p" || tok == "--port" -> {
                        val rawPort = parts.getOrNull(++i)
                            ?: return NtpCommandParseResult.Error("Missing argument for $tok", hasIpv6, hasIpv4)
                        val parsedPort = rawPort.toIntOrNull()?.takeIf { it in 1..65535 }
                            ?: return NtpCommandParseResult.Error("Invalid NTP port '$rawPort' (must be 1-65535)", hasIpv6, hasIpv4)
                        port = parsedPort
                    }
                    tok.startsWith("--port=") -> {
                        val rawPort = tok.substringAfter('=')
                        val parsedPort = rawPort.toIntOrNull()?.takeIf { it in 1..65535 }
                            ?: return NtpCommandParseResult.Error("Invalid NTP port '$rawPort' (must be 1-65535)", hasIpv6, hasIpv4)
                        port = parsedPort
                    }
                    tok == "-t" -> {
                        if (i + 1 < parts.size) {
                            i++
                        } else {
                            return NtpCommandParseResult.Error("Missing argument for -t", hasIpv6, hasIpv4)
                        }
                    }
                    tok == "--" -> {
                        val rest = parts.subList(i + 1, parts.size)
                        if (rest.isEmpty()) {
                            return NtpCommandParseResult.Error("Missing server host after '--'", hasIpv6, hasIpv4)
                        }
                        if (server != null || rest.size > 1) {
                            return NtpCommandParseResult.Error("Unexpected extra argument: ${rest.last()}", hasIpv6, hasIpv4)
                        }
                        server = rest[0]
                        break
                    }
                    tok.startsWith("-") -> {
                        return NtpCommandParseResult.Error("Unsupported ntp flag: $tok", hasIpv6, hasIpv4)
                    }
                    else -> {
                        if (server == null) {
                            server = tok
                        } else {
                            return NtpCommandParseResult.Error("Unexpected extra argument: $tok", hasIpv6, hasIpv4)
                        }
                    }
                }
                i++
            }

            val validatedServer = HostValidator.validateTargetHost(server ?: "pool.ntp.org").getOrElse { err ->
                return NtpCommandParseResult.Error(err.message ?: "Invalid NTP server", hasIpv6, hasIpv4)
            }

            return NtpCommandParseResult.Success(
                server = validatedServer,
                port = port,
                isIpv6 = hasIpv6,
                isForcedIpv4 = hasIpv4,
                dnsServerSpec = dnsParsed.spec,
            )
        }

        /**
         * Parses `tracert [-m maxHops] [-t timeout] [--ipv4|--ipv6] [--dns-server ip[:port]] <host>`.
         *
         * Precedence for `maxHops`:
         * 1. Explicit `-m` / `--max-hops` (`1..255`, fail-fast on invalid/missing value).
         * 2. Legacy `-t N` when `-m` is omitted (`1..255` clamped or default `30` if invalid).
         * 3. Default `30` hops (never falls back to coroutine `timeoutMs`).
         */
        internal fun parseTracertCommand(cmd: String): TracertCommandParseResult {
            val rawParts = cmd.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            val dnsParsed = when (val d = extractDnsServerFlag(rawParts)) {
                is DnsServerFlagParseResult.Success -> d
                is DnsServerFlagParseResult.Error ->
                    return TracertCommandParseResult.Error(d.message, isIpv6 = false)
            }
            val (addressFamily, parts) = extractAddressFamilyFlags(dnsParsed.cleanParts)
            if (addressFamily == null) {
                return TracertCommandParseResult.Error(ERROR_CONFLICTING_IP_FAMILY, isIpv6 = false)
            }
            val hasIpv6 = addressFamily == DnsAddressFamily.IPV6_ONLY
            val hasIpv4 = addressFamily == DnsAddressFamily.IPV4_ONLY

            var explicitMaxHops: Int? = null
            var legacyTHops: Int? = null
            var host: String? = null
            var legacyNumericFlag: String? = null
            val legacyNumericHopRegex = Regex("^-[0-9]+$")
            var i = 1
            while (i < parts.size) {
                val tok = parts[i]
                when {
                    tok == "--" -> {
                        val afterDashDash = parts.getOrNull(++i)
                            ?: return TracertCommandParseResult.Error(
                                "Usage: tracert [-m maxHops] [-t timeout] [--ipv4|--ipv6] <host>",
                                hasIpv6,
                                hasIpv4,
                            )
                        if (host == null) {
                            host = afterDashDash
                        }
                        break
                    }
                    tok == "-m" || tok == "--max-hops" -> {
                        val rawHops = parts.getOrNull(++i)
                            ?: return TracertCommandParseResult.Error("Missing argument for $tok", hasIpv6, hasIpv4)
                        val parsedHops = rawHops.toIntOrNull()?.takeIf { it in 1..255 }
                            ?: return TracertCommandParseResult.Error("Invalid max hops '$rawHops' (must be 1-255)", hasIpv6, hasIpv4)
                        explicitMaxHops = parsedHops
                    }
                    tok.startsWith("--max-hops=") -> {
                        val rawHops = tok.substringAfter('=')
                        val parsedHops = rawHops.toIntOrNull()?.takeIf { it in 1..255 }
                            ?: return TracertCommandParseResult.Error("Invalid max hops '$rawHops' (must be 1-255)", hasIpv6, hasIpv4)
                        explicitMaxHops = parsedHops
                    }
                    tok == "-t" -> {
                        val rawT = parts.getOrNull(i + 1)
                        if (rawT != null) {
                            if (legacyTHops == null) {
                                legacyTHops = rawT.toIntOrNull()?.takeIf { it > 0 }?.coerceAtMost(255)
                            }
                            i++
                        }
                    }
                    tok.startsWith("-") -> {
                        if (legacyNumericHopRegex.matches(tok)) {
                            // Preserve compatibility with legacy flags such as "-5" in bundled sample files
                            // when a valid non-flag host is also supplied.
                            if (legacyNumericFlag == null) legacyNumericFlag = tok
                        } else {
                            return TracertCommandParseResult.Error(
                                HostValidator.diagnosticMessage(tok, HostValidationFailureReason.LEADING_HYPHEN),
                                hasIpv6,
                                hasIpv4,
                            )
                        }
                    }
                    else -> {
                        if (host == null) {
                            host = tok
                        }
                    }
                }
                i++
            }

            if (host == null && legacyNumericFlag != null) {
                return TracertCommandParseResult.Error(
                    HostValidator.diagnosticMessage(legacyNumericFlag, HostValidationFailureReason.LEADING_HYPHEN),
                    hasIpv6,
                    hasIpv4,
                )
            }

            val rawHost = host
                ?: return TracertCommandParseResult.Error(
                    "Usage: tracert [-m maxHops] [-t timeout] [--ipv4|--ipv6] <host>",
                    hasIpv6,
                    hasIpv4,
                )

            val resolvedHost = HostValidator.validateTargetHost(rawHost).getOrElse { err ->
                return TracertCommandParseResult.Error(
                    err.message ?: "Invalid host '$rawHost'",
                    hasIpv6,
                    hasIpv4,
                )
            }

            val maxHops = explicitMaxHops ?: legacyTHops ?: 30
            return TracertCommandParseResult.Success(
                host = resolvedHost,
                maxHops = maxHops,
                isIpv6 = hasIpv6,
                isForcedIpv4 = hasIpv4,
                dnsServerSpec = dnsParsed.spec,
            )
        }

        /** Strips surrounding matching single/double quotes or unclosed leading quote. */
        fun stripCommentQuotes(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            if (trimmed.length >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
                return trimmed.substring(1, trimmed.length - 1).trim()
            }
            if (trimmed.length >= 2 && trimmed.startsWith("'") && trimmed.endsWith("'")) {
                return trimmed.substring(1, trimmed.length - 1).trim()
            }
            if (trimmed.startsWith("\"") || trimmed.startsWith("'")) {
                var unquoted = trimmed.substring(1).trim()
                if (unquoted.endsWith("\"") || unquoted.endsWith("'")) {
                    unquoted = unquoted.substring(0, unquoted.length - 1).trim()
                }
                return unquoted
            }
            return trimmed
        }
    }
}
