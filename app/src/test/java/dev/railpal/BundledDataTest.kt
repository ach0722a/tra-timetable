package dev.railpal

import dev.railpal.data.BundledData
import dev.railpal.data.tdx.TdxMapper
import dev.railpal.domain.FareClass
import dev.railpal.domain.JourneyPlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

/** APK 內建的公開資料（src/main/assets/tdx）：第一次開 App 不打 API 也要能選站、查時刻、看票價。 */
class BundledDataTest {
    companion object {
        val bundled = BundledData { name -> File("src/main/assets/${BundledData.DIR}/$name").takeIf { it.exists() }?.readText() }
    }

    @Test fun stationsAreBundledWithCountyAndCoordinates() {
        val st = bundled.stations
        assertEquals(245, st.size)
        val byId = st.associateBy { it.id }
        for ((id, name) in listOf("1210" to "新竹", "3370" to "花壇", "3360" to "彰化", "1000" to "臺北")) {
            val s = byId.getValue(id)
            assertEquals(name, s.name)
            assertTrue(s.nameEn.isNotBlank())
            assertNotNull(s.lat)
            assertNotNull(s.lon)
        }
        assertEquals("新竹市", byId.getValue("1210").city)
        assertEquals("彰化縣", byId.getValue("3370").city)
        assertTrue(st.all { it.city.isNotBlank() })
        assertTrue(bundled.stationLines.getValue("1210").isNotEmpty())
    }

    @Test fun generalTimetableHasHsinchuToHuatanTrains() {
        val tt = bundled.generalTimetable
        assertTrue(tt.trains.size > 800)
        val weekday = LocalDate.of(2026, 12, 21) // 星期一
        val trips = tt.forDate(weekday)
        assertTrue(trips.size > 500)
        val direct = JourneyPlanner(trips).direct("1210", "3370")
        assertTrue("新竹→花壇 應有直達車", direct.size >= 3)
        // 轉乘也能在本機算
        assertFalse(JourneyPlanner(trips).plan("1210", "3370", 6 * 60).isEmpty())
    }

    @Test fun faresBundledForWholeNetwork() {
        assertEquals(mapOf(FareClass.EXPRESS to 349, FareClass.CHUKUANG to 269, FareClass.LOCAL to 225), bundled.fare("1210", "3370"))
        assertEquals(mapOf(FareClass.EXPRESS to 500, FareClass.CHUKUANG to 386, FareClass.LOCAL to 322), bundled.fare("1000", "3300"))
        // 反方向同價
        assertEquals(bundled.fare("1210", "3370"), bundled.fare("3370", "1210"))
        assertTrue(bundled.fares.origins > 200)
    }

    @Test fun bundledFaresMatchKotlinMapperOnRealResponse() {
        val body = javaClass.classLoader!!.getResource("odfare_1210_3370.json")!!.readText()
        assertEquals(TdxMapper.fares(body), bundled.fare("1210", "3370"))
    }

    @Test fun missingFilesGiveEmptyData() {
        val empty = BundledData { null }
        assertTrue(empty.stations.isEmpty())
        assertTrue(empty.generalTimetable.trains.isEmpty())
        assertEquals(null, empty.fare("1210", "3370"))
    }
}
