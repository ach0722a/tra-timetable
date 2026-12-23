package dev.railpal.widget

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import dev.railpal.domain.TrainClass
import dev.railpal.domain.normalizeTrainTypeName

/**
 * 桌面小工具依實際尺寸自動切換的版面等級。
 */
enum class WidgetLayoutMode {
    /** 極小高度（height < 165.dp，例如 2×2）：1 條路線 + 1 張超大字主角班次卡，不爆版不裁切。 */
    COMPACT_HERO,
    /** 精巧 2×3（窄版 width < 220.dp 且 height >= 165.dp）：1 條路線 + 2–3 張大字雙行班次卡。 */
    COMPACT_2X3,
    /** 寬版標準（width >= 220.dp 且 height < 260.dp，例如 3×3 / 4×3）：舒展寬版卡片，1 條路線 2–3 張卡。 */
    WIDE,
    /** 寬版大尺寸（width >= 220.dp 且 height >= 260.dp，例如 4×4）：高度充裕，可顯示第 2 條最愛路線或最多 4 張班次卡。 */
    WIDE_EXPANDED,
}

/**
 * 依 Glance `LocalSize` 計算出的純資料版面規格（供 Glance Widget、設定頁預覽與單元測試共用）。
 */
data class WidgetLayoutSpec(
    val mode: WidgetLayoutMode,
    val isWide: Boolean,
    val maxRoutes: Int,
    /** 僅有 1 條路線時最多顯示幾張班次卡。 */
    val maxRowsSingleRoute: Int,
    /** 顯示 2 條路線時，每條路線最多顯示幾張班次卡。 */
    val maxRowsPerRouteWhenMulti: Int,
    /** 標題路線名字級（sp）。 */
    val routeTitleSp: Int,
    /** 主角班次卡發車時間字級（sp）。 */
    val heroDepSp: Int,
    /** 主角班次卡抵達時間字級（sp）。 */
    val heroArrSp: Int,
    /** 次要班次卡發車時間字級（sp）。 */
    val secondaryDepSp: Int,
    /** 次要班次卡抵達時間字級（sp）。 */
    val secondaryArrSp: Int,
    /** 車次號字級（sp）。 */
    val trainNoSp: Int,
    /** 狀態膠囊字級（sp）。 */
    val statusSp: Int,
    /** 車種膠囊字級（sp）。 */
    val typeBadgeSp: Int,
    /** 寬版時放假狀態膠囊與路線名同列；窄版則放到第二列以免擠壓站名。 */
    val inlineHeaderMeta: Boolean,
    /** 是否顯示放假狀態與時間戳列；極小高度 2×2 省略以保留主角卡留白。 */
    val showHeaderMetaRow: Boolean,
    /** 主角卡是否將發車與抵達時間排在同一列（寬版 true，窄版 false 以維持 23sp 超大字體）。 */
    val inlineHeroArrival: Boolean,
    /** 次要卡是否採單行橫排（寬版 ≥ 280dp 為 true，較窄則採雙行大字卡）。 */
    val singleLineSecondary: Boolean,
    val outerPaddingDp: Int,
    val cardSpacingDp: Int,
    val heroVerticalPaddingDp: Int = 10,
    val secondaryVerticalPaddingDp: Int = 8,
) {
    /** 根據實際符合規則的路線數，回傳要顯示的路線數與每條路線顯示的班次卡上限。 */
    fun routeSlice(availableRoutes: Int): Pair<Int, Int> {
        val count = availableRoutes.coerceAtLeast(0).coerceAtMost(maxRoutes)
        val rows = if (count >= 2) maxRowsPerRouteWhenMulti else maxRowsSingleRoute
        return count to rows
    }

    /**
     * 路線標題字級：完整顯示路線（不出現「...」），站名較長時自動縮字，配合最多兩行。
     */
    fun titleSpFor(title: String): Int {
        val len = title.replace(" ", "").length
        val shrink = when {
            len <= 5 -> 0
            len <= 8 -> 2
            else -> 4
        }
        return (routeTitleSp - shrink).coerceAtLeast(13)
    }

    /**
     * 依班次卡高度挑出放得下的張數：轉乘卡多兩行（①② 兩段＋轉車站），
     * 窄版算 2 張份量、寬版算 1.5 張份量，至少保留 1 張，確保各尺寸都不被裁切。
     */
    fun fitRows(transferFlags: List<Boolean>, maxRows: Int): Int {
        if (transferFlags.isEmpty() || maxRows <= 0) return 0
        val transferCost = if (isWide) 1.5 else 2.0
        var used = 0.0
        var count = 0
        for (t in transferFlags) {
            val cost = if (t) transferCost else 1.0
            if (count > 0 && used + cost > maxRows + 1e-9) break
            used += cost
            count++
            if (used >= maxRows) break
        }
        return count
    }

    companion object {
        /** 右上角時間的文字：清楚標示是「更新時間」。 */
        fun updatedLabel(hhmm: String): String = if (hhmm.isBlank()) "" else "$hhmm 更新"

        const val WIDE_WIDTH_DP = 220f
        const val HERO_ONLY_HEIGHT_DP = 165f
        const val EXPANDED_HEIGHT_DP = 260f
        const val COMPACT_THREE_ROWS_HEIGHT_DP = 265f
        const val COMPACT_TALL_HEIGHT_DP = 310f
        const val WIDE_SINGLE_LINE_WIDTH_DP = 280f

        fun from(size: DpSize): WidgetLayoutSpec = from(size.width, size.height)

        fun from(width: Dp, height: Dp): WidgetLayoutSpec = from(width.value, height.value)

        fun from(widthDp: Float, heightDp: Float): WidgetLayoutSpec {
            val w = widthDp.coerceAtLeast(100f)
            val h = heightDp.coerceAtLeast(100f)

            // 1. 極小高度（如拉扁到 2×2，height < 165dp）：單張主角大字卡，絕不爆版不裁切
            if (h < HERO_ONLY_HEIGHT_DP) {
                val wide = w >= WIDE_WIDTH_DP
                return WidgetLayoutSpec(
                    mode = WidgetLayoutMode.COMPACT_HERO,
                    isWide = wide,
                    maxRoutes = 1,
                    maxRowsSingleRoute = 1,
                    maxRowsPerRouteWhenMulti = 1,
                    routeTitleSp = if (wide) 19 else 18,
                    heroDepSp = if (wide) 24 else 23,
                    heroArrSp = if (wide) 15 else 14,
                    secondaryDepSp = 18,
                    secondaryArrSp = 13,
                    trainNoSp = 14,
                    statusSp = 12,
                    typeBadgeSp = 11,
                    inlineHeaderMeta = wide,
                    showHeaderMetaRow = wide,
                    inlineHeroArrival = wide,
                    singleLineSecondary = false,
                    outerPaddingDp = if (wide) 12 else 10,
                    cardSpacingDp = 6,
                    heroVerticalPaddingDp = 8,
                    secondaryVerticalPaddingDp = 7,
                )
            }

            // 2. 精巧 2×3 窄版（width < 220dp 且 height >= 165dp）
            if (w < WIDE_WIDTH_DP) {
                val maxRows = if (h >= COMPACT_THREE_ROWS_HEIGHT_DP) 3 else 2
                val tall = h >= COMPACT_TALL_HEIGHT_DP
                return WidgetLayoutSpec(
                    mode = WidgetLayoutMode.COMPACT_2X3,
                    isWide = false,
                    maxRoutes = 1,
                    maxRowsSingleRoute = maxRows,
                    maxRowsPerRouteWhenMulti = maxRows,
                    routeTitleSp = 18,
                    heroDepSp = 23,
                    heroArrSp = 14,
                    secondaryDepSp = 19,
                    secondaryArrSp = 13,
                    trainNoSp = 14,
                    statusSp = 12,
                    typeBadgeSp = 11,
                    inlineHeaderMeta = false,
                    showHeaderMetaRow = true,
                    inlineHeroArrival = false,
                    singleLineSecondary = false,
                    outerPaddingDp = if (tall) 12 else 10,
                    cardSpacingDp = when {
                        tall -> 9
                        maxRows >= 3 -> 6
                        else -> 8
                    },
                    heroVerticalPaddingDp = if (tall) 11 else 8,
                    secondaryVerticalPaddingDp = if (tall) 10 else 7,
                )
            }

            // 3. 寬版大尺寸（width >= 220dp 且 height >= 260dp，例如 4×4）
            if (h >= EXPANDED_HEIGHT_DP) {
                val singleLineSec = w >= WIDE_SINGLE_LINE_WIDTH_DP
                val rowsSingle = if (h >= 300f) 4 else 3
                return WidgetLayoutSpec(
                    mode = WidgetLayoutMode.WIDE_EXPANDED,
                    isWide = true,
                    maxRoutes = 2,
                    maxRowsSingleRoute = rowsSingle,
                    maxRowsPerRouteWhenMulti = 2,
                    routeTitleSp = 19,
                    heroDepSp = 24,
                    heroArrSp = 15,
                    secondaryDepSp = 19,
                    secondaryArrSp = 14,
                    trainNoSp = 14,
                    statusSp = 13,
                    typeBadgeSp = 11,
                    inlineHeaderMeta = true,
                    showHeaderMetaRow = true,
                    inlineHeroArrival = true,
                    singleLineSecondary = singleLineSec,
                    outerPaddingDp = 14,
                    cardSpacingDp = 8,
                )
            }

            // 4. 寬版標準（width >= 220dp 且 165dp <= height < 260dp，例如 3×3 / 4×3）
            val singleLineSec = w >= WIDE_SINGLE_LINE_WIDTH_DP
            val maxRows = if (singleLineSec && h >= 210f) 3 else if (h >= 240f) 3 else 2
            return WidgetLayoutSpec(
                mode = WidgetLayoutMode.WIDE,
                isWide = true,
                maxRoutes = 1,
                maxRowsSingleRoute = maxRows,
                maxRowsPerRouteWhenMulti = maxRows,
                routeTitleSp = 19,
                heroDepSp = 24,
                heroArrSp = 15,
                secondaryDepSp = 19,
                secondaryArrSp = 14,
                trainNoSp = 14,
                statusSp = 13,
                typeBadgeSp = 11,
                inlineHeaderMeta = true,
                showHeaderMetaRow = true,
                inlineHeroArrival = true,
                singleLineSecondary = singleLineSec,
                outerPaddingDp = 12,
                cardSpacingDp = 6,
            )
        }
    }
}

