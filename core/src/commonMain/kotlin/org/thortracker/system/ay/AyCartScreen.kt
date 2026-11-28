package org.thortracker.system.ay

import kotlin.math.abs
import org.thortracker.system.fm.FmCart
import org.thortracker.system.fm.FmCartPalette
import org.thortracker.system.nes.CartEnvelopePlot
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.Px

/**
 * The colours of one home computer's screen, for the AY-3-8910 / YM2149 Sound screen's display. The chip served
 * several machines and a song is written for one of them ([AyVariant]), so the display is that machine's screen:
 * the same picture on each, in the colours its video hardware has.
 *
 * A screen has a [border] around its [paper], as these machines' pictures do. On the paper stand lettering to read
 * ([ink]) and to ignore ([quiet]) and thin [rule]s. A title [bar] runs across the top ([barInk], [barQuiet] for a
 * page that is not showing, [barRule] under it, [plate] and [plateInk] for the page that is). The pictures are
 * drawn in black windows ([well]: [wellInk], [wellQuiet], [wellRule]).
 *
 * In the windows colour says whose a thing is. Warm colours are the chip's two shared generators: the hardware
 * envelope ([env] over [envFill]) and the noise period ([noise] over [noiseFill]). Cool colours are a channel's own:
 * its level and gates ([own], [ownFill]) and its pitch ([pitch], [pitchFill]). [alarm] with [alarmInk] is kept for one
 * thing, the warning that a shared generator is taken by the latest note; no picture and no lettering under the
 * title bar wears it otherwise. [cursor] and [held] are the app's gold and white as this machine has them, [flash] a
 * value that just changed, [loop] and [release] the marks on an envelope's steps.
 */
internal class AyCartLook(
    val border: Int, val paper: Int, val ink: Int, val quiet: Int, val rule: Int,
    val bar: Int, val barInk: Int, val barQuiet: Int, val barRule: Int, val plate: Int, val plateInk: Int,
    val well: Int, val wellInk: Int, val wellQuiet: Int, val wellRule: Int,
    val env: Int, val envFill: Int, val noise: Int, val noiseFill: Int,
    val own: Int, val ownFill: Int, val pitch: Int, val pitchFill: Int,
    val loop: Int, val loopFill: Int, val release: Int,
    val alarm: Int, val alarmInk: Int, val cursor: Int, val held: Int, val flash: Int,
    val ornament: Int,
) {
    /** The line and the body of envelope [kind]'s steps: level and gates are the channel's own, the noise period is shared. */
    fun line(kind: AyEnvelopeKind): Int = when (kind) {
        AyEnvelopeKind.VOLUME, AyEnvelopeKind.MIXER -> own
        AyEnvelopeKind.ARPEGGIO, AyEnvelopeKind.PITCH -> pitch
        AyEnvelopeKind.NOISE -> noise
    }

    fun body(kind: AyEnvelopeKind): Int = when (kind) {
        AyEnvelopeKind.VOLUME, AyEnvelopeKind.MIXER -> ownFill
        AyEnvelopeKind.ARPEGGIO, AyEnvelopeKind.PITCH -> pitchFill
        AyEnvelopeKind.NOISE -> noiseFill
    }

    /** The step plot of each software envelope, by [AyEnvelopeKind] ordinal. */
    val plots: Array<CartEnvelopePlot.Colours> = Array(AyEnvelopeKind.entries.size) {
        val kind = AyEnvelopeKind.entries[it]
        CartEnvelopePlot.Colours(
            back = well, rule = wellRule, zero = wellQuiet, bar = body(kind), cap = line(kind), muted = wellRule,
            loop = loop, loopFill = loopFill, release = release, text = wellInk, quiet = wellQuiet,
            cursor = cursor, held = held, idle = wellRule, flash = flash,
        )
    }

    /** The FM kit's sweep graph in this machine's colours. */
    val sweep = FmCartPalette(glass = well, dim = wellRule, quiet = wellQuiet, text = wellInk, modulators = intArrayOf(pitch), carriers = intArrayOf(pitch))
}

