package io.github.mobilutils.ntp_dig_ping_more.presets

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.mobilutils.ntp_dig_ping_more.LocalAppSnackbarHostState
import io.github.mobilutils.ntp_dig_ping_more.R
import io.github.mobilutils.ntp_dig_ping_more.logging.LogExporter
import kotlinx.coroutines.launch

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
    var showCreateDialog by rememberSaveable { mutableStateOf(false) }
    var editingPreset by rememberSaveable(stateSaver = NullablePresetSaver) { mutableStateOf<Preset?>(null) }
    var renamingPreset by rememberSaveable(stateSaver = NullablePresetSaver) { mutableStateOf<Preset?>(null) }
    var pendingDeletePreset by rememberSaveable(stateSaver = NullablePresetSaver) { mutableStateOf<Preset?>(null) }
    var showCreateEnvDialog by rememberSaveable { mutableStateOf(false) }
    var editingEnvironment by rememberSaveable(stateSaver = NullablePresetEnvironmentSaver) {
        mutableStateOf<PresetEnvironment?>(null)
    }
    var renamingEnvironment by rememberSaveable(stateSaver = NullablePresetEnvironmentSaver) {
        mutableStateOf<PresetEnvironment?>(null)
    }
    var pendingDeleteEnvironment by rememberSaveable(stateSaver = NullablePresetEnvironmentSaver) {
        mutableStateOf<PresetEnvironment?>(null)
    }
    var workflowDraftInit by rememberSaveable(stateSaver = NullableWorkflowDraftInitSaver) {
        mutableStateOf<WorkflowDraftInit?>(null)
    }
    var renamingWorkflow by rememberSaveable(stateSaver = NullablePresetWorkflowSaver) {
        mutableStateOf<PresetWorkflow?>(null)
    }
    var pendingDeleteWorkflow by rememberSaveable(stateSaver = NullablePresetWorkflowSaver) {
        mutableStateOf<PresetWorkflow?>(null)
    }
    var pendingBulkJsonExport by rememberSaveable(stateSaver = NullableStringTripleSaver) {
        mutableStateOf<Triple<String, String, String>?>(null)
    }
    var multiSelectMode by rememberSaveable { mutableStateOf(false) }
    var selectedPresetOrder by rememberSaveable(stateSaver = PresetRefListSaver) {
        mutableStateOf<List<PresetRef>>(emptyList())
    }
    var showPasteDialog by rememberSaveable { mutableStateOf(false) }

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


        PresetManagementMdmStatusCard(uiState = uiState)

        PresetSourceTagFilters(
            uiState = uiState,
            onSourceFilterSelected = viewModel::onSourceFilterSelected,
            onTagSelected = viewModel::onTagSelected,
        )

        // ── Main Content: Presets vs Environments vs Workflows ───────────────
        when (uiState.activeTab) {
            PresetMgmtTab.ENVIRONMENTS -> EnvironmentsTabContent(
                uiState = uiState,
                onRunCompiledBulk = onRunCompiledBulk,
                onCreate = { showCreateEnvDialog = true },
                onLoadSampleEnvironment = viewModel::loadSampleEnvironment,
                onImportFile = { importFileLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                onPasteJson = { showPasteDialog = true },
                onActivate = { ref -> viewModel.selectEnvironment(ref) },
                onReapply = { ref -> viewModel.selectEnvironment(ref, forceReapply = true) },
                onDeactivate = { viewModel.selectEnvironment(null) },
                onRename = { env -> renamingEnvironment = env },
                onEdit = { env -> editingEnvironment = env },
                onDuplicate = { env -> viewModel.duplicateEnvironment(env) },
                onExport = { env ->
                    viewModel.prepareExport(
                        includeManaged = env.source == PresetSource.MDM,
                        singleEnvironment = env,
                        includeReferencedPresets = true,
                    )
                },
                onDelete = { env -> pendingDeleteEnvironment = env },
            )
            PresetMgmtTab.WORKFLOWS -> WorkflowsTabContent(
                uiState = uiState,
                onRunCompiledBulk = onRunCompiledBulk,
                onCreate = { workflowDraftInit = WorkflowDraftInit() },
                onLoadSampleWorkflow = viewModel::loadSampleWorkflow,
                onImportFile = { importFileLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                onPasteJson = { showPasteDialog = true },
                onRename = { wf -> renamingWorkflow = wf },
                onEdit = { wf -> workflowDraftInit = WorkflowDraftInit(editingWorkflow = wf) },
                onDuplicate = { wf -> viewModel.duplicateWorkflow(wf) },
                onExportPresetPack = { wf ->
                    viewModel.prepareExport(
                        includeManaged = wf.source == PresetSource.MDM,
                        singleWorkflow = wf,
                        includeReferencedPresets = true,
                    )
                },
                onExportBulkJson = { triple -> pendingBulkJsonExport = triple },
                onDelete = { wf -> pendingDeleteWorkflow = wf },
            )
            PresetMgmtTab.PRESETS -> PresetsTabContent(
                uiState = uiState,
                multiSelectMode = multiSelectMode,
                validSelectedPresetOrder = validSelectedPresetOrder,
                presetByRef = presetByRef,
                onRunCompiledBulk = onRunCompiledBulk,
                onCreate = { showCreateDialog = true },
                onImportFile = { importFileLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                onPasteJson = { showPasteDialog = true },
                onLoadSamplePack = viewModel::loadSamplePack,
                onSelectedPresetOrderChange = { next -> selectedPresetOrder = next },
                onExitMultiSelect = { multiSelectMode = false },
                onSaveWorkflowDraft = { draft -> workflowDraftInit = draft },
                onTogglePin = { preset -> viewModel.togglePin(preset) },
                onDuplicate = { preset -> viewModel.duplicatePreset(preset) },
                onRename = { preset -> renamingPreset = preset },
                onEdit = { preset -> editingPreset = preset },
                onDelete = { preset -> pendingDeletePreset = preset },
            )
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


    EnvironmentDialogsHost(
        uiState = uiState,
        showCreateEnvDialog = showCreateEnvDialog,
        editingEnvironment = editingEnvironment,
        renamingEnvironment = renamingEnvironment,
        pendingDeleteEnvironment = pendingDeleteEnvironment,
        onDismissRename = { renamingEnvironment = null },
        onConfirmRename = { env, newName ->
            viewModel.renameEnvironment(env, newName)
            renamingEnvironment = null
        },
        onDismissForm = {
            showCreateEnvDialog = false
            editingEnvironment = null
        },
        onSaveEnvironment = { editing, name, desc, selections, selectAfterCreate, reapplyIfActive ->
            if (editing != null) {
                viewModel.updateEnvironment(editing, name, desc, selections, reapplyIfActive)
            } else {
                viewModel.createEnvironment(name, desc, selections, selectAfterCreate)
            }
            showCreateEnvDialog = false
            editingEnvironment = null
        },
        onDismissDelete = { pendingDeleteEnvironment = null },
        onConfirmDelete = { env ->
            viewModel.deleteEnvironment(env)
            pendingDeleteEnvironment = null
        },
    )

    WorkflowDialogsHost(
        uiState = uiState,
        context = context,
        scope = scope,
        snackbarHostState = snackbarHostState,
        workflowDraftInit = workflowDraftInit,
        renamingWorkflow = renamingWorkflow,
        pendingDeleteWorkflow = pendingDeleteWorkflow,
        pendingBulkJsonExport = pendingBulkJsonExport,
        onDismissForm = { workflowDraftInit = null },
        onDuplicateShadowedPreset = { personalPreset, onDuplicated ->
            viewModel.duplicatePresetForStep(personalPreset, onDuplicated)
        },
        onSaveWorkflow = { editing, name, desc, tags, steps ->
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
        onDismissRename = { renamingWorkflow = null },
        onConfirmRename = { wf, newName ->
            viewModel.renameWorkflow(wf, newName)
            renamingWorkflow = null
        },
        onDismissDelete = { pendingDeleteWorkflow = null },
        onConfirmDelete = { wf ->
            viewModel.deleteWorkflow(wf)
            pendingDeleteWorkflow = null
        },
        onDismissBulkJsonExport = { pendingBulkJsonExport = null },
        onLaunchSaveBulkJson = { fileName -> exportBulkFileLauncher.launch(fileName) },
    )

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

