package org.thortracker.system.ws

import org.thortracker.AllocationBudget
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.system.panel.SoundFaceBinding
import org.thortracker.system.ws.WsInstrumentView.Page
import org.thortracker.system.ws.WsInstrumentView.Row
import org.thortracker.ui.Align
import org.thortracker.ui.Face
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.Surface
import org.thortracker.ui.cart.Cart

/**
 * The WonderSwan instrument editor in the Cartridge look redraws every display refresh on the Deck and the Brick, so
 * a frame that changes nothing must allocate nothing: neither the painter, nor the view's own work before each frame.
 * These tests are a class of their own so they can be run on the interpreter (`-Xint`), where no allocation is
 * optimised away, without also running the pixel comparisons of [WsCartSoundTest] there.
 */
class WsCartSoundAllocationTest {
    private fun session(color: Boolean): EditorSession = EditorSession(if (color) WscSystem.demo() else WsSystem.demo())

    /** A surface that takes everything and keeps nothing. */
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

    private class Rig(val session: EditorSession, val width: Int, val height: Int, zoom: PaneZoom, slot: Int) {
        val state = ViewState(kind = ViewKind.INSTRUMENT, zoom = zoom, instrument = slot)
        val surface = Sink()
        var now = 0L
        val pane = PaneView(session, state, 2f, surface, { now }, {}).also { it.palette = Palette.CARTRIDGE; it.controllerFocused = true }
        val painter = WsInstrumentView.cartPainter(pane) as WsCartSoundPainter
        val px get() = pane.px
        val bottom get() = px.h - Cart.FOOTER

        fun draw() {
            pane.motion.beginFrame()
            px.begin(width, height, state.zoom, full = true, nowMs = now)
            pane.controller.normalise()
            painter.draw(px, bottom)
        }

        fun advanced(page: Page?, row: Row): Rig {
            state.soundPanel("ws").advanced = true
            draw()
            if (page != null) state.envelope = WsInstrumentView.pages(session.song, state).indexOf(page).coerceAtLeast(0)
            state.instField = WsInstrumentView.rows(session.song, state).indexOf(row).coerceAtLeast(0)
            draw()
            return this
        }
    }

    private val displays = listOf(
        Triple(1024, 768, PaneZoom.NORMAL),  // Brick, 341 x 256
        Triple(1240, 1080, PaneZoom.NORMAL), // Thor bottom, 413 x 360: the sequences in small
        Triple(1280, 800, PaneZoom.SMALL),   // Deck one step out, 640 x 400: every control beside its label
    )

    private fun env(vararg values: Int, loop: Int = -1, release: Int = -1) = WsEnvelope(values.toList(), loop, release)

    /** A tone with every envelope in use, in slot 9. */
    private fun custom(session: EditorSession) {
        session.setWsInstrument(9, WsInstrument(
            name = "Fixture", wave = 3, tap = 5, sweep = 6, sweepTime = 3,
            volume = env(15, 13, 11, 9, 8, 9, 10, 9, 8, 6, 4, 2, 0, loop = 4, release = 9),
            arpeggio = env(0, 0, 4, 4, 7, 7, 12, 12, -5, -5, loop = 2), pitch = env(0, 6, 12, 24, 40, 24, 12, 0, -12, -40),
            waves = env(3, 4, 5, 6), taps = env(5, 7, 2),
        ), "Fixture")
    }

    /** A tone, a recording (CPU-fed, or by Sound DMA on the Color), noise, an empty slot, and the fixture. */
    private fun slots(color: Boolean) = if (color) listOf(1, 3, 6, 8, 9, 10, 40) else listOf(1, 3, 5, 7, 9, 40)

    /**
     * Bytes [work] allocates each time it runs. It is measured over several rounds and the least is taken: what a
     * frame allocates it allocates every time, while the just-in-time compiler now and then allocates a few kilobytes
     * on this thread once, in whichever round it happens to finish a method (seen as 79 or 134 bytes "a frame" in one
     * run and none in the next; the interpreter never shows it).
     */
    private fun allocated(times: Int, work: () -> Unit): Long {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return 0
        val thread = Thread.currentThread().id
        repeat(40) { work() }
        var least = Long.MAX_VALUE
        repeat(4) {
            val before = bean.getThreadAllocatedBytes(thread)
            repeat(times) { work() }
            least = minOf(least, (bean.getThreadAllocatedBytes(thread) - before) / times)
        }
        return least
    }

