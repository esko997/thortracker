package org.thortracker.system.gba

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.MenuContext
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.model.Song
import org.thortracker.system.gba.GbaSoundView.Row
import org.thortracker.ui.Align
import org.thortracker.ui.Face
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.RasterSurface
import org.thortracker.ui.Rect
import org.thortracker.ui.Surface
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartFont
import org.thortracker.ui.cart.CartRows
import org.thortracker.ui.cart.CartSound

/**
 * The Game Boy Advance sound editor in the Cartridge look: its layout on every device's canvas, its touch targets,
 * that a touch makes the same edit as the same touch (or the same button) on the original screen, and that its
 * pictures are the stored frames, in the console's colours, read once.
 */
class GbaCartSoundTest {
    private var session = EditorSession(GbaCartShotsTest.kitSong())
    private val auditions = ArrayList<Int>()
    private var releases = 0
    private val menus = Menus()

    init { hook() }

    private fun hook() {
        session.onAudition = { _, _, slot, _ -> auditions += slot }
        session.onReleaseAudition = { releases++ }
        session.onMenuRequest = { it(menus) }
    }

    private class Menus : MenuContext {
        var titles = ArrayList<String>()
        var input: ((String) -> Unit)? = null
        var choices: List<Pair<String, () -> Unit>> = emptyList()
        override fun menu(title: String, entries: List<Pair<String, () -> Unit>>, selected: Int) { titles += title; choices = entries }
        override fun text(title: String, initial: String, maxLength: Int, accepted: (String) -> Unit) { titles += title; input = accepted }
        override fun pickFile(title: String, extensions: List<String>, maxBytes: Int, picked: (name: String, extension: String, bytes: ByteArray) -> Unit) {}
        override fun status(message: String) {}
        override fun error(message: String) {}
        override fun installRhythmRom(bytes: ByteArray): String? = null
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
        override fun fillRect(l: Float, t: Float, r: Float, b: Float, color: Int) {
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

    /** One pane showing the sound view through the Cartridge painter, drawn and touched in canvas pixels. */
    private inner class Rig(val width: Int = 1024, val height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL, palette: Palette = Palette.CARTRIDGE_BASIC, slot: Int = 1) {
        val state = ViewState(kind = ViewKind.INSTRUMENT, zoom = zoom, instrument = slot, dpcmKey = 48, octave = 4, dpcmSample = -1)
        val surface = Counting(width, height)
        var now = 0L
        var frames = 0
        val pane = PaneView(session, state, 2f, surface, { now }, { frames++ }).also { it.palette = palette; it.controllerFocused = true }
        val painter = GbaSoundView.cartPainter(pane) as GbaCartSoundPainter
        val px get() = pane.px
        val bottom get() = px.h - Cart.FOOTER
        val panel get() = state.soundPanel("gba-maxmod")

        fun draw() {
            pane.motion.beginFrame()
            px.begin(width, height, state.zoom, full = !pane.palette.basic, nowMs = now)
            surface.scale = px.k
            surface.originX = px.px(0)
            surface.originY = px.py(0)
            pane.controller.normalise()
            painter.draw(px, bottom)
        }

        /** Shows the Sound face with the cursor on [row]. */
        fun sound(row: Row): Rig { panel.advanced = false; state.instField = GbaSoundView.rows(state).indexOf(row); draw(); return this }

        /** Shows the Advanced face on [page] with the cursor on [row]. */
        fun advanced(page: Int, row: Row): Rig {
            panel.advanced = true
            state.envelope = page
            state.instField = GbaSoundView.rows(state).indexOf(row)
            draw()
            return this
        }

        fun has(id: Int) = painter.targets.width(id) > 0
        fun box(id: Int): Rect {
            assertTrue("target $id is drawn", has(id))
            val t = painter.targets
            return Rect(t.left(id).toFloat(), t.top(id).toFloat(), (t.left(id) + t.width(id)).toFloat(), (t.top(id) + t.height(id)).toFloat())
        }
        fun cx(id: Int) = painter.targets.left(id) + painter.targets.width(id) / 2
        fun cy(id: Int) = painter.targets.top(id) + painter.targets.height(id) / 2
        fun tap(x: Int, y: Int) { assertTrue("touch at $x,$y is taken", painter.down(x, y)); painter.up(x, y); draw() }
        fun tap(id: Int) = tap(cx(id), cy(id))
        fun field(row: Row) = GbaSoundView.rows(state).indexOf(row)
        fun rowId(row: Row) = GbaCartSoundPainter.ROW + row.ordinal
        fun sample() = session.song.gba.samples[state.dpcmSample]

        /** A canvas point on row [row]'s control that gives [value], found by asking the list as a touch would. */
        fun rowControl(row: Row, value: Int): Pair<Int, Int> {
            val b = box(rowId(row))
            for (y in b.top.toInt() until b.bottom.toInt()) for (x in b.left.toInt() until b.right.toInt()) {
                if (painter.settings.controlAt(row.ordinal, x, y) && painter.settings.valueAt(row.ordinal, x) == value) return x to y
            }
            throw AssertionError("no point of $row gives $value")
        }
    }

    private val displays = listOf(
        Triple(1024, 768, PaneZoom.NORMAL),  // Brick, 341 x 256
        Triple(1280, 800, PaneZoom.NORMAL),  // Deck, 426 x 266
        Triple(1920, 1080, PaneZoom.NORMAL), // Thor top, 480 x 270
        Triple(1240, 1080, PaneZoom.NORMAL), // Thor bottom, 413 x 360
        Triple(1280, 800, PaneZoom.SMALL),   // Deck one step out, 640 x 400
    )

    private fun overlap(a: Rect, b: Rect) = a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    // ---- layout ------------------------------------------------------------------------------------------------

    @Test
    fun everyTargetHasItsOwnPlaceInsideTheCanvasOnEveryDevice() {
        val faces = listOf(-1, 0, 1, 2, 3)
        for ((w, h, zoom) in displays) for (page in faces) for (slot in listOf(1, 7, 40)) {
            val r = Rig(w, h, zoom, slot = slot)
            if (page < 0) r.sound(Row.VOLUME) else r.advanced(page, Row.PAGE)
            val where = "${r.px.w}x${r.px.h} slot $slot ${if (page < 0) "Sound" else "page $page"}"
            assertEquals("$where draws only rectangles", 0, r.surface.other)
            assertEquals("$where stays inside the pane", 0, r.surface.outside)
            assertEquals("$where draws whole canvas pixels", 0, r.surface.ragged)

            val chrome = listOf(CartSound.TAB, CartSound.TAB + 1, CartSound.NAME, CartSound.PREVIOUS, CartSound.NEXT, CartSound.LISTEN) +
                (0 until r.painter.slotCount).map { CartSound.SLOT + it }
            val own = if (page < 0) (0 until GbaCartSoundPainter.CONTROLS).map { GbaCartSoundPainter.CONTROL + it } + GbaCartSoundPainter.WAVE
            else GbaSoundView.rows(r.state).filter { it != Row.MODE && r.painter.settings.shown(it.ordinal) }.map { r.rowId(it) } +
                (0..3).map { GbaCartSoundPainter.PAGE + it } + when (page) {
                    0 -> GbaCartSoundPainter.WAVE
                    1 -> GbaCartSoundPainter.KEYS
                    else -> GbaCartSoundPainter.ENVELOPE
                }
            val all = chrome + own
            for (id in all) {
                val b = r.box(id)
                assertTrue("$where target $id inside the canvas: $b", b.left >= 0 && b.top >= 0 && b.right <= r.px.w && b.bottom <= r.bottom)
                assertTrue("$where target $id is big enough to touch: $b", b.width() >= 12 && b.height() >= 11)
            }
            for (i in all.indices) for (j in i + 1 until all.size) {
                assertFalse("$where targets ${all[i]} and ${all[j]} overlap", overlap(r.box(all[i]), r.box(all[j])))
            }
            for (id in own) {
                val b = r.box(id)
                assertTrue("$where target $id in the chip's rows: $b", b.top >= CartSound.STRIP_TOP + CartSound.STRIP_HEIGHT && b.bottom <= r.box(CartSound.LISTEN).top + 2)
            }
        }
    }

    @Test
    fun controlsStandInTheOrderTheDPadWalksThem() {
        val r = Rig().sound(Row.KEY)
        val sound = GbaSoundView.rows(r.state)
        for (i in 0 until GbaCartSoundPainter.CONTROLS) {
            assertEquals("control $i is field ${i + 2}", sound[i + 2], GbaCartSoundPainter.SOUND_ROWS[i])
            if (i > 0) assertTrue("control $i stands right of ${i - 1}", r.box(GbaCartSoundPainter.CONTROL + i).left >= r.box(GbaCartSoundPainter.CONTROL + i - 1).right)
        }
        // Right walks the controls left to right, as they stand.
        for (i in 0 until GbaCartSoundPainter.CONTROLS - 1) {
            r.state.instField = i + 2
            r.pane.controller.press(Action.RIGHT); r.pane.controller.release(Action.RIGHT)
            assertEquals(i + 3, r.state.instField)
        }
        // On Advanced the list stands top to bottom in the order Right walks it.
        for (page in 0..3) {
            r.advanced(page, Row.NAME)
            val list = GbaSoundView.rows(r.state).filter { it != Row.MODE }
            var top = -1f
            for (row in list) if (r.has(r.rowId(row))) {
                assertTrue("$row stands below the row before it", r.box(r.rowId(row)).top > top)
                top = r.box(r.rowId(row)).top
            }
        }
    }

    @Test
    fun theScreenIsThreeByTwoAndTakesTheExtraRoom() {
        var last = 0
        for ((w, h, zoom) in listOf(displays[0], displays[1], displays[3], displays[4])) {
            val r = Rig(w, h, zoom).sound(Row.KEY)
            val s = r.painter.display
            assertEquals("${r.px.w}x${r.px.h}: three by two", s.w * 2, s.h * 3)
            assertTrue("${r.px.w}x${r.px.h}: the screen grows with the canvas (${s.w} after $last)", s.w >= last)
            last = s.w
            r.advanced(0, Row.RATE)
            assertEquals(r.painter.display.w * 2, r.painter.display.h * 3)
            assertTrue("${r.px.w}x${r.px.h}: Advanced gives the screen most of its side", r.painter.display.w * 10 >= (r.px.w - 8 - (8 + (r.px.w * 36 / 100).coerceIn(130, 204) + 5)) * 6)
        }
        assertTrue("at 640 x 400 the screen is larger than the console's own", last > 240)
        assertTrue("the Brick's screen is still the display's centre", Rig().sound(Row.KEY).painter.display.w >= 132)
    }

    @Test
    fun everyDescriptionCanBeSetInTheTypefaceAndFitsTwoLinesOnTheSmallestCanvas() {
        fun check(r: Rig, where: String) {
            val text = descriptionOf(r)
            for (ch in text) assertTrue("$where: no glyph for '$ch' in \"$text\"", CartFont.has(ch))
            assertTrue("$where: \"$text\" is longer than two lines", CartSound(r.pane).descriptionLines(r.px, text) <= 2)
        }
        for (song in listOf(GbaCartShotsTest.kitSong(), GbaCartShotsTest.bareSong())) {
            session = EditorSession(song); hook()
            for (slot in listOf(2, 7, 40)) {
                val r = Rig(slot = slot)
                for (row in GbaSoundView.rows(r.state.also { r.panel.advanced = false })) { r.sound(row); check(r, "Sound $slot $row") }
                for (page in 0..3) { r.advanced(page, Row.NAME); for (row in GbaSoundView.rows(r.state)) { r.advanced(page, row); check(r, "page $page slot $slot $row") } }
                for (key in listOf(0, 95)) { r.state.octave = key / 12; r.state.dpcmKey = key; r.sound(Row.KEY); check(r, "key $key") }
            }
        }
    }

    /** The description the painter drew, read back from its field. */
    private fun descriptionOf(r: Rig): String {
        val f = GbaCartSoundPainter::class.java.getDeclaredField("description")
        f.isAccessible = true
        return f.get(r.painter) as String
    }

    // ---- the pictures ------------------------------------------------------------------------------------------

    @Test
    fun theSampleIsDrawnFromItsStoredFramesAndReadOnce() {
        val r = Rig(slot = 3).sound(Row.KEY)
        val s = r.sample()
        val pcm = r.painter.recordings
        val width = r.painter.display.waveW
        assertTrue(width > 0)
        assertEquals(width, pcm.trace.size)
        for (k in 0 until width) {
            val a = (k.toLong() * s.pcm.size / width).toInt()
            val b = maxOf(a + 1, ((k + 1).toLong() * s.pcm.size / width).toInt())
            val part = s.pcm.subList(a, b)
            assertEquals("column $k low", part.minOrNull()!!.coerceIn(-127, 127), pcm.trace.low(k))
            assertEquals("column $k high", part.maxOrNull()!!.coerceIn(-127, 127), pcm.trace.high(k))
        }
        // A one-shot's lens starts at its first frame.
        assertEquals(0, pcm.lensFirst)
        assertEquals(-1, pcm.lensSeam)
        for (k in 0 until pcm.lensCount) assertEquals(s.pcm[k], pcm.lensValue[k])
        val reads = pcm.reads
        repeat(20) { r.draw() }
        assertEquals("redrawing reads no frames", reads, pcm.reads)
        // Moving the loop keeps the frames: the whole sample is not read again, only the lens.
        session.editGbaSample(2, "t") { it.copy(loopStart = 10, loopEnd = 200) }
        r.draw()
        assertEquals(reads + 1, pcm.reads)
    }

    @Test
    fun theLensShowsALoopAcrossItsSeamWithTheMixersClockAtTheKey() {
        val r = Rig(slot = 1).sound(Row.KEY)
        val s = r.sample()
        assertTrue("the pulse loops", s.loopEnd > s.loopStart)
        val pcm = r.painter.recordings
        val seam = pcm.lensSeam
        assertTrue(seam > 0)
        for (k in 0 until pcm.lensCount) {
            val at = pcm.lensFirst + k
            val frame = if (at < s.loopEnd) at else s.loopStart + (at - s.loopEnd) % (s.loopEnd - s.loopStart)
            assertEquals("lens frame $k", s.pcm[frame], pcm.lensValue[k])
        }
        // The mixer's step is Maxmod's own frequency for the sample, at the key, over its 15768 Hz.
        val expected = (org.thortracker.backend.GbaExportConstraints.pitch(s).frequency / 4 * 4) / 15768.0
        assertEquals(expected, pcm.step, 1e-9)
        // At middle C the pulse is read slower than once a frame: every frame is landed on.
        assertTrue(pcm.step < 1.0)
        for (k in 0 until pcm.lensCount) assertTrue(pcm.lensReads[k] > 0)
        // Three octaves up the mixer steps over frames.
        r.state.octave = 7; r.state.dpcmKey = 84; r.draw()
        assertEquals(expected * 8, pcm.step, 1e-9)
        assertTrue("frames are skipped", (0 until pcm.lensCount).any { pcm.lensReads[it] == 0 })
        assertEquals(pcm.lensCount.toDouble(), (0 until pcm.lensCount).sumOf { pcm.lensReads[it] } * pcm.step, pcm.step)
    }

    @Test
    fun everyPixelOnTheScreenIsOneOfTheConsolesColours() {
        for (page in listOf(-1, 0, 1, 2, 3)) for (slot in listOf(1, 7)) {
            val surface = RasterSurface(1280, 800)
            val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = slot, dpcmSample = -1)
            state.soundPanel("gba-maxmod").advanced = page >= 0
            if (page >= 0) { state.envelope = page; state.instField = 4 } else state.instField = 2
            val pane = PaneView(EditorSession(GbaCartShotsTest.kitSong()), state, 1f, surface, { 60_000L }, {})
            pane.palette = Palette.CARTRIDGE
            pane.controllerFocused = true
            val painter = GbaSoundView.cartPainter(pane) as GbaCartSoundPainter
            val px = pane.px
            pane.motion.beginFrame()
            px.begin(1280, 800, state.zoom, full = true, nowMs = 60_000L)
            pane.controller.normalise()
            painter.draw(px, px.h - Cart.FOOTER)
            px.end()
            val s = painter.display
            assertTrue(s.w > 0)
            val k = px.k
            for (y in s.y until s.y + s.h) for (x in s.x until s.x + s.w) {
                val c = surface.image.getRGB(px.px(x).toInt() + k / 2, px.py(y).toInt() + k / 2)
                assertTrue("page $page slot $slot: ${Integer.toHexString(c)} at $x,$y is no GBA colour", GbaCartLcd.inGamut(c))
            }
        }
    }