/**
 * What the AY Sound screen draws on its display ([AyCartSoundPainter] lays it out): the four machines' looks, the
 * screen with its border and title bar, the hardware envelope's staircase at the chip's resolution, the small
 * picture of an R13 value, the noise generator's bits, a tick-by-tick bar picture, the three channel pads on their
 * shared rail and the warning banner. Nothing here allocates while drawing.
 */
internal object AyCartScreen {
    /** Columns from the frame's outside to the paper: the frame's two and the border's two. */
    const val EDGE = 4

    /** Rows of the title bar, a channel pad and the warning banner. */
    const val BAR = 11
    const val PAD = 11
    const val BANNER = 11

    /** Rows from the rail's top to the pads under it. */
    const val RAIL = 5

    /** Columns of a pad's letter and its three lamps, before any word. */
    const val PAD_LAMPS = 42

    /** What stands at the right end of a machine's title bar. */
    const val PLAIN = 0
    const val RAINBOW = 1
    const val BLOCKS = 2
    const val STRIPES = 3

    /** A pad's lamp: dark, lit by this sound, or fed by a generator this sound takes. */
    const val LAMP_OFF = 0
    const val LAMP_LIT = 1
    const val LAMP_SHARED = 2

    /** How the space under the envelope's staircase is filled: not at all, wholly, in fine stripes, or by the tone. */
    const val FILL_NONE = 0
    const val FILL_SOLID = 1
    const val FILL_HATCH = 2
    const val FILL_TONE = 3

    private fun c(rgb: Int) = rgb or 0xFF000000.toInt()

    /**
     * ZX Spectrum 128. Eight colours, each normal (D7) or bright (FF), fifteen in all because black has no bright.
     * The screen is the 128's own: white paper with black lettering, a black title bar with the red, yellow, green
     * and cyan stripes of its menu, and that menu's bright cyan bar for the page that is showing. In the windows a
     * thing is its bright colour over a body of the same colour without the bright bit: yellow for the envelope,
     * magenta for the noise, cyan and green for the channel's own. Red is the warning and nothing else.
     */
    val ZX = AyCartLook(
        border = c(0xD7D7D7), paper = c(0xD7D7D7), ink = c(0x000000), quiet = c(0x0000D7), rule = c(0x0000D7),
        bar = c(0x000000), barInk = c(0xFFFFFF), barQuiet = c(0xD7D7D7), barRule = c(0x000000), plate = c(0x00FFFF), plateInk = c(0x000000),
        well = c(0x000000), wellInk = c(0xFFFFFF), wellQuiet = c(0xD7D7D7), wellRule = c(0x0000D7),
        env = c(0xFFFF00), envFill = c(0xD7D700), noise = c(0xFF00FF), noiseFill = c(0xD700D7),
        own = c(0x00FFFF), ownFill = c(0x00D7D7), pitch = c(0x00FF00), pitchFill = c(0x00D700),
        // A loop is the blue paper behind its steps; its mark and name are in white without the bright bit, since the
        // Spectrum's blue lettering on black is the one pairing of its palette that cannot be read.
        loop = c(0xD7D7D7), loopFill = c(0x0000D7), release = c(0xFFFFFF),
        alarm = c(0xFF0000), alarmInk = c(0xFFFF00), cursor = c(0xFFFF00), held = c(0xFFFFFF), flash = c(0xFFFFFF),
        ornament = RAINBOW,
    )

