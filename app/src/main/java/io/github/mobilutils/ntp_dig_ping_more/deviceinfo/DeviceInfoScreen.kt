package io.github.mobilutils.ntp_dig_ping_more.deviceinfo

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.NetworkWifi
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.mobilutils.ntp_dig_ping_more.DnsServerSource
import io.github.mobilutils.ntp_dig_ping_more.DnsServerSpec
import io.github.mobilutils.ntp_dig_ping_more.LocalAppSnackbarHostState
import io.github.mobilutils.ntp_dig_ping_more.R
import io.github.mobilutils.ntp_dig_ping_more.presets.ManagedPresetProvider
import io.github.mobilutils.ntp_dig_ping_more.presets.MdmPresetDiagnostics
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.NtpDigPingMoreTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Optional runtime permission for the Device Info screen.
 *
 * ACCESS_NETWORK_STATE: Normal permission, auto-granted at install.
 * ACCESS_WIFI_STATE: Normal permission, auto-granted at install (best-effort Wi-Fi SSID on Android 8-9).
 * READ_PHONE_STATE: Optional runtime permission for telephony fields; refusing never blocks the screen.
 */
private val phonePermission = Manifest.permission.READ_PHONE_STATE

/**
 * Composable entry point for the Device Info screen.
 *
 * Uses [rememberLauncherForActivityResult] with [ActivityResultContracts] to request
 * the optional [Manifest.permission.READ_PHONE_STATE] permission. The ViewModel always
 * loads device info even when denied, showing inline notes for affected telephony fields.
 */
