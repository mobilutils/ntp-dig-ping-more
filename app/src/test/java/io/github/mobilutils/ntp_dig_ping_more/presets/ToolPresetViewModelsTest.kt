package io.github.mobilutils.ntp_dig_ping_more.presets

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.github.mobilutils.ntp_dig_ping_more.CurlHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.CurlRepository
import io.github.mobilutils.ntp_dig_ping_more.CurlRequest
import io.github.mobilutils.ntp_dig_ping_more.CurlResult
import io.github.mobilutils.ntp_dig_ping_more.CurlViewModel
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
import io.github.mobilutils.ntp_dig_ping_more.PortScannerViewModel
import io.github.mobilutils.ntp_dig_ping_more.SimpleNtpViewModel
import io.github.mobilutils.ntp_dig_ping_more.TracerouteHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.TracerouteViewModel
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
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

        // Select preset 1 -> populates entire form
        vm.presetController.selectPreset(authPreset)
        advanceUntilIdle()
        assertEquals("api.corp.local/v1/health", vm.target.value)
        assertTrue(vm.https.value)
        assertTrue(vm.head.value)
        assertTrue(vm.insecure.value)
        assertTrue(vm.headersRaw.value.contains("Bearer top-secret"))
        assertEquals("corp-probe/2.0", vm.userAgent.value)
        assertEquals(1, vm.resolveState.value.effectiveRules.size)

        // Select preset 2 -> clears headers, UA, flags, resolve rules (no carryover)
        vm.presetController.selectPreset(plainPreset)
        advanceUntilIdle()
        assertEquals("example.com/status", vm.target.value)
        assertFalse(vm.https.value)
        assertFalse(vm.head.value)
        assertFalse(vm.insecure.value)
        assertEquals("", vm.headersRaw.value)
        assertEquals("ntp_dig_ping_more/3.75", vm.userAgent.value)
        assertTrue(vm.resolveState.value.effectiveRules.isEmpty())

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
            coEvery { it.query("time.cloudflare.com", 123, true) } returns NtpResult.Success("now", 0L, 5L)
        }
        val ntpHistory = mockk<NtpHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val ntpVm = SimpleNtpViewModel(ntpRepo, ntpHistory, settingsRepo, presetRepository = ntpPresets)
        advanceUntilIdle()
        ntpVm.checkReachability()
        advanceUntilIdle()
        coVerify(exactly = 1) { ntpRepo.query("time.cloudflare.com", 123, true) }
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
            coEvery { it.fetchCertificate("example.com", 8443, DnsAddressFamily.IPV4_ONLY) } returns HttpsCertResult.NoNetwork
        }
        val certHistory = mockk<HttpsCertHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val certVm = HttpsCertViewModel(certRepo, certHistory, settingsRepository = settingsRepo, presetRepository = certPresets)
        advanceUntilIdle()
        certVm.fetchCert()
        advanceUntilIdle()
        coVerify(exactly = 1) { certRepo.fetchCertificate("example.com", 8443, DnsAddressFamily.IPV4_ONLY) }
        coVerify(exactly = 0) { certRepo.fetchCertificate("example.com", 8443, true) }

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
}
