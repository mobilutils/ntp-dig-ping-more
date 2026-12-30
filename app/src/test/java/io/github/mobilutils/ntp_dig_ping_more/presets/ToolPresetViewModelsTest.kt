package io.github.mobilutils.ntp_dig_ping_more.presets

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.github.mobilutils.ntp_dig_ping_more.CurlHistoryEntry
import io.github.mobilutils.ntp_dig_ping_more.CurlHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.CurlRepository
import io.github.mobilutils.ntp_dig_ping_more.CurlRequest
import io.github.mobilutils.ntp_dig_ping_more.CurlResult
import io.github.mobilutils.ntp_dig_ping_more.CurlViewModel
import io.github.mobilutils.ntp_dig_ping_more.DigHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.DigRepository
import io.github.mobilutils.ntp_dig_ping_more.DigViewModel
import io.github.mobilutils.ntp_dig_ping_more.DnsAddressFamily
import io.github.mobilutils.ntp_dig_ping_more.HostResolver
import io.github.mobilutils.ntp_dig_ping_more.HttpsCertHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.HttpsCertRepository
import io.github.mobilutils.ntp_dig_ping_more.HttpsCertResult
import io.github.mobilutils.ntp_dig_ping_more.HttpsCertViewModel
import io.github.mobilutils.ntp_dig_ping_more.NoIpv4NetworkException
import io.github.mobilutils.ntp_dig_ping_more.NoIpv6NetworkException
import io.github.mobilutils.ntp_dig_ping_more.NtpHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.NtpRepository
import io.github.mobilutils.ntp_dig_ping_more.NtpResult
import io.github.mobilutils.ntp_dig_ping_more.PingHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.PingViewModel
import io.github.mobilutils.ntp_dig_ping_more.PortScannerHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.PortScannerProtocol
import io.github.mobilutils.ntp_dig_ping_more.PortScannerViewModel
import io.github.mobilutils.ntp_dig_ping_more.R
import io.github.mobilutils.ntp_dig_ping_more.SimpleNtpViewModel
import io.github.mobilutils.ntp_dig_ping_more.TracerouteHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.TracerouteViewModel
import io.github.mobilutils.ntp_dig_ping_more.UiText
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfig
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfigRepository
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsKeys
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetAddress

