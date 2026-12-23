package dev.railpal

import dev.railpal.widget.EstimatedTextMetrics
import dev.railpal.widget.PlanStyle
import dev.railpal.widget.TicketContent
import dev.railpal.widget.TicketLeg
import dev.railpal.widget.TicketWidgetPlanner
import dev.railpal.widget.WidgetBookingCard
import dev.railpal.widget.WidgetPlan
import dev.railpal.widget.WidgetRidingCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** 車票與搭乘中小工具：任何尺寸、字體大小都不能把座位切掉，訂票代碼只出現一次。 */
class TicketWidgetPlanTest {

    private val widths = listOf(110f, 120f, 140f, 155f, 175f, 200f, 219f, 220f, 235f, 260f, 300f, 360f, 560f)
    private val heights = listOf(110f, 130f, 150f, 164f, 166f, 190f, 220f, 264f, 300f, 420f)
    private val scales = listOf(1f, 1.15f, 1.3f)

    private fun leg(
        type: String, no: String, seat: String?, from: String = "彰化", to: String = "新竹", delay: Int? = null,
    ) = TicketLeg(type, no, from, to, "08:18", if ((delay ?: 0) > 0) "09:49" else "09:29", "09:29", delay, seat)

    private fun content(vararg legs: TicketLeg, countdown: String = "約 22 小時後出發") = TicketContent(
        badge = "已付款車票",
        longDate = "12/24（週四）",
        shortDate = "12/24",
        countdown = countdown,
        bookingCode = CODE,
        updated = "09:41",
        legs = legs.toList(),
        transfers = legs.drop(1).map { "${it.from}轉乘 · 等 19 分" },
    )

    private val singles = listOf(
        content(leg("自強", "108", "4車19號")),
        content(leg("自強3000", "1234", "12車48號", delay = 20)),
        content(leg("普悠瑪", "408", "12車48號", "新左營", "臺中港", delay = 0)),
        content(leg("太魯閣", "4321", "12車48號", "長榮大學", "潮州基地")),
        content(leg("區間快", "2022", null)),
    )
    private val transfers = listOf(
        content(leg("區間", "2224", null, "花壇", "彰化"), leg("自強", "126", "4車42號")),
        content(leg("自強3000", "1234", "12車48號", "新左營", "彰化"), leg("自強3000", "4321", "11車52號", "彰化", "臺中港")),
        content(leg("自強3000", "123", "12車48號", delay = 20), leg("普悠瑪", "408", "4車19號", "新竹", "新左營", delay = 12)),
    )

    private fun eachSize(block: (w: Float, h: Float, scale: Float, tag: String) -> Unit) {
        // 全部跑完再一起報，一次看得到所有放不下的尺寸
        val failures = mutableListOf<String>()
        for (w in widths) for (h in heights) for (s in scales) {
            try {
                block(w, h, s, "${w.toInt()}x${h.toInt()} 字體 $s")
            } catch (e: AssertionError) {
                failures += e.message.orEmpty()
            }
        }
        assertTrue("${failures.size} 個尺寸不合格：\n${failures.joinToString("\n")}", failures.isEmpty())
    }

    private fun assertNothingCut(plan: WidgetPlan, w: Float, h: Float, scale: Float, tag: String) {
        val m = EstimatedTextMetrics(scale)
        for (block in plan.blocks) for (row in block.rows) {
            val room = w - 2 * plan.outerPaddingDp - 2 * block.padHDp
            assertTrue("$tag 列「${row.text}」超出寬度", TicketWidgetPlanner.rowWidth(row, m) <= room + 0.01f)
        }
        val height = TicketWidgetPlanner.planHeight(plan, m)
        assertTrue("$tag 高度 $height 超出：${plan.rows.map { it.text }}", height <= h)
        assertTrue(tag, plan.fits)
        assertFalse(tag, plan.segs.any { "…" in it.text })
    }

    private fun WidgetPlan.count(text: String) = segs.count { text in it.text }

