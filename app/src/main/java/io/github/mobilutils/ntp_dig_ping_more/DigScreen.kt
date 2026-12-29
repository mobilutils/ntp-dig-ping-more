package io.github.mobilutils.ntp_dig_ping_more

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.mobilutils.ntp_dig_ping_more.presets.DigPresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.HistoryRowPresetStarButton
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetSelectorBar
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetStarActionButton
import io.github.mobilutils.ntp_dig_ping_more.presets.ToolPresetModalsHost
import io.github.mobilutils.ntp_dig_ping_more.presets.rememberToolPresetModalState

// ─────────────────────────────────────────────────────────────────────────────
// DIG screen
// ─────────────────────────────────────────────────────────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DigScreen(
    viewModel: DigViewModel = viewModel(
        factory = DigViewModel.factory(LocalContext.current),
    ),
) {
    val uiState by viewModel.uiState.collectAsState()
    val presetState by viewModel.presetUiState.collectAsState()
    val presetModalState = rememberToolPresetModalState()
    val focusManager = LocalFocusManager.current

    ObserveSnackbarEvents(viewModel.snackbarEvents)
    ObserveSnackbarEvents(viewModel.anyTipEvents, durationMs = 3_000L)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 20.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // ── Usage hint ────────────────────────────────────────────────────────
        Text(
            text = stringResource(R.string.dig_hint_usage),
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        PresetSelectorBar(
            presetState = presetState,
            enabled = !uiState.isLoading,
            onChipClick = { preset -> presetModalState.onChipClick(preset, presetState, viewModel.presetController) },
            onOpenPicker = { presetModalState.showPickerSheet = true },
            onDismissRemovedMdmNotice = { viewModel.presetController.dismissRemovedMdmNotice() },
        )

        // ── DNS Server field ──────────────────────────────────────────────────
        val trimmedServer = uiState.dnsServer.trim()
        val globalDns = uiState.globalDnsServer.trim()
        val isOverridingGlobal = globalDns.isNotEmpty() && trimmedServer.isNotEmpty() && trimmedServer != globalDns
        val showResetAction = uiState.dnsServer.isNotEmpty() || globalDns.isNotEmpty()
        OutlinedTextField(
            value = uiState.dnsServer,
            onValueChange = viewModel::onDnsServerChange,
            label = { Text(stringResource(R.string.dig_label_dns_server)) },
            placeholder = {
                Text(
                    if (globalDns.isNotEmpty()) globalDns
                    else stringResource(R.string.dig_placeholder_dns_server)
                )
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            leadingIcon = {
                Icon(
                    imageVector = Icons.Filled.Dns,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
            },
            trailingIcon = if (showResetAction) {
                {
                    val useResetIcon = globalDns.isNotEmpty() && trimmedServer != globalDns
                    IconButton(onClick = viewModel::onResetDnsServer) {
                        Icon(
                            imageVector = if (useResetIcon) Icons.Filled.Refresh else Icons.Filled.Clear,
                            contentDescription = stringResource(R.string.dig_dns_server_cd_reset),
                        )
                    }
                }
            } else {
                null
            },
            supportingText = if (globalDns.isNotEmpty()) {
                {
                    Text(
                        text = when {
                            trimmedServer.isEmpty() -> stringResource(R.string.dig_dns_server_hint_default_fallback, globalDns)
                            isOverridingGlobal -> stringResource(R.string.dig_dns_server_hint_override_settings, globalDns)
                            else -> stringResource(R.string.dig_dns_server_hint_from_settings, globalDns)
                        },
                        color = if (isOverridingGlobal) {
                            MaterialTheme.colorScheme.tertiary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            } else {
                null
            },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Next,
            ),
        )

        // ── FQDN field ────────────────────────────────────────────────────────
        OutlinedTextField(
            value = uiState.fqdn,
            onValueChange = viewModel::onFqdnChange,
            label = { Text(stringResource(R.string.dig_label_fqdn)) },
            placeholder = { Text(stringResource(R.string.dig_placeholder_fqdn)) },
            supportingText = {
                Text(stringResource(R.string.dig_fqdn_helper))
            },
            singleLine = true,
            enabled = !uiState.isLoading,
            trailingIcon = {
                if (uiState.fqdn.isNotEmpty() && !uiState.isLoading) {
                    IconButton(onClick = { viewModel.onFqdnChange("") }) {
                        Icon(
                            imageVector = Icons.Filled.Clear,
                            contentDescription = stringResource(R.string.common_btn_clear),
                        )
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Go,
            ),
            keyboardActions = KeyboardActions(
                onGo = {
                    focusManager.clearFocus()
                    viewModel.runDigQuery()
                },
            ),
        )

        // ── Record type selector chips ────────────────────────────────────────
        var showRecordTypesHelp by remember { mutableStateOf(false) }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.dig_label_record_types),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                IconButton(
                    onClick = { showRecordTypesHelp = !showRecordTypesHelp },
                    modifier = Modifier.size(28.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Info,
                        contentDescription = stringResource(R.string.dig_cd_record_types_help),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            AnimatedVisibility(visible = showRecordTypesHelp) {
                Text(
                    text = stringResource(R.string.dig_record_types_help),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                DigRecordType.entries.forEach { recordType ->
                    val selected = recordType in uiState.selectedRecordTypes
                    FilterChip(
                        selected = selected,
                        enabled = !uiState.isLoading,
                        onClick = { viewModel.onRecordTypeToggle(recordType) },
                        label = {
                            Text(
                                text = recordType.displayName,
                                fontFamily = FontFamily.Monospace,
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                    )
                }
            }
        }

        // ── Run DIG + Save Preset row ─────────────────────────────────────────
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = {
                    focusManager.clearFocus()
                    if (uiState.isLoading) viewModel.cancelQuery() else viewModel.runDigQuery()
                },
                enabled = uiState.isLoading || uiState.fqdn.isNotBlank(),
                modifier = Modifier
                    .weight(1f)
                    .height(52.dp),
                shape = RoundedCornerShape(12.dp),
                colors = if (uiState.isLoading) {
                    ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                } else {
                    ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                },
            ) {
                if (uiState.isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onError,
                    )
                    Spacer(Modifier.width(8.dp))
                    Icon(
                        imageVector = Icons.Filled.Stop,
                        contentDescription = stringResource(R.string.common_cd_stop),
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.common_btn_stop), fontWeight = FontWeight.Medium)
                } else {
                    Text(stringResource(R.string.dig_btn_run), fontWeight = FontWeight.Medium)
                }
            }
            PresetStarActionButton(
                presetState = presetState,
                enabled = !uiState.isLoading && (presetState.selectedPreset != null || uiState.fqdn.isNotBlank()),
                onClick = {
                    presetModalState.onStarButtonClick(
                        presetState = presetState,
                        canSaveCurrentForm = uiState.fqdn.isNotBlank(),
                    )
                },
            )
        }

        // ── Result card ───────────────────────────────────────────────────────
        AnimatedVisibility(
            visible = uiState.result != null,
            enter = fadeIn(tween(300)) + slideInVertically(tween(300)) { it / 3 },
            exit  = fadeOut(tween(200)),
        ) {
            uiState.result?.let { DigResultCard(it) }
        }

        // ── Dig History ───────────────────────────────────────────────────────
        AnimatedVisibility(
            visible = uiState.history.isNotEmpty(),
            enter = fadeIn(tween(400)),
            exit = fadeOut(tween(200)),
        ) {
            DigHistorySection(
                entries = uiState.history,
                isEntryMatchedByPreset = { entry ->
                    presetState.matchesPreset(
                        DigPresetConfig(
                            server = entry.dnsServer,
                            fqdn = entry.fqdn,
                            recordTypes = entry.recordTypes,
                        )
                    )
                },
                onEntryClick = { entry ->
                    focusManager.clearFocus()
                    viewModel.selectHistoryEntry(entry)
                },
                onSavePresetClick = { entry ->
                    presetModalState.openHistorySaveDialog(
                        config = DigPresetConfig(
                            server = entry.dnsServer,
                            fqdn = entry.fqdn,
                            recordTypes = entry.recordTypes,
                        ),
                        isIpv6 = false,
                        hostOrTarget = entry.fqdn,
                    )
                },
                onClearHistory = viewModel::clearHistory,
            )
        }
    }

    ToolPresetModalsHost(
        controller = viewModel.presetController,
        presetState = presetState,
        currentConfig = viewModel::currentPresetConfiguration,
        canSaveCurrentForm = uiState.fqdn.isNotBlank(),
        modalState = presetModalState,
    )
}

// ─────────────────────────────────────────────────────────────────────────────
// History section composables
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun DigHistorySection(
    entries: List<DigHistoryEntry>,
    isEntryMatchedByPreset: (DigHistoryEntry) -> Boolean,
    onEntryClick: (DigHistoryEntry) -> Unit,
    onSavePresetClick: (DigHistoryEntry) -> Unit,
    onClearHistory: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            HistorySectionHeader(
                title = stringResource(R.string.dig_history_title),
                onClearClick = onClearHistory,
            )

            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.15f))

            entries.forEachIndexed { index, entry ->
                if (index > 0) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.10f))
                }
                DigHistoryRow(
                    entry = entry,
                    isSavedAsPreset = isEntryMatchedByPreset(entry),
                    onClick = { onEntryClick(entry) },
                    onSavePresetClick = { onSavePresetClick(entry) },
                )
            }
        }
    }
}

