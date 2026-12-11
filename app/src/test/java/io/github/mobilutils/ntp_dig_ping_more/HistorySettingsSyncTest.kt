package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolver
import io.github.mobilutils.ntp_dig_ping_more.settings.HistorySettingsSync
import io.github.mobilutils.ntp_dig_ping_more.settings.ProxyConfig
import io.github.mobilutils.ntp_dig_ping_more.settings.SettingsRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.Proxy

class HistorySettingsSyncTest {

    @Test
    fun `FQDN entry mutates global ipv6 setting and emits notice`() = runTest {
        val settingsRepo = mockk<SettingsRepository>(relaxed = true) {
            coEvery { ipv6DnsResolutionFlow } returns flowOf(false)
        }
        val notice = HistorySettingsSync.syncForReplay(
            settingsRepository = settingsRepo,
            hostOrUrl = "pool.ntp.org",
            wantIpv6 = true,
        )
        coVerify(exactly = 1) { settingsRepo.updateIpv6DnsResolution(true) }
        assertEquals(UiText.Res(R.string.history_sync_ipv6_enabled), notice)
    }

    @Test
    fun `literal IP guard skips global ipv6 mutation`() = runTest {
        val settingsRepo = mockk<SettingsRepository>(relaxed = true) {
            coEvery { ipv6DnsResolutionFlow } returns flowOf(false)
        }
        val notice = HistorySettingsSync.syncForReplay(
            settingsRepository = settingsRepo,
            hostOrUrl = "2001:4860:4860::8888",
            wantIpv6 = true,
        )
        coVerify(exactly = 0) { settingsRepo.updateIpv6DnsResolution(any()) }
        assertNull(notice)
    }

    @Test
    fun `empty PAC guard refuses to enable proxy when pacUrl is blank`() = runTest {
        val settingsRepo = mockk<SettingsRepository>(relaxed = true) {
            coEvery { ipv6DnsResolutionFlow } returns flowOf(false)
            coEvery { proxyConfigFlow } returns flowOf(ProxyConfig(enabled = false, pacUrl = ""))
        }
        val notice = HistorySettingsSync.syncForReplay(
            settingsRepository = settingsRepo,
            hostOrUrl = "example.com",
            wantIpv6 = false,
            wantProxy = true,
            proxyTargetUrl = "https://example.com:443",
        )
        coVerify(exactly = 0) { settingsRepo.saveProxyConfig(any()) }
        assertEquals(UiText.Res(R.string.history_sync_proxy_no_pac), notice)
    }

    @Test
    fun `enables proxy when pacUrl is configured and emits notice`() = runTest {
        val pacConfig = ProxyConfig(enabled = false, pacUrl = "http://proxy.corp/proxy.pac")
        val settingsRepo = mockk<SettingsRepository>(relaxed = true) {
            coEvery { ipv6DnsResolutionFlow } returns flowOf(false)
            coEvery { proxyConfigFlow } returns flowOf(pacConfig)
        }
        val notice = HistorySettingsSync.syncForReplay(
            settingsRepository = settingsRepo,
            hostOrUrl = "example.com",
            wantIpv6 = false,
            wantProxy = true,
            proxyTargetUrl = "https://example.com:443",
        )
        coVerify(exactly = 1) { settingsRepo.saveProxyConfig(pacConfig.copy(enabled = true)) }
        assertEquals(UiText.Res(R.string.history_sync_proxy_enabled), notice)
    }

    @Test
    fun `PAC DIRECT guard keeps global proxy enabled when PAC already returns DIRECT for host`() = runTest {
        val pacConfig = ProxyConfig(enabled = true, pacUrl = "http://proxy.corp/proxy.pac")
        val settingsRepo = mockk<SettingsRepository>(relaxed = true) {
            coEvery { ipv6DnsResolutionFlow } returns flowOf(false)
            coEvery { proxyConfigFlow } returns flowOf(pacConfig)
        }
        val proxyResolver = mockk<ProxyResolver> {
            coEvery { resolveProxy("https://intranet.local:443", forceIpv6Override = false) } returns Proxy.NO_PROXY
        }
        val notice = HistorySettingsSync.syncForReplay(
            settingsRepository = settingsRepo,
            hostOrUrl = "intranet.local",
            wantIpv6 = false,
            wantProxy = false,
            proxyResolver = proxyResolver,
            proxyTargetUrl = "https://intranet.local:443",
        )
        coVerify(exactly = 0) { settingsRepo.saveProxyConfig(any()) }
        assertNull(notice)
    }

    @Test
    fun `disables global proxy when entry was direct and PAC would proxy host`() = runTest {
        val pacConfig = ProxyConfig(enabled = true, pacUrl = "http://proxy.corp/proxy.pac")
        val settingsRepo = mockk<SettingsRepository>(relaxed = true) {
            coEvery { ipv6DnsResolutionFlow } returns flowOf(true)
            coEvery { proxyConfigFlow } returns flowOf(pacConfig)
        }
        val proxyResolver = mockk<ProxyResolver> {
            coEvery { resolveProxy("https://example.com:443", forceIpv6Override = false) } returns
                Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("proxy.corp", 8080))
        }
        val notice = HistorySettingsSync.syncForReplay(
            settingsRepository = settingsRepo,
            hostOrUrl = "example.com",
            wantIpv6 = false,
            wantProxy = false,
            proxyResolver = proxyResolver,
            proxyTargetUrl = "https://example.com:443",
        )
        coVerify(exactly = 1) { settingsRepo.updateIpv6DnsResolution(false) }
        coVerify(exactly = 1) { settingsRepo.saveProxyConfig(pacConfig.copy(enabled = false)) }
        assertTrue(notice is UiText.Joined)
        assertEquals(
            listOf(
                UiText.Res(R.string.history_sync_ipv6_disabled),
                UiText.Res(R.string.history_sync_proxy_disabled),
            ),
            (notice as UiText.Joined).parts,
        )
    }

    @Test
    fun `enables global IPv4 DNS resolution when replaying forced-IPv4 FQDN entry`() = runTest {
        val settingsRepo = mockk<SettingsRepository>(relaxed = true) {
            coEvery { ipv6DnsResolutionFlow } returns flowOf(true)
            coEvery { ipv4DnsResolutionFlow } returns flowOf(false)
        }
        val notice = HistorySettingsSync.syncForReplay(
            settingsRepository = settingsRepo,
            hostOrUrl = "pool.ntp.org",
            wantIpv6 = false,
            wantForceIpv4 = true,
            wantProxy = null,
        )
        coVerify(exactly = 1) { settingsRepo.updateIpv4DnsResolution(true) }
        assertEquals(UiText.Res(R.string.history_sync_ipv4_enabled), notice)
    }

    @Test
    fun `disables global IPv4 DNS resolution when replaying System-DNS FQDN entry`() = runTest {
        val settingsRepo = mockk<SettingsRepository>(relaxed = true) {
            coEvery { ipv6DnsResolutionFlow } returns flowOf(false)
            coEvery { ipv4DnsResolutionFlow } returns flowOf(true)
        }
        val notice = HistorySettingsSync.syncForReplay(
            settingsRepository = settingsRepo,
            hostOrUrl = "example.com",
            wantIpv6 = false,
            wantForceIpv4 = false,
            wantProxy = null,
        )
        coVerify(exactly = 1) { settingsRepo.updateIpv4DnsResolution(false) }
        coVerify(exactly = 0) { settingsRepo.updateIpv6DnsResolution(any()) }
        assertEquals(UiText.Res(R.string.history_sync_ipv4_disabled), notice)
    }
}