    @Test fun everySeatIsCompleteAtEverySizeAndFont() = eachSize { w, h, s, size ->
        for (t in singles + transfers) {
            val plan = TicketWidgetPlanner.ticket(t, w, h, EstimatedTextMetrics(s))
            val tag = "$size ${t.legs.map { it.trainType + it.trainNo }}"
            val seats = plan.segs.filter { it.style == PlanStyle.SEAT }
            assertEquals(tag, t.legs.mapNotNull { it.seat }, seats.map { it.text.removePrefix("座位 ") })
            assertTrue(tag, seats.all { it.sp >= 10f })
            for (leg in t.legs) assertTrue("$tag 少了車次", plan.count(leg.trainNo) >= 1)
            assertNothingCut(plan, w, h, s, tag)
        }
    }

    @Test fun bookingCodeAppearsAtMostOnce() = eachSize { w, h, s, tag ->
        for (t in singles + transfers) {
            assertTrue(tag, TicketWidgetPlanner.ticket(t, w, h, EstimatedTextMetrics(s)).count(CODE) <= 1)
        }
    }

    /** 主人回報的那張：寬版、自強 108、4車19號。 */
    @Test fun reportedCardShowsSeatInFullAndCodeOnce() {
        for (w in listOf(220f, 235f, 250f)) for (h in listOf(166f, 180f, 200f)) for (s in scales) {
            val plan = TicketWidgetPlanner.ticket(singles[0], w, h, EstimatedTextMetrics(s))
            val tag = "$w x $h x $s ${plan.rows.map { it.text }}"
            assertEquals(tag, 1, plan.segs.count { it.text == "座位 4車19號" || it.text == "4車19號" })
            assertTrue(tag, plan.count(CODE) <= 1)
            assertTrue(tag, plan.fits)
        }
    }

    @Test fun secondaryInfoGoesFirstAndComesBackWhenRoomy() {
        val roomy = TicketWidgetPlanner.ticket(singles[0], 300f, 300f, EstimatedTextMetrics())
        assertEquals(1, roomy.count(CODE))
        assertEquals(1, roomy.count("點擊查看詳情"))
        assertEquals(1, roomy.count("座位 4車19號"))
        val tiny = TicketWidgetPlanner.ticket(singles[0], 110f, 110f, EstimatedTextMetrics(1.3f))
        assertEquals(0, tiny.count(CODE))
        assertEquals(0, tiny.count("點擊查看詳情"))
        assertEquals(1, tiny.count("4車19號"))
        assertEquals(1, tiny.count("08:18"))
    }

    @Test fun reminderCardWithoutSeatAlsoFits() = eachSize { w, h, s, tag ->
        val card = WidgetBookingCard(
            bookingCode = CODE, rideDate = LocalDate.of(2026, 12, 24), dayBadge = "即將搭乘 · 明晚",
            originId = "1", originName = "新左營", destId = "2", destName = "臺中港",
            trainNo = "1234", trainType = "自強3000", depTime = "23:18", scheduledArr = "00:29", estimatedArr = "00:49",
            delayMinutes = 20, unpaid = true,
        )
        val plan = TicketWidgetPlanner.ticket(TicketWidgetPlanner.of(card, "09:41"), w, h, EstimatedTextMetrics(s))
        assertTrue(tag, plan.count(CODE) <= 1)
        assertEquals(tag, 1, plan.count("1234"))
        assertNothingCut(plan, w, h, s, tag)
    }

    @Test fun ridingCardFitsEverywhere() = eachSize { w, h, s, tag ->
        for (delay in listOf(0, 125)) {
            val card = WidgetRidingCard(
                trainNo = "1234", trainType = "自強3000", alightingStationId = "2", alightingStationName = "長榮大學",
                scheduledArrival = "23:49", estimatedArrival = if (delay > 0) "01:54" else "23:49", delayMinutes = delay,
                remainingStops = 12, nextStopName = "新左營", currentPositionText = "臺中港 → 新左營 之間",
            )
            val plan = TicketWidgetPlanner.riding(card, "09:41", mock = true, w, h, EstimatedTextMetrics(s))
            // 矮的尺寸才允許拿掉「下一站」
            val musts = listOf("1234", card.estimatedArrival, "抵 長榮大學", "剩 12 站") + if (h >= 190f) listOf("下一站：新左營") else emptyList()
            for (must in musts) {
                assertEquals("$tag 少了 $must", 1, plan.count(must))
            }
            assertNothingCut(plan, w, h, s, tag)
        }
    }

    private companion object {
        const val CODE = "TEST20261224"
    }
}
