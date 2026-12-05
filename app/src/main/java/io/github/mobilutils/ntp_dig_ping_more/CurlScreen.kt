package io.github.mobilutils.ntp_dig_ping_more

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Http
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay

@OptIn(ExperimentalLayoutApi::class)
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
    val headersRaw by vm.headersRaw.collectAsState()
    val userAgent by vm.userAgent.collectAsState()
    val method by vm.method.collectAsState()
    val maxTimeSec by vm.maxTimeSec.collectAsState()
    val history by vm.history.collectAsState()

    var advancedExpanded by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val isLoading = uiState is CurlUiState.Loading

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

        // ── Target field ────────────────────────────────────────────────────
        item {
            OutlinedTextField(
                value = target,
                onValueChange = vm::onTargetChange,
                label = { Text(stringResource(R.string.curl_label_target)) },
                placeholder = { Text(stringResource(R.string.curl_placeholder_target)) },
                singleLine = true,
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

        // ── Option FilterChips (no -4 or --ipv6 here; obeys global Settings) ─
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    CurlFlagCheckbox(
                        flag = stringResource(R.string.curl_opt_https),
                        description = stringResource(R.string.curl_opt_https_desc),
                        checked = https,
                        onCheckedChange = vm::onHttpsChange,
                        enabled = !isLoading,
                    )
                    CurlFlagCheckbox(
                        flag = "-v",
                        description = stringResource(R.string.curl_opt_verbose_desc),
                        checked = verbose,
                        onCheckedChange = vm::onVerboseChange,
                        enabled = !isLoading,
                    )
                    CurlFlagCheckbox(
                        flag = "-I",
                        description = stringResource(R.string.curl_opt_head_desc),
                        checked = head,
                        onCheckedChange = vm::onHeadChange,
                        enabled = !isLoading,
                    )
                    CurlFlagCheckbox(
                        flag = "-i",
                        description = stringResource(R.string.curl_opt_include_desc),
                        checked = include,
                        onCheckedChange = vm::onIncludeChange,
                        enabled = !isLoading,
                    )
                    CurlFlagCheckbox(
                        flag = "-L",
                        description = stringResource(R.string.curl_opt_location_desc),
                        checked = followRedirects,
                        onCheckedChange = vm::onFollowRedirectsChange,
                        enabled = !isLoading,
                    )
                    CurlFlagCheckbox(
                        flag = "-k",
                        description = stringResource(R.string.curl_opt_insecure_desc),
                        checked = insecure,
                        onCheckedChange = vm::onInsecureChange,
                        enabled = !isLoading,
                        isErrorTint = insecure,
                    )
                    CurlFlagCheckbox(
                        flag = "-w",
                        description = stringResource(R.string.curl_opt_timing_desc),
                        checked = timing,
                        onCheckedChange = vm::onTimingChange,
                        enabled = !isLoading,
                    )
                    CurlFlagCheckbox(
                        flag = "--compressed",
                        description = stringResource(R.string.curl_opt_compressed_desc),
                        checked = compressed,
                        onCheckedChange = vm::onCompressedChange,
                        enabled = !isLoading,
                    )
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
            }
        }

        // ── Collapsible Advanced section ────────────────────────────────────
        item {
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
                        Text(
                            text = stringResource(R.string.curl_advanced_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                        )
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
                            OutlinedTextField(
                                value = headersRaw,
                                onValueChange = vm::onHeadersRawChange,
                                label = { Text(stringResource(R.string.curl_label_headers)) },
                                placeholder = { Text(stringResource(R.string.curl_placeholder_headers)) },
                                minLines = 2,
                                maxLines = 5,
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

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedTextField(
                                    value = method,
                                    onValueChange = vm::onMethodChange,
                                    label = { Text(stringResource(R.string.curl_label_method)) },
                                    placeholder = { Text(stringResource(R.string.curl_placeholder_method)) },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                    enabled = !isLoading,
                                )
                                OutlinedTextField(
                                    value = maxTimeSec,
                                    onValueChange = vm::onMaxTimeSecChange,
                                    label = { Text(stringResource(R.string.curl_label_max_time)) },
                                    singleLine = true,
                                    modifier = Modifier.width(120.dp),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    enabled = !isLoading,
                                )
                            }
                        }
                    }
                }
            }
        }

        // ── Run / Stop button ───────────────────────────────────────────────
        item {
            Button(
                onClick = {
                    focusManager.clearFocus()
                    if (isLoading) vm.stop() else vm.run()
                },
                enabled = isLoading || target.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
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
                    onEntryClick = { entry ->
                        focusManager.clearFocus()
                        vm.selectHistoryEntry(entry)
                    },
                )
            }
        }
    }
}

@Composable
private fun CurlFlagCheckbox(
    flag: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean,
    isErrorTint: Boolean = false,
) {
    FilterChip(
        selected = checked,
        onClick = { onCheckedChange(!checked) },
        enabled = enabled,
        leadingIcon = if (checked) {
            {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = null,
                    modifier = Modifier.size(FilterChipDefaults.IconSize),
                )
            }
        } else {
            null
        },
        colors = if (isErrorTint) {
            FilterChipDefaults.filterChipColors(
                selectedContainerColor = MaterialTheme.colorScheme.errorContainer,
                selectedLabelColor = MaterialTheme.colorScheme.onErrorContainer,
                selectedLeadingIconColor = MaterialTheme.colorScheme.onErrorContainer,
            )
        } else {
            FilterChipDefaults.filterChipColors()
        },
        label = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = flag,
                    style = MaterialTheme.typography.labelLarge,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isErrorTint) {
                        MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f)
                    } else if (checked) {
                        MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        },
    )
}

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
            // Header row: status chip + duration + proxy icon + copy + share
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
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
                    )
                    if (result.proxyUsed) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_proxy),
                            contentDescription = stringResource(R.string.cd_proxy_used),
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.primary,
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
    onEntryClick: (CurlHistoryEntry) -> Unit,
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
                CurlHistoryRow(entry = entry, onClick = { onEntryClick(entry) })
            }
        }
    }
}

@Composable
private fun CurlHistoryRow(
    entry: CurlHistoryEntry,
    onClick: () -> Unit,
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
        if (entry.method.isNotBlank()) add("-X ${entry.method.trim().uppercase()}")
    }.joinToString(" ")

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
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
            val detail = listOfNotNull(
                flagsSummary.takeIf { it.isNotEmpty() },
                entry.statusLabel.takeIf { it.isNotEmpty() },
            ).joinToString(" · ")
            if (detail.isNotEmpty()) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                )
            }
        }
        if (entry.proxyUsed) {
            Spacer(Modifier.width(8.dp))
            Icon(
                painter = painterResource(id = R.drawable.ic_proxy),
                contentDescription = stringResource(R.string.cd_proxy_used),
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
