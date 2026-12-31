package com.kbrianps.busones.core.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.busonesDataStore by preferencesDataStore(name = "busones_prefs")

data class AppPrefs(
    val favorites: List<String> = emptyList(),
    val pinnedBuses: List<PinnedBus> = emptyList(),
    val dirChoice: Map<String, Int> = emptyMap(),
    val colorSlots: Map<String, Int> = emptyMap(),
    val showRoutes: Boolean = false,
    val showNumbers: Boolean = false,
)

class AppPreferences(private val context: Context) {
    private val keyFavorites = stringPreferencesKey("favorite_lines")
    private val keyPinnedBuses = stringPreferencesKey("pinned_buses")
    private val keyDirections = stringPreferencesKey("line_directions")
    private val keyColors = stringPreferencesKey("line_colors")
    private val keyShowRoutes = booleanPreferencesKey("show_routes")
    private val keyShowNumbers = booleanPreferencesKey("show_numbers")

    val prefs: Flow<AppPrefs> = context.busonesDataStore.data.map { p ->
        AppPrefs(
            favorites = p[keyFavorites]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList(),
            pinnedBuses = p[keyPinnedBuses]?.split(',')?.mapNotNull { raw ->
                val parts = raw.split('|')
                if (parts.size == 2 && parts.all { it.isNotBlank() }) PinnedBus(parts[0], parts[1]) else null
            } ?: emptyList(),
            dirChoice = readIndexes(p[keyDirections]),
            colorSlots = readIndexes(p[keyColors]),
            showRoutes = p[keyShowRoutes] ?: false,
            showNumbers = p[keyShowNumbers] ?: false,
        )
    }

    suspend fun setFavorites(lines: List<String>) {
        context.busonesDataStore.edit { it[keyFavorites] = lines.take(9).joinToString(",") }
    }

    suspend fun setPinnedBuses(buses: List<PinnedBus>) {
        context.busonesDataStore.edit { p ->
            p[keyPinnedBuses] = buses.take(MAX_PINNED_BUSES).joinToString(",") { "${it.line}|${it.id}" }
        }
    }

    suspend fun setDirections(choice: Map<String, Int>) {
        context.busonesDataStore.edit { it[keyDirections] = writeIndexes(choice) }
    }

    suspend fun setColorSlots(slots: Map<String, Int>) {
        context.busonesDataStore.edit { it[keyColors] = writeIndexes(slots) }
    }

    suspend fun setShowRoutes(show: Boolean) {
        context.busonesDataStore.edit { it[keyShowRoutes] = show }
    }

    suspend fun setShowNumbers(show: Boolean) {
        context.busonesDataStore.edit { it[keyShowNumbers] = show }
    }

    private fun writeIndexes(values: Map<String, Int>): String =
        values.entries.joinToString(",") { "${it.key}|${it.value}" }

    private fun readIndexes(raw: String?): Map<String, Int> = raw.orEmpty().split(',').mapNotNull { pair ->
        pair.substringAfter('|', "").toIntOrNull()?.let { pair.substringBefore('|') to it }
    }.toMap()
}
