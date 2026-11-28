package org.thortracker.system.gba

import org.thortracker.AllocationBudget
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.system.gba.GbaSoundView.Row
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.Align
import org.thortracker.ui.Face
import org.thortracker.ui.Surface
import org.thortracker.ui.cart.Cart

/**
 * A settled frame of the GBA sound editor allocates nothing: the view's own normalise and the painter's draw, on both
 * faces and every page, at the smallest and the largest canvas. Kept apart from [GbaCartSoundTest] so it can be run
 * on the interpreter, where the JIT cannot hide what Kotlin/Native would allocate.
 */
class GbaCartAllocationTest {
    /** A platform that takes the rectangles and does nothing with them, so only the painter's own allocation is counted. */
    private object Quiet : Surface {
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

    @Test
    fun aSettledFrameAllocatesNothing() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        val session = EditorSession(GbaCartShotsTest.kitSong())
        for ((size, zoom) in listOf((1024 to 768) to PaneZoom.NORMAL, (1280 to 800) to PaneZoom.SMALL)) for (slot in listOf(1, 7, 40)) for (page in -1..3) {
            val (w, h) = size
            val state = ViewState(kind = ViewKind.INSTRUMENT, zoom = zoom, instrument = slot, dpcmKey = 48, octave = 4, dpcmSample = -1)
            state.soundPanel("gba-maxmod").advanced = page >= 0
            if (page >= 0) state.envelope = page
            val row = when (page) { -1 -> Row.KEY; 0 -> Row.LOOP_START; 1 -> Row.KEY; else -> Row.POINT }
            state.instField = GbaSoundView.rows(state).indexOf(row)
            val pane = PaneView(session, state, 2f, Quiet, { 60_000L }, {})
            pane.palette = Palette.CARTRIDGE
            pane.controllerFocused = true
            val painter = GbaSoundView.cartPainter(pane) as GbaCartSoundPainter
            val px = pane.px
            pane.motion.beginFrame()
            px.begin(w, h, zoom, full = true, nowMs = 60_000L)
            val bottom = px.h - Cart.FOOTER
            val controller = pane.controller
            repeat(40) { GbaSoundView.normalise(controller); painter.draw(px, bottom) }
            // The least of three rounds: the JVM now and then charges a one-off few kilobytes of its own to the thread.
            var perFrame = Long.MAX_VALUE
            repeat(3) {
                val before = bean.getThreadAllocatedBytes(thread)
                repeat(100) { GbaSoundView.normalise(controller); painter.draw(px, bottom) }
                perFrame = minOf(perFrame, (bean.getThreadAllocatedBytes(thread) - before) / 100)
            }
            val where = "${px.w}x${px.h} slot $slot ${if (page < 0) "Sound" else "page $page"}"
            println("gba-cart-alloc $where: $perFrame bytes a frame")
            assertTrue("$where allocates $perFrame bytes a frame", perFrame <= AllocationBudget.bytes)
        }
    }
}
