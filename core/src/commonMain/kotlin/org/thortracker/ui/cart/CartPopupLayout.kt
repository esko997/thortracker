package org.thortracker.ui.cart

import org.thortracker.editor.Action
import org.thortracker.input.Keymap
import org.thortracker.ui.PopupItem
import org.thortracker.ui.PopupSpec

/**
 * Where everything in a Cartridge popup goes, and what it says, for one popup on one canvas. It is worked out when
 * the popup, the canvas, the bindings or the field's focus change and then only read, so a frame that changes
 * nothing measures nothing and builds no strings.
 *
 * The window is as wide as what it holds needs (title, widest row with its value, key hints, message), between a
 * least width and the canvas less a margin, and as tall as its rows up to the canvas; past that the body scrolls.
 * From the top: the title plate, which stands half above the window's top edge; the body (message, text field,
 * rows); and the key-hint strip. All numbers are canvas pixels.
 *
 * A menu of chords ([PopupSpec.shortcuts], the Views menu) sets each row's value, and its other chord, as key caps
 * in one or two columns ([capsX], [caps2X]) named over them on the heading row ([columnHere], [columnThere]); a
 * row's note (the view showing now) follows its label.
 */
internal class CartPopupLayout {
    private var spec: PopupSpec? = null
    private var nested = false
    private var canvasW = -1
    private var canvasH = -1
    private var keys: Keymap? = null
    private var onField = false
    private var typing = false
    private var systemKeyboard = false

    /**
     * How tall a row that can be chosen is, and the least height of the text field, in canvas rows: [ROW] (the Deck's
     * and Brick's), or more where a finger must hit them (Android with its touch chrome showing). Headings stay [ROW].
     */
    var rowHeight = ROW; private set

    /** The window frame: left, top (the plate rises [PLATE_RISE] above it), width and height. */
    var x = 0; private set
    var y = 0; private set
    var w = 0; private set
    var h = 0; private set

    /** The title plate and its lettering, cut to fit. */
    var plateX = 0; private set
    var plateY = 0; private set
    var plateW = 0; private set
    var title = ""; private set

    /** The body: its first row, the rows it shows, and the rows its whole content takes. */
    var bodyTop = 0; private set
    var bodyH = 0; private set
    var contentH = 0; private set
    val scrollMax: Int get() = maxOf(0, contentH - bodyH)

    /** The message, wrapped to the window, and the rows it takes at the top of the body (0 when there is none). */
    val message = CartWrap()
    var messageH = 0; private set

    /** Entries: the text field first when there is one, then every row. */
    var count = 0; private set
    private var tops = IntArray(32)
    private var heights = IntArray(32)
    private var kinds = IntArray(32)
    private var labels = arrayOfNulls<String>(32)
    private var values = arrayOfNulls<String>(32)
    private var notes = arrayOfNulls<String>(32)
    private var touchHints = arrayOfNulls<String>(32)
    private var others = arrayOfNulls<String>(32)

    /** A menu of chords: values and other chords are key caps, in columns starting at these columns of the canvas. */
    var shortcuts = false; private set
    var capsX = 0; private set
    var caps2X = 0; private set
    var columnHere = ""; private set
    var columnThere = ""; private set

    /** Every value sits in a box of one width, so they read as a column; 0 when no row has a value. */
    var chipW = 0; private set

    /** The key-hint strip: its dividing row, how many rows of hints it holds, and the hints with their places. */
    var hintsTop = 0; private set
    var hintRows = 1; private set
    var hints = 0; private set
    private val hintKeys = ArrayList<String>()
    private val hintTexts = ArrayList<String>()
    private var hintXs = IntArray(8)
    private var hintYs = IntArray(8)

    /** Where "more below" is written, at the right of the first row of hints. */
    var moreRight = 0; private set
    var moreY = 0; private set

    fun top(entry: Int): Int = tops[entry]
    fun height(entry: Int): Int = heights[entry]

    /** How far below an entry's top its drawing starts: what a taller row adds is shared above and below it. */
    fun lift(entry: Int): Int = (heights[entry] - if (kinds[entry] == FIELD) FIELD_H else ROW) / 2
    fun kind(entry: Int): Int = kinds[entry]
    fun label(entry: Int): String = labels[entry] ?: ""
    fun value(entry: Int): String? = values[entry]
    fun note(entry: Int): String? = notes[entry]
    fun touchHint(entry: Int): String? = touchHints[entry]
    fun other(entry: Int): String? = others[entry]
    fun hintKeys(i: Int): String = hintKeys[i]
    fun hintText(i: Int): String = hintTexts[i]
    fun hintX(i: Int): Int = hintXs[i]

