package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import android.net.ConnectivityManager
import android.net.DnsResolver
import android.os.Build
import android.os.CancellationSignal
import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsKeys
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.xbill.DNS.AAAARecord
import org.xbill.DNS.ARecord
import org.xbill.DNS.DClass
import org.xbill.DNS.Message
import org.xbill.DNS.Name
import org.xbill.DNS.PTRRecord
import org.xbill.DNS.Rcode
import org.xbill.DNS.Record
import org.xbill.DNS.Resolver
import org.xbill.DNS.ReverseMap
import org.xbill.DNS.Section
import org.xbill.DNS.SimpleResolver
import org.xbill.DNS.Type
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.UnknownHostException
import java.time.Duration
import java.util.concurrent.CompletionException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class DnsAddressFamily {
    SYSTEM,
    IPV4_ONLY,
    IPV6_ONLY,
}

/** Where a custom DNS server override originated, for user-facing failure and trace messages. */
enum class DnsServerSource {
    APP_SETTINGS,
    BULK_CONFIG,
    COMMAND_FLAG;

    fun traceLabel(): String = when (this) {
        APP_SETTINGS -> "App Settings"
        BULK_CONFIG -> "bulk \"dns-server\""
        COMMAND_FLAG -> "--dns-server"
    }
}

/**
 * Validated custom DNS server endpoint: a single IPv4 or IPv6 literal with an optional port
 * (`1..65535`, default `53`) and origin [source].
 *
 * Hostnames/FQDNs, unbracketed IPv6+port, unspecified (`0.0.0.0`, `::`), multicast, and
 * broadcast (`255.255.255.255`) addresses are rejected by [parse].
 */
data class DnsServerSpec(
    val host: String,
    val address: InetAddress,
    val port: Int = DEFAULT_PORT,
    val source: DnsServerSource = DnsServerSource.APP_SETTINGS,
) {
    /** Canonical `ip:port` or `[ipv6]:port` (always includes port). */
    val hostPort: String
        get() = if (address is Inet6Address) "[$host]:$port" else "$host:$port"

    /** Display form omitting `:53` when using the default DNS port. */
    val displayString: String
        get() = when {
            port == DEFAULT_PORT -> host
            address is Inet6Address -> "[$host]:$port"
            else -> "$host:$port"
        }

    /** Formats the server + origin snippet for error messages. */
    fun formatFailureSource(): String = when (source) {
        DnsServerSource.APP_SETTINGS -> "$hostPort (configured in App Settings)"
        DnsServerSource.BULK_CONFIG -> "bulk \"dns-server\" $hostPort"
        DnsServerSource.COMMAND_FLAG -> "--dns-server $hostPort"
    }

    /** Formats the server + origin snippet for diagnostic traces (`<server[:port]> (<source>)`). */
    fun formatTrace(): String = "$displayString (${source.traceLabel()})"

    /** Returns `true` if [other] targets the exact same IP address and UDP/TCP port. */
    fun sameEndpointAs(other: DnsServerSpec): Boolean {
        if (port != other.port) return false
        val a = address
        val b = other.address
        if (!a.address.contentEquals(b.address)) return false
        if (a is Inet6Address && b is Inet6Address) {
            if (a.scopeId != b.scopeId) return false
            if (a.scopedInterface?.name != b.scopedInterface?.name) return false
        }
        return true
    }

    companion object {
        const val DEFAULT_PORT = 53

        /**
         * Parses [raw] into a [DnsServerSpec], or returns `null` if blank or invalid.
         *
         * Valid forms:
         *  - `1.0.0.1`
         *  - `8.8.8.8:5353`
         *  - `2001:4860:4860::8888`
         *  - `[2001:4860:4860::8888]`
         *  - `[2001:4860:4860::8888]:5353`
         *  - IPv6 with sanitized `%zone` (e.g. `fe80::1%wlan0` or `[fe80::1%wlan0]:5353`)
         */
        fun parse(
            raw: String,
            source: DnsServerSource = DnsServerSource.APP_SETTINGS,
        ): DnsServerSpec? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            if (trimmed.any { it.isWhitespace() }) return null

            val hostPart: String
            val port: Int
            val address: InetAddress

            if (trimmed.startsWith("[")) {
                val closeIdx = trimmed.indexOf(']')
                if (closeIdx <= 1) return null
                hostPart = trimmed.substring(1, closeIdx)
                val suffix = trimmed.substring(closeIdx + 1)
                port = when {
                    suffix.isEmpty() -> DEFAULT_PORT
                    suffix.startsWith(":") -> parseStrictPort(suffix.substring(1)) ?: return null
                    else -> return null
                }
                address = DnsResolutionHelper.parseIpv6LiteralStrict(hostPart) ?: return null
            } else {
                if (trimmed.contains('[') || trimmed.contains(']')) return null
                val colonCount = trimmed.count { it == ':' }
                when {
                    colonCount == 0 -> {
                        hostPart = trimmed
                        port = DEFAULT_PORT
                        val ipv4Bytes = DnsResolutionHelper.parseIpv4Bytes(hostPart) ?: return null
                        address = InetAddress.getByAddress(hostPart, ipv4Bytes)
                    }
                    colonCount == 1 -> {
                        val idx = trimmed.indexOf(':')
                        hostPart = trimmed.substring(0, idx)
                        port = parseStrictPort(trimmed.substring(idx + 1)) ?: return null
                        val ipv4Bytes = DnsResolutionHelper.parseIpv4Bytes(hostPart) ?: return null
                        address = InetAddress.getByAddress(hostPart, ipv4Bytes)
                    }
                    else -> {
                        // Unbracketed IPv6 literal (no port allowed; brackets required for port)
                        hostPart = trimmed
                        port = DEFAULT_PORT
                        address = DnsResolutionHelper.parseIpv6LiteralStrict(hostPart) ?: return null
                    }
                }
            }

            if (DnsResolutionHelper.isUnsafeDnsServerAddress(address)) return null

            return DnsServerSpec(
                host = hostPart,
                address = address,
                port = port,
                source = source,
            )
        }

        private fun parseStrictPort(rawPort: String): Int? {
            if (rawPort.isEmpty() || rawPort.length > 5) return null
            if (!rawPort.all { it in '0'..'9' }) return null
            val parsed = rawPort.toIntOrNull() ?: return null
            return parsed.takeIf { it in 1..65535 }
        }
    }
}

/** Coroutine context element carrying the active operation timeout budget for custom DNS queries. */
class DnsTimeoutBudget(val timeoutMs: Long) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<DnsTimeoutBudget>
}

/** Result of testing reachability of a configured custom DNS server in Settings. */
data class DnsServerTestResult(
    val success: Boolean,
    val latencyMs: Long = 0L,
    val rcode: String? = null,
    val errorDetail: String? = null,
)

/**
 * Thrown when a DNS lookup explicitly routed through a custom [dnsServer] fails
 * (timeout, unreachable server, NXDOMAIN, SERVFAIL, or no matching record).
 * Never falls back to system DNS.
 */
class CustomDnsResolutionException(
    val host: String,
    val dnsServer: DnsServerSpec,
    val reason: String,
    val noAaaaRecord: Boolean = false,
    val noARecord: Boolean = false,
    cause: Throwable? = null,
) : UnknownHostException(
    "DNS lookup for \"$host\" via ${dnsServer.formatFailureSource()} failed: $reason"
) {
    init {
        if (cause != null) initCause(cause)
    }
}

/** Thrown when explicit AAAA DNS resolution finds no IPv6 (AAAA) record for [host]. */
class NoAaaaRecordException(val host: String) :
    UnknownHostException("No AAAA record found for \"$host\"")

/** Thrown when explicit A DNS resolution finds no IPv4 (A) record for [host]. */
class NoARecordException(val host: String) :
    UnknownHostException("No A record found for \"$host\"")

/** Thrown when IPv6 operation is requested on a device/network without a routable IPv6 address. */
class NoIpv6NetworkException(
    message: String = "Device has no routable IPv6 address",
) : IOException(message)

/** Thrown when IPv4 operation is requested on a device/network without a routable IPv4 address. */
class NoIpv4NetworkException(
    message: String = "Device has no routable IPv4 address",
) : IOException(message)

/**
 * Abstraction for host resolution and device IPv6/IPv4 availability checks.
 *
 * Extracted as an interface so repositories, ViewModels, and unit tests can
 * verify literal IP bypass, AAAA-only / A-only resolution, and single-stack device handling.
 */
interface HostResolver {
    /**
     * Resolves [host] to an [InetAddress].
     *
     * - Literal IPv4/IPv6 strings bypass DNS lookup completely.
     * - When [forceIpv6] is `true`, FQDN resolution explicitly queries AAAA records
     *   with no fallback to IPv4 A records.
     */
    suspend fun resolve(host: String, forceIpv6: Boolean): InetAddress

