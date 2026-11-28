package org.thortracker.system.studio

import org.thortracker.AllocationBudget
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
import org.thortracker.system.studio.StudioSoundView.Param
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

/** Counts what reaches the platform: the look may only fill rectangles, on whole canvas pixels, inside the pane. */
internal class StudioCartCounting(val width: Int, val height: Int) : Surface {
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

/** The last menu or text field a touch asked for. */
internal class StudioCartMenus : MenuContext {
    var title: String? = null
    var rows = emptyList<Pair<String, () -> Unit>>()
    var typed: ((String) -> Unit)? = null
    var problem: String? = null
    var opened = 0
    fun pick(prefix: String) = rows.first { it.first.startsWith(prefix) }.second()
    override fun menu(title: String, entries: List<Pair<String, () -> Unit>>, selected: Int) { this.title = title; rows = entries; opened++ }
    override fun text(title: String, initial: String, maxLength: Int, accepted: (String) -> Unit) { this.title = title; typed = accepted; opened++ }
    override fun pickFile(title: String, extensions: List<String>, maxBytes: Int, picked: (String, String, ByteArray) -> Unit) { this.title = title; opened++ }
    override fun status(message: String) {}
    override fun error(message: String) { problem = message }
    override fun installRhythmRom(bytes: ByteArray): String? = null
}

/** One pane showing the Studio's instrument editor through the Cartridge painter, drawn and touched in canvas pixels. */
internal class StudioCartRig(
    val session: EditorSession, slot: Int, val width: Int = 1024, val height: Int = 768,
    zoom: PaneZoom = PaneZoom.NORMAL, palette: Palette = Palette.CARTRIDGE_BASIC,
) {
    val state = ViewState(kind = ViewKind.INSTRUMENT, zoom = zoom, instrument = slot, listenChannel = 1)
    val surface = StudioCartCounting(width, height)
    val menus = StudioCartMenus()
    var now = 0L
    var frames = 0
    val pane = PaneView(session, state, 2f, surface, { now }, { frames++ }).also { it.palette = palette; it.controllerFocused = true }
    val painter = StudioSoundView.cartPainter(pane) as StudioCartSoundPainter
    val px get() = pane.px
    val bottom get() = px.h - Cart.FOOTER
    val panel get() = StudioSoundView.panel(state)
    val patch get() = StudioSoundView.patch(session.song, state)

    init { session.onMenuRequest = { it(menus) } }

    fun draw(): StudioCartRig {
        pane.motion.beginFrame()
        px.begin(width, height, state.zoom, full = !pane.palette.basic, nowMs = now)
        surface.scale = px.k
        surface.originX = px.px(0)
        surface.originY = px.py(0)
        pane.controller.normalise()
        painter.draw(px, bottom)
        return this
    }

    /** Focuses the control that edits [key] of the showing patch. */
    fun focus(key: Int): StudioCartRig {
        state.instField = StudioModuleControls.fields(patch, state).indexOf(key) + 2
        return draw()
    }
    fun index(key: Int) = StudioModuleControls.fields(patch, state).indexOf(key)
    fun has(id: Int) = painter.targets.width(id) > 0
    fun box(id: Int): Rect {
        assertTrue("target $id is drawn", has(id))
        val t = painter.targets
        return Rect(t.left(id).toFloat(), t.top(id).toFloat(), (t.left(id) + t.width(id)).toFloat(), (t.top(id) + t.height(id)).toFloat())
    }
    fun cx(id: Int) = painter.targets.left(id) + painter.targets.width(id) / 2
    fun cy(id: Int) = painter.targets.top(id) + painter.targets.height(id) / 2
    fun down(x: Int, y: Int) = painter.down(x, y)
    fun down(id: Int): Boolean { assertTrue("target $id is drawn", has(id)); return painter.down(cx(id), cy(id)) }
    fun tap(x: Int, y: Int) { assertTrue("touch at $x,$y is taken", painter.down(x, y)); painter.up(x, y); draw() }
    fun tap(id: Int) { assertTrue("target $id is drawn", has(id)); tap(cx(id), cy(id)) }

    /** Canvas pixels of a density-independent length, as the painter converts the original's touch rules. */
    fun canvas(dp: Float) = 2f * dp / px.k
}

/**
 * The Studio's instrument editor in the Cartridge look: its layout on every device's canvas, its touch targets, and
 * that a touch makes the same edit as the same touch on the original painters. The modular face has its own tests.
 */
class StudioCartSoundTest {
    private val session = EditorSession(StudioCartSoundShotsTest.song())
    private val auditions = ArrayList<Int>()
    private val selectors = ArrayList<Int>()
    private var releases = 0

    init {
        session.onAudition = { _, _, slot, selector -> auditions += slot; selectors += selector }
        session.onReleaseAudition = { releases++ }
    }

