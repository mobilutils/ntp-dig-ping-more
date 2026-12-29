package io.github.mobilutils.ntp_dig_ping_more

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PingRepositoryTest {

    private val repo = PingRepository()

    @Test
    fun `buildArgs builds IPv4, IPv6, timeout, and rejects leading hyphen`() {
        assertEquals(
            listOf("ping", "-c", "4", "--", "8.8.8.8"),
            repo.buildArgs("8.8.8.8", isIpv6Target = false, count = 4, perPacketTimeoutSec = 0),
        )
        assertEquals(
            listOf("ping6", "-c", "10", "-W", "2", "--", "2001:4860:4860::8888"),
            repo.buildArgs("2001:4860:4860::8888", isIpv6Target = true, count = 10, perPacketTimeoutSec = 2),
        )
        assertEquals(
            listOf("ping", "-6", "-c", "10", "-W", "2", "--", "2001:4860:4860::8888"),
            repo.buildIpv6FallbackArgs(
                repo.buildArgs("2001:4860:4860::8888", isIpv6Target = true, count = 10, perPacketTimeoutSec = 2),
            ),
        )

        val rejected = runCatching {
            repo.buildArgs("-f", isIpv6Target = false, count = 1)
        }.exceptionOrNull()
        assertTrue(rejected is HostValidationException)
        assertEquals(
            HostValidationFailureReason.LEADING_HYPHEN,
            (rejected as HostValidationException).reason,
        )
    }

    @Test
    fun `computeStatus classifies ALL_SUCCESS, PARTIAL, and ALL_FAILED`() {
        assertEquals(
            PingStatus.ALL_FAILED,
            repo.computeStatus(listOf("PING 8.8.8.8 (8.8.8.8): 56 data bytes", "Request timeout for icmp_seq 0")),
        )
        assertEquals(
            PingStatus.ALL_SUCCESS,
            repo.computeStatus(
                listOf(
                    "64 bytes from 8.8.8.8: icmp_seq=1 ttl=116 time=12.3 ms",
                    "64 bytes from 8.8.8.8: icmp_seq=2 ttl=116 time=11.8 ms",
                ),
            ),
        )
        assertEquals(
            PingStatus.PARTIAL,
            repo.computeStatus(
                listOf(
                    "64 bytes from 8.8.8.8: icmp_seq=1 ttl=116 time=12.3 ms",
                    "Request timeout for icmp_seq 2",
                    "64 bytes from 8.8.8.8: icmp_seq=3 ttl=116 time=11.8 ms",
                ),
            ),
        )
    }

    @Test
    fun `parseOutputMetrics extracts header IP, loss, and RTT summaries`() {
        val partial = repo.parseOutputMetrics(
            listOf(
                "PING example.com (93.184.216.34) 56(84) bytes of data.",
                "64 bytes from 93.184.216.34: icmp_seq=1 ttl=56 time=10.5 ms",
                "4 packets transmitted, 3 received, 25% packet loss, time 3004ms",
                "rtt min/avg/max/mdev = 10.5/12.0/14.2/1.5 ms",
            ),
        )
        assertEquals("93.184.216.34", partial.resolvedIp)
        assertEquals(25.0, partial.packetLossPct!!, 0.001)
        assertEquals("25%", partial.lossLabel)
        assertEquals("10.5/12.0/14.2", partial.rttSummary)

        val single = repo.parseOutputMetrics(listOf("64 bytes from 1.1.1.1: icmp_seq=1 ttl=59 time=7.2 ms"))
        assertNull(single.resolvedIp)
        assertNull(single.packetLossPct)
        assertEquals("7.2", single.rttSummary)
    }
}
