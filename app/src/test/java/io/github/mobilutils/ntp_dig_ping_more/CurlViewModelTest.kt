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
import org.junit.Assert.assertNull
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
    fun `clearDropdownOptions resets all 8 dropdown flags and preserves https`() = runTest {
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
        vm.onResolveOptionChange(true)

        vm.clearDropdownOptions()

        assertTrue(vm.https.value)
        assertFalse(vm.verbose.value)
        assertFalse(vm.head.value)
        assertFalse(vm.include.value)
        assertFalse(vm.followRedirects.value)
        assertFalse(vm.insecure.value)
        assertFalse(vm.timing.value)
        assertFalse(vm.compressed.value)
        assertFalse(vm.resolveOption.value)
    }

    @Test
    fun `resolve auto-tracks target and https, supports smart paste, stacking, validation, and pseudo-command`() = runTest {
        val reqSlot = slot<CurlRequest>()
        coEvery { repository.execute(capture(reqSlot)) } returns CurlResult(
            lines = listOf(CurlLine(CurlLineKind.BODY, "ok")),
            httpStatus = 200,
            curlExitCode = 0,
            resolveOverrideIp = "192.168.1.100",
        )
        val vm = CurlViewModel(repository, historyStore, settingsRepository, defaultUserAgent = "ntp_dig_ping_more/3.69")
        advanceUntilIdle()

        // Default target notes.phttp.com + https=true -> 443
        assertEquals("notes.phttp.com", vm.resolveState.value.autoHost)
        assertEquals(443, vm.resolveState.value.autoPort)

        vm.onHttpsChange(false)
        assertEquals(80, vm.resolveState.value.autoPort)

        vm.onTargetChange("https://api.example.com:8443/v1")
        assertEquals("api.example.com", vm.resolveState.value.autoHost)
        assertEquals(8443, vm.resolveState.value.autoPort)

        // IP entry builds draft rule and pseudo-command
        vm.onResolveIpChange("192.168.1.100")
        assertFalse(vm.resolveState.value.isInputInvalid)
        assertEquals(
            listOf(CurlResolveRule("api.example.com", 8443, listOf("192.168.1.100"))),
            vm.resolveState.value.effectiveRules,
        )
        assertEquals(
            "curl --resolve api.example.com:8443:192.168.1.100 https://api.example.com:8443/v1",
            vm.pseudoCommand.value,
        )

        // Invalid IP sets validationErrorRes and disables run
        vm.onResolveIpChange("bad-hostname")
        assertTrue(vm.resolveState.value.isInputInvalid)

        // Smart paste with custom host:port switches to custom scope and flags mismatch
        vm.onResolveIpChange("--resolve other.example.com:443:2001:db8::1")
        assertFalse(vm.resolveState.value.isInputInvalid)
        assertTrue(vm.resolveState.value.isCustomScope)
        assertEquals("other.example.com", vm.resolveState.value.customHost)
        assertEquals("443", vm.resolveState.value.customPort)
        assertEquals("2001:db8::1", vm.resolveState.value.quickIpInput)
        assertTrue(vm.resolveState.value.hasScopeMismatchWarning)

        // Stack that custom rule and add a matching quick-IP rule
        vm.addCurrentResolveRule()
        assertFalse(vm.resolveState.value.isCustomScope)
        assertEquals("", vm.resolveState.value.quickIpInput)
        assertEquals(1, vm.resolveState.value.stackedRules.size)

        vm.onResolveIpChange("192.168.1.100")
        assertFalse(vm.resolveState.value.hasScopeMismatchWarning)
        assertEquals(2, vm.resolveState.value.effectiveRules.size)

        vm.run()
        advanceUntilIdle()
        assertEquals(2, reqSlot.captured.resolveRules.size)
        assertEquals(
            listOf("other.example.com:443:2001:db8::1", "api.example.com:8443:192.168.1.100"),
            vm.history.value.first().resolveRules,
        )

        vm.clearAllResolveRules()
        assertTrue(vm.resolveState.value.effectiveRules.isEmpty())
    }

    @Test
    fun `selectHistoryEntry restores single matching resolve rule into auto-tracking quick-IP mode`() = runTest {
        coEvery { repository.execute(any()) } returns CurlResult(
            lines = listOf(CurlLine(CurlLineKind.BODY, "ok")),
            httpStatus = 200,
            curlExitCode = 0,
        )
        val vm = CurlViewModel(repository, historyStore, settingsRepository)
        advanceUntilIdle()

        val entry = CurlHistoryEntry(
            timestamp = "2026/12/07 21:05:00",
            target = "example.com/status",
            https = true,
            verbose = true,
            head = false,
            include = false,
            followRedirects = false,
            insecure = false,
            timing = false,
            compressed = false,
            headersRaw = "",
            userAgent = "UA",
            statusLabel = "HTTP 200",
            resolveRules = listOf("example.com:443:192.168.1.50"),
        )

        vm.selectHistoryEntry(entry)
        advanceUntilIdle()

        assertFalse(vm.resolveState.value.isCustomScope)
        assertEquals("192.168.1.50", vm.resolveState.value.quickIpInput)
        assertEquals(
            listOf(CurlResolveRule("example.com", 443, listOf("192.168.1.50"))),
            vm.resolveState.value.effectiveRules,
        )
    }

    @Test
    fun `resolveOption controls whether Target enforces host-port-ip and reports explanatory error`() = runTest {
        val reqSlot = slot<CurlRequest>()
        coEvery { repository.execute(capture(reqSlot)) } returns CurlResult(
            lines = listOf(CurlLine(CurlLineKind.BODY, "ok")),
            httpStatus = 200,
            curlExitCode = 0,
            resolveOverrideIp = "192.168.1.100",
        )
        val vm = CurlViewModel(repository, historyStore, settingsRepository)
        advanceUntilIdle()

        // 1. When resolveOption is unchecked, host:port:ip in Target is NOT parsed as --resolve
        assertFalse(vm.resolveOption.value)
        vm.onTargetChange("example.com:443:192.168.1.100")
        assertEquals("example.com:443:192.168.1.100", vm.target.value)
        vm.run()
        advanceUntilIdle()
        val uncheckedDone = vm.uiState.value as CurlUiState.Done
        assertEquals(3, uncheckedDone.result.curlExitCode)
        assertNull(vm.targetResolveError.value)
        coVerify(exactly = 0) { repository.execute(any()) }

        // 2. Enabling resolveOption and executing with invalid format sets explanatory Target error
        vm.onResolveOptionChange(true)
        vm.onTargetChange("example.com")
        vm.run()
        advanceUntilIdle()
        val formatErr = vm.targetResolveError.value as UiText.Res
        assertEquals(R.string.curl_resolve_target_error_format, formatErr.resId)
        val errDone = vm.uiState.value as CurlUiState.Done
        assertEquals(3, errDone.result.curlExitCode)
        assertTrue(errDone.result.toPlainText().contains("host:port:ip"))
        coVerify(exactly = 0) { repository.execute(any()) }

        // Editing Target clears targetResolveError immediately
        vm.onTargetChange("example.com/api:abc:192.168.1.100")
        assertNull(vm.targetResolveError.value)

        // Invalid port in host/path:port:ip gives port error
        vm.run()
        advanceUntilIdle()
        val portErr = vm.targetResolveError.value as UiText.Res
        assertEquals(R.string.curl_resolve_target_error_port, portErr.resId)
        coVerify(exactly = 0) { repository.execute(any()) }

        // 3. Valid host/path:port:ip1,ip2 keeps Target intact, builds command preview, executes, and saves history
        vm.onTargetChange("https://example.com/api?v=2:443:192.168.1.100,192.168.1.101")
        assertEquals("example.com/api?v=2:443:192.168.1.100,192.168.1.101", vm.target.value)
        assertEquals(
            "curl --resolve example.com:443:192.168.1.100,192.168.1.101 https://example.com/api?v=2",
            vm.pseudoCommand.value,
        )

        vm.run()
        advanceUntilIdle()

        assertNull(vm.targetResolveError.value)
        assertEquals("example.com/api?v=2:443:192.168.1.100,192.168.1.101", vm.target.value)
        assertEquals("example.com", reqSlot.captured.host)
        assertEquals(443, reqSlot.captured.port)
        assertEquals("/api?v=2", reqSlot.captured.path)
        assertTrue(reqSlot.captured.https)
        assertEquals(
            listOf(CurlResolveRule("example.com", 443, listOf("192.168.1.100", "192.168.1.101"))),
            reqSlot.captured.resolveRules,
        )
        assertTrue(vm.history.value.first().resolveOption)
        assertEquals("example.com/api?v=2:443:192.168.1.100,192.168.1.101", vm.history.value.first().target)

        // 4. Replaying history entry restores resolveOption without duplicating rule in Advanced
        val savedEntry = vm.history.value.first()
        vm.clearDropdownOptions()
        assertFalse(vm.resolveOption.value)
        vm.selectHistoryEntry(savedEntry)
        advanceUntilIdle()
        assertTrue(vm.resolveOption.value)
        assertTrue(vm.resolveState.value.effectiveRules.isEmpty())
    }
}