    private fun rig(slot: Int, width: Int = 1024, height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL, palette: Palette = Palette.CARTRIDGE_BASIC) =
        StudioCartRig(session, slot, width, height, zoom, palette).draw()

    private val displays = listOf(
        Triple(1024, 768, PaneZoom.NORMAL),  // Brick, 341 x 256
        Triple(1280, 800, PaneZoom.NORMAL),  // Deck, 426 x 266
        Triple(1920, 1080, PaneZoom.NORMAL), // Thor top, 480 x 270
        Triple(1240, 1080, PaneZoom.NORMAL), // Thor bottom, 413 x 360
        Triple(1280, 800, PaneZoom.SMALL),   // Deck one step out, 640 x 400
    )

    /** Every state of the mono and module faces: a name, the slot, the face, and the page to show. */
    private class Case(val name: String, val slot: Int, val advanced: Boolean, val samplerPage: Int = 0, val wavePage: Int = 0)

    private val cases = listOf(
        Case("mono sound", 2, false), Case("mono advanced", 2, true),
        Case("sampler play", 1, false), Case("sampler chop", 1, false, samplerPage = 1), Case("sampler shape", 1, false, samplerPage = 2),
        Case("sampler advanced", 1, true), Case("empty sampler", 8, false),
        Case("fm sound", 3, false), Case("fm advanced", 3, true),
        Case("drums sound", 4, false), Case("drums advanced", 4, true),
        Case("wavetable play", 5, false), Case("wavetable draw", 5, false, wavePage = 1), Case("wavetable advanced", 5, true),
        Case("pluck sound", 6, false), Case("pluck advanced", 6, true),
    )

    private fun show(c: Case, width: Int = 1024, height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL, palette: Palette = Palette.CARTRIDGE_BASIC): StudioCartRig {
        val r = StudioCartRig(session, c.slot, width, height, zoom, palette)
        r.panel.advanced = c.advanced
        r.state.samplerPage = c.samplerPage
        r.state.wavetablePage = c.wavePage
        r.state.samplerSlice = 2
        r.state.instField = 3
        return r.draw()
    }

    private fun overlap(a: Rect, b: Rect) = a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    /** The targets a face must offer in the state [r] shows, beside the ones every Sound screen has. */
    private fun own(r: StudioCartRig): List<Int> {
        val patch = r.patch
        val ids = ArrayList<Int>()
        ids += StudioCartSoundPainter.PRESETS
        if (patch is MonoPatch) {
            for (i in Param.entries.indices) {
                if (r.panel.advanced) { ids += StudioCartSoundPainter.ROW + i; ids += StudioCartSoundPainter.MINUS + i; ids += StudioCartSoundPainter.PLUS + i }
                else ids += StudioCartSoundPainter.CONTROL + i
            }
            return ids
        }
        val fields = StudioModuleControls.fields(patch, r.state)
        if (r.panel.advanced) {
            // The list shows the page of rows the focus is on.
            for (i in fields.indices) if (r.has(StudioCartSoundPainter.ROW + i)) ids += StudioCartSoundPainter.ROW + i
            assertTrue("the focused row is on the showing page", r.has(StudioCartSoundPainter.ROW + r.state.instField - 2))
            return ids
        }
        for (i in fields.indices) when (fields[i]) {
            StudioModuleControls.LIBRARY -> Unit
            StudioModuleControls.PAGE -> for (page in 0 until if (patch is WavetablePatch) 2 else 3) ids += StudioCartSoundPainter.PAGE + page
            else -> ids += StudioCartSoundPainter.CONTROL + i
        }
        ids += if (patch is WavetablePatch && r.state.wavetablePage == 1) StudioCartSoundPainter.SCOPE + 1 else StudioCartSoundPainter.SCOPE
        return ids
    }

    // ---- layout ------------------------------------------------------------------------------------------------

    @Test
    fun everyControlHasItsOwnTargetInsideTheCanvasOnEveryDevice() {
        for ((w, h, zoom) in displays) for (c in cases) {
            val r = show(c, w, h, zoom)
            val where = "${r.px.w}x${r.px.h} ${c.name}"
            assertEquals("$where draws only rectangles", 0, r.surface.other)
            assertEquals("$where stays inside the pane", 0, r.surface.outside)
            assertEquals("$where draws whole canvas pixels", 0, r.surface.ragged)
            assertTrue("$where draws", r.surface.rects > 200)
            val shown = if ((r.px.w - 40) / 32 >= 18) 32 else 16
            val chrome = listOf(CartSound.TAB, CartSound.TAB + 1, CartSound.NAME, CartSound.PREVIOUS, CartSound.NEXT, CartSound.LISTEN) + (0 until shown).map { CartSound.SLOT + it }
            val all = chrome + own(r)
            for (id in all) {
                val b = r.box(id)
                assertTrue("$where target $id inside the canvas: $b", b.left >= 0 && b.top >= 0 && b.right <= r.px.w && b.bottom <= r.bottom)
                assertTrue("$where target $id is big enough to touch: $b", b.width() >= 12 && b.height() >= 12)
            }
            for (i in all.indices) for (j in i + 1 until all.size) {
                assertFalse("$where targets ${all[i]} and ${all[j]} overlap", overlap(r.box(all[i]), r.box(all[j])))
            }
        }
    }

