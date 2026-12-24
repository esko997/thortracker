package org.thortracker.ui.cart

import kotlin.time.TimeSource
import org.thortracker.editor.PaneZoom
import org.thortracker.input.Keymap
import org.thortracker.ui.PopupSpec
import org.thortracker.ui.Popups
import org.thortracker.ui.Surface

/** Milliseconds from a steady clock. A plain interface, so reading it every frame never boxes the number. */
internal fun interface CartClock {
    fun millis(): Long
}

/**
 * The Cartridge look's popup: every menu and dialog of a frontend without native widgets, as the window of an old
 * role-playing game. [org.thortracker.ui.DrawnPopup] hands it every call while the Cartridge look is chosen, and it
 * shows exactly what that class shows: title, message (which can be long, and scrolls), text field with its typed
 * text, rows with their values, headings, and the key hints.
 *
 * The screen behind is darkened evenly and stays readable as a place, not as text. On it sits a framed window whose
 * title stands on a plate half above its top edge. A gold pointer marks the row you are on and turns white for a
 * moment when A chooses it. A value sits in a dark box at the right, all boxes one width, so values read as a
 * column. The field is a dark slot with the cursor's corner brackets and a caret where the next letter goes. A body
 * taller than the canvas scrolls: a track at the right shows where you are, and the hint strip says "▼ MORE" while
 * there is more below. A popup that has a parent wears "◀" at the start of its plate and stands on the corner of
 * the window underneath, which shows above and to the left.
 *
 * A menu of chords ([org.thortracker.ui.PopupShortcuts], the Views menu) is where the chords are learned, so it shows
 * them as the footer does: each row's chord as a key cap in the face button's colour, in a column named on the
 * heading row, the other display's chord in a second column, and a gold note on the row of the view showing now.
 *
 * **Its own canvas.** A popup covers the window, not a pane, so it lays a [Px] over the whole window with the scale
 * a pane of that size gets ([Px.begin]). Popups do not follow a pane's zoom, like the original's. It always draws
 * rectangles and never hands over an image: a surface that takes the canvas as one image ([Surface.blitsPixels])
 * keeps a single image for a frame, which the pane underneath has already used, so a second one would replace the
 * pane's picture. Rectangles drawn after the pane's image land on top of it on every surface.
 *
 * **Its own clock.** The class that owns it has no [org.thortracker.ui.Motion] and no way to ask its host for a
 * frame, so the popup times its two short effects itself from a steady clock, and only moves at all when it can
 * tell it will be drawn again: either the host has been drawing it frame after frame (the Deck and Brick call
 * `draw` every frame, open or not), or the host has set [requestFrame]
 * ([org.thortracker.ui.DrawnPopup.requestFrame]). On a host that draws only on demand and sets nothing, the Full
 * tier shows the same still pixels as Basic and can never be left half open.
 */
internal class CartPopup {
    private var spec: PopupSpec? = null

    /** What is on screen: [spec], or the popup a choice has just closed while its row flashes. */
    private var shown: PopupSpec? = null
    private var lingering = false
    private var owner: Popups? = null
    private var keymap = Keymap.DEFAULT
    private var hasParent = false
    private var cursor = 0
    private var editing = false
    private var scroll = 0
    private var paging = 0
    private var reveal = REVEAL_NONE

    /** The layout of the popup on screen; tests read where things are from it. */
    val layout = CartPopupLayout()
    private val hits = HitMap()

    /** The popup the last frame drew whole, which is the one a touch can land on. */
    private var laid: PopupSpec? = null
    private var px: Px? = null
    private var pxOver: Surface? = null

    /** The canvas scale step. Popups do not follow a pane's zoom; this is here for looking at larger canvases. */
    var zoom = PaneZoom.NORMAL

    var clock: CartClock = Steady

    /** Set by a host that draws only when asked: called once for each frame in which something is still moving. */
    var requestFrame: (() -> Unit)? = null