    /**
     * Amstrad CPC. Twenty-seven colours, three levels (00, 80, FF) of red, green and blue. The screen is the one the
     * machine starts with: blue paper and border, bright yellow lettering. The half levels give it colours no other
     * machine here has: orange for the envelope, purple for the noise, sky blue for a loop.
     */
    val CPC = AyCartLook(
        border = c(0x000080), paper = c(0x000080), ink = c(0xFFFF00), quiet = c(0x8080FF), rule = c(0x0000FF),
        bar = c(0x0000FF), barInk = c(0xFFFF00), barQuiet = c(0x00FFFF), barRule = c(0x0000FF), plate = c(0xFFFF00), plateInk = c(0x000080),
        well = c(0x000000), wellInk = c(0xFFFFFF), wellQuiet = c(0x8080FF), wellRule = c(0x0000FF),
        env = c(0xFF8000), envFill = c(0x800000), noise = c(0xFF0080), noiseFill = c(0x800080),
        own = c(0x00FFFF), ownFill = c(0x008080), pitch = c(0x00FF00), pitchFill = c(0x008000),
        loop = c(0x0080FF), loopFill = c(0x000080), release = c(0xFF8080),
        alarm = c(0xFF0000), alarmInk = c(0xFFFF00), cursor = c(0xFFFF00), held = c(0xFFFFFF), flash = c(0xFFFFFF),
        ornament = BLOCKS,
    )

    /**
     * MSX. The TMS9918's fifteen colours, as the Konami SCC's screens use them: white on dark blue inside the cyan
     * border of the machine's second screen mode. Light yellow is the warning here as it is there.
     */
    val MSX = AyCartLook(
        border = c(0x65DBEF), paper = c(0x5955E0), ink = c(0xFFFFFF), quiet = c(0x65DBEF), rule = c(0x8076F1),
        bar = c(0x000000), barInk = c(0xFFFFFF), barQuiet = c(0xCCCCCC), barRule = c(0x000000), plate = c(0x65DBEF), plateInk = c(0x000000),
        well = c(0x000000), wellInk = c(0xFFFFFF), wellQuiet = c(0xCCCCCC), wellRule = c(0x5955E0),
        env = c(0xFF897D), envFill = c(0xB95E51), noise = c(0xB766B5), noiseFill = c(0xB766B5),
        own = c(0x65DBEF), ownFill = c(0x5955E0), pitch = c(0x74D07D), pitchFill = c(0x3AA241),
        loop = c(0x8076F1), loopFill = c(0x000000), release = c(0xDB6559),
        alarm = c(0xDED087), alarmInk = c(0x000000), cursor = c(0xCCC35E), held = c(0xFFFFFF), flash = c(0xFFFFFF),
        ornament = PLAIN,
    )

    /**
     * Atari ST. Five hundred and twelve colours, eight levels of red, green and blue. The screen is a GEM window:
     * black on white with the striped title bar of the window in front, a menu's inverse for the page that is
     * showing, and the desktop's green around it.
     */
    val ST = AyCartLook(
        border = c(0x00DB00), paper = c(0xFFFFFF), ink = c(0x000000), quiet = c(0x6D6D6D), rule = c(0x929292),
        bar = c(0xFFFFFF), barInk = c(0x000000), barQuiet = c(0x000000), barRule = c(0x000000), plate = c(0x000000), plateInk = c(0xFFFFFF),
        well = c(0x000000), wellInk = c(0xFFFFFF), wellQuiet = c(0xB6B6B6), wellRule = c(0x6D6D6D),
        env = c(0xFF6DFF), envFill = c(0x920092), noise = c(0xFF9249), noiseFill = c(0xB64900),
        own = c(0x6DFFFF), ownFill = c(0x009292), pitch = c(0x6DFF6D), pitchFill = c(0x009200),
        loop = c(0x6D6DFF), loopFill = c(0x000049), release = c(0xFFB6B6),
        alarm = c(0xFF0000), alarmInk = c(0xFFFFFF), cursor = c(0xFFFF00), held = c(0xFFFFFF), flash = c(0xFFFFFF),
        ornament = STRIPES,
    )

    fun look(variant: AyVariant): AyCartLook = when (variant) {
        AyVariant.ZX128 -> ZX
        AyVariant.CPC -> CPC
        AyVariant.MSX -> MSX
        AyVariant.ATARI_ST -> ST
    }

