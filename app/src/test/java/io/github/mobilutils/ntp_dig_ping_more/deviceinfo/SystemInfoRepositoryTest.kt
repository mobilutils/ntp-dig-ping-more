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
import io.github.mobilutils.ntp_dig_ping_more.R
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    @Test
    fun `getTimeSinceScreenOff returns canonical not exposed value`() {
        val repository = createRepository(mockk<ConnectivityManager>(relaxed = true))
        assertEquals(
            SystemInfoRepository.TIME_SINCE_SCREEN_OFF_NOT_EXPOSED,
            repository.getTimeSinceScreenOff(),
        )
    }

    @Test
    fun `unknownFallbackLabelRes maps canonical fallbacks and ignores other values`() {
        assertEquals(
            R.string.device_info_value_unknown,
            SystemInfoRepository.unknownFallbackLabelRes(SystemInfoRepository.VALUE_UNKNOWN),
        )
        assertEquals(
            R.string.device_info_value_unknown_device,
            SystemInfoRepository.unknownFallbackLabelRes(SystemInfoRepository.VALUE_UNKNOWN_DEVICE),
        )
        assertNull(SystemInfoRepository.unknownFallbackLabelRes("Google Pixel 7"))
    }

    @Test
    fun `timeSinceScreenOffLabelRes maps canonical fallback and ignores other values`() {
        assertEquals(
            R.string.device_info_not_exposed_by_os,
            SystemInfoRepository.timeSinceScreenOffLabelRes(
                SystemInfoRepository.TIME_SINCE_SCREEN_OFF_NOT_EXPOSED
            ),
        )
        assertNull(SystemInfoRepository.timeSinceScreenOffLabelRes("5m 12s"))
    }

    @Test
    fun `batteryHealthLabelRes maps all canonical battery health values`() {
        val expected = mapOf(
            SystemInfoRepository.BATTERY_HEALTH_GOOD to R.string.device_info_battery_health_good,
            SystemInfoRepository.BATTERY_HEALTH_OVERHEAT to R.string.device_info_battery_health_overheat,
            SystemInfoRepository.BATTERY_HEALTH_DEAD to R.string.device_info_battery_health_dead,
            SystemInfoRepository.BATTERY_HEALTH_OVER_VOLTAGE to R.string.device_info_battery_health_over_voltage,
            SystemInfoRepository.BATTERY_HEALTH_UNSPECIFIED_FAILURE to R.string.device_info_battery_health_unspecified_failure,
            SystemInfoRepository.BATTERY_HEALTH_COLD to R.string.device_info_battery_health_cold,
            SystemInfoRepository.VALUE_UNKNOWN to R.string.device_info_battery_health_unknown,
        )

        expected.forEach { (canonical, expectedRes) ->
            assertEquals(
                "Unexpected mapping for $canonical",
                expectedRes,
                SystemInfoRepository.batteryHealthLabelRes(canonical),
            )
        }
        assertNull(SystemInfoRepository.batteryHealthLabelRes("Custom"))
    }

    @Test
    fun `mdmStatusLabelRes maps all canonical MDM status values`() {
        val expected = mapOf(
            SystemInfoRepository.MDM_DEVICE_OWNER to R.string.device_info_mdm_device_owner,
            SystemInfoRepository.MDM_PROFILE_OWNER to R.string.device_info_mdm_profile_owner,
            SystemInfoRepository.MDM_MANAGED_RESTRICTIONS to R.string.device_info_mdm_managed_default,
            SystemInfoRepository.MDM_NOT_MANAGED to R.string.device_info_mdm_not_managed,
        )

        expected.forEach { (canonical, expectedRes) ->
            assertEquals(
                "Unexpected mapping for $canonical",
                expectedRes,
                SystemInfoRepository.mdmStatusLabelRes(canonical),
            )
        }
        assertNull(SystemInfoRepository.mdmStatusLabelRes("Custom MDM"))
    }

    @Test
    fun `activeNetworkTypeLabelRes maps localizable transports and leaves standard names unchanged`() {
        assertEquals(
            R.string.device_info_network_none,
            SystemInfoRepository.activeNetworkTypeLabelRes(SystemInfoRepository.NETWORK_NONE),
        )
        assertEquals(
            R.string.device_info_network_cellular,
            SystemInfoRepository.activeNetworkTypeLabelRes(SystemInfoRepository.NETWORK_CELLULAR),
        )
        assertEquals(
            R.string.device_info_value_unknown,
            SystemInfoRepository.activeNetworkTypeLabelRes(SystemInfoRepository.VALUE_UNKNOWN),
        )
        listOf(
            SystemInfoRepository.NETWORK_WIFI,
            SystemInfoRepository.NETWORK_ETHERNET,
            SystemInfoRepository.NETWORK_VPN,
            SystemInfoRepository.NETWORK_BLUETOOTH,
            SystemInfoRepository.NETWORK_LOWPAN,
        ).forEach { transport ->
            assertNull(
                "Expected pass-through for $transport",
                SystemInfoRepository.activeNetworkTypeLabelRes(transport),
            )
        }
    }

    @Test
    fun `isNotExposedByOsValue matches canonical and localized strings only`() {
        val frLabel = "Non exposé par l'OS"
        assertTrue(
            SystemInfoRepository.isNotExposedByOsValue(
                SystemInfoRepository.TIME_SINCE_SCREEN_OFF_NOT_EXPOSED,
                frLabel,
            )
        )
        assertTrue(SystemInfoRepository.isNotExposedByOsValue(frLabel, frLabel))
        assertFalse(SystemInfoRepository.isNotExposedByOsValue(null, frLabel))
        assertFalse(SystemInfoRepository.isNotExposedByOsValue("", ""))
        assertFalse(SystemInfoRepository.isNotExposedByOsValue("10m 5s", frLabel))
    }

    @Test
    fun `resolveImeisForSubscriptions uses subInfo simSlotIndex instead of list index and skips negative slots`() {
        val telephonyManager = mockk<TelephonyManager>(relaxed = true) {
            every { getImei(0) } returns "IMEI_SLOT_0_WRONG"
            every { getImei(1) } returns "356789012345678"
        }
        val activeEsimOnSlot1 = mockk<android.telephony.SubscriptionInfo>(relaxed = true) {
            every { simSlotIndex } returns 1
        }
        val unassignedSubscription = mockk<android.telephony.SubscriptionInfo>(relaxed = true) {
            every { simSlotIndex } returns -1
        }

        val imeis = SystemInfoRepository.resolveImeisForSubscriptions(
            subscriptionInfoList = listOf(activeEsimOnSlot1, unassignedSubscription),
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            telephonyManager = telephonyManager,
        )

        assertEquals(listOf("356789012345678"), imeis)
        verify(exactly = 1) { telephonyManager.getImei(1) }
        verify(exactly = 0) { telephonyManager.getImei(0) }
        verify(exactly = 0) { telephonyManager.getImei(-1) }
    }
}
