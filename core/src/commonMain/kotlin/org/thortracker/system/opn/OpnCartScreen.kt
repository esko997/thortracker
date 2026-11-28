package org.thortracker.system.opn

import org.thortracker.system.ay.AyCartScreen
import org.thortracker.system.fm.FmCartPalette
import org.thortracker.system.nes.CartEnvelopePlot
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.Px

/**
 * The OPN family's own display in the Cartridge look: the monitor of the NEC PC-8801 and PC-9801, showing what those
 * machines' music drivers (PMD, FMP) put on it while a song played: a part monitor, a row of lamps for every channel,
 * level meters, a keyboard with the sounding keys lit, and tables of numbers.
 *
 * The colours are the sixteen a PC-98 starts up with: the eight digital colours both machines share (black, blue,
 * red, magenta, green, cyan, yellow, white) and the half-bright twin of each. Each has one meaning here:
 *
 * - [BLACK] is the glass;
 * - [GREEN], [CYAN], [MAGENTA] and [YELLOW] are the four players of the one chip, a colour each: the FM voices, the
 *   SSG's three squares, the rhythm unit's six drums and the ADPCM sample channel ([PART]). Whatever a sound's
 *   picture shows, it shows in its player's colour, so a slot's kind is known before a word is read;
 * - [WHITE] is lettering, and [GREY] (its twin) lettering to ignore;
 * - blue is the screen's own furniture: rules, grids, lamps that are not lit ([DIM_BLUE]), the loop of a step
 *   program ([BLUE]);
 * - [RED] is kept for what the chip shares or lacks: the SSG's one envelope generator and one noise generator, FM 3's
 *   mode, a missing rhythm ROM, sample memory that is over full. Nothing else on the screen wears it.
 *
 * With one colour a player, an FM voice tells its operators' roles by brightness and by fill: a carrier, which is
 * heard, is the bright green and filled; a modulator, which only colours a carrier, is the darker green and an
 * outline. The YM2151 screen tells role by two colours and the Mega Drive's gives each operator a colour of its own.
 *
 * The PC-8801's 200-line picture stood on a 400-line monitor with every other line black. Areas here are filled the
 * same way ([hatch]): one row in two, in the bright colour. That is also how eight colours made a ninth.
 */
internal object OpnCartScreen {
    const val BLACK = 0xFF04040A.toInt()
    const val BLUE = 0xFF4868FF.toInt()
    const val RED = 0xFFFF4A3C.toInt()
    const val MAGENTA = 0xFFF264EC.toInt()
    const val GREEN = 0xFF44E86C.toInt()
    const val CYAN = 0xFF44DCF2.toInt()
    const val YELLOW = 0xFFF2E44C.toInt()
    const val WHITE = 0xFFF4F4F0.toInt()

    /** The half-bright twins. */
    const val DIM_BLUE = 0xFF1A2A80.toInt()
    const val DIM_RED = 0xFF802418.toInt()
    const val DIM_MAGENTA = 0xFF7A3276.toInt()
    const val DIM_GREEN = 0xFF227436.toInt()
    const val DIM_CYAN = 0xFF226E7A.toInt()
    const val DIM_YELLOW = 0xFF7A7226.toInt()
    const val GREY = 0xFF7C7C78.toInt()

    /** Rows of the band along the top of the display. */
    const val BAND = 11

    /** The four players by [OpnPart] ordinal: the colour, its twin, and the three letters on its plate. */
    val PART = intArrayOf(GREEN, CYAN, MAGENTA, YELLOW)
    val PART_DIM = intArrayOf(DIM_GREEN, DIM_CYAN, DIM_MAGENTA, DIM_YELLOW)
    val TAG = arrayOf("FM", "SSG", "RHY", "PCM")

    /** The FM voice for the FM kit: modulators the darker green, carriers the bright one. */
    val FM = FmCartPalette(
        glass = BLACK, dim = DIM_BLUE, quiet = GREY, text = WHITE,
        modulators = IntArray(4) { 0xFF2CA850.toInt() }, carriers = IntArray(4) { GREEN },
    )

    /** The same furniture for a kit part drawn for another player (a pitch sweep): only glass, rules and lettering are read. */
    val GLASS = FM

    /** An SSG step program: bars in the SSG's cyan, the loop in the screen's blue. */
    val STEPS = CartEnvelopePlot.Colours(
        back = BLACK, rule = DIM_BLUE, zero = BLUE, bar = DIM_CYAN, cap = CYAN, muted = DIM_BLUE,
        loop = BLUE, loopFill = 0xFF0C1338.toInt(), release = WHITE, text = WHITE, quiet = GREY, idle = DIM_BLUE,
    )

    /** The display's frame, as every chip's: the app's edge around the machine's glass. */
    fun frame(p: Px, x: Int, y: Int, w: Int, h: Int) = p.frame(x, y, w, h, BLACK, Cart.FOG)

