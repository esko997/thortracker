package org.thortracker.system.ws

import org.thortracker.editor.EditorSession
import org.thortracker.ui.cart.CartTrace
import org.thortracker.ui.cart.CartWaveTable
import org.thortracker.ui.cart.Px

/**
 * The WonderSwan's own display in the Cartridge look: the pictures of a sound, drawn in the six greys of the mono
 * machine's reflective glass ([WsCartWavePainter.LOOK]) and nothing else. It is the same glass as the Wave view's,
 * so the two screens of this chip read as one cartridge: a tone's wave is the Wave view's plot itself
 * ([org.thortracker.ui.cart.CartWaveGrid]), and what stands beside it here uses the same cells.
 *
 * What is the WonderSwan's own and not a Game Boy's in other ink:
 * - the segment icons beside the dot matrix. On the real unit they say what the console is doing; here they say
 *   what the sound is doing: which lanes it can play on and which one Listen uses, each lane with the mark of what
 *   only it has (CH2 the voice, CH3 the sweep, CH4 the noise), the song's output (headphones or speaker), which way
 *   up the display is, three dots that light while the sound is heard, and the sleep sign of an empty slot. A segment
 *   that is off stays faintly visible, as on the glass;
 * - the unit is played either way up: the Sound face is the wide display with the icons down its right side, the
 *   Advanced face the tall one with the icons along its top;
 * - channel 3's sweep, drawn as the pitch it really reaches, and channel 4's shift register, drawn as the bits it
 *   really puts out.
 *
 * Every picture is whole canvas pixels and allocates nothing.
 */
internal object WsCartLcd {
    val LOOK = WsCartWavePainter.LOOK

    /** The six greys, lightest first: the glass, an unlit segment or cell, quiet marks, a filled area, quiet lettering, ink. */
    val PAPER = LOOK.paper
    val GHOST = LOOK.cell
    val FAINT = LOOK.faint
    val MID = LOOK.fill
    val DIM = LOOK.dim
    val INK = LOOK.ink

    /** The Wave view's sixteen levels, without the digits under the columns: the tone window of this screen. */
    val TABLE = CartWaveTable(0, 15, 16, false, 0, false, intArrayOf(15, 11, 7, 3, 0), Array(16) { EditorSession.hex1(it) })

    const val COLUMNS = CartWaveTable.SAMPLES
    const val LEVELS = 16

    /** Rows of the strip of page tabs along the top of the tall display. */
    const val BAND = 13

    /** Output bits of channel 4's shift register kept for each tap mode, from its reset state. */
    const val BITS = 1024

    /** A small picture of a sequence begins this many clocks in, past the run of ones a reset starts every one with. */
    const val LEAD = 8

    /** `NOISE[tap][i]`: the bit the register puts out on its i-th clock after a reset ([WsSoundMacros.noiseStep]). */
    val NOISE = Array(WsRules.TAP_LENGTHS.size) { tap ->
        var register = 0
        BooleanArray(BITS) {
            register = WsSoundMacros.noiseStep(register, tap)
            register and 1 != 0
        }
    }

    /**
     * After how many clocks the kept bits of each tap mode repeat, or 0 when they do not within what is kept: the
     * sequence length the hardware documents ([WsRules.TAP_LENGTHS]), taken only where the bits really repeat so.
     */
    val PERIOD = IntArray(NOISE.size) { tap ->
        val length = WsRules.TAP_LENGTHS[tap]
        var repeats = length * 2 <= BITS
        if (repeats) for (i in 0 until BITS - length) if (NOISE[tap][i] != NOISE[tap][i + length]) { repeats = false; break }
        if (repeats) length else 0
    }

    fun frame(p: Px, x: Int, y: Int, w: Int, h: Int) = p.frame(x, y, w, h, PAPER, LOOK.edge)

    // ---- pictures in the cells of the wave plot ----------------------------------------------------------------

    /** The empty cells of a plot [columns] wide and [rows] tall, a line of glass between them. */
    fun cells(p: Px, x: Int, y: Int, cw: Int, per: Int, columns: Int, rows: Int) {
        val w = columns * cw - 1
        val h = rows * per - 1
        p.rect(x, y, w, h, GHOST)
        for (i in 1 until columns) p.rect(x + i * cw - 1, y, 1, h, PAPER)
        for (j in 1 until rows) p.rect(x, y + j * per - 1, w, 1, PAPER)
    }

