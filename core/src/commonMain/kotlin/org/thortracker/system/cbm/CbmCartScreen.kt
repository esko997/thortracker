package org.thortracker.system.cbm

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import org.thortracker.system.nes.CartEnvelopePlot
import org.thortracker.ui.cart.Px

/**
 * The two Commodores' own displays in the Cartridge look. One editor serves two machines, and each brings its
 * screen: a border, the paper inside it, and lettering in that machine's colours under a strip of its case.
 *
 * - The **VIC-20**: a white screen in a thick cyan border with blue letters, as it starts up. Its characters are
 *   much wider than they are tall, so its lettering is the app's typeface drawn two pixels wide ([Px.wide]): 22
 *   columns fill the smallest canvas, as they fill a VIC's screen. It has 16 colours and no shades between them, so
 *   a level is a height. Its case is cream with brown keys and four tan function keys.
 * - The **C16 and Plus/4**: the TED makes 121 colours, 16 hues at 8 luminances ([CbmCartTed]), so here a level is a
 *   brightness as well: the chip's nine volume steps are black and the eight luminances of one hue. The screen is
 *   black in the lavender border the machine starts with; the case is dark grey with light keys.
 *
 * Every colour on a screen is one its machine can make; the case strips are the plastics.
 */
internal class CbmCartLook(
    val chip: CbmChip,
    /** The machine's name on its case, and the shorter one for a narrow strip. */
    val name: String,
    val shortName: String,
    /** Canvas pixels to a letter's pixel across ([Px.wide]), the columns of a character, and the rows of a line. */
    val wide: Int,
    val column: Int,
    val line: Int,
    /** Columns one player tick takes on the timing deck, and rows one step of the master volume takes on its scale. */
    val tick: Int,
    val step: Int,
    /** The least border beside and above the paper on the Sound face. */
    val borderX: Int,
    val borderY: Int,
    val border: Int,
    val paper: Int,
    /** Lettering to read, lettering to pass over, and rules. */
    val ink: Int,
    val quiet: Int,
    val faint: Int,
    /** A lane's track, where it differs from the paper. */
    val track: Int,
    /** By master volume level: a sounding tick, the shared volume a sound has taken, and the volume left alone. */
    val gate: IntArray,
    val hazard: IntArray,
    val calm: IntArray,
    /** The caution lettering, and the stripes over voices a recording silences. */
    val warn: Int,
    val tape: Int,
    /** Where the cursor is, a value held or just changed, the tick being played, and the OFF mark. */
    val cursor: Int,
    val lit: Int,
    val off: Int,
    /** The case strip: its plastic, a shaded edge, its lettering, a caution on it, and its keys. */
    val case: Int,
    val caseShade: Int,
    val caseText: Int,
    val caseWarn: Int,
    val key: Int,
    val keyShade: Int,
    /** The step plots, by [CbmEnvelopeKind]. */
    val plots: Array<CartEnvelopePlot.Colours>,
) {
    val levels: Int get() = chip.maxVolume
}

/** The VIC-20's sixteen colours. */
internal object CbmCartVic {
    const val BLACK = 0xFF000000.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()
    const val RED = 0xFFB61F21.toInt()
    const val CYAN = 0xFF4DF0FF.toInt()
    const val PURPLE = 0xFFB43FFF.toInt()
    const val GREEN = 0xFF44E237.toInt()
    const val BLUE = 0xFF1A34FF.toInt()
    const val YELLOW = 0xFFDCD71B.toInt()
    const val ORANGE = 0xFFCA5400.toInt()
    const val LIGHT_ORANGE = 0xFFE9B072.toInt()
    const val PINK = 0xFFE79293.toInt()
    const val LIGHT_CYAN = 0xFF9AF7FD.toInt()
    const val LIGHT_PURPLE = 0xFFE09FFF.toInt()
    const val LIGHT_GREEN = 0xFF8FE493.toInt()
    const val LIGHT_BLUE = 0xFF8290FF.toInt()
    const val LIGHT_YELLOW = 0xFFE5DE85.toInt()

    val ALL = intArrayOf(BLACK, WHITE, RED, CYAN, PURPLE, GREEN, BLUE, YELLOW, ORANGE, LIGHT_ORANGE, PINK, LIGHT_CYAN, LIGHT_PURPLE, LIGHT_GREEN, LIGHT_BLUE, LIGHT_YELLOW)
}

/**
 * The TED's colours: hue 0 is black, hue 1 the greys, and fourteen hues round the colour wheel, each at eight
 * luminances. The table is made the way the chip makes its picture: a luminance for the level and a colour signal
 * at the hue's phase, turned into red, green and blue as a television does.
 */
