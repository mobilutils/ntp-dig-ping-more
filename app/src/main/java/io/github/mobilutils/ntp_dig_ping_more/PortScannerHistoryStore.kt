package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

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
)

class PortScannerHistoryStore(private val context: Context) {
    companion object {
        private const val MAX_ENTRIES = 5
        private val KEY = stringPreferencesKey("port_scanner_history")
        private const val FIELD_SEP = "|"
        private const val ENTRY_SEP = "\n"
        private const val IPV6_PREFIX = "ipv6="
        private const val IPV4_PREFIX = "ipv4="

        internal fun serialise(history: List<PortScannerHistoryEntry>): String =
            history.take(MAX_ENTRIES).joinToString(ENTRY_SEP) { entry ->
                "${entry.timestamp}$FIELD_SEP${entry.host}$FIELD_SEP${entry.portsSpec}$FIELD_SEP${entry.protocol.name}$FIELD_SEP${entry.openPortsCount}$FIELD_SEP$IPV6_PREFIX${entry.isIpv6}$FIELD_SEP$IPV4_PREFIX${entry.forceIpv4}"
            }

        internal fun deserialise(raw: String): List<PortScannerHistoryEntry> =
            raw.split(ENTRY_SEP)
                .filter { it.isNotBlank() }
                .mapNotNull { line ->
                    val parts = line.split(FIELD_SEP)
                    val isLegacy = parts.size >= 5 &&
                        (parts[4] == "TCP" || parts[4] == "UDP") &&
                        parts[3] != "TCP" &&
                        parts[3] != "UDP"
                    when {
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
                .take(MAX_ENTRIES)
    }

    val historyFlow: Flow<List<PortScannerHistoryEntry>> = context.portScannerHistoryDataStore.data.map { prefs ->
        prefs[KEY]?.let { raw -> deserialise(raw) } ?: emptyList()
    }

    suspend fun save(history: List<PortScannerHistoryEntry>) {
        context.portScannerHistoryDataStore.edit { prefs ->
            prefs[KEY] = serialise(history)
        }
    }
}