    /**
     * Channel 4's output for [tap] as [COLUMNS] by [LEVELS] cells, read like a page: a cell is inked where the
     * register puts out a 1. A sequence short enough to repeat on the page is inked once and filled where it comes
     * round again, so its length can be seen. [offset] scrolls the page by whole rows while the sound is heard.
     */
    fun bits(p: Px, x: Int, y: Int, cw: Int, per: Int, tap: Int, offset: Int) {
        cells(p, x, y, cw, per, COLUMNS, LEVELS)
        val t = tap.coerceIn(0, NOISE.size - 1)
        val bits = NOISE[t]
        val period = PERIOD[t]
        val start = offset * COLUMNS
        for (k in 0 until COLUMNS * LEVELS) {
            val i = start + k
            if (!bits[i % BITS]) continue
            p.rect(x + (k % COLUMNS) * cw, y + (k / COLUMNS) * per, cw - 1, per - 1, if (period == 0 || k < period) INK else MID)
        }
    }

    /** How wide a tick's bar is: narrow ticks stand shoulder to shoulder, as a comb of thin bars reads as a tint and not as a shape. */
    private fun levelBar(pitch: Int): Int = if (pitch <= 3) pitch else pitch - 1

    /** How wide [levels] draws [count] ticks. */
    fun levelsWidth(pitch: Int, count: Int): Int = (count - 1) * pitch + levelBar(pitch)

    /**
     * The level over the first ticks of a held note, in the cells of the wave plot: tick t stands [pitch] columns
     * along at `levels[t]` of 0..15, drawn as a sample of that level is. The tick [scan] is inked whole.
     */
    fun levels(p: Px, x: Int, y: Int, pitch: Int, per: Int, levels: IntArray, count: Int, scan: Int) {
        val bw = levelBar(pitch)
        val w = levelsWidth(pitch, count)
        val h = LEVELS * per - 1
        p.rect(x, y, w, h, GHOST)
        for (j in 1 until LEVELS) p.rect(x, y + j * per - 1, w, 1, PAPER)
        for (t in 0 until count) {
            val level = levels[t].coerceIn(0, LEVELS - 1)
            val top = y + (LEVELS - 1 - level) * per
            if (level > 0) p.rect(x + t * pitch, top + per, bw, level * per - 1, if (t == scan) INK else MID)
            p.rect(x + t * pitch, top, bw, per - 1, INK)
        }
    }

    /**
     * A curve of [count] columns on a quiet panel: column c stands on row `rows[c]` counted down from [y], or is left
     * out where that is negative. [rule] is the row of the line the curve is measured from. [lit] false draws it as
     * something that is set but not heard.
     */
    fun curve(p: Px, x: Int, y: Int, w: Int, h: Int, rows: IntArray, count: Int, rule: Int, lit: Boolean) {
        p.rect(x, y, w, h, GHOST)
        if (rule in 0 until h) {
            var k = 0
            while (k < w) { p.rect(x + k, y + rule, minOf(2, w - k), 1, FAINT); k += 4 }
        }
        val colour = if (lit) INK else FAINT
        var before = -1
        for (c in 0 until minOf(count, w)) {
            val r = rows[c]
            if (r < 0 || r >= h) { before = -1; continue }
            if (before < 0 || before == r) p.rect(x + c, y + r, 1, if (r + 1 < h) 2 else 1, colour)
            else {
                val top = minOf(before, r)
                p.rect(x + c, y + top, 1, minOf(h - top, maxOf(before, r) - top + 2), colour)
            }
            before = r
        }
    }

    /**
     * A recording on a quiet panel: column k of [count] runs from its lowest byte `lo[k]` to its highest `hi[k]`
     * (0..255, 128 in the middle), [colW] pixels wide. The column [head] is where the sound is being read; -1: none.
     */
    fun recording(p: Px, x: Int, y: Int, w: Int, h: Int, trace: CartTrace, colW: Int, head: Int) {
        p.rect(x, y, w, h, GHOST)
        val mid = y + (h - 1) - 128 * (h - 1) / 255
        p.rect(x, mid, w, 1, FAINT)
        for (k in 0 until trace.size) {
            val top = y + (h - 1) - trace.high(k).coerceIn(0, 255) * (h - 1) / 255
            val bottom = y + (h - 1) - trace.low(k).coerceIn(0, 255) * (h - 1) / 255
            p.rect(x + k * colW, top, colW, bottom - top + 1, INK)
        }
        if (head in 0 until w) {
            p.rect(x + head, y, 1, h, INK)
            p.rect(x + head - 1, y, 3, 1, INK)
            p.rect(x + head - 1, y + h - 1, 3, 1, INK)
        }
    }

