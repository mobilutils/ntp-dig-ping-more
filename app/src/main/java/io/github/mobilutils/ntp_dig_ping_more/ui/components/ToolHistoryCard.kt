package io.github.mobilutils.ntp_dig_ping_more.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.mobilutils.ntp_dig_ping_more.HistorySectionHeader

@Composable
fun <T> ToolHistoryCard(
    title: String,
    entries: List<T>,
    onClearHistory: () -> Unit,
    modifier: Modifier = Modifier,
    onEntryClick: ((T) -> Unit)? = null,
    rowVerticalPadding: Dp = 6.dp,
    listContainer: @Composable (@Composable () -> Unit) -> Unit = { content -> content() },
    leadingContent: @Composable ColumnScope.(T) -> Unit,
    trailingContent: @Composable RowScope.(T) -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            HistorySectionHeader(
                title = title,
                onClearClick = onClearHistory,
            )
            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.15f))
            listContainer {
                entries.forEachIndexed { index, entry ->
                    if (index > 0) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.10f))
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(if (onEntryClick != null) Modifier.clickable { onEntryClick(entry) } else Modifier)
                            .padding(vertical = rowVerticalPadding, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            leadingContent(entry)
                        }
                        Spacer(Modifier.width(8.dp))
                        trailingContent(entry)
                    }
                }
            }
        }
    }
}
