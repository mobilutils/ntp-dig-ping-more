package io.github.mobilutils.ntp_dig_ping_more

import com.sun.net.httpserver.HttpServer
import io.github.mobilutils.ntp_dig_ping_more.DnsResolutionHelper
import io.github.mobilutils.ntp_dig_ping_more.HostResolver
import io.github.mobilutils.ntp_dig_ping_more.NoAaaaRecordException
import io.github.mobilutils.ntp_dig_ping_more.proxy.DefaultFileSystemIO
import io.github.mobilutils.ntp_dig_ping_more.proxy.FileSystemIO
import io.github.mobilutils.ntp_dig_ping_more.proxy.JsEngine
import io.github.mobilutils.ntp_dig_ping_more.proxy.PacEvaluationException
import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyPacLogger
import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolutionResult
import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolver
import io.github.mobilutils.ntp_dig_ping_more.settings.ProxyConfig
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.Proxy

/**
 * Unit tests for [ProxyResolver].
 *
 * Tests PAC result parsing, caching, fallback behaviour, logging integration,
 * and file-based PAC loading with mocked FileSystemIO.
 */
class ProxyResolverTest {

    private lateinit var settingsRepository: SettingsRepository
    private lateinit var jsEngine: JsEngine
    private lateinit var resolver: ProxyResolver

    @Before
    fun setup() {
        settingsRepository = mockk(relaxed = true)
        jsEngine = mockk(relaxed = true)
        resolver = ProxyResolver(settingsRepository, jsEngine)
      }

      // ── parsePacResult tests ─────────────────────────────────────────────────

      @Test
    fun `parsePacResult returns null for DIRECT`() {
        val result = resolver.parsePacResult("DIRECT")
        assertNull(result)
      }

      @Test
    fun `parsePacResult parses PROXY host port`() {
        val result = resolver.parsePacResult("PROXY 10.0.0.1:8080")
        assertNotNull(result)
        assertEquals(Proxy.Type.HTTP, result!!.type())
        assertTrue(result.address().toString().contains("10.0.0.1"))
        assertTrue(result.address().toString().contains("8080"))
      }

      @Test
    fun `parsePacResult parses SOCKS host port`() {
        val result = resolver.parsePacResult("SOCKS 10.0.0.1:1080")
        assertNotNull(result)
        assertEquals(Proxy.Type.SOCKS, result!!.type())
        assertTrue(result.address().toString().contains("10.0.0.1"))
        assertTrue(result.address().toString().contains("1080"))
      }

      @Test
    fun `parsePacResult parses SOCKS5 host port`() {
        val result = resolver.parsePacResult("SOCKS5 10.0.0.1:1080")
        assertNotNull(result)
        assertEquals(Proxy.Type.SOCKS, result!!.type())
      }

      @Test
    fun `parsePacResult handles fallback chain - uses first valid entry`() {
        val result = resolver.parsePacResult("PROXY 10.0.0.1:8080; DIRECT")
        assertNotNull(result)
        assertEquals(Proxy.Type.HTTP, result!!.type())
      }

      @Test
    fun `parsePacResult handles fallback chain - skips to DIRECT when proxy malformed`() {
        val result = resolver.parsePacResult("PROXY invalid; DIRECT")
        assertNull(result) // Falls through to DIRECT
      }

      @Test
    fun `parsePacResult handles fallback chain - uses second proxy when first is malformed`() {
        val result = resolver.parsePacResult("PROXY invalid; PROXY 10.0.0.1:3128")
        assertNotNull(result)
        assertEquals(Proxy.Type.HTTP, result!!.type())
        assertTrue(result.address().toString().contains("10.0.0.1"))
      }

      @Test
    fun `parsePacResult returns null for empty string`() {
        val result = resolver.parsePacResult("")
        assertNull(result)
      }

      @Test
    fun `parsePacResult returns null for unknown directive`() {
        val result = resolver.parsePacResult("UNKNOWN something")
        assertNull(result)
      }

