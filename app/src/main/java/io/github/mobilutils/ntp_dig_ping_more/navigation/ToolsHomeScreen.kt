package io.github.mobilutils.ntp_dig_ping_more.navigation

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.mobilutils.ntp_dig_ping_more.AppScreen
import io.github.mobilutils.ntp_dig_ping_more.NavShellTestTags
import io.github.mobilutils.ntp_dig_ping_more.ObserveSnackbarEvents
import io.github.mobilutils.ntp_dig_ping_more.R
import io.github.mobilutils.ntp_dig_ping_more.SettingsSection
import io.github.mobilutils.ntp_dig_ping_more.history.RunOutcome
import io.github.mobilutils.ntp_dig_ping_more.history.RunRecord
import io.github.mobilutils.ntp_dig_ping_more.history.ToolCategory
import io.github.mobilutils.ntp_dig_ping_more.history.ToolId
import io.github.mobilutils.ntp_dig_ping_more.presets.CompiledBulkLaunch
import io.github.mobilutils.ntp_dig_ping_more.presets.LocalRunCompiledBulk
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsKeys
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.AppTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Test tags for the Wave 3B Tools Home screen.
 *
 * Grouped tool cards preserve [NavShellTestTags.toolTileTag] while pinned shortcut tiles use
 * [pinnedTileTag] so `TestNavHelper.navigateToTool` never collides on duplicate nodes.
 */
object ToolsHomeTestTags {
    const val SEARCH_INPUT = "tools_home_search_input"
    const val SEARCH_CLEAR = "tools_home_search_clear"
    const val PIN_EDIT_BUTTON = "tools_home_pin_edit"
    const val PIN_ADD_SLOT = "tools_home_pin_add"
    const val RECENT_SECTION = "tools_home_recent_section"
    const val RECENT_SEE_ALL = "tools_home_recent_see_all"
    const val RUN_ON_HOST_CARD = "tools_home_run_on_host"
    const val QUICK_HEALTH_CHECK_BUTTON = "tools_home_quick_health_check"

    fun pinnedTileTag(route: String): String = "tools_home_pinned_$route"
    fun runOnHostChipTag(route: String): String = "tools_home_run_on_$route"
    fun searchToolRowTag(route: String): String = "tools_home_search_tool_$route"
    fun searchSettingRowTag(anchor: SettingsDestinationAnchor): String =
        "tools_home_search_setting_${anchor.name}"
}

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

private val RUN_ON_HOST_ORDER = listOf(
    ToolId.DIG,
    ToolId.PING,
    ToolId.CURL,
    ToolId.HTTPS_CERT,
    ToolId.TRACEROUTE,
    ToolId.PORT_SCAN,
    ToolId.NTP,
)

internal fun appScreenForToolId(toolId: ToolId): AppScreen? = when (toolId) {
    ToolId.NTP -> AppScreen.NtpCheck
    ToolId.GOOGLE_TIME_SYNC -> AppScreen.GoogleTimeSync
    ToolId.DIG -> AppScreen.DigTest
    ToolId.PING -> AppScreen.Ping
    ToolId.TRACEROUTE -> AppScreen.Traceroute
    ToolId.PORT_SCAN -> AppScreen.PortScanner
    ToolId.CURL -> AppScreen.Curl
    ToolId.HTTPS_CERT -> AppScreen.HttpsCert
    ToolId.LAN_SCAN -> AppScreen.LanScanner
    ToolId.DEVICE_INFO -> AppScreen.DeviceInfo
    ToolId.BULK_ACTIONS -> AppScreen.BulkActions
}

internal fun iconForToolId(toolId: ToolId): ImageVector =
    appScreenForToolId(toolId)?.icon ?: Icons.Filled.Bolt

/**
 * Full Wave 3B Tools Home hub featuring:
 * - Sticky search bar (tools, settings deep-links, and host detection with `"Run on <host>"` +
 *   `"Quick health check (4 tools)"`).
 * - User-pinned tools (default `NTP, DIG, Ping, Curl`) with Edit mode and dynamic launcher
 *   shortcuts sync.
 * - Top 3 recent runs across all tools (hidden cleanly when empty).
 * - Responsive task-grouped tool grid (2 columns on phones, 3–4 columns on tablets).
 */