    /**
     * Resolves [host] to an [InetAddress] honoring [addressFamily].
     */
    suspend fun resolve(host: String, addressFamily: DnsAddressFamily): InetAddress = when (addressFamily) {
        DnsAddressFamily.IPV6_ONLY -> resolve(host, true)
        DnsAddressFamily.SYSTEM -> resolve(host, false)
        DnsAddressFamily.IPV4_ONLY -> {
            val resolved = resolve(host, false)
            if (resolved !is Inet4Address && !DnsResolutionHelper.isLiteralAddress(host)) {
                throw NoARecordException(host)
            }
            resolved
        }
    }

    /**
     * Resolves [host] to all matching [InetAddress] records in order.
     *
     * Default delegates to [resolve] so existing test fakes remain compatible.
     */
    suspend fun resolveAll(host: String, forceIpv6: Boolean): List<InetAddress> =
        listOf(resolve(host, forceIpv6))

    /**
     * Resolves [host] to all matching [InetAddress] records honoring [addressFamily].
     */
    suspend fun resolveAll(host: String, addressFamily: DnsAddressFamily): List<InetAddress> = when (addressFamily) {
        DnsAddressFamily.IPV6_ONLY -> resolveAll(host, true)
        DnsAddressFamily.SYSTEM -> resolveAll(host, false)
        DnsAddressFamily.IPV4_ONLY -> {
            val resolved = resolveAll(host, false)
            if (DnsResolutionHelper.isLiteralAddress(host)) {
                resolved
            } else {
                val ipv4 = resolved.filterIsInstance<Inet4Address>()
                if (ipv4.isEmpty()) throw NoARecordException(host)
                ipv4
            }
        }
    }

    /**
     * Returns `true` if the device's active network (or interfaces) currently has
     * at least one routable (non-link-local, non-loopback) IPv6 address.
     */
    fun hasDeviceIpv6Address(): Boolean

    /**
     * Returns `true` if the device's active network (or interfaces) currently has
     * at least one non-loopback IPv4 address.
     */
    fun hasDeviceIpv4Address(): Boolean = true

    /**
     * Returns the currently active custom [DnsServerSpec], or `null` when using system DNS.
     */
    suspend fun activeDnsServer(): DnsServerSpec? = null

    /**
     * Returns a [HostResolver] scoped to [spec] (when non-null) and optional [timeoutMs] budget.
     * Passing `spec = null` preserves this resolver's existing DNS server provider while optionally
     * applying [timeoutMs].
     */
    fun withDnsServer(spec: DnsServerSpec?, timeoutMs: Long? = null): HostResolver =
        if (spec == null && timeoutMs == null) {
            this
        } else {
            ScopedDnsHostResolver(delegate = this, overrideSpec = spec, timeoutMs = timeoutMs)
        }
}

/**
 * Reads [HostResolver.activeDnsServer] defensively so strict unit-test mocks that only stub
 * `resolve` / `resolveAll` default cleanly to `null` (system DNS).
 */
internal suspend fun HostResolver.safeActiveDnsServer(): DnsServerSpec? =
    runCatching { activeDnsServer() }.getOrNull()

private class ScopedDnsHostResolver(
    private val delegate: HostResolver,
    private val overrideSpec: DnsServerSpec?,
    private val timeoutMs: Long?,
) : HostResolver {

    override suspend fun activeDnsServer(): DnsServerSpec? =
        overrideSpec ?: delegate.activeDnsServer()

    override suspend fun resolve(host: String, forceIpv6: Boolean): InetAddress =
        resolve(host, if (forceIpv6) DnsAddressFamily.IPV6_ONLY else DnsAddressFamily.SYSTEM)

    override suspend fun resolve(host: String, addressFamily: DnsAddressFamily): InetAddress {
        val spec = overrideSpec
        if (spec == null) {
            return if (timeoutMs != null) {
                withContext(DnsTimeoutBudget(timeoutMs)) {
                    delegate.resolve(host, addressFamily)
                }
            } else {
                delegate.resolve(host, addressFamily)
            }
        }
        return DnsResolutionHelper.resolveHost(
            host = host,
            addressFamily = addressFamily,
            context = null,
            dnsServer = spec,
            timeoutMs = timeoutMs,
            hasDeviceIpv4 = delegate::hasDeviceIpv4Address,
            hasDeviceIpv6 = delegate::hasDeviceIpv6Address,
        )
    }

    override suspend fun resolveAll(host: String, forceIpv6: Boolean): List<InetAddress> =
        resolveAll(host, if (forceIpv6) DnsAddressFamily.IPV6_ONLY else DnsAddressFamily.SYSTEM)

    override suspend fun resolveAll(host: String, addressFamily: DnsAddressFamily): List<InetAddress> {
        val spec = overrideSpec
        if (spec == null) {
            return if (timeoutMs != null) {
                withContext(DnsTimeoutBudget(timeoutMs)) {
                    delegate.resolveAll(host, addressFamily)
                }
            } else {
                delegate.resolveAll(host, addressFamily)
            }
        }
        return DnsResolutionHelper.resolveAllHosts(
            host = host,
            addressFamily = addressFamily,
            context = null,
            dnsServer = spec,
            timeoutMs = timeoutMs,
            hasDeviceIpv4 = delegate::hasDeviceIpv4Address,
            hasDeviceIpv6 = delegate::hasDeviceIpv6Address,
        )
    }

    override fun hasDeviceIpv6Address(): Boolean = delegate.hasDeviceIpv6Address()

    override fun hasDeviceIpv4Address(): Boolean = delegate.hasDeviceIpv4Address()

    override fun withDnsServer(spec: DnsServerSpec?, timeoutMs: Long?): HostResolver =
        ScopedDnsHostResolver(
            delegate = delegate,
            overrideSpec = spec ?: overrideSpec,
            timeoutMs = timeoutMs ?: this.timeoutMs,
        )
}

/**
 * Default [HostResolver] implementation using Android [DnsResolver] (API 29+)
 * and `dnsjava` `Type.AAAA` / `Type.A` against the active network's DNS servers (API 26–28),
 * or strictly routing through a configured custom [DnsServerSpec] via `dnsjava`.
 */
class AndroidHostResolver(
    private val context: Context? = null,
    private val dnsServerProvider: (suspend () -> DnsServerSpec?)? = null,
    private val timeoutMsProvider: (() -> Long?)? = null,
) : HostResolver {

    override suspend fun activeDnsServer(): DnsServerSpec? = dnsServerProvider?.invoke()

    override suspend fun resolve(host: String, forceIpv6: Boolean): InetAddress =
        resolve(host, if (forceIpv6) DnsAddressFamily.IPV6_ONLY else DnsAddressFamily.SYSTEM)

    override suspend fun resolve(host: String, addressFamily: DnsAddressFamily): InetAddress =
        DnsResolutionHelper.resolveHost(
            host = host,
            addressFamily = addressFamily,
            context = context,
            dnsServer = activeDnsServer(),
            timeoutMs = timeoutMsProvider?.invoke(),
        )

    override suspend fun resolveAll(host: String, forceIpv6: Boolean): List<InetAddress> =
        resolveAll(host, if (forceIpv6) DnsAddressFamily.IPV6_ONLY else DnsAddressFamily.SYSTEM)

    override suspend fun resolveAll(host: String, addressFamily: DnsAddressFamily): List<InetAddress> =
        DnsResolutionHelper.resolveAllHosts(
            host = host,
            addressFamily = addressFamily,
            context = context,
            dnsServer = activeDnsServer(),
            timeoutMs = timeoutMsProvider?.invoke(),
        )

    override fun hasDeviceIpv6Address(): Boolean =
        DnsResolutionHelper.hasDeviceIpv6Address(context)

    override fun hasDeviceIpv4Address(): Boolean =
        DnsResolutionHelper.hasDeviceIpv4Address(context)

    override fun withDnsServer(spec: DnsServerSpec?, timeoutMs: Long?): HostResolver =
        AndroidHostResolver(
            context = context,
            dnsServerProvider = if (spec != null) {
                { spec }
            } else {
                dnsServerProvider
            },
            timeoutMsProvider = if (timeoutMs != null) {
                { timeoutMs }
            } else {
                timeoutMsProvider
            },
        )
}

/**
 * Centralized DNS & IPv6 helpers shared across NTP, Port Scan, Google Time Sync,
 * HTTPS Cert, Traceroute, Proxy, and Bulk Actions.
 */
object DnsResolutionHelper {

