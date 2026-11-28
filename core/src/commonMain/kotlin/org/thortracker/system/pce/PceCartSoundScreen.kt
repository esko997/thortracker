package org.thortracker.system.pce

import kotlin.math.abs
import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.system.nes.CartEnvelopePlot
import org.thortracker.ui.cart.CartWaveArt
import org.thortracker.ui.cart.CartWaveLook
import org.thortracker.ui.cart.CartWaveTable
import org.thortracker.ui.cart.Px

/**
 * The PC Engine's display as the Sound screen uses it, beside the wave window the Wave view already has
 * ([org.thortracker.ui.cart.CartWaveGrid] in [PceCartWavePainter.LOOK]). Everything here is drawn in that look: the
 * near-black of an arcade attract screen, a field of blue cells, bars lit by height in four bands like a level
 * meter, white tops and lettering. Every colour is one the machine's video chip can make (three bits a channel).
 *
 * The chip's values are all five bits wide (a wave's sample, a channel's volume, a frame of the D/A), so one scale
 * of 32 levels serves every picture: [PceCartMeter] is that scale, and the level over time, the noise generator's
 * output and a recording are all drawn on it.
 */
internal object PceCartSoundScreen {
    val LOOK: CartWaveLook = PceCartWavePainter.LOOK

    const val LEVELS = 32
    const val TOP = LEVELS - 1

    /** Rows of a window's caption, as [org.thortracker.ui.cart.CartWaveGrid] keeps them. */
    const val CAPTION = 11

    /** Columns left of a field for the level axis: two hex digits, a pixel before and three after. */
    const val AXIS = 15

    /** The wave table without the digits under its columns, for a window too low to hold them. */
    val PLAIN = CartWaveTable(0, TOP, LEVELS, false, 0, false, intArrayOf(31, 23, 15, 7, 0), Array(LEVELS) { hex2(it) })
    val DIGITS = CartWaveTable.BITS5

    /** The cursor on this display: the machine's own yellow, where the rest of the app uses its gold. */
    val GOLD = LOOK.label
    val BANDS: IntArray = LOOK.bands ?: intArrayOf(LOOK.fill)

    /** The strip the page tabs stand on, a tab that is not showing, and the loop region of a plot. */
    const val TAB_BAND = 0xFF002492.toInt()
    const val LOOP_FILL = 0xFF004992.toInt()
    private const val GREEN = 0xFF24DB49.toInt()

    /** A plot per envelope: the volume is a level meter, the others one colour each. */
    private fun colours(bar: Int, bands: IntArray?) = CartEnvelopePlot.Colours(
        back = LOOK.cell, rule = LOOK.faint, zero = LOOK.rule, bar = bar, cap = LOOK.ink, muted = LOOK.faint,
        loop = GOLD, loopFill = LOOP_FILL, release = LOOK.warn, text = LOOK.ink, quiet = LOOK.dim,
        cursor = GOLD, held = LOOK.ink, idle = LOOK.rule, flash = LOOK.ink, bands = bands,
    )

    val PLOT = arrayOf(colours(LOOK.fill, BANDS), colours(GREEN, null), colours(LOOK.dim, null), colours(LOOK.fill, null))

    // ---- noise ---------------------------------------------------------------------------------------------------

    private const val NOISE_STEPS = 2048

    /**
     * The noise generator's output, step by step: the low bit of an 18-bit shift register fed by the exclusive or
     * of its bits 0, 1, 11, 12 and 17, which is how the HuC6280's generator is usually described. It is a picture of
     * the kind of signal the chip makes, high or low at random, not a trace of a particular note.
     */
    private val NOISE = BooleanArray(NOISE_STEPS).also {
        var s = 1
        for (i in -4096 until NOISE_STEPS) {
            if (i >= 0) it[i] = s and 1 != 0
            val bit = (s xor (s shr 1) xor (s shr 11) xor (s shr 12) xor (s shr 17)) and 1
            s = (s shr 1) or (bit shl 17)
        }
    }

    fun noise(i: Int): Boolean = NOISE[i.mod(NOISE_STEPS)]

    /** One cycle's worth of that output as a wave, for the small pictures of a noise sound. */
    val NOISE_ART: List<Int> = List(16) { if (noise(it + 5)) TOP else 0 }

    /** How wide one step of the generator is drawn at noise rate [rate] (0 slowest .. 31 fastest), [most] at the slowest. */
    fun noiseStep(rate: Int, most: Int): Int = 1 + (TOP - rate.coerceIn(0, TOP)) * (most - 1) / TOP

    /** The generator's output across [meter]'s field from step [offset] on: full swing or nothing, [step] pixels a step. */
    fun noise(p: Px, meter: PceCartMeter, step: Int, offset: Int) {
        val right = meter.x + meter.width
        var cx = meter.x
        var i = offset
        while (cx < right) {
            meter.bar(p, cx, minOf(step, right - cx), if (noise(i)) TOP else 0, false)
            cx += step
            i++
        }
    }

