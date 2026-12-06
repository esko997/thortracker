package org.thortracker.ui.cart

import org.thortracker.ui.Motion

/**
 * The touch top bar of the primary screen, in the Cartridge look: a header strip over the pane with the Menu key
 * (three bars and its name), the view key (the view's name and a ▾, lit like a header chip that is on, since it names
 * where you are), the song's title, and the transport key at the right: ▶ PLAY, or ■ STOP in gold while the song
 * plays, dimmed until the engine is ready. Keys sink a row while pressed and show white for a moment when chosen.
 */
class CartTopBarArt(motion: Motion? = null) : CartArt(motion) {
    private var keyRows = 0
    private var least = 0
    private val view = CapsCache()
    private val song = CapsCache()
    private var viewText = ""
    private var titleText = ""
    private val keyX = IntArray(3)
    private val keyW = IntArray(3)
    private var keyY = 0
    private var keyH = 0
    private val down = BooleanArray(3)
    private val flashes = LongArray(3) { Motion.OFF }

    /** The song is playing: the transport key says STOP, in gold. */
    var playing = false

    /** The engine is ready: until then the transport key is dimmed and cannot be pressed. */
    var ready = true

    /** The keys' height in canvas rows (the original's 34 dp, covered), and their least width (its 52 dp). */
    fun keys(rows: Int, leastWidth: Int) {
        if (rows == keyRows && leastWidth == least) return
        keyRows = rows; least = leastWidth
        relayout()
    }

    /** What the bar says: the view's name (without the original's " ▾") and the song's title. */
    fun text(view: CharSequence, title: CharSequence) {
        var changed = this.view.take(view)
        if (song.take(title)) changed = true
        if (changed) relayout()
    }

    /** Key [i] ([MENU], [VIEW] or [TRANSPORT]) is being pressed. */
    fun pressed(i: Int, value: Boolean) { down[i] = value }

    /** Key [i] was chosen: it shows white for a moment in Full. */
    fun chosen(i: Int) { flashes[i] = flash() }

    override fun layout() {
        keyH = keyRows.coerceIn(13, maxOf(13, h - 6))
        keyY = (h - keyH) / 2
        keyW[MENU] = maxOf(least, ICON_PAD + MENU_ICON + 4 + CartFont.width(MENU_LABEL) + PAD)
        keyW[TRANSPORT] = maxOf(least, PAD + 5 + 4 + CartFont.width(PLAY) + PAD)
        keyX[MENU] = EDGE
        keyX[TRANSPORT] = w - EDGE - keyW[TRANSPORT]
        keyX[VIEW] = keyX[MENU] + keyW[MENU] + GAP
        val viewRoom = maxOf(0, keyX[TRANSPORT] - GAP - keyX[VIEW] - 2 * PAD - 4 - 5)
        viewText = fit(view.text, minOf(viewRoom, CartFont.width(view.text)))
        keyW[VIEW] = maxOf(least, PAD + CartFont.width(viewText) + 4 + 5 + PAD)
        val titleX = keyX[VIEW] + keyW[VIEW] + TITLE_GAP
        val room = keyX[TRANSPORT] - TITLE_GAP - titleX
        titleText = if (room > 0) fit(song.text.ifEmpty { NO_TITLE }, room) else ""
        for (i in 0 until 3) places.add(i, keyX[i], keyY, keyW[i], keyH)
        places.add(TITLE, titleX, (h - 8) / 2, maxOf(0, room), 8, target = false)
    }

    private fun fit(s: String, room: Int): String {
        val chars = (room + 1) / CartFont.ADVANCE
        return if (s.length <= chars) s else if (chars < 2) "" else s.substring(0, chars - 1).trimEnd() + "…"
    }