@Composable
fun ToolsHomeScreen(
    onOpenTool: (AppScreen, target: String?, autoRun: Boolean) -> Unit,
    onOpenBulkActions: () -> Unit = {},
    onOpenActivity: (openLogsTab: Boolean) -> Unit = {},
    onOpenManageSection: (SettingsSection) -> Unit = {},
    onRunQuickHealthCheck: ((CompiledBulkLaunch) -> Unit)? = null,
    modifier: Modifier = Modifier,
    viewModel: ToolsHomeViewModel = viewModel(factory = ToolsHomeViewModel.factory(LocalContext.current)),
) {
    val uiState by viewModel.uiState.collectAsState()
    val localBulkLauncher = LocalRunCompiledBulk.current
    ObserveSnackbarEvents(viewModel.snackbarEvents)

    ToolsHomeContent(
        uiState = uiState,
        onQueryChange = viewModel::onQueryChange,
        onClearQuery = viewModel::onClearQuery,
        onToggleEditPinned = viewModel::onToggleEditPinned,
        onTogglePin = viewModel::onTogglePin,
        onOpenTool = onOpenTool,
        onOpenBulkActions = onOpenBulkActions,
        onOpenActivity = onOpenActivity,
        onOpenManageSection = onOpenManageSection,
        onRunQuickHealthCheck = onRunQuickHealthCheck ?: localBulkLauncher ?: {},
        modifier = modifier,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ToolsHomeContent(
    uiState: ToolsHomeUiState,
    onQueryChange: (String) -> Unit,
    onClearQuery: () -> Unit,
    onToggleEditPinned: () -> Unit,
    onTogglePin: (ToolId) -> Unit,
    onOpenTool: (AppScreen, target: String?, autoRun: Boolean) -> Unit,
    onOpenBulkActions: () -> Unit,
    onOpenActivity: (openLogsTab: Boolean) -> Unit,
    onOpenManageSection: (SettingsSection) -> Unit,
    onRunQuickHealthCheck: (CompiledBulkLaunch) -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusManager = LocalFocusManager.current
    val trimmedQuery = uiState.query.trim()

    Column(modifier = modifier.fillMaxSize()) {
        // ── Sticky Search Bar ────────────────────────────────────────────────
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            OutlinedTextField(
                value = uiState.query,
                onValueChange = onQueryChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag(ToolsHomeTestTags.SEARCH_INPUT),
                placeholder = {
                    Text(
                        text = stringResource(R.string.tools_home_search_placeholder),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                trailingIcon = {
                    if (uiState.query.isNotEmpty()) {
                        IconButton(
                            onClick = onClearQuery,
                            modifier = Modifier.testTag(ToolsHomeTestTags.SEARCH_CLEAR),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Clear,
                                contentDescription = stringResource(R.string.tools_home_search_cd_clear),
                            )
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(28.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
            )
        }

        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
            val gridColumns = when {
                maxWidth >= 840.dp -> 4
                maxWidth >= 600.dp -> 3
                else -> 2
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag(NavShellTestTags.TOOLS_HOME_LIST),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (trimmedQuery.isEmpty()) {
                    // ── 1. Pinned Tools ──────────────────────────────────────
                    item(key = "section_pinned") {
                        HomeSectionHeader(
                            title = stringResource(R.string.tools_home_section_pinned),
                            trailing = {
                                TextButton(
                                    onClick = onToggleEditPinned,
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag(ToolsHomeTestTags.PIN_EDIT_BUTTON),
                                ) {
                                    Text(
                                        text = stringResource(
                                            if (uiState.isEditPinnedMode) R.string.tools_home_btn_done
                                            else R.string.tools_home_btn_edit
                                        ),
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            },
                        )
                    }

                    if (uiState.isEditPinnedMode) {
                        item(key = "pinned_edit_hint") {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = stringResource(R.string.tools_home_pin_edit_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                )
                            }
                        }
                    }

                    item(key = "pinned_row") {
                        PinnedToolsRow(
                            pinnedTools = uiState.pinnedTools,
                            isEditMode = uiState.isEditPinnedMode,
                            onToolClick = { toolId ->
                                if (uiState.isEditPinnedMode) {
                                    onTogglePin(toolId)
                                } else {
                                    appScreenForToolId(toolId)?.let { onOpenTool(it, null, false) }
                                }
                            },
                            onAddClick = {
                                if (!uiState.isEditPinnedMode) {
                                    onToggleEditPinned()
                                }
                            },
                        )
                    }

                    // ── 2. Recent Runs (Top 3, hidden when empty) ────────────
                    if (uiState.recentRuns.isNotEmpty() && !uiState.isEditPinnedMode) {
                        item(key = "section_recent") {
                            HomeSectionHeader(
                                title = stringResource(R.string.tools_home_section_recent),
                                trailing = {
                                    TextButton(
                                        onClick = { onOpenActivity(false) },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag(ToolsHomeTestTags.RECENT_SEE_ALL),
                                    ) {
                                        Text(
                                            text = stringResource(R.string.tools_home_btn_see_all),
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                },
                            )
                        }

                        item(key = "recent_runs_card") {
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag(ToolsHomeTestTags.RECENT_SECTION),
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                ),
                            ) {
                                uiState.recentRuns.forEachIndexed { index, record ->
                                    if (index > 0) {
                                        HorizontalDivider(
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                        )
                                    }
                                    RunRecordRow(
                                        record = record,
                                        onOpen = {
                                            if (record.tool == ToolId.BULK_ACTIONS) {
                                                onOpenBulkActions()
                                            } else {
                                                appScreenForToolId(record.tool)?.let { screen ->
                                                    onOpenTool(screen, record.rerunTargetArg, false)
                                                }
                                            }
                                        },
                                        onReplay = {
                                            if (record.tool == ToolId.BULK_ACTIONS) {
                                                onOpenBulkActions()
                                            } else {
                                                appScreenForToolId(record.tool)?.let { screen ->
                                                    onOpenTool(screen, record.rerunTargetArg, true)
                                                }
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }

                    // ── 3. Task-Grouped Tool Grid ────────────────────────────
                    TOOLS_HOME_GROUPS.forEach { group ->
                        item(key = "header_${group.category.name}") {
                            Spacer(Modifier.height(4.dp))
                            HomeSectionHeader(title = stringResource(group.titleResId))
                        }

                        val rows = group.entries.chunked(gridColumns)
                        rows.forEachIndexed { rowIdx, rowEntries ->
                            item(key = "grid_${group.category.name}_$rowIdx") {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    rowEntries.forEach { entry ->
                                        val isPinned = entry.toolId in uiState.pinnedTools
                                        ToolGridCard(
                                            entry = entry,
                                            isEditMode = uiState.isEditPinnedMode,
                                            isPinned = isPinned,
                                            onClick = {
                                                if (uiState.isEditPinnedMode) {
                                                    onTogglePin(entry.toolId)
                                                } else {
                                                    onOpenTool(entry.screen, null, false)
                                                }
                                            },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    repeat(gridColumns - rowEntries.size) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }

                    item(key = "home_bottom_spacer") {
                        Spacer(Modifier.height(16.dp))
                    }
                } else {
                    // ── Search Results Mode ──────────────────────────────────
                    val result = uiState.searchResult
                    val detected = result?.detectedTarget
                    val matchingTools = result?.tools.orEmpty()
                    val matchingSettings = result?.settings.orEmpty()

                    if (detected != null) {
                        item(key = "search_run_on_host_header") {
                            HomeSectionHeader(
                                title = stringResource(R.string.tools_home_run_on_host_title, detected.rawInput),
                            )
                        }
                        item(key = "search_run_on_host_card") {
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag(ToolsHomeTestTags.RUN_ON_HOST_CARD),
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                                ),
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.tools_home_run_on_host_subtitle),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    FlowRow(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        RUN_ON_HOST_ORDER.forEach { toolId ->
                                            val screen = appScreenForToolId(toolId) ?: return@forEach
                                            val targetArg = if (toolId == ToolId.CURL) {
                                                detected.normalizedUrl
                                            } else {
                                                detected.rawInput
                                            }
                                            AssistChip(
                                                onClick = { onOpenTool(screen, targetArg, true) },
                                                label = {
                                                    Text(
                                                        text = stringResource(screen.labelResId),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                },
                                                leadingIcon = {
                                                    Icon(
                                                        imageVector = screen.icon,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(18.dp),
                                                        tint = MaterialTheme.colorScheme.primary,
                                                    )
                                                },
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .testTag(ToolsHomeTestTags.runOnHostChipTag(screen.route)),
                                            )
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            runCatching { QuickHealthCheckBuilder.compile(detected.rawInput) }
                                                .onSuccess(onRunQuickHealthCheck)
                                        },
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .testTag(ToolsHomeTestTags.QUICK_HEALTH_CHECK_BUTTON),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Bolt,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = stringResource(R.string.tools_home_quick_health_check),
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (matchingTools.isNotEmpty()) {
                        item(key = "search_tools_header") {
                            HomeSectionHeader(title = stringResource(R.string.tools_home_search_section_tools))
                        }
                        item(key = "search_tools_card") {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                ),
                            ) {
                                matchingTools.forEachIndexed { index, entry ->
                                    if (index > 0) {
                                        HorizontalDivider(
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                        )
                                    }
                                    val screen = appScreenForToolId(entry.toolId) ?: return@forEachIndexed
                                    val targetArg = if (detected != null && entry.toolId.acceptsHostTarget) {
                                        if (entry.toolId == ToolId.CURL) detected.normalizedUrl else detected.rawInput
                                    } else {
                                        null
                                    }
                                    SearchResultRow(
                                        icon = screen.icon,
                                        title = entry.title,
                                        subtitle = entry.description,
                                        trailingIcon = Icons.Filled.ChevronRight,
                                        onClick = {
                                            if (entry.toolId == ToolId.BULK_ACTIONS) {
                                                onOpenBulkActions()
                                            } else {
                                                onOpenTool(screen, targetArg, false)
                                            }
                                        },
                                        modifier = Modifier.testTag(ToolsHomeTestTags.searchToolRowTag(screen.route)),
                                    )
                                }
                            }
                        }
                    }

                    if (matchingSettings.isNotEmpty()) {
                        item(key = "search_settings_header") {
                            HomeSectionHeader(title = stringResource(R.string.tools_home_search_section_settings))
                        }
                        item(key = "search_settings_card") {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                ),
                            ) {
                                matchingSettings.forEachIndexed { index, entry ->
                                    if (index > 0) {
                                        HorizontalDivider(
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                        )
                                    }
                                    SearchResultRow(
                                        icon = Icons.Filled.Settings,
                                        title = entry.title,
                                        subtitle = entry.description,
                                        trailingIcon = Icons.AutoMirrored.Filled.ArrowForward,
                                        onClick = {
                                            when (entry.anchor) {
                                                SettingsDestinationAnchor.CUSTOM_DNS ->
                                                    onOpenManageSection(SettingsSection.CUSTOM_DNS)
                                                SettingsDestinationAnchor.PROXY_PAC ->
                                                    onOpenManageSection(SettingsSection.PROXY)
                                                SettingsDestinationAnchor.IP_VERSION,
                                                SettingsDestinationAnchor.TIMEOUTS ->
                                                    onOpenManageSection(SettingsSection.NETWORK)
                                                SettingsDestinationAnchor.PRESETS_ENVIRONMENTS ->
                                                    onOpenManageSection(SettingsSection.PRESETS)
                                                SettingsDestinationAnchor.APP_LOGS ->
                                                    onOpenActivity(true)
                                                SettingsDestinationAnchor.BULK_ACTIONS ->
                                                    onOpenBulkActions()
                                                SettingsDestinationAnchor.LANGUAGE ->
                                                    onOpenManageSection(SettingsSection.GENERAL)
                                            }
                                        },
                                        modifier = Modifier.testTag(
                                            ToolsHomeTestTags.searchSettingRowTag(entry.anchor)
                                        ),
                                    )
                                }
                            }
                        }
                    }

                    if (detected == null && matchingTools.isEmpty() && matchingSettings.isEmpty()) {
                        item(key = "search_empty") {
                            Text(
                                text = stringResource(R.string.tools_home_search_empty, trimmedQuery),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 24.dp, vertical = 32.dp),
                            )
                        }
                    }

                    item(key = "search_bottom_spacer") {
                        Spacer(Modifier.height(16.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeSectionHeader(
    title: String,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
        )
        trailing?.invoke()
    }
}

@Composable
private fun PinnedToolsRow(
    pinnedTools: List<ToolId>,
    isEditMode: Boolean,
    onToolClick: (ToolId) -> Unit,
    onAddClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        pinnedTools.forEach { toolId ->
            val screen = appScreenForToolId(toolId) ?: return@forEach
            val label = stringResource(screen.labelResId)
            val pinStateCd = if (isEditMode) {
                "$label, ${stringResource(R.string.tools_home_cd_pinned)}"
            } else {
                label
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(role = Role.Button, onClick = { onToolClick(toolId) })
                    .semantics(mergeDescendants = true) { contentDescription = pinStateCd }
                    .padding(vertical = 6.dp)
                    .testTag(ToolsHomeTestTags.pinnedTileTag(screen.route)),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(
                    modifier = Modifier.size(56.dp),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    border = if (isEditMode) {
                        BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
                    } else {
                        null
                    },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = screen.icon,
                            contentDescription = null,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
        }

        if (pinnedTools.size < SettingsKeys.MAX_PINNED_TOOLS) {
            val outlineColor = MaterialTheme.colorScheme.outlineVariant
            Column(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(role = Role.Button, onClick = onAddClick)
                    .padding(vertical = 6.dp)
                    .testTag(ToolsHomeTestTags.PIN_ADD_SLOT),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .drawBehind {
                            drawRoundRect(
                                color = outlineColor,
                                cornerRadius = CornerRadius(16.dp.toPx()),
                                style = Stroke(
                                    width = 1.5.dp.toPx(),
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f),
                                ),
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = stringResource(R.string.tools_home_pin_add),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        val emptySlots = (SettingsKeys.MAX_PINNED_TOOLS - pinnedTools.size -
            if (pinnedTools.size < SettingsKeys.MAX_PINNED_TOOLS) 1 else 0).coerceAtLeast(0)
        repeat(emptySlots) {
            Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun ToolGridCard(
    entry: ToolsHomeEntry,
    isEditMode: Boolean,
    isPinned: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pinCd = if (isEditMode) {
        stringResource(if (isPinned) R.string.tools_home_cd_pinned else R.string.tools_home_cd_unpinned)
    } else {
        null
    }
    Card(
        onClick = onClick,
        modifier = modifier
            .heightIn(min = 96.dp)
            .testTag(NavShellTestTags.toolTileTag(entry.screen.route))
            .then(
                if (pinCd != null) Modifier.semantics { contentDescription = pinCd } else Modifier
            ),
        shape = RoundedCornerShape(16.dp),
        border = if (isEditMode && isPinned) {
            BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
        } else {
            null
        },
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
    ) {
        Box(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(
                    modifier = Modifier.size(36.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = entry.screen.icon,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                Text(
                    text = stringResource(entry.screen.labelResId),
                    style = MaterialTheme.typography.titleSmall,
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
            if (isEditMode) {
                Icon(
                    imageVector = Icons.Filled.PushPin,
                    contentDescription = null,
                    tint = if (isPinned) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.outlineVariant
                    },
                    modifier = Modifier
                        .size(18.dp)
                        .align(Alignment.TopEnd),
                )
            }
        }
    }
}

@Composable
private fun SearchResultRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    trailingIcon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(
            modifier = Modifier.size(36.dp),
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = trailingIcon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

/**
 * Shared row displaying a unified [RunRecord] in both Tools Home's Recent Runs card and
 * Activity's chronological Runs timeline.
 */
@Composable
internal fun RunRecordRow(
    record: RunRecord,
    onOpen: () -> Unit,
    onReplay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semanticColors = AppTheme.semanticColors
    val (outcomeIcon, outcomeTint, outcomeCdRes) = when (record.outcome) {
        RunOutcome.SUCCESS -> Triple(
            Icons.Filled.CheckCircle,
            semanticColors.success,
            R.string.activity_cd_outcome_success,
        )
        RunOutcome.WARNING -> Triple(
            Icons.Filled.Warning,
            semanticColors.warning,
            R.string.activity_cd_outcome_warning,
        )
        RunOutcome.FAILURE -> Triple(
            Icons.Filled.Error,
            MaterialTheme.colorScheme.error,
            R.string.activity_cd_outcome_failure,
        )
    }
    val toolLabel = stringResource(record.tool.titleResId)
    val relTime = formatRelativeRunTime(record.epochMillis, record.timestampRaw)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Surface(
            modifier = Modifier.size(34.dp),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.primary,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = iconForToolId(record.tool),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = record.target.ifBlank { toolLabel },
                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = outcomeIcon,
                    contentDescription = stringResource(outcomeCdRes),
                    tint = outcomeTint,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = "$toolLabel · ${record.summary}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (record.outcome == RunOutcome.FAILURE) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (relTime.isNotEmpty()) {
            Text(
                text = relTime,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        IconButton(
            onClick = onReplay,
            modifier = Modifier.size(48.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Replay,
                contentDescription = stringResource(R.string.tool_history_cd_replay),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun formatRelativeRunTime(epochMillis: Long, rawTimestamp: String): String {
    if (epochMillis <= 0L) return rawTimestamp.substringAfter(' ', "")
    val nowMs = System.currentTimeMillis()
    val diffMs = (nowMs - epochMillis).coerceAtLeast(0L)
    val diffMin = diffMs / 60_000L
    val diffHours = diffMin / 60L
    val zoneId = ZoneId.systemDefault()
    val runDate = Instant.ofEpochMilli(epochMillis).atZone(zoneId).toLocalDate()
    val today = LocalDate.now(zoneId)
    return when {
        diffMin < 1L -> stringResource(R.string.time_ago_just_now)
        diffMin < 60L -> stringResource(R.string.time_ago_minutes, diffMin.toInt())
        diffHours < 24L && runDate == today -> stringResource(R.string.time_ago_hours, diffHours.toInt())
        runDate == today.minusDays(1L) -> stringResource(R.string.time_ago_yesterday)
        else -> DateTimeFormatter.ofPattern("MM/dd", Locale.getDefault()).format(runDate)
    }
}
