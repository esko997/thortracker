package org.thortracker.system.ym2612

import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.ui.Align
import org.thortracker.ui.Face
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.Surface
import org.thortracker.ui.cart.Cart

/**
 * What a frame of the Mega Drive instrument view costs in the Cartridge look: a frame that changes nothing
 * allocates nothing, on every face of every kind of sound, at rest and while the sound is heard. It stands in a
 * class of its own so it can be run on the interpreter (where nothing is optimised away, as on Kotlin/Native)
 * without the pixel tests of [YmCartSoundTest].
 */
class YmCartAllocationTest {
    /** A surface that takes rectangles and keeps nothing. */
    private class Sink : Surface {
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

    private class Showing(val name: String, val slot: Int, val channel: Int, val advanced: Boolean, val page: Int = 0, val field: Int = if (advanced) 6 else 2, val key: Int = YmPcmKit.KICK_KEY)

    private class Rig(s: Showing, width: Int, height: Int) {
        val session = EditorSession(YmDemoSong.xgm2Demo())
        val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = s.slot, instField = s.field, listenChannel = s.channel, dpcmKey = s.key)
        var now = 0L
        val pane = PaneView(session, state, 2f, Sink(), { now }, {}).also { it.palette = Palette.CARTRIDGE; it.controllerFocused = true }
        val painter = YmInstrumentView.cartPainter(pane) as YmCartSoundPainter
        val w = width
        val h = height

        init {
            state.ymPanel.advanced = s.advanced
            state.envelope = s.page
        }

        fun layout() {
            pane.motion.beginFrame()
            pane.px.begin(w, h, state.zoom, full = true, nowMs = now)
            pane.controller.normalise()
        }

        fun frame() = painter.draw(pane.px, pane.px.h - Cart.FOOTER)
    }

    private companion object {
        const val FM_1 = 0
        const val PSG_1 = YmRules.PSG_FIRST
        const val PCM_1 = YmRules.PCM_FIRST

        val FACES = listOf(
            Showing("FM Sound", 7, FM_1, false),
            Showing("FM Curated", 7, FM_1, true, 0),
            Showing("FM Expert", 7, FM_1, true, 1, 11),
            Showing("FM Ch3", 40, YmRules.FM3, true, 2),
            Showing("FM Drum", 11, FM_1, true, 3),
            Showing("PSG Sound", 16, PSG_1, false),
            Showing("PSG Sound on Noise", 21, YmRules.NOISE, false, field = 5),
            Showing("PSG Volume", 16, PSG_1, true, 0, 9),
            Showing("PSG Arpeggio", 18, PSG_1, true, 1, 7),
            Showing("PSG Pitch", 16, PSG_1, true, 2, 8),
            Showing("PSG Noise", 21, YmRules.NOISE, true, 3, 7),
            Showing("PCM Sound", 48, PCM_1, false),
            Showing("PCM Sound bass", 50, PCM_1, false, key = YmPcmKit.BASS_ROOT),
            Showing("PCM Advanced", 48, PCM_1, true, 0, 10),
            Showing("PCM Advanced bass", 50, PCM_1, true, 0, 6, key = YmPcmKit.BASS_ROOT),
            Showing("FM Sound empty", 64, FM_1, false),
            Showing("FM Curated empty", 64, FM_1, true, 0),
            Showing("PSG Sound empty", 64, PSG_1, false),
            Showing("PSG Volume empty", 64, PSG_1, true, 0),
            Showing("PCM Sound empty", 64, PCM_1, false),
            Showing("PCM Advanced empty", 64, PCM_1, true, 0),
        )
    }

    @Test
    fun aSettledFrameAllocatesNothing() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        val failures = ArrayList<String>()
        for ((width, height) in listOf(1024 to 768, 1240 to 1080)) for (s in FACES) {
            val r = Rig(s, width, height)
            r.layout(); r.frame()
            r.now = 60_000
            r.layout()
            repeat(60) { r.frame() }
            val perFrame = leastPerFrame(bean, thread) { r.frame() }
            println("ym-cart-alloc ${s.name} ${width}x$height: $perFrame bytes a frame")
            if (perFrame != 0L) failures += "${s.name} ${width}x$height allocates $perFrame bytes a frame"
        }
        // The same while a sound plays and the console follows it.
        for (s in FACES.filter { it.slot != 64 }) {
            val r = Rig(s, 1024, 768)
            r.layout(); r.frame()
            r.pane.controller.press(Action.AUDITION)
            r.layout(); r.frame()
            // The clock is read once a frame, by the pane (Motion.beginFrame), not by the painter. (It is a MotionClock, which
            // boxes nothing: the CartShell and pane tests measure that.)
            r.now += 150
            r.layout()
            repeat(60) { r.frame() }
            val perFrame = leastPerFrame(bean, thread) { r.frame() }
            r.pane.controller.release(Action.AUDITION)
            println("ym-cart-alloc ${s.name} playing: $perFrame bytes a frame")
            if (perFrame != 0L) failures += "${s.name} playing allocates $perFrame bytes a frame"
        }
        assertTrue(failures.joinToString("; "), failures.isEmpty())
    }

    /**
     * Bytes a frame allocates, as the least of three runs of 40 frames: what the virtual machine allocates on this
     * thread once in a while for itself is not the painter's, and does not repeat.
     */
    private fun leastPerFrame(bean: com.sun.management.ThreadMXBean, thread: Long, frame: () -> Unit): Long {
        var least = Long.MAX_VALUE
        repeat(3) {
            val before = bean.getThreadAllocatedBytes(thread)
            repeat(40) { frame() }
            least = minOf(least, (bean.getThreadAllocatedBytes(thread) - before) / 40)
        }
        return least
    }
}
