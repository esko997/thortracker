package org.thortracker.system.pce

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
import org.thortracker.model.Song
import org.thortracker.system.panel.SoundFaceBinding
import org.thortracker.system.pce.PceInstrumentView.Page
import org.thortracker.system.pce.PceInstrumentView.Row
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
import kotlin.math.roundToInt
import org.thortracker.ui.cart.CartWords

/**
 * The PC Engine instrument editor in the Cartridge look: its layout on every device's canvas, its touch targets,
 * and that a touch makes the same edit as the same touch (or the same button) on the original screen.
 */
class PceCartSoundTest {
    private val session = EditorSession(PceSystem.demo())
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
    private inner class Rig(
        val width: Int = 1024, val height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL, palette: Palette = Palette.CARTRIDGE_BASIC, slot: Int = 3,
        val s: EditorSession = session,
    ) {
        val state = ViewState(kind = ViewKind.INSTRUMENT, zoom = zoom, instrument = slot, instField = 2)
        val surface = Counting(width, height)
        var now = 0L
        var frames = 0
        val pane = PaneView(s, state, 2f, surface, { now }, { frames++ }).also { it.palette = palette; it.controllerFocused = true }
        val painter = PceInstrumentView.cartPainter(pane) as PceCartSoundPainter
        val px get() = pane.px
        val bottom get() = px.h - Cart.FOOTER
        val panel get() = state.soundPanel("pce")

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
        fun advanced(page: Page? = null, row: Row? = null): Rig {
            panel.advanced = true
            if (page != null) state.envelope = maxOf(0, PceInstrumentView.pages(s.song, state).indexOf(page))
            state.instField = if (row == null) 0 else PceInstrumentView.rows(s.song, state).indexOf(row)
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
        fun sound(): PceInstrument? = s.song.pceInstrument(state.instrument)
        fun rowId(row: Row) = PceCartSoundPainter.ROW + row.ordinal
        fun field(row: Row) = PceInstrumentView.rows(s.song, state).indexOf(row)
        fun pageId(page: Page) = PceCartSoundPainter.PAGE + PceInstrumentView.pages(s.song, state).indexOf(page)

        /** Where choice [k] of Sound control [control] is, laid out as the painter lays it out. */
        fun choice(control: Int, k: Int): Pair<Int, Int> {
            val b = box(PceCartSoundPainter.CONTROL + control)
            val ins = sound() ?: defaultPceInstrument(state.instrument)
            val max = PceSoundMacros.maximum(control, s.song.pce, ins)
            val left = b.left.toInt() + 10
            val room = b.width().toInt() - 15
            val y = b.top.toInt() + 18
            val slider = control == 1 || (control == 3 && ins.kind == PceKind.SAMPLE)
            if (slider) return (left + 2 + if (max == 0) 0 else (k.toFloat() * (room - 5) / max).roundToInt()) to y
            val pitch = room / (max + 1)
            return (left + k * pitch + pitch / 2) to y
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

    private fun rig(width: Int = 1024, height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL, palette: Palette = Palette.CARTRIDGE_BASIC, slot: Int = 3, s: EditorSession = session) =
        Rig(width, height, zoom, palette, slot, s).also { it.draw() }

    private val displays = listOf(
        Triple(1024, 768, PaneZoom.NORMAL),  // Brick, 341 x 256
        Triple(1280, 800, PaneZoom.NORMAL),  // Deck, 426 x 266
        Triple(1920, 1080, PaneZoom.NORMAL), // Thor top, 480 x 270
        Triple(1240, 1080, PaneZoom.NORMAL), // Thor bottom, 413 x 360
        Triple(1280, 800, PaneZoom.SMALL),   // Deck one step out, 640 x 400
    )

    /** The demo's slots by kind: a plain tone, a noise sound, a sample sound, an empty slot. */
    private val TONE = 3
    private val NOISE = 9
    private val SEQUENCED_NOISE = 0x0B
    private val SAMPLE = 7
    private val EMPTY = 40
    private val CUSTOM = 2

    private fun overlap(a: Rect, b: Rect) = a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    private fun env(vararg values: Int, loop: Int = -1, release: Int = -1) = PceEnvelope(values.toList(), loop, release)

    /** A tone with a loop, a release and every envelope in use, in slot 2. */
    private fun custom(slot: Int = CUSTOM, s: EditorSession = session): PceInstrument {
        val ins = PceInstrument(
            name = "Fixture", wave = 6, volume = env(31, 27, 23, 19, 16, 18, 21, 18, 16, 12, 8, 4, 0, loop = 4, release = 9),
            arpeggio = env(0, 0, 4, 4, 7, 7, 12, 12, -5, -5, loop = 2), pitch = env(0, 6, 12, 24, 40, 24, 12, 0, -12, -40),
            waves = env(6, 6, 8, 8, 10, 11),
        )
        s.setPceInstrument(slot, ins, "Fixture")
        return ins
    }

    private fun pagesOf(slot: Int): List<Page?> = listOf<Page?>(null) + PceInstrumentView.pages(session.song, ViewState(instrument = slot))

    // ---- layout ------------------------------------------------------------------------------------------------

    @Test
    fun everyTargetHasItsOwnPlaceInsideTheCanvasOnEveryDevice() {
        custom()
        for ((w, h, zoom) in displays) for (slot in listOf(CUSTOM, TONE, NOISE, SEQUENCED_NOISE, SAMPLE, EMPTY)) for (page in pagesOf(slot)) {
            val r = Rig(w, h, zoom, slot = slot)
            if (page == null) { r.state.instField = 2; r.draw() } else r.advanced(page, Row.KIND)
            val where = "${r.px.w}x${r.px.h} slot $slot ${page ?: "Sound"}"
            assertEquals("$where draws only rectangles", 0, r.surface.other)
            assertEquals("$where stays inside the pane", 0, r.surface.outside)
            assertEquals("$where draws whole canvas pixels", 0, r.surface.ragged)
            assertTrue("$where draws", r.surface.rects > 200)

            val chrome = listOf(CartSound.TAB, CartSound.TAB + 1, CartSound.NAME, CartSound.PREVIOUS, CartSound.NEXT, CartSound.LISTEN) +
                (0 until r.painter.slotCount).map { CartSound.SLOT + it }
            val own = when (page) {
                null -> (0 until PceCartSoundPainter.CONTROLS).map { PceCartSoundPainter.CONTROL + it } + PceCartSoundPainter.SOURCE + PceCartSoundPainter.LEVEL
                else -> PceInstrumentView.rows(session.song, r.state).filter { it != Row.SLOT }.map { r.rowId(it) } +
                    PceInstrumentView.pages(session.song, r.state).map { r.pageId(it) } +
                    (if (page.envelope != null) listOf(PceCartSoundPainter.PLOT) else (0 until r.painter.sampleCount).map { PceCartSoundPainter.SAMPLE + r.painter.sampleScroll + it }) +
                    (if (r.painter.voiceShown) listOf(PceCartSoundPainter.SOURCE) else emptyList())
            }
            val all = chrome + own
            for (id in all) {
                val b = r.box(id)
                assertTrue("$where target $id inside the canvas: $b", b.left >= 0 && b.top >= 0 && b.right <= r.px.w && b.bottom <= r.bottom)
                assertTrue("$where target $id is big enough to touch: $b", b.width() >= 12 && b.height() >= 10)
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
                assertEquals("$where steps", page.envelope != null, r.has(PceCartSoundPainter.PLOT))
                if (page.envelope == null) assertEquals("$where shows the kit's four samples", 4, r.painter.sampleCount)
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
            // Sound: Left and Right walk the controls, which read left to right, one row after the other.
            val controls = (0 until PceCartSoundPainter.CONTROLS).map { r.box(PceCartSoundPainter.CONTROL + it) }
            for (i in 1 until controls.size) {
                assertTrue("${r.px.w}: control $i follows ${i - 1}", (controls[i].top == controls[i - 1].top && controls[i].left >= controls[i - 1].right) || controls[i].top >= controls[i - 1].bottom)
            }
            assertEquals(r.px.w >= 616, r.painter.singleRow)
            if (r.painter.singleRow) for (c in controls) assertEquals(controls[0].top, c.top)
            // The display stands over them: what the sound is made of on the left, its level on the right.
            assertTrue(r.box(PceCartSoundPainter.SOURCE).bottom <= controls[0].top)
            assertTrue(r.box(PceCartSoundPainter.LEVEL).left >= r.box(PceCartSoundPainter.SOURCE).right)
            // Advanced: Up and Down walk the faces, the slot, then the settings, which stand top to bottom.
            for (slot in listOf(TONE, NOISE, SAMPLE)) for (page in pagesOf(slot).filterNotNull()) {
                val a = Rig(w, h, zoom, slot = slot).advanced(page)
                val rows = PceInstrumentView.rows(session.song, a.state).filter { it != Row.SLOT }.map { a.box(a.rowId(it)) }
                assertTrue(a.box(CartSound.TAB).bottom <= a.box(CartSound.SLOT).top + 1)
                assertTrue(a.box(CartSound.SLOT).bottom <= rows[0].top)
                for (i in 1 until rows.size) assertTrue(rows[i].top >= rows[i - 1].bottom)
                // Left and Right walk the steps and the pages, which stand left to right on the display.
                val tabs = PceInstrumentView.pages(session.song, a.state).map { a.box(a.pageId(it)) }
                for (i in 1 until tabs.size) assertTrue(tabs[i].left >= tabs[i - 1].right)
                assertTrue(tabs[0].left >= rows[0].right)
                if (page.envelope != null) {
                    assertTrue(a.box(PceCartSoundPainter.PLOT).left >= rows[0].right)
                    assertTrue(a.painter.steps.columnOf(1) > a.painter.steps.columnOf(0))
                } else {
                    // The sample list runs top to bottom, though Left and Right walk it: see the report.
                    assertTrue(a.box(PceCartSoundPainter.SAMPLE + 1).top >= a.box(PceCartSoundPainter.SAMPLE).bottom)
                }
            }
        }
    }

    @Test
    fun extraRoomGoesToTheDisplay() {
        val small = rig()
        val large = rig(1280, 800, PaneZoom.SMALL)
        // Sound: a control keeps its height; the display above the controls takes the rest.
        assertEquals(small.box(PceCartSoundPainter.CONTROL).height(), large.box(PceCartSoundPainter.CONTROL).height())
        assertTrue(large.box(PceCartSoundPainter.SOURCE).height() - small.box(PceCartSoundPainter.SOURCE).height() > 150)
        assertTrue(large.box(PceCartSoundPainter.SOURCE).width() - small.box(PceCartSoundPainter.SOURCE).width() > 200)
        // The wave is drawn a whole number of rows a level: two on the smallest canvas, cells with digits under them on a tall one.
        assertEquals(64, small.painter.wave.rows)
        assertFalse(small.painter.wave.lattice)
        assertTrue(large.painter.wave.lattice)
        assertTrue(large.painter.wave.rows >= 5 * 32)
        // Advanced: the list stays a list's width; the display grows both ways.
        small.advanced(Page.VOLUME); large.advanced(Page.VOLUME)
        val row = small.rowId(Row.KIND)
        assertTrue(large.box(row).width() - small.box(row).width() <= 80)
        assertTrue(large.box(PceCartSoundPainter.PLOT).width() - small.box(PceCartSoundPainter.PLOT).width() > 150)
        assertTrue(large.box(PceCartSoundPainter.PLOT).height() - small.box(PceCartSoundPainter.PLOT).height() > 100)
        // A wide list shows its controls beside the labels; the smallest only the focused row's.
        assertTrue(large.painter.settings.inline)
        assertFalse(small.painter.settings.inline)
        // A tall canvas pictures the sound under the list too; the smallest has no room for it.
        assertTrue(large.painter.voiceShown)
        assertFalse(small.painter.voiceShown)
        // The Sample page: a taller recording, and more of the list.
        val a = rig(slot = SAMPLE).advanced(Page.SAMPLE)
        val b = rig(1240, 1080, slot = SAMPLE).advanced(Page.SAMPLE)
        assertTrue(b.painter.pageShownRecording.width > a.painter.pageShownRecording.width)
        assertEquals(4, a.painter.sampleCount)
    }

    @Test
    fun theStripShowsARunOfTheSixtyFourSlotsThatFollowsTheSelection() {
        val r = rig(slot = 1)
        // The caps at the strip's ends make room for L1 and R1 as well as the arrows: one slot fewer than before.
        assertEquals(13, r.painter.slotCount)
        assertEquals(0, r.painter.slotScroll)
        for (slot in listOf(1, 14, 15, 40, 64, 63, 51, 50, 2, 1)) {
            r.state.instrument = slot
            r.draw()
            val first = r.painter.slotScroll + 1
            assertTrue("slot $slot on the strip (from $first)", slot >= first && slot < first + r.painter.slotCount)
            assertTrue(first >= 1 && first + r.painter.slotCount - 1 <= PceSystem.SLOTS)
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
        val clear = r.pane.controller.k(Action.CLEAR)
        val editLr = r.pane.controller.editLr()
        fun letters(text: String) { for (ch in text) assertTrue("no glyph for '$ch' in \"$text\"", CartFont.has(ch)) }
        fun check(text: String) {
            assertTrue("\"$text\" is a sentence", text.isNotEmpty() && text.first().isUpperCase() && text.endsWith("."))
            letters(text)
            assertTrue("\"$text\" fits two lines", chrome.descriptionLines(r.px, text) <= 2)
        }
        val w = PceCartSoundWords
        for (text in listOf(CartWords.MODE, CartWords.NAME, w.SAMPLE_NAME, CartWords.LISTEN, w.LISTEN_NOISE, w.LISTEN_LFO_SOURCE, w.LISTEN_LFO_TARGET, w.NO_WAVES, w.NO_SAMPLES, w.SAMPLE_PAGE)) check(text)
        check(CartWords.slot(edit)); check(CartWords.emptySlot(edit)); check(CartWords.preset(editLr, edit))
        val demo = PceSystem.demo().pce
        val long = PceSample("A sixteen name!!", List(PceSample.MAX_FRAMES) { 16 })
        val sounds = listOf(demo, demo.copy(waves = emptyList()), demo.copy(samples = emptyList()), demo.copy(samples = demo.samples + long, lfoControl = 3, timerReload = 127))
        val patches = PcePresets.ALL.map { it.instrument } + demo.instruments.filterNotNull() + PceKind.entries.flatMap { k ->
            listOf(
                PceInstrument(kind = k), PceInstrument(kind = k, wave = 63, sample = 63, loop = true, loopStart = 65534, root = 95),
                PceInstrument(kind = k, sample = 4, loop = true, loopStart = 65000, pitchRelative = true, volume = env(31, 8, 0, loop = 0, release = 2),
                    arpeggio = env(0, 12, release = 1), pitch = env(1, 2, 3, loop = 1), waves = env(1, 2)),
            )
        }
        for (rate in listOf(55, 6991)) { check(w.root(rate)); check(w.add(edit, rate)); for (k in PceKind.entries) check(w.kind(k, rate)) }
        for (sound in sounds) for (ins in patches) {
            for (i in 0 until PceCartSoundPainter.CONTROLS) check(w.control(i, sound, ins))
            check(w.wave(sound, ins, edit))
            check(w.sample(sound, ins, "9.37 s"))
            check(w.sampleLoop(ins)); check(w.loopStart(ins, 65535)); check(w.loopStart(ins, 0))
            check(w.samples(sound, edit, clear)); check(w.relative(ins))
            for (lfo in listOf(false, true)) for (ch in 0..5) check(w.listen(ins, ch, lfo))
            for (kind in PceEnvelopeKind.entries) {
                check(w.envelope(kind, ins.kind))
                check(w.loop(kind.of(ins)))
                check(w.release(ins, kind, kind.of(ins)))
                for (n in listOf(0, 1, 8, 255)) check(w.length(kind, n, n * 1000 / 60))
            }
        }
        for (list in listOf(w.KIND, w.CONTOUR, w.MOTION, w.NOISE_MOTION, w.REPEAT, w.REPEAT_CHIP, w.CHANNEL, w.CHANNEL_CHIP, w.NOISE_CHANNEL_CHIP,
            w.PAGE, w.PAGE_SHORT, w.PITCH_MODE, w.ON_OFF, w.ROW)) for (word in list) letters(word)
        for (i in 0 until PceCartSoundPainter.CONTROLS) for (k in 0..2) for (short in listOf(false, true)) letters(w.control(i, k, short))
        letters("32 × 5 BITS · KIT OR .WAV… — ↻ ADVANCED > SAMPLE > ADD")
        for (page in Page.entries) assertTrue(w.PAGE[page.ordinal].startsWith(page.label.uppercase().take(4)))
    }

    // ---- the chip's pictures -----------------------------------------------------------------------------------

    @Test
    fun everyWindowOfAScreenSharesOneScaleOfThirtyTwoLevels() {
        for ((w, h, zoom) in displays) for (slot in listOf(TONE, NOISE, SAMPLE, EMPTY)) {
            val r = Rig(w, h, zoom, slot = slot)
            r.draw()
            val where = "${r.px.w}x${r.px.h} slot $slot"
            val m = r.painter.scale
            val l = r.painter.levelScale
            assertEquals("$where: the level stands on the rows of the window beside it", m.y, l.y)
            assertEquals(where, m.rows, l.rows)
            assertEquals("$where: a whole number of rows a level", 0, m.rows % 32)
            for (level in 1..31) assertEquals("$where level $level", m.rows / 32, m.top(level - 1) - m.top(level))
            val source = r.box(PceCartSoundPainter.SOURCE)
            assertTrue("$where: the field is inside its window", m.x > source.left && m.x + m.width < source.right && m.y > source.top && m.floor < source.bottom)
            val window = r.box(PceCartSoundPainter.LEVEL)
            assertTrue(where, l.x > window.left && l.x + l.width < window.right)
            if (slot == TONE || slot == EMPTY) {
                // The wave window is the Wave view's own drawing, and the scale beside it is laid on its rows.
                assertEquals(where, r.painter.wave.gridY, m.y)
                assertEquals(where, r.painter.wave.rows, m.rows)
                for (level in 0..31) assertEquals(where, r.painter.wave.top(level), m.top(level))
            }
        }
    }

    @Test
    fun aRecordingIsCutIntoColumnsOnceAndKept() {
        val r = rig(slot = SAMPLE)
        val shown = r.painter.shownRecording
        val data = session.song.pce.samples[session.song.pceInstrument(SAMPLE)!!.sample].data
        assertEquals(r.painter.scale.width, shown.width)
        val builds = shown.builds
        repeat(50) { r.draw() }
        assertEquals("a frame that changes nothing never reads the sample", builds, shown.builds)
        // Every column holds the lowest and the highest frame of its share of the sample, which runs on to the
        // first frame of the next column's: the trace has no gaps.
        for (k in 0 until shown.width) {
            val a = (k.toLong() * data.size / shown.width).toInt()
            val b = minOf(((k + 1).toLong() * data.size / shown.width).toInt(), data.size - 1)
            assertEquals("column $k", data.subList(a, b + 1).min(), shown.low(k))
            assertEquals("column $k", data.subList(a, b + 1).max(), shown.high(k))
            if (k > 0) assertTrue("column $k meets the one before", shown.low(k) <= shown.high(k - 1) && shown.high(k) >= shown.low(k - 1))
        }
        assertEquals(0, shown.offsetOf(0, data.size))
        assertEquals(shown.width - 1, shown.offsetOf(data.size - 1, data.size))
        // Another sample, or the same one changed, is read again; so is another width.
        session.editPceInstrument(SAMPLE, "t") { it.copy(sample = 3) }; r.draw()
        assertEquals(builds + 1, shown.builds)
        session.editPceInstrument(SAMPLE, "t") { it.copy(root = 50) }; r.draw()
        assertEquals("an edit that leaves the frames alone does not", builds + 1, shown.builds)
        // The Sample page keeps its own, of the sample the list's cursor is on.
        r.advanced(Page.SAMPLE, Row.SAMPLES)
        val page = r.painter.pageShownRecording
        val pageBuilds = page.builds
        repeat(20) { r.draw() }
        assertEquals(pageBuilds, page.builds)
        r.state.dpcmSample = 1; r.draw()
        assertEquals(pageBuilds + 1, page.builds)
        // A short sample is stretched over the room, a long one cut down to it.
        val one = PceCartRecording()
        one.fit(listOf(3, 20), 10)
        assertEquals(10, one.width)
        assertEquals(3, one.low(0)); assertEquals(3, one.high(3)); assertEquals(20, one.low(5)); assertEquals(20, one.high(9))
        assertEquals("the column where the two frames meet joins them", 3, one.low(4)); assertEquals(20, one.high(4))
        one.fit(List(1000) { if (it == 550) 31 else if (it == 551) 0 else 16 }, 10)
        assertEquals(31, one.high(5)); assertEquals(0, one.low(5)); assertEquals(16, one.high(4)); assertEquals(16, one.low(6))
        one.fit(emptyList(), 10)
        assertEquals(0, one.width)
    }

    @Test
    fun theNoisePictureIsTheGeneratorsOwnKindOfSignal() {
        // High and low about equally often, and never a short loop.
        val bits = (0 until 2048).map { PceCartSoundScreen.noise(it) }
        assertTrue(bits.count { it } in 900..1150)
        for (period in 1..64) assertTrue("repeats every $period", (0 until 512).any { bits[it] != bits[it + period] })
        // The faster the clock, the narrower a step is drawn.
        assertEquals(1, PceCartSoundScreen.noiseStep(31, 12))
        assertEquals(12, PceCartSoundScreen.noiseStep(0, 12))
        for (rate in 1..31) assertTrue(PceCartSoundScreen.noiseStep(rate, 12) <= PceCartSoundScreen.noiseStep(rate - 1, 12))
    }

    /** Every rectangle that reaches the platform, in canvas pixels; the last one over a pixel is what shows there. */
    private class Rects : Surface {
        class R(val x: Int, val y: Int, val w: Int, val h: Int, val colour: Int)
        val all = ArrayList<R>()
        var scale = 1
        override fun fillRect(l: Float, t: Float, r: Float, b: Float, color: Int) {
            all += R((l / scale).toInt(), (t / scale).toInt(), ((r - l) / scale).toInt(), ((b - t) / scale).toInt(), color)
        }
        override fun fillRound(l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) {}
        override fun strokeRect(l: Float, t: Float, r: Float, b: Float, color: Int, width: Float, radius: Float) {}
        override fun line(x0: Float, y0: Float, x1: Float, y1: Float, color: Int, width: Float) {}
        override fun fillCircle(cx: Float, cy: Float, radius: Float, color: Int) {}
        override fun strokeCircle(cx: Float, cy: Float, radius: Float, color: Int, width: Float) {}
        override fun polyline(xs: FloatArray, ys: FloatArray, count: Int, color: Int, width: Float) {}
        override fun text(s: String, x: Float, top: Float, h: Float, color: Int, face: Face, bold: Boolean, size: Float, align: Align) {}
        override fun textWidth(s: String, face: Face, bold: Boolean, size: Float) = s.length * size / 2
        fun at(x: Int, y: Int): Int = all.last { x >= it.x && x < it.x + it.w && y >= it.y && y < it.y + it.h }.colour
    }

    @Test
    fun theVolumeStepsAreALevelMeterAndTheOtherEnvelopesOneColourEach() {
        session.setPceInstrument(CUSTOM, PceInstrument(name = "Meter", volume = env(31, 20, 12, 4, 0, 9), arpeggio = env(5, -3)), "t")
        val surface = Rects()
        val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = CUSTOM, envStep = 5)
        state.soundPanel("pce").advanced = true
        state.instField = PceInstrumentView.rows(session.song, state).indexOf(Row.KIND)
        val pane = PaneView(session, state, 2f, surface, { 0L }, {}).also { it.palette = Palette.CARTRIDGE_BASIC }
        val painter = PceInstrumentView.cartPainter(pane) as PceCartSoundPainter
        fun draw() {
            surface.all.clear()
            pane.motion.beginFrame()
            pane.px.begin(1024, 768, PaneZoom.NORMAL, full = false, nowMs = 0)
            surface.scale = pane.px.k
            pane.controller.normalise()
            state.envStep = 5
            painter.draw(pane.px, pane.px.h - Cart.FOOTER)
        }
        draw()
        val plot = painter.steps
        val look = PceCartWavePainter.LOOK
        val bands = PceCartSoundScreen.BANDS
        assertEquals(4, bands.size)
        // The full bar: a white top, and under it every value's row in the colour of the quarter of the range it is in.
        val full = plot.columnOf(0) + 1
        assertEquals(look.ink, surface.at(full, plot.rowOf(31)))
        for (v in 0..30) assertEquals("the row of volume $v", bands[v / 8], surface.at(full, plot.rowOf(v)))
        // A lower bar is lit as far as it reaches, and the field shows above it.
        val twenty = plot.columnOf(1) + 1
        assertEquals(look.ink, surface.at(twenty, plot.rowOf(20)))
        assertEquals(bands[2], surface.at(twenty, plot.rowOf(19)))
        assertEquals(bands[0], surface.at(twenty, plot.rowOf(3)))
        assertEquals(look.cell, surface.at(twenty, plot.rowOf(22)))
        assertEquals("a silent step is only its top", look.ink, surface.at(plot.columnOf(4) + 1, plot.rowOf(0)))
        // The arpeggio stands on zero in one colour, whichever way it points.
        state.envelope = 1
        draw()
        val one = PceCartSoundScreen.PLOT[PceEnvelopeKind.ARPEGGIO.ordinal]
        assertNull(one.bands)
        assertEquals(one.bar, surface.at(plot.columnOf(0) + 1, plot.rowOf(3)))
        assertEquals(one.bar, surface.at(plot.columnOf(1) + 1, plot.rowOf(-1)))
        assertEquals(look.ink, surface.at(plot.columnOf(0) + 1, plot.rowOf(5)))
    }

    @Test
    fun theWaveWindowFollowsAWaveSequenceWhileItIsHeardInFullOnly() {
        // Slot 1 steps through pulse 25 %, square and pulse 12.5 %, three ticks each: sample 12 is high only in the square.
        val seq = session.song.pceInstrument(1)!!.waves
        assertEquals(listOf(4, 4, 4, 3, 3, 3), seq.values.take(6))
        for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) {
            val surface = Rects()
            var now = 10_000L
            val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = 1, instField = 3)
            val pane = PaneView(session, state, 2f, surface, { now }, {}).also { it.palette = palette }
            val painter = PceInstrumentView.cartPainter(pane) as PceCartSoundPainter
            fun draw() {
                surface.all.clear()
                pane.motion.beginFrame()
                pane.px.begin(1024, 768, PaneZoom.NORMAL, full = !palette.basic, nowMs = now)
                surface.scale = pane.px.k
                pane.controller.normalise()
                painter.draw(pane.px, pane.px.h - Cart.FOOTER)
            }
            draw()
            val look = PceCartWavePainter.LOOK
            val x = painter.wave.columnOf(12)
            val y = painter.wave.rowOf(31)
            assertEquals("at rest: the first step's wave", look.cell, surface.at(x, y))
            assertEquals(look.ink, surface.at(painter.wave.columnOf(3), y))
            pane.controller.press(Action.AUDITION)
            draw()
            now += 60 // tick 3: the square
            draw()
            assertEquals(palette.id, if (palette.basic) look.cell else look.ink, surface.at(x, y))
            now += 60 // tick 7: the pulse again
            draw()
            assertEquals(palette.id, look.cell, surface.at(x, y))
            pane.controller.release(Action.AUDITION)
            draw()
            assertEquals(look.cell, surface.at(x, y))
        }
    }

    @Test
    fun theSamplePageSharesItsRowsBetweenTheRecordingAndTheList() {
        // Four samples: the recording takes what four lines leave, a whole number of rows a level.
        val small = rig(slot = SAMPLE).advanced(Page.SAMPLE, Row.SAMPLES)
        assertEquals(64, small.painter.pageScale.rows)
        assertEquals(4, small.painter.sampleCount)
        val tall = rig(1240, 1080, slot = SAMPLE).advanced(Page.SAMPLE, Row.SAMPLES)
        assertTrue(tall.painter.pageScale.rows >= 5 * 32)
        assertEquals(4, tall.painter.sampleCount)
        // Many samples: up to eight keep a line where that leaves the recording two rows a level, else four do.
        val demo = PceSystem.demo()
        val many = EditorSession(demo.copy(sound = demo.pce.copy(samples = demo.pce.samples + List(14) { PceSample("Take $it", List(40 + it) { v -> v % 32 }) })))
        val a = rig(slot = SAMPLE, s = many).advanced(Page.SAMPLE, Row.SAMPLES)
        assertEquals(64, a.painter.pageScale.rows)
        assertEquals(4, a.painter.sampleCount)
        val b = rig(1240, 1080, slot = SAMPLE, s = many).advanced(Page.SAMPLE, Row.SAMPLES)
        assertTrue(b.painter.pageScale.rows >= 4 * 32)
        assertTrue(b.painter.sampleCount >= 8)
        // The list scrolls to keep its cursor in view, and a touch picks the sample drawn there.
        for (at in listOf(0, 17, 9, 3, 16)) {
            a.state.dpcmSample = at; a.draw()
            assertTrue("sample $at shows", at >= a.painter.sampleScroll && at < a.painter.sampleScroll + a.painter.sampleCount)
            assertTrue(a.has(PceCartSoundPainter.SAMPLE + at))
        }
        val first = a.painter.sampleScroll
        a.tap(PceCartSoundPainter.SAMPLE + first + 1)
        assertEquals(first + 1, a.state.dpcmSample)
        assertEquals("the list stays put for a sample already in view", first, a.painter.sampleScroll)
        assertFalse(a.has(PceCartSoundPainter.SAMPLE + first + a.painter.sampleCount))
        // A short sample is stretched over the same room a long one is cut down to.
        assertEquals(small.painter.pageShownRecording.width, a.painter.pageShownRecording.width)
    }

    @Test
    fun aWideListNamesTheKindInFullBesideItsPictures() {
        val r = rig(1280, 800, PaneZoom.SMALL, slot = SAMPLE).advanced(Page.VOLUME, Row.LENGTH)
        assertTrue(r.painter.settings.inline)
        val id = Row.KIND.ordinal
        val b = r.box(r.rowId(Row.KIND))
        val y = b.top.toInt() + b.height().toInt() / 2
        val chips = (b.left.toInt() until b.right.toInt()).filter { r.painter.settings.controlAt(id, it, y) }
        assertTrue(chips.isNotEmpty())
        assertEquals(listOf(0, 1, 2), chips.map { r.painter.settings.valueAt(id, it) }.distinct())
        // The longest kind's name fits between the last picture and the row's end.
        assertTrue(b.right.toInt() - chips.last() > CartFont.width("SAMPLE") + 6)
        // In a narrow list the focused row shows the three pictures under its heading.
        val small = rig(slot = SAMPLE).advanced(Page.VOLUME, Row.KIND)
        assertFalse(small.painter.settings.inline)
        assertEquals(1, small.painter.settings.valueAt(id, small.controlX(Row.KIND, 1)))
    }

    // ---- touch -------------------------------------------------------------------------------------------------

    @Test
    fun pageTabsSwitchFacesWithoutTouchingThePatch() {
        val r = rig()
        val before = session.song
        r.tap(CartSound.TAB + 1)
        assertTrue(r.panel.advanced)
        assertTrue(r.has(PceCartSoundPainter.PLOT))
        r.tap(CartSound.TAB)
        assertFalse(r.panel.advanced)
        assertTrue(r.has(PceCartSoundPainter.CONTROL))
        assertSame(before, session.song)
        assertFalse(session.canUndo)
    }

    @Test
    fun slotsAndTheStepCapsSelectAndPublishLikeTheOriginalBank() {
        val r = rig(slot = 1)
        r.state.instField = 4
        r.tap(CartSound.SLOT + 2)
        assertEquals(3, r.state.instrument)
        assertEquals(3, session.selection.instrument)
        assertEquals("Sound keeps its focused control", 4, r.state.instField)
        r.tap(CartSound.NEXT)
        assertEquals(4, r.state.instrument)
        r.tap(CartSound.PREVIOUS); r.tap(CartSound.PREVIOUS); r.tap(CartSound.PREVIOUS); r.tap(CartSound.PREVIOUS)
        assertEquals(1, r.state.instrument)
        // As when the buttons step there, Listen moves to the channel the slot plays on most.
        r.tap(CartSound.SLOT + 8)
        assertEquals(9, r.state.instrument)
        assertTrue("a noise sound's channel", r.state.listenChannel in PceRules.NOISE_CHANNELS)
        // Advanced: choosing a slot focuses the slot row; the caps step as Left and Right do from a setting.
        r.advanced(Page.VOLUME, Row.LENGTH)
        r.tap(CartSound.SLOT + 6)
        assertEquals(7, r.state.instrument)
        assertEquals(0, r.state.instField)
        assertEquals(7, session.selection.instrument)
        r.state.instField = r.field(Row.KIND); r.draw()
        r.tap(CartSound.NEXT)
        assertEquals(8, r.state.instrument)
        assertEquals("the cursor stays on its row", Row.KIND, PceInstrumentView.row(session.song, r.state))
        assertEquals(8, session.selection.instrument)
        assertFalse(session.canUndo)
    }

    /** A frontend that keeps the popups' requests instead of showing them. */
    private class Menus : MenuContext {
        var title = ""
        var initial = ""
        var entries = emptyList<String>()
        var accept: ((String) -> Unit)? = null
        override fun menu(title: String, entries: List<Pair<String, () -> Unit>>, selected: Int) { this.title = title; this.entries = entries.map { it.first } }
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
        assertEquals(before.pceInstrument(TONE)!!.name, menus.initial)
        menus.accept!!("Renamed")
        assertEquals("Renamed", session.song.pceInstrument(TONE)!!.name)
        assertEquals("Rename sound", session.undoLabel)
        session.undo()
        assertSame(before, session.song)
        // A rename that arrives after the slot changed lands nowhere, as on the original.
        r.tap(CartSound.NAME)
        r.tap(CartSound.NEXT)
        menus.accept!!("Too late")
        assertSame(before, session.song)
        // An empty slot has no name to change.
        val empty = rig(slot = EMPTY)
        menus.accept = null
        empty.tap(CartSound.NAME)
        assertNull(menus.accept)
        assertSame(before, session.song)

        val a = rig().advanced(Page.VOLUME, Row.LENGTH)
        a.tap(CartSound.NAME)
        assertEquals(a.field(Row.NAME), a.state.instField)
        assertNull("Advanced edits the name in place", menus.accept)
        a.state.instField = a.field(Row.LOOP); a.draw()
        a.tap(a.rowId(Row.NAME))
        assertEquals(a.field(Row.NAME), a.state.instField)
        assertSame(before, session.song)
    }

    /** The song after the original Sound face sets [control] of [slot] to [k] on a fresh copy of the demo. */
    private fun original(slot: Int, control: Int, k: Int, prepare: (EditorSession) -> Unit = {}): Pair<PceInstrument?, Int> {
        val twin = EditorSession(PceSystem.demo())
        prepare(twin)
        val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = slot, instField = control + 2)
        val pane = PaneView(twin, state, 2f, Counting(1024, 768), { 0L }, {})
        PceSoundFace.set(pane.controller, control, k)
        return twin.song.pceInstrument(slot) to state.listenChannel
    }

    @Test
    fun soundControlsMakeTheSameEditAsTheOriginalScreenAndUndoAsOneStep() {
        for (slot in listOf(TONE, NOISE, SAMPLE)) for (control in 0 until PceCartSoundPainter.CONTROLS) {
            val max = PceSoundMacros.maximum(control, session.song.pce, session.song.pceInstrument(slot)!!)
            for (k in (0..max).filter { it < 6 || it == max || it % 7 == 0 }) {
                val r = rig(slot = slot)
                val before = session.song
                val old = r.sound()!!
                val (expected, channel) = original(slot, control, k)
                val (x, y) = r.choice(control, k)
                r.tap(x, y)
                val where = "slot $slot control $control choice $k"
                assertEquals(where, control + 2, r.state.instField)
                assertEquals(where, expected, r.sound())
                if (control == 5) assertEquals(where, channel, r.state.listenChannel)
                else if (expected != old) {
                    assertEquals(where, k, PceSoundMacros.value(control, r.sound()!!))
                    assertEquals(where, "Shape PCE sound", session.undoLabel)
                    assertEquals("$where selects the slot for entry", slot, session.selection.instrument)
                    session.undo()
                }
                assertSame(where, before, session.song)
            }
        }
    }

    @Test
    fun draggingAcrossASoundControlIsOneUndoStepAndIsHeardWhileListenIsHeld() {
        val r = rig()
        val before = session.song
        val (x0, y) = r.choice(1, 0)
        val (x11, _) = r.choice(1, 11)
        r.pane.controller.press(Action.AUDITION)
        val heard = auditions.size
        assertTrue(r.down(x0, y))
        assertNotNull(r.panel.cancelTouch)
        assertEquals(0, r.sound()!!.wave)
        r.painter.move((x0 + x11) / 2, y)
        r.painter.move(x11 + 60, y) // past the end: the last wave
        r.painter.up(x11 + 60, y)
        r.pane.controller.release(Action.AUDITION)
        assertEquals(11, r.sound()!!.wave)
        assertTrue("each change is heard", auditions.size >= heard + 2)
        assertNull(r.panel.cancelTouch)
        session.undo()
        assertSame(before, session.song)
        // Every wave of the song can be reached on the smallest canvas, one column a wave or more.
        r.draw()
        for (wave in session.song.pce.waves.indices) {
            val (x, yy) = r.choice(1, wave)
            assertTrue(r.down(x, yy)); r.painter.up(x, yy)
            assertEquals(wave, r.sound()!!.wave)
            if (session.song !== before) session.undo()
            r.draw()
        }
        // Sliding back to where the drag began restores the sound exactly, as the original's drag does.
        val (c0, cy) = r.choice(2, 1)
        val (c3, _) = r.choice(2, 3)
        assertTrue(r.down(c3, cy)); r.painter.move(c0, cy)
        assertEquals(1, PceSoundMacros.value(2, r.sound()!!))
        r.painter.move(-40, cy)
        assertEquals("before the first choice: the first", 0, PceSoundMacros.value(2, r.sound()!!))
        r.painter.up(0, 0)
        session.undo()
        assertSame(before, session.song)
    }

    @Test
    fun aControlTheSoundDoesNotOfferOnlyFocusesAndAnEmptySlotIsMadeByTheFirstTouch() {
        custom()
        val before = session.song
        val r = rig(slot = CUSTOM) // its wave sequence owns Wave
        assertFalse(PceSoundMacros.enabled(1, session.song.pce, r.sound()!!))
        r.tap(r.cx(PceCartSoundPainter.CONTROL + 1), r.cy(PceCartSoundPainter.CONTROL + 1))
        assertEquals(3, r.state.instField)
        assertSame(before, session.song)
        // Repeat belongs to samples.
        r.tap(r.cx(PceCartSoundPainter.CONTROL + 4), r.cy(PceCartSoundPainter.CONTROL + 4) + 6)
        assertEquals(6, r.state.instField)
        assertSame(before, session.song)

        val empty = rig(slot = EMPTY)
        assertNull(empty.sound())
        val (ex, ey) = empty.choice(2, 0) // the choice the would-be sound already shows
        empty.tap(ex, ey)
        assertEquals(defaultPceInstrument(EMPTY), empty.sound())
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
        val (x0, y) = r.choice(2, 0)
        val (x3, _) = r.choice(2, 3)
        assertTrue(r.down(x0, y))
        val dragged = session.song
        PceSoundFace.moveSlot(r.pane.controller, 1)
        assertNull("moving on ends the touch", r.panel.cancelTouch)
        r.painter.move(x3, y)
        r.painter.up(0, 0)
        assertSame(dragged, session.song)
        r.state.instrument = 2; r.draw()
        assertTrue(r.down(x0, y))
        session.setPceInstrument(2, session.song.pceInstrument(2)!!.copy(root = 40), "Replaced")
        val replaced = session.song
        r.painter.move(x3, y)
        r.painter.up(0, 0)
        assertSame(replaced, session.song)
        // Switching faces mid-drag ends it too.
        r.draw()
        assertTrue(r.down(x0, y))
        PceSoundFace.mode(r.pane.controller, true)
        val switched = session.song
        r.painter.move(x3, y)
        assertSame(switched, session.song)
        r.painter.up(0, 0)
        // A drag across Source changes the kind once: the screen under the finger is another one after that.
        PceSoundFace.mode(r.pane.controller, false)
        r.state.instrument = 5; r.draw()
        val (s0, sy) = r.choice(0, 0)
        val (s2, _) = r.choice(0, 2)
        assertTrue(r.down(s2, sy))
        assertEquals(PceKind.SAMPLE, r.sound()!!.kind)
        val sampled = session.song
        r.painter.move(s0, sy)
        r.painter.up(s0, sy)
        assertSame(sampled, session.song)
    }

    @Test
    fun theDisplaysWindowsFindTheControlsThatChangeThem() {
        val r = rig()
        val before = session.song
        r.state.instField = 7
        r.tap(PceCartSoundPainter.SOURCE)
        assertEquals("the wave window: the Wave control", 3, r.state.instField)
        r.tap(PceCartSoundPainter.LEVEL)
        assertEquals("the level window: the Contour control", 4, r.state.instField)
        // Under the Advanced list the picture leads to the row that picks it.
        val a = rig(1280, 800, PaneZoom.SMALL).advanced(Page.VOLUME, Row.LENGTH)
        a.tap(PceCartSoundPainter.SOURCE)
        assertEquals(Row.WAVE, PceInstrumentView.row(session.song, a.state))
        assertSame(before, session.song)
    }

    @Test
    fun advancedRowsFocusOnATouchAndTheirControlsMakeTheControllersEdits() {
        custom()
        val before = session.song
        // A touch on a row moves the cursor there and nothing else, as on the original list.
        for (slot in listOf(CUSTOM, NOISE, SAMPLE)) for (page in pagesOf(slot).filterNotNull()) {
            val r = rig(slot = slot).advanced(page)
            for (row in PceInstrumentView.rows(session.song, r.state)) {
                if (row == Row.SLOT || row == Row.ADD) continue
                r.state.instField = 0; r.draw()
                val b = r.box(r.rowId(row))
                r.tap(b.left.toInt() + 14, b.top.toInt() + 4)
                assertEquals("slot $slot $page $row", r.field(row), r.state.instField)
            }
        }
        assertSame(before, session.song)
        assertEquals("Fixture", session.undoLabel)

        val r = rig(slot = CUSTOM).advanced(Page.VOLUME, Row.LISTEN)
        // Listen on: its chips pick the channel.
        r.tap(r.controlX(Row.LISTEN, 4), r.controlY(Row.LISTEN))
        assertEquals(4, r.state.listenChannel)
        r.tap(r.controlX(Row.LISTEN, 0), r.controlY(Row.LISTEN))
        assertEquals(0, r.state.listenChannel)
        assertSame(before, session.song)

        // Wave: a slider over the song's waves, with the controller's undo label; a following Wave view is pointed at it.
        r.advanced(Page.VOLUME, Row.WAVE)
        for (wave in listOf(0, 5, 11, 3)) {
            r.tap(r.controlX(Row.WAVE, wave), r.controlY(Row.WAVE))
            assertEquals(wave, r.sound()!!.wave)
            assertEquals("Set wave", session.undoLabel)
            assertEquals(wave, session.selection.wave)
            session.undo()
            assertSame(before, session.song)
            r.draw()
        }
        // The pitch envelope's mode: chips.
        r.advanced(Page.PITCH, Row.MODE)
        r.tap(r.controlX(Row.MODE, 1), r.controlY(Row.MODE))
        assertTrue(r.sound()!!.pitchRelative)
        assertEquals("Set pitch mode", session.undoLabel)
        session.undo()
        assertSame(before, session.song)

        // Length, loop and release: sliders that make PceEnvelopes' own edits.
        val kind = PceEnvelopeKind.VOLUME
        val range = PceEnvelope.VOLUME
        val e = before.pceInstrument(CUSTOM)!!.volume
        r.advanced(Page.VOLUME, Row.LENGTH)
        r.tap(r.controlX(Row.LENGTH, 0), r.controlY(Row.LENGTH))
        assertEquals(PceEnvelopes.withLength(kind, e, 0, range, kind.fallback), r.sound()!!.volume)
        assertEquals("Set volume length", session.undoLabel)
        session.undo(); r.draw()
        r.advanced(Page.VOLUME, Row.LOOP)
        for (loop in listOf(-1, 0, 8)) {
            r.tap(r.controlX(Row.LOOP, loop), r.controlY(Row.LOOP))
            assertEquals(PceEnvelopes.withLoop(kind, e, loop, range), r.sound()!!.volume)
            assertEquals(loop, r.sound()!!.volume.loop)
            if (session.song !== before) { assertEquals("Set volume loop", session.undoLabel); session.undo() }
            r.draw()
        }
        r.advanced(Page.VOLUME, Row.RELEASE)
        // The slider's left end is "none"; the loop starts at step 4, so a release may sit on 5..12.
        r.tap(r.controlX(Row.RELEASE, 4), r.controlY(Row.RELEASE))
        assertEquals(-1, r.sound()!!.volume.release)
        assertEquals("Set volume release", session.undoLabel)
        session.undo(); r.draw()
        for (release in listOf(5, 12)) {
            r.tap(r.controlX(Row.RELEASE, release), r.controlY(Row.RELEASE))
            assertEquals(PceEnvelopes.withRelease(kind, e, release, range), r.sound()!!.volume)
            assertEquals(release, r.sound()!!.volume.release)
            session.undo(); r.draw()
        }
        // The wave sequence's own range is the song's waves.
        r.advanced(Page.WAVES, Row.LENGTH)
        r.tap(r.controlX(Row.LENGTH, 0), r.controlY(Row.LENGTH))
        assertTrue(r.sound()!!.waves.isEmpty)
        assertEquals("Set wave length", session.undoLabel)
        session.undo()
        assertSame(before, session.song)
    }

    @Test
    fun theKindChipsStepTheKindAsTheControllerDoes() {
        // Slot 5 is used on PSG 1-4, where noise cannot play: the session refuses, and says why, as for the buttons.
        val refused = rig(slot = TONE).advanced(Page.VOLUME, Row.KIND)
        val before = session.song
        refused.tap(refused.controlX(Row.KIND, 1), refused.controlY(Row.KIND))
        assertSame(before, session.song)
        assertNotNull(session.message)
        // An unused tone becomes a noise sound; Listen moves to a noise channel and the cursor stays on Kind.
        val r = rig(slot = 0x10).advanced(Page.PITCH, Row.KIND)
        assertEquals(0, r.state.listenChannel)
        r.tap(r.controlX(Row.KIND, 1), r.controlY(Row.KIND))
        assertEquals(PceKind.NOISE, r.sound()!!.kind)
        assertEquals("Make noise sound", session.undoLabel)
        assertEquals(PceRules.NOISE_CHANNELS.first, r.state.listenChannel)
        assertEquals(Row.KIND, PceInstrumentView.row(session.song, r.state))
        assertTrue("the pitch page is not a noise sound's", r.state.envelope < PceInstrumentView.pages(session.song, r.state).size)
        assertTrue(session.message!!.contains("noise sound"))
        r.tap(r.controlX(Row.KIND, 2), r.controlY(Row.KIND))
        assertEquals(PceKind.SAMPLE, r.sound()!!.kind)
        r.tap(r.controlX(Row.KIND, 2), r.controlY(Row.KIND))
        assertEquals("the same kind again changes nothing", "Make sample sound", session.undoLabel)
        session.undo(); session.undo()
        assertSame(before, session.song)
    }

    @Test
    fun theSamplePagesRowsAndListMakeTheControllersEdits() {
        val menus = Menus()
        session.onMenuRequest = { build -> build(menus) }
        val r = rig(slot = SAMPLE).advanced(Page.SAMPLE, Row.SAMPLE)
        val before = session.song
        val old = r.sound()!!
        assertEquals(1, old.sample)
        // Sample: a slider over the song's samples; the list's cursor follows the sample the sound plays.
        for (sample in listOf(0, 3, 2)) {
            r.tap(r.controlX(Row.SAMPLE, sample), r.controlY(Row.SAMPLE))
            assertEquals(sample, r.sound()!!.sample)
            assertEquals(sample, r.state.dpcmSample)
            assertEquals("Set sample", session.undoLabel)
            session.undo(); r.draw()
        }
        r.advanced(Page.SAMPLE, Row.ROOT)
        for (root in listOf(PceRules.NOTES.first, 60, PceRules.NOTES.last)) {
            r.tap(r.controlX(Row.ROOT, root), r.controlY(Row.ROOT))
            assertEquals(root, r.sound()!!.root)
            assertEquals("Set root note", session.undoLabel)
            session.undo(); r.draw()
        }
        r.advanced(Page.SAMPLE, Row.SAMPLE_LOOP)
        r.tap(r.controlX(Row.SAMPLE_LOOP, 1), r.controlY(Row.SAMPLE_LOOP))
        assertTrue(r.sound()!!.loop)
        assertEquals("Set sample loop", session.undoLabel)
        r.advanced(Page.SAMPLE, Row.LOOP_START)
        val frames = session.song.pce.samples[1].data.size
        r.tap(r.controlX(Row.LOOP_START, frames - 1), r.controlY(Row.LOOP_START))
        assertEquals(frames - 1, r.sound()!!.loopStart)
        assertEquals("Set loop start", session.undoLabel)
        session.undo(); session.undo(); r.draw()
        assertSame(before, session.song)

        // The list: a touch moves its cursor to that sample and the list's row; nothing is edited.
        r.state.dpcmSample = 0
        r.advanced(Page.SAMPLE, Row.ROOT)
        r.tap(PceCartSoundPainter.SAMPLE + 2)
        assertEquals(2, r.state.dpcmSample)
        assertEquals(Row.SAMPLES, PceInstrumentView.row(session.song, r.state))
        r.tap(r.rowId(Row.SAMPLE_NAME))
        assertEquals(Row.SAMPLE_NAME, PceInstrumentView.row(session.song, r.state))
        assertSame(before, session.song)
        // Add: the touch opens the same menu the Edit button does.
        r.tap(r.rowId(Row.ADD))
        assertEquals(Row.ADD, PceInstrumentView.row(session.song, r.state))
        assertTrue(menus.title, menus.title.startsWith("Add samples to sound 07"))
        assertEquals(2, menus.entries.size)
        assertSame(before, session.song)
    }

    @Test
    fun aSliderDragIsOneUndoStepHeardWhileListenIsHeldAndEndsWithItsPage() {
        custom()
        val r = rig(slot = CUSTOM).advanced(Page.VOLUME, Row.WAVE)
        val before = session.song
        val y = r.controlY(Row.WAVE)
        r.pane.controller.press(Action.AUDITION)
        val heard = auditions.size
        assertTrue(r.down(r.controlX(Row.WAVE, 2), y))
        assertNotNull(r.panel.cancelTouch)
        for (w in 3..11) r.painter.move(r.controlX(Row.WAVE, w), y)
        r.painter.up(0, 0)
        r.pane.controller.release(Action.AUDITION)
        assertEquals(11, r.sound()!!.wave)
        assertTrue(auditions.size >= heard + 8)
        assertNull(r.panel.cancelTouch)
        session.undo()
        assertSame(before, session.song)
        // A drag on the length stops when another page is shown under it.
        r.advanced(Page.VOLUME, Row.LENGTH)
        val ly = r.controlY(Row.LENGTH)
        val far = r.box(r.rowId(Row.LENGTH)).right.toInt() - 8
        assertTrue(r.down(r.controlX(Row.LENGTH, 0), ly)) // the touch itself empties the envelope
        assertEquals(0, r.sound()!!.volume.values.size)
        PceInstrumentView.showPage(r.pane.controller, 1)
        val shown = session.song
        r.painter.move(far, ly)
        r.painter.up(0, 0)
        assertSame(shown, session.song)
        session.undo()
        assertSame(before, session.song)
    }

    @Test
    fun aRowOfAnEmptySlotOnlyFocuses() {
        val r = rig(slot = EMPTY).advanced(Page.VOLUME, Row.KIND)
        val before = session.song
        for (row in listOf(Row.NAME, Row.KIND, Row.PRESET, Row.WAVE, Row.LENGTH, Row.LOOP, Row.RELEASE)) {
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
        val r = rig(slot = CUSTOM).advanced(Page.VOLUME, Row.LOOP)
        val before = session.song
        for (page in listOf(Page.ARPEGGIO, Page.PITCH, Page.WAVES, Page.VOLUME)) {
            r.tap(r.pageId(page))
            assertEquals(page, PceInstrumentView.page(session.song, r.state))
            assertEquals(Row.LOOP, PceInstrumentView.row(session.song, r.state))
        }
        // A sample sound's first page is its samples; the list's cursor goes to the one it plays.
        val s = rig(slot = SAMPLE).advanced(Page.VOLUME, Row.LOOP)
        s.state.dpcmSample = 3
        s.tap(s.pageId(Page.SAMPLE))
        assertEquals(Page.SAMPLE, PceInstrumentView.page(session.song, s.state))
        assertEquals("a row the page lacks: the page row", Row.PAGE, PceInstrumentView.row(session.song, s.state))
        assertEquals(1, s.state.dpcmSample)
        assertTrue(s.has(PceCartSoundPainter.SAMPLE))
        assertFalse(s.has(PceCartSoundPainter.PLOT))
        assertSame(before, session.song)
    }

    @Test
    fun theStepsAreDrawnWithAFingerAsOneUndoStepLikeTheOriginalPlot() {
        custom()
        for (kind in PceEnvelopeKind.entries) {
            val page = Page.entries.first { it.envelope == kind }
            val r = rig(slot = CUSTOM).advanced(page, Row.LENGTH)
            val before = session.song
            val e = kind.of(before.pceInstrument(CUSTOM)!!)
            val range = PceInstrumentView.range(before, kind)
            val plot = r.painter.steps
            assertTrue(r.painter.targets.at(plot.columnOf(0) + 1, plot.rowOf(plot.hi)) == PceCartSoundPainter.PLOT)
            // Step 2 to the top of the scale, then across steps 3 and 4 to the bottom.
            val top = plot.hi.coerceAtMost(range.last)
            val low = plot.lo.coerceAtLeast(range.first)
            assertTrue(r.down(plot.columnOf(2) + 1, plot.rowOf(top)))
            assertNotNull(r.panel.cancelTouch)
            assertEquals(r.field(Row.STEPS), r.state.instField)
            assertEquals(2, r.state.envStep)
            assertEquals("$kind", PceEnvelopes.withValue(kind, e, 2, top, range), kind.of(r.sound()!!))
            r.painter.move(plot.columnOf(3) + 1, plot.rowOf(low))
            r.painter.move(plot.columnOf(4) + 1, plot.rowOf(low))
            r.painter.up(0, 0)
            assertNull(r.panel.cancelTouch)
            val drawn = kind.of(r.sound()!!)
            assertEquals("$kind", maxOf(5, e.values.size), drawn.values.size)
            assertEquals(top, drawn.values[2]); assertEquals(low, drawn.values[3]); assertEquals(low, drawn.values[4])
            assertEquals(4, r.state.envStep)
            assertEquals("Draw ${kind.label.lowercase()}", session.undoLabel)
            session.undo()
            assertSame("$kind", before, session.song)
            // Past the end the stroke adds one step at a time.
            r.draw()
            val n = e.values.size
            if (plot.columnOf(n) >= 0) {
                assertTrue(r.down(plot.columnOf(n) + plot.cell * 4, plot.rowOf(top)))
                r.painter.up(0, 0)
                assertEquals(n + 1, kind.of(r.sound()!!).values.size)
                assertEquals(top, kind.of(r.sound()!!).values[n])
                session.undo()
            }
            assertSame(before, session.song)
        }
        // Every volume from 0 to 31 has a row of its own on the smallest canvas.
        val r = rig(slot = CUSTOM).advanced(Page.VOLUME, Row.STEPS)
        for (v in 0..31) assertEquals(v, r.painter.steps.valueAt(r.painter.steps.rowOf(v)))
    }

    @Test
    fun listenButtonHoldsTheAuditionForAsLongAsItIsTouched() {
        val r = rig()
        val heard = auditions.size
        assertTrue(r.down(r.cx(CartSound.LISTEN), r.cy(CartSound.LISTEN)))
        assertTrue(r.pane.controller.auditionHeld)
        assertEquals(heard + 1, auditions.size)
        assertEquals(TONE, auditions.last())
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
        basic.state.instrument = 5; basic.state.instField = 3; basic.draw()
        session.editPceInstrument(5, "t") { it.copy(wave = 4) }; basic.draw()
        basic.pane.controller.press(Action.AUDITION); basic.draw(); basic.now += 100; basic.draw()
        basic.pane.controller.release(Action.AUDITION)
        basic.state.instrument = SAMPLE; basic.draw()
        basic.pane.controller.press(Action.AUDITION); basic.draw(); basic.now += 100; basic.draw()
        basic.pane.controller.release(Action.AUDITION)
        basic.state.instrument = CUSTOM
        basic.advanced(Page.VOLUME, Row.STEPS)
        session.editPceEnvelope(CUSTOM, PceEnvelopeKind.VOLUME, "t") { PceEnvelopes.withValue(PceEnvelopeKind.VOLUME, it, 0, 3, PceEnvelope.VOLUME) }; basic.draw()
        basic.state.instrument = SAMPLE
        basic.advanced(Page.SAMPLE, Row.SAMPLES); basic.state.dpcmSample = 2; basic.draw()
        assertEquals("Basic draws only when something changes", 0, basic.frames)

        val full = rig(palette = Palette.CARTRIDGE)
        full.now = 10_000; full.draw()
        full.frames = 0
        full.draw()
        assertEquals("a settled Full screen is still", 0, full.frames)
        full.state.instrument = 4; full.draw() // slot bump, new description
        assertTrue(full.frames > 0)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals("every effect is over within a second", 0, full.frames)
        session.editPceInstrument(4, "t") { it.copy(wave = 6) }; full.draw() // value flash, changed columns
        assertTrue(full.frames > 0)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals(0, full.frames)
        // While a held sound lasts the display follows it; one that has died away leaves it still.
        session.setPceInstrument(4, PceInstrument(name = "Held", volume = env(24, 20, 16, loop = 2)), "t")
        full.now += 1_000; full.draw()
        full.pane.controller.press(Action.AUDITION); full.draw()
        full.now += 5_000; full.frames = 0; full.draw()
        assertTrue("a held tone keeps the display moving", full.frames > 0)
        full.pane.controller.release(Action.AUDITION)
        session.setPceInstrument(4, PceInstrument(name = "Pluck", volume = env(24, 16, 8, 0)), "t")
        full.now += 1_000; full.draw()
        full.pane.controller.press(Action.AUDITION); full.draw()
        full.now += 5_000; full.frames = 0; full.draw()
        assertEquals("a pluck that has faded leaves the display still", 0, full.frames)
        full.pane.controller.release(Action.AUDITION)
        // A one-shot recording is over when its frames are; a looped one goes on.
        full.state.instrument = SAMPLE; full.now += 1_000; full.draw()
        full.pane.controller.press(Action.AUDITION); full.draw()
        full.now += 50; full.frames = 0; full.draw()
        assertTrue("the recording is being played", full.frames > 0)
        full.now += 5_000; full.frames = 0; full.draw()
        assertEquals("a recording that has played out leaves the display still", 0, full.frames)
        full.pane.controller.release(Action.AUDITION)
        session.editPceInstrument(SAMPLE, "t") { it.copy(loop = true) }
        full.now += 1_000; full.draw()
        full.pane.controller.press(Action.AUDITION); full.draw()
        full.now += 5_000; full.frames = 0; full.draw()
        assertTrue("a loop keeps playing", full.frames > 0)
        full.pane.controller.release(Action.AUDITION)
        // The same on Advanced: a changed step flashes and settles.
        full.state.instrument = CUSTOM
        full.advanced(Page.VOLUME, Row.STEPS)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals(0, full.frames)
        session.editPceEnvelope(CUSTOM, PceEnvelopeKind.VOLUME, "t") { PceEnvelopes.withValue(PceEnvelopeKind.VOLUME, it, 1, 2, PceEnvelope.VOLUME) }; full.draw()
        assertTrue(full.frames > 0)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals(0, full.frames)
    }

    private fun paneState(slot: Int, page: Page?, song: Song): ViewState {
        val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = slot, instField = 3)
        if (page != null) {
            state.soundPanel("pce").advanced = true
            state.envelope = maxOf(0, PceInstrumentView.pages(song, state).indexOf(page))
            state.instField = 4
        }
        return state
    }

    @Test
    fun fullAtRestDrawsThePixelsOfBasic() {
        for (slot in listOf(TONE, SEQUENCED_NOISE, SAMPLE, EMPTY)) for (page in pagesOf(slot)) {
            fun draw(palette: Palette): RasterSurface {
                val surface = RasterSurface(1024, 768)
                var now = 0L
                val s = EditorSession(PceSystem.demo())
                val pane = PaneView(s, paneState(slot, page, s.song), 1f, surface, { now }, {})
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
        for ((w, h, zoom) in listOf(displays[0], displays[4])) for (slot in listOf(CUSTOM, SEQUENCED_NOISE, SAMPLE, EMPTY)) for (page in pagesOf(slot)) {
            val r = Rig(w, h, zoom, Palette.CARTRIDGE, slot)
            // The custom sound's Sound face with the cursor on the strip, whose caps then name Left and Right.
            if (page == null) { r.state.instField = if (slot == CUSTOM) SoundFaceBinding.STRIP else 3; r.draw() }
            else r.advanced(page, if (page.envelope == null) Row.SAMPLES else Row.STEPS)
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
            println("pce-cart-alloc $where: $perFrame bytes a frame, ${r.surface.rects / 501} rectangles")
            assertTrue("$where allocates $perFrame bytes a frame", perFrame <= AllocationBudget.bytes)
        }
        // Nor does a frame drawn while the sound is heard: the wave a sequence is on, the generator running past, the
        // place in a recording.
        for (slot in listOf(1, SEQUENCED_NOISE, SAMPLE)) for (advanced in listOf(false, true)) {
            val r = Rig(1024, 768, PaneZoom.NORMAL, Palette.CARTRIDGE, slot)
            if (advanced) r.advanced(null, Row.KIND) else { r.state.instField = 3; r.draw() }
            r.now = 60_000
            r.draw()
            r.pane.controller.press(Action.AUDITION)
            r.draw()
            r.now += 40
            r.draw()
            repeat(300) { r.painter.draw(r.px, r.bottom) }
            // The least of three rounds: the JVM now and then charges a one-off few kilobytes of its own to the thread.
            var perFrame = Long.MAX_VALUE
            repeat(3) {
                val before = bean.getThreadAllocatedBytes(thread)
                repeat(200) { r.painter.draw(r.px, r.bottom) }
                perFrame = minOf(perFrame, (bean.getThreadAllocatedBytes(thread) - before) / 200)
            }
            r.pane.controller.release(Action.AUDITION)
            println("pce-cart-alloc slot $slot ${if (advanced) "Advanced" else "Sound"} while heard: $perFrame bytes a frame")
            assertTrue("slot $slot heard allocates $perFrame bytes a frame", perFrame <= AllocationBudget.bytes)
        }
    }

    @Test
    fun theControllersOwnFrameWorkAllocatesNothingEither() {
        // The view's normalise() runs before every frame: its row lists and the empty slot's envelope are made once, not each time.
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        for (slot in listOf(TONE, NOISE, SAMPLE, EMPTY)) for (page in pagesOf(slot).filterNotNull()) {
            val r = rig(slot = slot).advanced(page, Row.KIND)
            repeat(300) { PceInstrumentView.normalise(r.pane.controller) }
            // The least of three counts: what a call really allocates is there every time, what the compiler's own
            // housekeeping adds to one count is not.
            var perCall = Long.MAX_VALUE
            repeat(3) {
                val before = bean.getThreadAllocatedBytes(thread)
                repeat(200) { PceInstrumentView.normalise(r.pane.controller) }
                perCall = minOf(perCall, (bean.getThreadAllocatedBytes(thread) - before) / 200)
            }
            assertTrue("slot $slot $page: normalise allocates $perCall bytes", perCall <= AllocationBudget.bytes)
        }
    }

    @Test
    fun theRowListsAreWhatTheOriginalViewListed() {
        // The lists are made once now; they hold what the view built on every call before.
        val head = listOf(Row.SLOT, Row.NAME, Row.LISTEN, Row.KIND, Row.PRESET)
        for (slot in listOf(TONE, NOISE, SAMPLE, EMPTY)) for (page in pagesOf(slot).filterNotNull()) {
            val state = paneState(slot, page, session.song)
            val tone = (session.song.pceInstrument(slot)?.kind ?: PceKind.TONE) == PceKind.TONE
            val expected = head + (if (tone) listOf(Row.WAVE) else emptyList()) + Row.PAGE + when (page.envelope) {
                null -> PceInstrumentView.SAMPLE_ROWS
                PceEnvelopeKind.PITCH -> listOf(Row.LENGTH, Row.LOOP, Row.RELEASE, Row.MODE, Row.STEPS)
                else -> listOf(Row.LENGTH, Row.LOOP, Row.RELEASE, Row.STEPS)
            }
            assertEquals("slot $slot $page", expected, PceInstrumentView.rows(session.song, state))
            assertSame(PceInstrumentView.rows(session.song, state), PceInstrumentView.rows(session.song, state))
        }
        // An empty slot's envelopes are the ones its new sound would have.
        val state = paneState(EMPTY, Page.VOLUME, session.song)
        assertEquals(defaultPceInstrument(EMPTY).volume, PceInstrumentView.envelope(session.song, state))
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
    fun aWholePaneIsDrawnInTheCartridgeLookWithNoPlatformTextAndOnlyTheMachinesColoursOnItsDisplay() {
        // What ColourThemeTest asks of every ported view: the pane's ground first, its lettering as filled rectangles.
        for (song in listOf(PceSystem.blank(), PceSystem.demo())) for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) for (advanced in listOf(false, true)) {
            val surface = Fills()
            val state = ViewState(kind = ViewKind.INSTRUMENT)
            state.soundPanel("pce").advanced = advanced
            val pane = PaneView(EditorSession(song), state, 1f, surface, { 0L }, {})
            pane.palette = palette
            pane.draw(1024, 768)
            assertEquals(palette.BG, surface.colours.first())
            assertTrue(surface.colours.contains(palette.TEXT))
            assertEquals("${palette.id}: no platform text", 0, surface.texts)
            // The display is in the Wave view's look, and every colour of it is one the PC Engine can make.
            assertTrue(surface.colours.contains(PceCartWavePainter.LOOK.paper))
            assertTrue(surface.colours.contains(PceCartWavePainter.LOOK.cell))
        }
        val nine = setOf(0x00, 0x24, 0x49, 0x6D, 0x92, 0xB6, 0xDB, 0xFF)
        val own = PceCartSoundScreen.PLOT.flatMap { c -> listOf(c.back, c.rule, c.zero, c.bar, c.cap, c.muted, c.loop, c.loopFill, c.release, c.text, c.quiet, c.cursor, c.held, c.idle, c.flash) + (c.bands?.toList() ?: emptyList()) } +
            listOf(PceCartSoundScreen.TAB_BAND, PceCartSoundScreen.LOOP_FILL, PceCartSoundScreen.GOLD) + PceCartSoundScreen.BANDS.toList()
        for (colour in own) for (shift in listOf(16, 8, 0)) assertTrue("${Integer.toHexString(colour)} is a 9-bit colour", (colour ushr shift) and 0xFF in nine)
        // The other colour themes still get the original painter.
        val surface = Fills()
        val pane = PaneView(EditorSession(PceSystem.blank()), ViewState(kind = ViewKind.INSTRUMENT), 1f, surface, { 0L }, {})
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
        for (slot in listOf(TONE, SEQUENCED_NOISE, SAMPLE)) for (page in pagesOf(slot)) for ((width, height) in listOf(1024 to 768, 1280 to 800)) {
            fun draw(surface: Surface) {
                var now = 0L
                val s = EditorSession(PceSystem.demo())
                val pane = PaneView(s, paneState(slot, page, s.song), 1f, surface, { now }, {})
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
                if (direct.image.getRGB(x, y) != blit.inner.image.getRGB(x, y)) throw AssertionError("slot $slot ${page ?: "Sound"} ${width}x$height differs at $x,$y")
            }
        }
    }
}