    /**
     * Set by a host whose popup has a surface of its own (Android's popup layer): the canvas is then handed over as
     * one image, like a pane's, instead of as rectangles drawn over what is there.
     */
    var ownsSurface = false

    /**
     * Set by a host whose text field is typed into with the system's keyboard (Android): A on the field brings that
     * keyboard back rather than ending the typing, and while typing the left and right buttons move the caret.
     */
    var systemKeyboard = false

    /**
     * Set by a host where a finger chooses rows (Android while its touch chrome shows): the least height of a row and
     * of the text field in physical pixels, laid out as the whole canvas rows that cover it. 0 keeps the compact rows.
     */
    var touchRow = 0

    // Where the host's text field has its caret and selection; -1 when it does not say (the caret is at the end).
    private var caretStart = -1
    private var caretEnd = -1

    // Whether the host is drawing frame after frame: the last call to draw, and how many came close together.
    private var lastDraw = NEVER
    private var streak = 0
    private var wasFull = false

    private var opening = false
    private var openedAt = NEVER
    private var chosenAt = NEVER
    private var changedAt = NEVER
    private var changed = BooleanArray(0)

    // The field's text as it fits its slot, and the count beside it, remade when a letter is typed.
    private var fieldValue: String? = null
    private var fieldRoom = -1
    private var fieldText = ""
    private var fieldCount = ""
    private var fieldFull = false
    private var fieldCaret = -1
    private var fieldFirst = 0
    private var fieldLead = 0

    // Where a popup was scrolled to when a choice covered it, so Back returns to the same view.
    private val leftSpecs = arrayOfNulls<PopupSpec>(REMEMBERED)
    private val leftScrolls = IntArray(REMEMBERED)
    private var leftNext = 0

    val visible: Boolean get() = spec != null
    val fieldFocused: Boolean get() = editing && spec?.text != null

    /** What the last frame drew, for tests: the first and one past the last message line, and the scroll. */
    var firstLine = 0; private set
    var lastLine = 0; private set
    val scrolled: Int get() = scroll

    fun show(spec: PopupSpec, hasParent: Boolean, popups: Popups) {
        val was = this.spec
        if (spec !== was) {
            editing = false
            paging = 0
            if (was != null) leave(was)
            if (was != null && was.title == spec.title && was.items.size == spec.items.size && (was.text == null) == (spec.text == null)) {
                // The same popup with new content (a rebound control, a progress count): it stays where it is,
                // and a value that changed shows it.
                reveal = REVEAL_NONE
                mark(was, spec)
            } else {
                changedAt = NEVER
                val left = recall(spec)
                scroll = maxOf(0, left)
                // Long source and attribution messages open at their beginning, not at the action below them.
                reveal = if (left < 0 && spec.message.isNullOrEmpty()) REVEAL_CENTRE else REVEAL_NONE
            }
            if (was == null) opening = true
        }
        this.spec = spec
        shown = spec
        lingering = false
        this.hasParent = hasParent
        owner = popups
        cursor = spec.selected
    }

    fun hide() {
        val was = spec
        spec = null; owner = null; editing = false; paging = 0
        opening = false; openedAt = NEVER; changedAt = NEVER
        leftSpecs.fill(null)
        // A row that was just chosen flashes before its window goes, if there will be frames to end the flash in.
        val now = clock.millis()
        if (was != null && wasFull && chosenAt != NEVER && now - chosenAt < FLASH_MS && live(now)) lingering = true else release()
    }

    private fun release() {
        shown = null
        lingering = false
        layout.forget()
        hits.clear()
        laid = null
        fieldValue = null; fieldText = ""; fieldCount = ""
    }

    fun select(entry: Int) {
        cursor = entry
        editing = editing && entry == 0
        reveal = REVEAL_NEAREST
    }

    fun page(direction: Int) {
        paging += direction
        reveal = REVEAL_NONE
    }

    fun focusField() { editing = spec?.text != null }

    fun stopTyping() { editing = false }

