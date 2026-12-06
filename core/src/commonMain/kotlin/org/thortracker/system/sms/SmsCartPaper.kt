package org.thortracker.system.sms

import kotlin.math.pow
import kotlin.math.roundToInt
import org.thortracker.system.fm.FmCartPalette
import org.thortracker.system.nes.CartEnvelopePlot
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.Px

/**
 * What the Master System Sound screen draws its chip on: a sheet of the white grid paper every Master System box was
 * printed on, under a strip of the console's black plastic with its red trim. Every colour is one of the machine's 64
 * (two bits each of red, green and blue), and each has one job on the sheet:
 *
 * - black is what is printed: lettering, and whatever is fixed in the chip (a built-in FM voice is drawn in black);
 * - blue is the sound's own signal, the part that can be changed: a square wave, the steps of an envelope, the
 *   custom FM voice;
 * - red, the console's trim, is where the cursor is on the sheet (black while Edit is held: the sheet's inverse of
 *   the app's white);
 * - green marks an envelope's loop and violet its release;
 * - amber is kept for one thing, something shared that this sound takes or may lose: Square 3 while the noise
 *   borrows its pitch, the chip's one custom FM voice, a pitch register two drums share, the one extra envelope of a
 *   PSG sound. It is always a filled plate or bar with black lettering, like a caution label stuck on the sheet.
 *
 * The parts here are the sheet and the strip, label plates, the SN76489's real outputs (a square wave, and its
 * shift register's white and periodic noise), the level and the pitch of a held note, and the five rhythm drums.
 */
