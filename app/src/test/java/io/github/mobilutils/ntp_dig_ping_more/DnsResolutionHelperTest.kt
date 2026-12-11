package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.LinkProperties
import android.net.Network
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URL

class DnsResolutionHelperTest {

    @Test
    fun `parseLiteralAddress parses IPv4 literals without DNS`() {
        val addr = DnsResolutionHelper.parseLiteralAddress("192.0.2.42")
        assertTrue(addr is Inet4Address)
        assertEquals("192.0.2.42", addr?.hostAddress)
    }

    @Test
    fun `parseLiteralAddress parses IPv6 literals and bracketed IPv6 without DNS`() {
        val plain = DnsResolutionHelper.parseLiteralAddress("2001:db8::1")
        assertTrue(plain is Inet6Address)
        assertEquals("2001:db8:0:0:0:0:0:1", plain?.hostAddress)

        val bracketed = DnsResolutionHelper.parseLiteralAddress("[2001:4860:4860::8888]")
        assertTrue(bracketed is Inet6Address)
        assertEquals("2001:4860:4860:0:0:0:0:8888", bracketed?.hostAddress)

        val loopback = DnsResolutionHelper.parseLiteralAddress("::1")
        assertTrue(loopback is Inet6Address)
        assertTrue(loopback?.isLoopbackAddress == true)
    }

    @Test
    fun `parseLiteralAddress parses embedded IPv4 in IPv6 literal`() {
        val addr = DnsResolutionHelper.parseLiteralAddress("::ffff:192.0.2.128")
        assertNotNull(addr)
        assertEquals(16, addr!!.address.size)
    }

    @Test
    fun `parseLiteralAddress returns null for hostnames and invalid literals`() {
        assertNull(DnsResolutionHelper.parseLiteralAddress("pool.ntp.org"))
        assertNull(DnsResolutionHelper.parseLiteralAddress("contoso.com"))
        assertNull(DnsResolutionHelper.parseLiteralAddress("999.1.2.3"))
        assertNull(DnsResolutionHelper.parseLiteralAddress("2001::db8::1"))
        assertNull(DnsResolutionHelper.parseLiteralAddress(""))
    }

    @Test
    fun `resolveHost bypasses DNS for IP literals even when forceIpv6 is true`() = runTest {
        val ipv4 = DnsResolutionHelper.resolveHost("127.0.0.1", forceIpv6 = true)
        assertTrue(ipv4 is Inet4Address)
        assertEquals("127.0.0.1", ipv4.hostAddress)

        val ipv6 = DnsResolutionHelper.resolveHost("[2001:db8::99]", forceIpv6 = true)
        assertTrue(ipv6 is Inet6Address)
        assertEquals("2001:db8:0:0:0:0:0:99", ipv6.hostAddress)
    }

    @Test
    fun `isRoutableIpv6 excludes loopback link-local and IPv4`() {
        val ipv4 = InetAddress.getByAddress(byteArrayOf(192.toByte(), 168.toByte(), 1, 1))
        val loopback6 = DnsResolutionHelper.parseLiteralAddress("::1")
        val linkLocal6 = DnsResolutionHelper.parseLiteralAddress("fe80::1")
        val global6 = DnsResolutionHelper.parseLiteralAddress("2001:4860:4860::8888")
        val ula6 = DnsResolutionHelper.parseLiteralAddress("fd00::1")

        assertFalse(DnsResolutionHelper.isRoutableIpv6(ipv4))
        assertFalse(DnsResolutionHelper.isRoutableIpv6(loopback6))
        assertFalse(DnsResolutionHelper.isRoutableIpv6(linkLocal6))
        assertTrue(DnsResolutionHelper.isRoutableIpv6(global6))
        assertTrue(DnsResolutionHelper.isRoutableIpv6(ula6))
    }

    @Test
    fun `rewriteUrlHost brackets IPv6 literal and preserves port and path`() {
        val ipv6 = DnsResolutionHelper.parseLiteralAddress("2001:db8::1")!!
        val original = URL("http://clients2.google.com:8080/time/1/current?foo=bar")
        val rewritten = DnsResolutionHelper.rewriteUrlHost(original, ipv6)

        assertEquals("http://[2001:db8:0:0:0:0:0:1]:8080/time/1/current?foo=bar", rewritten.toString())
    }

    @Test
    fun `buildHostHeader omits default ports and preserves non-default ports`() {
        assertEquals("clients2.google.com", DnsResolutionHelper.buildHostHeader("clients2.google.com", -1, "http"))
        assertEquals("clients2.google.com", DnsResolutionHelper.buildHostHeader("clients2.google.com", 80, "http"))
        assertEquals("clients2.google.com:8080", DnsResolutionHelper.buildHostHeader("clients2.google.com", 8080, "http"))
        assertEquals("example.com", DnsResolutionHelper.buildHostHeader("example.com", 443, "https"))
        assertEquals("example.com:8443", DnsResolutionHelper.buildHostHeader("example.com", 8443, "https"))
    }

