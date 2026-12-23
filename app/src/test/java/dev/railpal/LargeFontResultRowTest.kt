package dev.railpal

import dev.railpal.ui.ResultRowMetrics
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * I15：窄外螢幕 + 1.3 倍字體時，「已開出」「已過站」被切掉。
 * 中文字寬約等於字級，三個字需要 3 × statusSp × fontScale dp。
 */
class LargeFontResultRowTest {
    private fun statusFits(m: ResultRowMetrics, fontScale: Float): Boolean =
        !m.statusInline || 3 * m.statusSp * fontScale <= m.statusWidthDp

    @Test
    fun beforeFix_fixedStatusColumnTooNarrowAt130Percent() {
        // 修改前的欄寬（不看字體倍數）：42dp 放不下 3 × 12sp × 1.3 ≈ 47dp。
        val old = ResultRowMetrics.forWidth(330f)
        assertTrue(old.statusInline)
        assertFalse(3 * old.statusSp * 1.3f <= old.statusWidthDp)
    }

    @Test
    fun largeFontMovesStatusToSecondLine() {
        for (w in listOf(330f, 360f, 380f, 412f, 480f)) {
            val m = ResultRowMetrics.forWidth(w, 1.3f)
            assertTrue("寬 $w：狀態應放第二行或放得下", statusFits(m, 1.3f))
            assertFalse("寬 $w：1.3 倍字應改放第二行", m.statusInline)
            assertTrue("寬 $w：時間欄仍要有空間", w - m.fixedColumnsWidthDp >= 120)
        }
    }

    @Test
    fun normalFontAndWideScreenKeepOneLine() {
        for (w in listOf(330f, 380f, 412f)) assertTrue(ResultRowMetrics.forWidth(w, 1f).statusInline)
        assertTrue(ResultRowMetrics.forWidth(700f, 1.3f).statusInline)
    }
}
