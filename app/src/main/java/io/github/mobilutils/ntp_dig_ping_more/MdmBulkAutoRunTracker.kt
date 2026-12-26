package io.github.mobilutils.ntp_dig_ping_more

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

/**
 * Tracks MDM `bulk_actions_auto_run` policy revisions within an app process session (or an
 * isolated ViewModel test scope) so that pushing `bulk_actions_json` + `bulk_actions_auto_run = true`:
 *
 * 1. Navigates from [AppRoot] to [BulkActionsScreen] once on startup (or upon a live policy update),
 * 2. Executes the MDM Bulk Actions payload once per policy revision/session,
 * 3. Never replays on screen rotation, `Activity.recreate()`, or manual visits to `More → Bulk Actions`,
 * 4. Yields cleanly to explicit ADB `Intent` launches ([PendingBulkIntentLaunchStore]) and user-triggered
 *    Preset/Environment batch runs ([io.github.mobilutils.ntp_dig_ping_more.presets.PendingBulkLaunchStore]),
 * 5. Re-arms automatically if an administrator pushes a different `bulk_actions_json` payload while
 *    `bulk_actions_auto_run` is `true`, or toggles `bulk_actions_auto_run` from `false` back to `true`.
 */
class MdmBulkAutoRunTracker {
    private val lock = Any()
    private val nextRevisionId = AtomicLong(0L)

    private var lastObservedAutoRunActive: Boolean = false
    private var lastObservedJson: String? = null
    private var activeRevisionId: Long? = null
    private var navigatedRevisionId: Long? = null
    private var executedRevisionId: Long? = null

    private val _pendingNavigationId = MutableStateFlow<Long?>(null)
    val pendingNavigationId: StateFlow<Long?> = _pendingNavigationId.asStateFlow()

    /**
     * Observes the current MDM Bulk Actions policy values and assigns a new revision ID whenever
     * an auto-runnable policy becomes active (`false -> true`) or changes its JSON payload.
     *
     * Returns the active revision ID when auto-run is active (`bulkActionsAutoRun == true` and
     * `bulkActionsJson` is non-blank), or `null` otherwise.
     */
    fun onPolicyObserved(
        bulkActionsJson: String?,
        bulkActionsAutoRun: Boolean,
    ): Long? = synchronized(lock) {
        val normalizedJson = bulkActionsJson?.takeIf { it.isNotBlank() }
        val isActive = bulkActionsAutoRun && normalizedJson != null
        if (!isActive) {
            lastObservedAutoRunActive = false
            lastObservedJson = null
            activeRevisionId = null
            _pendingNavigationId.value = null
            return null
        }

        val isNewRevision = !lastObservedAutoRunActive || normalizedJson != lastObservedJson
        if (isNewRevision) {
            val revId = nextRevisionId.incrementAndGet()
            lastObservedAutoRunActive = true
            lastObservedJson = normalizedJson
            activeRevisionId = revId
            if (navigatedRevisionId != revId) {
                _pendingNavigationId.value = revId
            }
        }
        return activeRevisionId
    }

    /**
     * Returns `true` if the current MDM policy is eligible to auto-execute and has not yet been
     * executed (or suppressed) for its current revision. Does not mark execution as consumed.
     */
    fun canExecute(
        bulkActionsJson: String?,
        bulkActionsAutoRun: Boolean,
    ): Boolean = synchronized(lock) {
        val revId = onPolicyObserved(bulkActionsJson, bulkActionsAutoRun) ?: return false
        executedRevisionId != revId
    }

    /**
     * Atomically consumes the pending startup/live navigation signal for [revisionId].
     * Returns `true` if navigation should proceed, or `false` if already consumed or superseded.
     */
    fun consumeNavigation(revisionId: Long): Boolean = synchronized(lock) {
        val shouldNavigate = activeRevisionId == revisionId && navigatedRevisionId != revisionId
        if (shouldNavigate) {
            navigatedRevisionId = revisionId
        }
        if (_pendingNavigationId.value == revisionId) {
            _pendingNavigationId.value = null
        }
        shouldNavigate
    }

    /**
     * Atomically marks the active policy revision for ([bulkActionsJson], [bulkActionsAutoRun])
     * as executed. Returns `true` once per revision, and `false` on subsequent calls for the same
     * revision.
     */
    fun consumeExecution(
        bulkActionsJson: String?,
        bulkActionsAutoRun: Boolean,
    ): Boolean = synchronized(lock) {
        val revId = onPolicyObserved(bulkActionsJson, bulkActionsAutoRun) ?: return false
        if (executedRevisionId == revId) {
            return false
        }
        executedRevisionId = revId
        return true
    }

    /**
     * Marks the current MDM policy revision (if active) as superseded by an explicit user or ADB
     * `Intent` launch so MDM startup auto-run does not clobber or replay over the explicit run.
     */
    fun suppressCurrentRevision(
        bulkActionsJson: String?,
        bulkActionsAutoRun: Boolean,
    ) = synchronized(lock) {
        val revId = onPolicyObserved(bulkActionsJson, bulkActionsAutoRun) ?: return
        navigatedRevisionId = revId
        executedRevisionId = revId
        if (_pendingNavigationId.value == revId) {
            _pendingNavigationId.value = null
        }
    }

    /** Resets all tracked state (used for test isolation). */
    fun clear() {
        synchronized(lock) {
            lastObservedAutoRunActive = false
            lastObservedJson = null
            activeRevisionId = null
            navigatedRevisionId = null
            executedRevisionId = null
            _pendingNavigationId.value = null
        }
    }
}

/**
 * Process-scoped [MdmBulkAutoRunTracker] connecting [AppRoot] startup/live navigation with
 * [BulkActionsViewModel] execution.
 */
object PendingMdmBulkAutoRunStore {
    val tracker = MdmBulkAutoRunTracker()

    val pendingNavigationId: StateFlow<Long?>
        get() = tracker.pendingNavigationId

    fun onPolicyObserved(bulkActionsJson: String?, bulkActionsAutoRun: Boolean): Long? =
        tracker.onPolicyObserved(bulkActionsJson, bulkActionsAutoRun)

    fun consumeNavigation(revisionId: Long): Boolean =
        tracker.consumeNavigation(revisionId)

    fun suppressCurrentRevision(bulkActionsJson: String?, bulkActionsAutoRun: Boolean) =
        tracker.suppressCurrentRevision(bulkActionsJson, bulkActionsAutoRun)

    fun clear() = tracker.clear()
}
