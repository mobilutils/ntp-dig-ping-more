package io.github.mobilutils.ntp_dig_ping_more.navigation

import android.content.Context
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.github.mobilutils.ntp_dig_ping_more.AppScreen
import io.github.mobilutils.ntp_dig_ping_more.NavShellTestTags
import io.github.mobilutils.ntp_dig_ping_more.R
import io.github.mobilutils.ntp_dig_ping_more.di.AppContainer
import io.github.mobilutils.ntp_dig_ping_more.history.ActivityFilter
import io.github.mobilutils.ntp_dig_ping_more.history.ActivityRepository
import io.github.mobilutils.ntp_dig_ping_more.history.RunRecord
import io.github.mobilutils.ntp_dig_ping_more.history.ToolId
import io.github.mobilutils.ntp_dig_ping_more.logging.AppLogsScreen
import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

enum class ActivitySegment {
    RUNS,
    LOGS,
}

enum class ActivityDateGroup {
    TODAY,
    YESTERDAY,
    EARLIER,
}

object ActivityTestTags {
    const val SEGMENT_RUNS = "activity_segment_runs"
    const val SEGMENT_LOGS = "activity_segment_logs"
    const val FILTER_ALL = "activity_filter_all"
    const val FILTER_FAILURES = "activity_filter_failures"
    const val CLEAR_HISTORY_BUTTON = "activity_clear_history"
    const val RUNS_LIST = "activity_runs_list"

    fun toolFilterTag(tool: ToolId): String = "activity_filter_tool_${tool.name}"
}

/**
 * Classifies [epochMillis] into [ActivityDateGroup.TODAY], [ActivityDateGroup.YESTERDAY], or
 * [ActivityDateGroup.EARLIER] relative to [today] in [zoneId].
 */
fun classifyDateGroup(
    epochMillis: Long,
    today: LocalDate = LocalDate.now(),
    zoneId: ZoneId = ZoneId.systemDefault(),
): ActivityDateGroup {
    if (epochMillis <= 0L) return ActivityDateGroup.EARLIER
    val runDate = Instant.ofEpochMilli(epochMillis).atZone(zoneId).toLocalDate()
    return when {
        !runDate.isBefore(today) -> ActivityDateGroup.TODAY
        runDate == today.minusDays(1L) -> ActivityDateGroup.YESTERDAY
        else -> ActivityDateGroup.EARLIER
    }
}

class ActivityViewModel(
    activityRepository: ActivityRepository,
    private val clearAllHistoriesAction: suspend () -> Unit,
) : ViewModel() {

    val runsFlow: StateFlow<List<RunRecord>> = activityRepository.runsFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = emptyList(),
        )

    fun clearAllHistories() {
        viewModelScope.launch {
            clearAllHistoriesAction()
        }
    }

    companion object {
        fun factory(context: Context): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val container = AppContainer.getInstance(context)
                    return ActivityViewModel(
                        activityRepository = container.activityRepository,
                        clearAllHistoriesAction = { container.historyStores.clearAllHistories() },
                    ) as T
                }
            }
    }
}

/**
 * Full Wave 3B Activity hub with segmented `Runs | App logs` views.
 */
