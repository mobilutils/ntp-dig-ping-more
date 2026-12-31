package io.github.mobilutils.ntp_dig_ping_more

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.mobilutils.ntp_dig_ping_more.history.JsonHistoryStore
import kotlinx.coroutines.flow.Flow
import org.json.JSONObject

/** Top-level DataStore instance for traceroute history – one per app process. */
private val Context.tracerouteHistoryDataStore: DataStore<Preferences>
    by preferencesDataStore(name = "traceroute_history")

/** Three-state traceroute result. */
enum class TracerouteStatus { ALL_SUCCESS, PARTIAL, ALL_FAILED }

/** A single entry in the traceroute history list. */
data class TracerouteHistoryEntry(
    val timestamp: String,   // "yyyy/MM/dd HH:mm:ss"
    val host: String,
    val status: TracerouteStatus,
    val isIpv6: Boolean = false,
    val forceIpv4: Boolean = false,
    val maxHops: Int = DEFAULT_MAX_HOPS,
    val hopCount: Int = 0,
    val finalRttMs: Long? = null,
) {
    companion object {
        const val DEFAULT_MAX_HOPS = 30
    }
}

/**
 * Persists the traceroute query history (up to [MAX_ENTRIES] entries) in Preferences DataStore as JSON.
 *
 * Legacy pipe-delimited entries (`timestamp|host|status[|isIpv6|forceIpv4|maxHops]`) are read
 * seamlessly and rewritten as JSON on the next [save].
 */
class TracerouteHistoryStore(private val context: Context) {

    private val delegate = JsonHistoryStore(
        dataStore = context.tracerouteHistoryDataStore,
        key = KEY,
        maxEntries = MAX_ENTRIES,
        toJson = Companion::toJson,
        fromJson = Companion::fromJson,
        legacyLineParser = Companion::parseLegacyLine,
    )

    companion object {
        internal const val MAX_ENTRIES = 5
        private val KEY = stringPreferencesKey("traceroute_history")
        private const val FIELD_SEP = "|"

        private fun parseStatus(raw: String?): TracerouteStatus = when (raw) {
            "ALL_SUCCESS" -> TracerouteStatus.ALL_SUCCESS
            "PARTIAL" -> TracerouteStatus.PARTIAL
            else -> TracerouteStatus.ALL_FAILED
        }

        private fun coerceMaxHops(raw: Int?): Int =
            raw?.takeIf { it in 1..255 } ?: TracerouteHistoryEntry.DEFAULT_MAX_HOPS

        internal fun toJson(entry: TracerouteHistoryEntry): JSONObject =
            JSONObject().apply {
                put("timestamp", entry.timestamp)
                put("host", entry.host)
                put("status", entry.status.name)
                put("isIpv6", entry.isIpv6)
                put("forceIpv4", entry.forceIpv4)
                put("maxHops", coerceMaxHops(entry.maxHops))
                put("hopCount", entry.hopCount)
                if (entry.finalRttMs != null) {
                    put("finalRttMs", entry.finalRttMs)
                }
            }

        internal fun fromJson(obj: JSONObject): TracerouteHistoryEntry? {
            val rawMaxHops = if (obj.has("maxHops")) {
                runCatching { obj.getInt("maxHops") }.getOrNull()
            } else {
                null
            }
            val finalRttMs = if (obj.has("finalRttMs") && !obj.isNull("finalRttMs")) {
                runCatching { obj.getLong("finalRttMs") }.getOrNull()
            } else {
                null
            }
            return TracerouteHistoryEntry(
                timestamp = obj.optString("timestamp", ""),
                host = obj.optString("host", ""),
                status = parseStatus(obj.optString("status", "")),
                isIpv6 = obj.optBoolean("isIpv6", false),
                forceIpv4 = obj.optBoolean("forceIpv4", false),
                maxHops = coerceMaxHops(rawMaxHops),
                hopCount = obj.optInt("hopCount", 0),
                finalRttMs = finalRttMs,
            )
        }

        internal fun parseLegacyLine(line: String): TracerouteHistoryEntry? {
            val parts = line.split(FIELD_SEP)
            if (parts.size < 2) return null
            val status = parseStatus(parts.getOrNull(2))
            val isIpv6 = parts.getOrNull(3)?.toBooleanStrictOrNull() ?: false
            val forceIpv4 = parts.getOrNull(4)?.toBooleanStrictOrNull() ?: false
            val maxHops = coerceMaxHops(parts.getOrNull(5)?.toIntOrNull())
            return TracerouteHistoryEntry(
                timestamp = parts[0],
                host = parts[1],
                status = status,
                isIpv6 = isIpv6,
                forceIpv4 = forceIpv4,
                maxHops = maxHops,
            )
        }
    }

    /** Emits the current history list (newest-first) whenever it changes on disk. */
    val historyFlow: Flow<List<TracerouteHistoryEntry>> = delegate.historyFlow

    /** Persists [history] to disk, replacing whatever was there before. */
    suspend fun save(history: List<TracerouteHistoryEntry>) = delegate.save(history)

    /** Clears all persisted history entries. */
    suspend fun clear() = delegate.clear()
}