    // ---- small pictures --------------------------------------------------------------------------------------------

    private val SINE: List<Int> = PcePresets.WAVES[0].second
    private val BLOB = intArrayOf(1, 3, 7, 5, 7, 5, 3, 5, 3, 3, 1, 3, 1, 1)

    /** A kind as a picture [h] rows tall: a wave's cycle, the generator's random steps, a recording dying away. */
    fun kind(p: Px, kind: Int, x: Int, y: Int, w: Int, h: Int, ink: Int) {
        when (kind) {
            0 -> CartWaveArt.line(p, x, y, w, h, SINE, 0, TOP, ink)
            1 -> CartWaveArt.line(p, x, y, w, h, NOISE_ART, 0, TOP, ink)
            else -> for (c in 0 until w) {
                val tall = (BLOB[c * BLOB.size / w] * h / 7).coerceIn(1, h)
                p.rect(x + c, y + (h - tall) / 2, 1, tall, ink)
            }
        }
    }

    /** A volume contour as a picture: [levels] over time, as bars. */
    fun contour(p: Px, levels: IntArray, x: Int, y: Int, w: Int, h: Int, ink: Int) {
        for (c in 0 until w) {
            val tall = 1 + levels[c * levels.size / w] * (h - 1) / TOP
            p.rect(x + c, y + h - tall, 1, tall, ink)
        }
    }

    /** A motion as a picture: the note over time, still, wobbling, rising or falling. */
    fun motion(p: Px, k: Int, x: Int, y: Int, w: Int, h: Int, ink: Int) {
        val cw = maxOf(1, w / 4)
        var before = -1
        for (s in 0..3) {
            val level = when (k) { 1 -> if (s % 2 == 0) 1 else 3; 2 -> s; 3 -> 3 - s; else -> 1 }
            val yy = y + h - 1 - level * (h - 1) / 3
            val sx = x + s * cw
            p.rect(sx, yy, if (s == 3) w - 3 * cw else cw, 1, ink)
            if (before >= 0 && before != yy) p.rect(sx, minOf(before, yy), 1, abs(before - yy) + 1, ink)
            before = yy
        }
    }
}

/**
 * The scale every picture of the PC Engine's display is drawn on: 32 levels, a whole number of pixel rows each,
 * over a field of cells. It is laid out to match the wave window beside it ([place]), so a level stands on the same
 * rows in every window of a screen. Nothing here allocates.
 */
internal class PceCartMeter(private val look: CartWaveLook) {
    /** The field: its top-left pixel, its width, and the rows its 32 levels take. */
    var x = 0
        private set
    var y = 0
        private set
    var width = 0
        private set
    var rows = 0
        private set

    /** Whether a level is at least three rows, so the field is drawn as cells with a line between levels. */
    var lattice = false
        private set
    private var per = 1

    /** Rows the field is drawn on: a lattice ends on a cell, not on the line under it. */
    val height: Int get() = if (lattice) rows - 1 else rows
    val floor: Int get() = y + height

    fun place(x: Int, y: Int, width: Int, rows: Int) {
        this.x = x
        this.y = y
        this.width = width
        this.rows = rows
        per = rows / PceCartSoundScreen.LEVELS
        lattice = rows % PceCartSoundScreen.LEVELS == 0 && per >= 3
    }

    /** The first pixel row of [level]'s band. */
    fun top(level: Int): Int = y + (PceCartSoundScreen.TOP - level) * rows / PceCartSoundScreen.LEVELS

    /** The first of the rows a bar at [level] is topped with. */
    private fun capTop(level: Int): Int = if (lattice) top(level) else top(level).coerceIn(y, y + height - 2)

    /**
     * The empty field. With [pitch] above 0 it is ruled for bars standing that far apart, as the wave window is:
     * cells with a line between levels where a level is tall enough, else a rule at each quarter of the range. With
     * [pitch] 0 it is for a picture that runs on without columns (a recording, the noise generator): plain, with
     * the quarters marked quietly.
     */
    fun field(p: Px, pitch: Int) {
        p.rect(x, y, width, height, look.cell)
        if (pitch <= 0) {
            for (q in 1..3) p.rect(x, top(q * 8 - 1) - 1, width, 1, look.faint)
            return
        }
        if (!lattice) for (q in 1..3) p.rect(x, top(q * 8 - 1) - 1, width, 1, look.rule)
        var cx = x + pitch - 1
        while (cx < x + width) { p.rect(cx, y, 1, height, look.line); cx += pitch }
        if (lattice) for (j in 1 until PceCartSoundScreen.LEVELS) p.rect(x, y + j * per - 1, width, 1, look.line)
    }