    private const val DEFAULT_CUSTOM_DNS_TIMEOUT_MS = 5_000L
    internal const val MAX_CUSTOM_DNS_TIMEOUT_MS = SettingsKeys.MAX_TIMEOUT_SECONDS * 1_000L
    private const val MIN_CUSTOM_DNS_TIMEOUT_MS = 100L
    private val DNS_TIMEOUT = Duration.ofMillis(DEFAULT_CUSTOM_DNS_TIMEOUT_MS)
    private val ZONE_ID_REGEX = Regex("^[A-Za-z0-9._-]{1,16}$")

    /**
     * Injectable [Resolver] factory for custom DNS queries (overridable in unit tests).
     * When `null`, creates a standard `dnsjava` [SimpleResolver] bound to `(spec.address, spec.port)`.
     */
    @Volatile
    internal var customResolverFactory: ((DnsServerSpec) -> Resolver)? = null

    /**
     * Extracts the bare host / IP literal from a user-entered host, `host:port`,
     * `host/path`, or full `http(s)://...` URL (stripping brackets around IPv6 literals).
     */
    fun extractHostFromInput(input: String): String {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return ""

        val withoutScheme = when {
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed.substring(8)
            trimmed.startsWith("http://", ignoreCase = true) -> trimmed.substring(7)
            trimmed.contains("://") -> trimmed.substringAfter("://")
            else -> trimmed
        }

        val authority = withoutScheme
            .substringBefore('#')
            .substringBefore('/')
            .substringBefore('?')
            .substringAfterLast('@')
            .trim()
        if (authority.isEmpty()) return ""

        if (authority.startsWith("[")) {
            val closeIdx = authority.indexOf(']')
            if (closeIdx > 1) return authority.substring(1, closeIdx)
        }

        // Unbracketed IPv6 literals contain 2+ colons and must not be split on the last ':'.
        if (authority.count { it == ':' } >= 2 || parseLiteralAddress(authority) is Inet6Address) {
            return authority
        }

        val colonIdx = authority.lastIndexOf(':')
        if (colonIdx > 0 && colonIdx < authority.length - 1) {
            val potentialPort = authority.substring(colonIdx + 1)
            if (potentialPort.all { it.isDigit() }) {
                return authority.substring(0, colonIdx)
            }
        }
        return authority
    }

    /**
     * Returns `true` when [hostOrUrl] resolves syntactically to an IPv4 or IPv6 literal
     * (i.e. DNS lookup will be bypassed regardless of global IPv6 DNS settings).
     */
    fun isLiteralAddress(hostOrUrl: String): Boolean {
        val host = extractHostFromInput(hostOrUrl)
        return host.isNotEmpty() && parseLiteralAddress(host) != null
    }

    /**
     * Computes whether an operation targeting [hostOrUrl] effectively runs as IPv6:
     *  - IPv6 literal -> `true` (even if global [forceIpv6] is `false`)
     *  - IPv4 literal -> `false` (even if global [forceIpv6] is `true`)
     *  - FQDN -> [forceIpv6]
     */
    fun isEffectiveIpv6(hostOrUrl: String, forceIpv6: Boolean): Boolean =
        isEffectiveIpv6(
            hostOrUrl = hostOrUrl,
            addressFamily = if (forceIpv6) DnsAddressFamily.IPV6_ONLY else DnsAddressFamily.SYSTEM,
        )

    /**
     * Computes whether an operation targeting [hostOrUrl] effectively runs as IPv6
     * under [addressFamily].
     */
    fun isEffectiveIpv6(hostOrUrl: String, addressFamily: DnsAddressFamily): Boolean {
        val host = extractHostFromInput(hostOrUrl)
        val wantIpv6 = addressFamily == DnsAddressFamily.IPV6_ONLY
        if (host.isEmpty()) return wantIpv6
        return when (parseLiteralAddress(host)) {
            is Inet6Address -> true
            is Inet4Address -> false
            else -> wantIpv6
        }
    }

    /**
     * Returns `true` when [addressFamily] is [DnsAddressFamily.IPV4_ONLY] and [hostOrUrl]
     * is an FQDN (not a literal IPv4/IPv6 address, which bypasses DNS).
     */
    fun isEffectiveForcedIpv4(hostOrUrl: String, addressFamily: DnsAddressFamily): Boolean {
        if (addressFamily != DnsAddressFamily.IPV4_ONLY) return false
        val host = extractHostFromInput(hostOrUrl)
        if (host.isEmpty()) return true
        return parseLiteralAddress(host) == null
    }

    /**
     * Parses [host] if it is an IPv4 or IPv6 literal (including bracketed `[::1]`)
     * without invoking any DNS resolution. Returns `null` if [host] is a hostname/FQDN.
     */
    fun parseLiteralAddress(host: String): InetAddress? {
        val trimmed = host.trim()
        if (trimmed.isEmpty()) return null

        val unwrapped = if (trimmed.startsWith("[") && trimmed.endsWith("]") && trimmed.length > 2) {
            trimmed.substring(1, trimmed.length - 1)
        } else {
            trimmed
        }

        // 1. Check pure IPv4 literal
        parseIpv4Bytes(unwrapped)?.let { bytes ->
            return InetAddress.getByAddress(unwrapped, bytes)
        }

        // 2. Check IPv6 literal (with optional sanitized %zoneId)
        return parseIpv6LiteralStrict(unwrapped)
    }

    /**
     * Strictly parses an unbracketed IPv6 literal with an optional `%zone` scope suffix.
     * Validates numeric IPv6 hex bytes purely in Kotlin first and restricts `%zone` to
     * `[A-Za-z0-9._-]{1,16}` so no system DNS lookup can ever be triggered.
     */
    internal fun parseIpv6LiteralStrict(raw: String): Inet6Address? {
        if (raw.isEmpty()) return null
        val zoneIdx = raw.indexOf('%')
        val addrPart = if (zoneIdx >= 0) raw.substring(0, zoneIdx) else raw
        val zonePart = if (zoneIdx >= 0) raw.substring(zoneIdx + 1) else null

        val ipv6Bytes = parseIpv6Bytes(addrPart) ?: return null
        if (zonePart != null) {
            if (!ZONE_ID_REGEX.matches(zonePart)) return null
            // Pure numeric IPv6 validated above; numeric literal with sanitized scope never triggers DNS.
            val parsed = runCatching { InetAddress.getByName("$addrPart%$zonePart") as? Inet6Address }.getOrNull()
            return parsed ?: runCatching { Inet6Address.getByAddress(addrPart, ipv6Bytes, null) }.getOrNull()
        }
        // Always preserve Inet6Address when parsing pure IPv6 literals (even ::ffff:a.b.c.d)
        return Inet6Address.getByAddress(addrPart, ipv6Bytes, null)
    }