    @Test
    fun controlsStandInTheOrderLeftAndRightWalkThem() {
        for (c in cases.filter { !it.advanced }) {
            val r = show(c)
            val ids = own(r).filter { it >= StudioCartSoundPainter.CONTROL && it < StudioCartSoundPainter.CONTROL + 0x20 }
            for (n in 1 until ids.size) {
                val a = r.box(ids[n - 1])
                val b = r.box(ids[n])
                assertTrue("${c.name}: control ${ids[n]} follows ${ids[n - 1]} in reading order", b.top > a.top || (b.top == a.top && b.left > a.left))
            }
        }
        for (c in cases.filter { it.advanced }) {
            val r = show(c)
            val ids = own(r).filter { it >= StudioCartSoundPainter.ROW && it < StudioCartSoundPainter.ROW + 0x20 }
            for (n in 1 until ids.size) assertTrue("${c.name}: rows run down the list", r.box(ids[n]).top > r.box(ids[n - 1]).top)
        }
    }

    @Test
    fun extraRoomGoesToTheDisplayAndTheDials() {
        for (c in cases.filter { !it.advanced && it.slot != 2 }) {
            val small = show(c)
            val tall = show(c, 1240, 1080)
            val scope = if (c.wavePage == 1) StudioCartSoundPainter.SCOPE + 1 else StudioCartSoundPainter.SCOPE
            assertTrue("${c.name}: a taller canvas gives the picture more rows", tall.box(scope).height() > small.box(scope).height() + 40)
        }
        val small = show(cases[0])
        val tall = show(cases[0], 1240, 1080)
        val dial = StudioCartSoundPainter.CONTROL + Param.CUTOFF.ordinal
        assertTrue("the mono synth's dials grow", tall.box(dial).height() > small.box(dial).height() + 10)
        assertTrue("and so does its oscillator", tall.box(StudioCartSoundPainter.CONTROL).height() > small.box(StudioCartSoundPainter.CONTROL).height() + 20)
    }

    @Test
    fun everyDescriptionCanBeSetInTheTypefaceAndFitsTwoLinesOnTheSmallestCanvas() {
        val chrome = CartSound(rig(2).pane)
        val px = rig(2).px
        val texts = ArrayList<String>()
        texts += listOf(StudioCartSoundWords.MODE, StudioCartSoundWords.MONO_MODE, StudioCartSoundWords.NAME, StudioCartSoundWords.NO_FIELD,
            StudioCartSoundWords.MODULAR_MODE, StudioCartSoundWords.UNBOUND, StudioCartSoundWords.MACRO, StudioCartSoundWords.SOURCE,
            StudioCartSoundWords.DESTINATION, StudioCartSoundWords.PARAMETER, StudioCartSoundWords.PARAMETER_BOUND, StudioCartSoundWords.OVERVIEW,
            StudioCartSoundWords.CABLES, StudioCartSoundWords.MACROS, StudioCartSoundWords.SEED)
        for (param in Param.entries) texts += param.help
        for (c in cases) {
            val r = show(c)
            for (k in StudioModuleControls.fields(r.patch, r.state)) if (r.patch !is MonoPatch) texts += StudioModuleControls.help(r.patch, k)
        }
        for (text in texts.distinct()) {
            for (ch in text) assertTrue("'$ch' of \"$text\" has a glyph", CartFont.has(ch))
            assertTrue("\"$text\" fits two lines", chrome.descriptionLines(px, text) <= 2)
        }
    }

    @Test
    fun everyLabelAndValueOfTheDemoCanBeSetInTheTypeface() {
        for (c in cases) {
            val r = show(c)
            if (r.patch is MonoPatch) continue
            for (k in StudioModuleControls.fields(r.patch, r.state)) {
                val words = StudioCartSoundWords.caps(StudioModuleControls.title(r.patch, k, c.advanced)) + StudioCartSoundWords.caps(StudioModuleControls.display(r.patch, r.state, session.song.studio, k))
                for (ch in words) assertTrue("'$ch' of \"$words\" has a glyph", CartFont.has(ch))
            }
        }
        for (kind in ModularKind.entries) for (q in kind.parameters) for (ch in StudioCartSoundWords.caps(q.display(q.default))) assertTrue("'$ch' has a glyph", CartFont.has(ch))
    }

    // ---- what every Sound screen shares ------------------------------------------------------------------------