internal object CbmCartTed {
    const val GREY = 1
    const val RED = 2
    const val CYAN = 3
    const val PURPLE = 4
    const val GREEN = 5
    const val BLUE = 6
    const val YELLOW = 7
    const val ORANGE = 8
    const val LIGHT_BLUE = 13
    const val VIOLET = 14

    /** The eight luminances, from the chip's output levels (black is below all of them). */
    private val LUMA = doubleArrayOf(0.143, 0.196, 0.25, 0.321, 0.464, 0.571, 0.75, 1.0)

    /** The phase of each hue's colour signal, in degrees. */
    private val PHASE = doubleArrayOf(0.0, 0.0, 103.0, 283.0, 53.0, 241.0, 347.0, 167.0, 129.0, 148.0, 195.0, 83.0, 265.0, 323.0, 23.0, 213.0)
    private const val CHROMA = 0.23

    private val TABLE = IntArray(16 * 8) { i ->
        val hue = i / 8
        val y = LUMA[i % 8]
        if (hue == 0) 0xFF000000.toInt() else {
            val u = if (hue == 1) 0.0 else CHROMA * cos(PHASE[hue] * PI / 180)
            val v = if (hue == 1) 0.0 else CHROMA * sin(PHASE[hue] * PI / 180)
            fun part(x: Double) = (x * 255).roundToInt().coerceIn(0, 255)
            (0xFF shl 24) or (part(y + 1.140 * v) shl 16) or (part(y - 0.395 * u - 0.581 * v) shl 8) or part(y + 2.032 * u)
        }
    }

    /** The colour of [hue] (0..15) at luminance [lum] (0..7, clamped). */
    fun c(hue: Int, lum: Int): Int = TABLE[(hue and 15) * 8 + lum.coerceIn(0, 7)]

    val BLACK = c(0, 0)
    val WHITE = c(GREY, 7)

    /** Whether [colour] is one of the 121. */
    fun has(colour: Int): Boolean = TABLE.contains(colour)

    /**
     * The chip's nine volume steps in one hue: nothing, then its luminances from the darkest up to [brightest]
     * (the loudest steps share that one). The brightest luminance of every hue is nearly white, so a ramp that has
     * to stay its colour stops short of it.
     */
    fun ramp(hue: Int, brightest: Int = 7): IntArray = IntArray(9) { if (it == 0) BLACK else c(hue, minOf(it - 1, brightest)) }
}

internal object CbmCartScreen {
    /** Rows of the case strip along the top of a display. */
    const val BAND = 13

    private fun flat(levels: Int, colour: Int) = IntArray(levels + 1) { colour }

    private fun vicPlot(bar: Int) = CartEnvelopePlot.Colours(
        back = CbmCartVic.WHITE, rule = CbmCartVic.LIGHT_BLUE, zero = CbmCartVic.BLUE, bar = bar, cap = CbmCartVic.BLACK, muted = CbmCartVic.LIGHT_PURPLE,
        loop = CbmCartVic.BLUE, loopFill = CbmCartVic.LIGHT_YELLOW, release = CbmCartVic.PURPLE, text = CbmCartVic.BLUE, quiet = CbmCartVic.LIGHT_BLUE,
        cursor = CbmCartVic.ORANGE, held = CbmCartVic.BLACK, idle = CbmCartVic.LIGHT_ORANGE, flash = CbmCartVic.BLACK,
    )

    private fun tedPlot(hue: Int, bands: IntArray?) = CartEnvelopePlot.Colours(
        back = CbmCartTed.c(CbmCartTed.GREY, 0), rule = CbmCartTed.c(CbmCartTed.GREY, 2), zero = CbmCartTed.c(CbmCartTed.GREY, 4), bar = CbmCartTed.c(hue, 4), cap = CbmCartTed.c(hue, 7),
        muted = CbmCartTed.c(CbmCartTed.GREY, 2), loop = CbmCartTed.c(CbmCartTed.LIGHT_BLUE, 5), loopFill = CbmCartTed.c(CbmCartTed.GREY, 1), release = CbmCartTed.c(CbmCartTed.PURPLE, 5),
        text = CbmCartTed.c(CbmCartTed.GREY, 6), quiet = CbmCartTed.c(CbmCartTed.GREY, 4), cursor = CbmCartTed.c(CbmCartTed.YELLOW, 6), held = CbmCartTed.WHITE,
        idle = CbmCartTed.c(CbmCartTed.GREY, 3), flash = CbmCartTed.WHITE, bands = bands,
    )

