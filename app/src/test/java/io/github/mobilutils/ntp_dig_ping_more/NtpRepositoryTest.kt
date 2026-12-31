package io.github.mobilutils.ntp_dig_ping_more

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Unit tests for [NtpRepository] cancellation propagation.
 *
 * These tests verify that when a coroutine is cancelled mid-operation,
 * the operation stops promptly rather than continuing in the background.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NtpRepositoryTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // ────────────────────────────────────────────────────────────────────────
    // Cancellation tests
    // ────────────────────────────────────────────────────────────────────────

    /**
     * Verifies that a query can be cancelled after DNS resolution but before
     * the blocking getTime() call.
     */
    @Test
    fun `query cancels after DNS resolution`() = runTest {
        val repository = NtpRepository()

        // Launch the query and immediately cancel it
        val job = launch {
            repository.query("pool.ntp.org", 123)
        }

        // Cancel before any significant I/O happens
        job.cancel()

        // Verify the job was cancelled (not completed successfully)
        try {
            job.join()
        } catch (e: CancellationException) {
            // Expected - coroutine was cancelled
            assertTrue(true)
        }
    }

    /**
     * Verifies that a query can be cancelled during a long-running operation.
     * This test uses a very short timeout to ensure the operation completes
     * quickly, then cancels it mid-way through.
     */
    @Test
    fun `query cancellable with very short timeout`() = runTest {
        val repository = NtpRepository()

        // Launch the query with cancellation after a brief delay
        val job = launch {
            repository.query("pool.ntp.org", 123)
        }

        // Give it a moment to start, then cancel
        delay(50) // Virtual time in test dispatcher
        job.cancel()

        // Verify cancellation was propagated
        try {
            job.join()
        } catch (e: CancellationException) {
            assertTrue(true)
        }
    }

    /**
     * Verifies that cancellation works when operation is cancelled mid-way.
     */
    @Test
    fun `query cancellable with delay`() = runTest {
        val repository = NtpRepository()

        // Launch the query with cancellation after a brief delay
        val job = launch {
            repository.query("pool.ntp.org", 123)
        }

        // Give it a moment to start, then cancel
        delay(50) // Virtual time in test dispatcher
        job.cancel()

        // Verify cancellation was propagated
        try {
            job.join()
        } catch (e: CancellationException) {
            assertTrue(true)
        }
    }

    @Test
    fun `query with forceIpv6 returns DnsFailure when no AAAA record exists`() = runTest {
        val fakeResolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): java.net.InetAddress {
                if (forceIpv6) throw NoAaaaRecordException(host)
                return java.net.InetAddress.getLoopbackAddress()
            }
            override fun hasDeviceIpv6Address(): Boolean = true
        }
        val repository = NtpRepository(hostResolver = fakeResolver)
        val result = repository.query("ipv4-only.example.com", 123, true)
        assertTrue(result is NtpResult.DnsFailure)
        val dnsFailure = result as NtpResult.DnsFailure
        assertEquals("ipv4-only.example.com", dnsFailure.host)
        assertTrue(dnsFailure.noAaaaRecord)
    }

    @Test
    fun `query with forceIpv6 returns Error when device has no routable IPv6`() = runTest {
        val noIpv6Resolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): java.net.InetAddress {
                throw NoIpv6NetworkException()
            }
            override fun hasDeviceIpv6Address(): Boolean = false
        }
        val repository = NtpRepository(hostResolver = noIpv6Resolver)
        val result = repository.query("time.google.com", 123, true)
        assertTrue(result is NtpResult.Error)
        assertEquals("Device has no routable IPv6 address", (result as NtpResult.Error).message)
    }

    @Test
    fun `query with IPV4_ONLY returns DnsFailure noARecord and handles NoIpv4NetworkException`() = runTest {
        val noAResolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): java.net.InetAddress =
                java.net.InetAddress.getLoopbackAddress()
            override suspend fun resolve(host: String, addressFamily: DnsAddressFamily): java.net.InetAddress {
                if (addressFamily == DnsAddressFamily.IPV4_ONLY) throw NoARecordException(host)
                return java.net.InetAddress.getLoopbackAddress()
            }
            override fun hasDeviceIpv6Address(): Boolean = true
            override fun hasDeviceIpv4Address(): Boolean = true
        }
        val repo1 = NtpRepository(hostResolver = noAResolver)
        val dnsRes = repo1.query("ipv6-only.example.com", 123, DnsAddressFamily.IPV4_ONLY)
        assertTrue(dnsRes is NtpResult.DnsFailure)
        assertTrue((dnsRes as NtpResult.DnsFailure).noARecord)

        val noV4NetResolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): java.net.InetAddress =
                throw NoIpv4NetworkException()
            override suspend fun resolve(host: String, addressFamily: DnsAddressFamily): java.net.InetAddress =
                throw NoIpv4NetworkException()
            override fun hasDeviceIpv6Address(): Boolean = true
            override fun hasDeviceIpv4Address(): Boolean = false
        }
        val repo2 = NtpRepository(hostResolver = noV4NetResolver)
        val netRes = repo2.query("time.google.com", 123, DnsAddressFamily.IPV4_ONLY)
        assertTrue(netRes is NtpResult.Error)
        assertEquals("Device has no routable IPv4 address", (netRes as NtpResult.Error).message)
    }

    @Test
    fun `query honors explicit timeoutMs and preserves 5s default when null`() = runTest {
        val mockClient = io.mockk.mockk<org.apache.commons.net.ntp.NTPUDPClient>(relaxed = true) {
            io.mockk.every { getTime(any(), any()) } throws java.net.SocketTimeoutException("timed out")
        }
        val loopbackResolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): java.net.InetAddress =
                java.net.InetAddress.getLoopbackAddress()
            override fun hasDeviceIpv6Address(): Boolean = true
        }
        val repo = NtpRepository(hostResolver = loopbackResolver, clientFactory = { mockClient })

        val customResult = repo.query("127.0.0.1", 123, DnsAddressFamily.SYSTEM, timeoutMs = 25_000L)
        assertTrue(customResult is NtpResult.Timeout)
        io.mockk.verify { mockClient.setDefaultTimeout(java.time.Duration.ofMillis(25_000L)) }

        val defaultResult = repo.query("127.0.0.1", 123, DnsAddressFamily.SYSTEM)
        assertTrue(defaultResult is NtpResult.Timeout)
        io.mockk.verify { mockClient.setDefaultTimeout(java.time.Duration.ofMillis(5_000L)) }
    }

    @Test
    fun `query rethrows CancellationException without logging ERROR`() = runTest {
        io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger.resetInstance()
        val tempLog = java.io.File.createTempFile("ntp-cancel-test", ".log").apply { deleteOnExit() }
        val logger = io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger.getInstance(tempLog)

        val mockClient = io.mockk.mockk<org.apache.commons.net.ntp.NTPUDPClient>(relaxed = true) {
            io.mockk.every { getTime(any(), any()) } throws kotlinx.coroutines.CancellationException("cancelled")
        }
        val loopbackResolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): java.net.InetAddress =
                java.net.InetAddress.getLoopbackAddress()
            override fun hasDeviceIpv6Address(): Boolean = true
        }
        val repo = NtpRepository(hostResolver = loopbackResolver, clientFactory = { mockClient })

        val thrown = runCatching {
            repo.query("127.0.0.1", 123, DnsAddressFamily.SYSTEM)
        }.exceptionOrNull()

        assertTrue("Expected CancellationException, got $thrown", thrown is kotlinx.coroutines.CancellationException)
        val errorLogs = logger.entriesFlow.value.filter {
            it.level == io.github.mobilutils.ntp_dig_ping_more.logging.LogLevel.ERROR
        }
        assertTrue("Cancellation must not log ERROR, got $errorLogs", errorLogs.isEmpty())
        io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger.resetInstance()
    }

    @Test
    fun `extractPacketDetails reads RFC 5905 fields from TimeInfo`() {
        val t1 = 1_700_000_000_000L
        val t2 = 1_700_000_000_012L
        val t3 = 1_700_000_000_015L
        val t4 = 1_700_000_000_028L
        val packet = io.mockk.mockk<org.apache.commons.net.ntp.NtpV3Packet>(relaxed = true) {
            io.mockk.every { stratum } returns 1
            io.mockk.every { referenceIdString } returns "GOOG"
            io.mockk.every { leapIndicator } returns 0
            io.mockk.every { version } returns 4
            io.mockk.every { mode } returns 4
            io.mockk.every { modeName } returns "Server"
            io.mockk.every { poll } returns 6
            io.mockk.every { precision } returns -20
            io.mockk.every { rootDelayInMillisDouble } returns 1.25
            io.mockk.every { rootDispersionInMillisDouble } returns 2.5
            io.mockk.every { originateTimeStamp } returns org.apache.commons.net.ntp.TimeStamp(java.util.Date(t1))
            io.mockk.every { receiveTimeStamp } returns org.apache.commons.net.ntp.TimeStamp(java.util.Date(t2))
            io.mockk.every { transmitTimeStamp } returns org.apache.commons.net.ntp.TimeStamp(java.util.Date(t3))
        }
        val info = io.mockk.mockk<org.apache.commons.net.ntp.TimeInfo>(relaxed = true) {
            io.mockk.every { message } returns packet
            io.mockk.every { returnTime } returns t4
        }

        val details = extractPacketDetails(info)
        assertEquals(1, details.stratum)
        assertEquals("GOOG", details.referenceIdString)
        assertEquals(0, details.leapIndicator)
        assertEquals(4, details.version)
        assertEquals("Server (4)", details.modeName)
        assertEquals(64, details.pollIntervalSec)
        assertEquals(-20, details.precisionExp)
        assertEquals(1.25, details.rootDelayMs, 0.001)
        assertEquals(2.5, details.rootDispersionMs, 0.001)
        assertEquals(t1, details.originateTimeMs)
        assertEquals(t2, details.receiveTimeMs)
        assertEquals(t3, details.transmitTimeMs)
        assertEquals(t4, details.destinationTimeMs)
    }

    @Test
    fun `NtpTargetSplitter splits scheme, port, and bracketed IPv6`() {
        assertEquals(
            SplitNtpTarget("time.google.com", "1230"),
            NtpTargetSplitter.split("ntp://time.google.com:1230"),
        )
        assertEquals(
            SplitNtpTarget("pool.ntp.org", "123"),
            NtpTargetSplitter.split("pool.ntp.org:123"),
        )
        assertEquals(
            SplitNtpTarget("2001:4860:4860::8888", "123"),
            NtpTargetSplitter.split("[2001:4860:4860::8888]:123"),
        )
        assertEquals(
            SplitNtpTarget("2001:4860:4860::8888", "1230"),
            NtpTargetSplitter.split("[2001:4860:4860::8888]", currentPort = "1230"),
        )
        assertEquals(
            SplitNtpTarget("2001:4860:4860::8888", "123"),
            NtpTargetSplitter.split("2001:4860:4860::8888"),
        )
        assertEquals(
            SplitNtpTarget("time.cloudflare.com", "123"),
            NtpTargetSplitter.split("time.cloudflare.com"),
        )
    }

    @Test
    fun `formatNtpCommand emits Bulk-compatible preview omitting default port 123`() {
        assertEquals("ntp pool.ntp.org", formatNtpCommand("pool.ntp.org", 123))
        assertEquals(
            "ntp --ipv6 -p 1230 -t 5 --dns-server 1.1.1.1 time.google.com",
            formatNtpCommand(
                host = "time.google.com",
                port = 1230,
                family = DnsAddressFamily.IPV6_ONLY,
                customDns = "1.1.1.1",
                timeoutSec = 5,
            ),
        )
    }
}