    /** [entry] of the popup on screen was chosen with A or a tap, just before its action runs. */
    fun chosen(entry: Int) {
        if (spec == null) return
        cursor = entry
        val now = clock.millis()
        chosenAt = if (wasFull && live(now)) now else NEVER
    }

    /** Takes over a popup the original look was showing when the Cartridge look was chosen. */
    fun adopt(spec: PopupSpec, hasParent: Boolean, popups: Popups, cursor: Int, editing: Boolean) {
        show(spec, hasParent, popups)
        opening = false
        this.cursor = cursor
        this.editing = editing && spec.text != null
        reveal = REVEAL_NEAREST
    }

    private fun live(now: Long) = requestFrame != null || (streak >= LIVE_FRAMES && now - lastDraw in 0..LIVE_GAP_MS)

    private fun leave(was: PopupSpec) {
        leftSpecs[leftNext] = was
        leftScrolls[leftNext] = scroll
        leftNext = (leftNext + 1) % REMEMBERED
    }

    private fun recall(spec: PopupSpec): Int {
        for (i in 0 until REMEMBERED) if (leftSpecs[i] === spec) return leftScrolls[i]
        return -1
    }

    private fun mark(was: PopupSpec, spec: PopupSpec) {
        if (changed.size < spec.items.size) changed = BooleanArray(spec.items.size)
        var any = false
        for (i in spec.items.indices) {
            changed[i] = was.items[i].value != spec.items[i].value
            any = any || changed[i]
        }
        val now = clock.millis()
        changedAt = if (any && wasFull && live(now)) now else NEVER
    }

    /**
     * Draws the popup over [width] by [height] physical pixels of [c], on top of what is there. Called every frame
     * by a host that draws every frame, whether or not a popup is open. [basic] is the tier without motion.
     */
    fun draw(c: Surface, width: Float, height: Float, basic: Boolean) {
        val now = clock.millis()
        streak = if (lastDraw != NEVER && now - lastDraw in 0..LIVE_GAP_MS) minOf(streak + 1, LIVE_FRAMES) else 0
        lastDraw = now
        val steady = streak >= LIVE_FRAMES
        val full = !basic && (steady || requestFrame != null)
        wasFull = full
        val s = shown ?: return
        val flashing = full && chosenAt != NEVER && now - chosenAt < FLASH_MS
        if (lingering && !flashing) { release(); return }
        val p = canvas(c)
        p.begin(width.toInt(), height.toInt(), zoom, full, now, blinking = steady, compactHeight = true)
        c.fillRect(0f, 0f, width, height, SCRIM)

        val l = layout
        settle(p, s)

        // The window opens from its middle in a few steps, empty until it is whole.
        if (opening) {
            opening = false
            openedAt = if (full) now else NEVER
        }
        var moving = flashing
        if (full && openedAt != NEVER) {
            val step = ((now - openedAt) * OPEN_STEPS / OPEN_MS).toInt()
            if (step in 0 until OPEN_STEPS - 1) {
                val part = (l.h * (step + 1) / OPEN_STEPS).coerceAtLeast(6)
                p.frame(l.x, l.y + (l.h - part) / 2, l.w, part)
                laid = null
                p.end()
                requestFrame?.invoke()
                return
            }
            openedAt = NEVER
        }
        val valueFlash = full && changedAt != NEVER && now - changedAt < VALUE_FLASH_MS
        if (valueFlash) moving = true else changedAt = NEVER

        window(p, s, l, flashing, valueFlash)
        laid = spec
        p.end()
        if (moving) requestFrame?.invoke()
    }

