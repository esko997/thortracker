package org.thortracker.system.fm

import kotlin.math.abs
import kotlin.math.roundToInt
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartFont
import org.thortracker.ui.cart.Px

/**
 * The FM kit: the pictures every FM chip's Sound screen is built from in the Cartridge look. It is the counterpart of
 * the drawings [FmInstrumentPainter] gives the classic editors, drawn on [Px] in whole pixels. A caller owns the
 * layout (it says where each part goes and how big it is, and records its own touch targets); the kit owns the
 * picture. The parts:
 *
 * - [FmCartPalette]: the home colours of one chip's display. Every part takes one, so each chip brings its own.
 * - [FmCartVoice]: what the pictures need to know about the sound's operators (role, level, waveform, ratio text,
 *   feedback, how brightly each glows while the sound plays), as plain arrays the caller refills when the sound
 *   changes. Nothing is read from a chip's own instrument type.
 * - [FmCart.diagram]: the algorithm, from an [FmRouting]. One box per operator (carriers filled, modulators
 *   outlined), wires from each modulator into what it modulates, the carriers joined into the output, the feedback
 *   loop with its amount, each operator's level as a bar under its box and the cursor on the focused operator. It
 *   picks the largest of three box sizes that fits the room it is given ([FmCart.diagramTier]): the smallest has the
 *   operator's number (and its waveform when that is not a sine), the larger two always show the waveform and write
 *   the feedback amount on the loop, the largest adds the ratio. The room it asks for includes the cursor's reach.
 * - [FmCart.gridHeader], [FmCart.gridRow], [FmCart.gridCursor]: the register grid, one column per operator. A cell
 *   shows its value over a bar of how far along its range it is, in its operator's colour; the focused cell is white
 *   in a stronger bar; a cell that just changed flashes white; where the cells are wide enough each value has what
 *   it means beside it.
 * - [FmCartEnvelope]: the envelope sketch of an [FmEnvelopeSketch] (attack, decay to the sustain level, the held part
 *   until OFF, the release, the modulators' tone decay, the SSG-EG shapes), as a bare [FmCartEnvelope.plot] for a
 *   small tile or a [FmCartEnvelope.sketch] with a title and the times underneath. It also says how loud the sound is
 *   a given time after the key went down, for lighting the diagram while the sound plays.
 * - [FmCartSweep]: the drum pitch sweep over the first half second, bare or with its axis lettering.
 * - [FmCart.wave]: one cycle of an operator waveform ([FmInstrumentPainter.waveSample], or [FmCart.NOISE]).
 * - [FmCartUsage]: how many rows of the arrangement play each slot, and the header wording for it.
 * - Small parts for the lists around them: [FmCart.tabs] (a page row), [FmCart.meter] (the drawn form of
 *   [FmInstrumentPainter.bar]), [FmCart.pips] (a choice among a few numbers), [FmCart.opHead] and [FmCart.opLabel]
 *   (an operator's number, role and ratio over its tile), [FmCart.options] (the longest wording that fits).
 *
 * The slot bank is not here: Cartridge Sound screens use [org.thortracker.ui.cart.CartSound]'s slot strip. Times and
 * signs are worded by [FmInstrumentPainter.timeText] and [FmInstrumentPainter.signed], as in the classic editors.
 *
 * Nothing in the kit allocates while drawing. Parts that need text or a rasterised curve ([FmCartEnvelope],
 * [FmCartSweep], [FmCartUsage]) keep it, and rebuild it only when what they show or the room they have changes.
 * The kit starts no motion of its own: a caller that wants a flash or a glow passes the state of it in.
 */
internal object FmCart {
    /** A [FmCartVoice.wave] value: the operator plays noise, not a waveform. */
    const val NOISE = -1

    /** How many steps of brightness an operator has above rest while the sound plays ([FmCartVoice.glow]). */
    const val GLOW = 4

