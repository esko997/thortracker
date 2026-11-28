package org.thortracker.ui.cart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewController
import org.thortracker.model.PhraseMotion
import org.thortracker.model.PhraseRhythm
import org.thortracker.model.Scale
import org.thortracker.model.ScaleKind
import org.thortracker.model.TonalGuide
import org.thortracker.ui.RasterSurface
import org.thortracker.ui.cart.CartSketchLayout.Companion.CELLS
import org.thortracker.ui.cart.CartSketchLayout.Companion.CHIP
import org.thortracker.ui.cart.CartSketchLayout.Companion.CHORD_LEAST
import org.thortracker.ui.cart.CartSketchLayout.Companion.CHORD_MOST
import org.thortracker.ui.cart.CartSketchLayout.Companion.DIAL_LEAST
import org.thortracker.ui.cart.CartSketchLayout.Companion.EDGE
import org.thortracker.ui.cart.CartSketchLayout.Companion.INFO_LEAST
import org.thortracker.ui.cart.CartSketchLayout.Companion.PAD_GAP
import org.thortracker.ui.cart.CartSketchLayout.Companion.STRIP_HEIGHT
import org.thortracker.ui.cart.CartSketchLayout.Companion.STRIP_TOP
import org.thortracker.ui.cart.CartSketchLayout.Companion.TAB
import org.thortracker.ui.cart.CartSketchLayout.Companion.TONE_LEAST
import org.thortracker.ui.cart.CartSketchLayout.Companion.TONE_MOST
import org.thortracker.ui.cart.CartSketchLayout.Companion.WIRES

/** The Cartridge Sketch view's geometry on every canvas it is designed for. */
class CartSketchLayoutTest {
    private fun layout(width: Int, height: Int, circle: Boolean = false, chords: Int = 7, tones: Int = 7, steps: Int = 8) =
        CartSketchLayout().also { it.layout(width, height - Cart.FOOTER, circle, chords, tones, steps) }

    @Test fun theSettingsFillTheWidthAndEveryCellHoldsItsLabelValueAndArrows() {
        for ((w, h) in CANVASES) {
            val lay = layout(w, h)
            assertEquals(EDGE, lay.cellX[0])
            assertEquals("$w x $h", w - EDGE, lay.cellX[CELLS - 1] + lay.cellW[CELLS - 1])
            for (i in 1 until CELLS) assertEquals(lay.cellX[i - 1] + lay.cellW[i - 1] + 2, lay.cellX[i])
            // Root: two letters between its arrows. Octave: one. Chords: "TRIADS" or "CIRCLE". Channel: seven letters.
            assertTrue(lay.cellW[CartSketchLayout.ROOT] >= 11 + CartSketchPainter.ARROWS)
            assertTrue(lay.cellW[CartSketchLayout.OCTAVE] >= 5 + CartSketchPainter.ARROWS)
            assertTrue(lay.cellW[CartSketchLayout.CHORDS] >= 35 + 10)
            assertTrue(lay.cellW[CartSketchLayout.CHANNEL] >= 41 + CartSketchPainter.ARROWS)
            // The scale always holds ten letters, the longest of the short names.
            assertTrue("$w x $h", lay.cellW[CartSketchLayout.SCALE] >= 59 + CartSketchPainter.ARROWS)
        }
        // Past the smallest canvas the scale's whole name stands: "PHRYGIAN DOMINANT" is 17 letters.
        for ((w, h) in CANVASES.drop(1)) assertTrue("$w", layout(w, h).cellW[CartSketchLayout.SCALE] >= 17 * 6 - 1 + CartSketchPainter.ARROWS)
    }