internal object SmsCartPaper {
    /** One of the Master System's 64 colours: [r], [g] and [b] are each 0..3. */
    fun c(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or ((r * 85) shl 16) or ((g * 85) shl 8) or (b * 85)

    /** The Master System colour nearest to [argb]: each channel to the nearest of its four levels. */
    fun snap(argb: Int): Int = (argb and (0xFF shl 24)) or (nearest(argb shr 16 and 0xFF) shl 16) or (nearest(argb shr 8 and 0xFF) shl 8) or nearest(argb and 0xFF)

    private fun nearest(v: Int): Int = (v + 42) / 85 * 85

    /** Whether [argb] is one of the 64. */
    fun inGamut(argb: Int): Boolean = snap(argb) == argb

    val WHITE = c(3, 3, 3)
    val GRID = c(2, 3, 3)
    val INK = c(0, 0, 0)
    val GREY = c(1, 1, 1)
    val SILVER = c(2, 2, 2)
    val BLUE = c(0, 1, 3)
    val NAVY = c(0, 0, 2)
    val SKY = c(1, 2, 3)
    val PALE = c(2, 2, 3)
    val RED = c(3, 0, 0)
    val AMBER = c(3, 2, 0)
    val GREEN = c(0, 2, 0)
    val MINT = c(2, 3, 2)
    val VIOLET = c(2, 0, 2)

    /** Rows of the console strip across the top of the display, and the pitch of the paper's grid. */
    const val BAND = 13
    const val CELL = 8

    /** Rows of a label plate. */
    const val PLATE = 9

    /** Ticks of a held note the level and pitch pictures show: [HOLD] of them held, then OFF and what plays out. */
    const val TICKS = 30
    const val HOLD = 20

    /** An envelope's steps on the sheet: blue bars with navy tops, the loop highlighted green, the release violet. */
    val PLOT = CartEnvelopePlot.Colours(
        back = WHITE, rule = SILVER, zero = GREY, bar = BLUE, cap = NAVY, muted = SILVER,
        loop = GREEN, loopFill = MINT, release = VIOLET, text = INK, quiet = GREY,
        cursor = RED, held = INK, idle = SILVER, flash = INK,
    )

    /**
     * The custom FM voice, the one that can be changed: blue, the modulator lighter than the carrier it feeds. Every
     * shade the kit mixes is brought back into the 64 colours; the cursor on the sheet is the console's red.
     */
    val CUSTOM = FmCartPalette(WHITE, GRID, GREY, INK, intArrayOf(BLUE, BLUE), intArrayOf(NAVY, NAVY), ::snap, RED, INK)

    /** A built-in FM voice, printed: black and grey. */
    val ROM = FmCartPalette(WHITE, GRID, GREY, INK, intArrayOf(GREY, GREY), intArrayOf(INK, INK), ::snap, RED, INK)

    /** The same two operators in the register grid, which stands on the app's own colours. */
    private val REGISTERS_BY_THEME = Cart.themeTable {
        FmCartPalette(Cart.NIGHT, Cart.DEEP, Cart.FOG, Cart.BONE, intArrayOf(SKY, SKY), intArrayOf(PALE, PALE))
    }
    val REGISTERS: FmCartPalette get() = REGISTERS_BY_THEME[Cart.themeIndex]

    // ---- the sheet and the strip ---------------------------------------------------------------------------------

    /** The sheet of grid paper: white, a pale line every [CELL] pixels from its top left corner. */
    fun sheet(p: Px, x: Int, y: Int, w: Int, h: Int) {
        p.rect(x, y, w, h, WHITE)
        var gx = x + CELL - 1
        while (gx < x + w) { p.rect(gx, y, 1, h, GRID); gx += CELL }
        var gy = y + CELL - 1
        while (gy < y + h) { p.rect(x, gy, w, 1, GRID); gy += CELL }
    }

    /** The console strip, [BAND] rows tall: black plastic with the red line along its lower edge. */
    fun band(p: Px, x: Int, y: Int, w: Int) {
        p.rect(x, y, w, BAND, INK)
        p.rect(x, y + BAND - 3, w, 1, RED)
    }

    fun plateWidth(p: Px, text: String): Int = p.textWidth(text) + 6

    /** A label plate [PLATE] rows tall: [text] in [ink] on [back]. Returns its width. */
    fun plate(p: Px, x: Int, y: Int, text: String, back: Int, ink: Int): Int {
        val w = plateWidth(p, text)
        p.rect(x, y, w, PLATE, back)
        p.text(text, x + 3, y + 1, ink)
        return w
    }

    /** The first of [options] (longest first) whose plate fits [room], drawn ending at [right]; returns its width, 0 when none fits. */
    fun plateRight(p: Px, right: Int, y: Int, room: Int, options: Array<String>, back: Int, ink: Int): Int {
        for (i in options.indices) {
            val text = options[i]
            if (text.isEmpty()) continue
            val w = plateWidth(p, text)
            if (w <= room) { plate(p, right - w, y, text, back, ink); return w }
        }
        return 0
    }

    /** The first of [options] (longest first) that fits [room], written at [x]; returns its width, 0 when none fits. */
    fun words(p: Px, x: Int, y: Int, room: Int, options: Array<String>, color: Int): Int {
        for (i in options.indices) {
            val text = options[i]
            if (text.isEmpty()) continue
            val w = p.textWidth(text)
            if (w <= room) { p.text(text, x, y, color); return w }
        }
        return 0
    }

    /** A padlock 7 wide and 7 tall in [color], its keyhole in [hole]: fixed in ROM. */
    fun padlock(p: Px, x: Int, y: Int, color: Int, hole: Int) {
        p.rect(x + 2, y, 3, 1, color)
        p.rect(x + 1, y + 1, 1, 2, color)
        p.rect(x + 5, y + 1, 1, 2, color)
        p.rect(x, y + 3, 7, 4, color)
        p.rect(x + 3, y + 4, 1, 2, hole)
    }

    // ---- what the SN76489 puts out -------------------------------------------------------------------------------

    private const val BITS = 256

    /**
     * The Sega SN76489's 16-bit shift register, bit by bit as it comes out: white noise feeds bit 0 xor bit 3 back in
     * at the top, periodic noise feeds bit 0 back alone, so one bit in sixteen is high.
     */
    private fun register(white: Boolean): BooleanArray {
        var reg = 0x8000
        // Run it in first, so the white noise starts where the register is already full.
        if (white) repeat(40) { reg = (reg shr 1) or ((((reg xor (reg shr 3)) and 1)) shl 15) }
        return BooleanArray(BITS) {
            val out = reg and 1 != 0
            val back = if (white) (reg xor (reg shr 3)) and 1 else reg and 1
            reg = (reg shr 1) or (back shl 15)
            out
        }
    }

    private val WHITE_BITS = register(true)
    private val PERIODIC_BITS = register(false)

    /** Columns of one cycle of a square wave drawn at a note [semitones] above the listening note (-64..63). */
    private val PERIODS = IntArray(128) { (BASE_PERIOD * 2.0.pow(-(it - 64) / 12.0)).roundToInt().coerceIn(2, 96) }
    private const val BASE_PERIOD = 16

    fun period(semitones: Int): Int = PERIODS[(semitones + 64).coerceIn(0, 127)]

    /**
     * A square wave as solid blocks standing on a rule: high for half of every [period] columns, as the SN76489's
     * tones always are. [phase] slides it left.
     */
    fun square(p: Px, x: Int, y: Int, w: Int, h: Int, period: Int, phase: Int, color: Int, rule: Int) {
        p.rect(x, y + h - 1, w, 1, rule)
        if (h < 2) return
        val per = period.coerceAtLeast(2)
        var cx = x - phase.mod(per)
        while (cx < x + w) {
            val left = maxOf(cx, x)
            val right = minOf(cx + per / 2, x + w)
            if (right > left) p.rect(left, y, right - left, h, color)
            cx += per
        }
    }

    /**
     * The noise as blocks on a rule: the shift register's bits from [start] on, each [bit] columns wide; [white]
     * false is the periodic noise.
     */
    fun noise(p: Px, x: Int, y: Int, w: Int, h: Int, white: Boolean, bit: Int, start: Int, color: Int, rule: Int) {
        p.rect(x, y + h - 1, w, 1, rule)
        if (h < 2) return
        val bits = if (white) WHITE_BITS else PERIODIC_BITS
        val n = w / bit.coerceAtLeast(1)
        var i = 0
        while (i < n) {
            if (!bits[(start + i).mod(BITS)]) { i++; continue }
            var j = i
            while (j < n && bits[(start + j).mod(BITS)]) j++
            p.rect(x + i * bit, y, (j - i) * bit, h, color)
            i = j
        }
    }

    /**
     * The level of a held note tick by tick, as bars [pitch] columns apart standing on row [bottom], [unit] rows a
     * level: [HOLD] ticks held in blue, then OFF (a violet line) and what plays out, paler. [lit] is the tick being
     * played (-1: none), drawn black.
     */
    fun levels(p: Px, x: Int, bottom: Int, pitch: Int, unit: Int, levels: IntArray, lit: Int) {
        val top = bottom - 15 * unit
        p.rect(x, top, TICKS * pitch - 1, 1, SILVER)
        p.rect(x, bottom, TICKS * pitch - 1, 1, GREY)
        for (t in 0 until TICKS) {
            val h = levels[t] * unit
            if (h > 0) p.rect(x + t * pitch, bottom - h, pitch - 1, h, if (t == lit) INK else if (t < HOLD) BLUE else SKY)
        }
        p.rect(x + HOLD * pitch - 1, top, 1, bottom - top + 1, VIOLET)
    }

    /**
     * The pitch of a held note tick by tick, as a stepped line around the note itself (a grey rule) in a strip [h]
     * rows tall: [offsets] in the units [range] is the largest of.
     */
    fun pitches(p: Px, x: Int, y: Int, pitch: Int, h: Int, offsets: IntArray, range: Int, lit: Int) {
        val mid = y + (h - 1) / 2
        val half = (h - 1) / 2
        p.rect(x, mid, TICKS * pitch - 1, 1, SILVER)
        var before = Int.MIN_VALUE
        for (t in 0 until TICKS) {
            val row = mid - (if (range <= 0) 0 else offsets[t] * half / range)
            val color = if (t == lit) INK else NAVY
            p.rect(x + t * pitch, row, pitch, 2, color)
            if (before != Int.MIN_VALUE && before != row) p.rect(x + t * pitch, minOf(before, row), 1, maxOf(before, row) - minOf(before, row) + 2, NAVY)
            before = row
        }
        p.rect(x + HOLD * pitch - 1, y, 1, h, VIOLET)
    }

    // ---- the rhythm drums ----------------------------------------------------------------------------------------

    const val DRUM_WIDTH = 19
    const val DRUM_HEIGHT = 14

    /** Pictures in the order of the rhythm channels: bass drum, snare, tom, cymbal, hi-hat. */
    private val DRUMS = arrayOf(
        runs(
            "......#######......",
            "....##.......##....",
            "...#...........#...",
            "..#....#####....#..",
            ".#....#.....#....#.",
            ".#...#.......#...#.",
            ".#...#.......#...#.",
            ".#...#.......#...#.",
            ".#....#.....#....#.",
            "..#....#####....#..",
            "...#...........#...",
            "....##.......##....",
            "...#..#######..#...",
            "..#.............#..",
        ),
        runs(
            "...................",
            "...................",
            ".#################.",
            ".#...............#.",
            ".#################.",
            ".#..#...#...#...##.",
            ".#...#.#.....#.#.#.",
            ".#....#.......#..#.",
            ".#################.",
            ".#...............#.",
            ".#################.",
            ".........#.........",
            "........###........",
            "......##.#.##......",
        ),
        runs(
            "...................",
            "....###########....",
            "..##...........##..",
            "..#.###########.#..",
            "..#.............#..",
            "..#..#...#...#..#..",
            "..#..#...#...#..#..",
            "..#..#...#...#..#..",
            "..#..#...#...#..#..",
            "..#.............#..",
            "..##...........##..",
            "....###########....",
            "...................",
            "...................",
        ),
        runs(
            "...................",
            ".........#.........",
            ".......#####.......",
            "...#############...",
            ".#################.",
            ".........#.........",
            ".........#.........",
            ".........#.........",
            ".........#.........",
            ".........#.........",
            ".........#.........",
            ".........#.........",
            "........###........",
            "......##.#.##......",
        ),
        runs(
            "...................",
            ".........#.........",
            "....###########....",
            "..###############..",
            ".........#.........",
            "..###############..",
            "....###########....",
            ".........#.........",
            ".........#.........",
            ".........#.........",
            ".........#.........",
            ".........#.........",
            "........###........",
            "......##.#.##......",
        ),
    )

    /** A picture's rows as runs: row, column and length packed as [org.thortracker.ui.cart.CartFont] packs a glyph's. */
    private fun runs(vararg rows: String): IntArray {
        val out = ArrayList<Int>()
        for ((row, line) in rows.withIndex()) {
            var x = 0
            while (x < line.length) {
                if (line[x] != '#') { x++; continue }
                var end = x
                while (end < line.length && line[end] == '#') end++
                out += (row shl 16) or (x shl 8) or (end - x)
                x = end
            }
        }
        return out.toIntArray()
    }

    /** Rhythm drum [drum] (0 bass drum, 1 snare, 2 tom, 3 cymbal, 4 hi-hat), each of its pixels [scale] wide. */
    fun drum(p: Px, x: Int, y: Int, drum: Int, scale: Int, color: Int) {
        val runs = DRUMS[drum.coerceIn(0, DRUMS.size - 1)]
        for (i in runs.indices) {
            val run = runs[i]
            p.rect(x + ((run shr 8) and 255) * scale, y + (run shr 16) * scale, (run and 255) * scale, scale, color)
        }
    }

    /**
     * A pitch register as a ruler [w] columns wide and 7 rows tall: C-0 at the left to B-7 at the right, a tick an
     * octave, and a marker at [note] (0..95) in [color].
     */
    fun ruler(p: Px, x: Int, y: Int, w: Int, note: Int, color: Int, rule: Int) {
        p.rect(x, y + 6, w, 1, rule)
        for (octave in 0..8) p.rect(x + (w - 1) * octave / 8, y + 4, 1, 2, rule)
        val at = x + (w - 1) * note.coerceIn(0, 95) / 96
        p.rect(at - 1, y, 3, 5, color)
        p.rect(at, y + 5, 1, 1, color)
    }
}
