package io.github.mobilutils.ntp_dig_ping_more

import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

/**
 * One-shot Bulk Actions launch request received via Activity [Intent] (e.g., ADB automation or
 * an enterprise companion app). Each launch gets a unique monotonic [requestId] so consecutive
 * warm intents pointing to the same config URI are still delivered cleanly.
 */
data class BulkIntentLaunch(
    val requestId: Long,
    val configUri: String,
    val autoRun: Boolean,
)

/**
 * Process-scoped one-shot handoff store connecting [MainActivity] (`onCreate` and `onNewIntent`)
 * with [AppRoot] navigation and [BulkActionsScreen] / [BulkActionsViewModel] execution.
 *
 * Navigation and execution payloads are consumed independently and atomically so:
 * - configuration changes (rotation, locale `recreate()`) never re-fire a handled intent,
 * - switching away from Bulk Actions and revisiting `More → Bulk Actions` never re-executes,
 * - sending a new intent to a warm [MainActivity] immediately navigates and loads/runs.
 */
object PendingBulkIntentLaunchStore {
    const val EXTRA_AUTO_RUN = "auto_run"
    const val STATE_INITIAL_INTENT_HANDLED = "bulk_initial_intent_handled"

    private val lock = Any()
    private val nextRequestId = AtomicLong(0L)

    private val _pendingNavigation = MutableStateFlow<Long?>(null)
    val pendingNavigation: StateFlow<Long?> = _pendingNavigation.asStateFlow()

    private val _pendingLaunch = MutableStateFlow<BulkIntentLaunch?>(null)
    val pendingLaunch: StateFlow<BulkIntentLaunch?> = _pendingLaunch.asStateFlow()

    /**
     * Posts a one-shot intent launch request directly (used by tests and internal callers).
     */
    fun post(configUri: String, autoRun: Boolean): BulkIntentLaunch {
        val launch = BulkIntentLaunch(
            requestId = nextRequestId.incrementAndGet(),
            configUri = configUri,
            autoRun = autoRun,
        )
        synchronized(lock) {
            _pendingLaunch.value = launch
            _pendingNavigation.value = launch.requestId
        }
        return launch
    }

    /**
     * Extracts a Bulk Actions launch request from [intent], optionally sanitizes [intent] so the
     * URI and `auto_run` extra cannot be replayed, and posts the one-shot launch into this store.
     *
     * Callers inside `Activity.onCreate()` may pass `sanitizeData = false` so the Activity's
     * initial `Intent.data` remains intact for `Intent.filterEquals()` checks (e.g. AndroidX
     * `ActivityScenario`); `auto_run` is still stripped and replay is prevented by
     * [STATE_INITIAL_INTENT_HANDLED] and [Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY].
     *
     * Returns the posted [BulkIntentLaunch], or `null` if [intent] has no usable data URI or
     * was launched from Recents history ([Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY]).
     */
    fun postFromIntent(intent: Intent?, sanitizeData: Boolean = true): BulkIntentLaunch? {
        val launch = extractLaunch(intent) ?: return null
        sanitizeIntent(intent, clearData = sanitizeData)
        synchronized(lock) {
            _pendingLaunch.value = launch
            _pendingNavigation.value = launch.requestId
        }
        return launch
    }

    internal fun extractLaunch(intent: Intent?): BulkIntentLaunch? {
        if (intent == null) return null
        if ((intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return null
        val uriString = intent.dataString?.takeIf { it.isNotBlank() }
            ?: intent.data?.toString()?.takeIf { it.isNotBlank() }
            ?: return null
        val autoRun = intent.getBooleanExtra(EXTRA_AUTO_RUN, false)
        return BulkIntentLaunch(
            requestId = nextRequestId.incrementAndGet(),
            configUri = uriString,
            autoRun = autoRun,
        )
    }

    internal fun sanitizeIntent(intent: Intent?, clearData: Boolean = true) {
        if (intent == null) return
        if (clearData) {
            intent.data = null
        }
        intent.removeExtra(EXTRA_AUTO_RUN)
    }

    /**
     * Atomically consumes the pending navigation signal if it matches [requestId].
     * Returns `true` if consumed, or `false` if already consumed or superseded by a newer request.
     */
    fun consumeNavigation(requestId: Long): Boolean = synchronized(lock) {
        if (_pendingNavigation.value == requestId) {
            _pendingNavigation.value = null
            true
        } else {
            false
        }
    }

    /**
     * Atomically consumes the pending launch payload. When [expectedRequestId] is provided,
     * consumes only if the pending payload still matches that ID so a newer warm intent is never
     * dropped.
     */
    fun consumeLaunch(expectedRequestId: Long? = null): BulkIntentLaunch? = synchronized(lock) {
        val current = _pendingLaunch.value ?: return@synchronized null
        if (expectedRequestId != null && current.requestId != expectedRequestId) {
            return@synchronized null
        }
        _pendingLaunch.value = null
        current
    }

    /** Clears all pending state (primarily for test isolation). */
    fun clear() {
        synchronized(lock) {
            _pendingNavigation.value = null
            _pendingLaunch.value = null
        }
    }
}
