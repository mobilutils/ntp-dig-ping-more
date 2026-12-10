package io.github.mobilutils.ntp_dig_ping_more

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mobilutils.ntp_dig_ping_more.presets.EnvironmentContextSubBar
import io.github.mobilutils.ntp_dig_ping_more.presets.PingPresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.Preset
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetEnvironment
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetFeature
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetManagementScreen
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetManagementViewModel
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetRepository
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetSelectionStore
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetSource
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetStore
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetTestTags
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.NtpDigPingMoreTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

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
        composeRule.waitForIdle()

        assertEquals(7, vm.uiState.value.personalCount)
        composeRule.onNodeWithText("NTP Pool (Public)").assertIsDisplayed()

        // Search filter narrows down to matching preset
        val searchHint = context.getString(R.string.preset_mgmt_search_hint)
        composeRule.onNodeWithText(searchHint).performTextReplacement("Cloudflare")
        composeRule.mainClock.advanceTimeBy(300)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Ping 1.1.1.1").assertIsDisplayed()
        composeRule.onNodeWithText("NTP Pool (Public)").assertDoesNotExist()
    }

    @Test
    fun pasteJson_opensImportPreview_masksSensitiveHeaders_and_appliesCleanly() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = tempFolder.newFolder("mgmt-import")
        val ds = PreferenceDataStoreFactory.create { dir.resolve("sel.preferences_pb") }
        val repo = PresetRepository(PresetStore(dir.resolve("personal.json")), PresetSelectionStore(ds))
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

    @Test
    fun moreToolsAndSettings_exposePresetManagementNavigationShortcuts() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val navigated = mutableListOf<String>()

        composeRule.setContent {
            NtpDigPingMoreTheme {
                MoreToolsContent(
                    isMdmConfigured = false,
                    logEntryCount = 0,
                    personalPresetCount = 3,
                    managedPresetCount = 2,
                    onNavigate = { route -> navigated.add(route) },
                )
            }
        }

        composeRule.onNodeWithText(context.getString(R.string.more_tools_presets_title)).assertIsDisplayed()
        composeRule.onNodeWithText(
            context.getString(R.string.more_tools_presets_subtitle_counts, 3, 2)
        ).assertIsDisplayed()

        composeRule.onNodeWithText(context.getString(R.string.more_tools_presets_title)).performClick()
        assertEquals(listOf(AppScreen.Presets.route), navigated)
    }

    @Test
    fun environmentsTab_activatesProfile_and_subBarRendersOnlyWhenEnvironmentsExist() = runBlocking {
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
                EnvironmentContextSubBar(
                    catalog = catalog,
                    onSelectEnvironment = { ref, forceReapply ->
                        runBlocking { repo.selectEnvironment(ref, forceReapply) }
                    },
                )
                PresetManagementScreen(viewModel = vm)
            }
        }
        composeRule.waitForIdle()

        // Sub-bar is completely absent when 0 environments exist
        composeRule.onNodeWithTag(PresetTestTags.ENVIRONMENT_SUB_BAR).assertDoesNotExist()

        // Create an environment in repository & switch to Environments tab
        val env = repo.createLocalEnvironment(
            name = "Paris Office",
            selections = mapOf(PresetFeature.PING to pingPreset.id),
            selectAfterCreate = false,
        ).getOrThrow()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(PresetTestTags.ENVIRONMENT_SUB_BAR).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.preset_mgmt_tab_environments, 1)).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Paris Office").assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.env_action_activate)).performClick()
        composeRule.waitForIdle()

        assertEquals(env.ref, repo.catalog.value.activeEnvironment)
        assertEquals(pingPreset.ref, repo.catalog.value.selectedPreset(PresetFeature.PING)?.ref)
        composeRule.onNodeWithText(context.getString(R.string.env_bar_active_label, "Paris Office"))
            .assertIsDisplayed()
    }
}
