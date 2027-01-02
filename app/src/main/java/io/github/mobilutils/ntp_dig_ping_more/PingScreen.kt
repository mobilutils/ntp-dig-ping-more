package io.github.mobilutils.ntp_dig_ping_more

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import io.github.mobilutils.ntp_dig_ping_more.history.ToolId
import io.github.mobilutils.ntp_dig_ping_more.navigation.appScreenForToolId
import io.github.mobilutils.ntp_dig_ping_more.presets.HistoryRowPresetStarButton
import io.github.mobilutils.ntp_dig_ping_more.presets.PingPresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetSelectorBar
import io.github.mobilutils.ntp_dig_ping_more.presets.ToolPresetModalsHost
import io.github.mobilutils.ntp_dig_ping_more.presets.rememberToolPresetModalState
import io.github.mobilutils.ntp_dig_ping_more.ui.components.NextStepAction
import io.github.mobilutils.ntp_dig_ping_more.ui.components.NextStepChipsRow
import io.github.mobilutils.ntp_dig_ping_more.ui.components.RegisterTopBarActions
import io.github.mobilutils.ntp_dig_ping_more.ui.components.StickyRunBar
import io.github.mobilutils.ntp_dig_ping_more.ui.components.ToolHistoryBottomSheet
import io.github.mobilutils.ntp_dig_ping_more.ui.components.ToolHistoryCard
import io.github.mobilutils.ntp_dig_ping_more.ui.components.ToolScreenLayout
import io.github.mobilutils.ntp_dig_ping_more.ui.components.ToolTopBarActions
import io.github.mobilutils.ntp_dig_ping_more.ui.components.VerdictSummaryCard
import io.github.mobilutils.ntp_dig_ping_more.ui.components.VerdictTone
import io.github.mobilutils.ntp_dig_ping_more.ui.components.verticalScrollbar
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.AppTheme
import java.util.Locale

private const val PING_SUMMARY_ITEM_KEY = "ping_verdict_summary"

enum class PingResultViewMode {
    SUMMARY,
    RAW,
}

object PingScreenTestTags {
    const val HOST_INPUT = "ping_host_input"
    const val IDLE_PLACEHOLDER = "ping_idle_placeholder"
    const val VIEW_TOGGLE_SUMMARY = "ping_view_toggle_summary"
    const val VIEW_TOGGLE_RAW = "ping_view_toggle_raw"
    const val SUMMARY_DETAIL_CARD = "ping_summary_detail_card"
    const val RAW_OUTPUT_CARD = "ping_raw_output_card"
    const val TIMEOUT_BANNER = "ping_timeout_banner"
}

