package org.thortracker.ui.cart

import org.thortracker.AllocationBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.Selection
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.editor.cellAt
import org.thortracker.editor.channelCount
import org.thortracker.model.Song
import org.thortracker.model.Tuning
import org.thortracker.system.SoundSystems
import org.thortracker.system.gb.GbSystem
import org.thortracker.system.nes.NesSystem
import org.thortracker.ui.Align
import org.thortracker.ui.Face
import org.thortracker.ui.PaneView
import org.thortracker.ui.Palette
import org.thortracker.ui.Rect
import org.thortracker.ui.Surface
import org.thortracker.ui.cart.CartKeyboardLayout.Companion.BLACK
import org.thortracker.ui.cart.CartKeyboardLayout.Companion.CHANNEL
import org.thortracker.ui.cart.CartKeyboardLayout.Companion.MODE
import org.thortracker.ui.cart.CartKeyboardLayout.Companion.OCTAVE
import org.thortracker.ui.cart.CartKeyboardLayout.Companion.ROLL_ROW
import org.thortracker.ui.cart.CartKeyboardLayout.Companion.SOUND
import org.thortracker.ui.cart.CartKeyboardLayout.Companion.STEP
import org.thortracker.ui.cart.CartKeyboardLayout.Companion.STRIP_TOP
import org.thortracker.ui.cart.CartKeyboardPainter.Companion.HIT_CELL
import org.thortracker.ui.cart.CartKeyboardPainter.Companion.HIT_KEY

/**
 * The Cartridge Keyboard view's touch, colours and motion. Touches go through the pane, in physical pixels, as a
 * frontend sends them: that covers the registry, the canvas mapping and the painter together. A second painter on
 * the same pane (the probe) lays out exactly as the pane's own and tells the test where things are.
 */
class CartKeyboardPainterTest {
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

    private class Board(
        song: Song, val width: Int, val height: Int,
        val state: ViewState = ViewState(kind = ViewKind.KEYBOARD), palette: Palette = Palette.CARTRIDGE, focused: Boolean = true,
    ) {
        var now = 5_000L
        var frames = 0
        val canvas = Canvas()
        val session = EditorSession(song)
        val pane = PaneView(session, state, 1f, canvas, { now }, { frames++ }).also { it.palette = palette; it.controllerFocused = focused }
        val probe = CartKeyboardPainter(pane)
        val lay get() = probe.lay
        val ctl get() = pane.controller
        val heard = ArrayList<Int>()
        var released = 0

        init {
            session.onAudition = { _, note, _, _ -> heard += note }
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

        /** A point well inside a key: on a black key near its top, on a white key below the black ones. */
        fun keyX(key: Int) = lay.keyX(key) + lay.keyW(key) / 2
        fun keyY(key: Int) = if (BLACK[key]) lay.keysTop + 10 else lay.keysBottom - 20

        /** The middle of a setting's left ([side] -1) or right (1) half. */
        fun cellX(cell: Int, side: Int) = lay.cellX[cell] + lay.cellW[cell] / 2 + side * lay.cellW[cell] / 4
        val cellY get() = STRIP_TOP + 12

        fun tapCell(cell: Int, side: Int) = tap(cellX(cell, side), cellY)

        fun note(row: Int, channel: Int = state.channel) = session.song.cellAt(session.song.orders[0], channel, row)
    }

    private fun writing(row: Int, width: Int = 1024, height: Int = 768, key: Int = 0) =
        Board(GbSystem.demo(), width, height, ViewState(kind = ViewKind.KEYBOARD, entryMode = true, kbKey = key)).also {
            it.session.select(Selection(order = 0, row = row))
            it.draw()
        }

    @Test fun theKeyboardViewHasACartridgePainterThatOnlyFillsRectangles() {
        for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) {
            val g = Board(GbSystem.demo(), 1240, 1080, palette = palette)
            assertTrue(CartPainters.forKind(ViewKind.KEYBOARD, g.pane) is CartKeyboardPainter)
            g.state.entryMode = true
            g.pane.press(Action.EDIT)
            g.draw()
            assertTrue(g.canvas.rects > 500)
            assertEquals(0, g.canvas.others)
        }
        // The other themes keep the original painter: it draws text through the platform.
        val classic = Board(GbSystem.demo(), 1240, 1080, palette = Palette.SLATE)
        assertTrue(classic.canvas.others > 0)
    }

