package io.github.mobilutils.ntp_dig_ping_more.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.mobilutils.ntp_dig_ping_more.DnsAddressFamily
import io.github.mobilutils.ntp_dig_ping_more.DnsServerTestResult
import io.github.mobilutils.ntp_dig_ping_more.PacSourceMode
import io.github.mobilutils.ntp_dig_ping_more.R
import io.github.mobilutils.ntp_dig_ping_more.SettingsUiState
import io.github.mobilutils.ntp_dig_ping_more.SettingsViewModel
import io.github.mobilutils.ntp_dig_ping_more.presets.EnvironmentOverrideReason
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetCatalog
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetRef
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfig
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.AppTheme
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal val CUSTOM_DNS_QUICK_PICKS = listOf("1.1.1.1", "1.0.0.1", "8.8.8.8", "45.11.45.11")

/**
 * High-level wiring wrapper connecting [ContextStrip] and its four Quick-Edit bottom sheets
 * directly to [SettingsViewModel] (single source of truth), [PresetCatalog], and [ManagedConfig].
 */
@Composable
fun ContextStripWithQuickSheets(
    settingsViewModel: SettingsViewModel,
    catalog: PresetCatalog,
    managedConfig: ManagedConfig,
    hasMdmConfig: Boolean,
    showProxyChip: Boolean,
    onSelectEnvironment: (ref: PresetRef?, forceReapply: Boolean) -> Unit,
    onManageEnvironments: () -> Unit,
    onOpenNetworkSettings: () -> Unit,
    onNavigateToMdmConfigs: () -> Unit,
    modifier: Modifier = Modifier,
    showDnsFamilyChip: Boolean = true,
    onOpenCustomDnsSettings: () -> Unit = onOpenNetworkSettings,
    onOpenProxySettings: () -> Unit = onOpenNetworkSettings,
) {
    val settingsState by settingsViewModel.uiState.collectAsState()
    val mdmLocks = remember(managedConfig) { ContextMdmLocks.from(managedConfig) }

    ContextStripWithQuickSheets(
        settingsState = settingsState,
        catalog = catalog,
        mdmLocks = mdmLocks,
        hasMdmConfig = hasMdmConfig,
        showProxyChip = showProxyChip,
        showDnsFamilyChip = showDnsFamilyChip,
        onSelectEnvironment = onSelectEnvironment,
        onManageEnvironments = onManageEnvironments,
        onDnsServerEnabledChange = settingsViewModel::onDnsServerEnabledChange,
        onDnsServerChange = settingsViewModel::onDnsServerChange,
        onDnsServerQuickPick = settingsViewModel::onDnsServerQuickPick,
        onClearDnsServer = settingsViewModel::onClearDnsServer,
        onTestDnsServer = settingsViewModel::onTestDnsServer,
        onDnsAddressFamilyChange = settingsViewModel::onDnsAddressFamilyChange,
        onProxyEnabledChange = settingsViewModel::onProxyEnabledChange,
        onTestProxy = settingsViewModel::testProxy,
        onOpenNetworkSettings = onOpenNetworkSettings,
        onOpenCustomDnsSettings = onOpenCustomDnsSettings,
        onOpenProxySettings = onOpenProxySettings,
        onNavigateToMdmConfigs = onNavigateToMdmConfigs,
        modifier = modifier,
    )
}

/**
 * State-hoisted [ContextStrip] + four in-place Quick-Edit [ModalBottomSheet]s.
 *
 * Preserves the currently open [ContextQuickSheetType] across configuration changes via
 * [rememberSaveable].
 */
