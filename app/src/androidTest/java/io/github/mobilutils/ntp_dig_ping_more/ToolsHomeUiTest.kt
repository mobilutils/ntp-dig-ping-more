package io.github.mobilutils.ntp_dig_ping_more

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasTestTag
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mobilutils.ntp_dig_ping_more.history.RunOutcome
import io.github.mobilutils.ntp_dig_ping_more.history.RunRecord
import io.github.mobilutils.ntp_dig_ping_more.history.ToolId
import io.github.mobilutils.ntp_dig_ping_more.navigation.SettingsDestinationAnchor
import io.github.mobilutils.ntp_dig_ping_more.navigation.ToolsHomeContent
import io.github.mobilutils.ntp_dig_ping_more.navigation.ToolsHomeTestTags
import io.github.mobilutils.ntp_dig_ping_more.navigation.ToolsHomeUiState
import io.github.mobilutils.ntp_dig_ping_more.navigation.ToolsSearchIndex
import io.github.mobilutils.ntp_dig_ping_more.presets.CompiledBulkLaunch
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.NtpDigPingMoreTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ToolsHomeUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun searchByKeyword_findsHttpsCertAndProxySettingDeepLink() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val catalog = ToolsSearchIndex.buildCatalog(context)
        var state by mutableStateOf(ToolsHomeUiState())
        var navigatedSection: SettingsSection? = null

        composeRule.setContent {
            NtpDigPingMoreTheme {
                ToolsHomeContent(
                    uiState = state,
                    onQueryChange = { q ->
                        state = state.copy(
                            query = q,
                            searchResult = if (q.isBlank()) null else ToolsSearchIndex.search(q, catalog),
                        )
                    },
                    onClearQuery = { state = state.copy(query = "", searchResult = null) },
                    onToggleEditPinned = {},
                    onTogglePin = {},
                    onOpenTool = { _, _, _ -> },
                    onOpenBulkActions = {},
                    onOpenActivity = {},
                    onOpenManageSection = { navigatedSection = it },
                    onRunQuickHealthCheck = {},
                )
            }
        }

        // Search "ssl" -> HTTPS Cert tool row appears
        composeRule.onNodeWithTag(ToolsHomeTestTags.SEARCH_INPUT).performTextInput("ssl")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ToolsHomeTestTags.searchToolRowTag(AppScreen.HttpsCert.route))
            .assertIsDisplayed()

        // Clear search and type "proxy" -> Proxy PAC setting row deep-links to SettingsSection.PROXY
        composeRule.onNodeWithTag(ToolsHomeTestTags.SEARCH_CLEAR).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ToolsHomeTestTags.SEARCH_INPUT).performTextInput("proxy")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ToolsHomeTestTags.searchSettingRowTag(SettingsDestinationAnchor.PROXY_PAC))
            .assertIsDisplayed()
            .performClick()
        assertEquals(SettingsSection.PROXY, navigatedSection)
    }

    @Test
    fun searchByHost_showsRunOnHostChipsWithAutoRunAndQuickHealthCheck() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val catalog = ToolsSearchIndex.buildCatalog(context)
        var state by mutableStateOf(ToolsHomeUiState())
        var openedTool: Triple<AppScreen, String?, Boolean>? = null
        var compiledHealthCheck: CompiledBulkLaunch? = null

        composeRule.setContent {
            NtpDigPingMoreTheme {
                ToolsHomeContent(
                    uiState = state,
                    onQueryChange = { q ->
                        state = state.copy(
                            query = q,
                            searchResult = if (q.isBlank()) null else ToolsSearchIndex.search(q, catalog),
                        )
                    },
                    onClearQuery = { state = state.copy(query = "", searchResult = null) },
                    onToggleEditPinned = {},
                    onTogglePin = {},
                    onOpenTool = { screen, target, autoRun -> openedTool = Triple(screen, target, autoRun) },
                    onOpenBulkActions = {},
                    onOpenActivity = {},
                    onOpenManageSection = {},
                    onRunQuickHealthCheck = { compiledHealthCheck = it },
                )
            }
        }

        composeRule.onNodeWithTag(ToolsHomeTestTags.SEARCH_INPUT).performTextInput("example.com")
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(ToolsHomeTestTags.RUN_ON_HOST_CARD).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.tools_home_run_on_host_title, "example.com"))
            .assertIsDisplayed()

        // Tap DIG chip -> opens DIG with target=example.com and autoRun=true
        composeRule.onNodeWithTag(ToolsHomeTestTags.runOnHostChipTag(AppScreen.DigTest.route))
            .assertIsDisplayed()
            .performClick()
        assertEquals(Triple(AppScreen.DigTest, "example.com", true), openedTool)

        // Tap Quick health check (4 tools) -> posts CompiledBulkLaunch with 4 commands
        composeRule.onNodeWithTag(ToolsHomeTestTags.QUICK_HEALTH_CHECK_BUTTON)
            .assertIsDisplayed()
            .performClick()
        assertNotNull(compiledHealthCheck)
        assertEquals(4, compiledHealthCheck!!.config.commands.size)
        assertTrue(compiledHealthCheck!!.autoRun)
    }

    @Test
    fun editMode_unpinsAndShowsAddSlot_andRecentRunsHidesWhenEmpty() {
        val now = System.currentTimeMillis()
        var state by mutableStateOf(
            ToolsHomeUiState(
                pinnedTools = listOf(ToolId.NTP, ToolId.DIG, ToolId.PING, ToolId.CURL),
                recentRuns = emptyList(),
            )
        )

        composeRule.setContent {
            NtpDigPingMoreTheme {
                ToolsHomeContent(
                    uiState = state,
                    onQueryChange = {},
                    onClearQuery = {},
                    onToggleEditPinned = {
                        state = state.copy(isEditPinnedMode = !state.isEditPinnedMode)
                    },
                    onTogglePin = { id ->
                        val next = if (id in state.pinnedTools) {
                            state.pinnedTools - id
                        } else {
                            state.pinnedTools + id
                        }
                        state = state.copy(pinnedTools = next)
                    },
                    onOpenTool = { _, _, _ -> },
                    onOpenBulkActions = {},
                    onOpenActivity = {},
                    onOpenManageSection = {},
                    onRunQuickHealthCheck = {},
                )
            }
        }

        // 0 recent runs -> Recent runs section hidden
        composeRule.onNodeWithTag(ToolsHomeTestTags.RECENT_SECTION).assertDoesNotExist()
        composeRule.onNodeWithTag(ToolsHomeTestTags.PIN_ADD_SLOT).assertDoesNotExist()

        // Enter Edit mode, unpin CURL via pinned tile -> "+ Add" slot appears
        composeRule.onNodeWithTag(ToolsHomeTestTags.PIN_EDIT_BUTTON).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ToolsHomeTestTags.pinnedTileTag(AppScreen.Curl.route)).performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(ToolId.NTP, ToolId.DIG, ToolId.PING), state.pinnedTools)
        composeRule.onNodeWithTag(ToolsHomeTestTags.PIN_ADD_SLOT).assertIsDisplayed()

        // Pin Traceroute from the grouped tool grid
        composeRule.onNodeWithTag(NavShellTestTags.TOOLS_HOME_LIST)
            .performScrollToNode(hasTestTag(NavShellTestTags.toolTileTag(AppScreen.Traceroute.route)))
        composeRule.onNodeWithTag(NavShellTestTags.toolTileTag(AppScreen.Traceroute.route)).performClick()
        composeRule.waitForIdle()
        assertTrue(ToolId.TRACEROUTE in state.pinnedTools)

        // Exit Edit mode and supply a recent run -> Recent runs section renders
        state = state.copy(
            isEditPinnedMode = false,
            recentRuns = listOf(
                RunRecord(
                    id = "r1",
                    tool = ToolId.DIG,
                    timestampRaw = "2027/01/02 07:00:00",
                    epochMillis = now - 60_000L,
                    target = "example.com",
                    summary = "Resolved (A)",
                    outcome = RunOutcome.SUCCESS,
                    rerunTargetArg = "example.com",
                ),
            ),
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ToolsHomeTestTags.RECENT_SECTION).assertIsDisplayed()
        composeRule.onNodeWithText("example.com").assertIsDisplayed()
    }
}
