package io.github.mobilutils.ntp_dig_ping_more

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import io.github.mobilutils.ntp_dig_ping_more.presets.HistoryRowPresetStarButton
import io.github.mobilutils.ntp_dig_ping_more.presets.PortScanPresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetSelectorBar
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetStarActionButton
import io.github.mobilutils.ntp_dig_ping_more.presets.ToolPresetModalsHost
import io.github.mobilutils.ntp_dig_ping_more.presets.rememberToolPresetModalState

@Composable
fun PortScannerScreen(
    vm: PortScannerViewModel = viewModel(
        factory = PortScannerViewModel.factory(LocalContext.current),
    ),
) {
    val uiState by vm.uiState.collectAsState()
    val presetState by vm.presetUiState.collectAsState()
    val presetModalState = rememberToolPresetModalState()
    val focusManager = LocalFocusManager.current

    ObserveSnackbarEvents(vm.snackbarEvents)

    val outputScrollState = rememberScrollState()

    // Auto-scroll to bottom only when new ports are discovered (not on every progress update)
    LaunchedEffect(uiState.discoveredPorts.size, uiState.isRunning) {
        if (uiState.discoveredPorts.isNotEmpty() && uiState.isRunning) {
            outputScrollState.animateScrollTo(outputScrollState.maxValue)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 20.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        PresetSelectorBar(
            presetState = presetState,
            enabled = !uiState.isRunning,
            onChipClick = { preset -> presetModalState.onChipClick(preset, presetState, vm.presetController) },
            onOpenPicker = { presetModalState.showPickerSheet = true },
            onDismissRemovedMdmNotice = { vm.presetController.dismissRemovedMdmNotice() },
        )

        OutlinedTextField(
            value = uiState.host,
            onValueChange = vm::onHostChange,
            label = { Text(stringResource(R.string.common_label_hostname_ip)) },
            placeholder = { Text(stringResource(R.string.common_placeholder_eg_google)) },
            singleLine = true,
            trailingIcon = {
                if (uiState.host.isNotEmpty() && !uiState.isRunning) {
                    IconButton(onClick = { vm.onHostChange("") }) {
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
                imeAction = ImeAction.Next,
            ),
            enabled = !uiState.isRunning,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { if (!uiState.isRunning) vm.onProtocolChange(PortScannerProtocol.TCP) }) {
                RadioButton(
                    selected = uiState.protocol == PortScannerProtocol.TCP,
                    onClick = { vm.onProtocolChange(PortScannerProtocol.TCP) },
                    enabled = !uiState.isRunning
                )
                Text(stringResource(R.string.port_scanner_label_protocol_tcp))
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { if (!uiState.isRunning) vm.onProtocolChange(PortScannerProtocol.UDP) }) {
                RadioButton(
                    selected = uiState.protocol == PortScannerProtocol.UDP,
                    onClick = { vm.onProtocolChange(PortScannerProtocol.UDP) },
                    enabled = !uiState.isRunning
                )
                Text(stringResource(R.string.port_scanner_label_protocol_udp))
            }
        }

        OutlinedTextField(
            value = uiState.portsSpec,
            onValueChange = vm::onPortsSpecChange,
            label = { Text(stringResource(R.string.port_scanner_label_ports)) },
            placeholder = { Text(stringResource(R.string.port_scanner_placeholder_ports)) },
            singleLine = true,
            isError = uiState.portsSpecError != null,
            supportingText = uiState.portsSpecError?.let { err ->
                {
                    Text(
                        text = err.resolve(),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            trailingIcon = {
                if (uiState.portsSpec.isNotEmpty() && !uiState.isRunning) {
                    IconButton(onClick = { vm.onPortsSpecChange("") }) {
                        Icon(
                            imageVector = Icons.Filled.Clear,
                            contentDescription = stringResource(R.string.common_btn_clear),
                        )
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Ascii,
                imeAction = ImeAction.Go,
            ),
            keyboardActions = KeyboardActions(
                onGo = {
                    focusManager.clearFocus()
                    if (uiState.isRunning) vm.stopScan() else vm.startScan()
                },
            ),
            enabled = !uiState.isRunning,
        )

        val canSaveForm = uiState.host.isNotBlank() &&
            uiState.portsSpec.isNotBlank() &&
            uiState.portsSpecError == null

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = {
                    focusManager.clearFocus()
                    if (uiState.isRunning) vm.stopScan() else vm.startScan()
                },
                enabled = uiState.isRunning || canSaveForm,
                modifier = Modifier
                    .weight(1f)
                    .height(52.dp),
                shape = RoundedCornerShape(12.dp),
                colors = if (uiState.isRunning)
                    ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                else
                    ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
            ) {
                if (uiState.isRunning) {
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
                    Icon(
                        imageVector = Icons.Filled.Search,
                        contentDescription = stringResource(R.string.port_scanner_cd_scan),
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.port_scanner_btn_scan), fontWeight = FontWeight.Medium)
                }
            }
            PresetStarActionButton(
                presetState = presetState,
                enabled = !uiState.isRunning && (presetState.selectedPreset != null || canSaveForm),
                onClick = {
                    presetModalState.onStarButtonClick(
                        presetState = presetState,
                        canSaveCurrentForm = canSaveForm,
                    )
                },
            )
        }

        if (uiState.isRunning || uiState.discoveredPorts.isNotEmpty() || uiState.isScanFinished) {
            if (uiState.isRunning) {
                LinearProgressIndicator(
                    progress = { uiState.progress },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp))
                )
            }
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
            ) {
                val errText = uiState.errorUiText?.resolve() ?: uiState.errorMessage
                val openHeader = stringResource(R.string.port_scanner_result_open_ports, uiState.discoveredPorts.size)
                val noOpenMsg = stringResource(R.string.port_scanner_msg_no_open_ports)
                val copyText = buildString {
                    appendLine(openHeader)
                    uiState.resolvedIp?.let { appendLine("IP: $it") }
                    when {
                        errText != null && uiState.isScanFinished -> append(errText)
                        uiState.discoveredPorts.isEmpty() && uiState.isScanFinished -> append(noOpenMsg)
                        else -> uiState.discoveredPorts.forEach { port ->
                            appendLine("$port/${uiState.protocol.name}")
                        }
                    }
                }.trimEnd()
                SelectionContainer {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = if (uiState.resolvedIp != null) 2.dp else 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = openHeader,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f),
                        )
                        if (uiState.isIpv6) {
                            Ipv6Badge(contentDescriptionText = stringResource(R.string.cd_ipv6_used))
                        } else if (uiState.isForcedIpv4) {
                            Ipv4Badge(contentDescriptionText = stringResource(R.string.cd_ipv4_used))
                        }
                        CopyResultIconButton(textToCopy = { copyText })
                    }
                    uiState.resolvedIp?.let { ip ->
                        Text(
                            text = "${stringResource(R.string.common_label_resolved_ip)}: $ip",
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f),
                                shape = RoundedCornerShape(8.dp),
                            )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(8.dp),
                        ) {
                            if ((uiState.errorUiText != null || uiState.errorMessage != null) && uiState.isScanFinished) {
                                Text(
                                    text = uiState.errorUiText?.resolve() ?: uiState.errorMessage!!,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.padding(4.dp)
                                )
                            } else if (uiState.discoveredPorts.isEmpty() && uiState.isScanFinished) {
                                Text(
                                    text = stringResource(R.string.port_scanner_msg_no_open_ports),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.padding(4.dp)
                                )
                            }
                            uiState.discoveredPorts.forEach { port ->
                                Text(
                                    text = stringResource(R.string.port_scanner_result_open_port_format, port, uiState.protocol.name),
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 14.sp,
                                    ),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(2.dp)
                                )
                            }
                        }
                    }
                }
                }
            }
        }

        AnimatedVisibility(
            visible = uiState.history.isNotEmpty(),
            enter = fadeIn(tween(400)),
            exit = fadeOut(tween(200)),
        ) {
            PortScannerHistorySection(
                entries = uiState.history,
                isEntryMatchedByPreset = { entry ->
                    presetState.matchesPreset(
                        PortScanPresetConfig(
                            host = entry.host,
                            ports = entry.portsSpec,
                            protocol = entry.protocol,
                        )
                    )
                },
                onEntryClick = { entry ->
                    focusManager.clearFocus()
                    vm.selectHistoryEntry(entry)
                },
                onSavePresetClick = { entry ->
                    presetModalState.openHistorySaveDialog(
                        config = PortScanPresetConfig(
                            host = entry.host,
                            ports = entry.portsSpec,
                            protocol = entry.protocol,
                        ),
                        isIpv6 = entry.isIpv6,
                        hostOrTarget = entry.host,
                        isForcedIpv4 = entry.forceIpv4,
                    )
                },
                onClearHistory = vm::clearHistory,
            )
        }
    }

    ToolPresetModalsHost(
        controller = vm.presetController,
        presetState = presetState,
        currentConfig = vm::currentPresetConfiguration,
        canSaveCurrentForm = uiState.host.isNotBlank() &&
            uiState.portsSpec.isNotBlank() &&
            uiState.portsSpecError == null,
        modalState = presetModalState,
    )
}

