package org.thortracker.system.fm

import org.thortracker.system.panel.FocusMap
import org.thortracker.system.panel.SoundFaceBinding
import org.thortracker.system.panel.SoundFocus

/**
 * The focus maps ([FocusMap]) of the FM family's instrument faces that share the YM2151's layout: the OPN family,
 * the OPL3 and the Mega Drive. Each face is built once, at start-up, from these two shapes:
 *
 * - a Sound face: the name and the Sound / Advanced tab across the header, the slot strip, then the chip's controls
 *   in one or more rows under its display, each as wide as it is drawn;
 * - an Advanced face: the mode tab, the strip (field 0), then two columns, the head rows (name, Listen channel, type)
 *   and the page tabs on the left and the page's settings on the right, or the settings under the tabs on the left
 *   where the display takes the right. A register grid's rows have one cell per operator, side by side.
 *
 * Rows count lines of elements, not pixels: the row of operator numbers over a grid takes no line, so every line of
 * the right column stays level with a line of the left one and Up and Down never cross over to the other column
 * where one of its own lies as near.
 */
internal object FmFocus {
    /** Where the header's name ends and the Sound / Advanced tab begins, as [org.thortracker.ui.cart.CartSound] draws them. */
    const val HEADER = 70

    /** The operators of a grid row. */
    const val OPERATORS = 4

    /** A grid's label takes this share (per thousand) of its column, before the first cell. */
    private const val LABEL = 100

    /**
     * A Sound face: the name and the mode tab across the header, the strip, then the controls (fields 2 on) in rows,
     * each row given as the right edges of its controls in hundredths of the width.
     */
    fun sound(vararg rows: IntArray): FocusMap {
        val b = FocusMap.Builder()
            .at(SoundFocus.key(1), 0, 0, HEADER).at(SoundFocus.key(-1), 0, HEADER, FocusMap.WIDTH)
            .at(SoundFocus.key(SoundFaceBinding.STRIP), 1, 0, FocusMap.WIDTH, selector = true)
        var field = 2
        for (r in rows.indices) {
            var left = 0
            for (right in rows[r]) {
                b.at(SoundFocus.key(field++), 2 + r, left, right)
                left = right
            }
        }
        return b.build()
    }

    /** The right edges of [shares] laid side by side across the width, as a Sound face's controls share a row. */
    fun edges(vararg shares: Int): IntArray {
        var total = 0
        for (s in shares) total += s
        var sum = 0
        return IntArray(shares.size) { i ->
            sum += shares[i]
            if (i == shares.size - 1) FocusMap.WIDTH else sum * FocusMap.WIDTH / total
        }
    }

    /**
     * An Advanced face, built top to bottom: the left column runs from the left edge to [split], the right column on
     * from there. The mode tab and the strip (field 0) come first on every face.
     */
    class Advanced(private val split: Int) {
        private val b = FocusMap.Builder()
            .at(SoundFocus.key(-1), 0, HEADER, FocusMap.WIDTH)
            .at(SoundFocus.key(0), 1, 0, FocusMap.WIDTH, selector = true)
        private var leftLine = 2
        private var rightLine = 2
        private var tabs = -1
        private var tabsLine = -1

        /** A row of the left column. */
        fun left(field: Int): Advanced {
            b.at(SoundFocus.key(field), leftLine++, 0, split)
            return this
        }

        /** A row of the right column. */
        fun right(field: Int): Advanced {
            b.at(SoundFocus.key(field), rightLine++, split, FocusMap.WIDTH)
            return this
        }

        /** A grid row of the left column: one cell per operator. */
        fun leftGrid(field: Int): Advanced {
            cells(field, leftLine++, 0, split)
            return this
        }

        /** A grid row of the right column: one cell per operator. */
        fun rightGrid(field: Int): Advanced {
            cells(field, rightLine++, split, FocusMap.WIDTH)
            return this
        }

        /**
         * The page tabs, next in the left column, standing (with the display under them) beside whatever the right
         * column holds below them; a selector, whose Left and Right the face uses to pick the page first.
         */
        fun tabs(field: Int): Advanced {
            tabs = field
            tabsLine = leftLine++
            return this
        }

        /** The page tabs as a plain row of the left column, the page's settings going on under them. */
        fun tabsRow(field: Int): Advanced {
            b.at(SoundFocus.key(field), leftLine++, 0, split, selector = true)
            return this
        }

        private fun cells(field: Int, line: Int, from: Int, to: Int) {
            val w = to - from
            var left = from
            for (op in 0 until OPERATORS) {
                val right = if (op == OPERATORS - 1) to else from + w * (LABEL + (1000 - LABEL) * (op + 1) / OPERATORS) / 1000
                b.at(SoundFocus.key(field, op), line, left, right)
                left = right
            }
        }

        fun build(): FocusMap {
            if (tabs >= 0) b.at(SoundFocus.key(tabs), tabsLine, 0, split, rows = maxOf(1, rightLine - tabsLine), selector = true)
            return b.build()
        }
    }
}
