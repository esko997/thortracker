package org.thortracker.system.fm

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sqrt
import org.thortracker.editor.channelCount
import org.thortracker.model.Song
import org.thortracker.ui.cart.Px

/**
 * The envelope sketch of the FM kit ([FmCart]): one [FmEnvelopeSketch] as a curve in decibels with the area under
 * it filled. The time axis is the classic sketch's: attack, decay, the held part and the release each get a width
 * in proportion to the square root of their time, so fast and slow settings both read. Under the curve a bar runs
 * for as long as the key is down and ends at OFF. An SSG-EG mode draws its repeating shape from the end of the
 * attack to OFF; the modulators' tone decay is a second, thinner line.
 *
 * [set] names the sketch; [plot] draws the bare curve into a box (a tile), [sketch] the curve with a title above
 * and the times underneath. The curve is turned into pixel columns once for a sketch and a box size and kept, so
 * drawing costs a few rectangles a column and allocates nothing. One instance draws one sketch at one size: use an
 * instance per picture.
 */
internal class FmCartEnvelope {
    private var e: FmEnvelopeSketch? = null
    private var builtW = -1
    private var builtH = -1
    private var builtOffset = 0f

    private var top = IntArray(0)
    private var low = IntArray(0)
    private var toneTop = IntArray(0)
    private var toneLow = IntArray(0)
    private var hasTone = false
    private var toneFrom = 0
    private var toneTo = 0
    private var rasterFrom = 0
    private var rasterTo = 0

    private val pointX = FloatArray(POINTS)
    private val pointDb = FloatArray(POINTS)
    private var points = 0

    private var aMs = 0f
    private var dMs = 0f
    private var rMs = 0f
    private var holdMs = 0f
    private var ssg = false
    private var fxA = 0f
    private var fxD = 0f
    private var fxH = 0f
    private var sustainY = 0
    private var rows = 1

    /** The times under a [sketch]: "A 0.0MS", "D 1.6S" (or "SSG-EG") and "R 524MS". */
    var attack = ""
        private set
    var decay = ""
        private set
    var release = ""
        private set

    /** Shows [sketch] from now on. Cheap when it is the sketch already showing. */
    fun set(sketch: FmEnvelopeSketch) {
        if (sketch === e) return
        e = sketch
        builtW = -1
        aMs = sketch.attackMs.coerceAtMost(4000f)
        dMs = sketch.decayMs.coerceAtMost(8000f)
        rMs = sketch.releaseMs.coerceAtMost(8000f)
        holdMs = sketch.holdMs
        ssg = sketch.ssgEg in 8..15
        attack = "A " + time(aMs)
        decay = if (ssg) "SSG-EG" else "D " + time(dMs)
        release = "R " + time(rMs)
    }

    private fun time(ms: Float): String = FmInstrumentPainter.timeText(ms).uppercase().replace(" ", "")

    /** Milliseconds from key down until the picture has no more to show while the key stays down. */
    val restMs: Long get() = (aMs + dMs + holdMs).toLong()

    /**
     * How loud the sound is [ms] after the key went down, 0..1 of the plot's height, while the key stays down. Read
     * from the curve last drawn, so the glow and the picture agree.
     */
    fun level(ms: Long): Float {
        if (builtW <= 0 || rows <= 1 || ms <= 0) return 0f
        val x = columnAt(ms).coerceIn(0, builtW - 1)
        return 1f - top[x].toFloat() / (rows - 1)
    }

    /** [level] in the steps of [FmCartVoice.glow]: at least 1 while the sound is above silence. */
    fun glow(ms: Long): Int {
        val l = level(ms)
        return if (l <= 0f) 0 else (l * FmCart.GLOW).roundToInt().coerceIn(1, FmCart.GLOW)
    }

    /**
     * Where the curve last laid out stands, for a caller that hangs its own marks on it: the plot row (0 is full
     * level) of the curve at [column], the column where the attack ends and the column where the key is released.
     */
    fun row(column: Int): Int = if (builtW <= 0) 0 else top[column.coerceIn(0, builtW - 1)]
    val attackColumn: Int get() = fxA.roundToInt()
    val keyColumn: Int get() = (if (holdMs > 0f) fxH else fxD).roundToInt()

