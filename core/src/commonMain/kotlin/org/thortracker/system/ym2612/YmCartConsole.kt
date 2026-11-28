package org.thortracker.system.ym2612

import org.thortracker.system.fm.FmCartPalette
import org.thortracker.system.nes.CartEnvelopePlot
import org.thortracker.system.nes.PcmData
import org.thortracker.ui.cart.CartTrace
import org.thortracker.ui.cart.Px

/**
 * The Mega Drive's own display in the Cartridge look. Its video chip has three bits for each of red, green and
 * blue, so a Mega Drive picture can hold 512 colours and no others. Everything drawn inside the display's frame is
 * one of those 512 ([c] names one by its three levels, [snap] brings a mixed shade back to the nearest, and
 * [inGamut] is how the tests check a rendered frame).
 *
 * The display is the console itself, seen from the front: black glass under a band of the console's black plastic,
 * the red line that runs round the machine underneath it, and the red "16-BIT" plate in the blue-white lettering of
 * the case. All three kinds of sound a slot can hold (an FM voice, a PSG sound, a PCM kit) are shown on this one
 * console, with the same band and the same lettering, so they read as three cartridges in one machine.
 *
 * The four operators have a colour each, the same in the algorithm, on the envelopes and down the columns of the
 * register grid, whatever role the algorithm gives them: [OP]. A role is told by shape (a carrier's box is filled,
 * a modulator's outlined) and by the word beside it. That is the opposite of the YM2151 screen, which has two
 * colours and tells role by colour; with six pages of per-operator numbers on this chip, finding "operator 3"
 * anywhere on the screen at a glance is worth more.
 *
 * What a sound sends to the output is drawn as a [YmCartTrace]: columns standing on a centre rule, a quiet body
 * under a bright cap. The YM2612's nine-bit DAC has a step missing between zero and the first negative level (the
 * "ladder effect" that gives quiet FM its grit), and PCM plays through the same DAC, so the FM voice's wave and a PCM
 * recording are both drawn with that one row left dark under the rule. The PSG is a different chip and has no such
 * step: its levels stand on the floor.
 */
internal object YmCartConsole {
    /** The eight levels of one colour channel, as the console's video output measures them. */
    private val LEVELS = intArrayOf(0, 52, 87, 116, 144, 172, 206, 255)

    /** The colour with [r], [g] and [b] at levels 0..7. */
    fun c(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (LEVELS[r] shl 16) or (LEVELS[g] shl 8) or LEVELS[b]

    private fun nearest(v: Int): Int {
        var best = 0
        for (i in 1..7) if (kotlin.math.abs(LEVELS[i] - v) < kotlin.math.abs(LEVELS[best] - v)) best = i
        return LEVELS[best]
    }

    /** The Mega Drive colour nearest to [argb]. */
    fun snap(argb: Int): Int = (argb and (0xFF shl 24)) or (nearest(argb shr 16 and 0xFF) shl 16) or (nearest(argb shr 8 and 0xFF) shl 8) or nearest(argb and 0xFF)

    /** Whether [argb] is one of the 512. */
    fun inGamut(argb: Int): Boolean = snap(argb) == argb

    val BLACK = c(0, 0, 0)
    val WHITE = c(7, 7, 7)

    /** The case: black plastic, the ridge that catches the light along its top edge. */
    val PLASTIC = c(1, 1, 1)
    val RIDGE = c(2, 2, 2)

    /** The red line round the console and its shadow; the "16-BIT" plate is the same red. */
    val RED = c(6, 0, 1)
    val RED_SHADE = c(3, 0, 0)

    /** Rules and unlit parts, lettering to ignore, and the blue-white lettering to read. */
    val RULE = c(1, 1, 2)
    val QUIET = c(3, 4, 5)
    val TEXT = c(6, 6, 7)

    /** The cursor on the glass: the app's gold, as near as the console can show it. */
    val GOLD = c(7, 6, 1)

    /** A warning written on the glass (FM 3's offsets silent, a missing sample): red, lighter than the line. */
    val ALERT = c(7, 2, 2)

    /** The body and the cap of a trace, and of a PSG level. */
    val STEEL = c(1, 2, 4)
    val SIGNAL = c(5, 6, 7)

    /** Operators 1 to 4: blue, green, orange and pink. */
    val OP = intArrayOf(c(2, 5, 7), c(2, 7, 3), c(7, 4, 1), c(7, 2, 5))

    val PALETTE = FmCartPalette(
        glass = BLACK, dim = RULE, quiet = QUIET, text = TEXT, modulators = OP, carriers = OP,
        snap = ::snap, cursor = GOLD, held = WHITE,
    )

    // ---- the band ---------------------------------------------------------------------------------------------

    /** Rows of the band of plastic and of the red line under it. */
    const val BAND = 11
    const val LINE = 2

    /** The band across the top of a display [w] wide: the plastic with its ridge, and the red line under it. */
    fun band(p: Px, x: Int, y: Int, w: Int) {
        p.rect(x, y, w, BAND, PLASTIC)
        p.rect(x, y, w, 1, RIDGE)
        p.rect(x, y + BAND, w, 1, RED)
        p.rect(x, y + BAND + 1, w, 1, RED_SHADE)
    }

    private const val BADGE = "16-BIT"

    /** Canvas pixels the "16-BIT" plate takes. */
    fun badgeWidth(p: Px): Int = p.textWidth(BADGE) + 8

    /** The "16-BIT" plate ending at [right] on the band at [y]: the red line rises into it. Returns its left edge. */
    fun badge(p: Px, right: Int, y: Int): Int {
        val w = badgeWidth(p)
        p.rect(right - w, y + 1, w, BAND - 1, RED)
        p.rect(right - w, y + 1, w, 1, c(7, 2, 3))
        p.text(BADGE, right - w + 4, y + 3, TEXT)
        return right - w
    }

    /**
     * A page tab on the band at [x]: the showing one is a plate of the glass itself that runs down through the red
     * line into the picture, the others are lettered on the plastic. [used] underlines a page that holds something.
     * [pad] is the room each side of the word. Returns the tab's width.
     */
    fun tab(p: Px, x: Int, y: Int, word: String, on: Boolean, used: Boolean, pad: Int = 3): Int {
        val w = p.textWidth(word) + 2 * pad
        if (on) {
            p.rect(x, y + 1, w, BAND + LINE - 1, BLACK)
            p.rect(x, y + 1, w, 1, RED)
        }
        p.text(word, x + pad, y + 3, if (on) TEXT else QUIET)
        if (used) p.rect(x + pad, y + 11, w - 2 * pad, 1, if (on) TEXT else QUIET)
        return w
    }

    /** Canvas pixels a row of tabs takes with [pad] each side of every word. */
    fun tabsWidth(p: Px, words: Array<String>, pad: Int = 3): Int {
        var width = 0
        for (i in words.indices) width += p.textWidth(words[i]) + 2 * pad + 1
        return width
    }

    // ---- envelope pages ---------------------------------------------------------------------------------------

    /** The step plot of a PSG envelope page: volume in the PSG's steel, arpeggio in green, pitch in pink. */
    private fun plot(bar: Int, cap: Int) = CartEnvelopePlot.Colours(
        back = BLACK, rule = RULE, zero = QUIET, bar = bar, cap = cap, muted = RULE,
        loop = c(2, 5, 7), loopFill = c(0, 0, 1), release = ALERT, text = TEXT, quiet = QUIET,
        cursor = GOLD, held = WHITE, idle = c(2, 2, 3), flash = WHITE,
    )

    val VOLUME_PLOT = plot(STEEL, SIGNAL)
    val ARPEGGIO_PLOT = plot(c(0, 3, 1), OP[1])
    val PITCH_PLOT = plot(c(4, 0, 2), OP[3])
}

/**
 * One picture of what a sound sends to the output: a run of columns, each holding the lowest and the highest value
 * the signal takes there, -127..127. An FM voice's wave ([YmCartWave]) and a PCM recording are both kept as one, so
 * they are drawn alike, and both are built once and kept: drawing reads the columns and allocates nothing.
 */
internal class YmCartTrace {
    private val columns = CartTrace()