    @Test fun theTouchTargetsAreTheLayoutsKeysAndCellsOnEveryCanvas() {
        for ((w, h, zoom) in listOf(Triple(1024, 768, PaneZoom.NORMAL), Triple(1280, 800, PaneZoom.NORMAL), Triple(1920, 1080, PaneZoom.NORMAL),
            Triple(1240, 1080, PaneZoom.NORMAL), Triple(1280, 800, PaneZoom.SMALL))) {
            val g = Board(GbSystem.demo(), w, h, ViewState(kind = ViewKind.KEYBOARD, zoom = zoom))
            val p = g.pane.px
            val cells = HashSet<Int>()
            for (y in 0 until p.h) for (x in 0 until p.w) {
                val id = g.probe.targetAt(x, y)
                val key = g.lay.keyAt(x, y)
                if (key >= 0) assertEquals("${p.w} x ${p.h} at $x,$y", HIT_KEY + key, id)
                else {
                    assertTrue("${p.w} x ${p.h} at $x,$y is $id", id == -1 || id in HIT_CELL until HIT_CELL + 5)
                    if (id >= 0) cells += id
                }
            }
            assertEquals(5, cells.size)
            // A setting's target is its cell and a little more, so the gaps between cells are not dead.
            for (i in 0 until 5) {
                assertEquals(HIT_CELL + i, g.probe.targetAt(g.lay.cellX[i], STRIP_TOP))
                assertEquals(HIT_CELL + i, g.probe.targetAt(g.lay.cellX[i] + g.lay.cellW[i] - 1, STRIP_TOP + 25))
            }
        }
    }

    @Test fun inListenAKeyOnlyPlays() {
        val g = Board(GbSystem.demo(), 1024, 768, ViewState(kind = ViewKind.KEYBOARD, kbRow = 0, kbField = 3))
        val before = g.session.song
        for (k in listOf(0, 1, 6, 12, 23, 24)) {
            assertTrue(g.down(g.keyX(k), g.keyY(k)))
            assertEquals(k, g.state.kbKey)
            assertEquals(g.ctl.keyNote(k), g.heard.last())
            val released = g.released
            g.up(g.keyX(k), g.keyY(k))
            assertEquals(released + 1, g.released)
            assertFalse(g.pane.touchActive)
        }
        assertEquals(6, g.heard.size)
        assertSame(before, g.session.song)
        assertFalse(g.session.canUndo)
        // Touch moves the key but never the controller's place among the settings.
        assertEquals(0, g.state.kbRow)
        assertEquals(3, g.state.kbField)
    }

    @Test fun inWriteAKeyWritesAtTheSharedCursorAdvancesAndIsOneUndo() {
        val g = writing(row = 5)
        val before = g.session.song
        val key = 7
        assertTrue(g.down(g.keyX(key), g.keyY(key)))
        assertEquals(g.ctl.keyNote(key), g.note(5).note)
        assertEquals(g.state.instrument, g.note(5).instrument)
        assertEquals(6, g.session.selection.row)
        g.up(g.keyX(key), g.keyY(key))
        assertTrue(g.session.canUndo)
        // A black key, on top of the white ones.
        g.tap(g.keyX(6), g.keyY(6))
        assertEquals(g.ctl.keyNote(6), g.note(6).note)
        assertEquals(7, g.session.selection.row)
        g.session.undo()
        assertEquals(g.ctl.keyNote(key), g.note(5).note)
        assertNotEquals(g.ctl.keyNote(6), g.note(6).note)
        g.session.undo()
        assertEquals(before, g.session.song)
    }

