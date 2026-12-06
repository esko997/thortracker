package org.thortracker.ui.cart

import org.thortracker.model.Pattern

/**
 * A pattern drawn as bands of lit pixels where notes start, one column per row: the arrangement at a glance. It is
 * the same picture wherever an order list appears, so the Pattern view's inspector (a text line tall) and the Song
 * view (its full-size home, with taller rows and wider columns) both draw it here, with the marks that go with it.
 *
 * Up to as many channels as [height] has pixel rows get a band each, as tall as fits with a gap between; more
 * channels share the rows there are. One instance belongs to one list: it remembers each pattern's bits.
 */
internal class CartStrip {
    /** Pixel rows a strip may use: 7 in a line of text, more in the Song view's tall rows. */
    var height = TEXT_HEIGHT
        set(value) {
            if (field == value) return
            field = value
            keys.clear()
            values.clear()
        }

    private val keys = ArrayList<Pattern>()
    private val values = ArrayList<LongArray>()

    /**
     * Draws [pattern] with its top-left at ([x], [y]), [scale] pixels per row. [playRow] at 0 or more adds the gold
     * playhead through the whole row of the list. [dim] is a parked order: there, but not played. [beats] (the Song
     * view) sets the bands on a dark plate, shades alternate bars of 16 rows and, from three pixels per row, leaves
     * a gap after every note so that a run reads as separate hits.
     */
    fun draw(p: Px, x: Int, y: Int, scale: Int, pattern: Pattern, playRow: Int, dim: Boolean = false, beats: Boolean = false) {
        val channels = pattern.tracks.size
        val rows = minOf(pattern.length, ROWS)
        if (channels == 0 || rows <= 0) return
        val bands = minOf(channels, height)
        val bits = bits(pattern, bands, rows)
        val gapless = bands * 2 - 1 > height
        val bandHeight = if (gapless) 1 else minOf((height - (bands - 1)) / bands, if (height <= TEXT_HEIGHT) (if (bands == 1) 3 else 2) else 4)
        val pitch = if (gapless) 1 else bandHeight + 1
        val top = y + (height - ((bands - 1) * pitch + bandHeight)) / 2
        val lit = if (beats && scale >= 3) scale - 1 else scale
        // In the Song view a strip is a dark plate as long as its pattern, so one order's bands never run into the next's.
        if (beats) p.rect(x, y, rows * scale, height, Cart.INK)
        for (b in 0 until bands) {
            val lane = (b * channels / bands).mod(LANES)
            val by = top + b * pitch
            p.rect(x, by, rows * scale, bandHeight, if (dim) DIM_FILL[lane] else FILL[lane])
            if (beats) {
                var bar = BAR
                while (bar < rows) {
                    p.rect(x + bar * scale, by, minOf(BAR, rows - bar) * scale, bandHeight, if (dim) DIM_FILL_ODD[lane] else FILL_ODD[lane])
                    bar += 2 * BAR
                }
            }
            val colour = if (dim) DIM_LIT[lane] else Cart.lane(lane)
            val mask = bits[b]
            var r = 0
            while (r < rows) {
                if (mask and (1L shl r) == 0L) { r++; continue }
                var end = r + 1
                if (lit == scale) while (end < rows && mask and (1L shl end) != 0L) end++
                p.rect(x + r * scale, by, (end - r - 1) * scale + lit, bandHeight, colour)
                r = end
            }
        }
        if (playRow in 0 until rows) p.rect(x + playRow * scale, y - 1, 1, height + 2, Cart.GOLD)
    }

    /** Per band of [pattern], a bit per row that starts a note. Patterns are immutable, so identity is the cache key. */
    private fun bits(pattern: Pattern, bands: Int, rows: Int): LongArray {
        for (i in keys.indices) if (keys[i] === pattern) return values[i]
        if (keys.size >= 512) { keys.clear(); values.clear() }
        val channels = pattern.tracks.size
        val out = LongArray(bands)
        for (ch in 0 until channels) {
            val track = pattern.tracks[ch]
            val band = ch * bands / channels
            for (r in 0 until minOf(rows, track.size)) if (track[r].note >= 0) out[band] = out[band] or (1L shl r)
        }
        keys += pattern
        values += out
        return out
    }

    companion object {
        /** The longest pattern: a strip is this many columns at one pixel per row. */
        const val ROWS = 64
        const val BAR = 16
        const val TEXT_HEIGHT = 7

        /** Width of [loopMark] and of the slot a list keeps for [pauseMark] (one character). */
        const val LOOP_WIDTH = 7

        private const val LANES = 8
        private val FILL_BY_THEME = Cart.themeTable { IntArray(LANES) { Cart.mix(Cart.NIGHT, Cart.lane(it), 0.2f) } }
        private val FILL_ODD_BY_THEME = Cart.themeTable { IntArray(LANES) { Cart.mix(Cart.NIGHT, Cart.lane(it), 0.3f) } }
        private val DIM_FILL_BY_THEME = Cart.themeTable { IntArray(LANES) { Cart.mix(Cart.NIGHT, Cart.lane(it), 0.1f) } }
        private val DIM_FILL_ODD_BY_THEME = Cart.themeTable { IntArray(LANES) { Cart.mix(Cart.NIGHT, Cart.lane(it), 0.15f) } }
        private val DIM_LIT_BY_THEME = Cart.themeTable { IntArray(LANES) { Cart.mix(Cart.NIGHT, Cart.lane(it), 0.42f) } }

        private val FILL: IntArray get() = FILL_BY_THEME[Cart.themeIndex]
        private val FILL_ODD: IntArray get() = FILL_ODD_BY_THEME[Cart.themeIndex]
        private val DIM_FILL: IntArray get() = DIM_FILL_BY_THEME[Cart.themeIndex]
        private val DIM_FILL_ODD: IntArray get() = DIM_FILL_ODD_BY_THEME[Cart.themeIndex]
        private val DIM_LIT: IntArray get() = DIM_LIT_BY_THEME[Cart.themeIndex]

        /** A returning arrow, 7 by 6: playback comes back to this order after the last one. */
        fun loopMark(p: Px, x: Int, y: Int, color: Int) {
            p.rect(x + 2, y, 1, 1, color)
            p.rect(x + 1, y + 1, 1, 1, color)
            p.rect(x, y + 2, 6, 1, color)
            p.rect(x + 1, y + 3, 1, 1, color); p.rect(x + 6, y + 3, 1, 2, color)
            p.rect(x + 2, y + 4, 1, 1, color)
            p.rect(x + 3, y + 5, 3, 1, color)
        }

        /** Two bars, a pause, in the place of one character: song playback skips this order. */
        fun pauseMark(p: Px, x: Int, y: Int, color: Int) {
            p.rect(x, y + 1, 1, 5, color)
            p.rect(x + 2, y + 1, 1, 5, color)
        }
    }
}
