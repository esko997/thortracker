package org.thortracker.system.studio

import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartSound

/**
 * Where the parts of the Cartridge Track strip sit, in canvas pixels. Top to bottom on both faces: the header, the
 * desk, a bar naming the focused control with its exact slider, and the description box every Sound screen has.
 *
 * The strip's desk is a pedalboard over a mixer. Along the top stand five tiles, left to right in signal order: the
 * source and the four insert sockets. The patch cable runs under them, turns down the right edge and passes the
 * faders (gain, pan, the two sends) on its way out; the automation row closes the block. A pedal's desk is its face:
 * the way back and its switch, its display, a knob for each control, and its options.
 *
 * Designed on the Brick's 341 by 256, where everything fits with nothing to spare. Extra width goes to the tiles
 * (longer names, and each control named beside its value once both fit) and to the faders' travel. Extra height
 * goes, in this order, to taller fader rows, to taller pedal displays in the tiles, to more lines of each pedal's
 * controls in its tile (two at the least, all five at the most), and then to the displays and the fader rows once
 * more; rows of [BIG_ROW] or more get the larger fader. On a pedal's face it goes to larger knobs and then to the
 * display.
 */
internal class StudioCartStripLayout {
    var width = 0
        private set

    /** The focus bar's top row, and the first row under the desk. */
    var barTop = 0
        private set
    var deskEnd = 0
        private set

    // ---- the strip -------------------------------------------------------------------------------------------

    /** The five tiles: left edge of the first, width and height of each, and the rows of a pedal's small display. */
    var tileLeft = 0
        private set
    var tileWidth = 0
        private set
    var tileHeight = 0
        private set
    var picture = PICTURE
        private set

    /** Lines of text under a tile's name. */
    var lines = LINES
        private set

    /** The cable: the row it runs along under the tiles and the column it runs down. Both are two pixels thick. */
    var cableY = 0
        private set
    var cableX = 0
        private set

    /** The fader rows, the automation row under them, and where the rows end on the right. */
    var faderTop = 0
        private set
    var faderHeight = FADER_ROW
        private set
    var writeTop = 0
        private set
    var rowRight = 0
        private set

    // ---- a pedal's face --------------------------------------------------------------------------------------

    var plotTop = 0
        private set
    var plotHeight = 0
        private set
    var knobTop = 0
        private set
    var knobHeight = 0
        private set
    var knobRadius = KNOB
        private set
    var knobLeft = 0
        private set
    var knobWidth = 0
        private set
    var optionsTop = 0
        private set

    /** Lays both faces out in a canvas [w] wide whose footer starts at [bottom]; [knobs] is the open pedal's control count. */
    fun arrange(w: Int, bottom: Int, knobs: Int) {
        width = w
        barTop = bottom - CartSound.DESCRIPTION_HEIGHT - 3 - 2 - BAR
        deskEnd = barTop - 3
        val rows = deskEnd - TOP

        tileWidth = (w - 2 * EDGE - 4 * TILE_GAP) / TILES
        tileLeft = EDGE + (w - 2 * EDGE - TILES * tileWidth - 4 * TILE_GAP) / 2
        var spare = (rows - (tileHeightFor(PICTURE, LINES) + CABLE + 4 * FADER_ROW + 2 + WRITE_ROW)).coerceAtLeast(0)
        faderHeight = FADER_ROW + minOf(FADER_GROW, spare / 8)
        spare -= 4 * (faderHeight - FADER_ROW)
        picture = PICTURE + minOf(PICTURE_GROW, spare)
        spare -= picture - PICTURE
        lines = LINES + minOf(StudioCartStripArt.VALUES - LINES, spare / LINE)
        spare -= (lines - LINES) * LINE
        // What is still left makes the displays taller again, and then the fader rows.
        val more = minOf(PICTURE_GROW, spare * 2 / 3)
        picture += more
        spare -= more
        faderHeight += minOf(FADER_GROW, spare / 4)
        tileHeight = tileHeightFor(picture, lines)
        cableY = TOP + tileHeight + 3
        cableX = w - EDGE - 5
        faderTop = TOP + tileHeight + CABLE
        writeTop = faderTop + 4 * faderHeight + 2
        rowRight = cableX - 6

        val count = knobs.coerceIn(1, StudioCartStripArt.VALUES)
        knobWidth = minOf((w - 2 * EDGE) / count, KNOB_WIDEST)
        knobLeft = EDGE + (w - 2 * EDGE - count * knobWidth) / 2
        plotTop = TOP + BUTTON + 2
        val fixed = BUTTON + 2 + 3 + 3 + BUTTON
        knobRadius = KNOB + ((rows - fixed - knobHeightFor(KNOB) - PLOT) / 14).coerceIn(0, KNOB_GROW)
        knobHeight = knobHeightFor(knobRadius)
        plotHeight = rows - fixed - knobHeight
        knobTop = plotTop + plotHeight + 3
        optionsTop = knobTop + knobHeight + 3
    }

    fun tileX(i: Int): Int = tileLeft + i * (tileWidth + TILE_GAP)

    /** The column the cable's joint sits on under tile [i]. */
    fun tileNode(i: Int): Int = tileX(i) + tileWidth / 2 - 1

    fun faderRow(i: Int): Int = faderTop + i * faderHeight

    /** A fader row's slider: it starts after the pointer and the longest label, and leaves room for the value. */
    val sliderWidth: Int get() = rowRight - 35 - SLIDER

    /** Roomy rows get the larger fader. */
    val bigFaders: Boolean get() = faderHeight >= BIG_ROW

    fun knobX(i: Int): Int = knobLeft + i * knobWidth

    companion object {
        const val EDGE = 8
        const val TOP = Cart.HEADER + 3

        /** The bar naming the focused control. */
        const val BAR = 18

        const val TILES = 5
        const val TILE_GAP = 3
        const val PICTURE = 10
        const val PICTURE_GROW = 30
        const val LINES = 2
        const val LINE = 9

        /** Rows from the bottom of the tiles to the first fader row: the plugs, the cable with its joints, and a gap. */
        const val CABLE = 8
        const val FADER_ROW = 20
        const val FADER_GROW = 8
        const val BIG_ROW = 26
        const val WRITE_ROW = 16
        const val SLIDER = EDGE + 84

        /** A button with the cursor's room around it. */
        const val BUTTON = 17
        const val KNOB = 9
        const val KNOB_GROW = 5
        const val KNOB_WIDEST = 120

        /** The least a pedal's display is given before its knobs grow. */
        const val PLOT = 72

        /** A tile: frame, number row, display, name and [lines] lines. */
        fun tileHeightFor(picture: Int, lines: Int): Int = 27 + picture + LINE * lines

        /** A knob cell: label, the ring of ticks, the value. */
        fun knobHeightFor(radius: Int): Int = 2 * radius + 34
    }
}
