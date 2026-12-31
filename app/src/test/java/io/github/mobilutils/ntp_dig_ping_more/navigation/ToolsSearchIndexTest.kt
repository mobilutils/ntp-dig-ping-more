package io.github.mobilutils.ntp_dig_ping_more.navigation

import io.github.mobilutils.ntp_dig_ping_more.history.ToolId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolsSearchIndexTest {

    private val enCatalog = ToolsSearchCatalog(
        tools = listOf(
            ToolSearchCatalogEntry(ToolId.DIG, "DIG Test", "Query DNS records", listOf("dns", "nslookup", "fqdn")),
            ToolSearchCatalogEntry(ToolId.PING, "Ping", "Send ICMP echo requests", listOf("icmp", "latency")),
            ToolSearchCatalogEntry(ToolId.TRACEROUTE, "Traceroute", "Trace network hops", listOf("tracert", "hops")),
            ToolSearchCatalogEntry(ToolId.HTTPS_CERT, "HTTPS Cert", "Inspect TLS/SSL certificates", listOf("ssl", "tls", "x509")),
            ToolSearchCatalogEntry(ToolId.LAN_SCAN, "LAN Scan", "Discover local hosts", listOf("arp", "subnet")),
            ToolSearchCatalogEntry(ToolId.NTP, "NTP Check", "Check clock offset", listOf("clock", "drift")),
        ),
        settings = listOf(
            SettingSearchCatalogEntry(SettingsDestinationAnchor.PROXY_PAC, "Proxy PAC", "Configure PAC routing", listOf("proxy", "pac")),
            SettingSearchCatalogEntry(SettingsDestinationAnchor.CUSTOM_DNS, "Custom DNS Server", "Override system DNS", listOf("dns", "resolver")),
            SettingSearchCatalogEntry(SettingsDestinationAnchor.TIMEOUTS, "Timeouts", "Adjust operation timeout", listOf("timeout", "seconds")),
        ),
    )

    private val frCatalog = ToolsSearchCatalog(
        tools = listOf(
            ToolSearchCatalogEntry(ToolId.HTTPS_CERT, "Certificat HTTPS", "Inspecter les certificats TLS/SSL", listOf("ssl", "tls", "x509", "certificat")),
            ToolSearchCatalogEntry(ToolId.LAN_SCAN, "Scan LAN", "Découvrir les hôtes sur le réseau local", listOf("arp", "sous-reseau", "decouverte")),
            ToolSearchCatalogEntry(ToolId.NTP, "Test NTP", "Vérifier le décalage d'horloge", listOf("horloge", "derive", "decalage")),
        ),
        settings = listOf(
            SettingSearchCatalogEntry(SettingsDestinationAnchor.TIMEOUTS, "Délais d'expiration", "Ajuster le délai global", listOf("delai", "expiration")),
            SettingSearchCatalogEntry(SettingsDestinationAnchor.LANGUAGE, "Langue", "Changer la langue", listOf("langue", "francais")),
        ),
    )

    @Test
    fun `matches EN keywords across tools and settings`() {
        val ssl = ToolsSearchIndex.search("x509", enCatalog)
        assertEquals(listOf(ToolId.HTTPS_CERT), ssl.tools.map { it.toolId })
        assertNull(ssl.detectedTarget)

        val proxy = ToolsSearchIndex.search("proxy", enCatalog)
        assertEquals(listOf(SettingsDestinationAnchor.PROXY_PAC), proxy.settings.map { it.anchor })
        assertNull(proxy.detectedTarget)

        val dns = ToolsSearchIndex.search("dns", enCatalog)
        assertEquals(listOf(ToolId.DIG), dns.tools.map { it.toolId })
        assertEquals(listOf(SettingsDestinationAnchor.CUSTOM_DNS), dns.settings.map { it.anchor })
    }

    @Test
    fun `matches FR keywords ignoring diacritics`() {
        val delai = ToolsSearchIndex.search("delai", frCatalog)
        assertEquals(listOf(SettingsDestinationAnchor.TIMEOUTS), delai.settings.map { it.anchor })

        val reseau = ToolsSearchIndex.search("réseau", frCatalog)
        assertEquals(listOf(ToolId.LAN_SCAN), reseau.tools.map { it.toolId })

        val derive = ToolsSearchIndex.search("dérive", frCatalog)
        assertEquals(listOf(ToolId.NTP), derive.tools.map { it.toolId })
    }

    @Test
    fun `detects host, IPv4, IPv6, and URL targets`() {
        val domain = ToolsSearchIndex.detectTarget("example.com")
        assertNotNull(domain)
        assertEquals("example.com", domain!!.host)
        assertNull(domain.port)
        assertEquals("https://example.com", domain.normalizedUrl)

        val ipv4 = ToolsSearchIndex.detectTarget("1.1.1.1")
        assertNotNull(ipv4)
        assertEquals("1.1.1.1", ipv4!!.host)

        val ipv6 = ToolsSearchIndex.detectTarget("2001:db8::1")
        assertNotNull(ipv6)
        assertEquals("2001:db8::1", ipv6!!.host)
        assertEquals("https://[2001:db8::1]", ipv6.normalizedUrl)

        val ipv6Port = ToolsSearchIndex.detectTarget("[2001:db8::1]:8443")
        assertNotNull(ipv6Port)
        assertEquals("2001:db8::1", ipv6Port!!.host)
        assertEquals(8443, ipv6Port.port)
        assertEquals("https://[2001:db8::1]:8443", ipv6Port.normalizedUrl)

        val fullUrl = ToolsSearchIndex.detectTarget("https://api.example.com:8443/v1/health")
        assertNotNull(fullUrl)
        assertEquals("api.example.com", fullUrl!!.host)
        assertEquals(8443, fullUrl.port)
        assertEquals("https", fullUrl.scheme)
        assertEquals("https://api.example.com:8443/v1/health", fullUrl.normalizedUrl)
    }

    @Test
    fun `rejects plain search words and invalid hosts`() {
        listOf("", "   ", "proxy", "ssl", "tls", "dns", "-bad.example.com", "example.com:99999", "two words")
            .forEach { raw ->
                assertNull("Expected '$raw' to be rejected as host target", ToolsSearchIndex.detectTarget(raw))
            }
    }

    @Test
    fun `QuickHealthCheckBuilder compiles 4-step bulk launch for example dot com`() {
        val launch = QuickHealthCheckBuilder.compile("example.com")
        assertTrue(launch.autoRun)
        assertEquals("Quick Health Check: example.com", launch.sourceLabel)
        assertEquals(
            linkedMapOf(
                "01_dig" to "dig example.com A AAAA",
                "02_ping" to "ping example.com",
                "03_curl" to "curl -IL https://example.com",
                "04_checkcert" to "checkcert -p 443 example.com",
            ),
            launch.config.commands,
        )

        val customPort = QuickHealthCheckBuilder.compile("https://api.example.com:8443/health")
        assertEquals("curl -IL https://api.example.com:8443/health", customPort.config.commands["03_curl"])
        assertEquals("checkcert -p 8443 api.example.com", customPort.config.commands["04_checkcert"])
    }

    @Test(expected = IllegalArgumentException::class)
    fun `QuickHealthCheckBuilder rejects non-host search word`() {
        QuickHealthCheckBuilder.compile("proxy")
    }
}
