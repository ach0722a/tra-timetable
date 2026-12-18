package dev.railpal

import dev.railpal.data.FavoriteStationStore
import dev.railpal.data.FavoriteStations
import dev.railpal.data.FavoriteStore
import dev.railpal.data.Favorites
import dev.railpal.data.db.FavoriteEntity
import dev.railpal.data.db.FavoriteStationEntity
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 記憶體版的儲存（行為與 Room DAO 相同：依 sortOrder 排序、起訖唯一）。 */
class MemFavoriteStore : FavoriteStore {
    val rows = ArrayList<FavoriteEntity>()
    private var nextId = 1L
    override suspend fun all() = rows.sortedWith(compareBy({ it.sortOrder }, { it.id }))
    override suspend fun insert(f: FavoriteEntity): Long {
        if (rows.any { it.originId == f.originId && it.destId == f.destId }) return -1
        val e = f.copy(id = nextId++)
        rows += e
        return e.id
    }
    override suspend fun deleteById(id: Long) { rows.removeAll { it.id == id } }
    override suspend fun updateOrder(id: Long, order: Int) {
        val i = rows.indexOfFirst { it.id == id }
        rows[i] = rows[i].copy(sortOrder = order)
    }
    override suspend fun updateRule(id: Long, rule: String) {
        val i = rows.indexOfFirst { it.id == id }
        rows[i] = rows[i].copy(widgetRule = rule)
    }
}

class MemFavoriteStationStore : FavoriteStationStore {
    val rows = ArrayList<FavoriteStationEntity>()
    override suspend fun all() = rows.sortedBy { it.sortOrder }
    override suspend fun insert(f: FavoriteStationEntity) { rows.removeAll { it.stationId == f.stationId }; rows += f }
    override suspend fun delete(stationId: String) { rows.removeAll { it.stationId == stationId } }
    override suspend fun updateOrder(stationId: String, order: Int) {
        val i = rows.indexOfFirst { it.stationId == stationId }
        rows[i] = rows[i].copy(sortOrder = order)
    }
}

class FavoritesTest {
    private val store = MemFavoriteStore()
    private val fav = Favorites(store)

    private suspend fun titles() = fav.list().map { "${it.originName}→${it.destName}" }

    @Test fun addAppendsAndIgnoresDuplicates() = runTest {
        fav.add("1210", "新竹", "3370", "花壇")
        fav.add("1000", "臺北", "3300", "臺中")
        fav.add("1210", "新竹", "3370", "花壇")
        assertEquals(listOf("新竹→花壇", "臺北→臺中"), titles())
        assertEquals(listOf(0, 1), fav.list().map { it.sortOrder })
        assertTrue(fav.isFavorite("1210", "3370"))
        assertFalse(fav.isFavorite("3370", "1210")) // 方向不同是另一條路線
    }

    @Test fun removeRenumbers() = runTest {
        fav.add("a", "A", "b", "B")
        fav.add("c", "C", "d", "D")
        fav.add("e", "E", "f", "F")
        fav.remove("a", "b")
        assertEquals(listOf("C→D", "E→F"), titles())
        assertEquals(listOf(0, 1), fav.list().map { it.sortOrder })
        fav.removeById(fav.list().first().id)
        assertEquals(listOf("E→F"), titles())
    }

    @Test fun toggleFromResultsHeart() = runTest {
        assertTrue(fav.toggle("1210", "新竹", "3370", "花壇"))
        assertTrue(fav.isFavorite("1210", "3370"))
        assertFalse(fav.toggle("1210", "新竹", "3370", "花壇"))
        assertFalse(fav.isFavorite("1210", "3370"))
    }

    @Test fun dragMoveAndReorder() = runTest {
        listOf("A", "B", "C", "D").forEach { fav.add(it, it, it + "2", it + "2") }
        fav.move(3, 0)
        assertEquals(listOf("D→D2", "A→A2", "B→B2", "C→C2"), titles())
        fav.move(1, 2)
        assertEquals(listOf("D→D2", "B→B2", "A→A2", "C→C2"), titles())
        fav.move(0, 9) // 超出範圍不動
        val byName = fav.list().associateBy { it.originName }
        fav.reorder(listOf("C", "A", "B", "D").map { byName.getValue(it).id })
        assertEquals(listOf("C→C2", "A→A2", "B→B2", "D→D2"), titles())
        assertEquals(listOf(0, 1, 2, 3), fav.list().map { it.sortOrder })
    }

    @Test fun widgetRuleCanBeUpdatedOnFavorite() = runTest {
        fav.add("1210", "新竹", "3370", "花壇", dev.railpal.domain.WidgetRule.EVE_OF_HOLIDAY)
        val first = fav.list().single()
        assertEquals("EVE_OF_HOLIDAY", first.widgetRule)
        fav.setWidgetRule(first.id, dev.railpal.domain.WidgetRule.WORKDAY)
        assertEquals("WORKDAY", fav.list().single().widgetRule)
    }
}

class FavoriteStationsTest {
    private val store = MemFavoriteStationStore()
    private val fav = FavoriteStations(store)

    @Test fun defaultsAreHsinchuHuatanChanghua() = runTest {
        fav.seedDefaults(alreadySeeded = false)
        assertEquals(listOf("1210", "3370", "3360"), fav.ids())
    }

    @Test fun defaultsNotReaddedAfterUserRemovesThem() = runTest {
        fav.seedDefaults(alreadySeeded = false)
        fav.remove("3370")
        fav.seedDefaults(alreadySeeded = true)
        assertEquals(listOf("1210", "3360"), fav.ids())
        assertEquals(listOf(0, 1), store.all().map { it.sortOrder })
    }

    @Test fun toggleAddsToEndAndRemoves() = runTest {
        fav.seedDefaults(false)
        assertTrue(fav.toggle("1000"))
        assertEquals(listOf("1210", "3370", "3360", "1000"), fav.ids())
        assertFalse(fav.toggle("1210"))
        assertEquals(listOf("3370", "3360", "1000"), fav.ids())
        fav.add("3370") // 已存在不重複
        assertEquals(3, fav.ids().size)
    }

    @Test fun reorderKeepsOnlyKnownIds() = runTest {
        fav.seedDefaults(false)
        fav.reorder(listOf("3360", "9999", "1210", "3370"))
        assertEquals(listOf("3360", "1210", "3370"), fav.ids())
    }
}
