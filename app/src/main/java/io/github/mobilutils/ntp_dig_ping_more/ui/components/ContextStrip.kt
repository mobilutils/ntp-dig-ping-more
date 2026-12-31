package io.github.mobilutils.ntp_dig_ping_more.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.mobilutils.ntp_dig_ping_more.DnsAddressFamily
import io.github.mobilutils.ntp_dig_ping_more.R
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfig
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.AppTheme

/**
 * Identifiers for the four in-place Quick-Edit bottom sheets opened from [ContextStrip].
 */
enum class ContextQuickSheetType {
    ENVIRONMENT,
    CUSTOM_DNS,
    DNS_FAMILY,
    PROXY,
}

/**
 * Pure mapper converting between the 3-way [DnsAddressFamily] UI model (`Auto / IPv4 / IPv6`)
 * and the two persisted mutually exclusive DataStore booleans (`ipv6DnsResolution`, `ipv4DnsResolution`).
 */
object DnsFamilyMapper {

    /**
     * Converts persisted `(ipv6DnsResolution, ipv4DnsResolution)` flags into a single
     * [DnsAddressFamily]. If both flags are somehow `true`, IPv6 takes precedence to match
     * existing MDM/SettingsViewModel conflict resolution.
     */
    fun fromBooleans(
        ipv6DnsResolution: Boolean,
        ipv4DnsResolution: Boolean,
    ): DnsAddressFamily = when {
        ipv6DnsResolution -> DnsAddressFamily.IPV6_ONLY
        ipv4DnsResolution -> DnsAddressFamily.IPV4_ONLY
        else -> DnsAddressFamily.SYSTEM
    }

    /**
     * Maps a 3-way [DnsAddressFamily] back to `(ipv6DnsResolution, ipv4DnsResolution)`.
     */
    fun toBooleans(family: DnsAddressFamily): Pair<Boolean, Boolean> = when (family) {
        DnsAddressFamily.SYSTEM -> false to false
        DnsAddressFamily.IPV4_ONLY -> false to true
        DnsAddressFamily.IPV6_ONLY -> true to false
    }

    /**
     * Applies [family] to legacy boolean callbacks while preserving mutual exclusion.
     */
    fun applyTo(
        family: DnsAddressFamily,
        onIpv6Change: (Boolean) -> Unit,
        onIpv4Change: (Boolean) -> Unit,
    ) {
        when (family) {
            DnsAddressFamily.SYSTEM -> {
                onIpv6Change(false)
                onIpv4Change(false)
            }
            DnsAddressFamily.IPV4_ONLY -> {
                onIpv6Change(false)
                onIpv4Change(true)
            }
            DnsAddressFamily.IPV6_ONLY -> {
                onIpv4Change(false)
                onIpv6Change(true)
            }
        }
    }
}

/**
 * MDM lock state derived from [ManagedConfig] for the global override Quick-Edit sheets.
 */
data class ContextMdmLocks(
    val customDnsLocked: Boolean = false,
    val dnsFamilyLocked: Boolean = false,
    val proxyLocked: Boolean = false,
) {
    companion object {
        fun from(config: ManagedConfig): ContextMdmLocks = ContextMdmLocks(
            customDnsLocked = !config.dnsServer.isNullOrBlank() || config.dnsServerEnabled != null,
            dnsFamilyLocked = config.ipv6DnsResolution != null || config.ipv4DnsResolution != null,
            proxyLocked = !config.proxyPacUrl.isNullOrBlank() || config.proxyEnabled != null,
        )
    }
}

/**
 * Test tags for [ContextStrip] and [ContextQuickSheets] instrumented Compose UI tests.
 */
object ContextStripTestTags {
    const val STRIP_ROW = "context_strip_row"
    const val CHIP_ENVIRONMENT = "context_strip_chip_environment"
    const val CHIP_CUSTOM_DNS = "context_strip_chip_custom_dns"
    const val CHIP_DNS_FAMILY = "context_strip_chip_dns_family"
    const val CHIP_PROXY = "context_strip_chip_proxy"
    const val CHIP_IT_MANAGED = "context_strip_chip_it_managed"

