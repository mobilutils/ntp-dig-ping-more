package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.mobilutils.ntp_dig_ping_more.history.JsonHistoryStore
import kotlinx.coroutines.flow.Flow
import org.json.JSONObject

/** Top-level DataStore instance – one per app process. */
private val Context.historyDataStore: DataStore<Preferences>
    by preferencesDataStore(name = "ntp_history")

/**
 * Persists the NTP query history (up to [MAX_ENTRIES] entries) in Preferences DataStore as JSON.
 *
 * Legacy pipe-delimited entries (`timestamp|server|port[|success|isIpv6|forceIpv4]`) are read
 * seamlessly and rewritten as JSON on the next [save].
 */
class NtpHistoryStore(private val context: Context) {

    private val delegate = JsonHistoryStore(
        dataStore = context.historyDataStore,
        key = KEY,
        maxEntries = MAX_ENTRIES,
        toJson = Companion::toJson,
        fromJson = Companion::fromJson,
        legacyLineParser = Companion::parseLegacyLine,
    )

    companion object {
        internal const val MAX_ENTRIES = 5
        private val KEY = stringPreferencesKey("history")
        private const val FIELD_SEP = "|"

        internal fun toJson(entry: NtpHistoryEntry): JSONObject =
            JSONObject().apply {
                put("timestamp", entry.timestamp)
                put("server", entry.server)
                put("port", entry.port)
                put("success", entry.success)
                put("isIpv6", entry.isIpv6)
                put("forceIpv4", entry.forceIpv4)
            }

        internal fun fromJson(obj: JSONObject): NtpHistoryEntry? {
            if (!obj.has("port")) return null
            val port = runCatching { obj.getInt("port") }.getOrNull() ?: return null
            return NtpHistoryEntry(
                timestamp = obj.optString("timestamp", ""),
                server = obj.optString("server", ""),
                port = port,
                success = obj.optBoolean("success", false),
                isIpv6 = obj.optBoolean("isIpv6", false),
                forceIpv4 = obj.optBoolean("forceIpv4", false),
            )
        }

        internal fun parseLegacyLine(line: String): NtpHistoryEntry? {
            val parts = line.split(FIELD_SEP)
            if (parts.size < 3) return null
            val port = parts[2].toIntOrNull() ?: return null
            val success = parts.getOrNull(3)?.toBooleanStrictOrNull() ?: false
            val isIpv6 = parts.getOrNull(4)?.toBooleanStrictOrNull() ?: false
            val forceIpv4 = parts.getOrNull(5)?.toBooleanStrictOrNull() ?: false
            return NtpHistoryEntry(
                timestamp = parts[0],
                server = parts[1],
                port = port,
                success = success,
                isIpv6 = isIpv6,
                forceIpv4 = forceIpv4,
            )
        }
    }

    /** Emits the current history list (newest‑first) whenever it changes on disk. */
    val historyFlow: Flow<List<NtpHistoryEntry>> = delegate.historyFlow

    /** Persists [history] to disk, replacing whatever was there before. */
    suspend fun save(history: List<NtpHistoryEntry>) = delegate.save(history)

    /** Clears all persisted history entries. */
    suspend fun clear() = delegate.clear()
}