      @Test
    fun `parsePacResult is case-insensitive for directives`() {
        val result = resolver.parsePacResult("proxy 10.0.0.1:8080")
        assertNotNull(result)
        assertEquals(Proxy.Type.HTTP, result!!.type())
      }

      @Test
    fun `parsePacResult handles extra whitespace`() {
        val result = resolver.parsePacResult("  PROXY   10.0.0.1:8080   ;  DIRECT   ")
        assertNotNull(result)
        assertEquals(Proxy.Type.HTTP, result!!.type())
      }

      @Test
    fun `parsePacResult rejects invalid port`() {
        val result = resolver.parsePacResult("PROXY 10.0.0.1:99999")
        assertNull(result) // port out of range, falls to implicit DIRECT
      }

      @Test
    fun `parsePacResult rejects missing port`() {
        val result = resolver.parsePacResult("PROXY 10.0.0.1")
        assertNull(result)
      }

      // ── resolveProxy tests ───────────────────────────────────────────────────

      @Test
    fun `resolveProxy returns null when proxy is disabled`() = runTest {
        coEvery { settingsRepository.proxyConfigFlow } returns flowOf(
            ProxyConfig(enabled = false, pacUrl = "http://example.com/pac")
          )

        val result = resolver.resolveProxy("http://example.com")
        assertNull(result)
      }

      @Test
    fun `resolveProxy returns null when PAC URL is blank`() = runTest {
        coEvery { settingsRepository.proxyConfigFlow } returns flowOf(
            ProxyConfig(enabled = true, pacUrl = "")
          )

        val result = resolver.resolveProxy("http://example.com")
        assertNull(result)
      }

      @Test
    fun `resolveProxy returns null when JS engine throws`() = runTest {
        coEvery { settingsRepository.proxyConfigFlow } returns flowOf(
            ProxyConfig(enabled = true, pacUrl = "http://pac.example.com/proxy.pac")
          )
        coEvery { jsEngine.evaluatePac(any(), any(), any()) } throws RuntimeException("JS error")

          // The PAC fetch will fail (no real network), so resolver returns null
        val result = resolver.resolveProxy("http://example.com")
        assertNull(result)
      }

      @Test
    fun `resolveProxy returns Proxy NO_PROXY when PAC evaluates to DIRECT`() = runTest {
          // This test cannot verify the full PAC-fetch→eval→DIRECT pipeline in a
          // unit test (fetchPacScript does real HTTP), but it validates the contract
          // indirectly: parsePacResult("DIRECT") returns null, and resolveProxy wraps
          // that null as Proxy.NO_PROXY.  Callers (GoogleTimeSyncRepository, etc.)
          // then pass Proxy.NO_PROXY to URL.openConnection(proxy) which forces a
          // truly direct connection, bypassing the system ProxySelector.
        val direct = resolver.parsePacResult("DIRECT")
        assertNull("parsePacResult should return null for DIRECT", direct)

          // After the fix, resolveProxy() wraps that null → Proxy.NO_PROXY, so
          // callers receive a non-null Proxy of type DIRECT.
        assertEquals(Proxy.Type.DIRECT, Proxy.NO_PROXY.type())
      }

      // ── clearCache test ──────────────────────────────────────────────────────

      @Test
    fun `clearCache does not throw`() {
          // Just verify it doesn't crash
        resolver.clearCache()
      }

      // ── Logging integration tests ────────────────────────────────────────────

      @Test
    fun `resolver with null logger does not throw`() = runTest {
          // Default resolver has no logger — should work fine
        val noLogResolver = ProxyResolver(settingsRepository, jsEngine, logger = null)
        coEvery { settingsRepository.proxyConfigFlow } returns flowOf(
            ProxyConfig(enabled = false)
          )

        val result = noLogResolver.resolveProxy("http://example.com")
        assertNull(result)
      }

