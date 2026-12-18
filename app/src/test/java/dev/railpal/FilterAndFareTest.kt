package dev.railpal

import dev.railpal.data.JourneyOption
import dev.railpal.data.tdx.TdxMapper
import dev.railpal.domain.FareClass
import dev.railpal.domain.Journey
import dev.railpal.domain.Leg
import dev.railpal.domain.StopTime
import dev.railpal.domain.TrainLive
import dev.railpal.domain.TrainStationStatus
import dev.railpal.domain.Trip
import dev.railpal.ui.TypeFilter
import dev.railpal.ui.UiState
import dev.railpal.ui.RailColors
import dev.railpal.ui.rowStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FilterAndFareTest {
    @Test fun faresIgnoreRoundTheIslandDirection() {
        val body = """{"ODFares":[
          {"Direction":0,"TrainType":6,"TravelDistance":797.8,"Fares":[{"TicketType":1,"FareClass":1,"CabinClass":1,"Price":1246}]},
          {"Direction":0,"TrainType":2,"TravelDistance":797.8,"Fares":[{"TicketType":1,"FareClass":1,"CabinClass":1,"Price":1932}]},
          {"Direction":1,"TrainType":6,"TravelDistance":78.1,"Fares":[{"TicketType":1,"FareClass":1,"CabinClass":1,"Price":114},{"TicketType":1,"FareClass":3,"CabinClass":1,"Price":57}]},
          {"Direction":1,"TrainType":4,"TravelDistance":78.1,"Fares":[{"TicketType":1,"FareClass":1,"CabinClass":1,"Price":137}]},
          {"Direction":1,"TrainType":2,"TravelDistance":78.1,"Fares":[{"TicketType":1,"FareClass":1,"CabinClass":1,"Price":177}]}
        ]}"""
        val f = TdxMapper.fares(body)
        assertEquals(177, f[FareClass.EXPRESS])
        assertEquals(137, f[FareClass.CHUKUANG])
        assertEquals(114, f[FareClass.LOCAL])
    }

    /** 實際 TDX 新竹→花壇回應的節錄：普快（7）比區間便宜，不能被當成區間票價。 */
    @Test fun faresMapByTrainTypeCodeNotCheapest() {
        val body = """{"ODFares":[
          {"Direction":1,"TrainType":3,"TravelDistance":110.9,"Fares":[{"TicketType":1,"FareClass":1,"CabinClass":1,"Price":349},{"TicketType":1,"FareClass":3,"CabinClass":1,"Price":175}]},
          {"Direction":1,"TrainType":4,"TravelDistance":110.9,"Fares":[{"TicketType":1,"FareClass":1,"CabinClass":1,"Price":269}]},
          {"Direction":1,"TrainType":6,"TravelDistance":110.9,"Fares":[{"TicketType":1,"FareClass":1,"CabinClass":1,"Price":225}]},
          {"Direction":1,"TrainType":7,"TravelDistance":110.9,"Fares":[{"TicketType":1,"FareClass":1,"CabinClass":1,"Price":118}]},
          {"Direction":0,"TrainType":6,"TravelDistance":765,"Fares":[{"TicketType":1,"FareClass":1,"CabinClass":1,"Price":1199}]}
        ]}"""
        assertEquals(mapOf(FareClass.EXPRESS to 349, FareClass.CHUKUANG to 269, FareClass.LOCAL to 225), TdxMapper.fares(body))
    }

    @Test fun suspendedTrainsAndStopsSkipped() {
        val body = """{"TrainTimetables":[
          {"TrainInfo":{"TrainNo":"1","TrainTypeName":{"Zh_tw":"區間"},"SuspendedFlag":1},"StopTimes":[{"StopSequence":1,"StationID":"A","DepartureTime":"10:00"},{"StopSequence":2,"StationID":"B","ArrivalTime":"10:10"}]},
          {"TrainInfo":{"TrainNo":"2","TrainTypeName":{"Zh_tw":"區間"}},"StopTimes":[
            {"StopSequence":1,"StationID":"A","DepartureTime":"11:00"},
            {"StopSequence":2,"StationID":"X","ArrivalTime":"11:05","DepartureTime":"11:06","SuspendedFlag":1},
            {"StopSequence":3,"StationID":"B","ArrivalTime":"11:10"}]}]}"""
        val trips = TdxMapper.timetable(body)
        assertEquals(listOf("2"), trips.map { it.trainNo })
        assertEquals(listOf("A", "B"), trips[0].stops.map { it.stationId })
    }

    private fun trip(no: String, type: String) = Trip(no, type, 0, listOf(StopTime("A", 600, 600), StopTime("B", 650, 651), StopTime("C", 700, 700)))
    private val emu3000 = Journey(listOf(Leg(trip("108", "自強3000"), 0, 2)))
    private val express = Journey(listOf(Leg(trip("101", "自強"), 0, 2)))
    private val puyuma = Journey(listOf(Leg(trip("107", "普悠瑪"), 0, 2)))
    private val taroko = Journey(listOf(Leg(trip("217", "太魯閣"), 0, 2)))
    private val chukuang = Journey(listOf(Leg(trip("501", "莒光"), 0, 2)))
    private val local = Journey(listOf(Leg(trip("2203", "區間"), 0, 2)))
    private val fastLocal = Journey(listOf(Leg(trip("1004", "區間快"), 0, 2)))
    private val mixed = Journey(listOf(Leg(trip("103", "自強"), 0, 1), Leg(trip("2205", "區間快"), 1, 2)))

    @Test fun typeFilter() {
        // 全部車種
        listOf(emu3000, express, puyuma, taroko, chukuang, local, fastLocal, mixed).forEach {
            assertTrue(UiState.matchesType(it, TypeFilter.ALL))
        }
        // 自強3000：僅匹配自強3000，不含一般自強／普悠瑪／太魯閣／區間
        assertTrue(UiState.matchesType(emu3000, TypeFilter.TZE_CHIANG_3000))
        assertFalse(UiState.matchesType(express, TypeFilter.TZE_CHIANG_3000))
        assertFalse(UiState.matchesType(puyuma, TypeFilter.TZE_CHIANG_3000))
        assertFalse(UiState.matchesType(taroko, TypeFilter.TZE_CHIANG_3000))
        assertFalse(UiState.matchesType(local, TypeFilter.TZE_CHIANG_3000))

        // 一般自強：僅匹配一般自強，不含自強3000／普悠瑪／太魯閣
        assertTrue(UiState.matchesType(express, TypeFilter.TZE_CHIANG))
        assertFalse(UiState.matchesType(emu3000, TypeFilter.TZE_CHIANG))
        assertFalse(UiState.matchesType(puyuma, TypeFilter.TZE_CHIANG))
        assertFalse(UiState.matchesType(taroko, TypeFilter.TZE_CHIANG))

        // 普悠瑪／太魯閣
        assertTrue(UiState.matchesType(puyuma, TypeFilter.PUYUMA_TAROKO))
        assertTrue(UiState.matchesType(taroko, TypeFilter.PUYUMA_TAROKO))
        assertFalse(UiState.matchesType(emu3000, TypeFilter.PUYUMA_TAROKO))
        assertFalse(UiState.matchesType(express, TypeFilter.PUYUMA_TAROKO))

        // 莒光
        assertTrue(UiState.matchesType(chukuang, TypeFilter.CHUKUANG))
        assertFalse(UiState.matchesType(express, TypeFilter.CHUKUANG))

        // 對號列車：涵蓋所有非區間車種（自強3000、一般自強、普悠瑪、太魯閣、莒光）
        assertTrue(UiState.matchesType(emu3000, TypeFilter.RESERVED))
        assertTrue(UiState.matchesType(express, TypeFilter.RESERVED))
        assertTrue(UiState.matchesType(puyuma, TypeFilter.RESERVED))
        assertTrue(UiState.matchesType(taroko, TypeFilter.RESERVED))
        assertTrue(UiState.matchesType(chukuang, TypeFilter.RESERVED))
        assertFalse(UiState.matchesType(local, TypeFilter.RESERVED))
        assertFalse(UiState.matchesType(mixed, TypeFilter.RESERVED))

        // 區間車
        assertTrue(UiState.matchesType(local, TypeFilter.LOCAL))
        assertTrue(UiState.matchesType(fastLocal, TypeFilter.LOCAL))
        assertFalse(UiState.matchesType(emu3000, TypeFilter.LOCAL))
        assertFalse(UiState.matchesType(mixed, TypeFilter.LOCAL))
    }

    @Test fun rowStatusReflectsLivePosition() {
        val o = JourneyOption(Journey(listOf(Leg(trip("2203", "區間"), 1, 2))), 225) // 從 B 上車
        fun live(st: String, s: TrainStationStatus, d: Int) = TrainLive("2203", d, st, st, s, null)
        assertEquals("已過站", rowStatus(o, live("C", TrainStationStatus.APPROACHING, 0), true, 0).text)
        assertEquals("已過站", rowStatus(o, live("B", TrainStationStatus.DEPARTED, 3), true, 0).text)
        assertEquals("晚3分", rowStatus(o, live("A", TrainStationStatus.DEPARTED, 3), true, 0).text)
        assertEquals("準點", rowStatus(o, live("B", TrainStationStatus.AT_STATION, 0), true, 0).text)
        assertTrue(rowStatus(o, null, true, 700).gone)
        assertFalse(rowStatus(o, null, false, 700).gone)
        assertEquals("準點", rowStatus(o, null, true, 600).text)
    }

    @Test fun onTimeRowsShowOnTimeAndOnlyDelaysAreRed() {
        val o = JourneyOption(Journey(listOf(Leg(trip("2203", "區間"), 1, 2))), 225) // 從 B 上車
        fun live(st: String, s: TrainStationStatus, d: Int) = TrainLive("2203", d, st, st, s, null)

        // 有即時資料、未誤點：準點（綠字，不灰）
        val onTime = rowStatus(o, live("A", TrainStationStatus.DEPARTED, 0), true, 0)
        assertEquals("準點", onTime.text)
        assertEquals(RailColors.onTime, onTime.color)
        assertFalse(onTime.gone)

        // 今天、還沒發車、沒有即時資料：也顯示準點（不再是空白）
        val noLive = rowStatus(o, null, true, 0)
        assertEquals("準點", noLive.text)
        assertEquals(RailColors.onTime, noLive.color)
        assertFalse(noLive.gone)

        // 晚 N 分：唯一的紅字
        val late = rowStatus(o, live("A", TrainStationStatus.DEPARTED, 4), true, 0)
        assertEquals("晚4分", late.text)
        assertEquals(RailColors.late, late.color)

        // 已過站：灰色列（color 為 null 由 gone 決定灰色），不是紅字
        val passed = rowStatus(o, live("C", TrainStationStatus.DEPARTED, 4), true, 0)
        assertEquals("已過站", passed.text)
        assertTrue(passed.gone)
        assertNull(passed.color)

        // 已開出（無即時資料）與已過站同樣灰色
        val gone = rowStatus(o, null, true, 24 * 60 - 1)
        assertEquals("已開出", gone.text)
        assertTrue(gone.gone)
        assertNull(gone.color)

        // 非今天的班次沒有即時狀態
        assertEquals("", rowStatus(o, null, false, 0).text)
    }
}
