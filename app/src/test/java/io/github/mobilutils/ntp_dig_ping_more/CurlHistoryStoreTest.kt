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
            method = "GET",
            maxTimeSec = 30,
            statusLabel = "HTTP 200",
            proxyUsed = false,
        )
        val sameDifferentTimestamp = base.copy(timestamp = "2026/12/05 18:05:00", statusLabel = "HTTP 500")
        assertTrue(base.hasSameParameters(sameDifferentTimestamp))

        val diffHeaders = base.copy(headersRaw = "X-Pipe: changed")
        assertFalse(base.hasSameParameters(diffHeaders))

        val diffUserAgent = base.copy(userAgent = "OtherUA")
        assertFalse(base.hasSameParameters(diffUserAgent))

        val diffMethod = base.copy(method = "HEAD")
        assertFalse(base.hasSameParameters(diffMethod))

        val diffMaxTime = base.copy(maxTimeSec = 10)
        assertFalse(base.hasSameParameters(diffMaxTime))

        val diffFlag = base.copy(compressed = false)
        assertFalse(base.hasSameParameters(diffFlag))
    }

    @Test
    fun `deserialise handles blank input and MAX_ENTRIES is 5`() {
        assertEquals(5, CurlHistoryStore.MAX_ENTRIES)
        assertTrue(CurlHistoryStore.deserialise("").isEmpty())
        assertTrue(CurlHistoryStore.deserialise("   ").isEmpty())
    }
}