    /** A bar from the floor to [level]: lit by height in the look's bands under a white top, or all white when [lit]. */
    fun bar(p: Px, bx: Int, bw: Int, level: Int, lit: Boolean) {
        val l = level.coerceIn(0, PceCartSoundScreen.TOP)
        val t = capTop(l)
        val cap = if (lattice) per - 1 else 2
        if (lit) p.rect(bx, t, bw, floor - t, look.ink)
        else {
            body(p, bx, bw, t + (if (lattice) per else 2), floor)
            p.rect(bx, t, bw, cap, look.ink)
        }
    }

    /** The rows from level [hi] down to level [lo] of one column, lit by height: a recording's swing over a moment. */
    fun span(p: Px, bx: Int, bw: Int, lo: Int, hi: Int) {
        val from = top(hi.coerceIn(0, PceCartSoundScreen.TOP))
        val to = minOf(top(lo.coerceIn(0, PceCartSoundScreen.TOP) - 1), floor)
        body(p, bx, bw, from, if (to - from < 1) from + 1 else to)
    }

    /** Solid rows [from] until [to] of one column, each in the colour of the band it is in. */
    private fun body(p: Px, bx: Int, bw: Int, from: Int, to: Int) {
        if (to <= from) return
        val bands = PceCartSoundScreen.BANDS
        val n = bands.size
        for (b in 0 until n) {
            val a = maxOf(from, top((b + 1) * PceCartSoundScreen.LEVELS / n - 1))
            val z = minOf(to, top(b * PceCartSoundScreen.LEVELS / n - 1))
            if (z > a) p.rect(bx, a, bw, z - a, bands[b])
        }
    }

    /** The level axis ending at column [right]: the top of each band named in the band's colour, as the wave window names them. */
    fun axis(p: Px, right: Int) {
        val bands = PceCartSoundScreen.BANDS
        for (level in PceCartSoundScreen.PLAIN.axisLevels) {
            val ty = if (lattice) top(level) + (per - 8) / 2 else capTop(level) - 3
            p.textRight(PceCartSoundScreen.PLAIN.text(level), right, ty, bands[(level * bands.size / PceCartSoundScreen.LEVELS).coerceIn(0, bands.size - 1)])
        }
    }
}

/**
 * A recording cut into columns for drawing: the lowest and the highest frame of each column's share of the sample.
 * A column's share runs on to the first frame of the next column's, so the trace is unbroken where the sample moves
 * far between two columns. It is worked out from the stored frames when the sample or the width changes and kept, so
 * a frame that changes nothing reads two small arrays and never the sample itself. A sample shorter than the room
 * is stretched over it: its frames then take a column or more each.
 */
internal class PceCartRecording {
    private var from: List<Int>? = null
    private var lo = IntArray(0)
    private var hi = IntArray(0)

    /** Columns in use, one pixel each: the room it was last cut for, or 0 when there is nothing to show. */
    var width = 0
        private set

    /** How often the frames were read, for tests. */
    var builds = 0
        private set

    /** Cuts [data] to fit [room] pixels; does nothing when it already has. */
    fun fit(data: List<Int>, room: Int) {
        val columns = if (data.isEmpty()) 0 else room.coerceAtLeast(0)
        if (data === from && columns == width) return
        from = data
        width = columns
        builds++
        if (columns == 0) return
        val n = data.size
        if (lo.size < columns) { lo = IntArray(columns); hi = IntArray(columns) }
        for (k in 0 until columns) {
            val a = (k.toLong() * n / columns).toInt()
            val b = minOf(((k + 1).toLong() * n / columns).toInt(), n - 1)
            var low = PceCartSoundScreen.TOP
            var high = 0
            for (i in a..maxOf(a, b)) { val v = data[i].coerceIn(0, PceCartSoundScreen.TOP); if (v < low) low = v; if (v > high) high = v }
            lo[k] = low
            hi[k] = high
        }
    }

    fun low(column: Int): Int = lo[column]
    fun high(column: Int): Int = hi[column]

    /** The column, counted from the picture's left edge, where frame [frame] of [size] starts. */
    fun offsetOf(frame: Int, size: Int): Int = if (width == 0 || size <= 0) 0 else (frame.toLong() * width / size).toInt().coerceIn(0, width - 1)

    /** The recording on [meter]'s scale, its left edge at [x]. */
    fun draw(p: Px, meter: PceCartMeter, x: Int) {
        for (k in 0 until width) meter.span(p, x + k, 1, lo[k], hi[k])
    }

    /** The recording as a small picture in one colour, [h] rows tall. */
    fun thumb(p: Px, x: Int, y: Int, h: Int, color: Int) {
        for (k in 0 until width) {
            val t = y + (h - 1) - hi[k] * (h - 1) / PceCartSoundScreen.TOP
            val b = y + (h - 1) - lo[k] * (h - 1) / PceCartSoundScreen.TOP
            p.rect(x + k, t, 1, b - t + 1, color)
        }
    }
}