    // ---- touch -------------------------------------------------------------------------------------------------

    @Test
    fun tabsSlotsAndStepCapsSelectLikeTheOriginal() {
        val r = Rig().sound(Row.KEY)
        r.tap(CartSound.TAB + 1)
        assertTrue(r.panel.advanced)
        r.tap(CartSound.TAB)
        assertFalse(r.panel.advanced)
        r.tap(CartSound.NEXT)
        assertEquals(2, r.state.instrument)
        assertEquals("the slot's own sample is browsed", 1, r.state.dpcmSample)
        r.tap(CartSound.PREVIOUS)
        assertEquals(1, r.state.instrument)
        r.tap(CartSound.SLOT + 2)
        assertEquals(r.painter.slotScroll + 3, r.state.instrument)
        assertEquals(r.state.instrument, session.selection.instrument)
        // The Advanced page tabs on the shell show their pages and put the cursor on the page row.
        r.advanced(0, Row.RATE)
        r.tap(GbaCartSoundPainter.PAGE + 2)
        assertEquals(2, r.state.envelope)
        assertEquals(Row.PAGE, GbaSoundView.row(r.state))
    }

    @Test
    fun soundControlsMakeTheOriginalsEditsAndADragIsOneUndoStep() {
        val r = Rig(slot = 2).sound(Row.KEY)
        val before = session.song
        // The volume slider: a drag along it is one undo step, ending where the finger does.
        val i = GbaCartSoundPainter.SOUND_ROWS.indexOf(Row.VOLUME)
        val y = r.painter.controlY(i)
        assertTrue(r.painter.down(r.painter.controlX(i, 10), y))
        r.painter.move(r.painter.controlX(i, 30), y)
        val x20 = r.painter.controlX(i, 20)
        r.painter.move(x20, y)
        r.painter.up(0, 0)
        assertEquals(r.painter.controlValue(i, x20), session.song.gba.samples[1].volume)
        assertTrue(kotlin.math.abs(20 - session.song.gba.samples[1].volume) <= 1)
        assertEquals(Row.VOLUME, GbaSoundView.row(r.state))
        session.undo()
        assertSame(before, session.song)
        // The loop chips set the loop as the original's toggle does.
        r.draw()
        val loop = GbaCartSoundPainter.SOUND_ROWS.indexOf(Row.LOOP)
        r.tap(r.painter.controlLeft(loop) + r.painter.controlWidth(loop) * 3 / 4, r.painter.controlY(loop))
        assertEquals(session.song.gba.samples[1].pcm.size, session.song.gba.samples[1].loopEnd)
        // The keyboard sets the key in the listening octave: its second white key is D.
        r.tap(r.painter.controlLeft(0) + r.painter.controlWidth(0) / 7 + 1, r.painter.controlY(0) + 4)
        assertEquals(50, r.state.dpcmKey)
        // Tools opens the original's menu at once.
        menus.titles.clear()
        r.tap(GbaCartSoundPainter.CONTROL + GbaCartSoundPainter.SOUND_ROWS.indexOf(Row.TOOLS))
        assertTrue(menus.titles.single().startsWith("Sample tools"))
    }

