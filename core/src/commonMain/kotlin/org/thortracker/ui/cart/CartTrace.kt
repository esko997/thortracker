package org.thortracker.ui.cart

/**
 * A recording cut into columns for drawing: the lowest and the highest frame of each column's share of it. It is cut
 * when the recording or the number of columns changes and kept, keyed on the recording's identity, so a frame that
 * changes nothing reads two small arrays and never the recording itself. Every chip that pictures a sample (a
 * thumbnail on its slot, a trace across its display) reads it through one of these; what a column looks like is the
 * chip's own.
 *
 * The frames are read through a [Frames], so a recording may be kept in whatever form its chip keeps it, signed or
 * unsigned. A recording with fewer frames than columns is stretched: its frames then take a column or more each.
 */
internal class CartTrace {
    /** How a chip's recording is read: its number of frames, and frame [i] as the chip counts its values. */
    interface Frames {
        fun size(data: Any): Int
        fun frame(data: Any, i: Int): Int
    }

    companion object {
        /** Frames kept as a list of whole numbers. */
        val LIST: Frames = object : Frames {
            override fun size(data: Any): Int = (data as List<*>).size

            @Suppress("UNCHECKED_CAST")
            override fun frame(data: Any, i: Int): Int = (data as List<Int>)[i]
        }

        /** Frames kept in an array of whole numbers. */
        val INTS: Frames = object : Frames {
            override fun size(data: Any): Int = (data as IntArray).size
            override fun frame(data: Any, i: Int): Int = (data as IntArray)[i]
        }

        /** [cut]'s [share]: a column reads the frames up to the next column's first. */
        const val UP_TO_NEXT = 0

        /** [cut]'s [share]: a column reads on to the next column's first frame too, so a trace that moves far between two columns stays unbroken. */
        const val INTO_NEXT = 1
    }

    private var from: Any? = null
    private var lo = IntArray(0)
    private var hi = IntArray(0)

    /** Columns the trace holds. */
    var size = 0
        private set

    /** How often a recording was read, for tests. */
    var builds = 0
        private set

    fun low(column: Int): Int = lo[column]
    fun high(column: Int): Int = hi[column]

    /**
     * Cuts [data] into [columns] columns unless it already has; returns true when it read the frames. A column's
     * [share] is [UP_TO_NEXT] or [INTO_NEXT]. Past [most] frames a column reads a stride of them instead of every one
     * (0: every one). Values are held within [floor]..[ceiling]. An empty recording gives every column [emptyLow] and
     * [emptyHigh].
     */
    fun cut(
        data: Any, frames: Frames, columns: Int, share: Int = UP_TO_NEXT, most: Int = 0,
        floor: Int = Int.MIN_VALUE, ceiling: Int = Int.MAX_VALUE, emptyLow: Int = 0, emptyHigh: Int = 0,
    ): Boolean {
        val c = columns.coerceAtLeast(0)
        if (data === from && c == size) return false
        from = data
        begin(c)
        builds++
        val n = frames.size(data)
        for (k in 0 until c) {
            if (n == 0) { lo[k] = emptyLow; hi[k] = emptyHigh; continue }
            val a = (k.toLong() * n / c).toInt().coerceIn(0, n - 1)
            val next = ((k + 1).toLong() * n / c).toInt()
            // The frames read: a..last, every step-th.
            val last = if (share == INTO_NEXT) maxOf(a, minOf(next, n - 1)) else next.coerceIn(a + 1, n) - 1
            val step = if (most > 0) maxOf(1, (last + 1 - a) / most) else 1
            var low = Int.MAX_VALUE
            var high = Int.MIN_VALUE
            var i = a
            while (i <= last) {
                val v = frames.frame(data, i).coerceIn(floor, ceiling)
                if (v < low) low = v
                if (v > high) high = v
                i += step
            }
            lo[k] = low
            hi[k] = high
        }
        return true
    }

    /** Makes room for [columns] columns that the caller fills with [put]: a trace of something that is not a stored recording. */
    fun begin(columns: Int) {
        val n = columns.coerceAtLeast(0)
        if (lo.size < n) { lo = IntArray(n); hi = IntArray(n) }
        size = n
    }

    /** Sets column [column] by hand, after [begin]; the trace is then no recording's until the next [cut]. */
    fun put(column: Int, low: Int, high: Int) {
        from = null
        lo[column] = low
        hi[column] = high
    }

    /** Forgets the recording, so the next [cut] reads it again. */
    fun forget() {
        from = null
    }
}
