package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.BulkActionsRepository.Companion.UrlEndpoint
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.util.Locale

internal val SUPPORTED_COMMANDS = listOf(
    "ping", "ping6", "dig", "ntp", "port-scan", "checkcert",
    "curl", "device-info", "tracert", "google-timesync",
    "lan-scan", "sleep", "comment",
)
internal val SUPPORTED_COMMAND_LIST = SUPPORTED_COMMANDS.joinToString(", ")

internal val COMMAND_HINT_ALIASES = mapOf(
    "portscan" to "port-scan",
    "port_scan" to "port-scan",
    "nmap" to "port-scan",
    "scan" to "port-scan",
    "traceroute" to "tracert",
    "traceroute6" to "tracert",
    "trace" to "tracert",
    "mtr" to "tracert",
    "https-cert" to "checkcert",
    "httpscert" to "checkcert",
    "check-cert" to "checkcert",
    "cert" to "checkcert",
    "ssl" to "checkcert",
    "tls" to "checkcert",
    "devinfo" to "device-info",
    "deviceinfo" to "device-info",
    "device_info" to "device-info",
    "sysinfo" to "device-info",
    "timesync" to "google-timesync",
    "google-time" to "google-timesync",
    "googletimesync" to "google-timesync",
    "google_timesync" to "google-timesync",
    "lanscan" to "lan-scan",
    "lan_scan" to "lan-scan",
    "arp" to "lan-scan",
    "http" to "curl",
    "https" to "curl",
    "wget" to "curl",
    "fetch" to "curl",
    "nslookup" to "dig",
    "host" to "dig",
    "dns" to "dig",
    "ntpdate" to "ntp",
    "sntp" to "ntp",
    "wait" to "sleep",
    "pause" to "sleep",
    "note" to "comment",
    "echo" to "comment",
)

internal val PING_VALUE_FLAGS = setOf(
    "-c", "-t", "-W", "-i", "-I", "-D", "-S", "-p", "-f",
    "-q", "-C", "-N", "-R", "-r", "-l", "-L", "-M", "-n", "-O", "-s", "-T", "-v",
)


internal fun detectCanonicalTool(cmd: String): String {
    val first = cmd.trim().split(Regex("\\s+"), limit = 2).firstOrNull()?.lowercase(Locale.US).orEmpty()
    return if (first == "ping6") "ping" else first
}

internal fun didYouMeanHint(rawPrefix: String): String? {
    val lower = rawPrefix.trim().lowercase(Locale.US)
    if (lower.isEmpty()) return null
    COMMAND_HINT_ALIASES[lower]?.let { return it }
    return SUPPORTED_COMMANDS
        .map { candidate -> candidate to levenshteinDistance(lower, candidate) }
        .filter { (_, dist) -> dist in 1..2 }
        .minByOrNull { (_, dist) -> dist }
        ?.first
}

private fun levenshteinDistance(a: String, b: String): Int {
    if (a == b) return 0
    if (a.isEmpty()) return b.length
    if (b.isEmpty()) return a.length
    var prev = IntArray(b.length + 1) { it }
    var curr = IntArray(b.length + 1)
    for (i in 1..a.length) {
        curr[0] = i
        for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            curr[j] = minOf(
                curr[j - 1] + 1,
                prev[j] + 1,
                prev[j - 1] + cost,
            )
        }
        val tmp = prev
        prev = curr
        curr = tmp
    }
    return prev[b.length]
}

internal fun parsePingOutputMetrics(output: List<String>): PingOutputMetrics =
    PingRepository.parseOutputMetrics(output)

internal fun parseDnsServerHostPort(rawServer: String): Pair<String, String> {
    val trimmed = rawServer.trim().removePrefix("@")
    if (trimmed.isEmpty()) return "" to "53"
    DnsServerSpec.parse(trimmed, DnsServerSource.COMMAND_FLAG)?.let { spec ->
        return spec.host to spec.port.toString()
    }
    if (trimmed.startsWith("[")) {
        val closeIdx = trimmed.indexOf(']')
        if (closeIdx > 1) {
            val host = trimmed.substring(1, closeIdx)
            val suffix = trimmed.substring(closeIdx + 1)
            val port = if (suffix.startsWith(":")) suffix.substring(1).ifBlank { "53" } else "53"
            return host to port
        }
    }
    val colonCount = trimmed.count { it == ':' }
    if (colonCount == 1) {
        val idx = trimmed.indexOf(':')
        val host = trimmed.substring(0, idx)
        val port = trimmed.substring(idx + 1).toIntOrNull()?.toString() ?: "53"
        return host to port
    }
    return trimmed to "53"
}

