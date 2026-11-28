package org.thortracker.ui.cart

import org.thortracker.AllocationBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.Selection
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.editor.cellAt
import org.thortracker.editor.channelCount
import org.thortracker.model.Phrase
import org.thortracker.model.PhraseMotion
import org.thortracker.model.PhraseRhythm
import org.thortracker.model.PhraseSettings
import org.thortracker.model.Scale
import org.thortracker.model.ScaleKind
import org.thortracker.model.Song
import org.thortracker.model.Tuning
import org.thortracker.system.SoundSystems
import org.thortracker.system.gb.GbSystem
import org.thortracker.ui.Align
import org.thortracker.ui.Face
import org.thortracker.ui.PaneView
import org.thortracker.ui.Palette
import org.thortracker.ui.RasterSurface
import org.thortracker.ui.Rect
import org.thortracker.ui.Surface
import org.thortracker.ui.cart.CartSketchLayout.Companion.CELLS
import org.thortracker.ui.cart.CartSketchLayout.Companion.CHANNEL
import org.thortracker.ui.cart.CartSketchLayout.Companion.CHORDS
import org.thortracker.ui.cart.CartSketchLayout.Companion.OCTAVE
import org.thortracker.ui.cart.CartSketchLayout.Companion.ROOT
import org.thortracker.ui.cart.CartSketchLayout.Companion.SCALE
import org.thortracker.ui.cart.CartSketchLayout.Companion.SOUND
import org.thortracker.ui.cart.CartSketchLayout.Companion.STRIP_TOP
import org.thortracker.ui.cart.CartSketchPainter.Companion.HIT_CELL
import org.thortracker.ui.cart.CartSketchPainter.Companion.HIT_CHOOSE
import org.thortracker.ui.cart.CartSketchPainter.Companion.HIT_CHORD
import org.thortracker.ui.cart.CartSketchPainter.Companion.HIT_DIAL
import org.thortracker.ui.cart.CartSketchPainter.Companion.HIT_KEY
import org.thortracker.ui.cart.CartSketchPainter.Companion.HIT_PHRASE
import org.thortracker.ui.cart.CartSketchPainter.Companion.HIT_ROLL
import org.thortracker.ui.cart.CartSketchPainter.Companion.HIT_TONE

/**
 * The Cartridge Sketch view's touch, colours and motion. Touches go through the pane, in physical pixels, as a
 * frontend sends them: that covers the registry, the canvas mapping and the painter together. A second painter on
 * the same pane (the probe) lays out exactly as the pane's own and tells the test where things are.
 */
class CartSketchPainterTest {
    /** Counts what reaches the platform (the Cartridge look may only fill rectangles) and, on request, keeps it. */
    private class Canvas : Surface {
        var rects = 0
        var others = 0
        var keep = false
        val boxes = ArrayList<FloatArray>()
        val colours = ArrayList<Int>()
        override fun fillRect(l: Float, t: Float, r: Float, b: Float, color: Int) {
            rects++
            if (keep) { boxes += floatArrayOf(l, t, r, b); colours += color }
        }
        override fun fillRound(l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) { others++ }
        override fun strokeRect(l: Float, t: Float, r: Float, b: Float, color: Int, width: Float, radius: Float) { others++ }
        override fun line(x0: Float, y0: Float, x1: Float, y1: Float, color: Int, width: Float) { others++ }
        override fun fillCircle(cx: Float, cy: Float, radius: Float, color: Int) { others++ }
        override fun strokeCircle(cx: Float, cy: Float, radius: Float, color: Int, width: Float) { others++ }
        override fun polyline(xs: FloatArray, ys: FloatArray, count: Int, color: Int, width: Float) { others++ }
        override fun text(s: String, x: Float, top: Float, h: Float, color: Int, face: Face, bold: Boolean, size: Float, align: Align) { others++ }
        override fun textWidth(s: String, face: Face, bold: Boolean, size: Float) = s.length * size / 2
    }

    private data class Loop(val channel: Int, val steps: List<Int?>, val instrument: Int, val stepMillis: Long)

    private class Board(
        song: Song, val width: Int, val height: Int,
        val state: ViewState = ViewState(kind = ViewKind.SKETCH), palette: Palette = Palette.CARTRIDGE, focused: Boolean = true,
    ) {
        var now = 5_000L
        var frames = 0
        val canvas = Canvas()
        val session = EditorSession(song)
        val pane = PaneView(session, state, 1f, canvas, { now }, { frames++ }).also { it.palette = palette; it.controllerFocused = focused }
        val probe = CartSketchPainter(pane)
        val lay get() = probe.lay
        val ctl get() = pane.controller
        val notes = ArrayList<Int>()
        val loops = ArrayList<Loop>()
        var released = 0

        init {
            session.onAudition = { _, note, _, _ -> notes += note }
            session.onAuditionSequence = { channel, steps, instrument, ms -> loops += Loop(channel, steps.toList(), instrument, ms) }
            session.onReleaseAudition = { released++ }
            draw()
        }

        fun draw() {
            pane.draw(width, height)
            probe.draw(canvas, Rect(0f, 0f, width.toFloat(), height.toFloat()))
        }

        /** How many frames drawing the pane once asked for. */
        fun asked(): Int {
            val before = frames
            pane.draw(width, height)
            return frames - before
        }

        /** The picture the pane draws now, as the fills that reach the platform. */
        fun picture(): Canvas {
            canvas.boxes.clear()
            canvas.colours.clear()
            canvas.keep = true
            pane.draw(width, height)
            canvas.keep = false
            return canvas
        }

        /** The colour a canvas pixel ends up with in [picture]. */
        fun colourAt(x: Int, y: Int): Int {
            val px = pane.px.px(x) + 0.5f
            val py = pane.px.py(y) + 0.5f
            var colour = 0
            for (i in canvas.boxes.indices) {
                val b = canvas.boxes[i]
                if (px >= b[0] && px < b[2] && py >= b[1] && py < b[3]) colour = canvas.colours[i]
            }
            return colour
        }

        fun down(x: Int, y: Int): Boolean = pane.touchDown(pane.px.px(x) + 1f, pane.px.py(y) + 1f)
        fun move(x: Int, y: Int) = pane.touchMove(pane.px.px(x) + 1f, pane.px.py(y) + 1f)
        fun up(x: Int, y: Int) { pane.touchUp(pane.px.px(x) + 1f, pane.px.py(y) + 1f); draw() }

        fun tap(x: Int, y: Int): Boolean {
            val took = down(x, y)
            if (took) up(x, y) else draw()
            return took
        }

        fun chordX(i: Int) = lay.chordX(i) + lay.chordW / 2
        val chordY get() = lay.chordTop + lay.chordHeight / 2
        fun toneX(i: Int) = lay.toneX(i) + lay.toneW / 2
        val toneY get() = lay.toneTop + lay.toneHeight / 2

        /** The middle of a setting's left ([side] -1) or right (1) half. */
        fun cellX(cell: Int, side: Int) = lay.cellX[cell] + lay.cellW[cell] / 2 + side * lay.cellW[cell] / 4
        val cellY get() = STRIP_TOP + 12
        fun tapCell(cell: Int, side: Int) = tap(cellX(cell, side), cellY)

        /** The middle of touch target [id], or of its left or right half: found as a finger would, by looking. */
        fun spot(id: Int, side: Int = 0): Pair<Int, Int> {
            var left = Int.MAX_VALUE; var right = -1; var top = Int.MAX_VALUE; var bottom = -1
            for (y in 0 until pane.px.h) for (x in 0 until pane.px.w) if (probe.targetAt(x, y) == id) {
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                if (y > bottom) bottom = y
            }
            check(right >= 0) { "target $id is not on screen" }
            return ((left + right) / 2 + side * (right - left) / 4) to (top + bottom) / 2
        }

        fun tapSpot(id: Int, side: Int = 0): Boolean = spot(id, side).let { (x, y) -> tap(x, y) }
        fun phrase(field: Int, side: Int = 0) = tapSpot(HIT_PHRASE + field, side)

        /** A point well inside the dial's cell for circle key [key]. */
        fun circle(key: Int): Pair<Int, Int> {
            var sx = 0; var sy = 0; var n = 0
            for (y in 0 until pane.px.h) for (x in 0 until pane.px.w) if (probe.circleAt(x, y) == key) { sx += x; sy += y; n++ }
            check(n > 0) { "circle key $key is not on screen" }
            return sx / n to sy / n
        }
    }

