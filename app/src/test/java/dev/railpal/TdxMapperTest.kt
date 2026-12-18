package dev.railpal

import dev.railpal.data.tdx.TdxMapper
import dev.railpal.domain.FareClass
import dev.railpal.domain.TrainStationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TdxMapperTest {
    @Test fun parsesStations() {
        val body = """{"UpdateTime":"x","Stations":[
            {"StationUID":"TRA-1000","StationID":"1000","StationName":{"Zh_tw":"臺北","En":"Taipei"},"StationPosition":{"PositionLon":121.5,"PositionLat":25.04775}},
            {"StationID":"","StationName":{"Zh_tw":"?"}}]}"""
        val s = TdxMapper.stations(body)
        assertEquals(1, s.size)
        assertEquals("臺北", s[0].name)
        assertEquals("Taipei", s[0].nameEn)
        assertEquals(25.04775, s[0].lat ?: 0.0, 1e-9)
    }

    @Test fun parsesDailyTimetableSortedAndAcrossMidnight() {
        val body = """{"TrainDate":"2026-12-18","TrainTimetables":[
          {"TrainInfo":{"TrainNo":"152","Direction":1,"TrainTypeID":"1100","TrainTypeName":{"Zh_tw":"自強(3000)(EMU3000 型電車)","En":"x"},"Note":"每日行駛"},
           "StopTimes":[
             {"StopSequence":2,"StationID":"1020","StationName":{"Zh_tw":"板橋"},"ArrivalTime":"00:05","DepartureTime":"00:07"},
             {"StopSequence":1,"StationID":"1000","StationName":{"Zh_tw":"臺北"},"ArrivalTime":"23:55","DepartureTime":"23:58"}
           ]},
          {"TrainInfo":{"TrainNo":"9999","TrainTypeName":{"Zh_tw":"區間"}},"StopTimes":[{"StopSequence":1,"StationID":"1000","DepartureTime":"10:00"}]}
        ]}"""
        val trips = TdxMapper.timetable(body)
        assertEquals(1, trips.size) // 只有一站的車次被略過
        val t = trips[0]
        assertEquals("自強(3000)", t.typeName)
        assertEquals(FareClass.EXPRESS, t.fareClass)
        assertEquals(listOf("1000", "1020"), t.stops.map { it.stationId })
        assertEquals(1438, t.stops[0].departure)
        assertEquals(1445, t.stops[1].arrival)
        assertEquals("每日行駛", t.note)
    }

    @Test fun cleansTypeNames() {
        assertEquals("自強", TdxMapper.cleanTypeName("自強(推拉式自強號且無自行車車廂)"))
        assertEquals("自強(普悠瑪)", TdxMapper.cleanTypeName("自強(普悠瑪)"))
        assertEquals("區間快", TdxMapper.cleanTypeName("區間快"))
        assertEquals("列車", TdxMapper.cleanTypeName(""))
    }

    @Test fun parsesLiveBoard() {
        val body = """{"TrainLiveBoards":[
          {"TrainNo":"123","StationID":"1020","StationName":{"Zh_tw":"板橋"},"TrainStationStatus":1,"DelayTime":4,"UpdateTime":"2026-12-18T10:03:00+08:00"}]}"""
        val e = TdxMapper.liveBoard(body).single()
        assertEquals(TrainStationStatus.AT_STATION, e.status)
        assertEquals(4, e.delayMinutes)
        assertEquals("板橋", e.stationName)
    }

    @Test fun mapsFaresByPriceOrder() {
        val body = """{"ODFares":[
          {"TrainType":6,"Fares":[{"TicketType":1,"FareClass":1,"CabinClass":1,"Price":122},{"TicketType":1,"FareClass":4,"CabinClass":1,"Price":61}]},
          {"TrainType":3,"Fares":[{"TicketType":1,"FareClass":1,"CabinClass":1,"Price":177}]},
          {"TrainType":4,"Fares":[{"TicketType":1,"FareClass":1,"CabinClass":1,"Price":137}]},
          {"TrainType":1,"Fares":[{"TicketType":1,"FareClass":1,"CabinClass":1,"Price":177}]}
        ]}"""
        val f = TdxMapper.fares(body)
        assertEquals(177, f[FareClass.EXPRESS])
        assertEquals(137, f[FareClass.CHUKUANG])
        assertEquals(122, f[FareClass.LOCAL])
    }

    @Test fun emptyFaresIsEmptyMap() {
        assertTrue(TdxMapper.fares("""{"ODFares":[]}""").isEmpty())
    }
}