    /** Rows of a [gridHeader], a [tabs] row and the text line of an [opHead]. */
    const val HEADER_ROWS = 9
    const val TAB_ROWS = 12

    private val DIGITS = Array(10) { it.toString() }
    private val OP = Array(8) { "OP${it + 1}" }

    // ---- lines -----------------------------------------------------------------------------------------------

    /**
     * A straight line from one pixel to another, [t] pixels thick: a run per row or per column, so a slope costs
     * as many rectangles as it has steps.
     */
    fun line(p: Px, x0: Int, y0: Int, x1: Int, y1: Int, color: Int, t: Int = 1) {
        var ax = x0; var ay = y0; var bx = x1; var by = y1
        if (ax > bx) { ax = x1; ay = y1; bx = x0; by = y0 }
        val dx = bx - ax
        val dy = by - ay
        if (dx == 0) { p.rect(ax, minOf(ay, by), t, abs(dy) + t, color); return }
        if (dy == 0) { p.rect(ax, ay, dx + t, t, color); return }
        if (dx >= abs(dy)) {
            var start = ax
            var row = ay
            for (x in ax + 1..bx) {
                val y = ay + (dy.toFloat() * (x - ax) / dx).roundToInt()
                if (y != row) { p.rect(start, row, x - start + t - 1, t, color); start = x; row = y }
            }
            p.rect(start, row, bx - start + t, t, color)
        } else {
            val down = dy > 0
            for (x in ax..bx) {
                val from = if (x == ax) ay else ay + (dy * (x - ax - 0.5f) / dx).roundToInt()
                val to = if (x == bx) by else ay + (dy * (x - ax + 0.5f) / dx).roundToInt() + if (down) -1 else 1
                val top = minOf(from, to)
                p.rect(x, top, t, maxOf(from, to) - top + t, color)
            }
        }
    }

    /** A dotted rule, one pixel in every [step], across ([w] > 1) or down ([h] > 1). */
    fun dots(p: Px, x: Int, y: Int, w: Int, h: Int, color: Int, step: Int = 3) {
        if (w > 1) { var i = 0; while (i < w) { p.rect(x + i, y, 1, 1, color); i += step } }
        else { var i = 0; while (i < h) { p.rect(x, y + i, 1, 1, color); i += step } }
    }

    /** The first of [options] (longest first) that fits [w]; returns the width drawn, 0 when none fits. */
    fun options(p: Px, options: Array<String>, x: Int, y: Int, w: Int, color: Int): Int {
        for (i in options.indices) {
            val text = options[i]
            if (text.isEmpty()) continue
            val tw = p.textWidth(text)
            if (tw <= w) { p.text(text, x, y, color); return tw }
        }
        return 0
    }

    // ---- waveforms -------------------------------------------------------------------------------------------

    private const val WAVE_STEPS = 64
    private val WAVES = Array(8) { w -> FloatArray(WAVE_STEPS) { FmInstrumentPainter.waveSample(w, (it + 0.5f) / WAVE_STEPS) } }

    /** Where the noise picture puts its dot in each column: a fixed scatter over seven heights. */
    private val SCATTER = intArrayOf(3, 6, 1, 4, 0, 5, 2, 6, 3, 0, 5, 1, 4, 6, 2, 0, 3, 5, 1, 6, 4, 2, 0, 5, 3, 1, 6, 2, 4, 0, 6, 3, 1, 5, 2, 4, 0)

