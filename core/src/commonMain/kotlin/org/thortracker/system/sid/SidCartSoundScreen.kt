package org.thortracker.system.sid

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sqrt
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.Px

/**
 * The sixteen colours of the Commodore 64's VIC-II (the Colodore measurement of the PAL chip), by the names the
 * machine's manual gives them. Everything on the SID editor's own display is drawn in these and nothing else.
 *
 * How the display uses them: the screen is [BLUE] inside a [LIGHT_BLUE] border, as the machine starts up. Lettering to
 * read is [LIGHT_GREY], lettering to pass over and every rule is [LIGHT_BLUE] (the machine's own text colour, too
 * faint on blue for anything that must be read). The cursor is [YELLOW], the palette's gold, and [WHITE] while a
 * value is held or has just changed. Pictures take one bright colour over its darker partner: the oscillator
 * [CYAN], the envelope [LIGHT_GREEN] over [GREEN], the filter [LIGHT_RED] over [PURPLE]. A row that cannot play is
 * white on [RED].
 */
internal object SidCartVic {
    const val BLACK = 0xFF000000.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()
    const val RED = 0xFF813338.toInt()
    const val CYAN = 0xFF75CEC8.toInt()
    const val PURPLE = 0xFF8E3C97.toInt()
    const val GREEN = 0xFF56AC4D.toInt()
    const val BLUE = 0xFF2E2C9B.toInt()
    const val YELLOW = 0xFFEDF171.toInt()
    const val ORANGE = 0xFF8E5029.toInt()
    const val BROWN = 0xFF553800.toInt()
    const val LIGHT_RED = 0xFFC46C71.toInt()
    const val DARK_GREY = 0xFF4A4A4A.toInt()
    const val GREY = 0xFF7B7B7B.toInt()
    const val LIGHT_GREEN = 0xFFA9FF9F.toInt()
    const val LIGHT_BLUE = 0xFF706DEB.toInt()
    const val LIGHT_GREY = 0xFFB2B2B2.toInt()

    val ALL = intArrayOf(
        BLACK, WHITE, RED, CYAN, PURPLE, GREEN, BLUE, YELLOW, ORANGE, BROWN, LIGHT_RED, DARK_GREY, GREY, LIGHT_GREEN, LIGHT_BLUE, LIGHT_GREY,
    )

    // The roles, so the drawing code says what a colour is for.
    const val SCREEN = BLUE
    const val BORDER = LIGHT_BLUE
    const val TEXT = LIGHT_GREY
    const val QUIET = LIGHT_BLUE
    const val CURSOR = YELLOW
    const val HELD = WHITE
}

/**
 * The Commodore 64's screen as the chip's own display: a blue screen of whole 8-by-8 character cells in a light blue
 * border, inside the frame every Cartridge display has. Lettering stands on the cells' rows (the app's one typeface,
 * six pixels a letter, so a row holds more letters than the machine's forty columns would), and a highlighted line is
 * a bar of reverse video one cell tall, as a program on the machine would mark it.
 *
 * Positions are given the way the drawing thinks of them: a column of pixels from the screen's left edge and a cell
 * row from its top. [open] lays the screen out and remembers where it is, so touches can be turned back into rows.
 */
internal class SidCartScreen {
    /** The screen's left edge and top row on the canvas, and its size in cells. */
    var x = 0
        private set
    var y = 0
        private set
    var cols = 0
        private set
    var rows = 0
        private set

    val width: Int get() = cols * CELL
    val height: Int get() = rows * CELL + 1

    /**
     * Draws the frame, the border and the empty screen in the box at [fx], [fy] of [fw] by [fh] canvas pixels.
     * [border] is the least border to leave on every side; what does not make a whole cell is added to it. [band]
     * asks for a top border at least that tall and the screen right under it, for a line of tabs in the border.
     */
    fun open(p: Px, fx: Int, fy: Int, fw: Int, fh: Int, border: Int, band: Int = 0) {
        p.frame(fx, fy, fw, fh, SidCartVic.BORDER, Cart.FOG)
        val iw = fw - 4
        val ih = fh - 4
        val above = maxOf(border, band)
        cols = ((iw - 2 * border) / CELL).coerceAtLeast(1)
        rows = ((ih - above - border - 1) / CELL).coerceAtLeast(1)
        x = fx + 2 + (iw - cols * CELL) / 2
        y = if (band > 0) fy + 2 + above else fy + 2 + (ih - rows * CELL - 1) / 2
        p.rect(x, y, width, height, SidCartVic.SCREEN)
    }

