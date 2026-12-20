package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import io.mockk.unmockkAll
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Unit tests for [BulkConfigParser] using the JVM `org.json` dependency.
 */
class BulkConfigParserTest {

    @Before
    fun setUp() {
        // Skip filesystem existence checks in unit tests unless a test overrides this
        BulkConfigParser.skipFileValidation = true
        BulkConfigParser.appContext = null
    }

    @After
    fun tearDown() {
        unmockkAll()
        BulkConfigParser.skipFileValidation = false
        BulkConfigParser.appContext = null
    }

    private fun parseBulkConfig(json: String): BulkConfig =
        BulkConfigParser.parse(json)

       // ────────────────────────────────────────────────────────────────
       // Tests
       // ────────────────────────────────────────────────────────────────

       @Test
    fun `parseValidConfig returns config with commands`() {
        val json = """
              {
                  "output-file": "/tmp/output.txt",
                  "run": {
                      "cmd1": "ping -c 4 google.com",
                      "cmd2": "dig @1.1.1.1 example.com"
                  }
              }
          """.trimIndent()

        val config = parseBulkConfig(json)

        assertEquals("/tmp/output.txt", config.outputFile)
        assertEquals(2, config.commands.size)
        assertEquals("ping -c 4 google.com", config.commands["cmd1"])
        assertEquals("dig @1.1.1.1 example.com", config.commands["cmd2"])
       }

       @Test
    fun `parseMissingRunKey throws exception`() {
        val json = """
              {
                  "output-file": "/tmp/output.txt"
              }
          """.trimIndent()

        val exception = try {
            parseBulkConfig(json)
            null
           } catch (e: IllegalArgumentException) {
            e
           }

        assertNotNull(exception)
        assertTrue(exception!!.message?.contains("run") == true)
       }

       @Test
    fun `parseEmptyCommands returns empty map`() {
        val json = """
              {
                  "run": {}
              }
          """.trimIndent()

        val config = parseBulkConfig(json)

        assertTrue(config.commands.isEmpty())
        assertNull(config.outputFile)
       }

       @Test
    fun `parseIgnoresBlankCommands`() {
        val json = """
              {
                  "run": {
                      "cmd1": "",
                      "cmd2": "    ",
                      "cmd3": "ping -c 1 example.com"
                  }
              }
          """.trimIndent()

        val config = parseBulkConfig(json)

        assertEquals(1, config.commands.size)
        assertTrue(config.commands.containsKey("cmd3"))
       }

       @Test
    fun `parseMultipleCommands preserves all commands`() {
        val json = """
              {
                  "run": {
                      "cmd1": "ping -c 4 google.com",
                      "cmd2": "ping -c 5 10.0.0.1",
                      "cmd3": "dig @1.1.1.1 cybernews.com",
                      "cmd4": "ntp pool.ntp.org",
                      "cmd5": "port-scan -p 80-443 mobilutils.com",
                      "cmd6": "checkcert -p 443 example.com"
                  }
              }
          """.trimIndent()

        val config = parseBulkConfig(json)

        assertEquals(6, config.commands.size)
       }

       @Test
    fun `parseNoOutputFile returns null outputFile`() {
        val json = """
              {
                  "run": {
                      "cmd1": "ping -c 2 google.com"
                  }
              }
          """.trimIndent()

        val config = parseBulkConfig(json)

        assertNull(config.outputFile)
        assertEquals(1, config.commands.size)
       }

    @Test
    fun `parseTildePath expands tilde when appContext is set`() {
        val mockCtx = mockk<Context>(relaxed = true)
        every { mockCtx.applicationContext.filesDir.absolutePath } returns "/data/user/0/app/files"
        BulkConfigParser.appContext = mockCtx

        val json = """
              {
                  "output-file": "~/Downloads/test-run.txt",
                  "run": {
                      "cmd1": "ping -c 1 example.com"
                  }
              }
          """.trimIndent()

        val config = parseBulkConfig(json)

        assertEquals("/data/user/0/app/files/Downloads/test-run.txt", config.outputFile)
    }

