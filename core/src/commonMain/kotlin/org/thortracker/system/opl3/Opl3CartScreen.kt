package org.thortracker.system.opl3

import org.thortracker.system.fm.FmCartPalette
import org.thortracker.ui.cart.Px

/**
 * The OPL3's own display in the Cartridge look, in the colours of its home machine: a DOS PC with a Sound Blaster 16
 * and a VGA card. The setup screens, drivers and trackers that played the chip drew a text-mode screen, black, with
 * double-line box drawing round each window and its title set into the top line between ╡ and ╞, in the sixteen
 * CGA/EGA text colours; anything drawn inside a window (a waveform, an envelope) came from the VGA's mode 13h, whose
 * 256 colours are picked from an 18-bit palette. So every colour here is one of the sixteen, and the shades the FM kit
 * mixes in between (fills, glows) are brought onto the VGA's 18-bit grid ([vga]), as the Mega Drive's are onto its 512.
 *
 * The chip is best known for its organ-like additive tones, so the display is an organ's console: its operators are
 * drawbars, brass for a modulator and ivory for a carrier, the two colours a drawbar organ's stops are coloured in:
 *
 * - [BLACK] is the screen;
 * - [CYAN] is the box drawing and lettering to ignore, as in a DOS setup screen;
 * - [YELLOW] is lettering to read and the signal on its way out;
 * - [LIGHT_GREY] labels and the organ's ivory keys;
 * - [BROWN], CGA's own brown, is every modulator: a brass stop, not heard itself but colouring another;
 * - [WHITE] is every carrier: an ivory stop, heard;
 * - [DARK_GREY] rules, unlit parts and stops pushed in;
 * - [LIGHT_RED] the pitch a drum note drops from; [LIGHT_GREEN] the notes a chord shape adds ([GREEN] the ones a
 *   new shape would).
 */
internal object Opl3CartScreen {
    const val BLACK = 0xFF000000.toInt()
    const val GREEN = 0xFF00AA00.toInt()
    const val CYAN = 0xFF00AAAA.toInt()
    const val BROWN = 0xFFAA5500.toInt()
    const val LIGHT_GREY = 0xFFAAAAAA.toInt()
    const val DARK_GREY = 0xFF555555.toInt()
    const val LIGHT_GREEN = 0xFF55FF55.toInt()
    const val LIGHT_RED = 0xFFFF5555.toInt()
    const val YELLOW = 0xFFFFFF55.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()

    /** [c] on the VGA DAC's grid: six bits a channel, as mode 13h's 256 colours are chosen. */
    fun vga(c: Int): Int {
        fun ch(shift: Int): Int {
            val six = (((c ushr shift) and 0xFF) * 63 + 127) / 255
            return (six shl 2) or (six ushr 4)
        }
        return (c and 0xFF000000.toInt()) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    val PALETTE = FmCartPalette(
        glass = BLACK, dim = DARK_GREY, quiet = CYAN, text = YELLOW,
        modulators = intArrayOf(BROWN, BROWN, BROWN, BROWN),
        carriers = intArrayOf(WHITE, WHITE, WHITE, WHITE),
        snap = ::vga,
    )

    /** Rows above, columns beside and rows under a [window]'s content: the double line and a cell's margin. */
    const val TOP = 9
    const val SIDE = 6
    const val BOTTOM = 8

    /**
     * A text-mode window filling the box [x], [y], [w], [h]: black, with a double line round it in [frame]. Its
     * content goes from [SIDE] in and [TOP] down to [BOTTOM] from the foot. The top line runs through the middle of
     * the first text row, where [title] puts its words; the bottom one through the last (a title 7 rows from the foot).
     */
    fun window(p: Px, x: Int, y: Int, w: Int, h: Int, frame: Int = CYAN) {
        p.rect(x, y, w, h, BLACK)
        if (w < 10 || h < 12) return
        outline(p, x + 1, y + 2, w - 2, h - 4, frame)
        outline(p, x + 3, y + 4, w - 6, h - 8, frame)
    }

    private fun outline(p: Px, x: Int, y: Int, w: Int, h: Int, c: Int) {
        p.rect(x, y, w, 1, c)
        p.rect(x, y + h - 1, w, 1, c)
        p.rect(x, y + 1, 1, h - 2, c)
        p.rect(x + w - 1, y + 1, 1, h - 2, c)
    }

    /**
     * [text] set into a window's top line at [x], [y] being the window's top: the line is cut for it, and a bar on
     * either side stands for ╡ and ╞. Returns the width taken, bars included.
     */
    fun title(p: Px, text: String, x: Int, y: Int, color: Int, frame: Int = CYAN): Int {
        if (text.isEmpty()) return 0
        val tw = p.textWidth(text)
        p.rect(x, y + 1, 5 + tw + 5, 5, BLACK)
        p.rect(x + 1, y + 1, 1, 5, frame)
        p.rect(x + 5 + tw + 3, y + 1, 1, 5, frame)
        p.text(text, x + 4, y, color)
        return 5 + tw + 5
    }

    /** [title] ending at [right]. */
    fun titleRight(p: Px, text: String, right: Int, y: Int, color: Int, frame: Int = CYAN): Int {
        if (text.isEmpty()) return 0
        return title(p, text, right - (p.textWidth(text) + 10), y, color, frame)
    }

    /** ░ over the box: one pixel in four of [color], as the light shade of the text-mode character set. */
    fun shade(p: Px, x: Int, y: Int, w: Int, h: Int, color: Int) {
        for (r in 0 until h) {
            var c = if (r % 2 == 0) 0 else 2
            while (c < w) { p.rect(x + c, y + r, 1, 1, color); c += 4 }
        }
    }
}
