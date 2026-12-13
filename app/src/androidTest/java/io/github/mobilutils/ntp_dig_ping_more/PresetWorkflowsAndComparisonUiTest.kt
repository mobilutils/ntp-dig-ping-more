package io.github.mobilutils.ntp_dig_ping_more

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mobilutils.ntp_dig_ping_more.presets.CompiledBulkLaunch
import io.github.mobilutils.ntp_dig_ping_more.presets.LocalRunCompiledBulk
import io.github.mobilutils.ntp_dig_ping_more.presets.NtpPresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.PingPresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.Preset
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetFeature
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetManagementScreen
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetManagementViewModel
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetMgmtTab
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetRepository
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetSelectionStore
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetSource
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetStore
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetTestTags
import io.github.mobilutils.ntp_dig_ping_more.presets.ToolPresetController
import io.github.mobilutils.ntp_dig_ping_more.presets.ToolPresetModalsHost
import io.github.mobilutils.ntp_dig_ping_more.presets.rememberToolPresetModalState
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.NtpDigPingMoreTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PresetWorkflowsAndComparisonUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun presetPicker_multiSelectTapOrder_compilesAndLaunchesBulk() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = tempFolder.newFolder("picker-multi")
        val ds = PreferenceDataStoreFactory.create { dir.resolve("sel.preferences_pb") }
        val repo = PresetRepository(PresetStore(dir.resolve("personal.json")), PresetSelectionStore(ds))

        runBlocking {
            repo.awaitLoaded()
            repo.createLocalPreset("Alpha Ping", PresetFeature.PING, PingPresetConfig("1.1.1.1"), tags = listOf("prod")).getOrThrow()
            repo.createLocalPreset("Beta Ping", PresetFeature.PING, PingPresetConfig("8.8.8.8"), tags = listOf("prod")).getOrThrow()
        }

        var capturedLaunch: CompiledBulkLaunch? = null

        composeRule.setContent {
            val scope = rememberCoroutineScope()
            val controller = androidx.compose.runtime.remember(repo, scope) {
                ToolPresetController(
                    feature = PresetFeature.PING,
                    presetRepository = repo,
                    scope = scope,
                    currentConfigProvider = { PingPresetConfig("1.1.1.1") },
                    applyConfig = {},
                )
            }
            NtpDigPingMoreTheme {
                CompositionLocalProvider(LocalRunCompiledBulk provides { capturedLaunch = it }) {
                    val modalState = rememberToolPresetModalState().apply { showPickerSheet = true }
                    val state by controller.uiState.collectAsState()
                    ToolPresetModalsHost(
                        controller = controller,
                        presetState = state,
                        currentConfig = { PingPresetConfig("1.1.1.1") },
                        canSaveCurrentForm = true,
                        modalState = modalState,
                    )
                }
            }
        }
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag(PresetTestTags.PICKER_MULTI_SELECT_TOGGLE)
                .fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag(PresetTestTags.PICKER_MULTI_SELECT_TOGGLE).performClick()
        // Tap Beta first, then Alpha -> tap order should be Beta, Alpha
        composeRule.onNodeWithText("Beta Ping").performClick()
        composeRule.onNodeWithText("Alpha Ping").performClick()
        composeRule.onNodeWithText("1").assertIsDisplayed()
        composeRule.onNodeWithText("2").assertIsDisplayed()

        composeRule.onNodeWithTag(PresetTestTags.PICKER_RUN_SELECTED_BUTTON).performClick()
        composeRule.waitForIdle()

        assertNotNull(capturedLaunch)
        assertEquals(
            listOf("01_beta_ping", "02_alpha_ping"),
            capturedLaunch!!.config.commands.keys.toList(),
        )
    }

    @Test
    fun managementScreen_saveAsWorkflow_warnsAndFixesShadowedMdmId() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = tempFolder.newFolder("mgmt-wf-shadow")
        val ds = PreferenceDataStoreFactory.create { dir.resolve("sel.preferences_pb") }

        val reloadedRepo = runBlocking {
            val personalShadowed = Preset(
                id = "corp-ntp",
                name = "My NTP Override",
                feature = PresetFeature.NTP,
                source = PresetSource.LOCAL,
                configuration = NtpPresetConfig("time.cloudflare.com", 123),
            )
            PresetStore(dir.resolve("personal.json")).saveBundle(listOf(personalShadowed), emptyList())
            PresetRepository(PresetStore(dir.resolve("personal.json")), PresetSelectionStore(ds)).also { repo ->
                repo.awaitLoaded()
                repo.replaceManagedCatalog(
                    managedPresetsList = listOf(
                        Preset(
                            id = "corp-ntp",
                            name = "IT NTP",
                            feature = PresetFeature.NTP,
                            source = PresetSource.MDM,
                            configuration = NtpPresetConfig("ntp.corp.local", 123),
                        )
                    ),
                    managedEnvironmentsList = emptyList(),
                )
            }
        }
        val vm = PresetManagementViewModel(presetRepository = reloadedRepo)

        composeRule.setContent {
            NtpDigPingMoreTheme {
                PresetManagementScreen(initialTab = PresetMgmtTab.PRESETS, viewModel = vm)
            }
        }
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag(PresetTestTags.MANAGEMENT_MULTI_SELECT_TOGGLE)
                .fetchSemanticsNodes().isNotEmpty()
        }

        // Toggle multi-select, pick the personal shadowed preset, tap Save as Workflow
        composeRule.onNodeWithTag(PresetTestTags.MANAGEMENT_MULTI_SELECT_TOGGLE).performClick()
        composeRule.onNodeWithText("My NTP Override").performClick()
        composeRule.onNodeWithTag(PresetTestTags.MANAGEMENT_SAVE_WORKFLOW_BUTTON).performClick()
        composeRule.waitForIdle()

        // Shadowed ID warning and 1-tap Duplicate fix button appear (scroll inside dialog if below fold)
        composeRule.onNodeWithText(context.getString(R.string.wf_shadowed_mdm_fix_btn))
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText(context.getString(R.string.wf_shadowed_mdm_fix_btn))
                .fetchSemanticsNodes().isEmpty()
        }

        // Save workflow
        composeRule.onNodeWithTag(PresetTestTags.WORKFLOW_NAME_INPUT)
            .performScrollTo()
            .performTextReplacement("Safe NTP Check")
        composeRule.onNodeWithText(context.getString(R.string.preset_btn_save)).performClick()
        composeRule.waitUntil(5_000) {
            reloadedRepo.catalog.value.workflows.isNotEmpty()
        }

        assertEquals(1, reloadedRepo.catalog.value.workflows.size)
        assertEquals("Safe NTP Check", reloadedRepo.catalog.value.workflows.single().name)
    }

    @Test
    fun workflowsTab_loadsSampleWorkflow_andRunsCompiledBulk() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = tempFolder.newFolder("mgmt-wf-sample")
        val ds = PreferenceDataStoreFactory.create { dir.resolve("sel.preferences_pb") }
        val repo = PresetRepository(PresetStore(dir.resolve("personal.json")), PresetSelectionStore(ds)).also {
            runBlocking { it.awaitLoaded() }
        }
        val vm = PresetManagementViewModel(presetRepository = repo)
        var capturedLaunch: CompiledBulkLaunch? = null

        composeRule.setContent {
            NtpDigPingMoreTheme {
                CompositionLocalProvider(LocalRunCompiledBulk provides { capturedLaunch = it }) {
                    PresetManagementScreen(initialTab = PresetMgmtTab.WORKFLOWS, viewModel = vm)
                }
            }
        }
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText(context.getString(R.string.wf_mgmt_empty_title))
                .fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithText(context.getString(R.string.wf_mgmt_btn_sample_wf)).performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("Public Baseline Check")
                .fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithText("Public Baseline Check").assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.wf_action_run)).performClick()
        composeRule.waitForIdle()

        assertNotNull(capturedLaunch)
        assertEquals(6, capturedLaunch!!.config.commands.size)
    }

    @Test
    fun bulkComparisonSection_displaysExtractedComparisonTable() {
        val tables = BulkComparisonBuilder.buildTables(
            listOf(
                BulkCommandSuccess(
                    commandName = "ntp1",
                    command = "ntp pool.ntp.org",
                    outputLines = listOf("  Clock Offset: -8 ms", "  Round-Trip:   22 ms"),
                    durationMs = 25L,
                ),
                BulkCommandSuccess(
                    commandName = "ntp2",
                    command = "ntp time.google.com",
                    outputLines = listOf("  Clock Offset: 1 ms", "  Round-Trip:   14 ms"),
                    durationMs = 18L,
                ),
            )
        )

        composeRule.setContent {
            NtpDigPingMoreTheme {
                BulkComparisonSection(tables = tables)
            }
        }

        composeRule.onNodeWithTag("bulk_comparison_section").assertIsDisplayed()
        composeRule.onNodeWithText("NTP").assertIsDisplayed()
        composeRule.onNodeWithText("pool.ntp.org").assertIsDisplayed()
        composeRule.onNodeWithText("-8").assertIsDisplayed()
    }
}
