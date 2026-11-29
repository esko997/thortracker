package org.thortracker.system.vsu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.backend.VsuPlayerImage
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.MenuContext
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.system.tia.TiaCartWords
import org.thortracker.system.vsu.VsuInstrumentView.Page
import org.thortracker.system.vsu.VsuInstrumentView.Row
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
 * The Virtual Boy instrument editor in the Cartridge look: its layout on every device's canvas, its touch targets,
 * that a touch makes the same edit as the same touch (or the same button) on the original screen, that the headset
 * is drawn in the Virtual Boy's four colours only, and that its pictures are what the hardware does.
 */
class VsuCartSoundTest {
    private val auditions = ArrayList<Int>()
    private val auditionLanes = ArrayList<Int>()
    private var releases = 0

    private fun session(): EditorSession = EditorSession(VsuSystem.demo()).also {
        it.onAudition = { lane, _, slot, _ -> auditions += slot; auditionLanes += lane }
        it.onReleaseAudition = { releases++ }
    }

    // Slots of the demo: the presets in order.
    private val lead = 1
    private val flute = 3
    private val bass = 4
    private val swell = 6
    private val vibrato = 8
    private val laser = 9
    private val kick = 10
    private val riser = 11
    private val tom = 12
    private val snare = 14
    private val free = 40

