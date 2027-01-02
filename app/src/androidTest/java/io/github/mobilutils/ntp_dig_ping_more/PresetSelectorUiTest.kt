package io.github.mobilutils.ntp_dig_ping_more

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mobilutils.ntp_dig_ping_more.presets.NtpPresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetFeature
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetRepository
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetSelectionStore
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetStore
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetTestTags
import io.github.mobilutils.ntp_dig_ping_more.presets.TraceroutePresetConfig
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import io.github.mobilutils.ntp_dig_ping_more.ui.components.LocalNavEntryKey
import io.github.mobilutils.ntp_dig_ping_more.ui.components.LocalTopBarActionsRegistry
import io.github.mobilutils.ntp_dig_ping_more.ui.components.rememberTopBarActionsRegistry
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.NtpDigPingMoreTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetAddress

class PresetSelectorUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class CountingNoNetworkHostResolver : HostResolver {
        var calls = 0
        override suspend fun resolve(host: String, forceIpv6: Boolean): InetAddress {
            calls++
            throw AssertionError("Network/DNS lookup must not happen on preset selection")
        }

        override fun hasDeviceIpv6Address(): Boolean = false
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun WithTestTopBar(content: @Composable () -> Unit) {
        val registry = rememberTopBarActionsRegistry()
        val entryKey = "preset_selector_test_entry"
        val actions = registry[entryKey]
        CompositionLocalProvider(
            LocalTopBarActionsRegistry provides registry,
            LocalNavEntryKey provides entryKey,
        ) {
            Scaffold(
                topBar = {
                    TopAppBar(
                        title = { Text("NTP Check") },
                        actions = {
                            actions?.onSavePresetClick?.let { onStar ->
                                IconButton(
                                    onClick = onStar,
                                    modifier = Modifier.testTag(PresetTestTags.STAR_BUTTON),
                                ) {
                                    Icon(
                                        imageVector = if (actions.isSavedAsPreset) Icons.Filled.Star else Icons.Outlined.StarBorder,
                                        contentDescription = "Save preset",
                                    )
                                }
                            }
                        },
                    )
                },
            ) { innerPadding ->
                Box(modifier = Modifier.padding(innerPadding)) {
                    content()
                }
            }
        }
    }

    @Test
    fun zero_presets_renders_nothing_above_fields() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val resolver = CountingNoNetworkHostResolver()
        val ntpRepo = NtpRepository(hostResolver = resolver)
        val dir = tempFolder.newFolder("empty")
        val ds = PreferenceDataStoreFactory.create { dir.resolve("sel.preferences_pb") }
        val presetRepo = PresetRepository(PresetStore(dir.resolve("personal.json")), PresetSelectionStore(ds))
        val vm = SimpleNtpViewModel(
            repository = ntpRepo,
            historyStore = NtpHistoryStore(context),
            settingsRepository = SettingsRepository(context),
            presetRepository = presetRepo,
        )

        composeRule.setContent {
            NtpDigPingMoreTheme {
                WithTestTopBar {
                    NtpCheckScreen(viewModel = vm)
                }
            }
        }

