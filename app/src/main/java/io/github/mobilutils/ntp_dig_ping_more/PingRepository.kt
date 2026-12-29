package io.github.mobilutils.ntp_dig_ping_more

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader

internal data class PingOutputMetrics(
    val resolvedIp: String?,
    val packetLossPct: Double?,
    val lossLabel: String?,
    val rttSummary: String?,
)

/**
 * Shared native `ping` / `ping6` subprocess execution and output parsing used by
 * [PingViewModel] and [BulkActionsRepository].
 */
class PingRepository {

    internal fun buildArgs(
        target: String,
        isIpv6Target: Boolean,
        count: Int = 100,
        perPacketTimeoutSec: Int = 0,
    ): List<String> {
        val safeTarget = HostValidator.requireValidTargetHost(target)
        return buildList {
            add(if (isIpv6Target) "ping6" else "ping")
            add("-c")
            add(count.toString())
            if (perPacketTimeoutSec > 0) {
                add("-W")
                add(perPacketTimeoutSec.toString())
            }
            add("--")
            add(safeTarget)
        }
    }

    internal fun buildIpv6FallbackArgs(args: List<String>): List<String> =
        listOf("ping", "-6") + args.drop(1)

    suspend fun runPing(
        target: String,
        isIpv6Target: Boolean,
        count: Int = 100,
        perPacketTimeoutSec: Int = 0,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        onProcessStarted: ((Process) -> Unit)? = null,
        onLine: suspend (String) -> Unit,
    ): Int {
        val args = buildArgs(
            target = target,
            isIpv6Target = isIpv6Target,
            count = count,
            perPacketTimeoutSec = perPacketTimeoutSec,
        )
        var process: Process? = null
        try {
            process = withContext(ioDispatcher) {
                if (isIpv6Target) {
                    try {
                        ProcessBuilder(args).redirectErrorStream(true).start()
                    } catch (_: IOException) {
                        ProcessBuilder(buildIpv6FallbackArgs(args)).redirectErrorStream(true).start()
                    }
                } else {
                    ProcessBuilder(args).redirectErrorStream(true).start()
                }
            }
            onProcessStarted?.invoke(process)
            val activeProcess = process
            val reader = BufferedReader(InputStreamReader(activeProcess.inputStream))
            return withContext(ioDispatcher) {
                var line: String? = null
                while (isActive && reader.readLine().also { line = it } != null) {
                    onLine(line!!)
                }
                currentCoroutineContext().ensureActive()
                activeProcess.waitFor()
            }
        } finally {
            process?.destroy()
        }
    }

    /**
     * Incrementally updates [PingStats] given a single new output [line].
     */
    fun updateStats(line: String, current: PingStats): PingStats = Companion.updateStats(line, current)

    /**
     * Derives a [PingStatus] from collected ping output lines.
     */
    fun computeStatus(lines: List<String>): PingStatus = Companion.computeStatus(lines)

    /**
     * Parses header IP, packet-loss percentage, and RTT summary from ping output lines.
     */
    internal fun parseOutputMetrics(output: List<String>): PingOutputMetrics =
        Companion.parseOutputMetrics(output)

    companion object {
        private val ICMP_SEQ_REGEX = Regex("""icmp_seq=(\d+)""")
        private val RTT_REGEX = Regex("""time[=<](\d+\.?\d*)""")
        private val PING_HEADER_IP_REGEX = Regex("""PING\s+\S+\s*\(([^)\s]+)\)""")
        private val PING_LOSS_REGEX = Regex("""(\d+(?:\.\d+)?)%\s+packet loss""")
        private val PING_RTT_REGEX =
            Regex("""(?:rtt|round-trip)\s+min/avg/max(?:/[a-z]+)?\s*=\s*([\d.]+/[\d.]+/[\d.]+)""")
        private val PING_SINGLE_RTT_REGEX = Regex("""time[=<]([\d.]+)\s*ms""")

        fun updateStats(line: String, current: PingStats): PingStats {
            val isReply = line.contains("bytes from")
            val rtt = if (isReply) RTT_REGEX.find(line)?.groupValues?.get(1)?.toFloatOrNull() else null

            val newReceived = if (isReply) current.received + 1 else current.received
            // Update sent count from icmp_seq, ensuring sent is never less than received (e.g. emulator icmp_seq=0)
            val seq = ICMP_SEQ_REGEX.find(line)?.groupValues?.get(1)?.toIntOrNull()
            val newSent = maxOf(current.sent, seq ?: 0, newReceived)

            val newMin = if (rtt != null) minOf(current.minMs ?: Float.MAX_VALUE, rtt) else current.minMs
            val newMax = if (rtt != null) maxOf(current.maxMs ?: Float.MIN_VALUE, rtt) else current.maxMs
            // Running mean using Double precision to avoid Float accumulation error
            val newAvg = if (rtt != null) {
                val prevAvg = current.avgMs?.toDouble() ?: 0.0
                val prevCount = current.received
                if (prevCount == 0) rtt else (((prevAvg * prevCount) + rtt.toDouble()) / newReceived).toFloat()
            } else current.avgMs

            val newLoss = if (newSent > 0) {
                (newSent - newReceived).toFloat() / newSent.toFloat() * 100f
            } else {
                0f
            }

            return PingStats(
                sent = newSent,
                received = newReceived,
                lossPercent = newLoss,
                minMs = newMin,
                avgMs = newMax?.let { newAvg } ?: newAvg,
                maxMs = newMax,
            )
        }

        fun computeStatus(lines: List<String>): PingStatus {
            val received = lines.count { it.contains("bytes from") }
            val maxSeq = lines.mapNotNull { line ->
                ICMP_SEQ_REGEX.find(line)?.groupValues?.get(1)?.toIntOrNull()
            }.maxOrNull() ?: 0

            val sent = if (maxSeq > 0) maxSeq else received

            return when {
                received == 0 -> PingStatus.ALL_FAILED
                received >= sent -> PingStatus.ALL_SUCCESS
                else -> PingStatus.PARTIAL
            }
        }

        internal fun parseOutputMetrics(output: List<String>): PingOutputMetrics {
            val resolvedIp = output.firstNotNullOfOrNull { line ->
                PING_HEADER_IP_REGEX.find(line)?.groupValues?.get(1)?.trim()
            }
            val lossMatch = output.firstNotNullOfOrNull { PING_LOSS_REGEX.find(it) }
            val lossStr = lossMatch?.groupValues?.get(1)
            val lossPct = lossStr?.toDoubleOrNull()
            val rttSummary = output.firstNotNullOfOrNull { line ->
                PING_RTT_REGEX.find(line)?.groupValues?.get(1)
            } ?: output.firstNotNullOfOrNull { line ->
                PING_SINGLE_RTT_REGEX.find(line)?.groupValues?.get(1)
            }
            return PingOutputMetrics(
                resolvedIp = resolvedIp,
                packetLossPct = lossPct,
                lossLabel = lossStr?.let { "$it%" },
                rttSummary = rttSummary,
            )
        }
    }
}
