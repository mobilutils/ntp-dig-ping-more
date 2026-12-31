package io.github.mobilutils.ntp_dig_ping_more

import io.github.mobilutils.ntp_dig_ping_more.BulkActionsRepository.Companion.DigCommandParseResult
import io.github.mobilutils.ntp_dig_ping_more.BulkActionsRepository.Companion.DnsServerFlagParseResult
import io.github.mobilutils.ntp_dig_ping_more.BulkActionsRepository.Companion.NtpCommandParseResult
import io.github.mobilutils.ntp_dig_ping_more.BulkActionsRepository.Companion.PortScanCommandParseResult
import io.github.mobilutils.ntp_dig_ping_more.BulkActionsRepository.Companion.TracertCommandParseResult
import java.util.Locale

internal fun extractAddressFamilyFlags(parts: List<String>): Pair<DnsAddressFamily?, List<String>> {
    var hasIpv6 = false
    var hasIpv4 = false
    val cleanParts = ArrayList<String>(parts.size)
    for (tok in parts) {
        when (tok) {
            "--ipv6" -> hasIpv6 = true
            "--ipv4" -> hasIpv4 = true
            else -> cleanParts.add(tok)
        }
    }
    val family = when {
        hasIpv4 && hasIpv6 -> null
        hasIpv6 -> DnsAddressFamily.IPV6_ONLY
        hasIpv4 -> DnsAddressFamily.IPV4_ONLY
        else -> DnsAddressFamily.SYSTEM
    }
    return family to cleanParts
}

/**
 * Extracts `--dns-server <spec>` or `--dns-server=<spec>` from [parts],
 * validating the IP literal + optional port via [DnsServerSpec.parse].
 */
internal fun extractDnsServerFlag(parts: List<String>): DnsServerFlagParseResult {
    var parsedSpec: DnsServerSpec? = null
    val clean = ArrayList<String>(parts.size)
    var i = 0
    while (i < parts.size) {
        val tok = parts[i]
        when {
            tok == "--dns-server" -> {
                if (parsedSpec != null) {
                    return DnsServerFlagParseResult.Error("Multiple --dns-server flags are not allowed")
                }
                val raw = parts.getOrNull(++i)?.trim()
                if (raw.isNullOrEmpty()) {
                    return DnsServerFlagParseResult.Error("Missing argument for --dns-server")
                }
                val spec = DnsServerSpec.parse(raw, DnsServerSource.COMMAND_FLAG)
                    ?: return DnsServerFlagParseResult.Error(
                        "Invalid --dns-server value: \"$raw\" (expected IPv4 or IPv6 literal with optional :port)"
                    )
                parsedSpec = spec
            }
            tok.startsWith("--dns-server=") -> {
                if (parsedSpec != null) {
                    return DnsServerFlagParseResult.Error("Multiple --dns-server flags are not allowed")
                }
                val raw = tok.substringAfter('=').trim()
                if (raw.isEmpty()) {
                    return DnsServerFlagParseResult.Error("Missing argument for --dns-server=")
                }
                val spec = DnsServerSpec.parse(raw, DnsServerSource.COMMAND_FLAG)
                    ?: return DnsServerFlagParseResult.Error(
                        "Invalid --dns-server value: \"$raw\" (expected IPv4 or IPv6 literal with optional :port)"
                    )
                parsedSpec = spec
            }
            else -> clean.add(tok)
        }
        i++
    }
    return DnsServerFlagParseResult.Success(spec = parsedSpec, cleanParts = clean)
}

/**
 * Returns `true` if `cmd` contains an unquoted `--dns-server` flag token
 * (ignoring `--dns-server` appearing inside a quoted comment body).
 */
internal fun hasUnquotedDnsServerFlag(cmd: String): Boolean {
    val rest = cmd.replaceFirst(Regex("""(?i)^\s*comment\b\s*"""), "")
    var inSingle = false
    var inDouble = false
    val token = StringBuilder()
    fun tokenMatchesFlag(t: String): Boolean =
        t == "--dns-server" || t.startsWith("--dns-server=")
    var i = 0
    while (i < rest.length) {
        val c = rest[i]
        when {
            c == '\'' && !inDouble -> {
                inSingle = !inSingle
                token.clear()
            }
            c == '"' && !inSingle -> {
                inDouble = !inDouble
                token.clear()
            }
            !inSingle && !inDouble && c.isWhitespace() -> {
                if (tokenMatchesFlag(token.toString())) return true
                token.clear()
            }
            !inSingle && !inDouble -> {
                token.append(c)
            }
        }
        i++
    }
    return tokenMatchesFlag(token.toString())
}

