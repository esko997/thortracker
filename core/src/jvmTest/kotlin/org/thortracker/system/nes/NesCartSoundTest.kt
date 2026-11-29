package org.thortracker.system.nes

import org.thortracker.AllocationBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.system.nes.NesInstrumentView.Row
import org.thortracker.ui.Align
import org.thortracker.ui.Face
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.RasterSurface
import org.thortracker.ui.Surface
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartFont
import org.thortracker.ui.cart.CartSound

/**
 * The NES sound editor in the Cartridge look, for the 2A03 and every expansion chip: its layout on every device's
 * canvas, its touch targets, that a touch makes the same edit as the same touch (or the same button) on the original
 * screen, and that the chip's display keeps to the 2C02's colours.
 */
class NesCartSoundTest {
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

    /** One pane showing the instrument view of [expansion]'s demo through the Cartridge painter, drawn and touched in canvas pixels. */
    private inner class Rig(
        val expansion: NesExpansion = NesExpansion.NONE, chip: NesChip = NesChip.APU, nth: Int = 0, listen: Int = -1,
        val width: Int = 1024, val height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL, palette: Palette = Palette.CARTRIDGE_BASIC, raster: Boolean = false,
        pcm: Boolean = false, blank: Boolean = false,
    ) {
        /** The chip's demo; [pcm] takes the MMC5 song whose PCM lane plays a kit, [blank] an empty song. */
        val session = EditorSession(if (pcm) NesMmc5DemoSong.pcmDemo() else if (blank) expansion.system.blank() else expansion.system.demo())
        val slot = if (pcm) session.song.nes.instruments.indexOfLast { it.pcm.isNotEmpty() } + 1 else NesCartShotsTest.slotOf(session.song, chip, nth)
        val state = ViewState(kind = ViewKind.INSTRUMENT, zoom = zoom, instrument = slot).also {
            it.listenChannel = if (listen >= 0) listen else NesCartShotsTest.listenFor(session.song, slot)
            if (pcm) it.dpcmKey = session.song.nesInstrument(slot)!!.pcm.keys.min()
        }
        val counting = Counting(width, height)
        val pixels = if (raster) RasterSurface(width, height) else null
        var now = 0L
        var frames = 0
        val auditions = ArrayList<Int>()
        var releases = 0
        val pane = PaneView(session, state, 2f, pixels ?: counting, { now }, { frames++ }).also { it.palette = palette; it.controllerFocused = true }
        val painter = NesInstrumentView.cartPainter(pane) as NesCartSoundPainter
        val px get() = pane.px
        val bottom get() = px.h - Cart.FOOTER
        val panel get() = NesSoundFace.panel(state)
        val song get() = session.song

        init {
            session.onAudition = { _, _, s, _ -> auditions += s }
            session.onReleaseAudition = { releases++ }
        }

        fun draw(): Rig {
            pane.motion.beginFrame()
            pixels?.clear()
            px.begin(width, height, state.zoom, full = !pane.palette.basic, nowMs = now)
            counting.scale = px.k
            counting.originX = px.px(0)
            counting.originY = px.py(0)
            pane.controller.normalise()
            painter.draw(px, bottom)
            return this
        }

        /** Shows the Advanced face on [page] with the cursor on [row] (the slot row when null). */
        fun advanced(page: Int = 0, row: Row? = null): Rig {
            panel.advanced = true
            state.envelope = page
            state.instField = if (row == null) 0 else rows().indexOf(row)
            return draw()
        }

        fun rows() = NesInstrumentView.rows(state, session.song)
        fun has(id: Int) = painter.targets.width(id) > 0
        fun left(id: Int) = painter.targets.left(id)
        fun top(id: Int) = painter.targets.top(id)
        fun wide(id: Int) = painter.targets.width(id)
        fun tall(id: Int) = painter.targets.height(id)
        fun cx(id: Int) = left(id) + wide(id) / 2
        fun cy(id: Int) = top(id) + tall(id) / 2
        fun tap(x: Int, y: Int) { assertTrue("touch at $x,$y is taken", painter.down(x, y)); painter.up(x, y); draw() }
        fun tap(id: Int) { assertTrue("target $id is drawn", has(id)); tap(cx(id), cy(id)) }
        fun sound(): NesInstrument = session.song.nesInstrument(state.instrument)!!
        fun rowId(row: Row) = NesCartAdvanced.ROW + row.ordinal
        fun voice() = NesSoundFace.voice(session.song, state)
        fun controls() = NesSoundMacros.controls(voice())

        /** A canvas column of Sound control [i] that gives choice [k], laid out as the painter lays it out. */
        fun choiceX(i: Int, k: Int): Int {
            val id = NesCartSoundPainter.CONTROL + i
            val max = NesSoundFace.maximum(controls()[i], session.song, state)
            val room = wide(id) - 14
            val choices = max + 1
            val chips = choices in 2..NesCartSoundPainter.CHIP_CHOICES && room / choices >= NesCartSoundPainter.CHIP_PITCH
            if (chips) {
                val pitch = minOf(room / choices, 30)
                return left(id) + 10 + k * pitch + pitch / 2
            }
            return left(id) + 10 + 2 + Math.round(k.toFloat() * (room - 2 - 5) / max)
        }
        fun choiceY(i: Int) = top(NesCartSoundPainter.CONTROL + i) + tall(NesCartSoundPainter.CONTROL + i) - 8

        /** A canvas column on [row]'s control that gives [value], found by asking the list as a touch would. */
        fun controlX(row: Row, value: Int): Int {
            val list = if (painter.advanced.registers.shown(row.ordinal)) painter.advanced.registers else painter.advanced.settings
            val y = controlY(row)
            for (x in left(rowId(row)) until left(rowId(row)) + wide(rowId(row))) if (list.controlAt(row.ordinal, x, y) && list.valueAt(row.ordinal, x) == value) return x
            throw AssertionError("no column of $row gives $value")
        }
        fun controlY(row: Row): Int {
            val list = if (painter.advanced.registers.shown(row.ordinal)) painter.advanced.registers else painter.advanced.settings
            val id = rowId(row)
            val x = left(id) + wide(id) - 30
            for (y in top(id) until top(id) + tall(id)) if (list.controlAt(row.ordinal, x, y) && list.controlAt(row.ordinal, x, y + 3)) return y + 3
            throw AssertionError("$row shows no control")
        }

        /** The colour of canvas pixel ([x], [y]) of the last frame. */
        fun pixel(x: Int, y: Int): Int = pixels!!.image.getRGB(px.px(x).toInt() + px.k / 2, px.py(y).toInt() + px.k / 2)
    }