@Composable
fun DeviceInfoScreen(
    refreshTrigger: Int = 0,
    viewModel: DeviceInfoViewModel = viewModel(
        factory = DeviceInfoViewModel.factory(LocalContext.current)
    ),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val managedPresetProvider = remember(context) { ManagedPresetProvider.getInstance(context) }
    val presetDiagnostics by managedPresetProvider.diagnostics.collectAsStateWithLifecycle()
    val settingsRepository = remember(context) { SettingsRepository(context.applicationContext) }
    val rawDnsOverride by settingsRepository.effectiveDnsServerFlow.collectAsStateWithLifecycle(initialValue = "")
    val appDnsOverride = remember(rawDnsOverride) {
        DnsServerSpec.parse(rawDnsOverride, DnsServerSource.APP_SETTINGS)?.displayString
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = LocalAppSnackbarHostState.current

    // Track whether we should show the non-blocking denied rationale snackbar
    var shouldShowRationale by remember { mutableStateOf(false) }

    fun isPhonePermissionGranted(): Boolean = ContextCompat.checkSelfPermission(
        context, phonePermission
    ) == PackageManager.PERMISSION_GRANTED

    // ── Permission launcher for phone permission (optional telephony details) ──
    val phonePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { granted ->
            viewModel.onPermissionsResult(granted)
            if (!granted) {
                shouldShowRationale = true
            }
        }
    )

    // ── Request phone permission on first launch if needed ────────────
    LaunchedEffect(Unit) {
        val phoneGranted = isPhonePermissionGranted()
        viewModel.onPermissionsResult(phoneGranted)
        if (!phoneGranted) {
            phonePermissionLauncher.launch(phonePermission)
        }
    }

    // ── Respond to TopAppBar refresh button taps without re-triggering on entry ─
    var lastHandledRefreshTrigger by remember { mutableIntStateOf(refreshTrigger) }
    LaunchedEffect(refreshTrigger) {
        if (refreshTrigger != lastHandledRefreshTrigger) {
            lastHandledRefreshTrigger = refreshTrigger
            viewModel.onPermissionsResult(isPhonePermissionGranted())
        }
    }

    // ── Re-check permission if changed in system Settings ─────────────
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.onPermissionsResult(isPhonePermissionGranted())
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    when (val state = uiState) {
        is DeviceInfoState.Loading -> {
            LoadingContent()
        }
        is DeviceInfoState.Success -> {
            DeviceInfoContent(
                deviceInfo = state.deviceInfo,
                presetDiagnostics = presetDiagnostics,
                appDnsOverride = appDnsOverride,
            )
        }
        is DeviceInfoState.Error -> {
            ErrorContent(message = state.message)
        }
    }

    // Show rationale snackbar if permissions were denied
    if (shouldShowRationale) {
        val message = stringResource(R.string.device_info_snackbar_permissions_denied)
        val actionLabel = stringResource(R.string.device_info_snackbar_dismiss)
        LaunchedEffect(shouldShowRationale, snackbarHostState) {
            snackbarHostState?.showSnackbar(
                message = message,
                actionLabel = actionLabel
            )
            shouldShowRationale = false
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Loading state
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun LoadingContent(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(48.dp),
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.device_info_loading),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Error state
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun ErrorContent(
    message: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = Icons.Filled.Warning,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(64.dp),
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.common_label_error),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.error,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Main device info content
// ─────────────────────────────────────────────────────────────────────────────

@Composable
internal fun DeviceInfoContent(
    deviceInfo: DeviceInfo,
    presetDiagnostics: MdmPresetDiagnostics = MdmPresetDiagnostics(),
    appDnsOverride: String? = null,
    modifier: Modifier = Modifier,
) {
    val notExposedComment = stringResource(R.string.device_info_not_exposed_by_os)

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // ── Device Identity ────────────────────────────────────────────
        item {
            InfoCard(
                title = stringResource(R.string.device_info_section_device),
                icon = Icons.Filled.Smartphone,
                items = buildList {
                    add(
                        InfoItem(
                            stringResource(R.string.device_info_field_device),
                            localizedOrRaw(deviceInfo.deviceName, SystemInfoRepository::unknownFallbackLabelRes),
                        )
                    )
                    if (deviceInfo.imeiList.isNotEmpty()) {
                        deviceInfo.imeiList.forEachIndexed { index, imei ->
                            add(InfoItem(stringResource(R.string.device_info_field_imei_slot, index + 1), imei))
                        }
                    } else {
                        add(InfoItem(stringResource(R.string.device_info_field_imei), deviceInfo.imeiFallback))
                    }
                    add(InfoItem(stringResource(R.string.device_info_field_serial), deviceInfo.serialNumber))
                    add(InfoItem(stringResource(R.string.device_info_field_iccid), deviceInfo.iccid))
                    add(InfoItem(stringResource(R.string.device_info_field_android_version), deviceInfo.androidVersion))
                    add(InfoItem(stringResource(R.string.device_info_field_api_level), deviceInfo.apiLevel?.toString()))
                    add(InfoItem(stringResource(R.string.device_info_field_cpu_arch), deviceInfo.cpuAbi.joinToString(", ")))
                }
            )
        }

        // ── Time & Uptime ──────────────────────────────────────────────
        item {
            InfoCard(
                title = stringResource(R.string.device_info_section_time_uptime),
                icon = Icons.Filled.Timer,
                items = listOfNotNull(
                    InfoItem(
                        stringResource(R.string.device_info_field_current_time),
                        localizedOrRaw(deviceInfo.deviceTime, SystemInfoRepository::unknownFallbackLabelRes),
                    ),
                    InfoItem(
                        stringResource(R.string.device_info_field_time_since_boot),
                        localizedOrRaw(deviceInfo.timeSinceReboot, SystemInfoRepository::unknownFallbackLabelRes),
                    ),
                    InfoItem(
                        label = stringResource(R.string.device_info_field_since_screen_off),
                        value = localizedOrRaw(
                            deviceInfo.timeSinceScreenOff,
                            SystemInfoRepository::timeSinceScreenOffLabelRes,
                        ),
                        isComment = SystemInfoRepository.isNotExposedByOsValue(
                            deviceInfo.timeSinceScreenOff,
                            notExposedComment,
                        ),
                    ),
                )
            )
        }

        // ── Network Information ────────────────────────────────────────
        item {
            InfoCard(
                title = stringResource(R.string.device_info_section_network),
                icon = Icons.Filled.Language,
                items = listOfNotNull(
                    InfoItem(
                        stringResource(R.string.device_info_field_active_network),
                        localizedOrRaw(
                            deviceInfo.activeNetworkType,
                            SystemInfoRepository::activeNetworkTypeLabelRes,
                        ),
                    ),
                    InfoItem(stringResource(R.string.device_info_field_ipv4), deviceInfo.ipv4Address, isMonospace = true),
                    InfoItem(stringResource(R.string.device_info_field_ipv6), deviceInfo.ipv6Address, isMonospace = true),
                    InfoItem(stringResource(R.string.device_info_field_subnet_mask), deviceInfo.subnetMask, isMonospace = true),
                    InfoItem(stringResource(R.string.device_info_field_gateway), deviceInfo.defaultGateway, isMonospace = true),
                    InfoItem(
                        stringResource(R.string.device_info_field_dns_servers),
                        deviceInfo.dnsServers.joinToString(", ").takeIf { it.isNotEmpty() },
                        isMonospace = true,
                    ),
                    appDnsOverride?.let {
                        InfoItem(stringResource(R.string.device_info_field_app_dns_override), it, isMonospace = true)
                    },
                    InfoItem(stringResource(R.string.device_info_field_ntp_server), deviceInfo.ntpServer, isMonospace = true),
                )
            )
        }

        // ── Wi-Fi ──────────────────────────────────────────────────────
        item {
            InfoCard(
                title = stringResource(R.string.device_info_section_wifi),
                icon = Icons.Filled.Wifi,
                items = listOfNotNull(
                    InfoItem(stringResource(R.string.device_info_field_wifi_ssid), deviceInfo.wifiSSID),
                )
            )
        }

        // ── Mobile Carrier ─────────────────────────────────────────────
        item {
            InfoCard(
                title = stringResource(R.string.device_info_section_mobile_carrier),
                icon = Icons.Filled.CellTower,
                items = listOfNotNull(
                    InfoItem(stringResource(R.string.device_info_field_carrier), deviceInfo.carrierName),
                )
            )
        }

        // ── Battery ────────────────────────────────────────────────────
        item {
            InfoCard(
                title = stringResource(R.string.device_info_section_battery),
                icon = Icons.Filled.BatteryChargingFull,
                items = listOfNotNull(
                    InfoItem(stringResource(R.string.device_info_field_battery_level), deviceInfo.batteryLevel?.let { "$it%" }),
                    InfoItem(stringResource(R.string.device_info_field_charging), deviceInfo.isCharging?.let { if (it) stringResource(R.string.device_info_field_battery_yes) else stringResource(R.string.device_info_field_battery_no) }),
                    InfoItem(
                        stringResource(R.string.device_info_field_health),
                        localizedOrRaw(deviceInfo.batteryHealth, SystemInfoRepository::batteryHealthLabelRes),
                    ),
                )
            )
        }

        // ── Memory & Storage ───────────────────────────────────────────
        item {
            InfoCard(
                title = stringResource(R.string.device_info_section_memory_storage),
                icon = Icons.Filled.Memory,
                items = listOfNotNull(
                    InfoItem(
                        stringResource(R.string.device_info_field_ram),
                        formatMemoryOrStorageSummary(
                            total = deviceInfo.totalRam,
                            available = deviceInfo.availableRam,
                            used = deviceInfo.usedRam,
                            usedSummaryRes = R.string.device_info_summary_used_ram,
                        ),
                    ),
                    InfoItem(
                        stringResource(R.string.device_info_field_storage),
                        formatMemoryOrStorageSummary(
                            total = deviceInfo.totalStorage,
                            available = deviceInfo.availableStorage,
                            used = deviceInfo.usedStorage,
                            usedSummaryRes = R.string.device_info_summary_used_storage,
                        ),
                    ),
                )
            )
        }

        // ── Security & MDM ─────────────────────────────────────────────
        item {
            MdmStatusCard(
                deviceInfo = deviceInfo,
                presetDiagnostics = presetDiagnostics,
            )
        }

    }
}

// ─────────────────────────────────────────────────────────────────────────────
// MDM Status card
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Security & MDM card that prominently displays a shield badge when the app
 * is operating under active MDM restrictions, or shows a plain "Not managed"
 * row otherwise.
 */
@Composable
private fun MdmStatusCard(
    deviceInfo: DeviceInfo,
    presetDiagnostics: MdmPresetDiagnostics = MdmPresetDiagnostics(),
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            // Card title row
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Security,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp),
                )
                Text(
                    text = stringResource(R.string.device_info_section_security_mdm),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(Modifier.height(12.dp))

            if (deviceInfo.isAppManaged) {
                // ── Managed badge ─────────────────────────────────────
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Shield,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = stringResource(R.string.device_info_mdm_managed_badge),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                // Status detail row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    Text(
                        text = stringResource(R.string.device_info_mdm_status_label),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = localizedOrRaw(
                            deviceInfo.mdmStatus,
                            SystemInfoRepository::mdmStatusLabelRes,
                        ) ?: stringResource(R.string.device_info_mdm_managed_default),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1.5f),
                    )
                }
            } else {
                // ── Not managed row ───────────────────────────────────
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    Text(
                        text = stringResource(R.string.device_info_mdm_status_label),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = stringResource(R.string.device_info_mdm_not_managed),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.weight(1.5f),
                    )
                }
            }

            val hasPresetDiagnostics =
                presetDiagnostics.managedCount > 0 ||
                    presetDiagnostics.managedEnvironmentCount > 0 ||
                    presetDiagnostics.schemaVersion != null ||
                    presetDiagnostics.lastAppliedTimestamp != null ||
                    presetDiagnostics.lastParseError != null
            if (hasPresetDiagnostics) {
                Spacer(Modifier.height(10.dp))
                MdmDiagnosticRow(
                    label = stringResource(R.string.device_info_mdm_presets_count),
                    value = presetDiagnostics.managedCount.toString(),
                )
                if (presetDiagnostics.managedEnvironmentCount > 0) {
                    Spacer(Modifier.height(6.dp))
                    MdmDiagnosticRow(
                        label = stringResource(R.string.device_info_mdm_environments_count),
                        value = presetDiagnostics.managedEnvironmentCount.toString(),
                    )
                }
                presetDiagnostics.schemaVersion?.let { version ->
                    Spacer(Modifier.height(6.dp))
                    MdmDiagnosticRow(
                        label = stringResource(R.string.device_info_mdm_presets_schema),
                        value = "v$version",
                    )
                }
                presetDiagnostics.lastAppliedTimestamp?.let { timestamp ->
                    val formattedTime = remember(timestamp) {
                        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(timestamp))
                    }
                    Spacer(Modifier.height(6.dp))
                    MdmDiagnosticRow(
                        label = stringResource(R.string.device_info_mdm_presets_last_applied),
                        value = formattedTime,
                    )
                }
                presetDiagnostics.lastParseError?.let { errorMsg ->
                    Spacer(Modifier.height(6.dp))
                    MdmDiagnosticRow(
                        label = stringResource(R.string.device_info_mdm_presets_error),
                        value = errorMsg,
                        isError = true,
                    )
                }
            }
        }
    }
}

