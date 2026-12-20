package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import android.os.Environment
import io.github.mobilutils.ntp_dig_ping_more.deviceinfo.SystemInfoRepository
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
import java.net.UnknownHostException
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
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
 * Result of executing a single bulk command.
 */
sealed class BulkCommandResult {
    abstract val commandName: String
    abstract val command: String
    abstract val isProxyfied: Boolean
    abstract val isIpv6: Boolean
    abstract val originalCommand: String?
    open val isForcedIpv4: Boolean get() = false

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
            }
        }
}

data class BulkCommandSuccess(
    override val commandName: String,
    override val command: String,
    val outputLines: List<String>,
    val durationMs: Long,
    override val isProxyfied: Boolean = false,
    override val isIpv6: Boolean = false,
    override val originalCommand: String? = null,
    override val isForcedIpv4: Boolean = false,
) : BulkCommandResult()

data class BulkCommandError(
    override val commandName: String,
    override val command: String,
    val errorMessage: String,
    override val isProxyfied: Boolean = false,
    override val isIpv6: Boolean = false,
    override val originalCommand: String? = null,
    override val isForcedIpv4: Boolean = false,
) : BulkCommandResult()

data class BulkCommandTimeout(
    override val commandName: String,
    override val command: String,
    override val isProxyfied: Boolean = false,
    override val isIpv6: Boolean = false,
    override val originalCommand: String? = null,
    override val isForcedIpv4: Boolean = false,
) : BulkCommandResult()

data class BulkCommandClosed(
    override val commandName: String,
    override val command: String,
    val outputLines: List<String>,
    val durationMs: Long,
    override val isProxyfied: Boolean = false,
    override val isIpv6: Boolean = false,
    override val originalCommand: String? = null,
    override val isForcedIpv4: Boolean = false,
) : BulkCommandResult()


/**
 * Result for commands that completed but surfaced a warning (e.g. expired or untrusted certificate).
 * The command itself succeeded — the warning is about the certificate's trust status.
 */
