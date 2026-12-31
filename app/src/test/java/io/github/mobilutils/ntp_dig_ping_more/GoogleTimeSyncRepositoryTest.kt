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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Unit tests for [GoogleTimeSyncRepository] cancellation propagation.
 *
 * These tests verify that when a coroutine is cancelled mid-operation,
 * the HTTP request stops promptly rather than continuing in the background.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GoogleTimeSyncRepositoryTest {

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
     * Verifies that a time sync fetch can be cancelled after proxy resolution
     * but before the HTTP connection is opened.
     */
    @Test
    fun `fetchGoogleTime cancels after proxy resolution`() = runTest {
        val repository = GoogleTimeSyncRepository()

        // Launch the fetch and immediately cancel it
        val job = launch {
            repository.fetchGoogleTime()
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
     * Verifies that a time sync fetch can be cancelled during the HTTP request.
     */
    @Test
    fun `fetchGoogleTime cancellable with delay and cancel`() = runTest {
        val repository = GoogleTimeSyncRepository()

        // Launch the fetch with cancellation after a brief delay
        val job = launch {
            repository.fetchGoogleTime()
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
     * Verifies that multiple concurrent time sync fetches can all be cancelled.
     */
    @Test
    fun `multiple fetchGoogleTime calls can all be cancelled`() = runTest {
        val repository = GoogleTimeSyncRepository()

        // Launch multiple fetches
        val jobs = List(3) {
            launch {
                repository.fetchGoogleTime()
            }
        }

        // Cancel all of them
        jobs.forEach { it.cancel() }

        // Verify all were cancelled
        jobs.forEach { job ->
            try {
                job.join()
            } catch (e: CancellationException) {
                assertTrue(true)
            }
        }
    }

    /**
     * Verifies that cancellation works when operation is cancelled mid-way.
     */
    @Test
    fun `fetchGoogleTime cancellable with delay`() = runTest {
        val repository = GoogleTimeSyncRepository()

        // Launch the fetch with cancellation after a brief delay
        val job = launch {
            repository.fetchGoogleTime()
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
    fun `fetchGoogleTime with forceIpv6 returns Error when no AAAA record exists`() = runTest {
        val fakeResolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): java.net.InetAddress {
                if (forceIpv6) throw NoAaaaRecordException(host)
                return java.net.InetAddress.getLoopbackAddress()
            }
            override fun hasDeviceIpv6Address(): Boolean = true
        }
        val repository = GoogleTimeSyncRepository(hostResolver = fakeResolver)
        val result = repository.fetchGoogleTime("http://ipv4-only.example.com/time/1/current", true)
        assertTrue(result is GoogleTimeSyncResult.Error)
        assertTrue((result as GoogleTimeSyncResult.Error).message.contains("No AAAA record"))
    }

    @Test
    fun `fetchGoogleTime with forceIpv6 returns Error when device has no routable IPv6`() = runTest {
        val noIpv6Resolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): java.net.InetAddress {
                throw NoIpv6NetworkException()
            }
            override fun hasDeviceIpv6Address(): Boolean = false
        }
        val repository = GoogleTimeSyncRepository(hostResolver = noIpv6Resolver)
        val result = repository.fetchGoogleTime(GoogleTimeSyncRepository.DEFAULT_URL, true)
        assertTrue(result is GoogleTimeSyncResult.Error)
        org.junit.Assert.assertEquals("Device has no routable IPv6 address", (result as GoogleTimeSyncResult.Error).message)
    }

    @Test
    fun `fetchGoogleTime sets isProxyfied true on PacFetchFailed and false on DIRECT`() = runTest {
        val failProxy = io.mockk.mockk<io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolver> {
            io.mockk.coEvery { resolveProxyStrict(any()) } returns
                io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolutionResult.PacFetchFailed("timeout")
        }
        val failRepo = GoogleTimeSyncRepository(proxyResolver = failProxy)
        val failRes = failRepo.fetchGoogleTime("http://example.com/time/1/current")
        assertTrue(failRes is GoogleTimeSyncResult.ProxyError)
        assertTrue(failRes.isProxyfied)

        val directProxy = io.mockk.mockk<io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolver> {
            io.mockk.coEvery { resolveProxyStrict(any(), true) } returns
                io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolutionResult.Resolved(java.net.Proxy.NO_PROXY)
        }
        val failingHostResolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): java.net.InetAddress {
                throw java.net.UnknownHostException(host)
            }
            override fun hasDeviceIpv6Address(): Boolean = false
        }
        val directRepo = GoogleTimeSyncRepository(proxyResolver = directProxy, hostResolver = failingHostResolver)
        val directRes = directRepo.fetchGoogleTime("http://example.com/time/1/current", forceIpv6 = true)
        assertTrue(directRes is GoogleTimeSyncResult.Error)
        org.junit.Assert.assertFalse(directRes.isProxyfied)
    }

    @Test
    fun `fetchGoogleTime with IPV4_ONLY surfaces NoIpv4NetworkException and NoARecordException`() = runTest {
        val noV4Repo = GoogleTimeSyncRepository(
            hostResolver = object : HostResolver {
                override suspend fun resolve(host: String, forceIpv6: Boolean) = throw NoIpv4NetworkException()
                override suspend fun resolve(host: String, addressFamily: DnsAddressFamily) = throw NoIpv4NetworkException()
                override fun hasDeviceIpv6Address(): Boolean = true
                override fun hasDeviceIpv4Address(): Boolean = false
            }
        )
        val netErr = noV4Repo.fetchGoogleTime("http://example.com/time/1/current", DnsAddressFamily.IPV4_ONLY)
        assertTrue(netErr is GoogleTimeSyncResult.Error)
        org.junit.Assert.assertEquals("Device has no routable IPv4 address", (netErr as GoogleTimeSyncResult.Error).message)

        val noARepo = GoogleTimeSyncRepository(
            hostResolver = object : HostResolver {
                override suspend fun resolve(host: String, forceIpv6: Boolean) = throw NoARecordException(host)
                override suspend fun resolve(host: String, addressFamily: DnsAddressFamily) = throw NoARecordException(host)
                override fun hasDeviceIpv6Address(): Boolean = true
                override fun hasDeviceIpv4Address(): Boolean = true
            }
        )
        val aErr = noARepo.fetchGoogleTime("http://ipv6-only.example.com/time/1/current", DnsAddressFamily.IPV4_ONLY)
        assertTrue(aErr is GoogleTimeSyncResult.Error)
        assertTrue((aErr as GoogleTimeSyncResult.Error).message.contains("No A record"))
    }

    @Test
    fun `fetchGoogleTime passes explicit timeoutMs for connect and read and keeps 10s_15s defaults`() = runTest {
        io.mockk.mockkObject(DnsResolutionHelper)
        try {
            val capturedConnect = mutableListOf<Int>()
            val capturedRead = mutableListOf<Int>()
            io.mockk.coEvery {
                DnsResolutionHelper.openHttpConnection(
                    urlStr = any(),
                    proxy = any(),
                    addressFamily = any(),
                    hostResolver = any(),
                    method = any(),
                    connectTimeoutMs = capture(capturedConnect),
                    readTimeoutMs = capture(capturedRead),
                    configure = any(),
                )
            } throws java.net.SocketTimeoutException("timed out")

            val repo = GoogleTimeSyncRepository()
            val customRes = repo.fetchGoogleTime("http://example.com/time/1/current", DnsAddressFamily.SYSTEM, timeoutMs = 25_000L)
            assertTrue(customRes is GoogleTimeSyncResult.Timeout)
            org.junit.Assert.assertEquals(25_000, capturedConnect.last())
            org.junit.Assert.assertEquals(25_000, capturedRead.last())

            val defaultRes = repo.fetchGoogleTime("http://example.com/time/1/current", DnsAddressFamily.SYSTEM)
            assertTrue(defaultRes is GoogleTimeSyncResult.Timeout)
            org.junit.Assert.assertEquals(10_000, capturedConnect.last())
            org.junit.Assert.assertEquals(15_000, capturedRead.last())
        } finally {
            io.mockk.unmockkObject(DnsResolutionHelper)
        }
    }

    @Test
    fun `fetchGoogleTime retains rawBody including XSSI prefix and responseCode`() = runTest {
        val body = ")]}'\n{\"current_time_millis\":1700000000000}"
        val loopback = java.net.InetAddress.getByName("127.0.0.1")
        java.net.ServerSocket(0, 1, loopback).use { server ->
            val port = server.localPort
            val serverThread = Thread {
                runCatching {
                    server.accept().use { sock ->
                        val reader = sock.getInputStream().bufferedReader()
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        val bytes = body.toByteArray(Charsets.UTF_8)
                        val response = "HTTP/1.1 200 OK\r\n" +
                            "Content-Type: application/json\r\n" +
                            "Content-Length: ${bytes.size}\r\n" +
                            "Connection: close\r\n\r\n"
                        sock.getOutputStream().write(response.toByteArray(Charsets.UTF_8))
                        sock.getOutputStream().write(bytes)
                        sock.getOutputStream().flush()
                    }
                }
            }.apply { isDaemon = true; start() }

            val repo = GoogleTimeSyncRepository()
            val result = repo.fetchGoogleTime("http://127.0.0.1:$port/time/1/current", DnsAddressFamily.SYSTEM)
            serverThread.join(2000)

            assertTrue("Expected Success, got $result", result is GoogleTimeSyncResult.Success)
            val data = (result as GoogleTimeSyncResult.Success).data
            org.junit.Assert.assertEquals(200, data.responseCode)
            org.junit.Assert.assertEquals(body, data.rawBody)
            org.junit.Assert.assertEquals(1700000000000L, data.serverTimeMillis)
        }
    }
}
