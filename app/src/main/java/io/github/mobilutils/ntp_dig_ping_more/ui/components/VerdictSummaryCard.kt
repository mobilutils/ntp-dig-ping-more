package io.github.mobilutils.ntp_dig_ping_more.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.mobilutils.ntp_dig_ping_more.CopyResultIconButton
import io.github.mobilutils.ntp_dig_ping_more.R
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.AppTheme

/**
 * Semantic tone for [VerdictSummaryCard], strictly mapped to WCAG AA light/dark theme tokens.
 */
enum class VerdictTone {
    SUCCESS,
    WARNING,
    ERROR,
    NEUTRAL,
}

/**
 * Shared diagnostic verdict summary card shown at the top of tool results.
 *
 * Maps [tone] strictly to [AppTheme.semanticColors] / [MaterialTheme.colorScheme] container pairs
 * (zero hardcoded hex colors), with optional 1-tap copy, share, custom metrics/gauge slot,
 * and plain-language diagnosis box with a 1-tap fix action.
 */
@Composable
fun VerdictSummaryCard(
    tone: VerdictTone,
    headline: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    copyText: (() -> String)? = null,
    onShareClick: (() -> Unit)? = null,
    diagnosisText: String? = null,
    fixLabel: String? = null,
    onFixClick: (() -> Unit)? = null,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val semanticColors = AppTheme.semanticColors
    val containerColor = when (tone) {
        VerdictTone.SUCCESS -> semanticColors.successContainer
        VerdictTone.WARNING -> semanticColors.warningContainer
        VerdictTone.ERROR -> MaterialTheme.colorScheme.errorContainer
        VerdictTone.NEUTRAL -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val contentColor = when (tone) {
        VerdictTone.SUCCESS -> semanticColors.onSuccessContainer
        VerdictTone.WARNING -> semanticColors.onWarningContainer
        VerdictTone.ERROR -> MaterialTheme.colorScheme.onErrorContainer
        VerdictTone.NEUTRAL -> MaterialTheme.colorScheme.onSurface
    }
    val icon = when (tone) {
        VerdictTone.SUCCESS -> Icons.Filled.CheckCircle
        VerdictTone.WARNING -> Icons.Filled.Warning
        VerdictTone.ERROR -> Icons.Filled.Error
        VerdictTone.NEUTRAL -> Icons.Filled.Info
    }
    val statusContentDescription = stringResource(
        when (tone) {
            VerdictTone.SUCCESS -> R.string.verdict_cd_success
            VerdictTone.WARNING -> R.string.verdict_cd_warning
            VerdictTone.ERROR -> R.string.verdict_cd_error
            VerdictTone.NEUTRAL -> R.string.verdict_cd_neutral
        }
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag(ToolScreenTemplateTestTags.VERDICT_CARD),
        shape = RoundedCornerShape(16.dp),
        color = containerColor,
        contentColor = contentColor,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = statusContentDescription,
                    tint = contentColor,
                    modifier = Modifier.size(28.dp),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = headline,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = contentColor,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = contentColor.copy(alpha = 0.88f),
                        )
                    }
                }
                if (copyText != null) {
                    CopyResultIconButton(
                        textToCopy = copyText,
                        tint = contentColor,
                        modifier = Modifier.testTag(ToolScreenTemplateTestTags.VERDICT_COPY_BUTTON),
                    )
                }
                if (onShareClick != null) {
                    IconButton(
                        onClick = onShareClick,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag(ToolScreenTemplateTestTags.VERDICT_SHARE_BUTTON),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Share,
                            contentDescription = stringResource(R.string.common_cd_share),
                            tint = contentColor,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            if (content != null) {
                content()
            }

            if (!diagnosisText.isNullOrBlank() || (fixLabel != null && onFixClick != null)) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.55f),
                    contentColor = contentColor,
                    border = BorderStroke(1.dp, contentColor.copy(alpha = 0.25f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (!diagnosisText.isNullOrBlank()) {
                            Text(
                                text = diagnosisText,
                                style = MaterialTheme.typography.bodySmall,
                                color = contentColor,
                            )
                        }
                        if (fixLabel != null && onFixClick != null) {
                            OutlinedButton(
                                onClick = onFixClick,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag(ToolScreenTemplateTestTags.VERDICT_FIX_BUTTON),
                                border = BorderStroke(1.dp, contentColor.copy(alpha = 0.55f)),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = contentColor,
                                ),
                            ) {
                                Text(
                                    text = fixLabel,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
