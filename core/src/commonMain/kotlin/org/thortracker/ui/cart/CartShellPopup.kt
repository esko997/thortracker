package org.thortracker.ui.cart

import org.thortracker.ui.PopupSpec
import org.thortracker.ui.Popups
import org.thortracker.ui.Surface

/**
 * The Cartridge popup ([CartPopup], the Deck's and Brick's) for Android's popup layer, which keeps real views for
 * everything a popup holds: buttons a screen reader can name and press, a system text field for typing, a scrolling
 * list a finger can fling. The layer draws this over its whole size in its own surface, and lays its views out
 * exactly where this draws their rows, from the places below (physical pixels inside the layer). The rows' views are
 * then never drawn; they are there to be touched and read.
 *
 * The body's scroll is this popup's, in canvas rows: the paging and the move to the cursor work it out as on the
 * Deck, and the layer's own scrolling (a finger, a screen reader) hands it back with [scroll].
 */
class CartPopupHost {
    private val popup = CartPopup().also {
        it.ownsSurface = true
        it.systemKeyboard = true
    }
    private val layout get() = popup.layout

    /** The popup itself, for tests that set its clock or read its layout. */
    internal val inner: CartPopup get() = popup

    /**
     * The least height of a row and of the text field in physical pixels, where a finger chooses them (the touch
     * chrome is showing): the original's 46 dp. 0 keeps the Deck's compact rows.
     */
    var touchRow: Int
        get() = popup.touchRow
        set(value) { popup.touchRow = value }

    /** Called once for each frame in which something is still moving; the layer asks for a frame. */
    var requestFrame: (() -> Unit)?
        get() = popup.requestFrame
        set(value) { popup.requestFrame = value }

    val visible: Boolean get() = popup.visible

    fun show(spec: PopupSpec, hasParent: Boolean, popups: Popups) = popup.show(spec, hasParent, popups)
    fun hide() = popup.hide()
    fun select(entry: Int) = popup.select(entry)
    fun page(direction: Int) = popup.page(direction)
    fun chosen(entry: Int) = popup.chosen(entry)

    /** The text field has the system keyboard: the hints say so and the caret shows. */
    fun focusField() = popup.focusField()
    fun stopTyping() = popup.stopTyping()

    /** Takes over a popup the original look was showing when the Cartridge look was chosen. */
    fun adopt(spec: PopupSpec, hasParent: Boolean, popups: Popups, cursor: Int, typing: Boolean) =
        popup.adopt(spec, hasParent, popups, cursor, typing)

    /** Where the system text field has its selection: [start] and [end] (the caret), as Android reports them. */
    fun caret(start: Int, end: Int) = popup.caret(start, end)

    /**
     * Lays the popup out over the layer's [width] by [height] without drawing; returns true when anything a view is
     * laid out from moved since the last call, so the layer must lay its views out again.
     */
    fun prepare(surface: Surface, width: Int, height: Int, basic: Boolean): Boolean {
        if (!popup.prepare(surface, width, height, basic)) return false
        val p = popup.canvas ?: return false
        val l = layout
        var sig = p.k
        sig = sig * 31 + l.x; sig = sig * 31 + l.y; sig = sig * 31 + l.w; sig = sig * 31 + l.h
        sig = sig * 31 + l.bodyH; sig = sig * 31 + l.contentH; sig = sig * 31 + l.messageH; sig = sig * 31 + l.count
        sig = sig * 31 + l.rowHeight
        sig = sig * 31 + p.px(0).toInt(); sig = sig * 31 + p.py(0).toInt()
        if (sig == signature) return false
        signature = sig
        return true
    }

    private var signature = 0

    fun draw(surface: Surface, width: Int, height: Int, basic: Boolean) = popup.draw(surface, width.toFloat(), height.toFloat(), basic)

    /** The entry under physical ([x], [y]): -1 for none inside the window, -2 outside it. */
    fun hit(x: Float, y: Float): Int = popup.hit(x, y)

    /** How far the body has scrolled, in canvas rows. */
    var scroll: Int
        get() = popup.scrolled
        set(value) = popup.scrollTo(value)

    /** The canvas scale the popup is drawn at. */
    val scale: Int get() = popup.canvas?.k ?: 1

    private fun px(x: Int): Int = popup.canvas?.px(x)?.toInt() ?: 0
    private fun py(y: Int): Int = popup.canvas?.py(y)?.toInt() ?: 0

    /** The window, its title plate included: left, top, right and bottom into [out]. */
    fun window(out: IntArray) {
        val l = layout
        out[0] = px(l.x); out[1] = py(l.plateY); out[2] = px(l.x + l.w); out[3] = py(l.y + l.h)
    }

    /** From the window's top (the plate's) to the body, the body's height, and the hint strip's height. */
    val titleHeight: Int get() = (layout.bodyTop - layout.plateY) * scale
    val bodyHeight: Int get() = layout.bodyH * scale
    val hintsHeight: Int get() = (layout.y + layout.h - layout.hintsTop) * scale

    /** The message's height in the body (0 without one), each entry's (the text field first), and the space after. */
    val messageHeight: Int get() = layout.messageH * scale
    fun entryHeight(entry: Int): Int = if (entry in 0 until layout.count) layout.height(entry) * scale else 0
    val endHeight: Int get() = CartPopupLayout.CONTENT_PAD * scale

    /**
     * The text field's slot inside its row: left, top, right and bottom insets into [out]. In a finger-sized row the
     * field takes the row's whole height, so all of it can be tapped; the slot is drawn centred in it.
     */
    fun fieldInsets(out: IntArray) {
        val k = scale
        out[0] = CartPopup.FIELD_X * k
        out[2] = CartPopupLayout.RIGHT * k
        if (layout.count > 0 && layout.kind(0) == CartPopupLayout.FIELD && layout.height(0) > CartPopupLayout.FIELD_H) {
            out[1] = 0
            out[3] = 0
            return
        }
        out[1] = 3 * k
        out[3] = (CartPopupLayout.FIELD_H - 3 - CartPopup.FIELD_BOX) * k
    }
}
