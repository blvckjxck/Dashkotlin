package com.dashkotlin.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "pc_profiles")

/**
 * Репозиторий для хранения профилей ПК.
 * Хранит данные в DataStore Preferences.
 */
class PcRepository(private val context: Context) {

    private val gson = Gson()

    // ─── Keys ──────────────────────────────────────────────────────────

    companion object {
        private val KEY_PROFILE_LIST = stringPreferencesKey("profile_list")
        private val KEY_ACTIVE_PROFILE_ID = stringPreferencesKey("active_profile_id")
        private val KEY_COLOR_INDEX = intPreferencesKey("color_index")
    }

    // ─── Public API ────────────────────────────────────────────────────

    @Suppress("UNCHECKED_CAST")
    fun getProfiles(): Flow<List<PcProfile>> = context.dataStore.data.map { prefs ->
        val raw = prefs[KEY_PROFILE_LIST] ?: "[]"
        try {
            val type = object : TypeToken<List<Map<String, Any>>>() {}.type
            val list: List<Map<String, Any>> = gson.fromJson(raw, type)
            list.mapNotNull { obj ->
                PcProfile(
                    id = (obj["id"] as? String)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null,
                    name = obj["name"] as? String ?: "",
                    ip = obj["ip"] as? String ?: "",
                    macAddress = obj["macAddress"] as? String ?: "",
                    icon = try {
                        PcIcon.valueOf(obj["icon"] as? String ?: "COMPUTER")
                    } catch (_: IllegalArgumentException) {
                        PcIcon.COMPUTER
                    },
                    accentColor = (obj["accentColor"] as? Number)?.toLong() ?: 0xFF2196F3L,
                    createdAt = (obj["createdAt"] as? Number)?.toLong() ?: 0L,
                    lastConnectedAt = (obj["lastConnectedAt"] as? Number)?.toLong() ?: 0L
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun getActiveProfileId(): Flow<String?> = context.dataStore.data
        .map { it[KEY_ACTIVE_PROFILE_ID] }

    suspend fun saveProfiles(profiles: List<PcProfile>) {
        context.dataStore.edit { prefs ->
            prefs[KEY_PROFILE_LIST] = gson.toJson(profiles)
        }
    }

    suspend fun addProfile(profile: PcProfile) {
        val current = getProfiles().first()
        saveProfiles(current + profile)
        setActiveProfileId(profile.id)
    }

    suspend fun updateProfile(profile: PcProfile) {
        val current = getProfiles().first()
        saveProfiles(current.map { if (it.id == profile.id) profile else it })
    }

    suspend fun removeProfile(id: String) {
        val current = getProfiles().first()
        val remaining = current.filter { it.id != id }
        saveProfiles(remaining)
        val active = getActiveProfileId().first()
        if (active == id) {
            setActiveProfileId(remaining.firstOrNull()?.id)
        }
    }

    suspend fun setActiveProfileId(id: String?) {
        context.dataStore.edit { prefs ->
            if (id == null) {
                prefs.remove(KEY_ACTIVE_PROFILE_ID)
            } else {
                prefs[KEY_ACTIVE_PROFILE_ID] = id
            }
        }
    }

    suspend fun updateLastConnected(id: String) {
        val current = getProfiles().first()
        val updated = current.map {
            if (it.id == id) it.copy(lastConnectedAt = System.currentTimeMillis()) else it
        }
        saveProfiles(updated)
    }

    /** Получить следующий цвет для нового профиля. */
    suspend fun nextColor(): Long {
        val index = context.dataStore.data.map { it[KEY_COLOR_INDEX] ?: 0 }.first()
        val color = PcIcon.avoidColors[(index % PcIcon.avoidColors.size).toInt()]
        context.dataStore.edit { prefs ->
            prefs[KEY_COLOR_INDEX] = (index + 1) % PcIcon.avoidColors.size
        }
        return color
    }

    /** Миграция старого IP/MAC из SharedPreferences, если профили ещё не были созданы. */
    suspend fun checkAndMigrateLegacy(legacyIp: String?, legacyMac: String?) {
        val current = getProfiles().first()
        if (current.isEmpty() && !legacyIp.isNullOrBlank()) {
            val defaultProfile = PcProfile(
                name = "Основной ПК",
                ip = legacyIp.trim(),
                macAddress = legacyMac?.trim() ?: "AA:BB:CC:DD:EE:FF",
                icon = PcIcon.COMPUTER,
                accentColor = 0xFF2196F3L
            )
            saveProfiles(listOf(defaultProfile))
            setActiveProfileId(defaultProfile.id)
        }
    }
}
