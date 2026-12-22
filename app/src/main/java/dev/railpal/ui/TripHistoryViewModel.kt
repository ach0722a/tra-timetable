package dev.railpal.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.railpal.RailPalApp
import dev.railpal.data.TraRepository
import dev.railpal.data.db.TripRecordEntity
import dev.railpal.domain.TripBackup
import dev.railpal.domain.TripGroup
import dev.railpal.domain.TripPeriod
import dev.railpal.domain.TripRules
import dev.railpal.domain.TripSource
import dev.railpal.domain.TripStats
import dev.railpal.domain.TripStatus
import dev.railpal.domain.TripSummary
import dev.railpal.riding.RidingNotifications
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

data class TripHistoryState(
    val period: TripPeriod = TripPeriod.MONTH,
    val today: LocalDate = TraRepository.now().toLocalDate(),
    /** 沒到站就結束、還沒回答的；不分期間一律列出。 */
    val pending: List<TripRecordEntity> = emptyList(),
    val groups: List<TripGroup> = emptyList(),
    val summary: TripSummary = TripSummary(),
    /** 全部期間都沒有紀錄。 */
    val empty: Boolean = true,
)

/** 查到的表定時刻（手動新增／修改時自動帶入）。 */
data class ScheduledLeg(val typeName: String, val departMin: Int, val arriveMin: Int)

/** 搭車紀錄頁。全部讀寫手機上的資料，不呼叫 TDX。 */
class TripHistoryViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = RailPalApp.repo(app)
    private val period = MutableStateFlow(TripPeriod.MONTH)

    val state: StateFlow<TripHistoryState> = combine(repo.tripRecordsFlow(), period) { records, p ->
        val today = TraRepository.now().toLocalDate()
        val groups = TripStats.group(records).filter { p.contains(it.date, today) }
        TripHistoryState(
            period = p,
            today = today,
            pending = records.filter { it.isPending },
            groups = groups,
            summary = TripStats.summarize(groups),
            empty = records.isEmpty(),
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, TripHistoryState())

    /** 剛結束搭乘、要在畫面上問「有搭完嗎」的那筆。 */
    val ask: StateFlow<TripRecordEntity?> = repo.tripRecorder.ask

    /** 正在編輯的紀錄；id = 0 表示新增。 */
    val editing = MutableStateFlow<TripRecordEntity?>(null)
    val message = MutableStateFlow<String?>(null)

    /** 新增／修改畫面上的錯誤。 */
    val saveError = MutableStateFlow<String?>(null)

    /** 剛刪除的紀錄 id：顯示帶「復原」的 Snackbar。 */
    val undoDelete = MutableStateFlow<Long?>(null)

    fun setPeriod(p: TripPeriod) { period.value = p }

    fun opened() = RidingNotifications.cancelTripQuestion(getApplication())

    fun dismissAsk() { repo.tripRecorder.ask.value = null }

    /** 有搭完：列入紀錄。 */
    fun confirmDone(r: TripRecordEntity) = viewModelScope.launch {
        dismissAsk()
        opened()
        repo.trips.save(r.copy(status = TripStatus.DONE.name))
        message.value = "已記錄 ${r.displayType} ${r.trainNo} 次"
    }

    fun edit(r: TripRecordEntity) {
        dismissAsk()
        editing.value = r
    }

    fun startAdd() {
        val now = TraRepository.now()
        editing.value = TripRecordEntity(
            date = now.toLocalDate().toString(),
            trainNo = "", typeName = "",
            originId = "", originName = "", destId = "", destName = "",
            departMin = -1, arriveMin = -1,
            source = TripSource.MANUAL.name, status = TripStatus.DONE.name,
            createdAt = System.currentTimeMillis(), updatedAt = 0,
        )
    }

    fun closeEditor() {
        editing.value = null
        saveError.value = null
    }

    fun save(r: TripRecordEntity) = viewModelScope.launch {
        saveError.value = null
        val rec = r.copy(trainNo = TripRules.normalizeTrainNo(r.trainNo), status = TripStatus.DONE.name)
        if (repo.trips.save(rec)) {
            closeEditor()
            opened()
            message.value = if (r.id == 0L) "已新增搭車紀錄" else "已修改"
        } else {
            saveError.value = "${rec.localDate.monthValue}/${rec.localDate.dayOfMonth} 已經有 ${rec.trainNo} 次的紀錄"
        }
    }

    fun delete(r: TripRecordEntity) = viewModelScope.launch {
        dismissAsk()
        opened()
        closeEditor()
        repo.trips.delete(r.id)
        undoDelete.value = r.id
    }

    fun undo(id: Long) = viewModelScope.launch { repo.trips.restore(id) }

    /** 用手機上的時刻表查表定時刻；找不到回傳 null。 */
    suspend fun lookup(date: LocalDate, trainNo: String, originId: String, destId: String): ScheduledLeg? {
        if (trainNo.isBlank() || originId.isBlank() || destId.isBlank()) return null
        // 前一天開出、過了午夜才上車的車，時刻記在前一個營運日
        for ((opDate, shift) in listOf(date to 0, date.minusDays(1) to 1440)) {
            val trip = runCatching { repo.trainByNo(trainNo, opDate) }.getOrNull() ?: continue
            val from = trip.indexOf(originId)
            val to = trip.indexOf(destId)
            if (from < 0 || to <= from) continue
            val dep = trip.stops[from].departure - shift
            if (dep !in 0 until 1440) continue
            return ScheduledLeg(trip.displayTypeName, dep, trip.stops[to].arrival - shift)
        }
        return null
    }

    fun export(uri: Uri) = viewModelScope.launch {
        val records = repo.trips.active()
        val ok = withContext(Dispatchers.IO) {
            runCatching {
                val text = TripBackup.encode(records, TraRepository.now().toLocalDate())
                getApplication<Application>().contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) }
            }.isSuccess
        }
        message.value = if (ok) "已匯出 ${records.size} 筆" else "匯出失敗，請換個位置再試一次"
    }

    fun import(uri: Uri) = viewModelScope.launch {
        message.value = try {
            val parsed = withContext(Dispatchers.IO) {
                val bytes = getApplication<Application>().contentResolver.openInputStream(uri)!!.use { input ->
                    val buf = java.io.ByteArrayOutputStream()
                    val chunk = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(chunk)
                        if (n < 0) break
                        buf.write(chunk, 0, n)
                        if (buf.size() > MAX_IMPORT_BYTES) throw TripBackup.InvalidBackup("檔案太大，不像搭車紀錄的備份檔")
                    }
                    buf.toByteArray()
                }
                TripBackup.decode(String(bytes, Charsets.UTF_8), System.currentTimeMillis())
            }
            val res = repo.trips.importAll(parsed.records)
            buildString {
                append("匯入完成：新增 ${res.added} 筆")
                if (res.updated > 0) append("、更新 ${res.updated} 筆")
                if (res.unchanged > 0) append("、已有 ${res.unchanged} 筆")
                if (parsed.skipped > 0) append("、看不懂 ${parsed.skipped} 筆")
            }
        } catch (e: TripBackup.InvalidBackup) {
            e.message
        } catch (e: java.io.IOException) {
            "讀不到這個檔案"
        } catch (e: SecurityException) {
            "讀不到這個檔案"
        }
    }

    companion object {
        private const val MAX_IMPORT_BYTES = 10 * 1024 * 1024
    }
}
