package io.github.mobilutils.ntp_dig_ping_more.proxy

import android.content.Context
import io.github.mobilutils.ntp_dig_ping_more.AndroidHostResolver
import io.github.mobilutils.ntp_dig_ping_more.CustomDnsResolutionException
import io.github.mobilutils.ntp_dig_ping_more.DnsAddressFamily
import io.github.mobilutils.ntp_dig_ping_more.DnsResolutionHelper
import io.github.mobilutils.ntp_dig_ping_more.HostResolver
import io.github.mobilutils.ntp_dig_ping_more.NoIpv4NetworkException
import io.github.mobilutils.ntp_dig_ping_more.NoIpv6NetworkException
import io.github.mobilutils.ntp_dig_ping_more.safeActiveDnsServer
import io.github.mobilutils.ntp_dig_ping_more.settings.ProxyConfig
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.net.UnknownHostException
import javax.net.ssl.HttpsURLConnection

// ─────────────────────────────────────────────────────────────────────────────
// Test result
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Result of a proxy connectivity test.
 *
 * @param success  True if the test request completed with HTTP 204 (or 200).
 * @param message  Human-readable description of the outcome.
 * @param latencyMs Round-trip time in milliseconds (0 on failure).
 */
data class ProxyTestResult(
    val success: Boolean,
    val message: String,
    val latencyMs: Long = 0L,
)

// ─────────────────────────────────────────────────────────────────────────────
// Proxy resolution result (strict)
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Result of [ProxyResolver.resolveProxyStrict].
 *
 * Unlike the nullable [Proxy] returned by [ProxyResolver.resolveProxy], this
 * sealed hierarchy explicitly distinguishes three outcomes:
 *
 *  - [Resolved]:          A proxy (or [Proxy.NO_PROXY]) was successfully determined.
 *  - [NoProxyConfigured]: No PAC URL is configured — the caller should use a
 *                         system-default / direct connection.
 *  - [PacFetchFailed]:    A PAC URL **is** configured but the script could not be
 *                         fetched or evaluated. The caller should treat this as an
 *                         error when proxy usage is mandatory (e.g. BulkActions).
 */
sealed class ProxyResolutionResult {
    /** A proxy was resolved (may be [Proxy.NO_PROXY] for DIRECT). */
    data class Resolved(val proxy: Proxy) : ProxyResolutionResult()
    /** No proxy is configured — caller should use system default. */
    data object NoProxyConfigured : ProxyResolutionResult()
    /** A proxy was configured but PAC fetch/evaluation failed. */
    data class PacFetchFailed(val reason: String) : ProxyResolutionResult()
}

// ─────────────────────────────────────────────────────────────────────────────
// FileSystemIO abstraction
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Abstracts file system operations for PAC script loading.
 *
 * Enables unit testing by allowing a mock implementation that returns
 * fake PAC content without touching the real filesystem.
 */
interface FileSystemIO {
    fun canRead(path: String): Boolean
    fun isFile(path: String): Boolean
    fun exists(path: String): Boolean
    fun readText(path: String): String
}

/** Default production implementation wrapping [java.io.File]. */
internal object DefaultFileSystemIO : FileSystemIO {
    override fun canRead(path: String) = File(path).canRead()
    override fun isFile(path: String) = File(path).isFile
    override fun exists(path: String) = File(path).exists()
    override fun readText(path: String) = File(path).readText(Charsets.UTF_8)
}