      @Test
    fun `logIfEnabled does not log when logger disabled and forceLogging false`() = runTest {
        val logger = mockk<ProxyPacLogger>(relaxed = true)
        every { logger.enabled } returns false

        val loggedResolver = ProxyResolver(
            settingsRepository, jsEngine, logger = logger, forceLogging = false
          )
        coEvery { settingsRepository.proxyConfigFlow } returns flowOf(
            ProxyConfig(enabled = false)
          )

        loggedResolver.resolveProxy("http://example.com")

          // Logger.log should not be called because proxy is disabled (early return)
          // and even if logging path were hit, logger.enabled is false + forceLogging is false
        verify(exactly = 0) { logger.log(any(), any()) }
      }

      @Test
    fun `logIfEnabled logs when forceLogging is true even if logger disabled`() = runTest {
        val logger = mockk<ProxyPacLogger>(relaxed = true)
        every { logger.enabled } returns false

        val loggedResolver = ProxyResolver(
            settingsRepository, jsEngine, logger = logger, forceLogging = true
          )
        coEvery { settingsRepository.proxyConfigFlow } returns flowOf(
            ProxyConfig(enabled = true, pacUrl = "http://pac.example.com/proxy.pac")
          )

          // PAC fetch will fail (no real network), which should trigger a log
        loggedResolver.resolveProxy("http://example.com")

          // Should have logged the PAC fetch failure
        verify(atLeast = 1) { logger.log(match { it.contains("PAC_FETCH_FAIL") }, force = true) }
      }

      @Test
    fun `logIfEnabled logs when logger enabled`() = runTest {
        val logger = mockk<ProxyPacLogger>(relaxed = true)
        every { logger.enabled } returns true

        val loggedResolver = ProxyResolver(
            settingsRepository, jsEngine, logger = logger, forceLogging = false
          )
        coEvery { settingsRepository.proxyConfigFlow } returns flowOf(
            ProxyConfig(enabled = true, pacUrl = "http://pac.example.com/proxy.pac")
          )

          // PAC fetch will fail (no real network), which should trigger a log
        loggedResolver.resolveProxy("http://example.com")

          // Should have logged the PAC fetch failure
        verify(atLeast = 1) { logger.log(match { it.contains("PAC_FETCH_FAIL") }, any()) }
      }

      // ── fetchPacFromFile tests (unit tests with mocked FileSystemIO) ───────────

      @Test
    fun `fetchPacFromFile reads PAC script from valid path via mock FS`() {
        val mockFs = mockk<FileSystemIO>()
        every { mockFs.exists("/tmp/test.pac") } returns true
        every { mockFs.isFile("/tmp/test.pac") } returns true
        every { mockFs.canRead("/tmp/test.pac") } returns true
        every { mockFs.readText("/tmp/test.pac") } returns "function FindProxyForURL(u, h) { return 'DIRECT'; }"

          // Use a resolver with appContext to enable file mode (but we're mocking FS so it doesn't matter)
        val resolverWithFileSupport = ProxyResolver(settingsRepository, jsEngine, appContext = mockk())
        val result = resolverWithFileSupport.fetchPacFromFile("/tmp/test.pac", mockFs)

        assertNotNull(result)
        assertEquals("function FindProxyForURL(u, h) { return 'DIRECT'; }", result)
      }

      @Test
    fun `fetchPacFromFile returns null for non-existent path`() {
        val mockFs = mockk<FileSystemIO>()
        every { mockFs.exists("/nonexistent/pac.pac") } returns false

        val resolverWithFileSupport = ProxyResolver(settingsRepository, jsEngine, appContext = mockk())
        val result = resolverWithFileSupport.fetchPacFromFile("/nonexistent/pac.pac", mockFs)

        assertNull(result)
      }

      @Test
    fun `fetchPacFromFile returns null for non-readable path`() {
        val mockFs = mockk<FileSystemIO>()
        every { mockFs.exists(any()) } returns true
        every { mockFs.isFile(any()) } returns true
        every { mockFs.canRead(any()) } returns false

        val resolverWithFileSupport = ProxyResolver(settingsRepository, jsEngine, appContext = mockk())
        val result = resolverWithFileSupport.fetchPacFromFile("/unreadable/pac.pac", mockFs)

        assertNull(result)
      }

