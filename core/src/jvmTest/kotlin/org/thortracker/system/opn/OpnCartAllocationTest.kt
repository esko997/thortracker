package org.thortracker.system.opn

import org.thortracker.AllocationBudget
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
import org.thortracker.ui.Surface
import org.thortracker.ui.cart.Cart

/**
 * That the OPN family's instrument editor in the Cartridge look allocates nothing once its screen has settled, and
 * nothing while a sound plays and the display follows it. A class of its own so it can be run alone on the
 * interpreter, where no allocation is optimised away: the just-in-time compiler hides ones that Kotlin/Native, which
 * redraws every frame, will really make.
 */
class OpnCartAllocationTest {
    private class Sink : Surface {
        var rects = 0
        override fun fillRect(l: Float, t: Float, r: Float, b: Float, color: Int) { rects++ }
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
        val displays = listOf(Triple(1024, 768, PaneZoom.NORMAL), Triple(1280, 800, PaneZoom.SMALL)) // 341 x 256 and 640 x 400
        for (opna in listOf(false, true)) {
            val s = EditorSession(if (opna) OpnaSystem.demo() else OpnSystem.demo())
            val song = s.song
            fun first(test: (OpnInstrument) -> Boolean) = song.opn.instruments.indexOfFirst { it != null && test(it) } + 1
            val slots = listOf(first { it is OpnFmSound }, first { it is OpnSsgSound && it.envelope.shape != org.thortracker.system.nes.S5bShape.OFF },
                first { it is OpnSsgSound && it.volume.values.size > 4 }, first { it is OpnRhythmSound }, first { it is OpnAdpcmSound }, 64).filter { it > 0 }
            for ((w, h, zoom) in displays) for (slot in slots) for (listening in listOf(false, true)) {
                val probe = ViewState(kind = ViewKind.INSTRUMENT, instrument = slot)
                for (page in listOf<OpnInstrumentView.Page?>(null) + OpnInstrumentView.pages(song, probe)) {
                    val state = ViewState(kind = ViewKind.INSTRUMENT, zoom = zoom, instrument = slot)
                    var now = 0L
                    val surface = Sink()
                    val pane = PaneView(s, state, 2f, surface, { now }, {}).also { it.palette = Palette.CARTRIDGE; it.controllerFocused = true }
                    val painter = OpnInstrumentView.cartPainter(pane) as OpnCartSoundPainter
                    val sound = song.opn.instrument(slot)
                    if (sound != null) state.listenChannel = OpnEdits.firstChannel(song.opn.chip, sound.part).coerceAtLeast(0)
                    if (page == null) state.instField = 3 else {
                        state.soundPanel("opn").advanced = true
                        state.envelope = OpnInstrumentView.pages(song, state).indexOf(page)
                        val rows = OpnInstrumentView.rows(song, state)
                        state.instField = rows.indexOf(OpnInstrumentView.Row.STEPS).takeIf { it >= 0 } ?: minOf(6, rows.size - 1)
                    }
                    if (listening) pane.controller.press(Action.AUDITION)
                    fun begin() {
                        pane.motion.beginFrame()
                        pane.px.begin(w, h, zoom, full = true, nowMs = now)
                        pane.controller.normalise()
                    }
                    begin()
                    painter.draw(pane.px, pane.px.h - Cart.FOOTER)
                    // Settled, or a sound some way into playing (the display following it).
                    now = if (listening) 150 else 60_000
                    begin()
                    val controller = pane.controller
                    val px = pane.px
                    val bottom = px.h - Cart.FOOTER
                    repeat(40) { OpnInstrumentView.normalise(controller); painter.draw(px, bottom) }
                    surface.rects = 0
                    // The least of three rounds: the JVM now and then charges a one-off few kilobytes of its own to the thread.
                    var perFrame = Long.MAX_VALUE
                    repeat(3) {
                        val before = bean.getThreadAllocatedBytes(thread)
                        repeat(100) { OpnInstrumentView.normalise(controller); painter.draw(px, bottom) }
                        perFrame = minOf(perFrame, (bean.getThreadAllocatedBytes(thread) - before) / 100)
                    }
                    if (listening) pane.controller.release(Action.AUDITION)
                    val where = "${if (opna) "YM2608" else "YM2203"} ${px.w}x${px.h} slot $slot ${page ?: "Sound"}${if (listening) " listening" else ""}"
                    println("opn-cart-alloc $where: $perFrame bytes a frame, ${surface.rects / 100} rectangles")
                    assertTrue("$where allocates $perFrame bytes a frame", perFrame <= AllocationBudget.bytes)
                }
            }
        }
    }
}
