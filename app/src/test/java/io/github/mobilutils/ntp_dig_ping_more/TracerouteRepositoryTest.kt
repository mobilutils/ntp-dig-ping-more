package io.github.mobilutils.ntp_dig_ping_more

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TracerouteRepositoryTest {

    private val repo = TracerouteRepository()

    @Test
    fun `buildHopArgs builds IPv4, IPv6, and fallback args`() {
        assertEquals(
            listOf("ping", "-c", "1", "-t", "3", "-W", "2", "--", "8.8.8.8"),
            repo.buildHopArgs("8.8.8.8", ttl = 3, isIpv6 = false),
        )
        assertEquals(
            listOf("ping6", "-c", "1", "-t", "5", "-W", "2", "--", "2001:4860:4860::8888"),
            repo.buildHopArgs("2001:4860:4860::8888", ttl = 5, isIpv6 = true),
        )
        assertEquals(
            listOf("ping", "-6", "-c", "1", "-t", "5", "-W", "2", "--", "2001:4860:4860::8888"),
            repo.buildIpv6FallbackArgs("2001:4860:4860::8888", ttl = 5),
        )
    }

    @Test
    fun `probeHop rejects leading hyphen host`() {
        val rejected = runCatching { repo.probeHop("-n", ttl = 1) }.exceptionOrNull()
        assertTrue(rejected is HostValidationException)
    }

    @Test
    fun `parseHopOutput handles TTL exceeded, IPv6 hop limit, destination reply, alt format, and timeout`() {
        val v4Hop = repo.parseHopOutput(1, "From 192.168.1.1 icmp_seq=1 Time to live exceeded", 12L)
        assertEquals(" 1  192.168.1.1  12 ms", v4Hop.displayLine)
        assertTrue(v4Hop.isReachable)
        assertFalse(v4Hop.isDestination)
        assertEquals("192.168.1.1", v4Hop.hopIp)

        val v6Hop = repo.parseHopOutput(2, "From 2001:db8::1: icmp_seq=1 Time exceeded: Hop limit", 24L)
        assertEquals(" 2  2001:db8::1  24 ms", v6Hop.displayLine)
        assertTrue(v6Hop.isReachable)
        assertFalse(v6Hop.isDestination)
        assertEquals("2001:db8::1", v6Hop.hopIp)

        val dstHop = repo.parseHopOutput(3, "64 bytes from 8.8.8.8: icmp_seq=1 ttl=57 time=14.3 ms", 20L)
        assertEquals(" 3  8.8.8.8  14.3 ms", dstHop.displayLine)
        assertTrue(dstHop.isReachable)
        assertTrue(dstHop.isDestination)
        assertEquals("8.8.8.8", dstHop.hopIp)

        val altHop = repo.parseHopOutput(4, "From 10.0.0.1: icmp_seq=1 ttl exceeded", 8L)
        assertEquals(" 4  10.0.0.1  8 ms", altHop.displayLine)
        assertTrue(altHop.isReachable)
        assertFalse(altHop.isDestination)

        val timeout = repo.parseHopOutput(10, "1 packets transmitted, 0 received", 2000L)
        assertEquals("10  * * *", timeout.displayLine)
        assertFalse(timeout.isReachable)
        assertFalse(timeout.isDestination)
        assertNull(timeout.hopIp)
    }

    @Test
    fun `probeHopOverride intercepts probing`() {
        repo.probeHopOverride = { host, ttl ->
            TracerouteRepository.HopResult("$ttl  $host  5 ms", isReachable = true, isDestination = true, hopIp = host)
        }
        val result = repo.probeHop("1.1.1.1", ttl = 2)
        assertEquals("2  1.1.1.1  5 ms", result.displayLine)
        assertTrue(result.isDestination)
    }
}
