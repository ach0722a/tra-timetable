package dev.railpal

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import dev.railpal.widget.WidgetLayoutMode
import dev.railpal.widget.WidgetLayoutSpec
import dev.railpal.widget.WidgetThemeColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WidgetLayoutSpecTest {

    @Test fun compact2x3NarrowSizeUsesTwoRowFocusedLayoutWithLargeFonts() {
        val spec = WidgetLayoutSpec.from(DpSize(140.dp, 220.dp))
        assertEquals(WidgetLayoutMode.COMPACT_2X3, spec.mode)
        assertFalse(spec.isWide)
        assertEquals(1, spec.maxRoutes)
        assertEquals(2, spec.maxRowsSingleRoute)
        assertEquals(1 to 2, spec.routeSlice(availableRoutes = 2))
        assertFalse(spec.inlineHeaderMeta)
        assertTrue(spec.showHeaderMetaRow)
        assertFalse(spec.inlineHeroArrival)
        assertFalse(spec.singleLineSecondary)
        assertTrue(spec.routeTitleSp >= 18)
        assertTrue(spec.heroDepSp in 22..24)
        assertTrue(spec.secondaryDepSp in 18..20)
        assertTrue(spec.statusSp >= 12)
    }

    @Test fun tallCompact2x3AllowsThreeCards() {
        val spec = WidgetLayoutSpec.from(175.dp, 275.dp)
        assertEquals(WidgetLayoutMode.COMPACT_2X3, spec.mode)
        assertFalse(spec.isWide)
        assertEquals(1, spec.maxRoutes)
        assertEquals(3, spec.maxRowsSingleRoute)
        assertEquals(1 to 3, spec.routeSlice(availableRoutes = 1))
    }

    @Test fun compact2x2HeroOnlyPreventsOverflow() {
        val spec = WidgetLayoutSpec.from(140.dp, 140.dp)
        assertEquals(WidgetLayoutMode.COMPACT_HERO, spec.mode)
        assertFalse(spec.isWide)
        assertEquals(1, spec.maxRoutes)
        assertEquals(1, spec.maxRowsSingleRoute)
        assertEquals(1 to 1, spec.routeSlice(availableRoutes = 2))
        assertFalse(spec.showHeaderMetaRow)
        assertTrue(spec.heroDepSp >= 22)
    }

    @Test fun wide4x3UsesExpandedSingleLineSecondaryCards() {
        val spec = WidgetLayoutSpec.from(300.dp, 220.dp)
        assertEquals(WidgetLayoutMode.WIDE, spec.mode)
        assertTrue(spec.isWide)
        assertEquals(1, spec.maxRoutes)
        assertEquals(3, spec.maxRowsSingleRoute)
        assertTrue(spec.inlineHeaderMeta)
        assertTrue(spec.inlineHeroArrival)
        assertTrue(spec.singleLineSecondary)
        assertTrue(spec.routeTitleSp >= 19)
        assertTrue(spec.heroDepSp >= 24)
        assertTrue(spec.statusSp >= 12)
    }

    @Test fun medium3x3KeepsTwoLineSecondaryCardsToAvoidCramping() {
        val spec = WidgetLayoutSpec.from(235.dp, 220.dp)
        assertEquals(WidgetLayoutMode.WIDE, spec.mode)
        assertTrue(spec.isWide)
        assertFalse(spec.singleLineSecondary)
        assertEquals(2, spec.maxRowsSingleRoute)
    }

    @Test fun wide4x4SupportsSecondRouteOrFourCards() {
        val spec = WidgetLayoutSpec.from(300.dp, 320.dp)
        assertEquals(WidgetLayoutMode.WIDE_EXPANDED, spec.mode)
        assertTrue(spec.isWide)
        assertEquals(2, spec.maxRoutes)
        // 單條路線最多 4 張卡
        assertEquals(1 to 4, spec.routeSlice(availableRoutes = 1))
        // 兩條符合規則的路線時顯示 2 條路線、各 2 張卡
        assertEquals(2 to 2, spec.routeSlice(availableRoutes = 2))
        assertTrue(spec.inlineHeaderMeta)
        assertTrue(spec.inlineHeroArrival)
        assertTrue(spec.singleLineSecondary)
    }

    @Test fun trainTypeLabelsColorsAndStatusFormatting() {
        assertEquals("自強3000", WidgetThemeColors.trainTypeLabel("自強(3000)"))
        assertEquals("自強3000", WidgetThemeColors.trainTypeLabel("自強(3000)(EMU3000 型電車)"))
        assertEquals("自強3000", WidgetThemeColors.trainTypeLabel("新自強"))
        assertEquals("自強", WidgetThemeColors.trainTypeLabel("自強(推拉式)"))
        assertEquals("自強", WidgetThemeColors.trainTypeLabel("自強(DMU3100 型柴聯)"))
        assertEquals("普悠瑪", WidgetThemeColors.trainTypeLabel("普悠瑪"))
        assertEquals("太魯閣", WidgetThemeColors.trainTypeLabel("太魯閣"))
        assertEquals("莒光", WidgetThemeColors.trainTypeLabel("莒光"))
        assertEquals("區間快", WidgetThemeColors.trainTypeLabel("區間快"))
        assertEquals("區間", WidgetThemeColors.trainTypeLabel("區間車"))

        assertEquals(WidgetThemeColors.trainExpress, WidgetThemeColors.trainTypeColor("自強"))
        assertEquals(WidgetThemeColors.trainEmu3000, WidgetThemeColors.trainTypeColor("自強3000"))
        assertEquals(WidgetThemeColors.trainEmu3000, WidgetThemeColors.trainTypeColor("自強(3000)"))
        assertEquals(WidgetThemeColors.trainEmu3000, WidgetThemeColors.trainTypeColor("新自強"))
        assertNotEquals(WidgetThemeColors.trainEmu3000, WidgetThemeColors.trainExpress)
        assertEquals(WidgetThemeColors.trainPuyuma, WidgetThemeColors.trainTypeColor("普悠瑪"))
        assertEquals(WidgetThemeColors.trainTaroko, WidgetThemeColors.trainTypeColor("太魯閣"))
        assertEquals(WidgetThemeColors.trainChukuang, WidgetThemeColors.trainTypeColor("莒光"))
        assertEquals(WidgetThemeColors.trainLocal, WidgetThemeColors.trainTypeColor("區間"))
        assertEquals(WidgetThemeColors.trainFastLocal, WidgetThemeColors.trainTypeColor("區間快"))

        assertEquals("尚無資料", WidgetThemeColors.statusText(null))
        assertEquals("準點", WidgetThemeColors.statusText(0))
        assertEquals("晚 3 分", WidgetThemeColors.statusText(3))
    }

    @Test fun routeWidgetInfoXmlDeclares2x3AndFreeResize() {
        val candidates = listOf(
            File("src/main/res/xml/route_widget_info.xml"),
            File("app/src/main/res/xml/route_widget_info.xml"),
        )
        val xmlFile = candidates.firstOrNull { it.exists() }
            ?: error("找不到 route_widget_info.xml（cwd=${File(".").absolutePath}）")
        val xml = xmlFile.readText(Charsets.UTF_8)

        assertTrue(xml.contains("""android:targetCellWidth="2""""))
        assertTrue(xml.contains("""android:targetCellHeight="3""""))
        assertTrue(xml.contains("""android:minWidth="110dp""""))
        assertTrue(xml.contains("""android:minHeight="170dp""""))
        assertTrue(xml.contains("""android:minResizeWidth="110dp""""))
        assertTrue(xml.contains("""android:minResizeHeight="110dp""""))
        assertTrue(xml.contains("""android:maxResizeWidth="560dp""""))
        assertTrue(xml.contains("""android:maxResizeHeight="560dp""""))
        assertTrue(xml.contains("""android:resizeMode="horizontal|vertical""""))
        assertTrue(xml.contains("""android:widgetCategory="home_screen""""))
        assertTrue(xml.contains("""android:previewLayout="@layout/widget_route_preview""""))
    }
}
