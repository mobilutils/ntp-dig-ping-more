package io.github.mobilutils.ntp_dig_ping_more

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlin.math.roundToLong

/**
 * Structured single traceroute hop for timeline rendering and latency-jump analysis.
 */
data class TracerouteHop(
    val ttl: Int,
    val hopIp: String?,
    val elapsedMs: Long?,
    val isReachable: Boolean,
    val isDestination: Boolean,
    val displayLine: String,
)

/**
 * Latency delta derived for a [TracerouteHop] relative to the previous replying hop.
 */
data class HopLatencyMetric(
    val hop: TracerouteHop,
    val deltaFromPreviousReplyingHopMs: Long?,
    val isLatencyJump: Boolean,
)

/**
 * Computes per-hop latency deltas relative to the most recent replying hop (ignoring
 * silent `* * *` hops where [TracerouteHop.elapsedMs] is `null`).
 */
fun computeHopDeltas(
    hops: List<TracerouteHop>,
    jumpThresholdMs: Long = 25L,
): List<HopLatencyMetric> {
    var previousReplyingElapsedMs: Long? = null
    return hops.map { hop ->
        val currentElapsed = hop.elapsedMs
        if (currentElapsed == null) {
            HopLatencyMetric(
                hop = hop,
                deltaFromPreviousReplyingHopMs = null,
                isLatencyJump = false,
            )
        } else {
            val delta = previousReplyingElapsedMs?.let { prev -> currentElapsed - prev }
            previousReplyingElapsedMs = currentElapsed
            HopLatencyMetric(
                hop = hop,
                deltaFromPreviousReplyingHopMs = delta,
                isLatencyJump = delta != null && delta >= jumpThresholdMs,
            )
        }
    }
}

/**
 * Shared single-hop TTL-based traceroute probing and ICMP output parsing used by
 * [TracerouteViewModel] and [BulkActionsRepository].
 */
class TracerouteRepository {

    internal data class HopResult(
        val displayLine: String,
        val isReachable: Boolean,
        val isDestination: Boolean,
        val hopIp: String? = null,
        val ttl: Int = 0,
        val elapsedMs: Long? = null,
    ) {
        fun toTracerouteHop(): TracerouteHop = TracerouteHop(
            ttl = ttl,
            hopIp = hopIp,
            elapsedMs = elapsedMs,
            isReachable = isReachable,
            isDestination = isDestination,
            displayLine = displayLine,
        )
    }

    internal var probeHopOverride: ((host: String, ttl: Int) -> HopResult)? = null

    internal fun buildHopArgs(safeHost: String, ttl: Int, isIpv6: Boolean): List<String> =
        if (isIpv6) {
            listOf("ping6", "-c", "1", "-t", ttl.toString(), "-W", "2", "--", safeHost)
        } else {
            listOf("ping", "-c", "1", "-t", ttl.toString(), "-W", "2", "--", safeHost)
        }

    internal fun buildIpv6FallbackArgs(safeHost: String, ttl: Int): List<String> =
        listOf("ping", "-6", "-c", "1", "-t", ttl.toString(), "-W", "2", "--", safeHost)