    /** A filled area as the 200-line picture shows it: every other canvas row, the same rows wherever it stands. */
    fun hatch(p: Px, x: Int, y: Int, w: Int, h: Int, colour: Int) {
        var yy = y + (y and 1)
        while (yy < y + h) { p.rect(x, yy, w, 1, colour); yy += 2 }
    }

    /** A word on a plate of [colour], 9 rows tall; returns the plate's width. */
    fun plate(p: Px, x: Int, y: Int, word: String, colour: Int): Int {
        val w = p.textWidth(word) + 4
        p.rect(x, y, w, 9, colour)
        p.text(word, x + 2, y + 1, BLACK)
        return w
    }

    fun plateWidth(p: Px, word: String): Int = p.textWidth(word) + 4

    const val SEGMENT = 3

    /**
     * A level meter of [count] segments, [SEGMENT] apart and 5 rows tall, with [lit] of them lit in [colour] and the
     * rest dark. [mark] (a segment, -1 for none) stays lit by itself: where the level stands when the meter moves.
     */
    fun meter(p: Px, x: Int, y: Int, count: Int, lit: Int, colour: Int, mark: Int = -1) {
        for (i in 0 until count) p.rect(x + i * SEGMENT, y, SEGMENT - 1, 5, if (i < lit || i == mark) colour else DIM_BLUE)
    }

    // ---- keyboard --------------------------------------------------------------------------------------------

    private val WHITE_KEY = intArrayOf(0, 0, 1, 1, 2, 3, 3, 4, 4, 5, 5, 6)
    private val IS_BLACK = booleanArrayOf(false, true, false, true, false, false, true, false, true, false, true, false)

    /** Whether semitone [note] of an octave is a black key. */
    fun black(note: Int): Boolean = IS_BLACK[note.mod(12)]

    /**
     * A keyboard of [octaves] octaves from a C, its white keys [key] columns apart and [h] rows tall. [lit] names up
     * to [count] keys in semitones from that C; key i is drawn in `colours[i]`. Keys outside the keyboard are left out.
     */
    fun keyboard(p: Px, x: Int, y: Int, key: Int, h: Int, octaves: Int, lit: IntArray, colours: IntArray, count: Int) {
        val whites = 7 * octaves
        val bh = h * 3 / 5
        val bw = maxOf(2, key * 2 / 3)
        p.rect(x, y, whites * key - 1, h, GREY)
        for (i in 1 until whites) p.rect(x + i * key - 1, y, 1, h, if (i % 7 == 0) DIM_BLUE else BLACK)
        for (i in 0 until count) {
            val n = lit[i]
            if (n < 0 || n >= octaves * 12 || IS_BLACK[n % 12]) continue
            p.rect(x + (n / 12 * 7 + WHITE_KEY[n % 12]) * key, y, key - 1, h, colours[i])
        }
        for (o in 0 until octaves) for (s in 0 until 12) if (IS_BLACK[s]) {
            p.rect(x + (o * 7 + WHITE_KEY[s] + 1) * key - 1 - bw / 2, y, bw, bh, BLACK)
        }
        for (i in 0 until count) {
            val n = lit[i]
            if (n < 0 || n >= octaves * 12 || !IS_BLACK[n % 12]) continue
            val bx = x + (n / 12 * 7 + WHITE_KEY[n % 12] + 1) * key - 1 - bw / 2
            p.rect(bx, y, bw, bh, BLACK)
            p.rect(bx, y, bw, bh - 1, colours[i])
        }
    }

    /** The middle column of key [note] (semitones from the keyboard's first C) of a keyboard at [x]. */
    fun keyX(x: Int, key: Int, note: Int): Int {
        val white = note.floorDiv(12) * 7 + WHITE_KEY[note.mod(12)]
        return if (IS_BLACK[note.mod(12)]) x + (white + 1) * key - 1 else x + white * key + (key - 1) / 2
    }

    // ---- the SSG's generators ----------------------------------------------------------------------------------

    /**
     * The hardware envelope's level from a restart over [ramps] ramps of the SSG's 32 steps, for register value
     * [register] (R13, 8..15), as a line [t] rows thick in the box [x], [y], [w], [h]: each ramp runs the box's full
     * height. The level of each step is the AY editor's ([AyCartScreen.level]): the OPN's SSG is the same generator,
     * with twice the steps. Small pictures use [AyCartScreen.shape] as it stands.
     */
    fun shape(p: Px, x: Int, y: Int, w: Int, h: Int, register: Int, ramps: Int, colour: Int, t: Int = 1) {
        if (w < 4 || h < t + 2) return
        val span = h - t
        var before = Int.MIN_VALUE
        var start = 0
        for (c in 0..w) {
            val yy = if (c == w) Int.MAX_VALUE else y + span - AyCartScreen.level(register, 32, (c * ramps * 32 / w).coerceAtMost(ramps * 32 - 1)) * span / 31
            if (yy == before) continue
            if (before != Int.MIN_VALUE) {
                p.rect(x + start, before, c - start, t, colour)
                if (c < w) p.rect(x + c, minOf(before, yy), t, kotlin.math.abs(before - yy) + t, colour)
            }
            before = yy
            start = c
        }
    }

