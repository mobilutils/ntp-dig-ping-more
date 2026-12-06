package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsKeys
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CurlViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var repository: CurlRepository
    private lateinit var historyStore: CurlHistoryStore
    private lateinit var settingsRepository: SettingsRepository

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        repository = mockk()
        historyStore = mockk()
        settingsRepository = mockk(relaxed = true)

        coEvery { historyStore.historyFlow } returns flowOf(emptyList())
        coEvery { historyStore.save(any()) } coAnswers { }
        coEvery { settingsRepository.timeoutSecondsFlow } returns flowOf(SettingsKeys.DEFAULT_TIMEOUT_SECONDS)
        coEvery { settingsRepository.ipv6DnsResolutionFlow } returns flowOf(false)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `initial defaults match specification`() = runTest {
        val vm = CurlViewModel(
            repository = repository,
            historyStore = historyStore,
            settingsRepository = settingsRepository,
            defaultUserAgent = "ntp_dig_ping_more/3.63",
        )
        advanceUntilIdle()

        assertEquals("notes.phttp.com", vm.target.value)
        assertTrue(vm.https.value)
        assertFalse(vm.verbose.value)
        assertFalse(vm.head.value)
        assertFalse(vm.include.value)
        assertFalse(vm.followRedirects.value)
        assertFalse(vm.insecure.value)
        assertFalse(vm.timing.value)
        assertFalse(vm.compressed.value)
        assertEquals("ntp_dig_ping_more/3.63", vm.userAgent.value)
        assertTrue(vm.uiState.value is CurlUiState.Idle)
    }

    @Test
    fun `onTargetChange strips scheme and syncs https checkbox`() = runTest {
        val vm = CurlViewModel(repository, historyStore, settingsRepository)
        advanceUntilIdle()

        vm.onTargetChange("http://neverssl.com/test")
        assertEquals("neverssl.com/test", vm.target.value)
        assertFalse(vm.https.value)

        vm.onTargetChange("https://google.com")
        assertEquals("google.com", vm.target.value)
        assertTrue(vm.https.value)
    }

    @Test
    fun `run reads global ipv6 and global timeout settings and saves deduplicated history`() = runTest {
        coEvery { settingsRepository.ipv6DnsResolutionFlow } returns flowOf(true)
        coEvery { settingsRepository.timeoutSecondsFlow } returns flowOf(18)
        val reqSlot = slot<CurlRequest>()
        coEvery { repository.execute(capture(reqSlot)) } returns CurlResult(
            lines = listOf(CurlLine(CurlLineKind.BODY, "ok")),
            httpStatus = 200,
            curlExitCode = 0,
            proxyUsed = true,
            isIpv6 = true,
            durationMs = 42L,
        )

        val vm = CurlViewModel(repository, historyStore, settingsRepository)
        advanceUntilIdle()

        vm.onTargetChange("example.com/status")
        vm.onVerboseChange(true)
        vm.onHeadersRawChange("X-Token: abc\nAccept: application/json")
        vm.onUserAgentChange("CustomUA/2.0")
        vm.run()
        advanceUntilIdle()

        assertTrue(reqSlot.captured.forceIpv6)
        assertTrue(reqSlot.captured.verbose)
        assertEquals(null, reqSlot.captured.method)
        assertEquals("CustomUA/2.0", reqSlot.captured.userAgent)
        assertEquals(18, reqSlot.captured.maxTimeSec)
        assertEquals(listOf("X-Token" to "abc", "Accept" to "application/json"), reqSlot.captured.headers)

        assertEquals(1, vm.history.value.size)
        val saved = vm.history.value.first()
        assertEquals("example.com/status", saved.target)
        assertEquals("HTTP 200", saved.statusLabel)
        assertTrue(saved.proxyUsed)
        assertTrue(saved.isIpv6)
        coVerify { historyStore.save(any()) }
    }

    @Test
    fun `selectHistoryEntry restores all fields including Advanced and re-runs`() = runTest {
        coEvery { settingsRepository.timeoutSecondsFlow } returns flowOf(22)
        coEvery { repository.execute(any()) } returns CurlResult(
            lines = listOf(CurlLine(CurlLineKind.BODY, "replayed")),
            httpStatus = 200,
            curlExitCode = 0,
        )
        val vm = CurlViewModel(repository, historyStore, settingsRepository)
        advanceUntilIdle()

        val entry = CurlHistoryEntry(
            timestamp = "2026/12/05 18:00:00",
            target = "api.example.com/v2",
            https = false,
            verbose = true,
            head = true,
            include = true,
            followRedirects = true,
            insecure = false,
            timing = true,
            compressed = true,
            headersRaw = "Authorization: Bearer 123\nX-Env: prod",
            userAgent = "ReplayUA/1.0",
            statusLabel = "HTTP 200",
            proxyUsed = false,
        )

        vm.selectHistoryEntry(entry)
        advanceUntilIdle()

        assertEquals("api.example.com/v2", vm.target.value)
        assertFalse(vm.https.value)
        assertTrue(vm.verbose.value)
        assertTrue(vm.head.value)
        assertTrue(vm.include.value)
        assertTrue(vm.followRedirects.value)
        assertTrue(vm.timing.value)
        assertTrue(vm.compressed.value)
        assertEquals("Authorization: Bearer 123\nX-Env: prod", vm.headersRaw.value)
        assertEquals("ReplayUA/1.0", vm.userAgent.value)
        coVerify(exactly = 1) { repository.execute(match { it.host == "api.example.com" && it.maxTimeSec == 22 && it.head }) }
    }

    @Test
    fun `clearDropdownOptions resets all 7 dropdown flags and preserves https`() = runTest {
        val vm = CurlViewModel(repository, historyStore, settingsRepository)
        advanceUntilIdle()

        vm.onHttpsChange(true)
        vm.onVerboseChange(true)
        vm.onHeadChange(true)
        vm.onIncludeChange(true)
        vm.onFollowRedirectsChange(true)
        vm.onInsecureChange(true)
        vm.onTimingChange(true)
        vm.onCompressedChange(true)

        vm.clearDropdownOptions()

        assertTrue(vm.https.value)
        assertFalse(vm.verbose.value)
        assertFalse(vm.head.value)
        assertFalse(vm.include.value)
        assertFalse(vm.followRedirects.value)
        assertFalse(vm.insecure.value)
        assertFalse(vm.timing.value)
        assertFalse(vm.compressed.value)
    }
}