@Composable
private fun PortScannerHistorySection(
    entries: List<PortScannerHistoryEntry>,
    isEntryMatchedByPreset: (PortScannerHistoryEntry) -> Boolean,
    onEntryClick: (PortScannerHistoryEntry) -> Unit,
    onSavePresetClick: (PortScannerHistoryEntry) -> Unit,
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
                title = stringResource(R.string.port_scanner_history_title),
                onClearClick = onClearHistory,
            )

            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.15f))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(120.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                ) {
                    entries.forEachIndexed { index, entry ->
                        if (index > 0) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.10f))
                        }
                        PortScannerHistoryRow(
                            entry = entry,
                            isSavedAsPreset = isEntryMatchedByPreset(entry),
                            onClick = { onEntryClick(entry) },
                            onSavePresetClick = { onSavePresetClick(entry) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PortScannerHistoryRow(
    entry: PortScannerHistoryEntry,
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
                text = stringResource(R.string.port_scanner_history_timestamp_format, entry.timestamp, entry.protocol.name),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            Text(
                text = stringResource(R.string.port_scanner_history_ports_format, entry.host, entry.portsSpec),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary,
              )
          }
        Spacer(Modifier.width(8.dp))
        HistoryContextBadges(isIpv6 = entry.isIpv6, isForcedIpv4 = entry.forceIpv4)
        val badgeColor = if (entry.openPortsCount > 0)
            MaterialTheme.colorScheme.primary
        else
            MaterialTheme.colorScheme.error
        Surface(
            color = badgeColor,
            shape = RoundedCornerShape(12.dp),
          ) {
            Text(
                text = "${entry.openPortsCount}",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
              )
          }
        HistoryRowPresetStarButton(
            isSavedAsPreset = isSavedAsPreset,
            onClick = onSavePresetClick,
        )
      }
}

