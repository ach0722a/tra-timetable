package dev.railpal.widget

/**
 * 車票／搭乘中小工具的版面規劃（純 Kotlin，不碰 Glance，可直接單元測試）。
 *
 * 規則：先量再排。每一列都用實際字寬確認放得下才會採用，放不下就換下一種排法；
 * 整張卡高度超過時改用更精簡的版本。畫面只照規劃結果畫，不會再有「排上去才被切成…」的情況。
 *
 * 取捨順序：訂票代碼、更新時間、查看詳情 → 倒數與標籤 → 卡片留白 → 字級。座位永遠完整保留。
 */

/** 量文字用的尺（單位 dp，已含系統字體大小）。 */
interface TextMetrics {
    fun width(text: String, sp: Float): Float
    fun lineHeight(sp: Float): Float
}

/** 估算用的尺：字寬刻意抓寬一點，供單元測試使用。 */
class EstimatedTextMetrics(private val fontScale: Float = 1f) : TextMetrics {
    override fun width(text: String, sp: Float): Float = text.sumOf { em(it) }.toFloat() * sp * fontScale

    override fun lineHeight(sp: Float): Float = sp * fontScale * 1.45f

    private fun em(c: Char): Double = when {
        c == ' ' || c == ':' || c == '·' || c == '.' -> 0.32
        c in '0'..'9' -> 0.61
        c.code < 0x80 -> 0.70
        else -> 1.0
    }
}

enum class PlanStyle(
    /** 有底色的小標籤左右／上下留白（dp）。 */
    val padH: Int = 0,
    val padV: Int = 0,
) {
    PRIMARY, SECONDARY, ACCENT, LATE,
    SEAT(6, 2),
    TRAIN_TYPE(5, 1),
    STATUS_OK(6, 2),
    STATUS_LATE(6, 2),
    UNPAID(6, 2),
    BADGE(8, 2),
    CONNECTOR(8, 2),
    REFRESH,
}

/** 一列裡的一小段文字。[end] 之後（含）的段落靠右。 */
data class PlanSeg(
    val text: String,
    val sp: Float,
    val style: PlanStyle,
    val gapDp: Int = 0,
    val end: Boolean = false,
    val minSp: Float = 10f,
)

data class PlanRow(val segs: List<PlanSeg>, val centered: Boolean = false) {
    val text: String get() = segs.joinToString(" ") { it.text }
}

enum class BlockStyle { PLAIN, HERO, CARD }

data class PlanBlock(
    val style: BlockStyle,
    val rows: List<PlanRow>,
    val gapTopDp: Int,
    val padHDp: Int = 0,
    val padVDp: Int = 0,
    val rowGapDp: Int = 0,
)

data class WidgetPlan(
    val outerPaddingDp: Int,
    val blocks: List<PlanBlock>,
    /** 每一列都確實放得下，且總高度不超過小工具。 */
    val fits: Boolean,
) {
    val rows: List<PlanRow> get() = blocks.flatMap { it.rows }
    val segs: List<PlanSeg> get() = rows.flatMap { it.segs }
}

/** 車票一段。 */
data class TicketLeg(
    val trainType: String,
    val trainNo: String,
    val from: String,
    val to: String,
    val dep: String,
    val arr: String,
    val scheduledArr: String,
    val delay: Int?,
    val seat: String?,
) {
    val delayed: Boolean get() = delay != null && delay > 0
}

/** 車票小工具要放的內容（已付款車票與付款提醒共用）。 */
data class TicketContent(
    val badge: String,
    val longDate: String?,
    val shortDate: String?,
    val countdown: String?,
    val bookingCode: String,
    val updated: String,
    val legs: List<TicketLeg>,
    val transfers: List<String> = emptyList(),
    val unpaid: Boolean = false,
)

object TicketWidgetPlanner {
    const val REFRESH_DP = 26
    private const val WIDE_DP = 220f
    private const val END_GAP_DP = 6

    /** 量測誤差的保險。 */
    private const val HEIGHT_SLACK_DP = 2f

