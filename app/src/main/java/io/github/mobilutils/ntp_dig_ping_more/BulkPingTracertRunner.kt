package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.BulkActionsRepository.Companion.DnsServerFlagParseResult
import io.github.mobilutils.ntp_dig_ping_more.BulkActionsRepository.Companion.TracertCommandParseResult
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


// ── ping / ping6 ───────────────────────────────────────────────────────

internal suspend fun BulkActionsRepository.executePing(
    name: String,
    cmd: String,
    rawParts: List<String>,
    timeoutMs: Long?,
    impliedIpv6: Boolean = false,
    networkType: String = "Unknown",
): BulkCommandResult {
    return withContext(Dispatchers.IO) {
        val startedAt = System.currentTimeMillis()
        val dnsParsed = when (val d = extractDnsServerFlag(rawParts)) {
            is DnsServerFlagParseResult.Success -> d
            is DnsServerFlagParseResult.Error -> return@withContext BulkCommandError(
                commandName = name,
                command = cmd,
                errorMessage = d.message,
                executedAtMs = startedAt,
                durationMs = 0L,
                telemetry = BulkCommandTelemetry(
                    tool = "ping",
                    protocol = if (impliedIpv6) BulkProtocol.ICMPV6 else BulkProtocol.ICMP,
                    networkType = networkType,
                    errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                    returnedSummary = d.message,
                    toolParameters = extractRawFlags(rawParts),
                    invokedCommand = cmd,
                ),
            )
        }
        val (parsedFamily, parts) = extractAddressFamilyFlags(dnsParsed.cleanParts)
        val addressFamily = when {
            parsedFamily == null -> null
            impliedIpv6 && parsedFamily == DnsAddressFamily.IPV4_ONLY -> null
            impliedIpv6 -> DnsAddressFamily.IPV6_ONLY
            else -> parsedFamily
        }
        if (addressFamily == null) {
            return@withContext BulkCommandError(
                commandName = name,
                command = cmd,
                errorMessage = BulkActionsRepository.ERROR_CONFLICTING_IP_FAMILY,
                executedAtMs = startedAt,
                durationMs = 0L,
                telemetry = BulkCommandTelemetry(
                    tool = "ping",
                    protocol = if (impliedIpv6) BulkProtocol.ICMPV6 else BulkProtocol.ICMP,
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
        var toolParams = ""
        val baseProtocol = if (hasIpv6) BulkProtocol.ICMPV6 else BulkProtocol.ICMP
        try {
            // Parse -c count (default 4)
            val countIdx = parts.indexOf("-c")
            val count = if (countIdx >= 0 && countIdx < parts.size - 1) {
                parts[countIdx + 1].toIntOrNull() ?: 4
            } else {
                4
            }

            // Parse -t timeout (default 0 = no per-packet timeout)
            val timeoutIdx = parts.indexOf("-t")
            val timeout = if (timeoutIdx >= 0 && timeoutIdx < parts.size - 1) {
                parts[timeoutIdx + 1].toIntOrNull() ?: 0
            } else {
                0
            }

            // Host = first non-flag argument after skipping flag-value pairs
            val extractedHost = run {
                var i = 1
                val flags = setOf("-c", "-t", "-W", "-i", "-I", "-D", "-S", "-p", "-f", "-q", "-C", "-N", "-R", "-r", "-l", "-L", "-M", "-n", "-O", "-s", "-T", "-v")
                while (i < parts.size) {
                    val tok = parts[i]
                    if (tok == "--") {
                        i++
                        break
                    }
                    if (tok in flags && i + 1 < parts.size) i += 2
                    else if (tok.startsWith("-")) i++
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
                        isIpv6 = hasIpv6,
                        executedAtMs = startedAt,
                        durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
                        telemetry = BulkCommandTelemetry(
                            tool = "ping",
                            protocol = baseProtocol,
                            networkType = networkType,
                            errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                            returnedSummary = msg,
                            toolParameters = extractToolParametersForPing(rawParts, null),
                            invokedCommand = cmd,
                            appliedGlobalParams = buildGlobalParamsList(isIpv6 = hasIpv6),
                        ),
                    )
                }
            }
            if (validatedHost == null) {
                val msg = "Missing target host for ping"
                return@withContext BulkCommandError(
                    commandName = name,
                    command = cmd,
                    errorMessage = msg,
                    isIpv6 = hasIpv6,
                    executedAtMs = startedAt,
                    durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
                    telemetry = BulkCommandTelemetry(
                        tool = "ping",
                        protocol = baseProtocol,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                        returnedSummary = msg,
                        toolParameters = extractToolParametersForPing(rawParts, null),
                        invokedCommand = cmd,
                        appliedGlobalParams = buildGlobalParamsList(isIpv6 = hasIpv6),
                    ),
                )
            }
            host = validatedHost
            toolParams = extractToolParametersForPing(rawParts, host)
            forcedIpv4 = DnsResolutionHelper.isEffectiveForcedIpv4(host, addressFamily)

            checkDeviceAddressFamily(
                name = name,
                cmd = cmd,
                addressFamily = addressFamily,
                tool = "ping",
                hostname = host,
                port = "",
                protocol = baseProtocol,
                networkType = networkType,
                toolParameters = toolParams,
                executedAtMs = startedAt,
            )?.let { return@withContext it }

            val t0 = System.currentTimeMillis()
            val scopedResolver = scopedHostResolver(dnsParsed.spec, timeoutMs)
            val activeDns = scopedResolver.safeActiveDnsServer()
            val literalAddr = DnsResolutionHelper.parseLiteralAddress(host)
            val inheritedDns = if (dnsParsed.spec == null && literalAddr == null) activeDns else null
            val globalParams = buildGlobalParamsList(
                isIpv6 = hasIpv6,
                isForcedIpv4 = forcedIpv4,
                inheritedDns = inheritedDns,
            )

            val resolvedTarget = if (addressFamily != DnsAddressFamily.SYSTEM || literalAddr != null || activeDns != null) {
                try {
                    scopedResolver.resolve(host, addressFamily)
                } catch (e: NoIpv4NetworkException) {
                    return@withContext deviceAddressFamilyMissingError(
                        name = name,
                        cmd = cmd,
                        addressFamily = DnsAddressFamily.IPV4_ONLY,
                        tool = "ping",
                        hostname = host,
                        port = "",
                        protocol = BulkProtocol.ICMP,
                        networkType = networkType,
                        toolParameters = toolParams,
                        executedAtMs = startedAt,
                        durationMs = (System.currentTimeMillis() - t0).coerceAtLeast(0L),
                    )
                } catch (e: NoIpv6NetworkException) {
                    return@withContext deviceAddressFamilyMissingError(
                        name = name,
                        cmd = cmd,
                        addressFamily = DnsAddressFamily.IPV6_ONLY,
                        tool = "ping",
                        hostname = host,
                        port = "",
                        protocol = BulkProtocol.ICMPV6,
                        networkType = networkType,
                        toolParameters = toolParams,
                        executedAtMs = startedAt,
                        durationMs = (System.currentTimeMillis() - t0).coerceAtLeast(0L),
                    )
                } catch (e: UnknownHostException) {
                    val errState = classifyUnknownHostException(e)
                    val errMsg = e.message ?: BulkActionsRepository.ERROR_UNKNOWN_HOST
                    return@withContext BulkCommandError(
                        commandName = name,
                        command = cmd,
                        errorMessage = errMsg,
                        isIpv6 = hasIpv6,
                        isForcedIpv4 = forcedIpv4,
                        executedAtMs = startedAt,
                        durationMs = (System.currentTimeMillis() - t0).coerceAtLeast(0L),
                        telemetry = BulkCommandTelemetry(
                            tool = "ping",
                            hostname = host,
                            protocol = baseProtocol,
                            networkType = networkType,
                            errorStates = listOf(errState.name),
                            returnedSummary = errMsg,
                            toolParameters = toolParams,
                            invokedCommand = cmd,
                            appliedGlobalParams = globalParams,
                        ),
                    )
                }
            } else {
                null
            }
            val pingTarget = HostValidator.requireValidTargetHost(resolvedTarget?.hostAddress ?: host)
            val isIpv6Target = resolvedTarget is Inet6Address
            val effectiveProtocol = if (isIpv6Target || hasIpv6) BulkProtocol.ICMPV6 else BulkProtocol.ICMP

            val output = mutableListOf<String>()
            val exitCode = pingRepo.runPing(
                target = pingTarget,
                isIpv6Target = isIpv6Target,
                count = count,
                perPacketTimeoutSec = timeout,
                ioDispatcher = Dispatchers.IO,
                onLine = { output.add(it) },
            )
            val duration = (System.currentTimeMillis() - t0).coerceAtLeast(0L)

            val metrics = parsePingOutputMetrics(output)
            val resolvedIp = resolvedTarget?.hostAddress ?: metrics.resolvedIp.orEmpty()
            val isPartialLoss = metrics.packetLossPct != null &&
                metrics.packetLossPct > 0.0 &&
                metrics.packetLossPct < 100.0
            val isFullLoss = metrics.packetLossPct != null && metrics.packetLossPct >= 100.0

            val statusLabel = when {
                isPartialLoss -> "WARNING - PARTIAL PACKET LOSS (${metrics.lossLabel})"
                exitCode == 0 -> "SUCCESS"
                else -> "FAILED"
            }
            val lines = buildList {
                add("[${timestampFmt.format(LocalDateTime.now())}] $cmd")
                add("[${timestampFmt.format(LocalDateTime.now())}] Status: $statusLabel (${duration}ms)")
                if (activeDns != null && literalAddr == null && resolvedTarget?.hostAddress != null) {
                    add("Resolved $host -> ${resolvedTarget.hostAddress} via ${activeDns.formatTrace()}")
                }
                addAll(output)
            }

            when {
                isPartialLoss -> {
                    val summary = buildString {
                        append("${metrics.lossLabel} packet loss")
                        metrics.rttSummary?.let { append(", rtt=$it ms") }
                    }
                    BulkCommandWarning(
                        commandName = name,
                        command = cmd,
                        outputLines = lines,
                        durationMs = duration,
                        isIpv6 = hasIpv6,
                        isForcedIpv4 = forcedIpv4,
                        executedAtMs = startedAt,
                        telemetry = BulkCommandTelemetry(
                            tool = "ping",
                            hostname = host,
                            resolvedIp = resolvedIp,
                            protocol = effectiveProtocol,
                            networkType = networkType,
                            errorStates = listOf(BulkErrorState.PACKET_LOSS_PARTIAL.name),
                            returnedSummary = summary,
                            toolParameters = toolParams,
                            invokedCommand = cmd,
                            appliedGlobalParams = globalParams,
                        ),
                    )
                }
                exitCode == 0 && !isFullLoss -> {
                    val summary = buildString {
                        append(metrics.lossLabel?.let { "$it packet loss" } ?: "0% packet loss")
                        metrics.rttSummary?.let { append(", rtt=$it ms") }
                    }
                    BulkCommandSuccess(
                        commandName = name,
                        command = cmd,
                        outputLines = lines,
                        durationMs = duration,
                        isIpv6 = hasIpv6,
                        isForcedIpv4 = forcedIpv4,
                        executedAtMs = startedAt,
                        telemetry = BulkCommandTelemetry(
                            tool = "ping",
                            hostname = host,
                            resolvedIp = resolvedIp,
                            protocol = effectiveProtocol,
                            networkType = networkType,
                            errorStates = emptyList(),
                            returnedSummary = summary,
                            toolParameters = toolParams,
                            invokedCommand = cmd,
                            appliedGlobalParams = globalParams,
                        ),
                    )
                }
                else -> {
                    val combinedOut = output.joinToString("\n")
                    val errState = classifyPingFailure(combinedOut, isFullLoss)
                    val errLine = lines.lastOrNull() ?: BulkActionsRepository.ERROR_UNKNOWN
                    BulkCommandError(
                        commandName = name,
                        command = cmd,
                        errorMessage = errLine,
                        isIpv6 = hasIpv6,
                        isForcedIpv4 = forcedIpv4,
                        executedAtMs = startedAt,
                        durationMs = duration,
                        telemetry = BulkCommandTelemetry(
                            tool = "ping",
                            hostname = host,
                            resolvedIp = resolvedIp,
                            protocol = effectiveProtocol,
                            networkType = networkType,
                            errorStates = listOf(errState.name),
                            returnedSummary = errLine,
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
                    tool = "ping",
                    hostname = host,
                    protocol = baseProtocol,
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


// ── tracert ─────────────────────────────────────────────────────────

internal suspend fun BulkActionsRepository.executeTracert(
    name: String,
    cmd: String,
    timeoutMs: Long?,
    networkType: String = "Unknown",
): BulkCommandResult {
    return withContext(Dispatchers.IO) {
        val startedAt = System.currentTimeMillis()
        val parsed = when (val p = parseTracertCommand(cmd)) {
            is TracertCommandParseResult.Error ->
                return@withContext BulkCommandError(
                    commandName = name,
                    command = cmd,
                    errorMessage = p.message,
                    isIpv6 = p.isIpv6,
                    isForcedIpv4 = p.isForcedIpv4,
                    executedAtMs = startedAt,
                    durationMs = 0L,
                    telemetry = BulkCommandTelemetry(
                        tool = "tracert",
                        protocol = if (p.isIpv6) BulkProtocol.ICMPV6 else BulkProtocol.ICMP,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                        returnedSummary = p.message,
                        toolParameters = extractRawFlags(cmd.split(Regex("\\s+"))),
                        invokedCommand = cmd,
                        appliedGlobalParams = buildGlobalParamsList(isIpv6 = p.isIpv6, isForcedIpv4 = p.isForcedIpv4),
                    ),
                )
            is TracertCommandParseResult.Success -> p
        }
        val addressFamily = parsed.addressFamily
        val hasIpv6 = parsed.isIpv6
        val maxHops = parsed.maxHops
        val host = parsed.host
        val forcedIpv4 = DnsResolutionHelper.isEffectiveForcedIpv4(host, addressFamily)
        val toolParams = extractToolParametersExcludingHost(cmd, host)
        val baseProtocol = if (hasIpv6) BulkProtocol.ICMPV6 else BulkProtocol.ICMP
        try {
            checkDeviceAddressFamily(
                name = name,
                cmd = cmd,
                addressFamily = addressFamily,
                tool = "tracert",
                hostname = host,
                port = "",
                protocol = baseProtocol,
                networkType = networkType,
                toolParameters = toolParams,
                executedAtMs = startedAt,
            )?.let { return@withContext it }

            val t0 = System.currentTimeMillis()
            val scopedResolver = scopedHostResolver(parsed.dnsServerSpec, timeoutMs)
            val activeDns = scopedResolver.safeActiveDnsServer()
            val literalAddr = DnsResolutionHelper.parseLiteralAddress(host)
            val inheritedDns = if (parsed.dnsServerSpec == null && literalAddr == null) activeDns else null
            val globalParams = buildGlobalParamsList(
                isIpv6 = hasIpv6,
                isForcedIpv4 = forcedIpv4,
                inheritedDns = inheritedDns,
            )

            val resolvedTarget = if (addressFamily != DnsAddressFamily.SYSTEM || literalAddr != null || activeDns != null) {
                try {
                    scopedResolver.resolve(host, addressFamily)
                } catch (e: NoIpv4NetworkException) {
                    return@withContext deviceAddressFamilyMissingError(
                        name = name,
                        cmd = cmd,
                        addressFamily = DnsAddressFamily.IPV4_ONLY,
                        tool = "tracert",
                        hostname = host,
                        port = "",
                        protocol = BulkProtocol.ICMP,
                        networkType = networkType,
                        toolParameters = toolParams,
                        executedAtMs = startedAt,
                        durationMs = (System.currentTimeMillis() - t0).coerceAtLeast(0L),
                    )
                } catch (e: NoIpv6NetworkException) {
                    return@withContext deviceAddressFamilyMissingError(
                        name = name,
                        cmd = cmd,
                        addressFamily = DnsAddressFamily.IPV6_ONLY,
                        tool = "tracert",
                        hostname = host,
                        port = "",
                        protocol = BulkProtocol.ICMPV6,
                        networkType = networkType,
                        toolParameters = toolParams,
                        executedAtMs = startedAt,
                        durationMs = (System.currentTimeMillis() - t0).coerceAtLeast(0L),
                    )
                } catch (e: UnknownHostException) {
                    val errState = classifyUnknownHostException(e)
                    val errMsg = e.message ?: BulkActionsRepository.ERROR_UNKNOWN_HOST
                    return@withContext BulkCommandError(
                        commandName = name,
                        command = cmd,
                        errorMessage = errMsg,
                        isIpv6 = hasIpv6,
                        isForcedIpv4 = forcedIpv4,
                        executedAtMs = startedAt,
                        durationMs = (System.currentTimeMillis() - t0).coerceAtLeast(0L),
                        telemetry = BulkCommandTelemetry(
                            tool = "tracert",
                            hostname = host,
                            protocol = baseProtocol,
                            networkType = networkType,
                            errorStates = listOf(errState.name),
                            returnedSummary = errMsg,
                            toolParameters = toolParams,
                            invokedCommand = cmd,
                            appliedGlobalParams = globalParams,
                        ),
                    )
                }
            } else {
                null
            }
            val pingTarget = HostValidator.requireValidTargetHost(resolvedTarget?.hostAddress ?: host)
            val isIpv6Target = resolvedTarget is Inet6Address
            val effectiveProtocol = if (isIpv6Target || hasIpv6) BulkProtocol.ICMPV6 else BulkProtocol.ICMP

            val out = mutableListOf<String>()
            var dstReached = false
            var reachedIp: String? = null
            var hops = 0

            out.add("[${timestampFmt.format(LocalDateTime.now())}] $cmd")
            if (activeDns != null && literalAddr == null && resolvedTarget?.hostAddress != null) {
                out.add("Resolved $host -> ${resolvedTarget.hostAddress} via ${activeDns.formatTrace()}")
            }
            out.add("traceroute to $host, $maxHops hops max")

            for (ttl in 1..maxHops) {
                ensureActive()
                val hop = tracerouteRepo.probeHop(pingTarget, ttl, isIpv6Target)
                out.add(hop.displayLine)
                if (hop.isReachable) {
                    hops++
                }
                if (hop.isDestination) {
                    dstReached = true
                    reachedIp = hop.hopIp
                    break
                }
            }

            val dur = (System.currentTimeMillis() - t0).coerceAtLeast(0L)
            val resolvedIp = resolvedTarget?.hostAddress ?: reachedIp.orEmpty()
            if (dstReached) {
                out.add("[${timestampFmt.format(LocalDateTime.now())}] Status: COMPLETE (${dur}ms)")
                out.add("  Reachable hops: $hops, Destination reached: true")
                BulkCommandSuccess(
                    commandName = name,
                    command = cmd,
                    outputLines = out,
                    durationMs = dur,
                    isIpv6 = hasIpv6,
                    isForcedIpv4 = forcedIpv4,
                    executedAtMs = startedAt,
                    telemetry = BulkCommandTelemetry(
                        tool = "tracert",
                        hostname = host,
                        resolvedIp = resolvedIp,
                        protocol = effectiveProtocol,
                        networkType = networkType,
                        errorStates = emptyList(),
                        returnedSummary = "$hops hop(s), destination reached",
                        toolParameters = toolParams,
                        invokedCommand = cmd,
                        appliedGlobalParams = globalParams,
                    ),
                )
            } else {
                out.add("[${timestampFmt.format(LocalDateTime.now())}] Status: WARNING - MAX HOPS UNREACHED (${dur}ms)")
                out.add("  Reachable hops: $hops, Destination reached: false")
                BulkCommandWarning(
                    commandName = name,
                    command = cmd,
                    outputLines = out,
                    durationMs = dur,
                    isIpv6 = hasIpv6,
                    isForcedIpv4 = forcedIpv4,
                    executedAtMs = startedAt,
                    telemetry = BulkCommandTelemetry(
                        tool = "tracert",
                        hostname = host,
                        resolvedIp = resolvedIp,
                        protocol = effectiveProtocol,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.MAX_HOPS_UNREACHED.name),
                        returnedSummary = "$hops hop(s), destination not reached within $maxHops hops",
                        toolParameters = toolParams,
                        invokedCommand = cmd,
                        appliedGlobalParams = globalParams,
                    ),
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
                isIpv6 = hasIpv6,
                isForcedIpv4 = forcedIpv4,
                executedAtMs = startedAt,
                durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
                telemetry = BulkCommandTelemetry(
                    tool = "tracert",
                    hostname = host,
                    protocol = baseProtocol,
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