    @Test fun aGlidePlaysEveryKeyItCrossesAndWritesOnlyTheFirst() {
        val g = writing(row = 5)
        val after = g.note(6)
        assertTrue(g.down(g.keyX(0), g.keyY(0)))
        g.move(g.keyX(2), g.keyY(2))
        g.move(g.keyX(2) + 1, g.keyY(2))
        g.move(g.keyX(3), g.keyY(3))
        assertEquals(listOf(g.ctl.keyNote(0), g.ctl.keyNote(2), g.ctl.keyNote(3)), g.heard)
        assertEquals(3, g.state.kbKey)
        // Off the keys the last key keeps sounding; back on them the glide goes on.
        g.move(g.lay.cellX[2] + 5, STRIP_TOP + 5)
        g.move(5, 5)
        assertEquals(3, g.heard.size)
        g.move(g.keyX(4), g.keyY(4))
        assertEquals(g.ctl.keyNote(4), g.heard.last())
        assertEquals(0, g.released)
        g.up(g.keyX(4), g.keyY(4))
        assertEquals(1, g.released)
        assertEquals(g.ctl.keyNote(0), g.note(5).note)
        assertEquals(after, g.note(6))
        assertEquals(6, g.session.selection.row)
        g.session.undo()
        assertFalse(g.session.canUndo)
    }

    @Test fun aCancelledTouchLetsTheKeyGoAndClosesItsUndoGroup() {
        val g = writing(row = 5)
        assertTrue(g.down(g.keyX(4), g.keyY(4)))
        g.pane.touchCancel()
        assertFalse(g.pane.touchActive)
        assertEquals(1, g.released)
        g.draw()
        g.tap(g.keyX(5), g.keyY(5))
        // Two notes, two undo steps: the cancelled touch did not leave its group open around the second.
        g.session.undo()
        assertEquals(g.ctl.keyNote(4), g.note(5).note)
        assertTrue(g.session.canUndo)
    }

    @Test fun aKeyPastTheChipsRangeSaysSoAndNeitherPlaysNorWrites() {
        val g = writing(row = 5)
        g.state.octave = g.ctl.keyboardOctaves().last
        g.draw()
        assertFalse(g.ctl.keyPlayable(24))
        val before = g.session.song
        assertTrue(g.down(g.keyX(24), g.keyY(24)))
        g.up(g.keyX(24), g.keyY(24))
        assertTrue(g.session.message!!.startsWith("Above"))
        assertTrue(g.heard.isEmpty())
        assertSame(before, g.session.song)
        // The gap is drawn as one: dusk where the ivory would be.
        g.picture()
        assertEquals(Cart.DUSK, g.colourAt(g.keyX(24), g.lay.keysTop + 20))
        assertEquals(Cart.BONE, g.colourAt(g.lay.keyX(23) + 3, g.lay.keysBottom - 40))
    }

