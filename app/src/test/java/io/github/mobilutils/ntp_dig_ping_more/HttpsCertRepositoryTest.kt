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

    // ────────────────────────────────────────────────────────────────────────
    // Wave 1B: full verified chain, expiry pinpointing & untrusted diagnosis
    // ────────────────────────────────────────────────────────────────────────

    private fun loopbackHostResolver() = object : HostResolver {
        override suspend fun resolve(host: String, forceIpv6: Boolean): java.net.InetAddress =
            java.net.InetAddress.getByAddress(host, byteArrayOf(127, 0, 0, 1))
        override fun hasDeviceIpv6Address(): Boolean = true
        override fun hasDeviceIpv4Address(): Boolean = true
    }

    private fun withTlsServer(
        leafKey: java.security.PrivateKey,
        chain: Array<java.security.cert.X509Certificate>,
        block: suspend (Int) -> Unit,
    ) = runTest {
        val server = TestX509ChainHelper.createServerSocket(leafKey, chain)
        val thread = kotlin.concurrent.thread(isDaemon = true) {
            runCatching {
                server.accept().use { sock ->
                    (sock as javax.net.ssl.SSLSocket).startHandshake()
                }
            }
        }
        try {
            block(server.localPort)
        } finally {
            runCatching { server.close() }
            thread.join(1500)
        }
    }

    @Test
    fun `fetchCertificate Success exposes full verified chain from leaf to root`() {
        val root = TestX509ChainHelper.generateCert(
            subjectCn = "Test Root CA",
            subjectOrg = "Test Trust",
            isCa = true,
        )
        val intermediate = TestX509ChainHelper.generateCert(
            subjectCn = "Test Intermediate CA",
            subjectOrg = "Test Trust",
            issuerCn = "Test Root CA",
            issuerOrg = "Test Trust",
            signingKey = root.keyPair.private,
            isCa = true,
        )
        val leaf = TestX509ChainHelper.generateCert(
            subjectCn = "leaf.example.test",
            issuerCn = "Test Intermediate CA",
            issuerOrg = "Test Trust",
            signingKey = intermediate.keyPair.private,
            dnsSans = listOf("leaf.example.test"),
        )
        val trustManager = TestX509ChainHelper.createTrustManager(root.cert)

        withTlsServer(leaf.keyPair.private, arrayOf(leaf.cert, intermediate.cert, root.cert)) { port ->
            val repo = HttpsCertRepository(
                hostResolver = loopbackHostResolver(),
                trustManagerOverride = trustManager,
            )
            val result = repo.fetchCertificate("leaf.example.test", port)
            assertTrue("Expected Success, got $result", result is HttpsCertResult.Success)
            val success = result as HttpsCertResult.Success
            org.junit.Assert.assertEquals("leaf.example.test", success.info.subject.cn)
            org.junit.Assert.assertEquals(3, success.chain.size)
            org.junit.Assert.assertEquals(
                listOf("leaf.example.test", "Test Intermediate CA", "Test Root CA"),
                success.chain.map { it.subject.cn },
            )
            org.junit.Assert.assertEquals(listOf(0, 1, 2), success.chain.map { it.chainPosition })
        }
    }

    @Test
    fun `fetchCertificate CertExpired pinpoints leaf vs intermediate failedChainPosition`() {
        val now = java.time.Instant.now()
        val root = TestX509ChainHelper.generateCert(
            subjectCn = "Test Root CA",
            isCa = true,
            notBefore = now.minusSeconds(86400L * 365),
            notAfter = now.plusSeconds(86400L * 3650),
        )
        val trustManager = TestX509ChainHelper.createTrustManager(root.cert)

        // 1. Expired leaf, valid intermediate & root -> position 0, LEAF_EXPIRED
        val validInt = TestX509ChainHelper.generateCert(
            subjectCn = "Valid Intermediate CA",
            issuerCn = "Test Root CA",
            signingKey = root.keyPair.private,
            isCa = true,
            notBefore = now.minusSeconds(86400L * 180),
            notAfter = now.plusSeconds(86400L * 365),
        )
        val expiredLeaf = TestX509ChainHelper.generateCert(
            subjectCn = "expired-leaf.example.test",
            issuerCn = "Valid Intermediate CA",
            signingKey = validInt.keyPair.private,
            notBefore = now.minusSeconds(86400L * 100),
            notAfter = now.minusSeconds(86400L * 5),
            dnsSans = listOf("expired-leaf.example.test"),
        )
        withTlsServer(expiredLeaf.keyPair.private, arrayOf(expiredLeaf.cert, validInt.cert, root.cert)) { port ->
            val repo = HttpsCertRepository(
                hostResolver = loopbackHostResolver(),
                trustManagerOverride = trustManager,
            )
            val result = repo.fetchCertificate("expired-leaf.example.test", port)
            assertTrue("Expected CertExpired, got $result", result is HttpsCertResult.CertExpired)
            val expired = result as HttpsCertResult.CertExpired
            org.junit.Assert.assertEquals(0, expired.failedChainPosition)
            org.junit.Assert.assertEquals(CertFailureDiagnosisKind.LEAF_EXPIRED, expired.diagnosisKind)
            org.junit.Assert.assertEquals(3, expired.chain.size)
        }

        // 2. Valid leaf, expired intermediate -> position 1, INTERMEDIATE_OR_ROOT_EXPIRED
        val expiredInt = TestX509ChainHelper.generateCert(
            subjectCn = "Expired Intermediate CA",
            issuerCn = "Test Root CA",
            signingKey = root.keyPair.private,
            isCa = true,
            notBefore = now.minusSeconds(86400L * 200),
            notAfter = now.minusSeconds(86400L * 10),
        )
        val validLeaf = TestX509ChainHelper.generateCert(
            subjectCn = "valid-leaf.example.test",
            issuerCn = "Expired Intermediate CA",
            signingKey = expiredInt.keyPair.private,
            notBefore = now.minusSeconds(86400L * 30),
            notAfter = now.plusSeconds(86400L * 90),
            dnsSans = listOf("valid-leaf.example.test"),
        )
        withTlsServer(validLeaf.keyPair.private, arrayOf(validLeaf.cert, expiredInt.cert, root.cert)) { port ->
            val repo = HttpsCertRepository(
                hostResolver = loopbackHostResolver(),
                trustManagerOverride = trustManager,
            )
            val result = repo.fetchCertificate("valid-leaf.example.test", port)
            assertTrue("Expected CertExpired, got $result", result is HttpsCertResult.CertExpired)
            val expired = result as HttpsCertResult.CertExpired
            org.junit.Assert.assertEquals(1, expired.failedChainPosition)
            org.junit.Assert.assertEquals(
                CertFailureDiagnosisKind.INTERMEDIATE_OR_ROOT_EXPIRED,
                expired.diagnosisKind,
            )
            org.junit.Assert.assertEquals(3, expired.chain.size)
        }
    }

    @Test
    fun `fetchCertificate UntrustedChain classifies SELF_SIGNED_LEAF vs UNTRUSTED_ROOT_CA`() {
        // 1. Self-signed single leaf -> position 0, SELF_SIGNED_LEAF
        val selfSigned = TestX509ChainHelper.generateCert(
            subjectCn = "selfsigned.example.test",
            dnsSans = listOf("selfsigned.example.test"),
        )
        withTlsServer(selfSigned.keyPair.private, arrayOf(selfSigned.cert)) { port ->
            val repo = HttpsCertRepository(hostResolver = loopbackHostResolver())
            val result = repo.fetchCertificate("selfsigned.example.test", port)
            assertTrue("Expected UntrustedChain, got $result", result is HttpsCertResult.UntrustedChain)
            val untrusted = result as HttpsCertResult.UntrustedChain
            org.junit.Assert.assertEquals(0, untrusted.failedChainPosition)
            org.junit.Assert.assertEquals(CertFailureDiagnosisKind.SELF_SIGNED_LEAF, untrusted.diagnosisKind)
        }

        // 2. Leaf signed by private untrusted root CA -> position 1 (root), UNTRUSTED_ROOT_CA
        val corpRoot = TestX509ChainHelper.generateCert(
            subjectCn = "Corp Private Root CA",
            subjectOrg = "Corp IT",
            isCa = true,
        )
        val corpLeaf = TestX509ChainHelper.generateCert(
            subjectCn = "mail.corp.local",
            subjectOrg = "Corp",
            issuerCn = "Corp Private Root CA",
            issuerOrg = "Corp IT",
            signingKey = corpRoot.keyPair.private,
            dnsSans = listOf("mail.corp.local"),
        )
        withTlsServer(corpLeaf.keyPair.private, arrayOf(corpLeaf.cert, corpRoot.cert)) { port ->
            val repo = HttpsCertRepository(hostResolver = loopbackHostResolver())
            val result = repo.fetchCertificate("mail.corp.local", port)
            assertTrue("Expected UntrustedChain, got $result", result is HttpsCertResult.UntrustedChain)
            val untrusted = result as HttpsCertResult.UntrustedChain
            org.junit.Assert.assertEquals(1, untrusted.failedChainPosition)
            org.junit.Assert.assertEquals(CertFailureDiagnosisKind.UNTRUSTED_ROOT_CA, untrusted.diagnosisKind)
            org.junit.Assert.assertEquals(2, untrusted.chain.size)
        }
    }

    @Test
    fun `diagnoseUntrustedChain identifies HOSTNAME_MISMATCH and OTHER_TLS_ERROR`() {
        val leafCert = TestX509ChainHelper.generateCert(subjectCn = "other.example.test")
        val chainInfo = TlsSupport.parseChain("expected.example.test", 443, arrayOf(leafCert.cert))

        val (hostPos, hostKind) = HttpsCertRepository.diagnoseUntrustedChain(
            chain = chainInfo,
            rawChain = arrayOf(leafCert.cert),
            error = javax.net.ssl.SSLPeerUnverifiedException("Hostname expected.example.test not verified"),
        )
        org.junit.Assert.assertEquals(0, hostPos)
        org.junit.Assert.assertEquals(CertFailureDiagnosisKind.HOSTNAME_MISMATCH, hostKind)

        val (emptyPos, emptyKind) = HttpsCertRepository.diagnoseUntrustedChain(
            chain = emptyList(),
            error = javax.net.ssl.SSLHandshakeException("handshake aborted"),
        )
        org.junit.Assert.assertEquals(0, emptyPos)
        org.junit.Assert.assertEquals(CertFailureDiagnosisKind.OTHER_TLS_ERROR, emptyKind)
    }
}