// ─────────────────────────────────────────────────────────────────────────────
// Ping screen (Wave 4.2 on ToolScreenLayout)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
fun PingScreen(
    vm: PingViewModel = viewModel(
        factory = PingViewModel.factory(LocalContext.current),
    ),
    initialTarget: String? = null,
    autoRun: Boolean = false,
    navEntryId: String? = null,
    onNavigateToTool: ((ToolId, String, Boolean) -> Unit)? = null,
    onOpenActivity: (() -> Unit)? = null,
    onOpenNetworkSettings: (() -> Unit)? = null,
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
    val context = LocalContext.current
    val navController = LocalAppNavController.current

    var showHistorySheet by rememberSaveable { mutableStateOf(false) }

    // Preserves Summary/Raw selection across rotation while resetting to Summary on each new run.
    var viewMode by rememberSaveable { mutableStateOf(PingResultViewMode.SUMMARY) }
    var lastAppliedRunId by rememberSaveable { mutableIntStateOf(uiState.lastRunId) }
    LaunchedEffect(uiState.lastRunId) {
        if (uiState.lastRunId != lastAppliedRunId) {
            lastAppliedRunId = uiState.lastRunId
            viewMode = PingResultViewMode.SUMMARY
        }
    }

    ObserveSnackbarEvents(vm.snackbarEvents)

    val effectiveNavigateToTool: (ToolId, String, Boolean) -> Unit = remember(onNavigateToTool, navController) {
        onNavigateToTool ?: { toolId, target, run ->
            val screen = appScreenForToolId(toolId)
            if (screen != null && navController != null) {
                navController.navigate(toolRoute(screen, target, run)) {
                    launchSingleTop = true
                }
            }
        }
    }
    val effectiveOpenActivity: () -> Unit = remember(onOpenActivity, navController) {
        onOpenActivity ?: {
            if (navController != null) {
                val popped = navController.popBackStack(AppScreen.Activity.route, inclusive = false)
                if (!popped) {
                    navController.navigate(AppScreen.Activity.route) {
                        popUpTo(navController.graph.findStartDestination().id) {
                            saveState = false
                        }
                        launchSingleTop = true
                    }
                }
            }
        }
    }
    val effectiveOpenNetworkSettings: () -> Unit = remember(onOpenNetworkSettings, navController) {
        onOpenNetworkSettings ?: {
            if (navController != null) {
                navController.navigate(settingsRoute(SettingsSection.NETWORK)) {
                    launchSingleTop = true
                }
            }
        }
    }

    RegisterTopBarActions(
        ToolTopBarActions(
            onHistoryClick = { showHistorySheet = true },
            historyCount = uiState.history.size,
            onSavePresetClick = {
                if (!uiState.isRunning) {
                    presetModalState.onStarButtonClick(
                        presetState = presetState,
                        canSaveCurrentForm = uiState.host.isNotBlank(),
                    )
                }
            },
            isSavedAsPreset = presetState.selectedPreset != null,
            isPresetModified = presetState.isModified,
        ),
    )

    val hasResults = uiState.isRunning ||
        uiState.outputLines.isNotEmpty() ||
        uiState.errorMessage != null ||
        uiState.timeoutMessage != null
    val displayHost = uiState.activeHost.ifBlank { uiState.host.trim() }
    val errorResolved = uiState.errorMessage?.resolve()
    val dnsTraceResolved = uiState.dnsTraceLine?.resolve()
    val timeoutResolved = uiState.timeoutMessage?.resolve()

    ToolScreenLayout(
        autoScrollTrigger = uiState.lastRunId.takeIf { it > 0 && hasResults },
        summaryItemKey = PING_SUMMARY_ITEM_KEY,
        stickyBottomBar = {
            StickyRunBar(
                idleLabel = stringResource(R.string.ping_btn_start),
                isRunning = uiState.isRunning,
                onRunClick = {
                    focusManager.clearFocus()
                    vm.startPing()
                },
                enabled = uiState.host.isNotBlank(),
                canStop = true,
                onStopClick = {
                    focusManager.clearFocus()
                    vm.stopPing()
                },
                stopLabel = stringResource(R.string.common_btn_stop),
                progressText = if (uiState.isRunning) {
                    stringResource(
                        R.string.ping_live_progress_caption,
                        uiState.stats.sent,
                        uiState.stats.lossPercent,
                    )
                } else {
                    null
                },
            )
        },
    ) {
        // 1. Preset selector bar
        if (presetState.presetsForFeature.isNotEmpty() || presetState.removedMdmPresetName != null) {
            item(key = "ping_presets") {
                PresetSelectorBar(
                    presetState = presetState,
                    enabled = !uiState.isRunning,
                    onChipClick = { preset ->
                        presetModalState.onChipClick(preset, presetState, vm.presetController)
                    },
                    onOpenPicker = { presetModalState.showPickerSheet = true },
                    onDismissRemovedMdmNotice = { vm.presetController.dismissRemovedMdmNotice() },
                )
            }
        }

        // 2. Hostname / IP input field
        item(key = "ping_host_field") {
            OutlinedTextField(
                value = uiState.host,
                onValueChange = vm::onHostChange,
                label = { Text(stringResource(R.string.common_label_hostname_ip)) },
                placeholder = { Text(stringResource(R.string.common_placeholder_eg_google)) },
                textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
                singleLine = true,
                enabled = !uiState.isRunning,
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
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(PingScreenTestTags.HOST_INPUT),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Go,
                ),
                keyboardActions = KeyboardActions(
                    onGo = {
                        focusManager.clearFocus()
                        if (uiState.isRunning) vm.stopPing() else vm.startPing()
                    },
                ),
            )
        }

        // 3. Idle placeholder
        if (!hasResults) {
            item(key = "ping_idle") {
                PingIdlePlaceholder()
            }
        } else {
            // 4a. Live & Final VerdictSummaryCard
            item(key = PING_SUMMARY_ITEM_KEY) {
                val stats = uiState.stats
                val tone = computePingVerdictTone(
                    isRunning = uiState.isRunning,
                    stats = stats,
                    hasError = errorResolved != null,
                )
                val baseHeadline = pingVerdictHeadline(
                    isRunning = uiState.isRunning,
                    stats = stats,
                    errorKind = uiState.errorKind,
                    hasError = errorResolved != null,
                    hasTimeout = timeoutResolved != null,
                )
                val headline = if (uiState.isRunning && errorResolved == null) {
                    stringResource(R.string.ping_verdict_live_suffix, baseHeadline)
                } else {
                    baseHeadline
                }
                val subtitle = buildString {
                    append(displayHost)
                    val resolved = uiState.resolvedIp
                    if (!resolved.isNullOrBlank() && resolved != displayHost) {
                        append(" → ")
                        append(resolved)
                    }
                }.takeIf { it.isNotBlank() }

                val rawCopyText = buildString {
                    if (errorResolved != null) {
                        append(errorResolved)
                    } else {
                        dnsTraceResolved?.let { appendLine(it) }
                        uiState.outputLines.forEach { appendLine(it) }
                    }
                    timeoutResolved?.let { appendLine(it) }
                }.trimEnd()
                val shareSubject = stringResource(R.string.ping_share_subject, displayHost)
                val shareTitle = stringResource(R.string.common_cd_share)

                val diagnosisText = when {
                    errorResolved != null -> errorResolved
                    timeoutResolved != null -> timeoutResolved
                    else -> null
                }
                val fixAction = pingFixAction(
                    errorKind = uiState.errorKind,
                    displayHost = displayHost,
                    hasTimeout = timeoutResolved != null,
                    isDnsFamilyMdmLocked = uiState.isDnsFamilyMdmLocked,
                    onNavigateToDig = {
                        focusManager.clearFocus()
                        effectiveNavigateToTool(ToolId.DIG, displayHost, true)
                    },
                    onSwitchToAutoAndRetry = {
                        focusManager.clearFocus()
                        vm.switchToAutoDnsAndRetry()
                    },
                    onOpenNetworkSettings = {
                        focusManager.clearFocus()
                        effectiveOpenNetworkSettings()
                    },
                )

                VerdictSummaryCard(
                    tone = tone,
                    headline = headline,
                    subtitle = subtitle,
                    copyText = if (rawCopyText.isNotEmpty()) ({ rawCopyText }) else null,
                    onShareClick = if (rawCopyText.isNotEmpty()) {
                        {
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, shareSubject)
                                putExtra(Intent.EXTRA_TEXT, rawCopyText)
                            }
                            runCatching {
                                context.startActivity(Intent.createChooser(sendIntent, shareTitle))
                            }
                        }
                    } else {
                        null
                    },
                    diagnosisText = diagnosisText,
                    fixLabel = fixAction?.first,
                    onFixClick = fixAction?.second,
                    content = if (errorResolved == null) {
                        {
                            PingVerdictMetricsGrid(
                                stats = stats,
                                resolvedIp = uiState.resolvedIp,
                                isIpv6 = uiState.isIpv6,
                                isForcedIpv4 = uiState.isForcedIpv4,
                                customDnsServer = uiState.customDnsServer,
                            )
                        }
                    } else {
                        null
                    },
                )
            }

            // 4b. Segmented Summary / Raw ping output toggle
            item(key = "ping_view_toggle") {
                PingViewModeToggle(
                    selectedMode = viewMode,
                    onSelectMode = { viewMode = it },
                )
            }

            // 4c. Summary breakdown card OR bounded auto-scrolling Raw ping output
            if (viewMode == PingResultViewMode.RAW) {
                item(key = "ping_raw_output") {
                    PingRawOutputCard(
                        outputLines = uiState.outputLines,
                        dnsTraceLine = dnsTraceResolved,
                        errorMessage = errorResolved,
                        timeoutMessage = timeoutResolved,
                        isRunning = uiState.isRunning,
                    )
                }
            } else {
                item(key = "ping_summary_detail") {
                    PingSummaryDetailCard(
                        stats = uiState.stats,
                        dnsTraceLine = dnsTraceResolved,
                        timeoutMessage = timeoutResolved,
                        errorMessage = errorResolved,
                    )
                }
            }

            // 4d. Next-step chips (NEVER includes "Ping resolved IP" inside Ping)
            val isIpTarget = displayHost.isNotBlank() && DnsResolutionHelper.parseLiteralAddress(displayHost) != null
            val isReachable = uiState.stats.received > 0
            val showNextSteps = displayHost.isNotBlank() && uiState.errorKind != PingErrorKind.INVALID_HOST
            if (showNextSteps) {
                item(key = "ping_next_steps") {
                    val traceLabel = stringResource(R.string.ping_next_traceroute)
                    val digLabel = stringResource(R.string.ping_next_dig)
                    val curlLabel = stringResource(R.string.ping_next_curl, displayHost)
                    val certLabel = stringResource(R.string.ping_next_https_cert)

                    val actions = remember(displayHost, isIpTarget, isReachable, traceLabel, digLabel, curlLabel, certLabel) {
                        buildList {
                            add(NextStepAction(ToolId.TRACEROUTE, traceLabel, displayHost))
                            if (!isIpTarget) {
                                add(NextStepAction(ToolId.DIG, digLabel, displayHost))
                            }
                            if (isReachable || !isIpTarget) {
                                add(NextStepAction(ToolId.CURL, curlLabel, "https://$displayHost"))
                            }
                            if (!isIpTarget) {
                                add(NextStepAction(ToolId.HTTPS_CERT, certLabel, displayHost))
                            }
                        }
                    }
                    NextStepChipsRow(
                        actions = actions,
                        onNavigateToTool = effectiveNavigateToTool,
                    )
                }
            }
        }
    }

    // ── History bottom sheet (hoisted to TopAppBar History icon) ─────────────
    if (showHistorySheet) {
        ToolHistoryBottomSheet(
            title = stringResource(R.string.ping_history_sheet_title),
            entries = uiState.history,
            onClearHistory = vm::clearHistory,
            onDismiss = { showHistorySheet = false },
            onEntryClick = { entry ->
                showHistorySheet = false
                focusManager.clearFocus()
                vm.selectHistoryEntry(entry)
            },
            onReplayClick = { entry ->
                showHistorySheet = false
                focusManager.clearFocus()
                vm.selectHistoryEntry(entry)
            },
            onSeeAllInActivity = effectiveOpenActivity,
            leadingContent = { entry ->
                PingHistoryRowLeading(entry = entry)
            },
            trailingContent = { entry ->
                PingHistoryRowTrailing(
                    entry = entry,
                    isSavedAsPreset = presetState.matchesPreset(PingPresetConfig(host = entry.host)),
                    onSavePresetClick = {
                        showHistorySheet = false
                        presetModalState.openHistorySaveDialog(
                            config = PingPresetConfig(host = entry.host),
                            isIpv6 = entry.isIpv6,
                            hostOrTarget = entry.host,
                            isForcedIpv4 = entry.forceIpv4,
                        )
                    },
                )
            },
        )
    }

    ToolPresetModalsHost(
        controller = vm.presetController,
        presetState = presetState,
        currentConfig = vm::currentPresetConfiguration,
        canSaveCurrentForm = uiState.host.isNotBlank(),
        modalState = presetModalState,
    )
}

