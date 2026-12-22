package dev.railpal.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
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
    /** 上班日 Widget 預設路線（初始為 新竹 → 花壇）。 */
    val workdayOriginId: String = TraRepository.DEFAULT_ORIGIN,
    val workdayOriginName: String = "新竹",
    val workdayDestId: String = TraRepository.DEFAULT_DEST,
    val workdayDestName: String = "花壇",
    /** 使用者是否在設定頁明確指定過上班日預設路線（true 時優先於自動學習）。 */
    val workdayCustomized: Boolean = false,
    /** 是否啟用「自動偵測上車（搭乘中模式）」。預設關閉，開啟後僅在開車前後 15 分鐘靠近車站時短暫使用大約位置。 */
    val autoDetectRiding: Boolean = false,
    /** 是否啟用「顯示行事曆訂票」。預設關閉，僅於本機記憶體解析 `TRA_BOOKING_V1` 已付款訂票與「台鐵付款提醒」事件。 */
    val calendarSyncEnabled: Boolean = false,
    /** 使用者是否曾關閉或拒絕首頁的行事曆引導卡；為 true 時不再重複打擾。 */
    val calendarPromptDismissed: Boolean = false,
    /** 是否自動記錄搭車（只存在手機上）。預設開啟。 */
    val autoRecordTrips: Boolean = true,
) {
    val workdayDefaultRoute: RouteRef
        get() = RouteRef(workdayOriginId, workdayOriginName, workdayDestId, workdayDestName)
}

class SettingsStore(private val context: Context) {
    private val forceMockKey = booleanPreferencesKey("force_mock")
    private val minTransferKey = intPreferencesKey("min_transfer")
    private val seededKey = booleanPreferencesKey("seeded_defaults")
    private val themeKey = stringPreferencesKey("theme")
    private val stationsSeededKey = booleanPreferencesKey("seeded_favorite_stations")
    private val workdayOriginIdKey = stringPreferencesKey("workday_origin_id")
    private val workdayOriginNameKey = stringPreferencesKey("workday_origin_name")
    private val workdayDestIdKey = stringPreferencesKey("workday_dest_id")
    private val workdayDestNameKey = stringPreferencesKey("workday_dest_name")
    private val workdayCustomizedKey = booleanPreferencesKey("workday_customized")
    private val lastWidgetDayKey = stringPreferencesKey("last_widget_day_state")
    private val locationPermissionAskedKey = booleanPreferencesKey("location_permission_asked")
    private val autoDetectRidingKey = booleanPreferencesKey("auto_detect_riding")
    private val bgLocationPromptedKey = booleanPreferencesKey("bg_location_prompted")
    private val calendarSyncEnabledKey = booleanPreferencesKey("calendar_sync_enabled")
    private val calendarPromptDismissedKey = booleanPreferencesKey("calendar_prompt_dismissed")

    private val autoRecordTripsKey = booleanPreferencesKey("auto_record_trips")
    private val tripRecordSinceKey = longPreferencesKey("trip_record_since")

    val settings: Flow<AppSettings> = context.settingsStore.data.map {
        AppSettings(
            forceMock = it[forceMockKey] ?: false,
            minTransfer = it[minTransferKey] ?: 5,
            theme = ThemeMode.parse(it[themeKey]),
            workdayOriginId = it[workdayOriginIdKey] ?: TraRepository.DEFAULT_ORIGIN,
            workdayOriginName = it[workdayOriginNameKey] ?: "新竹",
            workdayDestId = it[workdayDestIdKey] ?: TraRepository.DEFAULT_DEST,
            workdayDestName = it[workdayDestNameKey] ?: "花壇",
            workdayCustomized = it[workdayCustomizedKey] ?: false,
            autoDetectRiding = it[autoDetectRidingKey] ?: false,
            calendarSyncEnabled = it[calendarSyncEnabledKey] ?: false,
            calendarPromptDismissed = it[calendarPromptDismissedKey] ?: false,
            autoRecordTrips = it[autoRecordTripsKey] ?: true,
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

    suspend fun setWorkdayDefault(originId: String, originName: String, destId: String, destName: String, customized: Boolean = true) =
        context.settingsStore.edit {
            it[workdayOriginIdKey] = originId
            it[workdayOriginNameKey] = originName
            it[workdayDestIdKey] = destId
            it[workdayDestNameKey] = destName
            it[workdayCustomizedKey] = customized
        }

    suspend fun lastWidgetDayState(): String? = context.settingsStore.data.first()[lastWidgetDayKey]

    suspend fun setLastWidgetDayState(state: String) = context.settingsStore.edit { it[lastWidgetDayKey] = state }

    suspend fun locationPermissionAsked(): Boolean = context.settingsStore.data.first()[locationPermissionAskedKey] ?: false

    suspend fun markLocationPermissionAsked() = context.settingsStore.edit { it[locationPermissionAskedKey] = true }

    suspend fun setAutoDetectRiding(enabled: Boolean) = context.settingsStore.edit { it[autoDetectRidingKey] = enabled }

    suspend fun bgLocationPrompted(): Boolean = context.settingsStore.data.first()[bgLocationPromptedKey] ?: false

    suspend fun markBgLocationPrompted() = context.settingsStore.edit { it[bgLocationPromptedKey] = true }

    suspend fun setCalendarSyncEnabled(enabled: Boolean) = context.settingsStore.edit {
        it[calendarSyncEnabledKey] = enabled
        if (enabled) it[calendarPromptDismissedKey] = true
    }

    /** 重新打開時從現在開始記，關閉期間的車票不補。 */
    suspend fun setAutoRecordTrips(enabled: Boolean) = context.settingsStore.edit {
        it[autoRecordTripsKey] = enabled
        if (enabled) it[tripRecordSinceKey] = System.currentTimeMillis()
    }

    /** 從什麼時候開始自動記錄；第一次呼叫時定為現在，更早的車票不補。 */
    suspend fun tripRecordSince(): Long {
        context.settingsStore.data.first()[tripRecordSinceKey]?.let { return it }
        val now = System.currentTimeMillis()
        return context.settingsStore.edit {
            if (it[tripRecordSinceKey] == null) it[tripRecordSinceKey] = now
        }[tripRecordSinceKey] ?: now
    }

    suspend fun markCalendarPromptDismissed() = context.settingsStore.edit {
        it[calendarPromptDismissedKey] = true
    }
}
