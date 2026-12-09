package io.github.mobilutils.ntp_dig_ping_more

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SensitiveHeaderHelperTest {

    @Test
    fun `isSensitiveHeaderName flags credentials and keeps diagnostic headers readable`() {
        listOf(
            "Authorization",
            "Proxy-Authorization",
            "Cookie",
            "Set-Cookie",
            "X-Api-Key",
            "Api-Key",
            "X-Vault-Token",
            "X-Client-Secret",
            "X-Session-Id",
            "X-Password",
            "X-Hub-Signature-256",
            "X-Sig",
        ).forEach { name ->
            assertTrue("Expected '$name' to be sensitive", SensitiveHeaderHelper.isSensitiveHeaderName(name))
        }

        listOf(
            "Host",
            "Accept",
            "Accept-Encoding",
            "User-Agent",
            "Content-Type",
            "X-Probe",
            "X-Request-Id",
            "X-Design-System",
            "Cache-Control",
        ).forEach { name ->
            assertFalse("Expected '$name' NOT to be sensitive", SensitiveHeaderHelper.isSensitiveHeaderName(name))
        }
    }

    @Test
    fun `maskRawHeaders masks only sensitive header values`() {
        val raw = "Host: internal.corp\nAuthorization: Bearer super-secret-123\nX-Probe: mobilutils\nX-Api-Key: abcdef"
        val masked = SensitiveHeaderHelper.maskRawHeaders(raw)

        assertEquals(
            "Host: internal.corp\nAuthorization: ••••••\nX-Probe: mobilutils\nX-Api-Key: ••••••",
            masked,
        )
    }

    @Test
    fun `maskRawHeadersInPlace preserves exact string length 1-to-1 for VisualTransformation`() {
        val raw = "X-Probe: ok\nAuthorization: Bearer tok123\nCookie: sid=999"
        val inPlace = SensitiveHeaderHelper.maskRawHeadersInPlace(raw)

        assertEquals(raw.length, inPlace.length)
        assertTrue(inPlace.startsWith("X-Probe: ok\nAuthorization: "))
        assertFalse(inPlace.contains("tok123"))
        assertFalse(inPlace.contains("sid=999"))
        assertTrue(inPlace.contains("••••••"))
    }

    @Test
    fun `maskCurlCommand masks -H and --header variants while keeping non-secret headers and URL intact`() {
        val cmd1 = """curl -v -H "Host: api.corp" -H "Authorization: Bearer my-secret" https://10.0.0.1/health"""
        val masked1 = SensitiveHeaderHelper.maskCurlCommand(cmd1)
        assertTrue(masked1.contains("""-H "Host: api.corp""""))
        assertTrue(masked1.contains("""-H "Authorization: ••••••""""))
        assertFalse(masked1.contains("my-secret"))
        assertTrue(masked1.endsWith("https://10.0.0.1/health"))

        val cmd2 = "curl --header='X-Vault-Token: vault-999' --header 'X-Probe: yes' https://example.com"
        val masked2 = SensitiveHeaderHelper.maskCurlCommand(cmd2)
        assertTrue(masked2.contains("""--header="X-Vault-Token: ••••••""""))
        assertTrue(masked2.contains("--header 'X-Probe: yes'"))
        assertFalse(masked2.contains("vault-999"))

        val nonCurl = "ping -c 4 example.com"
        assertEquals(nonCurl, SensitiveHeaderHelper.maskCurlCommand(nonCurl))
    }

    @Test
    fun `redactBulkActionsJson masks curl secrets and preserves other commands`() {
        val raw = """
            {
              "timeout": 20,
              "run": {
                "ping_gw": "ping -c 2 10.0.0.1",
                "api_health": "curl -H \"Authorization: Bearer topsecret\" -H \"X-Probe: ok\" https://api.corp/health"
              }
            }
        """.trimIndent()

        val redacted = SensitiveHeaderHelper.redactJsonForMdmDisplay("bulk_actions_json", raw)
        assertFalse(redacted.contains("topsecret"))
        assertTrue(redacted.contains("Authorization: [REDACTED]"))
        assertTrue(redacted.contains("X-Probe: ok"))
        assertTrue(redacted.contains("ping -c 2 10.0.0.1"))
    }

    @Test
    fun `redactPresetsJson masks curl preset sensitive headers`() {
        val raw = """
            {
              "schemaVersion": 1,
              "presets": {
                "curl": [
                  {
                    "id": "api-1",
                    "name": "API",
                    "target": "api.corp/health",
                    "headers": {
                      "Authorization": "Bearer secret-abc",
                      "X-Probe": "mobilutils"
                    }
                  }
                ]
              }
            }
        """.trimIndent()

        val redacted = SensitiveHeaderHelper.redactJsonForMdmDisplay("presets_json", raw)
        assertFalse(redacted.contains("secret-abc"))
        assertTrue(redacted.contains("[REDACTED]"))
        assertTrue(redacted.contains("mobilutils"))
    }
}