    @Test fun theSettingsStepDownOnTheirLeftHalfAndUpOnTheirRightAsTheOriginalCellsDo() {
        val g = Board(GbSystem.demo(), 1024, 768)
        assertEquals(0, g.state.channel)
        assertTrue(g.tapCell(CHANNEL, 1))
        assertEquals(1, g.state.channel)
        assertEquals(1, g.session.selection.channel)
        g.tapCell(CHANNEL, -1)
        g.tapCell(CHANNEL, -1)
        assertEquals(0, g.state.channel)
        repeat(9) { g.tapCell(CHANNEL, 1) }
        assertEquals(g.session.song.channelCount() - 1, g.state.channel)
        g.ctl.setKeyboardChannel(0)

        assertEquals(1, g.state.instrument)
        g.tapCell(SOUND, 1)
        g.tapCell(SOUND, 1)
        assertEquals(3, g.state.instrument)
        assertEquals(3, g.session.selection.instrument)
        g.tapCell(SOUND, -1)
        assertEquals(2, g.state.instrument)

        assertEquals(4, g.state.octave)
        g.tapCell(OCTAVE, 1)
        assertEquals(5, g.state.octave)
        repeat(12) { g.tapCell(OCTAVE, 1) }
        assertEquals(g.ctl.keyboardOctaves().last, g.state.octave)
        repeat(12) { g.tapCell(OCTAVE, -1) }
        assertEquals(g.ctl.keyboardOctaves().first, g.state.octave)

        assertEquals(1, g.session.step)
        g.tapCell(STEP, 1)
        assertEquals(2, g.session.step)
        repeat(3) { g.tapCell(STEP, -1) }
        assertEquals(0, g.session.step)

        assertFalse(g.state.entryMode)
        g.tapCell(MODE, -1)
        assertTrue(g.state.entryMode)
        g.tapCell(MODE, 1)
        assertFalse(g.state.entryMode)

        // Nothing here plays, edits the song or moves the controller's cursor.
        assertTrue(g.heard.isEmpty())
        assertFalse(g.session.canUndo)
        assertEquals(1, g.state.kbRow)
        assertEquals(0, g.state.kbField)
    }

    @Test fun aSettingActsWhereTheFingerLiftsAndNotAtAllOnceItHasLeftTheCell() {
        val g = Board(GbSystem.demo(), 1024, 768)
        // Down on the left half, up on the right: one step up.
        assertTrue(g.down(g.cellX(OCTAVE, -1), g.cellY))
        g.move(g.cellX(OCTAVE, 1), g.cellY)
        g.up(g.cellX(OCTAVE, 1), g.cellY)
        assertEquals(5, g.state.octave)
        // Slid off onto the keys, or onto the next cell: nothing, and no key sounds.
        assertTrue(g.down(g.cellX(OCTAVE, 1), g.cellY))
        g.move(g.keyX(7), g.keyY(7))
        g.up(g.keyX(7), g.keyY(7))
        assertTrue(g.down(g.cellX(OCTAVE, 1), g.cellY))
        g.up(g.cellX(STEP, 1), g.cellY)
        assertEquals(5, g.state.octave)
        assertEquals(1, g.session.step)
        assertTrue(g.heard.isEmpty())
        // Cancelled: nothing either.
        assertTrue(g.down(g.cellX(MODE, 1), g.cellY))
        g.pane.touchCancel()
        assertFalse(g.state.entryMode)
    }

    @Test fun theHeaderAndTheRollTakeNoTouch() {
        val g = Board(GbSystem.demo(), 1240, 1080)
        assertTrue(g.lay.rollRows > 0)
        assertFalse(g.tap(20, 8))
        assertFalse(g.tap(g.keyX(7), g.lay.rollTop + 20))
        assertFalse(g.tap(1, g.lay.keysTop + 30))
        assertFalse(g.pane.touchActive)
    }

    @Test fun theModeIsTheFeltTheLampAndTheSwitchAndNeverALaneColour() {
        for ((w, h) in listOf(1024 to 768, 1240 to 1080)) {
            val g = Board(GbSystem.demo(), w, h, ViewState(kind = ViewKind.KEYBOARD, channel = 2))
            val felt = g.lay.frameTop + 2
            g.picture()
            assertEquals(Cart.SLATE, g.colourAt(g.lay.keysLeft + 30, felt))
            assertEquals(Cart.DEEP, g.colourAt(9, 9))
            g.tapCell(MODE, 1)
            g.picture()
            assertEquals(CartKeyboardPainter.FELT, g.colourAt(g.lay.keysLeft + 30, felt))
            assertEquals(CartKeyboardPainter.FELT, g.colourAt(g.lay.keysRight - 30, felt + 1))
            assertEquals(CartKeyboardPainter.FELT, g.colourAt(9, 10))
            for (lane in 0 until 8) assertNotEquals(Cart.lane(lane), CartKeyboardPainter.FELT)
        }
    }

