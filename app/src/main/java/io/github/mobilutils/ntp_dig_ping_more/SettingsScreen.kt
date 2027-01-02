package io.github.mobilutils.ntp_dig_ping_more

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.pm.PackageInfoCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory
import io.github.mobilutils.ntp_dig_ping_more.logging.QuickLogPeekMode
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetCatalog
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetRef
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetRepository
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetSource
import io.github.mobilutils.ntp_dig_ping_more.settings.AppLanguage
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsKeys
import io.github.mobilutils.ntp_dig_ping_more.ui.components.AccessibleSwitchRow
import io.github.mobilutils.ntp_dig_ping_more.ui.components.CUSTOM_DNS_QUICK_PICKS
import io.github.mobilutils.ntp_dig_ping_more.ui.components.DnsFamilyMapper
import io.github.mobilutils.ntp_dig_ping_more.ui.components.EnvironmentQuickSheet
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.AppTheme
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.findActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Test tags for the redesigned Wave 3B Manage (`SettingsScreen`) tab.
 */
object SettingsTestTags {
    const val TIMEOUT_DECREMENT = "settings_timeout_decrement"
    const val TIMEOUT_INCREMENT = "settings_timeout_increment"
    const val TIMEOUT_VALUE = "settings_timeout_value"
    const val DNS_FAMILY_AUTO = "settings_dns_family_auto"
    const val DNS_FAMILY_IPV4 = "settings_dns_family_ipv4"
    const val DNS_FAMILY_IPV6 = "settings_dns_family_ipv6"
    const val DNS_NO_IPV6_WARNING = "settings_dns_no_ipv6_warning"
    const val DNS_SWITCH_AUTO_BTN = "settings_dns_switch_auto_btn"
    const val MDM_SECTION = "settings_mdm_section"
    const val PRESETS_SUMMARY_ROW = "settings_presets_summary_row"
    const val ACTIVE_ENV_ROW = "settings_active_env_row"

    fun timeoutChipTag(seconds: Int): String = "settings_timeout_chip_$seconds"
}

private val TIMEOUT_QUICK_PICKS = listOf(5, 10, 15, 30, 60)