    private val w5 = VsuRules.SWEEP_LANE
    private val noise = VsuRules.NOISE_LANE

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
        palette: Palette = Palette.CARTRIDGE_BASIC, slot: Int = 1, lane: Int = 0,
    ) {
        val state = ViewState(kind = ViewKind.INSTRUMENT, zoom = zoom, instrument = slot).also { it.listenChannel = lane }
        val surface = Counting(width, height)
        var now = 0L
        var frames = 0
        val pane = PaneView(session, state, 2f, surface, { now }, { frames++ }).also { it.palette = palette; it.controllerFocused = true }
        val painter = VsuInstrumentView.cartPainter(pane) as VsuCartSoundPainter
        val px get() = pane.px
        val bottom get() = px.h - Cart.FOOTER
        val panel get() = state.soundPanel("vsu")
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
        fun advanced(page: Page = Page.SOUND, row: Row? = null): Rig {
            panel.advanced = true
            draw()
            state.envelope = page.ordinal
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
        fun sound(): VsuInstrument? = song.vsuInstrument(state.instrument)
        fun rowId(row: Row) = VsuCartSoundPainter.ROW + row.ordinal
        fun field(row: Row) = VsuInstrumentView.rows(state).indexOf(row).also { assertTrue("$row is on the page", it >= 0) }
        fun rows() = VsuInstrumentView.rows(state)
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

    private fun rig(session: EditorSession = session(), width: Int = 1024, height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL,
        palette: Palette = Palette.CARTRIDGE_BASIC, slot: Int = 1, lane: Int = 0) =
        Rig(session, width, height, zoom, palette, slot, lane).also { it.draw() }

    private val displays = listOf(
        Triple(1024, 768, PaneZoom.NORMAL),  // Brick, 341 x 256
        Triple(1280, 800, PaneZoom.NORMAL),  // Deck, 426 x 266
        Triple(1920, 1080, PaneZoom.NORMAL), // Thor top, 480 x 270
        Triple(1240, 1080, PaneZoom.NORMAL), // Thor bottom, 413 x 360
        Triple(1280, 800, PaneZoom.SMALL),   // Deck one step out, 640 x 400
    )

    private fun overlap(a: Rect, b: Rect) = a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    /** (slot, Listen lane): a lead, Wave 5's modulation and sweep, the riser that stops, a noise drum, an empty slot. */
    private val sounds = listOf(lead to 0, vibrato to w5, laser to w5, riser to w5, tom to 2, snare to noise, free to 0, vibrato to 1)

    /** A Wave 5 sweep up with shift 0: from D#3 up every key-on F passes 2047 at the first check. */
    private fun overflow(session: EditorSession, slot: Int = 20): VsuInstrument {
        val ins = VsuInstrument("Overflow", wave = 2, envelope = true, interval = 4, freqMod = VsuFreqMod(on = true, slowClock = true, interval = 3, up = true, shift = 0))
        session.setVsuInstrument(slot, ins, "Fixture")
        return ins
    }

    // ---- layout ------------------------------------------------------------------------------------------------

    @Test
    fun everyTargetHasItsOwnPlaceInsideTheCanvasOnEveryDevice() {
        val s = session()
        for ((w, h, zoom) in displays) for ((slot, lane) in sounds) for (page in listOf<Page?>(null) + Page.entries) {
            val r = Rig(s, w, h, zoom, slot = slot, lane = lane)
            if (page == null) { r.state.instField = 2; r.draw() } else r.advanced(page, Row.LISTEN)
            val where = "${r.px.w}x${r.px.h} slot $slot lane $lane ${page ?: "Sound"}"
            assertEquals("$where draws only rectangles", 0, r.surface.other)
            assertEquals("$where stays inside the pane", 0, r.surface.outside)
            assertEquals("$where draws whole canvas pixels", 0, r.surface.ragged)
            assertTrue("$where draws", r.surface.rects > 200)

            val chrome = listOf(CartSound.TAB, CartSound.TAB + 1, CartSound.NAME, CartSound.PREVIOUS, CartSound.NEXT, CartSound.LISTEN) +
                (0 until r.painter.slotCount).map { CartSound.SLOT + it }
            val lamps = if (r.painter.headset.lampPitch >= VsuCartVisor.LAMP) (0 until VsuPlayerImage.CHANNELS).map { VsuCartSoundPainter.LANE + it } else emptyList()
            val own = when (page) {
                null -> (0 until VsuCartSoundPainter.CONTROLS).map { VsuCartSoundPainter.CONTROL + it } + VsuCartSoundPainter.EYE + VsuCartSoundPainter.SOURCE + lamps
                else -> r.rows().filter { it != Row.SLOT }.map { r.rowId(it) } + Page.entries.indices.map { VsuCartSoundPainter.PAGE + it } + lamps
            }
            val all = chrome + own
            for (id in all) {
                val b = r.box(id)
                assertTrue("$where target $id inside the canvas: $b", b.left >= 0 && b.top >= 0 && b.right <= r.px.w && b.bottom <= r.bottom)
                assertTrue("$where target $id is big enough to touch: $b", b.width() >= 9 && b.height() >= 10)
            }
            for (i in all.indices) for (j in i + 1 until all.size) {
                assertFalse("$where targets ${all[i]} and ${all[j]} overlap", overlap(r.box(all[i]), r.box(all[j])))
            }
            // The chip's own rows lie between the slot strip and the description.
            for (id in own) {
                val b = r.box(id)
                assertTrue("$where target $id in the chip's rows: $b", b.top >= CartSound.STRIP_TOP + CartSound.STRIP_HEIGHT && b.bottom <= r.box(CartSound.LISTEN).top + 2)
            }
            // Every row of the page is on screen at once: the list never has to scroll.
            if (page != null) assertFalse("$where list scrolls", r.painter.settings.scrolling)
        }
    }

    @Test
    fun nothingBreaksOnTheSmallestCanvasTheLookAllows() {
        val s = session()
        overflow(s)
        for ((slot, lane) in sounds + (20 to w5)) for (advanced in listOf(false, true)) {
            val r = Rig(s, 960, 720, slot = slot, lane = lane)
            if (advanced) r.advanced(Page.SOUND, Row.NAME) else r.draw()
            assertEquals(320, r.px.w)
            assertEquals(0, r.surface.outside)
            assertEquals(0, r.surface.ragged)
            if (advanced) for (page in Page.entries) {
                r.state.envelope = page.ordinal
                for (f in r.rows().indices) { r.state.instField = f; r.draw() }
                assertEquals(0, r.surface.outside)
            } else for (f in -1..7) { r.state.instField = f; r.draw(); assertEquals(0, r.surface.outside) }
        }
    }

    @Test
    fun controlsStandInTheOrderTheDPadWalksThem() {
        val s = session()
        for ((w, h, zoom) in displays) for ((slot, lane) in sounds) {
            val r = Rig(s, w, h, zoom, slot = slot, lane = lane)
            r.draw()
            // Sound: Left and Right walk the controls, which stand left to right in one row under the headset.
            val controls = (0 until VsuCartSoundPainter.CONTROLS).map { r.box(VsuCartSoundPainter.CONTROL + it) }
            for (i in 1 until controls.size) {
                assertTrue(controls[i].left >= controls[i - 1].right)
                assertEquals(controls[0].top, controls[i].top)
            }
            assertTrue(r.box(VsuCartSoundPainter.EYE).bottom <= controls[0].top)
            // The lane lamps stand left to right in lane order, as the lane control's chips do.
            if (r.has(VsuCartSoundPainter.LANE)) for (l in 1 until VsuPlayerImage.CHANNELS) {
                assertTrue(r.box(VsuCartSoundPainter.LANE + l).left >= r.box(VsuCartSoundPainter.LANE + l - 1).right)
            }
            // Advanced: Up and Down walk the faces, the slot, then the settings, which stand top to bottom; the page
            // tabs stand left to right in the order the channel buttons step through them.
            for (page in Page.entries) {
                r.advanced(page)
                val rows = r.rows().filter { it != Row.SLOT }.map { r.box(r.rowId(it)) }
                assertTrue(r.box(CartSound.TAB).bottom <= r.box(CartSound.SLOT).top + 1)
                assertTrue(r.box(CartSound.SLOT).bottom <= rows[0].top)
                for (i in 1 until rows.size) assertTrue(rows[i].top >= rows[i - 1].bottom)
                for (i in 1 until Page.entries.size) assertTrue(r.box(VsuCartSoundPainter.PAGE + i).left >= r.box(VsuCartSoundPainter.PAGE + i - 1).right)
                assertTrue(r.box(VsuCartSoundPainter.PAGE).left >= rows[0].right)
            }
        }
    }

    @Test
    fun extraRoomGoesToTheHeadset() {
        val s = session()
        val small = rig(s)
        val large = rig(s, 1280, 800, PaneZoom.SMALL)
        // Sound: the control row keeps its height; the headset above it takes the rest, and its eyes grow.
        assertEquals(small.box(VsuCartSoundPainter.CONTROL).height(), large.box(VsuCartSoundPainter.CONTROL).height())
        assertTrue(large.box(VsuCartSoundPainter.CONTROL).top - small.box(VsuCartSoundPainter.CONTROL).top > 100)
        assertTrue(large.painter.headset.eyeW > small.painter.headset.eyeW + 100)
        assertTrue(large.painter.wave.cellW >= small.painter.wave.cellW + 3)
        assertTrue(large.painter.wave.rows >= small.painter.wave.rows * 2)
        // A tall eye shows the level and the pitch one over the other; a short one shows what the focused control shapes.
        assertEquals(VsuCartSoundPainter.SHOW_NONE, small.painter.rightAlso)
        assertEquals(VsuCartSoundPainter.SHOW_SWEEP, large.painter.rightAlso)
        val tall = rig(s, 1240, 1080)
        assertEquals(VsuCartSoundPainter.SHOW_LEVEL, tall.painter.rightShows)
        assertEquals(VsuCartSoundPainter.SHOW_SWEEP, tall.painter.rightAlso)
        // Advanced: the list stays a list's width; the headset grows both ways, and a wide list shows its controls.
        small.advanced(); large.advanced()
        val row = small.rowId(Row.LEVEL)
        assertTrue(large.box(row).width() - small.box(row).width() <= 80)
        assertTrue(large.painter.headset.w - small.painter.headset.w > 200)
        assertTrue(large.painter.headset.h - small.painter.headset.h > 100)
        assertTrue(large.painter.settings.inline)
        assertFalse(small.painter.settings.inline)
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
            assertTrue("slot $slot shows", slot - 1 in r.painter.slotScroll until r.painter.slotScroll + r.painter.slotCount)
        }
        assertEquals(0, r.painter.slotScroll)
    }

    @Test
    fun everyDescriptionCanBeSetInTheTypefaceAndFitsTwoLinesOnTheSmallestCanvas() {
        val s = session()
        overflow(s)
        // The Brick's canvas, 341 wide, is the smallest a screen is designed for (a narrower one cuts the second line).
        val r = rig(s)
        val chrome = CartSound(r.pane)
        fun check(text: String) {
            assertTrue("\"$text\" is a sentence", text.isNotEmpty() && text.first().isUpperCase() && text.endsWith("."))
            for (ch in text) assertTrue("no glyph for '$ch' in \"$text\"", CartFont.has(ch))
            assertTrue("\"$text\" takes ${chrome.descriptionLines(r.px, text)} lines", chrome.descriptionLines(r.px, text) <= 2)
        }
        val words = VsuCartSoundWords
        for (text in listOf(words.LISTEN, words.PAGE_SOUND, words.PAGE_WAVE5, words.PAGE_PITCH, words.WAVE, words.LEVEL, words.ENVELOPE,
            words.DIRECTION, words.REPEAT, words.AUTO_LENGTH, words.NOISE_TAP, words.FM_ON, words.FM_SWEEP, words.FM_MODULATION, words.FM_REPEAT,
            words.FM_CLOCK, words.FM_INTERVAL, words.FM_DIRECTION, words.FM_SHIFT, words.SWEEP_START, words.SWEEP_END, words.SWEEP_SPEED,
            words.SWEEP_OFF, words.EMPTY_SOUND, words.preset("A+←→")) + VsuPresets.ALL.map {
                words.presetIs(it.name, it.category.label, it.note?.let { n -> VsuSystem.noteName(n) }) + " " + words.presetSteps("A+←→")
            } + listOf(words.wave5Preset("A+←→"), words.interval("123 ms"), words.length("123 ms"),
            words.overflow("D#3", true), words.overflow("B-7", false), CartWords.MODE, CartWords.NAME, CartWords.slot("A"),
            CartWords.emptySlot("A"))) check(text)
        // Every reason a lane ignores a field, and every hint of the Sound face, for every kind of sound on every lane.
        val all = s.song.vsu.instruments.filterNotNull() + VsuInstrument(envelope = false, autoLength = false, freqMod = VsuFreqMod(modulation = true)) +
            VsuInstrument(envelope = true, freqMod = VsuFreqMod(on = true, interval = 2), sweep = VsuSweep(5, 0, 20))
        for (ins in all) for (lane in 0 until VsuPlayerImage.CHANNELS) {
            for (row in Row.entries) VsuInstrumentView.ignored(row, lane, ins)?.let { check(words.ignored(row, lane, it)) }
            for (i in 0 until VsuCartSoundPainter.CONTROLS) check(words.sentence(VsuSoundMacros.hint(i, ins, lane)))
        }
        // And every description the screen itself chooses, row by row and control by control.
        for ((slot, lane) in sounds + (20 to w5)) {
            val q = Rig(s, slot = slot, lane = lane)
            for (f in -1..7) { q.state.instField = f; q.draw(); check(q.painter.sentence) }
            for (page in Page.entries) {
                q.advanced(page)
                for (f in q.rows().indices) { q.state.instField = f; q.draw(); check(q.painter.sentence) }
            }
            // Listen high on every lane: the readouts are at their longest.
            for (lane in 0 until VsuPlayerImage.CHANNELS) {
                q.state.listenChannel = lane; q.state.octave = 7
                q.focus(Row.LISTEN); check(q.painter.sentence)
            }
        }
    }

    // ---- the headset -------------------------------------------------------------------------------------------

    /** A frame drawn into an image the size of a device, read back in canvas pixels. */
    private class Pixels(session: EditorSession, slot: Int, lane: Int, advanced: Boolean = false, page: Page = Page.SOUND, field: Int = 3,
        val width: Int = 1024, val height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL) {
        val surface = RasterSurface(width, height)
        val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = slot, zoom = zoom).also { it.listenChannel = lane }
        val pane = PaneView(session, state, 2f, surface, { 60_000L }, {}).also { it.palette = Palette.CARTRIDGE_BASIC; it.controllerFocused = true }
        val painter = VsuInstrumentView.cartPainter(pane) as VsuCartSoundPainter
        init {
            state.soundPanel("vsu").advanced = advanced
            repeat(2) {
                pane.motion.beginFrame()
                pane.px.begin(width, height, state.zoom, full = false, nowMs = 60_000L)
                pane.controller.normalise()
                state.envelope = page.ordinal
                state.instField = field
                state.listenChannel = lane
                surface.clear()
                painter.draw(pane.px, pane.px.h - Cart.FOOTER)
                pane.px.end()
            }
        }
        fun at(x: Int, y: Int): Int = surface.image.getRGB(pane.px.px(x).toInt() + 1, pane.px.py(y).toInt() + 1)
    }

    @Test
    fun theHeadsetIsDrawnInTheVirtualBoysBlackAndThreeRedsOnly() {
        val reds = setOf(0xFF000000.toInt(), 0xFF550000.toInt(), 0xFFAA0000.toInt(), 0xFFFF0000.toInt())
        // The very colours the Wave screen defines the machine with.
        val look = VsuCartWavePainter.LOOK
        assertEquals(reds, setOf(look.paper, look.fill, look.dim, look.ink))
        assertEquals(reds, setOf(VsuCartRed.BLACK, VsuCartRed.DARK, VsuCartRed.MID, VsuCartRed.BRIGHT))
        val s = session()
        overflow(s)
        for ((w, h, zoom) in displays) for ((slot, lane) in sounds + (20 to w5)) for (face in 0..3) {
            val advanced = face > 0
            val page = if (advanced) Page.entries[face - 1] else Page.SOUND
            for (field in if (advanced) listOf(3, 6) else listOf(4, 6)) {
                val shot = Pixels(s, slot, lane, advanced, page, field, w, h, zoom)
                val v = shot.painter.headset
                val where = "${shot.pane.px.w}x${shot.pane.px.h} slot $slot lane $lane face $face field $field"
                // Everything inside the housing's edge but the nose cut-out, which is the app's own background.
                var seen = HashSet<Int>()
                for (y in v.y + 1 until v.y + v.h - 1) for (x in v.x + 1 until v.x + v.w - 1) {
                    if (x >= v.noseX && x < v.noseX + v.noseW && y >= v.y + v.h - 1 - v.noseH) continue
                    val c = shot.at(x, y)
                    assertTrue("$where pixel $x,$y is ${Integer.toHexString(c)}", c in reds)
                    seen += c
                }
                assertEquals("$where uses all four", reds, seen)
                assertTrue(v.eyeW > 70 && v.eyeH > 80)
            }
        }
    }

    @Test
    fun theLeftEyeIsTheWaveScreensPlotOfWhatIsStored() {
        val s = session()
        // A wave lane: the wave the sound plays, sample by sample, as the Wave screen draws it (a bright top a column).
        val shot = Pixels(s, bass, 0)
        val g = shot.painter.wave
        val wave = s.song.vsu.waves[s.song.vsuInstrument(bass)!!.wave]
        assertEquals(VsuCartSoundPainter.SHOW_WAVE, shot.painter.leftShows)
        for (i in 0 until 32) {
            val top = g.top(wave[i]).coerceIn(g.gridY, g.gridY + g.rows - 2)
            assertEquals("sample $i", VsuCartRed.BRIGHT, shot.at(g.columnOf(i), top))
        }
        // The eyes' plots stand on the same rows, so the two pictures read across.
        assertEquals(g.gridY, shot.painter.plotY)
        assertEquals(g.rows, shot.painter.plotHeight)
        // The Noise lane: the shift register's bits; the Sweep/Mod page with modulation: the song's table.
        assertEquals(VsuCartSoundPainter.SHOW_NOISE, Pixels(s, snare, noise).painter.leftShows)
        val table = Pixels(s, vibrato, w5, advanced = true, page = Page.WAVE5)
        assertEquals(VsuCartSoundPainter.SHOW_TABLE, table.painter.leftShows)
        assertEquals(VsuCartSoundPainter.SHOW_BEND, table.painter.rightShows)
        assertEquals(VsuCartSoundPainter.SHOW_WAVE, Pixels(s, laser, w5, advanced = true, page = Page.WAVE5).painter.leftShows)
    }

    @Test
    fun theRightEyeShowsWhatTheFocusedControlShapes() {
        val s = session()
        val r = rig(s, slot = tom, lane = 2)
        for (f in listOf(2, 3, 4, 5, 7)) { r.state.instField = f; r.draw(); assertEquals("field $f", VsuCartSoundPainter.SHOW_LEVEL, r.painter.rightShows) }
        r.state.instField = 6; r.draw()
        assertEquals("Motion on a wave lane is the player's sweep", VsuCartSoundPainter.SHOW_SWEEP, r.painter.rightShows)
        val w = rig(s, slot = laser, lane = w5)
        w.state.instField = 6; w.draw()
        assertEquals("Motion on Wave 5 with its hardware running is the hardware's bend", VsuCartSoundPainter.SHOW_BEND, w.painter.rightShows)
        // Touching the right eye focuses the control whose picture it is.
        w.state.instField = 3; w.draw()
        w.tap(VsuCartSoundPainter.EYE)
        assertEquals(4, w.state.instField)
        w.state.instField = 6; w.draw()
        w.tap(VsuCartSoundPainter.EYE)
        assertEquals(6, w.state.instField)
        w.tap(VsuCartSoundPainter.SOURCE)
        assertEquals(3, w.state.instField)
    }

    @Test
    fun theLevelIsTheHardwareEnvelopeFrameByFrameWithTheLengthsStop() {
        val levels = VsuCartLevels()
        for (ins in VsuPresets.ALL.map { it.instrument } + VsuInstrument(level = 3, envelope = true, grow = true, repeat = true, interval = 0) +
            VsuInstrument(level = 9, envelope = true, repeat = true, interval = 2, autoLength = true, length = 31)) {
            levels.set(ins)
            // The Sound face's classic contour picture reads the same envelope.
            var ms = 0.0
            while (ms < 1000.0) {
                val expected = VsuSoundMacros.envelopeLevel(ins, ms.toFloat())
                val stopped = ins.autoLength && ms >= (ins.length + 1) * VsuPlayerImage.LENGTH_UNIT_MS
                assertEquals("${ins.name} at $ms ms", if (stopped) -1 else expected, levels.at(ms))
                ms += 7.0
            }
            assertEquals(if (ins.autoLength && (ins.length + 1) * 3.84 < 1000) (ins.length + 1) * 3.84 else -1.0, levels.stopMs, 1e-9)
        }
        // A sound that decays to 0 without repeating is over when it reaches 0; a held one never is.
        levels.set(VsuInstrument(level = 4, envelope = true, interval = 1))
        assertEquals((4 * 2 * VsuPlayerImage.ENVELOPE_UNIT_MS).toLong(), levels.endsMs)
        levels.set(VsuInstrument(level = 12))
        assertEquals(Long.MAX_VALUE, levels.endsMs)
    }

    @Test
    fun theBendIsTheFrequencyTheHardwareReachesAndStopsWhereTheSweepOverflows() {
        val s = session()
        val bend = VsuCartBend()
        // The riser sweeps up by a sixteenth every 53.76 ms until F passes 2047: the stop is where that happens.
        val riser = s.song.vsuInstrument(riser)!!
        assertTrue(bend.set(riser.freqMod, 48, s.song.vsu.modulation))
        assertFalse("worked out once", bend.set(riser.freqMod, 48, s.song.vsu.modulation))
        var f = VsuPitch.register(w5, 64 * 48)
        var t = 0.0
        while (true) {
            t += 7 * VsuPlayerImage.SWEEP_SLOW_MS
            f += f shr 4
            if (VsuPitch.sweepStops(f, 4)) break
        }
        assertTrue(bend.stoppedAt > 0)
        assertEquals(t, bend.stoppedAt, 1e-9)
        assertTrue("the pitch rises", bend.semis[bend.count - 1] > 6)
        // A sweep down never stops; it falls.
        val laser = s.song.vsuInstrument(laser)!!
        bend.set(laser.freqMod, 84, s.song.vsu.modulation)
        assertEquals(-1.0, bend.stoppedAt, 0.0)
        assertTrue(bend.semis[bend.count - 1] < -12)
        // Modulation adds the table to F: the steps follow it, and the line comes back to the note's own pitch.
        val vib = s.song.vsuInstrument(vibrato)!!
        bend.set(vib.freqMod, 57, s.song.vsu.modulation)
        val f0 = VsuPitch.register(w5, 64 * 57)
        for (i in 1 until bend.count) {
            val expected = 12.0 * kotlin.math.ln((2048.0 - f0) / (2048.0 - ((f0 + s.song.vsu.modulation[(i - 1) % 32]) and 0x7FF))) / kotlin.math.ln(2.0)
            assertEquals(expected, bend.semis[i], 1e-9)
        }
        // Sweeping up from a note whose F already passes 2047 with the shift: silent at once, even with the unit off.
        val off = VsuFreqMod(on = false, up = true, shift = 0)
        bend.set(off, 72, s.song.vsu.modulation)
        assertTrue(bend.stopsNow)
        assertEquals(VsuInstrumentView.overflowText(VsuInstrument(freqMod = off))!!.contains("stop at once"), true)
    }

    @Test
    fun wave5sHazardsAndTheLanesItIgnoresCannotBeMissed() {
        val s = session()
        overflow(s)
        // On Wave 5 the overflow silences the note: the level eye says so on the Sound face.
        val r = rig(s, slot = 20, lane = w5)
        r.state.octave = 6; r.state.instField = 4; r.draw()
        assertTrue(r.painter.warning, r.painter.warning.startsWith("SILENT"))
        // A Wave 5 sound's Motion heard on another lane: its hardware picture is dark and the eye says only Wave 5 has it.
        val m = rig(s, slot = vibrato, lane = 1)
        m.state.instField = 6; m.draw()
        assertEquals(VsuCartSoundPainter.SHOW_BEND, m.painter.rightShows)
        assertEquals("WAVE 5 ONLY", m.painter.warning)
        m.state.instField = 4; m.draw()
        assertEquals("", m.painter.warning)
        m.state.listenChannel = w5; m.state.instField = 6; m.draw()
        assertEquals(VsuCartSoundPainter.SHOW_BEND, m.painter.rightShows)
        assertEquals("", m.painter.warning)
        // The Sweep/Mod page on another lane: the picture is dark and the eye says only Wave 5 has it.
        val a = rig(s, slot = laser, lane = 1).advanced(Page.WAVE5, Row.FM_INTERVAL)
        assertEquals("WAVE 5 ONLY", a.painter.warning)
        a.state.listenChannel = w5; a.draw()
        assertEquals("", a.painter.warning)
        // A setting the lane ignores: its eye names the reason, the description gives it in full.
        val d = rig(s, slot = flute).advanced(Page.SOUND, Row.DIRECTION)
        assertEquals("ENVELOPE IS OFF", d.painter.warning)
        val n = rig(s, slot = snare, lane = 0).advanced(Page.SOUND, Row.NOISE_TAP)
        assertEquals("NOISE LANE ONLY", n.painter.warning)
        val wave = rig(s, slot = snare, lane = noise).advanced(Page.SOUND, Row.WAVE)
        assertEquals("NOISE PLAYS NO WAVE", wave.painter.warning)
    }

    // ---- touch -------------------------------------------------------------------------------------------------

    @Test
    fun pageTabsSwitchFacesWithoutTouchingThePatch() {
        val s = session()
        val r = rig(s)
        val before = s.song
        r.tap(CartSound.TAB + 1)
        assertTrue(r.panel.advanced)
        assertTrue(r.has(r.rowId(Row.LEVEL)))
        r.tap(CartSound.TAB)
        assertFalse(r.panel.advanced)
        assertTrue(r.has(VsuCartSoundPainter.CONTROL))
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
        r.advanced(Page.SOUND, Row.LEVEL)
        r.tap(CartSound.SLOT + 6)
        assertEquals(7, r.state.instrument)
        assertEquals(0, r.state.instField)
        assertEquals(7, s.selection.instrument)
        r.focus(Row.LEVEL)
        r.tap(CartSound.NEXT)
        assertEquals(8, r.state.instrument)
        assertEquals(Row.LEVEL, r.rows()[r.state.instField])
        assertFalse(s.canUndo)
    }

    /** A frontend that keeps the popups' requests instead of showing them. */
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
        val s = session()
        val menus = Menus()
        s.onMenuRequest = { build -> build(menus) }
        val r = rig(s)
        val before = s.song
        r.tap(CartSound.NAME)
        assertEquals(1, r.state.instField)
        assertEquals("Sound name", menus.title)
        assertEquals(before.vsuInstrument(1)!!.name, menus.initial)
        menus.accept!!("Renamed")
        assertEquals("Renamed", s.song.vsuInstrument(1)!!.name)
        assertEquals("Rename sound", s.undoLabel)
        s.undo()
        assertSame(before, s.song)

        menus.accept = null
        r.advanced(Page.SOUND, Row.LEVEL)
        r.tap(CartSound.NAME)
        assertEquals(r.field(Row.NAME), r.state.instField)
        assertNull("Advanced edits the name in place", menus.accept)
        r.focus(Row.WAVE)
        r.tap(r.rowId(Row.NAME))
        assertEquals(r.field(Row.NAME), r.state.instField)
        assertSame(before, s.song)
    }

    @Test
    fun soundControlsMakeTheSameEditAsTheOriginalScreenAndUndoAsOneStep() {
        for ((slot, lane) in sounds.filter { it.first != free }) for (control in 1 until VsuCartSoundPainter.CONTROLS) {
            val s = session()
            val probe = rig(s, slot = slot, lane = lane)
            val old = probe.sound()!!
            if (VsuSoundMacros.reason(control, old, lane) != null) continue
            for (k in 0 until probe.painter.choices(control)) {
                val r = rig(s, slot = slot, lane = lane)
                val before = s.song
                val x = r.painter.choiceX(control, k)
                val y = r.painter.choiceY(control, k)
                val value = r.painter.choiceAt(control, x, y)
                assertEquals(k, value)
                val expected = VsuSoundMacros.apply(control, old, value, lane)
                r.tap(x, y)
                val where = "slot $slot lane $lane control $control choice $k"
                assertEquals(where, control + 2, r.state.instField)
                assertEquals(where, expected, r.sound())
                if (expected != old) {
                    assertEquals(where, "Set ${VsuSoundMacros.title(control, lane)}", s.undoLabel)
                    s.undo()
                }
                assertSame(where, before, s.song)
            }
        }
    }

    @Test
    fun theLaneIsChosenOutrightByItsChipsAndItsLampsWithoutTouchingThePatch() {
        val s = session()
        val r = rig(s, slot = lead)
        val before = s.song
        for (k in listOf(2, 5, 4, 0, 1)) {
            r.tap(r.painter.choiceX(0, k), r.painter.choiceY(0, k))
            assertEquals(k, r.state.listenChannel)
            assertEquals(2, r.state.instField)
            assertEquals(lead, s.selection.instrument)
        }
        for (k in listOf(3, 5, 0)) {
            r.tap(VsuCartSoundPainter.LANE + k)
            assertEquals(k, r.state.listenChannel)
        }
        // Advanced: the lamps and the Listen row's chips move Listen as the Listen row does.
        r.advanced(Page.SOUND, Row.LISTEN)
        r.tap(VsuCartSoundPainter.LANE + 4)
        assertEquals(4, r.state.listenChannel)
        r.tap(r.controlX(Row.LISTEN, 2), r.controlY(Row.LISTEN))
        assertEquals(2, r.state.listenChannel)
        assertSame(before, s.song)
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
        assertEquals(3, VsuSoundMacros.value(2, r.sound()!!, 0))
        assertTrue("each change is heard", auditions.size >= heard + 2)
        assertNull(r.panel.cancelTouch)
        s.undo()
        assertSame(before, s.song)
        // Sliding back to where the drag began restores the sound exactly, as the original's drag does.
        val level = s.song.vsuInstrument(bass)!!.level
        val lx = r.painter.choiceX(5, level)
        val ly = r.painter.choiceY(5, 0)
        assertTrue(r.down(lx, ly)); r.painter.move(lx - 20, ly); r.painter.move(lx, ly); r.painter.up(lx, ly)
        assertEquals(before.vsuInstrument(bass), r.sound())
    }

    @Test
    fun aControlTheSoundDoesNotOfferOnlyFocusesAndAnEmptySlotIsMadeByTheFirstTouch() {
        val s = session()
        // Wave 5 running its modulation and the player's sweep at once: Motion is Advanced's to edit.
        s.setVsuInstrument(21, VsuInstrument("Both", freqMod = VsuFreqMod(on = true, modulation = true, interval = 6), sweep = VsuSweep(12, 0, 16)), "t")
        val r = rig(s, slot = 21, lane = w5)
        val before = s.song
        assertNotNull(VsuSoundMacros.reason(4, r.sound()!!, w5))
        r.tap(r.painter.choiceX(4, 1), r.painter.choiceY(4, 1))
        assertEquals(6, r.state.instField)
        assertSame(before, s.song)
        // An empty slot shows the sound it would get; the first touch on a control makes it.
        val e = rig(s, slot = free)
        assertNull(e.sound())
        assertEquals(VsuCartSoundWords.EMPTY_SOUND, e.painter.sentence)
        e.tap(e.painter.choiceX(2, 1), e.painter.choiceY(2, 1))
        assertEquals(VsuSoundMacros.apply(2, defaultVsuInstrument(free), 1, 0), e.sound())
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
        s.setVsuInstrument(bass, VsuInstrument(name = "Other"), "Replaced")
        val replaced = s.song
        r.painter.move(r.painter.choiceX(2, 3), y)
        assertSame(replaced, s.song)
        assertNull(r.panel.cancelTouch)
        r.painter.up(0, 0)
    }

    /** What the controller does when Edit is held on [row] and [actions] are tapped, on a copy of [from]'s song. */
    private fun controller(from: EditorSession, slot: Int, lane: Int, page: Page, row: Row, vararg actions: Action): EditorSession {
        val s = EditorSession(from.song)
        val v = ViewController(s, ViewState(kind = ViewKind.INSTRUMENT, instrument = slot))
        v.state.soundPanel("vsu").advanced = true
        v.state.listenChannel = lane
        v.normalise()
        v.state.envelope = page.ordinal
        v.state.instField = VsuInstrumentView.rows(v.state).indexOf(row)
        v.press(Action.EDIT)
        for (a in actions) { v.press(a); v.release(a) }
        v.release(Action.EDIT)
        return s
    }

    @Test
    fun advancedRowsFocusOnATouchAndTheirChipsMakeTheControllersEdits() {
        val s = session()
        val r = rig(s, slot = lead).advanced(Page.SOUND, Row.LEVEL)
        val before = s.song
        // A touch on a row's label only moves the cursor there.
        for (page in Page.entries) {
            r.state.envelope = page.ordinal; r.draw()
            for (row in r.rows().filter { it != Row.SLOT }) {
                val b = r.box(r.rowId(row))
                r.tap(b.left.toInt() + 14, b.top.toInt() + 4)
                assertEquals("$row", r.field(row), r.state.instField)
            }
        }
        assertSame(before, s.song)
        // A switch's chip is the controller's switch; a list's chip steps as far as the controller would.
        val cases = listOf(
            Triple(Page.SOUND, Row.ENVELOPE, 0), Triple(Page.SOUND, Row.DIRECTION, 1), Triple(Page.SOUND, Row.REPEAT, 1),
            Triple(Page.SOUND, Row.AUTO_LENGTH, 1), Triple(Page.SOUND, Row.WAVE, 1), Triple(Page.SOUND, Row.WAVE, 4),
            Triple(Page.SOUND, Row.NOISE_TAP, 6), Triple(Page.WAVE5, Row.FM_ON, 1), Triple(Page.WAVE5, Row.FM_FUNCTION, 1),
            Triple(Page.WAVE5, Row.FM_REPEAT, 1), Triple(Page.WAVE5, Row.FM_CLOCK, 1), Triple(Page.WAVE5, Row.FM_DIRECTION, 1),
        )
        for ((page, row, choice) in cases) {
            val q = rig(s, slot = lead, lane = w5).advanced(page, row)
            val start = s.song
            q.tap(q.controlX(row, choice), q.controlY(row))
            val old = start.vsuInstrument(lead)!!
            val steps = when (row) {
                Row.WAVE -> choice - old.wave
                Row.NOISE_TAP -> choice - old.noiseTap
                else -> 1
            }
            val right = if (steps > 0) Array(steps) { Action.RIGHT } else Array(-steps) { Action.LEFT }
            val expected = controller(EditorSession(start), lead, w5, page, row, *right)
            assertEquals("$row choice $choice", expected.song.vsuInstrument(lead), q.sound())
            assertEquals("$row", "Set ${row.label.lowercase()}", s.undoLabel)
            if (expected.message != null) assertEquals("$row status", expected.message, s.message)
            s.undo()
            assertSame(start, s.song)
        }
        // A row of an empty slot only focuses.
        val e = rig(s, slot = free).advanced(Page.SOUND, Row.ENVELOPE)
        val b = e.box(e.rowId(Row.ENVELOPE))
        e.tap(b.right.toInt() - 10, b.top.toInt() + 4)
        assertNull(e.sound())
    }

    @Test
    fun aSliderDragIsOneUndoStepHeardWhileListenIsHeldAndASettingTheLaneIgnoresStillTakesIt() {
        val s = session()
        val r = rig(s, slot = lead).advanced(Page.SOUND, Row.LEVEL)
        val before = s.song
        val y = r.controlY(Row.LEVEL)
        r.pane.controller.press(Action.AUDITION)
        val heard = auditions.size
        assertTrue(r.down(r.controlX(Row.LEVEL, 15), y))
        r.painter.move(r.controlX(Row.LEVEL, 9), y)
        r.painter.move(r.controlX(Row.LEVEL, 4), y)
        r.painter.up(r.controlX(Row.LEVEL, 4), y)
        r.pane.controller.release(Action.AUDITION)
        assertEquals(4, r.sound()!!.level)
        assertTrue(auditions.size >= heard + 2)
        assertEquals("Set level", s.undoLabel)
        s.undo()
        assertSame(before, s.song)
        // Length is ignored while auto length is off, but setting it switches auto length on, as the controller's does.
        r.focus(Row.LENGTH)
        assertFalse(r.sound()!!.autoLength)
        val ly = r.controlY(Row.LENGTH)
        r.tap(r.controlX(Row.LENGTH, 7), ly)
        val expected = controller(EditorSession(before), lead, 0, Page.SOUND, Row.LENGTH, *Array(7) { Action.RIGHT })
        assertEquals(expected.song.vsuInstrument(lead), r.sound())
        assertTrue(r.sound()!!.autoLength)
        s.undo()
        // Sweep start on a sweep without speed gives it one, as the controller's does.
        r.advanced(Page.PITCH, Row.SWEEP_START)
        val sy = r.controlY(Row.SWEEP_START)
        val (sx, start) = r.near(Row.SWEEP_START, 12)
        r.tap(sx, sy)
        assertEquals(start, r.sound()!!.sweep.start)
        assertTrue(r.sound()!!.sweep.active)
        s.undo()
        assertSame(before, s.song)
    }

    @Test
    fun thePageTabsShowTheirPagesKeepingTheCursorOnTheSameKindOfRow() {
        val s = session()
        val r = rig(s, slot = laser, lane = w5).advanced(Page.SOUND, Row.NAME)
        r.tap(VsuCartSoundPainter.PAGE + 1)
        assertEquals(Page.WAVE5.ordinal, r.state.envelope)
        assertEquals(Row.NAME, r.rows()[r.state.instField])
        r.tap(VsuCartSoundPainter.PAGE + 2)
        assertEquals(Page.PITCH.ordinal, r.state.envelope)
        r.focus(Row.SWEEP_END)
        r.tap(VsuCartSoundPainter.PAGE)
        assertEquals(Page.SOUND.ordinal, r.state.envelope)
        assertEquals(Row.PAGE, r.rows()[r.state.instField])
    }

    @Test
    fun listenButtonHoldsTheAuditionForAsLongAsItIsTouched() {
        val s = session()
        val r = rig(s, slot = riser, lane = w5)
        val heard = auditions.size
        assertTrue(r.down(r.cx(CartSound.LISTEN), r.cy(CartSound.LISTEN)))
        assertTrue(r.pane.controller.auditionHeld)
        assertEquals(heard + 1, auditions.size)
        assertEquals(riser, auditions.last())
        assertEquals(w5, auditionLanes.last())
        val released = releases
        r.painter.up(0, 0)
        assertFalse(r.pane.controller.auditionHeld)
        assertEquals(released + 1, releases)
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
        val basic = rig(s)
        basic.frames = 0
        basic.state.instrument = 3; basic.state.instField = 3; basic.draw()
        s.editVsuInstrument(3, "t") { it.copy(wave = 2) }; basic.draw()
        basic.pane.controller.press(Action.AUDITION); basic.draw(); basic.now += 100; basic.draw()
        basic.pane.controller.release(Action.AUDITION)
        basic.advanced(Page.WAVE5, Row.FM_ON)
        s.editVsuInstrument(3, "t") { it.copy(level = 3) }; basic.draw()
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
        s.editVsuInstrument(4, "t") { it.copy(wave = 4) }; full.draw() // value flash
        assertTrue(full.frames > 0)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals(0, full.frames)
        // While a heard note lasts the eyes follow it through their second; then they rest, even if it is still held.
        full.pane.controller.press(Action.AUDITION); full.draw()
        full.now += 200; full.frames = 0; full.draw()
        assertTrue("a heard note is followed", full.frames > 0)
        full.now += 2_000; full.frames = 0; full.draw()
        assertEquals("and the eyes rest after their window", 0, full.frames)
        full.pane.controller.release(Action.AUDITION)
        // A note stopped by its length is over at its stop.
        s.setVsuInstrument(4, VsuInstrument("Short", autoLength = true, length = 5), "t")
        full.now += 1_000; full.draw()
        full.now += 1_000; full.draw()
        full.pane.controller.press(Action.AUDITION); full.draw()
        full.now += 100; full.frames = 0; full.draw()
        assertEquals("a note the length has stopped leaves the eyes still", 0, full.frames)
        full.pane.controller.release(Action.AUDITION)
    }

    @Test
    fun fullAtRestDrawsThePixelsOfBasic() {
        for ((slot, lane) in sounds) for (page in listOf(-1, 0, 1, 2)) {
            fun draw(palette: Palette): RasterSurface {
                val surface = RasterSurface(1024, 768)
                var now = 0L
                val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = slot)
                state.listenChannel = lane
                if (page >= 0) { state.soundPanel("vsu").advanced = true; state.envelope = page; state.instField = 4 }
                val pane = PaneView(EditorSession(VsuSystem.demo()), state, 1f, surface, { now }, {})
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
                if (full.image.getRGB(x, y) != basic.image.getRGB(x, y)) throw AssertionError("slot $slot lane $lane page $page differs at $x,$y")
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
    fun aWholePaneIsDrawnInTheCartridgeLookWithNoPlatformTextAndOtherThemesKeepTheOriginal() {
        for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) for (advanced in listOf(false, true)) {
            val surface = Fills()
            val state = ViewState(kind = ViewKind.INSTRUMENT)
            state.soundPanel("vsu").advanced = advanced
            val pane = PaneView(EditorSession(VsuSystem.blank()), state, 1f, surface, { 0L }, {})
            pane.palette = palette
            pane.draw(1024, 768)
            assertEquals(palette.BG, surface.colours.first())
            assertTrue(surface.colours.contains(palette.TEXT))
            assertEquals("${palette.id}: no platform text", 0, surface.texts)
            assertTrue(surface.colours.contains(VsuCartRed.BRIGHT))
        }
        val surface = Fills()
        val pane = PaneView(EditorSession(VsuSystem.blank()), ViewState(kind = ViewKind.INSTRUMENT), 1f, surface, { 0L }, {})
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
        for ((slot, lane) in listOf(lead to 0, riser to w5, snare to noise)) for (page in listOf(-1, 0, 1, 2)) for ((width, height) in listOf(1024 to 768, 1240 to 1080)) {
            fun draw(surface: Surface) {
                var now = 0L
                val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = slot)
                state.listenChannel = lane
                if (page >= 0) { state.soundPanel("vsu").advanced = true; state.envelope = page; state.instField = 3 }
                val pane = PaneView(EditorSession(VsuSystem.demo()), state, 1f, surface, { now }, {})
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
