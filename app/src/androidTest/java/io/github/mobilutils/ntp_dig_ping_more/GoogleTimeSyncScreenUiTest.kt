package io.github.mobilutils.ntp_dig_ping_more

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.NtpDigPingMoreTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GoogleTimeSyncScreenUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeGoogleTimeSyncRepository(
        var responder: (String) -> GoogleTimeSyncResult,
    ) : GoogleTimeSyncRepository() {
        val requestedUrls = mutableListOf<String>()

        override suspend fun fetchGoogleTime(
            url: String,
            addressFamily: DnsAddressFamily,
            timeoutMs: Long?,
        ): GoogleTimeSyncResult {
            requestedUrls.add(url)
            return responder(url)
        }
    }

    private fun createIsolatedHistoryStore(name: String): GoogleTimeSyncHistoryStore {
        val dir = tempFolder.newFolder(name)
        val ds = PreferenceDataStoreFactory.create { dir.resolve("gts_history.preferences_pb") }
        return GoogleTimeSyncHistoryStore(ds)
    }

    private fun readClipboard(context: Context): String? {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        return clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
    }

    private fun sampleSuccess(): GoogleTimeSyncResult.Success =
        GoogleTimeSyncResult.Success(
            data = TimeSyncResult(
                serverTimeMillis = 1_767_150_000_000L,
                rttMillis = 36L,
                offsetMillis = 42L,
                correctedServerTimeMillis = 1_767_150_000_018L,
                requestTimestamp = 1_767_149_999_940L,
                responseTimestamp = 1_767_149_999_976L,
                resolvedIp = "142.250.185.14",
            ),
        )

    @Test
    fun urlField_supportsEditingAndClearing() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fakeRepo = FakeGoogleTimeSyncRepository { sampleSuccess() }
        val vm = GoogleTimeSyncViewModel(
            repository = fakeRepo,
            historyStore = createIsolatedHistoryStore("gts-url"),
            settingsRepository = SettingsRepository(context),
            context = context,
        )

        composeRule.setContent {
            NtpDigPingMoreTheme(darkTheme = false) {
                GoogleTimeSyncScreen(vm = vm)
            }
        }

        // Default URL is shown
        composeRule.onNodeWithText(GoogleTimeSyncRepository.DEFAULT_URL).assertIsDisplayed()

        // Edit URL
        composeRule.onNodeWithText(context.getString(R.string.google_time_sync_label_url))
            .performTextReplacement("https://custom.example/time")
        composeRule.waitForIdle()
        assertEquals("https://custom.example/time", vm.url.value)
        composeRule.onNodeWithText("https://custom.example/time").assertIsDisplayed()

        // Clear URL via trailing icon button
        composeRule.onNodeWithContentDescription(
            context.getString(R.string.google_time_sync_cd_clear_url),
        ).performClick()
        composeRule.waitForIdle()
        assertEquals("", vm.url.value)
    }

    @Test
    fun syncSuccess_rendersResultCardAndCopyOffsetButtonCopiesToClipboard() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fakeRepo = FakeGoogleTimeSyncRepository { sampleSuccess() }
        val vm = GoogleTimeSyncViewModel(
            repository = fakeRepo,
            historyStore = createIsolatedHistoryStore("gts-success"),
            settingsRepository = SettingsRepository(context),
            context = context,
        )

        composeRule.setContent {
            NtpDigPingMoreTheme(darkTheme = false) {
                GoogleTimeSyncScreen(vm = vm)
            }
        }

        composeRule.onNodeWithText(context.getString(R.string.google_time_sync_btn_sync)).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText(
                context.getString(R.string.google_time_sync_status_success),
            ).fetchSemanticsNodes().isNotEmpty()
        }

        assertEquals(listOf(GoogleTimeSyncRepository.DEFAULT_URL), fakeRepo.requestedUrls)
        composeRule.onNodeWithText(context.getString(R.string.google_time_sync_status_success))
            .assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.google_time_sync_result_rtt_format, 36L))
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("142.250.185.14").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.google_time_sync_result_offset_format, "+", 42L))
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.google_time_sync_offset_behind))
            .performScrollTo()
            .assertIsDisplayed()

        // Tap Copy Offset button and verify clipboard + button confirmation text
        val copyLabel = context.getString(R.string.google_time_sync_copy_offset_format, "+", 42L)
        composeRule.onNodeWithText(copyLabel).performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            assertEquals("+42 ms", readClipboard(context))
        }
        composeRule.onNodeWithText(context.getString(R.string.google_time_sync_copied))
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun syncError_rendersErrorCardAndRetrySucceeds() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fakeRepo = FakeGoogleTimeSyncRepository { url ->
            GoogleTimeSyncResult.HttpError(code = 503, host = url)
        }
        val vm = GoogleTimeSyncViewModel(
            repository = fakeRepo,
            historyStore = createIsolatedHistoryStore("gts-error"),
            settingsRepository = SettingsRepository(context),
            context = context,
        )

        composeRule.setContent {
            NtpDigPingMoreTheme(darkTheme = false) {
                GoogleTimeSyncScreen(vm = vm)
            }
        }

        composeRule.onNodeWithText(context.getString(R.string.google_time_sync_btn_sync)).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText(
                context.getString(R.string.google_time_sync_status_failed),
            ).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithText(context.getString(R.string.google_time_sync_error_http, 503))
            .assertIsDisplayed()

        // Flip fake to succeed and tap Retry
        fakeRepo.responder = { sampleSuccess() }
        composeRule.onNodeWithText(context.getString(R.string.common_btn_retry))
            .performScrollTo()
            .performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText(
                context.getString(R.string.google_time_sync_status_success),
            ).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(2, fakeRepo.requestedUrls.size)
        composeRule.onNodeWithText(context.getString(R.string.google_time_sync_status_success))
            .assertIsDisplayed()
    }
}
