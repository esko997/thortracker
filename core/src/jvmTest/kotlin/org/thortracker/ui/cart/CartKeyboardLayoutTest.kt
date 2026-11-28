package org.thortracker.ui.cart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.editor.ViewController
import org.thortracker.ui.cart.CartKeyboardLayout.Companion.BLACK
import org.thortracker.ui.cart.CartKeyboardLayout.Companion.CELLS
import org.thortracker.ui.cart.CartKeyboardLayout.Companion.EDGE
import org.thortracker.ui.cart.CartKeyboardLayout.Companion.LONGEST
import org.thortracker.ui.cart.CartKeyboardLayout.Companion.ROLL_LEAST
import org.thortracker.ui.cart.CartKeyboardLayout.Companion.STRIP_HEIGHT
import org.thortracker.ui.cart.CartKeyboardLayout.Companion.STRIP_TOP
import org.thortracker.ui.cart.CartKeyboardLayout.Companion.WHITE_INDEX
import org.thortracker.ui.cart.CartKeyboardLayout.Companion.WHITE_KEYS

/** The Cartridge Keyboard view's geometry on every canvas it is designed for. */
class CartKeyboardLayoutTest {
    private fun layout(width: Int, height: Int) = CartKeyboardLayout().also { it.layout(width, height - Cart.FOOTER) }

    @Test fun theKeysTakeTheWholeWidthInOneWholePixelWidthOnEveryCanvas() {
        for ((w, h) in CANVASES) {
            val lay = layout(w, h)
            val name = "$w x $h"
            // At least the original's key width: its fifteen white keys shared the pane less a small margin.
            assertTrue("$name: white keys are ${lay.white} wide", lay.white >= (w - 22) / WHITE_KEYS)
            assertTrue(name, lay.keysLeft >= EDGE + 2 && lay.keysRight <= w - EDGE - 2)
            assertTrue("$name: the cheeks are even", (w - lay.keysRight) - lay.keysLeft in 0..1)
            assertEquals(name, WHITE_KEYS * lay.white + 1, lay.keysRight - lay.keysLeft)
            for (k in 0 until ViewController.KEYS) if (BLACK[k]) {
                // A black key is centred on the ink line between its two white keys and about two thirds of one wide.
                val line = lay.keysLeft + WHITE_INDEX[k] * lay.white
                assertEquals("$name key $k", line, lay.keyX(k) + lay.keyW(k) / 2)
                assertEquals(1, lay.keyW(k) % 2)
                assertTrue("$name: black keys are ${lay.keyW(k)} of ${lay.white}", lay.keyW(k) * 100 >= lay.white * 60 && lay.keyW(k) < lay.white)
            }
            assertEquals("$name: black keys are six tenths of a key long", 0.6f, (lay.blackBottom - lay.keysTop).toFloat() / (lay.keysBottom - lay.keysTop), 0.01f)
        }
    }

    @Test fun everyPixelOfTheKeyboardBelongsToAKeyAndBlackKeysLieOnTop() {
        for ((w, h) in CANVASES) {
            val lay = layout(w, h)
            for (y in lay.keysTop until lay.keysBottom) for (x in lay.keysLeft until lay.keysRight) {
                assertTrue("$w x $h: no key at $x,$y", lay.keyAt(x, y) in 0 until ViewController.KEYS)
            }
            for (k in 0 until ViewController.KEYS) {
                val middle = lay.keyX(k) + lay.keyW(k) / 2
                assertEquals(k, lay.keyAt(middle, lay.keysTop + 2))
                assertEquals(k, lay.keyAt(lay.keyX(k), lay.keyBottom(k) - 1))
                if (BLACK[k]) assertEquals(k, lay.keyAt(lay.keyX(k) + lay.keyW(k) - 1, lay.keysTop))
                else assertEquals(k, lay.keyAt(lay.keyX(k) + lay.keyW(k) - 1, lay.keysBottom - 1))
                // Under a black key the white keys take over.
                if (BLACK[k]) assertTrue(!BLACK[lay.keyAt(middle, lay.blackBottom)])
            }
            assertEquals(-1, lay.keyAt(lay.keysLeft - 1, lay.keysTop + 5))
            assertEquals(-1, lay.keyAt(lay.keysRight, lay.keysTop + 5))
            assertEquals(-1, lay.keyAt(lay.keysLeft + 5, lay.keysTop - 1))
            assertEquals(-1, lay.keyAt(lay.keysLeft + 5, lay.keysBottom))
        }
    }

