package org.thortracker.ui.cart

import org.thortracker.editor.EditorSession

/**
 * The colours of one machine's wave display. A Wave screen's chrome is the Cartridge look's own; what is inside the
 * display's frame is drawn only in these, the colours of the machine the chip came from.
 *
 * [paper] is the display's background and [cell] an empty cell of the drawing grid, with [line] between cells.
 * [fill] is the body of a sample's bar and [ink] its top, the lettering that matters and the pen; [dim] is quiet
 * lettering and [rule] the graticule and the pen's rails at rest. [bands], when a machine has the colours for it,
 * paints a bar's body by height in equal bands from the floor up, like a level meter. [warn] is for the one thing a
 * display has to caution about. [edge] is the frame's one-pixel edge.
 */
internal class CartWaveLook(
    val paper: Int, val cell: Int, val line: Int, val fill: Int, val ink: Int, val dim: Int, val rule: Int,
    val label: Int = ink, val warn: Int = ink, val edge: Int = Cart.FOG, val bands: IntArray? = null,
    /** The colour of a leading zero under a column: quieter than [dim] where the machine has a shade for it. */
    val faint: Int = dim,
)

/**
 * The shape of one kind of wave table: how many levels a sample has, and how the display divides its height.
 *
 * The plot is always [SAMPLES] columns. Its height is cut into [units] equal rows of whole pixels: one for each level
 * of a 4-bit or 5-bit table, so those are drawn as the cells they are; a finer table gets as many pixel rows as the
 * canvas has, a whole number of them for every [units]th of its range. A [bipolar] table's samples are signed and
 * its bars stand on level 0.
 *
 * [valueRows] is how many rows of digits stand under each column (1: one hex digit; 2: two digits, one above the
 * other, in [decimal] or as the byte the chip holds). [axisLevels] are the levels named beside the plot, and
 * [levelText] the name of every level from [low] up, for the axis, the pen and the read-out.
 */
internal class CartWaveTable(
    val low: Int, val high: Int, val units: Int, val bipolar: Boolean,
    val valueRows: Int, val decimal: Boolean, val axisLevels: IntArray, private val levelText: Array<String>,
    axisCharacters: Int = 0,
) {
    val levels = high - low + 1

    /**
     * Columns left of the plot for the level axis: its widest name, a pixel before and three after. A chip whose
     * pages are tables of two kinds asks for the wider one's axis on both, so the plot stays put between pages.
     */
    val axis: Int = maxOf(axisCharacters, levelText.maxOf { it.length }) * CartFont.ADVANCE + 3

    fun text(level: Int): String = levelText[(level - low).coerceIn(0, levels - 1)]

    companion object {
        const val SAMPLES = 32

        /** One-character strings for the digits under the columns: drawn every frame, so never built there. */
        val DIGIT = Array(16) { EditorSession.hex1(it) }

        private fun signed(v: Int) = if (v > 0) "+$v" else v.toString()

        /** Sixteen levels, 0 to F: the Game Boy's wave RAM and the WonderSwan's. */
        val BITS4 = CartWaveTable(0, 15, 16, false, 1, false, intArrayOf(15, 11, 7, 3, 0), Array(16) { EditorSession.hex1(it) })

        /** Thirty-two levels, 00 to 1F: the PC Engine's. */
        val BITS5 = CartWaveTable(0, 31, 32, false, 2, false, intArrayOf(31, 23, 15, 7, 0), Array(32) { EditorSession.hex2(it) })

        /** Sixty-four levels, counted in decimal as the Virtual Boy's editor does; its axis is as wide as [SIGNED8]'s. */
        val BITS6 = CartWaveTable(0, 63, 32, false, 2, true, intArrayOf(63, 48, 32, 16, 0), Array(64) { it.toString() }, axisCharacters = 4)

        /** A signed byte, -128 to +127, standing on 0: the SCC's waves and the Virtual Boy's modulation table. */
        val SIGNED8 = CartWaveTable(-128, 127, 32, true, 2, false, intArrayOf(127, 64, 0, -64, -128), Array(256) { signed(it - 128) })
    }
}
