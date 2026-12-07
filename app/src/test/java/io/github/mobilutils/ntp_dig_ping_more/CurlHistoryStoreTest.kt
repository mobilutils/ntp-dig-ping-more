package io.github.mobilutils.ntp_dig_ping_more

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CurlHistoryStoreTest {

    @Test
    fun `hasSameParameters deduplicates only when target, flags, and Advanced fields all match`() {
        val base = CurlHistoryEntry(
            timestamp = "2026/12/05 18:00:00",
            target = "notes.phttp.com/test",
            https = true,
            verbose = true,
            head = false,
            include = false,
            followRedirects = false,
            insecure = false,
            timing = true,
            compressed = true,
            headersRaw = "X-Pipe: a|b\nX-Line: c",
            userAgent = "UA|1\n2",
            statusLabel = "HTTP 200",
            proxyUsed = false,
        )
        val sameDifferentTimestamp = base.copy(timestamp = "2026/12/05 18:05:00", statusLabel = "HTTP 500")
        assertTrue(base.hasSameParameters(sameDifferentTimestamp))

        val diffHeaders = base.copy(headersRaw = "X-Pipe: changed")
        assertFalse(base.hasSameParameters(diffHeaders))

        val diffUserAgent = base.copy(userAgent = "OtherUA")
        assertFalse(base.hasSameParameters(diffUserAgent))

        val diffFlag = base.copy(compressed = false)
        assertFalse(base.hasSameParameters(diffFlag))
    }

    @Test
    fun `hasSameParameters keeps entries with different isIpv6 or proxyUsed`() {
        val base = CurlHistoryEntry(
            timestamp = "2026/12/05 18:00:00",
            target = "notes.phttp.com/test",
            https = true,
            verbose = false,
            head = false,
            include = false,
            followRedirects = false,
            insecure = false,
            timing = false,
            compressed = false,
            headersRaw = "",
            userAgent = "UA",
            statusLabel = "HTTP 200",
            proxyUsed = false,
            isIpv6 = false,
        )
        assertFalse(base.hasSameParameters(base.copy(isIpv6 = true)))
        assertFalse(base.hasSameParameters(base.copy(proxyUsed = true)))
        assertFalse(base.hasSameParameters(base.copy(resolveOption = true)))
        assertFalse(base.hasSameParameters(base.copy(resolveRules = listOf("notes.phttp.com:443:192.168.1.100"))))
        assertTrue(base.hasSameParameters(base.copy(timestamp = "2026/12/05 19:00:00", statusLabel = "HTTP 500")))
    }

    @Test
    fun `CurlHistoryEntry defaults resolveRules to emptyList and preserves order`() {
        val legacyLike = CurlHistoryEntry(
            timestamp = "2026/12/07 21:00:00",
            target = "example.com/api",
            https = true,
            verbose = false,
            head = false,
            include = false,
            followRedirects = false,
            insecure = false,
            timing = false,
            compressed = false,
            headersRaw = "",
            userAgent = "UA",
            statusLabel = "HTTP 200",
        )
        assertTrue(legacyLike.resolveRules.isEmpty())

        val withRules = legacyLike.copy(resolveRules = listOf("example.com:443:192.168.1.100", "*:80:127.0.0.1"))
        assertEquals(2, withRules.resolveRules.size)
        assertFalse(legacyLike.hasSameParameters(withRules))
        assertFalse(withRules.hasSameParameters(withRules.copy(resolveRules = listOf("*:80:127.0.0.1", "example.com:443:192.168.1.100"))))
    }

    @Test
    fun `deserialise handles blank input and MAX_ENTRIES is 5`() {
        assertEquals(5, CurlHistoryStore.MAX_ENTRIES)
        assertTrue(CurlHistoryStore.deserialise("").isEmpty())
        assertTrue(CurlHistoryStore.deserialise("   ").isEmpty())
    }
}
