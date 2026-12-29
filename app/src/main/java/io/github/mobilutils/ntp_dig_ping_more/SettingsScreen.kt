package io.github.mobilutils.ntp_dig_ping_more

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory
import io.github.mobilutils.ntp_dig_ping_more.logging.QuickLogPeekMode
import io.github.mobilutils.ntp_dig_ping_more.settings.AppLanguage
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsKeys
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.findActivity
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

// ─────────────────────────────────────────────────────────────────────────────
// Settings screen
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Global settings screen.
 *
 * Displays:
 *  1. A numeric text field to configure the operation timeout applied to all
 *     network-based tools.
 *  2. A Proxy/PAC configuration section with toggle, PAC URL/File segmented toggle,
 *      PAC input field, logging toggle, log viewer, and a "Test Proxy/PAC" button.
 *
 * Changes are saved immediately on valid input. If the timeout field loses
 * focus while invalid, the value is reverted to the last known-good setting.
 *
 * The top app bar (title = "Settings") is rendered by [AppRoot]'s shared
 * [Scaffold] — this composable only fills the inner content area.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    initialSection: SettingsSection? = null,
    onNavigateToLogs: (LogCategory?) -> Unit = {},
    onNavigateToPresets: () -> Unit = {},
) {
    val context = LocalContext.current
    val viewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.factory(context))
    val uiState by viewModel.uiState.collectAsState()
    var showClearLogsConfirm by remember { mutableStateOf(false) }
    val scrollState = rememberScrollState()
    val sectionOffsets = remember { mutableStateMapOf<SettingsSection, Int>() }
    var hasAutoScrolled by rememberSaveable(initialSection) { mutableStateOf(false) }

    val targetOffset = initialSection?.let { sectionOffsets[it] }
    LaunchedEffect(initialSection, targetOffset) {
        if (initialSection != null && !hasAutoScrolled && targetOffset != null) {
            hasAutoScrolled = true
            scrollState.animateScrollTo(targetOffset)
        }
    }

      // SAF launcher for PAC file selection
    val pacFilePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: android.net.Uri? ->
        uri?.let { selectedUri ->
            viewModel.onPacFileSelected(selectedUri)
          }
     }

    Column(
        modifier = Modifier
             .fillMaxSize()
             .verticalScroll(scrollState)
             .padding(horizontal = 16.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
     ) {

          // ── Network Configuration section ─────────────────────────────────────
        SettingsSectionCard(
            title = stringResource(R.string.settings_section_network),
            modifier = Modifier.onGloballyPositioned { coordinates ->
                val y = coordinates.positionInParent().y.roundToInt()
                if (sectionOffsets[SettingsSection.NETWORK] != y) {
                    sectionOffsets[SettingsSection.NETWORK] = y
                }
            },
        ) {

              // Timeout field
            OutlinedTextField(
                value = uiState.timeoutInput,
                onValueChange = viewModel::onTimeoutChange,
                modifier = Modifier
                     .fillMaxWidth()
                     .onFocusChanged { focusState ->
                          // Revert if focus leaves while input is still invalid
                        if (!focusState.isFocused && uiState.isError) {
                            viewModel.revert()
                         }
                     },
                label = { Text(stringResource(R.string.settings_label_timeout)) },
                placeholder = { Text(SettingsKeys.DEFAULT_TIMEOUT_SECONDS.toString()) },
                singleLine = true,
                isError = uiState.isError,
                supportingText = {
                    if (uiState.isError) {
                        Text(
                            text = stringResource(
                                R.string.settings_timeout_error,
                                SettingsKeys.MIN_TIMEOUT_SECONDS,
                                SettingsKeys.MAX_TIMEOUT_SECONDS,
                            ),
                            color = MaterialTheme.colorScheme.error,
                         )
                     } else {
                        Text(
                            text = stringResource(R.string.settings_timeout_hint),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                         )
                     }
                 },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
             )

            Spacer(Modifier.height(12.dp))

            // IPv6 DNS resolution checkbox
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        viewModel.onIpv6DnsResolutionChange(!uiState.ipv6DnsResolution)
                    }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(
                    checked = uiState.ipv6DnsResolution,
                    onCheckedChange = viewModel::onIpv6DnsResolutionChange,
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.settings_ipv6_dns_resolution_label),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = stringResource(R.string.settings_ipv6_dns_resolution_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (uiState.ipv6DnsResolution && !uiState.hasDeviceIpv6) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.settings_ipv6_no_device_ipv6_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Spacer(Modifier.height(8.dp))

            // IPv4 DNS resolution checkbox (mutually exclusive with IPv6)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        viewModel.onIpv4DnsResolutionChange(!uiState.ipv4DnsResolution)
                    }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(
                    checked = uiState.ipv4DnsResolution,
                    onCheckedChange = viewModel::onIpv4DnsResolutionChange,
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.settings_ipv4_dns_resolution_label),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = stringResource(R.string.settings_ipv4_dns_resolution_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (uiState.ipv4DnsResolution && !uiState.hasDeviceIpv4) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.settings_ipv4_no_device_ipv4_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
         }

          // ── Custom DNS Configuration section ────────────────────────────────
        SettingsSectionCard(
            title = stringResource(R.string.settings_section_custom_dns),
            modifier = Modifier.onGloballyPositioned { coordinates ->
                val y = coordinates.positionInParent().y.roundToInt()
                if (sectionOffsets[SettingsSection.CUSTOM_DNS] != y) {
                    sectionOffsets[SettingsSection.CUSTOM_DNS] = y
                }
            },
        ) {

            // Enable/disable toggle (full-row accessible switch)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(
                        value = uiState.dnsServerEnabled,
                        role = Role.Switch,
                        onValueChange = viewModel::onDnsServerEnabledChange,
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.settings_dns_enable_label),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = stringResource(R.string.settings_dns_enable_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = uiState.dnsServerEnabled,
                    onCheckedChange = null,
                )
            }

            Spacer(Modifier.height(16.dp))

            // Custom DNS Server field (IP[:port] or [IPv6]:port)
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
                enabled = uiState.dnsServerEnabled,
                isError = uiState.dnsServerEnabled && uiState.dnsServerError != null,
                trailingIcon = {
                    if (uiState.dnsServerEnabled && uiState.dnsServerInput.isNotEmpty()) {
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

            Spacer(Modifier.height(8.dp))

            // Quick-pick DNS chips
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.settings_dns_server_quick_picks),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.CenterVertically),
                )
                listOf("1.0.0.1", "8.8.8.8", "45.11.45.11").forEach { presetIp ->
                    val selected = uiState.dnsServerInput.trim() == presetIp
                    FilterChip(
                        selected = selected,
                        enabled = uiState.dnsServerEnabled,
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
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // Test DNS Server button (strict parity with Test Proxy/PAC)
            Button(
                onClick = viewModel::onTestDnsServer,
                enabled = uiState.dnsServerEnabled && isDnsServerValid && !uiState.isTestingDns,
                modifier = Modifier.fillMaxWidth(),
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
                Spacer(Modifier.height(12.dp))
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
                    color = if (result.success) {
                        MaterialTheme.colorScheme.secondary
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                )

                if (uiState.dnsLastTested > 0L) {
                    val formatted = SimpleDateFormat("yyyy/MM/dd HH:mm:ss", Locale.getDefault())
                        .format(Date(uiState.dnsLastTested))
                    Text(
                        text = stringResource(R.string.settings_dns_last_tested, formatted),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
         }

          // ── Proxy Configuration section ───────────────────────────────────────
        SettingsSectionCard(
            title = stringResource(R.string.settings_section_proxy),
            modifier = Modifier.onGloballyPositioned { coordinates ->
                val y = coordinates.positionInParent().y.roundToInt()
                if (sectionOffsets[SettingsSection.PROXY] != y) {
                    sectionOffsets[SettingsSection.PROXY] = y
                }
            },
        ) {

              // Enable/disable toggle (full-row accessible switch)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(
                        value = uiState.proxyEnabled,
                        role = Role.Switch,
                        onValueChange = viewModel::onProxyEnabledChange,
                    ),
                verticalAlignment = Alignment.CenterVertically,
             ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.settings_proxy_enable_label),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                     )
                    Text(
                        text = stringResource(R.string.settings_proxy_enable_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                     )
                  }
                Switch(
                    checked = uiState.proxyEnabled,
                    onCheckedChange = null,
                 )
             }

            Spacer(Modifier.height(16.dp))

              // PAC source mode toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
             ) {
                FilterChip(
                    selected = uiState.pacSourceMode == PacSourceMode.URL,
                    enabled = uiState.proxyEnabled,
                    onClick = { viewModel.onPacSourceModeChange(PacSourceMode.URL) },
                    label = { Text(stringResource(R.string.settings_proxy_pac_mode_url)) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                      ),
                  )

                FilterChip(
                    selected = uiState.pacSourceMode == PacSourceMode.FILE,
                    enabled = uiState.proxyEnabled,
                    onClick = { viewModel.onPacSourceModeChange(PacSourceMode.FILE) },
                    label = { Text(stringResource(R.string.settings_proxy_pac_mode_file)) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                      ),
                  )
             }

            Spacer(Modifier.height(8.dp))

              // PAC URL/File input — mode-aware
            OutlinedTextField(
                value = uiState.proxyPacUrl,
                onValueChange = viewModel::onProxyPacUrlChange,
                modifier = Modifier.fillMaxWidth(),
                label = {
                    Text(
                        when (uiState.pacSourceMode) {
                            PacSourceMode.URL  -> stringResource(R.string.settings_proxy_pac_label_url)
                            PacSourceMode.FILE -> stringResource(R.string.settings_proxy_pac_label_file)
                          }
                      )
                  },
                placeholder = {
                    Text(
                        when (uiState.pacSourceMode) {
                            PacSourceMode.URL  -> stringResource(R.string.settings_proxy_pac_placeholder_url)
                            PacSourceMode.FILE -> stringResource(R.string.settings_proxy_pac_placeholder_file)
                          }
                      )
                  },
                singleLine = true,
                enabled = uiState.proxyEnabled,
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
                    PacSourceMode.URL -> null         // No trailing icon for URL mode
                    PacSourceMode.FILE -> {
                        if (uiState.proxyEnabled) {
                            {
                                TextButton(
                                    onClick = { pacFilePickerLauncher.launch("*/*") },
                                  ) {
                                    Text(stringResource(R.string.settings_proxy_pac_btn_browse))
                                   }
                              }
                          } else null
                      }
                  },
             )

            Spacer(Modifier.height(8.dp))

              // ── Proxy logging toggle (full-row accessible switch) ─────────────
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(
                        value = uiState.proxyLoggingEnabled,
                        enabled = uiState.proxyEnabled,
                        role = Role.Switch,
                        onValueChange = viewModel::onProxyLoggingEnabledChange,
                    ),
                verticalAlignment = Alignment.CenterVertically,
             ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.settings_proxy_logging_label),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                     )
                    Text(
                        text = stringResource(R.string.settings_proxy_logging_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                     )
                  }
                Switch(
                    checked = uiState.proxyLoggingEnabled,
                    onCheckedChange = null,
                    enabled = uiState.proxyEnabled,
                 )
             }

              // Log action buttons (always enabled so prior PAC runs remain inspectable)
            Row(
                modifier = Modifier
                     .fillMaxWidth()
                     .padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
             ) {
                TextButton(
                    onClick = { onNavigateToLogs(LogCategory.PROXY) },
                  ) {
                    Text(stringResource(R.string.settings_proxy_btn_view_logs))
                  }
                TextButton(
                    onClick = { showClearLogsConfirm = true },
                  ) {
                    Text(stringResource(R.string.settings_proxy_btn_clear_logs))
                  }
             }

            Spacer(Modifier.height(8.dp))

              // Test Proxy/PAC button
            Button(
                onClick = viewModel::testProxy,
                enabled = uiState.proxyEnabled &&
                        uiState.proxyPacUrl.isNotBlank() &&
                        uiState.proxyPacUrlError == null &&
                         !uiState.isTestingProxy,
                modifier = Modifier.fillMaxWidth(),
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

              // Last test result
            if (uiState.proxyTestResult != null) {
                Spacer(Modifier.height(12.dp))

                val isSuccess = uiState.proxyTestResult!!.startsWith("✓")
                Text(
                    text = uiState.proxyTestResult!!,
                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    color = if (isSuccess) MaterialTheme.colorScheme.secondary
                            else MaterialTheme.colorScheme.error,
                 )

                if (uiState.proxyLastTested > 0) {
                    val formatted = SimpleDateFormat("yyyy/MM/dd HH:mm:ss", Locale.getDefault())
                         .format(Date(uiState.proxyLastTested))
                    Text(
                        text = stringResource(R.string.settings_proxy_last_tested, formatted),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                      )
                  }
              }
         }

          // ── Diagnostics & Logging section ─────────────────────────────────────
        SettingsSectionCard(title = stringResource(R.string.settings_section_logging)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.settings_logging_enable_label),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = stringResource(R.string.settings_logging_enable_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = uiState.appLoggingEnabled,
                    onCheckedChange = viewModel::onAppLoggingEnabledChange,
                )
            }

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.settings_logging_verbose_label),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = stringResource(R.string.settings_logging_verbose_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = uiState.appVerboseLoggingEnabled,
                    onCheckedChange = viewModel::onVerboseLoggingEnabledChange,
                    enabled = uiState.appLoggingEnabled,
                )
            }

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
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.settings_logging_include_logcat_label),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = stringResource(R.string.settings_logging_include_logcat_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = uiState.includeLogcatOnExport,
                    onCheckedChange = viewModel::onIncludeLogcatOnExportChange,
                )
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider(
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.15f),
            )
            Spacer(Modifier.height(12.dp))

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
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Description,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.settings_logging_btn_view_export))
                }
                OutlinedButton(
                    onClick = { showClearLogsConfirm = true },
                    enabled = uiState.logEntryCount > 0,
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

        // ── 5. Bulk Actions ──────────────────────────────────────────────────
        SettingsSectionCard(title = stringResource(R.string.settings_section_bulk_actions)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.settings_bulk_keep_screen_on_label),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = stringResource(R.string.settings_bulk_keep_screen_on_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = uiState.bulkActionsKeepScreenOn,
                    onCheckedChange = viewModel::onBulkActionsKeepScreenOnChange,
                )
            }
        }

        // ── 6. Presets Management shortcut ───────────────────────────────────
        SettingsSectionCard(title = stringResource(R.string.settings_section_presets)) {
            Text(
                text = stringResource(R.string.settings_presets_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            OutlinedButton(
                onClick = onNavigateToPresets,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    imageVector = Icons.Filled.Bookmarks,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.settings_presets_manage_btn))
            }
        }

        // ── 6. General / Language ────────────────────────────────────────────
        val activity = remember(context) { context.findActivity() }
        var showClearAllHistoriesConfirm by remember { mutableStateOf(false) }
        var allHistoriesCleared by remember { mutableStateOf(false) }
        SettingsSectionCard(title = stringResource(R.string.settings_section_general)) {
            Text(
                text = stringResource(R.string.settings_language_label),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = stringResource(R.string.settings_language_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AppLanguage.entries.forEach { language ->
                    FilterChip(
                        selected = uiState.appLanguage == language,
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
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            HorizontalDivider(
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.15f),
            )
            Spacer(Modifier.height(16.dp))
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
            Spacer(Modifier.height(10.dp))
            OutlinedButton(
                onClick = { showClearAllHistoriesConfirm = true },
                modifier = Modifier.fillMaxWidth(),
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
     }

      // ── Clear logs confirmation dialog ────────────────────────────────────────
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
                    }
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

// ─────────────────────────────────────────────────────────────────────────────
// Private composables
// ─────────────────────────────────────────────────────────────────────────────

/**
 * A card that groups related settings under a [title] header.
 *
 * @param title   Section header label.
 * @param content Slot for the settings controls inside the card.
 */
@Composable
private fun SettingsSectionCard(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
          ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
     ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
              )
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.15f),
              )
            Spacer(Modifier.height(16.dp))
            content()
          }
      }
}
