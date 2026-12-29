package io.github.mobilutils.ntp_dig_ping_more.history

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Generic JSON-backed Preferences DataStore history store.
 *
 * Reads JSON arrays natively and optionally falls back to a legacy line-based parser
 * (e.g., older pipe-delimited formats) so existing user history migrates seamlessly
 * to JSON on the next [save] or [record]. Stores holding sensitive data may supply
 * [needsRewriteOnRead] to trigger an immediate in-place rewrite on read.
 */
class JsonHistoryStore<T>(
    private val dataStore: DataStore<Preferences>,
    private val key: Preferences.Key<String>,
    val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val toJson: (T) -> JSONObject,
    private val fromJson: (JSONObject) -> T?,
    private val legacyLineParser: ((String) -> T?)? = null,
    private val needsRewriteOnRead: ((String) -> Boolean)? = null,
) {
    private val rewriteScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.IO) }

    val historyFlow: Flow<List<T>> = dataStore.data.map { prefs ->
        val raw = prefs[key] ?: return@map emptyList()
        val decoded = decodeRaw(raw)
        if (needsRewriteOnRead?.invoke(raw) == true) {
            rewriteScope.launch {
                runCatching {
                    dataStore.edit { mutablePrefs ->
                        val current = mutablePrefs[key]
                        if (current != null && needsRewriteOnRead.invoke(current)) {
                            mutablePrefs[key] = encodeList(decodeRaw(current))
                        }
                    }
                }
            }
        }
        decoded
    }

    suspend fun save(history: List<T>) {
        val encoded = encodeList(history)
        dataStore.edit { prefs -> prefs[key] = encoded }
    }

    suspend fun record(entry: T, isSameEntry: (existing: T, incoming: T) -> Boolean) {
        dataStore.edit { prefs ->
            val current = prefs[key]?.let(::decodeRaw).orEmpty()
            val updated = (listOf(entry) + current.filterNot { isSameEntry(it, entry) }).take(maxEntries)
            prefs[key] = encodeList(updated)
        }
    }

    suspend fun clear() = save(emptyList())

    internal fun encodeList(entries: List<T>): String =
        encodeJsonList(entries, maxEntries, toJson)

    internal fun decodeRaw(raw: String): List<T> =
        decodeRawEntries(raw, maxEntries, fromJson, legacyLineParser)

    companion object {
        const val DEFAULT_MAX_ENTRIES = 5

        internal fun <T> encodeJsonList(
            entries: List<T>,
            maxEntries: Int,
            toJson: (T) -> JSONObject,
        ): String {
            val array = JSONArray()
            entries.take(maxEntries).forEach { array.put(toJson(it)) }
            return array.toString()
        }

        internal fun <T> decodeRawEntries(
            raw: String,
            maxEntries: Int,
            fromJson: (JSONObject) -> T?,
            legacyLineParser: ((String) -> T?)? = null,
        ): List<T> {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return emptyList()
            if (trimmed.startsWith("[")) {
                val parsedJson = runCatching {
                    val array = JSONArray(trimmed)
                    buildList {
                        for (i in 0 until array.length()) {
                            if (size >= maxEntries) break
                            val obj = array.optJSONObject(i) ?: continue
                            fromJson(obj)?.let(::add)
                        }
                    }
                }.getOrNull()
                if (parsedJson != null) return parsedJson
            }
            val fallback = legacyLineParser ?: return emptyList()
            return raw.split("\n")
                .filter { it.isNotBlank() }
                .mapNotNull(fallback)
                .take(maxEntries)
        }
    }
}
