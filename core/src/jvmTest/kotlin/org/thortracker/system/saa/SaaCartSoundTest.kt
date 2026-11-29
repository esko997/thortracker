package org.thortracker.system.saa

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
import org.thortracker.system.nes.NesEnvelope
import org.thortracker.system.saa.SaaInstrumentView.Row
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
 * The SAA1099 instrument editor in the Cartridge look: its layout on every device's canvas for both machines, its
 * touch targets, and that a touch makes the same edit as the same touch (or the same button) on the original screen.
 */
class SaaCartSoundTest {
    private val sam = EditorSession(SamCoupeSystem.demo())
    private val cms = EditorSession(CmsSystem.demo())
    private val auditions = ArrayList<Int>()
    private var releases = 0

    init {
        for (s in listOf(sam, cms)) {
            s.onAudition = { _, _, slot, _ -> auditions += slot }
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
        val width: Int = 1024, val height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL, palette: Palette = Palette.CARTRIDGE_BASIC,
        slot: Int = 1, val session: EditorSession = sam, lane: Int = 0,
    ) {
        val state = ViewState(kind = ViewKind.INSTRUMENT, zoom = zoom, instrument = slot, listenChannel = lane)
        val surface = Counting(width, height)
        var now = 0L
        var frames = 0
        val pane = PaneView(session, state, 2f, surface, { now }, { frames++ }).also { it.palette = palette; it.controllerFocused = true }
        val painter = SaaInstrumentView.cartPainter(pane) as SaaCartSoundPainter
        val px get() = pane.px
        val bottom get() = px.h - Cart.FOOTER
        val panel get() = state.soundPanel("saa")
        val lanes get() = session.song.saa.variant.channels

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
        fun advanced(page: SaaEnvelopeKind = SaaEnvelopeKind.VOLUME, row: Row? = null): Rig {
            panel.advanced = true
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
        fun sound(): SaaInstrument? = session.song.saaInstrument(state.instrument)
        fun rowId(row: Row) = SaaCartSoundPainter.ROW + row.ordinal
        fun field(row: Row) = SaaInstrumentView.rows(session.song, state).indexOf(row).also { assertTrue("$row is a row here", it >= 0) }
        fun row() = SaaInstrumentView.row(session.song, state)

        /** The centre of choice [k] of Sound control [control], laid out as the painter lays it out. */
        fun chip(control: Int, k: Int): Pair<Int, Int> {
            val b = box(SaaCartSoundPainter.CONTROL + control)
            val pitch = (b.width().toInt() - 13) / (SaaSoundControl.entries[control].maximum + 1)
            return (b.left.toInt() + 10 + k * pitch + pitch / 2) to (b.top.toInt() + 32)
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
            for (y in b.top.toInt() until b.bottom.toInt()) for (x in b.left.toInt() until b.right.toInt() step 3) {
                if (painter.settings.controlAt(row.ordinal, x, y) && painter.settings.controlAt(row.ordinal, x, y + 3)) return y + 3
            }
            throw AssertionError("$row shows no control")
        }
    }

    private fun rig(width: Int = 1024, height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL, palette: Palette = Palette.CARTRIDGE_BASIC, slot: Int = 1, session: EditorSession = sam, lane: Int = 0) =
        Rig(width, height, zoom, palette, slot, session, lane).also { it.draw() }

    private val displays = listOf(
        Triple(1024, 768, PaneZoom.NORMAL),  // Brick, 341 x 256
        Triple(1280, 800, PaneZoom.NORMAL),  // Deck, 426 x 266
        Triple(1920, 1080, PaneZoom.NORMAL), // Thor top, 480 x 270
        Triple(1240, 1080, PaneZoom.NORMAL), // Thor bottom, 413 x 360
        Triple(1280, 800, PaneZoom.SMALL),   // Deck one step out, 640 x 400
    )

    private val pages = SaaEnvelopeKind.entries

    private fun overlap(a: Rect, b: Rect) = a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    private fun env(vararg values: Int, loop: Int = -1, release: Int = -1) = NesEnvelope(values.toList(), loop, release)

    /** A sound with a loop, a release and every envelope in use, in slot 20: without a hardware envelope unless [envelope] is given. */
    private fun custom(session: EditorSession = sam, slot: Int = 20, envelope: SaaHardwareEnvelope? = null): SaaInstrument {
        val ins = SaaInstrument(
            name = "Fixture", noise = 1, panLeft = 9, panRight = 13, volume = env(15, 13, 11, 9, 8, 9, 10, 9, 8, 6, 4, 2, 0, loop = 4, release = 9),
            arpeggio = env(0, 0, 4, 4, 7, 7, 12, 12, -5, -5, loop = 2), pitch = env(0, 6, 12, 24, 40, 24, 12, 0, -12, -40),
            mixer = env(3, 3, 2, 1, 1, 0, loop = 3), envelope = envelope,
        )
        session.setSaaInstrument(slot, ins, "Fixture")
        return ins
    }

    // ---- layout ------------------------------------------------------------------------------------------------

    @Test
    fun everyTargetHasItsOwnPlaceInsideTheCanvasOnEveryDevice() {
        // Slot 12 has a hardware envelope (the longest list), slot 1 has none.
        val faces = listOf<Row?>(null, Row.PAN_LEFT, Row.STEPS)
        for (session in listOf(sam, cms)) for ((w, h, zoom) in displays) for (slot in listOf(1, 12)) for (face in faces) for (page in if (face == null) listOf(pages[0]) else pages) {
            val r = Rig(w, h, zoom, slot = slot, session = session, lane = 2)
            if (face == null) { r.state.instField = 2; r.draw() } else r.advanced(page, face)
            val where = "${session.song.saa.variant} ${r.px.w}x${r.px.h} slot $slot ${face ?: "Sound"} $page"
            assertEquals("$where draws only rectangles", 0, r.surface.other)
            assertEquals("$where stays inside the pane", 0, r.surface.outside)
            assertEquals("$where draws whole canvas pixels", 0, r.surface.ragged)
            assertTrue("$where draws", r.surface.rects > 200)

            val chrome = listOf(CartSound.TAB, CartSound.TAB + 1, CartSound.NAME, CartSound.PREVIOUS, CartSound.NEXT, CartSound.LISTEN) +
                (0 until r.painter.slotCount).map { CartSound.SLOT + it }
            val laneIds = if (r.painter.stageShown) (0 until r.lanes).map { SaaCartSoundPainter.LANE + it } else emptyList()
            val own = when (face) {
                null -> (0 until SaaCartSoundPainter.CONTROLS).map { SaaCartSoundPainter.CONTROL + it }
                else -> SaaInstrumentView.rows(session.song, r.state).filter { it != Row.SLOT && r.painter.settings.shown(it.ordinal) }.map { r.rowId(it) } +
                    pages.map { SaaCartSoundPainter.PAGE + it.ordinal } + if (r.painter.plotShown) listOf(SaaCartSoundPainter.PLOT) else emptyList()
            } + laneIds
            val all = chrome + own
            for (id in all) {
                val b = r.box(id)
                assertTrue("$where target $id inside the canvas: $b", b.left >= 0 && b.top >= 0 && b.right <= r.px.w && b.bottom <= r.bottom)
                val tall = if (id in laneIds) 9 else 11
                assertTrue("$where target $id is big enough to touch: $b", b.width() >= 12 && b.height() >= tall)
            }
            for (i in all.indices) for (j in i + 1 until all.size) {
                assertFalse("$where targets ${all[i]} and ${all[j]} overlap", overlap(r.box(all[i]), r.box(all[j])))
            }
            // The chip's own rows lie between the slot strip and the description.
            for (id in own) {
                val b = r.box(id)
                assertTrue("$where target $id in the chip's rows: $b", b.top >= CartSound.STRIP_TOP + CartSound.STRIP_HEIGHT && b.bottom <= r.box(CartSound.LISTEN).top + 2)
            }
            if (face == null) {
                assertTrue("$where shows the stage", r.painter.stageShown)
                assertTrue("$where shows the whole ribbon", r.painter.display.ribbonHeight >= 64 && r.painter.display.unit >= 3)
            } else {
                // The cursor's own row is always on screen, and the display shows what it is on.
                assertTrue("$where shows the cursor's row", r.painter.settings.shown(face.ordinal))
                assertTrue("$where shows the stage", r.painter.stageShown || face == Row.STEPS)
                assertTrue("$where shows the steps", r.painter.plotShown || face == Row.PAN_LEFT)
                // Without a hardware envelope every row is on screen at once.
                if (slot == 1) assertFalse("$where list scrolls", r.painter.settings.scrolling)
            }
        }
    }

    @Test
    fun controlsStandInTheOrderTheDPadWalksThem() {
        for ((w, h, zoom) in displays) {
            val r = Rig(w, h, zoom, slot = 12, lane = 2)
            r.draw()
            // Sound: Left and Right walk the controls, which stand left to right in one row; the last, the lane, is
            // the rack at the right end of the stage above them.
            val controls = (0 until SaaCartSoundPainter.CONTROLS).map { r.box(SaaCartSoundPainter.CONTROL + it) }
            for (i in 1 until controls.size) {
                assertTrue(controls[i].left >= controls[i - 1].right)
                assertEquals(controls[0].top, controls[i].top)
            }
            val rack = r.box(SaaCartSoundPainter.LANE)
            assertTrue(rack.bottom <= controls[0].top)
            assertTrue("the rack is at the right end", rack.left > r.px.w / 2)
            // The lanes of a chip stand top to bottom.
            for (i in 1 until 6) assertTrue(r.box(SaaCartSoundPainter.LANE + i).top >= r.box(SaaCartSoundPainter.LANE + i - 1).bottom)
            // Advanced: Up and Down walk the faces, the slot, then the settings, which stand top to bottom.
            for (page in pages) {
                r.advanced(page)
                val rows = SaaInstrumentView.rows(sam.song, r.state).filter { it != Row.SLOT && r.painter.settings.shown(it.ordinal) }.map { r.box(r.rowId(it)) }
                assertTrue(r.box(CartSound.TAB).bottom <= r.box(CartSound.SLOT).top + 1)
                assertTrue(r.box(CartSound.SLOT).bottom <= rows[0].top)
                for (i in 1 until rows.size) assertTrue(rows[i].top >= rows[i - 1].bottom)
                // The display stands to the right of the list.
                assertTrue(r.box(SaaCartSoundPainter.PAGE).left >= rows[0].right)
            }
            r.advanced(SaaEnvelopeKind.VOLUME, Row.STEPS)
            assertTrue(r.painter.steps.columnOf(1) > r.painter.steps.columnOf(0))
        }
    }

    @Test
    fun extraRoomGoesToTheDisplay() {
        val small = rig(slot = 12, lane = 2)
        val large = rig(1280, 800, PaneZoom.SMALL, slot = 12, lane = 2)
        // Sound: the control row keeps its height; the stage above it takes the rest, and the ribbon grows both ways.
        assertEquals(small.box(SaaCartSoundPainter.CONTROL).height(), large.box(SaaCartSoundPainter.CONTROL).height())
        assertTrue(large.box(SaaCartSoundPainter.CONTROL).top - small.box(SaaCartSoundPainter.CONTROL).top > 100)
        assertTrue(large.painter.display.unit > small.painter.display.unit)
        assertTrue(large.painter.display.ribbonHeight - small.painter.display.ribbonHeight > 100)
        assertTrue(small.painter.display.voiceShown && large.painter.display.voiceShown)
        assertTrue(large.painter.display.rackWide)
        // Advanced: the smallest canvas shows the stage or the steps, whichever the cursor is on; a tall one both.
        small.advanced(SaaEnvelopeKind.VOLUME, Row.SHAPE); large.advanced(SaaEnvelopeKind.VOLUME, Row.SHAPE)
        assertTrue(small.painter.stageShown && !small.painter.plotShown)
        assertTrue(large.painter.stageShown && large.painter.plotShown)
        small.advanced(SaaEnvelopeKind.VOLUME, Row.LOOP)
        assertTrue(!small.painter.stageShown && small.painter.plotShown)
        val tall = rig(1240, 1080, slot = 12, lane = 2).advanced(SaaEnvelopeKind.VOLUME, Row.LOOP)
        assertTrue(tall.painter.stageShown && tall.painter.plotShown)
        // The list stays a list's width; a wide one shows its controls beside the labels and never scrolls.
        val row = small.rowId(Row.LOOP)
        assertTrue(large.box(row).width() - small.box(row).width() <= 80)
        assertTrue(large.painter.settings.inline)
        assertFalse(small.painter.settings.inline)
        assertFalse(large.painter.settings.scrolling)
        assertFalse(tall.painter.settings.scrolling)
        assertTrue("eighteen rows scroll on the smallest canvas", small.painter.settings.scrolling)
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
            assertTrue(first >= 1 && first + r.painter.slotCount - 1 <= SaaSound.SLOTS)
        }
        // The run moves only when the selection would leave it.
        r.state.instrument = 30; r.draw()
        val at = r.painter.slotScroll
        r.state.instrument = 29; r.draw()
        assertEquals(at, r.painter.slotScroll)
        // A tap picks the slot that is drawn there.
        r.tap(CartSound.SLOT + 3)
        assertEquals(at + 4, r.state.instrument)
        assertEquals(at + 4, sam.selection.instrument)
        assertTrue(rig(1280, 800, PaneZoom.SMALL).painter.slotCount > 24)
    }

    // ---- words and colours -------------------------------------------------------------------------------------

    @Test
    fun everyDescriptionCanBeSetInTheTypefaceAndFitsTwoLinesOnTheSmallestCanvas() {
        val r = rig()
        val chrome = CartSound(r.pane)
        val edit = r.pane.controller.k(Action.EDIT)
        val editLr = r.pane.controller.editLr()
        fun check(text: String) {
            assertTrue("\"$text\" is a sentence", text.isNotEmpty() && (text.first().isUpperCase() || text.first().isDigit()) && text.endsWith("."))
            for (ch in text) assertTrue("no glyph for '$ch' in \"$text\"", CartFont.has(ch))
            assertTrue("\"$text\" fits two lines", chrome.descriptionLines(r.px, text) <= 2)
        }
        fun letters(text: String) { for (ch in text) assertTrue("no glyph for '$ch' in \"$text\"", CartFont.has(ch)) }
        check(CartWords.MODE); check(SaaCartWords.NAME); check(SaaCartWords.LISTEN)
        check(CartWords.slot(edit)); check(SaaCartWords.emptySlot(edit, editLr)); check(SaaCartWords.preset(editLr, -1)); check(SaaCartWords.preset(editLr, 11))
        val envelopes = listOf(null) + (0..7).flatMap { shape ->
            listOf(SaaHardwareEnvelope(shape = shape), SaaHardwareEnvelope(shape = shape, threeBit = true, invertRight = true, external = true, rate = 255, retrigger = false),
                SaaHardwareEnvelope(shape = shape, invertRight = true, external = true, rate = 1))
        }
        val sounds = SaaPresets.ALL.map { it.instrument } + envelopes.flatMap { e ->
            (0..3).map { noise -> SaaInstrument(noise = noise, panLeft = if (noise == 0) 0 else 15, panRight = if (noise == 1) 0 else 9, pitchRelative = noise > 1,
                volume = env(15, 8, 0, loop = if (noise == 2) 0 else -1, release = if (noise < 3) 2 else -1), mixer = env(noise), envelope = e) }
        }
        for (variant in SaaVariant.entries) for (lane in 0 until variant.channels) for (ins in sounds) {
            for (control in SaaSoundControl.entries) check(SaaCartWords.control(control, ins, variant, lane))
            SaaCartWords.laneNote(ins, variant, lane)?.let { check(it) }
            check(SaaCartWords.pan(true, ins.panLeft)); check(SaaCartWords.pan(false, ins.panRight))
            check(SaaCartWords.noise(ins, variant, lane))
            check(SaaCartWords.hardware(ins.envelope, variant, lane))
            ins.envelope?.let { e ->
                check(SaaCartWords.shape(e)); check(SaaCartWords.resolution(e)); check(SaaCartWords.invert(e)); check(SaaCartWords.clock(e, variant, lane))
                check(SaaCartWords.rate(e, 32 * e.rate * 20)); check(SaaCartWords.retrigger(e))
            }
            check(SaaCartWords.mode(ins))
            for (kind in pages) {
                check(SaaCartWords.loop(kind.of(ins))); check(SaaCartWords.release(kind.of(ins)))
                letters(SaaCartWords.noiseShort(ins.noise, variant, lane, Array(variant.channels) { variant.laneNames[it].uppercase() }))
            }
        }
        // The lane notes say what the original's do, case by case.
        for (variant in SaaVariant.entries) for (lane in 0 until variant.channels) for (ins in sounds) {
            val song = variant.system.blank()
            assertEquals(SaaInstrumentView.channelNote(song, lane, ins) == null, SaaCartWords.laneNote(ins, variant, lane) == null)
        }
        for (kind in pages) {
            check(SaaCartWords.envelope(kind))
            for (n in listOf(0, 1, 8, NesEnvelope.MAX_LENGTH)) check(SaaCartWords.length(kind, n, n * 20))
        }
        // The choices are named as the original names them.
        for (i in 0 until SaaCartSoundPainter.CONTROLS) {
            val control = SaaSoundControl.entries[i]
            assertEquals(control.label.uppercase(), SaaCartWords.CONTROL[i])
            assertEquals(control.maximum + 1, SaaCartWords.CHOICE[i].size)
            assertEquals(control.maximum + 1, SaaCartWords.CHOICE_SHORT[i].size)
            for (k in 0..control.maximum) assertEquals(SaaSoundMacros.label(control, k, sam.song.saa).uppercase(), SaaCartWords.CHOICE[i][k])
        }
        for (list in listOf(SaaCartWords.CONTROL, SaaCartWords.UNAVAILABLE, SaaCartWords.UNAVAILABLE_SHORT, SaaCartWords.VOICE_LABEL, SaaCartWords.SHAPE,
            SaaCartWords.PAGE, SaaCartWords.PAGE_SHORT, SaaCartWords.OFF_ON, SaaCartWords.RESOLUTION, SaaCartWords.CLOCK, SaaCartWords.PITCH_MODE, SaaCartWords.ROW) +
            SaaCartWords.CHOICE.toList() + SaaCartWords.CHOICE_SHORT.toList()) for (word in list) letters(word)
        letters(SaaCartLooks.SAM.machine); letters(SaaCartLooks.CMS.machine); letters(SaaCartLooks.CMS.machineShort)
        for (ins in sounds) for (variant in SaaVariant.entries) letters(SaaRules.summary(ins, variant).uppercase())
        letters("2× SAA1099 · ← ► ↻ −")
    }

    @Test
    fun eachMachinesDisplayUsesOnlyColoursThatMachineCanShow() {
        val samPalette = (0..127).map { SaaCartLooks.sam(it) }.toSet()
        assertEquals("the SAM Coupé shows 128 colours", 128, samPalette.size)
        // Its eight plain colours at full strength are the Spectrum's bright ones.
        assertEquals(0xFF000000.toInt(), SaaCartLooks.sam(0))
        assertEquals(0xFFFFFFFF.toInt(), SaaCartLooks.sam(127))
        assertEquals(0xFF0000DB.toInt(), SaaCartLooks.sam(0x11))
        assertEquals(0xFFDB0000.toInt(), SaaCartLooks.sam(0x22))
        assertEquals(0xFF00DB00.toInt(), SaaCartLooks.sam(0x44))
        assertEquals(0xFF242424.toInt(), SaaCartLooks.sam(0x08))
        for (colour in SaaCartLooks.SAM.all()) assertTrue("${colour.toUInt().toString(16)} is a SAM colour", colour in samPalette)
        for (kind in pages) with(SaaCartLooks.SAM.plot(kind.ordinal)) { for (c in listOf(back, rule, zero, bar, cap, muted, loop, loopFill, release, text, quiet, idle)) assertTrue(c in samPalette) }
        val ega = SaaCartLooks.EGA.toSet()
        assertEquals(16, ega.size)
        for (colour in SaaCartLooks.CMS.all()) assertTrue("${colour.toUInt().toString(16)} is an EGA colour", colour in ega)
        assertSame(SaaCartLooks.SAM, SaaCartLooks.of(SaaVariant.SAM))
        assertSame(SaaCartLooks.CMS, SaaCartLooks.of(SaaVariant.CMS))
        assertSame(SaaCartLooks.SAM, rig().painter.display.look)
        assertSame(SaaCartLooks.CMS, rig(session = cms).painter.display.look)
    }

    // ---- the chip's pictures -----------------------------------------------------------------------------------

    @Test
    fun theRibbonIsTheHardwareEnvelopesOwnStepsAndTheInvertedRightMirrorsThem() {
        for (shape in 0..7) for (threeBit in listOf(false, true)) for (invert in listOf(false, true)) {
            val e = SaaHardwareEnvelope(shape = shape, threeBit = threeBit, invertRight = invert, external = true, rate = 2)
            sam.setSaaInstrument(21, SaaInstrument(name = "E", envelope = e), "t")
            val r = rig(slot = 21, lane = 5)
            val stage = r.painter.display
            val levels = SaaHardwareEnvelope.levels(shape, threeBit)
            assertTrue(stage.hasEnvelope && stage.plays)
            assertEquals(levels.size, stage.cycle)
            for (k in levels.indices) {
                assertEquals(levels[k], stage.leftAt(k))
                assertEquals(if (invert) (if (threeBit) 14 else 15) - levels[k] else levels[k], stage.rightAt(k))
            }
            // External clock: a step every two ticks of the SAM's 50 a second.
            assertEquals(40.0, stage.stepMs, 0.001)
            // The whole of two cycles (or a single shape's cycle and its hold) is on the smallest canvas.
            assertTrue(stage.stepRows >= 1 && stage.stepRow(levels.size) < stage.ribbonY + stage.ribbonHeight)
        }
        // A lane without an envelope does not play it; the sound itself is unchanged.
        val elsewhere = rig(slot = 21, lane = 0)
        assertTrue(elsewhere.painter.display.hasEnvelope && !elsewhere.painter.display.plays)
        // The internal clock, heard alone, steps twice per period of the chip's lowest tone.
        sam.setSaaInstrument(21, SaaInstrument(name = "E", envelope = SaaHardwareEnvelope()), "t")
        assertEquals(1000.0 / (2 * 8_000_000.0 / (512 * 511)), rig(slot = 21, lane = 2).painter.display.stepMs, 0.001)
        // No envelope: the held note tick by tick, each side as wide as the level times its pan, every tick of the
        // volume envelope before it only repeats or holds on the ribbon.
        val pad = rig(slot = 4)
        val stage = pad.painter.display
        assertFalse(stage.hasEnvelope)
        assertEquals(15, stage.panLeft)
        assertEquals(8, stage.panRight)
        val held = SaaCartStage.heldLength(sam.song.saaInstrument(4)!!.volume)
        assertTrue(stage.stepRows >= 1 && stage.stepRow(held) <= stage.ribbonY + stage.ribbonHeight)
    }

    @Test
    fun theVoiceChartIsTheHeldNoteTickByTickAndTheNoiseIsTheGeneratorsOwn() {
        custom()
        val stage = rig(slot = 20).painter.display
        val ins = sam.song.saaInstrument(20)!!
        // Volume loops over steps 4..8 before its release at 9; the mixer over 3..5.
        val volume = listOf(15, 13, 11, 9, 8, 9, 10, 9, 8, 8, 9, 10, 9, 8, 8)
        for (t in volume.indices) assertEquals("tick $t", volume[t], stage.levelAt(t))
        val mixer = listOf(3, 3, 2, 1, 1, 0, 1, 1, 0)
        for (t in mixer.indices) assertEquals("tick $t", mixer[t], stage.mixAt(t))
        assertEquals(Long.MAX_VALUE, stage.endsMs)
        assertEquals(ins.volume.values.size, 13)
        // A pluck is over when its last step is silence: 11 ticks at 50 a second.
        assertEquals(220L, rig(slot = 3).painter.display.endsMs)
        // An empty volume envelope is 15 throughout, an empty mixer tone.
        sam.setSaaInstrument(21, SaaInstrument(name = "Plain", volume = NesEnvelope()), "t")
        val plain = rig(slot = 21).painter.display
        for (t in 0 until SaaCartStage.TICKS) { assertEquals(15, plain.levelAt(t)); assertEquals(1, plain.mixAt(t)) }
        // The noise pictures are cut from the 18-bit LFSR the chip core shifts (x^18 + x^11 + x^1 from all ones).
        var lfsr = 0x3FFFF
        repeat(64) { lfsr = if (lfsr and 1 != 0) (lfsr shr 1) xor 0x20400 else lfsr shr 1 }
        for (i in 0 until 256) {
            lfsr = if (lfsr and 1 != 0) (lfsr shr 1) xor 0x20400 else lfsr shr 1
            assertEquals(lfsr and 1 != 0, SaaCartStage.NOISE_BITS[i])
        }
        assertTrue(SaaCartStage.NOISE_BITS.count { it } in 96..160)
    }

    // ---- touch -------------------------------------------------------------------------------------------------

    @Test
    fun pageTabsSwitchFacesWithoutTouchingThePatch() {
        val r = rig()
        val before = sam.song
        r.tap(CartSound.TAB + 1)
        assertTrue(r.panel.advanced)
        assertTrue(r.has(SaaCartSoundPainter.PAGE))
        r.tap(CartSound.TAB)
        assertFalse(r.panel.advanced)
        assertTrue(r.has(SaaCartSoundPainter.CONTROL))
        assertSame(before, sam.song)
        assertFalse(sam.canUndo)
    }

    @Test
    fun slotsAndTheStepCapsSelectAndPublishLikeTheOriginalBank() {
        val r = rig()
        r.state.instField = 4
        r.tap(CartSound.SLOT + 2)
        assertEquals(3, r.state.instrument)
        assertEquals(3, sam.selection.instrument)
        assertEquals("Sound keeps its focused control", 4, r.state.instField)
        r.tap(CartSound.NEXT)
        assertEquals(4, r.state.instrument)
        r.tap(CartSound.PREVIOUS); r.tap(CartSound.PREVIOUS); r.tap(CartSound.PREVIOUS); r.tap(CartSound.PREVIOUS)
        assertEquals(1, r.state.instrument)
        // Advanced: choosing a slot focuses the slot row, as the original list does; the caps step as Left and Right do.
        r.advanced(SaaEnvelopeKind.VOLUME, Row.LENGTH)
        r.tap(CartSound.SLOT + 6)
        assertEquals(7, r.state.instrument)
        assertEquals(0, r.state.instField)
        assertEquals(7, sam.selection.instrument)
        r.tap(CartSound.NEXT)
        assertEquals(8, r.state.instrument)
        assertFalse(sam.canUndo)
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
        sam.onMenuRequest = { build -> build(menus) }
        val r = rig()
        val before = sam.song
        r.tap(CartSound.NAME)
        assertEquals(1, r.state.instField)
        assertEquals("Sound name", menus.title)
        assertEquals(before.saaInstrument(1)!!.name, menus.initial)
        menus.accept!!("Renamed")
        assertEquals("Renamed", sam.song.saaInstrument(1)!!.name)
        assertEquals("Rename sound", sam.undoLabel)
        sam.undo()
        assertSame(before, sam.song)
        // A rename that arrives after the sound was replaced lands nowhere.
        r.tap(CartSound.NAME)
        sam.setSaaInstrument(1, before.saaInstrument(1)!!.copy(noise = 2), "Replaced")
        val replaced = sam.song
        menus.accept!!("Too late")
        assertSame(replaced, sam.song)
        sam.undo()

        menus.accept = null
        r.advanced(SaaEnvelopeKind.VOLUME, Row.LENGTH)
        r.tap(CartSound.NAME)
        assertEquals(r.field(Row.NAME), r.state.instField)
        assertNull("Advanced edits the name in place", menus.accept)
        r.state.instField = r.field(Row.LOOP); r.draw()
        r.tap(r.rowId(Row.NAME))
        assertEquals(r.field(Row.NAME), r.state.instField)
        assertSame(before, sam.song)
    }

    @Test
    fun soundControlsMakeTheSameEditAsTheOriginalScreenAndUndoAsOneStep() {
        // Lane 3 has an envelope, so Motion applies; the snare plays noise, so Grain does.
        for (slot in listOf(1, 7, 12)) for (i in 0 until SaaCartSoundPainter.CONTROLS) {
            val control = SaaSoundControl.entries[i]
            for (k in 0..control.maximum) {
                val r = rig(slot = slot, lane = 2)
                val before = sam.song
                val old = r.sound()!!
                val (x, y) = r.chip(i, k)
                r.tap(x, y)
                val where = "slot $slot $control choice $k"
                assertEquals(where, i + 2, r.state.instField)
                if (!SaaSoundMacros.enabled(control, old, 2)) { assertSame(where, before, sam.song); continue }
                val expected = SaaSoundMacros.set(control, old, k, 2)
                assertEquals(where, expected, r.sound())
                assertEquals(where, k, SaaSoundMacros.value(control, r.sound()!!, 2))
                if (expected != old) {
                    assertEquals(where, "Set ${control.label}", sam.undoLabel)
                    sam.undo()
                }
                assertSame(where, before, sam.song)
            }
        }
    }

    @Test
    fun draggingAcrossASoundControlIsOneUndoStepAndIsHeardWhileListenIsHeld() {
        val r = rig(slot = 1, lane = 2)
        val before = sam.song
        val (x0, y) = r.chip(4, 0)
        val (x4, _) = r.chip(4, 4)
        r.pane.controller.press(Action.AUDITION)
        val heard = auditions.size
        assertTrue(r.down(x0, y))
        assertNotNull(r.panel.cancelTouch)
        r.painter.move((x0 + x4) / 2, y)
        r.painter.move(x4 + 60, y) // past the end: the last choice
        r.painter.up(x4 + 60, y)
        r.pane.controller.release(Action.AUDITION)
        assertEquals(4, SaaSoundMacros.value(SaaSoundControl.MOTION, r.sound()!!, 2))
        assertTrue("each change is heard", auditions.size >= heard + 2)
        assertNull(r.panel.cancelTouch)
        sam.undo()
        assertSame(before, sam.song)
    }

    @Test
    fun aControlTheSoundCannotUseSaysWhyAndAnEmptySlotIsMadeByTheFirstTouch() {
        val r = rig(slot = 1, lane = 0) // Lead: no noise, and lane 1 has no envelope
        val before = sam.song
        for ((i, control) in listOf(3 to SaaSoundControl.GRAIN, 4 to SaaSoundControl.MOTION)) {
            assertFalse(SaaSoundMacros.enabled(control, r.sound()!!, 0))
            val (x, y) = r.chip(i, 2)
            r.tap(x, y)
            assertEquals(i + 2, r.state.instField)
            assertSame(before, sam.song)
            assertEquals(SaaCartWords.control(control, before.saaInstrument(1)!!, SaaVariant.SAM, 0), sam.message)
        }
        val empty = rig(slot = 40)
        assertNull(empty.sound())
        val (ex, ey) = empty.chip(1, 1)
        empty.tap(ex, ey)
        assertEquals(SaaSoundMacros.set(SaaSoundControl.CONTOUR, defaultSaaInstrument(40), 1, 0), empty.sound())
        sam.undo()
        assertSame(before, sam.song)
    }

    @Test
    fun aLaneOfTheRackIsWhereListenPlaysOnBothFacesAndBothMachines() {
        for (session in listOf(sam, cms)) {
            val r = rig(slot = 10, session = session) // Buzz bass: an internal-clock hardware envelope
            val before = session.song
            for (lane in (0 until r.lanes).reversed()) {
                r.tap(SaaCartSoundPainter.LANE + lane)
                assertEquals(lane, r.state.listenChannel)
                assertEquals("the lane is the sixth control", SaaSoundControl.entries.size + 1, r.state.instField)
            }
            assertSame("choosing a lane is not an edit", before, session.song)
            assertFalse(session.canUndo)
            // Advanced: the Listen on row, with the original's note about what the lane does differently.
            r.advanced(SaaEnvelopeKind.VOLUME, Row.SHAPE)
            assertTrue(r.painter.stageShown)
            r.tap(SaaCartSoundPainter.LANE + 2)
            assertEquals(2, r.state.listenChannel)
            assertEquals(Row.LISTEN, r.row())
            assertEquals(SaaInstrumentView.channelNote(session.song, 2, r.sound()!!), session.message)
            r.tap(SaaCartSoundPainter.LANE + 4)
            assertEquals(4, r.state.listenChannel)
            assertEquals(SaaInstrumentView.channelNote(session.song, 4, r.sound()!!), session.message)
            assertSame(before, session.song)
        }
    }

    @Test
    fun aTouchOnTheSoundFaceUsesUpAHeldEditAndADragEndsWhenItsSoundGoesAway() {
        val r = rig(lane = 2)
        r.pane.controller.press(Action.EDIT)
        r.tap(CartSound.SLOT + 1)
        assertTrue(r.panel.editBlocked)
        val moved = sam.song
        r.pane.controller.press(Action.RIGHT); r.pane.controller.release(Action.RIGHT)
        assertSame("a blocked Edit changes nothing", moved, sam.song)
        r.pane.controller.release(Action.EDIT)
        assertFalse(r.panel.editBlocked)

        // A drag pinned to slot 2 stops writing once the slot changes under it, or its sound is replaced.
        r.state.listenChannel = 2; r.draw()
        val (x0, y) = r.chip(1, 0)
        val (x3, _) = r.chip(1, 3)
        assertTrue(r.down(x0, y))
        val dragged = sam.song
        SaaSoundFace.moveSlot(r.pane.controller, 1)
        r.painter.move(x3, y)
        r.painter.up(0, 0)
        assertSame(dragged, sam.song)
        r.state.instrument = 2; r.draw()
        assertTrue(r.down(x0, y))
        sam.setSaaInstrument(2, sam.song.saaInstrument(2)!!.copy(noise = 3), "Replaced")
        val replaced = sam.song
        r.painter.move(x3, y)
        r.painter.up(0, 0)
        assertSame(replaced, sam.song)
        // Switching faces mid-drag ends it too.
        r.draw()
        assertTrue(r.down(x0, y))
        SaaSoundFace.selectMode(r.pane.controller, true)
        val switched = sam.song
        r.painter.move(x3, y)
        assertSame(switched, sam.song)
        r.painter.up(0, 0)
    }

    @Test
    fun advancedRowsFocusOnATouchAndTheirControlsMakeTheControllersEdits() {
        custom(envelope = SaaHardwareEnvelope(external = true, rate = 4))
        // The widest canvas shows every row at once, each with its control beside it.
        val r = rig(1280, 800, PaneZoom.SMALL, slot = 20, lane = 2).advanced()
        val before = sam.song
        for (page in pages) {
            r.advanced(page)
            for (row in SaaInstrumentView.rows(sam.song, r.state)) {
                if (row == Row.SLOT) continue
                r.state.instField = 0; r.draw()
                val b = r.box(r.rowId(row))
                r.tap(b.left.toInt() + 14, b.top.toInt() + 4)
                assertEquals("$page $row", r.field(row), r.state.instField)
            }
        }
        assertSame(before, sam.song)
        assertEquals("Fixture", sam.undoLabel)

        fun undone() { sam.undo(); assertSame(before, sam.song); r.draw() }
        // Listen on: its chips pick the lane.
        r.advanced(SaaEnvelopeKind.VOLUME, Row.LISTEN)
        r.tap(r.controlX(Row.LISTEN, 5), r.controlY(Row.LISTEN))
        assertEquals(5, r.state.listenChannel)
        r.tap(r.controlX(Row.LISTEN, 2), r.controlY(Row.LISTEN))
        assertEquals(2, r.state.listenChannel)
        assertSame(before, sam.song)
        // Pan: sliders over the chip's sixteen levels.
        for ((row, label) in listOf(Row.PAN_LEFT to "Set pan left", Row.PAN_RIGHT to "Set pan right")) for (level in listOf(0, 7, 15)) {
            r.advanced(SaaEnvelopeKind.VOLUME, row)
            r.tap(r.controlX(row, level), r.controlY(row))
            assertEquals(level, if (row == Row.PAN_LEFT) r.sound()!!.panLeft else r.sound()!!.panRight)
            assertEquals(label, sam.undoLabel)
            undone()
        }
        // The noise clock and the hardware envelope's switches: chips.
        r.advanced(SaaEnvelopeKind.VOLUME, Row.NOISE)
        r.tap(r.controlX(Row.NOISE, 3), r.controlY(Row.NOISE))
        assertEquals(3, r.sound()!!.noise)
        assertEquals("Set noise clock", sam.undoLabel)
        undone()
        r.advanced(SaaEnvelopeKind.VOLUME, Row.SHAPE)
        for (shape in 0..7) {
            if (shape == before.saaInstrument(20)!!.envelope!!.shape) continue
            r.tap(r.controlX(Row.SHAPE, shape), r.controlY(Row.SHAPE))
            assertEquals(shape, r.sound()!!.envelope!!.shape)
            assertEquals("Set envelope shape", sam.undoLabel)
            undone()
        }
        val switches = listOf<Triple<Row, String, (SaaHardwareEnvelope) -> Boolean>>(
            Triple(Row.RESOLUTION, "Set envelope resolution") { it.threeBit }, Triple(Row.INVERT, "Set inverted right") { it.invertRight },
            Triple(Row.CLOCK, "Set envelope clock") { it.external }, Triple(Row.RETRIGGER, "Set retrigger") { it.retrigger },
        )
        for ((row, label, read) in switches) {
            r.advanced(SaaEnvelopeKind.VOLUME, row)
            val now = read(r.sound()!!.envelope!!)
            r.tap(r.controlX(row, if (now) 0 else 1), r.controlY(row))
            assertEquals("$row", !now, read(r.sound()!!.envelope!!))
            assertEquals(label, sam.undoLabel)
            undone()
        }
        r.advanced(SaaEnvelopeKind.VOLUME, Row.RATE)
        r.tap(r.controlX(Row.RATE, 255), r.controlY(Row.RATE))
        assertEquals(255, r.sound()!!.envelope!!.rate)
        assertEquals("Set envelope rate", sam.undoLabel)
        undone()
        // Switching the envelope off takes its rows away; on again brings the default one, as the controller's Edit does.
        r.advanced(SaaEnvelopeKind.VOLUME, Row.HARDWARE)
        r.tap(r.controlX(Row.HARDWARE, 0), r.controlY(Row.HARDWARE))
        assertNull(r.sound()!!.envelope)
        assertEquals("Hardware envelope off", sam.undoLabel)
        assertEquals(Row.HARDWARE, r.row())
        assertFalse(SaaInstrumentView.rows(sam.song, r.state).contains(Row.SHAPE))
        r.tap(r.controlX(Row.HARDWARE, 1), r.controlY(Row.HARDWARE))
        assertEquals(SaaHardwareEnvelope(), r.sound()!!.envelope)
        assertEquals("Hardware envelope on", sam.undoLabel)
        assertEquals(SaaInstrumentView.channelNote(sam.song, 2, r.sound()!!), sam.message)
        sam.undo(); undone()
        r.advanced(SaaEnvelopeKind.PITCH, Row.MODE)
        r.tap(r.controlX(Row.MODE, 1), r.controlY(Row.MODE))
        assertTrue(r.sound()!!.pitchRelative)
        assertEquals("Set pitch mode", sam.undoLabel)
        undone()

        // Length, loop and release: sliders that make SaaEnvelopes' own edits.
        val kind = SaaEnvelopeKind.VOLUME
        val volume = before.saaInstrument(20)!!.volume
        r.advanced(SaaEnvelopeKind.VOLUME, Row.LENGTH)
        r.tap(r.controlX(Row.LENGTH, 0), r.controlY(Row.LENGTH))
        assertEquals(SaaEnvelopes.withLength(kind, volume, 0), r.sound()!!.volume)
        assertEquals("Set volume length", sam.undoLabel)
        undone()
        r.advanced(SaaEnvelopeKind.VOLUME, Row.LOOP)
        for (loop in listOf(-1, 0, 8)) {
            r.tap(r.controlX(Row.LOOP, loop), r.controlY(Row.LOOP))
            assertEquals(SaaEnvelopes.withLoop(kind, volume, loop), r.sound()!!.volume)
            assertEquals(loop, r.sound()!!.volume.loop)
            if (sam.song !== before) { assertEquals("Set volume loop", sam.undoLabel); sam.undo() }
            r.draw()
        }
        r.advanced(SaaEnvelopeKind.VOLUME, Row.RELEASE)
        // The slider's left end is "none"; the loop starts at step 4, so a release may sit on 5..12.
        r.tap(r.controlX(Row.RELEASE, 4), r.controlY(Row.RELEASE))
        assertEquals(-1, r.sound()!!.volume.release)
        assertEquals("Set volume release", sam.undoLabel)
        undone()
        for (release in listOf(5, 12)) {
            r.tap(r.controlX(Row.RELEASE, release), r.controlY(Row.RELEASE))
            assertEquals(SaaEnvelopes.withRelease(kind, volume, release), r.sound()!!.volume)
            assertEquals(release, r.sound()!!.volume.release)
            undone()
        }
    }

    @Test
    fun aSliderDragIsOneUndoStepHeardWhileListenIsHeldAndEndsWithItsPage() {
        custom()
        val r = rig(slot = 20).advanced(SaaEnvelopeKind.VOLUME, Row.PAN_LEFT)
        val before = sam.song
        val y = r.controlY(Row.PAN_LEFT)
        r.pane.controller.press(Action.AUDITION)
        val heard = auditions.size
        assertTrue(r.down(r.controlX(Row.PAN_LEFT, 2), y))
        for (level in 3..15) r.painter.move(r.controlX(Row.PAN_LEFT, level), y)
        r.painter.up(0, 0)
        r.pane.controller.release(Action.AUDITION)
        assertEquals(15, r.sound()!!.panLeft)
        assertTrue(auditions.size >= heard + 10)
        assertNull(r.panel.cancelTouch)
        sam.undo()
        assertSame(before, sam.song)
        // A drag on the length stops when another page is shown under it.
        r.advanced(SaaEnvelopeKind.VOLUME, Row.LENGTH)
        val ly = r.controlY(Row.LENGTH)
        val far = r.box(r.rowId(Row.LENGTH)).right.toInt() - 8
        assertTrue(r.down(r.controlX(Row.LENGTH, 0), ly)) // the touch itself empties the envelope
        assertEquals(0, r.sound()!!.volume.values.size)
        SaaInstrumentView.showPage(r.pane.controller, SaaEnvelopeKind.ARPEGGIO.ordinal)
        val shown = sam.song
        r.painter.move(far, ly)
        r.painter.up(0, 0)
        assertSame(shown, sam.song)
        sam.undo()
        assertSame(before, sam.song)
    }

    @Test
    fun aRowOfAnEmptySlotOnlyFocusesAndShowsWhatItsFirstEditStartsFrom() {
        val r = rig(slot = 40).advanced(SaaEnvelopeKind.VOLUME, Row.PAN_LEFT)
        val before = sam.song
        for (row in listOf(Row.NAME, Row.PRESET, Row.PAN_LEFT, Row.PAN_RIGHT, Row.NOISE, Row.HARDWARE, Row.LENGTH, Row.LOOP, Row.RELEASE)) {
            val b = r.box(r.rowId(row))
            r.tap(b.right.toInt() - 20, b.top.toInt() + 5)
            assertEquals(r.field(row), r.state.instField)
            assertFalse("$row has no control on an empty slot", r.painter.settings.hasControl(row.ordinal))
        }
        assertSame(before, sam.song)
        // The stage shows the sound the first edit would start from.
        val start = defaultSaaInstrument(40)
        r.state.instField = r.field(Row.PAN_LEFT); r.draw()
        assertEquals(start.panLeft, r.painter.display.panLeft)
        assertEquals(start.volume.values[2], r.painter.display.levelAt(2))
        // Listen on is not about the sound: it works on an empty slot too.
        r.state.instField = r.field(Row.LISTEN); r.draw()
        r.tap(r.controlX(Row.LISTEN, 1), r.controlY(Row.LISTEN))
        assertEquals(1, r.state.listenChannel)
        assertSame(before, sam.song)
    }

    @Test
    fun thePageTabsShowTheirPagesKeepingTheCursorOnTheSameKindOfRow() {
        custom()
        val r = rig(slot = 20).advanced(SaaEnvelopeKind.VOLUME, Row.LOOP)
        val before = sam.song
        for (page in listOf(SaaEnvelopeKind.ARPEGGIO, SaaEnvelopeKind.PITCH, SaaEnvelopeKind.MIXER, SaaEnvelopeKind.VOLUME)) {
            r.tap(SaaCartSoundPainter.PAGE + page.ordinal)
            assertEquals(page.ordinal, r.state.envelope)
            assertEquals(Row.LOOP, r.row())
            assertTrue(r.painter.plotShown)
        }
        // From a setting of the sound the cursor stays where it is, as on the original; the display turns to the
        // page that was asked for, and back to the stage when the setting or the lane is changed.
        r.state.instField = r.field(Row.PAN_LEFT); r.draw()
        assertTrue(r.painter.stageShown && !r.painter.plotShown)
        r.tap(SaaCartSoundPainter.PAGE + SaaEnvelopeKind.PITCH.ordinal)
        assertEquals(SaaEnvelopeKind.PITCH.ordinal, r.state.envelope)
        assertEquals(Row.PAN_LEFT, r.row())
        assertTrue(r.painter.plotShown && !r.painter.stageShown)
        r.draw()
        assertTrue("the page stays until something else is attended to", r.painter.plotShown)
        assertSame(before, sam.song)
        // L1/R1 now choose the sound; a second tab's page shows the same way.
        r.tap(SaaCartSoundPainter.PAGE + SaaEnvelopeKind.MIXER.ordinal); r.draw()
        assertEquals(SaaEnvelopeKind.MIXER.ordinal, r.state.envelope)
        assertEquals(Row.PAN_LEFT, r.row())
        assertTrue("another page shows too", r.painter.plotShown)
        sam.editSaaInstrument(20, "Set pan left") { it.copy(panLeft = 3) }; r.draw()
        assertTrue(r.painter.stageShown && !r.painter.plotShown)
        sam.undo()
    }

    @Test
    fun theStepsAreDrawnWithAFingerAsOneUndoStepLikeTheOriginalPlot() {
        custom()
        for (kind in pages) {
            val r = rig(slot = 20).advanced(kind, Row.LENGTH)
            val before = sam.song
            val env = kind.of(before.saaInstrument(20)!!)
            val plot = r.painter.steps
            assertTrue(r.painter.targets.at(plot.columnOf(0) + 1, plot.rowOf(plot.hi)) == SaaCartSoundPainter.PLOT)
            // Step 2 to the top of the scale, then across steps 3 and 4 to the bottom.
            val top = plot.hi.coerceAtMost(kind.range.last)
            val low = plot.lo.coerceAtLeast(kind.range.first)
            assertTrue(r.down(plot.columnOf(2) + 1, plot.rowOf(top)))
            assertEquals(r.field(Row.STEPS), r.state.instField)
            assertEquals(2, r.state.envStep)
            assertEquals("$kind", SaaEnvelopes.withValue(kind, env, 2, top), kind.of(r.sound()!!))
            r.painter.move(plot.columnOf(3) + 1, plot.rowOf(low))
            r.painter.move(plot.columnOf(4) + 1, plot.rowOf(low))
            r.painter.up(0, 0)
            val drawn = kind.of(r.sound()!!)
            assertEquals("$kind", maxOf(5, env.values.size), drawn.values.size)
            assertEquals(top, drawn.values[2]); assertEquals(low, drawn.values[3]); assertEquals(low, drawn.values[4])
            assertEquals(4, r.state.envStep)
            assertEquals("Draw ${kind.label.lowercase()}", sam.undoLabel)
            sam.undo()
            assertSame("$kind", before, sam.song)
            // Past the end the stroke adds one step at a time.
            r.draw()
            val n = env.values.size
            if (plot.columnOf(n) >= 0) {
                assertTrue(r.down(plot.columnOf(n) + plot.cell * 4, plot.rowOf(top)))
                r.painter.up(0, 0)
                assertEquals(n + 1, kind.of(r.sound()!!).values.size)
                assertEquals(top, kind.of(r.sound()!!).values[n])
                sam.undo()
            }
            assertSame(before, sam.song)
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
        val basic = rig(lane = 2)
        basic.frames = 0
        basic.state.instrument = 3; basic.state.instField = 3; basic.draw()
        sam.editSaaInstrument(3, "t") { it.copy(panLeft = 4) }; basic.draw()
        basic.state.instrument = 12; basic.draw()
        basic.pane.controller.press(Action.AUDITION); basic.draw(); basic.now += 100; basic.draw()
        basic.pane.controller.release(Action.AUDITION)
        basic.advanced(SaaEnvelopeKind.VOLUME, Row.STEPS)
        sam.editSaaEnvelope(12, SaaEnvelopeKind.VOLUME, "t") { SaaEnvelopes.withValue(SaaEnvelopeKind.VOLUME, it, 0, 3) }; basic.draw()
        basic.advanced(SaaEnvelopeKind.VOLUME, Row.SHAPE); basic.draw()
        assertEquals("Basic draws only when something changes", 0, basic.frames)

        val full = rig(palette = Palette.CARTRIDGE, lane = 2)
        full.now = 10_000; full.draw()
        full.frames = 0
        full.draw()
        assertEquals("a settled Full screen is still", 0, full.frames)
        full.state.instrument = 2; full.draw() // slot bump, new description
        assertTrue(full.frames > 0)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals("every effect is over within a second", 0, full.frames)
        sam.editSaaInstrument(2, "t") { it.copy(panLeft = 0) }; full.draw() // value flash
        assertTrue(full.frames > 0)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals(0, full.frames)
        // While a held sound lasts the display shows it; one that has died away leaves it still.
        sam.setSaaInstrument(2, SaaInstrument(name = "Held", volume = env(12, 10, 8, loop = 2)), "t")
        full.now += 1_000; full.draw()
        full.pane.controller.press(Action.AUDITION); full.draw()
        full.now += 5_000; full.frames = 0; full.draw()
        assertTrue("a held tone keeps the display moving", full.frames > 0)
        full.pane.controller.release(Action.AUDITION)
        sam.setSaaInstrument(2, SaaInstrument(name = "Pluck", volume = env(12, 8, 4, 0)), "t")
        full.now += 1_000; full.draw()
        full.pane.controller.press(Action.AUDITION); full.draw()
        full.now += 5_000; full.frames = 0; full.draw()
        assertEquals("a pluck that has faded leaves the display still", 0, full.frames)
        full.pane.controller.release(Action.AUDITION)
        // The same on Advanced: a changed step flashes and settles.
        full.state.instrument = 20
        full.advanced(SaaEnvelopeKind.VOLUME, Row.STEPS)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals(0, full.frames)
        sam.editSaaEnvelope(20, SaaEnvelopeKind.VOLUME, "t") { SaaEnvelopes.withValue(SaaEnvelopeKind.VOLUME, it, 1, 2) }; full.draw()
        assertTrue(full.frames > 0)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals(0, full.frames)
    }

    private fun pane(surface: Surface, session: EditorSession, slot: Int, row: Row?, page: SaaEnvelopeKind, palette: Palette, lane: Int, clock: () -> Long): PaneView {
        val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = slot, listenChannel = lane)
        if (row != null) {
            state.soundPanel("saa").advanced = true
            state.envelope = page.ordinal
            state.instField = SaaInstrumentView.rows(session.song, state).indexOf(row).coerceAtLeast(0)
        }
        return PaneView(session, state, 1f, surface, { clock() }, {}).also { it.palette = palette; it.controllerFocused = true }
    }

    @Test
    fun fullAtRestDrawsThePixelsOfBasic() {
        for (variant in SaaVariant.entries) for (row in listOf(null, Row.PAN_LEFT, Row.STEPS)) for (slot in listOf(1, 12, 40)) {
            fun draw(palette: Palette): RasterSurface {
                val surface = RasterSurface(1024, 768)
                var now = 0L
                val pane = pane(surface, EditorSession(variant.system.demo()), slot, row, SaaEnvelopeKind.VOLUME, palette, 2) { now }
                pane.draw(1024, 768)
                now = 60_000L // every effect long over, and the cursor in the tight half of its blink
                surface.clear()
                pane.draw(1024, 768)
                return surface
            }
            val full = draw(Palette.CARTRIDGE)
            val basic = draw(Palette.CARTRIDGE_BASIC)
            for (y in 0 until 768) for (x in 0 until 1024) {
                if (full.image.getRGB(x, y) != basic.image.getRGB(x, y)) throw AssertionError("$variant ${row ?: "Sound"} slot $slot differs at $x,$y")
            }
        }
    }

    @Test
    fun aSettledFrameAllocatesNothingToSpeakOf() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        custom(sam); custom(cms)
        for (session in listOf(sam, cms)) for ((w, h, zoom) in listOf(displays[0], displays[4])) for (slot in listOf(20, 12, 40)) for (row in listOf(null, Row.PAN_LEFT, Row.STEPS)) {
            val r = Rig(w, h, zoom, Palette.CARTRIDGE, slot, session, 2)
            // On the Sound face the empty slot's frame has the cursor on the strip, the others on a control.
            if (row == null) { r.state.instField = if (slot == 40) SaaSoundFace.STRIP else 3; r.draw() } else r.advanced(SaaEnvelopeKind.VOLUME, row)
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
            val where = "${session.song.saa.variant} ${r.px.w}x${r.px.h} slot $slot ${row ?: "Sound"}"
            println("saa-cart-alloc $where: $perFrame bytes a frame, ${r.surface.rects / 501} rectangles")
            assertTrue("$where allocates $perFrame bytes a frame", perFrame <= AllocationBudget.bytes)
        }
    }