       @Test
    fun `parseNonTildePath returns unchanged`() {
        val json = """
              {
                  "output-file": "/absolute/path/output.txt",
                  "run": {
                      "cmd1": "ping -c 1 example.com"
                  }
              }
          """.trimIndent()

        val config = parseBulkConfig(json)

        assertEquals("/absolute/path/output.txt", config.outputFile)
       }

       @Test
    fun `parseCommandsWithWhitespace trimsValues`() {
        val json = """
              {
                  "run": {
                      "cmd1": "  ping -c 1 example.com   "
                  }
              }
          """.trimIndent()

        val config = parseBulkConfig(json)

        assertEquals("ping -c 1 example.com", config.commands["cmd1"])
       }

       @Test
    fun `parseConfigWithTimeout returns timeoutMs`() {
        val json = """
              {
                  "timeout": 60,
                  "run": {
                      "cmd1": "ping -c 1 example.com"
                  }
              }
          """.trimIndent()

        val config = parseBulkConfig(json)

        assertEquals(60_000L, config.timeoutMs)
       }

       @Test
    fun `parseConfigWithoutTimeout returns null`() {
        val json = """
              {
                  "run": {
                      "cmd1": "ping -c 1 example.com"
                  }
              }
          """.trimIndent()

        val config = parseBulkConfig(json)

        assertNull(config.timeoutMs)
       }

       @Test
    fun `parseConfigWithZeroTimeout returns null`() {
        val json = """
              {
                  "timeout": 0,
                  "run": {
                      "cmd1": "ping -c 1 example.com"
                  }
              }
          """.trimIndent()

        val config = parseBulkConfig(json)

        assertNull(config.timeoutMs)
       }

       @Test
    fun `parseConfigWithNegativeTimeout returns null`() {
        val json = """
              {
                  "timeout": -10,
                  "run": {
                      "cmd1": "ping -c 1 example.com"
                  }
              }
          """.trimIndent()

        val config = parseBulkConfig(json)

        assertNull(config.timeoutMs)
       }

       @Test
    fun `extractCommandTimeoutWithValidValueReturnsMs`() {
        assertEquals(10_000L, BulkConfigParser.extractCommandTimeout("ping -c 4 -t 10 google.com"))
        assertEquals(30_000L, BulkConfigParser.extractCommandTimeout("dig @1.1.1.1 -t 30 example.com"))
        assertEquals(5_000L, BulkConfigParser.extractCommandTimeout("port-scan -p 80 -t 5 host"))
       }

       @Test
    fun `extractCommandTimeoutWithNoTFlagReturnsNull`() {
        assertNull(BulkConfigParser.extractCommandTimeout("ping -c 4 google.com"))
        assertNull(BulkConfigParser.extractCommandTimeout("device-info"))
       }

       @Test
    fun `extractCommandTimeoutWithZeroOrNegativeReturnsNull`() {
        assertNull(BulkConfigParser.extractCommandTimeout("ping -c 4 -t 0 google.com"))
        assertNull(BulkConfigParser.extractCommandTimeout("ping -c 4 -t -5 google.com"))
       }

    @Test
    fun `extractCommandTimeoutWithNonNumericReturnsNull`() {
        assertNull(BulkConfigParser.extractCommandTimeout("ping -c 4 -t abc google.com"))
    }

    @Test
    fun `extractCommandTimeout uses last -t flag when multiple are present`() {
        assertEquals(1_000L, BulkConfigParser.extractCommandTimeout("tracert -t 5 google.com -t 1"))
        assertEquals(25_000L, BulkConfigParser.extractCommandTimeout("tracert -m 10 -t 25 google.com"))
    }

    @Test
    fun `parseMalformedJson throws IllegalArgumentException`() {
        assertThrows<IllegalArgumentException> {
            parseBulkConfig("{ not valid json")
        }
    }