    private val displays = listOf(
        Triple(1024, 768, PaneZoom.NORMAL), Triple(1280, 800, PaneZoom.NORMAL), Triple(1920, 1080, PaneZoom.NORMAL),
        Triple(1240, 1080, PaneZoom.NORMAL), Triple(1280, 800, PaneZoom.SMALL),
    )

    /** A song, a chip whose sound to show, and a channel to hear it on: one for every voice of every chip. */
    private class Case(val expansion: NesExpansion, val chip: NesChip, val listen: Int, val voice: NesVoice, val nth: Int = 0, val pcm: Boolean = false)

    private val voices = listOf(
        Case(NesExpansion.NONE, NesChip.APU, 0, NesVoice.PULSE),
        Case(NesExpansion.NONE, NesChip.APU, 2, NesVoice.TRIANGLE, 3),
        Case(NesExpansion.NONE, NesChip.APU, 3, NesVoice.NOISE, 6),
        Case(NesExpansion.NONE, NesChip.APU, 4, NesVoice.DPCM, 9),
        Case(NesExpansion.VRC6, NesChip.VRC6, 5, NesVoice.VRC6_PULSE),
        Case(NesExpansion.VRC6, NesChip.VRC6, 7, NesVoice.SAW),
        Case(NesExpansion.VRC7, NesChip.VRC7, 5, NesVoice.VRC7),
        Case(NesExpansion.MMC5, NesChip.APU, 5, NesVoice.PULSE),
        Case(NesExpansion.MMC5, NesChip.APU, 7, NesVoice.PCM),
        Case(NesExpansion.MMC5, NesChip.APU, 7, NesVoice.PCM, pcm = true),
        Case(NesExpansion.n163(4), NesChip.N163, 5, NesVoice.N163),
        Case(NesExpansion.FDS, NesChip.FDS, 5, NesVoice.FDS),
        Case(NesExpansion.S5B, NesChip.S5B, 5, NesVoice.SSG),
        Case(NesExpansion.EPSM, NesChip.EPSM, 5, NesVoice.SSG),
        Case(NesExpansion.EPSM, NesChip.EPSM, 8, NesVoice.EPSM_FM, 4),
        Case(NesExpansion.EPSM, NesChip.EPSM, 14, NesVoice.RHYTHM),
    )

    /** A song and a chip of it: every chip's Advanced pages are walked through these. */
    private val chips = listOf(
        NesExpansion.NONE to NesChip.APU, NesExpansion.VRC6 to NesChip.VRC6, NesExpansion.VRC7 to NesChip.VRC7, NesExpansion.MMC5 to NesChip.APU,
        NesExpansion.n163(4) to NesChip.N163, NesExpansion.FDS to NesChip.FDS, NesExpansion.S5B to NesChip.S5B, NesExpansion.EPSM to NesChip.EPSM,
    )

    private fun rig(c: Case, width: Int = 1024, height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL, palette: Palette = Palette.CARTRIDGE_BASIC, raster: Boolean = false) =
        Rig(c.expansion, c.chip, c.nth, c.listen, width, height, zoom, palette, raster, c.pcm).draw()

    private fun clean(r: Rig, where: String) {
        assertEquals("$where: only rectangles", 0, r.counting.other)
        assertEquals("$where: nothing outside the pane", 0, r.counting.outside)
        assertEquals("$where: whole canvas pixels", 0, r.counting.ragged)
    }

    // ---- layout ------------------------------------------------------------------------------------------------

    @Test
    fun theSoundFaceShowsEveryVoiceOnEveryCanvas() {
        for ((w, h, zoom) in displays) for (c in voices) {
            val r = rig(c, w, h, zoom)
            val where = "${r.px.w}x${r.px.h} ${c.expansion} ${c.voice}"
            assertEquals(where, c.voice, r.voice())
            clean(r, where)
            val specs = r.controls()
            assertEquals(where, specs.size, r.painter.controlCount)
            val chrome = r.painter.chrome
            for (i in specs.indices) {
                val id = NesCartSoundPainter.CONTROL + i
                assertTrue("$where: control $i is drawn", r.has(id))
                assertTrue("$where: control $i is inside the pane", r.left(id) >= 8 && r.left(id) + r.wide(id) <= r.px.w - 7)
                assertTrue("$where: control $i is under the display and over the description", r.top(id) >= chrome.top && r.top(id) + r.tall(id) <= chrome.bottom)
                for (k in 0 until i) {
                    val other = NesCartSoundPainter.CONTROL + k
                    val apart = r.left(other) + r.wide(other) <= r.left(id) || r.left(id) + r.wide(id) <= r.left(other) ||
                        r.top(other) + r.tall(other) <= r.top(id) || r.top(id) + r.tall(id) <= r.top(other)
                    assertTrue("$where: controls $k and $i do not overlap", apart)
                }
            }
            val d = r.painter.display
            assertTrue("$where: the display has room: ${d[2]}x${d[3]}", d[2] >= 300 && d[3] >= 90)
            assertTrue("$where: the picture is on the tile grid", r.painter.signal.tileColumns >= 36 && r.painter.signal.tileRows >= 8)
            assertTrue("$where: both tabs", r.has(CartSound.TAB) && r.has(CartSound.TAB + 1))
            assertTrue("$where: slots", r.painter.slotCount >= 12 && r.has(CartSound.SLOT))
        }
    }

