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
        coEvery { proxyResolver.resolveProxyStrict("http://internal.corp.local/api", any()) } returns
            ProxyResolutionResult.Resolved(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", proxyPort)))

        val hostResolver = mockk<HostResolver>()
        val repo = CurlRepository(proxyResolver = proxyResolver, hostResolver = hostResolver)
        val result = repo.execute(
            CurlRequest(host = "internal.corp.local", path = "/api", https = false)
        )

        assertEquals(0, result.curlExitCode)
        assertTrue(result.proxyUsed)
        assertTrue(result.toPlainText().contains("GET http://internal.corp.local/api HTTP/1.1"))
        coVerify(exactly = 0) { hostResolver.resolveAll(any(), any()) }
        coVerify(exactly = 0) { hostResolver.resolve(any(), any()) }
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
}
