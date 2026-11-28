package org.thortracker.system.opn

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
import org.thortracker.system.fm.FmInstrumentPainter
import org.thortracker.system.nes.NesEnvelopeKind
import org.thortracker.system.opn.OpnInstrumentView.Page
import org.thortracker.system.opn.OpnInstrumentView.Row
import org.thortracker.system.ym2612.YmCurated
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
 * The OPN family's instrument view (YM2203 and YM2608) in the Cartridge look: its layout on every device's canvas
 * for every kind of sound and page, its touch targets, that a touch makes the same edit as the same touch on the
 * original painters, Basic's stillness and the image path.
 */
class OpnCartSoundTest {
    private val auditions = ArrayList<Pair<Int, Int>>()
    private var releases = 0

    private fun session(opna: Boolean = true) = EditorSession(if (opna) OpnaSystem.demo() else OpnSystem.demo()).also {
        it.onAudition = { channel, _, slot, _ -> auditions += channel to slot }
        it.onReleaseAudition = { releases++ }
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
        val session: EditorSession, val width: Int = 1024, val height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL,
        palette: Palette = Palette.CARTRIDGE_BASIC,
    ) {
        val state = ViewState(kind = ViewKind.INSTRUMENT, zoom = zoom)
        val surface = Counting(width, height)
        var now = 0L
        var frames = 0
        val pane = PaneView(session, state, 2f, surface, { now }, { frames++ }).also { it.palette = palette; it.controllerFocused = true }
        val painter = OpnInstrumentView.cartPainter(pane) as OpnCartSoundPainter
        val px get() = pane.px
        val bottom get() = px.h - Cart.FOOTER
        val panel get() = state.soundPanel("opn")
        val song: Song get() = session.song

        fun draw() {
            pane.motion.beginFrame()
            px.begin(width, height, state.zoom, full = !pane.palette.basic, nowMs = now)
            surface.scale = px.k
            surface.originX = px.px(0)
            surface.originY = px.py(0)
            pane.controller.normalise()
            painter.draw(px, bottom)
        }

        /** Shows [slot] on a face: Sound with control [field], or Advanced on [page] with the cursor on [row]. */
        fun show(advanced: Boolean, slot: Int = state.instrument, page: Page? = null, row: Row? = null, field: Int = 2): Rig {
            panel.advanced = advanced
            state.instrument = slot
            val sound = song.opn.instrument(slot)
            val chip = song.opn.chip
            if (sound != null && chip.part(state.listenChannel.coerceIn(0, chip.channelCount - 1)) != sound.part) state.listenChannel = OpnEdits.firstChannel(chip, sound.part)
            state.envelope = if (page == null) 0 else OpnInstrumentView.pages(song, state).indexOf(page).also { assertTrue("$page is a page of slot $slot", it >= 0) }
            state.instField = if (advanced) (row?.let { rows().indexOf(it) } ?: 5) else field
            draw()
            return this
        }

        fun has(id: Int) = painter.targets.width(id) > 0
        fun box(id: Int): Rect {
            assertTrue("target ${Integer.toHexString(id)} is drawn", has(id))
            val t = painter.targets
            return Rect(t.left(id).toFloat(), t.top(id).toFloat(), (t.left(id) + t.width(id)).toFloat(), (t.top(id) + t.height(id)).toFloat())
        }
        fun cx(id: Int) = painter.targets.left(id) + painter.targets.width(id) / 2
        fun cy(id: Int) = painter.targets.top(id) + painter.targets.height(id) / 2
        fun down(x: Int, y: Int) = painter.down(x, y)
        fun tap(x: Int, y: Int) { assertTrue("touch at $x,$y is taken", painter.down(x, y)); painter.up(x, y); draw() }
        fun tap(id: Int) { assertTrue("target ${Integer.toHexString(id)} is drawn", has(id)); tap(cx(id), cy(id)) }
        fun sound(): OpnInstrument? = OpnInstrumentView.sound(song, state)
        fun rows() = OpnInstrumentView.rows(song, state)
        fun row() = OpnInstrumentView.row(song, state)
    }

    private val displays = listOf(
        Triple(1024, 768, PaneZoom.NORMAL),  // Brick, 341 x 256
        Triple(1280, 800, PaneZoom.NORMAL),  // Deck, 426 x 266
        Triple(1920, 1080, PaneZoom.NORMAL), // Thor top, 480 x 270
        Triple(1240, 1080, PaneZoom.NORMAL), // Thor bottom, 413 x 360
        Triple(1280, 800, PaneZoom.SMALL),   // Deck one step out, 640 x 400
    )