    /** The top pixel row of the lettering of cell row [row]. */
    fun top(row: Int): Int = y + 1 + row * CELL

    /** The cell row a canvas row lies in (it may be outside the screen). */
    fun rowAt(py: Int): Int = if (py < y) -1 else (py - y) / CELL

    fun text(p: Px, s: String, at: Int, row: Int, color: Int) = p.text(s, x + at, top(row), color)

    fun textRight(p: Px, s: String, right: Int, row: Int, color: Int) = p.textRight(s, x + right, top(row), color)

    /** A bar of reverse video: the whole cell row from [at], [w] pixels wide. */
    fun bar(p: Px, at: Int, row: Int, w: Int, color: Int) = p.rect(x + at, top(row) - 1, w, CELL + 1, color)

    /** [s] in reverse video: [ink] on a bar of [back] one pixel wider than the word on each side. */
    fun reverse(p: Px, s: String, at: Int, row: Int, back: Int, ink: Int) {
        bar(p, at - 1, row, p.textWidth(s) + 2, back)
        text(p, s, at, row, ink)
    }

    /** A line through the middle of a cell row, as the machine's line-drawing characters make one. */
    fun rule(p: Px, at: Int, row: Int, w: Int, color: Int = SidCartVic.QUIET) = p.rect(x + at, top(row) + 3, w, 1, color)

    companion object {
        const val CELL = 8
    }
}

/**
 * The pictures of the SID editor: a waveform, the envelope's shape, the filter's response, a level gauge. They are
 * built as a program on the machine would build them, from blocks on the character grid and from stepped lines, in
 * whole pixels. A caller gives the colours, so the same pictures serve the blue screen and, in one ink, the choice
 * chips and the slot strip. Nothing here allocates.
 */
internal class SidCartPictures {
    /** Where the last [adsr] put the ends of its attack, its decay and its held part, as columns from its left edge. */
    var attackEnd = 0
        private set
    var decayEnd = 0
        private set
    var holdEnd = 0
        private set

    /**
     * A stepped line across [w] columns from [x]: column i stands [level] rows above the bottom row of a box [h]
     * tall at [y], and neighbours are joined so the line never breaks. [thick] is the line's height.
     */
    private inline fun line(p: Px, x: Int, y: Int, w: Int, h: Int, color: Int, thick: Int, level: (Int) -> Int) {
        var before = Int.MIN_VALUE
        var start = 0
        for (i in 0..w) {
            val yy = if (i == w) Int.MAX_VALUE else y + h - thick - level(i).coerceIn(0, h - thick)
            if (yy == before) continue
            if (before != Int.MIN_VALUE && i > start) p.rect(x + start, before, i - start, thick, color)
            if (i == w) break
            if (before != Int.MIN_VALUE) {
                val wide = if (thick > 1 && abs(before - yy) > 4) 2 else 1
                p.rect(x + i - (wide - 1), minOf(before, yy), wide, abs(before - yy) + thick, color)
                start = i + 1
            } else start = i
            before = yy
        }
    }

    /**
     * One of the SID's four waveforms ([TRIANGLE], [SAW], [PULSE], [NOISE]) across the box, [period] columns to a
     * cycle and moved along by [phase] columns. [duty] is the pulse's width in 4096ths. Noise is blocks of the
     * character grid, [seed] choosing which.
     */
    fun wave(p: Px, x: Int, y: Int, w: Int, h: Int, kind: Int, duty: Int, period: Int, phase: Int, color: Int, thick: Int = 2, seed: Int = 0) {
        if (w <= 0 || h <= thick) return
        if (kind == NOISE) { noise(p, x, y, w, h, color, if (thick > 1) 4 else 2, seed); return }
        val per = period.coerceAtLeast(4)
        val amp = h - thick
        val up = (per * duty / 4096).coerceIn(1, per - 1)
        line(p, x, y, w, h, color, thick) { i ->
            val ph = (i + phase).mod(per)
            when (kind) {
                TRIANGLE -> if (ph * 2 < per) ph * 2 * amp / per else (per - ph) * 2 * amp / per
                SAW -> ph * amp / (per - 1)
                else -> if (ph < up) amp else 0
            }
        }
    }