    /** Lays the popup on screen out on [p], with the paging and the move to the cursor that are waiting. */
    private fun settle(p: Px, s: PopupSpec) {
        val l = layout
        owner?.let { keymap = it.keys }
        val row = if (touchRow > 0) CartShell.cover(touchRow, p.k) else CartPopupLayout.ROW
        if (l.update(p, s, hasParent, keymap, cursor, editing && s.text != null, systemKeyboard, row)) fieldValue = null
        while (paging != 0) {
            val step = if (paging > 0) 1 else -1
            scroll = l.paged(scroll, step)
            paging -= step
        }
        if (reveal != REVEAL_NONE) {
            scroll = l.reveal(cursor, scroll, reveal == REVEAL_CENTRE)
            reveal = REVEAL_NONE
        }
        scroll = scroll.coerceIn(0, l.scrollMax)
    }

    /**
     * Lays the popup out over [width] by [height] physical pixels of [c] without drawing it, for a host that places
     * views of its own where the popup's rows will be (Android keeps real, accessible buttons there). Returns false
     * when no popup is showing.
     */
    fun prepare(c: Surface, width: Int, height: Int, basic: Boolean): Boolean {
        val s = shown ?: return false
        val p = canvas(c)
        p.begin(width, height, zoom, !basic && requestFrame != null, clock.millis(), blinking = false, compactHeight = true)
        settle(p, s)
        return true
    }

    /** The canvas the popup was last laid out on, for a host that converts its places to physical pixels. */
    val canvas: Px? get() = px

    /** Scrolls the body to [rows] canvas rows from its top, as a host's own scrolling (a finger, a screen reader) left it. */
    fun scrollTo(rows: Int) {
        scroll = rows.coerceIn(0, layout.scrollMax)
        reveal = REVEAL_NONE
        paging = 0
    }

    /** Where the host's text field has its caret ([end]) and the selection's other end ([start]); -1 for the end of the text. */
    fun caret(start: Int, end: Int) {
        caretStart = start
        caretEnd = end
    }

    private fun canvas(c: Surface): Px {
        px?.let { if (pxOver === c) return it }
        pxOver = c
        return Px(if (ownsSurface) c else Rectangles(c)).also { px = it }
    }