    private fun overlap(a: Rect, b: Rect) = a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    private companion object {
        const val EMPTY = 64

        fun slot(song: Song, test: (OpnInstrument) -> Boolean): Int = song.opn.instruments.indexOfFirst { it != null && test(it) } + 1
        fun named(song: Song, name: String, part: OpnPart): Int = slot(song) { it.name == name && it.part == part }
    }

    /** Every slot kind of [song] with every page it has, and an empty slot. */
    private fun cases(song: Song): List<Pair<Int, Page?>> {
        val out = ArrayList<Pair<Int, Page?>>()
        val kinds = listOf(
            slot(song) { it is OpnFmSound }, named(song, "SSG buzz bass", OpnPart.SSG),
            slot(song) { it is OpnRhythmSound }, slot(song) { it is OpnAdpcmSound }, EMPTY,
        ).filter { it > 0 }
        for (s in kinds) {
            out += s to null
            val st = ViewState(kind = ViewKind.INSTRUMENT, instrument = s)
            for (page in OpnInstrumentView.pages(song, st)) out += s to page
        }
        return out
    }

    // ---- layout ------------------------------------------------------------------------------------------------

    @Test
    fun everyFaceAndPageDrawsInsideTheCanvasWithItsTargetsApartOnEveryDevice() {
        for (opna in listOf(false, true)) {
            val s = session(opna)
            for ((w, h, zoom) in displays) for ((slot, page) in cases(s.song)) {
                val advanced = page != null
                val r = Rig(s, w, h, zoom).show(advanced, slot, page)
                val where = "${if (opna) "YM2608" else "YM2203"} ${r.px.w}x${r.px.h} slot $slot ${page ?: "Sound"}"
                assertEquals("$where draws only rectangles", 0, r.surface.other)
                assertEquals("$where stays inside the pane", 0, r.surface.outside)
                assertEquals("$where draws whole canvas pixels", 0, r.surface.ragged)
                assertTrue("$where draws", r.surface.rects > 200)
                assertEquals(advanced, r.painter.advancedShown)
                val shown = if (r.px.w >= 620) 32 else 16
                val ids = ArrayList<Int>()
                ids += listOf(CartSound.TAB, CartSound.TAB + 1, CartSound.NAME, CartSound.PREVIOUS, CartSound.NEXT, CartSound.LISTEN)
                ids += (0 until shown).map { CartSound.SLOT + it }
                if (!advanced) ids += (0 until r.painter.controlCount).map { OpnCartSoundPainter.CONTROL + it }
                else {
                    ids += listOf(Row.NAME, Row.LISTEN, Row.TYPE).map { OpnCartSoundPainter.ROW + it.ordinal }
                    ids += OpnInstrumentView.pages(r.song, r.state).indices.map { OpnCartSoundPainter.PAGE + it }
                }
                for (id in ids) {
                    val b = r.box(id)
                    assertTrue("$where target ${Integer.toHexString(id)} inside the canvas: $b", b.left >= 0 && b.top >= 0 && b.right <= r.px.w && b.bottom <= r.bottom)
                    assertTrue("$where target ${Integer.toHexString(id)} is big enough to touch: $b", b.width() >= 10 && b.height() >= 9)
                }
                for (i in ids.indices) for (j in i + 1 until ids.size) {
                    assertFalse("$where targets ${Integer.toHexString(ids[i])} and ${Integer.toHexString(ids[j])} overlap", overlap(r.box(ids[i]), r.box(ids[j])))
                }
                assertFalse("$where has no other face's targets", r.has(if (advanced) OpnCartSoundPainter.CONTROL else OpnCartSoundPainter.PAGE))
                // The display lies between the slot strip and the description.
                assertTrue(where, r.painter.displayY >= CartSound.STRIP_TOP + CartSound.STRIP_HEIGHT && r.painter.displayY + r.painter.displayHeight <= r.box(CartSound.LISTEN).top)
                assertTrue(where, r.painter.displayX >= 0 && r.painter.displayX + r.painter.displayWidth <= r.px.w)
            }
        }
    }