data class BulkCommandWarning(
    override val commandName: String,
    override val command: String,
    val outputLines: List<String>,
    val durationMs: Long,
    override val isProxyfied: Boolean = false,
    override val isIpv6: Boolean = false,
    override val originalCommand: String? = null,
    override val isForcedIpv4: Boolean = false,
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

    /**
     * Validates whether [rawPath] can be written to. If not, suggests a fallback path.
     *
     * @return `OutputFileValid(path)` if writable, or `OutputFileInvalid(original, suggested)` if not.
     */
    fun validateOutputFile(rawPath: String): OutputFileValidationResult {
        val expanded = expandTilde(rawPath)

        // Try to create parent dirs and a test file
        val parent = File(expanded).parentFile
        val canCreateDirs = parent?.mkdirs() == true || parent?.exists() == true
        if (!canCreateDirs) {
            val suggested = suggestFallbackPath(rawPath)
            return OutputFileValidationResult.Invalid(rawPath, suggested)
        }

        val testFile = File(expanded)
        val canWrite = try {
            testFile.createNewFile() && testFile.canWrite()
        } catch (_: Exception) {
            false
        }

        return if (canWrite) {
            // Clean up the test file
            runCatching { testFile.delete() }
            OutputFileValidationResult.Valid(expanded)
        } else {
            val suggested = suggestFallbackPath(rawPath)
            OutputFileValidationResult.Invalid(rawPath, suggested)
        }
    }

    /** Suggests a fallback writable path using the app's private directory. */
    private fun suggestFallbackPath(rawPath: String): String {
        val privateDir = appContext?.applicationContext?.filesDir?.absolutePath
             ?: Environment.getExternalStorageDirectory().absolutePath
        val bulkDir = "$privateDir/BulkActions"
        val fileName = rawPath.substringAfterLast("/")
        return "$bulkDir/$fileName"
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
        bulkProxyResolver = pacUrl?.let { buildProxyResolver(it, forceLogging) }
    }

    /**
     * Clears the proxy resolver. Call after bulk execution completes.
     */
    fun clearProxyResolver() {
        bulkProxyResolver = null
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
                if (cancellationToken.get()) {
                    results.add(BulkCommandTimeout(name, displayCmd))
                    return@forEachIndexed
                }

                onProgress?.invoke(BulkProgress(index, total, name, displayCmd))

                // Per-command timeout overrides config-level timeout
                val commandTimeoutMs = BulkConfigParser.extractCommandTimeout(cmd) ?: defaultTimeoutMs
                val outerTimeoutMs = BulkConfigParser.outerTimeoutWithGrace(cmd, commandTimeoutMs)

                val result = withTimeoutOrNull(outerTimeoutMs) {
                    executeSingleCommand(name, cmd, commandTimeoutMs)
                }

                val finalResult = result ?: BulkCommandTimeout(name, displayCmd)
                results.add(finalResult)
            }
        } finally {
            bulkProxyResolver = null
            clearDnsServer()
        }

        return results
    }

    suspend fun executeSingleCommand(name: String, cmd: String, timeoutMs: Long? = null): BulkCommandResult {
        val trimmed = cmd.trim()
        val parts = trimmed.split(Regex("\\s+"))
        val prefix = parts.firstOrNull()?.lowercase() ?: ""

        val dispatch: suspend () -> BulkCommandResult = {
            when {
                prefix == "ping"            -> executePing(name, trimmed, parts, timeoutMs)
                prefix == "dig"             -> executeDig(name, trimmed, timeoutMs)
                prefix == "ntp"             -> executeNtp(name, trimmed, timeoutMs)
                prefix == "port-scan"       -> executePortScan(name, trimmed, timeoutMs)
                prefix == "checkcert"       -> executeCheckcert(name, trimmed, timeoutMs)
                prefix == "curl"            -> executeCurl(name, trimmed, timeoutMs)
                prefix == "device-info"     -> executeDeviceInfo(name, trimmed)
                prefix == "tracert"         -> executeTracert(name, trimmed, timeoutMs)
                prefix == "google-timesync" -> executeGoogleTimeSync(name, trimmed, timeoutMs)
                prefix == "lan-scan"        -> executeLanScan(name, trimmed, timeoutMs)
                prefix == "sleep"           -> executeSleep(name, trimmed, timeoutMs)
                prefix == "comment"         -> executeComment(name, trimmed)
                else                        -> executeRaw(name, trimmed, timeoutMs)
            }
        }
        return if (timeoutMs != null) {
            withContext(DnsTimeoutBudget(timeoutMs)) { dispatch() }
        } else {
            dispatch()
        }
    }

    // ── ping ───────────────────────────────────────────────────────

    private suspend fun executePing(name: String, cmd: String, rawParts: List<String>, timeoutMs: Long?): BulkCommandResult {
        return withContext(Dispatchers.IO) {
            val dnsParsed = when (val d = extractDnsServerFlag(rawParts)) {
                is DnsServerFlagParseResult.Success -> d
                is DnsServerFlagParseResult.Error -> return@withContext BulkCommandError(name, cmd, d.message)
            }
            val (addressFamily, parts) = extractAddressFamilyFlags(dnsParsed.cleanParts)
            if (addressFamily == null) {
                return@withContext BulkCommandError(name, cmd, ERROR_CONFLICTING_IP_FAMILY)
            }
            val hasIpv6 = addressFamily == DnsAddressFamily.IPV6_ONLY
            var forcedIpv4 = false
            try {
                checkDeviceAddressFamily(name, cmd, addressFamily)?.let { return@withContext it }

                val t0 = System.currentTimeMillis()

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

                // Host = first non-flag argument after skipping flag-value pairs (works regardless of -t position)
                val host = run {
                    var i = 1
                    val flags = setOf("-c", "-t", "-W", "-i", "-I", "-D", "-S", "-p", "-f", "-q", "-C", "-N", "-R", "-r", "-l", "-L", "-M", "-n", "-O", "-s", "-T", "-v")
                    while (i < parts.size) {
                        if (parts[i] in flags && i + 1 < parts.size) i += 2
                        else if (parts[i].startsWith("-")) i++
                        else break
                    }
                    parts.getOrNull(i) ?: parts.last()
                }

                forcedIpv4 = DnsResolutionHelper.isEffectiveForcedIpv4(host, addressFamily)
                val scopedResolver = scopedHostResolver(dnsParsed.spec, timeoutMs)
                val activeDns = scopedResolver.safeActiveDnsServer()
                val literalAddr = DnsResolutionHelper.parseLiteralAddress(host)
                val resolvedTarget = if (addressFamily != DnsAddressFamily.SYSTEM || literalAddr != null || activeDns != null) {
                    try {
                        scopedResolver.resolve(host, addressFamily)
                    } catch (e: NoIpv4NetworkException) {
                        return@withContext deviceAddressFamilyMissingError(name, cmd, DnsAddressFamily.IPV4_ONLY)
                    } catch (e: NoIpv6NetworkException) {
                        return@withContext deviceAddressFamilyMissingError(name, cmd, DnsAddressFamily.IPV6_ONLY)
                    } catch (e: UnknownHostException) {
                        return@withContext BulkCommandError(
                            commandName = name,
                            command = cmd,
                            errorMessage = e.message ?: ERROR_UNKNOWN_HOST,
                            isIpv6 = hasIpv6,
                            isForcedIpv4 = forcedIpv4,
                        )
                    }
                } else {
                    null
                }
                val pingTarget = resolvedTarget?.hostAddress ?: host
                val isIpv6Target = resolvedTarget is Inet6Address

                val pingArgs = mutableListOf(if (isIpv6Target) "ping6" else "ping", "-c", count.toString())
                if (timeout > 0) {
                    pingArgs.add("-W")
                    pingArgs.add(timeout.toString())
                }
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
                val duration = System.currentTimeMillis() - t0

                val lines = buildList {
                    add("[${timestampFmt.format(LocalDateTime.now())}] $cmd")
                    add("[${timestampFmt.format(LocalDateTime.now())}] Status: ${if (exitCode == 0) "SUCCESS" else "FAILED"} (${duration}ms)")
                    if (activeDns != null && literalAddr == null && resolvedTarget?.hostAddress != null) {
                        add("Resolved $host -> ${resolvedTarget.hostAddress} via ${activeDns.formatTrace()}")
                    }
                    addAll(output)
                }

                when (exitCode) {
                    0 -> BulkCommandSuccess(name, cmd, lines, duration, isIpv6 = hasIpv6, isForcedIpv4 = forcedIpv4)
                    else -> BulkCommandError(name, cmd, lines.lastOrNull() ?: ERROR_UNKNOWN, isIpv6 = hasIpv6, isForcedIpv4 = forcedIpv4)
                 }
            } catch (e: Exception) {
                BulkCommandError(name, cmd, e.message ?: ERROR_UNKNOWN, isIpv6 = hasIpv6, isForcedIpv4 = forcedIpv4)
            }
        }
    }

    // ── dig ───────────────────────────────────────────────────────────────

    private suspend fun executeDig(name: String, cmd: String, timeoutMs: Long?): BulkCommandResult {
        return withContext(Dispatchers.IO) {
            try {
                val t0 = System.currentTimeMillis()
                val parsed = when (val p = parseDigCommandFull(cmd)) {
                    is DigCommandParseResult.Success -> p
                    is DigCommandParseResult.Error -> return@withContext BulkCommandError(name, cmd, p.message)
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

                val result = if (effectiveSource != null) {
                    digRepo.resolve(effectiveServer, parsed.fqdn, parsed.recordTypes, effectiveSource)
                } else if (parsed.recordTypes == DigRecordType.DEFAULT_SELECTION) {
                    digRepo.resolve(effectiveServer, parsed.fqdn)
                } else {
                    digRepo.resolve(effectiveServer, parsed.fqdn, parsed.recordTypes)
                }
                val duration = System.currentTimeMillis() - t0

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
                    is DigResult.Success -> BulkCommandSuccess(name, cmd, lines, duration)
                    is DigResult.NoMatchingRecords -> BulkCommandWarning(name, cmd, lines, duration)
                    else -> BulkCommandError(name, cmd, lines.lastOrNull() ?: ERROR_UNKNOWN)
                }
            } catch (e: Exception) {
                BulkCommandError(name, cmd, e.message ?: ERROR_UNKNOWN)
            }
        }
    }

    // ── ntp ─────────────────────────────────────────────────────────────────

    private fun checkDeviceAddressFamily(
        name: String,
        cmd: String,
        addressFamily: DnsAddressFamily,
    ): BulkCommandError? = when (addressFamily) {
        DnsAddressFamily.IPV6_ONLY ->
            if (!hostResolver.hasDeviceIpv6Address()) deviceAddressFamilyMissingError(name, cmd, addressFamily) else null
        DnsAddressFamily.IPV4_ONLY ->
            if (!hostResolver.hasDeviceIpv4Address()) deviceAddressFamilyMissingError(name, cmd, addressFamily) else null
        DnsAddressFamily.SYSTEM -> null
    }

    private fun deviceAddressFamilyMissingError(
        name: String,
        cmd: String,
        addressFamily: DnsAddressFamily,
    ): BulkCommandError = when (addressFamily) {
        DnsAddressFamily.IPV6_ONLY -> BulkCommandError(
            commandName = name,
            command = cmd,
            errorMessage = "Device has no routable IPv6 address (only has an IPv4 address)",
            isIpv6 = true,
        )
        DnsAddressFamily.IPV4_ONLY -> BulkCommandError(
            commandName = name,
            command = cmd,
            errorMessage = "Device has no routable IPv4 address (only has an IPv6 address)",
            isForcedIpv4 = true,
        )
        DnsAddressFamily.SYSTEM -> BulkCommandError(name, cmd, ERROR_UNKNOWN)
    }

    private suspend fun executeNtp(name: String, cmd: String, timeoutMs: Long?): BulkCommandResult {
        return withContext(Dispatchers.IO) {
            val parsed = when (val p = parseNtpCommand(cmd)) {
                is NtpCommandParseResult.Error ->
                    return@withContext BulkCommandError(
                        commandName = name,
                        command = cmd,
                        errorMessage = p.message,
                        isIpv6 = p.isIpv6,
                        isForcedIpv4 = p.isForcedIpv4,
                    )
                is NtpCommandParseResult.Success -> p
            }
            val addressFamily = parsed.addressFamily
            val hasIpv6 = parsed.isIpv6
            val forcedIpv4 = DnsResolutionHelper.isEffectiveForcedIpv4(parsed.server, addressFamily)
            try {
                checkDeviceAddressFamily(name, cmd, addressFamily)?.let { return@withContext it }

                val t0 = System.currentTimeMillis()
                val scopedResolver = scopedHostResolver(parsed.dnsServerSpec, timeoutMs)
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
                val duration = System.currentTimeMillis() - t0

                val lines = buildList {
                    add("[${timestampFmt.format(LocalDateTime.now())}] $cmd")
                    when (result) {
                        is NtpResult.Success -> {
                            add("[${timestampFmt.format(LocalDateTime.now())}] Status: SUCCESS (${duration}ms)")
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
                    is NtpResult.Success -> BulkCommandSuccess(name, cmd, lines, duration, isIpv6 = hasIpv6, isForcedIpv4 = forcedIpv4)
                    else -> BulkCommandError(name, cmd, lines.lastOrNull() ?: ERROR_UNKNOWN, isIpv6 = hasIpv6, isForcedIpv4 = forcedIpv4)
                 }
            } catch (e: Exception) {
                BulkCommandError(name, cmd, e.message ?: ERROR_UNKNOWN, isIpv6 = hasIpv6, isForcedIpv4 = forcedIpv4)
            }
        }
    }

    // ── port-scan (formerly nmap) ───────────────────────────────────────

    private suspend fun executePortScan(name: String, cmd: String, timeoutMs: Long?): BulkCommandResult {
        return withContext(Dispatchers.IO) {
            val parsed = when (val p = parsePortScanCommand(cmd)) {
                is PortScanCommandParseResult.Error ->
                    return@withContext BulkCommandError(
                        commandName = name,
                        command = cmd,
                        errorMessage = p.message,
                        isIpv6 = p.isIpv6,
                        isForcedIpv4 = p.isForcedIpv4,
                    )
                is PortScanCommandParseResult.Success -> p
            }
            val addressFamily = parsed.addressFamily
            val hasIpv6 = parsed.isIpv6
            val host = parsed.host
            val forcedIpv4 = DnsResolutionHelper.isEffectiveForcedIpv4(host, addressFamily)
            val ports = parsed.ports
            val protocol = parsed.protocol
            val connectTimeout = parsed.connectTimeoutMs
            try {
                checkDeviceAddressFamily(name, cmd, addressFamily)?.let { return@withContext it }

                val t0 = System.currentTimeMillis()
                val scopedResolver = scopedHostResolver(parsed.dnsServerSpec, timeoutMs)

                // Resolve host before scanning (explicitly AAAA-only when --ipv6, A-only when --ipv4)
                val resolvedAddr = try {
                    scopedResolver.resolve(host, addressFamily)
                } catch (e: NoIpv4NetworkException) {
                    return@withContext deviceAddressFamilyMissingError(name, cmd, DnsAddressFamily.IPV4_ONLY)
                } catch (e: NoIpv6NetworkException) {
                    return@withContext deviceAddressFamilyMissingError(name, cmd, DnsAddressFamily.IPV6_ONLY)
                } catch (e: UnknownHostException) {
                    return@withContext BulkCommandError(
                        commandName = name,
                        command = cmd,
                        errorMessage = e.message ?: ERROR_UNKNOWN_HOST,
                        isIpv6 = hasIpv6,
                        isForcedIpv4 = forcedIpv4,
                    )
                }

                val openPorts = mutableListOf<Int>()
                val mutex = Mutex()

                // Limit concurrency to prevent OutOfMemory and Too Many Open Files errors
                val concurrencyLimit = 50
                val chunks = ports.chunked(concurrencyLimit)

                for (chunk in chunks) {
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

                val duration = System.currentTimeMillis() - t0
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
                if (openPorts.isEmpty()) {
                    BulkCommandClosed(name, cmd, lines, duration, isIpv6 = hasIpv6, isForcedIpv4 = forcedIpv4)
                } else {
                    BulkCommandSuccess(name, cmd, lines, duration, isIpv6 = hasIpv6, isForcedIpv4 = forcedIpv4)
                }
            } catch (e: Exception) {
                BulkCommandError(name, cmd, e.message ?: ERROR_UNKNOWN, isIpv6 = hasIpv6, isForcedIpv4 = forcedIpv4)
            }
        }
    }

    // ── checkcert ────────────────────────────────────────────────────────

    private suspend fun executeCheckcert(name: String, cmd: String, timeoutMs: Long?): BulkCommandResult {
        return withContext(Dispatchers.IO) {
            val rawParts = cmd.split(Regex("\\s+"))
            val dnsParsed = when (val d = extractDnsServerFlag(rawParts)) {
                is DnsServerFlagParseResult.Success -> d
                is DnsServerFlagParseResult.Error -> return@withContext BulkCommandError(name, cmd, d.message, isProxyfied = bulkProxyResolver != null)
            }
            val (addressFamily, parts) = extractAddressFamilyFlags(dnsParsed.cleanParts)
            if (addressFamily == null) {
                return@withContext BulkCommandError(name, cmd, ERROR_CONFLICTING_IP_FAMILY)
            }
            val hasIpv6 = addressFamily == DnsAddressFamily.IPV6_ONLY
            var forcedIpv4 = false
            try {
                checkDeviceAddressFamily(name, cmd, addressFamily)?.let { return@withContext it }

                val t0 = System.currentTimeMillis()
                // Parse: checkcert -p port [-t timeout] host
                val portIdx = parts.indexOfFirst { it == "-p" }
                val port = if (portIdx >= 0) parts.getOrNull(portIdx + 1)?.toIntOrNull() ?: 443 else 443
                val host = run {
                    var i = 1
                    val valueFlags = setOf("-p", "-t")
                    while (i < parts.size) {
                        if (parts[i] in valueFlags && i + 1 < parts.size) i += 2
                        else if (parts[i].startsWith("-")) i++
                        else break
                    }
                    parts.getOrNull(i) ?: parts.last()
                }
                forcedIpv4 = DnsResolutionHelper.isEffectiveForcedIpv4(host, addressFamily)

                val scopedResolver = scopedHostResolver(dnsParsed.spec, timeoutMs)
                val effectiveProxy = scopedProxyResolver(dnsParsed.spec, scopedResolver)
                val repo = if (certRepo != null && dnsParsed.spec == null && bulkDnsServer == null && effectiveProxy == null) {
                    certRepo
                } else {
                    HttpsCertRepository(proxyResolver = effectiveProxy, hostResolver = scopedResolver)
                }
                val result = repo.fetchCertificate(host, port, addressFamily)
                val duration = System.currentTimeMillis() - t0

                val lines = mutableListOf<String>()
                var warningResult: BulkCommandWarning? = null
                lines.add("[${timestampFmt.format(LocalDateTime.now())}] $cmd")
                when (result) {
                    is HttpsCertResult.Success -> {
                        lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: SUCCESS (${duration}ms)")
                        lines.add("  Subject: CN=${result.info.subject.cn}")
                        lines.add("  Issuer: CN=${result.info.issuer.cn}")
                        lines.add("  Valid: ${result.info.notBefore} to ${result.info.notAfter}")
                        lines.add("  Days until expiry: ${result.info.daysUntilExpiry}")
                        lines.add("  Serial: ${result.info.serialNumber}")
                        lines.add("  SHA256: ${result.info.sha256Fingerprint}")
                        }
                    is HttpsCertResult.NoNetwork ->
                        lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: NO NETWORK (${duration}ms)")
                    is HttpsCertResult.HostnameUnresolved ->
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
                    is HttpsCertResult.Timeout ->
                        lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: TIMEOUT - ${result.host} (${duration}ms)")
                    is HttpsCertResult.CertExpired -> {
                        lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: CERT EXPIRED (${duration}ms)")
                        result.chain.firstOrNull()?.let {
                            lines.add("  Subject: CN=${it.subject.cn}")
                            lines.add("  Expired: ${it.notAfter}")
                            lines.add("  Days until expiry: ${it.daysUntilExpiry}")
                            }
                        warningResult = BulkCommandWarning(name, cmd, lines, duration)
                        }
                    is HttpsCertResult.UntrustedChain -> {
                        lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: UNTRUSTED - ${result.reason} (${duration}ms)")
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
                        result.chain.firstOrNull()?.let { leaf ->
                            lines.add("  Days until expiry: ${leaf.daysUntilExpiry}")
                        }
                        warningResult = BulkCommandWarning(name, cmd, lines, duration)
                         }
                    is HttpsCertResult.Error ->
                        lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: ERROR - ${result.message} (${duration}ms)")
                    is HttpsCertResult.ProxyError ->
                        lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: PROXY ERROR - ${result.reason} (${duration}ms)")
                    is HttpsCertResult.NoIpv6Network ->
                        lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: ERROR - ${result.message} (${duration}ms)")
                    is HttpsCertResult.NoIpv4Network ->
                        lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: ERROR - ${result.message} (${duration}ms)")
                    }

                val isProxyfied = bulkProxyResolver != null
                when {
                    warningResult != null -> warningResult.copy(isProxyfied = isProxyfied, isIpv6 = hasIpv6, isForcedIpv4 = forcedIpv4)
                    result is HttpsCertResult.Success -> BulkCommandSuccess(name, cmd, lines, duration, isProxyfied = isProxyfied, isIpv6 = hasIpv6, isForcedIpv4 = forcedIpv4)
                    else -> BulkCommandError(name, cmd, lines.lastOrNull() ?: ERROR_UNKNOWN, isProxyfied = isProxyfied, isIpv6 = hasIpv6, isForcedIpv4 = forcedIpv4)
                 }
             } catch (e: Exception) {
                BulkCommandError(name, cmd, e.message ?: ERROR_UNKNOWN, isProxyfied = bulkProxyResolver != null, isIpv6 = hasIpv6, isForcedIpv4 = forcedIpv4)
            }
        }
    }

    // ── curl ────────────────────────────────────────────────────────────

    private suspend fun executeCurl(name: String, cmd: String, timeoutMs: Long?): BulkCommandResult {
        val displayCmd = SensitiveHeaderHelper.maskCurlCommand(cmd)
        val defaultMaxSec = ((timeoutMs ?: 30_000L) / 1000L).toInt().coerceAtLeast(1)
        val parsed = when (val p = BulkCurlCommandParser.parse(cmd, defaultMaxSec)) {
            is BulkCurlParseResult.Error ->
                return BulkCommandError(
                    commandName = name,
                    command = displayCmd,
                    errorMessage = p.message,
                    isProxyfied = bulkProxyResolver != null,
                )
            is BulkCurlParseResult.Success -> p
        }

        val request = parsed.request
        val fallbackForcedIpv4 = DnsResolutionHelper.isEffectiveForcedIpv4(request.host, request.effectiveDnsFamily)
        return withContext(Dispatchers.IO) {
            try {
                checkDeviceAddressFamily(name, displayCmd, request.effectiveDnsFamily)?.let { return@withContext it }

                val cmdFlagSpec = request.dnsServer?.let { DnsServerSpec.parse(it, DnsServerSource.COMMAND_FLAG) }
                val scopedResolver = scopedHostResolver(cmdFlagSpec, timeoutMs)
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
                val formattedLines = BulkCurlCommandParser.formatLinesForBulk(result)

                if (result.curlExitCode != 0) {
                    val errText = if (formattedLines.isNotEmpty()) {
                        formattedLines.joinToString("\n")
                    } else {
                        "curl (${result.curlExitCode}) failed"
                    }
                    return@withContext BulkCommandError(
                        commandName = name,
                        command = displayCmd,
                        errorMessage = errText,
                        isProxyfied = isProxyfied,
                        isIpv6 = isIpv6,
                        isForcedIpv4 = isForcedIpv4,
                    )
                }

                val hasWarning = (result.httpStatus ?: 0) >= 400 ||
                    result.tlsBypassedWarning ||
                    parsed.secureConflictWarning != null

                val statusText = when {
                    parsed.secureConflictWarning != null -> "WARNING (${result.durationMs}ms)"
                    result.tlsBypassedWarning -> "WARNING - TLS bypassed with -k (${result.durationMs}ms)"
                    (result.httpStatus ?: 0) >= 400 -> "WARNING - HTTP ${result.httpStatus} (${result.durationMs}ms)"
                    else -> "SUCCESS - HTTP ${result.httpStatus ?: 0} (${result.durationMs}ms)"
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

                if (hasWarning) {
                    BulkCommandWarning(
                        commandName = name,
                        command = displayCmd,
                        outputLines = lines,
                        durationMs = result.durationMs,
                        isProxyfied = isProxyfied,
                        isIpv6 = isIpv6,
                        isForcedIpv4 = isForcedIpv4,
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
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                BulkCommandError(
                    commandName = name,
                    command = displayCmd,
                    errorMessage = e.message ?: ERROR_UNKNOWN,
                    isProxyfied = bulkProxyResolver != null,
                    isIpv6 = request.forceIpv6,
                    isForcedIpv4 = fallbackForcedIpv4,
                )
            }
        }
    }

    // ── device-info ─────────────────────────────────────────────────────

    private suspend fun executeDeviceInfo(name: String, cmd: String): BulkCommandResult {
        return withContext(Dispatchers.IO) {
            val parts = cmd.trim().split(Regex("\\s+"))
            if (parts.any { it == "--dns-server" || it.startsWith("--dns-server=") }) {
                return@withContext BulkCommandError(
                    name,
                    cmd,
                    "--dns-server is not supported for 'device-info'",
                )
            }
            try {
                val t0 = System.currentTimeMillis()
                val repo = SystemInfoRepository(context)
                val di = repo.getDeviceInfo()
                val activeDnsOverride = bulkDnsServer ?: hostResolver.safeActiveDnsServer()
                val dur = System.currentTimeMillis() - t0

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
                BulkCommandSuccess(name, cmd, lines, dur)
            } catch (e: Exception) {
                BulkCommandError(name, cmd, e.message ?: ERROR_UNKNOWN)
            }
        }
    }

    // ── tracert ─────────────────────────────────────────────────────────

    private suspend fun executeTracert(name: String, cmd: String, timeoutMs: Long?): BulkCommandResult {
        return withContext(Dispatchers.IO) {
            val parsed = when (val p = parseTracertCommand(cmd)) {
                is TracertCommandParseResult.Error ->
                    return@withContext BulkCommandError(
                        commandName = name,
                        command = cmd,
                        errorMessage = p.message,
                        isIpv6 = p.isIpv6,
                        isForcedIpv4 = p.isForcedIpv4,
                    )
                is TracertCommandParseResult.Success -> p
            }
            val addressFamily = parsed.addressFamily
            val hasIpv6 = parsed.isIpv6
            val maxHops = parsed.maxHops
            val host = parsed.host
            val forcedIpv4 = DnsResolutionHelper.isEffectiveForcedIpv4(host, addressFamily)
            try {
                checkDeviceAddressFamily(name, cmd, addressFamily)?.let { return@withContext it }

                val scopedResolver = scopedHostResolver(parsed.dnsServerSpec, timeoutMs)
                val activeDns = scopedResolver.safeActiveDnsServer()
                val literalAddr = DnsResolutionHelper.parseLiteralAddress(host)
                val resolvedTarget = if (addressFamily != DnsAddressFamily.SYSTEM || literalAddr != null || activeDns != null) {
                    try {
                        scopedResolver.resolve(host, addressFamily)
                    } catch (e: NoIpv4NetworkException) {
                        return@withContext deviceAddressFamilyMissingError(name, cmd, DnsAddressFamily.IPV4_ONLY)
                    } catch (e: NoIpv6NetworkException) {
                        return@withContext deviceAddressFamilyMissingError(name, cmd, DnsAddressFamily.IPV6_ONLY)
                    } catch (e: UnknownHostException) {
                        return@withContext BulkCommandError(
                            commandName = name,
                            command = cmd,
                            errorMessage = e.message ?: ERROR_UNKNOWN_HOST,
                            isIpv6 = hasIpv6,
                            isForcedIpv4 = forcedIpv4,
                        )
                    }
                } else {
                    null
                }
                val pingTarget = resolvedTarget?.hostAddress ?: host
                val isIpv6Target = resolvedTarget is Inet6Address

                val t0 = System.currentTimeMillis()
                val out = mutableListOf<String>()
                var dstReached = false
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
                    val num = ttl.toString().padStart(2)
                    try {
                        val proc = if (isIpv6Target) {
                            try {
                                Runtime.getRuntime().exec(
                                    arrayOf("ping6", "-c", "1", "-t", ttl.toString(), "-W", "2", pingTarget)
                                )
                            } catch (_: IOException) {
                                Runtime.getRuntime().exec(
                                    arrayOf("ping", "-6", "-c", "1", "-t", ttl.toString(), "-W", "2", pingTarget)
                                )
                            }
                        } else {
                            Runtime.getRuntime().exec(
                                arrayOf("ping", "-c", "1", "-t", ttl.toString(), "-W", "2", pingTarget)
                            )
                        }
                        val stdout = proc.inputStream.bufferedReader().readText()
                        val stderr = proc.errorStream.bufferedReader().readText()
                        proc.waitFor()
                        val elapsed = System.currentTimeMillis() - t0
                        val combined = stdout + "\n" + stderr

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
                                break
                            }
                            ttlAltRegex.containsMatchIn(combined) -> {
                                val ip = ttlAltRegex.find(combined)!!.groupValues[1].trimEnd(':')
                                out.add("$num  $ip  ${elapsed} ms")
                                hops++
                            }
                            else -> out.add("$num  * * *")
                        }
                    } catch (_: Exception) {
                        out.add("$num  * * *")
                    }
                }

                val dur = System.currentTimeMillis() - t0
                out.add("[${timestampFmt.format(LocalDateTime.now())}] Status: COMPLETE (${dur}ms)")
                out.add("  Reachable hops: $hops, Destination reached: $dstReached")
                BulkCommandSuccess(name, cmd, out, dur, isIpv6 = hasIpv6, isForcedIpv4 = forcedIpv4)
            } catch (e: Exception) {
                BulkCommandError(name, cmd, e.message ?: ERROR_UNKNOWN, isIpv6 = hasIpv6, isForcedIpv4 = forcedIpv4)
            }
        }
    }

    // ── google-timesync ─────────────────────────────────────────────────

    private suspend fun executeGoogleTimeSync(name: String, cmd: String, timeoutMs: Long?): BulkCommandResult {
        return withContext(Dispatchers.IO) {
            val rawParts = cmd.split(Regex("\\s+"))
            val dnsParsed = when (val d = extractDnsServerFlag(rawParts)) {
                is DnsServerFlagParseResult.Success -> d
                is DnsServerFlagParseResult.Error -> return@withContext BulkCommandError(name, cmd, d.message, isProxyfied = bulkProxyResolver != null)
            }
            val (addressFamily, cleanParts) = extractAddressFamilyFlags(dnsParsed.cleanParts)
            if (addressFamily == null) {
                return@withContext BulkCommandError(name, cmd, ERROR_CONFLICTING_IP_FAMILY, isProxyfied = bulkProxyResolver != null)
            }
            val hasIpv6 = addressFamily == DnsAddressFamily.IPV6_ONLY
            var forcedIpv4 = false
            try {
                checkDeviceAddressFamily(name, cmd, addressFamily)?.let { return@withContext it }

                val t0 = System.currentTimeMillis()
                val targetUrl = cleanParts.getOrNull(1)?.takeIf {
                    it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
                } ?: GoogleTimeSyncRepository.DEFAULT_URL
                forcedIpv4 = DnsResolutionHelper.isEffectiveForcedIpv4(targetUrl, addressFamily)

                // Use proxy-aware + custom-DNS-scoped repo
                val scopedResolver = scopedHostResolver(dnsParsed.spec, timeoutMs)
                val effectiveProxy = scopedProxyResolver(dnsParsed.spec, scopedResolver)
                val repo = GoogleTimeSyncRepository(proxyResolver = effectiveProxy, hostResolver = scopedResolver)
                val result = repo.fetchGoogleTime(targetUrl, addressFamily)
                val dur = System.currentTimeMillis() - t0

                val lines = buildList {
                    add("[${timestampFmt.format(LocalDateTime.now())}] $cmd")
                    when (result) {
                        is GoogleTimeSyncResult.Success -> {
                            add("[${timestampFmt.format(LocalDateTime.now())}] Status: SUCCESS (${dur}ms)")
                            add("  Server Time:  ${java.util.Date(result.data.serverTimeMillis)}")
                            add("  RTT:          ${result.data.rttMillis} ms")
                            add("  Offset:       ${result.data.offsetMillis} ms")
                            add("  Corrected:    ${java.util.Date(result.data.correctedServerTimeMillis)}")
                        }
                        is GoogleTimeSyncResult.NoNetwork ->
                            add("[${timestampFmt.format(LocalDateTime.now())}] Status: NO NETWORK (${dur}ms)")
                        is GoogleTimeSyncResult.Timeout ->
                            add("[${timestampFmt.format(LocalDateTime.now())}] Status: TIMEOUT (${dur}ms)")
                        is GoogleTimeSyncResult.HttpError ->
                            add("[${timestampFmt.format(LocalDateTime.now())}] Status: HTTP ${result.code} (${dur}ms)")
                        is GoogleTimeSyncResult.ParseError ->
                            add("[${timestampFmt.format(LocalDateTime.now())}] Status: PARSE ERROR - ${result.message} (${dur}ms)")
                        is GoogleTimeSyncResult.Error ->
                            add("[${timestampFmt.format(LocalDateTime.now())}] Status: ERROR - ${result.message} (${dur}ms)")
                        is GoogleTimeSyncResult.ProxyError ->
                            add("[${timestampFmt.format(LocalDateTime.now())}] Status: PROXY ERROR - ${result.reason} (${dur}ms)")
                    }
                }

                val isProxyfied = bulkProxyResolver != null
                when (result) {
                    is GoogleTimeSyncResult.Success -> BulkCommandSuccess(name, cmd, lines, dur, isProxyfied = isProxyfied, isIpv6 = hasIpv6, isForcedIpv4 = forcedIpv4)
                    else -> BulkCommandError(name, cmd, lines.lastOrNull() ?: ERROR_UNKNOWN, isProxyfied = isProxyfied, isIpv6 = hasIpv6, isForcedIpv4 = forcedIpv4)
                 }
            } catch (e: Exception) {
                BulkCommandError(name, cmd, e.message ?: ERROR_UNKNOWN, isProxyfied = bulkProxyResolver != null, isIpv6 = hasIpv6, isForcedIpv4 = forcedIpv4)
            }
        }
    }

    // ── lan-scan ────────────────────────────────────────────────────────

    private suspend fun executeLanScan(name: String, cmd: String, timeoutMs: Long?): BulkCommandResult {
        return withContext(Dispatchers.IO) {
            val rawParts = cmd.trim().split(Regex("\\s+"))
            val dnsParsed = when (val d = extractDnsServerFlag(rawParts)) {
                is DnsServerFlagParseResult.Success -> d
                is DnsServerFlagParseResult.Error -> return@withContext BulkCommandError(name, cmd, d.message)
            }
            try {
                val t0 = System.currentTimeMillis()
                val repo = LanScannerRepository(context)
                val subnet = repo.getLocalSubnetInfo()
                    ?: return@withContext BulkCommandError(name, cmd, ERROR_NO_WIFI)

                val effectiveDns = effectiveDnsSpec(dnsParsed.spec) ?: hostResolver.safeActiveDnsServer()
                var ptrFailed = false

                val out = mutableListOf<String>()
                out.add("[${timestampFmt.format(LocalDateTime.now())}] $cmd")
                out.add("[${timestampFmt.format(LocalDateTime.now())}] Subnet: ${subnet.cidr}")
                out.add("[${timestampFmt.format(LocalDateTime.now())}] Scanning up to 256 hosts…")

                val devices = mutableListOf<String>()
                val limit = minOf(subnet.numHosts, 256L).toInt()
                for (i in 0 until limit) {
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

                val dur = System.currentTimeMillis() - t0
                out.add("[${timestampFmt.format(LocalDateTime.now())}] Status: COMPLETE (${dur}ms)")
                out.add("  Devices found: ${devices.size}")
                devices.forEach { out.add("  $it") }
                BulkCommandSuccess(name, cmd, out, dur)
            } catch (e: Exception) {
                BulkCommandError(name, cmd, e.message ?: ERROR_UNKNOWN)
            }
        }
    }

      // ── sleep ───────────────────────────────────────────────────────

    private suspend fun executeSleep(name: String, cmd: String, timeoutMs: Long?): BulkCommandResult {
        return withContext(Dispatchers.IO) {
            val t0 = System.currentTimeMillis()
            try {
                val parts = cmd.trim().split(Regex("\\s+"))
                if (parts.any { it == "--dns-server" || it.startsWith("--dns-server=") }) {
                    return@withContext BulkCommandError(
                        name,
                        cmd,
                        "--dns-server is not supported for 'sleep'",
                    )
                }
                if (parts.size < 2 || parts[1].toIntOrNull() == null) {
                    return@withContext BulkCommandError(name, cmd, "Invalid sleep argument. Expected: sleep N (integer)")
                 }

                var n = parts[1].toInt()
                val actualSeconds = if (n > 3600) 3600 else if (n < 1) {
                    return@withContext BulkCommandError(name, cmd, "Sleep duration must be between 1 and 3600 seconds")
                 } else n

                var remaining = actualSeconds.toLong()

                while (remaining > 0) {
                    ensureActive()
                    delay(minOf(remaining, 1L))
                    remaining--
                 }

                val durationMs = System.currentTimeMillis() - t0
                BulkCommandSuccess(
                    commandName = name,
                    command = cmd,
                    outputLines = listOf("Slept for $actualSeconds seconds (${durationMs}ms)"),
                    durationMs = durationMs,
                 )
             } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                BulkCommandTimeout(name, cmd)
             } catch (e: CancellationException) {
                BulkCommandClosed(name, cmd, emptyList(), System.currentTimeMillis() - t0)
             } catch (e: Exception) {
                BulkCommandError(name, cmd, e.message ?: ERROR_UNKNOWN)
             }
         }
     }

    // ── comment ─────────────────────────────────────────────────────

    private fun executeComment(name: String, cmd: String): BulkCommandResult {
        if (hasUnquotedDnsServerFlag(cmd)) {
            return BulkCommandError(
                name,
                cmd,
                "--dns-server is not supported for 'comment'",
            )
        }
        val commentRaw = cmd.replaceFirst(Regex("""(?i)^\s*comment\b\s*"""), "")
        val commentText = stripCommentQuotes(commentRaw)
        return BulkCommandComment(
            commandName = name,
            command = cmd,
            comment = commentText,
        )
    }

    // ── raw ────────────────────────────────────────────────────────────────

    private suspend fun executeRaw(name: String, cmd: String, timeoutMs: Long?): BulkCommandResult {
        return withContext(Dispatchers.IO) {
            try {
                val t0 = System.currentTimeMillis()
                val parts = cmd.split(Regex("\\s+"))
                val process = Runtime.getRuntime().exec(parts.toTypedArray())
                val output = process.inputStream.bufferedReader().readLines()
                val error = process.errorStream.bufferedReader().readLines()
                val exitCode = process.waitFor()
                val duration = System.currentTimeMillis() - t0

                val lines = buildList {
                    add("[${timestampFmt.format(LocalDateTime.now())}] $cmd")
                    add("[${timestampFmt.format(LocalDateTime.now())}] Exit code: $exitCode (${duration}ms)")
                    addAll(output)
                    if (error.isNotEmpty()) {
                        add("--- stderr ---")
                        addAll(error)
                    }
                }
                BulkCommandSuccess(name, cmd, lines, duration)
            } catch (e: Exception) {
                BulkCommandError(name, cmd, e.message ?: ERROR_UNKNOWN)
            }
        }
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
                    tok.startsWith("-") -> {
                        return PortScanCommandParseResult.Error("Unsupported port-scan flag: $tok", hasIpv6, hasIpv4)
                    }
                    else -> {
                        positional.add(tok)
                    }
                }
                i++
            }

            val (portsSpec, host) = if (explicitPortsSpec != null) {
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
                        server = host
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

            val fqdn = positional.firstOrNull()
                ?: return DigCommandParseResult.Error("Missing target FQDN for dig")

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

            return NtpCommandParseResult.Success(
                server = server ?: "pool.ntp.org",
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
            var i = 1
            while (i < parts.size) {
                val tok = parts[i]
                when {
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
                        // Preserve compatibility with legacy flags such as "-5" in bundled sample files
                    }
                    else -> {
                        if (host == null) {
                            host = tok
                        }
                    }
                }
                i++
            }

            val resolvedHost = host
                ?: return TracertCommandParseResult.Error(
                    "Usage: tracert [-m maxHops] [-t timeout] [--ipv4|--ipv6] <host>",
                    hasIpv6,
                    hasIpv4,
                )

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