    @Test
    fun `resolveHost with ipv4-only ConnectivityManager allows IPv4 literal and rejects FQDN and IPv6 literal`() = runTest {
        val ipv4LinkAddr = mockk<LinkAddress> {
            every { address } returns InetAddress.getByAddress(byteArrayOf(10, 0, 2, 15))
        }
        val linkProps = mockk<LinkProperties> {
            every { linkAddresses } returns listOf(ipv4LinkAddr)
        }
        val network = mockk<Network>()
        val cm = mockk<ConnectivityManager> {
            every { activeNetwork } returns network
            every { getLinkProperties(network) } returns linkProps
        }
        val context = mockk<Context> {
            every { getSystemService(Context.CONNECTIVITY_SERVICE) } returns cm
        }

        // IPv4 literal bypasses both DNS and device IPv6 check
        val literal4 = DnsResolutionHelper.resolveHost("142.250.4.113", forceIpv6 = true, context = context)
        assertTrue(literal4 is Inet4Address)
        assertEquals("142.250.4.113", literal4.hostAddress)

        // FQDN fails with NoIpv6NetworkException
        val fqdnError = runCatching {
            DnsResolutionHelper.resolveHost("google.com", forceIpv6 = true, context = context)
        }.exceptionOrNull()
        assertTrue(fqdnError is NoIpv6NetworkException)
        assertEquals("Device has no routable IPv6 address", fqdnError?.message)

        // IPv6 literal also fails with NoIpv6NetworkException
        val literal6Error = runCatching {
            DnsResolutionHelper.resolveHost("2001:4860:4860::8888", forceIpv6 = true, context = context)
        }.exceptionOrNull()
        assertTrue(literal6Error is NoIpv6NetworkException)
    }

    @Test
    fun `resolveAllHosts bypasses DNS for IP literals and returns list`() = runTest {
        val v4 = DnsResolutionHelper.resolveAllHosts("127.0.0.1", forceIpv6 = false)
        assertEquals(1, v4.size)
        assertEquals("127.0.0.1", v4.first().hostAddress)

        val v6 = DnsResolutionHelper.resolveAllHosts("[2001:db8::1]", forceIpv6 = true)
        assertEquals(1, v6.size)
        assertEquals("2001:db8:0:0:0:0:0:1", v6.first().hostAddress)
    }

    @Test
    fun `extractHostFromInput handles URLs, host-port, bracketed and bare IPv6`() {
        assertEquals("clients2.google.com", DnsResolutionHelper.extractHostFromInput("http://clients2.google.com/time/1/current"))
        assertEquals("2001:db8::1", DnsResolutionHelper.extractHostFromInput("http://[2001:db8::1]:8080/time"))
        assertEquals("2001:db8::1", DnsResolutionHelper.extractHostFromInput("[2001:db8::1]:443"))
        assertEquals("2001:4860:4860::8888", DnsResolutionHelper.extractHostFromInput("2001:4860:4860::8888"))
        assertEquals("192.0.2.1", DnsResolutionHelper.extractHostFromInput("192.0.2.1:8080/api"))
        assertEquals("pool.ntp.org", DnsResolutionHelper.extractHostFromInput("pool.ntp.org"))
    }

    @Test
    fun `isEffectiveIpv6 follows IPv6 literal true, IPv4 literal false, and FQDN forceIpv6`() {
        assertTrue(DnsResolutionHelper.isEffectiveIpv6("2001:4860:4860::8888", forceIpv6 = false))
        assertTrue(DnsResolutionHelper.isEffectiveIpv6("https://[::1]:8443/health", forceIpv6 = false))
        assertFalse(DnsResolutionHelper.isEffectiveIpv6("8.8.8.8", forceIpv6 = true))
        assertFalse(DnsResolutionHelper.isEffectiveIpv6("http://127.0.0.1:8080/test", forceIpv6 = true))
        assertTrue(DnsResolutionHelper.isEffectiveIpv6("pool.ntp.org", forceIpv6 = true))
        assertFalse(DnsResolutionHelper.isEffectiveIpv6("pool.ntp.org", forceIpv6 = false))
    }

    @Test
    fun `isLiteralAddress distinguishes literals from FQDNs`() {
        assertTrue(DnsResolutionHelper.isLiteralAddress("8.8.8.8"))
        assertTrue(DnsResolutionHelper.isLiteralAddress("[2001:db8::1]:443"))
        assertFalse(DnsResolutionHelper.isLiteralAddress("http://clients2.google.com/time/1/current"))
        assertFalse(DnsResolutionHelper.isLiteralAddress("pool.ntp.org"))
    }