    @Test
    fun soundControlsStandInOneRowInTheOrderLeftAndRightWalkThem() {
        val s = session()
        for ((w, h, zoom) in displays) for (slot in listOf(1, named(s.song, "SSG lead", OpnPart.SSG), slot(s.song) { it is OpnRhythmSound }, slot(s.song) { it is OpnAdpcmSound })) {
            val r = Rig(s, w, h, zoom).show(false, slot)
            val count = OpnSoundMacros.labels(r.sound()!!).size
            assertEquals(count, r.painter.controlCount)
            val boxes = (0 until count).map { r.box(OpnCartSoundPainter.CONTROL + it) }
            for (i in 1 until count) {
                assertTrue(boxes[i].left >= boxes[i - 1].right)
                assertEquals(boxes[0].top, boxes[i].top)
            }
        }
    }

    @Test
    fun theFmDisplayShowsTheAlgorithmOnEveryFmFaceForEveryAlgorithm() {
        for ((w, h, zoom) in displays) for (algorithm in 0..7) {
            val s = session()
            OpnEdits.editFm(s, 1, "t") { it.copy(algorithm = algorithm) }
            for (page in listOf(null, Page.SOUND, Page.EXPERT)) {
                val r = Rig(s, w, h, zoom).show(page != null, 1, page)
                assertTrue("${r.px.w}x${r.px.h} ${page ?: "Sound"} algorithm $algorithm has its diagram", r.painter.diagramTier >= 0)
            }
        }
    }

    @Test
    fun aPaneSmallerThanAnyDeviceStillDrawsInsideItself() {
        val s = session()
        for ((w, h) in listOf(960 to 720, 640 to 480, 400 to 300)) for ((slot, page) in cases(s.song)) {
            val r = Rig(s, w, h).show(page != null, slot, page)
            assertEquals("${w}x$h slot $slot $page", 0, r.surface.outside)
            assertEquals(0, r.surface.other)
        }
        for ((slot, page) in cases(s.song)) Rig(s, 200, 150).show(page != null, slot, page)
    }

    // ---- words -------------------------------------------------------------------------------------------------

    @Test
    fun everyDescriptionIsASentenceInTheTypefaceThatFitsTwoLinesOnTheSmallestCanvas() {
        val r = Rig(session()).show(false, 1)
        val chrome = CartSound(r.pane)
        fun check(text: String) {
            assertTrue("\"$text\" is a sentence", text.isNotEmpty() && text.first().isUpperCase() && text.endsWith("."))
            for (ch in text) assertTrue("no glyph for '$ch' in \"$text\"", CartFont.has(ch))
            assertTrue("\"$text\" fits two lines", chrome.descriptionLines(r.px, text) <= 2)
        }
        for (text in OpnCartWords.SOUND + OpnCartWords.ADVANCED) check(text)
        for (row in Row.entries) for (carrier in listOf(false, true)) OpnCartWords.row(row, carrier).takeIf { it.isNotEmpty() }?.let { check(it) }
        for (kind in NesEnvelopeKind.entries) for (hw in listOf(false, true)) OpnCartWords.steps(kind, hw).takeIf { it.isNotEmpty() }?.let { check(it) }
        for (shape in org.thortracker.system.nes.S5bShape.entries) check(OpnCartWords.shape(shape))
        for (part in OpnPart.entries) { check(OpnCartWords.type(part)); check(OpnCartWords.page(part)) }
        val sounds = ArrayList<OpnInstrument>()
        for (opna in listOf(false, true)) sounds += session(opna).song.opn.instruments.filterNotNull()
        for (ins in sounds) for (control in OpnSoundMacros.labels(ins).indices) for (rom in listOf(false, true)) for (sample in listOf(false, true)) {
            check(OpnCartWords.sound(ins, control, rom, sample))
            val max = OpnSoundMacros.maximum(ins, control)
            for (v in 0..max step maxOf(1, max / 4)) check(OpnCartWords.sound(OpnSoundMacros.set(ins, control, v), control, rom, sample))
        }
    }

