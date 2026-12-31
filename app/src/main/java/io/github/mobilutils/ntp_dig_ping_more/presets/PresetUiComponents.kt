package io.github.mobilutils.ntp_dig_ping_more.presets

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.mobilutils.ntp_dig_ping_more.DnsResolutionHelper
import io.github.mobilutils.ntp_dig_ping_more.R
import io.github.mobilutils.ntp_dig_ping_more.SensitiveHeaderHelper

val LocalNavigateToPresets = staticCompositionLocalOf<(() -> Unit)?> { null }
val LocalRunCompiledBulk = staticCompositionLocalOf<((CompiledBulkLaunch) -> Unit)?> { null }

object PresetTestTags {
    const val SELECTOR_ROW = "preset_selector_row"
    const val MORE_BUTTON = "preset_more_button"
    const val STAR_BUTTON = "preset_star_button"
    const val SAVE_NAME_INPUT = "preset_save_name_input"
    const val SAVE_CONFIRM_BUTTON = "preset_save_confirm_button"
    const val MODIFIED_UPDATE_BUTTON = "preset_modified_update_button"
    const val MODIFIED_SAVE_AS_NEW_BUTTON = "preset_modified_save_as_new_button"
    const val MODIFIED_RESET_BUTTON = "preset_modified_reset_button"
    const val MODIFIED_UNSELECT_BUTTON = "preset_modified_unselect_button"
    const val REMOVED_MDM_CHIP = "preset_removed_mdm_chip"
    const val ENVIRONMENT_SUB_BAR = "environment_sub_bar"
    const val ENVIRONMENT_SUB_BAR_CLEAR_BUTTON = "environment_sub_bar_clear_button"
    const val ENVIRONMENT_REAPPLY_BUTTON = "environment_reapply_button"
    const val ENVIRONMENT_CLEAR_BUTTON = "environment_clear_button"
    const val ENVIRONMENT_SWITCHER_LIST = "environment_switcher_list"
    const val ENVIRONMENT_MANAGEMENT_LIST = "environment_management_list"
    const val WORKFLOW_MANAGEMENT_LIST = "workflow_management_list"
    const val PICKER_MANAGE_BUTTON = "preset_picker_manage_button"
    const val PICKER_MULTI_SELECT_TOGGLE = "preset_picker_multi_select_toggle"
    const val PICKER_RUN_FILTERED_BUTTON = "preset_picker_run_filtered_button"
    const val PICKER_RUN_SELECTED_BUTTON = "preset_picker_run_selected_button"
    const val PICKER_SELECT_ALL_BUTTON = "preset_picker_select_all_button"
    const val PICKER_CLEAR_SELECTION_BUTTON = "preset_picker_clear_selection_button"
    const val MANAGEMENT_LIST = "preset_management_list"
    const val MANAGEMENT_MULTI_SELECT_TOGGLE = "preset_mgmt_multi_select_toggle"
    const val MANAGEMENT_RUN_SELECTED_BUTTON = "preset_mgmt_run_selected_button"
    const val MANAGEMENT_SAVE_WORKFLOW_BUTTON = "preset_mgmt_save_workflow_button"
    const val WORKFLOW_NAME_INPUT = "workflow_form_name_input"
    const val IMPORT_PREVIEW_LIST = "preset_import_preview_list"

    fun chipTag(id: String): String = "preset_chip_$id"
    fun environmentOptionTag(id: String): String = "environment_option_$id"
}

/**
 * Reusable preset selector bar rendered above input fields ONLY when at least one
 * preset exists for [presetState.feature] or a removed-MDM notice chip is visible.
 * Renders nothing (`0.dp`) when 0 presets and no removed-MDM notice exist.
 */
