package io.github.mobilutils.ntp_dig_ping_more

import io.mockk.every
import io.mockk.mockkConstructor
import io.mockk.unmockkConstructor
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.PortUnreachableException
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

@OptIn(ExperimentalCoroutinesApi::class)
class PortScannerRepositoryTest {

    private val repo = PortScannerRepository()

    @Test
    fun `isUnreachableMessage recognizes ENETUNREACH and EHOSTUNREACH variants`() {
        assertTrue(repo.isUnreachableMessage("connect failed: ENETUNREACH (Network is unreachable)"))
        assertTrue(repo.isUnreachableMessage("Network is unreachable"))
        assertTrue(repo.isUnreachableMessage("EHOSTUNREACH"))
        assertTrue(repo.isUnreachableMessage("No route to host"))
        assertFalse(repo.isUnreachableMessage("Connection refused"))
        assertFalse(repo.isUnreachableMessage(null))
    }

    @Test
    fun `scanPorts finds local open TCP port and reports progress and probe timings`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val loopback = InetAddress.getByName("127.0.0.1")
        ServerSocket(0, 1, loopback).use { server ->
            val openPort = server.localPort
            val progressSnapshots = mutableListOf<Triple<Int, Int, List<Int>>>()
            val probeSnapshots = mutableListOf<List<PortProbe>>()
            val result = repo.scanPorts(
                address = loopback,
                ports = listOf(openPort),
                protocol = PortScannerProtocol.TCP,
                tcpTimeoutMs = 500,
                concurrencyLimit = 4,
                scanDispatcher = dispatcher,
                onProgress = { scanned, total, open -> progressSnapshots.add(Triple(scanned, total, open)) },
                onProbeProgress = { _, _, probes -> probeSnapshots.add(probes) },
            )
            assertEquals(listOf(openPort), result.openPorts)
            assertNull(result.networkUnreachableError)
            assertEquals(1, progressSnapshots.size)
            assertEquals(Triple(1, 1, listOf(openPort)), progressSnapshots.single())
            assertEquals(1, result.probes.size)
            assertEquals(openPort, result.probes.single().port)
            assertEquals(PortProbeState.OPEN, result.probes.single().state)
            assertTrue(result.probes.single().durationMs >= 0L)
            assertEquals(1, probeSnapshots.size)
            assertEquals(result.probes, probeSnapshots.single())
        }
    }

    @Test
    fun `checkTcpPort classifies CLOSED on refused and FILTERED on timeout`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val loopback = InetAddress.getByName("127.0.0.1")
        val closedPort = ServerSocket(0, 1, loopback).use { it.localPort }

        val closedResult = repo.checkTcpPort(loopback, closedPort, timeoutMs = 500, scanDispatcher = dispatcher)
        assertTrue("Expected Closed, got $closedResult", closedResult is PortScannerRepository.PortProbeResult.Closed)
        assertTrue(closedResult.durationMs >= 0L)

        mockkConstructor(Socket::class)
        try {
            every { anyConstructed<Socket>().connect(any(), any()) } throws SocketTimeoutException("timed out")
            val filteredResult = repo.checkTcpPort(loopback, 443, timeoutMs = 100, scanDispatcher = dispatcher)
            assertTrue("Expected Filtered, got $filteredResult", filteredResult is PortScannerRepository.PortProbeResult.Filtered)
            assertTrue(filteredResult.durationMs >= 0L)
        } finally {
            unmockkConstructor(Socket::class)
        }
    }

    @Test
    fun `checkUdpPort classifies OPEN, CLOSED on PortUnreachableException, and OPEN_OR_FILTERED on timeout`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val loopback = InetAddress.getByName("127.0.0.1")

        // 1. OPEN: UDP echo server replies to incoming datagram
        DatagramSocket(0, loopback).use { echoServer ->
            echoServer.soTimeout = 2000
            val started = CountDownLatch(1)
            var serverError: Throwable? = null
            val serverThread = thread(isDaemon = true) {
                started.countDown()
                try {
                    val buf = ByteArray(64)
                    val pkt = DatagramPacket(buf, buf.size)
                    echoServer.receive(pkt)
                    val reply = byteArrayOf(1, 2, 3)
                    echoServer.send(DatagramPacket(reply, reply.size, pkt.address, pkt.port))
                } catch (t: Throwable) {
                    serverError = t
                }
            }
            assertTrue(started.await(1, TimeUnit.SECONDS))
            val openOutcome = repo.checkUdpPort(
                address = loopback,
                port = echoServer.localPort,
                timeoutMs = 1000,
                scanDispatcher = dispatcher,
            )
            serverThread.join(1000)
            assertNull("Echo server failed: $serverError", serverError)
            assertTrue("Expected UDP Open, got $openOutcome", openOutcome is PortScannerRepository.PortProbeResult.Open)
        }

        // 2. CLOSED: PortUnreachableException
        mockkConstructor(DatagramSocket::class)
        try {
            every { anyConstructed<DatagramSocket>().send(any()) } returns Unit
            every { anyConstructed<DatagramSocket>().receive(any()) } throws PortUnreachableException("ICMP port unreachable")
            val closedOutcome = repo.checkUdpPort(loopback, 53, timeoutMs = 200, scanDispatcher = dispatcher)
            assertTrue("Expected UDP Closed, got $closedOutcome", closedOutcome is PortScannerRepository.PortProbeResult.Closed)
        } finally {
            unmockkConstructor(DatagramSocket::class)
        }

        // 3. OPEN_OR_FILTERED: silent UDP listener triggers SocketTimeoutException
        DatagramSocket(0, loopback).use { silentServer ->
            val silentOutcome = repo.checkUdpPort(
                address = loopback,
                port = silentServer.localPort,
                timeoutMs = 100,
                scanDispatcher = dispatcher,
            )
            assertTrue(
                "Expected UDP OpenOrFiltered, got $silentOutcome",
                silentOutcome is PortScannerRepository.PortProbeResult.OpenOrFiltered,
            )
        }
    }

    @Test
    fun `PortServiceCatalog resolves TCP and UDP names, quick-picks, and command preview`() {
        assertEquals("FTP", PortServiceCatalog.serviceName(21, PortScannerProtocol.TCP))
        assertEquals("SSH", PortServiceCatalog.serviceName(22, PortScannerProtocol.TCP))
        assertEquals("DNS", PortServiceCatalog.serviceName(53, PortScannerProtocol.TCP))
        assertEquals("DNS", PortServiceCatalog.serviceName(53, PortScannerProtocol.UDP))
        assertEquals("DHCP", PortServiceCatalog.serviceName(67, PortScannerProtocol.UDP))
        assertEquals("NTP", PortServiceCatalog.serviceName(123, PortScannerProtocol.UDP))
        assertEquals("SNMP", PortServiceCatalog.serviceName(161, PortScannerProtocol.UDP))
        assertNull(PortServiceCatalog.serviceName(123, PortScannerProtocol.TCP))
        assertNull(PortServiceCatalog.serviceName(22, PortScannerProtocol.UDP))
        assertEquals("HTTPS", PortServiceCatalog.serviceName(443, PortScannerProtocol.TCP))
        assertEquals("Submission", PortServiceCatalog.serviceName(465, PortScannerProtocol.TCP))
        assertEquals("Submission", PortServiceCatalog.serviceName(587, PortScannerProtocol.TCP))
        assertEquals("PostgreSQL", PortServiceCatalog.serviceName(5432, PortScannerProtocol.TCP))
        assertEquals("Redis", PortServiceCatalog.serviceName(6379, PortScannerProtocol.TCP))
        assertEquals("JetDirect", PortServiceCatalog.serviceName(9100, PortScannerProtocol.TCP))
        assertNull(PortServiceCatalog.serviceName(65000, PortScannerProtocol.TCP))

        assertTrue(PortServiceCatalog.TOP_20_TCP.split(",").size == 20)
        assertTrue(PortServiceCatalog.WEB_TCP.contains("443"))
        assertTrue(PortServiceCatalog.REMOTE_TCP.contains("22"))
        assertTrue(PortServiceCatalog.MAIL_TCP.contains("587"))
        assertTrue(PortServiceCatalog.DB_TCP.contains("5432"))
        assertTrue(PortServiceCatalog.TOP_UDP.contains("123"))

        assertEquals(
            "port-scan -p 80,443 example.com",
            PortServiceCatalog.formatPortScanCommand("example.com", "80,443"),
        )
        assertEquals(
            "port-scan --ipv6 -u -p 53,123 -t 2 --dns-server 1.1.1.1 ntp.example.com",
            PortServiceCatalog.formatPortScanCommand(
                host = "ntp.example.com",
                portsSpec = "53,123",
                protocol = PortScannerProtocol.UDP,
                timeoutSec = 2,
                family = DnsAddressFamily.IPV6_ONLY,
                customDns = "1.1.1.1",
            ),
        )
    }

    @Test
    fun `PortScannerHistoryStore deserializes legacy v4_15 JSON and round-trips additive fields`() {
        val legacyJson = """[{"timestamp":"2026/12/01 10:00:00","host":"example.com","portsSpec":"80,443","protocol":"TCP","openPortsCount":1,"isIpv6":false,"forceIpv4":true}]"""
        val legacyEntries = PortScannerHistoryStore.deserialise(legacyJson)
        assertEquals(1, legacyEntries.size)
        assertEquals(0, legacyEntries[0].filteredPortsCount)
        assertEquals(0, legacyEntries[0].closedPortsCount)
        assertEquals(0L, legacyEntries[0].durationMs)

        val enriched = listOf(
            PortScannerHistoryEntry(
                timestamp = "2026/12/31 20:00:00",
                host = "api.example.com",
                portsSpec = PortServiceCatalog.TOP_20_TCP,
                protocol = PortScannerProtocol.TCP,
                openPortsCount = 2,
                isIpv6 = false,
                forceIpv4 = false,
                filteredPortsCount = 5,
                closedPortsCount = 13,
                durationMs = 4321L,
            )
        )
        val roundTripped = PortScannerHistoryStore.deserialise(PortScannerHistoryStore.serialise(enriched))
        assertEquals(enriched, roundTripped)
    }
}
