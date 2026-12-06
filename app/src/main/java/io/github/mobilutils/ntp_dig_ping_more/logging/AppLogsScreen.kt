package io.github.mobilutils.ntp_dig_ping_more.logging

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.WrapText
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.mobilutils.ntp_dig_ping_more.LocalAppSnackbarHostState
import io.github.mobilutils.ntp_dig_ping_more.R
import kotlinx.coroutines.launch

private enum class PendingExportAction {
    SHARE,
    SAVE,
    COPY,
}

/**
 * Full-screen diagnostic log viewer and exporter.
 * TopAppBar is provided by `AppRoot`'s shared `Scaffold`.
 */
@Composable
fun AppLogsScreen(
    initialCategory: LogCategory? = null,
    viewModel: AppLogsViewModel = viewModel(
        key = "app_logs_${initialCategory?.name ?: "all"}",
        factory = AppLogsViewModel.factory(LocalContext.current, initialCategory),
    ),
) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val snackbarHostState = LocalAppSnackbarHostState.current
    val scope = rememberCoroutineScope()

    var pendingAction by remember { mutableStateOf<PendingExportAction?>(null) }
    var pendingSaveFilteredOnly by remember { mutableStateOf(false) }
    var showScopeDialogFor by remember { mutableStateOf<PendingExportAction?>(null) }
    var showClearConfirmDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.markErrorsRead()
    }

    val saveDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val content = viewModel.buildExportPayload(context, filteredOnly = pendingSaveFilteredOnly)
                val result = LogExporter.writeToSafUri(context, uri, content)
                val msg = if (result.isSuccess) {
                    context.getString(R.string.logs_saved_success)
                } else {
                    context.getString(R.string.logs_export_failed)
                }
                snackbarHostState?.showSnackbar(msg)
            }
        }
    }

    fun executeExport(action: PendingExportAction, filteredOnly: Boolean) {
        when (action) {
            PendingExportAction.SHARE -> {
                scope.launch {
                    runCatching {
                        val content = viewModel.buildExportPayload(context, filteredOnly)
                        val intent = LogExporter.createShareIntent(
                            context = context,
                            content = content,
                            chooserTitle = context.getString(R.string.logs_share_chooser_title),
                        )
                        context.startActivity(intent)
                    }.onFailure {
                        snackbarHostState?.showSnackbar(context.getString(R.string.logs_export_failed))
                    }
                }
            }
            PendingExportAction.SAVE -> {
                pendingSaveFilteredOnly = filteredOnly
                saveDocumentLauncher.launch(LogExporter.generateExportFileName())
            }
            PendingExportAction.COPY -> {
                val text = viewModel.formatClipboardText(filteredOnly)
                val count = if (filteredOnly) uiState.filteredEntries.size else uiState.allEntries.size
                copyLogsToClipboard(context, text)
                scope.launch {
                    snackbarHostState?.showSnackbar(
                        context.getString(R.string.logs_copied_count, count)
                    )
                }
            }
        }
    }

    fun requestExport(action: PendingExportAction) {
        if (uiState.allEntries.isEmpty() && !(action != PendingExportAction.COPY && uiState.includeLogcatOnExport)) {
            scope.launch {
                snackbarHostState?.showSnackbar(context.getString(R.string.logs_empty_export_notice))
            }
            return
        }
        if (uiState.hasActiveFilter && uiState.filteredEntries.size != uiState.allEntries.size) {
            showScopeDialogFor = action
        } else {
            executeExport(action, filteredOnly = false)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // ── Summary + Primary Export Bar ─────────────────────────────────────
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (uiState.hasActiveFilter) {
                                stringResource(
                                    R.string.logs_summary_filtered,
                                    uiState.filteredEntries.size,
                                    uiState.allEntries.size,
                                )
                            } else {
                                stringResource(R.string.logs_summary_total, uiState.allEntries.size)
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = when {
                                !uiState.loggingEnabled -> stringResource(R.string.logs_status_disabled)
                                uiState.verboseEnabled -> stringResource(R.string.logs_status_verbose)
                                else -> stringResource(R.string.logs_status_standard)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (uiState.isExporting) {
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .padding(end = 8.dp)
                                    .size(20.dp),
                                strokeWidth = 2.dp,
                            )
                        }
                        IconButton(onClick = viewModel::toggleWrapLines) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.WrapText,
                                contentDescription = stringResource(R.string.logs_cd_toggle_wrap),
                                tint = if (uiState.wrapLines) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                        IconButton(
                            onClick = { showClearConfirmDialog = true },
                            enabled = uiState.allEntries.isNotEmpty(),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.DeleteOutline,
                                contentDescription = stringResource(R.string.logs_btn_clear),
                            )
                        }
                    }
                }

                // 1-tap export actions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = { requestExport(PendingExportAction.SHARE) },
                        enabled = !uiState.isExporting,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Share,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.logs_btn_share), maxLines = 1)
                    }
                    FilledTonalButton(
                        onClick = { requestExport(PendingExportAction.SAVE) },
                        enabled = !uiState.isExporting,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.SaveAlt,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.logs_btn_save), maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { requestExport(PendingExportAction.COPY) },
                        enabled = uiState.allEntries.isNotEmpty(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.logs_btn_copy), maxLines = 1)
                    }
                }

                // Compact include-logcat toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.logs_include_logcat_short),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Switch(
                        checked = uiState.includeLogcatOnExport,
                        onCheckedChange = viewModel::setIncludeLogcatOnExport,
                    )
                }
            }
        }

        // ── Search & Filters ─────────────────────────────────────────────────
        LogFilterControls(
            searchQuery = uiState.searchQuery,
            onSearchQueryChange = viewModel::setSearchQuery,
            levelFilter = uiState.levelFilter,
            onLevelFilterChange = viewModel::setLevelFilter,
            selectedCategory = uiState.selectedCategory,
            onCategoryChange = viewModel::setCategoryFilter,
        )

        // ── Log List ─────────────────────────────────────────────────────────
        LogEntriesList(
            entries = uiState.filteredEntries,
            wrapLines = uiState.wrapLines,
            onCopyEntry = { entry ->
                copyLogsToClipboard(context, entry.toFormattedBlock())
                scope.launch {
                    snackbarHostState?.showSnackbar(context.getString(R.string.logs_entry_copied))
                }
            },
            modifier = Modifier.weight(1f),
        )
    }

    // Export Filtered vs All choice when filter is active
    showScopeDialogFor?.let { action ->
        AlertDialog(
            onDismissRequest = { showScopeDialogFor = null },
            title = { Text(stringResource(R.string.logs_export_scope_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.logs_export_scope_message,
                        uiState.filteredEntries.size,
                        uiState.allEntries.size,
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showScopeDialogFor = null
                        executeExport(action, filteredOnly = true)
                    },
                    enabled = uiState.filteredEntries.isNotEmpty(),
                ) {
                    Text(stringResource(R.string.logs_export_filtered, uiState.filteredEntries.size))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showScopeDialogFor = null
                        executeExport(action, filteredOnly = false)
                    }
                ) {
                    Text(stringResource(R.string.logs_export_all, uiState.allEntries.size))
                }
            },
        )
    }

    if (showClearConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showClearConfirmDialog = false },
            title = { Text(stringResource(R.string.logs_clear_confirm_title)) },
            text = { Text(stringResource(R.string.logs_clear_confirm_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearConfirmDialog = false
                        viewModel.clearLogs()
                        scope.launch {
                            val res = snackbarHostState?.showSnackbar(
                                message = context.getString(R.string.logs_cleared_snackbar),
                                actionLabel = context.getString(R.string.logs_btn_undo),
                                duration = SnackbarDuration.Short,
                            )
                            if (res == SnackbarResult.ActionPerformed) {
                                viewModel.undoClear()
                            }
                        }
                    }
                ) {
                    Text(stringResource(R.string.logs_btn_clear))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirmDialog = false }) {
                    Text(stringResource(R.string.common_btn_cancel))
                }
            },
        )
    }
}