@Composable
fun PresetSelectorBar(
    presetState: ToolPresetUiState,
    enabled: Boolean,
    onChipClick: (Preset) -> Unit,
    onOpenPicker: () -> Unit,
    modifier: Modifier = Modifier,
    onDismissRemovedMdmNotice: () -> Unit = {},
) {
    val removedName = presetState.removedMdmPresetName
    if (presetState.presetsForFeature.isEmpty() && removedName == null) return

    val activeRef = presetState.selectedPreset?.ref
    val modifiedSuffix = stringResource(R.string.preset_chip_modified_suffix)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag(PresetTestTags.SELECTOR_ROW),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        LazyRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (removedName != null) {
                item(key = "__removed_mdm_notice__") {
                    FilterChip(
                        selected = false,
                        onClick = onDismissRemovedMdmNotice,
                        enabled = enabled,
                        modifier = Modifier.testTag(PresetTestTags.REMOVED_MDM_CHIP),
                        trailingIcon = {
                            Icon(
                                imageVector = Icons.Filled.Clear,
                                contentDescription = stringResource(R.string.preset_cd_dismiss),
                                modifier = Modifier.size(15.dp),
                            )
                        },
                        label = {
                            Text(
                                text = stringResource(R.string.preset_custom_removed_by_it, removedName),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                }
            }
            items(
                items = presetState.chipBarPresets,
                key = { it.ref.toStorageKey() },
            ) { preset ->
                val isSelected = preset.ref == activeRef
                val isCurlInsecure = (preset.configuration as? CurlPresetConfig)?.hasInsecureFlag == true
                val chipLabel = if (isSelected && presetState.isModified) {
                    "${preset.name} $modifiedSuffix"
                } else {
                    preset.name
                }
                FilterChip(
                    selected = isSelected,
                    onClick = { onChipClick(preset) },
                    enabled = enabled,
                    modifier = Modifier.testTag(PresetTestTags.chipTag(preset.id)),
                    leadingIcon = when {
                        preset.isProtected -> {
                            {
                                Icon(
                                    imageVector = Icons.Filled.Lock,
                                    contentDescription = stringResource(R.string.preset_cd_managed_locked),
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                        }
                        isSelected -> {
                            {
                                Icon(
                                    imageVector = Icons.Filled.Check,
                                    contentDescription = stringResource(R.string.preset_cd_selected),
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                        }
                        else -> null
                    },
                    trailingIcon = if (isCurlInsecure || preset.ipv6 != null) {
                        {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (isCurlInsecure) {
                                    Icon(
                                        imageVector = Icons.Filled.Warning,
                                        contentDescription = stringResource(R.string.preset_cd_insecure_tls),
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                                preset.ipv6?.let { ipv6Override ->
                                    Text(
                                        text = stringResource(
                                            if (ipv6Override) R.string.preset_badge_ipv6 else R.string.preset_badge_ipv4
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    } else null,
                    label = {
                        Text(
                            text = chipLabel,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                )
            }
        }

        if (presetState.presetsForFeature.isNotEmpty()) {
            OutlinedButton(
                onClick = onOpenPicker,
                enabled = enabled,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag(PresetTestTags.MORE_BUTTON),
            ) {
                Icon(
                    imageVector = Icons.Filled.Bookmarks,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.preset_btn_more),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

/**
 * Compact `52.dp` Preset Save / Status button placed beside the primary `52.dp` Run button.
 */
@Composable
fun PresetStarActionButton(
    presetState: ToolPresetUiState,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasSelected = presetState.selectedPreset != null
    val isModified = presetState.isModified
    val cdText = when {
        hasSelected && isModified -> stringResource(R.string.preset_cd_star_modified)
        hasSelected -> stringResource(R.string.preset_cd_star_active)
        else -> stringResource(R.string.preset_cd_star_save)
    }

    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(0.dp),
        border = BorderStroke(
            width = 1.dp,
            color = if (hasSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
        ),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = if (hasSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        ),
        modifier = modifier
            .size(52.dp)
            .testTag(PresetTestTags.STAR_BUTTON),
    ) {
        if (hasSelected && isModified) {
            BadgedBox(
                badge = {
                    Badge(containerColor = MaterialTheme.colorScheme.tertiary)
                },
            ) {
                Icon(
                    imageVector = Icons.Filled.Star,
                    contentDescription = cdText,
                    modifier = Modifier.size(22.dp),
                )
            }
        } else {
            Icon(
                imageVector = if (hasSelected) Icons.Filled.Star else Icons.Outlined.StarOutline,
                contentDescription = cdText,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

/**
 * Isolated `48.dp` trailing star button for tool History rows.
 */
@Composable
fun HistoryRowPresetStarButton(
    isSavedAsPreset: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    IconButton(
        onClick = onClick,
        modifier = modifier.size(48.dp),
    ) {
        Icon(
            imageVector = if (isSavedAsPreset) Icons.Filled.Star else Icons.Outlined.StarOutline,
            contentDescription = stringResource(
                if (isSavedAsPreset) R.string.preset_cd_history_matched else R.string.preset_cd_history_save
            ),
            tint = if (isSavedAsPreset) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
            },
            modifier = Modifier.size(20.dp),
        )
    }
}

/**
 * Complete modal host coordinating the Save/Edit dialog, Modified/Active Quick-Actions dialog,
 * and the More Presets bottom sheet for a tool screen.
 */
@Composable
fun ToolPresetModalsHost(
    controller: ToolPresetController,
    presetState: ToolPresetUiState,
    currentConfig: () -> PresetConfiguration,
    canSaveCurrentForm: Boolean,
    modalState: ToolPresetModalState,
) {
    if (modalState.showSaveDialog) {
        val cfg = modalState.saveOverrideConfig ?: currentConfig()
        val editing = modalState.editingPreset
        SaveOrEditPresetDialog(
            feature = presetState.feature,
            configuration = cfg,
            editingPreset = editing,
            initialIpv6 = editing?.ipv6 ?: modalState.saveInitialIpv6,
            onDismiss = { modalState.dismissSaveDialog() },
            onSave = { name, ipv6, description, tags ->
                if (editing != null) {
                    controller.updatePresetMetadata(
                        preset = editing,
                        name = name,
                        ipv6 = ipv6,
                        description = description,
                        tags = tags,
                    )
                } else {
                    controller.saveNewPreset(
                        name = name,
                        configuration = cfg,
                        ipv6 = ipv6,
                        description = description,
                        tags = tags,
                        selectAfterCreate = modalState.selectAfterCreate,
                    )
                }
                modalState.dismissSaveDialog()
            },
        )
    }

    val active = presetState.selectedPreset
    if (modalState.showQuickActionsDialog && active != null) {
        ActivePresetActionsDialog(
            preset = active,
            isModified = presetState.isModified,
            updatedByIt = presetState.updatedByItWhileModified,
            canUpdateWithForm = !active.isProtected && presetState.isModified && canSaveCurrentForm,
            canSaveAsNew = canSaveCurrentForm,
            onDismiss = { modalState.showQuickActionsDialog = false },
            onUpdate = {
                controller.updateActivePresetWithCurrentForm()
                modalState.showQuickActionsDialog = false
            },
            onSaveAsNew = {
                modalState.showQuickActionsDialog = false
                modalState.openSaveForConfig(
                    config = currentConfig(),
                    initialIpv6 = active.ipv6,
                    selectAfterCreate = true,
                )
            },
            onEditMetadata = if (!active.isProtected) {
                {
                    modalState.showQuickActionsDialog = false
                    modalState.openEditDialog(active)
                }
            } else null,
            onReset = {
                controller.resetToSelectedPreset()
                modalState.showQuickActionsDialog = false
            },
            onUnselect = {
                controller.unselectPreset()
                modalState.showQuickActionsDialog = false
            },
        )
    }

    if (modalState.showPickerSheet) {
        PresetPickerBottomSheet(
            presetState = presetState,
            onDismiss = { modalState.showPickerSheet = false },
            onSelect = { preset ->
                controller.selectPreset(preset, toggleOffIfActiveAndClean = false)
                modalState.showPickerSheet = false
            },
            onTogglePin = { preset -> controller.togglePin(preset) },
            onDuplicate = { preset -> controller.duplicatePreset(preset) },
            onEdit = { preset ->
                modalState.showPickerSheet = false
                modalState.openEditDialog(preset)
            },
            onDelete = { preset -> controller.deletePreset(preset) },
        )
    }
}

class ToolPresetModalState {
    var showPickerSheet by mutableStateOf(false)
    var showQuickActionsDialog by mutableStateOf(false)
    var showSaveDialog by mutableStateOf(false)
    var editingPreset by mutableStateOf<Preset?>(null)
    var saveOverrideConfig by mutableStateOf<PresetConfiguration?>(null)
    var saveInitialIpv6 by mutableStateOf<Boolean?>(null)
    var selectAfterCreate by mutableStateOf(true)

    fun openSaveForConfig(
        config: PresetConfiguration? = null,
        initialIpv6: Boolean? = null,
        selectAfterCreate: Boolean = true,
    ) {
        this.editingPreset = null
        this.saveOverrideConfig = config
        this.saveInitialIpv6 = initialIpv6
        this.selectAfterCreate = selectAfterCreate
        this.showSaveDialog = true
    }

    fun openEditDialog(preset: Preset) {
        this.editingPreset = preset
        this.saveOverrideConfig = preset.configuration
        this.saveInitialIpv6 = preset.ipv6
        this.selectAfterCreate = false
        this.showSaveDialog = true
    }

    fun dismissSaveDialog() {
        showSaveDialog = false
        editingPreset = null
        saveOverrideConfig = null
        saveInitialIpv6 = null
    }

    fun onChipClick(
        preset: Preset,
        presetState: ToolPresetUiState,
        controller: ToolPresetController,
    ) {
        if (preset.ref == presetState.selectedPreset?.ref && presetState.isModified) {
            showQuickActionsDialog = true
        } else {
            controller.selectPreset(preset, toggleOffIfActiveAndClean = true)
        }
    }

    fun onStarButtonClick(presetState: ToolPresetUiState, canSaveCurrentForm: Boolean) {
        if (presetState.selectedPreset != null) {
            showQuickActionsDialog = true
        } else if (canSaveCurrentForm) {
            openSaveForConfig(initialIpv6 = null, selectAfterCreate = true)
        }
    }

    fun openHistorySaveDialog(
        config: PresetConfiguration,
        isIpv6: Boolean,
        hostOrTarget: String,
        isForcedIpv4: Boolean = false,
    ) {
        val initialIpv6 = if (
            config.feature.supportsIpv6Override &&
            !DnsResolutionHelper.isLiteralAddress(hostOrTarget)
        ) {
            when {
                isIpv6 -> true
                isForcedIpv4 -> false
                else -> null
            }
        } else {
            null
        }
        openSaveForConfig(
            config = config,
            initialIpv6 = initialIpv6,
            selectAfterCreate = true,
        )
    }
}

@Composable
fun rememberToolPresetModalState(): ToolPresetModalState =
    rememberSaveable(saver = ToolPresetModalStateSaver) { ToolPresetModalState() }

@Composable
private fun SaveOrEditPresetDialog(
    feature: PresetFeature,
    configuration: PresetConfiguration,
    editingPreset: Preset?,
    initialIpv6: Boolean?,
    onDismiss: () -> Unit,
    onSave: (name: String, ipv6: Boolean?, description: String?, tags: List<String>) -> Unit,
) {
    val isEdit = editingPreset != null
    val draftKey = editingPreset?.ref?.toStorageKey()
        ?: "__new__:${configuration.feature.canonicalKey}:${configuration.targetPreview()}"
    var name by rememberSaveable(draftKey) {
        mutableStateOf(editingPreset?.name ?: configuration.suggestedName().take(PresetValidator.MAX_NAME_LENGTH))
    }
    var description by rememberSaveable(draftKey) {
        mutableStateOf(editingPreset?.description ?: "")
    }
    var tagsInput by rememberSaveable(draftKey) {
        mutableStateOf(editingPreset?.tags?.joinToString(", ") ?: "")
    }
    var ipv6Selection by rememberSaveable(draftKey, initialIpv6) {
        mutableStateOf(if (feature.supportsIpv6Override) initialIpv6 else null)
    }

    val cleanName = name.trim()
    val nameValid = cleanName.isNotEmpty() && cleanName.length <= PresetValidator.MAX_NAME_LENGTH

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(if (isEdit) R.string.preset_dialog_edit_title else R.string.preset_dialog_save_title)
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = formatSafePreview(configuration),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (configuration is CurlPresetConfig) {
                            CurlPresetBadgesRow(config = configuration)
                        }
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(PresetValidator.MAX_NAME_LENGTH) },
                    label = { Text(stringResource(R.string.preset_label_name)) },
                    placeholder = { Text(stringResource(R.string.preset_placeholder_name)) },
                    singleLine = true,
                    isError = cleanName.isEmpty(),
                    supportingText = if (cleanName.isEmpty()) {
                        { Text(stringResource(R.string.preset_error_name_required)) }
                    } else null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(PresetTestTags.SAVE_NAME_INPUT),
                )

                if (feature.supportsIpv6Override) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.preset_label_ipv6_override),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            FilterChip(
                                selected = ipv6Selection == null,
                                onClick = { ipv6Selection = null },
                                label = { Text(stringResource(R.string.preset_ipv6_follow_settings)) },
                            )
                            FilterChip(
                                selected = ipv6Selection == true,
                                onClick = { ipv6Selection = true },
                                label = { Text(stringResource(R.string.preset_ipv6_force_ipv6)) },
                            )
                            FilterChip(
                                selected = ipv6Selection == false,
                                onClick = { ipv6Selection = false },
                                label = { Text(stringResource(R.string.preset_ipv6_force_ipv4)) },
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = tagsInput,
                    onValueChange = { tagsInput = it },
                    label = { Text(stringResource(R.string.preset_label_tags)) },
                    placeholder = { Text(stringResource(R.string.preset_placeholder_tags)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it.take(PresetValidator.MAX_DESCRIPTION_LENGTH) },
                    label = { Text(stringResource(R.string.preset_label_description)) },
                    placeholder = { Text(stringResource(R.string.preset_placeholder_description)) },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = nameValid,
                modifier = Modifier.testTag(PresetTestTags.SAVE_CONFIRM_BUTTON),
                onClick = {
                    onSave(
                        cleanName,
                        ipv6Selection,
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
private fun ActivePresetActionsDialog(
    preset: Preset,
    isModified: Boolean,
    updatedByIt: Boolean,
    canUpdateWithForm: Boolean,
    canSaveAsNew: Boolean,
    onDismiss: () -> Unit,
    onUpdate: () -> Unit,
    onSaveAsNew: () -> Unit,
    onEditMetadata: (() -> Unit)?,
    onReset: () -> Unit,
    onUnselect: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (isModified) {
                    stringResource(R.string.preset_actions_modified_title, preset.name)
                } else {
                    preset.name
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (canUpdateWithForm) {
                    OutlinedButton(
                        onClick = onUpdate,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag(PresetTestTags.MODIFIED_UPDATE_BUTTON),
                    ) {
                        Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.preset_action_update, preset.name))
                    }
                }
                if (canSaveAsNew) {
                    OutlinedButton(
                        onClick = onSaveAsNew,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag(PresetTestTags.MODIFIED_SAVE_AS_NEW_BUTTON),
                    ) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            stringResource(
                                if (preset.isProtected) R.string.preset_action_save_as_copy else R.string.preset_action_save_as_new
                            )
                        )
                    }
                }
                if (isModified) {
                    OutlinedButton(
                        onClick = onReset,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag(PresetTestTags.MODIFIED_RESET_BUTTON),
                    ) {
                        Icon(Icons.Filled.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            stringResource(
                                if (updatedByIt) R.string.preset_action_reset_updated else R.string.preset_action_reset
                            )
                        )
                    }
                } else if (onEditMetadata != null) {
                    OutlinedButton(
                        onClick = onEditMetadata,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.preset_action_edit))
                    }
                }
                TextButton(
                    onClick = onUnselect,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(PresetTestTags.MODIFIED_UNSELECT_BUTTON),
                ) {
                    Text(stringResource(R.string.preset_action_unselect))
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun PresetPickerBottomSheet(
    presetState: ToolPresetUiState,
    onDismiss: () -> Unit,
    onSelect: (Preset) -> Unit,
    onTogglePin: (Preset) -> Unit,
    onDuplicate: (Preset) -> Unit,
    onEdit: (Preset) -> Unit,
    onDelete: (Preset) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var searchQuery by remember { mutableStateOf("") }
    var selectedTag by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<Preset?>(null) }
    var multiSelectMode by remember { mutableStateOf(false) }
    var selectedOrder by remember { mutableStateOf<List<PresetRef>>(emptyList()) }
    val onRunCompiledBulk = LocalRunCompiledBulk.current

    val allTags = remember(presetState.presetsForFeature) {
        presetState.presetsForFeature
            .flatMap { it.tags }
            .distinct()
            .sortedBy { it.lowercase() }
    }

    val filtered = remember(presetState.presetsForFeature, searchQuery, selectedTag) {
        val q = searchQuery.trim().lowercase()
        presetState.presetsForFeature.filter { preset ->
            val tagOk = selectedTag == null || selectedTag in preset.tags
            val queryOk = q.isEmpty() ||
                preset.name.lowercase().contains(q) ||
                preset.configuration.targetPreview().lowercase().contains(q) ||
                (preset.description?.lowercase()?.contains(q) == true) ||
                preset.tags.any { it.lowercase().contains(q) }
            tagOk && queryOk
        }
    }

    val grouped = remember(filtered) {
        listOf(PresetSource.MDM, PresetSource.LOCAL, PresetSource.IMPORTED)
            .mapNotNull { source ->
                val list = filtered.filter { it.source == source }
                if (list.isEmpty()) null else source to list
            }
    }
    val orderedVisiblePresets = remember(grouped) { grouped.flatMap { it.second } }
    val presetByRef = remember(presetState.presetsForFeature) {
        presetState.presetsForFeature.associateBy { it.ref }
    }
    val validSelectedOrder = remember(selectedOrder, presetByRef) {
        selectedOrder.filter { it in presetByRef }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val onManagePresets = LocalNavigateToPresets.current
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.preset_picker_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onRunCompiledBulk != null && presetState.presetsForFeature.size >= 2) {
                        TextButton(
                            onClick = {
                                multiSelectMode = !multiSelectMode
                                if (!multiSelectMode) selectedOrder = emptyList()
                            },
                            modifier = Modifier.testTag(PresetTestTags.PICKER_MULTI_SELECT_TOGGLE),
                        ) {
                            Text(
                                stringResource(
                                    if (multiSelectMode) {
                                        R.string.preset_picker_btn_done_select
                                    } else {
                                        R.string.preset_picker_btn_select_multiple
                                    }
                                )
                            )
                        }
                    }
                    if (onManagePresets != null) {
                        TextButton(
                            onClick = {
                                onDismiss()
                                onManagePresets()
                            },
                            modifier = Modifier.testTag(PresetTestTags.PICKER_MANAGE_BUTTON),
                        ) {
                            Text(stringResource(R.string.preset_picker_manage_all))
                        }
                    }
                }
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text(stringResource(R.string.preset_picker_search_hint)) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Filled.Clear, contentDescription = stringResource(R.string.common_btn_clear))
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            if (allTags.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(
                        selected = selectedTag == null,
                        onClick = { selectedTag = null },
                        label = { Text(stringResource(R.string.preset_picker_all_tags)) },
                    )
                    allTags.forEach { tag ->
                        FilterChip(
                            selected = selectedTag == tag,
                            onClick = { selectedTag = if (selectedTag == tag) null else tag },
                            label = { Text(tag) },
                        )
                    }
                }
            }

            if (multiSelectMode) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = {
                            val currentSet = validSelectedOrder.toSet()
                            val appended = orderedVisiblePresets.map { it.ref }.filter { it !in currentSet }
                            selectedOrder = validSelectedOrder + appended
                        },
                        enabled = orderedVisiblePresets.isNotEmpty(),
                        modifier = Modifier.testTag(PresetTestTags.PICKER_SELECT_ALL_BUTTON),
                    ) {
                        Icon(Icons.Filled.SelectAll, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.preset_picker_btn_select_all))
                    }
                    if (validSelectedOrder.isNotEmpty()) {
                        TextButton(
                            onClick = { selectedOrder = emptyList() },
                            modifier = Modifier.testTag(PresetTestTags.PICKER_CLEAR_SELECTION_BUTTON),
                        ) {
                            Text(stringResource(R.string.preset_picker_btn_clear_selection))
                        }
                    }
                }
            } else if (
                onRunCompiledBulk != null &&
                (searchQuery.isNotBlank() || selectedTag != null) &&
                orderedVisiblePresets.size >= 2
            ) {
                val filteredCount = orderedVisiblePresets.size
                val label = stringResource(R.string.bulk_source_multi_preset, filteredCount)
                OutlinedButton(
                    onClick = {
                        val config = PresetBulkCompiler.compileMultiPresetRun(
                            presets = orderedVisiblePresets,
                            catalog = PresetCatalog(presets = presetState.presetsForFeature),
                        )
                        onDismiss()
                        onRunCompiledBulk(CompiledBulkLaunch(config = config, sourceLabel = label, autoRun = true))
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(PresetTestTags.PICKER_RUN_FILTERED_BUTTON),
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.preset_picker_btn_run_filtered, filteredCount))
                }
            }

            if (grouped.isEmpty()) {
                Text(
                    text = stringResource(R.string.preset_picker_no_matches),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 16.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    grouped.forEach { (source, list) ->
                        item(key = "header_${source.name}") {
                            SourceSectionHeader(source = source)
                        }
                        items(items = list, key = { it.ref.toStorageKey() }) { preset ->
                            val selectionIndex = if (multiSelectMode) {
                                val idx = validSelectedOrder.indexOf(preset.ref)
                                if (idx >= 0) idx + 1 else null
                            } else {
                                null
                            }
                            PresetPickerRow(
                                preset = preset,
                                isSelected = preset.ref == presetState.selectedPreset?.ref,
                                isPinned = preset.ref in presetState.pinnedRefs,
                                multiSelectMode = multiSelectMode,
                                selectionOrderNumber = selectionIndex,
                                onSelect = {
                                    if (multiSelectMode) {
                                        selectedOrder = if (preset.ref in validSelectedOrder) {
                                            validSelectedOrder - preset.ref
                                        } else {
                                            validSelectedOrder + preset.ref
                                        }
                                    } else {
                                        onSelect(preset)
                                    }
                                },
                                onTogglePin = { onTogglePin(preset) },
                                onDuplicate = { onDuplicate(preset) },
                                onEdit = { onEdit(preset) },
                                onRequestDelete = { pendingDelete = preset },
                            )
                        }
                    }
                }
            }

            if (multiSelectMode && onRunCompiledBulk != null) {
                val selectedPresets = validSelectedOrder.mapNotNull { presetByRef[it] }
                val sourceLabel = stringResource(R.string.bulk_source_multi_preset, selectedPresets.size)
                Button(
                    onClick = {
                        val config = PresetBulkCompiler.compileMultiPresetRun(
                            presets = selectedPresets,
                            catalog = PresetCatalog(presets = presetState.presetsForFeature),
                        )
                        onDismiss()
                        onRunCompiledBulk(CompiledBulkLaunch(config = config, sourceLabel = sourceLabel, autoRun = true))
                    },
                    enabled = selectedPresets.isNotEmpty(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(PresetTestTags.PICKER_RUN_SELECTED_BUTTON),
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.preset_picker_btn_run_selected, selectedPresets.size))
                }
            }
        }
    }

    pendingDelete?.let { toDelete ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.preset_delete_confirm_title)) },
            text = { Text(stringResource(R.string.preset_delete_confirm_message, toDelete.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDelete(toDelete)
                        pendingDelete = null
                    },
                ) {
                    Text(
                        text = stringResource(R.string.preset_action_delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(R.string.common_btn_cancel))
                }
            },
        )
    }
}

@Composable
private fun SourceSectionHeader(source: PresetSource) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (source == PresetSource.MDM) {
            Icon(
                imageVector = Icons.Filled.Lock,
                contentDescription = stringResource(R.string.preset_cd_managed_locked),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(15.dp),
            )
        }
        Text(
            text = stringResource(
                when (source) {
                    PresetSource.MDM -> R.string.preset_source_mdm
                    PresetSource.LOCAL -> R.string.preset_source_local
                    PresetSource.IMPORTED -> R.string.preset_source_imported
                }
            ),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PresetPickerRow(
    preset: Preset,
    isSelected: Boolean,
    isPinned: Boolean,
    multiSelectMode: Boolean = false,
    selectionOrderNumber: Int? = null,
    onSelect: () -> Unit,
    onTogglePin: () -> Unit,
    onDuplicate: () -> Unit,
    onEdit: () -> Unit,
    onRequestDelete: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val isChecked = selectionOrderNumber != null

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (isChecked || (!multiSelectMode && isSelected)) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
        },
        border = if (isChecked || (!multiSelectMode && isSelected)) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
        } else {
            null
        },
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .then(
                if (multiSelectMode) {
                    Modifier.toggleable(
                        value = isChecked,
                        role = Role.Checkbox,
                        onValueChange = { onSelect() },
                    )
                } else {
                    Modifier.clickable(onClick = onSelect)
                },
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = if (multiSelectMode) 4.dp else 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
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
                    Text(
                        text = preset.name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = stringResource(R.string.preset_cd_selected),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
                Text(
                    text = formatSafePreview(preset.configuration),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!preset.description.isNullOrBlank()) {
                    Text(
                        text = preset.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val hasBadges = preset.ipv6 != null || preset.tags.isNotEmpty() || preset.configuration is CurlPresetConfig
                if (hasBadges) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        preset.ipv6?.let { ipv6 ->
                            SmallInfoBadge(
                                text = stringResource(if (ipv6) R.string.preset_badge_ipv6 else R.string.preset_badge_ipv4),
                            )
                        }
                        if (preset.configuration is CurlPresetConfig) {
                            CurlPresetBadgesRow(config = preset.configuration)
                        }
                        preset.tags.forEach { tag ->
                            SmallInfoBadge(text = "#$tag")
                        }
                    }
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
                        modifier = Modifier.size(18.dp),
                    )
                }

                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(
                            imageVector = Icons.Filled.MoreVert,
                            contentDescription = stringResource(R.string.preset_cd_actions),
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.preset_action_duplicate)) },
                            leadingIcon = { Icon(Icons.Filled.ContentCopy, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onDuplicate()
                            },
                        )
                        if (!preset.isProtected) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.preset_action_edit)) },
                                leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    onEdit()
                                },
                            )
                            HorizontalDivider()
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
                                    onRequestDelete()
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CurlPresetBadgesRow(config: CurlPresetConfig) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (config.hasInsecureFlag) {
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = MaterialTheme.colorScheme.errorContainer,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Warning,
                        contentDescription = stringResource(R.string.preset_cd_insecure_tls),
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(12.dp),
                    )
                    Text(
                        text = stringResource(R.string.preset_badge_insecure_tls),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
        }
        if (config.headers.isNotEmpty()) {
            SmallInfoBadge(
                text = stringResource(R.string.preset_badge_headers_count, config.headers.size),
            )
        }
        if (config.resolveRules.isNotEmpty() || config.resolveTargetMode) {
            SmallInfoBadge(text = stringResource(R.string.preset_badge_resolve))
        }
    }
}

