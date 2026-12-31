package io.github.mobilutils.ntp_dig_ping_more

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.PortUnreachableException
import java.net.Socket
import java.net.SocketTimeoutException
import kotlin.coroutines.resume

/**
 * Shared chunked TCP/UDP port scanner used by [PortScannerViewModel] and [BulkActionsRepository].
 */
class PortScannerRepository {

    internal sealed class PortProbeResult {
        abstract val durationMs: Long

        data class Open(override val durationMs: Long = 0L) : PortProbeResult()
        data class Closed(override val durationMs: Long = 0L) : PortProbeResult()
        data class Filtered(override val durationMs: Long = 0L) : PortProbeResult()
        data class OpenOrFiltered(override val durationMs: Long = 0L) : PortProbeResult()
        data class NetworkUnreachable(val reason: String, override val durationMs: Long = 0L) : PortProbeResult()
    }

    internal data class ScanResult(
        val openPorts: List<Int>,
        val networkUnreachableError: String? = null,
        val probes: List<PortProbe> = emptyList(),
    )

    internal fun isUnreachableMessage(msg: String?): Boolean {
        val text = msg.orEmpty()
        return text.contains("ENETUNREACH", ignoreCase = true) ||
            text.contains("Network is unreachable", ignoreCase = true) ||
            text.contains("EHOSTUNREACH", ignoreCase = true) ||
            text.contains("No route to host", ignoreCase = true)
    }

    internal suspend fun scanPorts(
        address: InetAddress,
        ports: List<Int>,
        protocol: PortScannerProtocol,
        tcpTimeoutMs: Int = DEFAULT_TCP_TIMEOUT_MS,
        udpTimeoutMs: Int = DEFAULT_UDP_TIMEOUT_MS,
        concurrencyLimit: Int = DEFAULT_CONCURRENCY_LIMIT,
        abortOnNetworkUnreachable: Boolean = false,
        scanDispatcher: CoroutineDispatcher = Dispatchers.IO,
        onProgress: (suspend (scannedCount: Int, totalPorts: Int, openPortsSorted: List<Int>) -> Unit)? = null,
        onProbeProgress: (suspend (scannedCount: Int, totalPorts: Int, probesSorted: List<PortProbe>) -> Unit)? = null,
    ): ScanResult = coroutineScope {
        val totalPorts = ports.size
        var scannedCount = 0
        var networkUnreachableError: String? = null
        val discovered = mutableListOf<Int>()
        val collectedProbes = mutableListOf<PortProbe>()
        val mutex = Mutex()

        val chunks = ports.chunked(concurrencyLimit.coerceAtLeast(1))
        for (chunk in chunks) {
            ensureActive()
            val deferreds = chunk.map { port ->
                async(scanDispatcher) {
                    val outcome = if (protocol == PortScannerProtocol.TCP) {
                        checkTcpPort(address, port, tcpTimeoutMs, scanDispatcher)
                    } else {
                        checkUdpPort(address, port, udpTimeoutMs, scanDispatcher)
                    }
                    val probeState = when (outcome) {
                        is PortProbeResult.Open -> PortProbeState.OPEN
                        is PortProbeResult.Closed -> PortProbeState.CLOSED
                        is PortProbeResult.Filtered -> PortProbeState.FILTERED
                        is PortProbeResult.OpenOrFiltered -> PortProbeState.OPEN_OR_FILTERED
                        is PortProbeResult.NetworkUnreachable -> PortProbeState.FILTERED
                    }
                    val probe = PortProbe(
                        port = port,
                        state = probeState,
                        durationMs = outcome.durationMs,
                        serviceName = PortServiceCatalog.serviceName(port, protocol),
                    )
                    mutex.withLock {
                        scannedCount++
                        collectedProbes.add(probe)
                        collectedProbes.sortBy { it.port }
                        when (outcome) {
                            is PortProbeResult.Open -> {
                                discovered.add(port)
                                discovered.sort()
                            }
                            is PortProbeResult.NetworkUnreachable -> {
                                if (networkUnreachableError == null) {
                                    networkUnreachableError = outcome.reason
                                }
                            }
                            is PortProbeResult.Closed,
                            is PortProbeResult.Filtered,
                            is PortProbeResult.OpenOrFiltered,
                            -> Unit
                        }
                        onProgress?.invoke(scannedCount, totalPorts, discovered.toList())
                        onProbeProgress?.invoke(scannedCount, totalPorts, collectedProbes.toList())
                    }
                }
            }
            deferreds.awaitAll()
            if (abortOnNetworkUnreachable && discovered.isEmpty() && networkUnreachableError != null) {
                break
            }
        }
        discovered.sort()
        collectedProbes.sortBy { it.port }
        ScanResult(
            openPorts = discovered.toList(),
            networkUnreachableError = if (discovered.isEmpty()) networkUnreachableError else null,
            probes = collectedProbes.toList(),
        )
    }