    /** The row a hint is on, or -1 for one that found no room even on a second row. */
    fun hintY(i: Int): Int = hintYs[i]

    /** Lets go of the popup it was made for, and of its text, when the popup closes. */
    fun forget() {
        spec = null
        keys = null
        message.clear()
        for (i in 0 until count) { labels[i] = null; values[i] = null; notes[i] = null; others[i] = null; touchHints[i] = null }
        hintKeys.clear(); hintTexts.clear()
        count = 0; hints = 0
    }

    /**
     * Lays [spec] out on [p]'s canvas; returns true when anything was worked out anew. [nested] is a popup with a
     * parent underneath, [cursor] the selected entry and [typing] whether the field has the keyboard: the hints
     * name what A does there. [rowHeight] is how tall a row that can be chosen is ([ROW] unless a finger must hit it).
     */
    fun update(p: Px, spec: PopupSpec, nested: Boolean, keys: Keymap, cursor: Int, typing: Boolean, systemKeyboard: Boolean = false,
               rowHeight: Int = ROW): Boolean {
        val onField = spec.text != null && cursor == 0
        val row = maxOf(ROW, rowHeight)
        if (spec === this.spec && nested == this.nested && p.w == canvasW && p.h == canvasH && keys === this.keys &&
            onField == this.onField && typing == this.typing && systemKeyboard == this.systemKeyboard && row == this.rowHeight) return false
        this.rowHeight = row
        this.spec = spec; this.nested = nested; canvasW = p.w; canvasH = p.h; this.keys = keys
        this.onField = onField; this.typing = typing; this.systemKeyboard = systemKeyboard
        build(p, spec, nested, keys)
        return true
    }

