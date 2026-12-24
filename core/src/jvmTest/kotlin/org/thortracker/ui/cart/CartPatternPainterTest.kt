package org.thortracker.ui.cart

import org.thortracker.AllocationBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.audio.PlaybackPosition
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.editor.channelCount
import org.thortracker.model.Cell
import org.thortracker.model.Scale
import org.thortracker.model.ScaleKind
import org.thortracker.model.Song
import org.thortracker.model.Songs
import org.thortracker.system.gb.GbSystem
import org.thortracker.system.opl3.Opl3System
import org.thortracker.system.studio.StudioSound
import org.thortracker.ui.Align
import org.thortracker.ui.Face
import org.thortracker.ui.PaneView
import org.thortracker.ui.Palette
import org.thortracker.ui.Rect
import org.thortracker.ui.Surface
import org.thortracker.ui.cart.CartPatternLayout.Companion.HEADER
import org.thortracker.ui.cart.CartPatternLayout.Companion.ROW
import org.thortracker.ui.cart.CartPatternPainter.Companion.CHIP_FOLLOW
import org.thortracker.ui.cart.CartPatternPainter.Companion.CHIP_OCTAVE
import org.thortracker.ui.cart.CartPatternPainter.Companion.CHIP_SCALE
import org.thortracker.ui.cart.CartPatternPainter.Companion.CHIP_STEP
import org.thortracker.ui.cart.CartPatternPainter.Companion.CHIP_STRIP
import org.thortracker.ui.cart.CartPatternPainter.Companion.CHIP_TRACK
import org.thortracker.ui.cart.CartPatternPainter.Companion.HIT_CHIP
import org.thortracker.ui.cart.CartPatternPainter.Companion.HIT_ORDERS
import org.thortracker.ui.cart.CartPatternPainter.Companion.HIT_PANEL
import org.thortracker.ui.cart.CartPatternPainter.Companion.HIT_SCROLL_LEFT
import org.thortracker.ui.cart.CartPatternPainter.Companion.HIT_SCROLL_RIGHT

/**
 * The Cartridge Pattern view's touch and motion. Touches go through the pane, in physical pixels, as a frontend sends
 * them: that covers the registry, the canvas mapping and the painter together. A second painter on the same pane
 * (the probe) lays out exactly as the pane's own and tells the test where things are.
 */
class CartPatternPainterTest {
    /** Counts what reaches the platform: the Cartridge look may only fill rectangles. */
    private class Canvas : Surface {
        var rects = 0
        var others = 0
        override fun fillRect(l: Float, t: Float, r: Float, b: Float, color: Int) { rects++ }
        override fun fillRound(l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) { others++ }
        override fun strokeRect(l: Float, t: Float, r: Float, b: Float, color: Int, width: Float, radius: Float) { others++ }
        override fun line(x0: Float, y0: Float, x1: Float, y1: Float, color: Int, width: Float) { others++ }
        override fun fillCircle(cx: Float, cy: Float, radius: Float, color: Int) { others++ }
        override fun strokeCircle(cx: Float, cy: Float, radius: Float, color: Int, width: Float) { others++ }
        override fun polyline(xs: FloatArray, ys: FloatArray, count: Int, color: Int, width: Float) { others++ }
        override fun text(s: String, x: Float, top: Float, h: Float, color: Int, face: Face, bold: Boolean, size: Float, align: Align) { others++ }
        override fun textWidth(s: String, face: Face, bold: Boolean, size: Float) = s.length * size / 2
    }

    private class Grid(song: Song, val width: Int, val height: Int, val state: ViewState = ViewState(), palette: Palette = Palette.CARTRIDGE) {
        var now = 0L
        var frames = 0
        val canvas = Canvas()
        val session = EditorSession(song)
        val pane = PaneView(session, state, 1f, canvas, { now }, { frames++ }).also { it.palette = palette }
        val probe = CartPatternPainter(pane)
        val lay get() = probe.lay
        val ctl get() = pane.controller

        init { draw() }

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

        fun down(x: Int, y: Int): Boolean = pane.touchDown(pane.px.px(x) + 1f, pane.px.py(y) + 1f)
        fun move(x: Int, y: Int) = pane.touchMove(pane.px.px(x) + 1f, pane.px.py(y) + 1f)
        fun up(x: Int, y: Int) { pane.touchUp(pane.px.px(x) + 1f, pane.px.py(y) + 1f); draw() }