@OptIn(ExperimentalCoroutinesApi::class)
class ToolPresetViewModelsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun TestScope.newPresetRepository(): PresetRepository {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val dir = tempFolder.newFolder()
        val jsonFile = dir.resolve("personal.json")
        val dsFile = dir.resolve("sel.preferences_pb")
        val ds = PreferenceDataStoreFactory.create(scope = backgroundScope) { dsFile }
        return PresetRepository(
            store = PresetStore(jsonFile),
            selectionStore = PresetSelectionStore(ds),
            ioDispatcher = dispatcher,
        )
    }

    @Test
    fun `Curl preset selection replaces full form with zero header carryover and zero network calls`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)

        val presetRepo = newPresetRepository()
        val curlRepo = mockk<CurlRepository>(relaxed = true)
        val historyStore = mockk<CurlHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val settingsRepo = mockk<SettingsRepository>(relaxed = true).also {
            coEvery { it.timeoutSecondsFlow } returns flowOf(SettingsKeys.DEFAULT_TIMEOUT_SECONDS)
            coEvery { it.ipv6DnsResolutionFlow } returns flowOf(false)
        }

        val authPreset = presetRepo.createLocalPreset(
            name = "Authenticated API",
            feature = PresetFeature.CURL,
            configuration = CurlPresetConfig(
                target = "api.corp.local/v1/health",
                https = true,
                options = setOf(CurlOption.HEAD, CurlOption.INSECURE),
                resolveTargetMode = false,
                resolveRules = listOf("api.corp.local:443:10.0.0.25"),
                headers = listOf("Authorization" to "Bearer top-secret", "X-Env" to "prod"),
                userAgent = "corp-probe/2.0",
            ),
            selectAfterCreate = false,
        ).getOrThrow()

        val plainPreset = presetRepo.createLocalPreset(
            name = "Public Plain HTTP",
            feature = PresetFeature.CURL,
            configuration = CurlPresetConfig(
                target = "example.com/status",
                https = false,
                options = emptySet(),
                resolveTargetMode = false,
                resolveRules = emptyList(),
                headers = emptyList(),
                userAgent = null,
            ),
            selectAfterCreate = false,
        ).getOrThrow()

        val vm = CurlViewModel(
            repository = curlRepo,
            historyStore = historyStore,
            settingsRepository = settingsRepo,
            defaultUserAgent = "ntp_dig_ping_more/3.75",
            presetRepository = presetRepo,
        )
        advanceUntilIdle()

        // Select preset 1 -> populates entire form and converts single matching resolve rule cleanly
        vm.presetController.selectPreset(authPreset)
        advanceUntilIdle()
        assertEquals("api.corp.local/v1/health:443:10.0.0.25", vm.target.value)
        assertTrue(vm.https.value)
        assertTrue(vm.head.value)
        assertTrue(vm.insecure.value)
        assertTrue(vm.resolveOption.value)
        assertTrue(vm.headersRaw.value.contains("Bearer top-secret"))
        assertEquals("corp-probe/2.0", vm.userAgent.value)
        assertTrue(vm.pseudoCommand.value.contains("--resolve api.corp.local:443:10.0.0.25"))
        assertFalse(vm.presetUiState.value.isModified)

        // Select preset 2 -> clears headers, UA, flags, resolveOption (no carryover)
        vm.presetController.selectPreset(plainPreset)
        advanceUntilIdle()
        assertEquals("example.com/status", vm.target.value)
        assertFalse(vm.https.value)
        assertFalse(vm.head.value)
        assertFalse(vm.insecure.value)
        assertFalse(vm.resolveOption.value)
        assertEquals("", vm.headersRaw.value)
        assertEquals("ntp_dig_ping_more/3.75", vm.userAgent.value)
        assertFalse(vm.pseudoCommand.value.contains("--resolve"))

        // Multi-rule preset emits warning snackbar and loads first matching rule
        val multiResolvePreset = presetRepo.createLocalPreset(
            name = "Multi Resolve",
            feature = PresetFeature.CURL,
            configuration = CurlPresetConfig(
                target = "multi.example.com/api",
                https = true,
                resolveTargetMode = false,
                resolveRules = listOf(
                    "multi.example.com:443:10.0.0.1",
                    "multi.example.com:443:10.0.0.2",
                ),
            ),
            selectAfterCreate = false,
        ).getOrThrow()
        val snackbarEvents = mutableListOf<UiText>()
        val collectJob = launch { vm.snackbarEvents.collect { snackbarEvents.add(it) } }
        vm.presetController.selectPreset(multiResolvePreset)
        advanceUntilIdle()
        assertTrue(vm.resolveOption.value)
        assertEquals("multi.example.com/api:443:10.0.0.1", vm.target.value)
        assertTrue(
            snackbarEvents.any { (it as? UiText.Res)?.resId == R.string.curl_preset_resolve_warning_partial }
        )
        collectJob.cancel()

        // Zero network calls performed on selection/deselection
        vm.presetController.unselectPreset()
        advanceUntilIdle()
        coVerify(exactly = 0) { curlRepo.execute(any()) }
    }

    @Test
    fun `per-tool ipv6 override isolates execution across tools without mutating global SettingsRepository`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)

        val globalIpv6Flow = MutableStateFlow(false)
        val settingsRepo = mockk<SettingsRepository>(relaxed = true).also {
            coEvery { it.timeoutSecondsFlow } returns flowOf(5)
            coEvery { it.ipv6DnsResolutionFlow } returns globalIpv6Flow
        }

        // 1. NTP: ipv6=true overrides global=false
        val ntpPresets = newPresetRepository()
        val ntpForceIpv6 = ntpPresets.createLocalPreset(
            name = "NTP IPv6",
            feature = PresetFeature.NTP,
            configuration = NtpPresetConfig("time.cloudflare.com", 123),
            ipv6 = true,
            selectAfterCreate = true,
        ).getOrThrow()
        val ntpRepo = mockk<NtpRepository>(relaxed = true).also {
            coEvery { it.query("time.cloudflare.com", 123, DnsAddressFamily.IPV6_ONLY, 5_000L) } returns NtpResult.Success("now", 0L, 5L)
        }
        val ntpHistory = mockk<NtpHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val ntpVm = SimpleNtpViewModel(ntpRepo, ntpHistory, settingsRepo, presetRepository = ntpPresets)
        advanceUntilIdle()
        ntpVm.checkReachability()
        advanceUntilIdle()
        coVerify(exactly = 1) { ntpRepo.query("time.cloudflare.com", 123, DnsAddressFamily.IPV6_ONLY, 5_000L) }
        assertEquals(ntpForceIpv6.ref, ntpVm.presetUiState.value.selectedPreset?.ref)

        // 2. Curl: global=true overridden by preset ipv6=false -> CurlRequest.forceIpv6=false
        globalIpv6Flow.value = true
        val curlPresets = newPresetRepository()
        curlPresets.createLocalPreset(
            name = "Curl IPv4 override",
            feature = PresetFeature.CURL,
            configuration = CurlPresetConfig("example.com"),
            ipv6 = false,
            selectAfterCreate = true,
        )
        val capturedRequest = mutableListOf<CurlRequest>()
        val curlRepo = mockk<CurlRepository>(relaxed = true).also {
            coEvery { it.execute(capture(capturedRequest)) } returns CurlResult(emptyList(), 0, 200)
        }
        val curlHistory = mockk<CurlHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val curlVm = CurlViewModel(curlRepo, curlHistory, settingsRepo, presetRepository = curlPresets)
        advanceUntilIdle()
        curlVm.run()
        advanceUntilIdle()
        assertFalse(capturedRequest.single().forceIpv6)
        assertTrue(capturedRequest.single().forceIpv4)

        // 3. HTTPS Cert: global=true overridden by ipv6=false -> calls fetchCertificate(h, p, IPV4_ONLY)
        val certPresets = newPresetRepository()
        certPresets.createLocalPreset(
            name = "Cert IPv4",
            feature = PresetFeature.HTTPS_CERT,
            configuration = HttpsCertPresetConfig("example.com", 8443),
            ipv6 = false,
            selectAfterCreate = true,
        )
        val certRepo = mockk<HttpsCertRepository>(relaxed = true).also {
            coEvery { it.fetchCertificate("example.com", 8443, DnsAddressFamily.IPV4_ONLY, 5_000L) } returns HttpsCertResult.NoNetwork
        }
        val certHistory = mockk<HttpsCertHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val certVm = HttpsCertViewModel(certRepo, certHistory, settingsRepository = settingsRepo, presetRepository = certPresets)
        advanceUntilIdle()
        certVm.fetchCert()
        advanceUntilIdle()
        coVerify(exactly = 1) { certRepo.fetchCertificate("example.com", 8443, DnsAddressFamily.IPV4_ONLY, 5_000L) }
        coVerify(exactly = 0) { certRepo.fetchCertificate("example.com", 8443, DnsAddressFamily.IPV6_ONLY, any()) }

        // 4. Port Scanner: global=true overridden by ipv6=false -> HostResolver called with IPV4_ONLY
        val portPresets = newPresetRepository()
        portPresets.createLocalPreset(
            name = "Scan IPv4",
            feature = PresetFeature.PORT_SCANNER,
            configuration = PortScanPresetConfig("example.com", "80"),
            ipv6 = false,
            selectAfterCreate = true,
        )
        val capturedPortResolve = mutableListOf<DnsAddressFamily>()
        val fakeResolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): InetAddress =
                error("Expected resolve(host, DnsAddressFamily)")
            override suspend fun resolve(host: String, addressFamily: DnsAddressFamily): InetAddress {
                capturedPortResolve.add(addressFamily)
                throw NoIpv4NetworkException()
            }
            override fun hasDeviceIpv6Address(): Boolean = true
            override fun hasDeviceIpv4Address(): Boolean = true
        }
        val portHistory = mockk<PortScannerHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val portVm = PortScannerViewModel(portHistory, settingsRepo, scanDispatcher = dispatcher, hostResolver = fakeResolver, presetRepository = portPresets)
        advanceUntilIdle()
        portVm.startScan()
        advanceUntilIdle()
        assertEquals(listOf(DnsAddressFamily.IPV4_ONLY), capturedPortResolve)

        // 5. Ping & 6. Traceroute: global=false overridden by ipv6=true -> effectiveIpv6=true
        globalIpv6Flow.value = false
        val pingPresets = newPresetRepository()
        pingPresets.createLocalPreset(
            name = "Ping IPv6",
            feature = PresetFeature.PING,
            configuration = PingPresetConfig("example.com"),
            ipv6 = true,
            selectAfterCreate = true,
        )
        val pingResolveCalls = mutableListOf<Boolean>()
        val ipv6PingResolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): InetAddress {
                pingResolveCalls.add(forceIpv6)
                throw NoIpv6NetworkException()
            }
            override fun hasDeviceIpv6Address(): Boolean = true
        }
        val pingHistory = mockk<PingHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val pingVm = PingViewModel(pingHistory, settingsRepo, hostResolver = ipv6PingResolver, ioDispatcher = dispatcher, presetRepository = pingPresets)
        advanceUntilIdle()
        pingVm.startPing()
        advanceUntilIdle()
        assertEquals(listOf(true), pingResolveCalls)

        val tracePresets = newPresetRepository()
        tracePresets.createLocalPreset(
            name = "Trace IPv6",
            feature = PresetFeature.TRACEROUTE,
            configuration = TraceroutePresetConfig("example.com"),
            ipv6 = true,
            selectAfterCreate = true,
        )
        val traceResolveCalls = mutableListOf<Boolean>()
        val ipv6TraceResolver = object : HostResolver {
            override suspend fun resolve(host: String, forceIpv6: Boolean): InetAddress {
                traceResolveCalls.add(forceIpv6)
                throw NoIpv6NetworkException()
            }
            override fun hasDeviceIpv6Address(): Boolean = true
        }
        val traceHistory = mockk<TracerouteHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val traceVm = TracerouteViewModel(traceHistory, settingsRepo, ioDispatcher = dispatcher, hostResolver = ipv6TraceResolver, presetRepository = tracePresets)
        advanceUntilIdle()
        traceVm.startTraceroute()
        advanceUntilIdle()
        assertEquals(listOf(true), traceResolveCalls)

        // Global Settings ipv6 preference was NEVER mutated by any preset execution
        coVerify(exactly = 0) { settingsRepo.updateIpv6DnsResolution(any()) }
    }

    @Test
    fun `remembered preset wins over legacy MDM default on cold start`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)

        val presetRepo = newPresetRepository()
        presetRepo.createLocalPreset(
            name = "Saved NTP",
            feature = PresetFeature.NTP,
            configuration = NtpPresetConfig("time.saved.example", 9123),
            selectAfterCreate = true,
        )

        val mdmRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { configFlow } returns MutableStateFlow(
                ManagedConfig(ntpServer = "legacy-mdm.example", ntpPort = "123")
            )
        }
        val historyStore = mockk<NtpHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val settingsRepo = mockk<SettingsRepository>(relaxed = true).also {
            coEvery { it.timeoutSecondsFlow } returns flowOf(5)
        }

        val vm = SimpleNtpViewModel(
            repository = mockk(relaxed = true),
            historyStore = historyStore,
            settingsRepository = settingsRepo,
            managedConfigRepository = mdmRepo,
            presetRepository = presetRepo,
        )
        advanceUntilIdle()

        assertEquals("time.saved.example", vm.uiState.value.serverAddress)
        assertEquals("9123", vm.uiState.value.port)
    }

    @Test
    fun `CurlViewModel initializes safely under eager main dispatcher when Curl preset is already active`() = runTest {
        val eagerDispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(eagerDispatcher)

        val dir = tempFolder.newFolder()
        val ds = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            dir.resolve("sel.preferences_pb")
        }
        val presetRepo = PresetRepository(
            store = PresetStore(dir.resolve("personal.json")),
            selectionStore = PresetSelectionStore(ds),
            ioDispatcher = eagerDispatcher,
        )
        presetRepo.awaitLoaded()
        val selectedPreset = presetRepo.createLocalPreset(
            name = "Startup Curl Preset",
            feature = PresetFeature.CURL,
            configuration = CurlPresetConfig(
                target = "api.example.com/health",
                https = true,
                options = setOf(CurlOption.HEAD, CurlOption.VERBOSE),
                resolveTargetMode = false,
                resolveRules = listOf("api.example.com:443:10.0.0.5"),
                headers = listOf("X-Probe" to "1"),
                userAgent = "probe/1.0",
            ),
            selectAfterCreate = true,
        ).getOrThrow()

        val curlRepo = mockk<CurlRepository>(relaxed = true)
        val historyEntry = CurlHistoryEntry(
            timestamp = "2026/12/13 06:00:00",
            target = "prev.example.com",
            https = true,
            verbose = false,
            head = false,
            include = false,
            followRedirects = false,
            insecure = false,
            timing = false,
            compressed = false,
            headersRaw = "",
            userAgent = "ntp_dig_ping_more/3.83",
            statusLabel = "HTTP 200",
        )
        val historyStore = mockk<CurlHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(listOf(historyEntry))
        }
        val settingsRepo = mockk<SettingsRepository>(relaxed = true).also {
            coEvery { it.timeoutSecondsFlow } returns flowOf(SettingsKeys.DEFAULT_TIMEOUT_SECONDS)
            coEvery { it.ipv6DnsResolutionFlow } returns flowOf(false)
        }

        // Regression test for #173: previously threw NullPointerException inside CurlViewModel.<init>
        // because ToolPresetController invoked applyPresetConfig -> recomputeDerivedState() ->
        // presetController.onFormChanged() before the presetController property assignment finished.
        val vm = CurlViewModel(
            repository = curlRepo,
            historyStore = historyStore,
            settingsRepository = settingsRepo,
            defaultUserAgent = "ntp_dig_ping_more/3.83",
            presetRepository = presetRepo,
        )
        advanceUntilIdle()

        assertEquals("api.example.com/health:443:10.0.0.5", vm.target.value)
        assertTrue(vm.resolveOption.value)
        assertTrue(vm.https.value)
        assertTrue(vm.head.value)
        assertTrue(vm.verbose.value)
        assertEquals("X-Probe: 1", vm.headersRaw.value)
        assertEquals("probe/1.0", vm.userAgent.value)
        assertTrue(vm.pseudoCommand.value.contains("--resolve api.example.com:443:10.0.0.5"))
        assertEquals(selectedPreset.ref, vm.presetUiState.value.selectedPreset?.ref)
        assertFalse(vm.presetUiState.value.isModified)
        assertEquals(listOf(historyEntry), vm.history.value)

        // Subsequent user edits still mark the preset as modified via recomputeDerivedState()
        vm.onTargetChange("changed.example.com")
        advanceUntilIdle()
        assertTrue(vm.presetUiState.value.isModified)
    }

    @Test
    fun `CurlViewModel initializes derived command and history under eager dispatcher when no preset is active`() = runTest {
        val eagerDispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(eagerDispatcher)

        val dir = tempFolder.newFolder()
        val ds = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            dir.resolve("sel.preferences_pb")
        }
        val presetRepo = PresetRepository(
            store = PresetStore(dir.resolve("personal.json")),
            selectionStore = PresetSelectionStore(ds),
            ioDispatcher = eagerDispatcher,
        )
        presetRepo.awaitLoaded()

        val historyEntry = CurlHistoryEntry(
            timestamp = "2026/12/13 06:00:00",
            target = "prev.example.com",
            https = true,
            verbose = false,
            head = false,
            include = false,
            followRedirects = false,
            insecure = false,
            timing = false,
            compressed = false,
            headersRaw = "",
            userAgent = "ntp_dig_ping_more/3.83",
            statusLabel = "HTTP 200",
        )
        val historyStore = mockk<CurlHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(listOf(historyEntry))
        }
        val settingsRepo = mockk<SettingsRepository>(relaxed = true).also {
            coEvery { it.timeoutSecondsFlow } returns flowOf(SettingsKeys.DEFAULT_TIMEOUT_SECONDS)
            coEvery { it.ipv6DnsResolutionFlow } returns flowOf(false)
        }

        val vm = CurlViewModel(
            repository = mockk(relaxed = true),
            historyStore = historyStore,
            settingsRepository = settingsRepo,
            defaultUserAgent = "ntp_dig_ping_more/3.83",
            presetRepository = presetRepo,
        )
        advanceUntilIdle()

        assertNull(vm.presetUiState.value.selectedPreset)
        assertEquals(CurlViewModel.DEFAULT_TARGET, vm.target.value)
        assertEquals("curl https://${CurlViewModel.DEFAULT_TARGET}", vm.pseudoCommand.value)
        assertEquals(listOf(historyEntry), vm.history.value)
    }

    @Test
    fun `all 7 tool ViewModels initialize safely under eager dispatcher when presets are already active`() = runTest {
        val eagerDispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(eagerDispatcher)

        val dir = tempFolder.newFolder()
        val ds = PreferenceDataStoreFactory.create(scope = backgroundScope) {
            dir.resolve("sel.preferences_pb")
        }
        val presetRepo = PresetRepository(
            store = PresetStore(dir.resolve("personal.json")),
            selectionStore = PresetSelectionStore(ds),
            ioDispatcher = eagerDispatcher,
        )
        presetRepo.awaitLoaded()

        presetRepo.createLocalPreset("NTP", PresetFeature.NTP, NtpPresetConfig("time.example.com", 1234), selectAfterCreate = true).getOrThrow()
        presetRepo.createLocalPreset("DIG", PresetFeature.DIG, DigPresetConfig("1.1.1.1", "example.com"), selectAfterCreate = true).getOrThrow()
        presetRepo.createLocalPreset("PING", PresetFeature.PING, PingPresetConfig("ping.example.com"), selectAfterCreate = true).getOrThrow()
        presetRepo.createLocalPreset("TRACE", PresetFeature.TRACEROUTE, TraceroutePresetConfig("trace.example.com"), selectAfterCreate = true).getOrThrow()
        presetRepo.createLocalPreset("PORTS", PresetFeature.PORT_SCANNER, PortScanPresetConfig("scan.example.com", "80,443", PortScannerProtocol.TCP), selectAfterCreate = true).getOrThrow()
        presetRepo.createLocalPreset("CERT", PresetFeature.HTTPS_CERT, HttpsCertPresetConfig("cert.example.com", 8443), selectAfterCreate = true).getOrThrow()
        presetRepo.createLocalPreset("CURL", PresetFeature.CURL, CurlPresetConfig("curl.example.com"), selectAfterCreate = true).getOrThrow()

        val settingsRepo = mockk<SettingsRepository>(relaxed = true).also {
            coEvery { it.timeoutSecondsFlow } returns flowOf(SettingsKeys.DEFAULT_TIMEOUT_SECONDS)
            coEvery { it.ipv6DnsResolutionFlow } returns flowOf(false)
        }

        val ntpVm = SimpleNtpViewModel(
            repository = mockk(relaxed = true),
            historyStore = mockk<NtpHistoryStore>(relaxed = true).also { coEvery { it.historyFlow } returns flowOf(emptyList()) },
            settingsRepository = settingsRepo,
            presetRepository = presetRepo,
        )
        val digVm = DigViewModel(
            repository = mockk(relaxed = true),
            historyStore = mockk<DigHistoryStore>(relaxed = true).also { coEvery { it.historyFlow } returns flowOf(emptyList()) },
            settingsRepository = settingsRepo,
            presetRepository = presetRepo,
        )
        val pingVm = PingViewModel(
            historyStore = mockk<PingHistoryStore>(relaxed = true).also { coEvery { it.historyFlow } returns flowOf(emptyList()) },
            settingsRepository = settingsRepo,
            ioDispatcher = eagerDispatcher,
            presetRepository = presetRepo,
        )
        val traceVm = TracerouteViewModel(
            historyStore = mockk<TracerouteHistoryStore>(relaxed = true).also { coEvery { it.historyFlow } returns flowOf(emptyList()) },
            settingsRepository = settingsRepo,
            ioDispatcher = eagerDispatcher,
            presetRepository = presetRepo,
        )
        val portVm = PortScannerViewModel(
            historyStore = mockk<PortScannerHistoryStore>(relaxed = true).also { coEvery { it.historyFlow } returns flowOf(emptyList()) },
            settingsRepository = settingsRepo,
            scanDispatcher = eagerDispatcher,
            presetRepository = presetRepo,
        )
        val certVm = HttpsCertViewModel(
            repository = mockk(relaxed = true),
            historyStore = mockk<HttpsCertHistoryStore>(relaxed = true).also { coEvery { it.historyFlow } returns flowOf(emptyList()) },
            settingsRepository = settingsRepo,
            presetRepository = presetRepo,
        )
        val curlVm = CurlViewModel(
            repository = mockk(relaxed = true),
            historyStore = mockk<CurlHistoryStore>(relaxed = true).also { coEvery { it.historyFlow } returns flowOf(emptyList()) },
            settingsRepository = settingsRepo,
            presetRepository = presetRepo,
        )
        advanceUntilIdle()

        assertEquals("time.example.com", ntpVm.uiState.value.serverAddress)
        assertEquals("example.com", digVm.uiState.value.fqdn)
        assertEquals("ping.example.com", pingVm.uiState.value.host)
        assertEquals("trace.example.com", traceVm.uiState.value.host)
        assertEquals("scan.example.com", portVm.uiState.value.host)
        assertEquals("cert.example.com", certVm.host.value)
        assertEquals("curl.example.com", curlVm.target.value)
        assertFalse(curlVm.presetUiState.value.isModified)
    }

    @Test
    fun `TracerouteViewModel preset selection hydrates maxHopsInput and tracks dirty equivalence for 30 vs blank`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)

        val presetRepo = newPresetRepository()
        val shortTrace = presetRepo.createLocalPreset(
            name = "Short Trace",
            feature = PresetFeature.TRACEROUTE,
            configuration = TraceroutePresetConfig("trace.corp.local", maxHops = 12),
            selectAfterCreate = false,
        ).getOrThrow()
        val defaultTrace = presetRepo.createLocalPreset(
            name = "Default Trace",
            feature = PresetFeature.TRACEROUTE,
            configuration = TraceroutePresetConfig("default.corp.local", maxHops = null),
            selectAfterCreate = false,
        ).getOrThrow()

        val vm = TracerouteViewModel(
            historyStore = mockk<TracerouteHistoryStore>(relaxed = true).also { coEvery { it.historyFlow } returns flowOf(emptyList()) },
            settingsRepository = mockk<SettingsRepository>(relaxed = true).also {
                coEvery { it.timeoutSecondsFlow } returns flowOf(SettingsKeys.DEFAULT_TIMEOUT_SECONDS)
            },
            ioDispatcher = dispatcher,
            hostResolver = object : HostResolver {
                override suspend fun resolve(host: String, forceIpv6: Boolean): InetAddress =
                    error("Must not resolve on preset selection")
                override fun hasDeviceIpv6Address(): Boolean = false
            },
            presetRepository = presetRepo,
        )
        advanceUntilIdle()

        vm.presetController.selectPreset(shortTrace)
        advanceUntilIdle()
        assertEquals("trace.corp.local", vm.uiState.value.host)
        assertEquals("12", vm.uiState.value.maxHopsInput)
        assertFalse(vm.presetUiState.value.isModified)

        vm.onMaxHopsChange("20")
        advanceUntilIdle()
        assertTrue(vm.presetUiState.value.isModified)

        vm.presetController.selectPreset(defaultTrace)
        advanceUntilIdle()
        assertEquals("default.corp.local", vm.uiState.value.host)
        assertEquals("", vm.uiState.value.maxHopsInput)
        assertFalse(vm.presetUiState.value.isModified)

        // Entering "30" matches default null without marking preset dirty
        vm.onMaxHopsChange("30")
        advanceUntilIdle()
        assertFalse(vm.presetUiState.value.isModified)
    }
}
