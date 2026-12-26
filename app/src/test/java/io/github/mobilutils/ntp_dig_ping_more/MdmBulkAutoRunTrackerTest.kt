package io.github.mobilutils.ntp_dig_ping_more

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MdmBulkAutoRunTrackerTest {

    private lateinit var tracker: MdmBulkAutoRunTracker

    @Before
    fun setUp() {
        tracker = MdmBulkAutoRunTracker()
        PendingMdmBulkAutoRunStore.clear()
    }

    @After
    fun tearDown() {
        PendingMdmBulkAutoRunStore.clear()
    }

    @Test
    fun `inactive or blank policy never posts navigation or allows execution`() {
        assertNull(tracker.onPolicyObserved(null, false))
        assertNull(tracker.pendingNavigationId.value)
        assertFalse(tracker.canExecute(null, false))

        assertNull(tracker.onPolicyObserved(null, true))
        assertNull(tracker.pendingNavigationId.value)
        assertFalse(tracker.canExecute(null, true))

        assertNull(tracker.onPolicyObserved("   ", true))
        assertNull(tracker.pendingNavigationId.value)
        assertFalse(tracker.canExecute("   ", true))

        assertNull(tracker.onPolicyObserved("""{"run":{"c1":"ping 1.1.1.1"}}""", false))
        assertNull(tracker.pendingNavigationId.value)
        assertFalse(tracker.canExecute("""{"run":{"c1":"ping 1.1.1.1"}}""", false))
    }

    @Test
    fun `two-stage handoff consumes navigation and execution independently once per revision`() {
        val json = """{"run":{"c1":"ping -c 1 1.1.1.1"}}"""

        val revId = tracker.onPolicyObserved(json, bulkActionsAutoRun = true)
        assertNotNull(revId)
        assertEquals(revId, tracker.pendingNavigationId.value)
        assertTrue(tracker.canExecute(json, bulkActionsAutoRun = true))

        // AppRoot consumes navigation; BulkActionsViewModel must still be able to consume execution
        assertTrue(tracker.consumeNavigation(revId!!))
        assertNull(tracker.pendingNavigationId.value)
        assertFalse("Duplicate navigation consumption must be rejected", tracker.consumeNavigation(revId))
        assertTrue("Execution must remain eligible after navigation", tracker.canExecute(json, bulkActionsAutoRun = true))

        // BulkActionsViewModel consumes execution once
        assertTrue(tracker.consumeExecution(json, bulkActionsAutoRun = true))
        assertFalse(tracker.canExecute(json, bulkActionsAutoRun = true))
        assertFalse("Duplicate execution must be rejected", tracker.consumeExecution(json, bulkActionsAutoRun = true))

        // Re-observing the same policy (e.g., rotation, recreate, manual revisit) is a no-op
        assertEquals(revId, tracker.onPolicyObserved(json, bulkActionsAutoRun = true))
        assertNull(tracker.pendingNavigationId.value)
        assertFalse(tracker.canExecute(json, bulkActionsAutoRun = true))
    }

    @Test
    fun `updated bulk_actions_json payload while auto_run is true triggers new revision once`() {
        val jsonV1 = """{"run":{"c1":"ntp pool.ntp.org"}}"""
        val jsonV2 = """{"run":{"c1":"dig example.com"}}"""

        val rev1 = tracker.onPolicyObserved(jsonV1, bulkActionsAutoRun = true)!!
        assertTrue(tracker.consumeNavigation(rev1))
        assertTrue(tracker.consumeExecution(jsonV1, bulkActionsAutoRun = true))

        val rev2 = tracker.onPolicyObserved(jsonV2, bulkActionsAutoRun = true)
        assertNotNull(rev2)
        assertTrue("Expected newer revision ID", rev2!! > rev1)
        assertEquals(rev2, tracker.pendingNavigationId.value)
        assertTrue(tracker.consumeNavigation(rev2))
        assertTrue(tracker.consumeExecution(jsonV2, bulkActionsAutoRun = true))
        assertFalse(tracker.consumeExecution(jsonV2, bulkActionsAutoRun = true))
    }

    @Test
    fun `toggling bulk_actions_auto_run false then true re-arms same payload`() {
        val json = """{"run":{"c1":"device-info"}}"""

        val rev1 = tracker.onPolicyObserved(json, bulkActionsAutoRun = true)!!
        assertTrue(tracker.consumeNavigation(rev1))
        assertTrue(tracker.consumeExecution(json, bulkActionsAutoRun = true))

        // Admin disables auto-run
        assertNull(tracker.onPolicyObserved(json, bulkActionsAutoRun = false))
        assertNull(tracker.pendingNavigationId.value)

        // Admin re-enables auto-run with the same JSON -> treated as a new revision
        val rev2 = tracker.onPolicyObserved(json, bulkActionsAutoRun = true)
        assertNotNull(rev2)
        assertTrue(rev2!! > rev1)
        assertEquals(rev2, tracker.pendingNavigationId.value)
        assertTrue(tracker.consumeNavigation(rev2))
        assertTrue(tracker.consumeExecution(json, bulkActionsAutoRun = true))
    }

    @Test
    fun `suppressCurrentRevision yields to explicit launch while preserving future MDM revisions`() {
        val jsonV1 = """{"run":{"c1":"ping 1.1.1.1"}}"""
        val jsonV2 = """{"run":{"c2":"ping 8.8.8.8"}}"""

        tracker.onPolicyObserved(jsonV1, bulkActionsAutoRun = true)
        assertNotNull(tracker.pendingNavigationId.value)

        // Explicit ADB intent or Preset batch launch takes precedence
        tracker.suppressCurrentRevision(jsonV1, bulkActionsAutoRun = true)
        assertNull(tracker.pendingNavigationId.value)
        assertFalse(tracker.canExecute(jsonV1, bulkActionsAutoRun = true))
        assertFalse(tracker.consumeExecution(jsonV1, bulkActionsAutoRun = true))

        // Subsequent live MDM policy update with a new payload still triggers normally
        val rev2 = tracker.onPolicyObserved(jsonV2, bulkActionsAutoRun = true)
        assertNotNull(rev2)
        assertEquals(rev2, tracker.pendingNavigationId.value)
        assertTrue(tracker.canExecute(jsonV2, bulkActionsAutoRun = true))
    }
}
