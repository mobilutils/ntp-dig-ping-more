package io.github.mobilutils.ntp_dig_ping_more

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import io.github.mobilutils.ntp_dig_ping_more.history.ToolId
import io.github.mobilutils.ntp_dig_ping_more.navigation.appScreenForToolId
import io.github.mobilutils.ntp_dig_ping_more.presets.HistoryRowPresetStarButton
import io.github.mobilutils.ntp_dig_ping_more.presets.NtpPresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetSelectorBar
import io.github.mobilutils.ntp_dig_ping_more.presets.ToolPresetModalsHost
import io.github.mobilutils.ntp_dig_ping_more.presets.rememberToolPresetModalState
import io.github.mobilutils.ntp_dig_ping_more.ui.components.CommandPreviewCard
import io.github.mobilutils.ntp_dig_ping_more.ui.components.CopyableValueRow
import io.github.mobilutils.ntp_dig_ping_more.ui.components.NextStepAction
import io.github.mobilutils.ntp_dig_ping_more.ui.components.NextStepChipsRow
import io.github.mobilutils.ntp_dig_ping_more.ui.components.RegisterTopBarActions
import io.github.mobilutils.ntp_dig_ping_more.ui.components.StickyRunBar
import io.github.mobilutils.ntp_dig_ping_more.ui.components.ToolHistoryBottomSheet
import io.github.mobilutils.ntp_dig_ping_more.ui.components.ToolScreenLayout
import io.github.mobilutils.ntp_dig_ping_more.ui.components.ToolTopBarActions
import io.github.mobilutils.ntp_dig_ping_more.ui.components.VerdictSummaryCard
import io.github.mobilutils.ntp_dig_ping_more.ui.components.VerdictTone
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.AppTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong

private const val NTP_SUMMARY_ITEM_KEY = "ntp_verdict_summary"
private const val NTP_GAUGE_RANGE_MS = 500f

object NtpScreenTestTags {
    const val SERVER_INPUT = "ntp_server_input"
    const val PORT_CHIP = "ntp_port_chip"
    const val PORT_SHEET = "ntp_port_sheet"
    const val PORT_SHEET_INPUT = "ntp_port_sheet_input"
    const val PORT_SHEET_RESET = "ntp_port_sheet_reset"
    const val PORT_SHEET_APPLY = "ntp_port_sheet_apply"
    const val IDLE_PLACEHOLDER = "ntp_idle_placeholder"
    const val OFFSET_VALUE = "ntp_offset_value"
    const val SYNC_PILL = "ntp_sync_pill"
    const val OFFSET_SENTENCE = "ntp_offset_sentence"
    const val OFFSET_GAUGE = "ntp_offset_gauge"
    const val KERBEROS_BANNER = "ntp_kerberos_banner"
    const val STRATUM_WARNING_BANNER = "ntp_stratum_warning_banner"
    const val TAB_PACKET = "ntp_tab_packet"
    const val TAB_EXCHANGE = "ntp_tab_exchange"
    const val TAB_RAW = "ntp_tab_raw"
    const val PACKET_CARD = "ntp_packet_card"
    const val EXCHANGE_CARD = "ntp_exchange_card"
    const val RAW_CARD = "ntp_raw_card"
}

