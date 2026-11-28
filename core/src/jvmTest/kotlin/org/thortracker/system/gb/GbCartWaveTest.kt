package org.thortracker.system.gb

import org.thortracker.AllocationBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.ui.Align
import org.thortracker.ui.Face
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.Rect
import org.thortracker.ui.Surface
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartFont
import org.thortracker.ui.cart.CartSound

/**
 * The Game Boy Wave view in the Cartridge look: its layout on every device's canvas, its touch targets, and that a
 * touch makes the same edit as the same touch on the original painter.
 */
class GbCartWaveTest {
    private var session = EditorSession(GbSystem.demo())
    private val auditions = ArrayList<Int>()
    private var releases = 0

    init { listen(session) }

    private fun listen(s: EditorSession) {
        s.onAudition = { _, _, slot, _ -> auditions += slot }
        s.onReleaseAudition = { releases++ }
    }

    /** Counts what reaches the platform: the look may only fill rectangles, on whole canvas pixels, inside the pane. */
    private class Counting(val width: Int, val height: Int) : Surface {
        var rects = 0
        var other = 0
        var outside = 0
        var ragged = 0
        var scale = 1
        var originX = 0f
        var originY = 0f

        /** A running digest of every rectangle drawn: two frames with the same digest put the same pixels down. */
        var digest = 0L
        override fun fillRect(l: Float, t: Float, r: Float, b: Float, color: Int) {
            digest = ((((digest * 1_000_003L + l.toInt()) * 1_000_003L + t.toInt()) * 1_000_003L + r.toInt()) * 1_000_003L + b.toInt()) * 1_000_003L + color
            rects++
            if (l < 0f || t < 0f || r > width || b > height) outside++
            if ((l - originX) % scale != 0f || (t - originY) % scale != 0f || (r - originX) % scale != 0f || (b - originY) % scale != 0f) ragged++
        }
        override fun fillRound(l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) { other++ }
        override fun strokeRect(l: Float, t: Float, r: Float, b: Float, color: Int, width: Float, radius: Float) { other++ }
        override fun line(x0: Float, y0: Float, x1: Float, y1: Float, color: Int, width: Float) { other++ }
        override fun fillCircle(cx: Float, cy: Float, radius: Float, color: Int) { other++ }
        override fun strokeCircle(cx: Float, cy: Float, radius: Float, color: Int, width: Float) { other++ }
        override fun polyline(xs: FloatArray, ys: FloatArray, count: Int, color: Int, width: Float) { other++ }
        override fun text(s: String, x: Float, top: Float, h: Float, color: Int, face: Face, bold: Boolean, size: Float, align: Align) { other++ }
        override fun textWidth(s: String, face: Face, bold: Boolean, size: Float) = s.length * size / 2
    }

    /** One pane showing the Wave view through the Cartridge painter, drawn and touched in canvas pixels. */
    private inner class Rig(val width: Int = 1024, val height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL, palette: Palette = Palette.CARTRIDGE_BASIC) {
        val state = ViewState(kind = ViewKind.WAVE, wave = 5, zoom = zoom)
        val surface = Counting(width, height)
        var now = 0L
        var frames = 0
        val pane = PaneView(session, state, 2f, surface, { now }, { frames++ }).also { it.palette = palette; it.controllerFocused = true }
        val painter = GbWaveView.cartPainter(pane) as GbCartWavePainter
        val px get() = pane.px
        val bottom get() = px.h - Cart.FOOTER

        fun draw() {
            pane.motion.beginFrame()
            px.begin(width, height, state.zoom, full = !pane.palette.basic, nowMs = now)
            surface.scale = px.k
            surface.originX = px.px(0)
            surface.originY = px.py(0)
            pane.controller.normalise()
            painter.draw(px, bottom)
        }

        fun has(id: Int) = painter.targets.width(id) > 0
        fun box(id: Int): Rect {
            assertTrue("target $id is drawn", has(id))
            val t = painter.targets
            return Rect(t.left(id).toFloat(), t.top(id).toFloat(), (t.left(id) + t.width(id)).toFloat(), (t.top(id) + t.height(id)).toFloat())
        }
        fun cx(id: Int) = painter.targets.left(id) + painter.targets.width(id) / 2
        fun cy(id: Int) = painter.targets.top(id) + painter.targets.height(id) / 2
        fun tap(id: Int) {
            assertTrue("target $id is drawn", has(id))
            assertTrue("touch on $id is taken", painter.down(cx(id), cy(id)))
            painter.up(cx(id), cy(id))
            draw()
        }

        /** The middle of the grid cell of [sample] at [level]. */
        fun cellX(sample: Int) = painter.gridX + sample * painter.cellW + painter.cellW / 2
        fun cellY(level: Int) = painter.gridY + (15 - level) * painter.cellH + painter.cellH / 2
        fun wave(index: Int = state.wave): List<Int> = session.song.gb.waves[index]
    }

