package org.thortracker.ui.cart

import org.thortracker.editor.PatternInspector

/**
 * Where everything in the Cartridge Pattern view sits, in canvas pixels. Pure arithmetic: the painter fills in what
 * each lane shows ([collapsed], [columns]) and calls [arrange]; drawing and touch then read the same numbers.
 *
 * A lane is a 6-pixel margin (the sustain rail lives in it), then one character every 6 pixels: note (3), a space,
 * sound (2), and per effect column a space, its type (1) and value (2). Text keeps its size on every canvas, so lanes
 * that do not fit scroll by whole lanes to keep the cursor's channel in view, exactly as the original view does.
 */
internal class CartPatternLayout {
    /** Per lane, set by the painter before [arrange]: shows only its note; effect columns shown (at least 1). */
    var collapsed = BooleanArray(0)
        private set
    var columns = IntArray(0)
        private set

    /** Left edge and width of each lane; lanes before [first] share its left edge and are not drawn. */
    var x = IntArray(0)
        private set
    var lw = IntArray(0)
        private set

    var first = 0
        private set
    var last = -1
        private set

    /** First lane shown while the lanes do not all fit; kept between frames so the view scrolls only when it must. */
    var scroll = 0

    /** Rows of the grid that fit, and the canvas row the grid's last pixel row is above. */
    var rows = 1
        private set

    /** One past the last lane's right edge. */
    var gridRight = 0
        private set

    /** The inspector's left edge and width; [inspector] is false when the lanes took its room. */
    var inspector = false
        private set
    var inspectorLeft = 0
        private set
    var inspectorWidth = 0
        private set

    private var channels = 0

    /** Makes room for [channels] lanes; call before filling [collapsed] and [columns]. */
    fun reserve(channels: Int) {
        if (collapsed.size >= channels) return
        collapsed = BooleanArray(channels)
        columns = IntArray(channels) { 1 }
        x = IntArray(channels)
        lw = IntArray(channels)
    }

    /** The width a lane needs to show all it has. */
    fun natural(ch: Int): Int = if (collapsed[ch]) COLLAPSED else LANE + COLUMN * (columns[ch] - 1)

    /**
     * Lays out [channels] lanes on a canvas [width] wide whose view area ends at row [bottom]. [multi]: the system
     * has channels with several effect columns. [cursor] is the channel that must stay in view.
     */
    fun arrange(width: Int, bottom: Int, channels: Int, cursor: Int, multi: Boolean,
                preference: PatternInspector = PatternInspector.AUTO) {
        this.channels = channels
        rows = maxOf(1, (bottom - GRID_TOP) / ROW)
        val room = width - RULER
        var anyCollapsed = false
        var total = 0
        for (ch in 0 until channels) {
            if (collapsed[ch]) anyCollapsed = true
            lw[ch] = natural(ch)
            total += lw[ch]
        }
        first = 0
        last = channels - 1
        if (preference != PatternInspector.AUTO) {
            // Showing the inspector can trade lanes for space, never obscure the selected lane.
            inspector = preference == PatternInspector.SHOW &&
                room >= INSPECTOR_MIN + lw[cursor.coerceIn(0, channels - 1)]
            val available = room - if (inspector) INSPECTOR_MIN else 0
            place(available, cursor)
            val spare = available - span(first, last)
            widen(first, last, if (inspector) minOf(spare, expanded(first, last) * (LANE_BESIDE_INSPECTOR - LANE)) else spare)
        } else if (!multi && !anyCollapsed && total <= room) {
            // Every lane alike: the spare width is the inspector's when it is enough for one, else the lanes share it.
            scroll = 0
            inspector = room - total >= INSPECTOR_MIN
            if (inspector) {
                val each = ((room - INSPECTOR_WANT) / channels).coerceIn(LANE, LANE_BESIDE_INSPECTOR)
                for (ch in 0 until channels) lw[ch] = each
            } else {
                widen(0, channels - 1, room - total)
            }
        } else if (total <= room) {
            scroll = 0
            inspector = total + INSPECTOR_MIN <= room
            // Spare width belongs only to expanded lanes: collapsed lanes stay note-cell width.
            if (inspector) widen(0, channels - 1, minOf(room - total - INSPECTOR_WANT, expanded(0, channels - 1) * (LANE_BESIDE_INSPECTOR - LANE)))
            else widen(0, channels - 1, room - total)
        } else {
            // Try the lanes beside the inspector first. When too few would show, the trial must not have moved the
            // scroll: the lanes then take the whole width from where they were.
            val before = scroll
            place(room - INSPECTOR_MIN, cursor)
            inspector = last - first + 1 >= INSPECTOR_LANES
            if (!inspector) {
                scroll = before
                place(room, cursor)
                // The width the next lane did not fit into widens the shown ones, so the grid ends at the edge.
                widen(first, last, room - span(first, last))
            }
        }
        var at = RULER
        for (ch in 0 until channels) {
            x[ch] = at
            if (ch >= first) at += lw[ch]
        }
        gridRight = x[last] + lw[last]
        inspectorLeft = gridRight
        inspectorWidth = if (inspector) width - gridRight else 0
    }

