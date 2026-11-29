package org.thortracker.system.vsu

import org.thortracker.AllocationBudget
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.system.panel.SoundFaceBinding
import org.thortracker.system.vsu.VsuInstrumentView.Page
import org.thortracker.ui.Align
import org.thortracker.ui.Face
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.Surface
import org.thortracker.ui.cart.Cart

/**
 * What the Virtual Boy Cartridge screen costs a frame once it has settled: nothing, on every face and page, on every
 * lane's kind of picture, while a sound plays, and in the view's own per-frame work. Kept apart from
 * [VsuCartSoundTest] so it can be run on the interpreter (`-Xint`), where no allocation is optimised away, as
 * Kotlin/Native will not. It asks for none in either mode.
 */
class VsuCartSoundCostTest {
    private val interpreted = java.lang.management.ManagementFactory.getRuntimeMXBean().inputArguments.contains("-Xint")

    /** Bytes a frame may allocate. */
    private val allowed = 0L
    private val warm = if (interpreted) 3 else 300
    private val runs = if (interpreted) 10 else 200

    /** A surface that only takes rectangles and keeps nothing, so what is measured is the painter's own. */
    private class Quiet : Surface {
        override fun fillRect(l: Float, t: Float, r: Float, b: Float, color: Int) {}
        override fun fillRound(l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) {}
        override fun strokeRect(l: Float, t: Float, r: Float, b: Float, color: Int, width: Float, radius: Float) {}
        override fun line(x0: Float, y0: Float, x1: Float, y1: Float, color: Int, width: Float) {}
        override fun fillCircle(cx: Float, cy: Float, radius: Float, color: Int) {}
        override fun strokeCircle(cx: Float, cy: Float, radius: Float, color: Int, width: Float) {}
        override fun polyline(xs: FloatArray, ys: FloatArray, count: Int, color: Int, width: Float) {}
        override fun text(s: String, x: Float, top: Float, h: Float, color: Int, face: Face, bold: Boolean, size: Float, align: Align) {}
        override fun textWidth(s: String, face: Face, bold: Boolean, size: Float) = s.length * size / 2
    }

    private inner class Rig(val session: EditorSession, val width: Int, val height: Int, zoom: PaneZoom, palette: Palette = Palette.CARTRIDGE) {
        val state = ViewState(kind = ViewKind.INSTRUMENT, zoom = zoom)
        val surface = Quiet()
        var now = 0L
        val pane = PaneView(session, state, 2f, surface, { now }, {}).also { it.palette = palette; it.controllerFocused = true }
        val painter = VsuInstrumentView.cartPainter(pane) as VsuCartSoundPainter
        val px get() = pane.px
        val bottom get() = px.h - Cart.FOOTER

        fun draw() {
            pane.motion.beginFrame()
            px.begin(width, height, state.zoom, full = !pane.palette.basic, nowMs = now)
            pane.controller.normalise()
            painter.draw(px, bottom)
        }

        fun show(page: Page?, slot: Int, field: Int, lane: Int): Rig {
            state.soundPanel("vsu").advanced = page != null
            state.instrument = slot
            state.listenChannel = lane
            state.envelope = page?.ordinal ?: 0
            state.instField = field
            draw()
            return this
        }
    }

    private companion object {
        const val W5 = VsuRules.SWEEP_LANE
        const val NOISE = VsuRules.NOISE_LANE

        /** (slot, Listen lane): the lead, Wave 5's modulation, sweep down and the riser that stops, the tom, a noise drum, an overflow, an empty slot, Wave 5's page on another lane. */
        val SOUNDS = listOf(1 to 0, 8 to W5, 9 to W5, 11 to W5, 12 to 2, 14 to NOISE, 20 to W5, 40 to 0, 9 to 1)

        val DISPLAYS = listOf(
            Triple(1024, 768, PaneZoom.NORMAL),  // Brick, 341 x 256
            Triple(1240, 1080, PaneZoom.NORMAL), // Thor bottom, 413 x 360: a tall eye
            Triple(1280, 800, PaneZoom.SMALL),   // Deck one step out, 640 x 400: every control beside its label
        )
    }

