package io.github.mobilutils.ntp_dig_ping_more

import android.content.Intent
import android.net.Uri
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BulkIntentLaunchStoreTest {

    @Before
    fun setUp() {
        PendingBulkIntentLaunchStore.clear()
    }

    @After
    fun tearDown() {
        PendingBulkIntentLaunchStore.clear()
    }

    @Test
    fun `postFromIntent extracts uri and autoRun and sanitizes intent`() {
        val intent = mockk<Intent>(relaxed = true)
        every { intent.flags } returns 0
        every { intent.dataString } returns "file:///data/user/0/app/files/test.json"
        every { intent.getBooleanExtra(PendingBulkIntentLaunchStore.EXTRA_AUTO_RUN, false) } returns true

        val posted = PendingBulkIntentLaunchStore.postFromIntent(intent)

        assertNotNull(posted)
        assertEquals("file:///data/user/0/app/files/test.json", posted!!.configUri)
        assertTrue(posted.autoRun)
        assertEquals(posted.requestId, PendingBulkIntentLaunchStore.pendingNavigation.value)
        assertEquals(posted, PendingBulkIntentLaunchStore.pendingLaunch.value)
        verify(exactly = 1) { intent.data = null }
        verify(exactly = 1) { intent.removeExtra(PendingBulkIntentLaunchStore.EXTRA_AUTO_RUN) }
    }

    @Test
    fun `postFromIntent falls back to intent data uri when dataString is null`() {
        val uri = mockk<Uri>()
        every { uri.toString() } returns "content://example/config.json"
        val intent = mockk<Intent>(relaxed = true)
        every { intent.flags } returns 0
        every { intent.dataString } returns null
        every { intent.data } returns uri
        every { intent.getBooleanExtra(PendingBulkIntentLaunchStore.EXTRA_AUTO_RUN, false) } returns false

        val posted = PendingBulkIntentLaunchStore.postFromIntent(intent)

        assertNotNull(posted)
        assertEquals("content://example/config.json", posted!!.configUri)
        assertFalse(posted.autoRun)
    }

    @Test
    fun `postFromIntent ignores null intent, missing uri, and blank uri`() {
        assertNull(PendingBulkIntentLaunchStore.postFromIntent(null))

        val emptyIntent = mockk<Intent>(relaxed = true)
        every { emptyIntent.flags } returns 0
        every { emptyIntent.dataString } returns null
        every { emptyIntent.data } returns null
        assertNull(PendingBulkIntentLaunchStore.postFromIntent(emptyIntent))

        val blankIntent = mockk<Intent>(relaxed = true)
        every { blankIntent.flags } returns 0
        every { blankIntent.dataString } returns "   "
        every { blankIntent.data } returns null
        assertNull(PendingBulkIntentLaunchStore.postFromIntent(blankIntent))

        assertNull(PendingBulkIntentLaunchStore.pendingNavigation.value)
        assertNull(PendingBulkIntentLaunchStore.pendingLaunch.value)
    }

    @Test
    fun `postFromIntent ignores intents relaunched from recents history`() {
        val intent = mockk<Intent>(relaxed = true)
        every { intent.flags } returns Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY
        every { intent.dataString } returns "file:///data/user/0/app/files/old.json"
        every { intent.getBooleanExtra(PendingBulkIntentLaunchStore.EXTRA_AUTO_RUN, false) } returns true

        val posted = PendingBulkIntentLaunchStore.postFromIntent(intent)

        assertNull(posted)
        assertNull(PendingBulkIntentLaunchStore.pendingNavigation.value)
        assertNull(PendingBulkIntentLaunchStore.pendingLaunch.value)
    }

    @Test
    fun `navigation and launch consumption are one-shot and do not re-fire on rotation or revisit`() {
        val launch = PendingBulkIntentLaunchStore.post("file:///cfg.json", autoRun = true)

        assertTrue(PendingBulkIntentLaunchStore.consumeNavigation(launch.requestId))
        assertFalse(PendingBulkIntentLaunchStore.consumeNavigation(launch.requestId))
        assertNull(PendingBulkIntentLaunchStore.pendingNavigation.value)

        assertEquals(launch, PendingBulkIntentLaunchStore.consumeLaunch(launch.requestId))
        assertNull(PendingBulkIntentLaunchStore.consumeLaunch(launch.requestId))
        assertNull(PendingBulkIntentLaunchStore.pendingLaunch.value)
    }

    @Test
    fun `consecutive warm intents with identical uri get distinct requestIds`() {
        val first = PendingBulkIntentLaunchStore.post("file:///same.json", autoRun = true)
        assertEquals(first, PendingBulkIntentLaunchStore.consumeLaunch(first.requestId))
        assertTrue(PendingBulkIntentLaunchStore.consumeNavigation(first.requestId))

        val second = PendingBulkIntentLaunchStore.post("file:///same.json", autoRun = true)
        assertTrue(second.requestId > first.requestId)
        assertEquals(second.requestId, PendingBulkIntentLaunchStore.pendingNavigation.value)
        assertEquals(second, PendingBulkIntentLaunchStore.pendingLaunch.value)
    }

    @Test
    fun `consuming stale requestId does not drop a newer warm intent`() {
        val first = PendingBulkIntentLaunchStore.post("file:///first.json", autoRun = true)
        val second = PendingBulkIntentLaunchStore.post("file:///second.json", autoRun = true)

        assertFalse(PendingBulkIntentLaunchStore.consumeNavigation(first.requestId))
        assertNull(PendingBulkIntentLaunchStore.consumeLaunch(first.requestId))

        // Second intent remains intact and consumable
        assertTrue(PendingBulkIntentLaunchStore.consumeNavigation(second.requestId))
        assertEquals(second, PendingBulkIntentLaunchStore.consumeLaunch(second.requestId))
    }
}
