package org.thortracker.system.pokey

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
import org.thortracker.system.nes.NesEnvelope
import org.thortracker.system.pokey.PokeyInstrumentView.Page
import org.thortracker.system.pokey.PokeyInstrumentView.Row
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
import kotlin.math.abs
import kotlin.math.roundToInt
import org.thortracker.ui.cart.CartWords

/**
 * The POKEY instrument editor in the Cartridge look: its layout on every device's canvas, its touch targets, that a
 * touch makes the same edit as the same touch (or the same button) on the original screen, and that what the screen
 * says about the chip is what the player's own rules give.
 */
class PokeyCartSoundTest {
    private val session = EditorSession(PokeySystem.demo())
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
        listen: Int = 0, val s: EditorSession = session,
    ) {
        val state = ViewState(kind = ViewKind.INSTRUMENT, zoom = zoom, instrument = slot, listenChannel = listen)
        val surface = Counting(width, height)
        var now = 0L
        var frames = 0
        val pane = PaneView(s, state, 2f, surface, { now }, { frames++ }).also { it.palette = palette; it.controllerFocused = true }
        val painter = PokeyInstrumentView.cartPainter(pane) as PokeyCartSoundPainter
        val px get() = pane.px
        val bottom get() = px.h - Cart.FOOTER
        val panel get() = PokeySoundFace.panel(state)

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
            state.envelope = PokeyInstrumentView.pages(s.song, state).indexOf(page).coerceAtLeast(0)
            state.instField = if (row == null) 0 else PokeyInstrumentView.rows(s.song, state).indexOf(row)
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
        fun sound(): PokeyInstrument? = s.song.pokeyInstrument(state.instrument)
        fun rowId(row: Row) = PokeyCartSoundPainter.ROW + row.ordinal
        fun field(row: Row) = PokeyInstrumentView.rows(s.song, state).indexOf(row)
        fun pageIndex(page: Page) = PokeyInstrumentView.pages(s.song, state).indexOf(page)
        fun lane() = PokeyInstrumentView.listenChannel(state, sound())

        /** A canvas point on Sound control [control] that picks [choice], found by asking the control as a touch would. */
        fun choice(control: Int, choice: Int): Pair<Int, Int> {
            val b = box(PokeyCartSoundPainter.CONTROL + control)
            for (x in b.left.toInt() + 10 until b.right.toInt() - 4) if (painter.choiceAt(control, x) == choice) return x to b.top.toInt() + 18
            throw AssertionError("no column of control $control gives $choice")
        }

        /** The choice Sound control [control] can make that is nearest [wanted]: a slider has only as many as it has columns. */
        fun nearest(control: Int, wanted: Int): Int {
            val b = box(PokeyCartSoundPainter.CONTROL + control)
            return (b.left.toInt() + 10 until b.right.toInt() - 4).map { painter.choiceAt(control, it) }.minByOrNull { abs(it - wanted) }!!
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

    private fun rig(width: Int = 1024, height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL, palette: Palette = Palette.CARTRIDGE_BASIC, slot: Int = 1, listen: Int = 0) =
        Rig(width, height, zoom, palette, slot, listen).also { it.draw() }

    private val displays = listOf(
        Triple(1024, 768, PaneZoom.NORMAL),  // Brick, 341 x 256
        Triple(1280, 800, PaneZoom.NORMAL),  // Deck, 426 x 266
        Triple(1920, 1080, PaneZoom.NORMAL), // Thor top, 480 x 270
        Triple(1240, 1080, PaneZoom.NORMAL), // Thor bottom, 413 x 360
        Triple(1280, 800, PaneZoom.SMALL),   // Deck one step out, 640 x 400
    )

    private fun overlap(a: Rect, b: Rect) = a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    private fun env(vararg values: Int, loop: Int = -1, release: Int = -1) = NesEnvelope(values.toList(), loop, release)

    private val custom = 20

    /** A sound with a loop, a release and every envelope in use, in slot 20. */
    private fun custom(kind: PokeyKind = PokeyKind.TONE, s: EditorSession = session): PokeyInstrument {
        val ins = PokeyInstrument(
            name = "Fixture", kind = kind, volume = env(15, 13, 11, 9, 8, 9, 10, 9, 8, 6, 4, 2, 0, loop = 4, release = 9),
            arpeggio = env(0, 0, 4, 4, 7, 7, 12, 12, -5, -5, loop = 2), pitch = env(0, 6, 12, 24, 40, 24, 12, 0, -12, -40),
            distortion = env(5, 6, 5, 6, 2, 4), partnerVolume = 5, filterOffset = 9,
        )
        s.setPokeyInstrument(custom, ins, "Fixture")
        return ins
    }

    // The demo's slots.
    private val lead = 1
    private val buzz = 5
    private val bass16 = 6
    private val phasing = 7
    private val saw = 8
    private val saw16 = 9
    private val snare = 10
    private val thump = 13
    private val digiKick = 16
    private val empty = 40

    // ---- layout ------------------------------------------------------------------------------------------------

    private fun pagesOf(slot: Int): List<Page?> = listOf<Page?>(null) + if (session.song.pokeyInstrument(slot)?.kind == PokeyKind.SAMPLE) PokeyInstrumentView.SAMPLE_PAGES else PokeyInstrumentView.TONE_PAGES

    @Test
    fun everyTargetHasItsOwnPlaceInsideTheCanvasOnEveryDevice() {
        custom()
        for ((w, h, zoom) in displays) for (slot in listOf(custom, saw16, digiKick)) for (page in pagesOf(slot)) {
            val r = Rig(w, h, zoom, slot = slot, listen = 1)
            if (page == null) { r.state.instField = 2; r.draw() } else r.advanced(page, Row.KIND)
            val where = "${r.px.w}x${r.px.h} slot $slot ${page ?: "Sound"}"
            assertEquals("$where draws only rectangles", 0, r.surface.other)
            assertEquals("$where stays inside the pane", 0, r.surface.outside)
            assertEquals("$where draws whole canvas pixels", 0, r.surface.ragged)
            assertTrue("$where draws", r.surface.rects > 200)

            val chrome = listOf(CartSound.TAB, CartSound.TAB + 1, CartSound.NAME, CartSound.PREVIOUS, CartSound.NEXT, CartSound.LISTEN) +
                (0 until r.painter.slotCount).map { CartSound.SLOT + it }
            val pages = PokeyInstrumentView.pages(session.song, r.state)
            val own = when (page) {
                null -> (0 until PokeyCartSoundPainter.CONTROLS).map { PokeyCartSoundPainter.CONTROL + it }
                // The page and the steps are the screen's own (its menu line and its plot), not rows of the list.
                else -> PokeyInstrumentView.rows(session.song, r.state).filter { it != Row.SLOT && it != Row.PAGE && it != Row.STEPS }.map { r.rowId(it) } +
                    pages.indices.map { PokeyCartSoundPainter.PAGE + it } +
                    when {
                        page.envelope != null -> listOf(PokeyCartSoundPainter.PLOT)
                        page == Page.SAMPLE -> listOf(PokeyCartSoundPainter.SAMPLE_MAP, PokeyCartSoundPainter.SAMPLE_LIST)
                        else -> emptyList()
                    }
            }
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
            if (page != null) {
                assertEquals("$where steps", page.envelope != null, r.has(PokeyCartSoundPainter.PLOT))
                assertEquals("$where samples", page == Page.SAMPLE, r.has(PokeyCartSoundPainter.SAMPLE_MAP))
                // Every row of the page is on screen at once: the list never has to scroll.
                assertFalse("$where list scrolls", r.painter.settings.scrolling)
            }
        }
    }

    @Test
    fun controlsStandInTheOrderTheDPadWalksThem() {
        custom()
        for ((w, h, zoom) in displays) for (slot in listOf(custom, digiKick)) {
            val r = Rig(w, h, zoom, slot = slot)
            r.draw()
            // Sound: Left and Right walk the six controls in reading order, three to a row or all in one.
            val controls = (0 until PokeyCartSoundPainter.CONTROLS).map { r.box(PokeyCartSoundPainter.CONTROL + it) }
            for (i in 1 until controls.size) {
                val sameRow = controls[i].top == controls[i - 1].top
                if (sameRow) assertTrue(controls[i].left >= controls[i - 1].right) else {
                    assertTrue(controls[i].top >= controls[i - 1].bottom)
                    assertEquals(controls[0].left, controls[i].left)
                }
            }
            assertEquals(if (r.px.w >= PokeyCartSoundPainter.ONE_ROW) 1 else 2, controls.map { it.top }.distinct().size)
            // Advanced: Up and Down walk the faces, the slot, then the settings, which stand top to bottom.
            for (page in PokeyInstrumentView.pages(session.song, r.state)) {
                r.advanced(page)
                val rows = PokeyInstrumentView.rows(session.song, r.state).filter { it != Row.SLOT && it != Row.PAGE && it != Row.STEPS }.map { r.box(r.rowId(it)) }
                assertTrue(r.box(CartSound.TAB).bottom <= r.box(CartSound.SLOT).top + 1)
                assertTrue(r.box(CartSound.SLOT).bottom <= rows[0].top)
                for (i in 1 until rows.size) assertTrue(rows[i].top >= rows[i - 1].bottom)
                // The pages stand left to right in the order Left and Right walk them, on the screen's menu line.
                val tabs = PokeyInstrumentView.pages(session.song, r.state).indices.map { r.box(PokeyCartSoundPainter.PAGE + it) }
                for (i in 1 until tabs.size) assertTrue(tabs[i].left >= tabs[i - 1].right)
                assertTrue(tabs[0].left >= rows[0].right)
            }
            if (slot == custom) {
                // Left and Right walk the steps, which stand left to right.
                r.advanced(Page.VOLUME)
                assertTrue(r.painter.steps.columnOf(1) > r.painter.steps.columnOf(0))
            } else {
                // Left and Right walk the samples, whose blocks stand left to right in the memory bar.
                r.advanced(Page.SAMPLE)
                val map = r.box(PokeyCartSoundPainter.SAMPLE_MAP)
                assertEquals(0, r.painter.sampleBox.sampleAtMap(map.left.toInt()))
                assertEquals(session.song.pokey.samples.size - 1, r.painter.sampleBox.sampleAtMap(map.right.toInt() - 1))
            }
        }
    }

    @Test
    fun extraRoomGoesToTheScreen() {
        custom()
        val small = rig(slot = custom)
        val large = rig(1280, 800, PaneZoom.SMALL, slot = custom)
        val tall = rig(1240, 1080, slot = custom)
        // Sound: the controls keep their height; the screen above them takes the rest.
        assertEquals(small.box(PokeyCartSoundPainter.CONTROL).height(), tall.box(PokeyCartSoundPainter.CONTROL).height())
        assertTrue(tall.box(PokeyCartSoundPainter.CONTROL).top - small.box(PokeyCartSoundPainter.CONTROL).top > 90)
        assertTrue(large.box(PokeyCartSoundPainter.CONTROL).top - small.box(PokeyCartSoundPainter.CONTROL).top > 150)
        // Advanced: the list stays a list's width; the screen grows both ways.
        small.advanced(Page.VOLUME); large.advanced(Page.VOLUME)
        val row = small.rowId(Row.KIND)
        assertTrue(large.box(row).width() - small.box(row).width() <= 80)
        assertTrue(large.box(PokeyCartSoundPainter.PLOT).width() - small.box(PokeyCartSoundPainter.PLOT).width() > 150)
        assertTrue(large.box(PokeyCartSoundPainter.PLOT).height() - small.box(PokeyCartSoundPainter.PLOT).height() > 100)
        // A wide list shows its controls beside the labels; the smallest only the focused row's.
        assertTrue(large.painter.settings.inline)
        assertFalse(small.painter.settings.inline)
    }

    @Test
    fun theStripShowsARunOfTheSixtyFourSlotsThatFollowsTheSelection() {
        val r = rig()
        // The caps at the strip's ends keep room for L1 and R1 as well as Left and Right.
        assertEquals(13, r.painter.slotCount)
        assertEquals(0, r.painter.slotScroll)
        for (slot in listOf(1, 14, 15, 40, 64, 63, 51, 50, 2, 1)) {
            r.state.instrument = slot
            r.draw()
            val first = r.painter.slotScroll + 1
            assertTrue("slot $slot on the strip (from $first)", slot >= first && slot < first + r.painter.slotCount)
            assertTrue(first >= 1 && first + r.painter.slotCount - 1 <= PokeySystem.SLOTS)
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
            assertTrue("\"$text\" is a sentence", text.isNotEmpty() && text.first().isLetterOrDigit() && text.endsWith("."))
            letters(text)
            assertTrue("\"$text\" fits two lines", chrome.descriptionLines(r.px, text) <= 2)
        }
        check(PokeyCartWords.MODE); check(CartWords.NAME); check(PokeyCartWords.SAMPLE_NAME); check(PokeyCartWords.SOUND_PAGE); check(PokeyCartWords.SAMPLE_PAGE)
        check(CartWords.slot(edit)); check(CartWords.emptySlot(edit)); check(PokeyCartWords.preset(editLr)); check(PokeyCartWords.samples(edit, clear))
        val songs = listOf(session.song, session.song.copy(sound = session.song.pokey.copy(base15 = true, samples = emptyList())))
        val sounds = PokeyPresets.ALL.map { it.instrument } + PokeyPresets.drumKit(0).map { it.instrument } + PokeyKind.entries.flatMap { kind ->
            listOf(
                PokeyInstrument(kind = kind, fast = true, difference = true, filterOffset = 127, partnerVolume = 15, partnerDistortion = 2, pitchRelative = true,
                    volume = env(15, 8, 0, loop = 0, release = 2), arpeggio = env(0, 12, release = 1), pitch = env(1, 2, 3, loop = 1), distortion = env(6, 2), sample = 31, root = 107, rate = 32000, loop = 32767),
                PokeyInstrument(kind = kind, filterOffset = -128, sample = 1, loop = 5),
            )
        }
        for (song in songs) {
            check(PokeyCartWords.add(song))
            for (ins in sounds) {
                check(PokeyCartWords.kind(ins.kind))
                for (lane in 0..3) {
                    check(PokeyCartWords.listen(ins, lane)); check(PokeyCartWords.clock(song, ins, lane))
                    for (n in 0 until PokeyCartSoundPainter.CONTROLS) check(PokeyCartWords.control(song, ins, n, lane))
                }
                check(PokeyCartWords.filter(ins)); check(PokeyCartWords.difference(ins)); check(PokeyCartWords.partnerDistortion(ins)); check(PokeyCartWords.partnerVolume(ins))
                check(PokeyCartWords.pitchMode(ins)); check(PokeyCartWords.sample(song, ins)); check(PokeyCartWords.root(ins)); check(PokeyCartWords.rate(song, ins)); check(PokeyCartWords.sampleLoop(song, ins))
                for (kind in PokeyEnvelopeKind.entries) {
                    check(PokeyCartWords.envelope(kind)); check(PokeyCartWords.loop(kind.of(ins))); check(PokeyCartWords.release(kind.of(ins)))
                    for (n in listOf(0, 1, 8, 256)) check(PokeyCartWords.length(kind, n, n * 20))
                }
            }
        }
        check(PokeyCartWords.listen(null, 2))
        for (list in listOf(PokeyCartWords.TONE, PokeyCartWords.SAMPLE, PokeyCartWords.VOICE, PokeyCartWords.KIND_BRIEF, PokeyCartWords.GRAIN, PokeyCartWords.CLOCK, PokeyCartWords.CONTOUR,
            PokeyCartWords.MOTION, PokeyCartWords.CHANNEL, PokeyCartWords.ON_OFF, PokeyCartWords.PITCH_MODES, PokeyCartWords.DISTORTION_LETTER, PokeyCartWords.DISTORTION, PokeyCartWords.STEP,
            PokeyCartWords.PAGE, PokeyCartWords.PAGE_SHORT, PokeyCartWords.ROW, PokeyCartChannels.DISTORTION, PokeyCartChannels.KIND)) for (word in list) letters(word)
        letters(PokeyCartWords.IMPORT)
        for (cents in listOf(-120.0, -3.4, 0.0, 17.25, 1200.0)) letters(PokeyPitch.centsText(cents))
        letters("AUDCTL \$5A AUDF1 ♪ ♯ ♭ → · / READY LEVELS/S 15 KHZ BASE: C, 4 OFF PITCH (UNNAMED) LEVEL, HALF A SECOND")
        // The footer writes the view's own hints: every sign they use has a glyph.
        letters("¹⁄₁₆")
    }

    // ---- the chip's pictures -----------------------------------------------------------------------------------

    @Test
    fun theGeneratorsAreTheChipsOwn() {
        // Maximal-length sequences from the all-zero state: every length, and no shorter period.
        for ((bits, length) in listOf(PokeyCartChip.POLY4 to 15, PokeyCartChip.POLY5 to 31, PokeyCartChip.POLY9 to 511)) {
            assertEquals(length, bits.size)
            assertEquals(0, bits[0].toInt())
            val ones = bits.count { it.toInt() == 1 }
            assertTrue("$length: $ones ones", ones == length / 2 || ones == length / 2 + 1)
            for (d in 1 until length) assertTrue("$length does not repeat every $d", (0 until length).any { bits[it] != bits[(it + d) % length] })
        }
        // A pure tone toggles at every fire; volume only is a level; the 4-bit buzz repeats every 15 fires and no sooner.
        val out = ByteArray(96)
        PokeyCartChip.fires(PokeyDistortion.PURE, 113, 0, false, out)
        for (k in out.indices) assertEquals((k + 1) % 2, out[k].toInt())
        PokeyCartChip.fires(PokeyDistortion.VOLUME_ONLY, 113, 0, false, out)
        assertTrue(out.all { it.toInt() == 1 })
        PokeyCartChip.fires(6, 113, 0, false, out)
        for (k in 0 until 96 - 15) assertEquals(out[k], out[k + 15])
        for (d in 1 until 15) assertTrue((0 until 60).any { out[it] != out[it + d] })
        // A period the pattern's length divides plays less than the whole pattern: what the song check warns about.
        PokeyCartChip.fires(6, 15 * 7, 0, false, out)
        assertTrue(out.all { it == out[0] })
        // Channels see the generators a cycle apart.
        val other = ByteArray(96)
        PokeyCartChip.fires(6, 113, 1, false, other)
        assertFalse(out.contentEquals(other))
        // The gated tone toggles only where the 5-bit generator lets it: fewer edges than a pure tone.
        PokeyCartChip.fires(1, 113, 0, false, out)
        val edges = (1 until 62).count { out[it] != out[it - 1] }
        assertTrue("gated edges $edges", edges in 20..40)
    }

    @Test
    fun aHighPassSoundsPictureIsAPulseThatSweeps() {
        val out = ByteArray(96)
        // A clock one count slower than the tone: the pulse widens over each turn, twice in the picture.
        val span = PokeyCartChip.highPass(PokeyDistortion.PURE, 100, 101, 0, false, out)
        assertEquals(2L * 100 * 101, span)
        val peak = out.max().toInt()
        val floor = out.min().toInt()
        assertTrue("sweeps from $floor to $peak", peak >= PokeyCartChip.FULL * 3 / 4 && floor <= PokeyCartChip.FULL / 4)
        // A ramp that falls back at once, not a triangle: each turn climbs through its thirds, and the second starts low again.
        fun mean(from: Int) = (from until from + 16).sumOf { out[it].toInt() } / 16
        for (turn in 0..1) assertTrue("turn $turn: ${mean(turn * 48)} ${mean(turn * 48 + 16)} ${mean(turn * 48 + 32)}",
            mean(turn * 48) < mean(turn * 48 + 16) && mean(turn * 48 + 16) < mean(turn * 48 + 32))
        assertTrue(mean(48) < mean(32))
        // The same counters: no sweep, a steady level once the first fires have passed.
        PokeyCartChip.highPass(PokeyDistortion.PURE, 100, 100, 0, false, out)
        for (k in 8 until 96) assertEquals(out[8], out[k])
    }

    @Test
    fun theBandsSayWhatThePlayersRulesGive() {
        val song = session.song
        val p = song.pokey
        for (kind in PokeyKind.entries) for (fast in listOf(false, true)) for (lane in kind.lanes) for (note in listOf(24, 48, 57, 84)) {
            val ins = PokeyInstrument(name = "T", kind = kind, fast = fast, filterOffset = 3, sample = 0)
            val c = PokeyCartChannels()
            assertTrue(c.read(song, ins, ins, lane, lane, note))
            assertFalse("read once", c.read(song, ins, ins, lane, lane, note))
            val where = "$kind fast=$fast lane $lane note $note"
            val taken = kind.taken(lane)
            for (ch in 0..3) assertEquals("$where channel $ch", if (ch == lane) PokeyCartChannels.VOICE else if (ch in taken) PokeyCartChannels.PARTNER else PokeyCartChannels.FREE, c.state[ch])
            val distortion = if (kind == PokeyKind.SAMPLE) PokeyDistortion.VOLUME_ONLY else PokeyDistortion.PURE
            val n = PokeyPitch.chosen(p.machine, p.base15, ins, lane, note * 64, distortion)
            val most = PokeyPitch.counterOf(ins, lane)!!.max
            when (kind) {
                PokeyKind.TONE, PokeyKind.SAMPLE -> assertEquals(where, n, c.audf(lane))
                PokeyKind.JOINED -> { assertEquals(where, n shr 8, c.audf(lane)); assertEquals(where, n and 255, c.audf(lane - 1)) }
                PokeyKind.FILTERED -> { assertEquals(where, n, c.audf(lane)); assertEquals(where, (n + 3).coerceAtMost(most), c.audf(lane + 2)) }
                PokeyKind.JOINED_FILTERED -> {
                    val second = (n + 3).coerceAtMost(most)
                    assertEquals(where, n shr 8, c.audf(1)); assertEquals(where, n and 255, c.audf(0))
                    assertEquals(where, second shr 8, c.audf(3)); assertEquals(where, second and 255, c.audf(2))
                }
            }
            // The control register: the bits the audio engine's table gives each kind.
            val on = fast && lane in kind.fastLanes
            val expected = when (kind) {
                PokeyKind.TONE, PokeyKind.SAMPLE -> if (!on) 0 else if (lane == 0) 0x40 else 0x20
                PokeyKind.JOINED -> (if (lane == 1) 0x10 else 0x08) or (if (!on) 0 else if (lane == 1) 0x40 else 0x20)
                PokeyKind.FILTERED -> (if (lane == 0) 0x04 else 0x02) or (if (on) 0x60 else 0)
                PokeyKind.JOINED_FILTERED -> 0x1A or (if (on) 0x60 else 0)
            }
            assertEquals(where, expected or p.audctlByte, c.audctl)
            // The tuning plot: every note as the player's own search lands it.
            for (k in listOf(0, 12, 36, note, 57, 96, 107)) {
                val cents = PokeyPitch.cents(p.machine, p.base15, ins, lane, k * 64, distortion)
                assertEquals("$where note $k", (cents * 10).coerceIn(-99999.0, 99999.0).roundToInt(), c.cents(k))
                val clamped = PokeyPitch.atLimit(ins, lane, PokeyPitch.chosen(p.machine, p.base15, ins, lane, k * 64, distortion))
                val grade = if (abs(cents) <= 10) PokeyCartChannels.TUNED else if (abs(cents) <= 25) PokeyCartChannels.NEAR else if (clamped) PokeyCartChannels.LIMIT else PokeyCartChannels.FAR
                assertEquals("$where note $k ($cents)", grade, c.grade[k])
            }
            assertEquals(c.grade[note], c.heardGrade)
        }
        // The song's own two bits stand in the register too.
        val pal = song.copy(sound = p.copy(base15 = true, poly9 = true))
        val c = PokeyCartChannels()
        val joined = PokeyInstrument(kind = PokeyKind.JOINED, fast = true)
        c.read(pal, joined, joined, 3, 3, 48)
        assertEquals(0x80 or 0x01 or 0x08 or 0x20, c.audctl)
        // Volume only has no pitch to plot; a 16-bit counter is in tune where an 8-bit one is not.
        val level = PokeyInstrument(distortion = env(PokeyDistortion.VOLUME_ONLY))
        c.read(song, level, level, 0, 0, 48)
        assertTrue(c.grade.all { it == PokeyCartChannels.NO_PITCH })
        val eight = PokeyInstrument()
        c.read(song, eight, eight, 0, 0, 48)
        val coarse = c.grade.count { it != PokeyCartChannels.TUNED }
        c.read(song, joined, joined, 1, 1, 48)
        val fine = c.grade.count { it != PokeyCartChannels.TUNED }
        assertTrue("8-bit off on $coarse notes, 16-bit on $fine", coarse > 40 && fine < 12)
        // A sound asked to play where its kind cannot is heard on the kind's first channel, and says so.
        c.read(song, joined, joined, PokeyInstrumentView.listenChannel(ViewState(listenChannel = 0), joined), 0, 48)
        assertTrue(c.redirected)
        assertEquals(1, c.lane)
        // The classic's warning: on the 15 kHz base the 4-bit patterns lose their pitch.
        val buzzy = PokeyInstrument(distortion = env(6))
        c.read(pal, buzzy, buzzy, 1, 1, 48)
        assertTrue(c.detuned)
        c.read(song, buzzy, buzzy, 1, 1, 48)
        assertFalse(c.detuned)
    }

    @Test
    fun theHeldLevelFollowsTheEnvelopeAsThePlayerDoes() {
        val looped = env(15, 12, 9, 6, 3, 0, loop = 1, release = 4)
        assertEquals(listOf(0, 1, 2, 3, 1, 2, 3, 1), (0..7).map { PokeyCartChannels.heldStep(looped, it) })
        val held = env(15, 12, 9, 6, release = 2)
        assertEquals(listOf(0, 1, 1, 1), (0..3).map { PokeyCartChannels.heldStep(held, it) })
        val plain = env(9, 5, 2)
        assertEquals(listOf(9, 5, 2, 2), (0..3).map { PokeyCartChannels.heldLevel(plain, it) })
        assertEquals(15, PokeyCartChannels.heldLevel(NesEnvelope(), 3))
        assertEquals(-1, PokeyCartChannels.heldStep(NesEnvelope(), 3))
    }

    // ---- touch -------------------------------------------------------------------------------------------------

    @Test
    fun pageTabsSwitchFacesWithoutTouchingThePatch() {
        val r = rig()
        val before = session.song
        r.tap(CartSound.TAB + 1)
        assertTrue(r.panel.advanced)
        assertTrue(r.has(PokeyCartSoundPainter.PAGE))
        r.tap(CartSound.TAB)
        assertFalse(r.panel.advanced)
        assertTrue(r.has(PokeyCartSoundPainter.CONTROL))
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

    /** A frontend that keeps the popups' requests instead of showing them. */
    private class Menus : MenuContext {
        var title = ""
        var initial = ""
        var entries = 0
        var accept: ((String) -> Unit)? = null
        override fun menu(title: String, entries: List<Pair<String, () -> Unit>>, selected: Int) { this.title = title; this.entries = entries.size }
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
        assertEquals(before.pokeyInstrument(1)!!.name, menus.initial)
        menus.accept!!("Renamed")
        assertEquals("Renamed", session.song.pokeyInstrument(1)!!.name)
        assertEquals("Rename sound", session.undoLabel)
        session.undo()
        assertSame(before, session.song)
        // A rename that arrives after the sound was replaced lands nowhere.
        r.tap(CartSound.NAME)
        session.setPokeyInstrument(1, before.pokeyInstrument(1)!!.copy(fast = true), "Replaced")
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
        val menus = Menus()
        session.onMenuRequest = { build -> build(menus) }
        for ((w, h, zoom) in listOf(displays[0], displays[4])) for (slot in listOf(lead, bass16, phasing, saw16, digiKick)) for (control in 0 until PokeyCartSoundPainter.CONTROLS) {
            val listen = session.song.pokeyInstrument(slot)!!.kind.lanes.min()
            val most = PokeySoundMacros.maximum(session.song, session.song.pokeyInstrument(slot)!!, control)
            for (k in listOf(0, 1, most / 2, most).distinct()) {
                val r = Rig(w, h, zoom, slot = slot, listen = listen).also { it.draw() }
                val before = session.song
                val old = r.sound()!!
                val where = "${r.px.w} slot $slot control $control choice $k"
                val on = PokeySoundMacros.enabled(before, old, control, listen)
                val import = control == 5 && old.kind == PokeyKind.SAMPLE
                // A slider with more values than columns lands on the nearest it has.
                val reach = if (import) 0 else r.nearest(control, k)
                val (x, y) = if (import) r.cx(PokeyCartSoundPainter.CONTROL + 5) to r.cy(PokeyCartSoundPainter.CONTROL + 5) + 4 else r.choice(control, reach)
                menus.title = ""
                r.tap(x, y)
                assertEquals(where, control + 2, r.state.instField)
                when {
                    import -> { assertTrue(where, menus.title.startsWith("Add samples")); assertSame(where, before, session.song) }
                    !on -> { assertSame(where, before, session.song); assertEquals(where, PokeySoundMacros.hint(before, old, control, listen), session.message) }
                    else -> {
                        val expected = PokeySoundMacros.apply(before, old, control, reach, listen)
                        assertEquals(where, expected, r.sound())
                        if (expected != old) {
                            assertEquals(where, "Shape sound", session.undoLabel)
                            session.undo()
                        }
                        assertSame(where, before, session.song)
                    }
                }
            }
        }
    }

    @Test
    fun draggingAcrossASoundControlIsOneUndoStepAndIsHeardWhileListenIsHeld() {
        val r = rig(slot = phasing)
        val before = session.song
        val (x0, y) = r.choice(4, 0)
        val (x3, _) = r.choice(4, 3)
        r.pane.controller.press(Action.AUDITION)
        val heard = auditions.size
        assertTrue(r.down(x0, y))
        assertNotNull(r.panel.cancelTouch)
        r.painter.move((x0 + x3) / 2, y)
        r.painter.move(x3, y)
        r.painter.up(x3, y)
        r.pane.controller.release(Action.AUDITION)
        assertEquals(3, PokeySoundMacros.value(session.song, r.sound()!!, 4))
        assertTrue("each change is heard", auditions.size >= heard + 2)
        assertNull(r.panel.cancelTouch)
        session.undo()
        assertSame(before, session.song)
        // Sliding back to where the drag began restores the sound exactly, as the original's drag does.
        r.draw()
        val (g0, gy) = r.choice(1, 0)
        val (g4, _) = r.choice(1, 4)
        assertTrue(r.down(g0, gy)); r.painter.move(g4, gy); r.painter.move(g0, gy); r.painter.up(g0, gy)
        assertEquals(before.pokeyInstrument(phasing), r.sound())
        // The partner level is a slider: a drag along it is one step too.
        r.draw()
        val (p0, py) = r.choice(5, 0)
        val (p15, _) = r.choice(5, 15)
        assertTrue(r.down(p0, py)); r.painter.move(p15, py); r.painter.move(p15 + 80, py); r.painter.up(0, 0)
        assertEquals(15, r.sound()!!.partnerVolume)
        session.undo()
        assertEquals(before.pokeyInstrument(phasing), r.sound())
    }

    @Test
    fun aControlTheSoundDoesNotOfferSaysWhyAndAnEmptySlotIsMadeByTheFirstTouch() {
        val r = rig(slot = snare) // its distortion program owns Grain
        val before = session.song
        assertFalse(PokeySoundMacros.enabled(before, r.sound()!!, 1, 0))
        val (x, y) = r.choice(1, 3)
        r.tap(x, y)
        assertEquals(3, r.state.instField)
        assertSame(before, session.song)
        assertEquals(PokeySoundMacros.hint(before, before.pokeyInstrument(snare)!!, 1, 0), session.message)
        // The fast clock is not offered on a channel that has none.
        val slow = rig(slot = lead, listen = 1)
        val (cx, cy) = slow.choice(2, 1)
        slow.tap(cx, cy)
        assertSame(before, session.song)
        assertEquals(PokeySoundMacros.hint(before, before.pokeyInstrument(lead)!!, 2, 1), session.message)

        val blank = rig(slot = empty)
        assertNull(blank.sound())
        val (ex, ey) = blank.choice(3, 1)
        blank.tap(ex, ey)
        assertEquals(PokeySoundMacros.apply(before, defaultPokeyInstrument(empty), 3, 1, 0), blank.sound())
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
        val (x0, y) = r.choice(3, 0)
        val (x2, _) = r.choice(3, 2)
        assertTrue(r.down(x0, y))
        val dragged = session.song
        PokeySoundFace.moveSlot(r.pane.controller, 1)
        r.painter.move(x2, y)
        r.painter.up(0, 0)
        assertSame(dragged, session.song)
        r.state.instrument = 2; r.draw()
        assertTrue(r.down(x0, y))
        session.setPokeyInstrument(2, session.song.pokeyInstrument(2)!!.copy(fast = true), "Replaced")
        val replaced = session.song
        r.painter.move(x2, y)
        r.painter.up(0, 0)
        assertSame(replaced, session.song)
        // Switching faces mid-drag ends it too.
        r.draw()
        assertTrue(r.down(x0, y))
        PokeySoundFace.selectMode(r.pane.controller, true)
        val switched = session.song
        r.painter.move(x2, y)
        assertSame(switched, session.song)
        r.painter.up(0, 0)
    }

    @Test
    fun advancedRowsFocusOnATouchAndTheirControlsMakeTheControllersEdits() {
        custom(PokeyKind.JOINED_FILTERED)
        val r = rig(slot = custom, listen = 1).advanced()
        val before = session.song
        // A touch on a row moves the cursor there and nothing else, as on the original list.
        for (page in PokeyInstrumentView.TONE_PAGES) {
            r.advanced(page)
            for (row in PokeyInstrumentView.rows(session.song, r.state)) {
                if (row == Row.SLOT || row == Row.PAGE || row == Row.STEPS) continue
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
        r.tap(r.controlX(Row.LISTEN, 3), r.controlY(Row.LISTEN))
        assertEquals(3, r.state.listenChannel)
        r.tap(r.controlX(Row.LISTEN, 1), r.controlY(Row.LISTEN))
        assertEquals(1, r.state.listenChannel)
        assertSame(before, session.song)

        // Clock, Difference, Partner dist, Pitch mode: chips that make the session's own edits.
        r.advanced(Page.SOUND, Row.CLOCK)
        r.tap(r.controlX(Row.CLOCK, 1), r.controlY(Row.CLOCK))
        assertTrue(r.sound()!!.fast)
        assertEquals("Clock 1.79 MHz", session.undoLabel)
        session.undo()
        r.advanced(Page.SOUND, Row.DIFFERENCE)
        r.tap(r.controlX(Row.DIFFERENCE, 1), r.controlY(Row.DIFFERENCE))
        assertTrue(r.sound()!!.difference)
        assertEquals("Difference on", session.undoLabel)
        session.undo()
        r.advanced(Page.SOUND, Row.PARTNER_DIST)
        for (d in listOf(0, 8, 6)) {
            r.tap(r.controlX(Row.PARTNER_DIST, d), r.controlY(Row.PARTNER_DIST))
            assertEquals(d, r.sound()!!.partnerDistortion)
            assertEquals("Set partner distortion", session.undoLabel)
            session.undo(); r.draw()
        }
        r.advanced(Page.SOUND, Row.MODE)
        r.tap(r.controlX(Row.MODE, 1), r.controlY(Row.MODE))
        assertTrue(r.sound()!!.pitchRelative)
        assertEquals("Set pitch mode", session.undoLabel)
        session.undo()
        assertSame(before, session.song)

        // HP offset and Partner vol: sliders over the setting's own range.
        r.advanced(Page.SOUND, Row.FILTER)
        for (offset in listOf(-128, 0, 127)) {
            r.tap(r.controlX(Row.FILTER, offset), r.controlY(Row.FILTER))
            assertEquals(offset, r.sound()!!.filterOffset)
            assertEquals("Set high-pass offset", session.undoLabel)
            session.undo(); r.draw()
        }
        r.advanced(Page.SOUND, Row.PARTNER_VOL)
        for (volume in listOf(0, 15, 9)) {
            r.tap(r.controlX(Row.PARTNER_VOL, volume), r.controlY(Row.PARTNER_VOL))
            assertEquals(volume, r.sound()!!.partnerVolume)
            assertEquals("Set partner volume", session.undoLabel)
            session.undo(); r.draw()
        }
        assertSame(before, session.song)

        // Kind: its chips switch the kind as the controller does, moving Listen to a channel the kind plays on.
        r.advanced(Page.SOUND, Row.KIND)
        r.tap(r.controlX(Row.KIND, PokeyKind.FILTERED.ordinal), r.controlY(Row.KIND))
        assertEquals(PokeyKind.FILTERED, r.sound()!!.kind)
        assertEquals("Make sound High-pass", session.undoLabel)
        assertEquals(Row.KIND, PokeyInstrumentView.row(session.song, r.state))
        assertEquals(PokeyInstrumentView.kindNote(PokeyKind.FILTERED, r.state.listenChannel), session.message)
        r.tap(r.controlX(Row.KIND, PokeyKind.JOINED.ordinal), r.controlY(Row.KIND))
        assertEquals(PokeyKind.JOINED, r.sound()!!.kind)
        assertTrue(r.state.listenChannel in PokeyKind.JOINED.lanes)
        session.undo(); session.undo()
        assertSame(before, session.song)

        // Length, loop and release: sliders that make PokeyEnvelopes' own edits.
        val kind = PokeyEnvelopeKind.VOLUME
        val env = before.pokeyInstrument(custom)!!.volume
        r.state.listenChannel = 1
        r.advanced(Page.VOLUME, Row.LENGTH)
        r.tap(r.controlX(Row.LENGTH, 0), r.controlY(Row.LENGTH))
        assertEquals(PokeyEnvelopes.withLength(kind, env, 0), r.sound()!!.volume)
        assertEquals("Set volume length", session.undoLabel)
        session.undo(); r.draw()
        r.advanced(Page.VOLUME, Row.LOOP)
        for (loop in listOf(-1, 0, 8)) {
            r.tap(r.controlX(Row.LOOP, loop), r.controlY(Row.LOOP))
            assertEquals(PokeyEnvelopes.withLoop(kind, env, loop), r.sound()!!.volume)
            assertEquals(loop, r.sound()!!.volume.loop)
            if (session.song !== before) { assertEquals("Set volume loop", session.undoLabel); session.undo() }
            r.draw()
        }
        r.advanced(Page.VOLUME, Row.ENV_RELEASE)
        // The slider's left end is "none"; the loop ends at step 4, so a release may sit on 5..12.
        r.tap(r.controlX(Row.ENV_RELEASE, 4), r.controlY(Row.ENV_RELEASE))
        assertEquals(-1, r.sound()!!.volume.release)
        assertEquals("Set volume release", session.undoLabel)
        session.undo(); r.draw()
        for (release in listOf(5, 12)) {
            r.tap(r.controlX(Row.ENV_RELEASE, release), r.controlY(Row.ENV_RELEASE))
            assertEquals(release, r.sound()!!.volume.release)
            session.undo(); r.draw()
        }
        assertSame(before, session.song)
    }

    @Test
    fun theSampleRowsAndTheSamplesTakeATouchLikeTheOriginalPage() {
        val menus = Menus()
        session.onMenuRequest = { build -> build(menus) }
        val r = rig(slot = digiKick).advanced(Page.SAMPLE, Row.SAMPLE)
        val before = session.song
        val count = before.pokey.samples.size
        assertEquals(4, count)
        // Sample: a slider over the song's samples; the list follows, as it follows the controller.
        r.tap(r.controlX(Row.SAMPLE, 2), r.controlY(Row.SAMPLE))
        assertEquals(2, r.sound()!!.sample)
        assertEquals(2, r.state.dpcmSample)
        assertEquals("Play sample Hat", session.undoLabel)
        session.undo(); r.draw()
        // Root note, rate and loop: sliders with the session's own edits.
        r.advanced(Page.SAMPLE, Row.ROOT)
        r.tap(r.controlX(Row.ROOT, 60), r.controlY(Row.ROOT))
        assertEquals(60, r.sound()!!.root)
        assertEquals("Set root note", session.undoLabel)
        session.undo(); r.draw()
        r.advanced(Page.SAMPLE, Row.RATE)
        val far = r.box(r.rowId(Row.RATE)).right.toInt() + 40
        assertTrue(r.down(r.controlX(Row.RATE, PokeyInstrument.RATES.first), r.controlY(Row.RATE)))
        r.painter.move(far, r.controlY(Row.RATE))
        r.painter.up(0, 0)
        assertEquals(PokeyInstrument.RATES.last, r.sound()!!.rate)
        assertEquals("Set sample rate", session.undoLabel)
        session.undo(); r.draw()
        assertSame("a drag is one step", before, session.song)
        r.advanced(Page.SAMPLE, Row.SAMPLE_LOOP)
        val length = before.pokey.samples[0].levels.size
        assertTrue(r.down(r.controlX(Row.SAMPLE_LOOP, -1), r.controlY(Row.SAMPLE_LOOP)))
        r.painter.move(far, r.controlY(Row.SAMPLE_LOOP))
        r.painter.up(0, 0)
        assertEquals(length - 1, r.sound()!!.loop)
        session.undo(); r.draw()
        assertSame(before, session.song)

        // A touch on a sample, in the memory bar or in the list, moves the cursor to it and to the Samples row.
        r.state.instField = r.field(Row.ROOT); r.draw()
        val map = r.box(PokeyCartSoundPainter.SAMPLE_MAP)
        r.tap(map.right.toInt() - 1, map.centerY().toInt())
        assertEquals(count - 1, r.state.dpcmSample)
        assertEquals(r.field(Row.SAMPLES), r.state.instField)
        r.state.instField = r.field(Row.ROOT); r.draw()
        val list = r.box(PokeyCartSoundPainter.SAMPLE_LIST)
        assertTrue(list.height().toInt() >= count * 9)
        r.tap(list.left.toInt() + 20, list.top.toInt() + 9 + 4)
        assertEquals(1, r.state.dpcmSample)
        assertEquals(r.field(Row.SAMPLES), r.state.instField)
        assertSame(before, session.song)
        // The Add row opens the importer, as the original's does.
        r.state.instField = r.field(Row.ROOT); r.draw()
        menus.title = ""
        r.tap(r.rowId(Row.ADD))
        assertEquals(r.field(Row.ADD), r.state.instField)
        assertTrue(menus.title.startsWith("Add samples"))
        assertEquals(2, menus.entries)
        assertSame(before, session.song)
    }

    @Test
    fun aSliderDragIsOneUndoStepHeardWhileListenIsHeldAndEndsWithItsPage() {
        custom(PokeyKind.FILTERED)
        val r = rig(slot = custom).advanced(Page.SOUND, Row.PARTNER_VOL)
        val before = session.song
        val y = r.controlY(Row.PARTNER_VOL)
        r.pane.controller.press(Action.AUDITION)
        val heard = auditions.size
        assertTrue(r.down(r.controlX(Row.PARTNER_VOL, 2), y))
        for (v in 3..15) r.painter.move(r.controlX(Row.PARTNER_VOL, v), y)
        r.painter.up(0, 0)
        r.pane.controller.release(Action.AUDITION)
        assertEquals(15, r.sound()!!.partnerVolume)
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
        PokeyInstrumentView.showPage(r.pane.controller, r.pageIndex(Page.ARPEGGIO))
        val shown = session.song
        r.painter.move(far, ly)
        r.painter.up(0, 0)
        assertSame(shown, session.song)
        session.undo()
        assertSame(before, session.song)
    }

    @Test
    fun aRowOfAnEmptySlotOnlyFocuses() {
        val r = rig(slot = empty).advanced(Page.SOUND, Row.KIND)
        val before = session.song
        for (row in listOf(Row.NAME, Row.KIND, Row.PRESET, Row.CLOCK, Row.MODE)) {
            val b = r.box(r.rowId(row))
            r.tap(b.right.toInt() - 20, b.top.toInt() + 5)
            assertEquals(r.field(row), r.state.instField)
            assertFalse("$row has no control on an empty slot", r.painter.settings.hasControl(row.ordinal))
        }
        assertSame(before, session.song)
        // Listen on is not about the sound: it works on an empty slot too.
        r.state.instField = r.field(Row.LISTEN); r.draw()
        r.tap(r.controlX(Row.LISTEN, 2), r.controlY(Row.LISTEN))
        assertEquals(2, r.state.listenChannel)
        // Its steps are not drawn on, as on the original plot.
        r.advanced(Page.VOLUME, Row.LENGTH)
        val plot = r.painter.steps
        assertTrue(r.down(plot.columnOf(0) + 1, plot.rowOf(8)))
        r.painter.up(0, 0)
        assertEquals(r.field(Row.STEPS), r.state.instField)
        assertSame(before, session.song)
    }

    @Test
    fun thePageTabsShowTheirPagesKeepingTheCursorOnTheSameKindOfRow() {
        custom()
        val r = rig(slot = custom).advanced(Page.VOLUME, Row.LOOP)
        val before = session.song
        for (page in listOf(Page.ARPEGGIO, Page.PITCH, Page.DISTORTION, Page.VOLUME)) {
            r.tap(PokeyCartSoundPainter.PAGE + r.pageIndex(page))
            assertEquals(page, PokeyInstrumentView.page(session.song, r.state))
            assertEquals(Row.LOOP, PokeyInstrumentView.row(session.song, r.state))
        }
        r.tap(PokeyCartSoundPainter.PAGE + r.pageIndex(Page.SOUND))
        assertEquals(Page.SOUND, PokeyInstrumentView.page(session.song, r.state))
        assertEquals("a row the page lacks: the page row", Row.PAGE, PokeyInstrumentView.row(session.song, r.state))
        assertFalse(r.has(PokeyCartSoundPainter.PLOT))
        assertSame(before, session.song)
        // A sample sound has its own pages.
        val s = rig(slot = digiKick).advanced(Page.SOUND, Row.KIND)
        s.tap(PokeyCartSoundPainter.PAGE + s.pageIndex(Page.SAMPLE))
        assertEquals(Page.SAMPLE, PokeyInstrumentView.page(session.song, s.state))
        assertTrue(s.has(PokeyCartSoundPainter.SAMPLE_MAP))
        assertFalse(s.has(PokeyCartSoundPainter.PAGE + 4))
    }

    @Test
    fun theStepsAreDrawnWithAFingerAsOneUndoStepLikeTheOriginalPlot() {
        custom()
        for (kind in PokeyEnvelopeKind.entries) {
            val page = Page.entries.first { it.envelope == kind }
            val r = rig(slot = custom).advanced(page, Row.LENGTH)
            val before = session.song
            val env = kind.of(before.pokeyInstrument(custom)!!)
            val plot = r.painter.steps
            assertTrue(r.painter.targets.at(plot.columnOf(0) + 1, plot.rowOf(plot.hi)) == PokeyCartSoundPainter.PLOT)
            // Step 2 to the top of the scale, then across steps 3 and 4 to the bottom.
            val top = plot.hi.coerceAtMost(kind.range.last)
            val low = plot.lo.coerceAtLeast(kind.range.first)
            assertTrue(r.down(plot.columnOf(2) + 1, plot.rowOf(top)))
            assertEquals(r.field(Row.STEPS), r.state.instField)
            assertEquals(2, r.state.envStep)
            assertEquals("$kind", PokeyEnvelopes.withValue(kind, env, 2, top), kind.of(r.sound()!!))
            r.painter.move(plot.columnOf(3) + 1, plot.rowOf(low))
            r.painter.move(plot.columnOf(4) + 1, plot.rowOf(low))
            r.painter.up(0, 0)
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
                r.painter.up(0, 0)
                assertEquals(n + 1, kind.of(r.sound()!!).values.size)
                assertEquals(top, kind.of(r.sound()!!).values[n])
                session.undo()
            }
            assertSame(before, session.song)
        }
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
        session.setPokeyFast(3, true); basic.draw()
        basic.pane.controller.press(Action.AUDITION); basic.draw(); basic.now += 100; basic.draw()
        basic.pane.controller.release(Action.AUDITION)
        basic.advanced(Page.VOLUME, Row.STEPS)
        session.editPokeyEnvelope(3, PokeyEnvelopeKind.VOLUME, "t") { PokeyEnvelopes.withValue(PokeyEnvelopeKind.VOLUME, it, 0, 3) }; basic.draw()
        basic.advanced(Page.SOUND, Row.CLOCK); basic.draw()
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
        session.setPokeyFast(2, true); full.draw() // value flash
        assertTrue(full.frames > 0)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals(0, full.frames)
        // While a held sound lasts the picture shows it; one that has died away leaves it still.
        session.setPokeyInstrument(2, PokeyInstrument(name = "Held", volume = env(12, 10, 8, loop = 2)), "t")
        full.now += 1_000; full.draw()
        full.pane.controller.press(Action.AUDITION); full.draw()
        full.now += 5_000; full.frames = 0; full.draw()
        assertTrue("a held tone keeps the picture moving", full.frames > 0)
        full.pane.controller.release(Action.AUDITION)
        session.setPokeyInstrument(2, PokeyInstrument(name = "Pluck", volume = env(12, 8, 4, 0)), "t")
        full.now += 1_000; full.draw()
        full.pane.controller.press(Action.AUDITION); full.draw()
        full.now += 5_000; full.frames = 0; full.draw()
        assertEquals("a pluck that has faded leaves the picture still", 0, full.frames)
        full.pane.controller.release(Action.AUDITION)
        // The same on Advanced: a changed step flashes and settles.
        full.state.instrument = custom
        full.advanced(Page.VOLUME, Row.STEPS)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals(0, full.frames)
        session.editPokeyEnvelope(custom, PokeyEnvelopeKind.VOLUME, "t") { PokeyEnvelopes.withValue(PokeyEnvelopeKind.VOLUME, it, 1, 2) }; full.draw()
        assertTrue(full.frames > 0)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals(0, full.frames)
    }

    private fun paneOf(s: EditorSession, surface: Surface, palette: Palette, slot: Int, page: Page?, clock: () -> Long): PaneView {
        val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = slot)
        if (page != null) {
            PokeySoundFace.panel(state).advanced = true
            state.envelope = PokeyInstrumentView.pages(s.song, state).indexOf(page).coerceAtLeast(0)
            state.instField = 4
        }
        val pane = PaneView(s, state, 1f, surface, { clock() }, {})
        pane.palette = palette
        pane.controllerFocused = true
        return pane
    }

    private fun pixels(surface: RasterSurface, colour: Int): Int {
        var n = 0
        for (y in 0 until surface.height) for (x in 0 until surface.width) if (surface.image.getRGB(x, y) == colour) n++
        return n
    }

    @Test
    fun distortionStepsAreNamedOnTheirBarsAndAnEmptySlotsScreenSaysHowToMakeOne() {
        custom()
        val letters = PokeyCartGtia.c(PokeyCartGtia.GOLD_HUE, 1)
        for (page in listOf(Page.DISTORTION, Page.VOLUME)) {
            // On the Deck's canvas the bars are wide enough to letter (the Brick's names only the cursor's step, in the title).
            val surface = RasterSurface(1280, 800)
            paneOf(session, surface, Palette.CARTRIDGE_BASIC, custom, page) { 60_000L }.draw(1280, 800)
            // The distortion bars carry their letters in the hue's darkest ink; the volume bars carry none.
            assertEquals("$page", page == Page.DISTORTION, pixels(surface, letters) > 0)
        }
        // The empty slot's screen says what makes a sound before its READY, in the screen's quiet lettering (on the
        // Sound face nothing else on the screen is quiet).
        val surface = RasterSurface(1024, 768)
        paneOf(session, surface, Palette.CARTRIDGE_BASIC, empty, null) { 60_000L }.draw(1024, 768)
        assertTrue(pixels(surface, PokeyCartGtia.QUIET) > 50)
        assertEquals("EMPTY SLOT: A MAKES A SOUND", PokeyCartWords.editToMake("a"))
    }

    @Test
    fun fullAtRestDrawsThePixelsOfBasic() {
        for (slot in listOf(lead, saw16, digiKick, empty)) for (page in pagesOf(slot)) {
            fun draw(palette: Palette): RasterSurface {
                val surface = RasterSurface(1024, 768)
                var now = 0L
                val pane = paneOf(EditorSession(PokeySystem.demo()), surface, palette, slot, page) { now }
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

    // A settled frame's allocation is [PokeyCartSoundAllocationTest]'s, kept apart so it can run on the interpreter.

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
    fun aWholePaneIsDrawnInTheCartridgeLookWithNoPlatformText() {
        // What ColourThemeTest asks of every ported view: the pane's ground first, its lettering as filled rectangles.
        for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) for (advanced in listOf(false, true)) {
            val surface = Fills()
            val state = ViewState(kind = ViewKind.INSTRUMENT)
            PokeySoundFace.panel(state).advanced = advanced
            val pane = PaneView(EditorSession(PokeySystem.blank()), state, 1f, surface, { 0L }, {})
            pane.palette = palette
            pane.draw(1024, 768)
            assertEquals(palette.BG, surface.colours.first())
            assertTrue(surface.colours.contains(palette.TEXT))
            assertEquals("${palette.id}: no platform text", 0, surface.texts)
            // The screen is the computer's own: its blue field, inside the black border.
            assertTrue(surface.colours.contains(PokeyCartGtia.FIELD))
            assertTrue(surface.colours.contains(PokeyCartGtia.BLACK))
        }
        // The other colour themes still get the original painter.
        val surface = Fills()
        val pane = PaneView(EditorSession(PokeySystem.blank()), ViewState(kind = ViewKind.INSTRUMENT), 1f, surface, { 0L }, {})
        pane.palette = Palette.SLATE
        pane.draw(1024, 768)
        assertTrue(surface.texts > 0)
    }

    @Test
    fun theScreensColoursAreTheMachines() {
        val g = PokeyCartGtia
        fun r(c: Int) = (c shr 16) and 255
        fun gr(c: Int) = (c shr 8) and 255
        fun b(c: Int) = c and 255
        // Hue 0 is the greys, black to white; luminance rises with its number in every hue.
        for (lum in 0..15) { val c = g.c(0, lum); assertEquals(r(c), gr(c)); assertEquals(gr(c), b(c)) }
        assertEquals(0xFF000000.toInt(), g.c(0, 0))
        assertEquals(0xFFFFFFFF.toInt(), g.c(0, 15))
        for (hue in 0..15) for (lum in 1..15) {
            val a = g.c(hue, lum - 1)
            val z = g.c(hue, lum)
            assertTrue("hue $hue lum $lum", r(z) + gr(z) + b(z) >= r(a) + gr(a) + b(a))
            assertEquals(0xFF, z ushr 24)
        }
        // The field is the blue an Atari starts on, lettered in the same hue; gold, red and green are where the machine has them.
        assertTrue(b(g.FIELD) > gr(g.FIELD) && gr(g.FIELD) > r(g.FIELD))
        assertTrue(b(g.TEXT) > r(g.TEXT) && r(g.TEXT) + gr(g.TEXT) + b(g.TEXT) > 2 * (r(g.FIELD) + gr(g.FIELD) + b(g.FIELD)))
        g.c(g.GOLD_HUE, 8).let { assertTrue(r(it) > gr(it) && gr(it) > b(it)) }
        g.c(g.RED, 8).let { assertTrue(r(it) > gr(it) && r(it) > b(it)) }
        g.c(g.GREEN, 8).let { assertTrue(gr(it) > r(it) && gr(it) > b(it)) }
        g.c(g.PURPLE, 8).let { assertTrue(r(it) > gr(it) && b(it) > gr(it)) }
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
        for (slot in listOf(saw16, digiKick)) for (page in pagesOf(slot)) for ((width, height) in listOf(1024 to 768, 1280 to 800)) {
            fun draw(surface: Surface) {
                var now = 0L
                val pane = paneOf(EditorSession(PokeySystem.demo()), surface, Palette.CARTRIDGE, slot, page) { now }
                pane.draw(width, height)
                now = 60_000L
                pane.draw(width, height)
            }
            val direct = RasterSurface(width, height).also { draw(it) }
            val blit = BlitSurface(RasterSurface(width, height)).also { draw(it) }
            assertEquals("${page ?: "Sound"}: one image a frame", 2, blit.blits)
            for (y in 0 until height) for (x in 0 until width) {
                if (direct.image.getRGB(x, y) != blit.inner.image.getRGB(x, y)) throw AssertionError("${page ?: "Sound"} slot $slot ${width}x$height differs at $x,$y")
            }
        }
    }
}
