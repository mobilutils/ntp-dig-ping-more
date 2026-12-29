package io.github.mobilutils.ntp_dig_ping_more.ui.components

import androidx.compose.foundation.ScrollState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Draws a thin vertical scrollbar on the right edge of the composable,
 * derived from [scrollState].
 */
internal fun Modifier.verticalScrollbar(
    scrollState: ScrollState,
    width: Dp = 4.dp,
    color: Color = Color.Gray.copy(alpha = 0.5f),
): Modifier = this.drawWithContent {
    drawContent()
    val contentHeight = scrollState.maxValue.toFloat() + size.height
    if (contentHeight <= size.height) return@drawWithContent

    val thumbHeightPx = (size.height / contentHeight) * size.height
    val thumbTopPx = (scrollState.value.toFloat() / contentHeight) * size.height
    val barWidth = width.toPx()

    drawRoundRect(
        color = color,
        topLeft = Offset(size.width - barWidth, thumbTopPx),
        size = Size(barWidth, thumbHeightPx),
        cornerRadius = CornerRadius(barWidth / 2),
    )
}