    @Test
    fun aTapOnALabelFocusesAndASecondDoesWhatADoes() {
        val r = Rig(slot = 2).sound(Row.KEY)
        val pan = GbaCartSoundPainter.CONTROL + GbaCartSoundPainter.SOUND_ROWS.indexOf(Row.PAN)
        menus.titles.clear()
        r.tap(r.cx(pan), r.box(pan).top.toInt() + 5)
        assertEquals(Row.PAN, GbaSoundView.row(r.state))
        assertTrue("the first tap only focuses", menus.titles.isEmpty())
        r.tap(r.cx(pan), r.box(pan).top.toInt() + 5)
        assertTrue("the second asks for a number, as the original's tap does", menus.titles.single().startsWith("Sample pan"))
        // The name opens the text popup at once, as on the original.
        menus.titles.clear()
        r.tap(CartSound.NAME)
        assertEquals("Instrument name", menus.titles.single())
    }

    @Test
    fun advancedRowsFocusAndTheirControlsMakeTheControllersEdits() {
        val r = Rig(slot = 2).advanced(0, Row.RATE)
        val (x, y) = r.rowControl(Row.RATE, r.painter.settings.valueAt(Row.RATE.ordinal, r.cx(r.rowId(Row.RATE))))
        assertTrue(r.painter.down(x, y))
        r.painter.move(x + 6, y)
        r.painter.up(0, 0)
        assertTrue(session.song.gba.samples[1].sampleRate > 8363)
        session.undo()
        assertEquals(8363, session.song.gba.samples[1].sampleRate)
        // A tap on another row's label moves the cursor there.
        r.draw()
        r.tap(r.box(r.rowId(Row.TUNE)).left.toInt() + 14, r.cy(r.rowId(Row.TUNE)))
        assertEquals(Row.TUNE, GbaSoundView.row(r.state))
        // Listen-on chips choose the lane.
        r.advanced(0, Row.LISTEN)
        val (lx, ly) = r.rowControl(Row.LISTEN, 4)
        r.tap(lx, ly)
        assertEquals(4, r.state.listenChannel)
        // An action row acts at once: Add point appends to the envelope.
        r.advanced(2, Row.POINT)
        val points = GbaSoundView.envelope(session.song, r.state).points.size
        r.tap(r.rowId(Row.ADD_POINT))
        assertEquals(points + 1, GbaSoundView.envelope(session.song, r.state).points.size)
    }

