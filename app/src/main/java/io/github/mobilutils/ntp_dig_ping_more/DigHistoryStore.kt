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

/** Top-level DataStore instance for dig history – one per app process. */
private val Context.digHistoryDataStore: DataStore<Preferences>
    by preferencesDataStore(name = "dig_history")

/** Two-state dig result. */
enum class DigStatus { SUCCESS, FAILED }

/** A single entry in the dig history list. */
data class DigHistoryEntry(
    val timestamp: String,   // "yyyy/MM/dd HH:mm:ss"
    val dnsServer: String,
    val fqdn: String,
    val status: DigStatus,
    val recordTypes: List<DigRecordType> = DigRecordType.DEFAULT_SELECTION,
)

/**
 * Persists the dig query history (up to [MAX_ENTRIES] entries) in Preferences DataStore as JSON.
 *
 * Legacy pipe-delimited entries (`timestamp|dnsServer|fqdn|status[|TYPE1,TYPE2]`) are read
 * seamlessly and rewritten as JSON on the next [save].
 */
class DigHistoryStore(private val context: Context) {

    private val delegate = JsonHistoryStore(
        dataStore = context.digHistoryDataStore,
        key = KEY,
        maxEntries = MAX_ENTRIES,
        toJson = Companion::toJson,
        fromJson = Companion::fromJson,
        legacyLineParser = Companion::parseLegacyLine,
    )

    companion object {
        internal const val MAX_ENTRIES = 5
        private val KEY = stringPreferencesKey("dig_history")
        private const val FIELD_SEP = "|"
        private const val TYPES_SEP = ","

        internal fun toJson(entry: DigHistoryEntry): JSONObject =
            JSONObject().apply {
                put("timestamp", entry.timestamp)
                put("dnsServer", entry.dnsServer)
                put("fqdn", entry.fqdn)
                put("status", entry.status.name)
                put(
                    "recordTypes",
                    JSONArray().apply {
                        DigRecordType.canonicalOrder(entry.recordTypes).forEach { put(it.name) }
                    },
                )
            }

        internal fun fromJson(obj: JSONObject): DigHistoryEntry? {
            val status = when (obj.optString("status", "")) {
                "SUCCESS" -> DigStatus.SUCCESS
                else -> DigStatus.FAILED
            }
            val parsedTypes = obj.optJSONArray("recordTypes")?.let { arr ->
                buildList {
                    for (i in 0 until arr.length()) {
                        val name = arr.optString(i, "")
                        DigRecordType.parseOrNull(name)?.let(::add)
                    }
                }
            }
                ?.takeIf { it.isNotEmpty() }
                ?.let { DigRecordType.canonicalOrder(it) }
                ?: DigRecordType.DEFAULT_SELECTION
            return DigHistoryEntry(
                timestamp = obj.optString("timestamp", ""),
                dnsServer = obj.optString("dnsServer", ""),
                fqdn = obj.optString("fqdn", ""),
                status = status,
                recordTypes = parsedTypes,
            )
        }

        internal fun parseLegacyLine(line: String): DigHistoryEntry? {
            val parts = line.split(FIELD_SEP)
            if (parts.size < 3) return null
            val status = when (parts.getOrNull(3)) {
                "SUCCESS" -> DigStatus.SUCCESS
                else -> DigStatus.FAILED
            }
            val parsedTypes = parts.getOrNull(4)
                ?.split(TYPES_SEP)
                ?.mapNotNull { DigRecordType.parseOrNull(it) }
                ?.takeIf { it.isNotEmpty() }
                ?.let { DigRecordType.canonicalOrder(it) }
                ?: DigRecordType.DEFAULT_SELECTION
            return DigHistoryEntry(
                timestamp = parts[0],
                dnsServer = parts[1],
                fqdn = parts[2],
                status = status,
                recordTypes = parsedTypes,
            )
        }
    }

    /** Emits the current history list (newest-first) whenever it changes on disk. */
    val historyFlow: Flow<List<DigHistoryEntry>> = delegate.historyFlow

    /** Persists [history] to disk, replacing whatever was there before. */
    suspend fun save(history: List<DigHistoryEntry>) = delegate.save(history)

    /** Clears all persisted history entries. */
    suspend fun clear() = delegate.clear()
}
