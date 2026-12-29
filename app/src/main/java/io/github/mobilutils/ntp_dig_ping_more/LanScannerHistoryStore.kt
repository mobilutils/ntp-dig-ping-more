package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.mobilutils.ntp_dig_ping_more.history.JsonHistoryStore
import kotlinx.coroutines.flow.Flow
import org.json.JSONObject

private val Context.lanScannerDataStore: DataStore<Preferences> by preferencesDataStore(name = "lan_scanner_history")

data class LanScannerHistoryEntry(
    val timestamp: String,
    val type: String,               // "Quick Scan" or "Full Scan"
    val subnet: String,             // e.g. "192.168.1.0/24"
    val activeHostsCount: Int
)

class LanScannerHistoryStore(private val context: Context) {

    private val delegate = JsonHistoryStore(
        dataStore = context.lanScannerDataStore,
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
            }

        internal fun fromJson(obj: JSONObject): LanScannerHistoryEntry? =
            runCatching {
                LanScannerHistoryEntry(
                    timestamp = obj.getString("timestamp"),
                    type = obj.getString("type"),
                    subnet = obj.getString("subnet"),
                    activeHostsCount = obj.getInt("activeHostsCount"),
                )
            }.getOrNull()
    }

    val historyFlow: Flow<List<LanScannerHistoryEntry>> = delegate.historyFlow

    suspend fun save(history: List<LanScannerHistoryEntry>) = delegate.save(history)

    suspend fun clear() = delegate.clear()
}