    /** Rows of the last plot the curve itself may use: the plot's height less the two rows of the key bar. */
    val curveRows: Int get() = rows

    /**
     * Lays the curve out for a plot of [w] by [h] without drawing it, so [level] can be asked on a screen that does
     * not show this envelope. Cheap when it is the size already laid out.
     */
    fun measure(w: Int, h: Int, offsetDb: Float = 0f) {
        if (w >= 4 && h >= 6) build(w, h, offsetDb)
    }

    private fun columnAt(ms: Long): Int {
        val t = ms.toFloat()
        val x = when {
            t < aMs -> fxA * t / aMs
            t < aMs + dMs -> fxA + (fxD - fxA) * (t - aMs) / dMs
            holdMs > 0f && t < aMs + dMs + holdMs -> fxD + (fxH - fxD) * (t - aMs - dMs) / holdMs
            holdMs > 0f -> fxH
            else -> fxD
        }
        return x.roundToInt()
    }

    private fun build(w: Int, h: Int, offsetDb: Float) {
        val s = e ?: return
        if (w == builtW && h == builtH && offsetDb == builtOffset) return
        builtW = w; builtH = h; builtOffset = offsetDb
        if (top.size < w) { top = IntArray(w); low = IntArray(w); toneTop = IntArray(w); toneLow = IntArray(w) }
        // The last two rows belong to the key bar.
        rows = (h - 2).coerceAtLeast(2)
        val floor = s.floorDb
        val span = (w - 1).toFloat()
        val wa = sqrt(maxOf(aMs, 4f))
        val wd = sqrt(maxOf(dMs, 4f))
        val wh = if (holdMs > 0f) sqrt(holdMs) else 0f
        val wr = sqrt(maxOf(rMs, 4f))
        val total = wa + wd + wh + wr
        fxA = span * wa / total
        fxD = fxA + span * wd / total
        fxH = fxD + span * wh / total
        sustainY = rowOf(s.sustainDb + offsetDb, floor)

        points = 0
        add(0f, floor)
        for (i in 1..8) {
            val t = i / 8f
            add(fxA * t, floor * (1f - (1f - exp(-3f * t)) / (1f - exp(-3f))))
        }
        val offDb = if (ssg) ssgShape(s.ssgEg, fxA, if (holdMs > 0f) fxH else fxD, minOf(floor, FmInstrumentPainter.SSG_RANGE_DB)) else {
            add(fxD, s.sustainDb)
            if (holdMs > 0f) add(fxH, s.heldEndDb)
            s.heldEndDb
        }
        if (offDb < floor) add(span, floor)
        raster(w, floor, offsetDb, top, low)

        val toneMs = s.toneDecayMs
        hasTone = toneMs != null
        if (toneMs != null) {
            val tMs = toneMs.coerceAtMost(16000f)
            points = 0
            for (i in 0..16) {
                val x = fxA + (span - fxA) * i / 16f
                add(x, if (tMs <= 0f) 0f else 96f * msAt(x, span) / tMs)
            }
            raster(w, floor, 0f, toneTop, toneLow)
            toneFrom = rasterFrom
            toneTo = rasterTo
        }
    }

    private fun add(x: Float, db: Float) {
        if (points < POINTS) { pointX[points] = x; pointDb[points] = db; points++ }
    }

    private fun rowOf(db: Float, floor: Float): Int = ((rows - 1) * (db.coerceIn(0f, floor) / floor)).roundToInt()

    /** Milliseconds since the end of the attack at column [x] of the time axis. */
    private fun msAt(x: Float, right: Float): Float = when {
        x <= fxD -> dMs * (x - fxA) / maxOf(1f, fxD - fxA)
        x <= fxH -> dMs + holdMs * (x - fxD) / maxOf(1f, fxH - fxD)
        else -> dMs + holdMs + rMs * (x - fxH) / maxOf(1f, right - fxH)
    }