// ─────────────────────────────────────────────────────────────────────────────
// Helpers & sub-composables
// ─────────────────────────────────────────────────────────────────────────────

private fun Float?.formatMs(): String =
    if (this == null) "—" else String.format(Locale.US, "%.1f ms", this)

private fun computePingVerdictTone(
    isRunning: Boolean,
    stats: PingStats,
    hasError: Boolean,
): VerdictTone = when {
    hasError -> VerdictTone.ERROR
    isRunning -> when {
        stats.received > 0 && stats.lossPercent == 0f -> VerdictTone.SUCCESS
        else -> VerdictTone.WARNING
    }
    stats.received > 0 && stats.lossPercent == 0f -> VerdictTone.SUCCESS
    stats.received > 0 -> VerdictTone.WARNING
    else -> VerdictTone.ERROR
}

@Composable
private fun pingVerdictHeadline(
    isRunning: Boolean,
    stats: PingStats,
    errorKind: PingErrorKind?,
    hasError: Boolean,
    hasTimeout: Boolean,
): String = when {
    hasError -> when (errorKind) {
        PingErrorKind.DNS_FAILURE -> stringResource(R.string.ping_verdict_dns_failure)
        PingErrorKind.NO_AAAA_RECORD -> stringResource(R.string.ping_verdict_no_aaaa)
        PingErrorKind.NO_A_RECORD -> stringResource(R.string.ping_verdict_no_a)
        PingErrorKind.NO_IPV6_NETWORK -> stringResource(R.string.ping_verdict_no_ipv6)
        PingErrorKind.NO_IPV4_NETWORK -> stringResource(R.string.ping_verdict_no_ipv4)
        PingErrorKind.INVALID_HOST -> stringResource(R.string.ping_verdict_invalid_host)
        else -> stringResource(R.string.ping_verdict_no_reply)
    }
    isRunning -> when {
        stats.received > 0 && stats.lossPercent == 0f -> stringResource(R.string.ping_verdict_reachable)
        stats.received > 0 -> stringResource(R.string.ping_verdict_partial)
        else -> stringResource(R.string.ping_verdict_waiting)
    }
    stats.received > 0 && stats.lossPercent == 0f -> stringResource(R.string.ping_verdict_reachable)
    stats.received > 0 -> stringResource(R.string.ping_verdict_partial)
    hasTimeout -> stringResource(R.string.ping_verdict_timed_out)
    else -> stringResource(R.string.ping_verdict_no_reply)
}

