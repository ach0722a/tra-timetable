package dev.railpal.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsStore by preferencesDataStore(name = "settings")

/** 主題。預設淺色：手機開深色模式也維持淺色，除非使用者在設定裡改。 */
enum class ThemeMode(val label: String) {
    LIGHT("淺色（預設）"), DARK("深色"), SYSTEM("跟隨系統");

    companion object {
        /** 沒設定過或值不認得 → 淺色。 */
        fun parse(name: String?): ThemeMode = entries.firstOrNull { it.name == name } ?: LIGHT
    }
}

data class AppSettings(
    /** 即使有金鑰也強制使用示範資料。 */
    val forceMock: Boolean = false,
    val minTransfer: Int = 5,
    val theme: ThemeMode = ThemeMode.LIGHT,
)

class SettingsStore(private val context: Context) {
    private val forceMockKey = booleanPreferencesKey("force_mock")
    private val minTransferKey = intPreferencesKey("min_transfer")
    private val seededKey = booleanPreferencesKey("seeded_defaults")
    private val themeKey = stringPreferencesKey("theme")
    private val stationsSeededKey = booleanPreferencesKey("seeded_favorite_stations")

    val settings: Flow<AppSettings> = context.settingsStore.data.map {
        AppSettings(
            forceMock = it[forceMockKey] ?: false,
            minTransfer = it[minTransferKey] ?: 5,
            theme = ThemeMode.parse(it[themeKey]),
        )
    }

    suspend fun current(): AppSettings = settings.first()

    suspend fun seeded(): Boolean = context.settingsStore.data.first()[seededKey] ?: false

    suspend fun markSeeded() = context.settingsStore.edit { it[seededKey] = true }

    suspend fun stationsSeeded(): Boolean = context.settingsStore.data.first()[stationsSeededKey] ?: false

    suspend fun markStationsSeeded() = context.settingsStore.edit { it[stationsSeededKey] = true }

    suspend fun setForceMock(v: Boolean) = context.settingsStore.edit { it[forceMockKey] = v }

    suspend fun setTheme(m: ThemeMode) = context.settingsStore.edit { it[themeKey] = m.name }

    suspend fun setMinTransfer(v: Int) = context.settingsStore.edit { it[minTransferKey] = v.coerceIn(2, 20) }
}