// ─────────────────────────────────────────────────────────────────────────────
// Proxy resolver
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Resolves a [java.net.Proxy] for a given target URL by fetching and
 * evaluating a PAC script from the user's configured PAC URL.
 *
 * **Caching:**
 *   - The PAC script body is cached for [PAC_CACHE_TTL_MS] (5 minutes).
 *   - Resolved proxy results are cached per host for the same TTL.
 *
 * **Failure handling:** Any failure (network, JS eval, parse) silently
 * returns `null`, meaning the caller should use a DIRECT connection.
 *
 * @param settingsRepository  Source of the persisted [ProxyConfig].
 * @param jsEngine            JS engine used to evaluate `FindProxyForURL`.
 * @param staticPacUrl        Optional PAC URL override. When non-null, the resolver
 *                            uses this URL directly instead of reading from
 *                             [settingsRepository]. Used by BulkActions for
 *                            config-level `url-proxypac` without touching persisted settings.
 * @param logger              Optional [ProxyPacLogger] for high-level event logging.
 *                            When `null`, no logging occurs regardless of [forceLogging].
 * @param forceLogging        When `true`, logging is enabled even if [ProxyPacLogger.enabled]
 *                            is `false`. Used by BulkActions when `"log-proxy": true` is set
 *                            in the JSON config.
 * @param appContext          Application context for file-based PAC support. When non-null,
 *                            the resolver can load PAC scripts from local filesystem paths
 *                             (in addition to HTTP/HTTPS URLs).
 */