/**
 * Parses `port-scan [-p ports] [-u|--udp] [-t timeout] [--ipv4|--ipv6] [--dns-server ip[:port]] <host>`
 * or positional `port-scan [ports] <host>`.
 *
 * When `-p` is omitted:
 * - 1 positional arg -> treated as `<host>` with default port `22`.
 * - 2 positional args -> `<ports> <host>`, validated via [PortSpecParser].
 */
internal fun parsePortScanCommand(cmd: String): PortScanCommandParseResult {
    val rawParts = cmd.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    val dnsParsed = when (val d = extractDnsServerFlag(rawParts)) {
        is DnsServerFlagParseResult.Success -> d
        is DnsServerFlagParseResult.Error ->
            return PortScanCommandParseResult.Error(d.message, isIpv6 = false)
    }
    val (addressFamily, parts) = extractAddressFamilyFlags(dnsParsed.cleanParts)
    if (addressFamily == null) {
        return PortScanCommandParseResult.Error(BulkActionsRepository.ERROR_CONFLICTING_IP_FAMILY, isIpv6 = false)
    }
    val hasIpv6 = addressFamily == DnsAddressFamily.IPV6_ONLY
    val hasIpv4 = addressFamily == DnsAddressFamily.IPV4_ONLY

    var explicitPortsSpec: String? = null
    var protocol = PortScannerProtocol.TCP
    var explicitTimeoutSec: Int? = null
    val positional = mutableListOf<String>()

    var i = 1
    while (i < parts.size) {
        val tok = parts[i]
        when {
            tok == "-p" || tok == "--ports" -> {
                val rawPorts = parts.getOrNull(++i)
                    ?: return PortScanCommandParseResult.Error("Missing argument for $tok", hasIpv6, hasIpv4)
                explicitPortsSpec = rawPorts
            }
            tok.startsWith("--ports=") -> {
                explicitPortsSpec = tok.substringAfter('=')
            }
            tok == "-u" || tok == "--udp" -> {
                protocol = PortScannerProtocol.UDP
            }
            tok == "-t" -> {
                val rawT = parts.getOrNull(++i)
                    ?: return PortScanCommandParseResult.Error("Missing argument for -t", hasIpv6, hasIpv4)
                explicitTimeoutSec = rawT.toIntOrNull()?.takeIf { it > 0 }
                    ?: return PortScanCommandParseResult.Error("Invalid timeout value '$rawT'", hasIpv6, hasIpv4)
            }
            tok == "--" -> {
                positional.addAll(parts.subList(i + 1, parts.size))
                break
            }
            tok.startsWith("-") -> {
                return PortScanCommandParseResult.Error("Unsupported port-scan flag: $tok", hasIpv6, hasIpv4)
            }
            else -> {
                positional.add(tok)
            }
        }
        i++
    }

    val (portsSpec, rawHost) = if (explicitPortsSpec != null) {
        if (positional.size != 1) {
            return PortScanCommandParseResult.Error(
                "Usage: port-scan [-p ports] [-u|--udp] [-t timeout] [--ipv4|--ipv6] <host>",
                hasIpv6,
                hasIpv4,
            )
        }
        explicitPortsSpec to positional[0]
    } else {
        when (positional.size) {
            1 -> "22" to positional[0]
            2 -> positional[0] to positional[1]
            else -> return PortScanCommandParseResult.Error(
                "Usage: port-scan [-p ports] [-u|--udp] [-t timeout] [--ipv4|--ipv6] <host>",
                hasIpv6,
                hasIpv4,
            )
        }
    }

    val host = HostValidator.validateTargetHost(rawHost).getOrElse { err ->
        return PortScanCommandParseResult.Error(err.message ?: "Invalid host '$rawHost'", hasIpv6, hasIpv4)
    }

    val parsedPorts = when (val res = PortSpecParser.parse(portsSpec)) {
        is PortSpecParseResult.Valid -> res
        is PortSpecParseResult.Invalid -> {
            return PortScanCommandParseResult.Error(res.error.toDiagnosticMessage(), hasIpv6, hasIpv4)
        }
    }

    val connectTimeoutMs = explicitTimeoutSec?.times(1000)
        ?: if (protocol == PortScannerProtocol.UDP) 1000 else 2000

    return PortScanCommandParseResult.Success(
        host = host,
        ports = parsedPorts.ports,
        canonicalPortsSpec = parsedPorts.canonicalSpec,
        protocol = protocol,
        connectTimeoutMs = connectTimeoutMs,
        isIpv6 = hasIpv6,
        isForcedIpv4 = hasIpv4,
        dnsServerSpec = dnsParsed.spec,
    )
}

