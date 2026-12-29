package io.github.mobilutils.ntp_dig_ping_more

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mobilutils.ntp_dig_ping_more.presets.PendingBulkLaunchStore
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfigRepository
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * End-to-end instrumented Compose UI tests for MDM `bulk_actions_auto_run` startup execution
 * (issue #210):
 * - Cold launch with MDM `bulk_actions_json` + `bulk_actions_auto_run = true` automatically
 *   navigates from `AppRoot` to `BulkActionsScreen`, shows clear MDM attribution
 *   (`"Running MDM-configured diagnostics"` while running and `"MDM-configured diagnostics completed"`
 *   upon completion), executes the batch, and does not replay on `recreate()` or manual tab visits.
 * - Live MDM policy update with a new `bulk_actions_json` revision navigates back to
 *   `BulkActionsScreen` and runs the updated batch once.
 * - Explicit ADB `Intent` launch (`file://` URI + `auto_run = true`) takes precedence over MDM
 *   startup auto-run without clobbering.
 */
@RunWith(AndroidJUnit4::class)
class MdmBulkActionsStartupUiTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private lateinit var testDir: File
    private lateinit var runningMarker: File
    private var scenario: ActivityScenario<MainActivity>? = null

    @Volatile
    private var activeMdmBundle: Bundle = Bundle()

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        PendingBulkIntentLaunchStore.clear()
        PendingBulkLaunchStore.consume()
        PendingMdmBulkAutoRunStore.clear()
        activeMdmBundle = Bundle()
        ManagedConfigRepository.restrictionsBundleOverride = { activeMdmBundle }
        testDir = File(context.filesDir, "mdm_bulk_ui_test_${System.nanoTime()}").apply { mkdirs() }
        runningMarker = File(context.filesDir, ".running-tasks")
        runningMarker.delete()
    }

    @After
    fun tearDown() {
        scenario?.close()
        scenario = null
        ManagedConfigRepository.restrictionsBundleOverride = null
        PendingBulkIntentLaunchStore.clear()
        PendingBulkLaunchStore.consume()
        PendingMdmBulkAutoRunStore.clear()
        runningMarker.delete()
        testDir.deleteRecursively()
    }

    private fun mdmAutoRunBundle(json: String, autoRun: Boolean = true): Bundle =
        Bundle().apply {
            putString("bulk_actions_json", json)
            putBoolean("bulk_actions_auto_run", autoRun)
        }

    private fun activityString(resId: Int, vararg args: Any): String {
        var value = ""
        scenario!!.onActivity { activity ->
            value = if (args.isEmpty()) activity.getString(resId) else activity.getString(resId, *args)
        }
        return value
    }

    private fun waitUntilCondition(timeoutMs: Long = 10_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return
            Thread.sleep(100L)
        }
        assertTrue("Condition was not satisfied within ${timeoutMs}ms", predicate())
    }

    private fun waitForText(text: String, substring: Boolean = false, timeoutMs: Long = 10_000L) {
        composeRule.waitUntil(timeoutMs) {
            composeRule.onAllNodesWithText(text, substring = substring)
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun coldStartupWithMdmAutoRun_navigatesToBulkActions_showsMdmIndicator_runsOnce_andReRunsOnLiveRevisionChange() {
        val outV1 = File(testDir, "mdm_v1_out.txt")
        val outV2 = File(testDir, "mdm_v2_out.txt")
        val mdmJsonV1 = """
            {
              "output-file": "${outV1.absolutePath}",
              "run": {
                "hold": "sleep 2",
                "marker_v1": "comment 'mdm_startup_v1_ok'"
              }
            }
        """.trimIndent()

        activeMdmBundle = mdmAutoRunBundle(mdmJsonV1, autoRun = true)

        // Plain launcher intent (no file:// URI, no auto_run extra)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val launcherIntent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        scenario = ActivityScenario.launch(launcherIntent)

        val runningBannerText = activityString(R.string.bulk_mdm_running_indicator)
        val completedBannerText = activityString(R.string.bulk_mdm_completed_indicator)

        // Verify AppRoot navigated to BulkActionsScreen and shows "Running MDM-configured diagnostics"
        waitForText(runningBannerText, timeoutMs = 10_000L)
        assertTrue(
            composeRule.onAllNodesWithTag("bulk_mdm_attribution_banner")
                .fetchSemanticsNodes().isNotEmpty()
        )

        // Wait for batch completion and MDM completion attribution
        waitForText("mdm_startup_v1_ok", substring = true, timeoutMs = 10_000L)
        waitForText(completedBannerText, timeoutMs = 10_000L)
        waitUntilCondition { outV1.exists() && outV1.readText(Charsets.UTF_8).contains("mdm_startup_v1_ok") }
        waitUntilCondition { !runningMarker.exists() }

        // Guard output file with sentinel to detect any accidental replay
        val sentinel = "MDM_V1_SENTINEL_DO_NOT_OVERWRITE"
        outV1.writeText(sentinel, Charsets.UTF_8)

        // Activity recreate() must not replay the already-executed MDM revision
        scenario!!.recreate()
        composeRule.waitForIdle()
        Thread.sleep(700L)
        assertEquals(sentinel, outV1.readText(Charsets.UTF_8))

        // Navigate away to NTP Check, then manually revisit More -> Bulk Actions
        val ntpLabel = activityString(R.string.nav_ntp_check)
        val moreLabel = activityString(R.string.nav_more)
        val bulkNavLabel = activityString(R.string.nav_bulk_actions)

        composeRule.onNodeWithText(ntpLabel).performClick()
        waitForText(activityString(R.string.ntp_label_server_address))

        composeRule.onNode(
            hasText(moreLabel) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab),
        ).performClick()
        composeRule.waitForIdle()
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText(bulkNavLabel))
        waitForText(bulkNavLabel)
        composeRule.onNodeWithText(bulkNavLabel).performClick()
        waitForText(activityString(R.string.bulk_btn_load_config))
        Thread.sleep(700L)
        assertEquals("Revisiting More -> Bulk Actions must not replay MDM auto-run", sentinel, outV1.readText(Charsets.UTF_8))

        // Switch back to NTP Check and push a live MDM policy revision update -> must auto-navigate & run v2 once
        composeRule.onNodeWithText(ntpLabel).performClick()
        waitForText(activityString(R.string.ntp_label_server_address))

        val mdmJsonV2 = """
            {
              "output-file": "${outV2.absolutePath}",
              "run": {
                "marker_v2": "comment 'mdm_live_v2_ok'"
              }
            }
        """.trimIndent()
        activeMdmBundle = mdmAutoRunBundle(mdmJsonV2, autoRun = true)
        scenario!!.onActivity {
            ManagedConfigRepository.notifyRestrictionsChangedForTesting()
        }

        waitForText("mdm_live_v2_ok", substring = true, timeoutMs = 10_000L)
        waitForText(completedBannerText, timeoutMs = 10_000L)
        waitUntilCondition { outV2.exists() && outV2.readText(Charsets.UTF_8).contains("mdm_live_v2_ok") }
    }

    @Test
    fun explicitAdbIntentLaunch_onMdmAutoRunDevice_takesPrecedenceOverMdmPolicy() {
        val mdmOut = File(testDir, "mdm_suppressed.txt")
        val intentOut = File(testDir, "intent_expected.txt")
        activeMdmBundle = mdmAutoRunBundle(
            json = """
                {
                  "output-file": "${mdmOut.absolutePath}",
                  "run": {
                    "mdm_marker": "comment 'mdm_should_be_suppressed'"
                  }
                }
            """.trimIndent(),
            autoRun = true,
        )

        val intentConfigFile = File(testDir, "explicit_intent.json").apply {
            writeText(
                """
                    {
                      "output-file": "${intentOut.absolutePath}",
                      "run": {
                        "intent_marker": "comment 'explicit_intent_won'"
                      }
                    }
                """.trimIndent(),
                Charsets.UTF_8,
            )
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val explicitIntent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.fromFile(intentConfigFile)
            putExtra(PendingBulkIntentLaunchStore.EXTRA_AUTO_RUN, true)
        }

        scenario = ActivityScenario.launch(explicitIntent)

        waitForText("explicit_intent_won", substring = true, timeoutMs = 10_000L)
        waitUntilCondition { intentOut.exists() && intentOut.readText(Charsets.UTF_8).contains("explicit_intent_won") }
        waitUntilCondition { !runningMarker.exists() }
        Thread.sleep(500L)

        assertFalse("Suppressed MDM startup policy must not write output when launched via explicit ADB intent", mdmOut.exists())
        assertTrue(
            "MDM attribution banner must not appear for an explicit local file intent run",
            composeRule.onAllNodesWithTag("bulk_mdm_attribution_banner").fetchSemanticsNodes().isEmpty(),
        )
    }
}