class ProxyResolver(
    private val settingsRepository: SettingsRepository,
    private val jsEngine: JsEngine,
    private val staticPacUrl: String? = null,
    private val logger: ProxyPacLogger? = null,
    private val forceLogging: Boolean = false,
    private val appContext: Context? = null,
    private val hostResolver: HostResolver = AndroidHostResolver(appContext),
) {

    companion object {
        /** Cache TTL for both the PAC script body and per-host resolutions. */
        private const val PAC_CACHE_TTL_MS = 5 * 60 * 1000L    // 5 minutes

        /** Connectivity-check URL used by [testProxy]. */
        private const val TEST_URL = "http://connectivitycheck.gstatic.com/generate_204"

        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS    = 10_000

        /**
         * Creates a [ProxyResolver] that uses a static PAC URL directly,
         * without reading from or writing to [SettingsRepository].
         *
         * Intended for BulkActions where the PAC URL comes from the JSON config
         * and should not affect the user's persisted proxy settings.
         *
         * @param pacUrl        PAC script URL (e.g. `http://proxy.corp.com/proxy.pac`).
         * @param context       Application context (needed by [SettingsRepository] internally).
         * @param jsEngine      JS engine for PAC evaluation (default: [QuickJsEngine] with context).
         * @param logger        Optional logger for PAC events.
         * @param forceLogging  When `true`, logging is enabled regardless of [ProxyPacLogger.enabled].
         */
        fun forStaticPacUrl(
            pacUrl: String,
            context: Context,
            jsEngine: JsEngine? = null,
            logger: ProxyPacLogger? = null,
            forceLogging: Boolean = false,
            hostResolver: HostResolver = AndroidHostResolver(context),
        ): ProxyResolver = ProxyResolver(
            settingsRepository = SettingsRepository(context),
            jsEngine = jsEngine ?: AndroidXJsEngine(context, hostResolver = hostResolver),
            staticPacUrl = pacUrl,
            logger = logger,
            forceLogging = forceLogging,
            appContext = context,
            hostResolver = hostResolver,
        )

        /**
         * Creates a [ProxyResolver] without file-based PAC support.
         *
         * Use this to migrate existing call sites; eventually remove after migration.
         *
         * @deprecated Use the constructor with Context for file-based PAC, or use [forStaticPacUrl].
         */
        @Deprecated(
            message = "Use constructor with Context for file-based PAC, or forStaticPacUrl()",
            replaceWith = ReplaceWith(
                "ProxyResolver(settingsRepository, jsEngine, staticPacUrl, logger, forceLogging, appContext)",
                "io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolver",
            ),
        )
        fun withoutFileSupport(
            settingsRepository: SettingsRepository,
            jsEngine: JsEngine,
            staticPacUrl: String? = null,
            logger: ProxyPacLogger? = null,
            forceLogging: Boolean = false,
        ): ProxyResolver = ProxyResolver(
            settingsRepository = settingsRepository,
            jsEngine = jsEngine,
            staticPacUrl = staticPacUrl,
            logger = logger,
            forceLogging = forceLogging,
            appContext = null,
        )
    }

    // ── PAC script cache ─────────────────────────────────────────────────────

    @Volatile private var cachedPacScript: String? = null
    @Volatile private var cachedPacUrl: String? = null
    @Volatile private var cachedPacDnsTag: String? = null
    @Volatile private var pacFetchedAt: Long = 0L

    /**
     * Creates a scoped copy of this [ProxyResolver] backed by [scopedHostResolver]
     * (e.g. for per-command `--dns-server` overrides in Bulk Actions) with isolated caches.
     */
    fun withHostResolver(scopedHostResolver: HostResolver): ProxyResolver {
        val scopedJsEngine = if (jsEngine is AndroidXJsEngine && appContext != null) {
            AndroidXJsEngine(appContext, hostResolver = scopedHostResolver)
        } else {
            jsEngine
        }
        return ProxyResolver(
            settingsRepository = settingsRepository,
            jsEngine = scopedJsEngine,
            staticPacUrl = staticPacUrl,
            logger = logger,
            forceLogging = forceLogging,
            appContext = appContext,
            hostResolver = scopedHostResolver,
        )
    }

    // ── Per-host proxy cache ─────────────────────────────────────────────────

    private data class CachedProxy(val proxy: Proxy?, val resolvedAt: Long)

    private val proxyCache = mutableMapOf<String, CachedProxy>()

    // ── Logging helper ───────────────────────────────────────────────────────

    /**
     * Logs [message] if logging is active. Logging is active when [logger] is
     * non-null AND either [ProxyPacLogger.enabled] or [forceLogging] is `true`.
     *
     * This is strictly fire-and-forget — it never suspends or blocks.
     */
    private fun logIfEnabled(message: String) {
        val log = logger ?: return
        if (log.enabled || forceLogging) {
            log.log(message, force = forceLogging)
        }
    }

    // ── Public API ───────────────────────────────────────────────────────────

    /**
     * Resolves the proxy to use for [targetUrl].
     *
     * @return A [Proxy] instance, or `null` if the connection should be DIRECT
     *          (proxy disabled, resolution failure, or PAC says DIRECT).
     */
    suspend fun resolveProxy(targetUrl: String): Proxy? =
        resolveProxy(targetUrl = targetUrl, addressFamilyOverride = null)

    /**
     * Resolves the proxy to use for [targetUrl], optionally overriding the global
     * IPv6 DNS resolution setting via [forceIpv6Override].
     */
    suspend fun resolveProxy(
        targetUrl: String,
        forceIpv6Override: Boolean?,
    ): Proxy? = resolveProxy(
        targetUrl = targetUrl,
        addressFamilyOverride = forceIpv6Override?.let {
            if (it) DnsAddressFamily.IPV6_ONLY else DnsAddressFamily.SYSTEM
        },
    )

    /**
     * Resolves the proxy to use for [targetUrl], optionally overriding the global
     * DNS address-family mode via [addressFamilyOverride].
     */
    suspend fun resolveProxy(
        targetUrl: String,
        addressFamilyOverride: DnsAddressFamily?,
    ): Proxy? = withContext(Dispatchers.IO) {
        try {
            // Determine the effective PAC URL: static override or persisted config
            val effectivePacUrl = if (staticPacUrl != null) {
                staticPacUrl
            } else {
                val config = settingsRepository.proxyConfigFlow.first()
                if (!config.enabled || config.pacUrl.isBlank()) return@withContext null
                config.pacUrl
            }

            val host = extractHost(targetUrl) ?: return@withContext null
            val addressFamily = resolveAddressFamily(addressFamilyOverride)
            val activeDns = hostResolver.safeActiveDnsServer()
            val dnsCacheTag = activeDns?.hostPort ?: "system"
            val cacheKey = "$host|family=${addressFamily.name}|dns=$dnsCacheTag"

            // Check per-host cache
            val now = System.currentTimeMillis()
            synchronized(proxyCache) {
                proxyCache[cacheKey]?.let { cached ->
                    if (now - cached.resolvedAt < PAC_CACHE_TTL_MS) {
                        return@withContext cached.proxy
                    }
                }
            }

            // Fetch (or use cached) PAC script — dispatch by source type
            val pacScript = when {
                effectivePacUrl.startsWith("http://") || effectivePacUrl.startsWith("https://") ->
                    try {
                        fetchPacScript(effectivePacUrl, addressFamily, dnsCacheTag)
                    } catch (e: NoIpv6NetworkException) {
                        logIfEnabled("PROXY_ERROR step=fetchPacScript reason=${e.message}")
                        return@withContext null
                    } catch (e: NoIpv4NetworkException) {
                        logIfEnabled("PROXY_ERROR step=fetchPacScript reason=${e.message}")
                        return@withContext null
                    } catch (e: CustomDnsResolutionException) {
                        logIfEnabled("PROXY_ERROR step=fetchPacScript reason=${e.message}")
                        return@withContext null
                    }
                else ->
                    // Treat as filesystem path — requires Context for file access
                    if (appContext != null) {
                        fetchPacFromFile(effectivePacUrl)
                    } else {
                        logIfEnabled("PAC_FETCH_FAIL reason=no Context for file access")
                        null
                    }
            } ?: return@withContext null

            // Evaluate FindProxyForURL
            val pacResult = try {
                when (addressFamily) {
                    DnsAddressFamily.SYSTEM -> jsEngine.evaluatePac(pacScript, targetUrl, host)
                    DnsAddressFamily.IPV6_ONLY -> jsEngine.evaluatePac(pacScript, targetUrl, host, true)
                    DnsAddressFamily.IPV4_ONLY -> jsEngine.evaluatePac(pacScript, targetUrl, host, DnsAddressFamily.IPV4_ONLY)
                }
            } catch (e: Exception) {
                logIfEnabled("PROXY_ERROR step=evaluatePac reason=${e.message}")
                return@withContext null
            }

            // Parse PAC result into a Proxy
            // Proxy.NO_PROXY for DIRECT — lets callers force a truly direct
            // connection (bypassing the system ProxySelector) via
            // URL.openConnection(Proxy.NO_PROXY).
            val parsedProxy = parsePacResult(pacResult) ?: Proxy.NO_PROXY
            val proxy = if ((addressFamily != DnsAddressFamily.SYSTEM || activeDns != null) && parsedProxy.type() != Proxy.Type.DIRECT) {
                resolveProxyAddress(parsedProxy, addressFamily)
            } else {
                parsedProxy
            }
            val resultLabel = if (proxy.type() != Proxy.Type.DIRECT) proxy.address().toString() else "DIRECT"
            logIfEnabled("PROXY_RESOLVED host=$host result=$resultLabel")

            // Cache the result
            synchronized(proxyCache) {
                proxyCache[cacheKey] = CachedProxy(proxy, now)
            }

            proxy
        } catch (e: Exception) {
            logIfEnabled("PROXY_ERROR step=resolveProxy reason=${e.message}")
            null
        }
    }

    /**
     * Strict variant of [resolveProxy] that distinguishes between
     * "no proxy configured" and "PAC fetch/eval failed".
     */
    suspend fun resolveProxyStrict(targetUrl: String): ProxyResolutionResult =
        resolveProxyStrict(targetUrl = targetUrl, addressFamilyOverride = null)

    /**
     * Strict variant of [resolveProxy] with optional [forceIpv6Override].
     */
    suspend fun resolveProxyStrict(
        targetUrl: String,
        forceIpv6Override: Boolean?,
    ): ProxyResolutionResult = resolveProxyStrict(
        targetUrl = targetUrl,
        addressFamilyOverride = forceIpv6Override?.let {
            if (it) DnsAddressFamily.IPV6_ONLY else DnsAddressFamily.SYSTEM
        },
    )

    /**
     * Strict variant of [resolveProxy] with optional [addressFamilyOverride].
     */
    suspend fun resolveProxyStrict(
        targetUrl: String,
        addressFamilyOverride: DnsAddressFamily?,
    ): ProxyResolutionResult = withContext(Dispatchers.IO) {
        try {
            // Determine the effective PAC URL: static override or persisted config
            val effectivePacUrl = if (staticPacUrl != null) {
                staticPacUrl
            } else {
                val config = settingsRepository.proxyConfigFlow.first()
                if (!config.enabled || config.pacUrl.isBlank()) {
                    return@withContext ProxyResolutionResult.NoProxyConfigured
                }
                config.pacUrl
            }

            val host = extractHost(targetUrl)
                ?: return@withContext ProxyResolutionResult.PacFetchFailed("Cannot extract host from URL: $targetUrl")
            val addressFamily = resolveAddressFamily(addressFamilyOverride)
            val activeDns = hostResolver.safeActiveDnsServer()
            val dnsCacheTag = activeDns?.hostPort ?: "system"
            val cacheKey = "$host|family=${addressFamily.name}|dns=$dnsCacheTag"

            // Check per-host cache
            val now = System.currentTimeMillis()
            synchronized(proxyCache) {
                proxyCache[cacheKey]?.let { cached ->
                    if (now - cached.resolvedAt < PAC_CACHE_TTL_MS && cached.proxy != null) {
                        return@withContext ProxyResolutionResult.Resolved(cached.proxy)
                    }
                }
            }

            // Fetch (or use cached) PAC script — dispatch by source type
            val pacScript = when {
                effectivePacUrl.startsWith("http://") || effectivePacUrl.startsWith("https://") ->
                    try {
                        fetchPacScript(effectivePacUrl, addressFamily, dnsCacheTag)
                    } catch (e: NoIpv6NetworkException) {
                        return@withContext ProxyResolutionResult.PacFetchFailed(
                            e.message ?: "Device has no routable IPv6 address"
                        )
                    } catch (e: NoIpv4NetworkException) {
                        return@withContext ProxyResolutionResult.PacFetchFailed(
                            e.message ?: "Device has no routable IPv4 address"
                        )
                    } catch (e: CustomDnsResolutionException) {
                        return@withContext ProxyResolutionResult.PacFetchFailed(
                            e.message ?: "Custom DNS lookup failed for PAC URL"
                        )
                    }
                else ->
                    if (appContext != null) {
                        fetchPacFromFile(effectivePacUrl)
                    } else {
                        logIfEnabled("PAC_FETCH_FAIL reason=no Context for file access")
                        null
                    }
            }

            if (pacScript == null) {
                return@withContext ProxyResolutionResult.PacFetchFailed(
                    "Failed to fetch PAC script from: $effectivePacUrl"
                )
            }

            // Evaluate FindProxyForURL
            val pacResult = try {
                when (addressFamily) {
                    DnsAddressFamily.SYSTEM -> jsEngine.evaluatePac(pacScript, targetUrl, host)
                    DnsAddressFamily.IPV6_ONLY -> jsEngine.evaluatePac(pacScript, targetUrl, host, true)
                    DnsAddressFamily.IPV4_ONLY -> jsEngine.evaluatePac(pacScript, targetUrl, host, DnsAddressFamily.IPV4_ONLY)
                }
            } catch (e: Exception) {
                logIfEnabled("PROXY_ERROR step=evaluatePac reason=${e.message}")
                return@withContext ProxyResolutionResult.PacFetchFailed(
                    "PAC evaluation failed: ${e.message}"
                )
            }

            // Parse PAC result into a Proxy
            val parsedProxy = parsePacResult(pacResult) ?: Proxy.NO_PROXY
            val proxy = if ((addressFamily != DnsAddressFamily.SYSTEM || activeDns != null) && parsedProxy.type() != Proxy.Type.DIRECT) {
                try {
                    resolveProxyAddress(parsedProxy, addressFamily)
                } catch (e: NoIpv6NetworkException) {
                    logIfEnabled("PROXY_ERROR step=resolveProxyHostIpv6 reason=${e.message}")
                    return@withContext ProxyResolutionResult.PacFetchFailed(
                        e.message ?: "Device has no routable IPv6 address"
                    )
                } catch (e: NoIpv4NetworkException) {
                    logIfEnabled("PROXY_ERROR step=resolveProxyHostIpv4 reason=${e.message}")
                    return@withContext ProxyResolutionResult.PacFetchFailed(
                        e.message ?: "Device has no routable IPv4 address"
                    )
                } catch (e: UnknownHostException) {
                    logIfEnabled("PROXY_ERROR step=resolveProxyHost reason=${e.message}")
                    return@withContext ProxyResolutionResult.PacFetchFailed(
                        e.message ?: "Cannot resolve proxy host"
                    )
                }
            } else {
                parsedProxy
            }
            val resultLabel = if (proxy.type() != Proxy.Type.DIRECT) proxy.address().toString() else "DIRECT"
            logIfEnabled("PROXY_RESOLVED host=$host result=$resultLabel")

            // Cache the result
            synchronized(proxyCache) {
                proxyCache[cacheKey] = CachedProxy(proxy, now)
            }

            ProxyResolutionResult.Resolved(proxy)
        } catch (e: Exception) {
            logIfEnabled("PROXY_ERROR step=resolveProxyStrict reason=${e.message}")
            ProxyResolutionResult.PacFetchFailed("Proxy resolution error: ${e.message}")
        }
    }

    /**
     * Performs a lightweight connectivity test through the resolved proxy.
     *
     * Sends a HEAD request to Google's connectivity-check endpoint
     * ([TEST_URL]) and reports success/failure with latency.
     */
    suspend fun testProxy(): ProxyTestResult = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            val addressFamily = resolveAddressFamily(null)
            val proxy = when (val res = resolveProxyStrict(TEST_URL, addressFamily)) {
                is ProxyResolutionResult.Resolved -> res.proxy
                is ProxyResolutionResult.NoProxyConfigured -> null
                is ProxyResolutionResult.PacFetchFailed -> {
                    logIfEnabled("PROXY_ERROR step=testProxy reason=${res.reason}")
                    return@withContext ProxyTestResult(
                        success = false,
                        message = "✗ ${res.reason}",
                    )
                }
            }
            val startMs = System.currentTimeMillis()

            val (openedConn, _) = DnsResolutionHelper.openHttpConnection(
                urlStr = TEST_URL,
                proxy = proxy,
                addressFamily = addressFamily,
                hostResolver = hostResolver,
                method = "HEAD",
                connectTimeoutMs = CONNECT_TIMEOUT_MS,
                readTimeoutMs = READ_TIMEOUT_MS,
            )
            connection = openedConn

            val code = connection.responseCode
            val latencyMs = System.currentTimeMillis() - startMs

            if (code in 200..299) {
                val via = if (proxy != null && proxy.type() != Proxy.Type.DIRECT) "via ${proxy.address()}" else "DIRECT"
                logIfEnabled("PROXY_TEST result=SUCCESS latency=${latencyMs}ms via=$via")
                ProxyTestResult(
                    success    = true,
                    message    = "✓ HTTP $code $via (${latencyMs}ms)",
                    latencyMs = latencyMs,
                )
            } else {
                logIfEnabled("PROXY_TEST result=FAIL code=$code latency=${latencyMs}ms")
                ProxyTestResult(
                    success = false,
                    message = "✗ HTTP $code (${latencyMs}ms)",
                    latencyMs = latencyMs,
                )
            }
        } catch (e: Exception) {
            logIfEnabled("PROXY_ERROR step=testProxy reason=${e.message}")
            ProxyTestResult(
                success = false,
                message = "✗ ${e.localizedMessage ?: "Connection failed"}",
            )
        } finally {
            connection?.disconnect()
        }
    }

    /**
     * Clears all cached PAC scripts and per-host proxy resolutions.
     * Call this when the user changes the PAC URL.
     */
    fun clearCache() {
        cachedPacScript = null
        cachedPacUrl = null
        cachedPacDnsTag = null
        pacFetchedAt = 0L
        synchronized(proxyCache) { proxyCache.clear() }
    }

    // ── Private helpers ──────────────────────────────────────────────────────

    private suspend fun resolveAddressFamily(override: DnsAddressFamily?): DnsAddressFamily {
        if (override != null) return override
        val ipv6 = runCatching { settingsRepository.ipv6DnsResolutionFlow.first() }.getOrDefault(false)
        if (ipv6) return DnsAddressFamily.IPV6_ONLY
        val ipv4 = runCatching { settingsRepository.ipv4DnsResolutionFlow.first() }.getOrDefault(false)
        return if (ipv4) DnsAddressFamily.IPV4_ONLY else DnsAddressFamily.SYSTEM
    }

    private suspend fun resolveProxyAddress(proxy: Proxy, addressFamily: DnsAddressFamily): Proxy {
        val addr = proxy.address() as? InetSocketAddress ?: return proxy
        val resolved = hostResolver.resolve(addr.hostString, addressFamily)
        return Proxy(proxy.type(), InetSocketAddress(resolved, addr.port))
    }

    /**
     * Fetches the PAC script from [pacUrl], using a 5-minute in-memory cache.
     */
    private suspend fun fetchPacScript(
        pacUrl: String,
        addressFamily: DnsAddressFamily = DnsAddressFamily.SYSTEM,
        dnsCacheTag: String = "system",
    ): String? {
        val now = System.currentTimeMillis()
        if (cachedPacScript != null &&
            cachedPacUrl == pacUrl &&
            cachedPacDnsTag == dnsCacheTag &&
            now - pacFetchedAt < PAC_CACHE_TTL_MS
        ) {
            return cachedPacScript
        }

        var connection: HttpURLConnection? = null
        return try {
            val (openedConn, _) = DnsResolutionHelper.openHttpConnection(
                urlStr = pacUrl,
                proxy = null,
                addressFamily = addressFamily,
                hostResolver = hostResolver,
                method = "GET",
                connectTimeoutMs = CONNECT_TIMEOUT_MS,
                readTimeoutMs = READ_TIMEOUT_MS,
            )
            connection = openedConn

            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                logIfEnabled("PAC_FETCH_FAIL url=$pacUrl reason=HTTP_${connection.responseCode}")
                return null
            }

            val script = connection.inputStream.bufferedReader(Charsets.UTF_8).readText()
            cachedPacScript = script
            cachedPacUrl = pacUrl
            cachedPacDnsTag = dnsCacheTag
            pacFetchedAt = now
            logIfEnabled("PAC_FETCH_SUCCESS url=$pacUrl")
            script
        } catch (e: NoIpv6NetworkException) {
            logIfEnabled("PAC_FETCH_FAIL url=$pacUrl reason=${e.message}")
            throw e
        } catch (e: NoIpv4NetworkException) {
            logIfEnabled("PAC_FETCH_FAIL url=$pacUrl reason=${e.message}")
            throw e
        } catch (e: CustomDnsResolutionException) {
            logIfEnabled("PAC_FETCH_FAIL url=$pacUrl reason=${e.message}")
            throw e
        } catch (e: Exception) {
            logIfEnabled("PAC_FETCH_FAIL url=$pacUrl reason=${e.message}")
            null
        } finally {
            connection?.disconnect()
        }
    }

    /**
     * Fetches a PAC script from an absolute filesystem path.
     * Uses the same caching contract as fetchPacScript().
     *
     * @param filePath Absolute path to the .pac file.
     * @param fs       FileSystemIO abstraction (default: [DefaultFileSystemIO]).
     * @return The PAC script content, or `null` if the file is inaccessible.
     */
    internal fun fetchPacFromFile(
        filePath: String,
        fs: FileSystemIO = DefaultFileSystemIO,
    ): String? {
        if (!fs.exists(filePath) || !fs.isFile(filePath) || !fs.canRead(filePath)) {
            logIfEnabled("PAC_FETCH_FAIL path=$filePath reason=file not accessible")
            return null
        }

        val now = System.currentTimeMillis()
        if (cachedPacScript != null && cachedPacUrl == filePath &&
            now - pacFetchedAt < PAC_CACHE_TTL_MS
        ) {
            return cachedPacScript
        }

        return try {
            val script = fs.readText(filePath)

            cachedPacScript = script
            cachedPacUrl = filePath
            pacFetchedAt = now
            logIfEnabled("PAC_FETCH_SUCCESS path=$filePath")
            script
        } catch (e: Exception) {
            logIfEnabled("PAC_FETCH_FAIL path=$filePath reason=${e.message}")
            null
        }
    }

    /**
     * Extracts the hostname from a URL string.
     */
    private fun extractHost(url: String): String? = try {
        URL(url).host.takeIf { it.isNotBlank() }
    } catch (_: Exception) {
        // Try simple extraction for non-URL strings (e.g. bare hostnames)
        url.removePrefix("https://").removePrefix("http://")
            .substringBefore("/").substringBefore(":").takeIf { it.isNotBlank() }
    }

    // ── PAC result parsing ───────────────────────────────────────────────────

    /**
     * Parses a PAC result string into a [Proxy].
     *
     * Supports:
     *   - `"DIRECT"` → returns `null`
     *   - `"PROXY host:port"` → returns [Proxy.Type.HTTP]
     *   - `"SOCKS host:port"` → returns [Proxy.Type.SOCKS]
     *   - Fallback chains separated by `;` — uses the first valid entry
     *
     * @return A [Proxy] or `null` (meaning DIRECT).
     */
    internal fun parsePacResult(pacResult: String): Proxy? {
        val entries = pacResult.split(";").map { it.trim() }.filter { it.isNotEmpty() }
        for (entry in entries) {
            val upper = entry.uppercase()
            when {
                upper == "DIRECT" -> return null

                upper.startsWith("PROXY ") -> {
                    val address = entry.substring(6).trim()
                    val proxy = parseAddress(address, Proxy.Type.HTTP)
                    if (proxy != null) return proxy
                    // Malformed — try next entry in fallback chain
                }

                upper.startsWith("SOCKS ") || upper.startsWith("SOCKS5 ") || upper.startsWith("SOCKS4 ") -> {
                    val spaceIdx = entry.indexOf(' ')
                    val address = entry.substring(spaceIdx + 1).trim()
                    val proxy = parseAddress(address, Proxy.Type.SOCKS)
                    if (proxy != null) return proxy
                }
            }
        }
        // No valid entry found — fall back to DIRECT
        return null
    }

    /**
     * Parses `"host:port"` or `"[ipv6]:port"` into an [InetSocketAddress]-backed [Proxy].
     */
    private fun parseAddress(address: String, type: Proxy.Type): Proxy? {
        val trimmed = address.trim()
        val host: String
        val portStr: String
        if (trimmed.startsWith("[")) {
            val closeBracket = trimmed.indexOf(']')
            if (closeBracket <= 1 || closeBracket + 1 >= trimmed.length || trimmed[closeBracket + 1] != ':') {
                return null
            }
            host = trimmed.substring(1, closeBracket).trim()
            portStr = trimmed.substring(closeBracket + 2).trim()
        } else {
            val parts = trimmed.split(":")
            if (parts.size != 2) return null
            host = parts[0].trim()
            portStr = parts[1].trim()
        }
        val port = portStr.toIntOrNull() ?: return null
        if (host.isEmpty() || port !in 1..65535) return null
        return Proxy(type, InetSocketAddress.createUnresolved(host, port))
    }
}
