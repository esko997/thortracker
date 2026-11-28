package org.thortracker.ui.cart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.ui.cart.CartPatternLayout.Companion.COLLAPSED
import org.thortracker.ui.cart.CartPatternLayout.Companion.GRID_TOP
import org.thortracker.ui.cart.CartPatternLayout.Companion.INSPECTOR_MIN
import org.thortracker.ui.cart.CartPatternLayout.Companion.LANE
import org.thortracker.ui.cart.CartPatternLayout.Companion.ROW
import org.thortracker.ui.cart.CartPatternLayout.Companion.RULER

/** The Cartridge Pattern view's geometry at each device canvas (see [CartCanvasTest] for where the sizes come from). */
class CartPatternLayoutTest {
    /** [width] by [height] is the whole canvas; the view ends where the footer starts. */
    private fun layout(width: Int, height: Int, channels: Int, cursor: Int = 0, multi: Boolean = false, set: CartPatternLayout.() -> Unit = {}) =
        CartPatternLayout().also {
            it.reserve(channels)
            for (ch in 0 until channels) { it.collapsed[ch] = false; it.columns[ch] = 1 }
            it.set()
            it.arrange(width, height - Cart.FOOTER, channels, cursor, multi)
        }

    private fun CartPatternLayout.widths() = (first..last).map { lw[it] }

    @Test fun theBrickGetsFourFullLanesAndTwentyThreeRows() {
        val l = layout(341, 256, 4)
        assertEquals(23, l.rows) // the mockup's count: (256 - 14 - 34) / 9
        assertFalse(l.inspector)
        assertEquals(listOf(81, 80, 80, 80), l.widths()) // the odd pixel goes to the first lane; the grid ends at the edge
        assertEquals(RULER, l.x[0])
        assertEquals(341, l.gridRight)
    }

    @Test fun widerCanvasesAddRowsThenTheInspectorThenWiderLanes() {
        // Deck: the spare 126 px are enough for the inspector, so the lanes stay at their natural width.
        layout(426, 266, 4).let {
            assertEquals(24, it.rows)
            assertTrue(it.inspector)
            assertEquals(List(4) { LANE }, it.widths())
            assertEquals(RULER + 4 * LANE, it.inspectorLeft)
            assertEquals(126, it.inspectorWidth)
        }
        // Thor top: the inspector takes the 160 px it wants and the lanes share the rest.
        layout(480, 270, 4).let {
            assertEquals(24, it.rows)
            assertEquals(List(4) { 75 }, it.widths())
            assertEquals(160, it.inspectorWidth)
        }
        // Thor bottom: narrow and tall. One pixel more than the inspector's minimum is spare.
        layout(413, 360, 4).let {
            assertEquals(34, it.rows)
            assertTrue(it.inspector)
            assertEquals(INSPECTOR_MIN + 1, it.inspectorWidth)
        }
        // Small text on the Deck: lanes stop widening at 90 and the inspector takes everything else.
        layout(640, 400, 4).let {
            assertEquals(39, it.rows)
            assertEquals(List(4) { 90 }, it.widths())
            assertEquals(640 - RULER - 360, it.inspectorWidth)
        }
        for ((w, h) in listOf(341 to 256, 426 to 266, 480 to 270, 413 to 360, 640 to 400)) {
            val l = layout(w, h, 4)
            assertEquals("$w wide: the grid and inspector fill the canvas", w, l.gridRight + l.inspectorWidth)
            assertTrue("$w x $h: the last row ends above the footer", GRID_TOP + l.rows * ROW <= h - Cart.FOOTER)
        }
    }

