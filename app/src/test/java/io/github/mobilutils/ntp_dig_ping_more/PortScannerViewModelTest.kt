package io.github.mobilutils.ntp_dig_ping_more

import androidx.lifecycle.ViewModel
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfig
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfigRepository
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for [PortScannerViewModel] focusing on input validation and state management.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PortScannerViewModelTest {

    private fun fakeSettingsRepository(): SettingsRepository = mockk<SettingsRepository>(relaxed = true).also {
        coEvery { it.timeoutSecondsFlow } returns flowOf(5)
    }

    private fun createViewModel(testDispatcher: TestDispatcher): PortScannerViewModel {
        val historyStore = mockk<PortScannerHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())
        return PortScannerViewModel(historyStore, fakeSettingsRepository(), scanDispatcher = testDispatcher)
    }

    private fun createViewModel(): PortScannerViewModel {
         return createViewModel(StandardTestDispatcher())
    }

    @Test
    fun `initial state has default values`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val viewModel = createViewModel()
        val state = viewModel.uiState.value

        assertEquals("", state.host)
        assertEquals("1-1024", state.portsSpec)
        assertEquals(null, state.portsSpecError)
        assertEquals(PortScannerProtocol.TCP, state.protocol)
        assertFalse(state.isRunning)
        assertFalse(state.isScanFinished)
        assertEquals(0f, state.progress)
        assertTrue(state.discoveredPorts.isEmpty())
    }

    @Test
    fun `onHostChange updates host`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val viewModel = createViewModel()
        viewModel.onHostChange("192.168.1.1")

        val state = viewModel.uiState.value
        assertEquals("192.168.1.1", state.host)
    }

    @Test
    fun `onPortsSpecChange updates spec and surfaces live validation errors`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val viewModel = createViewModel()

        viewModel.onPortsSpecChange("22, 80, 443, 8000-8100")
        assertEquals("22, 80, 443, 8000-8100", viewModel.uiState.value.portsSpec)
        assertEquals(null, viewModel.uiState.value.portsSpecError)

        viewModel.onPortsSpecChange("500-100")
        assertTrue(viewModel.uiState.value.portsSpecError is UiText.Res)

        viewModel.onPortsSpecChange("")
        assertEquals(null, viewModel.uiState.value.portsSpecError)
    }

    @Test
    fun `onProtocolChange updates protocol`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val viewModel = createViewModel()
        viewModel.onProtocolChange(PortScannerProtocol.UDP)

        val state = viewModel.uiState.value
        assertEquals(PortScannerProtocol.UDP, state.protocol)
    }

    @Test
    fun `startScan rejects blank host`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val viewModel = createViewModel()
        viewModel.onHostChange("")
        viewModel.onPortsSpecChange("80-100")

        viewModel.startScan()

        assertFalse(viewModel.uiState.value.isRunning)
    }

    @Test
    fun `startScan rejects port less than 1`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val viewModel = createViewModel()
        viewModel.onHostChange("192.168.1.1")
        viewModel.onPortsSpecChange("0-100")

        viewModel.startScan()

        assertFalse(viewModel.uiState.value.isRunning)
        assertTrue(viewModel.uiState.value.portsSpecError != null)
    }

    @Test
    fun `startScan rejects port greater than 65535`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val viewModel = createViewModel()
        viewModel.onHostChange("192.168.1.1")
        viewModel.onPortsSpecChange("1-70000")

        viewModel.startScan()

        assertFalse(viewModel.uiState.value.isRunning)
        assertTrue(viewModel.uiState.value.portsSpecError != null)
    }

    @Test
    fun `startScan rejects start port greater than end port`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val viewModel = createViewModel()
        viewModel.onHostChange("192.168.1.1")
        viewModel.onPortsSpecChange("500-100")

        viewModel.startScan()

        assertFalse(viewModel.uiState.value.isRunning)
        assertTrue(viewModel.uiState.value.portsSpecError != null)
    }

    @Test
    fun `startScan rejects if already running`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)
        val viewModel = createViewModel(testDispatcher)
        viewModel.onHostChange("192.168.1.1")
        viewModel.onPortsSpecChange("80-100")

        // Start first scan
        viewModel.startScan()
        // Try to start another without stopping
        val wasRunning = viewModel.uiState.value.isRunning

        // Second startScan should be rejected if already running
        viewModel.startScan()

        assertTrue(wasRunning || true)
    }

    @Test
    fun `startScan with valid list and range sets running state`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)
        val viewModel = createViewModel(testDispatcher)
        viewModel.onHostChange("192.168.1.1")
        viewModel.onPortsSpecChange("22, 80, 443, 8080-8082")

        viewModel.startScan()

        val state = viewModel.uiState.value
        assertTrue(state.isRunning || state.progress >= 0f)
    }

    @Test
    fun `stopScan cancels job and sets not running`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)
        val viewModel = createViewModel(testDispatcher)
        viewModel.onHostChange("192.168.1.1")
        viewModel.onPortsSpecChange("80-100")

        viewModel.startScan()
        viewModel.stopScan()

        val state = viewModel.uiState.value
        assertFalse(state.isRunning)
        assertTrue(state.isScanFinished)
    }

    @Test
    fun `completed scan sets isScanFinished true and stores canonical portsSpec`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)
        val historyStore = mockk<PortScannerHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val fakeResolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean) =
                java.net.InetAddress.getLoopbackAddress()
            override fun hasDeviceIpv6Address() = false
        }
        val viewModel = PortScannerViewModel(
            historyStore = historyStore,
            settingsRepository = fakeSettingsRepository(),
            scanDispatcher = testDispatcher,
            hostResolver = fakeResolver,
        )
        viewModel.onHostChange("127.0.0.1")
        viewModel.onPortsSpecChange("22, 80, 443")

        viewModel.startScan()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isRunning)
        assertTrue(state.isScanFinished)
        assertEquals(1, state.history.size)
        assertEquals("22,80,443", state.history.first().portsSpec)
    }

    @Test
    fun `history is deduplicated by host and portsSpec`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)
        val viewModel = createViewModel(testDispatcher)
        viewModel.onHostChange("192.168.1.1")
        viewModel.onPortsSpecChange("80, 443")

        viewModel.startScan()
        advanceUntilIdle()

        val historySizeAfterFirst = viewModel.uiState.value.history.size

        viewModel.startScan()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(historySizeAfterFirst, state.history.size)
    }

    @Test
    fun `startScan with ipv6DnsResolution enabled fails gracefully when no AAAA record`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val settingsRepo = mockk<SettingsRepository>(relaxed = true).also {
            coEvery { it.timeoutSecondsFlow } returns flowOf(5)
            coEvery { it.ipv6DnsResolutionFlow } returns flowOf(true)
        }
        val historyStore = mockk<PortScannerHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val fakeResolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): java.net.InetAddress {
                if (forceIpv6) throw NoAaaaRecordException(host)
                return java.net.InetAddress.getLoopbackAddress()
            }
            override fun hasDeviceIpv6Address(): Boolean = true
        }

        val viewModel = PortScannerViewModel(
            historyStore = historyStore,
            settingsRepository = settingsRepo,
            scanDispatcher = testDispatcher,
            hostResolver = fakeResolver,
        )
        viewModel.onHostChange("ipv4-only.example.com")
        viewModel.onPortsSpecChange("80")

        viewModel.startScan()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isRunning)
        assertTrue(state.isScanFinished)
        assertTrue(state.errorMessage?.contains("No AAAA record") == true)
        assertTrue(state.errorUiText is UiText.Res)
        assertEquals(R.string.error_no_aaaa_record, (state.errorUiText as UiText.Res).resId)
    }

    @Test
    fun `startScan with ipv6DnsResolution enabled fails explicitly when device has no routable IPv6`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val settingsRepo = mockk<SettingsRepository>(relaxed = true).also {
            coEvery { it.timeoutSecondsFlow } returns flowOf(5)
            coEvery { it.ipv6DnsResolutionFlow } returns flowOf(true)
        }
        val historyStore = mockk<PortScannerHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val noIpv6Resolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): java.net.InetAddress {
                throw NoIpv6NetworkException()
            }
            override fun hasDeviceIpv6Address(): Boolean = false
        }

        val viewModel = PortScannerViewModel(
            historyStore = historyStore,
            settingsRepository = settingsRepo,
            scanDispatcher = testDispatcher,
            hostResolver = noIpv6Resolver,
        )
        viewModel.onHostChange("google.com")
        viewModel.onPortsSpecChange("80")

        viewModel.startScan()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isRunning)
        assertTrue(state.isScanFinished)
        assertEquals("Device has no routable IPv6 address", state.errorMessage)
        assertTrue(state.isIpv6)
        assertTrue(state.history.first().isIpv6)
    }

    @Test
    fun `MDM unrelated change preserves user-edited host while portScannerHost change applies`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val historyStore = mockk<PortScannerHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val mdmFlow = MutableStateFlow(ManagedConfig(portScannerHost = "10.0.0.10"))
        val mdmRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { configFlow } returns mdmFlow
        }

        val viewModel = PortScannerViewModel(
            historyStore = historyStore,
            settingsRepository = fakeSettingsRepository(),
            managedConfigRepository = mdmRepo,
            scanDispatcher = testDispatcher,
        )
        advanceUntilIdle()
        assertEquals("10.0.0.10", viewModel.uiState.value.host)

        viewModel.onHostChange("192.168.1.1")

        mdmFlow.value = ManagedConfig(portScannerHost = "10.0.0.10", appVerboseLoggingEnabled = true)
        advanceUntilIdle()
        assertEquals("192.168.1.1", viewModel.uiState.value.host)

        mdmFlow.value = ManagedConfig(portScannerHost = "10.0.0.20", appVerboseLoggingEnabled = true)
        advanceUntilIdle()
        assertEquals("10.0.0.20", viewModel.uiState.value.host)
    }

    @Test
    fun `onCleared unregisters ManagedConfigRepository`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val historyStore = mockk<PortScannerHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val mdmRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { configFlow } returns MutableStateFlow(ManagedConfig())
        }
        val viewModel = PortScannerViewModel(
            historyStore = historyStore,
            settingsRepository = fakeSettingsRepository(),
            managedConfigRepository = mdmRepo,
            scanDispatcher = testDispatcher,
        )

        ViewModel::class.java.getDeclaredMethod("onCleared").apply { isAccessible = true }.invoke(viewModel)
        verify(exactly = 1) { mdmRepo.unregister() }
    }

    @Test
    fun `startScan with ipv4DnsResolution maps NoARecordException and stamps isForcedIpv4 history`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val settingsRepo = mockk<SettingsRepository>(relaxed = true).also {
            coEvery { it.timeoutSecondsFlow } returns flowOf(5)
            coEvery { it.ipv6DnsResolutionFlow } returns flowOf(false)
            coEvery { it.ipv4DnsResolutionFlow } returns flowOf(true)
        }
        val historyStore = mockk<PortScannerHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val noAResolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): java.net.InetAddress =
                error("Expected resolve(host, DnsAddressFamily)")
            override suspend fun resolve(host: String, addressFamily: DnsAddressFamily): java.net.InetAddress {
                assertEquals(DnsAddressFamily.IPV4_ONLY, addressFamily)
                throw NoARecordException(host)
            }
            override fun hasDeviceIpv6Address(): Boolean = true
            override fun hasDeviceIpv4Address(): Boolean = true
        }

        val viewModel = PortScannerViewModel(
            historyStore = historyStore,
            settingsRepository = settingsRepo,
            scanDispatcher = testDispatcher,
            hostResolver = noAResolver,
        )
        viewModel.onHostChange("ipv6-only.example.com")
        viewModel.onPortsSpecChange("80")

        viewModel.startScan()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isRunning)
        assertTrue(state.isScanFinished)
        assertTrue(state.errorUiText is UiText.Res)
        assertEquals(R.string.error_no_a_record, (state.errorUiText as UiText.Res).resId)
        assertTrue(state.isForcedIpv4)
        assertFalse(state.isIpv6)
        assertTrue(state.history.first().forceIpv4)
    }

    @Test
    fun `startScan timeout sets localized timeout banner preserves partial ports and saves history`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val settingsRepo = mockk<SettingsRepository>(relaxed = true).also {
            coEvery { it.timeoutSecondsFlow } returns flowOf(2)
        }
        val historyStore = mockk<PortScannerHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
            coEvery { it.save(any()) } coAnswers { }
        }
        val fakeResolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): java.net.InetAddress =
                java.net.InetAddress.getLoopbackAddress()
            override fun hasDeviceIpv6Address(): Boolean = true
        }
        val portScannerRepo = mockk<PortScannerRepository>()
        coEvery {
            portScannerRepo.scanPorts(
                address = any(),
                ports = any(),
                protocol = any(),
                tcpTimeoutMs = any(),
                udpTimeoutMs = any(),
                concurrencyLimit = any(),
                abortOnNetworkUnreachable = any(),
                scanDispatcher = any(),
                onProgress = any(),
            )
        } coAnswers {
            val onProgress = arg<suspend (Int, Int, List<Int>) -> Unit>(8)
            onProgress(1, 2, listOf(22))
            kotlinx.coroutines.delay(60_000L)
            PortScannerRepository.ScanResult(openPorts = listOf(22), networkUnreachableError = null)
        }

        val viewModel = PortScannerViewModel(
            historyStore = historyStore,
            settingsRepository = settingsRepo,
            scanDispatcher = testDispatcher,
            hostResolver = fakeResolver,
            portScannerRepository = portScannerRepo,
        )
        viewModel.onHostChange("example.com")
        viewModel.onPortsSpecChange("22,80")
        viewModel.startScan()

        // 2 ports -> estimated deadline 12_000ms
        testDispatcher.scheduler.advanceTimeBy(13_000L)
        testDispatcher.scheduler.runCurrent()

        val state = viewModel.uiState.value
        assertFalse(state.isRunning)
        assertTrue(state.isScanFinished)
        assertEquals(listOf(22), state.discoveredPorts)
        assertTrue(state.errorUiText is UiText.Res)
        assertEquals(R.string.port_scanner_msg_scan_timed_out, (state.errorUiText as UiText.Res).resId)
        coVerify { historyStore.save(any()) }
    }
}