internal fun parseUrlEndpoint(url: String): UrlEndpoint {
    return runCatching {
        val uri = URI(url)
        val isHttps = uri.scheme.equals("https", ignoreCase = true)
        val host = (uri.host ?: "").removePrefix("[").removeSuffix("]")
        val port = if (uri.port in 1..65535) uri.port else if (isHttps) 443 else 80
        UrlEndpoint(host, port, if (isHttps) BulkProtocol.HTTPS else BulkProtocol.HTTP)
    }.getOrElse {
        UrlEndpoint("clients2.google.com", 80, BulkProtocol.HTTP)
    }
}

internal fun buildGlobalParamsList(
    isIpv6: Boolean = false,
    isForcedIpv4: Boolean = false,
    inheritedDns: DnsServerSpec? = null,
    isProxyfied: Boolean = false,
    proxyTarget: String? = null,
    proxyBypassedByResolve: Boolean = false,
    logProxy: Boolean = false,
): List<String> = buildList {
    if (isIpv6) add("ipv6")
    if (isForcedIpv4) add("ipv4")
    if (inheritedDns != null) add("dns-server=${inheritedDns.displayString}")
    if (isProxyfied) {
        if (!proxyTarget.isNullOrBlank()) add("proxy=$proxyTarget") else add("proxy")
    }
    if (proxyBypassedByResolve) add("proxy-bypassed(--resolve)")
    if (logProxy) add("log-proxy")
}

internal fun buildCancelledResult(
    name: String,
    displayCmd: String,
    executedAtMs: Long,
    durationMs: Long,
    networkType: String = "Unknown",
    extraGlobalParams: List<String> = emptyList(),
): BulkCommandCancelled {
    val tool = detectCanonicalTool(displayCmd)
    return BulkCommandCancelled(
        commandName = name,
        command = displayCmd,
        executedAtMs = executedAtMs,
        durationMs = durationMs,
        telemetry = BulkCommandTelemetry(
            tool = tool,
            networkType = networkType,
            errorStates = listOf(BulkErrorState.CANCELLED.name),
            returnedSummary = "Cancelled by user",
            invokedCommand = displayCmd,
            appliedGlobalParams = extraGlobalParams,
        ),
    )
}

internal fun buildTimeoutResult(
    name: String,
    displayCmd: String,
    executedAtMs: Long,
    durationMs: Long,
    networkType: String = "Unknown",
    extraGlobalParams: List<String> = emptyList(),
): BulkCommandTimeout {
    val tool = detectCanonicalTool(displayCmd)
    return BulkCommandTimeout(
        commandName = name,
        command = displayCmd,
        executedAtMs = executedAtMs,
        durationMs = durationMs,
        telemetry = BulkCommandTelemetry(
            tool = tool,
            networkType = networkType,
            errorStates = listOf(BulkErrorState.COMMAND_TIMEOUT.name),
            returnedSummary = "Command timed out after ${durationMs}ms",
            invokedCommand = displayCmd,
            appliedGlobalParams = extraGlobalParams,
        ),
    )
}

internal fun extractRawFlags(parts: List<String>): String =
    parts.drop(1).filterNot { it == "--ipv6" || it == "--ipv4" }.joinToString(" ")

internal fun extractToolParametersForPing(rawParts: List<String>, host: String?): String {
    var skippedHost = false
    return rawParts.drop(1).filter { tok ->
        when {
            tok == "--ipv6" || tok == "--ipv4" -> false
            host != null && !skippedHost && tok == host -> {
                skippedHost = true
                false
            }
            else -> true
        }
    }.joinToString(" ")
}

internal fun extractToolParametersExcludingHost(cmd: String, host: String): String {
    val parts = cmd.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    var skippedHost = false
    return parts.drop(1).filter { tok ->
        when {
            tok == "--ipv6" || tok == "--ipv4" -> false
            !skippedHost && tok == host -> {
                skippedHost = true
                false
            }
            else -> true
        }
    }.joinToString(" ")
}

internal fun extractToolParametersForDig(cmd: String, fqdn: String): String {
    val parts = cmd.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    var skippedFqdn = false
    return parts.drop(1).filter { tok ->
        if (!skippedFqdn && tok == fqdn) {
            skippedFqdn = true
            false
        } else {
            true
        }
    }.joinToString(" ")
}