    fun of(card: WidgetPaidBookingCard, updated: String) = TicketContent(
        badge = "已付款車票",
        longDate = card.dateLabel,
        shortDate = card.shortDateLabel,
        countdown = card.countdownText,
        bookingCode = card.bookingCode,
        updated = updated,
        legs = card.legs.map {
            TicketLeg(
                it.trainType, it.trainNo, it.from, it.to, it.depTime, it.estimatedArr, it.scheduledArr,
                it.delayMinutes, it.seat?.trim()?.ifEmpty { null },
            )
        },
        transfers = card.transferSummaries,
    )

    fun of(card: WidgetBookingCard, updated: String) = TicketContent(
        badge = card.dayBadge,
        longDate = null,
        shortDate = null,
        countdown = null,
        bookingCode = card.bookingCode,
        updated = updated,
        legs = listOf(
            TicketLeg(
                card.trainType, card.trainNo, card.originName, card.destName, card.depTime,
                card.estimatedArr, card.scheduledArr, card.delayMinutes, null,
            ),
        ),
        unpaid = card.unpaid,
    )

    fun ticket(t: TicketContent, widthDp: Float, heightDp: Float, metrics: TextMetrics): WidgetPlan =
        firstFitting(TICKET_LEVELS, widthDp, heightDp, metrics) {
            if (t.legs.size > 1) transferTicket(t) else singleTicket(t)
        }

    fun riding(
        r: WidgetRidingCard,
        updated: String,
        mock: Boolean,
        widthDp: Float,
        heightDp: Float,
        metrics: TextMetrics,
    ): WidgetPlan = firstFitting(RIDING_LEVELS, widthDp, heightDp, metrics) { ridingCard(r, updated, mock) }

    /** 列寬（dp），與畫面實際畫法一致。 */
    fun rowWidth(row: PlanRow, m: TextMetrics): Float {
        var sum = if (row.segs.any { it.end }) END_GAP_DP.toFloat() else 0f
        for (s in row.segs) {
            sum += s.gapDp + if (s.style == PlanStyle.REFRESH) REFRESH_DP.toFloat() else m.width(s.text, s.sp) + 2 * s.style.padH
        }
        return sum
    }

    fun rowHeight(row: PlanRow, m: TextMetrics): Float = row.segs.maxOf { s ->
        if (s.style == PlanStyle.REFRESH) REFRESH_DP.toFloat() else m.lineHeight(s.sp) + 2 * s.style.padV
    }

    fun planHeight(plan: WidgetPlan, m: TextMetrics): Float {
        var sum = 2f * plan.outerPaddingDp
        for (b in plan.blocks) {
            sum += b.gapTopDp + 2 * b.padVDp + (b.rows.size - 1) * b.rowGapDp
            for (r in b.rows) sum += rowHeight(r, m)
        }
        return sum
    }

    // ---- 精簡程度 ----

    private enum class Header { FULL, SLIM, MERGED, NONE, GONE }
    private enum class Body { RICH, COMPACT, MINI }
    private enum class Extra { FOOTER, INLINE, NONE }

    private class Level(
        val header: Header,
        val body: Body,
        val extra: Extra,
        val shrinks: List<Float> = listOf(1f, 0.93f),
        /** 最後手段：連轉乘說明、車種、誤點標籤都可以拿掉，只保住座位、車次、時間。 */
        val bare: Boolean = false,
        /** 比最小尺寸還擠的極端情況：只列各段車次與座位。 */
        val seatsOnly: Boolean = false,
    ) {
        val lean: Boolean get() = body == Body.MINI
    }

    private val SMALLER = listOf(1f, 0.93f, 0.86f)
    private val SMALLEST = listOf(1f, 0.93f, 0.86f, 0.8f, 0.74f, 0.68f)

    private val TICKET_LEVELS = listOf(
        Level(Header.FULL, Body.RICH, Extra.FOOTER),
        Level(Header.FULL, Body.RICH, Extra.INLINE),
        Level(Header.FULL, Body.COMPACT, Extra.INLINE),
        Level(Header.SLIM, Body.COMPACT, Extra.INLINE, SMALLER),
        Level(Header.MERGED, Body.COMPACT, Extra.NONE, SMALLER),
        Level(Header.MERGED, Body.MINI, Extra.NONE, SMALLER),
        Level(Header.MERGED, Body.MINI, Extra.NONE, SMALLEST, bare = true),
        Level(Header.NONE, Body.MINI, Extra.NONE, SMALLEST, bare = true),
        Level(Header.GONE, Body.MINI, Extra.NONE, SMALLEST, bare = true),
        Level(Header.GONE, Body.MINI, Extra.NONE, SMALLEST, bare = true, seatsOnly = true),
    )