    @Test
    fun `isEffectiveForcedIpv4 returns true only for FQDNs under IPV4_ONLY`() {
        assertTrue(DnsResolutionHelper.isEffectiveForcedIpv4("pool.ntp.org", DnsAddressFamily.IPV4_ONLY))
        assertTrue(DnsResolutionHelper.isEffectiveForcedIpv4("https://example.com:8443/path", DnsAddressFamily.IPV4_ONLY))
        assertFalse(DnsResolutionHelper.isEffectiveForcedIpv4("8.8.8.8", DnsAddressFamily.IPV4_ONLY))
        assertFalse(DnsResolutionHelper.isEffectiveForcedIpv4("[2001:db8::1]:443", DnsAddressFamily.IPV4_ONLY))
        assertFalse(DnsResolutionHelper.isEffectiveForcedIpv4("pool.ntp.org", DnsAddressFamily.SYSTEM))
        assertFalse(DnsResolutionHelper.isEffectiveForcedIpv4("pool.ntp.org", DnsAddressFamily.IPV6_ONLY))
    }

    private fun mockContextWithLinkAddresses(addresses: List<InetAddress>): Context {
        val linkAddresses = addresses.map { addr ->
            mockk<LinkAddress> { every { address } returns addr }
        }
        val linkProps = mockk<LinkProperties> {
            every { this@mockk.linkAddresses } returns linkAddresses
        }
        val network = mockk<Network>()
        val cm = mockk<ConnectivityManager> {
            every { activeNetwork } returns network
            every { getLinkProperties(network) } returns linkProps
        }
        return mockk<Context> {
            every { getSystemService(Context.CONNECTIVITY_SERVICE) } returns cm
        }
    }

    @Test
    fun `hasDeviceIpv4Address detects active non-loopback IPv4 and excludes loopback or IPv6-only`() {
        val v4OnlyCtx = mockContextWithLinkAddresses(
            listOf(InetAddress.getByName("192.168.1.25"))
        )
        assertTrue(DnsResolutionHelper.hasDeviceIpv4Address(v4OnlyCtx))

        val v6OnlyCtx = mockContextWithLinkAddresses(
            listOf(InetAddress.getByName("2001:db8::25"))
        )
        assertFalse(DnsResolutionHelper.hasDeviceIpv4Address(v6OnlyCtx))

        val loopbackOnlyCtx = mockContextWithLinkAddresses(
            listOf(InetAddress.getByName("127.0.0.1"))
        )
        assertFalse(DnsResolutionHelper.hasDeviceIpv4Address(loopbackOnlyCtx))
    }

    @Test
    fun `resolveAllHosts with ipv6-only ConnectivityManager allows IPv6 literal and loopback and rejects non-loopback IPv4 and FQDN`() = runTest {
        val ctx = mockContextWithLinkAddresses(
            listOf(InetAddress.getByName("2001:db8::1"))
        )
        // IPv6 literal bypasses DNS and device-IPv4 check
        val literal6 = DnsResolutionHelper.resolveAllHosts(
            context = ctx,
            host = "2001:4860:4860::8888",
            addressFamily = DnsAddressFamily.IPV4_ONLY,
        )
        assertEquals(1, literal6.size)
        assertTrue(literal6.single() is Inet6Address)

        // Loopback IPv4 succeeds
        val loopback4 = DnsResolutionHelper.resolveAllHosts(
            context = ctx,
            host = "127.0.0.1",
            addressFamily = DnsAddressFamily.IPV4_ONLY,
        )
        assertEquals(1, loopback4.size)
        assertTrue(loopback4.single() is Inet4Address)

        // Non-loopback IPv4 literal fails with NoIpv4NetworkException on IPv6-only device
        val literal4Err = runCatching {
            DnsResolutionHelper.resolveAllHosts(
                context = ctx,
                host = "1.1.1.1",
                addressFamily = DnsAddressFamily.IPV4_ONLY,
            )
        }.exceptionOrNull()
        assertTrue(literal4Err is NoIpv4NetworkException)
    }

    @Test(expected = NoIpv4NetworkException::class)
    fun `resolveHost throws NoIpv4NetworkException for FQDN with IPV4_ONLY on IPv6-only device`() = runTest {
        val ctx = mockContextWithLinkAddresses(
            listOf(InetAddress.getByName("2001:db8::1"))
        )
        DnsResolutionHelper.resolveHost(
            context = ctx,
            host = "example.com",
            addressFamily = DnsAddressFamily.IPV4_ONLY,
        )
    }
}