internal fun extractToolParametersForCurl(rawCmd: String, path: String = "/"): String {
    val maskedCmd = SensitiveHeaderHelper.maskCurlCommand(
        rawCmd,
        mask = SensitiveHeaderHelper.JSON_MASK,
    )
    val tokens = runCatching { BulkCurlCommandParser.tokenize(maskedCmd.trim()) }
        .getOrElse { maskedCmd.trim().split(Regex("\\s+")) }
    if (tokens.size <= 1) return ""
    val valueFlags = setOf(
        "-m", "--max-time", "-X", "--request", "-H", "--header",
        "-A", "--user-agent", "--resolve", "--dns-server",
    )
    val kept = mutableListOf<String>()
    var i = 1
    while (i < tokens.size) {
        val tok = tokens[i]
        when {
            tok == "--ipv6" || tok == "--ipv4" || tok == "-4" || tok == "-6" -> i++
            tok in valueFlags && i + 1 < tokens.size -> {
                val v = tokens[i + 1]
                val formattedVal = if (v.any { it.isWhitespace() }) "\"$v\"" else v
                kept.add("$tok $formattedVal")
                i += 2
            }
            tok.startsWith("-") -> {
                kept.add(tok)
                i++
            }
            else -> {
                // Target URL/host omitted from tool_parameters; append non-root path below
                i++
            }
        }
    }
    if (path.isNotBlank() && path != "/") {
        kept.add("path=$path")
    }
    return kept.joinToString(" ")
}

internal fun classifyCustomDnsError(e: CustomDnsResolutionException): BulkErrorState = when {
    e.noAaaaRecord -> BulkErrorState.NO_AAAA
    e.noARecord -> BulkErrorState.NO_A
    e.reason.contains("NXDOMAIN", ignoreCase = true) -> BulkErrorState.NXDOMAIN
    e.reason.contains("timed out", ignoreCase = true) ||
        e.reason.contains("timeout", ignoreCase = true) ||
        e.cause is SocketTimeoutException -> BulkErrorState.DNS_TIMEOUT
    e.reason.startsWith("DNS ", ignoreCase = true) ||
        e.reason.contains("SERVFAIL", ignoreCase = true) ||
        e.reason.contains("REFUSED", ignoreCase = true) ||
        e.reason.contains("I/O error", ignoreCase = true) ||
        e.reason.contains("unreachable", ignoreCase = true) -> BulkErrorState.DNS_SERVER_ERROR
    else -> BulkErrorState.DNS_FAILURE
}

internal fun classifyUnknownHostException(e: UnknownHostException): BulkErrorState = when (e) {
    is CustomDnsResolutionException -> classifyCustomDnsError(e)
    is NoAaaaRecordException -> BulkErrorState.NO_AAAA
    is NoARecordException -> BulkErrorState.NO_A
    else -> classifyDnsMessageError(e.message)
}

internal fun classifyDnsMessageError(
    detail: String?,
    noAaaa: Boolean = false,
    noA: Boolean = false,
): BulkErrorState {
    if (noAaaa) return BulkErrorState.NO_AAAA
    if (noA) return BulkErrorState.NO_A
    val msg = detail.orEmpty()
    return when {
        msg.contains("No AAAA record", ignoreCase = true) -> BulkErrorState.NO_AAAA
        msg.contains("No A record", ignoreCase = true) -> BulkErrorState.NO_A
        msg.contains("NXDOMAIN", ignoreCase = true) -> BulkErrorState.NXDOMAIN
        msg.contains("timed out", ignoreCase = true) || msg.contains("timeout", ignoreCase = true) ->
            BulkErrorState.DNS_TIMEOUT
        msg.contains("SERVFAIL", ignoreCase = true) ||
            msg.contains("REFUSED", ignoreCase = true) ||
            msg.contains("DNS server", ignoreCase = true) ||
            msg.contains("Socket error", ignoreCase = true) -> BulkErrorState.DNS_SERVER_ERROR
        else -> BulkErrorState.DNS_FAILURE
    }
}

internal fun classifyPingFailure(combinedOut: String, isFullLoss: Boolean): BulkErrorState = when {
    combinedOut.contains("Network is unreachable", ignoreCase = true) -> BulkErrorState.NETWORK_UNREACHABLE
    combinedOut.contains("Destination Host Unreachable", ignoreCase = true) ||
        combinedOut.contains("Host Unreachable", ignoreCase = true) -> BulkErrorState.HOST_UNREACHABLE
    combinedOut.contains("unknown host", ignoreCase = true) ||
        combinedOut.contains("bad address", ignoreCase = true) ||
        combinedOut.contains("Name or service not known", ignoreCase = true) -> BulkErrorState.DNS_FAILURE
    isFullLoss -> BulkErrorState.PACKET_LOSS_100
    else -> BulkErrorState.PACKET_LOSS_100
}

