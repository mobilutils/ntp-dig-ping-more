package io.github.mobilutils.ntp_dig_ping_more

import android.Manifest
import android.os.Build
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mobilutils.ntp_dig_ping_more.deviceinfo.DeviceInfoScreen
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.NtpDigPingMoreTheme
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class NestedScaffoldAndThemeUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun grantPhonePermission() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val packageName = instrumentation.targetContext.packageName
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            instrumentation.uiAutomation.grantRuntimePermission(
                packageName,
                Manifest.permission.READ_PHONE_STATE,
            )
        } else {
            instrumentation.uiAutomation.executeShellCommand(
                "pm grant $packageName ${Manifest.permission.READ_PHONE_STATE}"
            ).close()
        }
    }

    @Test
    fun showMdmConfigurationsScreen_copyAll_routesSnackbarToLocalAppSnackbarHostState() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val copyAllLabel = context.getString(R.string.mdm_copy_all)
        val copiedMessage = context.getString(R.string.mdm_copied_to_clipboard)

        composeRule.setContent {
            val snackbarHostState = remember { SnackbarHostState() }
            NtpDigPingMoreTheme {
                CompositionLocalProvider(LocalAppSnackbarHostState provides snackbarHostState) {
                    Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }) { _ ->
                        ShowMDMConfigurationsScreen()
                    }
                }
            }
        }

        composeRule.onNodeWithText(copyAllLabel).performClick()
        composeRule.onNodeWithText(copiedMessage).assertIsDisplayed()
    }

    @Test
    fun deviceInfoScreen_doesNotRenderInnerTopAppBarOrRefreshAction() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val title = context.getString(R.string.device_info_title)
        val refreshCd = context.getString(R.string.common_cd_refresh)

        composeRule.setContent {
            val snackbarHostState = remember { SnackbarHostState() }
            NtpDigPingMoreTheme {
                CompositionLocalProvider(LocalAppSnackbarHostState provides snackbarHostState) {
                    Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }) { _ ->
                        DeviceInfoScreen()
                    }
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onAllNodesWithText(title).assertCountEquals(0)
        composeRule.onAllNodesWithContentDescription(refreshCd).assertCountEquals(0)
    }
}
