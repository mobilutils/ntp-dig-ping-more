package io.github.mobilutils.ntp_dig_ping_more.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class ThemeFindActivityTest {

    @Test
    fun `findActivity returns activity directly when context is an Activity`() {
        val activity = mockk<Activity>()

        assertSame(activity, activity.findActivity())
    }

    @Test
    fun `findActivity unwraps nested ContextWrapper chain to Activity`() {
        val activity = mockk<Activity>()
        val innerWrapper = mockk<ContextWrapper> {
            every { baseContext } returns activity
        }
        val outerWrapper = mockk<ContextWrapper> {
            every { baseContext } returns innerWrapper
        }

        assertSame(activity, outerWrapper.findActivity())
    }

    @Test
    fun `findActivity returns null for non-Activity plain Context`() {
        val context = mockk<Context>()

        assertNull(context.findActivity())
    }

    @Test
    fun `findActivity returns null when ContextWrapper chain ends in non-Activity Context`() {
        val appContext = mockk<Context>()
        val wrapper = mockk<ContextWrapper> {
            every { baseContext } returns appContext
        }

        assertNull(wrapper.findActivity())
    }
}
