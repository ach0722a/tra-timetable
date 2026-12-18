package dev.railpal.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsStore by preferencesDataStore(name = "settings")

data class AppSettings(
    /** 即使有金鑰也強制使用示範資料。 */
    val forceMock: Boolean = false,
    val minTransfer: Int = 5,
)

class SettingsStore(private val context: Context) {
    private val forceMockKey = booleanPreferencesKey("force_mock")
    private val minTransferKey = intPreferencesKey("min_transfer")
    private val seededKey = booleanPreferencesKey("seeded_defaults")

    val settings: Flow<AppSettings> = context.settingsStore.data.map {
        AppSettings(
            forceMock = it[forceMockKey] ?: false,
            minTransfer = it[minTransferKey] ?: 5,
        )
    }

    suspend fun current(): AppSettings = settings.first()

    suspend fun seeded(): Boolean = context.settingsStore.data.first()[seededKey] ?: false

    suspend fun markSeeded() = context.settingsStore.edit { it[seededKey] = true }

    suspend fun setForceMock(v: Boolean) = context.settingsStore.edit { it[forceMockKey] = v }

    suspend fun setMinTransfer(v: Int) = context.settingsStore.edit { it[minTransferKey] = v.coerceIn(2, 20) }
}
