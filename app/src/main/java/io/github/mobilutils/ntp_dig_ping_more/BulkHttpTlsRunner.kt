package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.BulkActionsRepository.Companion.DnsServerFlagParseResult
import android.content.Context
import android.os.Environment
import io.github.mobilutils.ntp_dig_ping_more.deviceinfo.SystemInfoRepository
import io.github.mobilutils.ntp_dig_ping_more.logging.LogExporter
import io.github.mobilutils.ntp_dig_ping_more.proxy.ProxyResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet6Address
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean


// ── checkcert ────────────────────────────────────────────────────────

internal suspend fun BulkActionsRepository.executeCheckcert(
    name: String,
    cmd: String,
    timeoutMs: Long?,
    networkType: String = "Unknown",
): BulkCommandResult {
    return withContext(Dispatchers.IO) {
        val startedAt = System.currentTimeMillis()
        val rawParts = cmd.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val dnsParsed = when (val d = extractDnsServerFlag(rawParts)) {
            is DnsServerFlagParseResult.Success -> d
            is DnsServerFlagParseResult.Error -> return@withContext BulkCommandError(
                commandName = name,
                command = cmd,
                errorMessage = d.message,
                isProxyfied = bulkProxyResolver != null,
                executedAtMs = startedAt,
                durationMs = 0L,
                telemetry = BulkCommandTelemetry(
                    tool = "checkcert",
                    port = "443",
                    protocol = BulkProtocol.TLS,
                    networkType = networkType,
                    errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                    returnedSummary = d.message,
                    toolParameters = extractRawFlags(rawParts),
                    invokedCommand = cmd,
                ),
            )
        }
        val (addressFamily, parts) = extractAddressFamilyFlags(dnsParsed.cleanParts)
        if (addressFamily == null) {
            return@withContext BulkCommandError(
                commandName = name,
                command = cmd,
                errorMessage = BulkActionsRepository.ERROR_CONFLICTING_IP_FAMILY,
                executedAtMs = startedAt,
                durationMs = 0L,
                telemetry = BulkCommandTelemetry(
                    tool = "checkcert",
                    port = "443",
                    protocol = BulkProtocol.TLS,
                    networkType = networkType,
                    errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                    returnedSummary = BulkActionsRepository.ERROR_CONFLICTING_IP_FAMILY,
                    toolParameters = extractRawFlags(rawParts),
                    invokedCommand = cmd,
                ),
            )
        }
        val hasIpv6 = addressFamily == DnsAddressFamily.IPV6_ONLY
        var forcedIpv4 = false
        var host = ""
        var port = 443
        var toolParams = ""
        try {
            // Parse: checkcert [-p port] [-t timeout] [--ipv4|--ipv6] [--dns-server ip[:port]] host
            val portIdx = parts.indexOfFirst { it == "-p" }
            port = if (portIdx >= 0) parts.getOrNull(portIdx + 1)?.toIntOrNull() ?: 443 else 443
            val extractedHost = run {
                var i = 1
                val valueFlags = setOf("-p", "-t")
                while (i < parts.size) {
                    if (parts[i] == "--") {
                        i++
                        break
                    }
                    if (parts[i] in valueFlags && i + 1 < parts.size) i += 2
                    else if (parts[i].startsWith("-")) i++
                    else break
                }
                parts.getOrNull(i)
            }
            val validatedHost = if (extractedHost.isNullOrBlank()) {
                null
            } else {
                HostValidator.validateTargetHost(extractedHost).getOrElse { err ->
                    val msg = err.message ?: "Invalid host '$extractedHost'"
                    return@withContext BulkCommandError(
                        commandName = name,
                        command = cmd,
                        errorMessage = msg,
                        isProxyfied = bulkProxyResolver != null,
                        isIpv6 = hasIpv6,
                        executedAtMs = startedAt,
                        durationMs = 0L,
                        telemetry = BulkCommandTelemetry(
                            tool = "checkcert",
                            port = port.toString(),
                            protocol = BulkProtocol.TLS,
                            networkType = networkType,
                            errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                            returnedSummary = msg,
                            toolParameters = extractRawFlags(rawParts),
                            invokedCommand = cmd,
                        ),
                    )
                }
            }
            if (validatedHost == null) {
                val msg = "Missing target host for checkcert"
                return@withContext BulkCommandError(
                    commandName = name,
                    command = cmd,
                    errorMessage = msg,
                    isProxyfied = bulkProxyResolver != null,
                    isIpv6 = hasIpv6,
                    executedAtMs = startedAt,
                    durationMs = 0L,
                    telemetry = BulkCommandTelemetry(
                        tool = "checkcert",
                        port = port.toString(),
                        protocol = BulkProtocol.TLS,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                        returnedSummary = msg,
                        toolParameters = extractRawFlags(rawParts),
                        invokedCommand = cmd,
                    ),
                )
            }
            host = validatedHost
            toolParams = extractToolParametersExcludingHost(cmd, host)
            forcedIpv4 = DnsResolutionHelper.isEffectiveForcedIpv4(host, addressFamily)

            checkDeviceAddressFamily(
                name = name,
                cmd = cmd,
                addressFamily = addressFamily,
                tool = "checkcert",
                hostname = host,
                port = port.toString(),
                protocol = BulkProtocol.TLS,
                networkType = networkType,
                toolParameters = toolParams,
                executedAtMs = startedAt,
                isProxyfied = bulkProxyResolver != null,
            )?.let { return@withContext it }

            val t0 = System.currentTimeMillis()
            val scopedResolver = scopedHostResolver(dnsParsed.spec, timeoutMs)
            val activeDns = scopedResolver.safeActiveDnsServer()
            val literalAddr = DnsResolutionHelper.parseLiteralAddress(host)
            val effectiveProxy = scopedProxyResolver(dnsParsed.spec, scopedResolver)
            val repo = if (certRepo != null && dnsParsed.spec == null && bulkDnsServer == null && effectiveProxy == null) {
                certRepo
            } else {
                HttpsCertRepository(proxyResolver = effectiveProxy, hostResolver = scopedResolver)
            }
            val result = repo.fetchCertificate(host, port, addressFamily, timeoutMs)
            val duration = (System.currentTimeMillis() - t0).coerceAtLeast(0L)

            val isProxyfied = (bulkProxyResolver != null) || result.isProxyfied
            val inheritedDns = if (dnsParsed.spec == null && literalAddr == null && !isProxyfied) activeDns else null
            val globalParams = buildGlobalParamsList(
                isIpv6 = hasIpv6,
                isForcedIpv4 = forcedIpv4,
                inheritedDns = inheritedDns,
                isProxyfied = isProxyfied,
                proxyTarget = result.proxyTarget,
                logProxy = bulkLogProxy && isProxyfied,
            )

            val lines = mutableListOf<String>()
            var warningResult: BulkCommandWarning? = null
            var resolvedIp = if (isProxyfied) "via-proxy" else ""
            var errorStates: List<String> = emptyList()
            var returnedSummary = ""

            lines.add("[${timestampFmt.format(LocalDateTime.now())}] $cmd")
            when (result) {
                is HttpsCertResult.Success -> {
                    val info = result.info
                    resolvedIp = info.resolvedIp?.takeIf { it.isNotBlank() } ?: resolvedIp
                    val isExpiringSoon = info.validityStatus == CertValidityStatus.EXPIRING_SOON ||
                        info.daysUntilExpiry in 0..30
                    if (isExpiringSoon) {
                        lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: WARNING - EXPIRING SOON (${info.daysUntilExpiry}d left) (${duration}ms)")
                        errorStates = listOf(BulkErrorState.CERT_EXPIRING_SOON.name)
                        returnedSummary = "CN=${info.subject.cn ?: "(none)"} expiring soon (${info.daysUntilExpiry}d)"
                    } else {
                        lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: SUCCESS (${duration}ms)")
                        returnedSummary = "CN=${info.subject.cn ?: "(none)"} valid (${info.daysUntilExpiry}d)"
                    }
                    if (resolvedIp.isNotBlank()) lines.add("  Resolved IP: $resolvedIp")
                    lines.add("  Subject: CN=${info.subject.cn}")
                    lines.add("  Issuer: CN=${info.issuer.cn}")
                    lines.add("  Valid: ${info.notBefore} to ${info.notAfter}")
                    lines.add("  Days until expiry: ${info.daysUntilExpiry}")
                    lines.add("  Serial: ${info.serialNumber}")
                    lines.add("  SHA256: ${info.sha256Fingerprint}")
                    if (isExpiringSoon) {
                        warningResult = BulkCommandWarning(name, cmd, lines, duration)
                    }
                }
                is HttpsCertResult.NoNetwork -> {
                    lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: NO NETWORK (${duration}ms)")
                    errorStates = listOf(BulkErrorState.NO_NETWORK.name)
                    returnedSummary = "NO NETWORK"
                }
                is HttpsCertResult.HostnameUnresolved -> {
                    when {
                        result.detail != null ->
                            lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: HOST UNRESOLVED - ${result.detail} (${duration}ms)")
                        result.noAaaaRecord ->
                            lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: HOST UNRESOLVED (AAAA) - No AAAA record found for \"${result.host}\" (${duration}ms)")
                        result.noARecord ->
                            lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: HOST UNRESOLVED (A) - No A record found for \"${result.host}\" (${duration}ms)")
                        else ->
                            lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: HOST UNRESOLVED - ${result.host} (${duration}ms)")
                    }
                    errorStates = listOf(classifyDnsMessageError(result.detail, result.noAaaaRecord, result.noARecord).name)
                    returnedSummary = result.detail ?: "Host unresolved: ${result.host}"
                }
                is HttpsCertResult.Timeout -> {
                    lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: TIMEOUT - ${result.host} (${duration}ms)")
                    errorStates = listOf(BulkErrorState.CONNECT_TIMEOUT.name)
                    returnedSummary = "TIMEOUT - ${result.host}"
                }
                is HttpsCertResult.CertExpired -> {
                    lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: CERT EXPIRED (${duration}ms)")
                    result.chain.firstOrNull()?.let { leaf ->
                        resolvedIp = leaf.resolvedIp?.takeIf { it.isNotBlank() } ?: resolvedIp
                        if (resolvedIp.isNotBlank()) lines.add("  Resolved IP: $resolvedIp")
                        lines.add("  Subject: CN=${leaf.subject.cn}")
                        lines.add("  Expired: ${leaf.notAfter}")
                        lines.add("  Days until expiry: ${leaf.daysUntilExpiry}")
                    }
                    errorStates = listOf(BulkErrorState.CERT_EXPIRED.name)
                    returnedSummary = result.reason.ifBlank { "Certificate expired" }
                    warningResult = BulkCommandWarning(name, cmd, lines, duration)
                }
                is HttpsCertResult.UntrustedChain -> {
                    lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: UNTRUSTED - ${result.reason} (${duration}ms)")
                    result.chain.firstOrNull()?.resolvedIp?.takeIf { it.isNotBlank() }?.let { ip ->
                        resolvedIp = ip
                        lines.add("  Resolved IP: $resolvedIp")
                    }
                    result.chain.forEachIndexed { index, ci ->
                        val tag = when {
                            index == 0 -> "[Leaf]"
                            index == result.chain.size - 1 -> "[Root]"
                            else -> "[Intermediate $index]"
                        }
                        lines.add("         $tag Subject: CN=${ci.subject.cn ?: "(none)"}")
                        lines.add("          Issuer:  CN=${ci.issuer.cn ?: "(none)"}")
                        lines.add("          Valid:          ${ci.notBefore} to ${ci.notAfter}")
                        lines.add("          SHA256:         ${ci.sha256Fingerprint}")
                        if (index < result.chain.size - 1) lines.add("               ---")
                    }
                    val leaf = result.chain.firstOrNull()
                    leaf?.let { lines.add("  Days until expiry: ${it.daysUntilExpiry}") }
                    errorStates = buildList {
                        add(BulkErrorState.CERT_UNTRUSTED.name)
                        if (leaf != null && (leaf.validityStatus == CertValidityStatus.EXPIRED || leaf.daysUntilExpiry < 0)) {
                            add(BulkErrorState.CERT_EXPIRED.name)
                        } else if (leaf != null && (leaf.validityStatus == CertValidityStatus.EXPIRING_SOON || leaf.daysUntilExpiry in 0..30)) {
                            add(BulkErrorState.CERT_EXPIRING_SOON.name)
                        }
                    }
                    returnedSummary = "UNTRUSTED: ${result.reason}"
                    warningResult = BulkCommandWarning(name, cmd, lines, duration)
                }
                is HttpsCertResult.Error -> {
                    lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: ERROR - ${result.message} (${duration}ms)")
                    errorStates = listOf(classifyTlsOrNetworkError(result.message).name)
                    returnedSummary = result.message
                }
                is HttpsCertResult.ProxyError -> {
                    lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: PROXY ERROR - ${result.reason} (${duration}ms)")
                    errorStates = listOf(BulkErrorState.PROXY_PAC_ERROR.name)
                    returnedSummary = "PROXY ERROR: ${result.reason}"
                }
                is HttpsCertResult.NoIpv6Network -> {
                    lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: ERROR - ${result.message} (${duration}ms)")
                    errorStates = listOf(BulkErrorState.NO_IPV6_NETWORK.name)
                    returnedSummary = result.message
                }
                is HttpsCertResult.NoIpv4Network -> {
                    lines.add("[${timestampFmt.format(LocalDateTime.now())}] Status: ERROR - ${result.message} (${duration}ms)")
                    errorStates = listOf(BulkErrorState.NO_IPV4_NETWORK.name)
                    returnedSummary = result.message
                }
            }

            val telemetry = BulkCommandTelemetry(
                tool = "checkcert",
                hostname = host,
                resolvedIp = resolvedIp,
                port = port.toString(),
                protocol = BulkProtocol.TLS,
                networkType = networkType,
                errorStates = errorStates,
                returnedSummary = returnedSummary,
                toolParameters = toolParams,
                invokedCommand = cmd,
                appliedGlobalParams = globalParams,
            )

            when {
                warningResult != null -> warningResult.copy(
                    isProxyfied = isProxyfied,
                    isIpv6 = hasIpv6,
                    isForcedIpv4 = forcedIpv4,
                    executedAtMs = startedAt,
                    telemetry = telemetry,
                )
                result is HttpsCertResult.Success -> BulkCommandSuccess(
                    commandName = name,
                    command = cmd,
                    outputLines = lines,
                    durationMs = duration,
                    isProxyfied = isProxyfied,
                    isIpv6 = hasIpv6,
                    isForcedIpv4 = forcedIpv4,
                    executedAtMs = startedAt,
                    telemetry = telemetry,
                )
                else -> BulkCommandError(
                    commandName = name,
                    command = cmd,
                    errorMessage = lines.lastOrNull() ?: BulkActionsRepository.ERROR_UNKNOWN,
                    isProxyfied = isProxyfied,
                    isIpv6 = hasIpv6,
                    isForcedIpv4 = forcedIpv4,
                    executedAtMs = startedAt,
                    durationMs = duration,
                    telemetry = telemetry,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val errMsg = e.message ?: BulkActionsRepository.ERROR_UNKNOWN
            BulkCommandError(
                commandName = name,
                command = cmd,
                errorMessage = errMsg,
                isProxyfied = bulkProxyResolver != null,
                isIpv6 = hasIpv6,
                isForcedIpv4 = forcedIpv4,
                executedAtMs = startedAt,
                durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
                telemetry = BulkCommandTelemetry(
                    tool = "checkcert",
                    hostname = host,
                    port = port.toString(),
                    protocol = BulkProtocol.TLS,
                    networkType = networkType,
                    errorStates = listOf(BulkErrorState.EXECUTION_ERROR.name),
                    returnedSummary = errMsg,
                    toolParameters = toolParams,
                    invokedCommand = cmd,
                    appliedGlobalParams = buildGlobalParamsList(isIpv6 = hasIpv6, isForcedIpv4 = forcedIpv4),
                ),
            )
        }
    }
}