    @Test
    fun everyValueTheScreenWritesHasItsGlyphs() {
        val texts = ArrayList<String>()
        for (opna in listOf(false, true)) {
            val song = session(opna).song
            for (ins in song.opn.instruments.filterNotNull()) {
                texts += ins.name
                for (c in OpnSoundMacros.labels(ins).indices) { texts += OpnSoundMacros.text(ins, c); texts += OpnSoundMacros.labels(ins)[c] }
                if (ins is OpnFmSound) texts += YmCurated.summary(ins.asYm())
            }
            for (sample in song.opn.samples) { texts += sample.name; texts += OpnSampleMenu.seconds(sample.seconds); texts += OpnSampleMenu.kib(sample.stored) }
            texts += OpnSampleMenu.memoryText(song)
            for (note in OpnRules.NOTES) texts += song.system.noteName(note)
            for (ch in song.system.channels) texts += ch.name
        }
        for (a in YmCurated.ALGORITHMS) { texts += a.name; texts += a.diagram }
        for (ratio in YmCurated.RATIOS) texts += ratio.name
        texts += YmCurated.KEY_SCALES; texts += YmCurated.FMS_TEXT; texts += YmCurated.AMS_TEXT
        for (p in YmCurated.SSG_PRESETS) texts += p.name
        for (v in 0..15) YmCurated.SSG_EG_NAMES[v]?.let { texts += it }
        for (d in 0..7) texts += YmCurated.detuneText(d)
        for (ms in listOf(0f, 3.4f, 12f, 524f, 1600f, 67100f, Float.POSITIVE_INFINITY)) texts += FmInstrumentPainter.timeText(ms)
        texts += OpnCartWords.LABEL.toList(); texts += OpnCartWords.PAGE.toList(); texts += OpnCartWords.PAGE_SHORT.toList(); texts += OpnCartWords.SHAPE.toList()
        texts += OpnChip.RHYTHM_NAMES
        for (text in texts) for (ch in text.uppercase()) assertTrue("no glyph for '$ch' in \"$text\"", CartFont.has(ch))
    }

    // ---- touch: faces, slots, name, Listen -------------------------------------------------------------------------

    @Test
    fun pageTabsSwitchFacesWithoutTouchingTheSound() {
        val s = session()
        val r = Rig(s).show(false, 1)
        val before = s.song
        r.tap(CartSound.TAB + 1)
        assertTrue(r.panel.advanced)
        assertTrue(r.painter.advancedShown)
        r.tap(CartSound.TAB)
        assertFalse(r.panel.advanced)
        assertSame(before, s.song)
        assertFalse(s.canUndo)
    }

    @Test
    fun slotsSelectAndPublishLikeTheOriginal() {
        val s = session()
        val r = Rig(s).show(false, 1, field = 4)
        r.tap(CartSound.SLOT + 2)
        assertEquals(3, r.state.instrument)
        assertEquals(3, s.selection.instrument)
        assertEquals(ViewKind.KEYBOARD, s.selection.context)
        assertEquals("Sound keeps its focused control", 4, r.state.instField)
        r.tap(CartSound.NEXT)
        assertEquals(4, r.state.instrument)
        // Advanced: a slot takes the cursor to the Slot row and leaves Listen where it is, as the original list does.
        r.show(true, 1, Page.EXPERT, Row.OP_TL)
        r.state.listenChannel = 2
        r.draw()
        r.tap(CartSound.SLOT + 6)
        assertEquals(7, r.state.instrument)
        assertEquals(0, r.state.instField)
        assertEquals(7, s.selection.instrument)
        assertEquals(2, r.state.listenChannel)
        assertFalse(s.canUndo)
    }

    /** A menu host that answers a text request with [answer], as the platform's keyboard would. */
    private class Keyboard(var answer: String?) : MenuContext {
        var title = ""
        override fun menu(title: String, entries: List<Pair<String, () -> Unit>>, selected: Int) { this.title = title }
        override fun text(title: String, initial: String, maxLength: Int, accepted: (String) -> Unit) {
            this.title = title
            answer?.let(accepted)
        }
        override fun pickFile(title: String, extensions: List<String>, maxBytes: Int, picked: (name: String, extension: String, bytes: ByteArray) -> Unit) { this.title = title }
        override fun status(message: String) {}
        override fun error(message: String) {}
        override fun installRhythmRom(bytes: ByteArray): String? = null
    }

    @Test
    fun theNameAsksForTextOnSoundAndFocusesTheNameRowOnAdvanced() {
        val s = session()
        val keyboard = Keyboard("Renamed by touch")
        s.onMenuRequest = { build -> build(keyboard) }
        val r = Rig(s).show(false, 1)
        val before = s.song
        r.tap(CartSound.NAME)
        assertEquals(1, r.state.instField)
        assertEquals("Sound name", keyboard.title)
        assertEquals("Renamed by touch", r.sound()!!.name)
        assertEquals("Rename sound", s.undoLabel)
        s.undo()
        assertSame(before, s.song)
        keyboard.title = ""
        r.show(true, 1, Page.SOUND, Row.ATTACK)
        r.tap(CartSound.NAME)
        assertEquals(Row.NAME, r.row())
        assertEquals("", keyboard.title)
    }

