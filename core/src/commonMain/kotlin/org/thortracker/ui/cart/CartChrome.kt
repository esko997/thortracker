package org.thortracker.ui.cart

import org.thortracker.editor.Hint
import org.thortracker.editor.Selection
import org.thortracker.editor.ViewKind
import org.thortracker.model.Song
import org.thortracker.ui.PaneView
import org.thortracker.ui.Painter
import org.thortracker.ui.Rect
import org.thortracker.ui.Surface

/**
 * A view drawn in the Cartridge look. It draws on the pane's whole-pixel canvas above the footer, and receives
 * touches in canvas pixels. A view kind without one falls back to its original painter in Cartridge colours.
 */
internal abstract class CartPainter(v: PaneView) : Painter(v) {
    protected val px: Px get() = v.px

    /** Draws the view in canvas rows 0 until [bottom]; the pane draws the footer below. */
    abstract fun draw(p: Px, bottom: Int)

    open fun down(x: Int, y: Int): Boolean = false
    open fun move(x: Int, y: Int) {}
    open fun up(x: Int, y: Int) {}

    /**
     * Where the touch being delivered is in the pane's own physical pixels. A canvas pixel is several of those, so a
     * relative drag that must reach every value (a fader, a dial) measures its travel here and not in canvas pixels.
     */
    protected var touchX = 0f
        private set
    protected var touchY = 0f
        private set

    final override fun draw(c: Surface, area: Rect) = draw(px, px.h - Cart.FOOTER)
    final override fun down(x: Float, y: Float): Boolean { touchX = x; touchY = y; return down(px.lx(x), px.ly(y)) }
    final override fun move(x: Float, y: Float) { touchX = x; touchY = y; move(px.lx(x), px.ly(y)) }
    final override fun up(x: Float, y: Float) { touchX = x; touchY = y; up(px.lx(x), px.ly(y)) }
    override fun edited(before: Song, selection: Selection) {}
}

/** The shared views that have a Cartridge painter. Chip views supply theirs through [org.thortracker.system.SystemView.cartPainter]. */
internal object CartPainters {
    fun forKind(kind: ViewKind, v: PaneView): Painter? = when (kind) {
        ViewKind.PATTERN -> CartPatternPainter(v)
        ViewKind.KEYBOARD -> CartKeyboardPainter(v)
        ViewKind.HELP -> CartHelpPainter(v)
        ViewKind.SONG -> CartSongPainter(v)
        ViewKind.SKETCH -> CartSketchPainter(v)
        else -> null
    }
}

/** The parts of a pane that are the same whatever view it shows: the footer and the focus frame. */
internal object CartChrome {
    /**
     * The footer: on the left the buttons that apply now, on the right what just happened. [lead] comes first, so it
     * is the one hint that never gives way to the others: how to take the controller on a pane that does not have
     * it, and how to reach the Views menu (L2+R2) on the one that does. [messageAge] runs 0..1 over a new message's
     * first moments, during which Full blinks it; 1 is settled.
     */
    fun footer(p: Px, hints: List<Hint>, lead: Hint?, message: String?, messageAge: Float, battery: PaneView.Battery?) {
        val y = p.h - Cart.FOOTER
        p.frame(0, y, p.w, Cart.FOOTER)
        var right = p.w - 5
        if (battery != null) right = battery(p, battery, right, y) - 5
        val reserve = if (message != null) minOf(p.textWidth(message) + 6, p.w / 2) else 0
        var x = 5
        if (lead != null) x = hint(p, lead, x, y, right - reserve)
        // A hint that does not fit is skipped, not the end of the row: some views list a whole help sentence as
        // one hint, which belongs on the view's description line and would otherwise hide the hints after it.
        // By index: iterating the list would make an iterator every frame.
        for (i in hints.indices) x = hint(p, hints[i], x, y, right - reserve)
        if (message != null) {
            val room = right - x - 4
            if (message !== fittedFrom || room != fittedRoom || p.wide != fittedWide) {
                fittedFrom = message; fittedRoom = room; fittedWide = p.wide; fitted = p.fit(message, room)
            }
            val text = fitted
            val blink = p.full && messageAge < 1f && (messageAge * 6).toInt() % 2 == 0
            p.textRight(text, right, y + 3, if (blink) Cart.WHITE else Cart.GOLD)
        }
    }

    /** Draws one hint if it fits before [limit]; returns the x after it, or [x] unchanged when it did not fit. */
    private fun hint(p: Px, h: Hint, x: Int, y: Int, limit: Int): Int {
        val keys = caps(h.keys)
        val label = caps(h.text)
        val width = p.capWidth(keys) + 3 + p.textWidth(label) + 7
        if (x + width > limit) return x
        p.cap(x, y + 2, keys, p.capColour(keys))
        p.text(label, x + p.capWidth(keys) + 3, y + 3, Cart.BONE)
        return x + width
    }

    // The message as it last fitted the footer, made again only when the message or its room changes.
    private var fittedFrom: String? = null
    private var fittedRoom = -1
    private var fittedWide = 1
    private var fitted = ""

    // The battery's percentage, made again only when the level changes.
    private var batteryLevel = Int.MIN_VALUE
    private var batteryText = ""

    /** Hints are rebuilt every frame but say the same few things, so their capitals are made once. */
    private val capitals = HashMap<String, String>()

    private fun caps(s: String): String {
        capitals[s]?.let { return it }
        if (capitals.size >= 256) capitals.clear()
        // In the font's own capitals: a letter whose capital the font lacks (µ, ß) stays as it is.
        return CartCaps.of(s).also { capitals[s] = it }
    }

    /** A battery and its percentage ending at [right]; returns where the rest of the footer must end. */
    private fun battery(p: Px, b: PaneView.Battery, right: Int, y: Int): Int {
        val color = when {
            b.charging -> Cart.lane(1)
            b.level <= 15 -> Cart.ERROR
            else -> Cart.FOG
        }
        if (b.level != batteryLevel) { batteryLevel = b.level; batteryText = "${b.level}%" }
        val text = batteryText
        p.textRight(text, right, y + 3, color)
        val x = right - p.textWidth(text) - 15
        p.rect(x, y + 4, 11, 6, color)
        p.rect(x + 1, y + 5, 9, 4, Cart.DUSK)
        p.rect(x + 11, y + 6, 1, 2, color)
        p.rect(x + 2, y + 6, 7 * b.level.coerceIn(0, 100) / 100, 2, color)
        return x
    }

    /** The pane that has the controller wears a gold line around the canvas; [arrive] (1 falling to 0) doubles it briefly. */
    fun focus(p: Px, arrive: Float) {
        outline(p, 0, Cart.GOLD)
        if (p.full && arrive > 0.4f) outline(p, 1, Cart.WHITE)
    }

    private fun outline(p: Px, inset: Int, color: Int) {
        val w = p.w - 2 * inset
        val h = p.h - 2 * inset
        p.rect(inset, inset, w, 1, color)
        p.rect(inset, inset + h - 1, w, 1, color)
        p.rect(inset, inset, 1, h, color)
        p.rect(inset + w - 1, inset, 1, h, color)
    }
}
