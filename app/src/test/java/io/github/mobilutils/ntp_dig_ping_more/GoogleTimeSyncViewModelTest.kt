package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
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
 * Unit tests for [GoogleTimeSyncViewModel] using MockK.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GoogleTimeSyncViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun fakeSettingsRepository(proxyEnabled: Boolean = false): SettingsRepository = mockk<SettingsRepository>(relaxed = true).also {
        coEvery { it.timeoutSecondsFlow } returns flowOf(5)
        coEvery { it.proxyConfigFlow } returns flowOf(io.github.mobilutils.ntp_dig_ping_more.settings.ProxyConfig(enabled = proxyEnabled))
    }

    private fun mockContext(): Context {
        val context = mockk<Context>(relaxed = true)
        // Configure context to return actual resource strings for testing
        every { context.getString(R.string.google_time_sync_error_no_network) } returns "No network connection"
        every { context.getString(R.string.google_time_sync_error_timeout) } returns "Request timed out"
        every { context.getString(R.string.google_time_sync_error_http, any()) } returns "HTTP error 500"
        every { context.getString(R.string.google_time_sync_error_parse, any()) } returns "Parse error: Missing field: current_time_millis"
        every { context.getString(R.string.google_time_sync_error_proxy, any()) } returns "Proxy error: test"
        every { context.getString(R.string.google_time_sync_error_unknown) } returns "Unknown error"
        return context
    }

    private fun createViewModel(
        repository: GoogleTimeSyncRepository = mockk(relaxed = true),
        historyStore: GoogleTimeSyncHistoryStore = mockk(relaxed = true),
    ): GoogleTimeSyncViewModel {
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())
        return GoogleTimeSyncViewModel(repository, historyStore, fakeSettingsRepository(), context = mockContext())
    }

    @Test
    fun `initial state is Idle with empty history`() = runTest {
        val viewModel = createViewModel()
        val state = viewModel.uiState.value

        assertTrue(state.syncState is GoogleTimeSyncUiState.Idle)
        assertTrue(state.history.isEmpty())
    }

    @Test
    fun `syncTime with blank URL uses default URL`() = runTest {
        val repository = mockk<GoogleTimeSyncRepository>(relaxed = true)
        val historyStore = mockk<GoogleTimeSyncHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())

        val defaultTimeResult = TimeSyncResult(
            serverTimeMillis = System.currentTimeMillis(),
            rttMillis = 120L,
            offsetMillis = 45L,
            correctedServerTimeMillis = System.currentTimeMillis(),
            requestTimestamp = System.currentTimeMillis(),
            responseTimestamp = System.currentTimeMillis()
        )

        coEvery { repository.fetchGoogleTime(GoogleTimeSyncRepository.DEFAULT_URL, DnsAddressFamily.SYSTEM, 5_000L) } returns
            GoogleTimeSyncResult.Success(defaultTimeResult)

        val viewModel = GoogleTimeSyncViewModel(repository, historyStore, fakeSettingsRepository(), context = mockContext())
        viewModel.syncTime("")
        advanceUntilIdle()

        coVerify { repository.fetchGoogleTime(GoogleTimeSyncRepository.DEFAULT_URL, DnsAddressFamily.SYSTEM, 5_000L) }
    }

    @Test
    fun `syncTime trims whitespace from URL`() = runTest {
        val repository = mockk<GoogleTimeSyncRepository>(relaxed = true)
        val historyStore = mockk<GoogleTimeSyncHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())

        val url = "  http://clients2.google.com/time/1/current  "
        val defaultTimeResult = TimeSyncResult(
            serverTimeMillis = System.currentTimeMillis(),
            rttMillis = 120L,
            offsetMillis = 45L,
            correctedServerTimeMillis = System.currentTimeMillis(),
            requestTimestamp = System.currentTimeMillis(),
            responseTimestamp = System.currentTimeMillis()
        )

        coEvery { repository.fetchGoogleTime(GoogleTimeSyncRepository.DEFAULT_URL, DnsAddressFamily.SYSTEM, 5_000L) } returns
            GoogleTimeSyncResult.Success(defaultTimeResult)

        val viewModel = GoogleTimeSyncViewModel(repository, historyStore, fakeSettingsRepository(), context = mockContext())
        viewModel.syncTime(url)
        advanceUntilIdle()

        coVerify { repository.fetchGoogleTime(GoogleTimeSyncRepository.DEFAULT_URL, DnsAddressFamily.SYSTEM, 5_000L) }
    }

    @Test
    fun `syncTime sets Loading state then Success on completion`() = runTest {
        val repository = mockk<GoogleTimeSyncRepository>(relaxed = true)
        val historyStore = mockk<GoogleTimeSyncHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())

        val timeResult = TimeSyncResult(
            serverTimeMillis = 1705312200000L,
            rttMillis = 120L,
            offsetMillis = 45L,
            correctedServerTimeMillis = 1705312200060L,
            requestTimestamp = 1705312199940L,
            responseTimestamp = 1705312200060L
        )

        coEvery { repository.fetchGoogleTime(any(), any<DnsAddressFamily>(), any()) } returns
            GoogleTimeSyncResult.Success(timeResult)

        val viewModel = GoogleTimeSyncViewModel(repository, historyStore, fakeSettingsRepository(), context = mockContext())
        viewModel.syncTime("http://clients2.google.com/time/1/current")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.syncState is GoogleTimeSyncUiState.Success)
        val successState = state.syncState as GoogleTimeSyncUiState.Success
        assertEquals(45L, successState.result.offsetMillis)
        assertEquals(120L, successState.result.rttMillis)
    }

    @Test
    fun `syncTime handles NoNetwork error`() = runTest {
        val repository = mockk<GoogleTimeSyncRepository>(relaxed = true)
        val historyStore = mockk<GoogleTimeSyncHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())

        coEvery { repository.fetchGoogleTime(any(), any<DnsAddressFamily>(), any()) } returns
            GoogleTimeSyncResult.NoNetwork

        val context = mockk<Context>(relaxed = true)
        every { context.getString(R.string.google_time_sync_error_no_network) } returns "No network connection"
        val viewModel = GoogleTimeSyncViewModel(repository, historyStore, fakeSettingsRepository(), context = context)
        viewModel.syncTime("http://clients2.google.com/time/1/current")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.syncState is GoogleTimeSyncUiState.Error)
        val errorState = state.syncState as GoogleTimeSyncUiState.Error
        assertEquals("No network connection", errorState.message)
    }

    @Test
    fun `syncTime handles Timeout error`() = runTest {
        val repository = mockk<GoogleTimeSyncRepository>(relaxed = true)
        val historyStore = mockk<GoogleTimeSyncHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())

        coEvery { repository.fetchGoogleTime(any(), any<DnsAddressFamily>(), any()) } returns
            GoogleTimeSyncResult.Timeout("http://clients2.google.com/time/1/current")

        val viewModel = GoogleTimeSyncViewModel(repository, historyStore, fakeSettingsRepository(), context = mockContext())
        viewModel.syncTime("http://clients2.google.com/time/1/current")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.syncState is GoogleTimeSyncUiState.Error)
        val errorState = state.syncState as GoogleTimeSyncUiState.Error
        assertEquals("Request timed out", errorState.message)
    }

    @Test
    fun `syncTime handles HttpError`() = runTest {
        val repository = mockk<GoogleTimeSyncRepository>(relaxed = true)
        val historyStore = mockk<GoogleTimeSyncHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())

        coEvery { repository.fetchGoogleTime(any(), any<DnsAddressFamily>(), any()) } returns
            GoogleTimeSyncResult.HttpError(500, "http://clients2.google.com/time/1/current")

        val viewModel = GoogleTimeSyncViewModel(repository, historyStore, fakeSettingsRepository(), context = mockContext())
        viewModel.syncTime("http://clients2.google.com/time/1/current")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.syncState is GoogleTimeSyncUiState.Error)
        val errorState = state.syncState as GoogleTimeSyncUiState.Error
        assertEquals("HTTP error 500", errorState.message)
    }

    @Test
    fun `syncTime handles ParseError`() = runTest {
        val repository = mockk<GoogleTimeSyncRepository>(relaxed = true)
        val historyStore = mockk<GoogleTimeSyncHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())

        coEvery { repository.fetchGoogleTime(any(), any<DnsAddressFamily>(), any()) } returns
            GoogleTimeSyncResult.ParseError("Missing field: current_time_millis")

        val viewModel = GoogleTimeSyncViewModel(repository, historyStore, fakeSettingsRepository(), context = mockContext())
        viewModel.syncTime("http://clients2.google.com/time/1/current")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.syncState is GoogleTimeSyncUiState.Error)
        val errorState = state.syncState as GoogleTimeSyncUiState.Error
        assertEquals("Parse error: Missing field: current_time_millis", errorState.message)
    }

    @Test
    fun `syncTime handles generic Error`() = runTest {
        val repository = mockk<GoogleTimeSyncRepository>(relaxed = true)
        val historyStore = mockk<GoogleTimeSyncHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())

        coEvery { repository.fetchGoogleTime(any(), any<DnsAddressFamily>(), any()) } returns
            GoogleTimeSyncResult.Error("Connection refused")

        val viewModel = GoogleTimeSyncViewModel(repository, historyStore, fakeSettingsRepository(), context = mockContext())
        viewModel.syncTime("http://clients2.google.com/time/1/current")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.syncState is GoogleTimeSyncUiState.Error)
        val errorState = state.syncState as GoogleTimeSyncUiState.Error
        assertEquals("Connection refused", errorState.message)
    }

    @Test
    fun `syncTime saves history on completion`() = runTest {
        val repository = mockk<GoogleTimeSyncRepository>(relaxed = true)
        val historyStore = mockk<GoogleTimeSyncHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())

        val timeResult = TimeSyncResult(
            serverTimeMillis = System.currentTimeMillis(),
            rttMillis = 120L,
            offsetMillis = 45L,
            correctedServerTimeMillis = System.currentTimeMillis(),
            requestTimestamp = System.currentTimeMillis(),
            responseTimestamp = System.currentTimeMillis()
        )

        coEvery { repository.fetchGoogleTime(any(), any<DnsAddressFamily>(), any()) } returns
            GoogleTimeSyncResult.Success(timeResult)

        val viewModel = GoogleTimeSyncViewModel(repository, historyStore, fakeSettingsRepository(), context = mockContext())
        viewModel.syncTime("http://clients2.google.com/time/1/current")
        advanceUntilIdle()

        coVerify { historyStore.save(any()) }
    }

    @Test
    fun `reset cancels job and sets Idle state`() = runTest {
        val repository = mockk<GoogleTimeSyncRepository>(relaxed = true)
        val historyStore = mockk<GoogleTimeSyncHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())

        val timeResult = TimeSyncResult(
            serverTimeMillis = System.currentTimeMillis(),
            rttMillis = 120L,
            offsetMillis = 45L,
            correctedServerTimeMillis = System.currentTimeMillis(),
            requestTimestamp = System.currentTimeMillis(),
            responseTimestamp = System.currentTimeMillis()
        )

        coEvery { repository.fetchGoogleTime(any(), any<DnsAddressFamily>(), any()) } returns
            GoogleTimeSyncResult.Success(timeResult)

        val viewModel = GoogleTimeSyncViewModel(repository, historyStore, fakeSettingsRepository(), context = mockContext())

        // Start a sync operation
        viewModel.syncTime("http://clients2.google.com/time/1/current")
        advanceUntilIdle()

        // Verify it's in Success state
        assertTrue(viewModel.uiState.value.syncState is GoogleTimeSyncUiState.Success)

        // Reset
        viewModel.reset()

        val state = viewModel.uiState.value
        assertTrue(state.syncState is GoogleTimeSyncUiState.Idle)
    }

    @Test
    fun `selectHistoryEntry calls callback and syncs`() = runTest {
        val repository = mockk<GoogleTimeSyncRepository>(relaxed = true)
        val historyStore = mockk<GoogleTimeSyncHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())

        val entry = GoogleTimeSyncHistoryEntry(
            timestamp = "2024/01/15 10:30:00",
            url = "http://clients2.google.com/time/1/current",
            offsetMs = 45L,
            rttMs = 120L,
            success = true
        )

        var callbackUrl = ""
        val timeResult = TimeSyncResult(
            serverTimeMillis = System.currentTimeMillis(),
            rttMillis = 120L,
            offsetMillis = 45L,
            correctedServerTimeMillis = System.currentTimeMillis(),
            requestTimestamp = System.currentTimeMillis(),
            responseTimestamp = System.currentTimeMillis()
        )

        coEvery { repository.fetchGoogleTime(any(), any<DnsAddressFamily>(), any()) } returns
            GoogleTimeSyncResult.Success(timeResult)

        val viewModel = GoogleTimeSyncViewModel(repository, historyStore, fakeSettingsRepository(), context = mockContext())
        viewModel.selectHistoryEntry(entry) { url ->
            callbackUrl = url
        }
        advanceUntilIdle()

        assertEquals("http://clients2.google.com/time/1/current", callbackUrl)
        coVerify { repository.fetchGoogleTime("http://clients2.google.com/time/1/current", DnsAddressFamily.SYSTEM, 5_000L) }
    }

    @Test
    fun `history is deduplicated by URL`() = runTest {
        val repository = mockk<GoogleTimeSyncRepository>(relaxed = true)
        val historyStore = mockk<GoogleTimeSyncHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())

        val timeResult = TimeSyncResult(
            serverTimeMillis = System.currentTimeMillis(),
            rttMillis = 120L,
            offsetMillis = 45L,
            correctedServerTimeMillis = System.currentTimeMillis(),
            requestTimestamp = System.currentTimeMillis(),
            responseTimestamp = System.currentTimeMillis()
        )

        coEvery { repository.fetchGoogleTime(any(), any<DnsAddressFamily>(), any()) } returns
            GoogleTimeSyncResult.Success(timeResult)

        val viewModel = GoogleTimeSyncViewModel(repository, historyStore, fakeSettingsRepository(), context = mockContext())

        // Run the same URL twice
        viewModel.syncTime("http://clients2.google.com/time/1/current")
        advanceUntilIdle()

        viewModel.syncTime("http://clients2.google.com/time/1/current")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        // Should only have 1 entry, not 2
        assertEquals(1, state.history.size)
    }

    @Test
    fun `history is capped at 5 entries`() = runTest {
        val repository = mockk<GoogleTimeSyncRepository>(relaxed = true)
        val historyStore = mockk<GoogleTimeSyncHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())

        val timeResult = TimeSyncResult(
            serverTimeMillis = System.currentTimeMillis(),
            rttMillis = 120L,
            offsetMillis = 45L,
            correctedServerTimeMillis = System.currentTimeMillis(),
            requestTimestamp = System.currentTimeMillis(),
            responseTimestamp = System.currentTimeMillis()
        )

        coEvery { repository.fetchGoogleTime(any(), any<DnsAddressFamily>(), any()) } returns
            GoogleTimeSyncResult.Success(timeResult)

        val viewModel = GoogleTimeSyncViewModel(repository, historyStore, fakeSettingsRepository(), context = mockContext())

        // Run 6 different queries
        for (i in 1..6) {
            viewModel.syncTime("http://server${i}.google.com/time/1/current")
            advanceUntilIdle()
        }

        val state = viewModel.uiState.value
        assertEquals(5, state.history.size)
    }

    @Test
    fun `syncTime sets isProxyfied only when repository reports proxy used`() = runTest {
        val repository = mockk<GoogleTimeSyncRepository>(relaxed = true)
        val historyStore = mockk<GoogleTimeSyncHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())

        val timeResult = TimeSyncResult(
            serverTimeMillis = System.currentTimeMillis(),
            rttMillis = 100L,
            offsetMillis = 50L,
            correctedServerTimeMillis = System.currentTimeMillis(),
            requestTimestamp = System.currentTimeMillis(),
            responseTimestamp = System.currentTimeMillis()
        )
        coEvery { repository.fetchGoogleTime("http://proxied.example.com/time/1/current", DnsAddressFamily.SYSTEM, 5_000L) } returns
            GoogleTimeSyncResult.Success(timeResult, isProxyfied = true)
        coEvery { repository.fetchGoogleTime("http://direct.example.com/time/1/current", DnsAddressFamily.SYSTEM, 5_000L) } returns
            GoogleTimeSyncResult.Success(timeResult, isProxyfied = false)

        val capturedEntries = mutableListOf<List<GoogleTimeSyncHistoryEntry>>()
        coEvery { historyStore.save(capture(capturedEntries)) } coAnswers { }

        val viewModel = GoogleTimeSyncViewModel(repository, historyStore, fakeSettingsRepository(proxyEnabled = true), context = mockContext())

        viewModel.syncTime("http://proxied.example.com/time/1/current")
        advanceUntilIdle()
        assertTrue((viewModel.uiState.value.syncState as GoogleTimeSyncUiState.Success).isProxyfied)
        assertTrue(capturedEntries.last().first().isProxyfied)

        // PAC returned DIRECT even though global proxy toggle is enabled
        viewModel.syncTime("http://direct.example.com/time/1/current")
        advanceUntilIdle()
        assertFalse((viewModel.uiState.value.syncState as GoogleTimeSyncUiState.Success).isProxyfied)
        assertFalse(capturedEntries.last().first().isProxyfied)
    }

    @Test
    fun `syncTime with ipv6DnsResolution enabled passes forceIpv6 true to repository`() = runTest {
        val repository = mockk<GoogleTimeSyncRepository>(relaxed = true)
        val historyStore = mockk<GoogleTimeSyncHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())

        val settingsRepo = mockk<io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository>(relaxed = true).also {
            coEvery { it.timeoutSecondsFlow } returns flowOf(5)
            coEvery { it.proxyConfigFlow } returns flowOf(io.github.mobilutils.ntp_dig_ping_more.settings.ProxyConfig(enabled = false))
            coEvery { it.ipv6DnsResolutionFlow } returns flowOf(true)
        }

        coEvery {
            repository.fetchGoogleTime(GoogleTimeSyncRepository.DEFAULT_URL, DnsAddressFamily.IPV6_ONLY, 5_000L)
        } returns GoogleTimeSyncResult.Error("No AAAA record found")

        val viewModel = GoogleTimeSyncViewModel(repository, historyStore, settingsRepo, context = mockContext())
        viewModel.syncTime(GoogleTimeSyncRepository.DEFAULT_URL)
        advanceUntilIdle()

        coVerify { repository.fetchGoogleTime(GoogleTimeSyncRepository.DEFAULT_URL, DnsAddressFamily.IPV6_ONLY, 5_000L) }
        val syncState = viewModel.uiState.value.syncState
        assertTrue(syncState is GoogleTimeSyncUiState.Error)
        assertTrue((syncState as GoogleTimeSyncUiState.Error).isIpv6)
        assertTrue(viewModel.uiState.value.history.first().isIpv6)
    }

    @Test
    fun `syncTime propagates configured timeoutMs to repository`() = runTest {
        val repository = mockk<GoogleTimeSyncRepository>(relaxed = true)
        val historyStore = mockk<GoogleTimeSyncHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())
        val settingsRepo = mockk<SettingsRepository>(relaxed = true).also {
            coEvery { it.timeoutSecondsFlow } returns flowOf(25)
            coEvery { it.proxyConfigFlow } returns flowOf(io.github.mobilutils.ntp_dig_ping_more.settings.ProxyConfig(enabled = false))
        }
        val capturedTimeout = io.mockk.slot<Long>()
        val timeResult = TimeSyncResult(1000L, 10L, 5L, 1005L, 995L, 1005L)
        coEvery {
            repository.fetchGoogleTime(GoogleTimeSyncRepository.DEFAULT_URL, DnsAddressFamily.SYSTEM, capture(capturedTimeout))
        } returns GoogleTimeSyncResult.Success(timeResult)

        val viewModel = GoogleTimeSyncViewModel(repository, historyStore, settingsRepo, context = mockContext())
        viewModel.syncTime(GoogleTimeSyncRepository.DEFAULT_URL)
        advanceUntilIdle()

        assertEquals(25_000L, capturedTimeout.captured)
        coVerify(exactly = 1) {
            repository.fetchGoogleTime(GoogleTimeSyncRepository.DEFAULT_URL, DnsAddressFamily.SYSTEM, 25_000L)
        }
    }

    @Test
    fun `url starts at default, updates via onUrlChange, and resets non-idle state`() = runTest {
        val repository = mockk<GoogleTimeSyncRepository>(relaxed = true)
        val historyStore = mockk<GoogleTimeSyncHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())

        val timeResult = TimeSyncResult(1000L, 10L, 5L, 1005L, 995L, 1005L)
        coEvery {
            repository.fetchGoogleTime("http://custom.example.com/time", DnsAddressFamily.SYSTEM, 5_000L)
        } returns GoogleTimeSyncResult.Success(timeResult)

        val viewModel = GoogleTimeSyncViewModel(repository, historyStore, fakeSettingsRepository(), context = mockContext())
        assertEquals(GoogleTimeSyncRepository.DEFAULT_URL, viewModel.url.value)

        viewModel.onUrlChange("http://custom.example.com/time")
        assertEquals("http://custom.example.com/time", viewModel.url.value)

        viewModel.syncTime()
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.syncState is GoogleTimeSyncUiState.Success)

        viewModel.onUrlChange("http://other.example.com/time")
        assertEquals("http://other.example.com/time", viewModel.url.value)
        assertTrue(viewModel.uiState.value.syncState is GoogleTimeSyncUiState.Idle)
    }

    @Test
    fun `clearUrl clears url and resets state, and no-arg syncTime restores default when blank`() = runTest {
        val repository = mockk<GoogleTimeSyncRepository>(relaxed = true)
        val historyStore = mockk<GoogleTimeSyncHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())

        val timeResult = TimeSyncResult(1000L, 10L, 5L, 1005L, 995L, 1005L)
        coEvery {
            repository.fetchGoogleTime(GoogleTimeSyncRepository.DEFAULT_URL, DnsAddressFamily.SYSTEM, 5_000L)
        } returns GoogleTimeSyncResult.Success(timeResult)

        val viewModel = GoogleTimeSyncViewModel(repository, historyStore, fakeSettingsRepository(), context = mockContext())
        viewModel.onUrlChange("http://custom.example.com/time")
        viewModel.clearUrl()
        assertEquals("", viewModel.url.value)
        assertTrue(viewModel.uiState.value.syncState is GoogleTimeSyncUiState.Idle)

        viewModel.syncTime()
        advanceUntilIdle()
        assertEquals(GoogleTimeSyncRepository.DEFAULT_URL, viewModel.url.value)
        coVerify(exactly = 1) {
            repository.fetchGoogleTime(GoogleTimeSyncRepository.DEFAULT_URL, DnsAddressFamily.SYSTEM, 5_000L)
        }
    }

    @Test
    fun `selectHistoryEntry updates url StateFlow even without callback`() = runTest {
        val repository = mockk<GoogleTimeSyncRepository>(relaxed = true)
        val historyStore = mockk<GoogleTimeSyncHistoryStore>(relaxed = true)
        coEvery { historyStore.historyFlow } returns flowOf(emptyList())

        val timeResult = TimeSyncResult(1000L, 10L, 5L, 1005L, 995L, 1005L)
        coEvery {
            repository.fetchGoogleTime("http://history.example.com/time", DnsAddressFamily.SYSTEM, 5_000L)
        } returns GoogleTimeSyncResult.Success(timeResult)

        val viewModel = GoogleTimeSyncViewModel(repository, historyStore, fakeSettingsRepository(), context = mockContext())
        val entry = GoogleTimeSyncHistoryEntry(
            timestamp = "2026/12/30 12:00:00",
            url = "http://history.example.com/time",
            offsetMs = 5L,
            rttMs = 10L,
            success = true,
        )

        viewModel.selectHistoryEntry(entry)
        assertEquals("http://history.example.com/time", viewModel.url.value)
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.syncState is GoogleTimeSyncUiState.Success)
    }
}