    const val SHEET_ENVIRONMENT = "context_sheet_environment"
    const val SHEET_CUSTOM_DNS = "context_sheet_custom_dns"
    const val SHEET_DNS_FAMILY = "context_sheet_dns_family"
    const val SHEET_PROXY = "context_sheet_proxy"

    const val ENV_REAPPLY_BUTTON = "context_sheet_env_reapply"
    const val DNS_INPUT_FIELD = "context_sheet_dns_input"
    const val DNS_TEST_BUTTON = "context_sheet_dns_test"
    const val DNS_TURN_OFF_BUTTON = "context_sheet_dns_turn_off"
    const val FAMILY_NO_IPV6_WARNING = "context_sheet_family_no_ipv6_warning"
    const val FAMILY_SWITCH_AUTO_BUTTON = "context_sheet_family_switch_auto"
    const val PROXY_TEST_BUTTON = "context_sheet_proxy_test"
    const val MDM_LOCKED_BANNER = "context_sheet_mdm_locked_banner"
}

/**
 * Reusable horizontal strip of global context override chips shown below the app bar.
 *
 * Settled visibility rules:
 * - Proxy PAC chip is shown ONLY when [showProxyChip] is `true` (Curl, HTTPS Cert,
 *   Google Time Sync, Bulk Actions, Tools Home) and omitted on UDP/ICMP/local tools.
 * - IT Managed chip is shown ONLY when [hasMdmConfig] is `true`.
 * - Every chip meets the `48.dp` minimum accessible touch target height even though the
 *   visual pill container is `32.dp` tall.
 */
