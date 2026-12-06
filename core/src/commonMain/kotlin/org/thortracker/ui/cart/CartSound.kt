package org.thortracker.ui.cart

import org.thortracker.editor.EditorSession
import org.thortracker.ui.Motion
import org.thortracker.ui.PaneView

/**
 * The parts every chip's Sound screen shares in the Cartridge look, top to bottom:
 *
 * - [header]: the slot's title and name, a quiet detail (usage, bank), a padlock when the pane is locked, and the
 *   page tabs on the right;
 * - [slots]: the strip of sound slots, each with its number and a thumbnail the chip draws ([SlotArt]). It replaces
 *   the instrument list, so the rows between it and the description belong to the chip's own display;
 * - [description]: two lines saying in plain words what the focused control does, with Listen beside them.
 *
 * A painter calls [begin] first, then the three parts, and lays its chip out in canvas rows [top] until [bottom].
 * Every part records its touch targets in [hits] under the ids below; the chip adds its own from [CHIP] upwards and
 * asks [hits] which one a touch landed on. The motion of these parts (the selected slot's bump, the description
 * writing itself out) is kept here, runs only in the Full tier and ends by itself, so a settled screen stops
 * redrawing. Nothing here allocates while drawing unless a text changed.
 */
internal class CartSound(private val v: PaneView) {
    /** The chip's picture of one slot, drawn inside the given box of the strip. */
    interface SlotArt {
        fun slotArt(p: Px, slot: Int, x: Int, y: Int, w: Int, h: Int, selected: Boolean)

        /** Whether the song plays [slot]; unused slots number themselves more quietly. */
        fun slotUsed(slot: Int): Boolean = true
    }

    companion object {
        /** Touch ids: page tab i is [TAB] + i, strip slot i (counted from 0) is [SLOT] + i. */
        const val TAB = 0x100
        const val NAME = 0x110
        const val PREVIOUS = 0x120
        const val NEXT = 0x121
        const val LISTEN = 0x130
        const val SLOT = 0x200

        /** The first id a chip may use for its own targets. */
        const val CHIP = 0x1000

        /** What [header] shows the cursor on. */
        const val FOCUS_NONE = 0
        const val FOCUS_TAB = 1
        const val FOCUS_NAME = 2

        const val STRIP_TOP = 21
        const val STRIP_HEIGHT = 26
        const val DESCRIPTION_HEIGHT = 32

        /** Canvases at least this wide have room for the long tab labels. */
        const val WIDE = 400

        /** The narrowest slot [windowedSlots] shows unless told otherwise: room for its number and a thumbnail. */
        const val SLOT_WIDTH = 21

        private const val NO_SLOT = Int.MIN_VALUE

        /** The number of a slot the song does not play: quieter than fog, still readable on the slot's fill. */
        private val UNUSED: Int get() = Cart.mix(Cart.SLATE, Cart.FOG, 0.45f)

        private const val BUMP_MS = 140
    }

    val hits = HitMap()

    /** The chip's rows: from under the slot strip to above the description. */
    var top = 0
        private set
    var bottom = 0
        private set
    private var paneBottom = 0

    private var lastSlot = NO_SLOT
    private var bumpStart = Motion.OFF

    private var described = ""
    private val describedLines = CartWrap()
    private val typing = CartTyping(v.motion)

    /** Starts a frame: forgets last frame's touch targets and lays out the rows above [paneBottom] (the footer's top). */
    fun begin(p: Px, paneBottom: Int) {
        hits.clear()
        this.paneBottom = paneBottom
        top = STRIP_TOP + STRIP_HEIGHT + 4
        bottom = paneBottom - DESCRIPTION_HEIGHT - 6
        p.rect(0, 0, p.w, paneBottom, Cart.NIGHT)
    }

