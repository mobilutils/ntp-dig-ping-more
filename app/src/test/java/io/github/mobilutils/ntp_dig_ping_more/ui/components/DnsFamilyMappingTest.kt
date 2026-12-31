package io.github.mobilutils.ntp_dig_ping_more.ui.components

import io.github.mobilutils.ntp_dig_ping_more.DnsAddressFamily
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsFamilyMappingTest {

    @Test
    fun `fromBooleans maps Auto, IPv4, IPv6 and resolves dual-true conflict to IPv6`() {
        assertEquals(
            DnsAddressFamily.SYSTEM,
            DnsFamilyMapper.fromBooleans(ipv6DnsResolution = false, ipv4DnsResolution = false),
        )
        assertEquals(
            DnsAddressFamily.IPV4_ONLY,
            DnsFamilyMapper.fromBooleans(ipv6DnsResolution = false, ipv4DnsResolution = true),
        )
        assertEquals(
            DnsAddressFamily.IPV6_ONLY,
            DnsFamilyMapper.fromBooleans(ipv6DnsResolution = true, ipv4DnsResolution = false),
        )
        // Conflict fallback matches SettingsViewModel MDM precedence (IPv6 wins over IPv4)
        assertEquals(
            DnsAddressFamily.IPV6_ONLY,
            DnsFamilyMapper.fromBooleans(ipv6DnsResolution = true, ipv4DnsResolution = true),
        )
    }

    @Test
    fun `toBooleans produces mutually exclusive pairs and round-trips cleanly`() {
        assertEquals(false to false, DnsFamilyMapper.toBooleans(DnsAddressFamily.SYSTEM))
        assertEquals(false to true, DnsFamilyMapper.toBooleans(DnsAddressFamily.IPV4_ONLY))
        assertEquals(true to false, DnsFamilyMapper.toBooleans(DnsAddressFamily.IPV6_ONLY))

        DnsAddressFamily.entries.forEach { family ->
            val (ipv6, ipv4) = DnsFamilyMapper.toBooleans(family)
            assertFalse("IPv6 and IPv4 must never both be true", ipv6 && ipv4)
            assertEquals(family, DnsFamilyMapper.fromBooleans(ipv6, ipv4))
        }
    }

    @Test
    fun `applyTo maintains mutual exclusion across all family transitions`() {
        for (start in DnsAddressFamily.entries) {
            for (target in DnsAddressFamily.entries) {
                var (ipv6, ipv4) = DnsFamilyMapper.toBooleans(start)
                DnsFamilyMapper.applyTo(
                    family = target,
                    onIpv6Change = { enabled ->
                        ipv6 = enabled
                        if (enabled) ipv4 = false
                    },
                    onIpv4Change = { enabled ->
                        ipv4 = enabled
                        if (enabled) ipv6 = false
                    },
                )
                assertFalse("Transition $start -> $target must remain mutually exclusive", ipv6 && ipv4)
                assertEquals(
                    "Transition $start -> $target produced ($ipv6, $ipv4)",
                    target,
                    DnsFamilyMapper.fromBooleans(ipv6, ipv4),
                )
            }
        }
    }

    @Test
    fun `ContextMdmLocks derives per-sheet lock flags from ManagedConfig`() {
        val empty = ContextMdmLocks.from(ManagedConfig())
        assertFalse(empty.customDnsLocked)
        assertFalse(empty.dnsFamilyLocked)
        assertFalse(empty.proxyLocked)

        val locked = ContextMdmLocks.from(
            ManagedConfig(
                dnsServer = "10.0.0.53",
                ipv6DnsResolution = true,
                proxyPacUrl = "http://pac.corp.local/proxy.pac",
            )
        )
        assertTrue(locked.customDnsLocked)
        assertTrue(locked.dnsFamilyLocked)
        assertTrue(locked.proxyLocked)

        val enabledFlagOnly = ContextMdmLocks.from(
            ManagedConfig(
                dnsServerEnabled = false,
                ipv4DnsResolution = false,
                proxyEnabled = false,
            )
        )
        assertTrue(enabledFlagOnly.customDnsLocked)
        assertTrue(enabledFlagOnly.dnsFamilyLocked)
        assertTrue(enabledFlagOnly.proxyLocked)
    }
}
