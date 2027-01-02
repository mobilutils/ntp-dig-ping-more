package io.github.mobilutils.ntp_dig_ping_more.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.mobilutils.ntp_dig_ping_more.R
import io.github.mobilutils.ntp_dig_ping_more.ui.theme.AppTheme

/**
 * Shared top-bar action contract hoisted by tool screens to `AppRoot` so screens
 * never instantiate a competing inner `TopAppBar` or `SnackbarHost`.
 */
data class ToolTopBarActions(
    val onHistoryClick: (() -> Unit)? = null,
    val historyCount: Int = 0,
    val onSavePresetClick: (() -> Unit)? = null,
    val isSavedAsPreset: Boolean = false,
    val isPresetModified: Boolean = false,
    val onShareClick: (() -> Unit)? = null,
)

/**
 * Navigation-entry-scoped registry for hoisted [ToolTopBarActions].
 *
 * Keying registrations by the active `NavBackStackEntry.id` (or unique screen owner key) ensures
 * an outgoing screen's `onDispose` during `NavHost` crossfade animations never clears the
 * incoming destination's actions.
 */
class TopBarActionsRegistry {
    private val entries = mutableStateMapOf<String, ToolTopBarActions>()

    fun set(entryKey: String, actions: ToolTopBarActions) {
        entries[entryKey] = actions
    }

    fun clear(entryKey: String) {
        entries.remove(entryKey)
    }

    operator fun get(entryKey: String?): ToolTopBarActions? =
        if (entryKey == null) null else entries[entryKey]
}

@Composable
fun rememberTopBarActionsRegistry(): TopBarActionsRegistry =
    remember { TopBarActionsRegistry() }

val LocalTopBarActionsRegistry = staticCompositionLocalOf<TopBarActionsRegistry?> { null }
val LocalNavEntryKey = staticCompositionLocalOf<String> { "default_nav_entry" }

/**
 * Hoists [actions] into `AppRoot`'s outer `TopAppBar` for the lifetime of the current composition.
 */
@Composable
fun RegisterTopBarActions(actions: ToolTopBarActions) {
    val registry = LocalTopBarActionsRegistry.current ?: return
    val entryKey = LocalNavEntryKey.current
    SideEffect {
        registry.set(entryKey, actions)
    }
    DisposableEffect(registry, entryKey) {
        onDispose {
            registry.clear(entryKey)
        }
    }
}

/**
 * Test tags for the Wave 2B shared Tool-Screen Template Kit.
 */
object ToolScreenTemplateTestTags {
    const val LAYOUT_LIST = "tool_screen_layout_list"
    const val STICKY_RUN_BAR = "tool_sticky_run_bar"
    const val STICKY_PRIMARY_BUTTON = "tool_sticky_primary_button"
    const val STICKY_SECONDARY_BUTTON = "tool_sticky_secondary_button"

    const val VERDICT_CARD = "verdict_summary_card"
    const val VERDICT_COPY_BUTTON = "verdict_copy_button"
    const val VERDICT_SHARE_BUTTON = "verdict_share_button"
    const val VERDICT_FIX_BUTTON = "verdict_fix_button"

    const val OPTIONS_CARD = "collapsible_options_card"
    const val OPTIONS_HEADER = "collapsible_options_header"
    const val OPTIONS_BODY = "collapsible_options_body"

    const val COMMAND_PREVIEW_CARD = "command_preview_card"
    const val COMMAND_PREVIEW_TEXT = "command_preview_text"
    const val COMMAND_PREVIEW_REVEAL_BUTTON = "command_preview_reveal_button"
    const val COMMAND_PREVIEW_COPY_BUTTON = "command_preview_copy_button"

    const val NEXT_STEP_CHIPS_ROW = "next_step_chips_row"

    const val HISTORY_SHEET = "tool_history_bottom_sheet"
    const val HISTORY_CLEAR_BUTTON = "tool_history_clear_button"
    const val HISTORY_SEE_ALL_BUTTON = "tool_history_see_all_button"

    const val COPYABLE_VALUE_ROW = "copyable_value_row"
}

/**
 * Single-[LazyColumn] tool screen scaffold with a pinned bottom [stickyBottomBar] slot
 * and automatic smooth scrolling to [summaryItemKey] whenever [autoScrollTrigger] changes.
 *
 * Intentionally contains no inner `TopAppBar` or `SnackbarHost` so it nests safely inside
 * `AppRoot`'s outer `Scaffold`.
 */