/**
 * 桌面小工具與設定頁預覽共用的現代色彩系統（日／夜成對定義，確保深淺色模式高對比清晰易讀）。
 */
object WidgetThemeColors {
    // 外框底色
    val containerDay = Color(0xFFF2F7F8)
    val containerNight = Color(0xFF131B20)

    // 班次浮動卡底色
    val cardDay = Color(0xFFFFFFFF)
    val cardNight = Color(0xFF1C272E)

    // 主角卡／最愛車次卡高亮底色
    val heroCardDay = Color(0xFFE6F6F8)
    val heroCardNight = Color(0xFF16333A)

    // 主色（青綠）
    val accentDay = Color(0xFF0E8A9E)
    val accentNight = Color(0xFF4FD1E5)

    // 主／次要文字
    val textPrimaryDay = Color(0xFF111827)
    val textPrimaryNight = Color(0xFFF3F6F8)
    val textSecondaryDay = Color(0xFF52606D)
    val textSecondaryNight = Color(0xFF9AA8B2)

    // 放假標籤膠囊底色
    val tagBgDay = Color(0xFFDDF1F4)
    val tagBgNight = Color(0xFF183840)

    // 搭乘中醒目青綠膠囊（搭配純白粗體字，對比度 ≥ 4.5:1）
    val ridingBadgeBgDay = Color(0xFF0B7D8F)
    val ridingBadgeBgNight = Color(0xFF1294A8)