    private val RIDING_LEVELS = listOf(
        Level(Header.FULL, Body.RICH, Extra.FOOTER),
        Level(Header.FULL, Body.RICH, Extra.NONE),
        Level(Header.FULL, Body.COMPACT, Extra.NONE, SMALLER),
        Level(Header.SLIM, Body.COMPACT, Extra.NONE, SMALLER),
        Level(Header.SLIM, Body.MINI, Extra.NONE, SMALLER),
        Level(Header.NONE, Body.MINI, Extra.NONE, SMALLER),
        Level(Header.NONE, Body.MINI, Extra.NONE, SMALLEST, bare = true),
    )

    /** 從最完整的版本開始試，第一個整張放得下的就用它。 */
    private fun firstFitting(
        levels: List<Level>,
        w: Float,
        h: Float,
        m: TextMetrics,
        build: Builder.() -> Unit,
    ): WidgetPlan {
        var last: WidgetPlan? = null
        for (level in levels) for (shrink in level.shrinks) {
            val plan = Builder(level, shrink, w, h, m).apply(build).finish()
            if (plan.fits) return plan
            last = plan
        }
        return last!!
    }

    // ---- 排版工具 ----

    private fun seg(
        text: String,
        sp: Int,
        style: PlanStyle = PlanStyle.PRIMARY,
        gap: Int = 0,
        end: Boolean = false,
        min: Int = 11,
    ) = PlanSeg(text, sp.toFloat(), style, gap, end, min.toFloat())

    private val refresh = PlanSeg("", 0f, PlanStyle.REFRESH, end = true)

    private class Builder(val level: Level, val shrink: Float, w: Float, val h: Float, val m: TextMetrics) {
        val wide = w >= WIDE_DP
        val compact = level.body == Body.COMPACT
        val outer = if (level.lean) 8 else if (wide) 12 else 10
        val inner = w - 2 * outer
        val cardPadH = if (level.lean) 0 else if (wide) 12 else 9
        val cardPadV = if (level.lean) 0 else if (compact) 7 else if (wide) 10 else 8
        val cardWidth = inner - 2 * cardPadH
        val rowGap = if (level.lean) 1 else if (compact) 3 else 5
        val blockGap = if (level.lean) 2 else if (compact) 5 else 7
        val blocks = mutableListOf<PlanBlock>()
        var ok = true

        /** 依序試每一種排法，回傳第一個每列都放得下的；先求不縮字，再允許縮到各段最小字級。 */
        fun pickFrom(width: Float, options: List<List<List<PlanSeg>>>): List<PlanRow> {
            val floors = if (level.bare) floatArrayOf(0.3f) else floatArrayOf(0.92f, 0.3f)
            for (floor in floors) for (option in options) {
                val rows = option.mapNotNull { fit(it, width, floor) }
                if (rows.size == option.size) return rows
            }
            ok = false
            return options.last().map { segs -> PlanRow(segs.map { it.copy(sp = minSp(it)) }) }
        }

        fun pick(width: Float, vararg options: List<List<PlanSeg>>): List<PlanRow> = pickFrom(width, options.toList())

        private fun minSp(s: PlanSeg) = if (level.lean) minOf(s.minSp, 10f) else s.minSp

        private fun fit(segs: List<PlanSeg>, width: Float, floor: Float): PlanRow? {
            var k = 1f
            while (k >= floor) {
                val row = PlanRow(
                    segs.map { s ->
                        if (s.style == PlanStyle.REFRESH) s else s.copy(sp = (s.sp * shrink * k).coerceAtLeast(minOf(minSp(s), s.sp)))
                    },
                )
                if (rowWidth(row, m) <= width) return row
                k -= 0.04f
            }
            return null
        }

