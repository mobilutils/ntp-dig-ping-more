package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.logging.LogCategory
import io.github.mobilutils.ntp_dig_ping_more.presets.PresetMgmtTab
import io.github.mobilutils.ntp_dig_ping_more.settings.ProxyConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TopAppBarBadgeNavigationTest {

    @Test
    fun settingsRoute_withoutSection_returnsBaseRoute() {
        assertEquals("settings", settingsRoute())
        assertEquals("settings", settingsRoute(null))
    }

    @Test
    fun settingsRoute_withSection_appendsQueryParameter() {
        assertEquals("settings?section=NETWORK", settingsRoute(SettingsSection.NETWORK))
        assertEquals("settings?section=CUSTOM_DNS", settingsRoute(SettingsSection.CUSTOM_DNS))
        assertEquals("settings?section=PROXY", settingsRoute(SettingsSection.PROXY))
    }

    @Test
    fun parseSettingsSection_validNames_returnsMatchingEnum() {
        assertEquals(SettingsSection.NETWORK, parseSettingsSection("NETWORK"))
        assertEquals(SettingsSection.CUSTOM_DNS, parseSettingsSection("CUSTOM_DNS"))
        assertEquals(SettingsSection.PROXY, parseSettingsSection("PROXY"))
    }

    @Test
    fun parseSettingsSection_invalidOrNullNames_returnsNull() {
        assertNull(parseSettingsSection(null))
        assertNull(parseSettingsSection(""))
        assertNull(parseSettingsSection("network"))
        assertNull(parseSettingsSection("UNKNOWN"))
        assertNull(parseSettingsSection("PROXY;DROP"))
    }

    @Test
    fun presetsAndAppLogsRoutes_preserveExistingBaseAndParameterizedFormats() {
        assertEquals("presets", presetsRoute())
        assertEquals("presets?tab=PRESETS", presetsRoute(PresetMgmtTab.PRESETS))
        assertEquals("presets?tab=ENVIRONMENTS", presetsRoute(PresetMgmtTab.ENVIRONMENTS))
        assertEquals("presets?tab=WORKFLOWS", presetsRoute(PresetMgmtTab.WORKFLOWS))

        assertEquals("app_logs", appLogsRoute())
        assertEquals("app_logs?category=PROXY", appLogsRoute(LogCategory.PROXY))
        assertEquals("app_logs?category=DNS", appLogsRoute(LogCategory.DNS))
    }

    @Test
    fun toolRoute_buildsOptionalTargetAndAutoRunParametersCleanly() {
        assertEquals("dig_test", toolRoute(AppScreen.DigTest))
        assertEquals("dig_test", toolRoute(AppScreen.DigTest, target = "   ", autoRun = false))
        assertEquals(
            "dig_test?target=example.com",
            toolRoute(AppScreen.DigTest, target = " example.com ", autoRun = false),
        )
        assertEquals(
            "dig_test?target=example.com&autoRun=true",
            toolRoute(AppScreen.DigTest, target = "example.com", autoRun = true),
        )
        assertEquals(
            "curl?target=https%3A%2F%2Fexample.com%3A8443%2Fhealth%3Fp%3D1&autoRun=true",
            toolRoute(AppScreen.Curl, target = "https://example.com:8443/health?p=1", autoRun = true),
        )
        assertEquals(
            "https_cert?target=%5B2001%3Adb8%3A%3A1%5D%3A8443",
            toolRoute(AppScreen.HttpsCert, target = "[2001:db8::1]:8443"),
        )
        assertEquals(
            "google_time_sync?autoRun=true",
            toolRoute(AppScreen.GoogleTimeSync, target = "ignored.example.com", autoRun = true),
        )
        assertEquals(
            "device_info",
            toolRoute(AppScreen.DeviceInfo, target = "ignored.example.com", autoRun = true),
        )
    }

    @Test
    fun lanScannerRoute_encodesOptionalSubnetAndAutoRunWithoutPlusSigns() {
        assertEquals("lan_scanner", lanScannerRoute())
        assertEquals("lan_scanner?autoRun=true", lanScannerRoute(subnet = " ", autoRun = true))
        assertEquals(
            "lan_scanner?subnet=192.168.1.0%2F24",
            lanScannerRoute(subnet = "192.168.1.0/24"),
        )
        val rangeRoute = lanScannerRoute(subnet = "192.168.1.1 - 192.168.1.254", autoRun = true)
        assertEquals(
            "lan_scanner?subnet=192.168.1.1%20-%20192.168.1.254&autoRun=true",
            rangeRoute,
        )
        assertFalse("Percent-20 must be used instead of '+' for spaces", rangeRoute.contains("+"))
    }

    @Test
    fun isProxyBadgeActive_requiresEnabledAndNonBlankPacUrl() {
        assertFalse(isProxyBadgeActive(ProxyConfig(enabled = false, pacUrl = "")))
        assertFalse(isProxyBadgeActive(ProxyConfig(enabled = false, pacUrl = "http://proxy.corp.com/proxy.pac")))
        assertFalse(isProxyBadgeActive(ProxyConfig(enabled = true, pacUrl = "")))
        assertFalse(isProxyBadgeActive(ProxyConfig(enabled = true, pacUrl = "   ")))
        assertTrue(isProxyBadgeActive(ProxyConfig(enabled = true, pacUrl = "http://proxy.corp.com/proxy.pac")))
        assertTrue(isProxyBadgeActive(ProxyConfig(enabled = true, pacUrl = "/data/user/0/app/files/saved-pac.pac")))
    }
}
