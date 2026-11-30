package org.thortracker.system.scc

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
import org.thortracker.system.nes.NesEnvelope
import org.thortracker.system.panel.SoundFaceBinding
import org.thortracker.system.scc.SccInstrumentView.Row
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
import org.thortracker.ui.cart.CartWords

/**
 * The Konami SCC instrument editor in the Cartridge look: its layout on every device's canvas, its touch targets,
 * and that a touch makes the same edit as the same touch (or the same button) on the original screen.
 */
class SccCartSoundTest {
    private val session = EditorSession(SccSystem.demo())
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

    /** One pane showing the instrument view through the Cartridge painter, drawn and touched as the pane touches it. */
    private inner class Rig(
        val width: Int = 1024, val height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL, palette: Palette = Palette.CARTRIDGE_BASIC, slot: Int = 1,
        val session: EditorSession = this@SccCartSoundTest.session,
    ) {
        val state = ViewState(kind = ViewKind.INSTRUMENT, zoom = zoom, instrument = slot)
        val surface = Counting(width, height)
        var now = 0L
        var frames = 0
        val pane = PaneView(session, state, 2f, surface, { now }, { frames++ }).also { it.palette = palette; it.controllerFocused = true }
        val painter = SccInstrumentView.cartPainter(pane) as SccCartSoundPainter
        val px get() = pane.px
        val bottom get() = px.h - Cart.FOOTER
        val panel get() = state.soundPanel("scc")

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
        fun advanced(page: SccEnvelopeKind = SccEnvelopeKind.VOLUME, row: Row? = null): Rig {
            panel.advanced = true
            state.envelope = page.ordinal
            state.instField = if (row == null) 0 else SccInstrumentView.rows(state).indexOf(row)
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

        /** A touch at the middle of a canvas pixel, through the entry the pane uses (physical pixels). */
        fun down(x: Int, y: Int) = painter.down(px.px(x) + px.k / 2f, px.py(y) + px.k / 2f)
        fun move(x: Int, y: Int) = painter.move(px.px(x) + px.k / 2f, px.py(y) + px.k / 2f)
        fun up() = painter.up(0f, 0f)
        fun tap(x: Int, y: Int) { assertTrue("touch at $x,$y is taken", down(x, y)); up(); draw() }
        fun tap(id: Int) { assertTrue("target $id is drawn", has(id)); tap(cx(id), cy(id)) }
        fun sound(): SccInstrument? = session.song.sccInstrument(state.instrument)
        fun rowId(row: Row) = SccCartSoundPainter.ROW + row.ordinal
        fun field(row: Row) = SccInstrumentView.rows(state).indexOf(row)

        /** The centre of choice [k] of Sound control [control] (1-4), laid out as the painter lays it out. */
        fun chip(control: Int, k: Int): Pair<Int, Int> {
            val b = box(SccCartSoundPainter.CONTROL + control)
            val pitch = (b.width().toInt() - 14) / (SccSoundMacros.maximum(control) + 1)
            return (b.left.toInt() + 10 + k * pitch + pitch / 2) to (b.top.toInt() + 32)
        }

        /** The physical position of wave [n] (0-63) on the Wave control's slider: the middle of its knob. */
        fun waveAt(n: Int): Pair<Float, Float> {
            val b = box(SccCartSoundPainter.CONTROL)
            val room = b.width().toInt() - 14
            val x = b.left + 10 + 2.5f + n * (room - 5) / 63f
            return (px.px(0) + x * px.k) to (px.py(b.top.toInt() + 32) + px.k / 2f)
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
            for (y in b.top.toInt() until b.bottom.toInt()) for (x in b.left.toInt() until b.right.toInt() step 4) {
                if (painter.settings.controlAt(row.ordinal, x, y) && painter.settings.controlAt(row.ordinal, x, y + 3)) return y + 3
            }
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

    private fun env(vararg values: Int, loop: Int = -1, release: Int = -1) = NesEnvelope(values.toList(), loop, release)

    private fun slotOf(name: String) = SccPresets.ALL.indexOfFirst { it.name == name } + 1

    /** A sound with a loop, a release and every envelope in use, in slot 14. */
    private fun custom(slot: Int = 14, session: EditorSession = this.session): SccInstrument {
        val ins = SccInstrument(
            name = "Fixture", volume = env(15, 13, 11, 9, 8, 9, 10, 9, 8, 6, 4, 2, 0, loop = 4, release = 9),
            arpeggio = env(0, 0, 4, 4, 7, 7, 12, 12, -5, -5, loop = 2), pitch = env(0, 6, 12, 24, 40, 24, 12, 0, -12, -40),
            wave = env(1, 1, 2, 3, 3, 3, 4, 5, loop = 2),
        )
        session.setSccInstrument(slot, ins, "Fixture")
        return ins
    }

    // ---- layout ------------------------------------------------------------------------------------------------

    @Test
    fun everyTargetHasItsOwnPlaceInsideTheCanvasOnEveryDevice() {
        custom()
        val faces = listOf<SccEnvelopeKind?>(null) + SccEnvelopeKind.entries
        for ((w, h, zoom) in displays) for (page in faces) {
            val r = Rig(w, h, zoom, slot = 14)
            if (page == null) { r.state.instField = 2; r.draw() } else r.advanced(page, Row.LENGTH)
            val where = "${r.px.w}x${r.px.h} ${page ?: "Sound"}"
            assertEquals("$where draws only rectangles", 0, r.surface.other)
            assertEquals("$where stays inside the pane", 0, r.surface.outside)
            assertEquals("$where draws whole canvas pixels", 0, r.surface.ragged)
            assertTrue("$where draws", r.surface.rects > 200)

            val chrome = listOf(CartSound.TAB, CartSound.TAB + 1, CartSound.NAME, CartSound.PREVIOUS, CartSound.NEXT, CartSound.LISTEN) +
                (0 until r.painter.slotCount).map { CartSound.SLOT + it }
            val own = when (page) {
                null -> (0 until SccCartSoundPainter.CONTROLS).map { SccCartSoundPainter.CONTROL + it } + (0 until SccSound.CHANNELS).map { SccCartSoundPainter.RAM + it }
                else -> SccInstrumentView.rows(r.state).filter { it != Row.SLOT }.map { r.rowId(it) } + SccEnvelopeKind.entries.map { SccCartSoundPainter.PAGE + it.ordinal } +
                    SccCartSoundPainter.PLOT + if (page == SccEnvelopeKind.WAVE) (0 until r.painter.frames.shown).map { SccCartSoundPainter.FRAME + it } else emptyList()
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
            // The wave is on screen wherever there is room for it: always on Sound, under a tall list on Advanced.
            if (page == null || r.painter.voiceShown) {
                val b = r.box(SccCartSoundPainter.SCOPE)
                for (id in all) assertFalse("$where the wave and target $id overlap", overlap(b, r.box(id)))
            }
            if (page != null) {
                assertEquals("$where film", page == SccEnvelopeKind.WAVE, r.painter.frames.shown > 0)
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
            val controls = (0 until SccCartSoundPainter.CONTROLS).map { r.box(SccCartSoundPainter.CONTROL + it) }
            for (i in 1 until controls.size) {
                assertTrue(controls[i].left >= controls[i - 1].right)
                assertEquals(controls[0].top, controls[i].top)
            }
            // The row runs from one edge of the display above it to the other.
            assertEquals(8f, controls.first().left)
            assertEquals(r.px.w - 8f, controls.last().right)
            // Advanced: Up and Down walk the faces, the slot, then the settings, which stand top to bottom.
            for (page in SccEnvelopeKind.entries) {
                r.advanced(page)
                val rows = SccInstrumentView.rows(r.state).filter { it != Row.SLOT }.map { r.box(r.rowId(it)) }
                assertTrue(r.box(CartSound.TAB).bottom <= r.box(CartSound.SLOT).top + 1)
                assertTrue(r.box(CartSound.SLOT).bottom <= rows[0].top)
                for (i in 1 until rows.size) assertTrue(rows[i].top >= rows[i - 1].bottom)
                // Left and Right walk the steps, which stand left to right on the screen; so do the pages.
                assertTrue(r.box(SccCartSoundPainter.PLOT).left >= rows[0].right)
                val tabs = SccEnvelopeKind.entries.map { r.box(SccCartSoundPainter.PAGE + it.ordinal) }
                for (i in 1 until tabs.size) assertTrue(tabs[i].left >= tabs[i - 1].right)
                assertTrue(r.painter.steps.columnOf(1) > r.painter.steps.columnOf(0))
            }
        }
    }

    @Test
    fun extraRoomGoesToTheScreen() {
        val small = rig()
        val large = rig(1280, 800, PaneZoom.SMALL)
        // Sound: the control row keeps its height; the display above it takes the rest, and the wave most of that.
        assertEquals(small.box(SccCartSoundPainter.CONTROL).height(), large.box(SccCartSoundPainter.CONTROL).height())
        assertTrue(large.box(SccCartSoundPainter.CONTROL).top - small.box(SccCartSoundPainter.CONTROL).top > 100)
        assertTrue(large.box(SccCartSoundPainter.SCOPE).width() >= 2 * small.box(SccCartSoundPainter.SCOPE).width() - 2)
        assertTrue(large.box(SccCartSoundPainter.SCOPE).height() >= 3 * small.box(SccCartSoundPainter.SCOPE).height())
        // On the smallest canvas a sample still has its byte under it, as on the Wave view: six columns a sample.
        assertEquals(6, small.painter.wave.cellW)
        assertEquals(64, small.painter.wave.rows)
        // Advanced: the list stays a list's width; the steps grow both ways.
        small.advanced(); large.advanced()
        val row = small.rowId(Row.LENGTH)
        assertTrue(large.box(row).width() - small.box(row).width() <= 80)
        assertTrue(large.box(SccCartSoundPainter.PLOT).width() - small.box(SccCartSoundPainter.PLOT).width() > 150)
        assertTrue(large.box(SccCartSoundPainter.PLOT).height() - small.box(SccCartSoundPainter.PLOT).height() > 100)
        // A wide list shows its controls beside the labels; the smallest only the focused row's.
        assertTrue(large.painter.settings.inline)
        assertFalse(small.painter.settings.inline)
        // A canvas with room under the list shows the wave there; the smallest has none to spare.
        assertTrue(large.painter.voiceShown)
        assertFalse(small.painter.voiceShown)
        assertTrue(rig(1240, 1080).advanced().painter.voiceShown)
    }

    @Test
    fun theSmallestCanvasThereIsKeepsEverythingInsideItsDisplay() {
        // 320 x 240 is the least a pane's canvas is ever divided down to: one of four panes, or a small window.
        custom()
        for (slot in listOf(14, 6, 40)) {
            val r = Rig(960, 720, slot = slot)
            r.state.listenChannel = 3
            r.draw()
            assertEquals(320, r.px.w); assertEquals(240, r.px.h)
            assertEquals(0, r.surface.outside); assertEquals(0, r.surface.ragged); assertEquals(0, r.surface.other)
            val controls = r.box(SccCartSoundPainter.CONTROL)
            val scope = r.box(SccCartSoundPainter.SCOPE)
            assertTrue(scope.bottom <= controls.top - 3)
            assertEquals("the wave keeps its 64 rows", 64, r.painter.wave.rows)
            for (i in 0 until SccSound.CHANNELS) {
                val ram = r.box(SccCartSoundPainter.RAM + i)
                // The RAMs and the line that says how they are shared stay on the display, above the controls.
                assertTrue("RAM $i at $ram", ram.top >= CartSound.STRIP_TOP + CartSound.STRIP_HEIGHT + 6 && ram.bottom + 9 <= controls.top - 5 && ram.right <= r.px.w - 10)
                assertFalse(overlap(ram, scope))
            }
            for (i in 1 until SccCartSoundPainter.CONTROLS) assertTrue(r.box(SccCartSoundPainter.CONTROL + i).width() >= 44)
            for (page in SccEnvelopeKind.entries) {
                r.advanced(page, Row.STEPS)
                assertEquals(0, r.surface.outside)
                assertFalse(r.painter.settings.scrolling)
                val plot = r.box(SccCartSoundPainter.PLOT)
                assertTrue("$page steps at $plot", plot.height() >= 30 && plot.bottom <= r.box(CartSound.LISTEN).top && plot.right <= r.px.w - 10)
                if (page == SccEnvelopeKind.WAVE) assertTrue(r.box(SccCartSoundPainter.FRAME).bottom <= plot.top)
            }
            r.panel.advanced = false
        }
    }

    @Test
    fun theStripShowsARunOfTheSixtyFourSlotsThatFollowsTheSelection() {
        val r = rig()
        // The caps at the strip's ends make room for L1 and R1 as well as the arrows: one slot fewer than before.
        assertEquals(13, r.painter.slotCount)
        assertEquals(0, r.painter.slotScroll)
        for (slot in listOf(1, 14, 15, 40, 64, 63, 51, 50, 2, 1)) {
            r.state.instrument = slot
            r.draw()
            val first = r.painter.slotScroll + 1
            assertTrue("slot $slot on the strip (from $first)", slot >= first && slot < first + r.painter.slotCount)
            assertTrue(first >= 1 && first + r.painter.slotCount - 1 <= SccSound.SLOTS)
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
        check(CartWords.MODE); check(SccCartSoundWords.NAME); check(SccCartSoundWords.LISTEN_SCC); check(SccCartSoundWords.LISTEN_PLUS)
        check(CartWords.slot(edit)); check(SccCartSoundWords.emptySlot(edit, editLr))
        check(SccCartSoundWords.restart(true)); check(SccCartSoundWords.restart(false))
        check(SccCartSoundWords.mode(true)); check(SccCartSoundWords.mode(false))
        for (i in -1 until SccPresets.ALL.size) check(SccCartSoundWords.preset(i, editLr))
        val sounds = SccPresets.ALL.map { it.instrument } + custom() +
            SccInstrument(volume = NesEnvelope(), wave = env(64, 1)) + SccInstrument(volume = env(15, 8, 0, loop = 0, release = 2), pitchRelative = true)
        for (variant in SccVariant.entries) for (shared in listOf(false, true)) {
            check(SccCartSoundWords.listen(variant, shared))
            for (ins in sounds) for (n in 0 until SccCartSoundPainter.CONTROLS) check(SccCartSoundWords.control(ins, n, variant, shared))
        }
        for (kind in SccEnvelopeKind.entries) {
            for (relative in listOf(false, true)) for (frames in listOf(false, true)) check(SccCartSoundWords.envelope(kind, relative, frames))
            for (n in listOf(0, 1, 8, 256)) check(SccCartSoundWords.length(kind, n, n * 16))
            for (ins in sounds) {
                check(SccCartSoundWords.loop(kind.of(ins)))
                check(SccCartSoundWords.release(kind.of(ins)))
            }
        }
        check(SccCartSoundWords.release(env(1, 2, 3, release = 255))); check(SccCartSoundWords.loop(env(1, loop = 255)))
        for (list in listOf(SccCartSoundWords.CONTROL, SccCartSoundWords.CONTOUR, SccCartSoundWords.GESTURE, SccCartSoundWords.ATTACK, SccCartSoundWords.ATTACK_SHORT,
            SccCartSoundWords.PAGE, SccCartSoundWords.PAGE_SHORT, SccCartSoundWords.SWITCH, SccCartSoundWords.PITCH_MODES, SccCartSoundWords.ROW,
            SccCartSoundWords.SHARED_RAM, SccCartSoundWords.OWN_RAM)) for (word in list) letters(word)
        letters("${SccCartSoundWords.CUSTOM} ${SccCartSoundWords.SEQUENCE} SIGNED · 32 BYTES STEP OF LEVEL PITCH OFF ±½ ±12 ×256 WAVE RAM SHARED RAM")
        for (wave in SccPresets.WAVES) letters(wave.name.uppercase())
        // The names of the wave RAMs' sharing fit the display's narrowest column.
        assertTrue(SccCartSoundWords.SHARED_RAM.any { it.isNotEmpty() && CartFont.width(it) <= 92 })
    }

    // ---- what the display shows --------------------------------------------------------------------------------

    @Test
    fun theHeldNoteIsReadFromTheEnvelopesAsThePlayerPlaysThem() {
        // Held: the steps up to the release point, looping where there is a loop; then the steps from the release point.
        val e = env(15, 12, 9, 6, 3, 0, loop = 1, release = 3)
        assertEquals(listOf(0, 1, 2, 1, 2, 1, 2), (0..6).map { SccCartScreen.heldStep(e, it) })
        assertEquals(listOf(15, 12, 9, 12, 9, 6, 3, 0, 0), (0..8).map { SccCartScreen.level(e, it, 5) })
        // Without a loop the step before the release point holds; without a release point OFF stops the note.
        assertEquals(listOf(0, 1, 2, 2, 2), (0..4).map { SccCartScreen.heldStep(env(15, 12, 9, 6, release = 3), it) })
        assertEquals(listOf(15, 14, 14, 14, 0, 0), (0..5).map { SccCartScreen.level(env(15, 14), it, 4) })
        // An empty volume envelope plays 15 until OFF.
        assertEquals(-1, SccCartScreen.heldStep(NesEnvelope(), 3))
        assertEquals(listOf(15, 15, 0), (0..2).map { SccCartScreen.level(NesEnvelope(), it, 2) })
        // Pitch: an absolute envelope is its values; a relative one adds up, tick after tick.
        val out = IntArray(6)
        assertEquals(4, SccCartScreen.pitches(env(0, 2, 4, 2, loop = 0), false, out))
        assertEquals(listOf(0, 2, 4, 2, 0, 2), out.toList())
        assertEquals(21, SccCartScreen.pitches(env(-5, -4, -3), true, out))
        assertEquals(listOf(-5, -9, -12, -15, -18, -21), out.toList())
        assertEquals(0, SccCartScreen.pitches(NesEnvelope(), true, out))
    }

    @Test
    fun theDisplayShowsTheWaveTheSoundPlaysFirstOrTheOneUnderTheStepCursor() {
        val r = rig(slot = slotOf("Lead"))
        assertEquals(SccPresets.PULSE_25, r.painter.shownWave)
        r.state.instrument = slotOf("Snare"); r.draw()
        assertEquals(SccPresets.SINE, r.painter.shownWave)
        // On the Wave page the wave under the step cursor is the one that shows; elsewhere the first.
        val tall = Rig(1240, 1080, slot = slotOf("Snare")).advanced(SccEnvelopeKind.WAVE, Row.STEPS)
        assertEquals(SccPresets.SINE, tall.painter.shownWave)
        tall.state.envStep = 1; tall.draw()
        assertEquals(SccPresets.NOISE, tall.painter.shownWave)
        tall.state.envStep = 2; tall.draw() // the append position: the last wave
        assertEquals(SccPresets.NOISE, tall.painter.shownWave)
        tall.advanced(SccEnvelopeKind.VOLUME, Row.STEPS)
        assertEquals(SccPresets.SINE, tall.painter.shownWave)
        // While the sound is heard (Full tier) the display steps through its waves with the player's ticks.
        val full = Rig(palette = Palette.CARTRIDGE, slot = slotOf("Morph"))
        full.now = 10_000; full.draw()
        assertEquals(SccPresets.SINE, full.painter.shownWave)
        full.pane.controller.press(Action.AUDITION); full.draw()
        full.now += 100; full.draw() // tick 6 of sine x3, triangle x3, saw x3 ...
        assertEquals(SccPresets.SAW, full.painter.shownWave)
        full.now += 100; full.draw() // tick 12: saw again, on the way back
        assertEquals(SccPresets.SAW, full.painter.shownWave)
        full.pane.controller.release(Action.AUDITION); full.draw()
        assertEquals(SccPresets.SINE, full.painter.shownWave)
        // A wave redrawn in the Wave view shows at once.
        val before = session.song
        session.setSccWaveSamples(SccPresets.SINE, SccWaveShapes.saw(), "t")
        r.draw()
        session.undo()
        assertSame(before, session.song)
    }

    @Test
    fun theFilmIsTheWaveEnvelopeAsRunsOfStepsInTheOrderTheyPlay() {
        val film = SccCartFilm()
        film.read(listOf(1, 1, 1, 2, 2, 3, 2, 2, 1))
        assertEquals(5, film.count)
        assertEquals(listOf(1, 2, 3, 2, 1), (0 until 5).map { film.wave(it) })
        assertEquals(listOf(0, 3, 5, 6, 8), (0 until 5).map { film.start(it) })
        assertEquals(listOf(3, 2, 1, 2, 1), (0 until 5).map { film.length(it) })
        assertEquals(listOf(0, 0, 0, 1, 1, 2, 3, 3, 4, 4), (0..9).map { film.frameOf(it) })
        film.read(listOf(7))
        assertEquals(1, film.count)

        // On the Wave page a frame is a touch target: it takes the step cursor to the first step of its run, and a
        // following Wave view to its wave, as Left and Right on the steps do.
        custom()
        val r = rig(slot = 14).advanced(SccEnvelopeKind.WAVE, Row.LENGTH)
        val before = session.song
        assertEquals(5, r.painter.frames.count) // 1 1 | 2 | 3 3 3 | 4 | 5
        assertEquals(5, r.painter.frames.shown)
        r.tap(SccCartSoundPainter.FRAME + 2)
        assertEquals(3, r.state.envStep)
        assertEquals(r.field(Row.STEPS), r.state.instField)
        assertEquals(2, session.selection.wave) // wave 03, counted from 0
        r.tap(SccCartSoundPainter.FRAME + 4)
        assertEquals(7, r.state.envStep)
        assertEquals(4, session.selection.wave)
        assertSame(before, session.song)
        // More frames than fit: the strip shows a run of them that keeps the cursor's frame in view.
        session.editSccInstrument(14, "t") { it.copy(wave = NesEnvelope(List(40) { 1 + it % 9 })) }
        r.state.envStep = 0; r.draw()
        assertEquals(40, r.painter.frames.count)
        assertTrue(r.painter.frames.shown < 40)
        assertEquals(0, r.painter.frames.first)
        for (step in listOf(39, 20, 5, 30)) {
            r.state.envStep = step; r.draw()
            assertTrue("frame $step in view", step >= r.painter.frames.first && step < r.painter.frames.first + r.painter.frames.shown)
        }
        r.tap(SccCartSoundPainter.FRAME)
        assertEquals(r.painter.frames.first, r.state.envStep)
        session.undo()
    }

    /** Draws one whole pane into a picture and counts the pixels of [colour] above the description line. */
    private fun pixels(song: Song, advanced: Boolean, listen: Int, colour: Int, page: SccEnvelopeKind = SccEnvelopeKind.VOLUME, slot: Int = 1, row: Row = Row.PRESET): Int {
        val surface = RasterSurface(1024, 768)
        val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = slot)
        state.soundPanel("scc").advanced = advanced
        state.envelope = page.ordinal
        state.listenChannel = listen
        state.instField = if (advanced) SccInstrumentView.rows(state).indexOf(row) else 3
        val pane = PaneView(EditorSession(song), state, 1f, surface, { 0L }, {})
        pane.palette = Palette.CARTRIDGE_BASIC
        pane.controllerFocused = true
        pane.draw(1024, 768)
        var n = 0
        for (y in 0 until 768 step 3) for (x in 0 until 1024 step 3) if (surface.image.getRGB(x, y) == colour) n++
        return n
    }

    @Test
    fun theSharedWaveRamIsSaidInTheCautionColourOnTheSccAndNowhereOnTheSccPlus() {
        val warn = SccCartScreen.LOOK.warn
        // On the plain SCC the pair is marked whichever channel Listen plays on, on both faces; more of it when it is one of the two.
        for (advanced in listOf(false, true)) {
            val other = pixels(SccSystem.demo(), advanced, 0, warn)
            assertTrue("${if (advanced) "Advanced" else "Sound"}: the pair is marked", other > 20)
            for (channel in SccSound.SHARED_CHANNELS) {
                val on = pixels(SccSystem.demo(), advanced, channel, warn)
                assertTrue("${if (advanced) "Advanced" else "Sound"} SCC ${channel + 1}: $on caution pixels against $other", on > other + if (advanced) 20 else 100)
            }
            // The SCC+ has a wave RAM for every channel: nothing to caution about, so the colour never appears.
            for (channel in 0 until SccSound.CHANNELS) assertEquals(0, pixels(SccPlusSystem.demo(), advanced, channel, warn))
        }
        // The Listen row's own chips tie the pair together while the row is focused.
        assertTrue(pixels(SccSystem.demo(), true, 0, warn, row = Row.LISTEN) > pixels(SccSystem.demo(), true, 0, warn))
        // A film frame whose wave the pair plays in the song is numbered in the caution colour.
        val organ = slotOf("Organ")
        val pair = SccWaveView.sharedWaves(SccSystem.demo())
        assertTrue(SccPresets.ORGAN in pair)
        val free = (1..SccSound.WAVES).first { it !in pair }
        val song = SccSystem.demo()
        val plain = song.copy(sound = song.scc.withInstrument(30, SccInstrument(name = "Free", wave = env(free))))
        assertTrue(pixels(song, true, 0, warn, SccEnvelopeKind.WAVE, organ) > pixels(plain, true, 0, warn, SccEnvelopeKind.WAVE, 30))
    }

    // ---- touch -------------------------------------------------------------------------------------------------

    @Test
    fun pageTabsSwitchFacesWithoutTouchingThePatch() {
        val r = rig()
        val before = session.song
        r.tap(CartSound.TAB + 1)
        assertTrue(r.panel.advanced)
        assertTrue(r.has(SccCartSoundPainter.PLOT))
        r.tap(CartSound.TAB)
        assertFalse(r.panel.advanced)
        assertTrue(r.has(SccCartSoundPainter.CONTROL))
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
        // As on the original, choosing a slot moves Listen to the channel that sound plays on most.
        r.tap(CartSound.SLOT + slotOf("Organ") - 1)
        assertEquals(SccSound.SHARED_CHANNELS.first, r.state.listenChannel)
        // Advanced: choosing a slot focuses the slot row; the caps step as Left and Right do.
        r.advanced(SccEnvelopeKind.VOLUME, Row.LENGTH)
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
        assertEquals(before.sccInstrument(1)!!.name, menus.initial)
        menus.accept!!("Renamed")
        assertEquals("Renamed", session.song.sccInstrument(1)!!.name)
        assertEquals("Rename sound", session.undoLabel)
        session.undo()
        assertSame(before, session.song)
        // An empty slot has nothing to name yet: the original says so, and so does this.
        menus.accept = null
        val empty = rig(slot = 40)
        empty.tap(CartSound.NAME)
        assertNull(menus.accept)
        assertEquals("Shape this empty slot before naming it.", session.message)
        assertSame(before, session.song)

        r.advanced(SccEnvelopeKind.VOLUME, Row.LENGTH)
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
        for (slot in listOf(1, slotOf("Kick"))) for (control in 1..3) for (k in 0..SccSoundMacros.maximum(control)) {
            val r = rig(slot = slot)
            val before = session.song
            val old = r.sound()!!
            val expected = SccSoundMacros.apply(control, old, k)
            val (x, y) = r.chip(control, k)
            r.tap(x, y)
            val where = "slot $slot control $control choice $k"
            assertEquals(where, control + 2, r.state.instField)
            assertEquals(where, expected, r.sound())
            assertEquals(where, k, SccSoundMacros.value(control, r.sound()!!))
            if (expected != old) {
                assertEquals(where, "Shape SCC sound", session.undoLabel)
                session.undo()
            }
            assertSame(where, before, session.song)
        }
        // Listen is not part of the sound: its chips pick the channel and change nothing else.
        val r = rig()
        val before = session.song
        for (channel in listOf(4, 0, 3, 2, 1)) {
            val (x, y) = r.chip(SccCartSoundPainter.LISTEN, channel)
            r.tap(x, y)
            assertEquals(channel, r.state.listenChannel)
            assertEquals(SccCartSoundPainter.LISTEN + 2, r.state.instField)
        }
        // So do the wave RAMs on the display: a RAM is its channel.
        for (channel in listOf(2, 4, 3, 0)) {
            r.state.instField = 3; r.draw()
            r.tap(SccCartSoundPainter.RAM + channel)
            assertEquals(channel, r.state.listenChannel)
            assertEquals(SccCartSoundPainter.LISTEN + 2, r.state.instField)
        }
        assertSame(before, session.song)
        assertFalse(session.canUndo)
    }

    @Test
    fun theWaveSliderReachesEveryOneOfTheSixtyFourWavesOnEveryDevice() {
        for ((w, h, zoom) in displays) {
            val r = Rig(w, h, zoom)
            r.draw()
            val before = session.song
            val old = r.sound()!!
            for (n in 0 until SccSound.WAVES) {
                val (x, y) = r.waveAt(n)
                assertTrue(r.painter.down(x, y)); r.up(); r.draw()
                assertEquals("${r.px.w}x${r.px.h} wave $n", SccSoundMacros.apply(0, old, n), r.sound())
                assertEquals(2, r.state.instField)
                if (session.song !== before) { assertEquals("Shape SCC sound", session.undoLabel); session.undo() }
                assertSame(before, session.song)
                r.draw()
            }
            // The wave the slider chose is the one a following Wave view shows.
            val (x, y) = r.waveAt(9)
            assertTrue(r.painter.down(x, y)); r.up()
            assertEquals(9, session.selection.wave)
            session.undo()
        }
    }

    @Test
    fun draggingAcrossASoundControlIsOneUndoStepAndIsHeardWhileListenIsHeld() {
        val r = rig()
        val before = session.song
        val (x0, y) = r.chip(2, 0)
        val (x3, _) = r.chip(2, 3)
        r.pane.controller.press(Action.AUDITION)
        val heard = auditions.size
        assertTrue(r.down(x0, y))
        assertNotNull(r.panel.cancelTouch)
        r.move((x0 + x3) / 2, y)
        r.move(x3 + 60, y) // past the end: the last choice
        r.up()
        r.pane.controller.release(Action.AUDITION)
        assertEquals(3, SccSoundMacros.value(2, r.sound()!!))
        assertTrue("each change is heard", auditions.size >= heard + 2)
        assertNull(r.panel.cancelTouch)
        session.undo()
        assertSame(before, session.song)
        // Sliding back to where the drag began restores the sound exactly, as the original's drag does.
        val (c0, cy) = r.chip(1, SccSoundMacros.value(1, r.sound()!!).coerceAtLeast(0))
        val (c3, _) = r.chip(1, 3)
        val shaped = SccSoundMacros.apply(1, r.sound()!!, 0)
        session.setSccInstrument(1, shaped, "t"); r.draw()
        val (h0, _) = r.chip(1, 0)
        assertTrue(r.down(h0, cy)); r.move(c3, cy); r.move(h0, cy); r.up()
        assertEquals(shaped, r.sound())
        assertTrue(c0 >= h0)
        // A drag along the wave slider is one step too.
        session.undo(); r.draw()
        val (wx, wy) = r.waveAt(2)
        val (wz, _) = r.waveAt(40)
        assertTrue(r.painter.down(wx, wy)); r.painter.move((wx + wz) / 2, wy); r.painter.move(wz, wy); r.up()
        assertEquals(listOf(41), r.sound()!!.wave.values)
        session.undo()
        assertSame(before, session.song)
    }

    @Test
    fun aControlTheSoundDoesNotOfferOnlyTakesTheCursorAndAnEmptySlotIsMadeByTheFirstTouch() {
        val r = rig(slot = slotOf("Morph")) // its wave sequence owns the Wave control
        val before = session.song
        assertFalse(SccSoundMacros.enabled(0, r.sound()!!))
        r.state.instField = 4; r.draw()
        val (x, y) = r.waveAt(20)
        assertTrue(r.painter.down(x, y)); r.up()
        assertEquals(2, r.state.instField)
        assertSame(before, session.song)
        assertNull(r.panel.cancelTouch)

        val empty = rig(slot = 40)
        assertNull(empty.sound())
        // The choice the would-be sound already shows: the touch makes the sound the slot's first edit starts from.
        val start = defaultSccInstrument(40)
        val (ex, ey) = empty.chip(3, SccSoundMacros.value(3, start))
        empty.tap(ex, ey)
        assertEquals(start, empty.sound())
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
        val (x0, y) = r.chip(2, 0)
        val (x3, _) = r.chip(2, 3)
        assertTrue(r.down(x0, y))
        val dragged = session.song
        SccSoundFace.moveSlot(r.pane.controller, 1)
        r.move(x3, y)
        r.up()
        assertSame(dragged, session.song)
        r.state.instrument = 2; r.draw()
        assertTrue(r.down(x0, y))
        session.setSccInstrument(2, session.song.sccInstrument(2)!!.copy(restart = false), "Replaced")
        val replaced = session.song
        r.move(x3, y)
        r.up()
        assertSame(replaced, session.song)
        // Switching faces mid-drag ends it too.
        r.draw()
        assertTrue(r.down(x0, y))
        SccSoundFace.mode(r.pane.controller, true)
        val switched = session.song
        r.move(x3, y)
        assertSame(switched, session.song)
        r.up()
    }

    @Test
    fun advancedRowsFocusOnATouchAndTheirControlsMakeTheControllersEdits() {
        custom()
        val r = rig(slot = 14).advanced()
        val before = session.song
        // A touch on a row moves the cursor there and nothing else, as on the original list.
        for (page in SccEnvelopeKind.entries) {
            r.advanced(page)
            for (row in SccInstrumentView.rows(r.state)) {
                if (row == Row.SLOT) continue
                r.state.instField = 0; r.draw()
                val b = r.box(r.rowId(row))
                r.tap(b.left.toInt() + 14, b.top.toInt() + 4)
                assertEquals("$page $row", r.field(row), r.state.instField)
            }
        }
        assertSame(before, session.song)
        assertEquals("Fixture", session.undoLabel)

        // Listen on: its chips pick the channel, and the two that share a RAM say so in the footer, as the buttons do.
        r.advanced(SccEnvelopeKind.VOLUME, Row.LISTEN)
        r.tap(r.controlX(Row.LISTEN, 1), r.controlY(Row.LISTEN))
        assertEquals(1, r.state.listenChannel)
        r.tap(r.controlX(Row.LISTEN, 4), r.controlY(Row.LISTEN))
        assertEquals(4, r.state.listenChannel)
        assertEquals(SccInstrumentView.channelNote(session.song, 4), session.message)
        r.tap(r.controlX(Row.LISTEN, 0), r.controlY(Row.LISTEN))
        assertEquals(0, r.state.listenChannel)
        assertSame(before, session.song)

        // Restart and the pitch envelope's mode: chips, with the controller's undo labels.
        r.advanced(SccEnvelopeKind.VOLUME, Row.RESTART)
        r.tap(r.controlX(Row.RESTART, 1), r.controlY(Row.RESTART))
        assertTrue(r.sound()!!.restart)
        assertEquals("Set restart", session.undoLabel)
        r.tap(r.controlX(Row.RESTART, 1), r.controlY(Row.RESTART)) // already on: nothing to do
        assertEquals(before.sccInstrument(14)!!.copy(restart = true), r.sound())
        session.undo()
        assertSame(before, session.song)
        r.advanced(SccEnvelopeKind.PITCH, Row.MODE)
        r.tap(r.controlX(Row.MODE, 1), r.controlY(Row.MODE))
        assertTrue(r.sound()!!.pitchRelative)
        assertEquals("Set pitch mode", session.undoLabel)
        session.undo()
        assertSame(before, session.song)

        // Length, loop and release: sliders that make SccEnvelopes' own edits.
        val kind = SccEnvelopeKind.VOLUME
        val env = before.sccInstrument(14)!!.volume
        r.advanced(SccEnvelopeKind.VOLUME, Row.LENGTH)
        r.tap(r.controlX(Row.LENGTH, 0), r.controlY(Row.LENGTH))
        assertEquals(SccEnvelopes.withLength(kind, env, 0), r.sound()!!.volume)
        assertEquals("Set volume length", session.undoLabel)
        session.undo(); r.draw()
        r.advanced(SccEnvelopeKind.VOLUME, Row.LOOP)
        for (loop in listOf(-1, 0, 8)) {
            r.tap(r.controlX(Row.LOOP, loop), r.controlY(Row.LOOP))
            assertEquals(SccEnvelopes.withLoop(kind, env, loop), r.sound()!!.volume)
            assertEquals(loop, r.sound()!!.volume.loop)
            if (session.song !== before) { assertEquals("Set volume loop", session.undoLabel); session.undo() }
            r.draw()
        }
        r.advanced(SccEnvelopeKind.VOLUME, Row.RELEASE)
        // The slider's left end is "none"; the loop starts at step 4, so a release may sit on 5..12.
        r.tap(r.controlX(Row.RELEASE, 4), r.controlY(Row.RELEASE))
        assertEquals(-1, r.sound()!!.volume.release)
        assertEquals("Set volume release", session.undoLabel)
        session.undo(); r.draw()
        for (release in listOf(5, 12)) {
            r.tap(r.controlX(Row.RELEASE, release), r.controlY(Row.RELEASE))
            assertEquals(SccEnvelopes.withRelease(kind, env, release), r.sound()!!.volume)
            assertEquals(release, r.sound()!!.volume.release)
            session.undo(); r.draw()
        }
        assertSame(before, session.song)
        // The wave envelope keeps at least one step: its length slider starts there.
        r.advanced(SccEnvelopeKind.WAVE, Row.LENGTH)
        r.tap(r.controlX(Row.LENGTH, 1), r.controlY(Row.LENGTH))
        assertEquals(listOf(1), r.sound()!!.wave.values)
        assertEquals("Set wave length", session.undoLabel)
        session.undo()
        assertSame(before, session.song)
    }

    @Test
    fun aWideListsControlsStandBesideTheirLabelsAndMakeTheSameEdits() {
        custom()
        val r = Rig(1280, 800, PaneZoom.SMALL, slot = 14).advanced(SccEnvelopeKind.VOLUME, Row.PRESET)
        assertTrue(r.painter.settings.inline)
        val before = session.song
        // Every row's control is on screen at once, whichever row the cursor is on.
        for (row in listOf(Row.LISTEN, Row.RESTART, Row.LENGTH, Row.LOOP, Row.RELEASE)) assertTrue("$row", r.painter.settings.hasControl(row.ordinal))
        for (channel in listOf(3, 4, 0, 2)) {
            r.tap(r.controlX(Row.LISTEN, channel), r.controlY(Row.LISTEN))
            assertEquals(channel, r.state.listenChannel)
            assertEquals(r.field(Row.LISTEN), r.state.instField)
        }
        assertSame(before, session.song)
        r.tap(r.controlX(Row.RESTART, 1), r.controlY(Row.RESTART))
        assertTrue(r.sound()!!.restart)
        assertEquals(r.field(Row.RESTART), r.state.instField)
        session.undo(); r.draw()
        r.tap(r.controlX(Row.LOOP, 2), r.controlY(Row.LOOP))
        assertEquals(2, r.sound()!!.volume.loop)
        session.undo(); r.draw()
        r.tap(r.controlX(Row.RELEASE, 11), r.controlY(Row.RELEASE))
        assertEquals(11, r.sound()!!.volume.release)
        session.undo()
        assertSame(before, session.song)
    }

    @Test
    fun aSliderDragIsOneUndoStepThatBringsItsStepsBackAndEndsWithItsPage() {
        custom()
        val r = rig(slot = 14).advanced(SccEnvelopeKind.VOLUME, Row.LENGTH)
        val before = session.song
        val env = before.sccInstrument(14)!!.volume
        val y = r.controlY(Row.LENGTH)
        r.pane.controller.press(Action.AUDITION)
        val heard = auditions.size
        assertTrue(r.down(r.controlX(Row.LENGTH, 0), y))
        assertEquals(0, r.sound()!!.volume.values.size)
        assertNotNull(r.panel.cancelTouch)
        // Sliding back out restores the steps that were cut: every length is taken from the envelope as it was.
        val at = (1..255).first { n -> runCatching { r.controlX(Row.LENGTH, n) }.isSuccess && n >= env.values.size }
        r.move(r.controlX(Row.LENGTH, at), y)
        assertEquals(SccEnvelopes.withLength(SccEnvelopeKind.VOLUME, env, at), r.sound()!!.volume)
        assertEquals(env.values, r.sound()!!.volume.values.take(env.values.size))
        r.up()
        r.pane.controller.release(Action.AUDITION)
        assertTrue(auditions.size >= heard + 2)
        assertNull(r.panel.cancelTouch)
        session.undo()
        assertSame(before, session.song)
        // A drag on the length stops when another page is shown under it.
        r.draw()
        assertTrue(r.down(r.controlX(Row.LENGTH, 0), y))
        SccInstrumentView.showPage(r.pane.controller, SccEnvelopeKind.ARPEGGIO.ordinal)
        val shown = session.song
        r.move(r.box(r.rowId(Row.LENGTH)).right.toInt() - 8, y)
        r.up()
        assertSame(shown, session.song)
        session.undo()
        assertSame(before, session.song)
    }

    @Test
    fun aRowOfAnEmptySlotOnlyFocuses() {
        val r = rig(slot = 40).advanced(SccEnvelopeKind.VOLUME, Row.LENGTH)
        val before = session.song
        for (row in listOf(Row.NAME, Row.PRESET, Row.RESTART, Row.LENGTH, Row.LOOP, Row.RELEASE)) {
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
        val r = rig(slot = 14).advanced(SccEnvelopeKind.VOLUME, Row.LOOP)
        val before = session.song
        for (page in listOf(SccEnvelopeKind.ARPEGGIO, SccEnvelopeKind.PITCH, SccEnvelopeKind.WAVE, SccEnvelopeKind.VOLUME)) {
            r.tap(SccCartSoundPainter.PAGE + page.ordinal)
            assertEquals(page.ordinal, r.state.envelope)
            assertEquals(Row.LOOP, SccInstrumentView.row(r.state))
        }
        // A row the new page lacks: the cursor goes where the controller puts it.
        r.advanced(SccEnvelopeKind.VOLUME, Row.RELEASE)
        r.tap(SccCartSoundPainter.PAGE + SccEnvelopeKind.WAVE.ordinal)
        assertEquals(Row.LOOP, SccInstrumentView.row(r.state))
        assertSame(before, session.song)
    }

    @Test
    fun theStepsAreDrawnWithAFingerAsOneUndoStepLikeTheOriginalPlot() {
        custom()
        for (kind in SccEnvelopeKind.entries) {
            val r = rig(slot = 14).advanced(kind, Row.LENGTH)
            val before = session.song
            val env = kind.of(before.sccInstrument(14)!!)
            val plot = r.painter.steps
            assertTrue(r.painter.targets.at(plot.columnOf(0) + 1, plot.rowOf(plot.hi)) == SccCartSoundPainter.PLOT)
            // Step 2 to the top of the scale, then across steps 3 and 4 to the bottom.
            val top = plot.hi.coerceAtMost(kind.range.last)
            val low = plot.lo.coerceAtLeast(kind.range.first)
            assertTrue(r.down(plot.columnOf(2) + 1, plot.rowOf(top)))
            assertEquals(r.field(Row.STEPS), r.state.instField)
            assertEquals(2, r.state.envStep)
            assertEquals("$kind", SccEnvelopes.withValue(kind, env, 2, top), kind.of(r.sound()!!))
            r.move(plot.columnOf(3) + 1, plot.rowOf(low))
            r.move(plot.columnOf(4) + 1, plot.rowOf(low))
            r.up()
            val drawn = kind.of(r.sound()!!)
            assertEquals("$kind", maxOf(5, env.values.size), drawn.values.size)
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
                r.up()
                assertEquals(n + 1, kind.of(r.sound()!!).values.size)
                assertEquals(top, kind.of(r.sound()!!).values[n])
                session.undo()
            }
            assertSame(before, session.song)
        }
        // On an empty slot the first stroke makes the sound, starting from what the slot shows.
        val empty = rig(slot = 40).advanced(SccEnvelopeKind.VOLUME, Row.LENGTH)
        val before = session.song
        val plot = empty.painter.steps
        assertTrue(empty.down(plot.columnOf(1) + 1, plot.rowOf(3)))
        empty.up()
        assertEquals(SccEnvelopes.withValue(SccEnvelopeKind.VOLUME, defaultSccInstrument(40).volume, 1, 3), empty.sound()!!.volume)
        session.undo()
        assertSame(before, session.song)
    }

    @Test
    fun theWavePagesScaleEndsJustAboveTheHighestWaveAndAFingerGoesOnUpPastIt() {
        custom() // plays waves 01 to 05
        val r = rig(slot = 14).advanced(SccEnvelopeKind.WAVE, Row.STEPS)
        val plot = r.painter.steps
        assertEquals(1, plot.lo)
        assertEquals("a song's few waves are not a flat line", 16, plot.hi)
        val before = session.song
        // On the graph a finger draws the wave on its row; above the graph it goes on up the waves at the same pace.
        val x = plot.columnOf(1) + 1
        val unit = (plot.graphBottom - plot.graphTop) / 15
        assertTrue(unit >= 2)
        assertTrue(r.down(x, plot.rowOf(12)))
        assertEquals(12, r.sound()!!.wave.values[1])
        r.move(x, plot.graphTop - 4 * unit); r.draw()
        assertEquals(20, r.sound()!!.wave.values[1])
        assertEquals("the scale stays put under the finger", 16, plot.hi)
        r.move(x, plot.graphTop - 1000)
        assertEquals(SccSound.WAVES, r.sound()!!.wave.values[1])
        r.up(); r.draw()
        assertEquals("and reaches the new wave once the finger is lifted", SccSound.WAVES, plot.hi)
        assertEquals("Draw wave", session.undoLabel)
        session.undo()
        assertSame(before, session.song)
        // The other pages keep the whole of their range.
        r.advanced(SccEnvelopeKind.VOLUME, Row.STEPS)
        assertEquals(0, plot.lo); assertEquals(15, plot.hi)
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
        r.up()
        assertFalse(r.pane.controller.auditionHeld)
        assertEquals(released + 1, releases)
        // A Listen already held on the controller is left alone by the touch.
        r.pane.controller.press(Action.AUDITION)
        assertTrue(r.down(r.cx(CartSound.LISTEN), r.cy(CartSound.LISTEN)))
        r.up()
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
        session.setSccInstrument(3, SccSoundMacros.apply(1, session.song.sccInstrument(3)!!, 2), "t"); basic.draw()
        basic.pane.controller.press(Action.AUDITION); basic.draw(); basic.now += 100; basic.draw()
        basic.pane.controller.release(Action.AUDITION)
        basic.advanced(SccEnvelopeKind.VOLUME, Row.STEPS)
        session.editSccEnvelope(3, SccEnvelopeKind.VOLUME, "t") { SccEnvelopes.withValue(SccEnvelopeKind.VOLUME, it, 0, 3) }; basic.draw()
        basic.advanced(SccEnvelopeKind.WAVE, Row.STEPS); basic.state.envStep = 1; basic.draw()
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
        session.setSccInstrument(2, SccSoundMacros.apply(3, session.song.sccInstrument(2)!!, 0), "t"); full.draw() // value flash
        assertTrue(full.frames > 0)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals(0, full.frames)
        // While a held sound lasts the display follows it; one that has died away leaves it still.
        session.setSccInstrument(2, SccInstrument(name = "Held", volume = env(12, 10, 8, loop = 2)), "t")
        full.now += 1_000; full.draw()
        full.pane.controller.press(Action.AUDITION); full.draw()
        full.now += 5_000; full.frames = 0; full.draw()
        assertTrue("a held tone keeps the display moving", full.frames > 0)
        full.pane.controller.release(Action.AUDITION)
        session.setSccInstrument(2, SccInstrument(name = "Pluck", volume = env(12, 8, 4, 0)), "t")
        full.now += 1_000; full.draw()
        full.pane.controller.press(Action.AUDITION); full.draw()
        full.now += 5_000; full.frames = 0; full.draw()
        assertEquals("a pluck that has faded leaves the display still", 0, full.frames)
        full.pane.controller.release(Action.AUDITION)
        // An empty slot has nothing to play: Listen there moves nothing.
        full.state.instrument = 40; full.draw()
        full.now += 1_000; full.draw()
        full.pane.controller.press(Action.AUDITION); full.draw()
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals(0, full.frames)
        full.pane.controller.release(Action.AUDITION)
        // The same on Advanced: a changed step flashes and settles.
        full.state.instrument = 14
        full.advanced(SccEnvelopeKind.VOLUME, Row.STEPS)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals(0, full.frames)
        session.editSccEnvelope(14, SccEnvelopeKind.VOLUME, "t") { SccEnvelopes.withValue(SccEnvelopeKind.VOLUME, it, 1, 2) }; full.draw()
        assertTrue(full.frames > 0)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals(0, full.frames)
    }

    @Test
    fun fullAtRestDrawsThePixelsOfBasic() {
        val faces = listOf<SccEnvelopeKind?>(null) + SccEnvelopeKind.entries
        for (page in faces) for (slot in listOf(1, 12, 40)) {
            fun draw(palette: Palette): RasterSurface {
                val surface = RasterSurface(1024, 768)
                var now = 0L
                val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = slot, listenChannel = 3)
                if (page != null) { state.soundPanel("scc").advanced = true; state.envelope = page.ordinal; state.instField = 4 }
                val pane = PaneView(EditorSession(SccSystem.demo()), state, 1f, surface, { now }, {})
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
        val faces = listOf<SccEnvelopeKind?>(null) + SccEnvelopeKind.entries
        for ((w, h, zoom) in listOf(displays[0], displays[4])) for (slot in listOf(14, 6, 40)) for (page in faces) {
            val r = Rig(w, h, zoom, Palette.CARTRIDGE, slot)
            r.state.listenChannel = if (slot == 6) 3 else 0
            // Slot 14's Sound face with the cursor on the strip, whose caps then name Left and Right.
            if (page == null) { r.state.instField = if (slot == 14) SoundFaceBinding.STRIP else 3; r.draw() } else r.advanced(page, Row.STEPS)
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
            println("scc-cart-alloc $where: $perFrame bytes a frame, ${r.surface.rects / 501} rectangles")
            assertTrue("$where allocates $perFrame bytes a frame", perFrame <= AllocationBudget.bytes)
        }
    }

    @Test
    fun theControllersOwnFrameWorkAllocatesNothingEither() {
        // The view's normalise() runs before every frame: an empty slot's envelope is read without making its sound.
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        for (slot in listOf(1, 40)) for (page in SccEnvelopeKind.entries) for (advanced in listOf(false, true)) {
            val r = rig(slot = slot)
            if (advanced) r.advanced(page, Row.LENGTH)
            repeat(300) { SccInstrumentView.normalise(r.pane.controller) }
            // The least of three rounds: the JVM now and then charges a one-off few kilobytes of its own to the thread.
            var perCall = Long.MAX_VALUE
            repeat(3) {
                val before = bean.getThreadAllocatedBytes(thread)
                repeat(200) { SccInstrumentView.normalise(r.pane.controller) }
                perCall = minOf(perCall, (bean.getThreadAllocatedBytes(thread) - before) / 200)
            }
            assertTrue("slot $slot $page: normalise allocates $perCall bytes", perCall <= AllocationBudget.bytes)
        }
        // And it settles the step cursor exactly as before: on an empty slot against the sound its first edit starts from.
        val r = rig(slot = 40).advanced(SccEnvelopeKind.VOLUME, Row.STEPS)
        r.state.envStep = 999
        SccInstrumentView.normalise(r.pane.controller)
        assertEquals(SccInstrumentView.lastStep(defaultSccInstrument(40).volume), r.state.envStep)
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
    fun aWholePaneOfEitherChipIsDrawnInTheCartridgeLookWithNoPlatformText() {
        // What ColourThemeTest asks of every ported view: the pane's ground first, its lettering as filled rectangles.
        for (system in listOf(SccSystem, SccPlusSystem)) for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) for (advanced in listOf(false, true)) {
            val surface = Fills()
            val state = ViewState(kind = ViewKind.INSTRUMENT)
            state.soundPanel("scc").advanced = advanced
            val pane = PaneView(EditorSession(system.blank()), state, 1f, surface, { 0L }, {})
            pane.palette = palette
            pane.draw(1024, 768)
            assertEquals(palette.BG, surface.colours.first())
            assertTrue(surface.colours.contains(palette.TEXT))
            assertEquals("${system.id} ${palette.id}: no platform text", 0, surface.texts)
            // The display is the Wave view's: its paper, its cyan, its black windows.
            assertTrue(surface.colours.contains(SccCartWavePainter.LOOK.paper))
            assertTrue(surface.colours.contains(SccCartWavePainter.LOOK.fill))
            assertTrue(surface.colours.contains(SccCartWavePainter.LOOK.cell))
        }
        // The other colour themes still get the original painter.
        val surface = Fills()
        val pane = PaneView(EditorSession(SccSystem.blank()), ViewState(kind = ViewKind.INSTRUMENT), 1f, surface, { 0L }, {})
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
        val faces = listOf<SccEnvelopeKind?>(null) + SccEnvelopeKind.entries
        for (page in faces) for ((width, height) in listOf(1024 to 768, 1280 to 800)) {
            fun draw(surface: Surface) {
                var now = 0L
                val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = 12, listenChannel = 4)
                if (page != null) { state.soundPanel("scc").advanced = true; state.envelope = page.ordinal; state.instField = 3 }
                val pane = PaneView(EditorSession(SccSystem.demo()), state, 1f, surface, { now }, {})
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