@Composable
fun ContextStripWithQuickSheets(
    settingsState: SettingsUiState,
    catalog: PresetCatalog,
    mdmLocks: ContextMdmLocks,
    hasMdmConfig: Boolean,
    showProxyChip: Boolean,
    onSelectEnvironment: (ref: PresetRef?, forceReapply: Boolean) -> Unit,
    onManageEnvironments: () -> Unit,
    onDnsServerEnabledChange: (Boolean) -> Unit,
    onDnsServerChange: (String) -> Unit,
    onDnsServerQuickPick: (String) -> Unit,
    onClearDnsServer: () -> Unit,
    onTestDnsServer: () -> Unit,
    onDnsAddressFamilyChange: (DnsAddressFamily) -> Unit,
    onProxyEnabledChange: (Boolean) -> Unit,
    onTestProxy: () -> Unit,
    onOpenNetworkSettings: () -> Unit,
    onNavigateToMdmConfigs: () -> Unit,
    modifier: Modifier = Modifier,
    showDnsFamilyChip: Boolean = true,
    onOpenCustomDnsSettings: () -> Unit = onOpenNetworkSettings,
    onOpenProxySettings: () -> Unit = onOpenNetworkSettings,
) {
    var activeSheet by rememberSaveable { mutableStateOf<ContextQuickSheetType?>(null) }

    val activeEnv = catalog.selectedEnvironment
    val hasEnvironmentDrift = remember(catalog, activeEnv) {
        activeEnv != null && catalog.environmentOverrides(activeEnv)
            .any { it.reason != EnvironmentOverrideReason.MISSING_REFERENCE }
    }
    val dnsFamily = DnsFamilyMapper.fromBooleans(
        ipv6DnsResolution = settingsState.ipv6DnsResolution,
        ipv4DnsResolution = settingsState.ipv4DnsResolution,
    )
    val effectiveDnsDisplay = settingsState.savedDnsServer.ifBlank { settingsState.dnsServerInput }

    ContextStrip(
        activeEnvironmentName = activeEnv?.name,
        dnsServerEnabled = settingsState.dnsServerEnabled,
        activeDnsServer = effectiveDnsDisplay,
        dnsAddressFamily = dnsFamily,
        hasRoutableIpv6 = settingsState.hasDeviceIpv6,
        proxyEnabled = settingsState.proxyEnabled,
        hasMdmConfig = hasMdmConfig,
        showProxyChip = showProxyChip,
        showDnsFamilyChip = showDnsFamilyChip,
        hasEnvironmentDrift = hasEnvironmentDrift,
        onEnvironmentClick = { activeSheet = ContextQuickSheetType.ENVIRONMENT },
        onCustomDnsClick = { activeSheet = ContextQuickSheetType.CUSTOM_DNS },
        onDnsFamilyClick = { activeSheet = ContextQuickSheetType.DNS_FAMILY },
        onProxyClick = { activeSheet = ContextQuickSheetType.PROXY },
        onNavigateToMdmConfigs = onNavigateToMdmConfigs,
        modifier = modifier,
    )

    when (activeSheet) {
        ContextQuickSheetType.ENVIRONMENT -> {
            EnvironmentQuickSheet(
                catalog = catalog,
                onSelectEnvironment = { ref, forceReapply ->
                    onSelectEnvironment(ref, forceReapply)
                    activeSheet = null
                },
                onManageEnvironments = {
                    activeSheet = null
                    onManageEnvironments()
                },
                onDismiss = { activeSheet = null },
            )
        }
        ContextQuickSheetType.CUSTOM_DNS -> {
            CustomDnsQuickSheet(
                dnsServerEnabled = settingsState.dnsServerEnabled,
                dnsServerInput = settingsState.dnsServerInput,
                dnsServerError = settingsState.dnsServerError,
                isTestingDns = settingsState.isTestingDns,
                dnsTestResult = settingsState.dnsTestResult,
                dnsLastTested = settingsState.dnsLastTested,
                isMdmLocked = mdmLocks.customDnsLocked,
                onDnsServerEnabledChange = onDnsServerEnabledChange,
                onDnsServerChange = onDnsServerChange,
                onDnsServerQuickPick = onDnsServerQuickPick,
                onClearDnsServer = onClearDnsServer,
                onTestDnsServer = onTestDnsServer,
                onOpenNetworkSettings = {
                    activeSheet = null
                    onOpenCustomDnsSettings()
                },
                onDismiss = { activeSheet = null },
            )
        }
        ContextQuickSheetType.DNS_FAMILY -> {
            DnsFamilyQuickSheet(
                selectedFamily = dnsFamily,
                hasRoutableIpv6 = settingsState.hasDeviceIpv6,
                isMdmLocked = mdmLocks.dnsFamilyLocked,
                onSelectFamily = onDnsAddressFamilyChange,
                onOpenNetworkSettings = {
                    activeSheet = null
                    onOpenNetworkSettings()
                },
                onDismiss = { activeSheet = null },
            )
        }
        ContextQuickSheetType.PROXY -> {
            ProxyQuickSheet(
                proxyEnabled = settingsState.proxyEnabled,
                pacSourceMode = settingsState.pacSourceMode,
                proxyPacUrl = settingsState.proxyPacUrl,
                proxyPacUrlError = settingsState.proxyPacUrlError,
                isTestingProxy = settingsState.isTestingProxy,
                proxyTestResult = settingsState.proxyTestResult,
                proxyLastTested = settingsState.proxyLastTested,
                isMdmLocked = mdmLocks.proxyLocked,
                onProxyEnabledChange = onProxyEnabledChange,
                onTestProxy = onTestProxy,
                onOpenNetworkSettings = {
                    activeSheet = null
                    onOpenProxySettings()
                },
                onDismiss = { activeSheet = null },
            )
        }
        null -> Unit
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// 1. Environment Quick-Edit Sheet
// ─────────────────────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EnvironmentQuickSheet(
    catalog: PresetCatalog,
    onSelectEnvironment: (ref: PresetRef?, forceReapply: Boolean) -> Unit,
    onManageEnvironments: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val activeEnv = catalog.selectedEnvironment
    val hasDrift = remember(catalog, activeEnv) {
        activeEnv != null && catalog.environmentOverrides(activeEnv)
            .any { it.reason != EnvironmentOverrideReason.MISSING_REFERENCE }
    }
    val semanticColors = AppTheme.semanticColors

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = modifier.testTag(ContextStripTestTags.SHEET_ENVIRONMENT),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.ctx_sheet_env_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(R.string.ctx_sheet_env_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(4.dp))

            AccessibleRadioRow(
                selected = activeEnv == null,
                onSelect = { onSelectEnvironment(null, false) },
                label = stringResource(R.string.ctx_strip_no_environment),
                description = stringResource(R.string.ctx_sheet_env_none_desc),
                fillMaxWidth = true,
            )

            catalog.environments.forEach { env ->
                val isSelected = activeEnv?.ref == env.ref
                val description = env.description?.takeIf { it.isNotBlank() }
                    ?: stringResource(R.string.ctx_sheet_env_preset_count, env.selections.size)
                AccessibleRadioRow(
                    selected = isSelected,
                    onSelect = { onSelectEnvironment(env.ref, false) },
                    label = env.name,
                    description = description,
                    fillMaxWidth = true,
                    trailing = if (env.isProtected) {
                        {
                            MdmInlineLockBadge()
                        }
                    } else {
                        null
                    },
                )
            }

            if (activeEnv != null && hasDrift) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = semanticColors.warningContainer,
                    contentColor = semanticColors.onWarningContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Warning,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = stringResource(R.string.ctx_sheet_env_drift_warning),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        OutlinedButton(
                            onClick = { onSelectEnvironment(activeEnv.ref, true) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag(ContextStripTestTags.ENV_REAPPLY_BUTTON),
                            border = BorderStroke(1.dp, semanticColors.onWarningContainer.copy(alpha = 0.5f)),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = semanticColors.onWarningContainer,
                            ),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.ctx_sheet_env_reapply))
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

            SheetFooterLink(
                text = stringResource(R.string.ctx_sheet_env_manage_link),
                onClick = onManageEnvironments,
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// 2. Custom DNS Quick-Edit Sheet
// ─────────────────────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CustomDnsQuickSheet(
    dnsServerEnabled: Boolean,
    dnsServerInput: String,
    @StringRes dnsServerError: Int?,
    isTestingDns: Boolean,
    dnsTestResult: DnsServerTestResult?,
    dnsLastTested: Long,
    isMdmLocked: Boolean,
    onDnsServerEnabledChange: (Boolean) -> Unit,
    onDnsServerChange: (String) -> Unit,
    onDnsServerQuickPick: (String) -> Unit,
    onClearDnsServer: () -> Unit,
    onTestDnsServer: () -> Unit,
    onOpenNetworkSettings: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val controlsEnabled = !isMdmLocked && dnsServerEnabled
    val isServerValid = dnsServerInput.isNotBlank() && dnsServerError == null

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = modifier.testTag(ContextStripTestTags.SHEET_CUSTOM_DNS),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.ctx_sheet_dns_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )

            if (isMdmLocked) {
                MdmLockedBanner()
            }

            AccessibleSwitchRow(
                checked = dnsServerEnabled,
                onCheckedChange = onDnsServerEnabledChange,
                label = stringResource(R.string.ctx_sheet_dns_switch_label),
                description = stringResource(R.string.ctx_sheet_dns_switch_desc),
                enabled = !isMdmLocked,
                labelFontWeight = FontWeight.Medium,
            )

            // Quick-pick chips (1.1.1.1, 1.0.0.1, 8.8.8.8, 45.11.45.11)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                CUSTOM_DNS_QUICK_PICKS.forEach { presetIp ->
                    val isSelected = dnsServerInput.trim() == presetIp
                    QuickPickChip(
                        label = presetIp,
                        selected = isSelected,
                        enabled = controlsEnabled,
                        onClick = { onDnsServerQuickPick(presetIp) },
                    )
                }
            }

            OutlinedTextField(
                value = dnsServerInput,
                onValueChange = onDnsServerChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(ContextStripTestTags.DNS_INPUT_FIELD),
                label = { Text(stringResource(R.string.settings_dns_server_label)) },
                placeholder = { Text(stringResource(R.string.settings_dns_server_placeholder)) },
                singleLine = true,
                enabled = controlsEnabled,
                isError = controlsEnabled && dnsServerError != null,
                textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                trailingIcon = {
                    if (controlsEnabled && dnsServerInput.isNotEmpty()) {
                        IconButton(onClick = onClearDnsServer) {
                            Icon(
                                imageVector = Icons.Filled.Clear,
                                contentDescription = stringResource(R.string.settings_dns_server_cd_clear),
                            )
                        }
                    }
                },
                supportingText = {
                    when {
                        !dnsServerEnabled -> Text(
                            text = stringResource(R.string.settings_dns_server_hint_disabled),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        dnsServerError != null -> Text(
                            text = stringResource(dnsServerError),
                            color = MaterialTheme.colorScheme.error,
                        )
                        else -> Text(
                            text = stringResource(R.string.settings_dns_server_hint),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
            )

            Button(
                onClick = onTestDnsServer,
                enabled = controlsEnabled && isServerValid && !isTestingDns,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag(ContextStripTestTags.DNS_TEST_BUTTON),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.secondary,
                ),
            ) {
                if (isTestingDns) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onSecondary,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.settings_dns_server_btn_testing))
                } else {
                    Text(
                        text = stringResource(R.string.settings_dns_server_btn_test),
                        fontWeight = FontWeight.Medium,
                    )
                }
            }

            if (dnsTestResult != null) {
                DnsTestStatusCard(
                    result = dnsTestResult,
                    lastTested = dnsLastTested,
                    canTurnOff = !isMdmLocked && dnsServerEnabled,
                    onTurnOffCustomDns = { onDnsServerEnabledChange(false) },
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

            SheetFooterLink(
                text = stringResource(R.string.ctx_sheet_link_network_settings),
                onClick = onOpenNetworkSettings,
            )
        }
    }
}