// ─────────────────────────────────────────────────────────────────────────────
// NTP Check screen (Wave 4.3 on ToolScreenLayout)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
fun NtpCheckScreen(
    viewModel: SimpleNtpViewModel = viewModel(
        factory = SimpleNtpViewModel.factory(LocalContext.current),
    ),
    initialTarget: String? = null,
    autoRun: Boolean = false,
    navEntryId: String? = null,
    onNavigateToTool: ((ToolId, String, Boolean) -> Unit)? = null,
    onOpenActivity: (() -> Unit)? = null,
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
    val context = LocalContext.current
    val navController = LocalAppNavController.current

    var showHistorySheet by rememberSaveable { mutableStateOf(false) }
    var showPortSheet by rememberSaveable { mutableStateOf(false) }

    // Preserves selected diagnostic tab across rotation while resetting to Packet on each new run.
    var selectedTab by rememberSaveable { mutableStateOf(NtpResultTab.PACKET) }
    var lastAppliedRunId by rememberSaveable { mutableIntStateOf(uiState.lastRunId) }
    LaunchedEffect(uiState.lastRunId) {
        if (uiState.lastRunId != lastAppliedRunId) {
            lastAppliedRunId = uiState.lastRunId
            selectedTab = NtpResultTab.PACKET
        }
    }

    ObserveSnackbarEvents(viewModel.snackbarEvents)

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

    val result = uiState.result
    val resultHost = uiState.resultHost.ifBlank { uiState.serverAddress.trim() }
    val resultDnsLabel = uiState.resultDnsServer.ifBlank { stringResource(R.string.ntp_resolver_system) }
    val resultFamilyLabel = familyLabel(uiState.resultAddressFamily)
    val executedCommand = remember(
        resultHost,
        uiState.resultPort,
        uiState.resultAddressFamily,
        uiState.resultDnsServer,
        uiState.resultTimeoutSec,
    ) {
        formatNtpCommand(
            host = resultHost,
            port = uiState.resultPort,
            family = uiState.resultAddressFamily,
            customDns = uiState.resultDnsServer.ifBlank { null },
            timeoutSec = uiState.resultTimeoutSec,
        )
    }
    val rawOutput = remember(result, executedCommand, resultHost, uiState.resultPort, uiState.resultTimeoutSec, resultDnsLabel) {
        if (result == null) {
            ""
        } else {
            buildNtpRawOutput(
                command = executedCommand,
                host = resultHost,
                port = uiState.resultPort,
                timeoutSec = uiState.resultTimeoutSec,
                dnsLabel = resultDnsLabel,
                result = result,
            )
        }
    }
    val shareOutput: () -> Unit = {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.ntp_share_subject, resultHost))
            putExtra(Intent.EXTRA_TEXT, rawOutput)
        }
        context.startActivity(Intent.createChooser(shareIntent, context.getString(R.string.common_cd_share)))
    }

    RegisterTopBarActions(
        ToolTopBarActions(
            onHistoryClick = { showHistorySheet = true },
            historyCount = uiState.history.size,
            onSavePresetClick = {
                if (!uiState.isLoading) {
                    presetModalState.onStarButtonClick(
                        presetState = presetState,
                        canSaveCurrentForm = uiState.serverAddress.isNotBlank(),
                    )
                }
            },
            isSavedAsPreset = presetState.selectedPreset != null,
            isPresetModified = presetState.isModified,
            onShareClick = if (result != null) shareOutput else null,
        ),
    )

    ToolScreenLayout(
        autoScrollTrigger = uiState.lastRunId.takeIf { it > 0 && result != null },
        summaryItemKey = NTP_SUMMARY_ITEM_KEY,
        stickyBottomBar = {
            StickyRunBar(
                idleLabel = stringResource(R.string.ntp_btn_check),
                isRunning = uiState.isLoading,
                onRunClick = {
                    focusManager.clearFocus()
                    viewModel.checkReachability()
                },
                enabled = uiState.serverAddress.isNotBlank(),
                canStop = true,
                onStopClick = {
                    focusManager.clearFocus()
                    viewModel.cancelCheck()
                },
                stopLabel = stringResource(R.string.common_btn_stop),
                progressText = if (uiState.isLoading) {
                    stringResource(
                        R.string.ntp_running_status,
                        uiState.resultHost.ifBlank { uiState.serverAddress.trim() },
                        uiState.effectivePort,
                    )
                } else {
                    null
                },
            )
        },
    ) {
        // 1. Preset selector bar
        if (presetState.presetsForFeature.isNotEmpty() || presetState.removedMdmPresetName != null) {
            item(key = "ntp_presets") {
                PresetSelectorBar(
                    presetState = presetState,
                    enabled = !uiState.isLoading,
                    onChipClick = { preset ->
                        presetModalState.onChipClick(preset, presetState, viewModel.presetController)
                    },
                    onOpenPicker = { presetModalState.showPickerSheet = true },
                    onDismissRemovedMdmNotice = { viewModel.presetController.dismissRemovedMdmNotice() },
                )
            }
        }

        // 2. Unified server + tappable :port chip
        item(key = "ntp_target_input") {
            NtpTargetInputSection(
                serverAddress = uiState.serverAddress,
                effectivePort = uiState.effectivePort,
                isLoading = uiState.isLoading,
                result = result,
                onServerChange = viewModel::onServerAddressChange,
                onOpenPortEditor = { showPortSheet = true },
                onSubmit = {
                    focusManager.clearFocus()
                    viewModel.checkReachability()
                },
            )
        }

        // 3. Live Bulk-compatible command preview
        item(key = "ntp_command_preview") {
            CommandPreviewCard(
                command = uiState.pseudoCommand,
                hasMaskedSecrets = false,
                label = stringResource(R.string.ntp_command_preview_label),
            )
        }

        // 4. Idle / Running / Verdict + diagnostic tabs + Next steps
        when {
            uiState.isLoading -> {
                item(key = "ntp_running_card") {
                    NtpRunningCard(
                        host = uiState.resultHost.ifBlank { uiState.serverAddress.trim() },
                        port = uiState.effectivePort,
                    )
                }
            }
            result == null -> {
                item(key = "ntp_idle_card") {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag(NtpScreenTestTags.IDLE_PLACEHOLDER),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(
                            width = 1.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                        ),
                    ) {
                        Text(
                            text = stringResource(R.string.ntp_idle_placeholder),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(20.dp),
                        )
                    }
                }
            }
            result is NtpResult.Success -> {
                item(key = NTP_SUMMARY_ITEM_KEY) {
                    NtpSuccessVerdictCard(
                        result = result,
                        host = resultHost,
                        port = uiState.resultPort,
                        timeoutSec = uiState.resultTimeoutSec,
                        dnsLabel = resultDnsLabel,
                        familyLabel = resultFamilyLabel,
                        isIpv6 = uiState.resultIsIpv6,
                        isForcedIpv4 = uiState.resultIsForcedIpv4,
                        rawOutput = rawOutput,
                        onShareClick = shareOutput,
                    )
                }
                item(key = "ntp_result_tabs") {
                    NtpResultTabsCard(
                        selectedTab = selectedTab,
                        onSelectTab = { selectedTab = it },
                        result = result,
                        rawOutput = rawOutput,
                        onShareClick = shareOutput,
                    )
                }
                item(key = "ntp_next_steps") {
                    val pingTarget = result.resolvedIp?.takeIf { it.isNotBlank() } ?: resultHost
                    NextStepChipsRow(
                        actions = listOf(
                            NextStepAction(
                                tool = ToolId.GOOGLE_TIME_SYNC,
                                label = stringResource(R.string.ntp_next_google_time_sync),
                                target = "",
                            ),
                            NextStepAction(
                                tool = ToolId.DIG,
                                label = stringResource(R.string.ntp_next_dig, resultHost),
                                target = resultHost,
                            ),
                            NextStepAction(
                                tool = ToolId.PING,
                                label = stringResource(R.string.ntp_next_ping, pingTarget),
                                target = pingTarget,
                            ),
                            NextStepAction(
                                tool = ToolId.TRACEROUTE,
                                label = stringResource(R.string.ntp_next_traceroute),
                                target = resultHost,
                            ),
                        ),
                        onNavigateToTool = effectiveNavigateToTool,
                    )
                }
            }
            result is NtpResult.Timeout -> {
                item(key = NTP_SUMMARY_ITEM_KEY) {
                    val customPort = uiState.resultPort != 123
                    VerdictSummaryCard(
                        tone = VerdictTone.ERROR,
                        headline = stringResource(R.string.ntp_status_unreachable_timeout),
                        subtitle = stringResource(
                            R.string.ntp_timeout_subtitle,
                            result.host,
                            uiState.resultPort,
                            uiState.resultTimeoutSec,
                        ),
                        copyText = { rawOutput },
                        onShareClick = shareOutput,
                        diagnosisText = stringResource(R.string.ntp_timeout_diagnosis),
                        fixLabel = stringResource(
                            if (customPort) R.string.ntp_fix_reset_port else R.string.ntp_fix_google_time_sync,
                        ),
                        onFixClick = {
                            if (customPort) {
                                viewModel.resetPortToDefaultAndRetry()
                            } else {
                                effectiveNavigateToTool(ToolId.GOOGLE_TIME_SYNC, "", true)
                            }
                        },
                    )
                }
                item(key = "ntp_timeout_next_steps") {
                    val actions = buildList {
                        if (uiState.resultPort != 123) {
                            add(
                                NextStepAction(
                                    tool = ToolId.GOOGLE_TIME_SYNC,
                                    label = stringResource(R.string.ntp_next_google_time_sync),
                                    target = "",
                                ),
                            )
                        }
                        add(
                            NextStepAction(
                                tool = ToolId.PING,
                                label = stringResource(R.string.ntp_next_ping, result.host),
                                target = result.host,
                            ),
                        )
                        add(
                            NextStepAction(
                                tool = ToolId.PORT_SCAN,
                                label = stringResource(R.string.ntp_next_port_scan_udp, uiState.resultPort),
                                target = result.host,
                            ),
                        )
                        add(
                            NextStepAction(
                                tool = ToolId.TRACEROUTE,
                                label = stringResource(R.string.ntp_next_traceroute),
                                target = result.host,
                            ),
                        )
                    }
                    NextStepChipsRow(
                        actions = actions,
                        onNavigateToTool = effectiveNavigateToTool,
                    )
                }
                item(key = "ntp_failure_raw") {
                    NtpRawOutputCard(rawOutput = rawOutput, onShareClick = shareOutput)
                }
            }
            result is NtpResult.DnsFailure -> {
                item(key = NTP_SUMMARY_ITEM_KEY) {
                    val isNoAaaa = result.noAaaaRecord
                    val isNoA = result.noARecord
                    val tone = if (isNoAaaa || isNoA) VerdictTone.WARNING else VerdictTone.ERROR
                    val headline = when {
                        isNoAaaa -> stringResource(R.string.ntp_dns_no_aaaa_title)
                        isNoA -> stringResource(R.string.ntp_dns_no_a_title)
                        else -> stringResource(R.string.ntp_status_unreachable_dns)
                    }
                    val subtitle = result.detail ?: stringResource(
                        when {
                            isNoAaaa -> R.string.error_no_aaaa_record
                            isNoA -> R.string.error_no_a_record
                            else -> R.string.ntp_error_dns_failure
                        },
                        result.host,
                    )
                    val diagnosis = when {
                        isNoAaaa -> stringResource(R.string.ntp_dns_no_aaaa_diagnosis, result.host)
                        isNoA -> stringResource(R.string.ntp_dns_no_a_diagnosis, result.host)
                        else -> stringResource(R.string.ntp_dns_generic_diagnosis)
                    }
                    val (fixLabel, onFix) = when {
                        isNoAaaa && !uiState.isDnsFamilyMdmLocked ->
                            stringResource(R.string.ntp_fix_switch_ipv4) to {
                                viewModel.switchDnsFamilyAndRetry(DnsAddressFamily.IPV4_ONLY)
                            }
                        isNoA && !uiState.isDnsFamilyMdmLocked ->
                            stringResource(R.string.ntp_fix_switch_auto_dns) to {
                                viewModel.switchDnsFamilyAndRetry(DnsAddressFamily.SYSTEM)
                            }
                        else ->
                            stringResource(R.string.ntp_fix_check_dig) to {
                                effectiveNavigateToTool(ToolId.DIG, result.host, true)
                            }
                    }
                    VerdictSummaryCard(
                        tone = tone,
                        headline = headline,
                        subtitle = subtitle,
                        copyText = { rawOutput },
                        onShareClick = shareOutput,
                        diagnosisText = diagnosis,
                        fixLabel = fixLabel,
                        onFixClick = onFix,
                    )
                }
                item(key = "ntp_dns_next_steps") {
                    NextStepChipsRow(
                        actions = listOf(
                            NextStepAction(
                                tool = ToolId.DIG,
                                label = stringResource(R.string.ntp_next_dig, result.host),
                                target = result.host,
                            ),
                            NextStepAction(
                                tool = ToolId.PING,
                                label = stringResource(R.string.ntp_next_ping, result.host),
                                target = result.host,
                            ),
                            NextStepAction(
                                tool = ToolId.GOOGLE_TIME_SYNC,
                                label = stringResource(R.string.ntp_next_google_time_sync),
                                target = "",
                            ),
                        ),
                        onNavigateToTool = effectiveNavigateToTool,
                    )
                }
                item(key = "ntp_dns_raw") {
                    NtpRawOutputCard(rawOutput = rawOutput, onShareClick = shareOutput)
                }
            }
            result is NtpResult.NoNetwork -> {
                item(key = NTP_SUMMARY_ITEM_KEY) {
                    VerdictSummaryCard(
                        tone = VerdictTone.ERROR,
                        headline = stringResource(R.string.common_label_no_network),
                        subtitle = stringResource(R.string.common_msg_no_network),
                        copyText = { rawOutput },
                        fixLabel = stringResource(R.string.ntp_btn_check),
                        onFixClick = { viewModel.checkReachability() },
                    )
                }
            }
            result is NtpResult.Error -> {
                item(key = NTP_SUMMARY_ITEM_KEY) {
                    val errorMsg = result.uiMessage?.resolve() ?: result.message
                    VerdictSummaryCard(
                        tone = VerdictTone.ERROR,
                        headline = stringResource(R.string.common_label_error),
                        subtitle = errorMsg,
                        copyText = { rawOutput },
                        onShareClick = shareOutput,
                    )
                }
            }
        }
    }

    if (showPortSheet) {
        NtpPortEditorSheet(
            initialPort = uiState.effectivePort.toString(),
            onDismiss = { showPortSheet = false },
            onApply = { newPort ->
                viewModel.onPortChange(newPort)
                showPortSheet = false
            },
        )
    }

    if (showHistorySheet) {
        ToolHistoryBottomSheet(
            title = stringResource(R.string.ntp_history_title),
            entries = uiState.history,
            onClearHistory = viewModel::clearHistory,
            onDismiss = { showHistorySheet = false },
            onEntryClick = { entry ->
                showHistorySheet = false
                focusManager.clearFocus()
                viewModel.selectHistoryEntry(entry)
            },
            onReplayClick = { entry ->
                showHistorySheet = false
                focusManager.clearFocus()
                viewModel.selectHistoryEntry(entry)
            },
            onSeeAllInActivity = effectiveOpenActivity,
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
                    contentDescription = if (entry.success) {
                        stringResource(R.string.common_cd_success)
                    } else {
                        stringResource(R.string.common_cd_failed)
                    },
                    tint = if (entry.success) {
                        AppTheme.semanticColors.success
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                    modifier = Modifier.size(20.dp),
                )
                HistoryRowPresetStarButton(
                    isSavedAsPreset = presetState.matchesPreset(
                        NtpPresetConfig(server = entry.server, port = entry.port),
                    ),
                    onClick = {
                        presetModalState.openHistorySaveDialog(
                            config = NtpPresetConfig(server = entry.server, port = entry.port),
                            isIpv6 = entry.isIpv6,
                            hostOrTarget = entry.server,
                            isForcedIpv4 = entry.forceIpv4,
                        )
                    },
                )
            },
        )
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
// Target input + compact port editor sheet
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun NtpTargetInputSection(
    serverAddress: String,
    effectivePort: Int,
    isLoading: Boolean,
    result: NtpResult?,
    onServerChange: (String) -> Unit,
    onOpenPortEditor: () -> Unit,
    onSubmit: () -> Unit,
) {
    val semanticColors = AppTheme.semanticColors
    val isCustomPort = effectivePort != 123
    val portChipCd = stringResource(R.string.ntp_port_chip_cd, effectivePort)

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = serverAddress,
                onValueChange = onServerChange,
                label = { Text(stringResource(R.string.ntp_label_server_address)) },
                placeholder = { Text(stringResource(R.string.ntp_placeholder_server)) },
                singleLine = true,
                enabled = !isLoading,
                trailingIcon = {
                    if (serverAddress.isNotEmpty() && !isLoading) {
                        IconButton(onClick = { onServerChange("") }) {
                            Icon(
                                imageVector = Icons.Filled.Clear,
                                contentDescription = stringResource(R.string.common_btn_clear),
                            )
                        }
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .testTag(NtpScreenTestTags.SERVER_INPUT),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Go,
                ),
                keyboardActions = KeyboardActions(onGo = { onSubmit() }),
                isError = result is NtpResult.Error || result is NtpResult.DnsFailure,
                supportingText = if (result is NtpResult.Error || result is NtpResult.DnsFailure) {
                    {
                        when (result) {
                            is NtpResult.DnsFailure -> Text(
                                text = result.detail ?: stringResource(
                                    when {
                                        result.noAaaaRecord -> R.string.error_no_aaaa_record
                                        result.noARecord -> R.string.error_no_a_record
                                        else -> R.string.ntp_error_dns_failure
                                    },
                                    result.host,
                                ),
                                color = MaterialTheme.colorScheme.error,
                            )
                            is NtpResult.Error -> Text(
                                text = result.uiMessage?.resolve() ?: result.message,
                                color = MaterialTheme.colorScheme.error,
                            )
                            else -> Unit
                        }
                    }
                } else {
                    null
                },
            )
            Surface(
                onClick = onOpenPortEditor,
                enabled = !isLoading,
                shape = RoundedCornerShape(12.dp),
                color = if (isCustomPort) {
                    semanticColors.warningContainer
                } else {
                    MaterialTheme.colorScheme.secondaryContainer
                },
                contentColor = if (isCustomPort) {
                    semanticColors.onWarningContainer
                } else {
                    MaterialTheme.colorScheme.onSecondaryContainer
                },
                modifier = Modifier
                    .padding(top = 8.dp)
                    .heightIn(min = 52.dp)
                    .semantics { contentDescription = portChipCd }
                    .testTag(NtpScreenTestTags.PORT_CHIP),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = ":$effectivePort",
                        style = MaterialTheme.typography.titleSmall.copy(fontFamily = FontFamily.Monospace),
                        fontWeight = FontWeight.SemiBold,
                    )
                    Icon(
                        imageVector = Icons.Filled.ExpandMore,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
        if (isCustomPort) {
            Row(
                modifier = Modifier.padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Warning,
                    contentDescription = null,
                    tint = semanticColors.warning,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = stringResource(R.string.ntp_port_warning_custom),
                    style = MaterialTheme.typography.labelSmall,
                    color = semanticColors.warning,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NtpPortEditorSheet(
    initialPort: String,
    onDismiss: () -> Unit,
    onApply: (String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var draftPort by rememberSaveable { mutableStateOf(initialPort) }
    val parsedPort = draftPort.toIntOrNull()
    val isValid = parsedPort != null && parsedPort in 1..65535

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.testTag(NtpScreenTestTags.PORT_SHEET),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.ntp_port_sheet_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(R.string.ntp_port_sheet_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = draftPort,
                onValueChange = { draftPort = it.filter(Char::isDigit).take(5) },
                label = { Text(stringResource(R.string.ntp_port_sheet_label)) },
                singleLine = true,
                isError = !isValid,
                supportingText = if (!isValid) {
                    { Text(stringResource(R.string.ntp_port_sheet_error)) }
                } else {
                    null
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = { if (isValid) onApply(draftPort) },
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(NtpScreenTestTags.PORT_SHEET_INPUT),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = { onApply("123") },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag(NtpScreenTestTags.PORT_SHEET_RESET),
                ) {
                    Text(stringResource(R.string.ntp_port_sheet_reset))
                }
                Button(
                    onClick = { onApply(draftPort) },
                    enabled = isValid,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag(NtpScreenTestTags.PORT_SHEET_APPLY),
                ) {
                    Text(stringResource(R.string.ntp_port_sheet_apply))
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Running card & Success Verdict card with ±500 ms gauge
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun NtpRunningCard(host: String, port: Int) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            Text(
                text = stringResource(R.string.ntp_running_status, host, port),
                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun NtpSuccessVerdictCard(
    result: NtpResult.Success,
    host: String,
    port: Int,
    timeoutSec: Int,
    dnsLabel: String,
    familyLabel: String,
    isIpv6: Boolean,
    isForcedIpv4: Boolean,
    rawOutput: String,
    onShareClick: () -> Unit,
) {
    val semanticColors = AppTheme.semanticColors
    val classification = remember(result) { classifyNtpSuccess(result) }
    val accuracyMs = (abs(result.delayMs) / 2L)
    val absFormatted = formatAbsDuration(classification.absOffsetMs)
    val signedFormatted = formatSignedOffset(result.offsetMs)

    val (pillLabel, pillBg, pillFg) = when (classification.tier) {
        NtpDriftTier.IN_SYNC -> Triple(
            stringResource(R.string.ntp_pill_in_sync),
            semanticColors.successContainer,
            semanticColors.onSuccessContainer,
        )
        NtpDriftTier.MINOR_DRIFT -> Triple(
            stringResource(R.string.ntp_pill_minor_drift),
            semanticColors.warningContainer,
            semanticColors.onWarningContainer,
        )
        NtpDriftTier.DRIFT -> Triple(
            stringResource(R.string.ntp_pill_drift),
            semanticColors.warningContainer,
            semanticColors.onWarningContainer,
        )
        NtpDriftTier.KERBEROS_ALERT -> Triple(
            stringResource(R.string.ntp_pill_kerberos_alert),
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
        )
    }
    val offsetSentence = when (classification.direction) {
        NtpOffsetDirection.AHEAD -> stringResource(R.string.ntp_offset_ahead_sentence, absFormatted, host)
        NtpOffsetDirection.BEHIND -> stringResource(R.string.ntp_offset_behind_sentence, absFormatted, host)
        NtpOffsetDirection.SYNCED -> stringResource(R.string.ntp_offset_synced_sentence, host)
    }

    VerdictSummaryCard(
        tone = classification.cardTone,
        headline = stringResource(R.string.ntp_status_reachable),
        subtitle = "${result.delayMs} ms RTT · $familyLabel · via $dnsLabel",
        copyText = { rawOutput },
        onShareClick = onShareClick,
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.78f),
            contentColor = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = signedFormatted,
                        style = MaterialTheme.typography.headlineSmall.copy(fontFamily = FontFamily.Monospace),
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.testTag(NtpScreenTestTags.OFFSET_VALUE),
                    )
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = pillBg,
                        contentColor = pillFg,
                        modifier = Modifier.testTag(NtpScreenTestTags.SYNC_PILL),
                    ) {
                        Text(
                            text = pillLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
                Text(
                    text = offsetSentence,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.testTag(NtpScreenTestTags.OFFSET_SENTENCE),
                )
                Text(
                    text = stringResource(R.string.ntp_accuracy_note, accuracyMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                NtpOffsetGauge(
                    offsetMs = result.offsetMs,
                    delayMs = result.delayMs,
                )
            }
        }

        // 2-column compact diagnostic metrics
        val deviceTimeDisplay = remember(result.deviceTimeMs) {
            if (result.deviceTimeMs > 0L) formatClockOnly(result.deviceTimeMs) else "—"
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                NtpMetricCell(
                    label = stringResource(R.string.ntp_metric_server_time_t3),
                    value = result.serverTime,
                    modifier = Modifier.weight(1f),
                )
                NtpMetricCell(
                    label = stringResource(R.string.ntp_metric_device_time),
                    value = deviceTimeDisplay,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.common_label_resolved_ip),
                        style = MaterialTheme.typography.labelSmall,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = result.resolvedIp ?: "—",
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            fontWeight = FontWeight.Medium,
                        )
                        if (isIpv6) {
                            Ipv6Badge(contentDescriptionText = stringResource(R.string.cd_ipv6_used))
                        } else if (isForcedIpv4) {
                            Ipv4Badge(contentDescriptionText = stringResource(R.string.cd_ipv4_used))
                        }
                    }
                }
                NtpMetricCell(
                    label = stringResource(R.string.ntp_metric_udp_port),
                    value = port.toString(),
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                NtpMetricCell(
                    label = stringResource(R.string.ntp_metric_timeout),
                    value = "$timeoutSec s",
                    modifier = Modifier.weight(1f),
                )
                NtpMetricCell(
                    label = stringResource(R.string.ntp_metric_queries),
                    value = stringResource(R.string.ntp_metric_queries_single),
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                text = stringResource(R.string.ntp_meta_footer, familyLabel, dnsLabel, timeoutSec),
                style = MaterialTheme.typography.labelSmall,
            )
        }

        if (classification.tier == NtpDriftTier.KERBEROS_ALERT) {
            NtpAlertBanner(
                text = stringResource(R.string.ntp_kerberos_warning),
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                contentColor = MaterialTheme.colorScheme.error,
                icon = Icons.Filled.Error,
                modifier = Modifier.testTag(NtpScreenTestTags.KERBEROS_BANNER),
            )
        }
        if (classification.isUnsynchronized) {
            NtpAlertBanner(
                text = stringResource(
                    R.string.ntp_stratum_unsync_warning,
                    result.packetDetails?.stratum ?: 16,
                ),
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                contentColor = semanticColors.onWarningContainer,
                icon = Icons.Filled.Warning,
                modifier = Modifier.testTag(NtpScreenTestTags.STRATUM_WARNING_BANNER),
            )
        }
        if (classification.hasLeapAlarm) {
            NtpAlertBanner(
                text = stringResource(R.string.ntp_leap_alarm_warning),
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                contentColor = semanticColors.onWarningContainer,
                icon = Icons.Filled.Warning,
            )
        }
        if (classification.isKissOfDeath) {
            NtpAlertBanner(
                text = stringResource(
                    R.string.ntp_kod_warning,
                    result.packetDetails?.referenceIdString.orEmpty(),
                ),
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                contentColor = semanticColors.onWarningContainer,
                icon = Icons.Filled.Info,
            )
        }
    }
}

@Composable
private fun NtpAlertBanner(
    text: String,
    containerColor: Color,
    contentColor: Color,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = containerColor,
        contentColor = contentColor,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(text = text, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun NtpMetricCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Text(text = label, style = MaterialTheme.typography.labelSmall)
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            fontWeight = FontWeight.Medium,
            softWrap = true,
        )
    }
}

@Composable
private fun NtpOffsetGauge(
    offsetMs: Long,
    delayMs: Long,
) {
    val semanticColors = AppTheme.semanticColors
    val primary = MaterialTheme.colorScheme.primary
    val error = MaterialTheme.colorScheme.error
    val surface = MaterialTheme.colorScheme.surface
    val outline = MaterialTheme.colorScheme.outline
    val beyond = offsetMs == Long.MIN_VALUE || abs(offsetMs) > NTP_GAUGE_RANGE_MS.toLong()
    val clamped = offsetMs.toFloat().coerceIn(-NTP_GAUGE_RANGE_MS, NTP_GAUGE_RANGE_MS)
    val normPos = (clamped + NTP_GAUGE_RANGE_MS) / (2f * NTP_GAUGE_RANGE_MS)
    val halfBandFraction = (abs(delayMs).toFloat() / 2f / (2f * NTP_GAUGE_RANGE_MS)).coerceAtLeast(0.01f)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
            .testTag(NtpScreenTestTags.OFFSET_GAUGE),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(20.dp),
        ) {
            val trackHeight = 10.dp.toPx()
            val trackTop = (size.height - trackHeight) / 2f
            val corner = CornerRadius(trackHeight / 2f, trackHeight / 2f)

            // Outer ±500 ms amber track
            drawRoundRect(
                color = semanticColors.warningContainer,
                topLeft = Offset(0f, trackTop),
                size = Size(size.width, trackHeight),
                cornerRadius = corner,
            )
            // Center ±50 ms green band (45%..55% of ±500 ms)
            val syncStart = size.width * 0.45f
            val syncWidth = size.width * 0.10f
            drawRect(
                color = semanticColors.successContainer,
                topLeft = Offset(syncStart, trackTop),
                size = Size(syncWidth, trackHeight),
            )
            // ±RTT/2 accuracy band around marker
            val markerX = (if (beyond) (if (offsetMs < 0) 0.02f else 0.98f) else normPos) * size.width
            val bandHalfPx = (halfBandFraction * size.width).coerceAtLeast(4.dp.toPx())
            val bandLeft = (markerX - bandHalfPx).coerceAtLeast(0f)
            val bandRight = (markerX + bandHalfPx).coerceAtMost(size.width)
            drawRoundRect(
                color = primary.copy(alpha = 0.25f),
                topLeft = Offset(bandLeft, trackTop),
                size = Size((bandRight - bandLeft).coerceAtLeast(2f), trackHeight),
                cornerRadius = corner,
            )
            // Center 0 tick
            val centerX = size.width / 2f
            drawLine(
                color = outline,
                start = Offset(centerX, trackTop - 2.dp.toPx()),
                end = Offset(centerX, trackTop + trackHeight + 2.dp.toPx()),
                strokeWidth = 1.5.dp.toPx(),
            )
            // Marker dot
            val radius = 7.dp.toPx()
            drawCircle(
                color = if (beyond) error else primary,
                radius = radius,
                center = Offset(markerX.coerceIn(radius, size.width - radius), size.height / 2f),
            )
            drawCircle(
                color = surface,
                radius = radius,
                center = Offset(markerX.coerceIn(radius, size.width - radius), size.height / 2f),
                style = Stroke(width = 2.dp.toPx()),
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                text = "−500 ms",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "0",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "+500 ms",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                text = stringResource(R.string.ntp_gauge_ahead),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (beyond) {
                Text(
                    text = stringResource(R.string.ntp_gauge_beyond_scale),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = error,
                )
            }
            Text(
                text = stringResource(R.string.ntp_gauge_behind),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Diagnostic Tabs: Packet | Exchange | Raw
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun NtpResultTabsCard(
    selectedTab: NtpResultTab,
    onSelectTab: (NtpResultTab) -> Unit,
    result: NtpResult.Success,
    rawOutput: String,
    onShareClick: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val options = listOf(
                Triple(NtpResultTab.PACKET, R.string.ntp_tab_packet, NtpScreenTestTags.TAB_PACKET),
                Triple(NtpResultTab.EXCHANGE, R.string.ntp_tab_exchange, NtpScreenTestTags.TAB_EXCHANGE),
                Triple(NtpResultTab.RAW, R.string.ntp_tab_raw, NtpScreenTestTags.TAB_RAW),
            )
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                options.forEachIndexed { index, (tab, labelRes, tag) ->
                    SegmentedButton(
                        selected = selectedTab == tab,
                        onClick = { onSelectTab(tab) },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag(tag),
                    ) {
                        Text(
                            text = stringResource(labelRes),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            when (selectedTab) {
                NtpResultTab.PACKET -> NtpPacketTabContent(result.packetDetails)
                NtpResultTab.EXCHANGE -> NtpExchangeTabContent(result)
                NtpResultTab.RAW -> NtpRawTabContent(rawOutput = rawOutput, onShareClick = onShareClick)
            }
        }
    }
}

@Composable
private fun NtpPacketTabContent(details: NtpPacketDetails?) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(NtpScreenTestTags.PACKET_CARD),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (details == null) {
            Text(
                text = stringResource(R.string.ntp_packet_unavailable),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            return@Column
        }
        val stratumText = when {
            details.stratum == 0 -> stringResource(R.string.ntp_packet_stratum_kod)
            details.stratum == 1 -> stringResource(R.string.ntp_packet_stratum_primary, details.stratum)
            details.stratum >= 16 -> stringResource(R.string.ntp_packet_stratum_unsync, details.stratum)
            else -> stringResource(R.string.ntp_packet_stratum_secondary, details.stratum)
        }
        val leapText = when (details.leapIndicator) {
            0 -> stringResource(R.string.ntp_packet_leap_none)
            1 -> stringResource(R.string.ntp_packet_leap_last_61)
            2 -> stringResource(R.string.ntp_packet_leap_last_59)
            else -> stringResource(R.string.ntp_packet_leap_alarm)
        }
        val precisionText = formatPrecision(details.precisionExp)

        CopyableValueRow(
            label = stringResource(R.string.ntp_packet_stratum),
            value = stratumText,
            monospaceValue = true,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        CopyableValueRow(
            label = stringResource(R.string.ntp_packet_ref_id),
            value = details.referenceIdString.ifBlank { "—" },
            monospaceValue = true,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        CopyableValueRow(
            label = stringResource(R.string.ntp_packet_leap),
            value = leapText,
            monospaceValue = true,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        CopyableValueRow(
            label = stringResource(R.string.ntp_packet_version),
            value = "NTPv${details.version}",
            monospaceValue = true,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        CopyableValueRow(
            label = stringResource(R.string.ntp_packet_mode),
            value = details.modeName,
            monospaceValue = true,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        CopyableValueRow(
            label = stringResource(R.string.ntp_packet_poll),
            value = if (details.pollIntervalSec > 0) "${details.pollIntervalSec} s" else "—",
            monospaceValue = true,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        CopyableValueRow(
            label = stringResource(R.string.ntp_packet_precision),
            value = precisionText,
            monospaceValue = true,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        CopyableValueRow(
            label = stringResource(R.string.ntp_packet_root_delay),
            value = String.format(Locale.US, "%.2f ms", details.rootDelayMs),
            monospaceValue = true,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        CopyableValueRow(
            label = stringResource(R.string.ntp_packet_root_dispersion),
            value = String.format(Locale.US, "%.2f ms", details.rootDispersionMs),
            monospaceValue = true,
        )
        Text(
            text = stringResource(R.string.ntp_packet_footer),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp, start = 4.dp),
        )
    }
}

@Composable
private fun NtpExchangeTabContent(result: NtpResult.Success) {
    val details = result.packetDetails
    val semanticColors = AppTheme.semanticColors
    val primary = MaterialTheme.colorScheme.primary
    val tertiary = MaterialTheme.colorScheme.tertiary
    val success = semanticColors.success
    val outline = MaterialTheme.colorScheme.outlineVariant

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(NtpScreenTestTags.EXCHANGE_CARD),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Minimal visual T1 -> T2 -> T3 -> T4 exchange diagram
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(84.dp),
        ) {
            val topY = 18.dp.toPx()
            val bottomY = size.height - 18.dp.toPx()
            val startX = 20.dp.toPx()
            val endX = size.width - 20.dp.toPx()
            val midLeft = startX + (endX - startX) * 0.42f
            val midRight = startX + (endX - startX) * 0.58f

            // Lane rails
            drawLine(outline, Offset(startX, topY), Offset(endX, topY), strokeWidth = 1.dp.toPx())
            drawLine(outline, Offset(startX, bottomY), Offset(endX, bottomY), strokeWidth = 1.dp.toPx())

            // Request arrow T1 -> T2
            drawLine(primary, Offset(startX, topY), Offset(midLeft, bottomY), strokeWidth = 2.dp.toPx())
            // Response arrow T3 -> T4
            drawLine(success, Offset(midRight, bottomY), Offset(endX, topY), strokeWidth = 2.dp.toPx())

            // Arrowheads
            val reqHead = Path().apply {
                moveTo(midLeft, bottomY)
                lineTo(midLeft - 8.dp.toPx(), bottomY - 2.dp.toPx())
                lineTo(midLeft - 4.dp.toPx(), bottomY - 8.dp.toPx())
                close()
            }
            drawPath(reqHead, color = primary)

            val respHead = Path().apply {
                moveTo(endX, topY)
                lineTo(endX - 8.dp.toPx(), topY + 2.dp.toPx())
                lineTo(endX - 4.dp.toPx(), topY + 8.dp.toPx())
                close()
            }
            drawPath(respHead, color = success)

            // Timestamp dots
            drawCircle(primary, radius = 5.dp.toPx(), center = Offset(startX, topY))
            drawCircle(tertiary, radius = 5.dp.toPx(), center = Offset(midLeft, bottomY))
            drawCircle(tertiary, radius = 5.dp.toPx(), center = Offset(midRight, bottomY))
            drawCircle(primary, radius = 5.dp.toPx(), center = Offset(endX, topY))
        }
        Text(
            text = stringResource(R.string.ntp_exchange_subtitle),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        val t1 = details?.originateTimeMs ?: 0L
        val t2 = details?.receiveTimeMs ?: 0L
        val t3 = details?.transmitTimeMs ?: 0L
        val t4 = details?.destinationTimeMs?.takeIf { it > 0L } ?: result.deviceTimeMs

        val rows = listOf(
            Triple(stringResource(R.string.ntp_exchange_t1), stringResource(R.string.ntp_exchange_role_device), t1),
            Triple(stringResource(R.string.ntp_exchange_t2), stringResource(R.string.ntp_exchange_role_server), t2),
            Triple(stringResource(R.string.ntp_exchange_t3), stringResource(R.string.ntp_exchange_role_server), t3),
            Triple(stringResource(R.string.ntp_exchange_t4), stringResource(R.string.ntp_exchange_role_device), t4),
        )
        rows.forEach { (label, role, ms) ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1.3f),
                )
                Text(
                    text = role,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(0.6f),
                )
                Text(
                    text = if (ms > 0L) formatClockOnly(ms) else "—",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1.1f),
                )
            }
        }

        // RFC 5905 formulas substituted with run values
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val offsetSubst = if (t1 > 0L && t2 > 0L && t3 > 0L && t4 > 0L) {
                    "((${t2 - t1}) + (${t3 - t4})) / 2 = ${formatSignedOffset(result.offsetMs)}"
                } else {
                    "((T2 − T1) + (T3 − T4)) / 2 = ${formatSignedOffset(result.offsetMs)}"
                }
                val delaySubst = if (t1 > 0L && t2 > 0L && t3 > 0L && t4 > 0L) {
                    "(${t4 - t1}) − (${t3 - t2}) = ${result.delayMs} ms"
                } else {
                    "(T4 − T1) − (T3 − T2) = ${result.delayMs} ms"
                }
                Text(
                    text = "offset = $offsetSubst",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = "delay  = $delaySubst",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = semanticColors.success,
                )
            }
        }
        Text(
            text = stringResource(R.string.ntp_exchange_formula_note),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun NtpRawTabContent(
    rawOutput: String,
    onShareClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(NtpScreenTestTags.RAW_CARD),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CopyResultIconButton(textToCopy = { rawOutput })
            IconButton(
                onClick = onShareClick,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Share,
                    contentDescription = stringResource(R.string.common_cd_share),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth(),
        ) {
            SelectionContainer {
                Text(
                    text = rawOutput,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }
    }
}

@Composable
private fun NtpRawOutputCard(
    rawOutput: String,
    onShareClick: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
        ) {
            Text(
                text = stringResource(R.string.ntp_tab_raw),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            NtpRawTabContent(rawOutput = rawOutput, onShareClick = onShareClick)
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Pure display formatting helpers
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun familyLabel(family: DnsAddressFamily): String = when (family) {
    DnsAddressFamily.SYSTEM -> stringResource(R.string.ntp_family_auto)
    DnsAddressFamily.IPV4_ONLY -> stringResource(R.string.ntp_family_ipv4)
    DnsAddressFamily.IPV6_ONLY -> stringResource(R.string.ntp_family_ipv6)
}

internal fun formatAbsDuration(absMs: Long): String = when {
    absMs < 1_000L -> "$absMs ms"
    absMs < 60_000L -> String.format(Locale.US, "%.1f s", absMs / 1_000.0)
    else -> {
        val totalSeconds = (absMs / 1_000.0).roundToLong()
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        "$minutes min $seconds s"
    }
}

internal fun formatSignedOffset(offsetMs: Long): String {
    val absMs = if (offsetMs == Long.MIN_VALUE) Long.MAX_VALUE else abs(offsetMs)
    val prefix = when {
        offsetMs < 0L -> "−"
        offsetMs > 0L -> "+"
        else -> "±"
    }
    return prefix + formatAbsDuration(absMs)
}

private fun formatClockOnly(epochMs: Long): String =
    SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault()).format(Date(epochMs))

private fun formatPrecision(exp: Int): String {
    val ns = 2.0.pow(exp.toDouble()) * 1e9
    val approx = if (ns < 1_000.0) {
        "${ns.roundToLong()} ns"
    } else if (ns < 1_000_000.0) {
        String.format(Locale.US, "%.2f µs", ns / 1_000.0)
    } else {
        String.format(Locale.US, "%.2f ms", ns / 1_000_000.0)
    }
    return "2^$exp s · ≈ $approx"
}
