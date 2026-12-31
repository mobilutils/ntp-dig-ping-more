package io.github.mobilutils.ntp_dig_ping_more

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withTimeoutOrNull

// ─────────────────────────────────────────────────────────────────────────────
// Shared Snackbar & badge helpers
// ─────────────────────────────────────────────────────────────────────────────

val LocalAppSnackbarHostState = staticCompositionLocalOf<SnackbarHostState?> { null }

@Composable
fun ObserveSnackbarEvents(events: Flow<UiText>, durationMs: Long? = null) {
    val snackbarHostState = LocalAppSnackbarHostState.current ?: return
    val context = LocalContext.current
    LaunchedEffect(events, snackbarHostState, durationMs) {
        events.collect { uiText ->
            val msg = uiText.resolve(context)
            if (durationMs != null) {
                withTimeoutOrNull(durationMs) {
                    snackbarHostState.showSnackbar(
                        message = msg,
                        duration = SnackbarDuration.Indefinite,
                    )
                }
                snackbarHostState.currentSnackbarData?.dismiss()
            } else {
                snackbarHostState.showSnackbar(
                    message = msg,
                    duration = SnackbarDuration.Short,
                )
            }
        }
    }
}

@Composable
fun Ipv6Badge(
    modifier: Modifier = Modifier,
    contentDescriptionText: String = stringResource(R.string.cd_ipv6_active),
    onClick: (() -> Unit)? = null,
) {
    val badgeContent: @Composable (Modifier) -> Unit = { surfaceModifier ->
        Surface(
            modifier = surfaceModifier,
            shape = RoundedCornerShape(6.dp),
            color = MaterialTheme.colorScheme.tertiaryContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.35f)),
        ) {
            Text(
                text = stringResource(R.string.badge_ipv6),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
    if (onClick != null) {
        Box(
            modifier = modifier
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(6.dp))
                .clickable(role = Role.Button, onClick = onClick)
                .semantics(mergeDescendants = true) {
                    contentDescription = contentDescriptionText
                },
            contentAlignment = Alignment.Center,
        ) {
            badgeContent(Modifier)
        }
    } else {
        badgeContent(
            modifier.semantics { contentDescription = contentDescriptionText },
        )
    }
}

@Composable
fun Ipv4Badge(
    modifier: Modifier = Modifier,
    contentDescriptionText: String = stringResource(R.string.cd_ipv4_active),
    onClick: (() -> Unit)? = null,
) {
    val badgeContent: @Composable (Modifier) -> Unit = { surfaceModifier ->
        Surface(
            modifier = surfaceModifier,
            shape = RoundedCornerShape(6.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.35f)),
        ) {
            Text(
                text = stringResource(R.string.badge_ipv4),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
    if (onClick != null) {
        Box(
            modifier = modifier
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(6.dp))
                .clickable(role = Role.Button, onClick = onClick)
                .semantics(mergeDescendants = true) {
                    contentDescription = contentDescriptionText
                },
            contentAlignment = Alignment.Center,
        ) {
            badgeContent(Modifier)
        }
    } else {
        badgeContent(
            modifier.semantics { contentDescription = contentDescriptionText },
        )
    }
}

@Composable
fun DnsBadge(
    dnsServer: String,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val description = stringResource(R.string.cd_dns_active, dnsServer)
    val badgeContent: @Composable (Modifier) -> Unit = { surfaceModifier ->
        Surface(
            modifier = surfaceModifier,
            shape = RoundedCornerShape(6.dp),
            color = MaterialTheme.colorScheme.primary,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.35f)),
        ) {
            Text(
                text = stringResource(R.string.badge_dns),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
    if (onClick != null) {
        Box(
            modifier = modifier
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(6.dp))
                .clickable(role = Role.Button, onClick = onClick)
                .semantics(mergeDescendants = true) {
                    contentDescription = description
                },
            contentAlignment = Alignment.Center,
        ) {
            badgeContent(Modifier)
        }
    } else {
        badgeContent(
            modifier.semantics { contentDescription = description },
        )
    }
}

@Composable
fun ProxyBadge(
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.primary,
    size: Dp = 18.dp,
    contentDescriptionText: String = stringResource(R.string.cd_proxy_used),
    onClick: (() -> Unit)? = null,
) {
    if (onClick != null) {
        Box(
            modifier = modifier
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(6.dp))
                .clickable(role = Role.Button, onClick = onClick)
                .semantics(mergeDescendants = true) {
                    contentDescription = contentDescriptionText
                }
                .padding(horizontal = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(id = R.drawable.ic_proxy),
                contentDescription = null,
                modifier = Modifier.size(size),
                tint = tint,
            )
        }
    } else {
        Icon(
            painter = painterResource(id = R.drawable.ic_proxy),
            contentDescription = contentDescriptionText,
            modifier = modifier.size(size),
            tint = tint,
        )
    }
}

@Composable
fun HistoryContextBadges(
    isIpv6: Boolean,
    isProxyfied: Boolean = false,
    modifier: Modifier = Modifier,
    isForcedIpv4: Boolean = false,
) {
    val showIpv4 = !isIpv6 && isForcedIpv4
    if (!isIpv6 && !showIpv4 && !isProxyfied) return
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (isIpv6) {
            Ipv6Badge(contentDescriptionText = stringResource(R.string.cd_ipv6_used))
        } else if (showIpv4) {
            Ipv4Badge(contentDescriptionText = stringResource(R.string.cd_ipv4_used))
        }
        if (isProxyfied) {
            ProxyBadge()
        }
    }
    Spacer(Modifier.width(8.dp))
}