    internal suspend fun checkTcpPort(
        address: InetAddress,
        port: Int,
        timeoutMs: Int = DEFAULT_TCP_TIMEOUT_MS,
        scanDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ): PortProbeResult = withContext(scanDispatcher) {
        val socket = Socket()
        val startNs = System.nanoTime()
        try {
            suspendCancellableCoroutine { continuation ->
                continuation.invokeOnCancellation {
                    runCatching { socket.close() }
                }
                try {
                    socket.connect(InetSocketAddress(address, port), timeoutMs.coerceAtLeast(1))
                    val elapsedMs = elapsedMillisSince(startNs)
                    if (continuation.isActive) continuation.resume(PortProbeResult.Open(elapsedMs))
                } catch (_: SocketTimeoutException) {
                    val elapsedMs = elapsedMillisSince(startNs)
                    if (continuation.isActive) continuation.resume(PortProbeResult.Filtered(elapsedMs))
                } catch (e: Exception) {
                    val elapsedMs = elapsedMillisSince(startNs)
                    if (continuation.isActive) {
                        if (isUnreachableMessage(e.message)) {
                            continuation.resume(
                                PortProbeResult.NetworkUnreachable(
                                    reason = e.message ?: "Network is unreachable",
                                    durationMs = elapsedMs,
                                )
                            )
                        } else {
                            continuation.resume(PortProbeResult.Closed(elapsedMs))
                        }
                    }
                }
            }
        } finally {
            runCatching { socket.close() }
        }
    }

    internal suspend fun checkUdpPort(
        address: InetAddress,
        port: Int,
        timeoutMs: Int = DEFAULT_UDP_TIMEOUT_MS,
        scanDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ): PortProbeResult = withContext(scanDispatcher) {
        var socket: DatagramSocket? = null
        val startNs = System.nanoTime()
        try {
            suspendCancellableCoroutine { continuation ->
                continuation.invokeOnCancellation {
                    runCatching { socket?.close() }
                }
                try {
                    val ds = DatagramSocket().apply {
                        soTimeout = timeoutMs.coerceAtLeast(1)
                    }
                    socket = ds
                    // Connect the UDP socket so ICMP Port Unreachable surfaces as PortUnreachableException.
                    ds.connect(address, port)
                    // Connected DatagramSocket requires a non-empty payload on JDK 21+ to transmit reliably.
                    val buffer = ByteArray(1)
                    val packet = DatagramPacket(buffer, buffer.size)
                    ds.send(packet)

                    val receiveData = ByteArray(1024)
                    val receivePacket = DatagramPacket(receiveData, receiveData.size)
                    ds.receive(receivePacket)
                    val elapsedMs = elapsedMillisSince(startNs)
                    if (continuation.isActive) continuation.resume(PortProbeResult.Open(elapsedMs))
                } catch (_: PortUnreachableException) {
                    val elapsedMs = elapsedMillisSince(startNs)
                    if (continuation.isActive) continuation.resume(PortProbeResult.Closed(elapsedMs))
                } catch (_: SocketTimeoutException) {
                    val elapsedMs = elapsedMillisSince(startNs)
                    if (continuation.isActive) continuation.resume(PortProbeResult.OpenOrFiltered(elapsedMs))
                } catch (e: Exception) {
                    val elapsedMs = elapsedMillisSince(startNs)
                    if (continuation.isActive) {
                        if (isUnreachableMessage(e.message)) {
                            continuation.resume(
                                PortProbeResult.NetworkUnreachable(
                                    reason = e.message ?: "Network is unreachable",
                                    durationMs = elapsedMs,
                                )
                            )
                        } else {
                            continuation.resume(PortProbeResult.Closed(elapsedMs))
                        }
                    }
                }
            }
        } finally {
            runCatching { socket?.close() }
        }
    }

    private fun elapsedMillisSince(startNs: Long): Long =
        ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)

    companion object {
        const val DEFAULT_CONCURRENCY_LIMIT = 50
        const val DEFAULT_TCP_TIMEOUT_MS = 2000
        const val DEFAULT_UDP_TIMEOUT_MS = 1000
    }
}
