package org.thortracker.system.tia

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
import org.thortracker.system.tia.TiaInstrumentView.Page
import org.thortracker.system.tia.TiaInstrumentView.Row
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
import kotlin.math.abs
import org.thortracker.ui.cart.CartWords

/**
 * The Atari 2600 instrument editor in the Cartridge look: its layout on every device's canvas, its touch targets,
 * and that a touch makes the same edit as the same touch (or the same button) on the original screen.
 */
class TiaCartSoundTest {
    private val session = EditorSession(TiaNtscSystem.demo())
    private val auditions = ArrayList<Int>()
    private var releases = 0

    init {
        session.onAudition = { _, _, slot, _ -> auditions += slot }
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
    private inner class Rig(val width: Int = 1024, val height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL, palette: Palette = Palette.CARTRIDGE_BASIC, slot: Int = 1) {
        val state = ViewState(kind = ViewKind.INSTRUMENT, zoom = zoom, instrument = slot)
        val surface = Counting(width, height)
        var now = 0L
        var frames = 0
        val pane = PaneView(session, state, 2f, surface, { now }, { frames++ }).also { it.palette = palette; it.controllerFocused = true }
        val painter = TiaInstrumentView.cartPainter(pane) as TiaCartSoundPainter
        val px get() = pane.px
        val bottom get() = px.h - Cart.FOOTER
        val panel get() = TiaSoundFace.panel(state)

        fun draw() {
            pane.motion.beginFrame()
            px.begin(width, height, state.zoom, full = !pane.palette.basic, nowMs = now)
            surface.scale = px.k
            surface.originX = px.px(0)
            surface.originY = px.py(0)
            pane.controller.normalise()
            painter.draw(px, bottom)
        }

        /** Shows the Advanced face on [page] with the cursor on [row] (the slot row when null). */
        fun advanced(page: Page = Page.VOLUME, row: Row? = null): Rig {
            panel.advanced = true
            state.envelope = page.ordinal
            state.instField = if (row == null) 0 else TiaInstrumentView.rows(state).indexOf(row)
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
        fun sound(): TiaInstrument? = session.song.tiaInstrument(state.instrument)
        fun rowId(row: Row) = TiaCartSoundPainter.ROW + row.ordinal
        fun field(row: Row) = TiaInstrumentView.rows(state).indexOf(row)

        /** The centre of choice [k] of Sound control [control], laid out as the painter lays it out. */
        fun chip(control: Int, k: Int): Pair<Int, Int> {
            val b = box(TiaCartSoundPainter.CONTROL + control)
            val grid = control == 0
            val cols = if (grid) TiaCartSoundPainter.GRID_COLUMNS else TiaSoundMacros.maxima[control] + 1
            val pitch = (b.width().toInt() - 14) / cols
            return (b.left.toInt() + 10 + (k % cols) * pitch + pitch / 2) to (b.top.toInt() + (if (grid) 13 else 26) + (k / cols) * 14 + 6)
        }

        /** A canvas column on row [row]'s control that gives [value], found by asking the list as a touch would. */
        fun controlX(row: Row, value: Int): Int {
            val b = box(rowId(row))
            val y = controlY(row)
            for (x in b.left.toInt() until b.right.toInt()) if (painter.settings.controlAt(row.ordinal, x, y) && painter.settings.valueAt(row.ordinal, x) == value) return x
            throw AssertionError("no column of $row gives $value")
        }
        fun controlY(row: Row): Int {
            val b = box(rowId(row))
            for (y in b.top.toInt() until b.bottom.toInt()) if (painter.settings.controlAt(row.ordinal, b.right.toInt() - 30, y) && painter.settings.controlAt(row.ordinal, b.right.toInt() - 30, y + 3)) return y + 3
            throw AssertionError("$row shows no control")
        }
    }

    private fun rig(width: Int = 1024, height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL, palette: Palette = Palette.CARTRIDGE_BASIC, slot: Int = 1) =
        Rig(width, height, zoom, palette, slot).also { it.draw() }

    private val displays = listOf(
        Triple(1024, 768, PaneZoom.NORMAL),  // Brick, 341 x 256
        Triple(1280, 800, PaneZoom.NORMAL),  // Deck, 426 x 266
        Triple(1920, 1080, PaneZoom.NORMAL), // Thor top, 480 x 270
        Triple(1240, 1080, PaneZoom.NORMAL), // Thor bottom, 413 x 360
        Triple(1280, 800, PaneZoom.SMALL),   // Deck one step out, 640 x 400
    )

    private fun overlap(a: Rect, b: Rect) = a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    private fun env(vararg values: Int, loop: Int = -1, release: Int = -1) = TiaEnvelope(values.toList(), loop, release)

    /** A sound with a loop, a release and every envelope in use, in slot 9. */
    private fun custom(slot: Int = 9): TiaInstrument {
        val ins = TiaInstrument(
            name = "Fixture", waveform = 7, volume = env(15, 13, 11, 9, 8, 9, 10, 9, 8, 6, 4, 2, 0, loop = 4, release = 9),
            arpeggio = env(0, 0, 4, 4, 7, 7, 12, 12, -5, -5, loop = 2), pitch = env(0, 6, 12, 24, 40, 24, 12, 0, -12, -40),
            waveforms = env(7, 1, 7, 1, 7, 1),
        )
        session.setTiaInstrument(slot, ins, "Fixture")
        return ins
    }

    // ---- layout ------------------------------------------------------------------------------------------------

    @Test
    fun everyTargetHasItsOwnPlaceInsideTheCanvasOnEveryDevice() {
        custom()
        val faces = listOf<Page?>(null) + Page.entries
        for ((w, h, zoom) in displays) for (page in faces) {
            val r = Rig(w, h, zoom, slot = 9)
            if (page == null) { r.state.instField = 2; r.draw() } else r.advanced(page, Row.WAVEFORM)
            val where = "${r.px.w}x${r.px.h} ${page ?: "Sound"}"
            assertEquals("$where draws only rectangles", 0, r.surface.other)
            assertEquals("$where stays inside the pane", 0, r.surface.outside)
            assertEquals("$where draws whole canvas pixels", 0, r.surface.ragged)
            assertTrue("$where draws", r.surface.rects > 200)

            val chrome = listOf(CartSound.TAB, CartSound.TAB + 1, CartSound.NAME, CartSound.PREVIOUS, CartSound.NEXT, CartSound.LISTEN) +
                (0 until r.painter.slotCount).map { CartSound.SLOT + it }
            val own = when (page) {
                null -> (0 until TiaCartSoundPainter.CONTROLS).map { TiaCartSoundPainter.CONTROL + it }
                else -> TiaInstrumentView.rows(r.state).filter { it != Row.SLOT }.map { r.rowId(it) } + Page.entries.map { TiaCartSoundPainter.PAGE + it.ordinal } +
                    if (page.envelope == null) TiaCartSoundPainter.GUIDE else TiaCartSoundPainter.PLOT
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
            // The chip's own rows lie between the slot strip and the description.
            for (id in own) {
                val b = r.box(id)
                assertTrue("$where target $id in the chip's rows: $b", b.top >= CartSound.STRIP_TOP + CartSound.STRIP_HEIGHT && b.bottom <= r.box(CartSound.LISTEN).top + 2)
            }
            if (page != null) {
                assertEquals("$where steps", page.envelope != null, r.has(TiaCartSoundPainter.PLOT))
                assertEquals("$where dividers", page.envelope == null, r.has(TiaCartSoundPainter.GUIDE))
                // Every row of the page is on screen at once: the list never has to scroll.
                assertFalse("$where list scrolls", r.painter.settings.scrolling)
            }
        }
    }

    @Test
    fun controlsStandInTheOrderTheDPadWalksThem() {
        for ((w, h, zoom) in displays) {
            val r = Rig(w, h, zoom)
            r.draw()
            // Sound: Left and Right walk the controls, which stand left to right in one row.
            val controls = (0 until TiaCartSoundPainter.CONTROLS).map { r.box(TiaCartSoundPainter.CONTROL + it) }
            for (i in 1 until controls.size) {
                assertTrue(controls[i].left >= controls[i - 1].right)
                assertEquals(controls[0].top, controls[i].top)
            }
            // Advanced: Up and Down walk the faces, the slot, then the settings, which stand top to bottom.
            for (page in Page.entries) {
                r.advanced(page)
                val rows = TiaInstrumentView.rows(r.state).filter { it != Row.SLOT }.map { r.box(r.rowId(it)) }
                assertTrue(r.box(CartSound.TAB).bottom <= r.box(CartSound.SLOT).top + 1)
                assertTrue(r.box(CartSound.SLOT).bottom <= rows[0].top)
                for (i in 1 until rows.size) assertTrue(rows[i].top >= rows[i - 1].bottom)
                // Left and Right walk the steps and the dividers, which stand left to right on the television.
                val picture = r.box(if (page.envelope == null) TiaCartSoundPainter.GUIDE else TiaCartSoundPainter.PLOT)
                assertTrue(picture.left >= rows[0].right)
            }
            r.advanced(Page.GUIDE)
            assertEquals(0, r.painter.dividers.audfAt(r.box(TiaCartSoundPainter.GUIDE).left.toInt()))
            assertEquals(31, r.painter.dividers.audfAt(r.box(TiaCartSoundPainter.GUIDE).right.toInt() - 1))
            r.advanced(Page.VOLUME)
            assertTrue(r.painter.steps.columnOf(1) > r.painter.steps.columnOf(0))
        }
    }

    @Test
    fun extraRoomGoesToTheTelevision() {
        val small = rig()
        val large = rig(1280, 800, PaneZoom.SMALL)
        // Sound: the control row keeps its height; the television above it takes the rest.
        assertEquals(small.box(TiaCartSoundPainter.CONTROL).height(), large.box(TiaCartSoundPainter.CONTROL).height())
        assertTrue(large.box(TiaCartSoundPainter.CONTROL).top - small.box(TiaCartSoundPainter.CONTROL).top > 100)
        // Advanced: the list stays a list's width; the picture grows both ways.
        small.advanced(); large.advanced()
        val row = small.rowId(Row.WAVEFORM)
        assertTrue(large.box(row).width() - small.box(row).width() <= 80)
        assertTrue(large.box(TiaCartSoundPainter.PLOT).width() - small.box(TiaCartSoundPainter.PLOT).width() > 150)
        assertTrue(large.box(TiaCartSoundPainter.PLOT).height() - small.box(TiaCartSoundPainter.PLOT).height() > 100)
        // A wide list shows its controls beside the labels; the smallest only the focused row's.
        assertTrue(large.painter.settings.inline)
        assertFalse(small.painter.settings.inline)
        // The pitch guide: wider columns, and a finer cents scale on a taller screen.
        small.advanced(Page.GUIDE); large.advanced(Page.GUIDE)
        assertTrue(large.box(TiaCartSoundPainter.GUIDE).width() >= 2 * small.box(TiaCartSoundPainter.GUIDE).width())
        assertTrue(large.box(TiaCartSoundPainter.GUIDE).height() >= small.box(TiaCartSoundPainter.GUIDE).height() + 50)
    }

    @Test
    fun theStripShowsARunOfTheSixtyFourSlotsThatFollowsTheSelection() {
        val r = rig()
        // The caps at the strip's ends keep room for L1/R1 as well as Left/Right, so one slot fewer fits.
        assertEquals(13, r.painter.slotCount)
        assertEquals(0, r.painter.slotScroll)
        for (slot in listOf(1, 14, 15, 40, 64, 63, 51, 50, 2, 1)) {
            r.state.instrument = slot
            r.draw()
            val first = r.painter.slotScroll + 1
            assertTrue("slot $slot on the strip (from $first)", slot >= first && slot < first + r.painter.slotCount)
            assertTrue(first >= 1 && first + r.painter.slotCount - 1 <= TiaSystem.SLOTS)
        }
        // The run moves only when the selection would leave it.
        r.state.instrument = 30; r.draw()
        val at = r.painter.slotScroll
        r.state.instrument = 29; r.draw()
        assertEquals(at, r.painter.slotScroll)
        // A tap picks the slot that is drawn there.
        r.tap(CartSound.SLOT + 3)
        assertEquals(at + 4, r.state.instrument)
        assertEquals(at + 4, session.selection.instrument)
        // Wider canvases show more slots.
        assertTrue(rig(1280, 800, PaneZoom.SMALL).painter.slotCount > 24)
    }

    // ---- words -------------------------------------------------------------------------------------------------

    @Test
    fun everyDescriptionCanBeSetInTheTypefaceAndFitsTwoLinesOnTheSmallestCanvas() {
        val r = rig()
        val chrome = CartSound(r.pane)
        val edit = r.pane.controller.k(Action.EDIT)
        val editLr = r.pane.controller.editLr()
        fun check(text: String) {
            assertTrue("\"$text\" is a sentence", text.isNotEmpty() && text.first().isUpperCase() && text.endsWith("."))
            for (ch in text) assertTrue("no glyph for '$ch' in \"$text\"", CartFont.has(ch))
            assertTrue("\"$text\" fits two lines", chrome.descriptionLines(r.px, text) <= 2)
        }
        fun letters(text: String) { for (ch in text) assertTrue("no glyph for '$ch' in \"$text\"", CartFont.has(ch)) }
        check(CartWords.MODE); check(CartWords.NAME); check(CartWords.LISTEN); check(TiaCartWords.TONAL); check(TiaCartWords.RAW)
        check(CartWords.slot(edit)); check(CartWords.emptySlot(edit)); check(CartWords.preset(editLr, edit))
        val sounds = TiaPresets.ALL.map { it.instrument } + (0..15).flatMap { w ->
            listOf(TiaInstrument(waveform = w), TiaInstrument(waveform = w, raw = true), TiaInstrument(waveform = w, waveforms = env(8, w), relativePitch = true,
                volume = env(15, 8, 0, loop = 0, release = 2), arpeggio = env(0, 12, release = 1), pitch = env(1, 2, 3, loop = 1)))
        }
        for (region in TiaRegion.entries) {
            check(TiaCartWords.dividers(edit, region, false)); check(TiaCartWords.dividers(edit, region, true))
            for (ins in sounds) {
                check(TiaCartWords.waveform(ins, region))
                check(TiaCartWords.relative(ins))
                for (n in 0 until TiaCartSoundPainter.CONTROLS) check(TiaCartWords.control(ins, n))
                for (kind in TiaEnvelopeKind.entries) {
                    check(TiaCartWords.envelope(kind, ins.raw))
                    check(TiaCartWords.loop(kind.of(ins)))
                    check(TiaCartWords.release(ins, kind, kind.of(ins)))
                    for (n in listOf(0, 1, 8, 255)) check(TiaCartWords.length(kind, n, n * 20))
                }
            }
        }
        for (list in listOf(TiaCartWords.WAVE, TiaCartWords.CONTROL, TiaCartWords.CONTROL_SHORT, TiaCartWords.TRACKING, TiaCartWords.TRACKING_SHORT,
            TiaCartWords.PAGE, TiaCartWords.PAGE_SHORT, TiaCartWords.PITCH_MODES, TiaCartWords.RELATIVE, TiaCartWords.ROW)) for (word in list) letters(word)
        for (cents in listOf(-120.0, -3.4, 0.0, 17.25, 1200.0)) letters(TiaRules.centsText(cents))
        letters("÷1 – ÷32 · ♪ ¢ −50 +50 — ↻")
    }

    // ---- the chip's pictures -----------------------------------------------------------------------------------

    @Test
    fun theWaveformPicturesAreTheChipsRealOutput() {
        // The pattern period of each AUDC value, and how much of it is high: div 31 is the "18 high, 13 low" tone,
        // and div 93 steps a div 6 square on those same uneven clocks, so it is high for 18 + 13 + 18.
        val high = mapOf(0x1 to 8, 0x4 to 1, 0x5 to 1, 0x6 to 18, 0xA to 18, 0xC to 3, 0xD to 3, 0xE to 49)
        for (audc in 0..15) {
            val period = TiaRules.period(audc)
            val pattern = TiaCartTv.pattern(audc)
            if (period == null) { assertEquals(1, pattern.size); assertEquals(1, pattern[0].toInt()); continue }
            assertEquals("AUDC $audc", period, pattern.size)
            val bits = TiaCartTv.bits(audc, 3 * period)
            for (i in 0 until 2 * period) assertEquals("AUDC $audc repeats every $period", bits[i], bits[i + period])
            for (d in 1 until period) if (period % d == 0) {
                assertTrue("AUDC $audc does not repeat every $d", (0 until period).any { bits[it] != bits[it + d] })
            }
            high[audc]?.let { assertEquals("AUDC $audc is high for $it of $period", it, pattern.count { b -> b.toInt() == 1 }) }
            assertEquals("AUDC $audc starts on a rising edge", 1, pattern[0].toInt())
            assertEquals(0, pattern[period - 1].toInt())
        }
        // The aliases the chip has are the same picture.
        assertTrue(TiaCartTv.pattern(4).contentEquals(TiaCartTv.pattern(5)))
        assertTrue(TiaCartTv.pattern(0xC).contentEquals(TiaCartTv.pattern(0xD)))
        assertTrue(TiaCartTv.pattern(6).contentEquals(TiaCartTv.pattern(0xA)))
        assertTrue(TiaCartTv.pattern(7).contentEquals(TiaCartTv.pattern(9)))
    }

    @Test
    fun theGuideGradesEveryDividerAsTheRulesMeasureItAndMarksTheOneTheNotePlays() {
        for (region in TiaRegion.entries) for (slot in listOf(1, 3)) {
            val s = EditorSession(region.system.demo())
            val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = slot)
            TiaSoundFace.panel(state).advanced = true
            state.envelope = Page.GUIDE.ordinal
            val pane = PaneView(s, state, 2f, Counting(1024, 768), { 0L }, {}).also { it.palette = Palette.CARTRIDGE_BASIC }
            val painter = TiaInstrumentView.cartPainter(pane) as TiaCartSoundPainter
            pane.motion.beginFrame()
            pane.px.begin(1024, 768, PaneZoom.NORMAL, full = false, nowMs = 0)
            pane.controller.normalise()
            painter.draw(pane.px, pane.px.h - Cart.FOOTER)
            val ins = s.song.tiaInstrument(slot)!!
            val ladder = TiaRules.ladder(region, ins.keyOnWaveform())
            assertEquals(32, ladder.size)
            for (rung in ladder) {
                val expected = if (rung.note !in TiaRules.NOTES) 3 else if (abs(rung.cents) <= 10) 0 else if (abs(rung.cents) <= 25) 1 else 2
                assertEquals("$region slot $slot AUDF ${rung.audf} (${rung.cents})", expected, painter.dividers.gradeOf(rung.audf))
            }
            assertEquals(TiaRules.audf(region, ins.keyOnWaveform(), pane.controller.defaultNote() * TiaRules.UNITS), painter.dividers.heard)
        }
    }

    // ---- touch -------------------------------------------------------------------------------------------------

    @Test
    fun pageTabsSwitchFacesWithoutTouchingThePatch() {
        val r = rig()
        val before = session.song
        r.tap(CartSound.TAB + 1)
        assertTrue(r.panel.advanced)
        assertTrue(r.has(TiaCartSoundPainter.PLOT))
        r.tap(CartSound.TAB)
        assertFalse(r.panel.advanced)
        assertTrue(r.has(TiaCartSoundPainter.CONTROL))
        assertSame(before, session.song)
        assertFalse(session.canUndo)
    }

    @Test
    fun slotsAndTheStepCapsSelectAndPublishLikeTheOriginalBank() {
        val r = rig()
        r.state.instField = 4
        r.tap(CartSound.SLOT + 2)
        assertEquals(3, r.state.instrument)
        assertEquals(3, session.selection.instrument)
        assertEquals("Sound keeps its focused control", 4, r.state.instField)
        r.tap(CartSound.NEXT)
        assertEquals(4, r.state.instrument)
        r.tap(CartSound.PREVIOUS); r.tap(CartSound.PREVIOUS); r.tap(CartSound.PREVIOUS); r.tap(CartSound.PREVIOUS)
        assertEquals(1, r.state.instrument)
        // Advanced: choosing a slot focuses the slot row; the caps step as Left and Right do.
        r.advanced(Page.VOLUME, Row.LENGTH)
        r.tap(CartSound.SLOT + 6)
        assertEquals(7, r.state.instrument)
        assertEquals(0, r.state.instField)
        assertEquals(7, session.selection.instrument)
        r.tap(CartSound.NEXT)
        assertEquals(8, r.state.instrument)
        assertFalse(session.canUndo)
    }

    /** A frontend that keeps the text popup's request instead of showing it. */
    private class Menus : MenuContext {
        var title = ""
        var initial = ""
        var accept: ((String) -> Unit)? = null
        override fun menu(title: String, entries: List<Pair<String, () -> Unit>>, selected: Int) {}
        override fun text(title: String, initial: String, maxLength: Int, accepted: (String) -> Unit) { this.title = title; this.initial = initial; accept = accepted }
        override fun pickFile(title: String, extensions: List<String>, maxBytes: Int, picked: (name: String, extension: String, bytes: ByteArray) -> Unit) {}
        override fun status(message: String) {}
        override fun error(message: String) {}
        override fun installRhythmRom(bytes: ByteArray): String? = null
    }

    @Test
    fun theNameOpensTheTextPopupOnSoundAndFocusesTheNameRowOnAdvanced() {
        val menus = Menus()
        session.onMenuRequest = { build -> build(menus) }
        val r = rig()
        val before = session.song
        r.tap(CartSound.NAME)
        assertEquals(1, r.state.instField)
        assertEquals("Sound name", menus.title)
        assertEquals(before.tiaInstrument(1)!!.name, menus.initial)
        menus.accept!!("Renamed")
        assertEquals("Renamed", session.song.tiaInstrument(1)!!.name)
        assertEquals("Rename sound", session.undoLabel)
        session.undo()
        assertSame(before, session.song)
        // A rename that arrives after the sound was replaced lands nowhere.
        r.tap(CartSound.NAME)
        session.setTiaInstrument(1, before.tiaInstrument(1)!!.copy(waveform = 4), "Replaced")
        val replaced = session.song
        menus.accept!!("Too late")
        assertSame(replaced, session.song)
        session.undo()

        menus.accept = null
        r.advanced(Page.VOLUME, Row.LENGTH)
        r.tap(CartSound.NAME)
        assertEquals(r.field(Row.NAME), r.state.instField)
        assertNull("Advanced edits the name in place", menus.accept)
        r.state.instField = r.field(Row.LOOP); r.draw()
        r.tap(r.rowId(Row.NAME))
        assertEquals(r.field(Row.NAME), r.state.instField)
        assertSame(before, session.song)
    }

    @Test
    fun soundControlsMakeTheSameEditAsTheOriginalScreenAndUndoAsOneStep() {
        for (slot in listOf(1, 5)) for (control in 0 until TiaCartSoundPainter.CONTROLS) for (k in 0..TiaSoundMacros.maxima[control]) {
            val r = rig(slot = slot)
            val before = session.song
            val old = r.sound()!!
            val expected = TiaSoundMacros.apply(old, control, k)
            val (x, y) = r.chip(control, k)
            r.tap(x, y)
            val where = "slot $slot control $control choice $k"
            assertEquals(where, control + 2, r.state.instField)
            assertEquals(where, expected, r.sound())
            assertEquals(where, k, TiaSoundMacros.value(r.sound()!!, control))
            if (expected != old) {
                assertEquals(where, "Shape sound", session.undoLabel)
                session.undo()
            }
            assertSame(where, before, session.song)
        }
    }

    @Test
    fun draggingAcrossASoundControlIsOneUndoStepAndIsHeardWhileListenIsHeld() {
        val r = rig()
        val before = session.song
        val (x0, y) = r.chip(3, 0)
        val (x3, _) = r.chip(3, 3)
        r.pane.controller.press(Action.AUDITION)
        val heard = auditions.size
        assertTrue(r.down(x0, y))
        assertNotNull(r.panel.cancelTouch)
        r.painter.move((x0 + x3) / 2, y)
        r.painter.move(x3 + 60, y) // past the end: the last choice
        r.painter.up(x3 + 60, y)
        r.pane.controller.release(Action.AUDITION)
        assertEquals(3, TiaSoundMacros.value(r.sound()!!, 3))
        assertTrue("each change is heard", auditions.size >= heard + 2)
        assertNull(r.panel.cancelTouch)
        session.undo()
        assertSame(before, session.song)
        // Sliding back to where the drag began restores the sound exactly, as the original's drag does.
        val (c0, cy) = r.chip(0, 0)
        val (c7, _) = r.chip(0, 4)
        assertTrue(r.down(c0, cy)); r.painter.move(c7, cy); r.painter.move(c0, cy); r.painter.up(c0, cy)
        assertEquals(before.tiaInstrument(1), r.sound())
    }

    @Test
    fun aControlTheSoundDoesNotOfferSaysWhyAndAnEmptySlotIsMadeByTheFirstTouch() {
        val r = rig(slot = 4) // Kick: its waveform sequence owns Character
        val before = session.song
        assertFalse(TiaSoundMacros.enabled(r.sound()!!, 0))
        val (x, y) = r.chip(0, 3)
        r.tap(x, y)
        assertEquals(2, r.state.instField)
        assertSame(before, session.song)
        assertEquals(TiaSoundMacros.hint(before.tiaInstrument(4)!!, 0), session.message)

        val empty = rig(slot = 40)
        assertNull(empty.sound())
        val (ex, ey) = empty.chip(0, 0) // the choice the would-be sound already shows
        empty.tap(ex, ey)
        assertEquals(defaultTiaInstrument(40), empty.sound())
        session.undo()
        assertSame(before, session.song)
    }

    @Test
    fun aTouchOnTheSoundFaceUsesUpAHeldEditAndADragEndsWhenItsSoundGoesAway() {
        val r = rig()
        r.pane.controller.press(Action.EDIT)
        r.tap(CartSound.SLOT + 1)
        assertTrue(r.panel.editBlocked)
        val moved = session.song
        r.pane.controller.press(Action.RIGHT); r.pane.controller.release(Action.RIGHT)
        assertSame("a blocked Edit changes nothing", moved, session.song)
        r.pane.controller.release(Action.EDIT)
        assertFalse(r.panel.editBlocked)

        // A drag pinned to slot 2 stops writing once the slot changes under it, or its sound is replaced.
        val (x0, y) = r.chip(3, 0)
        val (x3, _) = r.chip(3, 3)
        assertTrue(r.down(x0, y))
        val dragged = session.song
        TiaSoundFace.moveSlot(r.pane.controller, 1)
        r.painter.move(x3, y)
        r.painter.up(0, 0)
        assertSame(dragged, session.song)
        r.state.instrument = 2; r.draw()
        assertTrue(r.down(x0, y))
        session.setTiaInstrument(2, session.song.tiaInstrument(2)!!.copy(raw = true), "Replaced")
        val replaced = session.song
        r.painter.move(x3, y)
        r.painter.up(0, 0)
        assertSame(replaced, session.song)
        // Switching faces mid-drag ends it too.
        r.draw()
        assertTrue(r.down(x0, y))
        TiaSoundFace.selectMode(r.pane.controller, true)
        val switched = session.song
        r.painter.move(x3, y)
        assertSame(switched, session.song)
        r.painter.up(0, 0)
    }

    @Test
    fun advancedRowsFocusOnATouchAndTheirControlsMakeTheControllersEdits() {
        custom()
        val r = rig(slot = 9).advanced()
        val before = session.song
        // A touch on a row moves the cursor there and nothing else, as on the original list.
        for (page in Page.entries) {
            r.advanced(page)
            for (row in TiaInstrumentView.rows(r.state)) {
                if (row == Row.SLOT) continue
                r.state.instField = 0; r.draw()
                val b = r.box(r.rowId(row))
                r.tap(b.left.toInt() + 14, b.top.toInt() + 4)
                assertEquals("$page $row", r.field(row), r.state.instField)
            }
        }
        assertSame(before, session.song)
        assertEquals("Fixture", session.undoLabel)

        // Listen on: its chips pick the channel.
        r.advanced(Page.VOLUME, Row.LISTEN)
        r.tap(r.controlX(Row.LISTEN, 1), r.controlY(Row.LISTEN))
        assertEquals(1, r.state.listenChannel)
        r.tap(r.controlX(Row.LISTEN, 0), r.controlY(Row.LISTEN))
        assertEquals(0, r.state.listenChannel)
        assertSame(before, session.song)

        // Waveform: a slider over AUDC 0-F, with the controller's undo label.
        r.advanced(Page.VOLUME, Row.WAVEFORM)
        for (w in listOf(0, 8, 15, 12)) {
            r.tap(r.controlX(Row.WAVEFORM, w), r.controlY(Row.WAVEFORM))
            assertEquals(w, r.sound()!!.waveform)
            assertEquals("Set waveform", session.undoLabel)
            session.undo()
            assertSame(before, session.song)
            r.draw()
        }
        // Pitch mode and the pitch envelope's mode: chips.
        r.advanced(Page.VOLUME, Row.MODE)
        r.tap(r.controlX(Row.MODE, 1), r.controlY(Row.MODE))
        assertTrue(r.sound()!!.raw)
        assertEquals("Set pitch mode", session.undoLabel)
        session.undo()
        r.advanced(Page.PITCH, Row.RELATIVE)
        r.tap(r.controlX(Row.RELATIVE, 1), r.controlY(Row.RELATIVE))
        assertTrue(r.sound()!!.relativePitch)
        assertEquals("Set pitch envelope mode", session.undoLabel)
        session.undo()
        assertSame(before, session.song)

        // Length, loop and release: sliders that make TiaEnvelopes' own edits.
        val kind = TiaEnvelopeKind.VOLUME
        val env = before.tiaInstrument(9)!!.volume
        r.advanced(Page.VOLUME, Row.LENGTH)
        r.tap(r.controlX(Row.LENGTH, 0), r.controlY(Row.LENGTH))
        assertEquals(TiaEnvelopes.withLength(kind, env, 0, kind.fallback), r.sound()!!.volume)
        assertEquals("Set volume length", session.undoLabel)
        session.undo(); r.draw()
        r.advanced(Page.VOLUME, Row.LOOP)
        for (loop in listOf(-1, 0, 8)) {
            r.tap(r.controlX(Row.LOOP, loop), r.controlY(Row.LOOP))
            assertEquals(TiaEnvelopes.withLoop(kind, env, loop), r.sound()!!.volume)
            assertEquals(loop, r.sound()!!.volume.loop)
            if (session.song !== before) { assertEquals("Set volume loop", session.undoLabel); session.undo() }
            r.draw()
        }
        r.advanced(Page.VOLUME, Row.RELEASE)
        // The slider's left end is "none"; the loop ends at step 4, so a release may sit on 5..12.
        r.tap(r.controlX(Row.RELEASE, 4), r.controlY(Row.RELEASE))
        assertEquals(-1, r.sound()!!.volume.release)
        assertEquals("Set volume release", session.undoLabel)
        session.undo(); r.draw()
        for (release in listOf(5, 12)) {
            r.tap(r.controlX(Row.RELEASE, release), r.controlY(Row.RELEASE))
            assertEquals(TiaEnvelopes.withRelease(kind, env, release), r.sound()!!.volume)
            assertEquals(release, r.sound()!!.volume.release)
            session.undo(); r.draw()
        }
        assertSame(before, session.song)
    }

    @Test
    fun aSliderDragIsOneUndoStepHeardWhileListenIsHeldAndEndsWithItsPage() {
        custom()
        val r = rig(slot = 9).advanced(Page.VOLUME, Row.WAVEFORM)
        val before = session.song
        val y = r.controlY(Row.WAVEFORM)
        r.pane.controller.press(Action.AUDITION)
        val heard = auditions.size
        assertTrue(r.down(r.controlX(Row.WAVEFORM, 2), y))
        for (w in 3..15) r.painter.move(r.controlX(Row.WAVEFORM, w), y)
        r.painter.up(0, 0)
        r.pane.controller.release(Action.AUDITION)
        assertEquals(15, r.sound()!!.waveform)
        assertTrue(auditions.size >= heard + 10)
        assertNull(r.panel.cancelTouch)
        session.undo()
        assertSame(before, session.song)
        // A drag on the length stops when another page is shown under it.
        r.advanced(Page.VOLUME, Row.LENGTH)
        val ly = r.controlY(Row.LENGTH)
        val far = r.box(r.rowId(Row.LENGTH)).right.toInt() - 8
        assertTrue(r.down(r.controlX(Row.LENGTH, 0), ly)) // the touch itself empties the envelope
        assertEquals(0, r.sound()!!.volume.values.size)
        TiaInstrumentView.showPage(r.pane.controller, Page.ARPEGGIO.ordinal)
        val shown = session.song
        r.painter.move(far, ly)
        r.painter.up(0, 0)
        assertSame(shown, session.song)
        session.undo()
        assertSame(before, session.song)
    }

    @Test
    fun aRowOfAnEmptySlotOnlyFocuses() {
        val r = rig(slot = 40).advanced(Page.VOLUME, Row.WAVEFORM)
        val before = session.song
        for (row in listOf(Row.NAME, Row.WAVEFORM, Row.MODE, Row.PRESET, Row.LENGTH, Row.LOOP, Row.RELEASE)) {
            val b = r.box(r.rowId(row))
            r.tap(b.right.toInt() - 20, b.top.toInt() + 5)
            assertEquals(r.field(row), r.state.instField)
            assertFalse("$row has no control on an empty slot", r.painter.settings.hasControl(row.ordinal))
        }
        assertSame(before, session.song)
        // Listen on is not about the sound: it works on an empty slot too.
        r.state.instField = r.field(Row.LISTEN); r.draw()
        r.tap(r.controlX(Row.LISTEN, 1), r.controlY(Row.LISTEN))
        assertEquals(1, r.state.listenChannel)
    }

    @Test
    fun thePageTabsShowTheirPagesKeepingTheCursorOnTheSameKindOfRow() {
        custom()
        val r = rig(slot = 9).advanced(Page.VOLUME, Row.LOOP)
        val before = session.song
        for (page in listOf(Page.ARPEGGIO, Page.PITCH, Page.WAVEFORMS, Page.VOLUME)) {
            r.tap(TiaCartSoundPainter.PAGE + page.ordinal)
            assertEquals(page.ordinal, r.state.envelope)
            assertEquals(Row.LOOP, TiaInstrumentView.row(r.state))
        }
        r.tap(TiaCartSoundPainter.PAGE + Page.GUIDE.ordinal)
        assertEquals(Page.GUIDE.ordinal, r.state.envelope)
        assertEquals("a row the page lacks: the page row", Row.PAGE, TiaInstrumentView.row(r.state))
        assertTrue(r.has(TiaCartSoundPainter.GUIDE))
        assertSame(before, session.song)
    }

    @Test
    fun theStepsAreDrawnWithAFingerAsOneUndoStepLikeTheOriginalPlot() {
        custom()
        for (kind in TiaEnvelopeKind.entries) {
            val page = Page.entries.first { it.envelope == kind }
            val r = rig(slot = 9).advanced(page, Row.LENGTH)
            val before = session.song
            val env = kind.of(before.tiaInstrument(9)!!)
            val plot = r.painter.steps
            assertTrue(r.painter.targets.at(plot.columnOf(0) + 1, plot.rowOf(plot.hi)) == TiaCartSoundPainter.PLOT)
            // Step 2 to the top of the scale, then across steps 3 and 4 to the bottom.
            val top = plot.hi.coerceAtMost(kind.range.last)
            val low = plot.lo.coerceAtLeast(kind.range.first)
            assertTrue(r.down(plot.columnOf(2) + 1, plot.rowOf(top)))
            assertEquals(r.field(Row.STEPS), r.state.instField)
            assertEquals(2, r.state.envStep)
            assertEquals("$kind", TiaEnvelopes.withValue(kind, env, 2, top), kind.of(r.sound()!!))
            r.painter.move(plot.columnOf(3) + 1, plot.rowOf(low))
            r.painter.move(plot.columnOf(4) + 1, plot.rowOf(low))
            r.painter.up(0, 0)
            val drawn = kind.of(r.sound()!!)
            val steps = maxOf(5, env.values.size)
            assertEquals("$kind", steps, drawn.values.size)
            assertEquals(top, drawn.values[2]); assertEquals(low, drawn.values[3]); assertEquals(low, drawn.values[4])
            assertEquals(4, r.state.envStep)
            assertEquals("Draw ${kind.label.lowercase()}", session.undoLabel)
            session.undo()
            assertSame("$kind", before, session.song)
            // Past the end the stroke adds one step at a time.
            r.draw()
            val n = env.values.size
            if (plot.columnOf(n) >= 0) {
                assertTrue(r.down(plot.columnOf(n) + plot.cell * 4, plot.rowOf(top)))
                r.painter.up(0, 0)
                assertEquals(n + 1, kind.of(r.sound()!!).values.size)
                assertEquals(top, kind.of(r.sound()!!).values[n])
                session.undo()
            }
            assertSame(before, session.song)
        }
    }

    @Test
    fun aTouchOnTheGuideMovesTheCursorToThatDivider() {
        val r = rig().advanced(Page.GUIDE, Row.PRESET)
        val before = session.song
        val b = r.box(TiaCartSoundPainter.GUIDE)
        val cell = b.width().toInt() / 32
        for (audf in listOf(0, 7, 19, 31)) {
            r.state.instField = r.field(Row.PRESET)
            r.tap(b.left.toInt() + audf * cell + cell / 2, b.centerY().toInt())
            assertEquals(audf, r.state.envStep)
            assertEquals(r.field(Row.LADDER), r.state.instField)
        }
        assertSame(before, session.song)
        // A constant waveform has no dividers to touch.
        val dc = rig(slot = 22).advanced(Page.GUIDE, Row.LADDER)
        assertEquals(0, session.song.tiaInstrument(22)!!.waveform)
        assertFalse(dc.has(TiaCartSoundPainter.GUIDE))
    }

    @Test
    fun listenButtonHoldsTheAuditionForAsLongAsItIsTouched() {
        val r = rig()
        val heard = auditions.size
        assertTrue(r.down(r.cx(CartSound.LISTEN), r.cy(CartSound.LISTEN)))
        assertTrue(r.pane.controller.auditionHeld)
        assertEquals(heard + 1, auditions.size)
        assertEquals(1, auditions.last())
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

    // ---- motion ------------------------------------------------------------------------------------------------

    @Test
    fun basicNeverAsksForAFrameAndFullSettles() {
        custom()
        val basic = rig()
        basic.frames = 0
        basic.state.instrument = 3; basic.state.instField = 3; basic.draw()
        session.setTiaWaveform(3, 4); basic.draw()
        basic.pane.controller.press(Action.AUDITION); basic.draw(); basic.now += 100; basic.draw()
        basic.pane.controller.release(Action.AUDITION)
        basic.advanced(Page.VOLUME, Row.STEPS)
        session.editTiaEnvelope(3, TiaEnvelopeKind.VOLUME, "t") { TiaEnvelopes.withValue(TiaEnvelopeKind.VOLUME, it, 0, 3) }; basic.draw()
        basic.advanced(Page.GUIDE, Row.LADDER); basic.state.envStep = 7; basic.draw()
        assertEquals("Basic draws only when something changes", 0, basic.frames)

        val full = rig(palette = Palette.CARTRIDGE)
        full.now = 10_000; full.draw()
        full.frames = 0
        full.draw()
        assertEquals("a settled Full screen is still", 0, full.frames)
        full.state.instrument = 2; full.draw() // slot bump, new description
        assertTrue(full.frames > 0)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals("every effect is over within a second", 0, full.frames)
        session.setTiaWaveform(2, 6); full.draw() // value flash
        assertTrue(full.frames > 0)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals(0, full.frames)
        // While a held sound lasts the picture shows it; one that has died away leaves it still.
        session.setTiaInstrument(2, TiaInstrument(name = "Held", volume = env(12, 10, 8, loop = 2)), "t")
        full.now += 1_000; full.draw()
        full.pane.controller.press(Action.AUDITION); full.draw()
        full.now += 5_000; full.frames = 0; full.draw()
        assertTrue("a held tone keeps the picture moving", full.frames > 0)
        full.pane.controller.release(Action.AUDITION)
        session.setTiaInstrument(2, TiaInstrument(name = "Pluck", volume = env(12, 8, 4, 0)), "t")
        full.now += 1_000; full.draw()
        full.pane.controller.press(Action.AUDITION); full.draw()
        full.now += 5_000; full.frames = 0; full.draw()
        assertEquals("a pluck that has faded leaves the picture still", 0, full.frames)
        full.pane.controller.release(Action.AUDITION)
        // The same on Advanced: a changed step flashes and settles.
        full.state.instrument = 9
        full.advanced(Page.VOLUME, Row.STEPS)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals(0, full.frames)
        session.editTiaEnvelope(9, TiaEnvelopeKind.VOLUME, "t") { TiaEnvelopes.withValue(TiaEnvelopeKind.VOLUME, it, 1, 2) }; full.draw()
        assertTrue(full.frames > 0)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals(0, full.frames)
    }

    @Test
    fun fullAtRestDrawsThePixelsOfBasic() {
        val faces = listOf<Page?>(null) + Page.entries
        for (page in faces) for (slot in listOf(1, 5, 40)) {
            fun draw(palette: Palette): RasterSurface {
                val surface = RasterSurface(1024, 768)
                var now = 0L
                val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = slot)
                if (page != null) { TiaSoundFace.panel(state).advanced = true; state.envelope = page.ordinal; state.instField = 4 }
                val pane = PaneView(EditorSession(TiaNtscSystem.demo()), state, 1f, surface, { now }, {})
                pane.palette = palette
                pane.controllerFocused = true
                pane.draw(1024, 768)
                now = 60_000L // every effect long over, and the cursor in the tight half of its blink
                surface.clear()
                pane.draw(1024, 768)
                return surface
            }
            val full = draw(Palette.CARTRIDGE)
            val basic = draw(Palette.CARTRIDGE_BASIC)
            for (y in 0 until 768) for (x in 0 until 1024) {
                if (full.image.getRGB(x, y) != basic.image.getRGB(x, y)) throw AssertionError("${page ?: "Sound"} slot $slot differs at $x,$y")
            }
        }
    }

    @Test
    fun aSettledFrameAllocatesNothingToSpeakOf() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        custom()
        val faces = listOf<Page?>(null) + Page.entries
        for ((w, h, zoom) in listOf(displays[0], displays[4])) for (slot in listOf(9, 5, 40)) for (page in faces) {
            val r = Rig(w, h, zoom, Palette.CARTRIDGE, slot)
            // On the Sound face slot 40's frame has the cursor on the strip, the others on a control.
            if (page == null) { r.state.instField = if (slot == 40) TiaSoundFace.STRIP else 3; r.draw() } else r.advanced(page, if (page.envelope == null) Row.LADDER else Row.STEPS)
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
            val where = "${r.px.w}x${r.px.h} slot $slot ${page ?: "Sound"}"
            println("tia-cart-alloc $where: $perFrame bytes a frame, ${r.surface.rects / 501} rectangles")
            assertTrue("$where allocates $perFrame bytes a frame", perFrame <= AllocationBudget.bytes)
        }
    }

    @Test
    fun theControllersOwnFrameWorkAllocatesNothingEither() {
        // The view's normalise() runs before every frame: its row lists and the empty slot's envelope are made once, not each time.
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        for (slot in listOf(1, 40)) for (page in Page.entries) {
            val r = rig(slot = slot).advanced(page, Row.LENGTH)
            repeat(300) { TiaInstrumentView.normalise(r.pane.controller) }
            // The least of three rounds: the JVM now and then charges a one-off few kilobytes of its own to the thread.
            var perCall = Long.MAX_VALUE
            repeat(3) {
                val before = bean.getThreadAllocatedBytes(thread)
                repeat(200) { TiaInstrumentView.normalise(r.pane.controller) }
                perCall = minOf(perCall, (bean.getThreadAllocatedBytes(thread) - before) / 200)
            }
            assertTrue("slot $slot $page: normalise allocates $perCall bytes", perCall <= AllocationBudget.bytes)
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
    fun aWholePaneOfEitherRegionIsDrawnInTheCartridgeLookWithNoPlatformText() {
        // What ColourThemeTest asks of every ported view: the pane's ground first, its lettering as filled rectangles.
        for (system in listOf(TiaNtscSystem, TiaPalSystem)) for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) for (advanced in listOf(false, true)) {
            val surface = Fills()
            val state = ViewState(kind = ViewKind.INSTRUMENT)
            TiaSoundFace.panel(state).advanced = advanced
            val pane = PaneView(EditorSession(system.blank()), state, 1f, surface, { 0L }, {})
            pane.palette = palette
            pane.draw(1024, 768)
            assertEquals(palette.BG, surface.colours.first())
            assertTrue(surface.colours.contains(palette.TEXT))
            assertEquals("${system.id} ${palette.id}: no platform text", 0, surface.texts)
        }
        // The other colour themes still get the original painter.
        val surface = Fills()
        val pane = PaneView(EditorSession(TiaNtscSystem.blank()), ViewState(kind = ViewKind.INSTRUMENT), 1f, surface, { 0L }, {})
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
        val faces = listOf<Page?>(null) + Page.entries
        for (page in faces) for ((width, height) in listOf(1024 to 768, 1280 to 800)) {
            fun draw(surface: Surface) {
                var now = 0L
                val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = 3)
                if (page != null) { TiaSoundFace.panel(state).advanced = true; state.envelope = page.ordinal; state.instField = 3 }
                val pane = PaneView(EditorSession(TiaNtscSystem.demo()), state, 1f, surface, { now }, {})
                pane.palette = Palette.CARTRIDGE
                pane.controllerFocused = true
                pane.draw(width, height)
                now = 60_000L
                pane.draw(width, height)
            }
            val direct = RasterSurface(width, height).also { draw(it) }
            val blit = BlitSurface(RasterSurface(width, height)).also { draw(it) }
            assertEquals("${page ?: "Sound"}: one image a frame", 2, blit.blits)
            for (y in 0 until height) for (x in 0 until width) {
                if (direct.image.getRGB(x, y) != blit.inner.image.getRGB(x, y)) throw AssertionError("${page ?: "Sound"} ${width}x$height differs at $x,$y")
            }
        }
    }
}
