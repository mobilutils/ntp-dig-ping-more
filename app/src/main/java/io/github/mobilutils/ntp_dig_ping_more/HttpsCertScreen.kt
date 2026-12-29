package io.github.mobilutils.ntp_dig_ping_more

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import io.github.mobilutils.ntp_dig_ping_more.presets.HistoryRowPresetStarButton
import io.github.mobilutils.ntp_dig_ping_more.presets.HttpsCertPresetConfig
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetSelectorBar
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetStarActionButton
import io.github.mobilutils.ntp_dig_ping_more.presets.ToolPresetModalsHost
import io.github.mobilutils.ntp_dig_ping_more.presets.rememberToolPresetModalState
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay

// ─────────────────────────────────────────────────────────────────────────────
// Root screen
// ─────────────────────────────────────────────────────────────────────────────

@Composable
fun HttpsCertScreen(
    vm: HttpsCertViewModel = viewModel(
        factory = HttpsCertViewModel.factory(LocalContext.current)
    ),
) {
    val uiState      by vm.uiState.collectAsState()
    val host         by vm.host.collectAsState()
    val port         by vm.port.collectAsState()
    val history      by vm.history.collectAsState()
    val presetState  by vm.presetUiState.collectAsState()
    val presetModalState = rememberToolPresetModalState()
    val focusManager = LocalFocusManager.current

    ObserveSnackbarEvents(vm.snackbarEvents)

    LazyColumn(
        modifier            = Modifier.fillMaxSize(),
        contentPadding      = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // ── Description ────────────────────────────────────────────────
        item {
            Text(
                text  = stringResource(R.string.https_cert_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (presetState.presetsForFeature.isNotEmpty() || presetState.removedMdmPresetName != null) {
            item {
                PresetSelectorBar(
                    presetState = presetState,
                    enabled = uiState !is HttpsCertUiState.Loading,
                    onChipClick = { preset -> presetModalState.onChipClick(preset, presetState, vm.presetController) },
                    onOpenPicker = { presetModalState.showPickerSheet = true },
                    onDismissRemovedMdmNotice = { vm.presetController.dismissRemovedMdmNotice() },
                )
            }
        }

        // ── Input row ──────────────────────────────────────────────────
        item {
            Row(
                modifier              = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment     = Alignment.Top,
            ) {
                OutlinedTextField(
                    value         = host,
                    onValueChange = vm::onHostChange,
                    label         = { Text(stringResource(R.string.https_cert_label_host)) },
                    placeholder   = { Text(stringResource(R.string.https_cert_placeholder_host)) },
                    singleLine    = true,
                    modifier      = Modifier.weight(1f),
                    leadingIcon   = { Icon(Icons.Filled.Lock, contentDescription = null) },
                    trailingIcon  = {
                        if (host.isNotEmpty()) {
                            IconButton(onClick = { vm.onHostChange("") }) {
                                Icon(Icons.Filled.Clear, contentDescription = stringResource(R.string.https_cert_cd_clear_host))
                            }
                        }
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction    = ImeAction.Next,
                    ),
                    isError = uiState is HttpsCertUiState.Error,
                )
                OutlinedTextField(
                    value         = port,
                    onValueChange = vm::onPortChange,
                    label         = { Text(stringResource(R.string.common_label_port)) },
                    placeholder   = { Text(stringResource(R.string.common_placeholder_port_443)) },
                    singleLine    = true,
                    modifier      = Modifier.width(90.dp),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction    = ImeAction.Go,
                    ),
                    keyboardActions = KeyboardActions(
                        onGo = {
                            focusManager.clearFocus()
                            vm.fetchCert()
                        }
                    ),
                )
            }
        }

        // ── Fetch + Save Preset row ────────────────────────────────────
        item {
            val isLoading = uiState is HttpsCertUiState.Loading
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick  = {
                        focusManager.clearFocus()
                        if (isLoading) vm.reset() else vm.fetchCert()
                    },
                    enabled  = isLoading || host.isNotBlank(),
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp),
                    shape  = RoundedCornerShape(12.dp),
                    colors = if (isLoading) {
                        ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    } else {
                        ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                    },
                ) {
                    if (isLoading) {
                        CircularProgressIndicator(
                            modifier    = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color       = MaterialTheme.colorScheme.onError,
                        )
                        Spacer(Modifier.width(8.dp))
                        Icon(
                            Icons.Filled.Stop,
                            contentDescription = stringResource(R.string.common_cd_stop),
                            modifier           = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.common_btn_stop), fontWeight = FontWeight.Medium)
                    } else {
                        Icon(
                            Icons.Filled.Lock,
                            contentDescription = null,
                            modifier           = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.https_cert_btn_fetch), fontWeight = FontWeight.Medium)
                    }
                }
                PresetStarActionButton(
                    presetState = presetState,
                    enabled = !isLoading && (presetState.selectedPreset != null || host.isNotBlank()),
                    onClick = {
                        presetModalState.onStarButtonClick(
                            presetState = presetState,
                            canSaveCurrentForm = host.isNotBlank(),
                        )
                    },
                )
            }
        }

        // ── Results ────────────────────────────────────────────────────
        item {
            AnimatedVisibility(
                visible = uiState is HttpsCertUiState.Success ||
                          uiState is HttpsCertUiState.PartialSuccess ||
                          uiState is HttpsCertUiState.Error,
                enter   = fadeIn(tween(300)) + slideInVertically(tween(300)) { it / 3 },
                exit    = fadeOut(tween(200)),
            ) {
                when (val state = uiState) {
                    is HttpsCertUiState.Success        -> CertResultContent(info = state.info, chain = listOf(state.info), warning = null, isProxyfied = state.isProxyfied, isIpv6 = state.isIpv6, isForcedIpv4 = state.isForcedIpv4, onRetry = { vm.fetchCert() })
                    is HttpsCertUiState.PartialSuccess -> CertResultContent(info = state.chain.first(), chain = state.chain, warning = state.warningMessage.resolve(), isProxyfied = state.isProxyfied, isIpv6 = state.isIpv6, isForcedIpv4 = state.isForcedIpv4, onRetry = { vm.fetchCert() })
                    is HttpsCertUiState.Error          -> CertErrorCard(message = state.message.resolve(), isProxyfied = state.isProxyfied, isIpv6 = state.isIpv6, isForcedIpv4 = state.isForcedIpv4, onRetry = { vm.fetchCert() })
                    else                               -> {}
                }
            }
        }

        // ── History ────────────────────────────────────────────────────
        item {
            AnimatedVisibility(
                visible = history.isNotEmpty(),
                enter   = fadeIn(tween(400)),
                exit    = fadeOut(tween(200)),
            ) {
                HttpsCertHistorySection(
                    entries      = history,
                    isEntryMatchedByPreset = { entry ->
                        presetState.matchesPreset(HttpsCertPresetConfig(host = entry.host, port = entry.port))
                    },
                    onEntryClick = { entry ->
                        focusManager.clearFocus()
                        vm.selectHistoryEntry(entry)
                    },
                    onSavePresetClick = { entry ->
                        presetModalState.openHistorySaveDialog(
                            config = HttpsCertPresetConfig(host = entry.host, port = entry.port),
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
        canSaveCurrentForm = host.isNotBlank(),
        modalState = presetModalState,
    )
}

// ─────────────────────────────────────────────────────────────────────────────
// Full certificate content (used for both Success and PartialSuccess)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
internal fun CertResultContent(
    info:    CertificateInfo,
    chain:   List<CertificateInfo>,
    warning: String?,
    isProxyfied: Boolean = false,
    isIpv6: Boolean = false,
    isForcedIpv4: Boolean = false,
    onRetry: () -> Unit,
) {
    val clipboardManager = LocalClipboardManager.current
     // Track copy state per key string (fingerprints, SANs) with 2-second auto-reset
    val copiedKeys = remember { mutableStateMapOf<String, Boolean>() }

    fun copyToClipboard(key: String, value: String) {
        clipboardManager.setText(AnnotatedString(value))
        copiedKeys[key] = true
     }

     // Auto-reset each copied state after 2 seconds
    val currentlyCopied = copiedKeys.filter { it.value }.keys.toList()
    currentlyCopied.forEach { key ->
        LaunchedEffect(key) {
            delay(2_000)
            copiedKeys[key] = false
         }
     }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {

        // ── Validity / expiry chip ─────────────────────────────────────
        ValidityChip(info = info, trustWarning = warning)

        // ── Warning banner (expired / untrusted) ───────────────────────
        if (warning != null) {
            WarningBanner(message = warning)
        }

         // ── Chain depth indicator (only when chain has multiple certs) ──
        if (chain.size > 1) {
            ChainDepthBanner(depth = chain.size)
         }

         // ── Leaf cert (index 0) ────────────────────────────────────────
         // ── Subject ───────────────────────────────────────────────────
        CertSection(
            title = stringResource(R.string.https_cert_section_subject),
            icon = Icons.Filled.Badge,
            trailing = if (isIpv6 || isForcedIpv4 || isProxyfied) {
                {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (isIpv6) {
                            Ipv6Badge(contentDescriptionText = stringResource(R.string.cd_ipv6_used))
                        } else if (isForcedIpv4) {
                            Ipv4Badge(contentDescriptionText = stringResource(R.string.cd_ipv4_used))
                        }
                        if (isProxyfied) {
                            ProxyBadge(size = 22.dp)
                        }
                    }
                }
            } else null,
        ) {
            DnRows(info.subject)
         }

         // ── Issuer ────────────────────────────────────────────────────
        CertSection(title = stringResource(R.string.https_cert_section_issuer), icon = Icons.Filled.AccountBalance) {
            DnRows(info.issuer)
         }

         // ── Validity period ───────────────────────────────────────────
        CertSection(title = stringResource(R.string.https_cert_section_validity), icon = Icons.Filled.DateRange) {
            CertRow(label = stringResource(R.string.https_cert_label_not_before), value = info.notBefore)
            Spacer(Modifier.height(6.dp))
            CertRow(label = stringResource(R.string.https_cert_label_not_after),  value = info.notAfter)
         }

         // ── Public key ────────────────────────────────────────────────
        CertSection(title = stringResource(R.string.https_cert_section_public_key), icon = Icons.Filled.Key) {
            CertRow(label = stringResource(R.string.https_cert_label_algorithm), value = info.keyAlgorithm)
            if (info.keySize > 0) {
                Spacer(Modifier.height(6.dp))
                CertRow(
                    label = stringResource(R.string.https_cert_label_key_size),
                    value = stringResource(R.string.https_cert_label_key_size_bits, info.keySize),
                )
             }
         }

         // ── Certificate metadata ───────────────────────────────────────
        CertSection(title = stringResource(R.string.https_cert_section_cert_info), icon = Icons.Filled.Info) {
            CertRow(
                label = stringResource(R.string.https_cert_label_version),
                value = stringResource(R.string.https_cert_label_version_value, info.version),
            )
            Spacer(Modifier.height(6.dp))
            CertRow(label = stringResource(R.string.https_cert_label_serial_number),       value = info.serialNumber)
            Spacer(Modifier.height(6.dp))
            CertRow(label = stringResource(R.string.https_cert_label_sig_algorithm),       value = info.signatureAlgorithm)
            Spacer(Modifier.height(6.dp))
            CertRow(
                label = stringResource(R.string.https_cert_label_chain_depth),
                value = stringResource(R.string.https_cert_label_chain_depth_value, info.chainDepth),
            )
            info.resolvedIp?.let { ip ->
                Spacer(Modifier.height(6.dp))
                CertRow(label = stringResource(R.string.common_label_resolved_ip), value = ip)
            }
         }

         // ── Subject Alternative Names ──────────────────────────────────
        if (info.subjectAltNames.isNotEmpty()) {
            CertSection(title = stringResource(R.string.https_cert_san_section_title, info.subjectAltNames.size), icon = Icons.Filled.Public) {
                info.subjectAltNames.forEachIndexed { index, san ->
                    if (index > 0) Spacer(Modifier.height(4.dp))
                    CopyableRow(
                        label     = san.type,
                        value     = san.value,
                        copied    = copiedKeys[san.value] == true,
                        onCopy    = { copyToClipboard(san.value, san.value) },
                     )
                 }
             }
         }

         // ── Fingerprints ───────────────────────────────────────────────
        CertSection(title = stringResource(R.string.https_cert_section_fingerprints), icon = Icons.Filled.Fingerprint) {
            CopyableRow(
                label   = stringResource(R.string.https_cert_label_sha256),
                value   = info.sha256Fingerprint,
                copied = copiedKeys["sha256"] == true,
                onCopy = { copyToClipboard("sha256", info.sha256Fingerprint) },
             )
            Spacer(Modifier.height(8.dp))
            CopyableRow(
                label   = stringResource(R.string.https_cert_label_sha1),
                value   = info.sha1Fingerprint,
                copied = copiedKeys["sha1"] == true,
                onCopy = { copyToClipboard("sha1", info.sha1Fingerprint) },
             )
         }

         // ── Additional chain certificates (intermediate / root) ─────────
        if (chain.size > 1) {
            CollapsibleChainSection(
                chain = chain.drop(1),
                copiedKeys = copiedKeys,
                onCopy = ::copyToClipboard,
            )
         }

         // ── Re-check button ────────────────────────────────────────────
        OutlinedButton(
            onClick   = onRetry,
            modifier = Modifier.fillMaxWidth(),
            shape     = RoundedCornerShape(10.dp),
         ) {
            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.https_cert_btn_recheck))
         }
     }
}