    @Test fun aSoundingKeyTurnsItsChannelsColourUnderAWhiteLamp() {
        for (key in listOf(4, 6)) {
            val g = Board(GbSystem.demo(), 1024, 768, ViewState(kind = ViewKind.KEYBOARD, channel = 2, kbKey = key))
            g.pane.press(Action.EDIT)
            g.pane.draw(g.width, g.height)
            g.now += 1_000L
            g.picture()
            assertEquals(Cart.lane(2), g.colourAt(g.keyX(key), g.lay.keysTop + 30))
            assertEquals(Cart.WHITE, g.colourAt(g.keyX(key), g.lay.frameTop + 2))
            assertEquals(Cart.SLATE, g.colourAt(g.keyX(key) + 2 * g.lay.white, g.lay.frameTop + 2))
            g.pane.release(Action.EDIT)
            g.pane.draw(g.width, g.height)
            g.now += 1_000L
            g.picture()
            assertNotEquals(Cart.lane(2), g.colourAt(g.keyX(key), g.lay.keysTop + 30))
            assertEquals(Cart.SLATE, g.colourAt(g.keyX(key), g.lay.frameTop + 2))
        }
        // A held on the settings strip changes a setting and lights no key; X lights the key from there too.
        val g = Board(GbSystem.demo(), 1024, 768, ViewState(kind = ViewKind.KEYBOARD, kbRow = 0, kbField = 3, kbKey = 4))
        g.pane.press(Action.EDIT)
        g.picture()
        assertEquals(Cart.BONE, g.colourAt(g.keyX(4), g.lay.keysTop + 30))
        g.pane.release(Action.EDIT)
        g.pane.press(Action.AUDITION)
        g.pane.draw(g.width, g.height)
        g.now += 1_000L
        g.picture()
        assertEquals(Cart.lane(0), g.colourAt(g.keyX(4), g.lay.keysTop + 30))
    }

    @Test fun theCursorsKeyIsGoldHereAndFogWhenAnotherDisplayHasTheController() {
        val here = Board(GbSystem.demo(), 1024, 768, ViewState(kind = ViewKind.KEYBOARD, kbKey = 4))
        here.picture()
        assertEquals(CartKeyboardPainter.HERE_KEY, here.colourAt(here.keyX(4), here.lay.keysBottom - 40))
        assertEquals(Cart.GOLD, here.colourAt(here.lay.keyX(4) + 1, here.lay.blackBottom + 3))
        val there = Board(GbSystem.demo(), 1024, 768, ViewState(kind = ViewKind.KEYBOARD, kbKey = 4), focused = false)
        there.picture()
        assertEquals(CartKeyboardPainter.THERE_KEY, there.colourAt(there.keyX(4), there.lay.keysBottom - 40))
        assertEquals(Cart.FOG, there.colourAt(there.lay.keyX(4) + 1, there.lay.blackBottom + 3))
        // On the settings strip no key is marked.
        val strip = Board(GbSystem.demo(), 1024, 768, ViewState(kind = ViewKind.KEYBOARD, kbKey = 4, kbRow = 0))
        strip.picture()
        assertEquals(Cart.BONE, strip.colourAt(strip.keyX(4), strip.lay.keysBottom - 40))
    }

