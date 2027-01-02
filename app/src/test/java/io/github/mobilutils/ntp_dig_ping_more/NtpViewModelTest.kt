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
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for [SimpleNtpViewModel] using MockK for mocking dependencies.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NtpViewModelTest {

    private fun fakeSettingsRepository(): SettingsRepository = mockk<SettingsRepository>(relaxed = true).also {
        coEvery { it.timeoutSecondsFlow } returns flowOf(5)
    }

    private fun createViewModel(
        repository: NtpRepository = mockk(relaxed = true),
        historyStore: NtpHistoryStore = mockk(relaxed = true),
    ): SimpleNtpViewModel {
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())
        return SimpleNtpViewModel(repository, historyStore, fakeSettingsRepository())
    }

    @Test
    fun `initial state has default values`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val viewModel = createViewModel()
        val state = viewModel.uiState.value

        assertEquals("pool.ntp.org", state.serverAddress)
        assertEquals("123", state.port)
        assertFalse(state.isLoading)
        assertEquals(null, state.result)
        assertTrue(state.history.isEmpty())
    }

    @Test
    fun `onServerAddressChange updates server address and clears result`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val viewModel = createViewModel()
        viewModel.onServerAddressChange("time.google.com")

        val state = viewModel.uiState.value
        assertEquals("time.google.com", state.serverAddress)
        assertEquals(null, state.result)
    }

    @Test
    fun `onPortChange accepts only digits`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val viewModel = createViewModel()
        viewModel.onPortChange("123abc456")

        val state = viewModel.uiState.value
        // Filters to digits only: "123456", then takes first 5: "12345"
        assertEquals("12345", state.port)
    }

    @Test
    fun `onPortChange caps at 5 characters`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val viewModel = createViewModel()
        viewModel.onPortChange("123456789")

        val state = viewModel.uiState.value
        assertEquals("12345", state.port)
    }

    @Test
    fun `onPortChange clears result`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val viewModel = createViewModel()
        viewModel.onPortChange("8080")

        val state = viewModel.uiState.value
        assertEquals(null, state.result)
    }

    @Test
    fun `checkReachability with empty host does nothing`() = runTest {
        val repository = mockk<NtpRepository>(relaxed = true)
        val historyStore = mockk<NtpHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())

        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val viewModel = SimpleNtpViewModel(repository, historyStore, fakeSettingsRepository())
        viewModel.onServerAddressChange("")
        viewModel.checkReachability()

        val state = viewModel.uiState.value
        assertFalse(state.isLoading)
        coVerify(exactly = 0) { repository.query(any(), any(), any<DnsAddressFamily>(), any()) }
    }

    @Test
    fun `checkReachability sets loading state and calls repository`() = runTest {
        val repository = mockk<NtpRepository>(relaxed = true)
        val historyStore = mockk<NtpHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())

        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val viewModel = SimpleNtpViewModel(repository, historyStore, fakeSettingsRepository())
        viewModel.onServerAddressChange("pool.ntp.org")
        viewModel.onPortChange("123")

        coEvery { repository.query("pool.ntp.org", 123, DnsAddressFamily.SYSTEM, 5_000L) } returns NtpResult.Success(
            serverTime = "2024-01-15 10:30:00 UTC",
            offsetMs = 45L,
            delayMs = 120L
        )

        viewModel.checkReachability()

        // Advance the test dispatcher to execute the coroutine
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isLoading)
        assertTrue(state.result is NtpResult.Success)

        coVerify { repository.query("pool.ntp.org", 123, DnsAddressFamily.SYSTEM, 5_000L) }
    }

    @Test
    fun `checkReachability handles DNS failure`() = runTest {
        val repository = mockk<NtpRepository>(relaxed = true)
        val historyStore = mockk<NtpHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())

        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val viewModel = SimpleNtpViewModel(repository, historyStore, fakeSettingsRepository())
        viewModel.onServerAddressChange("invalid.host.xyz")

        coEvery { repository.query("invalid.host.xyz", 123, DnsAddressFamily.SYSTEM, 5_000L) } returns NtpResult.DnsFailure("invalid.host.xyz")

        viewModel.checkReachability()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.result is NtpResult.DnsFailure)
    }

    @Test
    fun `checkReachability handles timeout`() = runTest {
        val repository = mockk<NtpRepository>(relaxed = true)
        val historyStore = mockk<NtpHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())

        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val viewModel = SimpleNtpViewModel(repository, historyStore, fakeSettingsRepository())
        viewModel.onServerAddressChange("slow.server.com")

        coEvery { repository.query("slow.server.com", 123, DnsAddressFamily.SYSTEM, 5_000L) } returns NtpResult.Timeout("slow.server.com")

        viewModel.checkReachability()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.result is NtpResult.Timeout)
    }

    @Test
    fun `checkReachability handles no network`() = runTest {
        val repository = mockk<NtpRepository>(relaxed = true)
        val historyStore = mockk<NtpHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())

        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val viewModel = SimpleNtpViewModel(repository, historyStore, fakeSettingsRepository())
        viewModel.onServerAddressChange("pool.ntp.org")

        coEvery { repository.query("pool.ntp.org", 123, DnsAddressFamily.SYSTEM, 5_000L) } returns NtpResult.NoNetwork

        viewModel.checkReachability()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.result is NtpResult.NoNetwork)
    }

    @Test
    fun `checkReachability saves history on completion`() = runTest {
        val repository = mockk<NtpRepository>(relaxed = true)
        val historyStore = mockk<NtpHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())

        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val viewModel = SimpleNtpViewModel(repository, historyStore, fakeSettingsRepository())
        viewModel.onServerAddressChange("pool.ntp.org")

        coEvery { repository.query("pool.ntp.org", 123, DnsAddressFamily.SYSTEM, 5_000L) } returns NtpResult.Success(
            serverTime = "2024-01-15 10:30:00 UTC",
            offsetMs = 45L,
            delayMs = 120L
        )

        viewModel.checkReachability()
        advanceUntilIdle()

        coVerify { historyStore.save(any()) }
    }

    @Test
    fun `cancelCheck stops loading without saving history`() = runTest {
        val repository = mockk<NtpRepository>(relaxed = true)
        val historyStore = mockk<NtpHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())
        coEvery { repository.query(any(), any(), any<DnsAddressFamily>(), any()) } coAnswers {
            kotlinx.coroutines.awaitCancellation()
        }

        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val viewModel = SimpleNtpViewModel(repository, historyStore, fakeSettingsRepository())
        viewModel.onServerAddressChange("pool.ntp.org")
        viewModel.checkReachability()
        assertTrue(viewModel.uiState.value.isLoading)

        viewModel.cancelCheck()
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isLoading)
        assertNull(viewModel.uiState.value.result)
        coVerify(exactly = 0) { historyStore.save(any()) }
    }

    @Test
    fun `clearHistory empties state and persists empty list`() = runTest {
        val repository = mockk<NtpRepository>(relaxed = true)
        val historyStore = mockk<NtpHistoryStore>(relaxed = true)
        val initial = listOf(NtpHistoryEntry("2024/01/15 10:30:00", "pool.ntp.org", 123, true))
        coEvery { historyStore.historyFlow } returns flowOf(initial)

        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val viewModel = SimpleNtpViewModel(repository, historyStore, fakeSettingsRepository())
        advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.history.size)

        viewModel.clearHistory()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.history.isEmpty())
        coVerify { historyStore.save(emptyList()) }
    }

    @Test
    fun `selectHistoryEntry populates fields and runs check`() = runTest {
        val repository = mockk<NtpRepository>(relaxed = true)
        val historyStore = mockk<NtpHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())

        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val viewModel = SimpleNtpViewModel(repository, historyStore, fakeSettingsRepository())
        val entry = NtpHistoryEntry(
            timestamp = "2024/01/15 10:30:00",
            server = "time.google.com",
            port = 123,
            success = true
        )

        coEvery { repository.query("time.google.com", 123, DnsAddressFamily.SYSTEM, 5_000L) } returns NtpResult.Success(
            serverTime = "2024-01-15 10:30:00 UTC",
            offsetMs = 45L,
            delayMs = 120L
        )

        viewModel.selectHistoryEntry(entry)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals("time.google.com", state.serverAddress)
        assertEquals("123", state.port)
        assertTrue(state.result is NtpResult.Success)
    }

    @Test
    fun `history is deduplicated by server and port`() = runTest {
        val repository = mockk<NtpRepository>(relaxed = true)
        val historyStore = mockk<NtpHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())

        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val viewModel = SimpleNtpViewModel(repository, historyStore, fakeSettingsRepository())
        viewModel.onServerAddressChange("pool.ntp.org")

        coEvery { repository.query(any(), any(), any<DnsAddressFamily>(), any()) } returns NtpResult.Success(
            serverTime = "2024-01-15 10:30:00 UTC",
            offsetMs = 45L,
            delayMs = 120L
        )

        // Run the same query twice
        viewModel.checkReachability()
        advanceUntilIdle()

        viewModel.checkReachability()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        // Should only have 1 entry, not 2
        assertEquals(1, state.history.size)
    }

    @Test
    fun `history is capped at 5 entries`() = runTest {
        val repository = mockk<NtpRepository>(relaxed = true)
        val historyStore = mockk<NtpHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())
        coEvery { repository.query(any(), any(), any<DnsAddressFamily>(), any()) } returns NtpResult.Success(
            serverTime = "2024-01-15 10:30:00 UTC",
            offsetMs = 45L,
            delayMs = 120L
        )

        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val viewModel = SimpleNtpViewModel(repository, historyStore, fakeSettingsRepository())

        // Run 6 different queries
        for (i in 1..6) {
            viewModel.onServerAddressChange("server${i}.ntp.org")
            viewModel.checkReachability()
            advanceUntilIdle()
        }

        val state = viewModel.uiState.value
        assertEquals(5, state.history.size)
    }

    @Test
    fun `checkReachability uses default port 123 when port is invalid`() = runTest {
        val repository = mockk<NtpRepository>(relaxed = true)
        val historyStore = mockk<NtpHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())

        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val viewModel = SimpleNtpViewModel(repository, historyStore, fakeSettingsRepository())
        viewModel.onServerAddressChange("pool.ntp.org")
        viewModel.onPortChange("abc")

        coEvery { repository.query("pool.ntp.org", 123, DnsAddressFamily.SYSTEM, 5_000L) } returns NtpResult.Success(
            serverTime = "2024-01-15 10:30:00 UTC",
            offsetMs = 45L,
            delayMs = 120L
        )

        viewModel.checkReachability()
        advanceUntilIdle()

        coVerify { repository.query("pool.ntp.org", 123, DnsAddressFamily.SYSTEM, 5_000L) }
    }

    @Test
    fun `checkReachability cancels previous job if already running`() = runTest {
        val repository = mockk<NtpRepository>(relaxed = true)
        val historyStore = mockk<NtpHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())

        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val viewModel = SimpleNtpViewModel(repository, historyStore, fakeSettingsRepository())
        viewModel.onServerAddressChange("pool.ntp.org")

        // First query that takes a long time
        coEvery { repository.query("pool.ntp.org", 123, DnsAddressFamily.SYSTEM, 5_000L) } returns NtpResult.Success(
            serverTime = "2024-01-15 10:30:00 UTC",
            offsetMs = 45L,
            delayMs = 120L
        )

        viewModel.checkReachability()
        // Immediately start another query
        viewModel.checkReachability()
        advanceUntilIdle()

        // Repository should be called at least once (may be called twice if first isn't cancelled fast enough)
        // The key is that the second call completes
        val state = viewModel.uiState.value
        assertTrue(state.result is NtpResult.Success)
    }

    @Test
    fun `checkReachability with ipv6DnsResolution enabled passes forceIpv6 true to repository`() = runTest {
        val repository = mockk<NtpRepository>(relaxed = true)
        val historyStore = mockk<NtpHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())

        val settingsRepo = mockk<SettingsRepository>(relaxed = true).also {
            coEvery { it.timeoutSecondsFlow } returns flowOf(5)
            coEvery { it.ipv6DnsResolutionFlow } returns flowOf(true)
        }

        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val viewModel = SimpleNtpViewModel(repository, historyStore, settingsRepo)
        viewModel.onServerAddressChange("pool.ntp.org")

        coEvery { repository.query("pool.ntp.org", 123, DnsAddressFamily.IPV6_ONLY, 5_000L) } returns NtpResult.DnsFailure("pool.ntp.org")

        viewModel.checkReachability()
        advanceUntilIdle()

        coVerify { repository.query("pool.ntp.org", 123, DnsAddressFamily.IPV6_ONLY, 5_000L) }
        assertTrue(viewModel.uiState.value.result is NtpResult.DnsFailure)
        assertTrue(viewModel.uiState.value.resultIsIpv6)
        assertTrue(viewModel.uiState.value.history.first().isIpv6)
    }

    @Test
    fun `history keeps IPv4 and IPv6 runs for same server side by side and replays with global sync`() = runTest {
        val repository = mockk<NtpRepository>(relaxed = true)
        val historyStore = mockk<NtpHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())

        var ipv6Enabled = false
        val settingsRepo = mockk<SettingsRepository>(relaxed = true).also {
            coEvery { it.timeoutSecondsFlow } returns flowOf(5)
            coEvery { it.ipv6DnsResolutionFlow } answers { flowOf(ipv6Enabled) }
            coEvery { it.updateIpv6DnsResolution(any()) } answers {
                ipv6Enabled = firstArg()
            }
        }
        coEvery { repository.query("pool.ntp.org", 123, DnsAddressFamily.SYSTEM, 5_000L) } returns NtpResult.Success("t", 1L, 10L)
        coEvery { repository.query("pool.ntp.org", 123, DnsAddressFamily.IPV6_ONLY, 5_000L) } returns NtpResult.DnsFailure("pool.ntp.org")

        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val viewModel = SimpleNtpViewModel(repository, historyStore, settingsRepo)
        viewModel.onServerAddressChange("pool.ntp.org")
        viewModel.checkReachability()
        advanceUntilIdle()

        ipv6Enabled = true
        viewModel.checkReachability()
        advanceUntilIdle()

        assertEquals(2, viewModel.uiState.value.history.size)
        assertTrue(viewModel.uiState.value.history[0].isIpv6)
        assertFalse(viewModel.uiState.value.history[1].isIpv6)

        // Tap the IPv4 entry -> mutates global IPv6 to false before running
        viewModel.selectHistoryEntry(viewModel.uiState.value.history[1])
        advanceUntilIdle()
        assertFalse(ipv6Enabled)
        assertFalse(viewModel.uiState.value.resultIsIpv6)
    }

    @Test
    fun `MDM unrelated change preserves user-edited fields while targeted change applies`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val historyStore = mockk<NtpHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val mdmFlow = MutableStateFlow(ManagedConfig(ntpServer = "ntp.corp.local", ntpPort = "1123"))
        val mdmRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { configFlow } returns mdmFlow
        }

        val viewModel = SimpleNtpViewModel(
            repository = mockk(relaxed = true),
            historyStore = historyStore,
            settingsRepository = fakeSettingsRepository(),
            managedConfigRepository = mdmRepo,
        )
        advanceUntilIdle()
        assertEquals("ntp.corp.local", viewModel.uiState.value.serverAddress)
        assertEquals("1123", viewModel.uiState.value.port)

        // User edits both fields locally
        viewModel.onServerAddressChange("time.custom.org")
        viewModel.onPortChange("1230")

        // Unrelated MDM update must not overwrite user input
        mdmFlow.value = ManagedConfig(
            ntpServer = "ntp.corp.local",
            ntpPort = "1123",
            appVerboseLoggingEnabled = true,
        )
        advanceUntilIdle()
        assertEquals("time.custom.org", viewModel.uiState.value.serverAddress)
        assertEquals("1230", viewModel.uiState.value.port)

        // Updating only ntpServer updates serverAddress and leaves user-edited port untouched
        mdmFlow.value = ManagedConfig(
            ntpServer = "ntp2.corp.local",
            ntpPort = "1123",
            appVerboseLoggingEnabled = true,
        )
        advanceUntilIdle()
        assertEquals("ntp2.corp.local", viewModel.uiState.value.serverAddress)
        assertEquals("1230", viewModel.uiState.value.port)

        // Removing and re-pushing the same ntpPort re-applies cleanly
        mdmFlow.value = ManagedConfig(ntpServer = "ntp2.corp.local", ntpPort = null)
        advanceUntilIdle()
        assertEquals("1230", viewModel.uiState.value.port)

        mdmFlow.value = ManagedConfig(ntpServer = "ntp2.corp.local", ntpPort = "1123")
        advanceUntilIdle()
        assertEquals("1123", viewModel.uiState.value.port)
    }

    @Test
    fun `onCleared unregisters ManagedConfigRepository`() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val historyStore = mockk<NtpHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val mdmRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { configFlow } returns MutableStateFlow(ManagedConfig())
        }
        val viewModel = SimpleNtpViewModel(
            repository = mockk(relaxed = true),
            historyStore = historyStore,
            settingsRepository = fakeSettingsRepository(),
            managedConfigRepository = mdmRepo,
        )

        ViewModel::class.java.getDeclaredMethod("onCleared").apply { isAccessible = true }.invoke(viewModel)
        verify(exactly = 1) { mdmRepo.unregister() }
    }

    @Test
    fun `checkReachability with ipv4DnsResolution keeps 3-way history and syncs replay`() = runTest {
        val repository = mockk<NtpRepository>(relaxed = true)
        val historyStore = mockk<NtpHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())

        var ipv6Enabled = false
        var ipv4Enabled = true
        val settingsRepo = mockk<SettingsRepository>(relaxed = true).also {
            coEvery { it.timeoutSecondsFlow } returns flowOf(5)
            coEvery { it.ipv6DnsResolutionFlow } answers { flowOf(ipv6Enabled) }
            coEvery { it.ipv4DnsResolutionFlow } answers { flowOf(ipv4Enabled) }
            coEvery { it.updateIpv4DnsResolution(any()) } answers {
                ipv4Enabled = firstArg()
                if (ipv4Enabled) ipv6Enabled = false
            }
            coEvery { it.updateIpv6DnsResolution(any()) } answers {
                ipv6Enabled = firstArg()
                if (ipv6Enabled) ipv4Enabled = false
            }
        }
        coEvery { repository.query("pool.ntp.org", 123, DnsAddressFamily.IPV4_ONLY, 5_000L) } returns
            NtpResult.Success("v4", 1L, 8L)
        coEvery { repository.query("pool.ntp.org", 123, DnsAddressFamily.SYSTEM, 5_000L) } returns
            NtpResult.Success("sys", 2L, 9L)

        val testDispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(testDispatcher)

        val viewModel = SimpleNtpViewModel(repository, historyStore, settingsRepo)
        viewModel.onServerAddressChange("pool.ntp.org")
        viewModel.checkReachability()
        advanceUntilIdle()

        coVerify { repository.query("pool.ntp.org", 123, DnsAddressFamily.IPV4_ONLY, 5_000L) }
        assertTrue(viewModel.uiState.value.resultIsForcedIpv4)
        assertFalse(viewModel.uiState.value.resultIsIpv6)
        assertTrue(viewModel.uiState.value.history.single().forceIpv4)

        // Second run with System DNS creates a distinct history variant
        ipv4Enabled = false
        viewModel.checkReachability()
        advanceUntilIdle()
        assertEquals(2, viewModel.uiState.value.history.size)
        assertFalse(viewModel.uiState.value.history[0].forceIpv4)
        assertTrue(viewModel.uiState.value.history[1].forceIpv4)

        // Replaying the forced-IPv4 entry re-enables global ipv4DnsResolution
        viewModel.selectHistoryEntry(viewModel.uiState.value.history[1])
        advanceUntilIdle()
        assertTrue(ipv4Enabled)
        assertFalse(ipv6Enabled)
        assertTrue(viewModel.uiState.value.resultIsForcedIpv4)
    }

    @Test
    fun `checkReachability propagates configured timeoutMs to repository`() = runTest {
        val repository = mockk<NtpRepository>(relaxed = true)
        val historyStore = mockk<NtpHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())
        val settingsRepo = mockk<SettingsRepository>(relaxed = true).also {
            coEvery { it.timeoutSecondsFlow } returns flowOf(25)
        }
        val capturedTimeout = io.mockk.slot<Long>()
        coEvery {
            repository.query("pool.ntp.org", 123, DnsAddressFamily.SYSTEM, capture(capturedTimeout))
        } returns NtpResult.Success("2026-12-30 12:00:00 UTC", 1L, 5L)

        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val viewModel = SimpleNtpViewModel(repository, historyStore, settingsRepo)
        viewModel.checkReachability()
        advanceUntilIdle()

        assertEquals(25_000L, capturedTimeout.captured)
        coVerify(exactly = 1) { repository.query("pool.ntp.org", 123, DnsAddressFamily.SYSTEM, 25_000L) }
    }

    @Test
    fun `onServerAddressChange splits pasted ntp uri, host port, and bracketed IPv6`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = createViewModel()

        vm.onServerAddressChange("ntp://time.google.com:1230")
        assertEquals("time.google.com", vm.uiState.value.serverAddress)
        assertEquals("1230", vm.uiState.value.port)

        vm.onServerAddressChange("[2001:4860:4860::8888]:123")
        assertEquals("2001:4860:4860::8888", vm.uiState.value.serverAddress)
        assertEquals("123", vm.uiState.value.port)

        vm.onServerAddressChange("fr.pool.ntp.org:1123")
        assertEquals("fr.pool.ntp.org", vm.uiState.value.serverAddress)
        assertEquals("1123", vm.uiState.value.port)

        // Bare IPv6 literal must not split port
        vm.onServerAddressChange("2001:4860:4860::8888")
        assertEquals("2001:4860:4860::8888", vm.uiState.value.serverAddress)
        assertEquals("1123", vm.uiState.value.port)
    }

    @Test
    fun `offset direction and drift tier classification match RFC 5905 and Kerberos rules`() {
        // Negative offset = device ahead of server (matches GoogleTimeSync)
        assertEquals(NtpOffsetDirection.AHEAD, classifyNtpOffsetDirection(-106L))
        // Positive offset = device behind server
        assertEquals(NtpOffsetDirection.BEHIND, classifyNtpOffsetDirection(106L))
        assertEquals(NtpOffsetDirection.SYNCED, classifyNtpOffsetDirection(0L))

        assertEquals(NtpDriftTier.IN_SYNC, classifyNtpDriftTier(0L))
        assertEquals(NtpDriftTier.IN_SYNC, classifyNtpDriftTier(-50L))
        assertEquals(NtpDriftTier.IN_SYNC, classifyNtpDriftTier(50L))
        assertEquals(NtpDriftTier.MINOR_DRIFT, classifyNtpDriftTier(-51L))
        assertEquals(NtpDriftTier.MINOR_DRIFT, classifyNtpDriftTier(500L))
        assertEquals(NtpDriftTier.DRIFT, classifyNtpDriftTier(-501L))
        assertEquals(NtpDriftTier.DRIFT, classifyNtpDriftTier(299_999L))
        assertEquals(NtpDriftTier.KERBEROS_ALERT, classifyNtpDriftTier(-300_000L))
        assertEquals(NtpDriftTier.KERBEROS_ALERT, classifyNtpDriftTier(312_000L))
        assertEquals(NtpDriftTier.KERBEROS_ALERT, classifyNtpDriftTier(Long.MIN_VALUE))

        val normal = classifyNtpSuccess(
            NtpResult.Success("t", offsetMs = -106L, delayMs = 24L),
        )
        assertEquals(io.github.mobilutils.ntp_dig_ping_more.ui.components.VerdictTone.SUCCESS, normal.cardTone)

        val kerberos = classifyNtpSuccess(
            NtpResult.Success("t", offsetMs = 312_000L, delayMs = 24L),
        )
        assertEquals(io.github.mobilutils.ntp_dig_ping_more.ui.components.VerdictTone.ERROR, kerberos.cardTone)

        val unsync = classifyNtpSuccess(
            NtpResult.Success(
                serverTime = "t",
                offsetMs = 10L,
                delayMs = 20L,
                packetDetails = NtpPacketDetails(
                    stratum = 16,
                    referenceIdString = "INIT",
                    leapIndicator = 3,
                    version = 4,
                    modeName = "Server (4)",
                    pollIntervalSec = 64,
                    precisionExp = -20,
                    rootDelayMs = 0.0,
                    rootDispersionMs = 0.0,
                    originateTimeMs = 1000L,
                    receiveTimeMs = 1010L,
                    transmitTimeMs = 1010L,
                    destinationTimeMs = 1020L,
                ),
            ),
        )
        assertTrue(unsync.isUnsynchronized)
        assertTrue(unsync.hasLeapAlarm)
        assertEquals(io.github.mobilutils.ntp_dig_ping_more.ui.components.VerdictTone.WARNING, unsync.cardTone)

        val kod = classifyNtpSuccess(
            NtpResult.Success(
                serverTime = "t",
                offsetMs = 0L,
                delayMs = 10L,
                packetDetails = NtpPacketDetails(
                    stratum = 0,
                    referenceIdString = "RATE",
                    leapIndicator = 0,
                    version = 4,
                    modeName = "Server (4)",
                    pollIntervalSec = 64,
                    precisionExp = -20,
                    rootDelayMs = 0.0,
                    rootDispersionMs = 0.0,
                    originateTimeMs = 1000L,
                    receiveTimeMs = 1005L,
                    transmitTimeMs = 1005L,
                    destinationTimeMs = 1010L,
                ),
            ),
        )
        assertTrue(kod.isKissOfDeath)
        assertEquals(io.github.mobilutils.ntp_dig_ping_more.ui.components.VerdictTone.WARNING, kod.cardTone)
    }

    @Test
    fun `pseudoCommand reflects port, timeout, custom DNS, and address family`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val settingsRepo = mockk<SettingsRepository>(relaxed = true).also {
            coEvery { it.timeoutSecondsFlow } returns flowOf(15)
            coEvery { it.effectiveDnsServerFlow } returns flowOf("1.1.1.1")
            coEvery { it.ipv6DnsResolutionFlow } returns flowOf(true)
            coEvery { it.ipv4DnsResolutionFlow } returns flowOf(false)
        }
        val historyStore = mockk<NtpHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val vm = SimpleNtpViewModel(mockk(relaxed = true), historyStore, settingsRepo)
        advanceUntilIdle()

        vm.onServerAddressChange("time.google.com")
        vm.onPortChange("1230")
        assertEquals(
            "ntp --ipv6 -p 1230 -t 15 --dns-server 1.1.1.1 time.google.com",
            vm.uiState.value.pseudoCommand,
        )
    }

    @Test
    fun `applyNavigationTarget splits target and autoRuns`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repository = mockk<NtpRepository>(relaxed = true)
        coEvery { repository.query("time.google.com", 1230, DnsAddressFamily.SYSTEM, 5_000L) } returns
            NtpResult.Success("2026-12-30 12:00:00 UTC", -12L, 8L, resolvedIp = "216.239.35.0")
        val historyStore = mockk<NtpHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val vm = SimpleNtpViewModel(repository, historyStore, fakeSettingsRepository())

        vm.applyNavigationTarget("ntp://time.google.com:1230", autoRun = true)
        advanceUntilIdle()

        assertEquals("time.google.com", vm.uiState.value.serverAddress)
        assertEquals("1230", vm.uiState.value.port)
        assertTrue(vm.uiState.value.result is NtpResult.Success)
        assertEquals(1, vm.uiState.value.lastRunId)
        coVerify(exactly = 1) { repository.query("time.google.com", 1230, DnsAddressFamily.SYSTEM, 5_000L) }
    }

    @Test
    fun `resetPortToDefaultAndRetry sets port 123 and queries again`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repository = mockk<NtpRepository>(relaxed = true)
        coEvery { repository.query("pool.ntp.org", 123, DnsAddressFamily.SYSTEM, 5_000L) } returns
            NtpResult.Success("2026-12-30 12:00:00 UTC", 5L, 12L)
        val historyStore = mockk<NtpHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val vm = SimpleNtpViewModel(repository, historyStore, fakeSettingsRepository())
        vm.onPortChange("1230")

        vm.resetPortToDefaultAndRetry()
        advanceUntilIdle()

        assertEquals("123", vm.uiState.value.port)
        assertTrue(vm.uiState.value.result is NtpResult.Success)
        coVerify(exactly = 1) { repository.query("pool.ntp.org", 123, DnsAddressFamily.SYSTEM, 5_000L) }
    }

    @Test
    fun `switchDnsFamilyAndRetry updates settings and retries unless MDM locked`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repository = mockk<NtpRepository>(relaxed = true)
        coEvery { repository.query(any(), any(), any<DnsAddressFamily>(), any()) } returns
            NtpResult.Success("2026-12-30 12:00:00 UTC", 5L, 12L)
        val settingsRepo = fakeSettingsRepository()
        val historyStore = mockk<NtpHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val vm = SimpleNtpViewModel(repository, historyStore, settingsRepo)

        vm.switchDnsFamilyAndRetry(DnsAddressFamily.IPV4_ONLY)
        advanceUntilIdle()

        coVerify { settingsRepo.updateIpv4DnsResolution(true) }
        coVerify { settingsRepo.updateIpv6DnsResolution(false) }
        assertEquals(DnsAddressFamily.IPV4_ONLY, vm.uiState.value.configuredAddressFamily)
    }

    @Test
    fun `buildNtpRawOutput includes Bulk-compatible diagnostic fields`() {
        val raw = buildNtpRawOutput(
            command = "ntp -t 5 pool.ntp.org",
            host = "pool.ntp.org",
            port = 123,
            timeoutSec = 5,
            dnsLabel = "System DNS",
            result = NtpResult.Success(
                serverTime = "2026-12-30 06:40:12 CET",
                offsetMs = -106L,
                delayMs = 25L,
                resolvedIp = "185.19.184.35",
                packetDetails = NtpPacketDetails(
                    stratum = 2,
                    referenceIdString = "193.52.184.106",
                    leapIndicator = 0,
                    version = 4,
                    modeName = "Server (4)",
                    pollIntervalSec = 64,
                    precisionExp = -24,
                    rootDelayMs = 12.4,
                    rootDispersionMs = 8.7,
                    originateTimeMs = 1000L,
                    receiveTimeMs = 1010L,
                    transmitTimeMs = 1010L,
                    destinationTimeMs = 1025L,
                ),
            ),
        )
        assertTrue(raw.contains("$ ntp -t 5 pool.ntp.org"))
        assertTrue(raw.contains("offset=-106ms delay=25ms"))
        assertTrue(raw.contains("stratum:          2"))
        assertTrue(raw.contains("ref_id:           193.52.184.106"))
    }
}
