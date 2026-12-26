package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.presets.BulkPresetExpander
import io.github.mobilutils.ntp_dig_ping_more.presets.CurlPresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.DigPresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.HttpsCertPresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.NtpPresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.PingPresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.PortScanPresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.Preset
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetFeature
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetSource
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetValidator
import io.github.mobilutils.ntp_dig_ping_more.presets.TraceroutePresetConfig
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import javax.net.ssl.SSLSocketFactory

class HostValidatorTest {

    @Test
    fun `validateTargetHost accepts valid hostnames, IPv4, IPv6, bracketed IPv6, and zone IDs`() {
        val validInputs = listOf(
            "example.com" to "example.com",
            "  sub.domain-1.example.com  " to "sub.domain-1.example.com",
            "1.1.1.1" to "1.1.1.1",
            "192.168.100.254" to "192.168.100.254",
            "::1" to "::1",
            "2001:db8::1" to "2001:db8::1",
            "[2001:db8::1]" to "[2001:db8::1]",
            "fe80::1%wlan0" to "fe80::1%wlan0",
            "[fe80::1%wlan0]" to "[fe80::1%wlan0]",
        )
        validInputs.forEach { (raw, expected) ->
            val result = HostValidator.validateTargetHost(raw)
            assertTrue("Expected valid for '$raw', got ${result.exceptionOrNull()}", result.isSuccess)
            assertEquals(expected, result.getOrThrow())
        }
    }

    @Test
    fun `validateTargetHost rejects leading hyphen, control chars, whitespace, slashes, and metacharacters`() {
        val expectedReasons = listOf(
            "" to HostValidationFailureReason.BLANK,
            "   " to HostValidationFailureReason.BLANK,
            "-f" to HostValidationFailureReason.LEADING_HYPHEN,
            "--help" to HostValidationFailureReason.LEADING_HYPHEN,
            "  -c" to HostValidationFailureReason.LEADING_HYPHEN,
            "-" to HostValidationFailureReason.LEADING_HYPHEN,
            "example.com\r\nInjected: 1" to HostValidationFailureReason.CONTAINS_WHITESPACE_OR_CONTROL,
            "example.com\n" to HostValidationFailureReason.CONTAINS_WHITESPACE_OR_CONTROL,
            "example.com\r" to HostValidationFailureReason.CONTAINS_WHITESPACE_OR_CONTROL,
            "example.com\t" to HostValidationFailureReason.CONTAINS_WHITESPACE_OR_CONTROL,
            "example.com\u0000" to HostValidationFailureReason.CONTAINS_WHITESPACE_OR_CONTROL,
            "example.com\u007F" to HostValidationFailureReason.CONTAINS_WHITESPACE_OR_CONTROL,
            "example .com" to HostValidationFailureReason.CONTAINS_WHITESPACE_OR_CONTROL,
            "example.com/path" to HostValidationFailureReason.CONTAINS_SLASH,
            "example.com\\path" to HostValidationFailureReason.CONTAINS_SLASH,
            "example.com?q=1" to HostValidationFailureReason.INVALID_CHARACTERS,
            "example.com#frag" to HostValidationFailureReason.INVALID_CHARACTERS,
            "user@example.com" to HostValidationFailureReason.INVALID_CHARACTERS,
            "example.com;id" to HostValidationFailureReason.INVALID_CHARACTERS,
            "example.com|cat" to HostValidationFailureReason.INVALID_CHARACTERS,
            "example.com:8080" to HostValidationFailureReason.INVALID_CHARACTERS,
            "[not-ipv6]" to HostValidationFailureReason.INVALID_CHARACTERS,
            "a".repeat(256) to HostValidationFailureReason.INVALID_CHARACTERS,
        )
        expectedReasons.forEach { (raw, expectedReason) ->
            val result = HostValidator.validateTargetHost(raw)
            assertTrue("Expected failure for '${HostValidator.sanitizeForDisplay(raw)}'", result.isFailure)
            val ex = result.exceptionOrNull() as HostValidationException
            assertEquals("Wrong reason for '${HostValidator.sanitizeForDisplay(raw)}'", expectedReason, ex.reason)
        }
    }

    @Test
    fun `validateDnsServerHost accepts IP port forms and rejects unsafe values`() {
        assertTrue(HostValidator.isValidDnsServerHost("1.1.1.1"))
        assertTrue(HostValidator.isValidDnsServerHost("1.1.1.1:5353"))
        assertTrue(HostValidator.isValidDnsServerHost("[2001:4860:4860::8888]:5353"))
        assertTrue(HostValidator.isValidDnsServerHost("dns.corp.local"))

        assertFalse(HostValidator.isValidDnsServerHost("-8.8.8.8"))
        assertFalse(HostValidator.isValidDnsServerHost("1.1.1.1\r\n"))
        assertFalse(HostValidator.isValidDnsServerHost("1.1.1.1/24"))
    }

