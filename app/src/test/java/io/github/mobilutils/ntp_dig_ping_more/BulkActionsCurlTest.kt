package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BulkActionsCurlTest {

    @Test
    fun `tokenize handles quotes and escaped quotes`() {
        val tokens = BulkCurlCommandParser.tokenize(
            """curl -H "X-Custom: a b" -A 'My Agent/1.0' -H "X-Quote: \"hi\"" https://example.com"""
        )
        assertEquals(
            listOf(
                "curl",
                "-H", "X-Custom: a b",
                "-A", "My Agent/1.0",
                "-H", "X-Quote: \"hi\"",
                "https://example.com",
            ),
            tokens,
        )
    }

    @Test
    fun `parse supports combined short flags and fails fast on unsupported flags`() {
        val ok = BulkCurlCommandParser.parse("curl -vikL --compressed --ipv6 -m 12 -X HEAD https://example.com/p")
        assertTrue(ok is BulkCurlParseResult.Success)
        val req = (ok as BulkCurlParseResult.Success).request
        assertTrue(req.https)
        assertTrue(req.verbose)
        assertTrue(req.include)
        assertTrue(req.insecure)
        assertTrue(req.followRedirects)
        assertTrue(req.compressed)
        assertTrue(req.forceIpv6)
        assertEquals(12, req.maxTimeSec)
        assertEquals("HEAD", req.method)
        assertEquals("/p", req.path)

        val ipv4Parsed = BulkCurlCommandParser.parse("curl --ipv4 example.com") as BulkCurlParseResult.Success
        assertTrue(ipv4Parsed.request.forceIpv4)
        assertTrue(ipv4Parsed.request.strictIpv4Flag)
        assertFalse(ipv4Parsed.request.forceIpv6)

        listOf(
            "curl -4 example.com",
            "curl --ipv4 --ipv6 example.com",
            "curl -d body example.com",
            "curl -u user:pass example.com",
            "curl -x http://proxy:8080 example.com",
            "curl --unknown example.com",
        ).forEach { badCmd ->
            val bad = BulkCurlCommandParser.parse(badCmd)
            assertTrue("Expected error for: $badCmd", bad is BulkCurlParseResult.Error)
        }
    }

    @Test
    fun `parse enforces the four scheme rules`() {
        // 1. Bare host, no --secure -> http
        val r1 = BulkCurlCommandParser.parse("curl example.com") as BulkCurlParseResult.Success
        assertFalse(r1.request.https)
        assertNull(r1.secureConflictWarning)

        // 2. Bare host + --secure -> https
        val r2 = BulkCurlCommandParser.parse("curl --secure example.com") as BulkCurlParseResult.Success
        assertTrue(r2.request.https)
        assertNull(r2.secureConflictWarning)

        // 3. Explicit https:// -> https
        val r3 = BulkCurlCommandParser.parse("curl https://example.com") as BulkCurlParseResult.Success
        assertTrue(r3.request.https)
        assertNull(r3.secureConflictWarning)

        // 4. Explicit http:// + --secure -> http wins + warning
        val r4 = BulkCurlCommandParser.parse("curl --secure http://example.com") as BulkCurlParseResult.Success
        assertFalse(r4.request.https)
        assertNotNull(r4.secureConflictWarning)
    }

    @Test
    fun `extractCommandTimeout unifies -m for curl and -t for other commands`() {
        assertEquals(12_000L, BulkConfigParser.extractCommandTimeout("curl -m 12 https://example.com"))
        assertEquals(20_000L, BulkConfigParser.extractCommandTimeout("curl --max-time 20 example.com"))
        assertEquals(7_000L, BulkConfigParser.extractCommandTimeout("ping -c 4 -t 7 google.com"))
        assertEquals(13_500L, BulkConfigParser.outerTimeoutWithGrace("curl -m 12 https://example.com", 12_000L))
        assertEquals(7_000L, BulkConfigParser.outerTimeoutWithGrace("ping -c 4 -t 7 google.com", 7_000L))
    }

    @Test
    fun `formatLinesForBulk truncates body at 2 KB`() {
        val longBody = "X".repeat(4000)
        val result = CurlResult(
            lines = listOf(
                CurlLine(CurlLineKind.RESP, "< HTTP/1.1 200 OK"),
                CurlLine(CurlLineKind.BODY, longBody),
            ),
            httpStatus = 200,
            curlExitCode = 0,
        )
        val formatted = BulkCurlCommandParser.formatLinesForBulk(result)
        assertTrue(formatted.first().contains("HTTP/1.1 200 OK"))
        assertTrue(formatted.last().contains("body truncated at 2 KB"))
        assertTrue(formatted.sumOf { it.length } < 2200)
    }

    @Test
    fun `executeSingleCommand maps Success, Warning, and Error correctly`() = runTest {
        val context = mockk<Context>(relaxed = true) {
            every { packageName } returns "io.github.mobilutils.ntp_dig_ping_more"
        }
        val hostResolver = mockk<HostResolver> {
            every { hasDeviceIpv6Address() } returns true
        }
        val curlRepo = mockk<CurlRepository>()
        val repo = BulkActionsRepository(
            context = context,
            hostResolver = hostResolver,
            curlRepo = curlRepo,
        )

        // HTTP 200 -> Success
        coEvery { curlRepo.execute(any()) } returns CurlResult(
            lines = listOf(CurlLine(CurlLineKind.BODY, "ok")),
            httpStatus = 200,
            curlExitCode = 0,
            proxyUsed = true,
            durationMs = 20L,
        )
        val res200 = repo.executeSingleCommand("c1", "curl --ipv6 https://example.com")
        assertTrue(res200 is BulkCommandSuccess)
        assertTrue(res200.isProxyfied)
        assertTrue(res200.isIpv6)

        // HTTP 404 -> Warning
        coEvery { curlRepo.execute(any()) } returns CurlResult(
            lines = listOf(CurlLine(CurlLineKind.BODY, "not found")),
            httpStatus = 404,
            curlExitCode = 0,
        )
        assertTrue(repo.executeSingleCommand("c2", "curl https://example.com") is BulkCommandWarning)

        // HTTP 200 with -k tlsBypassedWarning -> Warning
        coEvery { curlRepo.execute(any()) } returns CurlResult(
            lines = listOf(CurlLine(CurlLineKind.BODY, "ok")),
            httpStatus = 200,
            curlExitCode = 0,
            tlsBypassedWarning = true,
        )
        assertTrue(repo.executeSingleCommand("c3", "curl -k https://badssl.com") is BulkCommandWarning)

        // HTTP 200 with --secure + http:// conflict -> Warning
        coEvery { curlRepo.execute(any()) } returns CurlResult(
            lines = listOf(CurlLine(CurlLineKind.BODY, "ok")),
            httpStatus = 200,
            curlExitCode = 0,
        )
        assertTrue(repo.executeSingleCommand("c4", "curl --secure http://example.com") is BulkCommandWarning)

        // Unsupported flag -> Error (without calling CurlRepository)
        assertTrue(repo.executeSingleCommand("c5", "curl -4 example.com") is BulkCommandError)

        // curlExitCode != 0 -> Error
        coEvery { curlRepo.execute(any()) } returns CurlResult(
            lines = listOf(CurlLine(CurlLineKind.ERROR, "curl: (6) Could not resolve host: missing.invalid")),
            curlExitCode = 6,
        )
        assertTrue(repo.executeSingleCommand("c6", "curl missing.invalid") is BulkCommandError)
    }

    @Test
    fun `parse supports repeatable --resolve flags and extracts -m alongside --resolve`() {
        val ok = BulkCurlCommandParser.parse(
            "curl --resolve example.com:443:192.168.1.100 --resolve=*:80:2001:db8::1 -m 15 --ipv6 https://example.com/test"
        )
        assertTrue(ok is BulkCurlParseResult.Success)
        val req = (ok as BulkCurlParseResult.Success).request
        assertTrue(req.strictIpv6Flag)
        assertEquals(15, req.maxTimeSec)
        assertEquals(
            listOf(
                CurlResolveRule("example.com", 443, listOf("192.168.1.100")),
                CurlResolveRule("*", 80, listOf("2001:db8::1")),
            ),
            req.resolveRules,
        )
        assertEquals(
            15_000L,
            BulkConfigParser.extractCommandTimeout("curl --resolve example.com:443:192.168.1.100 -m 15 https://example.com"),
        )

        listOf(
            "curl --resolve",
            "curl --resolve example.com:443:not-an-ip https://example.com",
            "curl --resolve=example.com:99999:127.0.0.1 https://example.com",
        ).forEach { bad ->
            assertTrue("Expected error for $bad", BulkCurlCommandParser.parse(bad) is BulkCurlParseResult.Error)
        }
    }

    @Test
    fun `executeSingleCommand propagates --ipv4 and stamps isForcedIpv4 only for FQDNs`() = runTest {
        val curlRepo = mockk<CurlRepository>()
        coEvery { curlRepo.execute(any()) } answers {
            val req = firstArg<CurlRequest>()
            val forcedV4 = DnsResolutionHelper.isEffectiveForcedIpv4(req.host, req.effectiveDnsFamily)
            CurlResult(
                lines = listOf(CurlLine(CurlLineKind.BODY, "ok")),
                httpStatus = 200,
                curlExitCode = 0,
                isForcedIpv4 = forcedV4,
            )
        }
        val resolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean) = java.net.InetAddress.getLoopbackAddress()
            override fun hasDeviceIpv6Address(): Boolean = true
            override fun hasDeviceIpv4Address(): Boolean = true
        }
        val repo = BulkActionsRepository(mockk(relaxed = true), hostResolver = resolver, curlRepo = curlRepo)

        val fqdnRes = repo.executeSingleCommand("v4_fqdn", "curl --ipv4 https://example.com")
        assertTrue(fqdnRes is BulkCommandSuccess)
        assertTrue(fqdnRes.isForcedIpv4)
        assertFalse(fqdnRes.isIpv6)

        val litRes = repo.executeSingleCommand("v4_lit", "curl --ipv4 http://127.0.0.1")
        assertTrue(litRes is BulkCommandSuccess)
        assertFalse(litRes.isForcedIpv4)

        val conflictRes = repo.executeSingleCommand("conflict", "curl --ipv4 --ipv6 https://example.com")
        assertTrue(conflictRes is BulkCommandError)
    }

    @Test
    fun `parser supports --dns-server flag and extractMaxTimeMs skips its argument`() {
        val parsed1 = BulkCurlCommandParser.parse("curl --dns-server 1.0.0.1:5353 -m 9 https://example.com")
            as BulkCurlParseResult.Success
        assertEquals("1.0.0.1:5353", parsed1.request.dnsServer)
        assertEquals(9, parsed1.request.maxTimeSec)
        assertEquals(9_000L, BulkCurlCommandParser.extractMaxTimeMs("curl --dns-server 1.0.0.1:5353 -m 9 https://example.com"))

        val parsed2 = BulkCurlCommandParser.parse("curl --dns-server=[2001:4860:4860::8888]:5353 https://example.com")
            as BulkCurlParseResult.Success
        assertEquals("[2001:4860:4860::8888]:5353", parsed2.request.dnsServer)

        assertTrue(BulkCurlCommandParser.parse("curl --dns-server dns.google https://example.com") is BulkCurlParseResult.Error)
        assertTrue(BulkCurlCommandParser.parse("curl --dns-server 1.0.0.1 --dns-server 8.8.8.8 https://example.com") is BulkCurlParseResult.Error)
    }

    @Test
    fun `rejects CRLF and invalid RFC 9110 tokens in method and header names and strips controls in header values`() {
        assertTrue(BulkCurlCommandParser.parse("curl -X \"GET / HTTP/1.1\" https://example.com") is BulkCurlParseResult.Error)
        assertTrue(BulkCurlCommandParser.parse("curl -X \"GET\r\nEvil\" https://example.com") is BulkCurlParseResult.Error)
        assertTrue(BulkCurlCommandParser.parse("curl --request=\"POST;bad\" https://example.com") is BulkCurlParseResult.Error)
        assertTrue(BulkCurlCommandParser.parse("curl -H \"Bad Header: value\" https://example.com") is BulkCurlParseResult.Error)
        assertTrue(BulkCurlCommandParser.parse("curl -H \"X-Evil\r\n: value\" https://example.com") is BulkCurlParseResult.Error)
        assertTrue(BulkCurlCommandParser.parse("curl --header=\"Bad(Name): value\" https://example.com") is BulkCurlParseResult.Error)

        val ok = BulkCurlCommandParser.parse("curl -H \"X-Test: val\r\n\u0000\u007F\tend\" https://example.com")
            as BulkCurlParseResult.Success
        assertEquals(listOf("X-Test" to "val\tend"), ok.request.headers)
    }
}
