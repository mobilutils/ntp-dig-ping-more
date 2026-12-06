package io.github.mobilutils.ntp_dig_ping_more.settings

import io.github.mobilutils.ntp_dig_ping_more.DnsResolutionHelper
import io.github.mobilutils.ntp_dig_ping_more.R
import io.github.mobilutils.ntp_dig_ping_more.UiText
import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolver
import kotlinx.coroutines.flow.first
import java.net.Proxy

/**
 * Synchronises global [SettingsRepository] flags when the user taps a persisted
 * history entry to replay it, applying three safety guards:
 *
 * 1. **Literal-IP guard (IPv6):** Global `ipv6DnsResolution` is updated only when
 *    [hostOrUrl] is an FQDN (never for literal IPv4/IPv6 targets).
 * 2. **Empty-PAC guard (Proxy):** Global `proxyConfig.enabled` is turned ON only
 *    when `pacUrl` is non-blank; otherwise a notice is returned.
 * 3. **PAC-`DIRECT` guard (Proxy):** Global `proxyConfig.enabled` is turned OFF
 *    only when PAC would otherwise route [proxyTargetUrl] through a non-DIRECT proxy
 *    (or PAC resolution fails). If PAC already resolves `DIRECT`, global Proxy stays ON.
 *
 * @return A [UiText] summary of any global setting change(s) or warning, or `null`
 *         if no global setting was altered and no warning applies.
 */
object HistorySettingsSync {

    suspend fun syncForReplay(
        settingsRepository: SettingsRepository?,
        hostOrUrl: String,
        wantIpv6: Boolean,
        wantProxy: Boolean? = null,
        proxyResolver: ProxyResolver? = null,
        proxyTargetUrl: String = hostOrUrl,
    ): UiText? {
        if (settingsRepository == null) return null
        val notices = mutableListOf<UiText>()

        // 1. IPv6 sync (FQDN only — literal IPv4/IPv6 bypasses DNS)
        if (!DnsResolutionHelper.isLiteralAddress(hostOrUrl)) {
            val currentIpv6 = runCatching { settingsRepository.ipv6DnsResolutionFlow.first() }.getOrDefault(false)
            if (currentIpv6 != wantIpv6) {
                runCatching { settingsRepository.updateIpv6DnsResolution(wantIpv6) }
                notices += UiText.Res(
                    if (wantIpv6) R.string.history_sync_ipv6_enabled else R.string.history_sync_ipv6_disabled
                )
            }
        }

        // 2. Proxy sync (only for proxy-capable tools)
        if (wantProxy != null) {
            val currentProxy = runCatching { settingsRepository.proxyConfigFlow.first() }.getOrNull()
            if (currentProxy != null) {
                if (wantProxy && !currentProxy.enabled) {
                    if (currentProxy.pacUrl.isBlank()) {
                        notices += UiText.Res(R.string.history_sync_proxy_no_pac)
                    } else {
                        runCatching { settingsRepository.saveProxyConfig(currentProxy.copy(enabled = true)) }
                        notices += UiText.Res(R.string.history_sync_proxy_enabled)
                    }
                } else if (!wantProxy && currentProxy.enabled && currentProxy.pacUrl.isNotBlank()) {
                    val resolvedProxy = if (proxyResolver != null) {
                        runCatching {
                            proxyResolver.resolveProxy(proxyTargetUrl, forceIpv6Override = wantIpv6)
                        }.getOrNull()
                    } else {
                        null
                    }
                    // Keep global proxy enabled if PAC already resolves DIRECT for this target.
                    val alreadyDirect = resolvedProxy != null && resolvedProxy.type() == Proxy.Type.DIRECT
                    if (!alreadyDirect) {
                        runCatching { settingsRepository.saveProxyConfig(currentProxy.copy(enabled = false)) }
                        notices += UiText.Res(R.string.history_sync_proxy_disabled)
                    }
                }
            }
        }

        return when (notices.size) {
            0 -> null
            1 -> notices[0]
            else -> UiText.Joined(notices)
        }
    }
}