    /**
     * SSG-EG [mode] (8..15) from [x0] to [x1] as three cycles between 0 dB and [range] dB: bit 2 starts rising, bit 1
     * alternates direction, bit 0 holds after the first cycle (at the far end, or flipped back when it also
     * alternates). Returns the level at [x1]. The classic sketch's shape, point for point.
     */
    private fun ssgShape(mode: Int, x0: Float, x1: Float, range: Float): Float {
        val alternate = mode and 2 != 0
        val hold = mode and 1 != 0
        val cycle = (x1 - x0) / 3
        var high = mode and 4 == 0
        var db = 0f
        for (k in 0 until 3) {
            val xs = x0 + cycle * k
            val from = if (high) 0f else range
            val to = if (high) range else 0f
            if (k > 0 && hold) { add(x1, db); return db }
            add(xs, from)
            add(xs + cycle, to)
            db = to
            if (hold) {
                db = if (alternate) from else to
                add(xs + cycle, db)
            } else if (alternate) high = !high
        }
        return db
    }

    /**
     * Turns the points into the rows the line covers in each column, joined so the line has no gaps. Columns the
     * points do not reach rest on the floor; [rasterFrom] and [rasterTo] say which ones they did reach.
     */
    private fun raster(w: Int, floor: Float, offsetDb: Float, top: IntArray, low: IntArray) {
        for (i in 0 until w) { top[i] = Int.MAX_VALUE; low[i] = Int.MIN_VALUE }
        rasterFrom = pointX[0].roundToInt().coerceIn(0, w - 1)
        rasterTo = pointX[points - 1].roundToInt().coerceIn(0, w - 1)
        for (i in 0 until points) {
            val x1 = pointX[i].roundToInt().coerceIn(0, w - 1)
            val y1 = rowOf(pointDb[i] + offsetDb, floor)
            if (i == 0) { top[x1] = minOf(top[x1], y1); low[x1] = maxOf(low[x1], y1); continue }
            val x0 = pointX[i - 1].roundToInt().coerceIn(0, w - 1)
            val y0 = rowOf(pointDb[i - 1] + offsetDb, floor)
            if (x1 <= x0) { top[x0] = minOf(top[x0], y1); low[x0] = maxOf(low[x0], y1); continue }
            for (x in x0..x1) {
                val y = y0 + ((y1 - y0).toFloat() * (x - x0) / (x1 - x0)).roundToInt()
                top[x] = minOf(top[x], y)
                low[x] = maxOf(low[x], y)
            }
        }
        for (i in 0 until w) if (top[i] == Int.MAX_VALUE) { top[i] = rows - 1; low[i] = rows - 1 }
        for (i in rasterFrom until rasterTo) {
            if (top[i + 1] > low[i] + 1) low[i] = top[i + 1] - 1
            else if (low[i + 1] < top[i] - 1) top[i] = low[i + 1] + 1
        }
    }

    /**
     * The curve in the box [x], [y], [w], [h]: [line] over [fill], the key bar under it in the display's text
     * colour. [tone] draws the tone decay in that colour (0 leaves it out). [offsetDb] lowers the whole curve: an
     * operator's own level, so a quiet operator's envelope is a low one. [guides] dots the ends of the attack, the
     * decay and the held part and the sustain level. [playMs] (0 or more) marks where the sound is that long after
     * the key went down.
     */
    fun plot(
        p: Px, x: Int, y: Int, w: Int, h: Int, pal: FmCartPalette, line: Int, fill: Int,
        tone: Int = 0, offsetDb: Float = 0f, guides: Boolean = true, playMs: Long = -1L,
    ) {
        if (w < 4 || h < 6 || e == null) return
        build(w, h, offsetDb)
        if (guides) {
            FmCart.dots(p, x + fxA.roundToInt(), y, 1, rows, pal.dim)
            FmCart.dots(p, x + fxD.roundToInt(), y, 1, rows, pal.dim)
            if (holdMs > 0f) FmCart.dots(p, x + fxH.roundToInt(), y, 1, rows, pal.dim)
            if (!ssg) FmCart.dots(p, x, y + sustainY, w, 1, pal.dim)
        }
        runs(p, x, y, 0, w, top, low, line, fill, if (rows >= THICK_ROWS) 2 else 1)
        if (hasTone && tone != 0) runs(p, x, y, toneFrom, toneTo + 1, toneTop, toneLow, tone, 0, 1)
        val keyEnd = (if (holdMs > 0f) fxH else fxD).roundToInt()
        p.rect(x, y + h - 1, keyEnd + 1, 1, pal.text)
        p.rect(x + keyEnd, y + h - 2, 1, 1, pal.text)
        if (playMs >= 0 && w >= 3 && rows >= 3) {
            // A marker three pixels square on the curve, kept inside the plot at its edges.
            val cx = columnAt(playMs).coerceIn(0, w - 1)
            p.rect(x + (cx - 1).coerceIn(0, w - 3), y + (top[cx] - 1).coerceIn(0, rows - 3), 3, 3, pal.text)
        }
    }