    // 右上角圓形重整鈕底色
    val refreshBgDay = Color(0xFFE2EEF0)
    val refreshBgNight = Color(0xFF22313A)

    // 轉乘膠囊
    val transferBgDay = Color(0xFFECEFF2)
    val transferBgNight = Color(0xFF283741)
    val transferTextDay = Color(0xFF475569)
    val transferTextNight = Color(0xFFCBD5E1)

    // 最愛車次星號
    val starDay = Color(0xFFD97706)
    val starNight = Color(0xFFFBBF24)

    // 狀態膠囊：準點
    val onTimeBgDay = Color(0xFFDFF5EA)
    val onTimeBgNight = Color(0xFF153B2B)
    val onTimeTextDay = Color(0xFF127A48)
    val onTimeTextNight = Color(0xFF5EE2A0)

    // 狀態膠囊：誤點
    val lateBgDay = Color(0xFFFCE4E4)
    val lateBgNight = Color(0xFF441C1E)
    val lateTextDay = Color(0xFFC62828)
    val lateTextNight = Color(0xFFFF8A8A)

    // 行事曆預訂「即將搭乘」膠囊與「未付款」極簡標示（高對比）
    val bookingBadgeBgDay = Color(0xFF0E7490)
    val bookingBadgeBgNight = Color(0xFF1589A3)
    val unpaidBgDay = Color(0xFFFFEDD5)
    val unpaidBgNight = Color(0xFF4A2008)
    val unpaidTextDay = Color(0xFF9A3412)
    val unpaidTextNight = Color(0xFFFDBA74)

