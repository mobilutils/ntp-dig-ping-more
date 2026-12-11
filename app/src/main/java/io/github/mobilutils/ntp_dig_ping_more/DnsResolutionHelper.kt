package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import android.net.ConnectivityManager
import android.net.DnsResolver
import android.os.Build
import android.os.CancellationSignal
import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.xbill.DNS.AAAARecord
import org.xbill.DNS.ARecord
import org.xbill.DNS.DClass
import org.xbill.DNS.Message
import org.xbill.DNS.Name
import org.xbill.DNS.Record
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
import java.util.concurrent.Executor
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class DnsAddressFamily {
    SYSTEM,
    IPV4_ONLY,
    IPV6_ONLY,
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
}

/**
 * Default [HostResolver] implementation using Android [DnsResolver] (API 29+)
 * and `dnsjava` `Type.AAAA` / `Type.A` against the active network's DNS servers (API 26–28).
 */
class AndroidHostResolver(
    private val context: Context? = null,
) : HostResolver {

    override suspend fun resolve(host: String, forceIpv6: Boolean): InetAddress =
        DnsResolutionHelper.resolveHost(host = host, forceIpv6 = forceIpv6, context = context)

    override suspend fun resolve(host: String, addressFamily: DnsAddressFamily): InetAddress =
        DnsResolutionHelper.resolveHost(host = host, addressFamily = addressFamily, context = context)

    override suspend fun resolveAll(host: String, forceIpv6: Boolean): List<InetAddress> =
        DnsResolutionHelper.resolveAllHosts(host = host, forceIpv6 = forceIpv6, context = context)

    override suspend fun resolveAll(host: String, addressFamily: DnsAddressFamily): List<InetAddress> =
        DnsResolutionHelper.resolveAllHosts(host = host, addressFamily = addressFamily, context = context)

    override fun hasDeviceIpv6Address(): Boolean =
        DnsResolutionHelper.hasDeviceIpv6Address(context)

    override fun hasDeviceIpv4Address(): Boolean =
        DnsResolutionHelper.hasDeviceIpv4Address(context)
}

/**
 * Centralized DNS & IPv6 helpers shared across NTP, Port Scan, Google Time Sync,
 * HTTPS Cert, Traceroute, Proxy, and Bulk Actions.
 */
object DnsResolutionHelper {

    private val DNS_TIMEOUT = Duration.ofSeconds(5)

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

        // 2. Check IPv6 literal (with optional %zoneId)
        val zoneIdx = unwrapped.indexOf('%')
        val addrPart = if (zoneIdx >= 0) unwrapped.substring(0, zoneIdx) else unwrapped
        val zonePart = if (zoneIdx >= 0) unwrapped.substring(zoneIdx + 1) else null

