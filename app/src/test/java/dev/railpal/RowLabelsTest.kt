package dev.railpal

import dev.railpal.domain.Journey
import dev.railpal.domain.Leg
import dev.railpal.domain.RowLabels
import dev.railpal.domain.StopTime
import dev.railpal.domain.Trip
import dev.railpal.widget.WidgetLayoutSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RowLabelsTest {
    private fun trip(no: String, type: String, vararg stops: Pair<String, Int>) =
        Trip(no, type, 0, stops.map { (s, t) -> StopTime(s, t, t + 1) })

    private fun direct(no: String, type: String = "區間車") =
        Journey(listOf(Leg(trip(no, type, "A" to 600, "B" to 660), 0, 1)))

    private val transfer = Journey(
        listOf(
            Leg(trip("2253", "區間車", "HS" to 700, "XZ" to 710), 0, 1),
            Leg(trip("121", "自強(3000)", "XZ" to 720, "TC" to 800), 0, 1),
        ),
    )

    @Test fun labelsTellFavoriteNextLaterAndTransferApart() {
        val labels = RowLabels.labels(listOf(direct("2204"), direct("1"), transfer, direct("3")), setOf("2204"))
        assertEquals(listOf("你常搭", "下一班", "轉乘方案", "再下一班"), labels)
    }

    @Test fun transferTextShowsBothLegsAsOneTrip() {
        val legs = RowLabels.transferLegsText(transfer)!!
        assertTrue(legs, legs.startsWith("① 區間 2253 → ② 自強3000 121"))
        val names = mapOf("XZ" to "新竹")
        assertEquals("新竹轉車 · 等 11 分", RowLabels.transferStationText(transfer) { names[it] })
        assertNull(RowLabels.transferLegsText(direct("1")))
        assertEquals("①2253 → ②121 新竹轉", RowLabels.transferShortText(transfer) { names[it] })
    }

    @Test fun calendarStatusLine() {
        assertEquals("上次讀行事曆 11:52，找到 1 筆已付款訂票", RowLabels.calendarScanStatus("11:52", 1))
        assertEquals("尚未讀取行事曆", RowLabels.calendarScanStatus(null, 0))
    }

    @Test fun widgetUpdatedLabelAndLongTitleShrinks() {
        assertEquals("11:52 更新", WidgetLayoutSpec.updatedLabel("11:52"))
        val narrow = WidgetLayoutSpec.from(175f, 275f)
        assertEquals(narrow.routeTitleSp, narrow.titleSpFor("新竹 → 花壇"))
        assertTrue(narrow.titleSpFor("新竹 → 新左營") < narrow.routeTitleSp)
        assertTrue(narrow.titleSpFor("台北 → 潮州（屏東線）") >= 13)
    }

    @Test fun transferRowsTakeMoreRoomSoNothingIsClipped() {
        val narrow = WidgetLayoutSpec.from(175f, 275f) // 3 rows
        assertEquals(3, narrow.fitRows(listOf(false, false, false, false), 3))
        assertEquals(2, narrow.fitRows(listOf(false, true, false), 3))
        assertEquals(1, narrow.fitRows(listOf(true, true), 2))
        assertEquals(1, narrow.fitRows(listOf(true), 1))
        val wide = WidgetLayoutSpec.from(320f, 230f)
        assertEquals(2, wide.fitRows(listOf(false, true, false), 3))
        assertEquals(0, wide.fitRows(emptyList(), 3))
    }
}