    private fun window(p: Px, s: PopupSpec, l: CartPopupLayout, flashing: Boolean, valueFlash: Boolean) {
        val x = l.x
        val w = l.w
        if (hasParent) p.frame(x - UNDER, l.y - UNDER, w, l.h, Cart.BAND, Cart.DEEP)
        p.frame(x, l.y, w, l.h)

        // Title plate: a small frame of its own, standing on the window's top edge.
        if (l.title.isNotEmpty()) {
            p.frame(l.plateX, l.plateY, l.plateW, CartPopupLayout.PLATE_H, Cart.NIGHT, Cart.FOG)
            var tx = l.plateX + CartPopupLayout.PLATE_PAD
            if (hasParent) {
                p.text("◀", tx - 1, l.plateY + 4, Cart.FOG)
                p.rect(tx + 6, l.plateY + 3, 1, 9, Cart.DEEP)
                tx += CartPopupLayout.BACK_W
            }
            p.text(l.title, tx, l.plateY + 4, Cart.BONE)
        }

        val top = l.bodyTop
        val bottom = top + l.bodyH
        hits.clear()

        // Message: only whole lines, so the body's edges never cut through one.
        val lineY = top + CartPopupLayout.MESSAGE_TOP - scroll
        var line = if (lineY >= top) 0 else (top - lineY + CartPopupLayout.LINE - 1) / CartPopupLayout.LINE
        firstLine = minOf(line, l.message.size)
        while (line < l.message.size && lineY + line * CartPopupLayout.LINE + CartFont.HEIGHT + 1 <= bottom) {
            p.text(l.message.line(line), x + CartPopupLayout.TEXT_X, lineY + line * CartPopupLayout.LINE, Cart.BONE)
            line++
        }
        lastLine = maxOf(firstLine, line)

        val choosing = s.capture == null
        val first = if (s.text != null) 1 else 0
        for (e in 0 until l.count) {
            val ty = top + l.top(e) - scroll
            if (ty < top) continue
            if (ty + l.height(e) > bottom) break
            hits.add(e, x + 2, ty, w - 4, l.height(e))
            val on = e == cursor && choosing
            when (l.kind(e)) {
                CartPopupLayout.FIELD -> field(p, s, l, ty, on)
                CartPopupLayout.HEADING -> {
                    val label = l.label(e)
                    p.text(label, x + CartPopupLayout.TEXT_X, ty + 4, Cart.FOG)
                    val from = x + CartPopupLayout.TEXT_X + p.textWidth(label) + 4
                    if (l.shortcuts) {
                        // The rule runs to the first column, and the columns are named where their caps stand.
                        p.rect(from, ty + 7, l.capsX - 4 - from, 1, Cart.DEEP)
                        p.text(l.columnHere, l.capsX, ty + 4, Cart.FOG)
                        if (l.columnThere.isNotEmpty()) p.text(l.columnThere, l.caps2X, ty + 4, Cart.FOG)
                    } else p.rect(from, ty + 7, x + w - CartPopupLayout.RIGHT - from, 1, Cart.DEEP)
                }
                else -> row(p, l, e, ty, on, on && flashing, valueFlash && changed[e - first])
            }
        }

        // Scroll track, in the right margin.
        if (l.scrollMax > 0) {
            val track = l.bodyH - 4
            val thumb = maxOf(6, track * l.bodyH / l.contentH)
            p.rect(x + w - 8, top + 2, 3, track, Cart.NIGHT)
            p.rect(x + w - 8, top + 2 + (track - thumb) * scroll / l.scrollMax, 3, thumb, Cart.FOG)
        }

        // Key hints, in the footer's caps.
        p.rect(x + 2, l.hintsTop, w - 4, 1, Cart.INK)
        p.rect(x + 2, l.hintsTop + 1, w - 4, l.y + l.h - 2 - l.hintsTop - 1, Cart.BAND)
        for (i in 0 until l.hints) {
            val row = l.hintY(i)
            if (row < 0) continue
            val keys = l.hintKeys(i)
            val hy = l.hintsTop + 3 + row * CartPopupLayout.HINT_ROW
            p.cap(l.hintX(i), hy, keys, p.capColour(keys))
            p.text(l.hintText(i), l.hintX(i) + p.capWidth(keys) + CartPopupLayout.HINT_SPACE, hy + 1, Cart.BONE)
        }
        if (scroll < l.scrollMax) {
            p.textRight("MORE", l.moreRight, l.moreY + 1, Cart.BONE)
            p.text("▼", l.moreRight - 6 * CartFont.ADVANCE + 1, l.moreY + 1 + p.blink, Cart.BONE)
        }
    }

    private fun row(p: Px, l: CartPopupLayout, e: Int, top: Int, on: Boolean, flash: Boolean, fresh: Boolean) {
        val x = l.x
        val w = l.w
        val kind = l.kind(e)
        val mark = if (flash) Cart.HI else Cart.GOLD
        // The band of the row you are on fills the whole row; what it shows is centred in it.
        if (on) p.rect(x + 2, top, w - 4, l.height(e), Cart.DEEP)
        val hint = l.touchHint(e)
        val ty = top + l.lift(e) - if (hint == null) 0 else 5
        if (on) p.text("►", x + 6 + p.blink, ty + 3, mark)
        val colour = when {
            kind == CartPopupLayout.DANGER -> if (flash) Cart.HI else Cart.ERROR
            on -> mark
            else -> Cart.BONE
        }
        val label = l.label(e)
        var lx = x + CartPopupLayout.LABEL_X
        if (kind == CartPopupLayout.PRIMARY) {
            // The action a dialog is for is a button: its label in a box, where the original set it in bold.
            val bw = p.textWidth(label) + 2 * CartPopupLayout.BUTTON_PAD
            val edge = if (on) mark else Cart.FOG
            p.rect(lx + 1, ty + 1, bw - 2, 1, edge); p.rect(lx + 1, ty + 11, bw - 2, 1, edge)
            p.rect(lx, ty + 2, 1, 9, edge); p.rect(lx + bw - 1, ty + 2, 1, 9, edge)
            lx += CartPopupLayout.BUTTON_PAD
        }
        p.text(label, lx, ty + 3, colour)
        if (hint != null) p.text(hint, lx, ty + 14, if (on) Cart.BONE else Cart.FOG)
        if (l.shortcuts) {
            l.note(e)?.let { note(p, it, lx + p.textWidth(label) + CartPopupLayout.NOTE_GAP, ty + 1, if (flash) Cart.HI else Cart.GOLD) }
            keyCap(p, l.value(e), l.capsX, ty, fresh)
            keyCap(p, l.other(e), l.caps2X, ty, fresh)
            return
        }
        val value = l.value(e) ?: return
        val cx = x + w - CartPopupLayout.RIGHT - l.chipW
        p.rect(cx, ty + 1, l.chipW, 11, Cart.INK)
        p.rect(cx + 1, ty + 2, l.chipW - 2, 9, Cart.NIGHT)
        p.text(value, cx + (l.chipW - p.textWidth(value)) / 2, ty + 3,
            if (fresh) Cart.HI else if (kind == CartPopupLayout.DANGER) Cart.ERROR else Cart.BONE)
    }

