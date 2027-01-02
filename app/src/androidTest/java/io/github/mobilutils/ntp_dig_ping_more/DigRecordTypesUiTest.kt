package io.github.mobilutils.ntp_dig_ping_more

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetRepository
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetSelectionStore
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetStore
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import io.github.mobilutils.ntp_dig_ping_more.ui.components.ToolScreenTemplateTestTags
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.NtpDigPingMoreTheme
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.xbill.DNS.Message
import org.xbill.DNS.Rcode
import org.xbill.DNS.Resolver
import org.xbill.DNS.ResolverListener
import org.xbill.DNS.Section
import java.time.Duration

class DigRecordTypesUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class OfflineNoDataResolver : Resolver {
        override fun setPort(port: Int) = Unit
        override fun setTCP(flag: Boolean) = Unit
        override fun setIgnoreTruncation(flag: Boolean) = Unit
        override fun setEDNS(level: Int) = Unit
        override fun setEDNS(level: Int, payloadSize: Int, flags: Int, options: List<org.xbill.DNS.EDNSOption>?) = Unit
        override fun setTSIGKey(key: org.xbill.DNS.TSIG?) = Unit
        override fun setTimeout(timeout: Duration?) = Unit
        override fun send(query: Message): Message = Message(query.header.id).apply {
            header.rcode = Rcode.NOERROR
            addRecord(query.question, Section.QUESTION)
        }

        override fun sendAsync(query: Message, listener: ResolverListener): Any =
            throw UnsupportedOperationException()
    }

    @Test
    fun recordTypeChips_showTipOnAny_enforceMinOne_andRenderNoMatchingRecords() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = tempFolder.newFolder("dig_ui")
        val ds = PreferenceDataStoreFactory.create { dir.resolve("sel.preferences_pb") }
        val presetRepo = PresetRepository(PresetStore(dir.resolve("personal.json")), PresetSelectionStore(ds))

        val vm = DigViewModel(
            repository = DigRepository(resolverFactory = { OfflineNoDataResolver() }),
            historyStore = DigHistoryStore(context),
            settingsRepository = SettingsRepository(context),
            presetRepository = presetRepo,
        )

        var hostStateRef: SnackbarHostState? = null
        composeRule.setContent {
            val snackbarHostState = remember { SnackbarHostState() }
            hostStateRef = snackbarHostState
            NtpDigPingMoreTheme {
                CompositionLocalProvider(LocalAppSnackbarHostState provides snackbarHostState) {
                    Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }) { innerPadding ->
                        androidx.compose.foundation.layout.Box(
                            modifier = androidx.compose.ui.Modifier.padding(innerPadding),
                        ) {
                            DigScreen(viewModel = vm)
                        }
                    }
                }
            }
        }

        // Match FilterChip nodes by Role.Checkbox so persisted DIG history rows cannot collide
        val checkboxRole = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)
        fun chipNode(label: String) = composeRule.onNode(checkboxRole and hasText(label))

        // Default selection is A + AAAA; all 8 chips rendered
        chipNode("A").assertIsSelected()
        chipNode("AAAA").assertIsSelected()
        chipNode("MX").assertIsNotSelected()
        chipNode("ANY").assertIsNotSelected()

        // Selecting ANY triggers the 3s RFC 8482 notification and inline warning banner
        chipNode("ANY").performClick()
        composeRule.waitForIdle()
        chipNode("ANY").assertIsSelected()
        composeRule.onNodeWithText(context.getString(R.string.dig_tip_any_rfc8482)).assertIsDisplayed()
        composeRule.onNodeWithTag(DigScreenTestTags.ANY_INLINE_WARNING).assertIsDisplayed()
        // Dismiss snackbar so it does not overlay the sticky bottom Run DIG bar during synthetic tap
        composeRule.runOnIdle { hostStateRef?.currentSnackbarData?.dismiss() }
        composeRule.waitForIdle()

        // Toggling off A, AAAA keeps ANY as the mandatory single selected type
        chipNode("A").performClick()
        chipNode("AAAA").performClick()
        chipNode("ANY").performClick() // should stay selected (min 1)
        composeRule.waitForIdle()
        chipNode("ANY").assertIsSelected()

        // Entering a domain and running DIG via StickyRunBar against OfflineNoDataResolver shows No Matching Records card
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.LAYOUT_LIST)
            .performScrollToNode(hasText(context.getString(R.string.dig_label_fqdn)))
        composeRule.onNodeWithText(context.getString(R.string.dig_label_fqdn))
            .performTextReplacement("example.com")
        composeRule.onNodeWithText(context.getString(R.string.dig_btn_run))
            .performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            vm.uiState.value.result is DigResult.NoMatchingRecords
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.LAYOUT_LIST)
            .performScrollToNode(hasText(context.getString(R.string.dig_status_no_records)))
        composeRule.onNodeWithText(context.getString(R.string.dig_status_no_records))
            .assertIsDisplayed()
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.VERDICT_FIX_BUTTON)
            .assertIsDisplayed()
    }
}
