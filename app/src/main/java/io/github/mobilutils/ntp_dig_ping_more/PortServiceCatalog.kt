package io.github.mobilutils.ntp_dig_ping_more

/**
 * Four-state probe outcome for TCP/UDP port scanning.
 */
enum class PortProbeState {
    OPEN,
    CLOSED,
    FILTERED,
    OPEN_OR_FILTERED,
}

/**
 * Structured per-port probe result with measured duration and optional offline service name.
 */
data class PortProbe(
    val port: Int,
    val state: PortProbeState,
    val durationMs: Long,
    val serviceName: String?,
)

/**
 * Static offline catalog of common TCP/UDP service names, quick-pick port specs,
 * and Bulk-compatible `port-scan` command preview formatting.
 */
object PortServiceCatalog {

    const val TOP_20_TCP =
        "21,22,23,25,53,80,110,135,139,143,443,445,993,995,1723,3306,3389,5900,8080,8443"
    const val WEB_TCP = "80,443,8080,8443"
    const val REMOTE_TCP = "22,23,3389,5900"
    const val MAIL_TCP = "25,110,143,465,587,993,995"
    const val DB_TCP = "1433,3306,5432,6379"
    const val TOP_UDP = "53,67,68,123,161"

    private val COMMON_SERVICES: Map<Int, String> = mapOf(
        21 to "FTP",
        22 to "SSH",
        23 to "Telnet",
        25 to "SMTP",
        53 to "DNS",
        67 to "DHCP",
        68 to "DHCP",
        80 to "HTTP",
        110 to "POP3",
        123 to "NTP",
        135 to "MSRPC",
        139 to "NetBIOS",
        143 to "IMAP",
        161 to "SNMP",
        389 to "LDAP",
        443 to "HTTPS",
        445 to "SMB",
        465 to "Submission",
        587 to "Submission",
        636 to "LDAPS",
        993 to "IMAPS",
        995 to "POP3S",
        1433 to "MSSQL",
        1723 to "PPTP",
        3306 to "MySQL",
        3389 to "RDP",
        5432 to "PostgreSQL",
        5900 to "VNC",
        6379 to "Redis",
        8080 to "HTTP-Alt",
        8443 to "HTTPS-Alt",
        9100 to "JetDirect",
    )

    private val TCP_ONLY_SERVICES: Set<Int> = setOf(21, 22, 23, 25, 110, 143, 465, 587, 993, 995, 1433, 1723, 3306, 5432, 5900, 6379, 9100)
    private val UDP_ONLY_SERVICES: Set<Int> = setOf(67, 68, 123, 161)

    fun serviceName(port: Int, protocol: PortScannerProtocol = PortScannerProtocol.TCP): String? {
        val name = COMMON_SERVICES[port] ?: return null
        return when (protocol) {
            PortScannerProtocol.TCP -> if (port in UDP_ONLY_SERVICES) null else name
            PortScannerProtocol.UDP -> if (port in TCP_ONLY_SERVICES) null else name
        }
    }

    /**
     * Formats a Bulk-compatible `port-scan` pseudo-command preview:
     * `port-scan [--ipv6|--ipv4] [-u] [-p <ports>] [-t <sec>] [--dns-server <dns>] <host>`.
     */
    fun formatPortScanCommand(
        host: String,
        portsSpec: String,
        protocol: PortScannerProtocol = PortScannerProtocol.TCP,
        timeoutSec: Int? = null,
        family: DnsAddressFamily = DnsAddressFamily.SYSTEM,
        customDns: String? = null,
    ): String = buildList {
        add("port-scan")
        when (family) {
            DnsAddressFamily.IPV6_ONLY -> add("--ipv6")
            DnsAddressFamily.IPV4_ONLY -> add("--ipv4")
            DnsAddressFamily.SYSTEM -> Unit
        }
        if (protocol == PortScannerProtocol.UDP) {
            add("-u")
        }
        val cleanPorts = portsSpec.trim()
        if (cleanPorts.isNotEmpty()) {
            add("-p")
            add(cleanPorts)
        }
        if (timeoutSec != null && timeoutSec > 0) {
            add("-t")
            add(timeoutSec.toString())
        }
        val cleanDns = customDns?.trim().orEmpty()
        if (cleanDns.isNotEmpty()) {
            add("--dns-server")
            add(cleanDns)
        }
        val cleanHost = host.trim()
        if (cleanHost.isNotEmpty()) {
            add(cleanHost)
        }
    }.joinToString(" ")
}