    @Test
    fun theLoopsNearestEdgeFollowsTheFingerAndAOneShotSaysWhy() {
        val r = Rig(slot = 1).advanced(0, Row.LOOP_START)
        val s = r.sample()
        session.editGbaSample(0, "t") { it.copy(loopStart = 4, loopEnd = it.pcm.size - 4) }
        r.draw()
        val before = session.song
        val screen = r.painter.display
        val near = screen.waveX + screen.frameX(s.pcm.size - 6)
        assertTrue(r.painter.down(near, screen.waveY + 5))
        r.painter.move(screen.waveX + screen.frameX(s.pcm.size / 2), screen.waveY + 5)
        r.painter.up(0, 0)
        val moved = session.song.gba.samples[0]
        assertEquals(4, moved.loopStart)
        assertEquals(screen.frameAt(screen.waveX + screen.frameX(s.pcm.size / 2)), moved.loopEnd)
        session.undo()
        assertSame(before, session.song)
        // The bell plays once: a touch says how to make it loop.
        val bell = Rig(slot = 3).advanced(0, Row.RATE)
        bell.tap(GbaCartSoundPainter.WAVE)
        assertEquals("Enable Forward loop before dragging its edges", session.message)
    }

    @Test
    fun envelopePointsAndMapKeysAreTouchedAsOnTheOriginal() {
        val r = Rig(slot = 1).advanced(2, Row.POINT)
        val env = GbaSoundView.envelope(session.song, r.state)
        val screen = r.painter.display
        val before = session.song
        // The point nearest in time to the touch is picked up and follows the finger.
        val px = screen.tickX(env.points[1].tick)
        assertTrue(r.painter.down(px + 1, screen.valueY(64)))
        assertEquals(1, r.state.envStep)
        r.painter.move(screen.tickX(env.points[1].tick + 2), screen.valueY(40))
        r.painter.up(0, 0)
        val moved = GbaSoundView.envelope(session.song, r.state).points[1]
        assertEquals(env.points[1].tick + 2, moved.tick)
        assertEquals(40, moved.value)
        session.undo()
        assertSame(before, session.song)
        // A key on the map becomes the key.
        r.advanced(1, Row.KEY)
        r.tap(screen.gridX + 3 * screen.cellW + 2, screen.gridY + 5 * screen.cellH + 2)
        assertEquals(63, r.state.dpcmKey)
    }