    /**
     * One cycle of operator waveform [wave] (0 is the sine every FM chip has, 1..7 the OPL3's others; [NOISE] a
     * scatter of dots) in a box of [w] by [h], as a line one pixel thick.
     */
    fun wave(p: Px, x: Int, y: Int, w: Int, h: Int, wave: Int, color: Int) {
        if (w < 3 || h < 3) return
        if (wave == NOISE) {
            for (i in 0 until w) p.rect(x + i, y + SCATTER[i % SCATTER.size] * (h - 1) / 6, 1, 1, color)
            return
        }
        val table = WAVES[wave.coerceIn(0, 7)]
        val amp = (h - 1) / 2f
        var previous = Int.MIN_VALUE
        for (i in 0 until w) {
            val v = table[((i * WAVE_STEPS + WAVE_STEPS / 2) / w).coerceAtMost(WAVE_STEPS - 1)]
            val yy = y + (amp - v * amp).roundToInt()
            when {
                previous == Int.MIN_VALUE || previous == yy -> p.rect(x + i, yy, 1, 1, color)
                yy > previous -> p.rect(x + i, previous + 1, 1, yy - previous, color)
                else -> p.rect(x + i, yy, 1, previous - yy, color)
            }
            previous = yy
        }
    }

    // ---- algorithm diagram -----------------------------------------------------------------------------------

    private val BOX_W = intArrayOf(20, 30, 40)
    private val BOX_H = intArrayOf(11, 15, 22)
    private val COLUMN = intArrayOf(28, 44, 62)
    private val ROW = intArrayOf(14, 21, 30)
    private val LOOP = intArrayOf(5, 12, 13)
    private val THICK = intArrayOf(1, 1, 2)
    private val OUT = intArrayOf(18, 18, 35)

    /** Columns left of the first box and rows under the level bars that the cursor needs when it steps out. */
    private const val MARGIN = 3

    /** Canvas pixels the diagram of a grid of [columns] by [rows] operators needs at box size [tier] (0, 1 or 2). */
    fun diagramWidth(tier: Int, columns: Int): Int = MARGIN + (columns - 1) * COLUMN[tier] + BOX_W[tier] + OUT[tier]
    fun diagramHeight(tier: Int, rows: Int): Int = LOOP[tier] + (rows - 1) * ROW[tier] + BOX_H[tier] + 1 + THICK[tier] + MARGIN

    /** The largest box size at which a grid of [columns] by [rows] operators fits [w] by [h], or -1 when none does. */
    fun diagramTier(w: Int, h: Int, columns: Int, rows: Int): Int {
        for (tier in 2 downTo 0) if (diagramWidth(tier, columns) <= w && diagramHeight(tier, rows) <= h) return tier
        return -1
    }

