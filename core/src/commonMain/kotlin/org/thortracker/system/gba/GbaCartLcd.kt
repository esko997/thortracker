package org.thortracker.system.gba

import kotlin.math.abs
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.Px

/**
 * The Game Boy Advance's own display in the Cartridge look: the handheld seen from the front. An indigo shell with
 * the L and R shoulder buttons on its top corners, the dark lens round the screen with its power lamp, and the
 * wide screen itself, always 3 by 2 like the machine's 240 by 160, as large as the shell leaves room for.
 *
 * Everything on the screen is one of the console's 32,768 colours: five bits for each of red, green and blue ([c]
 * names one by its three levels, [snap] brings any colour to the nearest and [inGamut] is how the tests check a
 * frame). The unlit original showed them washed out, so games drew in strong, saturated colours on dark grounds to
 * make up for it; the screen here does the same. The plastic round the screen is not a display and keeps its own
 * colours.
 *
 * Where the Game Boy's screen (four greens, [org.thortracker.system.gb.GbCartLcd]) shows a sound as the shape the
 * APU makes, this one shows a recording: the console has no sound shapes of its own for these lanes, only bytes
 * that a mixer reads and two eight-bit converters play.
 */
internal object GbaCartLcd {
    /** The eight-bit value of a five-bit level, as the console's video output expands it. */
    private fun level(v: Int): Int = (v shl 3) or (v shr 2)