    @Test
    fun listenHoldsTheAuditionOnTheSoundsOwnKindOfChannel() {
        val s = session()
        for (advanced in listOf(false, true)) {
            val ssg = named(s.song, "SSG lead", OpnPart.SSG)
            val r = Rig(s).show(advanced, ssg, if (advanced) Page.VOLUME else null)
            r.state.listenChannel = 0
            r.draw()
            val heard = auditions.size
            assertTrue(r.down(r.cx(CartSound.LISTEN), r.cy(CartSound.LISTEN)))
            assertTrue(r.pane.controller.auditionHeld)
            assertEquals(heard + 1, auditions.size)
            assertEquals("an SSG sound is heard on an SSG channel", s.song.opn.chip.ssgFirst to ssg, auditions.last())
            val released = releases
            r.painter.up(0, 0)
            assertFalse(r.pane.controller.auditionHeld)
            assertEquals(released + 1, releases)
        }
    }

    // ---- touch: the Sound controls -------------------------------------------------------------------------------

    /** The original Sound face of the same view, drawn so its own hit boxes can be touched. */
    private inner class Classic(val session: EditorSession) {
        val state = ViewState(kind = ViewKind.INSTRUMENT)
        val surface = Counting(1024, 768)
        val pane = PaneView(session, state, 2f, surface, { 0L }, {}).also { it.palette = Palette.SLATE; it.controllerFocused = true }
        val painter = OpnInstrumentView.painter(pane) as OpnSoundPainter
        fun draw() {
            pane.draw(1024, 768)
            painter.draw(surface, Rect(0f, 0f, 1024f, 768f - pane.ink.unit * 1.9f))
        }
    }

    /** Where to touch Sound control [i] of the Cartridge screen to set [value]: the middle of its chip, or the slider's place. */
    private fun controlPoint(r: Rig, i: Int, value: Int, max: Int): Pair<Int, Int> {
        val x0 = r.painter.controlLeft(i)
        val width = r.painter.controlWidth(i)
        val chips = r.painter.controlChips(i)
        val x = if (chips > 0) x0 + value * (width / chips) + width / chips / 2 else x0 + 2 + Math.round(value.toFloat() * (width - 5) / max)
        return x to r.box(OpnCartSoundPainter.CONTROL + i).top.toInt() + 32
    }

    @Test
    fun soundControlsMakeTheSameEditAsTheOriginalScreenAndUndoAsOneStep() {
        for (opna in listOf(false, true)) {
            val probe = session(opna).song
            val slots = listOf(1, named(probe, "SSG pluck", OpnPart.SSG), named(probe, "SSG buzz bass", OpnPart.SSG),
                slot(probe) { it is OpnRhythmSound }, slot(probe) { it is OpnAdpcmSound }, EMPTY).filter { it > 0 }
            for (slot in slots) {
                val count = OpnSoundMacros.labels(probe.opn.instrument(slot) ?: OpnPresets.default(probe.opn.chip, OpnPart.FM)).size
                for (i in 0 until count) {
                    val patch = probe.opn.instrument(slot) ?: OpnEdits.newSound(probe.opn.chip, OpnPart.FM, slot)
                    val max = OpnSoundMacros.maximum(patch, i)
                    for (value in (0..max step maxOf(1, max / 6)).toSet() + max) {
                        val a = session(opna)
                        val b = session(opna)
                        val cart = Rig(a).show(false, slot)
                        cart.state.listenChannel = 0; cart.draw()
                        val classic = Classic(b).also { it.state.instrument = slot; it.state.listenChannel = 0; it.draw() }
                        val before = a.song
                        val (x, y) = controlPoint(cart, i, value, max)
                        assertTrue(cart.down(x, y)); cart.painter.up(x, y)
                        val where = "${if (opna) "YM2608" else "YM2203"} slot $slot ${OpnSoundMacros.labels(patch)[i]} = $value"
                        assertEquals(where, i + 2, cart.state.instField)
                        // What the Cartridge control set, made on the original by touching the same value on its rail.
                        val read = cart.sound()?.let { OpnSoundMacros.value(it, i) } ?: OpnSoundMacros.value(patch, i) ?: 0
                        if (max <= 8 && OpnSoundMacros.enabled(patch, i)) assertEquals(where, value, read)
                        classic.painter.down(classic.painter.valueX(i, read.toFloat() / max), classic.painter.controlRect(i).centerY())
                        classic.painter.up(0f, 0f)
                        assertEquals(where, classic.state.instField, cart.state.instField)
                        assertEquals("$where makes the same sound", b.song.opn.instrument(slot), a.song.opn.instrument(slot))
                        assertEquals("$where under the same undo label", b.undoLabel, a.undoLabel)
                        if (a.canUndo) { a.undo(); assertSame(where, before, a.song) }
                    }
                }
            }
        }
    }