@Composable
fun ToolScreenLayout(
    modifier: Modifier = Modifier,
    lazyListState: LazyListState = rememberLazyListState(),
    autoScrollTrigger: Any? = null,
    summaryItemKey: Any? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.spacedBy(12.dp),
    stickyBottomBar: (@Composable () -> Unit)? = null,
    content: LazyListScope.() -> Unit,
) {
    val keyToIndex = remember { LinkedHashMap<Any, Int>() }

    LaunchedEffect(autoScrollTrigger, summaryItemKey) {
        if (autoScrollTrigger == null || summaryItemKey == null) return@LaunchedEffect
        var targetIndex = keyToIndex[summaryItemKey]
            ?: lazyListState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == summaryItemKey }?.index
        if (targetIndex == null) {
            withFrameNanos { }
            targetIndex = keyToIndex[summaryItemKey]
                ?: lazyListState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == summaryItemKey }?.index
        }
        if (targetIndex != null) {
            lazyListState.animateScrollToItem(targetIndex)
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            state = lazyListState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag(ToolScreenTemplateTestTags.LAYOUT_LIST),
            contentPadding = contentPadding,
            verticalArrangement = verticalArrangement,
        ) {
            keyToIndex.clear()
            KeyTrackingLazyListScope(this, keyToIndex).content()
        }

        if (stickyBottomBar != null) {
            stickyBottomBar()
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
private class KeyTrackingLazyListScope(
    private val delegate: LazyListScope,
    private val keyToIndex: MutableMap<Any, Int>,
) : LazyListScope by delegate {
    private var nextIndex = 0

    override fun item(
        key: Any?,
        contentType: Any?,
        content: @Composable LazyItemScope.() -> Unit,
    ) {
        if (key != null) {
            keyToIndex[key] = nextIndex
        }
        nextIndex++
        delegate.item(key = key, contentType = contentType, content = content)
    }

    override fun items(
        count: Int,
        key: ((index: Int) -> Any)?,
        contentType: (index: Int) -> Any?,
        itemContent: @Composable LazyItemScope.(index: Int) -> Unit,
    ) {
        if (key != null) {
            for (i in 0 until count) {
                keyToIndex[key(i)] = nextIndex + i
            }
        }
        nextIndex += count
        delegate.items(count = count, key = key, contentType = contentType, itemContent = itemContent)
    }

    @ExperimentalFoundationApi
    override fun stickyHeader(
        key: Any?,
        contentType: Any?,
        content: @Composable LazyItemScope.() -> Unit,
    ) {
        if (key != null) {
            keyToIndex[key] = nextIndex
        }
        nextIndex++
        delegate.stickyHeader(key = key, contentType = contentType, content = content)
    }
}

/**
 * Keyboard-aware, landscape-compact sticky bottom Run/Stop bar for [ToolScreenLayout].
 *
 * Supports:
 * - Idle state (`PlayArrow` + [idleLabel])
 * - Running & stoppable (`Stop` + [stopLabel] using `errorContainer` / `onErrorContainer`)
 * - Running & non-stoppable (spinner + [runningLabel], disabled)
 * - Optional live progress indicator + caption
 * - Optional secondary trailing pill button (e.g., Bulk Actions' `"Failed (N)"`)
 */
@Composable
fun StickyRunBar(
    idleLabel: String,
    isRunning: Boolean,
    onRunClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    canStop: Boolean = true,
    onStopClick: (() -> Unit)? = null,
    stopLabel: String = stringResource(R.string.common_btn_stop),
    runningLabel: String = stringResource(R.string.tool_sticky_bar_running),
    progressFraction: Float? = null,
    progressText: String? = null,
    secondaryLabel: String? = null,
    onSecondaryClick: (() -> Unit)? = null,
    secondaryEnabled: Boolean = true,
    secondaryIsWarning: Boolean = false,
) {
    val semanticColors = AppTheme.semanticColors
    val stoppableNow = isRunning && canStop && onStopClick != null

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .imePadding()
            .testTag(ToolScreenTemplateTestTags.STICKY_RUN_BAR),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

            if (isRunning && (progressFraction != null || !progressText.isNullOrBlank())) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (!progressText.isNullOrBlank()) {
                        Text(
                            text = progressText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (progressFraction != null) {
                        LinearProgressIndicator(
                            progress = { progressFraction.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp),
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp),
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = {
                        if (stoppableNow) {
                            onStopClick?.invoke()
                        } else if (!isRunning) {
                            onRunClick()
                        }
                    },
                    enabled = if (isRunning) stoppableNow else enabled,
                    shape = RoundedCornerShape(24.dp),
                    colors = if (stoppableNow) {
                        ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    } else {
                        ButtonDefaults.buttonColors()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag(ToolScreenTemplateTestTags.STICKY_PRIMARY_BUTTON),
                ) {
                    when {
                        stoppableNow -> {
                            Icon(
                                imageVector = Icons.Filled.Stop,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = stopLabel,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        isRunning -> {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = runningLabel,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        else -> {
                            Icon(
                                imageVector = Icons.Filled.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = idleLabel,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                if (secondaryLabel != null && onSecondaryClick != null) {
                    OutlinedButton(
                        onClick = onSecondaryClick,
                        enabled = secondaryEnabled,
                        shape = RoundedCornerShape(24.dp),
                        colors = if (secondaryIsWarning) {
                            ButtonDefaults.outlinedButtonColors(
                                containerColor = semanticColors.warningContainer,
                                contentColor = semanticColors.onWarningContainer,
                            )
                        } else {
                            ButtonDefaults.outlinedButtonColors()
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag(ToolScreenTemplateTestTags.STICKY_SECONDARY_BUTTON),
                    ) {
                        Text(
                            text = secondaryLabel,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