    private fun rig(width: Int = 1024, height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL, palette: Palette = Palette.CARTRIDGE_BASIC) =
        Rig(width, height, zoom, palette).also { it.draw() }

    private val displays = listOf(
        Triple(1024, 768, PaneZoom.NORMAL),  // Brick, 341 x 256
        Triple(1280, 800, PaneZoom.NORMAL),  // Deck, 426 x 266
        Triple(1920, 1080, PaneZoom.NORMAL), // Thor top, 480 x 270
        Triple(1240, 1080, PaneZoom.NORMAL), // Thor bottom, 413 x 360
        Triple(1280, 800, PaneZoom.SMALL),   // Deck one step out, 640 x 400
        Triple(960, 720, PaneZoom.NORMAL),   // the smallest canvas the look allows, 320 x 240
    )

    private val slots = (0 until GbCartWavePainter.WAVES).map { CartSound.SLOT + it }
    private val tools = (0 until GbCartWavePainter.TOOLS).map { GbCartWavePainter.TOOL + it }

    private fun overlap(a: Rect, b: Rect) = a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    // ---- layout ------------------------------------------------------------------------------------------------

    @Test
    fun everyTargetOfTheOriginalHasItsOwnBoxInsideTheCanvasOnEveryDevice() {
        for ((w, h, zoom) in displays) for (row in 0..1) for (palette in listOf(Palette.CARTRIDGE_BASIC, Palette.CARTRIDGE)) {
            val r = Rig(w, h, zoom, palette)
            r.state.waveRow = row
            r.state.waveCol = if (row == 0) 8 else 31
            r.state.waveLevel = 15
            r.now = 400 // the blink's outer frame, in Full
            r.draw()
            val where = "${r.px.w}x${r.px.h} row $row ${palette.id}"
            assertEquals("$where draws only rectangles", 0, r.surface.other)
            assertEquals("$where stays inside the pane", 0, r.surface.outside)
            assertEquals("$where draws whole canvas pixels", 0, r.surface.ragged)
            assertTrue("$where draws", r.surface.rects > 300)

            val all = slots + tools + listOf(CartSound.PREVIOUS, CartSound.NEXT, CartSound.LISTEN, GbCartWavePainter.DRAW)
            for (id in all) {
                val b = r.box(id)
                assertTrue("$where target $id inside the canvas: $b", b.left >= 0 && b.top >= 0 && b.right <= r.px.w && b.bottom <= r.bottom)
                assertTrue("$where target $id is big enough to touch: $b", b.width() >= 12 && b.height() >= 12)
            }
            for (i in all.indices) for (j in i + 1 until all.size) {
                assertFalse("$where targets ${all[i]} and ${all[j]} overlap", overlap(r.box(all[i]), r.box(all[j])))
            }
            // The grid is 32 by 16 whole cells, each wide enough for its sample's value under it.
            val grid = r.box(GbCartWavePainter.DRAW)
            assertEquals(where, 32 * r.painter.cellW, grid.width().toInt())
            assertEquals(where, 16 * r.painter.cellH, grid.height().toInt())
            assertTrue("$where cells ${r.painter.cellW} x ${r.painter.cellH}", r.painter.cellW >= 7 && r.painter.cellH >= 5)
        }
    }