    @Test
    fun draggingAcrossASoundControlIsOneUndoStepAndIsHeardWhileListenIsHeld() {
        val s = session()
        val r = Rig(s).show(false, 1)
        val before = s.song
        val box = r.box(OpnCartSoundPainter.CONTROL + 3) // Bite: the feedback
        val y = box.top.toInt() + 32
        r.pane.controller.press(Action.AUDITION)
        val heard = auditions.size
        assertTrue(r.down(r.painter.controlLeft(3) + 1, y))
        assertNotNull(r.panel.cancelTouch)
        r.painter.move(box.centerX().toInt(), y)
        r.painter.move(box.right.toInt() + 40, y)
        r.painter.up(box.right.toInt() + 40, y)
        r.pane.controller.release(Action.AUDITION)
        assertEquals(7, (r.sound() as OpnFmSound).feedback)
        assertTrue("each change is heard", auditions.size >= heard + 2)
        assertNull(r.panel.cancelTouch)
        assertEquals("Set Bite", s.undoLabel)
        s.undo()
        assertSame(before, s.song)
        assertFalse(s.canUndo)
    }

    @Test
    fun aControlThatDoesNotApplyOnlyTakesTheCursor() {
        val s = session()
        OpnEdits.editFm(s, 1, "additive") { it.copy(algorithm = 7) }
        val r = Rig(s).show(false, 1, field = 5)
        val before = s.song
        val (x, y) = controlPoint(r, 0, 100, 127)
        r.tap(x, y)
        assertEquals(2, r.state.instField)
        assertSame("an additive voice has no modulators to colour", before, s.song)
        assertNull(r.panel.cancelTouch)
    }

    @Test
    fun shapingAnEmptySlotMakesASoundOfTheListenChannelsKind() {
        val s = session()
        assertNull(s.song.opn.instrument(EMPTY))
        val r = Rig(s).show(false, EMPTY)
        r.state.listenChannel = s.song.opn.chip.ssgFirst
        r.draw()
        assertEquals(OpnPart.SSG, r.painter.partShown)
        val (x, y) = controlPoint(r, 3, 10, 31)
        r.tap(x, y)
        assertTrue(r.sound() is OpnSsgSound)
        s.undo()
        assertNull(s.song.opn.instrument(EMPTY))
    }

    @Test
    fun drumPadsAndChannelLampsMoveListenWithinTheSoundsOwnKind() {
        val s = session()
        val rhythm = slot(s.song) { it is OpnRhythmSound }
        val chip = s.song.opn.chip
        val r = Rig(s).show(false, rhythm)
        for (drum in 0..5) {
            r.tap(OpnCartSoundPainter.PAD + drum)
            assertEquals(chip.rhythmFirst + drum, r.state.listenChannel)
        }
        // A lamp of another kind of channel changes nothing.
        r.show(false, 1)
        val listen = r.state.listenChannel
        if (r.has(OpnCartSoundPainter.LAMP + chip.ssgFirst)) { r.tap(OpnCartSoundPainter.LAMP + chip.ssgFirst); assertEquals(listen, r.state.listenChannel) }
        if (r.has(OpnCartSoundPainter.LAMP + 4)) { r.tap(OpnCartSoundPainter.LAMP + 4); assertEquals(4, r.state.listenChannel) }
        assertFalse(s.canUndo)
    }

    // ---- touch: the Advanced pages -------------------------------------------------------------------------------

    @Test
    fun advancedRowsTabsAndCellsMoveTheCursorAsOnTheOriginal() {
        for (opna in listOf(false, true)) {
            val s = session(opna)
            val before = s.song
            for ((slot, page) in cases(s.song)) {
                if (page == null) continue
                val r = Rig(s).show(true, slot, page, Row.PAGE)
                val pages = OpnInstrumentView.pages(s.song, r.state)
                for (i in pages.indices) {
                    r.state.instField = r.rows().indexOf(Row.PAGE); r.draw()
                    r.tap(OpnCartSoundPainter.PAGE + i)
                    assertEquals(pages[i], r.painter.pageShown)
                    assertEquals(Row.PAGE, r.row())
                }
                r.show(true, slot, page, Row.PAGE)
                for (row in r.rows().drop(1)) {
                    if (row == Row.PAGE || row == Row.STEPS) continue
                    val grid = row in OpnInstrumentView.GRID_OPNA || row in OpnInstrumentView.CH3_GRID
                    if (grid) {
                        for (op in 0..3) {
                            r.tap(OpnCartSoundPainter.CELL + row.ordinal * 4 + op)
                            assertEquals("$page $row", row, r.row())
                            assertEquals(op, OpnInstrumentView.operator(r.state))
                        }
                        continue
                    }
                    // A row's label moves the cursor; only its own control (chips, slider) may change the value.
                    val id = OpnCartSoundPainter.ROW + row.ordinal
                    r.tap(r.painter.targets.left(id) + 4, r.cy(id))
                    assertEquals("${if (opna) "YM2608" else "YM2203"} slot $slot $page", row, r.row())
                }
            }
            assertSame("touching labels never edits", before, s.song)
        }
    }

