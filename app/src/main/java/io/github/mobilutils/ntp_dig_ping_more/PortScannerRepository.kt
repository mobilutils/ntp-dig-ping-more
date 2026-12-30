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
import java.net.Socket
import java.net.SocketTimeoutException
import kotlin.coroutines.resume

/**
 * Shared chunked TCP/UDP port scanner used by [PortScannerViewModel] and [BulkActionsRepository].
 */
class PortScannerRepository {

    internal sealed class PortProbeResult {
        data object Open : PortProbeResult()
        data object Closed : PortProbeResult()
        data class NetworkUnreachable(val reason: String) : PortProbeResult()
    }

    internal data class ScanResult(
        val openPorts: List<Int>,
        val networkUnreachableError: String? = null,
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
    ): ScanResult = coroutineScope {
        val totalPorts = ports.size
        var scannedCount = 0
        var networkUnreachableError: String? = null
        val discovered = mutableListOf<Int>()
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
                    mutex.withLock {
                        scannedCount++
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
                            PortProbeResult.Closed -> Unit
                        }
                        onProgress?.invoke(scannedCount, totalPorts, discovered.toList())
                    }
                }
            }
            deferreds.awaitAll()
            if (abortOnNetworkUnreachable && discovered.isEmpty() && networkUnreachableError != null) {
                break
            }
        }
        discovered.sort()
        ScanResult(
            openPorts = discovered.toList(),
            networkUnreachableError = if (discovered.isEmpty()) networkUnreachableError else null,
        )
    }

    internal suspend fun checkTcpPort(
        address: InetAddress,
        port: Int,
        timeoutMs: Int = DEFAULT_TCP_TIMEOUT_MS,
        scanDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ): PortProbeResult = withContext(scanDispatcher) {
        val socket = Socket()
        try {
            suspendCancellableCoroutine { continuation ->
                continuation.invokeOnCancellation {
                    runCatching { socket.close() }
                }
                try {
                    socket.connect(InetSocketAddress(address, port), timeoutMs.coerceAtLeast(1))
                    if (continuation.isActive) continuation.resume(PortProbeResult.Open)
                } catch (_: SocketTimeoutException) {
                    if (continuation.isActive) continuation.resume(PortProbeResult.Closed)
                } catch (e: Exception) {
                    if (continuation.isActive) {
                        if (isUnreachableMessage(e.message)) {
                            continuation.resume(PortProbeResult.NetworkUnreachable(e.message ?: "Network is unreachable"))
                        } else {
                            continuation.resume(PortProbeResult.Closed)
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
                    val buffer = ByteArray(0)
                    val packet = DatagramPacket(buffer, buffer.size, address, port)
                    ds.send(packet)

                    val receiveData = ByteArray(1024)
                    val receivePacket = DatagramPacket(receiveData, receiveData.size)
                    ds.receive(receivePacket)
                    if (continuation.isActive) continuation.resume(PortProbeResult.Open)
                } catch (_: SocketTimeoutException) {
                    if (continuation.isActive) continuation.resume(PortProbeResult.Closed)
                } catch (e: Exception) {
                    if (continuation.isActive) {
                        if (isUnreachableMessage(e.message)) {
                            continuation.resume(PortProbeResult.NetworkUnreachable(e.message ?: "Network is unreachable"))
                        } else {
                            continuation.resume(PortProbeResult.Closed)
                        }
                    }
                }
            }
        } finally {
            runCatching { socket?.close() }
        }
    }

    companion object {
        const val DEFAULT_CONCURRENCY_LIMIT = 50
        const val DEFAULT_TCP_TIMEOUT_MS = 2000
        const val DEFAULT_UDP_TIMEOUT_MS = 1000
    }
}