    /**
     * An envelope in small: its first steps as bars, [cw] pixels each, on the scale [lo]..[hi] (around zero when [lo]
     * is negative, spanning the largest value written). The steps from [loop] on stand on a second line: they repeat.
     */
    fun envelope(p: Px, x: Int, y: Int, w: Int, h: Int, values: List<Int>, lo: Int, hi: Int, loop: Int) {
        p.rect(x, y, w, h, GHOST)
        val n = values.size
        if (n == 0) {
            p.rect(x + w / 2 - 3, y + h / 2, 7, 1, FAINT)
            return
        }
        val cw = (w / n).coerceIn(1, 5)
        val shown = minOf(n, w / cw)
        val bw = if (cw >= 3) cw - 1 else cw
        if (lo < 0) {
            var most = 1
            for (i in 0 until n) { val a = values[i]; if (a > most) most = a else if (-a > most) most = -a }
            val half = (h - 1) / 2
            val zero = y + half
            p.rect(x, zero, w, 1, FAINT)
            for (i in 0 until shown) {
                val v = values[i]
                val reach = (if (v < 0) -v else v) * half / most
                if (v > 0) p.rect(x + i * cw, zero - reach, bw, reach, MID) else if (v < 0) p.rect(x + i * cw, zero + 1, bw, reach, MID)
                p.rect(x + i * cw, if (v >= 0) zero - reach else zero + reach, bw, 1, INK)
            }
        } else {
            val span = (hi - lo).coerceAtLeast(1)
            for (i in 0 until shown) {
                val reach = (values[i].coerceIn(lo, hi) - lo) * (h - 2) / span
                if (reach > 0) p.rect(x + i * cw, y + h - 1 - reach, bw, reach, MID)
                p.rect(x + i * cw, y + h - 2 - reach, bw, 1, INK)
            }
        }
        if (loop in 0 until shown) p.rect(x + loop * cw, y + h - 1, (shown - loop) * cw - (cw - bw), 1, INK)
    }

    /** One wave table in small, two pixels a sample and one a level (times [scale]): the silhouette of the plot. */
    fun thumbnail(p: Px, x: Int, y: Int, samples: IntArray, scale: Int) {
        val cw = 2 * scale
        p.rect(x, y, cw * COLUMNS, LEVELS * scale, GHOST)
        for (i in 0 until COLUMNS) {
            val s = samples[i].coerceIn(0, LEVELS - 1)
            if (s > 0) p.rect(x + cw * i, y + (LEVELS - s) * scale, cw, s * scale, MID)
            p.rect(x + cw * i, y + (LEVELS - 1 - s) * scale, cw, scale, INK)
        }
    }

    /** The first [count] bits channel 4 puts out for [tap], as a bar code [h] rows tall with [cw] pixels a bit. */
    fun barcode(p: Px, x: Int, y: Int, cw: Int, h: Int, tap: Int, count: Int) {
        val t = tap.coerceIn(0, NOISE.size - 1)
        val bits = NOISE[t]
        val period = PERIOD[t]
        p.rect(x, y, count * cw, h, GHOST)
        var i = 0
        while (i < count) {
            if (!bits[i % BITS]) { i++; continue }
            // A run of ones is one rectangle, cut where the sequence comes round so the repeat can be told apart.
            var end = i + 1
            while (end < count && bits[end % BITS] && (period == 0 || (end < period) == (i < period))) end++
            p.rect(x + i * cw, y, (end - i) * cw, h, if (period == 0 || i < period) INK else MID)
            i = end
        }
    }

    // ---- lettering on the glass --------------------------------------------------------------------------------

    /** A page tab on the band: the showing one is an ink plate with the glass showing through its letters. */
    fun tab(p: Px, x: Int, y: Int, word: String, on: Boolean): Int {
        val w = p.textWidth(word) + 6
        if (on) {
            p.rect(x, y + 2, w, BAND - 4, INK)
            p.text(word, x + 3, y + 3, PAPER)
        } else p.text(word, x + 3, y + 3, DIM)
        return w
    }

    /** The cursor on the glass: brackets in ink that step out and back with the blink. */
    fun cursor(p: Px, x: Int, y: Int, w: Int, h: Int, live: Boolean) {
        val b = if (live) p.blink else 0
        p.corners(x - b, y - b, w + 2 * b, h + 2 * b, if (live) INK else MID)
    }