    @Test
    fun aStaleLayoutTakesTheTouchAndAHeldEditIsUsedUp() {
        val r = Rig(slot = 2).sound(Row.KEY)
        r.state.instField = GbaSoundView.rows(r.state).indexOf(Row.PAN)
        assertTrue("a touch on a layout drawn for another field is taken", r.painter.down(r.cx(GbaCartSoundPainter.CONTROL + 3), r.cy(GbaCartSoundPainter.CONTROL + 3)))
        r.painter.up(0, 0)
        assertEquals(Row.PAN, GbaSoundView.row(r.state))
        r.draw()
        r.pane.controller.press(Action.EDIT)
        r.tap(CartSound.NEXT)
        assertTrue(r.panel.editBlocked)
        r.pane.controller.release(Action.EDIT)
    }

    @Test
    fun listenButtonHoldsTheAuditionForAsLongAsItIsTouched() {
        val r = Rig(slot = 2).sound(Row.KEY)
        val heard = auditions.size
        assertTrue(r.painter.down(r.cx(CartSound.LISTEN), r.cy(CartSound.LISTEN)))
        assertTrue(r.pane.controller.auditionHeld)
        assertEquals(heard + 1, auditions.size)
        assertEquals(2, auditions.last())
        val released = releases
        r.painter.up(0, 0)
        assertFalse(r.pane.controller.auditionHeld)
        assertTrue(releases > released)
    }