    @Test fun theRowsRunInTheOrderTheDPadWalksThemAndNothingOverlaps() {
        for ((w, h) in CANVASES) for (circle in listOf(false, true)) for (tones in listOf(5, 7, 12)) for (steps in listOf(4, 8, 16)) {
            val lay = layout(w, h, circle, if (tones == 12) 0 else tones, tones, steps)
            val name = "$w x $h circle=$circle tones=$tones steps=$steps"
            val bottom = h - Cart.FOOTER
            assertEquals(STRIP_TOP + STRIP_HEIGHT + 3, lay.frameTop)
            assertTrue(name, lay.chordTop >= lay.frameTop + 4)
            if (!circle) {
                assertEquals(name, lay.chordTop + lay.chordHeight, lay.wireTop)
                assertEquals(name, lay.wireTop + WIRES, lay.toneTop)
            }
            assertEquals(name, lay.frameTop + lay.frameHeight - 4, lay.toneTop + lay.toneHeight)
            assertEquals(name, lay.frameTop + lay.frameHeight + 2, lay.rollTop)
            assertTrue(name, lay.pitchTop > lay.rollTop + 2)
            assertTrue(name, lay.namesY >= lay.pitchTop + lay.pitchRows + 2)
            val last = if (lay.ruler) lay.rulerY else lay.namesY
            assertTrue(name, last + 7 < lay.rollTop + lay.rollHeight - 2)
            assertTrue(name, lay.rollTop + lay.rollHeight + 2 <= lay.recipeY)
            assertTrue(name, lay.recipeY + CHIP + 2 <= lay.actionsY)
            assertTrue(name, lay.actionsY + CHIP + 3 <= lay.wordsY)
            assertTrue(name, lay.wordsY + 8 <= bottom)
        }
    }

    @Test fun thePadsStandInsideTheFrameWithADarkGapForTheCursorBetweenThem() {
        for ((w, h) in CANVASES) for (chords in listOf(2, 3, 6, 7, 12)) for (tones in listOf(5, 6, 7, 12)) {
            val lay = layout(w, h, chords = chords, tones = tones)
            val name = "$w x $h chords=$chords tones=$tones"
            assertEquals(name, maxOf(chords, 7), lay.chordColumns)
            assertTrue(name, lay.chordX(0) >= EDGE + 4 && lay.chordX(lay.chordColumns - 1) + lay.chordW <= w - EDGE - 4)
            assertTrue(name, lay.toneX(0) >= EDGE + 4 && lay.toneX(tones - 1) + lay.toneW <= w - EDGE - 4)
            assertEquals(PAD_GAP, lay.chordX(1) - (lay.chordX(0) + lay.chordW))
            assertEquals(PAD_GAP, lay.toneX(1) - (lay.toneX(0) + lay.toneW))
            // Each row is centred: what does not divide is shared between the two ends.
            assertTrue(name, (lay.toneX(0) - (EDGE + 4)) - (w - EDGE - 4 - lay.toneX(tones - 1) - lay.toneW) in -1..1)
            assertTrue(name, (lay.chordX(0) - (EDGE + 4)) - (w - EDGE - 4 - lay.chordX(lay.chordColumns - 1) - lay.chordW) in -1..1)
            // A bar holds a note's name without its octave even when the key has twelve of them.
            assertTrue("$name: bars are ${lay.toneW} wide", lay.toneW >= 11 + 4)
            // Seven plates hold a degree and a chord's name on one line.
            if (chords <= 7) assertTrue(name, lay.chordW >= 23 + 4 + 11 + 6)
        }
    }

    @Test fun rowsBeyondTheSmallestCanvasGoToThePadsUntilTheyAreFullSizeAndThenToTheRoll() {
        val brick = layout(341, 256)
        assertEquals(CHORD_LEAST, brick.chordHeight)
        assertEquals(TONE_LEAST, brick.toneHeight)
        // Two pixel rows a semitone for sixteen semitones, three for an octave less a tone.
        assertTrue("the Brick's roll has ${brick.pitchRows} rows", brick.pitchRows >= 32)
        assertTrue(brick.caption && brick.ruler)
        var before = brick
        for ((w, h) in listOf(426 to 266, 480 to 270, 413 to 360, 640 to 400)) {
            val lay = layout(w, h)
            assertTrue("$w x $h", lay.chordHeight in CHORD_LEAST..CHORD_MOST && lay.toneHeight in TONE_LEAST..TONE_MOST)
            if (h > 270) {
                assertTrue("$w x $h", lay.chordHeight > before.chordHeight || lay.chordHeight == CHORD_MOST)
                assertTrue("$w x $h", lay.toneHeight > before.toneHeight || lay.toneHeight == TONE_MOST)
                assertTrue("$w x $h", lay.pitchRows > before.pitchRows)
            }
            assertTrue(lay.caption && lay.ruler)
            before = lay
        }
        val tall = layout(640, 400)
        assertEquals(CHORD_MOST, tall.chordHeight)
        assertEquals(TONE_MOST, tall.toneHeight)
    }