    /**
     * The header. [title] ("SOUND 03") is bone, [name] gold; [detail] offers the same fact from longest to shortest
     * wording and the first that fits is drawn in fog. [tabs] are the pages, [tab] the one showing; [shortTabs] are
     * used below [WIDE]. [focus] puts the cursor on the showing tab or on the name, where [caret] is the letter being
     * edited; [held] turns the cursor white. [placeholder] stands in fog where there is no name to show (a slot
     * that holds no sound says so there).
     */
    fun header(
        p: Px, title: String, name: String, detail: Array<String>, locked: Boolean,
        tabs: Array<String>, shortTabs: Array<String>, tab: Int, focus: Int, caret: Int, held: Boolean,
        placeholder: String = "(unnamed)",
    ) {
        p.frame(0, 0, p.w, Cart.HEADER)
        p.text(title, 6, 6, Cart.BONE)
        val nameX = 6 + p.textWidth(title) + 9
        val labels = if (p.w >= WIDE) tabs else shortTabs
        var rx = p.w - 6
        for (i in labels.size - 1 downTo 0) {
            val w = p.textWidth(labels[i]) + 6
            rx -= w
            val on = i == tab
            if (on) p.rect(rx, 3, w, 12, Cart.SLATE)
            val cursor = on && focus == FOCUS_TAB
            p.text(labels[i], rx + 3, 6, if (on && Cart.light) Cart.ON_ACCENT else if (cursor) (if (held) Cart.HI else Cart.GOLD) else if (on) Cart.BONE else Cart.FOG)
            if (cursor) p.cursor(rx - 1, 2, w + 2, 14, held)
            hits.add(TAB + i, rx - 2, 0, w + 3, Cart.HEADER)
            rx -= 3
        }
        val lockWidth = if (locked) 11 else 0
        val room = rx - 6 - nameX - lockWidth
        val naming = focus == FOCUS_NAME
        // The name field shows every letter position while it is edited, so the caret is never off its end.
        val shown = if (name.isEmpty() && !naming) placeholder else p.fit(name, room)
        val nameWidth = if (naming) maxOf(p.textWidth(shown), minOf(room, (caret + 1) * CartFont.ADVANCE - 1)) else p.textWidth(shown)
        if (naming) {
            p.rect(nameX - 3, 3, nameWidth + 6, 12, Cart.DEEP)
            val cx = nameX + caret * CartFont.ADVANCE
            if (cx + 5 <= nameX + room) {
                p.rect(cx - 1, 4, 7, 10, Cart.SLATE)
                if (p.blink == 0) p.rect(cx, 13, 5, 1, if (held) Cart.WHITE else Cart.GOLD)
            }
            p.cursor(nameX - 3, 2, nameWidth + 6, 14, held)
        }
        p.text(shown, nameX, 6, if (name.isEmpty() && !naming) Cart.FOG else if (naming && held) Cart.WHITE else Cart.GOLD)
        hits.add(NAME, nameX - 4, 0, maxOf(nameWidth, 30) + 8, Cart.HEADER)
        var x = nameX + nameWidth + if (naming) 11 else 8
        if (locked) { padlock(p, x, 5); x += lockWidth }
        for (d in detail) if (x + p.textWidth(d) <= rx - 4) { p.text(d, x, 6, Cart.FOG); break }
    }

    /**
     * The header of a screen about something that has neither a name nor pages (a wave table): [title] in bone, a
     * padlock when the pane is [locked], and [detail] as in [header].
     */
    fun title(p: Px, title: String, detail: Array<String>, locked: Boolean) {
        p.frame(0, 0, p.w, Cart.HEADER)
        p.text(title, 6, 6, Cart.BONE)
        var x = 6 + p.textWidth(title) + 9
        if (locked) { padlock(p, x, 5); x += 11 }
        for (d in detail) if (x + p.textWidth(d) <= p.w - 6) { p.text(d, x, 6, Cart.FOG); break }
    }

    /** The padlock of a locked pane, 7 by 8; a screen with a header of its own draws it too. */
    fun padlock(p: Px, x: Int, y: Int) {
        p.rect(x + 1, y, 5, 1, Cart.BONE)
        p.rect(x + 1, y + 1, 1, 2, Cart.BONE)
        p.rect(x + 5, y + 1, 1, 2, Cart.BONE)
        p.rect(x, y + 3, 7, 5, Cart.BONE)
        p.rect(x + 3, y + 5, 1, 2, Cart.INK)
    }