    @Test fun theRollShowsAWrittenNoteOverTheKeyThatWroteIt() {
        val g = writing(row = 5, width = 1240, height = 1080)
        val rows = g.lay.rollRows
        assertTrue(rows >= 3)
        fun rowY(fromBottom: Int) = g.lay.rollTop + 2 + (rows - 1 - fromBottom) * ROLL_ROW + 4
        for (key in listOf(7, 10)) {
            g.tap(g.keyX(key), g.keyY(key))
            g.now += 1_000L
            g.picture()
            // The cursor has advanced a row, so the note stands in the row just above the write position.
            assertEquals(Cart.lane(0), g.colourAt(g.keyX(key), rowY(1)))
            assertNotEquals(Cart.lane(0), g.colourAt(g.keyX(key), rowY(0)))
        }
        // The first of the two has moved up a row.
        assertEquals(Cart.lane(0), g.colourAt(g.keyX(7), rowY(2)))
        // The write position is underlined in gold while keys write, in fog while they only play.
        val line = g.lay.rollTop + 2 + rows * ROLL_ROW - 1
        assertEquals(Cart.GOLD, g.colourAt(g.keyX(0), line))
        g.state.entryMode = false
        g.picture()
        assertEquals(Cart.FOG, g.colourAt(g.keyX(0), line))
        // Above the song's first row the roll is bare: at row 1 only two of its rows are pattern.
        g.session.select(Selection(order = 0, row = 1))
        g.picture()
        assertEquals(Cart.DUSK, g.colourAt(g.lay.keysLeft + 3, rowY(2)))
        assertEquals(Cart.DUSK, g.colourAt(g.lay.keysLeft + 3, rowY(rows - 1)))
        assertNotEquals(Cart.DUSK, g.colourAt(g.lay.keysLeft + 3, rowY(1) + 2))
        // Above a later order's first row come the last rows of the order before it.
        val song = g.session.song
        val last = song.patterns[song.orders[0]].length - 1
        g.session.setCell(song.orders[0], 0, last, org.thortracker.model.Cell(g.ctl.keyNote(12), 1))
        g.session.select(Selection(order = 1, row = 0))
        g.picture()
        assertEquals(Cart.lane(0), g.colourAt(g.keyX(12), rowY(1)))
        assertEquals("a line where the pattern begins", Cart.SLATE, g.colourAt(g.keyX(0), rowY(0) - 4))
    }