    private fun build(p: Px, spec: PopupSpec, nested: Boolean, keys: Keymap) {
        val first = if (spec.text != null) 1 else 0
        count = spec.items.size + first
        if (count > tops.size) {
            val size = maxOf(count, tops.size * 2)
            tops = IntArray(size); heights = IntArray(size); kinds = IntArray(size)
            labels = arrayOfNulls(size); values = arrayOfNulls(size); notes = arrayOfNulls(size); others = arrayOfNulls(size)
            touchHints = arrayOfNulls(size)
        }

        // What each row says, in capitals, and the widest row.
        val keyed = spec.shortcuts
        shortcuts = keyed != null
        columnHere = keyed?.let { CartCaps.of(it.here) } ?: ""
        columnThere = keyed?.there?.let { CartCaps.of(it) } ?: ""
        var chip = 0
        var chip2 = 0
        if (keyed != null) {
            // Caps as wide as their chords, in a column at least as wide as its name.
            chip = p.textWidth(columnHere)
            chip2 = p.textWidth(columnThere)
            for (item in spec.items) {
                item.value?.let { chip = maxOf(chip, p.capWidth(CartCaps.of(it))) }
                item.other?.let { chip2 = maxOf(chip2, p.capWidth(CartCaps.of(it))) }
            }
        } else {
            for (item in spec.items) item.value?.let { chip = maxOf(chip, p.textWidth(CartCaps.of(it)) + 2 * CHIP_PAD) }
        }
        val columns = if (keyed == null) chip else chip + (if (chip2 > 0) VALUE_GAP + chip2 else 0)
        var widest = 0
        if (first == 1) { kinds[0] = FIELD; labels[0] = null; values[0] = null; notes[0] = null; others[0] = null; touchHints[0] = null }
        for ((i, item) in spec.items.withIndex()) {
            val e = i + first
            kinds[e] = when {
                item.heading -> HEADING
                item.tone == PopupItem.Tone.DANGER -> DANGER
                item.tone == PopupItem.Tone.PRIMARY -> PRIMARY
                else -> PLAIN
            }
            val title = if (keyed == null) item.labelWithNote else item.label
            val label = CartCaps.of(title ?: if (nested) "Back" else "Cancel")
            touchHints[e] = if (rowHeight >= 2 * ROW && keyed == null && kinds[e] == PLAIN && item.value == null)
                item.touchHint?.let { CartCaps.of(it) } else null
            touchHints[e]?.let { widest = maxOf(widest, LABEL_X + p.textWidth(it) + RIGHT) }
            labels[e] = label
            values[e] = item.value?.let { CartCaps.of(it) }
            notes[e] = if (keyed != null) item.note?.let { CartCaps.of(it) } else null
            others[e] = if (keyed != null) item.other?.let { CartCaps.of(it) } else null
            val noted = notes[e]?.let { NOTE_GAP + p.textWidth(it) + NOTE_PAD } ?: 0
            val text = p.textWidth(label) + noted + if (kinds[e] == PRIMARY) 2 * BUTTON_PAD else 0
            widest = maxOf(widest, when {
                item.heading && keyed != null -> TEXT_X + text + VALUE_GAP + columns + RIGHT
                item.heading -> TEXT_X + text + HEADING_RULE + RIGHT
                item.value != null || others[e] != null -> LABEL_X + text + VALUE_GAP + columns + RIGHT
                else -> LABEL_X + text + RIGHT
            })
        }

        // The message asks for a comfortable measure; text that is already set in lines asks for its own.
        val widestAllowed = maxOf(LEAST_W, p.w - 2 * MARGIN).coerceAtMost(maxOf(40, p.w - 2))
        val text = clean(spec.message)
        var measure = 0
        if (!text.isNullOrEmpty()) {
            val longest = CartWrap.longest(text)
            val set = text.length > 480 || text.count { it == '\n' } >= 5
            measure = when {
                longest <= BALANCED -> longest
                set -> minOf(longest, MEASURE)
                else -> BALANCED
            }
        }
        val titleText = CartCaps.of(spec.title)
        val back = if (nested) BACK_W else 0
        val wanted = maxOf(widest, 2 * PLATE_INSET + 2 * PLATE_PAD + back + p.textWidth(titleText),
            if (measure > 0) TEXT_X + measure * CartFont.ADVANCE - 1 + RIGHT else 0,
            if (first == 1) FIELD_W else 0)

        // The hints depend on whether the body scrolls, and that on the width they help decide: settle it in two goes.
        var scrolls = false
        for (attempt in 0..1) {
            hints(spec, keys, scrolls)
            val reserve = if (scrolls) MORE_W else 0
            w = maxOf(wanted, hintsWidth(p) + reserve).coerceIn(minOf(LEAST_W, widestAllowed), widestAllowed)
            message.of(text, (w - TEXT_X - RIGHT + 1) / CartFont.ADVANCE)
            messageH = if (message.size == 0) 0 else MESSAGE_TOP + message.size * LINE + MESSAGE_GAP
            var at = messageH
            for (e in 0 until count) {
                tops[e] = at
                heights[e] = when (kinds[e]) {
                    FIELD -> maxOf(FIELD_H, rowHeight)
                    HEADING -> ROW
                    else -> rowHeight
                }
                at += heights[e]
            }
            contentH = at + CONTENT_PAD
            x = (p.w - w) / 2
            place(p, reserve)
            val room = maxOf(rowHeight, p.h - 2 * MARGIN - PLATE_RISE - BODY_Y - stripH() - 2)
            bodyH = minOf(contentH, room)
            if ((contentH > bodyH) == scrolls) break
            scrolls = contentH > bodyH
        }

        h = BODY_Y + bodyH + stripH() + 2
        y = maxOf(0, (p.h - h - PLATE_RISE) / 2) + PLATE_RISE
        bodyTop = y + BODY_Y
        hintsTop = bodyTop + bodyH
        moreRight = x + w - HINT_X
        moreY = hintsTop + 3
        plateX = x + PLATE_INSET
        plateY = y - PLATE_RISE
        title = p.fit(titleText, w - 2 * PLATE_INSET - 2 * PLATE_PAD - back)
        plateW = 2 * PLATE_PAD + back + p.textWidth(title)
        chipW = if (keyed != null) chip else minOf(chip, w * 2 / 5)
        caps2X = if (chip2 > 0) x + w - RIGHT - chip2 else x + w - RIGHT
        capsX = if (chip2 > 0) caps2X - VALUE_GAP - chipW else x + w - RIGHT - chipW
        val columnsLeft = capsX - x

        // Cut what does not fit its room. Key caps are never cut: the label gives way first.
        for (e in first until count) {
            val label = labels[e] ?: continue
            val right = when {
                keyed != null && (values[e] != null || others[e] != null || kinds[e] == HEADING) -> columnsLeft - VALUE_GAP
                values[e] != null -> w - RIGHT - chipW - VALUE_GAP
                else -> w - RIGHT
            }
            val noted = notes[e]?.let { NOTE_GAP + p.textWidth(it) + NOTE_PAD } ?: 0
            labels[e] = when (kinds[e]) {
                HEADING -> p.fit(label, (if (keyed != null) right else w - RIGHT) - TEXT_X)
                PRIMARY -> p.fit(label, right - LABEL_X - 2 * BUTTON_PAD)
                else -> p.fit(label, right - LABEL_X - noted)
            }
            touchHints[e]?.let { touchHints[e] = p.fit(it, right - LABEL_X) }
            if (keyed == null) values[e]?.let { values[e] = p.fit(it, chipW - 2 * CHIP_PAD) }
        }
    }

