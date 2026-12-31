package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory
import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolutionResult
import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import javax.net.ssl.HttpsURLConnection

// ─────────────────────────────────────────────────────────────────────────────
// Domain model
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Holds all time-sync data computed from a single successful exchange
 * with the Google time endpoint.
 *
 * @param serverTimeMillis          Raw `current_time_millis` from the JSON response (UTC epoch ms).
 * @param rttMillis                 Round-trip time: T4 − T1 (ms).
 * @param offsetMillis              correctedServerTime − T4 (ms).
 *                                  Positive → local clock is behind the server.
 *                                  Negative → local clock is ahead.
 * @param correctedServerTimeMillis serverTime + RTT / 2 (ms).
 * @param requestTimestamp          T1: client timestamp just before the request (ms).
 * @param responseTimestamp         T4: client timestamp when the response was received (ms).
 */
data class TimeSyncResult(
    val serverTimeMillis: Long,
    val rttMillis: Long,
    val offsetMillis: Long,
    val correctedServerTimeMillis: Long,
    val requestTimestamp: Long,
    val responseTimestamp: Long,
    val resolvedIp: String? = null,
    val rawBody: String = "",
    val responseCode: Int = 200,
)

// ─────────────────────────────────────────────────────────────────────────────
// Result sealed hierarchy
// ─────────────────────────────────────────────────────────────────────────────

sealed class GoogleTimeSyncResult {
    open val isProxyfied: Boolean = false
    open val proxyTarget: String? = null

    data class Success(
        val data: TimeSyncResult,
        override val isProxyfied: Boolean = false,
        override val proxyTarget: String? = null,
    ) : GoogleTimeSyncResult()

    data object NoNetwork : GoogleTimeSyncResult()
    data class Timeout(
        val host: String,
        override val isProxyfied: Boolean = false,
        override val proxyTarget: String? = null,
    ) : GoogleTimeSyncResult()

    data class HttpError(
        val code: Int,
        val host: String,
        override val isProxyfied: Boolean = false,
        override val proxyTarget: String? = null,
    ) : GoogleTimeSyncResult()

    data class ParseError(
        val message: String,
        override val isProxyfied: Boolean = false,
        override val proxyTarget: String? = null,
    ) : GoogleTimeSyncResult()

    data class Error(
        val message: String,
        override val isProxyfied: Boolean = false,
        override val proxyTarget: String? = null,
    ) : GoogleTimeSyncResult()

    data class ProxyError(
        val reason: String,
        override val isProxyfied: Boolean = true,
        override val proxyTarget: String? = null,
    ) : GoogleTimeSyncResult()
}

// ─────────────────────────────────────────────────────────────────────────────
// Repository
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Fetches the current UTC time from Google's time-sync endpoint and computes
 * the clock offset between the local device and the server.
 *
 * Endpoint: `GET http://<host>/time/1/current`
 * The response is prefixed with `)]}'` (XSSI protection) which is stripped
 * before JSON parsing.
 */
