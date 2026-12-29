package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.mobilutils.ntp_dig_ping_more.history.JsonHistoryStore
import kotlinx.coroutines.flow.Flow
import org.json.JSONObject

/** Top-level DataStore instance for ping history – one per app process. */
private val Context.pingHistoryDataStore: DataStore<Preferences>
    by preferencesDataStore(name = "ping_history")

/** Three-state ping result. */
enum class PingStatus { ALL_SUCCESS, PARTIAL, ALL_FAILED }

/** A single entry in the ping history list. */
data class PingHistoryEntry(
    val timestamp: String,   // "yyyy/MM/dd HH:mm:ss"
    val host: String,
    val status: PingStatus,
    val isIpv6: Boolean = false,
    val forceIpv4: Boolean = false,
)

/**
 * Persists the ping query history (up to [MAX_ENTRIES] entries) in Preferences DataStore as JSON.
 *
 * Legacy pipe-delimited entries (`timestamp|host|status[|isIpv6|forceIpv4]`) are read
 * seamlessly (including `"true"` -> [PingStatus.ALL_SUCCESS]) and rewritten as JSON on the next [save].
 */
class PingHistoryStore(private val context: Context) {

    private val delegate = JsonHistoryStore(
        dataStore = context.pingHistoryDataStore,
        key = KEY,
        maxEntries = MAX_ENTRIES,
        toJson = Companion::toJson,
        fromJson = Companion::fromJson,
        legacyLineParser = Companion::parseLegacyLine,
    )

    companion object {
        internal const val MAX_ENTRIES = 5
        private val KEY = stringPreferencesKey("ping_history")
        private const val FIELD_SEP = "|"

        private fun parseStatus(raw: String?): PingStatus = when (raw) {
            "ALL_SUCCESS", "true" -> PingStatus.ALL_SUCCESS
            "PARTIAL" -> PingStatus.PARTIAL
            else -> PingStatus.ALL_FAILED
        }

        internal fun toJson(entry: PingHistoryEntry): JSONObject =
            JSONObject().apply {
                put("timestamp", entry.timestamp)
                put("host", entry.host)
                put("status", entry.status.name)
                put("isIpv6", entry.isIpv6)
                put("forceIpv4", entry.forceIpv4)
            }

        internal fun fromJson(obj: JSONObject): PingHistoryEntry? =
            PingHistoryEntry(
                timestamp = obj.optString("timestamp", ""),
                host = obj.optString("host", ""),
                status = parseStatus(obj.optString("status", "")),
                isIpv6 = obj.optBoolean("isIpv6", false),
                forceIpv4 = obj.optBoolean("forceIpv4", false),
            )

        internal fun parseLegacyLine(line: String): PingHistoryEntry? {
            val parts = line.split(FIELD_SEP)
            if (parts.size < 2) return null
            val status = parseStatus(parts.getOrNull(2))
            val isIpv6 = parts.getOrNull(3)?.toBooleanStrictOrNull() ?: false
            val forceIpv4 = parts.getOrNull(4)?.toBooleanStrictOrNull() ?: false
            return PingHistoryEntry(
                timestamp = parts[0],
                host = parts[1],
                status = status,
                isIpv6 = isIpv6,
                forceIpv4 = forceIpv4,
            )
        }
    }

    /** Emits the current history list (newest-first) whenever it changes on disk. */
    val historyFlow: Flow<List<PingHistoryEntry>> = delegate.historyFlow

    /** Persists [history] to disk, replacing whatever was there before. */
    suspend fun save(history: List<PingHistoryEntry>) = delegate.save(history)

    /** Clears all persisted history entries. */
    suspend fun clear() = delegate.clear()
}
