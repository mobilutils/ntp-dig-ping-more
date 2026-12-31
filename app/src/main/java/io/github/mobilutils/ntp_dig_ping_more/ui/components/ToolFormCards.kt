package io.github.mobilutils.ntp_dig_ping_more.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.mobilutils.ntp_dig_ping_more.CopyResultIconButton
import io.github.mobilutils.ntp_dig_ping_more.R
import io.github.mobilutils.ntp_dig_ping_more.SensitiveHeaderHelper
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.AppTheme

/**
 * Compact active-option summary pill displayed in the header of [CollapsibleOptionsCard].
 *
 * Set [isWarning] to `true` for risky flags (such as Curl `-k` / insecure TLS) so the pill
 * uses [AppTheme.semanticColors.warningContainer].
 */
data class OptionSummaryPill(
    val label: String,
    val isWarning: Boolean = false,
)

/**
 * Collapsible options card collapsed by default with `rememberSaveable` rotation retention
 * and active-option summary pills in its accessible header.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CollapsibleOptionsCard(
    summaryPills: List<OptionSummaryPill> = emptyList(),
    modifier: Modifier = Modifier,
    title: String = stringResource(R.string.tool_options_title),
    initiallyExpanded: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(initiallyExpanded) }
    val semanticColors = AppTheme.semanticColors
    val toggleStateDesc = stringResource(
        if (expanded) R.string.tool_options_cd_collapse else R.string.tool_options_cd_expand,
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag(ToolScreenTemplateTestTags.OPTIONS_CARD),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(role = Role.Button) { expanded = !expanded }
                    .semantics(mergeDescendants = true) {
                        stateDescription = toggleStateDesc
                    }
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .testTag(ToolScreenTemplateTestTags.OPTIONS_HEADER),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (summaryPills.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            summaryPills.forEach { pill ->
                                val pillBg = if (pill.isWarning) {
                                    semanticColors.warningContainer
                                } else {
                                    MaterialTheme.colorScheme.secondaryContainer
                                }
                                val pillFg = if (pill.isWarning) {
                                    semanticColors.onWarningContainer
                                } else {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                }
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = pillBg,
                                    contentColor = pillFg,
                                ) {
                                    Text(
                                        text = pill.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                Icon(
                    imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
            }

            if (expanded) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                        .testTag(ToolScreenTemplateTestTags.OPTIONS_BODY),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    content = content,
                )
            }
        }
    }
}

/**
 * Monospace Bulk-syntax pseudo-command preview card with 1-tap copy and optional
 * reveal/hide toggle when [hasMaskedSecrets] is `true`.
 *
 * Copying respects the current reveal state (copies the masked command by default, or
 * the revealed command only while explicitly revealed), matching `CurlScreen` security rules.
 */
@Composable
fun CommandPreviewCard(
    command: String,
    modifier: Modifier = Modifier,
    maskedCommand: String = remember(command) { SensitiveHeaderHelper.maskCurlCommand(command) },
    hasMaskedSecrets: Boolean = maskedCommand != command,
    label: String = stringResource(R.string.tool_command_preview_label),
    onCopy: ((String) -> Unit)? = null,
) {
    var revealSecrets by rememberSaveable { mutableStateOf(false) }
    val effectiveCommand = if (hasMaskedSecrets && !revealSecrets) maskedCommand else command

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag(ToolScreenTemplateTestTags.COMMAND_PREVIEW_CARD),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (hasMaskedSecrets) {
                        IconButton(
                            onClick = { revealSecrets = !revealSecrets },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag(ToolScreenTemplateTestTags.COMMAND_PREVIEW_REVEAL_BUTTON),
                        ) {
                            Icon(
                                imageVector = if (revealSecrets) {
                                    Icons.Filled.VisibilityOff
                                } else {
                                    Icons.Filled.Visibility
                                },
                                contentDescription = stringResource(
                                    if (revealSecrets) {
                                        R.string.curl_cd_hide_headers
                                    } else {
                                        R.string.curl_cd_reveal_headers
                                    }
                                ),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    CopyResultIconButton(
                        textToCopy = {
                            onCopy?.invoke(effectiveCommand)
                            effectiveCommand
                        },
                        modifier = Modifier.testTag(ToolScreenTemplateTestTags.COMMAND_PREVIEW_COPY_BUTTON),
                    )
                }
            }
            Text(
                text = effectiveCommand,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .padding(end = 8.dp)
                    .testTag(ToolScreenTemplateTestTags.COMMAND_PREVIEW_TEXT),
            )
        }
    }
}