    private fun keyed(song: Song = GbSystem.demo(), scale: Scale = D_MINOR) = song.copy(patterns = song.patterns.map { it.copy(scale = scale) })

    private fun board(width: Int = 1024, height: Int = 768, palette: Palette = Palette.CARTRIDGE, scale: Scale = D_MINOR, state: ViewState.() -> Unit = {}) =
        Board(keyed(scale = scale), width, height, ViewState(kind = ViewKind.SKETCH).apply(state), palette)

    @Test fun theSketchViewHasACartridgePainterThatOnlyFillsRectangles() {
        for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) for (circle in listOf(false, true)) {
            val g = board(1240, 1080, palette) { sketchCircle = circle }
            assertTrue(CartPainters.forKind(ViewKind.SKETCH, g.pane) is CartSketchPainter)
            g.pane.press(Action.EDIT)
            g.draw()
            assertTrue(g.canvas.rects > 500)
            assertEquals(0, g.canvas.others)
        }
        // The other themes keep the original painter: it draws text through the platform.
        val classic = board(1240, 1080, Palette.SLATE)
        assertTrue(classic.canvas.others > 0)
    }

    @Test fun everyTouchTargetIsOnEveryCanvasAndNothingElseTakesATouch() {
        for ((w, h, zoom) in SIZES) {
            val g = board(w, h) { this.zoom = zoom }
            val p = g.pane.px
            val seen = HashSet<Int>()
            for (y in 0 until p.h) for (x in 0 until p.w) seen += g.probe.targetAt(x, y)
            val want = HashSet<Int>().also { ids ->
                ids += -1
                ids += HIT_KEY
                ids += HIT_ROLL
                for (i in 0 until CELLS) ids += HIT_CELL + i
                for (i in 0 until 7) { ids += HIT_CHORD + i; ids += HIT_TONE + i }
                for (f in 1 until ViewController.PHRASE_FIELDS.size) ids += HIT_PHRASE + f
            }
            assertEquals("${p.w} x ${p.h}", want, seen)
            // A pad's target is the pad and the gap beside it, so no touch falls between two.
            for (i in 0 until 7) {
                assertEquals(HIT_CHORD + i, g.probe.targetAt(g.lay.chordX(i), g.lay.chordTop))
                assertEquals(HIT_CHORD + i, g.probe.targetAt(g.lay.chordX(i) + g.lay.chordW + 1, g.lay.chordTop + g.lay.chordHeight - 1))
                assertEquals(HIT_TONE + i, g.probe.targetAt(g.lay.toneX(i), g.lay.toneTop + g.lay.toneHeight - 1))
            }
            for (i in 0 until CELLS) assertEquals(HIT_CELL + i, g.probe.targetAt(g.lay.cellX[i] + g.lay.cellW[i] - 1, STRIP_TOP + 25))
            // The circle: all twenty-four keys, and the dial's hub is no key.
            val c = board(w, h) { this.zoom = zoom; sketchCircle = true }
            val keys = HashSet<Int>()
            for (y in 0 until p.h) for (x in 0 until p.w) keys += c.probe.circleAt(x, y)
            assertEquals("${p.w} x ${p.h}", (-1 until 24).toSet(), keys)
            assertEquals(HIT_DIAL, c.probe.targetAt(c.lay.dialX, c.lay.dialY))
            assertEquals(-1, c.probe.circleAt(c.lay.dialX, c.lay.dialY))
            assertEquals(0, c.probe.circleAt(c.lay.dialX, c.lay.dialY - c.lay.dialR + 3))
            assertEquals(12 + 3, c.probe.circleAt(c.lay.dialX + (c.lay.dialHub + c.lay.dialSplit) / 2, c.lay.dialY))
            assertEquals(6, c.probe.circleAt(c.lay.dialX, c.lay.dialY + c.lay.dialR - 3))
        }
    }

    @Test fun thePhrasesTwoLinesOfControlsFitTheWidthWithRoomForTheCursorBetweenThem() {
        // The five devices, the smallest canvas the look allows (half a display: 320 by 240) and a 720p one.
        val panes = SIZES.map { it.first to it.second } + listOf(640 to 480, 1280 to 720)
        for ((w, h) in panes) for (scale in listOf(D_MINOR, Scale(3, ScaleKind.LOCRIAN), Scale())) {
            val g = board(w, h, scale = scale)
            val p = g.pane.px
            val name = "${p.w} x ${p.h} ${scale.label}"
            val gap = CartSketchPainter.CHIP_SPACE
            for (i in 0 until 4) {
                assertTrue("$name: setting $i", g.probe.recipeX[i] >= 6 && g.probe.recipeW[i] >= 18)
                if (i > 0) assertTrue("$name: setting $i", g.probe.recipeX[i] >= g.probe.recipeX[i - 1] + g.probe.recipeW[i - 1] + gap)
            }
            assertTrue("$name: the settings end at ${g.probe.recipeX[3] + g.probe.recipeW[3]}", g.probe.recipeX[3] + g.probe.recipeW[3] <= p.w - 6)
            for (f in ViewController.PHRASE_ANOTHER..ViewController.PHRASE_INSERT) {
                assertTrue("$name: command $f", g.probe.actionX[f] >= 6)
                if (f > ViewController.PHRASE_ANOTHER) assertTrue("$name: command $f", g.probe.actionX[f] >= g.probe.actionX[f - 1] + g.probe.actionW[f - 1] + gap)
            }
            // Insert ends the line, flush right.
            assertEquals(name, p.w - 6, g.probe.actionX[ViewController.PHRASE_INSERT] + g.probe.actionW[ViewController.PHRASE_INSERT])
            // Everything is still there to touch, and nothing draws but rectangles.
            for (f in 1 until ViewController.PHRASE_FIELDS.size) g.spot(HIT_PHRASE + f)
            for (circle in listOf(false, true)) {
                g.state.sketchCircle = circle
                g.draw()
                assertEquals(name, 0, g.canvas.others)
                assertTrue(name, g.lay.pitchRows >= 16 && g.lay.toneW >= 13)
            }
        }
    }

    @Test fun aChordPadSelectsItsChordAndArpeggiatesItWhileHeldAndNeverWrites() {
        val g = board()
        val before = g.session.song
        for (i in listOf(0, 3, 6)) {
            assertTrue(g.down(g.chordX(i), g.chordY))
            assertEquals(i, g.state.sketchChord)
            assertEquals(CartSketchPainter.ROW_CHORDS, g.state.sketchRow)
            assertEquals(Loop(0, g.ctl.sketchChordNotes(), 1, 180), g.loops.last())
            assertTrue(g.ctl.sketchAuditioning)
            val released = g.released
            g.up(g.chordX(i), g.chordY)
            assertEquals(released + 1, g.released)
            assertFalse(g.pane.touchActive)
        }
        assertEquals(3, g.loops.size)
        assertTrue(g.notes.isEmpty())
        assertSame(before, g.session.song)
        assertFalse(g.session.canUndo)
    }

    @Test fun aNoteBarSustainsItsNoteWhileHeld() {
        val g = board()
        for (i in listOf(0, 2, 6)) {
            assertTrue(g.down(g.toneX(i), g.toneY))
            assertEquals(i, g.state.sketchTone)
            assertEquals(CartSketchPainter.ROW_NOTES, g.state.sketchRow)
            assertEquals(g.ctl.sketchNote(i), g.notes.last())
            g.up(g.toneX(i), g.toneY)
        }
        assertEquals(3, g.notes.size)
        assertEquals(3, g.released)
        assertTrue(g.loops.isEmpty())
        assertFalse(g.session.canUndo)
    }

    @Test fun aGlideCarriesTheAuditionFromPadToPadAcrossBothRows() {
        val g = board()
        assertTrue(g.down(g.chordX(1), g.chordY))
        g.move(g.chordX(1) + 2, g.chordY)
        g.move(g.chordX(2), g.chordY)
        assertEquals(2, g.loops.size)
        assertEquals(2, g.state.sketchChord)
        // Down onto the bars: the note takes over. Empty space keeps the last one sounding.
        g.move(g.toneX(4), g.toneY)
        g.move(g.toneX(4) + 1, g.toneY)
        assertEquals(listOf(g.ctl.sketchNote(4)), g.notes)
        assertEquals(CartSketchPainter.ROW_NOTES, g.state.sketchRow)
        g.move(g.lay.cellX[2] + 5, STRIP_TOP + 5)
        g.move(5, g.lay.rollTop + 20)
        assertEquals(1, g.notes.size)
        // Back up to a chord.
        g.move(g.chordX(5), g.chordY)
        assertEquals(3, g.loops.size)
        assertEquals(5, g.state.sketchChord)
        val released = g.released
        g.up(g.chordX(5), g.chordY)
        assertEquals(released + 1, g.released)
        assertFalse(g.ctl.sketchAuditioning)
        // A setting was crossed and none changed.
        assertEquals(0, g.state.channel)
    }

    @Test fun aCancelledTouchLetsThePadGo() {
        val g = board()
        assertTrue(g.down(g.toneX(3), g.toneY))
        g.pane.touchCancel()
        assertFalse(g.pane.touchActive)
        assertEquals(1, g.released)
        assertFalse(g.ctl.sketchAuditioning)
    }

    @Test fun theSettingsStepDownOnTheirLeftHalfAndUpOnTheirRightAndTakeTheCursorAsTheOriginalCellsDo() {
        val g = board()
        assertTrue(g.tapCell(ROOT, 1))
        assertEquals(Scale(3, ScaleKind.NATURAL_MINOR), g.state.sketchScale)
        assertEquals(CartSketchPainter.ROW_SETTINGS, g.state.sketchRow)
        assertEquals(ROOT, g.state.sketchField)
        g.tapCell(ROOT, -1)
        g.tapCell(ROOT, -1)
        assertEquals(1, g.state.sketchScale!!.root)

        g.tapCell(SCALE, 1)
        assertEquals(ScaleKind.HARMONIC_MINOR, g.state.sketchScale!!.kind)
        assertEquals(SCALE, g.state.sketchField)
        g.tapCell(SCALE, -1)
        assertEquals(ScaleKind.NATURAL_MINOR, g.state.sketchScale!!.kind)

        assertEquals(0, g.state.channel)
        g.tapCell(CHANNEL, 1)
        assertEquals(1, g.state.channel)
        repeat(9) { g.tapCell(CHANNEL, 1) }
        // Only tonal channels: the Game Boy's noise is passed over.
        assertEquals(2, g.state.channel)
        repeat(9) { g.tapCell(CHANNEL, -1) }
        assertEquals(0, g.state.channel)

        assertEquals(1, g.state.instrument)
        g.tapCell(SOUND, 1)
        g.tapCell(SOUND, 1)
        assertEquals(3, g.state.instrument)
        g.tapCell(SOUND, -1)
        assertEquals(2, g.state.instrument)

        assertEquals(4, g.state.octave)
        g.tapCell(OCTAVE, 1)
        assertEquals(5, g.state.octave)
        repeat(12) { g.tapCell(OCTAVE, -1) }
        assertEquals(g.ctl.keyboardOctaves().first, g.state.octave)

        assertFalse(g.state.sketchCircle)
        g.tapCell(CHORDS, -1)
        assertTrue(g.state.sketchCircle)
        assertEquals(CHORDS, g.state.sketchField)
        g.tapCell(CHORDS, 1)
        assertFalse(g.state.sketchCircle)

        // Nothing here plays or edits the song: Sketch's key is its own.
        assertTrue(g.notes.isEmpty() && g.loops.isEmpty())
        assertFalse(g.session.canUndo)
        assertEquals(D_MINOR, g.session.song.patterns[0].scale)
    }

    @Test fun aSettingActsWhereTheFingerLiftsAndNotAtAllOnceItHasLeftTheCell() {
        val g = board()
        // Down on the left half, up on the right: one step up.
        assertTrue(g.down(g.cellX(OCTAVE, -1), g.cellY))
        g.move(g.cellX(OCTAVE, 1), g.cellY)
        g.up(g.cellX(OCTAVE, 1), g.cellY)
        assertEquals(5, g.state.octave)
        // Slid off onto a pad, or onto the next cell: nothing, and no pad sounds.
        assertTrue(g.down(g.cellX(OCTAVE, 1), g.cellY))
        g.move(g.chordX(3), g.chordY)
        g.up(g.chordX(3), g.chordY)
        assertTrue(g.down(g.cellX(OCTAVE, 1), g.cellY))
        g.up(g.cellX(SOUND, 1), g.cellY)
        assertEquals(5, g.state.octave)
        assertEquals(1, g.state.instrument)
        assertTrue(g.loops.isEmpty())
        // Cancelled: nothing either.
        assertTrue(g.down(g.cellX(CHORDS, 1), g.cellY))
        g.pane.touchCancel()
        assertFalse(g.state.sketchCircle)
    }

    @Test fun theWayBackToThePatternsKeyIsInTheHeader() {
        val g = board { sketchScale = Scale(4, ScaleKind.DORIAN) }
        assertTrue(g.tapSpot(HIT_KEY))
        assertNull(g.state.sketchScale)
        assertEquals("Sketch follows the pattern key; no notes changed", g.session.message)
        assertEquals(D_MINOR, g.ctl.sketchGuide.scale)
        // While it follows, the same place still takes the tap, as the original's button does.
        g.session.note(null)
        g.draw()
        assertTrue(g.tapSpot(HIT_KEY))
        assertEquals("Sketch follows the pattern key; no notes changed", g.session.message)
        // Lifted elsewhere: nothing.
        g.state.sketchScale = Scale(4, ScaleKind.DORIAN)
        g.draw()
        val (x, y) = g.spot(HIT_KEY)
        assertTrue(g.down(x, y))
        g.up(g.chordX(2), g.chordY)
        assertEquals(Scale(4, ScaleKind.DORIAN), g.state.sketchScale)
    }

    @Test fun aKeyWithoutChordsSaysSoAndATapOnItGoesToTheScale() {
        val g = board(scale = Scale())
        assertEquals(0, g.ctl.sketchGuide.chords.size)
        assertEquals(HIT_CHOOSE, g.probe.targetAt(g.chordX(3), g.chordY))
        assertTrue(g.tap(g.chordX(3), g.chordY))
        assertEquals(CartSketchPainter.ROW_SETTINGS, g.state.sketchRow)
        assertEquals(SCALE, g.state.sketchField)
        assertTrue(g.loops.isEmpty())
        // All twelve notes are bars.
        for (i in 0 until 12) assertEquals(HIT_TONE + i, g.probe.targetAt(g.toneX(i), g.toneY))
        g.tap(g.toneX(11), g.toneY)
        assertEquals(g.ctl.sketchNote(11), g.notes.last())
    }

    @Test fun aCircleKeySoundsItsTriadAndLiftingOnItMakesItSketchsKeyButAGlideDoesNot() {
        val g = board { sketchCircle = true }
        val (x, y) = g.circle(12 + 4) // C# minor: four fifths round, on the inner ring
        assertTrue(g.down(x, y))
        assertEquals(4, g.state.sketchCircleKey)
        assertTrue(g.state.sketchCircleMinor)
        assertEquals(CartSketchPainter.ROW_CHORDS, g.state.sketchRow)
        assertEquals(g.ctl.sketchCircleTriad(), g.loops.last().steps)
        assertNull(g.state.sketchScale)
        g.up(x, y)
        assertEquals(Scale(1, ScaleKind.NATURAL_MINOR), g.state.sketchScale)
        assertEquals(1, g.released)
        // A glide round the ring listens to each key and sets none.
        val (ax, ay) = g.circle(0)
        val (bx, by) = g.circle(1)
        assertTrue(g.down(ax, ay))
        g.move(bx, by)
        assertEquals(1, g.state.sketchCircleKey)
        assertFalse(g.state.sketchCircleMinor)
        assertEquals(3, g.loops.size)
        g.move(ax, ay)
        g.up(ax, ay)
        assertEquals(Scale(1, ScaleKind.NATURAL_MINOR), g.state.sketchScale)
        // From the dial down onto a bar.
        assertTrue(g.down(ax, ay))
        g.move(g.toneX(2), g.toneY)
        assertEquals(g.ctl.sketchNote(2), g.notes.last())
        g.up(g.toneX(2), g.toneY)
        // The hub takes no touch.
        assertFalse(g.tap(g.lay.dialX, g.lay.dialY))
        assertFalse(g.session.canUndo)
    }

    @Test fun theRollLoopsThePhraseWhileHeldAndItsControlsDoWhatTheOriginalsDo() {
        val g = board()
        val phrase = g.ctl.sketchPhrase
        val (rx, ry) = g.spot(HIT_ROLL)
        assertTrue(g.down(rx, ry))
        assertEquals(CartSketchPainter.ROW_PHRASE, g.state.sketchRow)
        assertEquals(ViewController.PHRASE_STRIP, g.state.sketchPhraseField)
        assertEquals(Loop(0, phrase.steps, 1, g.ctl.sketchStepMillis()), g.loops.last())
        g.up(rx, ry)
        assertEquals(1, g.released)

        // The three that step: down on the left half, up on the right; each makes a new phrase.
        assertTrue(g.phrase(ViewController.PHRASE_LENGTH, 1))
        assertEquals(9, g.state.sketchPhraseSettings.length)
        assertEquals(ViewController.PHRASE_LENGTH, g.state.sketchPhraseField)
        g.phrase(ViewController.PHRASE_LENGTH, -1)
        g.phrase(ViewController.PHRASE_LENGTH, -1)
        assertEquals(7, g.state.sketchPhraseSettings.length)
        assertEquals(7, g.ctl.sketchPhrase.length)
        g.phrase(ViewController.PHRASE_RHYTHM, 1)
        assertEquals(PhraseRhythm.SYNCOPATED, g.state.sketchPhraseSettings.rhythm)
        g.phrase(ViewController.PHRASE_RHYTHM, -1)
        g.phrase(ViewController.PHRASE_RHYTHM, -1)
        assertEquals(PhraseRhythm.SPARSE, g.state.sketchPhraseSettings.rhythm)
        g.phrase(ViewController.PHRASE_MOTION, -1)
        assertEquals(PhraseMotion.FALLING, g.state.sketchPhraseSettings.motion)
        g.phrase(ViewController.PHRASE_MOTION, 1)
        assertEquals(PhraseMotion.STEPS, g.state.sketchPhraseSettings.motion)

        // The rest act wherever on them the finger lifts.
        assertTrue(g.state.sketchPhraseSettings.chordTones)
        g.phrase(ViewController.PHRASE_CHORD_TONES, -1)
        assertFalse(g.state.sketchPhraseSettings.chordTones)
        g.phrase(ViewController.PHRASE_CHORD_TONES, 1)
        assertTrue(g.state.sketchPhraseSettings.chordTones)

        val seed = g.state.sketchPhraseSeed
        val was = g.ctl.sketchPhrase
        g.phrase(ViewController.PHRASE_ANOTHER)
        assertNotEquals(seed, g.state.sketchPhraseSeed)
        assertNotSame(was, g.ctl.sketchPhrase)
        g.phrase(ViewController.PHRASE_VARY)
        assertEquals("Variation: a few notes moved", g.session.message)

        g.phrase(ViewController.PHRASE_KEEP_RHYTHM)
        assertTrue(g.state.sketchKeepRhythm)
        g.phrase(ViewController.PHRASE_KEEP_PITCHES)
        assertTrue(g.state.sketchKeepPitches)
        assertFalse(g.state.sketchKeepRhythm)
        g.phrase(ViewController.PHRASE_VARY)
        assertEquals("Variation: the same notes on a new rhythm", g.session.message)

        g.phrase(ViewController.PHRASE_FROM_COPIED)
        assertTrue(g.session.message!!.startsWith("Copy pattern cells first"))
        // None of that touched the song or sounded anything more.
        assertFalse(g.session.canUndo)
        assertEquals(1, g.loops.size)
    }

    @Test fun insertIsTheOneThingThatWritesAtTheSharedCursorAsOneUndoStep() {
        val g = board { channel = 1 }
        g.session.select(Selection(order = 0, row = 0x10, channel = 0))
        g.draw()
        val before = g.session.song
        val phrase = g.ctl.sketchPhrase
        // Sliding off Insert writes nothing.
        val (x, y) = g.spot(HIT_PHRASE + ViewController.PHRASE_INSERT)
        assertTrue(g.down(x, y))
        g.up(g.toneX(1), g.toneY)
        assertSame(before, g.session.song)
        assertTrue(g.phrase(ViewController.PHRASE_INSERT))
        val pattern = g.session.song.orders[0]
        for (i in 0 until phrase.length) {
            val note = phrase.steps[i] ?: continue
            assertEquals(note, g.session.song.cellAt(pattern, 1, 0x10 + i).note)
            assertEquals(g.state.instrument, g.session.song.cellAt(pattern, 1, 0x10 + i).instrument)
        }
        assertEquals(0x10 + phrase.length, g.session.selection.row)
        assertTrue(g.session.message!!.startsWith("Inserted phrase"))
        g.session.undo()
        assertEquals(before, g.session.song)
        assertFalse(g.session.canUndo)
    }

    @Test fun theHeaderAndTheReadoutBesideTheDialTakeNoTouch() {
        val g = board()
        assertFalse(g.tap(20, 8))
        assertFalse(g.tap(g.lay.width / 2, g.lay.wordsY + 3))
        val c = board { sketchCircle = true }
        assertFalse(c.tap(c.lay.infoLeft + 20, c.lay.infoTop + 12))
        assertFalse(c.pane.touchActive)
    }

    @Test fun aSoundingPadTurnsItsChannelsColourAndGoesDownAndComesBack() {
        for (channel in listOf(0, 2)) {
            val g = board { this.channel = channel; sketchRow = 2; sketchTone = 3 }
            val x = g.toneX(3)
            val face = g.lay.toneTop + g.lay.toneHeight - 8
            g.picture()
            assertEquals(Cart.BONE, g.colourAt(x - 8, face))
            assertEquals("the lamp is out", Cart.DEEP, g.colourAt(9, 9))
            g.pane.press(Action.EDIT)
            g.pane.draw(g.width, g.height)
            g.now += 1_000L
            g.picture()
            assertEquals(Cart.lane(channel), g.colourAt(x - 8, face))
            assertEquals("the lamp is lit", Cart.lane(channel), g.colourAt(9, 10))
            // Down: the two rows under its top edge are the ink it sank into.
            assertEquals(Cart.INK, g.colourAt(x, g.lay.toneTop + 2))
            assertEquals(Cart.BONE, g.colourAt(g.toneX(2) - 8, face))
            g.pane.release(Action.EDIT)
            g.pane.draw(g.width, g.height)
            g.now += 1_000L
            g.picture()
            assertEquals(Cart.BONE, g.colourAt(x - 8, face))
            assertNotEquals(Cart.INK, g.colourAt(x, g.lay.toneTop + 2))
        }
        // X from the settings plays the selected chord: its plate goes down and its three tones light their parts.
        val g = board { sketchRow = 0; sketchChord = 3; this.channel = 1 }
        val plate = g.lay.chordTop + g.lay.chordHeight - 8
        g.picture()
        assertEquals(Cart.SLATE, g.colourAt(g.lay.chordX(3) + 3, plate))
        assertEquals(CartSketchPainter.PLATE, g.colourAt(g.lay.chordX(2) + 3, plate))
        g.pane.press(Action.AUDITION)
        g.pane.draw(g.width, g.height)
        g.now += 1_000L
        g.picture()
        assertEquals(Cart.lane(1), g.colourAt(g.lay.chordX(3) + 3, plate))
        assertEquals(Cart.INK, g.colourAt(g.chordX(3), g.lay.chordTop + 2))
    }

    @Test fun theSelectedChordIsWiredToItsThreeTonesAndTheyAreMarkedWithTheirParts() {
        val g = board(1240, 1080) { sketchChord = 0 }
        val tab = g.lay.toneTop + 2
        val rail = g.lay.wireTop + CartSketchPainter.RAIL
        g.picture()
        // D minor's first chord is D F A: bars 0, 2 and 4.
        for (i in 0 until 7) assertEquals("bar $i", if (i == 0 || i == 2 || i == 4) Cart.SLATE else Cart.BONE, g.colourAt(g.lay.toneX(i) + 2, tab))
        assertEquals(Cart.FOG, g.colourAt(g.toneX(0), rail))
        assertEquals(Cart.FOG, g.colourAt(g.toneX(3), rail))
        assertEquals(Cart.FOG, g.colourAt(g.toneX(4), rail + 2))
        assertEquals(Cart.NIGHT, g.colourAt(g.toneX(5), rail))
        assertEquals(Cart.NIGHT, g.colourAt(g.toneX(3), rail + 2))
        // The root's drop is the thick one.
        assertEquals(Cart.FOG, g.colourAt(g.toneX(0) - 1, rail + 2))
        assertEquals(Cart.NIGHT, g.colourAt(g.toneX(2) - 1, rail + 2))
        // The sixth chord wraps: A# D F, its root on bar 5 and its other tones back on bars 0 and 2.
        g.state.sketchChord = 5
        g.picture()
        for (i in 0 until 7) assertEquals("bar $i", if (i == 5 || i == 0 || i == 2) Cart.SLATE else Cart.BONE, g.colourAt(g.lay.toneX(i) + 2, tab))
        assertEquals(Cart.FOG, g.colourAt(g.toneX(1), rail))
        assertEquals(Cart.NIGHT, g.colourAt(g.toneX(6), rail))
        // The circle shows no triads, so no bar is marked.
        g.state.sketchCircle = true
        g.draw()
        g.picture()
        for (i in 0 until 7) assertEquals(Cart.BONE, g.colourAt(g.lay.toneX(i) + 2, g.lay.toneTop + 3))
    }

    @Test fun theCursorIsGoldHereAndFogWhenAnotherDisplayHasTheController() {
        for ((focused, colour) in listOf(true to Cart.GOLD, false to Cart.FOG)) {
            val g = Board(keyed(), 1024, 768, ViewState(kind = ViewKind.SKETCH, sketchChord = 2, sketchTone = 4), focused = focused)
            g.now += 60_000L // a whole number of blinks later: the brackets are in
            g.picture()
            assertEquals(colour, g.colourAt(g.lay.chordX(2) - 1, g.lay.chordTop - 1))
            // A row the cursor is not on shows no brackets.
            assertEquals(Cart.NIGHT, g.colourAt(g.lay.toneX(4) - 1, g.lay.toneTop + g.lay.toneHeight))
            g.state.sketchRow = 2
            g.picture()
            assertEquals(colour, g.colourAt(g.lay.toneX(4) - 1, g.lay.toneTop + g.lay.toneHeight))
            assertEquals(Cart.NIGHT, g.colourAt(g.lay.chordX(2) - 1, g.lay.chordTop - 1))
            g.state.sketchRow = 0
            g.state.sketchField = 4
            g.picture()
            assertEquals(colour, g.colourAt(g.lay.cellX[4] - 1, STRIP_TOP - 1))
        }
        // Held, the cursor is white.
        val g = board { sketchRow = 0; sketchField = 4 }
        g.pane.press(Action.EDIT)
        g.now += 60_000L
        g.picture()
        assertEquals(Cart.WHITE, g.colourAt(g.lay.cellX[4] - 1, STRIP_TOP - 1))
    }

    @Test fun fullAnimatesAndSettlesAndAHeldLoopStepsUntilItIsLetGoAndBasicNeverAsksForAFrame() {
        for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) {
            val g = board(1240, 1080, palette) { sketchRow = 2; sketchTone = 2 }
            g.now += 1_000L // the pane's own arrival of the controller is over
            g.asked()
            assertEquals("${palette.id}: a resting screen asks for nothing", 0, g.asked())

            fun moves(what: String, act: () -> Unit) {
                act()
                val first = g.asked()
                g.now += 60L
                val during = g.asked()
                if (palette.basic) assertEquals("${palette.id}: $what", 0, first + during) else assertTrue("${palette.id}: $what", first > 0 && during > 0)
                g.now += 400L
                g.asked()
                assertEquals("${palette.id}: settled after $what", 0, g.asked())
            }
            moves("a note struck") { g.pane.press(Action.EDIT) }
            moves("a note let go") { g.pane.release(Action.EDIT) }
            moves("a touched bar") { g.down(g.toneX(5), g.toneY) }
            moves("a lifted finger") { g.pane.touchUp(0f, 0f) }
            moves("a changed octave") { g.state.octave++ }
            moves("a changed key") { g.state.sketchScale = Scale(7, ScaleKind.MAJOR) }
            moves("the pattern's key again") { g.ctl.sketchUsePatternKey(); g.session.note(null) }
            moves("the circle shown") { g.state.sketchCircle = true }
            moves("the triads shown") { g.state.sketchCircle = false }
            moves("a new phrase") { g.state.sketchRow = 3; g.state.sketchPhraseField = ViewController.PHRASE_ANOTHER; g.ctl.sketchPhraseActivate() }
            moves("a new line of words") { g.state.sketchPhraseField = ViewController.PHRASE_VARY }

            // A held chord or phrase steps for as long as it is held, in Full only, and stops when it is let go.
            for (row in listOf(1, 3)) {
                g.state.sketchRow = row
                g.state.sketchPhraseField = ViewController.PHRASE_STRIP
                g.asked()
                g.now += 1_000L
                g.asked()
                g.pane.press(Action.EDIT)
                g.asked()
                for (later in listOf(100L, 1_000L, 30_000L)) {
                    g.now += later
                    val asked = g.asked()
                    if (palette.basic) assertEquals("${palette.id}: held row $row", 0, asked) else assertTrue("${palette.id}: held row $row after $later ms", asked > 0)
                }
                g.pane.release(Action.EDIT)
                g.asked()
                g.now += 1_000L
                g.asked()
                assertEquals("${palette.id}: settled after letting row $row go", 0, g.asked())
            }
        }
    }

    @Test fun aHeldChordStepsThroughItsTonesOnTheBarsInFullAndShowsThemAllLitInBasic() {
        val tones = listOf(1, 3, 5) // the second chord of D minor: E G A#
        for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) {
            val g = board(1240, 1080, palette) { sketchChord = 1; channel = 2 }
            val face = g.lay.toneTop + g.lay.toneHeight - 8
            val tab = g.lay.toneTop + 3
            g.pane.press(Action.EDIT)
            g.pane.draw(g.width, g.height)
            for (step in 0 until 6) {
                g.now += if (step == 0) 100L else CartSketchPainter.ARPEGGIO_MS
                g.picture()
                for ((k, tone) in tones.withIndex()) {
                    val down = !palette.basic && step % 3 == k
                    assertEquals("${palette.id} step $step tone $k", if (down) Cart.lane(2) else Cart.BONE, g.colourAt(g.lay.toneX(tone) + 3, face))
                    // Every tone's part is lit in the channel's colour while the chord sounds; the one that is down wears it in ink.
                    assertEquals("${palette.id} step $step part $k", if (down) Cart.INK else Cart.lane(2), g.colourAt(g.lay.toneX(tone) + 2, tab + if (down) 2 else 0))
                }
                assertEquals(Cart.BONE, g.colourAt(g.lay.toneX(0) + 3, face))
            }
        }
    }

    @Test fun aLoopingPhraseHasAPlayheadInFullThatFollowsTheSongsTempo() {
        val g = board(1240, 1080) { sketchRow = 3 }
        val each = g.ctl.sketchStepMillis()
        fun column(row: Int) = g.lay.colsLeft + row * g.lay.colW
        g.picture()
        for (row in 0 until 8) assertNotEquals(Cart.GOLD, g.colourAt(column(row), g.lay.pitchTop))
        g.pane.press(Action.EDIT)
        g.pane.draw(g.width, g.height)
        for (row in listOf(0, 1, 2, 5, 7, 8, 9)) {
            g.now = 5_000L + row * each + each / 2
            g.picture()
            for (r in 0 until 8) assertEquals("at row $row, column $r", r == row % 8, g.colourAt(column(r), g.lay.pitchTop) == Cart.GOLD)
        }
        // Basic shows the roll held, without a playhead.
        val b = board(1240, 1080, Palette.CARTRIDGE_BASIC) { sketchRow = 3 }
        b.picture()
        assertEquals(Cart.SLATE, b.colourAt(b.lay.width / 2, b.lay.rollTop + 1))
        b.pane.press(Action.EDIT)
        b.now += 700L
        b.picture()
        assertEquals(Cart.WHITE, b.colourAt(b.lay.width / 2, b.lay.rollTop + 1))
        for (row in 0 until 8) assertNotEquals(Cart.GOLD, b.colourAt(b.lay.colsLeft + row * b.lay.colW, b.lay.pitchTop))
    }

    @Test fun theRollDrawsHigherNotesHigherAndLetsANoteSoundOnAndNamesNotesOffTheKeyInFog() {
        for ((w, h) in listOf(1024 to 768, 1240 to 1080)) {
            // D-5, a held row, F-5, then F#5 (off D minor), a held row and A-5.
            val g = Board(keyed(), w, h, ViewState(kind = ViewKind.SKETCH, channel = 1, sketchPhrase = Phrase(listOf(50, null, 53, 54, null, 57)),
                sketchPhraseSettings = PhraseSettings(6)))
            assertEquals(6, g.lay.steps)
            g.picture()
            val lane = Cart.lane(1)
            fun column(row: Int) = g.lay.colsLeft + row * g.lay.colW
            // The top row of the block a column shows in [colour], or -1. A struck note's first row is its shine.
            fun block(row: Int, colour: Int): Int {
                for (y in g.lay.pitchTop - 1 until g.lay.pitchTop + g.lay.pitchRows) if (g.colourAt(column(row) + 1, y) == colour) return y
                return -1
            }
            fun struck(row: Int) = block(row, lane).let { if (it < 0) it else it - 1 }
            val tail = Cart.mix(lane, Cart.NIGHT, 0.55f)
            val d = struck(0)
            val f = struck(2)
            val fSharp = struck(3)
            val a = struck(5)
            assertTrue("$w: D $d F $f F# $fSharp A $a", d > f && f > fSharp && fSharp > a && a >= g.lay.pitchTop - 1)
            // Equal steps for equal intervals: D to F and F# to A are both three semitones.
            assertEquals(d - f, fSharp - a)
            // A row that strikes nothing shows the last note sounding on, dimmer, at its height.
            assertEquals(d, block(1, tail))
            assertEquals(fSharp, block(4, tail))
            assertEquals(-1, block(1, lane))
            // The names: bone for the key's own notes, fog for the one off it, none on a held row.
            fun nameColours(row: Int): Set<Int> {
                val seen = HashSet<Int>()
                for (y in g.lay.namesY until g.lay.namesY + 7) for (x in column(row) + 1 until column(row) + g.lay.colW - 1) seen += g.colourAt(x, y)
                return seen
            }
            assertTrue(Cart.BONE in nameColours(0) && Cart.FOG !in nameColours(0))
            assertTrue(Cart.FOG in nameColours(3) && Cart.BONE !in nameColours(3))
            assertEquals(setOf(Cart.NIGHT), nameColours(1))
            // F# stands on a dark lane, D on the key's lightest: its root's.
            assertEquals(CartSketchRoll.LANES[0], g.colourAt(column(5) + 3, fSharp + 1))
            assertEquals(CartSketchRoll.LANES[2], g.colourAt(column(5) + 3, d + 1))
        }
    }

    @Test fun basicAndFullAreTheSamePixelsAtRest() {
        val states: List<ViewState.() -> Unit> = listOf(
            { sketchChord = 4 },
            { sketchRow = 2; sketchTone = 3 },
            { sketchRow = 0; sketchField = 1; sketchScale = Scale(9, ScaleKind.MINOR_PENTATONIC) },
            { sketchRow = 3; sketchPhraseField = ViewController.PHRASE_INSERT; sketchKeepPitches = true },
            { sketchCircle = true; sketchCircleKey = 7; sketchCircleMinor = true },
        )
        for (state in states) for (held in listOf(false, true)) {
            val pictures = listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC).map { palette ->
                val g = board(1240, 1080, palette, state = state)
                // A held note is at rest once struck; a held chord or phrase loops, so those are compared let go.
                if (held && g.state.sketchRow == 2) g.pane.press(Action.EDIT)
                if (held && g.state.sketchRow != 2) { g.pane.press(Action.EDIT); g.pane.draw(g.width, g.height); g.pane.release(Action.EDIT) }
                g.pane.draw(g.width, g.height)
                g.now += 60_000L // a whole number of blinks later
                g.picture()
                g.canvas.boxes.map { it.toList() } to g.canvas.colours.toList()
            }
            assertTrue(pictures[0].second.size > 500)
            assertEquals(pictures[0], pictures[1])
        }
    }

    @Test fun aRestingScreenBuildsNothingPerFrameAndNeitherDoesAHeldLoop() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean
        assumeTrue("needs per-thread allocation counts", bean != null && bean.isThreadAllocatedMemorySupported)
        val boards = listOf(
            "brick" to board(),
            "thor-bottom, on a note" to board(1240, 1080) { sketchRow = 2; sketchTone = 4; sketchChord = 5 },
            "deck, the circle" to board(1280, 800) { sketchCircle = true; sketchCircleKey = 9 },
            "brick, chromatic" to board(scale = Scale()),
            "brick, a short scale, on Insert" to board(scale = Scale(9, ScaleKind.MINOR_PENTATONIC)) { sketchRow = 3; sketchPhraseField = ViewController.PHRASE_INSERT },
            "deck, a note held" to board(1280, 800) { sketchRow = 2 }.also { it.pane.press(Action.EDIT) },
            "brick, a chord held" to board().also { it.pane.press(Action.EDIT) },
            "thor-bottom, the phrase held" to board(1240, 1080) { sketchRow = 3 }.also { it.pane.press(Action.EDIT) },
            "brick basic, a chord held" to board(palette = Palette.CARTRIDGE_BASIC).also { it.pane.press(Action.EDIT) },
        )
        for ((name, g) in boards) {
            val area = Rect(0f, 0f, g.width.toFloat(), g.height.toFloat())
            g.now += 5_000L
            g.draw()
            repeat(300) { g.now += 7L; g.pane.motion.beginFrame(); g.probe.draw(g.canvas, area) }
            val thread = Thread.currentThread().id
            // The least of three rounds: the JVM now and then charges a one-off few kilobytes of its own to the thread.
            var perFrame = Long.MAX_VALUE
            repeat(3) {
                val before = bean!!.getThreadAllocatedBytes(thread)
                repeat(200) { g.now += 7L; g.pane.motion.beginFrame(); g.probe.draw(g.canvas, area) }
                perFrame = minOf(perFrame, (bean.getThreadAllocatedBytes(thread) - before) / 200)
            }
            assertTrue("$name: $perFrame bytes allocated per frame", perFrame <= AllocationBudget.bytes)
        }
    }

    /** A surface that takes the canvas as one image, as Android does, and paints it into a [RasterSurface]. */
    private class BlitSurface(val inner: RasterSurface) : Surface by inner {
        var blits = 0
        override val blitsPixels: Boolean get() = true
        override fun blitPixels(argb: IntArray, width: Int, height: Int, left: Float, top: Float, scale: Int) {
            blits++
            for (y in 0 until height) for (x in 0 until width) {
                val colour = argb[y * width + x]
                if (colour ushr 24 != 0) inner.fillRect(left + x * scale, top + y * scale, left + (x + 1) * scale, top + (y + 1) * scale, colour)
            }
        }
    }

    @Test fun aSurfaceThatTakesOneImageShowsExactlyWhatTheRectanglesWould() {
        val states: List<ViewState.() -> Unit> = listOf(
            { sketchChord = 5 },
            { sketchCircle = true; sketchCircleKey = 8; sketchCircleMinor = true },
            { sketchRow = 3; sketchScale = Scale(0, ScaleKind.BLUES) },
        )
        for (state in states) for (held in listOf(false, true)) for ((width, height) in listOf(1024 to 768, 1240 to 1080)) {
            fun draw(surface: Surface) {
                var now = 0L
                val pane = PaneView(EditorSession(keyed()), ViewState(kind = ViewKind.SKETCH).apply(state), 1f, surface, { now }, {})
                pane.palette = Palette.CARTRIDGE
                pane.controllerFocused = true
                pane.draw(width, height)
                if (held) pane.press(Action.EDIT)
                now = 60_000L
                pane.draw(width, height)
                now += 250L
                pane.draw(width, height)
            }
            val direct = RasterSurface(width, height).also { draw(it) }
            val blit = BlitSurface(RasterSurface(width, height)).also { draw(it) }
            assertEquals("one image a frame", 3, blit.blits)
            for (y in 0 until height) for (x in 0 until width) {
                if (direct.image.getRGB(x, y) != blit.inner.image.getRGB(x, y)) throw AssertionError("${width}x$height held=$held differs at $x,$y")
            }
        }
    }

    @Test fun everySystemsSketchDrawsInEveryScaleOnEveryTonalChannelAndCanvas() {
        for (system in SoundSystems.ALL) {
            if (ViewKind.SKETCH !in system.views) continue
            for ((w, h, zoom) in SIZES) {
                val g = Board(system.demo(), w, h, ViewState(kind = ViewKind.SKETCH, zoom = zoom))
                for (kind in ScaleKind.entries) for (circle in listOf(false, true)) {
                    g.state.sketchScale = Scale(kind.ordinal % 12, kind)
                    g.state.sketchCircle = circle
                    g.state.sketchRow = kind.ordinal % 4
                    g.state.sketchPhraseSettings = PhraseSettings(4 + kind.ordinal % 13, PhraseRhythm.entries[kind.ordinal % 3], PhraseMotion.entries[kind.ordinal % 4])
                    g.state.sketchPhrase = null
                    g.ctl.normalise()
                    g.draw()
                    assertEquals("${system.id} $kind", 0, g.canvas.others)
                }
                for (ch in 0 until g.session.song.channelCount()) {
                    if (!system.channels[ch].tonal) continue
                    g.state.channel = ch
                    g.ctl.normalise()
                    for (octave in g.ctl.keyboardOctaves()) {
                        g.state.octave = octave
                        g.state.sketchPhrase = null
                        g.draw()
                        assertEquals("${system.id} channel $ch octave $octave", 0, g.canvas.others)
                    }
                }
            }
        }
    }

    @Test fun aTunedSongSaysSoInTheHeaderInAsManyWordsAsThereIsRoomFor() {
        // The Brick has room for the one word; the Deck with small text for the whole caveat.
        for ((zoom, more) in listOf(PaneZoom.NORMAL to 15, PaneZoom.SMALL to 150)) {
            val g = board(if (zoom == PaneZoom.SMALL) 1280 else 1024, if (zoom == PaneZoom.SMALL) 800 else 768) { this.zoom = zoom }
            val plain = g.picture().colours.size
            g.session.setTuning(Tuning("Quarter-comma meantone", listOf(76.0, 193.2, 310.3, 386.3, 503.4, 579.5, 696.6, 772.6, 889.7, 1006.8, 1082.9, 1200.0)))
            g.session.note(null)
            assertTrue("$zoom", g.picture().colours.size > plain + more)
        }
    }

    @Test fun theControllerStillDrivesTheSameState() {
        // The painter only draws what the controller does: the D-pad walks the four rows, A holds and taps as before.
        val g = board()
        assertEquals(1, g.state.sketchRow)
        g.pane.press(Action.DOWN); g.pane.release(Action.DOWN)
        g.pane.press(Action.RIGHT); g.pane.release(Action.RIGHT)
        assertEquals(2, g.state.sketchRow)
        assertEquals(1, g.state.sketchTone)
        g.pane.press(Action.EDIT)
        assertEquals(g.ctl.sketchNote(1), g.notes.last())
        g.pane.release(Action.EDIT)
        g.pane.press(Action.DOWN); g.pane.release(Action.DOWN)
        repeat(ViewController.PHRASE_INSERT) { g.pane.press(Action.RIGHT); g.pane.release(Action.RIGHT) }
        assertEquals(ViewController.PHRASE_INSERT, g.state.sketchPhraseField)
        g.pane.press(Action.EDIT); g.pane.release(Action.EDIT)
        g.draw()
        assertTrue(g.session.canUndo)
        assertTrue(g.session.message!!.startsWith("Inserted phrase"))
    }

    private companion object {
        val D_MINOR = Scale(2, ScaleKind.NATURAL_MINOR)
        val SIZES = listOf(
            Triple(1024, 768, PaneZoom.NORMAL), Triple(1280, 800, PaneZoom.NORMAL), Triple(1920, 1080, PaneZoom.NORMAL),
            Triple(1240, 1080, PaneZoom.NORMAL), Triple(1280, 800, PaneZoom.SMALL),
        )
    }
}
