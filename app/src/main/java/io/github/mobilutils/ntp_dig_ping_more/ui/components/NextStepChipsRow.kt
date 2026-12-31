package io.github.mobilutils.ntp_dig_ping_more.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.mobilutils.ntp_dig_ping_more.R
import io.github.mobilutils.ntp_dig_ping_more.history.ToolId

/**
 * A single cross-tool follow-up navigation action passing [target] to [tool].
 */
data class NextStepAction(
    val tool: ToolId,
    val label: String,
    val target: String,
)

/**
 * Wrapping row of `48.dp`-touch-target [AssistChip]s passing a diagnostic target
 * (host/IP/URL) directly to sibling tools with `autoRun = true`.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NextStepChipsRow(
    actions: List<NextStepAction>,
    onNavigateToTool: (tool: ToolId, target: String, autoRun: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    title: String? = stringResource(R.string.tool_next_steps_title),
    autoRun: Boolean = true,
) {
    if (actions.isEmpty()) return

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag(ToolScreenTemplateTestTags.NEXT_STEP_CHIPS_ROW),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (!title.isNullOrBlank()) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            actions.forEach { action ->
                AssistChip(
                    onClick = { onNavigateToTool(action.tool, action.target, autoRun) },
                    label = {
                        Text(
                            text = action.label,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    },
                    trailingIcon = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
    }
}