    private val RAINBOW_COLOURS = intArrayOf(c(0xFF0000), c(0xFFFF00), c(0x00FF00), c(0x00FFFF))
    private val BLOCK_COLOURS = intArrayOf(c(0xFF0000), c(0x00FF00), c(0x0000FF))

    // ---- the screen --------------------------------------------------------------------------------------------

    /** The machine's screen in the box [x], [y], [w], [h]: the frame, the border and the paper [EDGE] in from it. */
    fun screen(p: Px, look: AyCartLook, x: Int, y: Int, w: Int, h: Int) {
        p.frame(x, y, w, h, look.border, Cart.FOG)
        p.rect(x + EDGE, y + EDGE, w - 2 * EDGE, h - 2 * EDGE, look.paper)
    }

    /** The title bar across the top of the paper. */
    fun bar(p: Px, look: AyCartLook, x: Int, y: Int, w: Int) {
        p.rect(x, y, w, BAR, look.bar)
        if (look.barRule != look.bar) p.rect(x, y + BAR - 1, w, 1, look.barRule)
    }

    /** Width of [ornament] on [look]'s bar; 0 when the machine has none that stands at the bar's end. */
    fun ornamentWidth(look: AyCartLook): Int = when (look.ornament) {
        RAINBOW -> 21
        BLOCKS -> 23
        else -> 0
    }

    /** The machine's mark, ending at [right] on the bar at [y]: the Spectrum 128's stripes, the Amstrad's three colours. */
    fun ornament(p: Px, look: AyCartLook, right: Int, y: Int) {
        when (look.ornament) {
            RAINBOW -> {
                val x0 = right - 21
                for (r in 0 until BAR) {
                    val lean = (BAR - 1 - r) / 2
                    for (i in 0..3) p.rect(x0 + lean + i * 4, y + r, 4, 1, RAINBOW_COLOURS[i])
                }
            }
            BLOCKS -> {
                p.rect(right - 22, y + 1, 23, 9, look.well)
                for (i in 0..2) p.rect(right - 20 + i * 7, y + 3, 5, 5, BLOCK_COLOURS[i])
            }
            else -> Unit
        }
    }

    /** The lines of a GEM window's title bar between [x0] and [x1], where nothing is written. */
    fun stripes(p: Px, look: AyCartLook, x0: Int, x1: Int, y: Int) {
        if (look.ornament != STRIPES || x1 - x0 < 8) return
        var r = 2
        while (r < BAR - 2) { p.rect(x0, y + r, x1 - x0, 1, look.barInk); r += 2 }
    }

    // ---- the hardware envelope ---------------------------------------------------------------------------------

    /**
     * The level of R13 value [r13] (any of the 16) at step [i] of a run of ramps, each [steps] levels long:
     * [AyInstrumentView.shapeLevels] one value at a time, for drawing without a list.
     */
    fun level(r13: Int, steps: Int, i: Int): Int {
        val cont = r13 and 8 != 0
        val attack = r13 and 4 != 0
        val alternate = if (cont) r13 and 2 != 0 else attack
        val hold = if (cont) r13 and 1 != 0 else true
        val top = steps - 1
        val ramp = i / steps
        val k = i % steps
        if (ramp == 0) return if (attack) k else top - k
        if (hold) return if (if (alternate) !attack else attack) top else 0
        val rising = if (alternate && ramp % 2 == 1) !attack else attack
        return if (rising) k else top - k
    }

    /** Rows the staircase of a [steps]-level envelope takes at [unit] rows a level: the line is two rows thick from 3 up. */
    fun stairRows(steps: Int, unit: Int): Int = (steps - 1) * unit + if (unit >= 3) 2 else 1