// ─────────────────────────────────────────────────────────────────────────────

// ─────────────────────────────────────────────────────────────────────────────
// Chain depth banner
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun ChainDepthBanner(depth: Int) {
    Card(
        modifier   = Modifier.fillMaxWidth(),
        shape      = RoundedCornerShape(12.dp),
        colors     = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        elevation  = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Row(
            modifier           = Modifier.padding(10.dp),
            verticalAlignment  = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector         = Icons.Filled.Info,
                contentDescription = null,
                tint                = MaterialTheme.colorScheme.primary,
                modifier            = Modifier.size(16.dp),
            )
            Text(
                text        = stringResource(R.string.https_cert_chain_depth_banner, depth),
                style       = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color       = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Collapsible chain section (intermediate + root certs)
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun CollapsibleChainSection(
    chain:      List<CertificateInfo>,
    copiedKeys: Map<String, Boolean>,
    onCopy:     (key: String, value: String) -> Unit,
) {
    // One expanded state per chain cert index (relative to drop(1))
    val expandedStates = remember(chain) {
        mutableStateMapOf<Int, Boolean>().apply {
            chain.indices.forEach { put(it, true) }
        }
    }

    Card(
        modifier   = Modifier.fillMaxWidth(),
        shape      = RoundedCornerShape(16.dp),
        colors     = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        elevation  = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment      = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier           = Modifier
                        .size(32.dp)
                        .background(
                            color   = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                            shape   = CircleShape,
                        ),
                    contentAlignment   = Alignment.Center,
                ) {
                    Icon(
                        imageVector         = Icons.Filled.Fingerprint,
                        contentDescription = null,
                        tint                = MaterialTheme.colorScheme.primary,
                        modifier            = Modifier.size(16.dp),
                    )
                }
                Text(
                    text        = stringResource(R.string.https_cert_chain_section_title, chain.size),
                    style       = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color       = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.15f))
            Spacer(Modifier.height(10.dp))

            chain.forEachIndexed { idx, cert ->
                if (idx > 0) Spacer(Modifier.height(12.dp))

                val isExpanded = expandedStates[idx] ?: true
                val label = when {
                    idx == chain.size - 1 -> stringResource(R.string.https_cert_chain_label_root)
                    else                  -> stringResource(R.string.https_cert_chain_label_intermediate, idx + 1)
                }

                CollapsibleCertEntry(
                    label      = label,
                    cert       = cert,
                    isExpanded = isExpanded,
                    onToggle   = { expandedStates[idx] = !isExpanded },
                    copiedKeys = copiedKeys,
                    onCopy     = onCopy,
                )
            }
        }
    }
}