    /** Columns the trace holds. */
    val size: Int get() = columns.size

    /** Starts a trace of [columns] columns; every column must then be [put]. */
    fun begin(columns: Int) = this.columns.begin(columns)

    fun put(column: Int, low: Int, high: Int) = columns.put(column, low.coerceIn(-127, 127), high.coerceIn(-127, 127))

    fun low(column: Int): Int = columns.low(column)
    fun high(column: Int): Int = columns.high(column)

    /**
     * A stored recording drawn from its own bytes: each column the least and greatest of at most 64 of the samples
     * under it. Read again only when the recording or the width changes; returns true when it was.
     */
    fun of(data: PcmData, columns: Int): Boolean = this.columns.cut(data, PCM, columns, most = 64, floor = -127, ceiling = 127)

    /** A recording kept as signed frames, every frame of each column's share read; true when it was read again. */
    fun of(data: List<Int>, columns: Int): Boolean = this.columns.cut(data, CartTrace.LIST, columns, floor = -127, ceiling = 127)

    private companion object {
        val PCM: CartTrace.Frames = object : CartTrace.Frames {
            override fun size(data: Any): Int = (data as PcmData).size
            override fun frame(data: Any, i: Int): Int = (data as PcmData).signed(i)
        }
    }

    /**
     * The trace in the box [x], [y], [w], [h], centred on a rule across its middle: [body] from the rule out to each
     * column's value and [cap] on the value itself. [ladder] leaves the first row under the rule dark, the step the
     * YM2612's DAC does not have. Equal columns side by side are one rectangle.
     */
    fun draw(p: Px, x: Int, y: Int, w: Int, h: Int, body: Int, cap: Int, rule: Int, ladder: Boolean = true) {
        if (w < 2 || h < 5) return
        val gap = if (ladder) 1 else 0
        val centre = y + (h - 1 - gap) / 2
        val up = centre - y
        val down = y + h - 1 - centre - gap
        p.rect(x, centre, w, 1, rule)
        val n = minOf(size, w)
        var from = 0
        for (i in 1..n) {
            if (i < n && columns.low(i) == columns.low(from) && columns.high(i) == columns.high(from)) continue
            val high = columns.high(from)
            val low = columns.low(from)
            val width = i - from
            if (high > 0) {
                val rows = (high * up + 63) / 127
                if (rows > 0) {
                    if (rows > 1) p.rect(x + from, centre - rows + 1, width, rows - 1, body)
                    p.rect(x + from, centre - rows, width, 1, cap)
                }
            }
            if (low < 0) {
                val rows = (-low * down + 63) / 127
                if (rows > 0) {
                    if (rows > 1) p.rect(x + from, centre + gap + 1, width, rows - 1, body)
                    p.rect(x + from, centre + gap + rows, width, 1, cap)
                }
            }
            from = i
        }
    }
}
