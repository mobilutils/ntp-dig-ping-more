package io.github.mobilutils.ntp_dig_ping_more

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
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
import io.github.mobilutils.ntp_dig_ping_more.presets.DigPresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.HistoryRowPresetStarButton
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetSelectorBar
import io.github.mobilutils.ntp_dig_ping_more.presets.ToolPresetModalsHost
import io.github.mobilutils.ntp_dig_ping_more.presets.rememberToolPresetModalState
import io.github.mobilutils.ntp_dig_ping_more.ui.components.AccessibleRadioRow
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
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.AppTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ─────────────────────────────────────────────────────────────────────────────
// Test tags & pure presentation models
// ─────────────────────────────────────────────────────────────────────────────

object DigScreenTestTags {
    const val DOMAIN_INPUT = "dig_domain_input"
    const val SERVER_CHIP = "dig_server_chip"
    const val SERVER_SHEET = "dig_server_sheet"
    const val SERVER_OPTION_APP_SETTINGS = "dig_server_option_app_settings"
    const val SERVER_CUSTOM_INPUT = "dig_server_custom_input"
    const val SERVER_CUSTOM_USE_BUTTON = "dig_server_custom_use_button"
    const val SERVER_MANAGE_LINK = "dig_server_manage_link"
    const val ANY_INLINE_WARNING = "dig_any_inline_warning"
    const val ANY_MINIMAL_RESULT_NOTICE = "dig_any_minimal_result_notice"
    const val CNAME_CHAIN_CARD = "dig_cname_chain_card"
    const val VIEW_TOGGLE_SUMMARY = "dig_view_toggle_summary"
    const val VIEW_TOGGLE_RAW = "dig_view_toggle_raw"
    const val RAW_OUTPUT_BLOCK = "dig_raw_output_block"
    const val RAW_COPY_BUTTON = "dig_raw_copy_button"

    fun serverQuickPickTag(ip: String): String = "dig_server_option_$ip"
    fun recordGroupCardTag(typeName: String): String = "dig_record_group_$typeName"
    fun recordCopyButtonTag(value: String): String = "dig_record_copy_$value"
    fun cnameCopyButtonTag(value: String): String = "dig_cname_copy_$value"
}

private enum class DigResultViewMode {
    SUMMARY,
    RAW,
}

internal data class DigAnswerGroup(
    val typeName: String,
    val records: List<DigAnswerRecord>,
)

private data class QuickDnsServerOption(
    val address: String,
    val labelResId: Int,
)

private val DIG_QUICK_DNS_SERVERS = listOf(
    QuickDnsServerOption("8.8.8.8", R.string.dig_server_option_google),
    QuickDnsServerOption("1.1.1.1", R.string.dig_server_option_cloudflare),
    QuickDnsServerOption("9.9.9.9", R.string.dig_server_option_quad9),
)

private const val DIG_SUMMARY_ITEM_KEY = "dig_result_summary"

// ─────────────────────────────────────────────────────────────────────────────
// Pure DIG presentation helpers
// ─────────────────────────────────────────────────────────────────────────────

internal fun buildDigAnswerGroups(
    result: DigResult.Success,
    queriedTypes: List<DigRecordType>,
): List<DigAnswerGroup> {
    if (result.answers.isEmpty()) return emptyList()
    val grouped = linkedMapOf<String, MutableList<DigAnswerRecord>>()
    val queriedAny = DigRecordType.ANY in queriedTypes

    if (!queriedAny) {
        DigRecordType.canonicalOrder(queriedTypes).forEach { type ->
            grouped[type.displayName] = mutableListOf()
        }
    }

    result.answers.forEach { answer ->
        val key = answer.rawTypeName.ifBlank { answer.type.displayName }
        grouped.getOrPut(key) { mutableListOf() }.add(answer)
    }

    return grouped.map { (typeName, rows) ->
        DigAnswerGroup(typeName = typeName, records = rows)
    }
}

internal fun buildCnameDisplayChain(result: DigResult.Success): List<DigAnswerRecord> {
    if (result.cnameChain.isEmpty()) return emptyList()
    val finalTarget = result.cnameChain.last().value
    val terminalAddresses = result.answers.filter { rec ->
        (rec.type == DigRecordType.A || rec.type == DigRecordType.AAAA) &&
            rec.name.equals(finalTarget, ignoreCase = true)
    }
    return result.cnameChain + terminalAddresses
}