       @Test
    fun `bulkCommandClosed_isSubtypeOfBulkCommandResult`() {
        val result = BulkCommandClosed(
            commandName = "port-scan-test",
            command = "port-scan -p 443 10.0.0.1",
            outputLines = listOf("No open ports found."),
            durationMs = 2000L,
           )

          // Verify it's a valid BulkCommandResult
        assertTrue(result is BulkCommandResult)
        assertEquals("port-scan-test", result.commandName)
        assertEquals("port-scan -p 443 10.0.0.1", result.command)
       }

       @Test
    fun `bulkCommandClosed_containsOutputLinesAndDuration`() {
        val lines = listOf(
              "[2026-04-30 09:53:19] port-scan -p 443 10.0.0.1",
              "[2026-04-30 09:53:19] Status: CLOSED (2004ms)",
              "  No open ports found.",
           )
        val result = BulkCommandClosed(
            commandName = "test",
            command = "port-scan -p 443 10.0.0.1",
            outputLines = lines,
            durationMs = 2004L,
           )

        assertEquals(3, result.outputLines.size)
        assertEquals(2004L, result.durationMs)
        assertTrue(result.outputLines.any { "No open ports found" in it })
       }

       // ────────────────────────────────────────────────────────────────
       // url-proxypac tests
       // ────────────────────────────────────────────────────────────────

       @Test
    fun `parseConfigWithUrlProxyPac returns value`() {
        val json = """
              {
                  "url-proxypac": "http://proxy.corp.com/proxy.pac",
                  "run": {
                      "cmd1": "checkcert -p 443 google.com"
                  }
              }
          """.trimIndent()

        val config = parseBulkConfig(json)

        assertEquals("http://proxy.corp.com/proxy.pac", config.urlProxyPac)
       }

       @Test
    fun `parseConfigWithoutUrlProxyPac returns null`() {
        val json = """
              {
                  "run": {
                      "cmd1": "ping -c 1 example.com"
                  }
              }
          """.trimIndent()

        val config = parseBulkConfig(json)

        assertNull(config.urlProxyPac)
       }

       @Test
    fun `parseConfigWithBlankUrlProxyPac returns null`() {
        val json = """
              {
                  "url-proxypac": "",
                  "run": {
                      "cmd1": "ping -c 1 example.com"
                  }
              }
          """.trimIndent()

        val config = parseBulkConfig(json)

        assertNull(config.urlProxyPac)
       }

       @Test
    fun `parseConfigWithUrlProxyPacAndOtherFields preserves all`() {
        val json = """
              {
                  "output-file": "/tmp/out.txt",
                  "timeout": 30,
                  "url-proxypac": "http://pac.example.org/auto.pac",
                  "run": {
                      "cert": "checkcert -p 443 example.com",
                      "sync": "google-timesync"
                  }
              }
          """.trimIndent()

        val config = parseBulkConfig(json)

        assertEquals("/tmp/out.txt", config.outputFile)
        assertEquals(30_000L, config.timeoutMs)
        assertEquals("http://pac.example.org/auto.pac", config.urlProxyPac)
        assertEquals(2, config.commands.size)
        assertEquals("checkcert -p 443 example.com", config.commands["cert"])
        assertEquals("google-timesync", config.commands["sync"])
       }


        // ────────────────────────────────────────────────────────────────
        // sleep pseudo-command parsing tests
         // ────────────────────────────────────────────────────────────────

         @Test
    fun `parseConfigWithSleepCommand_parsesCorrectly`() {
        val json = """
                {
                    "run": {
                        "wait-5s": "sleep 5"
                    }
                }
            """.trimIndent()

        val config = parseBulkConfig(json)

        assertEquals(1, config.commands.size)
        assertEquals("sleep 5", config.commands["wait-5s"])
       }