    /** Noise: a block of the grid at an unpredictable height in every column, the same for the same [seed]. */
    private fun noise(p: Px, x: Int, y: Int, w: Int, h: Int, color: Int, block: Int, seed: Int) {
        val levels = (h / block).coerceAtLeast(1)
        var i = 0
        while (i * block < w) {
            var s = (i + 1 + seed * 31) * 1103515245 + 12345
            s = s xor (s ushr 13)
            val level = ((s ushr 8) and 0x7FFF) % levels
            p.rect(x + i * block, y + h - (level + 1) * block, minOf(block, w - i * block), block, color)
            i++
        }
    }

    /**
     * The envelope: attack to the top, decay to the sustain level, a held stretch, release after OFF. As on the
     * original screen the parts are as wide as the square roots of their times, and decay and release fall the way
     * the chip's counter slows down. It is a staircase of [step]-wide columns in [fill] under an edge of [edge];
     * [guide] dots the sustain level and the ends of attack and decay, [off] the moment of OFF. [playMs] at 0 or
     * above lights the column the note has reached that long after it started.
     */
    fun adsr(
        p: Px, x: Int, y: Int, w: Int, h: Int, attack: Int, decay: Int, sustain: Int, release: Int,
        edge: Int, fill: Int, guide: Int, off: Int, step: Int, playMs: Long = -1L, lit: Int = SidCartVic.WHITE,
    ) {
        if (w < step * 4 || h < 6) return
        val a = SidInstrumentView.ATTACK_MS[attack and 15].toFloat()
        val d = 3f * SidInstrumentView.ATTACK_MS[decay and 15]
        val r = 3f * SidInstrumentView.ATTACK_MS[release and 15]
        val wa = sqrt(a)
        val wd = sqrt(d)
        val wr = sqrt(r)
        val total = wa + wd + HOLD_WEIGHT + wr
        val level = (sustain and 15) / 15f
        val xA = w * wa / total
        val xD = xA + w * wd / total
        val xH = xD + w * HOLD_WEIGHT / total
        attackEnd = xA.roundToInt()
        decayEnd = xD.roundToInt()
        holdEnd = xH.roundToInt()
        val base = y + h - 1
        val span = h - 3
        // The guides lie behind the shape.
        val sy = base - (level * span).roundToInt() - 1
        var gx = 0
        while (gx < w) { p.rect(x + gx, sy, 1, 1, guide); gx += 4 }
        var gy = y
        while (gy < base) {
            p.rect(x + attackEnd, gy, 1, 1, guide)
            p.rect(x + decayEnd, gy, 1, 1, guide)
            p.rect(x + holdEnd, gy, 1, 2, off)
            gy += 4
        }
        val playAt = when {
            playMs < 0 -> -1
            playMs < a -> (xA * playMs / a).toInt()
            playMs < a + d -> (xA + (xD - xA) * (playMs - a) / d).toInt()
            else -> decayEnd + step
        }
        var before = -1
        var c = 0
        while (c * step < w) {
            val cw = minOf(step, w - c * step)
            val mid = c * step + cw / 2f
            val l = when {
                mid < xA -> ((c * step + cw) / xA).coerceAtMost(1f)
                mid < xD -> level + (1f - level) * exp(-4f * (mid - xA) / (xD - xA))
                mid < xH -> level
                else -> ((mid - xH) / (w - xH)).let { level * exp(-4f * it) * (1f - it) }
            }
            val rise = (l * span).roundToInt()
            val top = base - rise
            if (rise > 0) p.rect(x + c * step, top, cw, rise, fill)
            val from = if (before < 0) top else minOf(before, top)
            val to = if (before < 0) top else maxOf(before, top)
            val here = playAt >= c * step && playAt < c * step + cw
            p.rect(x + c * step, from - 2, cw, to - from + 2, if (here) lit else edge)
            before = top
            c++
        }
        p.rect(x, base, w, 1, guide)
    }

