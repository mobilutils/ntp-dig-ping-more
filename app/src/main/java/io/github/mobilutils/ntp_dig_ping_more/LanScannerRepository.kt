package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.pow

data class LanDevice(
    val ip: String,
    val mac: String? = null,
    val hostname: String? = null,
    val isRouter: Boolean = false,
    val pingMs: Int? = null,
)

data class SubnetInfo(
    val ipAddress: String,
    val networkPrefixLength: Int,
    val cidr: String,
    val baseIp: Long,
    val numHosts: Long
)

class LanScannerRepository(private val context: Context) {

    /**
     * Gets the active WiFi IPv4 address and its subnet prefix.
     */
    fun getLocalSubnetInfo(): SubnetInfo? {
        val connectivityManager =
            context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

        val activeNetwork: Network = connectivityManager.activeNetwork ?: return null
        val capabilities = connectivityManager.getNetworkCapabilities(activeNetwork) ?: return null

        // Recommend scanning on WiFi or Ethernet only
        if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
            return null
        }

        val linkProperties: LinkProperties =
            connectivityManager.getLinkProperties(activeNetwork) ?: return null

        for (linkAddress in linkProperties.linkAddresses) {
            val inetAddress = linkAddress.address
            if (inetAddress is Inet4Address && !inetAddress.isLoopbackAddress) {
                val ipString = inetAddress.hostAddress ?: continue
                val prefixLength = linkAddress.prefixLength
                val ipLong = ipToLong(ipString)
                val mask = (0xffffffffL shl (32 - prefixLength)) and 0xffffffffL
                val baseIp = ipLong and mask
                val numHosts = (2.0.pow(32 - prefixLength).toLong()) - 2 // minus network and broadcast

                return SubnetInfo(
                    ipAddress = ipString,
                    networkPrefixLength = prefixLength,
                    cidr = "${longToIp(baseIp)}/$prefixLength",
                    baseIp = baseIp,
                    numHosts = numHosts
                )
            }
        }
        return null
    }

    /**
     * Attempts to ping an IP using ICMP via the native ping command,
     * which is often more reliable than InetAddress.isReachable on Android.
     */
    suspend fun ping(ip: String): Int? = withContext(Dispatchers.IO) {
        val safeIp = HostValidator.validateTargetHost(ip).getOrElse { return@withContext null }
        try {
            var timeMs: Int? = null
            val exitCode = SubprocessRunner.runStreaming(
                args = listOf("ping", "-c", "1", "-W", "1", "--", safeIp),
                ioDispatcher = Dispatchers.IO,
            ) { line ->
                if (line.contains("time=")) {
                    // Extract e.g. "time=2.45 ms"
                    val timeStr = line.substringAfter("time=").substringBefore(" ms")
                    timeMs = timeStr.toFloatOrNull()?.toInt()
                }
            }
            if (exitCode == 0) {
                timeMs ?: 1 // At least 1ms if successful but couldn't parse time
            } else {
                null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Resolves the hostname by doing a reverse DNS lookup.
     *
     * When [dnsServer] is non-null, sends a `Type.PTR` query strictly to [dnsServer]
     * via [DnsResolutionHelper.resolvePtr] (propagating [CustomDnsResolutionException]
     * on server timeout/error, while returning `null` on normal `NXDOMAIN`).
     */
    suspend fun resolveHostname(ip: String): String? =
        resolveHostname(ip = ip, dnsServer = null, timeoutMs = null)

    suspend fun resolveHostname(
        ip: String,
        dnsServer: DnsServerSpec?,
        timeoutMs: Long? = null,
    ): String? {
        if (dnsServer != null) {
            return DnsResolutionHelper.resolvePtr(ip, dnsServer, timeoutMs)
        }
        return withContext(Dispatchers.IO) {
            try {
                val inet = InetAddress.getByName(ip)
                val hostname = inet.hostName
                if (hostname != ip) hostname else null
            } catch (e: Exception) {
                null
            }
        }
    }

    /**
     * Reads `/proc/net/arp` once into an `IP -> MAC` map.
     * Note: Android 13+ restricts reading this file for strict apps,
     * so failures return an empty map as best-effort.
     */
    suspend fun readArpTable(): Map<String, String> = withContext(Dispatchers.IO) {
        try {
            val file = java.io.File("/proc/net/arp")
            if (!file.exists() || !file.canRead()) return@withContext emptyMap()
            file.useLines { lines -> parseArpTableLines(lines) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            // Android 13+ / SELinux policy blocks direct /proc/net/arp reads for third-party apps
            emptyMap()
        } catch (_: java.io.FileNotFoundException) {
            emptyMap()
        } catch (_: java.io.IOException) {
            emptyMap()
        } catch (_: Exception) {
            emptyMap()
        }
    }

    /**
     * Reads `/proc/net/arp` to find the MAC address for a given IP.
     */
    suspend fun getMacFromArpTable(ip: String): String? = readArpTable()[ip]

    suspend fun scanIps(
        ips: List<String>,
        routerIp: String? = null,
        dnsServer: DnsServerSpec? = null,
        timeoutMs: Long? = null,
        concurrencyLimit: Int = 1,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        onPtrWarning: (suspend (CustomDnsResolutionException) -> Unit)? = null,
        onDeviceFound: (suspend (LanDevice) -> Unit)? = null,
        onProgress: (suspend (checked: Int, total: Int) -> Unit)? = null,
    ): List<LanDevice> = Companion.scanIps(
        repository = this,
        ips = ips,
        routerIp = routerIp,
        dnsServer = dnsServer,
        timeoutMs = timeoutMs,
        concurrencyLimit = concurrencyLimit,
        ioDispatcher = ioDispatcher,
        onPtrWarning = onPtrWarning,
        onDeviceFound = onDeviceFound,
        onProgress = onProgress,
    )

    fun longToIp(ipLong: Long): String {
        return String.format(
            "%d.%d.%d.%d",
            (ipLong shr 24) and 0xff,
            (ipLong shr 16) and 0xff,
            (ipLong shr 8) and 0xff,
            ipLong and 0xff
        )
    }

    fun ipToLong(ipAddress: String): Long {
        var result: Long = 0
        val ipAddressInArray = ipAddress.split(".")
        if (ipAddressInArray.size != 4) throw IllegalArgumentException("Invalid IP format")
        for (i in 3 downTo 0) {
            val ip = ipAddressInArray[3 - i].toLong()
            if (ip !in 0..255) throw IllegalArgumentException("Invalid IP part")
            result = result or (ip shl (i * 8))
        }
        return result
    }

    companion object {
        private val WHITESPACE_REGEX = Regex("\\s+")
        private val MAC_ADDRESS_REGEX = Regex("..:..:..:..:..:..")

        internal fun parseArpTableLines(lines: Sequence<String>): Map<String, String> {
            val result = LinkedHashMap<String, String>()
            for (line in lines) {
                val trimmed = line.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("IP address", ignoreCase = true)) continue
                val tokens = trimmed.split(WHITESPACE_REGEX)
                if (tokens.size >= 4) {
                    val ip = tokens[0]
                    val macAddress = tokens[3]
                    if (MAC_ADDRESS_REGEX.matches(macAddress) && macAddress != "00:00:00:00:00:00") {
                        result[ip] = macAddress
                    }
                }
            }
            return result
        }

        /**
         * Shared LAN host-probing loop (ping -> per-batch ARP MAC -> optional custom-DNS PTR with
         * once-only fallback on [CustomDnsResolutionException]).
         *
         * Exposed on the companion object so callers holding a mocked [LanScannerRepository]
         * (e.g., [LanScannerViewModel]) still dispatch directly to [ping], [readArpTable],
         * and [resolveHostname].
         */
        internal suspend fun scanIps(
            repository: LanScannerRepository,
            ips: List<String>,
            routerIp: String? = null,
            dnsServer: DnsServerSpec? = null,
            timeoutMs: Long? = null,
            concurrencyLimit: Int = 1,
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
            onPtrWarning: (suspend (CustomDnsResolutionException) -> Unit)? = null,
            onDeviceFound: (suspend (LanDevice) -> Unit)? = null,
            onProgress: (suspend (checked: Int, total: Int) -> Unit)? = null,
        ): List<LanDevice> = coroutineScope {
            val ptrFailed = AtomicBoolean(false)
            val checkedCount = AtomicInteger(0)
            val total = ips.size
            val found = java.util.Collections.synchronizedList(mutableListOf<LanDevice>())

            for (chunk in ips.chunked(concurrencyLimit.coerceAtLeast(1))) {
                ensureActive()
                val arpMutex = Mutex()
                var batchArpTable: Map<String, String>? = null
                val deferreds = chunk.map { ip ->
                    async(ioDispatcher) {
                        val pingTime = repository.ping(ip)
                        if (pingTime != null) {
                            val arpTable = arpMutex.withLock {
                                batchArpTable ?: repository.readArpTable().also { batchArpTable = it }
                            }
                            val mac = arpTable[ip]
                            val hostname = if (dnsServer != null) {
                                if (ptrFailed.get()) {
                                    null
                                } else {
                                    try {
                                        repository.resolveHostname(ip, dnsServer, timeoutMs)
                                    } catch (e: CustomDnsResolutionException) {
                                        if (ptrFailed.compareAndSet(false, true)) {
                                            onPtrWarning?.invoke(e)
                                        }
                                        null
                                    }
                                }
                            } else {
                                repository.resolveHostname(ip)
                            }
                            val device = LanDevice(
                                ip = ip,
                                mac = mac,
                                hostname = hostname,
                                isRouter = (ip == routerIp),
                                pingMs = pingTime,
                            )
                            found.add(device)
                            onDeviceFound?.invoke(device)
                        }
                        val done = checkedCount.incrementAndGet()
                        onProgress?.invoke(done, total)
                    }
                }
                deferreds.awaitAll()
            }
            synchronized(found) {
                found.sortedBy { d ->
                    runCatching { repository.ipToLong(d.ip) }.getOrDefault(Long.MAX_VALUE)
                }
            }
        }
    }
}