@Composable
private fun SmallInfoBadge(text: String) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

private fun formatSafePreview(config: PresetConfiguration): String {
    if (config !is CurlPresetConfig) return config.targetPreview()
    val base = config.targetPreview()
    val maskedHeaders = config.headers.takeIf { it.isNotEmpty() }?.let { pairs ->
        SensitiveHeaderHelper.maskRawHeaders(pairs.joinToString("\n") { (k, v) -> "$k: $v" })
            .lineSequence()
            .joinToString("; ")
    }
    return if (maskedHeaders.isNullOrEmpty()) base else "$base · $maskedHeaders"
}

/**
 * Slim global Environment context sub-bar rendered below the TopAppBar ONLY on the
 * 7 preset-enabled tool screens + Presets when at least one environment exists.
 */
@Composable
fun EnvironmentContextSubBar(
    catalog: PresetCatalog,
    onSelectEnvironment: (ref: PresetRef?, forceReapply: Boolean) -> Unit,
    onManageEnvironments: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    if (catalog.environments.isEmpty()) return

    var showSwitcherDialog by remember { mutableStateOf(false) }
    val activeEnv = catalog.selectedEnvironment
    val overrides = remember(catalog) { catalog.environmentOverrides(activeEnv) }
    val nonMissingOverrides = remember(overrides) {
        overrides.filter { it.reason != EnvironmentOverrideReason.MISSING_REFERENCE }
    }
    val missingRefs = remember(catalog, activeEnv) {
        activeEnv?.let { catalog.missingEnvironmentReferences(it) }.orEmpty()
    }

    val hasIssue = missingRefs.isNotEmpty() || nonMissingOverrides.isNotEmpty()
    val containerColor = when {
        missingRefs.isNotEmpty() -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
        nonMissingOverrides.isNotEmpty() -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f)
        activeEnv != null -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
    }
    val contentColor = when {
        missingRefs.isNotEmpty() -> MaterialTheme.colorScheme.onErrorContainer
        nonMissingOverrides.isNotEmpty() -> MaterialTheme.colorScheme.onTertiaryContainer
        activeEnv != null -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag(PresetTestTags.ENVIRONMENT_SUB_BAR)
            .clickable { showSwitcherDialog = true },
        color = containerColor,
        contentColor = contentColor,
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Public,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                if (activeEnv?.isProtected == true) {
                    Icon(
                        imageVector = Icons.Filled.Lock,
                        contentDescription = stringResource(R.string.preset_cd_managed_locked),
                        modifier = Modifier.size(14.dp),
                    )
                }
                Text(
                    text = if (activeEnv == null) {
                        stringResource(R.string.env_bar_none_label)
                    } else {
                        stringResource(R.string.env_bar_active_label, activeEnv.name)
                    },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (activeEnv != null) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )

                if (activeEnv != null && hasIssue) {
                    if (missingRefs.isNotEmpty()) {
                        EnvironmentSubBarBadge(
                            text = stringResource(R.string.env_bar_badge_missing, missingRefs.size),
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        )
                    }
                    if (nonMissingOverrides.isNotEmpty()) {
                        EnvironmentSubBarBadge(
                            text = stringResource(R.string.env_bar_badge_overridden, nonMissingOverrides.size),
                            containerColor = MaterialTheme.colorScheme.tertiary,
                            contentColor = MaterialTheme.colorScheme.onTertiary,
                        )
                    }
                }

                if (activeEnv != null) {
                    val clearCd = stringResource(R.string.env_bar_cd_clear)
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button) {
                                onSelectEnvironment(null, false)
                            }
                            .semantics { contentDescription = clearCd }
                            .testTag(PresetTestTags.ENVIRONMENT_SUB_BAR_CLEAR_BUTTON),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Clear,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }

                Icon(
                    imageVector = Icons.Filled.ExpandMore,
                    contentDescription = stringResource(R.string.env_bar_cd_switch),
                    modifier = Modifier.size(18.dp),
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        }
    }

    if (showSwitcherDialog) {
        EnvironmentSwitcherDialog(
            catalog = catalog,
            onDismiss = { showSwitcherDialog = false },
            onSelectEnvironment = { ref, forceReapply ->
                showSwitcherDialog = false
                onSelectEnvironment(ref, forceReapply)
            },
            onManageEnvironments = onManageEnvironments?.let { nav ->
                {
                    showSwitcherDialog = false
                    nav()
                }
            },
        )
    }
}

