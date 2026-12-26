package io.github.mobilutils.ntp_dig_ping_more.deviceinfo

import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.RestrictionsManager
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.telephony.TelephonyManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for [SystemInfoRepository] Private DNS API-level guards (issue #209).
 */
class SystemInfoRepositoryTest {

    private fun createRepository(connectivityManager: ConnectivityManager): SystemInfoRepository {
        val context = mockk<Context>(relaxed = true) {
            every { getSystemService(Context.CONNECTIVITY_SERVICE) } returns connectivityManager
            every { getSystemService(Context.WIFI_SERVICE) } returns mockk<WifiManager>(relaxed = true)
            every { getSystemService(Context.TELEPHONY_SERVICE) } returns mockk<TelephonyManager>(relaxed = true)
            every { getSystemService(Context.POWER_SERVICE) } returns mockk<PowerManager>(relaxed = true)
            every { getSystemService(Context.ACTIVITY_SERVICE) } returns mockk<ActivityManager>(relaxed = true)
            every { getSystemService(Context.DEVICE_POLICY_SERVICE) } returns mockk<DevicePolicyManager>(relaxed = true)
            every { getSystemService(Context.BATTERY_SERVICE) } returns mockk<BatteryManager>(relaxed = true)
            every { getSystemService(Context.RESTRICTIONS_SERVICE) } returns mockk<RestrictionsManager>(relaxed = true)
        }
        return SystemInfoRepository(context)
    }

    @Test
    fun `isPrivateDnsActive returns false without querying ConnectivityManager when SDK below API 28`() {
        val connectivityManager = mockk<ConnectivityManager>(relaxed = true)
        val repository = createRepository(connectivityManager)

        // In JVM unit tests, Build.VERSION.SDK_INT defaults to 0 (< Build.VERSION_CODES.P / 28).
        assertFalse(repository.isPrivateDnsActive())
        verify(exactly = 0) { connectivityManager.activeNetwork }
        verify(exactly = 0) { connectivityManager.getLinkProperties(any()) }
    }

    @Test
    fun `isPrivateDnsActiveForApi returns false on API 26 and 27 without calling API 28 or 29 accessors`() {
        listOf(Build.VERSION_CODES.O, Build.VERSION_CODES.O_MR1).forEach { sdkInt ->
            var serverNameCalled = false
            var isActiveCalled = false

            val result = SystemInfoRepository.isPrivateDnsActiveForApi(
                sdkInt = sdkInt,
                getPrivateDnsServerName = {
                    serverNameCalled = true
                    "dns.google"
                },
                getIsPrivateDnsActive = {
                    isActiveCalled = true
                    true
                },
            )

            assertFalse("Expected false for API $sdkInt", result)
            assertFalse("privateDnsServerName must not be called on API $sdkInt", serverNameCalled)
            assertFalse("isPrivateDnsActive must not be called on API $sdkInt", isActiveCalled)
        }
    }

    @Test
    fun `isPrivateDnsActiveForApi on API 28 checks only privateDnsServerName`() {
        var isActiveCalled = false

        val activeByHostname = SystemInfoRepository.isPrivateDnsActiveForApi(
            sdkInt = Build.VERSION_CODES.P,
            getPrivateDnsServerName = { "dns.google" },
            getIsPrivateDnsActive = {
                isActiveCalled = true
                true
            },
        )
        assertTrue(activeByHostname)
        assertFalse("isPrivateDnsActive (API 29+) must not be called on API 28", isActiveCalled)

        val inactive = SystemInfoRepository.isPrivateDnsActiveForApi(
            sdkInt = Build.VERSION_CODES.P,
            getPrivateDnsServerName = { null },
            getIsPrivateDnsActive = {
                isActiveCalled = true
                true
            },
        )
        assertFalse(inactive)
        assertFalse("isPrivateDnsActive (API 29+) must not be called on API 28", isActiveCalled)
    }

    @Test
    fun `isPrivateDnsActiveForApi on API 29+ checks privateDnsServerName and falls back to isPrivateDnsActive`() {
        listOf(Build.VERSION_CODES.Q, Build.VERSION_CODES.UPSIDE_DOWN_CAKE).forEach { sdkInt ->
            var isActiveCalled = false
            assertTrue(
                "Expected true when privateDnsServerName is set on API $sdkInt",
                SystemInfoRepository.isPrivateDnsActiveForApi(
                    sdkInt = sdkInt,
                    getPrivateDnsServerName = { "dns.quad9.net" },
                    getIsPrivateDnsActive = {
                        isActiveCalled = true
                        false
                    },
                ),
            )
            assertFalse("Expected short-circuit when hostname is set on API $sdkInt", isActiveCalled)

            assertTrue(
                "Expected true when opportunistic Private DNS is active on API $sdkInt",
                SystemInfoRepository.isPrivateDnsActiveForApi(
                    sdkInt = sdkInt,
                    getPrivateDnsServerName = { null },
                    getIsPrivateDnsActive = { true },
                ),
            )

            assertFalse(
                "Expected false when neither hostname nor Private DNS active flag is set on API $sdkInt",
                SystemInfoRepository.isPrivateDnsActiveForApi(
                    sdkInt = sdkInt,
                    getPrivateDnsServerName = { null },
                    getIsPrivateDnsActive = { false },
                ),
            )
        }
    }
}
