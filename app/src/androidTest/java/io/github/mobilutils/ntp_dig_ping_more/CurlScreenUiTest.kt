package io.github.mobilutils.ntp_dig_ping_more

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.NtpDigPingMoreTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CurlScreenUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeCurlRepository(
        private val responder: (CurlRequest) -> CurlResult,
    ) : CurlRepository() {
        val requests = mutableListOf<CurlRequest>()

        override suspend fun execute(request: CurlRequest): CurlResult {
            requests.add(request)
            return responder(request)
        }
    }

    private fun createIsolatedHistoryStore(name: String): CurlHistoryStore {
        val dir = tempFolder.newFolder(name)
        val ds = PreferenceDataStoreFactory.create { dir.resolve("curl_history.preferences_pb") }
        return CurlHistoryStore(ds)
    }

    @Test
    fun formStateAndPseudoCommandPreview_updateWithTargetAndOptions() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fakeRepo = FakeCurlRepository { CurlResult(emptyList(), httpStatus = 200) }
        val vm = CurlViewModel(
            repository = fakeRepo,
            historyStore = createIsolatedHistoryStore("curl-form"),
            settingsRepository = null,
            defaultUserAgent = "ntp_dig_ping_more/4.14",
        )

        composeRule.setContent {
            NtpDigPingMoreTheme(darkTheme = false) {
                CurlScreen(vm = vm)
            }
        }

        // Default target is populated and reflected in command preview
        composeRule.onNodeWithText(CurlViewModel.DEFAULT_TARGET).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.curl_pseudo_cmd_label)).assertIsDisplayed()
        composeRule.onNodeWithText("https://${CurlViewModel.DEFAULT_TARGET}", substring = true)
            .assertIsDisplayed()

        // Update target
        composeRule.onNodeWithText(context.getString(R.string.curl_label_target))
            .performTextReplacement("api.example.com/health")
        composeRule.waitForIdle()
        assertEquals("api.example.com/health", vm.target.value)
        composeRule.onNodeWithText("https://api.example.com/health", substring = true)
            .assertIsDisplayed()

        // Toggle -v via Options dropdown and verify live command preview updates
        composeRule.onNodeWithText(context.getString(R.string.curl_options_label)).performClick()
        composeRule.onNodeWithText("-v").performClick()
        composeRule.waitForIdle()
        assertTrue(vm.verbose.value)
        assertTrue(vm.pseudoCommand.value.contains("-v"))
        composeRule.onNodeWithText("curl -v", substring = true).assertIsDisplayed()
    }

    @Test
    fun sensitiveHeader_masksByDefaultInCommandPreview_andRevealsOnToggle() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val secret = "super-secret-token-123"
        val revealCd = context.getString(R.string.curl_cd_reveal_headers)
        val hideCd = context.getString(R.string.curl_cd_hide_headers)
        val fakeRepo = FakeCurlRepository { CurlResult(emptyList(), httpStatus = 200) }
        val vm = CurlViewModel(
            repository = fakeRepo,
            historyStore = createIsolatedHistoryStore("curl-sensitive"),
            settingsRepository = null,
            defaultUserAgent = "ntp_dig_ping_more/4.14",
        )

        composeRule.setContent {
            NtpDigPingMoreTheme(darkTheme = false) {
                CurlScreen(vm = vm)
            }
        }

        // Expand Advanced section and enter a sensitive Authorization header
        composeRule.onNodeWithText(context.getString(R.string.curl_advanced_title)).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(context.getString(R.string.curl_label_headers))
            .performTextInput("Authorization: Bearer $secret")
        composeRule.waitForIdle()

        // Plaintext secret must NOT appear in either the masked headers field or pseudo-command preview
        composeRule.onAllNodesWithText(SensitiveHeaderHelper.MASK, substring = true).assertCountEquals(2)
        composeRule.onNodeWithText(secret, substring = true).assertDoesNotExist()

        // Both the headers field and pseudo-command bar expose Reveal toggles
        composeRule.onAllNodesWithContentDescription(revealCd).assertCountEquals(2)

        // Tap Reveal on the pseudo-command bar (second toggle) -> plaintext appears in preview
        composeRule.onAllNodesWithContentDescription(revealCd)[1].performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Authorization: Bearer $secret", substring = true)
            .assertIsDisplayed()
        composeRule.onNodeWithContentDescription(hideCd).assertIsDisplayed()

        // Tap Hide -> masked again in both nodes
        composeRule.onNodeWithContentDescription(hideCd).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(secret, substring = true).assertDoesNotExist()
        composeRule.onAllNodesWithText(SensitiveHeaderHelper.MASK, substring = true).assertCountEquals(2)
    }

    @Test
    fun runCurl_rendersDoneOutputCardAndHistoryFromFakeRepository() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fakeRepo = FakeCurlRepository {
            CurlResult(
                lines = listOf(
                    CurlLine(CurlLineKind.RESP, "< HTTP/1.1 200 OK"),
                    CurlLine(CurlLineKind.BODY, "hello-curl-ui"),
                ),
                httpStatus = 200,
                curlExitCode = 0,
                durationMs = 42L,
            )
        }
        val vm = CurlViewModel(
            repository = fakeRepo,
            historyStore = createIsolatedHistoryStore("curl-run"),
            settingsRepository = null,
            defaultUserAgent = "ntp_dig_ping_more/4.14",
        )

        composeRule.setContent {
            NtpDigPingMoreTheme(darkTheme = false) {
                CurlScreen(vm = vm)
            }
        }

        composeRule.onNodeWithText(context.getString(R.string.curl_btn_run)).performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("HTTP 200").fetchSemanticsNodes().isNotEmpty()
        }

        assertEquals(1, fakeRepo.requests.size)
        // Output card status chip + history row status chip both show "HTTP 200"
        composeRule.onAllNodesWithText("HTTP 200").assertCountEquals(2)
        composeRule.onAllNodesWithText("HTTP 200")[0].assertIsDisplayed()
        composeRule.onNodeWithText("42 ms").assertIsDisplayed()
        composeRule.onNode(hasScrollToIndexAction())
            .performScrollToNode(hasText("hello-curl-ui", substring = true))
        composeRule.onNodeWithText("hello-curl-ui", substring = true).assertIsDisplayed()
        composeRule.onNode(hasScrollToIndexAction())
            .performScrollToNode(hasText(context.getString(R.string.curl_history_title)))
        composeRule.onNodeWithText(context.getString(R.string.curl_history_title)).assertIsDisplayed()
        composeRule.onAllNodesWithContentDescription(context.getString(R.string.common_cd_copy))
            .fetchSemanticsNodes().isNotEmpty().let { assertTrue(it) }
    }
}
