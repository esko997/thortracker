package org.thortracker.system.sms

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
import org.thortracker.system.nes.NesEnvelope
import org.thortracker.system.nes.NesEnvelopeKind
import org.thortracker.system.nes.NesEnvelopes
import org.thortracker.system.panel.PanelWidgets
import org.thortracker.system.sms.SmsInstrumentView.Page
import org.thortracker.system.sms.SmsInstrumentView.Row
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
 * The Master System instrument view in the Cartridge look: its layout on every device's canvas for every kind of
 * sound and every page, its touch targets, that a touch makes the same edit as the same touch on the original
 * painters, that what is shared or read-only is marked, its motion and its cost.
 */
class SmsCartSoundTest {
    private val session = EditorSession(SmsSystem.FM_DRUMS.demo())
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
        val session: EditorSession = this@SmsCartSoundTest.session,
    ) {
        val state = ViewState(kind = ViewKind.INSTRUMENT, zoom = zoom)
        val surface = Counting(width, height)
        var now = 0L
        var frames = 0
        val pane = PaneView(session, state, 2f, surface, { now }, { frames++ }).also { it.palette = palette; it.controllerFocused = true }
        val painter = SmsInstrumentView.cartPainter(pane) as SmsCartSoundPainter
        val px get() = pane.px
        val bottom get() = px.h - Cart.FOOTER
        val panel get() = state.soundPanel("sms")

        fun draw() {
            pane.motion.beginFrame()
            px.begin(width, height, state.zoom, full = !pane.palette.basic, nowMs = now)
            surface.scale = px.k
            surface.originX = px.px(0)
            surface.originY = px.py(0)
            pane.controller.normalise()
            painter.draw(px, bottom)
        }

        /** Shows [slot] on the Sound face ([page] null) or on Advanced page [page], the cursor on [field]. */
        fun show(page: Int?, slot: Int = state.instrument, field: Int = if (page != null) 5 else 2, listen: Int = -1): Rig {
            panel.advanced = page != null
            state.instrument = slot
            if (listen >= 0) state.listenChannel = listen
            state.envelope = page ?: 0
            state.instField = field
            draw()
            return this
        }

        fun has(id: Int) = painter.targets.width(id) > 0
        fun box(id: Int): Rect {
            assertTrue("target 0x${id.toString(16)} is drawn", has(id))
            val t = painter.targets
            return Rect(t.left(id).toFloat(), t.top(id).toFloat(), (t.left(id) + t.width(id)).toFloat(), (t.top(id) + t.height(id)).toFloat())
        }
        fun cx(id: Int) = painter.targets.left(id) + painter.targets.width(id) / 2
        fun cy(id: Int) = painter.targets.top(id) + painter.targets.height(id) / 2
        fun down(x: Int, y: Int) = painter.down(x, y)
        fun tap(x: Int, y: Int) { assertTrue("touch at $x,$y is taken", painter.down(x, y)); painter.up(x, y); draw() }
        fun tap(id: Int) { assertTrue("target 0x${id.toString(16)} is drawn", has(id)); tap(cx(id), cy(id)) }
        fun sound(): SmsInstrument? = SmsInstrumentView.sound(session.song, state)
        fun rows() = SmsInstrumentView.rows(session.song, state)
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

    private companion object {
        const val LEAD = 1
        const val ARP = 5
        const val SNARE = 7
        const val BUZZ = 12
        const val PIANO = 15
        const val CUSTOM = 28
        const val BELL = 30
        const val KIT_NOTES = 33
        const val KIT_FIXED = 34
        const val EMPTY = 64
        const val FM_1 = SmsLayout.FIRST_FM
        const val KICK_CHANNEL = SmsLayout.FIRST_FM + 6

        /** Every slot kind with the pages it has: (slot, Listen channel, page count). */
        val SOUNDS = listOf(Triple(LEAD, 0, 4), Triple(BUZZ, 3, 4), Triple(PIANO, FM_1, 3), Triple(CUSTOM, FM_1, 3), Triple(KIT_FIXED, KICK_CHANNEL, 1),
            Triple(KIT_NOTES, KICK_CHANNEL, 1), Triple(EMPTY, 0, 4), Triple(EMPTY, FM_1, 3), Triple(EMPTY, KICK_CHANNEL, 1))
    }

    private fun overlap(a: Rect, b: Rect) = a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    /** Every touch target the painter can add, by id, so a test can find whichever were drawn. */
    private val ids: List<Int> = buildList {
        addAll(listOf(CartSound.TAB, CartSound.TAB + 1, CartSound.NAME, CartSound.PREVIOUS, CartSound.NEXT, CartSound.LISTEN))
        for (i in 0 until 64) add(CartSound.SLOT + i)
        for (i in 0 until SmsCartSoundPainter.MOST_CONTROLS) add(SmsCartSoundPainter.CONTROL + i)
        for (i in 0 until 4) add(SmsCartSoundPainter.PAGE + i)
        for (i in 0 until SmsLayout.FM_DRUMS.channelCount) add(SmsCartSoundPainter.CHANNEL + i)
        add(SmsCartSoundPainter.LISTEN_ON)
        for (i in 0 until 16) add(SmsCartSoundPainter.VOICE + i)
        for (r in Row.entries) add(SmsCartSoundPainter.ROW + r.ordinal)
        for (i in 0 until SmsInstrumentView.GRID.size * 2) add(SmsCartSoundPainter.CELL + i)
        add(SmsCartSoundPainter.PLOT)
    }

    // ---- layout ------------------------------------------------------------------------------------------------

    @Test
    fun everyTargetHasItsOwnPlaceInsideTheCanvasOnEveryDevice() {
        for ((w, h, zoom) in displays) for ((slot, listen, pages) in SOUNDS) for (page in listOf<Int?>(null) + (0 until pages)) {
            val r = Rig(w, h, zoom).show(page, slot, listen = listen)
            val where = "${r.px.w}x${r.px.h} slot $slot listen $listen ${page ?: "Sound"}"
            assertEquals("$where draws only rectangles", 0, r.surface.other)
            assertEquals("$where stays inside the pane", 0, r.surface.outside)
            assertEquals("$where draws whole canvas pixels", 0, r.surface.ragged)
            assertTrue("$where draws", r.surface.rects > 200)
            assertEquals(page != null, r.painter.advancedShown)
            val drawn = ids.filter { r.has(it) }
            for (id in drawn) {
                val b = r.box(id)
                assertTrue("$where target 0x${id.toString(16)} inside the canvas: $b", b.left >= 0 && b.top >= 0 && b.right <= r.px.w && b.bottom <= r.bottom)
                assertTrue("$where target 0x${id.toString(16)} is big enough to touch: $b", b.width() >= 7 && b.height() >= 9)
            }
            for (i in drawn.indices) for (j in i + 1 until drawn.size) {
                assertFalse("$where targets 0x${drawn[i].toString(16)} and 0x${drawn[j].toString(16)} overlap", overlap(r.box(drawn[i]), r.box(drawn[j])))
            }
            val controls = SmsSoundMacros.controls(SmsInstrumentView.kind(r.session.song, r.state)).size
            if (page == null) {
                for (i in 0 until controls) assertTrue("$where control $i", r.has(SmsCartSoundPainter.CONTROL + i))
                assertFalse(r.has(SmsCartSoundPainter.PAGE))
            } else {
                for (i in 0 until pages) assertTrue("$where tab $i", r.has(SmsCartSoundPainter.PAGE + i))
                for (row in r.rows()) {
                    if (row == Row.SLOT || row == Row.PAGE) continue
                    if (row == Row.STEPS) { assertEquals("$where steps", r.painter.steps.cell > 0, r.has(SmsCartSoundPainter.PLOT)); continue }
                    assertTrue("$where row $row", r.has(SmsCartSoundPainter.ROW + row.ordinal))
                }
                assertFalse(r.has(SmsCartSoundPainter.CONTROL))
            }
            assertTrue("$where Listen plate", r.has(SmsCartSoundPainter.LISTEN_ON))
        }
    }

    @Test
    fun theStepsHaveRoomOnEveryEnvelopePageOnEveryDevice() {
        for ((w, h, zoom) in displays) for ((slot, listen, pages) in SOUNDS) for (page in 0 until pages) {
            val r = Rig(w, h, zoom).show(page, slot, listen = listen)
            val e = SmsInstrumentView.envelopeKind(r.session.song, r.state) ?: continue
            val where = "${r.px.w}x${r.px.h} slot $slot $e"
            assertTrue("$where shows its steps", r.painter.steps.cell > 0)
            assertTrue("$where steps are tall enough to draw on", r.box(SmsCartSoundPainter.PLOT).height() >= 40)
        }
    }

    @Test
    fun controlsStandInTheOrderTheDPadWalksThem() {
        for ((w, h, zoom) in displays) for ((slot, listen, pages) in SOUNDS.take(6)) {
            val r = Rig(w, h, zoom).show(null, slot, listen = listen)
            // Sound: Left and Right walk the mode, the name and the controls, which stand left to right in one row.
            val n = SmsSoundMacros.controls(SmsInstrumentView.kind(r.session.song, r.state)).size
            val controls = (0 until n).map { r.box(SmsCartSoundPainter.CONTROL + it) }
            for (i in 1 until n) {
                assertTrue(controls[i].left >= controls[i - 1].right)
                assertEquals(controls[0].top, controls[i].top)
            }
            // Advanced: name, Listen, type and the page down the left column, the page's settings down the right one.
            for (page in 0 until pages) {
                r.show(page, slot)
                val head = listOf(r.box(CartSound.TAB + 1), r.box(CartSound.SLOT), r.box(SmsCartSoundPainter.ROW + Row.NAME.ordinal),
                    r.box(SmsCartSoundPainter.ROW + Row.LISTEN.ordinal), r.box(SmsCartSoundPainter.ROW + Row.TYPE.ordinal), r.box(SmsCartSoundPainter.PAGE))
                for (i in 1 until head.size) assertTrue("$page head row $i is under the one before", head[i].top >= head[i - 1].bottom - 1)
                val settings = r.rows().drop(5).filter { it != Row.STEPS }.map { r.box(SmsCartSoundPainter.ROW + it.ordinal) }
                for (i in 1 until settings.size) assertTrue("$page setting $i is under the one before", settings[i].top >= settings[i - 1].bottom)
                assertTrue("the settings are the column to the right", settings[0].left >= head[3].right)
                if (SmsInstrumentView.page(r.session.song, r.state) == Page.VOICE) for (g in SmsInstrumentView.GRID.indices) {
                    val label = r.box(SmsCartSoundPainter.ROW + SmsInstrumentView.GRID[g].ordinal)
                    val mod = r.box(SmsCartSoundPainter.CELL + g * 2)
                    val car = r.box(SmsCartSoundPainter.CELL + g * 2 + 1)
                    assertEquals("a register's cells share its row", label.top, mod.top)
                    assertEquals("modulator then carrier", mod.right, car.left)
                }
            }
        }
    }

    @Test
    fun extraRoomGoesToTheDisplay() {
        val small = rig(1024, 768).show(null, LEAD, listen = 0)
        val large = rig(1280, 800, PaneZoom.SMALL).show(null, LEAD, listen = 0)
        // The control row keeps its height; the display takes the rest.
        assertEquals(small.box(SmsCartSoundPainter.CONTROL).height(), large.box(SmsCartSoundPainter.CONTROL).height())
        assertTrue(large.box(SmsCartSoundPainter.CONTROL).top - small.box(SmsCartSoundPainter.CONTROL).top > 100)
        assertTrue("the lanes grow", large.box(SmsCartSoundPainter.CHANNEL).height() > small.box(SmsCartSoundPainter.CHANNEL).height())
        // Advanced envelopes: the steps take the width and height.
        small.show(0, LEAD); large.show(0, LEAD)
        assertTrue(large.box(SmsCartSoundPainter.PLOT).width() - small.box(SmsCartSoundPainter.PLOT).width() > 150)
        assertTrue(large.box(SmsCartSoundPainter.PLOT).height() - small.box(SmsCartSoundPainter.PLOT).height() > 60)
    }

    @Test
    fun aPaneSmallerThanAnyDeviceStillDrawsInsideItself() {
        for ((w, h) in listOf(640 to 480, 400 to 300)) for ((slot, listen, pages) in SOUNDS) for (page in listOf<Int?>(null) + (0 until pages)) {
            val r = Rig(w, h).show(page, slot, listen = listen)
            assertEquals("${w}x$h slot $slot ${page ?: "Sound"}", 0, r.surface.outside)
            assertEquals(0, r.surface.other)
        }
        // Smaller than the smallest canvas the look lays out, it has no room, but it does not fail.
        for ((slot, listen, pages) in SOUNDS) for (page in listOf<Int?>(null) + (0 until pages)) Rig(200, 150).show(page, slot, listen = listen)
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
        for (text in SmsCartWords.ALL_CONTROLS + SmsCartWords.ALL_ROWS) check(text)
        for (row in Row.entries) for (custom in listOf(false, true)) if (row in SmsInstrumentView.GRID || row == Row.LEVEL || row == Row.FEEDBACK) check(SmsCartWords.register(row, custom))
        check(SmsCartWords.emptySlot("A"))
        check(SmsCartWords.slot("A"))
    }

    @Test
    fun everyValueTheScreenWritesHasItsGlyphs() {
        val texts = ArrayList<String>()
        for (p in OpllPatch.PATCH_NAMES) texts += p
        texts += SmsCartWords.PATCH_SHORT
        for (preset in SmsPresets.ALL) texts += preset.name
        for (c in SmsSoundControl.entries) { texts += c.label; for (v in 0..c.maximum) texts += SmsSoundMacros.label(c, v) }
        for (n in 0..95) texts += SmsSystem.FM_DRUMS.noteName(n)
        for (ms in listOf(0f, 3.4f, 12f, 524f, 1600f, 67100f, Float.POSITIVE_INFINITY)) texts += FmInstrumentPainter.timeText(ms)
        for (ch in SmsLayout.FM_DRUMS.channelNames) texts += ch
        for (v in -64..63) texts += SmsRules.signed(v)
        texts += SmsRules.NOISE_RATES
        texts += SmsCartWords.NOISE_MODE.toList() + SmsCartWords.NOISE_LONG + SmsCartWords.LENT + SmsCartWords.USES_SQUARE_3 +
            SmsCartWords.EXTRA_TAKEN_BY_NOISE + SmsCartWords.EXTRA_TAKEN_BY_PITCH + SmsCartWords.ROW + SmsCartWords.CONTROL + SmsCartWords.DRUM
        for (text in texts) for (ch in text.uppercase()) assertTrue("no glyph for '$ch' in \"$text\"", CartFont.has(ch))
    }

    // ---- touch: the faces, the slots, the name ---------------------------------------------------------------------

    @Test
    fun pageTabsSwitchFacesWithoutTouchingTheSound() {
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
    }

    @Test
    fun soundSlotsSelectAndPublishLikeTheOriginalShell() {
        val r = rig().show(null, LEAD, field = 3)
        r.tap(CartSound.SLOT + 2)
        assertEquals(3, r.state.instrument)
        assertEquals(3, session.selection.instrument)
        assertEquals(ViewKind.KEYBOARD, session.selection.context)
        assertEquals("Sound keeps its focused control", 3, r.state.instField)
        r.tap(CartSound.NEXT)
        assertEquals(4, r.state.instrument)
        repeat(5) { r.tap(CartSound.PREVIOUS) }
        assertEquals("the first slot is the end", 1, r.state.instrument)
        assertFalse(session.canUndo)
    }

    @Test
    fun theStripShowsARunOfTheSixtyFourSlotsThatFollowsTheSelection() {
        val r = rig().show(null, 40)
        val first = r.painter.slotScroll + 1
        assertTrue("slot 40 is on the strip", 40 in first until first + r.painter.slotCount)
        r.tap(CartSound.SLOT)
        assertEquals(first, r.state.instrument)
        r.show(null, 64)
        r.tap(CartSound.NEXT)
        assertEquals(64, r.state.instrument)
        assertTrue(r.has(CartSound.SLOT + r.painter.slotCount - 1))
        r.tap(CartSound.SLOT + r.painter.slotCount - 1)
        assertEquals(64, r.state.instrument)
        val wide = rig(1280, 800, PaneZoom.SMALL)
        assertTrue("a wider canvas shows more slots", wide.painter.slotCount > r.painter.slotCount)
    }

    @Test
    fun advancedSlotsFocusTheSlotFieldAndPublish() {
        val r = rig().show(0, LEAD, field = 7)
        r.state.listenChannel = 1
        r.draw()
        r.tap(CartSound.SLOT + 2)
        assertEquals(3, r.state.instrument)
        assertEquals(0, r.state.instField)
        assertEquals(3, session.selection.instrument)
        r.tap(CartSound.NEXT)
        assertEquals(4, r.state.instrument)
        r.tap(CartSound.PREVIOUS)
        assertEquals(3, r.state.instrument)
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
        val r = rig().show(null, LEAD)
        val before = session.song
        r.tap(CartSound.NAME)
        assertEquals(1, r.state.instField)
        assertEquals("Sound name", keyboard.title)
        assertEquals(before.smsInstrument(LEAD)!!.name, keyboard.initial)
        assertEquals(SmsInstrumentView.NAME_MAX, keyboard.limit)
        assertEquals("Renamed by touch", r.sound()!!.name)
        assertEquals("Rename sound", session.undoLabel)
        session.undo()
        assertSame(before, session.song)
        // An answer that arrives after the slot changed is dropped.
        keyboard.answer = null
        r.draw()
        r.tap(CartSound.NAME)
        r.state.instrument = 5
        keyboard.pending!!("Too late")
        assertSame(before, session.song)

        // Advanced: the header's name and the name row both move the cursor to the name; nothing is asked.
        keyboard.title = ""
        r.show(0, LEAD, field = 6)
        r.tap(CartSound.NAME)
        assertEquals(1, r.state.instField)
        r.state.instField = 6
        r.draw()
        r.tap(SmsCartSoundPainter.ROW + Row.NAME.ordinal)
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
        val painter = SmsInstrumentView.painter(pane) as SmsSoundPainter
        fun draw() {
            pane.draw(1024, 768)
            pane.controller.normalise()
            painter.draw(surface, Rect(0f, 0f, 1024f, 768f - pane.ink.unit * 1.9f))
        }
    }

    /** Where to touch Sound control [i] of the Cartridge screen to set [value]: the chip, or the place along the slider. */
    private fun controlPoint(r: Rig, i: Int, c: SmsSoundControl, value: Int): Pair<Int, Int> {
        val box = r.box(SmsCartSoundPainter.CONTROL + i)
        val x0 = box.left.toInt() + 10
        val width = box.width().toInt() - 14
        val chips = SmsCartSoundPainter.chips(c)
        val x = if (chips > 0) x0 + value * (width / chips) + (width / chips) / 2 else x0 + 2 + Math.round(value.toFloat() * (width - 5) / c.maximum)
        return x to box.top.toInt() + 30
    }

    @Test
    fun soundControlsMakeTheSameEditAsTheOriginalScreenAndUndoAsOneStep() {
        for ((slot, listen) in listOf(LEAD to 0, BUZZ to 3, SNARE to 3, PIANO to FM_1, CUSTOM to FM_1, KIT_FIXED to KICK_CHANNEL, KIT_NOTES to KICK_CHANNEL, EMPTY to 0, EMPTY to FM_1)) {
            val probe = Rig(session = EditorSession(SmsSystem.FM_DRUMS.demo())).show(null, slot, listen = listen)
            val controls = SmsSoundMacros.controls(SmsInstrumentView.kind(probe.session.song, probe.state))
            for ((i, c) in controls.withIndex()) for (value in (0..c.maximum step maxOf(1, c.maximum / 6)).toSet() + c.maximum) {
                val a = EditorSession(SmsSystem.FM_DRUMS.demo())
                val b = EditorSession(SmsSystem.FM_DRUMS.demo())
                val cart = Rig(session = a).show(null, slot, field = i + 2, listen = listen)
                val before = a.song
                val (x, y) = controlPoint(cart, i, c, value)
                assertTrue(cart.down(x, y)); cart.painter.up(x, y)
                val where = "slot $slot ${c.label} = $value"
                assertEquals(where, i + 2, cart.state.instField)
                val original = before.smsInstrument(slot) ?: defaultSmsInstrument(slot, SmsInstrumentView.kind(before, cart.state))
                if (SmsCartSoundPainter.chips(c) > 0 || c.maximum <= 15) {
                    val expected = SmsSoundMacros.apply(c, original, value)
                    assertEquals(where, if (expected === original) before.smsInstrument(slot) else expected, cart.sound())
                }
                // The original screen, touched at the place on its rail for what the Cartridge control set.
                val set = cart.sound()?.let { SmsSoundMacros.value(c, it) } ?: SmsSoundMacros.value(c, original) ?: 0
                val classic = Classic(b).also { it.state.instrument = slot; it.state.listenChannel = listen; it.state.instField = i + 2; it.draw() }
                val rect = classic.painter.controlRect(i)
                assertNotNull(where, rect)
                val pad = classic.pane.ink.dp(10f)
                val left = rect!!.left + pad
                val right = rect.right - pad
                var cx = left + (right - left) * set / c.maximum
                // Nudge onto the exact value the rail reads there.
                if (PanelWidgets.railValue(cx, left, right, 0, c.maximum) != set) cx += 0.5f
                assertTrue(classic.painter.down(cx, rect.bottom - classic.pane.ink.dp(14f)))
                classic.painter.up(0f, 0f)
                assertEquals(where, classic.state.instField, cart.state.instField)
                assertEquals("$where makes the same sound", b.song.smsInstrument(slot), a.song.smsInstrument(slot))
                assertEquals("$where under the same undo label", b.undoLabel, a.undoLabel)
                assertEquals(where, b.canUndo, a.canUndo)
                if (a.canUndo) { a.undo(); assertSame(where, before, a.song) }
            }
        }
    }

    @Test
    fun draggingAcrossASoundControlIsOneUndoStepAndIsHeardWhileListenIsHeld() {
        val r = rig().show(null, CUSTOM, listen = FM_1)
        val before = session.song
        val box = r.box(SmsCartSoundPainter.CONTROL + 1) // Brightness
        val y = box.top.toInt() + 30
        r.pane.controller.press(Action.AUDITION)
        val heard = auditions.size
        assertTrue(r.down(box.left.toInt() + 12, y))
        assertNotNull(r.panel.cancelTouch)
        r.painter.move(box.centerX().toInt(), y)
        r.painter.move(box.right.toInt() + 40, y) // past the end: the largest value
        r.painter.up(box.right.toInt() + 40, y)
        r.pane.controller.release(Action.AUDITION)
        assertEquals(0, (r.sound() as SmsFmInstrument).custom.level)
        assertTrue("each change is heard", auditions.size >= heard + 2)
        assertNull(r.panel.cancelTouch)
        assertEquals("Set Brightness", session.undoLabel)
        session.undo()
        assertSame(before, session.song)
        assertFalse(session.canUndo)
    }

    @Test
    fun theVoiceBankChoosesAVoiceAndTheRomIsReadOnly() {
        val r = rig().show(null, PIANO, listen = FM_1)
        val before = session.song
        // The fifteen built-in voices and the custom cell are on the display; touching one sets Voice.
        for (i in 0..15) assertTrue("bank cell $i", r.has(SmsCartSoundPainter.VOICE + i))
        r.tap(SmsCartSoundPainter.VOICE + 7)
        assertEquals(7, (r.sound() as SmsFmInstrument).patch)
        assertEquals("Set Voice", session.undoLabel)
        assertEquals("the touch focuses Voice", 2, r.state.instField)
        r.tap(SmsCartSoundPainter.VOICE)
        assertTrue((r.sound() as SmsFmInstrument).isCustom)
        // Recalling the custom voice keeps the stored custom patch, as the original Voice control does.
        assertEquals(before.smsInstrument(PIANO)!!.let { (it as SmsFmInstrument).custom }, (r.sound() as SmsFmInstrument).custom)
        while (session.canUndo) session.undo()
        assertSame(before, session.song)
        // On a built-in voice the shaping controls only take the cursor.
        r.show(null, PIANO, listen = FM_1)
        for (i in 1..4) {
            val c = SmsSoundMacros.FM[i]
            val (x, y) = controlPoint(r, i, c, c.maximum)
            r.tap(x, y)
            assertEquals(i + 2, r.state.instField)
            assertSame("a ROM voice cannot be shaped", before, session.song)
            assertNull(r.panel.cancelTouch)
        }
    }

    @Test
    fun aDisplayChannelListensThereWhenItPlaysThisKindOfSound() {
        val r = rig().show(null, LEAD, listen = 0)
        val before = session.song
        r.tap(SmsCartSoundPainter.CHANNEL + 2)
        assertEquals(2, r.state.listenChannel)
        r.tap(SmsCartSoundPainter.CHANNEL + 0)
        assertEquals(0, r.state.listenChannel)
        // The Listen plate steps to the next channel that plays the sound's kind, as the original Listen corner.
        val classic = Classic(EditorSession(SmsSystem.FM_DRUMS.demo())).also { it.state.instrument = LEAD; it.state.listenChannel = 0; it.draw() }
        classic.painter.down(classic.painter.listenRect().centerX(), classic.painter.listenRect().centerY())
        r.tap(SmsCartSoundPainter.LISTEN_ON)
        assertEquals(classic.state.listenChannel, r.state.listenChannel)
        // FM channels on an FM voice.
        r.show(null, PIANO, listen = FM_1)
        r.tap(SmsCartSoundPainter.CHANNEL + FM_1 + 3)
        assertEquals(FM_1 + 3, r.state.listenChannel)
        // Drums on a kit.
        r.show(null, KIT_FIXED, listen = KICK_CHANNEL)
        r.tap(SmsCartSoundPainter.CHANNEL + KICK_CHANNEL + 2)
        assertEquals(KICK_CHANNEL + 2, r.state.listenChannel)
        assertSame(before, session.song)
    }

    @Test
    fun shapingAnEmptySlotMakesItsSound() {
        assertNull(session.song.smsInstrument(EMPTY))
        val r = rig().show(null, EMPTY, listen = 0)
        val (x, y) = controlPoint(r, 1, SmsSoundControl.CHORD, 2)
        r.tap(x, y)
        assertEquals(SmsSoundMacros.apply(SmsSoundControl.CHORD, defaultSmsInstrument(EMPTY, SmsInstrumentKind.PSG), 2), r.sound())
        session.undo()
        assertNull(session.song.smsInstrument(EMPTY))
    }

    @Test
    fun aTouchNeverEditsWhileAHeldEditIsBlockedAndADragEndsWhenItsSoundGoesAway() {
        val r = rig().show(null, CUSTOM, listen = FM_1)
        val before = session.song
        r.pane.controller.press(Action.EDIT)
        r.tap(CartSound.SLOT + 1)
        assertTrue(r.panel.editBlocked)
        r.pane.controller.press(Action.RIGHT); r.pane.controller.release(Action.RIGHT)
        assertSame(before, session.song)
        r.pane.controller.release(Action.EDIT)
        assertFalse(r.panel.editBlocked)

        r.show(null, CUSTOM)
        val box = r.box(SmsCartSoundPainter.CONTROL + 3)
        assertTrue(r.down(box.left.toInt() + 12, box.top.toInt() + 30))
        val dragged = session.song
        r.state.instrument = 5
        r.panel.invalidate()
        r.painter.move(box.right.toInt() - 4, box.top.toInt() + 30)
        r.painter.up(0, 0)
        assertSame(dragged, session.song)
    }

    @Test
    fun listenButtonHoldsTheAuditionForAsLongAsItIsTouched() {
        for (page in listOf<Int?>(null, 0)) {
            val r = rig().show(page, SNARE, listen = 0)
            val heard = auditions.size
            assertTrue(r.down(r.cx(CartSound.LISTEN), r.cy(CartSound.LISTEN)))
            assertTrue(r.pane.controller.auditionHeld)
            assertEquals(heard + 1, auditions.size)
            assertEquals("a noise sound is heard on Noise", SmsLayout.NOISE to SNARE, auditions.last())
            val released = releases
            r.painter.up(0, 0)
            assertFalse(r.pane.controller.auditionHeld)
            assertEquals(released + 1, releases)
        }
    }

    // ---- touch: the Advanced pages -------------------------------------------------------------------------------

    @Test
    fun advancedTouchesMoveTheCursorAsOnTheOriginalPageAndNeverEdit() {
        for ((slot, listen, pages) in SOUNDS.take(6)) {
            val r = rig().show(0, slot, listen = listen)
            val before = session.song
            for (page in 0 until pages) {
                r.state.instField = r.field(Row.PAGE)
                r.draw()
                r.tap(SmsCartSoundPainter.PAGE + page)
                assertEquals(page, r.state.envelope)
                assertEquals("the cursor stays on the page row", r.field(Row.PAGE), r.state.instField)
                for (row in r.rows()) {
                    if (row == Row.SLOT || row == Row.PAGE || row == Row.STEPS) continue
                    r.tap(SmsCartSoundPainter.ROW + row.ordinal)
                    assertEquals("slot $slot page $page $row", row, SmsInstrumentView.row(session.song, r.state))
                }
            }
            assertSame(before, session.song)
        }
        // The voice grid: a cell takes the cursor to its register and its operator.
        val r = rig().show(0, CUSTOM, listen = FM_1)
        for (g in SmsInstrumentView.GRID.indices) for (op in 0..1) {
            r.tap(SmsCartSoundPainter.CELL + g * 2 + op)
            assertEquals(SmsInstrumentView.GRID[g], SmsInstrumentView.row(session.song, r.state))
            assertEquals(op, SmsInstrumentView.operator(r.state))
        }
        assertFalse(session.canUndo)
    }

    @Test
    fun theStepsAreDrawnWithAFingerAsOneUndoStepLikeTheOriginalPlot() {
        for (page in listOf(0, 2)) {
            val r = rig().show(page, LEAD, field = 6, listen = 0)
            val kind = SmsInstrumentView.envelopeKind(session.song, r.state)!!
            val before = session.song
            val env = before.smsInstrument(LEAD)!!.envelope(kind)!!
            val plot = r.painter.steps
            assertEquals(SmsCartSoundPainter.PLOT, r.painter.targets.at(plot.columnOf(0) + 1, plot.rowOf(plot.hi)))
            val top = plot.hi.coerceAtMost(kind.range.last)
            val low = plot.lo.coerceAtLeast(kind.range.first)
            assertTrue(r.down(plot.columnOf(2) + 1, plot.rowOf(top)))
            assertEquals(r.field(Row.STEPS), r.state.instField)
            assertEquals(2, r.state.envStep)
            r.painter.move(plot.columnOf(3) + 1, plot.rowOf(low))
            r.painter.up(0, 0)
            val drawn = r.sound()!!.envelope(kind)!!
            assertEquals(NesEnvelopes.withValue(kind, NesEnvelopes.withValue(kind, env, 2, top), 3, low), drawn)
            assertEquals("Draw envelope", session.undoLabel)
            session.undo()
            assertSame(before, session.song)
        }
        // An empty slot's steps only show; nothing is drawn.
        val r = rig().show(0, EMPTY, field = 6, listen = 0)
        val before = session.song
        val plot = r.painter.steps
        r.down(plot.columnOf(1) + 1, plot.rowOf(plot.hi)); r.painter.up(0, 0)
        assertSame(before, session.song)
    }

    // ---- what the screen shows -----------------------------------------------------------------------------------

    /** A pane drawn into pixels, for reading back what a state looks like. */
    private fun picture(palette: Palette, at: Long = 60_000L, system: SmsSystem = SmsSystem.FM_DRUMS, prepare: (PaneView, EditorSession) -> Unit): RasterSurface {
        val surface = RasterSurface(1024, 768)
        var now = 0L
        val private = EditorSession(system.demo())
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

    private fun showing(slot: Int, listen: Int, page: Int? = null, field: Int = if (page == null) 2 else 5) = { pane: PaneView, _: EditorSession ->
        pane.state.soundPanel("sms").advanced = page != null
        pane.state.envelope = page ?: 0
        pane.state.instrument = slot
        pane.state.listenChannel = listen
        pane.state.instField = field
    }

    @Test
    fun theDisplayIsDrawnInTheMasterSystemsOwnColours() {
        // Every colour on the sheet is one of the machine's 64: two bits each of red, green and blue.
        for (c in listOf(SmsCartPaper.WHITE, SmsCartPaper.GRID, SmsCartPaper.INK, SmsCartPaper.BLUE, SmsCartPaper.RED, SmsCartPaper.AMBER)) {
            for (shift in listOf(0, 8, 16)) assertEquals(0, ((c shr shift) and 255) % 85)
        }
        for ((slot, listen) in listOf(LEAD to 0, PIANO to FM_1, KIT_FIXED to KICK_CHANNEL)) {
            val s = picture(Palette.CARTRIDGE_BASIC, prepare = showing(slot, listen))
            assertTrue("slot $slot: the white sheet", count(s, SmsCartPaper.WHITE) > 3000)
            assertTrue("slot $slot: the console's red trim", count(s, SmsCartPaper.RED) > 50)
        }
    }

    @Test
    fun everyPixelOfTheSheetIsOneOfTheSixtyFourColours() {
        // The display (inside its frame) on the Sound face and on the Voice page, at rest and while a sound plays.
        for ((slot, listen) in listOf(LEAD to 0, BUZZ to 3, PIANO to FM_1, CUSTOM to FM_1, KIT_FIXED to KICK_CHANNEL, KIT_NOTES to KICK_CHANNEL)) {
            for (page in listOf<Int?>(null, 0)) for (playing in listOf(false, true)) {
                val r = rig().show(page, slot, listen = listen)
                if (page == 0 && SmsInstrumentView.page(r.session.song, r.state) != Page.VOICE) continue
                val plate = r.box(SmsCartSoundPainter.LISTEN_ON)
                val left = 10
                val right = plate.right.toInt() - 2
                val top = plate.top.toInt() + 2
                val bottom = if (page == null) r.box(SmsCartSoundPainter.CONTROL).top.toInt() - 5 else r.bottom - CartSound.DESCRIPTION_HEIGHT - 6 - 2
                val s = picture(Palette.CARTRIDGE, if (playing) 120L else 60_000L) { pane, private ->
                    showing(slot, listen, page)(pane, private)
                    if (playing) pane.controller.press(Action.AUDITION)
                }
                val where = "slot $slot ${page ?: "Sound"}${if (playing) " playing" else ""}"
                for (y in top until bottom) for (x in left until right) {
                    val colour = s.image.getRGB(r.px.px(x).toInt() + 1, r.px.py(y).toInt() + 1)
                    assertTrue("$where: ${Integer.toHexString(colour)} at $x,$y is not a Master System colour", SmsCartPaper.inGamut(colour))
                }
            }
        }
    }

    @Test
    fun whatIsSharedIsMarkedInAmberAndRomIsNot() {
        fun caution(slot: Int, listen: Int, page: Int? = null, system: SmsSystem = SmsSystem.FM_DRUMS): Boolean {
            val r = Rig(session = EditorSession(system.demo())).show(page, slot, listen = listen)
            return r.painter.cautionShown
        }
        assertTrue("a noise pitched by Square 3 uses Square 3 up", caution(BUZZ, 3))
        assertFalse("a white noise takes nothing", caution(SNARE, 3))
        assertFalse("a plain tone takes nothing", caution(LEAD, 0))
        assertTrue("the custom voice is shared by every FM channel", caution(CUSTOM, FM_1))
        assertFalse("a built-in voice is read-only, not shared", caution(PIANO, FM_1))
        assertTrue("the custom voice on its Voice page", caution(CUSTOM, FM_1, 0))
        assertFalse("a built-in voice on its Voice page", caution(PIANO, FM_1, 0))
        assertTrue("two drums share a pitch register", caution(KIT_FIXED, KICK_CHANNEL))
        assertTrue("the noise page of a sound that borrows Square 3", caution(BUZZ, 3, 3))
        assertTrue("the pitch page while the noise has the extra envelope", caution(BUZZ, 3, 2))
        // The custom voice fills its plate, its cell and the FM channels with amber; a built-in voice only outlines the custom cell.
        assertTrue("amber on the screen", count(picture(Palette.CARTRIDGE_BASIC, prepare = showing(CUSTOM, FM_1)), SmsCartPaper.AMBER) >
            3 * count(picture(Palette.CARTRIDGE_BASIC, prepare = showing(PIANO, FM_1)), SmsCartPaper.AMBER))
    }

    @Test
    fun basicDrawsTheSamePixelsAsFullAtRest() {
        for ((slot, listen, pages) in SOUNDS) for (page in listOf<Int?>(null) + (0 until pages)) {
            assertTrue("slot $slot ${page ?: "Sound"}", same(picture(Palette.CARTRIDGE, prepare = showing(slot, listen, page)),
                picture(Palette.CARTRIDGE_BASIC, prepare = showing(slot, listen, page))))
        }
    }

    // ---- motion ------------------------------------------------------------------------------------------------

    @Test
    fun basicNeverAsksForAFrameAndFullSettles() {
        for ((slot, listen, pages) in SOUNDS.take(6)) for (page in listOf<Int?>(null) + (0 until pages)) {
            val where = "slot $slot ${page ?: "Sound"}"
            val basic = rig().show(page, slot, listen = listen)
            basic.frames = 0
            basic.state.instField = if (page == null) 3 else 6; basic.draw()
            session.setSmsInstrument(slot, session.song.smsInstrument(slot)!!.named("Renamed"), "t"); basic.draw()
            basic.pane.controller.press(Action.AUDITION); basic.draw(); basic.now += 100; basic.draw()
            basic.pane.controller.release(Action.AUDITION)
            assertEquals("Basic draws only when something changes ($where)", 0, basic.frames)
            while (session.canUndo) session.undo()

            val full = rig(palette = Palette.CARTRIDGE).show(page, slot, listen = listen)
            full.now = 10_000; full.draw()
            full.frames = 0
            full.draw()
            assertEquals("a settled Full screen is still ($where)", 0, full.frames)
            full.pane.controller.press(Action.AUDITION); full.draw()
            full.now += 60_000; full.frames = 0; full.draw()
            assertEquals("a held note that has settled leaves the screen still ($where)", 0, full.frames)
            full.pane.controller.release(Action.AUDITION)
            full.now += 1_000; full.draw(); full.frames = 0; full.draw()
            assertEquals(0, full.frames)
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
        for ((slot, listen, pages) in SOUNDS.take(6)) for (page in listOf<Int?>(null) + (0 until pages)) for (listening in listOf(false, true)) {
            fun draw(surface: Surface) {
                var now = 0L
                val private = EditorSession(SmsSystem.FM_DRUMS.demo())
                val pane = PaneView(private, ViewState(kind = ViewKind.INSTRUMENT), 1f, surface, { now }, {})
                showing(slot, listen, page)(pane, private)
                pane.palette = Palette.CARTRIDGE
                pane.controllerFocused = true
                if (listening) pane.controller.press(Action.AUDITION)
                pane.draw(1024, 768)
                now = if (listening) 120L else 60_000L
                pane.draw(1024, 768)
            }
            val direct = RasterSurface(1024, 768).also { draw(it) }
            val blit = BlitSurface(RasterSurface(1024, 768)).also { draw(it) }
            val where = "slot $slot ${page ?: "Sound"} listening $listening"
            assertEquals("$where: one image a frame", 2, blit.blits)
            for (y in 0 until 768) for (x in 0 until 1024) {
                if (direct.image.getRGB(x, y) != blit.inner.image.getRGB(x, y)) throw AssertionError("$where differs at $x,$y")
            }
        }
    }
}
