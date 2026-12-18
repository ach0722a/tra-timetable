package dev.railpal

import dev.railpal.data.BundledData
import dev.railpal.data.tdx.TdxMapper
import dev.railpal.domain.FareClass
import dev.railpal.domain.JourneyPlanner
import dev.railpal.domain.TrainClass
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

    @Test fun generalTimetableContainsBothEmu3000AndRegularTzeChiang() {
        val allTrips = bundled.generalTimetable.trains.map { it.trip }
        val emu3000 = allTrips.filter { it.trainClass == TrainClass.TZE_CHIANG_3000 }
        val regularTz = allTrips.filter { it.trainClass == TrainClass.TZE_CHIANG }
        val puyuma = allTrips.filter { it.trainClass == TrainClass.PUYUMA }
        val taroko = allTrips.filter { it.trainClass == TrainClass.TAROKO }

        assertTrue("內建時刻表應包含自強3000（實際 ${emu3000.size}）", emu3000.size >= 50)
        assertTrue("內建時刻表應包含一般自強（實際 ${regularTz.size}）", regularTz.size >= 20)
        assertTrue("內建時刻表應保留普悠瑪（實際 ${puyuma.size}）", puyuma.size >= 10)
        assertTrue("內建時刻表應保留太魯閣（實際 ${taroko.size}）", taroko.isNotEmpty())
        assertTrue(emu3000.all { it.typeName == "自強3000" && it.displayTypeName == "自強3000" })
        assertTrue(regularTz.all { it.typeName == "自強" && it.displayTypeName == "自強" })
        assertTrue(allTrips.none { it.typeName.contains("新自強") || it.typeName.contains("(3000)") })

        // 臺北→臺中與新竹→彰化均同時有自強3000與一般自強直達車
        val weekday = bundled.generalTimetable.forDate(LocalDate.of(2026, 12, 21))
        val planner = JourneyPlanner(weekday)
        for ((o, d) in listOf("1000" to "3300", "1210" to "3360")) {
            val directs = planner.direct(o, d).map { it.legs.first().trip }
            assertTrue("$o->$d 應有直達自強3000", directs.any { it.trainClass == TrainClass.TZE_CHIANG_3000 })
            assertTrue("$o->$d 應有直達一般自強", directs.any { it.trainClass == TrainClass.TZE_CHIANG })
        }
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