    // ---- the segments ------------------------------------------------------------------------------------------

    private fun art(vararg rows: String): IntArray {
        val runs = ArrayList<Int>()
        for ((row, line) in rows.withIndex()) {
            var x = 0
            while (x < line.length) {
                if (line[x] != '#') { x++; continue }
                var end = x
                while (end < line.length && line[end] == '#') end++
                runs += (row shl 8) or (x shl 4) or (end - x)
                x = end
            }
        }
        return runs.toIntArray()
    }

    fun icon(p: Px, runs: IntArray, x: Int, y: Int, colour: Int) {
        for (run in runs) p.rect(x + ((run shr 4) and 15), y + (run shr 8), run and 15, 1, colour)
    }

    /** A segment: ink when it is on, a ghost on the glass when it is off. */
    fun segment(p: Px, runs: IntArray, x: Int, y: Int, on: Boolean) = icon(p, runs, x, y, if (on) INK else GHOST)

    /** The song is heard through headphones, or through the speaker: 9 by 7 each. */
    val HEADPHONES = art("..#####..", ".#.....#.", "#.......#", "#.......#", "###...###", "###...###", "###...###")
    val SPEAKER = art("...#..#..", "..##...#.", "####.#.#.", "####.#.#.", "####.#.#.", "..##...#.", "...#..#..")

    /** The unit lying down (9 by 6) and standing up (6 by 9), its screen in the middle. */
    val WIDE = art(".#######.", "#.......#", "#.####..#", "#.####..#", "#.......#", ".#######.")
    val TALL = art(".####.", "#....#", "#.##.#", "#.##.#", "#.##.#", "#.##.#", "#....#", "#....#", ".####.")

    /** The three dots, large to small: 5, 4 and 2 pixels across. */
    val DOT_LARGE = art(".###.", "#####", "#####", "#####", ".###.")
    val DOT_MEDIUM = art(".##.", "####", "####", ".##.")
    val DOT_SMALL = art("##", "##")

    /** What only one lane has, 7 by 7: channel 2's voice, channel 3's sweep, channel 4's noise. */
    val VOICE = art("#......", "#.#....", "#.#.#..", "#.#.#.#", "#.#.#..", "#.#....", "#......")
    val SWEEP = art("...####", ".....##", "....#.#", "...#..#", "..#....", ".#.....", "#......")
    val NOISE_MARK = art("#..#..#", "..#....", ".#...#.", "#..##..", "..#...#", ".#..#..", "#.#..#.")

    /** One cycle of a drawn wave, 7 by 7: a tone. */
    val WAVE = art(".##....", "#..#...", "#..#...", "...#...", "...#..#", "...#..#", "....##.")

    /** A recording streamed by Sound DMA: the voice mark over the line it is fed along. */
    val STREAM = art("#......", "#.#....", "#.#.#..", "#.#.#.#", "#.#.#..", ".......", "#.#.#.#")

    /** Playing round again from the end: the font's loop sign, turned the other way. */
    val LOOP_BACK = art("#.##.", "##..#", "###.#", "....#", "....#", "#...#", ".###.")

    /** The level a held note takes over time for each contour, a column a step: held, pluck, soft pluck, swell. */
    private val CONTOUR = arrayOf(intArrayOf(6, 6, 6, 6, 6, 6, 6), intArrayOf(7, 4, 2, 1, 1, 0, 0), intArrayOf(7, 6, 5, 4, 3, 2, 1), intArrayOf(1, 2, 3, 4, 5, 6, 7))

    fun contour(p: Px, x: Int, y: Int, shape: Int, colour: Int) {
        val heights = CONTOUR[shape.coerceIn(0, CONTOUR.size - 1)]
        for (c in heights.indices) if (heights[c] > 0) p.rect(x + c, y + 7 - heights[c], 1, heights[c], colour)
    }

    /** The pitch over time for each bend, 7 by 7: still, falling, diving, rising, lifting. */
    private val BEND = intArrayOf(0, -2, -6, 2, 6)

    fun bend(p: Px, x: Int, y: Int, bend: Int, colour: Int) {
        val rise = BEND[bend.coerceIn(0, BEND.size - 1)]
        var before = -1
        for (c in 0 until 7) {
            val row = y + 3 + rise / 2 - rise * c / 6
            if (before < 0 || before == row) p.rect(x + c, row, 1, 1, colour)
            else p.rect(x + c, minOf(before, row), 1, (if (before > row) before - row else row - before) + 1, colour)
            before = row
        }
    }
}
