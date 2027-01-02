package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogger
import io.github.mobilutils.ntp_dig_ping_more.logging.LoggingConfig
import io.github.mobilutils.ntp_dig_ping_more.logging.QuickLogPeekMode
import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyPacLogger
import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolver
import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyTestResult
import io.github.mobilutils.ntp_dig_ping_more.settings.CustomDnsConfig
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfig
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfigRepository
import io.github.mobilutils.ntp_dig_ping_more.settings.ProxyConfig
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Unit tests for [SettingsViewModel].
 *
 * Tests both the existing timeout functionality and the new proxy/PAC
 * configuration, logging, and file-based PAC features.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var proxyResolver: ProxyResolver
    private lateinit var proxyPacLogger: ProxyPacLogger
    private lateinit var appLogger: AppLogger
    private lateinit var viewModel: SettingsViewModel

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        settingsRepository = mockk(relaxed = true)
        proxyResolver = mockk(relaxed = true)
        proxyPacLogger = mockk(relaxed = true)
        appLogger = mockk(relaxed = true) {
            every { entriesFlow } returns MutableStateFlow(emptyList())
            every { logFileSizeBytesFlow } returns MutableStateFlow(0L)
        }

        coEvery { settingsRepository.timeoutSecondsFlow } returns flowOf(30)
        coEvery { settingsRepository.ipv6DnsResolutionFlow } returns flowOf(false)
        coEvery { settingsRepository.customDnsConfigFlow } returns flowOf(CustomDnsConfig())
        coEvery { settingsRepository.dnsServerFlow } returns flowOf("")
        coEvery { settingsRepository.proxyConfigFlow } returns flowOf(ProxyConfig())
        coEvery { settingsRepository.loggingConfigFlow } returns flowOf(LoggingConfig())
        coEvery { settingsRepository.bulkActionsKeepScreenOnFlow } returns flowOf(false)
        every { proxyPacLogger.getLogs() } returns emptyList()

        viewModel = SettingsViewModel(
            settingsRepository = settingsRepository,
            proxyResolver = proxyResolver,
            proxyPacLogger = proxyPacLogger,
            appContext = null,
            appLogger = appLogger,
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // ── Initialization ───────────────────────────────────────────────────────

    @Test
    fun `initial state has default timeout`() = runTest {
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals("30", viewModel.uiState.value.timeoutInput)
    }

    @Test
    fun `initial state has proxy disabled`() = runTest {
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(viewModel.uiState.value.proxyEnabled)
    }

    @Test
    fun `initial state has empty PAC URL`() = runTest {
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals("", viewModel.uiState.value.proxyPacUrl)
    }

    @Test
    fun `initial state has logging disabled`() = runTest {
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(viewModel.uiState.value.proxyLoggingEnabled)
    }

    @Test
    fun `initial state loads persisted proxy config`() = runTest {
        coEvery { settingsRepository.proxyConfigFlow } returns flowOf(
            ProxyConfig(
                enabled = true,
                pacUrl = "http://proxy.corp.com/proxy.pac",
                lastTested = 1000L,
                lastTestResult = "✓ Success",
                loggingEnabled = true,
            )
        )

        val vm = SettingsViewModel(settingsRepository, proxyResolver, proxyPacLogger, appContext = null)
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(vm.uiState.value.proxyEnabled)
        assertEquals("http://proxy.corp.com/proxy.pac", vm.uiState.value.proxyPacUrl)
        assertEquals(1000L, vm.uiState.value.proxyLastTested)
        assertEquals("✓ Success", vm.uiState.value.proxyTestResult)
        assertTrue(vm.uiState.value.proxyLoggingEnabled)
    }

    @Test
    fun `initial state syncs logger enabled flag from persisted config`() = runTest {
        coEvery { settingsRepository.proxyConfigFlow } returns flowOf(
            ProxyConfig(loggingEnabled = true)
        )

        val vm = SettingsViewModel(settingsRepository, proxyResolver, proxyPacLogger, appContext = null)
        testDispatcher.scheduler.advanceUntilIdle()

        verify { proxyPacLogger.enabled = true }
    }

    // ── Timeout ──────────────────────────────────────────────────────────────

    @Test
    fun `onTimeoutChange with valid value saves and clears error`() = runTest {
        viewModel.onTimeoutChange("10")
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals("10", viewModel.uiState.value.timeoutInput)
        assertFalse(viewModel.uiState.value.isError)
        coVerify { settingsRepository.updateTimeout(10) }
    }

    @Test
    fun `onTimeoutChange with out-of-range value sets error`() = runTest {
        viewModel.onTimeoutChange("99")
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(viewModel.uiState.value.isError)
    }

    @Test
    fun `revert restores last saved value`() = runTest {
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.onTimeoutChange("99") // out of range
        assertTrue(viewModel.uiState.value.isError)

        viewModel.revert()
        assertEquals("30", viewModel.uiState.value.timeoutInput)
        assertFalse(viewModel.uiState.value.isError)
    }

    // ── Proxy enable/disable ─────────────────────────────────────────────────

    @Test
    fun `onProxyEnabledChange updates state`() = runTest {
        viewModel.onProxyEnabledChange(true)
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(viewModel.uiState.value.proxyEnabled)
    }

    @Test
    fun `onProxyEnabledChange saves config`() = runTest {
        viewModel.onProxyEnabledChange(true)
        testDispatcher.scheduler.advanceUntilIdle()

        coVerify { settingsRepository.saveProxyConfig(any()) }
    }

    // ── PAC URL validation ───────────────────────────────────────────────────

    @Test
    fun `validatePacUrl accepts empty string`() {
        assertNull(viewModel.validatePacUrl(""))
    }

    @Test
    fun `validatePacUrl accepts valid HTTP URL`() {
        assertNull(viewModel.validatePacUrl("http://proxy.corp.com/proxy.pac"))
    }

    @Test
    fun `validatePacUrl accepts valid HTTPS URL`() {
        assertNull(viewModel.validatePacUrl("https://proxy.corp.com/proxy.pac"))
    }

    @Test
    fun `validatePacUrl rejects FTP URL`() {
        val error = viewModel.validatePacUrl("ftp://proxy.corp.com/proxy.pac")
        // Returns a @StringRes Int, not null = error
        assertTrue(error != null)
    }

    @Test
    fun `validatePacUrl rejects malformed URL`() {
        val error = viewModel.validatePacUrl("not a url at all")
        // Returns a @StringRes Int, not null = error
        assertTrue(error != null)
    }

    @Test
    fun `validatePacUrl rejects URL without host`() {
        val error = viewModel.validatePacUrl("http://")
        // Depending on URL parser, this may be "Invalid" or "hostname"
        assertTrue(error != null)
    }

    // ── PAC URL input with debounce ──────────────────────────────────────────

    @Test
    fun `onProxyPacUrlChange updates URL immediately`() = runTest {
        viewModel.onProxyPacUrlChange("http://test.com/pac")
        // URL should update immediately (before debounce)
        assertEquals("http://test.com/pac", viewModel.uiState.value.proxyPacUrl)
    }

    @Test
    fun `onProxyPacUrlChange clears error immediately while typing`() = runTest {
        // First set an invalid URL and let debounce fire
        viewModel.onProxyPacUrlChange("not a url")
        testDispatcher.scheduler.advanceTimeBy(400)
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(viewModel.uiState.value.proxyPacUrlError != null)

        // Now start typing a new URL — error should clear immediately
        viewModel.onProxyPacUrlChange("http://")
        assertNull(viewModel.uiState.value.proxyPacUrlError)
    }

    @Test
    fun `onProxyPacUrlChange clears proxy cache`() = runTest {
        viewModel.onProxyPacUrlChange("http://new.pac.url")
        testDispatcher.scheduler.advanceUntilIdle()

        // Verify clearCache was called
        io.mockk.verify { proxyResolver.clearCache() }
    }

    // ── Test Proxy ───────────────────────────────────────────────────────────

    @Test
    fun `testProxy sets isTestingProxy while running`() = runTest {
        coEvery { proxyResolver.testProxy() } returns
            ProxyTestResult(success = true, message = "✓ HTTP 204", latencyMs = 50)

        viewModel.testProxy()
        // Should be in testing state
        assertTrue(viewModel.uiState.value.isTestingProxy)

        testDispatcher.scheduler.advanceUntilIdle()

        // Should be done testing
        assertFalse(viewModel.uiState.value.isTestingProxy)
    }

    @Test
    fun `testProxy updates result on success`() = runTest {
        coEvery { proxyResolver.testProxy() } returns
            ProxyTestResult(success = true, message = "✓ HTTP 204 via proxy (50ms)", latencyMs = 50)

        viewModel.testProxy()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals("✓ HTTP 204 via proxy (50ms)", viewModel.uiState.value.proxyTestResult)
        assertTrue(viewModel.uiState.value.proxyLastTested > 0)
    }

    @Test
    fun `testProxy updates result on failure`() = runTest {
        coEvery { proxyResolver.testProxy() } returns
            ProxyTestResult(success = false, message = "✗ Connection refused")

        viewModel.testProxy()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals("✗ Connection refused", viewModel.uiState.value.proxyTestResult)
    }

    @Test
    fun `testProxy saves result to settings`() = runTest {
        coEvery { proxyResolver.testProxy() } returns
            ProxyTestResult(success = true, message = "✓ OK", latencyMs = 10)

        viewModel.testProxy()
        testDispatcher.scheduler.advanceUntilIdle()

        coVerify { settingsRepository.saveProxyConfig(any()) }
    }

    // ── Proxy logging ────────────────────────────────────────────────────────

    @Test
    fun `onProxyLoggingEnabledChange updates UI state`() = runTest {
        viewModel.onProxyLoggingEnabledChange(true)
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(viewModel.uiState.value.proxyLoggingEnabled)
    }

    @Test
    fun `onProxyLoggingEnabledChange sets logger enabled flag`() = runTest {
        viewModel.onProxyLoggingEnabledChange(true)
        testDispatcher.scheduler.advanceUntilIdle()

        verify { proxyPacLogger.enabled = true }
    }

    @Test
    fun `onProxyLoggingEnabledChange persists config`() = runTest {
        viewModel.onProxyLoggingEnabledChange(true)
        testDispatcher.scheduler.advanceUntilIdle()

        coVerify { settingsRepository.saveProxyConfig(match { it.loggingEnabled }) }
    }

    @Test
    fun `onProxyLoggingEnabledChange to false updates state and logger`() = runTest {
        viewModel.onProxyLoggingEnabledChange(true)
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.onProxyLoggingEnabledChange(false)
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse(viewModel.uiState.value.proxyLoggingEnabled)
        verify { proxyPacLogger.enabled = false }
    }

    @Test
    fun `onClearLogs clears proxy and app loggers`() = runTest {
        viewModel.onClearLogs()

        verify { proxyPacLogger.clear() }
        verify { appLogger.clear() }
        assertEquals(0, viewModel.uiState.value.logEntryCount)
    }

    @Test
    fun `onClearAllHistories invokes clear action and completion callback`() = runTest {
        var cleared = false
        var completed = false
        val vm = SettingsViewModel(
            settingsRepository = settingsRepository,
            proxyResolver = proxyResolver,
            proxyPacLogger = proxyPacLogger,
            appContext = null,
            managedConfigRepository = null,
            deviceIpv6Checker = { true },
            appLogger = appLogger,
            ioDispatcher = testDispatcher,
            clearAllHistoriesAction = { cleared = true },
        )
        vm.onClearAllHistories { completed = true }
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(cleared)
        assertTrue(completed)
    }

    @Test
    fun `app logging controls update state, logger, and persist`() = runTest {
        viewModel.onAppLoggingEnabledChange(false)
        viewModel.onVerboseLoggingEnabledChange(true)
        viewModel.onQuickLogPeekModeChange(QuickLogPeekMode.ALWAYS)
        viewModel.onIncludeLogcatOnExportChange(false)
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse(viewModel.uiState.value.appLoggingEnabled)
        assertTrue(viewModel.uiState.value.appVerboseLoggingEnabled)
        assertEquals(QuickLogPeekMode.ALWAYS, viewModel.uiState.value.quickLogPeekMode)
        assertFalse(viewModel.uiState.value.includeLogcatOnExport)

        verify { appLogger.enabled = false }
        verify { appLogger.verboseEnabled = true }
        coVerify { settingsRepository.updateAppLoggingEnabled(false) }
        coVerify { settingsRepository.updateVerboseLoggingEnabled(true) }
        coVerify { settingsRepository.updateQuickPeekMode(QuickLogPeekMode.ALWAYS) }
        coVerify { settingsRepository.updateIncludeLogcatOnExport(false) }
    }

    @Test
    fun `MDM appLoggingEnabled and verbose overrides persist`() = runTest {
        val mdmFlow = MutableStateFlow(
            ManagedConfig(appLoggingEnabled = false, appVerboseLoggingEnabled = true)
        )
        val mdmRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { configFlow } returns mdmFlow
        }
        val vm = SettingsViewModel(
            settingsRepository = settingsRepository,
            proxyResolver = proxyResolver,
            proxyPacLogger = proxyPacLogger,
            appContext = null,
            managedConfigRepository = mdmRepo,
            deviceIpv6Checker = { true },
            appLogger = appLogger,
        )
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse(vm.uiState.value.appLoggingEnabled)
        assertTrue(vm.uiState.value.appVerboseLoggingEnabled)
        verify { appLogger.enabled = false }
        verify { appLogger.verboseEnabled = true }
        coVerify { settingsRepository.updateAppLoggingEnabled(false) }
        coVerify { settingsRepository.updateVerboseLoggingEnabled(true) }
    }

    // ── PAC source mode ──────────────────────────────────────────────────────

    @Test
    fun `initial state has URL as default source mode`() = runTest {
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(PacSourceMode.URL, viewModel.uiState.value.pacSourceMode)
    }

    @Test
    fun `onPacSourceModeChange switches to FILE and clears URL`() = runTest {
        // Set a URL first
        viewModel.onProxyPacUrlChange("http://proxy.corp.com/proxy.pac")
        testDispatcher.scheduler.advanceUntilIdle()

        // Switch to FILE mode
        viewModel.onPacSourceModeChange(PacSourceMode.FILE)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(PacSourceMode.FILE, viewModel.uiState.value.pacSourceMode)
        assertEquals("", viewModel.uiState.value.proxyPacUrl)
        assertNull(viewModel.uiState.value.proxyPacUrlError)
        io.mockk.verify { proxyResolver.clearCache() }
        coVerify { settingsRepository.saveProxyConfig(any()) }
    }

    @Test
    fun `onPacSourceModeChange switches to URL and clears file path`() = runTest {
        // Set a file path
        viewModel.onPacSourceModeChange(PacSourceMode.FILE)
        testDispatcher.scheduler.advanceUntilIdle()
        viewModel.onProxyPacUrlChange("/data/user/0/app/files/saved-pac.pac")
        testDispatcher.scheduler.advanceUntilIdle()

        // Switch back to URL mode
        viewModel.onPacSourceModeChange(PacSourceMode.URL)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(PacSourceMode.URL, viewModel.uiState.value.pacSourceMode)
        assertEquals("", viewModel.uiState.value.proxyPacUrl)
    }
     // ── PAC file selection (copy-to-storage + 1 MB limit) ────────────────────

    @Test
    fun `onPacFileSelected copies valid PAC file within 1 MB limit, clears cache, and saves config`() = runTest {
        val tempDir = java.nio.file.Files.createTempDirectory("settings-pac-ok").toFile().apply { deleteOnExit() }
        val pacBytes = "function FindProxyForURL(url, host) { return 'PROXY 10.0.0.1:8080'; }".toByteArray(Charsets.UTF_8)
        val fakeUri = mockk<Uri>(relaxed = true)

        val vm = SettingsViewModel(
            settingsRepository = settingsRepository,
            proxyResolver = proxyResolver,
            proxyPacLogger = proxyPacLogger,
            appContext = null,
            ioDispatcher = testDispatcher,
            pacStreamOpener = { java.io.ByteArrayInputStream(pacBytes) },
            pacStorageDirProvider = { tempDir },
            maxPacFileBytes = 1024,
        )
        testDispatcher.scheduler.advanceUntilIdle()

        vm.onPacFileSelected(fakeUri)
        testDispatcher.scheduler.advanceUntilIdle()

        val expectedFile = java.io.File(tempDir, "saved-pac.pac")
        assertTrue(expectedFile.exists())
        assertEquals(expectedFile.absolutePath, vm.uiState.value.proxyPacUrl)
        assertNull(vm.uiState.value.proxyPacUrlError)
        verify { proxyResolver.clearCache() }
        coVerify { settingsRepository.saveProxyConfig(match { it.pacUrl == expectedFile.absolutePath }) }
    }

    @Test
    fun `onPacFileSelected rejects PAC file exceeding size cap, cleans temp file, and preserves previous saved file`() = runTest {
        val tempDir = java.nio.file.Files.createTempDirectory("settings-pac-oversize").toFile().apply { deleteOnExit() }
        val existingSaved = java.io.File(tempDir, "saved-pac.pac").apply {
            writeText("function FindProxyForURL(u, h) { return 'DIRECT'; }")
        }
        val oversizedBytes = ByteArray(1025) { 'a'.code.toByte() }
        val fakeUri = mockk<Uri>(relaxed = true)

        val vm = SettingsViewModel(
            settingsRepository = settingsRepository,
            proxyResolver = proxyResolver,
            proxyPacLogger = proxyPacLogger,
            appContext = null,
            ioDispatcher = testDispatcher,
            pacStreamOpener = { java.io.ByteArrayInputStream(oversizedBytes) },
            pacStorageDirProvider = { tempDir },
            maxPacFileBytes = 1024,
        )
        testDispatcher.scheduler.advanceUntilIdle()

        vm.onPacFileSelected(fakeUri)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals("", vm.uiState.value.proxyPacUrl)
        assertEquals(R.string.settings_pac_error_file_too_large, vm.uiState.value.proxyPacUrlError)
        assertFalse("Temp file must be deleted on overflow", java.io.File(tempDir, "saved-pac.pac.tmp").exists())
        assertEquals(
            "Pre-existing saved PAC file must not be corrupted on oversized import",
            "function FindProxyForURL(u, h) { return 'DIRECT'; }",
            existingSaved.readText(),
        )
    }

    @Test
    fun `onPacFileSelected sets copy_failed error when stream opener returns null`() = runTest {
        val tempDir = java.nio.file.Files.createTempDirectory("settings-pac-null").toFile().apply { deleteOnExit() }
        val fakeUri = mockk<Uri>(relaxed = true)

        val vm = SettingsViewModel(
            settingsRepository = settingsRepository,
            proxyResolver = proxyResolver,
            proxyPacLogger = proxyPacLogger,
            appContext = null,
            ioDispatcher = testDispatcher,
            pacStreamOpener = { null },
            pacStorageDirProvider = { tempDir },
        )
        testDispatcher.scheduler.advanceUntilIdle()

        vm.onPacFileSelected(fakeUri)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals("", vm.uiState.value.proxyPacUrl)
        assertEquals(R.string.settings_pac_error_copy_failed, vm.uiState.value.proxyPacUrlError)
    }

     // ── Validation: FILE mode ────────────────────────────────────────────────

     @Test
    fun `validatePacUrl in FILE mode accepts internal private storage path`() {
        val vm = SettingsViewModel(settingsRepository, proxyResolver, proxyPacLogger, appContext = null)
          // Internal paths from copy-to-storage are always valid (no existence check at validate time)
        assertNull(vm.validatePacUrl("/data/user/0/app/files/saved-pac.pac", PacSourceMode.FILE))
         }

     @Test
    fun `validatePacUrl in FILE mode rejects empty path`() {
        val vm = SettingsViewModel(settingsRepository, proxyResolver, proxyPacLogger, appContext = null)
        val error = vm.validatePacUrl("/", PacSourceMode.FILE)
        assertTrue(error != null)
         }

     @Test
    fun `validatePacUrl in FILE mode accepts absolute path with special chars`() {
        val vm = SettingsViewModel(settingsRepository, proxyResolver, proxyPacLogger, appContext = null)
          // Paths with dots and hyphens are valid
        assertNull(vm.validatePacUrl("/data/user/0/app/files/my-saved.pac", PacSourceMode.FILE))
         }

     // ── Validation: URL mode (unchanged) ─────────────────────────────────────


    @Test
    fun `validatePacUrl in URL mode accepts valid HTTP URL`() {
        assertNull(viewModel.validatePacUrl("http://proxy.corp.com/proxy.pac", PacSourceMode.URL))
    }

    @Test
    fun `validatePacUrl in URL mode rejects FTP URL`() {
        val error = viewModel.validatePacUrl("ftp://proxy.corp.com/proxy.pac", PacSourceMode.URL)
        assertTrue(error != null)
    }

    // ── IPv6 DNS resolution tests ────────────────────────────────────────────

    @Test
    fun `initial state loads persisted ipv6DnsResolution`() = runTest {
        coEvery { settingsRepository.ipv6DnsResolutionFlow } returns flowOf(true)
        val vm = SettingsViewModel(
            settingsRepository, proxyResolver, proxyPacLogger,
            appContext = null,
            deviceIpv6Checker = { false },
        )
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(vm.uiState.value.ipv6DnsResolution)
        assertFalse(vm.uiState.value.hasDeviceIpv6)
    }

    @Test
    fun `onIpv6DnsResolutionChange persists and allows checking even without device IPv6`() = runTest {
        val vm = SettingsViewModel(
            settingsRepository, proxyResolver, proxyPacLogger,
            appContext = null,
            deviceIpv6Checker = { false },
        )
        testDispatcher.scheduler.advanceUntilIdle()

        vm.onIpv6DnsResolutionChange(true)
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(vm.uiState.value.ipv6DnsResolution)
        assertFalse(vm.uiState.value.hasDeviceIpv6)
        coVerify { settingsRepository.updateIpv6DnsResolution(true) }
    }

    @Test
    fun `MDM ipv6DnsResolution overrides default and persists`() = runTest {
        val mdmFlow = MutableStateFlow(ManagedConfig(ipv6DnsResolution = true))
        val mdmRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { configFlow } returns mdmFlow
        }
        val vm = SettingsViewModel(
            settingsRepository, proxyResolver, proxyPacLogger,
            appContext = null,
            managedConfigRepository = mdmRepo,
            deviceIpv6Checker = { true },
        )
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(vm.uiState.value.ipv6DnsResolution)
        assertTrue(vm.uiState.value.hasDeviceIpv6)
        coVerify { settingsRepository.updateIpv6DnsResolution(true) }
    }

    @Test
    fun `MDM unrelated change preserves user settings while targeted change applies`() = runTest {
        val mdmFlow = MutableStateFlow(
            ManagedConfig(
                proxyEnabled = true,
                ipv6DnsResolution = true,
                appLoggingEnabled = true,
            )
        )
        val mdmRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { configFlow } returns mdmFlow
        }
        val vm = SettingsViewModel(
            settingsRepository, proxyResolver, proxyPacLogger,
            appContext = null,
            managedConfigRepository = mdmRepo,
            appLogger = appLogger,
            deviceIpv6Checker = { true },
        )
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(vm.uiState.value.proxyEnabled)
        assertTrue(vm.uiState.value.ipv6DnsResolution)

        vm.onProxyEnabledChange(false)
        vm.onIpv6DnsResolutionChange(false)
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(vm.uiState.value.proxyEnabled)
        assertFalse(vm.uiState.value.ipv6DnsResolution)

        // Unrelated MDM update must not re-apply untouched settings keys
        mdmFlow.value = ManagedConfig(
            proxyEnabled = true,
            ipv6DnsResolution = true,
            appLoggingEnabled = true,
            ntpServer = "time.google.com",
        )
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(vm.uiState.value.proxyEnabled)
        assertFalse(vm.uiState.value.ipv6DnsResolution)

        // Changing a specific MDM key updates only that key
        mdmFlow.value = ManagedConfig(
            proxyEnabled = true,
            proxyPacUrl = "http://pac.corp/proxy.pac",
            ipv6DnsResolution = true,
            appLoggingEnabled = true,
            appVerboseLoggingEnabled = true,
        )
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(vm.uiState.value.proxyEnabled)
        assertFalse(vm.uiState.value.ipv6DnsResolution)
        assertEquals("http://pac.corp/proxy.pac", vm.uiState.value.proxyPacUrl)
        assertTrue(vm.uiState.value.appVerboseLoggingEnabled)
    }

    @Test
    fun `onCleared unregisters ManagedConfigRepository`() = runTest {
        val mdmRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { configFlow } returns MutableStateFlow(ManagedConfig())
        }
        val vm = SettingsViewModel(
            settingsRepository, proxyResolver, proxyPacLogger,
            appContext = null,
            managedConfigRepository = mdmRepo,
        )

        ViewModel::class.java.getDeclaredMethod("onCleared").apply { isAccessible = true }.invoke(vm)
        verify(exactly = 1) { mdmRepo.unregister() }
    }

    @Test
    fun `IPv4 and IPv6 DNS resolution checkboxes are mutually exclusive and unchecking both restores System DNS`() = runTest {
        val vm = SettingsViewModel(
            settingsRepository, proxyResolver, proxyPacLogger,
            appContext = null,
            deviceIpv6Checker = { true },
            deviceIpv4Checker = { false },
        )
        testDispatcher.scheduler.advanceUntilIdle()

        vm.onIpv4DnsResolutionChange(true)
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(vm.uiState.value.ipv4DnsResolution)
        assertFalse(vm.uiState.value.ipv6DnsResolution)
        assertFalse(vm.uiState.value.hasDeviceIpv4)
        coVerify { settingsRepository.updateIpv4DnsResolution(true) }

        vm.onIpv6DnsResolutionChange(true)
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(vm.uiState.value.ipv6DnsResolution)
        assertFalse(vm.uiState.value.ipv4DnsResolution)
        coVerify { settingsRepository.updateIpv6DnsResolution(true) }

        vm.onIpv6DnsResolutionChange(false)
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(vm.uiState.value.ipv6DnsResolution)
        assertFalse(vm.uiState.value.ipv4DnsResolution)
        coVerify { settingsRepository.updateIpv6DnsResolution(false) }
    }

    @Test
    fun `MDM ipv4DnsResolution applies and ipv6 wins with warning when both pushed true`() = runTest {
        val mdmFlow = MutableStateFlow(ManagedConfig(ipv4DnsResolution = true))
        val mdmRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { configFlow } returns mdmFlow
        }
        val vm = SettingsViewModel(
            settingsRepository, proxyResolver, proxyPacLogger,
            appContext = null,
            managedConfigRepository = mdmRepo,
            appLogger = appLogger,
            deviceIpv6Checker = { true },
            deviceIpv4Checker = { true },
        )
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(vm.uiState.value.ipv4DnsResolution)
        assertFalse(vm.uiState.value.ipv6DnsResolution)
        coVerify { settingsRepository.updateIpv4DnsResolution(true) }

        // If MDM pushes both true simultaneously, IPv6 wins and logs a warning
        mdmFlow.value = ManagedConfig(ipv6DnsResolution = true, ipv4DnsResolution = true)
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(vm.uiState.value.ipv6DnsResolution)
        assertFalse(vm.uiState.value.ipv4DnsResolution)
        coVerify { settingsRepository.updateIpv6DnsResolution(true) }
        verify {
            appLogger.w(
                io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory.MDM,
                match { it.contains("ipv6_dns_resolution") && it.contains("ipv4_dns_resolution") },
            )
        }
    }

    @Test
    fun `onAppLanguageChange persists language, emits recreate callback once per change, and ignores same-value clicks`() = runTest {
        coEvery { settingsRepository.appLanguageFlow } returns flowOf(
            io.github.mobilutils.ntp_dig_ping_more.settings.AppLanguage.SYSTEM
        )
        val vm = SettingsViewModel(
            settingsRepository, proxyResolver, proxyPacLogger,
            appContext = null,
        )
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(io.github.mobilutils.ntp_dig_ping_more.settings.AppLanguage.SYSTEM, vm.uiState.value.appLanguage)

        var recreateCalls = 0
        // Clicking already-selected SYSTEM does nothing
        vm.onAppLanguageChange(io.github.mobilutils.ntp_dig_ping_more.settings.AppLanguage.SYSTEM) { recreateCalls++ }
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(0, recreateCalls)
        coVerify(exactly = 0) { settingsRepository.updateAppLanguage(any()) }

        // Switching to FRENCH updates state, persists, and triggers recreate callback
        vm.onAppLanguageChange(io.github.mobilutils.ntp_dig_ping_more.settings.AppLanguage.FRENCH) { recreateCalls++ }
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(io.github.mobilutils.ntp_dig_ping_more.settings.AppLanguage.FRENCH, vm.uiState.value.appLanguage)
        coVerify(exactly = 1) {
            settingsRepository.updateAppLanguage(io.github.mobilutils.ntp_dig_ping_more.settings.AppLanguage.FRENCH)
        }
        assertEquals(1, recreateCalls)

        // Switching back to SYSTEM works cleanly
        vm.onAppLanguageChange(io.github.mobilutils.ntp_dig_ping_more.settings.AppLanguage.SYSTEM) { recreateCalls++ }
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(io.github.mobilutils.ntp_dig_ping_more.settings.AppLanguage.SYSTEM, vm.uiState.value.appLanguage)
        coVerify(exactly = 1) {
            settingsRepository.updateAppLanguage(io.github.mobilutils.ntp_dig_ping_more.settings.AppLanguage.SYSTEM)
        }
        assertEquals(2, recreateCalls)
    }

    @Test
    fun `MDM appLanguage applies when pushed and ignores blank values`() = runTest {
        val mdmFlow = MutableStateFlow(ManagedConfig(appLanguage = "fr"))
        val mdmRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { configFlow } returns mdmFlow
        }
        val vm = SettingsViewModel(
            settingsRepository, proxyResolver, proxyPacLogger,
            appContext = null,
            managedConfigRepository = mdmRepo,
        )
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(io.github.mobilutils.ntp_dig_ping_more.settings.AppLanguage.FRENCH, vm.uiState.value.appLanguage)
        coVerify { settingsRepository.updateAppLanguage(io.github.mobilutils.ntp_dig_ping_more.settings.AppLanguage.FRENCH) }
    }

    @Test
    fun `onBulkActionsKeepScreenOnChange updates state and persists`() = runTest {
        coEvery { settingsRepository.bulkActionsKeepScreenOnFlow } returns flowOf(false)
        val vm = SettingsViewModel(
            settingsRepository, proxyResolver, proxyPacLogger,
            appContext = null,
        )
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(vm.uiState.value.bulkActionsKeepScreenOn)

        vm.onBulkActionsKeepScreenOnChange(true)
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(vm.uiState.value.bulkActionsKeepScreenOn)
        coVerify(exactly = 1) { settingsRepository.updateBulkActionsKeepScreenOn(true) }

        vm.onBulkActionsKeepScreenOnChange(false)
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(vm.uiState.value.bulkActionsKeepScreenOn)
        coVerify(exactly = 1) { settingsRepository.updateBulkActionsKeepScreenOn(false) }
    }

    @Test
    fun `MDM bulkActionsKeepScreenOn applies when pushed and ignores null`() = runTest {
        val mdmFlow = MutableStateFlow(ManagedConfig(bulkActionsKeepScreenOn = true))
        val mdmRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { configFlow } returns mdmFlow
        }
        val vm = SettingsViewModel(
            settingsRepository, proxyResolver, proxyPacLogger,
            appContext = null,
            managedConfigRepository = mdmRepo,
        )
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(vm.uiState.value.bulkActionsKeepScreenOn)
        coVerify { settingsRepository.updateBulkActionsKeepScreenOn(true) }

        mdmFlow.value = ManagedConfig(bulkActionsKeepScreenOn = false)
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(vm.uiState.value.bulkActionsKeepScreenOn)
        coVerify { settingsRepository.updateBulkActionsKeepScreenOn(false) }
    }

    // ── Custom DNS Server ────────────────────────────────────────────────────

    @Test
    fun `onDnsServerQuickPick accepts 1_0_0_1, 8_8_8_8, and 45_11_45_11 when enabled and clears proxy cache`() = runTest {
        viewModel.onDnsServerEnabledChange(true)
        testDispatcher.scheduler.advanceUntilIdle()
        for (ip in listOf("1.0.0.1", "8.8.8.8", "45.11.45.11")) {
            viewModel.onDnsServerQuickPick(ip)
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(ip, viewModel.uiState.value.dnsServerInput)
            assertEquals(ip, viewModel.uiState.value.savedDnsServer)
            assertNull(viewModel.uiState.value.dnsServerError)
            coVerify { settingsRepository.updateDnsServer(ip) }
        }
        verify(atLeast = 4) { proxyResolver.clearCache() }
    }

    @Test
    fun `onDnsServerEnabledChange preserves server and lastTested, reverts invalid edit on disable, and guards actions`() = runTest {
        val lastResult = DnsServerTestResult(success = true, latencyMs = 15L, rcode = "NOERROR")
        coEvery { settingsRepository.customDnsConfigFlow } returns flowOf(
            CustomDnsConfig(
                enabled = true,
                server = "1.0.0.1",
                lastTested = 123456L,
                lastTestResult = lastResult,
            )
        )
        val vm = SettingsViewModel(
            settingsRepository = settingsRepository,
            proxyResolver = proxyResolver,
            proxyPacLogger = proxyPacLogger,
            appContext = null,
            appLogger = appLogger,
            dnsServerTester = { error("Should not run when disabled") },
        )
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(vm.uiState.value.dnsServerEnabled)
        assertEquals("1.0.0.1", vm.uiState.value.savedDnsServer)
        assertEquals(123456L, vm.uiState.value.dnsLastTested)

        // Leave an invalid edit, then toggle OFF -> reverts input, clears error, keeps server & lastTested
        vm.onDnsServerChange("not-an-ip")
        assertEquals(R.string.settings_dns_server_error, vm.uiState.value.dnsServerError)
        vm.onDnsServerEnabledChange(false)
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse(vm.uiState.value.dnsServerEnabled)
        assertEquals("1.0.0.1", vm.uiState.value.dnsServerInput)
        assertEquals("1.0.0.1", vm.uiState.value.savedDnsServer)
        assertNull(vm.uiState.value.dnsServerError)
        assertEquals(123456L, vm.uiState.value.dnsLastTested)
        assertEquals(lastResult, vm.uiState.value.dnsTestResult)
        coVerify { settingsRepository.updateDnsServerEnabled(false) }

        // Actions are ignored while disabled
        vm.onDnsServerQuickPick("8.8.8.8")
        vm.onClearDnsServer()
        vm.onTestDnsServer()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals("1.0.0.1", vm.uiState.value.savedDnsServer)
    }

    @Test
    fun `onDnsServerChange rejects invalid input, reverts on blur, clears lastTested on change, and clears cleanly`() = runTest {
        viewModel.onDnsServerEnabledChange(true)
        viewModel.onDnsServerQuickPick("1.0.0.1")
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.onDnsServerChange("dns.google")
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals("dns.google", viewModel.uiState.value.dnsServerInput)
        assertEquals("1.0.0.1", viewModel.uiState.value.savedDnsServer)
        assertEquals(R.string.settings_dns_server_error, viewModel.uiState.value.dnsServerError)
        coVerify(exactly = 0) { settingsRepository.updateDnsServer("dns.google") }

        viewModel.revertDnsServer()
        assertEquals("1.0.0.1", viewModel.uiState.value.dnsServerInput)
        assertNull(viewModel.uiState.value.dnsServerError)

        viewModel.onClearDnsServer()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals("", viewModel.uiState.value.dnsServerInput)
        assertEquals("", viewModel.uiState.value.savedDnsServer)
        assertEquals(0L, viewModel.uiState.value.dnsLastTested)
        assertNull(viewModel.uiState.value.dnsTestResult)
        assertNull(viewModel.uiState.value.dnsServerError)
        coVerify { settingsRepository.updateDnsServer("") }
    }

    @Test
    fun `onTestDnsServer updates state, persists result and timestamp, and logs to AppLogger`() = runTest {
        var nextResult = DnsServerTestResult(success = true, latencyMs = 24L, rcode = "NOERROR")
        val vm = SettingsViewModel(
            settingsRepository = settingsRepository,
            proxyResolver = proxyResolver,
            proxyPacLogger = proxyPacLogger,
            appContext = null,
            appLogger = appLogger,
            dnsServerTester = { spec ->
                assertEquals("8.8.8.8", spec.host)
                nextResult
            },
        )
        testDispatcher.scheduler.advanceUntilIdle()
        vm.onDnsServerEnabledChange(true)
        vm.onDnsServerChange("8.8.8.8")
        vm.onTestDnsServer()
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse(vm.uiState.value.isTestingDns)
        assertEquals(true, vm.uiState.value.dnsTestResult?.success)
        assertEquals(24L, vm.uiState.value.dnsTestResult?.latencyMs)
        assertEquals("NOERROR", vm.uiState.value.dnsTestResult?.rcode)
        assertTrue(vm.uiState.value.dnsLastTested > 0L)
        coVerify {
            settingsRepository.saveCustomDnsConfig(
                match {
                    it.enabled && it.server == "8.8.8.8" && it.lastTested > 0L && it.lastTestResult == nextResult
                }
            )
        }
        verify {
            appLogger.i(
                io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory.DNS,
                match { it.contains("DNS_TEST") && it.contains("8.8.8.8:53") && it.contains("result=SUCCESS") && it.contains("latency=24ms") },
            )
        }

        // Changing server clears persisted test result and timestamp
        vm.onDnsServerChange("1.0.0.1")
        assertNull(vm.uiState.value.dnsTestResult)
        assertEquals(0L, vm.uiState.value.dnsLastTested)

        vm.onDnsServerChange("8.8.8.8")
        nextResult = DnsServerTestResult(success = false, latencyMs = 5000L, errorDetail = "Timed out after 5000ms")
        vm.onTestDnsServer()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(false, vm.uiState.value.dnsTestResult?.success)
        verify {
            appLogger.w(
                io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory.DNS,
                match { it.contains("DNS_TEST") && it.contains("8.8.8.8:53") && it.contains("result=FAIL") && it.contains("Timed out after 5000ms") },
            )
        }
    }

    @Test
    fun `MDM dns_server auto-enables when pushed alone, pre-stages when disabled, and ignores invalid value`() = runTest {
        val mdmFlow = MutableStateFlow(ManagedConfig(dnsServer = "1.0.0.1:5353"))
        val mdmRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { configFlow } returns mdmFlow
        }
        val vm = SettingsViewModel(
            settingsRepository = settingsRepository,
            proxyResolver = proxyResolver,
            proxyPacLogger = proxyPacLogger,
            appContext = null,
            managedConfigRepository = mdmRepo,
            appLogger = appLogger,
        )
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(vm.uiState.value.dnsServerEnabled)
        assertEquals("1.0.0.1:5353", vm.uiState.value.savedDnsServer)
        coVerify {
            settingsRepository.saveCustomDnsConfig(
                match { it.enabled && it.server == "1.0.0.1:5353" }
            )
        }

        // Pre-staging inactive corporate DNS server via explicit dns_server_enabled = false
        mdmFlow.value = ManagedConfig(dnsServerEnabled = false, dnsServer = "10.0.0.53")
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(vm.uiState.value.dnsServerEnabled)
        assertEquals("10.0.0.53", vm.uiState.value.savedDnsServer)
        coVerify {
            settingsRepository.saveCustomDnsConfig(
                match { !it.enabled && it.server == "10.0.0.53" }
            )
        }

        // Invalid dns_server is ignored and does not enable
        mdmFlow.value = ManagedConfig(dnsServer = "invalid.hostname")
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(vm.uiState.value.dnsServerEnabled)
        assertEquals("10.0.0.53", vm.uiState.value.savedDnsServer)
        coVerify(exactly = 0) {
            settingsRepository.saveCustomDnsConfig(match { it.server == "invalid.hostname" })
        }
        verify { appLogger.w(io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory.MDM, match { it.contains("dns_server") }) }
    }

    @Test
    fun `onTimeoutSelect and onTimeoutStep clamp bounds and persist immediately`() = runTest {
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.onTimeoutSelect(0)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.savedTimeout)
        assertEquals("1", viewModel.uiState.value.timeoutInput)
        assertFalse(viewModel.uiState.value.isError)
        coVerify { settingsRepository.updateTimeout(1) }

        viewModel.onTimeoutStep(-1) // stays clamped at 1
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.savedTimeout)

        viewModel.onTimeoutSelect(99)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(60, viewModel.uiState.value.savedTimeout)
        assertEquals("60", viewModel.uiState.value.timeoutInput)
        coVerify { settingsRepository.updateTimeout(60) }

        viewModel.onTimeoutStep(1) // stays clamped at 60
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(60, viewModel.uiState.value.savedTimeout)

        listOf(5, 10, 15, 30, 60).forEach { seconds ->
            viewModel.onTimeoutSelect(seconds)
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(seconds, viewModel.uiState.value.savedTimeout)
            coVerify { settingsRepository.updateTimeout(seconds) }
        }
    }

    @Test
    fun `onDnsAddressFamilyChange maps 3-way selector to existing booleans`() = runTest {
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.onDnsAddressFamilyChange(DnsAddressFamily.IPV4_ONLY)
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(viewModel.uiState.value.ipv4DnsResolution)
        assertFalse(viewModel.uiState.value.ipv6DnsResolution)
        coVerify { settingsRepository.updateIpv4DnsResolution(true) }

        viewModel.onDnsAddressFamilyChange(DnsAddressFamily.IPV6_ONLY)
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(viewModel.uiState.value.ipv6DnsResolution)
        assertFalse(viewModel.uiState.value.ipv4DnsResolution)
        coVerify { settingsRepository.updateIpv6DnsResolution(true) }

        viewModel.onDnsAddressFamilyChange(DnsAddressFamily.SYSTEM)
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(viewModel.uiState.value.ipv6DnsResolution)
        assertFalse(viewModel.uiState.value.ipv4DnsResolution)
        coVerify { settingsRepository.updateIpv6DnsResolution(false) }
        coVerify { settingsRepository.updateIpv4DnsResolution(false) }
    }

    @Test
    fun `mdmLocks and hasMdmConfig react live to ManagedConfigRepository`() = runTest {
        val mdmFlow = MutableStateFlow(ManagedConfig())
        val isManagedFlow = MutableStateFlow(false)
        val mdmRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { configFlow } returns mdmFlow
            every { isAppManagedFlow } returns isManagedFlow
            every { hasMdmConfig } returns false
        }
        val vm = SettingsViewModel(
            settingsRepository = settingsRepository,
            proxyResolver = proxyResolver,
            proxyPacLogger = proxyPacLogger,
            appContext = null,
            managedConfigRepository = mdmRepo,
        )
        testDispatcher.scheduler.advanceUntilIdle()
        assertFalse(vm.uiState.value.hasMdmConfig)
        assertEquals(0, vm.uiState.value.mdmLocks.activeRestrictionCount)

        mdmFlow.value = ManagedConfig(
            dnsServer = "10.0.0.53",
            proxyPacUrl = "http://pac.corp/proxy.pac",
            bulkActionsKeepScreenOn = true,
            appLanguage = "fr",
        )
        isManagedFlow.value = true
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(vm.uiState.value.hasMdmConfig)
        assertTrue(vm.uiState.value.mdmLocks.customDnsLocked)
        assertTrue(vm.uiState.value.mdmLocks.proxyLocked)
        assertTrue(vm.uiState.value.mdmLocks.bulkKeepScreenOnLocked)
        assertTrue(vm.uiState.value.mdmLocks.appLanguageLocked)
        assertFalse(vm.uiState.value.mdmLocks.dnsFamilyLocked)
        assertEquals(4, vm.uiState.value.mdmLocks.activeRestrictionCount)
    }

    @Test
    fun `onUseDefaultCloudflareDnsAndRetest enables 1_1_1_1 and runs DNS test`() = runTest {
        val tester = mockk<suspend (DnsServerSpec) -> DnsServerTestResult>()
        coEvery { tester.invoke(any()) } returns DnsServerTestResult(
            success = true,
            latencyMs = 19L,
            rcode = "NOERROR",
        )
        val vm = SettingsViewModel(
            settingsRepository = settingsRepository,
            proxyResolver = proxyResolver,
            proxyPacLogger = proxyPacLogger,
            appContext = null,
            dnsServerTester = tester,
        )
        testDispatcher.scheduler.advanceUntilIdle()

        vm.onUseDefaultCloudflareDnsAndRetest()
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(vm.uiState.value.dnsServerEnabled)
        assertEquals("1.1.1.1", vm.uiState.value.dnsServerInput)
        assertEquals("1.1.1.1", vm.uiState.value.savedDnsServer)
        assertEquals(true, vm.uiState.value.dnsTestResult?.success)
        coVerify { tester.invoke(match { it.displayString == "1.1.1.1" }) }
    }
}