        fun block(style: BlockStyle, rows: List<PlanRow>, gap: Int = blockGap) {
            if (rows.isEmpty()) return
            val card = style != BlockStyle.PLAIN && !level.lean
            blocks += PlanBlock(
                style = if (card) style else BlockStyle.PLAIN,
                rows = rows,
                gapTopDp = if (blocks.isEmpty()) 0 else gap,
                padHDp = if (card) cardPadH else 0,
                padVDp = if (card) cardPadV else 0,
                rowGapDp = rowGap,
            )
        }

        fun finish(): WidgetPlan {
            val plan = WidgetPlan(outer, blocks.toList(), fits = false)
            return plan.copy(fits = ok && planHeight(plan, m) <= h - HEIGHT_SLACK_DP)
        }
    }

    // ---- 共用列 ----

    private fun Builder.header(t: TicketContent) {
        val badge = seg(t.badge, if (wide) 12 else 11, PlanStyle.BADGE, min = 10)
        when (level.header) {
            Header.FULL -> block(
                BlockStyle.PLAIN,
                pickFrom(
                    inner,
                    buildList {
                        if (wide && t.longDate != null && t.shortDate != null && t.countdown != null) {
                            for (date in listOf(t.longDate, t.shortDate)) {
                                add(listOf(listOf(badge, seg(date, 12, PlanStyle.SECONDARY, 6), seg(t.countdown, 13, PlanStyle.ACCENT, 6), refresh)))
                            }
                        }
                        val second = if (t.countdown != null) listOf(listOf(seg(t.countdown, 14, PlanStyle.ACCENT))) else emptyList()
                        if (t.shortDate != null) {
                            add(listOf(listOf(badge, seg(t.shortDate, 11, PlanStyle.SECONDARY, end = true), refresh.copy(gapDp = 5))) + second)
                        }
                        add(listOf(listOf(badge, refresh)) + second)
                    },
                ),
            )
            Header.SLIM -> block(
                BlockStyle.PLAIN,
                if (t.countdown == null || t.shortDate == null) {
                    pick(inner, listOf(listOf(badge, refresh)))
                } else {
                    val countdown = seg(t.countdown, 14, PlanStyle.ACCENT)
                    pick(
                        inner,
                        listOf(listOf(countdown, seg(t.shortDate, 11, PlanStyle.SECONDARY, 6), refresh)),
                        listOf(listOf(countdown, refresh)),
                    )
                },
            )
            Header.MERGED -> title(t, listOf(refresh))
            Header.NONE -> title(t, emptyList())
            Header.GONE -> Unit
        }
    }

    /** 起訖站：先縮成緊湊寫法，再不行就分兩列，站名不截斷。 */
    private fun Builder.title(t: TicketContent, tail: List<PlanSeg>) {
        val o = t.legs.first().from
        val d = t.legs.last().to
        val sp = if (level.lean) 15 else if (wide) 19 else 17
        val end = if (t.unpaid) {
            listOf(seg("未付款", 11, PlanStyle.UNPAID, end = true, min = 10)) + tail.map { it.copy(gapDp = 5) }
        } else tail
        block(
            BlockStyle.PLAIN,
            pick(
                inner,
                listOf(listOf(seg("$o → $d", sp, min = 13)) + end),
                listOf(listOf(seg("$o→$d", sp, min = 12)) + end),
                listOf(listOf(seg(o, sp, min = 12)) + end, listOf(seg("→ $d", sp, min = 12))),
                listOf(listOf(seg(o, sp, min = 12)) + tail, listOf(seg("→$d", sp, min = 12))) +
                    if (level.bare || !t.unpaid) emptyList() else listOf(listOf(seg("未付款", 11, PlanStyle.UNPAID, min = 10))),
            ),
            gap = if (level.lean) 0 else 5,
        )
    }

    private fun status(delay: Int?, sp: Int): List<PlanSeg> = if (delay == null) emptyList() else listOf(
        seg(
            WidgetThemeColors.statusText(delay), sp,
            if (delay > 0) PlanStyle.STATUS_LATE else PlanStyle.STATUS_OK, end = true, min = 10,
        ),
    )

