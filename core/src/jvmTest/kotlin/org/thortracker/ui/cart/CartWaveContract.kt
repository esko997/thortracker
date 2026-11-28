package org.thortracker.ui.cart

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
import org.thortracker.model.Song
import org.thortracker.ui.Align
import org.thortracker.ui.Face
import org.thortracker.ui.Painter
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.RasterSurface
import org.thortracker.ui.Rect
import org.thortracker.ui.Surface

/**
 * What every chip's Wave view in the Cartridge look must do, whatever its machine: its layout on every device's
 * canvas, its touch targets, that a touch makes the same edit as the same touch on the chip's original painter, that
 * Basic never moves and Full comes to rest, and that a settled frame allocates nothing. A chip's test extends this,
 * says where its tables are, and adds what only that chip has.
 */
internal abstract class CartWaveContract {
    // ---- the chip ----------------------------------------------------------------------------------------------

    protected abstract fun demo(): Song

    /** A table a sound of the demo plays, and another one, of the same resolution, to switch to. */
    protected abstract val startWave: Int
    protected abstract val otherWave: Int

    /** A table no sound of [song] plays, or -1. */
    protected abstract fun unusedWave(song: Song): Int

    /** The tables strokes are tried on: one of each resolution the chip has. */
    protected open val strokeWaves: List<Int> get() = listOf(startWave)

    protected abstract fun wave(song: Song, index: Int): List<Int>
    protected abstract fun table(index: Int): CartWaveTable

    /** Sets one sample the way the view's pen does. */
    protected abstract fun setSample(session: EditorSession, index: Int, sample: Int, value: Int)

    /** The chip's original painter for [pane], and the original's edit for tool [tool]. */
    protected abstract fun classic(pane: PaneView): Painter
    protected abstract fun applyTool(control: ViewController, tool: Int)

    /** The original's lettering of each tool, and every sentence the description line can show. */
    protected abstract val toolLabels: List<String>
    protected abstract fun toolSentence(tool: Int, target: Int): String
    protected abstract fun otherSentences(): List<String>

    /** The undo label of a stroke on table [index]. */
    protected open fun strokeLabel(index: Int): String = "Draw wave"

    /** Targets a chip adds to the shared ones. */
    protected open fun extraTargets(): List<Int> = emptyList()

    // ---- the rig -----------------------------------------------------------------------------------------------

    protected var session = EditorSession(demo())
    protected val auditions = ArrayList<Int>()
    protected var releases = 0

    protected fun fresh(song: Song = demo()): EditorSession = EditorSession(song).also {
        it.onAudition = { _, _, slot, _ -> auditions += slot }
        it.onReleaseAudition = { releases++ }
        session = it
    }

    init { fresh() }

    /** Counts what reaches the platform: the look may only fill rectangles, on whole canvas pixels, inside the pane. */
    protected class Counting(val width: Int, val height: Int) : Surface {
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
    protected inner class Rig(val width: Int = 1024, val height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL, palette: Palette = Palette.CARTRIDGE_BASIC) {
        val state = ViewState(kind = ViewKind.WAVE, wave = startWave, waveLevel = table(startWave).low + table(startWave).levels / 2, zoom = zoom)
        val surface = Counting(width, height)
        var now = 0L
        var frames = 0
        val pane = PaneView(session, state, 2f, surface, { now }, { frames++ }).also { it.palette = palette; it.controllerFocused = true }
        val painter = session.song.system.view(ViewKind.WAVE)!!.cartPainter(pane) as CartWavePainter
        val px get() = pane.px
        val bottom get() = px.h - Cart.FOOTER
        val grid get() = painter.grid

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

        /** A canvas point inside what the plot draws for [sample] at [level]. */
        fun cellX(sample: Int) = grid.columnOf(sample)
        fun cellY(level: Int) = grid.rowOf(level)

        /** The level nearest [level] that a touch can draw on this canvas. */
        fun reachable(level: Int) = grid.levelAt(grid.rowOf(level))
        fun wave(index: Int = state.wave): List<Int> = wave(session.song, index)
        val slots get() = (0 until painter.stripCount).map { CartSound.SLOT + it }
        val tools get() = (0 until painter.toolCount).map { CartWavePainter.TOOL + it }
        val where get() = "${px.w}x${px.h}"
    }

