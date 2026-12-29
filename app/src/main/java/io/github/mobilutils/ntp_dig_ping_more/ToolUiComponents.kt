package io.github.mobilutils.ntp_dig_ping_more

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * Shared header row for tool history sections with an optional Clear action button
 * backed by a confirmation dialog.
 */
@Composable
fun HistorySectionHeader(
    title: String,
    onClearClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var showConfirm by remember { mutableStateOf(false) }

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = Icons.Filled.History,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (onClearClick != null) {
            TextButton(onClick = { showConfirm = true }) {
                Icon(
                    imageVector = Icons.Filled.DeleteOutline,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(R.string.common_btn_clear),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }

    if (showConfirm && onClearClick != null) {
        AlertDialog(
            onDismissRequest = { showConfirm = false },
            title = { Text(stringResource(R.string.history_clear_confirm_title)) },
            text = { Text(stringResource(R.string.history_clear_confirm_message, title)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showConfirm = false
                        onClearClick()
                    },
                ) {
                    Text(stringResource(R.string.common_btn_clear))
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirm = false }) {
                    Text(stringResource(R.string.common_btn_cancel))
                }
            },
        )
    }
}

/**
 * Compact 1-tap copy icon button for diagnostic result cards.
 * Briefly switches to a checkmark after copying.
 */
@Composable
fun CopyResultIconButton(
    textToCopy: () -> String,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    val clipboardManager = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }

    IconButton(
        onClick = {
            val content = textToCopy()
            if (content.isNotEmpty()) {
                clipboardManager.setText(AnnotatedString(content))
                copied = true
            }
        },
        modifier = modifier.size(36.dp),
    ) {
        Icon(
            imageVector = if (copied) Icons.Filled.CheckCircle else Icons.Filled.ContentCopy,
            contentDescription = stringResource(
                if (copied) R.string.common_cd_copied else R.string.common_cd_copy,
            ),
            tint = if (copied) MaterialTheme.colorScheme.secondary else tint,
            modifier = Modifier.size(18.dp),
        )
    }
}