    @Test
    fun partsStandWhereTheDPadFindsThem() {
        for ((w, h, zoom) in displays) {
            val r = Rig(w, h, zoom)
            r.draw()
            val grid = r.box(GbCartWavePainter.DRAW)
            val boxes = tools.map { r.box(it) }
            // Left and Right walk the tools, which stand left to right in one row.
            for (i in 1 until boxes.size) {
                assertTrue(boxes[i].left >= boxes[i - 1].right)
                assertEquals(boxes[0].top, boxes[i].top)
            }
            // Up from the grid's top level reaches the tools, so they stand above it, under the strip of waves.
            assertTrue(boxes[0].bottom <= grid.top)
            assertTrue(r.box(CartSound.SLOT).bottom <= boxes[0].top)
            assertTrue(grid.bottom <= r.box(CartSound.LISTEN).top)
            // The row of tools is as wide as the screen under it.
            assertEquals(8f, boxes.first().left)
            assertEquals((r.px.w - 8).toFloat(), boxes.last().right - 1)
        }
        val r = rig()
        r.state.waveRow = 1; r.state.waveCol = 3; r.state.waveLevel = 15
        r.pane.controller.press(Action.UP)
        assertEquals(0, r.state.waveRow)
        r.pane.controller.press(Action.DOWN)
        assertEquals(1, r.state.waveRow)
    }

    @Test
    fun extraRoomGoesToTheCellsOfTheGrid() {
        val small = rig(1024, 768)
        assertEquals(9, small.painter.cellW)
        assertEquals(6, small.painter.cellH)
        for ((w, h, zoom) in displays.subList(1, 5)) {
            val r = rig(w, h, zoom)
            val where = "${r.px.w}x${r.px.h}"
            assertTrue("$where is wider: ${r.painter.cellW}", r.painter.cellW > small.painter.cellW)
            assertTrue("$where is taller: ${r.painter.cellH}", r.painter.cellH > small.painter.cellH)
            // No cell could be a pixel larger: what is left over is less than one more pixel for every cell.
            val grid = r.box(GbCartWavePainter.DRAW)
            assertTrue("$where width", r.px.w - 16 - grid.width() < 32 + 26)
            assertTrue("$where height", r.box(CartSound.LISTEN).top - GbCartWavePainter.SCREEN_TOP - grid.height() < 16 + 42)
            // The tools keep their height and their place.
            assertEquals(small.box(GbCartWavePainter.TOOL).top, r.box(GbCartWavePainter.TOOL).top)
            assertEquals(small.box(GbCartWavePainter.TOOL).height(), r.box(GbCartWavePainter.TOOL).height())
        }
        val large = rig(1280, 800, PaneZoom.SMALL)
        assertEquals(18, large.painter.cellW)
        assertEquals(15, large.painter.cellH)
    }

