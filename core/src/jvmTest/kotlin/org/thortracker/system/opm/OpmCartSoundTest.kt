package org.thortracker.system.opm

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
import org.thortracker.system.fm.FmCart
import org.thortracker.system.fm.FmInstrumentPainter
import org.thortracker.system.opm.OpmInstrumentView.Page
import org.thortracker.system.opm.OpmInstrumentView.Row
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
 * The YM2151 instrument view in the Cartridge look: its layout on every device's canvas, its touch targets, and
 * that a touch makes the same edit as the same touch on the original painters.
 */
class OpmCartSoundTest {
    private val session = EditorSession(OpmSystem.demo())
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
        fun reset() { rects = 0; other = 0; outside = 0; ragged = 0 }
    }

    /** One pane showing the instrument view through the Cartridge painter, drawn and touched in canvas pixels. */
    private inner class Rig(
        val width: Int = 1024, val height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL, palette: Palette = Palette.CARTRIDGE_BASIC,
        val session: EditorSession = this@OpmCartSoundTest.session,
    ) {
        val state = ViewState(kind = ViewKind.INSTRUMENT, zoom = zoom)
        val surface = Counting(width, height)
        var now = 0L
        var frames = 0
        val pane = PaneView(session, state, 2f, surface, { now }, { frames++ }).also { it.palette = palette; it.controllerFocused = true }
        val painter = OpmInstrumentView.cartPainter(pane) as OpmCartSoundPainter
        val px get() = pane.px
        val bottom get() = px.h - Cart.FOOTER
        val panel get() = state.soundPanel("opm")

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
            state.envelope = OpmInstrumentView.PAGES.indexOf(page)
            state.instField = field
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
        fun sound(): OpmInstrument? = OpmInstrumentView.sound(session.song, state)
        fun rows() = OpmInstrumentView.rows(state)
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

    private val faces = listOf(false to Page.SOUND, true to Page.SOUND, true to Page.EXPERT, true to Page.DRUM)

    private fun overlap(a: Rect, b: Rect) = a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    private fun name(advanced: Boolean, page: Page) = if (advanced) "Advanced $page" else "Sound"

    private companion object {
        const val LEAD = 1
        const val KICK = 6
        const val HAT = 8
        const val EMPTY = 64
    }

    /** The targets the chip's rows hold on a face: the six controls, or the head rows, the page tabs and the page's settings. */
    private fun own(r: Rig, advanced: Boolean, page: Page): List<Int> = if (!advanced) (0 until OpmCartSoundPainter.CONTROLS).map { OpmCartSoundPainter.CONTROL + it }
        else listOf(OpmCartSoundPainter.ROW + 1, OpmCartSoundPainter.ROW + 2) + (0..2).map { OpmCartSoundPainter.PAGE + it } +
            (4 until r.rows().size).map { OpmCartSoundPainter.ROW + it } +
            if (page == Page.EXPERT) (0 until 44).map { OpmCartSoundPainter.CELL + it } else emptyList()

    // ---- layout ------------------------------------------------------------------------------------------------

    @Test
    fun everyControlHasItsOwnTargetInsideTheCanvasOnEveryDevice() {
        for ((w, h, zoom) in displays) for ((advanced, page) in faces) for (slot in listOf(LEAD, HAT, EMPTY)) {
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
                assertTrue("$where target $id is big enough to touch: $b", b.width() >= 12 && b.height() >= 9)
            }
            for (i in all.indices) for (j in i + 1 until all.size) {
                assertFalse("$where targets ${all[i]} and ${all[j]} overlap", overlap(r.box(all[i]), r.box(all[j])))
            }
            // The chip's own rows lie between the slot strip and the description.
            for (id in own) {
                val b = r.box(id)
                assertTrue("$where target $id in the chip's rows: $b", b.top >= CartSound.STRIP_TOP + CartSound.STRIP_HEIGHT && b.bottom <= r.box(CartSound.LISTEN).top + 2)
            }
            assertFalse("$where has no other face's targets", r.has(if (advanced) OpmCartSoundPainter.CONTROL else OpmCartSoundPainter.PAGE))
        }
    }

    @Test
    fun theDisplayShowsTheAlgorithmOnEveryFaceThatHasOneOnEveryDevice() {
        for ((w, h, zoom) in displays) for (algorithm in 0..7) {
            val private = EditorSession(OpmSystem.demo())
            private.editOpmInstrument(LEAD, "t") { it.copy(algorithm = algorithm) }
            for ((advanced, page) in faces) {
                val r = Rig(w, h, zoom, session = private).show(advanced, page)
                val where = "${r.px.w}x${r.px.h} ${name(advanced, page)} algorithm $algorithm"
                if (page == Page.DRUM) assertEquals(where, -1, r.painter.diagramTier) else assertTrue("$where has its diagram", r.painter.diagramTier >= 0)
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
            // Sound: Left and Right walk the mode, the name and the controls, which stand left to right in one row.
            val controls = (0 until OpmCartSoundPainter.CONTROLS).map { r.box(OpmCartSoundPainter.CONTROL + it) }
            for (i in 1 until controls.size) {
                assertTrue(controls[i].left >= controls[i - 1].right)
                assertEquals(controls[0].top, controls[i].top)
            }
            // Advanced: Up and Down walk mode, slot, name, Listen and page down the left column, then the page's
            // settings down the right one.
            for (page in Page.entries) {
                r.show(true, page)
                val head = listOf(r.box(CartSound.TAB + 1), r.box(CartSound.SLOT), r.box(OpmCartSoundPainter.ROW + 1), r.box(OpmCartSoundPainter.ROW + 2), r.box(OpmCartSoundPainter.PAGE))
                for (i in 1 until head.size) assertTrue("$page head row $i is under the one before", head[i].top >= head[i - 1].bottom - 1)
                val settings = (4 until r.rows().size).map { r.box(OpmCartSoundPainter.ROW + it) }
                for (i in 1 until settings.size) assertTrue("$page setting $i is under the one before", settings[i].top >= settings[i - 1].bottom)
                assertTrue("the settings are the column to the right", settings[0].left >= head[4].right)
                if (page == Page.EXPERT) for (g in 0 until 11) for (op in 0..3) {
                    val cell = r.box(OpmCartSoundPainter.CELL + g * 4 + op)
                    assertEquals("a register's cells share its row", settings[4 + g].top, cell.top)
                    if (op > 0) assertEquals("operators stand left to right", r.box(OpmCartSoundPainter.CELL + g * 4 + op - 1).right, cell.left)
                }
            }
        }
    }

    @Test
    fun extraRoomGoesToTheDisplayAndToLargerOperatorBoxes() {
        val small = rig(1024, 768).show(false)
        val tall = rig(1240, 1080).show(false)
        val large = rig(1280, 800, PaneZoom.SMALL).show(false)
        // The control row keeps its height; the display takes the rest.
        assertEquals(small.box(OpmCartSoundPainter.CONTROL).height(), large.box(OpmCartSoundPainter.CONTROL).height())
        assertTrue(large.box(OpmCartSoundPainter.CONTROL).top - small.box(OpmCartSoundPainter.CONTROL).top > 100)
        assertTrue("a larger display draws larger operator boxes", tall.painter.diagramTier > small.painter.diagramTier)
        assertEquals(2, large.painter.diagramTier)
        // A canvas 640 wide shows half the bank at once, a smaller one a quarter.
        assertTrue(large.has(CartSound.SLOT + 31))
        assertFalse(small.has(CartSound.SLOT + 16))
        // Advanced: the register grid's cells widen to a limit and the rest goes to the display's column.
        small.show(true, Page.EXPERT); large.show(true, Page.EXPERT)
        val cell = OpmCartSoundPainter.CELL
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
        // Smaller than the smallest canvas the look lays out, it has no room, but it does not fail.
        for ((advanced, page) in faces) Rig(200, 150).show(advanced, page)
        // The smallest canvas the look lays out, 320 by 240, still has every algorithm's diagram.
        for (algorithm in 0..7) {
            val private = EditorSession(OpmSystem.demo())
            private.editOpmInstrument(LEAD, "t") { it.copy(algorithm = algorithm) }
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
        for (text in OpmCartWords.SOUND + OpmCartWords.ALL_ROWS) check(text)
        for (row in Row.entries) for (carrier in listOf(false, true)) check(OpmCartWords.row(row, carrier))
        val sounds = ArrayList<OpmInstrument>()
        for (preset in OpmPresets.ALL) sounds += preset.instrument
        for (slot in 1..OpmSystem.SLOTS) session.song.opmInstrument(slot)?.let { sounds += it }
        for (n in 0..31) sounds += OpmPresets.ALL[0].instrument.copy(noise = true, noiseFrequency = n)
        for (a in 0..7) sounds += OpmPresets.ALL[0].instrument.copy(algorithm = a)
        for (s in sounds) for (control in 0 until OpmCartSoundPainter.CONTROLS) {
            check(OpmCartWords.sound(s, control))
            for (v in 0..OpmSoundMacros.maxima[control] step maxOf(1, OpmSoundMacros.maxima[control] / 4)) check(OpmCartWords.sound(OpmSoundMacros.set(s, control, v), control))
        }
    }

    @Test
    fun everyValueTheScreenWritesHasItsGlyphs() {
        val texts = ArrayList<String>()
        texts += OpmCurated.PMS_TEXT; texts += OpmCurated.AMS_TEXT; texts += OpmCurated.DT2_TEXT; texts += OpmCurated.KEY_SCALES
        for (a in OpmCurated.ALGORITHMS) { texts += a.name; texts += a.diagram }
        for (ratio in OpmCurated.RATIOS) texts += ratio.name
        for (preset in OpmPresets.ALL) { texts += preset.name; texts += OpmCurated.summary(preset.instrument); for (o in preset.instrument.operators) texts += OpmCurated.ratioText(o) }
        for (n in 0..31) texts += OpmCurated.noiseText(n)
        for (d in 0..7) texts += OpmCurated.detuneText(d)
        for (ms in listOf(0f, 3.4f, 12f, 524f, 1600f, 67100f, Float.POSITIVE_INFINITY)) texts += FmInstrumentPainter.timeText(ms)
        for (v in listOf(-96, -1, 0, 7, 96)) texts += FmInstrumentPainter.signed(v)
        for (i in 0 until OpmCartSoundPainter.CONTROLS) for (v in 0..OpmSoundMacros.maxima[i]) texts += OpmSoundMacros.text(i, v)
        for (note in OpmRules.NOTES) texts += OpmSystem.noteName(note)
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
        // A held Edit does not cross faces: it is used up and blocked, as on the original shell.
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
        // Moving to a slot moves Listen to the channel that plays it most; a noise sound listens on FM 8.
        r.tap(CartSound.SLOT + HAT - 1)
        assertEquals(HAT, r.state.instrument)
        assertEquals(org.thortracker.system.fm.FmControls.mostUsedChannel(session.song, HAT), r.state.listenChannel)
        // Tapping the slot already showing selects it for entry again and changes nothing else.
        session.select(session.selection.copy(instrument = 2))
        r.tap(CartSound.SLOT + HAT - 1)
        assertEquals(HAT, session.selection.instrument)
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
        val r = rig().show(true, Page.EXPERT, field = 10)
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
        // A touch the Advanced face takes uses up a held Edit, as the original shell does.
        r.pane.controller.press(Action.EDIT)
        r.tap(OpmCartSoundPainter.ROW + 2)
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
        assertEquals(before.opmInstrument(1)!!.name, keyboard.initial)
        assertEquals(OpmInstrumentView.NAME_MAX, keyboard.limit)
        assertEquals("Renamed by touch", r.sound()!!.name)
        assertEquals("Rename sound", session.undoLabel)
        session.undo()
        assertSame(before, session.song)
        // A frame drawn before the undo no longer shows the document: it takes the touch and asks nothing.
        keyboard.title = ""
        assertTrue(r.down(r.cx(CartSound.NAME), r.cy(CartSound.NAME)))
        r.painter.up(0, 0)
        assertEquals("", keyboard.title)
        r.draw()
        // An answer that arrives after the slot changed is dropped.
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
        r.tap(OpmCartSoundPainter.ROW + 1)
        assertEquals(1, r.state.instField)
        assertEquals("", keyboard.title)
        assertSame(before, session.song)
    }

    // ---- touch: the Sound controls -------------------------------------------------------------------------------

    /** The original Sound face of the same view, drawn so its own hit boxes can be touched. */
    private inner class Classic(val session: EditorSession) {
        val state = ViewState(kind = ViewKind.INSTRUMENT)
        val surface = Counting(1024, 768)
        val pane = PaneView(session, state, 2f, surface, { 0L }, {}).also { it.palette = Palette.SLATE; it.controllerFocused = true }
        val painter = OpmInstrumentView.painter(pane) as OpmSoundPainter
        fun draw() {
            pane.draw(1024, 768)
            painter.draw(surface, Rect(0f, 0f, 1024f, 768f - pane.ink.unit * 1.9f))
        }
    }

    /** Where to touch Sound control [i] of the Cartridge screen to set [value]: the chip, or the place along the slider. */
    private fun controlPoint(r: Rig, i: Int, value: Int): Pair<Int, Int> {
        val box = r.box(OpmCartSoundPainter.CONTROL + i)
        val x0 = box.left.toInt() + 10
        val width = box.width().toInt() - 14
        val max = OpmSoundMacros.maxima[i]
        val chips = max == 3
        val x = if (chips) x0 + value * (width / 4) + width / 8 else x0 + 2 + Math.round(value.toFloat() * (width - 5) / max)
        return x to box.top.toInt() + 32
    }

    @Test
    fun soundControlsMakeTheSameEditAsTheOriginalScreenAndUndoAsOneStep() {
        for (slot in listOf(LEAD, KICK, HAT, EMPTY)) for (i in 0 until OpmCartSoundPainter.CONTROLS) {
            val max = OpmSoundMacros.maxima[i]
            for (value in (0..max step maxOf(1, max / 8)).toSet() + max) {
                val a = EditorSession(OpmSystem.demo())
                val b = EditorSession(OpmSystem.demo())
                val cart = Rig(session = a).show(false, slot = slot)
                val classic = Classic(b).also { it.state.instrument = slot; it.draw() }
                val before = a.song
                // The Cartridge slider is a canvas pixel wide for each step it can tell apart: ask it which value it reads.
                val (x, y) = controlPoint(cart, i, value)
                assertTrue(cart.down(x, y)); cart.painter.up(x, y)
                val original = before.opmInstrument(slot) ?: defaultOpmInstrument(slot)
                val read = cart.sound()?.let { OpmSoundMacros.value(it, i) }
                val where = "slot $slot ${OpmSoundMacros.labels[i]} = $value"
                // A choice or a short range is hit exactly; a value an empty slot's sound already has makes no sound.
                if (max <= 7) {
                    val expected = OpmSoundMacros.set(original, i, value)
                    assertEquals(where, if (expected === original) before.opmInstrument(slot) else expected, cart.sound())
                }
                // What the Cartridge control reads under that point, whether or not it changed the sound.
                val box = cart.box(OpmCartSoundPainter.CONTROL + i)
                val width = box.width().toInt() - 14
                val target = if (max == 3) value else Math.round((x - (box.left.toInt() + 10) - 2).toFloat() / (width - 5) * max).coerceIn(0, max)
                if (read != null && cart.sound() !== before.opmInstrument(slot)) assertEquals(where, target, read)
                val rect = classic.painter.controlRect(i)
                assertTrue(classic.painter.down(classic.painter.valueX(i, target.toFloat() / max), rect.centerY()))
                classic.painter.up(0f, 0f)
                assertEquals(where, i + 2, cart.state.instField)
                assertEquals(where, classic.state.instField, cart.state.instField)
                assertEquals("$where makes the same sound", b.song.opmInstrument(slot), a.song.opmInstrument(slot))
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
        val box = r.box(OpmCartSoundPainter.CONTROL + 3) // Bite
        val y = box.top.toInt() + 32
        r.pane.controller.press(Action.AUDITION)
        val heard = auditions.size
        assertTrue(r.down(box.left.toInt() + 12, y))
        assertNotNull(r.panel.cancelTouch)
        r.painter.move(box.centerX().toInt(), y)
        r.painter.move(box.right.toInt() + 40, y) // past the end: the largest value
        r.painter.up(box.right.toInt() + 40, y)
        r.pane.controller.release(Action.AUDITION)
        assertEquals(7, r.sound()!!.feedback)
        assertTrue("each change is heard", auditions.size >= heard + 2)
        assertNull(r.panel.cancelTouch)
        assertEquals("Set Bite", session.undoLabel)
        session.undo()
        assertSame(before, session.song)
        assertFalse(session.canUndo)
        // Colour moves every modulator from where the drag began, not from where the last step left it.
        val colour = r.box(OpmCartSoundPainter.CONTROL)
        assertTrue(r.down(colour.left.toInt() + 12, y))
        for (x in colour.left.toInt() + 12..colour.right.toInt()) r.painter.move(x, y)
        r.painter.up(0, 0)
        assertEquals(OpmSoundMacros.set(before.opmInstrument(1)!!, 0, 127), r.sound())
        session.undo()
        assertSame(before, session.song)
    }

    @Test
    fun aControlThatDoesNotApplyOnlyTakesTheCursor() {
        session.editOpmInstrument(5, "additive") { it.copy(algorithm = 7) }
        val r = rig().show(false, slot = 5, field = 5)
        val before = session.song
        for (i in 0..1) {
            val (x, y) = controlPoint(r, i, OpmSoundMacros.maxima[i])
            r.tap(x, y)
            assertEquals(i + 2, r.state.instField)
            assertSame("an additive sound has no modulators to shape", before, session.song)
            assertNull(r.panel.cancelTouch)
        }
    }

    @Test
    fun shapingAnEmptySlotMakesItsSound() {
        assertNull(session.song.opmInstrument(EMPTY))
        val r = rig().show(false, slot = EMPTY)
        val (x, y) = controlPoint(r, 3, 4)
        r.tap(x, y)
        assertEquals(OpmSoundMacros.set(defaultOpmInstrument(EMPTY), 3, 4), r.sound())
        session.undo()
        assertNull(session.song.opmInstrument(EMPTY))
    }

    @Test
    fun aTouchNeverEditsWhileAHeldEditIsBlockedAndADragEndsWhenItsSoundGoesAway() {
        val r = rig().show(false)
        val before = session.song
        // Any touch on the Sound face uses up a held Edit and blocks it, so a drag is never also a controller edit.
        r.pane.controller.press(Action.EDIT)
        r.tap(CartSound.SLOT + 1)
        assertTrue(r.panel.editBlocked)
        r.pane.controller.press(Action.RIGHT); r.pane.controller.release(Action.RIGHT)
        assertSame(before, session.song)
        r.pane.controller.release(Action.EDIT)
        assertFalse(r.panel.editBlocked)

        // A drag pinned to slot 2 stops writing once the slot changes under it.
        val box = r.box(OpmCartSoundPainter.CONTROL + 3)
        assertTrue(r.down(box.left.toInt() + 12, box.top.toInt() + 32))
        val dragged = session.song
        r.state.instrument = 5
        r.panel.invalidate()
        r.painter.move(box.right.toInt() - 4, box.top.toInt() + 32)
        r.painter.up(0, 0)
        assertSame(dragged, session.song)

        // A frame that no longer shows the document takes the touch and changes nothing.
        r.draw()
        val shown = session.song
        session.editOpmInstrument(5, "elsewhere") { it.copy(feedback = (it.feedback + 1) % 8) }
        val elsewhere = session.song
        assertTrue(r.down(box.right.toInt() - 4, box.top.toInt() + 32))
        r.painter.up(0, 0)
        assertSame(elsewhere, session.song)
        assertTrue(shown !== elsewhere)
    }

    @Test
    fun listenButtonHoldsTheAuditionForAsLongAsItIsTouched() {
        for (advanced in listOf(false, true)) {
            val r = rig().show(advanced, slot = HAT)
            val heard = auditions.size
            assertTrue(r.down(r.cx(CartSound.LISTEN), r.cy(CartSound.LISTEN)))
            assertTrue(r.pane.controller.auditionHeld)
            assertEquals(heard + 1, auditions.size)
            assertEquals("a noise sound is heard on FM 8", OpmRules.NOISE_CHANNEL to HAT, auditions.last())
            val released = releases
            r.painter.up(0, 0)
            assertFalse(r.pane.controller.auditionHeld)
            assertEquals(released + 1, releases)
            // A Listen already held on the controller is left alone by the touch.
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
        for (page in Page.entries) {
            r.state.instField = r.field(Row.PAGE)
            r.draw()
            r.tap(OpmCartSoundPainter.PAGE + page.ordinal)
            assertEquals(page, OpmInstrumentView.page(r.state))
            assertEquals(page, r.painter.pageShown)
            assertEquals("the cursor stays on the page row", r.field(Row.PAGE), r.state.instField)
            for (f in 4 until r.rows().size) {
                r.tap(OpmCartSoundPainter.ROW + f)
                assertEquals("$page field $f", f, r.state.instField)
            }
            r.tap(OpmCartSoundPainter.ROW + 2)
            assertEquals(Row.LISTEN, OpmInstrumentView.row(r.state))
            r.tap(OpmCartSoundPainter.ROW + 1)
            assertEquals(Row.NAME, OpmInstrumentView.row(r.state))
        }
        // The Expert grid: a cell takes the cursor to its register and its operator; the register's label keeps the operator.
        r.tap(OpmCartSoundPainter.PAGE + Page.EXPERT.ordinal)
        for (g in 0 until 11) for (op in 0..3) {
            r.tap(OpmCartSoundPainter.CELL + g * 4 + op)
            assertEquals(OpmInstrumentView.GRID[g], OpmInstrumentView.row(r.state))
            assertEquals(op, OpmInstrumentView.operator(r.state))
        }
        r.tap(OpmCartSoundPainter.ROW + r.field(Row.OP_TL))
        assertEquals(Row.OP_TL, OpmInstrumentView.row(r.state))
        assertEquals("the label keeps the operator", 3, OpmInstrumentView.operator(r.state))
        assertSame(before, session.song)
        assertFalse(session.canUndo)
        // Showing a page keeps the cursor on a row both pages have, and puts it on the page row otherwise.
        r.state.instField = r.field(Row.LISTEN)
        r.draw()
        r.tap(OpmCartSoundPainter.PAGE + Page.DRUM.ordinal)
        assertEquals(Row.LISTEN, OpmInstrumentView.row(r.state))
        r.state.instField = r.field(Row.SWEEP_END)
        r.draw()
        r.tap(OpmCartSoundPainter.PAGE + Page.SOUND.ordinal)
        assertEquals(Row.PAGE, OpmInstrumentView.row(r.state))
    }

    // ---- what the screen shows -----------------------------------------------------------------------------------

    /** A pane drawn into pixels, for reading back what a state looks like. */
    private fun picture(palette: Palette, at: Long = 60_000L, prepare: (PaneView, EditorSession) -> Unit): RasterSurface {
        val surface = RasterSurface(1024, 768)
        var now = 0L
        val private = EditorSession(OpmSystem.demo())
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
    fun theDisplayIsDrawnInTheFourColoursOfItsHomeMachineByRole() {
        for ((advanced, page) in faces.take(3)) {
            val chain = picture(Palette.CARTRIDGE_BASIC) { pane, s ->
                pane.state.soundPanel("opm").advanced = advanced; pane.state.envelope = page.ordinal
                s.editOpmInstrument(1, "t") { it.copy(algorithm = 0) }
            }
            val additive = picture(Palette.CARTRIDGE_BASIC) { pane, s ->
                pane.state.soundPanel("opm").advanced = advanced; pane.state.envelope = page.ordinal
                s.editOpmInstrument(1, "t") { it.copy(algorithm = 7) }
            }
            val where = name(advanced, page)
            assertTrue("$where has the screen's black", count(chain, OpmCartScreen.BLACK) > 1000)
            assertTrue("$where: a chain's three modulators are cyan", count(chain, OpmCartScreen.CYAN) > 100)
            assertEquals("$where: an additive sound has no modulators, so no cyan", 0, count(additive, OpmCartScreen.CYAN))
            assertTrue("$where: and four carriers' worth of yellow", count(additive, OpmCartScreen.YELLOW) > count(chain, OpmCartScreen.YELLOW))
        }
    }

    @Test
    fun basicDrawsTheSamePixelsAsFullAtRest() {
        for ((advanced, page) in faces) for (slot in listOf(LEAD, HAT, EMPTY)) {
            val set = { pane: PaneView, _: EditorSession ->
                pane.state.soundPanel("opm").advanced = advanced; pane.state.envelope = page.ordinal
                pane.state.instrument = slot; pane.state.instField = if (advanced) 6 else 3
            }
            // 60 seconds in, on an even blink: every effect has ended.
            assertTrue("${name(advanced, page)} slot $slot", same(picture(Palette.CARTRIDGE, 60_000L, set), picture(Palette.CARTRIDGE_BASIC, 60_000L, set)))
        }
    }

    // ---- motion ------------------------------------------------------------------------------------------------

    @Test
    fun basicNeverAsksForAFrameAndFullSettles() {
        for ((advanced, page) in faces) {
            val basic = rig().show(advanced, page)
            basic.frames = 0
            basic.state.instrument = 3; basic.state.instField = if (advanced) 5 else 3; basic.draw()
            session.editOpmInstrument(3, "t") { it.copy(feedback = (it.feedback + 1) % 8, algorithm = (it.algorithm + 1) % 8) }; basic.draw()
            basic.pane.controller.press(Action.AUDITION); basic.draw(); basic.now += 100; basic.draw()
            basic.pane.controller.release(Action.AUDITION)
            assertEquals("Basic draws only when something changes (${name(advanced, page)})", 0, basic.frames)

            val full = rig(palette = Palette.CARTRIDGE).show(advanced, page)
            full.now = 10_000; full.draw()
            full.frames = 0
            full.draw()
            assertEquals("a settled Full screen is still", 0, full.frames)
            full.state.instrument = 2; full.draw() // slot bump, new description
            assertTrue(full.frames > 0)
            full.now += 1_000; full.frames = 0; full.draw()
            assertEquals("every effect is over within a second", 0, full.frames)
            session.editOpmInstrument(2, "t") { it.copy(feedback = (it.feedback + 1) % 8, algorithm = (it.algorithm + 1) % 8) }; full.draw() // flash, hop
            assertTrue(full.frames > 0)
            full.now += 1_000; full.frames = 0; full.draw()
            assertEquals(0, full.frames)
            // While a held sound's envelopes are still moving the display follows them; once they hold, it rests.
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
    fun aSoundPlayingLightsItsOperatorsInFullAndLeavesBasicAsItWas() {
        val listen = { pane: PaneView, _: EditorSession -> pane.state.instField = 3; pane.controller.press(Action.AUDITION); Unit }
        val still = { pane: PaneView, _: EditorSession -> pane.state.instField = 3 }
        val lit = OpmCartScreen.PALETTE.lit(1, true, FmCart.GLOW)
        val playing = picture(Palette.CARTRIDGE, 60L, listen)
        assertTrue("carriers light up", count(playing, lit) > 0)
        assertEquals(0, count(picture(Palette.CARTRIDGE, 60_000L, still), lit))
        // Basic shows the Listen button lit and nothing else moving.
        val basic = picture(Palette.CARTRIDGE_BASIC, 60L, listen)
        assertEquals(0, count(basic, lit))
        assertFalse(same(basic, picture(Palette.CARTRIDGE_BASIC, 60L, still)))
    }

    // ---- cost --------------------------------------------------------------------------------------------------

    @Test
    fun aSettledFrameAllocatesNothing() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        for ((advanced, page) in faces) for (slot in listOf(LEAD, HAT, EMPTY)) {
            val r = rig(palette = Palette.CARTRIDGE).show(advanced, page, field = if (page == Page.EXPERT) 10 else 5, slot = slot)
            r.now = 60_000
            r.draw()
            repeat(300) { r.painter.draw(r.px, r.bottom) }
            val perFrame = leastPerFrame(bean, thread) { r.painter.draw(r.px, r.bottom) }
            println("opm-cart-alloc ${name(advanced, page)} slot $slot: $perFrame bytes a frame, ${r.surface.rects / 903} rectangles")
            assertTrue("${name(advanced, page)} slot $slot allocates $perFrame bytes a frame", perFrame <= AllocationBudget.bytes)
        }
        // The same while a sound plays and the display follows it.
        val r = rig(palette = Palette.CARTRIDGE).show(false, slot = 3)
        r.pane.controller.press(Action.AUDITION)
        r.draw()
        // The clock is read once a frame, by the pane (Motion.beginFrame), not by the painter. (It is a MotionClock, which
        // boxes nothing: the CartShell and pane tests measure that.)
        r.now += 150
        r.pane.motion.beginFrame()
        repeat(300) { r.painter.draw(r.px, r.bottom) }
        val perFrame = leastPerFrame(bean, thread) { r.painter.draw(r.px, r.bottom) }
        r.pane.controller.release(Action.AUDITION)
        println("opm-cart-alloc Sound playing: $perFrame bytes a frame")
        assertTrue("a playing sound allocates $perFrame bytes a frame", perFrame <= AllocationBudget.bytes)
    }

    /**
     * Bytes a frame allocates, as the least of three runs of 200 frames: what the virtual machine allocates on this
     * thread once in a while for itself is not the painter's, and does not repeat.
     */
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
                val pane = PaneView(EditorSession(OpmSystem.demo()), ViewState(kind = ViewKind.INSTRUMENT, instField = 5), 1f, surface, { now }, {})
                pane.state.soundPanel("opm").advanced = advanced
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