// ── curl ────────────────────────────────────────────────────────────

internal suspend fun BulkActionsRepository.executeCurl(
    name: String,
    cmd: String,
    timeoutMs: Long?,
    networkType: String = "Unknown",
): BulkCommandResult {
    val startedAt = System.currentTimeMillis()
    val displayCmd = SensitiveHeaderHelper.maskCurlCommand(cmd)
    val defaultMaxSec = ((timeoutMs ?: 30_000L) / 1000L).toInt().coerceAtLeast(1)
    val parsed = when (val p = BulkCurlCommandParser.parse(cmd, defaultMaxSec)) {
        is BulkCurlParseResult.Error ->
            return BulkCommandError(
                commandName = name,
                command = displayCmd,
                errorMessage = p.message,
                isProxyfied = bulkProxyResolver != null,
                executedAtMs = startedAt,
                durationMs = 0L,
                telemetry = BulkCommandTelemetry(
                    tool = "curl",
                    protocol = BulkProtocol.HTTPS,
                    networkType = networkType,
                    errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                    returnedSummary = p.message,
                    toolParameters = extractToolParametersForCurl(displayCmd),
                    invokedCommand = displayCmd,
                ),
            )
        is BulkCurlParseResult.Success -> p
    }

    val request = parsed.request
    val effectivePort = request.port ?: if (request.https) 443 else 80
    val effectiveProtocol = if (request.https) BulkProtocol.HTTPS else BulkProtocol.HTTP
    val toolParams = extractToolParametersForCurl(displayCmd, request.path)
    val fallbackForcedIpv4 = DnsResolutionHelper.isEffectiveForcedIpv4(request.host, request.effectiveDnsFamily)
    return withContext(Dispatchers.IO) {
        try {
            checkDeviceAddressFamily(
                name = name,
                cmd = displayCmd,
                addressFamily = request.effectiveDnsFamily,
                tool = "curl",
                hostname = request.host,
                port = effectivePort.toString(),
                protocol = effectiveProtocol,
                networkType = networkType,
                toolParameters = toolParams,
                executedAtMs = startedAt,
                isProxyfied = bulkProxyResolver != null,
            )?.let { return@withContext it }

            val cmdFlagSpec = request.dnsServer?.let { DnsServerSpec.parse(it, DnsServerSource.COMMAND_FLAG) }
            val scopedResolver = scopedHostResolver(cmdFlagSpec, timeoutMs)
            val activeDns = scopedResolver.safeActiveDnsServer()
            val literalAddr = DnsResolutionHelper.parseLiteralAddress(request.host)
            val effectiveProxy = scopedProxyResolver(cmdFlagSpec, scopedResolver)
            val repo = if (curlRepo != null && cmdFlagSpec == null && bulkDnsServer == null && effectiveProxy == null) {
                curlRepo
            } else {
                CurlRepository(proxyResolver = effectiveProxy, hostResolver = scopedResolver, defaultUserAgent = bulkUserAgent)
            }

            val result = repo.execute(request)
            val isProxyfied = if (request.resolveRules.isNotEmpty()) {
                result.proxyUsed
            } else {
                (bulkProxyResolver != null) || result.proxyUsed
            }
            val proxyBypassed = result.proxyBypassedByResolve ||
                (bulkProxyResolver != null && request.resolveRules.isNotEmpty() && !result.proxyUsed)
            val isIpv6 = if (request.resolveRules.isNotEmpty()) {
                result.isIpv6
            } else {
                request.forceIpv6
            }
            val isForcedIpv4 = if (request.resolveRules.isNotEmpty()) {
                result.isForcedIpv4
            } else {
                fallbackForcedIpv4
            }
            val inheritedDns = if (
                cmdFlagSpec == null &&
                literalAddr == null &&
                !isProxyfied &&
                request.resolveRules.isEmpty()
            ) {
                activeDns
            } else {
                null
            }
            val globalParams = buildGlobalParamsList(
                isIpv6 = isIpv6,
                isForcedIpv4 = isForcedIpv4,
                inheritedDns = inheritedDns,
                isProxyfied = isProxyfied,
                proxyTarget = result.proxyTarget,
                proxyBypassedByResolve = proxyBypassed,
                logProxy = bulkLogProxy && (isProxyfied || bulkProxyResolver != null),
            )
            val resolvedIp = result.resolvedIp
                ?: result.resolveOverrideIp
                ?: if (isProxyfied) "via-proxy" else ""
            val formattedLines = BulkCurlCommandParser.formatLinesForBulk(result)

            if (result.curlExitCode != 0) {
                val errText = if (formattedLines.isNotEmpty()) {
                    formattedLines.joinToString("\n")
                } else {
                    "curl (${result.curlExitCode}) failed"
                }
                val firstErrorLine = result.lines.lastOrNull { it.kind == CurlLineKind.ERROR }?.text
                    ?: formattedLines.lastOrNull()
                    ?: errText
                return@withContext BulkCommandError(
                    commandName = name,
                    command = displayCmd,
                    errorMessage = errText,
                    isProxyfied = isProxyfied,
                    isIpv6 = isIpv6,
                    isForcedIpv4 = isForcedIpv4,
                    executedAtMs = startedAt,
                    durationMs = result.durationMs,
                    telemetry = BulkCommandTelemetry(
                        tool = "curl",
                        hostname = request.host,
                        resolvedIp = resolvedIp,
                        port = effectivePort.toString(),
                        protocol = effectiveProtocol,
                        networkType = networkType,
                        errorStates = classifyCurlError(result),
                        returnedSummary = firstErrorLine,
                        toolParameters = toolParams,
                        invokedCommand = displayCmd,
                        appliedGlobalParams = globalParams,
                    ),
                )
            }

            val httpStatus = result.httpStatus ?: 0
            val warningErrorStates = buildList {
                if (parsed.secureConflictWarning != null) add(BulkErrorState.SCHEME_CONFLICT_HTTP.name)
                if (result.tlsBypassedWarning) add(BulkErrorState.TLS_BYPASSED_INSECURE.name)
                if (httpStatus >= 400) add(BulkErrorState.httpCode(httpStatus))
            }
            val hasWarning = warningErrorStates.isNotEmpty()

            val statusText = when {
                parsed.secureConflictWarning != null -> "WARNING (${result.durationMs}ms)"
                result.tlsBypassedWarning -> "WARNING - TLS bypassed with -k (${result.durationMs}ms)"
                httpStatus >= 400 -> "WARNING - HTTP $httpStatus (${result.durationMs}ms)"
                else -> "SUCCESS - HTTP $httpStatus (${result.durationMs}ms)"
            }

            val lines = buildList {
                add("[${timestampFmt.format(LocalDateTime.now())}] $displayCmd")
                add("[${timestampFmt.format(LocalDateTime.now())}] Status: $statusText")
                parsed.secureConflictWarning?.let { add(it) }
                if (result.tlsBypassedWarning) {
                    add("Warning: TLS certificate/hostname verification failed and was bypassed with -k")
                }
                addAll(formattedLines)
            }

            val summary = buildString {
                append("HTTP $httpStatus")
                if (result.tlsBypassedWarning) append(" (TLS bypassed -k)")
                if (parsed.secureConflictWarning != null) append(" (--secure on http://)")
            }
            val telemetry = BulkCommandTelemetry(
                tool = "curl",
                hostname = request.host,
                resolvedIp = resolvedIp,
                port = effectivePort.toString(),
                protocol = effectiveProtocol,
                networkType = networkType,
                errorStates = warningErrorStates,
                returnedSummary = summary,
                toolParameters = toolParams,
                invokedCommand = displayCmd,
                appliedGlobalParams = globalParams,
            )

            if (hasWarning) {
                BulkCommandWarning(
                    commandName = name,
                    command = displayCmd,
                    outputLines = lines,
                    durationMs = result.durationMs,
                    isProxyfied = isProxyfied,
                    isIpv6 = isIpv6,
                    isForcedIpv4 = isForcedIpv4,
                    executedAtMs = startedAt,
                    telemetry = telemetry,
                )
            } else {
                BulkCommandSuccess(
                    commandName = name,
                    command = displayCmd,
                    outputLines = lines,
                    durationMs = result.durationMs,
                    isProxyfied = isProxyfied,
                    isIpv6 = isIpv6,
                    isForcedIpv4 = isForcedIpv4,
                    executedAtMs = startedAt,
                    telemetry = telemetry,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val errMsg = e.message ?: BulkActionsRepository.ERROR_UNKNOWN
            BulkCommandError(
                commandName = name,
                command = displayCmd,
                errorMessage = errMsg,
                isProxyfied = bulkProxyResolver != null,
                isIpv6 = request.forceIpv6,
                isForcedIpv4 = fallbackForcedIpv4,
                executedAtMs = startedAt,
                durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
                telemetry = BulkCommandTelemetry(
                    tool = "curl",
                    hostname = request.host,
                    port = effectivePort.toString(),
                    protocol = effectiveProtocol,
                    networkType = networkType,
                    errorStates = listOf(BulkErrorState.EXECUTION_ERROR.name),
                    returnedSummary = errMsg,
                    toolParameters = toolParams,
                    invokedCommand = displayCmd,
                    appliedGlobalParams = buildGlobalParamsList(
                        isIpv6 = request.forceIpv6,
                        isForcedIpv4 = fallbackForcedIpv4,
                    ),
                ),
            )
        }
    }
}