    /**
     * Draws columns [first] until [end] as one rectangle for each run of equal ones: the line, [t] rows thick, and
     * [fill] (0 for none) down to the floor.
     */
    private fun runs(p: Px, x: Int, y: Int, first: Int, end: Int, top: IntArray, low: IntArray, line: Int, fill: Int, t: Int) {
        var from = first
        for (i in first + 1..end) {
            if (i < end && top[i] == top[from] && low[i] == low[from]) continue
            val n = i - from
            if (fill != 0 && low[from] < rows - 1) p.rect(x + from, y + low[from] + 1, n, rows - 1 - low[from], fill)
            p.rect(x + from, y + top[from], n, minOf(low[from] - top[from] + t, rows - top[from]), line)
            from = i
        }
    }

    /**
     * The sketch with its lettering in the box [x], [y], [w], [h]: the first of [title] that fits on a line above
     * (null, or a box under 40 rows, leaves the line out), the [plot], "OFF" where the key is released, and the
     * attack, decay and release times on a line underneath when the box has 26 rows to spare for it.
     */
    fun sketch(
        p: Px, x: Int, y: Int, w: Int, h: Int, pal: FmCartPalette, line: Int, fill: Int,
        tone: Int = 0, title: Array<String>? = null, playMs: Long = -1L,
    ) {
        if (e == null) return
        var py = y
        if (title != null && h >= 40) {
            FmCart.options(p, title, x, y, w, pal.quiet)
            py += 9
        }
        val legend = y + h - py >= 26
        val ph = y + h - py - if (legend) 9 else 0
        plot(p, x, py, w, ph, pal, line, fill, tone, 0f, true, playMs)
        if (holdMs > 0f && ph >= 18) off(p, x, py, w, pal)
        if (!legend) return
        val ly = y + h - 7
        val aw = p.textWidth(attack)
        val rw = p.textWidth(release)
        val dw = p.textWidth(decay)
        if (aw <= w) p.text(attack, x, ly, pal.quiet)
        if (aw + 6 + rw <= w) p.text(release, x + w - rw, ly, pal.quiet)
        val room = w - aw - rw - 12
        if (dw <= room) {
            val centre = x + ((fxA + if (holdMs > 0f) fxH else fxD) / 2).roundToInt() - dw / 2
            p.text(decay, centre.coerceIn(x + aw + 6, x + w - rw - 6 - dw), ly, pal.quiet)
        }
    }

    /** "OFF" beside the end of the held part: above the curve where there is room, else under it in a tall plot. */
    private fun off(p: Px, x: Int, y: Int, w: Int, pal: FmCartPalette) {
        val at = fxH.roundToInt()
        val left = if (at + 2 + 17 <= w) at + 2 else at - 19
        if (left < 0) return
        var highest = Int.MAX_VALUE
        var lowest = Int.MIN_VALUE
        for (i in left until minOf(w, left + 17)) { highest = minOf(highest, top[i]); lowest = maxOf(lowest, low[i]) }
        val row = if (highest >= 9) 0 else if (rows >= 40) lowest + 3 else return
        if (row + 7 <= rows - 1) p.text("OFF", x + left, y + row, pal.text)
    }