@Composable
private fun CollapsibleCertEntry(
    label:      String,
    cert:       CertificateInfo,
    isExpanded: Boolean,
    onToggle:   () -> Unit,
    copiedKeys: Map<String, Boolean>,
    onCopy:     (key: String, value: String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(vertical = 4.dp),
    ) {
        // Header row (always visible)
        Row(
            modifier           = Modifier.fillMaxWidth(),
            verticalAlignment  = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text        = label,
                style       = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color       = MaterialTheme.colorScheme.primary,
            )
            Icon(
                imageVector         = if (isExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                contentDescription = if (isExpanded) stringResource(R.string.common_cd_collapse) else stringResource(R.string.common_cd_expand),
                tint                = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier            = Modifier.size(20.dp),
            )
        }

        AnimatedVisibility(visible = isExpanded) {
            val noneLabel = stringResource(R.string.https_cert_dn_none)
            val sha256Key = "sha256_${cert.chainPosition}"
            Column(modifier = Modifier.padding(top = 4.dp)) {
                CertRow(label = stringResource(R.string.https_cert_chain_label_subject), value = dnToString(cert.subject, noneLabel))
                Spacer(Modifier.height(4.dp))
                CertRow(label = stringResource(R.string.https_cert_chain_label_issuer), value = dnToString(cert.issuer, noneLabel))
                Spacer(Modifier.height(4.dp))
                CertRow(
                    label = stringResource(R.string.https_cert_chain_label_valid),
                    value = stringResource(R.string.https_cert_chain_validity_range, cert.notBefore, cert.notAfter),
                )
                Spacer(Modifier.height(4.dp))
                CopyableRow(
                    label  = stringResource(R.string.https_cert_label_sha256),
                    value  = cert.sha256Fingerprint,
                    copied = copiedKeys[sha256Key] == true,
                    onCopy = { onCopy(sha256Key, cert.sha256Fingerprint) },
                )
            }
        }
    }
}