    @Test
    fun pageTabsSwitchFacesWithoutTouchingThePatch() {
        for (slot in 1..6) {
            val r = rig(slot)
            val before = session.song
            r.tap(CartSound.TAB + 1)
            assertTrue(r.panel.advanced)
            r.tap(CartSound.TAB)
            assertFalse(r.panel.advanced)
            assertSame(before, session.song)
        }
    }

    @Test
    fun slotsAndTheStepCapsSelectAndPublishLikeTheOriginal() {
        val r = rig(2)
        r.tap(CartSound.SLOT + 4)
        assertEquals(5, r.state.instrument)
        assertEquals(5, session.selection.instrument)
        r.tap(CartSound.NEXT)
        assertEquals(6, r.state.instrument)
        r.tap(CartSound.PREVIOUS); r.tap(CartSound.PREVIOUS)
        assertEquals(4, r.state.instrument)
        // A narrow strip shows a run of the slots that follows the selection.
        val shown = (0 until 32).count { r.painter.targets.width(CartSound.SLOT + it) > 0 }
        assertTrue("a run of the slots: $shown", shown in 12 until 32)
        r.state.instrument = 20; r.draw()
        r.tap(CartSound.SLOT + shown - 1)
        assertEquals("the run that came to slot 20 ends on it", 20, r.state.instrument)
        r.tap(CartSound.SLOT + 0)
        assertEquals(21 - shown, r.state.instrument)
        r.tap(CartSound.PREVIOUS)
        assertEquals(20 - shown, r.state.instrument)
        r.state.instrument = 1; r.draw()
        r.tap(CartSound.PREVIOUS)
        assertEquals("the first slot has none before it", 1, r.state.instrument)
        // A canvas wide enough shows all thirty-two.
        val wide = rig(2, 1280, 800, PaneZoom.SMALL)
        wide.tap(CartSound.SLOT + 30)
        assertEquals(31, wide.state.instrument)
    }

    @Test
    fun nameOpensTheNameEntryAndListenHoldsTheAuditionForAsLongAsItIsTouched() {
        for (slot in listOf(2, 3)) {
            val r = rig(slot)
            r.tap(CartSound.NAME)
            assertEquals(StudioSoundView.NAME, r.state.instField)
            assertEquals("Sound name", r.menus.title)
            r.menus.typed!!("Renamed")
            assertEquals("Renamed", r.patch.name)
            session.undo()
            r.draw()
            val heard = auditions.size
            val released = releases
            assertTrue(r.down(CartSound.LISTEN))
            assertEquals(heard + 1, auditions.size)
            assertEquals(slot, auditions.last())
            r.draw()
            r.painter.up(r.cx(CartSound.LISTEN), r.cy(CartSound.LISTEN))
            assertEquals(released + 1, releases)
            assertNull(r.panel.cancelTouch)
        }
    }

    // ---- the mono synth ----------------------------------------------------------------------------------------

    @Test
    fun theOscillatorSwitchSetsTheWaveUnderTheFinger() {
        val r = rig(2)
        val before = session.song
        val box = r.box(StudioCartSoundPainter.CONTROL + Param.WAVE.ordinal)
        r.tap(box.left.toInt() + 10, box.centerY().toInt())
        assertEquals(0, (r.patch as MonoPatch).waveform)
        assertEquals(Param.WAVE.field, r.state.instField)
        assertEquals("Set wave", session.undoLabel)
        r.tap(box.right.toInt() - 10, box.centerY().toInt())
        assertEquals(1, (r.patch as MonoPatch).waveform)
        session.undo()
        assertNotEquals(before, session.song)
    }

    @Test
    fun aDialTurnsUpWithAFingerMovingRightOrUpOverTheOriginalTravelAsOneUndoStep() {
        for (param in listOf(Param.CUTOFF, Param.RESONANCE, Param.ENVELOPE, Param.DECAY, Param.ACCENT, Param.GLIDE)) {
            val r = rig(2)
            val before = session.song
            val start = param.read(r.patch as MonoPatch)
            val id = StudioCartSoundPainter.CONTROL + param.ordinal
            val x = r.cx(id)
            val y = r.cy(id)
            assertTrue(r.down(x, y))
            assertEquals(param.field, r.state.instField)
            assertSame("touching a dial does not move it", before, session.song)
            r.painter.move(x + 12, y - 9)
            val expected = (start + (21 * 100 / r.canvas(112f)).roundToInt()).coerceIn(0, 100)
            assertEquals("$param", expected, param.read(r.patch as MonoPatch))
            r.painter.move(x - 300, y)
            assertEquals(0, param.read(r.patch as MonoPatch))
            r.painter.move(x + 12, y - 9)
            r.painter.up(x + 12, y - 9)
            assertEquals(param.undoLabel, session.undoLabel)
            assertNull(r.panel.cancelTouch)
            session.undo()
            assertSame("$param: one drag is one undo step", before, session.song)
        }
    }

