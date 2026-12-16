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
        private val KEY_TAB_CONFIGS = stringPreferencesKey("tab_configs")
        private val KEY_DESK_SETTINGS = stringPreferencesKey("desk_settings")
        private val KEY_UI_LANGUAGE = stringPreferencesKey("ui_language")
        private val KEY_UPDATE_CHECK_INTERVAL = stringPreferencesKey("update_check_interval")
        private val KEY_LAST_UPDATE_CHECK_AT = longPreferencesKey("last_update_check_at")
    }

    // ─── Public API ────────────────────────────────────────────────────

    @Suppress("UNCHECKED_CAST")
    private fun parseProfiles(raw: String): List<PcProfile> {
        return try {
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
                    lastConnectedAt = (obj["lastConnectedAt"] as? Number)?.toLong() ?: 0L,
                    authToken = obj["authToken"] as? String ?: ""
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun getProfiles(): Flow<List<PcProfile>> = context.dataStore.data.map { prefs ->
        parseProfiles(prefs[KEY_PROFILE_LIST] ?: "[]")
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
        // Атомарно внутри edit{}: чтение текущего списка и запись — одна
        // транзакция, параллельные записи не теряются. Пустой входящий токен
        // не затирает сохранённый: токен не редактируется в UI, а снимок
        // профиля в диалоге мог быть сделан до его выдачи.
        context.dataStore.edit { prefs ->
            val current = parseProfiles(prefs[KEY_PROFILE_LIST] ?: "[]")
            val updated = current.map { stored ->
                if (stored.id == profile.id) {
                    if (profile.authToken.isBlank()) {
                        profile.copy(authToken = stored.authToken)
                    } else {
                        profile
                    }
                } else {
                    stored
                }
            }
            prefs[KEY_PROFILE_LIST] = gson.toJson(updated)
        }
    }

    /**
     * Атомарное изменение одного профиля: [transform] применяется к актуальному
     * сохранённому значению внутри транзакции DataStore. В отличие от чтения
     * снимка из StateFlow и последующей перезаписи всего профиля, параллельные
     * записи полей (токен устройства, MAC, lastConnectedAt) не затирают друг
     * друга устаревшими копиями.
     */
    suspend fun updateProfileTransform(id: String, transform: (PcProfile) -> PcProfile) {
        context.dataStore.edit { prefs ->
            val current = parseProfiles(prefs[KEY_PROFILE_LIST] ?: "[]")
            val updated = current.map { if (it.id == id) transform(it) else it }
            prefs[KEY_PROFILE_LIST] = gson.toJson(updated)
        }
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
        updateProfileTransform(id) { it.copy(lastConnectedAt = System.currentTimeMillis()) }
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
                name = AppStrings.forLanguage(getUiLanguage().first()).legacyPcName,
                ip = legacyIp.trim(),
                macAddress = legacyMac?.trim() ?: "",
                icon = PcIcon.COMPUTER,
                accentColor = 0xFF2196F3L
            )
            saveProfiles(listOf(defaultProfile))
            setActiveProfileId(defaultProfile.id)
        }
    }

    // ─── Tab Customization ─────────────────────────────────────────────

    @Suppress("UNCHECKED_CAST")
    fun getTabConfigs(): Flow<List<TabConfig>> = context.dataStore.data.map { prefs ->
        val raw = prefs[KEY_TAB_CONFIGS]
        if (raw.isNullOrBlank()) {
            TabConfig.defaults()
        } else {
            try {
                val type = object : TypeToken<List<Map<String, Any>>>() {}.type
                val list: List<Map<String, Any>> = gson.fromJson(raw, type)
                val parsed = list.mapNotNull { obj ->
                    val idStr = obj["id"] as? String ?: return@mapNotNull null
                    val id = try {
                        AppTabId.valueOf(idStr)
                    } catch (_: IllegalArgumentException) {
                        return@mapNotNull null
                    }
                    val iconStr = obj["icon"] as? String ?: id.defaultIcon.name
                    val icon = try {
                        TabIconOption.valueOf(iconStr)
                    } catch (_: IllegalArgumentException) {
                        id.defaultIcon
                    }
                    TabConfig(
                        id = id,
                        title = (obj["title"] as? String)?.takeIf { it.isNotBlank() } ?: id.defaultTitle,
                        icon = icon,
                        visible = obj["visible"] as? Boolean ?: true
                    )
                }
                TabConfig.normalize(parsed)
            } catch (_: Exception) {
                TabConfig.defaults()
            }
        }
    }

    suspend fun saveTabConfigs(tabs: List<TabConfig>) {
        val normalized = TabConfig.normalize(tabs)
        context.dataStore.edit { prefs ->
            prefs[KEY_TAB_CONFIGS] = gson.toJson(normalized)
        }
    }

    // ─── Desk Mode Settings ────────────────────────────────────────────

    fun getDeskModeSettings(): Flow<DeskModeSettings> = context.dataStore.data.map { prefs ->
        val raw = prefs[KEY_DESK_SETTINGS]
        if (raw.isNullOrBlank()) {
            DeskModeSettings()
        } else {
            try {
                val parsed = gson.fromJson(raw, DeskModeSettings::class.java)
                DeskModeSettings(
                    layoutStyle = parsed?.layoutStyle ?: DeskLayoutStyle.CLASSIC_HUD,
                    oledPureBlack = parsed?.oledPureBlack ?: true,
                    autoEnterOnLandscape = parsed?.autoEnterOnLandscape ?: false,
                    keepScreenOn = parsed?.keepScreenOn ?: true,
                    showSeconds = parsed?.showSeconds ?: true
                )
            } catch (_: Exception) {
                DeskModeSettings()
            }
        }
    }

    suspend fun saveDeskModeSettings(settings: DeskModeSettings) {
        context.dataStore.edit { prefs ->
            prefs[KEY_DESK_SETTINGS] = gson.toJson(settings)
        }
    }

    // ─── Interface Language ──────────────────────────────────────────

    /** Выбранный язык интерфейса; если не сохранён — язык системы (см. AppLanguage). */
    fun getUiLanguage(): Flow<AppLanguage> = context.dataStore.data.map { prefs ->
        AppLanguage.fromCode(prefs[KEY_UI_LANGUAGE])
    }

    suspend fun setUiLanguage(language: AppLanguage) {
        context.dataStore.edit { prefs ->
            prefs[KEY_UI_LANGUAGE] = language.code
        }
    }

    // ─── Автопроверка обновлений ─────────────────────────────────────

    fun getUpdateSettings(): Flow<UpdateSettings> = context.dataStore.data.map { prefs ->
        UpdateSettings(
            interval = UpdateCheckInterval.fromCode(prefs[KEY_UPDATE_CHECK_INTERVAL]),
            lastCheckedAt = prefs[KEY_LAST_UPDATE_CHECK_AT] ?: 0L
        )
    }

    suspend fun setUpdateCheckInterval(interval: UpdateCheckInterval) {
        context.dataStore.edit { prefs ->
            prefs[KEY_UPDATE_CHECK_INTERVAL] = interval.code
        }
    }

    suspend fun saveLastUpdateCheckAt(timestamp: Long) {
        context.dataStore.edit { prefs ->
            prefs[KEY_LAST_UPDATE_CHECK_AT] = timestamp
        }
    }
}