        /** A tap at a canvas pixel; false when nothing took it. */
        fun tap(x: Int, y: Int): Boolean {
            val took = down(x, y)
            if (took) up(x, y) else draw()
            return took
        }

        fun tap(at: Pair<Int, Int>?): Boolean = tap(at!!.first, at.second)

        /** A canvas pixel whose touch target is [id]: the middle one in reading order, or null when it is not drawn. */
        fun spot(id: Int): Pair<Int, Int>? {
            val found = ArrayList<Pair<Int, Int>>()
            for (y in 0 until pane.px.h) for (x in 0 until pane.px.w) if (probe.targetAt(x, y) == id) found += x to y
            return found.getOrNull(found.size / 2)
        }

        /** The topmost row of target [id]. */
        fun top(id: Int): Int = (0 until pane.px.h).first { y -> (0 until pane.px.w).any { x -> probe.targetAt(x, y) == id } }
    }

    @Test fun thePatternViewHasACartridgePainterThatOnlyFillsRectangles() {
        for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) {
            val g = Grid(GbSystem.demo(), 1920, 1080, palette = palette)
            assertTrue(CartPainters.forKind(ViewKind.PATTERN, g.pane) is CartPatternPainter)
            g.state.scalePanel = true
            g.state.mark = true
            g.pane.playback = PlaybackPosition(playing = true, order = 0, row = 3)
            g.draw()
            assertTrue(g.canvas.rects > 500)
            assertEquals(0, g.canvas.others)
        }
        // The other themes keep the original painter: it draws text through the platform.
        val classic = Grid(GbSystem.demo(), 1920, 1080, palette = Palette.SLATE)
        assertTrue(classic.canvas.others > 0)
    }

    @Test fun aTapPutsTheCursorOnThatRowLaneAndFieldAndPublishesIt() {
        val g = Grid(GbSystem.demo(), 1024, 768)
        for (field in 0..3) {
            assertTrue(g.tap(g.lay.textX(2, field) + 2, g.lay.rowTop(5) + 4))
            assertEquals(2, g.state.channel)
            assertEquals(5, g.state.row)
            assertEquals(field, g.state.field)
        }
        assertEquals(5, g.session.selection.row)
        assertEquals(2, g.session.selection.channel)
        // The row numbers move the cursor to that row and keep its lane and field.
        assertTrue(g.tap(4, g.lay.rowTop(9) + 4))
        assertEquals(9, g.state.row)
        assertEquals(2, g.state.channel)
        assertEquals(3, g.state.field)
        // Below the pattern's last row nothing is selected.
        g.session.setPatternLength(0, 4)
        g.draw()
        g.tap(g.lay.textX(0, 0), g.lay.rowTop(10) + 4)
        assertTrue(g.state.row < 4)
    }

    @Test fun aMouseDragMarksACellBlockAndTheNextClickClearsIt() {
        val g = Grid(GbSystem.demo(), 1024, 768)
        fun down(ch: Int, row: Int) = g.pane.touchDown(g.pane.px.px(g.lay.textX(ch, 0)) + 1f,
            g.pane.px.py(g.lay.rowTop(row) + 4) + 1f, mouse = true)
        assertTrue(down(1, 4))
        g.move(g.lay.textX(2, 0), g.lay.rowTop(8) + 4)
        g.up(g.lay.textX(2, 0), g.lay.rowTop(8) + 4)
        assertTrue(g.state.mark)
        assertEquals(1, g.state.markChannel)
        assertEquals(4, g.state.markRow)
        assertEquals(2, g.state.channel)
        assertEquals(8, g.state.row)
        assertTrue(down(1, 4))
        g.up(g.lay.textX(1, 0), g.lay.rowTop(4) + 4)
        assertFalse(g.state.mark)
        assertEquals(4, g.session.selection.row)
    }

    @Test fun aDragScrollsByWholeRowsAndLeavesTheCursorAlone() {
        val g = Grid(GbSystem.demo(), 1024, 768)
        val x = g.lay.textX(1, 0)
        val y = g.lay.rowTop(10) + 4
        assertTrue(g.down(x, y))
        g.move(x, y - 4 * ROW)
        assertEquals(4, g.state.scroll)
        g.move(x, y - 6 * ROW - 3)
        assertEquals(6, g.state.scroll)
        g.up(x, y - 6 * ROW - 3)
        assertEquals("the view stays where it was dragged to", 6, g.state.scroll)
        assertEquals(0, g.state.row)
        assertEquals(0, g.state.channel)
        // The next controller move brings the cursor back into view.
        g.pane.press(Action.DOWN)
        g.draw()
        assertEquals(0, g.state.scroll)

        // A touch that barely moves is a tap.
        assertTrue(g.down(x, y))
        g.move(x, y + 3)
        g.up(x, y + 3)
        assertEquals(10, g.state.row)
        assertEquals(1, g.state.channel)
    }

    @Test fun theHeaderChipsDoWhatTheOriginalChipsDo() {
        val g = Grid(GbSystem.demo(), 1024, 768)
        assertTrue(g.state.followPlayback)
        g.tap(g.spot(HIT_CHIP + CHIP_FOLLOW))
        assertFalse(g.state.followPlayback)
        g.tap(g.spot(HIT_CHIP + CHIP_FOLLOW))
        assertTrue(g.state.followPlayback)

        assertEquals(1, g.session.step)
        val steps = List(5) { g.tap(g.spot(HIT_CHIP + CHIP_STEP)); g.session.step }
        assertEquals(listOf(2, 3, 4, 0, 1), steps)

        assertEquals(4, g.state.octave)
        val octaves = List(5) { g.tap(g.spot(HIT_CHIP + CHIP_OCTAVE)); g.state.octave }
        assertEquals(listOf(5, 6, 7, 3, 4), octaves)

        g.tap(g.spot(HIT_CHIP + CHIP_SCALE))
        assertTrue(g.state.scalePanel)
        g.tap(g.spot(HIT_CHIP + CHIP_SCALE))
        assertFalse(g.state.scalePanel)
        // Nothing else in the header takes a touch.
        assertFalse(g.tap(20, 8))
    }

    @Test fun everyChipStaysReachableOnEveryCanvasHoweverMuchTheHeaderHolds() {
        val long = GbSystem.demo().let { s ->
            s.copy(patterns = s.patterns.mapIndexed { i, p -> if (i == 0) p.copy(name = "A long pattern name", scale = Scale(3, ScaleKind.PHRYGIAN_DOMINANT), length = 24) else p })
        }
        val studio = StudioSound().system.demo()
        for ((w, h) in listOf(1024 to 768, 1280 to 800, 1920 to 1080, 1240 to 1080)) {
            for ((song, chips) in listOf(GbSystem.demo() to 4, long to 4, studio to if (studio.channelCount() < StudioSound.MAX_TRACKS) 6 else 5)) {
                val g = Grid(song, w, h)
                val spots = (0 until 6).mapNotNull { g.spot(HIT_CHIP + it) }
                assertEquals("${song.title} at $w x $h", chips, spots.size)
                assertTrue("chips stay on the canvas", spots.all { it.first in 0 until g.pane.px.w })
            }
        }
        assertEquals(1, Grid(GbSystem.demo(), 1024, 768).probe.chipLevel) // the Brick drops only the word SCALE
        assertEquals(0, Grid(GbSystem.demo(), 1920, 1080).probe.chipLevel)
        assertEquals(3, Grid(studio, 1024, 768).probe.chipLevel)
    }

    @Test fun thePanelReachesTheSameControllerCallsAsTheOriginal() {
        val g = Grid(GbSystem.demo(), 1024, 768)
        g.tap(g.spot(HIT_CHIP + CHIP_SCALE))
        assertNotNull(g.spot(HIT_PANEL))
        assertNull("one-column systems have no Columns row", g.spot(CartPatternPanel.COLUMNS_NEXT))

        g.tap(g.spot(CartPatternPanel.KEY + 2))
        assertEquals(2, g.ctl.patternScale.root)
        g.tap(g.spot(CartPatternPanel.SCALE_NEXT))
        assertEquals(ScaleKind.MAJOR, g.ctl.patternScale.kind)
        g.tap(g.spot(CartPatternPanel.SCALE_PREV))
        assertEquals(ScaleKind.CHROMATIC, g.ctl.patternScale.kind)
        g.tap(g.spot(CartPatternPanel.SCALE_NEXT))

        g.tap(g.spot(CartPatternPanel.LENGTH_PREV))
        val shorter = g.ctl.patternLength
        assertTrue(shorter < Songs.ROWS)
        g.tap(g.spot(CartPatternPanel.LENGTH_NEXT))
        assertTrue(g.ctl.patternLength > shorter)

        // A row's label moves the pointer there without changing anything.
        val before = g.session.song
        for ((id, field) in listOf(CartPatternPanel.ROW_LENGTH to 2, CartPatternPanel.ROW_SCALE to 1, CartPatternPanel.ROW_ROOT to 0,
            CartPatternPanel.ROW_FIT to ViewController.SCALE_FIT_FIELD)) {
            g.tap(g.top(id).let { y -> (0 until g.pane.px.w).first { x -> g.probe.targetAt(x, y + 6) == id } + 2 to y + 6 })
            assertEquals(field, g.state.scaleField)
        }
        assertTrue(before === g.session.song)

        g.state.scaleField = 0
        g.tap(g.spot(CartPatternPanel.FIT))
        assertEquals(ViewController.SCALE_FIT_FIELD, g.state.scaleField)
        assertTrue("Fit moved the notes that were off the scale", before !== g.session.song)

        g.tap(g.spot(CartPatternPanel.DONE))
        assertFalse(g.state.scalePanel)

        // A touch outside the panel puts it away and acts as usual.
        g.tap(g.spot(HIT_CHIP + CHIP_SCALE))
        assertTrue(g.state.scalePanel)
        assertTrue(g.tap(g.lay.textX(0, 0) + 2, g.lay.rowTop(20) + 4))
        assertFalse(g.state.scalePanel)
        assertEquals(20, g.state.row)
    }

    @Test fun thePanelStepsTheShownEffectColumnsOnSeveralColumnSystems() {
        val g = Grid(Opl3System.demo(), 1280, 800, ViewState(scalePanel = true, zoom = PaneZoom.SMALL))
        g.ctl.setShownColumns(0, 2)
        g.draw()
        g.tap(g.spot(CartPatternPanel.COLUMNS_NEXT))
        assertEquals(ViewController.SCALE_COLUMNS_FIELD, g.state.scaleField)
        assertEquals(3, g.ctl.shownColumns(0))
        g.tap(g.spot(CartPatternPanel.COLUMNS_PREV))
        g.tap(g.spot(CartPatternPanel.COLUMNS_PREV))
        assertEquals(1, g.ctl.shownColumns(0))
        g.state.scaleField = 0
        g.tap(g.top(CartPatternPanel.ROW_COLUMNS).let { y -> (0 until g.pane.px.w).first { x -> g.probe.targetAt(x, y + 6) == CartPatternPanel.ROW_COLUMNS } + 2 to y + 6 })
        assertEquals(ViewController.SCALE_COLUMNS_FIELD, g.state.scaleField)
        assertEquals(1, g.ctl.shownColumns(0))
    }

    @Test fun laneHeadersSelectAChannelAndTheArrowsReachLanesOutOfView() {
        val g = Grid(Opl3System.demo(), 1024, 768)
        assertEquals(0, g.lay.first)
        assertTrue(g.lay.last < g.session.song.channelCount() - 1)
        assertNull(g.spot(HIT_SCROLL_LEFT))
        assertTrue(g.tap(g.lay.x[1] + 5, HEADER + 8))
        assertEquals(1, g.state.channel)

        val last = g.lay.last
        g.tap(g.spot(HIT_SCROLL_RIGHT))
        assertEquals(last + 1, g.state.channel)
        assertTrue(g.state.channel in g.lay.first..g.lay.last)
        assertTrue(g.lay.first > 0)

        val first = g.lay.first
        g.tap(g.spot(HIT_SCROLL_LEFT))
        assertEquals(first - 1, g.state.channel)
        assertEquals(first - 1, g.lay.first)
        assertEquals(g.state.channel, g.session.selection.channel)
    }

    @Test fun aCollapsedLaneOnlyEverSelectsItsNote() {
        val g = Grid(GbSystem.demo(), 1024, 768, ViewState(collapsedChannels = setOf(1), field = 3))
        assertEquals(CartPatternLayout.COLLAPSED, g.lay.lw[1])
        assertTrue(g.tap(g.lay.x[1] + g.lay.lw[1] - 2, g.lay.rowTop(3) + 4))
        assertEquals(1, g.state.channel)
        assertEquals(0, g.state.field)
        // The lane beside it starts exactly where the collapsed one ends.
        assertTrue(g.tap(g.lay.x[1] + g.lay.lw[1], g.lay.rowTop(3) + 4))
        assertEquals(2, g.state.channel)
    }

    @Test fun theOrderListSelectsAnOrderAndDropsTheMark() {
        val g = Grid(GbSystem.demo(), 1920, 1080, ViewState(mark = true, markRow = 2, row = 6))
        assertTrue(g.lay.inspector)
        val top = g.top(HIT_ORDERS)
        assertTrue(g.tap(g.lay.inspectorLeft + 20, top + 2 * 9 + 3))
        assertEquals(2, g.state.order)
        assertFalse(g.state.mark)
        assertEquals(2, g.session.selection.order)
        // The words above the list take no touch.
        assertFalse(g.tap(g.lay.inspectorLeft + 20, HEADER + 8))
        assertEquals(2, g.state.order)
    }

    @Test fun studioChipsAndTheCurrentLaneHeaderOpenTheStripAndAddTracks() {
        val song = StudioSound().system.demo()
        assumeTrue(song.channelCount() < StudioSound.MAX_TRACKS)
        val g = Grid(song, 1024, 768)
        val tracks = song.channelCount()
        g.tap(g.spot(HIT_CHIP + CHIP_TRACK))
        assertEquals(tracks + 1, g.session.song.channelCount())
        assertEquals(tracks, g.state.channel)
        assertTrue(g.state.channel in g.lay.first..g.lay.last)

        // The cursor's own lane header opens that track's strip; another lane's only moves the cursor.
        val other = g.lay.first
        g.tap(g.lay.x[other] + 5, HEADER + 8)
        assertEquals(other, g.state.channel)
        assertEquals(ViewKind.PATTERN, g.state.kind)
        g.tap(g.lay.x[other] + 5, HEADER + 8)
        assertEquals(ViewKind.STUDIO_STRIP, g.state.kind)
        assertTrue(g.state.pinned)

        val h = Grid(song, 1024, 768, ViewState(pinned = false))
        h.tap(h.spot(HIT_CHIP + CHIP_STRIP))
        assertEquals(ViewKind.STUDIO_STRIP, h.state.kind)
        assertTrue(h.state.pinned)
    }

    @Test fun fullAnimatesAnEditAndSettlesAndBasicNeverAsksForAFrame() {
        for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) {
            val g = Grid(GbSystem.demo(), 1024, 768, ViewState(channel = 1, row = 7), palette)
            g.now = 5_000L
            g.asked()
            assertEquals("${palette.id}: a resting screen asks for nothing", 0, g.asked())

            // A written note: the hammer, the lane's bump and its meter run for a third of a second in Full.
            g.session.setCell(0, 1, 7, Cell(52, 2))
            val first = g.asked()
            g.now += 100L
            val during = g.asked()
            if (palette.basic) assertEquals(0, first + during) else assertTrue(first > 0 && during > 0)
            g.now += 400L
            g.asked()
            assertEquals("${palette.id}: settled after the strike", 0, g.asked())

            // The playhead reaching a note: the hop and the bump, then rest until the next row.
            g.pane.playback = PlaybackPosition(playing = true, order = 0, row = 0)
            val arrived = g.asked()
            if (palette.basic) assertEquals(0, arrived) else assertTrue(arrived > 0)
            g.now += 400L
            g.asked()
            assertEquals("${palette.id}: settled between rows", 0, g.asked())
        }
    }

    @Test fun aRestingScreenBuildsNothingPerFrame() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean
        assumeTrue("needs per-thread allocation counts", bean != null && bean.isThreadAllocatedMemorySupported)
        // Nothing at all, on the Brick's screen and beside the inspector on a wide one. (CartFont finds every glyph,
        // the signs outside ASCII too, by array index and a scan of a CharArray: it boxes nothing.)
        for ((width, height) in listOf(1024 to 768, 1920 to 1080)) {
            val g = Grid(GbSystem.demo(), width, height)
            val area = Rect(0f, 0f, width.toFloat(), height.toFloat())
            g.now = 5_000L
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
            println("cartpat-alloc $width x $height: $perFrame bytes a frame")
            assertTrue("$width x $height: $perFrame bytes allocated per frame", perFrame <= AllocationBudget.bytes)
        }
    }
}
