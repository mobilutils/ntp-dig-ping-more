package io.github.mobilutils.ntp_dig_ping_more.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.mobilutils.ntp_dig_ping_more.NavShellTestTags
import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogsScreen
import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory

/**
 * Functional Wave 3A Activity hub wrapping [AppLogsScreen].
 *
 * Wave 3B (#272) expands this screen into the segmented `Runs | App logs` Activity view backed by
 * `ActivityRepository`.
 */
@Composable
fun ActivityScreen(
    initialLogsCategory: LogCategory? = null,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .testTag(NavShellTestTags.ACTIVITY_SCREEN),
    ) {
        AppLogsScreen(initialCategory = initialLogsCategory)
    }
}