    @Test
    fun `toUiText maps reasons to localized string resources and sanitizeForDisplay escapes controls`() {
        val blankUi = HostValidator.toUiText(
            HostValidationException("", HostValidationFailureReason.BLANK)
        ) as UiText.Res
        assertEquals(R.string.preset_error_host_required, blankUi.resId)

        val hyphenUi = HostValidator.toUiText(
            HostValidationException("-f", HostValidationFailureReason.LEADING_HYPHEN)
        ) as UiText.Res
        assertEquals(R.string.error_invalid_host_leading_hyphen, hyphenUi.resId)

        val crlfUi = HostValidator.toUiText(
            HostValidationException("a\r\nb", HostValidationFailureReason.CONTAINS_WHITESPACE_OR_CONTROL)
        ) as UiText.Res
        assertEquals(R.string.error_invalid_host_format, crlfUi.resId)
        assertEquals(listOf("a\\r\\nb"), crlfUi.formatArgs)
    }

    @Test
    fun `PresetValidator rejects leading-hyphen, slash, and CRLF targets across all 7 features`() {
        val invalidPresets = listOf(
            Preset("p1", "NTP", PresetFeature.NTP, PresetSource.LOCAL, NtpPresetConfig("-pool.ntp.org")),
            Preset("p2", "DIG FQDN", PresetFeature.DIG, PresetSource.LOCAL, DigPresetConfig("1.1.1.1", "-example.com")),
            Preset("p3", "DIG Server", PresetFeature.DIG, PresetSource.LOCAL, DigPresetConfig("-1.1.1.1", "example.com")),
            Preset("p4", "Ping", PresetFeature.PING, PresetSource.LOCAL, PingPresetConfig("-f")),
            Preset("p5", "Ping CRLF", PresetFeature.PING, PresetSource.LOCAL, PingPresetConfig("a.com\r\nb")),
            Preset("p6", "Scan", PresetFeature.PORT_SCANNER, PresetSource.LOCAL, PortScanPresetConfig("example.com/24", "80")),
            Preset("p7", "Cert", PresetFeature.HTTPS_CERT, PresetSource.LOCAL, HttpsCertPresetConfig("-bad.example", 443)),
            Preset("p8", "Trace", PresetFeature.TRACEROUTE, PresetSource.LOCAL, TraceroutePresetConfig("-bad.example")),
            Preset("p9", "Curl host", PresetFeature.CURL, PresetSource.LOCAL, CurlPresetConfig("-bad.example/path")),
            Preset("p10", "Curl path", PresetFeature.CURL, PresetSource.LOCAL, CurlPresetConfig("example.com/a\r\nb")),
            Preset(
                "p11",
                "Curl resolve",
                PresetFeature.CURL,
                PresetSource.LOCAL,
                CurlPresetConfig("example.com", resolveRules = listOf("-bad.example:443:127.0.0.1")),
            ),
        )
        invalidPresets.forEach { preset ->
            val res = PresetValidator.validate(preset)
            assertTrue("Expected PresetValidator rejection for ${preset.name}", res.isFailure)
        }

        val badPingPreset = Preset("p-bad", "Bad Ping", PresetFeature.PING, PresetSource.LOCAL, PingPresetConfig("-f"))
        assertTrue(BulkPresetExpander.expandPreset(badPingPreset).isFailure)
    }

    @Test
    fun `TlsSupport createProxiedSSLSocket rejects CRLF, leading hyphen, whitespace, and slash before connecting`() = runTest {
        val server = ServerSocket(0)
        val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", server.localPort))
        val sslFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
        val resolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean) = error("must not resolve")
            override fun hasDeviceIpv6Address() = true
        }
        try {
            val badTargets = listOf(
                "evil.com:443 HTTP/1.1\r\nX-Injected: 1\r\n\r\nGET http://x",
                "evil.com\r\nHost: other",
                "-bad.example",
                "bad host.example",
                "bad.example/path",
            )
            badTargets.forEach { target ->
                var threw = false
                try {
                    TlsSupport.createProxiedSSLSocket(
                        targetHost = target,
                        targetPort = 443,
                        proxy = proxy,
                        sslFactory = sslFactory,
                        hostResolver = resolver,
                        addressFamily = DnsAddressFamily.SYSTEM,
                        connectTimeoutMs = 200,
                        readTimeoutMs = 200,
                    )
                } catch (_: HostValidationException) {
                    threw = true
                }
                assertTrue("Expected HostValidationException for target '$target'", threw)
            }
        } finally {
            server.close()
        }
    }
}