    /**
     * A row's note (the view showing now) as a tag: gold lettering in a gold outline, so it reads as where you are
     * and never as one more key cap, whose faces are filled.
     */
    private fun note(p: Px, text: String, x: Int, y: Int, colour: Int) {
        val w = p.textWidth(text) + CartPopupLayout.NOTE_PAD
        p.rect(x + 1, y, w - 2, 1, colour); p.rect(x + 1, y + 10, w - 2, 1, colour)
        p.rect(x, y + 1, 1, 9, colour); p.rect(x + w - 1, y + 1, 1, 9, colour)
        p.rect(x + 1, y + 1, w - 2, 9, Cart.NIGHT)
        p.text(text, x + 3, y + 2, colour)
    }

    /** A chord as the footer draws it, or the dash of an unbound one; nothing for none. */
    private fun keyCap(p: Px, keys: String?, x: Int, ty: Int, fresh: Boolean) {
        if (keys == null) return
        if (keys == Keymap.UNBOUND) { p.text(keys, x + 2, ty + 3, Cart.FOG); return }
        p.cap(x, ty + 2, keys, if (fresh) Cart.WHITE else p.capColour(keys))
    }

    private fun field(p: Px, s: PopupSpec, l: CartPopupLayout, ty: Int, on: Boolean) {
        val field = s.text ?: return
        val bx = l.x + FIELD_X
        val by = ty + l.lift(0) + 3
        val bw = l.w - FIELD_X - CartPopupLayout.RIGHT
        p.rect(bx, by, bw, FIELD_BOX, Cart.INK)
        p.rect(bx + 1, by + 1, bw - 2, FIELD_BOX - 2, Cart.NIGHT)
        val typing = editing
        val value = field.value
        val caret = if (caretEnd in 0..value.length) caretEnd else value.length
        if (value !== fieldValue || bw != fieldRoom || caret != fieldCaret) {
            fieldValue = value
            fieldRoom = bw
            fieldCaret = caret
            fieldCount = "${value.length}/${field.maxLength}"
            fieldFull = value.length >= field.maxLength
            // The end of a long text stays in view, or the part around the caret when the host says where it is.
            val room = (bw - 8 - p.textWidth(fieldCount) - 8) / CartFont.ADVANCE
            if (value.length <= room) {
                fieldText = value; fieldFirst = 0
            } else if (caret >= value.length - (room - 1)) {
                fieldFirst = value.length - maxOf(0, room - 1)
                fieldText = "…" + value.substring(fieldFirst)
            } else {
                // The caret is further back: show the letters from it on, marked as cut at both ends where they are.
                fieldFirst = maxOf(0, caret - room / 2)
                val lead = if (fieldFirst > 0) 1 else 0
                val end = minOf(value.length, fieldFirst + room - lead - 1)
                fieldText = (if (lead == 1) "…" else "") + value.substring(fieldFirst, end) + (if (end < value.length) "…" else "")
            }
            fieldLead = if (fieldText.startsWith("…") && fieldFirst > 0) 1 else 0
        }
        p.textRight(fieldCount, bx + bw - 4, by + 4, if (fieldFull) Cart.ERROR else Cart.SLATE)
        // A selection the host reports (all of the text when the field is first given focus) is shown as a block.
        if (typing && caretStart >= 0 && caretStart != caret) {
            val from = (minOf(caretStart, caret) - fieldFirst + fieldLead).coerceIn(fieldLead, fieldText.length)
            val to = (maxOf(caretStart, caret) - fieldFirst + fieldLead).coerceIn(fieldLead, fieldText.length)
            if (to > from) p.rect(bx + 3 + from * CartFont.ADVANCE, by + 3, (to - from) * CartFont.ADVANCE + 1, 9, Cart.SLATE)
        }
        p.text(fieldText, bx + 4, by + 4, Cart.BONE)
        // The caret stands where the next letter goes, and blinks with the cursor.
        val at = (caret - fieldFirst + fieldLead).coerceIn(0, fieldText.length)
        if (typing && p.blink == 0) p.rect(bx + 4 + at * CartFont.ADVANCE - (if (at > 0 && caretEnd >= 0) 1 else 0), by + 3, 1, 9, Cart.HI)
        if (on) p.cursor(bx - 1, by - 1, bw + 2, FIELD_BOX + 2, typing)
    }

