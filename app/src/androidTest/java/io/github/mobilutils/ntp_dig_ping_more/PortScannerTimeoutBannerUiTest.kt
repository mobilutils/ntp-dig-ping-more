package io.github.mobilutils.ntp_dig_ping_more

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.NtpDigPingMoreTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PortScannerTimeoutBannerUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun readClipboard(context: Context): String? {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        return clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
    }

    @Test
    fun timedOutEmptyScan_showsTimeoutBanner_andHidesNoOpenPortsMessage() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val timeoutText = context.getString(R.string.port_scanner_msg_scan_timed_out)
        val noOpenText = context.getString(R.string.port_scanner_msg_no_open_ports)

        composeRule.setContent {
            NtpDigPingMoreTheme(darkTheme = false) {
                PortScannerResultCard(
                    uiState = PortScannerUiState(
                        host = "example.com",
                        portsSpec = "1-1024",
                        protocol = PortScannerProtocol.TCP,
                        isRunning = false,
                        isScanFinished = true,
                        discoveredPorts = emptyList(),
                        errorUiText = UiText.Res(R.string.port_scanner_msg_scan_timed_out),
                    ),
                )
            }
        }

        composeRule.onNodeWithText(timeoutText).assertIsDisplayed()
        composeRule.onNodeWithText(noOpenText).assertDoesNotExist()
    }

    @Test
    fun timedOutPartialScan_showsBannerAndPartialPorts_andCopyIncludesBoth() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val timeoutText = context.getString(R.string.port_scanner_msg_scan_timed_out)
        val cdCopy = context.getString(R.string.common_cd_copy)

        composeRule.setContent {
            NtpDigPingMoreTheme(darkTheme = false) {
                PortScannerResultCard(
                    uiState = PortScannerUiState(
                        host = "example.com",
                        portsSpec = "1-1024",
                        protocol = PortScannerProtocol.TCP,
                        isRunning = false,
                        isScanFinished = true,
                        discoveredPorts = listOf(22, 443),
                        errorUiText = UiText.Res(R.string.port_scanner_msg_scan_timed_out),
                        resolvedIp = "93.184.216.34",
                    ),
                )
            }
        }

        composeRule.onNodeWithText(timeoutText).assertIsDisplayed()
        composeRule.onNodeWithText("22/TCP", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("443/TCP", substring = true).assertIsDisplayed()

        composeRule.onNodeWithContentDescription(cdCopy).performClick()
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            val copied = readClipboard(context).orEmpty()
            assertTrue(copied.contains(timeoutText))
            assertTrue(copied.contains("22/TCP"))
            assertTrue(copied.contains("443/TCP"))
        }
    }
}
