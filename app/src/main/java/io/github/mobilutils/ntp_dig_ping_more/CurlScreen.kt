package io.github.mobilutils.ntp_dig_ping_more

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import io.github.mobilutils.ntp_dig_ping_more.presets.HistoryRowPresetStarButton
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetSelectorBar
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetStarActionButton
import io.github.mobilutils.ntp_dig_ping_more.presets.ToolPresetModalsHost
import io.github.mobilutils.ntp_dig_ping_more.presets.rememberToolPresetModalState
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Http
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CurlScreen(
    vm: CurlViewModel = viewModel(factory = CurlViewModel.factory(LocalContext.current)),
) {
    val uiState by vm.uiState.collectAsState()
    val target by vm.target.collectAsState()
    val https by vm.https.collectAsState()
    val verbose by vm.verbose.collectAsState()
    val head by vm.head.collectAsState()
    val include by vm.include.collectAsState()
    val followRedirects by vm.followRedirects.collectAsState()
    val insecure by vm.insecure.collectAsState()
    val timing by vm.timing.collectAsState()
    val compressed by vm.compressed.collectAsState()
    val resolveOption by vm.resolveOption.collectAsState()
    val targetResolveError by vm.targetResolveError.collectAsState()
    val headersRaw by vm.headersRaw.collectAsState()
    val userAgent by vm.userAgent.collectAsState()
    val resolveState by vm.resolveState.collectAsState()
    val pseudoCommand by vm.pseudoCommand.collectAsState()
    val history by vm.history.collectAsState()
    val presetState by vm.presetUiState.collectAsState()
    val presetModalState = rememberToolPresetModalState()

    var advancedExpanded by remember { mutableStateOf(false) }
    var optionsExpanded by remember { mutableStateOf(false) }
    var revealHeaders by remember { mutableStateOf(false) }
    val hasSensitiveHeaders = remember(headersRaw) {
        SensitiveHeaderHelper.hasSensitiveHeader(headersRaw)
    }
    val focusManager = LocalFocusManager.current
    val isLoading = uiState is CurlUiState.Loading

    ObserveSnackbarEvents(vm.snackbarEvents)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // ── Subtitle ────────────────────────────────────────────────────────
        item {
            Text(
                text = stringResource(R.string.curl_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (presetState.presetsForFeature.isNotEmpty() || presetState.removedMdmPresetName != null) {
            item {
                PresetSelectorBar(
                    presetState = presetState,
                    enabled = !isLoading,
                    onChipClick = { preset -> presetModalState.onChipClick(preset, presetState, vm.presetController) },
                    onOpenPicker = { presetModalState.showPickerSheet = true },
                    onDismissRemovedMdmNotice = { vm.presetController.dismissRemovedMdmNotice() },
                )
            }
        }

        // ── Target field ────────────────────────────────────────────────────
        item {
            OutlinedTextField(
                value = target,
                onValueChange = vm::onTargetChange,
                label = {
                    Text(
                        stringResource(
                            if (resolveOption) R.string.curl_label_target_resolve else R.string.curl_label_target
                        )
                    )
                },
                placeholder = {
                    Text(
                        stringResource(
                            if (resolveOption) R.string.curl_placeholder_target_resolve else R.string.curl_placeholder_target
                        )
                    )
                },
                singleLine = true,
                isError = targetResolveError != null,
                supportingText = targetResolveError?.let { err ->
                    {
                        Text(
                            text = err.resolve(),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                leadingIcon = { Icon(Icons.Filled.Http, contentDescription = null) },
                trailingIcon = {
                    if (target.isNotEmpty()) {
                        IconButton(onClick = { vm.onTargetChange("") }) {
                            Icon(
                                Icons.Filled.Clear,
                                contentDescription = stringResource(R.string.common_btn_clear),
                            )
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Go,
                ),
                keyboardActions = KeyboardActions(
                    onGo = {
                        focusManager.clearFocus()
                        vm.run()
                    }
                ),
            )
        }

        // ── HTTPS switch + multi-select Options dropdown (obeys global IPv6 Settings) ─
        item {
            val activeOptionsSummary = remember(
                verbose, head, include, followRedirects, insecure, timing, compressed, resolveOption
            ) {
                buildList {
                    if (verbose) add("-v")
                    if (head) add("-I")
                    if (include) add("-i")
                    if (followRedirects) add("-L")
                    if (insecure) add("-k")
                    if (timing) add("-w")
                    if (compressed) add("--compressed")
                    if (resolveOption) add("--resolve")
                }.joinToString(", ")
            }
            val hasAnyDropdownOption = activeOptionsSummary.isNotEmpty()
            val noneLabel = stringResource(R.string.curl_options_none)

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .clickable(enabled = !isLoading) { vm.onHttpsChange(!https) }
                            .padding(vertical = 4.dp),
                    ) {
                        Switch(
                            checked = https,
                            onCheckedChange = vm::onHttpsChange,
                            enabled = !isLoading,
                        )
                        Text(
                            text = stringResource(R.string.curl_opt_https),
                            style = MaterialTheme.typography.bodyMedium,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }

                    ExposedDropdownMenuBox(
                        expanded = optionsExpanded && !isLoading,
                        onExpandedChange = { if (!isLoading) optionsExpanded = it },
                        modifier = Modifier.weight(1f),
                    ) {
                        OutlinedTextField(
                            value = activeOptionsSummary.ifEmpty { noneLabel },
                            onValueChange = {},
                            readOnly = true,
                            singleLine = true,
                            enabled = !isLoading,
                            label = { Text(stringResource(R.string.curl_options_label)) },
                            trailingIcon = {
                                ExposedDropdownMenuDefaults.TrailingIcon(
                                    expanded = optionsExpanded && !isLoading,
                                )
                            },
                            colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .menuAnchor(MenuAnchorType.PrimaryNotEditable, enabled = !isLoading),
                        )

                        ExposedDropdownMenu(
                            expanded = optionsExpanded && !isLoading,
                            onDismissRequest = { optionsExpanded = false },
                            matchTextFieldWidth = false,
                        ) {
                            DropdownMenuItem(
                                enabled = hasAnyDropdownOption,
                                onClick = { vm.clearDropdownOptions() },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Filled.Clear,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                text = {
                                    Text(
                                        text = stringResource(R.string.curl_options_clear_all),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Medium,
                                    )
                                },
                            )
                            HorizontalDivider()

                            CurlDropdownOptionItem(
                                flag = "-v",
                                description = stringResource(R.string.curl_opt_verbose_desc),
                                checked = verbose,
                                onToggle = { vm.onVerboseChange(!verbose) },
                            )
                            CurlDropdownOptionItem(
                                flag = "-I",
                                description = stringResource(R.string.curl_opt_head_desc),
                                checked = head,
                                onToggle = { vm.onHeadChange(!head) },
                            )
                            CurlDropdownOptionItem(
                                flag = "-i",
                                description = stringResource(R.string.curl_opt_include_desc),
                                checked = include,
                                onToggle = { vm.onIncludeChange(!include) },
                            )
                            CurlDropdownOptionItem(
                                flag = "-L",
                                description = stringResource(R.string.curl_opt_location_desc),
                                checked = followRedirects,
                                onToggle = { vm.onFollowRedirectsChange(!followRedirects) },
                            )
                            CurlDropdownOptionItem(
                                flag = "-k",
                                description = stringResource(R.string.curl_opt_insecure_desc),
                                checked = insecure,
                                onToggle = { vm.onInsecureChange(!insecure) },
                                isErrorTint = insecure,
                            )
                            CurlDropdownOptionItem(
                                flag = "-w",
                                description = stringResource(R.string.curl_opt_timing_desc),
                                checked = timing,
                                onToggle = { vm.onTimingChange(!timing) },
                            )
                            CurlDropdownOptionItem(
                                flag = "--compressed",
                                description = stringResource(R.string.curl_opt_compressed_desc),
                                checked = compressed,
                                onToggle = { vm.onCompressedChange(!compressed) },
                            )
                            CurlDropdownOptionItem(
                                flag = "--resolve",
                                description = stringResource(R.string.curl_opt_resolve_desc),
                                checked = resolveOption,
                                onToggle = { vm.onResolveOptionChange(!resolveOption) },
                            )
                        }
                    }
                }

                if (insecure) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(horizontal = 4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Warning,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = stringResource(R.string.curl_warning_insecure),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }

                AnimatedVisibility(visible = resolveState.effectiveRules.isNotEmpty()) {
                    ActiveResolvePill(
                        rules = resolveState.effectiveRules,
                        enabled = !isLoading,
                        onOpenAdvanced = { advancedExpanded = true },
                        onClear = vm::clearAllResolveRules,
                    )
                }
            }
        }

        // ── Collapsible Advanced section ────────────────────────────────────
        item {
            val advancedActiveCount = resolveState.activeRuleCount +
                (if (headersRaw.isNotBlank()) 1 else 0)

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                ),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { advancedExpanded = !advancedExpanded }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.curl_advanced_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium,
                            )
                            if (advancedActiveCount > 0) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                ) {
                                    Text(
                                        text = stringResource(R.string.curl_advanced_active_count, advancedActiveCount),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        }
                        Icon(
                            imageVector = if (advancedExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                            contentDescription = stringResource(
                                if (advancedExpanded) R.string.common_cd_collapse else R.string.common_cd_expand
                            ),
                        )
                    }

                    AnimatedVisibility(visible = advancedExpanded) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CurlResolveEditor(
                                resolveState = resolveState,
                                enabled = !isLoading,
                                onIpChange = vm::onResolveIpChange,
                                onToggleCustomScope = vm::onToggleResolveCustomScope,
                                onCustomHostChange = vm::onResolveCustomHostChange,
                                onCustomPortChange = vm::onResolveCustomPortChange,
                                onAddRule = vm::addCurrentResolveRule,
                                onRemoveStackedRule = vm::removeStackedResolveRule,
                                onDoneAction = {
                                    focusManager.clearFocus()
                                    if (!resolveState.isInputInvalid && target.isNotBlank()) {
                                        vm.run()
                                    }
                                },
                            )

                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.14f),
                            )

                            OutlinedTextField(
                                value = headersRaw,
                                onValueChange = vm::onHeadersRawChange,
                                label = { Text(stringResource(R.string.curl_label_headers)) },
                                placeholder = { Text(stringResource(R.string.curl_placeholder_headers)) },
                                minLines = 2,
                                maxLines = 5,
                                visualTransformation = if (hasSensitiveHeaders && !revealHeaders) {
                                    SensitiveHeaderVisualTransformation
                                } else {
                                    VisualTransformation.None
                                },
                                trailingIcon = if (hasSensitiveHeaders) {
                                    {
                                        IconButton(onClick = { revealHeaders = !revealHeaders }) {
                                            Icon(
                                                imageVector = if (revealHeaders) {
                                                    Icons.Filled.VisibilityOff
                                                } else {
                                                    Icons.Filled.Visibility
                                                },
                                                contentDescription = stringResource(
                                                    if (revealHeaders) {
                                                        R.string.curl_cd_hide_headers
                                                    } else {
                                                        R.string.curl_cd_reveal_headers
                                                    }
                                                ),
                                            )
                                        }
                                    }
                                } else {
                                    null
                                },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !isLoading,
                            )

                            OutlinedTextField(
                                value = userAgent,
                                onValueChange = vm::onUserAgentChange,
                                label = { Text(stringResource(R.string.curl_label_user_agent)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !isLoading,
                            )
                        }
                    }
                }
            }
        }

        // ── Live pseudo-command preview ─────────────────────────────────────
        if (target.isNotBlank() && pseudoCommand.isNotBlank()) {
            item {
                CurlPseudoCommandBar(command = pseudoCommand)
            }
        }

        // ── Run / Stop + Save Preset row ────────────────────────────────────
        item {
            val canSaveForm = target.isNotBlank() && !resolveState.isInputInvalid
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = {
                        focusManager.clearFocus()
                        if (isLoading) vm.stop() else vm.run()
                    },
                    enabled = isLoading || canSaveForm,
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isLoading) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                    ),
                ) {
                    if (isLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onError,
                        )
                        Spacer(Modifier.width(8.dp))
                        Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.common_btn_stop), fontWeight = FontWeight.Medium)
                    } else {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.curl_btn_run), fontWeight = FontWeight.Medium)
                    }
                }
                PresetStarActionButton(
                    presetState = presetState,
                    enabled = !isLoading && (presetState.selectedPreset != null || canSaveForm),
                    onClick = {
                        presetModalState.onStarButtonClick(
                            presetState = presetState,
                            canSaveCurrentForm = canSaveForm,
                        )
                    },
                )
            }
        }

        // ── Output card ─────────────────────────────────────────────────────
        item {
            AnimatedVisibility(
                visible = uiState is CurlUiState.Done,
                enter = fadeIn(tween(250)) + slideInVertically(tween(250)) { it / 4 },
                exit = fadeOut(tween(150)),
            ) {
                val done = uiState as? CurlUiState.Done
                if (done != null) {
                    CurlOutputCard(result = done.result)
                }
            }
        }

        // ── History card ────────────────────────────────────────────────────
        item {
            AnimatedVisibility(
                visible = history.isNotEmpty(),
                enter = fadeIn(tween(300)),
                exit = fadeOut(tween(150)),
            ) {
                CurlHistorySection(
                    entries = history,
                    isEntryMatchedByPreset = { entry ->
                        presetState.matchesPreset(vm.presetConfigFromHistory(entry))
                    },
                    onEntryClick = { entry ->
                        focusManager.clearFocus()
                        vm.selectHistoryEntry(entry)
                    },
                    onSavePresetClick = { entry ->
                        presetModalState.openHistorySaveDialog(
                            config = vm.presetConfigFromHistory(entry),
                            isIpv6 = entry.isIpv6,
                            hostOrTarget = DnsResolutionHelper.extractHostFromInput(entry.target),
                            isForcedIpv4 = entry.forceIpv4,
                        )
                    },
                )
            }
        }
    }

    ToolPresetModalsHost(
        controller = vm.presetController,
        presetState = presetState,
        currentConfig = vm::currentPresetConfiguration,
        canSaveCurrentForm = target.isNotBlank() && !resolveState.isInputInvalid,
        modalState = presetModalState,
    )
}