    private fun span(from: Int, to: Int): Int {
        var w = 0
        for (ch in from..to) w += lw[ch]
        return w
    }

    private fun expanded(from: Int, to: Int): Int {
        var n = 0
        for (ch in from..to) if (!collapsed[ch]) n++
        return n
    }

    /** Scrolls by whole lanes so [cursor] shows within [avail] pixels, showing as many lanes as fit. */
    private fun place(avail: Int, cursor: Int) {
        scroll = scroll.coerceIn(0, channels - 1)
        val c = cursor.coerceIn(0, channels - 1)
        if (c < scroll) scroll = c
        while (scroll < c && span(scroll, c) > avail) scroll++
        while (scroll > 0 && span(scroll - 1, channels - 1) <= avail) scroll--
        first = scroll
        last = first
        while (last + 1 < channels && span(first, last + 1) <= avail) last++
    }

    /** Shares [spare] pixels among the expanded lanes of [from]..[to]; the leftmost take the odd pixels. */
    private fun widen(from: Int, to: Int, spare: Int) {
        val count = expanded(from, to)
        if (count == 0 || spare <= 0) return
        val each = spare / count
        var odd = spare % count
        for (ch in from..to) if (!collapsed[ch]) {
            lw[ch] += each + if (odd > 0) 1 else 0
            if (odd > 0) odd--
        }
    }

    /** The shown lane under canvas column [px], or -1. */
    fun laneAt(px: Int): Int {
        for (ch in first..last) if (px >= x[ch] && px < x[ch] + lw[ch]) return ch
        return -1
    }

    /** Top canvas row of visible grid row [visRow]. */
    fun rowTop(visRow: Int): Int = GRID_TOP + visRow * ROW

    /** The visible grid row under canvas row [py] (may be outside 0 until [rows]). */
    fun rowAt(py: Int): Int = (py - GRID_TOP).floorDiv(ROW)

    /** Left edge of the text of cursor field [field] in lane [ch]: note, sound, then type and value per effect column. */
    fun textX(ch: Int, field: Int): Int = x[ch] + MARGIN + when {
        field == 0 -> 0
        field == 1 -> 4 * CHAR
        field % 2 == 0 -> (7 + 4 * ((field - 2) / 2)) * CHAR
        else -> (8 + 4 * ((field - 2) / 2)) * CHAR
    }

    /** Characters cursor field [field] holds. */
    fun fieldChars(field: Int): Int = if (field == 0) 3 else if (field == 1) 2 else if (field % 2 == 0) 1 else 2

    /**
     * The cursor's box around [field]. Note and sound have a space either side: two pixels left of the text and three
     * right, as the mockup's cursor. An effect's type and value touch, so each box stops in the pixel between them.
     */
    fun fieldX(ch: Int, field: Int): Int = textX(ch, field) - if (field >= 2 && field % 2 == 1) 1 else 2
    fun fieldW(field: Int): Int = when {
        field < 2 -> fieldChars(field) * CHAR + 4
        field % 2 == 0 -> CHAR + 2
        else -> 2 * CHAR + 3
    }

    /**
     * The cursor field of lane [ch] under canvas column [px]. Boundaries fall halfway between fields, as the original
     * view's do: after 3.5 characters the sound, after 6.5 the effects. Within an effect column the type owns its own
     * glyph and the pixel after it, and the value the rest.
     */
    fun fieldAt(ch: Int, px: Int): Int {
        if (collapsed[ch]) return 0
        val d = px - x[ch] - MARGIN
        if (d < 3 * CHAR + CHAR / 2) return 0
        if (d < 6 * CHAR + CHAR / 2) return 1
        val into = d - (6 * CHAR + CHAR / 2)
        val k = (into / COLUMN).coerceIn(0, columns[ch] - 1)
        return if (into - COLUMN * k < CHAR / 2 + CHAR) 2 + 2 * k else 3 + 2 * k
    }

    companion object {
        /** The header strip, the lane headers under it, and where the first grid row starts. */
        const val HEADER = Cart.HEADER
        const val LANE_HEAD = 16
        const val GRID_TOP = HEADER + LANE_HEAD

        /** A grid row: the 7-pixel letters with one pixel above and below. */
        const val ROW = 9
        const val CHAR = CartFont.ADVANCE

        /** The row-number column left of the lanes. */
        const val RULER = 20

        /** Left margin of a lane's text. */
        const val MARGIN = 6

        /** A lane with one effect column (10 characters), each further column, and a collapsed lane (its note). */
        const val LANE = MARGIN + 10 * CHAR + 4
        const val COLUMN = 4 * CHAR
        const val COLLAPSED = MARGIN + 3 * CHAR + 6

        /** The inspector shows when this much is spare; given the choice it takes [INSPECTOR_WANT] before lanes widen. */
        const val INSPECTOR_MIN = 112
        const val INSPECTOR_WANT = 160
        const val LANE_BESIDE_INSPECTOR = 90

        /** Lanes that must still show beside the inspector when lanes scroll; fewer and the inspector gives way. */
        const val INSPECTOR_LANES = 6
    }
}