    override fun paint(p: Px) {
        p.frame(0, 0, w, h)
        // Menu: three bars and the word.
        var white = flashing(flashes[MENU])
        var ty = CartShell.key(p, keyX[MENU], keyY, keyW[MENU], keyH, face(white, down[MENU], Cart.DEEP), down[MENU] && !white)
        var ink = if (white) Cart.INK else Cart.BONE
        val ix = keyX[MENU] + ICON_PAD
        p.rect(ix, ty, MENU_ICON, 1, ink); p.rect(ix, ty + 3, MENU_ICON, 1, ink); p.rect(ix, ty + 6, MENU_ICON, 1, ink)
        p.text(MENU_LABEL, ix + MENU_ICON + 4, ty, ink)

        // The view: lit, because it says where you are.
        white = flashing(flashes[VIEW])
        ty = CartShell.key(p, keyX[VIEW], keyY, keyW[VIEW], keyH, face(white, down[VIEW], Cart.SLATE), down[VIEW] && !white)
        val viewLight = Cart.light && !down[VIEW]
        ink = if (white) Cart.INK else if (viewLight) Cart.ON_ACCENT else Cart.BONE
        p.text(viewText, keyX[VIEW] + PAD, ty, ink)
        p.text("▾", keyX[VIEW] + keyW[VIEW] - PAD - 5, ty, if (white) Cart.INK else if (viewLight) Cart.ON_ACCENT else if (down[VIEW]) Cart.BONE else Cart.FOG)

        p.text(titleText, keyX[VIEW] + keyW[VIEW] + TITLE_GAP, (h - 8) / 2, Cart.FOG)

        // Transport: ▶ PLAY, or ■ STOP in gold while playing; dimmed until the engine is ready.
        white = ready && flashing(flashes[TRANSPORT])
        val pressedNow = ready && down[TRANSPORT] && !white
        ty = CartShell.key(p, keyX[TRANSPORT], keyY, keyW[TRANSPORT], keyH,
            if (!ready) Cart.BAND else face(white, down[TRANSPORT], Cart.DEEP), pressedNow)
        ink = when {
            !ready -> Cart.SLATE
            white -> Cart.INK
            playing -> Cart.GOLD
            else -> Cart.BONE
        }
        val label = if (playing) STOP else PLAY
        val lx = keyX[TRANSPORT] + (keyW[TRANSPORT] - (5 + 4 + CartFont.width(label))) / 2
        p.text(if (playing) "■" else "▶", lx, ty, ink)
        p.text(label, lx + 9, ty, ink)
    }

    private fun face(white: Boolean, down: Boolean, rest: Int) = when {
        white -> Cart.WHITE
        down -> if (rest == Cart.SLATE) Cart.DEEP else Cart.SLATE
        else -> rest
    }

    companion object {
        /**
         * The bar's height in canvas rows at scale [k]: the rows covering the original's bar and rule ([barPx]), or
         * more when its keys ([keyPx]) need it, so a key is never shorter than the original's.
         */
        fun rows(barPx: Int, keyPx: Int, k: Int): Int = maxOf(CartShell.cover(barPx, k), CartShell.cover(keyPx, k) + 6)

        /**
         * The bar's height in physical pixels when the scale it will be drawn at is not known yet, only that it is at
         * most [kMax] (the window's): [rows] whole rows at any scale up to [kMax], wherever its grid starts. The touch
         * shell sizes its bar this way because the scale is the tracker's, and the tracker's size depends on the bar.
         */
        fun height(barPx: Int, keyPx: Int, kMax: Int): Int {
            var most = barPx
            for (k in 1..maxOf(1, kMax)) most = maxOf(most, rows(barPx, keyPx, k) * k + k - 1)
            return most
        }

        const val MENU = 0
        const val VIEW = 1
        const val TRANSPORT = 2
        const val TITLE = 3

        const val EDGE = 5
        const val GAP = 4
        const val PAD = 6
        const val ICON_PAD = 6
        const val MENU_ICON = 7
        const val TITLE_GAP = 8
        const val MENU_LABEL = "MENU"
        const val PLAY = "PLAY"
        const val STOP = "STOP"
        const val NO_TITLE = "THOR TRACKER"
    }
}

/**
 * The navigation drawer of the touch shell, in the Cartridge look: the screen behind darkened as behind a popup, and
 * a tall window against the left edge with its title on a plate, and one row for each place to go. The first row
 * closes the drawer. A row being pressed, or holding a keyboard's focus, wears the gold pointer. The rows scroll
 * under the title when they do not fit, and a track at the right shows where they are.
 *
 * The host keeps its real buttons in a scrolling list where the rows are drawn, so a finger and a screen reader
 * scroll it as before; it tells this how far it has scrolled, in whole canvas rows.
 */
class CartDrawerArt(motion: Motion? = null) : CartArt(motion) {
    private var cardColumns = 0
    private var rowRows = 13
    private var whole = emptyArray<String>()
    private var labels = emptyArray<String>()
    private var fittedTo = -1

    /** The card's width in canvas columns and its body's top. */
    var cardW = 0
        private set
    var bodyTop = BODY_TOP
        private set
    var bodyH = 0
        private set

    /** How far the rows have scrolled, in canvas rows. */
    var scroll = 0
        set(value) { if (field != value) { field = value; relayout() } }

    /** The row being pressed, and the row with a keyboard's focus; -1 for none. */
    var pressed = -1
    var focused = -1

    val contentH: Int get() = labels.size * rowRows
    val scrollMax: Int get() = maxOf(0, contentH - bodyH)

    /** The card's width (the original's 300 dp, covered) and a row's height (its 46 dp), in canvas pixels. */
    fun size(cardColumns: Int, rowRows: Int) {
        val r = maxOf(13, rowRows)
        if (cardColumns == this.cardColumns && r == this.rowRows) return
        this.cardColumns = cardColumns; this.rowRows = r
        relayout()
    }

