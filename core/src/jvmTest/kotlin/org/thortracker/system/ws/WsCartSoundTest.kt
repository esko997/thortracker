package org.thortracker.system.ws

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
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.system.tia.TiaCartWords
import org.thortracker.system.ws.WsInstrumentView.Page
import org.thortracker.system.ws.WsInstrumentView.Row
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
 * The WonderSwan instrument editor in the Cartridge look: its layout on every device's canvas, its touch targets,
 * and that a touch makes the same edit as the same touch (or the same button) on the original screen.
 */
class WsCartSoundTest {
    private val auditions = ArrayList<Int>()
    private var releases = 0

    private fun session(color: Boolean = false): EditorSession = EditorSession(if (color) WscSystem.demo() else WsSystem.demo()).also {
        it.onAudition = { _, _, slot, _ -> auditions += slot }
        it.onReleaseAudition = { releases++ }
    }

    // Slots of the demos: the original's and the Color's.
    private val tone = 1
    private val cpu = 3
    private val bass = 4
    private val laser = 5
    private val hat = 6
    private val metal = 7
    private val free = 40
    private val dma = 3
    private val stereo = 9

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
        val session: EditorSession, val width: Int = 1024, val height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL,
        palette: Palette = Palette.CARTRIDGE_BASIC, slot: Int = 1,
    ) {
        val state = ViewState(kind = ViewKind.INSTRUMENT, zoom = zoom, instrument = slot)
        val surface = Counting(width, height)
        var now = 0L
        var frames = 0
        val pane = PaneView(session, state, 2f, surface, { now }, { frames++ }).also { it.palette = palette; it.controllerFocused = true }
        val painter = WsInstrumentView.cartPainter(pane) as WsCartSoundPainter
        val px get() = pane.px
        val bottom get() = px.h - Cart.FOOTER
        val panel get() = state.soundPanel("ws")
        val song get() = session.song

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
            draw()
            if (page != null) state.envelope = WsInstrumentView.pages(song, state).indexOf(page).coerceAtLeast(0)
            state.instField = if (row == null) 0 else field(row)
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
        fun sound(): WsInstrument? = song.wsInstrument(state.instrument)
        fun rowId(row: Row) = WsCartSoundPainter.ROW + row.ordinal
        fun field(row: Row) = WsInstrumentView.rows(song, state).indexOf(row).also { assertTrue("$row is on the page", it >= 0) }
        fun rows() = WsInstrumentView.rows(song, state)
        fun focus(row: Row) { state.instField = field(row); draw() }

        /** A canvas column on row [row]'s control that gives [value], found by asking the list as a touch would. */
        fun controlX(row: Row, value: Int): Int {
            val b = box(rowId(row))
            val y = controlY(row)
            for (x in b.left.toInt() until b.right.toInt()) if (painter.settings.controlAt(row.ordinal, x, y) && painter.settings.valueAt(row.ordinal, x) == value) return x
            throw AssertionError("no column of $row gives $value")
        }
        /** The column of [row]'s slider whose value is nearest to [wanted], and that value: a slider has fewer pixels than some ranges have values. */
        fun near(row: Row, wanted: Int): Pair<Int, Int> {
            val b = box(rowId(row))
            val y = controlY(row)
            var best = -1
            var bestValue = Int.MAX_VALUE
            for (x in b.left.toInt() until b.right.toInt()) {
                if (!painter.settings.controlAt(row.ordinal, x, y)) continue
                val v = painter.settings.valueAt(row.ordinal, x)
                if (best < 0 || kotlin.math.abs(v - wanted) < kotlin.math.abs(bestValue - wanted)) { best = x; bestValue = v }
            }
            assertTrue("$row shows a slider", best >= 0)
            return best to bestValue
        }
        fun controlY(row: Row): Int {
            val b = box(rowId(row))
            for (y in b.top.toInt() until b.bottom.toInt()) if (painter.settings.controlAt(row.ordinal, b.right.toInt() - 30, y) && painter.settings.controlAt(row.ordinal, b.right.toInt() - 30, y + 3)) return y + 3
            throw AssertionError("$row shows no control")
        }
    }

    private fun rig(session: EditorSession = session(), width: Int = 1024, height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL, palette: Palette = Palette.CARTRIDGE_BASIC, slot: Int = 1) =
        Rig(session, width, height, zoom, palette, slot).also { it.draw() }

    private val displays = listOf(
        Triple(1024, 768, PaneZoom.NORMAL),  // Brick, 341 x 256
        Triple(1280, 800, PaneZoom.NORMAL),  // Deck, 426 x 266
        Triple(1920, 1080, PaneZoom.NORMAL), // Thor top, 480 x 270
        Triple(1240, 1080, PaneZoom.NORMAL), // Thor bottom, 413 x 360
        Triple(1280, 800, PaneZoom.SMALL),   // Deck one step out, 640 x 400
    )

    private fun overlap(a: Rect, b: Rect) = a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    private fun env(vararg values: Int, loop: Int = -1, release: Int = -1) = WsEnvelope(values.toList(), loop, release)

    /** A sound with a loop, a release and every envelope in use, in slot 9. */
    private fun custom(session: EditorSession, slot: Int = 9, kind: WsKind = WsKind.TONE): WsInstrument {
        val ins = WsInstrument(
            name = "Fixture", kind = kind, wave = 3, tap = 5, sweep = 6, sweepTime = 3,
            volume = env(15, 13, 11, 9, 8, 9, 10, 9, 8, 6, 4, 2, 0, loop = 4, release = 9),
            arpeggio = env(0, 0, 4, 4, 7, 7, 12, 12, -5, -5, loop = 2), pitch = env(0, 6, 12, 24, 40, 24, 12, 0, -12, -40),
            waves = env(3, 4, 5, 6), taps = env(5, 7, 2),
        )
        session.setWsInstrument(slot, ins, "Fixture")
        return ins
    }

    /** Every kind of sound of a model, as (slot, pages). */
    private fun kinds(color: Boolean): List<Int> = if (color) listOf(tone, dma, hat, 8, stereo, free) else listOf(tone, cpu, laser, metal, free)

    // ---- layout ------------------------------------------------------------------------------------------------

    @Test
    fun everyTargetHasItsOwnPlaceInsideTheCanvasOnEveryDevice() {
        for (color in listOf(false, true)) {
            val s = session(color)
            for ((w, h, zoom) in displays) for (slot in kinds(color)) {
                val pages = listOf<Page?>(null) + WsInstrumentView.pages(s.song, ViewState(kind = ViewKind.INSTRUMENT, instrument = slot))
                for (page in pages) {
                    val r = Rig(s, w, h, zoom, slot = slot)
                    if (page == null) { r.state.instField = 2; r.draw() } else r.advanced(page, Row.KIND)
                    val where = "${if (color) "Color" else "mono"} ${r.px.w}x${r.px.h} slot $slot ${page ?: "Sound"}"
                    assertEquals("$where draws only rectangles", 0, r.surface.other)
                    assertEquals("$where stays inside the pane", 0, r.surface.outside)
                    assertEquals("$where draws whole canvas pixels", 0, r.surface.ragged)
                    assertTrue("$where draws", r.surface.rects > 200)

                    val chrome = listOf(CartSound.TAB, CartSound.TAB + 1, CartSound.NAME, CartSound.PREVIOUS, CartSound.NEXT, CartSound.LISTEN) +
                        (0 until r.painter.slotCount).map { CartSound.SLOT + it }
                    val lanes = WsRules.laneCount(color)
                    val shown = WsInstrumentView.pages(r.song, r.state)
                    val own = when (page) {
                        null -> (0 until WsCartSoundPainter.CONTROLS).map { WsCartSoundPainter.CONTROL + it } +
                            (0 until lanes).map { WsCartSoundPainter.LANE + it } + WsCartSoundPainter.SOURCE
                        else -> r.rows().filter { it != Row.SLOT }.map { r.rowId(it) } + shown.indices.map { WsCartSoundPainter.PAGE + it } +
                            if (page.envelope == null) (0 until r.painter.tileCount).map { WsCartSoundPainter.TILE + r.painter.tileScroll + it } else listOf(WsCartSoundPainter.PLOT)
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
                        assertEquals("$where steps", page.envelope != null, r.has(WsCartSoundPainter.PLOT))
                        if (page.envelope == null) assertTrue("$where sample tiles", r.painter.tileCount > 0)
                        // Every row of the page is on screen at once: the list never has to scroll.
                        assertFalse("$where list scrolls", r.painter.settings.scrolling)
                    }
                }
            }
        }
    }

    @Test
    fun nothingBreaksOnTheSmallestCanvasTheLookAllows() {
        for (color in listOf(false, true)) {
            val s = session(color)
            for (slot in kinds(color)) for (advanced in listOf(false, true)) {
                val r = Rig(s, 960, 720, slot = slot)
                if (advanced) r.advanced(null, Row.KIND) else r.draw()
                assertEquals(320, r.px.w)
                assertEquals(0, r.surface.outside)
                assertEquals(0, r.surface.ragged)
                if (advanced) for (i in WsInstrumentView.pages(s.song, r.state).indices) {
                    r.state.envelope = i
                    for (f in r.rows().indices) { r.state.instField = f; r.draw() }
                    assertEquals(0, r.surface.outside)
                } else for (f in -1..6) { r.state.instField = f; r.draw(); assertEquals(0, r.surface.outside) }
            }
        }
    }

    @Test
    fun controlsStandInTheOrderTheDPadWalksThem() {
        for ((w, h, zoom) in displays) for (color in listOf(false, true)) {
            val s = session(color)
            for (slot in kinds(color)) {
                val r = Rig(s, w, h, zoom, slot = slot)
                r.draw()
                // Sound: Left and Right walk the controls, which stand left to right in one row.
                val controls = (0 until WsCartSoundPainter.CONTROLS).map { r.box(WsCartSoundPainter.CONTROL + it) }
                for (i in 1 until controls.size) {
                    assertTrue(controls[i].left >= controls[i - 1].right)
                    assertEquals(controls[0].top, controls[i].top)
                }
                // Advanced: Up and Down walk the faces, the slot, then the settings, which stand top to bottom.
                for (page in WsInstrumentView.pages(s.song, r.state)) {
                    r.advanced(page)
                    val rows = r.rows().filter { it != Row.SLOT }.map { r.box(r.rowId(it)) }
                    assertTrue(r.box(CartSound.TAB).bottom <= r.box(CartSound.SLOT).top + 1)
                    assertTrue(r.box(CartSound.SLOT).bottom <= rows[0].top)
                    for (i in 1 until rows.size) assertTrue(rows[i].top >= rows[i - 1].bottom)
                    if (page.envelope != null) {
                        // Left and Right walk the steps, which stand left to right on the display.
                        assertTrue(r.box(WsCartSoundPainter.PLOT).left >= rows[0].right)
                        assertTrue(r.painter.steps.columnOf(1) > r.painter.steps.columnOf(0))
                    } else if (r.painter.tileCount > 1) {
                        // Left and Right walk the song's samples, which stand left to right as tiles.
                        val a = r.box(WsCartSoundPainter.TILE + r.painter.tileScroll)
                        val b = r.box(WsCartSoundPainter.TILE + r.painter.tileScroll + 1)
                        assertTrue(b.left >= a.right)
                        assertEquals(a.top, b.top)
                        assertTrue(a.left >= rows[0].right)
                    }
                }
            }
        }
    }

    @Test
    fun extraRoomGoesToTheDisplay() {
        val s = session()
        val small = rig(s)
        val large = rig(s, 1280, 800, PaneZoom.SMALL)
        // Sound: the control row keeps its height; the display above it takes the rest and its cells grow.
        assertEquals(small.box(WsCartSoundPainter.CONTROL).height(), large.box(WsCartSoundPainter.CONTROL).height())
        assertTrue(large.box(WsCartSoundPainter.CONTROL).top - small.box(WsCartSoundPainter.CONTROL).top > 100)
        assertTrue(large.painter.sourceCell >= small.painter.sourceCell + 3)
        assertTrue(large.painter.sourceRows >= small.painter.sourceRows + 3)
        // Advanced: the list stays a list's width; the display grows both ways.
        small.advanced(Page.VOLUME); large.advanced(Page.VOLUME)
        val row = small.rowId(Row.KIND)
        assertTrue(large.box(row).width() - small.box(row).width() <= 80)
        assertTrue(large.box(WsCartSoundPainter.PLOT).width() - small.box(WsCartSoundPainter.PLOT).width() > 150)
        assertTrue(large.box(WsCartSoundPainter.PLOT).height() - small.box(WsCartSoundPainter.PLOT).height() > 80)
        // A wide list shows its controls beside the labels; the smallest only the focused row's.
        assertTrue(large.painter.settings.inline)
        assertFalse(small.painter.settings.inline)
        // A tall canvas: a cell stays about as tall as it is wide and the rows left over show the other sequences in
        // small. A sound fed by Sound DMA has no other sequences, and takes the whole height.
        val color = session(true)
        val tall = rig(color, 1240, 1080, slot = tone)
        val tallDma = rig(color, 1240, 1080, slot = dma)
        assertTrue(tall.painter.sourceRows <= tall.painter.sourceCell + 2)
        assertTrue(tallDma.painter.sourceRows > tall.painter.sourceRows + 2)
        assertEquals(tall.painter.sourceCell, tallDma.painter.sourceCell)
        // The Sample page: more tiles of the song's samples at once.
        val many = session().also { it.apply("t") { song -> song.copy(sound = song.ws.copy(samples = List(20) { i -> WsSample("S$i", listOf(128, 200, 60, 128)) })) } }
        val few = rig(many, slot = cpu).advanced(Page.SAMPLE)
        val more = rig(many, 1280, 800, PaneZoom.SMALL, slot = cpu).advanced(Page.SAMPLE)
        assertTrue(more.painter.tileCount > few.painter.tileCount)
    }

    @Test
    fun theStripShowsARunOfTheSixtyFourSlotsThatFollowsTheSelection() {
        val s = session()
        val r = rig(s)
        // The caps at the strip's ends make room for L1 and R1 as well as the arrows: one slot fewer than before.
        assertEquals(13, r.painter.slotCount)
        assertEquals(0, r.painter.slotScroll)
        for (slot in listOf(1, 14, 15, 40, 64, 63, 51, 50, 2, 1)) {
            r.state.instrument = slot
            r.draw()
            val first = r.painter.slotScroll + 1
            assertTrue("slot $slot on the strip (from $first)", slot >= first && slot < first + r.painter.slotCount)
            assertTrue(first >= 1 && first + r.painter.slotCount - 1 <= WsRules.SLOTS)
        }
        // The run moves only when the selection would leave it.
        r.state.instrument = 30; r.draw()
        val at = r.painter.slotScroll
        r.state.instrument = 29; r.draw()
        assertEquals(at, r.painter.slotScroll)
        // A tap picks the slot that is drawn there.
        r.tap(CartSound.SLOT + 3)
        assertEquals(at + 4, r.state.instrument)
        assertEquals(at + 4, s.selection.instrument)
        // Wider canvases show more slots.
        assertTrue(rig(s, 1280, 800, PaneZoom.SMALL).painter.slotCount > 24)
    }

    // ---- words -------------------------------------------------------------------------------------------------

    @Test
    fun everyDescriptionCanBeSetInTheTypefaceAndFitsTwoLinesOnTheSmallestCanvas() {
        val r = rig()
        val chrome = CartSound(r.pane)
        val edit = r.pane.controller.k(Action.EDIT)
        val clear = r.pane.controller.k(Action.CLEAR)
        val editLr = r.pane.controller.editLr()
        fun check(text: String) {
            assertTrue("\"$text\" is a sentence", text.isNotEmpty() && text.first().isUpperCase() && text.endsWith("."))
            for (ch in text) assertTrue("no glyph for '$ch' in \"$text\"", CartFont.has(ch))
            assertTrue("\"$text\" fits two lines", chrome.descriptionLines(r.px, text) <= 2)
        }
        fun letters(text: String) { for (ch in text) assertTrue("no glyph for '$ch' in \"$text\"", CartFont.has(ch)) }
        val W = WsCartSoundWords
        check(CartWords.MODE); check(CartWords.NAME)
        check(CartWords.slot(edit)); check(CartWords.emptySlot(edit)); check(CartWords.preset(editLr, edit)); check(W.SAMPLE_PAGE); check(W.SAMPLE_NAME)
        check(W.samples(edit, clear)); check(W.add(edit))
        for (color in listOf(false, true)) {
            val song = session(color).also { custom(it) }.song
            val ws = song.ws
            val sounds = ws.instruments.filterNotNull() + WsPresets.presets(color).map { it.instrument } + listOf(
                WsInstrument(kind = WsKind.NOISE, tap = 7, lfsrReset = true, taps = env(1, 2), volume = env(15, 8, 0, loop = 0, release = 2)),
                WsInstrument(kind = WsKind.SAMPLE, sample = 63, loop = true, loopStart = 65535, root = 95),
                WsInstrument(kind = WsKind.SAMPLE, feed = WsFeed.DMA, sample = 1, rate = 3, backwards = true, loop = true),
                WsInstrument(wave = 63, sweep = -128, sweepTime = 31, pitch = env(1, 2, 3, loop = 1), arpeggio = env(0, 12, release = 1), pitchRelative = true),
            )
            check(W.kind(null, color, edit))
            for (ins in sounds) {
                for (lane in 0 until WsRules.laneCount(color)) {
                    for (n in 0 until WsCartSoundPainter.CONTROLS) check(W.sentence(WsSoundMacros.hint(n, ins, ws, lane)))
                    for (asked in 0 until WsRules.laneCount(color)) {
                        check(W.listen(ws, ins, song.system.channels[asked].name, lane, asked, song.system.channels[lane].name))
                        check(W.listen(ws.copy(output = WsOutput.SPEAKER), ins, song.system.channels[asked].name, lane, asked, song.system.channels[lane].name))
                    }
                }
                check(W.listen(ws, null, "CH1", 0, 0, "CH1"))
                check(W.kind(ins, color, edit)); check(W.feed(ins, 6000)); check(W.feed(ins, 47)); check(W.wave(ws, ins, edit))
                check(W.sweep(ins)); check(W.sweepTime(ins)); check(W.tap(ins)); check(W.reset(ins)); check(W.mode(ins))
                check(W.sample(ws, ins, "10.92 s")); check(W.sample(ws.copy(samples = emptyList()), ins, ""))
                check(W.root(song.system.noteName(ins.root), 12000)); check(W.rate(24000)); check(W.sampleLoop(ins))
                check(W.loopStart(ins, 65535)); check(W.loopStart(ins, 0)); check(W.backwards(ins))
                for (kind in WsEnvelopeKind.entries) {
                    check(W.envelope(kind, ins.kind))
                    check(W.loop(kind.of(ins)))
                    check(W.release(ins, kind, kind.of(ins)))
                    for (n in listOf(0, 1, 8, 255)) check(W.length(kind, n, n * 13))
                }
            }
        }
        for (list in listOf(W.ROW, W.PAGE, W.PAGE_SHORT, W.KIND, W.FEED, W.OFF_ON, W.PITCH_MODE, W.TAPS, W.RATES)) for (word in list) letters(word)
        letters("WAVE RAM · NO WAVE 3F · KIT OR .WAV… ◀ BACKWARDS → ↻ ← −24 +24 ½ CH2'S VOICE × Zz —")
    }

    // ---- the chip's pictures -----------------------------------------------------------------------------------

    @Test
    fun theNoiseBitsAreTheShiftRegistersRealOutputAndShortSequencesComeRound() {
        for (tap in 0..7) {
            var register = 0
            for (i in 0 until WsCartLcd.BITS) {
                register = WsSoundMacros.noiseStep(register, tap)
                assertEquals("tap $tap bit $i", register and 1 != 0, WsCartLcd.NOISE[tap][i])
            }
            // A sequence short enough to repeat on the display is shown with its documented length, and it is real.
            val length = WsRules.TAP_LENGTHS[tap]
            if (length * 2 <= WsCartLcd.BITS) {
                assertEquals("tap $tap repeats after $length bits", length, WsCartLcd.PERIOD[tap])
                for (i in 0 until WsCartLcd.BITS - length) assertEquals(WsCartLcd.NOISE[tap][i], WsCartLcd.NOISE[tap][i + length])
            } else assertEquals(0, WsCartLcd.PERIOD[tap])
            // Every sequence starts with a run of ones, which a small picture skips: past it the eight differ.
            for (i in 0 until 5) assertTrue("tap $tap bit $i", WsCartLcd.NOISE[tap][i])
            for (other in 0 until tap) assertFalse("taps $other and $tap look alike in small",
                (0 until 10).all { WsCartLcd.NOISE[tap][WsCartLcd.LEAD + it] == WsCartLcd.NOISE[other][WsCartLcd.LEAD + it] })
        }
    }

    /** A pane drawn into pixels, to look at what is on the glass. */
    private class Pixels(session: EditorSession, slot: Int, advanced: Boolean = false, val width: Int = 1024, val height: Int = 768) {
        val surface = RasterSurface(width, height)
        val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = slot)
        val pane = PaneView(session, state, 2f, surface, { 60_000L }, {}).also { it.palette = Palette.CARTRIDGE_BASIC; it.controllerFocused = true }
        val painter = WsInstrumentView.cartPainter(pane) as WsCartSoundPainter
        init {
            state.soundPanel("ws").advanced = advanced
            repeat(2) {
                pane.motion.beginFrame()
                pane.px.begin(width, height, state.zoom, full = false, nowMs = 60_000L)
                pane.controller.normalise()
                surface.clear()
                painter.draw(pane.px, pane.px.h - Cart.FOOTER)
                pane.px.end()
            }
        }
        fun at(x: Int, y: Int): Int = surface.image.getRGB(pane.px.px(x).toInt() + 1, pane.px.py(y).toInt() + 1)
    }

    @Test
    fun aTonesWindowIsTheWaveViewsPlotOfTheWaveItPlays() {
        val s = session()
        val shot = Pixels(s, bass)
        val painter = shot.painter
        val wave = s.song.ws.waves[s.song.wsInstrument(bass)!!.wave]
        // The window is the Wave view's own grid, where this painter says the source is.
        assertTrue(painter.wave.lattice)
        assertEquals(painter.sourceX, painter.wave.gridX)
        assertEquals(painter.sourceY, painter.wave.gridY)
        assertEquals(painter.sourceCell, painter.wave.cellW)
        assertEquals(painter.sourceRows * 16, painter.wave.rows)
        for (i in 0 until 32) {
            assertEquals("sample $i is inked at level ${wave[i]}", WsCartLcd.INK, shot.at(painter.wave.columnOf(i), painter.wave.rowOf(wave[i])))
            if (wave[i] < 15) assertTrue("nothing above sample $i", shot.at(painter.wave.columnOf(i), painter.wave.rowOf(wave[i] + 1)) != WsCartLcd.INK)
        }
        // Noise and recordings stand in the same place, so the windows do not move as the voice changes.
        for (slot in listOf(metal, cpu)) {
            val other = Pixels(s, slot).painter
            assertEquals(painter.sourceX, other.sourceX)
            assertEquals(painter.sourceY, other.sourceY)
            assertEquals(painter.sourceCell, other.sourceCell)
            assertEquals(painter.sourceRows, other.sourceRows)
        }
    }

    @Test
    fun aNoiseSoundsWindowShowsItsTapModesBitsAndARecordingsItsBytes() {
        val s = session()
        val noise = Pixels(s, metal)
        val tap = s.song.wsInstrument(metal)!!.tap
        val p = noise.painter
        for (k in 0 until 32 * 16) {
            val x = p.sourceX + (k % 32) * p.sourceCell
            val y = p.sourceY + (k / 32) * p.sourceRows
            val lit = noise.at(x, y) == WsCartLcd.INK || noise.at(x, y) == WsCartLcd.MID
            assertEquals("bit $k of tap $tap", WsCartLcd.NOISE[tap][k], lit)
            // The first pass of a short sequence is inked, its repeats filled.
            if (lit) assertEquals(k < WsCartLcd.PERIOD[tap], noise.at(x, y) == WsCartLcd.INK)
        }
        // A recording: every column runs from its lowest to its highest byte.
        val rec = Pixels(s, cpu)
        val pictures = rec.painter.recordings
        val data = s.song.ws.samples[s.song.wsInstrument(cpu)!!.sample].data
        assertTrue(pictures.columns > 100)
        for (k in 0 until pictures.columns) {
            val a = (k.toLong() * data.size / pictures.columns).toInt()
            val b = maxOf(a + 1, ((k + 1).toLong() * data.size / pictures.columns).toInt())
            assertEquals(data.subList(a, b).min(), pictures.large.low(k))
            assertEquals(data.subList(a, b).max(), pictures.large.high(k))
        }
    }

    @Test
    fun aSamplesBytesAreReadOnceAndNotAgainWhileTheScreenIsRedrawn() {
        val s = session()
        val r = rig(s, slot = cpu).advanced(Page.SAMPLE, Row.SAMPLES)
        val pictures = r.painter.recordings
        val after = pictures.reads
        assertTrue(after > 0)
        repeat(50) { r.draw() }
        r.state.instField = r.field(Row.SAMPLE_NAME); r.draw()
        assertEquals("redrawing reads nothing", after, pictures.reads)
        // Renaming a sample keeps its bytes: nothing is read again.
        s.editWsSample(0, "Rename sample") { it.copy(name = "Renamed") }
        r.draw()
        assertEquals(after, pictures.reads)
        // Another sample chosen is one more read for the large picture; coming back to it is another.
        r.state.dpcmSample = 2; r.draw()
        assertEquals(after + 1, pictures.reads)
        repeat(20) { r.draw() }
        assertEquals(after + 1, pictures.reads)
        // New bytes are read: once for the thumbnail.
        s.editWsSample(3, "t") { it.copy(data = List(500) { i -> 128 + (i % 50) }) }
        r.draw()
        assertEquals(after + 2, pictures.reads)
        // The thumbnails are the real extremes of each share of the sample.
        val data = s.song.ws.samples[3].data
        for (k in 0 until WsCartSamples.THUMB) {
            val a = k * data.size / WsCartSamples.THUMB
            val b = maxOf(a + 1, (k + 1) * data.size / WsCartSamples.THUMB)
            assertEquals(data.subList(a, b).min(), pictures.low(3, k))
            assertEquals(data.subList(a, b).max(), pictures.high(3, k))
        }
    }

    // ---- touch -------------------------------------------------------------------------------------------------

    @Test
    fun pageTabsSwitchFacesWithoutTouchingThePatch() {
        val s = session()
        val r = rig(s)
        val before = s.song
        r.tap(CartSound.TAB + 1)
        assertTrue(r.panel.advanced)
        assertTrue(r.has(WsCartSoundPainter.PLOT))
        r.tap(CartSound.TAB)
        assertFalse(r.panel.advanced)
        assertTrue(r.has(WsCartSoundPainter.CONTROL))
        assertSame(before, s.song)
        assertFalse(s.canUndo)
    }

    @Test
    fun slotsAndTheStepCapsSelectAndPublishLikeTheOriginalBank() {
        val s = session()
        val r = rig(s)
        r.state.instField = 4
        r.tap(CartSound.SLOT + 2)
        assertEquals(3, r.state.instrument)
        assertEquals(3, s.selection.instrument)
        assertEquals("Sound keeps its focused control", 4, r.state.instField)
        r.tap(CartSound.NEXT)
        assertEquals(4, r.state.instrument)
        r.tap(CartSound.PREVIOUS); r.tap(CartSound.PREVIOUS); r.tap(CartSound.PREVIOUS); r.tap(CartSound.PREVIOUS)
        assertEquals(1, r.state.instrument)
        // Advanced: choosing a slot focuses the slot row; the caps step as Left and Right do, keeping the row.
        r.advanced(Page.VOLUME, Row.LENGTH)
        r.tap(CartSound.SLOT + 6)
        assertEquals(7, r.state.instrument)
        assertEquals(0, r.state.instField)
        assertEquals(7, s.selection.instrument)
        r.focus(Row.LENGTH)
        r.tap(CartSound.NEXT)
        assertEquals(8, r.state.instrument)
        assertEquals(Row.LENGTH, r.rows()[r.state.instField])
        assertFalse(s.canUndo)
    }

    /** A frontend that keeps the popups' requests instead of showing them. */
    private class Menus : MenuContext {
        var title = ""
        var initial = ""
        var menu = ""
        var accept: ((String) -> Unit)? = null
        override fun menu(title: String, entries: List<Pair<String, () -> Unit>>, selected: Int) { menu = title }
        override fun text(title: String, initial: String, maxLength: Int, accepted: (String) -> Unit) { this.title = title; this.initial = initial; accept = accepted }
        override fun pickFile(title: String, extensions: List<String>, maxBytes: Int, picked: (name: String, extension: String, bytes: ByteArray) -> Unit) {}
        override fun status(message: String) {}
        override fun error(message: String) {}
        override fun installRhythmRom(bytes: ByteArray): String? = null
    }

    @Test
    fun theNameOpensTheTextPopupOnSoundAndFocusesTheNameRowOnAdvanced() {
        val s = session()
        val menus = Menus()
        s.onMenuRequest = { build -> build(menus) }
        val r = rig(s)
        val before = s.song
        r.tap(CartSound.NAME)
        assertEquals(1, r.state.instField)
        assertEquals("Sound name", menus.title)
        assertEquals(before.wsInstrument(1)!!.name, menus.initial)
        menus.accept!!("Renamed")
        assertEquals("Renamed", s.song.wsInstrument(1)!!.name)
        assertEquals("Rename sound", s.undoLabel)
        s.undo()
        assertSame(before, s.song)

        menus.accept = null
        r.advanced(Page.VOLUME, Row.LENGTH)
        r.tap(CartSound.NAME)
        assertEquals(r.field(Row.NAME), r.state.instField)
        assertNull("Advanced edits the name in place", menus.accept)
        r.focus(Row.LOOP)
        r.tap(r.rowId(Row.NAME))
        assertEquals(r.field(Row.NAME), r.state.instField)
        assertSame(before, s.song)
    }

    @Test
    fun soundControlsMakeTheSameEditAsTheOriginalScreenAndUndoAsOneStep() {
        for (color in listOf(false, true)) for (slot in kinds(color).filter { it != free }) for (control in 1 until WsCartSoundPainter.CONTROLS) {
            val s = session(color)
            val probe = rig(s, slot = slot)
            val old = probe.sound()!!
            if (WsSoundMacros.reason(control, old, s.song.ws, probe.state.listenChannel) != null) continue
            if (control == 4 && old.kind != WsKind.SAMPLE) continue
            for (k in 0 until probe.painter.choices(control)) {
                val r = rig(s, slot = slot)
                val before = s.song
                val x = r.painter.choiceX(control, k)
                val y = r.painter.choiceY(control, k)
                // The value under the touch, as the control maps it: a slider with more values than pixels skips some.
                val value = r.painter.choiceAt(control, x, y)
                assertTrue(kotlin.math.abs(value - k) <= maxOf(1, r.painter.choices(control) / 30))
                val expected = WsSoundMacros.apply(control, old, value, s.song.ws, r.state.listenChannel)
                r.tap(x, y)
                val where = "${if (color) "Color" else "mono"} slot $slot control $control choice $k"
                assertEquals(where, control + 2, r.state.instField)
                assertEquals(where, expected, r.sound())
                if (expected != old) {
                    assertEquals(where, "Set ${WsSoundMacros.title(control, old)}", s.undoLabel)
                    s.undo()
                }
                assertSame(where, before, s.song)
            }
        }
    }

    @Test
    fun theVoiceAndTheLaneAreChosenOutrightAsTheOriginalsRailsSetThem() {
        for (color in listOf(false, true)) {
            val s = session(color)
            // Voice: the kind and the feed change and every other field is kept; Listen moves to a lane that plays it.
            for (k in 0..(if (color) 3 else 2)) {
                val r = rig(s, slot = tone)
                val old = r.sound()!!
                r.tap(r.painter.choiceX(0, k), r.painter.choiceY(0, k))
                assertEquals(WsSoundMacros.apply(0, old, k, s.song.ws, 0), r.sound())
                assertEquals(k, WsSoundMacros.value(0, r.sound()!!, 0))
                assertTrue(WsValidator.fits(s.song.ws, r.sound()!!, r.state.listenChannel))
                if (k != 0) { assertEquals("Set Voice", s.undoLabel); s.undo() }
            }
            // Lane: only Listen moves; the patch is untouched.
            val r = rig(s, slot = tone)
            val before = s.song
            for (k in listOf(2, 3, 0, 1)) {
                r.tap(r.painter.choiceX(4, k), r.painter.choiceY(4, k))
                assertEquals(k, r.state.listenChannel)
                assertEquals(6, r.state.instField)
            }
            assertSame(before, s.song)
            // A noise sound has one lane, whichever chip is touched.
            val n = rig(s, slot = hat)
            assertEquals(WsRules.NOISE_LANE, n.state.listenChannel)
            n.tap(n.painter.choiceX(4, 0), n.painter.choiceY(4, 0))
            assertEquals(WsRules.NOISE_LANE, n.state.listenChannel)
            assertSame(before, s.song)
        }
        // A sample voice needs a recording: without one the touch only says so.
        val bare = EditorSession(WsSystem.blank())
        val r = rig(bare, slot = free)
        assertNull(r.sound())
        val before = bare.song
        r.tap(r.painter.choiceX(0, 2), r.painter.choiceY(0, 2))
        assertSame(before, bare.song)
        assertEquals("Add a recording in Advanced / Sample first", bare.message)
    }

    @Test
    fun theLaneSegmentsChooseTheListenLaneWhereTheSoundFits() {
        val s = session(true)
        val r = rig(s, slot = tone)
        val before = s.song
        for (lane in listOf(2, 0, 3, 1)) {
            r.tap(WsCartSoundPainter.LANE + lane)
            assertEquals(lane, r.state.listenChannel)
        }
        // A tone does not play on Hyper Voice: that segment is a ghost and a touch on it changes nothing.
        r.tap(WsCartSoundPainter.LANE + WsRules.HYPER_VOICE)
        assertEquals(1, r.state.listenChannel)
        // A mono recording plays on CH2's voice and on Hyper Voice; a stereo one on Hyper Voice only.
        val voice = rig(s, slot = 8)
        voice.tap(WsCartSoundPainter.LANE + WsRules.HYPER_VOICE)
        assertEquals(WsRules.HYPER_VOICE, voice.state.listenChannel)
        voice.tap(WsCartSoundPainter.LANE + WsRules.VOICE_LANE)
        assertEquals(WsRules.VOICE_LANE, voice.state.listenChannel)
        val wide = rig(s, slot = stereo)
        assertEquals(WsRules.HYPER_VOICE, wide.state.listenChannel)
        wide.tap(WsCartSoundPainter.LANE + WsRules.VOICE_LANE)
        assertEquals(WsRules.HYPER_VOICE, wide.state.listenChannel)
        assertSame(before, s.song)
        // The source window puts the cursor on the source control.
        r.tap(WsCartSoundPainter.SOURCE)
        assertEquals(3, r.state.instField)
    }

    @Test
    fun draggingAcrossASoundControlIsOneUndoStepAndIsHeardWhileListenIsHeld() {
        val s = session()
        val r = rig(s, slot = bass)
        val before = s.song
        val y = r.painter.choiceY(2, 0)
        val x0 = r.painter.choiceX(2, 0)
        val x3 = r.painter.choiceX(2, 3)
        r.pane.controller.press(Action.AUDITION)
        val heard = auditions.size
        assertTrue(r.down(x0, y))
        assertNotNull(r.panel.cancelTouch)
        r.painter.move((x0 + x3) / 2, y)
        r.painter.move(x3 + 60, y) // past the end: the last choice
        r.painter.up(x3 + 60, y)
        r.pane.controller.release(Action.AUDITION)
        assertEquals(3, WsSoundMacros.value(2, r.sound()!!, 0))
        assertTrue("each change is heard", auditions.size >= heard + 2)
        assertNull(r.panel.cancelTouch)
        s.undo()
        assertSame(before, s.song)
        // Sliding back to where the drag began restores the sound exactly, as the original's drag does.
        val w0 = r.painter.choiceX(1, s.song.wsInstrument(bass)!!.wave)
        val wy = r.painter.choiceY(1, 0)
        assertTrue(r.down(w0, wy)); r.painter.move(w0 + 30, wy); r.painter.move(w0, wy); r.painter.up(w0, wy)
        assertEquals(before.wsInstrument(bass), r.sound())
    }

    @Test
    fun aControlTheSoundDoesNotOfferOnlyFocusesAndAnEmptySlotIsMadeByTheFirstTouch() {
        val s = session()
        custom(s) // its wave sequence owns the wave, and the bend sounds on CH3 only
        val r = rig(s, slot = 9)
        val before = s.song
        assertNotNull(WsSoundMacros.reason(1, r.sound()!!, s.song.ws, r.state.listenChannel))
        val box = r.box(WsCartSoundPainter.CONTROL + 1)
        r.tap(box.centerX().toInt(), box.bottom.toInt() - 8)
        assertEquals(3, r.state.instField)
        assertSame(before, s.song)
        val bend = r.box(WsCartSoundPainter.CONTROL + 3)
        r.tap(bend.centerX().toInt(), bend.bottom.toInt() - 8)
        assertEquals(5, r.state.instField)
        assertSame(before, s.song)
        // An empty slot shows the sound it would get; the first touch on a control makes it.
        val e = rig(s, slot = free)
        assertNull(e.sound())
        e.tap(e.painter.choiceX(2, 1), e.painter.choiceY(2, 1))
        assertEquals(WsSoundMacros.apply(2, defaultWsInstrument(free), 1, s.song.ws, 0), e.sound())
        s.undo()
        assertSame(before, s.song)
    }

    @Test
    fun aTouchOnTheSoundFaceUsesUpAHeldEditAndADragEndsWhenItsSoundGoesAway() {
        val s = session()
        val r = rig(s, slot = bass)
        r.state.instField = 4; r.draw()
        r.pane.controller.press(Action.EDIT)
        assertTrue(r.down(r.painter.choiceX(2, 1), r.painter.choiceY(2, 1)))
        assertTrue(r.panel.editBlocked)
        r.painter.up(0, 0)
        r.pane.controller.release(Action.EDIT)
        assertFalse(r.panel.editBlocked)
        s.undo()
        // A drag whose sound was replaced under it stops writing.
        val y = r.painter.choiceY(2, 0)
        assertTrue(r.down(r.painter.choiceX(2, 0), y))
        s.setWsInstrument(bass, WsInstrument(name = "Other"), "Replaced")
        val replaced = s.song
        r.painter.move(r.painter.choiceX(2, 3), y)
        assertSame(replaced, s.song)
        assertNull(r.panel.cancelTouch)
        r.painter.up(0, 0)
    }

    /** What the controller does when Edit is held on [row] and [action] is tapped, on a copy of [from]'s song. */
    private fun controller(from: EditorSession, slot: Int, page: Page?, row: Row, vararg actions: Action): EditorSession {
        val s = EditorSession(from.song)
        val v = ViewController(s, ViewState(kind = ViewKind.INSTRUMENT, instrument = slot))
        v.state.soundPanel("ws").advanced = true
        v.normalise()
        if (page != null) v.state.envelope = WsInstrumentView.pages(s.song, v.state).indexOf(page)
        v.state.instField = WsInstrumentView.rows(s.song, v.state).indexOf(row)
        v.press(Action.EDIT)
        for (a in actions) { v.press(a); v.release(a) }
        v.release(Action.EDIT)
        return s
    }

    @Test
    fun advancedRowsFocusOnATouchAndTheirChipsMakeTheControllersEdits() {
        val s = session()
        val r = rig(s, slot = tone).advanced(Page.VOLUME, Row.LENGTH)
        val before = s.song
        // A touch on a row's label only moves the cursor there.
        for (row in r.rows().filter { it != Row.SLOT }) {
            val b = r.box(r.rowId(row))
            r.tap(b.left.toInt() + 14, b.top.toInt() + 4)
            assertEquals("$row", r.field(row), r.state.instField)
        }
        assertSame(before, s.song)
        // Listen on: the lane, without touching the patch.
        r.focus(Row.LISTEN)
        r.tap(r.controlX(Row.LISTEN, 2), r.controlY(Row.LISTEN))
        assertEquals(2, r.state.listenChannel)
        assertSame(before, s.song)
        // Kind: a touch on a chip is the controller stepping that far, note and all.
        r.focus(Row.KIND)
        r.tap(r.controlX(Row.KIND, 1), r.controlY(Row.KIND))
        val stepped = controller(EditorSession(before), tone, Page.VOLUME, Row.KIND, Action.RIGHT)
        assertEquals(stepped.song.wsInstrument(tone), r.sound())
        assertEquals(WsKind.NOISE, r.sound()!!.kind)
        assertEquals("Make noise sound", s.undoLabel)
        assertEquals(stepped.message, s.message)
        assertEquals(WsRules.NOISE_LANE, r.state.listenChannel)
        assertEquals(Row.KIND, r.rows()[r.state.instField])
        // The noise sound's own rows.
        r.focus(Row.TAP)
        r.tap(r.controlX(Row.TAP, 5), r.controlY(Row.TAP))
        assertEquals(5, r.sound()!!.tap)
        assertEquals("Set tap mode", s.undoLabel)
        r.focus(Row.LFSR_RESET)
        r.tap(r.controlX(Row.LFSR_RESET, 1), r.controlY(Row.LFSR_RESET))
        assertTrue(r.sound()!!.lfsrReset)
        assertEquals("Set LFSR reset", s.undoLabel)
        r.tap(r.controlX(Row.LFSR_RESET, 1), r.controlY(Row.LFSR_RESET))
        assertTrue("the chip that is lit changes nothing", r.sound()!!.lfsrReset)
        // Pitch mode.
        r.advanced(Page.PITCH, Row.MODE)
        r.tap(r.controlX(Row.MODE, 1), r.controlY(Row.MODE))
        assertTrue(r.sound()!!.pitchRelative)
        assertEquals("Set pitch mode", s.undoLabel)
        repeat(4) { s.undo() }
        assertSame(before, s.song)
    }

    @Test
    fun theSampleRowsChipsAndTheFeedMakeTheControllersEdits() {
        val s = session(true)
        val r = rig(s, slot = 8).advanced(Page.SAMPLE, Row.FEED) // Voice tom: CPU-fed
        val before = s.song
        r.tap(r.controlX(Row.FEED, 1), r.controlY(Row.FEED))
        assertTrue(r.sound()!!.isDma)
        assertEquals("Feed by Sound DMA", s.undoLabel)
        assertEquals(Row.FEED, r.rows()[r.state.instField])
        r.focus(Row.RATE)
        r.tap(r.controlX(Row.RATE, 3), r.controlY(Row.RATE))
        assertEquals(3, r.sound()!!.rate)
        assertEquals("Set DMA rate", s.undoLabel)
        r.focus(Row.SAMPLE_LOOP)
        r.tap(r.controlX(Row.SAMPLE_LOOP, 1), r.controlY(Row.SAMPLE_LOOP))
        assertTrue(r.sound()!!.loop)
        assertEquals("Set sample loop", s.undoLabel)
        r.focus(Row.BACKWARDS)
        r.tap(r.controlX(Row.BACKWARDS, 1), r.controlY(Row.BACKWARDS))
        assertTrue(r.sound()!!.backwards)
        assertEquals("Set backwards", s.undoLabel)
        // Back to the CPU: the pages follow.
        r.focus(Row.FEED)
        r.tap(r.controlX(Row.FEED, 0), r.controlY(Row.FEED))
        assertFalse(r.sound()!!.isDma)
        assertTrue(Row.ROOT in r.rows())
        repeat(5) { s.undo() }
        assertSame(before, s.song)
    }

    @Test
    fun aSliderDragIsOneUndoStepHeardWhileListenIsHeldAndEndsWithItsPage() {
        val s = session()
        custom(s)
        val r = rig(s, slot = 9).advanced(Page.VOLUME, Row.SWEEP)
        val before = s.song
        // Sweep: every value the slider passes is written, and undone as one step.
        val y = r.controlY(Row.SWEEP)
        r.pane.controller.press(Action.AUDITION)
        val heard = auditions.size
        assertTrue(r.down(r.near(Row.SWEEP, 6).first, y))
        assertNotNull(r.panel.cancelTouch)
        r.painter.move(r.near(Row.SWEEP, 40).first, y); r.draw()
        val (fallX, fall) = r.near(Row.SWEEP, -64)
        assertTrue(fall in -66..-62)
        r.painter.move(fallX, y); r.draw()
        r.painter.up(0, 0)
        r.pane.controller.release(Action.AUDITION)
        assertEquals(fall, r.sound()!!.sweep)
        assertEquals("Set sweep", s.undoLabel)
        assertTrue(auditions.size >= heard + 2)
        s.undo()
        assertSame(before, s.song)
        // The wave: the controller's step, which also points a following Wave view at it.
        r.focus(Row.WAVE)
        r.tap(r.controlX(Row.WAVE, 6), r.controlY(Row.WAVE))
        assertEquals(6, r.sound()!!.wave)
        assertEquals(6, s.selection.wave)
        assertEquals("Set wave", s.undoLabel)
        s.undo()
        // Length, loop and release, as the controller's own edits write them.
        r.focus(Row.LENGTH)
        val (lengthX, length) = r.near(Row.LENGTH, 16)
        assertTrue(length in 15..17)
        r.tap(lengthX, r.controlY(Row.LENGTH))
        assertEquals(WsEnvelopes.withLength(WsEnvelopeKind.VOLUME, before.wsInstrument(9)!!.volume, length, WsEnvelope.VOLUME, 15), r.sound()!!.volume)
        assertEquals("Set volume length", s.undoLabel)
        s.undo()
        r.focus(Row.LOOP)
        r.tap(r.controlX(Row.LOOP, 2), r.controlY(Row.LOOP))
        assertEquals(2, r.sound()!!.volume.loop)
        assertEquals("Set volume loop", s.undoLabel)
        r.tap(r.controlX(Row.LOOP, -1), r.controlY(Row.LOOP))
        assertEquals(-1, r.sound()!!.volume.loop)
        s.undo(); s.undo()
        r.focus(Row.RELEASE)
        r.tap(r.controlX(Row.RELEASE, 11), r.controlY(Row.RELEASE))
        assertEquals(11, r.sound()!!.volume.release)
        assertEquals("Set volume release", s.undoLabel)
        // The slider's left end is no release at all.
        r.tap(r.box(r.rowId(Row.RELEASE)).left.toInt() + 12, r.controlY(Row.RELEASE))
        assertEquals(-1, r.sound()!!.volume.release)
        s.undo(); s.undo()
        assertSame(before, s.song)
        // A drag ends when its page is left.
        r.focus(Row.LENGTH)
        val lx = r.near(Row.LENGTH, 13).first
        val ly = r.controlY(Row.LENGTH)
        assertTrue(r.down(lx, ly))
        val touched = s.song
        WsInstrumentView.showPage(r.pane.controller, 1)
        r.painter.move(lx + 20, ly)
        assertNull(r.panel.cancelTouch)
        assertSame(touched, s.song)
        r.painter.up(0, 0)
    }

    @Test
    fun theSampleSlidersChooseTheSampleTheRootAndTheLoopStart() {
        val s = session()
        val r = rig(s, slot = cpu).advanced(Page.SAMPLE, Row.SAMPLE)
        val before = s.song
        r.tap(r.controlX(Row.SAMPLE, 3), r.controlY(Row.SAMPLE))
        assertEquals(3, r.sound()!!.sample)
        assertEquals("the strip follows", 3, r.state.dpcmSample)
        assertEquals("Set sample", s.undoLabel)
        r.focus(Row.ROOT)
        r.tap(r.controlX(Row.ROOT, 60), r.controlY(Row.ROOT))
        assertEquals(60, r.sound()!!.root)
        assertEquals("Set root note", s.undoLabel)
        // The loop start applies once the loop is on.
        r.focus(Row.LOOP_START)
        assertFalse(r.painter.settings.hasControl(Row.LOOP_START.ordinal))
        r.focus(Row.SAMPLE_LOOP)
        r.tap(r.controlX(Row.SAMPLE_LOOP, 1), r.controlY(Row.SAMPLE_LOOP))
        r.focus(Row.LOOP_START)
        val frames = s.song.ws.samples[3].frames
        val b = r.box(r.rowId(Row.LOOP_START))
        r.tap(b.right.toInt() - 20, r.controlY(Row.LOOP_START))
        assertTrue(r.sound()!!.loopStart in frames / 2 until frames)
        assertEquals("Set loop start", s.undoLabel)
        repeat(4) { s.undo() }
        assertSame(before, s.song)
    }

    @Test
    fun aRowOfAnEmptySlotOnlyFocusesAndItsKindMakesTheSound() {
        val s = session()
        val r = rig(s, slot = free).advanced(Page.VOLUME, Row.LENGTH)
        val before = s.song
        for (row in listOf(Row.WAVE, Row.SWEEP, Row.LENGTH, Row.LOOP, Row.PRESET)) {
            r.focus(row)
            assertFalse("$row of an empty slot has no control", r.painter.settings.hasControl(row.ordinal))
            r.tap(r.rowId(row))
            assertEquals(r.field(row), r.state.instField)
        }
        assertSame(before, s.song)
        r.focus(Row.KIND)
        r.tap(r.controlX(Row.KIND, 1), r.controlY(Row.KIND))
        assertEquals(defaultWsInstrument(free, WsKind.NOISE), r.sound())
        s.undo()
        assertSame(before, s.song)
    }

    @Test
    fun thePageTabsShowTheirPagesKeepingTheCursorOnTheSameKindOfRow() {
        val s = session()
        val r = rig(s, slot = tone).advanced(Page.VOLUME, Row.LOOP)
        val before = s.song
        val pages = WsInstrumentView.pages(s.song, r.state)
        for (i in listOf(2, 3, 1, 0)) {
            r.tap(WsCartSoundPainter.PAGE + i)
            assertEquals(pages[i], WsInstrumentView.page(s.song, r.state))
            assertEquals(Row.LOOP, r.rows()[r.state.instField])
            assertEquals(0, r.state.envStep)
        }
        // A sample sound's first page is the Sample page; coming to it puts the strip on the sound's own sample.
        val v = rig(s, slot = cpu).advanced(Page.VOLUME, Row.KIND)
        v.state.dpcmSample = 3
        v.tap(WsCartSoundPainter.PAGE)
        assertEquals(Page.SAMPLE, WsInstrumentView.page(s.song, v.state))
        assertEquals(s.song.wsInstrument(cpu)!!.sample, v.state.dpcmSample)
        assertSame(before, s.song)
    }

    @Test
    fun theStepsAreDrawnWithAFingerAsOneUndoStepLikeTheOriginalPlot() {
        val s = session()
        custom(s)
        val r = rig(s, slot = 9).advanced(Page.VOLUME, Row.LENGTH)
        val before = s.song
        val plot = r.painter.steps
        val x2 = plot.columnOf(2) + 2
        val x5 = plot.columnOf(5) + 2
        assertTrue(r.down(x2, plot.rowOf(3)))
        assertEquals(r.field(Row.STEPS), r.state.instField)
        assertEquals(2, r.state.envStep)
        r.draw()
        r.painter.move(x5, plot.rowOf(12)); r.draw()
        r.painter.up(x5, plot.rowOf(12))
        assertEquals(3, r.sound()!!.volume.values[2])
        assertEquals(12, r.sound()!!.volume.values[5])
        assertEquals(5, r.state.envStep)
        assertEquals("Draw volume", s.undoLabel)
        s.undo()
        assertSame(before, s.song)
        // Past the end a stroke appends one step at a time, as the original does.
        val size = before.wsInstrument(9)!!.volume.values.size
        val append = plot.columnOf(size) + 2
        assertTrue(r.down(append, plot.rowOf(7)))
        r.painter.up(append, plot.rowOf(7))
        assertEquals(size + 1, r.sound()!!.volume.values.size)
        assertEquals(7, r.sound()!!.volume.values.last())
        s.undo()
        // A signed envelope: the value under the finger, either side of zero.
        r.advanced(Page.ARPEGGIO, Row.LENGTH)
        val arp = r.painter.steps
        assertTrue(r.down(arp.columnOf(1) + 2, arp.rowOf(-7)))
        r.painter.up(0, 0)
        assertEquals(-7, r.sound()!!.arpeggio.values[1])
        assertEquals("Draw arpeggio", s.undoLabel)
        s.undo()
        assertSame(before, s.song)
    }

    @Test
    fun theSampleTilesChooseASampleAndTheAddRowOpensItsMenu() {
        val s = session()
        val menus = Menus()
        s.onMenuRequest = { build -> build(menus) }
        val r = rig(s, slot = cpu).advanced(Page.SAMPLE, Row.SAMPLE)
        val before = s.song
        assertEquals(4, r.painter.tileCount)
        r.tap(WsCartSoundPainter.TILE + 2)
        assertEquals(2, r.state.dpcmSample)
        assertEquals(r.field(Row.SAMPLES), r.state.instField)
        assertSame("choosing a tile does not change the sound", before, s.song)
        // The name row focuses; the Add row focuses and opens the menu the controller's Edit opens there.
        r.tap(r.rowId(Row.SAMPLE_NAME))
        assertEquals(r.field(Row.SAMPLE_NAME), r.state.instField)
        assertEquals("", menus.menu)
        r.tap(r.rowId(Row.ADD))
        assertEquals(r.field(Row.ADD), r.state.instField)
        assertTrue(menus.menu.startsWith("Add samples to sound 03"))
        assertSame(before, s.song)
        // With more samples than tiles the strip runs to keep the chosen one in sight.
        s.apply("t") { song -> song.copy(sound = song.ws.copy(samples = List(20) { i -> WsSample("S$i", listOf(128, 200, 60, 128)) })) }
        r.draw()
        for (i in listOf(0, 3, 4, 19, 18, 9, 0)) {
            r.state.dpcmSample = i
            r.draw()
            assertTrue("sample $i is on the strip", i >= r.painter.tileScroll && i < r.painter.tileScroll + r.painter.tileCount)
            assertTrue(r.has(WsCartSoundPainter.TILE + i))
        }
    }

    @Test
    fun listenButtonHoldsTheAuditionForAsLongAsItIsTouched() {
        val s = session()
        val r = rig(s)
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
        val s = session()
        custom(s)
        val basic = rig(s)
        basic.frames = 0
        basic.state.instrument = 3; basic.state.instField = 3; basic.draw()
        s.editWsInstrument(4, "t") { it.copy(wave = 5) }; basic.state.instrument = 4; basic.draw()
        basic.pane.controller.press(Action.AUDITION); basic.draw(); basic.now += 100; basic.draw()
        basic.pane.controller.release(Action.AUDITION)
        basic.advanced(Page.VOLUME, Row.STEPS)
        s.editWsEnvelope(4, WsEnvelopeKind.VOLUME, "t") { WsEnvelopes.withValue(WsEnvelopeKind.VOLUME, it, 0, 3, WsEnvelope.VOLUME) }; basic.draw()
        basic.state.instrument = 3; basic.advanced(Page.SAMPLE, Row.SAMPLES); basic.state.dpcmSample = 2; basic.draw()
        assertEquals("Basic draws only when something changes", 0, basic.frames)

        val full = rig(s, palette = Palette.CARTRIDGE)
        full.now = 10_000; full.draw()
        full.frames = 0
        full.draw()
        assertEquals("a settled Full screen is still", 0, full.frames)
        full.state.instrument = 4; full.draw() // slot bump, new description
        assertTrue(full.frames > 0)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals("every effect is over within a second", 0, full.frames)
        s.editWsInstrument(4, "t") { it.copy(wave = 6) }; full.draw() // value flash
        assertTrue(full.frames > 0)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals(0, full.frames)
        // While a held sound lasts the display follows it; one that has died away leaves it still.
        s.setWsInstrument(4, WsInstrument(name = "Held", volume = env(12, 10, 8, loop = 2)), "t")
        full.now += 1_000; full.draw()
        full.pane.controller.press(Action.AUDITION); full.draw()
        full.now += 5_000; full.frames = 0; full.draw()
        assertTrue("a held tone keeps the display moving", full.frames > 0)
        full.pane.controller.release(Action.AUDITION)
        s.setWsInstrument(4, WsInstrument(name = "Pluck", volume = env(12, 8, 4, 0)), "t")
        full.now += 1_000; full.draw()
        full.pane.controller.press(Action.AUDITION); full.draw()
        full.now += 5_000; full.frames = 0; full.draw()
        assertEquals("a pluck that has faded leaves the display still", 0, full.frames)
        full.pane.controller.release(Action.AUDITION)
        // A recording that plays once is over when its last frame is.
        full.state.instrument = cpu; full.now += 1_000; full.draw()
        full.now += 1_000; full.draw()
        full.pane.controller.press(Action.AUDITION); full.draw()
        full.now += 20; full.frames = 0; full.draw()
        assertTrue("a recording is followed while it plays", full.frames > 0)
        full.now += 30_000; full.frames = 0; full.draw()
        assertEquals("and left alone once it is over", 0, full.frames)
        full.pane.controller.release(Action.AUDITION)
        // The same on Advanced: a changed step flashes and settles.
        full.state.instrument = 9
        full.advanced(Page.VOLUME, Row.STEPS)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals(0, full.frames)
        s.editWsEnvelope(9, WsEnvelopeKind.VOLUME, "t") { WsEnvelopes.withValue(WsEnvelopeKind.VOLUME, it, 1, 2, WsEnvelope.VOLUME) }; full.draw()
        assertTrue(full.frames > 0)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals(0, full.frames)
    }

    @Test
    fun fullAtRestDrawsThePixelsOfBasic() {
        for (color in listOf(false, true)) for (slot in kinds(color)) for (page in listOf(-1, 0, 1, 3)) {
            fun draw(palette: Palette): RasterSurface {
                val surface = RasterSurface(1024, 768)
                var now = 0L
                val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = slot)
                if (page >= 0) { state.soundPanel("ws").advanced = true; state.envelope = page; state.instField = 4 }
                val pane = PaneView(EditorSession(if (color) WscSystem.demo() else WsSystem.demo()), state, 1f, surface, { now }, {})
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
                if (full.image.getRGB(x, y) != basic.image.getRGB(x, y)) throw AssertionError("${if (color) "Color" else "mono"} slot $slot page $page differs at $x,$y")
            }
        }
    }

    @Test
    fun theRowListsMadeOnceAreTheListsTheViewBuilt() {
        // The lists normalise() and the painters share must be what the view's rules say for every kind, feed, model and page.
        for (color in listOf(false, true)) {
            val s = session(color)
            for (slot in kinds(color)) {
                val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = slot)
                val ins = s.song.wsInstrument(slot)
                val pages = WsInstrumentView.pages(s.song, state)
                val expectedPages = when (ins?.kind ?: WsKind.TONE) {
                    WsKind.TONE -> listOf(Page.VOLUME, Page.ARPEGGIO, Page.PITCH, Page.WAVES)
                    WsKind.NOISE -> listOf(Page.VOLUME, Page.ARPEGGIO, Page.PITCH, Page.TAPS)
                    WsKind.SAMPLE -> if (ins!!.isDma) listOf(Page.SAMPLE, Page.VOLUME) else listOf(Page.SAMPLE, Page.VOLUME, Page.ARPEGGIO, Page.PITCH)
                }
                assertEquals(expectedPages, pages)
                for (i in pages.indices) {
                    state.envelope = i
                    val head = buildList {
                        add(Row.SLOT); add(Row.NAME); add(Row.LISTEN); add(Row.KIND)
                        if (ins?.kind == WsKind.SAMPLE && color) add(Row.FEED)
                        add(Row.PRESET)
                        when (ins?.kind ?: WsKind.TONE) {
                            WsKind.TONE -> { add(Row.WAVE); add(Row.SWEEP); add(Row.SWEEP_TIME) }
                            WsKind.NOISE -> { add(Row.TAP); add(Row.LFSR_RESET) }
                            WsKind.SAMPLE -> Unit
                        }
                        add(Row.PAGE)
                    }
                    val tail = when {
                        pages[i].envelope == null && ins?.isDma == true -> listOf(Row.SAMPLE, Row.RATE, Row.SAMPLE_LOOP, Row.BACKWARDS, Row.SAMPLES, Row.SAMPLE_NAME, Row.ADD)
                        pages[i].envelope == null -> listOf(Row.SAMPLE, Row.ROOT, Row.SAMPLE_LOOP, Row.LOOP_START, Row.SAMPLES, Row.SAMPLE_NAME, Row.ADD)
                        pages[i].envelope == WsEnvelopeKind.PITCH -> listOf(Row.LENGTH, Row.LOOP, Row.RELEASE, Row.MODE, Row.STEPS)
                        else -> listOf(Row.LENGTH, Row.LOOP, Row.RELEASE, Row.STEPS)
                    }
                    assertEquals("${if (color) "Color" else "mono"} slot $slot page ${pages[i]}", head + tail, WsInstrumentView.rows(s.song, state))
                    assertSame(WsInstrumentView.rows(s.song, state), WsInstrumentView.rows(s.song, state))
                }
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
    fun aWholePaneOfEitherModelIsDrawnInTheCartridgeLookWithNoPlatformText() {
        // What ColourThemeTest asks of every ported view: the pane's ground first, its lettering as filled rectangles.
        for (system in listOf(WsSystem, WscSystem)) for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) for (advanced in listOf(false, true)) {
            val surface = Fills()
            val state = ViewState(kind = ViewKind.INSTRUMENT)
            state.soundPanel("ws").advanced = advanced
            val pane = PaneView(EditorSession(system.blank()), state, 1f, surface, { 0L }, {})
            pane.palette = palette
            pane.draw(1024, 768)
            assertEquals(palette.BG, surface.colours.first())
            assertTrue(surface.colours.contains(palette.TEXT))
            assertEquals("${system.id} ${palette.id}: no platform text", 0, surface.texts)
            // The display is the mono WonderSwan's glass on both models, and nothing on it is in colour.
            assertTrue(surface.colours.contains(WsCartLcd.PAPER))
            assertTrue(surface.colours.contains(WsCartLcd.INK))
        }
        // The other colour themes still get the original painter.
        val surface = Fills()
        val pane = PaneView(EditorSession(WsSystem.blank()), ViewState(kind = ViewKind.INSTRUMENT), 1f, surface, { 0L }, {})
        pane.palette = Palette.SLATE
        pane.draw(1024, 768)
        assertTrue(surface.texts > 0)
    }

    @Test
    fun theGlassShowsOnlyItsSixGreys() {
        // Inside the display's frame every pixel is one of the Wave view's greys: the same glass, and no colour on it.
        val greys = setOf(WsCartLcd.PAPER, WsCartLcd.GHOST, WsCartLcd.FAINT, WsCartLcd.MID, WsCartLcd.DIM, WsCartLcd.INK)
        assertEquals(6, greys.size)
        val look = WsCartWavePainter.LOOK
        assertEquals(setOf(look.paper, look.cell, look.faint, look.fill, look.dim, look.ink), greys)
        for (color in listOf(false, true)) for (slot in kinds(color)) for (advanced in listOf(false, true)) {
            val shot = Pixels(session(color), slot, advanced)
            val p = shot.painter
            // Everything inside the frame's edge, on either face.
            for (y in p.displayY + 2 until p.displayY + p.displayHeight - 2) for (x in p.displayX + 2 until p.displayX + p.displayWidth - 2) {
                assertTrue("slot $slot advanced $advanced pixel $x,$y is ${Integer.toHexString(shot.at(x, y))}", shot.at(x, y) in greys)
            }
            assertTrue(p.displayWidth > 150 && p.displayHeight > 90)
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
        for (color in listOf(false, true)) for (slot in kinds(color)) for (page in listOf(-1, 0, 1)) for ((width, height) in listOf(1024 to 768, 1280 to 800)) {
            fun draw(surface: Surface) {
                var now = 0L
                val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = slot)
                if (page >= 0) { state.soundPanel("ws").advanced = true; state.envelope = page; state.instField = 3 }
                val pane = PaneView(EditorSession(if (color) WscSystem.demo() else WsSystem.demo()), state, 1f, surface, { now }, {})
                pane.palette = Palette.CARTRIDGE
                pane.controllerFocused = true
                pane.draw(width, height)
                now = 60_000L
                pane.draw(width, height)
            }
            val direct = RasterSurface(width, height).also { draw(it) }
            val blit = BlitSurface(RasterSurface(width, height)).also { draw(it) }
            assertEquals("slot $slot page $page: one image a frame", 2, blit.blits)
            for (y in 0 until height) for (x in 0 until width) {
                if (direct.image.getRGB(x, y) != blit.inner.image.getRGB(x, y)) throw AssertionError("slot $slot page $page ${width}x$height differs at $x,$y")
            }
        }
    }
}