    /** The noise generator's bits: the 17-bit shift register the SSG really has, from its reset state. */
    private val NOISE = BooleanArray(512).also {
        var lfsr = 1
        for (i in it.indices) {
            it[i] = lfsr and 1 != 0
            val bit = (lfsr xor (lfsr shr 3)) and 1
            lfsr = (lfsr shr 1) or (bit shl 16)
        }
    }

    /** Skips the register's quiet start, where its one set bit is still on its way down. */
    private const val NOISE_LEAD = 24

    /** The noise as the square wave it is: each bit [bit] columns wide, in a box [w] by [h]. */
    fun noise(p: Px, x: Int, y: Int, w: Int, h: Int, bit: Int, colour: Int) {
        val step = bit.coerceAtLeast(1)
        var cx = x
        var i = NOISE_LEAD
        var before = NOISE[i]
        while (cx < x + w) {
            val now = NOISE[i % NOISE.size]
            val n = minOf(step, x + w - cx)
            if (now != before) p.rect(cx, y, 1, h, colour)
            p.rect(cx, if (now) y else y + h - 1, n, 1, colour)
            before = now
            cx += step
            i++
        }
    }

    // ---- the rhythm unit's six drums ---------------------------------------------------------------------------

    const val DRUM_WIDTH = 15
    const val DRUM_HEIGHT = 11

    /** The six drums in register order (kick, snare, cymbal, hi-hat, tom, rim), each [DRUM_WIDTH] by [DRUM_HEIGHT]. */
    private val DRUMS: Array<IntArray> = arrayOf(
        // Kick: the bass drum seen from the front, on its two spurs.
        runs(
            "....#######....",
            "..##.......##..",
            ".#...........#.",
            ".#....###....#.",
            "#....#...#....#",
            "#....#...#....#",
            "#....#...#....#",
            ".#....###....#.",
            ".#...........#.",
            "..##.......##..",
            ".#..#######..#.",
        ),
        // Snare: a shallow drum with its wires, two sticks crossed over it.
        runs(
            "#.............#",
            ".##.........##.",
            "...##.....##...",
            ".....##.##.....",
            ".#############.",
            ".#...........#.",
            ".#.#.#.#.#.#.#.",
            ".#...........#.",
            ".#############.",
            "...#.......#...",
            "..#.........#..",
        ),
        // Cymbal: one wide plate on its stand.
        runs(
            ".......#.......",
            "....#######....",
            ".#############.",
            "###############",
            ".......#.......",
            ".......#.......",
            ".......#.......",
            ".......#.......",
            ".......#.......",
            ".....#####.....",
            "....#.....#....",
        ),
        // Hi-hat: two plates face to face, and the pedal.
        runs(
            ".......#.......",
            "...#########...",
            ".#############.",
            "...............",
            ".#############.",
            "...#########...",
            ".......#.......",
            ".......#.......",
            ".......#.......",
            ".....#####.....",
            "....#.....#....",
        ),
        // Tom: a deep drum, slightly tilted head.
        runs(
            "...#########...",
            "..#.........#..",
            "..###########..",
            "..#.........#..",
            "..#.........#..",
            "..#..#...#..#..",
            "..#.........#..",
            "..#.........#..",
            "..###########..",
            "...#.......#...",
            "..#.........#..",
        ),
        // Rim: the snare's edge, one stick laid across it.
        runs(
            "...............",
            "............##.",
            ".........###...",
            "......###......",
            ".#####.#######.",
            ".##..........#.",
            ".#############.",
            ".#...........#.",
            ".#############.",
            "...............",
            "...............",
        ),
    )

    private fun runs(vararg rows: String): IntArray {
        val out = ArrayList<Int>()
        for ((row, line) in rows.withIndex()) {
            var x = 0
            while (x < line.length) {
                if (line[x] != '#') { x++; continue }
                var end = x
                while (end < line.length && line[end] == '#') end++
                out += (row shl 8) or (x shl 4) or (end - x)
                x = end
            }
        }
        return out.toIntArray()
    }

    /** Drum [i]'s picture at [scale] canvas pixels a dot. */
    fun drum(p: Px, i: Int, x: Int, y: Int, colour: Int, scale: Int = 1) {
        val runs = DRUMS[i.coerceIn(0, DRUMS.size - 1)]
        for (k in runs.indices) {
            val run = runs[k]
            p.rect(x + ((run shr 4) and 15) * scale, y + (run shr 8) * scale, (run and 15) * scale, scale, colour)
        }
    }
}