    @Test
    fun basicDrawsTheSamePixelsAsFullAtRest() {
        for ((w, h, zoom) in displays) for (row in 0..1) for (focused in listOf(true, false)) {
            val frames = listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC).map { palette ->
                val r = Rig(w, h, zoom, palette)
                r.pane.controllerFocused = focused
                r.state.waveRow = row
                r.state.waveCol = 7
                r.draw()
                // A minute on every effect is over, and the clock stands on the blink's resting frame.
                r.now = 60_000
                r.draw()
                r.surface.digest = 0
                r.surface.rects = 0
                r.draw()
                r.surface.digest to r.surface.rects
            }
            assertEquals("${w}x$h row $row focused $focused", frames[0], frames[1])
        }
    }

    // ---- words -------------------------------------------------------------------------------------------------

    @Test
    fun everySentenceLabelAndHintCanBeSetInTheTypefaceAndFitsTwoLinesOnTheSmallestCanvas() {
        fun glyphs(text: String) { for (ch in text) assertTrue("no glyph for '$ch' in \"$text\"", CartFont.has(ch)) }
        for ((w, h) in listOf(1024 to 768, 960 to 720)) {
            val r = rig(w, h)
            val chrome = CartSound(r.pane)
            fun check(text: String) {
                assertTrue("\"$text\" is a sentence", text.isNotEmpty() && text.first().isUpperCase() && text.endsWith("."))
                glyphs(text)
                assertTrue("\"$text\" fits two lines at ${r.px.w}", chrome.descriptionLines(r.px, text) <= 2)
            }
            check(GbCartWaveWords.GRID)
            for (tool in GbWaveView.TOOLS.indices) for (target in 1..HugeRules.INSTRUMENT_SLOTS) check(GbCartWaveWords.tool(tool, target))
        }
        // Each tool's sentence begins with the tool's own name, as the original's buttons are lettered.
        for ((i, name) in GbWaveView.TOOLS.withIndex()) assertTrue(name, GbCartWaveWords.tool(i, 3).startsWith(name))
        // The footer's hints for this view, the D-pad sign among them.
        val r = rig()
        for (row in 0..1) {
            r.state.waveRow = row
            r.state.waveCol = 0
            for (hint in r.pane.currentHints()) { glyphs(hint.keys.uppercase()); glyphs(hint.text.uppercase()) }
        }
    }

    // ---- touch -------------------------------------------------------------------------------------------------

    @Test
    fun theStripChoosesAWaveAndPublishesItLikeTheOriginalThumbnails() {
        val r = rig()
        val before = session.song
        r.tap(CartSound.SLOT + 4)
        assertEquals(4, r.state.wave)
        assertEquals(4, session.selection.wave)
        // Wave 4 is the demo's saw bass: the Sound view is offered on the sound that plays it.
        assertEquals(ViewKind.INSTRUMENT, session.selection.context)
        assertEquals(GbSystem.bankOf(GbBank.WAVE), session.selection.bank)
        assertEquals(4, session.song.instrument(GbBank.WAVE, session.selection.instrument)!!.wave)
        r.tap(CartSound.SLOT + 15)
        assertEquals(15, r.state.wave)
        assertEquals(15, session.selection.wave)
        // The caps at the ends step as the buttons they name do, round the ends.
        r.tap(CartSound.NEXT)
        assertEquals(0, r.state.wave)
        r.tap(CartSound.PREVIOUS)
        assertEquals(15, r.state.wave)
        r.tap(CartSound.PREVIOUS)
        assertEquals(14, r.state.wave)
        assertEquals(14, session.selection.wave)
        assertSame(before, session.song)
        assertFalse(session.canUndo)
    }

    @Test
    fun aLockedPaneStaysLockedOnTheWaveATouchChooses() {
        val r = rig()
        r.state.lockedSubject = 5
        r.draw()
        r.tap(CartSound.SLOT + 9)
        assertEquals(9, r.state.wave)
        assertEquals(9, r.state.lockedSubject)
    }

    @Test
    fun aToolTapFocusesTheToolAndAppliesItExactlyAsTheOriginalDoes() {
        for (tool in GbWaveView.TOOLS.indices) for (wave in listOf(5, 9)) {
            session = EditorSession(GbSystem.demo())
            val r = rig()
            r.state.wave = wave
            r.draw()
            // The original's touch: focus the tool, then GbWaveView.applyTool.
            val twin = EditorSession(GbSystem.demo())
            val control = ViewController(twin, ViewState(kind = ViewKind.WAVE, wave = wave))
            control.state.waveRow = 0
            control.state.waveCol = tool
            GbWaveView.applyTool(control, tool)

            r.tap(GbCartWavePainter.TOOL + tool)
            val where = "${GbWaveView.TOOLS[tool]} on wave $wave"
            assertEquals(where, 0, r.state.waveRow)
            assertEquals(where, tool, r.state.waveCol)
            assertEquals(where, twin.song, session.song)
            assertEquals(where, twin.undoLabel, session.undoLabel)
            assertEquals(where, twin.message, session.message)
            if (twin.canUndo) {
                session.undo()
                assertEquals(where, GbSystem.demo().gb, session.song.gb)
            }
        }
    }

    /** The original painter on a pane of its own, with the middle of a grid cell in its pixels. */
    private inner class Classic(val twin: EditorSession, wave: Int) {
        val state = ViewState(kind = ViewKind.WAVE, wave = wave)
        val pane = PaneView(twin, state, 2f, Counting(1024, 768), { 0L }, {}).also { it.controllerFocused = true; it.draw(1024, 768) }
        private val unit get() = pane.ink.unit
        private val hint get() = unit * 1.9f
        private val left get() = unit * 0.7f + unit * 1.6f
        private val right get() = 1024 - unit * 0.7f
        private val top get() = unit * 2f + unit * 2.6f + unit * 0.9f + unit * 1.7f + unit * 0.8f
        private val bottom get() = 768 - hint - unit * 1.3f - unit * 0.4f
        fun x(sample: Int) = left + (sample + 0.5f) * (right - left) / 32
        fun y(level: Int) = bottom - (level + 0.5f) * (bottom - top) / 16
    }

    @Test
    fun aStrokeDrawsTheSameWaveAsTheSameStrokeOnTheOriginalPainter() {
        // Strokes as cells (sample, level): slow, fast with gaps to join, backwards, and off the grid's edge.
        val strokes = listOf(
            listOf(0 to 3, 1 to 5, 2 to 7),
            listOf(0 to 15, 16 to 8, 31 to 0),
            listOf(31 to 3, 20 to 12, 4 to 0, 9 to 9),
            listOf(12 to 5),
            listOf(5 to 2, 5 to 11, 6 to 11, 30 to 4, 2 to 15),
        )
        for ((w, h, zoom) in displays) for (stroke in strokes) {
            session = EditorSession(GbSystem.demo())
            val r = rig(w, h, zoom)
            val classic = Classic(EditorSession(GbSystem.demo()), 5)
            val before = session.song

            assertTrue(r.painter.down(r.cellX(stroke[0].first), r.cellY(stroke[0].second)))
            for ((s, l) in stroke.drop(1)) r.painter.move(r.cellX(s), r.cellY(l))
            r.painter.up(0, 0)
            assertTrue(classic.pane.touchDown(classic.x(stroke[0].first), classic.y(stroke[0].second)))
            for ((s, l) in stroke.drop(1)) classic.pane.touchMove(classic.x(s), classic.y(l))
            classic.pane.touchUp(0f, 0f)

            val where = "${r.px.w}x${r.px.h} $stroke"
            assertEquals(where, classic.twin.song.gb.waves, session.song.gb.waves)
            assertNotEquals(where, before.gb.waves[5], r.wave())
            // The pen ends where the finger did, on the grid, as the original leaves it.
            assertEquals(where, classic.state.waveRow, r.state.waveRow)
            assertEquals(where, classic.state.waveCol, r.state.waveCol)
            assertEquals(where, classic.state.waveLevel, r.state.waveLevel)
            assertEquals(where, 1, r.state.waveRow)
            assertEquals(where, stroke.last().first, r.state.waveCol)
            assertEquals(where, stroke.last().second, r.state.waveLevel)
            // One stroke is one undo step under the original's label.
            assertEquals(where, classic.twin.undoLabel, session.undoLabel)
            assertEquals(where, "Draw wave", session.undoLabel)
            assertFalse(session.inGesture)
            session.undo()
            assertSame(where, before, session.song)
        }
    }

    @Test
    fun aStrokeOffTheGridDrawsInTheNearestCellAndATouchBesideTheGridDrawsNothing() {
        val r = rig()
        val before = session.song
        val grid = r.box(GbCartWavePainter.DRAW)
        // Beside the grid: the axis, the caption and the row of values are not the grid.
        assertFalse(r.painter.down(grid.left.toInt() - 3, grid.centerY().toInt()))
        assertFalse(r.painter.down(grid.centerX().toInt(), grid.top.toInt() - 3))
        assertFalse(r.painter.down(grid.centerX().toInt(), grid.bottom.toInt() + 4))
        assertSame(before, session.song)
        assertFalse(session.inGesture)
        // A stroke that began on the grid follows the finger past its edges.
        assertTrue(r.painter.down(r.cellX(30), r.cellY(14)))
        r.painter.move(grid.right.toInt() + 40, grid.top.toInt() - 40)
        assertEquals(15, r.wave()[31])
        r.painter.move(grid.left.toInt() - 40, grid.bottom.toInt() + 40)
        r.painter.up(0, 0)
        assertEquals(0, r.wave()[0])
        assertEquals(0, r.state.waveCol)
        assertEquals(0, r.state.waveLevel)
    }

    @Test
    fun aStrokeStaysOnItsWaveAndEndsWhenUndoClosesItsStep() {
        val r = rig()
        val other = r.wave(6)
        assertTrue(r.painter.down(r.cellX(2), r.cellY(2)))
        // The view moves to another wave under the finger: the stroke keeps drawing the wave it began on.
        r.state.wave = 6
        r.state.waveCol = 20
        r.painter.move(r.cellX(8), r.cellY(2))
        assertEquals(2, r.wave(5)[8])
        assertSame(other, r.wave(6))
        assertEquals("the pen is left where the view put it", 20, r.state.waveCol)
        // Undo closes the stroke's step: the stroke is over and writes nothing more.
        session.undo()
        val undone = session.song
        r.painter.move(r.cellX(12), r.cellY(12))
        r.painter.up(0, 0)
        assertSame(undone, session.song)
        assertFalse(session.inGesture)
        // A cancelled touch closes its step too.
        r.state.wave = 5
        r.draw()
        assertTrue(r.painter.down(r.cellX(2), r.cellY(9)))
        assertTrue(session.inGesture)
        r.painter.cancel()
        assertFalse(session.inGesture)
        assertEquals(9, r.wave(5)[2])
    }

    @Test
    fun listenButtonHoldsTheAuditionForAsLongAsItIsTouched() {
        val r = rig()
        val heard = auditions.size
        assertTrue(r.painter.down(r.cx(CartSound.LISTEN), r.cy(CartSound.LISTEN)))
        assertTrue(r.pane.controller.auditionHeld)
        assertEquals(heard + 1, auditions.size)
        assertEquals("wave 5 is heard through the sound that plays it", 5, session.song.instrument(GbBank.WAVE, auditions.last())!!.wave)
        val released = releases
        r.painter.up(0, 0)
        assertFalse(r.pane.controller.auditionHeld)
        assertEquals(released + 1, releases)
        // A Listen already held on the controller is left alone by the touch.
        r.pane.controller.press(Action.AUDITION)
        assertTrue(r.painter.down(r.cx(CartSound.LISTEN), r.cy(CartSound.LISTEN)))
        r.painter.up(0, 0)
        assertTrue(r.pane.controller.auditionHeld)
        r.pane.controller.release(Action.AUDITION)
        // A wave no sound plays says so, as the Listen button does.
        r.state.wave = (0 until 16).first { w -> session.song.gb.wave.none { it.wave == w } }
        r.draw()
        val count = auditions.size
        assertTrue(r.painter.down(r.cx(CartSound.LISTEN), r.cy(CartSound.LISTEN)))
        r.painter.up(0, 0)
        assertEquals(count, auditions.size)
        assertTrue(session.message!!.startsWith("No wave sound plays wave"))
    }

    // ---- motion ------------------------------------------------------------------------------------------------

    @Test
    fun basicNeverAsksForAFrame() {
        val r = rig()
        r.frames = 0
        r.state.wave = 3; r.draw()
        r.state.waveRow = 0; r.state.waveCol = 2; r.draw()
        session.setWaveSample(3, 4, (r.wave(3)[4] + 5) % 16); r.draw()
        GbWaveView.applyTool(r.pane.controller, 0); r.draw()
        r.pane.controller.press(Action.AUDITION); r.draw(); r.now += 100; r.draw()
        r.pane.controller.release(Action.AUDITION)
        r.state.waveRow = 1
        r.pane.controller.press(Action.EDIT); r.pane.controller.press(Action.RIGHT); r.draw()
        r.pane.controller.release(Action.EDIT); r.draw()
        assertEquals("Basic draws only when something changes", 0, r.frames)

        // The whole pane, footer and all: a tool applied with the button asks for nothing either.
        val pane = PaneView(session, ViewState(kind = ViewKind.WAVE, wave = 5, waveRow = 0, waveCol = 3), 2f, Counting(1024, 768), { 0L }, { r.frames++ })
        pane.palette = Palette.CARTRIDGE_BASIC
        pane.draw(1024, 768)
        pane.press(Action.EDIT); pane.release(Action.EDIT)
        r.frames = 0
        pane.draw(1024, 768)
        assertEquals(0, r.frames)
    }

    @Test
    fun fullMovesOnlyWhileSomethingIsHappeningAndThenRests() {
        val r = rig(palette = Palette.CARTRIDGE)
        r.now = 10_000; r.draw()
        r.frames = 0
        r.draw()
        assertEquals("a settled Full screen is still", 0, r.frames)
        fun settles(what: String) {
            assertTrue("$what moves", r.frames > 0)
            r.now += 1_000; r.frames = 0; r.draw()
            assertEquals("$what is over within a second", 0, r.frames)
        }
        r.state.wave = 6; r.draw() // the chosen slot's bump
        settles("choosing a wave")
        session.setWaveSample(6, 4, (r.wave(6)[4] + 5) % 16); r.draw() // the changed sample's flash
        settles("drawing a sample")
        r.state.waveRow = 0; r.state.waveCol = 4; r.draw() // the description writes itself out
        settles("focusing a tool")

        // While a held wave sound lasts the read position sweeps the grid; one cut short leaves the screen still.
        r.state.wave = 5; r.draw(); r.now += 1_000; r.draw()
        r.pane.controller.press(Action.AUDITION); r.draw()
        r.now += 5_000; r.frames = 0; r.draw()
        assertTrue("a held tone keeps the screen moving", r.frames > 0)
        r.pane.controller.release(Action.AUDITION)
        r.now += 1_000; r.draw(); r.frames = 0; r.draw()
        assertEquals("releasing Listen rests the screen", 0, r.frames)
        val slot = GbWaveView.soundUsingWave(r.pane.controller, 5)
        session.editInstrument(GbBank.WAVE, slot, "t") { it.copy(lengthEnabled = true, length = 192) } // cut after 250 ms
        r.draw(); r.now += 1_000; r.draw()
        r.pane.controller.press(Action.AUDITION); r.draw()
        r.now += 5_000; r.frames = 0; r.draw()
        assertEquals("a sound that has been cut leaves the screen still", 0, r.frames)
        r.pane.controller.release(Action.AUDITION)
        // A wave nothing plays has nothing to show while Listen is held.
        r.state.wave = (0 until 16).first { w -> session.song.gb.wave.none { it.wave == w } }
        r.draw(); r.now += 1_000; r.draw()
        r.pane.controller.press(Action.AUDITION); r.draw()
        r.now += 500; r.frames = 0; r.draw()
        assertEquals(0, r.frames)
        r.pane.controller.release(Action.AUDITION)
    }

    @Test
    fun aToolAppliedWithTheButtonFlashesItsChipInFullAndThenRests() {
        var now = 10_000L
        var frames = 0
        val pane = PaneView(session, ViewState(kind = ViewKind.WAVE, wave = 5, waveRow = 0, waveCol = 3), 2f, Counting(1024, 768), { now }, { frames++ })
        pane.palette = Palette.CARTRIDGE
        pane.controllerFocused = true
        pane.draw(1024, 768)
        now += 5_000; pane.draw(1024, 768)
        frames = 0; pane.draw(1024, 768)
        assertEquals(0, frames)
        pane.press(Action.EDIT); pane.release(Action.EDIT)
        assertEquals(WaveShapes.square(), session.song.gb.waves[5])
        frames = 0; pane.draw(1024, 768)
        assertTrue("the applied tool flashes", frames > 0)
        now += 1_000; pane.draw(1024, 768)
        frames = 0; pane.draw(1024, 768)
        assertEquals(0, frames)
        // Applying it again changes nothing, so nothing flashes.
        pane.press(Action.EDIT); pane.release(Action.EDIT)
        frames = 0; pane.draw(1024, 768)
        assertEquals(0, frames)
    }

    @Test
    fun aSettledFrameAllocatesNothing() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        for (row in 0..1) for ((w, h, zoom) in listOf(displays[0], displays[4])) {
            val r = rig(w, h, zoom, Palette.CARTRIDGE)
            r.state.waveRow = row
            r.state.waveCol = if (row == 0) 8 else 12
            r.now = 60_000
            r.draw()
            repeat(300) { r.painter.draw(r.px, r.bottom) }
            val rects = r.surface.rects
            // The least of three rounds: the JVM now and then charges a one-off few kilobytes of its own to the thread.
            var perFrame = Long.MAX_VALUE
            repeat(3) {
                val before = bean.getThreadAllocatedBytes(thread)
                repeat(200) { r.painter.draw(r.px, r.bottom) }
                perFrame = minOf(perFrame, (bean.getThreadAllocatedBytes(thread) - before) / 200)
            }
            println("gb-wave-alloc ${r.px.w}x${r.px.h} row $row: $perFrame bytes a frame, ${(r.surface.rects - rects) / 200} rectangles")
            assertTrue("row $row allocates $perFrame bytes a frame", perFrame <= AllocationBudget.bytes)
        }
    }
}