@Composable
private fun MdmDiagnosticRow(
    label: String,
    value: String,
    isError: Boolean = false,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1.5f),
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Reusable info card composable
// ─────────────────────────────────────────────────────────────────────────────

/**
 * A single key-value pair for display in an info card.
 */
private data class InfoItem(
    val label: String,
    val value: String?,
    val isComment: Boolean = false,
    val isMonospace: Boolean = false,
)

@Composable
private fun localizedOrRaw(
    raw: String?,
    resMapper: (String) -> Int?,
): String? {
    if (raw == null) return null
    val resId = resMapper(raw)
    return if (resId != null) stringResource(resId) else raw
}

@Composable
private fun formatMemoryOrStorageSummary(
    total: String?,
    available: String?,
    used: String?,
    @StringRes usedSummaryRes: Int,
): String {
    val unavailable = stringResource(R.string.common_label_unavailable)
    val totalValue = localizedOrRaw(total, SystemInfoRepository::unknownFallbackLabelRes) ?: unavailable
    val parts = mutableListOf(stringResource(R.string.device_info_summary_total, totalValue))
    if (available != null || used != null) {
        val availableValue = localizedOrRaw(available, SystemInfoRepository::unknownFallbackLabelRes) ?: unavailable
        parts.add(stringResource(R.string.device_info_summary_available, availableValue))
        used?.let { rawUsed ->
            val usedValue = localizedOrRaw(rawUsed, SystemInfoRepository::unknownFallbackLabelRes) ?: unavailable
            parts.add(stringResource(usedSummaryRes, usedValue))
        }
    }
    return parts.joinToString(" | ")
}

