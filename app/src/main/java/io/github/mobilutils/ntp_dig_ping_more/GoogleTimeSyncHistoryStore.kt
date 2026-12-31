package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.mobilutils.ntp_dig_ping_more.history.JsonHistoryStore
import kotlinx.coroutines.flow.Flow
import org.json.JSONObject

/** Top-level DataStore instance for Google Time Sync history – one per app process. */
private val Context.googleTimeSyncHistoryDataStore: DataStore<Preferences>
    by preferencesDataStore(name = "google_time_sync_history")

/**
 * A single entry in the Google Time Sync history list.
 *
 * @param timestamp  Formatted as `"yyyy/MM/dd HH:mm:ss"`.
 * @param url        The full URL that was queried (e.g. `http://clients2.google.com/time/1/current`).
 * @param offsetMs   Clock offset in ms at the time of the sync (may be negative).
 * @param rttMs      Round-trip time in ms.
 * @param success    Whether the sync completed without error.
 */
data class GoogleTimeSyncHistoryEntry(
    val timestamp: String,
    val url: String,
    val offsetMs: Long,
    val rttMs: Long,
    val success: Boolean,
    val isProxyfied: Boolean = false,
    val isIpv6: Boolean = false,
    val forceIpv4: Boolean = false,
)

/**
 * Persists the Google Time Sync query history (up to [MAX_ENTRIES] entries)
 * in Preferences DataStore as JSON.
 *
 * Legacy pipe-delimited entries (`timestamp|url|offsetMs|rttMs[|success|isProxyfied|isIpv6|forceIpv4]`)
 * are read seamlessly and rewritten as JSON on the next [save].
 */
class GoogleTimeSyncHistoryStore internal constructor(
    dataStore: DataStore<Preferences>,
) {
    constructor(context: Context) : this(context.googleTimeSyncHistoryDataStore)

    private val delegate = JsonHistoryStore(
        dataStore = dataStore,
        key = KEY,
        maxEntries = MAX_ENTRIES,
        toJson = Companion::toJson,
        fromJson = Companion::fromJson,
        legacyLineParser = Companion::parseLegacyLine,
    )

    companion object {
        internal const val MAX_ENTRIES = 5
        private val KEY = stringPreferencesKey("google_time_sync_history")
        private const val FIELD_SEP = "|"

        internal fun toJson(entry: GoogleTimeSyncHistoryEntry): JSONObject =
            JSONObject().apply {
                put("timestamp", entry.timestamp)
                put("url", entry.url)
                put("offsetMs", entry.offsetMs)
                put("rttMs", entry.rttMs)
                put("success", entry.success)
                put("isProxyfied", entry.isProxyfied)
                put("isIpv6", entry.isIpv6)
                put("forceIpv4", entry.forceIpv4)
            }

        internal fun fromJson(obj: JSONObject): GoogleTimeSyncHistoryEntry? {
            if (!obj.has("offsetMs") || !obj.has("rttMs")) return null
            val offsetMs = runCatching { obj.getLong("offsetMs") }.getOrNull() ?: return null
            val rttMs = runCatching { obj.getLong("rttMs") }.getOrNull() ?: return null
            return GoogleTimeSyncHistoryEntry(
                timestamp = obj.optString("timestamp", ""),
                url = obj.optString("url", ""),
                offsetMs = offsetMs,
                rttMs = rttMs,
                success = obj.optBoolean("success", false),
                isProxyfied = obj.optBoolean("isProxyfied", false),
                isIpv6 = obj.optBoolean("isIpv6", false),
                forceIpv4 = obj.optBoolean("forceIpv4", false),
            )
        }

        internal fun parseLegacyLine(line: String): GoogleTimeSyncHistoryEntry? {
            val parts = line.split(FIELD_SEP)
            if (parts.size < 4) return null
            val offsetMs = parts.getOrNull(2)?.toLongOrNull() ?: return null
            val rttMs = parts.getOrNull(3)?.toLongOrNull() ?: return null
            val success = parts.getOrNull(4)?.toBooleanStrictOrNull() ?: false
            val isProxyfied = parts.getOrNull(5)?.toBooleanStrictOrNull() ?: false
            val isIpv6 = parts.getOrNull(6)?.toBooleanStrictOrNull() ?: false
            val forceIpv4 = parts.getOrNull(7)?.toBooleanStrictOrNull() ?: false
            return GoogleTimeSyncHistoryEntry(
                timestamp = parts[0],
                url = parts[1],
                offsetMs = offsetMs,
                rttMs = rttMs,
                success = success,
                isProxyfied = isProxyfied,
                isIpv6 = isIpv6,
                forceIpv4 = forceIpv4,
            )
        }
    }

    /** Emits the current history list (newest-first) whenever it changes on disk. */
    val historyFlow: Flow<List<GoogleTimeSyncHistoryEntry>> = delegate.historyFlow

    /** Persists [history] to disk, replacing whatever was there before. */
    suspend fun save(history: List<GoogleTimeSyncHistoryEntry>) = delegate.save(history)

    /** Clears all persisted history entries. */
    suspend fun clear() = delegate.clear()
}