    internal fun parseHopOutput(ttl: Int, combined: String, elapsedMs: Long): HopResult {
        val paddedTtl = ttl.toString().padStart(2)
        val elapsed = elapsedMs.coerceAtLeast(0L)
        val parsedRttText = SINGLE_RTT_REGEX.find(combined)?.groupValues?.get(1)
        val parsedRttMs = parsedRttText?.toDoubleOrNull()?.roundToLong()?.coerceAtLeast(0L)
        return when {
            TTL_EXCEEDED_IP_REGEX.containsMatchIn(combined) -> {
                val ip = TTL_EXCEEDED_IP_REGEX.find(combined)!!.groupValues[1].trimEnd(':')
                HopResult(
                    displayLine = "$paddedTtl  $ip  ${elapsed} ms",
                    isReachable = true,
                    isDestination = false,
                    hopIp = ip,
                    ttl = ttl,
                    elapsedMs = parsedRttMs ?: elapsed,
                )
            }
            HOP_LIMIT_EXCEEDED_REGEX.containsMatchIn(combined) -> {
                val ip = HOP_LIMIT_EXCEEDED_REGEX.find(combined)!!.groupValues[1].trimEnd(':')
                HopResult(
                    displayLine = "$paddedTtl  $ip  ${elapsed} ms",
                    isReachable = true,
                    isDestination = false,
                    hopIp = ip,
                    ttl = ttl,
                    elapsedMs = parsedRttMs ?: elapsed,
                )
            }
            DESTINATION_REPLY_REGEX.containsMatchIn(combined) -> {
                val ip = DESTINATION_REPLY_REGEX.find(combined)!!.groupValues[1].trimEnd(':')
                val rtt = parsedRttText?.let { "$it ms" } ?: "${elapsed} ms"
                HopResult(
                    displayLine = "$paddedTtl  $ip  $rtt",
                    isReachable = true,
                    isDestination = true,
                    hopIp = ip,
                    ttl = ttl,
                    elapsedMs = parsedRttMs ?: elapsed,
                )
            }
            TTL_EXCEEDED_ALT_REGEX.containsMatchIn(combined) -> {
                val ip = TTL_EXCEEDED_ALT_REGEX.find(combined)!!.groupValues[1].trimEnd(':')
                HopResult(
                    displayLine = "$paddedTtl  $ip  ${elapsed} ms",
                    isReachable = true,
                    isDestination = false,
                    hopIp = ip,
                    ttl = ttl,
                    elapsedMs = parsedRttMs ?: elapsed,
                )
            }
            else -> HopResult(
                displayLine = "$paddedTtl  * * *",
                isReachable = false,
                isDestination = false,
                hopIp = null,
                ttl = ttl,
                elapsedMs = null,
            )
        }
    }

    /**
     * Probes a single hop at [ttl] using `ping -c 1 -t <ttl> -W 2 -- <host>`
     * (or `ping6` with fallback to `ping -6` for IPv6 targets).
     * Elapsed time is measured per hop.
     */
    internal suspend fun probeHop(
        host: String,
        ttl: Int,
        isIpv6: Boolean = false,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ): HopResult {
        val safeHost = HostValidator.requireValidTargetHost(host)
        probeHopOverride?.let { return it(safeHost, ttl) }
        val paddedTtl = ttl.toString().padStart(2)
        return try {
            val t0 = System.currentTimeMillis()
            val args = buildHopArgs(safeHost, ttl, isIpv6)
            val fallbackArgs = if (isIpv6) buildIpv6FallbackArgs(safeHost, ttl) else null
            val result = SubprocessRunner.runCollectingText(
                args = args,
                fallbackArgs = fallbackArgs,
                ioDispatcher = ioDispatcher,
            )
            val elapsed = (System.currentTimeMillis() - t0).coerceAtLeast(0L)
            parseHopOutput(ttl, result.output, elapsed)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            HopResult(
                displayLine = "$paddedTtl  * * *",
                isReachable = false,
                isDestination = false,
                hopIp = null,
                ttl = ttl,
                elapsedMs = null,
            )
        }
    }

    companion object {
        // "From 192.168.1.1 icmp_seq=…  Time to live exceeded"
        private val TTL_EXCEEDED_IP_REGEX = Regex("""From (\S+).*[Tt]ime to live exceeded""")
        // IPv6: "From 2001:db8::1: icmp_seq=1 Time exceeded: Hop limit"
        private val HOP_LIMIT_EXCEEDED_REGEX = Regex("""From (\S+).*[Tt]ime exceeded:\s*[Hh]op limit""", RegexOption.IGNORE_CASE)
        // "64 bytes from 142.251.12.100:"
        private val DESTINATION_REPLY_REGEX = Regex("""bytes from (\S+):""")
        // Alternative: some Android pings say "From x.x.x.x: ..."
        private val TTL_EXCEEDED_ALT_REGEX = Regex("""From (\S+):.*ttl""", RegexOption.IGNORE_CASE)
        private val SINGLE_RTT_REGEX = Regex("""time[=<]([\d.]+) ms""")
    }
}