    @Test
    fun drawingOnTheStepsIsOneUndoStep() {
        val s = session()
        val pluck = named(s.song, "SSG pluck", OpnPart.SSG)
        val r = Rig(s).show(true, pluck, Page.VOLUME, Row.LENGTH)
        val before = s.song
        val plot = r.painter.steps
        assertTrue(plot.cell > 0)
        val y = plot.rowOf(15)
        assertTrue(r.down(plot.graphX + 1, y))
        assertEquals(Row.STEPS, r.row())
        for (i in 0 until 6) r.painter.move(plot.graphX + i * plot.cell + 1, y)
        r.painter.up(0, 0)
        val volume = (r.sound() as OpnSsgSound).volume.values
        for (i in 0 until 6) assertEquals(15, volume[i])
        assertEquals("Draw volume", s.undoLabel)
        s.undo()
        assertSame(before, s.song)
    }

    @Test
    fun theSampleListChoosesTheSoundsSample() {
        val s = session()
        val adpcm = slot(s.song) { it is OpnAdpcmSound }
        val r = Rig(s).show(true, adpcm, Page.SAMPLE, Row.ROOT)
        val other = (0 until s.song.opn.samples.size).first { it != (r.sound() as OpnAdpcmSound).sample }
        r.tap(OpnCartSoundPainter.SAMPLE + other)
        assertEquals(Row.SAMPLE, r.row())
        assertEquals(other, (r.sound() as OpnAdpcmSound).sample)
        assertEquals("Choose sample", s.undoLabel)
    }

    @Test
    fun aRowsControlMakesTheControllersEdit() {
        val s = session()
        val rhythm = slot(s.song) { it is OpnRhythmSound }
        val r = Rig(s).show(true, rhythm, Page.RHYTHM, Row.PAN)
        val id = Row.PAN.ordinal
        val rows = r.painter.settings
        if (!rows.hasControl(id)) return
        // The pan's chips stand for both, left, right and off, in the controller's order.
        val box = r.box(OpnCartSoundPainter.ROW + id)
        for (x in box.left.toInt() until box.right.toInt()) if (rows.controlAt(id, x, r.cy(OpnCartSoundPainter.ROW + id)) && rows.valueAt(id, x) == 3) {
            r.tap(x, r.cy(OpnCartSoundPainter.ROW + id))
            break
        }
        val sound = r.sound() as OpnRhythmSound
        assertFalse(sound.left || sound.right)
        assertEquals("Set pan", s.undoLabel)
    }

    // ---- pictures and motion -------------------------------------------------------------------------------------