/**
 * A card containing a list of [InfoItem]s with a title and icon.
 * Used to group related device information together.
 */
@Composable
private fun InfoCard(
    title: String,
    icon: ImageVector,
    items: List<InfoItem>,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            // Title row
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp),
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(Modifier.height(12.dp))

            // Info rows
            items.forEachIndexed { index, item ->
                if (index > 0) {
                    Spacer(Modifier.height(8.dp))
                }
                InfoRow(item = item)
            }
        }
    }
}

/**
 * A single label-value row within an [InfoCard].
 */
@Composable
private fun InfoRow(item: InfoItem) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = item.label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(12.dp))
        val phoneDeniedComment = stringResource(R.string.device_info_phone_permission_denied)
        val restrictedAndroid10Comment = stringResource(R.string.device_info_restricted_android_10)
        val notExposedComment = stringResource(R.string.device_info_not_exposed_by_os)
        val isCommentValue = item.isComment ||
            item.value == null ||
            item.value == phoneDeniedComment ||
            item.value == restrictedAndroid10Comment ||
            item.value == notExposedComment
        val displayValue = item.value ?: stringResource(R.string.common_label_unavailable)
        val valueColor = if (isCommentValue)
            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
        else
            MaterialTheme.colorScheme.onSurface

        Text(
            text = displayValue,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontFamily = if (!isCommentValue && item.isMonospace)
                    FontFamily.Monospace
                else
                    FontFamily.Default,
                fontStyle = if (isCommentValue) FontStyle.Italic else FontStyle.Normal,
            ),
            fontWeight = if (isCommentValue) FontWeight.Normal else FontWeight.Medium,
            color = valueColor,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1.5f),
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Preview
// ─────────────────────────────────────────────────────────────────────────────

