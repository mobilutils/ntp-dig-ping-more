package io.github.mobilutils.ntp_dig_ping_more.presets

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.github.mobilutils.ntp_dig_ping_more.CurlHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.CurlRepository
import io.github.mobilutils.ntp_dig_ping_more.CurlViewModel
import io.github.mobilutils.ntp_dig_ping_more.DigHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.DigRepository
import io.github.mobilutils.ntp_dig_ping_more.DigViewModel
import io.github.mobilutils.ntp_dig_ping_more.HttpsCertHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.HttpsCertRepository
import io.github.mobilutils.ntp_dig_ping_more.HttpsCertViewModel
import io.github.mobilutils.ntp_dig_ping_more.NtpHistoryStore
import io.github.mobilutils.ntp_dig_ping_more.NtpRepository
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
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class ManagedPresetProviderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @After
    fun tearDown() {
        ManagedPresetProvider.resetInstance()
        Dispatchers.resetMain()
    }

    private fun TestScope.newPresetRepository(initialPersonal: List<Preset> = emptyList()): PresetRepository {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val dir = tempFolder.newFolder()
        val jsonFile = dir.resolve("personal.json")
        val store = PresetStore(jsonFile)
        if (initialPersonal.isNotEmpty()) {
            store.save(initialPersonal)
        }
        val dsFile = dir.resolve("sel.preferences_pb")
        val ds = PreferenceDataStoreFactory.create(scope = backgroundScope) { dsFile }
        return PresetRepository(
            store = store,
            selectionStore = PresetSelectionStore(ds),
            ioDispatcher = dispatcher,
        )
    }

    private suspend fun TestScope.awaitUntil(predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 3_000L
        advanceUntilIdle()
        while (!predicate() && System.currentTimeMillis() < deadline) {
            withContext(Dispatchers.Default) { delay(15) }
            advanceUntilIdle()
        }
    }

    private fun TestScope.newProvider(
        configFlow: MutableStateFlow<ManagedConfig>,
        presetRepo: PresetRepository,
        nowMillis: () -> Long = { 1_700_000_000_000L },
    ): ManagedPresetProvider {
        val mdmRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { this@mockk.configFlow } returns configFlow
        }
        return ManagedPresetProvider(
            managedConfigRepository = mdmRepo,
            presetRepository = presetRepo,
            dispatcher = StandardTestDispatcher(testScheduler),
            clockMillis = nowMillis,
        )
    }

    @Test
    fun `validPayload_parsesAllSevenFeaturesAndPublishesMdmOwnedPresetsAndDiagnostics`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)

        val presetRepo = newPresetRepository()
        val payload = """
            {
              "schemaVersion": 1,
              "presets": {
                "ntp": [{"id": "corp_ntp", "name": "Corp NTP", "server": "ntp.corp.local", "port": 123, "ipv6": true, "exportable": false}],
                "dig": [{"id": "corp_dig", "name": "Corp DNS", "server": "10.0.0.53", "fqdn": "intranet.corp"}],
                "ping": [{"id": "corp_ping", "name": "Core GW", "host": "10.0.0.1"}],
                "port_scanner": [{"id": "corp_scan", "name": "Web Ports", "host": "web.corp.local", "ports": "80,443,8080-8081", "protocol": "TCP"}],
                "https_cert": [{"id": "corp_cert", "name": "Internal CA", "host": "sso.corp.local", "port": "8443"}],
                "traceroute": [{"id": "corp_trace", "name": "DMZ Trace", "host": "dmz.corp.local"}],
                "curl": [
                  {
                    "id": "corp_curl",
                    "name": "Auth Health",
                    "target": "api.corp.local/health",
                    "https": true,
                    "options": ["HEAD", "VERBOSE"],
                    "resolveTargetMode": false,
                    "resolve": ["api.corp.local:443:10.0.1.10"],
                    "headers": [{"name": "Authorization", "value": "Bearer tok"}],
                    "userAgent": "corp-probe/1.0"
                  }
                ]
              }
            }
        """.trimIndent()

        val configFlow = MutableStateFlow(ManagedConfig(presetsJson = payload))
        val provider = newProvider(configFlow, presetRepo, nowMillis = { 1_750_000_000_000L })
        awaitUntil { presetRepo.catalog.value.presets.size == 7 }

        val catalog = presetRepo.catalog.value
        assertEquals("diag=${provider.diagnostics.value}", 7, catalog.presets.size)
        assertTrue(catalog.presets.all { it.source == PresetSource.MDM && it.isProtected })

        val ntp = catalog.forFeature(PresetFeature.NTP).single()
        assertEquals("corp_ntp", ntp.id)
        assertEquals(true, ntp.ipv6)
        assertFalse(ntp.exportable)
        assertEquals(NtpPresetConfig("ntp.corp.local", 123), ntp.configuration)

        val scan = catalog.forFeature(PresetFeature.PORT_SCANNER).single().configuration as PortScanPresetConfig
        assertEquals("80,443,8080-8081", scan.ports)
        assertEquals(PortScannerProtocol.TCP, scan.protocol)

        val cert = catalog.forFeature(PresetFeature.HTTPS_CERT).single().configuration as HttpsCertPresetConfig
        assertEquals(8443, cert.port)

        val curl = catalog.forFeature(PresetFeature.CURL).single().configuration as CurlPresetConfig
        assertTrue(CurlOption.HEAD in curl.options)
        assertEquals(listOf("Authorization" to "Bearer tok"), curl.headers)
        assertEquals("corp-probe/1.0", curl.userAgent)

        val diag = provider.diagnostics.value
        assertEquals(7, diag.managedCount)
        assertEquals(1, diag.schemaVersion)
        assertEquals(1_750_000_000_000L, diag.lastAppliedTimestamp)
        assertNull(diag.lastParseError)
        assertEquals(7, diag.lastDiff?.added)

        provider.close()
    }

    @Test
    fun `invalidPayload_retainsLastValidCollectionAndSetsParseErrorDiagnostic`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)

        val presetRepo = newPresetRepository()
        val validPayload = """
            {
              "schemaVersion": 1,
              "presets": {
                "ping": [{"id": "ping_ok", "name": "Ping OK", "host": "8.8.8.8"}]
              }
            }
        """.trimIndent()
        val configFlow = MutableStateFlow(ManagedConfig(presetsJson = validPayload))
        val provider = newProvider(configFlow, presetRepo)
        awaitUntil { presetRepo.catalog.value.presets.size == 1 }

        assertEquals(1, presetRepo.catalog.value.presets.size)
        assertNull(provider.diagnostics.value.lastParseError)

        // Push unsupported schemaVersion -> keep valid Ping OK, expose parse error
        configFlow.value = ManagedConfig(presetsJson = """{"schemaVersion": 99, "presets": {}}""")
        awaitUntil { provider.diagnostics.value.lastParseError != null }

        assertEquals(1, presetRepo.catalog.value.presets.size)
        assertEquals("ping_ok", presetRepo.catalog.value.presets.single().id)
        assertNotNull(provider.diagnostics.value.lastParseError)
        assertTrue(provider.diagnostics.value.lastParseError!!.contains("unsupported version 99"))
        assertEquals(1, provider.diagnostics.value.managedCount)

        // Push malformed port -> also keep valid Ping OK
        configFlow.value = ManagedConfig(
            presetsJson = """{"schemaVersion": 1, "presets": {"ntp": [{"id": "bad", "name": "Bad", "server": "pool.ntp.org", "port": 70000}]}}"""
        )
        awaitUntil { provider.diagnostics.value.lastParseError?.contains("port") == true }

        assertEquals(1, presetRepo.catalog.value.presets.size)
        assertEquals("ping_ok", presetRepo.catalog.value.presets.single().id)
        assertNotNull(provider.diagnostics.value.lastParseError)

        provider.close()
    }

    @Test
    fun `clearingPresetsJson_removesMdmOnlyAndPreservesLocalAndImported`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)

        val importedPreset = Preset(
            id = "team_ping",
            name = "Team Ping",
            feature = PresetFeature.PING,
            source = PresetSource.IMPORTED,
            configuration = PingPresetConfig("9.9.9.9"),
        )
        val presetRepo = newPresetRepository(initialPersonal = listOf(importedPreset))
        val local = presetRepo.createLocalPreset(
            name = "My Local",
            feature = PresetFeature.PING,
            configuration = PingPresetConfig("1.1.1.1"),
        ).getOrThrow()

        val validPayload = """
            {
              "schemaVersion": 1,
              "presets": {
                "ping": [{"id": "mdm_ping", "name": "MDM Ping", "host": "10.0.0.1"}]
              }
            }
        """.trimIndent()
        val configFlow = MutableStateFlow(ManagedConfig(presetsJson = validPayload))
        val provider = newProvider(configFlow, presetRepo)
        advanceUntilIdle()

        assertEquals(3, presetRepo.catalog.value.presets.size)

        // IT withdraws presets_json -> only MDM goes away; LOCAL & IMPORTED intact
        configFlow.value = ManagedConfig(presetsJson = "")
        advanceUntilIdle()

        val remaining = presetRepo.catalog.value.presets
        assertEquals(2, remaining.size)
        assertTrue(remaining.any { it.ref == local.ref })
        assertTrue(remaining.any { it.source == PresetSource.IMPORTED && it.id == "team_ping" })
        assertEquals(0, provider.diagnostics.value.managedCount)
        assertNull(provider.diagnostics.value.lastParseError)

        provider.close()
    }

    @Test
    fun `removingActiveMdmPreset_setsRemovedNoticePreservesFormAndDismissesCleanly`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)

        val presetRepo = newPresetRepository()
        val payload = """
            {
              "schemaVersion": 1,
              "presets": {
                "ping": [{"id": "corp_gw", "name": "Corp Gateway", "host": "10.20.30.1"}]
              }
            }
        """.trimIndent()
        val configFlow = MutableStateFlow(ManagedConfig(presetsJson = payload))
        val provider = newProvider(configFlow, presetRepo)
        awaitUntil { presetRepo.catalog.value.forFeature(PresetFeature.PING).size == 1 }

        val settingsRepo = mockk<SettingsRepository>(relaxed = true).also {
            coEvery { it.timeoutSecondsFlow } returns flowOf(5)
            coEvery { it.ipv6DnsResolutionFlow } returns flowOf(false)
        }
        val historyStore = mockk<PingHistoryStore>(relaxed = true).also {
            coEvery { it.historyFlow } returns flowOf(emptyList())
        }
        val vm = PingViewModel(
            historyStore = historyStore,
            settingsRepository = settingsRepo,
            ioDispatcher = dispatcher,
            presetRepository = presetRepo,
        )
        awaitUntil { vm.presetController.uiState.value.presetsForFeature.size == 1 }

        val mdmPreset = presetRepo.catalog.value.forFeature(PresetFeature.PING).single()
        vm.presetController.selectPreset(mdmPreset)
        awaitUntil { vm.presetController.uiState.value.selectedPreset?.ref == mdmPreset.ref }
        assertEquals("10.20.30.1", vm.uiState.value.host)

        // IT removes the active MDM preset -> 0 presets remain, form stays populated, notice shown
        configFlow.value = ManagedConfig(presetsJson = null)
        awaitUntil {
            vm.presetController.uiState.value.presetsForFeature.isEmpty() &&
                vm.presetController.uiState.value.removedMdmPresetName != null
        }

        val stateAfterRemoval = vm.presetController.uiState.value
        assertTrue(stateAfterRemoval.presetsForFeature.isEmpty())
        assertNull(stateAfterRemoval.selectedPreset)
        assertEquals("Corp Gateway", stateAfterRemoval.removedMdmPresetName)
        assertEquals("10.20.30.1", vm.uiState.value.host)

        // Dismissing the chip hides it cleanly
        vm.presetController.dismissRemovedMdmNotice()
        awaitUntil { vm.presetController.uiState.value.removedMdmPresetName == null }
        assertNull(vm.presetController.uiState.value.removedMdmPresetName)

        provider.close()
    }

    @Test
    fun `updatingActiveMdmPreset_autoAppliesWhenCleanOrFlagsWhenModified`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)

        val presetRepo = newPresetRepository()
        val v1 = """
            {
              "schemaVersion": 1,
              "presets": {
                "ntp": [{"id": "corp_ntp", "name": "Corp NTP", "server": "ntp1.corp.local", "port": 123}]
              }
            }
        """.trimIndent()
        val v2 = """
            {
              "schemaVersion": 1,
              "presets": {
                "ntp": [{"id": "corp_ntp", "name": "Corp NTP", "server": "ntp2.corp.local", "port": 9123}]
              }
            }
        """.trimIndent()
        val v3 = """
            {
              "schemaVersion": 1,
              "presets": {
                "ntp": [{"id": "corp_ntp", "name": "Corp NTP", "server": "ntp3.corp.local", "port": 10123}]
              }
            }
        """.trimIndent()

        val configFlow = MutableStateFlow(ManagedConfig(presetsJson = v1))
        val provider = newProvider(configFlow, presetRepo)
        awaitUntil { presetRepo.catalog.value.forFeature(PresetFeature.NTP).size == 1 }

        val notifications = mutableListOf<UiText>()
        var currentConfig = NtpPresetConfig("pool.ntp.org", 123)
        val controller = ToolPresetController(
            feature = PresetFeature.NTP,
            presetRepository = presetRepo,
            scope = backgroundScope,
            currentConfigProvider = { currentConfig },
            applyConfig = { cfg -> currentConfig = cfg as NtpPresetConfig },
            notifyUser = { notifications.add(it) },
        )
        awaitUntil { controller.uiState.value.presetsForFeature.size == 1 }

        val p1 = presetRepo.catalog.value.forFeature(PresetFeature.NTP).single()
        controller.selectPreset(p1)
        awaitUntil { controller.uiState.value.selectedPreset?.ref == p1.ref }
        assertEquals("ntp1.corp.local", currentConfig.server)

        // Push v2 while clean -> auto-applies + notifies clean update
        configFlow.value = ManagedConfig(presetsJson = v2)
        awaitUntil { currentConfig.server == "ntp2.corp.local" }

        assertEquals("ntp2.corp.local", currentConfig.server)
        assertEquals(9123, currentConfig.port)
        assertFalse(controller.uiState.value.updatedByItWhileModified)
        assertTrue(notifications.any { it is UiText.Res && it.resId == R.string.preset_msg_mdm_updated_clean })

        // User edits form -> modified state
        currentConfig = NtpPresetConfig("user-override.local", 123)
        controller.onFormChanged()
        assertTrue(controller.uiState.value.isModified)

        // Push v3 while modified -> keeps user edits + flags updatedByItWhileModified + notifies
        configFlow.value = ManagedConfig(presetsJson = v3)
        awaitUntil { controller.uiState.value.updatedByItWhileModified }

        assertEquals("user-override.local", currentConfig.server)
        assertTrue(controller.uiState.value.isModified)
        assertTrue(controller.uiState.value.updatedByItWhileModified)
        assertTrue(notifications.any { it is UiText.Res && it.resId == R.string.preset_msg_mdm_updated_modified })

        // User taps Reset to updated preset -> applies v3 and clears updatedByItWhileModified
        controller.resetToSelectedPreset()
        assertEquals("ntp3.corp.local", currentConfig.server)
        assertEquals(10123, currentConfig.port)
        assertFalse(controller.uiState.value.isModified)
        assertFalse(controller.uiState.value.updatedByItWhileModified)

        provider.close()
    }

    @Test
    fun `coldStart_rememberedMdmPresetWinsOverLegacyMdmDefaultsAcrossAllMdmTools`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)

        // Seed selection store directly with a remembered MDM ref for all 5 legacy-MDM tools + Curl + Traceroute
        val dir = tempFolder.newFolder()
        val ds = PreferenceDataStoreFactory.create(scope = backgroundScope) { dir.resolve("sel.preferences_pb") }
        val selectionStore = PresetSelectionStore(ds)
        selectionStore.write(
            PresetSelectionData(
                selections = mapOf(
                    PresetFeature.NTP to PresetRef(PresetSource.MDM, "corp_ntp"),
                    PresetFeature.DIG to PresetRef(PresetSource.MDM, "corp_dig"),
                    PresetFeature.PING to PresetRef(PresetSource.MDM, "corp_ping"),
                    PresetFeature.PORT_SCANNER to PresetRef(PresetSource.MDM, "corp_scan"),
                    PresetFeature.HTTPS_CERT to PresetRef(PresetSource.MDM, "corp_cert"),
                    PresetFeature.TRACEROUTE to PresetRef(PresetSource.MDM, "corp_trace"),
                    PresetFeature.CURL to PresetRef(PresetSource.MDM, "corp_curl"),
                )
            )
        )

        val presetRepo = PresetRepository(
            store = PresetStore(dir.resolve("personal.json")),
            selectionStore = selectionStore,
            ioDispatcher = dispatcher,
        )

        val initialMdm = ManagedConfig(
            ntpServer = "legacy-ntp.example",
            ntpPort = "999",
            digServer = "9.9.9.9",
            digFqdn = "legacy.example",
            pingHost = "legacy-ping.example",
            portScannerHost = "legacy-scan.example",
            httpsCertHost = "legacy-cert.example",
            httpsCertPort = "8443",
            presetsJson = """
                {
                  "schemaVersion": 1,
                  "presets": {
                    "ntp": [{"id": "corp_ntp", "name": "Corp NTP", "server": "ntp.preset.corp", "port": 1230}],
                    "dig": [{"id": "corp_dig", "name": "Corp DIG", "server": "10.0.0.53", "fqdn": "preset.corp"}],
                    "ping": [{"id": "corp_ping", "name": "Corp Ping", "host": "ping.preset.corp"}],
                    "port_scanner": [{"id": "corp_scan", "name": "Corp Scan", "host": "scan.preset.corp", "ports": "443,8443"}],
                    "https_cert": [{"id": "corp_cert", "name": "Corp Cert", "host": "cert.preset.corp", "port": 9443}],
                    "traceroute": [{"id": "corp_trace", "name": "Corp Trace", "host": "trace.preset.corp"}],
                    "curl": [{"id": "corp_curl", "name": "Corp Curl", "target": "curl.preset.corp/ok", "https": true}]
                  }
                }
            """.trimIndent(),
        )
        val configFlow = MutableStateFlow(initialMdm)
        val mdmRepo = mockk<ManagedConfigRepository>(relaxed = true) {
            every { this@mockk.configFlow } returns configFlow
        }

        // Start ManagedPresetProvider before ViewModels (matching MainActivity.onCreate)
        val provider = ManagedPresetProvider(
            managedConfigRepository = mdmRepo,
            presetRepository = presetRepo,
            dispatcher = dispatcher,
        )

        val settingsRepo = mockk<SettingsRepository>(relaxed = true).also {
            coEvery { it.timeoutSecondsFlow } returns flowOf(SettingsKeys.DEFAULT_TIMEOUT_SECONDS)
            coEvery { it.ipv6DnsResolutionFlow } returns flowOf(false)
        }

        val ntpVm = SimpleNtpViewModel(
            repository = mockk<NtpRepository>(relaxed = true),
            historyStore = mockk<NtpHistoryStore>(relaxed = true) { coEvery { historyFlow } returns flowOf(emptyList()) },
            settingsRepository = settingsRepo,
            managedConfigRepository = mdmRepo,
            presetRepository = presetRepo,
        )
        val digVm = DigViewModel(
            repository = mockk<DigRepository>(relaxed = true),
            historyStore = mockk<DigHistoryStore>(relaxed = true) { coEvery { historyFlow } returns flowOf(emptyList()) },
            settingsRepository = settingsRepo,
            managedConfigRepository = mdmRepo,
            presetRepository = presetRepo,
        )
        val pingVm = PingViewModel(
            historyStore = mockk<PingHistoryStore>(relaxed = true) { coEvery { historyFlow } returns flowOf(emptyList()) },
            settingsRepository = settingsRepo,
            managedConfigRepository = mdmRepo,
            ioDispatcher = dispatcher,
            presetRepository = presetRepo,
        )
        val scanVm = PortScannerViewModel(
            historyStore = mockk<PortScannerHistoryStore>(relaxed = true) { coEvery { historyFlow } returns flowOf(emptyList()) },
            settingsRepository = settingsRepo,
            managedConfigRepository = mdmRepo,
            scanDispatcher = dispatcher,
            presetRepository = presetRepo,
        )
        val certVm = HttpsCertViewModel(
            repository = mockk<HttpsCertRepository>(relaxed = true),
            historyStore = mockk<HttpsCertHistoryStore>(relaxed = true) { coEvery { historyFlow } returns flowOf(emptyList()) },
            managedConfigRepository = mdmRepo,
            settingsRepository = settingsRepo,
            presetRepository = presetRepo,
        )
        val traceVm = TracerouteViewModel(
            historyStore = mockk<TracerouteHistoryStore>(relaxed = true) { coEvery { historyFlow } returns flowOf(emptyList()) },
            settingsRepository = settingsRepo,
            ioDispatcher = dispatcher,
            presetRepository = presetRepo,
        )
        val curlVm = CurlViewModel(
            repository = mockk<CurlRepository>(relaxed = true),
            historyStore = mockk<CurlHistoryStore>(relaxed = true) { coEvery { historyFlow } returns flowOf(emptyList()) },
            settingsRepository = settingsRepo,
            presetRepository = presetRepo,
        )

        awaitUntil {
            ntpVm.uiState.value.serverAddress == "ntp.preset.corp" &&
                digVm.uiState.value.fqdn == "preset.corp" &&
                pingVm.uiState.value.host == "ping.preset.corp" &&
                scanVm.uiState.value.host == "scan.preset.corp" &&
                certVm.host.value == "cert.preset.corp" &&
                traceVm.uiState.value.host == "trace.preset.corp" &&
                curlVm.target.value == "curl.preset.corp/ok"
        }

        // Remembered MDM preset values win over legacy MDM defaults across every tool
        assertEquals("ntp.preset.corp", ntpVm.uiState.value.serverAddress)
        assertEquals("1230", ntpVm.uiState.value.port)
        assertEquals("10.0.0.53", digVm.uiState.value.dnsServer)
        assertEquals("preset.corp", digVm.uiState.value.fqdn)
        assertEquals("ping.preset.corp", pingVm.uiState.value.host)
        assertEquals("scan.preset.corp", scanVm.uiState.value.host)
        assertEquals("443,8443", scanVm.uiState.value.portsSpec)
        assertEquals("cert.preset.corp", certVm.host.value)
        assertEquals("9443", certVm.port.value)
        assertEquals("trace.preset.corp", traceVm.uiState.value.host)
        assertEquals("curl.preset.corp/ok", curlVm.target.value)

        // Updating an unrelated legacy MDM key live must NOT override active preset selection
        configFlow.value = initialMdm.copy(ntpServer = "override-attempt.example")
        advanceUntilIdle()
        assertEquals("ntp.preset.corp", ntpVm.uiState.value.serverAddress)

        provider.close()
    }

    @Test
    fun `environmentOnlyMdmUpdates_trackEnvironmentDiffAndClearTimestamps`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)

        var now = 1_750_000_000_000L
        val presetRepo = newPresetRepository()
        val v1 = """
            {
              "schemaVersion": 1,
              "environments": [
                {"id": "site_a", "name": "Site A", "selections": {"ping": "p1"}}
              ]
            }
        """.trimIndent()
        val v2 = """
            {
              "schemaVersion": 1,
              "environments": [
                {"id": "site_a", "name": "Site A Updated", "selections": {"ping": "p2"}},
                {"id": "site_b", "name": "Site B", "selections": {"ntp": "n1"}}
              ]
            }
        """.trimIndent()

        val configFlow = MutableStateFlow(ManagedConfig(presetsJson = v1))
        val provider = newProvider(configFlow, presetRepo, nowMillis = { now })
        awaitUntil { provider.diagnostics.value.managedEnvironmentCount == 1 }

        assertEquals(1, provider.diagnostics.value.lastDiff?.envAdded)
        assertEquals(0, provider.diagnostics.value.lastDiff?.envUpdated)
        assertEquals(0, provider.diagnostics.value.lastDiff?.envRemoved)

        now += 10_000L
        configFlow.value = ManagedConfig(presetsJson = v2)
        awaitUntil { provider.diagnostics.value.managedEnvironmentCount == 2 }

        assertEquals(1, provider.diagnostics.value.lastDiff?.envAdded)
        assertEquals(1, provider.diagnostics.value.lastDiff?.envUpdated)
        assertEquals(0, provider.diagnostics.value.lastDiff?.envRemoved)
        assertEquals(1_750_000_010_000L, provider.diagnostics.value.lastAppliedTimestamp)

        now += 10_000L
        configFlow.value = ManagedConfig(presetsJson = "")
        awaitUntil { provider.diagnostics.value.managedEnvironmentCount == 0 }

        assertEquals(2, provider.diagnostics.value.lastDiff?.envRemoved)
        assertEquals(1_750_000_020_000L, provider.diagnostics.value.lastAppliedTimestamp)

        provider.close()
    }
}