@Composable
private fun EnvironmentSubBarBadge(
    text: String,
    containerColor: Color,
    contentColor: Color,
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = containerColor,
        contentColor = contentColor,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Warning,
                contentDescription = null,
                modifier = Modifier.size(12.dp),
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun EnvironmentSwitcherDialog(
    catalog: PresetCatalog,
    onDismiss: () -> Unit,
    onSelectEnvironment: (ref: PresetRef?, forceReapply: Boolean) -> Unit,
    onManageEnvironments: (() -> Unit)?,
) {
    val activeEnv = catalog.selectedEnvironment
    val overrides = remember(catalog) { catalog.environmentOverrides(activeEnv) }
    var searchQuery by remember { mutableStateOf("") }
    val sortedEnvs = remember(catalog.environments) {
        catalog.environments.sortedWith(
            compareBy<PresetEnvironment> {
                when (it.source) {
                    PresetSource.MDM -> 0
                    PresetSource.LOCAL -> 1
                    PresetSource.IMPORTED -> 2
                }
            }.thenBy { it.name.lowercase() }
        )
    }
    val filteredEnvs = remember(sortedEnvs, searchQuery, catalog.presets) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) {
            sortedEnvs
        } else {
            sortedEnvs.filter { env ->
                env.name.lowercase().contains(q) ||
                    (env.description?.lowercase()?.contains(q) == true) ||
                    env.selections.any { (feature, presetId) ->
                        presetId.lowercase().contains(q) ||
                            (catalog.resolvePresetForEnvironment(feature, presetId)?.name?.lowercase()?.contains(q) == true)
                    }
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.env_switcher_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (sortedEnvs.size >= 6) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text(stringResource(R.string.env_mgmt_search_hint)) },
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(Icons.Filled.Clear, contentDescription = stringResource(R.string.common_btn_clear))
                                }
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .testTag(PresetTestTags.ENVIRONMENT_SWITCHER_LIST),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (activeEnv != null && overrides.isNotEmpty()) {
                        item(key = "__overrides__", contentType = "overrides") {
                            Card(
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                ),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.env_switcher_status_header, activeEnv.name),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    overrides.forEach { ov ->
                                        val featLabel = stringResource(envFeatureLabelRes(ov.feature))
                                        val line = when (ov.reason) {
                                            EnvironmentOverrideReason.MISSING_REFERENCE ->
                                                stringResource(
                                                    R.string.env_missing_ref_item,
                                                    activeEnv.name,
                                                    featLabel,
                                                    ov.expectedPresetId,
                                                )
                                            EnvironmentOverrideReason.MODIFIED_FIELDS ->
                                                stringResource(
                                                    R.string.env_override_modified_item,
                                                    featLabel,
                                                    ov.expectedPreset?.name ?: ov.expectedPresetId,
                                                )
                                            EnvironmentOverrideReason.SWITCHED_PRESET ->
                                                stringResource(
                                                    R.string.env_override_switched_item,
                                                    featLabel,
                                                    ov.actualPreset?.name ?: stringResource(R.string.env_override_none),
                                                    ov.expectedPreset?.name ?: ov.expectedPresetId,
                                                )
                                        }
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Warning,
                                                contentDescription = null,
                                                modifier = Modifier.size(14.dp),
                                                tint = if (ov.reason == EnvironmentOverrideReason.MISSING_REFERENCE) {
                                                    MaterialTheme.colorScheme.error
                                                } else {
                                                    MaterialTheme.colorScheme.tertiary
                                                },
                                            )
                                            Text(
                                                text = line,
                                                style = MaterialTheme.typography.bodySmall,
                                            )
                                        }
                                    }
                                    if (overrides.any { it.reason != EnvironmentOverrideReason.MISSING_REFERENCE }) {
                                        OutlinedButton(
                                            onClick = { onSelectEnvironment(activeEnv.ref, true) },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag(PresetTestTags.ENVIRONMENT_REAPPLY_BUTTON),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.RestartAlt,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp),
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text(stringResource(R.string.env_action_reapply))
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Clear / None option (keeps current tool presets & field values untouched)
                    item(key = "__clear_none__", contentType = "clear_option") {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            border = if (activeEnv == null) {
                                BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
                            } else {
                                BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag(PresetTestTags.ENVIRONMENT_CLEAR_BUTTON)
                                .clickable { onSelectEnvironment(null, false) },
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.env_switcher_none_title),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (activeEnv == null) FontWeight.SemiBold else FontWeight.Medium,
                                    )
                                    Text(
                                        text = stringResource(R.string.env_switcher_none_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (activeEnv == null) {
                                    Icon(
                                        imageVector = Icons.Filled.Check,
                                        contentDescription = stringResource(R.string.preset_cd_selected),
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    }

                    if (filteredEnvs.isEmpty() && searchQuery.isNotBlank()) {
                        item(key = "__no_matches__", contentType = "empty") {
                            Text(
                                text = stringResource(R.string.env_mgmt_no_matches),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                        }
                    } else {
                        items(
                            items = filteredEnvs,
                            key = { it.ref.toStorageKey() },
                            contentType = { "env_option" },
                        ) { env ->
                            val isSelected = env.ref == activeEnv?.ref
                            val missing = catalog.missingEnvironmentReferences(env)
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
                                } else {
                                    MaterialTheme.colorScheme.surface
                                },
                                border = BorderStroke(
                                    width = if (isSelected) 1.5.dp else 1.dp,
                                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag(PresetTestTags.environmentOptionTag(env.id))
                                    .clickable { onSelectEnvironment(env.ref, false) },
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        if (env.isProtected) {
                                            Icon(
                                                imageVector = Icons.Filled.Lock,
                                                contentDescription = stringResource(R.string.preset_cd_managed_locked),
                                                modifier = Modifier.size(14.dp),
                                                tint = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                        Text(
                                            text = env.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = MaterialTheme.colorScheme.surfaceVariant,
                                        ) {
                                            Text(
                                                text = when (env.source) {
                                                    PresetSource.MDM -> stringResource(R.string.preset_source_mdm)
                                                    PresetSource.LOCAL -> stringResource(R.string.preset_source_local)
                                                    PresetSource.IMPORTED -> stringResource(R.string.preset_source_imported)
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                            )
                                        }
                                        if (isSelected) {
                                            Icon(
                                                imageVector = Icons.Filled.Check,
                                                contentDescription = stringResource(R.string.preset_cd_selected),
                                                modifier = Modifier.size(18.dp),
                                                tint = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    }
                                    if (!env.description.isNullOrBlank()) {
                                        Text(
                                            text = env.description,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    val toolNames = PresetFeature.entries
                                        .filter { it in env.selections }
                                        .map { stringResource(envFeatureLabelRes(it)) }
                                    Text(
                                        text = stringResource(R.string.env_tools_summary, toolNames.joinToString(", ")),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    if (missing.isNotEmpty()) {
                                        Text(
                                            text = stringResource(R.string.env_bar_badge_missing, missing.size),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onManageEnvironments != null) {
                    TextButton(onClick = onManageEnvironments) {
                        Text(stringResource(R.string.env_action_manage))
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.common_btn_close))
                }
            }
        },
    )
}

private fun envFeatureLabelRes(feature: PresetFeature): Int = when (feature) {
    PresetFeature.NTP -> R.string.nav_ntp_check
    PresetFeature.DIG -> R.string.nav_dig_test
    PresetFeature.PING -> R.string.nav_ping
    PresetFeature.PORT_SCANNER -> R.string.nav_port_scanner
    PresetFeature.HTTPS_CERT -> R.string.nav_https_cert
    PresetFeature.CURL -> R.string.nav_curl
    PresetFeature.TRACEROUTE -> R.string.nav_traceroute
}