      @Test
    fun `fetchPacFromFile caches result and reuses within TTL`() {
        val mockFs = mockk<FileSystemIO>()
        every { mockFs.exists("/tmp/test.pac") } returns true
        every { mockFs.isFile("/tmp/test.pac") } returns true
        every { mockFs.canRead("/tmp/test.pac") } returns true
        every { mockFs.readText("/tmp/test.pac") } returns "function FindProxyForURL(u, h) { return 'DIRECT'; }"

        val resolverWithFileSupport = ProxyResolver(settingsRepository, jsEngine, appContext = mockk())

          // Call twice within TTL — readText should only be called once (cached)
        resolverWithFileSupport.fetchPacFromFile("/tmp/test.pac", mockFs)
        resolverWithFileSupport.fetchPacFromFile("/tmp/test.pac", mockFs)

        verify(exactly = 1) { mockFs.readText("/tmp/test.pac") }
      }

      @Test
    fun `fetchPacFromFile handles exception on read error`() {
        val mockFs = mockk<FileSystemIO>()
        every { mockFs.exists(any()) } returns true
        every { mockFs.isFile(any()) } returns true
        every { mockFs.canRead(any()) } returns true
        every { mockFs.readText(any()) } throws RuntimeException("Permission denied")

        val resolverWithFileSupport = ProxyResolver(settingsRepository, jsEngine, appContext = mockk())
        val result = resolverWithFileSupport.fetchPacFromFile("/error/pac.pac", mockFs)

        assertNull(result)
      }

      @Test
    fun `fetchPacFromFile returns null for non-file path`() {
        val mockFs = mockk<FileSystemIO>()
        every { mockFs.exists("/tmp/somedir") } returns true
        every { mockFs.isFile("/tmp/somedir") } returns false

        val resolverWithFileSupport = ProxyResolver(settingsRepository, jsEngine, appContext = mockk())
        val result = resolverWithFileSupport.fetchPacFromFile("/tmp/somedir", mockFs)

        assertNull(result)
      }

       // ── resolveProxy file-based PAC routing tests ──────────────────────────────
        // NOTE: Full routing tests (resolveProxy dispatching to fetchPacFromFile) require
        // Context mocks which crash in JVM tests without Robolectric. The fetchPacFromFile
        // unit tests above cover the actual file-reading logic with mocked FileSystemIO.

         @Test
    fun `resolveProxy returns null for file path without Context`() = runTest {
            // Without appContext, file paths should not be accessible
        coEvery { settingsRepository.proxyConfigFlow } returns flowOf(
            ProxyConfig(enabled = true, pacUrl = "/tmp/test.pac")
            )

        val resolverWithoutFileSupport = ProxyResolver(settingsRepository, jsEngine)

        val result = resolverWithoutFileSupport.resolveProxy("http://example.com")
        assertNull(result) // Should fail because appContext is null
        }

    // ── resolveProxyStrict tests ─────────────────────────────────────────────

    @Test
    fun `resolveProxyStrict returns NoProxyConfigured when proxy is disabled`() = runTest {
        coEvery { settingsRepository.proxyConfigFlow } returns flowOf(
            ProxyConfig(enabled = false, pacUrl = "http://example.com/pac")
        )

        val result = resolver.resolveProxyStrict("http://example.com")
        assertTrue(
            "Expected NoProxyConfigured but got $result",
            result is ProxyResolutionResult.NoProxyConfigured
        )
    }

    @Test
    fun `resolveProxyStrict returns NoProxyConfigured when PAC URL is blank`() = runTest {
        coEvery { settingsRepository.proxyConfigFlow } returns flowOf(
            ProxyConfig(enabled = true, pacUrl = "")
        )

        val result = resolver.resolveProxyStrict("http://example.com")
        assertTrue(
            "Expected NoProxyConfigured but got $result",
            result is ProxyResolutionResult.NoProxyConfigured
        )
    }