    @Test fun theDialIsLargeEnoughToLetterBothRingsAndLeavesRoomForItsReadoutAndTheBars() {
        for ((w, h) in CANVASES) for (tones in listOf(5, 7, 12)) {
            val lay = layout(w, h, circle = true, chords = 7, tones = tones)
            val name = "$w x $h tones=$tones"
            assertTrue("$name: frame ${lay.frameHeight}", lay.frameHeight >= DIAL_LEAST)
            assertTrue(name, lay.dialR >= 45)
            // The inner ring's two-letter names need its middle 24 pixels out; the outer ring's a line's height more.
            assertTrue(name, (lay.dialHub + lay.dialSplit) / 2 >= 24)
            assertTrue(name, lay.dialR - lay.dialSplit >= 13 && lay.dialSplit - lay.dialHub >= 13)
            assertTrue(name, lay.dialX - lay.dialR >= EDGE + 3 && lay.dialY - lay.dialR >= lay.frameTop + 3)
            assertTrue(name, lay.dialY + lay.dialR <= lay.frameTop + lay.frameHeight - 3)
            assertTrue(name, lay.infoLeft > lay.dialX + lay.dialR + 4)
            assertTrue("$name: readout ${lay.infoWidth}", lay.infoWidth >= INFO_LEAST)
            // A title, four lines and the three buttons.
            assertTrue("$name: readout rows ${lay.infoRows}", lay.infoRows >= 55)
            assertTrue(name, lay.toneX(0) >= lay.infoLeft && lay.toneX(tones - 1) + lay.toneW <= w - EDGE - 4)
            assertTrue("$name: bars are ${lay.toneW} wide", lay.toneW >= 11 + 2)
            assertTrue(name, lay.toneHeight >= TONE_LEAST - TAB)
            // The roll keeps its picture and its names; on the small canvases the ruler line goes first.
            assertTrue("$name: roll rows ${lay.pitchRows}", lay.pitchRows >= 24)
            if (h >= 360) assertTrue(name, lay.ruler && lay.caption)
        }
        assertFalse(layout(341, 256, circle = true).ruler)
        assertTrue(layout(341, 256, circle = true).caption)
        assertEquals(0, layout(341, 256).dialR)
    }

    @Test fun aColumnOfTheRollIsWideEnoughForANotesNameAtEveryLength() {
        for ((w, h) in CANVASES) for (steps in 4..16) {
            val lay = layout(w, h, steps = steps)
            assertTrue("$w x $h, $steps rows: columns ${lay.colW}", lay.colW >= 17 + 2)
            assertTrue(lay.colsLeft + steps * lay.colW <= w - EDGE - 2)
            assertTrue(lay.colsLeft + (steps + 1) * lay.colW > w - EDGE - 2 - steps)
        }
    }

