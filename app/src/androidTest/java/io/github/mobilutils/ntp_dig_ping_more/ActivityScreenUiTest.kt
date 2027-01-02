package io.github.mobilutils.ntp_dig_ping_more

import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mobilutils.ntp_dig_ping_more.history.RunOutcome
import io.github.mobilutils.ntp_dig_ping_more.history.RunRecord
import io.github.mobilutils.ntp_dig_ping_more.history.ToolId
import io.github.mobilutils.ntp_dig_ping_more.navigation.ActivityScreenContent
import io.github.mobilutils.ntp_dig_ping_more.navigation.ActivitySegment
import io.github.mobilutils.ntp_dig_ping_more.navigation.ActivityTestTags
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.NtpDigPingMoreTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ActivityScreenUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleRuns(): List<RunRecord> {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        return listOf(
            RunRecord(
                id = "1",
                tool = ToolId.DIG,
                timestampRaw = "today",
                epochMillis = today.atTime(9, 0).atZone(zone).toInstant().toEpochMilli(),
                target = "ok.example.com",
                summary = "Resolved (A)",
                outcome = RunOutcome.SUCCESS,
                rerunTargetArg = "ok.example.com",
            ),
            RunRecord(
                id = "2",
                tool = ToolId.HTTPS_CERT,
                timestampRaw = "yesterday",
                epochMillis = today.minusDays(1).atTime(15, 0).atZone(zone).toInstant().toEpochMilli(),
                target = "expired.example.com",
                summary = "Expired",
                outcome = RunOutcome.FAILURE,
                rerunTargetArg = "expired.example.com",
            ),
        )
    }

    @Test
    fun segmentToggle_andFailuresFilter_workCleanly() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.setContent {
            NtpDigPingMoreTheme {
                ActivityScreenContent(
                    runs = sampleRuns(),
                    initialSegment = ActivitySegment.RUNS,
                    logsContent = { Text("LOGS_PLACEHOLDER") },
                )
            }
        }

        // Default segment is Runs showing Today & Yesterday entries
        composeRule.onNodeWithTag(ActivityTestTags.SEGMENT_RUNS).assertIsSelected()
        composeRule.onNodeWithText(context.getString(R.string.activity_group_today)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.activity_group_yesterday)).assertIsDisplayed()
        composeRule.onNodeWithText("ok.example.com").assertIsDisplayed()
        composeRule.onNodeWithText("expired.example.com").assertIsDisplayed()

        // Filter to Failures only -> hides ok.example.com
        composeRule.onNodeWithTag(ActivityTestTags.FILTER_FAILURES).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("ok.example.com").assertDoesNotExist()
        composeRule.onNodeWithText("expired.example.com").assertIsDisplayed()

        // Switch to App logs segment
        composeRule.onNodeWithTag(ActivityTestTags.SEGMENT_LOGS).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ActivityTestTags.SEGMENT_LOGS).assertIsSelected()
        composeRule.onNodeWithText("LOGS_PLACEHOLDER").assertIsDisplayed()
    }

    @Test
    fun clearAllHistory_requiresConfirmationDialog() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var cleared = false

        composeRule.setContent {
            NtpDigPingMoreTheme {
                ActivityScreenContent(
                    runs = sampleRuns(),
                    onClearAllHistories = { cleared = true },
                )
            }
        }

        composeRule.onNodeWithTag(ActivityTestTags.CLEAR_HISTORY_BUTTON).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(context.getString(R.string.settings_clear_all_histories_confirm_title))
            .assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.common_btn_clear)).performClick()
        composeRule.waitForIdle()
        assertTrue(cleared)
    }

    @Test
    fun appLogsDeepLink_opensActivityPreSelectedOnLogsWithProxyCategory() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.setContent {
            NtpDigPingMoreTheme {
                io.github.mobilutils.ntp_dig_ping_more.navigation.ActivityScreen(
                    initialSegment = ActivitySegment.LOGS,
                    initialLogsCategory = io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory.PROXY,
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ActivityTestTags.SEGMENT_LOGS).assertIsSelected()
        composeRule.onNodeWithText(context.getString(R.string.logs_btn_share)).assertIsDisplayed()
    }
}