internal fun classifyGenericNetworkError(message: String): BulkErrorState = when {
    message.contains("routable IPv6", ignoreCase = true) -> BulkErrorState.NO_IPV6_NETWORK
    message.contains("routable IPv4", ignoreCase = true) -> BulkErrorState.NO_IPV4_NETWORK
    message.contains("No AAAA record", ignoreCase = true) -> BulkErrorState.NO_AAAA
    message.contains("No A record", ignoreCase = true) -> BulkErrorState.NO_A
    message.contains("NXDOMAIN", ignoreCase = true) -> BulkErrorState.NXDOMAIN
    message.contains("DNS lookup", ignoreCase = true) -> classifyDnsMessageError(message)
    message.contains("Cannot resolve", ignoreCase = true) -> BulkErrorState.DNS_FAILURE
    message.contains("Connection refused", ignoreCase = true) -> BulkErrorState.CONNECT_REFUSED
    message.contains("Connection reset", ignoreCase = true) -> BulkErrorState.CONNECT_RESET
    message.contains("Network is unreachable", ignoreCase = true) -> BulkErrorState.NETWORK_UNREACHABLE
    message.contains("Host unreachable", ignoreCase = true) ||
        message.contains("No route to host", ignoreCase = true) -> BulkErrorState.HOST_UNREACHABLE
    message.contains("timed out", ignoreCase = true) || message.contains("timeout", ignoreCase = true) ->
        BulkErrorState.READ_TIMEOUT
    else -> BulkErrorState.EXECUTION_ERROR
}

internal fun classifyTlsOrNetworkError(message: String): BulkErrorState = when {
    message.contains("hostname", ignoreCase = true) && message.contains("mismatch", ignoreCase = true) ->
        BulkErrorState.CERT_HOSTNAME_MISMATCH
    message.contains("TLS", ignoreCase = true) || message.contains("SSL", ignoreCase = true) ||
        message.contains("handshake", ignoreCase = true) -> BulkErrorState.TLS_HANDSHAKE_FAILED
    else -> classifyGenericNetworkError(message)
}

internal fun classifyCurlError(result: CurlResult): List<String> {
    val errMsg = result.lines.lastOrNull { it.kind == CurlLineKind.ERROR }?.text
        ?: result.lines.lastOrNull()?.text.orEmpty()
    val code = when (result.curlExitCode) {
        2, 3 -> BulkErrorState.INVALID_ARGS
        5 -> if (errMsg.contains("PAC", ignoreCase = true)) {
            BulkErrorState.PROXY_PAC_ERROR
        } else {
            BulkErrorState.PROXY_CONNECT_FAILED
        }
        6 -> classifyDnsMessageError(errMsg)
        7 -> when {
            errMsg.contains("routable IPv6", ignoreCase = true) -> BulkErrorState.NO_IPV6_NETWORK
            errMsg.contains("routable IPv4", ignoreCase = true) -> BulkErrorState.NO_IPV4_NETWORK
            errMsg.contains("proxy", ignoreCase = true) -> BulkErrorState.PROXY_CONNECT_FAILED
            errMsg.contains("refused", ignoreCase = true) -> BulkErrorState.CONNECT_REFUSED
            errMsg.contains("reset", ignoreCase = true) -> BulkErrorState.CONNECT_RESET
            errMsg.contains("Network is unreachable", ignoreCase = true) -> BulkErrorState.NETWORK_UNREACHABLE
            errMsg.contains("No route", ignoreCase = true) ||
                errMsg.contains("Host unreachable", ignoreCase = true) -> BulkErrorState.HOST_UNREACHABLE
            else -> BulkErrorState.CONNECT_REFUSED
        }
        28 -> if (errMsg.contains("connect", ignoreCase = true)) {
            BulkErrorState.CONNECT_TIMEOUT
        } else {
            BulkErrorState.READ_TIMEOUT
        }
        35 -> BulkErrorState.TLS_HANDSHAKE_FAILED
        47 -> BulkErrorState.TOO_MANY_REDIRECTS
        51, 60 -> if (errMsg.contains("hostname", ignoreCase = true) ||
            errMsg.contains("subject", ignoreCase = true)
        ) {
            BulkErrorState.CERT_HOSTNAME_MISMATCH
        } else {
            BulkErrorState.TLS_HANDSHAKE_FAILED
        }
        56 -> if (errMsg.contains("reset", ignoreCase = true)) {
            BulkErrorState.CONNECT_RESET
        } else {
            BulkErrorState.EXECUTION_ERROR
        }
        else -> classifyGenericNetworkError(errMsg)
    }
    return listOf(code.name)
}

