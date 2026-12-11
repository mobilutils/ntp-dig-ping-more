package io.github.mobilutils.ntp_dig_ping_more.settings

import io.github.mobilutils.ntp_dig_ping_more.DnsAddressFamily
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
 * 1. **Literal-IP guard (IPv6 / IPv4):** Global `ipv6DnsResolution` / `ipv4DnsResolution`
 *    is updated only when [hostOrUrl] is an FQDN (never for literal IPv4/IPv6 targets).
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
        wantForceIpv4: Boolean = false,
    ): UiText? {
        if (settingsRepository == null) return null
        val notices = mutableListOf<UiText>()
        val wantFamily = when {
            wantIpv6 -> DnsAddressFamily.IPV6_ONLY
            wantForceIpv4 -> DnsAddressFamily.IPV4_ONLY
            else -> DnsAddressFamily.SYSTEM
        }

        // 1. IPv6 / IPv4 DNS sync (FQDN only — literal IPv4/IPv6 bypasses DNS)
        if (!DnsResolutionHelper.isLiteralAddress(hostOrUrl)) {
            val currentFamily = SettingsRepository.resolveDnsAddressFamily(settingsRepository)
            if (currentFamily != wantFamily) {
                when (wantFamily) {
                    DnsAddressFamily.IPV6_ONLY -> {
                        runCatching { settingsRepository.updateIpv6DnsResolution(true) }
                        notices += UiText.Res(R.string.history_sync_ipv6_enabled)
                    }
                    DnsAddressFamily.IPV4_ONLY -> {
                        runCatching { settingsRepository.updateIpv4DnsResolution(true) }
                        notices += UiText.Res(R.string.history_sync_ipv4_enabled)
                    }
                    DnsAddressFamily.SYSTEM -> {
                        if (currentFamily == DnsAddressFamily.IPV6_ONLY) {
                            runCatching { settingsRepository.updateIpv6DnsResolution(false) }
                            notices += UiText.Res(R.string.history_sync_ipv6_disabled)
                        } else if (currentFamily == DnsAddressFamily.IPV4_ONLY) {
                            runCatching { settingsRepository.updateIpv4DnsResolution(false) }
                            notices += UiText.Res(R.string.history_sync_ipv4_disabled)
                        }
                    }
                }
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
                            when (wantFamily) {
                                DnsAddressFamily.IPV6_ONLY ->
                                    proxyResolver.resolveProxy(proxyTargetUrl, forceIpv6Override = true)
                                DnsAddressFamily.IPV4_ONLY ->
                                    proxyResolver.resolveProxy(proxyTargetUrl, addressFamilyOverride = DnsAddressFamily.IPV4_ONLY)
                                DnsAddressFamily.SYSTEM ->
                                    proxyResolver.resolveProxy(proxyTargetUrl, forceIpv6Override = false)
                            }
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
