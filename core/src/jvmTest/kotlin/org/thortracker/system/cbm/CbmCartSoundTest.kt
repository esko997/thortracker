package org.thortracker.system.cbm

import org.thortracker.AllocationBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.backend.CbmImage
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.MenuContext
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.model.Song
import org.thortracker.system.cbm.CbmInstrumentView.Page
import org.thortracker.system.cbm.CbmInstrumentView.Row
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
import org.thortracker.ui.cart.Px
import kotlin.math.roundToInt

/**
 * The VIC-20 / C16-Plus/4 instrument editor in the Cartridge look: its layout on every device's canvas for both
 * machines, its touch targets, and that a touch makes the same edit as the same touch (or the same button) on the
 * original screen.
 */
class CbmCartSoundTest {
    private val vic = EditorSession(VicSystem.demo())
    private val ted = EditorSession(TedSystem.demo())
    private val auditions = ArrayList<Int>()
    private val lanes = ArrayList<Int>()
    private var releases = 0

    init {
        for (s in listOf(vic, ted)) {
            s.onAudition = { lane, _, slot, _ -> auditions += slot; lanes += lane }
            s.onReleaseAudition = { releases++ }
        }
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
        val s: EditorSession, val width: Int = 1024, val height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL, palette: Palette = Palette.CARTRIDGE_BASIC, slot: Int = 2,
    ) {
        val state = ViewState(kind = ViewKind.INSTRUMENT, zoom = zoom, instrument = slot, instField = 2)
        val surface = Counting(width, height)
        var now = 0L
        var frames = 0
        val pane = PaneView(s, state, 2f, surface, { now }, { frames++ }).also { it.palette = palette; it.controllerFocused = true }
        val painter = CbmInstrumentView.cartPainter(pane) as CbmCartSoundPainter
        val px get() = pane.px
        val bottom get() = px.h - Cart.FOOTER
        val panel get() = state.soundPanel("cbm")
        val chip get() = s.song.cbm.chip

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
            if (page != null) state.envelope = maxOf(0, CbmInstrumentView.pages(s.song, state).indexOf(page))
            state.instField = if (row == null) 0 else maxOf(0, CbmInstrumentView.rows(s.song, state).indexOf(row))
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
        fun sound(): CbmInstrument? = s.song.cbmInstrument(state.instrument)
        fun shown(): CbmInstrument = CbmSoundFace.shown(pane.controller)
        fun rowId(row: Row) = CbmCartSoundPainter.ROW + row.ordinal
        fun field(row: Row) = CbmInstrumentView.rows(s.song, state).indexOf(row)
        fun pageId(page: Page) = CbmCartSoundPainter.PAGE + CbmInstrumentView.pages(s.song, state).indexOf(page)
        fun controls() = CbmSoundFace.controls(pane.controller)
        fun controlId(c: CbmSoundControl) = CbmCartSoundPainter.CONTROL + controls().indexOf(c)

        /** Where choice [k] of Sound control [c] is, laid out as the painter lays it out. */
        fun choice(c: CbmSoundControl, k: Int): Pair<Int, Int> {
            val b = box(controlId(c))
            val max = CbmSoundFace.maximum(pane.controller, c)
            val left = b.left.toInt() + 10
            val room = b.width().toInt() - 14
            val y = b.top.toInt() + 31
            val slider = c == CbmSoundControl.SAMPLE || c == CbmSoundControl.ROOT || c == CbmSoundControl.LOOP_START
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
        /** The value of row [row]'s slider nearest [want] that some canvas column gives. */
        fun reachable(row: Row, want: Int): Int {
            val b = box(rowId(row))
            val y = controlY(row)
            var best = Int.MIN_VALUE
            for (x in b.left.toInt() until b.right.toInt()) if (painter.settings.controlAt(row.ordinal, x, y)) {
                val v = painter.settings.valueAt(row.ordinal, x)
                if (best == Int.MIN_VALUE || kotlin.math.abs(v - want) < kotlin.math.abs(best - want)) best = v
            }
            return best
        }
        fun controlY(row: Row): Int {
            val b = box(rowId(row))
            for (y in b.top.toInt() until b.bottom.toInt()) if (painter.settings.controlAt(row.ordinal, b.right.toInt() - 30, y) && painter.settings.controlAt(row.ordinal, b.right.toInt() - 30, y + 3)) return y + 3
            throw AssertionError("$row shows no control")
        }
    }

    private fun rig(s: EditorSession, width: Int = 1024, height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL, palette: Palette = Palette.CARTRIDGE_BASIC, slot: Int = 2) =
        Rig(s, width, height, zoom, palette, slot).also { it.draw() }

    private val displays = listOf(
        Triple(1024, 768, PaneZoom.NORMAL),  // Brick, 341 x 256
        Triple(1280, 800, PaneZoom.NORMAL),  // Deck, 426 x 266
        Triple(1920, 1080, PaneZoom.NORMAL), // Thor top, 480 x 270
        Triple(1240, 1080, PaneZoom.NORMAL), // Thor bottom, 413 x 360
        Triple(1280, 800, PaneZoom.SMALL),   // Deck one step out, 640 x 400
    )

    /** The demos' slots by kind. The VIC-20: a gated tone, the swell that takes the master volume, a fade with a release, a noise drum. */
    private val GATED = 2
    private val V_SWELL = 4
    private val V_FADE = 5
    private val V_HAT = 6
    /** The C16: a noise sound, the swell, a sample sound. */
    private val T_NOISE = 5
    private val T_SWELL = 6
    private val T_SAMPLE = 8
    private val EMPTY = 40
    private val CUSTOM = 3

    private fun slotsOf(s: EditorSession) = if (s === vic) listOf(CUSTOM, GATED, V_SWELL, V_FADE, V_HAT, EMPTY) else listOf(CUSTOM, GATED, T_NOISE, T_SWELL, T_SAMPLE, EMPTY)

    private fun overlap(a: Rect, b: Rect) = a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    private fun env(vararg values: Int, loop: Int = -1, release: Int = -1) = CbmEnvelope(values.toList(), loop, release)

    /** A tone with a loop, a release and every envelope in use, in slot 3. */
    private fun custom(s: EditorSession, slot: Int = CUSTOM): CbmInstrument {
        val top = s.song.cbm.chip.maxVolume
        val ins = CbmInstrument(
            name = "Fixture", volume = CbmEnvelope(listOf(15, 13, 11, 9, 8, 9, 10, 9, 8, 6, 4, 2, 0).map { it * top / 15 }, loop = 4, release = 9),
            arpeggio = env(0, 0, 4, 4, 7, 7, 12, 12, -5, -5, loop = 2), pitch = env(0, 6, 12, 24, 40, 24, 12, 0, -12, -40),
            waves = env(1, 1, 1, 0, 1, 1, 0, 1, 1, 0, loop = 4, release = 7),
        )
        s.setCbmInstrument(slot, ins, "Fixture")
        return ins
    }

    private fun pagesOf(s: EditorSession, slot: Int): List<Page?> = listOf<Page?>(null) + CbmInstrumentView.pages(s.song, ViewState(instrument = slot))

    // ---- layout ------------------------------------------------------------------------------------------------

    @Test
    fun everyTargetHasItsOwnPlaceInsideTheCanvasOnEveryDeviceOnBothMachines() {
        for (s in listOf(vic, ted)) {
            custom(s)
            for ((w, h, zoom) in displays) for (slot in slotsOf(s)) for (page in pagesOf(s, slot)) {
                val r = Rig(s, w, h, zoom, slot = slot)
                if (page == null) { r.state.instField = 2; r.draw() } else r.advanced(page, Row.PRESET)
                val where = "${r.chip} ${r.px.w}x${r.px.h} slot $slot ${page ?: "Sound"}"
                assertEquals("$where draws only rectangles", 0, r.surface.other)
                assertEquals("$where stays inside the pane", 0, r.surface.outside)
                assertEquals("$where draws whole canvas pixels", 0, r.surface.ragged)
                assertTrue("$where draws", r.surface.rects > 200)
                assertEquals("$where leaves the letters as it found them", 1, r.px.wide)

                val chrome = listOf(CartSound.TAB, CartSound.TAB + 1, CartSound.NAME, CartSound.PREVIOUS, CartSound.NEXT, CartSound.LISTEN) +
                    (0 until r.painter.slotCount).map { CartSound.SLOT + it }
                val own = when (page) {
                    null -> (0 until r.controls().size).map { CbmCartSoundPainter.CONTROL + it } + (0 until r.chip.channels).map { CbmCartSoundPainter.LANE + it }
                    else -> CbmInstrumentView.rows(s.song, r.state).filter { it != Row.SLOT }.map { r.rowId(it) } +
                        CbmInstrumentView.pages(s.song, r.state).map { r.pageId(it) } +
                        (if (page.envelope != null) listOf(CbmCartSoundPainter.PLOT) else (0 until r.painter.sampleCount).map { CbmCartSoundPainter.SAMPLE + r.painter.sampleScroll + it })
                }
                val all = chrome + own
                for (id in all) {
                    val b = r.box(id)
                    assertTrue("$where target $id inside the canvas: $b", b.left >= 0 && b.top >= 0 && b.right <= r.px.w && b.bottom <= r.bottom)
                    assertTrue("$where target $id is big enough to touch: $b", b.width() >= 12 && b.height() >= 7)
                }
                for (i in all.indices) for (j in i + 1 until all.size) {
                    assertFalse("$where targets ${all[i]} and ${all[j]} overlap", overlap(r.box(all[i]), r.box(all[j])))
                }
                // The chip's own rows lie between the slot strip and the description.
                for (id in own) {
                    val b = r.box(id)
                    assertTrue("$where target $id in the chip's rows: $b", b.top >= CartSound.STRIP_TOP + CartSound.STRIP_HEIGHT && b.bottom <= r.box(CartSound.LISTEN).top + 2)
                }
                // The paper lies inside the machine's frame, and the deck's lanes and scale inside the paper.
                val p = r.painter
                assertTrue("$where paper", p.paperW > 100 && p.paperH > 60 && p.paperX >= 8 && p.paperX + p.paperW <= r.px.w - 8)
                if (page == null) {
                    val d = p.timing
                    val first = if (d.titleY >= 0) d.titleY else d.noteY
                    assertTrue("$where deck on the paper", d.left >= p.paperX && d.right <= p.paperX + p.paperW && first >= p.paperY && d.statusY + 7 <= p.paperY + p.paperH)
                    assertTrue("$where the deck's lines stand in order", d.titleY < d.noteY && d.noteY < d.lanesTop && d.lanesTop < d.headingY && d.headingY < d.scaleTop && d.scaleBottom < d.statusY)
                    assertEquals("$where the tracks end where the paper's letters do", d.right, d.tracksX + d.tracksWidth)
                } else {
                    assertEquals("$where steps", page.envelope != null, r.has(CbmCartSoundPainter.PLOT))
                    if (page.envelope == null) assertEquals("$where shows the kit's four samples", 4, r.painter.sampleCount)
                    // Every row of the page is on screen at once: the list never has to scroll.
                    assertFalse("$where list scrolls", r.painter.settings.scrolling)
                }
            }
        }
    }

    @Test
    fun theVic20sScreenIsTwentyTwoWideColumnsOnTheSmallestCanvas() {
        val r = rig(vic)
        val look = r.painter.shownLook
        assertSame(CbmCartScreen.VIC, look)
        // Letters two pixels wide, twelve canvas pixels a column, eight rows a line: 22 columns across the paper.
        assertEquals(2, look.wide)
        assertEquals(22, (r.painter.paperW - 2) / look.column)
        assertTrue("a thick border", r.painter.paperX - 10 >= 26)
        // Half a column a tick: 32 ticks beside five letters of lane name and a gap.
        assertEquals(32, r.painter.timing.ticks)
        assertEquals(look.column * 6, r.painter.timing.tracksX - r.painter.timing.left)
        // Nine lines fit: the lane's note, the four lanes, the volume's heading, its scale on two, and what the sound
        // does to it. The deck's title is the line that gives way; a taller canvas has it.
        val d = r.painter.timing
        assertEquals(-1, d.titleY)
        for (y in listOf(d.lanesTop, d.headingY, d.statusY)) assertEquals(0, (y - d.noteY) % look.line)
        assertEquals(9, (d.statusY - d.noteY) / look.line + 1)
        assertTrue(rig(vic, 1240, 1080).painter.timing.titleY >= 0)
        // The C16's letters are the app's own, its ticks finer, and with three lanes it has room for every line.
        val t = rig(ted)
        assertSame(CbmCartScreen.TED, t.painter.shownLook)
        assertEquals(1, t.painter.shownLook.wide)
        assertTrue(t.painter.timing.ticks > 56)
        assertTrue(t.painter.timing.titleY >= 0)
    }

    @Test
    fun controlsStandInTheOrderTheDPadWalksThem() {
        for (s in listOf(vic, ted)) for ((w, h, zoom) in displays) for (slot in slotsOf(s)) {
            val r = Rig(s, w, h, zoom, slot = slot)
            r.draw()
            // Sound: Left and Right walk the controls, which stand left to right in one row under the deck.
            val controls = (0 until r.controls().size).map { r.box(CbmCartSoundPainter.CONTROL + it) }
            assertEquals(r.controls().size, r.painter.controlCount)
            for (i in 1 until controls.size) {
                assertEquals(controls[0].top, controls[i].top)
                assertTrue("${r.px.w}: control $i follows ${i - 1}", controls[i].left >= controls[i - 1].right)
            }
            assertTrue(r.box(CbmCartSoundPainter.DECK).bottom <= controls[0].top)
            // The lanes stand top to bottom in the chip's own order.
            for (i in 1 until r.chip.channels) assertTrue(r.box(CbmCartSoundPainter.LANE + i).top >= r.box(CbmCartSoundPainter.LANE + i - 1).bottom)
            // Advanced: Up and Down walk the faces, the slot, then the settings, which stand top to bottom.
            for (page in pagesOf(s, slot).filterNotNull()) {
                val a = Rig(s, w, h, zoom, slot = slot).advanced(page)
                val rows = CbmInstrumentView.rows(s.song, a.state).filter { it != Row.SLOT }.map { a.box(a.rowId(it)) }
                assertTrue(a.box(CartSound.TAB).bottom <= a.box(CartSound.SLOT).top + 1)
                assertTrue(a.box(CartSound.SLOT).bottom <= rows[0].top)
                for (i in 1 until rows.size) assertTrue(rows[i].top >= rows[i - 1].bottom)
                // Left and Right walk the steps and the pages, which stand left to right on the machine.
                val tabs = CbmInstrumentView.pages(s.song, a.state).map { a.box(a.pageId(it)) }
                for (i in 1 until tabs.size) assertTrue(tabs[i].left >= tabs[i - 1].right)
                assertTrue(tabs[0].left >= rows[0].right)
                if (page.envelope != null) {
                    assertTrue(a.box(CbmCartSoundPainter.PLOT).left >= rows[0].right)
                    assertTrue(a.painter.steps.columnOf(1) > a.painter.steps.columnOf(0))
                }
            }
        }
    }

    @Test
    fun extraRoomGoesToTheScreen() {
        for (s in listOf(vic, ted)) {
            custom(s)
            val small = rig(s)
            val wide = rig(s, 1920, 1080)
            val tall = rig(s, 1240, 1080)
            val large = rig(s, 1280, 800, PaneZoom.SMALL)
            // Sound: a control keeps its height; wider canvases show more ticks, taller ones taller tracks and a taller scale.
            assertEquals(small.box(CbmCartSoundPainter.CONTROL).height(), large.box(CbmCartSoundPainter.CONTROL).height())
            assertTrue(wide.painter.timing.ticks > small.painter.timing.ticks + 16)
            assertTrue(large.painter.timing.ticks >= wide.painter.timing.ticks)
            assertTrue(large.painter.timing.ticks <= CbmCartDeck.MAX_TICKS)
            assertTrue(tall.painter.timing.laneHeight >= 2 * small.painter.timing.laneHeight)
            assertTrue(tall.painter.timing.unit > small.painter.timing.unit)
            assertTrue(large.painter.timing.unit >= tall.painter.timing.unit)
            // The scale holds every level of the chip's volume at a whole number of rows each.
            for (r in listOf(small, wide, tall, large)) {
                val d = r.painter.timing
                assertEquals(s.song.cbm.chip.maxVolume * d.unit, d.scaleBottom - d.scaleTop)
            }
            // Advanced: the list stays a list's width; the screen grows both ways.
            small.state.instrument = CUSTOM; large.state.instrument = CUSTOM
            small.advanced(Page.VOLUME); large.advanced(Page.VOLUME)
            val row = small.rowId(Row.PRESET)
            assertTrue(large.box(row).width() - small.box(row).width() <= 80)
            assertTrue(large.box(CbmCartSoundPainter.PLOT).width() - small.box(CbmCartSoundPainter.PLOT).width() > 120)
            assertTrue(large.box(CbmCartSoundPainter.PLOT).height() - small.box(CbmCartSoundPainter.PLOT).height() > 80)
            // A wide list shows its controls beside the labels; the smallest only the focused row's.
            assertTrue(large.painter.settings.inline)
            assertFalse(small.painter.settings.inline)
            // A tall canvas shows a small deck under the list too; the smallest has no room for it.
            assertTrue(large.painter.miniShown)
            assertTrue(large.painter.smallTiming.ticks >= 12)
            assertFalse(small.painter.miniShown)
        }
        // The Sample page: a taller recording, and more of the list.
        val a = rig(ted, slot = T_SAMPLE).advanced(Page.SAMPLE)
        val b = rig(ted, 1240, 1080, slot = T_SAMPLE).advanced(Page.SAMPLE)
        assertTrue(b.painter.pageShownRecording.width > a.painter.pageShownRecording.width)
        assertEquals(4, a.painter.sampleCount)
        assertFalse(b.painter.miniShown)
    }

    @Test
    fun theStripShowsARunOfTheSixtyFourSlotsThatFollowsTheSelection() {
        val r = rig(vic, slot = 1)
        // The caps at the strip's ends keep room for L1 and R1 (they name those while the strip is not focused).
        assertEquals(13, r.painter.slotCount)
        assertEquals(0, r.painter.slotScroll)
        for (slot in listOf(1, 14, 15, 40, 64, 63, 51, 50, 2, 1)) {
            r.state.instrument = slot
            r.draw()
            val first = r.painter.slotScroll + 1
            assertTrue("slot $slot on the strip (from $first)", slot >= first && slot < first + r.painter.slotCount)
            assertTrue(first >= 1 && first + r.painter.slotCount - 1 <= CbmSystem.SLOTS)
        }
        // The run moves only when the selection would leave it.
        r.state.instrument = 30; r.draw()
        val at = r.painter.slotScroll
        r.state.instrument = 29; r.draw()
        assertEquals(at, r.painter.slotScroll)
        // A tap picks the slot that is drawn there.
        r.tap(CartSound.SLOT + 3)
        assertEquals(at + 4, r.state.instrument)
        assertEquals(at + 4, vic.selection.instrument)
        // Wider canvases show more slots.
        assertTrue(rig(vic, 1280, 800, PaneZoom.SMALL).painter.slotCount > 24)
    }

    // ---- words -------------------------------------------------------------------------------------------------

    @Test
    fun everyDescriptionCanBeSetInTheTypefaceAndFitsTwoLinesOnTheSmallestCanvas() {
        val r = rig(vic)
        val chrome = CartSound(r.pane)
        val edit = r.pane.controller.k(Action.EDIT)
        val clear = r.pane.controller.k(Action.CLEAR)
        val editLr = r.pane.controller.editLr()
        chrome.begin(r.px, r.bottom)
        fun letters(text: String) { for (ch in text) assertTrue("no glyph for '$ch' in \"$text\"", CartFont.has(ch)) }
        fun check(text: String) {
            letters(text)
            assertTrue("\"$text\" takes more than two lines", chrome.descriptionLines(r.px, text) <= 2)
        }
        check(CartWords.MODE); check(CartWords.NAME); check(CbmCartWords.SAMPLE_NAME); check(CbmCartWords.NO_SAMPLES); check(CbmCartWords.SAMPLE_PAGE)
        check(CartWords.slot(edit)); check(CartWords.emptySlot(edit)); check(CartWords.preset(editLr, edit))
        val mixed = CbmInstrument(waves = env(1, 2, 0))
        val sounds = listOf(
            CbmInstrument(), CbmInstrument(wave = 2), mixed, CbmInstrument(volume = env(8, 4, 0)), CbmInstrument(volume = env(7, 1, 3, 2), waves = env(1, 1, 0, 1)),
            CbmInstrument(kind = CbmKind.SAMPLE), CbmInstrument(kind = CbmKind.SAMPLE, loop = true, loopStart = 1200, sample = 2), CbmInstrument(kind = CbmKind.SAMPLE, sample = 9),
            CbmInstrument(pitchRelative = true, volume = env(8, 4, 0, release = 1), arpeggio = env(0, 3, release = 1)), CbmInstrument(arpeggio = env(0, 3, release = 1)),
        )
        for (s in listOf(vic, ted)) for (sound in listOf(s.song.cbm, s.song.cbm.copy(samples = emptyList()))) for (ins in sounds) {
            val chip = sound.chip
            if (chip == CbmChip.VIC && (ins.kind == CbmKind.SAMPLE || ins.playsNoise)) continue
            for (c in CbmSoundMacros.controls(chip, ins)) for (index in listOf(-1, 0, 1)) check(CbmCartWords.control(c, sound, ins, index))
            for (lane in 0 until chip.channels) { check(CbmCartWords.listen(chip, ins, lane, "A#0", "B-3")); check(CbmCartWords.listen(chip, null, lane, "A#0", "B-3")) }
            for (kind in listOf(CbmKind.TONE, CbmKind.SAMPLE, null)) check(CbmCartWords.kind(kind, 13855, edit))
            check(CbmCartWords.wave(ins))
            for (k in CbmEnvelopeKind.entries) {
                for (noise in listOf(false, true)) check(CbmCartWords.envelope(k, chip, noise))
                for (size in listOf(0, 1, 255)) check(CbmCartWords.length(k, size, 5100))
                for (e in listOf(env(), env(1, 2, 3, loop = 1), env(1, 2, 3, loop = 0, release = 2))) { check(CbmCartWords.loop(e)); check(CbmCartWords.release(ins, k, e)) }
            }
            check(CbmCartWords.relative(ins)); check(CbmCartWords.sample(sound, ins, "8.27 s")); check(CbmCartWords.root(13855)); check(CbmCartWords.sampleLoop(ins))
            check(CbmCartWords.loopStart(ins, 65535)); check(CbmCartWords.loopStart(ins, 0)); check(CbmCartWords.samples(sound, edit, clear)); check(CbmCartWords.add(edit, 13855))
        }
        // The capitals on the screens, and every preset's and lane's name.
        for (list in listOf(CbmCartWords.CONTROL, CbmCartWords.CONTROL_SHORT, CbmCartWords.WHY, CbmCartWords.WHY_SHORT, CbmCartWords.VIC_LANE, CbmCartWords.TED_LANE,
            CbmCartWords.PAGE, CbmCartWords.PAGE_MEDIUM, CbmCartWords.PAGE_SHORT, CbmCartWords.ROW, CbmCartWords.KIND, CbmCartWords.WAVE, CbmCartWords.PITCH_MODE,
            CbmCartDeck.VIC_LANES, CbmCartDeck.TED_LANES)) for (word in list) letters(word)
        for (chip in CbmChip.entries) for (p in CbmPresets.forChip(chip)) letters(p.name.uppercase())
        // What every showing sound of both demos says on its deck and in its lists.
        for (s in listOf(vic, ted)) for (slot in 1..CbmSystem.SLOTS) for (advanced in listOf(false, true)) {
            val q = Rig(s, slot = slot)
            if (advanced) q.advanced(Page.VOLUME, Row.PRESET) else q.draw()
            val d = q.painter.timing
            for (lines in listOf(d.title, d.heading, d.status, d.note)) for (line in lines) letters(line)
        }
    }

    @Test
    fun theDecksLinesFitTheVic20sTwentyTwoColumnsWithoutBeingCut() {
        // On the smallest canvas every line of the deck has a wording that fits, so none is left out.
        for (s in listOf(vic, ted)) for (slot in slotsOf(s)) for (lane in 0 until s.song.cbm.chip.channels) {
            val r = Rig(s, slot = slot)
            r.state.listenChannel = lane
            r.draw()
            val d = r.painter.timing
            val room = d.right - d.left
            r.px.wide = r.painter.shownLook.wide
            for ((what, lines) in listOf("title" to d.title, "heading" to d.heading, "status" to d.status, "note" to d.note)) {
                if (lines.all { it.isEmpty() }) continue
                assertTrue("${r.chip} slot $slot: no $what fits $room", lines.any { it.isNotEmpty() && r.px.textWidth(it) <= room })
                // And the wording it gets is the longest that fits, never one that is cut.
                assertTrue(lines.filter { it.isNotEmpty() }.zipWithNext().all { (a, b) -> a.length >= b.length })
            }
            r.px.wide = 1
        }
    }

    // ---- the deck reads the stored sound -----------------------------------------------------------------------

    @Test
    fun theDeckShowsTheStoredGateAndTheChipsOneVolume() {
        // A plain gated tone: eight ticks of square, then off; the master volume is the song's, left alone.
        val r = rig(vic, slot = GATED)
        val d = r.painter.timing
        val pluck = vic.song.cbmInstrument(GATED)!!
        assertEquals(listOf(1, 1, 1, 1, 1, 1, 1, 1, 0), pluck.waves.values)
        for (t in 0 until d.ticks) {
            assertEquals("tick $t", if (t < 8) 1 else 0, d.gate[t])
            assertEquals(vic.song.cbm.volume, d.level[t])
        }
        assertFalse(d.owned)
        assertEquals(-1, d.offAt)
        assertEquals(8, CbmCartDeck.endTick(pluck))
        // The song's own level is what an untaken volume shows.
        vic.apply("t") { it.copy(sound = it.cbm.copy(volume = 6)) }
        r.draw()
        assertEquals(6, d.level[0])
        vic.undo()
        // The swell takes the volume: its steps, four ticks each, then the last holds.
        r.state.instrument = V_SWELL; r.draw()
        val swell = vic.song.cbmInstrument(V_SWELL)!!
        assertTrue(d.owned)
        for (t in 0 until d.ticks) {
            assertEquals(1, d.gate[t])
            assertEquals("tick $t", swell.volume.values[minOf(t, swell.volume.values.size - 1)], d.level[t])
        }
        assertEquals(Int.MAX_VALUE, CbmCartDeck.endTick(swell))
        // A release: the held part repeats until OFF, and the deck's last ticks play what OFF does.
        r.state.instrument = V_FADE; r.draw()
        val fade = vic.song.cbmInstrument(V_FADE)!!
        assertEquals(1, fade.volume.release)
        assertTrue(d.offAt in 1 until d.ticks)
        for (t in 0 until d.offAt) assertEquals(15, d.level[t])
        for (t in d.offAt until d.ticks) assertEquals("tick $t", fade.volume.values[minOf(1 + t - d.offAt, fade.volume.values.size - 1)], d.level[t])
        assertEquals(0, d.level[d.ticks - 1])
        // A loop repeats while the note is held.
        custom(vic)
        r.state.instrument = CUSTOM; r.draw()
        val ins = vic.song.cbmInstrument(CUSTOM)!!
        for (t in 0 until d.offAt) {
            assertEquals(ins.waves.values[CbmCartDeck.heldStep(ins.waves, t)], d.gate[t])
            assertEquals(ins.volume.values[CbmCartDeck.heldStep(ins.volume, t)], d.level[t])
        }
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6, 4, 5, 6, 4), (0..10).map { CbmCartDeck.heldStep(ins.waves, it) })
        assertEquals(-1, CbmCartDeck.heldStep(CbmEnvelope.NONE, 3))
        // The C16's noise is a wave of its own on the gate; its volume has nine steps.
        val t = rig(ted, slot = T_NOISE)
        assertEquals(listOf(1, 2, 2, 2, 2, 2, 0, 0), (0..7).map { t.painter.timing.gate[it] })
        assertEquals(8, t.painter.timing.level[0])
        // A sample sound is the volume register's own: the deck shows its recording, cut into columns once.
        t.state.instrument = T_SAMPLE; t.draw()
        assertTrue(t.painter.timing.recording)
        assertFalse(t.painter.timing.owned)
        val rec = t.painter.shownRecording
        assertEquals(t.painter.timing.tracksWidth, rec.width)
        val builds = rec.builds
        val reads = t.painter.timing.reads
        repeat(5) { t.draw() }
        assertEquals("the recording is cut once", builds, rec.builds)
        assertEquals("the sound is read once", reads, t.painter.timing.reads)
        val data = ted.song.cbm.samples[ted.song.cbmInstrument(T_SAMPLE)!!.sample].data
        for (k in 0 until rec.width) {
            val a = (k.toLong() * data.size / rec.width).toInt()
            assertTrue(data[a] in rec.low(k)..rec.high(k))
        }
    }

    /** Keeps every rectangle, in canvas pixels, so a test can ask what colour a pixel ended up. */
    private class Pixels : Surface {
        class Fill(val x: Int, val y: Int, val w: Int, val h: Int, val colour: Int)
        val all = ArrayList<Fill>()
        var scale = 1
        var ox = 0f
        var oy = 0f
        override fun fillRect(l: Float, t: Float, r: Float, b: Float, color: Int) {
            all += Fill(((l - ox) / scale).roundToInt(), ((t - oy) / scale).roundToInt(), ((r - l) / scale).roundToInt(), ((b - t) / scale).roundToInt(), color)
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
        fun inside(x: Int, y: Int, w: Int, h: Int): List<Int> = all.filter { it.x >= x && it.y >= y && it.x + it.w <= x + w && it.y + it.h <= y + h }.map { it.colour }
    }

    /** A pane drawn once into [Pixels], with the painter that drew it. */
    private class Picture(val pixels: Pixels, val painter: CbmCartSoundPainter, val px: Px)

    private fun picture(song: Song, slot: Int, advanced: Boolean = false, page: Page? = null, width: Int = 1024, height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL,
                        palette: Palette = Palette.CARTRIDGE_BASIC, prepare: (ViewState) -> Unit = {}): Picture {
        val pixels = Pixels()
        val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = slot, instField = 2, zoom = zoom)
        state.soundPanel("cbm").advanced = advanced
        if (page != null) state.envelope = maxOf(0, CbmInstrumentView.pages(song, state).indexOf(page))
        if (advanced) state.instField = 3
        prepare(state)
        val pane = PaneView(EditorSession(song), state, 2f, pixels, { 0L }, {})
        pane.palette = palette
        val painter = CbmInstrumentView.cartPainter(pane) as CbmCartSoundPainter
        pane.motion.beginFrame()
        pane.px.begin(width, height, zoom, full = !palette.basic, nowMs = 0L)
        pixels.scale = pane.px.k
        pixels.ox = pane.px.px(0)
        pixels.oy = pane.px.py(0)
        pane.controller.normalise()
        painter.draw(pane.px, pane.px.h - Cart.FOOTER)
        return Picture(pixels, painter, pane.px)
    }

    @Test
    fun aSoundThatTakesTheMasterVolumeIsDrawnInTheCautionColourOnEveryVoice() {
        for (system in listOf(VicSystem, TedSystem)) {
            val look = CbmCartScreen.of(system.chip)
            val song = system.demo()
            val swell = if (system.chip == CbmChip.VIC) V_SWELL else T_SWELL
            val top = system.chip.maxVolume
            // The plain tone: no voice but the listening one carries anything, and the volume is in the calm colour.
            val plain = picture(song, GATED)
            val d = plain.painter.timing
            val lanes = system.chip.channels
            val quiet = (0 until lanes).filter { it != 0 }.flatMap { plain.pixels.inside(d.tracksX, d.lanesTop + it * d.lanePitch, d.tracksWidth, d.laneHeight) }
            assertTrue("${system.chip}: the other lanes are empty", quiet.none { it in look.hazard })
            assertEquals(look.calm[top], plain.pixels.at(d.tracksX + 2, d.scaleBottom - 1))
            assertEquals(look.gate[top], plain.pixels.at(d.tracksX + 1, d.lanesTop + d.laneHeight - 1))
            assertEquals("past the gate the voice is silent", look.track, plain.pixels.at(d.tracksX + 12 * look.tick + 1, d.lanesTop + d.laneHeight - 2))
            // The swell: the volume's scale is in the caution colour, and the same contour is traced over every other voice.
            val taken = picture(song, swell)
            val e = taken.painter.timing
            assertTrue(e.owned)
            val first = song.cbm.instrument(swell)!!.volume.values[0]
            assertEquals(look.hazard[first], taken.pixels.at(e.tracksX + 2, e.scaleBottom - 1))
            for (lane in 1 until lanes) {
                val traced = taken.pixels.inside(e.tracksX, e.lanesTop + lane * e.lanePitch, e.tracksWidth, e.laneHeight)
                val dac = system.chip == CbmChip.TED && lane == CbmImage.TED_DAC_CHANNEL
                assertEquals("${system.chip} lane $lane", !dac, traced.any { it in look.hazard && it != look.track })
            }
            // Its heading and what it does are lettered in the caution colour; a plain tone's are not.
            assertTrue(taken.pixels.inside(e.left, e.statusY, e.right - e.left, 8).contains(look.warn))
            assertFalse(plain.pixels.inside(d.left, d.statusY, d.right - d.left, 8).contains(look.warn))
            assertTrue(taken.pixels.inside(e.left, e.headingY, e.right - e.left, 8).contains(look.warn))
            // Its control is lit in the app's caution colour, and so is its slot's bracket on the strip.
            val master = taken.painter.targets
            val id = CbmCartSoundPainter.CONTROL + CbmSoundMacros.controls(system.chip, song.cbm.instrument(swell)!!).indexOf(CbmSoundControl.MASTER)
            assertTrue(taken.pixels.inside(master.left(id), master.top(id), master.width(id), master.height(id)).contains(Cart.ERROR))
            assertFalse(plain.pixels.inside(master.left(id), master.top(id), master.width(id), master.height(id)).contains(Cart.ERROR))
            val strip = taken.pixels.inside(0, CartSound.STRIP_TOP, taken.px.w, CartSound.STRIP_HEIGHT)
            assertTrue(strip.contains(Cart.ERROR))
            // Advanced: the master volume's page tab, the lane's row and the page's heading say it too.
            val adv = picture(song, swell, advanced = true, page = Page.ARPEGGIO)
            val tabs = adv.painter.targets
            val tab = CbmCartSoundPainter.PAGE + 0
            assertTrue(adv.pixels.inside(tabs.left(tab), tabs.top(tab), tabs.width(tab), tabs.height(tab)).contains(look.caseWarn))
            val listen = CbmCartSoundPainter.ROW + Row.LISTEN.ordinal
            assertTrue(adv.pixels.inside(tabs.left(listen), tabs.top(listen), tabs.width(listen), tabs.height(listen)).contains(Cart.ERROR))
            val calm = picture(song, GATED, advanced = true, page = Page.ARPEGGIO)
            assertFalse(calm.pixels.inside(tabs.left(tab), tabs.top(tab), tabs.width(tab), tabs.height(tab)).contains(look.caseWarn))
            assertFalse(calm.pixels.inside(tabs.left(listen), tabs.top(listen), tabs.width(listen), tabs.height(listen)).contains(Cart.ERROR))
            val volume = picture(song, swell, advanced = true, page = Page.VOLUME)
            assertTrue(volume.pixels.inside(volume.painter.paperX, volume.painter.paperY, volume.painter.paperW, 12).contains(look.warn))
        }
    }

    @Test
    fun aSampleSoundTapesOffBothVoicesAndStandsOnTheVolumesScale() {
        val look = CbmCartScreen.TED
        val p = picture(TedSystem.demo(), T_SAMPLE)
        val d = p.painter.timing
        for (lane in 0..1) assertTrue(p.pixels.inside(d.tracksX, d.lanesTop + lane * d.lanePitch, d.tracksWidth, d.laneHeight).contains(look.tape))
        assertEquals(look.gate[8], p.pixels.at(d.tracksX + 5, d.lanesTop + 2 * d.lanePitch + 2))
        assertTrue(p.pixels.inside(d.tracksX, d.scaleTop, d.tracksWidth, d.scaleBottom - d.scaleTop + 1).any { it in look.hazard && it != look.track })
        assertTrue(p.pixels.inside(d.left, d.headingY, d.right - d.left, 8).contains(look.warn))
        // Without a recording the deck says so and tapes nothing off.
        val none = TedSystem.demo().let { it.copy(sound = it.cbm.copy(samples = emptyList())) }
        val q = picture(none, T_SAMPLE)
        val e = q.painter.timing
        assertFalse(q.pixels.inside(e.tracksX, e.lanesTop, e.tracksWidth, e.laneHeight).contains(look.tape))
        assertEquals("NO RECORDING YET", e.missingFirst)
    }

    @Test
    fun everyColourOnAScreenIsOneItsMachineCanMake() {
        for (system in listOf(VicSystem, TedSystem)) {
            val look = CbmCartScreen.of(system.chip)
            val song = system.demo()
            fun own(colour: Int) = if (system.chip == CbmChip.VIC) colour in CbmCartVic.ALL else CbmCartTed.has(colour)
            // The look's own colours, and its plots'.
            val named = listOf(look.border, look.paper, look.ink, look.quiet, look.faint, look.track, look.warn, look.tape, look.cursor, look.lit, look.off) +
                look.gate.toList() + look.hazard.toList() + look.calm.toList() +
                look.plots.flatMap { c -> listOf(c.back, c.rule, c.zero, c.bar, c.cap, c.muted, c.loop, c.loopFill, c.release, c.text, c.quiet, c.cursor, c.held, c.idle, c.flash) + (c.bands?.toList() ?: emptyList()) }
            for (colour in named) assertTrue("${system.chip}: ${Integer.toHexString(colour)}", own(colour))
            // And every pixel of the paper of every screen, as drawn.
            val slots = if (system.chip == CbmChip.VIC) listOf(GATED, V_SWELL, V_FADE, EMPTY) else listOf(GATED, T_NOISE, T_SWELL, T_SAMPLE, EMPTY)
            for (slot in slots) for (page in listOf<Page?>(null) + CbmInstrumentView.pages(song, ViewState(instrument = slot))) for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) {
                val p = picture(song, slot, advanced = page != null, page = page, palette = palette)
                val at = p.painter
                for (y in at.paperY until at.paperY + at.paperH) for (x in at.paperX until at.paperX + at.paperW) {
                    val colour = p.pixels.at(x, y)
                    if (!own(colour)) throw AssertionError("${system.chip} slot $slot ${page ?: "Sound"} ${palette.id}: ${Integer.toHexString(colour)} at $x,$y is not the machine's")
                }
                // The border round it is the machine's border colour.
                assertEquals(look.border, p.pixels.at(at.paperX - 1, at.paperY + at.paperH / 2))
                assertEquals(look.border, p.pixels.at(at.paperX + at.paperW, at.paperY + at.paperH / 2))
            }
        }
        // The TED's table: black, eight greys, and fourteen hues of eight luminances, each brighter than the last.
        val all = HashSet<Int>()
        for (hue in 0..15) for (lum in 0..7) all += CbmCartTed.c(hue, lum)
        assertEquals(121, all.size)
        fun luma(c: Int) = 299 * ((c shr 16) and 255) + 587 * ((c shr 8) and 255) + 114 * (c and 255)
        for (hue in 1..15) for (lum in 1..7) assertTrue("hue $hue lum $lum", luma(CbmCartTed.c(hue, lum)) > luma(CbmCartTed.c(hue, lum - 1)))
        assertEquals(16, CbmCartVic.ALL.toSet().size)
    }

    // ---- touch -------------------------------------------------------------------------------------------------

    @Test
    fun pageTabsSwitchFacesWithoutTouchingThePatch() {
        for (s in listOf(vic, ted)) {
            val r = rig(s)
            val before = s.song
            r.tap(CartSound.TAB + 1)
            assertTrue(r.panel.advanced)
            assertTrue(r.has(CbmCartSoundPainter.PLOT))
            r.tap(CartSound.TAB)
            assertFalse(r.panel.advanced)
            assertTrue(r.has(CbmCartSoundPainter.CONTROL))
            assertSame(before, s.song)
            assertFalse(s.canUndo)
        }
    }

    @Test
    fun slotsAndTheStepCapsSelectAndPublishLikeTheOriginalBank() {
        val r = rig(ted, slot = 1)
        r.state.instField = 4
        r.tap(CartSound.SLOT + 2)
        assertEquals(3, r.state.instrument)
        assertEquals(3, ted.selection.instrument)
        assertEquals("Sound keeps its focused control", 4, r.state.instField)
        r.tap(CartSound.NEXT)
        assertEquals(4, r.state.instrument)
        r.tap(CartSound.PREVIOUS); r.tap(CartSound.PREVIOUS); r.tap(CartSound.PREVIOUS); r.tap(CartSound.PREVIOUS)
        assertEquals(1, r.state.instrument)
        // A tap on the showing slot picks it for entry, as on the original bank.
        ted.select(ted.selection.copy(instrument = 9))
        r.tap(CartSound.SLOT)
        assertEquals(1, ted.selection.instrument)
        // As when the buttons step there, Listen moves to the lane the slot plays on most.
        r.tap(CartSound.SLOT + 7)
        assertEquals(8, r.state.instrument)
        assertEquals("a sample sound's lane", CbmImage.TED_DAC_CHANNEL, r.state.listenChannel)
        // Advanced: choosing a slot focuses the slot row; the caps step as Left and Right do from a setting.
        r.advanced(Page.ARPEGGIO, Row.LENGTH)
        r.tap(CartSound.SLOT + 2)
        assertEquals(3, r.state.instrument)
        assertEquals(0, r.state.instField)
        assertEquals(3, ted.selection.instrument)
        r.state.instField = r.field(Row.KIND); r.draw()
        r.tap(CartSound.NEXT)
        assertEquals(4, r.state.instrument)
        assertEquals("the cursor stays on its row", Row.KIND, CbmInstrumentView.row(ted.song, r.state))
        assertEquals(4, ted.selection.instrument)
        assertFalse(ted.canUndo)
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
        vic.onMenuRequest = { build -> build(menus) }
        val r = rig(vic)
        val before = vic.song
        r.tap(CartSound.NAME)
        assertEquals(1, r.state.instField)
        assertEquals("Sound name", menus.title)
        assertEquals(before.cbmInstrument(GATED)!!.name, menus.initial)
        menus.accept!!("Renamed")
        assertEquals("Renamed", vic.song.cbmInstrument(GATED)!!.name)
        assertEquals("Rename sound", vic.undoLabel)
        vic.undo()
        assertSame(before, vic.song)
        // A rename that arrives after the slot changed lands nowhere, as on the original.
        r.tap(CartSound.NAME)
        r.tap(CartSound.NEXT)
        menus.accept!!("Too late")
        assertSame(before, vic.song)
        // An empty slot's name makes its sound, as the original's does.
        val empty = rig(vic, slot = EMPTY)
        empty.tap(CartSound.NAME)
        assertEquals(defaultCbmInstrument(EMPTY).name, menus.initial)
        menus.accept!!("Made")
        assertEquals(defaultCbmInstrument(EMPTY).copy(name = "Made"), vic.song.cbmInstrument(EMPTY))
        vic.undo()
        assertSame(before, vic.song)

        menus.accept = null
        val a = rig(vic).advanced(Page.VOLUME, Row.LENGTH)
        a.tap(CartSound.NAME)
        assertEquals(a.field(Row.NAME), a.state.instField)
        assertNull("Advanced edits the name in place", menus.accept)
        a.state.instField = a.field(Row.LOOP); a.draw()
        a.tap(a.rowId(Row.NAME))
        assertEquals(a.field(Row.NAME), a.state.instField)
        assertSame(before, vic.song)
    }

    /** The sound and the Listen lane after the original Sound face sets [control] of [slot] to [k] on a fresh copy of the demo. */
    private fun original(system: CbmSystem, slot: Int, control: CbmSoundControl, k: Int): Pair<CbmInstrument?, Int> {
        val twin = EditorSession(system.demo())
        val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = slot, instField = 2)
        val pane = PaneView(twin, state, 2f, Counting(1024, 768), { 0L }, {})
        pane.controller.normalise()
        CbmSoundFace.set(pane.controller, control, k)
        return twin.song.cbmInstrument(slot) to state.listenChannel
    }

    @Test
    fun soundControlsMakeTheSameEditAsTheOriginalScreenAndUndoAsOneStep() {
        for (s in listOf(vic, ted)) for (slot in slotsOf(s).filter { it != CUSTOM }) {
            val system = s.song.system as CbmSystem
            val list = CbmSoundMacros.controls(system.chip, s.song.cbmInstrument(slot) ?: defaultCbmInstrument(slot))
            for (control in list) {
                val base = s.song
                val ins = base.cbmInstrument(slot) ?: defaultCbmInstrument(slot)
                if (!CbmSoundMacros.enabled(control, base.cbm, ins)) continue
                val max = CbmSoundMacros.maximum(control, base.cbm, ins)
                for (k in listOf(0, max / 2, max).distinct()) {
                    val r = rig(s, slot = slot)
                    val (x, y) = r.choice(control, k)
                    assertTrue(r.down(x, y))
                    r.painter.up(x, y)
                    val (expected, lane) = original(system, slot, control, k)
                    val where = "${system.chip} slot $slot $control = $k"
                    assertEquals(where, expected, s.song.cbmInstrument(slot))
                    assertEquals("$where focuses the control", list.indexOf(control) + 2, r.state.instField)
                    if (control == CbmSoundControl.LANE) {
                        assertEquals(where, lane, r.state.listenChannel)
                        assertSame("the Listen lane is not part of the sound", base, s.song)
                    } else if (s.song !== base) {
                        assertEquals(where, "Set ${control.label}", s.undoLabel)
                        s.undo()
                        assertSame("$where is one undo step", base, s.song)
                    }
                }
            }
        }
    }

    @Test
    fun draggingAcrossASoundControlIsOneUndoStepAndIsHeardWhileListenIsHeld() {
        val r = rig(vic, slot = GATED)
        val base = vic.song
        val original = base.cbmInstrument(GATED)!!
        r.pane.controller.press(Action.AUDITION)
        val heard = auditions.size
        val (x0, y) = r.choice(CbmSoundControl.MASTER, 1)
        assertTrue(r.down(x0, y))
        assertEquals(1, CbmSoundMacros.value(CbmSoundControl.MASTER, vic.song.cbm, r.sound()!!, 0))
        for (k in listOf(2, 3, 2)) {
            r.painter.move(r.choice(CbmSoundControl.MASTER, k).first, y)
            assertEquals(k, CbmSoundMacros.value(CbmSoundControl.MASTER, vic.song.cbm, r.sound()!!, 0))
            // Every choice is made on the sound as it was at touch-down.
            assertEquals(CbmSoundMacros.set(CbmSoundControl.MASTER, base.cbm, original, k), r.sound())
        }
        assertEquals("each change is heard", heard + 4, auditions.size)
        // Sliding back to where it started restores the sound exactly.
        r.painter.move(r.choice(CbmSoundControl.MASTER, 0).first, y)
        assertEquals(original, r.sound())
        r.painter.move(r.choice(CbmSoundControl.MASTER, 3).first, y)
        r.painter.up(0, 0)
        r.pane.controller.release(Action.AUDITION)
        vic.undo()
        assertSame("one drag is one undo step", base, vic.song)
        // A slider drags the same way: the recording's root note on the C16. It has more notes than its slider has
        // canvas columns, so the touch is read in the screen's own pixels, as the original's rail was: every note
        // can be reached.
        val t = rig(ted, slot = T_SAMPLE)
        val tedBase = ted.song
        val max = CbmImage.ROOT_MAX - CbmImage.ROOT_MIN
        val b = t.box(t.controlId(CbmSoundControl.ROOT))
        val left = b.left + 10
        val span = b.width() - 14 - 5
        fun physical(k: Int) = t.px.px(0) + (left + 2.5f + k * span / max) * t.px.k
        val sy = t.px.py(b.top.toInt() + 31) + 1f
        for (k in 0..max) {
            assertTrue(t.painter.down(physical(k), sy))
            assertEquals("note $k", CbmImage.ROOT_MIN + k, t.sound()!!.root)
            t.painter.up(physical(k), sy)
            if (ted.song !== tedBase) ted.undo()
            assertSame(tedBase, ted.song)
        }
        assertTrue(t.down(t.choice(CbmSoundControl.ROOT, 10).first, t.choice(CbmSoundControl.ROOT, 10).second))
        val sx = t.choice(CbmSoundControl.ROOT, 60).first
        t.painter.move(sx, t.choice(CbmSoundControl.ROOT, 60).second)
        assertTrue(kotlin.math.abs(CbmImage.ROOT_MIN + 60 - t.sound()!!.root) <= 1)
        val sy2 = t.choice(CbmSoundControl.ROOT, 60).second
        t.painter.move(t.px.w + 50, sy2)
        assertEquals(CbmImage.ROOT_MAX, t.sound()!!.root)
        t.painter.up(0, 0)
        ted.undo()
        assertSame(tedBase, ted.song)
    }

    @Test
    fun aControlTheSoundDoesNotOfferOnlyFocusesAndAnEmptySlotIsMadeByTheFirstTouch() {
        // The C16's noise plays on Voice 2 only: its lane cannot be chosen.
        val r = rig(ted, slot = T_NOISE)
        val before = ted.song
        assertFalse(CbmSoundMacros.enabled(CbmSoundControl.LANE, before.cbm, r.sound()!!))
        r.state.listenChannel = 0
        r.draw()
        val (x, y) = r.choice(CbmSoundControl.LANE, 0)
        assertTrue(r.down(x, y)); r.painter.up(x, y)
        assertEquals(r.controls().indexOf(CbmSoundControl.LANE) + 2, r.state.instField)
        assertEquals(0, r.state.listenChannel)
        assertSame(before, ted.song)
        // A gate program that mixes square and noise is left to Advanced.
        ted.setCbmInstrument(CUSTOM, CbmInstrument(name = "Mixed", waves = env(1, 2, 0)), "Fixture")
        val mixed = rig(ted, slot = CUSTOM)
        val held = ted.song
        assertFalse(CbmSoundMacros.enabled(CbmSoundControl.GATE, held.cbm, mixed.sound()!!))
        mixed.tap(mixed.controlId(CbmSoundControl.GATE))
        assertSame(held, ted.song)
        ted.undo()
        // An empty slot: the first choice makes the sound from the default, in one step.
        val e = rig(vic, slot = EMPTY)
        val empty = vic.song
        assertNull(e.sound())
        val (gx, gy) = e.choice(CbmSoundControl.GATE, 2)
        assertTrue(e.down(gx, gy)); e.painter.up(gx, gy)
        assertEquals(CbmSoundMacros.set(CbmSoundControl.GATE, empty.cbm, defaultCbmInstrument(EMPTY), 2), e.sound())
        vic.undo()
        assertSame(empty, vic.song)
        // Choosing what the empty slot's default already is makes the default sound, as the original's rail does
        // (editCbmInstrument always fills an empty slot), still in one step.
        e.draw()
        val (hx, hy) = e.choice(CbmSoundControl.GATE, 0)
        assertTrue(e.down(hx, hy)); e.painter.up(hx, hy)
        assertEquals(defaultCbmInstrument(EMPTY), e.sound())
        assertEquals("Set ${CbmSoundControl.GATE.label}", vic.undoLabel)
        vic.undo()
        assertSame(empty, vic.song)
    }

    @Test
    fun aTouchOnTheSoundFaceUsesUpAHeldEditAndADragEndsWhenItsSoundGoesAway() {
        val r = rig(vic, slot = GATED)
        val before = vic.song
        r.pane.controller.press(Action.EDIT)
        r.tap(CartSound.SLOT + 4)
        assertTrue("Edit is blocked until it is released", r.panel.editBlocked)
        r.pane.controller.press(Action.RIGHT); r.pane.controller.release(Action.RIGHT)
        assertSame("the held Edit shapes nothing", before, vic.song)
        r.pane.controller.release(Action.EDIT)
        assertFalse(r.panel.editBlocked)
        // A drag whose slot changes under the finger ends, and later moves do nothing.
        r.state.instrument = GATED; r.draw()
        val (x, y) = r.choice(CbmSoundControl.GATE, 1)
        assertTrue(r.down(x, y))
        val shaped = vic.song
        CbmSoundFace.moveSlot(r.pane.controller, 1)
        r.painter.move(r.choice(CbmSoundControl.GATE, 3).first, y)
        assertSame(shaped, vic.song)
        r.painter.up(0, 0)
        // So does one whose sound was replaced by something else.
        r.state.instrument = GATED; r.draw()
        assertTrue(r.down(x, y))
        vic.setCbmInstrument(GATED, CbmInstrument(name = "Other"), "Elsewhere")
        val replaced = vic.song
        r.painter.move(r.choice(CbmSoundControl.GATE, 3).first, y)
        assertSame(replaced, vic.song)
        r.painter.up(0, 0)
        // Switching to Advanced under the finger ends it too.
        r.draw()
        assertTrue(r.down(x, y))
        val third = vic.song
        CbmSoundFace.selectMode(r.pane.controller, true)
        r.painter.move(r.choice(CbmSoundControl.GATE, 3).first, y)
        assertSame(third, vic.song)
        r.painter.up(0, 0)
    }

    @Test
    fun theDecksLanesChooseTheListenLaneAndItsOtherPartsFindTheirControls() {
        val r = rig(vic, slot = GATED)
        val before = vic.song
        for (lane in listOf(3, 1, 2, 0)) {
            r.tap(CbmCartSoundPainter.LANE + lane)
            assertEquals(lane, r.state.listenChannel)
            assertEquals(r.controls().indexOf(CbmSoundControl.LANE) + 2, r.state.instField)
        }
        assertSame(before, vic.song)
        assertFalse(vic.canUndo)
        // The volume's part of the deck is the All voices control's; the title's the Gate's.
        val d = r.painter.timing
        r.tap(d.left + 20, d.scaleTop + 3)
        assertEquals(r.controls().indexOf(CbmSoundControl.MASTER) + 2, r.state.instField)
        r.tap(d.left + 20, d.noteY + 2)
        assertEquals(r.controls().indexOf(CbmSoundControl.GATE) + 2, r.state.instField)
        // The C16: a voice's lane picks the voice; the DAC lane is not a tone's to listen on.
        val t = rig(ted, slot = GATED)
        t.tap(CbmCartSoundPainter.LANE + 1)
        assertEquals(1, t.state.listenChannel)
        t.tap(CbmCartSoundPainter.LANE + 2)
        assertEquals(1, t.state.listenChannel)
        // A sample sound has no lane to choose: the touch finds its recording.
        val s = rig(ted, slot = T_SAMPLE)
        val lane = s.state.listenChannel
        s.tap(CbmCartSoundPainter.LANE + 0)
        assertEquals(lane, s.state.listenChannel)
        assertEquals(s.controls().indexOf(CbmSoundControl.SAMPLE) + 2, s.state.instField)
    }

    @Test
    fun advancedRowsFocusOnATouchAndTheirControlsMakeTheControllersEdits() {
        for (s in listOf(vic, ted)) {
            custom(s)
            // Every row of every page takes the cursor when its label is touched.
            for (page in pagesOf(s, CUSTOM).filterNotNull()) {
                val r = rig(s, slot = CUSTOM).advanced(page)
                val base = s.song
                for (row in CbmInstrumentView.rows(s.song, r.state).filter { it != Row.SLOT }) {
                    val b = r.box(r.rowId(row))
                    r.tap(b.left.toInt() + 14, b.top.toInt() + 4)
                    assertEquals("${r.chip} $page $row", r.field(row), r.state.instField)
                }
                assertSame("touching labels edits nothing", base, s.song)
            }
            // Listen on: a chip picks the lane, and nothing else changes.
            val r = rig(s, slot = GATED).advanced(Page.ARPEGGIO, Row.LISTEN)
            val base = s.song
            r.tap(r.controlX(Row.LISTEN, 1), r.controlY(Row.LISTEN))
            assertEquals(1, r.state.listenChannel)
            assertSame(base, s.song)
            // Length, loop and release: the sliders make the envelope edits the buttons make.
            val a = rig(s, slot = CUSTOM).advanced(Page.VOLUME, Row.LENGTH)
            val range = CbmInstrumentView.range(s.song, CbmEnvelopeKind.VOLUME)
            val start = s.song.cbmInstrument(CUSTOM)!!
            a.tap(a.controlX(Row.LENGTH, 20), a.controlY(Row.LENGTH))
            assertEquals(CbmEnvelopes.withLength(CbmEnvelopeKind.VOLUME, start.volume, 20, range, s.song.cbm.chip.maxVolume), a.sound()!!.volume)
            assertEquals("Set master volume length", s.undoLabel)
            s.undo()
            a.state.instField = a.field(Row.LOOP); a.draw()
            a.tap(a.controlX(Row.LOOP, 2), a.controlY(Row.LOOP))
            assertEquals(2, a.sound()!!.volume.loop)
            s.undo()
            a.tap(a.controlX(Row.LOOP, -1), a.controlY(Row.LOOP))
            assertEquals(-1, a.sound()!!.volume.loop)
            s.undo()
            a.state.instField = a.field(Row.RELEASE); a.draw()
            a.tap(a.controlX(Row.RELEASE, 11), a.controlY(Row.RELEASE))
            assertEquals(11, a.sound()!!.volume.release)
            s.undo()
            // The slider's left end is "none".
            a.tap(a.controlX(Row.RELEASE, start.volume.loop), a.controlY(Row.RELEASE))
            assertEquals(-1, a.sound()!!.volume.release)
            s.undo()
            assertEquals(start, a.sound())
            // The pitch page's mode.
            val m = rig(s, slot = CUSTOM).advanced(Page.PITCH, Row.MODE)
            m.tap(m.controlX(Row.MODE, 1), m.controlY(Row.MODE))
            assertTrue(m.sound()!!.pitchRelative)
            assertEquals("Set pitch mode", s.undoLabel)
            m.tap(m.controlX(Row.MODE, 0), m.controlY(Row.MODE))
            assertFalse(m.sound()!!.pitchRelative)
            s.undo(); s.undo()
        }
    }

    @Test
    fun theKindAndWaveChipsToggleAsTheControllerDoes() {
        val r = rig(ted, slot = GATED).advanced(Page.ARPEGGIO, Row.KIND)
        val base = ted.song
        r.tap(r.controlX(Row.KIND, 1), r.controlY(Row.KIND))
        assertEquals(CbmKind.SAMPLE, r.sound()!!.kind)
        assertEquals("the cursor stays on Kind", Row.KIND, CbmInstrumentView.row(ted.song, r.state))
        assertEquals(base.cbmInstrument(GATED)!!.copy(kind = CbmKind.SAMPLE), r.sound())
        // Touching the kind it already is changes nothing.
        val sample = ted.song
        r.tap(r.controlX(Row.KIND, 1), r.controlY(Row.KIND))
        assertSame(sample, ted.song)
        r.tap(r.controlX(Row.KIND, 0), r.controlY(Row.KIND))
        assertEquals(base.cbmInstrument(GATED), r.sound())
        ted.undo(); ted.undo()
        assertSame(base, ted.song)
        // Wave: square or noise, where no wave envelope picks it per tick.
        val w = rig(ted, slot = 4).advanced(Page.ARPEGGIO, Row.WAVE)
        w.tap(w.controlX(Row.WAVE, 1), w.controlY(Row.WAVE))
        assertEquals(CbmImage.WAVE_NOISE, w.sound()!!.wave)
        assertEquals("Set wave", ted.undoLabel)
        w.tap(w.controlX(Row.WAVE, 0), w.controlY(Row.WAVE))
        assertEquals(CbmImage.WAVE_SQUARE, w.sound()!!.wave)
        ted.undo(); ted.undo()
        // A sound whose wave envelope has steps shows no chips there: the row says the envelope picks.
        val p = rig(ted, slot = T_NOISE).advanced(Page.ARPEGGIO, Row.WAVE)
        assertFalse(p.painter.settings.hasControl(Row.WAVE.ordinal))
        // The VIC-20 has neither row.
        val v = rig(vic, slot = GATED).advanced(Page.ARPEGGIO)
        assertFalse(v.has(v.rowId(Row.KIND)))
        assertFalse(v.has(v.rowId(Row.WAVE)))
    }

    @Test
    fun theSamplePagesRowsAndListMakeTheControllersEdits() {
        val menus = Menus()
        ted.onMenuRequest = { build -> build(menus) }
        val r = rig(ted, slot = T_SAMPLE).advanced(Page.SAMPLE, Row.SAMPLE)
        val base = ted.song
        val start = r.sound()!!
        // Sample: the slider steps through the song's samples, and the list follows.
        r.tap(r.controlX(Row.SAMPLE, 3), r.controlY(Row.SAMPLE))
        assertEquals(3, r.sound()!!.sample)
        assertEquals(3, r.state.dpcmSample)
        assertEquals("Set sample", ted.undoLabel)
        ted.undo()
        // Root note and loop.
        r.state.instField = r.field(Row.ROOT); r.draw()
        r.tap(r.controlX(Row.ROOT, 60), r.controlY(Row.ROOT))
        assertEquals(60, r.sound()!!.root)
        ted.undo()
        r.state.instField = r.field(Row.SAMPLE_LOOP); r.draw()
        r.tap(r.controlX(Row.SAMPLE_LOOP, 1), r.controlY(Row.SAMPLE_LOOP))
        assertTrue(r.sound()!!.loop)
        r.state.instField = r.field(Row.LOOP_START); r.draw()
        val frames = ted.song.cbm.samples[start.sample].data.size
        r.tap(r.box(r.rowId(Row.LOOP_START)).right.toInt() - 8, r.controlY(Row.LOOP_START))
        assertTrue(r.sound()!!.loopStart in frames * 8 / 10 until frames)
        ted.undo(); ted.undo()
        assertSame(base, ted.song)
        // The list: a touch moves its cursor there, and edits nothing.
        r.tap(CbmCartSoundPainter.SAMPLE + 2)
        assertEquals(2, r.state.dpcmSample)
        assertEquals(r.field(Row.SAMPLES), r.state.instField)
        assertSame(base, ted.song)
        // The sample's name is edited in place; Add opens the menu the controller opens.
        r.tap(r.rowId(Row.SAMPLE_NAME))
        assertEquals(r.field(Row.SAMPLE_NAME), r.state.instField)
        r.tap(r.rowId(Row.ADD))
        assertEquals(r.field(Row.ADD), r.state.instField)
        assertTrue(menus.title.startsWith("Add samples to sound ${EditorSession.hex2(T_SAMPLE)}"))
        assertEquals(2, menus.entries.size)
        assertSame(base, ted.song)
    }

    @Test
    fun aSliderDragIsOneUndoStepHeardWhileListenIsHeldAndEndsWithItsPage() {
        custom(vic)
        val r = rig(vic, slot = CUSTOM).advanced(Page.VOLUME, Row.LENGTH)
        val base = vic.song
        r.pane.controller.press(Action.AUDITION)
        val heard = auditions.size
        val y = r.controlY(Row.LENGTH)
        // The slider runs 0..255 steps over a few dozen columns: a touch picks the length under it (Left and Right
        // reach every one).
        val short = r.reachable(Row.LENGTH, 6)
        val long = r.reachable(Row.LENGTH, 30)
        assertTrue(r.down(r.controlX(Row.LENGTH, short), y))
        assertEquals(short, r.sound()!!.volume.values.size)
        r.painter.move(r.controlX(Row.LENGTH, long), y)
        assertEquals(long, r.sound()!!.volume.values.size)
        assertEquals(heard + 2, auditions.size)
        // The page changes under the finger: the drag is over.
        CbmInstrumentView.showPage(r.pane.controller, 1)
        val now = vic.song
        r.painter.move(r.box(r.rowId(Row.LENGTH)).left.toInt() + 2, y)
        assertSame(now, vic.song)
        r.painter.up(0, 0)
        r.pane.controller.release(Action.AUDITION)
        vic.undo()
        assertSame(base, vic.song)
    }

    @Test
    fun aRowOfAnEmptySlotOnlyFocuses() {
        for (s in listOf(vic, ted)) {
            val r = rig(s, slot = EMPTY).advanced(Page.VOLUME, Row.LENGTH)
            val base = s.song
            for (row in listOf(Row.PRESET, Row.LENGTH, Row.LOOP, Row.RELEASE)) {
                val b = r.box(r.rowId(row))
                r.tap(b.right.toInt() - 20, b.top.toInt() + 4)
                assertEquals(r.field(row), r.state.instField)
            }
            assertSame(base, s.song)
            // Listen on still picks its lane.
            r.state.instField = r.field(Row.LISTEN); r.draw()
            r.tap(r.controlX(Row.LISTEN, 1), r.controlY(Row.LISTEN))
            assertEquals(1, r.state.listenChannel)
            assertSame(base, s.song)
        }
    }

    @Test
    fun thePageTabsShowTheirPagesKeepingTheCursorOnTheSameKindOfRow() {
        custom(ted)
        val r = rig(ted, slot = CUSTOM).advanced(Page.VOLUME, Row.LOOP)
        val base = ted.song
        for (page in listOf(Page.PITCH, Page.WAVE, Page.ARPEGGIO, Page.VOLUME)) {
            r.tap(r.pageId(page))
            assertEquals(page, CbmInstrumentView.page(ted.song, r.state))
            assertEquals(Row.LOOP, CbmInstrumentView.row(ted.song, r.state))
            assertEquals(0, r.state.envStep)
        }
        assertSame(base, ted.song)
        // A sample sound's pages are its own, and the Sample page's list starts on the sound's sample.
        val s = rig(ted, slot = T_SAMPLE).advanced(Page.ARPEGGIO, Row.PAGE)
        s.state.dpcmSample = 3
        s.tap(s.pageId(Page.SAMPLE))
        assertEquals(Page.SAMPLE, CbmInstrumentView.page(ted.song, s.state))
        assertEquals(ted.song.cbmInstrument(T_SAMPLE)!!.sample, s.state.dpcmSample)
        assertFalse(s.has(CbmCartSoundPainter.PLOT))
    }

    @Test
    fun theStepsAreDrawnWithAFingerAsOneUndoStepLikeTheOriginalPlot() {
        for (s in listOf(vic, ted)) {
            custom(s)
            val r = rig(s, slot = CUSTOM).advanced(Page.VOLUME, Row.LENGTH)
            val base = s.song
            val plot = r.painter.steps
            val top = s.song.cbm.chip.maxVolume
            val x3 = plot.columnOf(3) + 1
            assertTrue(r.down(x3, plot.rowOf(top)))
            assertEquals(r.field(Row.STEPS), r.state.instField)
            assertEquals(3, r.state.envStep)
            assertEquals(top, r.sound()!!.volume.values[3])
            r.painter.move(plot.columnOf(4) + 1, plot.rowOf(2))
            r.painter.move(plot.columnOf(5) + 1, plot.rowOf(0))
            assertEquals(listOf(top, 2, 0), r.sound()!!.volume.values.subList(3, 6))
            assertEquals(5, r.state.envStep)
            // Past the end a stroke adds one step at a time.
            val size = r.sound()!!.volume.values.size
            r.painter.move(plot.columnOf(size) + 1, plot.rowOf(1))
            assertEquals(size + 1, r.sound()!!.volume.values.size)
            assertEquals(1, r.sound()!!.volume.values.last())
            r.painter.up(0, 0)
            assertEquals("Draw master volume", s.undoLabel)
            s.undo()
            assertSame("one stroke is one undo step", base, s.song)
            // A signed scale: the arpeggio around zero.
            r.state.instField = r.field(Row.LENGTH)
            CbmInstrumentView.showPage(r.pane.controller, 1)
            r.draw()
            assertTrue(r.down(plot.columnOf(1) + 1, plot.rowOf(-5)))
            r.painter.up(0, 0)
            assertEquals(-5, r.sound()!!.arpeggio.values[1])
            s.undo()
            // An empty slot: the first stroke makes the sound.
            val e = rig(s, slot = EMPTY).advanced(Page.VOLUME, Row.LENGTH)
            val before = s.song
            assertTrue(e.down(e.painter.steps.columnOf(0) + 1, e.painter.steps.rowOf(3)))
            e.painter.up(0, 0)
            assertEquals(listOf(3), e.sound()!!.volume.values)
            s.undo()
            assertSame(before, s.song)
        }
    }

    @Test
    fun listenButtonHoldsTheAuditionForAsLongAsItIsTouched() {
        val r = rig(vic, slot = GATED)
        val heard = auditions.size
        assertTrue(r.down(r.cx(CartSound.LISTEN), r.cy(CartSound.LISTEN)))
        assertTrue(r.pane.controller.auditionHeld)
        assertEquals(heard + 1, auditions.size)
        assertEquals(GATED, auditions.last())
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
        // The C16's lanes: a sample sound is heard on the DAC lane, noise on Voice 2.
        val t = rig(ted, slot = T_SAMPLE)
        t.tap(CartSound.LISTEN)
        assertEquals(CbmImage.TED_DAC_CHANNEL, lanes.last())
        t.state.instrument = T_NOISE; t.draw()
        t.tap(CartSound.LISTEN)
        assertEquals(CbmImage.TED_NOISE_CHANNEL, lanes.last())
    }

    // ---- motion ------------------------------------------------------------------------------------------------

    @Test
    fun basicNeverAsksForAFrameAndFullSettles() {
        for (s in listOf(vic, ted)) {
            custom(s)
            val basic = rig(s)
            basic.frames = 0
            basic.state.instrument = 5; basic.state.instField = 3; basic.draw()
            s.editCbmInstrument(5, "t") { it.copy(waves = env(1, 0)) }; basic.draw()
            basic.pane.controller.press(Action.AUDITION); basic.draw(); basic.now += 100; basic.draw()
            basic.pane.controller.release(Action.AUDITION)
            basic.state.instrument = 8; basic.draw()
            basic.pane.controller.press(Action.AUDITION); basic.draw(); basic.now += 100; basic.draw()
            basic.pane.controller.release(Action.AUDITION)
            basic.state.instrument = CUSTOM
            basic.advanced(Page.VOLUME, Row.STEPS)
            s.editCbmEnvelope(CUSTOM, CbmEnvelopeKind.VOLUME, "t") { CbmEnvelopes.withValue(CbmEnvelopeKind.VOLUME, it, 0, 3, 0..8) }; basic.draw()
            assertEquals("Basic draws only when something changes", 0, basic.frames)
            s.undo(); s.undo()

            val full = rig(s, palette = Palette.CARTRIDGE)
            full.now = 10_000; full.draw()
            full.frames = 0
            full.draw()
            assertEquals("a settled Full screen is still", 0, full.frames)
            full.state.instrument = 4; full.draw() // slot bump, new description
            assertTrue(full.frames > 0)
            full.now += 1_000; full.frames = 0; full.draw()
            assertEquals("every effect is over within a second", 0, full.frames)
            s.editCbmInstrument(4, "t") { it.copy(waves = env(1, 1, 0)) }; full.draw() // value flash, the deck's blocks
            assertTrue(full.frames > 0)
            full.now += 1_000; full.frames = 0; full.draw()
            assertEquals(0, full.frames)
            // The deck follows a held note across its ticks, then rests: nothing on it moves after that.
            s.setCbmInstrument(4, CbmInstrument(name = "Held"), "t")
            full.now += 1_000; full.draw()
            full.pane.controller.press(Action.AUDITION); full.draw()
            full.now += 100; full.frames = 0; full.draw()
            assertTrue("the deck follows the note", full.frames > 0)
            full.now += 5_000; full.frames = 0; full.draw()
            assertEquals("a note that has crossed the deck leaves it still", 0, full.frames)
            full.pane.controller.release(Action.AUDITION)
            // A gate that has closed is over sooner.
            s.setCbmInstrument(4, CbmInstrument(name = "Tap", waves = env(1, 1, 0)), "t")
            full.now += 1_000; full.draw()
            full.pane.controller.press(Action.AUDITION); full.draw()
            full.now += 20; full.frames = 0; full.draw()
            assertTrue(full.frames > 0)
            full.now += 200; full.frames = 0; full.draw()
            assertEquals("a tap that has ended leaves the deck still", 0, full.frames)
            full.pane.controller.release(Action.AUDITION)
            s.undo(); s.undo(); s.undo()
            // The same on Advanced: a changed step flashes and settles.
            full.state.instrument = CUSTOM
            full.advanced(Page.VOLUME, Row.STEPS)
            full.now += 1_000; full.frames = 0; full.draw()
            assertEquals(0, full.frames)
            s.editCbmEnvelope(CUSTOM, CbmEnvelopeKind.VOLUME, "t") { CbmEnvelopes.withValue(CbmEnvelopeKind.VOLUME, it, 1, 2, 0..8) }; full.draw()
            assertTrue(full.frames > 0)
            full.now += 1_000; full.frames = 0; full.draw()
            assertEquals(0, full.frames)
            s.undo()
        }
        // A one-shot recording is over when its frames are; a looped one goes on.
        val full = rig(ted, palette = Palette.CARTRIDGE, slot = T_SAMPLE)
        full.now = 10_000; full.draw()
        full.pane.controller.press(Action.AUDITION); full.draw()
        full.now += 50; full.frames = 0; full.draw()
        assertTrue("the recording is being played", full.frames > 0)
        full.now += 5_000; full.frames = 0; full.draw()
        assertEquals("a recording that has played out leaves the deck still", 0, full.frames)
        full.pane.controller.release(Action.AUDITION)
        ted.editCbmInstrument(T_SAMPLE, "t") { it.copy(loop = true) }
        full.now += 1_000; full.draw()
        full.pane.controller.press(Action.AUDITION); full.draw()
        full.now += 5_000; full.frames = 0; full.draw()
        assertTrue("a loop keeps playing", full.frames > 0)
        full.pane.controller.release(Action.AUDITION)
        ted.undo()
    }

    private fun paneState(slot: Int, page: Page?, song: Song): ViewState {
        val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = slot, instField = 3)
        if (page != null) {
            state.soundPanel("cbm").advanced = true
            state.envelope = maxOf(0, CbmInstrumentView.pages(song, state).indexOf(page))
            state.instField = 4
        }
        return state
    }

    @Test
    fun fullAtRestDrawsThePixelsOfBasic() {
        for (system in listOf(VicSystem, TedSystem)) for (slot in if (system == VicSystem) listOf(GATED, V_SWELL, V_FADE, EMPTY) else listOf(GATED, T_NOISE, T_SWELL, T_SAMPLE, EMPTY)) {
            for (page in listOf<Page?>(null) + CbmInstrumentView.pages(system.demo(), ViewState(instrument = slot))) {
                fun draw(palette: Palette): RasterSurface {
                    val surface = RasterSurface(1024, 768)
                    var now = 0L
                    val s = EditorSession(system.demo())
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
                    if (full.image.getRGB(x, y) != basic.image.getRGB(x, y)) throw AssertionError("${system.chip} ${page ?: "Sound"} slot $slot differs at $x,$y")
                }
            }
        }
    }

    @Test
    fun aSettledFrameAllocatesNothingToSpeakOf() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        for (s in listOf(vic, ted)) {
            custom(s)
            // On the Sound face with the cursor on a control and on the strip, whose caps then say Left and Right.
            for ((w, h, zoom) in listOf(displays[0], displays[4])) for (slot in slotsOf(s)) for (page in pagesOf(s, slot))
                for (field in if (page == null) listOf(3, CbmSoundFace.STRIP_FIELD) else listOf(3)) {
                val r = Rig(s, w, h, zoom, Palette.CARTRIDGE, slot)
                if (page == null) { r.state.instField = field; r.draw() } else r.advanced(page, if (page.envelope == null) Row.SAMPLES else Row.STEPS)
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
                val where = "${r.chip} ${r.px.w}x${r.px.h} slot $slot ${page ?: "Sound field $field"}"
                println("cbm-cart-alloc $where: $perFrame bytes a frame, ${r.surface.rects / 901} rectangles")
                assertTrue("$where allocates $perFrame bytes a frame", perFrame <= AllocationBudget.bytes)
            }
            // Nor does a frame drawn while the sound is heard: the tick on the deck, the step on the plot, the place
            // in a recording.
            for (slot in slotsOf(s).filter { it != EMPTY }) for (advanced in listOf(false, true)) {
                val r = Rig(s, 1024, 768, PaneZoom.NORMAL, Palette.CARTRIDGE, slot)
                if (advanced) r.advanced(null, Row.PRESET) else { r.state.instField = 3; r.draw() }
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
                println("cbm-cart-alloc ${r.chip} slot $slot ${if (advanced) "Advanced" else "Sound"} while heard: $perFrame bytes a frame")
                assertTrue("${r.chip} slot $slot heard allocates $perFrame bytes a frame", perFrame <= AllocationBudget.bytes)
            }
        }
    }

    @Test
    fun theControllersOwnFrameWorkAllocatesNothingEither() {
        // The view's normalise() runs before every frame: its row lists and the empty slot's envelope are made once, not each time.
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        for (s in listOf(vic, ted)) for (slot in slotsOf(s)) for (page in pagesOf(s, slot)) {
            val r = rig(s, slot = slot)
            if (page != null) r.advanced(page, Row.PRESET)
            repeat(300) { CbmInstrumentView.normalise(r.pane.controller) }
            // The least of three counts: what a call really allocates is there every time, what the compiler's own
            // housekeeping adds to one count is not.
            var perCall = Long.MAX_VALUE
            repeat(3) {
                val before = bean.getThreadAllocatedBytes(thread)
                repeat(200) { CbmInstrumentView.normalise(r.pane.controller) }
                perCall = minOf(perCall, (bean.getThreadAllocatedBytes(thread) - before) / 200)
            }
            assertTrue("${r.chip} slot $slot $page: normalise allocates $perCall bytes", perCall <= AllocationBudget.bytes)
        }
    }

    @Test
    fun theRowListsAreWhatTheOriginalViewListed() {
        // The lists are made once now; they hold what the view built on every call before.
        for (s in listOf(vic, ted)) for (slot in slotsOf(s)) for (page in pagesOf(s, slot).filterNotNull()) {
            val state = paneState(slot, page, s.song)
            val chip = s.song.cbm.chip
            val tone = (s.song.cbmInstrument(slot)?.kind ?: CbmKind.TONE) == CbmKind.TONE
            val head = when {
                chip == CbmChip.VIC -> listOf(Row.SLOT, Row.NAME, Row.LISTEN, Row.PRESET)
                tone -> listOf(Row.SLOT, Row.NAME, Row.LISTEN, Row.KIND, Row.PRESET, Row.WAVE)
                else -> listOf(Row.SLOT, Row.NAME, Row.LISTEN, Row.KIND, Row.PRESET)
            }
            val expected = head + Row.PAGE + when (page.envelope) {
                null -> CbmInstrumentView.SAMPLE_ROWS
                CbmEnvelopeKind.PITCH -> listOf(Row.LENGTH, Row.LOOP, Row.RELEASE, Row.MODE, Row.STEPS)
                else -> listOf(Row.LENGTH, Row.LOOP, Row.RELEASE, Row.STEPS)
            }
            assertEquals("$chip slot $slot $page", expected, CbmInstrumentView.rows(s.song, state))
            assertSame(CbmInstrumentView.rows(s.song, state), CbmInstrumentView.rows(s.song, state))
            assertEquals(head, CbmInstrumentView.head(s.song, state))
            assertSame(CbmInstrumentView.head(s.song, state), CbmInstrumentView.head(s.song, state))
        }
        // An empty slot's envelopes are the ones its new sound would have.
        val state = paneState(EMPTY, Page.VOLUME, vic.song)
        assertEquals(defaultCbmInstrument(EMPTY).volume, CbmInstrumentView.envelope(vic.song, state))
        assertNotNull(CbmInstrumentView.envelope(vic.song, state))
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
    fun aWholePaneIsDrawnInTheCartridgeLookWithNoPlatformTextOnTheScreenOfTheSongsMachine() {
        // What ColourThemeTest asks of every ported view: the pane's ground first, its lettering as filled rectangles.
        for (system in listOf(VicSystem, TedSystem)) for (song in listOf(system.blank(), system.demo())) for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) for (advanced in listOf(false, true)) {
            val surface = Fills()
            val state = ViewState(kind = ViewKind.INSTRUMENT)
            state.soundPanel("cbm").advanced = advanced
            val pane = PaneView(EditorSession(song), state, 1f, surface, { 0L }, {})
            pane.palette = palette
            pane.draw(1024, 768)
            assertEquals(palette.BG, surface.colours.first())
            assertTrue(surface.colours.contains(palette.TEXT))
            assertEquals("${palette.id}: no platform text", 0, surface.texts)
            // The screen is the song's machine: its border, its paper, its case.
            val look = CbmCartScreen.of(system.chip)
            assertTrue(surface.colours.contains(look.border))
            assertTrue(surface.colours.contains(look.paper))
            assertTrue(surface.colours.contains(look.case))
            val other = CbmCartScreen.of(if (system.chip == CbmChip.VIC) CbmChip.TED else CbmChip.VIC)
            assertFalse(surface.colours.contains(other.border))
            assertFalse(surface.colours.contains(other.case))
        }
        // The other colour themes still get the original painter.
        val surface = Fills()
        val pane = PaneView(EditorSession(VicSystem.blank()), ViewState(kind = ViewKind.INSTRUMENT), 1f, surface, { 0L }, {})
        pane.palette = Palette.SLATE
        pane.draw(1024, 768)
        assertTrue(surface.texts > 0)
    }

    @Test
    fun onePaneFollowsItsSongFromOneMachineToTheOther() {
        // The pane keeps its painter when another song is loaded: the screen must become that song's machine.
        val s = EditorSession(VicSystem.demo())
        val r = Rig(s, slot = V_SWELL)
        r.draw()
        assertSame(CbmCartScreen.VIC, r.painter.shownLook)
        assertEquals(3, r.painter.controlCount)
        assertEquals(32, r.painter.timing.ticks)
        s.apply("Load") { TedSystem.demo() }
        r.draw()
        assertSame(CbmCartScreen.TED, r.painter.shownLook)
        assertEquals(4, r.painter.controlCount)
        assertTrue(r.painter.timing.ticks > 56)
        assertEquals(1, r.px.wide)
        for (line in r.painter.timing.heading) assertFalse(line.contains("ALL 4"))
        r.state.instrument = T_SAMPLE; r.draw()
        assertEquals(5, r.painter.controlCount)
        assertTrue(r.painter.timing.recording)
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
        for (system in listOf(VicSystem, TedSystem)) for (slot in if (system == VicSystem) listOf(GATED, V_SWELL) else listOf(T_NOISE, T_SWELL, T_SAMPLE)) {
            for (page in listOf<Page?>(null) + CbmInstrumentView.pages(system.demo(), ViewState(instrument = slot))) for ((width, height) in listOf(1024 to 768, 1280 to 800)) {
                fun draw(surface: Surface) {
                    var now = 0L
                    val s = EditorSession(system.demo())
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
                    if (direct.image.getRGB(x, y) != blit.inner.image.getRGB(x, y)) throw AssertionError("${system.chip} slot $slot ${page ?: "Sound"} ${width}x$height differs at $x,$y")
                }
            }
        }
    }

    @Test
    fun theVic20sWideLettersNeverReachAnotherScreen() {
        // One pane draws the VIC-20's screens (whose display sets Px.wide), then another view: its pixels are exactly
        // those of a pane that never showed the VIC-20 at all, in both tiers and at the smallest and a large canvas.
        for (kind in listOf(ViewKind.PATTERN, ViewKind.SONG, ViewKind.KEYBOARD, ViewKind.HELP)) for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) {
            for ((width, height) in listOf(1024 to 768, 1240 to 1080)) {
                fun draw(afterVic: Boolean): RasterSurface {
                    val surface = RasterSurface(width, height)
                    val s = EditorSession(VicSystem.demo())
                    val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = V_SWELL)
                    val pane = PaneView(s, state, 1f, surface, { 60_000L }, {})
                    pane.palette = palette
                    if (afterVic) {
                        pane.draw(width, height)
                        state.soundPanel("cbm").advanced = true
                        pane.draw(width, height)
                    }
                    state.kind = kind
                    surface.clear()
                    pane.draw(width, height)
                    assertEquals(1, pane.px.wide)
                    return surface
                }
                val after = draw(true)
                val fresh = draw(false)
                for (y in 0 until height) for (x in 0 until width) {
                    if (after.image.getRGB(x, y) != fresh.image.getRGB(x, y)) throw AssertionError("$kind ${palette.id} ${width}x$height differs at $x,$y after the VIC-20's screen")
                }
            }
        }
    }

    @Test
    fun wideLettersAreTheSameTypefaceTwoPixelsToOne() {
        // Px.wide stretches the app's own letters across and nothing else: the same runs, twice as wide, as tall as ever.
        val surface = Pixels()
        val px = Px(surface)
        px.begin(1024, 768, PaneZoom.NORMAL, full = false, nowMs = 0L)
        surface.scale = px.k; surface.ox = px.px(0); surface.oy = px.py(0)
        px.text("VIC", 10, 10, Cart.BONE)
        val plain = surface.all.toList()
        surface.all.clear()
        px.wide = 2
        px.text("VIC", 10, 10, Cart.BONE)
        val wide = surface.all.toList()
        assertEquals(plain.size, wide.size)
        for (i in plain.indices) {
            assertEquals(10 + (plain[i].x - 10) * 2, wide[i].x)
            assertEquals(plain[i].y, wide[i].y)
            assertEquals(plain[i].w * 2, wide[i].w)
            assertEquals(plain[i].h, wide[i].h)
        }
        assertEquals(2 * CartFont.width("VIC"), px.textWidth("VIC"))
        assertEquals("GATE TIM…", px.fit("GATE TIMING", 9 * 12))
        assertEquals("GATE TIMING", px.fit("GATE TIMING", 11 * 12 - 2))
        // A new frame starts with the app's own letters again.
        px.begin(1024, 768, PaneZoom.NORMAL, full = false, nowMs = 0L)
        assertEquals(1, px.wide)
        assertEquals(CartFont.width("VIC"), px.textWidth("VIC"))
    }
}
