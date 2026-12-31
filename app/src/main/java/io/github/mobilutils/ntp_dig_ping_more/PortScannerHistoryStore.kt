package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.mobilutils.ntp_dig_ping_more.history.JsonHistoryStore
import kotlinx.coroutines.flow.Flow
import org.json.JSONObject

/** Top-level DataStore instance for port scanner history – one per app process. */
private val Context.portScannerHistoryDataStore: DataStore<Preferences>
    by preferencesDataStore(name = "port_scanner_history")

enum class PortScannerProtocol { TCP, UDP }

data class PortScannerHistoryEntry(
    val timestamp: String,
    val host: String,
    val portsSpec: String,
    val protocol: PortScannerProtocol,
    val openPortsCount: Int = 0,
    val isIpv6: Boolean = false,
    val forceIpv4: Boolean = false,
    val filteredPortsCount: Int = 0,
    val closedPortsCount: Int = 0,
    val durationMs: Long = 0L,
)

class PortScannerHistoryStore(private val context: Context) {

    private val delegate = JsonHistoryStore(
        dataStore = context.portScannerHistoryDataStore,
        key = KEY,
        maxEntries = MAX_ENTRIES,
        toJson = Companion::toJson,
        fromJson = Companion::fromJson,
        legacyLineParser = Companion::parseLegacyLine,
    )

    companion object {
        internal const val MAX_ENTRIES = 5
        private val KEY = stringPreferencesKey("port_scanner_history")
        private const val FIELD_SEP = "|"
        private const val IPV6_PREFIX = "ipv6="
        private const val IPV4_PREFIX = "ipv4="

        internal fun toJson(entry: PortScannerHistoryEntry): JSONObject =
            JSONObject().apply {
                put("timestamp", entry.timestamp)
                put("host", entry.host)
                put("portsSpec", entry.portsSpec)
                put("protocol", entry.protocol.name)
                put("openPortsCount", entry.openPortsCount)
                put("isIpv6", entry.isIpv6)
                put("forceIpv4", entry.forceIpv4)
                put("filteredPortsCount", entry.filteredPortsCount)
                put("closedPortsCount", entry.closedPortsCount)
                put("durationMs", entry.durationMs)
            }

        internal fun fromJson(obj: JSONObject): PortScannerHistoryEntry? {
            val protocol = when (obj.optString("protocol", "")) {
                "UDP" -> PortScannerProtocol.UDP
                "TCP" -> PortScannerProtocol.TCP
                else -> return null
            }
            return PortScannerHistoryEntry(
                timestamp = obj.optString("timestamp", ""),
                host = obj.optString("host", ""),
                portsSpec = obj.optString("portsSpec", ""),
                protocol = protocol,
                openPortsCount = obj.optInt("openPortsCount", 0),
                isIpv6 = obj.optBoolean("isIpv6", false),
                forceIpv4 = obj.optBoolean("forceIpv4", false),
                filteredPortsCount = obj.optInt("filteredPortsCount", 0),
                closedPortsCount = obj.optInt("closedPortsCount", 0),
                durationMs = obj.optLong("durationMs", 0L),
            )
        }

        internal fun parseLegacyLine(line: String): PortScannerHistoryEntry? {
            val parts = line.split(FIELD_SEP)
            val isLegacy = parts.size >= 5 &&
                (parts[4] == "TCP" || parts[4] == "UDP") &&
                parts[3] != "TCP" &&
                parts[3] != "UDP"
            return when {
                isLegacy -> {
                    val start = parts[2].trim()
                    val end = parts[3].trim()
                    val portsSpec = if (start == end) start else "$start-$end"
                    val protocol = if (parts[4] == "UDP") PortScannerProtocol.UDP else PortScannerProtocol.TCP
                    val openPortsCount = parts.getOrNull(5)?.toIntOrNull() ?: 0
                    val isIpv6Field = parts.getOrNull(6)
                    val isIpv6 = if (isIpv6Field != null && isIpv6Field.startsWith(IPV6_PREFIX)) {
                        isIpv6Field.removePrefix(IPV6_PREFIX).toBooleanStrictOrNull() ?: false
                    } else {
                        false
                    }
                    PortScannerHistoryEntry(
                        timestamp = parts[0],
                        host = parts[1],
                        portsSpec = portsSpec,
                        protocol = protocol,
                        openPortsCount = openPortsCount,
                        isIpv6 = isIpv6,
                    )
                }
                parts.size >= 4 && (parts[3] == "TCP" || parts[3] == "UDP") -> {
                    val protocol = if (parts[3] == "UDP") PortScannerProtocol.UDP else PortScannerProtocol.TCP
                    val openPortsCount = parts.getOrNull(4)?.toIntOrNull() ?: 0
                    val isIpv6Field = parts.getOrNull(5)
                    val isIpv6 = if (isIpv6Field != null && isIpv6Field.startsWith(IPV6_PREFIX)) {
                        isIpv6Field.removePrefix(IPV6_PREFIX).toBooleanStrictOrNull() ?: false
                    } else {
                        false
                    }
                    val forceIpv4Field = parts.getOrNull(6)
                    val forceIpv4 = if (forceIpv4Field != null && forceIpv4Field.startsWith(IPV4_PREFIX)) {
                        forceIpv4Field.removePrefix(IPV4_PREFIX).toBooleanStrictOrNull() ?: false
                    } else {
                        false
                    }
                    PortScannerHistoryEntry(
                        timestamp = parts[0],
                        host = parts[1],
                        portsSpec = parts[2].trim(),
                        protocol = protocol,
                        openPortsCount = openPortsCount,
                        isIpv6 = isIpv6,
                        forceIpv4 = forceIpv4,
                    )
                }
                else -> null
            }
        }

        internal fun serialise(history: List<PortScannerHistoryEntry>): String =
            JsonHistoryStore.encodeJsonList(history, MAX_ENTRIES, ::toJson)

        internal fun deserialise(raw: String): List<PortScannerHistoryEntry> =
            JsonHistoryStore.decodeRawEntries(raw, MAX_ENTRIES, ::fromJson, ::parseLegacyLine)
    }

    val historyFlow: Flow<List<PortScannerHistoryEntry>> = delegate.historyFlow

    suspend fun save(history: List<PortScannerHistoryEntry>) = delegate.save(history)

    suspend fun clear() = delegate.clear()
}