    // ---- motion ------------------------------------------------------------------------------------------------

    @Test
    fun basicNeverAsksForAFrameAndFullSettles() {
        val basic = Rig(slot = 1).sound(Row.VOLUME)
        basic.frames = 0
        basic.state.instrument = 3; basic.draw()
        session.editGbaSample(2, "t") { it.copy(volume = 20) }; basic.draw()
        basic.pane.controller.press(Action.AUDITION); basic.draw(); basic.now += 100; basic.draw()
        basic.pane.controller.release(Action.AUDITION)
        basic.advanced(2, Row.POINT); basic.advanced(1, Row.KEY); basic.advanced(0, Row.RATE)
        assertEquals("Basic draws only when something changes", 0, basic.frames)

        val full = Rig(slot = 2, palette = Palette.CARTRIDGE).sound(Row.VOLUME)
        full.now = 10_000; full.draw()
        full.frames = 0; full.draw()
        assertEquals("a settled Full screen is still", 0, full.frames)
        session.editGbaSample(1, "t") { it.copy(volume = 30) }; full.draw()
        assertTrue("a changed control flashes", full.frames > 0)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals(0, full.frames)
        // A one-shot's place is shown while it sounds, then the screen rests.
        full.pane.controller.press(Action.AUDITION); full.draw()
        full.now += 50; full.frames = 0; full.draw()
        assertTrue("a sounding note moves its place", full.frames > 0)
        full.now += 10_000; full.frames = 0; full.draw()
        assertEquals("a one-shot that has ended leaves the screen still", 0, full.frames)
        full.pane.controller.release(Action.AUDITION)
        // A looping sample keeps its place moving for as long as it is held.
        full.state.instrument = 1; full.state.dpcmSample = -1; full.draw(); full.now += 1_000; full.draw()
        full.pane.controller.press(Action.AUDITION); full.draw()
        full.now += 10_000; full.frames = 0; full.draw()
        assertTrue("a held loop keeps moving", full.frames > 0)
        full.pane.controller.release(Action.AUDITION)
    }

