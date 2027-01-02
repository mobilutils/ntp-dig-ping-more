package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.ui.components.ToolHistoryCard

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel

@Composable
fun LanScannerScreen(
    initialSubnet: String? = null,
    autoRun: Boolean = false,
    navEntryId: String? = null,
) {
    val context = LocalContext.current
    val vm: LanScannerViewModel = viewModel(factory = LanScannerViewModel.factory(context))
    ConsumeNavLaunchArgsOnce(
        navEntryId = navEntryId,
        hasLaunchPayload = !initialSubnet.isNullOrBlank() || autoRun,
    ) {
        vm.applyNavigationSubnet(initialSubnet, autoRun)
    }
    val uiState by vm.uiState.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {

        // ── 1. Subnet Info Card
        SubnetInfoCard(
            subnetInfo = uiState.subnetInfo,
            startIp = uiState.startIp,
            endIp = uiState.endIp,
            errorMsg = uiState.errorMsg?.resolve(),
            isScanning = uiState.isScanning,
            onStartIpChange = vm::onStartIpChange,
            onEndIpChange = vm::onEndIpChange,
            onRefresh = vm::refreshSubnetInfo,
        )

        // ── 2. Scan Controls & Progress
        ScanControlsBar(
            isScanning = uiState.isScanning,
            canScan = uiState.startIp.isNotBlank() && uiState.endIp.isNotBlank(),
            progress = uiState.progress,
            ipsChecked = uiState.ipsChecked,
            totalIps = uiState.totalIpsToCheck,
            foundCount = uiState.activeDevices.size,
            onQuickScan = { vm.startScan(isFullScan = false) },
            onFullScan = { vm.startScan(isFullScan = true) },
            onStop = vm::stopScan,
        )

        uiState.errorUiText?.let { notice ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                ),
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = notice.resolve(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
        }

        uiState.dnsWarning?.let { warning ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                ),
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = warning.resolve(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
        }

        // ── 3. Device List and History
        // Use a LazyColumn with different item types instead of nested scrolls
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {

            // Devices Section Title
            if (uiState.activeDevices.isNotEmpty() || uiState.isScanning) {
                item {
                    val devicesText = uiState.activeDevices.joinToString("\n") { dev ->
                        buildString {
                            append(dev.ip)
                            if (!dev.hostname.isNullOrBlank()) append(" (${dev.hostname})")
                            if (!dev.mac.isNullOrBlank()) append(" MAC:${dev.mac.uppercase()}")
                            if (dev.pingMs != null) append(" ${dev.pingMs} ms")
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.lan_scanner_label_discovered_devices, uiState.activeDevices.size),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        if (uiState.activeDevices.isNotEmpty()) {
                            CopyResultIconButton(textToCopy = { devicesText })
                        }
                    }
                }
            }

            // Discovered Devices
            items(uiState.activeDevices, key = { it.ip }) { device ->
                DeviceRow(device = device)
            }

            // History Section
            if (uiState.history.isNotEmpty() && !uiState.isScanning) {
                item {
                    Spacer(Modifier.height(16.dp))
                    HistorySection(
                        entries = uiState.history,
                        onClearHistory = vm::clearHistory,
                    )
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// UI Components
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun SubnetInfoCard(
    subnetInfo: SubnetInfo?,
    startIp: String,
    endIp: String,
    errorMsg: String?,
    isScanning: Boolean,
    onStartIpChange: (String) -> Unit,
    onEndIpChange: (String) -> Unit,
    onRefresh: () -> Unit
) {
    val focusManager = LocalFocusManager.current
    
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val icon = if (subnetInfo != null) Icons.Filled.Wifi else Icons.Filled.Warning
                val tint = if (subnetInfo != null) MaterialTheme.colorScheme.onSurfaceVariant
                else MaterialTheme.colorScheme.error
    
                Icon(
                    imageVector = icon,
                    contentDescription = stringResource(R.string.lan_scanner_cd_network_state),
                    tint = tint,
                    modifier = Modifier.size(28.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    if (subnetInfo != null) {
                        Text(
                            text = "${subnetInfo.ipAddress} (${subnetInfo.cidr})",
                            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.lan_scanner_label_no_connection),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
    
                IconButton(onClick = onRefresh, enabled = !isScanning) {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = stringResource(R.string.lan_scanner_cd_refresh_interface),
                        tint = if (isScanning) MaterialTheme.colorScheme.onSurface.copy(alpha=0.3f) else tint
                    )
                }
            }
            
            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f))
            Spacer(modifier = Modifier.height(12.dp))
            
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = startIp,
                    onValueChange = onStartIpChange,
                    label = { Text(stringResource(R.string.lan_scanner_label_start_ip)) },
                    singleLine = true,
                    enabled = !isScanning,
                    trailingIcon = {
                        if (startIp.isNotEmpty() && !isScanning) {
                            IconButton(onClick = { onStartIpChange("") }) {
                                Icon(
                                    imageVector = Icons.Filled.Clear,
                                    contentDescription = stringResource(R.string.common_btn_clear),
                                )
                            }
                        }
                    },
                    modifier = Modifier.weight(1f),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next)
                )
                OutlinedTextField(
                    value = endIp,
                    onValueChange = onEndIpChange,
                    label = { Text(stringResource(R.string.lan_scanner_label_end_ip)) },
                    singleLine = true,
                    enabled = !isScanning,
                    trailingIcon = {
                        if (endIp.isNotEmpty() && !isScanning) {
                            IconButton(onClick = { onEndIpChange("") }) {
                                Icon(
                                    imageVector = Icons.Filled.Clear,
                                    contentDescription = stringResource(R.string.common_btn_clear),
                                )
                            }
                        }
                    },
                    modifier = Modifier.weight(1f),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() })
                )
            }
            
            if (errorMsg != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = errorMsg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun ScanControlsBar(
    isScanning: Boolean,
    canScan: Boolean,
    progress: Float,
    ipsChecked: Int,
    totalIps: Int,
    foundCount: Int,
    onQuickScan: () -> Unit,
    onFullScan: () -> Unit,
    onStop: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (isScanning) {
                Button(
                    onClick = onStop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onError,
                    )
                    Spacer(Modifier.width(8.dp))
                    Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.lan_scanner_label_stop_scan), fontWeight = FontWeight.Medium)
                }
            } else {
                OutlinedButton(
                    onClick = onQuickScan,
                    enabled = canScan,
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(stringResource(R.string.lan_scanner_label_quick_scan), fontWeight = FontWeight.Medium)
                }
                
                Button(
                    onClick = onFullScan,
                    enabled = canScan,
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                ) {
                    Text(stringResource(R.string.lan_scanner_label_full_scan), fontWeight = FontWeight.Medium)
                }
            }
        }

        AnimatedVisibility(visible = isScanning || totalIps > 0) {
            Column(modifier = Modifier.padding(top = 16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.lan_scanner_label_scanned, ipsChecked, totalIps),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = stringResource(R.string.lan_scanner_label_found, foundCount),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun DeviceRow(device: LanDevice) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (device.isRouter) Icons.Filled.Router else Icons.Filled.Computer,
                contentDescription = if (device.isRouter) stringResource(R.string.lan_scanner_device_cd_router) else stringResource(R.string.lan_scanner_device_cd_device),
                tint = if (device.isRouter) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(28.dp)
            )
            Spacer(Modifier.width(16.dp))
            SelectionContainer(modifier = Modifier.weight(1f)) {
                Column {
                    Text(
                        text = device.ip,
                        style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (!device.hostname.isNullOrBlank()) {
                        Text(
                            text = device.hostname,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (!device.mac.isNullOrBlank()) {
                        Text(
                            text = "MAC: ${device.mac.uppercase()}",
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            if (device.pingMs != null) {
                Text(
                    text = "${device.pingMs} ms",
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
private fun HistorySection(
    entries: List<LanScannerHistoryEntry>,
    onClearHistory: () -> Unit,
) {
    ToolHistoryCard(
        title = stringResource(R.string.lan_scanner_history_title),
        entries = entries,
        onClearHistory = onClearHistory,
        onEntryClick = null,
        rowVerticalPadding = 10.dp,
        leadingContent = { entry ->
            Text(
                text = entry.timestamp,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val displayType = when (entry.type) {
                "Full Scan" -> stringResource(R.string.lan_scanner_label_full_scan)
                "Quick Scan" -> stringResource(R.string.lan_scanner_label_quick_scan)
                else -> entry.type
            }
            Text(
                text = "${entry.subnet} • $displayType",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        trailingContent = { entry ->
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "${entry.activeHostsCount}",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = stringResource(R.string.lan_scanner_history_label_hosts),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    )
}