    @Test
    fun theAdvancedFaceShowsEveryPageOnEveryCanvas() {
        for ((w, h, zoom) in displays) for ((expansion, chip) in chips) {
            val r = Rig(expansion, chip, width = w, height = h, zoom = zoom)
            val pages = NesInstrumentView.pages(r.song, r.state)
            for (page in 0 until pages) {
                r.advanced(page)
                val where = "${r.px.w}x${r.px.h} $expansion $chip page $page"
                clean(r, where)
                for (i in 0 until pages) assertTrue("$where: tab $i", r.has(NesCartAdvanced.PAGE + i))
                assertFalse("$where: no more tabs", r.has(NesCartAdvanced.PAGE + pages))
                val last = NesCartAdvanced.PAGE + pages - 1
                assertTrue("$where: the tabs fit the band", r.left(last) + r.wide(last) <= r.px.w - 8)
                // The cursor can stand on every row, and the row it stands on is on screen: in the list, or where the
                // D-pad finds it, the page tabs on the band and the steps, samples or table on the display.
                val rows = r.rows()
                for (f in 1 until rows.size) {
                    r.state.instField = f
                    r.draw()
                    val row = rows[f]
                    val id = when (row) {
                        Row.ENVELOPE -> NesCartAdvanced.PAGE + page
                        Row.STEPS -> NesCartAdvanced.PLOT
                        Row.WAVE_SAMPLES -> NesCartAdvanced.WAVE
                        Row.MOD_TABLE -> NesCartAdvanced.MOD
                        else -> r.rowId(row)
                    }
                    assertTrue("$where: $row is on screen under the cursor", r.has(id))
                    assertTrue("$where: $row is above the description", r.top(id) + r.tall(id) <= r.painter.chrome.bottom + 1)
                    if (row == Row.ENVELOPE || NesInstrumentView.onDisplay(row)) assertFalse("$where: the list leaves $row to the screen", r.has(r.rowId(row)))
                }
                clean(r, where)
            }
        }
    }

    @Test
    fun theSlotStripFollowsTheSelectionThroughAllSixtyFourSlots() {
        val r = Rig().draw()
        for (slot in listOf(1, 14, 15, 40, 64, 33, 2)) {
            r.state.instrument = slot
            r.draw()
            assertTrue("slot $slot is on the strip", slot - 1 in r.painter.slotScroll until r.painter.slotScroll + r.painter.slotCount)
        }
    }

    @Test
    fun everyDescriptionCanBeSetInTheTypefaceAndFitsTwoLinesOnTheSmallestCanvas() {
        // Every sentence the description line can say, on every row of every page of every chip and every Sound
        // control of every voice: each letter is one the typeface has, and none needs more than the line's two rows
        // on the smallest canvas (where the classic editor's sentence is too long, a shorter one stands in).
        val long = ArrayList<String>()
        fun check(r: Rig, where: String) {
            val text = r.painter.words
            assertTrue("$where says something", text.isNotEmpty())
            for (ch in text) assertTrue("$where: '$ch' of \"$text\" is in the typeface", CartFont.has(ch))
            if (r.painter.chrome.descriptionLines(r.px, text) > 2) long += "$where: $text"
        }
        for (c in voices) {
            val r = rig(c)
            for (field in listOf(-1, 1) + r.controls().indices.map { it + 2 }) {
                r.state.instField = field
                r.draw()
                check(r, "${c.expansion} ${c.voice} field $field")
            }
        }
        for ((expansion, chip) in chips) {
            val r = Rig(expansion, chip)
            for (page in 0 until NesInstrumentView.pages(r.song, r.state)) {
                r.advanced(page)
                for (f in 0 until r.rows().size) {
                    r.state.instField = f
                    r.draw()
                    check(r, "$expansion $chip page $page ${r.rows()[f]}")
                }
            }
        }
        assertTrue("cut on the smallest canvas: $long", long.isEmpty())
    }

    @Test
    fun fullAtRestDrawsThePixelsOfBasic() {
        for (c in listOf(voices[0], voices[3], voices[9], voices[13])) for (advanced in listOf(false, true)) {
            val basic = Rig(c.expansion, c.chip, c.nth, c.listen, palette = Palette.CARTRIDGE_BASIC, raster = true)
            val full = Rig(c.expansion, c.chip, c.nth, c.listen, palette = Palette.CARTRIDGE, raster = true)
            for (r in listOf(basic, full)) {
                if (advanced) r.advanced(0, Row.LENGTH) else r.draw()
                // 60 s on: every effect is over, and the blink is in its resting half.
                r.now = 60_000
                r.draw()
            }
            for (y in 0 until basic.bottom) for (x in 0 until basic.px.w) {
                if (basic.pixel(x, y) != full.pixel(x, y)) throw AssertionError("${c.voice} ${if (advanced) "Advanced" else "Sound"}: Full differs from Basic at $x,$y")
            }
        }
    }

