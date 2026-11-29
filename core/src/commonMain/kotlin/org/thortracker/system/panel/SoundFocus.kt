package org.thortracker.system.panel

/**
 * Where the focusable things of one instrument face stand on screen, as a logical grid rather than pixels: rows
 * count down from the header (header, instrument strip, the chip's display and controls, lists), columns run across
 * in hundredths of the width ([WIDTH]). An element may span several rows (a column beside a list) or the whole
 * width (the strip). Each element has a key (see [SoundFocus.key]) that the face maps to its own cursor state.
 *
 * A face builds its maps once, at start-up, and keeps them: nothing here is rebuilt or allocated per frame or per
 * press. Both looks share the controller, so a map follows the Cartridge layout, which the classic looks follow in
 * order if not in shape.
 */
internal class FocusMap private constructor(
    private val keys: IntArray,
    private val left: IntArray,
    private val right: IntArray,
    private val top: IntArray,
    private val bottom: IntArray,
    private val selector: BooleanArray,
) {
    val size: Int get() = keys.size

    fun key(i: Int): Int = keys[i]

    fun indexOf(key: Int): Int {
        for (i in keys.indices) if (keys[i] == key) return i
        return -1
    }

    /** Whether the element at [i] is a selector: Left and Right step what it selects (an instrument, a bank, a page). */
    fun selector(i: Int): Boolean = selector[i]

    /** The middle column of element [i]: where a sideways move puts the remembered column. */
    fun center(i: Int): Int = (left[i] + right[i]) / 2

    /**
     * The element one step from [from] in the direction pressed ([dx] or [dy]: Up is dy = 1), or -1 when nothing lies
     * that way. Up and Down go to the nearest row of elements above or below, landing on the element nearest
     * [column]; Left and Right go to the nearest element beside [from] that shares one of its rows, and the one level
     * with its top when several do.
     */
    fun next(from: Int, dx: Int, dy: Int, column: Int): Int {
        var best = -1
        var bestGap = Int.MAX_VALUE
        var bestNear = Int.MAX_VALUE
        for (j in keys.indices) {
            if (j == from) continue
            val gap: Int
            val near: Int
            if (dy != 0) {
                gap = if (dy > 0) top[from] - bottom[j] else top[j] - bottom[from]
                near = distance(j, column)
            } else {
                if (top[j] >= bottom[from] || bottom[j] <= top[from]) continue
                gap = if (dx > 0) left[j] - right[from] else left[from] - right[j]
                near = kotlin.math.abs(top[j] - top[from])
            }
            if (gap < 0) continue
            if (gap < bestGap || (gap == bestGap && near < bestNear)) {
                best = j; bestGap = gap; bestNear = near
            }
        }
        return best
    }

    private fun distance(i: Int, column: Int): Int = when {
        column < left[i] -> left[i] - column
        column >= right[i] -> column - right[i] + 1
        else -> 0
    }

    /** Collects a face's elements, in any order; [build] fixes them. */
    class Builder {
        private var n = 0
        private var keys = IntArray(16)
        private var left = IntArray(16)
        private var right = IntArray(16)
        private var top = IntArray(16)
        private var bottom = IntArray(16)
        private var selector = BooleanArray(16)

        /**
         * Element [key] on row [row] (and [rows] rows down), from column [from] to before column [to].
         * [selector] marks an element whose Left and Right step a selection before they move off its ends.
         */
        fun at(key: Int, row: Int, from: Int, to: Int, rows: Int = 1, selector: Boolean = false): Builder {
            require(from < to && rows >= 1)
            if (n == keys.size) grow()
            keys[n] = key; left[n] = from; right[n] = to; top[n] = row; bottom[n] = row + rows; this.selector[n] = selector
            n++
            return this
        }

        /** [count] elements side by side on [row] from column [from] to [to], keys [first] then every [step]. */
        fun across(first: Int, step: Int, count: Int, row: Int, from: Int = 0, to: Int = WIDTH): Builder {
            for (i in 0 until count) at(first + i * step, row, from + (to - from) * i / count, from + (to - from) * (i + 1) / count)
            return this
        }

        private fun grow() {
            keys = keys.copyOf(n * 2); left = left.copyOf(n * 2); right = right.copyOf(n * 2)
            top = top.copyOf(n * 2); bottom = bottom.copyOf(n * 2); selector = selector.copyOf(n * 2)
        }

        fun build(): FocusMap = FocusMap(keys.copyOf(n), left.copyOf(n), right.copyOf(n), top.copyOf(n), bottom.copyOf(n), selector.copyOf(n))
    }

    companion object {
        /** The logical width of a face: columns are hundredths of it. */
        const val WIDTH = 100
    }
}

/**
 * The D-pad follows the screen: one navigation for every instrument face that has a [FocusMap]. Up and Down move
 * between bands, Left and Right within one and off its ends to whatever stands beside it. Vertical moves keep a
 * remembered column (in [MusicalPanelState]), so passing through the strip or a bank row and back lands where the
 * cursor started; a sideways move sets the column to the new element's middle. Stepping a selector (the strip, bank
 * and page tabs) leaves the column alone: what it selects is not where the cursor is going.
 */
internal object SoundFocus {
    /** No element lies in the direction pressed. */
    const val NONE = Int.MIN_VALUE

    /** The key of an element: a face's field, and [sub] (0..7) for a cell of a row (an operator of a grid row). */
    fun key(field: Int, sub: Int = 0): Int = field * 8 + sub

    fun field(key: Int): Int = key shr 3

    fun sub(key: Int): Int = key and 7

    /**
     * The key one step from [key] in the direction pressed, remembering the column in [panel], or [NONE] when the
     * cursor is at that edge of the face. A [key] the map does not hold stays put ([NONE]).
     */
    fun move(map: FocusMap, panel: MusicalPanelState, key: Int, dx: Int, dy: Int): Int {
        val i = map.indexOf(key)
        if (i < 0) return NONE
        val column = if (panel.columnKey == key && panel.column >= 0) panel.column else map.center(i)
        val j = map.next(i, dx, dy, column)
        if (j < 0) {
            panel.column = column; panel.columnKey = key
            return NONE
        }
        panel.column = if (dy != 0) column else map.center(j)
        panel.columnKey = map.key(j)
        return map.key(j)
    }

    /** Forgets the remembered column: the cursor was put somewhere by touch, a page or a face switch. */
    fun forget(panel: MusicalPanelState) {
        panel.columnKey = NONE
    }
}
