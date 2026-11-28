package org.thortracker.ui.cart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.editor.PaneZoom
import org.thortracker.model.Cell
import org.thortracker.model.Pattern
import org.thortracker.ui.Align
import org.thortracker.ui.Face
import org.thortracker.ui.Surface

/**
 * The pattern strip the Song view and the Pattern inspector share: which pixels a note lights at each height and
 * scale. The canvas here is one physical pixel per canvas pixel, so the recorded rectangles are in canvas pixels.
 */
class CartSongStripTest {
    private class Recorder : Surface {
        val rects = ArrayList<IntArray>()
        override fun fillRect(l: Float, t: Float, r: Float, b: Float, color: Int) { rects += intArrayOf(l.toInt(), t.toInt(), (r - l).toInt(), (b - t).toInt(), color) }
        override fun fillRound(l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) = error("only rectangles")
        override fun strokeRect(l: Float, t: Float, r: Float, b: Float, color: Int, width: Float, radius: Float) = error("only rectangles")
        override fun line(x0: Float, y0: Float, x1: Float, y1: Float, color: Int, width: Float) = error("only rectangles")
        override fun fillCircle(cx: Float, cy: Float, radius: Float, color: Int) = error("only rectangles")
        override fun strokeCircle(cx: Float, cy: Float, radius: Float, color: Int, width: Float) = error("only rectangles")
        override fun polyline(xs: FloatArray, ys: FloatArray, count: Int, color: Int, width: Float) = error("only rectangles")
        override fun text(s: String, x: Float, top: Float, h: Float, color: Int, face: Face, bold: Boolean, size: Float, align: Align) = error("only rectangles")
        override fun textWidth(s: String, face: Face, bold: Boolean, size: Float) = 0f

        /** The colour on top at a pixel, or 0. */
        fun at(x: Int, y: Int): Int = rects.lastOrNull { x >= it[0] && x < it[0] + it[2] && y >= it[1] && y < it[1] + it[3] }?.get(4) ?: 0
    }

    /** A pattern of [channels] channels where channel c starts a note on each of [notes]`[c]`'s rows. */
    private fun pattern(channels: Int, length: Int = 64, notes: (Int) -> Set<Int>) =
        Pattern("P", List(channels) { ch -> List(64) { row -> if (row in notes(ch)) Cell(40, 1) else Cell.BLANK } }, length = length)

    private fun drawn(height: Int, scale: Int, pattern: Pattern, playRow: Int = -1, dim: Boolean = false, beats: Boolean = false): Recorder {
        val surface = Recorder()
        val p = Px(surface).also { it.begin(200, 100, PaneZoom.NORMAL, full = false, nowMs = 0) }
        assertEquals(1, p.k)
        CartStrip().also { it.height = height }.draw(p, X, Y, scale, pattern, playRow, dim, beats)
        return surface
    }

    /** The pixel rows of the strip where column [x] shows [colour]. */
    private fun rowsLit(s: Recorder, x: Int, colour: Int, height: Int) = (0 until height).filter { s.at(x, Y + it) == colour }

    @Test fun inALineOfTextTheBandsAreLaidOutAsThePatternInspectorHasThem() {
        // channels -> the pixel rows (of seven) channel 0's and the last channel's note light
        val expected = mapOf(
            1 to (listOf(2, 3, 4) to listOf(2, 3, 4)),
            2 to (listOf(1, 2) to listOf(4, 5)),
            3 to (listOf(1) to listOf(5)),
            4 to (listOf(0) to listOf(6)),
            7 to (listOf(0) to listOf(6)),
        )
        for ((channels, rows) in expected) {
            val s = drawn(7, 1, pattern(channels) { if (it == 0) setOf(3) else if (it == channels - 1) setOf(9) else emptySet() })
            if (channels > 1) {
                assertEquals("$channels channels, first", rows.first, rowsLit(s, X + 3, Cart.lane(0), 7))
                assertEquals("$channels channels, last", rows.second, rowsLit(s, X + 9, Cart.lane(channels - 1), 7))
            } else {
                assertEquals(rows.first, rowsLit(s, X + 3, Cart.lane(0), 7))
            }
            // Nothing is drawn outside the strip's box.
            assertTrue(s.rects.all { it[0] >= X && it[0] + it[2] <= X + 64 && it[1] >= Y && it[1] + it[3] <= Y + 7 })
        }
        // More channels than rows share them: nine channels in seven rows, the last one still on the last row.
        val nine = drawn(7, 1, pattern(9) { if (it == 8) setOf(5) else emptySet() })
        assertEquals(listOf(6), (0 until 7).filter { nine.at(X + 5, Y + it) == Cart.lane(6 * 9 / 7) })
    }

    @Test fun inTheSongViewsTallRowsFourChannelsGetTwoPixelsEach() {
        val s = drawn(11, 2, pattern(4) { setOf(it * 4) }, beats = true)
        for (ch in 0 until 4) assertEquals("channel $ch", listOf(ch * 3, ch * 3 + 1), rowsLit(s, X + ch * 8, Cart.lane(ch), 11))
        // The plate under the bands is as long as the pattern and shows between them.
        assertEquals(Cart.INK, s.at(X + 20, Y + 2))
        assertEquals(0, s.at(X + 128, Y + 2))
        // Three channels get three pixels each, six one each with gaps, twelve share the eleven rows.
        assertEquals(listOf(0, 1, 2), rowsLit(drawn(11, 1, pattern(3) { setOf(1) }), X + 1, Cart.lane(0), 11))
        assertEquals(listOf(10), rowsLit(drawn(11, 1, pattern(6) { setOf(1) }), X + 1, Cart.lane(5), 11))
        assertEquals(11, (0 until 11).count { drawn(11, 1, pattern(12) { setOf(1) }).at(X + 1, Y + it) != 0 })
    }

    @Test fun aWiderScaleKeepsRunsWholeUntilNotesCanStandApart() {
        val run = pattern(1) { setOf(4, 5, 6) }
        // Two pixels a row: the run is one bar. Three and more in the Song view: each note is followed by a gap.
        val two = drawn(11, 2, run, beats = true)
        assertTrue((8 until 14).all { two.at(X + it, Y + 5) == Cart.lane(0) })
        val four = drawn(11, 4, run, beats = true)
        assertEquals(listOf(true, true, true, false, true, true, true, false), (16 until 24).map { four.at(X + it, Y + 5) == Cart.lane(0) })
        // The inspector's strips never gap.
        val plain = drawn(7, 4, run)
        assertTrue((16 until 28).all { plain.at(X + it, Y + 3) == Cart.lane(0) })
    }

    @Test fun aShortPatternIsShortAndAParkedOneIsDimAndThePlayheadCrossesTheRow() {
        val short = drawn(11, 2, pattern(4, length = 24) { setOf(0, 30) }, playRow = 10, beats = true)
        assertTrue("nothing past the pattern's last row", short.rects.all { it[0] + it[2] <= X + 48 })
        for (y in -1..11) assertEquals(Cart.GOLD, short.at(X + 20, Y + y))
        assertTrue("no playhead when playback is elsewhere", drawn(11, 2, pattern(4) { setOf(0) }, beats = true).rects.none { it[4] == Cart.GOLD })
        val parked = drawn(11, 2, pattern(4) { setOf(0) }, dim = true, beats = true)
        assertTrue("a parked order's notes are not at full colour", parked.rects.none { it[4] == Cart.lane(0) })
        assertTrue(parked.at(X, Y) != 0 && parked.at(X, Y) != Cart.INK)
    }

    private companion object {
        const val X = 20
        const val Y = 30
    }
}
