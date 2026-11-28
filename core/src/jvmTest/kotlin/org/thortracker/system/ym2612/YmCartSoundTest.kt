package org.thortracker.system.ym2612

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
import org.thortracker.system.fm.FmCart
import org.thortracker.system.fm.FmInstrumentPainter
import org.thortracker.system.nes.NesEnvelope
import org.thortracker.system.nes.NesEnvelopeKind
import org.thortracker.system.nes.PcmData
import org.thortracker.system.panel.EnvelopeContour
import org.thortracker.system.ym2612.YmInstrumentView.Kind
import org.thortracker.system.ym2612.YmInstrumentView.Page
import org.thortracker.system.ym2612.YmInstrumentView.Row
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

/**
 * The Mega Drive instrument view in the Cartridge look, for all three kinds of sound a slot holds: its layout on
 * every device's canvas, its touch targets, that a touch makes the same edit as the same touch on the original
 * painters, and that the console is drawn in Mega Drive colours only. What a frame costs is
 * [YmCartAllocationTest]'s.
 */
class YmCartSoundTest {
    private val session = EditorSession(YmDemoSong.xgm2Demo())
    private val auditions = ArrayList<Pair<Int, Int>>()
    private var releases = 0

    init {
        session.onAudition = { channel, _, slot, _ -> auditions += channel to slot }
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

    /** One face of one kind of sound: where it lives in the demo, the channel that plays it, and the Advanced page. */
    private class Showing(val name: String, val kind: Kind, val slot: Int, val channel: Int, val advanced: Boolean, val page: Int = 0, val field: Int = if (advanced) 6 else 2)

    /** One pane showing the instrument view through the Cartridge painter, drawn and touched in canvas pixels. */
    private inner class Rig(
        val width: Int = 1024, val height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL, palette: Palette = Palette.CARTRIDGE_BASIC,
        val session: EditorSession = this@YmCartSoundTest.session, val raster: RasterSurface? = null,
    ) {
        val state = ViewState(kind = ViewKind.INSTRUMENT, zoom = zoom, instrument = LEAD)
        val surface = Counting(width, height)
        var now = 0L
        var frames = 0
        val pane = PaneView(session, state, 2f, raster ?: surface, { now }, { frames++ }).also { it.palette = palette; it.controllerFocused = true }
        val painter = YmInstrumentView.cartPainter(pane) as YmCartSoundPainter
        val px get() = pane.px
        val bottom get() = px.h - Cart.FOOTER
        val panel get() = state.ymPanel
        val ctl: ViewController get() = pane.controller

        fun draw() {
            pane.motion.beginFrame()
            px.begin(width, height, state.zoom, full = !pane.palette.basic, nowMs = now)
            surface.scale = px.k
            surface.originX = px.px(0)
            surface.originY = px.py(0)
            pane.controller.normalise()
            painter.draw(px, bottom)
        }

        fun show(s: Showing): Rig = show(s.advanced, s.slot, s.channel, s.page, s.field)

        fun show(advanced: Boolean, slot: Int = state.instrument, channel: Int = state.listenChannel, page: Int = 0, field: Int = if (advanced) 6 else 2): Rig {
            panel.advanced = advanced
            state.instrument = slot
            state.listenChannel = channel
            state.envelope = page
            state.instField = field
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
        fun sound(): YmInstrument? = session.song.ymInstrument(state.instrument)
        fun rows() = YmInstrumentView.rows(session.song, state)
        fun row(): Row = YmInstrumentView.row(session.song, state)
        fun field(row: Row) = rows().indexOf(row)
        fun id(row: Row) = YmCartSoundPainter.ROW + row.ordinal
    }

    private fun rig(width: Int = 1024, height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL, palette: Palette = Palette.CARTRIDGE_BASIC) =
        Rig(width, height, zoom, palette).also { it.draw() }

    private val displays = listOf(
        Triple(1024, 768, PaneZoom.NORMAL),  // Brick, 341 x 256
        Triple(1280, 800, PaneZoom.NORMAL),  // Deck, 426 x 266
        Triple(1920, 1080, PaneZoom.NORMAL), // Thor top, 480 x 270
        Triple(1240, 1080, PaneZoom.NORMAL), // Thor bottom, 413 x 360
        Triple(1280, 800, PaneZoom.SMALL),   // Deck one step out, 640 x 400
    )

    private companion object {
        const val BASS = 1
        const val BELL = 5
        const val LEAD = 7
        const val ORGAN = 8
        const val KICK = 11
        const val PSG_LEAD = 16
        const val PSG_ARP = 18
        const val NOISE_HAT = 21
        const val CH3_MINOR = 40
        const val KIT = 48
        const val BASS_KIT = 50
        const val EMPTY = 64

        const val FM_1 = 0
        const val PSG_1 = YmRules.PSG_FIRST
        const val NOISE = YmRules.NOISE
        const val PCM_1 = YmRules.PCM_FIRST

        val CONTROL = YmCartSoundPainter.CONTROL
        val PAGE = YmCartSoundPainter.PAGE
        val ROW = YmCartSoundPainter.ROW
        val CELL = YmCartSoundPainter.CELL
        val CH3_CELL = YmCartSoundPainter.CH3_CELL

        /** Every face of every kind, on slots that hold that kind and on an empty one shown as it. */
        val FACES = listOf(
            Showing("FM Sound", Kind.FM, LEAD, FM_1, false),
            Showing("FM Curated", Kind.FM, LEAD, FM_1, true, 0),
            Showing("FM Expert", Kind.FM, LEAD, FM_1, true, 1, 11),
            Showing("FM Ch3", Kind.FM, CH3_MINOR, YmRules.FM3, true, 2),
            Showing("FM Drum", Kind.FM, KICK, FM_1, true, 3),
            Showing("PSG Sound", Kind.PSG, PSG_LEAD, PSG_1, false),
            Showing("PSG Sound on Noise", Kind.PSG, NOISE_HAT, NOISE, false),
            Showing("PSG Volume", Kind.PSG, PSG_LEAD, PSG_1, true, 0),
            Showing("PSG Arpeggio", Kind.PSG, PSG_ARP, PSG_1, true, 1),
            Showing("PSG Pitch", Kind.PSG, PSG_LEAD, PSG_1, true, 2),
            Showing("PSG Noise", Kind.PSG, NOISE_HAT, NOISE, true, 3),
            Showing("PCM Sound", Kind.PCM, KIT, PCM_1, false),
            Showing("PCM Sound bass", Kind.PCM, BASS_KIT, PCM_1, false),
            Showing("PCM Advanced", Kind.PCM, KIT, PCM_1, true, 0),
            Showing("PCM Advanced bass", Kind.PCM, BASS_KIT, PCM_1, true, 0),
            Showing("FM Sound empty", Kind.FM, EMPTY, FM_1, false),
            Showing("FM Curated empty", Kind.FM, EMPTY, FM_1, true, 0),
            Showing("PSG Sound empty", Kind.PSG, EMPTY, PSG_1, false),
            Showing("PSG Volume empty", Kind.PSG, EMPTY, PSG_1, true, 0),
            Showing("PCM Sound empty", Kind.PCM, EMPTY, PCM_1, false),
            Showing("PCM Advanced empty", Kind.PCM, EMPTY, PCM_1, true, 0),
        )
    }

    private fun overlap(a: Rect, b: Rect) = a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    /** The targets the chip's rows hold on a face. */
    private fun own(r: Rig, s: Showing): List<Int> {
        if (!s.advanced) return when (s.kind) {
            Kind.FM -> (0 until YmCartFm.CONTROLS).map { CONTROL + it }
            Kind.PSG -> (0 until YmCartPsg.CONTROLS).map { CONTROL + it }
            Kind.PCM -> (0 until YmCartPcm.CONTROLS).map { CONTROL + it } + YmCartSoundPainter.KEYBOARD
        }
        val rows = r.rows()
        val pages = YmInstrumentView.pages(r.session.song, r.state)
        val list = ArrayList<Int>()
        list += listOf(r.id(Row.NAME), r.id(Row.LISTEN), r.id(Row.TYPE))
        list += pages.indices.map { PAGE + it }
        list += rows.drop(5).map { r.id(it) }
        when (YmInstrumentView.page(r.session.song, r.state)) {
            Page.EXPERT -> list += (0 until 44).map { CELL + it }
            Page.CH3 -> list += (0 until 8).map { CH3_CELL + it }
            Page.VOLUME, Page.ARPEGGIO, Page.PITCH -> list += YmCartSoundPainter.PLOT
            Page.PCM -> {
                val kit = r.sound() as? YmPcmInstrument
                list += (0 until minOf(kit?.pcm?.size ?: 0, r.painter.kit.keyRows)).map { YmCartSoundPainter.KEY + it }
                list += (0 until minOf(r.session.song.ym.pcmSamples.size, r.painter.kit.sampleRows)).map { YmCartSoundPainter.SAMPLE + it }
            }
            else -> Unit
        }
        return list
    }

    // ---- layout ------------------------------------------------------------------------------------------------

    @Test
    fun everyControlHasItsOwnTargetInsideTheCanvasOnEveryDevice() {
        for ((w, h, zoom) in displays) for (s in FACES) {
            val r = Rig(w, h, zoom).show(s)
            val where = "${r.px.w}x${r.px.h} ${s.name}"
            assertEquals("$where draws only rectangles", 0, r.surface.other)
            assertEquals("$where stays inside the pane", 0, r.surface.outside)
            assertEquals("$where draws whole canvas pixels", 0, r.surface.ragged)
            assertTrue("$where draws", r.surface.rects > 200)
            assertEquals(where, s.advanced, r.painter.advancedShown)
            assertEquals(where, s.kind, r.painter.kindShown)

            val chrome = listOf(CartSound.TAB, CartSound.TAB + 1, CartSound.NAME, CartSound.PREVIOUS, CartSound.NEXT, CartSound.LISTEN) +
                (0 until r.painter.slotCount).map { CartSound.SLOT + it }
            val own = own(r, s)
            val all = chrome + own
            for (id in all) {
                val b = r.box(id)
                assertTrue("$where target $id inside the canvas: $b", b.left >= 0 && b.top >= 0 && b.right <= r.px.w && b.bottom <= r.bottom)
                assertTrue("$where target $id is big enough to touch: $b", b.width() >= 12 && b.height() >= 9)
            }
            for (i in all.indices) for (j in i + 1 until all.size) {
                assertFalse("$where targets ${all[i]} and ${all[j]} overlap: ${r.box(all[i])} ${r.box(all[j])}", overlap(r.box(all[i]), r.box(all[j])))
            }
            // The chip's own rows lie between the slot strip and the description.
            for (id in own) {
                val b = r.box(id)
                assertTrue("$where target $id in the chip's rows: $b", b.top >= CartSound.STRIP_TOP + CartSound.STRIP_HEIGHT && b.bottom <= r.box(CartSound.LISTEN).top + 2)
            }
            assertFalse("$where has no other face's targets", r.has(if (s.advanced) CONTROL else PAGE))
            // The strip shows a run of the slots that holds the selected one.
            assertTrue(where, s.slot - 1 in r.painter.slotScroll until r.painter.slotScroll + r.painter.slotCount)
        }
    }

    @Test
    fun controlsStandInTheOrderTheDPadWalksThem() {
        for ((w, h, zoom) in displays) for (s in FACES) {
            val r = Rig(w, h, zoom).show(s)
            val where = "${r.px.w}x${r.px.h} ${s.name}"
            if (!s.advanced) {
                // Sound: Left and Right walk the mode, the name and the controls, which stand left to right in one row.
                val count = when (s.kind) { Kind.FM -> YmCartFm.CONTROLS; Kind.PSG -> YmCartPsg.CONTROLS; Kind.PCM -> YmCartPcm.CONTROLS }
                val controls = (0 until count).map { r.box(CONTROL + it) }
                for (i in 1 until controls.size) {
                    assertTrue(where, controls[i].left >= controls[i - 1].right)
                    assertEquals(where, controls[0].top, controls[i].top)
                }
                continue
            }
            // Advanced: Up and Down walk mode, slot, name, Listen, type and page down the left, then the settings down the right.
            val head = listOf(r.box(CartSound.TAB + 1), r.box(CartSound.SLOT), r.box(r.id(Row.NAME)), r.box(r.id(Row.LISTEN)), r.box(r.id(Row.TYPE)), r.box(PAGE))
            for (i in 1 until head.size) assertTrue("$where head row $i is under the one before", head[i].top >= head[i - 1].bottom - 1)
            val settings = r.rows().drop(5).map { r.box(r.id(it)) }
            for (i in 1 until settings.size) assertTrue("$where setting $i is under the one before", settings[i].top >= settings[i - 1].bottom)
            assertTrue("$where: the settings are the column to the right", settings[0].left >= head[5].right)
            if (YmInstrumentView.page(r.session.song, r.state) == Page.EXPERT) for (g in 0 until 11) for (op in 0..3) {
                val cell = r.box(CELL + g * 4 + op)
                assertEquals("a register's cells share its row", r.box(r.id(YmInstrumentView.GRID[g])).top, cell.top)
                if (op > 0) assertEquals("operators stand left to right", r.box(CELL + g * 4 + op - 1).right, cell.left)
            }
        }
    }

    @Test
    fun theSettingsListsShowEveryRowWithoutScrollingOnEveryDevice() {
        for ((w, h, zoom) in displays) for (s in FACES.filter { it.advanced && it.kind != Kind.FM }) for (focus in 5 until 13) {
            val r = Rig(w, h, zoom).show(s)
            if (focus >= r.rows().size) continue
            r.state.instField = focus
            r.draw()
            val list = if (s.kind == Kind.PSG) r.painter.tone.settings else r.painter.kit.settings
            assertFalse("${r.px.w}x${r.px.h} ${s.name} with the cursor on ${r.row()}", list.scrolling)
            for (row in r.rows().drop(5)) assertTrue("${s.name} shows $row", list.shown(row.ordinal))
        }
    }

    @Test
    fun extraRoomGoesToTheConsoleAndToLargerOperatorBoxes() {
        val small = rig(1024, 768).show(false, LEAD, FM_1)
        val tall = rig(1240, 1080).show(false, LEAD, FM_1)
        val large = rig(1280, 800, PaneZoom.SMALL).show(false, LEAD, FM_1)
        // The control row keeps its height; the console takes the rest.
        assertEquals(small.box(CONTROL).height(), large.box(CONTROL).height())
        assertTrue(large.box(CONTROL).top - small.box(CONTROL).top > 100)
        assertTrue("a larger console draws larger operator boxes", tall.painter.voice.diagramTier > small.painter.voice.diagramTier)
        // The Sound face shows the wave the voice makes on every device.
        for (r in listOf(small, tall, large)) assertTrue(r.painter.voice.waveShown)
        // A wider canvas shows more of the 64 slots at once.
        assertTrue(large.painter.slotCount > small.painter.slotCount)
        // Advanced: the register grid's cells widen to a limit, and a tall canvas has room for the wave under the algorithm.
        small.show(true, LEAD, FM_1, 1, 11); large.show(true, LEAD, FM_1, 1, 11); tall.show(true, LEAD, FM_1, 1, 11)
        assertTrue(large.box(CELL).width() > small.box(CELL).width())
        assertTrue(large.box(CELL).width() <= 60)
        assertFalse(small.painter.voice.waveShown)
        assertTrue(tall.painter.voice.waveShown)
        assertTrue(large.painter.voice.waveShown)
        // A PSG envelope's plot grows with the canvas.
        small.show(true, PSG_LEAD, PSG_1, 0); large.show(true, PSG_LEAD, PSG_1, 0)
        assertTrue(large.box(YmCartSoundPainter.PLOT).height() > small.box(YmCartSoundPainter.PLOT).height() + 80)
        // A kit's lists show more rows.
        small.show(true, BASS_KIT, PCM_1, 0); large.show(true, BASS_KIT, PCM_1, 0)
        assertTrue(large.painter.kit.keyRows > small.painter.kit.keyRows)
    }

    @Test
    fun everyAlgorithmHasItsDiagramOnEveryFaceThatDrawsOneOnEveryDevice() {
        for ((w, h, zoom) in displays) for (algorithm in 0..7) {
            val private = EditorSession(YmDemoSong.xgm2Demo())
            private.editYmFm(LEAD, "t") { it.copy(algorithm = algorithm) }
            for (s in FACES.filter { it.kind == Kind.FM && it.slot == LEAD }) {
                val r = Rig(w, h, zoom, session = private).show(s)
                val where = "${r.px.w}x${r.px.h} ${s.name} algorithm $algorithm"
                assertTrue("$where has its diagram", r.painter.voice.diagramTier >= 0)
                assertEquals(where, 0, r.surface.outside)
            }
        }
        // An empty slot has no algorithm to draw on the Advanced face; Sound draws the voice it would become.
        assertEquals(-1, rig().show(true, EMPTY, FM_1).painter.voice.diagramTier)
        assertTrue(rig().show(false, EMPTY, FM_1).painter.voice.diagramTier >= 0)
    }

    @Test
    fun aPaneSmallerThanAnyDeviceStillDrawsInsideItself() {
        for ((w, h) in listOf(640 to 480, 400 to 300, 320 to 240)) for (s in FACES) {
            val r = Rig(w, h).show(s)
            assertEquals("${w}x$h ${s.name}", 0, r.surface.outside)
            assertEquals(0, r.surface.other)
        }
        // Smaller than the smallest canvas the look lays out, it has no room, but it does not fail.
        for (s in FACES) Rig(200, 150).show(s)
    }

    // ---- words -------------------------------------------------------------------------------------------------

    @Test
    fun everyDescriptionCanBeSetInTheTypefaceAndFitsTwoLinesOnTheSmallestCanvas() {
        val r = rig()
        val chrome = CartSound(r.pane)
        fun check(text: String) {
            assertTrue("\"$text\" is a sentence", text.isNotEmpty() && text.first().isUpperCase() && text.endsWith("."))
            for (ch in text) assertTrue("no glyph for '$ch' in \"$text\"", CartFont.has(ch))
            assertTrue("\"$text\" fits two lines", chrome.descriptionLines(r.px, text) <= 2)
        }
        for (text in YmCartWords.FIXED) check(text)
        val edit = r.ctl.k(Action.EDIT)
        val clear = r.ctl.k(Action.CLEAR)
        for (row in Row.entries) for (carrier in listOf(false, true)) for (lfoOff in listOf(false, true)) {
            val text = YmCartWords.row(row, carrier, lfoOff, edit, r.ctl.editLr(), clear)
            // The slot and the head rows have sentences of their own, chosen by the kind of sound.
            if (row.ordinal >= Row.PRESET.ordinal && row != Row.STEPS) check(text)
        }
        for (kind in Kind.entries) { check(YmCartWords.page(kind)); for (empty in listOf(false, true)) check(YmCartWords.type(kind, empty, edit)) }
        for (kind in listOf(NesEnvelopeKind.VOLUME, NesEnvelopeKind.ARPEGGIO, NesEnvelopeKind.PITCH)) check(YmCartWords.envelope(kind))
        // What a Sound control says of every sound in the bank and of every value it can be set to.
        for (slot in 1..YmSystem.SLOTS) when (val ins = session.song.ymInstrument(slot)) {
            is YmFmInstrument -> for (control in YmSoundControl.entries) {
                check(YmCartWords.fm(ins, control))
                for (v in 0..control.maximum) check(YmCartWords.fm(YmSoundMacros.apply(control, ins, v), control))
            }
            is YmPsgInstrument -> for (control in 0 until YmCartPsg.CONTROLS) for (noise in listOf(false, true)) check(YmCartWords.psg(ins, control, noise))
            else -> Unit
        }
        for (control in 0 until YmCartPcm.CONTROLS) for (a in listOf(false, true)) for (b in listOf(false, true)) check(YmCartWords.pcm(control, a, b))
        // And every face in every state says a sentence.
        for (s in FACES) for (field in -1..22) {
            val shown = rig().show(s)
            shown.state.instField = field
            shown.draw()
            val part = when (shown.painter.kindShown) { Kind.FM -> shown.painter.voice; Kind.PSG -> shown.painter.tone; Kind.PCM -> shown.painter.kit }
            check(part.description)
        }
    }

    @Test
    fun everyValueTheScreenWritesHasItsGlyphs() {
        val texts = ArrayList<String>()
        texts += YmCurated.FMS_TEXT; texts += YmCurated.AMS_TEXT; texts += YmCurated.KEY_SCALES; texts += YmCurated.SSG_EG_NAMES.values
        for (a in YmCurated.ALGORITHMS) { texts += a.name; texts += a.diagram }
        for (ratio in YmCurated.RATIOS) texts += ratio.name
        for (ssg in YmCurated.SSG_PRESETS) texts += ssg.name
        for (preset in YmPresets.ALL) { texts += preset.name; texts += YmCurated.summary(preset.instrument) }
        for (slot in 1..YmSystem.SLOTS) session.song.ymInstrument(slot)?.let { texts += it.name; texts += YmCurated.summary(it) }
        for (d in 0..7) texts += YmCurated.detuneText(d)
        for (m in 0..15) texts += YmCurated.multText(m)
        for (ms in listOf(0f, 3.4f, 12f, 524f, 1600f, 67100f, Float.POSITIVE_INFINITY)) texts += FmInstrumentPainter.timeText(ms)
        for (v in listOf(-96, -1, 0, 7, 96)) { texts += FmInstrumentPainter.signed(v); texts += YmRules.signed(v) }
        for (control in YmSoundControl.entries) for (v in 0..control.maximum) texts += YmSoundMacros.label(control, v)
        for (note in YmRules.NOTES) texts += YmSystem.noteName(note)
        for (shape in EnvelopeContour.Shape.entries) texts += shape.label
        texts += YmRules.CHANNEL_NAMES
        texts += YmRules.NOISE_RATES
        for (sample in session.song.ym.pcmSamples) { texts += sample.name; texts += YmPcm.seconds(sample); texts += YmPcm.rateText(sample.rate.toDouble()) }
        texts += YmPcm.kb(123456)
        for (text in texts) for (ch in text.uppercase()) assertTrue("no glyph for '$ch' in \"$text\"", CartFont.has(ch))
    }

    // ---- the console's colours ---------------------------------------------------------------------------------

    @Test
    fun theConsolesNamedColoursAreAllMegaDriveColours() {
        val c = YmCartConsole
        val named = listOf(c.BLACK, c.WHITE, c.PLASTIC, c.RIDGE, c.RED, c.RED_SHADE, c.RULE, c.QUIET, c.TEXT, c.GOLD, c.ALERT, c.STEEL, c.SIGNAL) + c.OP.toList()
        for (colour in named) assertTrue(Integer.toHexString(colour), c.inGamut(colour))
        assertEquals("four operators, four different colours", 4, c.OP.toSet().size)
        // Three bits a channel: 512 colours, and snapping lands on one of them and stays there.
        val all = HashSet<Int>()
        for (r in 0..7) for (g in 0..7) for (b in 0..7) all += c.c(r, g, b)
        assertEquals(512, all.size)
        for (colour in listOf(0xFF123456.toInt(), 0xFFFFC53D.toInt(), 0xFF7C7E82.toInt(), 0xFF000000.toInt(), 0xFFFFFFFF.toInt())) {
            assertTrue(c.snap(colour) in all)
            assertEquals(c.snap(colour), c.snap(c.snap(colour)))
        }
        // Every shade the FM kit mixes for the glass is brought back into the 512.
        val pal = c.PALETTE
        for (op in 0..3) for (carrier in listOf(false, true)) {
            assertTrue(c.inGamut(pal.fill(op, carrier)))
            for (glow in 0..FmCart.GLOW) { assertTrue(c.inGamut(pal.lit(op, carrier, glow))); assertTrue(c.inGamut(pal.wire(op, carrier, glow))) }
            for (fb in 0..7) assertTrue(c.inGamut(pal.loop(op, carrier, fb)))
            // An operator keeps its colour whatever its role: role is told by shape.
            assertEquals(pal.op(op, false), pal.op(op, true))
        }
        for (glow in 0..FmCart.GLOW) assertTrue(c.inGamut(pal.out(glow)))
        assertTrue(c.inGamut(pal.cursor) && c.inGamut(pal.held))
    }

    /** Draws [s] into pixels through the painter alone and returns every colour found on the glass of its consoles. */
    private fun glassColours(s: Showing, width: Int, height: Int, palette: Palette, prepare: (Rig) -> Unit = {}): Set<Int> {
        val raster = RasterSurface(width, height)
        val r = Rig(width, height, palette = palette, session = EditorSession(YmDemoSong.xgm2Demo()), raster = raster)
        r.show(s)
        prepare(r)
        r.draw()
        r.now += 130
        raster.clear()
        r.draw()
        r.px.end()
        assertTrue("${s.name} draws a console", r.painter.glassCount > 0)
        val seen = HashSet<Int>()
        for (g in 0 until r.painter.glassCount) {
            val x0 = r.px.px(r.painter.glass[g * 4]).toInt()
            val y0 = r.px.py(r.painter.glass[g * 4 + 1]).toInt()
            val x1 = r.px.px(r.painter.glass[g * 4] + r.painter.glass[g * 4 + 2]).toInt()
            val y1 = r.px.py(r.painter.glass[g * 4 + 1] + r.painter.glass[g * 4 + 3]).toInt()
            for (y in y0 until y1) for (x in x0 until x1) seen += raster.image.getRGB(x, y)
        }
        return seen
    }

    @Test
    fun everythingOnTheGlassIsOneOfTheMegaDrives512Colours() {
        for ((w, h) in listOf(1024 to 768, 1240 to 1080)) for (s in FACES) for (palette in listOf(Palette.CARTRIDGE_BASIC, Palette.CARTRIDGE)) for (state in 0..2) {
            if (state > 0 && (palette.basic || w != 1024)) continue
            val colours = glassColours(s, w, h, palette) { r ->
                // At rest, with a value held, and while the sound is heard.
                if (state == 1) r.ctl.press(Action.EDIT)
                if (state == 2) r.ctl.press(Action.AUDITION)
            }
            for (colour in colours) assertTrue("${s.name} ${w}x$h ${palette.id} state $state draws #${Integer.toHexString(colour)} on the glass", YmCartConsole.inGamut(colour))
            assertTrue("${s.name} has the glass's black", YmCartConsole.BLACK in colours)
            assertTrue("${s.name} has the console's red line", YmCartConsole.RED in colours)
        }
        // The cursor on the glass is the console's own gold: every page that puts one there.
        val cursors = listOf(
            Showing("Expert cell", Kind.FM, LEAD, FM_1, true, 1, 11), Showing("Ch3 cell", Kind.FM, CH3_MINOR, YmRules.FM3, true, 2, 6),
            Showing("page tabs", Kind.FM, LEAD, FM_1, true, 0, 4), Showing("steps", Kind.PSG, PSG_LEAD, PSG_1, true, 0, 9),
            Showing("kit keys", Kind.PCM, KIT, PCM_1, true, 0, 6), Showing("song samples", Kind.PCM, KIT, PCM_1, true, 0, 10),
            Showing("key map", Kind.PCM, KIT, PCM_1, false, 0, 2),
        )
        for (s in cursors) {
            val colours = glassColours(s, 1024, 768, Palette.CARTRIDGE_BASIC) { r -> if (s.kind == Kind.PCM) r.state.dpcmKey = YmPcmKit.KICK_KEY }
            assertTrue("${s.name} wears the console's gold", YmCartConsole.GOLD in colours)
            assertFalse("${s.name} has none of the app's gold on the glass", Cart.GOLD in colours)
        }
    }

    @Test
    fun anOperatorKeepsItsColourWhateverItsRole() {
        // A chain and four sines: the same four colours on the glass, though the roles are all different.
        for (s in FACES.filter { it.kind == Kind.FM && it.slot == LEAD }) {
            val chain = glassColours(s, 1024, 768, Palette.CARTRIDGE_BASIC) { r -> r.session.editYmFm(LEAD, "t") { it.copy(algorithm = 0) } }
            val additive = glassColours(s, 1024, 768, Palette.CARTRIDGE_BASIC) { r -> r.session.editYmFm(LEAD, "t") { it.copy(algorithm = 7) } }
            for (op in 0..3) {
                assertTrue("${s.name}: operator ${op + 1} of a chain", YmCartConsole.OP[op] in chain)
                assertTrue("${s.name}: operator ${op + 1} of four sines", YmCartConsole.OP[op] in additive)
            }
        }
    }

    // ---- the pictures ------------------------------------------------------------------------------------------

    @Test
    fun theOutputWaveIsWorkedOutFromTheVoice() {
        val wave = YmCartWave()
        val trace = YmCartTrace()
        fun columns(ins: YmFmInstrument, n: Int = 128): List<Pair<Int, Int>> { wave.build(trace, ins, n, 1); return (0 until n).map { trace.low(it) to trace.high(it) } }
        val quiet = YmOperator(tl = 127)
        // One carrier and nothing else: a sine, up for the first half of the cycle and down for the second, to full height.
        val sine = YmFmInstrument(algorithm = 7, operators = listOf(YmOperator(), quiet, quiet, quiet))
        val s = columns(sine)
        assertTrue(s.subList(1, 63).all { it.second > 0 })
        assertTrue(s.subList(65, 127).all { it.first < 0 })
        assertTrue(s.maxOf { it.second } >= 125)
        assertTrue(s.minOf { it.first } <= -125)
        assertEquals(s, columns(sine))
        // Twice the pitch: two cycles in the same room.
        val octave = columns(sine.copy(operators = listOf(YmOperator(mul = 2), quiet, quiet, quiet)))
        assertTrue(octave.subList(1, 31).all { it.second > 0 } && octave.subList(33, 63).all { it.first < 0 } && octave.subList(65, 95).all { it.second > 0 })
        // A modulator changes the wave; a modulator at no level does not.
        val pair = YmFmInstrument(algorithm = 4, operators = listOf(YmOperator(tl = 20), YmOperator(), quiet, quiet))
        val silent = pair.copy(operators = listOf(quiet, YmOperator(), quiet, quiet))
        val unmoved = columns(silent)
        assertTrue(s.indices.all { Math.abs(s[it].first - unmoved[it].first) <= 2 && Math.abs(s[it].second - unmoved[it].second) <= 2 })
        assertTrue(columns(pair).indices.any { Math.abs(columns(pair)[it].second - s[it].second) > 20 })
        // Feedback changes operator 1's own shape, more the higher it is set.
        val fed = columns(sine.copy(feedback = 7))
        assertTrue(fed != s)
        assertTrue(fed != columns(sine.copy(feedback = 3)))
        // A picture drawn to the scale of the one at rest shrinks as the envelopes fall, and fits its box otherwise.
        val rest = wave.build(trace, pair, 128, 1)
        val full = (0 until 128).maxOf { trace.high(it) }
        wave.build(trace, pair, 128, 1, floatArrayOf(0f, 24f, 0f, 0f), rest)
        val fallen = (0 until 128).maxOf { trace.high(it) }
        assertTrue("$fallen < $full", fallen < full / 8)
        // Every algorithm and every preset stays inside the trace's range and is not flat.
        for (preset in YmPresets.ALL) (preset.instrument as? YmFmInstrument)?.let { ins ->
            for (a in 0..7) { val c = columns(ins.copy(algorithm = a), 200); assertTrue(c.all { it.first in -127..127 && it.second in -127..127 && it.first <= it.second }) }
            assertTrue(preset.name, columns(ins).maxOf { it.second } >= 100)
        }
    }

    @Test
    fun aRecordingIsDrawnFromItsOwnBytesAndWorkedOutOnlyWhenItChanges() {
        val trace = YmCartTrace()
        val data = PcmData.of(ByteArray(400) { if (it < 100) 100 else if (it < 200) -50 else if (it < 300) 0 else (it - 350).toByte() })
        trace.of(data, 4)
        assertEquals(listOf(100 to 100, -50 to -50, 0 to 0, -50 to 49), (0 until 4).map { trace.low(it) to trace.high(it) })
        // More columns than samples: every sample still has its column, none is skipped.
        trace.of(PcmData.of(byteArrayOf(10, -20, 30)), 9)
        assertEquals(listOf(10, 10, 10, -20, -20, -20, 30, 30, 30), (0 until 9).map { trace.high(it) })
        // On screen: the picture is made when the recording first shows, and not again while frames only draw.
        for (advanced in listOf(false, true)) {
            val r = rig().show(advanced, KIT, PCM_1)
            r.state.dpcmKey = YmPcmKit.KICK_KEY
            r.draw()
            val made = r.painter.kit.traced
            assertTrue(made > 0)
            repeat(20) { r.now += 16; r.draw() }
            assertEquals("a settled frame works no recording out", made, r.painter.kit.traced)
            // Another key's recording, or another sample of the list, is a new picture; coming back to the first is one more.
            r.state.dpcmKey = YmPcmKit.SNARE_KEY
            r.state.dpcmSample = 1
            r.draw()
            assertEquals(made + 1, r.painter.kit.traced)
            repeat(5) { r.draw() }
            assertEquals(made + 1, r.painter.kit.traced)
        }
    }

    @Test
    fun aPsgEnvelopePageShowsEveryStoredStepOnItsOwnScale() {
        for ((w, h, zoom) in displays) {
            // Volume: 0 to 15 from the floor, a whole number of rows a level.
            val r = Rig(w, h, zoom).show(true, PSG_LEAD, PSG_1, 0, 9)
            val plot = r.painter.tone.steps
            val volume = (r.sound() as YmPsgInstrument).volume
            assertEquals(0, plot.lo)
            assertEquals(15, plot.hi)
            assertTrue(plot.cell >= org.thortracker.system.nes.CartEnvelopePlot.MIN_CELL)
            for (i in volume.values.indices) assertTrue("step $i has its column", plot.columnOf(i) >= 0)
            assertEquals("equal steps look equal", plot.rowOf(15) - plot.rowOf(14), plot.rowOf(1) - plot.rowOf(0))
            assertTrue(plot.rowOf(15) < plot.rowOf(0))
            // Arpeggio and pitch: around zero, at least an octave either way.
            for (page in 1..2) {
                r.show(true, PSG_ARP, PSG_1, page, 8)
                assertTrue(r.painter.tone.steps.lo <= -12 && r.painter.tone.steps.hi >= 12)
                assertEquals(0, r.surface.outside)
            }
            // The Noise page has no steps: its picture is the shift register's pattern and the sweep.
            r.show(true, NOISE_HAT, NOISE, 3)
            assertFalse(r.has(YmCartSoundPainter.PLOT))
            assertEquals(0, r.painter.tone.steps.cell)
        }
    }

    // ---- touch: the faces, the slots, the name -------------------------------------------------------------------

    @Test
    fun pageTabsSwitchFacesWithoutTouchingThePatch() {
        for (s in FACES.filter { !it.advanced }) {
            val r = rig().show(s)
            val before = session.song
            r.tap(CartSound.TAB + 1)
            assertTrue(r.panel.advanced)
            assertTrue(r.painter.advancedShown)
            r.tap(CartSound.TAB)
            assertFalse(r.panel.advanced)
            assertFalse(r.painter.advancedShown)
            assertSame(before, session.song)
            assertFalse(session.canUndo)
            // A held Edit does not cross faces: it is used up and blocked, as on the original shell.
            r.ctl.press(Action.EDIT)
            r.tap(CartSound.TAB + 1)
            assertTrue(r.panel.editBlocked)
            r.ctl.release(Action.EDIT)
            assertSame(before, session.song)
        }
    }

    @Test
    fun soundSlotsSelectAndPublishLikeTheOriginalFace() {
        val r = rig().show(false, LEAD, FM_1, field = 4)
        r.tap(CartSound.SLOT + 2)
        assertEquals(3, r.state.instrument)
        assertEquals(3, session.selection.instrument)
        assertEquals(ViewKind.KEYBOARD, session.selection.context)
        assertEquals("Sound keeps its focused control", 4, r.state.instField)
        r.tap(CartSound.NEXT)
        assertEquals(4, r.state.instrument)
        repeat(5) { r.tap(CartSound.PREVIOUS) }
        assertEquals("the first slot is the end", 1, r.state.instrument)
        // Moving to a slot moves Listen to the channel that plays it most, and the face follows the slot's kind.
        val wide = rig(1280, 800, PaneZoom.SMALL).show(false, LEAD, FM_1, field = 4)
        wide.tap(CartSound.SLOT + PSG_ARP - 1)
        assertEquals(PSG_ARP, wide.state.instrument)
        org.thortracker.system.fm.FmControls.mostUsedChannel(session.song, PSG_ARP)?.let { assertEquals(it, wide.state.listenChannel) }
        assertEquals(Kind.PSG, wide.painter.kindShown)
        assertEquals(YmSystem.PSG_BANK, session.selection.bank)
        assertEquals("Sound keeps its focused control", 4, wide.state.instField)
        // Tapping the slot already showing selects it for entry again and changes nothing else.
        session.select(session.selection.copy(instrument = 2))
        wide.tap(CartSound.SLOT + PSG_ARP - 1)
        assertEquals(PSG_ARP, session.selection.instrument)
        assertFalse(session.canUndo)
    }

    @Test
    fun theStripFollowsTheSelectionThroughAllSixtyFourSlots() {
        val r = rig().show(false, 1, FM_1)
        assertEquals(0, r.painter.slotScroll)
        val shown = r.painter.slotCount
        assertTrue(shown in 8..20)
        // Stepping past the end of the run moves the run one slot on.
        repeat(shown) { r.tap(CartSound.NEXT) }
        assertEquals(shown + 1, r.state.instrument)
        assertEquals(1, r.painter.slotScroll)
        assertTrue(r.has(CartSound.SLOT + shown - 1))
        assertFalse(r.has(CartSound.SLOT + shown))
        // The last slot is the end; the run then shows the last of the bank.
        r.show(false, 64, FM_1)
        assertEquals(64 - shown, r.painter.slotScroll)
        r.tap(CartSound.NEXT)
        assertEquals(64, r.state.instrument)
        r.tap(CartSound.SLOT)
        assertEquals(64 - shown + 1, r.state.instrument)
        // A touch on a slot of the run selects that slot, wherever the run stands.
        r.show(false, 30, FM_1)
        val first = r.painter.slotScroll
        r.tap(CartSound.SLOT + 3)
        assertEquals(first + 4, r.state.instrument)
    }

    @Test
    fun advancedSlotsFocusTheSlotFieldAndPublishAsTheOriginalListDoes() {
        val r = rig().show(true, LEAD, 3, 1, 11)
        r.tap(CartSound.SLOT + 1)
        assertEquals(2, r.state.instrument)
        assertEquals(0, r.state.instField)
        assertEquals(2, session.selection.instrument)
        assertEquals("the original Advanced list leaves Listen where it is", 3, r.state.listenChannel)
        // The caps at the strip's ends are the buttons they name: they step as Left and Right do, keeping the cursor's row.
        r.state.instField = r.field(Row.RAW_FEEDBACK)
        r.draw()
        r.tap(CartSound.NEXT)
        assertEquals(3, r.state.instrument)
        assertEquals(Row.RAW_FEEDBACK, r.row())
        r.tap(CartSound.PREVIOUS)
        assertEquals(2, r.state.instrument)
        assertFalse(session.canUndo)
        // A touch on the Advanced face ends when the panel is invalidated under it, as the original's does.
        assertTrue(r.down(r.cx(r.id(Row.LISTEN)), r.cy(r.id(Row.LISTEN))))
        assertNotNull(r.panel.cancelTouch)
        r.painter.up(0, 0)
        assertNull(r.panel.cancelTouch)
    }

    /** A menu host that answers a text request with [answer], as the platform's keyboard would. */
    private class Keyboard(var answer: String?) : MenuContext {
        var title = ""
        var initial = ""
        var limit = 0
        var picker = ""
        var pending: ((String) -> Unit)? = null
        override fun menu(title: String, entries: List<Pair<String, () -> Unit>>, selected: Int) {}
        override fun text(title: String, initial: String, maxLength: Int, accepted: (String) -> Unit) {
            this.title = title; this.initial = initial; limit = maxLength
            val a = answer
            if (a != null) accepted(a) else pending = accepted
        }
        override fun pickFile(title: String, extensions: List<String>, maxBytes: Int, picked: (name: String, extension: String, bytes: ByteArray) -> Unit) { picker = title }
        override fun status(message: String) {}
        override fun error(message: String) {}
        override fun installRhythmRom(bytes: ByteArray): String? = null
    }

    @Test
    fun theNameAsksForTextOnSoundAndFocusesTheNameRowOnAdvanced() {
        for (s in FACES.filter { !it.advanced && it.slot != EMPTY && !it.name.contains("Noise") && !it.name.contains("bass") }) {
            val keyboard = Keyboard("Renamed by touch!")
            session.onMenuRequest = { build -> build(keyboard) }
            val r = rig().show(s)
            val before = session.song
            r.tap(CartSound.NAME)
            assertEquals(s.name, 1, r.state.instField)
            assertEquals("Sound name", keyboard.title)
            assertEquals(before.ymInstrument(s.slot)!!.name, keyboard.initial)
            assertEquals(YmInstrumentView.NAME_MAX, keyboard.limit)
            assertEquals("Renamed by touch", r.sound()!!.name)
            assertEquals("Rename sound", session.undoLabel)
            session.undo()
            assertSame(before, session.song)
            // An answer that arrives after the sound changed under it is dropped, as on the original face.
            keyboard.answer = null
            r.tap(CartSound.NAME)
            session.renameYm(s.slot) { "Other" }
            val renamed = session.song
            keyboard.pending!!("Too late")
            assertSame(renamed, session.song)
            session.undo()

            // Advanced: the header's name and the name row both move the cursor to the name; nothing is asked.
            keyboard.title = ""
            r.show(true, s.slot, s.channel)
            r.tap(CartSound.NAME)
            assertEquals(1, r.state.instField)
            r.state.instField = 6
            r.draw()
            r.tap(r.id(Row.NAME))
            assertEquals(Row.NAME, r.row())
            assertEquals("", keyboard.title)
            assertSame(before, session.song)
        }
    }

    // ---- touch: an FM voice's Sound controls ---------------------------------------------------------------------

    /** The original Sound face of the same view, drawn so its own hit boxes can be touched. */
    private inner class Classic(val session: EditorSession) {
        val state = ViewState(kind = ViewKind.INSTRUMENT)
        val surface = Counting(1024, 768)
        val pane = PaneView(session, state, 2f, surface, { 0L }, {}).also { it.palette = Palette.SLATE; it.controllerFocused = true }
        val painter = YmInstrumentView.painter(pane) as YmSoundPainter
        fun draw() {
            pane.draw(1024, 768)
            painter.draw(surface, Rect(0f, 0f, 1024f, 768f - pane.ink.unit * 1.9f))
        }
    }

    private val chips = booleanArrayOf(false, false, true, false, true)

    /** Where to touch FM Sound control [i] of the Cartridge screen to set [value]: the chip, or the place along the slider. */
    private fun controlPoint(r: Rig, i: Int, value: Int): Pair<Int, Int> {
        val box = r.box(CONTROL + i)
        val x0 = box.left.toInt() + 10
        val width = box.width().toInt() - 14
        val max = YmSoundControl.entries[i].maximum
        val x = if (chips[i]) x0 + value * (width / (max + 1)) + width / (max + 1) / 2 else x0 + 2 + Math.round(value.toFloat() * (width - 5) / max)
        return x to box.top.toInt() + 32
    }

    @Test
    fun fmSoundControlsMakeTheSameEditAsTheOriginalFaceAndUndoAsOneStep() {
        for (slot in listOf(LEAD, KICK, ORGAN, CH3_MINOR, EMPTY)) for (control in YmSoundControl.entries) {
            val i = control.ordinal
            val max = control.maximum
            for (value in (0..max step maxOf(1, max / 8)).toSet() + max) {
                val a = EditorSession(YmDemoSong.xgm2Demo())
                val b = EditorSession(YmDemoSong.xgm2Demo())
                val cart = Rig(session = a).show(false, slot, FM_1)
                val classic = Classic(b).also { it.state.instrument = slot; it.state.instField = i + 2; it.draw() }
                val before = a.song
                // The Cartridge slider is a canvas pixel wide for each step it can tell apart: ask it which value it reads.
                val (x, y) = controlPoint(cart, i, value)
                assertTrue(cart.down(x, y)); cart.painter.up(x, y)
                val where = "slot $slot ${control.label} = $value"
                val box = cart.box(CONTROL + i)
                val width = box.width().toInt() - 14
                val target = if (chips[i]) value else Math.round((x - (box.left.toInt() + 10) - 2).toFloat() / (width - 5) * max).coerceIn(0, max)
                // A choice or a short range is hit exactly.
                if (max <= 7) assertEquals(where, value, target)
                val rect = classic.painter.controlRect(i)!!
                assertTrue(classic.painter.down(classic.painter.valueX(i, target.toFloat() / max), rect.centerY()))
                classic.painter.up(0f, 0f)
                assertEquals(where, i + 2, cart.state.instField)
                assertEquals(where, classic.state.instField, cart.state.instField)
                assertEquals("$where makes the same sound", b.song.ymInstrument(slot), a.song.ymInstrument(slot))
                assertEquals("$where under the same undo label", b.undoLabel, a.undoLabel)
                assertEquals(where, b.canUndo, a.canUndo)
                if (a.canUndo) { a.undo(); assertSame(where, before, a.song) }
            }
        }
    }

    @Test
    fun draggingAcrossAnFmControlIsOneUndoStepAndIsHeardWhileListenIsHeld() {
        val r = rig().show(false, LEAD, FM_1)
        val before = session.song
        val box = r.box(CONTROL + 3) // Edge
        val y = box.top.toInt() + 32
        r.ctl.press(Action.AUDITION)
        val heard = auditions.size
        assertTrue(r.down(box.left.toInt() + 12, y))
        assertNotNull(r.panel.cancelTouch)
        r.painter.move(box.centerX().toInt(), y)
        r.painter.move(box.right.toInt() + 40, y) // past the end: the largest value
        r.painter.up(box.right.toInt() + 40, y)
        r.ctl.release(Action.AUDITION)
        assertEquals(7, (r.sound() as YmFmInstrument).feedback)
        assertTrue("each change is heard", auditions.size >= heard + 2)
        assertNull(r.panel.cancelTouch)
        assertEquals("Set Edge", session.undoLabel)
        session.undo()
        assertSame(before, session.song)
        assertFalse(session.canUndo)
        // Brightness moves every modulator from where the drag began, not from where the last step left it.
        val bright = r.box(CONTROL)
        assertTrue(r.down(bright.left.toInt() + 12, y))
        for (x in bright.left.toInt() + 12..bright.right.toInt()) r.painter.move(x, y)
        r.painter.up(0, 0)
        assertEquals(YmSoundMacros.apply(YmSoundControl.BRIGHTNESS, before.ymInstrument(LEAD) as YmFmInstrument, 127), r.sound())
        session.undo()
        assertSame(before, session.song)
    }

    @Test
    fun anFmControlThatDoesNotApplyOnlyTakesTheCursor() {
        // Four sines have no modulators to brighten or to multiply.
        val r = rig().show(false, ORGAN, FM_1, field = 5)
        assertEquals(7, (r.sound() as YmFmInstrument).algorithm)
        val before = session.song
        for (i in listOf(0, 2)) {
            val (x, y) = controlPoint(r, i, YmSoundControl.entries[i].maximum)
            r.tap(x, y)
            assertEquals(i + 2, r.state.instField)
            assertSame(before, session.song)
            assertNull(r.panel.cancelTouch)
        }
        // A carrier with an SSG-EG shape has no contour to choose.
        session.editYmFm(BELL, "ssg") { YmCurated.withSsg(it, 6) }
        val ssg = session.song
        r.show(false, BELL, FM_1)
        val (x, y) = controlPoint(r, 4, 1)
        r.tap(x, y)
        assertEquals(6, r.state.instField)
        assertSame(ssg, session.song)
    }

    @Test
    fun shapingAnEmptySlotMakesItsSound() {
        assertNull(session.song.ymInstrument(EMPTY))
        val r = rig().show(false, EMPTY, FM_1)
        val (x, y) = controlPoint(r, 3, 5)
        r.tap(x, y)
        assertEquals(YmSoundMacros.apply(YmSoundControl.EDGE, defaultYmFm(EMPTY), 5), r.sound())
        session.undo()
        assertNull(session.song.ymInstrument(EMPTY))
    }

    @Test
    fun aTouchNeverEditsWhileAHeldEditIsBlockedAndADragEndsWhenItsSoundGoesAway() {
        val r = rig().show(false, LEAD, FM_1)
        val before = session.song
        // Any touch on the Sound face uses up a held Edit and blocks it, so a drag is never also a controller edit.
        r.ctl.press(Action.EDIT)
        r.tap(CartSound.SLOT + 1)
        assertTrue(r.panel.editBlocked)
        r.ctl.press(Action.RIGHT); r.ctl.release(Action.RIGHT)
        assertSame(before, session.song)
        r.ctl.release(Action.EDIT)
        assertFalse(r.panel.editBlocked)

        // A drag pinned to one slot stops writing once the slot changes under it.
        val box = r.box(CONTROL + 3)
        assertTrue(r.down(box.left.toInt() + 12, box.top.toInt() + 32))
        val dragged = session.song
        r.state.instrument = 5
        r.panel.invalidate()
        r.painter.move(box.right.toInt() - 4, box.top.toInt() + 32)
        r.painter.up(0, 0)
        assertSame(dragged, session.song)
    }

    @Test
    fun listenButtonHoldsTheAuditionForAsLongAsItIsTouched() {
        for (s in FACES.filter { it.slot != EMPTY }) {
            val r = rig().show(s)
            if (s.kind == Kind.PCM) { r.state.dpcmKey = if (s.slot == KIT) YmPcmKit.KICK_KEY else YmPcmKit.BASS_ROOT; r.draw() }
            val heard = auditions.size
            assertTrue(r.down(r.cx(CartSound.LISTEN), r.cy(CartSound.LISTEN)))
            assertTrue(s.name, r.ctl.auditionHeld)
            assertEquals(s.name, heard + 1, auditions.size)
            assertEquals("${s.name} is heard on the channel the screen names", YmInstrumentView.listenChannel(r.state, r.sound(), if (s.advanced) YmInstrumentView.page(session.song, r.state) else null) to s.slot, auditions.last())
            val released = releases
            r.painter.up(0, 0)
            assertFalse(r.ctl.auditionHeld)
            assertEquals(released + 1, releases)
            // A Listen already held on the controller is left alone by the touch.
            r.ctl.press(Action.AUDITION)
            assertTrue(r.down(r.cx(CartSound.LISTEN), r.cy(CartSound.LISTEN)))
            r.painter.up(0, 0)
            assertTrue(r.ctl.auditionHeld)
            r.ctl.release(Action.AUDITION)
        }
    }

    // ---- touch: a PSG sound's and a PCM kit's Sound controls ---------------------------------------------------------

    /** Where to touch choice [k] of [n] chips of control [i]. */
    private fun chipPoint(r: Rig, i: Int, k: Int, n: Int): Pair<Int, Int> {
        val box = r.box(CONTROL + i)
        val pitch = (box.width().toInt() - 14) / n
        return box.left.toInt() + 10 + k * pitch + pitch / 2 to box.top.toInt() + 32
    }

    /** Where to touch along the slider of control [i] to set [value] of 0..[max]. */
    private fun sliderPoint(r: Rig, i: Int, value: Int, max: Int): Pair<Int, Int> {
        val box = r.box(CONTROL + i)
        val width = box.width().toInt() - 14
        return box.left.toInt() + 10 + 2 + Math.round(value.toFloat() * (width - 5) / max) to box.top.toInt() + 32
    }

    @Test
    fun psgSoundControlsMakeTheEditsOfTheOriginalControls() {
        val counts = intArrayOf(3, 5, 3, 2, 4, 4)
        for (slot in listOf(PSG_LEAD, PSG_LEAD + 1, NOISE_HAT, EMPTY)) for (lane in listOf(PSG_1, NOISE)) for (i in 0 until YmCartPsg.CONTROLS) for (k in 0 until counts[i]) {
            val a = EditorSession(YmDemoSong.xgm2Demo())
            val b = EditorSession(YmDemoSong.xgm2Demo())
            // Time acts on a recognised Pluck or Swell: give both sessions one first.
            if (i == 1 && slot != EMPTY) for (s in listOf(a, b)) s.editYmPsg(slot, "t") { it.copy(volume = EnvelopeContour.make(EnvelopeContour.Shape.PLUCK, 16, 15)) }
            val cart = Rig(session = a).show(false, slot, lane)
            val original = ViewController(b, ViewState(kind = ViewKind.INSTRUMENT, instrument = slot, instField = i + 2, listenChannel = lane))
            val before = a.song
            val (x, y) = if (i == 1) sliderPoint(cart, i, k, 4) else chipPoint(cart, i, k, counts[i])
            assertTrue(cart.down(x, y)); cart.painter.up(x, y)
            YmAuxSoundControls.set(original, i, k)
            val where = "slot $slot on channel $lane control $i = $k"
            assertEquals(where, i + 2, cart.state.instField)
            assertEquals("$where makes the same sound", b.song.ymInstrument(slot), a.song.ymInstrument(slot))
            assertEquals("$where listens on the same channel", original.state.listenChannel, cart.state.listenChannel)
            assertEquals(where, b.canUndo, a.canUndo)
            if (a.canUndo && b.canUndo) assertEquals("$where under the same undo label", b.undoLabel, a.undoLabel)
            if (a.canUndo && !(i == 1 && slot != EMPTY)) { a.undo(); assertSame(where, before, a.song) }
        }
    }

    @Test
    fun aPsgNoiseSettingIsOnlyChangedWhileListenIsOnTheNoiseChannel() {
        val r = rig().show(false, NOISE_HAT, PSG_1)
        val before = session.song
        for (i in 3..4) {
            val (x, y) = chipPoint(r, i, 0, if (i == 3) 2 else 4)
            r.tap(x, y)
            assertEquals(i + 2, r.state.instField)
            assertSame("on a tone channel the noise settings only take the cursor", before, session.song)
        }
        // Listen's own chips move Listen and change nothing else; on Noise the settings then apply.
        val (lx, ly) = chipPoint(r, 5, 3, 4)
        r.tap(lx, ly)
        assertEquals(NOISE, r.state.listenChannel)
        assertSame(before, session.song)
        val (x, y) = chipPoint(r, 3, 0, 2)
        r.tap(x, y)
        assertEquals(0, (r.sound() as YmPsgInstrument).noise and YmPsgInstrument.WHITE)
        assertEquals("Set Grain", session.undoLabel)
        session.undo()
        assertSame(before, session.song)
        // A held Edit that an earlier touch blocked takes the touch and changes nothing.
        r.ctl.press(Action.EDIT)
        r.tap(CartSound.SLOT + NOISE_HAT - 1 - r.painter.slotScroll)
        assertTrue(r.panel.editBlocked)
        r.tap(x, y)
        assertSame(before, session.song)
        r.ctl.release(Action.EDIT)
    }

    @Test
    fun pcmSoundControlsMapTuneAndLevelTheShownKeyAsTheOriginalControlsDo() {
        val r = rig().show(false, KIT, PCM_1)
        r.state.dpcmKey = YmPcmKit.KICK_KEY
        r.draw()
        val before = session.song
        val samples = session.song.ym.pcmSamples.size
        // Key: the slider reaches every octave, and a brick of the key map shows exactly that key.
        val (kx, ky) = sliderPoint(r, 0, 95, 95)
        r.tap(kx, ky)
        assertEquals(95, r.state.dpcmKey)
        val board = r.box(YmCartSoundPainter.KEYBOARD)
        val cell = board.width().toInt() / YmCartPcm.KEYS
        for (key in listOf(0, YmPcmKit.KICK_KEY, YmPcmKit.SNARE_KEY, YmPcmKit.HAT_KEY, 95)) {
            r.tap(board.left.toInt() + key * cell + cell / 2, r.cy(YmCartSoundPainter.KEYBOARD))
            assertEquals(key, r.state.dpcmKey)
            assertEquals("the key map is the Key control", 2, r.state.instField)
        }
        assertSame("choosing a key changes nothing in the kit", before, session.song)
        // Recording: the left end unmaps the key, any other place maps that recording; other keys stay.
        r.state.dpcmKey = YmPcmKit.SNARE_KEY
        r.draw()
        for (choice in 0..samples) {
            val (x, y) = sliderPoint(r, 1, choice, samples)
            r.tap(x, y)
            val kit = r.sound() as YmPcmInstrument
            assertEquals("recording $choice", if (choice == 0) null else choice - 1, kit.pcm[YmPcmKit.SNARE_KEY]?.sample)
            assertEquals(YmPcmMapping(0), kit.pcm[YmPcmKit.KICK_KEY])
            if (session.canUndo) { assertEquals("Set Recording", session.undoLabel); session.undo() }
            r.draw()
        }
        // Tune and Level, each one undo step for a whole drag.
        val tune = r.box(CONTROL + 2)
        assertTrue(r.down(tune.left.toInt() + 12, tune.top.toInt() + 32))
        for (x in tune.left.toInt() + 12..tune.right.toInt() + 20) r.painter.move(x, tune.top.toInt() + 32)
        r.painter.up(0, 0)
        assertEquals(YmPcm.PITCH.last, (r.sound() as YmPcmInstrument).pcm.getValue(YmPcmKit.SNARE_KEY).pitch)
        assertEquals("Set Tune", session.undoLabel)
        session.undo()
        assertSame(before, session.song)
        r.draw()
        val (vx, vy) = sliderPoint(r, 3, 9, 15)
        r.tap(vx, vy)
        assertEquals(9, (r.sound() as YmPcmInstrument).level)
        assertEquals("Set Level", session.undoLabel)
        session.undo()
        // Listen: the three PCM channels.
        for (k in 0..2) {
            val (x, y) = chipPoint(r, 4, k, 3)
            r.tap(x, y)
            assertEquals(PCM_1 + k, r.state.listenChannel)
        }
        assertSame(before, session.song)
        // An unmapped key has nothing to tune: the control only takes the cursor.
        r.state.dpcmKey = 60
        r.draw()
        val (ux, uy) = sliderPoint(r, 2, 10, 72)
        r.tap(ux, uy)
        assertEquals(4, r.state.instField)
        assertSame(before, session.song)
    }

    // ---- touch: the Advanced pages -------------------------------------------------------------------------------

    @Test
    fun fmAdvancedTouchesMoveTheCursorAsOnTheOriginalPageAndNeverEdit() {
        val r = rig().show(true, LEAD, FM_1)
        val before = session.song
        val pages = YmInstrumentView.FM_PAGES
        for (page in pages) {
            r.state.instField = r.field(Row.PAGE)
            r.draw()
            r.tap(PAGE + pages.indexOf(page))
            assertEquals(page, YmInstrumentView.page(session.song, r.state))
            assertEquals(page, r.painter.pageShown)
            assertEquals("the cursor stays on the page row", Row.PAGE, r.row())
            for (row in r.rows().drop(5)) {
                r.tap(r.id(row))
                assertEquals("$page", row, r.row())
            }
            for (row in listOf(Row.TYPE, Row.LISTEN, Row.NAME)) { r.tap(r.id(row)); assertEquals(row, r.row()) }
        }
        // The Expert grid: a cell takes the cursor to its register and its operator; the register's label keeps the operator.
        r.tap(PAGE + 1)
        for (g in 0 until 11) for (op in 0..3) {
            r.tap(CELL + g * 4 + op)
            assertEquals(YmInstrumentView.GRID[g], r.row())
            assertEquals(op, YmInstrumentView.operator(r.state))
        }
        r.tap(r.id(Row.OP_TL))
        assertEquals(Row.OP_TL, r.row())
        assertEquals("the label keeps the operator", 3, YmInstrumentView.operator(r.state))
        // The Ch3 grid the same.
        r.tap(PAGE + 2)
        for (g in 0..1) for (op in 0..3) {
            r.tap(CH3_CELL + g * 4 + op)
            assertEquals(YmInstrumentView.CH3_GRID[g], r.row())
            assertEquals(op, YmInstrumentView.operator(r.state))
        }
        assertSame(before, session.song)
        assertFalse(session.canUndo)
        // Showing a page keeps the cursor on a row both pages have, and puts it on the page row otherwise.
        r.state.instField = r.field(Row.LISTEN)
        r.draw()
        r.tap(PAGE + 3)
        assertEquals(Row.LISTEN, r.row())
        r.state.instField = r.field(Row.SWEEP_END)
        r.draw()
        r.tap(PAGE)
        assertEquals(Row.PAGE, r.row())
    }

    @Test
    fun drawingOnAPsgEnvelopeIsOneUndoStepAndAppendsOneStepAtATime() {
        val r = rig().show(true, PSG_LEAD, PSG_1, 0)
        val before = session.song
        val plot = r.painter.tone.steps
        val env = (r.sound() as YmPsgInstrument).volume
        assertTrue(r.has(YmCartSoundPainter.PLOT))
        // A stroke across the first four steps at level 9.
        val y = plot.rowOf(9)
        assertTrue(r.down(plot.columnOf(0) + 1, y))
        assertEquals(Row.STEPS, r.row())
        for (i in 1..3) r.painter.move(plot.columnOf(i) + 1, y)
        r.painter.up(0, 0)
        val drawn = (r.sound() as YmPsgInstrument).volume
        assertEquals(listOf(9, 9, 9, 9) + env.values.drop(4), drawn.values)
        assertEquals(3, r.state.envStep)
        assertEquals("Draw volume", session.undoLabel)
        session.undo()
        assertSame("the whole stroke is one step", before, session.song)
        // Past the last step a touch appends one, wherever beyond it lands.
        r.draw()
        val last = plot.columnOf(env.values.size)
        assertTrue(r.down(last + 30, plot.rowOf(4)))
        r.painter.up(0, 0)
        assertEquals(env.values + 4, (r.sound() as YmPsgInstrument).volume.values)
        session.undo()
        // The page tabs show the other envelopes, and each takes a stroke on its own scale.
        r.draw()
        r.tap(PAGE + 1)
        assertEquals(Page.ARPEGGIO, r.painter.pageShown)
        assertTrue(r.down(r.painter.tone.steps.columnOf(0) + 1, r.painter.tone.steps.rowOf(7)))
        r.painter.up(0, 0)
        assertEquals(7, (r.sound() as YmPsgInstrument).arpeggio.values[0])
        assertEquals("Draw arpeggio", session.undoLabel)
        session.undo()
        // An empty slot shows the plot of the sound it would get, and does not take a stroke.
        r.show(true, EMPTY, PSG_1, 0)
        assertFalse(r.down(r.cx(YmCartSoundPainter.PLOT), r.cy(YmCartSoundPainter.PLOT)) && session.canUndo)
        r.painter.up(0, 0)
        assertNull(session.song.ymInstrument(EMPTY))
        assertSame(before, session.song)
    }

    @Test
    fun aPsgSettingsControlMakesTheControllersEditFromATouch() {
        val r = rig(1280, 800, PaneZoom.SMALL).show(true, PSG_LEAD, PSG_1, 0)
        val list = r.painter.tone.settings
        val before = session.song
        val env = (r.sound() as YmPsgInstrument).volume
        /** Touches [row]'s slider a third of the way along and returns the value it reads there. */
        fun slide(row: Row): Int {
            r.state.instField = r.field(row)
            r.draw()
            assertTrue("$row has its slider", list.hasControl(row.ordinal))
            val box = r.box(r.id(row))
            val y = r.cy(r.id(row))
            var first = -1
            var last = -1
            for (x in box.left.toInt()..box.right.toInt()) if (list.controlAt(row.ordinal, x, y)) { if (first < 0) first = x; last = x }
            assertTrue("$row's slider can be touched", last > first + 20)
            val at = first + 8 + (last - first - 16) / 3
            val value = list.valueAt(row.ordinal, at)
            assertTrue(r.down(at, y))
            r.painter.up(at, y)
            r.draw()
            return value
        }
        val length = slide(Row.LENGTH)
        assertTrue(length != env.values.size)
        assertEquals(length, (r.sound() as YmPsgInstrument).volume.values.size)
        assertEquals("Set volume length", session.undoLabel)
        session.undo()
        val loop = slide(Row.LOOP)
        assertTrue(loop != env.loop)
        assertEquals(loop, (r.sound() as YmPsgInstrument).volume.loop)
        assertEquals("Set volume loop", session.undoLabel)
        session.undo()
        assertSame(before, session.song)
        // The label of a row only takes the cursor.
        r.tap(r.box(r.id(Row.LENGTH)).left.toInt() + 12, r.cy(r.id(Row.LENGTH)))
        assertEquals(Row.LENGTH, r.row())
        assertSame(before, session.song)
        // Pitch mode's two chips, and the noise page's on the Noise channel.
        r.show(true, PSG_LEAD, PSG_1, 2, 8)
        assertEquals(Row.MODE, r.row())
        val mode = r.box(r.id(Row.MODE))
        var relative = -1
        for (x in mode.left.toInt()..mode.right.toInt()) if (list.controlAt(Row.MODE.ordinal, x, r.cy(r.id(Row.MODE))) && list.valueAt(Row.MODE.ordinal, x) == 1) { relative = x; break }
        assertTrue(relative >= 0)
        r.tap(relative, r.cy(r.id(Row.MODE)))
        assertTrue((r.sound() as YmPsgInstrument).pitchRelative)
        assertEquals("Set pitch mode", session.undoLabel)
        session.undo()
        r.show(true, NOISE_HAT, NOISE, 3, 6)
        assertEquals(Row.NOISE_TYPE, r.row())
        val type = r.box(r.id(Row.NOISE_TYPE))
        var periodic = -1
        for (x in type.left.toInt()..type.right.toInt()) if (list.controlAt(Row.NOISE_TYPE.ordinal, x, r.cy(r.id(Row.NOISE_TYPE))) && list.valueAt(Row.NOISE_TYPE.ordinal, x) == 0) { periodic = x; break }
        assertTrue(periodic >= 0)
        r.tap(periodic, r.cy(r.id(Row.NOISE_TYPE)))
        assertEquals(0, (r.sound() as YmPsgInstrument).noise and YmPsgInstrument.WHITE)
        assertEquals("Set noise type", session.undoLabel)
        session.undo()
        assertSame(before, session.song)
    }

    @Test
    fun aKitsKeysAndTheSongsSamplesAreTouchedAsOnTheOriginalPage() {
        val keyboard = Keyboard(null)
        session.onMenuRequest = { build -> build(keyboard) }
        val r = rig().show(true, KIT, PCM_1, 0, 5)
        val before = session.song
        val keys = listOf(YmPcmKit.KICK_KEY, YmPcmKit.SNARE_KEY, YmPcmKit.HAT_KEY)
        // A mapped key shows it, puts the cursor on Key, and the sample list follows to the sample it plays.
        for (i in keys.indices.reversed()) {
            r.tap(YmCartSoundPainter.KEY + i)
            assertEquals(keys[i], r.state.dpcmKey)
            assertEquals(Row.PCM_KEY, r.row())
            assertEquals(i, r.state.dpcmSample)
        }
        // A sample of the song's list moves the list's cursor to it and nothing else.
        for (i in 0 until 4) {
            r.tap(YmCartSoundPainter.SAMPLE + i)
            assertEquals(i, r.state.dpcmSample)
            assertEquals(Row.PCM_SAMPLES, r.row())
            assertEquals(YmPcmKit.KICK_KEY, r.state.dpcmKey)
        }
        assertSame(before, session.song)
        // Add opens the import, for this kit and the shown key.
        r.tap(r.id(Row.PCM_ADD))
        assertEquals(Row.PCM_ADD, r.row())
        assertTrue(keyboard.picker, keyboard.picker.startsWith("Import PCM sample"))
        assertSame(before, session.song)
        // Every other row takes the cursor.
        for (row in r.rows().drop(5)) if (row != Row.PCM_ADD) { r.tap(r.box(r.id(row)).left.toInt() + 12, r.cy(r.id(row))); assertEquals(row, r.row()) }
        assertSame(before, session.song)
        // The kit's level slider, as the controller sets it.
        val list = r.painter.kit.settings
        r.state.instField = r.field(Row.PCM_LEVEL)
        r.draw()
        val level = r.box(r.id(Row.PCM_LEVEL))
        var at = -1
        for (x in level.left.toInt()..level.right.toInt()) if (list.controlAt(Row.PCM_LEVEL.ordinal, x, level.bottom.toInt() - 6) && list.valueAt(Row.PCM_LEVEL.ordinal, x) == 6) { at = x; break }
        assertTrue(at >= 0)
        r.tap(at, level.bottom.toInt() - 6)
        assertEquals(6, (r.sound() as YmPcmInstrument).level)
        assertEquals("Set PCM kit level", session.undoLabel)
        session.undo()
        assertSame(before, session.song)
        // A long kit's key list scrolls to keep the shown key in view, and its rows are still the keys they show.
        r.show(true, BASS_KIT, PCM_1, 0, 6)
        r.state.dpcmKey = YmPcmKit.BASS_ROOT + 12
        r.draw()
        assertTrue(r.painter.kit.keyScroll > 0)
        r.tap(YmCartSoundPainter.KEY)
        assertEquals(YmPcmKit.BASS_ROOT - 12 + r.painter.kit.keyScroll, r.state.dpcmKey)
    }

    // ---- what the screen shows -----------------------------------------------------------------------------------

    /** A pane drawn into pixels, for reading back what a state looks like. */
    private fun picture(s: Showing, palette: Palette, at: Long = 60_000L, prepare: (PaneView, EditorSession) -> Unit = { _, _ -> }): RasterSurface {
        val surface = RasterSurface(1024, 768)
        var now = 0L
        val private = EditorSession(YmDemoSong.xgm2Demo())
        val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = s.slot, instField = s.field, listenChannel = s.channel)
        state.ymPanel.advanced = s.advanced
        state.envelope = s.page
        if (s.kind == Kind.PCM) state.dpcmKey = if (s.slot == BASS_KIT) YmPcmKit.BASS_ROOT else YmPcmKit.KICK_KEY
        val pane = PaneView(private, state, 2f, surface, { now }, {})
        pane.palette = palette
        pane.controllerFocused = true
        prepare(pane, private)
        pane.draw(1024, 768)
        now = at
        surface.clear()
        pane.draw(1024, 768)
        return surface
    }

    private fun count(s: RasterSurface, colour: Int): Int {
        var n = 0
        for (y in 1 until s.height step 3) for (x in 1 until s.width step 3) if (s.image.getRGB(x, y) == colour) n++
        return n
    }

    private fun same(a: RasterSurface, b: RasterSurface): Boolean {
        for (y in 0 until a.height) for (x in 0 until a.width) if (a.image.getRGB(x, y) != b.image.getRGB(x, y)) return false
        return true
    }

    @Test
    fun basicDrawsTheSamePixelsAsFullAtRest() {
        // 60 seconds in, on an even blink: every effect has ended.
        for (s in FACES) assertTrue(s.name, same(picture(s, Palette.CARTRIDGE), picture(s, Palette.CARTRIDGE_BASIC)))
    }

    @Test
    fun aSoundPlayingMovesTheConsoleInFullAndLeavesBasicAsItWas() {
        val listen = { pane: PaneView, _: EditorSession -> pane.controller.press(Action.AUDITION); Unit }
        for (s in FACES.filter { it.slot != EMPTY && !it.name.contains("Ch3") && !it.name.contains("Drum") && !it.name.contains("Advanced") && it.name != "PSG Noise" }) {
            val still = picture(s, Palette.CARTRIDGE, 60L)
            val playing = picture(s, Palette.CARTRIDGE, 60L, listen)
            // More than the Listen button changes: the picture follows the sound.
            var changed = 0
            for (y in 0 until 580 step 2) for (x in 0 until 1024 step 2) if (still.image.getRGB(x, y) != playing.image.getRGB(x, y)) changed++
            assertTrue("${s.name} shows the sound playing ($changed)", changed > 0)
            // Basic shows the Listen button lit and nothing else moving.
            val basic = picture(s, Palette.CARTRIDGE_BASIC, 60L, listen)
            val basicStill = picture(s, Palette.CARTRIDGE_BASIC, 60L)
            var moved = 0
            for (y in 0 until 580) for (x in 0 until 1024) if (basic.image.getRGB(x, y) != basicStill.image.getRGB(x, y)) moved++
            assertEquals("${s.name}: Basic leaves the console as it was", 0, moved)
            assertFalse(same(basic, basicStill))
        }
        // An FM voice's carriers light up.
        val lit = YmCartConsole.PALETTE.lit(1, true, FmCart.GLOW)
        assertTrue(count(picture(FACES[0], Palette.CARTRIDGE, 60L, listen), lit) > 0)
        assertEquals(0, count(picture(FACES[0], Palette.CARTRIDGE, 60_000L), lit))
    }

    // ---- motion ------------------------------------------------------------------------------------------------

    @Test
    fun basicNeverAsksForAFrameAndFullSettles() {
        for (s in FACES.filter { it.slot != EMPTY }) {
            val private = EditorSession(YmDemoSong.xgm2Demo())
            fun edit() {
                when (s.kind) {
                    Kind.FM -> private.editYmFm(s.slot, "t") { it.copy(feedback = (it.feedback + 1) % 8, algorithm = (it.algorithm + 1) % 8) }
                    Kind.PSG -> private.editYmPsg(s.slot, "t") { it.copy(noise = it.noise xor 4, volume = NesEnvelope(it.volume.values.map { v -> (v + 1) % 16 }, it.volume.loop, it.volume.release)) }
                    Kind.PCM -> private.editYmPcm(s.slot, "t") { it.copy(level = (it.level + 1) % 16) }
                }
            }
            val basic = Rig(session = private).show(s)
            basic.frames = 0
            basic.state.instField = if (s.advanced) 7 else 3; basic.draw()
            edit(); basic.draw()
            basic.ctl.press(Action.AUDITION); basic.draw(); basic.now += 100; basic.draw()
            basic.ctl.release(Action.AUDITION)
            assertEquals("Basic draws only when something changes (${s.name})", 0, basic.frames)

            val full = Rig(palette = Palette.CARTRIDGE, session = private).show(s)
            full.now = 10_000; full.draw()
            full.frames = 0
            full.draw()
            assertEquals("a settled Full screen is still (${s.name})", 0, full.frames)
            full.state.instField = if (s.advanced) 8 else 4; full.draw() // a new description writes itself out
            assertTrue(s.name, full.frames > 0)
            full.now += 1_000; full.frames = 0; full.draw()
            assertEquals("every effect is over within a second (${s.name})", 0, full.frames)
            edit(); full.draw() // flash, hop
            full.now += 1_000; full.frames = 0; full.draw()
            assertEquals(s.name, 0, full.frames)
            // While a heard sound is still moving the console follows it; once it holds or ends, it rests.
            full.ctl.press(Action.AUDITION); full.draw()
            full.now += 60_000; full.frames = 0; full.draw()
            assertEquals("a held note that has settled leaves the screen still (${s.name})", 0, full.frames)
            full.ctl.release(Action.AUDITION)
            full.now += 1_000; full.draw(); full.frames = 0; full.draw()
            assertEquals(s.name, 0, full.frames)
        }
        // An FM voice's console follows its envelopes while they move.
        val full = Rig(palette = Palette.CARTRIDGE).show(false, BELL, FM_1)
        full.now = 10_000; full.draw()
        full.ctl.press(Action.AUDITION); full.draw()
        full.now += 60; full.frames = 0; full.draw()
        assertTrue("the console follows the sound", full.frames > 0)
        full.ctl.release(Action.AUDITION)
    }

    // ---- one image a frame ------------------------------------------------------------------------------------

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
        for (s in FACES) for ((width, height) in listOf(1024 to 768, 1240 to 1080)) for (listening in listOf(false, true)) {
            if (listening && (s.slot == EMPTY || width != 1024)) continue
            fun draw(surface: Surface) {
                var now = 0L
                val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = s.slot, instField = s.field, listenChannel = s.channel)
                state.ymPanel.advanced = s.advanced
                state.envelope = s.page
                if (s.kind == Kind.PCM) state.dpcmKey = YmPcmKit.KICK_KEY
                val pane = PaneView(EditorSession(YmDemoSong.xgm2Demo()), state, 1f, surface, { now }, {})
                pane.palette = Palette.CARTRIDGE
                pane.controllerFocused = true
                if (listening) pane.controller.press(Action.AUDITION)
                pane.draw(width, height)
                now = if (listening) 120L else 60_000L
                pane.draw(width, height)
            }
            val direct = RasterSurface(width, height).also { draw(it) }
            val blit = BlitSurface(RasterSurface(width, height)).also { draw(it) }
            assertEquals("${s.name}: one image a frame", 2, blit.blits)
            for (y in 0 until height) for (x in 0 until width) {
                if (direct.image.getRGB(x, y) != blit.inner.image.getRGB(x, y)) throw AssertionError("${s.name} ${width}x$height differs at $x,$y")
            }
        }
    }
}