    /**
     * Security guard (S1): rejects unspecified (`0.0.0.0`, `::`), multicast (`224.0.0.0/4`,
     * `ff00::/8`), and limited broadcast (`255.255.255.255`) addresses — including IPv4-mapped
     * IPv6 equivalents. Loopback (`127.0.0.1`, `::1`) and private RFC1918/ULA remain allowed.
     */
    internal fun isUnsafeDnsServerAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isMulticastAddress) return true
        val bytes = address.address
        if (bytes.size == 4) {
            val isBroadcast = bytes.all { (it.toInt() and 0xFF) == 0xFF }
            if (isBroadcast) return true
        } else if (bytes.size == 16 && isIpv4MappedIpv6(bytes)) {
            val b0 = bytes[12].toInt() and 0xFF
            val b1 = bytes[13].toInt() and 0xFF
            val b2 = bytes[14].toInt() and 0xFF
            val b3 = bytes[15].toInt() and 0xFF
            val isMappedUnspecified = b0 == 0 && b1 == 0 && b2 == 0 && b3 == 0
            val isMappedBroadcast = b0 == 255 && b1 == 255 && b2 == 255 && b3 == 255
            val isMappedMulticast = (b0 and 0xF0) == 0xE0
            if (isMappedUnspecified || isMappedBroadcast || isMappedMulticast) return true
        }
        return false
    }

    private fun isIpv4MappedIpv6(bytes: ByteArray): Boolean {
        if (bytes.size != 16) return false
        for (i in 0 until 10) {
            if (bytes[i] != 0.toByte()) return false
        }
        return (bytes[10].toInt() and 0xFF) == 0xFF && (bytes[11].toInt() and 0xFF) == 0xFF
    }

    /**
     * Resolves [host] to an [InetAddress].
     *
     * - If [host] is already an IPv4 or IPv6 literal, DNS lookup is completely bypassed.
     * - If [forceIpv6] is `false`, uses standard [InetAddress.getByName].
     * - If [forceIpv6] is `true`, explicitly queries AAAA records with no fallback to A records.
     */
    suspend fun resolveHost(
        host: String,
        forceIpv6: Boolean,
        context: Context? = null,
    ): InetAddress = resolveHost(
        host = host,
        addressFamily = if (forceIpv6) DnsAddressFamily.IPV6_ONLY else DnsAddressFamily.SYSTEM,
        context = context,
    )

    /**
     * Resolves [host] to an [InetAddress] honoring [addressFamily] and optional [dnsServer].
     *
     * - Literal IPv4/IPv6 strings bypass DNS lookup completely.
     * - When [dnsServer] is non-null, queries go exclusively to [dnsServer] via `dnsjava`
     *   with strict failure and source reminder (never falls back to system DNS).
     * - When [dnsServer] is null, uses platform/system DNS according to [addressFamily].
     */
    suspend fun resolveHost(
        host: String,
        addressFamily: DnsAddressFamily,
        context: Context? = null,
        dnsServer: DnsServerSpec? = null,
        timeoutMs: Long? = null,
        hasDeviceIpv4: (() -> Boolean)? = null,
        hasDeviceIpv6: (() -> Boolean)? = null,
    ): InetAddress {
        val all = resolveAllHosts(
            host = host,
            addressFamily = addressFamily,
            context = context,
            dnsServer = dnsServer,
            timeoutMs = timeoutMs,
            hasDeviceIpv4 = hasDeviceIpv4,
            hasDeviceIpv6 = hasDeviceIpv6,
        )
        return all.first()
    }

    /**
     * Resolves [host] to all matching [InetAddress] records.
     *
     * - Literal IPv4/IPv6 strings bypass DNS lookup completely.
     * - When [forceIpv6] is `false`, returns all system `A`/`AAAA` addresses via [InetAddress.getAllByName].
     * - When [forceIpv6] is `true`, explicitly queries all `AAAA` records with no fallback to `A` records.
     */
    suspend fun resolveAllHosts(
        host: String,
        forceIpv6: Boolean,
        context: Context? = null,
    ): List<InetAddress> = resolveAllHosts(
        host = host,
        addressFamily = if (forceIpv6) DnsAddressFamily.IPV6_ONLY else DnsAddressFamily.SYSTEM,
        context = context,
    )

    /**
     * Resolves [host] to all matching [InetAddress] records honoring [addressFamily]
     * and optional custom [dnsServer].
     */
    suspend fun resolveAllHosts(
        host: String,
        addressFamily: DnsAddressFamily,
        context: Context? = null,
        dnsServer: DnsServerSpec? = null,
        timeoutMs: Long? = null,
        hasDeviceIpv4: (() -> Boolean)? = null,
        hasDeviceIpv6: (() -> Boolean)? = null,
    ): List<InetAddress> {
        val trimmed = host.trim()
        if (trimmed.isEmpty()) throw UnknownHostException("Empty host")

        val checkDeviceIpv6: (() -> Boolean)? = hasDeviceIpv6 ?: context?.let { ctx ->
            { hasDeviceIpv6Address(ctx) }
        }
        val checkDeviceIpv4: (() -> Boolean)? = hasDeviceIpv4 ?: context?.let { ctx ->
            { hasDeviceIpv4Address(ctx) }
        }

        val literal = parseLiteralAddress(trimmed)
        if (literal != null) {
            if (addressFamily == DnsAddressFamily.IPV6_ONLY && literal !is Inet4Address && checkDeviceIpv6 != null && !checkDeviceIpv6()) {
                throw NoIpv6NetworkException()
            }
            if (addressFamily == DnsAddressFamily.IPV4_ONLY && literal is Inet4Address && !literal.isLoopbackAddress && checkDeviceIpv4 != null && !checkDeviceIpv4()) {
                throw NoIpv4NetworkException()
            }
            return listOf(literal)
        }

        // Target-family reachability check (orthogonal to DNS server IP family)
        if (addressFamily == DnsAddressFamily.IPV6_ONLY && checkDeviceIpv6 != null && !checkDeviceIpv6()) {
            throw NoIpv6NetworkException()
        }
        if (addressFamily == DnsAddressFamily.IPV4_ONLY && checkDeviceIpv4 != null && !checkDeviceIpv4()) {
            throw NoIpv4NetworkException()
        }

        if (dnsServer != null) {
            // Orthogonal check for reaching the DNS server's own IP family (loopback always allowed)
            checkDnsServerReachability(
                host = trimmed,
                dnsServer = dnsServer,
                checkDeviceIpv4 = checkDeviceIpv4,
                checkDeviceIpv6 = checkDeviceIpv6,
            )
            val budgetMs = resolveEffectiveTimeoutMs(timeoutMs)
            return resolveAllViaCustomDns(
                host = trimmed,
                addressFamily = addressFamily,
                dnsServer = dnsServer,
                timeoutMs = budgetMs,
            )
        }

        return withContext(Dispatchers.IO) {
            when (addressFamily) {
                DnsAddressFamily.SYSTEM -> {
                    val all = InetAddress.getAllByName(trimmed).toList()
                    if (all.isEmpty()) throw UnknownHostException(trimmed)
                    AppLogger.d(LogCategory.DNS, "Resolved $trimmed -> ${all.first().hostAddress}")
                    all
                }
                DnsAddressFamily.IPV6_ONLY -> resolveAllAaaa(trimmed, context).also { resolved ->
                    AppLogger.d(LogCategory.DNS, "Resolved AAAA $trimmed -> ${resolved.first().hostAddress}")
                }
                DnsAddressFamily.IPV4_ONLY -> resolveAllA(trimmed, context).also { resolved ->
                    AppLogger.d(LogCategory.DNS, "Resolved A $trimmed -> ${resolved.first().hostAddress}")
                }
            }
        }
    }

    private fun checkDnsServerReachability(
        host: String,
        dnsServer: DnsServerSpec,
        checkDeviceIpv4: (() -> Boolean)?,
        checkDeviceIpv6: (() -> Boolean)?,
    ) {
        if (dnsServer.address.isLoopbackAddress) return
        if (dnsServer.address is Inet6Address && checkDeviceIpv6 != null && !checkDeviceIpv6()) {
            throw CustomDnsResolutionException(
                host = host,
                dnsServer = dnsServer,
                reason = "Device has no routable IPv6 address to reach DNS server",
            )
        }
        if (dnsServer.address is Inet4Address && checkDeviceIpv4 != null && !checkDeviceIpv4()) {
            throw CustomDnsResolutionException(
                host = host,
                dnsServer = dnsServer,
                reason = "Device has no routable IPv4 address to reach DNS server",
            )
        }
    }

    private suspend fun resolveEffectiveTimeoutMs(explicitTimeoutMs: Long?): Long {
        val candidate = explicitTimeoutMs ?: coroutineContext[DnsTimeoutBudget]?.timeoutMs ?: DEFAULT_CUSTOM_DNS_TIMEOUT_MS
        return minOf(candidate, MAX_CUSTOM_DNS_TIMEOUT_MS).coerceAtLeast(MIN_CUSTOM_DNS_TIMEOUT_MS)
    }

    private fun buildCustomResolver(spec: DnsServerSpec): Resolver {
        customResolverFactory?.let { return it(spec) }
        return SimpleResolver().apply {
            setAddress(InetSocketAddress(spec.address, spec.port))
        }
    }

    private fun unwrapAsyncError(error: Throwable): Throwable {
        var current = error
        while ((current is CompletionException || current is ExecutionException) && current.cause != null) {
            current = current.cause!!
        }
        return current
    }

    internal suspend fun sendDnsQueryAsync(
        resolver: Resolver,
        query: Message,
        timeoutMs: Long,
    ): Message {
        val effectiveTimeoutMs = timeoutMs.coerceIn(MIN_CUSTOM_DNS_TIMEOUT_MS, MAX_CUSTOM_DNS_TIMEOUT_MS)
        resolver.setTimeout(Duration.ofMillis(effectiveTimeoutMs))
        return withTimeout(effectiveTimeoutMs + 250L) {
            suspendCancellableCoroutine { continuation ->
                val stage = try {
                    resolver.sendAsync(query)
                } catch (e: Throwable) {
                    if (continuation.isActive) {
                        continuation.resumeWithException(e)
                    }
                    return@suspendCancellableCoroutine
                }
                val future = stage.toCompletableFuture()
                continuation.invokeOnCancellation {
                    future.cancel(true)
                }
                stage.whenComplete { response, error ->
                    if (!continuation.isActive) return@whenComplete
                    when {
                        error != null -> continuation.resumeWithException(unwrapAsyncError(error))
                        response != null -> continuation.resume(response)
                        else -> continuation.resumeWithException(IOException("Empty DNS response"))
                    }
                }
            }
        }
    }

    private sealed class SingleTypeQueryOutcome<out T> {
        data class Answers<T>(val records: List<T>) : SingleTypeQueryOutcome<T>()
        data object NoRecords : SingleTypeQueryOutcome<Nothing>()
        data object NxDomain : SingleTypeQueryOutcome<Nothing>()
        data class Failure(val reason: String, val cause: Throwable? = null) : SingleTypeQueryOutcome<Nothing>()
    }

    private suspend fun queryCustomDnsType(
        name: Name,
        recordType: Int,
        dnsServer: DnsServerSpec,
        timeoutMs: Long,
    ): SingleTypeQueryOutcome<InetAddress> {
        val resolver = buildCustomResolver(dnsServer)
        val query = Message.newQuery(Record.newRecord(name, recordType, DClass.IN))
        val response = try {
            sendDnsQueryAsync(resolver, query, timeoutMs)
        } catch (e: TimeoutCancellationException) {
            // Re-throw if parent coroutine itself was cancelled; otherwise treat as DNS timeout
            coroutineContext.ensureActive()
            return SingleTypeQueryOutcome.Failure("timed out after ${timeoutMs}ms", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: java.net.SocketTimeoutException) {
            return SingleTypeQueryOutcome.Failure("timed out after ${timeoutMs}ms", e)
        } catch (e: Exception) {
            val detail = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            return SingleTypeQueryOutcome.Failure(detail, e)
        }

        val rcode = response.header.rcode
        if (rcode == Rcode.NXDOMAIN) {
            return SingleTypeQueryOutcome.NxDomain
        }
        if (rcode != Rcode.NOERROR) {
            return SingleTypeQueryOutcome.Failure("server responded with ${Rcode.string(rcode)}")
        }

        val answers = response.getSection(Section.ANSWER) ?: emptyList()
        val addresses: List<InetAddress> = when (recordType) {
            Type.A -> answers.filterIsInstance<ARecord>().mapNotNull { it.address as? Inet4Address }
            Type.AAAA -> answers.filterIsInstance<AAAARecord>().mapNotNull { it.address as? Inet6Address }
            else -> emptyList()
        }
        return if (addresses.isNotEmpty()) {
            SingleTypeQueryOutcome.Answers(addresses)
        } else {
            SingleTypeQueryOutcome.NoRecords
        }
    }

    internal suspend fun resolveAllViaCustomDns(
        host: String,
        addressFamily: DnsAddressFamily,
        dnsServer: DnsServerSpec,
        timeoutMs: Long = DEFAULT_CUSTOM_DNS_TIMEOUT_MS,
    ): List<InetAddress> = withContext(Dispatchers.IO) {
        val name = try {
            val raw = if (host.endsWith(".")) host else "$host."
            Name.fromString(raw)
        } catch (e: Exception) {
            throw CustomDnsResolutionException(host, dnsServer, "invalid domain name", cause = e)
        }

        when (addressFamily) {
            DnsAddressFamily.IPV4_ONLY -> {
                when (val outcome = queryCustomDnsType(name, Type.A, dnsServer, timeoutMs)) {
                    is SingleTypeQueryOutcome.Answers -> outcome.records.map { addr ->
                        InetAddress.getByAddress(host, addr.address)
                    }.also { resolved ->
                        AppLogger.d(LogCategory.DNS, "Resolved A $host -> ${resolved.first().hostAddress} via ${dnsServer.formatTrace()}")
                    }
                    SingleTypeQueryOutcome.NxDomain -> throw CustomDnsResolutionException(
                        host = host,
                        dnsServer = dnsServer,
                        reason = "NXDOMAIN (domain does not exist)",
                    )
                    SingleTypeQueryOutcome.NoRecords -> throw CustomDnsResolutionException(
                        host = host,
                        dnsServer = dnsServer,
                        reason = "No A record found",
                        noARecord = true,
                    )
                    is SingleTypeQueryOutcome.Failure -> throw CustomDnsResolutionException(
                        host = host,
                        dnsServer = dnsServer,
                        reason = outcome.reason,
                        cause = outcome.cause,
                    )
                }
            }
            DnsAddressFamily.IPV6_ONLY -> {
                when (val outcome = queryCustomDnsType(name, Type.AAAA, dnsServer, timeoutMs)) {
                    is SingleTypeQueryOutcome.Answers -> outcome.records.map { addr ->
                        Inet6Address.getByAddress(host, addr.address, null)
                    }.also { resolved ->
                        AppLogger.d(LogCategory.DNS, "Resolved AAAA $host -> ${resolved.first().hostAddress} via ${dnsServer.formatTrace()}")
                    }
                    SingleTypeQueryOutcome.NxDomain -> throw CustomDnsResolutionException(
                        host = host,
                        dnsServer = dnsServer,
                        reason = "NXDOMAIN (domain does not exist)",
                    )
                    SingleTypeQueryOutcome.NoRecords -> throw CustomDnsResolutionException(
                        host = host,
                        dnsServer = dnsServer,
                        reason = "No AAAA record found",
                        noAaaaRecord = true,
                    )
                    is SingleTypeQueryOutcome.Failure -> throw CustomDnsResolutionException(
                        host = host,
                        dnsServer = dnsServer,
                        reason = outcome.reason,
                        cause = outcome.cause,
                    )
                }
            }
            DnsAddressFamily.SYSTEM -> {
                val (aOutcome, aaaaOutcome) = coroutineScope {
                    val aDeferred = async { queryCustomDnsType(name, Type.A, dnsServer, timeoutMs) }
                    val aaaaDeferred = async { queryCustomDnsType(name, Type.AAAA, dnsServer, timeoutMs) }
                    aDeferred.await() to aaaaDeferred.await()
                }
                val aAddrs = (aOutcome as? SingleTypeQueryOutcome.Answers)?.records.orEmpty()
                    .map { InetAddress.getByAddress(host, it.address) }
                val aaaaAddrs = (aaaaOutcome as? SingleTypeQueryOutcome.Answers)?.records.orEmpty()
                    .map { Inet6Address.getByAddress(host, it.address, null) }
                val combined = aAddrs + aaaaAddrs
                if (combined.isNotEmpty()) {
                    AppLogger.d(LogCategory.DNS, "Resolved $host -> ${combined.first().hostAddress} via ${dnsServer.formatTrace()}")
                    return@withContext combined
                }
                val failure = (aOutcome as? SingleTypeQueryOutcome.Failure)
                    ?: (aaaaOutcome as? SingleTypeQueryOutcome.Failure)
                if (failure != null) {
                    throw CustomDnsResolutionException(
                        host = host,
                        dnsServer = dnsServer,
                        reason = failure.reason,
                        cause = failure.cause,
                    )
                }
                if (aOutcome is SingleTypeQueryOutcome.NxDomain || aaaaOutcome is SingleTypeQueryOutcome.NxDomain) {
                    throw CustomDnsResolutionException(
                        host = host,
                        dnsServer = dnsServer,
                        reason = "NXDOMAIN (domain does not exist)",
                    )
                }
                throw CustomDnsResolutionException(
                    host = host,
                    dnsServer = dnsServer,
                    reason = "No A or AAAA records found",
                )
            }
        }
    }

    /**
     * Performs a reverse DNS (`Type.PTR`) lookup for literal [ip] strictly against [dnsServer].
     *
     * - Returns the resolved hostname (without trailing dot) when a `PTR` record exists.
     * - Returns `null` on normal `NXDOMAIN` or `NOERROR` with 0 `PTR` records.
     * - Throws [CustomDnsResolutionException] if the custom DNS server itself errors or times out.
     */
    suspend fun resolvePtr(
        ip: String,
        dnsServer: DnsServerSpec,
        timeoutMs: Long? = null,
    ): String? = withContext(Dispatchers.IO) {
        val literal = parseLiteralAddress(ip) ?: return@withContext null
        val ptrName = try {
            ReverseMap.fromAddress(literal)
        } catch (e: Exception) {
            return@withContext null
        }
        val effectiveTimeoutMs = resolveEffectiveTimeoutMs(timeoutMs)
        val resolver = buildCustomResolver(dnsServer)
        val query = Message.newQuery(Record.newRecord(ptrName, Type.PTR, DClass.IN))
        val response = try {
            sendDnsQueryAsync(resolver, query, effectiveTimeoutMs)
        } catch (e: TimeoutCancellationException) {
            coroutineContext.ensureActive()
            throw CustomDnsResolutionException(ip, dnsServer, "timed out after ${effectiveTimeoutMs}ms", cause = e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: java.net.SocketTimeoutException) {
            throw CustomDnsResolutionException(ip, dnsServer, "timed out after ${effectiveTimeoutMs}ms", cause = e)
        } catch (e: Exception) {
            val detail = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            throw CustomDnsResolutionException(ip, dnsServer, detail, cause = e)
        }

        val rcode = response.header.rcode
        if (rcode == Rcode.NXDOMAIN) return@withContext null
        if (rcode != Rcode.NOERROR) {
            throw CustomDnsResolutionException(ip, dnsServer, "server responded with ${Rcode.string(rcode)}")
        }

        val ptrTarget = response.getSection(Section.ANSWER)
            .orEmpty()
            .filterIsInstance<PTRRecord>()
            .firstOrNull()
            ?.target
            ?.toString(true)
            ?.trim()
            ?.takeIf { it.isNotEmpty() && it != ip }
        ptrTarget
    }

    /**
     * Sends a lightweight probe (`example.com.` `Type.A`) directly to [spec] via `dnsjava`
     * to verify reachability from Settings. Treats any valid DNS reply (`NOERROR` or `NXDOMAIN`)
     * as reachable so internal/air-gapped resolvers also pass.
     */
    suspend fun testDnsServer(
        spec: DnsServerSpec,
        timeoutMs: Long = DEFAULT_CUSTOM_DNS_TIMEOUT_MS,
    ): DnsServerTestResult = withContext(Dispatchers.IO) {
        val t0 = System.currentTimeMillis()
        try {
            val resolver = buildCustomResolver(spec)
            val query = Message.newQuery(
                Record.newRecord(Name.fromString("example.com."), Type.A, DClass.IN)
            )
            val response = sendDnsQueryAsync(resolver, query, timeoutMs)
            val elapsed = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
            val rcode = response.header.rcode
            val rcodeName = Rcode.string(rcode)
            if (rcode == Rcode.NOERROR || rcode == Rcode.NXDOMAIN) {
                DnsServerTestResult(success = true, latencyMs = elapsed, rcode = rcodeName)
            } else {
                DnsServerTestResult(
                    success = false,
                    latencyMs = elapsed,
                    rcode = rcodeName,
                    errorDetail = "Server responded with $rcodeName",
                )
            }
        } catch (e: TimeoutCancellationException) {
            coroutineContext.ensureActive()
            DnsServerTestResult(
                success = false,
                latencyMs = System.currentTimeMillis() - t0,
                errorDetail = "Timed out after ${timeoutMs}ms",
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: java.net.SocketTimeoutException) {
            DnsServerTestResult(
                success = false,
                latencyMs = System.currentTimeMillis() - t0,
                errorDetail = "Timed out after ${timeoutMs}ms",
            )
        } catch (e: Exception) {
            DnsServerTestResult(
                success = false,
                latencyMs = System.currentTimeMillis() - t0,
                errorDetail = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName,
            )
        }
    }

    /**
     * Explicitly resolves [host] via AAAA DNS record only (no IPv4 fallback).
     * Wraps the resulting IPv6 bytes with the original [host] name so callers
     * preserve TLS SNI and HTTP `Host` headers without triggering another DNS lookup.
     */
    suspend fun resolveAaaa(
        host: String,
        context: Context? = null,
    ): Inet6Address = resolveAllAaaa(host, context).first()

    /**
     * Explicitly resolves all AAAA DNS records for [host] (no IPv4 fallback).
     */
    suspend fun resolveAllAaaa(
        host: String,
        context: Context? = null,
    ): List<Inet6Address> = withContext(Dispatchers.IO) {
        val resolved: List<Inet6Address> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && context != null) {
            resolveAllAaaaViaPlatformDnsResolver(host, context)
        } else {
            resolveAllAaaaViaDnsJava(host, context)
        }

        if (resolved.isEmpty()) throw NoAaaaRecordException(host)
        resolved.map { addr -> Inet6Address.getByAddress(host, addr.address, null) }
    }

    /**
     * Explicitly resolves [host] via A DNS record only (no IPv6 fallback).
     * Wraps the resulting IPv4 bytes with the original [host] name so callers
     * preserve TLS SNI and HTTP `Host` headers without triggering another DNS lookup.
     */
    suspend fun resolveA(
        host: String,
        context: Context? = null,
    ): Inet4Address = resolveAllA(host, context).first()

    /**
     * Explicitly resolves all A DNS records for [host] (no IPv6 fallback).
     */
    suspend fun resolveAllA(
        host: String,
        context: Context? = null,
    ): List<Inet4Address> = withContext(Dispatchers.IO) {
        val resolved: List<Inet4Address> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && context != null) {
            resolveAllAViaPlatformDnsResolver(host, context)
        } else {
            resolveAllAViaDnsJava(host, context)
        }

        if (resolved.isEmpty()) throw NoARecordException(host)
        resolved.map { addr -> InetAddress.getByAddress(host, addr.address) as Inet4Address }
    }

    /**
     * Returns `true` if the device has at least one routable (non-link-local,
     * non-loopback, non-unspecified) IPv6 address on the active network (or any
     * non-loopback interface when [context] is null or `LinkProperties` is unavailable).
     */
    fun hasDeviceIpv6Address(context: Context?): Boolean {
        if (context != null) {
            val fromConnectivity = runCatching {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                val activeNetwork = cm?.activeNetwork
                val linkProps = if (activeNetwork != null) cm.getLinkProperties(activeNetwork) else null
                linkProps?.linkAddresses?.any { isRoutableIpv6(it.address) }
            }.getOrNull()
            if (fromConnectivity != null) {
                return fromConnectivity
            }
        }

        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return false
            while (interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    if (isRoutableIpv6(addrs.nextElement())) return true
                }
            }
            false
        }.getOrDefault(false)
    }

    internal fun isRoutableIpv6(address: InetAddress?): Boolean {
        if (address !is Inet6Address) return false
        return !address.isLoopbackAddress &&
            !address.isLinkLocalAddress &&
            !address.isSiteLocalAddress &&
            !address.isAnyLocalAddress &&
            !address.isMulticastAddress
    }

    /**
     * Returns `true` if the device has at least one non-loopback IPv4 address
     * on the active network (or any non-loopback interface when [context] is null
     * or `LinkProperties` is unavailable).
     */
    fun hasDeviceIpv4Address(context: Context?): Boolean {
        if (context != null) {
            val fromConnectivity = runCatching {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                val activeNetwork = cm?.activeNetwork
                val linkProps = if (activeNetwork != null) cm.getLinkProperties(activeNetwork) else null
                linkProps?.linkAddresses?.any { isRoutableIpv4(it.address) }
            }.getOrNull()
            if (fromConnectivity != null) {
                return fromConnectivity
            }
        }

        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return false
            while (interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    if (isRoutableIpv4(addrs.nextElement())) return true
                }
            }
            false
        }.getOrDefault(false)
    }

    internal fun isRoutableIpv4(address: InetAddress?): Boolean {
        if (address !is Inet4Address) return false
        return !address.isLoopbackAddress &&
            !address.isAnyLocalAddress &&
            !address.isMulticastAddress
    }

    // ── Platform DnsResolver (API 29+) ────────────────────────────────────────

    @Suppress("DEPRECATION")
    private suspend fun resolveAllAaaaViaPlatformDnsResolver(
        host: String,
        context: Context,
    ): List<Inet6Address> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return emptyList()

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val activeNetwork = cm?.activeNetwork
        val executor = Executor { runnable -> runnable.run() }

        return suspendCancellableCoroutine { continuation ->
            val signal = CancellationSignal()
            continuation.invokeOnCancellation { signal.cancel() }

            val callback = object : DnsResolver.Callback<List<InetAddress>> {
                override fun onAnswer(answer: List<InetAddress>, rcode: Int) {
                    val ipv6s = answer.filterIsInstance<Inet6Address>()
                    if (continuation.isActive) {
                        continuation.resume(ipv6s)
                    }
                }

                override fun onError(error: DnsResolver.DnsException) {
                    if (continuation.isActive) {
                        continuation.resumeWithException(NoAaaaRecordException(host))
                    }
                }
            }

            try {
                DnsResolver.getInstance().query(
                    activeNetwork,
                    host,
                    DnsResolver.TYPE_AAAA,
                    DnsResolver.FLAG_EMPTY,
                    executor,
                    signal,
                    callback,
                )
            } catch (e: Exception) {
                if (continuation.isActive) {
                    continuation.resumeWithException(NoAaaaRecordException(host))
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun resolveAllAViaPlatformDnsResolver(
        host: String,
        context: Context,
    ): List<Inet4Address> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return emptyList()

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val activeNetwork = cm?.activeNetwork
        val executor = Executor { runnable -> runnable.run() }

        return suspendCancellableCoroutine { continuation ->
            val signal = CancellationSignal()
            continuation.invokeOnCancellation { signal.cancel() }

            val callback = object : DnsResolver.Callback<List<InetAddress>> {
                override fun onAnswer(answer: List<InetAddress>, rcode: Int) {
                    val ipv4s = answer.filterIsInstance<Inet4Address>()
                    if (continuation.isActive) {
                        continuation.resume(ipv4s)
                    }
                }

                override fun onError(error: DnsResolver.DnsException) {
                    if (continuation.isActive) {
                        continuation.resumeWithException(NoARecordException(host))
                    }
                }
            }

            try {
                DnsResolver.getInstance().query(
                    activeNetwork,
                    host,
                    DnsResolver.TYPE_A,
                    DnsResolver.FLAG_EMPTY,
                    executor,
                    signal,
                    callback,
                )
            } catch (e: Exception) {
                if (continuation.isActive) {
                    continuation.resumeWithException(NoARecordException(host))
                }
            }
        }
    }

    // ── dnsjava Type.AAAA fallback (API 26–28 & JVM tests) ────────────────────

    internal fun resolveAaaaViaDnsJava(
        host: String,
        context: Context?,
    ): Inet6Address? = resolveAllAaaaViaDnsJava(host, context).firstOrNull()

    internal fun resolveAllAaaaViaDnsJava(
        host: String,
        context: Context?,
    ): List<Inet6Address> {
        val name = try {
            val raw = if (host.endsWith(".")) host else "$host."
            Name.fromString(raw)
        } catch (_: Exception) {
            return emptyList()
        }

        val dnsServers = getActiveDnsServers(context)
        if (dnsServers.isNotEmpty()) {
            for (dnsServer in dnsServers) {
                val results = queryDnsServerForAllAaaa(name, dnsServer)
                if (results.isNotEmpty()) return results
            }
            return emptyList()
        }

        val defaultResults = queryDnsServerForAllAaaa(name, null)
        if (defaultResults.isNotEmpty()) return defaultResults

        return runCatching {
            InetAddress.getAllByName(host).filterIsInstance<Inet6Address>()
        }.getOrDefault(emptyList())
    }

    private fun getActiveDnsServers(context: Context?): List<InetAddress> {
        if (context == null) return emptyList()
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val network = cm?.activeNetwork ?: return@runCatching emptyList()
            cm.getLinkProperties(network)?.dnsServers.orEmpty()
        }.getOrDefault(emptyList())
    }

    private fun queryDnsServerForAllAaaa(name: Name, dnsServer: InetAddress?): List<Inet6Address> {
        return runCatching {
            val resolver = if (dnsServer != null) {
                SimpleResolver().apply {
                    setAddress(InetSocketAddress(dnsServer, 53))
                }
            } else {
                SimpleResolver()
            }
            resolver.setTimeout(DNS_TIMEOUT)
            val query = Message.newQuery(Record.newRecord(name, Type.AAAA, DClass.IN))
            val response = resolver.send(query)
            val answers = response.getSection(Section.ANSWER) ?: emptyList()
            answers.filterIsInstance<AAAARecord>()
                .mapNotNull { it.address as? Inet6Address }
        }.getOrDefault(emptyList())
    }

    // ── dnsjava Type.A fallback (API 26–28 & JVM tests) ───────────────────────

    internal fun resolveAViaDnsJava(
        host: String,
        context: Context?,
    ): Inet4Address? = resolveAllAViaDnsJava(host, context).firstOrNull()

    internal fun resolveAllAViaDnsJava(
        host: String,
        context: Context?,
    ): List<Inet4Address> {
        val name = try {
            val raw = if (host.endsWith(".")) host else "$host."
            Name.fromString(raw)
        } catch (_: Exception) {
            return emptyList()
        }

        val dnsServers = getActiveDnsServers(context)
        if (dnsServers.isNotEmpty()) {
            for (dnsServer in dnsServers) {
                val results = queryDnsServerForAllA(name, dnsServer)
                if (results.isNotEmpty()) return results
            }
            return emptyList()
        }

        val defaultResults = queryDnsServerForAllA(name, null)
        if (defaultResults.isNotEmpty()) return defaultResults

        return runCatching {
            InetAddress.getAllByName(host).filterIsInstance<Inet4Address>()
        }.getOrDefault(emptyList())
    }

    private fun queryDnsServerForAllA(name: Name, dnsServer: InetAddress?): List<Inet4Address> {
        return runCatching {
            val resolver = if (dnsServer != null) {
                SimpleResolver().apply {
                    setAddress(InetSocketAddress(dnsServer, 53))
                }
            } else {
                SimpleResolver()
            }
            resolver.setTimeout(DNS_TIMEOUT)
            val query = Message.newQuery(Record.newRecord(name, Type.A, DClass.IN))
            val response = resolver.send(query)
            val answers = response.getSection(Section.ANSWER) ?: emptyList()
            answers.filterIsInstance<ARecord>()
                .mapNotNull { it.address as? Inet4Address }
        }.getOrDefault(emptyList())
    }

    // ── HTTP/HTTPS IPv6 connection helpers (for HttpURLConnection callers) ────

    /**
     * Builds the HTTP `Host` header value for [originalHost] and optional [port]
     * (omitting default port 80 for http and 443 for https).
     */
    fun buildHostHeader(originalHost: String, port: Int, protocol: String): String {
        val isDefaultPort = port == -1 ||
            (protocol.equals("http", ignoreCase = true) && port == 80) ||
            (protocol.equals("https", ignoreCase = true) && port == 443)
        val formattedHost = if (originalHost.contains(":")) "[$originalHost]" else originalHost
        return if (isDefaultPort) formattedHost else "$formattedHost:$port"
    }

    /**
     * Rewrites a URL string so its host component becomes the literal IP address of [resolvedAddress]
     * (bracketed if IPv6), preserving protocol, port, and file/query path.
     */
    fun rewriteUrlHost(url: java.net.URL, resolvedAddress: InetAddress): java.net.URL {
        val literal = resolvedAddress.hostAddress
            ?: throw UnknownHostException("Resolved address has no literal representation")
        val bracketed = if (resolvedAddress is Inet6Address && !literal.startsWith("[")) {
            "[$literal]"
        } else {
            literal
        }
        return java.net.URL(url.protocol, bracketed, url.port, url.file)
    }

    /**
     * Configures an [HttpsURLConnection] when connecting to an IP-rewritten HTTPS URL so TLS
     * SNI and certificate hostname verification use [originalHost] instead of the IP literal.
     */
    fun configureHttpsSniAndVerifier(
        connection: HttpsURLConnection,
        originalHost: String,
    ) {
        val delegateFactory = connection.sslSocketFactory ?: (SSLSocketFactory.getDefault() as SSLSocketFactory)
        connection.sslSocketFactory = SniOverridingSslSocketFactory(delegateFactory, originalHost)
        val defaultVerifier = HttpsURLConnection.getDefaultHostnameVerifier()
        connection.hostnameVerifier = HostnameVerifier { _, session ->
            defaultVerifier.verify(originalHost, session)
        }
    }

    /**
     * Opens an [HttpURLConnection] to [urlStr], enforcing [hostResolver] AAAA/A resolution,
     * [java.net.Proxy.NO_PROXY] (preventing system ProxySelector address-family fallback), and manual
     * redirect resolution when [forceIpv6] is `true` on a direct connection.
     */
    suspend fun openHttpConnection(
        urlStr: String,
        proxy: java.net.Proxy?,
        forceIpv6: Boolean,
        hostResolver: HostResolver,
        method: String = "GET",
        connectTimeoutMs: Int = 10_000,
        readTimeoutMs: Int = 10_000,
        configure: (java.net.HttpURLConnection) -> Unit = {},
    ): Pair<java.net.HttpURLConnection, String?> = openHttpConnection(
        urlStr = urlStr,
        proxy = proxy,
        addressFamily = if (forceIpv6) DnsAddressFamily.IPV6_ONLY else DnsAddressFamily.SYSTEM,
        hostResolver = hostResolver,
        method = method,
        connectTimeoutMs = connectTimeoutMs,
        readTimeoutMs = readTimeoutMs,
        configure = configure,
    )

    /**
     * Opens an [HttpURLConnection] to [urlStr], enforcing [hostResolver] AAAA or A resolution
     * according to [addressFamily], [java.net.Proxy.NO_PROXY] (preventing system ProxySelector
     * address-family fallback), and manual redirect resolution on direct connections.
     */
    suspend fun openHttpConnection(
        urlStr: String,
        proxy: java.net.Proxy?,
        addressFamily: DnsAddressFamily,
        hostResolver: HostResolver,
        method: String = "GET",
        connectTimeoutMs: Int = 10_000,
        readTimeoutMs: Int = 10_000,
        configure: (java.net.HttpURLConnection) -> Unit = {},
    ): Pair<java.net.HttpURLConnection, String?> {
        var currentUrl = java.net.URL(urlStr)
        var currentMethod = method
        val maxRedirects = 5
        val enforceCustomResolution =
            addressFamily != DnsAddressFamily.SYSTEM || hostResolver.safeActiveDnsServer() != null

        for (hop in 0..maxRedirects) {
            val isDirect = proxy == null || proxy.type() == java.net.Proxy.Type.DIRECT
            val literal = parseLiteralAddress(currentUrl.host)
            var resolvedIp: String? = literal?.hostAddress

            val conn: java.net.HttpURLConnection = if (enforceCustomResolution && isDirect) {
                val resolvedAddr = hostResolver.resolve(currentUrl.host, addressFamily)
                resolvedIp = resolvedAddr.hostAddress
                val connUrl = if (literal == null) {
                    rewriteUrlHost(currentUrl, resolvedAddr)
                } else {
                    currentUrl
                }
                val directProxy = proxy ?: java.net.Proxy.NO_PROXY
                (connUrl.openConnection(directProxy) as java.net.HttpURLConnection).apply {
                    if (literal == null) {
                        setRequestProperty(
                            "Host",
                            buildHostHeader(currentUrl.host, currentUrl.port, currentUrl.protocol),
                        )
                        if (this is HttpsURLConnection) {
                            configureHttpsSniAndVerifier(this, currentUrl.host)
                        }
                    }
                    instanceFollowRedirects = false
                }
            } else {
                val opened = if (proxy != null) {
                    currentUrl.openConnection(proxy) as java.net.HttpURLConnection
                } else {
                    currentUrl.openConnection() as java.net.HttpURLConnection
                }
                opened.apply {
                    instanceFollowRedirects = true
                }
            }

            conn.requestMethod = currentMethod
            conn.connectTimeout = connectTimeoutMs
            conn.readTimeout = readTimeoutMs
            configure(conn)

            if (!(enforceCustomResolution && isDirect)) {
                return conn to resolvedIp
            }

            val code = conn.responseCode
            if (code in setOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank() || hop == maxRedirects) {
                    return conn to resolvedIp
                }
                currentUrl = java.net.URL(currentUrl, location)
                if (code != 307 && code != 308 && currentMethod != "HEAD") {
                    currentMethod = "GET"
                }
                continue
            }

            return conn to resolvedIp
        }

        throw IOException("Too many redirects")
    }

    /**
     * Sets explicit TLS SNI ([SNIHostName]) on [socket] for [host] when [host] is not an IP literal.
     */
    fun applySniHostName(socket: SSLSocket, host: String) {
        if (parseLiteralAddress(host) != null) return
        runCatching {
            val params = socket.sslParameters
            params.serverNames = listOf(SNIHostName(host))
            socket.sslParameters = params
        }
    }

    // ── Pure-Kotlin IPv4 & IPv6 literal parsers (zero DNS) ────────────────────

    internal fun parseIpv4Bytes(ip: String): ByteArray? {
        val parts = ip.split('.')
        if (parts.size != 4) return null
        val bytes = ByteArray(4)
        for (i in 0 until 4) {
            val part = parts[i]
            if (part.isEmpty() || !part.all { it.isDigit() }) return null
            if (part.length > 1 && part.startsWith('0')) return null
            val value = part.toIntOrNull() ?: return null
            if (value !in 0..255) return null
            bytes[i] = value.toByte()
        }
        return bytes
    }

    internal fun parseIpv6Bytes(ip: String): ByteArray? {
        if (ip.isEmpty() || !ip.contains(':')) return null
        val doubleColonIndex = ip.indexOf("::")
        if (doubleColonIndex != -1 && ip.indexOf("::", doubleColonIndex + 2) != -1) {
            return null // At most one "::" allowed
        }

        val leftStr: String
        val rightStr: String
        if (doubleColonIndex != -1) {
            leftStr = ip.substring(0, doubleColonIndex)
            rightStr = ip.substring(doubleColonIndex + 2)
        } else {
            leftStr = ip
            rightStr = ""
        }

        val leftGroups = if (leftStr.isEmpty()) emptyList() else leftStr.split(':')
        val rightGroupsRaw = if (rightStr.isEmpty()) emptyList() else rightStr.split(':')

        // Handle optional embedded IPv4 in the final group (e.g. ::ffff:192.0.2.1)
        var embeddedIpv4: ByteArray? = null
        val effectiveLeft: List<String>
        val effectiveRight: List<String>

        if (doubleColonIndex == -1) {
            val last = leftGroups.lastOrNull()
            if (last != null && last.contains('.')) {
                embeddedIpv4 = parseIpv4Bytes(last) ?: return null
                effectiveLeft = leftGroups.dropLast(1)
            } else {
                effectiveLeft = leftGroups
            }
            effectiveRight = emptyList()
        } else {
            effectiveLeft = leftGroups
            val last = rightGroupsRaw.lastOrNull()
            if (last != null && last.contains('.')) {
                embeddedIpv4 = parseIpv4Bytes(last) ?: return null
                effectiveRight = rightGroupsRaw.dropLast(1)
            } else {
                effectiveRight = rightGroupsRaw
            }
        }

        val totalGroupsNeeded = if (embeddedIpv4 != null) 6 else 8
        val parsedLeft = parseHextets(effectiveLeft) ?: return null
        val parsedRight = parseHextets(effectiveRight) ?: return null

        val sumGroups = parsedLeft.size + parsedRight.size
        if (doubleColonIndex == -1) {
            if (sumGroups != totalGroupsNeeded) return null
        } else {
            if (sumGroups >= totalGroupsNeeded) return null
        }

        val zerosCount = totalGroupsNeeded - sumGroups
        val out = ByteArray(16)
        var offset = 0

        for (h in parsedLeft) {
            out[offset++] = (h shr 8).toByte()
            out[offset++] = (h and 0xFF).toByte()
        }
        repeat(zerosCount) {
            out[offset++] = 0
            out[offset++] = 0
        }
        for (h in parsedRight) {
            out[offset++] = (h shr 8).toByte()
            out[offset++] = (h and 0xFF).toByte()
        }
        if (embeddedIpv4 != null) {
            System.arraycopy(embeddedIpv4, 0, out, offset, 4)
        }
        return out
    }

    private fun parseHextets(groups: List<String>): IntArray? {
        val result = IntArray(groups.size)
        for (i in groups.indices) {
            val g = groups[i]
            if (g.isEmpty() || g.length > 4) return null
            val v = g.toIntOrNull(16) ?: return null
            if (v !in 0..0xFFFF) return null
            result[i] = v
        }
        return result
    }
}

