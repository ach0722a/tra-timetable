package dev.railpal

import dev.railpal.domain.Station
import dev.railpal.domain.StationTools
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 選站畫面：部分字搜尋、縣市分組、最近車站（用內建的 245 站）。 */
class StationToolsTest {
    private val stations = BundledDataTest.bundled.stations

    private fun names(q: String) = StationTools.search(stations, q).map { it.name }

    @Test fun partialChineseSearch() {
        val r = names("新")
        assertTrue(r.containsAll(listOf("新竹", "新烏日", "新左營")))
        // 開頭符合的排前面（「新」開頭的在「北新竹」之前）
        assertTrue(r.indexOf("新竹") < r.indexOf("北新竹"))
        assertEquals("花壇", names("花壇").single())
    }

    @Test fun taiAndTaiAreTheSame() {
        assertTrue(names("台中").contains("臺中"))
        assertTrue(names("臺中").contains("臺中"))
        assertEquals(names("台北"), names("臺北"))
    }

    @Test fun englishSearchIgnoresCase() {
        assertTrue(names("hsinchu").contains("新竹"))
        assertTrue(names("HUATAN").contains("花壇"))
        assertTrue(names("").isEmpty())
    }

    @Test fun groupsByCountyMergingCityAndCounty() {
        val g = StationTools.byCounty(stations)
        assertEquals("基隆", g.keys.first())
        val hsinchu = g.getValue("新竹").map { it.name }
        assertTrue(hsinchu.contains("新竹"))   // 新竹市
        assertTrue(hsinchu.contains("竹北"))   // 新竹縣
        assertTrue(g.getValue("彰化").map { it.id }.containsAll(listOf("3360", "3370")))
        assertEquals(stations.size, g.values.sumOf { it.size })
        assertTrue(g.keys.toList().indexOf("臺北") < g.keys.toList().indexOf("臺東"))
    }

    @Test fun mainStationComesFirstInItsCounty() {
        // 小問題 10：新竹縣的站（站碼較小）原本排在新竹站前面，要捲才看得到。
        val g = StationTools.byCounty(stations)
        assertEquals("新竹", g.getValue("新竹").first().name)
        assertEquals("臺北", g.getValue("臺北").first().name)
        assertEquals("彰化", g.getValue("彰化").first().name)
        assertEquals("板橋", g.getValue("新北").first().name)
    }

    @Test fun nearestStationFromCoordinates() {
        // 新竹火車站前
        val (s, km) = StationTools.nearest(stations, 24.8020, 120.9720).single()
        assertEquals("1210", s.id)
        assertTrue(km < 0.5)
        // 花壇鄉公所附近
        assertEquals("3370", StationTools.nearest(stations, 24.0290, 120.5380).single().first.id)
        assertEquals(3, StationTools.nearest(stations, 25.0478, 121.5170, n = 3).size)
    }

    @Test fun stationsWithoutCoordinatesAreSkipped() {
        val list = listOf(Station("1", "甲"), Station("2", "乙", lat = 25.0, lon = 121.5))
        assertEquals("2", StationTools.nearest(list, 0.0, 0.0).single().first.id)
    }

    @Test fun haversineDistance() {
        // 臺北車站 → 新竹車站 約 65 公里（直線）
        val d = StationTools.distanceKm(25.0478, 121.5170, 24.8016, 120.9716)
        assertTrue(d in 55.0..70.0)
    }
}
