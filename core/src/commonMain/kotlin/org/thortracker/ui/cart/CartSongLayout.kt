package org.thortracker.ui.cart

/**
 * Where the parts of the Cartridge Song view sit, in canvas pixels, top to bottom: the header strip, one line per
 * song setting, the order list under its heading bar, and the box of order commands and plain words.
 *
 * It is designed on the Brick's 341 by 256 and keeps one arrangement on every canvas. Extra width goes to the
 * pattern strips first (1 to 4 pixels per pattern row, as long as a pattern's name keeps [NAME_CHARS] letters) and
 * then to the names and to the words beside the settings; extra height goes to more orders.
 *
 * Two things give way so that a long song keeps its rows. The setting lines are [SETTING] tall unless that hides an
 * order that would otherwise show; then they are a line of text tall. The order rows are [ROOMY] tall, so each of
 * four channels gets a band two pixels high in its strip; when the song has more orders than fit that way (up to
 * [ROOMY_ROWS], under a chip with many settings on a short canvas), they are a line of text tall instead.
 */
internal class CartSongLayout {
    var width = 0
        private set

    /** Song setting lines, the height of one, and the x their values start at. */
    var settings = 0
        private set
    var line = SETTING
        private set
    var valueX = 0
        private set

    /** The order list: its heading bar, its first row, the height of a row and how many fit. */
    var headTop = 0
        private set
    var listTop = 0
        private set
    var listBottom = 0
        private set
    var pitch = ROOMY
        private set
    var rows = 1
        private set

    /** The strip column: pixels per pattern row, and its left edge. */
    var stripScale = 1
        private set
    var stripLeft = 0
        private set

    /** The right end of a row's name, and where the loop mark sits before the strip. */
    var nameRight = 0
        private set
    var loopX = 0
        private set

    /** The command box. */
    var boxTop = 0
        private set

    /**
     * Lays the view out in a canvas [w] wide whose footer starts at [bottom], for [settings] lines whose longest
     * label has [labelChars] letters and a song of [orders] orders.
     */
    fun arrange(w: Int, bottom: Int, settings: Int, labelChars: Int, orders: Int) {
        width = w
        this.settings = settings
        valueX = LABEL_X + (labelChars + 2) * CartFont.ADVANCE
        boxTop = bottom - BOX - BOX_MARGIN
        listBottom = boxTop - 2
        // The taller setting lines are used only where they cost the song nothing: no order it would otherwise show.
        val tight = listBottom - listTopFor(settings, LINE)
        val loose = listBottom - listTopFor(settings, SETTING)
        val pitchTight = pitchFor(tight, orders)
        line = if (pitchFor(loose, orders) == pitchTight && minOf(loose / pitchTight, orders) == minOf(tight / pitchTight, orders)) SETTING else LINE
        listTop = listTopFor(settings, line)
        headTop = listTop - HEAD - 1
        val room = listBottom - listTop
        pitch = pitchFor(room, orders)
        rows = maxOf(1, room / pitch)

        val stripRight = w - EDGE - SCROLL
        var scale = MAX_SCALE
        while (scale > 1 && nameRoom(stripRight - CartStrip.ROWS * scale) < NAME_CHARS * CartFont.ADVANCE - 1) scale--
        stripScale = scale
        stripLeft = stripRight - CartStrip.ROWS * scale
        loopX = stripLeft - STRIP_GAP - CartStrip.LOOP_WIDTH
        nameRight = loopX - 4
    }

    private fun nameRoom(stripLeft: Int) = stripLeft - STRIP_GAP - CartStrip.LOOP_WIDTH - 4 - NAME_X

    private fun pitchFor(room: Int, orders: Int) = if (room / ROOMY >= minOf(orders, ROOMY_ROWS)) ROOMY else LINE

    private fun listTopFor(settings: Int, line: Int) = SETTINGS_TOP + settings * line + 2 + HEAD + 1

    fun settingTop(i: Int): Int = SETTINGS_TOP + i * line

    fun rowTop(i: Int): Int = listTop + i * pitch

    /** The list row under canvas row [y], counted from the first one shown; may be past the last. */
    fun rowAt(y: Int): Int = (y - listTop) / pitch

    /** Top of a row's text, and of its strip, in a row starting at [top]. */
    fun textTop(top: Int): Int = top + (pitch - CartFont.HEIGHT) / 2
    val stripHeight: Int get() = pitch - 2

    companion object {
        const val HEADER = Cart.HEADER
        const val EDGE = 6

        /** A line of text: the 7-pixel letters and two pixels of leading. A setting line has a pixel more when it can. */
        const val LINE = 9
        const val SETTING = 10
        const val SETTINGS_TOP = HEADER + 3
        const val POINTER_X = EDGE
        const val LABEL_X = 14

        /** The heading bar over the order list. */
        const val HEAD = 11
        const val ROOMY = 13
        const val ROOMY_ROWS = 8

        /** Order number, pattern number and name columns. */
        const val ORDER_X = EDGE
        const val PATTERN_X = 30
        const val NAME_X = 54
        const val NAME_CHARS = 19
        const val STRIP_GAP = 3
        const val MAX_SCALE = 4

        /** The lane the scroll thumb runs in, at the right edge. */
        const val SCROLL = 4

        /** The command box: inset like the Sound screens' description box, and three pixels above the footer. */
        const val BOX = 34
        const val BOX_X = 8
        const val BOX_MARGIN = 3
        const val BOX_PAD = 6
    }
}
