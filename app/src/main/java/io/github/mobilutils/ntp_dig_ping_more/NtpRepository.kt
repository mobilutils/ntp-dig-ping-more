package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.apache.commons.net.ntp.NTPUDPClient
import org.apache.commons.net.ntp.TimeInfo
import java.net.InetAddress
import java.net.SocketException
import java.net.UnknownHostException
import java.text.SimpleDateFormat
import java.time.Duration
import java.util.Date
import java.util.Locale

/**
 * Sealed hierarchy representing all possible outcomes of an NTP check.
 */
sealed class NtpResult {
    /**
     * A successful NTP exchange.
     *
     * @param serverTime   Server transmit timestamp formatted as a human-readable string.
     * @param offsetMs     Clock offset between local and NTP server in milliseconds.
     * @param delayMs      Round-trip delay in milliseconds.
     */
    data class Success(
        val serverTime: String,
        val offsetMs: Long,
        val delayMs: Long,
        val resolvedIp: String? = null,
    ) : NtpResult()

    /**
     * The host name could not be resolved (or had no AAAA record when IPv6 is forced).
     */
    data class DnsFailure(
        val host: String,
        val noAaaaRecord: Boolean = false,
        val noARecord: Boolean = false,
        val detail: String? = null,
    ) : NtpResult()

    /**
     * The connection attempt timed out.
     */
    data class Timeout(val host: String) : NtpResult()

    /**
     * The device has no usable network interface.
     */
    object NoNetwork : NtpResult()

    /**
     * Any other I/O or unexpected error.
     */
    data class Error(
        val message: String,
        val uiMessage: UiText? = null,
    ) : NtpResult()
}

/**
 * Repository encapsulating all NTP network I/O.
 *
 * All public functions are safe to call from a coroutine that runs on
 * [Dispatchers.IO]; they do NOT switch the dispatcher themselves so the
 * caller remains in control.
 */
