package io.github.mobilutils.ntp_dig_ping_more.logging

import io.github.mobilutils.ntp_dig_ping_more.GoogleTimeSyncRepository
import io.github.mobilutils.ntp_dig_ping_more.HostResolver
import io.github.mobilutils.ntp_dig_ping_more.HttpsCertRepository
import io.github.mobilutils.ntp_dig_ping_more.NoAaaaRecordException
import io.github.mobilutils.ntp_dig_ping_more.NtpRepository
import io.github.mobilutils.ntp_dig_ping_more.PingHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.PingViewModel
import io.github.mobilutils.ntp_dig_ping_more.PortScannerHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.PortScannerViewModel
import io.github.mobilutils.ntp_dig_ping_more.TracerouteHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.TracerouteViewModel
import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyPacLogger
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicLong

@OptIn(ExperimentalCoroutinesApi::class)
class AppLoggerTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var tempDir: File
    private lateinit var logFile: File
    private lateinit var logger: AppLogger

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        AppLogger.resetInstance()
        ProxyPacLogger.resetInstance()
        tempDir = File(System.getProperty("java.io.tmpdir"), "app-logger-test-${System.nanoTime()}")
        tempDir.mkdirs()
        logFile = File(tempDir, "app-logs.log")
        logger = AppLogger(logFile = logFile, loadExistingOnInit = false)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        AppLogger.resetInstance()
        ProxyPacLogger.resetInstance()
        tempDir.deleteRecursively()
    }

    @Test
    fun `default configuration enables INFO WARN ERROR and skips DEBUG`() = runTest {
        assertTrue(logger.enabled)
        assertFalse(logger.verboseEnabled)

        logger.d(LogCategory.DNS, "debug_hidden")
        logger.i(LogCategory.DNS, "info_shown")
        logger.w(LogCategory.DNS, "warn_shown")
        logger.e(LogCategory.DNS, "error_shown")
        logger.awaitIdle()

        val entries = logger.getEntries()
        assertEquals(3, entries.size)
        assertEquals(listOf(LogLevel.INFO, LogLevel.WARN, LogLevel.ERROR), entries.map { it.level })
    }

    @Test
    fun `verboseEnabled captures DEBUG logs`() = runTest {
        logger.verboseEnabled = true
        logger.d(LogCategory.DNS, "debug_visible")
        logger.awaitIdle()

        val entries = logger.getEntries()
        assertEquals(1, entries.size)
        assertEquals(LogLevel.DEBUG, entries[0].level)
        assertEquals("debug_visible", entries[0].message)
    }

    @Test
    fun `disabled logger drops normal logs unless forced`() = runTest {
        logger.enabled = false
        logger.i(LogCategory.NTP, "ignored")
        logger.i(LogCategory.PROXY, "forced_event", force = true)
        logger.awaitIdle()

        val entries = logger.getEntries()
        assertEquals(1, entries.size)
        assertEquals("forced_event", entries[0].message)
    }

    @Test
    fun `buffer and disk enforce MAX_ENTRIES rolling cap`() = runTest {
        val total = AppLogger.MAX_ENTRIES + 15
        repeat(total) { idx ->
            logger.i(LogCategory.APP, "MSG_$idx")
        }
        logger.awaitIdle()

        val memEntries = logger.getEntries()
        assertEquals(AppLogger.MAX_ENTRIES, memEntries.size)
        assertEquals("MSG_15", memEntries.first().message)
        assertEquals("MSG_${total - 1}", memEntries.last().message)

        val diskParsed = AppLogger.parseDiskEntries(
            lines = logFile.readLines(Charsets.UTF_8),
            idGenerator = AtomicLong(0L),
            maxEntries = null,
        )
        assertEquals(AppLogger.MAX_ENTRIES, diskParsed.size)
        assertEquals("MSG_15", diskParsed.first().message)
        assertEquals("MSG_${total - 1}", diskParsed.last().message)
        assertEquals(memEntries.map { it.message }, diskParsed.map { it.message })
    }

    @Test
    fun `disk persistence hydrates multi-line details on new instance`() = runTest {
        logger.e(
            category = LogCategory.CURL,
            message = "Curl failed",
            details = "line one\nline two",
        )
        logger.awaitIdle()

        val reloaded = AppLogger(logFile = logFile, loadExistingOnInit = true)
        reloaded.awaitIdle()

        val entries = reloaded.getEntries()
        assertEquals(1, entries.size)
        assertEquals(LogLevel.ERROR, entries[0].level)
        assertEquals(LogCategory.CURL, entries[0].category)
        assertEquals("Curl failed", entries[0].message)
        assertEquals("line one\nline two", entries[0].details)
    }

    @Test
    fun `sensitive HTTP headers and tokens are redacted`() = runTest {
        logger.i(
            category = LogCategory.CURL,
            message = "Request with Bearer my-secret-token-12345",
            details = "Authorization: Bearer abcdef123456\nProxy-Authorization: Basic dXNlcjpwYXNz\nCookie: session=xyz\nAccept: application/json",
        )
        logger.awaitIdle()

        val entry = logger.getEntries().single()
        assertFalse(entry.message.contains("my-secret-token-12345"))
        assertTrue(entry.message.contains("Bearer [REDACTED]"))
        val details = entry.details!!
        assertFalse(details.contains("abcdef123456"))
        assertFalse(details.contains("dXNlcjpwYXNz"))
        assertFalse(details.contains("session=xyz"))
        assertTrue(details.contains("Accept: application/json"))
    }

    @Test
    fun `sensitive non-standard secret headers and curl -H secrets are redacted`() = runTest {
        logger.i(
            category = LogCategory.BULK,
            message = """Running curl -H "X-Vault-Token: vault-secret-99" -H "X-Probe: ok" https://api.corp""",
            details = "Api-Key: secret-api-key\nX-Probe: ok",
        )
        logger.awaitIdle()

        val entry = logger.getEntries().single()
        assertFalse(entry.message.contains("vault-secret-99"))
        assertTrue(entry.message.contains("X-Probe: ok"))
        assertFalse(entry.details!!.contains("secret-api-key"))
        assertTrue(entry.details!!.contains("X-Probe: ok"))
    }

    @Test
    fun `hasUnreadErrorFlow flips true on ERROR and clears on markErrorsRead`() = runTest {
        assertFalse(logger.hasUnreadErrorFlow.value)

        logger.i(LogCategory.PING, "ping ok")
        assertFalse(logger.hasUnreadErrorFlow.value)

        logger.e(LogCategory.PING, "ping failed")
        assertTrue(logger.hasUnreadErrorFlow.value)

        logger.markErrorsRead()
        assertFalse(logger.hasUnreadErrorFlow.value)
    }

    @Test
    fun `clear and restoreSnapshot support undo`() = runTest {
        logger.i(LogCategory.NTP, "entry_1")
        logger.w(LogCategory.NTP, "entry_2")
        logger.awaitIdle()

        val snapshot = logger.clear()
        logger.awaitIdle()
        assertTrue(logger.getEntries().isEmpty())
        assertEquals(2, snapshot.size)

        logger.restoreSnapshot(snapshot)
        logger.awaitIdle()
        assertEquals(listOf("entry_1", "entry_2"), logger.getEntries().map { it.message })
    }

    @Test
    fun `logFatalCrashSync persists crash synchronously to disk`() {
        val ex = IllegalStateException("Boom crash")
        logger.logFatalCrashSync("main", ex)

        assertTrue(logFile.exists())
        val content = logFile.readText(Charsets.UTF_8)
        assertTrue(content.contains("Uncaught exception on thread 'main'"))
        assertTrue(content.contains("IllegalStateException: Boom crash"))
    }

    @Test
    fun `ProxyPacLogger forwards events to singleton AppLogger`() = runTest {
        val singletonAppLogger = AppLogger.getInstance(logFile)
        singletonAppLogger.awaitIdle()

        val pacFile = File(tempDir, "proxypac-logs.txt")
        val pacLogger = ProxyPacLogger(pacFile).apply { enabled = true }

        pacLogger.log("PROXY_RESOLVED host=example.com result=DIRECT")
        pacLogger.log("PROXY_ERROR step=evaluatePac reason=timeout")
        singletonAppLogger.awaitIdle()

        val entries = singletonAppLogger.getEntries().filter { it.category == LogCategory.PROXY }
        assertEquals(2, entries.size)
        assertEquals(LogLevel.INFO, entries[0].level)
        assertEquals(LogLevel.ERROR, entries[1].level)
    }

    @Test
    fun `NoAaaaRecordException logs as ERROR with No AAAA record message across all IPv6 tools`() = runTest {
        val testDisp = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDisp)

        val singleton = AppLogger.getInstance(logFile)
        singleton.awaitIdle()
        singleton.clear()
        singleton.awaitIdle()

        val noAaaaResolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): InetAddress {
                throw NoAaaaRecordException(host)
            }
            override fun hasDeviceIpv6Address(): Boolean = true
        }
        val ipv6Settings = mockk<SettingsRepository>(relaxed = true).also {
            coEvery { it.timeoutSecondsFlow } returns flowOf(5)
            coEvery { it.ipv6DnsResolutionFlow } returns flowOf(true)
        }

        val targetHost = "ipv4-only.example.com"

        // 1. Cert HTTPS
        HttpsCertRepository(hostResolver = noAaaaResolver).fetchCertificate(targetHost, 443, true)

        // 2. NTP
        NtpRepository(hostResolver = noAaaaResolver).query(targetHost, 123, true)

        // 3. Traceroute
        val traceHistory = mockk<TracerouteHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val traceVm = TracerouteViewModel(traceHistory, ipv6Settings, testDisp, noAaaaResolver)
        traceVm.onHostChange(targetHost)
        traceVm.startTraceroute()
        advanceUntilIdle()

        // 4. Port Scan
        val portHistory = mockk<PortScannerHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val portVm = PortScannerViewModel(portHistory, ipv6Settings, scanDispatcher = testDisp, hostResolver = noAaaaResolver)
        portVm.onHostChange(targetHost)
        portVm.onPortsSpecChange("443")
        portVm.startScan()
        advanceUntilIdle()

        // 5. Ping
        val pingHistory = mockk<PingHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val pingVm = PingViewModel(pingHistory, ipv6Settings, hostResolver = noAaaaResolver, ioDispatcher = testDisp)
        pingVm.onHostChange(targetHost)
        pingVm.startPing()
        advanceUntilIdle()

        // 6. Google Time Sync
        GoogleTimeSyncRepository(hostResolver = noAaaaResolver)
            .fetchGoogleTime("http://$targetHost/time/1/current", true)

        singleton.awaitIdle()
        val logged = singleton.getEntries()
        assertEquals(6, logged.size)
        logged.forEach { entry ->
            assertEquals("Expected ERROR level for ${entry.category}", LogLevel.ERROR, entry.level)
            assertTrue(
                "Expected 'No AAAA record found for' in ${entry.message}",
                entry.message.contains("No AAAA record found for \"$targetHost\""),
            )
        }
    }
}