    /**
     * The algorithm [routing] of [voice] in the box [x], [y], [w], [h], centred, in the largest boxes that fit it.
     * A caller that wants the boxes to keep one size while the algorithm is stepped passes in [columns] and [rows]
     * the largest grid any algorithm of the chip needs, and the size is chosen for that. [focus] is the operator
     * under the cursor (-1 for none) and [held] turns that cursor white. Returns the box size used, or -1 when the
     * room is too small and nothing was drawn.
     */
    fun diagram(
        p: Px, x: Int, y: Int, w: Int, h: Int, pal: FmCartPalette, routing: FmRouting, voice: FmCartVoice,
        focus: Int = -1, held: Boolean = false, columns: Int = routing.columns, rows: Int = routing.rows,
    ): Int {
        val tier = diagramTier(w, h, maxOf(columns, routing.columns), maxOf(rows, routing.rows))
        if (tier < 0) return -1
        val bw = BOX_W[tier]
        val bh = BOX_H[tier]
        val cs = COLUMN[tier]
        val rs = ROW[tier]
        val s = THICK[tier]
        val nodes = routing.nodes
        val edges = routing.edges
        val gridRows = maxOf(rows, routing.rows)
        val x0 = x + (w - diagramWidth(tier, routing.columns)) / 2 + MARGIN
        val y0 = y + (h - diagramHeight(tier, gridRows)) / 2 + LOOP[tier] + (gridRows - routing.rows) * rs / 2
        val half = bh / 2 - (s - 1)

        // wires: out of the modulator, across to just before what it feeds, up or down to its row, and in
        for (e in 0 until edges.size) {
            val edge = edges[e]
            var a: FmNode? = null
            var b: FmNode? = null
            for (i in 0 until nodes.size) { val n = nodes[i]; if (n.op == edge.first) a = n; if (n.op == edge.second) b = n }
            if (a == null || b == null) continue
            val color = pal.wire(a.op, a.carrier, voice.glow[a.op.coerceIn(0, voice.max - 1)])
            val x1 = x0 + a.column * cs + bw
            val y1 = y0 + (a.row * rs).roundToInt() + half
            val x2 = x0 + b.column * cs
            val y2 = y0 + (b.row * rs).roundToInt() + half
            val mx = x2 - 6 * s
            p.rect(minOf(x1, mx), y1, abs(mx - x1) + s, s, color)
            p.rect(mx, minOf(y1, y2), s, abs(y2 - y1) + s, color)
            p.rect(mx, y2, x2 - mx, s, color)
            p.rect(x2 - 4 * s, y2 - 2 * s, s, 5 * s, color)
            p.rect(x2 - 3 * s, y2 - s, s, 3 * s, color)
        }

        // the output: every carrier into one bus, and out
        var busTop = Int.MAX_VALUE
        var busBottom = Int.MIN_VALUE
        val busX = x0 + (routing.columns - 1) * cs + bw + 7 * s
        for (i in 0 until nodes.size) {
            val n = nodes[i]
            if (!n.carrier) continue
            val my = y0 + (n.row * rs).roundToInt() + half
            p.rect(x0 + n.column * cs + bw, my, busX - (x0 + n.column * cs + bw), s, pal.out(voice.glow[n.op.coerceIn(0, voice.max - 1)]))
            busTop = minOf(busTop, my)
            busBottom = maxOf(busBottom, my)
        }
        if (busTop <= busBottom) {
            val mid = (busTop + busBottom) / 2
            p.rect(busX, busTop, s, busBottom - busTop + s, pal.quiet)
            p.rect(busX, mid, 6 * s, s, pal.text)
            p.text("►", busX + 6 * s + 1, mid - 3 * s, pal.text, s)
        }

        for (i in 0 until nodes.size) {
            val n = nodes[i]
            val op = n.op.coerceIn(0, voice.max - 1)
            val bx = x0 + n.column * cs
            val by = y0 + (n.row * rs).roundToInt() - voice.hop
            val color = pal.op(op, n.carrier)
            val glow = voice.glow[op]
            if (op == voice.feedbackOp) loop(p, tier, bx, by, bw, s, pal, op, n.carrier, voice.feedback)
            val ink: Int
            if (n.carrier) {
                p.rect(bx, by, bw, bh, pal.lit(op, true, glow))
                ink = pal.glass
            } else {
                p.rect(bx, by, bw, bh, color)
                p.rect(bx + s, by + s, bw - 2 * s, bh - 2 * s, pal.lit(op, false, glow))
                ink = color
            }
            val digit = DIGITS[(op + 1) % 10]
            when (tier) {
                // The smallest box has room for the number alone, unless the operator is not a plain sine.
                0 -> if (voice.wave[op] == 0) p.text(digit, bx + (bw - 5) / 2, by + 2, ink) else {
                    p.text(digit, bx + 3, by + 2, ink)
                    wave(p, bx + 10, by + 2, 8, 7, voice.wave[op], ink)
                }
                1 -> {
                    p.text(digit, bx + 4, by + 4, ink)
                    wave(p, bx + 12, by + 4, 14, 7, voice.wave[op], ink)
                }
                else -> {
                    p.text(digit, bx + 5, by + 4, ink, 2)
                    val brief = voice.brief[op]
                    val fits = brief.isNotEmpty() && p.textWidth(brief) <= 19
                    wave(p, bx + 19, by + if (fits) 3 else 7, 17, 7, voice.wave[op], ink)
                    if (fits) p.text(brief, bx + 19, by + 12, ink)
                }
            }
            p.rect(bx, by + bh + 1, bw * voice.level[op].coerceIn(0, 127) / 127, s, color)
            if (op == focus) p.corners(bx - 2 - p.blink, by - 2 - p.blink, bw + 4 + 2 * p.blink, bh + 4 + s + 2 * p.blink, if (held) pal.held else pal.cursor)
        }
        return tier
    }

