package io.github.mobilutils.ntp_dig_ping_more.proxy

import android.content.Context
import android.net.ConnectivityManager
import android.util.Log
import androidx.javascriptengine.IsolateStartupParameters
import androidx.javascriptengine.JavaScriptException
import androidx.javascriptengine.JavaScriptIsolate
import androidx.javascriptengine.JavaScriptSandbox
import androidx.javascriptengine.SandboxDeadException
import io.github.mobilutils.ntp_dig_ping_more.AndroidHostResolver
import io.github.mobilutils.ntp_dig_ping_more.DnsAddressFamily
import io.github.mobilutils.ntp_dig_ping_more.DnsResolutionHelper
import io.github.mobilutils.ntp_dig_ping_more.HostResolver
import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.Closeable
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.Locale

/**
 * Thrown when PAC script evaluation fails (unavailable [JavaScriptSandbox], JS syntax/runtime
 * exception, missing `FindProxyForURL`, non-string return value, or isolate timeout).
 */
class PacEvaluationException(
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

/**
 * [JsEngine] implementation backed by [JavaScriptSandbox] (androidx.javascriptengine).
 *
 * **Hardened Features:**
 * - **Process-Wide Shared Sandbox Connection:** Reuses a single out-of-process [JavaScriptSandbox]
 *   instance across all ViewModels, screens, and bulk actions. This complies with the Android platform rule
 *   that only one sandbox connection may be open per application process at any given time.
 * - **Availability Verification:** Checks [JavaScriptSandbox.isSupported] before attempting IPC initialization.
 * - **Injection Safety:** Uses [JSONObject.quote] and [JSONObject] serialization for embedding strings and
 *   pre-resolved host maps into JavaScript code.
 * - **PAC Standard Functions:** Injects active-network `myIpAddress()` (falling back to `127.0.0.1` when offline),
 *   pre-resolves `targetHost` plus up to [MAX_EXTRA_PRERESOLVED_HOSTS] static hostname literals in
 *   `dnsResolve`/`isResolvable`/`isInNet` (`null`/`false` on DNS miss), escapes all regex metacharacters in
 *   `shExpMatch`, and implements full local/GMT `weekdayRange`, `dateRange`, and `timeRange`.
 * - **Resource Bounds:** Restricts isolate memory via [IsolateStartupParameters] (16 MB cap when supported).
 * - **Crash Recovery & Auto-Retry:** Catches [SandboxDeadException] and dead-connection [IllegalStateException],
 *   resets the stale process-wide connection, and retries once with a fresh connection.
 * - **Strict Error Propagation:** Throws [PacEvaluationException] on JS syntax/runtime errors, timeouts, or
 *   unavailable sandbox so [ProxyResolver.resolveProxyStrict] surfaces `PacFetchFailed` instead of caching `DIRECT`.
 * - **Evaluation Timeout:** Caps evaluation at [evalTimeoutMs] (default 5 seconds).
 *
 * @param context Application or activity context.
 */
class AndroidXJsEngine(
    private val context: Context,
    private val maxHeapSizeBytes: Long = 16 * 1024 * 1024L,
    private val evalTimeoutMs: Long = 5_000L,
    private val hostResolver: HostResolver = AndroidHostResolver(context),
    private val deviceIpProvider: (DnsAddressFamily) -> String = { family ->
        resolveActiveDeviceIp(context, family)
    },
    private val sandboxProvider: suspend (Context) -> JavaScriptSandbox? = { ctx ->
        getOrCreateSandbox(ctx)
    },
) : JsEngine, Closeable {

    /**
     * Returns a copy of this [AndroidXJsEngine] backed by [scopedHostResolver], preserving
     * isolate heap bounds, evaluation timeout, [deviceIpProvider], and [sandboxProvider].
     */
    fun withHostResolver(scopedHostResolver: HostResolver): AndroidXJsEngine = AndroidXJsEngine(
        context = context,
        maxHeapSizeBytes = maxHeapSizeBytes,
        evalTimeoutMs = evalTimeoutMs,
        hostResolver = scopedHostResolver,
        deviceIpProvider = deviceIpProvider,
        sandboxProvider = sandboxProvider,
    )

    override suspend fun evaluatePac(
        pacScript: String,
        targetUrl: String,
        targetHost: String,
    ): String = evaluatePac(pacScript, targetUrl, targetHost, forceIpv6 = false)

    override suspend fun evaluatePac(
        pacScript: String,
        targetUrl: String,
        targetHost: String,
        forceIpv6: Boolean,
    ): String = evaluatePac(
        pacScript = pacScript,
        targetUrl = targetUrl,
        targetHost = targetHost,
        addressFamily = if (forceIpv6) DnsAddressFamily.IPV6_ONLY else DnsAddressFamily.SYSTEM,
    )

    override suspend fun evaluatePac(
        pacScript: String,
        targetUrl: String,
        targetHost: String,
        addressFamily: DnsAddressFamily,
    ): String = withContext(Dispatchers.IO) {
        val deviceIp = runCatching { deviceIpProvider(addressFamily) }
            .getOrDefault(FALLBACK_LOOPBACK_IP)
            .ifBlank { FALLBACK_LOOPBACK_IP }
        val resolvedHosts = preResolvePacHosts(pacScript, targetHost, addressFamily)
        val normalizedTarget = normalizePacHost(targetHost)
        val resolvedTargetIp = resolvedHosts[normalizedTarget]

        // Attempt evaluation; if the sandbox was dead or closed, retry once after resetting
        for (attempt in 1..2) {
            val sandbox = sandboxProvider(context)
                ?: throw PacEvaluationException("JavaScriptSandbox is not supported or unavailable on this device")

            try {
                return@withContext withTimeout(evalTimeoutMs) {
                    val isolateParams = IsolateStartupParameters().apply {
                        if (sandbox.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_ISOLATE_MAX_HEAP_SIZE)) {
                            maxHeapSizeBytes = this@AndroidXJsEngine.maxHeapSizeBytes
                        }
                    }

                    var isolate: JavaScriptIsolate? = null
                    try {
                        isolate = sandbox.createIsolate(isolateParams)

                        // 1. Inject device IP and pre-resolved DNS constants safely
                        val initJs = buildInitJs(
                            deviceIp = deviceIp,
                            targetHost = targetHost,
                            resolvedTargetIp = resolvedTargetIp,
                            resolvedHosts = resolvedHosts,
                        )
                        isolate.evaluateJavaScriptAsync(initJs).await()

                        // 2. Load standard PAC utility functions
                        isolate.evaluateJavaScriptAsync(PAC_UTILS_JS).await()

                        // 3. Load PAC script
                        isolate.evaluateJavaScriptAsync(pacScript).await()

                        // 4. Invoke FindProxyForURL safely and validate string return value
                        val evalJs = buildEvalJs(targetUrl, targetHost)
                        val result = isolate.evaluateJavaScriptAsync(evalJs).await()

                        result?.takeIf { it.isNotBlank() } ?: "DIRECT"
                    } finally {
                        runCatching { isolate?.close() }
                    }
                }
            } catch (e: TimeoutCancellationException) {
                coroutineContext.ensureActive()
                logE("PAC evaluation timed out after ${evalTimeoutMs}ms for host $targetHost", e)
                throw PacEvaluationException("PAC evaluation timed out after ${evalTimeoutMs}ms", e)
            } catch (e: CancellationException) {
                throw e
            } catch (e: PacEvaluationException) {
                logE("PAC evaluation error for host $targetHost", e)
                throw e
            } catch (e: SandboxDeadException) {
                logW("SandboxDeadException on attempt $attempt, resetting shared sandbox", e)
                resetSandbox()
                if (attempt == 2) {
                    logE("PAC sandbox dead after retry for host $targetHost", e)
                    throw PacEvaluationException("JavaScriptSandbox crashed during PAC evaluation", e)
                }
            } catch (e: JavaScriptException) {
                logE("PAC JavaScript error for host $targetHost", e)
                throw PacEvaluationException(e.message ?: "PAC JavaScript evaluation error", e)
            } catch (e: IllegalStateException) {
                logW("IllegalStateException on attempt $attempt, resetting shared sandbox", e)
                resetSandbox()
                if (attempt == 2) {
                    logE("PAC sandbox unavailable after retry for host $targetHost", e)
                    throw PacEvaluationException(e.message ?: "JavaScriptSandbox illegal state", e)
                }
            } catch (e: Exception) {
                logE("PAC evaluation error for host $targetHost", e)
                throw PacEvaluationException(e.message ?: "PAC evaluation failed", e)
            }
        }
        throw PacEvaluationException("PAC evaluation failed after retries")
    }

    internal suspend fun preResolvePacHosts(
        pacScript: String,
        targetHost: String,
        addressFamily: DnsAddressFamily,
    ): Map<String, String?> = coroutineScope {
        val normalizedTarget = normalizePacHost(targetHost)
        val extraHosts = extractStaticPacHosts(
            pacScript = pacScript,
            excludeNormalizedHost = normalizedTarget,
            maxHosts = MAX_EXTRA_PRERESOLVED_HOSTS,
        )
        val hostsToResolve = buildList {
            if (normalizedTarget.isNotEmpty()) add(normalizedTarget)
            addAll(extraHosts)
        }
        hostsToResolve.map { host ->
            async { host to resolveHostOrNull(host, addressFamily) }
        }.awaitAll().toMap()
    }

    private suspend fun resolveHostOrNull(
        host: String,
        addressFamily: DnsAddressFamily = DnsAddressFamily.SYSTEM,
    ): String? {
        if (host.isBlank()) return null
        return try {
            hostResolver.resolve(host, addressFamily)
                .hostAddress
                ?.substringBefore('%')
                ?.takeIf { it.isNotBlank() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    override fun close() {
        // Individual instance close. Does not tear down the process-wide shared sandbox connection,
        // which remains active for other ViewModels and screens. Use [resetSandbox] for full teardown.
    }

    companion object {
        private const val TAG = "AndroidXJsEngine"
        internal const val FALLBACK_LOOPBACK_IP = "127.0.0.1"
        internal const val MAX_EXTRA_PRERESOLVED_HOSTS = 8

        private val STATIC_DNS_CALL_REGEX = Regex(
            """\b(?:dnsResolve|isResolvable|isInNet)\s*\(\s*(?:"([^"\\\r\n]{1,253})"|'([^'\\\r\n]{1,253})')"""
        )
        private val HOSTNAME_CANDIDATE_REGEX = Regex("""^[a-z0-9._-]+$""")

        private fun logD(msg: String) {
            runCatching { Log.d(TAG, msg) }
            AppLogger.d(LogCategory.PROXY, msg)
        }
        private fun logW(msg: String, tr: Throwable? = null) {
            runCatching { Log.w(TAG, msg, tr) }
            AppLogger.w(LogCategory.PROXY, msg, throwable = tr)
        }
        private fun logE(msg: String, tr: Throwable? = null) {
            runCatching { Log.e(TAG, msg, tr) }
            AppLogger.e(LogCategory.PROXY, msg, throwable = tr)
        }

        private val sandboxMutex = Mutex()

        @Volatile
        private var sharedSandbox: JavaScriptSandbox? = null

        /**
         * Returns the process-wide [JavaScriptSandbox] connection, initializing it if necessary.
         *
         * [JavaScriptSandbox] allows only one active connection per application process.
         * Sharing this single connection across all [AndroidXJsEngine] instances avoids
         * "Binding to already bound service" [IllegalStateException] errors and eliminates
         * process spawning overhead.
         */
        suspend fun getOrCreateSandbox(context: Context): JavaScriptSandbox? = sandboxMutex.withLock {
            sharedSandbox?.let { return it }

            val isSupported = runCatching { JavaScriptSandbox.isSupported() }
                .onFailure { e -> logW("JavaScriptSandbox support check failed", e) }
                .getOrDefault(false)
            if (!isSupported) {
                logW("JavaScriptSandbox is not supported on this device")
                return null
            }

            return try {
                val sandbox = JavaScriptSandbox
                    .createConnectedInstanceAsync(context.applicationContext)
                    .await()
                sharedSandbox = sandbox
                logD("Successfully connected to process-wide JavaScriptSandbox")
                sandbox
            } catch (e: Exception) {
                logE("Failed to create JavaScriptSandbox connection", e)
                null
            }
        }

        /**
         * Closes and resets the process-wide [JavaScriptSandbox] connection.
         */
        suspend fun resetSandbox() = sandboxMutex.withLock {
            runCatching { sharedSandbox?.close() }
            sharedSandbox = null
            logD("Process-wide JavaScriptSandbox reset")
        }

        /**
         * Returns `true` if a process-wide [JavaScriptSandbox] instance is currently connected.
         */
        fun isSandboxConnected(): Boolean = sharedSandbox != null

        // ── Device IP & PAC host pre-resolution helpers ─────────────────────────

        /**
         * Normalizes a PAC hostname or bracketed literal to lowercase without surrounding
         * IPv6 brackets or trailing FQDN dot.
         */
        internal fun normalizePacHost(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            val unwrapped = if (trimmed.startsWith("[") && trimmed.endsWith("]") && trimmed.length > 2) {
                trimmed.substring(1, trimmed.length - 1)
            } else {
                trimmed
            }
            val withoutTrailingDot = if (unwrapped.endsWith(".") && unwrapped.length > 1) {
                unwrapped.dropLast(1)
            } else {
                unwrapped
            }
            return withoutTrailingDot.lowercase(Locale.ROOT)
        }

        /**
         * Extracts up to [maxHosts] unique static string-literal hostnames passed to
         * `dnsResolve("...")`, `isResolvable("...")`, or `isInNet("...", ...)` in [pacScript],
         * ignoring JS comments, IP literals, and [excludeNormalizedHost].
         */
        internal fun extractStaticPacHosts(
            pacScript: String,
            excludeNormalizedHost: String = "",
            maxHosts: Int = MAX_EXTRA_PRERESOLVED_HOSTS,
        ): List<String> {
            if (maxHosts <= 0 || pacScript.isBlank()) return emptyList()
            val stripped = stripJsCommentsOutsideStrings(pacScript)
            val results = LinkedHashSet<String>()
            for (match in STATIC_DNS_CALL_REGEX.findAll(stripped)) {
                val rawArg = (match.groups[1]?.value ?: match.groups[2]?.value).orEmpty()
                val normalized = normalizePacHost(rawArg)
                if (normalized.isEmpty() || normalized == excludeNormalizedHost) continue
                if (DnsResolutionHelper.parseLiteralAddress(normalized) != null) continue
                if (!HOSTNAME_CANDIDATE_REGEX.matches(normalized)) continue
                results.add(normalized)
                if (results.size >= maxHosts) break
            }
            return results.toList()
        }

        /**
         * Strips `//` and `/* ... */` comments while preserving `'` and `"` string literals
         * (so URLs like `"http://host"` inside strings are not truncated at `//`).
         */
        internal fun stripJsCommentsOutsideStrings(source: String): String {
            val sb = StringBuilder(source.length)
            var i = 0
            val n = source.length
            while (i < n) {
                val c = source[i]
                if (c == '\'' || c == '"') {
                    val quote = c
                    sb.append(c)
                    i++
                    while (i < n) {
                        val sc = source[i]
                        sb.append(sc)
                        i++
                        if (sc == '\\' && i < n) {
                            sb.append(source[i])
                            i++
                        } else if (sc == quote) {
                            break
                        }
                    }
                } else if (c == '/' && i + 1 < n && source[i + 1] == '/') {
                    i += 2
                    while (i < n && source[i] != '\n' && source[i] != '\r') {
                        i++
                    }
                } else if (c == '/' && i + 1 < n && source[i + 1] == '*') {
                    i += 2
                    while (i + 1 < n && !(source[i] == '*' && source[i + 1] == '/')) {
                        i++
                    }
                    i = (i + 2).coerceAtMost(n)
                    sb.append(' ')
                } else {
                    sb.append(c)
                    i++
                }
            }
            return sb.toString()
        }

        /**
         * Resolves the device's active-network IP address for `myIpAddress()`, preferring:
         * - Routable IPv4 under [DnsAddressFamily.SYSTEM] / [DnsAddressFamily.IPV4_ONLY]
         *   (falling back to routable IPv6 on IPv6-only networks, then `127.0.0.1` when offline).
         * - Routable IPv6 under [DnsAddressFamily.IPV6_ONLY]
         *   (falling back to routable IPv4, then `127.0.0.1` when offline).
         */
        internal fun resolveActiveDeviceIp(
            context: Context?,
            addressFamily: DnsAddressFamily = DnsAddressFamily.SYSTEM,
        ): String {
            if (context != null) {
                val fromActiveNetwork = runCatching {
                    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                    val activeNetwork = cm?.activeNetwork
                    val linkAddresses = if (activeNetwork != null) {
                        cm.getLinkProperties(activeNetwork)?.linkAddresses?.mapNotNull { it.address }
                    } else {
                        null
                    }
                    if (!linkAddresses.isNullOrEmpty()) {
                        selectDeviceIpOrNull(linkAddresses, addressFamily)
                    } else {
                        null
                    }
                }.getOrNull()
                if (fromActiveNetwork != null) return fromActiveNetwork
            }

            val fromInterfaces = runCatching {
                val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching null
                val candidates = mutableListOf<InetAddress>()
                while (interfaces.hasMoreElements()) {
                    val nif = interfaces.nextElement()
                    if (!nif.isUp || nif.isLoopback) continue
                    val addrs = nif.inetAddresses
                    while (addrs.hasMoreElements()) {
                        candidates.add(addrs.nextElement())
                    }
                }
                selectDeviceIpOrNull(candidates, addressFamily)
            }.getOrNull()

            return fromInterfaces ?: FALLBACK_LOOPBACK_IP
        }

        /**
         * Selects the best non-loopback device IP from [addresses] for [addressFamily],
         * stripping any `%iface` IPv6 zone suffix, or falls back to `127.0.0.1`.
         */
        internal fun selectDeviceIp(
            addresses: Iterable<InetAddress>,
            addressFamily: DnsAddressFamily = DnsAddressFamily.SYSTEM,
        ): String = selectDeviceIpOrNull(addresses, addressFamily) ?: FALLBACK_LOOPBACK_IP

        private fun selectDeviceIpOrNull(
            addresses: Iterable<InetAddress>,
            addressFamily: DnsAddressFamily,
        ): String? {
            var globalIpv4: String? = null
            var linkLocalIpv4: String? = null
            var routableIpv6: String? = null

            for (addr in addresses) {
                if (addr.isLoopbackAddress || addr.isAnyLocalAddress || addr.isMulticastAddress) continue
                when (addr) {
                    is Inet4Address -> {
                        val clean = cleanIpString(addr) ?: continue
                        if (!addr.isLinkLocalAddress) {
                            if (globalIpv4 == null) globalIpv4 = clean
                        } else if (linkLocalIpv4 == null) {
                            linkLocalIpv4 = clean
                        }
                    }
                    is Inet6Address -> {
                        if (addr.isLinkLocalAddress || addr.isSiteLocalAddress) continue
                        val clean = cleanIpString(addr) ?: continue
                        if (routableIpv6 == null) routableIpv6 = clean
                    }
                }
            }

            val bestIpv4 = globalIpv4 ?: linkLocalIpv4
            return when (addressFamily) {
                DnsAddressFamily.IPV6_ONLY -> routableIpv6 ?: bestIpv4
                DnsAddressFamily.SYSTEM, DnsAddressFamily.IPV4_ONLY -> bestIpv4 ?: routableIpv6
            }
        }

        private fun cleanIpString(addr: InetAddress): String? =
            addr.hostAddress?.substringBefore('%')?.takeIf { it.isNotBlank() }

        /**
         * Builds the JavaScript preamble injecting `_myIpAddress`, `_resolvedTargetHost`,
         * `_resolvedTargetIp`, `_targetResolvedOk`, and `_resolvedHosts`.
         */
        internal fun buildInitJs(
            deviceIp: String,
            targetHost: String,
            resolvedTargetIp: String?,
            resolvedHosts: Map<String, String?> = emptyMap(),
        ): String {
            val targetOk = resolvedTargetIp != null
            val quotedTargetIp = if (resolvedTargetIp != null) JSONObject.quote(resolvedTargetIp) else "null"
            val hostsJson = JSONObject().apply {
                for ((host, ip) in resolvedHosts) {
                    put(host, ip ?: JSONObject.NULL)
                }
            }.toString()
            return """
                var _myIpAddress = ${JSONObject.quote(deviceIp)};
                var _resolvedTargetHost = ${JSONObject.quote(targetHost)};
                var _resolvedTargetIp = $quotedTargetIp;
                var _targetResolvedOk = $targetOk;
                var _resolvedHosts = $hostsJson;
            """.trimIndent()
        }

        /**
         * Builds the JavaScript invocation expression for `FindProxyForURL(url, host)` that
         * verifies `FindProxyForURL` is defined and returns a string (treating `null`/`undefined`
         * fallthrough as `"DIRECT"`).
         */
        internal fun buildEvalJs(targetUrl: String, targetHost: String): String = """
            (function() {
                if (typeof FindProxyForURL !== 'function') {
                    throw new Error('PAC script does not define FindProxyForURL(url, host)');
                }
                var _res = FindProxyForURL(${JSONObject.quote(targetUrl)}, ${JSONObject.quote(targetHost)});
                if (_res === null || typeof _res === 'undefined') {
                    return 'DIRECT';
                }
                if (typeof _res !== 'string') {
                    throw new TypeError('FindProxyForURL must return a string, got ' + typeof _res);
                }
                return _res;
            })()
        """.trimIndent()

        // ── IP parsing & subnet comparison helpers ──────────────────────────────
        // Kept as public internal helpers so unit tests cover the pure-Kotlin logic.

        /**
         * Parses a dotted-decimal IPv4 string into a 4-element [IntArray].
         */
        fun parseIp(ip: String?): IntArray? {
            if (ip == null) return null
            val parts = ip.split(".")
            if (parts.size != 4) return null
            val result = IntArray(4)
            for (i in 0..3) {
                val octet = parts[i].toIntOrNull() ?: return null
                if (octet !in 0..255) return null
                result[i] = octet
            }
            return result
        }

        /**
         * Compares two IPs under a subnet mask using unsigned bitwise AND.
         */
        fun compareSubnet(hostIp: IntArray, pattern: IntArray, mask: IntArray): Boolean {
            for (i in 0..3) {
                if ((hostIp[i] and mask[i]) != (pattern[i] and mask[i])) return false
            }
            return true
        }

        /**
         * PAC standard utility functions implemented entirely in JavaScript.
         */
        internal val PAC_UTILS_JS = """
            function _getPacNow() {
                return (typeof _pacNowProvider === 'function') ? _pacNowProvider() : new Date();
            }

            function _normalizePacHost(host) {
                if (typeof host !== 'string') return '';
                var s = host.trim();
                if (s.length > 2 && s.charAt(0) === '[' && s.charAt(s.length - 1) === ']') {
                    s = s.substring(1, s.length - 1);
                }
                if (s.length > 1 && s.charAt(s.length - 1) === '.') {
                    s = s.substring(0, s.length - 1);
                }
                return s.toLowerCase();
            }

            function _parseIpv4Octets(s) {
                if (typeof s !== 'string') return null;
                var parts = s.trim().split('.');
                if (parts.length !== 4) return null;
                var r = [];
                for (var i = 0; i < 4; i++) {
                    if (!/^\d{1,3}${'$'}/.test(parts[i])) return null;
                    var n = parseInt(parts[i], 10);
                    if (n < 0 || n > 255) return null;
                    r.push(n);
                }
                return r;
            }

            function _isIpv6Literal(s) {
                if (typeof s !== 'string') return false;
                var addr = s.trim();
                if (addr.length > 2 && addr.charAt(0) === '[' && addr.charAt(addr.length - 1) === ']') {
                    addr = addr.substring(1, addr.length - 1);
                }
                var pct = addr.indexOf('%');
                if (pct >= 0) {
                    var zone = addr.substring(pct + 1);
                    if (!/^[A-Za-z0-9._-]{1,16}${'$'}/.test(zone)) return false;
                    addr = addr.substring(0, pct);
                }
                if (addr.indexOf(':') === -1) return false;
                if (addr.indexOf(':::') !== -1) return false;
                var dblParts = addr.split('::');
                if (dblParts.length > 2) return false;
                var hasCompression = dblParts.length === 2;
                var left = dblParts[0] ? dblParts[0].split(':') : [];
                var right = (hasCompression && dblParts[1]) ? dblParts[1].split(':') : [];
                var ipv4TailGroups = 0;
                if (right.length > 0 && right[right.length - 1].indexOf('.') !== -1) {
                    if (!_parseIpv4Octets(right[right.length - 1])) return false;
                    right.pop();
                    ipv4TailGroups = 2;
                } else if (!hasCompression && left.length > 0 && left[left.length - 1].indexOf('.') !== -1) {
                    if (!_parseIpv4Octets(left[left.length - 1])) return false;
                    left.pop();
                    ipv4TailGroups = 2;
                }
                var allGroups = left.concat(right);
                for (var i = 0; i < allGroups.length; i++) {
                    if (!/^[0-9a-fA-F]{1,4}${'$'}/.test(allGroups[i])) return false;
                }
                var totalGroups = allGroups.length + ipv4TailGroups;
                return hasCompression ? (totalGroups < 8) : (totalGroups === 8);
            }

            function isPlainHostName(host) {
                if (typeof host !== 'string') return false;
                return host.indexOf('.') === -1;
            }

            function dnsDomainIs(host, domain) {
                if (typeof host !== 'string' || typeof domain !== 'string') return false;
                var h = host.toLowerCase();
                var d = domain.toLowerCase();
                if (!d) return false;
                if (d.charAt(0) === '.') {
                    return h.length >= d.length && h.substring(h.length - d.length) === d;
                }
                return h === d || (h.length > d.length && h.substring(h.length - d.length - 1) === '.' + d);
            }

            function localHostOrDomainIs(host, hostdom) {
                if (typeof host !== 'string' || typeof hostdom !== 'string') return false;
                var h = host.toLowerCase();
                var hd = hostdom.toLowerCase();
                return h === hd || hd.indexOf(h + '.') === 0;
            }

            function myIpAddress() {
                return (typeof _myIpAddress === 'string' && _myIpAddress.length > 0)
                    ? _myIpAddress
                    : '127.0.0.1';
            }

            function dnsResolve(host) {
                if (typeof host !== 'string') return null;
                var raw = host.trim();
                if (!raw) return null;
                var norm = _normalizePacHost(raw);
                if (!norm) return null;
                if (typeof _resolvedHosts === 'object' && _resolvedHosts !== null &&
                    Object.prototype.hasOwnProperty.call(_resolvedHosts, norm)) {
                    return _resolvedHosts[norm];
                }
                if (typeof _resolvedTargetHost === 'string' &&
                    norm === _normalizePacHost(_resolvedTargetHost)) {
                    if (typeof _targetResolvedOk === 'boolean' && !_targetResolvedOk) {
                        return null;
                    }
                    return (typeof _resolvedTargetIp === 'string' && _resolvedTargetIp.length > 0)
                        ? _resolvedTargetIp
                        : null;
                }
                if (_parseIpv4Octets(norm)) return norm;
                if (_isIpv6Literal(norm)) return norm.split('%')[0];
                return null;
            }

            function isResolvable(host) {
                return dnsResolve(host) !== null;
            }

            function dnsDomainLevels(host) {
                if (typeof host !== 'string') return 0;
                return host.split('.').length - 1;
            }

            function shExpMatch(str, shexp) {
                if (typeof str !== 'string' || typeof shexp !== 'string') return false;
                var re = shexp
                    .replace(/[.+^${'$'}{}()|[\]\\]/g, '\\${'$'}&')
                    .replace(/\*/g, '[\\s\\S]*')
                    .replace(/\?/g, '[\\s\\S]');
                return new RegExp('^' + re + '${'$'}').test(str);
            }

            function isInNet(host, pattern, mask) {
                if (typeof host !== 'string' || typeof pattern !== 'string' || typeof mask !== 'string') {
                    return false;
                }
                var directHost = _parseIpv4Octets(host);
                var h = directHost ? directHost : _parseIpv4Octets(dnsResolve(host));
                var p = _parseIpv4Octets(pattern);
                var m = _parseIpv4Octets(mask);
                if (!h || !p || !m) return false;
                for (var i = 0; i < 4; i++) {
                    if ((h[i] & m[i]) !== (p[i] & m[i])) return false;
                }
                return true;
            }

            var _PAC_WEEKDAYS = { SUN: 0, MON: 1, TUE: 2, WED: 3, THU: 4, FRI: 5, SAT: 6 };
            var _PAC_MONTHS = {
                JAN: 0, FEB: 1, MAR: 2, APR: 3, MAY: 4, JUN: 5,
                JUL: 6, AUG: 7, SEP: 8, OCT: 9, NOV: 10, DEC: 11
            };

            function _isPacGmtArg(v) {
                return typeof v === 'string' && v.toUpperCase() === 'GMT';
            }

            function _isPacInt(v) {
                return typeof v === 'number' && isFinite(v) && Math.floor(v) === v;
            }

            function _parsePacWeekday(v) {
                if (typeof v !== 'string') return -1;
                var key = v.toUpperCase();
                return Object.prototype.hasOwnProperty.call(_PAC_WEEKDAYS, key) ? _PAC_WEEKDAYS[key] : -1;
            }

            function _parsePacMonth(v) {
                if (typeof v !== 'string') return -1;
                var key = v.toUpperCase();
                return Object.prototype.hasOwnProperty.call(_PAC_MONTHS, key) ? _PAC_MONTHS[key] : -1;
            }

            function weekdayRange() {
                var argc = arguments.length;
                if (argc < 1) return false;
                var useGmt = false;
                if (_isPacGmtArg(arguments[argc - 1])) {
                    useGmt = true;
                    argc--;
                }
                if (argc < 1 || argc > 2) return false;
                var d1 = _parsePacWeekday(arguments[0]);
                if (d1 < 0) return false;
                var d2 = (argc === 2) ? _parsePacWeekday(arguments[1]) : d1;
                if (d2 < 0) return false;
                var now = _getPacNow();
                var wday = useGmt ? now.getUTCDay() : now.getDay();
                return (d1 <= d2) ? (wday >= d1 && wday <= d2) : (wday >= d1 || wday <= d2);
            }

            function dateRange() {
                var argc = arguments.length;
                if (argc < 1) return false;
                var useGmt = false;
                if (_isPacGmtArg(arguments[argc - 1])) {
                    useGmt = true;
                    argc--;
                }
                if (argc < 1 || argc > 6) return false;

                function isDay(v) { return _isPacInt(v) && v >= 1 && v <= 31; }
                function isYear(v) { return _isPacInt(v) && v > 31; }
                function normYear(v) { return v < 100 ? (1900 + v) : v; }

                var now = _getPacNow();
                var curDay = useGmt ? now.getUTCDate() : now.getDate();
                var curMonth = useGmt ? now.getUTCMonth() : now.getMonth();
                var curYear = useGmt ? now.getUTCFullYear() : now.getFullYear();

                var a0 = arguments[0];
                if (argc === 1) {
                    if (isDay(a0)) return curDay === a0;
                    var m0 = _parsePacMonth(a0);
                    if (m0 >= 0) return curMonth === m0;
                    if (isYear(a0)) return curYear === normYear(a0);
                    return false;
                }
                var a1 = arguments[1];
                if (argc === 2) {
                    if (isDay(a0) && isDay(a1)) {
                        return (a0 <= a1) ? (curDay >= a0 && curDay <= a1) : (curDay >= a0 || curDay <= a1);
                    }
                    var m1Only = _parsePacMonth(a1);
                    if (isDay(a0) && m1Only >= 0) {
                        return curMonth === m1Only && curDay === a0;
                    }
                    var ma = _parsePacMonth(a0);
                    var mb = _parsePacMonth(a1);
                    if (ma >= 0 && mb >= 0) {
                        return (ma <= mb) ? (curMonth >= ma && curMonth <= mb) : (curMonth >= ma || curMonth <= mb);
                    }
                    if (ma >= 0 && isYear(a1)) {
                        return curYear === normYear(a1) && curMonth === ma;
                    }
                    if (isYear(a0) && isYear(a1)) {
                        var y1 = normYear(a0);
                        var y2 = normYear(a1);
                        return curYear >= y1 && curYear <= y2;
                    }
                    return false;
                }
                var a2 = arguments[2];
                if (argc === 3) {
                    var mMid = _parsePacMonth(a1);
                    if (isDay(a0) && mMid >= 0 && isYear(a2)) {
                        return curYear === normYear(a2) && curMonth === mMid && curDay === a0;
                    }
                    return false;
                }
                var a3 = arguments[3];
                if (argc === 4) {
                    var mStart4 = _parsePacMonth(a1);
                    var mEnd4 = _parsePacMonth(a3);
                    if (isDay(a0) && mStart4 >= 0 && isDay(a2) && mEnd4 >= 0) {
                        var curMD = curMonth * 100 + curDay;
                        var startMD = mStart4 * 100 + a0;
                        var endMD = mEnd4 * 100 + a2;
                        return (startMD <= endMD)
                            ? (curMD >= startMD && curMD <= endMD)
                            : (curMD >= startMD || curMD <= endMD);
                    }
                    var ym1 = _parsePacMonth(a0);
                    var ym2 = _parsePacMonth(a2);
                    if (ym1 >= 0 && isYear(a1) && ym2 >= 0 && isYear(a3)) {
                        var curYM = curYear * 100 + curMonth;
                        var startYM = normYear(a1) * 100 + ym1;
                        var endYM = normYear(a3) * 100 + ym2;
                        return curYM >= startYM && curYM <= endYM;
                    }
                    return false;
                }
                if (argc === 6) {
                    var a4 = arguments[4];
                    var a5 = arguments[5];
                    var ms6 = _parsePacMonth(a1);
                    var me6 = _parsePacMonth(a4);
                    if (isDay(a0) && ms6 >= 0 && isYear(a2) && isDay(a3) && me6 >= 0 && isYear(a5)) {
                        var curYMD = curYear * 10000 + curMonth * 100 + curDay;
                        var startYMD = normYear(a2) * 10000 + ms6 * 100 + a0;
                        var endYMD = normYear(a5) * 10000 + me6 * 100 + a3;
                        return curYMD >= startYMD && curYMD <= endYMD;
                    }
                    return false;
                }
                return false;
            }

            function timeRange() {
                var argc = arguments.length;
                if (argc < 1) return false;
                var useGmt = false;
                if (_isPacGmtArg(arguments[argc - 1])) {
                    useGmt = true;
                    argc--;
                }
                if (argc !== 1 && argc !== 2 && argc !== 4 && argc !== 6) return false;
                for (var i = 0; i < argc; i++) {
                    if (!_isPacInt(arguments[i])) return false;
                }

                function validHms(h, m, s) {
                    if (h === 24 && m === 0 && s === 0) return true;
                    return h >= 0 && h <= 23 && m >= 0 && m <= 59 && s >= 0 && s <= 59;
                }

                var startSec = 0;
                var endSec = 0;
                if (argc === 1) {
                    var h0 = arguments[0];
                    if (h0 < 0 || h0 > 23) return false;
                    startSec = h0 * 3600;
                    endSec = h0 * 3600 + 3599;
                } else if (argc === 2) {
                    var h1 = arguments[0];
                    var h2 = arguments[1];
                    if (!validHms(h1, 0, 0) || !validHms(h2, 0, 0)) return false;
                    startSec = h1 * 3600;
                    endSec = h2 * 3600;
                } else if (argc === 4) {
                    if (!validHms(arguments[0], arguments[1], 0) || !validHms(arguments[2], arguments[3], 0)) {
                        return false;
                    }
                    startSec = arguments[0] * 3600 + arguments[1] * 60;
                    endSec = arguments[2] * 3600 + arguments[3] * 60;
                } else {
                    if (!validHms(arguments[0], arguments[1], arguments[2]) ||
                        !validHms(arguments[3], arguments[4], arguments[5])) {
                        return false;
                    }
                    startSec = arguments[0] * 3600 + arguments[1] * 60 + arguments[2];
                    endSec = arguments[3] * 3600 + arguments[4] * 60 + arguments[5];
                }

                var now = _getPacNow();
                var curH = useGmt ? now.getUTCHours() : now.getHours();
                var curM = useGmt ? now.getUTCMinutes() : now.getMinutes();
                var curS = useGmt ? now.getUTCSeconds() : now.getSeconds();
                var curSec = curH * 3600 + curM * 60 + curS;

                return (startSec <= endSec)
                    ? (curSec >= startSec && curSec <= endSec)
                    : (curSec >= startSec || curSec <= endSec);
            }
        """.trimIndent()
    }
}

/** Backward compatibility alias for legacy call sites and tests */
typealias QuickJsEngine = AndroidXJsEngine