    private fun session(): EditorSession = EditorSession(VsuSystem.demo()).also {
        it.setVsuInstrument(20, VsuInstrument("Overflow", wave = 2, envelope = true, interval = 4,
            freqMod = VsuFreqMod(on = true, slowClock = true, interval = 3, up = true, shift = 0)), "Fixture")
    }

    /** Bytes a call of [frame] allocates, as the least of three runs. */
    private fun least(bean: com.sun.management.ThreadMXBean, thread: Long, frame: () -> Unit): Long {
        repeat(warm) { frame() }
        var least = Long.MAX_VALUE
        repeat(3) {
            val before = bean.getThreadAllocatedBytes(thread)
            repeat(runs) { frame() }
            least = minOf(least, (bean.getThreadAllocatedBytes(thread) - before) / runs)
        }
        return least
    }

    @Test
    fun aSettledFrameAllocatesNothing() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        val s = session()
        for ((w, h, zoom) in DISPLAYS) for ((slot, lane) in SOUNDS) for (page in listOf<Page?>(null) + Page.entries) {
            // Sound: the level eye and the motion eye; Advanced: a setting, and one the lane may ignore.
            // Sound: the cursor on the strip too, whose caps then name Left and Right; Advanced: the page tabs too.
            for (field in if (page == null) listOf(4, 6, SoundFaceBinding.STRIP) else listOf(5, 8, VsuInstrumentView.rows(ViewState(envelope = page.ordinal)).indexOf(VsuInstrumentView.Row.PAGE))) {
                val r = Rig(s, w, h, zoom).show(page, slot, field, lane)
                r.now = 60_000
                r.draw()
                val perFrame = least(bean, thread) { r.painter.draw(r.px, r.bottom) }
                val where = "${r.px.w}x${r.px.h} slot $slot lane $lane ${page ?: "Sound"} field $field"
                println("vsu-cart-alloc${if (interpreted) " (interpreted)" else ""} $where: $perFrame bytes a frame")
                assertTrue("$where allocates $perFrame bytes a frame", perFrame <= allowed)
            }
        }
    }

    @Test
    fun aFrameWhileTheSoundIsHeardAllocatesNothingEither() {
        // While Listen is held the eyes follow the note: the wave's read position, the bit of the noise, the playhead.
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        val s = session()
        for ((slot, lane) in SOUNDS.filter { it.first != 40 }) for (page in listOf<Page?>(null, Page.SOUND, Page.WAVE5, Page.PITCH)) {
            val r = Rig(s, 1024, 768, PaneZoom.NORMAL).show(page, slot, if (page == null) 6 else 5, lane)
            r.now = 60_000
            r.draw()
            r.pane.controller.press(Action.AUDITION)
            r.draw()
            r.now += 130
            r.pane.motion.beginFrame()
            r.px.begin(1024, 768, r.state.zoom, full = true, nowMs = r.now)
            val perFrame = least(bean, thread) { r.painter.draw(r.px, r.bottom) }
            r.pane.controller.release(Action.AUDITION)
            println("vsu-cart-alloc${if (interpreted) " (interpreted)" else ""} slot $slot lane $lane ${page ?: "Sound"} playing: $perFrame bytes a frame")
            assertTrue("slot $slot lane $lane ${page ?: "Sound"} playing allocates $perFrame bytes a frame", perFrame <= allowed)
        }
    }

    @Test
    fun theViewsOwnFrameWorkAllocatesNothingEither() {
        // normalise() runs before every frame.
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        val s = session()
        for ((slot, lane) in SOUNDS) for (page in listOf<Page?>(null) + Page.entries) {
            val r = Rig(s, 1024, 768, PaneZoom.NORMAL, Palette.CARTRIDGE_BASIC).show(page, slot, 6, lane)
            val perCall = least(bean, thread) { VsuInstrumentView.normalise(r.pane.controller) }
            assertTrue("slot $slot ${page ?: "Sound"}: normalise allocates $perCall bytes", perCall <= AllocationBudget.bytes)
        }
    }
}