    /** The VIC-20: white paper, cyan border, blue letters two pixels wide. The shared volume is red wherever it is drawn. */
    val VIC = CbmCartLook(
        chip = CbmChip.VIC, name = "VIC-20", shortName = "VIC-20", wide = 2, column = 12, line = 9, tick = 6, step = 1, borderX = 26, borderY = 6,
        border = CbmCartVic.CYAN, paper = CbmCartVic.WHITE, ink = CbmCartVic.BLUE, quiet = CbmCartVic.LIGHT_BLUE, faint = CbmCartVic.LIGHT_CYAN, track = CbmCartVic.WHITE,
        gate = flat(15, CbmCartVic.BLUE), hazard = flat(15, CbmCartVic.RED), calm = flat(15, CbmCartVic.LIGHT_BLUE),
        warn = CbmCartVic.RED, tape = CbmCartVic.PINK, cursor = CbmCartVic.ORANGE, lit = CbmCartVic.BLACK, off = CbmCartVic.PURPLE,
        case = 0xFFD8CCAE.toInt(), caseShade = 0xFFB9AC8B.toInt(), caseText = 0xFF4E3B28.toInt(), caseWarn = 0xFF9C1C1E.toInt(),
        key = 0xFFC98A3C.toInt(), keyShade = 0xFF8E5E22.toInt(),
        plots = arrayOf(vicPlot(CbmCartVic.RED), vicPlot(CbmCartVic.GREEN), vicPlot(CbmCartVic.CYAN), vicPlot(CbmCartVic.BLUE)),
    )

    /** The C16 and Plus/4: black paper in the lavender border, grey letters, and every level a luminance of its hue. */
    val TED = CbmCartLook(
        chip = CbmChip.TED, name = "C16 · PLUS/4", shortName = "C16", wide = 1, column = 6, line = 9, tick = 4, step = 2, borderX = 8, borderY = 6,
        border = CbmCartTed.c(CbmCartTed.VIOLET, 6), paper = CbmCartTed.BLACK, ink = CbmCartTed.c(CbmCartTed.GREY, 6), quiet = CbmCartTed.c(CbmCartTed.GREY, 4),
        faint = CbmCartTed.c(CbmCartTed.GREY, 2), track = CbmCartTed.c(CbmCartTed.GREY, 0),
        gate = CbmCartTed.ramp(CbmCartTed.GREEN), hazard = CbmCartTed.ramp(CbmCartTed.RED, 6), calm = CbmCartTed.ramp(CbmCartTed.GREY, 5),
        warn = CbmCartTed.c(CbmCartTed.RED, 5), tape = CbmCartTed.c(CbmCartTed.RED, 2), cursor = CbmCartTed.c(CbmCartTed.YELLOW, 6), lit = CbmCartTed.WHITE,
        off = CbmCartTed.c(CbmCartTed.PURPLE, 5),
        case = 0xFF3B3B40.toInt(), caseShade = 0xFF29292D.toInt(), caseText = 0xFFC9C7BD.toInt(), caseWarn = 0xFFFF8E80.toInt(),
        key = 0xFFB9B7AD.toInt(), keyShade = 0xFF7D7B73.toInt(),
        plots = arrayOf(
            tedPlot(CbmCartTed.RED, CbmCartTed.ramp(CbmCartTed.RED, 6)), tedPlot(CbmCartTed.GREEN, null), tedPlot(CbmCartTed.CYAN, null), tedPlot(CbmCartTed.LIGHT_BLUE, null),
        ),
    )

    fun of(chip: CbmChip): CbmCartLook = if (chip == CbmChip.VIC) VIC else TED

    /** The case strip across the top of a display, [w] wide: the plastic, and its shaded lower edge. */
    fun band(p: Px, look: CbmCartLook, x: Int, y: Int, w: Int) {
        p.rect(x, y, w, BAND, look.case)
        p.rect(x, y + BAND - 1, w, 1, look.caseShade)
    }

    /** The video standard as a plate on the case, [word] in the paper's colour on the lettering's; returns its width. */
    fun plate(p: Px, look: CbmCartLook, x: Int, y: Int, word: String): Int {
        val w = p.textWidth(word) + 6
        p.rect(x, y + 2, w, BAND - 5, look.caseText)
        p.text(word, x + 3, y + 3, look.case)
        return w
    }

    /** Four keys at the right end of the strip, ending at [right]: the function keys both machines have there. Returns their width. */
    fun keys(p: Px, look: CbmCartLook, right: Int, y: Int): Int {
        for (i in 0..3) {
            val kx = right - (4 - i) * 10 + 1
            p.rect(kx, y + 3, 9, 7, look.keyShade)
            p.rect(kx, y + 3, 9, 6, look.key)
        }
        return 40
    }
}
