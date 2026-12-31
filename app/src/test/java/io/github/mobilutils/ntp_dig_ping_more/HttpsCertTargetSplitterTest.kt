package io.github.mobilutils.ntp_dig_ping_more

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpsCertTargetSplitterTest {

    @Test
    fun `splits full https and http URLs with port and drops path or query`() {
        val httpsWithPortAndQuery = HttpsCertTargetSplitter.split("https://www.example.org:8443/docs?a=1")
        assertEquals(
            SplitHttpsTarget(host = "www.example.org", port = "8443", droppedPathOrQuery = true),
            httpsWithPortAndQuery,
        )

        val httpsWithPathOnly = HttpsCertTargetSplitter.split("https://www.example.org/docs", currentPort = "8443")
        assertEquals(
            SplitHttpsTarget(host = "www.example.org", port = "443", droppedPathOrQuery = true),
            httpsWithPathOnly,
        )

        val httpWithPath = HttpsCertTargetSplitter.split("http://example.org/path", currentPort = "8443")
        assertEquals(
            SplitHttpsTarget(host = "example.org", port = "443", droppedPathOrQuery = true),
            httpWithPath,
        )

        val httpsTrailingSlashOnly = HttpsCertTargetSplitter.split("https://www.example.org/")
        assertEquals(
            SplitHttpsTarget(host = "www.example.org", port = "443", droppedPathOrQuery = false),
            httpsTrailingSlashOnly,
        )
    }

    @Test
    fun `splits bracketed IPv6 with port and preserves bare IPv6 literals`() {
        val bracketedWithPort = HttpsCertTargetSplitter.split("[2001:db8::1]:4443")
        assertEquals(
            SplitHttpsTarget(host = "2001:db8::1", port = "4443", droppedPathOrQuery = false),
            bracketedWithPort,
        )

        val httpsIpv6WithPath = HttpsCertTargetSplitter.split("https://[2001:db8::1]:8443/api")
        assertEquals(
            SplitHttpsTarget(host = "2001:db8::1", port = "8443", droppedPathOrQuery = true),
            httpsIpv6WithPath,
        )

        val bareIpv6 = HttpsCertTargetSplitter.split("2001:db8::1", currentPort = "8443")
        assertEquals(
            SplitHttpsTarget(host = "2001:db8::1", port = "8443", droppedPathOrQuery = false),
            bareIpv6,
        )
    }

    @Test
    fun `splits host_port and preserves plain host with currentPort`() {
        val hostPort = HttpsCertTargetSplitter.split("www.example.org:8443")
        assertEquals(
            SplitHttpsTarget(host = "www.example.org", port = "8443", droppedPathOrQuery = false),
            hostPort,
        )

        val plainHost = HttpsCertTargetSplitter.split("example.org", currentPort = "8443")
        assertEquals(
            SplitHttpsTarget(host = "example.org", port = "8443", droppedPathOrQuery = false),
            plainHost,
        )

        val blank = HttpsCertTargetSplitter.split("   ", currentPort = "443")
        assertEquals(SplitHttpsTarget(host = "", port = "443", droppedPathOrQuery = false), blank)
    }

    @Test
    fun `leaves HostValidator validateTargetHost unchanged for raw URLs and host_port`() {
        assertFalse(HostValidator.isValidTargetHost("https://www.example.org:8443/docs"))
        assertFalse(HostValidator.isValidTargetHost("www.example.org:8443"))

        val split = HttpsCertTargetSplitter.split("https://www.example.org:8443/docs")
        assertTrue(HostValidator.isValidTargetHost(split.host))
    }
}

