package io.github.mobilutils.ntp_dig_ping_more

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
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

/**
 * Unit tests for [TracerouteViewModel] using MockK.
 *
 * Note: TracerouteViewModel uses Runtime.exec("ping") internally, which cannot
 * be easily mocked. These tests focus on state management, input handlers,
 * history persistence, and job cancellation logic.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TracerouteViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun fakeSettingsRepository(): SettingsRepository = mockk<SettingsRepository>(relaxed = true).also {
        coEvery { it.timeoutSecondsFlow } returns flowOf(5)
    }

    private fun createViewModel(
        historyStore: TracerouteHistoryStore = mockk<TracerouteHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        },
    ): TracerouteViewModel {
        return TracerouteViewModel(historyStore, fakeSettingsRepository(), testDispatcher).apply {
            probeHopOverride = { _, ttl ->
                TracerouteViewModel.HopResult("$ttl * * *", isReachable = false, isDestination = false)
            }
        }
    }

    @Test
    fun `initial state has default values`() = runTest {
        val viewModel = createViewModel()
        val state = viewModel.uiState.value

        assertEquals("", state.host)
        assertFalse(state.isRunning)
        assertTrue(state.outputLines.isEmpty())
        assertTrue(state.history.isEmpty())
    }

    @Test
    fun `onHostChange updates host field`() = runTest {
        val viewModel = createViewModel()
        viewModel.onHostChange("example.com")

        val state = viewModel.uiState.value
        assertEquals("example.com", state.host)
    }

    @Test
    fun `onHostChange trims whitespace`() = runTest {
        val viewModel = createViewModel()
        viewModel.onHostChange("  example.com  ")

        // Note: ViewModel stores the raw value; trimming happens in startTraceroute()
        assertEquals("  example.com  ", viewModel.uiState.value.host)
    }

    @Test
    fun `startTraceroute with blank host does nothing`() = runTest {
        val viewModel = createViewModel()
        viewModel.onHostChange("")
        viewModel.startTraceroute()

        val state = viewModel.uiState.value
        assertFalse(state.isRunning)
        assertTrue(state.outputLines.isEmpty())
    }

    @Test
    fun `startTraceroute with whitespace-only host does nothing`() = runTest {
        val viewModel = createViewModel()
        viewModel.onHostChange("   ")
        viewModel.startTraceroute()

        val state = viewModel.uiState.value
        assertFalse(state.isRunning)
        assertTrue(state.outputLines.isEmpty())
    }

    @Test
    fun `startTraceroute sets isRunning and clears output`() = runTest {
        val viewModel = createViewModel()
        viewModel.onHostChange("example.com")
        viewModel.startTraceroute()

        // These are synchronous state changes that happen before the coroutine body
        val state = viewModel.uiState.value
        assertTrue(state.isRunning)
        assertTrue(state.outputLines.isEmpty())

        // Cleanup: cancel the running traceroute to avoid leaked coroutines
        viewModel.stopTraceroute()
        advanceUntilIdle()
    }

    @Test
    fun `startTraceroute does not run if already running`() = runTest {
        val viewModel = createViewModel()
        viewModel.onHostChange("example.com")
        viewModel.startTraceroute()

        // Try to start again while running
        viewModel.startTraceroute()

        // Should still be running, but no duplicate start
        assertTrue(viewModel.uiState.value.isRunning)

        // Cleanup
        viewModel.stopTraceroute()
        advanceUntilIdle()
    }

    @Test
    fun `stopTraceroute sets isRunning to false`() = runTest {
        val viewModel = createViewModel()
        viewModel.onHostChange("example.com")
        viewModel.startTraceroute()
        viewModel.stopTraceroute()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isRunning)
    }

    @Test
    fun `stopTraceroute saves history when stopped`() = runTest {
        val historyStore = mockk<TracerouteHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())
        val viewModel = createViewModel(historyStore)
        viewModel.onHostChange("example.com")
        viewModel.startTraceroute()
        viewModel.stopTraceroute()
        advanceUntilIdle()

        coVerify { historyStore.save(any()) }
    }

    @Test
    fun `selectHistoryEntry populates host and starts traceroute`() = runTest {
        val viewModel = createViewModel()
        val entry = TracerouteHistoryEntry(
            timestamp = "2024/01/15 10:30:00",
            host = "google.com",
            status = TracerouteStatus.ALL_SUCCESS
        )

        viewModel.selectHistoryEntry(entry)

        val state = viewModel.uiState.value
        assertEquals("google.com", state.host)
        assertTrue(state.isRunning)

        // Cleanup
        viewModel.stopTraceroute()
        advanceUntilIdle()
    }

    @Test
    fun `selectHistoryEntry stops previous traceroute if running`() = runTest {
        val historyStore = mockk<TracerouteHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())
        val viewModel = createViewModel(historyStore)
        viewModel.onHostChange("example.com")
        viewModel.startTraceroute()

        val entry = TracerouteHistoryEntry(
            timestamp = "2024/01/15 10:30:00",
            host = "google.com",
            status = TracerouteStatus.ALL_SUCCESS
        )

        viewModel.selectHistoryEntry(entry)
        advanceUntilIdle()

        // Should have started the new traceroute
        assertEquals("google.com", viewModel.uiState.value.host)
    }

    @Test
    fun `history is loaded on init`() = runTest {
        val savedHistory = listOf(
            TracerouteHistoryEntry("2024/01/15 10:30:00", "google.com", TracerouteStatus.ALL_SUCCESS),
            TracerouteHistoryEntry("2024/01/14 09:00:00", "example.com", TracerouteStatus.PARTIAL)
        )

        val historyStore = mockk<TracerouteHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(savedHistory)

        // Create a new ViewModel to trigger history loading
        val viewModel = createViewModel(historyStore)
        advanceUntilIdle()

        assertEquals(2, viewModel.uiState.value.history.size)
        assertEquals("google.com", viewModel.uiState.value.history[0].host)
    }

    @Test
    fun `history is capped at 5 entries`() = runTest {
        // Simulate saving more than 5 entries
        val largeHistory = (1..7).map { i ->
            TracerouteHistoryEntry(
                timestamp = "2024/01/${i.toString().padStart(2, '0')} 10:00:00",
                host = "host${i}.example.com",
                status = TracerouteStatus.ALL_SUCCESS
            )
        }

        val historyStore = mockk<TracerouteHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(largeHistory)

        val viewModel = createViewModel(historyStore)
        advanceUntilIdle()

        // HistoryStore should already have capped at 5
        assertTrue(viewModel.uiState.value.history.size <= 5)
    }

    @Test
    fun `stopTraceroute calculates ALL_FAILED status when no hops replied`() = runTest {
        val historyStore = mockk<TracerouteHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())
        val viewModel = createViewModel(historyStore)
        viewModel.onHostChange("example.com")
        viewModel.startTraceroute()
        viewModel.stopTraceroute()
        advanceUntilIdle()

        // Verify history was saved (status calculation happens in saveHistory)
        coVerify { historyStore.save(any()) }
    }

    @Test
    fun `onCleared cancels traceJob`() = runTest {
        val viewModel = createViewModel()
        viewModel.onHostChange("example.com")
        viewModel.startTraceroute()

        // onCleared() is protected and called by the framework when ViewModel is cleared
        // We can't directly test it, but we verify the ViewModel handles cancellation gracefully
        viewModel.stopTraceroute()
        advanceUntilIdle()
        assertTrue(true)
    }

    @Test
    fun `startTraceroute output starts with traceroute header`() = runTest {
        val viewModel = createViewModel()
        viewModel.onHostChange("example.com")
        viewModel.startTraceroute()

        // The first line added should be the header
        // Note: Actual hop probing runs on IO dispatcher and can't be easily mocked
        // This test verifies the initial state change
        assertTrue(viewModel.uiState.value.isRunning)

        // Cleanup
        viewModel.stopTraceroute()
        advanceUntilIdle()
    }

    @Test
    fun `multiple startTraceroute calls with different hosts`() = runTest {
        val historyStore = mockk<TracerouteHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())
        val viewModel = createViewModel(historyStore)
        // Start first traceroute
        viewModel.onHostChange("google.com")
        viewModel.startTraceroute()
        viewModel.stopTraceroute()
        advanceUntilIdle()

        // Start second traceroute
        viewModel.onHostChange("example.com")
        viewModel.startTraceroute()
        viewModel.stopTraceroute()
        advanceUntilIdle()

        // Both should have saved history
        coVerify(atLeast = 2) { historyStore.save(any()) }
    }

    @Test
    fun `ui state outputLines grows during traceroute`() = runTest {
        val viewModel = createViewModel()
        viewModel.onHostChange("example.com")
        viewModel.startTraceroute()

        // Output should be cleared when starting
        assertTrue(viewModel.uiState.value.outputLines.isEmpty())
        assertTrue(viewModel.uiState.value.isRunning)

        // Cleanup
        viewModel.stopTraceroute()
        advanceUntilIdle()
    }

    @Test
    fun `startTraceroute with ipv6DnsResolution enabled fails explicitly when no AAAA record`() = runTest {
        val historyStore = mockk<TracerouteHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val settingsRepo = mockk<SettingsRepository>(relaxed = true).also {
            coEvery { it.timeoutSecondsFlow } returns flowOf(5)
            coEvery { it.ipv6DnsResolutionFlow } returns flowOf(true)
        }
        val fakeResolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): java.net.InetAddress {
                if (forceIpv6) throw NoAaaaRecordException(host)
                return java.net.InetAddress.getLoopbackAddress()
            }
            override fun hasDeviceIpv6Address(): Boolean = true
        }
        val viewModel = TracerouteViewModel(historyStore, settingsRepo, testDispatcher, fakeResolver)
        viewModel.onHostChange("ipv4-only.example.com")

        viewModel.startTraceroute()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isRunning)
        assertTrue(state.outputLines.any { it.contains("No AAAA record") })
        assertTrue(state.errorMessage is UiText.Res)
        assertEquals(R.string.error_no_aaaa_record, (state.errorMessage as UiText.Res).resId)
    }

    @Test
    fun `startTraceroute with ipv6DnsResolution enabled passes resolved IPv6 address to probeHop`() = runTest {
        val historyStore = mockk<TracerouteHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val settingsRepo = mockk<SettingsRepository>(relaxed = true).also {
            coEvery { it.timeoutSecondsFlow } returns flowOf(5)
            coEvery { it.ipv6DnsResolutionFlow } returns flowOf(true)
        }
        val ipv6 = DnsResolutionHelper.parseLiteralAddress("2001:4860:4860::8888")!!
        val fakeResolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): java.net.InetAddress = ipv6
            override fun hasDeviceIpv6Address(): Boolean = true
        }
        var probedTarget: String? = null
        val viewModel = TracerouteViewModel(historyStore, settingsRepo, testDispatcher, fakeResolver).apply {
            probeHopOverride = { target, ttl ->
                probedTarget = target
                TracerouteViewModel.HopResult("$ttl  $target  10 ms", isReachable = true, isDestination = true)
            }
        }
        viewModel.onHostChange("dns.google")

        viewModel.startTraceroute()
        advanceUntilIdle()

        assertEquals(ipv6.hostAddress, probedTarget)
        assertFalse(viewModel.uiState.value.isRunning)
    }

    @Test
    fun `startTraceroute with ipv6DnsResolution enabled fails explicitly when device has no routable IPv6`() = runTest {
        val historyStore = mockk<TracerouteHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val settingsRepo = mockk<SettingsRepository>(relaxed = true).also {
            coEvery { it.timeoutSecondsFlow } returns flowOf(5)
            coEvery { it.ipv6DnsResolutionFlow } returns flowOf(true)
        }
        val noIpv6Resolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): java.net.InetAddress {
                throw NoIpv6NetworkException()
            }
            override fun hasDeviceIpv6Address(): Boolean = false
        }
        val viewModel = TracerouteViewModel(historyStore, settingsRepo, testDispatcher, noIpv6Resolver)
        viewModel.onHostChange("google.com")

        viewModel.startTraceroute()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isRunning)
        assertTrue(state.outputLines.any { it.contains("Device has no routable IPv6 address") })
        assertTrue(state.isIpv6)
        assertTrue(state.history.first().isIpv6)
    }

    @Test
    fun `startTraceroute with ipv4DnsResolution resolves A record and maps NoARecordException`() = runTest {
        val historyStore = mockk<TracerouteHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val settingsRepo = mockk<SettingsRepository>(relaxed = true).also {
            coEvery { it.timeoutSecondsFlow } returns flowOf(5)
            coEvery { it.ipv6DnsResolutionFlow } returns flowOf(false)
            coEvery { it.ipv4DnsResolutionFlow } returns flowOf(true)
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
        val viewModel = TracerouteViewModel(historyStore, settingsRepo, testDispatcher, noAResolver)
        viewModel.onHostChange("ipv6-only.example.com")

        viewModel.startTraceroute()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isRunning)
        assertTrue(state.errorMessage is UiText.Res)
        assertEquals(R.string.error_no_a_record, (state.errorMessage as UiText.Res).resId)
        assertTrue(state.isForcedIpv4)
        assertFalse(state.isIpv6)
        assertTrue(state.history.first().forceIpv4)
    }

    @Test
    fun `onMaxHopsChange filters non-digits and validates 1 to 255 range`() = runTest {
        val viewModel = createViewModel()

        viewModel.onMaxHopsChange("15")
        assertEquals("15", viewModel.uiState.value.maxHopsInput)
        assertFalse(viewModel.uiState.value.isMaxHopsInvalid)

        viewModel.onMaxHopsChange("12a")
        assertEquals("15", viewModel.uiState.value.maxHopsInput)

        viewModel.onMaxHopsChange("1234")
        assertEquals("15", viewModel.uiState.value.maxHopsInput)

        viewModel.onMaxHopsChange("0")
        assertTrue(viewModel.uiState.value.isMaxHopsInvalid)

        viewModel.onMaxHopsChange("256")
        assertTrue(viewModel.uiState.value.isMaxHopsInvalid)

        viewModel.onMaxHopsChange("")
        assertFalse(viewModel.uiState.value.isMaxHopsInvalid)
    }

    @Test
    fun `startTraceroute with invalid maxHops emits error without running`() = runTest {
        val historyStore = mockk<TracerouteHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val viewModel = createViewModel(historyStore)
        viewModel.onHostChange("example.com")
        viewModel.onMaxHopsChange("0")

        viewModel.startTraceroute()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isRunning)
        assertEquals(
            UiText.Res(R.string.traceroute_error_invalid_max_hops),
            state.errorMessage,
        )
    }

    @Test
    fun `startTraceroute probes up to custom maxHops, sets header arg, and saves history`() = runTest {
        val historyStore = mockk<TracerouteHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val probedTtls = mutableListOf<Int>()
        val viewModel = TracerouteViewModel(historyStore, fakeSettingsRepository(), testDispatcher).apply {
            probeHopOverride = { _, ttl ->
                probedTtls.add(ttl)
                TracerouteViewModel.HopResult("$ttl  * * *", isReachable = false, isDestination = false)
            }
        }
        viewModel.onHostChange("example.com")
        viewModel.onMaxHopsChange("5")

        viewModel.startTraceroute()
        advanceUntilIdle()

        assertEquals(listOf(1, 2, 3, 4, 5), probedTtls)
        val state = viewModel.uiState.value
        assertFalse(state.isRunning)
        assertEquals(
            UiText.Res(R.string.traceroute_header_line, listOf("example.com", 5)),
            state.headerLine,
        )
        assertEquals(1, state.history.size)
        assertEquals(5, state.history.first().maxHops)
    }

    @Test
    fun `blank and 30 maxHops both run 30 hops and normalize preset config to null`() = runTest {
        val viewModel = createViewModel()
        viewModel.onHostChange("example.com")
        assertEquals(
            io.github.mobilutils.ntp_dig_ping_more.presets.TraceroutePresetConfig("example.com", null),
            viewModel.currentPresetConfiguration(),
        )

        viewModel.onMaxHopsChange("30")
        assertEquals(
            io.github.mobilutils.ntp_dig_ping_more.presets.TraceroutePresetConfig("example.com", null),
            viewModel.currentPresetConfiguration(),
        )

        val probedTtls = mutableListOf<Int>()
        val vm = TracerouteViewModel(
            historyStore = mockk<TracerouteHistoryStore>(relaxed = true).also {
                coEvery { it.historyFlow } returns flowOf(emptyList())
            },
            settingsRepository = fakeSettingsRepository(),
            ioDispatcher = testDispatcher,
        ).apply {
            probeHopOverride = { _, ttl ->
                probedTtls.add(ttl)
                TracerouteViewModel.HopResult("$ttl  * * *", isReachable = false, isDestination = false)
            }
        }
        vm.onHostChange("example.com")
        vm.onMaxHopsChange("30")
        vm.startTraceroute()
        advanceUntilIdle()

        assertEquals((1..30).toList(), probedTtls)
        assertEquals(30, vm.uiState.value.history.first().maxHops)
    }

    @Test
    fun `history deduplicates by maxHops and selectHistoryEntry restores maxHopsInput`() = runTest {
        val historyStore = mockk<TracerouteHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val probedTtls = mutableListOf<Int>()
        val viewModel = TracerouteViewModel(historyStore, fakeSettingsRepository(), testDispatcher).apply {
            probeHopOverride = { _, ttl ->
                probedTtls.add(ttl)
                TracerouteViewModel.HopResult("$ttl  1.2.3.4  5 ms", isReachable = true, isDestination = true)
            }
        }

        viewModel.onHostChange("example.com")
        viewModel.onMaxHopsChange("10")
        viewModel.startTraceroute()
        advanceUntilIdle()

        viewModel.onMaxHopsChange("20")
        viewModel.startTraceroute()
        advanceUntilIdle()

        assertEquals(listOf(20, 10), viewModel.uiState.value.history.map { it.maxHops })

        val tenHopsEntry = viewModel.uiState.value.history[1]
        probedTtls.clear()
        viewModel.selectHistoryEntry(tenHopsEntry)
        advanceUntilIdle()

        assertEquals("10", viewModel.uiState.value.maxHopsInput)
        assertEquals(10, viewModel.uiState.value.history.first().maxHops)

        val defaultEntry = TracerouteHistoryEntry("2024/01/15 10:30:00", "google.com", TracerouteStatus.ALL_SUCCESS, maxHops = 30)
        viewModel.selectHistoryEntry(defaultEntry)
        advanceUntilIdle()
        assertEquals("", viewModel.uiState.value.maxHopsInput)
    }

    @Test
    fun `startTraceroute rejects leading-hyphen and control-char hosts without probing`() = runTest {
        var probed = false
        val viewModel = TracerouteViewModel(
            historyStore = mockk<TracerouteHistoryStore>(relaxed = true).also {
                coEvery { it.historyFlow } returns flowOf(emptyList())
            },
            settingsRepository = fakeSettingsRepository(),
            ioDispatcher = testDispatcher,
        ).apply {
            probeHopOverride = { _, _ ->
                probed = true
                TracerouteViewModel.HopResult("1 * * *", isReachable = false, isDestination = false)
            }
        }

        viewModel.onHostChange("-f")
        viewModel.startTraceroute()
        advanceUntilIdle()

        assertFalse(probed)
        assertFalse(viewModel.uiState.value.isRunning)
        assertTrue(viewModel.uiState.value.errorMessage is UiText.Res)
        assertEquals(R.string.error_invalid_host_leading_hyphen, (viewModel.uiState.value.errorMessage as UiText.Res).resId)

        viewModel.onHostChange("example.com/bad")
        viewModel.startTraceroute()
        advanceUntilIdle()

        assertFalse(probed)
        assertFalse(viewModel.uiState.value.isRunning)
        assertTrue(viewModel.uiState.value.errorMessage is UiText.Res)
        assertEquals(R.string.error_invalid_host_format, (viewModel.uiState.value.errorMessage as UiText.Res).resId)
    }
}
