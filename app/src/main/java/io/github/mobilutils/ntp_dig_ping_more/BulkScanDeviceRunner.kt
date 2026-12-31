package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.BulkActionsRepository.Companion.DnsServerFlagParseResult
import io.github.mobilutils.ntp_dig_ping_more.BulkActionsRepository.Companion.PortScanCommandParseResult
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


// ── port-scan (formerly nmap) ───────────────────────────────────────

internal suspend fun BulkActionsRepository.executePortScan(
    name: String,
    cmd: String,
    timeoutMs: Long?,
    networkType: String = "Unknown",
): BulkCommandResult {
    return withContext(Dispatchers.IO) {
        val startedAt = System.currentTimeMillis()
        val parsed = when (val p = parsePortScanCommand(cmd)) {
            is PortScanCommandParseResult.Error ->
                return@withContext BulkCommandError(
                    commandName = name,
                    command = cmd,
                    errorMessage = p.message,
                    isIpv6 = p.isIpv6,
                    isForcedIpv4 = p.isForcedIpv4,
                    executedAtMs = startedAt,
                    durationMs = 0L,
                    telemetry = BulkCommandTelemetry(
                        tool = "port-scan",
                        protocol = BulkProtocol.TCP,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                        returnedSummary = p.message,
                        toolParameters = extractRawFlags(cmd.split(Regex("\\s+"))),
                        invokedCommand = cmd,
                        appliedGlobalParams = buildGlobalParamsList(isIpv6 = p.isIpv6, isForcedIpv4 = p.isForcedIpv4),
                    ),
                )
            is PortScanCommandParseResult.Success -> p
        }
        val addressFamily = parsed.addressFamily
        val hasIpv6 = parsed.isIpv6
        val host = parsed.host
        val forcedIpv4 = DnsResolutionHelper.isEffectiveForcedIpv4(host, addressFamily)
        val ports = parsed.ports
        val protocol = parsed.protocol
        val bulkProtocol = if (protocol == PortScannerProtocol.UDP) BulkProtocol.UDP else BulkProtocol.TCP
        val connectTimeout = parsed.connectTimeoutMs
        val toolParams = extractToolParametersExcludingHost(cmd, host)
        try {
            checkDeviceAddressFamily(
                name = name,
                cmd = cmd,
                addressFamily = addressFamily,
                tool = "port-scan",
                hostname = host,
                port = parsed.canonicalPortsSpec,
                protocol = bulkProtocol,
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

            // Resolve host before scanning (explicitly AAAA-only when --ipv6, A-only when --ipv4)
            val resolvedAddr = try {
                scopedResolver.resolve(host, addressFamily)
            } catch (e: NoIpv4NetworkException) {
                return@withContext deviceAddressFamilyMissingError(
                    name = name,
                    cmd = cmd,
                    addressFamily = DnsAddressFamily.IPV4_ONLY,
                    tool = "port-scan",
                    hostname = host,
                    port = parsed.canonicalPortsSpec,
                    protocol = bulkProtocol,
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
                    tool = "port-scan",
                    hostname = host,
                    port = parsed.canonicalPortsSpec,
                    protocol = bulkProtocol,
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
                        tool = "port-scan",
                        hostname = host,
                        port = parsed.canonicalPortsSpec,
                        protocol = bulkProtocol,
                        networkType = networkType,
                        errorStates = listOf(errState.name),
                        returnedSummary = errMsg,
                        toolParameters = toolParams,
                        invokedCommand = cmd,
                        appliedGlobalParams = globalParams,
                    ),
                )
            }

            val openPorts = portScannerRepo.scanPorts(
                address = resolvedAddr,
                ports = ports,
                protocol = protocol,
                tcpTimeoutMs = connectTimeout,
                udpTimeoutMs = connectTimeout,
                concurrencyLimit = PortScannerRepository.DEFAULT_CONCURRENCY_LIMIT,
                abortOnNetworkUnreachable = false,
                scanDispatcher = Dispatchers.IO,
            ).openPorts

            val duration = (System.currentTimeMillis() - t0).coerceAtLeast(0L)
            val lines = buildList {
                add("[${timestampFmt.format(LocalDateTime.now())}] $cmd")
                if (openPorts.isEmpty()) {
                    add("[${timestampFmt.format(LocalDateTime.now())}] Status: CLOSED (${duration}ms)")
                    add("  No open ports found.")
                } else {
                    add("[${timestampFmt.format(LocalDateTime.now())}] Status: SUCCESS (${duration}ms)")
                    add("  Open ports: ${openPorts.joinToString(", ")}")
                }
            }
            val resolvedIp = resolvedAddr.hostAddress.orEmpty()
            if (openPorts.isEmpty()) {
                BulkCommandClosed(
                    commandName = name,
                    command = cmd,
                    outputLines = lines,
                    durationMs = duration,
                    isIpv6 = hasIpv6,
                    isForcedIpv4 = forcedIpv4,
                    executedAtMs = startedAt,
                    telemetry = BulkCommandTelemetry(
                        tool = "port-scan",
                        hostname = host,
                        resolvedIp = resolvedIp,
                        port = parsed.canonicalPortsSpec,
                        protocol = bulkProtocol,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.ALL_PORTS_CLOSED.name),
                        returnedSummary = "No open ports (${parsed.canonicalPortsSpec})",
                        toolParameters = toolParams,
                        invokedCommand = cmd,
                        appliedGlobalParams = globalParams,
                    ),
                )
            } else {
                BulkCommandSuccess(
                    commandName = name,
                    command = cmd,
                    outputLines = lines,
                    durationMs = duration,
                    isIpv6 = hasIpv6,
                    isForcedIpv4 = forcedIpv4,
                    executedAtMs = startedAt,
                    telemetry = BulkCommandTelemetry(
                        tool = "port-scan",
                        hostname = host,
                        resolvedIp = resolvedIp,
                        port = parsed.canonicalPortsSpec,
                        protocol = bulkProtocol,
                        networkType = networkType,
                        errorStates = emptyList(),
                        returnedSummary = "Open ports: ${openPorts.joinToString(", ")}",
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
                    tool = "port-scan",
                    hostname = host,
                    port = parsed.canonicalPortsSpec,
                    protocol = bulkProtocol,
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


// ── device-info ─────────────────────────────────────────────────────

internal suspend fun BulkActionsRepository.executeDeviceInfo(
    name: String,
    cmd: String,
    networkType: String = "Unknown",
): BulkCommandResult {
    return withContext(Dispatchers.IO) {
        val startedAt = System.currentTimeMillis()
        val parts = cmd.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (parts.any { it == "--dns-server" || it.startsWith("--dns-server=") }) {
            val msg = "--dns-server is not supported for 'device-info'"
            return@withContext BulkCommandError(
                commandName = name,
                command = cmd,
                errorMessage = msg,
                executedAtMs = startedAt,
                durationMs = 0L,
                telemetry = BulkCommandTelemetry(
                    tool = "device-info",
                    protocol = BulkProtocol.LOCAL,
                    networkType = networkType,
                    errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                    returnedSummary = msg,
                    toolParameters = extractRawFlags(parts),
                    invokedCommand = cmd,
                ),
            )
        }
        try {
            val t0 = System.currentTimeMillis()
            val repo = SystemInfoRepository(context)
            val di = repo.getDeviceInfo()
            val activeDnsOverride = bulkDnsServer ?: hostResolver.safeActiveDnsServer()
            val dur = (System.currentTimeMillis() - t0).coerceAtLeast(0L)

            val lines = buildList {
                add("[${timestampFmt.format(LocalDateTime.now())}] $cmd")
                add("[${timestampFmt.format(LocalDateTime.now())}] Status: SUCCESS (${dur}ms)")
                add("  Device Name: ${di.deviceName}")
                add("  Android Version: ${di.androidVersion}")
                add("  API Level: ${di.apiLevel}")
                add("  IPv4: ${di.ipv4Address ?: "N/A"}")
                add("  IPv6: ${di.ipv6Address ?: "N/A"}")
                add("  Subnet Mask: ${di.subnetMask ?: "N/A"}")
                add("  Default Gateway: ${di.defaultGateway ?: "N/A"}")
                add("  NTP Server: ${di.ntpServer ?: "N/A"}")
                add("  DNS Servers: ${di.dnsServers?.joinToString(", ") ?: "N/A"}")
                if (activeDnsOverride != null) {
                    add("  App DNS Override: ${activeDnsOverride.formatTrace()}")
                }
                add("  Carrier: ${di.carrierName ?: "N/A"}")
                add("  Wi-Fi SSID: ${di.wifiSSID ?: "N/A"}")
                add("  Battery Level: ${di.batteryLevel ?: "N/A"}%")
                add("  Charging: ${di.isCharging ?: "N/A"}")
                add("  Battery Health: ${di.batteryHealth ?: "N/A"}")
                add("  Time Since Reboot: ${di.timeSinceReboot}")
                if (di.imeiList.isEmpty()) {
                    add("  IMEI: ${di.imeiFallback ?: "N/A"}")
                } else {
                    di.imeiList.forEachIndexed { index, imei ->
                        add("  IMEI Slot ${index + 1}: $imei")
                    }
                }
                add("  Serial: ${di.serialNumber ?: "N/A"}")
                add("  ICCID: ${di.iccid ?: "N/A"}")
                add("  Total RAM: ${di.totalRam ?: "N/A"}")
                add("  Available RAM: ${di.availableRam ?: "N/A"}")
                add("  Total Storage: ${di.totalStorage ?: "N/A"}")
                add("  Available Storage: ${di.availableStorage ?: "N/A"}")
                add("  CPU ABI: ${di.cpuAbi?.joinToString(", ") ?: "N/A"}")
                add("  Active Network: ${di.activeNetworkType ?: "N/A"}")
            }
            val summary = "${di.deviceName} / Android ${di.androidVersion} (API ${di.apiLevel}) / ${di.activeNetworkType ?: "N/A"}"
            BulkCommandSuccess(
                commandName = name,
                command = cmd,
                outputLines = lines,
                durationMs = dur,
                executedAtMs = startedAt,
                telemetry = BulkCommandTelemetry(
                    tool = "device-info",
                    protocol = BulkProtocol.LOCAL,
                    networkType = networkType,
                    errorStates = emptyList(),
                    returnedSummary = summary,
                    toolParameters = extractRawFlags(parts),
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
                executedAtMs = startedAt,
                durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
                telemetry = BulkCommandTelemetry(
                    tool = "device-info",
                    protocol = BulkProtocol.LOCAL,
                    networkType = networkType,
                    errorStates = listOf(BulkErrorState.EXECUTION_ERROR.name),
                    returnedSummary = errMsg,
                    invokedCommand = cmd,
                ),
            )
        }
    }
}


// ── lan-scan ────────────────────────────────────────────────────────

internal suspend fun BulkActionsRepository.executeLanScan(
    name: String,
    cmd: String,
    timeoutMs: Long?,
    networkType: String = "Unknown",
): BulkCommandResult {
    return withContext(Dispatchers.IO) {
        val startedAt = System.currentTimeMillis()
        val rawParts = cmd.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val dnsParsed = when (val d = extractDnsServerFlag(rawParts)) {
            is DnsServerFlagParseResult.Success -> d
            is DnsServerFlagParseResult.Error -> return@withContext BulkCommandError(
                commandName = name,
                command = cmd,
                errorMessage = d.message,
                executedAtMs = startedAt,
                durationMs = 0L,
                telemetry = BulkCommandTelemetry(
                    tool = "lan-scan",
                    protocol = BulkProtocol.ARP_ICMP,
                    networkType = networkType,
                    errorStates = listOf(BulkErrorState.INVALID_ARGS.name),
                    returnedSummary = d.message,
                    toolParameters = extractRawFlags(rawParts),
                    invokedCommand = cmd,
                ),
            )
        }
        val toolParams = extractRawFlags(rawParts)
        try {
            val t0 = System.currentTimeMillis()
            val repo = LanScannerRepository(context)
            val subnet = repo.getLocalSubnetInfo()
                ?: return@withContext BulkCommandError(
                    commandName = name,
                    command = cmd,
                    errorMessage = BulkActionsRepository.ERROR_NO_WIFI,
                    executedAtMs = startedAt,
                    durationMs = (System.currentTimeMillis() - t0).coerceAtLeast(0L),
                    telemetry = BulkCommandTelemetry(
                        tool = "lan-scan",
                        protocol = BulkProtocol.ARP_ICMP,
                        networkType = networkType,
                        errorStates = listOf(BulkErrorState.NO_WIFI.name),
                        returnedSummary = BulkActionsRepository.ERROR_NO_WIFI,
                        toolParameters = toolParams,
                        invokedCommand = cmd,
                    ),
                )

            val effectiveDns = effectiveDnsSpec(dnsParsed.spec) ?: hostResolver.safeActiveDnsServer()
            val inheritedDns = if (dnsParsed.spec == null) effectiveDns else null
            val globalParams = buildGlobalParamsList(inheritedDns = inheritedDns)

            val out = mutableListOf<String>()
            out.add("[${timestampFmt.format(LocalDateTime.now())}] $cmd")
            out.add("[${timestampFmt.format(LocalDateTime.now())}] Subnet: ${subnet.cidr}")
            out.add("[${timestampFmt.format(LocalDateTime.now())}] Scanning up to 256 hosts…")

            val limit = minOf(subnet.numHosts, 256L).toInt()
            val ips = (0 until limit).map { i -> repo.longToIp(subnet.baseIp + i.toLong() + 1) }
            val routerIp = repo.longToIp(subnet.baseIp + 1)
            val scannedDevices = repo.scanIps(
                ips = ips,
                routerIp = routerIp,
                dnsServer = effectiveDns,
                timeoutMs = timeoutMs,
                concurrencyLimit = 1,
                ioDispatcher = Dispatchers.IO,
                onPtrWarning = { e ->
                    out.add("Warning: ${e.message}; skipping further PTR lookups")
                },
            )
            val devices = scannedDevices.map { d ->
                buildString {
                    append(d.ip)
                    d.mac?.let { append(" MAC:$it") }
                    d.hostname?.let { append(" Host:$it") }
                    d.pingMs?.let { append(" RTT:${it}ms") }
                    if (d.isRouter) append(" [ROUTER]")
                }
            }

            val dur = (System.currentTimeMillis() - t0).coerceAtLeast(0L)
            out.add("[${timestampFmt.format(LocalDateTime.now())}] Status: COMPLETE (${dur}ms)")
            out.add("  Devices found: ${devices.size}")
            devices.forEach { out.add("  $it") }
            BulkCommandSuccess(
                commandName = name,
                command = cmd,
                outputLines = out,
                durationMs = dur,
                executedAtMs = startedAt,
                telemetry = BulkCommandTelemetry(
                    tool = "lan-scan",
                    hostname = subnet.cidr,
                    resolvedIp = subnet.ipAddress,
                    protocol = BulkProtocol.ARP_ICMP,
                    networkType = networkType,
                    errorStates = emptyList(),
                    returnedSummary = "${devices.size} device(s) found in ${subnet.cidr}",
                    toolParameters = toolParams,
                    invokedCommand = cmd,
                    appliedGlobalParams = globalParams,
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
                executedAtMs = startedAt,
                durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
                telemetry = BulkCommandTelemetry(
                    tool = "lan-scan",
                    protocol = BulkProtocol.ARP_ICMP,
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