    @Test fun everyPixelOfADialCellIsTheKeyATouchThereFindsAndEachNameStandsInItsOwnCell() {
        for (radius in listOf(45, 52, 71)) {
            val dial = CartSketchDial().also { it.shape(radius, radius * 31 / 45, radius * 17 / 45) }
            val surface = RasterSurface(400, 300)
            val p = Px(surface).also { it.begin(400, 300, PaneZoom.NORMAL, full = false, nowMs = 0) }
            assertEquals(1, p.k)
            val cx = 150
            val cy = 120
            dial.disc(p, cx, cy, Cart.INK)
            dial.fill(p, cx, cy, CartSketchDial.RIM, Cart.SLATE)
            dial.fill(p, cx, cy, CartSketchDial.HUB, Cart.NIGHT)
            for (key in 0 until CartSketchDial.KEYS) dial.fill(p, cx, cy, key, 0xFF000100.toInt() + key)
            val sizes = IntArray(CartSketchDial.KEYS)
            for (y in 0 until 300) for (x in 0 until 400) {
                val colour = surface.image.getRGB(x, y)
                val dx = x - cx
                val dy = y - cy
                val far = dx * dx + dy * dy
                if (far > (radius + 1) * (radius + 1)) { assertEquals("radius $radius: outside at $dx,$dy", 0, colour ushr 24); continue }
                if (colour ushr 24 == 0) continue
                val key = colour - 0xFF000100.toInt()
                if (key !in 0 until CartSketchDial.KEYS) continue
                sizes[key]++
                assertEquals("radius $radius at $dx,$dy", key, dial.keyAt(dx, dy))
            }
            for (key in 0 until CartSketchDial.KEYS) {
                assertEquals("radius $radius: the name of key $key", key, dial.keyAt(dial.labelX[key], dial.labelY[key]))
                assertEquals(0xFF000100.toInt() + key, surface.image.getRGB(cx + dial.labelX[key], cy + dial.labelY[key]))
                // The twelve cells of a ring are the same wedge turned: none is much larger than another.
                assertTrue("radius $radius: cell $key has ${sizes[key]} pixels", sizes[key] * 10 >= sizes[key / 12 * 12] * 8)
            }
            // The top of the dial is C, three places round is A, and the inner ring starts with A minor.
            assertEquals(0, dial.keyAt(0, -radius + 4))
            assertEquals(3, dial.keyAt(radius - 4, 0))
            assertEquals(12, dial.keyAt(0, -(radius * 24 / 45)))
            assertEquals(-1, dial.keyAt(0, 0))
            assertEquals(-1, dial.keyAt(radius + 2, 0))
            assertEquals(radius >= 71, dial.roomy)
        }
    }

    @Test fun everySentenceFitsTheSmallestCanvasAndEveryScaleItsCellThere() {
        // 341 pixels less the margins: 55 letters. Where sentences are offered longest first, the last is the one that must fit.
        val line = (341 - 2 * CartSketchPainter.WORDS_X + 1) / CartFont.ADVANCE
        assertEquals(55, line)
        val words = CartSketchWords
        val sentences = words.SETTING.toList() + words.RHYTHM + words.MOTION + words.CIRCLE.last() + listOf(
            words.CHORDS, words.CHORDS_NONE, words.NOTES, words.NOTES_PLAIN, words.ROLL, words.LENGTH, words.ANOTHER, words.KEEP_RHYTHM,
            words.KEEPS_RHYTHM, words.KEEP_PITCHES, words.KEEPS_PITCHES, words.FROM_COPIED, words.insert("00", "1C", "Pulse 1"),
            words.chordTones(false, false), words.chordTones(true, false), words.chordTones(true, true),
            words.vary(true, false), words.vary(false, true), words.vary(false, false),
        )
        for (s in sentences) {
            assertTrue("\"$s\" is ${s.length} letters", s.length <= line)
            for (ch in s) assertTrue("no glyph for '$ch' in \"$s\"", CartFont.has(ch))
        }
        assertEquals(PhraseRhythm.entries.size, words.RHYTHM.size)
        assertEquals(PhraseMotion.entries.size, words.MOTION.size)
        assertEquals(ViewController.SKETCH_FIELDS.size, words.SETTING.size)
        // The words in place of plates: seven plates' width on the Brick is 326 pixels, less the frame's padding.
        assertTrue(words.NO_CHORDS.first().length <= 52 && words.NO_CHORDS_WHY.any { it.length <= 52 && it.length > 30 })
        // The scale's cell there holds ten letters between its arrows.
        val cell = layout(341, 256).cellW[CartSketchLayout.SCALE] - CartSketchPainter.ARROWS
        for (kind in ScaleKind.entries) {
            val name = words.shortScale(kind) ?: kind.label.uppercase()
            assertTrue("$kind is \"$name\"", CartFont.width(name) <= cell)
        }
        // Every chord degree and name the guides can produce has its glyphs (the degree sign of a diminished chord).
        for (kind in ScaleKind.entries) for (chord in TonalGuide(Scale(1, kind)).chords) {
            for (ch in chord.degree + chord.name) assertTrue("no glyph for '$ch' in ${chord.degree} ${chord.name}", CartFont.has(ch))
        }
    }

    private companion object {
        /** The five canvases: Brick, Deck, Thor top, Thor bottom, and the Deck with small text. */
        val CANVASES = listOf(341 to 256, 426 to 266, 480 to 270, 413 to 360, 640 to 400)
    }
}
