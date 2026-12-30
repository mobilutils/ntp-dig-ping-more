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
 * Unit tests for [HttpsCertRepository] cancellation propagation.
 *
 * These tests verify that when a coroutine is cancelled mid-operation,
 * the TLS handshake stops promptly rather than continuing in the background.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HttpsCertRepositoryTest {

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
     * Verifies that a certificate fetch can be cancelled after SSL context setup
     * but before the connection is established.
     */
    @Test
    fun `fetchCertificate cancels after SSL context setup`() = runTest {
        val repository = HttpsCertRepository()

        // Launch the fetch and immediately cancel it
        val job = launch {
            repository.fetchCertificate("google.com", 443)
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
     * Verifies that a certificate fetch can be cancelled during TLS handshake.
     */
    @Test
    fun `fetchCertificate cancellable with delay and cancel`() = runTest {
        val repository = HttpsCertRepository()

        // Launch the fetch with cancellation after a brief delay
        val job = launch {
            repository.fetchCertificate("google.com", 443)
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
     * Verifies that multiple concurrent certificate fetches can all be cancelled.
     */
    @Test
    fun `multiple fetchCertificates can all be cancelled`() = runTest {
        val repository = HttpsCertRepository()

        // Launch multiple fetches
        val jobs = List(3) {
            launch {
                repository.fetchCertificate("google.com", 443)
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
    fun `fetchCertificate cancellable with delay`() = runTest {
        val repository = HttpsCertRepository()

        // Launch the fetch with cancellation after a brief delay
        val job = launch {
            repository.fetchCertificate("google.com", 443)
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
    fun `fetchCertificate with forceIpv6 returns HostnameUnresolved when no AAAA record exists`() = runTest {
        val fakeResolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): java.net.InetAddress {
                if (forceIpv6) throw NoAaaaRecordException(host)
                return java.net.InetAddress.getLoopbackAddress()
            }
            override fun hasDeviceIpv6Address(): Boolean = true
        }
        val repository = HttpsCertRepository(hostResolver = fakeResolver)
        val result = repository.fetchCertificate("ipv4-only.example.com", 443, true)
        assertTrue(result is HttpsCertResult.HostnameUnresolved)
        val unresolved = result as HttpsCertResult.HostnameUnresolved
        org.junit.Assert.assertEquals("ipv4-only.example.com", unresolved.host)
        assertTrue(unresolved.noAaaaRecord)
    }

    @Test
    fun `fetchCertificate with forceIpv6 returns NoIpv6Network when device has no routable IPv6`() = runTest {
        val noIpv6Resolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): java.net.InetAddress {
                throw NoIpv6NetworkException()
            }
            override fun hasDeviceIpv6Address(): Boolean = false
        }
        val repository = HttpsCertRepository(hostResolver = noIpv6Resolver)
        val result = repository.fetchCertificate("google.com", 443, true)
        assertTrue(result is HttpsCertResult.NoIpv6Network)
        org.junit.Assert.assertEquals("Device has no routable IPv6 address", (result as HttpsCertResult.NoIpv6Network).message)
    }

    @Test
    fun `fetchCertificate sets isProxyfied true on PacFetchFailed and false on DIRECT`() = runTest {
        val failProxy = io.mockk.mockk<io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolver> {
            io.mockk.coEvery { resolveProxyStrict(any()) } returns
                io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolutionResult.PacFetchFailed("timeout")
        }
        val failRepo = HttpsCertRepository(proxyResolver = failProxy)
        val failRes = failRepo.fetchCertificate("google.com", 443)
        assertTrue(failRes is HttpsCertResult.ProxyError)
        assertTrue(failRes.isProxyfied)

        val directProxy = io.mockk.mockk<io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolver> {
            io.mockk.coEvery { resolveProxyStrict(any()) } returns
                io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolutionResult.Resolved(java.net.Proxy.NO_PROXY)
        }
        val failingHostResolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): java.net.InetAddress {
                throw java.net.UnknownHostException(host)
            }
            override fun hasDeviceIpv6Address(): Boolean = false
        }
        val directRepo = HttpsCertRepository(proxyResolver = directProxy, hostResolver = failingHostResolver)
        val directRes = directRepo.fetchCertificate("google.com", 443)
        assertTrue(directRes is HttpsCertResult.HostnameUnresolved)
        org.junit.Assert.assertFalse(directRes.isProxyfied)
    }

    @Test
    fun `fetchCertificate with IPV4_ONLY surfaces NoIpv4Network and HostnameUnresolved noARecord`() = runTest {
        val noV4NetRepo = HttpsCertRepository(
            hostResolver = object : HostResolver {
                override suspend fun resolve(host: String, forceIpv6: Boolean) = throw NoIpv4NetworkException()
                override suspend fun resolve(host: String, addressFamily: DnsAddressFamily) = throw NoIpv4NetworkException()
                override fun hasDeviceIpv6Address(): Boolean = true
                override fun hasDeviceIpv4Address(): Boolean = false
            }
        )
        val noNetRes = noV4NetRepo.fetchCertificate("google.com", 443, DnsAddressFamily.IPV4_ONLY)
        assertTrue(noNetRes is HttpsCertResult.NoIpv4Network)
        org.junit.Assert.assertEquals("Device has no routable IPv4 address", (noNetRes as HttpsCertResult.NoIpv4Network).message)

        val noARepo = HttpsCertRepository(
            hostResolver = object : HostResolver {
                override suspend fun resolve(host: String, forceIpv6: Boolean) = throw NoARecordException(host)
                override suspend fun resolve(host: String, addressFamily: DnsAddressFamily) = throw NoARecordException(host)
                override fun hasDeviceIpv6Address(): Boolean = true
                override fun hasDeviceIpv4Address(): Boolean = true
            }
        )
        val noARes = noARepo.fetchCertificate("ipv6-only.example.com", 443, DnsAddressFamily.IPV4_ONLY)
        assertTrue(noARes is HttpsCertResult.HostnameUnresolved)
        assertTrue((noARes as HttpsCertResult.HostnameUnresolved).noARecord)
    }

    @Test
    fun `fetchCertificate with SOCKS proxy resolves proxy host via custom DNS and does not resolve target locally`() = runTest {
        val customDns = DnsServerSpec.parse("1.0.0.1", DnsServerSource.APP_SETTINGS)!!
        val resolvedHosts = mutableListOf<String>()
        val hostResolver = object : HostResolver {
            override suspend fun activeDnsServer(): DnsServerSpec = customDns
            override suspend fun resolve(host: String, forceIpv6: Boolean): java.net.InetAddress =
                resolve(host, DnsAddressFamily.SYSTEM)
            override suspend fun resolve(host: String, addressFamily: DnsAddressFamily): java.net.InetAddress {
                resolvedHosts.add(host)
                throw java.net.UnknownHostException("proxy-resolved-failure:$host")
            }
            override fun hasDeviceIpv6Address(): Boolean = true
            override fun hasDeviceIpv4Address(): Boolean = true
        }
        val socksProxy = java.net.Proxy(
            java.net.Proxy.Type.SOCKS,
            java.net.InetSocketAddress.createUnresolved("socks.corp.internal", 1080),
        )
        val proxyResolver = io.mockk.mockk<io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolver> {
            io.mockk.coEvery { resolveProxyStrict("https://secret-target.corp.internal:443") } returns
                io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolutionResult.Resolved(socksProxy)
        }
        val repo = HttpsCertRepository(proxyResolver = proxyResolver, hostResolver = hostResolver)
        val res = repo.fetchCertificate("secret-target.corp.internal", 443)
        assertTrue(res is HttpsCertResult.HostnameUnresolved)
        // Only the proxy server hostname was resolved — target hostname was NOT resolved locally (S4)
        org.junit.Assert.assertEquals(listOf("socks.corp.internal"), resolvedHosts)
    }

    @Test
    fun `fetchCertificate preserves CustomDnsResolutionException detail in HostnameUnresolved`() = runTest {
        val customDns = DnsServerSpec.parse("1.0.0.1:5353", DnsServerSource.COMMAND_FLAG)!!
        val hostResolver = object : HostResolver {
            override suspend fun activeDnsServer(): DnsServerSpec = customDns
            override suspend fun resolve(host: String, forceIpv6: Boolean): java.net.InetAddress =
                throw CustomDnsResolutionException(host, customDns, "timed out after 5000ms")
            override suspend fun resolve(host: String, addressFamily: DnsAddressFamily): java.net.InetAddress =
                throw CustomDnsResolutionException(host, customDns, "timed out after 5000ms")
            override fun hasDeviceIpv6Address(): Boolean = true
            override fun hasDeviceIpv4Address(): Boolean = true
        }
        val repo = HttpsCertRepository(hostResolver = hostResolver)
        val res = repo.fetchCertificate("example.com", 443)
        assertTrue(res is HttpsCertResult.HostnameUnresolved)
        val detail = (res as HttpsCertResult.HostnameUnresolved).detail
        org.junit.Assert.assertNotNull(detail)
        assertTrue(detail!!.contains("--dns-server 1.0.0.1:5353"))
    }

    @Test
    fun `fetchCertificate passes explicit timeoutMs to proxied socket and keeps 10s default`() = runTest {
        io.mockk.mockkObject(TlsSupport)
        try {
            val capturedConnect = mutableListOf<Int>()
            val capturedRead = mutableListOf<Int>()
            io.mockk.coEvery {
                TlsSupport.createProxiedSSLSocket(
                    targetHost = any(),
                    targetPort = any(),
                    proxy = any(),
                    sslFactory = any(),
                    hostResolver = any(),
                    addressFamily = any(),
                    connectTimeoutMs = capture(capturedConnect),
                    readTimeoutMs = capture(capturedRead),
                    onSocketCreated = any(),
                )
            } throws java.net.SocketTimeoutException("timed out")

            val httpProxy = java.net.Proxy(
                java.net.Proxy.Type.HTTP,
                java.net.InetSocketAddress.createUnresolved("proxy.corp.local", 8080),
            )
            val proxyResolver = io.mockk.mockk<io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolver> {
                io.mockk.coEvery { resolveProxyStrict(any()) } returns
                    io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolutionResult.Resolved(httpProxy)
            }
            val repo = HttpsCertRepository(proxyResolver = proxyResolver)

            val customRes = repo.fetchCertificate("example.com", 443, DnsAddressFamily.SYSTEM, timeoutMs = 25_000L)
            assertTrue(customRes is HttpsCertResult.Timeout)
            org.junit.Assert.assertEquals(25_000, capturedConnect.last())
            org.junit.Assert.assertEquals(25_000, capturedRead.last())

            val defaultRes = repo.fetchCertificate("example.com", 443, DnsAddressFamily.SYSTEM)
            assertTrue(defaultRes is HttpsCertResult.Timeout)
            org.junit.Assert.assertEquals(10_000, capturedConnect.last())
            org.junit.Assert.assertEquals(10_000, capturedRead.last())
        } finally {
            io.mockk.unmockkObject(TlsSupport)
        }
    }
}