@Composable
fun ContextStrip(
    activeEnvironmentName: String?,
    dnsServerEnabled: Boolean,
    activeDnsServer: String,
    dnsAddressFamily: DnsAddressFamily,
    hasRoutableIpv6: Boolean,
    proxyEnabled: Boolean,
    hasMdmConfig: Boolean,
    showProxyChip: Boolean,
    onEnvironmentClick: () -> Unit,
    onCustomDnsClick: () -> Unit,
    onDnsFamilyClick: () -> Unit,
    onProxyClick: () -> Unit,
    onNavigateToMdmConfigs: () -> Unit,
    modifier: Modifier = Modifier,
    showDnsFamilyChip: Boolean = true,
    hasEnvironmentDrift: Boolean = false,
) {
    val semanticColors = AppTheme.semanticColors

    LazyRow(
        modifier = modifier
            .fillMaxWidth()
            .testTag(ContextStripTestTags.STRIP_ROW),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 1. Environment chip
        item(key = "environment") {
            val isActive = !activeEnvironmentName.isNullOrBlank()
            val label = if (isActive) {
                activeEnvironmentName!!
            } else {
                stringResource(R.string.ctx_strip_no_environment)
            }
            val (containerColor, contentColor) = when {
                isActive && hasEnvironmentDrift ->
                    semanticColors.warningContainer to semanticColors.onWarningContainer
                isActive ->
                    MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
                else ->
                    Color.Transparent to MaterialTheme.colorScheme.onSurface
            }
            ContextStripChip(
                label = label,
                selected = isActive,
                contentDescriptionText = stringResource(R.string.ctx_strip_cd_environment, label),
                onClick = onEnvironmentClick,
                leadingIcon = Icons.Filled.Layers,
                trailingIcon = Icons.Filled.ExpandMore,
                containerColor = containerColor,
                contentColor = contentColor,
                modifier = Modifier.testTag(ContextStripTestTags.CHIP_ENVIRONMENT),
            )
        }

        // 2. Custom DNS chip
        item(key = "custom_dns") {
            val cleanDns = activeDnsServer.trim()
            val isActive = dnsServerEnabled && cleanDns.isNotEmpty()
            val label = if (isActive) {
                stringResource(R.string.ctx_strip_dns_active, cleanDns)
            } else {
                stringResource(R.string.ctx_strip_dns_system)
            }
            ContextStripChip(
                label = label,
                selected = isActive,
                contentDescriptionText = stringResource(R.string.ctx_strip_cd_dns, label),
                onClick = onCustomDnsClick,
                leadingIcon = Icons.Filled.Dns,
                fontFamily = if (isActive) FontFamily.Monospace else null,
                modifier = Modifier.testTag(ContextStripTestTags.CHIP_CUSTOM_DNS),
            )
        }

        // 3. DNS Family chip (family-aware tools & Tools Home)
        if (showDnsFamilyChip) {
            item(key = "dns_family") {
                val isSelected = dnsAddressFamily != DnsAddressFamily.SYSTEM
                val isIpv6Warning = dnsAddressFamily == DnsAddressFamily.IPV6_ONLY && !hasRoutableIpv6
                val label = when (dnsAddressFamily) {
                    DnsAddressFamily.SYSTEM -> stringResource(R.string.ctx_strip_family_auto)
                    DnsAddressFamily.IPV4_ONLY -> stringResource(R.string.ctx_strip_family_ipv4)
                    DnsAddressFamily.IPV6_ONLY -> stringResource(R.string.ctx_strip_family_ipv6)
                }
                val (containerColor, contentColor) = when {
                    isIpv6Warning ->
                        semanticColors.warningContainer to semanticColors.onWarningContainer
                    isSelected ->
                        MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
                    else ->
                        Color.Transparent to MaterialTheme.colorScheme.onSurface
                }
                ContextStripChip(
                    label = label,
                    selected = isSelected,
                    contentDescriptionText = stringResource(R.string.ctx_strip_cd_family, label),
                    onClick = onDnsFamilyClick,
                    containerColor = containerColor,
                    contentColor = contentColor,
                    modifier = Modifier.testTag(ContextStripTestTags.CHIP_DNS_FAMILY),
                )
            }
        }

        // 4. Proxy PAC chip (HTTP/TLS/Bulk/Tools Home only)
        if (showProxyChip) {
            item(key = "proxy_pac") {
                val label = if (proxyEnabled) {
                    stringResource(R.string.ctx_strip_proxy_active)
                } else {
                    stringResource(R.string.ctx_strip_proxy_off)
                }
                ContextStripChip(
                    label = label,
                    selected = proxyEnabled,
                    contentDescriptionText = stringResource(R.string.ctx_strip_cd_proxy, label),
                    onClick = onProxyClick,
                    leadingPainter = painterResource(id = R.drawable.ic_proxy),
                    modifier = Modifier.testTag(ContextStripTestTags.CHIP_PROXY),
                )
            }
        }

        // 5. IT Managed chip (only when MDM config is active)
        if (hasMdmConfig) {
            item(key = "it_managed") {
                val label = stringResource(R.string.ctx_strip_it_managed)
                ContextStripChip(
                    label = label,
                    selected = true,
                    contentDescriptionText = stringResource(R.string.ctx_strip_cd_it_managed),
                    onClick = onNavigateToMdmConfigs,
                    leadingIcon = Icons.Filled.Shield,
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.testTag(ContextStripTestTags.CHIP_IT_MANAGED),
                )
            }
        }
    }
}

/**
 * Accessible chip pill: `32.dp` visual pill centered inside a `>= 48.dp` clickable touch target.
 */
@Composable
internal fun ContextStripChip(
    label: String,
    selected: Boolean,
    contentDescriptionText: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    leadingPainter: Painter? = null,
    trailingIcon: ImageVector? = null,
    fontFamily: FontFamily? = null,
    containerColor: Color = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        Color.Transparent
    },
    contentColor: Color = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    },
) {
    val border = if (selected) {
        null
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    }

    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = contentDescriptionText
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
            Row(
                modifier = Modifier.padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (leadingIcon != null) {
                    Icon(
                        imageVector = leadingIcon,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                } else if (leadingPainter != null) {
                    Icon(
                        painter = leadingPainter,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    fontFamily = fontFamily,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (trailingIcon != null) {
                    Icon(
                        imageVector = trailingIcon,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}
