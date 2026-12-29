package io.github.mobilutils.ntp_dig_ping_more

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy

class TlsSupportProxyResolutionTest {

    @Test
    fun `resolveProxyInetAddress resolves unresolved host through HostResolver`() = runTest {
        val expected = InetAddress.getByAddress("proxy.internal", byteArrayOf(10, 0, 0, 1))
        val resolver = mockk<HostResolver>()
        coEvery { resolver.safeActiveDnsServer() } returns null
        coEvery { resolver.resolve("proxy.internal", DnsAddressFamily.SYSTEM) } returns expected

        val unresolved = InetSocketAddress.createUnresolved("proxy.internal", 8080)
        val resolved = TlsSupport.resolveProxyInetAddress(unresolved, resolver, DnsAddressFamily.SYSTEM)

        assertSame(expected, resolved)
        coVerify(exactly = 1) { resolver.resolve("proxy.internal", DnsAddressFamily.SYSTEM) }
    }

    @Test
    fun `resolveProxyInetAddress skips resolver for resolved literal IP matching family`() = runTest {
        val literal = InetAddress.getByName("127.0.0.1") as Inet4Address
        val resolver = mockk<HostResolver>()
        coEvery { resolver.safeActiveDnsServer() } returns DnsServerSpec.parse("1.1.1.1", DnsServerSource.APP_SETTINGS)

        val resolved = TlsSupport.resolveProxyInetAddress(
            InetSocketAddress(literal, 3128),
            resolver,
            DnsAddressFamily.IPV4_ONLY,
        )

        assertSame(literal, resolved)
        coVerify(exactly = 0) { resolver.resolve(any<String>(), any<DnsAddressFamily>()) }
    }

    @Test
    fun `resolveProxyInetAddress re-resolves hostname when custom DNS is active or family mismatches`() = runTest {
        val v4Addr = InetAddress.getByAddress("proxy.example.com", byteArrayOf(192.toByte(), 0, 2, 1)) as Inet4Address
        val v6Addr = InetAddress.getByAddress(
            "proxy.example.com",
            byteArrayOf(0x20, 0x01, 0x0d, 0xb8.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1),
        ) as Inet6Address

        val customDnsResolver = mockk<HostResolver>()
        coEvery { customDnsResolver.safeActiveDnsServer() } returns DnsServerSpec.parse("9.9.9.9", DnsServerSource.APP_SETTINGS)
        coEvery { customDnsResolver.resolve("proxy.example.com", DnsAddressFamily.SYSTEM) } returns v6Addr

        val resCustom = TlsSupport.resolveProxyInetAddress(
            InetSocketAddress(v4Addr, 8080),
            customDnsResolver,
            DnsAddressFamily.SYSTEM,
        )
        assertSame(v6Addr, resCustom)

        val familyResolver = mockk<HostResolver>()
        coEvery { familyResolver.safeActiveDnsServer() } returns null
        coEvery { familyResolver.resolve("proxy.example.com", DnsAddressFamily.IPV6_ONLY) } returns v6Addr

        val socksProxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress(v4Addr, 1080))
        val effective = TlsSupport.resolveSocksProxy(socksProxy, familyResolver, DnsAddressFamily.IPV6_ONLY)
        assertNotSame(socksProxy, effective)
        assertEquals(v6Addr, (effective.address() as InetSocketAddress).address)
        assertEquals(1080, (effective.address() as InetSocketAddress).port)
    }

    @Test
    fun `resolveSocksProxy returns original instance when no re-resolution is needed`() = runTest {
        val v4Addr = InetAddress.getByAddress("127.0.0.1", byteArrayOf(127, 0, 0, 1))
        val resolver = mockk<HostResolver>()
        coEvery { resolver.safeActiveDnsServer() } returns null

        val original = Proxy(Proxy.Type.SOCKS, InetSocketAddress(v4Addr, 1080))
        val effective = TlsSupport.resolveSocksProxy(original, resolver, DnsAddressFamily.IPV4_ONLY)
        assertSame(original, effective)
    }
}