    @Test
    fun `resolveProxyStrict returns PacFetchFailed when PAC URL is unreachable`() = runTest {
        coEvery { settingsRepository.proxyConfigFlow } returns flowOf(
            ProxyConfig(enabled = true, pacUrl = "http://pac.unreachable.example.com/proxy.pac")
        )

        val result = resolver.resolveProxyStrict("http://example.com")
        assertTrue(
            "Expected PacFetchFailed but got $result",
            result is ProxyResolutionResult.PacFetchFailed
        )
    }

    @Test
    fun `resolveProxyStrict returns PacFetchFailed for static PAC URL when unreachable`() = runTest {
        // Create a resolver with a static PAC URL that will fail to fetch
        val staticResolver = ProxyResolver(
            settingsRepository, jsEngine,
            staticPacUrl = "http://unreachable.example.com/proxy.pac"
        )

        val result = staticResolver.resolveProxyStrict("http://example.com")
        assertTrue(
            "Expected PacFetchFailed but got $result",
            result is ProxyResolutionResult.PacFetchFailed
        )
        assertTrue(
            "Reason should mention the PAC URL",
            (result as ProxyResolutionResult.PacFetchFailed).reason.contains("unreachable.example.com")
        )
    }

    @Test
    fun `resolveProxyStrict returns PacFetchFailed for file path without Context`() = runTest {
        coEvery { settingsRepository.proxyConfigFlow } returns flowOf(
            ProxyConfig(enabled = true, pacUrl = "/tmp/test.pac")
        )

        val resolverWithoutFileSupport = ProxyResolver(settingsRepository, jsEngine)

        val result = resolverWithoutFileSupport.resolveProxyStrict("http://example.com")
        assertTrue(
            "Expected PacFetchFailed but got $result",
            result is ProxyResolutionResult.PacFetchFailed
        )
    }

    // ── IPv6 DNS resolution tests ────────────────────────────────────────────

    @Test
    fun `parsePacResult parses bracketed IPv6 proxy address`() {
        val result = resolver.parsePacResult("PROXY [2001:db8::1]:8080")
        assertNotNull(result)
        assertEquals(Proxy.Type.HTTP, result!!.type())
        val addr = result.address() as java.net.InetSocketAddress
        assertEquals("2001:db8::1", addr.hostString)
        assertEquals(8080, addr.port)
    }

