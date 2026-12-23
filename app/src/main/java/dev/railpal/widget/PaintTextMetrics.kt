package dev.railpal.widget

import android.content.Context
import android.graphics.Typeface
import android.text.StaticLayout
import android.text.TextPaint
import android.util.TypedValue

/** 用手機目前的字體與字體大小實際量出文字尺寸（換字體、放大字體都準）。 */
class PaintTextMetrics(context: Context) : TextMetrics {
    private val display = context.resources.displayMetrics
    private val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }
    private val heights = HashMap<Float, Float>()

    private fun setSize(sp: Float) {
        paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, display)
    }

    /** 這個字級在目前系統字體大小下實際是幾 dp。 */
    fun sizeDp(sp: Float): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, display) / display.density

    override fun width(text: String, sp: Float): Float {
        setSize(sp)
        // 多留 2% 與 1dp：文字框會無條件進位，桌面也可能有細微差異
        return paint.measureText(text) / display.density * 1.02f + 1f
    }

    override fun lineHeight(sp: Float): Float = heights.getOrPut(sp) {
        setSize(sp)
        val sample = "車8→"
        StaticLayout.Builder.obtain(sample, 0, sample.length, paint, 10_000)
            .setIncludePad(true)
            .setUseLineSpacingFromFallbacks(true)
            .build().height / display.density
    }
}