    private companion object {
        const val POINTS = 64

        /** A plot at least this tall draws its line two rows thick. */
        const val THICK_ROWS = 60
    }
}

/**
 * The drum pitch sweep of the FM kit ([FmCart]): the pitch over the first half second of a note, starting some
 * semitones from the note and moving toward its end at a fixed speed, then holding; flat at the note when there is
 * no sweep. [set] names the sweep, [plot] draws the bare line into a box, [graph] the line with its axis lettering.
 */
internal class FmCartSweep {
    private var start = 0
    private var end = 0
    private var speed = 0
    private var active = false
    private var ticks = 1
    private var hi = 2
    private var lo = -2
    private var known = false

    /** The lettering beside the highest and the lowest pitch of the graph: semitones from the note, or "NOTE". */
    var high = NOTE
        private set
    var low = NOTE
        private set

    /**
     * From [start] semitones toward [end] at [speed]/16 semitones a player tick, over [ticks] ticks (half a second);
     * [active] false is no sweep. Cheap when nothing changed.
     */
    fun set(start: Int, end: Int, speed: Int, active: Boolean, ticks: Int) {
        if (known && start == this.start && end == this.end && speed == this.speed && active == this.active && ticks == this.ticks) return
        known = true
        this.start = start; this.end = end; this.speed = speed; this.active = active; this.ticks = ticks.coerceAtLeast(1)
        val a = if (active) start else 0
        val b = if (active) end else 0
        hi = maxOf(0, a, b) + 2
        lo = minOf(0, a, b) - 2
        high = if (hi - 2 == 0) NOTE else FmInstrumentPainter.signed(hi - 2)
        low = if (lo + 2 == 0) NOTE else FmInstrumentPainter.signed(lo + 2)
    }

    private fun rowOf(semitones: Float, h: Int, t: Int): Int = (h - t) - ((h - t) * (semitones - lo) / (hi - lo)).roundToInt()

    /** The highest and the lowest pitch the sweep reaches, in semitones from the note: 0 where it never goes that way. */
    val top: Int get() = hi - 2
    val bottom: Int get() = lo + 2

    /**
     * The row, counted from the top of a [plot] [h] rows tall and [t] pixels thick, of the pitch [semitones] from the
     * note: for a caller that letters the scale itself. The scale runs two semitones past [top] and [bottom].
     */
    fun row(semitones: Int, h: Int, t: Int): Int = rowOf(semitones.toFloat(), h, t)

    /** The pitch line in the box [x], [y], [w], [h], [t] pixels thick, over a dotted rule at the note's own pitch. */
    fun plot(p: Px, x: Int, y: Int, w: Int, h: Int, pal: FmCartPalette, line: Int, t: Int = 1) {
        if (w < 4 || h < 4) return
        val right = x + w - t
        FmCart.dots(p, x, y + rowOf(0f, h, t), w, 1, pal.dim)
        if (!active) { FmCart.line(p, x, y + rowOf(0f, h, t), right, y + rowOf(0f, h, t), line, t); return }
        val distance = (end - start).toFloat()
        val reach = if (speed <= 0) Float.MAX_VALUE else abs(distance) * 16f / speed
        if (reach >= ticks) {
            val moved = speed / 16f * ticks * if (distance > 0) 1 else -1
            FmCart.line(p, x, y + rowOf(start.toFloat(), h, t), right, y + rowOf(start + moved, h, t), line, t)
        } else {
            val turn = x + ((w - t) * reach / ticks).roundToInt()
            FmCart.line(p, x, y + rowOf(start.toFloat(), h, t), turn, y + rowOf(end.toFloat(), h, t), line, t)
            FmCart.line(p, turn, y + rowOf(end.toFloat(), h, t), right, y + rowOf(end.toFloat(), h, t), line, t)
        }
    }

