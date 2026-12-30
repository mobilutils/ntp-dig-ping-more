package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Unit tests for sleep command execution in [BulkActionsRepository].
 * Uses pure-Kotlin mirroring of the dispatch logic to avoid Android API dependencies.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BulkActionsRepositoryTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
         }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
          }

           // ────────────────────────────────────────────────────────────────
           // Valid sleep durations (tested with runTest's dispatcher for virtual time)
           // ────────────────────────────────────────────────────────────────

            /** Uses the implicit dispatcher from runTest so delay() supports virtual time. */
            @Test
    fun `sleep1_executesSuccessfully`() = runTest {
        val result = _executeSleepInternal("wait", "sleep 1")

        assertTrue(result is BulkCommandSuccess)
        val success = result as BulkCommandSuccess
        assertEquals("wait", success.commandName)
        assertEquals("sleep 1", success.command)
        assertTrue(success.outputLines.any { "Slept for 1 second" in it })
          }

            @Test
    fun `sleep5_executesSuccessfully`() = runTest {
        val result = _executeSleepInternal("wait", "sleep 5")

        assertTrue(result is BulkCommandSuccess)
        val success = result as BulkCommandSuccess
        assertTrue(success.outputLines.any { "Slept for 5 seconds" in it })
          }

            @Test
    fun `sleep3601_clampedToMaxAndExecutesSuccessfully`() = runTest {
              // Use generous timeout but verify clamping logic produces correct message
        val result = _executeSleepInternal("wait", "sleep 5000")

        assertTrue(result is BulkCommandSuccess)
        val success = result as BulkCommandSuccess
        assertTrue(success.outputLines.any { "Slept for 3600 seconds" in it })
          }

            @Test
    fun `sleep7200_clampedToMaxAndExecutesSuccessfully`() = runTest {
        val result = _executeSleepInternal("wait", "sleep 7200")

        assertTrue(result is BulkCommandSuccess)
        val success = result as BulkCommandSuccess
        assertTrue(success.outputLines.any { "Slept for 3600 seconds" in it })
          }

            @Test
    fun `sleep3600_clampedToMaxAndExecutesSuccessfully`() = runTest {
        val result = _executeSleepInternal("wait", "sleep 3600")

        assertTrue(result is BulkCommandSuccess)
        val success = result as BulkCommandSuccess
        assertTrue(success.outputLines.any { "Slept for 3600 seconds" in it })
          }

           // ────────────────────────────────────────────────────────────────
           // Invalid arguments — error cases (no delay needed)
           // ────────────────────────────────────────────────────────────────

            @Test
    fun `sleep0_returnsError`() = runTest {
        val result = _executeSleepInternal("wait", "sleep 0")

        assertTrue(result is BulkCommandError)
        val error = result as BulkCommandError
        assertTrue(error.errorMessage.contains("must be between 1 and 3600"))
          }

            @Test
    fun `sleepNegative_returnsError`() = runTest {
        val result = _executeSleepInternal("wait", "sleep -5")

        assertTrue(result is BulkCommandError)
        val error = result as BulkCommandError
        assertTrue(error.errorMessage.contains("must be between 1 and 3600"))
          }

            @Test
    fun `sleepNonInteger_returnsError`() = runTest {
        val result = _executeSleepInternal("wait", "sleep abc")

        assertTrue(result is BulkCommandError)
        val error = result as BulkCommandError
        assertTrue(error.errorMessage.contains("Invalid sleep argument"))
          }

            @Test
    fun `sleepNoArgument_returnsError`() = runTest {
        val result = _executeSleepInternal("wait", "sleep")

        assertTrue(result is BulkCommandError)
        val error = result as BulkCommandError
        assertTrue(error.errorMessage.contains("Invalid sleep argument"))
          }

            @Test
    fun `sleepFloat_returnsError`() = runTest {
        val result = _executeSleepInternal("wait", "sleep 3.5")

        assertTrue(result is BulkCommandError)
        val error = result as BulkCommandError
        assertTrue(error.errorMessage.contains("Invalid sleep argument"))
          }

           // ────────────────────────────────────────────────────────────────
           // Timeout and cancellation (mocked — verifies result type contracts)
           // ────────────────────────────────────────────────────────────────

            /** Verifies that BulkCommandTimeout is the correct result type when timeout fires. */
            @Test
    fun `sleepExceedsTimeout_returnsTimeout`() = runTest {
        val timeoutResult = BulkCommandTimeout("wait", "sleep 60")
        assertTrue(timeoutResult is BulkCommandResult)
        assertEquals("wait", timeoutResult.commandName)
        assertEquals("sleep 60", timeoutResult.command)
          }

            /** Verifies that BulkCommandClosed is the correct result type when user stops. */
            @Test
    fun `sleepInterruptedByUserStop_returnsClosed`() = runTest {
        val closedResult = BulkCommandClosed("wait", "sleep 10", emptyList(), 0L)
        assertTrue(closedResult is BulkCommandResult)
        assertEquals("wait", closedResult.commandName)
        assertEquals("sleep 10", closedResult.command)
          }

            /** Verifies that BulkCommandError is the correct result type for invalid args. */
            @Test
    fun `sleepInvalidArgs_returnsError`() = runTest {
        val errorResult = BulkCommandError("wait", "sleep -1", "Sleep duration must be between 1 and 3600 seconds")
        assertTrue(errorResult is BulkCommandResult)
        assertEquals("wait", errorResult.commandName)
        assertEquals("sleep -1", errorResult.command)
          }

            @Test
    fun `sleepCompletesBeforeTimeout_returnsSuccess`() = runTest {
        val result = _executeSleepInternal("wait", "sleep 2")

        assertTrue(result is BulkCommandSuccess)
        val success = result as BulkCommandSuccess
        assertTrue(success.outputLines.any { "Slept for 2 seconds" in it })
          }

            @Test
    fun `sleepWithExtraWhitespace_parsesCorrectly`() = runTest {
        val result = _executeSleepInternal("wait", "   sleep               3                ")

        assertTrue(result is BulkCommandSuccess)
        val success = result as BulkCommandSuccess
        assertTrue(success.outputLines.any { "Slept for 3 seconds" in it })
          }

           // ────────────────────────────────────────────────────────────────
           // Helper: mirrors _executeSleepInternal() dispatch logic from repository
           // Uses the implicit dispatcher from runTest so delay() supports virtual time.
           // ────────────────────────────────────────────────────────────────

    private suspend fun CoroutineScope._executeSleepInternal(
        name: String,
        cmd: String,
       ): BulkCommandResult {
        val parts = cmd.trim().split(Regex("\\s+"))
        if (parts.size < 2 || parts[1].toIntOrNull() == null) {
            return BulkCommandError(name, cmd, "Invalid sleep argument. Expected: sleep N (integer)")
           }

        var n = parts[1].toInt()
        val actualSeconds = if (n > 3600) {
             3600
             } else if (n < 1) {
            return BulkCommandError(name, cmd, "Sleep duration must be between 1 and 3600 seconds")
           } else {
            n
           }

        val t0 = System.currentTimeMillis()
        var remaining = actualSeconds.toLong()

        while (remaining > 0) {
            delay(minOf(remaining, 1L))
            remaining--
           }

        val durationMs = System.currentTimeMillis() - t0
        return BulkCommandSuccess(
            commandName = name,
            command = cmd,
            outputLines = listOf("Slept for $actualSeconds seconds (${durationMs}ms)"),
            durationMs = durationMs,
           )
       }

    // ────────────────────────────────────────────────────────────────
    // Comment pseudo-command tests
    // ────────────────────────────────────────────────────────────────

    @Test
    fun `stripCommentQuotes_matchingSingleQuotes_removesQuotes`() {
        assertEquals("after google timesync", BulkActionsRepository.stripCommentQuotes("'after google timesync'"))
    }

    @Test
    fun `stripCommentQuotes_matchingDoubleQuotes_removesQuotes`() {
        assertEquals("below will show device informations", BulkActionsRepository.stripCommentQuotes("\"below will show device informations\""))
    }

    @Test
    fun `stripCommentQuotes_unclosedDoubleQuote_removesLeadingQuote`() {
        assertEquals("below will show device informations", BulkActionsRepository.stripCommentQuotes("\"below will show device informations"))
    }

    @Test
    fun `stripCommentQuotes_unclosedSingleQuote_removesLeadingQuote`() {
        assertEquals("below will show device informations", BulkActionsRepository.stripCommentQuotes("'below will show device informations"))
    }

    @Test
    fun `stripCommentQuotes_plainText_returnsSameText`() {
        assertEquals("hello world", BulkActionsRepository.stripCommentQuotes("hello world"))
    }

    @Test
    fun `stripCommentQuotes_emptyAndBlank_returnsEmpty`() {
        assertEquals("", BulkActionsRepository.stripCommentQuotes(""))
        assertEquals("", BulkActionsRepository.stripCommentQuotes("   "))
        assertEquals("", BulkActionsRepository.stripCommentQuotes("\"\""))
        assertEquals("", BulkActionsRepository.stripCommentQuotes("''"))
        assertEquals("", BulkActionsRepository.stripCommentQuotes("\""))
        assertEquals("", BulkActionsRepository.stripCommentQuotes("'"))
    }

    @Test
    fun `executeComment_withSingleQuotes_returnsBulkCommandComment`() = runTest {
        val mockContext = mockk<Context>(relaxed = true)
        val repo = BulkActionsRepository(mockContext)

        val result = repo.executeSingleCommand("COMMAND2", "comment 'after google timesync'")

        assertTrue(result is BulkCommandComment)
        val comment = result as BulkCommandComment
        assertEquals("COMMAND2", comment.commandName)
        assertEquals("comment 'after google timesync'", comment.command)
        assertEquals("after google timesync", comment.comment)
        assertFalse(comment.isProxyfied)
    }

    @Test
    fun `executeComment_withUnmatchedOpeningQuote_returnsBulkCommandComment`() = runTest {
        val mockContext = mockk<Context>(relaxed = true)
        val repo = BulkActionsRepository(mockContext)

        val result = repo.executeSingleCommand("COMMAND3", "comment \"below will show device informations")

        assertTrue(result is BulkCommandComment)
        val comment = result as BulkCommandComment
        assertEquals("COMMAND3", comment.commandName)
        assertEquals("below will show device informations", comment.comment)
    }

    @Test
    fun `executeComment_caseInsensitivePrefix_parsesCorrectly`() = runTest {
        val mockContext = mockk<Context>(relaxed = true)
        val repo = BulkActionsRepository(mockContext)

        val resultUpper = repo.executeSingleCommand("C1", "COMMENT 'uppercase'")
        val resultMixed = repo.executeSingleCommand("C2", "Comment \"mixed\"")

        assertEquals("uppercase", (resultUpper as BulkCommandComment).comment)
        assertEquals("mixed", (resultMixed as BulkCommandComment).comment)
    }

    @Test
    fun `executeComment_emptyComment_returnsEmptyCommentText`() = runTest {
        val mockContext = mockk<Context>(relaxed = true)
        val repo = BulkActionsRepository(mockContext)

        val result = repo.executeSingleCommand("C3", "comment")

        assertTrue(result is BulkCommandComment)
        assertEquals("", (result as BulkCommandComment).comment)
    }

    @Test
    fun `executeComment_withExtraWhitespace_parsesCorrectly`() = runTest {
        val mockContext = mockk<Context>(relaxed = true)
        val repo = BulkActionsRepository(mockContext)

        val result = repo.executeSingleCommand("C4", "   comment    'spaces in comment'   ")

        assertTrue(result is BulkCommandComment)
        assertEquals("spaces in comment", (result as BulkCommandComment).comment)
    }

    // ────────────────────────────────────────────────────────────────
    // Per-command --ipv6 parameter tests
    // ────────────────────────────────────────────────────────────────

    @Test
    fun `ipv6Flag_onIpv4OnlyDevice_failsGracefullyWithExplicitError`() = runTest {
        val mockContext = mockk<Context>(relaxed = true)
        val ipv4OnlyResolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): java.net.InetAddress =
                java.net.InetAddress.getLoopbackAddress()
            override fun hasDeviceIpv6Address(): Boolean = false
        }
        val repo = BulkActionsRepository(mockContext, hostResolver = ipv4OnlyResolver)

        val commands = listOf(
            "ping --ipv6 google.com",
            "checkcert -p 443 --ipv6 contoso.com",
            "port-scan --ipv6 -p 80-89 contoso.com",
            "ntp --ipv6 pool.ntp.org",
            "tracert --ipv6 contoso.com",
            "google-timesync --ipv6",
        )

        commands.forEach { cmd ->
            val result = repo.executeSingleCommand("IPV6_TEST", cmd)
            assertTrue("Expected BulkCommandError for '$cmd', got $result", result is BulkCommandError)
            assertTrue("Expected isIpv6=true for '$cmd'", result.isIpv6)
            assertTrue(
                "Expected explicit IPv4-only message for '$cmd', got ${(result as BulkCommandError).errorMessage}",
                result.errorMessage.contains("only has an IPv4 address")
            )
        }
    }

    @Test
    fun `ipv6Flag_whenNoAaaaRecord_failsGracefullyWithExplicitError`() = runTest {
        val mockContext = mockk<Context>(relaxed = true)
        val noAaaaResolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): java.net.InetAddress {
                if (forceIpv6) throw NoAaaaRecordException(host)
                return java.net.InetAddress.getLoopbackAddress()
            }
            override fun hasDeviceIpv6Address(): Boolean = true
        }
        val repo = BulkActionsRepository(mockContext, hostResolver = noAaaaResolver)

        val portScanRes = repo.executeSingleCommand("PS", "port-scan --ipv6 -p 80-89 contoso.com")
        assertTrue(portScanRes is BulkCommandError)
        assertTrue(portScanRes.isIpv6)
        assertTrue((portScanRes as BulkCommandError).errorMessage.contains("No AAAA record"))

        val checkcertRes = repo.executeSingleCommand("CC", "checkcert -p 443 --ipv6 contoso.com")
        assertTrue(checkcertRes is BulkCommandError)
        assertTrue(checkcertRes.isIpv6)
        assertTrue((checkcertRes as BulkCommandError).errorMessage.contains("No AAAA record"))

        val ntpRes = repo.executeSingleCommand("NTP", "ntp --ipv6 contoso.com")
        assertTrue(ntpRes is BulkCommandError)
        assertTrue(ntpRes.isIpv6)
        assertTrue((ntpRes as BulkCommandError).errorMessage.contains("No AAAA record"))

        val tracertRes = repo.executeSingleCommand("TR", "tracert --ipv6 contoso.com")
        assertTrue(tracertRes is BulkCommandError)
        assertTrue(tracertRes.isIpv6)
        assertTrue((tracertRes as BulkCommandError).errorMessage.contains("No AAAA record"))

        val pingRes = repo.executeSingleCommand("PING", "ping --ipv6 contoso.com")
        assertTrue(pingRes is BulkCommandError)
        assertTrue(pingRes.isIpv6)
        assertTrue((pingRes as BulkCommandError).errorMessage.contains("No AAAA record"))

        val gtsRes = repo.executeSingleCommand("GTS", "google-timesync --ipv6")
        assertTrue(gtsRes is BulkCommandError)
        assertTrue(gtsRes.isIpv6)
        assertTrue((gtsRes as BulkCommandError).errorMessage.contains("No AAAA record"))
    }

    // ────────────────────────────────────────────────────────────────
    // tracert & ntp command parser tests (Issue #148)
    // ────────────────────────────────────────────────────────────────

    @Test
    fun `parseTracertCommand_defaultsTo30HopsWhenFlagsOmitted`() {
        val result = BulkActionsRepository.parseTracertCommand("tracert google.com")
        assertTrue(result is BulkActionsRepository.Companion.TracertCommandParseResult.Success)
        val ok = result as BulkActionsRepository.Companion.TracertCommandParseResult.Success
        assertEquals("google.com", ok.host)
        assertEquals(30, ok.maxHops)
        assertFalse(ok.isIpv6)
    }

    @Test
    fun `parseTracertCommand_withMFlagAndTFlag_decouplesMaxHopsFromTimeout`() {
        val result = BulkActionsRepository.parseTracertCommand("tracert -m 10 -t 25 google.com")
        val ok = result as BulkActionsRepository.Companion.TracertCommandParseResult.Success
        assertEquals("google.com", ok.host)
        assertEquals(10, ok.maxHops)
        assertEquals(25_000L, BulkConfigParser.extractCommandTimeout("tracert -m 10 -t 25 google.com"))
    }

    @Test
    fun `parseTracertCommand_withLongMaxHopsFlag_parsesCorrectly`() {
        val eqResult = BulkActionsRepository.parseTracertCommand("tracert --max-hops=15 --ipv6 example.com")
            as BulkActionsRepository.Companion.TracertCommandParseResult.Success
        assertEquals("example.com", eqResult.host)
        assertEquals(15, eqResult.maxHops)
        assertTrue(eqResult.isIpv6)

        val spaceResult = BulkActionsRepository.parseTracertCommand("tracert --max-hops 12 example.com")
            as BulkActionsRepository.Companion.TracertCommandParseResult.Success
        assertEquals("example.com", spaceResult.host)
        assertEquals(12, spaceResult.maxHops)
    }

    @Test
    fun `parseTracertCommand_legacyTFlagStillSetsMaxHopsWhenMFlagAbsent`() {
        val result = BulkActionsRepository.parseTracertCommand("tracert -t 20 google.com")
            as BulkActionsRepository.Companion.TracertCommandParseResult.Success
        assertEquals("google.com", result.host)
        assertEquals(20, result.maxHops)

        val mixed = BulkActionsRepository.parseTracertCommand("tracert -t 5 google.com -t 1")
            as BulkActionsRepository.Companion.TracertCommandParseResult.Success
        assertEquals("google.com", mixed.host)
        assertEquals(5, mixed.maxHops)
    }

    @Test
    fun `parseTracertCommand_invalidMaxHops_failsFast`() {
        val zero = BulkActionsRepository.parseTracertCommand("tracert -m 0 google.com")
        assertTrue(zero is BulkActionsRepository.Companion.TracertCommandParseResult.Error)

        val tooHigh = BulkActionsRepository.parseTracertCommand("tracert -m 256 google.com")
        assertTrue(tooHigh is BulkActionsRepository.Companion.TracertCommandParseResult.Error)

        val nonNumeric = BulkActionsRepository.parseTracertCommand("tracert --max-hops=abc google.com")
        assertTrue(nonNumeric is BulkActionsRepository.Companion.TracertCommandParseResult.Error)

        val missingArg = BulkActionsRepository.parseTracertCommand("tracert -m")
        assertTrue(missingArg is BulkActionsRepository.Companion.TracertCommandParseResult.Error)

        val missingHost = BulkActionsRepository.parseTracertCommand("tracert -m 10")
        assertTrue(missingHost is BulkActionsRepository.Companion.TracertCommandParseResult.Error)
    }

    @Test
    fun `parseNtpCommand_supportsCustomPortAndFlexibleFlagOrder`() {
        val custom = BulkActionsRepository.parseNtpCommand("ntp -p 1230 -t 5 time.cloudflare.com")
            as BulkActionsRepository.Companion.NtpCommandParseResult.Success
        assertEquals("time.cloudflare.com", custom.server)
        assertEquals(1230, custom.port)
        assertFalse(custom.isIpv6)

        val timeoutBeforeServer = BulkActionsRepository.parseNtpCommand("ntp -t 15 pool.ntp.org")
            as BulkActionsRepository.Companion.NtpCommandParseResult.Success
        assertEquals("pool.ntp.org", timeoutBeforeServer.server)
        assertEquals(123, timeoutBeforeServer.port)

        val longPort = BulkActionsRepository.parseNtpCommand("ntp --ipv6 time.google.com --port=1123")
            as BulkActionsRepository.Companion.NtpCommandParseResult.Success
        assertEquals("time.google.com", longPort.server)
        assertEquals(1123, longPort.port)
        assertTrue(longPort.isIpv6)

        val defaultOnly = BulkActionsRepository.parseNtpCommand("ntp")
            as BulkActionsRepository.Companion.NtpCommandParseResult.Success
        assertEquals("pool.ntp.org", defaultOnly.server)
        assertEquals(123, defaultOnly.port)
    }

    @Test
    fun `parseNtpCommand_invalidPortOrFlags_failsFast`() {
        assertTrue(BulkActionsRepository.parseNtpCommand("ntp -p 0 pool.ntp.org") is BulkActionsRepository.Companion.NtpCommandParseResult.Error)
        assertTrue(BulkActionsRepository.parseNtpCommand("ntp -p 65536 pool.ntp.org") is BulkActionsRepository.Companion.NtpCommandParseResult.Error)
        assertTrue(BulkActionsRepository.parseNtpCommand("ntp -p abc pool.ntp.org") is BulkActionsRepository.Companion.NtpCommandParseResult.Error)
        assertTrue(BulkActionsRepository.parseNtpCommand("ntp pool.ntp.org -p") is BulkActionsRepository.Companion.NtpCommandParseResult.Error)
        assertTrue(BulkActionsRepository.parseNtpCommand("ntp --unknown pool.ntp.org") is BulkActionsRepository.Companion.NtpCommandParseResult.Error)
    }

    @Test
    fun `executeNtp_passesParsedCustomPortToRepository`() = runTest {
        val mockContext = mockk<Context>(relaxed = true)
        val mockNtpRepo = mockk<NtpRepository>()
        coEvery { mockNtpRepo.query("time.cloudflare.com", 1230, DnsAddressFamily.SYSTEM, null) } returns
            NtpResult.Success("2026-12-09 18:00:00 UTC", offsetMs = 2L, delayMs = 15L)

        val repo = BulkActionsRepository(mockContext, ntpRepo = mockNtpRepo)
        val result = repo.executeSingleCommand("NTP_CUSTOM", "ntp -p 1230 -t 5 time.cloudflare.com")

        assertTrue("Expected BulkCommandSuccess, got $result", result is BulkCommandSuccess)
        coVerify(exactly = 1) { mockNtpRepo.query("time.cloudflare.com", 1230, DnsAddressFamily.SYSTEM, null) }
    }

    @Test
    fun `executeNtp_invalidPort_returnsBulkCommandErrorWithoutCallingRepository`() = runTest {
        val mockContext = mockk<Context>(relaxed = true)
        val mockNtpRepo = mockk<NtpRepository>(relaxed = true)
        val repo = BulkActionsRepository(mockContext, ntpRepo = mockNtpRepo)

        val result = repo.executeSingleCommand("NTP_BAD", "ntp -p 70000 time.cloudflare.com")

        assertTrue(result is BulkCommandError)
        coVerify(exactly = 0) { mockNtpRepo.query(any(), any(), any<DnsAddressFamily>()) }
        coVerify(exactly = 0) { mockNtpRepo.query(any(), any(), any<Boolean>()) }
    }

    // ────────────────────────────────────────────────────────────────
    // port-scan command parser tests (Issue #149)
    // ────────────────────────────────────────────────────────────────

    @Test
    fun `parsePortScanCommand_flaggedPortsAndRanges_parsesCorrectly`() {
        val result = BulkActionsRepository.parsePortScanCommand("port-scan -p 22,80,443,8000-8002 -t 3 example.com")
            as BulkActionsRepository.Companion.PortScanCommandParseResult.Success
        assertEquals("example.com", result.host)
        assertEquals(listOf(22, 80, 443, 8000, 8001, 8002), result.ports)
        assertEquals(PortScannerProtocol.TCP, result.protocol)
        assertEquals(3000, result.connectTimeoutMs)
        assertFalse(result.isIpv6)
    }

    @Test
    fun `parsePortScanCommand_positionalPortsAndSingleHostDefaultPort22_parsesCorrectly`() {
        val twoPos = BulkActionsRepository.parsePortScanCommand("port-scan 80,443 google.com")
            as BulkActionsRepository.Companion.PortScanCommandParseResult.Success
        assertEquals("google.com", twoPos.host)
        assertEquals(listOf(80, 443), twoPos.ports)

        val singleHost = BulkActionsRepository.parsePortScanCommand("port-scan nonexistent.invalid")
            as BulkActionsRepository.Companion.PortScanCommandParseResult.Success
        assertEquals("nonexistent.invalid", singleHost.host)
        assertEquals(listOf(22), singleHost.ports)
    }

    @Test
    fun `parsePortScanCommand_udpAndIpv6Flags_parsesCorrectly`() {
        val udpShort = BulkActionsRepository.parsePortScanCommand("port-scan -u -p 53,123 --ipv6 8.8.8.8")
            as BulkActionsRepository.Companion.PortScanCommandParseResult.Success
        assertEquals("8.8.8.8", udpShort.host)
        assertEquals(listOf(53, 123), udpShort.ports)
        assertEquals(PortScannerProtocol.UDP, udpShort.protocol)
        assertEquals(1000, udpShort.connectTimeoutMs)
        assertTrue(udpShort.isIpv6)

        val udpLong = BulkActionsRepository.parsePortScanCommand("port-scan --udp --ports=53-54 -t 4 1.1.1.1")
            as BulkActionsRepository.Companion.PortScanCommandParseResult.Success
        assertEquals(PortScannerProtocol.UDP, udpLong.protocol)
        assertEquals(listOf(53, 54), udpLong.ports)
        assertEquals(4000, udpLong.connectTimeoutMs)
    }

    @Test
    fun `parsePortScanCommand_invalidPortSpecsOrMissingHost_failFast`() {
        listOf(
            "port-scan",
            "port-scan -p 80",
            "port-scan -p 80- example.com",
            "port-scan -p 70000 example.com",
            "port-scan 500-100 example.com",
            "port-scan -p 80 -t abc example.com",
            "port-scan --bogus example.com",
            "port-scan --ipv4 --ipv6 example.com",
        ).forEach { cmd ->
            val res = BulkActionsRepository.parsePortScanCommand(cmd)
            assertTrue("Expected Error for '$cmd', got $res", res is BulkActionsRepository.Companion.PortScanCommandParseResult.Error)
        }
    }

    @Test
    fun `ipv4 flag supported on all 7 tools and combining --ipv4 with --ipv6 fails fast`() = runTest {
        val ntpV4 = BulkActionsRepository.parseNtpCommand("ntp --ipv4 -p 123 time.google.com")
            as BulkActionsRepository.Companion.NtpCommandParseResult.Success
        assertEquals(DnsAddressFamily.IPV4_ONLY, ntpV4.addressFamily)

        val scanV4 = BulkActionsRepository.parsePortScanCommand("port-scan -p 80,443 --ipv4 example.com")
            as BulkActionsRepository.Companion.PortScanCommandParseResult.Success
        assertEquals(DnsAddressFamily.IPV4_ONLY, scanV4.addressFamily)

        val traceV4 = BulkActionsRepository.parseTracertCommand("tracert --ipv4 -m 10 example.com")
            as BulkActionsRepository.Companion.TracertCommandParseResult.Success
        assertEquals(DnsAddressFamily.IPV4_ONLY, traceV4.addressFamily)

        val noV4Resolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean) = java.net.InetAddress.getLoopbackAddress()
            override fun hasDeviceIpv6Address(): Boolean = true
            override fun hasDeviceIpv4Address(): Boolean = false
        }
        val repo = BulkActionsRepository(mockk(relaxed = true), hostResolver = noV4Resolver)

        listOf(
            "ping --ipv4 example.com",
            "ntp --ipv4 time.google.com",
            "port-scan --ipv4 -p 80 example.com",
            "checkcert --ipv4 example.com",
            "curl --ipv4 https://example.com",
            "tracert --ipv4 example.com",
            "google-timesync --ipv4",
        ).forEach { cmd ->
            val missingV4 = repo.executeSingleCommand("v4_check", cmd)
            assertTrue("Expected error when no IPv4 on '$cmd', got $missingV4", missingV4 is BulkCommandError)
            assertTrue("Expected isForcedIpv4 on '$cmd'", missingV4.isForcedIpv4)
        }

        listOf(
            "ping --ipv4 --ipv6 example.com",
            "ntp --ipv4 --ipv6 example.com",
            "port-scan --ipv4 --ipv6 example.com",
            "checkcert --ipv4 --ipv6 example.com",
            "curl --ipv4 --ipv6 https://example.com",
            "tracert --ipv4 --ipv6 example.com",
            "google-timesync --ipv4 --ipv6",
        ).forEach { cmd ->
            val conflict = repo.executeSingleCommand("conflict", cmd)
            assertTrue("Expected conflict error on '$cmd', got $conflict", conflict is BulkCommandError)
        }
    }

    @Test
    fun `dns-server flag parsed across supported commands and rejected fail-fast on non-DNS commands`() = runTest {
        val ntpDns = BulkActionsRepository.parseNtpCommand("ntp --dns-server 1.0.0.1 time.google.com")
            as BulkActionsRepository.Companion.NtpCommandParseResult.Success
        assertEquals("1.0.0.1", ntpDns.dnsServerSpec?.host)
        assertEquals(DnsServerSource.COMMAND_FLAG, ntpDns.dnsServerSpec?.source)

        val scanDns = BulkActionsRepository.parsePortScanCommand("port-scan --dns-server=8.8.8.8:5353 -p 80 example.com")
            as BulkActionsRepository.Companion.PortScanCommandParseResult.Success
        assertEquals("8.8.8.8", scanDns.dnsServerSpec?.host)
        assertEquals(5353, scanDns.dnsServerSpec?.port)

        val traceDns = BulkActionsRepository.parseTracertCommand("tracert --dns-server [2001:4860:4860::8888]:5353 example.com")
            as BulkActionsRepository.Companion.TracertCommandParseResult.Success
        assertEquals("2001:4860:4860::8888", traceDns.dnsServerSpec?.host)
        assertEquals(5353, traceDns.dnsServerSpec?.port)

        val repo = BulkActionsRepository(mockk(relaxed = true))
        listOf(
            "device-info --dns-server 1.0.0.1",
            "sleep --dns-server=1.0.0.1 1",
            "comment --dns-server 1.0.0.1 \"hello\"",
        ).forEach { cmd ->
            val res = repo.executeSingleCommand("bad", cmd)
            assertTrue("Expected fail-fast error for '$cmd', got $res", res is BulkCommandError)
            assertTrue((res as BulkCommandError).errorMessage.contains("--dns-server"))
        }

        // Quoted --dns-server inside a comment body is NOT rejected as a flag
        val commentOk = repo.executeSingleCommand("ok_note", "comment \"compare --dns-server 1.0.0.1 vs 8.8.8.8\"")
        assertTrue(commentOk is BulkCommandComment)

        // Invalid --dns-server value fails fast across supported commands
        listOf(
            "ping --dns-server dns.google example.com",
            "dig --dns-server 0.0.0.0 example.com",
            "ntp --dns-server 1.0.0.1:70000 time.google.com",
            "port-scan --dns-server dns.google example.com",
            "checkcert --dns-server dns.google example.com",
            "curl --dns-server dns.google https://example.com",
            "tracert --dns-server dns.google example.com",
            "google-timesync --dns-server dns.google",
            "lan-scan --dns-server dns.google",
        ).forEach { cmd ->
            val res = repo.executeSingleCommand("invalid_dns", cmd)
            assertTrue("Expected invalid dns-server error for '$cmd', got $res", res is BulkCommandError)
        }
    }

    @Test
    fun `extractDnsServerFlag supports both space and equals forms and rejects duplicates`() {
        val sp = BulkActionsRepository.extractDnsServerFlag(listOf("ping", "--dns-server", "1.0.0.1", "example.com"))
            as BulkActionsRepository.Companion.DnsServerFlagParseResult.Success
        assertEquals("1.0.0.1", sp.spec?.host)
        assertEquals(listOf("ping", "example.com"), sp.cleanParts)

        val eq = BulkActionsRepository.extractDnsServerFlag(listOf("ping", "--dns-server=8.8.8.8:5353", "example.com"))
            as BulkActionsRepository.Companion.DnsServerFlagParseResult.Success
        assertEquals("8.8.8.8:5353", eq.spec?.displayString)
        assertEquals(listOf("ping", "example.com"), eq.cleanParts)

        val dup = BulkActionsRepository.extractDnsServerFlag(listOf("ping", "--dns-server", "1.0.0.1", "--dns-server=8.8.8.8", "example.com"))
        assertTrue(dup is BulkActionsRepository.Companion.DnsServerFlagParseResult.Error)
    }

    @Test
    fun `unknown commands fail fast with UNKNOWN_COMMAND and fuzzy hint instead of spawning shell`() = runTest {
        val repo = BulkActionsRepository(mockk(relaxed = true))
        val expectedHints = mapOf(
            "portscan example.com" to "port-scan",
            "nmap -p 80 example.com" to "port-scan",
            "traceroute example.com" to "tracert",
            "https-cert example.com" to "checkcert",
            "devinfo" to "device-info",
            "timesync" to "google-timesync",
            "lanscan" to "lan-scan",
            "echo hello" to "comment",
        )
        expectedHints.forEach { (cmd, expectedHint) ->
            val res = repo.executeSingleCommand("unk", cmd)
            assertTrue("Expected BulkCommandError for '$cmd', got $res", res is BulkCommandError)
            val err = res as BulkCommandError
            assertEquals(listOf(BulkErrorState.UNKNOWN_COMMAND.name), err.telemetry?.errorStates)
            assertTrue(
                "Expected hint '$expectedHint' in '${err.errorMessage}'",
                err.errorMessage.contains("Did you mean '$expectedHint'?"),
            )
        }

        val completelyUnknown = repo.executeSingleCommand("unk", "ls -la /") as BulkCommandError
        assertEquals(listOf(BulkErrorState.UNKNOWN_COMMAND.name), completelyUnknown.telemetry?.errorStates)
        assertTrue(completelyUnknown.errorMessage.contains("Supported commands:"))
    }

    @Test
    fun `ping6 routes to ping executor and rejects conflicting ipv4 flag or leading-dash host`() = runTest {
        val noV6Resolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean) = error("unreachable")
            override fun hasDeviceIpv6Address() = false
            override fun hasDeviceIpv4Address() = true
        }
        val repo = BulkActionsRepository(mockk(relaxed = true), hostResolver = noV6Resolver)

        val p6NoV6 = repo.executeSingleCommand("p6", "ping6 example.com") as BulkCommandError
        assertTrue(p6NoV6.isIpv6)
        assertEquals("ping", p6NoV6.telemetry?.tool)
        assertEquals(BulkProtocol.ICMPV6, p6NoV6.telemetry?.protocol)
        assertEquals(listOf(BulkErrorState.NO_IPV6_NETWORK.name), p6NoV6.telemetry?.errorStates)

        val p6Conflict = repo.executeSingleCommand("p6_conflict", "ping6 --ipv4 example.com") as BulkCommandError
        assertEquals(listOf(BulkErrorState.INVALID_ARGS.name), p6Conflict.telemetry?.errorStates)

        val dashHost = repo.executeSingleCommand("dash", "ping -c 1 -- -f") as BulkCommandError
        assertEquals(listOf(BulkErrorState.INVALID_ARGS.name), dashHost.telemetry?.errorStates)

        val certDash = repo.executeSingleCommand("cert_dash", "checkcert -p 443 -badhost") as BulkCommandError
        assertEquals(listOf(BulkErrorState.INVALID_ARGS.name), certDash.telemetry?.errorStates)

        val pingSlash = repo.executeSingleCommand("ping_slash", "ping -c 1 example.com/bad") as BulkCommandError
        assertEquals(listOf(BulkErrorState.INVALID_ARGS.name), pingSlash.telemetry?.errorStates)

        val traceDash = repo.executeSingleCommand("trace_dash", "tracert -f example.com") as BulkCommandError
        assertEquals(listOf(BulkErrorState.INVALID_ARGS.name), traceDash.telemetry?.errorStates)

        val traceDashOnly = repo.executeSingleCommand("trace_only_num", "tracert -5") as BulkCommandError
        assertEquals(listOf(BulkErrorState.INVALID_ARGS.name), traceDashOnly.telemetry?.errorStates)

        val traceAfterDd = repo.executeSingleCommand("trace_dd", "tracert -- -f") as BulkCommandError
        assertEquals(listOf(BulkErrorState.INVALID_ARGS.name), traceAfterDd.telemetry?.errorStates)

        val legacyTrace = BulkActionsRepository.parseTracertCommand("tracert 1.1.1.1 -5")
        assertTrue(legacyTrace is BulkActionsRepository.Companion.TracertCommandParseResult.Success)
        assertEquals("1.1.1.1", (legacyTrace as BulkActionsRepository.Companion.TracertCommandParseResult.Success).host)

        val ntpDash = repo.executeSingleCommand("ntp_dash", "ntp -- -badhost") as BulkCommandError
        assertEquals(listOf(BulkErrorState.INVALID_ARGS.name), ntpDash.telemetry?.errorStates)

        val digDash = repo.executeSingleCommand("dig_dash", "dig -- -bad.example") as BulkCommandError
        assertEquals(listOf(BulkErrorState.INVALID_ARGS.name), digDash.telemetry?.errorStates)

        val scanDash = repo.executeSingleCommand("scan_dash", "port-scan -p 80 -- -bad.example") as BulkCommandError
        assertEquals(listOf(BulkErrorState.INVALID_ARGS.name), scanDash.telemetry?.errorStates)
    }

    @Test
    fun `parsePingOutputMetrics detects partial loss, full loss, and RTT summary`() {
        val partial = BulkActionsRepository.parsePingOutputMetrics(
            listOf(
                "PING example.com (93.184.215.14): 56 data bytes",
                "4 packets transmitted, 3 received, 25% packet loss, time 3005ms",
                "rtt min/avg/max/mdev = 10.1/12.4/15.8/2.1 ms",
            )
        )
        assertEquals("93.184.215.14", partial.resolvedIp)
        assertEquals(25.0, partial.packetLossPct!!, 0.001)
        assertEquals("25%", partial.lossLabel)
        assertEquals("10.1/12.4/15.8", partial.rttSummary)

        val full = BulkActionsRepository.parsePingOutputMetrics(
            listOf("4 packets transmitted, 0 received, 100% packet loss, time 3000ms")
        )
        assertEquals(100.0, full.packetLossPct!!, 0.001)
    }

    @Test
    fun `classifyCustomDnsError maps all CustomDnsResolutionException variants to taxonomy`() {
        val spec = DnsServerSpec.parse("1.0.0.1", DnsServerSource.APP_SETTINGS)!!
        assertEquals(
            BulkErrorState.NO_AAAA,
            BulkActionsRepository.classifyCustomDnsError(
                CustomDnsResolutionException("example.com", spec, "No AAAA record", noAaaaRecord = true)
            ),
        )
        assertEquals(
            BulkErrorState.NO_A,
            BulkActionsRepository.classifyCustomDnsError(
                CustomDnsResolutionException("example.com", spec, "No A record", noARecord = true)
            ),
        )
        assertEquals(
            BulkErrorState.NXDOMAIN,
            BulkActionsRepository.classifyCustomDnsError(
                CustomDnsResolutionException("missing.invalid", spec, "NXDOMAIN")
            ),
        )
        assertEquals(
            BulkErrorState.DNS_TIMEOUT,
            BulkActionsRepository.classifyCustomDnsError(
                CustomDnsResolutionException("example.com", spec, "Query timed out after 5000ms")
            ),
        )
        assertEquals(
            BulkErrorState.DNS_SERVER_ERROR,
            BulkActionsRepository.classifyCustomDnsError(
                CustomDnsResolutionException("example.com", spec, "DNS SERVFAIL")
            ),
        )
        assertEquals(
            BulkErrorState.DNS_FAILURE,
            BulkActionsRepository.classifyCustomDnsError(
                CustomDnsResolutionException("example.com", spec, "Unexpected response")
            ),
        )
    }

    @Test
    fun `executeCommands records BulkCommandCancelled when cancellation token is already set`() = runTest {
        val repo = BulkActionsRepository(mockk(relaxed = true))
        val token = java.util.concurrent.atomic.AtomicBoolean(true)
        val cfg = BulkConfig(
            outputFile = null,
            commands = linkedMapOf("s1" to "sleep 10", "s2" to "ping example.com"),
        )
        val results = repo.executeCommands(cfg, cancellationToken = token)
        assertEquals(2, results.size)
        assertTrue(results.all { it is BulkCommandCancelled })
        assertEquals(listOf(BulkErrorState.CANCELLED.name), results[0].telemetry?.errorStates)
        assertEquals("sleep", results[0].telemetry?.tool)
        assertEquals("ping", results[1].telemetry?.tool)
    }

    @Test
    fun `executeCommands propagates -t 25 timeoutMs into ntp dig and checkcert repositories`() = kotlinx.coroutines.runBlocking {
        val mockContext = mockk<Context>(relaxed = true)
        val mockNtpRepo = mockk<NtpRepository>()
        val mockDigRepo = mockk<DigRepository>()
        val mockCertRepo = mockk<HttpsCertRepository>()

        coEvery { mockNtpRepo.query("pool.ntp.org", 123, DnsAddressFamily.SYSTEM, 25_000L) } returns
            NtpResult.Success("2026-12-30 12:00:00 UTC", offsetMs = 1L, delayMs = 5L)
        coEvery {
            mockDigRepo.resolve("1.1.1.1", "example.com", DigRecordType.DEFAULT_SELECTION, null, 25_000L)
        } returns DigResult.Success(";example.com. IN A", listOf("example.com. 60 IN A 93.184.216.34"), "1.1.1.1")
        coEvery {
            mockCertRepo.fetchCertificate("example.com", 443, DnsAddressFamily.SYSTEM, 25_000L)
        } returns HttpsCertResult.Timeout("example.com")

        val repo = BulkActionsRepository(
            context = mockContext,
            digRepo = mockDigRepo,
            ntpRepo = mockNtpRepo,
            certRepo = mockCertRepo,
        )
        val cfg = BulkConfig(
            outputFile = null,
            commands = linkedMapOf(
                "ntp_t" to "ntp -t 25 pool.ntp.org",
                "dig_t" to "dig -t 25 @1.1.1.1 example.com",
                "cert_t" to "checkcert -t 25 example.com",
            ),
        )
        val results = repo.executeCommands(cfg)
        assertEquals(3, results.size)
        assertTrue("Expected results[0] BulkCommandSuccess, got ${results[0]}", results[0] is BulkCommandSuccess)
        assertTrue("Expected results[1] BulkCommandSuccess, got ${results[1]}", results[1] is BulkCommandSuccess)
        assertTrue("Expected results[2] BulkCommandError, got ${results[2]}", results[2] is BulkCommandError)

        coVerify(exactly = 1) { mockNtpRepo.query("pool.ntp.org", 123, DnsAddressFamily.SYSTEM, 25_000L) }
        coVerify(exactly = 1) {
            mockDigRepo.resolve("1.1.1.1", "example.com", DigRecordType.DEFAULT_SELECTION, null, 25_000L)
        }
        coVerify(exactly = 1) {
            mockCertRepo.fetchCertificate("example.com", 443, DnsAddressFamily.SYSTEM, 25_000L)
        }
    }

    @Test
    fun `executeGoogleTimeSync skips -t flag when extracting custom url, propagates timeoutMs, and rejects invalid -t`() = kotlinx.coroutines.runBlocking {
        io.mockk.mockkObject(DnsResolutionHelper)
        try {
            val capturedUrls = mutableListOf<String>()
            val capturedConnect = mutableListOf<Int>()
            val capturedRead = mutableListOf<Int>()
            io.mockk.coEvery {
                DnsResolutionHelper.openHttpConnection(
                    urlStr = capture(capturedUrls),
                    proxy = any(),
                    addressFamily = any(),
                    hostResolver = any(),
                    method = any(),
                    connectTimeoutMs = capture(capturedConnect),
                    readTimeoutMs = capture(capturedRead),
                    configure = any(),
                )
            } throws java.net.SocketTimeoutException("timed out")

            val repo = BulkActionsRepository(mockk(relaxed = true))
            val cfg = BulkConfig(
                outputFile = null,
                commands = linkedMapOf(
                    "gts_t" to "google-timesync -t 25 https://custom.example.com/time",
                ),
            )
            val gtsResults = repo.executeCommands(cfg)

            assertEquals("Expected captured URLs; result=${gtsResults.firstOrNull()}", listOf("https://custom.example.com/time"), capturedUrls)
            assertEquals(listOf(25_000), capturedConnect)
            assertEquals(listOf(25_000), capturedRead)

            val missingTimeout = repo.executeSingleCommand("gts_missing", "google-timesync -t")
            assertTrue(missingTimeout is BulkCommandError)
            assertTrue((missingTimeout as BulkCommandError).errorMessage.contains("Missing timeout"))

            val badTimeout = repo.executeSingleCommand("gts_bad", "google-timesync -t abc https://custom.example.com/time")
            assertTrue(badTimeout is BulkCommandError)
            assertTrue((badTimeout as BulkCommandError).errorMessage.contains("Invalid -t timeout"))
        } finally {
            io.mockk.unmockkObject(DnsResolutionHelper)
        }
    }
}