    /**
     * The slot strip: [count] slots numbered from [firstNumber] in hex, [selected] (counted from 0) framed in gold.
     * [previousKeys] and [nextKeys] name the buttons that step through the slots; they are drawn as caps at the two
     * ends (quietly when [keysLive] is false, because the focused control uses those buttons for something else) and
     * can be tapped. [focused] puts the cursor on the selected slot, for screens where the slot is a field. [digits]
     * is how many hex digits a slot's number has: 2, or 1 for a set the app numbers 0 to F. [labels], when given,
     * letters slot i with `labels[i]` instead of a number, for a set whose members have names. [widest] is the most
     * a slot may be wide: a short strip then stands in the middle with the caps at its ends. With [idlePreviousKeys]
     * and [idleNextKeys] set, the caps name those while [keysLive] is false instead of going quiet.
     */
    fun slots(
        p: Px, count: Int, selected: Int, firstNumber: Int, art: SlotArt,
        previousKeys: String, nextKeys: String, keysLive: Boolean, focused: Boolean, held: Boolean, digits: Int = 2,
        labels: Array<String>? = null, widest: Int = Int.MAX_VALUE,
    ) {
        // The bump follows the slot, not its place on the strip: a window that scrolls under the selection bumps too.
        val slot = firstNumber + selected
        if (slot != lastSlot) {
            if (lastSlot != NO_SLOT && p.full) bumpStart = v.motion.start()
            lastSlot = slot
        }
        val y = STRIP_TOP
        val capRoom = capRoom(p, previousKeys, nextKeys)
        val sw = minOf((p.w - 2 * (8 + capRoom + 3)) / count, widest)
        val left = (p.w - sw * count + 1) / 2
        val idlePrevious = if (keysLive) null else idlePreviousKeys
        val idleNext = if (keysLive) null else idleNextKeys
        val idle = idlePrevious != null && idleNext != null
        val capColour = if (keysLive || idle) Cart.FOG else Cart.SLATE
        val previousCap = if (idlePrevious != null && idleNext != null) idlePrevious else previousKeys
        val nextCap = if (idlePrevious != null && idleNext != null) idleNext else nextKeys
        p.cap(left - 3 - p.capWidth(previousCap), y + 8, previousCap, capColour)
        p.cap(left + sw * count + 2, y + 8, nextCap, capColour)
        hits.add(PREVIOUS, 0, y, left, STRIP_HEIGHT)
        hits.add(NEXT, left + sw * count, y, p.w - left - sw * count, STRIP_HEIGHT)
        val bumping = p.full && v.motion.progress(bumpStart, BUMP_MS) < 1f
        for (i in 0 until count) {
            val on = i == selected
            val x = left + i * sw
            val yy = if (on && bumping) y - 2 else y
            p.frame(x, yy, sw - 1, STRIP_HEIGHT, if (on) (if (Cart.light) Cart.WHITE else Cart.SLATE) else Cart.DUSK, if (on) Cart.GOLD else Cart.SLATE)
            val number = if (labels != null && i < labels.size) labels[i] else if (digits == 1) EditorSession.hex1(firstNumber + i) else EditorSession.hex2(firstNumber + i)
            p.text(number, x + 4, yy + 4, if (on) Cart.BONE else if (art.slotUsed(firstNumber + i)) Cart.FOG else UNUSED)
            art.slotArt(p, firstNumber + i, x + 4, yy + 13, sw - 9, 9, on)
            hits.add(SLOT + i, x, y, sw, STRIP_HEIGHT)
        }
        if (focused && selected in 0 until count) p.cursor(left + selected * sw - 2, y - 2, sw + 3, STRIP_HEIGHT + 4, held)
        stripLeft = left
        stripRight = left + sw * count
    }

    /**
     * The buttons that step through the slots while the strip's own keys are not live, for a screen where the strip
     * takes Left and Right only while it is focused and the shoulders pick the slot from anywhere else: with both
     * set, the caps at the strip's ends name these instead of going quiet, and the strip keeps one width for both
     * pairs. Unset (the default), the caps keep the strip's keys and dim them.
     */
    var idlePreviousKeys: String? = null
    var idleNextKeys: String? = null

    /** The widest of the caps at the strip's ends, both pairs. */
    private fun capRoom(p: Px, previousKeys: String, nextKeys: String): Int {
        var room = maxOf(p.capWidth(previousKeys), p.capWidth(nextKeys))
        val idlePrevious = idlePreviousKeys
        val idleNext = idleNextKeys
        if (idlePrevious != null && idleNext != null) room = maxOf(room, p.capWidth(idlePrevious), p.capWidth(idleNext))
        return room
    }

    /** The slots [windowedSlots] showed in the last frame: the first (counted from 0 over all of them) and how many. */
    var windowFirst = 0
        private set
    var windowCount = 0
        private set

    /** Whether touch target [id] is a slot of the last frame's strip. */
    fun isSlot(id: Int): Boolean = id >= SLOT && id < SLOT + windowCount

    /** The slot (counted from 0 over all of them) of touch target [id], a slot of the last frame's strip. */
    fun slotOf(id: Int): Int = windowFirst + id - SLOT