    /** The feedback loop over a box: out of its right, over the top and back in at the left, with the amount on it. */
    private fun loop(p: Px, tier: Int, bx: Int, by: Int, bw: Int, s: Int, pal: FmCartPalette, op: Int, carrier: Boolean, feedback: Int) {
        val color = pal.loop(op, carrier, feedback)
        val rise = if (tier == 0) 4 else 8
        val left = bx + 3 * s
        val right = bx + bw - 4 * s
        val top = by - rise
        p.rect(left, top, s, rise, color)
        p.rect(right, top, s, rise, color)
        p.rect(left, top, right - left + s, s, color)
        // the arrowhead: the loop comes back in on the left
        p.rect(left - s, by - 2 * s, 3 * s, s, color)
        if (tier > 0) {
            val cx = bx + (bw - 5) / 2
            p.rect(cx - 2, top - 3, 9, 7 + s, pal.glass)
            p.text(DIGITS[feedback.coerceIn(0, 9)], cx, top - 3 + (s - 1), if (feedback == 0) pal.quiet else pal.text)
        }
    }

    // ---- operator tiles --------------------------------------------------------------------------------------

    /**
     * An operator's number in its colour and its role ([FmCartVoice.tag]) beside it, for the top of a tile [w] wide.
     * [focused] writes the role in gold: the cursor is on this operator somewhere else on the screen.
     */
    fun opHead(p: Px, x: Int, y: Int, w: Int, pal: FmCartPalette, voice: FmCartVoice, op: Int, focused: Boolean = false) {
        val color = if (voice.off[op]) pal.dim else pal.op(op, voice.carrier[op])
        p.text(DIGITS[(op + 1) % 10], x, y, color)
        val tag = voice.tag[op]
        if (8 + p.textWidth(tag) <= w) p.text(tag, x + 8, y, if (focused) Cart.GOLD else pal.quiet)
    }

    /** An operator's ratio: [FmCartVoice.label] when it fits [w], else [FmCartVoice.brief]. Returns the width drawn. */
    fun opLabel(p: Px, x: Int, y: Int, w: Int, voice: FmCartVoice, op: Int, color: Int): Int {
        val text = if (p.textWidth(voice.label[op]) <= w) voice.label[op] else voice.brief[op]
        if (p.textWidth(text) > w) return 0
        p.text(text, x, y, color)
        return p.textWidth(text)
    }

    // ---- register grid ---------------------------------------------------------------------------------------

    /**
     * The heading of the register grid, [HEADER_ROWS] tall: over each of [count] operator columns ([cw] wide, after
     * a label column [labelW] wide) a cap in the operator's colour, filled for a carrier and tinted for a modulator,
     * with its number and, where every operator's fits, its role. An operator the sound does not play is greyed.
     * [corner] is a quiet word over the label column.
     */
    fun gridHeader(p: Px, x: Int, y: Int, labelW: Int, cw: Int, pal: FmCartPalette, voice: FmCartVoice, count: Int, corner: String = "") {
        if (corner.isNotEmpty() && p.textWidth(corner) + 4 <= labelW) p.text(corner, x + 3, y + 1, Cart.SLATE)
        // Every cap says its role or none does, so the heading reads as one line.
        var roles = true
        for (op in 0 until count) if (voice.tag[op].isEmpty() || 12 + p.textWidth(voice.tag[op]) + 6 > cw) roles = false
        for (op in 0 until count) {
            val cx = x + labelW + op * cw
            val carrier = voice.carrier[op]
            val ink: Int
            when {
                voice.off[op] -> { p.rect(cx + 1, y, cw - 2, HEADER_ROWS, Cart.DEEP); ink = Cart.SLATE }
                carrier -> { p.rect(cx + 1, y, cw - 2, HEADER_ROWS, pal.op(op, true)); ink = Cart.INK }
                else -> { p.rect(cx + 1, y, cw - 2, HEADER_ROWS, pal.tint(op, false, false)); ink = pal.op(op, false) }
            }
            if (roles) {
                val tag = voice.tag[op]
                val tx = cx + (cw - (12 + p.textWidth(tag))) / 2
                p.text(DIGITS[(op + 1) % 10], tx, y + 1, ink)
                p.text(tag, tx + 12, y + 1, ink)
            } else {
                val name = OP[op % OP.size]
                p.text(name, cx + (cw - p.textWidth(name)) / 2, y + 1, ink)
            }
        }
    }

