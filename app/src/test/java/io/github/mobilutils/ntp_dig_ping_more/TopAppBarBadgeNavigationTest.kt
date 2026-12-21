package io.github.mobilutils.ntp_dig_ping_more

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
    fun isProxyBadgeActive_requiresEnabledAndNonBlankPacUrl() {
        assertFalse(isProxyBadgeActive(ProxyConfig(enabled = false, pacUrl = "")))
        assertFalse(isProxyBadgeActive(ProxyConfig(enabled = false, pacUrl = "http://proxy.corp.com/proxy.pac")))
        assertFalse(isProxyBadgeActive(ProxyConfig(enabled = true, pacUrl = "")))
        assertFalse(isProxyBadgeActive(ProxyConfig(enabled = true, pacUrl = "   ")))
        assertTrue(isProxyBadgeActive(ProxyConfig(enabled = true, pacUrl = "http://proxy.corp.com/proxy.pac")))
        assertTrue(isProxyBadgeActive(ProxyConfig(enabled = true, pacUrl = "/data/user/0/app/files/saved-pac.pac")))
    }

    @Test
    fun isMoreToolsRoute_matchesMoreDestinationsAndParameterizedRoutes() {
        assertTrue(isMoreToolsRoute(AppScreen.MoreTools.route))
        assertTrue(isMoreToolsRoute(AppScreen.Settings.route))
        assertTrue(isMoreToolsRoute("${AppScreen.Settings.route}?section={section}"))
        assertTrue(isMoreToolsRoute("${AppScreen.Presets.route}?tab={tab}"))
        assertTrue(isMoreToolsRoute("${AppScreen.AppLogs.route}?category={category}"))
        assertTrue(isMoreToolsRoute(AppScreen.GoogleTimeSync.route))
        assertFalse(isMoreToolsRoute(AppScreen.NtpCheck.route))
        assertFalse(isMoreToolsRoute(AppScreen.DigTest.route))
        assertFalse(isMoreToolsRoute(AppScreen.Ping.route))
        assertFalse(isMoreToolsRoute(null))
    }
}