    private fun stripH() = 3 + hintRows * HINT_ROW

    /**
     * The hints the original popup gives, in the footer's capitals. Two differences: paging is named whenever the
     * body scrolls and only then (the original names it whenever there is a message), and no hint is dropped for
     * want of room, because a second row takes what the first cannot.
     */
    private fun hints(spec: PopupSpec, keys: Keymap, scrolls: Boolean) {
        hintKeys.clear(); hintTexts.clear()
        if (spec.capture != null) {
            // Cancel comes second here: it is the one a narrow window must not lose.
            hint("Button", "BIND IT"); hint("Back", "CANCEL"); hint("Sel L2 R2 L3 +", "CHORD"); hint("L2+R2 +", "BOTH")
        } else {
            hint(keys.pair(Action.UP, Action.DOWN), "MOVE")
            // With the system's keyboard (Android) A on the field only brings that keyboard back, as the original says.
            val choose = spec.shortcuts?.let { CartCaps.of(it.choose) } ?: "CHOOSE"
            hint(keys.label(Action.EDIT), if (onField) (if (typing) (if (systemKeyboard) "KEYBOARD" else "DONE") else "TYPE") else choose)
            spec.shortcuts?.alternate?.let { hint(keys.label(Action.AUDITION), CartCaps.of(it)) }
            if (onField && typing && systemKeyboard) hint(keys.pair(Action.LEFT, Action.RIGHT), "CURSOR")
            if (scrolls) hint("L1 R1", "PAGE")
            hint(keys.label(Action.CLEAR), if (spec.items.any { it.action == null }) "BACK" else "CLOSE")
        }
        hints = hintKeys.size
        if (hints > hintXs.size) { hintXs = IntArray(hints * 2); hintYs = IntArray(hints * 2) }
    }

    private fun hint(keys: String, text: String) {
        hintKeys += CartCaps.of(keys)
        hintTexts += text
    }

    private fun hintWidth(p: Px, i: Int) = p.capWidth(hintKeys[i]) + HINT_SPACE + p.textWidth(hintTexts[i])

    /** The width that sets every hint on one row. */
    private fun hintsWidth(p: Px): Int {
        var width = 2 * HINT_X - HINT_GAP
        for (i in 0 until hints) width += hintWidth(p, i) + HINT_GAP
        return width
    }

    /** Sets the hints left to right, on a second row when one is not enough; [reserve] keeps the first row's end free. */
    private fun place(p: Px, reserve: Int) {
        var row = 0
        var at = x + HINT_X
        for (i in 0 until hints) {
            val width = hintWidth(p, i)
            if (at + width > x + w - HINT_X - (if (row == 0) reserve else 0) && at > x + HINT_X && row == 0) {
                row = 1
                at = x + HINT_X
            }
            if (at + width > x + w - HINT_X - (if (row == 0) reserve else 0)) { hintYs[i] = -1; continue }
            hintXs[i] = at
            hintYs[i] = row
            at += width + HINT_GAP
        }
        hintRows = row + 1
    }

    /**
     * The scroll that shows [entry] whole, starting from [scroll]. Headings directly above it come into view with
     * it, and so does everything above when nothing there can be chosen. [centre] puts a row that was out of view
     * in the middle (a menu opening on a choice far down); otherwise the body moves as little as it can.
     */
    fun reveal(entry: Int, scroll: Int, centre: Boolean): Int {
        if (entry !in 0 until count) return scroll
        var first = entry
        while (first > 0 && kinds[first - 1] == HEADING) first--
        val top = if (first == 0 && messageH == 0) 0 else tops[first]
        val bottom = tops[entry] + heights[entry]
        if (top >= scroll && bottom <= scroll + bodyH) return scroll
        if (centre) return align(tops[entry] - (bodyH - heights[entry]) / 2)
        if (top < scroll) return top
        return align(bottom + CONTENT_PAD - bodyH)
    }

