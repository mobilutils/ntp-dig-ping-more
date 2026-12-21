package io.github.mobilutils.ntp_dig_ping_more.settings

import io.github.mobilutils.ntp_dig_ping_more.DnsServerTestResult

/**
 * Holds the user's Custom DNS Server configuration, persisted in DataStore.
 *
 * Mirrors [ProxyConfig] so the user can keep a custom DNS server configured while
 * toggling whether it is active.
 *
 * @param enabled         Whether custom DNS routing is active.
 * @param server          Validated IPv4/IPv6 literal with optional `:port` (blank = system DNS).
 * @param lastTested      Epoch millis of the last "Test DNS Server" action, or 0 if never tested.
 * @param lastTestResult  Structured result of the last test (null if never tested or cleared on edit).
 */
data class CustomDnsConfig(
    val enabled: Boolean = false,
    val server: String = "",
    val lastTested: Long = 0L,
    val lastTestResult: DnsServerTestResult? = null,
)