/**
 * Parses `dig [@server] [--dns-server ip[:port]] [-t N] [--type MX,TXT] <fqdn> [TYPE...]` in any flag order.
 * Keeps `-t N` strictly for timeout seconds (failing fast if given a record type like `-t MX`)
 * and defaults to [DigRecordType.DEFAULT_SELECTION] (`A + AAAA`) when omitted.
 *
 * Co-occurring `@server` and `--dns-server` are normalized via [DnsServerSpec.parse]:
 * allowed if they resolve to the exact same `(address, port)`; fails fast on mismatch or FQDN `@server`.
 */
internal fun parseDigCommandFull(cmd: String): DigCommandParseResult {
    val rawParts = cmd.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (rawParts.isEmpty()) return DigCommandParseResult.Error("Missing target FQDN for dig")

    val dnsParsed = when (val d = extractDnsServerFlag(rawParts)) {
        is DnsServerFlagParseResult.Success -> d
        is DnsServerFlagParseResult.Error -> return DigCommandParseResult.Error(d.message)
    }
    val parts = dnsParsed.cleanParts
    val flagDnsSpec = dnsParsed.spec

    var server: String? = null
    val positional = mutableListOf<String>()
    val explicitTypes = mutableListOf<DigRecordType>()

    fun parseTypeList(rawList: String): Result<List<DigRecordType>> {
        val items = rawList.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (items.isEmpty()) {
            return Result.failure(IllegalArgumentException("Missing record types for --type"))
        }
        val resolved = mutableListOf<DigRecordType>()
        for (item in items) {
            val mapped = DigRecordType.parseOrNull(item)
                ?: return Result.failure(
                    IllegalArgumentException(
                        "Unsupported DIG record type '$item'. Supported: " +
                            DigRecordType.entries.joinToString(", ") { it.displayName }
                    )
                )
            resolved.add(mapped)
        }
        return Result.success(resolved)
    }

    var i = 1
    while (i < parts.size) {
        val tok = parts[i]
        when {
            tok == "-t" -> {
                val rawTimeout = parts.getOrNull(++i)
                    ?: return DigCommandParseResult.Error("Missing timeout seconds for -t")
                val seconds = rawTimeout.toIntOrNull()?.takeIf { it > 0 }
                if (seconds == null) {
                    val hint = if (DigRecordType.parseOrNull(rawTimeout) != null) {
                        " (use --type $rawTimeout for record types)"
                    } else {
                        ""
                    }
                    return DigCommandParseResult.Error(
                        "Invalid -t timeout '$rawTimeout'$hint"
                    )
                }
            }
            tok == "--type" || tok == "--types" -> {
                val rawList = parts.getOrNull(++i)
                    ?: return DigCommandParseResult.Error("Missing record types for $tok")
                val parsedTypes = parseTypeList(rawList)
                    .getOrElse { return DigCommandParseResult.Error(it.message ?: "Invalid record types") }
                explicitTypes.addAll(parsedTypes)
            }
            tok.startsWith("--type=", ignoreCase = true) || tok.startsWith("--types=", ignoreCase = true) -> {
                val rawList = tok.substringAfter('=')
                val parsedTypes = parseTypeList(rawList)
                    .getOrElse { return DigCommandParseResult.Error(it.message ?: "Invalid record types") }
                explicitTypes.addAll(parsedTypes)
            }
            tok.startsWith("@") -> {
                val host = tok.substring(1).trim()
                if (host.isEmpty()) {
                    return DigCommandParseResult.Error("Missing DNS server host after '@'")
                }
                val validServer = HostValidator.validateDnsServerHost(host).getOrElse { err ->
                    return DigCommandParseResult.Error(err.message ?: "Invalid DNS server '$host'")
                }
                server = validServer
            }
            tok == "--" -> {
                positional.addAll(parts.subList(i + 1, parts.size))
                break
            }
            tok.startsWith("-") -> {
                return DigCommandParseResult.Error("Unknown option '$tok' for dig")
            }
            else -> {
                positional.add(tok)
            }
        }
        i++
    }

    val rawFqdn = positional.firstOrNull()
        ?: return DigCommandParseResult.Error("Missing target FQDN for dig")
    val fqdn = HostValidator.validateTargetHost(rawFqdn).getOrElse { err ->
        return DigCommandParseResult.Error(err.message ?: "Invalid FQDN '$rawFqdn'")
    }

    for (extra in positional.drop(1)) {
        val mapped = DigRecordType.parseOrNull(extra)
            ?: return DigCommandParseResult.Error("Unexpected argument '$extra' in dig command")
        explicitTypes.add(mapped)
    }

    if (server != null && flagDnsSpec != null) {
        val atSpec = DnsServerSpec.parse(server, DnsServerSource.COMMAND_FLAG)
        if (atSpec == null || !atSpec.sameEndpointAs(flagDnsSpec)) {
            return DigCommandParseResult.Error(
                "Conflicting DNS servers in dig command: @$server and --dns-server ${flagDnsSpec.displayString}"
            )
        }
    }

    val finalTypes = if (explicitTypes.isEmpty()) {
        DigRecordType.DEFAULT_SELECTION
    } else {
        DigRecordType.canonicalOrder(explicitTypes)
    }
    val effectiveServer = server ?: flagDnsSpec?.displayString ?: "8.8.8.8"
    return DigCommandParseResult.Success(
        server = effectiveServer,
        fqdn = fqdn,
        recordTypes = finalTypes,
        hasExplicitServer = server != null || flagDnsSpec != null,
        dnsServerSpec = flagDnsSpec,
    )
}