    protected fun rig(width: Int = 1024, height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL, palette: Palette = Palette.CARTRIDGE_BASIC) =
        Rig(width, height, zoom, palette).also { it.draw() }

    protected val displays = listOf(
        Triple(1024, 768, PaneZoom.NORMAL),  // Brick, 341 x 256
        Triple(1280, 800, PaneZoom.NORMAL),  // Deck, 426 x 266
        Triple(1920, 1080, PaneZoom.NORMAL), // Thor top, 480 x 270
        Triple(1240, 1080, PaneZoom.NORMAL), // Thor bottom, 413 x 360
        Triple(1280, 800, PaneZoom.SMALL),   // Deck one step out, 640 x 400
        Triple(960, 720, PaneZoom.NORMAL),   // the smallest canvas the look allows, 320 x 240
    )

    private fun overlap(a: Rect, b: Rect) = a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    private fun toolCount() = toolLabels.size

    // ---- layout ------------------------------------------------------------------------------------------------

    @Test
    fun everyTargetOfTheOriginalHasItsOwnBoxInsideTheCanvasOnEveryDevice() {
        for ((w, h, zoom) in displays) for (index in strokeWaves) for (row in 0..1) for (palette in listOf(Palette.CARTRIDGE_BASIC, Palette.CARTRIDGE)) {
            val r = Rig(w, h, zoom, palette)
            val t = table(index)
            r.state.wave = index
            r.state.waveRow = row
            r.state.waveCol = if (row == 0) toolCount() - 1 else 31
            r.state.waveLevel = t.high
            r.now = 400 // the blink's outer frame, in Full
            r.draw()
            val where = "${r.where} table $index row $row ${palette.id}"
            assertEquals("$where draws only rectangles", 0, r.surface.other)
            assertEquals("$where stays inside the pane", 0, r.surface.outside)
            assertEquals("$where draws whole canvas pixels", 0, r.surface.ragged)
            assertTrue("$where draws", r.surface.rects > 300)
            assertEquals("$where shows every tool", toolCount(), r.painter.toolCount)

            val all = r.slots + r.tools + listOf(CartSound.PREVIOUS, CartSound.NEXT, CartSound.LISTEN, CartWavePainter.DRAW) + extraTargets()
            for (id in all) {
                val b = r.box(id)
                assertTrue("$where target $id inside the canvas: $b", b.left >= 0 && b.top >= 0 && b.right <= r.px.w && b.bottom <= r.bottom)
                assertTrue("$where target $id is big enough to touch: $b", b.width() >= 12 && b.height() >= 12)
            }
            for (i in all.indices) for (j in i + 1 until all.size) {
                assertFalse("$where targets ${all[i]} and ${all[j]} overlap", overlap(r.box(all[i]), r.box(all[j])))
            }
            // The plot is 32 whole columns, each wide enough for a digit under it, and whole rows for every unit.
            val plot = r.box(CartWavePainter.DRAW)
            assertEquals(where, 32 * r.grid.cellW, plot.width().toInt())
            assertEquals(where, r.grid.rows, plot.height().toInt())
            assertEquals(where, 0, r.grid.rows % t.units)
            assertTrue("$where columns ${r.grid.cellW}, rows ${r.grid.rows}", r.grid.cellW >= 7 && r.grid.rows >= 64)
            // Every level has a pixel row of its own wherever the canvas has that many.
            if (r.grid.rows >= t.levels) for (level in t.low..t.high) assertEquals("$where level $level", level, r.grid.levelAt(r.grid.rowOf(level)))
        }
    }

    @Test
    fun onEveryDeviceATableOfUpToSixtyFourLevelsShowsEachLevelAndTheBrickShowsCellsWhereALevelHasThreeRows() {
        for ((w, h, zoom) in displays.subList(0, 5)) for (index in strokeWaves) {
            val t = table(index)
            val r = Rig(w, h, zoom)
            r.state.wave = index
            r.draw()
            if (t.levels <= 64) assertTrue("${r.where}: ${r.grid.rows} rows for ${t.levels} levels", r.grid.rows >= t.levels)
            assertEquals("${r.where} table $index", !t.bipolar && r.grid.rows % t.levels == 0 && r.grid.rows / t.levels >= 3, r.grid.lattice)
        }
    }