         @Test
    fun `parseConfigWithMultipleSleepCommands_parsesAll`() {
        val json = """
                {
                    "run": {
                        "ping-google": "ping -c 3 google.com",
                        "wait-5s": "sleep 5",
                        "dig-example": "dig @8.8.8.8 example.com",
                        "wait-short": "sleep 1"
                    }
                }
            """.trimIndent()

        val config = parseBulkConfig(json)

        assertEquals(4, config.commands.size)
        assertEquals("ping -c 3 google.com", config.commands["ping-google"])
        assertEquals("sleep 5", config.commands["wait-5s"])
        assertEquals("dig @8.8.8.8 example.com", config.commands["dig-example"])
        assertEquals("sleep 1", config.commands["wait-short"])
       }

         @Test
    fun `parseConfigWithMaxSleepValue_parsesCorrectly`() {
        val json = """
                {
                    "run": {
                        "long-wait": "sleep 3600"
                    }
                }
            """.trimIndent()

        val config = parseBulkConfig(json)

        assertEquals(1, config.commands.size)
        assertEquals("sleep 3600", config.commands["long-wait"])
       }

       // ────────────────────────────────────────────────────────────────
       // log-proxy tests
       // ────────────────────────────────────────────────────────────────

       @Test
    fun `parseConfigWithLogProxyTrue returns true`() {
        val json = """
              {
                  "log-proxy": true,
                  "run": {
                      "cmd1": "checkcert -p 443 google.com"
                  }
              }
          """.trimIndent()

        val config = parseBulkConfig(json)

        assertEquals(true, config.logProxy)
       }

       @Test
    fun `parseConfigWithLogProxyFalse returns false`() {
        val json = """
              {
                  "log-proxy": false,
                  "run": {
                      "cmd1": "ping -c 1 example.com"
                  }
              }
          """.trimIndent()

        val config = parseBulkConfig(json)

        assertEquals(false, config.logProxy)
       }

       @Test
    fun `parseConfigWithoutLogProxy returns null`() {
        val json = """
              {
                  "run": {
                      "cmd1": "ping -c 1 example.com"
                  }
              }
          """.trimIndent()

        val config = parseBulkConfig(json)

        assertNull(config.logProxy)
       }

       @Test
    fun `parseConfigWithLogProxyAndOtherFields preserves all`() {
        val json = """
              {
                  "output-file": "/tmp/out.txt",
                  "timeout": 30,
                  "url-proxypac": "http://pac.example.org/auto.pac",
                  "log-proxy": true,
                  "run": {
                      "cert": "checkcert -p 443 example.com",
                      "sync": "google-timesync"
                  }
              }
          """.trimIndent()

        val config = parseBulkConfig(json)

        assertEquals("/tmp/out.txt", config.outputFile)
        assertEquals(30_000L, config.timeoutMs)
        assertEquals("http://pac.example.org/auto.pac", config.urlProxyPac)
        assertEquals(true, config.logProxy)
        assertEquals(2, config.commands.size)
       }

       // ────────────────────────────────────────────────────────────────
       // file-proxypac tests (using mirror parser to avoid Android API deps)
       // ────────────────────────────────────────────────────────────────

       @Test
    fun `parseConfigWithFileProxyPac_returnsPath`() {
        val json = """{
                 "run": { "ping_test": "ping -c 3 google.com" },
                 "file-proxypac": "/sdcard/Downloads/proxy.pac"
             }"""

        val config = parseBulkConfig(json)
        assertEquals("/sdcard/Downloads/proxy.pac", config.fileProxyPac)
       }

       @Test
    fun `parseConfigWithBothUrlAndFileProxyPac_throwsError`() {
        val json = """{
                 "run": { "ping_test": "ping -c 3 google.com" },
                 "url-proxypac": "http://proxy.corp.com/proxy.pac",
                 "file-proxypac": "/sdcard/Downloads/proxy.pac"
             }"""

        assertThrows<IllegalArgumentException> {
            parseBulkConfig(json)
           }
       }

