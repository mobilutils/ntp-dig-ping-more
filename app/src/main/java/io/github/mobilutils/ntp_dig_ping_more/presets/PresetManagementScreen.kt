package io.github.mobilutils.ntp_dig_ping_more.presets

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.mobilutils.ntp_dig_ping_more.CurlRepository
import io.github.mobilutils.ntp_dig_ping_more.DigRecordType
import io.github.mobilutils.ntp_dig_ping_more.LocalAppSnackbarHostState
import io.github.mobilutils.ntp_dig_ping_more.PortScannerProtocol
import io.github.mobilutils.ntp_dig_ping_more.PortSpecParseResult
import io.github.mobilutils.ntp_dig_ping_more.PortSpecParser
import io.github.mobilutils.ntp_dig_ping_more.R
import io.github.mobilutils.ntp_dig_ping_more.ResolveTargetParseResult
import io.github.mobilutils.ntp_dig_ping_more.SensitiveHeaderHelper
import io.github.mobilutils.ntp_dig_ping_more.UiText
import io.github.mobilutils.ntp_dig_ping_more.logging.LogExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun PresetManagementScreen(
    initialTab: PresetMgmtTab? = null,
    viewModel: PresetManagementViewModel = viewModel(
        factory = PresetManagementViewModel.factory(LocalContext.current)
    ),
) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val snackbarHostState = LocalAppSnackbarHostState.current
    val onRunCompiledBulk = LocalRunCompiledBulk.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(initialTab) {
        if (initialTab != null) {
            viewModel.selectTab(initialTab)
        }
    }

    var showOverflowMenu by remember { mutableStateOf(false) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var editingPreset by remember { mutableStateOf<Preset?>(null) }
    var renamingPreset by remember { mutableStateOf<Preset?>(null) }
    var pendingDeletePreset by remember { mutableStateOf<Preset?>(null) }
    var showCreateEnvDialog by remember { mutableStateOf(false) }
    var editingEnvironment by remember { mutableStateOf<PresetEnvironment?>(null) }
    var renamingEnvironment by remember { mutableStateOf<PresetEnvironment?>(null) }
    var pendingDeleteEnvironment by remember { mutableStateOf<PresetEnvironment?>(null) }
    var workflowDraftInit by remember { mutableStateOf<WorkflowDraftInit?>(null) }
    var renamingWorkflow by remember { mutableStateOf<PresetWorkflow?>(null) }
    var pendingDeleteWorkflow by remember { mutableStateOf<PresetWorkflow?>(null) }
    var pendingBulkJsonExport by remember { mutableStateOf<Triple<String, String, String>?>(null) }
    var multiSelectMode by remember { mutableStateOf(false) }
    var selectedPresetOrder by remember { mutableStateOf<List<PresetRef>>(emptyList()) }
    var showPasteDialog by remember { mutableStateOf(false) }

    LaunchedEffect(uiState.activeTab) {
        if (uiState.activeTab != PresetMgmtTab.PRESETS && multiSelectMode) {
            multiSelectMode = false
            selectedPresetOrder = emptyList()
        }
    }

    val presetByRef = remember(uiState.catalogPresets) {
        uiState.catalogPresets.associateBy { it.ref }
    }
    val validSelectedPresetOrder = remember(selectedPresetOrder, presetByRef) {
        selectedPresetOrder.filter { it in presetByRef }
    }

    val importFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val readResult = readBoundedTextFromUri(
                    context = context,
                    uri = uri,
                    maxBytes = PresetJsonCodec.MAX_IMPORT_BYTES + 1,
                )
                readResult.onSuccess { content ->
                    viewModel.parseAndPreviewImport(content)
                }.onFailure { err ->
                    snackbarHostState?.showSnackbar(
                        context.getString(
                            R.string.preset_import_error_read_file,
                            err.message ?: "Unknown error",
                        )
                    )
                }
            }
        }
    }

    val exportFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        val payload = uiState.pendingExport?.json
        if (uri != null && payload != null) {
            scope.launch {
                val res = LogExporter.writeToSafUri(context, uri, payload)
                res.onSuccess {
                    viewModel.dismissExportDialog()
                    snackbarHostState?.showSnackbar(
                        context.getString(R.string.preset_export_saved_msg)
                    )
                }.onFailure { err ->
                    snackbarHostState?.showSnackbar(
                        context.getString(
                            R.string.preset_export_save_failed_msg,
                            err.message ?: "Unknown error",
                        )
                    )
                }
            }
        }
    }

    val exportBulkFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        val payload = pendingBulkJsonExport?.third
        if (uri != null && payload != null) {
            scope.launch {
                val res = LogExporter.writeToSafUri(context, uri, payload)
                res.onSuccess {
                    pendingBulkJsonExport = null
                    snackbarHostState?.showSnackbar(
                        context.getString(R.string.preset_export_saved_msg)
                    )
                }.onFailure { err ->
                    snackbarHostState?.showSnackbar(
                        context.getString(
                            R.string.preset_export_save_failed_msg,
                            err.message ?: "Unknown error",
                        )
                    )
                }
            }
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.snackbarEvents.collect { event ->
            val msg = event.message.resolve(context)
            val result = snackbarHostState?.showSnackbar(
                message = msg,
                actionLabel = if (event.offersUndo) context.getString(R.string.preset_import_undo_action) else null,
                duration = if (event.offersUndo) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (event.offersUndo && result == SnackbarResult.ActionPerformed) {
                viewModel.undoLastImport()
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // ── Segmented Toggle: Presets | Environments | Workflows ─────────────
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            SegmentedButton(
                selected = uiState.activeTab == PresetMgmtTab.PRESETS,
                onClick = { viewModel.selectTab(PresetMgmtTab.PRESETS) },
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 3),
                icon = {},
                label = {
                    Text(
                        text = stringResource(R.string.preset_mgmt_tab_presets, uiState.totalCount),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
            SegmentedButton(
                selected = uiState.activeTab == PresetMgmtTab.ENVIRONMENTS,
                onClick = { viewModel.selectTab(PresetMgmtTab.ENVIRONMENTS) },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 3),
                icon = {},
                label = {
                    Text(
                        text = stringResource(R.string.preset_mgmt_tab_environments, uiState.totalEnvironmentCount),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
            SegmentedButton(
                selected = uiState.activeTab == PresetMgmtTab.WORKFLOWS,
                onClick = { viewModel.selectTab(PresetMgmtTab.WORKFLOWS) },
                shape = SegmentedButtonDefaults.itemShape(index = 2, count = 3),
                icon = {},
                label = {
                    Text(
                        text = stringResource(R.string.preset_mgmt_tab_workflows, uiState.totalWorkflowCount),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }

        // ── Search & top action toolbar ──────────────────────────────────────
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = uiState.searchQuery,
                onValueChange = viewModel::onSearchQueryChange,
                placeholder = {
                    Text(
                        stringResource(
                            when (uiState.activeTab) {
                                PresetMgmtTab.ENVIRONMENTS -> R.string.env_mgmt_search_hint
                                PresetMgmtTab.WORKFLOWS -> R.string.wf_mgmt_search_hint
                                PresetMgmtTab.PRESETS -> R.string.preset_mgmt_search_hint
                            }
                        )
                    )
                },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (uiState.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { viewModel.onSearchQueryChange("") }) {
                            Icon(Icons.Filled.Clear, contentDescription = stringResource(R.string.common_btn_clear))
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )

            if (uiState.activeTab == PresetMgmtTab.PRESETS && uiState.totalCount >= 2) {
                FilledTonalButton(
                    onClick = {
                        multiSelectMode = !multiSelectMode
                        if (!multiSelectMode) selectedPresetOrder = emptyList()
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp),
                    modifier = Modifier.testTag(PresetTestTags.MANAGEMENT_MULTI_SELECT_TOGGLE),
                ) {
                    Icon(
                        imageVector = if (multiSelectMode) Icons.Filled.Check else Icons.Filled.SelectAll,
                        contentDescription = stringResource(R.string.preset_mgmt_cd_multi_select),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            FilledTonalButton(
                onClick = {
                    when (uiState.activeTab) {
                        PresetMgmtTab.ENVIRONMENTS -> showCreateEnvDialog = true
                        PresetMgmtTab.WORKFLOWS -> workflowDraftInit = WorkflowDraftInit()
                        PresetMgmtTab.PRESETS -> showCreateDialog = true
                    }
                },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Add,
                    contentDescription = stringResource(
                        when (uiState.activeTab) {
                            PresetMgmtTab.ENVIRONMENTS -> R.string.env_mgmt_cd_create
                            PresetMgmtTab.WORKFLOWS -> R.string.wf_mgmt_cd_create
                            PresetMgmtTab.PRESETS -> R.string.preset_mgmt_cd_create
                        }
                    ),
                    modifier = Modifier.size(20.dp),
                )
            }

            Box {
                IconButton(onClick = { showOverflowMenu = true }) {
                    Icon(
                        imageVector = Icons.Filled.MoreVert,
                        contentDescription = stringResource(R.string.preset_mgmt_cd_more_actions),
                    )
                }
                DropdownMenu(
                    expanded = showOverflowMenu,
                    onDismissRequest = { showOverflowMenu = false },
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.preset_mgmt_menu_import_file)) },
                        leadingIcon = { Icon(Icons.Filled.FileOpen, contentDescription = null) },
                        onClick = {
                            showOverflowMenu = false
                            importFileLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.preset_mgmt_menu_import_paste)) },
                        leadingIcon = { Icon(Icons.Filled.ContentCopy, contentDescription = null) },
                        onClick = {
                            showOverflowMenu = false
                            showPasteDialog = true
                        },
                    )
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.preset_mgmt_menu_export_personal)) },
                        leadingIcon = { Icon(Icons.Filled.UploadFile, contentDescription = null) },
                        onClick = {
                            showOverflowMenu = false
                            viewModel.prepareExport(includeManaged = false)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.preset_mgmt_menu_export_all)) },
                        leadingIcon = { Icon(Icons.Filled.Download, contentDescription = null) },
                        onClick = {
                            showOverflowMenu = false
                            viewModel.prepareExport(includeManaged = true)
                        },
                    )
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.preset_mgmt_menu_sample_pack)) },
                        leadingIcon = { Icon(Icons.Filled.Bookmarks, contentDescription = null) },
                        onClick = {
                            showOverflowMenu = false
                            viewModel.loadSamplePack()
                        },
                    )
                    if (uiState.canUndoImport) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.preset_mgmt_menu_undo_import)) },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = null) },
                            onClick = {
                                showOverflowMenu = false
                                viewModel.undoLastImport()
                            },
                        )
                    }
                }
            }
        }

        // ── MDM Managed Status Card (when managed or diagnostic error/diff exists) ──
        val diag = uiState.mdmDiagnostics
        if (
            uiState.managedCount > 0 ||
            uiState.managedEnvironmentCount > 0 ||
            uiState.managedWorkflowCount > 0 ||
            diag.lastParseError != null ||
            diag.lastDiff != null
        ) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Lock,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        Text(
                            text = stringResource(R.string.preset_mgmt_mdm_status_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                    val diff = diag.lastDiff
                    Text(
                        text = stringResource(
                            R.string.preset_mgmt_mdm_diff_summary,
                            uiState.managedCount,
                            diff?.added ?: 0,
                            diff?.updated ?: 0,
                            diff?.removed ?: 0,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                    val hasEnvDiff = diff != null && (diff.envAdded > 0 || diff.envUpdated > 0 || diff.envRemoved > 0)
                    if (uiState.managedEnvironmentCount > 0 || hasEnvDiff) {
                        Text(
                            text = stringResource(
                                R.string.env_mgmt_mdm_diff_summary,
                                uiState.managedEnvironmentCount,
                                diff?.envAdded ?: 0,
                                diff?.envUpdated ?: 0,
                                diff?.envRemoved ?: 0,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                    val hasWfDiff = diff != null && (diff.workflowAdded > 0 || diff.workflowUpdated > 0 || diff.workflowRemoved > 0)
                    if (uiState.managedWorkflowCount > 0 || hasWfDiff) {
                        Text(
                            text = stringResource(
                                R.string.wf_mgmt_mdm_diff_summary,
                                uiState.managedWorkflowCount,
                                diff?.workflowAdded ?: 0,
                                diff?.workflowUpdated ?: 0,
                                diff?.workflowRemoved ?: 0,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                    diag.lastParseError?.let { err ->
                        Text(
                            text = stringResource(R.string.preset_mgmt_mdm_parse_error, err),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }

        // ── Source & Tag Filters ─────────────────────────────────────────────
        val hasItemsInTab = when (uiState.activeTab) {
            PresetMgmtTab.ENVIRONMENTS -> uiState.totalEnvironmentCount > 0
            PresetMgmtTab.WORKFLOWS -> uiState.totalWorkflowCount > 0
            PresetMgmtTab.PRESETS -> uiState.totalCount > 0
        }
        if (hasItemsInTab) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilterChip(
                    selected = uiState.selectedSourceFilter == null,
                    onClick = { viewModel.onSourceFilterSelected(null) },
                    label = { Text(stringResource(R.string.preset_mgmt_source_all)) },
                )
                FilterChip(
                    selected = uiState.selectedSourceFilter == PresetSource.MDM,
                    onClick = { viewModel.onSourceFilterSelected(PresetSource.MDM) },
                    leadingIcon = {
                        Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(15.dp))
                    },
                    label = { Text(stringResource(R.string.preset_source_mdm)) },
                )
                FilterChip(
                    selected = uiState.selectedSourceFilter == PresetSource.LOCAL,
                    onClick = { viewModel.onSourceFilterSelected(PresetSource.LOCAL) },
                    label = { Text(stringResource(R.string.preset_source_local)) },
                )
                FilterChip(
                    selected = uiState.selectedSourceFilter == PresetSource.IMPORTED,
                    onClick = { viewModel.onSourceFilterSelected(PresetSource.IMPORTED) },
                    label = { Text(stringResource(R.string.preset_source_imported)) },
                )
            }

            if (
                (uiState.activeTab == PresetMgmtTab.PRESETS || uiState.activeTab == PresetMgmtTab.WORKFLOWS) &&
                uiState.availableTags.isNotEmpty()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(
                        selected = uiState.selectedTag == null,
                        onClick = { viewModel.onTagSelected(null) },
                        label = { Text(stringResource(R.string.preset_picker_all_tags)) },
                    )
                    uiState.availableTags.forEach { tag ->
                        FilterChip(
                            selected = uiState.selectedTag == tag,
                            onClick = { viewModel.onTagSelected(tag) },
                            label = { Text(tag) },
                        )
                    }
                }
            }
        }

        // ── Main Content: Presets vs Environments vs Workflows ───────────────
        if (uiState.activeTab == PresetMgmtTab.ENVIRONMENTS) {
            if (uiState.totalEnvironmentCount == 0) {
                EmptyEnvironmentsState(
                    onCreate = { showCreateEnvDialog = true },
                    onLoadSampleEnvironment = viewModel::loadSampleEnvironment,
                    onImportFile = { importFileLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                    onPasteJson = { showPasteDialog = true },
                )
            } else if (uiState.filteredEnvironments.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.env_mgmt_no_matches),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .testTag(PresetTestTags.ENVIRONMENT_MANAGEMENT_LIST),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 16.dp),
                ) {
                    items(
                        items = uiState.filteredEnvironments,
                        key = { "env_${it.ref.toStorageKey()}" },
                        contentType = { "environment_row" },
                    ) { env ->
                        val isActive = env.ref == uiState.activeEnvironmentRef
                        val missing = uiState.environmentMissingRefs[env.ref].orEmpty()
                        val envRunLabel = stringResource(R.string.bulk_source_environment, env.name)
                        EnvironmentListCard(
                            environment = env,
                            catalogPresets = uiState.catalogPresets,
                            isActive = isActive,
                            overrides = if (isActive) uiState.activeEnvironmentOverrides else emptyList(),
                            missingRefs = missing,
                            onActivate = { viewModel.selectEnvironment(env.ref) },
                            onReapply = { viewModel.selectEnvironment(env.ref, forceReapply = true) },
                            onDeactivate = { viewModel.selectEnvironment(null) },
                            onRunAll = if (onRunCompiledBulk != null && env.selections.isNotEmpty()) {
                                {
                                    val config = PresetBulkCompiler.compileEnvironmentRun(
                                        environment = env,
                                        catalog = uiState.catalogSnapshot,
                                    )
                                    onRunCompiledBulk(
                                        CompiledBulkLaunch(config = config, sourceLabel = envRunLabel, autoRun = true)
                                    )
                                }
                            } else null,
                            onRename = { renamingEnvironment = env },
                            onEdit = { editingEnvironment = env },
                            onDuplicate = { viewModel.duplicateEnvironment(env) },
                            onExport = {
                                viewModel.prepareExport(
                                    includeManaged = env.source == PresetSource.MDM,
                                    singleEnvironment = env,
                                    includeReferencedPresets = true,
                                )
                            },
                            onDelete = { pendingDeleteEnvironment = env },
                        )
                    }
                }
            }
        } else if (uiState.activeTab == PresetMgmtTab.WORKFLOWS) {
            if (uiState.totalWorkflowCount == 0) {
                EmptyWorkflowsState(
                    onCreate = { workflowDraftInit = WorkflowDraftInit() },
                    onLoadSampleWorkflow = viewModel::loadSampleWorkflow,
                    onImportFile = { importFileLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                    onPasteJson = { showPasteDialog = true },
                )
            } else if (uiState.filteredWorkflows.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.wf_mgmt_no_matches),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .testTag(PresetTestTags.WORKFLOW_MANAGEMENT_LIST),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 16.dp),
                ) {
                    items(
                        items = uiState.filteredWorkflows,
                        key = { "wf_${it.ref.toStorageKey()}" },
                        contentType = { "workflow_row" },
                    ) { wf ->
                        val missing = uiState.workflowMissingRefs[wf.ref].orEmpty()
                        val wfRunLabel = stringResource(R.string.bulk_source_workflow, wf.name)
                        WorkflowListCard(
                            workflow = wf,
                            catalog = uiState.catalogSnapshot,
                            missingRefs = missing,
                            onRun = {
                                val config = PresetBulkCompiler.compileWorkflowRun(
                                    workflow = wf,
                                    catalog = uiState.catalogSnapshot,
                                )
                                onRunCompiledBulk?.invoke(
                                    CompiledBulkLaunch(config = config, sourceLabel = wfRunLabel, autoRun = true)
                                )
                            },
                            onRename = { renamingWorkflow = wf },
                            onEdit = { workflowDraftInit = WorkflowDraftInit(editingWorkflow = wf) },
                            onDuplicate = { viewModel.duplicateWorkflow(wf) },
                            onExportPresetPack = {
                                viewModel.prepareExport(
                                    includeManaged = wf.source == PresetSource.MDM,
                                    singleWorkflow = wf,
                                    includeReferencedPresets = true,
                                )
                            },
                            onExportBulkJson = {
                                val compiled = PresetBulkCompiler.compileWorkflowRun(
                                    workflow = wf,
                                    catalog = uiState.catalogSnapshot,
                                )
                                val slug = wf.name.trim().lowercase()
                                    .replace(Regex("[^a-z0-9]+"), "-")
                                    .trim('-')
                                    .ifEmpty { wf.id }
                                pendingBulkJsonExport = Triple(
                                    wf.name,
                                    "ntp-dig-ping-bulk-$slug.json",
                                    PresetBulkCompiler.toBulkJson(compiled),
                                )
                            },
                            onDelete = { pendingDeleteWorkflow = wf },
                        )
                    }
                }
            }
        } else if (uiState.totalCount == 0) {
            EmptyPresetsState(
                onCreate = { showCreateDialog = true },
                onImportFile = { importFileLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                onPasteJson = { showPasteDialog = true },
                onLoadSamplePack = viewModel::loadSamplePack,
            )
        } else if (uiState.groupedPresets.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.preset_mgmt_no_matches),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            val orderedVisiblePresets = remember(uiState.groupedPresets) {
                uiState.groupedPresets.values.flatten()
            }
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .testTag(PresetTestTags.MANAGEMENT_LIST),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                uiState.groupedPresets.forEach { (feature, presetsForFeature) ->
                    item(key = "feature_header_${feature.name}", contentType = "header") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp, bottom = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "${stringResource(featureLabelRes(feature))} (${presetsForFeature.size})",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            if (!multiSelectMode && presetsForFeature.size >= 2 && onRunCompiledBulk != null) {
                                val runLabel = stringResource(R.string.bulk_source_multi_preset, presetsForFeature.size)
                                TextButton(
                                    onClick = {
                                        val config = PresetBulkCompiler.compileMultiPresetRun(
                                            presets = presetsForFeature,
                                            catalog = uiState.catalogSnapshot,
                                        )
                                        onRunCompiledBulk(
                                            CompiledBulkLaunch(
                                                config = config,
                                                sourceLabel = runLabel,
                                                autoRun = true,
                                            )
                                        )
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.PlayArrow,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = stringResource(
                                            R.string.preset_mgmt_btn_run_all_feature,
                                            presetsForFeature.size,
                                        ),
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                }
                            }
                        }
                    }
                    items(
                        items = presetsForFeature,
                        key = { it.ref.toStorageKey() },
                        contentType = { "preset_row" },
                    ) { preset ->
                        val selectionIdx = if (multiSelectMode) {
                            val idx = validSelectedPresetOrder.indexOf(preset.ref)
                            if (idx >= 0) idx + 1 else null
                        } else {
                            null
                        }
                        ManagedPresetListCard(
                            preset = preset,
                            isPinned = preset.ref in uiState.pinnedRefs,
                            multiSelectMode = multiSelectMode,
                            selectionOrderNumber = selectionIdx,
                            onToggleSelect = {
                                selectedPresetOrder = if (preset.ref in validSelectedPresetOrder) {
                                    validSelectedPresetOrder - preset.ref
                                } else {
                                    validSelectedPresetOrder + preset.ref
                                }
                            },
                            onTogglePin = { viewModel.togglePin(preset) },
                            onDuplicate = { viewModel.duplicatePreset(preset) },
                            onRename = { renamingPreset = preset },
                            onEdit = { editingPreset = preset },
                            onDelete = { pendingDeletePreset = preset },
                        )
                    }
                }
            }

            if (multiSelectMode) {
                val selectedPresets = validSelectedPresetOrder.mapNotNull { presetByRef[it] }
                val runLabel = stringResource(R.string.bulk_source_multi_preset, selectedPresets.size)
                Surface(
                    tonalElevation = 3.dp,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val currentSet = validSelectedPresetOrder.toSet()
                                    val appended = orderedVisiblePresets.map { it.ref }.filter { it !in currentSet }
                                    selectedPresetOrder = validSelectedPresetOrder + appended
                                },
                                enabled = orderedVisiblePresets.isNotEmpty(),
                            ) {
                                Text(stringResource(R.string.preset_picker_btn_select_all))
                            }
                            if (validSelectedPresetOrder.isNotEmpty()) {
                                TextButton(onClick = { selectedPresetOrder = emptyList() }) {
                                    Text(stringResource(R.string.preset_picker_btn_clear_selection))
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (onRunCompiledBulk != null) {
                                Button(
                                    onClick = {
                                        val config = PresetBulkCompiler.compileMultiPresetRun(
                                            presets = selectedPresets,
                                            catalog = uiState.catalogSnapshot,
                                        )
                                        multiSelectMode = false
                                        selectedPresetOrder = emptyList()
                                        onRunCompiledBulk(
                                            CompiledBulkLaunch(
                                                config = config,
                                                sourceLabel = runLabel,
                                                autoRun = true,
                                            )
                                        )
                                    },
                                    enabled = selectedPresets.isNotEmpty(),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag(PresetTestTags.MANAGEMENT_RUN_SELECTED_BUTTON),
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.PlayArrow,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = stringResource(
                                            R.string.preset_mgmt_btn_run_selected,
                                            selectedPresets.size,
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            FilledTonalButton(
                                onClick = {
                                    val draftSteps = selectedPresets.map { preset ->
                                        WorkflowStep.PresetCommand(
                                            feature = preset.feature,
                                            presetId = preset.id,
                                            label = preset.name,
                                        )
                                    }
                                    val selectedMap = selectedPresets.withIndex().associate { (i, p) -> i to p }
                                    workflowDraftInit = WorkflowDraftInit(
                                        editingWorkflow = null,
                                        initialSteps = draftSteps,
                                        initialSelectedPresetsByStep = selectedMap,
                                    )
                                },
                                enabled = selectedPresets.isNotEmpty(),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag(PresetTestTags.MANAGEMENT_SAVE_WORKFLOW_BUTTON),
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.PlaylistAdd,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = stringResource(R.string.preset_mgmt_btn_save_workflow),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // ── Create / Edit Preset Dialog ──────────────────────────────────────────
    if (showCreateDialog || editingPreset != null) {
        PresetFormDialog(
            editingPreset = editingPreset,
            onDismiss = {
                showCreateDialog = false
                editingPreset = null
            },
            onSave = { name, feature, cfg, ipv6, desc, tags ->
                val target = editingPreset
                if (target != null) {
                    viewModel.updatePreset(target, name, cfg, ipv6, desc, tags)
                } else {
                    viewModel.createPreset(name, feature, cfg, ipv6, desc, tags)
                }
                showCreateDialog = false
                editingPreset = null
            },
        )
    }

    // ── Quick Rename Preset Dialog ───────────────────────────────────────────
    renamingPreset?.let { toRename ->
        RenameItemDialog(
            titleRes = R.string.preset_dialog_rename_title,
            initialName = toRename.name,
            onDismiss = { renamingPreset = null },
            onConfirm = { newName ->
                viewModel.renamePreset(toRename, newName)
                renamingPreset = null
            },
        )
    }

    // ── Quick Rename Environment Dialog ──────────────────────────────────────
    renamingEnvironment?.let { toRename ->
        RenameItemDialog(
            titleRes = R.string.env_dialog_rename_title,
            initialName = toRename.name,
            onDismiss = { renamingEnvironment = null },
            onConfirm = { newName ->
                viewModel.renameEnvironment(toRename, newName)
                renamingEnvironment = null
            },
        )
    }

    // ── Delete Confirmation ──────────────────────────────────────────────────
    pendingDeletePreset?.let { toDelete ->
        AlertDialog(
            onDismissRequest = { pendingDeletePreset = null },
            title = { Text(stringResource(R.string.preset_delete_confirm_title)) },
            text = { Text(stringResource(R.string.preset_delete_confirm_message, toDelete.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deletePreset(toDelete)
                        pendingDeletePreset = null
                    }
                ) {
                    Text(
                        text = stringResource(R.string.preset_action_delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeletePreset = null }) {
                    Text(stringResource(R.string.common_btn_cancel))
                }
            },
        )
    }

    // ── Create / Edit Environment Dialog ─────────────────────────────────────
    if (showCreateEnvDialog || editingEnvironment != null) {
        val editing = editingEnvironment
        EnvironmentFormDialog(
            editingEnvironment = editing,
            isActiveEnvironment = editing != null && editing.ref == uiState.activeEnvironmentRef,
            catalogPresets = uiState.catalogPresets,
            onDismiss = {
                showCreateEnvDialog = false
                editingEnvironment = null
            },
            onSave = { name, desc, selections, selectAfterCreate, reapplyIfActive ->
                if (editing != null) {
                    viewModel.updateEnvironment(editing, name, desc, selections, reapplyIfActive)
                } else {
                    viewModel.createEnvironment(name, desc, selections, selectAfterCreate)
                }
                showCreateEnvDialog = false
                editingEnvironment = null
            },
        )
    }

    // ── Delete Environment Confirmation ──────────────────────────────────────
    pendingDeleteEnvironment?.let { toDelete ->
        AlertDialog(
            onDismissRequest = { pendingDeleteEnvironment = null },
            title = { Text(stringResource(R.string.env_delete_confirm_title)) },
            text = { Text(stringResource(R.string.env_delete_confirm_message, toDelete.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteEnvironment(toDelete)
                        pendingDeleteEnvironment = null
                    }
                ) {
                    Text(
                        text = stringResource(R.string.preset_action_delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteEnvironment = null }) {
                    Text(stringResource(R.string.common_btn_cancel))
                }
            },
        )
    }

    // ── Create / Edit Workflow Dialog ────────────────────────────────────────
    workflowDraftInit?.let { draftInit ->
        WorkflowFormDialog(
            draftInit = draftInit,
            catalog = uiState.catalogSnapshot,
            onDismiss = { workflowDraftInit = null },
            onDuplicateShadowedPreset = { personalPreset, onDuplicated ->
                viewModel.duplicatePresetForStep(personalPreset, onDuplicated)
            },
            onSave = { name, desc, tags, steps ->
                val editing = draftInit.editingWorkflow
                if (editing != null) {
                    viewModel.updateWorkflow(editing, name, desc, tags, steps)
                } else {
                    viewModel.createWorkflow(name, desc, tags, steps)
                    if (multiSelectMode) {
                        multiSelectMode = false
                        selectedPresetOrder = emptyList()
                        viewModel.selectTab(PresetMgmtTab.WORKFLOWS)
                    }
                }
                workflowDraftInit = null
            },
        )
    }

    // ── Quick Rename Workflow Dialog ─────────────────────────────────────────
    renamingWorkflow?.let { toRename ->
        RenameItemDialog(
            titleRes = R.string.wf_dialog_rename_title,
            initialName = toRename.name,
            onDismiss = { renamingWorkflow = null },
            onConfirm = { newName ->
                viewModel.renameWorkflow(toRename, newName)
                renamingWorkflow = null
            },
        )
    }

    // ── Delete Workflow Confirmation ─────────────────────────────────────────
    pendingDeleteWorkflow?.let { toDelete ->
        AlertDialog(
            onDismissRequest = { pendingDeleteWorkflow = null },
            title = { Text(stringResource(R.string.wf_delete_confirm_title)) },
            text = { Text(stringResource(R.string.wf_delete_confirm_message, toDelete.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteWorkflow(toDelete)
                        pendingDeleteWorkflow = null
                    }
                ) {
                    Text(
                        text = stringResource(R.string.preset_action_delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteWorkflow = null }) {
                    Text(stringResource(R.string.common_btn_cancel))
                }
            },
        )
    }

    // ── Bulk Actions JSON Export Dialog ──────────────────────────────────────
    pendingBulkJsonExport?.let { (wfName, fileName, jsonContent) ->
        BulkJsonExportDialog(
            workflowName = wfName,
            json = jsonContent,
            onDismiss = { pendingBulkJsonExport = null },
            onSaveToFile = { exportBulkFileLauncher.launch(fileName) },
            onCopyJson = {
                copyTextToClipboard(context, jsonContent)
                pendingBulkJsonExport = null
                scope.launch {
                    snackbarHostState?.showSnackbar(context.getString(R.string.preset_export_copied_msg))
                }
            },
            onShareJson = {
                scope.launch {
                    runCatching {
                        val intent = LogExporter.createShareIntent(
                            context = context,
                            content = jsonContent,
                            chooserTitle = context.getString(R.string.preset_export_btn_share),
                            fileName = fileName,
                        )
                        pendingBulkJsonExport = null
                        context.startActivity(intent)
                    }.onFailure { err ->
                        snackbarHostState?.showSnackbar(
                            context.getString(
                                R.string.preset_export_save_failed_msg,
                                err.message ?: "Unknown error",
                            )
                        )
                    }
                }
            },
        )
    }

    // ── Paste JSON Import Dialog ─────────────────────────────────────────────
    if (showPasteDialog) {
        PasteImportJsonDialog(
            onDismiss = { showPasteDialog = false },
            onValidate = { pasted ->
                showPasteDialog = false
                viewModel.parseAndPreviewImport(pasted)
            },
        )
    }

    // ── Validation Error Dialog ──────────────────────────────────────────────
    uiState.importError?.let { errorText ->
        AlertDialog(
            onDismissRequest = viewModel::dismissImportError,
            title = { Text(stringResource(R.string.common_label_error)) },
            text = {
                Text(
                    text = errorText,
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = FontFamily.Monospace,
                )
            },
            confirmButton = {
                TextButton(onClick = viewModel::dismissImportError) {
                    Text(stringResource(R.string.common_btn_close))
                }
            },
        )
    }

    // ── Import Preview Dialog ────────────────────────────────────────────────
    uiState.importPreview?.let { preview ->
        ImportPreviewDialog(
            preview = preview,
            onDismiss = viewModel::dismissImportPreview,
            onModeChange = viewModel::setImportMode,
            onGlobalConflictResolutionChange = viewModel::setGlobalConflictResolution,
            onItemConflictResolutionChange = viewModel::overrideItemConflictResolution,
            onEnvConflictResolutionChange = viewModel::overrideEnvironmentConflictResolution,
            onWorkflowConflictResolutionChange = viewModel::overrideWorkflowConflictResolution,
            onApply = viewModel::applyImportPreview,
        )
    }

    // ── Export Dialog + Credential Warning ───────────────────────────────────
    uiState.pendingExport?.let { exportResult ->
        if (uiState.showCredentialWarning) {
            AlertDialog(
                onDismissRequest = viewModel::dismissExportDialog,
                icon = {
                    Icon(
                        imageVector = Icons.Filled.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                    )
                },
                title = { Text(stringResource(R.string.preset_export_credential_warning_title)) },
                text = {
                    Text(
                        stringResource(
                            R.string.preset_export_credential_warning_body,
                            exportResult.curlWithHeadersCount,
                        )
                    )
                },
                confirmButton = {
                    Button(onClick = viewModel::acknowledgeCredentialWarning) {
                        Text(stringResource(R.string.preset_export_btn_continue))
                    }
                },
                dismissButton = {
                    TextButton(onClick = viewModel::dismissExportDialog) {
                        Text(stringResource(R.string.common_btn_cancel))
                    }
                },
            )
        } else {
            ExportPresetsDialog(
                exportResult = exportResult,
                includeManaged = uiState.exportIncludesManaged,
                isEnvironmentExport = uiState.exportSingleEnvironment != null,
                isWorkflowExport = uiState.exportSingleWorkflow != null,
                includeReferencedPresets = uiState.exportIncludeReferencedPresets,
                onToggleIncludeReferencedPresets = viewModel::setExportIncludeReferencedPresets,
                onDismiss = viewModel::dismissExportDialog,
                onSaveToFile = {
                    exportFileLauncher.launch(
                        exportFileName(
                            singleEnvironment = uiState.exportSingleEnvironment,
                            singleWorkflow = uiState.exportSingleWorkflow,
                            includeManaged = uiState.exportIncludesManaged,
                        )
                    )
                },
                onCopyJson = {
                    copyTextToClipboard(context, exportResult.json)
                    viewModel.dismissExportDialog()
                    scope.launch {
                        snackbarHostState?.showSnackbar(
                            context.getString(R.string.preset_export_copied_msg)
                        )
                    }
                },
                onShareJson = {
                    scope.launch {
                        val fileName = exportFileName(
                            singleEnvironment = uiState.exportSingleEnvironment,
                            singleWorkflow = uiState.exportSingleWorkflow,
                            includeManaged = uiState.exportIncludesManaged,
                        )
                        runCatching {
                            val intent = LogExporter.createShareIntent(
                                context = context,
                                content = exportResult.json,
                                chooserTitle = context.getString(R.string.preset_export_btn_share),
                                fileName = fileName,
                            )
                            viewModel.dismissExportDialog()
                            context.startActivity(intent)
                        }.onFailure { err ->
                            snackbarHostState?.showSnackbar(
                                context.getString(
                                    R.string.preset_export_save_failed_msg,
                                    err.message ?: "Unknown error",
                                )
                            )
                        }
                    }
                },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyPresetsState(
    onCreate: () -> Unit,
    onImportFile: () -> Unit,
    onPasteJson: () -> Unit,
    onLoadSamplePack: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.Start,
        ) {
            Icon(
                imageVector = Icons.Filled.Bookmarks,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(32.dp),
            )
            Text(
                text = stringResource(R.string.preset_mgmt_empty_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(R.string.preset_mgmt_empty_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(onClick = onCreate) {
                    Text(stringResource(R.string.preset_mgmt_btn_create))
                }
                FilledTonalButton(onClick = onLoadSamplePack) {
                    Text(stringResource(R.string.preset_mgmt_btn_sample_pack))
                }
                OutlinedButton(onClick = onImportFile) {
                    Text(stringResource(R.string.preset_mgmt_menu_import_file))
                }
                OutlinedButton(onClick = onPasteJson) {
                    Text(stringResource(R.string.preset_mgmt_menu_import_paste))
                }
            }
        }
    }
}

@Composable
private fun ManagedPresetListCard(
    preset: Preset,
    isPinned: Boolean,
    multiSelectMode: Boolean = false,
    selectionOrderNumber: Int? = null,
    onToggleSelect: () -> Unit = {},
    onTogglePin: () -> Unit,
    onDuplicate: () -> Unit,
    onRename: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    var showMenu by remember { mutableStateOf(false) }
    val isCurlInsecure = (preset.configuration as? CurlPresetConfig)?.hasInsecureFlag == true
    val isChecked = selectionOrderNumber != null

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (isChecked) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
        },
        border = BorderStroke(
            width = 1.dp,
            color = if (isChecked) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
            },
        ),
        modifier = Modifier
            .fillMaxWidth()
            .then(if (multiSelectMode) Modifier.clickable(onClick = onToggleSelect) else Modifier),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = if (multiSelectMode) 4.dp else 12.dp,
                    end = 12.dp,
                    top = 10.dp,
                    bottom = 10.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (multiSelectMode) {
                Checkbox(
                    checked = isChecked,
                    onCheckedChange = { onToggleSelect() },
                )
                if (selectionOrderNumber != null) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                    ) {
                        Text(
                            text = selectionOrderNumber.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (preset.isProtected) {
                        Icon(
                            imageVector = Icons.Filled.Lock,
                            contentDescription = stringResource(R.string.preset_cd_managed_locked),
                            modifier = Modifier.size(15.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (isCurlInsecure) {
                        Icon(
                            imageVector = Icons.Filled.Warning,
                            contentDescription = stringResource(R.string.preset_cd_insecure_tls),
                            modifier = Modifier.size(15.dp),
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                    Text(
                        text = preset.name,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (preset.isProtected) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surface
                        },
                    ) {
                        Text(
                            text = stringResource(
                                when (preset.source) {
                                    PresetSource.MDM -> R.string.preset_source_mdm
                                    PresetSource.LOCAL -> R.string.preset_source_local
                                    PresetSource.IMPORTED -> R.string.preset_source_imported
                                }
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    preset.ipv6?.let { ipv6 ->
                        Text(
                            text = stringResource(
                                if (ipv6) R.string.preset_badge_ipv6 else R.string.preset_badge_ipv4
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                Text(
                    text = sanitizeTargetPreview(preset),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                if (!preset.description.isNullOrBlank() || preset.tags.isNotEmpty()) {
                    val subtitle = buildList {
                        preset.description?.let { add(it) }
                        if (preset.tags.isNotEmpty()) add(preset.tags.joinToString(", ") { "#$it" })
                    }.joinToString(" · ")
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (!multiSelectMode) {
                IconButton(onClick = onTogglePin) {
                    Icon(
                        imageVector = if (isPinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                        contentDescription = stringResource(
                            if (isPinned) R.string.preset_cd_unpin else R.string.preset_cd_pin
                        ),
                        tint = if (isPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Box {
                    IconButton(onClick = { showMenu = true }) {
                        Icon(
                            imageVector = Icons.Filled.MoreVert,
                            contentDescription = stringResource(R.string.preset_cd_actions),
                        )
                    }
                    DropdownMenu(
                        expanded = showMenu,
                        onDismissRequest = { showMenu = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.preset_action_duplicate)) },
                            leadingIcon = { Icon(Icons.Filled.ContentCopy, contentDescription = null) },
                            onClick = {
                                showMenu = false
                                onDuplicate()
                            },
                        )
                        if (!preset.isProtected) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.preset_action_rename)) },
                                leadingIcon = { Icon(Icons.Filled.DriveFileRenameOutline, contentDescription = null) },
                                onClick = {
                                    showMenu = false
                                    onRename()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.preset_action_edit)) },
                                leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                                onClick = {
                                    showMenu = false
                                    onEdit()
                                },
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = stringResource(R.string.preset_action_delete),
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Filled.Delete,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                    )
                                },
                                onClick = {
                                    showMenu = false
                                    onDelete()
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun sanitizeTargetPreview(preset: Preset): String {
    val cfg = preset.configuration
    if (cfg is CurlPresetConfig && cfg.headers.isNotEmpty()) {
        val masked = cfg.headers.joinToString(", ") { (hName, hVal) ->
            if (SensitiveHeaderHelper.isSensitiveHeaderName(hName) && hVal.isNotBlank()) {
                "$hName: ••••••"
            } else {
                "$hName: $hVal"
            }
        }
        return "${cfg.targetPreview()} [$masked]"
    }
    return cfg.targetPreview()
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun PresetFormDialog(
    editingPreset: Preset?,
    onDismiss: () -> Unit,
    onSave: (
        name: String,
        feature: PresetFeature,
        configuration: PresetConfiguration,
        ipv6: Boolean?,
        description: String?,
        tags: List<String>,
    ) -> Unit,
) {
    var feature by remember(editingPreset) {
        mutableStateOf(editingPreset?.feature ?: PresetFeature.PING)
    }
    var featureMenuExpanded by remember { mutableStateOf(false) }

    var name by remember(editingPreset) { mutableStateOf(editingPreset?.name ?: "") }
    var description by remember(editingPreset) { mutableStateOf(editingPreset?.description ?: "") }
    var tagsInput by remember(editingPreset) { mutableStateOf(editingPreset?.tags?.joinToString(", ") ?: "") }
    var ipv6Override by remember(editingPreset) { mutableStateOf(editingPreset?.ipv6) }

    // Per-feature config states initialized from editingPreset when present
    val initNtp = editingPreset?.configuration as? NtpPresetConfig
    val initDig = editingPreset?.configuration as? DigPresetConfig
    val initPing = editingPreset?.configuration as? PingPresetConfig
    val initScan = editingPreset?.configuration as? PortScanPresetConfig
    val initCert = editingPreset?.configuration as? HttpsCertPresetConfig
    val initTrace = editingPreset?.configuration as? TraceroutePresetConfig
    val initCurl = editingPreset?.configuration as? CurlPresetConfig

    var ntpServer by remember(editingPreset) { mutableStateOf(initNtp?.server ?: "pool.ntp.org") }
    var ntpPort by remember(editingPreset) { mutableStateOf((initNtp?.port ?: 123).toString()) }
    var digServer by remember(editingPreset) { mutableStateOf(initDig?.server ?: "") }
    var digFqdn by remember(editingPreset) { mutableStateOf(initDig?.fqdn ?: "") }
    var digRecordTypes by remember(editingPreset) {
        mutableStateOf(
            DigRecordType.canonicalOrder(initDig?.recordTypes ?: DigRecordType.DEFAULT_SELECTION)
        )
    }
    var pingHost by remember(editingPreset) { mutableStateOf(initPing?.host ?: "") }
    var scanHost by remember(editingPreset) { mutableStateOf(initScan?.host ?: "") }
    var scanPorts by remember(editingPreset) { mutableStateOf(initScan?.ports ?: "1-1024") }
    var scanProto by remember(editingPreset) { mutableStateOf(initScan?.protocol ?: PortScannerProtocol.TCP) }
    var certHost by remember(editingPreset) { mutableStateOf(initCert?.host ?: "") }
    var certPort by remember(editingPreset) { mutableStateOf((initCert?.port ?: 443).toString()) }
    var traceTarget by remember(editingPreset) { mutableStateOf(initTrace?.target ?: "") }
    var traceMaxHops by remember(editingPreset) {
        mutableStateOf(initTrace?.normalizedMaxHops()?.toString() ?: "")
    }
    val initialCurlConversion = remember(editingPreset) {
        if (initCurl != null && !initCurl.resolveTargetMode && initCurl.resolveRules.isNotEmpty()) {
            CurlRepository.convertRulesToResolveTarget(
                rawTarget = initCurl.target,
                https = initCurl.https,
                resolveRules = initCurl.resolveRules,
            )
        } else {
            null
        }
    }
    var curlTarget by remember(editingPreset) {
        mutableStateOf(initialCurlConversion?.resolveTarget ?: initCurl?.target ?: "")
    }
    var curlHttps by remember(editingPreset) { mutableStateOf(initCurl?.https ?: true) }
    var curlOptions by remember(editingPreset) { mutableStateOf(initCurl?.options ?: emptySet()) }
    var curlResolveTargetMode by remember(editingPreset) {
        mutableStateOf((initCurl?.resolveTargetMode == true) || (initialCurlConversion?.resolveTarget != null))
    }
    var curlHeadersRaw by remember(editingPreset) {
        mutableStateOf(
            initCurl?.headers?.joinToString("\n") { "${it.first}: ${it.second}" } ?: ""
        )
    }
    var curlUserAgent by remember(editingPreset) { mutableStateOf(initCurl?.userAgent ?: "") }
    var validationError by remember { mutableStateOf<UiText?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (editingPreset != null) {
                        R.string.preset_mgmt_dialog_edit_title
                    } else {
                        R.string.preset_mgmt_dialog_create_title
                    }
                )
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (editingPreset == null) {
                    ExposedDropdownMenuBox(
                        expanded = featureMenuExpanded,
                        onExpandedChange = { featureMenuExpanded = it },
                    ) {
                        OutlinedTextField(
                            value = stringResource(featureLabelRes(feature)),
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(stringResource(R.string.preset_mgmt_label_tool)) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = featureMenuExpanded) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .menuAnchor(MenuAnchorType.PrimaryNotEditable),
                        )
                        ExposedDropdownMenu(
                            expanded = featureMenuExpanded,
                            onDismissRequest = { featureMenuExpanded = false },
                        ) {
                            PresetFeature.entries.forEach { candidate ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(featureLabelRes(candidate))) },
                                    onClick = {
                                        feature = candidate
                                        featureMenuExpanded = false
                                    },
                                )
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { if (it.length <= PresetValidator.MAX_NAME_LENGTH) name = it },
                    label = { Text(stringResource(R.string.preset_label_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                when (feature) {
                    PresetFeature.NTP -> {
                        OutlinedTextField(
                            value = ntpServer,
                            onValueChange = { ntpServer = it },
                            label = { Text(stringResource(R.string.preset_mgmt_label_server)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = ntpPort,
                            onValueChange = { ntpPort = it },
                            label = { Text(stringResource(R.string.preset_mgmt_label_port)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    PresetFeature.DIG -> {
                        OutlinedTextField(
                            value = digServer,
                            onValueChange = { digServer = it },
                            label = { Text(stringResource(R.string.preset_mgmt_label_dns_server)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = digFqdn,
                            onValueChange = { digFqdn = it },
                            label = { Text(stringResource(R.string.preset_mgmt_label_fqdn)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = stringResource(R.string.dig_label_record_types),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                DigRecordType.entries.forEach { type ->
                                    val selected = type in digRecordTypes
                                    FilterChip(
                                        selected = selected,
                                        onClick = {
                                            val updated = if (selected) {
                                                if (digRecordTypes.size <= 1) digRecordTypes else digRecordTypes - type
                                            } else {
                                                DigRecordType.canonicalOrder(digRecordTypes + type)
                                            }
                                            digRecordTypes = updated
                                        },
                                        label = { Text(type.displayName) },
                                    )
                                }
                            }
                        }
                    }
                    PresetFeature.PING -> {
                        OutlinedTextField(
                            value = pingHost,
                            onValueChange = { pingHost = it },
                            label = { Text(stringResource(R.string.preset_mgmt_label_host)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    PresetFeature.PORT_SCANNER -> {
                        OutlinedTextField(
                            value = scanHost,
                            onValueChange = { scanHost = it },
                            label = { Text(stringResource(R.string.preset_mgmt_label_host)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = scanPorts,
                            onValueChange = { scanPorts = it },
                            label = { Text(stringResource(R.string.preset_mgmt_label_ports)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PortScannerProtocol.entries.forEach { proto ->
                                FilterChip(
                                    selected = scanProto == proto,
                                    onClick = { scanProto = proto },
                                    label = { Text(proto.name) },
                                )
                            }
                        }
                    }
                    PresetFeature.HTTPS_CERT -> {
                        OutlinedTextField(
                            value = certHost,
                            onValueChange = { certHost = it },
                            label = { Text(stringResource(R.string.preset_mgmt_label_host)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = certPort,
                            onValueChange = { certPort = it },
                            label = { Text(stringResource(R.string.preset_mgmt_label_port)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    PresetFeature.TRACEROUTE -> {
                        OutlinedTextField(
                            value = traceTarget,
                            onValueChange = { traceTarget = it },
                            label = { Text(stringResource(R.string.preset_mgmt_label_host)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = traceMaxHops,
                            onValueChange = { raw ->
                                if (raw.all { it.isDigit() } && raw.length <= 3) {
                                    traceMaxHops = raw
                                }
                            },
                            label = { Text(stringResource(R.string.preset_mgmt_label_max_hops)) },
                            placeholder = { Text(stringResource(R.string.traceroute_placeholder_max_hops)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    PresetFeature.CURL -> {
                        OutlinedTextField(
                            value = curlTarget,
                            onValueChange = { raw ->
                                val trimmedLeading = raw.trimStart()
                                curlTarget = when {
                                    trimmedLeading.startsWith("https://", ignoreCase = true) -> {
                                        curlHttps = true
                                        trimmedLeading.substring(8)
                                    }
                                    trimmedLeading.startsWith("http://", ignoreCase = true) -> {
                                        curlHttps = false
                                        trimmedLeading.substring(7)
                                    }
                                    else -> raw
                                }
                            },
                            label = {
                                Text(
                                    stringResource(
                                        if (curlResolveTargetMode) {
                                            R.string.curl_label_target_resolve
                                        } else {
                                            R.string.preset_mgmt_label_target_url
                                        }
                                    )
                                )
                            },
                            placeholder = if (curlResolveTargetMode) {
                                { Text(stringResource(R.string.curl_placeholder_target_resolve)) }
                            } else {
                                null
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(stringResource(R.string.preset_mgmt_label_use_https))
                            Switch(checked = curlHttps, onCheckedChange = { curlHttps = it })
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            CurlOption.entries.forEach { opt ->
                                FilterChip(
                                    selected = opt in curlOptions,
                                    onClick = {
                                        curlOptions = if (opt in curlOptions) curlOptions - opt else curlOptions + opt
                                    },
                                    label = { Text(opt.name) },
                                )
                            }
                            FilterChip(
                                selected = curlResolveTargetMode,
                                onClick = {
                                    if (curlResolveTargetMode) {
                                        CurlRepository.stripResolveTarget(curlTarget, curlHttps)?.let { (clean, httpsFromScheme) ->
                                            if (httpsFromScheme != null) curlHttps = httpsFromScheme
                                            curlTarget = clean
                                        }
                                        curlResolveTargetMode = false
                                    } else {
                                        curlResolveTargetMode = true
                                    }
                                },
                                label = { Text(stringResource(R.string.preset_badge_resolve)) },
                            )
                        }
                        if (initialCurlConversion != null &&
                            (initialCurlConversion.hasMultipleMatchingRules || initialCurlConversion.hasUnconvertibleRules)
                        ) {
                            Text(
                                text = stringResource(
                                    if (initialCurlConversion.resolveTarget != null) {
                                        R.string.curl_preset_resolve_warning_partial
                                    } else {
                                        R.string.curl_preset_resolve_warning_unsupported
                                    }
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                        }
                        OutlinedTextField(
                            value = curlHeadersRaw,
                            onValueChange = { curlHeadersRaw = it },
                            label = { Text(stringResource(R.string.preset_mgmt_label_curl_headers)) },
                            minLines = 2,
                            maxLines = 4,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = curlUserAgent,
                            onValueChange = { curlUserAgent = it },
                            label = { Text(stringResource(R.string.preset_mgmt_label_user_agent)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                if (feature.supportsIpv6Override) {
                    Text(
                        text = stringResource(R.string.preset_label_ipv6_override),
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = ipv6Override == null,
                            onClick = { ipv6Override = null },
                            label = { Text(stringResource(R.string.preset_ipv6_follow_settings)) },
                        )
                        FilterChip(
                            selected = ipv6Override == true,
                            onClick = { ipv6Override = true },
                            label = { Text(stringResource(R.string.preset_ipv6_force_ipv6)) },
                        )
                        FilterChip(
                            selected = ipv6Override == false,
                            onClick = { ipv6Override = false },
                            label = { Text(stringResource(R.string.preset_ipv6_force_ipv4)) },
                        )
                    }
                }

                OutlinedTextField(
                    value = description,
                    onValueChange = { if (it.length <= PresetValidator.MAX_DESCRIPTION_LENGTH) description = it },
                    label = { Text(stringResource(R.string.preset_label_description)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = tagsInput,
                    onValueChange = { tagsInput = it },
                    label = { Text(stringResource(R.string.preset_label_tags)) },
                    placeholder = { Text(stringResource(R.string.preset_placeholder_tags)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                validationError?.let { err ->
                    Text(
                        text = err.resolve(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val builtConfig = runCatching {
                        when (feature) {
                            PresetFeature.NTP -> NtpPresetConfig(
                                server = ntpServer.trim(),
                                port = ntpPort.trim().toIntOrNull() ?: -1,
                            )
                            PresetFeature.DIG -> DigPresetConfig(
                                server = digServer.trim(),
                                fqdn = digFqdn.trim(),
                                recordTypes = DigRecordType.canonicalOrder(digRecordTypes),
                            )
                            PresetFeature.PING -> PingPresetConfig(host = pingHost.trim())
                            PresetFeature.PORT_SCANNER -> {
                                val parsed = PortSpecParser.parse(scanPorts.trim())
                                require(parsed is PortSpecParseResult.Valid) { "Invalid port specification" }
                                PortScanPresetConfig(
                                    host = scanHost.trim(),
                                    ports = parsed.canonicalSpec,
                                    protocol = scanProto,
                                )
                            }
                            PresetFeature.HTTPS_CERT -> HttpsCertPresetConfig(
                                host = certHost.trim(),
                                port = certPort.trim().toIntOrNull() ?: -1,
                            )
                            PresetFeature.TRACEROUTE -> {
                                val trimmedHops = traceMaxHops.trim()
                                val parsedHops = if (trimmedHops.isEmpty()) {
                                    null
                                } else {
                                    trimmedHops.toIntOrNull()
                                        ?.takeIf { it in TraceroutePresetConfig.MIN_MAX_HOPS..TraceroutePresetConfig.MAX_MAX_HOPS }
                                        ?: error("Max hops must be ${TraceroutePresetConfig.MIN_MAX_HOPS}..${TraceroutePresetConfig.MAX_MAX_HOPS}")
                                }
                                TraceroutePresetConfig(
                                    target = traceTarget.trim(),
                                    maxHops = parsedHops?.takeIf { it != TraceroutePresetConfig.DEFAULT_MAX_HOPS },
                                )
                            }
                            PresetFeature.CURL -> {
                                val headers = curlHeadersRaw.lines().mapNotNull { line ->
                                    val clean = line.trim()
                                    if (clean.isEmpty()) return@mapNotNull null
                                    val idx = clean.indexOf(':')
                                    require(idx > 0) { "Invalid header line: $clean" }
                                    clean.substring(0, idx).trim() to clean.substring(idx + 1).trim()
                                }
                                var effectiveHttps = curlHttps
                                if (curlResolveTargetMode) {
                                    when (val parsedResolve = CurlRepository.parseResolveTarget(curlTarget)) {
                                        is ResolveTargetParseResult.Error -> {
                                            error("Invalid --resolve target (expected host[:/path]:port:ip[,ip2]): ${curlTarget.trim()}")
                                        }
                                        is ResolveTargetParseResult.Success -> {
                                            parsedResolve.httpsFromScheme?.let { effectiveHttps = it }
                                        }
                                    }
                                }
                                CurlPresetConfig(
                                    target = curlTarget.trim().replaceFirst(Regex("^(?i)https?://"), ""),
                                    https = effectiveHttps,
                                    options = curlOptions,
                                    resolveTargetMode = curlResolveTargetMode,
                                    resolveRules = emptyList(),
                                    headers = headers,
                                    userAgent = curlUserAgent.trim().ifEmpty { null },
                                )
                            }
                        }
                    }.getOrElse { err ->
                        validationError = PresetValidator.errorToUiText(err, "Invalid configuration")
                        return@TextButton
                    }

                    val checkCandidate = Preset(
                        id = "tmp",
                        name = name.trim(),
                        feature = feature,
                        source = editingPreset?.source ?: PresetSource.LOCAL,
                        configuration = builtConfig,
                        ipv6 = ipv6Override,
                        description = description.trim().ifEmpty { null },
                        tags = PresetValidator.parseTagsInput(tagsInput),
                    )
                    val validation = PresetValidator.validate(checkCandidate)
                    if (validation.isFailure) {
                        validationError = validation.exceptionOrNull()
                            ?.let { PresetValidator.errorToUiText(it, "Validation failed") }
                            ?: UiText.Plain("Validation failed")
                        return@TextButton
                    }

                    onSave(
                        name.trim(),
                        feature,
                        builtConfig,
                        if (feature.supportsIpv6Override) ipv6Override else null,
                        description.trim().ifEmpty { null },
                        PresetValidator.parseTagsInput(tagsInput),
                    )
                },
            ) {
                Text(stringResource(R.string.preset_btn_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_btn_cancel))
            }
        },
    )
}

@Composable
private fun RenameItemDialog(
    titleRes: Int,
    initialName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    val trimmed = name.trim()
    val isValid = trimmed.isNotEmpty() && trimmed.length <= PresetValidator.MAX_NAME_LENGTH

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(titleRes)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { if (it.length <= PresetValidator.MAX_NAME_LENGTH) name = it },
                label = { Text(stringResource(R.string.preset_label_name)) },
                singleLine = true,
                isError = trimmed.isEmpty(),
                supportingText = if (trimmed.isEmpty()) {
                    { Text(stringResource(R.string.preset_error_name_required)) }
                } else null,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(trimmed) },
                enabled = isValid,
            ) {
                Text(stringResource(R.string.preset_btn_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_btn_cancel))
            }
        },
    )
}

@Composable
private fun PasteImportJsonDialog(
    onDismiss: () -> Unit,
    onValidate: (String) -> Unit,
) {
    var jsonText by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.preset_import_paste_title)) },
        text = {
            OutlinedTextField(
                value = jsonText,
                onValueChange = { jsonText = it },
                placeholder = { Text(stringResource(R.string.preset_import_paste_hint)) },
                minLines = 6,
                maxLines = 12,
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(
                onClick = { onValidate(jsonText) },
                enabled = jsonText.isNotBlank(),
            ) {
                Text(stringResource(R.string.preset_import_btn_validate))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_btn_cancel))
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ImportPreviewDialog(
    preview: PresetImportPreview,
    onDismiss: () -> Unit,
    onModeChange: (PresetImportMode) -> Unit,
    onGlobalConflictResolutionChange: (ConflictResolution) -> Unit,
    onItemConflictResolutionChange: (String, ConflictResolution) -> Unit,
    onEnvConflictResolutionChange: (String, ConflictResolution) -> Unit,
    onWorkflowConflictResolutionChange: (String, ConflictResolution) -> Unit,
    onApply: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.preset_import_preview_title)) },
        text = {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .testTag(PresetTestTags.IMPORT_PREVIEW_LIST),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item(key = "controls", contentType = "controls") {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = preview.mode == PresetImportMode.MERGE,
                                onClick = { onModeChange(PresetImportMode.MERGE) },
                                label = { Text(stringResource(R.string.preset_import_mode_merge)) },
                            )
                            FilterChip(
                                selected = preview.mode == PresetImportMode.REPLACE_PERSONAL,
                                onClick = { onModeChange(PresetImportMode.REPLACE_PERSONAL) },
                                label = { Text(stringResource(R.string.preset_import_mode_replace)) },
                            )
                        }

                        if (preview.mode == PresetImportMode.REPLACE_PERSONAL) {
                            Text(
                                text = stringResource(R.string.preset_import_mode_replace_warn),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }

                        Text(
                            text = stringResource(
                                R.string.preset_import_summary_counts,
                                preview.newCount,
                                preview.skippedCount,
                                preview.conflictCount,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (preview.environmentCount > 0) {
                            Text(
                                text = stringResource(
                                    R.string.env_import_summary_counts,
                                    preview.newEnvironmentCount,
                                    preview.skippedEnvironmentCount,
                                    preview.conflictEnvironmentCount,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        if (preview.workflowCount > 0) {
                            Text(
                                text = stringResource(
                                    R.string.wf_import_summary_counts,
                                    preview.newWorkflowCount,
                                    preview.skippedWorkflowCount,
                                    preview.conflictWorkflowCount,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }

                        // Per-feature count chips
                        if (preview.perFeatureCounts.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                preview.perFeatureCounts.forEach { (feature, count) ->
                                    AssistChip(
                                        onClick = {},
                                        label = {
                                            Text("${stringResource(featureLabelRes(feature))}: $count")
                                        },
                                    )
                                }
                            }
                        }

                        // Batch conflict toggle when personal conflicts exist
                        if (preview.personalConflictCount + preview.personalEnvironmentConflictCount + preview.personalWorkflowConflictCount > 0) {
                            Text(
                                text = stringResource(R.string.preset_import_conflict_all_label),
                                style = MaterialTheme.typography.labelMedium,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = preview.globalConflictResolution == ConflictResolution.KEEP_BOTH,
                                    onClick = { onGlobalConflictResolutionChange(ConflictResolution.KEEP_BOTH) },
                                    label = { Text(stringResource(R.string.preset_import_conflict_keep_both)) },
                                )
                                FilterChip(
                                    selected = preview.globalConflictResolution == ConflictResolution.UPDATE_EXISTING,
                                    onClick = { onGlobalConflictResolutionChange(ConflictResolution.UPDATE_EXISTING) },
                                    label = { Text(stringResource(R.string.preset_import_conflict_update_existing)) },
                                )
                            }
                        }

                        // Unknown fields warnings
                        if (preview.warnings.isNotEmpty()) {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    preview.warnings.take(5).forEach { w ->
                                        Text(
                                            text = "• $w",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onErrorContainer,
                                        )
                                    }
                                    if (preview.warnings.size > 5) {
                                        Text(
                                            text = stringResource(
                                                R.string.preset_import_warnings_more,
                                                preview.warnings.size - 5,
                                            ),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onErrorContainer,
                                        )
                                    }
                                }
                            }
                        }

                        HorizontalDivider()
                    }
                }

                items(
                    items = preview.items,
                    key = { it.key },
                    contentType = { "preview_preset" },
                ) { item ->
                    val preset = item.parsed.preset
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${stringResource(featureLabelRes(preset.feature))} · ${preset.name}",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = stringResource(
                                    when (item.status) {
                                        ImportItemStatus.NEW -> R.string.preset_import_status_new
                                        ImportItemStatus.IDENTICAL_SKIPPED -> R.string.preset_import_status_skipped
                                        ImportItemStatus.CONFLICT -> R.string.preset_import_status_conflict
                                    }
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = when (item.status) {
                                    ImportItemStatus.NEW -> MaterialTheme.colorScheme.primary
                                    ImportItemStatus.IDENTICAL_SKIPPED -> MaterialTheme.colorScheme.onSurfaceVariant
                                    ImportItemStatus.CONFLICT -> MaterialTheme.colorScheme.error
                                },
                            )
                        }

                        if (item.hasInsecureTls) {
                            Text(
                                text = stringResource(R.string.preset_import_warning_tls),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        if (item.maskedHeaders.isNotEmpty()) {
                            Text(
                                text = stringResource(
                                    R.string.preset_import_warning_headers,
                                    item.maskedHeaders.joinToString(", "),
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        if (item.status == ImportItemStatus.CONFLICT) {
                            if (item.conflictIsMdm) {
                                Text(
                                    text = stringResource(R.string.preset_import_conflict_mdm_notice),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            } else {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    FilterChip(
                                        selected = item.resolution == ConflictResolution.KEEP_BOTH,
                                        onClick = {
                                            onItemConflictResolutionChange(item.key, ConflictResolution.KEEP_BOTH)
                                        },
                                        label = { Text(stringResource(R.string.preset_import_conflict_keep_both)) },
                                    )
                                    FilterChip(
                                        selected = item.resolution == ConflictResolution.UPDATE_EXISTING,
                                        onClick = {
                                            onItemConflictResolutionChange(item.key, ConflictResolution.UPDATE_EXISTING)
                                        },
                                        label = { Text(stringResource(R.string.preset_import_conflict_update_existing)) },
                                    )
                                }
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    }
                }

                if (preview.environments.isNotEmpty()) {
                    item(key = "env_header", contentType = "env_header") {
                        Text(
                            text = stringResource(R.string.env_import_section_header, preview.environments.size),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    items(
                        items = preview.environments,
                        key = { it.key },
                        contentType = { "preview_env" },
                    ) { envItem ->
                        val env = envItem.parsed.environment
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = env.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = stringResource(
                                        when (envItem.status) {
                                            ImportItemStatus.NEW -> R.string.preset_import_status_new
                                            ImportItemStatus.IDENTICAL_SKIPPED -> R.string.preset_import_status_skipped
                                            ImportItemStatus.CONFLICT -> R.string.preset_import_status_conflict
                                        }
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = when (envItem.status) {
                                        ImportItemStatus.NEW -> MaterialTheme.colorScheme.primary
                                        ImportItemStatus.IDENTICAL_SKIPPED -> MaterialTheme.colorScheme.onSurfaceVariant
                                        ImportItemStatus.CONFLICT -> MaterialTheme.colorScheme.error
                                    },
                                )
                            }
                            if (envItem.missingReferences.isNotEmpty()) {
                                envItem.missingReferences.forEach { (feature, presetId) ->
                                    Text(
                                        text = stringResource(
                                            R.string.env_missing_ref_item,
                                            env.name,
                                            stringResource(featureLabelRes(feature)),
                                            presetId,
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                            if (envItem.status == ImportItemStatus.CONFLICT) {
                                if (envItem.conflictIsMdm) {
                                    Text(
                                        text = stringResource(R.string.preset_import_conflict_mdm_notice),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                } else {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        FilterChip(
                                            selected = envItem.resolution == ConflictResolution.KEEP_BOTH,
                                            onClick = {
                                                onEnvConflictResolutionChange(envItem.key, ConflictResolution.KEEP_BOTH)
                                            },
                                            label = { Text(stringResource(R.string.preset_import_conflict_keep_both)) },
                                        )
                                        FilterChip(
                                            selected = envItem.resolution == ConflictResolution.UPDATE_EXISTING,
                                            onClick = {
                                                onEnvConflictResolutionChange(envItem.key, ConflictResolution.UPDATE_EXISTING)
                                            },
                                            label = { Text(stringResource(R.string.preset_import_conflict_update_existing)) },
                                        )
                                    }
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                        }
                    }
                }

                if (preview.workflows.isNotEmpty()) {
                    item(key = "wf_header", contentType = "wf_header") {
                        Text(
                            text = stringResource(R.string.wf_import_section_header, preview.workflows.size),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    items(
                        items = preview.workflows,
                        key = { it.key },
                        contentType = { "preview_wf" },
                    ) { wfItem ->
                        val wf = wfItem.parsed.workflow
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "${wf.name} (${wf.steps.size})",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = stringResource(
                                        when (wfItem.status) {
                                            ImportItemStatus.NEW -> R.string.preset_import_status_new
                                            ImportItemStatus.IDENTICAL_SKIPPED -> R.string.preset_import_status_skipped
                                            ImportItemStatus.CONFLICT -> R.string.preset_import_status_conflict
                                        }
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = when (wfItem.status) {
                                        ImportItemStatus.NEW -> MaterialTheme.colorScheme.primary
                                        ImportItemStatus.IDENTICAL_SKIPPED -> MaterialTheme.colorScheme.onSurfaceVariant
                                        ImportItemStatus.CONFLICT -> MaterialTheme.colorScheme.error
                                    },
                                )
                            }
                            if (wfItem.missingReferences.isNotEmpty()) {
                                wfItem.missingReferences.forEach { missing ->
                                    Text(
                                        text = stringResource(
                                            R.string.wf_missing_ref_item,
                                            missing.stepIndex + 1,
                                            stringResource(featureLabelRes(missing.feature)),
                                            missing.presetId,
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                            if (wfItem.status == ImportItemStatus.CONFLICT) {
                                if (wfItem.conflictIsMdm) {
                                    Text(
                                        text = stringResource(R.string.preset_import_conflict_mdm_notice),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                } else {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        FilterChip(
                                            selected = wfItem.resolution == ConflictResolution.KEEP_BOTH,
                                            onClick = {
                                                onWorkflowConflictResolutionChange(wfItem.key, ConflictResolution.KEEP_BOTH)
                                            },
                                            label = { Text(stringResource(R.string.preset_import_conflict_keep_both)) },
                                        )
                                        FilterChip(
                                            selected = wfItem.resolution == ConflictResolution.UPDATE_EXISTING,
                                            onClick = {
                                                onWorkflowConflictResolutionChange(wfItem.key, ConflictResolution.UPDATE_EXISTING)
                                            },
                                            label = { Text(stringResource(R.string.preset_import_conflict_update_existing)) },
                                        )
                                    }
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onApply,
                enabled = preview.actionableCount > 0 || preview.mode == PresetImportMode.REPLACE_PERSONAL,
            ) {
                Text(stringResource(R.string.preset_import_btn_apply))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_btn_cancel))
            }
        },
    )
}

@Composable
private fun ExportPresetsDialog(
    exportResult: ExportPayloadResult,
    includeManaged: Boolean,
    isEnvironmentExport: Boolean,
    isWorkflowExport: Boolean,
    includeReferencedPresets: Boolean,
    onToggleIncludeReferencedPresets: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onSaveToFile: () -> Unit,
    onCopyJson: () -> Unit,
    onShareJson: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    when {
                        isEnvironmentExport -> R.string.env_export_title
                        isWorkflowExport -> R.string.wf_export_title
                        includeManaged -> R.string.preset_export_title_all
                        else -> R.string.preset_export_title_personal
                    }
                )
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = when {
                        exportResult.exportedEnvironmentCount > 0 && exportResult.exportedWorkflowCount > 0 ->
                            stringResource(
                                R.string.wf_export_summary_all,
                                exportResult.exportedCount,
                                exportResult.exportedEnvironmentCount,
                                exportResult.exportedWorkflowCount,
                            )
                        exportResult.exportedWorkflowCount > 0 ->
                            stringResource(
                                R.string.wf_export_summary_with_workflows,
                                exportResult.exportedCount,
                                exportResult.exportedWorkflowCount,
                            )
                        exportResult.exportedEnvironmentCount > 0 ->
                            stringResource(
                                R.string.env_export_summary_with_envs,
                                exportResult.exportedCount,
                                exportResult.exportedEnvironmentCount,
                            )
                        else ->
                            stringResource(R.string.preset_export_summary, exportResult.exportedCount)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (isEnvironmentExport || isWorkflowExport) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.env_export_include_referenced_label),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = stringResource(
                                    if (isWorkflowExport) {
                                        R.string.wf_export_include_referenced_desc
                                    } else {
                                        R.string.env_export_include_referenced_desc
                                    }
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = includeReferencedPresets,
                            onCheckedChange = onToggleIncludeReferencedPresets,
                        )
                    }
                }
                if (exportResult.excludedMdmCount > 0) {
                    Text(
                        text = stringResource(R.string.preset_export_excluded_mdm, exportResult.excludedMdmCount),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (exportResult.exportedCount > 0 || exportResult.exportedEnvironmentCount > 0 || exportResult.exportedWorkflowCount > 0) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onSaveToFile,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Filled.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.preset_export_btn_save_file))
                        }
                        OutlinedButton(
                            onClick = onShareJson,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.preset_export_btn_share))
                        }
                        OutlinedButton(
                            onClick = onCopyJson,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.preset_export_btn_copy))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_btn_close))
            }
        },
    )
}

internal fun featureLabelRes(feature: PresetFeature): Int = when (feature) {
    PresetFeature.NTP -> R.string.nav_ntp_check
    PresetFeature.DIG -> R.string.nav_dig_test
    PresetFeature.PING -> R.string.nav_ping
    PresetFeature.PORT_SCANNER -> R.string.nav_port_scanner
    PresetFeature.HTTPS_CERT -> R.string.nav_https_cert
    PresetFeature.CURL -> R.string.nav_curl
    PresetFeature.TRACEROUTE -> R.string.nav_traceroute
}

private suspend fun readBoundedTextFromUri(
    context: Context,
    uri: Uri,
    maxBytes: Int,
): Result<String> = withContext(Dispatchers.IO) {
    runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                total += read
                if (total > maxBytes) {
                    throw IllegalArgumentException(
                        "Import exceeds 1 MB limit (> ${PresetJsonCodec.MAX_IMPORT_BYTES} bytes)"
                    )
                }
                out.write(buf, 0, read)
            }
            out.toString(Charsets.UTF_8.name())
        } ?: throw IllegalStateException("Unable to open selected file")
    }
}

private fun copyTextToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText("Presets JSON", text))
}

private fun exportFileName(
    singleEnvironment: PresetEnvironment?,
    singleWorkflow: PresetWorkflow?,
    includeManaged: Boolean,
): String {
    if (singleEnvironment != null) {
        val slug = singleEnvironment.name
            .trim()
            .lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .ifEmpty { singleEnvironment.id }
        return "ntp-dig-ping-environment-$slug.json"
    }
    if (singleWorkflow != null) {
        val slug = singleWorkflow.name
            .trim()
            .lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .ifEmpty { singleWorkflow.id }
        return "ntp-dig-ping-workflow-$slug.json"
    }
    return if (includeManaged) {
        "ntp-dig-ping-presets-all.json"
    } else {
        "ntp-dig-ping-presets-personal.json"
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyEnvironmentsState(
    onCreate: () -> Unit,
    onLoadSampleEnvironment: () -> Unit,
    onImportFile: () -> Unit,
    onPasteJson: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Public,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(32.dp),
            )
            Text(
                text = stringResource(R.string.env_mgmt_empty_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(R.string.env_mgmt_empty_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(onClick = onCreate) {
                    Text(stringResource(R.string.env_mgmt_btn_create))
                }
                FilledTonalButton(onClick = onLoadSampleEnvironment) {
                    Text(stringResource(R.string.env_mgmt_btn_sample_env))
                }
                OutlinedButton(onClick = onImportFile) {
                    Text(stringResource(R.string.preset_mgmt_menu_import_file))
                }
                OutlinedButton(onClick = onPasteJson) {
                    Text(stringResource(R.string.preset_mgmt_menu_import_paste))
                }
            }
        }
    }
}

@Composable
private fun EnvironmentListCard(
    environment: PresetEnvironment,
    catalogPresets: List<Preset>,
    isActive: Boolean,
    overrides: List<EnvironmentOverride>,
    missingRefs: Map<PresetFeature, String>,
    onActivate: () -> Unit,
    onReapply: () -> Unit,
    onDeactivate: () -> Unit,
    onRunAll: (() -> Unit)? = null,
    onRename: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        border = if (isActive) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (environment.isProtected) {
                    Icon(
                        imageVector = Icons.Filled.Lock,
                        contentDescription = stringResource(R.string.preset_cd_managed_locked),
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
                Text(
                    text = environment.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Text(
                        text = when (environment.source) {
                            PresetSource.MDM -> stringResource(R.string.preset_source_mdm)
                            PresetSource.LOCAL -> stringResource(R.string.preset_source_local)
                            PresetSource.IMPORTED -> stringResource(R.string.preset_source_imported)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                if (isActive) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Text(
                            text = stringResource(R.string.env_badge_active),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(
                            imageVector = Icons.Filled.MoreVert,
                            contentDescription = stringResource(R.string.env_cd_actions),
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        if (!environment.isProtected) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.preset_action_rename)) },
                                leadingIcon = { Icon(Icons.Filled.DriveFileRenameOutline, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    onRename()
                                },
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        stringResource(
                                            if (missingRefs.isNotEmpty()) {
                                                R.string.env_action_repair
                                            } else {
                                                R.string.preset_action_edit
                                            }
                                        )
                                    )
                                },
                                leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    onEdit()
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.preset_action_duplicate)) },
                            leadingIcon = { Icon(Icons.Filled.ContentCopy, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onDuplicate()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.env_action_export)) },
                            leadingIcon = { Icon(Icons.Filled.UploadFile, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onExport()
                            },
                        )
                        if (!environment.isProtected) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = stringResource(R.string.preset_action_delete),
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        Icons.Filled.Delete,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onDelete()
                                },
                            )
                        }
                    }
                }
            }

            if (!environment.description.isNullOrBlank()) {
                Text(
                    text = environment.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            val resolvedCatalog = remember(catalogPresets) { PresetCatalog(presets = catalogPresets) }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                PresetFeature.entries.forEach { feature ->
                    val presetId = environment.selections[feature] ?: return@forEach
                    val resolved = resolvedCatalog.resolvePresetForEnvironment(feature, presetId)
                    val featureLabel = stringResource(featureLabelRes(feature))
                    if (resolved != null) {
                        Text(
                            text = "$featureLabel: ${resolved.name}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = stringResource(
                                    R.string.env_missing_ref_item,
                                    environment.name,
                                    featureLabel,
                                    presetId,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!isActive) {
                    FilledTonalButton(onClick = onActivate) {
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.env_action_activate))
                    }
                } else {
                    if (overrides.any { it.reason != EnvironmentOverrideReason.MISSING_REFERENCE }) {
                        FilledTonalButton(onClick = onReapply) {
                            Icon(
                                imageVector = Icons.Filled.RestartAlt,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.env_action_reapply))
                        }
                    }
                    OutlinedButton(onClick = onDeactivate) {
                        Text(stringResource(R.string.env_action_deactivate))
                    }
                }
                if (onRunAll != null) {
                    OutlinedButton(onClick = onRunAll) {
                        Icon(
                            imageVector = Icons.Filled.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.env_action_run_all))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EnvironmentFormDialog(
    editingEnvironment: PresetEnvironment?,
    isActiveEnvironment: Boolean,
    catalogPresets: List<Preset>,
    onDismiss: () -> Unit,
    onSave: (
        name: String,
        description: String?,
        selections: Map<PresetFeature, String>,
        selectAfterCreate: Boolean,
        reapplyIfActive: Boolean,
    ) -> Unit,
) {
    val isEdit = editingEnvironment != null
    var name by remember(editingEnvironment) { mutableStateOf(editingEnvironment?.name ?: "") }
    var description by remember(editingEnvironment) { mutableStateOf(editingEnvironment?.description ?: "") }
    var selectAfterCreate by remember(editingEnvironment) { mutableStateOf(!isEdit) }
    var reapplyIfActive by remember(editingEnvironment, isActiveEnvironment) {
        mutableStateOf(isEdit && isActiveEnvironment)
    }
    var selections by remember(editingEnvironment) {
        mutableStateOf(editingEnvironment?.selections ?: emptyMap())
    }

    val resolvedCatalog = remember(catalogPresets) { PresetCatalog(presets = catalogPresets) }
    val isSaveValid = name.trim().isNotEmpty() && selections.isNotEmpty()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (isEdit) R.string.env_form_title_edit else R.string.env_form_title_create
                )
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { if (it.length <= PresetValidator.MAX_NAME_LENGTH) name = it },
                    label = { Text(stringResource(R.string.preset_label_name)) },
                    placeholder = { Text(stringResource(R.string.env_field_name_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { if (it.length <= PresetValidator.MAX_DESCRIPTION_LENGTH) description = it },
                    label = { Text(stringResource(R.string.preset_label_description)) },
                    singleLine = false,
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )

                Text(
                    text = stringResource(R.string.env_form_assignments_label),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )

                PresetFeature.entries.forEach { feature ->
                    val presetsForFeature = remember(catalogPresets, feature) {
                        catalogPresets
                            .asSequence()
                            .filter { it.feature == feature }
                            .map { it.id }
                            .distinct()
                            .mapNotNull { id -> resolvedCatalog.resolvePresetForEnvironment(feature, id) }
                            .sortedWith(
                                compareBy<Preset> {
                                    when (it.source) {
                                        PresetSource.MDM -> 0
                                        PresetSource.LOCAL -> 1
                                        PresetSource.IMPORTED -> 2
                                    }
                                }.thenBy { it.name.lowercase() }
                            )
                            .toList()
                    }
                    val currentPresetId = selections[feature]
                    val resolvedPreset = currentPresetId?.let {
                        resolvedCatalog.resolvePresetForEnvironment(feature, it)
                    }
                    val isMissing = currentPresetId != null && resolvedPreset == null
                    var expanded by remember(feature) { mutableStateOf(false) }

                    val displayValue = when {
                        currentPresetId == null -> stringResource(R.string.env_form_unassigned)
                        resolvedPreset != null -> resolvedPreset.name
                        else -> stringResource(R.string.env_form_missing_selection, currentPresetId)
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        ExposedDropdownMenuBox(
                            expanded = expanded,
                            onExpandedChange = { expanded = !expanded },
                        ) {
                            OutlinedTextField(
                                value = displayValue,
                                onValueChange = {},
                                readOnly = true,
                                label = { Text(stringResource(featureLabelRes(feature))) },
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                                isError = isMissing,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .menuAnchor(MenuAnchorType.PrimaryNotEditable),
                            )
                            ExposedDropdownMenu(
                                expanded = expanded,
                                onDismissRequest = { expanded = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.env_form_unassigned)) },
                                    onClick = {
                                        expanded = false
                                        selections = selections - feature
                                    },
                                )
                                presetsForFeature.forEach { preset ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                "${preset.name} (${
                                                    when (preset.source) {
                                                        PresetSource.MDM -> stringResource(R.string.preset_source_mdm)
                                                        PresetSource.LOCAL -> stringResource(R.string.preset_source_local)
                                                        PresetSource.IMPORTED -> stringResource(R.string.preset_source_imported)
                                                    }
                                                })"
                                            )
                                        },
                                        onClick = {
                                            expanded = false
                                            selections = selections + (feature to preset.id)
                                        },
                                    )
                                }
                            }
                        }
                        if (isMissing) {
                            Text(
                                text = stringResource(
                                    R.string.env_form_missing_hint,
                                    currentPresetId.orEmpty(),
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }

                if (!isEdit) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.env_form_activate_on_save),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Switch(
                            checked = selectAfterCreate,
                            onCheckedChange = { selectAfterCreate = it },
                        )
                    }
                } else if (isActiveEnvironment) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.env_form_reapply_on_save),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(
                            checked = reapplyIfActive,
                            onCheckedChange = { reapplyIfActive = it },
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        name.trim(),
                        description.trim().ifEmpty { null },
                        selections,
                        selectAfterCreate,
                        reapplyIfActive,
                    )
                },
                enabled = isSaveValid,
            ) {
                Text(stringResource(R.string.preset_btn_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_btn_cancel))
            }
        },
    )
}