    @Test
    fun aHeldNoteMovesAlongTheEnvelopeUntilItsSustainPoint() {
        // Slot 1's volume envelope sustains at its point 1, tick 8: at 128 BPM a tick is 19.5 ms.
        val r = Rig(slot = 1, palette = Palette.CARTRIDGE).advanced(2, Row.POINT)
        r.now = 10_000; r.draw()
        r.pane.controller.press(Action.AUDITION); r.draw()
        r.now += 60; r.frames = 0; r.draw()
        assertTrue("the place moves before the sustain point", r.frames > 0)
        r.now += 1_000; r.frames = 0; r.draw()
        assertEquals("held at the sustain point, the screen rests", 0, r.frames)
        r.pane.controller.release(Action.AUDITION)
    }

    @Test
    fun fullAtRestDrawsThePixelsOfBasic() {
        for (page in listOf(-1, 0, 1, 2, 3)) for (slot in listOf(1, 7, 40)) {
            fun draw(palette: Palette): RasterSurface {
                val surface = RasterSurface(1024, 768)
                var now = 0L
                val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = slot, dpcmSample = -1)
                if (page >= 0) { state.soundPanel("gba-maxmod").advanced = true; state.envelope = page; state.instField = 5 } else state.instField = 3
                val pane = PaneView(EditorSession(GbaCartShotsTest.kitSong()), state, 1f, surface, { now }, {})
                pane.palette = palette
                pane.controllerFocused = true
                pane.draw(1024, 768)
                now = 60_000L
                surface.clear()
                pane.draw(1024, 768)
                return surface
            }
            val full = draw(Palette.CARTRIDGE)
            val basic = draw(Palette.CARTRIDGE_BASIC)
            for (y in 0 until 768) for (x in 0 until 1024) {
                if (full.image.getRGB(x, y) != basic.image.getRGB(x, y)) throw AssertionError("page $page slot $slot differs at $x,$y")
            }
        }
    }