    /**
     * One register of the grid, [h] rows tall: its [label], then for each operator the text in [cells] over a bar
     * [fills] percent of the cell wide (0..100). [stripe] bands the row. [focus] is the operator under the cursor
     * when the cursor is on this row, else -1; [held] is a held edit; bit k of [flash] is set while operator k's
     * value has just changed. [notes] says what each value means ("21.0DB" beside TL 1C); they are written quietly
     * at the left of the cells when every one of the row's fits beside its value, so a wide grid explains itself
     * and a narrow one stays clean. Draw the cursor with [gridCursor] once every row is down.
     */
    fun gridRow(
        p: Px, x: Int, y: Int, labelW: Int, cw: Int, h: Int, pal: FmCartPalette, voice: FmCartVoice, count: Int,
        label: String, cells: Array<String>, fills: IntArray, stripe: Boolean, focus: Int = -1, held: Boolean = false, flash: Int = 0,
        notes: Array<String>? = null,
    ) {
        if (stripe) p.rect(x, y, labelW + count * cw, h, Cart.BAND)
        val ty = y + (h - CartFont.HEIGHT) / 2
        p.text(label, x + 3, ty, if (focus >= 0) (if (held) Cart.WHITE else Cart.GOLD) else Cart.FOG)
        var noted = notes != null
        if (notes != null) for (op in 0 until count) if (3 + p.textWidth(notes[op]) + 6 + p.textWidth(cells[op]) + 3 > cw) noted = false
        for (op in 0 until count) {
            val cx = x + labelW + op * cw
            val off = voice.off[op]
            val fill = if (off) 0 else fills[op].coerceIn(0, 100)
            val fw = (cw - 3) * fill / 100
            if (fw > 0) p.rect(cx + 1, y + 1, fw, h - 2, pal.tint(op, voice.carrier[op], focus == op))
            val color = when {
                off -> Cart.SLATE
                flash shr op and 1 != 0 || focus == op -> Cart.WHITE
                fill == 0 -> Cart.FOG
                else -> Cart.BONE
            }
            p.textRight(cells[op], cx + cw - 3, ty, color)
            if (noted && notes != null) p.text(notes[op], cx + 3, ty, if (off) Cart.SLATE else Cart.FOG)
        }
    }

    /** The cursor on operator [op]'s cell of the grid row at [y]. */
    fun gridCursor(p: Px, x: Int, y: Int, labelW: Int, cw: Int, h: Int, op: Int, held: Boolean) =
        p.cursor(x + labelW + op * cw, y - 1, cw, h + 2, held)

    // ---- small parts -----------------------------------------------------------------------------------------

    /**
     * A row of page tabs, [TAB_ROWS] tall and [w] wide in equal cells: the [current] one is raised, and wears the
     * cursor when [focused]. Cell i starts at [tabLeft].
     */
    fun tabs(p: Px, x: Int, y: Int, w: Int, labels: Array<String>, current: Int, focused: Boolean, held: Boolean) {
        p.rect(x, y + TAB_ROWS - 1, w, 1, Cart.SLATE)
        for (i in labels.indices) {
            val left = tabLeft(x, w, labels.size, i)
            val tw = tabLeft(x, w, labels.size, i + 1) - left
            val on = i == current
            if (on) p.rect(left, y, tw - 1, TAB_ROWS - 1, Cart.SLATE)
            val cursor = on && focused
            p.text(labels[i], left + (tw - 1 - p.textWidth(labels[i])) / 2, y + 2, if (cursor) (if (held) Cart.WHITE else Cart.GOLD) else if (on) Cart.BONE else Cart.FOG)
            if (cursor) p.cursor(left - 1, y - 1, tw + 1, TAB_ROWS + 1, held)
        }
    }

