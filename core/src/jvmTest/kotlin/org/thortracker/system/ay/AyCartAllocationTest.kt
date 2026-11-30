package org.thortracker.system.ay

import org.thortracker.AllocationBudget
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.system.ay.AyInstrumentView.Page
import org.thortracker.system.ay.AyInstrumentView.Row
import org.thortracker.system.nes.NesEnvelope
import org.thortracker.ui.Align
import org.thortracker.ui.Face
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.Surface
import org.thortracker.ui.cart.Cart

/**
 * That the AY-3-8910 / YM2149 instrument editor in the Cartridge look allocates nothing once its screen has
 * settled. It is a class of its own so it can be run alone on the interpreter, where no allocation is optimised
 * away: the just-in-time compiler hides ones that Kotlin/Native, which redraws every frame, will really make.
 */
class AyCartAllocationTest {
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

    private fun slot(name: String) = AyPresets.ALL.indexOfFirst { it.name == name } + 1

    private fun env(vararg values: Int, loop: Int = -1, release: Int = -1) = NesEnvelope(values.toList(), loop, release)

    /** A sound with every envelope in use, the hardware envelope and a sweep, in slot 20. */
    private fun session(variant: AyVariant) = EditorSession(variant.system.demo()).also {
        it.setAyInstrument(20, AyInstrument(
            name = "Fixture", volume = env(15, 13, 11, 9, 8, 9, 10, 9, 8, 6, 4, 2, 0, loop = 4, release = 9),
            arpeggio = env(0, 0, 4, 4, 7, 7, 12, 12, -5, -5, loop = 2), pitch = env(0, 6, 12, 24, 40, 24, 12, 0, -12, -40),
            mixer = env(3, 3, 1, 1, 2, 0, loop = 2), noise = env(1, 4, 9, 16, 25, 31, 12, loop = 3),
            envelope = AyEnvelopeSettings(shape = 14, auto = true, octave = -1, sync = true), sweep = AySweep(24, -3, 40),
        ), "Fixture")
    }

    @Test
    fun aSettledFrameAllocatesNothing() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        val pages = listOf<Page?>(null) + AyInstrumentView.PAGES
        val displays = listOf(Triple(1024, 768, PaneZoom.NORMAL), Triple(1280, 800, PaneZoom.SMALL)) // 341 x 256 and 640 x 400
        for (variant in listOf(AyVariant.ZX128, AyVariant.ATARI_ST)) {
            val s = session(variant)
            for ((w, h, zoom) in displays) for (sound in listOf(20, slot("Sync buzzer"), slot("Snare"), 40)) for (page in pages) {
                // The smaller machine is drawn on the smaller canvas and the other on the larger: both sizes, both resolutions.
                if ((variant == AyVariant.ZX128) != (w == 1024)) continue
                val state = ViewState(kind = ViewKind.INSTRUMENT, zoom = zoom, instrument = sound)
                var now = 0L
                val surface = Sink()
                val pane = PaneView(s, state, 2f, surface, { now }, {}).also { it.palette = Palette.CARTRIDGE; it.controllerFocused = true }
                val painter = AyInstrumentView.cartPainter(pane) as AyCartSoundPainter
                // On the Sound face also the strip (on the empty slot) and the channel pads (on the snare), where the D-pad can go.
                if (page == null) state.instField = if (sound == 40) AySoundFace.STRIP else if (sound == slot("Snare")) AySoundFace.LISTEN else 3 else {
                    state.soundPanel("ay").advanced = true
                    state.envelope = page.ordinal
                    state.instField = AyInstrumentView.rows(state).indexOf(if (page.envelope != null) Row.STEPS else Row.LISTEN)
                }
                fun begin() {
                    pane.motion.beginFrame()
                    pane.px.begin(w, h, zoom, full = true, nowMs = now)
                    pane.controller.normalise()
                }
                begin()
                painter.draw(pane.px, pane.px.h - Cart.FOOTER)
                now = 60_000
                begin()
                val controller = pane.controller
                val px = pane.px
                val bottom = px.h - Cart.FOOTER
                repeat(40) { AyInstrumentView.normalise(controller); painter.draw(px, bottom) }
                surface.rects = 0
                // The least of three rounds: the JVM now and then charges a one-off few kilobytes of its own to the thread.
                var perFrame = Long.MAX_VALUE
                repeat(3) {
                    val before = bean.getThreadAllocatedBytes(thread)
                    repeat(100) { AyInstrumentView.normalise(controller); painter.draw(px, bottom) }
                    perFrame = minOf(perFrame, (bean.getThreadAllocatedBytes(thread) - before) / 100)
                }
                val where = "$variant ${pane.px.w}x${pane.px.h} slot $sound ${page ?: "Sound"}"
                println("ay-cart-alloc $where: $perFrame bytes a frame, ${surface.rects / 300} rectangles")
                // A frame is the view's own normalise and the painter's draw. Neither may allocate once the screen has settled.
                assertTrue("$where allocates $perFrame bytes a frame", perFrame <= AllocationBudget.bytes)
            }
        }
    }
}