    @Test
    fun aSettledFrameAllocatesNothingToSpeakOf() {
        for (color in listOf(false, true)) {
            val s = session(color)
            custom(s)
            for ((w, h, zoom) in displays) for (slot in slots(color)) {
                val pages = listOf<Page?>(null) + WsInstrumentView.pages(s.song, ViewState(kind = ViewKind.INSTRUMENT, instrument = slot))
                for (page in pages) {
                    val r = Rig(s, w, h, zoom, slot)
                    // The first slot's Sound face with the cursor on the strip, whose caps then name Left and Right.
                    if (page == null) { r.state.instField = if (slot == slots(color).first()) SoundFaceBinding.STRIP else 3; r.draw() }
                    else r.advanced(page, if (page.envelope == null) Row.SAMPLES else Row.STEPS)
                    r.now = 60_000
                    r.draw()
                    val draw = { r.painter.draw(r.px, r.bottom) }
                    val perFrame = allocated(60, draw)
                    val where = "${if (color) "Color" else "mono"} ${r.px.w}x${r.px.h} slot $slot ${page ?: "Sound"}"
                    println("ws-cart-alloc $where: $perFrame bytes a frame")
                    assertTrue("$where allocates $perFrame bytes a frame", perFrame <= AllocationBudget.bytes)
                }
            }
        }
    }

    @Test
    fun aFrameWhileTheSoundIsHeardAllocatesNothingEither() {
        // While Listen is held the display follows the sound and is redrawn every refresh: the read position, a wave
        // sequence's wave of the tick, the noise page, the place in a recording, the step being played.
        for (color in listOf(false, true)) {
            val s = session(color)
            custom(s)
            for (slot in slots(color).filter { it != 40 }) for (advanced in listOf(false, true)) {
                val r = Rig(s, 1024, 768, PaneZoom.NORMAL, slot)
                if (advanced) r.advanced(null, Row.KIND) else r.draw()
                r.now = 60_000
                r.draw()
                r.pane.controller.press(Action.AUDITION)
                r.draw()
                var perFrame = 0L
                for (ms in listOf(40L, 130L, 400L, 5_000L)) {
                    r.now = 60_000 + ms
                    r.pane.motion.beginFrame()
                    r.px.begin(1024, 768, r.state.zoom, full = true, nowMs = r.now)
                    val draw = { r.painter.draw(r.px, r.bottom) }
                    perFrame = maxOf(perFrame, allocated(40, draw))
                }
                r.pane.controller.release(Action.AUDITION)
                assertTrue("${if (color) "Color" else "mono"} slot $slot advanced $advanced: a frame while it is heard allocates $perFrame bytes", perFrame <= AllocationBudget.bytes)
            }
        }
    }

    @Test
    fun aSoundThatCannotPlayWhereListenIsAskedAllocatesNothingEither() {
        // Advanced leaves Listen where it was asked, on a lane the sound does not fit: the screen still reads that once.
        val s = session(true)
        val r = Rig(s, 1024, 768, PaneZoom.NORMAL, 6)
        r.advanced(Page.VOLUME, Row.LISTEN)
        r.state.listenChannel = 0
        r.now = 60_000
        r.draw()
        assertFalse(WsValidator.fits(s.song.ws, s.song.wsInstrument(6)!!, r.state.listenChannel))
        val draw = { r.painter.draw(r.px, r.bottom) }
        val perFrame = allocated(60, draw)
        assertTrue("allocates $perFrame bytes a frame", perFrame <= AllocationBudget.bytes)
    }

    @Test
    fun theControllersOwnFrameWorkAllocatesNothingEither() {
        // The view's normalise() runs before every frame: its page and row lists and the empty slot's envelope are made once.
        for (color in listOf(false, true)) {
            val s = session(color)
            for (slot in slots(color)) for (advanced in listOf(false, true)) for (page in 0..3) {
                val r = Rig(s, 1024, 768, PaneZoom.NORMAL, slot)
                r.draw()
                if (advanced) { r.advanced(null, Row.KIND); r.state.envelope = page; r.draw() }
                val normalise = { WsInstrumentView.normalise(r.pane.controller) }
                val perCall = allocated(200, normalise)
                assertTrue("${if (color) "Color" else "mono"} slot $slot advanced $advanced page $page: normalise allocates $perCall bytes", perCall <= AllocationBudget.bytes)
            }
        }
    }
}