    @Test
    fun theControllersOwnFrameWorkAllocatesNothingEither() {
        // The view's normalise() runs before every frame: its row lists are made once, and an empty slot's rows and
        // envelope are read without making the sound its first edit would start from.
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        for (slot in listOf(1, 12, 40)) for (page in pages) {
            val r = rig(slot = slot).advanced(page, Row.LENGTH)
            repeat(300) { SaaInstrumentView.normalise(r.pane.controller) }
            // The least of three rounds: the JVM now and then charges a one-off few kilobytes of its own to the thread.
            var perCall = Long.MAX_VALUE
            repeat(3) {
                val before = bean.getThreadAllocatedBytes(thread)
                repeat(200) { SaaInstrumentView.normalise(r.pane.controller) }
                perCall = minOf(perCall, (bean.getThreadAllocatedBytes(thread) - before) / 200)
            }
            assertTrue("slot $slot $page: normalise allocates $perCall bytes", perCall <= AllocationBudget.bytes)
        }
        // The cached lists are the rows the view always had.
        val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = 12)
        assertTrue(SaaInstrumentView.rows(sam.song, state).containsAll(SaaInstrumentView.ENVELOPE_SETTINGS))
        assertEquals(19, SaaInstrumentView.rows(sam.song, state).size)
        state.instrument = 40
        assertEquals(13, SaaInstrumentView.rows(sam.song, state).size)
        assertSame(SaaInstrumentView.rows(sam.song, state), SaaInstrumentView.rows(sam.song, state))
        state.envelope = SaaEnvelopeKind.ARPEGGIO.ordinal
        assertFalse(SaaInstrumentView.rows(sam.song, state).contains(Row.RELEASE))
        assertFalse(SaaInstrumentView.rows(sam.song, state).contains(Row.MODE))
        assertEquals(SaaInstrumentView.kind(state).of(defaultSaaInstrument(40)), SaaInstrumentView.envelope(sam.song, state))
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
    fun aWholePaneOfEitherMachineIsDrawnInTheCartridgeLookWithNoPlatformText() {
        // What ColourThemeTest asks of every ported view: the pane's ground first, its lettering as filled rectangles.
        for (system in listOf(SamCoupeSystem, CmsSystem)) for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) for (advanced in listOf(false, true)) {
            val surface = Fills()
            val state = ViewState(kind = ViewKind.INSTRUMENT)
            state.soundPanel("saa").advanced = advanced
            val pane = PaneView(EditorSession(system.blank()), state, 1f, surface, { 0L }, {})
            pane.palette = palette
            pane.draw(1024, 768)
            assertEquals(palette.BG, surface.colours.first())
            assertTrue(surface.colours.contains(palette.TEXT))
            assertEquals("${system.id} ${palette.id}: no platform text", 0, surface.texts)
            // The display is in the machine's colours.
            val look = SaaCartLooks.of(system.variant)
            assertTrue(surface.colours.contains(look.band) && surface.colours.contains(look.left) && surface.colours.contains(look.right))
        }
        // The other colour themes still get the original painter.
        val surface = Fills()
        val pane = PaneView(EditorSession(SamCoupeSystem.blank()), ViewState(kind = ViewKind.INSTRUMENT), 1f, surface, { 0L }, {})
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
        for (variant in SaaVariant.entries) for (row in listOf(null, Row.SHAPE, Row.STEPS)) for ((width, height) in listOf(1024 to 768, 1280 to 800)) {
            fun draw(surface: Surface) {
                var now = 0L
                val pane = pane(surface, EditorSession(variant.system.demo()), 12, row, SaaEnvelopeKind.VOLUME, Palette.CARTRIDGE, 2) { now }
                pane.draw(width, height)
                now = 60_000L
                pane.draw(width, height)
            }
            val direct = RasterSurface(width, height).also { draw(it) }
            val blit = BlitSurface(RasterSurface(width, height)).also { draw(it) }
            assertEquals("$variant ${row ?: "Sound"}: one image a frame", 2, blit.blits)
            for (y in 0 until height) for (x in 0 until width) {
                if (direct.image.getRGB(x, y) != blit.inner.image.getRGB(x, y)) throw AssertionError("$variant ${row ?: "Sound"} ${width}x$height differs at $x,$y")
            }
        }
    }
}
