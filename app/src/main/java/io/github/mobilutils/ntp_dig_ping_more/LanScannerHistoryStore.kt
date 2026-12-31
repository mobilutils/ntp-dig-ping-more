package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.mobilutils.ntp_dig_ping_more.history.JsonHistoryStore
import kotlinx.coroutines.flow.Flow
import org.json.JSONArray
import org.json.JSONObject

private val Context.lanScannerDataStore: DataStore<Preferences> by preferencesDataStore(name = "lan_scanner_history")

data class LanScannerHistoryEntry(
    val timestamp: String,
    val type: String,               // "Quick Scan" or "Full Scan"
    val subnet: String,             // e.g. "192.168.1.0/24"
    val activeHostsCount: Int,
    val devices: List<LanDevice> = emptyList(),
    val probedCount: Int = 0,
    val totalRangeCount: Int = 0,
    val timedOutOrStopped: Boolean = false,
)

/**
 * IP-level delta between a previous full LAN scan snapshot and the current device list.
 */
data class LanScanDelta(
    val newIps: Set<String>,
    val goneIps: Set<String>,
)

/**
 * Pure diff helper comparing a previous LAN scan snapshot against newly discovered devices.
 */
object LanScanDiff {
    fun compare(
        previousFullScan: LanScannerHistoryEntry?,
        currentDevices: List<LanDevice>,
    ): LanScanDelta {
        if (previousFullScan == null) return LanScanDelta(emptySet(), emptySet())
        // Legacy count-only entries carry no device snapshot; do not treat every host as new.
        if (previousFullScan.devices.isEmpty() && previousFullScan.activeHostsCount > 0) {
            return LanScanDelta(emptySet(), emptySet())
        }
        val prevIps = previousFullScan.devices.mapTo(LinkedHashSet()) { it.ip }
        val currIps = currentDevices.mapTo(LinkedHashSet()) { it.ip }
        return LanScanDelta(
            newIps = currIps - prevIps,
            goneIps = prevIps - currIps,
        )
    }
}

class LanScannerHistoryStore internal constructor(
    dataStore: DataStore<Preferences>,
) {
    constructor(context: Context) : this(context.lanScannerDataStore)

    private val delegate = JsonHistoryStore(
        dataStore = dataStore,
        key = KEY,
        maxEntries = MAX_ENTRIES,
        toJson = Companion::toJson,
        fromJson = Companion::fromJson,
        legacyLineParser = null,
    )

    companion object {
        internal const val MAX_ENTRIES = 10
        private val KEY = stringPreferencesKey("lan_scanner_history")

        internal fun toJson(entry: LanScannerHistoryEntry): JSONObject =
            JSONObject().apply {
                put("timestamp", entry.timestamp)
                put("type", entry.type)
                put("subnet", entry.subnet)
                put("activeHostsCount", entry.activeHostsCount)
                put("probedCount", entry.probedCount)
                put("totalRangeCount", entry.totalRangeCount)
                put("timedOutOrStopped", entry.timedOutOrStopped)
                if (entry.devices.isNotEmpty()) {
                    val arr = JSONArray()
                    entry.devices.forEach { d ->
                        arr.put(
                            JSONObject().apply {
                                put("ip", d.ip)
                                if (d.mac != null) put("mac", d.mac)
                                if (d.hostname != null) put("hostname", d.hostname)
                                put("isRouter", d.isRouter)
                                if (d.pingMs != null) put("pingMs", d.pingMs)
                            }
                        )
                    }
                    put("devices", arr)
                }
            }

        internal fun fromJson(obj: JSONObject): LanScannerHistoryEntry? =
            runCatching {
                val devicesArray = obj.optJSONArray("devices")
                val devices = if (devicesArray != null) {
                    buildList {
                        for (i in 0 until devicesArray.length()) {
                            val dObj = devicesArray.optJSONObject(i) ?: continue
                            val ip = dObj.optString("ip", "")
                            if (ip.isEmpty()) continue
                            val mac = if (dObj.has("mac") && !dObj.isNull("mac")) {
                                dObj.optString("mac", "").ifEmpty { null }
                            } else {
                                null
                            }
                            val hostname = if (dObj.has("hostname") && !dObj.isNull("hostname")) {
                                dObj.optString("hostname", "").ifEmpty { null }
                            } else {
                                null
                            }
                            val pingMs = if (dObj.has("pingMs") && !dObj.isNull("pingMs")) {
                                runCatching { dObj.getInt("pingMs") }.getOrNull()
                            } else {
                                null
                            }
                            add(
                                LanDevice(
                                    ip = ip,
                                    mac = mac,
                                    hostname = hostname,
                                    isRouter = dObj.optBoolean("isRouter", false),
                                    pingMs = pingMs,
                                )
                            )
                        }
                    }
                } else {
                    emptyList()
                }
                LanScannerHistoryEntry(
                    timestamp = obj.getString("timestamp"),
                    type = obj.getString("type"),
                    subnet = obj.getString("subnet"),
                    activeHostsCount = obj.getInt("activeHostsCount"),
                    devices = devices,
                    probedCount = obj.optInt("probedCount", 0),
                    totalRangeCount = obj.optInt("totalRangeCount", 0),
                    timedOutOrStopped = obj.optBoolean("timedOutOrStopped", false),
                )
            }.getOrNull()

        internal fun serialise(history: List<LanScannerHistoryEntry>): String =
            JsonHistoryStore.encodeJsonList(history, MAX_ENTRIES, ::toJson)

        internal fun deserialise(raw: String): List<LanScannerHistoryEntry> =
            JsonHistoryStore.decodeRawEntries(raw, MAX_ENTRIES, ::fromJson, null)
    }

    val historyFlow: Flow<List<LanScannerHistoryEntry>> = delegate.historyFlow

    suspend fun save(history: List<LanScannerHistoryEntry>) = delegate.save(history)

    suspend fun clear() = delegate.clear()
}
