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
    internal val context: Context,
    internal val digRepo: DigRepository = DigRepository(),
    internal val ntpRepo: NtpRepository? = null,
    internal val certRepo: HttpsCertRepository? = null,
    internal val hostResolver: HostResolver = AndroidHostResolver(context),
    internal val curlRepo: CurlRepository? = null,
    internal val pingRepo: PingRepository = PingRepository(),
    internal val tracerouteRepo: TracerouteRepository = TracerouteRepository(),
    internal val portScannerRepo: PortScannerRepository = PortScannerRepository(),
) {

    internal val bulkUserAgent: String by lazy {
        val versionName = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "1.0"
        "ntp_dig_ping_more/$versionName"
    }

    internal val effectiveNtpRepo: NtpRepository by lazy {
        ntpRepo ?: NtpRepository(hostResolver)
    }

    internal val effectiveCertRepo: HttpsCertRepository by lazy {
        certRepo ?: HttpsCertRepository(hostResolver = hostResolver)
    }

    internal val effectiveCurlRepo: CurlRepository by lazy {
        curlRepo ?: CurlRepository(hostResolver = hostResolver, defaultUserAgent = bulkUserAgent)
    }

    internal val timestampFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    /**
     * Lazily built [ProxyResolver] for the current bulk execution.
     * Set by [executeCommands] when [BulkConfig.urlProxyPac] is non-null;
     * reset to null at the start of every execution.
     */
    @Volatile
    internal var bulkProxyResolver: ProxyResolver? = null

    /**
     * Batch-scoped custom DNS server parsed from [BulkConfig.dnsServer].
     * Takes precedence over App Settings and is overridden by per-command `--dns-server`.
     */
    @Volatile
    internal var bulkDnsServer: DnsServerSpec? = null

    /** Batch-scoped `"log-proxy": true` flag for CSV `global_params` telemetry. */
    @Volatile
    internal var bulkLogProxy: Boolean = false

    fun currentNetworkType(): String =
        runCatching { LogExporter.detectActiveTransport(context) }.getOrDefault("Unknown")

    fun setupDnsServer(rawSpec: String?) {
        bulkDnsServer = rawSpec?.trim()?.takeIf { it.isNotEmpty() }?.let {
            DnsServerSpec.parse(it, DnsServerSource.BULK_CONFIG)
        }
    }

    fun clearDnsServer() {
        bulkDnsServer = null
    }

    internal fun effectiveDnsSpec(cmdFlagSpec: DnsServerSpec?): DnsServerSpec? =
        cmdFlagSpec ?: bulkDnsServer

    internal fun scopedHostResolver(cmdFlagSpec: DnsServerSpec?, timeoutMs: Long?): HostResolver {
        val spec = effectiveDnsSpec(cmdFlagSpec)
        return if (spec != null) {
            hostResolver.withDnsServer(spec, timeoutMs)
        } else {
            hostResolver
        }
    }

    internal fun scopedProxyResolver(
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

    // ── Helpers ─────────────────────────────────────────────────────────

    /** Executes [block] with a 30s timeout; returns null on timeout. */
    internal suspend fun <T> withTimeoutOrNull(timeoutMs: Long, block: suspend () -> T): T? {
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

        internal data class UrlEndpoint(
            val host: String,
            val port: Int,
            val protocol: BulkProtocol,
        )

        internal sealed class DnsServerFlagParseResult {
            data class Success(
                val spec: DnsServerSpec?,
                val cleanParts: List<String>,
            ) : DnsServerFlagParseResult()

            data class Error(val message: String) : DnsServerFlagParseResult()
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

        internal fun detectCanonicalTool(cmd: String): String =
            io.github.mobilutils.ntp_dig_ping_more.detectCanonicalTool(cmd)
        internal fun parsePingOutputMetrics(output: List<String>): PingOutputMetrics =
            io.github.mobilutils.ntp_dig_ping_more.parsePingOutputMetrics(output)
        internal fun parseDnsServerHostPort(rawServer: String): Pair<String, String> =
            io.github.mobilutils.ntp_dig_ping_more.parseDnsServerHostPort(rawServer)
        internal fun parseUrlEndpoint(url: String): UrlEndpoint =
            io.github.mobilutils.ntp_dig_ping_more.parseUrlEndpoint(url)
        internal fun buildGlobalParamsList(
            isIpv6: Boolean = false,
            isForcedIpv4: Boolean = false,
            inheritedDns: DnsServerSpec? = null,
            isProxyfied: Boolean = false,
            proxyTarget: String? = null,
            proxyBypassedByResolve: Boolean = false,
            logProxy: Boolean = false,
        ): List<String> =
            io.github.mobilutils.ntp_dig_ping_more.buildGlobalParamsList(
                isIpv6 = isIpv6,
                isForcedIpv4 = isForcedIpv4,
                inheritedDns = inheritedDns,
                isProxyfied = isProxyfied,
                proxyTarget = proxyTarget,
                proxyBypassedByResolve = proxyBypassedByResolve,
                logProxy = logProxy,
            )
        internal fun buildCancelledResult(
            name: String,
            displayCmd: String,
            executedAtMs: Long,
            durationMs: Long,
            networkType: String = "Unknown",
            extraGlobalParams: List<String> = emptyList(),
        ): BulkCommandCancelled =
            io.github.mobilutils.ntp_dig_ping_more.buildCancelledResult(
                name, displayCmd, executedAtMs, durationMs, networkType, extraGlobalParams
            )
        internal fun buildTimeoutResult(
            name: String,
            displayCmd: String,
            executedAtMs: Long,
            durationMs: Long,
            networkType: String = "Unknown",
            extraGlobalParams: List<String> = emptyList(),
        ): BulkCommandTimeout =
            io.github.mobilutils.ntp_dig_ping_more.buildTimeoutResult(
                name, displayCmd, executedAtMs, durationMs, networkType, extraGlobalParams
            )
        internal fun extractRawFlags(parts: List<String>): String =
            io.github.mobilutils.ntp_dig_ping_more.extractRawFlags(parts)
        internal fun extractToolParametersForPing(rawParts: List<String>, host: String?): String =
            io.github.mobilutils.ntp_dig_ping_more.extractToolParametersForPing(rawParts, host)
        internal fun extractToolParametersExcludingHost(cmd: String, host: String): String =
            io.github.mobilutils.ntp_dig_ping_more.extractToolParametersExcludingHost(cmd, host)
        internal fun extractToolParametersForDig(cmd: String, fqdn: String): String =
            io.github.mobilutils.ntp_dig_ping_more.extractToolParametersForDig(cmd, fqdn)
        internal fun extractToolParametersForCurl(rawCmd: String, path: String = "/"): String =
            io.github.mobilutils.ntp_dig_ping_more.extractToolParametersForCurl(rawCmd, path)
        internal fun classifyCustomDnsError(e: CustomDnsResolutionException): BulkErrorState =
            io.github.mobilutils.ntp_dig_ping_more.classifyCustomDnsError(e)
        internal fun classifyGenericNetworkError(message: String): BulkErrorState =
            io.github.mobilutils.ntp_dig_ping_more.classifyGenericNetworkError(message)
        internal fun classifyTlsOrNetworkError(message: String): BulkErrorState =
            io.github.mobilutils.ntp_dig_ping_more.classifyTlsOrNetworkError(message)
        internal fun classifyCurlError(result: CurlResult): List<String> =
            io.github.mobilutils.ntp_dig_ping_more.classifyCurlError(result)
        internal fun extractAddressFamilyFlags(parts: List<String>): Pair<DnsAddressFamily?, List<String>> =
            io.github.mobilutils.ntp_dig_ping_more.extractAddressFamilyFlags(parts)
        internal fun extractDnsServerFlag(parts: List<String>): DnsServerFlagParseResult =
            io.github.mobilutils.ntp_dig_ping_more.extractDnsServerFlag(parts)
        internal fun hasUnquotedDnsServerFlag(cmd: String): Boolean =
            io.github.mobilutils.ntp_dig_ping_more.hasUnquotedDnsServerFlag(cmd)
        internal fun parsePortScanCommand(cmd: String): PortScanCommandParseResult =
            io.github.mobilutils.ntp_dig_ping_more.parsePortScanCommand(cmd)
        internal fun parseDigCommandFull(cmd: String): DigCommandParseResult =
            io.github.mobilutils.ntp_dig_ping_more.parseDigCommandFull(cmd)
        internal fun parseDigCommand(cmd: String): Pair<String, String> =
            io.github.mobilutils.ntp_dig_ping_more.parseDigCommand(cmd)
        internal fun parseNtpCommand(cmd: String): NtpCommandParseResult =
            io.github.mobilutils.ntp_dig_ping_more.parseNtpCommand(cmd)
        internal fun parseTracertCommand(cmd: String): TracertCommandParseResult =
            io.github.mobilutils.ntp_dig_ping_more.parseTracertCommand(cmd)
        fun stripCommentQuotes(raw: String): String =
            io.github.mobilutils.ntp_dig_ping_more.stripCommentQuotes(raw)
    }
}