    @Test fun theSettingsFillTheStripInTheOriginalProportions() {
        for ((w, h) in CANVASES) {
            val lay = layout(w, h)
            assertEquals(EDGE, lay.cellX[0])
            assertEquals("$w x $h", w - EDGE, lay.cellX[CELLS - 1] + lay.cellW[CELLS - 1])
            for (i in 1 until CELLS) assertEquals(lay.cellX[i - 1] + lay.cellW[i - 1] + CartKeyboardLayout.CELL_GAP, lay.cellX[i])
            // Mode, channel, sound, octave, step: the sound is the widest, octave and step the narrowest and equal.
            assertTrue(lay.cellW[2] > lay.cellW[0] && lay.cellW[0] > lay.cellW[1] && lay.cellW[1] > lay.cellW[3])
            assertEquals(lay.cellW[3], lay.cellW[4])
            // Half a cell is what a finger aims at: never under 19 canvas pixels, the Brick's octave cell.
            assertTrue("$w x $h: the narrowest cell is ${lay.cellW[4]}", lay.cellW[4] >= 38)
        }
    }

    @Test fun rowsGoToTheKeysFirstAndToTheRollOnlyWhereKeysWouldBeOverlong() {
        // The three short canvases: no roll, and the keys start right under the strip.
        for ((w, h) in listOf(341 to 256, 426 to 266, 480 to 270)) {
            val lay = layout(w, h)
            assertEquals("$w x $h", 0, lay.rollRows)
            assertEquals(STRIP_TOP + STRIP_HEIGHT + CartKeyboardLayout.GAP, lay.frameTop)
            assertTrue("$w x $h: keys are ${lay.keysBottom - lay.keysTop} long", lay.keysBottom - lay.keysTop >= 180)
        }
        // The Thor's lower screen and the Deck at small text: the keys stay seven widths long, the rest is the roll.
        for ((w, h, rows) in listOf(Triple(413, 360, 10), Triple(640, 400, 3))) {
            val lay = layout(w, h)
            assertEquals("$w x $h", rows, lay.rollRows)
            assertTrue(lay.rollRows >= ROLL_LEAST)
            assertTrue(lay.rollTop + lay.rollHeight < lay.frameTop)
            val length = lay.keysBottom - lay.keysTop
            assertTrue("$w x $h: keys are $length long, ${lay.white} wide", length >= LONGEST * lay.white && length < LONGEST * lay.white + CartKeyboardLayout.ROLL_ROW)
        }
        for ((w, h) in CANVASES) {
            val lay = layout(w, h)
            assertEquals(h - Cart.FOOTER - CartKeyboardLayout.GAP, lay.frameTop + lay.frameHeight)
            assertEquals(lay.frameTop + 2 + CartKeyboardLayout.FELT, lay.keysTop)
        }
    }

    @Test fun aPaneSmallerThanAnyDesignedCanvasStillLaysOutInsideItself() {
        for ((w, h) in listOf(200 to 120, 96 to 64, 320 to 240, 20 to 20)) {
            val lay = layout(w, h)
            assertTrue(lay.white >= 2)
            assertTrue(lay.rollRows == 0)
            for (y in 0 until h) for (x in 0 until w) lay.keyAt(x, y)
        }
    }

    private companion object {
        val CANVASES = listOf(341 to 256, 426 to 266, 480 to 270, 413 to 360, 640 to 400)
    }
}