       @Test
    fun `parseConfigWithBlankFileProxyPac_returnsNull`() {
        val json = """{
                 "run": { "ping_test": "ping -c 3 google.com" },
                 "file-proxypac": ""
             }"""

        val config = parseBulkConfig(json)
        assertNull(config.fileProxyPac)
       }

       @Test
    fun `parseConfigWithMissingFileProxyPac_returnsNull`() {
        val json = """{
                 "run": { "ping_test": "ping -c 3 google.com" }
             }"""

        val config = parseBulkConfig(json)
        assertNull(config.fileProxyPac)
       }

       @Test
    fun `parseConfigWithUrlProxyPacAndFileProxyPacPreservesOtherFields_throws`() {
          // Test that mutual exclusion error is thrown, not silent failure
        val json = """{
                 "output-file": "/tmp/test.txt",
                 "url-proxypac": "http://proxy.corp.com/proxy.pac",
                 "file-proxypac": "/sdcard/Downloads/proxy.pac",
                 "log-proxy": true,
                 "run": { "ping_test": "ping -c 3 google.com" }
             }"""

        assertThrows<IllegalArgumentException> {
            parseBulkConfig(json)
           }
       }

       @Test
    fun `parseConfigWithFileProxyPac_andTilde_expands_whenAppContextSet`() {
          // Set appContext for tilde expansion (mirrors BulkConfigParser behavior)
        val mockCtx = mockk<Context>(relaxed = true)
        every { mockCtx.applicationContext.filesDir.absolutePath } returns "/data/user/0/app/files"

        try {
            BulkConfigParser.appContext = mockCtx

            val json = """{
                     "run": { "ping_test": "ping -c 3 google.com" },
                     "file-proxypac": "~/proxy.pac"
                 }"""

            val config = parseBulkConfig(json)
            assertEquals("/data/user/0/app/files/proxy.pac", config.fileProxyPac)
          } finally {
            BulkConfigParser.appContext = null
           }
       }

       @Test
    fun `parseConfigWithFileProxyPac_noTilde_returnsUnchanged`() {
        val json = """{
                 "run": { "ping_test": "ping -c 3 google.com" },
                 "file-proxypac": "/sdcard/Downloads/proxy.pac"
             }"""

        val config = parseBulkConfig(json)
        assertEquals("/sdcard/Downloads/proxy.pac", config.fileProxyPac)
       }

    @Test
    fun `parseConfigWithCommentCommands_parsedCorrectly`() {
        val json = """{
            "output-file": "~/blkacts_res-output.txt",
            "timeout": "421",
            "run": {
                "COMMAND1": "google-timesync",
                "COMMAND2": "comment 'after google timesync'",
                "COMMAND3": "comment \"below will show device informations",
                "COMMAND4": "device-info"
            }
        }"""

        val config = parseBulkConfig(json)
        assertEquals(4, config.commands.size)
        assertEquals("google-timesync", config.commands["COMMAND1"])
        assertEquals("comment 'after google timesync'", config.commands["COMMAND2"])
        assertEquals("comment \"below will show device informations", config.commands["COMMAND3"])
        assertEquals("device-info", config.commands["COMMAND4"])
    }

    @Test
    fun `resolveOutputAsCsv accepts kebab-case key`() {
        assertTrue(BulkConfigParser.resolveOutputAsCsv { if (it == "output-as-csv") true else null })
    }

    @Test
    fun `resolveOutputAsCsv accepts legacy camelCase key`() {
        assertTrue(BulkConfigParser.resolveOutputAsCsv { if (it == "outputAsCsv") true else null })
    }

    @Test
    fun `resolveOutputAsCsv kebab-case wins over camelCase`() {
        val flags = mapOf("output-as-csv" to false, "outputAsCsv" to true)
        assertEquals(false, BulkConfigParser.resolveOutputAsCsv { flags[it] })
    }