open class GoogleTimeSyncRepository(
    private val proxyResolver: ProxyResolver? = null,
    private val hostResolver: HostResolver = AndroidHostResolver(),
) {

    companion object {
        /** Default endpoint – exposed so the ViewModel and Screen can reference
         *  the same value without duplication. */
        const val DEFAULT_URL        = "http://clients2.google.com/time/1/current"
        private const val CONNECT_TIMEOUT_MS = 10_000  // 10 s
        private const val READ_TIMEOUT_MS    = 15_000  // 15 s

        /** Number of characters in the XSSI prefix: )]}'  */
        private const val XSSI_PREFIX_LEN   = 4
    }

    /**
     * Performs a synchronous HTTP GET on the IO dispatcher.
     * Safe to call from any coroutine scope.
     *
     * @param url  Full URL to query (default: [DEFAULT_URL]).
     */
    suspend fun fetchGoogleTime(
        url: String = DEFAULT_URL,
    ): GoogleTimeSyncResult = fetchGoogleTime(url = url, addressFamily = DnsAddressFamily.SYSTEM)

    /**
     * Performs a synchronous HTTP GET on the IO dispatcher with optional forced
     * IPv6 (AAAA-only) hostname resolution.
     */
    suspend fun fetchGoogleTime(
        url: String,
        forceIpv6: Boolean,
    ): GoogleTimeSyncResult = fetchGoogleTime(
        url = url,
        addressFamily = if (forceIpv6) DnsAddressFamily.IPV6_ONLY else DnsAddressFamily.SYSTEM,
    )

    /**
     * Performs a synchronous HTTP GET on the IO dispatcher honoring [addressFamily].
     */
    open suspend fun fetchGoogleTime(
        url: String,
        addressFamily: DnsAddressFamily,
        timeoutMs: Long? = null,
    ): GoogleTimeSyncResult = withContext(Dispatchers.IO) {
        val connectTimeoutMs = (timeoutMs ?: CONNECT_TIMEOUT_MS.toLong())
            .coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
        val readTimeoutMs = (timeoutMs ?: READ_TIMEOUT_MS.toLong())
            .coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
        var connection: HttpURLConnection? = null
        var usedProxy = false
        var usedProxyTarget: String? = null

        try {
            // Check for cancellation before making the HTTP request
            ensureActive()

            // T1: record timestamp BEFORE the request goes out.
            val t1 = System.currentTimeMillis()

            // Resolve proxy (if configured); use strict resolution to detect PAC failures
            val proxy = if (proxyResolver != null) {
                val resolution = when (addressFamily) {
                    DnsAddressFamily.IPV6_ONLY -> proxyResolver.resolveProxyStrict(url, true)
                    DnsAddressFamily.IPV4_ONLY -> proxyResolver.resolveProxyStrict(url, DnsAddressFamily.IPV4_ONLY)
                    DnsAddressFamily.SYSTEM -> proxyResolver.resolveProxyStrict(url)
                }
                when (resolution) {
                    is ProxyResolutionResult.Resolved -> resolution.proxy
                    is ProxyResolutionResult.NoProxyConfigured -> null
                    is ProxyResolutionResult.PacFetchFailed -> {
                        AppLogger.e(LogCategory.TIME_SYNC, "TimeSync PAC fetch failed: ${resolution.reason}")
                        return@withContext GoogleTimeSyncResult.ProxyError(resolution.reason)
                    }
                }
            } else {
                null
            }
            usedProxy = proxy != null && proxy.type() != Proxy.Type.DIRECT
            usedProxyTarget = if (usedProxy) {
                (proxy?.address() as? InetSocketAddress)?.let { "${it.hostString}:${it.port}" }
            } else {
                null
            }

            // Check for cancellation before opening connection
            ensureActive()
            val (openedConn, resolvedIp) = DnsResolutionHelper.openHttpConnection(
                urlStr = url,
                proxy = proxy,
                addressFamily = addressFamily,
                hostResolver = hostResolver,
                method = "GET",
                connectTimeoutMs = connectTimeoutMs,
                readTimeoutMs = readTimeoutMs,
            ) { conn ->
                conn.setRequestProperty("Accept", "application/json")
            }
            connection = openedConn

            val responseCode = connection.responseCode
            if (responseCode != HttpURLConnection.HTTP_OK) {
                AppLogger.w(LogCategory.TIME_SYNC, "TimeSync $url -> HTTP $responseCode (proxy=$usedProxy)")
                return@withContext GoogleTimeSyncResult.HttpError(responseCode, url, isProxyfied = usedProxy, proxyTarget = usedProxyTarget)
            }

            val rawBody = connection.inputStream.bufferedReader(Charsets.UTF_8).readText()

            // T4: record timestamp AFTER the response body is fully read.
            val t4 = System.currentTimeMillis()

            // ── Strip XSSI prefix ────────────────────────────────────────
            if (rawBody.length < XSSI_PREFIX_LEN) {
                return@withContext GoogleTimeSyncResult.ParseError(
                    "Response body too short to parse Google time JSON (got ${rawBody.length} chars)",
                    isProxyfied = usedProxy,
                    proxyTarget = usedProxyTarget,
                )
            }
            val jsonStr = rawBody.substring(XSSI_PREFIX_LEN).trim()

            // ── Parse JSON ───────────────────────────────────────────────
            val json = try {
                JSONObject(jsonStr)
            } catch (e: Exception) {
                return@withContext GoogleTimeSyncResult.ParseError(
                    "Malformed JSON: ${e.localizedMessage}",
                    isProxyfied = usedProxy,
                    proxyTarget = usedProxyTarget,
                )
            }

            if (!json.has("current_time_millis")) {
                return@withContext GoogleTimeSyncResult.ParseError(
                    "Missing field: current_time_millis",
                    isProxyfied = usedProxy,
                    proxyTarget = usedProxyTarget,
                )
            }
            val serverTimeMillis = json.getLong("current_time_millis")

            // ── Time-sync calculation ────────────────────────────────────
            // RTT = T4 − T1
            val rtt = t4 - t1
            // correctedServerTime = serverTime + RTT / 2
            val correctedServerTime = serverTimeMillis + (rtt / 2L)
            // offset = correctedServerTime − T4
            // Positive  → local clock is behind
            // Negative  → local clock is ahead
            val offset = correctedServerTime - t4

            AppLogger.i(
                LogCategory.TIME_SYNC,
                "TimeSync $url rtt=${rtt}ms offset=${offset}ms proxy=$usedProxy",
            )
            GoogleTimeSyncResult.Success(
                data = TimeSyncResult(
                    serverTimeMillis          = serverTimeMillis,
                    rttMillis                 = rtt,
                    offsetMillis              = offset,
                    correctedServerTimeMillis = correctedServerTime,
                    requestTimestamp          = t1,
                    responseTimestamp         = t4,
                    resolvedIp                = if (usedProxy) "via-proxy" else resolvedIp,
                    rawBody                   = rawBody,
                    responseCode              = responseCode,
                ),
                isProxyfied = usedProxy,
                proxyTarget = usedProxyTarget,
            )

        } catch (e: NoIpv6NetworkException) {
            AppLogger.e(LogCategory.TIME_SYNC, "TimeSync $url failed: ${e.message ?: "Device has no routable IPv6 address"}")
            GoogleTimeSyncResult.Error(e.message ?: "Device has no routable IPv6 address", isProxyfied = usedProxy, proxyTarget = usedProxyTarget)

        } catch (e: NoIpv4NetworkException) {
            AppLogger.e(LogCategory.TIME_SYNC, "TimeSync $url failed: ${e.message ?: "Device has no routable IPv4 address"}")
            GoogleTimeSyncResult.Error(e.message ?: "Device has no routable IPv4 address", isProxyfied = usedProxy, proxyTarget = usedProxyTarget)

        } catch (e: SocketTimeoutException) {
            AppLogger.w(LogCategory.TIME_SYNC, "TimeSync $url timed out")
            GoogleTimeSyncResult.Timeout(url, isProxyfied = usedProxy, proxyTarget = usedProxyTarget)

        } catch (e: NoAaaaRecordException) {
            val msg = e.message ?: "No AAAA record found for \"${e.host}\""
            AppLogger.e(LogCategory.TIME_SYNC, "TimeSync $url failed: $msg")
            GoogleTimeSyncResult.Error(msg, isProxyfied = usedProxy, proxyTarget = usedProxyTarget)

        } catch (e: NoARecordException) {
            val msg = e.message ?: "No A record found for \"${e.host}\""
            AppLogger.e(LogCategory.TIME_SYNC, "TimeSync $url failed: $msg")
            GoogleTimeSyncResult.Error(msg, isProxyfied = usedProxy, proxyTarget = usedProxyTarget)

        } catch (e: UnknownHostException) {
            AppLogger.e(LogCategory.TIME_SYNC, "TimeSync $url failed: Cannot resolve host \"$url\"")
            GoogleTimeSyncResult.Error(e.message ?: "Cannot resolve host: $url", isProxyfied = usedProxy, proxyTarget = usedProxyTarget)

        } catch (e: IOException) {
            ensureActive()
            val msg = e.message.orEmpty()
            if (msg.contains("unreachable", ignoreCase = true) ||
                msg.contains("connect failed", ignoreCase = true) ||
                msg.contains("network", ignoreCase = true)
            ) {
                AppLogger.w(LogCategory.TIME_SYNC, "TimeSync $url no network: $msg")
                GoogleTimeSyncResult.NoNetwork
            } else {
                AppLogger.e(LogCategory.TIME_SYNC, "TimeSync $url I/O error", throwable = e)
                GoogleTimeSyncResult.Error(e.localizedMessage ?: "Network error", isProxyfied = usedProxy, proxyTarget = usedProxyTarget)
            }

        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            AppLogger.e(LogCategory.TIME_SYNC, "TimeSync $url failed", throwable = e)
            GoogleTimeSyncResult.Error(e.localizedMessage ?: "Unknown error", isProxyfied = usedProxy, proxyTarget = usedProxyTarget)

        } finally {
            connection?.disconnect()
        }
    }
}