@Composable
private fun DnsTestStatusCard(
    result: DnsServerTestResult,
    lastTested: Long,
    canTurnOff: Boolean,
    onTurnOffCustomDns: () -> Unit,
) {
    val semanticColors = AppTheme.semanticColors
    val containerColor = if (result.success) {
        semanticColors.successContainer
    } else {
        MaterialTheme.colorScheme.errorContainer
    }
    val contentColor = if (result.success) {
        semanticColors.onSuccessContainer
    } else {
        MaterialTheme.colorScheme.onErrorContainer
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = containerColor,
        contentColor = contentColor,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = if (result.success) Icons.Filled.CheckCircle else Icons.Filled.Error,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = if (result.success) {
                        stringResource(R.string.ctx_sheet_dns_test_ok, result.latencyMs)
                    } else {
                        stringResource(
                            R.string.ctx_sheet_dns_test_failed,
                            result.errorDetail ?: result.rcode ?: "Error",
                        )
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    fontFamily = if (result.success) FontFamily.Monospace else null,
                )
            }
            if (lastTested > 0L) {
                Text(
                    text = stringResource(R.string.settings_dns_last_tested, formatTimestamp(lastTested)),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (!result.success && canTurnOff) {
                OutlinedButton(
                    onClick = onTurnOffCustomDns,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag(ContextStripTestTags.DNS_TURN_OFF_BUTTON),
                    border = BorderStroke(1.dp, contentColor.copy(alpha = 0.5f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = contentColor),
                ) {
                    Text(stringResource(R.string.ctx_sheet_dns_turn_off))
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// 3. DNS Family Quick-Edit Sheet (3-way Auto / IPv4 / IPv6)
// ─────────────────────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DnsFamilyQuickSheet(
    selectedFamily: DnsAddressFamily,
    hasRoutableIpv6: Boolean,
    isMdmLocked: Boolean,
    onSelectFamily: (DnsAddressFamily) -> Unit,
    onOpenNetworkSettings: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val semanticColors = AppTheme.semanticColors

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = modifier.testTag(ContextStripTestTags.SHEET_DNS_FAMILY),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.ctx_sheet_family_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(R.string.ctx_sheet_family_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (isMdmLocked) {
                MdmLockedBanner()
            }

            AccessibleRadioRow(
                selected = selectedFamily == DnsAddressFamily.SYSTEM,
                onSelect = { onSelectFamily(DnsAddressFamily.SYSTEM) },
                label = stringResource(R.string.ctx_sheet_family_auto_label),
                description = stringResource(R.string.ctx_sheet_family_auto_desc),
                enabled = !isMdmLocked,
                fillMaxWidth = true,
            )
            AccessibleRadioRow(
                selected = selectedFamily == DnsAddressFamily.IPV4_ONLY,
                onSelect = { onSelectFamily(DnsAddressFamily.IPV4_ONLY) },
                label = stringResource(R.string.ctx_sheet_family_ipv4_label),
                description = stringResource(R.string.ctx_sheet_family_ipv4_desc),
                enabled = !isMdmLocked,
                fillMaxWidth = true,
            )
            AccessibleRadioRow(
                selected = selectedFamily == DnsAddressFamily.IPV6_ONLY,
                onSelect = { onSelectFamily(DnsAddressFamily.IPV6_ONLY) },
                label = stringResource(R.string.ctx_sheet_family_ipv6_label),
                description = stringResource(R.string.ctx_sheet_family_ipv6_desc),
                enabled = !isMdmLocked,
                fillMaxWidth = true,
            )

            if (selectedFamily == DnsAddressFamily.IPV6_ONLY && !hasRoutableIpv6) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = semanticColors.warningContainer,
                    contentColor = semanticColors.onWarningContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(ContextStripTestTags.FAMILY_NO_IPV6_WARNING),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Warning,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = stringResource(R.string.ctx_sheet_family_no_ipv6_warning),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (!isMdmLocked) {
                            OutlinedButton(
                                onClick = { onSelectFamily(DnsAddressFamily.SYSTEM) },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag(ContextStripTestTags.FAMILY_SWITCH_AUTO_BUTTON),
                                border = BorderStroke(
                                    1.dp,
                                    semanticColors.onWarningContainer.copy(alpha = 0.5f),
                                ),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = semanticColors.onWarningContainer,
                                ),
                            ) {
                                Text(stringResource(R.string.ctx_sheet_family_switch_auto))
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

            SheetFooterLink(
                text = stringResource(R.string.ctx_sheet_link_network_settings),
                onClick = onOpenNetworkSettings,
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// 4. Proxy PAC Quick-Edit Sheet
// ─────────────────────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProxyQuickSheet(
    proxyEnabled: Boolean,
    pacSourceMode: PacSourceMode,
    proxyPacUrl: String,
    @StringRes proxyPacUrlError: Int?,
    isTestingProxy: Boolean,
    proxyTestResult: String?,
    proxyLastTested: Long,
    isMdmLocked: Boolean,
    onProxyEnabledChange: (Boolean) -> Unit,
    onTestProxy: () -> Unit,
    onOpenNetworkSettings: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val semanticColors = AppTheme.semanticColors
    val canTestProxy = !isMdmLocked &&
        proxyEnabled &&
        proxyPacUrl.isNotBlank() &&
        proxyPacUrlError == null &&
        !isTestingProxy

    val pacSummary = remember(proxyPacUrl, pacSourceMode) {
        val trimmed = proxyPacUrl.trim()
        when {
            trimmed.isEmpty() -> null
            pacSourceMode == PacSourceMode.FILE && !trimmed.startsWith("content://") ->
                File(trimmed).name.ifBlank { trimmed }
            else -> trimmed
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = modifier.testTag(ContextStripTestTags.SHEET_PROXY),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.ctx_sheet_proxy_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )

            if (isMdmLocked) {
                MdmLockedBanner()
            }

            AccessibleSwitchRow(
                checked = proxyEnabled,
                onCheckedChange = onProxyEnabledChange,
                label = stringResource(R.string.ctx_sheet_proxy_switch_label),
                description = stringResource(R.string.ctx_sheet_proxy_switch_desc),
                enabled = !isMdmLocked,
                labelFontWeight = FontWeight.Medium,
            )

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.ctx_sheet_proxy_pac_summary_label),
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Text(
                        text = pacSummary ?: stringResource(R.string.ctx_sheet_proxy_pac_not_configured),
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = if (pacSummary != null) FontFamily.Monospace else null,
                        color = if (pacSummary != null) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Button(
                onClick = onTestProxy,
                enabled = canTestProxy,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag(ContextStripTestTags.PROXY_TEST_BUTTON),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.secondary,
                ),
            ) {
                if (isTestingProxy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onSecondary,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.settings_proxy_btn_testing))
                } else {
                    Text(
                        text = stringResource(R.string.settings_proxy_btn_test),
                        fontWeight = FontWeight.Medium,
                    )
                }
            }

            if (proxyTestResult != null) {
                val isSuccess = proxyTestResult.startsWith("✓")
                val containerColor = if (isSuccess) {
                    semanticColors.successContainer
                } else {
                    MaterialTheme.colorScheme.errorContainer
                }
                val contentColor = if (isSuccess) {
                    semanticColors.onSuccessContainer
                } else {
                    MaterialTheme.colorScheme.onErrorContainer
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = containerColor,
                    contentColor = contentColor,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = if (isSuccess) Icons.Filled.CheckCircle else Icons.Filled.Error,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = proxyTestResult,
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                        if (proxyLastTested > 0L) {
                            Text(
                                text = stringResource(
                                    R.string.settings_proxy_last_tested,
                                    formatTimestamp(proxyLastTested),
                                ),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

            SheetFooterLink(
                text = stringResource(R.string.ctx_sheet_proxy_edit_link),
                onClick = onOpenNetworkSettings,
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Shared Sheet Subcomponents
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun MdmLockedBanner(modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = modifier
            .fillMaxWidth()
            .testTag(ContextStripTestTags.MDM_LOCKED_BANNER),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Lock,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.ctx_sheet_mdm_locked_caption),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(R.string.ctx_sheet_mdm_locked_detail),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun MdmInlineLockBadge() {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Lock,
                contentDescription = null,
                modifier = Modifier.size(12.dp),
            )
            Text(
                text = stringResource(R.string.ctx_sheet_mdm_locked_caption),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun QuickPickChip(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val containerColor = when {
        selected -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surface
    }
    val contentColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        selected -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }
    val border = if (selected) {
        null
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    }

    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics(mergeDescendants = true) {
                this.selected = selected
            },
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.height(32.dp),
            shape = RoundedCornerShape(8.dp),
            color = containerColor,
            contentColor = contentColor,
            border = border,
        ) {
            Box(
                modifier = Modifier.padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun SheetFooterLink(
    text: String,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.heightIn(min = 48.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

private fun formatTimestamp(epochMs: Long): String =
    SimpleDateFormat("yyyy/MM/dd HH:mm:ss", Locale.getDefault()).format(Date(epochMs))
