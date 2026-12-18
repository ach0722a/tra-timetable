package dev.railpal

import dev.railpal.data.db.MIGRATION_3_4_SQL
import dev.railpal.data.db.MIGRATION_4_5_SQL
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

/** v3 → v4：用真的 SQLite 跑遷移 SQL，確認釘選路線搬進「我的最愛」，其他資料不動。 */
class MigrationTest {
    private lateinit var db: Connection

    /** v3 的 history 表（與 Room 產生的 SQL 相同）。 */
    private val v3 = listOf(
        "CREATE TABLE IF NOT EXISTS `history` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `originId` TEXT NOT NULL, `originName` TEXT NOT NULL, " +
            "`destId` TEXT NOT NULL, `destName` TEXT NOT NULL, `pinned` INTEGER NOT NULL, `lastUsed` INTEGER NOT NULL, `useCount` INTEGER NOT NULL)",
        "CREATE UNIQUE INDEX IF NOT EXISTS `index_history_originId_destId` ON `history` (`originId`, `destId`)",
    )

    @Before fun setUp() {
        db = DriverManager.getConnection("jdbc:sqlite::memory:")
        v3.forEach { exec(it) }
    }

    @After fun tearDown() = db.close()

    private fun exec(sql: String) = db.createStatement().use { it.execute(sql) }

    private fun query(sql: String): List<List<String?>> = db.createStatement().use { st ->
        st.executeQuery(sql).use { rs ->
            val n = rs.metaData.columnCount
            buildList { while (rs.next()) add((1..n).map { rs.getString(it) }) }
        }
    }

    private fun history(id: Int, o: String, d: String, pinned: Boolean, lastUsed: Long) =
        exec("INSERT INTO history VALUES ($id, '$o', '${o}站', '$d', '${d}站', ${if (pinned) 1 else 0}, $lastUsed, 1)")

    @Test fun pinnedRoutesBecomeFavoritesInRecentOrder() {
        history(1, "1210", "3370", pinned = true, lastUsed = 100)
        history(2, "1000", "3300", pinned = false, lastUsed = 500)
        history(3, "3370", "1210", pinned = true, lastUsed = 300)
        history(4, "1000", "1210", pinned = true, lastUsed = 300)
        MIGRATION_3_4_SQL.forEach { exec(it) }

        val fav = query("SELECT originId, destId, originName, sortOrder FROM favorites ORDER BY sortOrder")
        assertEquals(
            listOf(
                listOf("3370", "1210", "3370站", "0"),
                listOf("1000", "1210", "1000站", "1"),
                listOf("1210", "3370", "1210站", "2"),
            ),
            fav,
        )
        // 搜尋歷史原封不動
        assertEquals("4", query("SELECT COUNT(*) FROM history").single().single())
        // 常用車站表建立好（預設值由 App 第一次啟動寫入）
        assertEquals("0", query("SELECT COUNT(*) FROM favorite_stations").single().single())
    }

    @Test fun migrationWithoutPinnedRoutesCreatesEmptyTables() {
        history(1, "1210", "3370", pinned = false, lastUsed = 100)
        MIGRATION_3_4_SQL.forEach { exec(it) }
        assertEquals("0", query("SELECT COUNT(*) FROM favorites").single().single())
        // 唯一索引：同一條路線不能重複加入
        exec("INSERT INTO favorites (originId, originName, destId, destName, sortOrder) VALUES ('a','A','b','B',0)")
        val dup = runCatching { exec("INSERT INTO favorites (originId, originName, destId, destName, sortOrder) VALUES ('a','A','b','B',1)") }
        assertEquals(true, dup.isFailure)
    }

    @Test fun migration4To5PreservesFavoritesAddsWidgetRuleAndNewTables() {
        history(1, "1210", "3370", pinned = true, lastUsed = 300)
        history(2, "3370", "1210", pinned = true, lastUsed = 200)
        history(3, "1000", "3300", pinned = true, lastUsed = 100)
        MIGRATION_3_4_SQL.forEach { exec(it) }
        MIGRATION_4_5_SQL.forEach { exec(it) }

        val favs = query("SELECT originId, destId, widgetRule FROM favorites ORDER BY sortOrder")
        assertEquals(
            listOf(
                listOf("1210", "3370", "EVE_OF_HOLIDAY"),
                listOf("3370", "1210", "LAST_DAY_OF_HOLIDAY"),
                listOf("1000", "3300", "NONE"),
            ),
            favs,
        )

        // favorite_trains 唯一索引 (trainNo, originId, destId)
        exec("INSERT INTO favorite_trains (trainNo, typeName, originId, originName, destId, destName, sortOrder) VALUES ('2213','區間車','1210','新竹','3370','花壇',0)")
        val dupTrain = runCatching {
            exec("INSERT INTO favorite_trains (trainNo, typeName, originId, originName, destId, destName, sortOrder) VALUES ('2213','區間車','1210','新竹','3370','花壇',1)")
        }
        assertEquals(true, dupTrain.isFailure)

        // route_usage 主鍵 (dayType, originId, destId)
        exec("INSERT INTO route_usage (dayType, originId, originName, destId, destName, count, lastUsed) VALUES ('WORKDAY','1210','新竹','1000','臺北',3,1000)")
        assertEquals(listOf(listOf("WORKDAY", "1210", "1000", "3")), query("SELECT dayType, originId, destId, count FROM route_usage"))
    }
}
