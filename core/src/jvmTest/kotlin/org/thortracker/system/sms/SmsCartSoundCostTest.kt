package org.thortracker.system.sms

import org.thortracker.AllocationBudget
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.Align
import org.thortracker.ui.Face
import org.thortracker.ui.Surface
import org.thortracker.ui.cart.Cart

/**
 * What the Master System Cartridge screen costs a frame once it has settled: nothing, on every face and page of every
 * kind of sound, while a sound plays, and in the view's own per-frame work. Kept apart from [SmsCartSoundTest] so it
 * can be run on the interpreter (`-Xint`), where no allocation is optimised away, as Kotlin/Native will not. It asks
 * for none in either mode.
 */
class SmsCartSoundCostTest {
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

    private inner class Rig(palette: Palette = Palette.CARTRIDGE) {
        val session = EditorSession(SmsSystem.FM_DRUMS.demo())
        val state = ViewState(kind = ViewKind.INSTRUMENT)
        val surface = Quiet()
        var now = 0L
        val pane = PaneView(session, state, 2f, surface, { now }, {}).also { it.palette = palette; it.controllerFocused = true }
        val painter = SmsInstrumentView.cartPainter(pane) as SmsCartSoundPainter
        val px get() = pane.px
        val bottom get() = px.h - Cart.FOOTER

        fun draw() {
            pane.motion.beginFrame()
            px.begin(1024, 768, state.zoom, full = !pane.palette.basic, nowMs = now)
            pane.controller.normalise()
            painter.draw(px, bottom)
        }

        fun show(page: Int?, slot: Int, field: Int, listen: Int): Rig {
            state.soundPanel("sms").advanced = page != null
            state.instrument = slot
            state.listenChannel = listen
            state.envelope = page ?: 0
            state.instField = field
            draw()
            return this
        }
    }

    private companion object {
        const val FM_1 = SmsLayout.FIRST_FM
        const val KICK_CHANNEL = SmsLayout.FIRST_FM + 6

        /** (slot, Listen channel, pages): a tone, a noise on Square 3, a built-in and the custom voice, both kits, empty slots. */
        val SOUNDS = listOf(Triple(1, 0, 4), Triple(12, 3, 4), Triple(15, FM_1, 3), Triple(28, FM_1, 3), Triple(34, KICK_CHANNEL, 1),
            Triple(33, KICK_CHANNEL, 1), Triple(64, 0, 4), Triple(64, FM_1, 3))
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
        for ((slot, listen, pages) in SOUNDS) for (page in listOf<Int?>(null) + (0 until pages)) for (field in listOf(3, 6, 0)) {
            // On the Sound face 6 stands for the Listen plate and 0 for the strip, where the D-pad can put the cursor.
            val r = Rig().show(page, slot, if (page == null) (when (field) { 6 -> SmsSoundFace.LISTEN; 0 -> SmsSoundFace.STRIP; else -> 3 }) else field, listen)
            r.now = 60_000
            r.draw()
            val perFrame = least(bean, thread) { r.painter.draw(r.px, r.bottom) }
            val where = "slot $slot ${page ?: "Sound"} field $field"
            println("sms-cart-alloc${if (interpreted) " (interpreted)" else ""} $where: $perFrame bytes a frame")
            assertTrue("$where allocates $perFrame bytes a frame", perFrame <= allowed)
        }
        // The same while a sound plays and the display follows it.
        for ((slot, listen) in listOf(1 to 0, 12 to 3, 28 to FM_1)) {
            val r = Rig().show(null, slot, 3, listen)
            r.pane.controller.press(Action.AUDITION)
            r.draw()
            r.now += 150
            r.pane.motion.beginFrame()
            val perFrame = least(bean, thread) { r.painter.draw(r.px, r.bottom) }
            r.pane.controller.release(Action.AUDITION)
            println("sms-cart-alloc${if (interpreted) " (interpreted)" else ""} slot $slot playing: $perFrame bytes a frame")
            assertTrue("slot $slot playing allocates $perFrame bytes a frame", perFrame <= allowed)
        }
    }

    @Test
    fun theViewsOwnFrameWorkAllocatesNothingEither() {
        // normalise() runs before every frame: its row lists and an empty slot's default sound are made once, not each time.
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        for ((slot, listen, pages) in SOUNDS) for (page in 0 until pages) {
            val r = Rig(Palette.CARTRIDGE_BASIC).show(page, slot, 6, listen)
            val perCall = least(bean, thread) { SmsInstrumentView.normalise(r.pane.controller) }
            assertTrue("slot $slot page $page: normalise allocates $perCall bytes", perCall <= AllocationBudget.bytes)
        }
    }
}