/**
 * Parses `dig [@server] [-t N] <fqdn>` or `dig <fqdn> [@server] [-t N]`
 * returning `(server, fqdn)` (preserved for legacy compatibility).
 */
internal fun parseDigCommand(cmd: String): Pair<String, String> {
    val parts = cmd.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (parts.isEmpty()) return "8.8.8.8" to ""

    val args = mutableListOf<String>()
    var i = 1
    while (i < parts.size) {
        if (parts[i] == "-t" && i + 1 < parts.size) {
            i += 2
        } else {
            args.add(parts[i])
            i++
        }
    }

    val serverIdx = args.indexOfFirst { it.startsWith("@") }
    return if (serverIdx >= 0 && (serverIdx > 0 || serverIdx + 1 < args.size)) {
        val serverHost = args[serverIdx].substring(1)
        val fqdn = if (serverIdx == 0) args[serverIdx + 1] else args[serverIdx - 1]
        serverHost to fqdn
    } else {
        "8.8.8.8" to (args.lastOrNull() ?: parts.last())
    }
}

/**
 * Parses `ntp [--ipv4|--ipv6] [-p port] [-t timeout] [server]` in any flag order.
 * Fails fast on missing/invalid `-p` / `--port` values.
 */
internal fun parseNtpCommand(cmd: String): NtpCommandParseResult {
    val rawParts = cmd.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    val dnsParsed = when (val d = extractDnsServerFlag(rawParts)) {
        is DnsServerFlagParseResult.Success -> d
        is DnsServerFlagParseResult.Error ->
            return NtpCommandParseResult.Error(d.message, isIpv6 = false)
    }
    val (addressFamily, parts) = extractAddressFamilyFlags(dnsParsed.cleanParts)
    if (addressFamily == null) {
        return NtpCommandParseResult.Error(BulkActionsRepository.ERROR_CONFLICTING_IP_FAMILY, isIpv6 = false)
    }
    val hasIpv6 = addressFamily == DnsAddressFamily.IPV6_ONLY
    val hasIpv4 = addressFamily == DnsAddressFamily.IPV4_ONLY

    var port = 123
    var server: String? = null
    var i = 1
    while (i < parts.size) {
        val tok = parts[i]
        when {
            tok == "-p" || tok == "--port" -> {
                val rawPort = parts.getOrNull(++i)
                    ?: return NtpCommandParseResult.Error("Missing argument for $tok", hasIpv6, hasIpv4)
                val parsedPort = rawPort.toIntOrNull()?.takeIf { it in 1..65535 }
                    ?: return NtpCommandParseResult.Error("Invalid NTP port '$rawPort' (must be 1-65535)", hasIpv6, hasIpv4)
                port = parsedPort
            }
            tok.startsWith("--port=") -> {
                val rawPort = tok.substringAfter('=')
                val parsedPort = rawPort.toIntOrNull()?.takeIf { it in 1..65535 }
                    ?: return NtpCommandParseResult.Error("Invalid NTP port '$rawPort' (must be 1-65535)", hasIpv6, hasIpv4)
                port = parsedPort
            }
            tok == "-t" -> {
                if (i + 1 < parts.size) {
                    i++
                } else {
                    return NtpCommandParseResult.Error("Missing argument for -t", hasIpv6, hasIpv4)
                }
            }
            tok == "--" -> {
                val rest = parts.subList(i + 1, parts.size)
                if (rest.isEmpty()) {
                    return NtpCommandParseResult.Error("Missing server host after '--'", hasIpv6, hasIpv4)
                }
                if (server != null || rest.size > 1) {
                    return NtpCommandParseResult.Error("Unexpected extra argument: ${rest.last()}", hasIpv6, hasIpv4)
                }
                server = rest[0]
                break
            }
            tok.startsWith("-") -> {
                return NtpCommandParseResult.Error("Unsupported ntp flag: $tok", hasIpv6, hasIpv4)
            }
            else -> {
                if (server == null) {
                    server = tok
                } else {
                    return NtpCommandParseResult.Error("Unexpected extra argument: $tok", hasIpv6, hasIpv4)
                }
            }
        }
        i++
    }

    val validatedServer = HostValidator.validateTargetHost(server ?: "pool.ntp.org").getOrElse { err ->
        return NtpCommandParseResult.Error(err.message ?: "Invalid NTP server", hasIpv6, hasIpv4)
    }

    return NtpCommandParseResult.Success(
        server = validatedServer,
        port = port,
        isIpv6 = hasIpv6,
        isForcedIpv4 = hasIpv4,
        dnsServerSpec = dnsParsed.spec,
    )
}