    @Test
    fun `resolveOutputAsCsv defaults to false when absent`() {
        assertEquals(false, BulkConfigParser.resolveOutputAsCsv { null })
    }

    @Test
    fun `parse supports valid top-level dns-server and rejects FQDNs or unsafe IPs`() {
        val cfgV4 = parseBulkConfig("""{"dns-server": "1.0.0.1:5353", "run": {"c1": "ping example.com"}}""")
        assertEquals("1.0.0.1:5353", cfgV4.dnsServer)

        val cfgV6 = parseBulkConfig("""{"dns-server": "[2001:4860:4860::8888]:5353", "run": {"c1": "ping example.com"}}""")
        assertEquals("[2001:4860:4860::8888]:5353", cfgV6.dnsServer)

        val cfgBlank = parseBulkConfig("""{"dns-server": "   ", "run": {"c1": "ping example.com"}}""")
        assertNull(cfgBlank.dnsServer)

        listOf("dns.google", "0.0.0.0", "2001:4860:4860:0:0:0:0:8888:5353", "1.0.0.1:70000").forEach { bad ->
            assertThrows<IllegalArgumentException> {
                parseBulkConfig("""{"dns-server": "$bad", "run": {"c1": "ping example.com"}}""")
            }
        }
    }

    @Test
    fun `validateOutputFile allows re-run on existing writable file without deleting it`() {
        val tempDir = java.nio.file.Files.createTempDirectory("bulk_validate_test").toFile()
        try {
            val existing = java.io.File(tempDir, "results.csv")
            existing.writeText("previous run content")

            val res1 = BulkConfigParser.validateOutputFile(existing.absolutePath)
            assertTrue("Expected Valid for existing writable file, got $res1", res1 is BulkConfigParser.OutputFileValidationResult.Valid)
            assertTrue("Existing file must not be deleted", existing.exists())
            assertEquals("previous run content", existing.readText())

            val fresh = java.io.File(tempDir, "fresh.csv")
            val res2 = BulkConfigParser.validateOutputFile(fresh.absolutePath)
            assertTrue("Expected Valid for new writable file, got $res2", res2 is BulkConfigParser.OutputFileValidationResult.Valid)
            assertTrue("Probe file should be cleaned up", !fresh.exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `validateOutputFile blocks canonical path traversal into protected app directories`() {
        val appDataDir = java.nio.file.Files.createTempDirectory("bulk_appdata_test").toFile()
        val filesDir = java.io.File(appDataDir, "files").apply { mkdirs() }
        val mockCtx = mockk<Context>(relaxed = true) {
            every { applicationContext } returns this
            every { this@mockk.filesDir } returns filesDir
        }
        BulkConfigParser.appContext = mockCtx
        try {
            listOf(
                "~/../datastore/settings.preferences_pb",
                "~/../shared_prefs/app.xml",
                "~/../databases/app.db",
                "~/../code_cache/probe.txt",
                "~/../no_backup/state.bin",
                "~/app-logs.log",
                "~/proxypac-logs.txt",
                "~/.running-tasks",
            ).forEach { bad ->
                val res = BulkConfigParser.validateOutputFile(bad)
                assertTrue(
                    "Expected Invalid for protected path '$bad', got $res",
                    res is BulkConfigParser.OutputFileValidationResult.Invalid,
                )
            }
        } finally {
            BulkConfigParser.appContext = null
            appDataDir.deleteRecursively()
        }
    }

       // ────────────────────────────────────────────────────────────────
       // Helper: assertThrows for JUnit 4 compatibility
       // ────────────────────────────────────────────────────────────────

    private inline fun <reified T : Throwable> assertThrows(block: () -> Unit) {
        try {
            block()
            throw AssertionError("Expected ${T::class.java.simpleName} to be thrown")
           } catch (e: Throwable) {
            if (e is T) return
            throw e
           }
        }
}