private fun dnToString(dn: DistinguishedName, noneLabel: String): String {
    val parts = listOfNotNull(
        dn.cn?.let { "CN=$it" },
        dn.o?.let { ", O=$it" },
        dn.ou?.let { ", OU=$it" },
        dn.c?.let { ", C=$it" },
    )
    return parts.joinToString("").ifEmpty { noneLabel }
}

// Validity chip
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun ValidityChip(info: CertificateInfo, trustWarning: String?) {
    val isDarkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val (bgColor, contentColor, icon, label) = when {
        // Trust issues always override to "Invalid" in red
        trustWarning != null -> Quad(
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
            Icons.Filled.Error,
            stringResource(R.string.https_cert_validity_invalid),
        )
        info.validityStatus == CertValidityStatus.VALID -> Quad(
            if (isDarkTheme) Color(0xFF1B5E20) else Color(0xFFE8F5E9),
            if (isDarkTheme) Color(0xFFC8E6C9) else Color(0xFF1B5E20),
            Icons.Filled.CheckCircle,
            if (info.daysUntilExpiry > 365) {
                stringResource(R.string.https_cert_validity_valid)
            } else {
                stringResource(R.string.https_cert_validity_valid_expiring, info.daysUntilExpiry)
            },
        )
        info.validityStatus == CertValidityStatus.EXPIRING_SOON -> Quad(
            if (isDarkTheme) Color(0xFF5D2A00) else Color(0xFFFFF3E0),
            if (isDarkTheme) Color(0xFFFFCC80) else Color(0xFFBF360C),
            Icons.Filled.Warning,
            stringResource(R.string.https_cert_validity_expiring_soon, info.daysUntilExpiry),
        )
        else -> Quad(
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
            Icons.Filled.Error,
            stringResource(R.string.https_cert_validity_expired, -info.daysUntilExpiry),
        )
    }

    Surface(
        shape = RoundedCornerShape(50.dp),
        color = bgColor,
     ) {
        Row(
            modifier           = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector        = icon,
                contentDescription = null,
                tint               = contentColor,
                modifier           = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text       = label,
                style      = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color      = contentColor,
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Warning banner
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun WarningBanner(message: String) {
    val isDarkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val containerColor = if (isDarkTheme) Color(0xFF4A2500) else Color(0xFFFFF8E1)
    val iconTint = if (isDarkTheme) Color(0xFFFFB74D) else Color(0xFFBF360C)
    val textColor = if (isDarkTheme) Color(0xFFFFE0B2) else Color(0xFF4E2600)
    Card(
        modifier  = Modifier.fillMaxWidth(),
        shape     = RoundedCornerShape(12.dp),
        colors    = CardDefaults.cardColors(containerColor = containerColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Row(
            modifier          = Modifier.padding(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector        = Icons.Filled.Warning,
                contentDescription = stringResource(R.string.https_cert_cd_warning),
                tint               = iconTint,
                modifier           = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text  = message,
                style = MaterialTheme.typography.bodySmall,
                color = textColor,
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Section card
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun CertSection(
    title:   String,
    icon:    ImageVector,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Card(
        modifier  = Modifier.fillMaxWidth(),
        shape     = RoundedCornerShape(16.dp),
        colors    = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            // Section header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment     = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier          = Modifier
                        .size(32.dp)
                        .background(
                            color  = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                            shape  = CircleShape,
                        ),
                    contentAlignment  = Alignment.Center,
                ) {
                    Icon(
                        imageVector        = icon,
                        contentDescription = null,
                        tint               = MaterialTheme.colorScheme.primary,
                        modifier           = Modifier.size(16.dp),
                    )
                }
                Text(
                    text       = title,
                    style      = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color      = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (trailing != null) {
                    Spacer(Modifier.weight(1f))
                    trailing()
                }
            }

            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.15f))
            Spacer(Modifier.height(10.dp))

            content()
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Row helpers
// ─────────────────────────────────────────────────────────────────────────────

/** A label + monospace value row. */
@Composable
private fun CertRow(label: String, value: String) {
    Row(
        modifier              = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment     = Alignment.Top,
    ) {
        Text(
            text     = label,
            style    = MaterialTheme.typography.bodySmall,
            color    = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.9f),
        )
        Text(
            text       = value,
            style      = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            fontWeight = FontWeight.Medium,
            modifier   = Modifier.weight(1.6f),
        )
    }
}

/** Distinguished Name rows — skips null fields. */
@Composable
private fun DnRows(dn: DistinguishedName) {
    val fields = listOfNotNull(
        dn.cn?.let { "CN" to it },
        dn.o?.let  { "O"  to it },
        dn.ou?.let { "OU" to it },
        dn.c?.let  { "C"  to it },
    )
    if (fields.isEmpty()) {
        Text(
            text  = stringResource(R.string.https_cert_dn_none),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
        )
    } else {
        fields.forEachIndexed { index, (label, value) ->
            if (index > 0) Spacer(Modifier.height(6.dp))
            CertRow(label = label, value = value)
        }
    }
}

/** A row with a value that can be copied to the clipboard. */
@Composable
private fun CopyableRow(
    label:  String,
    value:  String,
    copied: Boolean,
    onCopy: () -> Unit,
) {
    Row(
        modifier          = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text  = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text       = value,
                style      = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                fontWeight = FontWeight.Medium,
            )
        }
        IconButton(
            onClick  = onCopy,
            modifier = Modifier.size(36.dp),
        ) {
            Icon(
                imageVector        = if (copied) Icons.Filled.CheckCircle else Icons.Filled.ContentCopy,
                contentDescription = if (copied) stringResource(R.string.common_cd_copied) else stringResource(R.string.common_cd_copy),
                tint               = if (copied) MaterialTheme.colorScheme.secondary
                                     else        MaterialTheme.colorScheme.onSurfaceVariant,
                modifier           = Modifier.size(18.dp),
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Error card
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun CertErrorCard(
    message: String,
    isProxyfied: Boolean = false,
    isIpv6: Boolean = false,
    isForcedIpv4: Boolean = false,
    onRetry: () -> Unit,
) {
    Card(
        modifier  = Modifier.fillMaxWidth(),
        shape     = RoundedCornerShape(16.dp),
        colors    = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector        = Icons.Filled.Error,
                    contentDescription = stringResource(R.string.https_cert_cd_error),
                    tint               = MaterialTheme.colorScheme.error,
                    modifier           = Modifier.size(32.dp),
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text       = stringResource(R.string.https_cert_error_title),
                        style      = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color      = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    Text(
                        text  = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.8f),
                    )
                }
                if (isIpv6 || isForcedIpv4 || isProxyfied) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (isIpv6) {
                            Ipv6Badge(contentDescriptionText = stringResource(R.string.cd_ipv6_used))
                        } else if (isForcedIpv4) {
                            Ipv4Badge(contentDescriptionText = stringResource(R.string.cd_ipv4_used))
                        }
                        if (isProxyfied) {
                            ProxyBadge(tint = MaterialTheme.colorScheme.error, size = 24.dp)
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            OutlinedButton(
                onClick  = onRetry,
                modifier = Modifier.fillMaxWidth(),
                shape    = RoundedCornerShape(10.dp),
                colors   = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                ),
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.common_btn_retry))
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// History section
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun HttpsCertHistorySection(
    entries:      List<HttpsCertHistoryEntry>,
    isEntryMatchedByPreset: (HttpsCertHistoryEntry) -> Boolean,
    onEntryClick: (HttpsCertHistoryEntry) -> Unit,
    onSavePresetClick: (HttpsCertHistoryEntry) -> Unit,
    onClearHistory: () -> Unit,
) {
    Card(
        modifier  = Modifier.fillMaxWidth(),
        shape     = RoundedCornerShape(16.dp),
        colors    = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            HistorySectionHeader(
                title = stringResource(R.string.https_cert_history_title),
                onClearClick = onClearHistory,
            )

            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.15f))

            entries.forEachIndexed { index, entry ->
                if (index > 0) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.10f))
                }
                HttpsCertHistoryRow(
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
private fun HttpsCertHistoryRow(
    entry:   HttpsCertHistoryEntry,
    isSavedAsPreset: Boolean,
    onClick: () -> Unit,
    onSavePresetClick: () -> Unit,
) {
    Row(
        modifier          = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text  = entry.timestamp,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text       = "https://${entry.host}:${entry.port}",
                style      = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
                color      = MaterialTheme.colorScheme.primary,
            )
            if (entry.summary.isNotBlank()) {
                Text(
                    text  = entry.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        HistoryContextBadges(
            isIpv6 = entry.isIpv6,
            isProxyfied = entry.isProxyfied,
            isForcedIpv4 = entry.forceIpv4,
        )
        Text(
            text  = when (entry.status) {
                CertHistoryStatus.VALID         -> "🟢"
                CertHistoryStatus.EXPIRING_SOON -> "🟡"
                CertHistoryStatus.EXPIRED       -> "🔴"
                CertHistoryStatus.UNTRUSTED     -> "⚠️"
                CertHistoryStatus.ERROR         -> "❌"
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
// Internal utility
// ─────────────────────────────────────────────────────────────────────────────

/** Destructuring helper for 4-element tuples used in [ValidityChip]. */
private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
