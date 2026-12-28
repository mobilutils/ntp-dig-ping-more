package io.github.mobilutils.ntp_dig_ping_more.presets

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.GeneralSecurityException

class PresetHeaderEncryptionTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `PresetStore encrypts sensitive Curl headers at rest and keeps diagnostic headers readable`() {
        val dir = tempFolder.newFolder("encrypted_presets")
        val jsonFile = dir.resolve("personal.json")
        val cipher = AesGcmSecretKeyHeaderCipher(PresetHeaderCipher.generateJvmSecretKey())
        val store = PresetStore(file = jsonFile, headerCipher = cipher)

        val curlPreset = Preset(
            id = "p-api-auth",
            name = "Authenticated API Check",
            feature = PresetFeature.CURL,
            source = PresetSource.LOCAL,
            configuration = CurlPresetConfig(
                target = "api.corp.internal/health",
                https = true,
                options = setOf(CurlOption.VERBOSE, CurlOption.INCLUDE_HEADERS),
                headers = listOf(
                    "Authorization" to "Bearer secret-jwt-token-12345",
                    "X-Api-Key" to "corp-api-key-67890",
                    "Accept" to "application/json",
                ),
                userAgent = "probe/4.5",
            ),
        )

        store.save(listOf(curlPreset))
        // Trigger a second save so personal.json.bak is also populated
        store.save(listOf(curlPreset.copy(description = "Updated description")))

        val diskJson = jsonFile.readText(Charsets.UTF_8)
        val bakJson = store.backupFile.readText(Charsets.UTF_8)

        listOf(diskJson, bakJson).forEach { raw ->
            assertFalse("Secret bearer token must never appear on disk", raw.contains("secret-jwt-token-12345"))
            assertFalse("Secret API key must never appear on disk", raw.contains("corp-api-key-67890"))
            assertTrue("Encrypted header field must be written", raw.contains("\"encryptedValue\""))
            assertTrue("Non-sensitive Accept header value must remain readable", raw.contains("application/json"))
        }

        // Verify JSON structure uses encryptedValue (no plaintext "value" key) for sensitive headers
        val headersArr = JSONObject(diskJson)
            .getJSONObject("presets")
            .getJSONArray("curl")
            .getJSONObject(0)
            .getJSONArray("headers")
        assertEquals(3, headersArr.length())
        val authEntry = headersArr.getJSONObject(0)
        assertEquals("Authorization", authEntry.getString("name"))
        assertFalse(authEntry.has("value"))
        assertTrue(authEntry.getString("encryptedValue").startsWith(PresetHeaderCipher.ENVELOPE_PREFIX))

        val acceptEntry = headersArr.getJSONObject(2)
        assertEquals("Accept", acceptEntry.getString("name"))
        assertEquals("application/json", acceptEntry.getString("value"))
        assertFalse(acceptEntry.has("encryptedValue"))

