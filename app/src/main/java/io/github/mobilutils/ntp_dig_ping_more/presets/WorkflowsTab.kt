package io.github.mobilutils.ntp_dig_ping_more.presets

import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.mobilutils.ntp_dig_ping_more.R
import io.github.mobilutils.ntp_dig_ping_more.logging.LogExporter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
internal fun PresetManagementMdmStatusCard(uiState: PresetManagementUiState) {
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
}

@Composable
internal fun PresetSourceTagFilters(
    uiState: PresetManagementUiState,
    onSourceFilterSelected: (PresetSource?) -> Unit,
    onTagSelected: (String?) -> Unit,
) {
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
                    onClick = { onSourceFilterSelected(null) },
                    label = { Text(stringResource(R.string.preset_mgmt_source_all)) },
                )
                FilterChip(
                    selected = uiState.selectedSourceFilter == PresetSource.MDM,
                    onClick = { onSourceFilterSelected(PresetSource.MDM) },
                    leadingIcon = {
                        Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(15.dp))
                    },
                    label = { Text(stringResource(R.string.preset_source_mdm)) },
                )
                FilterChip(
                    selected = uiState.selectedSourceFilter == PresetSource.LOCAL,
                    onClick = { onSourceFilterSelected(PresetSource.LOCAL) },
                    label = { Text(stringResource(R.string.preset_source_local)) },
                )
                FilterChip(
                    selected = uiState.selectedSourceFilter == PresetSource.IMPORTED,
                    onClick = { onSourceFilterSelected(PresetSource.IMPORTED) },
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
                        onClick = { onTagSelected(null) },
                        label = { Text(stringResource(R.string.preset_picker_all_tags)) },
                    )
                    uiState.availableTags.forEach { tag ->
                        FilterChip(
                            selected = uiState.selectedTag == tag,
                            onClick = { onTagSelected(tag) },
                            label = { Text(tag) },
                        )
                    }
                }
            }
        }
}

@Composable
internal fun ColumnScope.WorkflowsTabContent(
    uiState: PresetManagementUiState,
    onRunCompiledBulk: ((CompiledBulkLaunch) -> Unit)?,
    onCreate: () -> Unit,
    onLoadSampleWorkflow: () -> Unit,
    onImportFile: () -> Unit,
    onPasteJson: () -> Unit,
    onRename: (PresetWorkflow) -> Unit,
    onEdit: (PresetWorkflow) -> Unit,
    onDuplicate: (PresetWorkflow) -> Unit,
    onExportPresetPack: (PresetWorkflow) -> Unit,
    onExportBulkJson: (Triple<String, String, String>) -> Unit,
    onDelete: (PresetWorkflow) -> Unit,
) {
        
            if (uiState.totalWorkflowCount == 0) {
                EmptyWorkflowsState(
                    onCreate = { onCreate() },
                    onLoadSampleWorkflow = onLoadSampleWorkflow,
                    onImportFile = { onImportFile() },
                    onPasteJson = { onPasteJson() },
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
                            onRename = { onRename(wf) },
                            onEdit = { onEdit(wf) },
                            onDuplicate = { onDuplicate(wf) },
                            onExportPresetPack = {
                                onExportPresetPack(wf)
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
                                onExportBulkJson(Triple(
                                    wf.name,
                                    "ntp-dig-ping-bulk-$slug.json",
                                    PresetBulkCompiler.toBulkJson(compiled),
                                ))
                            },
                            onDelete = { onDelete(wf) },
                        )
                    }
                }
            }
}

@Composable
internal fun WorkflowDialogsHost(
    uiState: PresetManagementUiState,
    context: Context,
    scope: CoroutineScope,
    snackbarHostState: SnackbarHostState?,
    workflowDraftInit: WorkflowDraftInit?,
    renamingWorkflow: PresetWorkflow?,
    pendingDeleteWorkflow: PresetWorkflow?,
    pendingBulkJsonExport: Triple<String, String, String>?,
    onDismissForm: () -> Unit,
    onDuplicateShadowedPreset: (Preset, (Preset) -> Unit) -> Unit,
    onSaveWorkflow: (PresetWorkflow?, String, String?, List<String>, List<WorkflowStep>) -> Unit,
    onDismissRename: () -> Unit,
    onConfirmRename: (PresetWorkflow, String) -> Unit,
    onDismissDelete: () -> Unit,
    onConfirmDelete: (PresetWorkflow) -> Unit,
    onDismissBulkJsonExport: () -> Unit,
    onLaunchSaveBulkJson: (String) -> Unit,
) {
    workflowDraftInit?.let { draftInit ->
        WorkflowFormDialog(
            draftInit = draftInit,
            catalog = uiState.catalogSnapshot,
            onDismiss = onDismissForm,
            onDuplicateShadowedPreset = onDuplicateShadowedPreset,
            onSave = { name, desc, tags, steps ->
                onSaveWorkflow(draftInit.editingWorkflow, name, desc, tags, steps)
            },
        )
    }

    renamingWorkflow?.let { toRename ->
        RenameItemDialog(
            titleRes = R.string.wf_dialog_rename_title,
            initialName = toRename.name,
            onDismiss = onDismissRename,
            onConfirm = { newName -> onConfirmRename(toRename, newName) },
        )
    }

    pendingDeleteWorkflow?.let { toDelete ->
        AlertDialog(
            onDismissRequest = onDismissDelete,
            title = { Text(stringResource(R.string.wf_delete_confirm_title)) },
            text = { Text(stringResource(R.string.wf_delete_confirm_message, toDelete.name)) },
            confirmButton = {
                TextButton(onClick = { onConfirmDelete(toDelete) }) {
                    Text(
                        text = stringResource(R.string.preset_action_delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissDelete) {
                    Text(stringResource(R.string.common_btn_cancel))
                }
            },
        )
    }

    pendingBulkJsonExport?.let { (wfName, fileName, jsonContent) ->
        BulkJsonExportDialog(
            workflowName = wfName,
            json = jsonContent,
            onDismiss = onDismissBulkJsonExport,
            onSaveToFile = { onLaunchSaveBulkJson(fileName) },
            onCopyJson = {
                copyTextToClipboard(context, jsonContent)
                onDismissBulkJsonExport()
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
                        onDismissBulkJsonExport()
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