    /**
     * R13 value [r13]'s staircase over [ramps] ramps of [steps] levels, [stepW] columns a step and [unit] rows a
     * level, standing on row [bottom] from column [x]: a dotted rule where each ramp ends, the level as a [line],
     * and under it what the channel puts out, in [body]. [fill] says how: nothing, the level itself (no tone gate:
     * the bare envelope), fine stripes (a tone too fast to draw) or the tone's own square, high for [half] columns
     * and low for as many. [lit] is the step being played, drawn as a column of [AyCartLook.flash] (-1: none).
     */
    fun stairs(
        p: Px, look: AyCartLook, x: Int, bottom: Int, stepW: Int, unit: Int, r13: Int, steps: Int, ramps: Int,
        line: Int, body: Int, fill: Int, half: Float, lit: Int = -1,
    ) {
        val thick = if (unit >= 3) 2 else 1
        val rows = stairRows(steps, unit)
        for (r in 1 until ramps) FmCart.dots(p, x + r * steps * stepW, bottom - rows + 1, 1, rows, look.wellRule, 2)
        var before = Int.MIN_VALUE
        for (i in 0 until ramps * steps) {
            val sx = x + i * stepW
            val y = bottom - level(r13, steps, i) * unit - thick + 1
            val under = bottom - (y + thick) + 1
            if (under > 0) when (fill) {
                FILL_SOLID -> p.rect(sx, y + thick, stepW, under, body)
                FILL_HATCH -> {
                    var c = (i * stepW) % 2
                    while (c < stepW) { p.rect(sx + c, y + thick, 1, under, body); c += 2 }
                }
                FILL_TONE -> {
                    var c = 0
                    while (c < stepW) {
                        val phase = ((i * stepW + c) / half).toInt()
                        var end = c + 1
                        while (end < stepW && ((i * stepW + end) / half).toInt() == phase) end++
                        if (phase % 2 == 0) p.rect(sx + c, y + thick, end - c, under, body)
                        c = end
                    }
                }
                else -> Unit
            }
            p.rect(sx, y, stepW, thick, line)
            if (before != Int.MIN_VALUE && before != y) p.rect(sx, minOf(before, y), 1, abs(before - y) + thick, line)
            // The step being played stands out as a whole column, from its level to the floor.
            if (i == lit) p.rect(sx, y, stepW, bottom - y + 1, look.flash)
            before = y
        }
    }

    /**
     * R13 value [r13] as a small line picture [w] by [h]: [ramps] ramps of sixteen levels, enough to tell every
     * shape from the others (down or up, once or again, back or over).
     */
    fun shape(p: Px, x: Int, y: Int, w: Int, h: Int, r13: Int, ramps: Int, color: Int) {
        if (w < 2 || h < 2) return
        var before = Int.MIN_VALUE
        var start = 0
        for (c in 0..w) {
            val yy = if (c == w) Int.MAX_VALUE else y + h - 1 - level(r13, 16, c * ramps * 16 / w) * (h - 1) / 15
            if (yy == before) continue
            if (before != Int.MIN_VALUE) {
                p.rect(x + start, before, c - start, 1, color)
                if (c < w) p.rect(x + c, minOf(before, yy), 1, abs(before - yy) + 1, color)
            }
            before = yy
            start = c
        }
    }

    // ---- the noise generator -----------------------------------------------------------------------------------

    /**
     * The chip's noise: a 17-bit shift register fed by bit 0 xor bit 3, started at 1 and read at bit 0, as this
     * app's own chip core steps it (`ay_psg.c`, `lfsr_step`). The picture starts some way in, past the long runs
     * of zeros the seed gives.
     */
    private val NOISE = BooleanArray(1024).also {
        var s = 1
        for (i in it.indices) {
            it[i] = s and 1 != 0
            s = (s shr 1) or (((s xor (s shr 3)) and 1) shl 16)
        }
    }
    private const val NOISE_START = 700

    fun noiseBit(i: Int): Boolean = NOISE[(NOISE_START + i).mod(NOISE.size)]