        // Reload with same key decrypts original header values seamlessly
        val reloaded = PresetStore(file = jsonFile, headerCipher = cipher).load()
        assertEquals(1, reloaded.size)
        val cfg = reloaded.first().configuration as CurlPresetConfig
        assertEquals(
            listOf(
                "Authorization" to "Bearer secret-jwt-token-12345",
                "X-Api-Key" to "corp-api-key-67890",
                "Accept" to "application/json",
            ),
            cfg.headers,
        )
    }

    @Test
    fun `AES-GCM cipher uses fresh random IV per encryption and rejects AAD or ciphertext tampering`() {
        val cipher = AesGcmSecretKeyHeaderCipher(PresetHeaderCipher.generateJvmSecretKey())
        val aad = PresetHeaderCipher.buildHeaderAad("p-1", "Authorization")

        val enc1 = cipher.encrypt("Bearer same-secret", aad)
        val enc2 = cipher.encrypt("Bearer same-secret", aad)
        assertNotEquals("Randomized AES-GCM IV must yield distinct ciphertexts", enc1, enc2)
        assertEquals("Bearer same-secret", cipher.decrypt(enc1, aad))
        assertEquals("Bearer same-secret", cipher.decrypt(enc2, aad))

        // Swapping ciphertext to a different preset ID or different header name must fail GCM tag verification
        val wrongPresetAad = PresetHeaderCipher.buildHeaderAad("p-2", "Authorization")
        val wrongHeaderAad = PresetHeaderCipher.buildHeaderAad("p-1", "X-Probe")
        assertTrue(runCatching { cipher.decrypt(enc1, wrongPresetAad) }.exceptionOrNull() is GeneralSecurityException)
        assertTrue(runCatching { cipher.decrypt(enc1, wrongHeaderAad) }.exceptionOrNull() is GeneralSecurityException)

        // Key invalidation / wrong key degrades gracefully in PresetStore without dropping preset
        val dir = tempFolder.newFolder("wrong_key")
        val jsonFile = dir.resolve("personal.json")
        PresetStore(file = jsonFile, headerCipher = cipher).save(
            listOf(
                Preset(
                    id = "p-1",
                    name = "API",
                    feature = PresetFeature.CURL,
                    source = PresetSource.LOCAL,
                    configuration = CurlPresetConfig(
                        target = "api.example.com",
                        https = true,
                        headers = listOf("Authorization" to "Bearer secret-1", "X-Probe" to "ok"),
                    ),
                )
            )
        )

        val differentKeyCipher = AesGcmSecretKeyHeaderCipher(PresetHeaderCipher.generateJvmSecretKey())
        val loadedAfterKeyLoss = PresetStore(file = jsonFile, headerCipher = differentKeyCipher).load()
        assertEquals(1, loadedAfterKeyLoss.size)
        val degradedCfg = loadedAfterKeyLoss.first().configuration as CurlPresetConfig
        assertEquals(listOf("Authorization" to "", "X-Probe" to "ok"), degradedCfg.headers)
    }

    @Test
    fun `PresetStore transparently migrates legacy plaintext personal_json and personal_json_bak on load, save, and restore`() {
        val dir = tempFolder.newFolder("legacy_migration")
        val jsonFile = dir.resolve("personal.json")
        val bakFile = dir.resolve("personal.json.bak")
        val cipher = AesGcmSecretKeyHeaderCipher(PresetHeaderCipher.generateJvmSecretKey())

        val legacyMainJson = """
            {
              "schemaVersion": 1,
              "presets": {
                "curl": [
                  {
                    "id": "p-legacy-arr",
                    "name": "Legacy Array Preset",
                    "origin": "LOCAL",
                    "target": "api.legacy.corp/v1",
                    "https": true,
                    "headers": [
                      { "name": "Authorization", "value": "Bearer legacy-main-secret" },
                      { "name": "X-Env", "value": "staging" }
                    ]
                  }
                ]
              }
            }
        """.trimIndent()

        val legacyBakJson = """
            {
              "schemaVersion": 1,
              "presets": {
                "curl": [
                  {
                    "id": "p-legacy-obj",
                    "name": "Legacy Object Preset",
                    "origin": "IMPORTED",
                    "target": "api.legacy.corp/v0",
                    "https": true,
                    "headers": {
                      "Cookie": "sid=legacy-bak-cookie",
                      "Accept": "text/plain"
                    }
                  }
                ]
              }
            }
        """.trimIndent()

        jsonFile.writeText(legacyMainJson, Charsets.UTF_8)
        bakFile.writeText(legacyBakJson, Charsets.UTF_8)

        val store = PresetStore(file = jsonFile, headerCipher = cipher)
        val loaded = store.load()

        // 1. In-memory presets retain full working credentials
        assertEquals(1, loaded.size)
        val mainCfg = loaded.first().configuration as CurlPresetConfig
        assertEquals(
            listOf("Authorization" to "Bearer legacy-main-secret", "X-Env" to "staging"),
            mainCfg.headers,
        )

        // 2. Both personal.json AND personal.json.bak were scrubbed and encrypted in-place on disk
        assertFalse(jsonFile.readText(Charsets.UTF_8).contains("legacy-main-secret"))
        assertTrue(jsonFile.readText(Charsets.UTF_8).contains("\"encryptedValue\""))
        assertFalse(bakFile.readText(Charsets.UTF_8).contains("legacy-bak-cookie"))
        assertTrue(bakFile.readText(Charsets.UTF_8).contains("\"encryptedValue\""))

        // 3. Restoring from the migrated .bak recovers the backup preset with decrypted headers
        val restored = store.restoreFromBackup()
        assertEquals(1, restored.size)
        val bakCfg = restored.first().configuration as CurlPresetConfig
        assertEquals(
            listOf("Cookie" to "sid=legacy-bak-cookie", "Accept" to "text/plain"),
            bakCfg.headers,
        )

        // 4. Direct saveBundle over an unmigrated legacy personal.json never copies raw plaintext into .bak
        val dir2 = tempFolder.newFolder("legacy_direct_save")
        val jsonFile2 = dir2.resolve("personal.json")
        jsonFile2.writeText(legacyMainJson, Charsets.UTF_8)
        val store2 = PresetStore(file = jsonFile2, headerCipher = cipher)
        store2.saveBundle(
            presets = listOf(
                Preset(
                    id = "p-new",
                    name = "New Ping",
                    feature = PresetFeature.PING,
                    source = PresetSource.LOCAL,
                    configuration = PingPresetConfig("1.1.1.1"),
                )
            ),
            environments = emptyList(),
        )
        assertFalse(
            "Direct save over legacy file must encrypt .bak rather than copying plaintext",
            store2.backupFile.readText(Charsets.UTF_8).contains("legacy-main-secret"),
        )
    }
}