    @Test fun lanesThatDoNotFitScrollByWholeLanesToKeepTheCursorInView() {
        val l = layout(341, 256, 9, cursor = 0)
        assertEquals(0, l.first)
        assertEquals(3, l.last) // four 70 px lanes fit in 321; the 41 spare widen them so the grid ends at the edge
        assertEquals(341, l.gridRight)
        assertFalse(l.inspector)

        // Moving right scrolls only as far as needed, and the scroll position is kept between frames.
        l.arrange(341, 242, 9, 5, false)
        assertEquals(2, l.first)
        assertEquals(5, l.last)
        l.arrange(341, 242, 9, 3, false)
        assertEquals("a cursor still in view does not scroll", 2, l.first)
        l.arrange(341, 242, 9, 8, false)
        assertEquals(8, l.last)
        l.arrange(341, 242, 9, 0, false)
        assertEquals(0, l.first)

        // Scrolled lanes keep the inspector only while six of them still show beside it.
        assertFalse(layout(480, 270, 9).inspector)
        layout(640, 400, 9).let {
            assertTrue(it.inspector)
            assertEquals(7, it.last - it.first + 1)
            assertTrue(it.inspectorWidth >= INSPECTOR_MIN)
        }
    }

    @Test fun collapsedLanesStayNoteWideAndTheExpandedOnesTakeTheSpareWidth() {
        val l = layout(341, 256, 4) { collapsed[1] = true }
        assertEquals(COLLAPSED, l.lw[1])
        assertEquals(341 - RULER - COLLAPSED, l.lw[0] + l.lw[2] + l.lw[3])
        assertEquals(341, l.gridRight)
        assertFalse(l.inspector)
        assertEquals(0, l.fieldAt(1, l.x[1] + COLLAPSED - 1))

        // A second collapsed lane frees enough for the inspector, which then takes the room instead of the lanes.
        val two = layout(341, 256, 4) { collapsed[1] = true; collapsed[3] = true }
        assertTrue(two.inspector)
        assertEquals(listOf(LANE, COLLAPSED, LANE, COLLAPSED), two.widths())

        // Every lane collapsed: nothing stretches, and the inspector takes the room.
        val all = layout(341, 256, 4) { for (ch in 0 until 4) collapsed[ch] = true }
        assertEquals(List(4) { COLLAPSED }, all.widths())
        assertTrue(all.inspector)

        // Collapsing lanes brings more of a wide song into view.
        val wide = layout(341, 256, 9) { for (ch in 0 until 6) collapsed[ch] = true }
        assertTrue(wide.last - wide.first + 1 > 4)
    }

    @Test fun effectColumnsWidenALaneByFourCharactersEach() {
        val l = layout(640, 400, 3, multi = true) { columns[1] = 3 }
        assertEquals(l.natural(0) + 2 * 24, l.natural(1))
        assertTrue(l.lw[1] - l.lw[0] == 48)
    }

    @Test fun everyFieldIsFoundUnderItsOwnTextAndBoxesNeverCoverANeighbour() {
        val l = layout(640, 400, 2, multi = true) { columns[0] = 3 }
        for (field in 0 until 2 + 2 * 3) {
            val left = l.textX(0, field)
            val right = left + l.fieldChars(field) * 6 - 2
            assertEquals("left pixel of field $field", field, l.fieldAt(0, left))
            assertEquals("right pixel of field $field", field, l.fieldAt(0, right))
            // The cursor's box holds its own text and none of the next field's.
            assertTrue(l.fieldX(0, field) <= left)
            assertTrue(l.fieldX(0, field) + l.fieldW(field) > right)
            if (field + 1 < 8) assertTrue("box of $field ends before the text of ${field + 1}", l.fieldX(0, field) + l.fieldW(field) <= l.textX(0, field + 1))
        }
        // One effect column: everything right of the type is the value, as in the original.
        assertEquals(3, l.fieldAt(1, l.x[1] + l.lw[1] - 1))
        assertEquals(0, l.fieldAt(1, l.x[1]))
    }

    @Test fun lanesAndRowsAreFoundFromCanvasPixels() {
        val l = layout(341, 256, 4)
        assertEquals(-1, l.laneAt(RULER - 1))
        assertEquals(0, l.laneAt(RULER))
        assertEquals(0, l.laneAt(RULER + 80))
        assertEquals(1, l.laneAt(RULER + 81))
        assertEquals(3, l.laneAt(340))
        assertEquals(-1, l.laneAt(341))
        assertEquals(0, l.rowAt(GRID_TOP))
        assertEquals(0, l.rowAt(GRID_TOP + ROW - 1))
        assertEquals(1, l.rowAt(GRID_TOP + ROW))
        assertEquals(-1, l.rowAt(GRID_TOP - 1))
    }
}
