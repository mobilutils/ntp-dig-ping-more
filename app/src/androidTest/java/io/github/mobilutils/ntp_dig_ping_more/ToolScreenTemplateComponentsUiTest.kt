package io.github.mobilutils.ntp_dig_ping_more

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mobilutils.ntp_dig_ping_more.history.ToolId
import io.github.mobilutils.ntp_dig_ping_more.presets.HistoryRowPresetStarButton
import io.github.mobilutils.ntp_dig_ping_more.ui.components.CollapsibleOptionsCard
import io.github.mobilutils.ntp_dig_ping_more.ui.components.CommandPreviewCard
import io.github.mobilutils.ntp_dig_ping_more.ui.components.CopyableValueRow
import io.github.mobilutils.ntp_dig_ping_more.ui.components.NextStepAction
import io.github.mobilutils.ntp_dig_ping_more.ui.components.NextStepChipsRow
import io.github.mobilutils.ntp_dig_ping_more.ui.components.OptionSummaryPill
import io.github.mobilutils.ntp_dig_ping_more.ui.components.StickyRunBar
import io.github.mobilutils.ntp_dig_ping_more.ui.components.ToolHistoryBottomSheet
import io.github.mobilutils.ntp_dig_ping_more.ui.components.ToolScreenLayout
import io.github.mobilutils.ntp_dig_ping_more.ui.components.ToolScreenTemplateTestTags
import io.github.mobilutils.ntp_dig_ping_more.ui.components.VerdictSummaryCard
import io.github.mobilutils.ntp_dig_ping_more.ui.components.VerdictTone
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.NtpDigPingMoreTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ToolScreenTemplateComponentsUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun getString(resId: Int, vararg args: Any): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(resId, *args)

    @Test
    fun toolScreenLayout_renders500ItemsAboveStickyRunBar_andAutoScrollsToSummaryKey() {
        var autoScrollTrigger by mutableStateOf<Int?>(null)
        var isRunning by mutableStateOf(false)
        var runClicks = 0
        var stopClicks = 0
        var failedClicks = 0
        val summaryKey = "summary_card_item"

        composeRule.setContent {
            NtpDigPingMoreTheme {
                val listState = rememberLazyListState()
                ToolScreenLayout(
                    lazyListState = listState,
                    autoScrollTrigger = autoScrollTrigger,
                    summaryItemKey = summaryKey,
                    stickyBottomBar = {
                        StickyRunBar(
                            idleLabel = "Run DIG",
                            isRunning = isRunning,
                            onRunClick = { runClicks++ },
                            onStopClick = { stopClicks++ },
                            progressFraction = if (isRunning) 0.5f else null,
                            progressText = if (isRunning) "5 / 10" else null,
                            secondaryLabel = "Failed (2)",
                            onSecondaryClick = { failedClicks++ },
                            secondaryIsWarning = true,
                        )
                    },
                ) {
                    items(count = 250, key = { i -> "top_$i" }) { i ->
                        Text("Row $i")
                    }
                    item(key = summaryKey) {
                        Text(
                            text = "Summary Verdict Anchor",
                            modifier = Modifier.testTag("summary_anchor"),
                        )
                    }
                    items(count = 249, key = { i -> "bottom_$i" }) { i ->
                        Text("Tail $i")
                    }
                }
            }
        }

        // StickyRunBar buttons meet 48dp minimum touch targets
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.STICKY_PRIMARY_BUTTON)
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, runClicks)

        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.STICKY_SECONDARY_BUTTON)
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, failedClicks)

        // Trigger auto-scroll to summaryItemKey at index 250 in a 500-item list
        composeRule.runOnIdle {
            isRunning = true
            autoScrollTrigger = 1
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("summary_anchor").assertIsDisplayed()

        // Running + stoppable state invokes onStopClick
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.STICKY_PRIMARY_BUTTON).performClick()
        assertEquals(1, stopClicks)
    }

    @Test
    fun verdictSummaryCard_rendersAllFourTonesInLightAndDark_andInvokesCallbacks() {
        var darkTheme by mutableStateOf(false)
        var currentTone by mutableStateOf(VerdictTone.SUCCESS)
        var copyInvoked = false
        var shareInvoked = false
        var fixInvoked = false

        composeRule.setContent {
            NtpDigPingMoreTheme(darkTheme = darkTheme) {
                VerdictSummaryCard(
                    tone = currentTone,
                    headline = "Headline ${currentTone.name}",
                    subtitle = "4 records · 23 ms · via 1.1.1.1",
                    copyText = {
                        copyInvoked = true
                        "copied verdict"
                    },
                    onShareClick = { shareInvoked = true },
                    diagnosisText = "Custom DNS timed out.",
                    fixLabel = "Switch to Auto",
                    onFixClick = { fixInvoked = true },
                )
            }
        }

        val themes = listOf(false, true)
        for (dark in themes) {
            for (tone in VerdictTone.entries) {
                composeRule.runOnIdle {
                    darkTheme = dark
                    currentTone = tone
                }
                composeRule.onNodeWithTag(ToolScreenTemplateTestTags.VERDICT_CARD).assertIsDisplayed()
                composeRule.onNodeWithText("Headline ${tone.name}").assertIsDisplayed()
            }
        }

        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.VERDICT_COPY_BUTTON)
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()
        assertTrue(copyInvoked)

        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.VERDICT_SHARE_BUTTON)
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()
        assertTrue(shareInvoked)

        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.VERDICT_FIX_BUTTON)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(fixInvoked)
    }

    @Test
    fun collapsibleOptionsCard_retainsExpandedStateAcrossRecreation_andCommandPreviewMasksSecrets() {
        val restorationTester = StateRestorationTester(composeRule)
        var copiedCommand = ""

        restorationTester.setContent {
            NtpDigPingMoreTheme {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    CollapsibleOptionsCard(
                        summaryPills = listOf(
                            OptionSummaryPill("Follow redirects"),
                            OptionSummaryPill("TLS skipped (-k)", isWarning = true),
                        ),
                    ) {
                        Text("Expanded Options Content")
                    }

                    CommandPreviewCard(
                        command = "curl -H \"Authorization: Bearer secret-xyz\" https://example.com",
                        onCopy = { copiedCommand = it },
                    )
                }
            }
        }

        // Starts collapsed with summary pills visible
        composeRule.onNodeWithText("Follow redirects").assertIsDisplayed()
        composeRule.onNodeWithText("TLS skipped (-k)").assertIsDisplayed()
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.OPTIONS_BODY).assertDoesNotExist()

        // Expand options
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.OPTIONS_HEADER)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.onNodeWithText("Expanded Options Content").assertIsDisplayed()

        // Simulate Activity recreation -> stays expanded via rememberSaveable
        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithText("Expanded Options Content").assertIsDisplayed()

        // CommandPreviewCard masks secrets by default and copies masked text
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.COMMAND_PREVIEW_COPY_BUTTON)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(copiedCommand.contains(SensitiveHeaderHelper.MASK))
        assertFalse(copiedCommand.contains("secret-xyz"))

        // Toggle reveal -> copies revealed text
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.COMMAND_PREVIEW_REVEAL_BUTTON)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.COMMAND_PREVIEW_COPY_BUTTON)
            .performClick()
        assertTrue(copiedCommand.contains("secret-xyz"))
    }

    @Test
    fun historyBottomSheet_nextStepChips_andCopyableValueRow_meetTouchTargetsAndCallbacks() {
        var showSheet by mutableStateOf(true)
        var cleared = false
        var replayedEntry: String? = null
        var seeAllClicked = false
        var navigatedTo: Triple<ToolId, String, Boolean>? = null
        var copiedRowValue = ""

        composeRule.setContent {
            val snackbarHostState = remember { SnackbarHostState() }
            NtpDigPingMoreTheme {
                CompositionLocalProvider(LocalAppSnackbarHostState provides snackbarHostState) {
                    Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }) { padding ->
                        Column(
                            modifier = Modifier.padding(padding),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            NextStepChipsRow(
                                actions = listOf(
                                    NextStepAction(ToolId.PING, "Ping 1.1.1.1", "1.1.1.1"),
                                    NextStepAction(ToolId.CURL, "Curl example.com", "https://example.com"),
                                ),
                                onNavigateToTool = { tool, target, autoRun ->
                                    navigatedTo = Triple(tool, target, autoRun)
                                },
                            )
                            CopyableValueRow(
                                label = "IPv6 Address",
                                value = "2606:2800:0220:0001:0248:1893:25c8:1946",
                                monospaceValue = true,
                                onCopied = { copiedRowValue = it },
                            )
                        }

                        if (showSheet) {
                            ToolHistoryBottomSheet(
                                title = "DIG History",
                                entries = listOf("example.com", "cloudflare.com"),
                                onClearHistory = { cleared = true },
                                onDismiss = { showSheet = false },
                                onReplayClick = { replayedEntry = it },
                                onSeeAllInActivity = { seeAllClicked = true },
                                leadingContent = { entry -> Text(entry) },
                                trailingContent = {
                                    HistoryRowPresetStarButton(
                                        isSavedAsPreset = false,
                                        onClick = {},
                                    )
                                },
                            )
                        }
                    }
                }
            }
        }

        // Verify History Bottom Sheet touch targets, replay, clear confirm, and See all in Activity
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.HISTORY_SHEET).assertIsDisplayed()
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.HISTORY_CLEAR_BUTTON)
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        // Confirmation dialog appears and confirms clear
        composeRule.onNodeWithText(getString(R.string.history_clear_confirm_title)).assertIsDisplayed()
        composeRule.onNodeWithText(getString(R.string.common_btn_cancel)).performClick()
        assertFalse(cleared)

        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.HISTORY_CLEAR_BUTTON).performClick()
        composeRule.onNodeWithText(getString(R.string.history_clear_confirm_title)).assertIsDisplayed()
        composeRule.onAllNodes(androidx.compose.ui.test.hasText(getString(R.string.common_btn_clear)))[1]
            .performClick()
        assertTrue(cleared)

        // Replay button callback
        composeRule.onAllNodes(
            androidx.compose.ui.test.hasContentDescription(getString(R.string.tool_history_cd_replay))
        )[0].assertHeightIsAtLeast(48.dp).performClick()
        assertEquals("example.com", replayedEntry)

        // See all runs in Activity closes sheet and triggers callback
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.HISTORY_SEE_ALL_BUTTON)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(seeAllClicked)
        assertFalse(showSheet)

        // NextStepChipsRow passes tool, target, autoRun = true
        composeRule.onNodeWithText("Ping 1.1.1.1")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(Triple(ToolId.PING, "1.1.1.1", true), navigatedTo)

        // CopyableValueRow copies value and posts snackbar
        composeRule.onNodeWithTag(ToolScreenTemplateTestTags.COPYABLE_VALUE_ROW)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals("2606:2800:0220:0001:0248:1893:25c8:1946", copiedRowValue)
        composeRule.onNodeWithText(getString(R.string.common_copied_value, "IPv6 Address"))
            .assertIsDisplayed()
    }
}
