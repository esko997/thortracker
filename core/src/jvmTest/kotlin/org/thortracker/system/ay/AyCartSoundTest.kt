package org.thortracker.system.ay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
import org.thortracker.system.ay.AyInstrumentView.Page
import org.thortracker.system.ay.AyInstrumentView.Row
import org.thortracker.system.nes.NesEnvelope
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
import org.thortracker.ui.cart.CartWords

/**
 * The AY-3-8910 / YM2149 instrument editor in the Cartridge look: its layout on every device's canvas, its touch
 * targets, that a touch makes the same edit as the same touch (or the same button) on the original screen, and that
 * the display draws the chip as it is, in the colours of the machine the song is for.
 */
class AyCartSoundTest {
    private val session = EditorSession(AyZx128System.demo())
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
        val width: Int = 1024, val height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL, palette: Palette = Palette.CARTRIDGE_BASIC, slot: Int = 1,
        val of: EditorSession = session,
    ) {
        val state = ViewState(kind = ViewKind.INSTRUMENT, zoom = zoom, instrument = slot)
        val surface = Counting(width, height)
        var now = 0L
        var frames = 0
        val pane = PaneView(of, state, 2f, surface, { now }, { frames++ }).also { it.palette = palette; it.controllerFocused = true }
        val painter = AyInstrumentView.cartPainter(pane) as AyCartSoundPainter
        val px get() = pane.px
        val bottom get() = px.h - Cart.FOOTER
        val panel get() = state.soundPanel("ay")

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
        fun advanced(page: Page = Page.SOUND, row: Row? = null): Rig {
            panel.advanced = true
            state.envelope = page.ordinal
            state.instField = if (row == null) 0 else AyInstrumentView.rows(state).indexOf(row)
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
        fun sound(): AyInstrument? = of.song.ayInstrument(state.instrument)
        fun rowId(row: Row) = AyCartSoundPainter.ROW + row.ordinal
        fun field(row: Row) = AyInstrumentView.rows(state).indexOf(row)

        /** Where choice [k] of Sound control [control] is, laid out as the painter lays it out: a chip, a grid cell or a place on a slider. */
        fun place(control: Int, k: Int): Pair<Int, Int> {
            val b = box(AyCartSoundPainter.CONTROL + control)
            val count = AySoundControl.entries[control].maximum + 1
            val left = b.left.toInt() + 10
            val w = b.width().toInt()
            return when (AyCartSoundPainter.LAYOUT[control]) {
                AyCartSoundPainter.SLIDER -> (left + 2 + k * (w - 14 - 5) / (count - 1)) to (b.top.toInt() + 32)
                AyCartSoundPainter.GRID -> {
                    val pitch = ((w - 14) / AyCartSoundPainter.GRID_COLUMNS).coerceAtMost(30)
                    (left + (k % AyCartSoundPainter.GRID_COLUMNS) * pitch + pitch / 2) to (b.top.toInt() + 13 + (k / AyCartSoundPainter.GRID_COLUMNS) * 14 + 6)
                }
                else -> {
                    val pitch = ((w - 14) / count).coerceAtMost(30)
                    (left + k * pitch + pitch / 2) to (b.top.toInt() + 26 + 6)
                }
            }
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

        /** The values row [row]'s slider gives across its columns: what a finger can reach. */
        fun reachable(row: Row): List<Int> {
            val b = box(rowId(row))
            val y = controlY(row)
            return (b.left.toInt() until b.right.toInt()).filter { painter.settings.controlAt(row.ordinal, it, y) }.map { painter.settings.valueAt(row.ordinal, it) }.distinct()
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

    private fun slot(name: String) = AyPresets.ALL.indexOfFirst { it.name == name } + 1

    /** A sound with a loop, a release and every envelope in use, in slot 20. */
    private fun custom(slot: Int = 20, envelope: AyEnvelopeSettings = AyEnvelopeSettings.OFF, s: EditorSession = session): AyInstrument {
        val ins = AyInstrument(
            name = "Fixture", volume = env(15, 13, 11, 9, 8, 9, 10, 9, 8, 6, 4, 2, 0, loop = 4, release = 9),
            arpeggio = env(0, 0, 4, 4, 7, 7, 12, 12, -5, -5, loop = 2), pitch = env(0, 6, 12, 24, 40, 24, 12, 0, -12, -40),
            mixer = env(3, 3, 1, 1, 2, 0, loop = 2), noise = env(1, 4, 9, 16, 25, 31, 12, loop = 3), envelope = envelope, sweep = AySweep(24, -3, 40),
        )
        s.setAyInstrument(slot, ins, "Fixture")
        return ins
    }

    private val pages = listOf<Page?>(null) + AyInstrumentView.PAGES

    // ---- layout ------------------------------------------------------------------------------------------------

    @Test
    fun everyTargetHasItsOwnPlaceInsideTheCanvasOnEveryDevice() {
        custom()
        for (variant in listOf(AyVariant.ZX128, AyVariant.ATARI_ST)) {
            val s = if (variant == AyVariant.ZX128) session else EditorSession(variant.system.demo()).also { custom(s = it) }
            for ((w, h, zoom) in displays) for (page in pages) for (sound in listOf(20, slot("Sync buzzer"))) {
                val r = Rig(w, h, zoom, slot = sound, of = s)
                if (page == null) { r.state.instField = 2; r.draw() } else r.advanced(page, Row.LISTEN)
                val where = "$variant ${r.px.w}x${r.px.h} ${page ?: "Sound"} slot $sound"
                assertEquals("$where draws only rectangles", 0, r.surface.other)
                assertEquals("$where stays inside the pane", 0, r.surface.outside)
                assertEquals("$where draws whole canvas pixels", 0, r.surface.ragged)
                assertTrue("$where draws", r.surface.rects > 200)

                val chrome = listOf(CartSound.TAB, CartSound.TAB + 1, CartSound.NAME, CartSound.PREVIOUS, CartSound.NEXT, CartSound.LISTEN) +
                    (0 until r.painter.slotCount).map { CartSound.SLOT + it }
                val own = when {
                    page == null -> (0 until AyCartSoundPainter.CONTROLS).map { AyCartSoundPainter.CONTROL + it } + (0..2).map { AyCartSoundPainter.PAD + it }
                    else -> AyInstrumentView.rows(r.state).filter { it != Row.SLOT }.map { r.rowId(it) } + AyInstrumentView.PAGES.indices.map { AyCartSoundPainter.PAGE + it } +
                        (if (page.envelope != null) listOf(AyCartSoundPainter.PLOT) else emptyList()) +
                        (if (page == Page.ENVELOPE) (0..15).map { AyCartSoundPainter.SHAPE + it } else emptyList()) +
                        (if (r.has(AyCartSoundPainter.PAD)) (0..2).map { AyCartSoundPainter.PAD + it } else emptyList())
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
                    assertEquals("$where steps", page.envelope != null, r.has(AyCartSoundPainter.PLOT))
                    assertEquals("$where R13 table", page == Page.ENVELOPE, r.has(AyCartSoundPainter.SHAPE))
                    // Every row of the page is on screen at once: the list never has to scroll.
                    assertFalse("$where list scrolls", r.painter.settings.scrolling)
                }
            }
        }
    }

    @Test
    fun controlsStandInTheOrderTheDPadWalksThem() {
        for ((w, h, zoom) in displays) {
            val r = Rig(w, h, zoom)
            r.draw()
            // Sound: Left and Right walk the controls, which stand left to right in one row under the display.
            val controls = (0 until AyCartSoundPainter.CONTROLS).map { r.box(AyCartSoundPainter.CONTROL + it) }
            for (i in 1 until controls.size) {
                assertTrue(controls[i].left >= controls[i - 1].right)
                assertEquals(controls[0].top, controls[i].top)
            }
            // A control's choices run left to right, then down, in the order Edit with Left and Right steps them.
            for (c in 0 until AyCartSoundPainter.CONTROLS) {
                val max = AySoundControl.entries[c].maximum
                for (k in 1..max) {
                    val (x0, y0) = r.place(c, k - 1)
                    val (x1, y1) = r.place(c, k)
                    assertTrue("control $c choice $k follows ${k - 1}", y1 > y0 || (y1 == y0 && x1 > x0))
                }
            }
            // The channels stand A, B, C from the left.
            for (i in 1..2) assertTrue(r.box(AyCartSoundPainter.PAD + i).left >= r.box(AyCartSoundPainter.PAD + i - 1).right)
            // Advanced: Up and Down walk the faces, the slot, then the settings, which stand top to bottom.
            for (page in AyInstrumentView.PAGES) {
                r.advanced(page)
                val rows = AyInstrumentView.rows(r.state).filter { it != Row.SLOT }.map { r.box(r.rowId(it)) }
                assertTrue(r.box(CartSound.TAB).bottom <= r.box(CartSound.SLOT).top + 1)
                assertTrue(r.box(CartSound.SLOT).bottom <= rows[0].top)
                for (i in 1 until rows.size) assertTrue(rows[i].top >= rows[i - 1].bottom)
                // The pages stand left to right in the order the page buttons walk them, right of the list.
                val tabs = AyInstrumentView.PAGES.indices.map { r.box(AyCartSoundPainter.PAGE + it) }
                assertTrue(tabs[0].left >= rows[0].right)
                for (i in 1 until tabs.size) assertTrue(tabs[i].left >= tabs[i - 1].right)
            }
            r.advanced(Page.VOLUME)
            assertTrue(r.painter.steps.columnOf(1) > r.painter.steps.columnOf(0))
            // The expert page's table: the eight shapes in R13 order, the order Edit with Left and Right steps them.
            r.advanced(Page.ENVELOPE)
            for (v in 9..15) assertTrue(r.box(AyCartSoundPainter.SHAPE + v).left >= r.box(AyCartSoundPainter.SHAPE + v - 1).right)
            for (v in 0..7) assertTrue("the other names stand over the shapes", r.box(AyCartSoundPainter.SHAPE + v).bottom <= r.box(AyCartSoundPainter.SHAPE + v + 8).top)
        }
    }

    @Test
    fun extraRoomGoesToTheDisplay() {
        val small = rig(slot = slot("Buzzer bass"))
        val large = rig(1280, 800, PaneZoom.SMALL, slot = slot("Buzzer bass"))
        // Sound: the control row keeps its height; the display above it takes the rest.
        assertEquals(small.box(AyCartSoundPainter.CONTROL).height(), large.box(AyCartSoundPainter.CONTROL).height())
        assertTrue(large.box(AyCartSoundPainter.CONTROL).top - small.box(AyCartSoundPainter.CONTROL).top > 100)
        // The envelope is drawn larger and for longer: taller levels, and a fourth ramp where there is the width.
        assertEquals(3, small.painter.scopeRamps)
        assertEquals(4, large.painter.scopeRamps)
        assertTrue(large.painter.scopeUnit > small.painter.scopeUnit)
        assertTrue(small.painter.scopeUnit >= 3)
        // Advanced: the list stays a list's width; the picture grows both ways.
        small.advanced(Page.VOLUME); large.advanced(Page.VOLUME)
        val row = small.rowId(Row.LENGTH)
        assertTrue(large.box(row).width() - small.box(row).width() <= 80)
        assertTrue(large.box(AyCartSoundPainter.PLOT).width() - small.box(AyCartSoundPainter.PLOT).width() > 150)
        assertTrue(large.box(AyCartSoundPainter.PLOT).height() - small.box(AyCartSoundPainter.PLOT).height() > 100)
        // A wide list shows its controls beside the labels; the smallest only the focused row's.
        assertTrue(large.painter.settings.inline)
        assertFalse(small.painter.settings.inline)
        // A page whose rows leave room under them shows the rail and the channels there; the curated page's twelve rows do not on the smallest canvas.
        assertTrue(small.has(AyCartSoundPainter.PAD))
        small.advanced(Page.SOUND)
        assertFalse(small.has(AyCartSoundPainter.PAD))
        large.advanced(Page.SOUND)
        assertTrue(large.has(AyCartSoundPainter.PAD))
    }

    @Test
    fun theEnvelopeIsDrawnAtTheChipsResolution() {
        // Sixteen levels a ramp on the AY chips, thirty-two on the YM2149: a step is never less than a column, a level never less than a row.
        for (variant in AyVariant.entries) for ((w, h, zoom) in displays) {
            val r = Rig(w, h, zoom, slot = slot("Buzzer bass"), of = EditorSession(variant.system.demo()))
            r.draw()
            val steps = if (variant.ym) 32 else 16
            assertEquals(steps, AyInstrumentView.rampSteps(variant))
            assertTrue("$variant ${r.px.w}: a column a step", r.painter.scopeStep >= 1)
            assertTrue("$variant ${r.px.w}: a row a level", r.painter.scopeUnit >= 1)
            assertTrue("$variant ${r.px.w}: three ramps at least", r.painter.scopeRamps >= 3)
            // The picture fits its window: the ramps' columns beside the scale, inside the display.
            assertTrue(16 + r.painter.scopeRamps * steps * r.painter.scopeStep + 3 <= r.px.w - 16 - 8 - 80)
            r.advanced(Page.ENVELOPE, Row.RAW_SHAPE)
            assertTrue(r.painter.scopeStep >= 1 && r.painter.scopeUnit >= 1 && r.painter.scopeRamps >= 3)
        }
    }

    @Test
    fun theSevenPageTabsStayOnTheTitleBarEvenBelowTheSmallestDevice() {
        // 320 x 240 is the least a canvas is ever divided down to; the tabs stand closer there rather than run off the bar.
        for ((w, h, zoom) in displays + Triple(960, 720, PaneZoom.NORMAL)) for (page in AyInstrumentView.PAGES) {
            custom()
            val r = Rig(w, h, zoom, slot = 20).advanced(page, Row.PAGE)
            val last = r.box(AyCartSoundPainter.PAGE + AyInstrumentView.PAGES.size - 1)
            assertTrue("${r.px.w}x${r.px.h} $page: the last tab ends at ${last.right}", last.right <= r.px.w - 8 - AyCartScreen.EDGE + 1)
            for (i in 1 until AyInstrumentView.PAGES.size) assertTrue(r.box(AyCartSoundPainter.PAGE + i).left >= r.box(AyCartSoundPainter.PAGE + i - 1).right)
        }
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
            assertTrue(first >= 1 && first + r.painter.slotCount - 1 <= AySystem.SLOTS)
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
        check(CartWords.MODE); check(CartWords.NAME); check(AyCartWords.LISTEN); check(AyCartWords.LISTEN_STEREO)
        check(CartWords.slot(edit)); check(CartWords.emptySlot(edit))
        val shapes = listOf(0) + AyRules.SHAPES
        val sounds = AyPresets.ALL.map { it.instrument } + shapes.flatMap { shape ->
            listOf(
                AyInstrument(envelope = AyEnvelopeSettings(shape = shape, auto = true, octave = -8, sync = true)),
                AyInstrument(envelope = AyEnvelopeSettings(shape = shape, auto = true, octave = 7)),
                AyInstrument(envelope = AyEnvelopeSettings(shape = shape, auto = false, period = 65535), mixer = env(0), pitchRelative = true),
                AyInstrument(envelope = AyEnvelopeSettings(shape = shape, octave = 1), mixer = env(3, 2), noise = env(31, 0), sweep = AySweep(-96, 96, 255),
                    volume = env(15, 8, 0, loop = 0, release = 2), arpeggio = env(0, 12, loop = 0), pitch = env(1, 2, 3, loop = 1)),
                AyInstrument(envelope = AyEnvelopeSettings(shape = shape), mixer = env(2), noise = env(31), sweep = AySweep(1, 0, 1)),
                AyInstrument(envelope = AyEnvelopeSettings(shape = shape), mixer = env(2)),
            )
        }
        for (variant in AyVariant.entries) for (ins in sounds) {
            for (c in AySoundControl.entries) check(AyCartWords.control(c, ins))
            for (page in AyInstrumentView.PAGES) check(AyCartWords.page(page, ins))
            check(AyCartWords.preset(ins, editLr, clear)); check(AyCartWords.gates(ins)); check(AyCartWords.noisePeriod(variant, ins)); check(AyCartWords.shapeRow(ins)); check(AyCartWords.rawShape(ins))
            check(AyCartWords.period(ins, edit)); check(AyCartWords.sync(ins)); check(AyCartWords.auto(ins)); check(AyCartWords.octaveRow(ins))
            check(AyCartWords.rawPeriod(ins)); check(AyCartWords.mode(ins))
            for (row in listOf(Row.SWEEP_START, Row.SWEEP_END, Row.SWEEP_SPEED)) for (time in listOf("0.5 ms", "133 ms", "12.5 s")) check(AyCartWords.sweep(row, ins, time))
            for (kind in AyEnvelopeKind.entries) {
                check(AyCartWords.envelope(kind, ins))
                check(AyCartWords.loop(ins.steps(kind)))
                check(AyCartWords.release(ins.steps(kind)))
                for (n in listOf(0, 1, 8, 256)) check(AyCartWords.length(kind, n, n * 20))
            }
        }
        for (list in listOf(AyCartWords.CONTROL, AyCartWords.CONTROL_SHORT, AyCartWords.OFF_VALUE, AyCartWords.OFF_SHORT, AyCartWords.CUSTOM, AyCartWords.CUSTOM_SHORT,
            AyCartWords.PAGE, AyCartWords.PAGE_SHORT, AyCartWords.CHANNEL, AyCartWords.SIDE, AyCartWords.ON_OFF, AyCartWords.AUTO, AyCartWords.RELATIVE, AyCartWords.ROW,
            AyCartWords.SHARED_BOTH, AyCartWords.SHARED_ENVELOPE, AyCartWords.SHARED_NOISE, AyCartWords.SHARED_INHERIT, AyCartWords.SHARED_NONE, AyCartWords.BUZZER_LEVEL,
            AyCartWords.NOISE_SHARED, AyCartWords.VOLUME_CAPTION, AyCartWords.HALF_SECOND, AyCartWords.EMPTY) + AyCartWords.CHOICE.toList()) for (word in list) {
            letters(word)
            assertEquals("\"$word\" is in capitals", word.uppercase(), word)
        }
        for (shape in shapes) { letters(AyCartWords.shape(shape)); letters(AyCartWords.shape(shape, brief = true)) }
        for (variant in AyVariant.entries) letters("${variant.label} · ${variant.chip}".uppercase())
        letters("≈ — ► ! ? T+N R6 J+7 J-8")
        // A warning that fits the Sound face's banner on the smallest canvas says whose the generator is and who wins.
        val room = (341 - 16 - 8 - 17) / CartFont.ADVANCE
        for (list in listOf(AyCartWords.SHARED_BOTH, AyCartWords.SHARED_ENVELOPE, AyCartWords.SHARED_NOISE)) {
            val shown = list.first { it.length <= room }
            assertTrue("\"$shown\" says who wins", shown.contains("LATEST NOTE WINS"))
        }
    }

    // ---- the chip's pictures -----------------------------------------------------------------------------------

    @Test
    fun theStaircaseIsTheEnvelopeTheChipSteps() {
        // The picture's level at every step is the one the editor's own table gives, for all sixteen R13 values at both resolutions.
        for (r13 in 0..15) for (steps in listOf(16, 32)) for (ramps in 1..6) {
            val levels = AyInstrumentView.shapeLevels(r13, steps, ramps)
            for (i in levels.indices) assertEquals("R13 $r13, $steps levels, step $i", levels[i], AyCartScreen.level(r13, steps, i))
        }
        // The eight low values are other names: 0-3 play as 9, 4-7 as F, and the eight shapes all differ within two ramps.
        for (r13 in 0..7) for (i in 0 until 64) assertEquals(AyCartScreen.level(AyInstrumentView.canonicalShape(r13), 16, i), AyCartScreen.level(r13, 16, i))
        val pictures = (8..15).map { r13 -> (0 until 32).map { AyCartScreen.level(r13, 16, it) } }
        assertEquals(8, pictures.distinct().size)
        // The staircase's height: a row a level, and a second row for the line from three rows a level up.
        assertEquals(16, AyCartScreen.stairRows(16, 1)); assertEquals(32, AyCartScreen.stairRows(32, 1)); assertEquals(47, AyCartScreen.stairRows(16, 3))
    }

    @Test
    fun theNoisePictureIsTheChipsShiftRegister() {
        // A 17-bit register fed by bit 0 xor bit 3 and read at bit 0: each bit is the xor of the ones 17 and 14 before it.
        for (i in 0 until 200) assertEquals("bit ${i + 17}", AyCartScreen.noiseBit(i) != AyCartScreen.noiseBit(i + 3), AyCartScreen.noiseBit(i + 17))
        val ones = (0 until 200).count { AyCartScreen.noiseBit(it) }
        assertTrue("the stretch shown is noise, not the seed's run of zeros: $ones of 200", ones in 70..130)
    }

    /** Every colour [look] may put on its display. */
    private fun colours(look: AyCartLook): Set<Int> = setOf(
        look.border, look.paper, look.ink, look.quiet, look.rule, look.bar, look.barInk, look.barQuiet, look.barRule, look.plate, look.plateInk,
        look.well, look.wellInk, look.wellQuiet, look.wellRule, look.env, look.envFill, look.noise, look.noiseFill, look.own, look.ownFill,
        look.pitch, look.pitchFill, look.loop, look.loopFill, look.release, look.alarm, look.alarmInk, look.cursor, look.held, look.flash,
    )

    /** The colours of every canvas pixel in the box, read from a pane drawn into [surface]. */
    private fun pixels(surface: RasterSurface, pane: PaneView, x: Int, y: Int, w: Int, h: Int): Set<Int> {
        val seen = HashSet<Int>()
        for (cy in y until y + h) for (cx in x until x + w) seen += surface.image.getRGB(pane.px.px(cx).toInt() + 1, pane.px.py(cy).toInt() + 1) or 0xFF000000.toInt()
        return seen
    }

    private fun raster(variant: AyVariant, slot: Int, advanced: Boolean, page: Page = Page.SOUND, listen: Int = 0, width: Int = 1024, height: Int = 768, prepare: (EditorSession) -> Unit = {}): Pair<RasterSurface, PaneView> {
        val surface = RasterSurface(width, height)
        var now = 0L
        val s = EditorSession(variant.system.demo())
        prepare(s)
        val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = slot)
        state.soundPanel("ay").advanced = advanced
        state.envelope = page.ordinal
        state.listenChannel = listen
        state.instField = 3
        val pane = PaneView(s, state, 1f, surface, { now }, {})
        pane.palette = Palette.CARTRIDGE_BASIC
        pane.draw(width, height)
        now = 60_000L
        surface.clear()
        pane.draw(width, height)
        return surface to pane
    }

    @Test
    fun eachMachinesDisplayIsDrawnOnlyInThatMachinesColours() {
        val seen = HashMap<AyVariant, Set<Int>>()
        for (variant in AyVariant.entries) {
            val look = AyCartScreen.look(variant)
            val allowed = colours(look)
            val all = HashSet<Int>()
            for (sound in listOf(1, slot("Buzzer bass"), slot("Snare"), slot("Kick"), 40)) {
                // Sound: the display runs from under the strip to the controls. Inside its frame, under the title bar's mark, only the machine's colours.
                val (surface, pane) = raster(variant, sound, false)
                val top = CartSound.STRIP_TOP + CartSound.STRIP_HEIGHT + 4
                val controls = pane.px.h - Cart.FOOTER - CartSound.DESCRIPTION_HEIGHT - 6 - AyCartSoundPainter.CONTROL_HEIGHT
                val inside = pixels(surface, pane, 8 + 2, top + 2 + AyCartScreen.BAR + 2, pane.px.w - 16 - 4, controls - 3 - top - 4 - AyCartScreen.BAR - 2)
                assertTrue("$variant slot $sound: ${(inside - allowed).map { Integer.toHexString(it) }}", allowed.containsAll(inside))
                all += inside
                for (page in AyInstrumentView.PAGES) {
                    val (adv, advPane) = raster(variant, sound, true, page)
                    val lw = (advPane.px.w * 36 / 100).coerceIn(130, 204)
                    val tx = 8 + lw + 5
                    val bottom = advPane.px.h - Cart.FOOTER - CartSound.DESCRIPTION_HEIGHT - 6
                    val shown = pixels(adv, advPane, tx + 2, top + 2, advPane.px.w - 8 - tx - 4, bottom - top - 4)
                    assertTrue("$variant slot $sound $page: ${(shown - allowed).map { Integer.toHexString(it) }}", allowed.containsAll(shown))
                    all += shown
                }
            }
            seen[variant] = all
        }
        // And the four are four different screens: each has colours none of the others shows.
        for (a in AyVariant.entries) {
            val others = AyVariant.entries.filter { it != a }.flatMap { seen.getValue(it) }.toSet()
            assertTrue("$a has colours of its own", (seen.getValue(a) - others).size >= 3)
        }
        assertNotEquals(AyCartScreen.ZX.paper, AyCartScreen.ST.paper)
        assertNotEquals(AyCartScreen.CPC.paper, AyCartScreen.MSX.paper)
    }

    @Test
    fun theWarningColourIsWornOnlyByASoundThatTakesASharedGenerator() {
        for (variant in AyVariant.entries) {
            val look = AyCartScreen.look(variant)
            val top = CartSound.STRIP_TOP + CartSound.STRIP_HEIGHT + 4
            // Under the title bar (whose mark has its own colours) the warning colour is the banner, the rail and the other channels' lamps.
            fun wears(sound: Int, listen: Int = 0, prepare: (EditorSession) -> Unit = {}): Boolean {
                val (surface, pane) = raster(variant, sound, false, listen = listen, prepare = prepare)
                val controls = pane.px.h - Cart.FOOTER - CartSound.DESCRIPTION_HEIGHT - 6 - AyCartSoundPainter.CONTROL_HEIGHT
                return look.alarm in pixels(surface, pane, 10, top + 2 + AyCartScreen.BAR + 2, pane.px.w - 20, controls - 3 - top - 4 - AyCartScreen.BAR - 2)
            }
            assertFalse("$variant: a plain tone takes nothing", wears(1))
            assertFalse("$variant: nor does a pluck", wears(slot("Pluck")))
            assertFalse("$variant: an empty slot warns of nothing", wears(40))
            assertTrue("$variant: the buzzer takes the envelope", wears(slot("Buzzer bass")))
            assertTrue("$variant: on whichever channel it is heard", wears(slot("Sync buzzer"), listen = 2))
            assertTrue("$variant: the snare takes the noise period", wears(slot("Snare")))
            assertTrue("$variant: a noise that asks for no period hears whatever the chip holds", wears(slot("Closed hat")) { s ->
                s.editAyEnvelope(slot("Closed hat"), AyEnvelopeKind.NOISE, "t") { NesEnvelope() }
            })
        }
        // What the painter says is what the sound does.
        val r = rig(slot = slot("Buzzer bass"))
        assertTrue(r.painter.hot); assertSame(AyCartWords.SHARED_ENVELOPE, r.painter.banner)
        r.state.instrument = slot("Snare"); r.draw()
        assertTrue(r.painter.hot); assertSame(AyCartWords.SHARED_NOISE, r.painter.banner)
        r.state.instrument = 1; r.draw()
        assertFalse(r.painter.hot); assertSame(AyCartWords.SHARED_NONE, r.painter.banner)
        r.state.instrument = 40; r.draw()
        assertFalse(r.painter.hot); assertSame(AyCartWords.EMPTY, r.painter.banner)
        custom(envelope = AyEnvelopeSettings(shape = 14))
        r.state.instrument = 20; r.draw()
        assertTrue(r.painter.hot); assertSame(AyCartWords.SHARED_BOTH, r.painter.banner)
        session.undo()
        session.editAyEnvelope(slot("Open hat"), AyEnvelopeKind.NOISE, "t") { NesEnvelope() }
        r.state.instrument = slot("Open hat"); r.draw()
        assertTrue(r.painter.hot); assertSame(AyCartWords.SHARED_INHERIT, r.painter.banner)
        session.undo()
    }

    // ---- touch -------------------------------------------------------------------------------------------------

    @Test
    fun pageTabsSwitchFacesWithoutTouchingThePatch() {
        val r = rig()
        val before = session.song
        r.tap(CartSound.TAB + 1)
        assertTrue(r.panel.advanced)
        assertTrue(r.has(AyCartSoundPainter.PAGE))
        r.tap(CartSound.TAB)
        assertFalse(r.panel.advanced)
        assertTrue(r.has(AyCartSoundPainter.CONTROL))
        assertSame(before, session.song)
        assertFalse(session.canUndo)
    }

    @Test
    fun slotsAndTheStepCapsSelectAndPublishLikeTheOriginalBank() {
        val r = rig()
        r.state.instField = 4
        r.state.listenChannel = 0
        r.tap(CartSound.SLOT + 5)
        assertEquals(6, r.state.instrument)
        assertEquals(6, session.selection.instrument)
        assertEquals("Sound keeps its focused control", 4, r.state.instField)
        assertEquals("Listen moves to the channel the slot plays on most, as the original's bank moves it", 1, r.state.listenChannel)
        r.tap(CartSound.NEXT)
        assertEquals(7, r.state.instrument)
        repeat(6) { r.tap(CartSound.PREVIOUS) }
        assertEquals(1, r.state.instrument)
        r.tap(CartSound.PREVIOUS)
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
        assertEquals(before.ayInstrument(1)!!.name, menus.initial)
        menus.accept!!("Renamed")
        assertEquals("Renamed", session.song.ayInstrument(1)!!.name)
        assertEquals("Rename sound", session.undoLabel)
        session.undo()
        assertSame(before, session.song)
        // A rename that arrives after the sound was replaced lands nowhere.
        r.tap(CartSound.NAME)
        session.setAyInstrument(1, before.ayInstrument(1)!!.copy(pitchRelative = true), "Replaced")
        val replaced = session.song
        menus.accept!!("Too late")
        assertSame(replaced, session.song)
        session.undo()
        // An empty slot is named into being, as on the original.
        r.state.instrument = 40; r.draw()
        r.tap(CartSound.NAME)
        assertEquals(defaultAyInstrument(40).name, menus.initial)
        menus.accept!!("New")
        assertEquals(defaultAyInstrument(40).copy(name = "New"), session.song.ayInstrument(40))
        session.undo()
        r.state.instrument = 1; r.draw()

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
        for (sound in listOf(1, slot("Buzzer bass"), slot("Bell"), slot("Snare"))) for (control in AySoundControl.entries) for (k in 0..control.maximum) {
            val r = rig(slot = sound)
            val before = session.song
            val old = r.sound()!!
            val expected = AySoundMacros.apply(control, old, k)
            val (x, y) = r.place(control.ordinal, k)
            r.tap(x, y)
            val where = "slot $sound $control choice $k"
            assertEquals(where, control.ordinal + 2, r.state.instField)
            assertEquals(where, expected, r.sound())
            if (AySoundMacros.enabled(control, old)) assertEquals(where, k, AySoundMacros.value(control, r.sound()!!))
            else assertSame("$where: a control that does not apply only takes the cursor", before, session.song)
            if (expected != old) {
                assertEquals(where, "Set ${control.label}", session.undoLabel)
                session.undo()
            }
            assertSame(where, before, session.song)
        }
    }

    @Test
    fun draggingAcrossASoundControlIsOneUndoStepAndIsHeardWhileListenIsHeld() {
        val r = rig(slot = slot("Buzzer bass"))
        val before = session.song
        val buzz = AySoundControl.BUZZ.ordinal
        val (x1, y1) = r.place(buzz, 1)
        val (x8, y8) = r.place(buzz, 8)
        r.pane.controller.press(Action.AUDITION)
        val heard = auditions.size
        assertTrue(r.down(x1, y1))
        assertNotNull(r.panel.cancelTouch)
        r.painter.move(r.place(buzz, 3).first, y1)
        r.painter.move(x8, y8)
        r.painter.move(x8 + 200, y8 + 60) // past the end: the last choice
        r.painter.up(x8 + 200, y8 + 60)
        r.pane.controller.release(Action.AUDITION)
        assertEquals(8, AySoundMacros.value(AySoundControl.BUZZ, r.sound()!!))
        assertTrue("each change is heard", auditions.size >= heard + 2)
        assertNull(r.panel.cancelTouch)
        assertEquals("Set Buzzer", session.undoLabel)
        session.undo()
        assertSame(before, session.song)
        // A slider: the register's sixteen octaves, and sliding back to where the drag began restores the sound exactly.
        val reg = AySoundControl.REGISTER.ordinal
        val start = AySoundMacros.value(AySoundControl.REGISTER, r.sound()!!)!!
        val (s0, sy) = r.place(reg, start)
        assertTrue(r.down(s0, sy))
        for (k in listOf(0, 15, 3)) {
            r.painter.move(r.place(reg, k).first, sy)
            assertEquals(k, AySoundMacros.value(AySoundControl.REGISTER, r.sound()!!))
        }
        r.painter.move(s0, sy); r.painter.up(s0, sy)
        assertEquals(before.ayInstrument(r.state.instrument), r.sound())
    }

    @Test
    fun aControlThatDoesNotApplyOnlyTakesTheCursorAndAnEmptySlotIsMadeByAChoice() {
        val r = rig(slot = slot("Buzzer bass")) // the buzzer owns the level: Contour waits
        val before = session.song
        assertFalse(AySoundMacros.enabled(AySoundControl.CONTOUR, r.sound()!!))
        val (x, y) = r.place(AySoundControl.CONTOUR.ordinal, 1)
        r.tap(x, y)
        assertEquals(AySoundControl.CONTOUR.ordinal + 2, r.state.instField)
        assertSame(before, session.song)
        assertNull(r.panel.cancelTouch)

        // An empty slot shows the sound it would get. Touching the choice that sound already has changes nothing,
        // as on the original; any other choice makes the sound with it.
        val empty = rig(slot = 40)
        assertNull(empty.sound())
        val would = defaultAyInstrument(40)
        val (ex, ey) = empty.place(AySoundControl.SOURCE.ordinal, AySoundMacros.value(AySoundControl.SOURCE, would)!!)
        empty.tap(ex, ey)
        assertNull(empty.sound())
        val (nx, ny) = empty.place(AySoundControl.SOURCE.ordinal, 2)
        empty.tap(nx, ny)
        assertEquals(AySoundMacros.apply(AySoundControl.SOURCE, would, 2), empty.sound())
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
        val source = AySoundControl.SOURCE.ordinal
        val (x0, y) = r.place(source, 0)
        val (x3, _) = r.place(source, 3)
        assertTrue(r.down(x0, y))
        val dragged = session.song
        AySoundFace.moveSlot(r.pane.controller, 1)
        r.painter.move(x3, y)
        r.painter.up(0, 0)
        assertSame(dragged, session.song)
        r.state.instrument = 2; r.draw()
        assertTrue(r.down(x0, y))
        session.setAyInstrument(2, session.song.ayInstrument(2)!!.copy(pitchRelative = true), "Replaced")
        val replaced = session.song
        r.painter.move(x3, y)
        r.painter.up(0, 0)
        assertSame(replaced, session.song)
        // Switching faces mid-drag ends it too, and so does moving Listen.
        r.draw()
        assertTrue(r.down(x0, y))
        AySoundFace.selectMode(r.pane.controller, true)
        val switched = session.song
        r.painter.move(x3, y)
        assertSame(switched, session.song)
        r.painter.up(0, 0)
        AySoundFace.selectMode(r.pane.controller, false); r.draw()
        assertTrue(r.down(x0, y))
        AySoundFace.listen(r.pane.controller, 1)
        r.painter.move(x3, y)
        assertSame(switched, session.song)
        r.painter.up(0, 0)
    }

    @Test
    fun theChannelPadsMoveListenAsTheOriginalsListenTargetDoes() {
        val r = rig(slot = slot("Buzzer bass"))
        val before = session.song
        r.state.listenChannel = 0; r.draw()
        for (channel in listOf(2, 1, 1, 0)) {
            val revision = r.panel.revision
            r.tap(AyCartSoundPainter.PAD + channel)
            assertEquals(channel, r.state.listenChannel)
            assertTrue("moving Listen ends any drag, as the original does", r.panel.revision > revision)
        }
        // With Listen held the sound is heard again on the new channel; with Edit held the touch uses it up.
        r.pane.controller.press(Action.AUDITION)
        val heard = auditions.size
        r.tap(AyCartSoundPainter.PAD + 2)
        assertEquals(heard + 1, auditions.size)
        r.pane.controller.release(Action.AUDITION)
        r.pane.controller.press(Action.EDIT)
        r.tap(AyCartSoundPainter.PAD + 1)
        assertTrue(r.panel.editBlocked)
        r.pane.controller.release(Action.EDIT)
        assertSame(before, session.song)
        // On Advanced the pads under the list do the same.
        r.advanced(Page.VOLUME, Row.LENGTH)
        r.tap(AyCartSoundPainter.PAD)
        assertEquals(0, r.state.listenChannel)
        assertEquals(r.field(Row.LENGTH), r.state.instField)
        assertSame(before, session.song)
    }

    @Test
    fun advancedRowsFocusOnATouchAndTheirControlsMakeTheControllersEdits() {
        custom()
        val r = rig(slot = 20).advanced()
        val before = session.song
        // A touch on a row moves the cursor there and nothing else, as on the original list.
        for (page in AyInstrumentView.PAGES) {
            r.advanced(page)
            for (row in AyInstrumentView.rows(r.state)) {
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
        r.advanced(Page.SOUND, Row.LISTEN)
        r.tap(r.controlX(Row.LISTEN, 2), r.controlY(Row.LISTEN))
        assertEquals(2, r.state.listenChannel)
        r.tap(r.controlX(Row.LISTEN, 0), r.controlY(Row.LISTEN))
        assertEquals(0, r.state.listenChannel)
        assertSame(before, session.song)

        fun check(row: Row, page: Page, sound: Int, label: String, values: List<Int>? = null, expected: (AyInstrument, Int) -> AyInstrument) {
            r.state.instrument = sound
            r.advanced(page, row)
            val start = session.song
            val old = r.sound()!!
            for (v in values ?: r.reachable(row)) {
                r.tap(r.controlX(row, v), r.controlY(row))
                assertEquals("$row $v", expected(old, v), r.sound())
                if (session.song !== start) { assertEquals("$row $v", label, session.undoLabel); session.undo() }
                assertSame(start, session.song)
                r.draw()
            }
        }
        // Gates: chips in the order the buttons step them.
        check(Row.GATES, Page.SOUND, 1, "Set gates", (0..3).toList()) { old, v -> old.copy(mixer = AyEnvelopes.constant(AyEnvelopeKind.MIXER, AyInstrumentView.GATE_ORDER[v])) }
        // Noise period: a slider whose left end is "none".
        val noise = r.run { state.instrument = slot("Snare"); advanced(Page.SOUND, Row.NOISE_PERIOD); reachable(Row.NOISE_PERIOD) }
        assertEquals((-1..31).toList(), noise.sorted())
        check(Row.NOISE_PERIOD, Page.SOUND, slot("Snare"), "Set noise period") { old, v -> old.copy(noise = AyEnvelopes.constant(AyEnvelopeKind.NOISE, if (v < 0) null else v)) }
        // The shape: off and the eight shapes, on both pages that have it.
        check(Row.SHAPE, Page.SOUND, slot("Sync buzzer"), "Set envelope shape", (0..8).toList()) { old, v -> old.copy(envelope = old.envelope.copy(shape = AyInstrumentView.SHAPE_STEPS[v])) }
        check(Row.RAW_SHAPE, Page.ENVELOPE, 1, "Set envelope shape", (0..8).toList()) { old, v -> old.copy(envelope = old.envelope.copy(shape = AyInstrumentView.SHAPE_STEPS[v])) }
        // Period: the octave of an auto period, the coarse register of a manual one.
        check(Row.PERIOD, Page.SOUND, slot("Sync buzzer"), "Set envelope period", (-8..7).toList()) { old, v -> old.copy(envelope = old.envelope.copy(octave = v)) }
        check(Row.PERIOD, Page.SOUND, slot("Bell"), "Set envelope period") { old, v -> old.copy(envelope = old.envelope.copy(period = (v shl 8) or (old.envelope.period and 255))) }
        check(Row.OCTAVE, Page.ENVELOPE, slot("Buzzer bass"), "Set envelope octave", (-8..7).toList()) { old, v -> old.copy(envelope = old.envelope.copy(octave = v)) }
        check(Row.RAW_PERIOD, Page.ENVELOPE, slot("Envelope tremolo"), "Set envelope period") { old, v -> old.copy(envelope = old.envelope.copy(period = (v shl 8) or (old.envelope.period and 255))) }
        check(Row.SYNC, Page.SOUND, slot("Buzzer bass"), "Set tone sync", listOf(1, 0)) { old, v -> old.copy(envelope = old.envelope.copy(sync = v == 1)) }
        check(Row.SYNC, Page.ENVELOPE, slot("Sync buzzer"), "Set tone sync", listOf(0, 1)) { old, v -> old.copy(envelope = old.envelope.copy(sync = v == 1)) }
        check(Row.AUTO, Page.ENVELOPE, slot("Bell"), "Set envelope period mode", listOf(0, 1)) { old, v -> old.copy(envelope = old.envelope.copy(auto = v == 0)) }
        check(Row.MODE, Page.PITCH, 20, "Set pitch mode", listOf(1, 0)) { old, v -> old.copy(pitchRelative = v == 1) }
        // The sweep: start and end in semitones, the speed.
        check(Row.SWEEP_START, Page.SOUND, slot("Kick"), "Set sweep start") { old, v -> old.copy(sweep = old.sweep.copy(start = v)) }
        check(Row.SWEEP_END, Page.SOUND, slot("Kick"), "Set sweep end") { old, v -> old.copy(sweep = old.sweep.copy(end = v)) }
        check(Row.SWEEP_SPEED, Page.SOUND, slot("Kick"), "Set sweep speed") { old, v -> old.copy(sweep = old.sweep.copy(speed = v)) }
        // Length, loop and release: sliders that make AyEnvelopes' own edits.
        val kind = AyEnvelopeKind.VOLUME
        check(Row.LENGTH, Page.VOLUME, 20, "Set volume length") { old, v -> old.copy(volume = AyEnvelopes.withLength(kind, old.volume, v)) }
        check(Row.LOOP, Page.VOLUME, 20, "Set volume loop", listOf(-1, 0, 8)) { old, v -> old.copy(volume = AyEnvelopes.withLoop(kind, old.volume, v)) }
        // The slider's left end is "none"; the loop ends at step 4, so a release may sit on 5..12.
        check(Row.ENV_RELEASE, Page.VOLUME, 20, "Set volume release", listOf(4, 5, 12)) { old, v -> old.copy(volume = AyEnvelopes.withRelease(kind, old.volume, if (v < 5) -1 else v)) }
        check(Row.LENGTH, Page.NOISE, 20, "Set noise length") { old, v -> old.copy(noise = AyEnvelopes.withLength(AyEnvelopeKind.NOISE, old.noise, v)) }
        assertSame(before, session.song)
    }

    @Test
    fun aSettingThatDoesNotApplyHasNoControlAndSaysSo() {
        // As the original dims them: the noise period of a sound that opens no noise, the period and sync without the envelope, the sweep's ends without a speed.
        val r = rig(slot = 1).advanced(Page.SOUND, Row.GATES)
        for (row in listOf(Row.NOISE_PERIOD, Row.PERIOD, Row.SYNC, Row.SWEEP_START, Row.SWEEP_END)) {
            r.state.instField = r.field(row); r.draw()
            assertFalse("$row", r.painter.settings.hasControl(row.ordinal))
        }
        r.state.instField = r.field(Row.SWEEP_SPEED); r.draw()
        assertTrue(r.painter.settings.hasControl(Row.SWEEP_SPEED.ordinal))
        r.advanced(Page.ENVELOPE, Row.AUTO)
        for (row in listOf(Row.AUTO, Row.OCTAVE, Row.RAW_PERIOD, Row.SYNC)) {
            r.state.instField = r.field(row); r.draw()
            assertFalse("$row", r.painter.settings.hasControl(row.ordinal))
        }
        // The octave belongs to an auto period and the 16-bit period to a manual one.
        r.state.instrument = slot("Bell")
        r.advanced(Page.ENVELOPE, Row.OCTAVE)
        assertFalse(r.painter.settings.hasControl(Row.OCTAVE.ordinal))
        r.state.instField = r.field(Row.RAW_PERIOD); r.draw()
        assertTrue(r.painter.settings.hasControl(Row.RAW_PERIOD.ordinal))
        r.state.instField = r.field(Row.SYNC); r.draw()
        assertFalse(r.painter.settings.hasControl(Row.SYNC.ordinal))
    }

    @Test
    fun aSliderDragIsOneUndoStepHeardWhileListenIsHeldAndEndsWithItsPage() {
        val r = rig(slot = slot("Sync buzzer")).advanced(Page.SOUND, Row.SHAPE)
        val before = session.song
        val y = r.controlY(Row.SHAPE)
        r.pane.controller.press(Action.AUDITION)
        val heard = auditions.size
        assertTrue(r.down(r.controlX(Row.SHAPE, 1), y))
        for (v in 2..8) r.painter.move(r.controlX(Row.SHAPE, v), y)
        r.painter.up(0, 0)
        r.pane.controller.release(Action.AUDITION)
        assertEquals(15, r.sound()!!.envelope.shape)
        assertTrue(auditions.size >= heard + 6)
        assertNull(r.panel.cancelTouch)
        session.undo()
        assertSame(before, session.song)
        // A drag on the length stops when another page is shown under it.
        custom()
        val made = session.song
        r.state.instrument = 20
        r.advanced(Page.VOLUME, Row.LENGTH)
        val ly = r.controlY(Row.LENGTH)
        val far = r.box(r.rowId(Row.LENGTH)).right.toInt() - 8
        assertTrue(r.down(r.controlX(Row.LENGTH, 0), ly)) // the touch itself empties the envelope
        assertEquals(0, r.sound()!!.volume.values.size)
        AyInstrumentView.showPage(r.pane.controller, Page.ARPEGGIO.ordinal)
        val shown = session.song
        r.painter.move(far, ly)
        r.painter.up(0, 0)
        assertSame(shown, session.song)
        session.undo()
        assertSame(made, session.song)
    }

    @Test
    fun aRowOfAnEmptySlotOnlyFocuses() {
        val r = rig(slot = 40).advanced(Page.SOUND, Row.GATES)
        val before = session.song
        for (page in AyInstrumentView.PAGES) {
            r.advanced(page, Row.LISTEN)
            for (row in AyInstrumentView.rows(r.state)) {
                if (row == Row.SLOT || row == Row.LISTEN || row == Row.PAGE || row == Row.STEPS) continue
                val b = r.box(r.rowId(row))
                r.tap(b.right.toInt() - 20, b.top.toInt() + 5)
                assertEquals(r.field(row), r.state.instField)
                assertFalse("$row has no control on an empty slot", r.painter.settings.hasControl(row.ordinal))
            }
        }
        // Its steps cannot be drawn, and its table chooses nothing.
        r.advanced(Page.VOLUME, Row.LENGTH)
        assertTrue(r.down(r.cx(AyCartSoundPainter.PLOT), r.cy(AyCartSoundPainter.PLOT))); r.painter.up(0, 0)
        r.advanced(Page.ENVELOPE, Row.AUTO)
        r.tap(AyCartSoundPainter.SHAPE + 12)
        assertEquals(r.field(Row.RAW_SHAPE), r.state.instField)
        assertSame(before, session.song)
        // Listen on is not about the sound: it works on an empty slot too.
        r.state.instField = r.field(Row.LISTEN); r.draw()
        r.tap(r.controlX(Row.LISTEN, 1), r.controlY(Row.LISTEN))
        assertEquals(1, r.state.listenChannel)
    }

    @Test
    fun thePageTabsShowTheirPagesKeepingTheCursorOnTheSameKindOfRow() {
        custom()
        val r = rig(slot = 20).advanced(Page.VOLUME, Row.LOOP)
        val before = session.song
        for (page in listOf(Page.ARPEGGIO, Page.PITCH, Page.MIXER, Page.NOISE, Page.VOLUME)) {
            r.tap(AyCartSoundPainter.PAGE + page.ordinal)
            assertEquals(page.ordinal, r.state.envelope)
            assertEquals(Row.LOOP, AyInstrumentView.row(r.state))
            assertTrue(r.has(AyCartSoundPainter.PLOT))
        }
        r.tap(AyCartSoundPainter.PAGE + Page.ENVELOPE.ordinal)
        assertEquals(Page.ENVELOPE.ordinal, r.state.envelope)
        assertEquals("a row the page lacks: the page row", Row.PAGE, AyInstrumentView.row(r.state))
        assertTrue(r.has(AyCartSoundPainter.SHAPE))
        r.tap(AyCartSoundPainter.PAGE + Page.SOUND.ordinal)
        assertEquals(Page.SOUND.ordinal, r.state.envelope)
        assertFalse(r.has(AyCartSoundPainter.PLOT)); assertFalse(r.has(AyCartSoundPainter.SHAPE))
        assertSame(before, session.song)
    }

    @Test
    fun theStepsAreDrawnWithAFingerAsOneUndoStepLikeTheOriginalPlot() {
        custom()
        for (kind in AyEnvelopeKind.entries) {
            val page = AyInstrumentView.PAGES.first { it.envelope == kind }
            val r = rig(slot = 20).advanced(page, Row.LENGTH)
            val before = session.song
            val e = before.ayInstrument(20)!!.steps(kind)
            val plot = r.painter.steps
            assertTrue(r.painter.targets.at(plot.columnOf(0) + 1, plot.rowOf(plot.hi)) == AyCartSoundPainter.PLOT)
            // Step 2 to the top of the scale, then across steps 3 and 4 to the bottom.
            val top = plot.hi.coerceAtMost(kind.range.last)
            val low = plot.lo.coerceAtLeast(kind.range.first)
            assertTrue(r.down(plot.columnOf(2) + 1, plot.rowOf(top)))
            assertEquals(r.field(Row.STEPS), r.state.instField)
            assertEquals(2, r.state.envStep)
            assertEquals("$kind", AyEnvelopes.withValue(kind, e, 2, top), r.sound()!!.steps(kind))
            r.painter.move(plot.columnOf(3) + 1, plot.rowOf(low))
            r.painter.move(plot.columnOf(4) + 1, plot.rowOf(low))
            r.painter.up(0, 0)
            val drawn = r.sound()!!.steps(kind)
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
                assertEquals(n + 1, r.sound()!!.steps(kind).values.size)
                assertEquals(top, r.sound()!!.steps(kind).values[n])
                session.undo()
            }
            assertSame(before, session.song)
        }
    }

    @Test
    fun theTableOfSixteenChoosesTheEightShapesAndItsOtherNamesOnlyPointAtThem() {
        val r = rig(slot = slot("Sync buzzer")).advanced(Page.ENVELOPE, Row.OCTAVE)
        val before = session.song
        for (shape in 8..15) {
            r.state.instField = r.field(Row.OCTAVE); r.draw()
            r.tap(AyCartSoundPainter.SHAPE + shape)
            assertEquals(r.field(Row.RAW_SHAPE), r.state.instField)
            assertEquals(shape, r.sound()!!.envelope.shape)
            assertEquals(before.ayInstrument(r.state.instrument)!!.envelope.copy(shape = shape), r.sound()!!.envelope)
            if (session.song !== before) { assertEquals("Set envelope shape", session.undoLabel); session.undo() }
            r.draw()
        }
        for (alias in 0..7) {
            r.state.instField = r.field(Row.OCTAVE); r.draw()
            r.tap(AyCartSoundPainter.SHAPE + alias)
            assertEquals(r.field(Row.RAW_SHAPE), r.state.instField)
            assertSame("R13 $alias is another name, not a choice", before, session.song)
        }
        // A held Listen hears the choice.
        r.pane.controller.press(Action.AUDITION)
        val heard = auditions.size
        r.tap(AyCartSoundPainter.SHAPE + 12)
        assertEquals(heard + 1, auditions.size)
        r.pane.controller.release(Action.AUDITION)
        session.undo()
        assertSame(before, session.song)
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
        session.editAyHardware(3, "t") { it.copy(shape = 12) }; basic.draw()
        basic.pane.controller.press(Action.AUDITION); basic.draw(); basic.now += 100; basic.draw()
        basic.pane.controller.release(Action.AUDITION)
        basic.state.instrument = 20
        basic.advanced(Page.VOLUME, Row.STEPS)
        session.editAyEnvelope(20, AyEnvelopeKind.VOLUME, "t") { AyEnvelopes.withValue(AyEnvelopeKind.VOLUME, it, 0, 3) }; basic.draw()
        basic.advanced(Page.ENVELOPE, Row.RAW_SHAPE); basic.draw()
        basic.advanced(Page.SOUND, Row.SWEEP_SPEED); basic.draw()
        assertEquals("Basic draws only when something changes", 0, basic.frames)
        session.undo(); session.undo()

        val full = rig(palette = Palette.CARTRIDGE)
        full.now = 10_000; full.draw()
        full.frames = 0
        full.draw()
        assertEquals("a settled Full screen is still", 0, full.frames)
        full.state.instrument = 2; full.draw() // slot bump, new description
        assertTrue(full.frames > 0)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals("every effect is over within a second", 0, full.frames)
        session.editAyHardware(2, "t") { it.copy(shape = 10) }; full.draw() // value flash
        assertTrue(full.frames > 0)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals(0, full.frames)
        session.undo()
        // While a held tone lasts the picture follows its ticks; one that has died away leaves it still.
        session.setAyInstrument(2, AyInstrument(name = "Held", volume = env(12, 10, 8, loop = 2)), "t")
        full.now += 1_000; full.draw()
        full.pane.controller.press(Action.AUDITION); full.draw()
        full.now += 5_000; full.frames = 0; full.draw()
        assertTrue("a held tone keeps the picture moving", full.frames > 0)
        full.pane.controller.release(Action.AUDITION)
        session.setAyInstrument(2, AyInstrument(name = "Pluck", volume = env(12, 8, 4, 0)), "t")
        full.now += 1_000; full.draw()
        full.pane.controller.press(Action.AUDITION); full.draw()
        full.now += 5_000; full.frames = 0; full.draw()
        assertEquals("a pluck that has faded leaves the picture still", 0, full.frames)
        full.pane.controller.release(Action.AUDITION)
        // An envelope at the note's own pitch is far too fast to follow: a held buzzer is a still picture.
        full.state.instrument = slot("Buzzer bass"); full.now += 1_000; full.draw()
        full.pane.controller.press(Action.AUDITION); full.draw()
        full.now += 5_000; full.frames = 0; full.draw()
        assertEquals("a buzzer at pitch is still", 0, full.frames)
        full.pane.controller.release(Action.AUDITION)
        // A slow one is followed step by step: the tremolo for as long as it is held, the bell's one ramp until it is over.
        full.state.instrument = slot("Envelope tremolo"); full.now += 1_000; full.draw()
        full.pane.controller.press(Action.AUDITION); full.draw()
        full.now += 5_000; full.frames = 0; full.draw()
        assertTrue("a tremolo keeps the picture moving", full.frames > 0)
        full.pane.controller.release(Action.AUDITION)
        full.state.instrument = slot("Bell"); full.now += 1_000; full.draw()
        full.pane.controller.press(Action.AUDITION); full.draw()
        full.now += 100; full.frames = 0; full.draw()
        assertTrue("the bell's ramp is followed", full.frames > 0)
        full.now += 5_000; full.frames = 0; full.draw()
        assertEquals("and then the picture rests", 0, full.frames)
        full.pane.controller.release(Action.AUDITION)
        // The same on Advanced: a changed step flashes and settles.
        full.state.instrument = 20
        full.advanced(Page.VOLUME, Row.STEPS)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals(0, full.frames)
        session.editAyEnvelope(20, AyEnvelopeKind.VOLUME, "t") { AyEnvelopes.withValue(AyEnvelopeKind.VOLUME, it, 1, 2) }; full.draw()
        assertTrue(full.frames > 0)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals(0, full.frames)
    }

    @Test
    fun fullAtRestDrawsThePixelsOfBasic() {
        for (variant in listOf(AyVariant.ZX128, AyVariant.ATARI_ST)) for (page in pages) for (sound in listOf(1, slot("Buzzer bass"), slot("Snare"), 40)) {
            fun draw(palette: Palette): RasterSurface {
                val surface = RasterSurface(1024, 768)
                var now = 0L
                val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = sound)
                if (page != null) { state.soundPanel("ay").advanced = true; state.envelope = page.ordinal; state.instField = 4 }
                val pane = PaneView(EditorSession(variant.system.demo()), state, 1f, surface, { now }, {})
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
                if (full.image.getRGB(x, y) != basic.image.getRGB(x, y)) throw AssertionError("$variant ${page ?: "Sound"} slot $sound differs at $x,$y")
            }
        }
    }

    @Test
    fun anEmptySlotsCursorStopsWhereTheSoundItWouldGetEnds() {
        // The view reads an empty slot's envelope from one sound made once (so its per-frame normalise allocates
        // nothing, see AyCartAllocationTest); the cursor still stops where it did.
        for (kind in AyEnvelopeKind.entries) {
            val page = AyInstrumentView.PAGES.first { it.envelope == kind }
            val r = rig(slot = 40).advanced(page, Row.STEPS)
            r.state.envStep = 999
            AyInstrumentView.normalise(r.pane.controller)
            assertEquals("$kind", AyInstrumentView.lastStep(defaultAyInstrument(40).steps(kind)), r.state.envStep)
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
    fun aWholePaneOfEveryMachineIsDrawnInTheCartridgeLookWithNoPlatformText() {
        // What ColourThemeTest asks of every ported view: the pane's ground first, its lettering as filled rectangles.
        for (variant in AyVariant.entries) for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) for (advanced in listOf(false, true)) {
            val surface = Fills()
            val state = ViewState(kind = ViewKind.INSTRUMENT)
            state.soundPanel("ay").advanced = advanced
            val pane = PaneView(EditorSession(variant.system.blank()), state, 1f, surface, { 0L }, {})
            pane.palette = palette
            pane.draw(1024, 768)
            assertEquals(palette.BG, surface.colours.first())
            assertTrue(surface.colours.contains(palette.TEXT))
            assertEquals("$variant ${palette.id}: no platform text", 0, surface.texts)
        }
        // The other colour themes still get the original painter.
        val surface = Fills()
        val pane = PaneView(EditorSession(AyZx128System.blank()), ViewState(kind = ViewKind.INSTRUMENT), 1f, surface, { 0L }, {})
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
        for (variant in listOf(AyVariant.ZX128, AyVariant.CPC)) for (page in pages) for ((width, height) in listOf(1024 to 768, 1280 to 800)) {
            fun draw(surface: Surface) {
                var now = 0L
                val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = slot("Sync buzzer"))
                if (page != null) { state.soundPanel("ay").advanced = true; state.envelope = page.ordinal; state.instField = 3 }
                val pane = PaneView(EditorSession(variant.system.demo()), state, 1f, surface, { now }, {})
                pane.palette = Palette.CARTRIDGE
                pane.controllerFocused = true
                pane.draw(width, height)
                now = 60_000L
                pane.draw(width, height)
            }
            val direct = RasterSurface(width, height).also { draw(it) }
            val blit = BlitSurface(RasterSurface(width, height)).also { draw(it) }
            assertEquals("$variant ${page ?: "Sound"}: one image a frame", 2, blit.blits)
            for (y in 0 until height) for (x in 0 until width) {
                if (direct.image.getRGB(x, y) != blit.inner.image.getRGB(x, y)) throw AssertionError("$variant ${page ?: "Sound"} ${width}x$height differs at $x,$y")
            }
        }
    }
}
