package io.github.mobilutils.ntp_dig_ping_more.navigation

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.mobilutils.ntp_dig_ping_more.AppScreen
import io.github.mobilutils.ntp_dig_ping_more.NavShellTestTags
import io.github.mobilutils.ntp_dig_ping_more.R
import io.github.mobilutils.ntp_dig_ping_more.history.ToolCategory
import io.github.mobilutils.ntp_dig_ping_more.history.ToolId

private data class ToolsHomeEntry(
    val screen: AppScreen,
    val toolId: ToolId,
)

private data class ToolsHomeGroup(
    val category: ToolCategory,
    @param:StringRes val titleResId: Int,
    val entries: List<ToolsHomeEntry>,
)

private val TOOLS_HOME_GROUPS = listOf(
    ToolsHomeGroup(
        category = ToolCategory.REACHABILITY_DNS,
        titleResId = R.string.tools_cat_reachability_dns,
        entries = listOf(
            ToolsHomeEntry(AppScreen.DigTest, ToolId.DIG),
            ToolsHomeEntry(AppScreen.Ping, ToolId.PING),
            ToolsHomeEntry(AppScreen.Traceroute, ToolId.TRACEROUTE),
            ToolsHomeEntry(AppScreen.PortScanner, ToolId.PORT_SCAN),
        ),
    ),
    ToolsHomeGroup(
        category = ToolCategory.WEB_TLS,
        titleResId = R.string.tools_cat_web_tls,
        entries = listOf(
            ToolsHomeEntry(AppScreen.Curl, ToolId.CURL),
            ToolsHomeEntry(AppScreen.HttpsCert, ToolId.HTTPS_CERT),
        ),
    ),
    ToolsHomeGroup(
        category = ToolCategory.TIME,
        titleResId = R.string.tools_cat_time,
        entries = listOf(
            ToolsHomeEntry(AppScreen.NtpCheck, ToolId.NTP),
            ToolsHomeEntry(AppScreen.GoogleTimeSync, ToolId.GOOGLE_TIME_SYNC),
        ),
    ),
    ToolsHomeGroup(
        category = ToolCategory.LOCAL_DEVICE,
        titleResId = R.string.tools_cat_local_device,
        entries = listOf(
            ToolsHomeEntry(AppScreen.LanScanner, ToolId.LAN_SCAN),
            ToolsHomeEntry(AppScreen.DeviceInfo, ToolId.DEVICE_INFO),
        ),
    ),
)

/**
 * Functional Wave 3A Tools Home hub listing all 10 diagnostic tools grouped by task category.
 *
 * Wave 3B (#272) expands this screen with the sticky search bar, `"Run on <host>"` + Quick Health
 * Check card, user-pinned tools + launcher shortcuts, top-3 recent runs, and responsive grid cards.
 */
@Composable
fun ToolsHomeScreen(
    onOpenTool: (AppScreen) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag(NavShellTestTags.TOOLS_HOME_LIST),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        TOOLS_HOME_GROUPS.forEachIndexed { groupIndex, group ->
            item(key = "header_${group.category.name}") {
                if (groupIndex > 0) {
                    Spacer(Modifier.height(4.dp))
                }
                Text(
                    text = stringResource(group.titleResId),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                )
            }

            items(group.entries, key = { it.screen.route }) { entry ->
                ToolsHomeToolRow(
                    entry = entry,
                    onClick = { onOpenTool(entry.screen) },
                )
            }
        }
    }
}

@Composable
private fun ToolsHomeToolRow(
    entry: ToolsHomeEntry,
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .testTag(NavShellTestTags.toolTileTag(entry.screen.route)),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                modifier = Modifier.size(40.dp),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = entry.screen.icon,
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(entry.screen.labelResId),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(entry.toolId.descriptionResId),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = Icons.Filled.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