    fun tabLeft(x: Int, w: Int, count: Int, i: Int): Int = x + w * i / count

    /**
     * A reading of [value] in [min]..[max] on a track [w] wide and 7 rows tall, the drawn form of the classic
     * editors' ten-step bar. It fills from zero, so a two-sided range fills from its middle; a needle marks the
     * value. It has no knob: it is a reading, not a control to drag. [live] false greys it.
     */
    fun meter(p: Px, x: Int, y: Int, w: Int, min: Int, max: Int, value: Int, color: Int, live: Boolean = true, flash: Boolean = false) {
        val n = (max - min).coerceAtLeast(1)
        val span = w - 1
        val at = x + ((value.coerceIn(min, max) - min).toFloat() * span / n).roundToInt()
        val zero = x + (((if (min < 0 && max > 0) 0 else min) - min).toFloat() * span / n).roundToInt()
        p.rect(x, y + 2, w, 3, Cart.DEEP)
        if (!live) return
        p.rect(minOf(zero, at), y + 2, abs(at - zero) + 1, 3, color)
        p.rect(at, y, 1, 7, if (flash) Cart.WHITE else Cart.BONE)
    }

    const val PIP = 5

    /** [count] pips 7 rows tall, [PIP] apart, with number [value] standing tall: a choice among a few numbers. */
    fun pips(p: Px, x: Int, y: Int, count: Int, value: Int, live: Boolean = true, flash: Boolean = false) {
        for (i in 0 until count) {
            val on = live && i == value
            p.rect(x + i * PIP, y + if (on) 0 else 2, PIP - 1, if (on) 7 else 3, if (on) (if (flash) Cart.WHITE else Cart.BONE) else Cart.SLATE)
        }
    }
}

/**
 * The home colours of one FM chip's display: [glass] is the screen, [dim] its rules and unlit parts, [quiet] lettering
 * to ignore and idle wires, [text] lettering to read and the signal that reaches the output. Operator k is drawn in
 * `modulators[k]` while it modulates and `carriers[k]` while it is heard, so a chip can colour by role (every modulator
 * one colour, every carrier another) or by operator (the same four colours in both lists). The shades in between
 * (fills, glows, the tints of the register grid, which sits on the app's own colours) are mixed once, here.
 */
