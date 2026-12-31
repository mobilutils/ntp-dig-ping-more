package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.BulkActionsRepository.Companion.NtpCommandParseResult
import io.github.mobilutils.ntp_dig_ping_more.BulkActionsRepository.Companion.DigCommandParseResult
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


// ── dig ───────────────────────────────────────────────────────────────

internal suspend fun BulkActionsRepository.executeDig(
    name: String,
    cmd: String,
    timeoutMs: Long?,
    networkType: String = "Unknown",
): BulkCommandResult {
    return withContext(Dispatchers.IO) {
        val startedAt = System.currentTimeMillis()
        try {
            val t0 = System.currentTimeMillis()
            val parsed = when (val p = parseDigCommandFull(cmd)) {
                is DigCommandParseResult.Success -> p
                is DigCommandParseResult.Error -> return@withContext BulkCommandError(
                    commandName = name,
                    command = cmd,
                    errorMessage = p.message,
                    executedAtMs = startedAt,
                    durationMs = 0L,
                    telemetry = BulkCommandTelemetry(
                        tool = "dig",
                        protocol = BulkProtocol.DNS_UDP,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                        returnedSummary = p.message,
                        toolParameters = extractRawFlags(cmd.split(Regex("\\s+"))),
                        invokedCommand = cmd,
                    ),
                )
            }

            val fallbackSpec = if (!parsed.hasExplicitServer) {
                bulkDnsServer ?: hostResolver.safeActiveDnsServer()
            } else {
                null
            }
            val effectiveServer = when {
                parsed.hasExplicitServer -> parsed.server
                fallbackSpec != null -> fallbackSpec.displayString
                else -> parsed.server
            }
            val effectiveSource = parsed.dnsServerSpec?.source ?: fallbackSpec?.source
            val (serverHost, serverPort) = parseDnsServerHostPort(effectiveServer)
            val toolParams = extractToolParametersForDig(cmd, parsed.fqdn)
            val globalParams = buildGlobalParamsList(
                inheritedDns = if (!parsed.hasExplicitServer) fallbackSpec else null,
            )

            val result = digRepo.resolve(
                dnsServerHost = effectiveServer,
                fqdn = parsed.fqdn,
                recordTypes = parsed.recordTypes,
                source = effectiveSource,
                timeoutMs = timeoutMs,
            )
            val duration = (System.currentTimeMillis() - t0).coerceAtLeast(0L)

            val lines = buildList {
                add("[${timestampFmt.format(LocalDateTime.now())}] $cmd")
                when (result) {
                    is DigResult.Success -> {
                        add("[${timestampFmt.format(LocalDateTime.now())}] Status: SUCCESS (${duration}ms)")
                        add(";; SERVER: ${result.dnsServer}")
                        result.questionSections.forEach { add(";; QUESTION: $it") }
                        result.records.forEach { add(";; $it") }
                    }
                    is DigResult.NoMatchingRecords -> {
                        val typesLabel = result.queriedTypes.joinToString("/") { it.displayName }
                        add(
                            "[${timestampFmt.format(LocalDateTime.now())}] Status: NO RECORDS FOUND - " +
                                "No matching $typesLabel records found for \"${result.fqdn}\" (${duration}ms)"
                        )
                        add(";; SERVER: ${result.dnsServer}")
                    }
                    is DigResult.NxDomain ->
                        add("[${timestampFmt.format(LocalDateTime.now())}] Status: NXDOMAIN (${duration}ms)")
                    is DigResult.DnsServerError ->
                        add("[${timestampFmt.format(LocalDateTime.now())}] Status: DNS ERROR - ${result.detail} (${duration}ms)")
                    is DigResult.NoNetwork ->
                        add("[${timestampFmt.format(LocalDateTime.now())}] Status: NO NETWORK (${duration}ms)")
                    is DigResult.Error ->
                        add("[${timestampFmt.format(LocalDateTime.now())}] Status: ERROR - ${result.message} (${duration}ms)")
                }
            }

            when (result) {
                is DigResult.Success -> {
                    val (resHost, resPort) = parseDnsServerHostPort(result.dnsServer.ifBlank { effectiveServer })
                    val firstAnswer = result.records.firstOrNull()?.replace(Regex("\\s+"), " ")
                    val summary = if (firstAnswer != null) {
                        "${result.records.size} record(s): $firstAnswer"
                    } else {
                        "${result.records.size} record(s)"
                    }
                    BulkCommandSuccess(
                        commandName = name,
                        command = cmd,
                        outputLines = lines,
                        durationMs = duration,
                        executedAtMs = startedAt,
                        telemetry = BulkCommandTelemetry(
                            tool = "dig",
                            hostname = parsed.fqdn,
                            resolvedIp = resHost,
                            port = resPort,
                            protocol = BulkProtocol.DNS_UDP,
                            networkType = networkType,
                            errorStates = emptyList(),
                            returnedSummary = summary,
                            toolParameters = toolParams,
                            invokedCommand = cmd,
                            appliedGlobalParams = globalParams,
                        ),
                    )
                }
                is DigResult.NoMatchingRecords -> {
                    val (resHost, resPort) = parseDnsServerHostPort(result.dnsServer.ifBlank { effectiveServer })
                    val typesLabel = result.queriedTypes.joinToString("/") { it.displayName }
                    BulkCommandWarning(
                        commandName = name,
                        command = cmd,
                        outputLines = lines,
                        durationMs = duration,
                        executedAtMs = startedAt,
                        telemetry = BulkCommandTelemetry(
                            tool = "dig",
                            hostname = parsed.fqdn,
                            resolvedIp = resHost,
                            port = resPort,
                            protocol = BulkProtocol.DNS_UDP,
                            networkType = networkType,
                            errorStates = listOf(BulkErrorState.NODATA.name),
                            returnedSummary = "NOERROR (0 $typesLabel records)",
                            toolParameters = toolParams,
                            invokedCommand = cmd,
                            appliedGlobalParams = globalParams,
                        ),
                    )
                }
                is DigResult.NxDomain -> BulkCommandError(
                    commandName = name,
                    command = cmd,
                    errorMessage = lines.lastOrNull() ?: BulkActionsRepository.ERROR_UNKNOWN,
                    executedAtMs = startedAt,
                    durationMs = duration,
                    telemetry = BulkCommandTelemetry(
                        tool = "dig",
                        hostname = parsed.fqdn,
                        resolvedIp = serverHost,
                        port = serverPort,
                        protocol = BulkProtocol.DNS_UDP,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.NXDOMAIN.name),
                        returnedSummary = "NXDOMAIN: ${result.fqdn}",
                        toolParameters = toolParams,
                        invokedCommand = cmd,
                        appliedGlobalParams = globalParams,
                    ),
                )
                is DigResult.DnsServerError -> {
                    val errState = if (result.detail.contains("timed out", ignoreCase = true) ||
                        result.detail.contains("timeout", ignoreCase = true)
                    ) {
                        BulkErrorState.DNS_TIMEOUT
                    } else {
                        BulkErrorState.DNS_SERVER_ERROR
                    }
                    BulkCommandError(
                        commandName = name,
                        command = cmd,
                        errorMessage = lines.lastOrNull() ?: result.detail,
                        executedAtMs = startedAt,
                        durationMs = duration,
                        telemetry = BulkCommandTelemetry(
                            tool = "dig",
                            hostname = parsed.fqdn,
                            resolvedIp = serverHost,
                            port = serverPort,
                            protocol = BulkProtocol.DNS_UDP,
                            networkType = networkType,
                            errorStates = listOf(errState.name),
                            returnedSummary = result.detail,
                            toolParameters = toolParams,
                            invokedCommand = cmd,
                            appliedGlobalParams = globalParams,
                        ),
                    )
                }
                is DigResult.NoNetwork -> BulkCommandError(
                    commandName = name,
                    command = cmd,
                    errorMessage = lines.lastOrNull() ?: "NO NETWORK",
                    executedAtMs = startedAt,
                    durationMs = duration,
                    telemetry = BulkCommandTelemetry(
                        tool = "dig",
                        hostname = parsed.fqdn,
                        resolvedIp = serverHost,
                        port = serverPort,
                        protocol = BulkProtocol.DNS_UDP,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.NO_NETWORK.name),
                        returnedSummary = "NO NETWORK",
                        toolParameters = toolParams,
                        invokedCommand = cmd,
                        appliedGlobalParams = globalParams,
                    ),
                )
                is DigResult.Error -> {
                    val errState = classifyDnsMessageError(result.message)
                    BulkCommandError(
                        commandName = name,
                        command = cmd,
                        errorMessage = lines.lastOrNull() ?: result.message,
                        executedAtMs = startedAt,
                        durationMs = duration,
                        telemetry = BulkCommandTelemetry(
                            tool = "dig",
                            hostname = parsed.fqdn,
                            resolvedIp = serverHost,
                            port = serverPort,
                            protocol = BulkProtocol.DNS_UDP,
                            networkType = networkType,
                            errorStates = listOf(errState.name),
                            returnedSummary = result.message,
                            toolParameters = toolParams,
                            invokedCommand = cmd,
                            appliedGlobalParams = globalParams,
                        ),
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val errMsg = e.message ?: BulkActionsRepository.ERROR_UNKNOWN
            BulkCommandError(
                commandName = name,
                command = cmd,
                errorMessage = errMsg,
                executedAtMs = startedAt,
                durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
                telemetry = BulkCommandTelemetry(
                    tool = "dig",
                    protocol = BulkProtocol.DNS_UDP,
                    networkType = networkType,
                    errorStates = listOf(BulkErrorState.EXECUTION_ERROR.name),
                    returnedSummary = errMsg,
                    invokedCommand = cmd,
                ),
            )
        }
    }
}

// ── ntp ─────────────────────────────────────────────────────────────────

internal fun BulkActionsRepository.checkDeviceAddressFamily(
    name: String,
    cmd: String,
    addressFamily: DnsAddressFamily,
    tool: String = "",
    hostname: String = "",
    port: String = "",
    protocol: BulkProtocol? = null,
    networkType: String = "Unknown",
    toolParameters: String = "",
    executedAtMs: Long = System.currentTimeMillis(),
    isProxyfied: Boolean = false,
): BulkCommandError? = when (addressFamily) {
    DnsAddressFamily.IPV6_ONLY ->
        if (!hostResolver.hasDeviceIpv6Address()) {
            deviceAddressFamilyMissingError(
                name = name,
                cmd = cmd,
                addressFamily = addressFamily,
                tool = tool,
                hostname = hostname,
                port = port,
                protocol = protocol,
                networkType = networkType,
                toolParameters = toolParameters,
                executedAtMs = executedAtMs,
                isProxyfied = isProxyfied,
            )
        } else null
    DnsAddressFamily.IPV4_ONLY ->
        if (!hostResolver.hasDeviceIpv4Address()) {
            deviceAddressFamilyMissingError(
                name = name,
                cmd = cmd,
                addressFamily = addressFamily,
                tool = tool,
                hostname = hostname,
                port = port,
                protocol = protocol,
                networkType = networkType,
                toolParameters = toolParameters,
                executedAtMs = executedAtMs,
                isProxyfied = isProxyfied,
            )
        } else null
    DnsAddressFamily.SYSTEM -> null
}

internal fun BulkActionsRepository.deviceAddressFamilyMissingError(
    name: String,
    cmd: String,
    addressFamily: DnsAddressFamily,
    tool: String = "",
    hostname: String = "",
    port: String = "",
    protocol: BulkProtocol? = null,
    networkType: String = "Unknown",
    toolParameters: String = "",
    executedAtMs: Long = System.currentTimeMillis(),
    durationMs: Long = 0L,
    isProxyfied: Boolean = false,
): BulkCommandError = when (addressFamily) {
    DnsAddressFamily.IPV6_ONLY -> {
        val msg = "Device has no routable IPv6 address (only has an IPv4 address)"
        BulkCommandError(
            commandName = name,
            command = cmd,
            errorMessage = msg,
            isProxyfied = isProxyfied,
            isIpv6 = true,
            executedAtMs = executedAtMs,
            durationMs = durationMs,
            telemetry = BulkCommandTelemetry(
                tool = tool.ifEmpty { detectCanonicalTool(cmd) },
                hostname = hostname,
                port = port,
                protocol = protocol,
                networkType = networkType,
                errorStates = listOf(BulkErrorState.NO_IPV6_NETWORK.name),
                returnedSummary = msg,
                toolParameters = toolParameters,
                invokedCommand = cmd,
                appliedGlobalParams = buildGlobalParamsList(isIpv6 = true),
            ),
        )
    }
    DnsAddressFamily.IPV4_ONLY -> {
        val msg = "Device has no routable IPv4 address (only has an IPv6 address)"
        BulkCommandError(
            commandName = name,
            command = cmd,
            errorMessage = msg,
            isProxyfied = isProxyfied,
            isForcedIpv4 = true,
            executedAtMs = executedAtMs,
            durationMs = durationMs,
            telemetry = BulkCommandTelemetry(
                tool = tool.ifEmpty { detectCanonicalTool(cmd) },
                hostname = hostname,
                port = port,
                protocol = protocol,
                networkType = networkType,
                errorStates = listOf(BulkErrorState.NO_IPV4_NETWORK.name),
                returnedSummary = msg,
                toolParameters = toolParameters,
                invokedCommand = cmd,
                appliedGlobalParams = buildGlobalParamsList(isForcedIpv4 = true),
            ),
        )
    }
    DnsAddressFamily.SYSTEM -> BulkCommandError(
        commandName = name,
        command = cmd,
        errorMessage = BulkActionsRepository.ERROR_UNKNOWN,
        isProxyfied = isProxyfied,
        executedAtMs = executedAtMs,
        durationMs = durationMs,
    )
}

internal suspend fun BulkActionsRepository.executeNtp(
    name: String,
    cmd: String,
    timeoutMs: Long?,
    networkType: String = "Unknown",
): BulkCommandResult {
    return withContext(Dispatchers.IO) {
        val startedAt = System.currentTimeMillis()
        val parsed = when (val p = parseNtpCommand(cmd)) {
            is NtpCommandParseResult.Error ->
                return@withContext BulkCommandError(
                    commandName = name,
                    command = cmd,
                    errorMessage = p.message,
                    isIpv6 = p.isIpv6,
                    isForcedIpv4 = p.isForcedIpv4,
                    executedAtMs = startedAt,
                    durationMs = 0L,
                    telemetry = BulkCommandTelemetry(
                        tool = "ntp",
                        port = "123",
                        protocol = BulkProtocol.UDP,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                        returnedSummary = p.message,
                        toolParameters = extractRawFlags(cmd.split(Regex("\\s+"))),
                        invokedCommand = cmd,
                        appliedGlobalParams = buildGlobalParamsList(isIpv6 = p.isIpv6, isForcedIpv4 = p.isForcedIpv4),
                    ),
                )
            is NtpCommandParseResult.Success -> p
        }
        val addressFamily = parsed.addressFamily
        val hasIpv6 = parsed.isIpv6
        val forcedIpv4 = DnsResolutionHelper.isEffectiveForcedIpv4(parsed.server, addressFamily)
        val toolParams = extractToolParametersExcludingHost(cmd, parsed.server)
        try {
            checkDeviceAddressFamily(
                name = name,
                cmd = cmd,
                addressFamily = addressFamily,
                tool = "ntp",
                hostname = parsed.server,
                port = parsed.port.toString(),
                protocol = BulkProtocol.UDP,
                networkType = networkType,
                toolParameters = toolParams,
                executedAtMs = startedAt,
            )?.let { return@withContext it }

            val t0 = System.currentTimeMillis()
            val scopedResolver = scopedHostResolver(parsed.dnsServerSpec, timeoutMs)
            val activeDns = scopedResolver.safeActiveDnsServer()
            val literalAddr = DnsResolutionHelper.parseLiteralAddress(parsed.server)
            val inheritedDns = if (parsed.dnsServerSpec == null && literalAddr == null) activeDns else null
            val globalParams = buildGlobalParamsList(
                isIpv6 = hasIpv6,
                isForcedIpv4 = forcedIpv4,
                inheritedDns = inheritedDns,
            )
            val repo = if (ntpRepo != null && parsed.dnsServerSpec == null && bulkDnsServer == null) {
                ntpRepo
            } else {
                NtpRepository(scopedResolver)
            }
            val result = repo.query(parsed.server, parsed.port, addressFamily, timeoutMs)
            val duration = (System.currentTimeMillis() - t0).coerceAtLeast(0L)

            val lines = buildList {
                add("[${timestampFmt.format(LocalDateTime.now())}] $cmd")
                when (result) {
                    is NtpResult.Success -> {
                        add("[${timestampFmt.format(LocalDateTime.now())}] Status: SUCCESS (${duration}ms)")
                        result.resolvedIp?.takeIf { it.isNotBlank() }?.let { add("  Resolved IP:  $it") }
                        add("  Server Time:  ${result.serverTime}")
                        add("  Clock Offset: ${result.offsetMs} ms")
                        add("  Round-Trip:   ${result.delayMs} ms")
                    }
                    is NtpResult.DnsFailure ->
                        when {
                            result.detail != null ->
                                add("[${timestampFmt.format(LocalDateTime.now())}] Status: DNS FAILURE - ${result.detail} (${duration}ms)")
                            result.noAaaaRecord ->
                                add("[${timestampFmt.format(LocalDateTime.now())}] Status: DNS FAILURE (AAAA) - No AAAA record found for \"${result.host}\" (${duration}ms)")
                            result.noARecord ->
                                add("[${timestampFmt.format(LocalDateTime.now())}] Status: DNS FAILURE (A) - No A record found for \"${result.host}\" (${duration}ms)")
                            else ->
                                add("[${timestampFmt.format(LocalDateTime.now())}] Status: DNS FAILURE - ${result.host} (${duration}ms)")
                        }
                    is NtpResult.Timeout ->
                        add("[${timestampFmt.format(LocalDateTime.now())}] Status: TIMEOUT - ${result.host} (${duration}ms)")
                    is NtpResult.NoNetwork ->
                        add("[${timestampFmt.format(LocalDateTime.now())}] Status: NO NETWORK (${duration}ms)")
                    is NtpResult.Error ->
                        add("[${timestampFmt.format(LocalDateTime.now())}] Status: ERROR - ${result.message} (${duration}ms)")
                }
            }

            when (result) {
                is NtpResult.Success -> BulkCommandSuccess(
                    commandName = name,
                    command = cmd,
                    outputLines = lines,
                    durationMs = duration,
                    isIpv6 = hasIpv6,
                    isForcedIpv4 = forcedIpv4,
                    executedAtMs = startedAt,
                    telemetry = BulkCommandTelemetry(
                        tool = "ntp",
                        hostname = parsed.server,
                        resolvedIp = result.resolvedIp.orEmpty(),
                        port = parsed.port.toString(),
                        protocol = BulkProtocol.UDP,
                        networkType = networkType,
                        errorStates = emptyList(),
                        returnedSummary = "offset=${result.offsetMs}ms rtt=${result.delayMs}ms",
                        toolParameters = toolParams,
                        invokedCommand = cmd,
                        appliedGlobalParams = globalParams,
                    ),
                )
                is NtpResult.DnsFailure -> {
                    val errState = classifyDnsMessageError(result.detail, result.noAaaaRecord, result.noARecord)
                    val errMsg = lines.lastOrNull() ?: BulkActionsRepository.ERROR_UNKNOWN
                    BulkCommandError(
                        commandName = name,
                        command = cmd,
                        errorMessage = errMsg,
                        isIpv6 = hasIpv6,
                        isForcedIpv4 = forcedIpv4,
                        executedAtMs = startedAt,
                        durationMs = duration,
                        telemetry = BulkCommandTelemetry(
                            tool = "ntp",
                            hostname = parsed.server,
                            port = parsed.port.toString(),
                            protocol = BulkProtocol.UDP,
                            networkType = networkType,
                            errorStates = listOf(errState.name),
                            returnedSummary = result.detail ?: errMsg,
                            toolParameters = toolParams,
                            invokedCommand = cmd,
                            appliedGlobalParams = globalParams,
                        ),
                    )
                }
                is NtpResult.Timeout -> BulkCommandError(
                    commandName = name,
                    command = cmd,
                    errorMessage = lines.lastOrNull() ?: "TIMEOUT",
                    isIpv6 = hasIpv6,
                    isForcedIpv4 = forcedIpv4,
                    executedAtMs = startedAt,
                    durationMs = duration,
                    telemetry = BulkCommandTelemetry(
                        tool = "ntp",
                        hostname = parsed.server,
                        port = parsed.port.toString(),
                        protocol = BulkProtocol.UDP,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.READ_TIMEOUT.name),
                        returnedSummary = "TIMEOUT - ${result.host}",
                        toolParameters = toolParams,
                        invokedCommand = cmd,
                        appliedGlobalParams = globalParams,
                    ),
                )
                is NtpResult.NoNetwork -> BulkCommandError(
                    commandName = name,
                    command = cmd,
                    errorMessage = lines.lastOrNull() ?: "NO NETWORK",
                    isIpv6 = hasIpv6,
                    isForcedIpv4 = forcedIpv4,
                    executedAtMs = startedAt,
                    durationMs = duration,
                    telemetry = BulkCommandTelemetry(
                        tool = "ntp",
                        hostname = parsed.server,
                        port = parsed.port.toString(),
                        protocol = BulkProtocol.UDP,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.NO_NETWORK.name),
                        returnedSummary = "NO NETWORK",
                        toolParameters = toolParams,
                        invokedCommand = cmd,
                        appliedGlobalParams = globalParams,
                    ),
                )
                is NtpResult.Error -> {
                    val errState = classifyGenericNetworkError(result.message)
                    BulkCommandError(
                        commandName = name,
                        command = cmd,
                        errorMessage = lines.lastOrNull() ?: result.message,
                        isIpv6 = hasIpv6,
                        isForcedIpv4 = forcedIpv4,
                        executedAtMs = startedAt,
                        durationMs = duration,
                        telemetry = BulkCommandTelemetry(
                            tool = "ntp",
                            hostname = parsed.server,
                            port = parsed.port.toString(),
                            protocol = BulkProtocol.UDP,
                            networkType = networkType,
                            errorStates = listOf(errState.name),
                            returnedSummary = result.message,
                            toolParameters = toolParams,
                            invokedCommand = cmd,
                            appliedGlobalParams = globalParams,
                        ),
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val errMsg = e.message ?: BulkActionsRepository.ERROR_UNKNOWN
            BulkCommandError(
                commandName = name,
                command = cmd,
                errorMessage = errMsg,
                isIpv6 = hasIpv6,
                isForcedIpv4 = forcedIpv4,
                executedAtMs = startedAt,
                durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
                telemetry = BulkCommandTelemetry(
                    tool = "ntp",
                    hostname = parsed.server,
                    port = parsed.port.toString(),
                    protocol = BulkProtocol.UDP,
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