    /** Keeps the colours of every fill, as [org.thortracker.ui.ColourThemeTest] reads a pane. */
    private class Fills : Surface {
        val colours = ArrayList<Int>()
        var texts = 0
        override fun fillRect(l: Float, t: Float, r: Float, b: Float, color: Int) { colours += color }
        override fun fillRound(l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) { colours += color }
        override fun strokeRect(l: Float, t: Float, r: Float, b: Float, color: Int, width: Float, radius: Float) {}
        override fun line(x0: Float, y0: Float, x1: Float, y1: Float, color: Int, width: Float) {}
        override fun fillCircle(cx: Float, cy: Float, radius: Float, color: Int) {}
        override fun strokeCircle(cx: Float, cy: Float, radius: Float, color: Int, width: Float) {}
        override fun polyline(xs: FloatArray, ys: FloatArray, count: Int, color: Int, width: Float) {}
        override fun text(s: String, x: Float, top: Float, h: Float, color: Int, face: Face, bold: Boolean, size: Float, align: Align) { texts++ }
        override fun textWidth(s: String, face: Face, bold: Boolean, size: Float) = s.length * size / 2
    }

    @Test
    fun aWholePaneIsDrawnInTheCartridgeLookWithNoPlatformText() {
        for (song in listOf<() -> Song>({ GbaSystem.blank() }, { GbaCartShotsTest.bareSong() })) for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) for (advanced in listOf(false, true)) {
            val surface = Fills()
            val state = ViewState(kind = ViewKind.INSTRUMENT)
            state.soundPanel("gba-maxmod").advanced = advanced
            val pane = PaneView(EditorSession(song()), state, 1f, surface, { 0L }, {})
            pane.palette = palette
            pane.draw(1024, 768)
            assertEquals(palette.BG, surface.colours.first())
            assertTrue(surface.colours.contains(palette.TEXT))
            assertEquals("${palette.id}: no platform text", 0, surface.texts)
        }
        // The other colour themes still get the original painter.
        val surface = Fills()
        val pane = PaneView(EditorSession(GbaSystem.blank()), ViewState(kind = ViewKind.INSTRUMENT), 1f, surface, { 0L }, {})
        pane.palette = Palette.SLATE
        pane.draw(1024, 768)
        assertTrue(surface.texts > 0)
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
        for (page in listOf(-1, 0, 1, 2, 3)) for ((width, height) in listOf(1024 to 768, 1280 to 800)) {
            fun draw(surface: Surface) {
                var now = 0L
                val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = 7, dpcmSample = -1)
                if (page >= 0) { state.soundPanel("gba-maxmod").advanced = true; state.envelope = page; state.instField = 4 } else state.instField = 2
                val pane = PaneView(EditorSession(GbaCartShotsTest.kitSong()), state, 1f, surface, { now }, {})
                pane.palette = Palette.CARTRIDGE
                pane.controllerFocused = true
                pane.draw(width, height)
                now = 60_000L
                pane.draw(width, height)
            }
            val direct = RasterSurface(width, height).also { draw(it) }
            val blit = BlitSurface(RasterSurface(width, height)).also { draw(it) }
            assertEquals("page $page: one image a frame", 2, blit.blits)
            for (y in 0 until height) for (x in 0 until width) {
                if (direct.image.getRGB(x, y) != blit.inner.image.getRGB(x, y)) throw AssertionError("page $page ${width}x$height differs at $x,$y")
            }
        }
    }

    @Test
    fun aDragEndsWhenItsSoundGoesAway() {
        val r = Rig(slot = 2).sound(Row.KEY)
        val i = GbaCartSoundPainter.SOUND_ROWS.indexOf(Row.VOLUME)
        assertTrue(r.painter.down(r.painter.controlX(i, 10), r.painter.controlY(i)))
        assertNotNull(r.panel.cancelTouch)
        GbaSoundView.moveSlot(r.pane.controller, 1)
        val after = session.song
        r.painter.move(r.painter.controlX(i, 40), r.painter.controlY(i))
        assertSame("a drag on a slot that is no longer shown edits nothing", after, session.song)
        r.painter.up(0, 0)
    }
}