    @Test
    fun aWholePaneIsDrawnInTheCartridgeLookWithNoPlatformText() {
        for ((expansion, chip) in chips) for (advanced in listOf(false, true)) {
            val surface = Counting(1024, 768)
            val session = EditorSession(expansion.system.demo())
            val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = NesCartShotsTest.slotOf(session.song, chip, 0))
            NesSoundFace.panel(state).advanced = advanced
            val pane = PaneView(session, state, 1f, surface, { 0L }, {})
            pane.palette = Palette.CARTRIDGE
            pane.draw(1024, 768)
            assertTrue("$expansion $chip: drawn", surface.rects > 100)
            assertEquals("$expansion $chip: rectangles only", 0, surface.other)
        }
    }

    // ---- touch: the Sound face ---------------------------------------------------------------------------------

    @Test
    fun aTapOnATabSwitchesFacesAndBack() {
        val r = Rig().draw()
        r.tap(CartSound.TAB + 1)
        assertTrue(r.panel.advanced)
        assertTrue("the Advanced face has its band", r.has(NesCartAdvanced.PAGE))
        r.tap(CartSound.TAB)
        assertFalse(r.panel.advanced)
        assertTrue(r.has(NesCartSoundPainter.CONTROL))
    }

    @Test
    fun aTapOnASlotSelectsItOnEitherFace() {
        val r = Rig().draw()
        r.state.instField = 3
        r.tap(CartSound.SLOT + 4)
        assertEquals(r.painter.slotScroll + 5, r.state.instrument)
        assertEquals("the Sound face keeps its control", 3, r.state.instField)
        assertEquals(r.state.instrument, r.session.selection.instrument)
        r.tap(CartSound.NEXT)
        assertEquals(6, r.state.instrument)
        r.tap(CartSound.PREVIOUS)
        assertEquals(5, r.state.instrument)

        r.advanced(0, Row.LENGTH)
        r.tap(CartSound.SLOT + 2)
        assertEquals(r.painter.slotScroll + 3, r.state.instrument)
        assertEquals("the Advanced face puts the cursor on the slot, as the original does", 0, r.state.instField)
        assertEquals(r.state.instrument, r.session.selection.instrument)
    }

    @Test
    fun aChoiceOnASoundControlIsTheRecipesEditAndOneUndoStep() {
        for (c in voices) {
            val r = rig(c)
            val specs = r.controls()
            for (i in specs.indices) {
                val spec = specs[i]
                if (spec == NesSoundControl.VOICE || spec == NesSoundControl.KEY) continue
                val before = r.sound()
                if (!NesSoundMacros.enabled(spec, before, c.voice, r.state.dpcmKey)) continue
                val max = NesSoundFace.maximum(spec, r.song, r.state)
                if (max <= 0) continue
                val old = NesSoundMacros.value(spec, before, c.voice, r.state.dpcmKey)
                val first = if (old == 0) max else 0
                val second = if (old == max / 2) max else max / 2
                val where = "${c.expansion} ${c.voice} $spec"
                val sampleCount = NesSoundFace.maximum(NesSoundControl.SAMPLE, r.song, r.state)
                // One drag over two choices: the sound is the recipe applied to the sound as it was, and one undo takes it all back.
                assertTrue(where, r.painter.down(r.choiceX(i, first), r.choiceY(i)))
                assertEquals("$where: the cursor moves to the control", i + 2, r.state.instField)
                assertEquals("$where: choice $first", NesSoundMacros.apply(spec, before, c.voice, first, r.state.dpcmKey, sampleCount), r.sound())
                r.painter.move(r.choiceX(i, second), r.choiceY(i))
                assertEquals("$where: choice $second", NesSoundMacros.apply(spec, before, c.voice, second, r.state.dpcmKey, sampleCount), r.sound())
                r.painter.up(r.choiceX(i, second), r.choiceY(i))
                assertNotEquals("$where changed the sound", before, r.sound())
                assertEquals(where, "Set ${spec.label}", r.session.undoLabel)
                r.session.undo()
                assertEquals("$where: one undo step", before, r.sound())
                r.draw()
            }
        }
    }

    @Test
    fun theVoiceControlChoosesTheChannelListenPlaysOn() {
        val r = Rig().draw()
        assertEquals(NesSoundControl.VOICE, r.controls()[0])
        r.tap(r.choiceX(0, 2), r.choiceY(0))
        assertEquals(2, r.state.listenChannel)
        assertEquals(NesVoice.TRIANGLE, r.voice())
        assertEquals("the triangle has three controls", 3, r.painter.controlCount)
        r.tap(r.choiceX(0, 3), r.choiceY(0))
        assertEquals(NesVoice.NOISE, r.voice())
        // Crossing to another chip's channel converts the sound, as the original's Voice control does.
        val v = Rig(NesExpansion.VRC6, NesChip.APU).draw()
        assertEquals(NesChip.APU, v.sound().chip)
        v.tap(v.choiceX(0, 7), v.choiceY(0))
        assertEquals(7, v.state.listenChannel)
        assertEquals(NesChip.VRC6, v.sound().chip)
        assertEquals(NesVoice.SAW, v.voice())
    }

    @Test
    fun aTouchOnTheSoundFaceUsesUpAHeldEditAndIsHeardWhileListenIsHeld() {
        val r = Rig().draw()
        r.pane.controller.press(Action.EDIT)
        assertTrue(r.pane.controller.editHeld)
        val contour = r.controls().indexOf(NesSoundControl.CONTOUR)
        assertTrue(r.painter.down(r.choiceX(contour, 1), r.choiceY(contour)))
        assertTrue("the held Edit is blocked until it is released, as on the original face", r.panel.editBlocked)
        r.painter.up(0, 0)
        r.pane.controller.release(Action.EDIT)
        r.session.undo()
        // With Listen held, a change is heard at once.
        r.pane.controller.press(Action.AUDITION)
        val heard = r.auditions.size
        assertTrue(r.painter.down(r.choiceX(contour, 3), r.choiceY(contour)))
        assertTrue("the changed sound is played again", r.auditions.size > heard)
        r.painter.up(0, 0)
        r.pane.controller.release(Action.AUDITION)
    }

    @Test
    fun aDisabledControlOnlyTakesTheCursor() {
        // DPCM on a key that plays no sample: Speed has nothing to set.
        val r = Rig(listen = 4).draw()
        assertEquals(NesVoice.DPCM, r.voice())
        val speed = r.controls().indexOf(NesSoundControl.RATE)
        val before = r.sound()
        assertFalse(NesSoundMacros.enabled(NesSoundControl.RATE, before, NesVoice.DPCM, r.state.dpcmKey))
        r.tap(r.cx(NesCartSoundPainter.CONTROL + speed), r.choiceY(speed))
        assertEquals(speed + 2, r.state.instField)
        assertTrue(before === r.sound())
    }

    @Test
    fun theListenButtonHoldsTheSoundWhileItIsTouched() {
        val r = Rig().draw()
        assertTrue(r.painter.down(r.cx(CartSound.LISTEN), r.cy(CartSound.LISTEN)))
        assertEquals(listOf(r.state.instrument), r.auditions)
        assertTrue(r.pane.controller.auditionHeld)
        r.painter.up(0, 0)
        assertFalse(r.pane.controller.auditionHeld)
        assertTrue(r.releases > 0)
    }

    @Test
    fun aTapOnTheNameAsksForItsText() {
        val r = Rig().draw()
        var asked = 0
        r.session.onMenuRequest = { asked++ }
        r.tap(CartSound.NAME)
        assertEquals("the text popup is asked for", 1, asked)
        assertEquals(1, r.state.instField)
    }

    // ---- touch: the Advanced face ------------------------------------------------------------------------------

    @Test
    fun aTapOnAPageTabShowsThePage() {
        for ((expansion, chip) in chips) {
            val r = Rig(expansion, chip).advanced()
            val pages = NesInstrumentView.pages(r.song, r.state)
            for (page in pages - 1 downTo 0) {
                r.tap(NesCartAdvanced.PAGE + page)
                assertEquals("$expansion $chip", page, r.state.envelope)
            }
        }
    }

    @Test
    fun aTapOnARowMovesTheCursorThereAndASliderSetsItsValue() {
        val r = Rig(nth = 2).advanced(0, Row.NAME)
        r.tap(r.left(r.rowId(Row.LOOP)) + 20, r.cy(r.rowId(Row.LOOP)))
        assertEquals(Row.LOOP, NesInstrumentView.row(r.state, r.song))
        // The focused row shows its slider: dragging it sets the length, in one undo step.
        r.tap(r.left(r.rowId(Row.LENGTH)) + 20, r.top(r.rowId(Row.LENGTH)) + 3)
        val before = r.sound()
        val y = r.controlY(Row.LENGTH)
        val list = r.painter.advanced.settings
        val x1 = r.left(r.rowId(Row.LENGTH)) + r.wide(r.rowId(Row.LENGTH)) / 3
        val x2 = r.left(r.rowId(Row.LENGTH)) + r.wide(r.rowId(Row.LENGTH)) / 2
        val first = list.valueAt(Row.LENGTH.ordinal, x1)
        val second = list.valueAt(Row.LENGTH.ordinal, x2)
        assertTrue("the slider reaches different lengths", first in 1 until second)
        assertTrue(r.painter.down(x1, y))
        assertEquals(first, r.sound().volume.values.size)
        r.painter.move(x2, y)
        assertEquals(second, r.sound().volume.values.size)
        assertEquals(NesEnvelopes.withLength(NesEnvelopeKind.VOLUME, NesEnvelopes.withLength(NesEnvelopeKind.VOLUME, before.volume, first, NesChip.APU), second, NesChip.APU), r.sound().volume)
        r.painter.up(0, 0)
        assertEquals("Set volume length", r.session.undoLabel)
        r.session.undo()
        assertEquals(before, r.sound())
    }

    @Test
    fun listenOnIsChosenOnItsSliderWithoutTouchingTheSong() {
        val r = Rig().advanced(0, Row.LISTEN)
        val song = r.song
        r.tap(r.controlX(Row.LISTEN, 3), r.controlY(Row.LISTEN))
        assertEquals(3, r.state.listenChannel)
        assertTrue(song === r.song)
    }

    @Test
    fun drawingOnTheStepsSetsThemInOneUndoStep() {
        val r = Rig(nth = 2).advanced(0, Row.LENGTH)
        val plot = r.painter.advanced.envelope.plot
        assertTrue(r.has(NesCartAdvanced.PLOT))
        val before = r.sound()
        val x0 = plot.columnOf(0) + 1
        val x2 = plot.columnOf(2) + 1
        assertTrue(r.painter.down(x0, plot.rowOf(4)))
        assertEquals("the cursor goes to the steps", Row.STEPS, NesInstrumentView.row(r.state, r.song))
        assertEquals(4, r.sound().volume.values[0])
        r.painter.move(x2, plot.rowOf(9))
        assertEquals(9, r.sound().volume.values[2])
        assertEquals(2, r.state.envStep)
        r.painter.up(x2, plot.rowOf(9))
        assertEquals("Draw volume", r.session.undoLabel)
        r.session.undo()
        assertEquals(before, r.sound())
    }

    @Test
    fun theSampleDeckTakesTheClassicTaps() {
        val r = Rig(nth = 9).advanced(NesInstrumentView.DPCM_PAGE, Row.NAME)
        val keys = r.sound().dpcm.keys.sorted()
        assertTrue("the drum kit maps keys", keys.size >= 3)
        assertTrue(r.has(NesCartAdvanced.KEYS) && r.has(NesCartAdvanced.SAMPLES))
        // The third key of the list.
        r.tap(r.cx(NesCartAdvanced.KEYS), r.top(NesCartAdvanced.KEYS) + 2 * NesCartSamples.LINE + 4)
        assertEquals(keys[2], r.state.dpcmKey)
        assertEquals(Row.KEY, NesInstrumentView.row(r.state, r.song))
        assertEquals("the sample list follows the key", r.sound().dpcm.getValue(keys[2]).sample, r.state.dpcmSample)
        // The second sample of the song.
        r.tap(r.cx(NesCartAdvanced.SAMPLES), r.top(NesCartAdvanced.SAMPLES) + NesCartSamples.LINE + 4)
        assertEquals(1, r.state.dpcmSample)
        assertEquals(Row.SAMPLES, NesInstrumentView.row(r.state, r.song))
        // Add opens the menu, as the classic row does.
        var menus = 0
        r.session.onMenuRequest = { menus++ }
        r.tap(r.rowId(Row.ADD))
        assertEquals(Row.ADD, NesInstrumentView.row(r.state, r.song))
        assertEquals(1, menus)
    }

    @Test
    fun aTapOnAVrc7CellSelectsItsFieldAndOperator() {
        val r = Rig(NesExpansion.VRC7, NesChip.VRC7).advanced(NesInstrumentView.FM_PAGE, Row.PATCH)
        val g = NesCartVrc7.PARAMS.indexOf(Vrc7Param.AR)
        r.tap(NesCartAdvanced.CELL + g * 4 + 1)
        assertEquals(Row.FM_AR, NesInstrumentView.row(r.state, r.song))
        assertEquals(1, r.state.programField)
        r.tap(NesCartAdvanced.CELL + g * 4)
        assertEquals(0, r.state.programField)
        // The field's label takes the cursor too.
        r.tap(r.rowId(Row.FM_KSL))
        assertEquals(Row.FM_KSL, NesInstrumentView.row(r.state, r.song))
    }

    @Test
    fun aTapOnAnEpsmExpertCellSelectsItsFieldAndOperator() {
        val r = Rig(NesExpansion.EPSM, NesChip.EPSM, nth = 4, listen = 8).advanced(NesInstrumentView.EPSM_EXPERT_PAGE, Row.OPN_RAW_ALGORITHM)
        val g = NesCartEpsmFm.GRID.indexOf(Row.OPN_OP_TL)
        r.tap(NesCartAdvanced.CELL + g * 4 + 2)
        assertEquals(Row.OPN_OP_TL, NesInstrumentView.row(r.state, r.song))
        assertEquals(2, r.state.programField)
        // A curated row takes the cursor on the FM page.
        r.advanced(NesInstrumentView.EPSM_FM_PAGE, Row.OPN_PRESET)
        r.tap(r.rowId(Row.OPN_FEEDBACK))
        assertEquals(Row.OPN_FEEDBACK, NesInstrumentView.row(r.state, r.song))
    }

    @Test
    fun aWaveBoxShowsItsWaveAndAFingerDrawsTheSamples() {
        for ((expansion, chip) in listOf(NesExpansion.n163(4) to NesChip.N163, NesExpansion.FDS to NesChip.FDS)) {
            val r = Rig(expansion, chip)
            // Give the sound three waves, so the sequence has boxes to tap.
            if (chip == NesChip.FDS) r.session.editNesFds(r.state.instrument, "Fixture") { FdsEdits.withCount(it, 3) }
            else r.session.editNesWave(r.state.instrument, "Fixture") { N163Waves.withCount(it, 3, N163Waves.ram(r.song)) }
            r.advanced(NesInstrumentView.WAVE_PAGE, Row.WAVE_PRESET)
            r.tap(NesCartAdvanced.THUMB + 2)
            assertEquals("$chip", 2, r.state.wave)
            assertEquals(Row.WAVE_INDEX, NesInstrumentView.row(r.state, r.song))
            val plot = r.painter.advanced.waves.plot
            assertTrue("$chip: the samples are on screen", r.has(NesCartAdvanced.WAVE))
            val before = r.sound()
            val top = if (chip == NesChip.FDS) 63 else 15
            val x = plot.graphX + plot.graphWidth / 2
            val column = plot.sampleAt(x)
            assertTrue(r.painter.down(x, plot.row(top)))
            r.painter.move(plot.graphX, plot.row(0))
            r.painter.up(plot.graphX, plot.row(0))
            val waves = if (chip == NesChip.FDS) r.sound().fds.waves else r.sound().wave.waves
            assertEquals("$chip: the top of the plot is the top level", top, waves[2][column])
            assertEquals("$chip: the foot of the plot is 0", 0, waves[2][0])
            assertEquals(Row.WAVE_SAMPLES, NesInstrumentView.row(r.state, r.song))
            assertEquals("Draw wave", r.session.undoLabel)
            r.session.undo()
            assertEquals("$chip: one undo step", before, r.sound())
        }
    }

    @Test
    fun aFingerDrawsTheModulationTable() {
        val r = Rig(NesExpansion.FDS, NesChip.FDS).advanced(NesInstrumentView.MOD_PAGE, Row.MOD_PRESET)
        val plot = r.painter.advanced.modulation.plot
        assertTrue(r.has(NesCartAdvanced.MOD))
        val before = r.sound()
        val x = plot.graphX + plot.graphWidth * 5 / 32 + 1
        assertEquals(5, plot.sampleAt(x))
        val want = plot.levelAt(plot.row(40))
        assertTrue("a touch lands near the level aimed at", want in 38..42)
        assertTrue(r.painter.down(x, plot.row(40)))
        assertEquals(want, r.sound().fds.modulation[5])
        assertEquals(5, r.state.programField)
        assertEquals(Row.MOD_TABLE, NesInstrumentView.row(r.state, r.song))
        r.painter.move(x, plot.row(-64))
        assertEquals(-64, r.sound().fds.modulation[5])
        r.painter.up(x, plot.row(-64))
        assertEquals("Draw mod table", r.session.undoLabel)
        r.session.undo()
        assertEquals(before, r.sound())
    }

    // ---- motion ------------------------------------------------------------------------------------------------

    @Test
    fun basicNeverAsksForAFrameAndFullSettles() {
        val basic = Rig(nth = 2).draw()
        basic.frames = 0
        basic.state.instrument = 3; basic.state.instField = 3; basic.draw()
        basic.session.editNesInstrument(3, "t") { it.copy(duty = NesEnvelope(listOf(1))) }; basic.draw()
        basic.pane.controller.press(Action.AUDITION); basic.draw(); basic.now += 100; basic.draw()
        basic.pane.controller.release(Action.AUDITION)
        basic.advanced(0, Row.STEPS)
        basic.session.editNesEnvelope(3, NesEnvelopeKind.VOLUME, "t") { NesEnvelopes.withValue(NesEnvelopeKind.VOLUME, it, 0, 3) }; basic.draw()
        basic.advanced(NesInstrumentView.DPCM_PAGE, Row.KEY); basic.state.dpcmKey = 40; basic.draw()
        assertEquals("Basic draws only when something changes", 0, basic.frames)

        val full = Rig(nth = 2, palette = Palette.CARTRIDGE).draw()
        full.now = 10_000; full.draw()
        full.frames = 0
        full.draw()
        assertEquals("a settled Full screen is still", 0, full.frames)
        full.state.instrument = 2; full.draw() // slot bump, new description
        assertTrue(full.frames > 0)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals("every effect is over within a second", 0, full.frames)
        full.session.editNesInstrument(2, "t") { it.copy(duty = NesEnvelope(listOf(3))) }; full.draw() // value flash
        assertTrue(full.frames > 0)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals(0, full.frames)
    }

    @Test
    fun aSettledFrameAllocatesNothingToSpeakOf() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        fun measure(r: Rig, where: String) {
            r.now = 60_000
            r.draw()
            repeat(300) { r.painter.draw(r.px, r.bottom) }
            r.counting.rects = 0
            // The least of three rounds: the JVM now and then charges a one-off few kilobytes of its own to the thread.
            var perFrame = Long.MAX_VALUE
            repeat(3) {
                val before = bean.getThreadAllocatedBytes(thread)
                repeat(200) { r.painter.draw(r.px, r.bottom) }
                perFrame = minOf(perFrame, (bean.getThreadAllocatedBytes(thread) - before) / 200)
            }
            println("nes-cart-alloc $where: $perFrame bytes a frame, ${r.counting.rects / 200} rectangles")
            assertTrue("$where allocates $perFrame bytes a frame", perFrame <= AllocationBudget.bytes)
        }
        for ((w, h, zoom) in listOf(displays[0], displays[4])) {
            for (c in voices) measure(rig(c, w, h, zoom, Palette.CARTRIDGE), "${w}x$h ${c.expansion} Sound ${c.voice}")
            for ((expansion, chip) in chips) {
                val r = Rig(expansion, chip, width = w, height = h, zoom = zoom, palette = Palette.CARTRIDGE)
                for (page in 0 until NesInstrumentView.pages(r.song, r.state)) {
                    r.advanced(page)
                    r.state.instField = r.rows().size - 1
                    measure(r, "${w}x$h $expansion $chip page $page")
                }
            }
        }
    }

    @Test
    fun theControllersOwnFrameWorkAllocatesNothingEither() {
        // The view's normalise() runs before every frame: its row lists are made once, not each time, and the shown
        // wave is kept inside the sound without building anything.
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        for ((expansion, chip) in chips) {
            val r = Rig(expansion, chip)
            for (page in 0 until NesInstrumentView.pages(r.song, r.state)) {
                r.advanced(page)
                repeat(300) { NesInstrumentView.normalise(r.pane.controller) }
                // The least of three rounds: the JVM now and then charges a one-off few kilobytes of its own to the thread.
                var perCall = Long.MAX_VALUE
                repeat(3) {
                    val before = bean.getThreadAllocatedBytes(thread)
                    repeat(200) { NesInstrumentView.normalise(r.pane.controller) }
                    perCall = minOf(perCall, (bean.getThreadAllocatedBytes(thread) - before) / 200)
                }
                assertTrue("$expansion $chip page $page: normalise allocates $perCall bytes", perCall <= AllocationBudget.bytes)
            }
        }
    }

    @Test
    fun theRowListsAreWhatTheyWereBeforeTheyWereMadeOnce() {
        // rows() no longer builds its lists on every call; what it answers has not changed.
        val head = listOf(Row.SLOT, Row.NAME)
        val volume = listOf(Row.LISTEN, Row.ENVELOPE, Row.LENGTH, Row.LOOP, Row.RELEASE, Row.STEPS)
        val pitch = listOf(Row.LISTEN, Row.ENVELOPE, Row.LENGTH, Row.LOOP, Row.MODE, Row.STEPS)
        val plain = Rig().advanced(0)
        assertEquals(head + volume, plain.rows())
        assertEquals(head + pitch, plain.advanced(2).rows())
        assertEquals("the MMC5's pulses play 2A03 sounds: no Chip row", head + volume, Rig(NesExpansion.MMC5, NesChip.APU).advanced(0).rows())
        assertEquals(head + listOf(Row.CHIP, Row.SAW) + volume, Rig(NesExpansion.VRC6, NesChip.VRC6).advanced(0).rows())
        assertEquals(head + listOf(Row.CHIP) + volume, Rig(NesExpansion.VRC6, NesChip.APU).advanced(0).rows())
        assertEquals(head + listOf(Row.CHIP) + pitch, Rig(NesExpansion.S5B, NesChip.S5B).advanced(2).rows())
        assertTrue("the same list every call", Rig(NesExpansion.FDS, NesChip.FDS).advanced(1).let { it.rows() === it.rows() })
    }

    // ---- the display -------------------------------------------------------------------------------------------

    /** Every pixel inside the display's frame, below its outline, edge and corner shade. */
    private fun displayColours(r: Rig, where: String) {
        val d = r.painter.display
        if (d[2] <= 0) return
        for (y in d[1] + 2 until d[1] + d[3] - 2) for (x in d[0] + 2 until d[0] + d[2] - 2) {
            val colour = r.pixel(x, y)
            if (!NesCartPpu.has(colour)) throw AssertionError("$where: ${Integer.toHexString(colour)} at $x,$y of the display is not a 2C02 colour")
        }
    }

    @Test
    fun theDisplayIsDrawnOnlyInTheColoursOfThe2C02() {
        assertEquals("the 2C02 shows 54 different colours", 54, NesCartPpu.DISTINCT.size)
        for ((w, h, zoom) in listOf(displays[0], displays[2])) {
            for (c in voices) {
                val r = rig(c, w, h, zoom, Palette.CARTRIDGE, raster = true)
                r.now = 60_000
                r.draw()
                displayColours(r, "${r.px.w}x${r.px.h} ${c.expansion} Sound ${c.voice}")
            }
            for ((expansion, chip) in chips) {
                val r = Rig(expansion, chip, width = w, height = h, zoom = zoom, palette = Palette.CARTRIDGE, raster = true)
                for (page in 0 until NesInstrumentView.pages(r.song, r.state)) {
                    // The cursor on the last row: the steps, the samples, the table. (The FM kit frames an operator in
                    // the app's own gold, so the Expert grid is looked at with the cursor on a whole-patch row.)
                    r.advanced(page)
                    val rows = r.rows()
                    r.state.instField = if (rows.last() == Row.OPN_OP_SSG || NesInstrumentView.FM_PARAMS.containsKey(rows.last())) 4 else rows.size - 1
                    r.now = 60_000
                    r.draw()
                    displayColours(r, "${r.px.w}x${r.px.h} $expansion $chip page $page")
                }
            }
        }
    }

    @Test
    fun theSoundFacePicturesKeepToThreeColoursAndTheBackgroundATile() {
        // The pictures the editor draws itself are laid out as a Famicom screen is: no 8-pixel tile holds more than
        // the background and three colours. (The FM kit's diagram is drawn with slopes and is not held to it.)
        for ((w, h, zoom) in listOf(displays[0], displays[1], displays[2])) for (c in voices) {
            if (c.voice == NesVoice.VRC7 || c.voice == NesVoice.EPSM_FM) continue
            val r = rig(c, w, h, zoom, Palette.CARTRIDGE, raster = true)
            r.now = 60_000
            r.draw()
            val s = r.painter.signal
            val seen = IntArray(8)
            for (ty in 0 until s.tileRows) for (tx in 0 until s.tileColumns) {
                var count = 0
                for (y in 0 until 8) for (x in 0 until 8) {
                    val colour = r.pixel(s.tileX + tx * 8 + x, s.tileY + ty * 8 + y)
                    if (colour == NesCartPpu.BLACK) continue
                    var known = false
                    for (i in 0 until count) if (seen[i] == colour) known = true
                    if (!known && count < seen.size) seen[count++] = colour
                }
                assertTrue("${r.px.w}x${r.px.h} ${c.expansion} ${c.voice}: tile $tx,$ty has $count colours over the background", count <= 3)
            }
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
        val cases = listOf(
            Triple(NesExpansion.NONE, NesChip.APU, -1), Triple(NesExpansion.NONE, NesChip.APU, 0), Triple(NesExpansion.NONE, NesChip.APU, NesInstrumentView.DPCM_PAGE),
            Triple(NesExpansion.VRC7, NesChip.VRC7, NesInstrumentView.FM_PAGE), Triple(NesExpansion.n163(4), NesChip.N163, NesInstrumentView.WAVE_PAGE),
            Triple(NesExpansion.FDS, NesChip.FDS, NesInstrumentView.MOD_PAGE), Triple(NesExpansion.S5B, NesChip.S5B, NesInstrumentView.S5B_ENV_PAGE),
            Triple(NesExpansion.EPSM, NesChip.EPSM, NesInstrumentView.EPSM_EXPERT_PAGE), Triple(NesExpansion.EPSM, NesChip.EPSM, -1),
        )
        for ((expansion, chip, page) in cases) for ((width, height) in listOf(1024 to 768, 1280 to 800)) {
            fun draw(surface: Surface) {
                var now = 0L
                val session = EditorSession(expansion.system.demo())
                val slot = NesCartShotsTest.slotOf(session.song, chip, 0)
                val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = slot)
                state.listenChannel = NesCartShotsTest.listenFor(session.song, slot)
                if (page >= 0) { NesSoundFace.panel(state).advanced = true; state.envelope = page; state.instField = 3 }
                val pane = PaneView(session, state, 1f, surface, { now }, {})
                pane.palette = Palette.CARTRIDGE
                pane.controllerFocused = true
                pane.draw(width, height)
                now = 60_000L
                pane.draw(width, height)
            }
            val direct = RasterSurface(width, height).also { draw(it) }
            val blit = BlitSurface(RasterSurface(width, height)).also { draw(it) }
            val where = "$expansion $chip ${if (page < 0) "Sound" else "page $page"}"
            assertEquals("$where: one image a frame", 2, blit.blits)
            for (y in 0 until height) for (x in 0 until width) {
                if (direct.image.getRGB(x, y) != blit.inner.image.getRGB(x, y)) throw AssertionError("$where ${width}x$height differs at $x,$y")
            }
        }
    }

    @Test
    fun aTallCanvasPicturesTheVoiceUnderTheRowsInTheSameColours() {
        // On the Thor's lower screen the rows leave room: the voice is drawn there, a second display.
        val r = Rig(nth = 2, width = 1240, height = 1080, palette = Palette.CARTRIDGE, raster = true).advanced(0, Row.LENGTH)
        r.now = 60_000
        r.draw()
        val s = r.painter.signal
        assertTrue("the voice is pictured", s.tileColumns >= 14 && s.tileRows >= 5)
        val d = r.painter.display
        assertTrue("left of the page's display, under the rows", s.tileX + s.tileColumns * 8 < d[0] && s.tileY > r.top(r.rowId(Row.STEPS)))
        for (y in s.tileY until s.tileY + s.tileRows * 8) for (x in s.tileX until s.tileX + s.tileColumns * 8) {
            assertTrue("a 2C02 colour at $x,$y", NesCartPpu.has(r.pixel(x, y)))
        }
        // The smallest canvas has no room for it.
        val small = Rig(nth = 2).advanced(0, Row.LENGTH)
        assertEquals("no voice tile on the smallest canvas", 0, small.painter.signal.tileColumns)
    }

    @Test
    fun aBlankSongOfEveryNesSystemDrawsOnBothFaces() {
        for (expansion in NesExpansion.entries) for ((w, h, zoom) in listOf(displays[0], displays[3])) {
            val r = Rig(expansion, width = w, height = h, zoom = zoom, blank = true).draw()
            clean(r, "$expansion blank Sound")
            for (channel in r.song.system.channels.indices) {
                r.state.listenChannel = channel
                r.draw()
                clean(r, "$expansion blank Sound on channel $channel")
            }
            r.state.listenChannel = 0
            for (page in 0 until NesInstrumentView.pages(r.song, r.state)) {
                r.advanced(page)
                clean(r, "$expansion blank page $page")
            }
        }
    }

    @Test
    fun theRowsStandInTheOrderUpAndDownWalkThem() {
        // Within a list a row further down the D-pad's order is never drawn higher on the screen.
        for ((expansion, chip) in chips) {
            val r = Rig(expansion, chip)
            for (page in 0 until NesInstrumentView.pages(r.song, r.state)) {
                r.advanced(page)
                val rows = r.rows()
                var last = -1
                var lastLeft = -1
                for (f in 1 until rows.size) {
                    val id = r.rowId(rows[f])
                    if (!r.has(id)) continue
                    // A new column (the registers beside the sound's own rows) starts again from the top.
                    if (r.left(id) > lastLeft + 40) last = -1
                    assertTrue("$expansion $chip page $page: ${rows[f]} is not above the row before it", r.top(id) >= last)
                    last = r.top(id)
                    lastLeft = r.left(id)
                }
            }
        }
    }

    @Test
    fun theOtherThemesKeepTheOriginalPainter() {
        assertTrue(NesInstrumentView.painter(Rig().pane) is NesSoundPainter)
    }
}
