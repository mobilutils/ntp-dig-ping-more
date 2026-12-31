package io.github.mobilutils.ntp_dig_ping_more.presets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.mobilutils.ntp_dig_ping_more.CurlRepository
import io.github.mobilutils.ntp_dig_ping_more.DigRecordType
import io.github.mobilutils.ntp_dig_ping_more.PortScannerProtocol
import io.github.mobilutils.ntp_dig_ping_more.PortSpecParseResult
import io.github.mobilutils.ntp_dig_ping_more.PortSpecParser
import io.github.mobilutils.ntp_dig_ping_more.R
import io.github.mobilutils.ntp_dig_ping_more.ResolveTargetParseResult
import io.github.mobilutils.ntp_dig_ping_more.UiText
import io.github.mobilutils.ntp_dig_ping_more.ui.components.AccessibleSwitchRow

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun PresetFormDialog(
    editingPreset: Preset?,
    onDismiss: () -> Unit,
    onSave: (
        name: String,
        feature: PresetFeature,
        configuration: PresetConfiguration,
        ipv6: Boolean?,
        description: String?,
        tags: List<String>,
    ) -> Unit,
) {
    val draftKey = editingPreset?.ref?.toStorageKey() ?: "__create__"
    var feature by rememberSaveable(draftKey) {
        mutableStateOf(editingPreset?.feature ?: PresetFeature.PING)
    }
    var featureMenuExpanded by remember { mutableStateOf(false) }

    var name by rememberSaveable(draftKey) { mutableStateOf(editingPreset?.name ?: "") }
    var description by rememberSaveable(draftKey) { mutableStateOf(editingPreset?.description ?: "") }
    var tagsInput by rememberSaveable(draftKey) { mutableStateOf(editingPreset?.tags?.joinToString(", ") ?: "") }
    var ipv6Override by rememberSaveable(draftKey) { mutableStateOf(editingPreset?.ipv6) }

    // Per-feature config states initialized from editingPreset when present
    val initNtp = editingPreset?.configuration as? NtpPresetConfig
    val initDig = editingPreset?.configuration as? DigPresetConfig
    val initPing = editingPreset?.configuration as? PingPresetConfig
    val initScan = editingPreset?.configuration as? PortScanPresetConfig
    val initCert = editingPreset?.configuration as? HttpsCertPresetConfig
    val initTrace = editingPreset?.configuration as? TraceroutePresetConfig
    val initCurl = editingPreset?.configuration as? CurlPresetConfig

    var ntpServer by rememberSaveable(draftKey) { mutableStateOf(initNtp?.server ?: "pool.ntp.org") }
    var ntpPort by rememberSaveable(draftKey) { mutableStateOf((initNtp?.port ?: 123).toString()) }
    var digServer by rememberSaveable(draftKey) { mutableStateOf(initDig?.server ?: "") }
    var digFqdn by rememberSaveable(draftKey) { mutableStateOf(initDig?.fqdn ?: "") }
    var digRecordTypes by rememberSaveable(draftKey, stateSaver = DigRecordTypesSaver) {
        mutableStateOf(
            DigRecordType.canonicalOrder(initDig?.recordTypes ?: DigRecordType.DEFAULT_SELECTION)
        )
    }
    var pingHost by rememberSaveable(draftKey) { mutableStateOf(initPing?.host ?: "") }
    var scanHost by rememberSaveable(draftKey) { mutableStateOf(initScan?.host ?: "") }
    var scanPorts by rememberSaveable(draftKey) { mutableStateOf(initScan?.ports ?: "1-1024") }
    var scanProto by rememberSaveable(draftKey) { mutableStateOf(initScan?.protocol ?: PortScannerProtocol.TCP) }
    var certHost by rememberSaveable(draftKey) { mutableStateOf(initCert?.host ?: "") }
    var certPort by rememberSaveable(draftKey) { mutableStateOf((initCert?.port ?: 443).toString()) }
    var traceTarget by rememberSaveable(draftKey) { mutableStateOf(initTrace?.target ?: "") }
    var traceMaxHops by rememberSaveable(draftKey) {
        mutableStateOf(initTrace?.normalizedMaxHops()?.toString() ?: "")
    }
    val initialCurlConversion = remember(editingPreset) {
        if (initCurl != null && !initCurl.resolveTargetMode && initCurl.resolveRules.isNotEmpty()) {
            CurlRepository.convertRulesToResolveTarget(
                rawTarget = initCurl.target,
                https = initCurl.https,
                resolveRules = initCurl.resolveRules,
            )
        } else {
            null
        }
    }
    var curlTarget by rememberSaveable(draftKey) {
        mutableStateOf(initialCurlConversion?.resolveTarget ?: initCurl?.target ?: "")
    }
    var curlHttps by rememberSaveable(draftKey) { mutableStateOf(initCurl?.https ?: true) }
    var curlOptions by rememberSaveable(draftKey, stateSaver = CurlOptionsSaver) {
        mutableStateOf(initCurl?.options ?: emptySet())
    }
    var curlResolveTargetMode by rememberSaveable(draftKey) {
        mutableStateOf((initCurl?.resolveTargetMode == true) || (initialCurlConversion?.resolveTarget != null))
    }
    var curlHeadersRaw by rememberSaveable(draftKey) {
        mutableStateOf(
            initCurl?.headers?.joinToString("\n") { "${it.first}: ${it.second}" } ?: ""
        )
    }
    var curlUserAgent by rememberSaveable(draftKey) { mutableStateOf(initCurl?.userAgent ?: "") }
    var validationError by remember { mutableStateOf<UiText?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (editingPreset != null) {
                        R.string.preset_mgmt_dialog_edit_title
                    } else {
                        R.string.preset_mgmt_dialog_create_title
                    }
                )
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (editingPreset == null) {
                    ExposedDropdownMenuBox(
                        expanded = featureMenuExpanded,
                        onExpandedChange = { featureMenuExpanded = it },
                    ) {
                        OutlinedTextField(
                            value = stringResource(featureLabelRes(feature)),
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(stringResource(R.string.preset_mgmt_label_tool)) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = featureMenuExpanded) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .menuAnchor(MenuAnchorType.PrimaryNotEditable),
                        )
                        ExposedDropdownMenu(
                            expanded = featureMenuExpanded,
                            onDismissRequest = { featureMenuExpanded = false },
                        ) {
                            PresetFeature.entries.forEach { candidate ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(featureLabelRes(candidate))) },
                                    onClick = {
                                        feature = candidate
                                        featureMenuExpanded = false
                                    },
                                )
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { if (it.length <= PresetValidator.MAX_NAME_LENGTH) name = it },
                    label = { Text(stringResource(R.string.preset_label_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                when (feature) {
                    PresetFeature.NTP -> {
                        OutlinedTextField(
                            value = ntpServer,
                            onValueChange = { ntpServer = it },
                            label = { Text(stringResource(R.string.preset_mgmt_label_server)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = ntpPort,
                            onValueChange = { ntpPort = it },
                            label = { Text(stringResource(R.string.preset_mgmt_label_port)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    PresetFeature.DIG -> {
                        OutlinedTextField(
                            value = digServer,
                            onValueChange = { digServer = it },
                            label = { Text(stringResource(R.string.preset_mgmt_label_dns_server)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = digFqdn,
                            onValueChange = { digFqdn = it },
                            label = { Text(stringResource(R.string.preset_mgmt_label_fqdn)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = stringResource(R.string.dig_label_record_types),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                DigRecordType.entries.forEach { type ->
                                    val selected = type in digRecordTypes
                                    FilterChip(
                                        selected = selected,
                                        onClick = {
                                            val updated = if (selected) {
                                                if (digRecordTypes.size <= 1) digRecordTypes else digRecordTypes - type
                                            } else {
                                                DigRecordType.canonicalOrder(digRecordTypes + type)
                                            }
                                            digRecordTypes = updated
                                        },
                                        label = { Text(type.displayName) },
                                    )
                                }
                            }
                        }
                    }
                    PresetFeature.PING -> {
                        OutlinedTextField(
                            value = pingHost,
                            onValueChange = { pingHost = it },
                            label = { Text(stringResource(R.string.preset_mgmt_label_host)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    PresetFeature.PORT_SCANNER -> {
                        OutlinedTextField(
                            value = scanHost,
                            onValueChange = { scanHost = it },
                            label = { Text(stringResource(R.string.preset_mgmt_label_host)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = scanPorts,
                            onValueChange = { scanPorts = it },
                            label = { Text(stringResource(R.string.preset_mgmt_label_ports)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PortScannerProtocol.entries.forEach { proto ->
                                FilterChip(
                                    selected = scanProto == proto,
                                    onClick = { scanProto = proto },
                                    label = { Text(proto.name) },
                                )
                            }
                        }
                    }
                    PresetFeature.HTTPS_CERT -> {
                        OutlinedTextField(
                            value = certHost,
                            onValueChange = { certHost = it },
                            label = { Text(stringResource(R.string.preset_mgmt_label_host)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = certPort,
                            onValueChange = { certPort = it },
                            label = { Text(stringResource(R.string.preset_mgmt_label_port)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    PresetFeature.TRACEROUTE -> {
                        OutlinedTextField(
                            value = traceTarget,
                            onValueChange = { traceTarget = it },
                            label = { Text(stringResource(R.string.preset_mgmt_label_host)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = traceMaxHops,
                            onValueChange = { raw ->
                                if (raw.all { it.isDigit() } && raw.length <= 3) {
                                    traceMaxHops = raw
                                }
                            },
                            label = { Text(stringResource(R.string.preset_mgmt_label_max_hops)) },
                            placeholder = { Text(stringResource(R.string.traceroute_placeholder_max_hops)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    PresetFeature.CURL -> {
                        OutlinedTextField(
                            value = curlTarget,
                            onValueChange = { raw ->
                                val trimmedLeading = raw.trimStart()
                                curlTarget = when {
                                    trimmedLeading.startsWith("https://", ignoreCase = true) -> {
                                        curlHttps = true
                                        trimmedLeading.substring(8)
                                    }
                                    trimmedLeading.startsWith("http://", ignoreCase = true) -> {
                                        curlHttps = false
                                        trimmedLeading.substring(7)
                                    }
                                    else -> raw
                                }
                            },
                            label = {
                                Text(
                                    stringResource(
                                        if (curlResolveTargetMode) {
                                            R.string.curl_label_target_resolve
                                        } else {
                                            R.string.preset_mgmt_label_target_url
                                        }
                                    )
                                )
                            },
                            placeholder = if (curlResolveTargetMode) {
                                { Text(stringResource(R.string.curl_placeholder_target_resolve)) }
                            } else {
                                null
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        AccessibleSwitchRow(
                            checked = curlHttps,
                            onCheckedChange = { curlHttps = it },
                            label = stringResource(R.string.preset_mgmt_label_use_https),
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            CurlOption.entries.forEach { opt ->
                                FilterChip(
                                    selected = opt in curlOptions,
                                    onClick = {
                                        curlOptions = if (opt in curlOptions) curlOptions - opt else curlOptions + opt
                                    },
                                    label = { Text(opt.name) },
                                )
                            }
                            FilterChip(
                                selected = curlResolveTargetMode,
                                onClick = {
                                    if (curlResolveTargetMode) {
                                        CurlRepository.stripResolveTarget(curlTarget, curlHttps)?.let { (clean, httpsFromScheme) ->
                                            if (httpsFromScheme != null) curlHttps = httpsFromScheme
                                            curlTarget = clean
                                        }
                                        curlResolveTargetMode = false
                                    } else {
                                        curlResolveTargetMode = true
                                    }
                                },
                                label = { Text(stringResource(R.string.preset_badge_resolve)) },
                            )
                        }
                        if (initialCurlConversion != null &&
                            (initialCurlConversion.hasMultipleMatchingRules || initialCurlConversion.hasUnconvertibleRules)
                        ) {
                            Text(
                                text = stringResource(
                                    if (initialCurlConversion.resolveTarget != null) {
                                        R.string.curl_preset_resolve_warning_partial
                                    } else {
                                        R.string.curl_preset_resolve_warning_unsupported
                                    }
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                        }
                        OutlinedTextField(
                            value = curlHeadersRaw,
                            onValueChange = { curlHeadersRaw = it },
                            label = { Text(stringResource(R.string.preset_mgmt_label_curl_headers)) },
                            minLines = 2,
                            maxLines = 4,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = curlUserAgent,
                            onValueChange = { curlUserAgent = it },
                            label = { Text(stringResource(R.string.preset_mgmt_label_user_agent)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                if (feature.supportsIpv6Override) {
                    Text(
                        text = stringResource(R.string.preset_label_ipv6_override),
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = ipv6Override == null,
                            onClick = { ipv6Override = null },
                            label = { Text(stringResource(R.string.preset_ipv6_follow_settings)) },
                        )
                        FilterChip(
                            selected = ipv6Override == true,
                            onClick = { ipv6Override = true },
                            label = { Text(stringResource(R.string.preset_ipv6_force_ipv6)) },
                        )
                        FilterChip(
                            selected = ipv6Override == false,
                            onClick = { ipv6Override = false },
                            label = { Text(stringResource(R.string.preset_ipv6_force_ipv4)) },
                        )
                    }
                }

                OutlinedTextField(
                    value = description,
                    onValueChange = { if (it.length <= PresetValidator.MAX_DESCRIPTION_LENGTH) description = it },
                    label = { Text(stringResource(R.string.preset_label_description)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = tagsInput,
                    onValueChange = { tagsInput = it },
                    label = { Text(stringResource(R.string.preset_label_tags)) },
                    placeholder = { Text(stringResource(R.string.preset_placeholder_tags)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                validationError?.let { err ->
                    Text(
                        text = err.resolve(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val builtConfig = runCatching {
                        when (feature) {
                            PresetFeature.NTP -> NtpPresetConfig(
                                server = ntpServer.trim(),
                                port = ntpPort.trim().toIntOrNull() ?: -1,
                            )
                            PresetFeature.DIG -> DigPresetConfig(
                                server = digServer.trim(),
                                fqdn = digFqdn.trim(),
                                recordTypes = DigRecordType.canonicalOrder(digRecordTypes),
                            )
                            PresetFeature.PING -> PingPresetConfig(host = pingHost.trim())
                            PresetFeature.PORT_SCANNER -> {
                                val parsed = PortSpecParser.parse(scanPorts.trim())
                                require(parsed is PortSpecParseResult.Valid) { "Invalid port specification" }
                                PortScanPresetConfig(
                                    host = scanHost.trim(),
                                    ports = parsed.canonicalSpec,
                                    protocol = scanProto,
                                )
                            }
                            PresetFeature.HTTPS_CERT -> HttpsCertPresetConfig(
                                host = certHost.trim(),
                                port = certPort.trim().toIntOrNull() ?: -1,
                            )
                            PresetFeature.TRACEROUTE -> {
                                val trimmedHops = traceMaxHops.trim()
                                val parsedHops = if (trimmedHops.isEmpty()) {
                                    null
                                } else {
                                    trimmedHops.toIntOrNull()
                                        ?.takeIf { it in TraceroutePresetConfig.MIN_MAX_HOPS..TraceroutePresetConfig.MAX_MAX_HOPS }
                                        ?: error("Max hops must be ${TraceroutePresetConfig.MIN_MAX_HOPS}..${TraceroutePresetConfig.MAX_MAX_HOPS}")
                                }
                                TraceroutePresetConfig(
                                    target = traceTarget.trim(),
                                    maxHops = parsedHops?.takeIf { it != TraceroutePresetConfig.DEFAULT_MAX_HOPS },
                                )
                            }
                            PresetFeature.CURL -> {
                                val headers = curlHeadersRaw.lines().mapNotNull { line ->
                                    val clean = line.trim()
                                    if (clean.isEmpty()) return@mapNotNull null
                                    val idx = clean.indexOf(':')
                                    require(idx > 0) { "Invalid header line: $clean" }
                                    clean.substring(0, idx).trim() to clean.substring(idx + 1).trim()
                                }
                                var effectiveHttps = curlHttps
                                if (curlResolveTargetMode) {
                                    when (val parsedResolve = CurlRepository.parseResolveTarget(curlTarget)) {
                                        is ResolveTargetParseResult.Error -> {
                                            error("Invalid --resolve target (expected host[:/path]:port:ip[,ip2]): ${curlTarget.trim()}")
                                        }
                                        is ResolveTargetParseResult.Success -> {
                                            parsedResolve.httpsFromScheme?.let { effectiveHttps = it }
                                        }
                                    }
                                }
                                CurlPresetConfig(
                                    target = curlTarget.trim().replaceFirst(Regex("^(?i)https?://"), ""),
                                    https = effectiveHttps,
                                    options = curlOptions,
                                    resolveTargetMode = curlResolveTargetMode,
                                    resolveRules = emptyList(),
                                    headers = headers,
                                    userAgent = curlUserAgent.trim().ifEmpty { null },
                                )
                            }
                        }
                    }.getOrElse { err ->
                        validationError = PresetValidator.errorToUiText(err, "Invalid configuration")
                        return@TextButton
                    }

                    val checkCandidate = Preset(
                        id = "tmp",
                        name = name.trim(),
                        feature = feature,
                        source = editingPreset?.source ?: PresetSource.LOCAL,
                        configuration = builtConfig,
                        ipv6 = ipv6Override,
                        description = description.trim().ifEmpty { null },
                        tags = PresetValidator.parseTagsInput(tagsInput),
                    )
                    val validation = PresetValidator.validate(checkCandidate)
                    if (validation.isFailure) {
                        validationError = validation.exceptionOrNull()
                            ?.let { PresetValidator.errorToUiText(it, "Validation failed") }
                            ?: UiText.Plain("Validation failed")
                        return@TextButton
                    }

                    onSave(
                        name.trim(),
                        feature,
                        builtConfig,
                        if (feature.supportsIpv6Override) ipv6Override else null,
                        description.trim().ifEmpty { null },
                        PresetValidator.parseTagsInput(tagsInput),
                    )
                },
            ) {
                Text(stringResource(R.string.preset_btn_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_btn_cancel))
            }
        },
    )
}

@Composable
internal fun RenameItemDialog(
    titleRes: Int,
    initialName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by rememberSaveable(initialName) { mutableStateOf(initialName) }
    val trimmed = name.trim()
    val isValid = trimmed.isNotEmpty() && trimmed.length <= PresetValidator.MAX_NAME_LENGTH

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(titleRes)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { if (it.length <= PresetValidator.MAX_NAME_LENGTH) name = it },
                label = { Text(stringResource(R.string.preset_label_name)) },
                singleLine = true,
                isError = trimmed.isEmpty(),
                supportingText = if (trimmed.isEmpty()) {
                    { Text(stringResource(R.string.preset_error_name_required)) }
                } else null,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(trimmed) },
                enabled = isValid,
            ) {
                Text(stringResource(R.string.preset_btn_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_btn_cancel))
            }
        },
    )
}

