package io.github.mobilutils.ntp_dig_ping_more.presets

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.mobilutils.ntp_dig_ping_more.R
import io.github.mobilutils.ntp_dig_ping_more.SensitiveHeaderHelper

@Composable
internal fun ColumnScope.PresetsTabContent(
    uiState: PresetManagementUiState,
    multiSelectMode: Boolean,
    validSelectedPresetOrder: List<PresetRef>,
    presetByRef: Map<PresetRef, Preset>,
    onRunCompiledBulk: ((CompiledBulkLaunch) -> Unit)?,
    onCreate: () -> Unit,
    onImportFile: () -> Unit,
    onPasteJson: () -> Unit,
    onLoadSamplePack: () -> Unit,
    onSelectedPresetOrderChange: (List<PresetRef>) -> Unit,
    onExitMultiSelect: () -> Unit,
    onSaveWorkflowDraft: (WorkflowDraftInit) -> Unit,
    onTogglePin: (Preset) -> Unit,
    onDuplicate: (Preset) -> Unit,
    onRename: (Preset) -> Unit,
    onEdit: (Preset) -> Unit,
    onDelete: (Preset) -> Unit,
) {
        if (uiState.totalCount == 0) {
            EmptyPresetsState(
                onCreate = { onCreate() },
                onImportFile = { onImportFile() },
                onPasteJson = { onPasteJson() },
                onLoadSamplePack = onLoadSamplePack,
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
                                onSelectedPresetOrderChange(if (preset.ref in validSelectedPresetOrder) {
                                    validSelectedPresetOrder - preset.ref
                                } else {
                                    validSelectedPresetOrder + preset.ref
                                })
                            },
                            onTogglePin = { onTogglePin(preset) },
                            onDuplicate = { onDuplicate(preset) },
                            onRename = { onRename(preset) },
                            onEdit = { onEdit(preset) },
                            onDelete = { onDelete(preset) },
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
                                    onSelectedPresetOrderChange(validSelectedPresetOrder + appended)
                                },
                                enabled = orderedVisiblePresets.isNotEmpty(),
                            ) {
                                Text(stringResource(R.string.preset_picker_btn_select_all))
                            }
                            if (validSelectedPresetOrder.isNotEmpty()) {
                                TextButton(onClick = { onSelectedPresetOrderChange(emptyList()) }) {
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
                                        onExitMultiSelect()
                                        onSelectedPresetOrderChange(emptyList())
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
                                    onSaveWorkflowDraft(WorkflowDraftInit(
                                        editingWorkflow = null,
                                        initialSteps = draftSteps,
                                        initialSelectedPresetsByStep = selectedMap,
                                    ))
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EmptyPresetsState(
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
internal fun ManagedPresetListCard(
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
            .clip(RoundedCornerShape(12.dp))
            .then(
                if (multiSelectMode) {
                    Modifier.toggleable(
                        value = isChecked,
                        role = Role.Checkbox,
                        onValueChange = { onToggleSelect() },
                    )
                } else {
                    Modifier
                },
            ),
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
                    onCheckedChange = null,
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

internal fun sanitizeTargetPreview(preset: Preset): String {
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


internal fun featureLabelRes(feature: PresetFeature): Int = when (feature) {
    PresetFeature.NTP -> R.string.nav_ntp_check
    PresetFeature.DIG -> R.string.nav_dig_test
    PresetFeature.PING -> R.string.nav_ping
    PresetFeature.PORT_SCANNER -> R.string.nav_port_scanner
    PresetFeature.HTTPS_CERT -> R.string.nav_https_cert
    PresetFeature.CURL -> R.string.nav_curl
    PresetFeature.TRACEROUTE -> R.string.nav_traceroute
}