internal fun firstResolvedIp(result: DigResult.Success): String? {
    val firstIpv4 = result.answers.firstOrNull { it.type == DigRecordType.A }?.value
    if (!firstIpv4.isNullOrBlank()) return firstIpv4
    return result.answers.firstOrNull { it.type == DigRecordType.AAAA }?.value
}

internal fun formatRawDigOutput(
    result: DigResult,
    fqdn: String,
    queriedTypes: List<DigRecordType>,
    fallbackMessage: String = "",
): String {
    val cleanFqdn = fqdn.trim().removeSuffix(".")
    val types = DigRecordType.canonicalOrder(queriedTypes)
    return when (result) {
        is DigResult.Success -> buildString {
            appendLine(";; SERVER: ${result.dnsServer}")
            appendLine(";; QUESTION SECTION:")
            result.questionSections.forEach { appendLine(it) }
            appendLine(";; ANSWER SECTION:")
            result.records.forEach { appendLine(it) }
            append(";; Query time: ${result.queryTimeMs} msec")
        }
        is DigResult.NoMatchingRecords -> buildString {
            appendLine(";; SERVER: ${result.dnsServer}")
            appendLine(";; STATUS: NOERROR (NODATA)")
            appendLine(";; QUESTION SECTION:")
            result.queriedTypes.forEach { t ->
                appendLine(";${result.fqdn}.    IN    ${t.displayName}")
            }
            appendLine(";; ANSWER SECTION:")
            appendLine(";; (0 records)")
            append(";; Query time: ${result.queryTimeMs} msec")
        }
        is DigResult.NxDomain -> buildString {
            if (result.dnsServer.isNotBlank()) {
                appendLine(";; SERVER: ${result.dnsServer}")
            }
            appendLine(";; STATUS: NXDOMAIN")
            appendLine(";; QUESTION SECTION:")
            types.forEach { t ->
                appendLine(";${result.fqdn}.    IN    ${t.displayName}")
            }
            append(";; Query time: ${result.queryTimeMs} msec")
        }
        is DigResult.DnsServerError -> buildString {
            if (cleanFqdn.isNotEmpty()) {
                appendLine(";; QUESTION: $cleanFqdn ${types.joinToString(" ") { it.displayName }}")
            }
            append(";; ERROR: ${result.detail}")
        }
        is DigResult.NoNetwork -> fallbackMessage
        is DigResult.Error -> fallbackMessage.ifBlank { result.message }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// DIG screen (Reference Implementation on ToolScreenLayout)
// ─────────────────────────────────────────────────────────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DigScreen(
    viewModel: DigViewModel = viewModel(
        factory = DigViewModel.factory(LocalContext.current),
    ),
    initialTarget: String? = null,
    autoRun: Boolean = false,
    navEntryId: String? = null,
    onNavigateToTool: ((ToolId, String, Boolean) -> Unit)? = null,
    onOpenActivity: (() -> Unit)? = null,
    onOpenDnsSettings: (() -> Unit)? = null,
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

    var showServerSheet by rememberSaveable { mutableStateOf(false) }
    var showHistorySheet by rememberSaveable { mutableStateOf(false) }
    var showRecordTypesHelp by rememberSaveable { mutableStateOf(false) }

    // Preserves Summary/Raw selection across rotation while resetting to Summary on each new run.
    var viewMode by rememberSaveable { mutableStateOf(DigResultViewMode.SUMMARY) }
    var lastAppliedRunId by rememberSaveable { mutableIntStateOf(uiState.lastRunId) }
    LaunchedEffect(uiState.lastRunId) {
        if (uiState.lastRunId != lastAppliedRunId) {
            lastAppliedRunId = uiState.lastRunId
            viewMode = DigResultViewMode.SUMMARY
        }
    }

    ObserveSnackbarEvents(viewModel.snackbarEvents)
    ObserveSnackbarEvents(viewModel.anyTipEvents, durationMs = 3_000L)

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
    val effectiveOpenDnsSettings: () -> Unit = remember(onOpenDnsSettings, navController) {
        onOpenDnsSettings ?: {
            if (navController != null) {
                navController.navigate(settingsRoute(SettingsSection.CUSTOM_DNS)) {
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
                if (!uiState.isLoading) {
                    presetModalState.onStarButtonClick(
                        presetState = presetState,
                        canSaveCurrentForm = uiState.fqdn.isNotBlank(),
                    )
                }
            },
            isSavedAsPreset = presetState.selectedPreset != null,
            isPresetModified = presetState.isModified,
        ),
    )

    val serverSourceLabel = localizedServerSource(uiState.serverSource)
    val lastServerSourceLabel = localizedServerSource(uiState.lastServerSource)

    ToolScreenLayout(
        autoScrollTrigger = uiState.lastRunId.takeIf { it > 0 && uiState.result != null },
        summaryItemKey = DIG_SUMMARY_ITEM_KEY,
        stickyBottomBar = {
            StickyRunBar(
                idleLabel = stringResource(R.string.dig_btn_run),
                isRunning = uiState.isLoading,
                onRunClick = {
                    focusManager.clearFocus()
                    viewModel.runDigQuery()
                },
                enabled = uiState.fqdn.isNotBlank(),
                canStop = true,
                onStopClick = {
                    focusManager.clearFocus()
                    viewModel.cancelQuery()
                },
                stopLabel = stringResource(R.string.common_btn_cancel),
            )
        },
    ) {
        // 1. Preset selector bar (renders nothing when 0 presets exist)
        if (presetState.presetsForFeature.isNotEmpty() || presetState.removedMdmPresetName != null) {
            item(key = "dig_presets") {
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

        // 2. Domain first input field
        item(key = "dig_domain_field") {
            OutlinedTextField(
                value = uiState.fqdn,
                onValueChange = viewModel::onFqdnChange,
                label = { Text(stringResource(R.string.dig_label_fqdn)) },
                placeholder = { Text(stringResource(R.string.dig_placeholder_fqdn)) },
                textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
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
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(DigScreenTestTags.DOMAIN_INPUT),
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
        }

        // 3. Dedicated per-query @server chip row
        item(key = "dig_server_row") {
            DigServerChipRow(
                effectiveServer = uiState.effectiveServer,
                sourceLabel = serverSourceLabel,
                isOverride = uiState.serverSource == DigServerSource.OVERRIDE,
                enabled = !uiState.isLoading,
                onClick = { showServerSheet = true },
            )
        }

        // 4. Record type chips + help toggle + inline ANY RFC 8482 notice
        item(key = "dig_record_types") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.dig_label_record_types),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    IconButton(
                        onClick = { showRecordTypesHelp = !showRecordTypesHelp },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Info,
                            contentDescription = stringResource(R.string.dig_cd_record_types_help),
                            tint = if (showRecordTypesHelp) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    DigRecordType.entries.forEach { recordType ->
                        val selected = recordType in uiState.selectedRecordTypes
                        FilterChip(
                            selected = selected,
                            enabled = !uiState.isLoading,
                            onClick = { viewModel.onRecordTypeToggle(recordType) },
                            modifier = Modifier.heightIn(min = 48.dp),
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

                AnimatedVisibility(visible = showRecordTypesHelp) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(R.string.dig_record_types_help),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                    }
                }

                AnimatedVisibility(visible = DigRecordType.ANY in uiState.selectedRecordTypes) {
                    DigWarningBanner(
                        message = stringResource(R.string.dig_any_rfc8482_inline_warning),
                        modifier = Modifier.testTag(DigScreenTestTags.ANY_INLINE_WARNING),
                    )
                }
            }
        }

        // 5. Running / Idle / Results body
        when {
            uiState.isLoading -> {
                item(key = "dig_loading") {
                    val typesStr = DigRecordType.canonicalOrder(uiState.selectedRecordTypes)
                        .joinToString(", ") { it.displayName }
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp),
                            )
                            Text(
                                text = stringResource(
                                    R.string.dig_running_status,
                                    uiState.effectiveServer,
                                    typesStr,
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            uiState.result == null -> {
                item(key = "dig_idle") {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.dig_idle_placeholder_title),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                            Text(
                                text = stringResource(R.string.dig_idle_placeholder_tip),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }

            else -> {
                val result = uiState.result!!
                val displayFqdn = when (result) {
                    is DigResult.NoMatchingRecords -> result.fqdn
                    is DigResult.NxDomain -> result.fqdn
                    else -> uiState.lastQueriedFqdn.ifBlank { uiState.fqdn.trim() }
                }
                val displayTypes = when (result) {
                    is DigResult.NoMatchingRecords -> result.queriedTypes
                    else -> uiState.lastQueriedTypes
                }
                val displayServer = when (result) {
                    is DigResult.Success -> result.dnsServer
                    is DigResult.NoMatchingRecords -> result.dnsServer
                    is DigResult.NxDomain -> result.dnsServer.ifBlank { uiState.effectiveServer }
                    else -> uiState.effectiveServer
                }

                // 5a. VerdictSummaryCard
                item(key = DIG_SUMMARY_ITEM_KEY) {
                    val noNetworkMsg = stringResource(R.string.common_msg_no_network)
                    val resolvedErrorMsg = if (result is DigResult.Error) {
                        result.uiMessage?.resolve() ?: result.message
                    } else {
                        ""
                    }
                    val rawOutput = remember(result, displayFqdn, displayTypes, noNetworkMsg, resolvedErrorMsg) {
                        formatRawDigOutput(
                            result = result,
                            fqdn = displayFqdn,
                            queriedTypes = displayTypes,
                            fallbackMessage = if (result is DigResult.NoNetwork) noNetworkMsg else resolvedErrorMsg,
                        )
                    }
                    val shareSubject = stringResource(R.string.dig_share_subject, displayFqdn.ifBlank { "DNS" })
                    val shareTitle = stringResource(R.string.common_cd_share)

                    val (tone, headline, subtitle, diagnosis) = when (result) {
                        is DigResult.Success -> {
                            val count = result.answers.size.takeIf { it > 0 } ?: result.records.size
                            val sub = if (result.cnameChain.isNotEmpty()) {
                                stringResource(
                                    R.string.dig_summary_meta_success_cname,
                                    count,
                                    result.queryTimeMs,
                                    result.dnsServer,
                                    lastServerSourceLabel,
                                )
                            } else {
                                stringResource(
                                    R.string.dig_summary_meta_success,
                                    count,
                                    result.queryTimeMs,
                                    result.dnsServer,
                                    lastServerSourceLabel,
                                )
                            }
                            Quadruple(
                                VerdictTone.SUCCESS,
                                stringResource(R.string.dig_status_resolved),
                                sub,
                                null,
                            )
                        }
                        is DigResult.NoMatchingRecords -> {
                            val typesSlash = result.queriedTypes.joinToString(" / ") { it.displayName }
                            Quadruple(
                                VerdictTone.WARNING,
                                stringResource(R.string.dig_status_no_records),
                                stringResource(
                                    R.string.dig_summary_meta_zero,
                                    result.queryTimeMs,
                                    result.dnsServer,
                                    lastServerSourceLabel,
                                ),
                                stringResource(R.string.dig_diagnosis_nodata, typesSlash),
                            )
                        }
                        is DigResult.NxDomain -> Quadruple(
                            VerdictTone.ERROR,
                            stringResource(R.string.dig_status_nxdomain),
                            stringResource(
                                R.string.dig_summary_meta_zero,
                                result.queryTimeMs,
                                displayServer,
                                lastServerSourceLabel,
                            ),
                            stringResource(R.string.dig_diagnosis_nxdomain, result.fqdn),
                        )
                        is DigResult.DnsServerError -> Quadruple(
                            VerdictTone.ERROR,
                            stringResource(R.string.dig_status_resolver_error),
                            stringResource(
                                R.string.dig_summary_meta_server_only,
                                displayServer,
                                lastServerSourceLabel,
                            ),
                            result.detail,
                        )
                        is DigResult.NoNetwork -> Quadruple(
                            VerdictTone.ERROR,
                            stringResource(R.string.common_label_no_network),
                            null,
                            noNetworkMsg,
                        )
                        is DigResult.Error -> Quadruple(
                            VerdictTone.ERROR,
                            if (uiState.lastQueryTimedOut) {
                                stringResource(R.string.dig_error_timeout)
                            } else {
                                stringResource(R.string.common_label_error)
                            },
                            if (uiState.lastQueryTimedOut) {
                                stringResource(
                                    R.string.dig_summary_meta_server_only,
                                    displayServer,
                                    lastServerSourceLabel,
                                )
                            } else {
                                null
                            },
                            resolvedErrorMsg,
                        )
                    }

                    val fixLabel = when (val fix = uiState.quickFix) {
                        is DigQuickFix.QueryDefaultTypesAndRerun ->
                            stringResource(R.string.dig_fix_query_default_types)
                        is DigQuickFix.UseAppSettingsDnsAndRerun ->
                            stringResource(R.string.dig_fix_use_app_settings_dns, fix.fallbackServer)
                        null -> null
                    }

                    VerdictSummaryCard(
                        tone = tone,
                        headline = headline,
                        subtitle = subtitle,
                        copyText = { rawOutput },
                        onShareClick = {
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, shareSubject)
                                putExtra(Intent.EXTRA_TEXT, rawOutput)
                            }
                            runCatching {
                                context.startActivity(Intent.createChooser(sendIntent, shareTitle))
                            }
                        },
                        diagnosisText = diagnosis,
                        fixLabel = fixLabel,
                        onFixClick = if (fixLabel != null) {
                            {
                                focusManager.clearFocus()
                                viewModel.applyQuickFix()
                            }
                        } else {
                            null
                        },
                    )
                }

                // 5b. Inline RFC 8482 notice on minimal ANY answer
                if (result is DigResult.Success && result.isMinimalAnyRfc8482) {
                    item(key = "dig_any_minimal_notice") {
                        DigWarningBanner(
                            message = stringResource(R.string.dig_any_rfc8482_result_notice),
                            modifier = Modifier.testTag(DigScreenTestTags.ANY_MINIMAL_RESULT_NOTICE),
                        )
                    }
                }

                // 5c. CNAME Answer Chain card
                if (result is DigResult.Success && result.cnameChain.isNotEmpty()) {
                    item(key = "dig_cname_chain") {
                        DigCnameChainCard(
                            chain = buildCnameDisplayChain(result),
                        )
                    }
                }

                // 5d. Summary / Raw dig output segmented toggle
                val showViewToggle = result is DigResult.Success ||
                    result is DigResult.NoMatchingRecords ||
                    result is DigResult.NxDomain ||
                    result is DigResult.DnsServerError

                if (showViewToggle) {
                    item(key = "dig_view_toggle") {
                        DigViewModeToggle(
                            selectedMode = viewMode,
                            onSelectMode = { viewMode = it },
                        )
                    }
                }

                // 5e. Summary grouped cards OR verbatim Raw dig output
                if (showViewToggle && viewMode == DigResultViewMode.RAW) {
                    item(key = "dig_raw_output") {
                        val typesArg = displayTypes.joinToString(" ") { it.displayName }
                        val headerCmd = "dig @$displayServer $displayFqdn $typesArg".trim()
                        val rawOutput = formatRawDigOutput(
                            result = result,
                            fqdn = displayFqdn,
                            queriedTypes = displayTypes,
                        )
                        DigRawOutputCard(
                            commandHeader = headerCmd,
                            rawOutput = rawOutput,
                        )
                    }
                } else {
                    when (result) {
                        is DigResult.Success -> {
                            val groups = buildDigAnswerGroups(result, displayTypes)
                            if (groups.isNotEmpty()) {
                                groups.forEach { group ->
                                    item(key = "dig_group_${group.typeName}") {
                                        DigRecordGroupCard(group = group)
                                    }
                                }
                            } else if (result.records.isNotEmpty()) {
                                item(key = "dig_records_fallback") {
                                    DigRawLinesFallbackCard(lines = result.records)
                                }
                            }
                        }
                        is DigResult.NoMatchingRecords -> {
                            result.queriedTypes.forEach { type ->
                                item(key = "dig_empty_group_${type.displayName}") {
                                    DigRecordGroupCard(
                                        group = DigAnswerGroup(
                                            typeName = type.displayName,
                                            records = emptyList(),
                                        ),
                                    )
                                }
                            }
                        }
                        else -> Unit
                    }
                }

                // 5f. NextStepChipsRow
                val canShowNextSteps = displayFqdn.isNotBlank() && result !is DigResult.NoNetwork
                if (canShowNextSteps) {
                    item(key = "dig_next_steps") {
                        val resolvedIp = (result as? DigResult.Success)?.let(::firstResolvedIp)
                        val pingLabel = resolvedIp?.let { stringResource(R.string.dig_next_ping_ip, it) }
                        val traceLabel = stringResource(R.string.dig_next_traceroute)
                        val curlLabel = stringResource(R.string.dig_next_curl, displayFqdn)
                        val certLabel = stringResource(R.string.dig_next_check_cert)

                        val actions = remember(resolvedIp, displayFqdn, pingLabel, traceLabel, curlLabel, certLabel) {
                            buildList {
                                if (resolvedIp != null && pingLabel != null) {
                                    add(NextStepAction(ToolId.PING, pingLabel, resolvedIp))
                                }
                                add(NextStepAction(ToolId.TRACEROUTE, traceLabel, displayFqdn))
                                add(NextStepAction(ToolId.CURL, curlLabel, "https://$displayFqdn"))
                                add(NextStepAction(ToolId.HTTPS_CERT, certLabel, displayFqdn))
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
    }

    // ── Per-query DNS server bottom sheet ────────────────────────────────────
    if (showServerSheet) {
        DigServerBottomSheet(
            currentDnsServer = uiState.dnsServer,
            globalDnsServer = uiState.globalDnsServer,
            serverSource = uiState.serverSource,
            onSelectAppSettings = {
                viewModel.selectAppSettingsDns()
                showServerSheet = false
            },
            onSelectServer = { server ->
                viewModel.onDnsServerChange(server)
                showServerSheet = false
            },
            onManageInSettings = {
                showServerSheet = false
                effectiveOpenDnsSettings()
            },
            onDismiss = { showServerSheet = false },
        )
    }

    // ── History bottom sheet (opened from TopAppBar History icon) ────────────
    if (showHistorySheet) {
        ToolHistoryBottomSheet(
            title = stringResource(R.string.dig_history_sheet_title),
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
                DigHistoryRowLeading(entry = entry)
            },
            trailingContent = { entry ->
                DigHistoryRowTrailing(
                    entry = entry,
                    isSavedAsPreset = presetState.matchesPreset(
                        DigPresetConfig(
                            server = entry.dnsServer,
                            fqdn = entry.fqdn,
                            recordTypes = entry.recordTypes,
                        ),
                    ),
                    onSavePresetClick = {
                        showHistorySheet = false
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
                )
            },
        )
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
// Supporting composables
// ─────────────────────────────────────────────────────────────────────────────

private data class Quadruple<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D,
)

@Composable
private fun localizedServerSource(source: DigServerSource): String = when (source) {
    DigServerSource.OVERRIDE -> stringResource(R.string.dig_server_source_override)
    DigServerSource.CUSTOM_DNS -> stringResource(R.string.dig_server_source_custom_dns)
    DigServerSource.DEFAULT -> stringResource(R.string.dig_server_source_default)
}

@Composable
private fun DigServerChipRow(
    effectiveServer: String,
    sourceLabel: String,
    isOverride: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val chipText = stringResource(R.string.dig_server_chip_label, effectiveServer, sourceLabel)
    val chipCd = stringResource(R.string.dig_server_chip_cd, effectiveServer, sourceLabel)
    val containerColor = if (isOverride) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surface
    }
    val contentColor = if (isOverride) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.dig_server_caption),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .widthIn(min = 48.dp)
                .clip(RoundedCornerShape(10.dp))
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .semantics(mergeDescendants = true) {
                    contentDescription = chipCd
                }
                .testTag(DigScreenTestTags.SERVER_CHIP),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier.heightIn(min = 36.dp),
                shape = RoundedCornerShape(10.dp),
                color = containerColor,
                contentColor = contentColor,
                border = if (isOverride) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Dns,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = chipText,
                        style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace),
                        fontWeight = if (isOverride) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(
                        imageVector = Icons.Filled.ExpandMore,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DigServerBottomSheet(
    currentDnsServer: String,
    globalDnsServer: String,
    serverSource: DigServerSource,
    onSelectAppSettings: () -> Unit,
    onSelectServer: (String) -> Unit,
    onManageInSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val trimmedCurrent = currentDnsServer.trim()
    val trimmedGlobal = globalDnsServer.trim()
    val isFollowingAppSettings = serverSource != DigServerSource.OVERRIDE
    val isKnownQuickPick = DIG_QUICK_DNS_SERVERS.any { it.address == trimmedCurrent }
    var customInput by rememberSaveable {
        mutableStateOf(if (!isFollowingAppSettings && !isKnownQuickPick) trimmedCurrent else "")
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.testTag(DigScreenTestTags.SERVER_SHEET),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = stringResource(R.string.dig_server_sheet_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(R.string.dig_server_sheet_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))

            val appSettingsDesc = if (trimmedGlobal.isNotEmpty()) {
                stringResource(R.string.dig_server_option_app_settings_active, trimmedGlobal)
            } else {
                stringResource(
                    R.string.dig_server_option_app_settings_default,
                    DigUiState.DEFAULT_DNS_SERVER,
                )
            }
            AccessibleRadioRow(
                selected = isFollowingAppSettings,
                onSelect = onSelectAppSettings,
                label = stringResource(R.string.dig_server_option_app_settings),
                description = appSettingsDesc,
                fillMaxWidth = true,
                modifier = Modifier.testTag(DigScreenTestTags.SERVER_OPTION_APP_SETTINGS),
            )

            DIG_QUICK_DNS_SERVERS.forEach { option ->
                AccessibleRadioRow(
                    selected = !isFollowingAppSettings && trimmedCurrent == option.address,
                    onSelect = { onSelectServer(option.address) },
                    label = stringResource(option.labelResId),
                    description = option.address,
                    fillMaxWidth = true,
                    modifier = Modifier.testTag(DigScreenTestTags.serverQuickPickTag(option.address)),
                )
            }

            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = customInput,
                    onValueChange = { customInput = it },
                    placeholder = { Text(stringResource(R.string.dig_server_custom_placeholder)) },
                    textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag(DigScreenTestTags.SERVER_CUSTOM_INPUT),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            val clean = customInput.trim()
                            if (clean.isNotEmpty()) onSelectServer(clean)
                        },
                    ),
                )
                Button(
                    onClick = {
                        val clean = customInput.trim()
                        if (clean.isNotEmpty()) onSelectServer(clean)
                    },
                    enabled = customInput.isNotBlank(),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag(DigScreenTestTags.SERVER_CUSTOM_USE_BUTTON),
                ) {
                    Text(stringResource(R.string.dig_server_btn_use))
                }
            }

            Spacer(Modifier.height(4.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            TextButton(
                onClick = onManageInSettings,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag(DigScreenTestTags.SERVER_MANAGE_LINK),
            ) {
                Text(
                    text = stringResource(R.string.dig_server_link_manage),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun DigWarningBanner(
    message: String,
    modifier: Modifier = Modifier,
) {
    val semanticColors = AppTheme.semanticColors
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = semanticColors.warningContainer,
        contentColor = semanticColors.onWarningContainer,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Warning,
                contentDescription = null,
                tint = semanticColors.onWarningContainer,
                modifier = Modifier
                    .padding(top = 1.dp)
                    .size(18.dp),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = semanticColors.onWarningContainer,
            )
        }
    }
}

@Composable
private fun DigCnameChainCard(
    chain: List<DigAnswerRecord>,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(DigScreenTestTags.CNAME_CHAIN_CARD),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.dig_cname_chain_title),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = stringResource(R.string.dig_cname_chain_steps, chain.size),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                chain.forEachIndexed { index, hop ->
                    if (index > 0) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DigTypeBadge(typeName = hop.rawTypeName.ifBlank { hop.type.displayName })
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${hop.name} → ${hop.value}",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                                softWrap = true,
                            )
                            Text(
                                text = stringResource(R.string.dig_ttl_label, hop.ttlSeconds),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        DigInlineCopyButton(
                            valueToCopy = hop.value,
                            contentDescriptionText = stringResource(R.string.dig_cd_copy_record, hop.value),
                            modifier = Modifier.testTag(DigScreenTestTags.cnameCopyButtonTag(hop.value)),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DigViewModeToggle(
    selectedMode: DigResultViewMode,
    onSelectMode: (DigResultViewMode) -> Unit,
) {
    val options = listOf(
        DigResultViewMode.SUMMARY to R.string.dig_view_summary,
        DigResultViewMode.RAW to R.string.dig_view_raw,
    )
    SingleChoiceSegmentedButtonRow(
        modifier = Modifier.fillMaxWidth(),
    ) {
        options.forEachIndexed { index, (mode, labelRes) ->
            val tag = if (mode == DigResultViewMode.SUMMARY) {
                DigScreenTestTags.VIEW_TOGGLE_SUMMARY
            } else {
                DigScreenTestTags.VIEW_TOGGLE_RAW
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
private fun DigRecordGroupCard(group: DigAnswerGroup) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(DigScreenTestTags.recordGroupCardTag(group.typeName)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DigTypeBadge(typeName = group.typeName)
                Text(
                    text = if (group.records.isNotEmpty()) {
                        stringResource(R.string.dig_records_count, group.records.size)
                    } else {
                        stringResource(R.string.dig_records_none)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            group.records.forEachIndexed { index, record ->
                if (index > 0) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (record.mxPriority != null) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ) {
                            Text(
                                text = record.mxPriority.toString(),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = record.value,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontFamily = FontFamily.Monospace,
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            softWrap = true,
                        )
                        Text(
                            text = stringResource(R.string.dig_ttl_label, record.ttlSeconds),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    DigInlineCopyButton(
                        valueToCopy = record.value,
                        contentDescriptionText = stringResource(R.string.dig_cd_copy_record, record.value),
                        modifier = Modifier.testTag(DigScreenTestTags.recordCopyButtonTag(record.value)),
                    )
                }
            }
        }
    }
}

@Composable
private fun DigRawLinesFallbackCard(lines: List<String>) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(vertical = 8.dp)) {
            lines.forEachIndexed { index, line ->
                if (index > 0) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    DigInlineCopyButton(
                        valueToCopy = line,
                        contentDescriptionText = stringResource(R.string.dig_cd_copy_record, line),
                    )
                }
            }
        }
    }
}

@Composable
private fun DigRawOutputCard(
    commandHeader: String,
    rawOutput: String,
) {
    val clipboardManager = LocalClipboardManager.current
    val snackbarHostState = LocalAppSnackbarHostState.current
    val scope = rememberCoroutineScope()
    val copiedMessage = stringResource(R.string.common_copied_value, stringResource(R.string.dig_view_raw))
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(DigScreenTestTags.RAW_OUTPUT_BLOCK),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 4.dp, top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = commandHeader,
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = {
                        clipboardManager.setText(AnnotatedString(rawOutput))
                        copied = true
                        if (snackbarHostState != null) {
                            scope.launch {
                                snackbarHostState.showSnackbar(
                                    message = copiedMessage,
                                    duration = SnackbarDuration.Short,
                                )
                            }
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag(DigScreenTestTags.RAW_COPY_BUTTON),
                ) {
                    Icon(
                        imageVector = if (copied) Icons.Filled.CheckCircle else Icons.Filled.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.dig_raw_copy_btn),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            SelectionContainer {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(12.dp),
                ) {
                    Text(
                        text = rawOutput,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

@Composable
private fun DigTypeBadge(typeName: String) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Text(
            text = typeName,
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
            ),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun DigInlineCopyButton(
    valueToCopy: String,
    contentDescriptionText: String,
    modifier: Modifier = Modifier,
) {
    val clipboardManager = LocalClipboardManager.current
    val snackbarHostState = LocalAppSnackbarHostState.current
    val scope = rememberCoroutineScope()
    val semanticColors = AppTheme.semanticColors
    val copiedMsg = stringResource(R.string.common_copied_value, valueToCopy)
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }

    IconButton(
        onClick = {
            if (valueToCopy.isNotEmpty()) {
                clipboardManager.setText(AnnotatedString(valueToCopy))
                copied = true
                if (snackbarHostState != null) {
                    scope.launch {
                        snackbarHostState.showSnackbar(
                            message = copiedMsg,
                            duration = SnackbarDuration.Short,
                        )
                    }
                }
            }
        },
        modifier = modifier.size(48.dp),
    ) {
        Icon(
            imageVector = if (copied) Icons.Filled.CheckCircle else Icons.Filled.ContentCopy,
            contentDescription = contentDescriptionText,
            tint = if (copied) semanticColors.success else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Shared history row slots (used by ToolHistoryBottomSheet & legacy test hook)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun ColumnScope.DigHistoryRowLeading(entry: DigHistoryEntry) {
    Text(
        text = entry.fqdn,
        style = MaterialTheme.typography.bodyMedium,
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.primary,
    )
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = entry.timestamp,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (entry.dnsServer.isNotBlank()) {
            Text(
                text = "@${entry.dnsServer}",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    Surface(
        shape = RoundedCornerShape(4.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f),
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
        modifier = Modifier.padding(top = 2.dp),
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

@Composable
private fun RowScope.DigHistoryRowTrailing(
    entry: DigHistoryEntry,
    isSavedAsPreset: Boolean,
    onSavePresetClick: () -> Unit,
) {
    val (statusIcon, statusTint, statusCd) = when (entry.status) {
        DigStatus.SUCCESS -> Triple(
            Icons.Filled.CheckCircle,
            AppTheme.semanticColors.success,
            stringResource(R.string.dig_status_resolved),
        )
        DigStatus.FAILED -> Triple(
            Icons.Filled.Error,
            MaterialTheme.colorScheme.error,
            stringResource(R.string.dig_status_failed),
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

/**
 * Retained internal composable for `AccessibleControlsUiTest` verification of localized status icons.
 */
@Composable
internal fun DigHistorySection(
    entries: List<DigHistoryEntry>,
    isEntryMatchedByPreset: (DigHistoryEntry) -> Boolean,
    onEntryClick: (DigHistoryEntry) -> Unit,
    onSavePresetClick: (DigHistoryEntry) -> Unit,
    onClearHistory: () -> Unit,
) {
    ToolHistoryCard(
        title = stringResource(R.string.dig_history_title),
        entries = entries,
        onClearHistory = onClearHistory,
        onEntryClick = onEntryClick,
        leadingContent = { entry -> DigHistoryRowLeading(entry) },
        trailingContent = { entry ->
            DigHistoryRowTrailing(
                entry = entry,
                isSavedAsPreset = isEntryMatchedByPreset(entry),
                onSavePresetClick = { onSavePresetClick(entry) },
            )
        },
    )
}
