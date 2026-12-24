package org.thortracker.system.gb

import org.thortracker.AllocationBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.ui.Align
import org.thortracker.ui.Face
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.Rect
import org.thortracker.ui.Surface
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartFont
import org.thortracker.ui.cart.CartSound

/**
 * The Game Boy instrument view in the Cartridge look: its layout on every device's canvas, its touch targets, and
 * that a touch makes the same edit as the same touch on the original painters.
 */
class GbCartSoundTest {
    private val session = EditorSession(GbSystem.demo())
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
        fun reset() { rects = 0; other = 0; outside = 0; ragged = 0 }
    }

    /** One pane showing the instrument view through the Cartridge painter, drawn and touched in canvas pixels. */
    private inner class Rig(val width: Int = 1024, val height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL, palette: Palette = Palette.CARTRIDGE_BASIC) {
        val state = ViewState(kind = ViewKind.INSTRUMENT, zoom = zoom)
        val surface = Counting(width, height)
        var now = 0L
        var frames = 0
        val pane = PaneView(session, state, 2f, surface, { now }, { frames++ }).also { it.palette = palette; it.controllerFocused = true }
        val painter = GbSoundView.cartPainter(pane) as GbCartSoundPainter
        val px get() = pane.px
        val bottom get() = px.h - Cart.FOOTER

        fun draw() {
            pane.motion.beginFrame()
            px.begin(width, height, state.zoom, full = !pane.palette.basic, nowMs = now)
            surface.scale = px.k
            surface.originX = px.px(0)
            surface.originY = px.py(0)
            pane.controller.normalise()
            painter.draw(px, bottom)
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
        fun sound(): GbInstrument = GbSoundView.sound(session.song, state)!!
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

    private fun overlap(a: Rect, b: Rect) = a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    // ---- layout ------------------------------------------------------------------------------------------------

    @Test
    fun everyControlHasItsOwnTargetInsideTheCanvasOnEveryDevice() {
        for ((w, h, zoom) in displays) for (bank in GbBank.entries) for (advanced in listOf(false, true)) {
            val r = Rig(w, h, zoom)
            r.state.bank = bank.ordinal
            r.state.gbPanel.advanced = advanced
            r.state.instField = 2
            r.draw()
            val where = "${r.px.w}x${r.px.h} $bank ${if (advanced) "Advanced" else "Sound"}"
            assertEquals("$where draws only rectangles", 0, r.surface.other)
            assertEquals("$where stays inside the pane", 0, r.surface.outside)
            assertEquals("$where draws whole canvas pixels", 0, r.surface.ragged)
            assertTrue("$where draws", r.surface.rects > 200)

            val chrome = listOf(CartSound.TAB, CartSound.TAB + 1, CartSound.NAME, CartSound.PREVIOUS, CartSound.NEXT, CartSound.LISTEN) +
                (0 until GbCartSoundPainter.SLOTS).map { CartSound.SLOT + it }
            val banks = GbBank.entries.map { GbCartSoundPainter.BANK + it.ordinal }
            val own = if (advanced) (1..1 + SoundParams.forKind(bank).size).map { GbCartSoundPainter.ROW + it }
                else (0 until GbMusicalMacros.count(bank)).map { GbCartSoundPainter.CONTROL + it }
            val all = chrome + banks + own
            for (id in all) {
                val b = r.box(id)
                assertTrue("$where target $id inside the canvas: $b", b.left >= 0 && b.top >= 0 && b.right <= r.px.w && b.bottom <= r.bottom)
                assertTrue("$where target $id is big enough to touch: $b", b.width() >= 12 && b.height() >= 12)
            }
            for (i in all.indices) for (j in i + 1 until all.size) {
                assertFalse("$where targets ${all[i]} and ${all[j]} overlap", overlap(r.box(all[i]), r.box(all[j])))
            }
            // The chip's own rows lie between the slot strip and the description.
            for (id in banks + own) {
                val b = r.box(id)
                assertTrue("$where target $id in the chip's rows: $b", b.top >= CartSound.STRIP_TOP + CartSound.STRIP_HEIGHT && b.bottom <= r.box(CartSound.LISTEN).top + 2)
            }
            assertEquals("$where drawable wave", bank == GbBank.WAVE && !advanced, r.has(GbCartSoundPainter.DRAW))
        }
    }

    @Test
    fun controlsStandInTheOrderTheDPadWalksThem() {
        for ((w, h, zoom) in displays) for (bank in GbBank.entries) {
            val r = Rig(w, h, zoom)
            r.state.bank = bank.ordinal
            r.draw()
            // Sound: Left and Right walk the controls, which stand left to right in one row.
            val controls = (0 until GbMusicalMacros.count(bank)).map { r.box(GbCartSoundPainter.CONTROL + it) }
            for (i in 1 until controls.size) {
                assertTrue(controls[i].left >= controls[i - 1].right)
                assertEquals(controls[0].top, controls[i].top)
            }
            // Advanced: Up and Down walk mode, slot, name and settings, which stand top to bottom.
            r.state.gbPanel.advanced = true
            r.draw()
            val rows = (1..1 + SoundParams.forKind(bank).size).map { r.box(GbCartSoundPainter.ROW + it) }
            assertTrue(r.box(CartSound.TAB).bottom <= r.box(CartSound.SLOT).top + 1)
            assertTrue(r.box(CartSound.SLOT).bottom <= rows[0].top)
            for (i in 1 until rows.size) assertTrue(rows[i].top >= rows[i - 1].bottom)
        }
    }

    @Test
    fun extraRoomGoesToTheGameBoyScreen() {
        // The control row keeps its height and the Advanced list its width; the screen takes the rest.
        val small = rig(1024, 768)
        val large = rig(1280, 800, PaneZoom.SMALL)
        assertEquals(small.box(GbCartSoundPainter.CONTROL).height(), large.box(GbCartSoundPainter.CONTROL).height())
        assertTrue(large.box(GbCartSoundPainter.CONTROL).top - CartSound.STRIP_TOP > small.box(GbCartSoundPainter.CONTROL).top - CartSound.STRIP_TOP + 100)
        small.state.gbPanel.advanced = true; small.draw()
        large.state.gbPanel.advanced = true; large.draw()
        assertTrue(large.box(GbCartSoundPainter.ROW + 1).width() - small.box(GbCartSoundPainter.ROW + 1).width() <= 16)
        assertTrue(large.box(GbCartSoundPainter.ROW + 1).left - small.box(GbCartSoundPainter.ROW + 1).left > 250)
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
        check(GbCartWords.MODE); check(GbCartWords.SLOT); check(GbCartWords.NAME)
        for (bank in GbBank.entries) for (p in SoundParams.forKind(bank)) check(GbCartWords.register(p))
        val sounds = ArrayList<GbInstrument>()
        for (bank in GbBank.entries) {
            sounds += GbInstrument(kind = bank)
            sounds += GbInstrument(kind = bank, volume = 9, envelopePace = 3, lengthEnabled = true, duty = 3)
            for (control in 0 until GbMusicalMacros.count(bank)) for (step in 0 until GbMusicalMacros.steps(bank, control)) {
                var s = GbMusicalMacros.apply(control, GbInstrument(kind = bank), step)
                sounds += s
                // Each length under each shape has a sentence of its own.
                if (bank != GbBank.WAVE) for (shape in 0..2) { s = GbMusicalMacros.apply(1, s, shape); sounds += GbMusicalMacros.apply(2, s, step.coerceAtMost(3)) }
            }
            sounds += GbInstrument(kind = bank, volume = 7, envelopePace = 5, sweepTime = 3, sweepShift = 2, sweepDirection = 1, waveVolume = 0)
        }
        for (s in sounds) for (control in 0 until GbMusicalMacros.count(s.kind)) {
            val state = GbCartWords.state(s, control)
            check(state)
            val lead = GbCartWords.lead(s.kind, control)
            if (lead.isNotEmpty()) check(lead)
        }
    }

    // ---- touch -------------------------------------------------------------------------------------------------

    @Test
    fun pageTabsSwitchFacesWithoutTouchingThePatch() {
        val r = rig()
        val before = session.song
        r.tap(CartSound.TAB + 1)
        assertTrue(r.state.gbPanel.advanced)
        assertTrue(r.painter.advancedShown)
        r.tap(CartSound.TAB)
        assertFalse(r.state.gbPanel.advanced)
        assertSame(before, session.song)
        assertFalse(session.canUndo)
    }

    @Test
    fun slotsBanksAndTheStepCapsSelectAndPublishLikeTheOriginalShell() {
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
        r.tap(GbCartSoundPainter.BANK + GbBank.NOISE.ordinal)
        assertEquals(GbBank.NOISE.ordinal, r.state.bank)
        assertEquals(GbSystem.bankOf(GbBank.NOISE), session.selection.bank)
        r.tap(GbCartSoundPainter.BANK + GbBank.WAVE.ordinal)
        assertEquals(GbBank.WAVE.ordinal, r.state.bank)
        // Advanced: choosing a slot focuses the slot field.
        r.state.gbPanel.advanced = true
        r.state.instField = 3
        r.draw()
        r.tap(CartSound.SLOT + 6)
        assertEquals(7, r.state.instrument)
        assertEquals(0, r.state.instField)
        assertFalse(session.canUndo)
    }

    @Test
    fun nameTargetsFocusTheNameOnBothFaces() {
        val r = rig()
        r.tap(CartSound.NAME)
        assertEquals(1, r.state.instField)
        r.state.gbPanel.advanced = true
        r.state.instField = 5
        r.draw()
        r.tap(GbCartSoundPainter.ROW + 1)
        assertEquals(1, r.state.instField)
        assertFalse(session.canUndo)
    }

    @Test
    fun soundControlsMakeTheSameEditAsTheOriginalScreenAndUndoAsOneStep() {
        for (bank in GbBank.entries) for (control in 0 until GbMusicalMacros.count(bank)) for (step in 0 until GbMusicalMacros.steps(bank, control)) {
            val r = rig()
            r.state.bank = bank.ordinal
            r.draw()
            val before = session.song
            val expected = GbMusicalMacros.apply(control, r.sound(), step)
            val (x, y) = soundChip(r, bank, control, step)
            r.tap(x, y)
            val where = "$bank control $control step $step"
            assertEquals(where, control + 2, r.state.instField)
            assertEquals(where, expected, r.sound())
            if (expected != before.bank(bank)[0]) {
                assertEquals(where, "Set ${GbMusicalMacros.label(bank, control).lowercase()}", session.undoLabel)
                session.undo()
            }
            assertSame(where, before, session.song)
        }
    }

    /** The centre of choice [step] of Sound control [control]: found by sweeping the control's box for the chip that sets it. */
    private fun soundChip(r: Rig, bank: GbBank, control: Int, step: Int): Pair<Int, Int> {
        val box = r.box(GbCartSoundPainter.CONTROL + control)
        val steps = GbMusicalMacros.steps(bank, control)
        val grid = bank == GbBank.WAVE && control == 0
        val cols = if (grid) 8 else steps
        val pitch = (box.width().toInt() - 14) / cols
        val x = box.left.toInt() + 10 + (step % cols) * pitch + pitch / 2
        val y = box.top.toInt() + (if (grid) 13 else 26) + (step / cols) * 14 + 6
        return x to y
    }

    @Test
    fun draggingAcrossASoundControlIsOneUndoStepAndIsHeardWhileListenIsHeld() {
        val r = rig()
        val before = session.song
        val box = r.box(GbCartSoundPainter.CONTROL + 1) // Shape
        val y = box.top.toInt() + 32
        r.pane.controller.press(Action.AUDITION)
        val heard = auditions.size
        assertTrue(r.down(box.left.toInt() + 12, y))
        r.painter.move(box.centerX().toInt(), y)
        r.painter.move(box.right.toInt() + 40, y) // past the end: the last choice
        r.painter.up(box.right.toInt() + 40, y)
        r.pane.controller.release(Action.AUDITION)
        assertEquals(2, GbMusicalMacros.value(1, r.sound()))
        assertTrue("each change is heard", auditions.size >= heard + 2)
        assertNull(r.state.gbPanel.cancelTouch)
        session.undo()
        assertSame(before, session.song)
    }

    @Test
    fun advancedRowsMakeTheSameEditsAsTheOriginalPanel() {
        for (bank in GbBank.entries) {
            val params = SoundParams.forKind(bank)
            for ((i, p) in params.withIndex()) for (value in setOf(p.min, p.max, (p.min + p.max) / 2)) {
                // The 256-step length slider is narrower than its range on the smallest canvas: only its ends are exact.
                if (p.max - p.min > 64 && value != p.min && value != p.max) continue
                val r = rig()
                r.state.bank = bank.ordinal
                r.state.gbPanel.advanced = true
                r.draw()
                val before = session.song
                val where = "$bank ${p.label} = $value"
                val (x, y) = advancedPoint(r, p, i + 2, value)
                r.tap(x, y)
                assertEquals(where, i + 2, r.state.instField)
                assertEquals(where, p.set(before.bank(bank)[0], value), r.sound())
                if (session.song !== before) {
                    assertEquals(where, if (p === SoundParams.wave) "Set wave" else "Set ${p.label.lowercase()}", session.undoLabel)
                    session.undo()
                }
                assertSame(where, before, session.song)
            }
        }
    }

    /** Where to touch row [field] to set [p] to [value]: a chip, a wave cell or a point along the slider. */
    private fun advancedPoint(r: Rig, p: SoundParam, field: Int, value: Int): Pair<Int, Int> {
        val box = r.box(GbCartSoundPainter.ROW + field)
        val x0 = box.left.toInt()
        val right = box.right.toInt() - 3
        val cx = x0 + 80
        return when {
            p === SoundParams.wave -> {
                val pitch = (box.width().toInt() - 13) / 8
                (x0 + 10 + (value % 8) * pitch + pitch / 2) to (box.bottom.toInt() - 28 + (value / 8) * 14 + 6)
            }
            p.choice -> {
                val count = p.max - p.min + 1
                val pitch = if (count == 2) (right - cx + 1) / count else (right - cx - 33) / count
                (cx + (value - p.min) * pitch + pitch / 2) to box.centerY().toInt()
            }
            else -> {
                val sw = right - cx - 22
                (cx + 2 + Math.round((value - p.min).toFloat() * (sw - 5) / (p.max - p.min))) to box.centerY().toInt()
            }
        }
    }

    @Test
    fun aSliderDragIsOneUndoStepAndTheLabelOnlyFocuses() {
        val r = rig()
        r.state.gbPanel.advanced = true
        r.draw()
        val before = session.song
        val box = r.box(GbCartSoundPainter.ROW + 3) // Volume
        val y = box.centerY().toInt()
        r.tap(box.left.toInt() + 20, y) // the label
        assertEquals(3, r.state.instField)
        assertSame(before, session.song)
        assertTrue(r.down(box.left.toInt() + 90, y))
        for (x in box.left.toInt() + 90..box.right.toInt() step 7) r.painter.move(x, y)
        r.painter.up(box.right.toInt(), y)
        assertEquals(15, r.sound().volume)
        session.undo()
        assertSame(before, session.song)
        assertFalse(session.canUndo)
    }

    @Test
    fun aTouchNeverEditsWhileAHeldEditIsBlockedAndADragEndsWhenItsSoundGoesAway() {
        val r = rig()
        val before = session.song
        r.pane.controller.press(Action.EDIT)
        r.tap(CartSound.SLOT + 1) // changes the subject under a held Edit: blocks it
        assertTrue(r.state.gbPanel.editBlocked)
        val box = r.box(GbCartSoundPainter.CONTROL)
        assertTrue(r.down(box.centerX().toInt(), box.top.toInt() + 32))
        r.painter.up(0, 0)
        assertSame(before, session.song)
        r.pane.controller.release(Action.EDIT)
        assertFalse(r.state.gbPanel.editBlocked)

        // A drag pinned to slot 2 stops writing once the slot changes under it.
        assertTrue(r.down(box.left.toInt() + 12, box.top.toInt() + 32))
        val dragged = session.song
        r.state.instrument = 5
        r.state.gbPanel.invalidate()
        r.painter.move(box.right.toInt() - 4, box.top.toInt() + 32)
        r.painter.up(0, 0)
        assertSame(dragged, session.song)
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

    @Test
    fun theWaveOnTheScreenIsDrawnWithAFingerAsOneUndoStep() {
        val r = rig()
        r.state.bank = GbBank.WAVE.ordinal
        r.draw()
        val before = session.song
        val wave = r.sound().wave
        val box = r.box(GbCartSoundPainter.DRAW)
        val cw = box.width().toInt() / 32
        val rh = box.height().toInt() / 16
        // A stroke from the first sample at the top to the last at the bottom: a falling ramp, with no gaps.
        assertTrue(r.down(box.left.toInt() + cw / 2, box.top.toInt() + rh / 2))
        r.painter.move(box.left.toInt() + 16 * cw, box.centerY().toInt())
        r.painter.move(box.right.toInt() - cw / 2 - 1, box.bottom.toInt() - rh / 2 - 1)
        r.painter.up(0, 0)
        val drawn = session.song.gb.waves[wave]
        assertEquals(15, drawn.first())
        assertEquals(0, drawn.last())
        for (i in 1 until drawn.size) assertTrue("falls: $drawn", drawn[i] <= drawn[i - 1])
        assertNotEquals(before.gb.waves[wave], drawn)
        assertEquals("Draw wave", session.undoLabel)
        session.undo()
        assertSame(before, session.song)
    }

    // ---- motion ------------------------------------------------------------------------------------------------

    @Test
    fun basicNeverAsksForAFrameAndFullSettles() {
        val basic = rig()
        basic.frames = 0
        basic.state.instrument = 3; basic.state.instField = 3; basic.draw()
        session.editInstrument(GbBank.PULSE, 3, "t") { it.copy(duty = 0) }; basic.draw()
        basic.pane.controller.press(Action.AUDITION); basic.draw(); basic.now += 100; basic.draw()
        basic.pane.controller.release(Action.AUDITION)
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
        session.editInstrument(GbBank.PULSE, 2, "t") { it.copy(duty = 1) }; full.draw() // value flash
        assertTrue(full.frames > 0)
        full.now += 1_000; full.frames = 0; full.draw()
        assertEquals(0, full.frames)
        // While a held sound lasts the screen shows it; a sound that has died away leaves it still.
        session.editInstrument(GbBank.PULSE, 2, "t") { it.copy(volume = 12, envelopePace = 0) }
        full.now += 1_000; full.draw()
        full.pane.controller.press(Action.AUDITION); full.draw()
        full.now += 5_000; full.frames = 0; full.draw()
        assertTrue("a held tone keeps the screen moving", full.frames > 0)
        full.pane.controller.release(Action.AUDITION)
        session.editInstrument(GbBank.PULSE, 2, "t") { it.copy(volume = 12, envelopeDirection = 0, envelopePace = 1) }
        full.now += 1_000; full.draw()
        full.pane.controller.press(Action.AUDITION); full.draw()
        full.now += 5_000; full.frames = 0; full.draw()
        assertEquals("a pluck that has faded leaves the screen still", 0, full.frames)
        full.pane.controller.release(Action.AUDITION)
    }

    @Test
    fun aSettledFrameAllocatesNothing() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        for (advanced in listOf(false, true)) for (bank in GbBank.entries) {
            val r = rig(palette = Palette.CARTRIDGE)
            r.state.bank = bank.ordinal
            r.state.gbPanel.advanced = advanced
            r.state.instField = 3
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
            println("gb-cart-alloc $bank ${if (advanced) "Advanced" else "Sound"}: $perFrame bytes a frame, ${r.surface.rects / 501} rectangles")
            // Nothing may allocate once the screen has settled. (CartFont finds every glyph, the signs outside ASCII
            // too, by array index and a scan of a CharArray: it boxes nothing.)
            assertTrue("$bank ${if (advanced) "Advanced" else "Sound"} allocates $perFrame bytes a frame", perFrame <= AllocationBudget.bytes)
        }
    }
}
