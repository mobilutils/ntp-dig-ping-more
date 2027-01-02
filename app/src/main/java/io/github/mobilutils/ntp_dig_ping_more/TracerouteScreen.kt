package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.ui.components.ToolHistoryCard
import io.github.mobilutils.ntp_dig_ping_more.ui.components.verticalScrollbar
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.AppTheme

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.mobilutils.ntp_dig_ping_more.presets.HistoryRowPresetStarButton
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetSelectorBar
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetStarActionButton
import io.github.mobilutils.ntp_dig_ping_more.presets.ToolPresetModalsHost
import io.github.mobilutils.ntp_dig_ping_more.presets.TraceroutePresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.rememberToolPresetModalState

// ─────────────────────────────────────────────────────────────────────────────
// Traceroute screen
// ─────────────────────────────────────────────────────────────────────────────

@Composable
fun TracerouteScreen(
    vm: TracerouteViewModel = viewModel(
        factory = TracerouteViewModel.factory(LocalContext.current),
    ),
    initialTarget: String? = null,
    autoRun: Boolean = false,
    navEntryId: String? = null,
) {
    ConsumeNavLaunchArgsOnce(
        navEntryId = navEntryId,
        hasLaunchPayload = !initialTarget.isNullOrBlank() || autoRun,
    ) {
        vm.applyNavigationTarget(initialTarget, autoRun)
    }

    val uiState by vm.uiState.collectAsState()
    val presetState by vm.presetUiState.collectAsState()
    val presetModalState = rememberToolPresetModalState()
    val focusManager = LocalFocusManager.current

    ObserveSnackbarEvents(vm.snackbarEvents)

    // Scroll state for the output area – auto-scroll to the bottom on new lines
    val outputScrollState = rememberScrollState()
    val rootScrollState = rememberScrollState()
    LaunchedEffect(uiState.outputLines.size) {
        outputScrollState.animateScrollTo(outputScrollState.maxValue)
    }

    val isMaxHopsInvalid = uiState.isMaxHopsInvalid
    val canRunOrSave = uiState.host.isNotBlank() && !isMaxHopsInvalid
    val fontScale = LocalDensity.current.fontScale

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        // Switch to a scrollable root with a bounded terminal viewport when vertical space is tight
        // (landscape phones, compact split-screen) or when large font scale would crush the terminal.
        val isConstrained = maxHeight < 480.dp || fontScale >= 1.3f || (maxHeight < 640.dp && uiState.history.size >= 3)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(if (isConstrained) Modifier.verticalScroll(rootScrollState) else Modifier)
                .padding(horizontal = 16.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
        PresetSelectorBar(
            presetState = presetState,
            enabled = !uiState.isRunning,
            onChipClick = { preset -> presetModalState.onChipClick(preset, presetState, vm.presetController) },
            onOpenPicker = { presetModalState.showPickerSheet = true },
            onDismissRemovedMdmNotice = { vm.presetController.dismissRemovedMdmNotice() },
        )

        // ── Hostname & Max Hops row ───────────────────────────────────
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top,
            ) {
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
                    modifier = Modifier.weight(1f),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Next,
                    ),
                    enabled = !uiState.isRunning,
                )
                OutlinedTextField(
                    value = uiState.maxHopsInput,
                    onValueChange = vm::onMaxHopsChange,
                    label = { Text(stringResource(R.string.traceroute_label_max_hops)) },
                    placeholder = { Text(stringResource(R.string.traceroute_placeholder_max_hops)) },
                    singleLine = true,
                    isError = isMaxHopsInvalid,
                    modifier = Modifier.width(104.dp),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Go,
                    ),
                    keyboardActions = KeyboardActions(
                        onGo = {
                            focusManager.clearFocus()
                            if (uiState.isRunning) vm.stopTraceroute() else vm.startTraceroute()
                        },
                    ),
                    enabled = !uiState.isRunning,
                )
            }
            if (isMaxHopsInvalid) {
                Text(
                    text = stringResource(R.string.traceroute_error_invalid_max_hops),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }

        // ── Traceroute / Stop + Save Preset row ───────────────────────
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = {
                    focusManager.clearFocus()
                    if (uiState.isRunning) vm.stopTraceroute() else vm.startTraceroute()
                },
                enabled = uiState.isRunning || canRunOrSave,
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
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.common_btn_stop), fontWeight = FontWeight.Medium)
                } else {
                    Icon(
                        imageVector = Icons.Filled.Route,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.traceroute_btn_start), fontWeight = FontWeight.Medium)
                }
            }
            PresetStarActionButton(
                presetState = presetState,
                enabled = !uiState.isRunning && (presetState.selectedPreset != null || canRunOrSave),
                onClick = {
                    presetModalState.onStarButtonClick(
                        presetState = presetState,
                        canSaveCurrentForm = canRunOrSave,
                    )
                },
            )
        }

        // ── Output terminal card (weight(1f) in portrait, bounded height when constrained)
        val terminalModifier = if (isConstrained) {
            Modifier
                .fillMaxWidth()
                .heightIn(min = 200.dp, max = 320.dp)
        } else {
            Modifier.weight(1f)
        }
        val terminalContentModifier = if (isConstrained) {
            Modifier
                .fillMaxWidth()
                .heightIn(min = 200.dp, max = 320.dp)
        } else {
            Modifier.fillMaxSize()
        }
        AnimatedVisibility(
            visible = uiState.outputLines.isNotEmpty() || uiState.errorMessage != null || uiState.dnsTraceLine != null,
            modifier = terminalModifier,
            enter = fadeIn(tween(300)),
            exit  = fadeOut(tween(200)),
        ) {
            Card(
                modifier = terminalContentModifier,
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
            ) {
                Box(
                    modifier = terminalContentModifier
                        .background(
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f),
                            shape = RoundedCornerShape(12.dp),
                        ),
                ) {
                    val headerResolved = uiState.headerLine?.resolve()
                    val errorResolved = uiState.errorMessage?.resolve()
                    val dnsTraceResolved = uiState.dnsTraceLine?.resolve()
                    val timeoutResolved = uiState.timeoutMessage?.resolve()
                    val copyText = buildString {
                        headerResolved?.let { appendLine(it) }
                        if (errorResolved != null) {
                            append(errorResolved)
                        } else {
                            dnsTraceResolved?.let { appendLine(it) }
                            uiState.outputLines.forEach { appendLine(it) }
                        }
                        timeoutResolved?.let { appendLine(it) }
                    }.trimEnd()

                    SelectionContainer {
                    Column(
                        modifier = terminalContentModifier
                            .padding(end = 10.dp)
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                            .verticalScroll(outputScrollState)
                            .verticalScrollbar(outputScrollState),
                    ) {
                        // Render the localised header line first (with optional IPv6/IPv4 badge)
                        if (uiState.headerLine != null || uiState.isIpv6 || uiState.isForcedIpv4) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                uiState.headerLine?.let { header ->
                                    Text(
                                        text = header.resolve(),
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 12.sp,
                                            lineHeight = 18.sp,
                                        ),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f),
                                    )
                                } ?: Spacer(Modifier.weight(1f))
                                if (uiState.isIpv6) {
                                    Spacer(Modifier.width(8.dp))
                                    Ipv6Badge(contentDescriptionText = stringResource(R.string.cd_ipv6_used))
                                } else if (uiState.isForcedIpv4) {
                                    Spacer(Modifier.width(8.dp))
                                    Ipv4Badge(contentDescriptionText = stringResource(R.string.cd_ipv4_used))
                                }
                                CopyResultIconButton(textToCopy = { copyText })
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                            ) {
                                CopyResultIconButton(textToCopy = { copyText })
                            }
                        }
                        if (uiState.errorMessage != null) {
                            Text(
                                text = uiState.errorMessage!!.resolve(),
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    lineHeight = 18.sp,
                                ),
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.error,
                            )
                        } else {
                            uiState.dnsTraceLine?.let { trace ->
                                Text(
                                    text = trace.resolve(),
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp,
                                        lineHeight = 18.sp,
                                    ),
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            uiState.outputLines.forEach { line ->
                                Text(
                                    text = line,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp,
                                        lineHeight = 18.sp,
                                    ),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        // Render the localised timeout marker (if a timeout occurred)
                        uiState.timeoutMessage?.let { uiText ->
                            Text(
                                text = uiText.resolve(),
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    lineHeight = 18.sp,
                                ),
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                        }
                    }
                    }
                }
            }
        }

        // ── Traceroute History ────────────────────────────────────────
        AnimatedVisibility(
            visible = uiState.history.isNotEmpty(),
            enter = fadeIn(tween(400)),
            exit  = fadeOut(tween(200)),
        ) {
            TracerouteHistorySection(
                entries = uiState.history,
                isEntryMatchedByPreset = { entry ->
                    presetState.matchesPreset(
                        TraceroutePresetConfig(
                            target = entry.host,
                            maxHops = entry.maxHops.takeIf { it != TraceroutePresetConfig.DEFAULT_MAX_HOPS },
                        )
                    )
                },
                onEntryClick = { entry ->
                    focusManager.clearFocus()
                    vm.selectHistoryEntry(entry)
                },
                onSavePresetClick = { entry ->
                    presetModalState.openHistorySaveDialog(
                        config = TraceroutePresetConfig(
                            target = entry.host,
                            maxHops = entry.maxHops.takeIf { it != TraceroutePresetConfig.DEFAULT_MAX_HOPS },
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
    }

    ToolPresetModalsHost(
        controller = vm.presetController,
        presetState = presetState,
        currentConfig = vm::currentPresetConfiguration,
        canSaveCurrentForm = canRunOrSave,
        modalState = presetModalState,
    )
}

// ─────────────────────────────────────────────────────────────────────────────
// History section composables
// ─────────────────────────────────────────────────────────────────────────────

@Composable
internal fun TracerouteHistorySection(
    entries: List<TracerouteHistoryEntry>,
    isEntryMatchedByPreset: (TracerouteHistoryEntry) -> Boolean,
    onEntryClick: (TracerouteHistoryEntry) -> Unit,
    onSavePresetClick: (TracerouteHistoryEntry) -> Unit,
    onClearHistory: () -> Unit,
) {
    ToolHistoryCard(
        title = stringResource(R.string.traceroute_history_title),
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
            val hostDisplay = if (entry.maxHops != TraceroutePresetConfig.DEFAULT_MAX_HOPS) {
                "${entry.host} (-m ${entry.maxHops})"
            } else {
                entry.host
            }
            Text(
                text = hostDisplay,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary,
            )
        },
        trailingContent = { entry ->
            HistoryContextBadges(isIpv6 = entry.isIpv6, isForcedIpv4 = entry.forceIpv4)
            val (statusIcon, statusTint, statusCd) = when (entry.status) {
                TracerouteStatus.ALL_SUCCESS -> Triple(
                    Icons.Filled.CheckCircle,
                    AppTheme.semanticColors.success,
                    stringResource(R.string.traceroute_status_all_success),
                )
                TracerouteStatus.PARTIAL -> Triple(
                    Icons.Filled.Warning,
                    AppTheme.semanticColors.warning,
                    stringResource(R.string.traceroute_status_partial),
                )
                TracerouteStatus.ALL_FAILED -> Triple(
                    Icons.Filled.Error,
                    MaterialTheme.colorScheme.error,
                    stringResource(R.string.traceroute_status_all_failed),
                )
            }
            Icon(
                imageVector = statusIcon,
                contentDescription = statusCd,
                tint = statusTint,
                modifier = Modifier.size(18.dp),
            )
            HistoryRowPresetStarButton(
                isSavedAsPreset = isEntryMatchedByPreset(entry),
                onClick = { onSavePresetClick(entry) },
            )
        },
    )
}