    /** 車種和車次連同列都放不下時：分兩列；最後手段只留車次。 */
    private fun Builder.splitId(type: PlanSeg, no: PlanSeg): List<List<PlanSeg>> =
        if (level.bare) listOf(listOf(no.copy(gapDp = 0))) else listOf(listOf(type), listOf(no.copy(gapDp = 0)))

    /** 車種＋車次＋座位。座位一定完整：同列放不下就自己一列，最後才省略「座位」兩個字。 */
    private fun Builder.identity(leg: TicketLeg, tail: PlanSeg?): List<PlanRow> {
        val sp = if (wide) 15 else 14
        val id = listOf(
            seg(leg.trainType, if (wide) 12 else 11, PlanStyle.TRAIN_TYPE, min = 10),
            seg(leg.trainNo, sp, gap = 5, min = 12),
        )
        if (leg.seat == null) {
            return pickFrom(cardWidth, buildList { if (tail != null) add(listOf(id + tail)); add(listOf(id)); add(splitId(id[0], id[1])) })
        }
        val labeled = seg("座位 ${leg.seat}", sp, PlanStyle.SEAT, min = 12)
        val bare = seg(leg.seat, sp, PlanStyle.SEAT, min = 11)
        return pickFrom(
            cardWidth,
            buildList {
                if (tail != null) add(listOf(id + labeled.copy(gapDp = 8) + tail))
                add(listOf(id + labeled.copy(gapDp = 8)))
                if (level.body != Body.RICH) add(listOf(id + bare.copy(gapDp = 6)))
                if (tail != null) add(listOf(id, listOf(labeled, tail)))
                add(listOf(id, listOf(labeled)))
                add(listOf(id, listOf(bare)))
                add(splitId(id[0], id[1]) + listOf(listOf(bare)))
            },
        )
    }

    /** 發車 → 抵達。誤點時抵達用紅字；空間不夠先拿掉「預計」與誤點標籤。 */
    private fun Builder.times(leg: TicketLeg, status: List<PlanSeg>, big: Boolean): List<PlanRow> {
        val arrStyle = if (leg.delayed) PlanStyle.LATE else PlanStyle.SECONDARY
        val arr = if (leg.delayed) "→ 預計 ${leg.arr}" else "→ ${leg.arr}"
        if (big) {
            val dep = seg(leg.dep, if (wide) 24 else 23, min = 18)
            val below = listOf(seg(arr, if (wide) 15 else 14, arrStyle, min = 12))
            return pickFrom(
                cardWidth,
                buildList {
                    if (wide) add(listOf(listOf(dep, seg(arr, 16, arrStyle, 5, min = 14)) + status))
                    add(listOf(listOf(dep) + status, below))
                    add(listOf(listOf(dep), below))
                },
            )
        }
        val sp = if (level.lean) 15 else 18
        val dep = seg(leg.dep, sp, min = 11)
        return pick(
            cardWidth,
            listOf(listOf(dep, seg(arr, sp, arrStyle, 4)) + status),
            listOf(listOf(dep, seg("→ ${leg.arr}", sp, arrStyle, 4)) + status),
            listOf(listOf(dep, seg("→${leg.arr}", sp, arrStyle, 1))),
        )
    }

    private fun Builder.footer(t: TicketContent) {
        if (level.extra != Extra.FOOTER) return
        val code = seg("訂票 ${t.bookingCode}", 12)
        val hint = if (wide) "點擊查看詳情 ›" else WidgetLayoutSpec.updatedLabel(t.updated)
        block(
            BlockStyle.CARD,
            pick(
                cardWidth,
                listOf(listOf(code, seg(hint, 11, PlanStyle.SECONDARY, end = true, min = 10))),
                listOf(listOf(code)),
            ),
        )
    }

    /** 沒有底部訂票列時，有空位才把代碼放在車次列尾端；同一張卡只會出現一次。 */
    private fun Builder.inlineCode(t: TicketContent): PlanSeg? =
        if (level.extra == Extra.INLINE && wide) seg("訂票 ${t.bookingCode}", 11, PlanStyle.SECONDARY, end = true) else null

    // ---- 單段 ----

