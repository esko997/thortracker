package org.thortracker.ui.cart

import org.thortracker.ui.LayerChords

/**
 * The Cartridge look's chord overlay: shown over the view while a layer of modifiers (Select, L2, R2, L3, or L2+R2)
 * has been held a moment with nothing pressed, it lists every chord of exactly that layer for the view as the
 * footer would, a key cap in the face button's colour and what it does, in columns when one is not enough. The
 * footer has room for three or four of them. Its window is the popup's, with the held layer on the title plate.
 *
 * Everything it measures and every string it draws is worked out when the chords or the canvas change, so a
 * settled frame builds nothing. [draw]'s `open` is the opening step: the window opens from its middle in
 * [OPEN_STEPS] steps in the Full tier, as a popup does; Basic draws it whole at once.
 */
internal class CartChordOverlay {
    private var laid: LayerChords? = null
    private var laidW = -1
    private var laidBottom = -1

    /** The window, as the last layout placed it; tests read where it is. */
    var x = 0; private set
    var y = 0; private set
    var w = 0; private set
    var h = 0; private set

    /** How many chords are shown (all of them unless the canvas is too small for any layout), in how many columns. */
    var shown = 0; private set
    var columns = 1; private set
    var rows = 0; private set

    private var capW = 0
    private var columnW = 0
    private var title = ""
    private var plateW = 0
    private var texts = emptyArray<String>()
    private var buttons = emptyArray<String>()

    fun draw(p: Px, bottom: Int, chords: LayerChords, open: Int = OPEN_STEPS) {
        if (chords !== laid || p.w != laidW || bottom != laidBottom) layout(p, bottom, chords)
        if (open < OPEN_STEPS) {
            val part = (h * open / OPEN_STEPS).coerceAtLeast(6)
            p.frame(x, y + (h - part) / 2, w, part)
            return
        }
        p.frame(x, y, w, h)
        p.frame(x + PLATE_INSET, y - PLATE_RISE, plateW, PLATE_H, Cart.NIGHT, Cart.FOG)
        p.text(title, x + PLATE_INSET + PLATE_PAD, y - PLATE_RISE + 4, Cart.BONE)
        val top = y + BODY_Y
        for (i in 0 until shown) {
            val cx = x + PAD_X + (i / rows) * (columnW + GAP)
            val cy = top + (i % rows) * ROW
            val keys = buttons[i]
            // Caps right-aligned in their own column, so what they do starts on one line.
            p.cap(cx + capW - p.capWidth(keys), cy, keys, p.capColour(keys))
            p.text(texts[i], cx + capW + CAP_GAP, cy + 1, Cart.BONE)
        }
        chords.note?.let { p.text(it, x + PAD_X, top + rows * ROW + NOTE_GAP, Cart.FOG) }
    }

    private fun layout(p: Px, bottom: Int, chords: LayerChords) {
        laid = chords; laidW = p.w; laidBottom = bottom
        val n = chords.count
        buttons = Array(n) { CartCaps.of(chords.buttons[it]) }
        val caps = Array(n) { CartCaps.of(chords.texts[it]) }
        capW = 0
        var textW = 0
        for (i in 0 until n) { capW = maxOf(capW, p.capWidth(buttons[i])); textW = maxOf(textW, p.textWidth(caps[i])) }
        val entryW = capW + CAP_GAP + textW
        val noteH = if (chords.note != null) NOTE_GAP + ROW else 0
        val roomW = maxOf(40, p.w - 2 * MARGIN - 2 * PAD_X)
        val roomH = bottom - 2 * MARGIN - PLATE_RISE - BODY_Y - noteH - BOTTOM_PAD
        val fitRows = maxOf(1, roomH / ROW)
        val fitColumns = maxOf(1, (roomW + GAP) / (minOf(entryW, roomW) + GAP))
        columns = maxOf(1, (n + fitRows - 1) / fitRows)
        // A long list reads better in two short columns than one tall one, where there is the room.
        if (columns == 1 && n > LONG && 2 * entryW + GAP <= roomW) columns = 2
        columns = minOf(columns, fitColumns)
        rows = maxOf(1, minOf(fitRows, (n + columns - 1) / columns))
        shown = minOf(n, rows * columns)
        columnW = minOf(entryW, (roomW - (columns - 1) * GAP) / columns)
        texts = Array(n) { p.fit(caps[it], columnW - capW - CAP_GAP) }
        title = CartCaps.of(chords.title)
        val noteW = chords.note?.let { p.textWidth(it) } ?: 0
        plateW = 2 * PLATE_PAD + p.textWidth(title)
        w = maxOf(columns * columnW + (columns - 1) * GAP + 2 * PAD_X, plateW + 2 * PLATE_INSET, noteW + 2 * PAD_X)
            .coerceAtMost(p.w - 2 * MARGIN)
        if (plateW > w - 2 * PLATE_INSET) { title = p.fit(title, w - 2 * PLATE_INSET - 2 * PLATE_PAD); plateW = 2 * PLATE_PAD + p.textWidth(title) }
        h = BODY_Y + rows * ROW + noteH + BOTTOM_PAD
        x = (p.w - w) / 2
        y = maxOf(PLATE_RISE, (bottom - h - PLATE_RISE) / 2 + PLATE_RISE)
    }

    companion object {
        const val OPEN_STEPS = 3

        /** How long the window takes to open in the Full tier: a few frames, under a third of a second. */
        const val OPEN_MS = 90

        private const val MARGIN = 6
        private const val PLATE_H = 15
        private const val PLATE_RISE = 7
        private const val PLATE_INSET = 6
        private const val PLATE_PAD = 6
        private const val BODY_Y = 12
        private const val BOTTOM_PAD = 5
        private const val PAD_X = 9
        private const val ROW = 12
        private const val GAP = 12
        private const val CAP_GAP = 4
        private const val NOTE_GAP = 3

        /** A layer with more chords than this is set in two columns when they fit. */
        private const val LONG = 5
    }
}