class NtpRepository(
    private val hostResolver: HostResolver = AndroidHostResolver(),
    private val clientFactory: () -> NTPUDPClient = { NTPUDPClient() },
) {

    companion object {
        /** NTP default port (RFC 5905). */
        private const val NTP_PORT = 123

        /** Socket read / connect timeout. */
        private val TIMEOUT = Duration.ofSeconds(5)

        /** Human-readable date/time format for the server time display. */
        private const val DATE_PATTERN = "yyyy-MM-dd  HH:mm:ss z"
    }

    /**
     * Queries [host] for NTP information and returns an [NtpResult].
     *
     * Must be called from a coroutine context that allows blocking I/O
     * (e.g. [Dispatchers.IO]).
     */
    suspend fun query(host: String, port: Int = NTP_PORT): NtpResult =
        query(host = host, port = port, addressFamily = DnsAddressFamily.SYSTEM)

    suspend fun query(host: String, port: Int, forceIpv6: Boolean): NtpResult =
        query(
            host = host,
            port = port,
            addressFamily = if (forceIpv6) DnsAddressFamily.IPV6_ONLY else DnsAddressFamily.SYSTEM,
        )

    suspend fun query(
        host: String,
        port: Int,
        addressFamily: DnsAddressFamily,
        timeoutMs: Long? = null,
    ): NtpResult = withContext(Dispatchers.IO) {
        val host = HostValidator.validateTargetHost(host).getOrElse { err ->
            val msg = err.message ?: "Invalid host"
            AppLogger.e(LogCategory.NTP, "NTP rejected invalid host: $msg")
            return@withContext NtpResult.Error(
                message = msg,
                uiMessage = (err as? HostValidationException)?.let(HostValidator::toUiText),
            )
        }
        val effectiveTimeoutMs = (timeoutMs ?: TIMEOUT.toMillis()).coerceAtLeast(1L)
        val client = clientFactory()
        client.setDefaultTimeout(Duration.ofMillis(effectiveTimeoutMs))   // Duration overload – not deprecated
        try {
            client.open()

            // Check for cancellation before DNS resolution
            ensureActive()

            val address: InetAddress = try {
                hostResolver.resolve(host, addressFamily)
            } catch (e: NoIpv6NetworkException) {
                AppLogger.e(LogCategory.NTP, "NTP $host:$port failed: ${e.message ?: "Device has no routable IPv6 address"}")
                return@withContext NtpResult.Error(e.message ?: "Device has no routable IPv6 address")
            } catch (e: NoIpv4NetworkException) {
                AppLogger.e(LogCategory.NTP, "NTP $host:$port failed: ${e.message ?: "Device has no routable IPv4 address"}")
                return@withContext NtpResult.Error(e.message ?: "Device has no routable IPv4 address")
            } catch (e: NoAaaaRecordException) {
                AppLogger.e(LogCategory.NTP, "NTP $host:$port failed: No AAAA record found for \"${e.host}\"")
                return@withContext NtpResult.DnsFailure(host, noAaaaRecord = true)
            } catch (e: NoARecordException) {
                AppLogger.e(LogCategory.NTP, "NTP $host:$port failed: No A record found for \"${e.host}\"")
                return@withContext NtpResult.DnsFailure(host, noARecord = true)
            } catch (e: CustomDnsResolutionException) {
                val msg = e.message ?: "Cannot resolve \"$host\""
                AppLogger.e(LogCategory.NTP, "NTP $host:$port failed: $msg")
                return@withContext NtpResult.DnsFailure(
                    host = host,
                    noAaaaRecord = e.noAaaaRecord,
                    noARecord = e.noARecord,
                    detail = msg,
                )
            } catch (e: UnknownHostException) {
                AppLogger.e(LogCategory.NTP, "NTP $host:$port failed: Cannot resolve \"$host\"")
                return@withContext NtpResult.DnsFailure(host)
            }

            // Check for cancellation before the blocking getTime() call
            ensureActive()
            val info: TimeInfo = try {
                kotlinx.coroutines.suspendCancellableCoroutine { continuation ->
                    continuation.invokeOnCancellation {
                        runCatching { client.close() }
                    }
                    try {
                        val result = client.getTime(address, port)
                        continuation.resumeWith(Result.success(result))
                    } catch (e: Exception) {
                        continuation.resumeWith(Result.failure(e))
                    }
                }
            } catch (e: SocketException) {
                ensureActive()
                // A SocketException with "Network is unreachable" means no connectivity.
                val msg = e.message ?: ""
                return@withContext if (msg.contains("unreachable", ignoreCase = true) ||
                    msg.contains("connect failed", ignoreCase = true)
                ) {
                    AppLogger.w(LogCategory.NTP, "NTP $host:$port no network: $msg")
                    NtpResult.NoNetwork
                } else {
                    AppLogger.w(LogCategory.NTP, "NTP $host:$port socket timeout/error: $msg")
                    NtpResult.Timeout(host)   // Most other socket errors are effectively timeouts.
                }
            } catch (e: java.net.SocketTimeoutException) {
                ensureActive()
                AppLogger.w(LogCategory.NTP, "NTP $host:$port timed out")
                return@withContext NtpResult.Timeout(host)
            }

            // computeDetails() populates offset and delay from the four NTP timestamps.
            info.computeDetails()

            val offset: Long = info.offset
            val delay: Long  = info.delay

            val transmitTime: Long =
                info.message.transmitTimeStamp?.time ?: System.currentTimeMillis()
            val serverTime = SimpleDateFormat(DATE_PATTERN, Locale.getDefault())
                .format(Date(transmitTime))

            AppLogger.i(
                LogCategory.NTP,
                "NTP $host:$port (${address.hostAddress}) offset=${offset}ms delay=${delay}ms",
            )
            NtpResult.Success(
                serverTime = serverTime,
                offsetMs   = offset,
                delayMs    = delay,
                resolvedIp = address.hostAddress,
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            ensureActive()
            AppLogger.e(LogCategory.NTP, "NTP $host:$port failed", throwable = e)
            NtpResult.Error(e.localizedMessage ?: "Unknown error")
        } finally {
            client.close()
        }
    }
}