    @Test fun fullAnimatesAStrikeAWriteAndASettingAndSettlesAndBasicNeverAsksForAFrame() {
        for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) {
            val g = Board(GbSystem.demo(), 1240, 1080, ViewState(kind = ViewKind.KEYBOARD, entryMode = true, kbKey = 7), palette)
            g.session.select(Selection(order = 0, row = 5))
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
            moves("a key struck and a note written") { g.pane.press(Action.EDIT) }
            moves("a key let go") { g.pane.release(Action.EDIT) }
            moves("a touched key") { g.down(g.keyX(3), g.keyY(3)) }
            moves("a glide") { g.move(g.keyX(5), g.keyY(5)) }
            moves("a lifted finger") { g.pane.touchUp(0f, 0f) }
            moves("a changed octave") { g.state.octave++ }
            moves("a flipped mode") { g.state.entryMode = false }
            moves("a changed channel") { g.ctl.setKeyboardChannel(2) }
        }
    }

    @Test fun basicAndFullAreTheSamePixelsAtRest() {
        for (state in listOf(
            ViewState(kind = ViewKind.KEYBOARD, kbKey = 4),
            ViewState(kind = ViewKind.KEYBOARD, entryMode = true, kbKey = 6),
            ViewState(kind = ViewKind.KEYBOARD, kbRow = 0, kbField = 2),
        )) {
            val pictures = listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC).map { palette ->
                val g = Board(GbSystem.demo(), 1240, 1080, state.copy(), palette)
                g.session.select(Selection(order = 0, row = 9))
                g.pane.press(Action.EDIT)
                g.pane.draw(g.width, g.height)
                g.now += 60_000L // a whole number of blinks later
                g.picture()
                g.canvas.boxes.map { it.toList() } to g.canvas.colours.toList()
            }
            assertTrue(pictures[0].second.size > 500)
            assertEquals(pictures[0], pictures[1])
        }
    }

    @Test fun aSampleChannelNamesItsMappedKeysAndATunedSongNamesItsTuning() {
        // Names stand upright on the Brick's narrow keys: more fills than the same keyboard on a channel without them.
        fun fills(channel: Int, instrument: Int): Int {
            val g = Board(NesSystem.demo(), 1024, 768, ViewState(kind = ViewKind.KEYBOARD, channel = channel, instrument = instrument, octave = 3, kbRow = 0))
            return g.picture().colours.size
        }
        assertTrue(fills(4, 10) > fills(0, 10) + 40)

        val g = Board(GbSystem.demo(), 1024, 768)
        val plain = g.picture().colours.size
        g.session.setTuning(Tuning("Quarter-comma meantone", listOf(76.0, 193.2, 310.3, 386.3, 503.4, 579.5, 696.6, 772.6, 889.7, 1006.8, 1082.9, 1200.0)))
        g.session.note(null)
        assertTrue(g.picture().colours.size > plain + 40)
    }

    @Test fun aRestingScreenBuildsNothingPerFrame() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean
        assumeTrue("needs per-thread allocation counts", bean != null && bean.isThreadAllocatedMemorySupported)
        val boards = listOf(
            "brick" to Board(GbSystem.demo(), 1024, 768),
            "thor-bottom, writing" to writing(row = 20, width = 1240, height = 1080, key = 6),
            "brick, samples" to Board(NesSystem.demo(), 1024, 768, ViewState(kind = ViewKind.KEYBOARD, channel = 4, instrument = 10, octave = 3)),
            "deck, key held" to Board(GbSystem.demo(), 1280, 800).also { it.pane.press(Action.EDIT) },
        )
        for ((name, g) in boards) {
            val area = Rect(0f, 0f, g.width.toFloat(), g.height.toFloat())
            g.now += 5_000L
            g.draw()
            repeat(300) { g.probe.draw(g.canvas, area) }
            val thread = Thread.currentThread().id
            // The least of three rounds: the JVM now and then charges a one-off few kilobytes of its own to the thread.
            var perFrame = Long.MAX_VALUE
            repeat(3) {
                val before = bean!!.getThreadAllocatedBytes(thread)
                repeat(200) { g.probe.draw(g.canvas, area) }
                perFrame = minOf(perFrame, (bean.getThreadAllocatedBytes(thread) - before) / 200)
            }
            assertTrue("$name: $perFrame bytes allocated per frame", perFrame <= AllocationBudget.bytes)
        }
    }

    @Test fun everySystemsKeyboardDrawsAndPlaysOnEveryChannel() {
        for (system in SoundSystems.ALL) {
            if (ViewKind.KEYBOARD !in system.views) continue
            for (song in listOf(system.blank(), system.demo())) {
                val g = Board(song, 1240, 1080, ViewState(kind = ViewKind.KEYBOARD, entryMode = true))
                for (ch in 0 until song.channelCount()) {
                    g.ctl.setKeyboardChannel(ch)
                    g.draw()
                    for (octave in g.ctl.keyboardOctaves()) {
                        g.state.octave = octave
                        g.draw()
                        assertEquals("${system.id} channel $ch octave $octave", 0, g.canvas.others)
                    }
                    g.tap(g.keyX(12), g.keyY(12))
                    g.tap(g.keyX(1), g.keyY(1))
                }
            }
        }
    }

    @Test fun theControllerStillDrivesTheSameState() {
        // The painter only draws what the controller does: A on a key in Write writes through the same path as a touch.
        val g = writing(row = 5, key = 4)
        g.pane.press(Action.EDIT)
        g.pane.release(Action.EDIT)
        g.draw()
        assertEquals(g.ctl.keyNote(4), g.note(5).note)
        assertEquals(6, g.session.selection.row)
        assertTrue(g.session.canUndo)
    }
}
