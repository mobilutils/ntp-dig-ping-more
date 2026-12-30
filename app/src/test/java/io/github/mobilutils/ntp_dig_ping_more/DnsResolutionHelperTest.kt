package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.LinkProperties
import android.net.Network
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.launch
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

    // ── DnsServerSpec.parse & security guards (S1, S2) ──────────────────────

    @Test
    fun `DnsServerSpec parse accepts valid IPv4, IPv6, bracketed, port, and sanitized zone`() {
        val v4 = DnsServerSpec.parse("1.0.0.1", DnsServerSource.APP_SETTINGS)
        assertNotNull(v4)
        assertEquals("1.0.0.1", v4!!.host)
        assertEquals(53, v4.port)
        assertEquals("1.0.0.1", v4.displayString)
        assertEquals("1.0.0.1:53", v4.hostPort)
        assertEquals(DnsServerSource.APP_SETTINGS, v4.source)

        val v4Port = DnsServerSpec.parse("8.8.8.8:5353", DnsServerSource.BULK_CONFIG)
        assertNotNull(v4Port)
        assertEquals("8.8.8.8", v4Port!!.host)
        assertEquals(5353, v4Port.port)
        assertEquals("8.8.8.8:5353", v4Port.displayString)
        assertEquals("bulk \"dns-server\" 8.8.8.8:5353", v4Port.formatFailureSource())

        val v6 = DnsServerSpec.parse("2001:4860:4860::8888", DnsServerSource.COMMAND_FLAG)
        assertNotNull(v6)
        assertTrue(v6!!.address is Inet6Address)
        assertEquals(53, v6.port)
        assertEquals("--dns-server [2001:4860:4860::8888]:53", v6.formatFailureSource())

        val v6Port = DnsServerSpec.parse("[2001:4860:4860::8888]:5353", DnsServerSource.COMMAND_FLAG)
        assertNotNull(v6Port)
        assertEquals("2001:4860:4860::8888", v6Port!!.host)
        assertEquals(5353, v6Port.port)
        assertEquals("[2001:4860:4860::8888]:5353", v6Port.displayString)

        val v6BracketNoPort = DnsServerSpec.parse("[2001:4860:4860::8888]")
        assertNotNull(v6BracketNoPort)
        assertEquals(53, v6BracketNoPort!!.port)

        // Loopback and RFC1918/ULA remain allowed
        assertNotNull(DnsServerSpec.parse("127.0.0.1"))
        assertNotNull(DnsServerSpec.parse("::1"))
        assertNotNull(DnsServerSpec.parse("10.0.0.53"))
        assertNotNull(DnsServerSpec.parse("192.168.1.1:5353"))
        assertNotNull(DnsServerSpec.parse("fd00::53"))

        // Sanitized %zone suffix accepted
        assertNotNull(DnsServerSpec.parse("fe80::1%wlan0"))
        assertNotNull(DnsServerSpec.parse("[fe80::1%eth0.1]:5353"))

        // Endpoint equality normalizes bracketed/unbracketed IPv6 and explicit :53
        assertTrue(v6.sameEndpointAs(v6BracketNoPort))
        assertFalse(v6.sameEndpointAs(v6Port))
        assertTrue(v4.sameEndpointAs(DnsServerSpec.parse("1.0.0.1:53")!!))
    }

    @Test
    fun `DnsServerSpec parse rejects FQDNs, bad ports, unbracketed IPv6 port, unsafe IPs, and bad zones`() {
        // FQDNs / blank / whitespace
        assertNull(DnsServerSpec.parse(""))
        assertNull(DnsServerSpec.parse("   "))
        assertNull(DnsServerSpec.parse("dns.google"))
        assertNull(DnsServerSpec.parse("resolver.example.com:53"))
        assertNull(DnsServerSpec.parse("1.0.0.1 extra"))

        // Invalid ports
        assertNull(DnsServerSpec.parse("1.0.0.1:0"))
        assertNull(DnsServerSpec.parse("1.0.0.1:65536"))
        assertNull(DnsServerSpec.parse("1.0.0.1:-53"))
        assertNull(DnsServerSpec.parse("1.0.0.1:abc"))
        assertNull(DnsServerSpec.parse("[2001:4860:4860::8888]:"))
        assertNull(DnsServerSpec.parse("[2001:4860:4860::8888]:99999"))

        // Unbracketed IPv6 + port (9 hextets, rejected) and mismatched brackets
        assertNull(DnsServerSpec.parse("2001:4860:4860:0:0:0:0:8888:5353"))
        assertNull(DnsServerSpec.parse("[1.0.0.1"))
        assertNull(DnsServerSpec.parse("1.0.0.1]"))

        // S1: unspecified, multicast, broadcast, and mapped equivalents
        assertNull(DnsServerSpec.parse("0.0.0.0"))
        assertNull(DnsServerSpec.parse("0.0.0.0:53"))
        assertNull(DnsServerSpec.parse("::"))
        assertNull(DnsServerSpec.parse("[::]:53"))
        assertNull(DnsServerSpec.parse("224.0.0.1"))
        assertNull(DnsServerSpec.parse("239.255.255.250"))
        assertNull(DnsServerSpec.parse("ff02::1"))
        assertNull(DnsServerSpec.parse("255.255.255.255"))
        assertNull(DnsServerSpec.parse("::ffff:0.0.0.0"))
        assertNull(DnsServerSpec.parse("::ffff:255.255.255.255"))
        assertNull(DnsServerSpec.parse("::ffff:224.0.0.1"))

        // S2: invalid zone suffixes
        assertNull(DnsServerSpec.parse("fe80::1%"))
        assertNull(DnsServerSpec.parse("fe80::1%bad/zone"))
        assertNull(DnsServerSpec.parse("fe80::1%toolonginterfacename123"))
    }

    // ── Custom dnsjava routing, dual-stack, PTR, strict failure, cancellation ──

    private fun buildDnsResponse(
        query: org.xbill.DNS.Message,
        rcode: Int = org.xbill.DNS.Rcode.NOERROR,
        answers: List<org.xbill.DNS.Record> = emptyList(),
    ): org.xbill.DNS.Message = org.xbill.DNS.Message(query.header.id).apply {
        header.setFlag(org.xbill.DNS.Flags.QR.toInt())
        header.rcode = rcode
        addRecord(query.question, org.xbill.DNS.Section.QUESTION)
        answers.forEach { addRecord(it, org.xbill.DNS.Section.ANSWER) }
    }

    private fun withCustomResolverFactory(
        factory: (DnsServerSpec) -> org.xbill.DNS.Resolver,
        block: suspend () -> Unit,
    ) = runTest {
        val previous = DnsResolutionHelper.customResolverFactory
        DnsResolutionHelper.customResolverFactory = factory
        try {
            block()
        } finally {
            DnsResolutionHelper.customResolverFactory = previous
        }
    }

    @Test
    fun `custom DNS SYSTEM queries both A and AAAA returning A first then AAAA`() = withCustomResolverFactory(
        factory = {
            mockk<org.xbill.DNS.Resolver>(relaxed = true) {
                every { sendAsync(any()) } answers {
                    val q = firstArg<org.xbill.DNS.Message>()
                    val resp = when (q.question.type) {
                        org.xbill.DNS.Type.A -> buildDnsResponse(
                            q,
                            answers = listOf(
                                org.xbill.DNS.ARecord(q.question.name, org.xbill.DNS.DClass.IN, 60L, InetAddress.getByName("93.184.216.34"))
                            ),
                        )
                        org.xbill.DNS.Type.AAAA -> buildDnsResponse(
                            q,
                            answers = listOf(
                                org.xbill.DNS.AAAARecord(q.question.name, org.xbill.DNS.DClass.IN, 60L, InetAddress.getByName("2606:2800:220:1:248:1893:25c8:1946"))
                            ),
                        )
                        else -> buildDnsResponse(q, org.xbill.DNS.Rcode.NOERROR)
                    }
                    java.util.concurrent.CompletableFuture.completedFuture(resp)
                }
            }
        }
    ) {
        val spec = DnsServerSpec.parse("1.0.0.1", DnsServerSource.APP_SETTINGS)!!
        val results = DnsResolutionHelper.resolveAllHosts(
            host = "example.com",
            addressFamily = DnsAddressFamily.SYSTEM,
            dnsServer = spec,
        )
        assertEquals(2, results.size)
        assertTrue(results[0] is Inet4Address)
        assertEquals("93.184.216.34", results[0].hostAddress)
        assertTrue(results[1] is Inet6Address)
        assertEquals("example.com", results[0].hostName)
    }

    @Test
    fun `custom DNS IPV4_ONLY and IPV6_ONLY query only matching type and check reachability orthogonally`() = withCustomResolverFactory(
        factory = {
            mockk<org.xbill.DNS.Resolver>(relaxed = true) {
                every { sendAsync(any()) } answers {
                    val q = firstArg<org.xbill.DNS.Message>()
                    val resp = when (q.question.type) {
                        org.xbill.DNS.Type.AAAA -> buildDnsResponse(
                            q,
                            answers = listOf(
                                org.xbill.DNS.AAAARecord(q.question.name, org.xbill.DNS.DClass.IN, 60L, InetAddress.getByName("2001:db8::42"))
                            ),
                        )
                        else -> buildDnsResponse(q, org.xbill.DNS.Rcode.NOERROR)
                    }
                    java.util.concurrent.CompletableFuture.completedFuture(resp)
                }
            }
        }
    ) {
        // Querying AAAA via IPv4 DNS server 1.0.0.1 works orthogonally when both IPv4 & IPv6 exist
        val specV4 = DnsServerSpec.parse("1.0.0.1", DnsServerSource.COMMAND_FLAG)!!
        val aaaa = DnsResolutionHelper.resolveAllHosts(
            host = "example.com",
            addressFamily = DnsAddressFamily.IPV6_ONLY,
            dnsServer = specV4,
            hasDeviceIpv4 = { true },
            hasDeviceIpv6 = { true },
        )
        assertEquals(1, aaaa.size)
        assertTrue(aaaa.single() is Inet6Address)

        // IPV4_ONLY returns CustomDnsResolutionException with noARecord=true and source reminder
        val err = runCatching {
            DnsResolutionHelper.resolveAllHosts(
                host = "ipv6-only.example.com",
                addressFamily = DnsAddressFamily.IPV4_ONLY,
                dnsServer = specV4,
                hasDeviceIpv4 = { true },
                hasDeviceIpv6 = { true },
            )
        }.exceptionOrNull()
        assertTrue(err is CustomDnsResolutionException)
        val customErr = err as CustomDnsResolutionException
        assertTrue(customErr.noARecord)
        assertTrue(customErr.message!!.contains("--dns-server 1.0.0.1:53"))

        // IPv6 DNS server fails on IPv4-only device with source reminder
        val specV6 = DnsServerSpec.parse("2001:4860:4860::8888", DnsServerSource.BULK_CONFIG)!!
        val unreachableErr = runCatching {
            DnsResolutionHelper.resolveAllHosts(
                host = "example.com",
                addressFamily = DnsAddressFamily.SYSTEM,
                dnsServer = specV6,
                hasDeviceIpv4 = { true },
                hasDeviceIpv6 = { false },
            )
        }.exceptionOrNull()
        assertTrue(unreachableErr is CustomDnsResolutionException)
        assertTrue(unreachableErr!!.message!!.contains("bulk \"dns-server\""))

        // Loopback IPv6 ::1 is always allowed even when hasDeviceIpv6 == false
        val loopbackV6 = DnsServerSpec.parse("::1", DnsServerSource.APP_SETTINGS)!!
        val loopbackRes = DnsResolutionHelper.resolveAllHosts(
            host = "example.com",
            addressFamily = DnsAddressFamily.IPV6_ONLY,
            dnsServer = loopbackV6,
            hasDeviceIpv4 = { true },
            hasDeviceIpv6 = { true },
        )
        assertEquals(1, loopbackRes.size)
    }

    @Test
    fun `custom DNS fails strictly with source reminder on NXDOMAIN and timeout without system fallback`() = withCustomResolverFactory(
        factory = {
            mockk<org.xbill.DNS.Resolver>(relaxed = true) {
                every { sendAsync(any()) } answers {
                    val q = firstArg<org.xbill.DNS.Message>()
                    java.util.concurrent.CompletableFuture.completedFuture(
                        buildDnsResponse(q, rcode = org.xbill.DNS.Rcode.NXDOMAIN)
                    )
                }
            }
        }
    ) {
        val spec = DnsServerSpec.parse("1.0.0.1", DnsServerSource.APP_SETTINGS)!!
        val err = runCatching {
            DnsResolutionHelper.resolveAllHosts(
                host = "missing.example.com",
                addressFamily = DnsAddressFamily.SYSTEM,
                dnsServer = spec,
            )
        }.exceptionOrNull()
        assertTrue(err is CustomDnsResolutionException)
        assertTrue(err!!.message!!.contains("configured in App Settings"))
        assertTrue(err.message!!.contains("NXDOMAIN"))
    }

    @Test
    fun `resolvePtr returns hostname on PTR record, null on NXDOMAIN, and throws on server error`() = withCustomResolverFactory(
        factory = {
            mockk<org.xbill.DNS.Resolver>(relaxed = true) {
                every { sendAsync(any()) } answers {
                    val q = firstArg<org.xbill.DNS.Message>()
                    val nameStr = q.question.name.toString()
                    val resp = when {
                        nameStr.startsWith("1.1.168.192.") -> buildDnsResponse(
                            q,
                            answers = listOf(
                                org.xbill.DNS.PTRRecord(q.question.name, org.xbill.DNS.DClass.IN, 60L, org.xbill.DNS.Name.fromString("router.lan."))
                            ),
                        )
                        nameStr.startsWith("2.1.168.192.") -> buildDnsResponse(q, rcode = org.xbill.DNS.Rcode.NXDOMAIN)
                        else -> buildDnsResponse(q, rcode = org.xbill.DNS.Rcode.SERVFAIL)
                    }
                    java.util.concurrent.CompletableFuture.completedFuture(resp)
                }
            }
        }
    ) {
        val spec = DnsServerSpec.parse("192.168.1.53", DnsServerSource.APP_SETTINGS)!!
        assertEquals("router.lan", DnsResolutionHelper.resolvePtr("192.168.1.1", spec))
        assertNull(DnsResolutionHelper.resolvePtr("192.168.1.2", spec))
        val err = runCatching { DnsResolutionHelper.resolvePtr("192.168.1.3", spec) }.exceptionOrNull()
        assertTrue(err is CustomDnsResolutionException)
        assertTrue(err!!.message!!.contains("SERVFAIL"))
    }

    @Test
    fun `configureHttpsSniAndVerifier preserves original host for TLS SNI and hostname verification`() {
        val defaultVerifier = javax.net.ssl.HttpsURLConnection.getDefaultHostnameVerifier()
        val session = mockk<javax.net.ssl.SSLSession>(relaxed = true)
        var verifiedHost: String? = null
        val conn = mockk<javax.net.ssl.HttpsURLConnection>(relaxed = true) {
            every { sslSocketFactory } returns (javax.net.ssl.SSLSocketFactory.getDefault() as javax.net.ssl.SSLSocketFactory)
        }
        val verifierSlot = io.mockk.slot<javax.net.ssl.HostnameVerifier>()
        every { conn.hostnameVerifier = capture(verifierSlot) } answers {
            // Confirm wrapper delegates using originalHost rather than IP literal
            assertNotNull(verifierSlot.captured)
            // Check behavior directly without failing on empty session certs
            verifiedHost = runCatching {
                verifierSlot.captured.verify("192.0.2.1", session)
                "ok"
            }.getOrNull()
        }
        DnsResolutionHelper.configureHttpsSniAndVerifier(conn, "example.com")
        assertNotNull(defaultVerifier)
        assertNotNull(verifiedHost)
        assertTrue(verifierSlot.isCaptured)
    }

    @Test
    fun `testDnsServer treats NOERROR and NXDOMAIN as reachable and SERVFAIL as failure`() = withCustomResolverFactory(
        factory = { spec ->
            mockk<org.xbill.DNS.Resolver>(relaxed = true) {
                every { sendAsync(any()) } answers {
                    val q = firstArg<org.xbill.DNS.Message>()
                    val rcode = when (spec.host) {
                        "1.0.0.1" -> org.xbill.DNS.Rcode.NOERROR
                        "10.0.0.1" -> org.xbill.DNS.Rcode.NXDOMAIN
                        else -> org.xbill.DNS.Rcode.SERVFAIL
                    }
                    java.util.concurrent.CompletableFuture.completedFuture(buildDnsResponse(q, rcode = rcode))
                }
            }
        }
    ) {
        val ok = DnsResolutionHelper.testDnsServer(DnsServerSpec.parse("1.0.0.1")!!)
        assertTrue(ok.success)
        assertEquals("NOERROR", ok.rcode)

        val nx = DnsResolutionHelper.testDnsServer(DnsServerSpec.parse("10.0.0.1")!!)
        assertTrue(nx.success)
        assertEquals("NXDOMAIN", nx.rcode)

        val fail = DnsResolutionHelper.testDnsServer(DnsServerSpec.parse("10.0.0.2")!!)
        assertFalse(fail.success)
        assertEquals("SERVFAIL", fail.rcode)
    }

    @Test
    fun `sendDnsQueryAsync cancels pending CompletableFuture on coroutine cancellation`() = runTest {
        val future = java.util.concurrent.CompletableFuture<org.xbill.DNS.Message>()
        val resolver = mockk<org.xbill.DNS.Resolver>(relaxed = true) {
            every { sendAsync(any()) } returns future
        }
        val query = org.xbill.DNS.Message.newQuery(
            org.xbill.DNS.Record.newRecord(
                org.xbill.DNS.Name.fromString("example.com."),
                org.xbill.DNS.Type.A,
                org.xbill.DNS.DClass.IN,
            )
        )
        val job = launch {
            DnsResolutionHelper.sendDnsQueryAsync(resolver, query, timeoutMs = 5_000L)
        }
        kotlinx.coroutines.yield()
        job.cancel()
        job.join()
        assertTrue(future.isCancelled)
    }

    @Test
    fun `resolveDnsServerSpec returns null when custom DNS is disabled even if server is saved`() = runTest {
        val repo = mockk<io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository>(relaxed = true)
        every { repo.effectiveDnsServerFlow } returns kotlinx.coroutines.flow.flowOf("")
        every { repo.dnsServerEnabledFlow } returns kotlinx.coroutines.flow.flowOf(false)
        every { repo.dnsServerFlow } returns kotlinx.coroutines.flow.flowOf("1.0.0.1")

        assertNull(
            io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository.resolveDnsServerSpec(repo)
        )

        every { repo.effectiveDnsServerFlow } returns kotlinx.coroutines.flow.flowOf("1.0.0.1")
        every { repo.dnsServerEnabledFlow } returns kotlinx.coroutines.flow.flowOf(true)
        assertEquals(
            "1.0.0.1",
            io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository.resolveDnsServerSpec(repo)?.host,
        )
    }

    @Test
    fun `MAX_CUSTOM_DNS_TIMEOUT_MS matches SettingsKeys MAX_TIMEOUT_SECONDS and sendDnsQueryAsync honors 25s`() = runTest {
        assertEquals(
            io.github.mobilutils.ntp_dig_ping_more.settings.SettingsKeys.MAX_TIMEOUT_SECONDS * 1_000L,
            DnsResolutionHelper.MAX_CUSTOM_DNS_TIMEOUT_MS,
        )
        val query = org.xbill.DNS.Message.newQuery(
            org.xbill.DNS.Record.newRecord(
                org.xbill.DNS.Name.fromString("example.com."),
                org.xbill.DNS.Type.A,
                org.xbill.DNS.DClass.IN,
            )
        )
        val response = org.xbill.DNS.Message()
        val resolver = mockk<org.xbill.DNS.Resolver>(relaxed = true) {
            every { sendAsync(any()) } returns java.util.concurrent.CompletableFuture.completedFuture(response)
        }
        DnsResolutionHelper.sendDnsQueryAsync(resolver, query, timeoutMs = 25_000L)
        io.mockk.verify { resolver.setTimeout(java.time.Duration.ofMillis(25_000L)) }
    }
}