@Composable
private fun CurlDropdownOptionItem(
    flag: String,
    description: String,
    checked: Boolean,
    onToggle: () -> Unit,
    isErrorTint: Boolean = false,
) {
    DropdownMenuItem(
        onClick = onToggle,
        leadingIcon = {
            Checkbox(
                checked = checked,
                onCheckedChange = null,
                colors = if (isErrorTint) {
                    CheckboxDefaults.colors(
                        checkedColor = MaterialTheme.colorScheme.error,
                        uncheckedColor = MaterialTheme.colorScheme.error,
                    )
                } else {
                    CheckboxDefaults.colors()
                },
            )
        },
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = flag,
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isErrorTint) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isErrorTint) {
                        MaterialTheme.colorScheme.error.copy(alpha = 0.85f)
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CurlOutputCard(result: CurlResult) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    var copied by remember(result) { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(2000)
            copied = false
        }
    }

    val plainText = remember(result) { result.toPlainText() }
    val lineChunks = remember(result) { result.lines.chunked(150) }

    val statusText = when {
        result.curlExitCode == 0 && result.httpStatus != null -> "HTTP ${result.httpStatus}"
        result.curlExitCode != 0 -> "curl (${result.curlExitCode})"
        else -> stringResource(R.string.common_label_error)
    }
    val statusChipContainer = when {
        result.curlExitCode != 0 -> MaterialTheme.colorScheme.errorContainer
        (result.httpStatus ?: 0) >= 400 || result.tlsBypassedWarning -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.primaryContainer
    }
    val statusChipContent = when {
        result.curlExitCode != 0 -> MaterialTheme.colorScheme.onErrorContainer
        (result.httpStatus ?: 0) >= 400 || result.tlsBypassedWarning -> MaterialTheme.colorScheme.onTertiaryContainer
        else -> MaterialTheme.colorScheme.onPrimaryContainer
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Header row: status chip + duration + badges + copy + share
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                FlowRow(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        modifier = Modifier.align(Alignment.CenterVertically),
                        shape = RoundedCornerShape(8.dp),
                        color = statusChipContainer,
                    ) {
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = statusChipContent,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                    Text(
                        text = "${result.durationMs} ms",
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.CenterVertically),
                    )
                    if (result.resolveOverrideIp != null) {
                        Surface(
                            modifier = Modifier.align(Alignment.CenterVertically),
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            border = BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.28f),
                            ),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.SwapHoriz,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.size(13.dp),
                                )
                                Text(
                                    text = result.resolveOverrideIp,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    if (result.isIpv6) {
                        Ipv6Badge(
                            modifier = Modifier.align(Alignment.CenterVertically),
                            contentDescriptionText = stringResource(R.string.cd_ipv6_used),
                        )
                    } else if (result.isForcedIpv4) {
                        Ipv4Badge(
                            modifier = Modifier.align(Alignment.CenterVertically),
                            contentDescriptionText = stringResource(R.string.cd_ipv4_used),
                        )
                    }
                    if (result.proxyUsed) {
                        ProxyBadge(
                            modifier = Modifier.align(Alignment.CenterVertically),
                            size = 20.dp,
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            clipboardManager.setText(AnnotatedString(plainText))
                            copied = true
                        },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = if (copied) Icons.Filled.Check else Icons.Filled.ContentCopy,
                            contentDescription = stringResource(
                                if (copied) R.string.common_cd_copied else R.string.common_cd_copy
                            ),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(
                        onClick = {
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, plainText)
                            }
                            context.startActivity(Intent.createChooser(sendIntent, null))
                        },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Share,
                            contentDescription = stringResource(R.string.curl_cd_share),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            if (result.tlsBypassedWarning) {
                Text(
                    text = stringResource(R.string.curl_notice_tls_bypassed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            if (result.truncated) {
                Text(
                    text = stringResource(R.string.curl_notice_truncated),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surface,
            ) {
                SelectionContainer {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(12.dp),
                    ) {
                        if (lineChunks.isEmpty()) {
                            Text(
                                text = stringResource(R.string.curl_empty_output),
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            val infoColor = MaterialTheme.colorScheme.onSurfaceVariant
                            val reqColor = Color(0xFF1E88E5)
                            val respColor = Color(0xFF2E7D32)
                            val errColor = MaterialTheme.colorScheme.error
                            val timingColor = MaterialTheme.colorScheme.tertiary
                            val bodyColor = MaterialTheme.colorScheme.onSurface

                            lineChunks.forEach { chunk ->
                                val annotated = remember(chunk, infoColor, errColor, timingColor, bodyColor) {
                                    buildAnnotatedString {
                                        chunk.forEachIndexed { idx, line ->
                                            val lineColor = when (line.kind) {
                                                CurlLineKind.INFO -> infoColor
                                                CurlLineKind.REQ -> reqColor
                                                CurlLineKind.RESP -> respColor
                                                CurlLineKind.ERROR -> errColor
                                                CurlLineKind.TIMING -> timingColor
                                                CurlLineKind.BODY -> bodyColor
                                            }
                                            withStyle(SpanStyle(color = lineColor)) {
                                                append(line.text)
                                            }
                                            if (idx < chunk.lastIndex) append('\n')
                                        }
                                    }
                                }
                                Text(
                                    text = annotated,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CurlHistorySection(
    entries: List<CurlHistoryEntry>,
    isEntryMatchedByPreset: (CurlHistoryEntry) -> Boolean,
    onEntryClick: (CurlHistoryEntry) -> Unit,
    onSavePresetClick: (CurlHistoryEntry) -> Unit,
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.History,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.curl_history_title),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.15f))

            entries.forEachIndexed { index, entry ->
                if (index > 0) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.10f))
                }
                CurlHistoryRow(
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
private fun CurlHistoryRow(
    entry: CurlHistoryEntry,
    isSavedAsPreset: Boolean,
    onClick: () -> Unit,
    onSavePresetClick: () -> Unit,
) {
    val scheme = if (entry.https) "https://" else "http://"
    val flagsSummary = buildList {
        if (entry.verbose) add("-v")
        if (entry.head) add("-I")
        if (entry.include) add("-i")
        if (entry.followRedirects) add("-L")
        if (entry.insecure) add("-k")
        if (entry.timing) add("-w")
        if (entry.compressed) add("--compressed")
        if (entry.resolveOption) {
            add("--resolve")
        } else {
            entry.resolveRules.forEach { add("--resolve $it") }
        }
    }.joinToString(" ")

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
            Text(
                text = "$scheme${entry.target}",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary,
            )
            if (flagsSummary.isNotEmpty()) {
                Text(
                    text = flagsSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        HistoryContextBadges(
            isIpv6 = entry.isIpv6,
            isProxyfied = entry.proxyUsed,
            isForcedIpv4 = entry.forceIpv4,
        )
        if (entry.statusLabel.isNotBlank()) {
            val isFailure = entry.statusLabel.startsWith("curl (") || entry.statusLabel == "Error"
            val httpCode = entry.statusLabel.removePrefix("HTTP ").toIntOrNull()
            val chipContainer = when {
                isFailure -> MaterialTheme.colorScheme.errorContainer
                (httpCode ?: 0) >= 400 -> MaterialTheme.colorScheme.tertiaryContainer
                else -> MaterialTheme.colorScheme.primaryContainer
            }
            val chipContent = when {
                isFailure -> MaterialTheme.colorScheme.onErrorContainer
                (httpCode ?: 0) >= 400 -> MaterialTheme.colorScheme.onTertiaryContainer
                else -> MaterialTheme.colorScheme.onPrimaryContainer
            }
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = chipContainer,
            ) {
                Text(
                    text = entry.statusLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = chipContent,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
        HistoryRowPresetStarButton(
            isSavedAsPreset = isSavedAsPreset,
            onClick = onSavePresetClick,
        )
    }
}

@Composable
private fun ActiveResolvePill(
    rules: List<CurlResolveRule>,
    enabled: Boolean,
    onOpenAdvanced: () -> Unit,
    onClear: () -> Unit,
) {
    val first = rules.firstOrNull() ?: return
    val baseLabel = stringResource(R.string.curl_resolve_active_pill_prefix, first.toCliSpec())
    val fullLabel = if (rules.size > 1) {
        stringResource(R.string.curl_resolve_active_pill_more, baseLabel, rules.size - 1)
    } else {
        baseLabel
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onOpenAdvanced),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.22f),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.SwapHoriz,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = fullLabel,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = onClear,
                enabled = enabled,
                modifier = Modifier.size(30.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = stringResource(R.string.curl_resolve_cd_clear),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun CurlResolveEditor(
    resolveState: CurlResolveUiState,
    enabled: Boolean,
    onIpChange: (String) -> Unit,
    onToggleCustomScope: () -> Unit,
    onCustomHostChange: (String) -> Unit,
    onCustomPortChange: (String) -> Unit,
    onAddRule: () -> Unit,
    onRemoveStackedRule: (CurlResolveRule) -> Unit,
    onDoneAction: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.curl_resolve_section_title),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (resolveState.draftRule != null) {
                TextButton(
                    onClick = onAddRule,
                    enabled = enabled,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.curl_resolve_btn_add_rule),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }

        if (resolveState.stackedRules.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                resolveState.stackedRules.forEach { rule ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f),
                        ),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${rule.host}:${rule.port} \u2192 ${rule.addresses.joinToString(",")}",
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = { onRemoveStackedRule(rule) },
                                enabled = enabled,
                                modifier = Modifier.size(28.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = stringResource(R.string.curl_resolve_cd_remove_rule),
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        if (!resolveState.isCustomScope) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    modifier = Modifier.clickable(enabled = enabled, onClick = onToggleCustomScope),
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "${resolveState.autoHost}:${resolveState.autoPort}",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Icon(
                            imageVector = Icons.Filled.Edit,
                            contentDescription = stringResource(R.string.curl_resolve_cd_edit_scope),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
            Text(
                text = stringResource(
                    R.string.curl_resolve_auto_scope_hint,
                    resolveState.autoHost,
                    resolveState.autoPort,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    OutlinedTextField(
                        value = resolveState.customHost,
                        onValueChange = onCustomHostChange,
                        label = { Text(stringResource(R.string.curl_resolve_label_host)) },
                        singleLine = true,
                        enabled = enabled,
                        isError = resolveState.validationErrorRes == R.string.curl_resolve_error_invalid_host,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Next,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = resolveState.customPort,
                        onValueChange = onCustomPortChange,
                        label = { Text(stringResource(R.string.curl_resolve_label_port)) },
                        singleLine = true,
                        enabled = enabled,
                        isError = resolveState.validationErrorRes == R.string.curl_resolve_error_invalid_port,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Next,
                        ),
                        modifier = Modifier.width(92.dp),
                    )
                }
                TextButton(
                    onClick = onToggleCustomScope,
                    enabled = enabled,
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                ) {
                    Text(
                        text = stringResource(R.string.curl_resolve_custom_scope_reset),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }

        OutlinedTextField(
            value = resolveState.quickIpInput,
            onValueChange = onIpChange,
            label = { Text(stringResource(R.string.curl_resolve_label_ip)) },
            placeholder = { Text(stringResource(R.string.curl_resolve_placeholder_ip)) },
            singleLine = true,
            enabled = enabled,
            isError = resolveState.isInputInvalid,
            trailingIcon = {
                if (resolveState.quickIpInput.isNotEmpty()) {
                    IconButton(
                        onClick = { onIpChange("") },
                        enabled = enabled,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Clear,
                            contentDescription = stringResource(R.string.common_btn_clear),
                        )
                    }
                }
            },
            supportingText = when {
                resolveState.validationErrorRes != null -> {
                    {
                        val msg = if (resolveState.validationErrorArg != null) {
                            stringResource(resolveState.validationErrorRes, resolveState.validationErrorArg)
                        } else {
                            stringResource(resolveState.validationErrorRes)
                        }
                        Text(
                            text = msg,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                resolveState.hasScopeMismatchWarning -> {
                    {
                        Text(
                            text = stringResource(
                                R.string.curl_resolve_warning_mismatch,
                                resolveState.autoHost,
                                resolveState.autoPort,
                            ),
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                }
                else -> null
            },
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Go,
            ),
            keyboardActions = KeyboardActions(onGo = { onDoneAction() }),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private object SensitiveHeaderVisualTransformation : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val masked = SensitiveHeaderHelper.maskRawHeadersInPlace(text.text)
        return TransformedText(AnnotatedString(masked), OffsetMapping.Identity)
    }
}

@Composable
private fun CurlPseudoCommandBar(command: String) {
    val clipboardManager = LocalClipboardManager.current
    val maskedCommand = remember(command) { SensitiveHeaderHelper.maskCurlCommand(command) }
    val hasSensitive = maskedCommand != command
    var revealCommand by remember { mutableStateOf(false) }
    val effectiveCommand = if (hasSensitive && !revealCommand) maskedCommand else command
    var copied by remember(effectiveCommand) { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(2000)
            copied = false
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.16f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.curl_pseudo_cmd_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (hasSensitive) {
                        IconButton(
                            onClick = { revealCommand = !revealCommand },
                            modifier = Modifier.size(30.dp),
                        ) {
                            Icon(
                                imageVector = if (revealCommand) {
                                    Icons.Filled.VisibilityOff
                                } else {
                                    Icons.Filled.Visibility
                                },
                                contentDescription = stringResource(
                                    if (revealCommand) {
                                        R.string.curl_cd_hide_headers
                                    } else {
                                        R.string.curl_cd_reveal_headers
                                    }
                                ),
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            clipboardManager.setText(AnnotatedString(effectiveCommand))
                            copied = true
                        },
                        modifier = Modifier.size(30.dp),
                    ) {
                        Icon(
                            imageVector = if (copied) Icons.Filled.Check else Icons.Filled.ContentCopy,
                            contentDescription = stringResource(
                                if (copied) R.string.common_cd_copied else R.string.common_cd_copy
                            ),
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
            SelectionContainer {
                Text(
                    text = effectiveCommand,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(end = 6.dp),
                )
            }
        }
    }
}
