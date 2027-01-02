package io.github.mobilutils.ntp_dig_ping_more.navigation

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import io.github.mobilutils.ntp_dig_ping_more.MainActivity
import io.github.mobilutils.ntp_dig_ping_more.R
import io.github.mobilutils.ntp_dig_ping_more.history.ToolId
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsKeys
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * Process-local store for static pinned-tool launcher shortcut navigation intents.
 *
 * Privacy guarantee: only accepts the 10 static interactive [ToolId] routes (never hostnames, URLs,
 * or recent targets).
 */
object PendingToolShortcutStore {
    const val ACTION_OPEN_TOOL_SHORTCUT =
        "io.github.mobilutils.ntp_dig_ping_more.action.OPEN_TOOL_SHORTCUT"
    const val EXTRA_TOOL_ROUTE = "extra_tool_route"

    private val allowedRoutes: Set<String> = ToolId.entries
        .filter { it.category != null }
        .map { it.route }
        .toSet()

    private val _pendingRoute = MutableStateFlow<String?>(null)
    val pendingRoute: StateFlow<String?> = _pendingRoute.asStateFlow()

    fun isAllowedShortcutRoute(route: String?): Boolean =
        route != null && route in allowedRoutes

    /**
     * Extracts and stages a validated static tool route from [intent].
     * Returns `true` when a valid shortcut route was staged.
     */
    fun postFromIntent(intent: Intent?): Boolean {
        if (intent?.action != ACTION_OPEN_TOOL_SHORTCUT) return false
        val route = intent.getStringExtra(EXTRA_TOOL_ROUTE)?.trim()
        if (!isAllowedShortcutRoute(route)) return false
        _pendingRoute.value = route
        return true
    }

    fun consume(): String? {
        val current = _pendingRoute.value
        _pendingRoute.value = null
        return current
    }

    fun clear() {
        _pendingRoute.value = null
    }
}

/**
 * Publishes up to [SettingsKeys.MAX_PINNED_TOOLS] static dynamic launcher shortcuts mirroring the
 * user's pinned tools on Tools Home. Never includes hostnames, URLs, or history targets.
 */
object AppShortcutsSync {

    fun filterForShortcuts(pinnedTools: List<ToolId>): List<ToolId> =
        pinnedTools
            .filter { it.category != null }
            .distinct()
            .take(SettingsKeys.MAX_PINNED_TOOLS)

    fun shortcutIdFor(tool: ToolId): String =
        "pinned_tool_${tool.name.lowercase(Locale.US)}"

    fun syncPinnedShortcuts(context: Context, pinnedTools: List<ToolId>) {
        val tools = filterForShortcuts(pinnedTools)
        runCatching {
            val shortcuts = tools.map { tool ->
                val label = context.getString(tool.titleResId)
                val launchIntent = Intent(context, MainActivity::class.java).apply {
                    action = PendingToolShortcutStore.ACTION_OPEN_TOOL_SHORTCUT
                    putExtra(PendingToolShortcutStore.EXTRA_TOOL_ROUTE, tool.route)
                    flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
                ShortcutInfoCompat.Builder(context, shortcutIdFor(tool))
                    .setShortLabel(label)
                    .setLongLabel(label)
                    .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
                    .setIntent(launchIntent)
                    .build()
            }
            ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts)
        }
    }
}