    @Test
    fun aRailFollowsTheFingerAndClampsAtItsEnds() {
        for (param in listOf(Param.TUNE, Param.LEVEL)) {
            val r = rig(9)
            val before = session.song
            val box = r.box(StudioCartSoundPainter.CONTROL + param.ordinal)
            val y = box.bottom.toInt() - 8
            assertTrue(r.down(box.centerX().toInt(), y))
            assertEquals(param.field, r.state.instField)
            r.painter.move(box.right.toInt() + 40, y)
            assertEquals(param.max, param.read(r.patch as MonoPatch))
            r.painter.move(box.left.toInt() - 40, y)
            assertEquals(param.min, param.read(r.patch as MonoPatch))
            r.painter.move(box.centerX().toInt(), y)
            val mid = param.read(r.patch as MonoPatch)
            assertTrue("$param: the middle of the rail is the middle of the range ($mid)", kotlin.math.abs(mid - (param.min + param.max) / 2) <= 3)
            r.painter.up(box.centerX().toInt(), y)
            session.undo()
            assertSame(before, session.song)
        }
    }

    @Test
    fun advancedRowsStepWithTheirButtonsAndOpenTheExactEntryInBetween() {
        for (param in Param.entries) {
            val r = rig(2)
            r.panel.advanced = true
            r.draw()
            val before = session.song
            val start = param.read(r.patch as MonoPatch)
            r.tap(StudioCartSoundPainter.PLUS + param.ordinal)
            assertEquals(param.field, r.state.instField)
            assertEquals((start + 1).coerceAtMost(param.max), param.read(r.patch as MonoPatch))
            if (session.song !== before) session.undo()
            r.draw()
            r.tap(StudioCartSoundPainter.MINUS + param.ordinal)
            assertEquals((start - 1).coerceAtLeast(param.min), param.read(r.patch as MonoPatch))
            if (session.song !== before) session.undo()
            r.draw()
            val opened = r.menus.opened
            r.tap(StudioCartSoundPainter.ROW + param.ordinal)
            assertEquals(opened + 1, r.menus.opened)
            assertTrue(r.menus.title!!.startsWith(if (param == Param.WAVE) "Wave" else param.label))
            assertSame(before, session.song)
        }
    }

    @Test
    fun presetsOpenTheInstrumentLibraryOnEveryFace() {
        for (c in cases) {
            val r = show(c)
            val opened = r.menus.opened
            r.tap(StudioCartSoundPainter.PRESETS)
            assertEquals(c.name, opened + 1, r.menus.opened)
            assertTrue(c.name, r.menus.title!!.startsWith("Instrument ${fxHex(c.slot)}"))
            val library = r.index(StudioModuleControls.LIBRARY)
            if (r.patch !is MonoPatch && library >= 0) assertEquals("${c.name}: Presets takes the focus", library + 2, r.state.instField)
        }
    }

    // ---- sampler, FM, drums, wavetable and pluck ---------------------------------------------------------------

    @Test
    fun aDialTileFocusesOnTheFirstTouchTurnsOnADragAndOpensItsEntryOnATapOnceFocused() {
        val r = rig(3)
        r.state.instField = 2
        r.draw()
        val i = r.index(4) // Attack
        val id = StudioCartSoundPainter.CONTROL + i
        val before = session.song
        val opened = r.menus.opened
        r.tap(id)
        assertEquals(i + 2, r.state.instField)
        assertEquals("the first tap only focuses", opened, r.menus.opened)
        r.tap(id)
        assertEquals("a tap on the focused tile opens its exact entry", opened + 1, r.menus.opened)
        assertSame(before, session.song)

        val start = r.patch.value(4)
        val x = r.cx(id)
        val y = r.cy(id)
        assertTrue(r.down(x, y))
        r.painter.move(x + 10, y - 6)
        val expected = start + (16 * 2000 / r.canvas(116f)).roundToInt()
        assertEquals(expected, r.patch.value(4))
        r.painter.up(x + 10, y - 6)
        assertEquals("a drag does not open the entry", opened + 1, r.menus.opened)
        assertEquals("Set Attack", session.undoLabel)
        session.undo()
        assertSame(before, session.song)
    }