@Composable
private fun DigHistoryRow(
    entry: DigHistoryEntry,
    isSavedAsPreset: Boolean,
    onClick: () -> Unit,
    onSavePresetClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.timestamp,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // Show DNS server only when it was specified
            if (entry.dnsServer.isNotBlank()) {
                Text(
                    text = "@${entry.dnsServer}",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = entry.fqdn,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary,
            )
            Surface(
                shape = RoundedCornerShape(4.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f),
                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
                modifier = Modifier.padding(start = 16.dp, top = 2.dp),
            ) {
                Text(
                    text = DigRecordType.canonicalOrder(entry.recordTypes)
                        .joinToString(", ") { it.displayName },
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = when (entry.status) {
                DigStatus.SUCCESS -> "✅"
                DigStatus.FAILED  -> "❌"
            },
            style = MaterialTheme.typography.bodyMedium,
        )
        HistoryRowPresetStarButton(
            isSavedAsPreset = isSavedAsPreset,
            onClick = onSavePresetClick,
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Result card composable
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun DigResultCard(result: DigResult) {
    val cardColor = when (result) {
        is DigResult.Success -> MaterialTheme.colorScheme.secondaryContainer
        is DigResult.NoMatchingRecords -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.errorContainer
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = cardColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        val noMatchingMsg = if (result is DigResult.NoMatchingRecords) {
            stringResource(
                R.string.dig_no_matching_records_msg,
                result.queriedTypes.joinToString("/") { it.displayName },
                result.fqdn,
            )
        } else ""
        val noNetworkMsg = stringResource(R.string.common_msg_no_network)
        val errMsg = if (result is DigResult.Error) result.uiMessage?.resolve() ?: result.message else ""
        val copyText = when (result) {
            is DigResult.Success -> buildString {
                appendLine(";; SERVER: ${result.dnsServer}")
                appendLine(";; QUESTION SECTION:")
                result.questionSections.forEach { appendLine(it) }
                appendLine(";; ANSWER SECTION:")
                result.records.forEach { appendLine(it) }
            }.trimEnd()
            is DigResult.NoMatchingRecords -> ";; SERVER: ${result.dnsServer}\n$noMatchingMsg"
            is DigResult.NxDomain -> "\"${result.fqdn}\" could not be resolved (NXDOMAIN)."
            is DigResult.DnsServerError -> result.detail
            is DigResult.NoNetwork -> noNetworkMsg
            is DigResult.Error -> errMsg
        }
        SelectionContainer {
        Column(modifier = Modifier.padding(20.dp)) {

            // ── Status header ─────────────────────────────────────────────────
            DigStatusHeader(result = result, copyText = copyText)

            when (result) {
                is DigResult.Success -> {
                    Spacer(Modifier.height(16.dp))
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.2f)
                    )
                    Spacer(Modifier.height(14.dp))

                    // Resolver used
                    Text(
                        text = ";; SERVER: ${result.dnsServer}",
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Spacer(Modifier.height(12.dp))

                    // QUESTION SECTION
                    DnsSection(
                        header = ";; QUESTION SECTION:",
                        lines = result.questionSections,
                    )

                    Spacer(Modifier.height(12.dp))

                    // ANSWER SECTION
                    DnsSection(
                        header = ";; ANSWER SECTION:",
                        lines = result.records,
                    )
                }

                is DigResult.NoMatchingRecords -> {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = ";; SERVER: ${result.dnsServer}",
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                        ),
                        color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.8f),
                    )
                    Spacer(Modifier.height(8.dp))
                    val queriedList = result.queriedTypes.joinToString("/") { it.displayName }
                    Text(
                        text = stringResource(R.string.dig_no_matching_records_msg, queriedList, result.fqdn),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                }

                is DigResult.NxDomain -> {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "\"${result.fqdn}\" could not be resolved (NXDOMAIN). " +
                               "Check spelling or try a different resolver.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }

                is DigResult.DnsServerError -> {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = result.detail,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }

                is DigResult.NoNetwork -> {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.common_msg_no_network),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }

                is DigResult.Error -> {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = result.uiMessage?.resolve() ?: result.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
        }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// DNS section block  (header + monospace records on dark background)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun DnsSection(header: String, lines: List<String>) {
    Column {
        Text(
            text = header,
            style = MaterialTheme.typography.bodySmall.copy(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
            ),
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(8.dp),
                )
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                lines.forEach { line ->
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Status header row
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun DigStatusHeader(result: DigResult, copyText: String = "") {
    val (icon, labelResId, tint) = when (result) {
        is DigResult.Success -> Triple(Icons.Filled.CheckCircle, R.string.dig_status_resolved, MaterialTheme.colorScheme.secondary)
        is DigResult.NoMatchingRecords -> Triple(Icons.Filled.Info, R.string.dig_status_no_records, MaterialTheme.colorScheme.tertiary)
        is DigResult.NxDomain -> Triple(Icons.Filled.Error, R.string.dig_status_nxdomain, MaterialTheme.colorScheme.error)
        is DigResult.DnsServerError -> Triple(Icons.Filled.Error, R.string.dig_status_resolver_error, MaterialTheme.colorScheme.error)
        is DigResult.NoNetwork -> Triple(Icons.Filled.WifiOff, R.string.common_label_no_network, MaterialTheme.colorScheme.error)
        is DigResult.Error -> Triple(Icons.Filled.Error, R.string.common_label_error, MaterialTheme.colorScheme.error)
    }
    val label = stringResource(labelResId)

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(32.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.common_label_status),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
        }
        CopyResultIconButton(
            textToCopy = { copyText },
            tint = when (result) {
                is DigResult.Success -> MaterialTheme.colorScheme.onSecondaryContainer
                is DigResult.NoMatchingRecords -> MaterialTheme.colorScheme.onTertiaryContainer
                else -> MaterialTheme.colorScheme.onErrorContainer
            },
        )
    }
}
