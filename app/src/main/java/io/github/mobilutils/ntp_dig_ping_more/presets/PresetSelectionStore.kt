package io.github.mobilutils.ntp_dig_ping_more.presets

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

private val Context.presetSelectionsDataStore: DataStore<Preferences>
    by preferencesDataStore(name = "preset_selections")

data class PresetSelectionData(
    val selections: Map<PresetFeature, PresetRef> = emptyMap(),
    val pinned: Set<PresetRef> = emptySet(),
    val recentOrder: List<PresetRef> = emptyList(),
    val activeEnvironment: PresetRef? = null,
)

/**
 * Preferences DataStore persistence for per-feature selected preset, user-pinned presets,
 * and most-recently-selected ordering.
 */
class PresetSelectionStore(
    private val dataStore: DataStore<Preferences>,
) {
    constructor(context: Context) : this(context.applicationContext.presetSelectionsDataStore)

    suspend fun read(): PresetSelectionData {
        val prefs = dataStore.data.first()
        return PresetSelectionData(
            selections = parseSelections(prefs[KEY_SELECTIONS]),
            pinned = parseRefs(prefs[KEY_PINNED]).toSet(),
            recentOrder = parseRefs(prefs[KEY_RECENT_ORDER]),
            activeEnvironment = PresetRef.fromStorageKey(prefs[KEY_ACTIVE_ENVIRONMENT] ?: ""),
        )
    }

    suspend fun write(data: PresetSelectionData) {
        dataStore.edit { prefs ->
            prefs[KEY_SELECTIONS] = serializeSelections(data.selections)
            prefs[KEY_PINNED] = serializeRefs(data.pinned)
            prefs[KEY_RECENT_ORDER] = serializeRefs(data.recentOrder.take(MAX_RECENT_ENTRIES))
            val envKey = data.activeEnvironment?.toStorageKey()
            if (envKey != null) {
                prefs[KEY_ACTIVE_ENVIRONMENT] = envKey
            } else {
                prefs.remove(KEY_ACTIVE_ENVIRONMENT)
            }
        }
    }

    companion object {
        private const val MAX_RECENT_ENTRIES = 50
        private val KEY_SELECTIONS = stringPreferencesKey("selections_json")
        private val KEY_PINNED = stringPreferencesKey("pinned_json")
        private val KEY_RECENT_ORDER = stringPreferencesKey("recent_order_json")
        private val KEY_ACTIVE_ENVIRONMENT = stringPreferencesKey("active_environment_ref")

        private fun serializeSelections(selections: Map<PresetFeature, PresetRef>): String =
            JSONObject().apply {
                selections.forEach { (feature, ref) ->
                    put(feature.name, ref.toStorageKey())
                }
            }.toString()

        private fun parseSelections(raw: String?): Map<PresetFeature, PresetRef> {
            if (raw.isNullOrBlank()) return emptyMap()
            return runCatching {
                val obj = JSONObject(raw)
                val out = mutableMapOf<PresetFeature, PresetRef>()
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val feature = runCatching { PresetFeature.valueOf(key) }.getOrNull() ?: continue
                    val ref = PresetRef.fromStorageKey(obj.optString(key, "")) ?: continue
                    out[feature] = ref
                }
                out.toMap()
            }.getOrDefault(emptyMap())
        }

        private fun serializeRefs(refs: Iterable<PresetRef>): String =
            JSONArray().apply {
                refs.forEach { put(it.toStorageKey()) }
            }.toString()

        private fun parseRefs(raw: String?): List<PresetRef> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                buildList {
                    for (i in 0 until arr.length()) {
                        PresetRef.fromStorageKey(arr.optString(i, ""))?.let { add(it) }
                    }
                }
            }.getOrDefault(emptyList())
        }
    }
}