    @Test
    fun aChoiceTileSetsTheChipUnderTheFinger() {
        val r = rig(4)
        val i = r.index(0) // Model
        val box = r.box(StudioCartSoundPainter.CONTROL + i)
        val before = session.song
        for (choice in listOf(1, 2, 0)) {
            r.tap(box.left.toInt() + 3 + ((box.width().toInt() - 7) / 3) * choice + 8, box.bottom.toInt() - 8)
            assertEquals(choice, r.patch.value(0))
            assertEquals(i + 2, r.state.instField)
        }
        // The label above the chips only focuses.
        val now = session.song
        r.tap(box.left.toInt() + 6, box.top.toInt() + 5)
        assertSame(now, session.song)
        assertNotEquals(before, session.song)

        // The wavetable's Draw page chooses the wave to draw the same way; that is a cursor, not an edit.
        val w = rig(5)
        w.state.wavetablePage = 1
        w.draw()
        val source = w.box(StudioCartSoundPainter.CONTROL + w.index(StudioModuleControls.SOURCE))
        val song = session.song
        w.tap(source.right.toInt() - 8, source.bottom.toInt() - 8)
        assertEquals(3, w.state.waveSource)
        assertSame(song, session.song)
    }

    @Test
    fun pageTabsTurnThePagesOfASamplerAndAWavetable() {
        val r = rig(1)
        r.tap(StudioCartSoundPainter.PAGE + 2)
        assertEquals(2, r.state.samplerPage)
        assertEquals(2, r.state.instField)
        r.tap(StudioCartSoundPainter.PAGE + 1)
        assertEquals(1, r.state.samplerPage)
        val w = rig(5)
        w.tap(StudioCartSoundPainter.PAGE + 1)
        assertEquals(1, w.state.wavetablePage)
        assertTrue("the Draw grid is on screen", w.has(StudioCartSoundPainter.SCOPE + 1))
    }

    @Test
    fun theFmPictureDragsTheRatioOnItsLeftAndTheBrightnessOnItsRight() {
        for ((key, left) in listOf(1 to true, 2 to false)) {
            val r = rig(3)
            val before = session.song
            val start = r.patch.value(key)
            val box = r.box(StudioCartSoundPainter.SCOPE)
            val x = if (left) box.left.toInt() + 20 else box.right.toInt() - 60
            val y = box.centerY().toInt()
            assertTrue(r.down(x, y))
            assertEquals(r.index(key) + 2, r.state.instField)
            r.painter.move(x + 30, y)
            assertTrue("key $key rises with a drag to the right", r.patch.value(key) > start)
            r.painter.up(x + 30, y)
            session.undo()
            assertSame(before, session.song)
        }
    }

    @Test
    fun theDrumPadAndThePluckStrikeAndTheDrumTraceDragsTheDecay() {
        val r = rig(4)
        val box = r.box(StudioCartSoundPainter.SCOPE)
        val heard = auditions.size
        assertTrue(r.down(box.left.toInt() + 10, box.centerY().toInt()))
        assertEquals(heard + 1, auditions.size)
        r.painter.up(box.left.toInt() + 10, box.centerY().toInt())
        r.draw()
        val before = session.song
        val start = r.patch.value(4)
        assertTrue(r.down(box.right.toInt() - 80, box.centerY().toInt()))
        r.painter.move(box.right.toInt() - 40, box.centerY().toInt())
        assertTrue(r.patch.value(4) > start)
        r.painter.up(box.right.toInt() - 40, box.centerY().toInt())
        session.undo()
        assertSame(before, session.song)

        val pluck = rig(6)
        val struck = auditions.size
        pluck.tap(StudioCartSoundPainter.SCOPE)
        assertEquals(struck + 1, auditions.size)
        assertEquals(6, auditions.last())
    }

    @Test
    fun aSamplersRegionMarkersDragAndItsWaveformPlays() {
        // The demo's slices pin its region; a plain sampler on the same recording is free to move.
        val recording = (session.song.studio.patch(1) as SamplerPatch).assetId!!
        val frames = session.song.studio.assets[recording]!!.frames
        session.apply("t") { it.copy(sound = it.studio.withPatch(10, SamplerPatch("Plain", assetId = recording, end = frames))) }
        val r = rig(10)
        val before = session.song
        val box = r.box(StudioCartSoundPainter.SCOPE)
        val y = box.centerY().toInt()
        // The region starts at the first frame, so its marker is at the picture's left edge.
        assertTrue(r.down(box.left.toInt(), y))
        assertEquals(r.index(StudioModuleControls.TRIM_IN) + 2, r.state.instField)
        r.painter.move(box.left.toInt() + 20, y)
        val moved = r.patch as SamplerPatch
        assertTrue("the start follows the finger", moved.start > 0)
        r.painter.up(box.left.toInt() + 20, y)
        session.undo()
        assertSame(before, session.song)
        r.draw()
        // Away from the markers the picture plays the sound.
        val heard = auditions.size
        r.tap(box.centerX().toInt(), y)
        assertEquals(heard + 1, auditions.size)
        assertSame(before, session.song)
    }