internal class FmCartPalette(
    val glass: Int, val dim: Int, val quiet: Int, val text: Int, modulators: IntArray, carriers: IntArray,
    /**
     * Brings a mixed shade back into the home machine's colour space, for a machine that has a fixed one (the Mega
     * Drive's 512 colours). It is applied to every shade drawn on the glass; the register grid's tints lie on the
     * app's own night and are left as mixed.
     */
    private val snap: ((Int) -> Int)? = null,
    /** The cursor on the glass, at rest and while Edit is held: the app's gold and white unless the machine has its own. */
    val cursor: Int = Cart.GOLD, val held: Int = Cart.WHITE,
) {
    private val n = minOf(modulators.size, carriers.size).coerceAtLeast(1)
    private val colours = IntArray(2 * n) { if (it < n) modulators[it] else carriers[it - n] }
    private fun mix(a: Int, b: Int, t: Float): Int = Cart.mix(a, b, t).let { snap?.invoke(it) ?: it }
    private val fills = IntArray(2 * n) { mix(glass, colours[it], 0.3f) }
    private val tintsByTheme = Cart.themeTable { IntArray(2 * n) { Cart.mix(Cart.NIGHT, colours[it], 0.3f) } }
    private val strongByTheme = Cart.themeTable { IntArray(2 * n) { Cart.mix(Cart.NIGHT, colours[it], 0.55f) } }
    private val steps = FmCart.GLOW + 1
    private val lit = IntArray(2 * n * steps) {
        val c = it / steps
        val g = (it % steps).toFloat() / FmCart.GLOW
        if (c < n) mix(glass, colours[c], 0.12f + 0.5f * g) else mix(colours[c], text, 0.65f * g)
    }
    private val wires = IntArray(2 * n * steps) { mix(dim, colours[it / steps], 0.45f + 0.55f * (it % steps) / FmCart.GLOW) }
    private val loops = IntArray(2 * n * 8) { if (it % 8 == 0) dim else mix(dim, colours[it / 8], 0.3f + 0.1f * (it % 8)) }
    private val outs = IntArray(steps) { mix(quiet, text, it.toFloat() / FmCart.GLOW) }

    private fun index(op: Int, carrier: Boolean) = op.mod(n) + if (carrier) n else 0

    /** Operator [op]'s colour in its role. */
    fun op(op: Int, carrier: Boolean): Int = colours[index(op, carrier)]

    /** The area under an operator's curve. */
    fun fill(op: Int, carrier: Boolean): Int = fills[index(op, carrier)]

    /** The inside of the operator's box while it glows at [glow] (0 at rest, [FmCart.GLOW] at full level). */
    fun lit(op: Int, carrier: Boolean, glow: Int): Int = lit[index(op, carrier) * steps + glow.coerceIn(0, FmCart.GLOW)]

    /** A wire out of the operator. */
    fun wire(op: Int, carrier: Boolean, glow: Int): Int = wires[index(op, carrier) * steps + glow.coerceIn(0, FmCart.GLOW)]

    /** A carrier's wire into the output. */
    fun out(glow: Int): Int = outs[glow.coerceIn(0, FmCart.GLOW)]

    /** The feedback loop at amount [feedback] (0..7): unlit at 0, brighter the more there is. */
    fun loop(op: Int, carrier: Boolean, feedback: Int): Int = loops[index(op, carrier) * 8 + feedback.coerceIn(0, 7)]

    /** The operator's colour laid on the app's night, for the register grid: the bar in a cell, [strong] under the cursor. */
    fun tint(op: Int, carrier: Boolean, strong: Boolean): Int =
        (if (strong) strongByTheme else tintsByTheme)[Cart.themeIndex][index(op, carrier)]
}

/**
 * What the kit's pictures show of a sound's operators, for up to [max] of them. A caller fills it from its own
 * instrument type when the sound changes; [glow] and [hop] are the only parts that move while a sound plays.
 */
internal class FmCartVoice(val max: Int = 4) {
    /** Whether the operator is heard (a carrier) or shapes another (a modulator). */
    val carrier = BooleanArray(max)

    /** An operator the sound does not play (the upper pair of a two-operator OPL3 voice). */
    val off = BooleanArray(max)

    /** Output level 0..127, 127 loudest: the bar under the operator's box. */
    val level = IntArray(max)

    /** The operator's waveform for [FmCart.wave]. */
    val wave = IntArray(max)

    /** The operator's ratio in full ("×2(+1)·1.41") and at its shortest ("×2"). */
    val label = Array(max) { "" }
    val brief = Array(max) { "" }

    /** The operator's role in a word: "MOD", "CAR", "NOISE", "OFF". */
    val tag = Array(max) { "" }

    /** How brightly the operator shows while the sound plays: 0 at rest, up to [FmCart.GLOW]. */
    val glow = IntArray(max)

    /** The feedback amount 0..7 and the operator that has the loop. */
    var feedback = 0
    var feedbackOp = 0

    /** Rows every box is lifted by: 1 for a moment after the algorithm changes, in the Full tier. */
    var hop = 0
}