    /** The rows, from "Close navigation" on, as the drawer was opened with them. */
    fun rows(labels: List<CharSequence>) {
        whole = Array(labels.size) { CartCaps.of(labels[it].toString()) }
        this.labels = whole.copyOf()
        fittedTo = -1
        relayout()
    }

    /** A row's height in canvas rows. */
    val rowHeight: Int get() = rowRows

    override fun layout() {
        cardW = minOf(cardColumns, w).coerceAtLeast(0)
        bodyH = maxOf(0, h - BOTTOM - bodyTop)
        // Labels are cut to the card once for each width, not each time the rows scroll.
        if (fittedTo != cardW) {
            fittedTo = cardW
            val room = cardW - LABEL_X - RIGHT
            for (i in whole.indices) labels[i] = fit(whole[i], room - if (i == 0) BACK else 0)
        }
        places.add(CARD, 0, 0, cardW, h, target = false)
        places.add(TITLE, 0, 0, cardW, bodyTop, target = false)
        places.add(BODY, 0, bodyTop, cardW, bodyH, target = false)
        for (i in labels.indices) {
            val top = bodyTop + i * rowRows - scroll
            if (top + rowRows <= bodyTop || top >= bodyTop + bodyH) continue
            // A row half under the title or the bottom edge can be touched only where it shows.
            val from = maxOf(top, bodyTop)
            val to = minOf(top + rowRows, bodyTop + bodyH)
            places.add(i, 2, from, cardW - 4, to - from)
        }
    }

    private fun fit(s: String, room: Int): String {
        val chars = (room + 1) / CartFont.ADVANCE
        return if (s.length <= chars) s else if (chars < 2) "" else s.substring(0, chars - 1).trimEnd() + "…"
    }

    override fun paint(p: Px) {
        p.rect(0, 0, w, h, CartShell.SCRIM)
        if (cardW < 8) return
        p.frame(0, 0, cardW, h)
        val bottom = bodyTop + bodyH
        for (i in labels.indices) {
            val top = bodyTop + i * rowRows - scroll
            if (top + rowRows <= bodyTop || top >= bottom) continue
            val on = i == pressed || i == focused
            val sink = if (i == pressed) 1 else 0
            if (on) p.rect(2, top, cardW - 4, rowRows - 1, Cart.DEEP)
            val ty = top + (rowRows - 1 - CartFont.HEIGHT) / 2 + sink
            if (on) p.text("►", 6, ty, Cart.GOLD)
            var x = LABEL_X
            if (i == 0) {
                p.text("◀", x, ty, if (on) Cart.GOLD else Cart.FOG)
                x += BACK
            }
            p.text(labels[i], x, ty, if (on) Cart.GOLD else Cart.BONE)
            if (i < labels.size - 1) p.rect(8, top + rowRows - 1, cardW - 16, 1, Cart.DEEP)
        }
        // What scrolled past the body's edges goes under the frame and the title again.
        p.rect(2, 0, cardW - 4, 1, Cart.INK)
        p.rect(2, 1, cardW - 4, 1, Cart.SLATE)
        p.rect(2, 2, cardW - 4, bodyTop - 2, Cart.DUSK)
        p.rect(2, bottom, cardW - 4, h - 2 - bottom, Cart.DUSK)
        p.rect(2, h - 2, cardW - 4, 1, Cart.DEEP)
        p.rect(2, h - 1, cardW - 4, 1, Cart.INK)
        val plateW = 2 * 6 + CartFont.width(TITLE_TEXT)
        p.frame(PLATE_X, PLATE_Y, plateW, 15, Cart.NIGHT, Cart.FOG)
        p.text(TITLE_TEXT, PLATE_X + 6, PLATE_Y + 4, Cart.BONE)
        p.rect(PLATE_X + plateW + 4, PLATE_Y + 7, cardW - PLATE_X - plateW - 4 - RIGHT, 1, Cart.DEEP)
        if (scrollMax > 0) {
            val track = bodyH - 4
            val thumb = maxOf(6, track * bodyH / maxOf(1, contentH))
            p.rect(cardW - 8, bodyTop + 2, 3, track, Cart.NIGHT)
            p.rect(cardW - 8, bodyTop + 2 + (track - thumb) * scroll.coerceIn(0, scrollMax) / scrollMax, 3, thumb, Cart.FOG)
        }
    }

    companion object {
        const val CARD = 1000
        const val TITLE = 1001
        const val BODY = 1002

        const val TITLE_TEXT = "NAVIGATION"
        const val PLATE_X = 6
        const val PLATE_Y = 5
        const val BODY_TOP = 25
        const val BOTTOM = 3
        const val LABEL_X = 14
        const val RIGHT = 12
        const val BACK = 9
    }
}
