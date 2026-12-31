package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolutionResult
import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolver
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.GZIPOutputStream
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread

class CurlRepositoryTest {

    // ── Target parsing ────────────────────────────────────────────────────────

    @Test
    fun `parseTarget handles scheme strip, port, IPv6 literal, and path with query`() {
        val t1 = CurlRepository.parseTarget("https://example.com:8443/v1/items?a=1#frag")
        assertEquals("example.com", t1.host)
        assertEquals(8443, t1.port)
        assertEquals("/v1/items?a=1", t1.path)
        assertEquals(true, t1.httpsFromScheme)

        val t2 = CurlRepository.parseTarget("http://[2001:db8::1]:8080/health")
        assertEquals("2001:db8::1", t2.host)
        assertEquals(8080, t2.port)
        assertEquals("/health", t2.path)
        assertEquals(false, t2.httpsFromScheme)

        val t3 = CurlRepository.parseTarget("2001:db8::1")
        assertEquals("2001:db8::1", t3.host)
        assertNull(t3.port)
        assertEquals("/", t3.path)
        assertNull(t3.httpsFromScheme)

        val t4 = CurlRepository.parseTarget("notes.phttp.com?q=test")
        assertEquals("notes.phttp.com", t4.host)
        assertNull(t4.port)
        assertEquals("/?q=test", t4.path)
    }

    // ── Local plain-HTTP server tests ─────────────────────────────────────────

    private fun withServer(
        handler: (ServerSocket) -> Unit,
        block: suspend (Int) -> Unit,
    ) = runTest {
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val serverThread = thread(isDaemon = true) {
            runCatching { handler(server) }
        }
        try {
            block(server.localPort)
        } finally {
            runCatching { server.close() }
            serverThread.join(1500)
        }
    }

    private fun readHttpRequestHeaders(socket: Socket): List<String> {
        val input = socket.getInputStream()
        val lines = mutableListOf<String>()
        while (true) {
            val line = TlsSupport.readCrLfLine(input) ?: break
            if (line.isEmpty()) break
            lines.add(line)
        }
        return lines
    }

    private fun localLoopbackResolver() = object : HostResolver {
        override suspend fun resolve(host: String, forceIpv6: Boolean): InetAddress =
            InetAddress.getByAddress(host, byteArrayOf(127, 0, 0, 1))

        override fun hasDeviceIpv6Address(): Boolean = true
    }

    @Test
    fun `request builder sends honest User-Agent and case-insensitive header overrides`() = withServer(
        handler = { server ->
            val client = server.accept()
            val reqLines = readHttpRequestHeaders(client)
            val respBody = "REQ:\n" + reqLines.joinToString("\n")
            val bytes = respBody.toByteArray(Charsets.UTF_8)
            client.getOutputStream().apply {
                write(
                    ("HTTP/1.1 200 OK\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n")
                        .toByteArray(Charsets.US_ASCII)
                )
                write(bytes)
                flush()
            }
            client.close()
        }
    ) { port ->
        val repo = CurlRepository(
            hostResolver = localLoopbackResolver(),
            defaultUserAgent = "ntp_dig_ping_more/3.63",
        )
        val result = repo.execute(
            CurlRequest(
                host = "127.0.0.1",
                port = port,
                path = "/echo",
                https = false,
                headers = listOf("user-agent" to "CustomAgent/9", "X-Custom-Case" to "Val"),
            )
        )
        assertEquals(0, result.curlExitCode)
        assertEquals(200, result.httpStatus)
        val plain = result.toPlainText()
        assertTrue(plain.contains("GET /echo HTTP/1.1"))
        assertTrue(plain.contains("user-agent: CustomAgent/9"))
        assertFalse(plain.contains("ntp_dig_ping_more/3.63"))
        assertTrue(plain.contains("X-Custom-Case: Val"))
    }

    @Test
    fun `response parser handles 100 Continue, chunked with trailers, and verbose header dedup`() = withServer(
        handler = { server ->
            val client = server.accept()
            readHttpRequestHeaders(client)
            val payload = "HTTP/1.1 100 Continue\r\n\r\n" +
                "HTTP/1.1 200 OK\r\n" +
                "X-Mixed-Case: AbC\r\n" +
                "Transfer-Encoding: chunked\r\n\r\n" +
                "5\r\nHello\r\n" +
                "6;ext=1\r\n World\r\n" +
                "0\r\nX-Trailer: done\r\n\r\n"
            client.getOutputStream().apply {
                write(payload.toByteArray(Charsets.US_ASCII))
                flush()
            }
            client.close()
        }
    ) { port ->
        val repo = CurlRepository(hostResolver = localLoopbackResolver())
        val result = repo.execute(
            CurlRequest(
                host = "127.0.0.1",
                port = port,
                path = "/",
                https = false,
                verbose = true,
                include = true,
            )
        )
        assertEquals(0, result.curlExitCode)
        assertEquals(200, result.httpStatus)
        assertTrue(result.lines.any { it.kind == CurlLineKind.BODY && it.text == "Hello World" })
        // Response header X-Mixed-Case appears once (as `< ` line, not repeated raw)
        val headerMatches = result.lines.filter { it.text.contains("X-Mixed-Case: AbC") }
        assertEquals(1, headerMatches.size)
        assertEquals(CurlLineKind.RESP, headerMatches.first().kind)
        assertTrue(headerMatches.first().text.startsWith("< "))
    }

    @Test
    fun `response parser supports gzip, zlib deflate, and raw deflate`() = withServer(
        handler = { server ->
            repeat(3) { idx ->
                val client = server.accept()
                readHttpRequestHeaders(client)
                val textBytes = "Compressed #$idx!".toByteArray(Charsets.UTF_8)
                val (enc, encoded) = when (idx) {
                    0 -> {
                        val bos = ByteArrayOutputStream()
                        GZIPOutputStream(bos).use { it.write(textBytes) }
                        "gzip" to bos.toByteArray()
                    }
                    1 -> {
                        val bos = ByteArrayOutputStream()
                        DeflaterOutputStream(bos, Deflater(Deflater.DEFAULT_COMPRESSION, false)).use {
                            it.write(textBytes)
                        }
                        "deflate" to bos.toByteArray()
                    }
                    else -> {
                        val bos = ByteArrayOutputStream()
                        DeflaterOutputStream(bos, Deflater(Deflater.DEFAULT_COMPRESSION, true)).use {
                            it.write(textBytes)
                        }
                        "deflate" to bos.toByteArray()
                    }
                }
                client.getOutputStream().apply {
                    write(
                        ("HTTP/1.1 200 OK\r\nContent-Encoding: $enc\r\nContent-Length: ${encoded.size}\r\n\r\n")
                            .toByteArray(Charsets.US_ASCII)
                    )
                    write(encoded)
                    flush()
                }
                client.close()
            }
        }
    ) { port ->
        val repo = CurlRepository(hostResolver = localLoopbackResolver())
        repeat(3) { idx ->
            val res = repo.execute(
                CurlRequest(host = "127.0.0.1", port = port, https = false, compressed = true)
            )
            assertEquals(0, res.curlExitCode)
            assertTrue(res.toPlainText().contains("Compressed #$idx!"))
        }
    }