@Composable
private fun pingFixAction(
    errorKind: PingErrorKind?,
    displayHost: String,
    hasTimeout: Boolean,
    isDnsFamilyMdmLocked: Boolean,
    onNavigateToDig: () -> Unit,
    onSwitchToAutoAndRetry: () -> Unit,
    onOpenNetworkSettings: () -> Unit,
): Pair<String, () -> Unit>? = when {
    errorKind == PingErrorKind.DNS_FAILURE && displayHost.isNotBlank() ->
        stringResource(R.string.ping_fix_check_dig) to onNavigateToDig
    errorKind == PingErrorKind.NO_AAAA_RECORD || errorKind == PingErrorKind.NO_IPV6_NETWORK ->
        stringResource(R.string.ping_fix_switch_auto_ipv4) to
            if (isDnsFamilyMdmLocked) onOpenNetworkSettings else onSwitchToAutoAndRetry
    errorKind == PingErrorKind.NO_A_RECORD || errorKind == PingErrorKind.NO_IPV4_NETWORK ->
        stringResource(R.string.ping_fix_switch_auto) to
            if (isDnsFamilyMdmLocked) onOpenNetworkSettings else onSwitchToAutoAndRetry
    errorKind == PingErrorKind.TIMEOUT || hasTimeout ->
        stringResource(R.string.ping_fix_adjust_timeout) to onOpenNetworkSettings
    else -> null
}