        val ipv6Bytes = parseIpv6Bytes(addrPart) ?: return null
        if (zonePart != null) {
            // Numeric literal with scope ID — InetAddress.getByName parses numeric literals directly without DNS
            return runCatching { InetAddress.getByName(unwrapped) }.getOrNull()
        }
        // Always preserve Inet6Address when parsing pure IPv6 literals (even ::ffff:a.b.c.d)
        return Inet6Address.getByAddress(addrPart, ipv6Bytes, null)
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
     * Resolves [host] to an [InetAddress] honoring [addressFamily].
     *
     * - Literal IPv4/IPv6 strings bypass DNS lookup completely.
     * - [DnsAddressFamily.SYSTEM] uses standard [InetAddress.getByName].
     * - [DnsAddressFamily.IPV6_ONLY] queries AAAA records with no IPv4 fallback.
     * - [DnsAddressFamily.IPV4_ONLY] queries A records with no IPv6 fallback.
     */
    suspend fun resolveHost(
        host: String,
        addressFamily: DnsAddressFamily,
        context: Context? = null,
    ): InetAddress {
        val trimmed = host.trim()
        if (trimmed.isEmpty()) throw UnknownHostException("Empty host")

        val literal = parseLiteralAddress(trimmed)
        if (literal != null) {
            if (addressFamily == DnsAddressFamily.IPV6_ONLY && literal !is Inet4Address && context != null && !hasDeviceIpv6Address(context)) {
                throw NoIpv6NetworkException()
            }
            if (addressFamily == DnsAddressFamily.IPV4_ONLY && literal is Inet4Address && !literal.isLoopbackAddress && context != null && !hasDeviceIpv4Address(context)) {
                throw NoIpv4NetworkException()
            }
            return literal
        }

        if (addressFamily == DnsAddressFamily.IPV6_ONLY && context != null && !hasDeviceIpv6Address(context)) {
            throw NoIpv6NetworkException()
        }
        if (addressFamily == DnsAddressFamily.IPV4_ONLY && context != null && !hasDeviceIpv4Address(context)) {
            throw NoIpv4NetworkException()
        }

        return withContext(Dispatchers.IO) {
            when (addressFamily) {
                DnsAddressFamily.SYSTEM -> InetAddress.getByName(trimmed).also { resolved ->
                    AppLogger.d(LogCategory.DNS, "Resolved $trimmed -> ${resolved.hostAddress}")
                }
                DnsAddressFamily.IPV6_ONLY -> resolveAaaa(trimmed, context).also { resolved ->
                    AppLogger.d(LogCategory.DNS, "Resolved AAAA $trimmed -> ${resolved.hostAddress}")
                }
                DnsAddressFamily.IPV4_ONLY -> resolveA(trimmed, context).also { resolved ->
                    AppLogger.d(LogCategory.DNS, "Resolved A $trimmed -> ${resolved.hostAddress}")
                }
            }
        }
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
     * Resolves [host] to all matching [InetAddress] records honoring [addressFamily].
     */
    suspend fun resolveAllHosts(
        host: String,
        addressFamily: DnsAddressFamily,
        context: Context? = null,
    ): List<InetAddress> {
        val trimmed = host.trim()
        if (trimmed.isEmpty()) throw UnknownHostException("Empty host")

        val literal = parseLiteralAddress(trimmed)
        if (literal != null) {
            if (addressFamily == DnsAddressFamily.IPV6_ONLY && literal !is Inet4Address && context != null && !hasDeviceIpv6Address(context)) {
                throw NoIpv6NetworkException()
            }
            if (addressFamily == DnsAddressFamily.IPV4_ONLY && literal is Inet4Address && !literal.isLoopbackAddress && context != null && !hasDeviceIpv4Address(context)) {
                throw NoIpv4NetworkException()
            }
            return listOf(literal)
        }

        if (addressFamily == DnsAddressFamily.IPV6_ONLY && context != null && !hasDeviceIpv6Address(context)) {
            throw NoIpv6NetworkException()
        }
        if (addressFamily == DnsAddressFamily.IPV4_ONLY && context != null && !hasDeviceIpv4Address(context)) {
            throw NoIpv4NetworkException()
        }

        return withContext(Dispatchers.IO) {
            when (addressFamily) {
                DnsAddressFamily.SYSTEM -> {
                    val all = InetAddress.getAllByName(trimmed).toList()
                    if (all.isEmpty()) throw UnknownHostException(trimmed)
                    all
                }
                DnsAddressFamily.IPV6_ONLY -> resolveAllAaaa(trimmed, context)
                DnsAddressFamily.IPV4_ONLY -> resolveAllA(trimmed, context)
            }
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
        val enforceFamily = addressFamily != DnsAddressFamily.SYSTEM

        for (hop in 0..maxRedirects) {
            val isDirect = proxy == null || proxy.type() == java.net.Proxy.Type.DIRECT
            val literal = parseLiteralAddress(currentUrl.host)
            var resolvedIp: String? = literal?.hostAddress

            val conn: java.net.HttpURLConnection = if (enforceFamily && isDirect) {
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

            if (!(enforceFamily && isDirect)) {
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