    private fun Builder.singleTicket(t: TicketContent) {
        val leg = t.legs.first()
        header(t)
        if (level.header == Header.FULL || level.header == Header.SLIM) title(t, emptyList())
        val scheduled = if (leg.delayed && leg.scheduledArr != leg.arr && wide && level.extra == Extra.FOOTER) {
            seg("原表定 ${leg.scheduledArr}", 11, PlanStyle.SECONDARY, end = true)
        } else null
        block(
            BlockStyle.HERO,
            times(leg, status(leg.delay, 12), big = level.body == Body.RICH) + identity(leg, scheduled ?: inlineCode(t)),
        )
        footer(t)
    }

    // ---- 轉乘 ----

    private fun Builder.transferTicket(t: TicketContent) {
        header(t)
        when (level.body) {
            Body.RICH -> t.legs.forEachIndexed { i, leg ->
                if (i > 0) connector(t, i)
                val last = i == t.legs.lastIndex
                block(
                    if (leg.seat != null || last) BlockStyle.HERO else BlockStyle.CARD,
                    identity(leg, if (last) inlineCode(t) else null) + routeAndTime(leg),
                )
            }
            Body.COMPACT -> block(
                BlockStyle.HERO,
                t.legs.flatMapIndexed { i, leg -> transferNote(t, i) + identity(leg, null) + routeAndTime(leg) },
            )
            Body.MINI -> block(
                BlockStyle.PLAIN,
                (if (level.seatsOnly) emptyList() else times(t.legs.last().copy(dep = t.legs.first().dep), emptyList(), big = false)) +
                    t.legs.flatMapIndexed { i, leg -> transferNote(t, i) + miniLeg(leg) },
            )
        }
        footer(t)
    }

    private fun Builder.connector(t: TicketContent, i: Int) {
        val text = t.transfers.getOrNull(i - 1)?.takeIf { it.isNotBlank() } ?: return
        val rows = pick(inner, listOf(listOf(seg("↓ $text", 12, PlanStyle.CONNECTOR, min = 10))))
        block(BlockStyle.PLAIN, rows.map { it.copy(centered = true) }, gap = 5)
    }

    private fun Builder.transferNote(t: TicketContent, i: Int): List<PlanRow> {
        val text = t.transfers.getOrNull(i - 1)?.takeIf { it.isNotBlank() && !level.bare } ?: return emptyList()
        return pick(cardWidth, listOf(listOf(seg("↓ $text", 12, PlanStyle.ACCENT, min = 10))))
    }

    private fun Builder.routeAndTime(leg: TicketLeg): List<PlanRow> {
        val timeStyle = if (leg.delayed) PlanStyle.LATE else PlanStyle.PRIMARY
        val sp = if (level.body == Body.RICH) 16 else 14
        val time = seg(if (leg.delayed) "${leg.dep} → 預計 ${leg.arr}" else "${leg.dep} → ${leg.arr}", sp, timeStyle, min = 13)
        val tight = seg("${leg.dep}→${leg.arr}", sp, timeStyle)
        val route = seg("${leg.from}→${leg.to}", sp - 1)
        val late = if (leg.delayed) status(leg.delay, 11) else emptyList()
        return pick(
            cardWidth,
            listOf(listOf(route, time.copy(gapDp = 8)) + late),
            listOf(listOf(route, tight.copy(gapDp = 8)) + late),
            listOf(listOf(route), listOf(time) + late),
            listOf(listOf(route), listOf(tight) + late),
            listOf(listOf(route), listOf(tight)),
            listOf(listOf(seg(leg.from, sp - 1)), listOf(seg("→${leg.to}", sp - 1)), listOf(tight)),
        )
    }

    /** 最小版的一段：車種車次＋座位擠一列，放不下先拿掉車種，再不行分兩列。 */
    private fun Builder.miniLeg(leg: TicketLeg): List<PlanRow> {
        val type = seg(leg.trainType, 11, PlanStyle.TRAIN_TYPE, min = 9)
        val no = seg(leg.trainNo, 13, min = 10)
        val id = listOf(type, no.copy(gapDp = 4))
        if (leg.seat == null) return pick(cardWidth, listOf(id), splitId(type, no))
        val seat = seg(leg.seat, 13, PlanStyle.SEAT, min = 10)
        return pick(
            cardWidth,
            listOf(id + seat.copy(gapDp = 5)),
            listOf(listOf(no, seat.copy(gapDp = 5))),
            listOf(id, listOf(seat)),
            splitId(type, no) + listOf(listOf(seat)),
        )
    }