    @Test
    fun partsStandWhereTheDPadFindsThem() {
        for ((w, h, zoom) in displays) {
            val r = Rig(w, h, zoom)
            r.draw()
            val plot = r.box(CartWavePainter.DRAW)
            val boxes = r.tools.map { r.box(it) }
            // Left and Right walk the tools, which stand left to right in one row.
            for (i in 1 until boxes.size) {
                assertTrue(boxes[i].left >= boxes[i - 1].right)
                assertEquals(boxes[0].top, boxes[i].top)
            }
            // Up from the plot's top level reaches the tools, so they stand above it, under the strip of tables.
            assertTrue(boxes[0].bottom <= plot.top)
            assertTrue(r.box(CartSound.SLOT).bottom <= boxes[0].top)
            assertTrue(plot.bottom <= r.box(CartSound.LISTEN).top)
            // The row of tools is as wide as the display under it.
            assertEquals(8f, boxes.first().left)
            assertEquals((r.px.w - 8).toFloat(), boxes.last().right - 1)
            // The strip's slots stand left to right in table order.
            val slots = r.slots.map { r.box(it) }
            for (i in 1 until slots.size) assertTrue(slots[i].left >= slots[i - 1].right)
        }
        val r = rig()
        r.state.waveRow = 1; r.state.waveCol = 3; r.state.waveLevel = table(startWave).high
        r.pane.controller.press(Action.UP)
        assertEquals(0, r.state.waveRow)
        r.pane.controller.press(Action.DOWN)
        assertEquals(1, r.state.waveRow)
    }

    @Test
    fun extraRoomGoesToThePlot() {
        for (index in strokeWaves) {
            val t = table(index)
            val small = Rig(1024, 768).also { it.state.wave = index; it.draw() }
            assertEquals(9, small.grid.cellW)
            assertEquals(96, small.grid.rows)
            for ((w, h, zoom) in displays.subList(1, 5)) {
                val r = Rig(w, h, zoom).also { it.state.wave = index; it.draw() }
                assertTrue("${r.where} is wider: ${r.grid.cellW}", r.grid.cellW > small.grid.cellW)
                assertTrue("${r.where} is no lower: ${r.grid.rows}", r.grid.rows >= small.grid.rows)
                // No column or unit could be a pixel larger: what is left over is less than one more pixel for each.
                val plot = r.box(CartWavePainter.DRAW)
                assertTrue("${r.where} width", r.px.w - 16 - plot.width() < 32 + t.axis + 12)
                assertTrue("${r.where} height", r.box(CartSound.LISTEN).top - CartWavePainter.SCREEN_TOP - plot.height() < t.units + 46)
                // The tools keep their height and their place.
                assertEquals(small.box(CartWavePainter.TOOL).top, r.box(CartWavePainter.TOOL).top)
                assertEquals(small.box(CartWavePainter.TOOL).height(), r.box(CartWavePainter.TOOL).height())
            }
            // On the two tall canvases the rows grow too.
            for ((w, h, zoom) in listOf(displays[3], displays[4])) {
                val r = Rig(w, h, zoom).also { it.state.wave = index; it.draw() }
                assertTrue("${r.where} is taller: ${r.grid.rows}", r.grid.rows >= 2 * small.grid.rows)
            }
        }
    }

