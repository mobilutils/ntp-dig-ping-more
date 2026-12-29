package io.github.mobilutils.ntp_dig_ping_more

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * End-to-end instrumented tests for Bulk Actions intent lifecycle (issue #211):
 * - Cold launch via `file://` URI + `auto_run=true` executes offline commands and auto-saves.
 * - `recreate()` (rotation / locale change) and revisiting `More → Bulk Actions` never replay
 *   a previously consumed intent.
 * - Warm relaunch delivered via `singleTop` + `onNewIntent` cancels an in-flight batch and runs
 *   the new batch without requiring `am force-stop`.
 * - Tapping Stop during an `auto_run` `sleep` batch immediately cancels execution and records
 *   `CANCELLED` results.
 */
@RunWith(AndroidJUnit4::class)
class BulkActionsIntentLifecycleUiTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private lateinit var testDir: File
    private lateinit var runningMarker: File
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        PendingBulkIntentLaunchStore.clear()
        testDir = File(context.filesDir, "bulk_intent_ui_test_${System.nanoTime()}").apply { mkdirs() }
        runningMarker = File(context.filesDir, ".running-tasks")
        runningMarker.delete()
    }

    @After
    fun tearDown() {
        scenario?.close()
        scenario = null
        PendingBulkIntentLaunchStore.clear()
        runningMarker.delete()
        testDir.deleteRecursively()
    }

    private fun writeConfig(name: String, json: String): File =
        File(testDir, name).apply { writeText(json, Charsets.UTF_8) }

    private fun bulkLaunchIntent(configFile: File, autoRun: Boolean = true): Intent {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        return Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.fromFile(configFile)
            putExtra(PendingBulkIntentLaunchStore.EXTRA_AUTO_RUN, autoRun)
        }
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
    fun coldLaunchAutoRun_executesBatch_andDoesNotReplayOnRecreateOrRevisit() {
        val outFile = File(testDir, "cold_output.txt")
        val configFile = writeConfig(
            name = "cold_auto.json",
            json = """
                {
                  "output-file": "${outFile.absolutePath}",
                  "run": {
                    "marker": "comment 'cold_run_ok'"
                  }
                }
            """.trimIndent(),
        )

        scenario = ActivityScenario.launch(bulkLaunchIntent(configFile, autoRun = true))

        val loadedLabel = activityString(R.string.bulk_config_loaded_with_name, "cold_auto.json")
        val runLabel = activityString(R.string.bulk_btn_run)

        waitForText(loadedLabel)
        waitForText("cold_run_ok", substring = true)
        waitForText(runLabel)
        waitUntilCondition { outFile.exists() && outFile.readText(Charsets.UTF_8).contains("cold_run_ok") }
        waitUntilCondition { !runningMarker.exists() }

        // Replace output with a sentinel so any unexpected replay is detected immediately
        val sentinel = "SENTINEL_MUST_NOT_BE_OVERWRITTEN"
        outFile.writeText(sentinel, Charsets.UTF_8)

        // Simulate rotation / locale change via Activity recreate()
        scenario!!.recreate()
        composeRule.waitForIdle()
        Thread.sleep(800L)
        assertEquals(
            "Output file must not be rewritten after Activity recreate()",
            sentinel,
            outFile.readText(Charsets.UTF_8),
        )

        // Navigate away to NTP Check, then revisit More -> Bulk Actions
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
        Thread.sleep(800L)

        assertEquals(
            "Output file must not be rewritten when revisiting More -> Bulk Actions",
            sentinel,
            outFile.readText(Charsets.UTF_8),
        )
        assertFalse("No active .running-tasks marker expected after idle revisit", runningMarker.exists())
    }

    @Test
    fun warmNewIntent_whileBatchRunning_cancelsPreviousAndRunsNewBatch() {
        val slowOut = File(testDir, "slow_output.txt")
        val fastOut = File(testDir, "fast_output.txt")
        val slowConfig = writeConfig(
            name = "slow_batch.json",
            json = """
                {
                  "output-file": "${slowOut.absolutePath}",
                  "run": {
                    "slow_sleep": "sleep 30"
                  }
                }
            """.trimIndent(),
        )
        val fastConfig = writeConfig(
            name = "fast_batch.json",
            json = """
                {
                  "output-file": "${fastOut.absolutePath}",
                  "run": {
                    "fast_marker": "comment 'warm_replacement_ok'"
                  }
                }
            """.trimIndent(),
        )

        scenario = ActivityScenario.launch(bulkLaunchIntent(slowConfig, autoRun = true))
        lateinit var initialActivity: MainActivity
        scenario!!.onActivity { initialActivity = it }

        val slowLoaded = activityString(R.string.bulk_config_loaded_with_name, "slow_batch.json")
        val stopLabel = activityString(R.string.bulk_btn_stop)
        val fastLoaded = activityString(R.string.bulk_config_loaded_with_name, "fast_batch.json")
        val runLabel = activityString(R.string.bulk_btn_run)

        // Wait until slow batch is actively executing sleep 30
        waitForText(slowLoaded)
        waitForText(stopLabel)
        waitUntilCondition { runningMarker.exists() }

        // Deliver warm intent WITHOUT FLAG_ACTIVITY_SINGLE_TOP to verify manifest launchMode="singleTop"
        scenario!!.onActivity { activity ->
            activity.startActivity(bulkLaunchIntent(fastConfig, autoRun = true))
        }

        // Fast batch must supersede slow batch on the same MainActivity instance
        waitForText(fastLoaded, timeoutMs = 10_000L)
        waitForText("warm_replacement_ok", substring = true, timeoutMs = 10_000L)
        waitForText(runLabel, timeoutMs = 10_000L)
        waitUntilCondition { fastOut.exists() && fastOut.readText(Charsets.UTF_8).contains("warm_replacement_ok") }
        waitUntilCondition { !runningMarker.exists() }

        scenario!!.onActivity { current ->
            assertSame("Expected manifest singleTop to reuse the same MainActivity instance", initialActivity, current)
        }
        assertFalse("Superseded slow batch must not auto-save its output file", slowOut.exists())
        assertTrue(
            "Fast batch config must remain active after superseding slow batch",
            composeRule.onAllNodesWithText(fastLoaded).fetchSemanticsNodes().isNotEmpty(),
        )

        // onNewIntent replaced Activity.intent with fast_batch.json (sanitized), so finish directly
        // instead of letting ActivityScenario.close() wait on filterEquals(slow_batch.json).
        scenario!!.onActivity { it.finish() }
        waitUntilCondition { initialActivity.isDestroyed }
        scenario = null
    }

    @Test
    fun autoRunLongSleep_stopButtonCancelsImmediatelyAndRecordsCancelled() {
        val stopOut = File(testDir, "stop_output.txt")
        val configFile = writeConfig(
            name = "stop_batch.json",
            json = """
                {
                  "output-file": "${stopOut.absolutePath}",
                  "run": {
                    "sleep_cmd": "sleep 30",
                    "after_stop": "comment 'should_not_run'"
                  }
                }
            """.trimIndent(),
        )

        scenario = ActivityScenario.launch(bulkLaunchIntent(configFile, autoRun = true))

        val loadedLabel = activityString(R.string.bulk_config_loaded_with_name, "stop_batch.json")
        val stopLabel = activityString(R.string.bulk_btn_stop)
        val runLabel = activityString(R.string.bulk_btn_run)
        val cancelledMessage = activityString(R.string.bulk_cmd_cancelled)

        waitForText(loadedLabel)
        waitForText(stopLabel)
        waitUntilCondition { runningMarker.exists() }

        val stoppedAtMs = System.currentTimeMillis()
        composeRule.onNodeWithText(stopLabel).performScrollTo().performClick()

        // Must cancel promptly (well under the 30s sleep duration)
        waitForText(runLabel, timeoutMs = 5_000L)
        val elapsedMs = System.currentTimeMillis() - stoppedAtMs
        assertTrue("Expected Stop to cancel promptly (< 5s), took ${elapsedMs}ms", elapsedMs < 5_000L)

        waitForText(cancelledMessage, timeoutMs = 5_000L)
        composeRule.onAllNodesWithText(cancelledMessage).fetchSemanticsNodes().let { nodes ->
            assertTrue("Expected cancelled result rows to be rendered", nodes.isNotEmpty())
        }
        waitUntilCondition { stopOut.exists() && stopOut.readText(Charsets.UTF_8).contains("Status: CANCELLED") }
        waitUntilCondition { !runningMarker.exists() }

        val report = stopOut.readText(Charsets.UTF_8)
        assertTrue("Expected CANCELLED status in report:\n$report", report.contains("Status: CANCELLED"))
        assertTrue("Expected after_stop to be recorded as cancelled:\n$report", report.contains("[2] after_stop:"))
        assertFalse("Subsequent comment must not execute after Stop:\n$report", report.contains("// after_stop:"))
    }
}
