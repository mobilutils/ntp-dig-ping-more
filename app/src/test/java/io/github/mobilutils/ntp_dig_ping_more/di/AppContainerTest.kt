package io.github.mobilutils.ntp_dig_ping_more.di

import android.content.Context
import android.content.RestrictionsManager
import android.os.Bundle
import io.github.mobilutils.ntp_dig_ping_more.settings.ManagedConfigRepository
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class AppContainerTest {

    @After
    fun tearDown() {
        ManagedConfigRepository.restrictionsBundleOverride = null
        AppContainer.resetInstance()
    }

    private fun mockAppContext(): Context {
        val rm = mockk<RestrictionsManager>(relaxed = true)
        every { rm.applicationRestrictions } returns mockk<Bundle>(relaxed = true)
        val ctx = mockk<Context>(relaxed = true)
        every { ctx.applicationContext } returns ctx
        every { ctx.getSystemService(Context.RESTRICTIONS_SERVICE) } returns rm
        return ctx
    }

    @Test
    fun `getInstance returns same singleton and resetInstance replaces it and unregisters receiver`() {
        val ctx = mockAppContext()
        val first = AppContainer.getInstance(ctx)
        val second = AppContainer.getInstance(ctx)
        assertSame(first, second)

        val firstMdm = first.managedConfigRepository
        firstMdm.unregister()
        verify(exactly = 0) { ctx.unregisterReceiver(any()) }

        AppContainer.resetInstance()
        verify(exactly = 1) { ctx.unregisterReceiver(any()) }

        val third = AppContainer.getInstance(ctx)
        assertNotSame(first, third)
    }

    @Test
    fun `singleton ManagedConfigRepository stays active after unregister and updates on restrictionsBundleOverride`() {
        val ctx = mockAppContext()
        val repo = ManagedConfigRepository(ctx, isProcessSingleton = true)
        try {
            repo.unregister()
            verify(exactly = 0) { ctx.unregisterReceiver(any()) }

            val bundle = mockk<Bundle>(relaxed = true)
            every { bundle.size() } returns 1
            every { bundle.getString("ping_default_host") } returns "8.8.8.8"
            every { bundle.getString(neq("ping_default_host")) } returns null

            ManagedConfigRepository.restrictionsBundleOverride = { bundle }
            assertEquals("8.8.8.8", repo.configFlow.value.pingHost)

            ManagedConfigRepository.restrictionsBundleOverride = null
            assertNull(repo.configFlow.value.pingHost)
        } finally {
            repo.unregisterForReset()
        }
    }
}