/**
 * [SSLSocketFactory] wrapper that ensures TLS SNI uses [sniHost] even when the
 * underlying [HttpsURLConnection] was opened against a literal IPv6 URL.
 */
private class SniOverridingSslSocketFactory(
    private val delegate: SSLSocketFactory,
    private val sniHost: String,
) : SSLSocketFactory() {

    override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites
    override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites

    override fun createSocket(s: java.net.Socket?, host: String?, port: Int, autoClose: Boolean): java.net.Socket {
        val socket = delegate.createSocket(s, sniHost, port, autoClose)
        if (socket is SSLSocket) {
            DnsResolutionHelper.applySniHostName(socket, sniHost)
        }
        return socket
    }

    override fun createSocket(host: String?, port: Int): java.net.Socket =
        delegate.createSocket(host, port).also {
            if (it is SSLSocket) DnsResolutionHelper.applySniHostName(it, sniHost)
        }

    override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): java.net.Socket =
        delegate.createSocket(host, port, localHost, localPort).also {
            if (it is SSLSocket) DnsResolutionHelper.applySniHostName(it, sniHost)
        }

    override fun createSocket(host: InetAddress?, port: Int): java.net.Socket =
        delegate.createSocket(host, port).also {
            if (it is SSLSocket) DnsResolutionHelper.applySniHostName(it, sniHost)
        }

    override fun createSocket(
        address: InetAddress?,
        port: Int,
        localAddress: InetAddress?,
        localPort: Int,
    ): java.net.Socket =
        delegate.createSocket(address, port, localAddress, localPort).also {
            if (it is SSLSocket) DnsResolutionHelper.applySniHostName(it, sniHost)
        }
}