    /** A pane drawn into pixels, for reading back what a state looks like. */
    private fun picture(palette: Palette, at: Long = 60_000L, opna: Boolean = true, prepare: (PaneView, EditorSession) -> Unit): RasterSurface {
        val surface = RasterSurface(1024, 768)
        var now = 0L
        val s = session(opna)
        val pane = PaneView(s, ViewState(kind = ViewKind.INSTRUMENT), 2f, surface, { now }, {})
        pane.palette = palette
        pane.controllerFocused = true
        prepare(pane, s)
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
    fun eachKindOfSoundIsDrawnInItsPlayersColour() {
        val song = session().song
        val kinds = listOf(1 to OpnCartScreen.GREEN, named(song, "SSG pluck", OpnPart.SSG) to OpnCartScreen.CYAN,
            slot(song) { it is OpnRhythmSound } to OpnCartScreen.MAGENTA, slot(song) { it is OpnAdpcmSound } to OpnCartScreen.YELLOW)
        for ((slot, colour) in kinds) {
            val shot = picture(Palette.CARTRIDGE_BASIC) { pane, s ->
                pane.state.instrument = slot
                val ins = s.song.opn.instrument(slot)!!
                pane.state.listenChannel = OpnEdits.firstChannel(s.song.opn.chip, ins.part)
                pane.state.instField = 2
            }
            assertTrue("slot $slot has the screen's black", count(shot, OpnCartScreen.BLACK) > 1000)
            assertTrue("slot $slot shows its player's colour", count(shot, colour) > 50)
        }
    }

    @Test
    fun basicDrawsTheSamePixelsAsFullAtRest() {
        val s0 = session().song
        for ((slot, page) in cases(s0)) {
            val set = { pane: PaneView, s: EditorSession ->
                pane.state.soundPanel("opn").advanced = page != null
                pane.state.instrument = slot
                pane.state.envelope = if (page == null) 0 else OpnInstrumentView.pages(s.song, pane.state).indexOf(page)
                pane.state.instField = if (page == null) 3 else 6
            }
            assertTrue("slot $slot ${page ?: "Sound"}", same(picture(Palette.CARTRIDGE, 60_000L, prepare = set), picture(Palette.CARTRIDGE_BASIC, 60_000L, prepare = set)))
        }
    }

    @Test
    fun basicNeverAsksForAFrameAndFullSettles() {
        val probe = session().song
        val ssg = named(probe, "SSG pluck", OpnPart.SSG)
        val adpcm = slot(probe) { it is OpnAdpcmSound }
        for ((slot, page) in listOf(1 to null, 1 to Page.SOUND, 1 to Page.EXPERT, ssg to null, ssg to Page.VOLUME, adpcm to null, adpcm to Page.SAMPLE)) {
            val name = "slot $slot ${page ?: "Sound"}"
            val s = session()
            val basic = Rig(s).show(page != null, slot, page)
            basic.frames = 0
            basic.state.instField = if (page != null) 6 else 3; basic.draw()
            OpnEdits.set(s, slot, s.song.opn.instrument(slot)!!.named("Changed"), "t"); basic.draw()
            basic.pane.controller.press(Action.AUDITION); basic.draw(); basic.now += 100; basic.draw()
            basic.pane.controller.release(Action.AUDITION)
            assertEquals("Basic draws only when something changes ($name)", 0, basic.frames)

            val full = Rig(s, palette = Palette.CARTRIDGE).show(page != null, slot, page)
            full.now = 10_000; full.draw()
            full.frames = 0
            full.draw()
            assertEquals("a settled Full screen is still ($name)", 0, full.frames)
            full.pane.controller.press(Action.AUDITION); full.draw()
            full.now += 30; full.frames = 0; full.draw()
            full.now += 120_000; full.draw(); full.frames = 0; full.draw()
            full.pane.controller.release(Action.AUDITION)
            full.now += 1_000; full.draw(); full.frames = 0; full.draw()
            assertEquals("every effect ends ($name)", 0, full.frames)
        }
    }

    // ---- the image path ----------------------------------------------------------------------------------------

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
        val probe = session().song
        val cases = listOf(1 to null, 1 to Page.EXPERT, named(probe, "SSG buzz bass", OpnPart.SSG) to Page.HARDWARE,
            slot(probe) { it is OpnRhythmSound } to null, slot(probe) { it is OpnAdpcmSound } to Page.SAMPLE)
        for ((slot, page) in cases) for ((width, height) in listOf(1024 to 768, 1240 to 1080)) for (listening in listOf(false, true)) {
            fun draw(surface: Surface) {
                var now = 0L
                val s = session()
                val pane = PaneView(s, ViewState(kind = ViewKind.INSTRUMENT, instrument = slot, instField = 5), 1f, surface, { now }, {})
                pane.state.soundPanel("opn").advanced = page != null
                if (page != null) pane.state.envelope = OpnInstrumentView.pages(s.song, pane.state).indexOf(page)
                pane.palette = Palette.CARTRIDGE
                pane.controllerFocused = true
                if (listening) pane.controller.press(Action.AUDITION)
                pane.draw(width, height)
                now = if (listening) 120L else 60_000L
                pane.draw(width, height)
            }
            val direct = RasterSurface(width, height).also { draw(it) }
            val blit = BlitSurface(RasterSurface(width, height)).also { draw(it) }
            assertEquals(2, blit.blits)
            for (y in 0 until height) for (x in 0 until width) {
                if (direct.image.getRGB(x, y) != blit.inner.image.getRGB(x, y)) throw AssertionError("slot $slot ${page ?: "Sound"} ${width}x$height differs at $x,$y")
            }
        }
    }
}