@Composable
private fun PingIdlePlaceholder() {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(PingScreenTestTags.IDLE_PLACEHOLDER),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(R.string.ping_idle_placeholder_title),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(R.string.ping_idle_placeholder_tip),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun PingVerdictMetricsGrid(
    stats: PingStats,
    resolvedIp: String?,
    isIpv6: Boolean,
    isForcedIpv4: Boolean,
    customDnsServer: String?,
) {
    val lossText = if (stats.sent == 0) {
        "—"
    } else {
        String.format(Locale.US, "%.1f %%", stats.lossPercent)
    }
    val rttText = "${stats.minMs.formatMs()} · ${stats.avgMs.formatMs()} · ${stats.maxMs.formatMs()}"
    val familyLabel = when {
        isIpv6 -> stringResource(R.string.ping_family_ipv6)
        isForcedIpv4 -> stringResource(R.string.ping_family_ipv4)
        else -> stringResource(R.string.ping_family_auto)
    }
    val resolverLabel = if (!customDnsServer.isNullOrBlank()) {
        stringResource(R.string.ping_resolver_custom, customDnsServer)
    } else {
        stringResource(R.string.ping_resolver_system)
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PingMetricCell(
                label = stringResource(R.string.ping_metric_sent_received),
                value = "${stats.sent} / ${stats.received}",
                monospace = true,
                modifier = Modifier.weight(1f),
            )
            PingMetricCell(
                label = stringResource(R.string.ping_metric_loss),
                value = lossText,
                monospace = true,
                modifier = Modifier.weight(1f),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PingMetricCell(
                label = stringResource(R.string.ping_metric_rtt),
                value = rttText,
                monospace = true,
                modifier = Modifier.weight(1f),
            )
            PingMetricCell(
                label = stringResource(R.string.ping_metric_resolved_ip),
                value = resolvedIp ?: "—",
                monospace = true,
                modifier = Modifier.weight(1f),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.ping_metric_family),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (isIpv6) {
                        Ipv6Badge(contentDescriptionText = stringResource(R.string.cd_ipv6_used))
                    } else if (isForcedIpv4) {
                        Ipv4Badge(contentDescriptionText = stringResource(R.string.cd_ipv4_used))
                    }
                    Text(
                        text = familyLabel,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            PingMetricCell(
                label = stringResource(R.string.ping_metric_resolver),
                value = resolverLabel,
                monospace = false,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun PingMetricCell(
    label: String,
    value: String,
    monospace: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PingViewModeToggle(
    selectedMode: PingResultViewMode,
    onSelectMode: (PingResultViewMode) -> Unit,
) {
    val options = listOf(
        PingResultViewMode.SUMMARY to R.string.ping_view_summary,
        PingResultViewMode.RAW to R.string.ping_view_raw,
    )
    SingleChoiceSegmentedButtonRow(
        modifier = Modifier.fillMaxWidth(),
    ) {
        options.forEachIndexed { index, (mode, labelRes) ->
            val tag = if (mode == PingResultViewMode.SUMMARY) {
                PingScreenTestTags.VIEW_TOGGLE_SUMMARY
            } else {
                PingScreenTestTags.VIEW_TOGGLE_RAW
            }
            SegmentedButton(
                selected = selectedMode == mode,
                onClick = { onSelectMode(mode) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag(tag),
                label = {
                    Text(
                        text = stringResource(labelRes),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
            )
        }
    }
}

@Composable
private fun PingSummaryDetailCard(
    stats: PingStats,
    dnsTraceLine: String?,
    timeoutMessage: String?,
    errorMessage: String?,
) {
    val semanticColors = AppTheme.semanticColors
    val lossColor = when {
        stats.sent == 0 -> MaterialTheme.colorScheme.onSurfaceVariant
        stats.lossPercent == 0f -> semanticColors.success
        stats.lossPercent >= 100f -> MaterialTheme.colorScheme.error
        else -> semanticColors.warning
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(PingScreenTestTags.SUMMARY_DETAIL_CARD),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (errorMessage != null) {
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.error,
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.ping_detail_packets_title),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.ping_stats_sent, stats.sent),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = stringResource(R.string.ping_detail_received, stats.received),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = stringResource(R.string.ping_stats_lost, (stats.sent - stats.received).coerceAtLeast(0)),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = if (stats.sent == 0) {
                                stringResource(R.string.ping_stats_loss_dash)
                            } else {
                                stringResource(R.string.ping_stats_loss_percent, stats.lossPercent)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            color = lossColor,
                        )
                    }

                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(84.dp)
                            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                    )

                    Spacer(Modifier.width(12.dp))

                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.ping_detail_rtt_title),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.ping_stats_min, stats.minMs.formatMs()),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = stringResource(R.string.ping_stats_avg, stats.avgMs.formatMs()),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.ping_stats_max, stats.maxMs.formatMs()),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (!dnsTraceLine.isNullOrBlank()) {
                    Text(
                        text = dnsTraceLine,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            if (!timeoutMessage.isNullOrBlank()) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(PingScreenTestTags.TIMEOUT_BANNER),
                    shape = RoundedCornerShape(12.dp),
                    color = semanticColors.warningContainer,
                    contentColor = semanticColors.onWarningContainer,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Warning,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = timeoutMessage,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PingRawOutputCard(
    outputLines: List<String>,
    dnsTraceLine: String?,
    errorMessage: String?,
    timeoutMessage: String?,
    isRunning: Boolean,
) {
    val outputScrollState = rememberScrollState()
    LaunchedEffect(outputLines.size, isRunning) {
        if (isRunning && outputLines.isNotEmpty()) {
            outputScrollState.animateScrollTo(outputScrollState.maxValue)
        }
    }

    val copyText = buildString {
        if (errorMessage != null) {
            append(errorMessage)
        } else {
            dnsTraceLine?.let { appendLine(it) }
            outputLines.forEach { appendLine(it) }
        }
        timeoutMessage?.let { appendLine(it) }
    }.trimEnd()

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(PingScreenTestTags.RAW_OUTPUT_CARD),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 220.dp, max = 340.dp),
        ) {
            SelectionContainer {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 220.dp, max = 340.dp)
                        .padding(end = 48.dp)
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                        .verticalScroll(outputScrollState)
                        .verticalScrollbar(outputScrollState),
                ) {
                    if (errorMessage != null) {
                        Text(
                            text = errorMessage,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                            ),
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    } else {
                        dnsTraceLine?.let { trace ->
                            Text(
                                text = trace,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    lineHeight = 18.sp,
                                ),
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        outputLines.forEach { line ->
                            val lineColor = when {
                                line.contains("bytes from") -> AppTheme.semanticColors.success
                                line.startsWith("rtt ") || line.startsWith("round-trip ") ->
                                    MaterialTheme.colorScheme.primary
                                line.contains("Unreachable", ignoreCase = true) ||
                                    line.contains("100% packet loss", ignoreCase = true) ->
                                    MaterialTheme.colorScheme.error
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                            Text(
                                text = line,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    lineHeight = 18.sp,
                                ),
                                color = lineColor,
                            )
                        }
                    }
                    timeoutMessage?.let { msg ->
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                            ),
                            color = AppTheme.semanticColors.warning,
                        )
                    }
                }
            }
            if (copyText.isNotEmpty()) {
                CopyResultIconButton(
                    textToCopy = { copyText },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp),
                )
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Shared history row slots (used by ToolHistoryBottomSheet & AccessibleControlsUiTest)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun PingHistoryRowLeading(entry: PingHistoryEntry) {
    Text(
        text = entry.host,
        style = MaterialTheme.typography.bodyMedium,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.primary,
    )
    Text(
        text = stringResource(
            R.string.ping_history_summary_line,
            pingStatusLabel(entry.status),
            entry.timestamp,
        ),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun PingHistoryRowTrailing(
    entry: PingHistoryEntry,
    isSavedAsPreset: Boolean,
    onSavePresetClick: () -> Unit,
) {
    HistoryContextBadges(isIpv6 = entry.isIpv6, isForcedIpv4 = entry.forceIpv4)
    val (statusIcon, statusTint, statusCd) = when (entry.status) {
        PingStatus.ALL_SUCCESS -> Triple(
            Icons.Filled.CheckCircle,
            AppTheme.semanticColors.success,
            stringResource(R.string.ping_status_all_success),
        )
        PingStatus.PARTIAL -> Triple(
            Icons.Filled.Warning,
            AppTheme.semanticColors.warning,
            stringResource(R.string.ping_status_partial),
        )
        PingStatus.ALL_FAILED -> Triple(
            Icons.Filled.Error,
            MaterialTheme.colorScheme.error,
            stringResource(R.string.ping_status_all_failed),
        )
    }
    Icon(
        imageVector = statusIcon,
        contentDescription = statusCd,
        tint = statusTint,
        modifier = Modifier.size(18.dp),
    )
    HistoryRowPresetStarButton(
        isSavedAsPreset = isSavedAsPreset,
        onClick = onSavePresetClick,
    )
}

@Composable
private fun pingStatusLabel(status: PingStatus): String = when (status) {
    PingStatus.ALL_SUCCESS -> stringResource(R.string.ping_status_all_success)
    PingStatus.PARTIAL -> stringResource(R.string.ping_status_partial)
    PingStatus.ALL_FAILED -> stringResource(R.string.ping_status_all_failed)
}

@Composable
internal fun PingHistorySection(
    entries: List<PingHistoryEntry>,
    isEntryMatchedByPreset: (PingHistoryEntry) -> Boolean,
    onEntryClick: (PingHistoryEntry) -> Unit,
    onSavePresetClick: (PingHistoryEntry) -> Unit,
    onClearHistory: () -> Unit,
) {
    ToolHistoryCard(
        title = stringResource(R.string.ping_history_title),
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
                text = entry.host,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary,
            )
        },
        trailingContent = { entry ->
            PingHistoryRowTrailing(
                entry = entry,
                isSavedAsPreset = isEntryMatchedByPreset(entry),
                onSavePresetClick = { onSavePresetClick(entry) },
            )
        },
    )
}
