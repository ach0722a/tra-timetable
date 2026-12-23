package dev.railpal.domain

/**
 * 轉乘規劃。採用簡化版 RAPTOR：第 k 輪找出「搭 k 班車」能到達各站的最早時間，
 * 只保留比較少輪次更早抵達的結果，所以自然會得到「直達 / 一次轉乘 / 兩次轉乘」的 Pareto 方案。
 */
class JourneyPlanner(
    private val trips: List<Trip>,
    /** 一般車站最短轉乘時間（分）。 */
    private val minTransfer: Int = DEFAULT_MIN_TRANSFER,
    /** 個別車站的最短轉乘時間（大站跨月台較遠）。 */
    private val transferOverrides: Map<String, Int> = emptyMap(),
    /** 轉乘方案至少要比直達早到這麼多分鐘才列出。 */
    private val transferMustSave: Int = DEFAULT_TRANSFER_MUST_SAVE,
) {
    companion object {
        const val DEFAULT_MIN_TRANSFER = 5
        const val DEFAULT_TRANSFER_MUST_SAVE = 10
        private const val INF = Int.MAX_VALUE
    }

    /** 大站有最低轉乘時間；使用者設得更長時以使用者為準（取較大值）。 */
    fun transferTime(stationId: String): Int = maxOf(transferOverrides[stationId] ?: 0, minTransfer)

    /** 所有在 [after] 之後從 origin 出發、會停靠 dest 的直達車，依出發時間排序。 */
    fun direct(origin: String, dest: String, after: Int = 0): List<Journey> =
        trips.mapNotNull { t ->
            val i = t.indexOf(origin)
            if (i < 0) return@mapNotNull null
            val j = t.stops.withIndex().indexOfFirst { (idx, s) -> idx > i && s.stationId == dest }
            if (j < 0 || t.stops[i].departure < after) null else Journey(listOf(Leg(t, i, j)))
        }.sortedWith(compareBy({ it.departure }, { it.arrival }))

    private data class Label(val trip: Trip, val boardIndex: Int, val alightIndex: Int)

    /**
     * 從 [after] 起出發，回傳搭乘 1..maxTrips 班車可達的最早抵達方案（每輪最多一個，且抵達時間嚴格遞減）。
     */
    fun earliestArrival(origin: String, dest: String, after: Int, maxTrips: Int = 3): List<Journey> {
        if (origin == dest) return emptyList()
        val arrivals = ArrayList<HashMap<String, Int>>()
        val labels = ArrayList<HashMap<String, Label>>()
        arrivals += hashMapOf(origin to after)
        labels += HashMap()
        val best = HashMap<String, Int>().apply { put(origin, after) }

        for (k in 1..maxTrips) {
            val prev = arrivals[k - 1]
            val cur = HashMap(prev)
            val curLabels = HashMap<String, Label>()
            var improved = false
            for (trip in trips) {
                var board = -1
                for (j in trip.stops.indices) {
                    val st = trip.stops[j]
                    if (board >= 0) {
                        val a = st.arrival
                        val bestHere = best[st.stationId] ?: INF
                        val bestDest = best[dest] ?: INF
                        if (a < bestHere && a < bestDest) {
                            best[st.stationId] = a
                            cur[st.stationId] = a
                            curLabels[st.stationId] = Label(trip, board, j)
                            improved = true
                        }
                    } else {
                        val reach = prev[st.stationId]
                        if (reach != null && st.stationId != dest) {
                            val need = if (k == 1) reach else reach + transferTime(st.stationId)
                            if (st.departure >= need) board = j
                        }
                    }
                }
            }
            arrivals += cur
            labels += curLabels
            if (!improved) break
        }

        val out = ArrayList<Journey>()
        for (k in 1 until labels.size) {
            if (labels[k][dest] == null) continue
            reconstruct(origin, dest, k, labels)?.let { out += it }
        }
        return out
    }

    private fun reconstruct(origin: String, dest: String, round: Int, labels: List<Map<String, Label>>): Journey? {
        val legs = ArrayList<Leg>()
        var station = dest
        var k = round
        while (station != origin) {
            var r = k
            while (r >= 1 && labels[r][station] == null) r--
            if (r < 1) return null
            val l = labels[r][station]!!
            legs += Leg(l.trip, l.boardIndex, l.alightIndex)
            station = l.trip.stops[l.boardIndex].stationId
            k = r - 1
        }
        legs.reverse()
        return Journey(legs)
    }

    /**
     * 完整查詢：直達車 + 必要時的轉乘方案（最多 [maxTransfers] 次轉乘）。
     * 轉乘方案只有在「沒有更晚出發且到達不遲於它+容許值的直達/較少轉乘方案」時才保留。
     */
    fun plan(
        origin: String,
        dest: String,
        after: Int,
        maxTransfers: Int = 2,
        maxTransferOptions: Int = 12,
    ): List<Journey> {
        val directs = direct(origin, dest, after)
        val candidates = LinkedHashMap<String, Journey>()
        var t = after
        var guard = 0
        while (guard++ < maxTransferOptions * 3) {
            val found = earliestArrival(origin, dest, t, maxTransfers + 1)
            if (found.isEmpty()) break
            found.filter { !it.isDirect }.forEach { candidates.putIfAbsent(it.key, it) }
            // 只算「會留下來」的方案：被直達或更好方案支配的早班候選不該把名額用完（小問題 9）。
            if (candidates.size >= maxTransferOptions) {
                val all = directs + candidates.values
                if (candidates.values.count { !isDominated(it, all) } >= maxTransferOptions) break
            }
            t = found.minOf { it.departure } + 1
        }
        val all = directs + candidates.values
        val kept = candidates.values.filter { j -> !isDominated(j, all) }
        return (directs + kept).sortedWith(compareBy({ it.departure }, { it.arrival }, { it.transfers }))
    }

    private fun isDominated(j: Journey, all: List<Journey>): Boolean = all.any { o ->
        if (o === j) return@any false
        when {
            // 轉乘較少的方案：只要出發不早於、抵達不晚於 j 太多（容許 transferMustSave），就不值得轉乘。
            o.transfers < j.transfers -> o.departure >= j.departure && o.arrival < j.arrival + transferMustSave
            // 同樣轉乘次數：嚴格支配。
            o.transfers == j.transfers -> o.departure >= j.departure && o.arrival <= j.arrival &&
                (o.departure > j.departure || o.arrival < j.arrival)
            else -> o.departure >= j.departure && o.arrival <= j.arrival
        }
    }
}