    /**
     * A strip over [total] slots that need not all fit: as many as leave each slot [slotWidth] columns (at most
     * [widest]), in a window that follows [selected] (counted from 0 over all of them) and keeps where it was while
     * the selection stays inside it. [firstNumber] is the number of the first of all the slots; the rest is as in
     * [slots], which this calls with the window. Under the strip, [bar] draws where the window stands among all the
     * slots when they do not all fit; [marks] puts an arrow over each cap that has slots beyond it. The window is [windowFirst] and
     * [windowCount], for the chip's touch handling ([isSlot], [slotOf]).
     */
    fun windowedSlots(
        p: Px, total: Int, selected: Int, firstNumber: Int, art: SlotArt,
        previousKeys: String, nextKeys: String, keysLive: Boolean, focused: Boolean, held: Boolean,
        slotWidth: Int = SLOT_WIDTH, widest: Int = Int.MAX_VALUE, digits: Int = 2, labels: Array<String>? = null,
        bar: Boolean = true, marks: Boolean = false,
    ) {
        // No slots: nothing is drawn and nothing can be touched, and the window keeps its place for when they return.
        if (total <= 0) { windowCount = 0; return }
        val room = p.w - 2 * (8 + capRoom(p, previousKeys, nextKeys) + 3)
        val count = minOf(total, (room / slotWidth).coerceAtLeast(1)).coerceAtLeast(1)
        windowFirst = windowFirst.coerceIn(maxOf(0, selected - count + 1), maxOf(0, selected)).coerceIn(0, maxOf(0, total - count))
        windowCount = count
        if (bar && count < total) {
            val sw = minOf(room / count, widest)
            val left = (p.w - sw * count + 1) / 2
            val width = sw * count - 1
            val y = STRIP_TOP + STRIP_HEIGHT + 1
            p.rect(left, y, width, 1, Cart.DEEP)
            p.rect(left + width * windowFirst / total, y, maxOf(4, width * count / total), 1, Cart.FOG)
        }
        slots(p, count, selected - windowFirst, firstNumber + windowFirst, art, previousKeys, nextKeys, keysLive, focused, held, digits, labels, widest)
        if (marks) {
            val idlePrevious = if (keysLive) null else idlePreviousKeys
            val idleNext = if (keysLive) null else idleNextKeys
            if (windowFirst > 0) {
                val capW = p.capWidth(if (idlePrevious != null && idleNext != null) idlePrevious else previousKeys)
                p.text("◀", stripLeft - 3 - capW + (capW - 5) / 2, STRIP_TOP, Cart.FOG)
            }
            if (windowFirst + count < total) {
                val capW = p.capWidth(if (idlePrevious != null && idleNext != null) idleNext else nextKeys)
                p.text("▶", stripRight + 2 + (capW - 5) / 2, STRIP_TOP, Cart.FOG)
            }
        }
    }

    private var stripLeft = 0
    private var stripRight = 0

    /** How many lines [text] takes in the description box of a canvas as wide as [p]; more than 2 will be cut. */
    fun descriptionLines(p: Px, text: String): Int {
        val columns = columns(p)
        var lines = 1
        var used = 0
        var i = 0
        while (i < text.length) {
            var end = text.indexOf(' ', i)
            if (end < 0) end = text.length
            val word = end - i
            if (used > 0 && used + 1 + word > columns) { lines++; used = word } else used += (if (used > 0) 1 else 0) + word
            i = end + 1
        }
        return lines
    }

    private fun listenWidth(p: Px, keys: String) = p.capWidth(keys) + p.textWidth("LISTEN") + 14

    private var listenKeys = "X"

    private fun columns(p: Px) = (p.w - 12 - listenWidth(p, listenKeys) - 22) / CartFont.ADVANCE

    /**
     * The description box: [text] in sentence case on up to two lines, and the Listen button ([keys] is its binding)
     * lit while [listening]. In Full a new text writes itself out.
     */
    fun description(p: Px, text: String, keys: String, listening: Boolean) {
        listenKeys = keys
        val y = paneBottom - DESCRIPTION_HEIGHT - 3
        val bw = listenWidth(p, keys)
        val lx = p.w - 12 - bw
        p.frame(8, y, p.w - 16, DESCRIPTION_HEIGHT)
        p.frame(lx, y + 7, bw, 18, if (listening) Cart.SLATE else Cart.DEEP, if (listening) Cart.GOLD else Cart.SLATE)
        val capW = p.cap(lx + 5, y + 11, keys, p.capColour(keys))
        p.text("LISTEN", lx + 5 + capW + 3, y + 12, if (listening && Cart.light) Cart.ON_ACCENT else Cart.BONE)
        hits.add(LISTEN, lx - 2, y + 2, bw + 6, DESCRIPTION_HEIGHT - 4)
        if (text != described) {
            typing.restart(p)
            described = text
        }
        describedLines.clip(text, columns(p), 2)
        val line1 = describedLines.lineOr(0)
        val line2 = describedLines.lineOr(1)
        val shown = typing.shown(p, line1.length + line2.length)
        p.textPart(line1, shown, 14, y + 6, Cart.BONE)
        p.textPart(line2, shown - line1.length, 14, y + 17, Cart.BONE)
    }
}