/**
 * Contextual "above other views" Quick-Peek sheet opened from the `TopAppBar` action icon.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickLogsBottomSheet(
    contextualCategories: Set<LogCategory>,
    onDismiss: () -> Unit,
    onOpenFullView: (LogCategory?) -> Unit,
    viewModel: AppLogsViewModel = viewModel(
        key = "quick_peek_logs",
        factory = AppLogsViewModel.factory(LocalContext.current),
    ),
) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    var localFeedback by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        viewModel.markErrorsRead()
    }

    LaunchedEffect(contextualCategories) {
        viewModel.setContextualCategories(contextualCategories)
    }

    LaunchedEffect(localFeedback) {
        if (localFeedback != null) {
            kotlinx.coroutines.delay(2200L)
            localFeedback = null
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.85f)
                .padding(bottom = 16.dp),
        ) {
            // Sheet Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Filled.Description,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.logs_quick_peek_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = localFeedback ?: stringResource(
                            R.string.logs_summary_filtered,
                            uiState.filteredEntries.size,
                            uiState.allEntries.size,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                IconButton(
                    onClick = {
                        scope.launch {
                            runCatching {
                                val useFiltered = uiState.hasActiveFilter && uiState.filteredEntries.isNotEmpty()
                                val content = viewModel.buildExportPayload(context, filteredOnly = useFiltered)
                                val intent = LogExporter.createShareIntent(
                                    context = context,
                                    content = content,
                                    chooserTitle = context.getString(R.string.logs_share_chooser_title),
                                )
                                context.startActivity(intent)
                            }.onFailure {
                                localFeedback = context.getString(R.string.logs_export_failed)
                            }
                        }
                    },
                    enabled = !uiState.isExporting,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Share,
                        contentDescription = stringResource(R.string.logs_btn_share),
                    )
                }

                IconButton(
                    onClick = {
                        val targetCategory = if (uiState.useContextualFilter && contextualCategories.size == 1) {
                            contextualCategories.first()
                        } else {
                            null
                        }
                        onDismiss()
                        onOpenFullView(targetCategory)
                    }
                ) {
                    Icon(
                        imageVector = Icons.Filled.OpenInFull,
                        contentDescription = stringResource(R.string.logs_btn_open_full_view),
                    )
                }
            }

            // Quick chips: All / Errors / Current Tool
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    FilterChip(
                        selected = !uiState.useContextualFilter && uiState.levelFilter == LogLevelFilter.ALL,
                        onClick = {
                            viewModel.setUseContextualFilter(false)
                            viewModel.setLevelFilter(LogLevelFilter.ALL)
                        },
                        label = { Text(stringResource(R.string.logs_filter_all)) },
                    )
                }
                item {
                    FilterChip(
                        selected = uiState.levelFilter == LogLevelFilter.ERROR_ONLY,
                        onClick = {
                            val next = if (uiState.levelFilter == LogLevelFilter.ERROR_ONLY) {
                                LogLevelFilter.ALL
                            } else {
                                LogLevelFilter.ERROR_ONLY
                            }
                            viewModel.setLevelFilter(next)
                        },
                        label = { Text(stringResource(R.string.logs_filter_errors)) },
                    )
                }
                if (contextualCategories.isNotEmpty()) {
                    item {
                        FilterChip(
                            selected = uiState.useContextualFilter,
                            onClick = { viewModel.setUseContextualFilter(!uiState.useContextualFilter) },
                            label = { Text(stringResource(R.string.logs_filter_current_tool)) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            ),
                        )
                    }
                }
            }

            HorizontalDivider()

            LogEntriesList(
                entries = uiState.filteredEntries,
                wrapLines = uiState.wrapLines,
                onCopyEntry = { entry ->
                    copyLogsToClipboard(context, entry.toFormattedBlock())
                    localFeedback = context.getString(R.string.logs_entry_copied)
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun LogFilterControls(
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    levelFilter: LogLevelFilter,
    onLevelFilterChange: (LogLevelFilter) -> Unit,
    selectedCategory: LogCategory?,
    onCategoryChange: (LogCategory?) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchQueryChange,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            placeholder = { Text(stringResource(R.string.logs_search_placeholder)) },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = null,
                )
            },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { onSearchQueryChange("") }) {
                        Icon(
                            imageVector = Icons.Filled.Clear,
                            contentDescription = stringResource(R.string.common_btn_clear),
                        )
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
        )

        // Severity filter row
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val levelItems = listOf(
                LogLevelFilter.ALL to R.string.logs_filter_all,
                LogLevelFilter.INFO_PLUS to R.string.logs_filter_info_plus,
                LogLevelFilter.WARN_PLUS to R.string.logs_filter_warn_plus,
                LogLevelFilter.ERROR_ONLY to R.string.logs_filter_errors,
            )
            items(levelItems) { (filter, labelRes) ->
                FilterChip(
                    selected = levelFilter == filter,
                    onClick = { onLevelFilterChange(filter) },
                    label = { Text(stringResource(labelRes)) },
                )
            }
        }

        // Category filter row
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                FilterChip(
                    selected = selectedCategory == null,
                    onClick = { onCategoryChange(null) },
                    label = { Text(stringResource(R.string.logs_filter_all_tools)) },
                )
            }
            items(LogCategory.entries) { category ->
                FilterChip(
                    selected = selectedCategory == category,
                    onClick = {
                        onCategoryChange(if (selectedCategory == category) null else category)
                    },
                    label = { Text(stringResource(category.labelResId)) },
                )
            }
        }
    }
}

@Composable
private fun LogEntriesList(
    entries: List<LogEntry>,
    wrapLines: Boolean,
    onCopyEntry: (LogEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val expandedIds = remember { mutableStateMapOf<Long, Boolean>() }

    var lastSeenCount by remember { mutableIntStateOf(entries.size) }
    var unseenNewCount by remember { mutableIntStateOf(0) }

    val isAtBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            info.totalItemsCount == 0 || lastVisible >= info.totalItemsCount - 2
        }
    }

    LaunchedEffect(entries.size) {
        val delta = entries.size - lastSeenCount
        if (entries.isEmpty()) {
            unseenNewCount = 0
        } else if (delta > 0) {
            if (isAtBottom) {
                unseenNewCount = 0
                listState.animateScrollToItem(entries.lastIndex)
            } else {
                unseenNewCount += delta
            }
        }
        lastSeenCount = entries.size
    }

    LaunchedEffect(isAtBottom) {
        if (isAtBottom) {
            unseenNewCount = 0
        }
    }

    Box(modifier = modifier.fillMaxWidth()) {
        if (entries.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.logs_empty_state),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(entries, key = { it.id }) { entry ->
                    val expanded = expandedIds[entry.id] == true
                    LogEntryRow(
                        entry = entry,
                        expanded = expanded,
                        wrapLines = wrapLines,
                        onToggleExpand = {
                            expandedIds[entry.id] = !expanded
                        },
                        onCopy = { onCopyEntry(entry) },
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = !isAtBottom && entries.isNotEmpty(),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp),
        ) {
            SmallFloatingActionButton(
                onClick = {
                    unseenNewCount = 0
                    scope.launch {
                        if (entries.isNotEmpty()) {
                            listState.animateScrollToItem(entries.lastIndex)
                        }
                    }
                },
                elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 3.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.ArrowDownward,
                        contentDescription = stringResource(R.string.logs_cd_jump_latest),
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = if (unseenNewCount > 0) {
                            stringResource(R.string.logs_jump_latest_count, unseenNewCount)
                        } else {
                            stringResource(R.string.logs_jump_latest)
                        },
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
    }
}

@Composable
private fun LogEntryRow(
    entry: LogEntry,
    expanded: Boolean,
    wrapLines: Boolean,
    onToggleExpand: () -> Unit,
    onCopy: () -> Unit,
) {
    val (levelBg, levelFg) = when (entry.level) {
        LogLevel.ERROR -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        LogLevel.WARN -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        LogLevel.INFO -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        LogLevel.DEBUG -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
    }

    val hasDetails = !entry.details.isNullOrBlank()

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggleExpand),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = entry.formattedTime.substringAfter(' '),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = levelBg,
                ) {
                    Text(
                        text = entry.level.label,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        fontWeight = FontWeight.Bold,
                        color = levelFg,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }

                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Text(
                        text = entry.category.tag,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }

                Spacer(Modifier.weight(1f))

                if (expanded) {
                    IconButton(
                        onClick = onCopy,
                        modifier = Modifier.size(24.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ContentCopy,
                            contentDescription = stringResource(R.string.common_cd_copy),
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }

                if (hasDetails || expanded) {
                    Icon(
                        imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            val textModifier = if (wrapLines) {
                Modifier.fillMaxWidth()
            } else {
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            }

            Text(
                text = entry.message,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                ),
                maxLines = if (expanded || !wrapLines) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Ellipsis,
                modifier = textModifier,
            )

            if (expanded && !entry.details.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            shape = RoundedCornerShape(6.dp),
                        )
                        .padding(8.dp)
                        .let { mod ->
                            if (wrapLines) mod else mod.horizontalScroll(rememberScrollState())
                        },
                ) {
                    Text(
                        text = entry.details,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private fun copyLogsToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("App Logs", text))
}