    @Test
    fun aTouchInsideASliceSelectsAndPlaysItAndItsMarkersDrag() {
        val r = rig(1)
        r.state.samplerPage = 1
        r.state.samplerSlice = 0
        r.draw()
        val box = r.box(StudioCartSoundPainter.SCOPE)
        val y = box.centerY().toInt()
        // Eight equal slices: the middle of the sixth.
        r.tap(box.left.toInt() + box.width().toInt() * 11 / 16, y)
        assertEquals(5, r.state.samplerSlice)
        assertEquals("the slice is heard by its number", 6, selectors.last())
        val before = session.song
        val start = (r.patch as SamplerPatch).slices.first { it.id == 5 }.start
        val sx = box.left.toInt() + box.width().toInt() * 5 / 8
        assertTrue(r.down(sx, y))
        assertEquals(r.index(StudioModuleControls.MARK_IN) + 2, r.state.instField)
        r.painter.move(sx + 12, y)
        assertTrue((r.patch as SamplerPatch).slices.first { it.id == 5 }.start > start)
        r.painter.up(sx + 12, y)
        session.undo()
        assertSame(before, session.song)

        // An empty sampler's picture opens the recording list instead.
        val empty = rig(8)
        val opened = empty.menus.opened
        empty.tap(StudioCartSoundPainter.SCOPE)
        assertEquals(opened + 1, empty.menus.opened)
        assertEquals("Recording", empty.menus.title)
    }

    @Test
    fun theMorphRailFollowsTheFingerAndTheLettersUnderItLandOnADrawnWave() {
        val r = rig(5)
        val before = session.song
        val rail = r.box(StudioCartSoundPainter.SCOPE + 2)
        val x = rail.left.toInt() + rail.width().toInt() * 45 / 100
        assertTrue(r.down(x, rail.centerY().toInt()))
        val morph = r.patch.value(0)
        assertTrue("45% along the rail is between B and C ($morph)", morph in 125..145)
        assertEquals(r.index(0) + 2, r.state.instField)
        r.painter.move(rail.right.toInt() + 50, rail.centerY().toInt())
        assertEquals(300, r.patch.value(0))
        r.painter.up(rail.right.toInt() + 50, rail.centerY().toInt())
        session.undo()
        assertSame("one drag is one undo step", before, session.song)
        r.draw()
        val letters = r.box(StudioCartSoundPainter.SCOPE + 3)
        r.tap(letters.left.toInt() + letters.width().toInt() * 60 / 100, letters.centerY().toInt())
        assertEquals("the letters snap to the nearest wave", 200, r.patch.value(0))
        session.undo()
        r.draw()
        // The rest of the picture plays the sound.
        val heard = auditions.size
        r.tap(r.cx(StudioCartSoundPainter.SCOPE), r.box(StudioCartSoundPainter.SCOPE).top.toInt() + 20)
        assertEquals(heard + 1, auditions.size)
    }

    @Test
    fun aWaveIsDrawnWithAFingerAsOneUndoStep() {
        val r = rig(5)
        r.state.wavetablePage = 1
        r.state.waveSource = 2
        r.draw()
        val before = session.song
        val grid = r.box(StudioCartSoundPainter.SCOPE + 1)
        val pitch = (grid.width().toInt() - 1) / 63
        val x0 = grid.left.toInt() + 10 * pitch
        assertTrue(r.down(x0, grid.top.toInt()))
        assertEquals(10, r.state.wavePoint)
        assertEquals(r.index(StudioModuleControls.HEIGHT) + 2, r.state.instField)
        assertSame("a touch alone paints nothing", before, session.song)
        r.painter.move(x0 + 10 * pitch, grid.bottom.toInt() - 1)
        r.painter.up(x0 + 10 * pitch, grid.bottom.toInt() - 1)
        val waves = (r.patch as WavetablePatch).waves
        assertEquals(127, waves.point(2, 10))
        assertEquals(-128, waves.point(2, 20))
        assertTrue("the points between lie on the stroke", waves.point(2, 15) in -8..8)
        assertEquals(20, r.state.wavePoint)
        assertEquals("Draw wave C", session.undoLabel)
        assertNull(r.panel.cancelTouch)
        session.undo()
        assertSame(before, session.song)
    }

    @Test
    fun advancedRowsOpenTheirExactEntry() {
        for (c in cases.filter { it.advanced && it.slot != 2 }) {
            val r = show(c)
            val before = session.song
            val fields = StudioModuleControls.fields(r.patch, r.state)
            for (i in fields.indices) {
                if (!r.has(StudioCartSoundPainter.ROW + i)) continue
                val opened = r.menus.opened
                r.tap(StudioCartSoundPainter.ROW + i)
                assertEquals("${c.name} row $i", i + 2, r.state.instField)
                assertEquals("${c.name} row $i opens", opened + 1, r.menus.opened)
            }
            assertSame(before, session.song)
        }
    }