    /** The entry under a tap at physical ([x], [y]), -1 for none (inside the window), or -2 outside it. */
    fun hit(x: Float, y: Float): Int {
        val p = px
        if (spec == null || laid !== spec || p == null) return -2
        val cx = p.lx(x)
        val cy = p.ly(y)
        val l = layout
        val inWindow = cx >= l.x && cx < l.x + l.w && cy >= l.y && cy < l.y + l.h
        val inPlate = l.title.isNotEmpty() && cx >= l.plateX && cx < l.plateX + l.plateW && cy >= l.plateY && cy < l.plateY + CartPopupLayout.PLATE_H
        if (!inWindow && !inPlate) return -2
        return hits.at(cx, cy)
    }

    /** The surface as the popup uses it: rectangles only, drawn at once, never the one image a frame can hold. */
    private class Rectangles(inner: Surface) : Surface by inner {
        override val blitsPixels: Boolean get() = false
    }

    /** Time since the app started, from the platform's steady clock. */
    object Steady : CartClock {
        private val start = TimeSource.Monotonic.markNow()
        override fun millis(): Long = start.elapsedNow().inWholeMilliseconds
    }

    companion object {
        /** The screen behind, darkened evenly: the ink colour over it at about four parts in five (softer on Light). */
        val SCRIM: Int get() = Cart.withAlpha(Cart.INK, if (Cart.light) 0x99 else 0xD0)

        /** How far the window underneath shows above and to the left of a nested popup. */
        const val UNDER = 3

        const val FIELD_X = 7
        const val FIELD_BOX = 15

        /** The window opens in this many steps over this long; the last step is the whole window. */
        const val OPEN_STEPS = 4
        const val OPEN_MS = 120

        /** How long a chosen row stays white, and a value that changed. */
        const val FLASH_MS = 100
        const val VALUE_FLASH_MS = 200

        /** A host is drawing every frame once this many calls came no further apart than this. */
        const val LIVE_FRAMES = 3
        const val LIVE_GAP_MS = 100L

        private const val NEVER = Long.MIN_VALUE
        private const val REVEAL_NONE = 0
        private const val REVEAL_NEAREST = 1
        private const val REVEAL_CENTRE = 2
        private const val REMEMBERED = 8
    }
}
