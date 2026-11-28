package org.thortracker.ui.cart

/**
 * The pull tab that reveals the toolbar, in the Cartridge look: a small tab hanging from the top edge of the screen
 * over the pane's header, with a grip on it. Pressed, it comes down a row and lights up, as if being pulled. The
 * whole widget is its touch target, as in the original; the tab is drawn at its top centre.
 */
class CartHandleArt : CartArt(null) {
    /** The tab is being pressed. */
    var pressed = false

    override fun layout() {
        places.add(0, 0, 0, w, h)
    }

    override fun paint(p: Px) {
        val x = (w - TAB_W) / 2
        val down = if (pressed) 1 else 0
        p.rect(x, 0, TAB_W, TAB_H - 1 + down, Cart.INK)
        p.rect(x + 1, 0, TAB_W - 2, TAB_H + down, Cart.INK)
        p.rect(x + 1, 0, TAB_W - 2, TAB_H - 1 + down, if (pressed) Cart.FOG else Cart.SLATE)
        val grip = if (pressed) Cart.BONE else Cart.FOG
        p.rect(x + 6, 1 + down, TAB_W - 12, 1, grip)
        p.rect(x + 6, 3 + down, TAB_W - 12, 1, grip)
    }

    companion object {
        const val TAB_W = 20
        const val TAB_H = 6
    }
}

/**
 * A strip of controller key badges in the Cartridge look: the footer's caps with what each does, on a dark band
 * under an ink rule, centred on the strip's height. A badge that does not fit is left out, as the original does.
 */
class CartKeyStripArt : CartArt(null) {
    private var from: List<Pair<String, String>>? = null
    private var keys = emptyArray<String>()
    private var texts = emptyArray<String>()

    /** The hints, as (buttons, meaning) pairs; a list equal to the last one costs nothing. */
    fun set(hints: List<Pair<String, String>>) {
        if (hints == from) return
        from = hints
        keys = Array(hints.size) { CartCaps.of(hints[it].first) }
        texts = Array(hints.size) { CartCaps.of(hints[it].second) }
    }

    override fun layout() {}

    override fun paint(p: Px) {
        p.rect(0, 0, w, h, Cart.BAND)
        p.rect(0, 0, w, 1, Cart.INK)
        CartShell.hints(p, keys, texts, keys.size, 6, 1 + (h - 1 - 9) / 2, w - 6)
    }
}
