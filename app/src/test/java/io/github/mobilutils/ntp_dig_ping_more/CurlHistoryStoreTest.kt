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
        assertTrue(base.hasSameParameters(base.copy(timestamp = "2026/12/05 19:00:00", statusLabel = "HTTP 500")))
    }

    @Test
    fun `deserialise handles blank input and MAX_ENTRIES is 5`() {
        assertEquals(5, CurlHistoryStore.MAX_ENTRIES)
        assertTrue(CurlHistoryStore.deserialise("").isEmpty())
        assertTrue(CurlHistoryStore.deserialise("   ").isEmpty())
    }

    @Test
    fun `serialise masks sensitive header values while preserving header names and diagnostic headers`() {
        val entry = CurlHistoryEntry(
            timestamp = "2026/12/28 18:00:00",
            target = "api.corp.internal/v1/health",
            https = true,
            verbose = true,
            head = false,
            include = true,
            followRedirects = false,
            insecure = false,
            timing = true,
            compressed = false,
            headersRaw = "Authorization: Bearer super-secret-jwt\nX-Probe: mobilutils\nX-Api-Key: key-999",
            userAgent = "ntp_dig_ping_more/4.5",
            statusLabel = "HTTP 200",
            proxyUsed = true,
            isIpv6 = true,
        )

        val rawJson = CurlHistoryStore.serialise(listOf(entry))
        assertFalse("Serialized history must not contain bearer secret", rawJson.contains("super-secret-jwt"))
        assertFalse("Serialized history must not contain API key", rawJson.contains("key-999"))
        assertTrue("Non-sensitive diagnostic header value must remain readable", rawJson.contains("mobilutils"))
        assertFalse(CurlHistoryStore.hasUnmaskedSensitiveHeaders(rawJson))

        val roundTripped = CurlHistoryStore.deserialise(rawJson)
        assertEquals(1, roundTripped.size)
        assertEquals(
            "Authorization: ••••••\nX-Probe: mobilutils\nX-Api-Key: ••••••",
            roundTripped.first().headersRaw,
        )
    }

    @Test
    fun `deserialise masks legacy unmasked v4_4 payloads and flags them for on-disk scrubbing`() {
        val legacyRawJson = """
            [
              {
                "timestamp": "2026/12/20 09:30:00",
                "target": "intranet.example.com/login",
                "https": true,
                "headersRaw": "Cookie: session_id=plain-legacy-cookie\nAccept: application/json",
                "userAgent": "ntp_dig_ping_more/4.4",
                "statusLabel": "HTTP 200"
              }
            ]
        """.trimIndent()

        assertTrue(CurlHistoryStore.hasUnmaskedSensitiveHeaders(legacyRawJson))
        val parsed = CurlHistoryStore.deserialise(legacyRawJson)
        assertEquals(1, parsed.size)
        assertEquals(
            "Cookie: ••••••\nAccept: application/json",
            parsed.first().headersRaw,
        )
    }
}
