package io.github.mobilutils.ntp_dig_ping_more

import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetRepository
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetSelectionStore
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetStore
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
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

        composeRule.setContent {
            val snackbarHostState = remember { SnackbarHostState() }
            NtpDigPingMoreTheme {
                CompositionLocalProvider(LocalAppSnackbarHostState provides snackbarHostState) {
                    Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }) { _ ->
                        DigScreen(viewModel = vm)
                    }
                }
            }
        }

        // Default selection is A + AAAA; all 8 chips rendered
        composeRule.onNodeWithText("A").assertIsSelected()
        composeRule.onNodeWithText("AAAA").assertIsSelected()
        composeRule.onNodeWithText("MX").assertIsNotSelected()
        composeRule.onNodeWithText("ANY").assertIsNotSelected()

        // Selecting ANY triggers the 3s RFC 8482 notification
        composeRule.onNodeWithText("ANY").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("ANY").assertIsSelected()
        composeRule.onNodeWithText(context.getString(R.string.dig_tip_any_rfc8482)).assertIsDisplayed()

        // Toggling off A, AAAA keeps ANY as the mandatory single selected type
        composeRule.onNodeWithText("A").performClick()
        composeRule.onNodeWithText("AAAA").performClick()
        composeRule.onNodeWithText("ANY").performClick() // should stay selected (min 1)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("ANY").assertIsSelected()

        // Entering an FQDN and running DIG against OfflineNoDataResolver shows No Matching Records card
        composeRule.onNodeWithText(context.getString(R.string.dig_label_fqdn))
            .performScrollTo()
            .performTextReplacement("example.com")
        composeRule.onNodeWithText(context.getString(R.string.dig_btn_run))
            .performScrollTo()
            .performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            vm.uiState.value.result is DigResult.NoMatchingRecords
        }
        composeRule.onNodeWithText(context.getString(R.string.dig_status_no_records))
            .performScrollTo()
            .assertIsDisplayed()
    }
}