    // 車種膠囊配色（白字粗體膠囊，對比度皆 ≥ 4.5:1，與全 App RailColors 一致）
    val trainEmu3000 = Color(0xFF6D28D9)       // 自強3000（專屬靛紫）
    val trainExpress = Color(0xFFC62828)       // 自強（暖紅）
    val trainPuyuma = Color(0xFFAD1457)        // 普悠瑪（深緋紅）
    val trainTaroko = Color(0xFFB83B1D)        // 太魯閣（橘赤）
    val trainChukuang = Color(0xFFB45309)      // 莒光（琥珀橘）
    val trainFastLocal = Color(0xFF1557B0)     // 區間快（深鈷藍）
    val trainLocal = Color(0xFF1D6FD6)         // 區間（藍）
    val trainOther = Color(0xFF475569)         // 其他

    /** 依台鐵車種名稱正規化精簡標籤（與全 App 一致：EMU3000 一律顯示「自強3000」、一般自強顯示「自強」）。 */
    fun trainTypeLabel(rawType: String): String = normalizeTrainTypeName(rawType)

    /** 依台鐵車種回傳高識別度膠囊底色（白字對比皆 ≥ 4.5:1）。 */
    fun trainTypeColor(rawType: String): Color = when (TrainClass.from(rawType)) {
        TrainClass.TZE_CHIANG_3000 -> trainEmu3000
        TrainClass.TZE_CHIANG -> trainExpress
        TrainClass.PUYUMA -> trainPuyuma
        TrainClass.TAROKO -> trainTaroko
        TrainClass.CHUKUANG -> trainChukuang
        TrainClass.FAST_LOCAL -> trainFastLocal
        TrainClass.LOCAL -> trainLocal
        TrainClass.OTHER -> trainOther
    }

    /** 格式化準點／誤點狀態文字；沒有即時資料（null）寫「尚無資料」，不再當成準點（審查 I2）。 */
    fun statusText(delayMinutes: Int?): String = when {
        delayMinutes == null -> dev.railpal.domain.LiveRules.NO_DATA_SHORT
        delayMinutes <= 0 -> "準點"
        else -> "晚 ${delayMinutes} 分"
    }
}