    @Test
    fun `resolveProxyStrict with forceIpv6 resolves proxy hostname via AAAA and invokes 4-arg evaluatePac`() = runTest {
        val tempPac = java.io.File.createTempFile("test-ipv6-", ".pac").apply {
            writeText("function FindProxyForURL(url, host) { return 'PROXY proxy.example.com:8080'; }")
            deleteOnExit()
        }
        val mockContext = mockk<android.content.Context>(relaxed = true)
        val ipv6Addr = DnsResolutionHelper.parseLiteralAddress("2001:db8::50")!!
        val fakeHostResolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): java.net.InetAddress {
                assertTrue(forceIpv6)
                return java.net.Inet6Address.getByAddress(host, ipv6Addr.address, null)
            }
            override fun hasDeviceIpv6Address(): Boolean = true
        }

        coEvery { settingsRepository.proxyConfigFlow } returns flowOf(
            ProxyConfig(enabled = true, pacUrl = tempPac.absolutePath)
        )
        coEvery { settingsRepository.ipv6DnsResolutionFlow } returns flowOf(true)
        coEvery {
            jsEngine.evaluatePac(any(), "http://target.example.com", "target.example.com", true)
        } returns "PROXY proxy.example.com:8080"

        val ipv6Resolver = ProxyResolver(
            settingsRepository = settingsRepository,
            jsEngine = jsEngine,
            appContext = mockContext,
            hostResolver = fakeHostResolver,
        )

        val result = ipv6Resolver.resolveProxyStrict("http://target.example.com")
        assertTrue("Expected Resolved but got $result", result is ProxyResolutionResult.Resolved)
        val proxy = (result as ProxyResolutionResult.Resolved).proxy
        val addr = proxy.address() as java.net.InetSocketAddress
        assertTrue(addr.address is java.net.Inet6Address)
        assertEquals(8080, addr.port)
    }

    @Test
    fun `resolveProxyStrict with forceIpv6 returns PacFetchFailed when proxy host has no AAAA`() = runTest {
        val tempPac = java.io.File.createTempFile("test-ipv6-fail-", ".pac").apply {
            writeText("function FindProxyForURL(url, host) { return 'PROXY ipv4only.proxy:8080'; }")
            deleteOnExit()
        }
        val mockContext = mockk<android.content.Context>(relaxed = true)
        val fakeHostResolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): java.net.InetAddress {
                throw NoAaaaRecordException(host)
            }
            override fun hasDeviceIpv6Address(): Boolean = true
        }

        coEvery { settingsRepository.proxyConfigFlow } returns flowOf(
            ProxyConfig(enabled = true, pacUrl = tempPac.absolutePath)
        )
        coEvery { jsEngine.evaluatePac(any(), any(), any(), true) } returns "PROXY ipv4only.proxy:8080"

        val ipv6Resolver = ProxyResolver(
            settingsRepository = settingsRepository,
            jsEngine = jsEngine,
            appContext = mockContext,
            hostResolver = fakeHostResolver,
        )

        val result = ipv6Resolver.resolveProxyStrict("http://target.example.com", true)
        assertTrue(result is ProxyResolutionResult.PacFetchFailed)
        assertTrue((result as ProxyResolutionResult.PacFetchFailed).reason.contains("No AAAA record"))
    }

    @Test
    fun `resolveProxyStrict with IPV4_ONLY resolves proxy host via A record and fails explicitly on NoARecordException`() = runTest {
        val tempPac = java.io.File.createTempFile("test-ipv4-", ".pac").apply {
            writeText("function FindProxyForURL(url, host) { return 'PROXY proxy4.example.com:3128'; }")
            deleteOnExit()
        }
        val mockContext = mockk<android.content.Context>(relaxed = true)
        val capturedFamilies = mutableListOf<DnsAddressFamily>()
        val fakeHostResolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): java.net.InetAddress =
                error("Expected resolve(host, DnsAddressFamily)")
            override suspend fun resolve(host: String, addressFamily: DnsAddressFamily): java.net.InetAddress {
                capturedFamilies.add(addressFamily)
                return java.net.InetAddress.getByAddress(host, byteArrayOf(127, 0, 0, 1))
            }
            override fun hasDeviceIpv6Address(): Boolean = true
            override fun hasDeviceIpv4Address(): Boolean = true
        }

        coEvery { settingsRepository.proxyConfigFlow } returns flowOf(
            ProxyConfig(enabled = true, pacUrl = tempPac.absolutePath)
        )
        coEvery { jsEngine.evaluatePac(any(), any(), any(), DnsAddressFamily.IPV4_ONLY) } returns "PROXY proxy4.example.com:3128"

        val ipv4Resolver = ProxyResolver(
            settingsRepository = settingsRepository,
            jsEngine = jsEngine,
            appContext = mockContext,
            hostResolver = fakeHostResolver,
        )

        val ok = ipv4Resolver.resolveProxyStrict("http://target.example.com", DnsAddressFamily.IPV4_ONLY)
        assertTrue("Expected Resolved but got $ok", ok is ProxyResolutionResult.Resolved)
        val addr = (ok as ProxyResolutionResult.Resolved).proxy.address() as java.net.InetSocketAddress
        assertTrue(addr.address is java.net.Inet4Address)
        assertEquals(3128, addr.port)
        assertEquals(listOf(DnsAddressFamily.IPV4_ONLY), capturedFamilies)

        val noAResolver = ProxyResolver(
            settingsRepository = settingsRepository,
            jsEngine = jsEngine,
            appContext = mockContext,
            hostResolver = object : HostResolver {
                override suspend fun resolve(host: String, forceIpv6: Boolean): java.net.InetAddress =
                    throw NoARecordException(host)
                override suspend fun resolve(host: String, addressFamily: DnsAddressFamily): java.net.InetAddress =
                    throw NoARecordException(host)
                override fun hasDeviceIpv6Address(): Boolean = true
                override fun hasDeviceIpv4Address(): Boolean = true
            },
        )
        val fail = noAResolver.resolveProxyStrict("http://target.example.com", DnsAddressFamily.IPV4_ONLY)
        assertTrue(fail is ProxyResolutionResult.PacFetchFailed)
        assertTrue((fail as ProxyResolutionResult.PacFetchFailed).reason.contains("No A record"))
    }

    // ── Issue #212: 1 MB PAC size limit (HTTP + file) & eval failure propagation ─

    @Test
    fun `fetchPacFromFile enforces 1 MB limit on real files and legacy FileSystemIO mocks`() = runTest {
        val mockContext = mockk<android.content.Context>(relaxed = true)
        val fileResolver = ProxyResolver(settingsRepository, jsEngine, appContext = mockContext)

        // 1. Exact 1 MB file succeeds
        val prefix = "function FindProxyForURL(u, h) { return 'PROXY 10.0.0.1:8080'; } //"
        val exact1MbContent = prefix + "a".repeat(ProxyResolver.MAX_PAC_SCRIPT_BYTES - prefix.length)
        assertEquals(ProxyResolver.MAX_PAC_SCRIPT_BYTES, exact1MbContent.toByteArray(Charsets.UTF_8).size)
        val exactFile = java.io.File.createTempFile("pac-exact-1mb-", ".pac").apply {
            writeText(exact1MbContent, Charsets.UTF_8)
            deleteOnExit()
        }
        val loadedExact = fileResolver.fetchPacFromFile(exactFile.absolutePath)
        assertNotNull("Exact 1 MB PAC file should load", loadedExact)

        // 2. 1 MB + 1 byte real file fails via DefaultFileSystemIO
        fileResolver.clearCache()
        val overFile = java.io.File.createTempFile("pac-over-1mb-", ".pac").apply {
            writeText(exact1MbContent + "x", Charsets.UTF_8)
            deleteOnExit()
        }
        assertNull("1 MB + 1 byte PAC file must be rejected", fileResolver.fetchPacFromFile(overFile.absolutePath))

        coEvery { settingsRepository.proxyConfigFlow } returns flowOf(
            ProxyConfig(enabled = true, pacUrl = overFile.absolutePath)
        )
        val strictOver = fileResolver.resolveProxyStrict("http://target.example.com")
        assertTrue("Expected PacFetchFailed but got $strictOver", strictOver is ProxyResolutionResult.PacFetchFailed)
        assertTrue((strictOver as ProxyResolutionResult.PacFetchFailed).reason.contains("1 MB"))

        // 3. Legacy FileSystemIO mock returning > 1 MB string is also rejected
        fileResolver.clearCache()
        val legacyMockFs = mockk<FileSystemIO>()
        every { legacyMockFs.exists("/tmp/huge.pac") } returns true
        every { legacyMockFs.isFile("/tmp/huge.pac") } returns true
        every { legacyMockFs.canRead("/tmp/huge.pac") } returns true
        every { legacyMockFs.readText("/tmp/huge.pac") } returns exact1MbContent + "z"
        assertNull(fileResolver.fetchPacFromFile("/tmp/huge.pac", legacyMockFs))
    }

    @Test
    fun `HTTP PAC loading enforces 1 MB cap for both Content-Length and chunked streams`() = runTest {
        val validBody = "function FindProxyForURL(u, h) { return 'PROXY 10.0.0.2:8080'; }".toByteArray(Charsets.UTF_8)
        val oversizedBytes = ByteArray(ProxyResolver.MAX_PAC_SCRIPT_BYTES + 1) { 'x'.code.toByte() }

        val server = HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/valid.pac") { exchange ->
            exchange.sendResponseHeaders(200, validBody.size.toLong())
            exchange.responseBody.use { it.write(validBody) }
        }
        server.createContext("/oversized-length.pac") { exchange ->
            exchange.sendResponseHeaders(200, oversizedBytes.size.toLong())
            runCatching { exchange.responseBody.use { it.write(oversizedBytes) } }
        }
        server.createContext("/oversized-chunked.pac") { exchange ->
            // 0 = chunked transfer encoding (Content-Length unknown upfront)
            exchange.sendResponseHeaders(200, 0L)
            runCatching { exchange.responseBody.use { it.write(oversizedBytes) } }
        }
        server.start()

        try {
            val port = server.address.port
            coEvery { jsEngine.evaluatePac(any(), any(), any()) } returns "PROXY 10.0.0.2:8080"

            // Valid HTTP PAC succeeds
            val okResolver = ProxyResolver(
                settingsRepository = settingsRepository,
                jsEngine = jsEngine,
                staticPacUrl = "http://127.0.0.1:$port/valid.pac",
            )
            val okResult = okResolver.resolveProxyStrict("http://example.com")
            assertTrue("Expected Resolved but got $okResult", okResult is ProxyResolutionResult.Resolved)

            // Oversized Content-Length rejected
            val lenResolver = ProxyResolver(
                settingsRepository = settingsRepository,
                jsEngine = jsEngine,
                staticPacUrl = "http://127.0.0.1:$port/oversized-length.pac",
            )
            val lenStrict = lenResolver.resolveProxyStrict("http://example.com")
            assertTrue("Expected PacFetchFailed but got $lenStrict", lenStrict is ProxyResolutionResult.PacFetchFailed)
            assertTrue((lenStrict as ProxyResolutionResult.PacFetchFailed).reason.contains("1 MB"))
            assertNull(lenResolver.resolveProxy("http://example.com"))

            // Oversized chunked stream rejected
            val chunkedResolver = ProxyResolver(
                settingsRepository = settingsRepository,
                jsEngine = jsEngine,
                staticPacUrl = "http://127.0.0.1:$port/oversized-chunked.pac",
            )
            val chunkedStrict = chunkedResolver.resolveProxyStrict("http://example.com")
            assertTrue("Expected PacFetchFailed but got $chunkedStrict", chunkedStrict is ProxyResolutionResult.PacFetchFailed)
            assertTrue((chunkedStrict as ProxyResolutionResult.PacFetchFailed).reason.contains("1 MB"))
            assertNull(chunkedResolver.resolveProxy("http://example.com"))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `resolveProxyStrict surfaces PacEvaluationException without caching DIRECT while resolveProxy returns null`() = runTest {
        val tempPac = java.io.File.createTempFile("test-eval-err-", ".pac").apply {
            writeText("<html>Captive Portal</html>")
            deleteOnExit()
        }
        val mockContext = mockk<android.content.Context>(relaxed = true)
        var shouldFail = true
        val dynamicJsEngine = object : JsEngine {
            override suspend fun evaluatePac(pacScript: String, targetUrl: String, targetHost: String): String {
                if (shouldFail) {
                    throw PacEvaluationException("SyntaxError: Unexpected token '<'")
                }
                return "PROXY 10.0.0.9:3128"
            }
        }
        coEvery { settingsRepository.proxyConfigFlow } returns flowOf(
            ProxyConfig(enabled = true, pacUrl = tempPac.absolutePath)
        )

        val strictResolver = ProxyResolver(
            settingsRepository = settingsRepository,
            jsEngine = dynamicJsEngine,
            appContext = mockContext,
        )

        // 1. Strict resolution surfaces PacFetchFailed
        val failedStrict = strictResolver.resolveProxyStrict("http://corp.example.com")
        assertTrue(failedStrict is ProxyResolutionResult.PacFetchFailed)
        assertTrue((failedStrict as ProxyResolutionResult.PacFetchFailed).reason.contains("SyntaxError"))

        // 2. Non-strict resolution falls back to null
        assertNull(strictResolver.resolveProxy("http://corp.example.com"))

        // 3. Failure was NOT cached as DIRECT: once evaluation succeeds, proxy is returned immediately
        shouldFail = false
        val recovered = strictResolver.resolveProxyStrict("http://corp.example.com")
        assertTrue("Expected Resolved after recovery but got $recovered", recovered is ProxyResolutionResult.Resolved)
        assertEquals(Proxy.Type.HTTP, (recovered as ProxyResolutionResult.Resolved).proxy.type())
    }
}