    // ---- 搭乘中 ----

    private fun Builder.ridingCard(r: WidgetRidingCard, updated: String, mock: Boolean) {
        val rich = level.body == Body.RICH
        val extras = level.extra == Extra.FOOTER
        val badge = seg("搭乘中", if (wide) 12 else 11, PlanStyle.BADGE, min = 10)
        val refreshEnd = refresh.copy(gapDp = 6)
        val updatedSeg = seg(WidgetLayoutSpec.updatedLabel(updated), 11, PlanStyle.SECONDARY, end = true)
        when (level.header) {
            Header.FULL -> block(
                BlockStyle.PLAIN,
                pickFrom(
                    inner,
                    buildList {
                        if (mock && wide) add(listOf(listOf(badge.copy(text = "搭乘中 · 示範"), updatedSeg, refreshEnd)))
                        add(listOf(listOf(badge, updatedSeg, refreshEnd)))
                        add(listOf(listOf(badge, refresh)))
                    },
                ),
            )
            Header.NONE, Header.GONE -> Unit
            else -> block(BlockStyle.PLAIN, pick(inner, listOf(listOf(badge, refresh))))
        }

        val id = listOf(
            seg(r.trainType, if (wide) 12 else 11, PlanStyle.TRAIN_TYPE, min = 9),
            seg(r.trainNo, if (wide) 16 else 14, gap = 5, min = 11),
        )
        val status = status(r.delayMinutes, 12)
        val idRows = pickFrom(
            cardWidth,
            buildList {
                add(listOf(id + status))
                if (r.isDelayed && !level.bare) {
                    add(listOf(id, status.map { it.copy(end = false) }))
                    add(splitId(id[0], id[1]) + listOf(status.map { it.copy(end = false) }))
                } else {
                    add(listOf(id))
                    add(splitId(id[0], id[1]))
                }
            },
        )
        val etaSp = if (rich) 22 else if (compact) 18 else 15
        val eta = seg(r.etaTimeLabel, etaSp, if (r.isDelayed) PlanStyle.LATE else PlanStyle.PRIMARY, min = 13)
        val dest = seg(r.destLabel, etaSp - 2, min = 12)
        val etaRows = if (level.bare) {
            pick(cardWidth, listOf(listOf(eta.copy(text = r.estimatedArrival, minSp = 10f), dest.copy(gapDp = 4))), listOf(listOf(eta), listOf(dest)))
        } else pick(cardWidth, listOf(listOf(eta, dest.copy(gapDp = 6))), listOf(listOf(eta), listOf(dest)))
        val scheduled = if (extras && r.isDelayed && r.scheduledArrival != r.estimatedArrival) {
            pick(cardWidth, listOf(listOf(seg("原表定 ${r.scheduledArrival}", 12, PlanStyle.SECONDARY))), emptyList())
        } else emptyList()

        val left = seg(r.remainingStopsLabel, if (rich) 16 else 13, PlanStyle.ACCENT)
        val next = r.nextStopLabel?.let { seg(it, if (rich) 14 else 13) }
        val nextRows = if (next == null) pick(cardWidth, listOf(listOf(left))) else {
            pick(cardWidth, listOf(listOf(left, next.copy(gapDp = 8))), if (level.bare) listOf(listOf(left)) else listOf(listOf(left), listOf(next)))
        }
        val position = if (extras && !r.currentPositionText.isNullOrBlank()) {
            pick(cardWidth, listOf(listOf(seg("目前：${r.currentPositionText}", 11, PlanStyle.SECONDARY))), emptyList())
        } else emptyList()

        if (rich) {
            block(BlockStyle.HERO, idRows + etaRows + scheduled)
            block(BlockStyle.CARD, nextRows + position)
        } else {
            block(BlockStyle.HERO, idRows + etaRows + nextRows)
        }
    }
}