/**
 * Parses `tracert [-m maxHops] [-t timeout] [--ipv4|--ipv6] [--dns-server ip[:port]] <host>`.
 *
 * Precedence for `maxHops`:
 * 1. Explicit `-m` / `--max-hops` (`1..255`, fail-fast on invalid/missing value).
 * 2. Legacy `-t N` when `-m` is omitted (`1..255` clamped or default `30` if invalid).
 * 3. Default `30` hops (never falls back to coroutine `timeoutMs`).
 */
internal fun parseTracertCommand(cmd: String): TracertCommandParseResult {
    val rawParts = cmd.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    val dnsParsed = when (val d = extractDnsServerFlag(rawParts)) {
        is DnsServerFlagParseResult.Success -> d
        is DnsServerFlagParseResult.Error ->
            return TracertCommandParseResult.Error(d.message, isIpv6 = false)
    }
    val (addressFamily, parts) = extractAddressFamilyFlags(dnsParsed.cleanParts)
    if (addressFamily == null) {
        return TracertCommandParseResult.Error(BulkActionsRepository.ERROR_CONFLICTING_IP_FAMILY, isIpv6 = false)
    }
    val hasIpv6 = addressFamily == DnsAddressFamily.IPV6_ONLY
    val hasIpv4 = addressFamily == DnsAddressFamily.IPV4_ONLY

    var explicitMaxHops: Int? = null
    var legacyTHops: Int? = null
    var host: String? = null
    var legacyNumericFlag: String? = null
    val legacyNumericHopRegex = Regex("^-[0-9]+$")
    var i = 1
    while (i < parts.size) {
        val tok = parts[i]
        when {
            tok == "--" -> {
                val afterDashDash = parts.getOrNull(++i)
                    ?: return TracertCommandParseResult.Error(
                        "Usage: tracert [-m maxHops] [-t timeout] [--ipv4|--ipv6] <host>",
                        hasIpv6,
                        hasIpv4,
                    )
                if (host == null) {
                    host = afterDashDash
                }
                break
            }
            tok == "-m" || tok == "--max-hops" -> {
                val rawHops = parts.getOrNull(++i)
                    ?: return TracertCommandParseResult.Error("Missing argument for $tok", hasIpv6, hasIpv4)
                val parsedHops = rawHops.toIntOrNull()?.takeIf { it in 1..255 }
                    ?: return TracertCommandParseResult.Error("Invalid max hops '$rawHops' (must be 1-255)", hasIpv6, hasIpv4)
                explicitMaxHops = parsedHops
            }
            tok.startsWith("--max-hops=") -> {
                val rawHops = tok.substringAfter('=')
                val parsedHops = rawHops.toIntOrNull()?.takeIf { it in 1..255 }
                    ?: return TracertCommandParseResult.Error("Invalid max hops '$rawHops' (must be 1-255)", hasIpv6, hasIpv4)
                explicitMaxHops = parsedHops
            }
            tok == "-t" -> {
                val rawT = parts.getOrNull(i + 1)
                if (rawT != null) {
                    if (legacyTHops == null) {
                        legacyTHops = rawT.toIntOrNull()?.takeIf { it > 0 }?.coerceAtMost(255)
                    }
                    i++
                }
            }
            tok.startsWith("-") -> {
                if (legacyNumericHopRegex.matches(tok)) {
                    // Preserve compatibility with legacy flags such as "-5" in bundled sample files
                    // when a valid non-flag host is also supplied.
                    if (legacyNumericFlag == null) legacyNumericFlag = tok
                } else {
                    return TracertCommandParseResult.Error(
                        HostValidator.diagnosticMessage(tok, HostValidationFailureReason.LEADING_HYPHEN),
                        hasIpv6,
                        hasIpv4,
                    )
                }
            }
            else -> {
                if (host == null) {
                    host = tok
                }
            }
        }
        i++
    }

    if (host == null && legacyNumericFlag != null) {
        return TracertCommandParseResult.Error(
            HostValidator.diagnosticMessage(legacyNumericFlag, HostValidationFailureReason.LEADING_HYPHEN),
            hasIpv6,
            hasIpv4,
        )
    }

    val rawHost = host
        ?: return TracertCommandParseResult.Error(
            "Usage: tracert [-m maxHops] [-t timeout] [--ipv4|--ipv6] <host>",
            hasIpv6,
            hasIpv4,
        )

    val resolvedHost = HostValidator.validateTargetHost(rawHost).getOrElse { err ->
        return TracertCommandParseResult.Error(
            err.message ?: "Invalid host '$rawHost'",
            hasIpv6,
            hasIpv4,
        )
    }

    val maxHops = explicitMaxHops ?: legacyTHops ?: 30
    return TracertCommandParseResult.Success(
        host = resolvedHost,
        maxHops = maxHops,
        isIpv6 = hasIpv6,
        isForcedIpv4 = hasIpv4,
        dnsServerSpec = dnsParsed.spec,
    )
}

/** Strips surrounding matching single/double quotes or unclosed leading quote. */
fun stripCommentQuotes(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    if (trimmed.length >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
        return trimmed.substring(1, trimmed.length - 1).trim()
    }
    if (trimmed.length >= 2 && trimmed.startsWith("'") && trimmed.endsWith("'")) {
        return trimmed.substring(1, trimmed.length - 1).trim()
    }
    if (trimmed.startsWith("\"") || trimmed.startsWith("'")) {
        var unquoted = trimmed.substring(1).trim()
        if (unquoted.endsWith("\"") || unquoted.endsWith("'")) {
            unquoted = unquoted.substring(0, unquoted.length - 1).trim()
        }
        return unquoted
    }
    return trimmed
}