/**
 * Redesigned Wave 3B Manage (`Settings`) screen organized into task-based groups displaying live
 * active values, smooth section scroll + 1.6 s highlight flash on deep-links, MDM lock captions,
 * and conditional `"Managed by IT"` visibility.
 *
 * Preserves all existing `SettingsKeys` and `ManagedConfigRepository` contracts with zero
 * migrations and zero new MDM keys.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    initialSection: SettingsSection? = null,
    onNavigateToLogs: (LogCategory?) -> Unit = {},
    onNavigateToPresets: () -> Unit = {},
    hasMdmConfig: Boolean? = null,
    onNavigateToMdmConfigs: (() -> Unit)? = null,
    presetCatalog: PresetCatalog = PresetCatalog(),
    onSelectEnvironment: ((PresetRef?, Boolean) -> Unit)? = null,
    onManageEnvironments: (() -> Unit)? = null,
    settingsViewModel: SettingsViewModel? = null,
) {
    val context = LocalContext.current
    val viewModel: SettingsViewModel = settingsViewModel ?: viewModel(factory = SettingsViewModel.factory(context))
    val uiState by viewModel.uiState.collectAsState()
    val effectiveHasMdm = hasMdmConfig ?: uiState.hasMdmConfig
    val mdmLocks = uiState.mdmLocks
    val semanticColors = AppTheme.semanticColors
    val coroutineScope = rememberCoroutineScope()

    var showClearLogsConfirm by remember { mutableStateOf(false) }
    var showClearAllHistoriesConfirm by remember { mutableStateOf(false) }
    var allHistoriesCleared by remember { mutableStateOf(false) }
    var showEnvSheet by rememberSaveable { mutableStateOf(false) }

    val scrollState = rememberScrollState()
    val sectionOffsets = remember { mutableStateMapOf<SettingsSection, Int>() }
    var hasAutoScrolled by rememberSaveable(initialSection) { mutableStateOf(false) }
    var highlightedSection by remember(initialSection) { mutableStateOf<SettingsSection?>(null) }

    val targetOffset = initialSection?.let { sectionOffsets[it] }
    LaunchedEffect(initialSection, targetOffset) {
        if (initialSection != null && !hasAutoScrolled && targetOffset != null) {
            hasAutoScrolled = true
            highlightedSection = initialSection
            scrollState.animateScrollTo(targetOffset)
            delay(1_600L)
            highlightedSection = null
        }
    }

    val pacFilePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: android.net.Uri? ->
        uri?.let { viewModel.onPacFileSelected(it) }
    }

    val dnsFamily = DnsFamilyMapper.fromBooleans(
        ipv6DnsResolution = uiState.ipv6DnsResolution,
        ipv4DnsResolution = uiState.ipv4DnsResolution,
    )
    val familyBadge = when (dnsFamily) {
        DnsAddressFamily.SYSTEM -> stringResource(R.string.ctx_strip_family_auto)
        DnsAddressFamily.IPV4_ONLY -> stringResource(R.string.ctx_strip_family_ipv4)
        DnsAddressFamily.IPV6_ONLY -> stringResource(R.string.ctx_strip_family_ipv6)
    }

    val personalCount = remember(presetCatalog.presets) {
        presetCatalog.presets.count { it.source != PresetSource.MDM }
    }
    val managedCount = remember(presetCatalog.presets) {
        presetCatalog.presets.count { it.source == PresetSource.MDM }
    }
    val workflowCount = presetCatalog.workflows.size
    val activeEnvName = presetCatalog.selectedEnvironment?.name

    val versionLabel = remember(context) {
        runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            val code = PackageInfoCompat.getLongVersionCode(info)
            "v${info.versionName ?: "unknown"} ($code)"
        }.getOrDefault("unknown")
    }

    fun modifierForSection(section: SettingsSection): Modifier =
        Modifier.onGloballyPositioned { coordinates ->
            val y = coordinates.positionInParent().y.roundToInt()
            if (sectionOffsets[section] != y) {
                sectionOffsets[section] = y
            }
        }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // ── 1. Presets & environments ────────────────────────────────────────
        SettingsSectionCard(
            title = stringResource(R.string.manage_section_presets_envs),
            highlighted = highlightedSection == SettingsSection.PRESETS,
            modifier = modifierForSection(SettingsSection.PRESETS),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clickable(role = Role.Button, onClick = onNavigateToPresets)
                    .padding(vertical = 6.dp)
                    .testTag(SettingsTestTags.PRESETS_SUMMARY_ROW),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Bookmarks,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.nav_presets),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = stringResource(
                            R.string.manage_presets_summary,
                            personalCount,
                            managedCount,
                            workflowCount,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    imageVector = Icons.Filled.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clickable(role = Role.Button, onClick = { showEnvSheet = true })
                    .padding(vertical = 6.dp)
                    .testTag(SettingsTestTags.ACTIVE_ENV_ROW),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Layers,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.manage_active_env_label),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = activeEnvName ?: stringResource(R.string.ctx_strip_no_environment),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                LiveValuePill(text = stringResource(R.string.manage_active_env_action))
            }
        }

        // ── 2A. Network (Timeout & 3-way DNS Resolution) ─────────────────────
        SettingsSectionCard(
            title = stringResource(R.string.settings_section_network),
            liveValue = "${uiState.savedTimeout} s · $familyBadge",
            highlighted = highlightedSection == SettingsSection.NETWORK,
            modifier = modifierForSection(SettingsSection.NETWORK),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.manage_timeout_label),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = stringResource(R.string.manage_timeout_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    OutlinedIconButton(
                        onClick = { viewModel.onTimeoutStep(-1) },
                        enabled = uiState.savedTimeout > SettingsKeys.MIN_TIMEOUT_SECONDS,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag(SettingsTestTags.TIMEOUT_DECREMENT),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Remove,
                            contentDescription = stringResource(R.string.manage_timeout_cd_decrease),
                        )
                    }
                    Text(
                        text = stringResource(R.string.manage_timeout_value_sec, uiState.savedTimeout),
                        style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace),
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .width(56.dp)
                            .testTag(SettingsTestTags.TIMEOUT_VALUE),
                    )
                    OutlinedIconButton(
                        onClick = { viewModel.onTimeoutStep(1) },
                        enabled = uiState.savedTimeout < SettingsKeys.MAX_TIMEOUT_SECONDS,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag(SettingsTestTags.TIMEOUT_INCREMENT),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Add,
                            contentDescription = stringResource(R.string.manage_timeout_cd_increase),
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TIMEOUT_QUICK_PICKS.forEach { seconds ->
                    FilterChip(
                        selected = uiState.savedTimeout == seconds,
                        onClick = { viewModel.onTimeoutSelect(seconds) },
                        label = {
                            Text(
                                text = stringResource(R.string.manage_timeout_value_sec, seconds),
                                fontFamily = FontFamily.Monospace,
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag(SettingsTestTags.timeoutChipTag(seconds)),
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            Spacer(Modifier.height(12.dp))

            // 3-way DNS resolution selector (Auto / IPv4 only / IPv6 only)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.manage_dns_family_label),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
                if (mdmLocks.dnsFamilyLocked) {
                    MdmLockChip()
                }
            }
            Text(
                text = if (mdmLocks.dnsFamilyLocked) {
                    stringResource(R.string.ctx_sheet_mdm_locked_caption)
                } else {
                    stringResource(R.string.ctx_sheet_family_subtitle)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))

            val familyOptions = listOf(
                Triple(
                    DnsAddressFamily.SYSTEM,
                    stringResource(R.string.ctx_strip_family_auto),
                    SettingsTestTags.DNS_FAMILY_AUTO,
                ),
                Triple(
                    DnsAddressFamily.IPV4_ONLY,
                    stringResource(R.string.ctx_strip_family_ipv4),
                    SettingsTestTags.DNS_FAMILY_IPV4,
                ),
                Triple(
                    DnsAddressFamily.IPV6_ONLY,
                    stringResource(R.string.ctx_strip_family_ipv6),
                    SettingsTestTags.DNS_FAMILY_IPV6,
                ),
            )
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                familyOptions.forEachIndexed { index, (family, label, tag) ->
                    SegmentedButton(
                        selected = dnsFamily == family,
                        enabled = !mdmLocks.dnsFamilyLocked,
                        onClick = { viewModel.onDnsAddressFamilyChange(family) },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = familyOptions.size),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag(tag),
                    ) {
                        Text(
                            text = label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (dnsFamily == DnsAddressFamily.IPV6_ONLY && !uiState.hasDeviceIpv6) {
                Spacer(Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = semanticColors.warningContainer,
                    contentColor = semanticColors.onWarningContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(SettingsTestTags.DNS_NO_IPV6_WARNING),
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
                        if (!mdmLocks.dnsFamilyLocked) {
                            OutlinedButton(
                                onClick = { viewModel.onDnsAddressFamilyChange(DnsAddressFamily.SYSTEM) },
                                border = BorderStroke(1.dp, semanticColors.onWarningContainer.copy(alpha = 0.5f)),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = semanticColors.onWarningContainer,
                                ),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag(SettingsTestTags.DNS_SWITCH_AUTO_BTN),
                            ) {
                                Text(stringResource(R.string.ctx_sheet_family_switch_auto))
                            }
                        }
                    }
                }
            }

            if (dnsFamily == DnsAddressFamily.IPV4_ONLY && !uiState.hasDeviceIpv4) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.settings_ipv4_no_device_ipv4_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }

        // ── 2B. Custom DNS Server ────────────────────────────────────────────
        val dnsLiveValue = if (uiState.dnsServerEnabled && uiState.savedDnsServer.isNotBlank()) {
            uiState.savedDnsServer
        } else {
            stringResource(R.string.manage_status_off)
        }
        SettingsSectionCard(
            title = stringResource(R.string.settings_section_custom_dns),
            liveValue = dnsLiveValue,
            highlighted = highlightedSection == SettingsSection.CUSTOM_DNS,
            modifier = modifierForSection(SettingsSection.CUSTOM_DNS),
        ) {
            if (mdmLocks.customDnsLocked) {
                MdmLockedInlineNotice()
                Spacer(Modifier.height(8.dp))
            }

            val dnsControlsEnabled = !mdmLocks.customDnsLocked && uiState.dnsServerEnabled

            AccessibleSwitchRow(
                checked = uiState.dnsServerEnabled,
                onCheckedChange = viewModel::onDnsServerEnabledChange,
                label = stringResource(R.string.settings_dns_enable_label),
                description = if (mdmLocks.customDnsLocked) {
                    stringResource(R.string.ctx_sheet_mdm_locked_caption)
                } else {
                    stringResource(R.string.settings_dns_enable_desc)
                },
                enabled = !mdmLocks.customDnsLocked,
                labelFontWeight = FontWeight.Medium,
            )

            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.manage_dns_strict_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(12.dp))

            val isDnsServerValid = uiState.dnsServerInput.isNotBlank() && uiState.dnsServerError == null
            OutlinedTextField(
                value = uiState.dnsServerInput,
                onValueChange = viewModel::onDnsServerChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { focusState ->
                        if (!focusState.isFocused && uiState.dnsServerError != null) {
                            viewModel.revertDnsServer()
                        }
                    },
                label = { Text(stringResource(R.string.settings_dns_server_label)) },
                placeholder = { Text(stringResource(R.string.settings_dns_server_placeholder)) },
                singleLine = true,
                enabled = dnsControlsEnabled,
                isError = dnsControlsEnabled && uiState.dnsServerError != null,
                textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                trailingIcon = {
                    if (dnsControlsEnabled && uiState.dnsServerInput.isNotEmpty()) {
                        IconButton(onClick = viewModel::onClearDnsServer) {
                            Icon(
                                imageVector = Icons.Filled.Clear,
                                contentDescription = stringResource(R.string.settings_dns_server_cd_clear),
                            )
                        }
                    }
                },
                supportingText = {
                    val errorRes = uiState.dnsServerError
                    when {
                        !uiState.dnsServerEnabled -> {
                            Text(
                                text = stringResource(R.string.settings_dns_server_hint_disabled),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        errorRes != null -> {
                            Text(
                                text = stringResource(errorRes),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        else -> {
                            Text(
                                text = stringResource(R.string.settings_dns_server_hint),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
            )

            Spacer(Modifier.height(6.dp))

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                CUSTOM_DNS_QUICK_PICKS.forEach { presetIp ->
                    val selected = uiState.dnsServerInput.trim() == presetIp
                    FilterChip(
                        selected = selected,
                        enabled = dnsControlsEnabled,
                        onClick = { viewModel.onDnsServerQuickPick(presetIp) },
                        label = {
                            Text(
                                text = presetIp,
                                fontFamily = FontFamily.Monospace,
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            Button(
                onClick = viewModel::onTestDnsServer,
                enabled = dnsControlsEnabled && isDnsServerValid && !uiState.isTestingDns,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.secondary,
                ),
            ) {
                if (uiState.isTestingDns) {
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

            uiState.dnsTestResult?.let { result ->
                Spacer(Modifier.height(10.dp))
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
                                    stringResource(
                                        R.string.settings_dns_test_success,
                                        result.latencyMs,
                                        result.rcode ?: "NOERROR",
                                    )
                                } else {
                                    stringResource(
                                        R.string.settings_dns_test_failed,
                                        result.errorDetail ?: result.rcode ?: "Unknown error",
                                    )
                                },
                                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                            )
                        }
                        if (uiState.dnsLastTested > 0L) {
                            val formatted = SimpleDateFormat("yyyy/MM/dd HH:mm:ss", Locale.getDefault())
                                .format(Date(uiState.dnsLastTested))
                            Text(
                                text = stringResource(R.string.settings_dns_last_tested, formatted),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        if (!result.success && !mdmLocks.customDnsLocked && uiState.dnsServerEnabled) {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Button(
                                    onClick = viewModel::onUseDefaultCloudflareDnsAndRetest,
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) {
                                    Text(stringResource(R.string.manage_dns_fix_use_cloudflare))
                                }
                                OutlinedButton(
                                    onClick = { viewModel.onDnsServerEnabledChange(false) },
                                    border = BorderStroke(1.dp, contentColor.copy(alpha = 0.5f)),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = contentColor),
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) {
                                    Text(stringResource(R.string.ctx_sheet_dns_turn_off))
                                }
                            }
                        }
                    }
                }
            }
        }

        // ── 2C. Proxy PAC ────────────────────────────────────────────────────
        val proxyLiveValue = stringResource(
            if (uiState.proxyEnabled) R.string.manage_status_on else R.string.manage_status_off
        )
        SettingsSectionCard(
            title = stringResource(R.string.settings_section_proxy),
            liveValue = proxyLiveValue,
            highlighted = highlightedSection == SettingsSection.PROXY,
            modifier = modifierForSection(SettingsSection.PROXY),
        ) {
            if (mdmLocks.proxyLocked) {
                MdmLockedInlineNotice()
                Spacer(Modifier.height(8.dp))
            }

            val proxyControlsEnabled = !mdmLocks.proxyLocked && uiState.proxyEnabled

            AccessibleSwitchRow(
                checked = uiState.proxyEnabled,
                onCheckedChange = viewModel::onProxyEnabledChange,
                label = stringResource(R.string.settings_proxy_enable_label),
                description = if (mdmLocks.proxyLocked) {
                    stringResource(R.string.ctx_sheet_mdm_locked_caption)
                } else {
                    stringResource(R.string.settings_proxy_enable_desc)
                },
                enabled = !mdmLocks.proxyLocked,
                labelFontWeight = FontWeight.Medium,
            )

            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.manage_proxy_affected_tools),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = uiState.pacSourceMode == PacSourceMode.URL,
                    enabled = proxyControlsEnabled,
                    onClick = { viewModel.onPacSourceModeChange(PacSourceMode.URL) },
                    label = { Text(stringResource(R.string.settings_proxy_pac_mode_url)) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                    modifier = Modifier.heightIn(min = 48.dp),
                )
                FilterChip(
                    selected = uiState.pacSourceMode == PacSourceMode.FILE,
                    enabled = proxyControlsEnabled,
                    onClick = { viewModel.onPacSourceModeChange(PacSourceMode.FILE) },
                    label = { Text(stringResource(R.string.settings_proxy_pac_mode_file)) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }

            Spacer(Modifier.height(8.dp))

            OutlinedTextField(
                value = uiState.proxyPacUrl,
                onValueChange = viewModel::onProxyPacUrlChange,
                modifier = Modifier.fillMaxWidth(),
                label = {
                    Text(
                        when (uiState.pacSourceMode) {
                            PacSourceMode.URL -> stringResource(R.string.settings_proxy_pac_label_url)
                            PacSourceMode.FILE -> stringResource(R.string.settings_proxy_pac_label_file)
                        }
                    )
                },
                placeholder = {
                    Text(
                        when (uiState.pacSourceMode) {
                            PacSourceMode.URL -> stringResource(R.string.settings_proxy_pac_placeholder_url)
                            PacSourceMode.FILE -> stringResource(R.string.settings_proxy_pac_placeholder_file)
                        }
                    )
                },
                singleLine = true,
                enabled = proxyControlsEnabled,
                isError = uiState.proxyPacUrlError != null,
                supportingText = {
                    when {
                        uiState.proxyPacUrlError != null -> Text(
                            text = stringResource(uiState.proxyPacUrlError!!),
                            color = MaterialTheme.colorScheme.error,
                        )
                        uiState.proxyEnabled && uiState.pacSourceMode == PacSourceMode.FILE &&
                            uiState.proxyPacUrl.isNotBlank() && !uiState.proxyPacUrl.startsWith("content://") -> {
                            val fileName = File(uiState.proxyPacUrl).name
                            Text(
                                text = stringResource(R.string.settings_proxy_pac_hint_local_file, fileName),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        uiState.proxyEnabled && uiState.pacSourceMode == PacSourceMode.FILE -> Text(
                            text = stringResource(R.string.settings_proxy_pac_hint_file),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        uiState.proxyEnabled -> Text(
                            text = stringResource(R.string.settings_proxy_pac_hint_url),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                keyboardOptions = when (uiState.pacSourceMode) {
                    PacSourceMode.URL -> KeyboardOptions(keyboardType = KeyboardType.Uri)
                    PacSourceMode.FILE -> KeyboardOptions(keyboardType = KeyboardType.Text)
                },
                trailingIcon = when (uiState.pacSourceMode) {
                    PacSourceMode.URL -> null
                    PacSourceMode.FILE -> {
                        if (proxyControlsEnabled) {
                            {
                                TextButton(
                                    onClick = { pacFilePickerLauncher.launch("*/*") },
                                ) {
                                    Text(stringResource(R.string.settings_proxy_pac_btn_browse))
                                }
                            }
                        } else {
                            null
                        }
                    }
                },
            )

            Spacer(Modifier.height(8.dp))

            AccessibleSwitchRow(
                checked = uiState.proxyLoggingEnabled,
                onCheckedChange = viewModel::onProxyLoggingEnabledChange,
                label = stringResource(R.string.settings_proxy_logging_label),
                description = stringResource(R.string.settings_proxy_logging_desc),
                enabled = proxyControlsEnabled,
                labelFontWeight = FontWeight.Medium,
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    onClick = { onNavigateToLogs(LogCategory.PROXY) },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.settings_proxy_btn_view_logs))
                }
                TextButton(
                    onClick = { showClearLogsConfirm = true },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.settings_proxy_btn_clear_logs))
                }
            }

            Spacer(Modifier.height(6.dp))

            Button(
                onClick = viewModel::testProxy,
                enabled = proxyControlsEnabled &&
                    uiState.proxyPacUrl.isNotBlank() &&
                    uiState.proxyPacUrlError == null &&
                    !uiState.isTestingProxy,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.secondary,
                ),
            ) {
                if (uiState.isTestingProxy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onSecondary,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.settings_proxy_btn_testing))
                } else {
                    Text(stringResource(R.string.settings_proxy_btn_test), fontWeight = FontWeight.Medium)
                }
            }

            uiState.proxyTestResult?.let { proxyResult ->
                Spacer(Modifier.height(10.dp))
                val isSuccess = proxyResult.startsWith("✓")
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
                                text = proxyResult,
                                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                            )
                        }
                        if (uiState.proxyLastTested > 0L) {
                            val formatted = SimpleDateFormat("yyyy/MM/dd HH:mm:ss", Locale.getDefault())
                                .format(Date(uiState.proxyLastTested))
                            Text(
                                text = stringResource(R.string.settings_proxy_last_tested, formatted),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        }

        // ── 3. Bulk Actions ──────────────────────────────────────────────────
        SettingsSectionCard(
            title = stringResource(R.string.settings_section_bulk_actions),
            highlighted = highlightedSection == SettingsSection.BULK_ACTIONS,
            modifier = modifierForSection(SettingsSection.BULK_ACTIONS),
        ) {
            AccessibleSwitchRow(
                checked = uiState.bulkActionsKeepScreenOn,
                onCheckedChange = viewModel::onBulkActionsKeepScreenOnChange,
                label = stringResource(R.string.settings_bulk_keep_screen_on_label),
                description = if (mdmLocks.bulkKeepScreenOnLocked) {
                    stringResource(R.string.ctx_sheet_mdm_locked_caption)
                } else {
                    stringResource(R.string.settings_bulk_keep_screen_on_desc)
                },
                enabled = !mdmLocks.bulkKeepScreenOnLocked,
                labelFontWeight = FontWeight.Medium,
            )
        }

        // ── 4. Diagnostics & logging ─────────────────────────────────────────
        SettingsSectionCard(
            title = stringResource(R.string.settings_section_logging),
            liveValue = stringResource(
                if (uiState.appLoggingEnabled) R.string.manage_status_on else R.string.manage_status_off
            ),
            highlighted = highlightedSection == SettingsSection.LOGGING,
            modifier = modifierForSection(SettingsSection.LOGGING),
        ) {
            AccessibleSwitchRow(
                checked = uiState.appLoggingEnabled,
                onCheckedChange = viewModel::onAppLoggingEnabledChange,
                label = stringResource(R.string.settings_logging_enable_label),
                description = if (mdmLocks.appLoggingLocked) {
                    stringResource(R.string.ctx_sheet_mdm_locked_caption)
                } else {
                    stringResource(R.string.settings_logging_enable_desc)
                },
                enabled = !mdmLocks.appLoggingLocked,
                labelFontWeight = FontWeight.Medium,
            )

            Spacer(Modifier.height(10.dp))

            AccessibleSwitchRow(
                checked = uiState.appVerboseLoggingEnabled,
                onCheckedChange = viewModel::onVerboseLoggingEnabledChange,
                label = stringResource(R.string.settings_logging_verbose_label),
                description = if (mdmLocks.verboseLoggingLocked) {
                    stringResource(R.string.ctx_sheet_mdm_locked_caption)
                } else {
                    stringResource(R.string.settings_logging_verbose_desc)
                },
                enabled = uiState.appLoggingEnabled && !mdmLocks.verboseLoggingLocked,
                labelFontWeight = FontWeight.Medium,
            )

            Spacer(Modifier.height(12.dp))

            Text(
                text = stringResource(R.string.settings_logging_quick_peek_label),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = stringResource(R.string.settings_logging_quick_peek_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                listOf(
                    QuickLogPeekMode.SMART to R.string.settings_logging_quick_peek_smart,
                    QuickLogPeekMode.ALWAYS to R.string.settings_logging_quick_peek_always,
                    QuickLogPeekMode.OFF to R.string.settings_logging_quick_peek_off,
                ).forEach { (mode, labelRes) ->
                    FilterChip(
                        selected = uiState.quickLogPeekMode == mode,
                        onClick = { viewModel.onQuickLogPeekModeChange(mode) },
                        label = { Text(stringResource(labelRes)) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            AccessibleSwitchRow(
                checked = uiState.includeLogcatOnExport,
                onCheckedChange = viewModel::onIncludeLogcatOnExportChange,
                label = stringResource(R.string.settings_logging_include_logcat_label),
                description = stringResource(R.string.settings_logging_include_logcat_desc),
                labelFontWeight = FontWeight.Medium,
            )

            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            Spacer(Modifier.height(10.dp))

            val sizeKb = (uiState.logFileSizeBytes / 1024L).coerceAtLeast(
                if (uiState.logFileSizeBytes > 0L) 1L else 0L
            )
            Text(
                text = stringResource(R.string.settings_logging_storage_summary, uiState.logEntryCount, sizeKb),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = { onNavigateToLogs(null) },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Description,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.manage_open_app_logs_arrow),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                OutlinedButton(
                    onClick = { showClearLogsConfirm = true },
                    enabled = uiState.logEntryCount > 0,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.DeleteOutline,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.settings_proxy_btn_clear_logs))
                }
            }
        }

        // ── 5. General & About ───────────────────────────────────────────────
        val activity = remember(context) { context.findActivity() }
        SettingsSectionCard(
            title = stringResource(R.string.settings_section_general),
            liveValue = stringResource(uiState.appLanguage.labelResId),
            highlighted = highlightedSection == SettingsSection.GENERAL,
            modifier = modifierForSection(SettingsSection.GENERAL),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.settings_language_label),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
                if (mdmLocks.appLanguageLocked) {
                    MdmLockChip()
                }
            }
            Text(
                text = if (mdmLocks.appLanguageLocked) {
                    stringResource(R.string.ctx_sheet_mdm_locked_caption)
                } else {
                    stringResource(R.string.settings_language_desc)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AppLanguage.entries.forEach { language ->
                    FilterChip(
                        selected = uiState.appLanguage == language,
                        enabled = !mdmLocks.appLanguageLocked,
                        onClick = {
                            viewModel.onAppLanguageChange(language) {
                                activity?.recreate()
                            }
                        },
                        label = { Text(stringResource(language.labelResId)) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            Spacer(Modifier.height(14.dp))

            Text(
                text = stringResource(R.string.settings_clear_all_histories_label),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = stringResource(R.string.settings_clear_all_histories_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { showClearAllHistoriesConfirm = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.DeleteOutline,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(
                        if (allHistoriesCleared) R.string.settings_clear_all_histories_done
                        else R.string.settings_clear_all_histories_btn,
                    ),
                )
            }

            Spacer(Modifier.height(14.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = stringResource(R.string.manage_about_version_label),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                LiveValuePill(text = versionLabel)
            }
        }

        // ── 6. Managed by IT (ONLY shown when MDM config received) ───────────
        if (effectiveHasMdm) {
            SettingsSectionCard(
                title = stringResource(R.string.ctx_sheet_mdm_locked_caption),
                liveValue = mdmLocks.activeRestrictionCount.takeIf { it > 0 }?.toString(),
                highlighted = highlightedSection == SettingsSection.MDM,
                modifier = modifierForSection(SettingsSection.MDM)
                    .testTag(SettingsTestTags.MDM_SECTION),
            ) {
                Text(
                    text = if (mdmLocks.activeRestrictionCount > 0) {
                        stringResource(R.string.manage_mdm_summary, mdmLocks.activeRestrictionCount)
                    } else {
                        stringResource(R.string.more_tools_mdm_configured)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (onNavigateToMdmConfigs != null) {
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = onNavigateToMdmConfigs,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AdminPanelSettings,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.manage_mdm_view_btn))
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
    }

    if (showEnvSheet) {
        EnvironmentQuickSheet(
            catalog = presetCatalog,
            onSelectEnvironment = { ref, forceReapply ->
                if (onSelectEnvironment != null) {
                    onSelectEnvironment(ref, forceReapply)
                } else {
                    coroutineScope.launch {
                        PresetRepository.getInstance(context).selectEnvironment(ref, forceReapply)
                    }
                }
                showEnvSheet = false
            },
            onManageEnvironments = {
                showEnvSheet = false
                if (onManageEnvironments != null) {
                    onManageEnvironments()
                } else {
                    onNavigateToPresets()
                }
            },
            onDismiss = { showEnvSheet = false },
        )
    }

    if (showClearAllHistoriesConfirm) {
        AlertDialog(
            onDismissRequest = { showClearAllHistoriesConfirm = false },
            title = { Text(stringResource(R.string.settings_clear_all_histories_confirm_title)) },
            text = { Text(stringResource(R.string.settings_clear_all_histories_confirm_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearAllHistoriesConfirm = false
                        viewModel.onClearAllHistories {
                            allHistoriesCleared = true
                        }
                    },
                ) {
                    Text(stringResource(R.string.common_btn_clear))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearAllHistoriesConfirm = false }) {
                    Text(stringResource(R.string.common_btn_cancel))
                }
            },
        )
    }

    if (showClearLogsConfirm) {
        AlertDialog(
            onDismissRequest = { showClearLogsConfirm = false },
            title = { Text(stringResource(R.string.logs_clear_confirm_title)) },
            text = { Text(stringResource(R.string.logs_clear_confirm_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.onClearLogs()
                        showClearLogsConfirm = false
                    },
                ) {
                    Text(stringResource(R.string.logs_btn_clear))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearLogsConfirm = false }) {
                    Text(stringResource(R.string.common_btn_cancel))
                }
            },
        )
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    modifier: Modifier = Modifier,
    liveValue: String? = null,
    highlighted: Boolean = false,
    content: @Composable () -> Unit,
) {
    val targetColor = if (highlighted) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }
    val containerColor by animateColorAsState(
        targetValue = targetColor,
        animationSpec = tween(durationMillis = 400),
        label = "settings_section_highlight",
    )

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                if (!liveValue.isNullOrBlank()) {
                    LiveValuePill(text = liveValue)
                }
            }
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun LiveValuePill(text: String) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun MdmLockChip() {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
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
private fun MdmLockedInlineNotice() {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Lock,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = stringResource(R.string.ctx_sheet_mdm_locked_detail),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
