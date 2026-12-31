package io.github.mobilutils.ntp_dig_ping_more.presets

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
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
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.mobilutils.ntp_dig_ping_more.R
import io.github.mobilutils.ntp_dig_ping_more.ui.components.AccessibleSwitchRow

@Composable
internal fun ColumnScope.EnvironmentsTabContent(
    uiState: PresetManagementUiState,
    onRunCompiledBulk: ((CompiledBulkLaunch) -> Unit)?,
    onCreate: () -> Unit,
    onLoadSampleEnvironment: () -> Unit,
    onImportFile: () -> Unit,
    onPasteJson: () -> Unit,
    onActivate: (PresetRef) -> Unit,
    onReapply: (PresetRef) -> Unit,
    onDeactivate: () -> Unit,
    onRename: (PresetEnvironment) -> Unit,
    onEdit: (PresetEnvironment) -> Unit,
    onDuplicate: (PresetEnvironment) -> Unit,
    onExport: (PresetEnvironment) -> Unit,
    onDelete: (PresetEnvironment) -> Unit,
) {
        
            if (uiState.totalEnvironmentCount == 0) {
                EmptyEnvironmentsState(
                    onCreate = { onCreate() },
                    onLoadSampleEnvironment = onLoadSampleEnvironment,
                    onImportFile = { onImportFile() },
                    onPasteJson = { onPasteJson() },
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
                            onActivate = { onActivate(env.ref) },
                            onReapply = { onReapply(env.ref) },
                            onDeactivate = { onDeactivate() },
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
                            onRename = { onRename(env) },
                            onEdit = { onEdit(env) },
                            onDuplicate = { onDuplicate(env) },
                            onExport = {
                                onExport(env)
                            },
                            onDelete = { onDelete(env) },
                        )
                    }
                }
            }
}

@Composable
internal fun EnvironmentDialogsHost(
    uiState: PresetManagementUiState,
    showCreateEnvDialog: Boolean,
    editingEnvironment: PresetEnvironment?,
    renamingEnvironment: PresetEnvironment?,
    pendingDeleteEnvironment: PresetEnvironment?,
    onDismissRename: () -> Unit,
    onConfirmRename: (PresetEnvironment, String) -> Unit,
    onDismissForm: () -> Unit,
    onSaveEnvironment: (PresetEnvironment?, String, String?, Map<PresetFeature, String>, Boolean, Boolean) -> Unit,
    onDismissDelete: () -> Unit,
    onConfirmDelete: (PresetEnvironment) -> Unit,
) {
    renamingEnvironment?.let { toRename ->
        RenameItemDialog(
            titleRes = R.string.env_dialog_rename_title,
            initialName = toRename.name,
            onDismiss = onDismissRename,
            onConfirm = { newName ->
                onConfirmRename(toRename, newName)
            },
        )
    }

    if (showCreateEnvDialog || editingEnvironment != null) {
        val editing = editingEnvironment
        EnvironmentFormDialog(
            editingEnvironment = editing,
            isActiveEnvironment = editing != null && editing.ref == uiState.activeEnvironmentRef,
            catalogPresets = uiState.catalogPresets,
            onDismiss = onDismissForm,
            onSave = { name, desc, selections, selectAfterCreate, reapplyIfActive ->
                onSaveEnvironment(editing, name, desc, selections, selectAfterCreate, reapplyIfActive)
            },
        )
    }

    pendingDeleteEnvironment?.let { toDelete ->
        AlertDialog(
            onDismissRequest = onDismissDelete,
            title = { Text(stringResource(R.string.env_delete_confirm_title)) },
            text = { Text(stringResource(R.string.env_delete_confirm_message, toDelete.name)) },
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
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EmptyEnvironmentsState(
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
internal fun EnvironmentListCard(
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
internal fun EnvironmentFormDialog(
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
    val draftKey = editingEnvironment?.ref?.toStorageKey() ?: "__create__"
    var name by rememberSaveable(draftKey) { mutableStateOf(editingEnvironment?.name ?: "") }
    var description by rememberSaveable(draftKey) { mutableStateOf(editingEnvironment?.description ?: "") }
    var selectAfterCreate by rememberSaveable(draftKey) { mutableStateOf(!isEdit) }
    var reapplyIfActive by rememberSaveable(draftKey, isActiveEnvironment) {
        mutableStateOf(isEdit && isActiveEnvironment)
    }
    var selections by rememberSaveable(draftKey, stateSaver = FeatureSelectionsMapSaver) {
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
                    AccessibleSwitchRow(
                        checked = selectAfterCreate,
                        onCheckedChange = { selectAfterCreate = it },
                        label = stringResource(R.string.env_form_activate_on_save),
                        labelStyle = MaterialTheme.typography.bodyMedium,
                    )
                } else if (isActiveEnvironment) {
                    AccessibleSwitchRow(
                        checked = reapplyIfActive,
                        onCheckedChange = { reapplyIfActive = it },
                        label = stringResource(R.string.env_form_reapply_on_save),
                        labelStyle = MaterialTheme.typography.bodyMedium,
                    )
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