        composeRule.onNodeWithTag(PresetTestTags.SELECTOR_ROW).assertDoesNotExist()
        composeRule.onNodeWithTag(PresetTestTags.STAR_BUTTON).assertIsDisplayed()
        assertEquals(0, resolver.calls)
    }

    @Test
    fun select_tapAgainDeselect_and_modified_update_saveAsNew_reset_flows() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val resolver = CountingNoNetworkHostResolver()
        val ntpRepo = NtpRepository(hostResolver = resolver)
        val dir = tempFolder.newFolder("flows")
        val ds = PreferenceDataStoreFactory.create { dir.resolve("sel.preferences_pb") }
        val presetRepo = PresetRepository(PresetStore(dir.resolve("personal.json")), PresetSelectionStore(ds))

        val initialPreset = presetRepo.createLocalPreset(
            name = "Corp NTP",
            feature = PresetFeature.NTP,
            configuration = NtpPresetConfig("ntp.corp.local", 1123),
            selectAfterCreate = false,
        ).getOrThrow()

        val vm = SimpleNtpViewModel(
            repository = ntpRepo,
            historyStore = NtpHistoryStore(context),
            settingsRepository = SettingsRepository(context),
            presetRepository = presetRepo,
        )

        composeRule.setContent {
            NtpDigPingMoreTheme {
                WithTestTopBar {
                    NtpCheckScreen(viewModel = vm)
                }
            }
        }

        composeRule.waitForIdle()
        val chipTag = PresetTestTags.chipTag(initialPreset.id)

        // 1. Select chip -> populates fields, makes zero network calls
        composeRule.onNodeWithTag(chipTag).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(chipTag).assertIsSelected()
        assertEquals("ntp.corp.local", vm.uiState.value.serverAddress)
        assertEquals("1123", vm.uiState.value.port)
        assertFalse(vm.uiState.value.isLoading)
        assertNull(vm.uiState.value.result)
        assertEquals(0, resolver.calls)

        // 2. Tap clean active chip again -> unselects while keeping field values
        composeRule.onNodeWithTag(chipTag).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(chipTag).assertIsNotSelected()
        assertNull(vm.presetUiState.value.selectedPreset)
        assertEquals("ntp.corp.local", vm.uiState.value.serverAddress)
        assertEquals("1123", vm.uiState.value.port)

        // 3. Re-select, edit server -> Modified indicator + Reset flow restores preset values
        composeRule.onNodeWithTag(chipTag).performClick()
        composeRule.waitForIdle()
        vm.onServerAddressChange("edited.ntp.org")
        composeRule.waitForIdle()
        val modifiedSuffix = context.getString(R.string.preset_chip_modified_suffix)
        composeRule.onNodeWithText("Corp NTP $modifiedSuffix").assertIsDisplayed()

        composeRule.onNodeWithTag(PresetTestTags.STAR_BUTTON).performClick()
        composeRule.onNodeWithTag(PresetTestTags.MODIFIED_RESET_BUTTON).performClick()
        composeRule.waitForIdle()
        assertEquals("ntp.corp.local", vm.uiState.value.serverAddress)

        // 4. Edit again -> Update persists edit to existing preset
        vm.onServerAddressChange("updated.corp.local")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(PresetTestTags.STAR_BUTTON).performClick()
        composeRule.onNodeWithTag(PresetTestTags.MODIFIED_UPDATE_BUTTON).performClick()
        composeRule.waitForIdle()
        assertEquals(
            NtpPresetConfig("updated.corp.local", 1123),
            vm.presetUiState.value.selectedPreset?.configuration,
        )

        // 5. Edit again -> Save as new creates second preset
        vm.onServerAddressChange("branch.corp.local")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(PresetTestTags.STAR_BUTTON).performClick()
        composeRule.onNodeWithTag(PresetTestTags.MODIFIED_SAVE_AS_NEW_BUTTON).performClick()
        composeRule.onNodeWithTag(PresetTestTags.SAVE_NAME_INPUT).performTextReplacement("Branch NTP")
        composeRule.onNodeWithTag(PresetTestTags.SAVE_CONFIRM_BUTTON).performClick()
        composeRule.waitForIdle()

        assertEquals(2, presetRepo.catalog.value.forFeature(PresetFeature.NTP).size)
        composeRule.onNodeWithText("Branch NTP").assertIsDisplayed()
        assertEquals(0, resolver.calls)
    }

    @Test
    fun traceroute_maxHops_sideBySide_validatesBounds_andNormalizes30Preset() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val resolver = CountingNoNetworkHostResolver()
        val dir = tempFolder.newFolder("trace-hops")
        val ds = PreferenceDataStoreFactory.create { dir.resolve("sel.preferences_pb") }
        val presetRepo = PresetRepository(PresetStore(dir.resolve("personal.json")), PresetSelectionStore(ds))

        val tracePreset = presetRepo.createLocalPreset(
            name = "Short Trace",
            feature = PresetFeature.TRACEROUTE,
            configuration = TraceroutePresetConfig("trace.corp.local", maxHops = 12),
            selectAfterCreate = false,
        ).getOrThrow()

        val vm = TracerouteViewModel(
            historyStore = TracerouteHistoryStore(context),
            settingsRepository = SettingsRepository(context),
            hostResolver = resolver,
            presetRepository = presetRepo,
        )

        composeRule.setContent {
            NtpDigPingMoreTheme {
                TracerouteScreen(vm = vm)
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag(PresetTestTags.chipTag(tracePreset.id)).performClick()
        composeRule.waitForIdle()
        assertEquals("trace.corp.local", vm.uiState.value.host)
        assertEquals("12", vm.uiState.value.maxHopsInput)
        assertEquals(0, resolver.calls)

        val maxHopsLabel = context.getString(R.string.traceroute_label_max_hops)
        val invalidMsg = context.getString(R.string.traceroute_error_invalid_max_hops)
        val runBtnLabel = context.getString(R.string.traceroute_btn_start)

        composeRule.onNodeWithText(maxHopsLabel).performTextReplacement("0")
        composeRule.waitForIdle()
        composeRule.onNodeWithText(invalidMsg).assertIsDisplayed()
        composeRule.onNodeWithText(runBtnLabel).assertIsNotEnabled()

        composeRule.onNodeWithText(maxHopsLabel).performTextReplacement("30")
        composeRule.waitForIdle()
        composeRule.onNodeWithText(invalidMsg).assertDoesNotExist()
        composeRule.onNodeWithText(runBtnLabel).assertIsEnabled()
        assertEquals(
            TraceroutePresetConfig("trace.corp.local", maxHops = null),
            vm.currentPresetConfiguration(),
        )
    }
}