    /**
     * What the filter lets through, low notes on the left: a line that is high where the [passband] bits
     * ([SidTables.LOWPASS], [SidTables.BANDPASS], [SidTables.HIGHPASS]) pass, turning at [cutoff] (0..255), with a
     * peak there as tall as the [resonance] (0..15). It pictures the settings; it does not claim a measured curve.
     */
    fun response(p: Px, x: Int, y: Int, w: Int, h: Int, passband: Int, cutoff: Int, resonance: Int, color: Int, thick: Int = 2) {
        if (w < 6 || h <= thick) return
        val amp = h - thick
        val pass = amp * 2 / 3
        val slope = (w / 3).coerceAtLeast(2)
        val fc = (w * cutoff.coerceIn(0, 255) / 255).coerceIn(slope / 2, w - 1 - slope / 2)
        line(p, x, y, w, h, color, thick) { i ->
            var g = 0
            if (passband and SidTables.LOWPASS != 0) g = maxOf(g, if (i <= fc) pass else pass - (i - fc) * pass / slope)
            if (passband and SidTables.HIGHPASS != 0) g = maxOf(g, if (i >= fc) pass else pass - (fc - i) * pass / slope)
            if (passband and SidTables.BANDPASS != 0) g = maxOf(g, pass - abs(i - fc) * pass * 2 / slope)
            val peak = (amp - pass) * resonance.coerceIn(0, 15) / 15
            if (passband and 0x70 != 0) g += maxOf(0, peak - abs(i - fc) * peak * 3 / slope)
            g
        }
    }

    /** A pulse or filter program's value over its first [count] ticks, [low] at the bottom of the box and [max] at its top. */
    fun trace(p: Px, x: Int, y: Int, w: Int, h: Int, values: IntArray, count: Int, max: Int, color: Int, thick: Int = 2, low: Int = 0) {
        if (w <= 0 || h <= thick || count <= 0 || max <= low) return
        val amp = h - thick
        line(p, x, y, w, h, color, thick) { i -> (values[(i * count / w).coerceIn(0, count - 1)].coerceIn(low, max) - low) * amp / (max - low) }
    }

    /**
     * A wave program's first [count] ticks as a strip of notes: every tick stands as high as its pitch, around the
     * played note in the middle of the box (the box holds the furthest the program goes, an octave at least), or,
     * for a note of its own as drums use, across the whole box. A tick is [tone] while a waveform sounds, [hiss] while it is noise and [quiet] with the gate off.
     */
    fun roll(p: Px, x: Int, y: Int, w: Int, h: Int, run: SidCartRun, count: Int, tone: Int, hiss: Int, quiet: Int) {
        if (w <= 0 || h < 6 || count <= 0) return
        val mid = y + h / 2
        val reach = h / 2 - 1
        var start = 0
        var beforeY = Int.MIN_VALUE
        var beforeInk = 0
        for (i in 0..w) {
            var yy = Int.MAX_VALUE
            var ink = 0
            if (i < w) {
                val t = (i * count / w).coerceIn(0, count - 1)
                val note = run.noteAt[t]
                val wave = run.valueAt[t]
                yy = if (note >= SidCartRun.ABSOLUTE) y + h - 2 - (note - SidCartRun.ABSOLUTE) * (h - 2) / 95
                else mid - (note * reach / run.reach).coerceIn(-reach, reach)
                ink = if (wave < 0 || wave and SidTables.GATE == 0) quiet else if (wave and SidTables.NOISE != 0) hiss else tone
            }
            if (yy == beforeY && ink == beforeInk) continue
            if (beforeY != Int.MIN_VALUE && i > start) p.rect(x + start, beforeY, i - start, 2, beforeInk)
            start = i
            beforeY = yy
            beforeInk = ink
        }
    }

