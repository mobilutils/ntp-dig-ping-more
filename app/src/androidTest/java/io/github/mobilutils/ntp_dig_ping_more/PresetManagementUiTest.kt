package io.github.mobilutils.ntp_dig_ping_more

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mobilutils.ntp_dig_ping_more.presets.CurlOption
import io.github.mobilutils.ntp_dig_ping_more.presets.CurlPresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.EnvironmentContextSubBar
import io.github.mobilutils.ntp_dig_ping_more.presets.LocalNavigateToPresets
import io.github.mobilutils.ntp_dig_ping_more.presets.NtpPresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.PingPresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.Preset
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetEnvironment
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetFeature
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetManagementScreen
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetManagementViewModel
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetMgmtTab
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetRepository
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetSelectionStore
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetSource
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetStore
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetTestTags
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.NtpDigPingMoreTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetAddress

class PresetManagementUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun emptyState_loadsSamplePack_and_filtersBySourceAndQuery() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = tempFolder.newFolder("mgmt-empty")
        val ds = PreferenceDataStoreFactory.create { dir.resolve("sel.preferences_pb") }
        val repo = PresetRepository(PresetStore(dir.resolve("personal.json")), PresetSelectionStore(ds))
        val vm = PresetManagementViewModel(presetRepository = repo)

        composeRule.setContent {
            NtpDigPingMoreTheme {
                PresetManagementScreen(viewModel = vm)
            }
        }

        val emptyTitle = context.getString(R.string.preset_mgmt_empty_title)
        val loadSampleBtn = context.getString(R.string.preset_mgmt_btn_sample_pack)
        composeRule.onNodeWithText(emptyTitle).assertIsDisplayed()
        composeRule.onNodeWithText(loadSampleBtn).performClick()
        composeRule.waitUntil(timeoutMillis = 2_000) {
            vm.uiState.value.personalCount == 7
        }

        assertEquals(7, vm.uiState.value.personalCount)
        composeRule.onNodeWithText("NTP Pool (Public)").assertIsDisplayed()

        // Search filter narrows down to matching preset (ViewModel debounces 150ms on coroutine timer)
        val searchHint = context.getString(R.string.preset_mgmt_search_hint)
        composeRule.onNodeWithText(searchHint).performTextReplacement("Cloudflare")
        composeRule.waitUntil(timeoutMillis = 2_000) {
            composeRule.onAllNodesWithText("NTP Pool (Public)").fetchSemanticsNodes().isEmpty()
        }
        composeRule.onNodeWithText("Ping 1.1.1.1").assertIsDisplayed()
        composeRule.onNodeWithText("NTP Pool (Public)").assertDoesNotExist()
    }

    @Test
    fun pasteJson_opensImportPreview_masksSensitiveHeaders_and_appliesCleanly() {
        runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = tempFolder.newFolder("mgmt-import")
        val ds = PreferenceDataStoreFactory.create { dir.resolve("sel.preferences_pb") }
        val repo = PresetRepository(PresetStore(dir.resolve("personal.json")), PresetSelectionStore(ds))
        repo.awaitLoaded()
        repo.replaceManagedPresets(
            listOf(
                Preset(
                    id = "corp_ping",
                    name = "Corp Ping",
                    feature = PresetFeature.PING,
                    source = PresetSource.MDM,
                    configuration = PingPresetConfig("10.0.0.1"),
                )
            )
        )
        val vm = PresetManagementViewModel(presetRepository = repo)

        composeRule.setContent {
            NtpDigPingMoreTheme {
                PresetManagementScreen(viewModel = vm)
            }
        }
        composeRule.waitForIdle()

        // Managed preset shows lock & status banner
        composeRule.onNodeWithText(context.getString(R.string.preset_mgmt_mdm_status_title)).assertIsDisplayed()

        // Open overflow menu -> Paste JSON…
        composeRule.onNodeWithContentDescription(context.getString(R.string.preset_mgmt_cd_more_actions)).performClick()
        composeRule.onNodeWithText(context.getString(R.string.preset_mgmt_menu_import_paste)).performClick()

        val payload = """
            {
              "schemaVersion": 1,
              "presets": {
                "curl": [
                  {
                    "name": "Auth Health",
                    "target": "api.example.com/health",
                    "options": ["INSECURE"],
                    "headers": [{"name": "Authorization", "value": "Bearer ultra-secret"}]
                  }
                ]
              }
            }
        """.trimIndent()
        composeRule.onNodeWithText(context.getString(R.string.preset_import_paste_hint))
            .performTextReplacement(payload)
        composeRule.onNodeWithText(context.getString(R.string.preset_import_btn_validate)).performClick()
        composeRule.waitForIdle()

        // Preview displays -k warning & masked sensitive header
        composeRule.onNodeWithText(context.getString(R.string.preset_import_preview_title)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.preset_import_warning_tls)).assertIsDisplayed()
        assertTrue(vm.uiState.value.importPreview!!.items.single().maskedHeaders.contains("Authorization: ••••••"))

        // Apply import
        composeRule.onNodeWithText(context.getString(R.string.preset_import_btn_apply)).performClick()
        composeRule.waitForIdle()
        assertEquals(1, vm.uiState.value.personalCount)
        assertEquals(1, vm.uiState.value.managedCount)
        }
    }

    @Test
    fun manageSettingsScreen_exposesPresetManagementSummaryAndNavigationShortcut() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val navigated = mutableListOf<String>()
        val catalog = io.github.mobilutils.ntp_dig_ping_more.presets.PresetCatalog(
            presets = listOf(
                Preset("p1", "P1", PresetFeature.PING, PresetSource.LOCAL, PingPresetConfig("1.1.1.1")),
                Preset("p2", "P2", PresetFeature.PING, PresetSource.LOCAL, PingPresetConfig("1.0.0.1")),
                Preset("p3", "P3", PresetFeature.PING, PresetSource.LOCAL, PingPresetConfig("8.8.8.8")),
                Preset("m1", "M1", PresetFeature.PING, PresetSource.MDM, PingPresetConfig("10.0.0.1")),
                Preset("m2", "M2", PresetFeature.PING, PresetSource.MDM, PingPresetConfig("10.0.0.2")),
            ),
        )

        composeRule.setContent {
            NtpDigPingMoreTheme {
                SettingsScreen(
                    presetCatalog = catalog,
                    onNavigateToPresets = { navigated.add(AppScreen.Presets.route) },
                )
            }
        }

        composeRule.onNodeWithTag(SettingsTestTags.PRESETS_SUMMARY_ROW).assertIsDisplayed()
        composeRule.onNodeWithText(
            context.getString(R.string.manage_presets_summary, 3, 2, 0)
        ).assertIsDisplayed()

        composeRule.onNodeWithTag(SettingsTestTags.PRESETS_SUMMARY_ROW).performClick()
        assertEquals(listOf(AppScreen.Presets.route), navigated)
    }

    @Test
    fun environmentsTab_activatesProfile_and_subBarRendersOnlyWhenEnvironmentsExist() {
        runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = tempFolder.newFolder("mgmt-environments")
        val ds = PreferenceDataStoreFactory.create { dir.resolve("sel.preferences_pb") }
        val repo = PresetRepository(PresetStore(dir.resolve("personal.json")), PresetSelectionStore(ds))
        repo.awaitLoaded()
        val pingPreset = repo.createLocalPreset(
            name = "Office GW",
            feature = PresetFeature.PING,
            configuration = PingPresetConfig("10.0.0.1"),
            selectAfterCreate = false,
        ).getOrThrow()
        val vm = PresetManagementViewModel(presetRepository = repo)

        composeRule.setContent {
            NtpDigPingMoreTheme {
                val catalog by repo.catalog.collectAsState()
                Column {
                    EnvironmentContextSubBar(
                        catalog = catalog,
                        onSelectEnvironment = { ref, forceReapply ->
                            runBlocking { repo.selectEnvironment(ref, forceReapply) }
                        },
                    )
                    PresetManagementScreen(viewModel = vm)
                }
            }
        }
        composeRule.waitForIdle()

        // Sub-bar is completely absent when 0 environments exist
        composeRule.onNodeWithTag(PresetTestTags.ENVIRONMENT_SUB_BAR).assertDoesNotExist()

        // Create an environment in repository & switch to Environments tab
        val env = withContext(Dispatchers.Main) {
            repo.createLocalEnvironment(
                name = "Paris Office",
                selections = mapOf(PresetFeature.PING to pingPreset.id),
                selectAfterCreate = false,
            ).getOrThrow()
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(PresetTestTags.ENVIRONMENT_SUB_BAR).assertIsDisplayed()
        val envTabLabel = context.getString(R.string.preset_mgmt_tab_environments, 1)
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText(envTabLabel).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(envTabLabel).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Paris Office").assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.env_action_activate)).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            repo.catalog.value.activeEnvironment == env.ref
        }

        assertEquals(env.ref, repo.catalog.value.activeEnvironment)
        assertEquals(pingPreset.ref, repo.catalog.value.selectedPreset(PresetFeature.PING)?.ref)
        composeRule.onNodeWithText(context.getString(R.string.env_bar_active_label, "Paris Office"))
            .assertIsDisplayed()
        }
    }

    @Test
    fun pickerSheet_exposesManagePresetsShortcut() {
        runBlocking {
            var pickerNavigated = false
            val dir = tempFolder.newFolder("mgmt-picker-shortcut")
            val ds = PreferenceDataStoreFactory.create { dir.resolve("sel.preferences_pb") }
            val repo = PresetRepository(PresetStore(dir.resolve("personal.json")), PresetSelectionStore(ds))
            repo.createLocalPreset(
                name = "Shortcut NTP",
                feature = PresetFeature.NTP,
                configuration = NtpPresetConfig("pool.ntp.org", 123),
                selectAfterCreate = false,
            ).getOrThrow()

            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val ntpVm = SimpleNtpViewModel(
                repository = NtpRepository(hostResolver = object : HostResolver {
                    override suspend fun resolve(host: String, forceIpv6: Boolean): InetAddress {
                        throw AssertionError("Network must not run")
                    }

                    override fun hasDeviceIpv6Address(): Boolean = false
                }),
                historyStore = NtpHistoryStore(context),
                settingsRepository = SettingsRepository(context),
                presetRepository = repo,
            )

            composeRule.setContent {
                NtpDigPingMoreTheme {
                    CompositionLocalProvider(LocalNavigateToPresets provides { pickerNavigated = true }) {
                        NtpCheckScreen(viewModel = ntpVm)
                    }
                }
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(PresetTestTags.MORE_BUTTON).performClick()
            composeRule.onNodeWithTag(PresetTestTags.PICKER_MANAGE_BUTTON).performClick()
            assertTrue(pickerNavigated)
        }
    }

    @Test
    fun settingsScreen_exposesManagePresetsShortcut() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var settingsNavigated = false
        composeRule.setContent {
            NtpDigPingMoreTheme {
                SettingsScreen(onNavigateToPresets = { settingsNavigated = true })
            }
        }
        composeRule.onNodeWithTag(SettingsTestTags.PRESETS_SUMMARY_ROW)
            .performScrollTo()
            .performClick()
        assertTrue(settingsNavigated)
    }

    @Test
    fun largeCatalog_100PlusPerFeature_scrollsManagementListAndImportPreview() {
        runBlocking {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val dir = tempFolder.newFolder("mgmt-scale")
            val ds = PreferenceDataStoreFactory.create { dir.resolve("sel.preferences_pb") }
            val repo = PresetRepository(PresetStore(dir.resolve("personal.json")), PresetSelectionStore(ds))
            val vm = PresetManagementViewModel(presetRepository = repo)

            val builder = StringBuilder("""{"schemaVersion":1,"presets":{""")
            PresetFeature.entries.forEachIndexed { fIdx, feature ->
                if (fIdx > 0) builder.append(',')
                builder.append('"').append(feature.canonicalKey).append("\":[")
                for (i in 0 until 105) {
                    if (i > 0) builder.append(',')
                    val cfg = when (feature) {
                        PresetFeature.NTP -> "\"server\":\"ntp$i.example.com\",\"port\":123"
                        PresetFeature.DIG -> "\"server\":\"1.1.1.1\",\"fqdn\":\"host$i.example.com\""
                        PresetFeature.PING -> "\"host\":\"192.0.2.${i % 250}\""
                        PresetFeature.PORT_SCANNER -> "\"host\":\"scan$i.example.com\",\"ports\":\"80,443\""
                        PresetFeature.HTTPS_CERT -> "\"host\":\"cert$i.example.com\",\"port\":443"
                        PresetFeature.TRACEROUTE -> "\"target\":\"trace$i.example.com\""
                        PresetFeature.CURL -> "\"target\":\"api$i.example.com/health\",\"https\":true"
                    }
                    builder.append("{\"id\":\"${feature.canonicalKey}_$i\",\"name\":\"${feature.name} $i\",$cfg}")
                }
                builder.append(']')
            }
            builder.append("}}")

            composeRule.setContent {
                NtpDigPingMoreTheme {
                    PresetManagementScreen(viewModel = vm)
                }
            }
            composeRule.waitForIdle()

            vm.parseAndPreviewImport(builder.toString())
            composeRule.waitForIdle()

            val lastPreviewKey = "${PresetFeature.TRACEROUTE.canonicalKey}_104_${PresetFeature.entries.size * 105 - 1}"
            composeRule.onNodeWithTag(PresetTestTags.IMPORT_PREVIEW_LIST).performScrollToKey(lastPreviewKey)
            composeRule.onNodeWithText(context.getString(R.string.preset_import_btn_apply)).performClick()
            composeRule.waitForIdle()

            assertEquals(735, vm.uiState.value.totalCount)
            composeRule.onNodeWithTag(PresetTestTags.MANAGEMENT_LIST)
                .performScrollToKey("IMPORTED:${PresetFeature.TRACEROUTE.canonicalKey}_104")
            composeRule.onNodeWithText("TRACEROUTE 104").assertIsDisplayed()
        }
    }

    @Test
    fun exportAll_showsExcludedMdmAndCredentialWarning_and_quickRenameAndUndoWork() {
        runBlocking {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val dir = tempFolder.newFolder("mgmt-export-rename")
            val ds = PreferenceDataStoreFactory.create { dir.resolve("sel.preferences_pb") }
            val repo = PresetRepository(PresetStore(dir.resolve("personal.json")), PresetSelectionStore(ds))
            repo.awaitLoaded()

            val personalCurl = repo.createLocalPreset(
                name = "My Auth Curl",
                feature = PresetFeature.CURL,
                configuration = CurlPresetConfig(
                    target = "api.example.com",
                    https = true,
                    options = setOf(CurlOption.HEAD),
                    headers = listOf("Authorization" to "Bearer secret"),
                ),
                selectAfterCreate = false,
            ).getOrThrow()

            val vm = PresetManagementViewModel(presetRepository = repo)
            composeRule.setContent {
                NtpDigPingMoreTheme {
                    PresetManagementScreen(viewModel = vm)
                }
            }
            composeRule.waitForIdle()

            // Quick Rename via item menu (only 1 preset currently in list)
            composeRule.onNodeWithContentDescription(context.getString(R.string.preset_cd_actions)).performClick()
            composeRule.onNodeWithText(context.getString(R.string.preset_action_rename)).performClick()
            composeRule.onNode(hasText("My Auth Curl") and hasSetTextAction()).performTextReplacement("Renamed Auth Curl")
            composeRule.onNodeWithText(context.getString(R.string.preset_btn_save)).performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                repo.catalog.value.find(personalCurl.ref)?.name == "Renamed Auth Curl"
            }
            assertEquals("Renamed Auth Curl", repo.catalog.value.find(personalCurl.ref)?.name)

            // Push non-exportable MDM preset before Export All
            repo.replaceManagedPresets(
                listOf(
                    Preset(
                        id = "hidden_mdm",
                        name = "Secret MDM",
                        feature = PresetFeature.PING,
                        source = PresetSource.MDM,
                        configuration = PingPresetConfig("10.0.0.9"),
                        exportable = false,
                    )
                )
            )
            composeRule.waitForIdle()

            // Export All -> Credential warning -> Export dialog shows 1 excluded MDM preset
            composeRule.onNodeWithContentDescription(context.getString(R.string.preset_mgmt_cd_more_actions)).performClick()
            composeRule.onNodeWithText(context.getString(R.string.preset_mgmt_menu_export_all)).performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText(context.getString(R.string.preset_export_credential_warning_title)).assertIsDisplayed()
            composeRule.onNodeWithText(context.getString(R.string.preset_export_btn_continue)).performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText(context.getString(R.string.preset_export_excluded_mdm, 1)).assertIsDisplayed()
            composeRule.onNodeWithText(context.getString(R.string.common_btn_close)).performClick()
            composeRule.waitForIdle()

            // Import + Undo via overflow menu restores previous personal preset cleanly
            vm.parseAndPreviewImport("""{"schemaVersion":1,"presets":{"ping":[{"name":"Temp","host":"1.1.1.1"}]}}""")
            composeRule.waitForIdle()
            composeRule.onNodeWithText(context.getString(R.string.preset_import_btn_apply)).performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) { vm.uiState.value.personalCount == 2 && vm.uiState.value.canUndoImport }
            assertEquals(2, vm.uiState.value.personalCount)

            composeRule.onNodeWithContentDescription(context.getString(R.string.preset_mgmt_cd_more_actions)).performClick()
            composeRule.onNodeWithText(context.getString(R.string.preset_mgmt_menu_undo_import)).performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) { vm.uiState.value.personalCount == 1 }
            assertEquals(1, vm.uiState.value.personalCount)
        }
    }

    @Test
    fun environmentSubBar_oneTapClear_simultaneousBadges_and_manageNavigatesToEnvironmentsTab() {
        runBlocking {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val dir = tempFolder.newFolder("mgmt-env-subbar-ui")
            val ds = PreferenceDataStoreFactory.create { dir.resolve("sel.preferences_pb") }
            val repo = PresetRepository(PresetStore(dir.resolve("personal.json")), PresetSelectionStore(ds))
            repo.awaitLoaded()

            val pingMain = repo.createLocalPreset(
                name = "Main Ping",
                feature = PresetFeature.PING,
                configuration = PingPresetConfig("10.0.0.1"),
                selectAfterCreate = false,
            ).getOrThrow()
            val pingAlt = repo.createLocalPreset(
                name = "Alt Ping",
                feature = PresetFeature.PING,
                configuration = PingPresetConfig("10.0.0.2"),
                selectAfterCreate = false,
            ).getOrThrow()
            val env = repo.createLocalEnvironment(
                name = "Dual Issue Site",
                selections = mapOf(
                    PresetFeature.PING to pingMain.id,
                    PresetFeature.NTP to "missing-ntp-id",
                ),
                selectAfterCreate = true,
            ).getOrThrow()
            // Switch PING away so env has BOTH 1 missing ref AND 1 override
            repo.selectPreset(PresetFeature.PING, pingAlt.ref)

            val vm = PresetManagementViewModel(presetRepository = repo)
            var requestedTab by mutableStateOf<PresetMgmtTab?>(null)

            composeRule.setContent {
                NtpDigPingMoreTheme {
                    val catalog by repo.catalog.collectAsState()
                    Column {
                        EnvironmentContextSubBar(
                            catalog = catalog,
                            onSelectEnvironment = { ref, forceReapply ->
                                runBlocking { repo.selectEnvironment(ref, forceReapply) }
                            },
                            onManageEnvironments = { requestedTab = PresetMgmtTab.ENVIRONMENTS },
                        )
                        PresetManagementScreen(
                            initialTab = requestedTab,
                            viewModel = vm,
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            // Simultaneous missing-ref + override badges are both visible on the sub-bar
            composeRule.onNodeWithText(context.getString(R.string.env_bar_badge_missing, 1)).assertIsDisplayed()
            composeRule.onNodeWithText(context.getString(R.string.env_bar_badge_overridden, 1)).assertIsDisplayed()

            // Tapping Manage environments in the switcher opens the Environments tab directly
            composeRule.onNodeWithTag(PresetTestTags.ENVIRONMENT_SUB_BAR).performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText(context.getString(R.string.env_action_manage)).performClick()
            composeRule.waitForIdle()
            assertEquals(PresetMgmtTab.ENVIRONMENTS, vm.uiState.value.activeTab)
            composeRule.onNodeWithTag(PresetTestTags.ENVIRONMENT_MANAGEMENT_LIST).assertIsDisplayed()

            // One-tap clear on sub-bar clears active environment while keeping Ping preset intact
            composeRule.onNodeWithTag(PresetTestTags.ENVIRONMENT_SUB_BAR_CLEAR_BUTTON).performClick()
            composeRule.waitForIdle()
            assertNull(repo.catalog.value.activeEnvironment)
            assertEquals(pingAlt.ref, repo.catalog.value.selectedPreset(PresetFeature.PING)?.ref)
            assertEquals(env.ref, repo.catalog.value.environments.single().ref)
        }
    }

    @Test
    fun environments_sampleLoad_quickRename_and_100PlusListAndSwitcherScale() {
        runBlocking {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val dir = tempFolder.newFolder("mgmt-env-scale-ui")
            val ds = PreferenceDataStoreFactory.create { dir.resolve("sel.preferences_pb") }
            val repo = PresetRepository(PresetStore(dir.resolve("personal.json")), PresetSelectionStore(ds))
            repo.awaitLoaded()

            val vm = PresetManagementViewModel(presetRepository = repo)
            composeRule.setContent {
                NtpDigPingMoreTheme {
                    val catalog by repo.catalog.collectAsState()
                    Column {
                        EnvironmentContextSubBar(
                            catalog = catalog,
                            onSelectEnvironment = { ref, forceReapply ->
                                runBlocking { repo.selectEnvironment(ref, forceReapply) }
                            },
                        )
                        PresetManagementScreen(
                            initialTab = PresetMgmtTab.ENVIRONMENTS,
                            viewModel = vm,
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            // Empty environments state loads Public Baseline via "Load sample environment"
            composeRule.onNodeWithText(context.getString(R.string.env_mgmt_btn_sample_env)).performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) { vm.uiState.value.totalEnvironmentCount == 1 }
            composeRule.onNodeWithText("Public Baseline").assertIsDisplayed()

            // Quick Rename environment
            composeRule.onNodeWithContentDescription(context.getString(R.string.env_cd_actions)).performClick()
            composeRule.onNodeWithText(context.getString(R.string.preset_action_rename)).performClick()
            composeRule.onNode(hasText("Public Baseline") and hasSetTextAction())
                .performTextReplacement("Public Baseline Renamed")
            composeRule.onNodeWithText(context.getString(R.string.preset_btn_save)).performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                repo.catalog.value.environments.any { it.name == "Public Baseline Renamed" }
            }

            // Import 105 environments and verify bounded lazy scrolling in both manager and switcher
            val envJson = buildString {
                append("{\"schemaVersion\":1,\"presets\":{},\"environments\":[")
                for (i in 0 until 105) {
                    if (i > 0) append(',')
                    append("{\"id\":\"bulk_env_$i\",\"name\":\"Bulk Site $i\",\"selections\":{\"ping\":\"sample-ping-cloudflare\"}}")
                }
                append("]}")
            }
            vm.parseAndPreviewImport(envJson)
            composeRule.waitForIdle()
            composeRule.onNodeWithText(context.getString(R.string.preset_import_btn_apply)).performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) { vm.uiState.value.totalEnvironmentCount == 106 }

            composeRule.onNodeWithTag(PresetTestTags.ENVIRONMENT_MANAGEMENT_LIST)
                .performScrollToKey("env_IMPORTED:bulk_env_104")
            composeRule.onNodeWithText("Bulk Site 104").assertIsDisplayed()

            // Open switcher and scroll lazily to Bulk Site 104
            composeRule.onNodeWithTag(PresetTestTags.ENVIRONMENT_SUB_BAR).performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(PresetTestTags.ENVIRONMENT_SWITCHER_LIST)
                .performScrollToKey("IMPORTED:bulk_env_104")
            composeRule.onNodeWithTag(PresetTestTags.environmentOptionTag("bulk_env_104"))
                .assertIsDisplayed()
                .performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                repo.catalog.value.activeEnvironment?.id == "bulk_env_104"
            }
        }
    }
}
