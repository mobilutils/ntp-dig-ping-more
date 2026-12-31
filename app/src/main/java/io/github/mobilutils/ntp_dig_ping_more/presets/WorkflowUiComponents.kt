package io.github.mobilutils.ntp_dig_ping_more.presets

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Comment
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.mobilutils.ntp_dig_ping_more.R

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EmptyWorkflowsState(
    onCreate: () -> Unit,
    onLoadSampleWorkflow: () -> Unit,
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
                imageVector = Icons.AutoMirrored.Filled.PlaylistPlay,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(32.dp),
            )
            Text(
                text = stringResource(R.string.wf_mgmt_empty_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(R.string.wf_mgmt_empty_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(onClick = onCreate) {
                    Text(stringResource(R.string.wf_mgmt_btn_create))
                }
                FilledTonalButton(onClick = onLoadSampleWorkflow) {
                    Text(stringResource(R.string.wf_mgmt_btn_sample_wf))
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorkflowListCard(
    workflow: PresetWorkflow,
    catalog: PresetCatalog,
    missingRefs: List<MissingWorkflowRef>,
    onRun: () -> Unit,
    onRename: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onExportPresetPack: () -> Unit,
    onExportBulkJson: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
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
                if (workflow.isProtected) {
                    Icon(
                        imageVector = Icons.Filled.Lock,
                        contentDescription = stringResource(R.string.preset_cd_managed_locked),
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
                Text(
                    text = workflow.name,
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
                        text = when (workflow.source) {
                            PresetSource.MDM -> stringResource(R.string.preset_source_mdm)
                            PresetSource.LOCAL -> stringResource(R.string.preset_source_local)
                            PresetSource.IMPORTED -> stringResource(R.string.preset_source_imported)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    Text(
                        text = stringResource(R.string.wf_steps_count, workflow.steps.size),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(
                            imageVector = Icons.Filled.MoreVert,
                            contentDescription = stringResource(R.string.wf_cd_actions),
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        if (!workflow.isProtected) {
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
                                onExportPresetPack()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.wf_action_export_bulk)) },
                            leadingIcon = { Icon(Icons.Filled.Terminal, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onExportBulkJson()
                            },
                        )
                        if (!workflow.isProtected) {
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

            if (!workflow.description.isNullOrBlank() || workflow.tags.isNotEmpty()) {
                val subtitle = buildList {
                    workflow.description?.let { add(it) }
                    if (workflow.tags.isNotEmpty()) add(workflow.tags.joinToString(", ") { "#$it" })
                }.joinToString(" · ")
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                workflow.steps.forEachIndexed { index, step ->
                    val stepNumber = index + 1
                    when (step) {
                        is WorkflowStep.PresetCommand -> {
                            val resolved = catalog.resolvePresetById(step.feature, step.presetId)
                            val toolLabel = stringResource(featureLabelRes(step.feature))
                            if (resolved != null) {
                                val title = step.label ?: resolved.name
                                val argsSuffix = step.extraArgs?.let { " [$it]" }.orEmpty()
                                Text(
                                    text = "$stepNumber. $toolLabel: $title$argsSuffix",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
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
                                            R.string.wf_missing_ref_item,
                                            stepNumber,
                                            toolLabel,
                                            step.presetId,
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        }
                        is WorkflowStep.Sleep -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Schedule,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = "$stepNumber. ${stringResource(R.string.wf_step_sleep_label, step.seconds)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        is WorkflowStep.Comment -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Comment,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = "$stepNumber. ${stringResource(R.string.wf_step_comment_label, step.text)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledTonalButton(onClick = onRun) {
                    Icon(
                        imageVector = Icons.Filled.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.wf_action_run))
                }
            }
        }
    }
}

internal data class WorkflowDraftInit(
    val editingWorkflow: PresetWorkflow? = null,
    val initialSteps: List<WorkflowStep> = emptyList(),
    val initialSelectedPresetsByStep: Map<Int, Preset> = emptyMap(),
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun WorkflowFormDialog(
    draftInit: WorkflowDraftInit,
    catalog: PresetCatalog,
    onDismiss: () -> Unit,
    onDuplicateShadowedPreset: (Preset, (Preset) -> Unit) -> Unit,
    onSave: (
        name: String,
        description: String?,
        tags: List<String>,
        steps: List<WorkflowStep>,
    ) -> Unit,
) {
    val editing = draftInit.editingWorkflow
    val isEdit = editing != null
    val draftKey = editing?.ref?.toStorageKey() ?: "__create__"
    var name by rememberSaveable(draftKey) { mutableStateOf(editing?.name ?: "") }
    var description by rememberSaveable(draftKey) { mutableStateOf(editing?.description ?: "") }
    var tagsInput by rememberSaveable(draftKey) { mutableStateOf(editing?.tags?.joinToString(", ") ?: "") }
    var validationError by remember(draftKey) { mutableStateOf<String?>(null) }

    val defaultInitialStep = remember(catalog) {
        catalog.presets.firstOrNull()?.let {
            WorkflowStep.PresetCommand(feature = it.feature, presetId = it.id)
        } ?: WorkflowStep.Comment(text = "Check network")
    }
    val steps = rememberSaveable(draftKey, saver = WorkflowStepStateListSaver) {
        mutableStateListOf<WorkflowStep>().apply {
            val seed = editing?.steps ?: draftInit.initialSteps
            if (seed.isNotEmpty()) {
                addAll(seed)
            } else {
                add(defaultInitialStep)
            }
        }
    }
    // Tracks original selected Preset per step index when pre-populated via "Save as Workflow",
    // so shadowed personal presets can be warned and fixed in one tap.
    val explicitSelectedPresets = rememberSaveable(draftKey, saver = ExplicitPresetsStateMapSaver) {
        mutableStateMapOf<Int, Preset>().apply {
            putAll(draftInit.initialSelectedPresetsByStep)
        }
    }

    fun swapSteps(fromIdx: Int, toIdx: Int) {
        val moved = steps.removeAt(fromIdx)
        steps.add(toIdx, moved)
        val fromExplicit = explicitSelectedPresets.remove(fromIdx)
        val toExplicit = explicitSelectedPresets.remove(toIdx)
        if (fromExplicit != null) explicitSelectedPresets[toIdx] = fromExplicit
        if (toExplicit != null) explicitSelectedPresets[fromIdx] = toExplicit
    }

    fun removeStepAt(idx: Int) {
        steps.removeAt(idx)
        val shifted = explicitSelectedPresets.entries
            .filter { it.key != idx }
            .associate { (k, v) -> (if (k > idx) k - 1 else k) to v }
        explicitSelectedPresets.clear()
        explicitSelectedPresets.putAll(shifted)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (isEdit) R.string.wf_form_title_edit else R.string.wf_form_title_create
                )
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { if (it.length <= PresetValidator.MAX_NAME_LENGTH) name = it },
                    label = { Text(stringResource(R.string.preset_label_name)) },
                    placeholder = { Text(stringResource(R.string.wf_field_name_hint)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(PresetTestTags.WORKFLOW_NAME_INPUT),
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { if (it.length <= PresetValidator.MAX_DESCRIPTION_LENGTH) description = it },
                    label = { Text(stringResource(R.string.preset_label_description)) },
                    singleLine = false,
                    maxLines = 2,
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

                Text(
                    text = stringResource(R.string.wf_form_steps_label, steps.size),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )

                steps.forEachIndexed { index, step ->
                    val explicitPreset = explicitSelectedPresets[index]
                    val shadowedPreset = if (
                        step is WorkflowStep.PresetCommand &&
                        explicitPreset != null &&
                        explicitPreset.source != PresetSource.MDM
                    ) {
                        val resolved = catalog.resolvePresetById(step.feature, step.presetId)
                        if (resolved != null && resolved.ref != explicitPreset.ref) explicitPreset else null
                    } else {
                        null
                    }

                    WorkflowStepEditorCard(
                        index = index,
                        totalSteps = steps.size,
                        step = step,
                        catalog = catalog,
                        shadowedPersonalPreset = shadowedPreset,
                        onUpdate = { updated -> steps[index] = updated },
                        onClearExplicitTracking = { explicitSelectedPresets.remove(index) },
                        onFixShadowedPreset = { personal ->
                            onDuplicateShadowedPreset(personal) { copy ->
                                if (index < steps.size) {
                                    val cur = steps[index]
                                    if (cur is WorkflowStep.PresetCommand) {
                                        steps[index] = cur.copy(presetId = copy.id)
                                        explicitSelectedPresets[index] = copy
                                    }
                                }
                            }
                        },
                        onMoveUp = { if (index > 0) swapSteps(index, index - 1) },
                        onMoveDown = { if (index < steps.lastIndex) swapSteps(index, index + 1) },
                        onRemove = { if (steps.size > 1) removeStepAt(index) },
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            val firstPreset = catalog.presets.firstOrNull()
                            val newStep = if (firstPreset != null) {
                                WorkflowStep.PresetCommand(feature = firstPreset.feature, presetId = firstPreset.id)
                            } else {
                                WorkflowStep.PresetCommand(feature = PresetFeature.PING, presetId = "")
                            }
                            steps.add(newStep)
                        },
                        enabled = steps.size < PresetValidator.MAX_WORKFLOW_STEPS,
                    ) {
                        Text(stringResource(R.string.wf_form_btn_add_preset))
                    }
                    OutlinedButton(
                        onClick = { steps.add(WorkflowStep.Sleep(seconds = 5)) },
                        enabled = steps.size < PresetValidator.MAX_WORKFLOW_STEPS,
                    ) {
                        Text(stringResource(R.string.wf_form_btn_add_sleep))
                    }
                    OutlinedButton(
                        onClick = { steps.add(WorkflowStep.Comment(text = "Checkpoint")) },
                        enabled = steps.size < PresetValidator.MAX_WORKFLOW_STEPS,
                    ) {
                        Text(stringResource(R.string.wf_form_btn_add_comment))
                    }
                }

                validationError?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val candidate = PresetWorkflow(
                        id = editing?.id ?: "wf-preview",
                        name = name.trim(),
                        description = description.trim().ifEmpty { null },
                        tags = PresetValidator.parseTagsInput(tagsInput),
                        steps = steps.toList(),
                        source = editing?.source ?: PresetSource.LOCAL,
                    )
                    val result = PresetValidator.validateWorkflow(candidate)
                    if (result.isFailure) {
                        validationError = result.exceptionOrNull()?.message ?: "Invalid workflow"
                        return@Button
                    }
                    val valid = result.getOrThrow()
                    onSave(valid.name, valid.description, valid.tags, valid.steps)
                },
                enabled = name.trim().isNotEmpty() && steps.isNotEmpty(),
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WorkflowStepEditorCard(
    index: Int,
    totalSteps: Int,
    step: WorkflowStep,
    catalog: PresetCatalog,
    shadowedPersonalPreset: Preset?,
    onUpdate: (WorkflowStep) -> Unit,
    onClearExplicitTracking: () -> Unit,
    onFixShadowedPreset: (Preset) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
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
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "#${index + 1}",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onMoveUp,
                        enabled = index > 0,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            Icons.Filled.KeyboardArrowUp,
                            contentDescription = stringResource(R.string.wf_step_cd_move_up),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(
                        onClick = onMoveDown,
                        enabled = index < totalSteps - 1,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            Icons.Filled.KeyboardArrowDown,
                            contentDescription = stringResource(R.string.wf_step_cd_move_down),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(
                        onClick = onRemove,
                        enabled = totalSteps > 1,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = stringResource(R.string.wf_step_cd_remove),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            when (step) {
                is WorkflowStep.PresetCommand -> {
                    var featureExpanded by remember { mutableStateOf(false) }
                    var presetExpanded by remember { mutableStateOf(false) }

                    val presetsForFeature = remember(catalog.presets, step.feature) {
                        catalog.presets
                            .asSequence()
                            .filter { it.feature == step.feature }
                            .map { it.id }
                            .distinct()
                            .mapNotNull { id -> catalog.resolvePresetById(step.feature, id) }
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
                    val resolved = if (step.presetId.isNotBlank()) {
                        catalog.resolvePresetById(step.feature, step.presetId)
                    } else null
                    val isMissing = step.presetId.isNotBlank() && resolved == null
                    val presetDisplay = when {
                        step.presetId.isBlank() -> stringResource(R.string.env_form_unassigned)
                        resolved != null -> resolved.name
                        else -> stringResource(R.string.wf_step_missing_preset, step.presetId)
                    }

                    ExposedDropdownMenuBox(
                        expanded = featureExpanded,
                        onExpandedChange = { featureExpanded = !featureExpanded },
                    ) {
                        OutlinedTextField(
                            value = stringResource(featureLabelRes(step.feature)),
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(stringResource(R.string.preset_mgmt_label_tool)) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = featureExpanded) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .menuAnchor(MenuAnchorType.PrimaryNotEditable),
                        )
                        ExposedDropdownMenu(
                            expanded = featureExpanded,
                            onDismissRequest = { featureExpanded = false },
                        ) {
                            PresetFeature.entries.forEach { candidate ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(featureLabelRes(candidate))) },
                                    onClick = {
                                        featureExpanded = false
                                        onClearExplicitTracking()
                                        val firstForNewFeature = catalog.forFeature(candidate).firstOrNull()?.id ?: ""
                                        onUpdate(step.copy(feature = candidate, presetId = firstForNewFeature))
                                    },
                                )
                            }
                        }
                    }

                    ExposedDropdownMenuBox(
                        expanded = presetExpanded,
                        onExpandedChange = { presetExpanded = !presetExpanded },
                    ) {
                        OutlinedTextField(
                            value = presetDisplay,
                            onValueChange = {},
                            readOnly = true,
                            isError = isMissing || step.presetId.isBlank(),
                            label = { Text(stringResource(R.string.preset_picker_title)) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = presetExpanded) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .menuAnchor(MenuAnchorType.PrimaryNotEditable),
                        )
                        ExposedDropdownMenu(
                            expanded = presetExpanded,
                            onDismissRequest = { presetExpanded = false },
                        ) {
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
                                        presetExpanded = false
                                        onClearExplicitTracking()
                                        onUpdate(step.copy(presetId = preset.id))
                                    },
                                )
                            }
                        }
                    }

                    if (shadowedPersonalPreset != null) {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = stringResource(
                                        R.string.wf_shadowed_mdm_warning,
                                        index + 1,
                                        shadowedPersonalPreset.name,
                                        shadowedPersonalPreset.id,
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                )
                                TextButton(
                                    onClick = { onFixShadowedPreset(shadowedPersonalPreset) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                ) {
                                    Text(stringResource(R.string.wf_shadowed_mdm_fix_btn))
                                }
                            }
                        }
                    }

                    OutlinedTextField(
                        value = step.label ?: "",
                        onValueChange = { onUpdate(step.copy(label = it.take(PresetValidator.MAX_NAME_LENGTH))) },
                        label = { Text(stringResource(R.string.wf_step_label_hint)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = step.extraArgs ?: "",
                        onValueChange = { onUpdate(step.copy(extraArgs = it.take(PresetValidator.MAX_WORKFLOW_ARGS_LENGTH))) },
                        label = { Text(stringResource(R.string.wf_step_args_hint)) },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                is WorkflowStep.Sleep -> {
                    var secText by rememberSaveable(index, step.seconds) { mutableStateOf(step.seconds.toString()) }
                    OutlinedTextField(
                        value = secText,
                        onValueChange = { raw ->
                            if (raw.all { it.isDigit() } && raw.length <= 4) {
                                secText = raw
                                raw.toIntOrNull()?.let { parsed ->
                                    onUpdate(step.copy(seconds = parsed))
                                }
                            }
                        },
                        label = { Text(stringResource(R.string.wf_step_sleep_seconds_label)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = step.label ?: "",
                        onValueChange = { onUpdate(step.copy(label = it.take(PresetValidator.MAX_NAME_LENGTH))) },
                        label = { Text(stringResource(R.string.wf_step_label_hint)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                is WorkflowStep.Comment -> {
                    OutlinedTextField(
                        value = step.text,
                        onValueChange = { onUpdate(step.copy(text = it.take(PresetValidator.MAX_COMMENT_LENGTH))) },
                        label = { Text(stringResource(R.string.wf_step_comment_text_label)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
internal fun BulkJsonExportDialog(
    workflowName: String,
    json: String,
    onDismiss: () -> Unit,
    onSaveToFile: () -> Unit,
    onCopyJson: () -> Unit,
    onShareJson: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.wf_export_bulk_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = workflowName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = json,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 8,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(8.dp),
                    )
                }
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
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_btn_close))
            }
        },
    )
}