@Preview(showBackground = true, showSystemUi = true)
@Composable
private fun DeviceInfoScreenPreview() {
    NtpDigPingMoreTheme {
        DeviceInfoContent(
            deviceInfo = DeviceInfo(
                deviceName = "Google Pixel 7",
                imeiList = listOf("35 123456 789012 3", "35 987654 321098 7"),
                serialNumber = "Restricted by Android 10+",
                iccid = "8901 2601 2345 6789 0123",
                deviceTime = "2026-04-17 14:30:00",
                ipv4Address = "192.168.1.105",
                ipv6Address = "fe80::1234:5678:abcd:ef01",
                subnetMask = "255.255.255.0",
                defaultGateway = "192.168.1.1",
                ntpServer = "time.android.com",
                dnsServers = listOf("8.8.8.8", "8.8.4.4"),
                carrierName = "T-Mobile US",
                wifiSSID = "MyHomeNetwork",
                timeSinceReboot = "3d 5h 12m 30s",
                timeSinceScreenOff = "Not exposed by OS",
                mdmStatus = "None",
                androidVersion = "14",
                apiLevel = 34,
                batteryLevel = 78,
                isCharging = true,
                batteryHealth = "Good",
                totalRam = "8.0 GB",
                availableRam = "3.2 GB",
                usedRam = "4.8 GB",
                totalStorage = "128.0 GB",
                availableStorage = "45.3 GB",
                usedStorage = "82.7 GB",
                cpuAbi = listOf("arm64-v8a", "armeabi-v7a", "armeabi"),
                activeNetworkType = "Wi-Fi",
            )
        )
    }
}
