package io.github.mobilutils.ntp_dig_ping_more.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.mobilutils.ntp_dig_ping_more.LocalAppSnackbarHostState
import io.github.mobilutils.ntp_dig_ping_more.R
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.AppTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Accessible tap-to-copy key/value row (`Role.Button`, `>= 48.dp` min height).
 *
 * Wraps long values across multiple lines instead of ellipsizing, copies [valueToCopy] to
 * the system clipboard on tap, swaps the trailing icon to a checkmark briefly, and posts
 * a confirmation message to [LocalAppSnackbarHostState] when available.
 */
@Composable
fun CopyableValueRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueToCopy: String = value,
    monospaceValue: Boolean = false,
    snackbarMessage: String = stringResource(R.string.common_copied_value, label),
    onCopied: ((String) -> Unit)? = null,
) {
    val clipboardManager = LocalClipboardManager.current
    val snackbarHostState = LocalAppSnackbarHostState.current
    val coroutineScope = rememberCoroutineScope()
    val semanticColors = AppTheme.semanticColors
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button) {
                if (valueToCopy.isNotEmpty()) {
                    clipboardManager.setText(AnnotatedString(valueToCopy))
                    copied = true
                    onCopied?.invoke(valueToCopy)
                    if (snackbarHostState != null) {
                        coroutineScope.launch {
                            snackbarHostState.showSnackbar(
                                message = snackbarMessage,
                                duration = SnackbarDuration.Short,
                            )
                        }
                    }
                }
            }
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 4.dp, vertical = 8.dp)
            .testTag(ToolScreenTemplateTestTags.COPYABLE_VALUE_ROW),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = if (monospaceValue) FontFamily.Monospace else FontFamily.Default,
                ),
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                softWrap = true,
            )
        }
        Icon(
            imageVector = if (copied) Icons.Filled.CheckCircle else Icons.Filled.ContentCopy,
            contentDescription = stringResource(
                if (copied) R.string.common_cd_copied else R.string.common_cd_copy,
            ),
            tint = if (copied) semanticColors.success else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}
