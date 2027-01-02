package io.github.mobilutils.ntp_dig_ping_more

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.mobilutils.ntp_dig_ping_more.presets.HistoryRowPresetStarButton
import io.github.mobilutils.ntp_dig_ping_more.presets.NtpPresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetSelectorBar
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetStarActionButton
import io.github.mobilutils.ntp_dig_ping_more.presets.ToolPresetModalsHost
import io.github.mobilutils.ntp_dig_ping_more.presets.rememberToolPresetModalState
import io.github.mobilutils.ntp_dig_ping_more.ui.components.ToolHistoryCard

// ─────────────────────────────────────────────────────────────────────────────
// NTP Check screen
// ─────────────────────────────────────────────────────────────────────────────

@Composable
fun NtpCheckScreen(
    viewModel: SimpleNtpViewModel = viewModel(
        factory = SimpleNtpViewModel.factory(LocalContext.current),
    ),
    initialTarget: String? = null,
    autoRun: Boolean = false,
    navEntryId: String? = null,
) {
    ConsumeNavLaunchArgsOnce(
        navEntryId = navEntryId,
        hasLaunchPayload = !initialTarget.isNullOrBlank() || autoRun,
    ) {
        viewModel.applyNavigationTarget(initialTarget, autoRun)
    }

    val uiState by viewModel.uiState.collectAsState()
    val presetState by viewModel.presetUiState.collectAsState()
    val presetModalState = rememberToolPresetModalState()
    val focusManager = LocalFocusManager.current

    ObserveSnackbarEvents(viewModel.snackbarEvents)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 20.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        PresetSelectorBar(
            presetState = presetState,
            enabled = !uiState.isLoading,
            onChipClick = { preset -> presetModalState.onChipClick(preset, presetState, viewModel.presetController) },
            onOpenPicker = { presetModalState.showPickerSheet = true },
            onDismissRemovedMdmNotice = { viewModel.presetController.dismissRemovedMdmNotice() },
        )

        // ── Server Address + Port Row ─────────────────────────────────
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            OutlinedTextField(
                value = uiState.serverAddress,
                onValueChange = viewModel::onServerAddressChange,
                label = { Text(stringResource(R.string.ntp_label_server_address)) },
                placeholder = { Text(stringResource(R.string.ntp_placeholder_server)) },
                singleLine = true,
                enabled = !uiState.isLoading,
                trailingIcon = {
                    if (uiState.serverAddress.isNotEmpty() && !uiState.isLoading) {
                        IconButton(onClick = { viewModel.onServerAddressChange("") }) {
                            Icon(
                                imageVector = Icons.Filled.Clear,
                                contentDescription = stringResource(R.string.common_btn_clear),
                            )
                        }
                    }
                },
                modifier = Modifier.weight(1f),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Next,
                ),
                isError = uiState.result is NtpResult.Error ||
                    uiState.result is NtpResult.DnsFailure,
                supportingText = {
                    when (val r = uiState.result) {
                        is NtpResult.DnsFailure ->
                            Text(
                                text = r.detail ?: stringResource(
                                    when {
                                        r.noAaaaRecord -> R.string.error_no_aaaa_record
                                        r.noARecord -> R.string.error_no_a_record
                                        else -> R.string.ntp_error_dns_failure
                                    },
                                    r.host,
                                ),
                                color = MaterialTheme.colorScheme.error,
                            )
                        is NtpResult.Error ->
                            Text(r.uiMessage?.resolve() ?: r.message, color = MaterialTheme.colorScheme.error)
                        else -> {}
                    }
                },
            )
            OutlinedTextField(
                value = uiState.port,
                onValueChange = viewModel::onPortChange,
                label = { Text(stringResource(R.string.common_label_port)) },
                placeholder = { Text(stringResource(R.string.common_placeholder_port_123)) },
                singleLine = true,
                modifier = Modifier.width(90.dp),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Go,
                ),
                keyboardActions = KeyboardActions(
                    onGo = {
                        focusManager.clearFocus()
                        viewModel.checkReachability()
                    },
                ),
            )
        }

        // ── Check + Save Preset Row ───────────────────────────────────
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = {
                    focusManager.clearFocus()
                    if (uiState.isLoading) viewModel.cancelCheck() else viewModel.checkReachability()
                },
                enabled = uiState.isLoading || uiState.serverAddress.isNotBlank(),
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
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.common_btn_stop), fontWeight = FontWeight.Medium)
                } else {
                    Text(stringResource(R.string.ntp_btn_check), fontWeight = FontWeight.Medium)
                }
            }
            PresetStarActionButton(
                presetState = presetState,
                enabled = !uiState.isLoading && (presetState.selectedPreset != null || uiState.serverAddress.isNotBlank()),
                onClick = {
                    presetModalState.onStarButtonClick(
                        presetState = presetState,
                        canSaveCurrentForm = uiState.serverAddress.isNotBlank(),
                    )
                },
            )
        }

        // ── Results Card ─────────────────────────────────────────────
        AnimatedVisibility(
            visible = uiState.result != null,
            enter = fadeIn(tween(300)) + slideInVertically(tween(300)) { it / 3 },
            exit = fadeOut(tween(200)),
        ) {
            uiState.result?.let { result ->
                ResultCard(
                    result = result,
                    isIpv6 = uiState.resultIsIpv6,
                    isForcedIpv4 = uiState.resultIsForcedIpv4,
                )
            }
        }

        // ── Query History ─────────────────────────────────────────────
        AnimatedVisibility(
            visible = uiState.history.isNotEmpty(),
            enter = fadeIn(tween(400)),
            exit = fadeOut(tween(200)),
        ) {
            HistorySection(
                entries = uiState.history,
                isEntryMatchedByPreset = { entry ->
                    presetState.matchesPreset(NtpPresetConfig(server = entry.server, port = entry.port))
                },
                onEntryClick = { entry ->
                    focusManager.clearFocus()
                    viewModel.selectHistoryEntry(entry)
                },
                onSavePresetClick = { entry ->
                    presetModalState.openHistorySaveDialog(
                        config = NtpPresetConfig(server = entry.server, port = entry.port),
                        isIpv6 = entry.isIpv6,
                        hostOrTarget = entry.server,
                        isForcedIpv4 = entry.forceIpv4,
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
        canSaveCurrentForm = uiState.serverAddress.isNotBlank(),
        modalState = presetModalState,
    )
}

// ─────────────────────────────────────────────────────────────────────────────
// Result card
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun ResultCard(
    result: NtpResult,
    isIpv6: Boolean = false,
    isForcedIpv4: Boolean = false,
) {
    val isSuccess = result is NtpResult.Success
    val cardColor = if (isSuccess)
        MaterialTheme.colorScheme.secondaryContainer
    else
        MaterialTheme.colorScheme.errorContainer

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = cardColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        val statusText = when (result) {
            is NtpResult.Success -> buildString {
                appendLine("Status: Reachable")
                appendLine("Server time: ${result.serverTime}")
                appendLine("Clock offset: ${result.offsetMs} ms")
                appendLine("RTT: ${result.delayMs} ms")
                result.resolvedIp?.let { append("Resolved IP: $it") }
            }.trimEnd()
            is NtpResult.NoNetwork -> stringResource(R.string.common_msg_no_network)
            is NtpResult.Timeout -> stringResource(R.string.ntp_msg_timeout)
            is NtpResult.DnsFailure -> result.detail ?: stringResource(
                when {
                    result.noAaaaRecord -> R.string.error_no_aaaa_record
                    result.noARecord -> R.string.error_no_a_record
                    else -> R.string.ntp_error_dns_failure
                },
                result.host,
            )
            is NtpResult.Error -> result.uiMessage?.resolve() ?: result.message
        }
        SelectionContainer {
            Column(modifier = Modifier.padding(20.dp)) {
                StatusHeader(
                    result = result,
                    isIpv6 = isIpv6,
                    isForcedIpv4 = isForcedIpv4,
                    copyText = statusText,
                )

                if (result is NtpResult.Success) {
                    Spacer(Modifier.height(16.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.2f))
                    Spacer(Modifier.height(16.dp))

                    MetricRow(label = stringResource(R.string.ntp_result_label_server_time), value = result.serverTime)
                    Spacer(Modifier.height(10.dp))
                    MetricRow(label = stringResource(R.string.ntp_result_label_clock_offset), value = "${result.offsetMs} ms")
                    Spacer(Modifier.height(10.dp))
                    MetricRow(label = stringResource(R.string.ntp_result_label_rtt), value = "${result.delayMs} ms")
                    result.resolvedIp?.let { ip ->
                        Spacer(Modifier.height(10.dp))
                        MetricRow(label = stringResource(R.string.common_label_resolved_ip), value = ip)
                    }
                }

                if (result is NtpResult.NoNetwork) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.common_msg_no_network),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }

                if (result is NtpResult.Timeout) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.ntp_msg_timeout),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }

                if (result is NtpResult.DnsFailure) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = result.detail ?: stringResource(
                            when {
                                result.noAaaaRecord -> R.string.error_no_aaaa_record
                                result.noARecord -> R.string.error_no_a_record
                                else -> R.string.ntp_error_dns_failure
                            },
                            result.host,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }

                if (result is NtpResult.Error) {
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

@Composable
private fun StatusHeader(
    result: NtpResult,
    isIpv6: Boolean = false,
    isForcedIpv4: Boolean = false,
    copyText: String = "",
) {
    val (icon, labelResId, tint) = when (result) {
        is NtpResult.Success ->
            Triple(Icons.Filled.CheckCircle, R.string.ntp_status_reachable, MaterialTheme.colorScheme.secondary)
        is NtpResult.NoNetwork ->
            Triple(Icons.Filled.WifiOff, R.string.common_label_no_network, MaterialTheme.colorScheme.error)
        is NtpResult.Timeout ->
            Triple(Icons.Filled.Error, R.string.ntp_status_unreachable_timeout, MaterialTheme.colorScheme.error)
        is NtpResult.DnsFailure ->
            Triple(Icons.Filled.Error, R.string.ntp_status_unreachable_dns, MaterialTheme.colorScheme.error)
        is NtpResult.Error ->
            Triple(Icons.Filled.Error, R.string.common_label_error, MaterialTheme.colorScheme.error)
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
        if (isIpv6) {
            Ipv6Badge(contentDescriptionText = stringResource(R.string.cd_ipv6_used))
        } else if (isForcedIpv4) {
            Ipv4Badge(contentDescriptionText = stringResource(R.string.cd_ipv4_used))
        }
        CopyResultIconButton(
            textToCopy = { copyText },
            tint = if (result is NtpResult.Success) {
                MaterialTheme.colorScheme.onSecondaryContainer
            } else {
                MaterialTheme.colorScheme.onErrorContainer
            },
        )
    }
}

@Composable
private fun MetricRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1.5f),
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// History section
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun HistorySection(
    entries: List<NtpHistoryEntry>,
    isEntryMatchedByPreset: (NtpHistoryEntry) -> Boolean,
    onEntryClick: (NtpHistoryEntry) -> Unit,
    onSavePresetClick: (NtpHistoryEntry) -> Unit,
    onClearHistory: () -> Unit,
) {
    ToolHistoryCard(
        title = stringResource(R.string.ntp_history_title),
        entries = entries,
        onClearHistory = onClearHistory,
        onEntryClick = onEntryClick,
        leadingContent = { entry ->
            Text(
                text = entry.timestamp,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "ntp://${entry.server}:${entry.port}",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary,
            )
        },
        trailingContent = { entry ->
            HistoryContextBadges(isIpv6 = entry.isIpv6, isForcedIpv4 = entry.forceIpv4)
            Icon(
                imageVector = if (entry.success) Icons.Filled.CheckCircle else Icons.Filled.Error,
                contentDescription = if (entry.success) stringResource(R.string.common_cd_success) else stringResource(R.string.common_cd_failed),
                tint = if (entry.success)
                    MaterialTheme.colorScheme.secondary
                else
                    MaterialTheme.colorScheme.error,
                modifier = Modifier.size(20.dp),
            )
            HistoryRowPresetStarButton(
                isSavedAsPreset = isEntryMatchedByPreset(entry),
                onClick = { onSavePresetClick(entry) },
            )
        },
    )
}