    /**
     * The graph with its lettering in the box [x], [y], [w], [h]: the first of [title] that fits on a line above
     * (null leaves it out), the highest and lowest pitch at the left, "NOTE" at the note's own pitch, and [span],
     * the time the graph covers, under its right end.
     */
    fun graph(p: Px, x: Int, y: Int, w: Int, h: Int, pal: FmCartPalette, line: Int, title: Array<String>? = null, span: String = "0.5 S") {
        var py = y
        if (title != null) {
            FmCart.options(p, title, x, y, w, pal.quiet)
            py += 9
        }
        val gutter = maxOf(p.textWidth(high), p.textWidth(low), p.textWidth(NOTE)) + 4
        val ph = y + h - py - 9
        val pw = w - gutter
        if (ph < 12 || pw < 12) return
        val t = if (ph >= 40) 2 else 1
        plot(p, x + gutter, py, pw, ph, pal, line, t)
        val right = x + gutter - 4
        val topRow = (py + rowOf((hi - 2).toFloat(), ph, t) - 3).coerceAtLeast(py)
        val bottomRow = (py + rowOf((lo + 2).toFloat(), ph, t) - 3).coerceAtMost(py + ph - 4)
        val noteRow = py + rowOf(0f, ph, t) - 3
        p.textRight(high, right, topRow, if (high == NOTE) pal.quiet else pal.text)
        if (bottomRow - topRow >= 9) p.textRight(low, right, bottomRow, if (low == NOTE) pal.quiet else pal.text)
        if (high != NOTE && low != NOTE && noteRow - topRow >= 9 && bottomRow - noteRow >= 9) p.textRight(NOTE, right, noteRow, pal.quiet)
        p.textRight(span, x + w, y + h - 7, pal.quiet)
    }

    private companion object {
        const val NOTE = "NOTE"
    }
}

/**
 * How often the arrangement plays each sound slot, for the FM kit ([FmCart]): rows of every pattern in the order
 * list, each pattern counted once, as the classic editors count them. Counted again only when the song's patterns or
 * orders change.
 */
internal class FmCartUsage(private val slots: Int) {
    private var patterns: Any? = null
    private var orders: Any? = null
    private val rows = IntArray(slots + 1)
    private val counted = HashSet<Int>()

    private val wording = Array(4) { "" }
    private var wordedRows = -1
    private var wordedLead: String? = null

    /** Rows of [song]'s arrangement that play [slot] (1-based). */
    fun rows(song: Song, slot: Int): Int {
        if (song.patterns !== patterns || song.orders !== orders) {
            patterns = song.patterns
            orders = song.orders
            rows.fill(0)
            counted.clear()
            for (pattern in song.orders) {
                if (!counted.add(pattern)) continue
                val tracks = song.patterns[pattern].tracks
                for (channel in 0 until song.channelCount()) for (cell in tracks[channel]) {
                    if (cell.instrument in 1..slots) rows[cell.instrument]++
                }
            }
        }
        return if (slot in 1..slots) rows[slot] else 0
    }

    /**
     * The usage of [slot] worded for [org.thortracker.ui.cart.CartSound.header]'s detail, longest first: [lead]
     * (what kind of sound it is, with its own separator) before "USED ON 12 ROWS", then that alone, "12 ROWS" and
     * "×12". The same array every call, rewritten only when the count or the lead changes.
     */
    fun detail(song: Song, slot: Int, lead: String = ""): Array<String> {
        val n = rows(song, slot)
        if (n == wordedRows && lead == wordedLead) return wording
        wordedRows = n
        wordedLead = lead
        if (n == 0) {
            wording[0] = lead + "NOT USED IN THE ARRANGEMENT YET"; wording[1] = "NOT USED YET"; wording[2] = "UNUSED"; wording[3] = "×0"
        } else {
            val unit = if (n == 1) "ROW" else "ROWS"
            wording[0] = lead + "USED ON $n $unit"; wording[1] = "USED ON $n $unit"; wording[2] = "$n $unit"; wording[3] = "×$n"
        }
        return wording
    }
}