    /** The colour with [r], [g] and [b] at levels 0..31. */
    fun c(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (level(r) shl 16) or (level(g) shl 8) or level(b)

    private fun nearest(v: Int): Int {
        var best = 0
        for (i in 1..31) if (abs(level(i) - v) < abs(level(best) - v)) best = i
        return level(best)
    }

    /** The console colour nearest to [argb]. */
    fun snap(argb: Int): Int = (argb and (0xFF shl 24)) or (nearest(argb shr 16 and 0xFF) shl 16) or (nearest(argb shr 8 and 0xFF) shl 8) or nearest(argb and 0xFF)

    /** Whether [argb] is one of the 32,768. */
    fun inGamut(argb: Int): Boolean = snap(argb) == argb

    // ---- the screen ---------------------------------------------------------------------------------------------

    /** The ground of the screen, a rule across it, a faint grid, lettering to ignore and lettering to read. */
    val GROUND = c(2, 2, 7)
    val RULE = c(6, 7, 14)
    val GRID = c(4, 4, 11)
    val QUIET = c(14, 15, 24)
    val TEXT = c(30, 30, 31)
    val WHITE = c(31, 31, 31)

    /** The recording: a body from the centre out and a bright edge on the values themselves. */
    val WAVE = c(0, 13, 21)
    val WAVE_CAP = c(6, 30, 31)

    /** The loop: its two edges and the frames between them. */
    val LOOP = c(31, 7, 22)
    val LOOP_FILL = c(6, 2, 11)

    /** Under the lens: a frame the mixer lands on, one it steps over, and the mixer's own clock. */
    val READ = c(31, 27, 4)
    val SKIP = c(9, 9, 17)
    val CLOCK = c(31, 14, 2)

    /** A caution (a sample other sounds share), a fault (a pitch Maxmod cannot play) and a sustain point. */
    val CAUTION = c(31, 20, 4)
    val ALERT = c(31, 8, 6)
    val SUSTAIN = c(6, 28, 10)

    /** An envelope's line and its points while it is on. */
    val ENVELOPE = c(31, 20, 4)
    val POINT = c(31, 29, 18)

    /** The cursor on the screen: the app's gold, as near as the console shows it. */
    val GOLD = c(31, 24, 7)

    /** One colour per sample on the key map, in the order of the song's sample library (the sixteen repeat). */
    val HUES = intArrayOf(
        c(31, 6, 6), c(31, 16, 0), c(31, 28, 0), c(16, 31, 0), c(0, 27, 6), c(0, 31, 22), c(0, 22, 31), c(8, 12, 31),
        c(17, 8, 31), c(28, 6, 31), c(31, 6, 20), c(31, 18, 20), c(20, 31, 22), c(31, 24, 14), c(18, 22, 31), c(25, 25, 25),
    )

    /** The same hues on a sharp's key: darker, so the octave reads like a keyboard. */
    val HUES_SHARP = IntArray(HUES.size) { snap(Cart.mix(HUES[it], GROUND, 0.35f)) }

    // ---- the plastic --------------------------------------------------------------------------------------------

    /** The indigo shell: its face, the light along its top edge and the shadow along its bottom. */
    const val SHELL = 0xFF5B47AB.toInt()
    const val SHELL_LIGHT = 0xFF7765C8.toInt()
    const val SHELL_DARK = 0xFF3E2F82.toInt()

    /** The grey shoulder buttons and the shadow under them. */
    const val SHOULDER = 0xFFA29DC4.toInt()
    const val SHOULDER_DARK = 0xFF6F6899.toInt()

    /** The silver lettering printed on the shell, and its quieter labels. */
    const val LETTER = 0xFFD4D8E8.toInt()
    const val LETTER_QUIET = 0xFFA79CDD.toInt()

    /** The dark lens round the screen, its rim and the power lamp. */
    const val LENS = 0xFF23202F.toInt()
    const val LENS_RIM = 0xFF3B3753.toInt()
    const val LAMP = 0xFF5CF06A.toInt()

    /** Rows the shoulder buttons take at the top corners of the shell. */
    const val SHOULDER_ROWS = 10

    /** Width of the lens round the screen, its rim included. */
    const val LENS_WIDTH = 5

    /** The shell inside the Cartridge frame at [x], [y], [w] by [h]: face, top light, bottom shadow. Returns nothing; the face starts at x + 2. */
    fun shell(p: Px, x: Int, y: Int, w: Int, h: Int) {
        p.frame(x, y, w, h, SHELL, Cart.FOG)
        p.rect(x + 2, y + 2, w - 4, 1, SHELL_LIGHT)
        p.rect(x + 2, y + h - 3, w - 4, 1, SHELL_DARK)
    }

    /** A shoulder button [sw] wide at the top-left ([right] false) or top-right corner of the face at [x]..[x]+[w]. */
    fun shoulder(p: Px, x: Int, y: Int, w: Int, sw: Int, right: Boolean) {
        val bx = if (right) x + w - sw else x
        p.rect(bx, y, sw, SHOULDER_ROWS - 1, SHOULDER)
        p.rect(bx, y + SHOULDER_ROWS - 1, sw, 1, SHOULDER_DARK)
        // The inner end of the button slopes down into the shell, one step.
        p.rect(if (right) bx - 1 else bx + sw, y + 2, 1, SHOULDER_ROWS - 3, SHOULDER_DARK)
        val letter = if (right) "R" else "L"
        p.text(letter, if (right) bx + sw - 9 else bx + 4, y + 1, SHOULDER_DARK)
    }

    /** The lens round a screen at [x], [y] of [w] by [h] (the screen's own rectangle), with its lamp, and the screen's ground. */
    fun lens(p: Px, x: Int, y: Int, w: Int, h: Int) {
        val b = LENS_WIDTH
        p.rect(x - b, y - b, w + 2 * b, h + 2 * b, LENS_RIM)
        p.rect(x - b + 1, y - b + 1, w + 2 * b - 2, h + 2 * b - 2, LENS)
        p.rect(x - b + 2, y + 4, 2, 2, LAMP)
        p.rect(x, y, w, h, GROUND)
    }

    /**
     * The largest 3:2 screen that fits [w] by [h]: returns its width, the height being two thirds of it. Below 48
     * wide there is no screen.
     */
    fun screenWidth(w: Int, h: Int): Int {
        var sw = minOf(w, h * 3 / 2)
        sw -= sw % 3
        return if (sw < 48) 0 else sw
    }
}
