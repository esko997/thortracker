package org.thortracker.ui.cart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.ui.cart.CartSongLayout.Companion.BOX
import org.thortracker.ui.cart.CartSongLayout.Companion.HEAD
import org.thortracker.ui.cart.CartSongLayout.Companion.LINE
import org.thortracker.ui.cart.CartSongLayout.Companion.NAME_CHARS
import org.thortracker.ui.cart.CartSongLayout.Companion.NAME_X
import org.thortracker.ui.cart.CartSongLayout.Companion.ROOMY
import org.thortracker.ui.cart.CartSongLayout.Companion.SETTING

/** The Cartridge Song view's geometry on every device canvas, for the fewest and the most settings a chip has. */
class CartSongLayoutTest {
    /** Canvas width and the row its footer starts at: Brick, Deck, Thor top, Thor bottom, Deck one step out, half a Thor top. */
    private val canvases = listOf(341 to 242, 426 to 252, 480 to 256, 413 to 346, 640 to 386, 320 to 346)

    private fun layout(w: Int, bottom: Int, settings: Int = 5, orders: Int = 5) =
        CartSongLayout().also { it.arrange(w, bottom, settings, 13, orders) }

    @Test fun thePartsStackWithoutOverlappingOnEveryCanvas() {
        for ((w, bottom) in canvases) for (settings in 5..12) for (orders in listOf(1, 5, 40)) {
            val l = layout(w, bottom, settings, orders)
            val where = "$w x $bottom, $settings settings, $orders orders"
            assertTrue(where, l.settingTop(0) > CartSongLayout.HEADER)
            assertTrue("$where: the heading is under the last setting", l.headTop >= l.settingTop(settings - 1) + l.line)
            assertEquals(where, l.headTop + HEAD + 1, l.listTop)
            assertTrue("$where: the rows end above the box", l.rowTop(l.rows) <= l.listBottom && l.listBottom < l.boxTop)
            assertTrue("$where: the box ends above the footer", l.boxTop + BOX < bottom)
            assertTrue("$where: the song shows whole, or at least five orders of it", l.rows >= minOf(5, orders))
            assertTrue("$where: the strip is on the canvas", l.stripLeft > NAME_X && l.stripLeft + CartStrip.ROWS * l.stripScale < w)
            assertTrue("$where: the name keeps its letters", l.nameRight - NAME_X >= NAME_CHARS * CartFont.ADVANCE - 1)
            assertTrue("$where: the loop mark sits between name and strip", l.loopX > l.nameRight && l.loopX + CartStrip.LOOP_WIDTH < l.stripLeft)
            assertEquals(where, l.pitch - 2, l.stripHeight)
            assertEquals(where, 0, l.rowAt(l.rowTop(0)))
            assertEquals(where, l.rows - 1, l.rowAt(l.rowTop(l.rows) - 1))
        }
    }

    @Test fun extraWidthGoesToTheStripsFirst() {
        assertEquals(listOf(2, 3, 4, 3, 4, 2), canvases.map { (w, bottom) -> layout(w, bottom).stripScale })
        // A strip is never wider than four pixels a row; the names take what is left.
        assertEquals(4, layout(900, 400).stripScale)
        // Below every device's canvas the strips still show, at a pixel a row.
        assertEquals(1, layout(280, 300).stripScale)
    }

    @Test fun extraHeightGoesToMoreOrders() {
        assertEquals(listOf(9, 10, 10, 17, 20, 17), canvases.map { (w, bottom) -> layout(w, bottom, orders = 40).rows })
        for ((w, bottom) in canvases) for (orders in listOf(5, 40)) assertEquals(ROOMY, layout(w, bottom, orders = orders).pitch)
        // The setting lines take their extra pixel unless it hides an order: a long song on the Deck gets the row.
        for ((w, bottom) in canvases) assertEquals(SETTING, layout(w, bottom, orders = 5).line)
        assertEquals(listOf(SETTING, LINE, SETTING, SETTING, SETTING, SETTING), canvases.map { (w, bottom) -> layout(w, bottom, orders = 40).line })
        assertEquals(9, layout(426, 252, orders = 9).rows)
        assertEquals(SETTING, layout(426, 252, orders = 9).line)
    }

    @Test fun aChipWithManySettingsOnTheBrickKeepsTheListUsable() {
        // Twelve settings (the YM2151): the lines close up, and a long song gets rows a text line tall.
        val long = layout(341, 242, settings = 12, orders = 40)
        assertEquals(LINE, long.line)
        assertEquals(LINE, long.pitch)
        assertTrue(long.rows >= 6)
        // A song short enough to show whole keeps the tall rows and their two-pixel bands.
        val short = layout(341, 242, settings = 12, orders = 4)
        assertEquals(ROOMY, short.pitch)
        assertTrue(short.rows >= 4)
        // On a tall canvas nothing has to give.
        val tall = layout(413, 346, settings = 12, orders = 40)
        assertEquals(ROOMY, tall.pitch)
        assertTrue(tall.rows >= 10)
    }
}
