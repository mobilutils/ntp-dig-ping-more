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


// ── google-timesync ─────────────────────────────────────────────────

internal suspend fun BulkActionsRepository.executeGoogleTimeSync(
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
                    tool = "google-timesync",
                    protocol = BulkProtocol.HTTP,
                    networkType = networkType,
                    errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                    returnedSummary = d.message,
                    toolParameters = extractRawFlags(rawParts),
                    invokedCommand = cmd,
                ),
            )
        }
        val (addressFamily, cleanParts) = extractAddressFamilyFlags(dnsParsed.cleanParts)
        if (addressFamily == null) {
            return@withContext BulkCommandError(
                commandName = name,
                command = cmd,
                errorMessage = BulkActionsRepository.ERROR_CONFLICTING_IP_FAMILY,
                isProxyfied = bulkProxyResolver != null,
                executedAtMs = startedAt,
                durationMs = 0L,
                telemetry = BulkCommandTelemetry(
                    tool = "google-timesync",
                    protocol = BulkProtocol.HTTP,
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
        var parsedTargetUrl: String? = null
        var argIdx = 1
        while (argIdx < cleanParts.size) {
            val tok = cleanParts[argIdx]
            when {
                tok == "-t" -> {
                    val rawTimeout = cleanParts.getOrNull(++argIdx)
                        ?: return@withContext BulkCommandError(
                            commandName = name,
                            command = cmd,
                            errorMessage = "Missing timeout seconds for -t",
                            isProxyfied = bulkProxyResolver != null,
                            executedAtMs = startedAt,
                            durationMs = 0L,
                            telemetry = BulkCommandTelemetry(
                                tool = "google-timesync",
                                protocol = BulkProtocol.HTTP,
                                networkType = networkType,
                                errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                                returnedSummary = "Missing timeout seconds for -t",
                                toolParameters = extractRawFlags(rawParts),
                                invokedCommand = cmd,
                            ),
                        )
                    if (rawTimeout.toIntOrNull()?.let { it > 0 } != true) {
                        val msg = "Invalid -t timeout '$rawTimeout'"
                        return@withContext BulkCommandError(
                            commandName = name,
                            command = cmd,
                            errorMessage = msg,
                            isProxyfied = bulkProxyResolver != null,
                            executedAtMs = startedAt,
                            durationMs = 0L,
                            telemetry = BulkCommandTelemetry(
                                tool = "google-timesync",
                                protocol = BulkProtocol.HTTP,
                                networkType = networkType,
                                errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                                returnedSummary = msg,
                                toolParameters = extractRawFlags(rawParts),
                                invokedCommand = cmd,
                            ),
                        )
                    }
                }
                tok.startsWith("http://", ignoreCase = true) || tok.startsWith("https://", ignoreCase = true) -> {
                    parsedTargetUrl = tok
                }
            }
            argIdx++
        }
        val targetUrl = parsedTargetUrl ?: GoogleTimeSyncRepository.DEFAULT_URL
        val uriParts = parseUrlEndpoint(targetUrl)
        val toolParams = extractToolParametersExcludingHost(cmd, targetUrl)
        try {
            forcedIpv4 = DnsResolutionHelper.isEffectiveForcedIpv4(targetUrl, addressFamily)
            checkDeviceAddressFamily(
                name = name,
                cmd = cmd,
                addressFamily = addressFamily,
                tool = "google-timesync",
                hostname = uriParts.host,
                port = uriParts.port.toString(),
                protocol = uriParts.protocol,
                networkType = networkType,
                toolParameters = toolParams,
                executedAtMs = startedAt,
                isProxyfied = bulkProxyResolver != null,
            )?.let { return@withContext it }

            val t0 = System.currentTimeMillis()
            // Use proxy-aware + custom-DNS-scoped repo
            val scopedResolver = scopedHostResolver(dnsParsed.spec, timeoutMs)
            val activeDns = scopedResolver.safeActiveDnsServer()
            val literalAddr = DnsResolutionHelper.parseLiteralAddress(uriParts.host)
            val effectiveProxy = scopedProxyResolver(dnsParsed.spec, scopedResolver)
            val repo = GoogleTimeSyncRepository(proxyResolver = effectiveProxy, hostResolver = scopedResolver)
            val result = repo.fetchGoogleTime(targetUrl, addressFamily, timeoutMs)
            val dur = (System.currentTimeMillis() - t0).coerceAtLeast(0L)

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

            var resolvedIp = if (isProxyfied) "via-proxy" else ""
            var errorStates: List<String> = emptyList()
            var returnedSummary = ""

            val lines = buildList {
                add("[${timestampFmt.format(LocalDateTime.now())}] $cmd")
                when (result) {
                    is GoogleTimeSyncResult.Success -> {
                        resolvedIp = result.data.resolvedIp?.takeIf { it.isNotBlank() } ?: resolvedIp
                        add("[${timestampFmt.format(LocalDateTime.now())}] Status: SUCCESS (${dur}ms)")
                        if (resolvedIp.isNotBlank()) add("  Resolved IP:  $resolvedIp")
                        add("  Server Time:  ${java.util.Date(result.data.serverTimeMillis)}")
                        add("  RTT:          ${result.data.rttMillis} ms")
                        add("  Offset:       ${result.data.offsetMillis} ms")
                        add("  Corrected:    ${java.util.Date(result.data.correctedServerTimeMillis)}")
                        returnedSummary = "offset=${result.data.offsetMillis}ms rtt=${result.data.rttMillis}ms"
                    }
                    is GoogleTimeSyncResult.NoNetwork -> {
                        add("[${timestampFmt.format(LocalDateTime.now())}] Status: NO NETWORK (${dur}ms)")
                        errorStates = listOf(BulkErrorState.NO_NETWORK.name)
                        returnedSummary = "NO NETWORK"
                    }
                    is GoogleTimeSyncResult.Timeout -> {
                        add("[${timestampFmt.format(LocalDateTime.now())}] Status: TIMEOUT (${dur}ms)")
                        errorStates = listOf(BulkErrorState.READ_TIMEOUT.name)
                        returnedSummary = "TIMEOUT"
                    }
                    is GoogleTimeSyncResult.HttpError -> {
                        add("[${timestampFmt.format(LocalDateTime.now())}] Status: HTTP ${result.code} (${dur}ms)")
                        errorStates = listOf(BulkErrorState.httpCode(result.code))
                        returnedSummary = "HTTP ${result.code}"
                    }
                    is GoogleTimeSyncResult.ParseError -> {
                        add("[${timestampFmt.format(LocalDateTime.now())}] Status: PARSE ERROR - ${result.message} (${dur}ms)")
                        errorStates = listOf(BulkErrorState.PARSE_ERROR.name)
                        returnedSummary = result.message
                    }
                    is GoogleTimeSyncResult.Error -> {
                        add("[${timestampFmt.format(LocalDateTime.now())}] Status: ERROR - ${result.message} (${dur}ms)")
                        errorStates = listOf(classifyGenericNetworkError(result.message).name)
                        returnedSummary = result.message
                    }
                    is GoogleTimeSyncResult.ProxyError -> {
                        add("[${timestampFmt.format(LocalDateTime.now())}] Status: PROXY ERROR - ${result.reason} (${dur}ms)")
                        errorStates = listOf(BulkErrorState.PROXY_PAC_ERROR.name)
                        returnedSummary = "PROXY ERROR: ${result.reason}"
                    }
                }
            }

            val telemetry = BulkCommandTelemetry(
                tool = "google-timesync",
                hostname = uriParts.host,
                resolvedIp = resolvedIp,
                port = uriParts.port.toString(),
                protocol = uriParts.protocol,
                networkType = networkType,
                errorStates = errorStates,
                returnedSummary = returnedSummary,
                toolParameters = toolParams,
                invokedCommand = cmd,
                appliedGlobalParams = globalParams,
            )

            when (result) {
                is GoogleTimeSyncResult.Success -> BulkCommandSuccess(
                    commandName = name,
                    command = cmd,
                    outputLines = lines,
                    durationMs = dur,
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
                    durationMs = dur,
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
                    tool = "google-timesync",
                    hostname = uriParts.host,
                    port = uriParts.port.toString(),
                    protocol = uriParts.protocol,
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


// ── sleep ───────────────────────────────────────────────────────

internal suspend fun BulkActionsRepository.executeSleep(
    name: String,
    cmd: String,
    timeoutMs: Long?,
    networkType: String = "Unknown",
): BulkCommandResult {
    return withContext(Dispatchers.IO) {
        val t0 = System.currentTimeMillis()
        val parts = cmd.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val toolParams = parts.drop(1).joinToString(" ")
        try {
            if (parts.any { it == "--dns-server" || it.startsWith("--dns-server=") }) {
                val msg = "--dns-server is not supported for 'sleep'"
                return@withContext BulkCommandError(
                    commandName = name,
                    command = cmd,
                    errorMessage = msg,
                    executedAtMs = t0,
                    durationMs = 0L,
                    telemetry = BulkCommandTelemetry(
                        tool = "sleep",
                        protocol = BulkProtocol.LOCAL,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                        returnedSummary = msg,
                        toolParameters = toolParams,
                        invokedCommand = cmd,
                    ),
                )
            }
            if (parts.size < 2 || parts[1].toIntOrNull() == null) {
                val msg = "Invalid sleep argument. Expected: sleep N (integer)"
                return@withContext BulkCommandError(
                    commandName = name,
                    command = cmd,
                    errorMessage = msg,
                    executedAtMs = t0,
                    durationMs = 0L,
                    telemetry = BulkCommandTelemetry(
                        tool = "sleep",
                        protocol = BulkProtocol.LOCAL,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                        returnedSummary = msg,
                        toolParameters = toolParams,
                        invokedCommand = cmd,
                    ),
                )
            }

            val n = parts[1].toInt()
            val actualSeconds = if (n > 3600) 3600 else if (n < 1) {
                val msg = "Sleep duration must be between 1 and 3600 seconds"
                return@withContext BulkCommandError(
                    commandName = name,
                    command = cmd,
                    errorMessage = msg,
                    executedAtMs = t0,
                    durationMs = 0L,
                    telemetry = BulkCommandTelemetry(
                        tool = "sleep",
                        protocol = BulkProtocol.LOCAL,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                        returnedSummary = msg,
                        toolParameters = toolParams,
                        invokedCommand = cmd,
                    ),
                )
            } else n

            var remaining = actualSeconds.toLong()

            while (remaining > 0) {
                ensureActive()
                delay(minOf(remaining, 1L) * 1000L)
                remaining--
            }

            val durationMs = (System.currentTimeMillis() - t0).coerceAtLeast(0L)
            val summary = "Slept for $actualSeconds seconds (${durationMs}ms)"
            BulkCommandSuccess(
                commandName = name,
                command = cmd,
                outputLines = listOf(summary),
                durationMs = durationMs,
                executedAtMs = t0,
                telemetry = BulkCommandTelemetry(
                    tool = "sleep",
                    protocol = BulkProtocol.LOCAL,
                    networkType = networkType,
                    errorStates = emptyList(),
                    returnedSummary = summary,
                    toolParameters = toolParams,
                    invokedCommand = cmd,
                ),
            )
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            val dur = (System.currentTimeMillis() - t0).coerceAtLeast(0L)
            BulkCommandTimeout(
                commandName = name,
                command = cmd,
                executedAtMs = t0,
                durationMs = dur,
                telemetry = BulkCommandTelemetry(
                    tool = "sleep",
                    protocol = BulkProtocol.LOCAL,
                    networkType = networkType,
                    errorStates = listOf(BulkErrorState.COMMAND_TIMEOUT.name),
                    returnedSummary = "Command timed out",
                    toolParameters = toolParams,
                    invokedCommand = cmd,
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val errMsg = e.message ?: BulkActionsRepository.ERROR_UNKNOWN
            BulkCommandError(
                commandName = name,
                command = cmd,
                errorMessage = errMsg,
                executedAtMs = t0,
                durationMs = (System.currentTimeMillis() - t0).coerceAtLeast(0L),
                telemetry = BulkCommandTelemetry(
                    tool = "sleep",
                    protocol = BulkProtocol.LOCAL,
                    networkType = networkType,
                    errorStates = listOf(BulkErrorState.EXECUTION_ERROR.name),
                    returnedSummary = errMsg,
                    toolParameters = toolParams,
                    invokedCommand = cmd,
                ),
            )
        }
    }
}

// ── comment ─────────────────────────────────────────────────────

internal fun BulkActionsRepository.executeComment(
    name: String,
    cmd: String,
    networkType: String = "Unknown",
): BulkCommandResult {
    val startedAt = System.currentTimeMillis()
    if (hasUnquotedDnsServerFlag(cmd)) {
        val msg = "--dns-server is not supported for 'comment'"
        return BulkCommandError(
            commandName = name,
            command = cmd,
            errorMessage = msg,
            executedAtMs = startedAt,
            durationMs = 0L,
            telemetry = BulkCommandTelemetry(
                tool = "comment",
                protocol = BulkProtocol.LOCAL,
                networkType = networkType,
                errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                returnedSummary = msg,
                invokedCommand = cmd,
            ),
        )
    }
    val commentRaw = cmd.replaceFirst(Regex("""(?i)^\s*comment\b\s*"""), "")
    val commentText = stripCommentQuotes(commentRaw)
    return BulkCommandComment(
        commandName = name,
        command = cmd,
        comment = commentText,
        executedAtMs = startedAt,
        durationMs = 0L,
        telemetry = BulkCommandTelemetry(
            tool = "comment",
            protocol = BulkProtocol.LOCAL,
            networkType = networkType,
            errorStates = emptyList(),
            returnedSummary = commentText,
            invokedCommand = cmd,
        ),
    )
}

// ── unknown command (safe allowlist policy, replaces executeRaw) ────────

internal fun BulkActionsRepository.executeUnknownCommand(
    name: String,
    cmd: String,
    prefix: String,
    networkType: String = "Unknown",
): BulkCommandResult {
    val startedAt = System.currentTimeMillis()
    val token = prefix.ifBlank { "(empty)" }
    val hint = didYouMeanHint(prefix)
    val message = buildString {
        append("Unknown command '$token'.")
        if (hint != null) {
            append(" Did you mean '$hint'?")
        } else {
            append(" Supported commands: ${SUPPORTED_COMMAND_LIST}.")
        }
    }
    return BulkCommandError(
        commandName = name,
        command = cmd,
        errorMessage = message,
        executedAtMs = startedAt,
        durationMs = 0L,
        telemetry = BulkCommandTelemetry(
            tool = token,
            protocol = BulkProtocol.LOCAL,
            networkType = networkType,
            errorStates = listOf(BulkErrorState.UNKNOWN_COMMAND.name),
            returnedSummary = message,
            toolParameters = cmd.trim().split(Regex("\\s+")).drop(1).joinToString(" "),
            invokedCommand = cmd,
        ),
    )
}

