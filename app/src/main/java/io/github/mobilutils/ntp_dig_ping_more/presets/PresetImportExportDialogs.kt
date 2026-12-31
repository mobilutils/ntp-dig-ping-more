package io.github.mobilutils.ntp_dig_ping_more.presets

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.mobilutils.ntp_dig_ping_more.R
import io.github.mobilutils.ntp_dig_ping_more.ui.components.AccessibleSwitchRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

@Composable
internal fun PasteImportJsonDialog(
    onDismiss: () -> Unit,
    onValidate: (String) -> Unit,
) {
    var jsonText by rememberSaveable { mutableStateOf("") }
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
internal fun ImportPreviewDialog(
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
internal fun ExportPresetsDialog(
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
                    AccessibleSwitchRow(
                        checked = includeReferencedPresets,
                        onCheckedChange = onToggleIncludeReferencedPresets,
                        label = stringResource(R.string.env_export_include_referenced_label),
                        description = stringResource(
                            if (isWorkflowExport) {
                                R.string.wf_export_include_referenced_desc
                            } else {
                                R.string.env_export_include_referenced_desc
                            }
                        ),
                        labelStyle = MaterialTheme.typography.bodyMedium,
                        labelFontWeight = FontWeight.Medium,
                    )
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


internal suspend fun readBoundedTextFromUri(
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

internal fun copyTextToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText("Presets JSON", text))
}

internal fun exportFileName(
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

