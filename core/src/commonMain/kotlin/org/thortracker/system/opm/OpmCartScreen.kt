package org.thortracker.system.opm

import org.thortracker.system.fm.FmCartPalette

/**
 * The YM2151's own display in the Cartridge look, in the colours of its home machine. The chip lived in the Sharp
 * X68000 and in the arcade boards of the mid 1980s, and the X68000's console, the text screen its music drivers and
 * voice editors were drawn on, writes in four colours as its system sets it up: black, cyan, yellow and white. The
 * display uses those four as the Game Boy's screen uses its four greens, each with one meaning:
 *
 * - [BLACK] is the glass;
 * - [CYAN] is every modulator: an operator that is not heard itself but colours another;
 * - [YELLOW] is every carrier: an operator you hear;
 * - [WHITE] is lettering, and the signal on its way out.
 *
 * So the colours are roles, not operator numbers: changing the algorithm recolours the operators whose role
 * changes, in the diagram, on the envelope tiles and down the columns of the register grid at once. The darker
 * shades (rules, quiet lettering, the fill under a curve) are the same four at lower brightness.
 */
internal object OpmCartScreen {
    const val BLACK = 0xFF07080F.toInt()
    const val CYAN = 0xFF3FD0E6.toInt()
    const val YELLOW = 0xFFF4E04A.toInt()
    const val WHITE = 0xFFF2F4F4.toInt()

    /** Rules and unlit parts: cyan at a quarter brightness. */
    const val DIM = 0xFF17404B.toInt()

    /** Lettering to ignore: white at half brightness. */
    const val QUIET = 0xFF7C7E82.toInt()

    val PALETTE = FmCartPalette(
        glass = BLACK, dim = DIM, quiet = QUIET, text = WHITE,
        modulators = intArrayOf(CYAN, CYAN, CYAN, CYAN),
        carriers = intArrayOf(YELLOW, YELLOW, YELLOW, YELLOW),
    )
}
