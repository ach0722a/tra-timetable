package dev.railpal.riding

import android.content.Context
import dev.railpal.domain.RidingProgress
import dev.railpal.domain.RidingSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 結束搭乘當下的狀態。[lastDelay] 是搭乘期間最後一次拿到的誤點，沒拿到過是 null。 */
data class RidingEnding(val session: RidingSession, val lastDelay: Int?, val tracked: Boolean)

/**
 * 搭乘中模式狀態儲存（僅存車次、起訖站碼與時間戳，絕不存放任何定位經緯度座標）。
 * 提供即時 StateFlow 供 RidingForegroundService、MainViewModel 與桌面 Widget 排程共用。
 */
class RidingStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _session = MutableStateFlow<RidingSession?>(loadSession())
    val session: StateFlow<RidingSession?> = _session.asStateFlow()

    private val _progress = MutableStateFlow<RidingProgress?>(null)
    val progress: StateFlow<RidingProgress?> = _progress.asStateFlow()

    /** 最近被主人略過確認的車次（trainNo -> 略過時間戳），30 分鐘內不重複打擾。 */
    private val dismissedConfirmations = HashMap<String, Long>()

    val isRiding: Boolean get() = _session.value != null

    /** 這次 App 執行期間是否看過這趟車還在路上（App 被關掉就會歸零）。 */
    @Volatile private var tracked = false

    fun ending(): RidingEnding? = _session.value?.let {
        RidingEnding(it, prefs.getInt(KEY_LAST_DELAY, -1).takeIf { d -> d >= 0 }, tracked)
    }

    /** 記下最後一次拿到的誤點（null 表示這次沒資料，保留上一次的）。 */
    fun noteTracking(delay: Int?, inProgress: Boolean) {
        if (inProgress) tracked = true
        if (delay != null) prefs.edit().putInt(KEY_LAST_DELAY, delay).apply()
    }

    fun setSession(session: RidingSession?) {
        if (session?.startedAtMs != _session.value?.startedAtMs) {
            tracked = false
            prefs.edit().remove(KEY_LAST_DELAY).apply()
        }
        _session.value = session
        if (session == null) {
            _progress.value = null
            prefs.edit().clear().apply()
        } else {
            prefs.edit()
                .putString(KEY_TRAIN_NO, session.trainNo)
                .putString(KEY_TYPE_NAME, session.typeName)
                .putString(KEY_ORIGIN_ID, session.originStationId)
                .putString(KEY_ALIGHTING_ID, session.alightingStationId)
                .putLong(KEY_STARTED_AT, session.startedAtMs)
                .putBoolean(KEY_ALERT_SENT, session.alightingAlertSent)
                .putBoolean(KEY_MANUAL, session.manual)
                .apply()
        }
    }

    fun updateProgress(progress: RidingProgress?) {
        _progress.value = progress
    }

    fun markConfirmDismissed(trainNo: String, nowMs: Long = System.currentTimeMillis()) {
        synchronized(dismissedConfirmations) {
            dismissedConfirmations[trainNo] = nowMs
        }
    }

    fun isConfirmSuppressed(trainNo: String, nowMs: Long = System.currentTimeMillis()): Boolean =
        synchronized(dismissedConfirmations) {
            val ts = dismissedConfirmations[trainNo] ?: return false
            nowMs - ts < CONFIRM_SUPPRESS_MS
        }

    private fun loadSession(): RidingSession? {
        val trainNo = prefs.getString(KEY_TRAIN_NO, null) ?: return null
        val originId = prefs.getString(KEY_ORIGIN_ID, null) ?: return null
        val alightingId = prefs.getString(KEY_ALIGHTING_ID, null) ?: return null
        return RidingSession(
            trainNo = trainNo,
            typeName = prefs.getString(KEY_TYPE_NAME, "") ?: "",
            originStationId = originId,
            alightingStationId = alightingId,
            startedAtMs = prefs.getLong(KEY_STARTED_AT, System.currentTimeMillis()),
            alightingAlertSent = prefs.getBoolean(KEY_ALERT_SENT, false),
            manual = prefs.getBoolean(KEY_MANUAL, true),
        )
    }

    companion object {
        private const val PREFS_NAME = "riding_session"
        private const val KEY_TRAIN_NO = "train_no"
        private const val KEY_TYPE_NAME = "type_name"
        private const val KEY_ORIGIN_ID = "origin_id"
        private const val KEY_ALIGHTING_ID = "alighting_id"
        private const val KEY_STARTED_AT = "started_at"
        private const val KEY_ALERT_SENT = "alert_sent"
        private const val KEY_LAST_DELAY = "last_delay"
        private const val KEY_MANUAL = "manual"
        private const val CONFIRM_SUPPRESS_MS = 30 * 60_000L
    }
}