    @Test
    fun aTouchEndsWhenItsSoundGoesAwayAndAHeldEditIsUsedUp() {
        val r = rig(3)
        val i = r.index(4)
        val id = StudioCartSoundPainter.CONTROL + i
        r.state.instField = i + 2
        r.draw()
        r.pane.controller.press(Action.EDIT)
        r.draw()
        assertTrue(r.down(r.cx(id), r.cy(id)))
        assertTrue("a touch uses up the held Edit", r.panel.editBlocked)
        val before = r.patch.value(4)
        // Another slot is selected under the finger: the drag lets go and edits nothing more.
        StudioSoundView.selectSlot(r.pane.controller, 6)
        r.painter.move(r.cx(id) + 40, r.cy(id))
        assertEquals(before, session.song.studio.patch(3)!!.value(4))
        assertNull(r.panel.cancelTouch)
        r.painter.up(r.cx(id) + 40, r.cy(id))
        r.pane.controller.release(Action.EDIT)
        // A touch aimed at a frame that is no longer showing is refused.
        r.state.instrument = 3
        assertFalse(r.down(r.cx(id), r.cy(id)))
    }

    // ---- tiers -------------------------------------------------------------------------------------------------

    @Test
    fun basicNeverAsksForAFrameAndFullSettles() {
        for (c in cases) {
            val basic = show(c)
            basic.frames = 0
            basic.state.instField = 4; basic.draw()
            StudioInstruments.store(session, c.slot, StudioInstruments.rename(basic.patch, "Other"), "t"); basic.draw()
            basic.pane.controller.press(Action.AUDITION); basic.draw(); basic.now += 100; basic.draw()
            basic.pane.controller.release(Action.AUDITION)
            assertEquals("${c.name}: Basic draws only when something changes", 0, basic.frames)
            session.undo()

            val full = show(c, palette = Palette.CARTRIDGE)
            full.now = 10_000; full.draw()
            full.frames = 0
            full.draw()
            assertEquals("${c.name}: a settled Full screen is still", 0, full.frames)
            full.state.instField = StudioSoundView.MODE; full.draw() // a new description writes itself out
            assertTrue(c.name, full.frames > 0)
            full.now += 1_000; full.frames = 0; full.draw()
            assertEquals("${c.name}: every effect is over within a second", 0, full.frames)
        }
        // A changed value flashes, and the flash ends by itself.
        val full = rig(2, palette = Palette.CARTRIDGE)
        full.now = 10_000; full.draw()
        StudioSoundView.set(full.pane.controller, Param.CUTOFF, 90); full.draw()
        full.frames = 0; full.now += 50; full.draw()
        assertTrue("the flash asks for its next frame", full.frames > 0)
        full.now += 400; full.frames = 0; full.draw()
        assertEquals("and is over within a third of a second", 0, full.frames)
        session.undo()
    }

    @Test
    fun aSettledFrameAllocatesNothingToSpeakOf() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        for (c in cases) {
            val r = show(c, palette = Palette.CARTRIDGE)
            r.now = 60_000
            r.draw()
            repeat(300) { r.painter.draw(r.px, r.bottom) }
            // The least of three rounds: the JVM now and then charges a one-off few kilobytes of its own to the thread.
            var perFrame = Long.MAX_VALUE
            repeat(3) {
                val before = bean.getThreadAllocatedBytes(thread)
                repeat(200) { r.painter.draw(r.px, r.bottom) }
                perFrame = minOf(perFrame, (bean.getThreadAllocatedBytes(thread) - before) / 200)
            }
            println("studio-cart-alloc ${c.name}: $perFrame bytes a frame, ${r.surface.rects / 501} rectangles")
            assertTrue("${c.name} allocates $perFrame bytes a frame", perFrame <= AllocationBudget.bytes)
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
        for (c in cases + listOf(Case("modular performance", 7, false), Case("modular build", 7, true))) {
            for ((width, height) in listOf(1024 to 768, 1240 to 1080)) {
                fun draw(surface: Surface) {
                    var now = 0L
                    val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = c.slot, instField = 3, samplerPage = c.samplerPage, wavetablePage = c.wavePage, samplerSlice = 2)
                    StudioSoundView.panel(state).advanced = c.advanced
                    val pane = PaneView(EditorSession(StudioCartSoundShotsTest.song()), state, 1f, surface, { now }, {})
                    pane.palette = Palette.CARTRIDGE
                    pane.controllerFocused = true
                    pane.draw(width, height)
                    now = 60_000L
                    pane.draw(width, height)
                }
                val direct = RasterSurface(width, height).also { draw(it) }
                val blit = BlitSurface(RasterSurface(width, height)).also { draw(it) }
                assertEquals("${c.name}: one image a frame", 2, blit.blits)
                for (y in 0 until height) for (x in 0 until width) {
                    if (direct.image.getRGB(x, y) != blit.inner.image.getRGB(x, y)) throw AssertionError("${c.name} ${width}x$height differs at $x,$y")
                }
            }
        }
    }
}
