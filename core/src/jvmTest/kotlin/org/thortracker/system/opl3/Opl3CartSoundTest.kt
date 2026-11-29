package org.thortracker.system.opl3

import org.thortracker.AllocationBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.MenuContext
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.system.fm.FmInstrumentPainter
import org.thortracker.system.opl3.Opl3InstrumentView.Page
import org.thortracker.system.opl3.Opl3InstrumentView.Row
import org.thortracker.ui.Align
import org.thortracker.ui.Face
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.RasterSurface
import org.thortracker.ui.Rect
import org.thortracker.ui.Surface
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartFont
import org.thortracker.ui.cart.CartSound

/**
 * The OPL3 instrument view in the Cartridge look: its layout on every device's canvas, its touch targets, and that a
 * touch makes the same edit as the same touch on the original painters.
 */
class Opl3CartSoundTest {
    private val session = EditorSession(Opl3System.demo())
    private val auditions = ArrayList<Pair<Int, Int>>()
    private var releases = 0

    init {
        session.onAudition = { channel, _, slot, _ -> auditions += channel to slot }
        session.onReleaseAudition = { releases++ }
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

    /** One pane showing the instrument view through the Cartridge painter, drawn and touched in canvas pixels. */
    private inner class Rig(
        val width: Int = 1024, val height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL, palette: Palette = Palette.CARTRIDGE_BASIC,
        val session: EditorSession = this@Opl3CartSoundTest.session,
    ) {
        val state = ViewState(kind = ViewKind.INSTRUMENT, zoom = zoom)
        val surface = Counting(width, height)
        var now = 0L
        var frames = 0
        val pane = PaneView(session, state, 2f, surface, { now }, { frames++ }).also { it.palette = palette; it.controllerFocused = true }
        val painter = Opl3InstrumentView.cartPainter(pane) as Opl3CartSoundPainter
        val px get() = pane.px
        val bottom get() = px.h - Cart.FOOTER
        val panel get() = state.soundPanel("opl3")

        fun draw() {
            pane.motion.beginFrame()
            px.begin(width, height, state.zoom, full = !pane.palette.basic, nowMs = now)
            surface.scale = px.k
            surface.originX = px.px(0)
            surface.originY = px.py(0)
            pane.controller.normalise()
            painter.draw(px, bottom)
        }

        fun show(advanced: Boolean, page: Page = Page.SOUND, field: Int = if (advanced) 4 else 2, slot: Int = state.instrument): Rig {
            panel.advanced = advanced
            state.envelope = page.ordinal
            state.instField = if (advanced && page == Page.CHORDS && field >= 3) 2 else field
            state.instrument = slot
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
        fun down(x: Int, y: Int) = painter.down(x, y)
        fun tap(x: Int, y: Int) { assertTrue("touch at $x,$y is taken", painter.down(x, y)); painter.up(x, y); draw() }
        fun tap(id: Int) { assertTrue("target $id is drawn", has(id)); tap(cx(id), cy(id)) }
        fun sound(): Opl3Instrument? = Opl3InstrumentView.sound(session.song, state)
        fun rows() = Opl3InstrumentView.rows(state)
        fun field(row: Row) = rows().indexOf(row)
    }

    private fun rig(width: Int = 1024, height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL, palette: Palette = Palette.CARTRIDGE_BASIC) =
        Rig(width, height, zoom, palette).also { it.draw() }

    private val displays = listOf(
        Triple(1024, 768, PaneZoom.NORMAL),  // Brick, 341 x 256
        Triple(1280, 800, PaneZoom.NORMAL),  // Deck, 426 x 266
        Triple(1920, 1080, PaneZoom.NORMAL), // Thor top, 480 x 270
        Triple(1240, 1080, PaneZoom.NORMAL), // Thor bottom, 413 x 360
        Triple(1280, 800, PaneZoom.SMALL),   // Deck one step out, 640 x 400
    )

    private val faces = listOf(false to Page.SOUND, true to Page.SOUND, true to Page.EXPERT, true to Page.DRUM, true to Page.CHORDS)

    private fun overlap(a: Rect, b: Rect) = a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    private fun name(advanced: Boolean, page: Page) = if (advanced) "Advanced $page" else "Sound"

    private companion object {
        const val LEAD = 1
        const val ORGAN_2 = 9
        const val EPIANO = 10
        const val BELL = 11
        const val KICK = 13
        const val EMPTY = 64
        const val GRID_CELLS = 48
    }

    /** The targets the chip's rows hold on a face: the six controls, or the head rows, the tabs and the page's settings. */
    private fun own(r: Rig, advanced: Boolean, page: Page): List<Int> = when {
        !advanced -> (0 until Opl3CartSoundPainter.CONTROLS).map { Opl3CartSoundPainter.CONTROL + it }
        page == Page.CHORDS -> (0..3).map { Opl3CartSoundPainter.PAGE + it } + listOf(Opl3CartSoundPainter.SHAPE)
        else -> listOf(Opl3CartSoundPainter.ROW + 1, Opl3CartSoundPainter.ROW + 2) + (0..3).map { Opl3CartSoundPainter.PAGE + it } +
            (4 until r.rows().size).map { Opl3CartSoundPainter.ROW + it } +
            if (page == Page.EXPERT) (0 until GRID_CELLS).map { Opl3CartSoundPainter.CELL + it } else emptyList()
    }

    // ---- layout ------------------------------------------------------------------------------------------------

    @Test
    fun everyControlHasItsOwnTargetInsideTheCanvasOnEveryDevice() {
        for ((w, h, zoom) in displays) for ((advanced, page) in faces) for (slot in listOf(LEAD, BELL, EMPTY)) {
            val r = Rig(w, h, zoom).show(advanced, page, slot = slot)
            val where = "${r.px.w}x${r.px.h} ${name(advanced, page)} slot $slot"
            assertEquals("$where draws only rectangles", 0, r.surface.other)
            assertEquals("$where stays inside the pane", 0, r.surface.outside)
            assertEquals("$where draws whole canvas pixels", 0, r.surface.ragged)
            assertTrue("$where draws", r.surface.rects > 200)
            assertEquals(advanced, r.painter.advancedShown)

            val shown = if (r.px.w >= 620) 32 else 16
            val chrome = listOf(CartSound.TAB, CartSound.TAB + 1, CartSound.NAME, CartSound.PREVIOUS, CartSound.NEXT, CartSound.LISTEN) +
                (0 until shown).map { CartSound.SLOT + it }
            val own = own(r, advanced, page)
            val all = chrome + own
            for (id in all) {
                val b = r.box(id)
                assertTrue("$where target $id inside the canvas: $b", b.left >= 0 && b.top >= 0 && b.right <= r.px.w && b.bottom <= r.bottom)
                assertTrue("$where target $id is big enough to touch: $b", b.width() >= 12 && b.height() >= 8)
            }
            for (i in all.indices) for (j in i + 1 until all.size) {
                assertFalse("$where targets ${all[i]} and ${all[j]} overlap", overlap(r.box(all[i]), r.box(all[j])))
            }
            for (id in own) {
                val b = r.box(id)
                assertTrue("$where target $id in the chip's rows: $b", b.top >= CartSound.STRIP_TOP + CartSound.STRIP_HEIGHT && b.bottom <= r.box(CartSound.LISTEN).top + 2)
            }
            assertFalse("$where has no other face's targets", r.has(if (advanced) Opl3CartSoundPainter.CONTROL else Opl3CartSoundPainter.PAGE))
            if (!advanced) assertTrue("$where shows the stops and the keyboard", r.painter.stopsShown && r.painter.keysShown)
            if (advanced && (page == Page.DRUM || page == Page.CHORDS) && slot != EMPTY) assertTrue("$where shows the keyboard", r.painter.keysShown)
        }
    }

    @Test
    fun theDisplayShowsTheAlgorithmOnEveryFaceThatHasOneOnEveryDevice() {
        for ((w, h, zoom) in displays) for (voicing in Opl3Curated.ALGORITHMS.indices) {
            val private = EditorSession(Opl3System.demo())
            private.editOpl3Instrument(LEAD, "t") { Opl3Curated.withAlgorithm(it, voicing) }
            for ((advanced, page) in faces) {
                val r = Rig(w, h, zoom, session = private).show(advanced, page)
                val where = "${r.px.w}x${r.px.h} ${name(advanced, page)} voicing $voicing"
                if (page == Page.DRUM || page == Page.CHORDS) assertEquals(where, -1, r.painter.diagramTier) else assertTrue("$where has its diagram", r.painter.diagramTier >= 0)
                assertEquals(where, 0, r.surface.outside)
            }
        }
        // An empty slot has no algorithm to draw on the Advanced face; Sound draws the sound it would become.
        assertEquals(-1, rig().show(true, slot = EMPTY).painter.diagramTier)
        assertTrue(rig().show(false, slot = EMPTY).painter.diagramTier >= 0)
    }

    @Test
    fun controlsStandInTheOrderTheDPadWalksThem() {
        for ((w, h, zoom) in displays) {
            val r = Rig(w, h, zoom).show(false)
            // Sound: Left and Right walk the controls, which read left to right, in one row or in two.
            val controls = (0 until Opl3CartSoundPainter.CONTROLS).map { r.box(Opl3CartSoundPainter.CONTROL + it) }
            for (i in 1 until controls.size) {
                val a = controls[i - 1]
                val b = controls[i]
                assertTrue("control $i follows ${i - 1}", (b.top == a.top && b.left >= a.right) || b.top >= a.bottom)
            }
            assertEquals(r.painter.oneRow, controls[5].top == controls[0].top)
            // Advanced: Up and Down walk mode, slot, name, Listen and page down the left column, then the page's
            // settings down the right one.
            for (page in listOf(Page.SOUND, Page.EXPERT, Page.DRUM)) {
                r.show(true, page)
                val head = listOf(r.box(CartSound.TAB + 1), r.box(CartSound.SLOT), r.box(Opl3CartSoundPainter.ROW + 1), r.box(Opl3CartSoundPainter.ROW + 2), r.box(Opl3CartSoundPainter.PAGE))
                for (i in 1 until head.size) assertTrue("$page head row $i is under the one before", head[i].top >= head[i - 1].bottom - 1)
                val settings = (4 until r.rows().size).map { r.box(Opl3CartSoundPainter.ROW + it) }
                for (i in 1 until settings.size) assertTrue("$page setting $i is under the one before", settings[i].top >= settings[i - 1].bottom)
                assertTrue("the settings are the column to the right", settings[0].left >= head[4].right)
                if (page == Page.EXPERT) for (g in 0 until 12) for (op in 0..3) {
                    val cell = r.box(Opl3CartSoundPainter.CELL + g * 4 + op)
                    assertEquals("a register's cells share its row", settings[3 + g].top, cell.top)
                    if (op > 0) assertEquals("operators stand left to right", r.box(Opl3CartSoundPainter.CELL + g * 4 + op - 1).right, cell.left)
                }
            }
            // Chords: the page tabs, then the shapes top to bottom in the right column.
            r.show(true, Page.CHORDS, field = 2)
            val tabs = r.box(Opl3CartSoundPainter.PAGE)
            val first = r.box(Opl3CartSoundPainter.SHAPE)
            val second = r.box(Opl3CartSoundPainter.SHAPE + 1)
            assertTrue(first.left >= tabs.right && second.top >= first.bottom)
        }
    }

    @Test
    fun theDpadFollowsTheOrgansControlsInTwoRowsOrOneAsDrawn() {
        // Two rows of three on most canvases: Down from Reed is Drop under it.
        val small = rig(1024, 768).show(false, field = 4)
        assertEquals(0, small.panel.arrangement)
        small.pane.controller.press(Action.DOWN); small.pane.controller.release(Action.DOWN)
        assertEquals(7, small.state.instField)
        // One row of six on a wide one: nothing under Reed, Right is Contour beside it.
        val large = rig(1280, 800, PaneZoom.SMALL).show(false, field = 4)
        assertTrue(large.painter.oneRow)
        assertEquals(Opl3SoundFace.ONE_ROW, large.panel.arrangement)
        large.pane.controller.press(Action.DOWN); large.pane.controller.release(Action.DOWN)
        assertEquals(4, large.state.instField)
        large.pane.controller.press(Action.RIGHT); large.pane.controller.release(Action.RIGHT)
        assertEquals(5, large.state.instField)
    }

    @Test
    fun extraRoomGoesToTheDisplayAndToLargerOperatorBoxes() {
        val small = rig(1024, 768).show(false)
        val tall = rig(1240, 1080).show(false)
        val large = rig(1280, 800, PaneZoom.SMALL).show(false)
        assertEquals(small.box(Opl3CartSoundPainter.CONTROL).height(), large.box(Opl3CartSoundPainter.CONTROL).height())
        assertTrue(large.box(Opl3CartSoundPainter.CONTROL).top - small.box(Opl3CartSoundPainter.CONTROL).top > 100)
        assertTrue("a larger display draws larger operator boxes", tall.painter.diagramTier > small.painter.diagramTier)
        assertEquals(2, large.painter.diagramTier)
        assertTrue("640 wide has its controls in one row", large.painter.oneRow)
        assertFalse(small.painter.oneRow)
        assertTrue(large.has(CartSound.SLOT + 31))
        assertFalse(small.has(CartSound.SLOT + 16))
        small.show(true, Page.EXPERT); large.show(true, Page.EXPERT)
        val cell = Opl3CartSoundPainter.CELL
        assertTrue(large.box(cell).width() > small.box(cell).width())
        assertTrue(large.box(cell).width() <= 60)
        assertTrue(large.box(cell).left - small.box(cell).left > 150)
    }

    @Test
    fun aPaneSmallerThanAnyDeviceStillDrawsInsideItself() {
        for ((w, h) in listOf(640 to 480, 400 to 300, 320 to 240)) for ((advanced, page) in faces) for (slot in listOf(LEAD, EMPTY)) {
            val r = Rig(w, h).show(advanced, page, slot = slot)
            assertEquals("${w}x$h ${name(advanced, page)}", 0, r.surface.outside)
            assertEquals(0, r.surface.other)
        }
        for ((advanced, page) in faces) Rig(200, 150).show(advanced, page)
        // The smallest canvas the look lays out, 320 by 240, still has every voicing's diagram.
        for (voicing in Opl3Curated.ALGORITHMS.indices) {
            val private = EditorSession(Opl3System.demo())
            private.editOpl3Instrument(LEAD, "t") { Opl3Curated.withAlgorithm(it, voicing) }
            for ((advanced, page) in faces.take(3)) assertTrue(Rig(640, 480, session = private).show(advanced, page).painter.diagramTier >= 0)
        }
    }

    // ---- words -------------------------------------------------------------------------------------------------

    @Test
    fun everyDescriptionCanBeSetInTheTypefaceAndFitsTwoLinesOnTheSmallestCanvas() {
        val r = rig()
        val chrome = CartSound(r.pane)
        fun check(text: String) {
            assertTrue("\"$text\" is a sentence", text.isNotEmpty() && text.first().isUpperCase() && text.endsWith("."))
            for (ch in text) assertTrue("no glyph for '$ch' in \"$text\"", CartFont.has(ch))
            assertTrue("\"$text\" fits two lines", chrome.descriptionLines(r.px, text) <= 2)
        }
        for (text in Opl3CartWords.SOUND + Opl3CartWords.ALL_ROWS) check(text)
        for (row in Row.entries) for (carrier in listOf(false, true)) check(Opl3CartWords.row(row, carrier))
        val sounds = ArrayList<Opl3Instrument>()
        for (preset in Opl3Presets.ALL) sounds += preset.instrument
        for (a in Opl3Curated.ALGORITHMS.indices) sounds += Opl3Curated.withAlgorithm(Opl3Presets.ALL[0].instrument, a)
        for (s in sounds) for (control in 0 until Opl3CartSoundPainter.CONTROLS) {
            check(Opl3CartWords.sound(s, control))
            for (v in 0..Opl3SoundMacros.maxima[control]) check(Opl3CartWords.sound(Opl3SoundMacros.set(s, control, v), control))
        }
    }

    @Test
    fun everyValueTheScreenWritesHasItsGlyphs() {
        val texts = ArrayList<String>()
        texts += Opl3Curated.WAVE_NAMES; texts += Opl3Curated.KEY_SCALES; texts += Opl3Curated.LFOS
        for (a in Opl3Curated.ALGORITHMS) { texts += a.name; texts += a.diagram }
        for (r in Opl3Curated.RATIOS_2OP + Opl3Curated.RATIOS_4OP) texts += r.name
        for (w in Opl3Curated.WAVES_2OP + Opl3Curated.WAVES_4OP) texts += w.name
        for (preset in Opl3Presets.ALL) { texts += preset.instrument.name; texts += Opl3Curated.summary(preset.instrument) }
        for (ms in listOf(0f, 3.4f, 12f, 524f, 1600f, 67100f, Float.POSITIVE_INFINITY)) texts += FmInstrumentPainter.timeText(ms)
        for (v in listOf(-96, -1, 0, 7, 96)) texts += Opl3Rules.signed(v)
        for (i in 0 until Opl3CartSoundPainter.CONTROLS) for (v in 0..Opl3SoundMacros.maxima[i]) texts += Opl3SoundMacros.text(i, v)
        for (note in Opl3Rules.NOTES) texts += Opl3System.noteName(note)
        for (chord in Opl3Chords.DEFAULT) texts += chord.name
        for (n in -48..48) if (n != 0) texts += Opl3CartChords.intervalName(n)
        for (text in texts) for (ch in text.uppercase()) assertTrue("no glyph for '$ch' in \"$text\"", CartFont.has(ch))
    }

    // ---- touch: the faces, the slots, the name ---------------------------------------------------------------------

    @Test
    fun pageTabsSwitchFacesWithoutTouchingThePatch() {
        val r = rig()
        val before = session.song
        r.tap(CartSound.TAB + 1)
        assertTrue(r.panel.advanced)
        assertTrue(r.painter.advancedShown)
        r.tap(CartSound.TAB)
        assertFalse(r.panel.advanced)
        assertFalse(r.painter.advancedShown)
        assertSame(before, session.song)
        assertFalse(session.canUndo)
        r.pane.controller.press(Action.EDIT)
        r.tap(CartSound.TAB + 1)
        assertTrue(r.panel.editBlocked)
        r.pane.controller.release(Action.EDIT)
        assertSame(before, session.song)
    }

    @Test
    fun soundSlotsSelectAndPublishLikeTheOriginalShell() {
        val r = rig().show(false, field = 4)
        r.tap(CartSound.SLOT + 2)
        assertEquals(3, r.state.instrument)
        assertEquals(3, session.selection.instrument)
        assertEquals(ViewKind.KEYBOARD, session.selection.context)
        assertEquals("Sound keeps its focused control", 4, r.state.instField)
        r.tap(CartSound.NEXT)
        assertEquals(4, r.state.instrument)
        repeat(5) { r.tap(CartSound.PREVIOUS) }
        assertEquals("the first slot is the end", 1, r.state.instrument)
        r.tap(CartSound.SLOT + KICK - 1)
        assertEquals(KICK, r.state.instrument)
        assertEquals(org.thortracker.system.fm.FmControls.mostUsedChannel(session.song, KICK), r.state.listenChannel)
        session.select(session.selection.copy(instrument = 2))
        r.tap(CartSound.SLOT + KICK - 1)
        assertEquals(KICK, session.selection.instrument)
        assertFalse(session.canUndo)
    }

    @Test
    fun theStripFollowsTheSelectionThroughAllSixtyFourSlots() {
        val r = rig().show(false, slot = 17)
        val shown = (0 until 64).count { r.has(CartSound.SLOT + it) }
        assertTrue("a run of the slots: $shown", shown in 12 until 64)
        r.tap(CartSound.SLOT + shown - 1)
        assertEquals("the run that came to slot 17 ends on it", 17, r.state.instrument)
        r.tap(CartSound.SLOT)
        assertEquals("a slot in view leaves the run where it is", 18 - shown, r.state.instrument)
        r.tap(CartSound.PREVIOUS)
        r.tap(CartSound.SLOT)
        assertEquals("stepping off the run's first slot moves it by one", 17 - shown, r.state.instrument)
        r.show(false, slot = 64)
        r.tap(CartSound.NEXT)
        assertEquals(64, r.state.instrument)
        r.tap(CartSound.SLOT + shown - 1)
        assertEquals(64, r.state.instrument)
        // At least half the bank at once on the widest canvas.
        val wide = rig(1280, 800, PaneZoom.SMALL).show(false, slot = 40)
        val wideShown = (0 until 64).count { wide.has(CartSound.SLOT + it) }
        assertTrue(wideShown >= 32)
        wide.tap(CartSound.SLOT)
        assertEquals(41 - wideShown, wide.state.instrument)
        wide.tap(CartSound.SLOT + wideShown - 1)
        assertEquals(40, wide.state.instrument)
    }

    @Test
    fun advancedSlotsFocusTheSlotFieldAndPublishWithoutMovingListen() {
        for (page in listOf(Page.EXPERT, Page.CHORDS)) {
            val r = rig().show(true, page, field = 2)
            r.state.listenChannel = 3
            r.draw()
            r.tap(CartSound.SLOT + 6)
            assertEquals(7, r.state.instrument)
            assertEquals(0, r.state.instField)
            assertEquals(7, session.selection.instrument)
            assertEquals("the original Advanced list leaves Listen where it is", 3, r.state.listenChannel)
            r.tap(CartSound.NEXT)
            assertEquals(8, r.state.instrument)
            r.tap(CartSound.PREVIOUS)
            assertEquals(7, r.state.instrument)
            assertFalse(session.canUndo)
        }
        val r = rig().show(true, Page.EXPERT, field = 10)
        r.pane.controller.press(Action.EDIT)
        r.tap(Opl3CartSoundPainter.ROW + 2)
        assertTrue(r.panel.editBlocked)
        r.pane.controller.release(Action.EDIT)
        assertFalse(session.canUndo)
    }

    /** A menu host that answers a text request with [answer], as the platform's keyboard would. */
    private class Keyboard(var answer: String?) : MenuContext {
        var title = ""
        var initial = ""
        var limit = 0
        var pending: ((String) -> Unit)? = null
        override fun menu(title: String, entries: List<Pair<String, () -> Unit>>, selected: Int) {}
        override fun text(title: String, initial: String, maxLength: Int, accepted: (String) -> Unit) {
            this.title = title; this.initial = initial; limit = maxLength
            val a = answer
            if (a != null) accepted(a) else pending = accepted
        }
        override fun pickFile(title: String, extensions: List<String>, maxBytes: Int, picked: (name: String, extension: String, bytes: ByteArray) -> Unit) {}
        override fun status(message: String) {}
        override fun error(message: String) {}
        override fun installRhythmRom(bytes: ByteArray): String? = null
    }

    @Test
    fun theNameAsksForTextOnSoundAndFocusesTheNameRowOnAdvanced() {
        val keyboard = Keyboard("Renamed by touch!")
        session.onMenuRequest = { build -> build(keyboard) }
        val r = rig().show(false)
        val before = session.song
        r.tap(CartSound.NAME)
        assertEquals(1, r.state.instField)
        assertEquals("Sound name", keyboard.title)
        assertEquals(before.opl3Instrument(1)!!.name, keyboard.initial)
        assertEquals(Opl3InstrumentView.NAME_MAX, keyboard.limit)
        assertEquals("Renamed by touch", r.sound()!!.name)
        assertEquals("Rename sound", session.undoLabel)
        session.undo()
        assertSame(before, session.song)
        keyboard.title = ""
        assertTrue(r.down(r.cx(CartSound.NAME), r.cy(CartSound.NAME)))
        r.painter.up(0, 0)
        assertEquals("", keyboard.title)
        r.draw()
        keyboard.answer = null
        r.tap(CartSound.NAME)
        r.state.instrument = 5
        keyboard.pending!!("Too late")
        assertSame(before, session.song)

        // Advanced: the header's name and the name row both move the cursor to the name; nothing is asked.
        keyboard.title = ""
        r.show(true, field = 6, slot = 1)
        r.tap(CartSound.NAME)
        assertEquals(1, r.state.instField)
        r.state.instField = 6
        r.draw()
        r.tap(Opl3CartSoundPainter.ROW + 1)
        assertEquals(1, r.state.instField)
        assertEquals("", keyboard.title)
        // The Chords page has no name row: its header's name moves nothing.
        r.show(true, Page.CHORDS, field = 2)
        r.tap(CartSound.NAME)
        assertEquals(Row.SHAPES, Opl3InstrumentView.row(r.state))
        assertSame(before, session.song)
    }

    // ---- touch: the Sound controls -------------------------------------------------------------------------------

    /** The original Sound face of the same view, drawn so its own hit boxes can be touched. */
    private inner class Classic(val session: EditorSession) {
        val state = ViewState(kind = ViewKind.INSTRUMENT)
        val surface = Counting(1024, 768)
        val pane = PaneView(session, state, 2f, surface, { 0L }, {}).also { it.palette = Palette.SLATE; it.controllerFocused = true }
        val painter = Opl3InstrumentView.painter(pane) as Opl3SoundPainter
        fun draw() {
            pane.draw(1024, 768)
            painter.draw(surface, Rect(0f, 0f, 1024f, 768f - pane.ink.unit * 1.9f))
        }
    }

    /** Where to touch Sound control [i] of the Cartridge screen to set [value]: the chip, or the place along the slider. */
    private fun controlPoint(r: Rig, i: Int, value: Int): Pair<Int, Int> {
        val box = r.box(Opl3CartSoundPainter.CONTROL + i)
        val x0 = box.left.toInt() + 10
        val width = box.width().toInt() - 14
        val max = Opl3SoundMacros.maxima[i]
        val chips = CHIPS[i]
        val x = if (chips > 0) x0 + value * (width / chips) + width / chips / 2 else x0 + 2 + Math.round(value.toFloat() * (width - 5) / max)
        return x to box.top.toInt() + 19
    }

    private val CHIPS = intArrayOf(6, 0, 8, 4, 0, 4)

    @Test
    fun soundControlsMakeTheSameEditAsTheOriginalScreenAndUndoAsOneStep() {
        for (slot in listOf(LEAD, BELL, KICK, EMPTY)) for (i in 0 until Opl3CartSoundPainter.CONTROLS) {
            val max = Opl3SoundMacros.maxima[i]
            for (value in (0..max step maxOf(1, max / 8)).toSet() + max) {
                val a = EditorSession(Opl3System.demo())
                val b = EditorSession(Opl3System.demo())
                val cart = Rig(session = a).show(false, slot = slot, field = i + 2)
                val classic = Classic(b).also { it.state.instrument = slot; it.state.instField = i + 2; it.draw() }
                val before = a.song
                val (x, y) = controlPoint(cart, i, value)
                assertTrue(cart.down(x, y)); cart.painter.up(x, y)
                val original = before.opl3Instrument(slot) ?: defaultOpl3Instrument(slot)
                val read = cart.sound()?.let { Opl3SoundMacros.value(it, i) }
                val where = "slot $slot ${Opl3SoundMacros.labels[i]} = $value"
                if (CHIPS[i] > 0) {
                    val expected = Opl3SoundMacros.set(original, i, value)
                    assertEquals(where, if (expected === original) before.opl3Instrument(slot) else expected, cart.sound())
                }
                val box = cart.box(Opl3CartSoundPainter.CONTROL + i)
                val width = box.width().toInt() - 14
                val target = if (CHIPS[i] > 0) value else Math.round((x - (box.left.toInt() + 10) - 2).toFloat() / (width - 5) * max).coerceIn(0, max)
                if (read != null && cart.sound() !== before.opl3Instrument(slot)) assertEquals(where, target, read)
                val rect = classic.painter.controlRect(i)
                assertTrue("$where: the classic has the control", rect.width() > 0f)
                assertTrue(classic.painter.down(classic.painter.valueX(i, target.toFloat() / max), rect.centerY()))
                classic.painter.up(0f, 0f)
                assertEquals(where, i + 2, cart.state.instField)
                assertEquals(where, classic.state.instField, cart.state.instField)
                assertEquals("$where makes the same sound", b.song.opl3Instrument(slot), a.song.opl3Instrument(slot))
                assertEquals("$where under the same undo label", b.undoLabel, a.undoLabel)
                assertEquals(where, b.canUndo, a.canUndo)
                if (a.canUndo) { a.undo(); assertSame(where, before, a.song) }
            }
        }
    }

    @Test
    fun draggingAcrossASoundControlIsOneUndoStepAndIsHeardWhileListenIsHeld() {
        val r = rig().show(false)
        val before = session.song
        val box = r.box(Opl3CartSoundPainter.CONTROL + 4) // Release
        val y = box.top.toInt() + 19
        r.pane.controller.press(Action.AUDITION)
        val heard = auditions.size
        assertTrue(r.down(box.left.toInt() + 12, y))
        assertNotNull(r.panel.cancelTouch)
        r.painter.move(box.centerX().toInt(), y)
        r.painter.move(box.right.toInt() + 40, y) // past the end: the largest value
        r.painter.up(box.right.toInt() + 40, y)
        r.pane.controller.release(Action.AUDITION)
        assertEquals(15, Opl3SoundMacros.value(r.sound()!!, 4))
        assertTrue("each change is heard", auditions.size >= heard + 2)
        assertNull(r.panel.cancelTouch)
        assertEquals("Set Release", session.undoLabel)
        session.undo()
        assertSame(before, session.song)
        assertFalse(session.canUndo)
        // Drawbar moves every modulator from where the drag began, not from where the last step left it.
        val drawbar = r.box(Opl3CartSoundPainter.CONTROL + 1)
        val dy = drawbar.top.toInt() + 19
        assertTrue(r.down(drawbar.left.toInt() + 12, dy))
        for (x in drawbar.left.toInt() + 12..drawbar.right.toInt()) r.painter.move(x, dy)
        r.painter.up(0, 0)
        assertEquals(Opl3SoundMacros.set(before.opl3Instrument(1)!!, 1, 63), r.sound())
        session.undo()
        assertSame(before, session.song)
    }

    @Test
    fun aControlThatDoesNotApplyOnlyTakesTheCursor() {
        val r = rig().show(false, slot = ORGAN_2, field = 5)
        val before = session.song
        assertFalse(Opl3SoundMacros.enabled(r.sound()!!, 1))
        val (x, y) = controlPoint(r, 1, 63)
        r.tap(x, y)
        assertEquals(3, r.state.instField)
        assertSame("an additive sound has no modulators to pull out", before, session.song)
        assertNull(r.panel.cancelTouch)
    }

    @Test
    fun shapingAnEmptySlotMakesItsSound() {
        assertNull(session.song.opl3Instrument(EMPTY))
        val r = rig().show(false, slot = EMPTY)
        val (x, y) = controlPoint(r, 3, 1)
        r.tap(x, y)
        assertEquals(Opl3SoundMacros.set(defaultOpl3Instrument(EMPTY), 3, 1), r.sound())
        session.undo()
        assertNull(session.song.opl3Instrument(EMPTY))
    }

    @Test
    fun aTouchNeverEditsWhileAHeldEditIsBlockedAndADragEndsWhenItsSoundGoesAway() {
        val r = rig().show(false)
        val before = session.song
        r.pane.controller.press(Action.EDIT)
        r.tap(CartSound.SLOT + 1)
        assertTrue(r.panel.editBlocked)
        r.pane.controller.press(Action.RIGHT); r.pane.controller.release(Action.RIGHT)
        assertSame(before, session.song)
        r.pane.controller.release(Action.EDIT)
        assertFalse(r.panel.editBlocked)

        val box = r.box(Opl3CartSoundPainter.CONTROL + 4)
        assertTrue(r.down(box.left.toInt() + 12, box.top.toInt() + 19))
        val dragged = session.song
        r.state.instrument = 5
        r.panel.invalidate()
        r.painter.move(box.right.toInt() - 4, box.top.toInt() + 19)
        r.painter.up(0, 0)
        assertSame(dragged, session.song)

        r.draw()
        val shown = session.song
        session.editOpl3Instrument(5, "elsewhere") { it.copy(feedback = (it.feedback + 1) % 8) }
        val elsewhere = session.song
        assertTrue(r.down(box.right.toInt() - 4, box.top.toInt() + 19))
        r.painter.up(0, 0)
        assertSame(elsewhere, session.song)
        assertTrue(shown !== elsewhere)
    }

    @Test
    fun listenButtonHoldsTheAuditionForAsLongAsItIsTouched() {
        for (advanced in listOf(false, true)) {
            val r = rig().show(advanced, slot = EPIANO)
            r.state.listenChannel = 7
            r.draw()
            val heard = auditions.size
            assertTrue(r.down(r.cx(CartSound.LISTEN), r.cy(CartSound.LISTEN)))
            assertTrue(r.pane.controller.auditionHeld)
            assertEquals(heard + 1, auditions.size)
            assertEquals("a 4-op sound is heard on FM 1", 0 to EPIANO, auditions.last())
            val released = releases
            r.painter.up(0, 0)
            assertFalse(r.pane.controller.auditionHeld)
            assertEquals(released + 1, releases)
            r.pane.controller.press(Action.AUDITION)
            assertTrue(r.down(r.cx(CartSound.LISTEN), r.cy(CartSound.LISTEN)))
            r.painter.up(0, 0)
            assertTrue(r.pane.controller.auditionHeld)
            r.pane.controller.release(Action.AUDITION)
        }
    }

    // ---- touch: the Advanced pages -------------------------------------------------------------------------------

    @Test
    fun advancedTouchesMoveTheCursorAsOnTheOriginalPageAndNeverEdit() {
        val r = rig().show(true)
        val before = session.song
        for (page in listOf(Page.SOUND, Page.EXPERT, Page.DRUM)) {
            r.state.instField = r.field(Row.PAGE)
            r.draw()
            r.tap(Opl3CartSoundPainter.PAGE + page.ordinal)
            assertEquals(page, Opl3InstrumentView.page(r.state))
            assertEquals(page, r.painter.pageShown)
            assertEquals("the cursor stays on the page row", r.field(Row.PAGE), r.state.instField)
            for (f in 4 until r.rows().size) {
                r.tap(Opl3CartSoundPainter.ROW + f)
                assertEquals("$page field $f", f, r.state.instField)
            }
            r.tap(Opl3CartSoundPainter.ROW + 2)
            assertEquals(Row.LISTEN, Opl3InstrumentView.row(r.state))
            r.tap(Opl3CartSoundPainter.ROW + 1)
            assertEquals(Row.NAME, Opl3InstrumentView.row(r.state))
        }
        // The Expert grid: a cell takes the cursor to its register and its operator; the register's label keeps the operator.
        r.show(true, Page.EXPERT, slot = BELL)
        for (g in 0 until 12) for (op in 0..3) {
            r.tap(Opl3CartSoundPainter.CELL + g * 4 + op)
            assertEquals(Opl3InstrumentView.GRID[g], Opl3InstrumentView.row(r.state))
            assertEquals(op, Opl3InstrumentView.operator(r.state))
        }
        r.tap(Opl3CartSoundPainter.ROW + r.field(Row.OP_TL))
        assertEquals(Row.OP_TL, Opl3InstrumentView.row(r.state))
        assertEquals("the label keeps the operator", 3, Opl3InstrumentView.operator(r.state))
        // Chords: a shape takes the cursor to the table and that shape; an interval cell to that interval too.
        r.state.instField = r.field(Row.PAGE); r.draw()
        r.tap(Opl3CartSoundPainter.PAGE + Page.CHORDS.ordinal)
        assertEquals(Page.CHORDS, r.painter.pageShown)
        r.tap(Opl3CartSoundPainter.SHAPE + 3)
        assertEquals(Row.SHAPES, Opl3InstrumentView.row(r.state))
        assertEquals(3, r.state.envStep)
        // The row that adds a shape is a row like the others.
        r.state.envStep = session.song.opl3.chords.size; r.draw()
        r.state.envStep = 0
        r.tap(Opl3CartSoundPainter.SHAPE + session.song.opl3.chords.size)
        assertEquals(session.song.opl3.chords.size, r.state.envStep)
        assertSame(before, session.song)
        assertFalse(session.canUndo)
        // Showing a page keeps the cursor on a row both pages have, and puts it on the page row otherwise.
        r.show(true, Page.SOUND, field = 2)
        r.tap(Opl3CartSoundPainter.PAGE + Page.DRUM.ordinal)
        assertEquals(Row.LISTEN, Opl3InstrumentView.row(r.state))
        r.state.instField = r.field(Row.SWEEP_END)
        r.draw()
        r.tap(Opl3CartSoundPainter.PAGE + Page.SOUND.ordinal)
        assertEquals(Row.PAGE, Opl3InstrumentView.row(r.state))
    }

    @Test
    fun anIntervalCellPicksThatIntervalOfTheShape() {
        val r = rig().show(true, Page.CHORDS, field = 2)
        val row = r.box(Opl3CartSoundPainter.SHAPE + 2)
        // The interval columns are the right part of the row: walk along it and read where the cursor lands.
        val seen = HashSet<Int>()
        for (x in row.left.toInt() until row.right.toInt()) {
            r.state.programField = 0; r.draw()
            r.tap(x, row.centerY().toInt())
            assertEquals(2, r.state.envStep)
            seen += r.state.programField
        }
        assertEquals("every interval can be picked", setOf(0, 1, 2, 3), seen)
        assertFalse(session.canUndo)
    }

    // ---- what the screen shows -----------------------------------------------------------------------------------

    /** A pane drawn into pixels, for reading back what a state looks like. */
    private fun picture(palette: Palette, at: Long = 60_000L, prepare: (PaneView, EditorSession) -> Unit): RasterSurface {
        val surface = RasterSurface(1024, 768)
        var now = 0L
        val private = EditorSession(Opl3System.demo())
        val pane = PaneView(private, ViewState(kind = ViewKind.INSTRUMENT), 2f, surface, { now }, {})
        pane.palette = palette
        pane.controllerFocused = true
        prepare(pane, private)
        pane.draw(1024, 768)
        now = at
        surface.clear()
        pane.draw(1024, 768)
        return surface
    }

    private fun count(s: RasterSurface, colour: Int): Int {
        var n = 0
        for (y in 1 until s.height step 3) for (x in 1 until s.width step 3) if (s.image.getRGB(x, y) == colour) n++
        return n
    }

    private fun same(a: RasterSurface, b: RasterSurface): Boolean {
        for (y in 0 until a.height) for (x in 0 until a.width) if (a.image.getRGB(x, y) != b.image.getRGB(x, y)) return false
        return true
    }

    @Test
    fun theDisplayIsDrawnInTheTextModeColoursBrassModulatorsAndIvoryCarriers() {
        for ((advanced, page) in faces.take(3)) {
            val chain = picture(Palette.CARTRIDGE_BASIC) { pane, s ->
                pane.state.soundPanel("opl3").advanced = advanced; pane.state.envelope = page.ordinal
                s.editOpl3Instrument(1, "t") { Opl3Curated.withAlgorithm(it, 2) }
            }
            val additive = picture(Palette.CARTRIDGE_BASIC) { pane, s ->
                pane.state.soundPanel("opl3").advanced = advanced; pane.state.envelope = page.ordinal
                s.editOpl3Instrument(1, "t") { Opl3Curated.withAlgorithm(it, 1) }
            }
            val where = name(advanced, page)
            assertTrue("$where has the screen's black", count(chain, Opl3CartScreen.BLACK) > 1000)
            assertTrue("$where has its cyan box drawing", count(chain, Opl3CartScreen.CYAN) > 50)
            assertTrue("$where: a chain's three modulators are brass", count(chain, Opl3CartScreen.BROWN) > 50)
            assertEquals("$where: an additive sound has no modulators, so no brass", 0, count(additive, Opl3CartScreen.BROWN))
        }
        // The Sound face's stops: a stop pushed in for each operator a 2-op sound does not play.
        val two = picture(Palette.CARTRIDGE_BASIC) { _, _ -> }
        val four = picture(Palette.CARTRIDGE_BASIC) { _, s -> s.editOpl3Instrument(1, "t") { Opl3Curated.withAlgorithm(it, 5) } }
        assertTrue(count(four, Opl3CartScreen.WHITE) > count(two, Opl3CartScreen.WHITE))
    }

    @Test
    fun basicDrawsTheSamePixelsAsFullAtRest() {
        for ((advanced, page) in faces) for (slot in listOf(LEAD, BELL, EMPTY)) {
            val set = { pane: PaneView, _: EditorSession ->
                pane.state.soundPanel("opl3").advanced = advanced; pane.state.envelope = page.ordinal
                pane.state.instrument = slot; pane.state.instField = if (advanced) (if (page == Page.CHORDS) 2 else 6) else 3
            }
            assertTrue("${name(advanced, page)} slot $slot", same(picture(Palette.CARTRIDGE, 60_000L, set), picture(Palette.CARTRIDGE_BASIC, 60_000L, set)))
        }
    }

    // ---- motion ------------------------------------------------------------------------------------------------

    @Test
    fun basicNeverAsksForAFrameAndFullSettles() {
        for ((advanced, page) in faces) {
            val basic = rig().show(advanced, page)
            basic.frames = 0
            basic.state.instrument = BELL; basic.state.instField = if (advanced) (if (page == Page.CHORDS) 2 else 5) else 3; basic.draw()
            session.editOpl3Instrument(BELL, "t") { it.copy(feedback = (it.feedback + 1) % 8, algorithm = (it.algorithm + 1) % 4) }; basic.draw()
            basic.pane.controller.press(Action.AUDITION); basic.draw(); basic.now += 100; basic.draw()
            basic.pane.controller.release(Action.AUDITION)
            assertEquals("Basic draws only when something changes (${name(advanced, page)})", 0, basic.frames)

            val full = rig(palette = Palette.CARTRIDGE).show(advanced, page)
            full.now = 10_000; full.draw()
            full.frames = 0
            full.draw()
            assertEquals("a settled Full screen is still", 0, full.frames)
            full.state.instrument = 2; full.draw()
            assertTrue(full.frames > 0)
            full.now += 1_000; full.frames = 0; full.draw()
            assertEquals("every effect is over within a second", 0, full.frames)
            session.editOpl3Instrument(2, "t") { it.copy(feedback = (it.feedback + 1) % 8, algorithm = (it.algorithm + 1) % 2) }; full.draw()
            if (page != Page.CHORDS) assertTrue(full.frames > 0)
            full.now += 1_000; full.frames = 0; full.draw()
            assertEquals(0, full.frames)
            if (page == Page.CHORDS) continue
            full.pane.controller.press(Action.AUDITION); full.draw()
            full.now += 60; full.frames = 0; full.draw()
            assertTrue("the display follows the sound (${name(advanced, page)})", full.frames > 0)
            full.now += 60_000; full.frames = 0; full.draw()
            assertEquals("a held note that has settled leaves the screen still", 0, full.frames)
            full.pane.controller.release(Action.AUDITION)
            full.now += 1_000; full.draw(); full.frames = 0; full.draw()
            assertEquals(0, full.frames)
        }
    }

    @Test
    fun aSoundPlayingLightsItsStopsInFullAndLeavesBasicAsItWas() {
        val listen = { pane: PaneView, _: EditorSession -> pane.state.instField = 3; pane.controller.press(Action.AUDITION); Unit }
        val still = { pane: PaneView, _: EditorSession -> pane.state.instField = 3 }
        val playing = picture(Palette.CARTRIDGE, 60L, listen)
        val rest = picture(Palette.CARTRIDGE, 60_000L, still)
        assertFalse("the stops light up while it plays", same(playing, rest))
        // Basic shows the Listen button lit and nothing else moving.
        val basic = picture(Palette.CARTRIDGE_BASIC, 60L, listen)
        val basicRest = picture(Palette.CARTRIDGE_BASIC, 60L, still)
        assertFalse(same(basic, basicRest))
        var differ = 0
        for (y in 0 until 768) for (x in 0 until 1024) if (basic.image.getRGB(x, y) != basicRest.image.getRGB(x, y)) differ++
        assertTrue("only the Listen button changes in Basic ($differ pixels)", differ < 120 * 60 * 9)
    }

    // ---- cost --------------------------------------------------------------------------------------------------

    @Test
    fun aSettledFrameAllocatesNothing() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        for ((advanced, page) in faces) for (slot in listOf(LEAD, BELL, EMPTY)) {
            val field = when { !advanced -> 5; page == Page.EXPERT -> 13; page == Page.CHORDS -> 2; else -> 5 }
            val r = rig(palette = Palette.CARTRIDGE).show(advanced, page, field = field, slot = slot)
            if (page == Page.CHORDS) { r.state.envStep = 3; r.state.programField = 1 }
            r.now = 60_000
            r.draw()
            repeat(300) { r.painter.draw(r.px, r.bottom) }
            val perFrame = leastPerFrame(bean, thread) { r.painter.draw(r.px, r.bottom) }
            println("opl3-cart-alloc ${name(advanced, page)} slot $slot: $perFrame bytes a frame")
            assertTrue("${name(advanced, page)} slot $slot allocates $perFrame bytes a frame", perFrame <= AllocationBudget.bytes)
        }
        // The same while a sound plays and the display follows it.
        for (advanced in listOf(false, true)) {
            val r = rig(palette = Palette.CARTRIDGE).show(advanced, slot = BELL)
            r.pane.controller.press(Action.AUDITION)
            r.draw()
            r.now += 150
            r.pane.motion.beginFrame()
            repeat(300) { r.painter.draw(r.px, r.bottom) }
            val perFrame = leastPerFrame(bean, thread) { r.painter.draw(r.px, r.bottom) }
            r.pane.controller.release(Action.AUDITION)
            println("opl3-cart-alloc ${name(advanced, Page.SOUND)} playing: $perFrame bytes a frame")
            assertTrue("a playing sound allocates $perFrame bytes a frame", perFrame <= AllocationBudget.bytes)
        }
    }

    private fun leastPerFrame(bean: com.sun.management.ThreadMXBean, thread: Long, frame: () -> Unit): Long {
        var least = Long.MAX_VALUE
        repeat(3) {
            val before = bean.getThreadAllocatedBytes(thread)
            repeat(200) { frame() }
            least = minOf(least, (bean.getThreadAllocatedBytes(thread) - before) / 200)
        }
        return least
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
        for ((advanced, page) in faces) for ((width, height) in listOf(1024 to 768, 1240 to 1080)) for (listening in listOf(false, true)) {
            fun draw(surface: Surface) {
                var now = 0L
                val pane = PaneView(EditorSession(Opl3System.demo()), ViewState(kind = ViewKind.INSTRUMENT, instField = if (page == Page.CHORDS) 2 else 5, instrument = BELL), 1f, surface, { now }, {})
                pane.state.soundPanel("opl3").advanced = advanced
                pane.state.envelope = page.ordinal
                pane.palette = Palette.CARTRIDGE
                pane.controllerFocused = true
                if (listening) pane.controller.press(Action.AUDITION)
                pane.draw(width, height)
                now = if (listening) 120L else 60_000L
                pane.draw(width, height)
            }
            val direct = RasterSurface(width, height).also { draw(it) }
            val blit = BlitSurface(RasterSurface(width, height)).also { draw(it) }
            assertEquals("${name(advanced, page)}: one image a frame", 2, blit.blits)
            for (y in 0 until height) for (x in 0 until width) {
                if (direct.image.getRGB(x, y) != blit.inner.image.getRGB(x, y)) throw AssertionError("${name(advanced, page)} ${width}x$height differs at $x,$y")
            }
        }
    }
}