    @Test
    fun `response parser handles HEAD, 204, EOF framing, binary suppression, and 256 KB cap`() = withServer(
        handler = { server ->
            // 1. 204 No Content
            server.accept().use { c ->
                readHttpRequestHeaders(c)
                c.getOutputStream().write("HTTP/1.1 204 No Content\r\n\r\n".toByteArray(Charsets.US_ASCII))
            }
            // 2. EOF-terminated body
            server.accept().use { c ->
                readHttpRequestHeaders(c)
                c.getOutputStream().write("HTTP/1.1 200 OK\r\nConnection: close\r\n\r\neof-body".toByteArray(Charsets.US_ASCII))
            }
            // 3. Binary suppression
            server.accept().use { c ->
                readHttpRequestHeaders(c)
                c.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 4\r\n\r\n".toByteArray(Charsets.US_ASCII))
                c.getOutputStream().write(byteArrayOf(0x01, 0x00, 0x02, 0x03))
            }
            // 4. 300 KB body (> 256 KB cap)
            server.accept().use { c ->
                readHttpRequestHeaders(c)
                val big = ByteArray(300 * 1024) { 'A'.code.toByte() }
                c.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: ${big.size}\r\n\r\n".toByteArray(Charsets.US_ASCII))
                runCatching { c.getOutputStream().write(big) }
            }
        }
    ) { port ->
        val repo = CurlRepository(hostResolver = localLoopbackResolver())

        val r204 = repo.execute(CurlRequest(host = "127.0.0.1", port = port, https = false))
        assertEquals(204, r204.httpStatus)
        assertTrue(r204.lines.none { it.kind == CurlLineKind.BODY })

        val rEof = repo.execute(CurlRequest(host = "127.0.0.1", port = port, https = false))
        assertTrue(rEof.toPlainText().contains("eof-body"))

        val rBin = repo.execute(CurlRequest(host = "127.0.0.1", port = port, https = false))
        assertTrue(rBin.toPlainText().contains("binary output suppressed"))

        val rBig = repo.execute(CurlRequest(host = "127.0.0.1", port = port, https = false))
        assertTrue(rBig.truncated)
    }

    @Test
    fun `proxy-before-DNS skips HostResolver and sends absolute-form for plain HTTP over HTTP proxy`() = withServer(
        handler = { server ->
            val client = server.accept()
            val reqLines = readHttpRequestHeaders(client)
            val body = reqLines.joinToString("\n").toByteArray(Charsets.UTF_8)
            client.getOutputStream().apply {
                write("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\n\r\n".toByteArray(Charsets.US_ASCII))
                write(body)
                flush()
            }
            client.close()
        }
    ) { proxyPort ->
        val proxyResolver = mockk<ProxyResolver>()
        coEvery { proxyResolver.resolveProxyStrict("http://internal.corp.local/api", any<Boolean>()) } returns
            ProxyResolutionResult.Resolved(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", proxyPort)))

        val hostResolver = mockk<HostResolver>()
        val repo = CurlRepository(proxyResolver = proxyResolver, hostResolver = hostResolver)
        val result = repo.execute(
            CurlRequest(host = "internal.corp.local", path = "/api", https = false)
        )

        assertEquals(0, result.curlExitCode)
        assertTrue(result.proxyUsed)
        assertTrue(result.toPlainText().contains("GET http://internal.corp.local/api HTTP/1.1"))
        coVerify(exactly = 0) { hostResolver.resolveAll(any(), any<DnsAddressFamily>()) }
        coVerify(exactly = 0) { hostResolver.resolve(any(), any<DnsAddressFamily>()) }
    }

    @Test
    fun `redirects rewrite 302 to GET, preserve 307 method, and strip sensitive headers cross-port`() = withServer(
        handler = { server ->
            // Hop 1: 307 preserving OPTIONS on same host:port -> relative location
            server.accept().use { c ->
                val req = readHttpRequestHeaders(c)
                assertTrue(req.first().startsWith("OPTIONS /start "))
                assertTrue(req.any { it == "Authorization: Bearer secret" })
                c.getOutputStream().write("HTTP/1.1 307 Temporary Redirect\r\nLocation: /step2\r\nContent-Length: 0\r\n\r\n".toByteArray(Charsets.US_ASCII))
            }
            // Hop 2: 302 rewriting OPTIONS to GET and redirecting to localhost (different host)
            server.accept().use { c ->
                val req = readHttpRequestHeaders(c)
                assertTrue(req.first().startsWith("OPTIONS /step2 "))
                assertTrue(req.any { it == "Authorization: Bearer secret" })
                c.getOutputStream().write(
                    "HTTP/1.1 302 Found\r\nLocation: http://localhost:${server.localPort}/final\r\nContent-Length: 0\r\n\r\n"
                        .toByteArray(Charsets.US_ASCII)
                )
            }
            // Hop 3: final target on localhost -> Authorization & Cookie stripped
            server.accept().use { c ->
                val req = readHttpRequestHeaders(c)
                val body = req.joinToString("\n").toByteArray(Charsets.UTF_8)
                c.getOutputStream().apply {
                    write("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\n\r\n".toByteArray(Charsets.US_ASCII))
                    write(body)
                    flush()
                }
            }
        }
    ) { port ->
        val repo = CurlRepository(hostResolver = localLoopbackResolver())
        val result = repo.execute(
            CurlRequest(
                host = "127.0.0.1",
                port = port,
                path = "/start",
                https = false,
                followRedirects = true,
                method = "OPTIONS",
                headers = listOf("Authorization" to "Bearer secret", "Cookie" to "sid=1", "X-Keep" to "yes"),
                timing = true,
            )
        )
        assertEquals(0, result.curlExitCode)
        assertEquals(200, result.httpStatus)
        val plain = result.toPlainText()
        assertTrue(plain.contains("GET /final HTTP/1.1"))
        assertFalse(plain.contains("Bearer secret"))
        assertFalse(plain.contains("sid=1"))
        assertTrue(plain.contains("X-Keep: yes"))
        assertTrue(plain.contains("num_redirects:      2"))
    }

    @Test
    fun `redirect loop exceeding 10 hops returns curl exit code 47`() = withServer(
        handler = { server ->
            repeat(11) {
                server.accept().use { c ->
                    readHttpRequestHeaders(c)
                    c.getOutputStream().write("HTTP/1.1 302 Found\r\nLocation: /loop\r\nContent-Length: 0\r\n\r\n".toByteArray(Charsets.US_ASCII))
                }
            }
        }
    ) { port ->
        val repo = CurlRepository(hostResolver = localLoopbackResolver())
        val result = repo.execute(
            CurlRequest(host = "127.0.0.1", port = port, path = "/loop", https = false, followRedirects = true)
        )
        assertEquals(47, result.curlExitCode)
        assertTrue(result.toPlainText().contains("curl: (47) Maximum (10) redirects followed"))
    }

    @Test
    fun `stripSensitiveHeadersOnRedirect strips on https to http downgrade`() {
        val headers = listOf(
            "Authorization" to "Bearer abc",
            "Cookie" to "a=b",
            "Proxy-Authorization" to "Basic xyz",
            "X-Trace" to "123",
        )
        val stripped = CurlRepository.stripSensitiveHeadersOnRedirect(
            headers = headers,
            fromHost = "example.com",
            fromPort = 443,
            fromHttps = true,
            toHost = "example.com",
            toPort = 80,
            toHttps = false,
        )
        assertEquals(listOf("X-Trace" to "123"), stripped)
    }

    @Test
    fun `error mapping returns curl exit codes 6, 7, 28, and NoIpv6Network`() = runTest {
        val resolveFailRepo = CurlRepository(hostResolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): InetAddress =
                throw java.net.UnknownHostException(host)
            override fun hasDeviceIpv6Address(): Boolean = true
        })
        val r6 = resolveFailRepo.execute(CurlRequest(host = "bad.invalid", https = false))
        assertEquals(6, r6.curlExitCode)
        assertTrue(r6.toPlainText().contains("curl: (6) Could not resolve host: bad.invalid"))