    @Test
    fun basicDrawsTheSamePixelsAsFullAtRest() {
        for ((w, h, zoom) in displays) for (index in strokeWaves) for (row in 0..1) for (focused in listOf(true, false)) {
            val frames = listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC).map { palette ->
                val r = Rig(w, h, zoom, palette)
                r.pane.controllerFocused = focused
                r.state.wave = index
                r.state.waveRow = row
                r.state.waveCol = 3
                r.draw()
                // A minute on every effect is over, and the clock stands on the blink's resting frame.
                r.now = 60_000
                r.draw()
                r.surface.digest = 0
                r.surface.rects = 0
                r.draw()
                r.surface.digest to r.surface.rects
            }
            assertEquals("${w}x$h table $index row $row focused $focused", frames[0], frames[1])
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

    @Test
    fun aSurfaceThatTakesOneImageShowsExactlyWhatTheRectanglesWould() {
        for ((width, height) in listOf(1024 to 768, 1280 to 800)) for (index in strokeWaves) for (row in 0..1) {
            fun draw(surface: Surface) {
                var now = 0L
                val state = ViewState(kind = ViewKind.WAVE, wave = index, waveRow = row, waveCol = 2, waveLevel = table(index).high - 3)
                val pane = PaneView(EditorSession(demo()), state, 1f, surface, { now }, {})
                pane.palette = Palette.CARTRIDGE
                pane.controllerFocused = true
                pane.draw(width, height)
                now = 60_000L
                pane.draw(width, height)
            }
            val direct = RasterSurface(width, height).also { draw(it) }
            val blit = BlitSurface(RasterSurface(width, height)).also { draw(it) }
            assertEquals("one image a frame", 2, blit.blits)
            for (y in 0 until height) for (x in 0 until width) {
                if (direct.image.getRGB(x, y) != blit.inner.image.getRGB(x, y)) throw AssertionError("table $index row $row ${width}x$height differs at $x,$y")
            }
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
            for (text in otherSentences()) check(text)
            for (tool in toolLabels.indices) for (target in listOf(1, 0x0A, 0x40)) check(toolSentence(tool, target))
        }
        // Each tool's sentence begins with the tool's own name, as the original's buttons are lettered.
        for ((i, name) in toolLabels.withIndex()) assertTrue("$name: ${toolSentence(i, 3)}", toolSentence(i, 3).startsWith(name))
        // The footer's hints for this view, the D-pad sign among them, and the header's and the tools' lettering.
        val r = rig()
        for (row in 0..1) for (col in toolLabels.indices) {
            r.state.waveRow = row
            r.state.waveCol = col
            r.draw()
            for (hint in r.pane.currentHints()) { glyphs(hint.keys.uppercase()); glyphs(hint.text.uppercase()) }
        }
    }

    // ---- touch -------------------------------------------------------------------------------------------------

    /** A controller on a session of its own, to make the original's edit on. */
    private fun twin(wave: Int, song: Song = demo()): ViewController = ViewController(EditorSession(song), ViewState(kind = ViewKind.WAVE, wave = wave))

    @Test
    fun theStripChoosesATableAndPublishesItLikeTheOriginalThumbnails() {
        val r = rig()
        val before = session.song
        val view = session.song.system.view(ViewKind.WAVE)!!
        for (slot in listOf(r.painter.stripCount - 1, 0, 1)) {
            r.tap(CartSound.SLOT + slot)
            val index = r.painter.stripFirst + slot
            assertEquals(index, r.state.wave)
            assertEquals(index, session.selection.wave)
            assertEquals(ViewKind.INSTRUMENT, session.selection.context)
        }
        // The caps at the ends step as the buttons they name do: the original's command, round the ends.
        val twin = twin(r.state.wave)
        for (action in listOf(Action.PREV_CHANNEL, Action.PREV_CHANNEL, Action.PREV_CHANNEL, Action.NEXT_CHANNEL, Action.NEXT_CHANNEL)) {
            view.command(twin, action)
            r.tap(if (action == Action.NEXT_CHANNEL) CartSound.NEXT else CartSound.PREVIOUS)
            assertEquals(twin.state.wave, r.state.wave)
            assertEquals(twin.session.selection.wave, session.selection.wave)
            // The showing table is always one of the strip's.
            assertTrue(r.state.wave - r.painter.stripFirst in 0 until r.painter.stripCount)
        }
        assertSame(before, session.song)
        assertFalse(session.canUndo)
    }

    @Test
    fun aLockedPaneStaysLockedOnTheTableATouchChooses() {
        val r = rig()
        r.state.lockedSubject = startWave
        r.draw()
        val slot = if (r.state.wave - r.painter.stripFirst == 0) 1 else 0
        r.tap(CartSound.SLOT + slot)
        assertEquals(r.painter.stripFirst + slot, r.state.wave)
        assertEquals(r.state.wave, r.state.lockedSubject)
    }

    @Test
    fun aToolTapFocusesTheToolAndAppliesItExactlyAsTheOriginalDoes() {
        for (tool in toolLabels.indices) for (wave in strokeWaves + otherWave) {
            fresh()
            val r = rig()
            r.state.wave = wave
            r.draw()
            // The original's touch: focus the tool, then the view's applyTool.
            val control = twin(wave)
            control.state.waveRow = 0
            control.state.waveCol = tool
            applyTool(control, tool)

            r.tap(CartWavePainter.TOOL + tool)
            val where = "${toolLabels[tool]} on table $wave"
            assertEquals(where, 0, r.state.waveRow)
            assertEquals(where, tool, r.state.waveCol)
            assertEquals(where, control.state.wave, r.state.wave)
            assertEquals(where, control.session.song, session.song)
            assertEquals(where, control.session.undoLabel, session.undoLabel)
            assertEquals(where, control.session.message, session.message)
            if (control.session.canUndo) {
                session.undo()
                assertEquals(where, demo().sound, session.song.sound)
            }
        }
    }

    /** The chip's original painter on a pane of its own, laid out at the Brick's size, with the middle of a cell in its pixels. */
    private inner class Classic(val twin: EditorSession, index: Int) {
        val state = ViewState(kind = ViewKind.WAVE, wave = index)
        val pane = PaneView(twin, state, 2f, Counting(1024, 768), { 0L }, {}).also { it.controllerFocused = true; it.draw(1024, 768) }
        val painter = classic(pane).also { it.draw(Counting(1024, 768), Rect(0f, 0f, 1024f, 768f - pane.ink.unit * 1.9f)) }
        private val plot: Rect = painter.javaClass.getDeclaredField("grid").let { it.isAccessible = true; it.get(painter) as Rect }
        private val t = table(index)
        fun x(sample: Int) = plot.left + (sample + 0.5f) * plot.width() / 32
        fun y(level: Int) = plot.bottom - (level - t.low + 0.5f) * plot.height() / t.levels
    }

    @Test
    fun aStrokeDrawsTheSameTableAsTheSameStrokeOnTheOriginalPainter() {
        // Strokes as (sample, share of the range): slow, fast with gaps to join, backwards, and a single touch.
        val strokes = listOf(
            listOf(0 to 0.2f, 1 to 0.34f, 2 to 0.47f),
            listOf(0 to 1f, 16 to 0.5f, 31 to 0f),
            listOf(31 to 0.2f, 20 to 0.8f, 4 to 0f, 9 to 0.6f),
            listOf(12 to 0.33f),
            listOf(5 to 0.13f, 5 to 0.73f, 6 to 0.73f, 30 to 0.27f, 2 to 1f),
        )
        for ((w, h, zoom) in displays) for (index in strokeWaves) for (shares in strokes) {
            fresh()
            val r = Rig(w, h, zoom)
            r.state.wave = index
            r.draw()
            val t = table(index)
            // The levels a finger can reach on this canvas, which on the finest tables are not all of them.
            val stroke = shares.map { (s, share) -> s to r.reachable(t.low + Math.round(share * (t.levels - 1))) }
            val classic = Classic(EditorSession(demo()), index)
            val before = session.song

            assertTrue(r.painter.down(r.cellX(stroke[0].first), r.cellY(stroke[0].second)))
            for ((s, l) in stroke.drop(1)) r.painter.move(r.cellX(s), r.cellY(l))
            r.painter.up(0, 0)
            assertTrue(classic.painter.down(classic.x(stroke[0].first), classic.y(stroke[0].second)))
            for ((s, l) in stroke.drop(1)) classic.painter.move(classic.x(s), classic.y(l))
            classic.painter.up(0f, 0f)

            val where = "${r.where} table $index $stroke"
            assertEquals(where, classic.twin.song.sound, session.song.sound)
            if (stroke.size > 1) assertNotEquals(where, wave(before, index), r.wave(index))
            // The pen ends where the finger did, on the plot, as the original leaves it.
            assertEquals(where, classic.state.waveRow, r.state.waveRow)
            assertEquals(where, classic.state.waveCol, r.state.waveCol)
            assertEquals(where, classic.state.waveLevel, r.state.waveLevel)
            assertEquals(where, 1, r.state.waveRow)
            assertEquals(where, stroke.last().first, r.state.waveCol)
            assertEquals(where, stroke.last().second, r.state.waveLevel)
            // One stroke is one undo step under the original's label.
            assertEquals(where, classic.twin.undoLabel, session.undoLabel)
            assertFalse(session.inGesture)
            if (session.song !== before) {
                assertEquals(where, strokeLabel(index), session.undoLabel)
                session.undo()
                assertSame(where, before, session.song)
            }
        }
    }

    @Test
    fun aStrokeOffThePlotDrawsInTheNearestCellAndATouchBesideThePlotDrawsNothing() {
        for (index in strokeWaves) {
            fresh()
            val r = rig()
            r.state.wave = index
            r.draw()
            val t = table(index)
            val before = session.song
            val plot = r.box(CartWavePainter.DRAW)
            // Beside the plot: the axis, the caption and the rows of values are not the plot.
            assertFalse(r.painter.down(plot.left.toInt() - 3, plot.centerY().toInt()))
            assertFalse(r.painter.down(plot.centerX().toInt(), plot.top.toInt() - 3))
            assertFalse(r.painter.down(plot.centerX().toInt(), plot.bottom.toInt() + 4))
            assertSame(before, session.song)
            assertFalse(session.inGesture)
            // A stroke that began on the plot follows the finger past its edges.
            assertTrue(r.painter.down(r.cellX(30), r.cellY(r.reachable(t.high - t.levels / 8))))
            r.painter.move(plot.right.toInt() + 40, plot.top.toInt() - 40)
            assertEquals(t.high, r.wave(index)[31])
            r.painter.move(plot.left.toInt() - 40, plot.bottom.toInt() + 40)
            r.painter.up(0, 0)
            assertEquals(t.low, r.wave(index)[0])
            assertEquals(0, r.state.waveCol)
            assertEquals(t.low, r.state.waveLevel)
        }
    }

    @Test
    fun aStrokeStaysOnItsTableAndEndsWhenUndoClosesItsStep() {
        val r = rig()
        val t = table(startWave)
        val level = r.reachable(t.low + t.levels / 8)
        val other = r.wave(otherWave)
        assertTrue(r.painter.down(r.cellX(2), r.cellY(level)))
        // The view moves to another table under the finger: the stroke keeps drawing the one it began on.
        r.state.wave = otherWave
        r.state.waveCol = 20
        r.painter.move(r.cellX(8), r.cellY(level))
        assertEquals(level, r.wave(startWave)[8])
        assertSame(other, r.wave(otherWave))
        assertEquals("the pen is left where the view put it", 20, r.state.waveCol)
        // Undo closes the stroke's step: the stroke is over and writes nothing more.
        session.undo()
        val undone = session.song
        r.painter.move(r.cellX(12), r.cellY(level))
        r.painter.up(0, 0)
        assertSame(undone, session.song)
        assertFalse(session.inGesture)
        // A cancelled touch closes its step too.
        r.state.wave = startWave
        r.draw()
        val high = r.reachable(t.high - t.levels / 4)
        assertTrue(r.painter.down(r.cellX(2), r.cellY(high)))
        assertTrue(session.inGesture)
        r.painter.cancel()
        assertFalse(session.inGesture)
        assertEquals(high, r.wave(startWave)[2])
    }

    @Test
    fun listenButtonHoldsTheAuditionForAsLongAsItIsTouched() {
        val r = rig()
        val heard = auditions.size
        assertTrue(r.painter.down(r.cx(CartSound.LISTEN), r.cy(CartSound.LISTEN)))
        assertTrue(r.pane.controller.auditionHeld)
        assertEquals("the table is heard through a sound that plays it", heard + 1, auditions.size)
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
    }

    // ---- motion ------------------------------------------------------------------------------------------------

    private fun changed(index: Int, sample: Int): Int {
        val t = table(index)
        return t.low + (wave(session.song, index)[sample] - t.low + 5) % t.levels
    }

    @Test
    fun basicNeverAsksForAFrame() {
        val r = rig()
        r.frames = 0
        r.state.wave = otherWave; r.draw()
        r.state.waveRow = 0; r.state.waveCol = 2; r.draw()
        setSample(session, otherWave, 4, changed(otherWave, 4)); r.draw()
        applyTool(r.pane.controller, 1); r.draw()
        r.pane.controller.press(Action.AUDITION); r.draw(); r.now += 100; r.draw()
        r.pane.controller.release(Action.AUDITION)
        r.state.waveRow = 1
        r.pane.controller.press(Action.EDIT); r.pane.controller.press(Action.RIGHT); r.draw()
        r.pane.controller.release(Action.EDIT); r.draw()
        assertEquals("Basic draws only when something changes", 0, r.frames)

        // The whole pane, footer and all: a tool applied with the button asks for nothing either.
        val pane = PaneView(session, ViewState(kind = ViewKind.WAVE, wave = startWave, waveRow = 0, waveCol = 1), 2f, Counting(1024, 768), { 0L }, { r.frames++ })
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
        r.state.wave = otherWave; r.draw() // the chosen slot's bump
        settles("choosing a table")
        setSample(session, otherWave, 4, changed(otherWave, 4)); r.draw() // the changed sample's flash
        settles("drawing a sample")
        r.state.waveRow = 0; r.state.waveCol = 1; r.draw() // the description writes itself out
        settles("focusing a tool")

        // While Listen is held on a table a sound plays, the read position sweeps the plot; released, the screen rests.
        r.state.wave = startWave; r.draw(); r.now += 1_000; r.draw()
        r.pane.controller.press(Action.AUDITION); r.draw()
        r.now += 5_000; r.frames = 0; r.draw()
        assertTrue("a held tone keeps the screen moving", r.frames > 0)
        r.pane.controller.release(Action.AUDITION)
        r.now += 1_000; r.draw(); r.frames = 0; r.draw()
        assertEquals("releasing Listen rests the screen", 0, r.frames)
        // A table nothing plays has nothing to show while Listen is held.
        val unused = unusedWave(session.song)
        if (unused >= 0) {
            r.state.wave = unused
            r.draw(); r.now += 1_000; r.draw()
            r.pane.controller.press(Action.AUDITION); r.draw()
            r.now += 500; r.frames = 0; r.draw()
            assertEquals(0, r.frames)
            r.pane.controller.release(Action.AUDITION)
        }
    }

    @Test
    fun aToolAppliedWithTheButtonFlashesItsChipInFullAndThenRests() {
        var now = 10_000L
        var frames = 0
        val pane = PaneView(session, ViewState(kind = ViewKind.WAVE, wave = startWave, waveRow = 0, waveCol = 1), 2f, Counting(1024, 768), { now }, { frames++ })
        pane.palette = Palette.CARTRIDGE
        pane.controllerFocused = true
        pane.draw(1024, 768)
        now += 5_000; pane.draw(1024, 768)
        frames = 0; pane.draw(1024, 768)
        assertEquals(0, frames)
        val before = session.song
        pane.press(Action.EDIT); pane.release(Action.EDIT)
        assertNotEquals(wave(before, startWave), wave(session.song, startWave))
        frames = 0; pane.draw(1024, 768)
        assertTrue("the applied tool flashes", frames > 0)
        now += 1_000; pane.draw(1024, 768)
        frames = 0; pane.draw(1024, 768)
        assertEquals(0, frames)
    }

    @Test
    fun aSettledFrameAllocatesNothing() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        for (index in strokeWaves) for (row in 0..1) for ((w, h, zoom) in listOf(displays[0], displays[4])) {
            val r = Rig(w, h, zoom, Palette.CARTRIDGE)
            r.state.wave = index
            r.state.waveRow = row
            r.state.waveCol = if (row == 0) toolCount() - 1 else 12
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
            println("wave-alloc ${session.song.system.id} ${r.where} table $index row $row: $perFrame bytes a frame, ${(r.surface.rects - rects) / 200} rectangles")
            assertTrue("table $index row $row allocates $perFrame bytes a frame", perFrame <= AllocationBudget.bytes)
        }
    }
}
