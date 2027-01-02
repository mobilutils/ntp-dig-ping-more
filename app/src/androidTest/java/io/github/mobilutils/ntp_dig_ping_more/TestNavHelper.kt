package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.espresso.Espresso
import io.github.mobilutils.ntp_dig_ping_more.ui.components.ContextStripTestTags

/**
 * Semantic navigation helpers decoupling instrumented Compose UI tests from raw bottom-tab labels
 * and legacy `"More"` / `"Plus"` hub traversal.
 */
fun primaryTabMatcher(context: Context, tab: AppScreen): SemanticsMatcher =
    SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab) and
        hasText(context.getString(tab.tabLabelResId))

fun ComposeTestRule.navigateToPrimaryTab(context: Context, tab: AppScreen) {
    val matcher = primaryTabMatcher(context, tab)
    if (onAllNodes(matcher).fetchSemanticsNodes().isEmpty()) {
        runCatching { Espresso.closeSoftKeyboard() }
        waitForIdle()
    }
    var attempts = 0
    waitUntil(timeoutMillis = 5_000L) {
        val found = onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
        if (!found && ++attempts % 5 == 0) {
            runCatching { Espresso.closeSoftKeyboard() }
        }
        found
    }
    onNode(matcher).performClick()
    waitForIdle()
}

fun ComposeTestRule.openToolsHome(context: Context) {
    runCatching { Espresso.closeSoftKeyboard() }
    if (onAllNodesWithTag(NavShellTestTags.TOOLS_HOME_LIST).fetchSemanticsNodes().isEmpty()) {
        navigateToPrimaryTab(context, AppScreen.ToolsHome)
    }
    if (onAllNodesWithTag(NavShellTestTags.TOOLS_HOME_LIST).fetchSemanticsNodes().isEmpty()) {
        // Second tap pops any open child tool destination back to ToolsHome root.
        navigateToPrimaryTab(context, AppScreen.ToolsHome)
    }
    waitUntil(timeoutMillis = 5_000L) {
        onAllNodesWithTag(NavShellTestTags.TOOLS_HOME_LIST).fetchSemanticsNodes().isNotEmpty()
    }
    waitForIdle()
}

fun ComposeTestRule.navigateToTool(context: Context, screen: AppScreen) {
    when (screen) {
        AppScreen.ToolsHome,
        AppScreen.MoreTools -> openToolsHome(context)
        AppScreen.NtpCheck,
        AppScreen.DigTest,
        AppScreen.Ping,
        AppScreen.Traceroute,
        AppScreen.PortScanner,
        AppScreen.LanScanner,
        AppScreen.GoogleTimeSync,
        AppScreen.HttpsCert,
        AppScreen.Curl,
        AppScreen.DeviceInfo -> {
            openToolsHome(context)
            val tileTag = NavShellTestTags.toolTileTag(screen.route)
            onNodeWithTag(NavShellTestTags.TOOLS_HOME_LIST)
                .performScrollToNode(hasTestTag(tileTag))
            waitForIdle()
            onAllNodesWithTag(tileTag).onFirst().performClick()
            waitForIdle()
        }
        AppScreen.BulkActions -> navigateToBulkActions(context)
        AppScreen.Activity,
        AppScreen.AppLogs -> navigateToActivity(context)
        AppScreen.Settings -> navigateToManageSection(context)
        AppScreen.Presets -> navigateToPresetsManagement(context)
        AppScreen.ShowMdmConfigurations -> navigateToMdmConfigurations(context)
    }
}

fun ComposeTestRule.navigateToBulkActions(context: Context) {
    navigateToPrimaryTab(context, AppScreen.BulkActions)
}

fun ComposeTestRule.navigateToActivity(context: Context) {
    navigateToPrimaryTab(context, AppScreen.Activity)
    if (onAllNodesWithTag(NavShellTestTags.TOP_BAR_BACK_BUTTON).fetchSemanticsNodes().isNotEmpty()) {
        navigateToPrimaryTab(context, AppScreen.Activity)
    }
}

fun ComposeTestRule.navigateToManageSection(
    context: Context,
    @StringRes sectionTitleResId: Int? = null,
) {
    navigateToPrimaryTab(context, AppScreen.Manage)
    if (onAllNodesWithTag(NavShellTestTags.TOP_BAR_BACK_BUTTON).fetchSemanticsNodes().isNotEmpty()) {
        // Pop any open child screen (Presets / MDM Configs) back to Manage root.
        navigateToPrimaryTab(context, AppScreen.Manage)
    }
    if (sectionTitleResId != null) {
        val sectionTitle = context.getString(sectionTitleResId)
        onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText(sectionTitle))
        waitForIdle()
    }
}

fun ComposeTestRule.navigateToPresetsManagement(context: Context) {
    navigateToManageSection(context)
    val managePresetsBtn = context.getString(R.string.settings_presets_manage_btn)
    val presetsNavTitle = context.getString(R.string.nav_presets)
    val scrollContainer = onAllNodes(hasScrollAction()).onFirst()
    if (onAllNodesWithText(managePresetsBtn).fetchSemanticsNodes().isEmpty()) {
        val scrolledToLegacy = runCatching {
            scrollContainer.performScrollToNode(hasText(managePresetsBtn))
        }.isSuccess
        if (!scrolledToLegacy) {
            scrollContainer.performScrollToNode(hasText(presetsNavTitle))
        }
        waitForIdle()
    }
    if (onAllNodesWithText(managePresetsBtn).fetchSemanticsNodes().isNotEmpty()) {
        onNodeWithText(managePresetsBtn).performClick()
    } else {
        onAllNodes(hasText(presetsNavTitle) and hasClickAction()).onFirst().performClick()
    }
    waitForIdle()
}

fun ComposeTestRule.navigateToMdmConfigurations(context: Context) {
    if (onAllNodesWithTag(ContextStripTestTags.CHIP_IT_MANAGED).fetchSemanticsNodes().isNotEmpty()) {
        onNodeWithTag(ContextStripTestTags.CHIP_IT_MANAGED).performClick()
        waitForIdle()
        return
    }
    navigateToManageSection(context)
    val mdmTitle = context.getString(R.string.more_tools_show_mdm_configs)
    onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText(mdmTitle))
    waitForIdle()
    onNodeWithText(mdmTitle).performClick()
    waitForIdle()
}

fun ComposeTestRule.navigateBackFromTopBar() {
    onNodeWithTag(NavShellTestTags.TOP_BAR_BACK_BUTTON).performClick()
    waitForIdle()
}
