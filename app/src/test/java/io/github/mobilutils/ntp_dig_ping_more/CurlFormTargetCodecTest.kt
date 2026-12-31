package io.github.mobilutils.ntp_dig_ping_more

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CurlFormTargetCodecTest {

    @Test
    fun `parsePaste extracts scheme from pasted http and https URLs`() {
        val httpsPaste = CurlFormTargetCodec.parsePaste(
            rawInput = "https://example.org/docs?q=1",
            currentScheme = "http",
        )
        assertEquals("https", httpsPaste.formTarget.scheme)
        assertEquals("example.org/docs?q=1", httpsPaste.formTarget.urlWithoutScheme)
        assertEquals("", httpsPaste.formTarget.pinnedIpsCsv)
        assertTrue(httpsPaste.extractedScheme)
        assertFalse(httpsPaste.extractedPinnedIps)

        val httpPaste = CurlFormTargetCodec.parsePaste(
            rawInput = "http://[2001:db8::1]:8080/health",
            currentScheme = "https",
        )
        assertEquals("http", httpPaste.formTarget.scheme)
        assertEquals("[2001:db8::1]:8080/health", httpPaste.formTarget.urlWithoutScheme)
        assertTrue(httpPaste.extractedScheme)
        assertFalse(httpPaste.extractedPinnedIps)
    }

    @Test
    fun `parsePaste splits legacy --resolve host_path_port_ips for default and non-default ports and IPv6`() {
        // Port 80 -> http scheme, default port omitted from URL
        val port80 = CurlFormTargetCodec.parsePaste(
            rawInput = "example.org/docs:80:93.184.215.14",
            currentScheme = "https",
        )
        assertEquals("http", port80.formTarget.scheme)
        assertEquals("example.org/docs", port80.formTarget.urlWithoutScheme)
        assertEquals("93.184.215.14", port80.formTarget.pinnedIpsCsv)
        assertTrue(port80.extractedScheme)
        assertTrue(port80.extractedPinnedIps)

        // Port 443 -> https scheme, multiple IPs preserved
        val port443 = CurlFormTargetCodec.parsePaste(
            rawInput = "example.org/api/v1:443:93.184.215.14,2606:2800::1",
            currentScheme = "http",
        )
        assertEquals("https", port443.formTarget.scheme)
        assertEquals("example.org/api/v1", port443.formTarget.urlWithoutScheme)
        assertEquals("93.184.215.14,2606:2800::1", port443.formTarget.pinnedIpsCsv)
        assertTrue(port443.extractedScheme)
        assertTrue(port443.extractedPinnedIps)

        // Non-default port 8443 -> preserves current scheme and keeps :8443 in URL
        val nonDefaultPort = CurlFormTargetCodec.parsePaste(
            rawInput = "example.org/docs:8443:93.184.215.14",
            currentScheme = "https",
        )
        assertEquals("https", nonDefaultPort.formTarget.scheme)
        assertEquals("example.org:8443/docs", nonDefaultPort.formTarget.urlWithoutScheme)
        assertEquals("93.184.215.14", nonDefaultPort.formTarget.pinnedIpsCsv)
        assertFalse(nonDefaultPort.extractedScheme)
        assertTrue(nonDefaultPort.extractedPinnedIps)

        // Bracketed IPv6 target with non-default port and pinned IPv6
        val ipv6Resolve = CurlFormTargetCodec.parsePaste(
            rawInput = "[2001:db8::1]/health:8443:2001:db8::2",
            currentScheme = "https",
        )
        assertEquals("https", ipv6Resolve.formTarget.scheme)
        assertEquals("[2001:db8::1]:8443/health", ipv6Resolve.formTarget.urlWithoutScheme)
        assertEquals("2001:db8::2", ipv6Resolve.formTarget.pinnedIpsCsv)
        assertTrue(ipv6Resolve.extractedPinnedIps)
    }

    @Test
    fun `toLegacyTarget and fromLegacyTarget round-trip plain URLs, non-default ports, IPv6, and pinned IPs`() {
        val cases = listOf(
            CurlFormTarget("https", "example.org/docs", ""),
            CurlFormTarget("http", "example.org:8080/api?x=1", ""),
            CurlFormTarget("http", "example.org/docs", "93.184.215.14"),
            CurlFormTarget("https", "example.org:8443/v1", "93.184.215.14,2606:2800::1"),
            CurlFormTarget("https", "[2001:db8::1]:8443/status", "2001:db8::2"),
            CurlFormTarget("https", "[2001:db8::1]", "2001:db8::2"),
        )

        cases.forEach { original ->
            val legacy = CurlFormTargetCodec.toLegacyTarget(original)
            assertEquals(original.scheme == "https", legacy.https)
            assertEquals(original.pinnedIpsCsv.isNotEmpty(), legacy.resolveOption)

            val roundTripped = CurlFormTargetCodec.fromLegacyTarget(legacy)
            assertEquals("Round-trip failed for $original (legacy=$legacy)", original, roundTripped)
        }
    }

    @Test
    fun `buildPseudoCommand produces commands parsed identically by BulkCurlCommandParser`() {
        val form = CurlFormTarget(
            scheme = "http",
            urlWithoutScheme = "example.org/docs",
            pinnedIpsCsv = "93.184.215.14, 2606:2800::1",
        )
        val cmd = CurlFormTargetCodec.buildPseudoCommand(
            formTarget = form,
            verbose = true,
            include = true,
            followRedirects = true,
            timing = true,
            compressed = true,
            headers = listOf("Accept" to "text/html", "X-Env" to "staging"),
            userAgent = "CustomProbe/2.0",
        )

        assertEquals(
            "curl -viLw --compressed --resolve example.org:80:93.184.215.14,2606:2800::1 " +
                "-H \"Accept: text/html\" -H \"X-Env: staging\" -A CustomProbe/2.0 http://example.org/docs",
            cmd,
        )

        val parsed = BulkCurlCommandParser.parse(cmd)
        assertTrue("Expected Success, got $parsed", parsed is BulkCurlParseResult.Success)
        val req = (parsed as BulkCurlParseResult.Success).request
        assertEquals("example.org", req.host)
        assertEquals(null, req.port)
        assertEquals("/docs", req.path)
        assertFalse(req.https)
        assertTrue(req.verbose)
        assertTrue(req.include)
        assertTrue(req.followRedirects)
        assertTrue(req.timing)
        assertTrue(req.compressed)
        assertEquals(listOf("Accept" to "text/html", "X-Env" to "staging"), req.headers)
        assertEquals("CustomProbe/2.0", req.userAgent)
        assertEquals(
            listOf(CurlResolveRule("example.org", 80, listOf("93.184.215.14", "2606:2800::1"))),
            req.resolveRules,
        )
    }

    @Test
    fun `buildPseudoCommand handles IPv6 targets and non-default ports for BulkCurlCommandParser`() {
        val pasted = CurlFormTargetCodec.parsePaste("[2001:db8::1]/health:8443:2001:db8::2", currentScheme = "https")
        val cmd = CurlFormTargetCodec.buildPseudoCommand(
            formTarget = pasted.formTarget,
            head = true,
            insecure = true,
        )

        val parsed = BulkCurlCommandParser.parse(cmd)
        assertTrue("Expected Success for '$cmd', got $parsed", parsed is BulkCurlParseResult.Success)
        val req = (parsed as BulkCurlParseResult.Success).request
        assertEquals("2001:db8::1", req.host)
        assertEquals(8443, req.port)
        assertEquals("/health", req.path)
        assertTrue(req.https)
        assertTrue(req.head)
        assertTrue(req.insecure)
        assertEquals(
            listOf(CurlResolveRule("2001:db8::1", 8443, listOf("2001:db8::2"))),
            req.resolveRules,
        )
    }
}

