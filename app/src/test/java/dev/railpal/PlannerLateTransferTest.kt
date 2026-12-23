package dev.railpal

import dev.railpal.domain.JourneyPlanner
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

/**
 * 小問題 9：樹林 → 臺南最晚轉乘應到 19:39，修改前只列到 18:02（被支配的早班候選先把 80 個名額用完）。
 * 用內建定期時刻表：上限 80 的結果要和不設上限的結果一樣。
 */
class PlannerLateTransferTest {
    private val b = BundledDataTest.bundled
    private val id = b.stations.associate { it.name to it.id }

    @Test
    fun cappedPlanMatchesUncappedPlan() {
        for (d in listOf(LocalDate.of(2026, 12, 23), LocalDate.of(2026, 12, 26))) {
            val p = JourneyPlanner(b.generalTimetable.forDate(d), 5, emptyMap())
            for ((o, e) in listOf("樹林" to "臺南", "臺北" to "花壇", "新竹" to "花壇", "臺北" to "集集")) {
                val a = id.getValue(o)
                val z = id.getValue(e)
                val capped = p.plan(a, z, 0, maxTransferOptions = 80).map { it.key }
                val full = p.plan(a, z, 0, maxTransferOptions = 5000).map { it.key }
                assertEquals("$d $o→$e", full, capped)
            }
        }
    }
}