    /**
     * The nearest scroll at or below [scroll] that starts the body on a whole line or row, so the top edge never
     * cuts through one. The far end stays where the content ends.
     */
    fun align(scroll: Int): Int {
        if (scroll <= 0) return 0
        if (scroll >= scrollMax) return scrollMax
        if (scroll < messageH) {
            val line = (scroll + LINE - 1) / LINE
            if (line < message.size) return minOf(line * LINE, scrollMax)
        }
        for (e in 0 until count) if (tops[e] >= scroll) return minOf(tops[e], scrollMax)
        return scrollMax
    }

    /** The nearest scroll at or above [scroll] that starts the body on a whole line or row. */
    fun alignBefore(scroll: Int): Int {
        if (scroll <= 0) return 0
        if (scroll >= scrollMax) return scrollMax
        if (scroll < messageH || count == 0) return minOf(scroll, maxOf(0, message.size - 1) * LINE) / LINE * LINE
        var top = tops[0]
        for (e in 1 until count) if (tops[e] <= scroll) top = tops[e] else break
        return top
    }

    /**
     * The scroll one page on from [scroll] ([direction] 1) or back (-1). The page that comes into view starts on a
     * whole line and keeps at least two lines of the one before.
     */
    fun paged(scroll: Int, direction: Int): Int {
        val to = scroll + direction * page
        if (direction < 0) return align(to)
        val whole = alignBefore(to)
        return if (whole > scroll) whole else align(to)
    }

    /** How far one press of L1 or R1 moves the body: a screenful less two lines, so the eye keeps its place. */
    val page: Int get() = maxOf(2 * LINE, bodyH - 2 * LINE)

    /** A message with its control characters (a tab, a carriage return) made spaces: the typeface has no sign for them. */
    private fun clean(text: String?): String? {
        if (text == null || text.none { it < ' ' && it != '\n' }) return text
        return CharArray(text.length) { val ch = text[it]; if (ch < ' ' && ch != '\n') ' ' else ch }.concatToString()
    }

    companion object {
        const val FIELD = 0
        const val HEADING = 1
        const val PLAIN = 2
        const val PRIMARY = 3
        const val DANGER = 4

        /** The least gap between the window and the canvas edge. */
        const val MARGIN = 6
        const val LEAST_W = 132

        /** The title plate: its height, how far it stands above the window, its inset from the window's left edge. */
        const val PLATE_H = 15
        const val PLATE_RISE = 7
        const val PLATE_INSET = 6
        const val PLATE_PAD = 6

        /** The room the "there is a level above" sign takes at the start of a nested popup's plate. */
        const val BACK_W = 11

        /** The body's first row, counted from the window's top: below the plate and a gap. */
        const val BODY_Y = 11

        const val ROW = 13
        const val FIELD_H = 21

        /** The least width of a popup with a text field: room to see a title's worth of typing and the count. */
        const val FIELD_W = 270
        const val LINE = 9
        const val MESSAGE_TOP = 1
        const val MESSAGE_GAP = 5
        const val CONTENT_PAD = 2

        /** Columns from the window's left edge: running text and headings, then labels (after the pointer). */
        const val TEXT_X = 8
        const val LABEL_X = 14

        /** From the last column of text or of a value box to the window's right edge; the scroll track is in it. */
        const val RIGHT = 12
        const val VALUE_GAP = 8
        const val CHIP_PAD = 4
        /** Between a row's label and its note, and what the note's tag adds to its lettering. */
        const val NOTE_GAP = 6
        const val NOTE_PAD = 6
        const val BUTTON_PAD = 4
        const val HEADING_RULE = 16

        const val HINT_X = 6
        const val HINT_ROW = 11
        const val HINT_SPACE = 3
        const val HINT_GAP = 7

        /** "▼ MORE" and the gap before it. */
        const val MORE_W = 6 * CartFont.ADVANCE + 6

        /** The most columns a message is set in, and the measure a few sentences are balanced to. */
        const val MEASURE = 72
        const val BALANCED = 44
    }
}

/**
 * Labels in the Cartridge look's capitals. A letter whose capital the typeface cannot draw stays as it is, so no
 * label turns into question marks by being capitalised.
 */
internal object CartCaps {
    fun of(s: String): String {
        var same = true
        for (ch in s) if (upper(ch) != ch) { same = false; break }
        if (same) return s
        return CharArray(s.length) { upper(s[it]) }.concatToString()
    }

    private fun upper(ch: Char): Char {
        val up = ch.uppercaseChar()
        return if (up != ch && CartFont.has(up)) up else ch
    }
}