    /**
     * The noise generator's output as a line [w] by [h]: its real bits, each as wide as the noise [period] is long
     * (period 1, the finest, is one column a bit; 0 plays as 1), from bit [first] on.
     */
    fun hiss(p: Px, x: Int, y: Int, w: Int, h: Int, period: Int, color: Int, first: Int = 0) {
        val bit = maxOf(1, period)
        var c = 0
        var k = first
        var before = -1
        while (c < w) {
            val high = if (noiseBit(k)) 1 else 0
            val run = minOf(bit, w - c)
            p.rect(x + c, if (high == 1) y else y + h - 1, run, 1, color)
            if (before >= 0 && before != high) p.rect(x + c, y, 1, h, color)
            before = high
            c += run
            k++
        }
    }

    // ---- tick pictures -----------------------------------------------------------------------------------------

    /**
     * One bar a tick: [count] of [values], [pitch] columns apart, [top] the largest value and [rows] its height,
     * standing on row [bottom]. A bar is [body] under a top row of [line]; a value of 0 is a dot on the floor, and
     * a negative one (nothing asked for on that tick) is left out. [lit] is the tick being played (-1: none).
     */
    fun ticks(p: Px, look: AyCartLook, x: Int, bottom: Int, pitch: Int, rows: Int, top: Int, values: IntArray, count: Int, line: Int, body: Int, lit: Int = -1) {
        val bw = maxOf(1, pitch - 1)
        for (t in 0 until count) {
            val v = values[t]
            if (v < 0) continue
            val bx = x + t * pitch
            val height = (v * rows + top / 2) / top
            if (height <= 0) { p.rect(bx, bottom, bw, 1, if (t == lit) look.flash else look.wellRule); continue }
            if (t == lit) { p.rect(bx, bottom - height + 1, bw, height, look.flash); continue }
            p.rect(bx, bottom - height + 1, bw, height, body)
            p.rect(bx, bottom - height + 1, bw, 1, line)
        }
    }

    // ---- the three channels on their shared rail ---------------------------------------------------------------

    private val LAMP = arrayOf("T", "N", "E")

    /**
     * A channel's pad, [PAD] rows tall: its [letter] (in inverse on the channel Listen plays on) and three lamps
     * for what reaches its output, the tone, the noise and the envelope, each
     * [LAMP_OFF], [LAMP_LIT] in its own colour, or [LAMP_SHARED]: an outline in the warning colour on a channel that
     * would hear the generator this sound takes. [word] follows where it fits. [tight] sets the lamps a column
     * closer, for a pad narrower than [PAD_LAMPS].
     */
    fun pad(
        p: Px, look: AyCartLook, x: Int, y: Int, w: Int, letter: String, listen: Boolean, tone: Int, noise: Int, env: Int,
        word: String, tight: Boolean = false,
    ) {
        p.rect(x, y, w, PAD, look.well)
        if (listen) {
            p.rect(x + 1, y + 1, 9, 9, look.wellInk)
            p.text(letter, x + 3, y + 2, look.well)
        } else p.text(letter, x + 3, y + 2, look.wellQuiet)
        val pitch = if (tight) 9 else 10
        val box = if (tight) 8 else 9
        for (i in 0..2) {
            val state = when (i) { 0 -> tone; 1 -> noise; else -> env }
            val colour = when (i) { 0 -> look.own; 1 -> look.noise; else -> look.env }
            val lx = x + (if (tight) 11 else 12) + i * pitch
            when (state) {
                LAMP_LIT -> {
                    p.rect(lx, y + 1, box, 9, colour)
                    p.text(LAMP[i], lx + 2, y + 2, look.well)
                }
                LAMP_SHARED -> {
                    p.rect(lx, y + 1, box, 1, look.alarm); p.rect(lx, y + 9, box, 1, look.alarm)
                    p.rect(lx, y + 1, 1, 9, look.alarm); p.rect(lx + box - 1, y + 1, 1, 9, look.alarm)
                    p.text(LAMP[i], lx + 2, y + 2, look.alarm)
                }
                else -> p.text(LAMP[i], lx + 2, y + 2, look.wellRule)
            }
        }
        if (!tight && word.isNotEmpty() && PAD_LAMPS + 3 + p.textWidth(word) + 2 <= w) p.text(word, x + PAD_LAMPS + 3, y + 2, if (listen) look.wellInk else look.wellQuiet)
    }