@Composable
fun ActivityScreen(
    initialSegment: ActivitySegment = ActivitySegment.RUNS,
    initialLogsCategory: LogCategory? = null,
    onOpenTool: (AppScreen, target: String?, autoRun: Boolean) -> Unit = { _, _, _ -> },
    onOpenBulkActions: () -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: ActivityViewModel = androidx.lifecycle.viewmodel.compose.viewModel(
        factory = ActivityViewModel.factory(LocalContext.current),
    ),
) {
    val runs by viewModel.runsFlow.collectAsState()

    ActivityScreenContent(
        runs = runs,
        initialSegment = initialSegment,
        onClearAllHistories = viewModel::clearAllHistories,
        onOpenTool = onOpenTool,
        onOpenBulkActions = onOpenBulkActions,
        logsContent = { AppLogsScreen(initialCategory = initialLogsCategory) },
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActivityScreenContent(
    runs: List<RunRecord>,
    initialSegment: ActivitySegment = ActivitySegment.RUNS,
    onClearAllHistories: () -> Unit = {},
    onOpenTool: (AppScreen, target: String?, autoRun: Boolean) -> Unit = { _, _, _ -> },
    onOpenBulkActions: () -> Unit = {},
    logsContent: @Composable () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var selectedSegment by rememberSaveable(initialSegment) { mutableStateOf(initialSegment) }
    var selectedFilter by rememberSaveable { mutableStateOf(ActivityFilter.ALL) }
    var selectedToolName by rememberSaveable { mutableStateOf<String?>(null) }
    var showClearConfirm by remember { mutableStateOf(false) }

    val selectedTool = selectedToolName?.let { ToolId.fromNameOrNull(it) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag(NavShellTestTags.ACTIVITY_SCREEN),
    ) {
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            SegmentedButton(
                selected = selectedSegment == ActivitySegment.RUNS,
                onClick = { selectedSegment = ActivitySegment.RUNS },
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag(ActivityTestTags.SEGMENT_RUNS),
            ) {
                Text(
                    text = stringResource(R.string.activity_tab_runs),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            SegmentedButton(
                selected = selectedSegment == ActivitySegment.LOGS,
                onClick = { selectedSegment = ActivitySegment.LOGS },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag(ActivityTestTags.SEGMENT_LOGS),
            ) {
                Text(
                    text = stringResource(R.string.activity_tab_logs),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        when (selectedSegment) {
            ActivitySegment.RUNS -> {
                val presentTools = remember(runs) {
                    val toolSet = runs.map { it.tool }.toSet()
                    ToolId.entries.filter { it in toolSet && it != ToolId.DEVICE_INFO }
                }
                val filteredRuns = remember(runs, selectedFilter, selectedTool) {
                    ActivityRepository.filterRuns(
                        records = runs,
                        filter = selectedFilter,
                        tool = selectedTool,
                    )
                }
                val groupedRuns = remember(filteredRuns) {
                    val zoneId = ZoneId.systemDefault()
                    val today = LocalDate.now(zoneId)
                    ActivityDateGroup.entries.mapNotNull { group ->
                        val items = filteredRuns.filter {
                            classifyDateGroup(it.epochMillis, today, zoneId) == group
                        }
                        if (items.isEmpty()) null else group to items
                    }
                }

                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item(key = "filter_all") {
                        FilterChip(
                            selected = selectedFilter == ActivityFilter.ALL && selectedTool == null,
                            onClick = {
                                selectedFilter = ActivityFilter.ALL
                                selectedToolName = null
                            },
                            label = { Text(stringResource(R.string.activity_filter_all)) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            ),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag(ActivityTestTags.FILTER_ALL),
                        )
                    }
                    item(key = "filter_failures") {
                        FilterChip(
                            selected = selectedFilter == ActivityFilter.FAILURES_ONLY,
                            onClick = {
                                selectedFilter = if (selectedFilter == ActivityFilter.FAILURES_ONLY) {
                                    ActivityFilter.ALL
                                } else {
                                    ActivityFilter.FAILURES_ONLY
                                }
                            },
                            label = { Text(stringResource(R.string.activity_filter_failures)) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.errorContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.onErrorContainer,
                            ),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag(ActivityTestTags.FILTER_FAILURES),
                        )
                    }
                    items(presentTools, key = { it.name }) { tool ->
                        FilterChip(
                            selected = selectedTool == tool,
                            onClick = {
                                selectedToolName = if (selectedTool == tool) null else tool.name
                            },
                            label = {
                                Text(
                                    text = stringResource(tool.titleResId),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            ),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag(ActivityTestTags.toolFilterTag(tool)),
                        )
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag(ActivityTestTags.RUNS_LIST),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (runs.isEmpty()) {
                        item(key = "empty_all") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 24.dp, vertical = 48.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.History,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(40.dp),
                                )
                                Text(
                                    text = stringResource(R.string.activity_empty_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Medium,
                                    textAlign = TextAlign.Center,
                                )
                                Text(
                                    text = stringResource(R.string.activity_empty_subtitle),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    } else if (groupedRuns.isEmpty()) {
                        item(key = "empty_filtered") {
                            Text(
                                text = stringResource(R.string.activity_empty_filtered),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 24.dp, vertical = 32.dp),
                            )
                        }
                    } else {
                        groupedRuns.forEach { (group, groupItems) ->
                            item(key = "group_header_${group.name}") {
                                val headerRes = when (group) {
                                    ActivityDateGroup.TODAY -> R.string.activity_group_today
                                    ActivityDateGroup.YESTERDAY -> R.string.activity_group_yesterday
                                    ActivityDateGroup.EARLIER -> R.string.activity_group_earlier
                                }
                                Text(
                                    text = stringResource(headerRes),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                                )
                            }
                            item(key = "group_card_${group.name}") {
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(16.dp),
                                    colors = CardDefaults.cardColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                    ),
                                ) {
                                    groupItems.forEachIndexed { idx, record ->
                                        if (idx > 0) {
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

                        item(key = "clear_all_history") {
                            Spacer(Modifier.height(4.dp))
                            OutlinedButton(
                                onClick = { showClearConfirm = true },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag(ActivityTestTags.CLEAR_HISTORY_BUTTON),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.DeleteOutline,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.activity_btn_clear_all))
                            }
                            Spacer(Modifier.height(12.dp))
                        }
                    }
                }
            }

            ActivitySegment.LOGS -> {
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    logsContent()
                }
            }
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text(stringResource(R.string.settings_clear_all_histories_confirm_title)) },
            text = { Text(stringResource(R.string.settings_clear_all_histories_confirm_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearConfirm = false
                        onClearAllHistories()
                    },
                ) {
                    Text(stringResource(R.string.common_btn_clear))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text(stringResource(R.string.common_btn_cancel))
                }
            },
        )
    }
}
