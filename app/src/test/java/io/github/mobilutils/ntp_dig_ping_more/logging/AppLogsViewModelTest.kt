package io.github.mobilutils.ntp_dig_ping_more.logging

import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyPacLogger
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import io.mockk.coVerify
import io.mockk.every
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class AppLogsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var tempDir: File
    private lateinit var appLogger: AppLogger
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var proxyPacLogger: ProxyPacLogger

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        tempDir = File(System.getProperty("java.io.tmpdir"), "applogs-vm-test-${System.nanoTime()}")
        tempDir.mkdirs()
        appLogger = AppLogger(
            logFile = File(tempDir, "app-logs.log"),
            ioDispatcher = testDispatcher,
            loadExistingOnInit = false,
        )
        appLogger.verboseEnabled = true
        settingsRepository = mockk(relaxed = true) {
            every { loggingConfigFlow } returns flowOf(LoggingConfig())
        }
        proxyPacLogger = mockk(relaxed = true)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        tempDir.deleteRecursively()
    }

    @Test
    fun `initialCategory pre-filters entries to that category`() = runTest {
        appLogger.i(LogCategory.NTP, "ntp_msg")
        appLogger.i(LogCategory.PROXY, "proxy_msg")
        advanceUntilIdle()

        val vm = AppLogsViewModel(
            appLogger = appLogger,
            settingsRepository = settingsRepository,
            proxyPacLogger = proxyPacLogger,
            initialCategory = LogCategory.PROXY,
        )
        advanceUntilIdle()

        assertEquals(LogCategory.PROXY, vm.uiState.value.selectedCategory)
        assertEquals(1, vm.uiState.value.filteredEntries.size)
        assertEquals("proxy_msg", vm.uiState.value.filteredEntries[0].message)
    }

    @Test
    fun `searchQuery and levelFilter narrow results across message and details`() = runTest {
        appLogger.d(LogCategory.DNS, "dns debug", details = "trace_alpha")
        appLogger.i(LogCategory.DNS, "dns info")
        appLogger.w(LogCategory.CURL, "curl warn", details = "timeout on beta.example")
        appLogger.e(LogCategory.CURL, "curl error", details = "TLS handshake fail")
        advanceUntilIdle()

        val vm = AppLogsViewModel(appLogger, settingsRepository, proxyPacLogger)
        advanceUntilIdle()

        assertEquals(4, vm.uiState.value.filteredEntries.size)

        vm.setLevelFilter(LogLevelFilter.WARN_PLUS)
        assertEquals(2, vm.uiState.value.filteredEntries.size)

        vm.setSearchQuery("beta.example")
        assertEquals(1, vm.uiState.value.filteredEntries.size)
        assertEquals("curl warn", vm.uiState.value.filteredEntries[0].message)
    }

    @Test
    fun `contextual categories filter isolates active tool group`() = runTest {
        appLogger.i(LogCategory.NTP, "ntp_event")
        appLogger.i(LogCategory.CURL, "curl_event")
        appLogger.i(LogCategory.PROXY, "proxy_event")
        advanceUntilIdle()

        val vm = AppLogsViewModel(appLogger, settingsRepository, proxyPacLogger)
        advanceUntilIdle()

        vm.setContextualCategories(setOf(LogCategory.CURL, LogCategory.PROXY))
        vm.setUseContextualFilter(true)

        val msgs = vm.uiState.value.filteredEntries.map { it.message }
        assertEquals(listOf("curl_event", "proxy_event"), msgs)
    }

    @Test
    fun `clearLogs and undoClear restore entries`() = runTest {
        appLogger.i(LogCategory.PING, "ping_1")
        appLogger.e(LogCategory.PING, "ping_2")
        advanceUntilIdle()

        val vm = AppLogsViewModel(appLogger, settingsRepository, proxyPacLogger)
        advanceUntilIdle()
        assertEquals(2, vm.uiState.value.allEntries.size)

        vm.clearLogs()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.allEntries.isEmpty())
        assertTrue(vm.uiState.value.canUndoClear)

        vm.undoClear()
        advanceUntilIdle()
        assertEquals(2, vm.uiState.value.allEntries.size)
        assertFalse(vm.uiState.value.canUndoClear)
    }

    @Test
    fun `setIncludeLogcatOnExport persists preference`() = runTest {
        val vm = AppLogsViewModel(appLogger, settingsRepository, proxyPacLogger)
        advanceUntilIdle()

        vm.setIncludeLogcatOnExport(false)
        advanceUntilIdle()

        assertFalse(vm.uiState.value.includeLogcatOnExport)
        coVerify { settingsRepository.updateIncludeLogcatOnExport(false) }
    }

    @Test
    fun `buildFilterSummary returns null when unfiltered and readable summary when filtered`() = runTest {
        val vm = AppLogsViewModel(appLogger, settingsRepository, proxyPacLogger)
        advanceUntilIdle()
        assertNull(vm.buildFilterSummary())

        vm.setLevelFilter(LogLevelFilter.ERROR_ONLY)
        vm.setCategoryFilter(LogCategory.PROXY)
        vm.setSearchQuery("pac")

        val summary = vm.buildFilterSummary()!!
        assertTrue(summary.contains("level=ERROR_ONLY"))
        assertTrue(summary.contains("category=PROXY"))
        assertTrue(summary.contains("query=\"pac\""))
    }
}