    /**
     * The rail the two generators feed and the three channels hang from, [w] wide at [x], [y], with the drop to a
     * pad at each of [taps] (three columns). [hot] is a generator this sound takes: the rail and the drops to the
     * other two channels are then in the warning colour, and the drop to channel [listen] in the paper's ink.
     */
    fun rail(p: Px, look: AyCartLook, x: Int, y: Int, w: Int, taps: IntArray, listen: Int, hot: Boolean) {
        if (hot) p.rect(x, y, w, 2, look.alarm) else FmCart.dots(p, x, y, w, 1, look.quiet, 2)
        for (i in 0..2) {
            if (i == listen) p.rect(taps[i], y, 2, RAIL, look.ink)
            else if (hot) p.rect(taps[i], y, 2, RAIL, look.alarm)
            else FmCart.dots(p, taps[i], y, 1, RAIL, look.quiet, 2)
        }
    }

    /** The stub from a generator's window down to the rail: solid in the warning colour when this sound takes it. */
    fun stub(p: Px, look: AyCartLook, x: Int, y: Int, h: Int, hot: Boolean) {
        if (hot) p.rect(x, y, 2, h, look.alarm) else FmCart.dots(p, x, y, 1, h, look.quiet, 2)
    }

    /**
     * The line about the shared generators, [BANNER] rows tall: the first of [options] that fits. [hot] sets it on
     * the warning colour behind a mark that turns with [blink]; otherwise it is quiet lettering under a rule.
     */
    fun banner(p: Px, look: AyCartLook, x: Int, y: Int, w: Int, options: Array<String>, hot: Boolean, blink: Int) {
        if (!hot) {
            p.rect(x, y, w, 1, look.rule)
            FmCart.options(p, options, x + 3, y + 3, w - 6, look.quiet)
            return
        }
        p.rect(x, y, w, BANNER, look.alarm)
        if (blink == 0) p.rect(x + 2, y + 1, 9, 9, look.alarmInk)
        p.text("!", x + 4, y + 2, if (blink == 0) look.alarm else look.alarmInk)
        FmCart.options(p, options, x + 14, y + 2, w - 17, look.alarmInk)
    }

    // ---- pictures on the app's own chips -----------------------------------------------------------------------

    /** Choice [k] of Source: the tone's square, the noise as the FM kit dots it, both, or the bare envelope's ramp. */
    fun source(p: Px, k: Int, x: Int, y: Int, w: Int, h: Int, ink: Int) {
        when (k) {
            0 -> p.pulse(x, y, w, h, 0.5f, ink, maxOf(4, w / 2))
            1 -> FmCart.wave(p, x, y, w, h, FmCart.NOISE, ink)
            2 -> {
                p.pulse(x, y, w, h - 4, 0.5f, ink, maxOf(4, w / 2))
                FmCart.wave(p, x, y + h - 3, w, 3, FmCart.NOISE, ink)
            }
            else -> shape(p, x, y, w, h, 8, 2, ink)
        }
    }

    /** A software level over [count] ticks as a filled shape [w] by [h]: [levels] of 0..15. */
    fun contour(p: Px, levels: IntArray, count: Int, x: Int, y: Int, w: Int, h: Int, ink: Int) {
        for (c in 0 until w) {
            val rows = (levels[c * count / w] * h + 14) / 15
            if (rows > 0) p.rect(x + c, y + h - rows, 1, rows, ink)
        }
    }
}