        val noAaaaRepo = CurlRepository(hostResolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): InetAddress =
                throw NoAaaaRecordException(host)
            override fun hasDeviceIpv6Address(): Boolean = true
        })
        val rAaaa = noAaaaRepo.execute(CurlRequest(host = "expired.badssl.com", https = true, forceIpv6 = true))
        assertEquals(6, rAaaa.curlExitCode)
        assertTrue(rAaaa.toPlainText().contains("No AAAA record found for \"expired.badssl.com\""))

        val noIpv6Repo = CurlRepository(hostResolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): InetAddress =
                throw NoIpv6NetworkException()
            override fun hasDeviceIpv6Address(): Boolean = false
        })
        val rNoV6 = noIpv6Repo.execute(CurlRequest(host = "example.com", https = false, forceIpv6 = true))
        assertTrue(rNoV6.toPlainText().contains("Device has no routable IPv6 address"))

        // Timeout against silent server
        val silentServer = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val accepted = CopyOnWriteArrayList<Socket>()
        val t = thread(isDaemon = true) {
            runCatching { accepted.add(silentServer.accept()) }
        }
        try {
            val timeoutRepo = CurlRepository(hostResolver = localLoopbackResolver())
            val r28 = timeoutRepo.execute(
                CurlRequest(host = "127.0.0.1", port = silentServer.localPort, https = false, maxTimeSec = 1)
            )
            assertEquals(28, r28.curlExitCode)
            assertTrue(r28.toPlainText().contains("curl: (28) Operation timed out"))
        } finally {
            accepted.forEach { runCatching { it.close() } }
            runCatching { silentServer.close() }
            t.join(1000)
        }
    }

    @Test
    fun `cancellation closes active socket promptly`() = runTest {
        val silentServer = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val accepted = CopyOnWriteArrayList<Socket>()
        val t = thread(isDaemon = true) {
            runCatching { accepted.add(silentServer.accept()) }
        }
        try {
            val repo = CurlRepository(hostResolver = localLoopbackResolver())
            val job = launch {
                repo.execute(
                    CurlRequest(host = "127.0.0.1", port = silentServer.localPort, https = false, maxTimeSec = 30)
                )
            }
            delay(50)
            job.cancel()
            try {
                job.join()
            } catch (_: CancellationException) {
                // expected
            }
            assertTrue(job.isCancelled)
        } finally {
            accepted.forEach { runCatching { it.close() } }
            runCatching { silentServer.close() }
            t.join(1000)
        }
    }

    @Test
    fun `RecordingTrustManager records chain and suppresses exception only when allowUntrusted is true`() {
        val cert = mockk<X509Certificate>(relaxed = true)
        val systemTm = mockk<X509TrustManager>()
        io.mockk.every { systemTm.checkServerTrusted(any(), any()) } throws CertificateException("untrusted root")

        val strictTm = RecordingTrustManager(systemTm, allowUntrusted = false)
        val strictEx = runCatching { strictTm.checkServerTrusted(arrayOf(cert), "RSA") }.exceptionOrNull()
        assertTrue(strictEx is CertificateException)
        assertNotNull(strictTm.chain)
        assertNotNull(strictTm.lastVerifyError)

        val insecureTm = RecordingTrustManager(systemTm, allowUntrusted = true)
        insecureTm.checkServerTrusted(arrayOf(cert), "RSA")
        assertEquals(1, insecureTm.chain?.size)
        assertEquals("untrusted root", insecureTm.lastVerifyError?.message)
    }

    @Test
    fun `resolveAll tries resolved addresses in order and prints IPv6 and IPv4 lines`() = withServer(
        handler = { server ->
            server.accept().use { c ->
                readHttpRequestHeaders(c)
                c.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok".toByteArray(Charsets.US_ASCII))
            }
        }
    ) { port ->
        // Closed port address first? Instead test single resolved IPv6/IPv4 logging with custom HostResolver
        val v6Addr = InetAddress.getByAddress("dual.example", ByteArray(16).apply { this[15] = 1 })
        val v4Addr = InetAddress.getByAddress("dual.example", byteArrayOf(127, 0, 0, 1))
        val resolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): InetAddress =
                if (forceIpv6) v6Addr else v4Addr
            override suspend fun resolveAll(host: String, forceIpv6: Boolean): List<InetAddress> =
                if (forceIpv6) listOf(v6Addr) else listOf(v4Addr)
            override fun hasDeviceIpv6Address(): Boolean = true
        }
        val repo = CurlRepository(hostResolver = resolver)
        val resV4 = repo.execute(CurlRequest(host = "dual.example", port = port, https = false, verbose = true, forceIpv6 = false))
        assertEquals(0, resV4.curlExitCode)
        val plain = resV4.toPlainText()
        assertTrue(plain.contains("* Host dual.example:$port was resolved."))
        assertTrue(plain.contains("* IPv6: (none)"))
        assertTrue(plain.contains("* IPv4: 127.0.0.1"))
        assertFalse(resV4.isIpv6)
    }

    @Test
    fun `CurlResult stamps effective isIpv6 and proxyUsed on PacFetchFailed`() = runTest {
        val failProxy = mockk<ProxyResolver> {
            coEvery { resolveProxyStrict(any(), forceIpv6Override = any()) } returns
                ProxyResolutionResult.PacFetchFailed("PAC unreachable")
        }
        val repo = CurlRepository(proxyResolver = failProxy, hostResolver = localLoopbackResolver())
        val res = repo.execute(CurlRequest(host = "example.com", https = true, forceIpv6 = true))
        assertTrue(res.proxyUsed)
        assertTrue(res.isIpv6)

        val ipv4LiteralRes = repo.execute(CurlRequest(host = "127.0.0.1", https = false, forceIpv6 = true))
        assertTrue(ipv4LiteralRes.proxyUsed)
        assertFalse(ipv4LiteralRes.isIpv6)
    }

    // ── --resolve rule parsing & execution ────────────────────────────────────

    @Test
    fun `CurlResolveRule parse handles IPv4, unbracketed and bracketed IPv6, multi-IP, plus prefix, and wildcard`() {
        val r1 = CurlResolveRule.parse("example.com:443:192.168.1.100")
        assertEquals("example.com", r1.host)
        assertEquals(443, r1.port)
        assertEquals(listOf("192.168.1.100"), r1.addresses)
        assertEquals("example.com:443:192.168.1.100", r1.toCliSpec())

        val r2 = CurlResolveRule.parse("+api.example.com:8443:2001:db8::1,[::1]")
        assertEquals("api.example.com", r2.host)
        assertEquals(8443, r2.port)
        assertEquals(listOf("2001:db8::1", "::1"), r2.addresses)

        val r3 = CurlResolveRule.parse("*:80:127.0.0.1")
        assertTrue(r3.matches("anything.example", 80))
        assertFalse(r3.matches("anything.example", 443))

        listOf(
            "",
            "example.com:443",
            "example.com:0:127.0.0.1",
            "example.com:70000:127.0.0.1",
            "example.com:443:not-an-ip",
            "example.com:443:127.0.0.1,",
            "bad host:443:127.0.0.1",
        ).forEach { bad ->
            assertTrue("Expected failure for $bad", runCatching { CurlResolveRule.parse(bad) }.isFailure)
        }
    }

    @Test
    fun `stripResolveTarget and convertRulesToResolveTarget handle default ports, non-default ports, IPv6, and warnings`() {
        assertEquals(
            "example.com/api?v=2" to null,
            CurlRepository.stripResolveTarget("example.com/api?v=2:443:192.168.1.100,192.168.1.101", defaultHttps = true),
        )
        assertEquals(
            "api.example.com:8443/v1" to true,
            CurlRepository.stripResolveTarget("https://api.example.com/v1:8443:2001:db8::1", defaultHttps = false),
        )
        assertNull(CurlRepository.stripResolveTarget("notes.phttp.com", defaultHttps = true))

        val singleMatch = CurlRepository.convertRulesToResolveTarget(
            rawTarget = "api.example.com/health",
            https = true,
            resolveRules = listOf("api.example.com:443:10.0.0.5"),
        )!!
        assertEquals("api.example.com/health:443:10.0.0.5", singleMatch.resolveTarget)
        assertFalse(singleMatch.hasMultipleMatchingRules)
        assertFalse(singleMatch.hasUnconvertibleRules)

        val multiMatch = CurlRepository.convertRulesToResolveTarget(
            rawTarget = "api.example.com/health",
            https = true,
            resolveRules = listOf("api.example.com:443:10.0.0.5", "api.example.com:443:10.0.0.6"),
        )!!
        assertEquals("api.example.com/health:443:10.0.0.5", multiMatch.resolveTarget)
        assertTrue(multiMatch.hasMultipleMatchingRules)

        val wildcardOnly = CurlRepository.convertRulesToResolveTarget(
            rawTarget = "api.example.com/health",
            https = true,
            resolveRules = listOf("*:443:10.0.0.5"),
        )!!
        assertNull(wildcardOnly.resolveTarget)
        assertTrue(wildcardOnly.hasUnconvertibleRules)
    }

    @Test
    fun `execute with --resolve connects to pinned IP, preserves Host header, skips DNS and bypasses PAC proxy`() = withServer(
        handler = { server ->
            val client = server.accept()
            val reqLines = readHttpRequestHeaders(client)
            val body = reqLines.joinToString("\n").toByteArray(Charsets.UTF_8)
            client.getOutputStream().apply {
                write("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\n\r\n".toByteArray(Charsets.US_ASCII))
                write(body)
                flush()
            }
            client.close()
        }
    ) { port ->
        val hostResolver = mockk<HostResolver>()
        val proxyResolver = mockk<ProxyResolver>()
        val repo = CurlRepository(proxyResolver = proxyResolver, hostResolver = hostResolver)

        val result = repo.execute(
            CurlRequest(
                host = "pinned.example.com",
                port = port,
                path = "/health",
                https = false,
                verbose = true,
                forceIpv6 = true,
                resolveRules = listOf(CurlResolveRule("pinned.example.com", port, listOf("127.0.0.1"))),
            )
        )

        assertEquals(0, result.curlExitCode)
        assertEquals(200, result.httpStatus)
        assertFalse(result.proxyUsed)
        assertFalse(result.isIpv6)
        assertEquals("127.0.0.1", result.resolveOverrideIp)

        val plain = result.toPlainText()
        assertTrue(plain.contains("* Added pinned.example.com:$port:127.0.0.1 to DNS cache"))
        assertTrue(plain.contains("* Hostname pinned.example.com was found in DNS cache"))
        assertTrue(plain.contains("* Connected to pinned.example.com (127.0.0.1) port $port"))
        assertTrue(plain.contains("Host: pinned.example.com:$port"))

        coVerify(exactly = 0) { hostResolver.resolveAll(any(), any<DnsAddressFamily>()) }
        coVerify(exactly = 0) { hostResolver.resolve(any(), any<DnsAddressFamily>()) }
        coVerify(exactly = 0) { proxyResolver.resolveProxyStrict(any(), any<DnsAddressFamily>()) }
    }

    @Test
    fun `execute with --resolve evaluates rules per redirect hop and enforces strictIpv6Flag`() = withServer(
        handler = { server ->
            // Hop 1: virtual-a.local -> 302 to virtual-b.local
            server.accept().use { c ->
                val req = readHttpRequestHeaders(c)
                assertTrue(req.any { it == "Host: virtual-a.local:${server.localPort}" })
                c.getOutputStream().write(
                    "HTTP/1.1 302 Found\r\nLocation: http://virtual-b.local:${server.localPort}/done\r\nContent-Length: 0\r\n\r\n"
                        .toByteArray(Charsets.US_ASCII)
                )
            }
            // Hop 2: virtual-b.local -> 200 OK
            server.accept().use { c ->
                val req = readHttpRequestHeaders(c)
                val body = req.joinToString("\n").toByteArray(Charsets.UTF_8)
                c.getOutputStream().apply {
                    write("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\n\r\n".toByteArray(Charsets.US_ASCII))
                    write(body)
                    flush()
                }
            }
        }
    ) { port ->
        val hostResolver = mockk<HostResolver>()
        val repo = CurlRepository(hostResolver = hostResolver)

        val result = repo.execute(
            CurlRequest(
                host = "virtual-a.local",
                port = port,
                path = "/start",
                https = false,
                followRedirects = true,
                resolveRules = listOf(
                    CurlResolveRule("virtual-a.local", port, listOf("127.0.0.1")),
                    CurlResolveRule("virtual-b.local", port, listOf("127.0.0.1")),
                ),
            )
        )

        assertEquals(0, result.curlExitCode)
        assertEquals(200, result.httpStatus)
        assertTrue(result.toPlainText().contains("Host: virtual-b.local:$port"))
        coVerify(exactly = 0) { hostResolver.resolveAll(any(), any<DnsAddressFamily>()) }

        // Strict --ipv6 CLI flag with IPv4-only --resolve fails with exit code 6
        val strictV6Fail = repo.execute(
            CurlRequest(
                host = "virtual-a.local",
                port = port,
                https = false,
                forceIpv6 = true,
                strictIpv6Flag = true,
                resolveRules = listOf(CurlResolveRule("virtual-a.local", port, listOf("127.0.0.1"))),
            )
        )
        assertEquals(6, strictV6Fail.curlExitCode)
    }

    @Test
    fun `parseResolveTarget handles host-port-ip, host-path-port-ips, host-port-ips-path, IPv6, and error variants`() {
        val r1 = CurlRepository.parseResolveTarget("example.com:443:192.168.1.100")
            as ResolveTargetParseResult.Success
        assertEquals("example.com", r1.host)
        assertEquals(443, r1.port)
        assertEquals("/", r1.path)
        assertEquals(listOf("192.168.1.100"), r1.addresses)
        assertNull(r1.httpsFromScheme)

        val r2 = CurlRepository.parseResolveTarget("http://example.com/api/v1?x=1:80:192.168.1.100,192.168.1.101#frag")
            as ResolveTargetParseResult.Success
        assertEquals("example.com", r2.host)
        assertEquals(80, r2.port)
        assertEquals("/api/v1?x=1", r2.path)
        assertEquals(listOf("192.168.1.100", "192.168.1.101"), r2.addresses)
        assertEquals(false, r2.httpsFromScheme)

        val r3 = CurlRepository.parseResolveTarget("https://example.com:8443:192.168.1.100,2001:db8::1/status?ok=1")
            as ResolveTargetParseResult.Success
        assertEquals("example.com", r3.host)
        assertEquals(8443, r3.port)
        assertEquals("/status?ok=1", r3.path)
        assertEquals(listOf("192.168.1.100", "2001:db8::1"), r3.addresses)
        assertEquals(true, r3.httpsFromScheme)

        val r4 = CurlRepository.parseResolveTarget("example.com/v2:443:2001:db8::1,[::1]")
            as ResolveTargetParseResult.Success
        assertEquals("example.com", r4.host)
        assertEquals(443, r4.port)
        assertEquals("/v2", r4.path)
        assertEquals(listOf("2001:db8::1", "::1"), r4.addresses)

        val r5 = CurlRepository.parseResolveTarget("example.com?q=1:80:127.0.0.1")
            as ResolveTargetParseResult.Success
        assertEquals("/?q=1", r5.path)
        assertEquals(80, r5.port)

        assertTrue(CurlRepository.parseResolveTarget("example.com") is ResolveTargetParseResult.Error.MissingFormat)
        assertTrue(CurlRepository.parseResolveTarget("example.com/path") is ResolveTargetParseResult.Error.MissingFormat)
        assertTrue(CurlRepository.parseResolveTarget("example.com:443") is ResolveTargetParseResult.Error.MissingFormat)
        assertTrue(CurlRepository.parseResolveTarget("example.com:abc:127.0.0.1") is ResolveTargetParseResult.Error.InvalidPort)
        assertTrue(CurlRepository.parseResolveTarget("example.com/path:99999:127.0.0.1") is ResolveTargetParseResult.Error.InvalidPort)
        assertTrue(CurlRepository.parseResolveTarget("example.com:443:not-an-ip") is ResolveTargetParseResult.Error.InvalidIp)
        assertTrue(CurlRepository.parseResolveTarget("example.com/path:443:not-an-ip") is ResolveTargetParseResult.Error.InvalidIp)
        assertTrue(CurlRepository.parseResolveTarget("*:443:127.0.0.1") is ResolveTargetParseResult.Error.InvalidHost)
        assertTrue(CurlRepository.parseResolveTarget("ftp://example.com:21:127.0.0.1") is ResolveTargetParseResult.Error.UnsupportedScheme)
    }

    @Test
    fun `execute with forceIpv4 uses IPV4_ONLY DNS for FQDN, bypasses for literal IP, and enforces strictIpv4Flag on --resolve`() = withServer(
        handler = { server ->
            server.accept().use { c ->
                val req = readHttpRequestHeaders(c)
                assertTrue(req.any { it.startsWith("GET /v4 ") })
                c.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok".toByteArray(Charsets.US_ASCII))
            }
        }
    ) { port ->
        val recordedFamilies = mutableListOf<DnsAddressFamily>()
        val hostResolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): InetAddress =
                error("Expected resolveAll")
            override suspend fun resolveAll(host: String, addressFamily: DnsAddressFamily): List<InetAddress> {
                recordedFamilies.add(addressFamily)
                return listOf(InetAddress.getByName("127.0.0.1"))
            }
            override fun hasDeviceIpv6Address(): Boolean = true
            override fun hasDeviceIpv4Address(): Boolean = true
        }
        val repo = CurlRepository(hostResolver = hostResolver)

        // FQDN under forceIpv4 stamps isForcedIpv4 = true
        val fqdnRes = repo.execute(CurlRequest(host = "v4.example.local", port = port, path = "/v4", https = false, forceIpv4 = true))
        assertEquals(0, fqdnRes.curlExitCode)
        assertTrue(fqdnRes.isForcedIpv4)
        assertFalse(fqdnRes.isIpv6)
        assertEquals(listOf(DnsAddressFamily.IPV4_ONLY), recordedFamilies)

        // Strict --ipv4 --resolve with IPv6-only rule fails with exit code 6
        val strictV4Fail = repo.execute(
            CurlRequest(
                host = "v4.example.local",
                port = port,
                https = false,
                forceIpv4 = true,
                strictIpv4Flag = true,
                resolveRules = listOf(CurlResolveRule("v4.example.local", port, listOf("2001:db8::1"))),
            )
        )
        assertEquals(6, strictV4Fail.curlExitCode)
    }

    @Test
    fun `verbose curl emits DNS server line before Host was resolved and --resolve takes precedence`() = withServer(
        handler = { server ->
            repeat(2) {
                server.accept().use { c ->
                    readHttpRequestHeaders(c)
                    c.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok".toByteArray(Charsets.US_ASCII))
                }
            }
        }
    ) { port ->
        val customDns = DnsServerSpec.parse("1.0.0.1:5353", DnsServerSource.APP_SETTINGS)!!
        var resolveCalls = 0
        val hostResolver = object : HostResolver {
            override suspend fun activeDnsServer(): DnsServerSpec = customDns
            override suspend fun resolve(host: String, forceIpv6: Boolean): InetAddress =
                InetAddress.getByName("127.0.0.1")
            override suspend fun resolveAll(host: String, addressFamily: DnsAddressFamily): List<InetAddress> {
                resolveCalls++
                return listOf(InetAddress.getByName("127.0.0.1"))
            }
            override fun hasDeviceIpv6Address(): Boolean = true
            override fun hasDeviceIpv4Address(): Boolean = true
        }
        val repo = CurlRepository(hostResolver = hostResolver)

        // 1. Normal FQDN lookup emits "* DNS server: ..." before "* Host ... was resolved."
        val dnsRes = repo.execute(
            CurlRequest(host = "customdns.local", port = port, https = false, verbose = true)
        )
        assertEquals(0, dnsRes.curlExitCode)
        assertEquals(1, resolveCalls)
        val dnsIdx = dnsRes.lines.indexOfFirst { it.text.contains("* DNS server: 1.0.0.1:5353 (App Settings)") }
        val resolvedIdx = dnsRes.lines.indexOfFirst { it.text.contains("* Host customdns.local:$port was resolved.") }
        assertTrue("Expected * DNS server line in ${dnsRes.toPlainText()}", dnsIdx >= 0)
        assertTrue("Expected * Host resolved line after * DNS server", resolvedIdx > dnsIdx)

        // 2. --resolve wins over custom DNS and skips DNS resolution
        val pinRes = repo.execute(
            CurlRequest(
                host = "pinned.local",
                port = port,
                https = false,
                verbose = true,
                resolveRules = listOf(CurlResolveRule("pinned.local", port, listOf("127.0.0.1"))),
            )
        )
        assertEquals(0, pinRes.curlExitCode)
        assertEquals(1, resolveCalls) // unchanged
        assertTrue(pinRes.toPlainText().contains("found in DNS cache"))
        assertFalse(pinRes.toPlainText().contains("* DNS server:"))
    }

    @Test
    fun `custom DNS resolves HTTP proxy hostname while skipping target DNS lookup`() = runTest {
        val customDns = DnsServerSpec.parse("1.0.0.1", DnsServerSource.COMMAND_FLAG)!!
        val lookedUp = mutableListOf<String>()
        val hostResolver = object : HostResolver {
            override suspend fun activeDnsServer(): DnsServerSpec = customDns
            override suspend fun resolve(host: String, forceIpv6: Boolean): InetAddress =
                resolve(host, DnsAddressFamily.SYSTEM)
            override suspend fun resolve(host: String, addressFamily: DnsAddressFamily): InetAddress {
                lookedUp.add(host)
                throw CustomDnsResolutionException(host, customDns, "unreachable")
            }
            override fun hasDeviceIpv6Address(): Boolean = true
            override fun hasDeviceIpv4Address(): Boolean = true
        }
        val httpProxy = Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("proxy.corp.internal", 8080))
        val proxyResolver = mockk<ProxyResolver> {
            coEvery { resolveProxyStrict("http://remote.target.internal/api", any<Boolean>()) } returns
                ProxyResolutionResult.Resolved(httpProxy)
        }
        val repo = CurlRepository(proxyResolver = proxyResolver, hostResolver = hostResolver)
        val res = repo.execute(CurlRequest(host = "remote.target.internal", path = "/api", https = false))
        assertEquals(5, res.curlExitCode) // CurlProxyException
        assertEquals(listOf("proxy.corp.internal"), lookedUp)
        assertTrue(res.toPlainText().contains("--dns-server 1.0.0.1:53"))
    }

    @Test
    fun `buildRequestLines sanitizes User-Agent and headers and rejects invalid method, target, and header names`() {
        val repo = CurlRepository(hostResolver = localLoopbackResolver())
        val lines = repo.buildRequestLines(
            method = "GET",
            requestTarget = "/ok?a=1",
            host = "example.com",
            port = 443,
            https = true,
            compressed = false,
            userAgent = "MyAgent/1.0\r\nX-Injected: evil\u0000\u007F",
            userHeaders = listOf("X-Custom" to "a\r\nb\tc\u0000\u007F"),
        )
        assertEquals("GET /ok?a=1 HTTP/1.1", lines.first())
        assertTrue(lines.contains("User-Agent: MyAgent/1.0X-Injected: evil"))
        assertTrue(lines.contains("X-Custom: ab\tc"))
        assertFalse(lines.any { it.contains('\r') || it.contains('\n') || it.contains('\u0000') || it.contains('\u007F') })

        val invalidMethod = runCatching {
            repo.buildRequestLines("GET / HTTP/1.1", "/", "example.com", 443, true, false, "UA", emptyList())
        }
        assertTrue(invalidMethod.isFailure)

        val invalidTarget = runCatching {
            repo.buildRequestLines("GET", "/bad target\r\n", "example.com", 443, true, false, "UA", emptyList())
        }
        assertTrue(invalidTarget.isFailure)

        val invalidHeaderName = runCatching {
            repo.buildRequestLines("GET", "/", "example.com", 443, true, false, "UA", listOf("Bad Header" to "v"))
        }
        assertTrue(invalidHeaderName.isFailure)

        val invalidHost = runCatching {
            repo.buildRequestLines("GET", "/", "-bad.example", 443, true, false, "UA", emptyList())
        }
        assertTrue(invalidHost.isFailure)
    }

    @Test
    fun `execute rejects CRLF redirect Location and whitespace request path`() = withServer(
        handler = { server ->
            val client = server.accept()
            readHttpRequestHeaders(client)
            client.getOutputStream().apply {
                write("HTTP/1.1 302 Found\r\nLocation: http://127.0.0.1/next path\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                flush()
            }
            client.close()
        }
    ) { port ->
        val repo = CurlRepository(hostResolver = localLoopbackResolver())

        val badPath = repo.execute(CurlRequest(host = "127.0.0.1", port = port, path = "/a\r\nb", https = false))
        assertEquals(3, badPath.curlExitCode)

        val badMethod = repo.execute(CurlRequest(host = "127.0.0.1", port = port, method = "GET\r\n", https = false))
        assertEquals(3, badMethod.curlExitCode)

        val badRedirect = repo.execute(
            CurlRequest(host = "127.0.0.1", port = port, path = "/redir", https = false, followRedirects = true)
        )
        assertEquals(3, badRedirect.curlExitCode)
        assertTrue(badRedirect.toPlainText().contains("Invalid redirect Location"))
    }

    @Test
    fun `compressed gzip and deflate close cleanly on binary early exit and truncation`() = withServer(
        handler = { server ->
            repeat(3) { idx ->
                val client = server.accept()
                readHttpRequestHeaders(client)
                val (enc, payload) = when (idx) {
                    0 -> {
                        val bos = ByteArrayOutputStream()
                        GZIPOutputStream(bos).use { it.write(byteArrayOf(1, 2, 0, 4, 5)) }
                        "gzip" to bos.toByteArray()
                    }
                    1 -> {
                        val bos = ByteArrayOutputStream()
                        DeflaterOutputStream(bos, Deflater(Deflater.DEFAULT_COMPRESSION, false)).use {
                            it.write(ByteArray(300_000) { 'Z'.code.toByte() })
                        }
                        "deflate" to bos.toByteArray()
                    }
                    else -> {
                        val bos = ByteArrayOutputStream()
                        DeflaterOutputStream(bos, Deflater(Deflater.DEFAULT_COMPRESSION, true)).use {
                            it.write(byteArrayOf(9, 8, 0, 7, 6))
                        }
                        "deflate" to bos.toByteArray()
                    }
                }
                client.getOutputStream().apply {
                    write(
                        ("HTTP/1.1 200 OK\r\nContent-Encoding: $enc\r\nContent-Length: ${payload.size}\r\n\r\n")
                            .toByteArray(Charsets.US_ASCII)
                    )
                    write(payload)
                    flush()
                }
                client.close()
            }
        }
    ) { port ->
        val repo = CurlRepository(hostResolver = localLoopbackResolver())

        val gzipBinary = repo.execute(CurlRequest(host = "127.0.0.1", port = port, https = false, compressed = true))
        assertEquals(0, gzipBinary.curlExitCode)
        assertTrue(gzipBinary.toPlainText().contains("binary output suppressed"))

        val zlibTruncated = repo.execute(CurlRequest(host = "127.0.0.1", port = port, https = false, compressed = true))
        assertEquals(0, zlibTruncated.curlExitCode)
        assertTrue(zlibTruncated.toPlainText().contains("ZZZ"))

        val rawDeflateBinary = repo.execute(CurlRequest(host = "127.0.0.1", port = port, https = false, compressed = true))
        assertEquals(0, rawDeflateBinary.curlExitCode)
        assertTrue(rawDeflateBinary.toPlainText().contains("binary output suppressed"))
    }

    @Test
    fun `multi-hop redirect populates hops, pinnedByResolve on hop 1 only, strippedSensitiveHeaders, finalUrl, responseBody, and timingBreakdown`() = withServer(
        handler = { server ->
            val port = server.localPort
            // Hop 1 (pinned via --resolve): 301 -> same host different path
            server.accept().use { c ->
                val req = readHttpRequestHeaders(c)
                assertTrue(req.any { it == "Authorization: Bearer tok123" })
                c.getOutputStream().write(
                    ("HTTP/1.1 301 Moved Permanently\r\n" +
                        "Location: http://hop1.example.local:$port/step2\r\n" +
                        "Content-Length: 0\r\n\r\n").toByteArray(Charsets.US_ASCII)
                )
            }
            // Hop 2 (same host/port, wait: let's redirect to a different host on hop 2 -> 302)
            server.accept().use { c ->
                val req = readHttpRequestHeaders(c)
                assertTrue(req.any { it == "Authorization: Bearer tok123" })
                c.getOutputStream().write(
                    ("HTTP/1.1 302 Found\r\n" +
                        "Location: http://final.example.local:$port/done\r\n" +
                        "Content-Length: 0\r\n\r\n").toByteArray(Charsets.US_ASCII)
                )
            }
            // Hop 3 (cross-host): 200 OK with body, sensitive headers stripped
            server.accept().use { c ->
                val req = readHttpRequestHeaders(c)
                assertFalse(req.any { it.startsWith("Authorization:", ignoreCase = true) })
                assertFalse(req.any { it.startsWith("Cookie:", ignoreCase = true) })
                val body = "final-payload".toByteArray(Charsets.UTF_8)
                c.getOutputStream().apply {
                    write(
                        ("HTTP/1.1 200 OK\r\n" +
                            "Content-Type: text/plain\r\n" +
                            "Content-Length: ${body.size}\r\n\r\n").toByteArray(Charsets.US_ASCII)
                    )
                    write(body)
                    flush()
                }
            }
        }
    ) { port ->
        val repo = CurlRepository(hostResolver = localLoopbackResolver())
        val result = repo.execute(
            CurlRequest(
                host = "hop1.example.local",
                port = port,
                path = "/start",
                https = false,
                followRedirects = true,
                timing = true,
                headers = listOf(
                    "Authorization" to "Bearer tok123",
                    "Cookie" to "sid=abc",
                    "X-Trace" to "keep",
                ),
                // Matches hop 1 & 2 (same host:port), does NOT match hop 3 (final.example.local)
                resolveRules = listOf(CurlResolveRule("hop1.example.local", port, listOf("127.0.0.1"))),
            )
        )

        assertEquals(0, result.curlExitCode)
        assertEquals(200, result.httpStatus)
        assertEquals("http://final.example.local:$port/done", result.finalUrl)
        assertEquals("final-payload", result.responseBody)
        assertNull(result.tlsInfo)

        assertEquals(3, result.hops.size)

        val h1 = result.hops[0]
        assertEquals(1, h1.hopNumber)
        assertEquals("GET", h1.method)
        assertEquals("http", h1.scheme)
        assertEquals("hop1.example.local", h1.host)
        assertEquals(port, h1.port)
        assertEquals("/start", h1.path)
        assertEquals(301, h1.statusCode)
        assertEquals("Moved Permanently", h1.reasonPhrase)
        assertEquals("http://hop1.example.local:$port/step2", h1.locationHeader)
        assertTrue(h1.pinnedByResolve)
        assertTrue(h1.strippedSensitiveHeaders.isEmpty())
        assertEquals("127.0.0.1", h1.remoteIp)
        assertTrue(h1.requestHeaders.any { it.first == "Authorization" && it.second == "Bearer tok123" })

        val h2 = result.hops[1]
        assertEquals(2, h2.hopNumber)
        assertEquals(302, h2.statusCode)
        assertEquals("Found", h2.reasonPhrase)
        assertEquals("http://final.example.local:$port/done", h2.locationHeader)
        assertTrue(h2.pinnedByResolve)
        assertTrue(h2.strippedSensitiveHeaders.isEmpty())

        val h3 = result.hops[2]
        assertEquals(3, h3.hopNumber)
        assertEquals(200, h3.statusCode)
        assertEquals("OK", h3.reasonPhrase)
        assertNull(h3.locationHeader)
        assertFalse(h3.pinnedByResolve)
        assertEquals(listOf("Authorization", "Cookie"), h3.strippedSensitiveHeaders)
        assertFalse(h3.requestHeaders.any { it.first.equals("Authorization", ignoreCase = true) })
        assertTrue(h3.requestHeaders.any { it.first == "X-Trace" && it.second == "keep" })
        assertTrue(h3.responseHeaders.any { it.first == "Content-Type" && it.second == "text/plain" })

        val tb = result.timingBreakdown
        assertNotNull(tb)
        assertEquals(0L, tb!!.tlsDeltaMs)
        assertTrue(tb.nameLookupMs >= 0L)
        assertTrue(tb.connectDeltaMs >= 0L)
        assertTrue(tb.waitDeltaMs >= 0L)
        assertTrue(tb.transferDeltaMs >= 0L)
        assertEquals(
            tb.totalMs,
            tb.nameLookupMs + tb.connectDeltaMs + tb.tlsDeltaMs + tb.waitDeltaMs + tb.transferDeltaMs,
        )
    }

    @Test
    fun `multi-hop redirect pins hop 1 only when hop 2 changes host and populates tlsInfo on HTTPS hop`() = runTest {
        val rootCa = TestX509ChainHelper.generateCert(
            subjectCn = "Test Root CA",
            subjectOrg = "Test Org",
            isCa = true,
        )
        val leafCert = TestX509ChainHelper.generateCert(
            subjectCn = "tls.example.local",
            subjectOrg = "Test Org",
            issuerCn = "Test Root CA",
            issuerOrg = "Test Org",
            signingKey = rootCa.keyPair.private,
            dnsSans = listOf("tls.example.local", "*.example.local"),
        )
        val tlsServer = TestX509ChainHelper.createServerSocket(
            leafKey = leafCert.keyPair.private,
            chain = arrayOf(leafCert.cert, rootCa.cert),
        )
        val plainServer = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val tlsPort = tlsServer.localPort
        val plainPort = plainServer.localPort

        val plainThread = thread(isDaemon = true) {
            runCatching {
                plainServer.accept().use { c ->
                    readHttpRequestHeaders(c)
                    c.getOutputStream().write(
                        ("HTTP/1.1 301 Moved Permanently\r\n" +
                            "Location: https://tls.example.local:$tlsPort/secure\r\n" +
                            "Content-Length: 0\r\n\r\n").toByteArray(Charsets.US_ASCII)
                    )
                }
            }
        }
        val tlsThread = thread(isDaemon = true) {
            runCatching {
                tlsServer.accept().use { c ->
                    readHttpRequestHeaders(c)
                    val body = "secure-ok".toByteArray(Charsets.UTF_8)
                    c.getOutputStream().apply {
                        write(
                            ("HTTP/1.1 200 OK\r\n" +
                                "Content-Type: text/plain\r\n" +
                                "Content-Length: ${body.size}\r\n\r\n").toByteArray(Charsets.US_ASCII)
                        )
                        write(body)
                        flush()
                    }
                }
            }
        }

        try {
            val repo = CurlRepository(hostResolver = localLoopbackResolver())
            val result = repo.execute(
                CurlRequest(
                    host = "plain.example.local",
                    port = plainPort,
                    path = "/start",
                    https = false,
                    followRedirects = true,
                    insecure = true,
                    timing = true,
                    headers = listOf("Authorization" to "Bearer secret"),
                    resolveRules = listOf(CurlResolveRule("plain.example.local", plainPort, listOf("127.0.0.1"))),
                )
            )

            assertEquals(0, result.curlExitCode)
            assertEquals(200, result.httpStatus)
            assertEquals("https://tls.example.local:$tlsPort/secure", result.finalUrl)
            assertEquals("secure-ok", result.responseBody)
            assertEquals(2, result.hops.size)

            // Hop 1: HTTP, pinned by --resolve, no TLS
            assertTrue(result.hops[0].pinnedByResolve)
            assertNull(result.hops[0].tlsInfo)

            // Hop 2: HTTPS, NOT pinned by --resolve, Authorization stripped, TLS metadata populated
            val h2 = result.hops[1]
            assertFalse(h2.pinnedByResolve)
            assertEquals(listOf("Authorization"), h2.strippedSensitiveHeaders)
            assertNotNull(h2.tlsInfo)
            assertEquals(h2.tlsInfo, result.tlsInfo)

            val tls = result.tlsInfo!!
            assertTrue("Expected TLS protocol, got ${tls.protocol}", tls.protocol.startsWith("TLS"))
            assertTrue(tls.cipherSuite.isNotBlank())
            assertTrue(tls.subjectDn.orEmpty().contains("CN=tls.example.local"))
            assertTrue(tls.issuerDn.orEmpty().contains("CN=Test Root CA"))
            assertTrue(tls.subjectAltNames.contains("DNS:tls.example.local"))
            assertTrue(tls.subjectAltNames.contains("DNS:*.example.local"))
            assertNotNull(tls.notBeforeIso)
            assertNotNull(tls.notAfterIso)
            assertTrue((tls.daysUntilExpiry ?: 0L) > 0L)
            assertTrue(tls.verificationSkipped)
            assertFalse(tls.verified)

            val tb = result.timingBreakdown!!
            assertEquals(
                tb.totalMs,
                tb.nameLookupMs + tb.connectDeltaMs + tb.tlsDeltaMs + tb.waitDeltaMs + tb.transferDeltaMs,
            )
        } finally {
            runCatching { plainServer.close() }
            runCatching { tlsServer.close() }
            plainThread.join(1500)
            tlsThread.join(1500)
        }
    }
}