    /** A vibrato over [ticks] ticks: level until [delay], then the pitch turning every [speed] ticks, as the original draws it. */
    fun wobble(p: Px, x: Int, y: Int, w: Int, h: Int, delay: Int, speed: Int, ticks: Int, color: Int, thick: Int = 2) {
        if (w <= 0 || h <= thick + 2) return
        val amp = (h - thick) / 2
        val period = 2f * maxOf(1, speed)
        line(p, x, y, w, h, color, thick) { i ->
            val t = i * ticks / w.toFloat()
            val swing = if (t < delay) 0f else {
                val f = ((t - delay) / period + 0.25f) % 1f
                if (f < 0.5f) 4f * f - 1f else 3f - 4f * f
            }
            amp + (swing * amp * 0.9f).roundToInt()
        }
    }

    /** A level as a bar the machine's part-filled characters would make: [value] of [max] across [w] columns. */
    fun gauge(p: Px, x: Int, y: Int, w: Int, h: Int, value: Int, max: Int, on: Int, off: Int) {
        if (w <= 0 || max <= 0) return
        val lit = (w * value.coerceIn(0, max) / max).coerceIn(0, w)
        p.rect(x, y, w, h, off)
        p.rect(x, y, lit, h, on)
    }

    /** The picture on a choice of the Sound face's [control], in one [ink]: each shows what choosing it does. */
    fun choice(p: Px, control: Int, k: Int, x: Int, y: Int, w: Int, h: Int, ink: Int) {
        when (control) {
            // Voice: the waveform itself.
            0 -> wave(p, x, y, w, h, k, 2048, if (w >= 14) w / 2 else w, if (k == SAW) 1 else 0, ink, 1, 3)
            // Pulse: the width left alone, a square, a narrow pulse, and a width that wanders slowly or quickly.
            1 -> when (k) {
                0 -> dots(p, x, y + h / 2, w, ink)
                1 -> wave(p, x, y, w, h, PULSE, 2048, w, 0, ink, 1)
                2 -> wave(p, x, y, w, h, PULSE, 4096 * 2 / w.coerceAtLeast(4), w, 0, ink, 1)
                3 -> wave(p, x, y + 1, w, h - 2, TRIANGLE, 0, w, 0, ink, 1)
                else -> wave(p, x, y + 1, w, h - 2, TRIANGLE, 0, (w / 3).coerceAtLeast(4), 0, ink, 1)
            }
            // Contour: the level over the note, as four steps.
            2 -> {
                val cw = maxOf(1, w / 4)
                for (s in 0..3) {
                    val height = when (k) {
                        0 -> when (s) { 0 -> h; 1 -> h / 2; 2 -> 1; else -> 0 }
                        1 -> when (s) { 0 -> h; else -> h * 2 / 3 }
                        2 -> 1 + s * (h - 1) / 3
                        else -> h
                    }
                    p.rect(x + s * cw, y + h - height, if (s == 3) w - 3 * cw else cw, height, ink)
                }
            }
            // Color: nothing claimed, then what the filter passes.
            else -> when (k) {
                0 -> dots(p, x, y + h / 2, w, ink)
                1 -> response(p, x, y, w, h, SidTables.LOWPASS, 60, 0, ink, 1)
                2 -> response(p, x, y, w, h, SidTables.LOWPASS, 140, 12, ink, 1)
                3 -> response(p, x, y, w, h, SidTables.BANDPASS, 128, 6, ink, 1)
                else -> response(p, x, y, w, h, SidTables.HIGHPASS, 150, 0, ink, 1)
            }
        }
    }

    private fun dots(p: Px, x: Int, y: Int, w: Int, ink: Int) {
        var i = 0
        while (i < w) { p.rect(x + i, y, 1, 1, ink); i += 2 }
    }

    companion object {
        const val TRIANGLE = 0
        const val SAW = 1
        const val PULSE = 2
        const val NOISE = 3

        /** The held stretch's share of the envelope picture, as the original draws it: the square root of 400 ms and a fifth. */
        private const val HOLD_WEIGHT = 24f
    }
}
