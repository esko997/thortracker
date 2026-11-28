package org.thortracker.system.pokey

import org.thortracker.AllocationBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.system.nes.NesEnvelope
import org.thortracker.system.pokey.PokeyInstrumentView.Page
import org.thortracker.system.pokey.PokeyInstrumentView.Row
import org.thortracker.ui.Align
import org.thortracker.ui.Face
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.Surface
import org.thortracker.ui.cart.Cart

/**
 * What a frame of the POKEY editor costs once nothing changes: nothing to speak of. The handhelds redraw at every
 * vsync on Kotlin/Native, where there is no optimiser to remove an allocation, so this class is also run on the
 * interpreter (it is kept apart from [PokeyCartSoundTest] so that run stays short).
 */
class PokeyCartSoundAllocationTest {
    private val session = EditorSession(PokeySystem.demo())

    private class Counting : Surface {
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

    private inner class Rig(val width: Int, val height: Int, zoom: PaneZoom, slot: Int, listen: Int) {
        val state = ViewState(kind = ViewKind.INSTRUMENT, zoom = zoom, instrument = slot, listenChannel = listen)
        val surface = Counting()
        var now = 0L
        val pane = PaneView(session, state, 2f, surface, { now }, {}).also { it.palette = Palette.CARTRIDGE; it.controllerFocused = true }
        val painter = PokeyInstrumentView.cartPainter(pane) as PokeyCartSoundPainter

        fun draw() {
            pane.motion.beginFrame()
            pane.px.begin(width, height, state.zoom, full = true, nowMs = now)
            pane.controller.normalise()
            painter.draw(pane.px, pane.px.h - Cart.FOOTER)
        }

        fun show(page: Page?) {
            if (page == null) { state.instField = 3; return }
            PokeySoundFace.panel(state).advanced = true
            state.envelope = PokeyInstrumentView.pages(session.song, state).indexOf(page).coerceAtLeast(0)
            val row = if (page.envelope != null) Row.STEPS else if (page == Page.SAMPLE) Row.SAMPLES else Row.CLOCK
            state.instField = PokeyInstrumentView.rows(session.song, state).indexOf(row)
        }
    }

    private fun env(vararg values: Int, loop: Int = -1, release: Int = -1) = NesEnvelope(values.toList(), loop, release)

    private val custom = 20
    private val lead = 1
    private val bass16 = 6
    private val saw16 = 9
    private val digiKick = 16
    private val empty = 40

    private fun pagesOf(slot: Int): List<Page?> =
        listOf<Page?>(null) + if (session.song.pokeyInstrument(slot)?.kind == PokeyKind.SAMPLE) PokeyInstrumentView.SAMPLE_PAGES else PokeyInstrumentView.TONE_PAGES

    @Test
    fun aSettledFrameAllocatesNothingToSpeakOf() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        // A 16-bit high-pass sound with every envelope in use: the most a frame has to say.
        session.setPokeyInstrument(custom, PokeyInstrument(
            name = "Fixture", kind = PokeyKind.JOINED_FILTERED, volume = env(15, 13, 11, 9, 8, 9, 10, 9, 8, 6, 4, 2, 0, loop = 4, release = 9),
            arpeggio = env(0, 0, 4, 4, 7, 7, 12, 12, -5, -5, loop = 2), pitch = env(0, 6, 12, 24, 40, 24, 12, 0, -12, -40),
            distortion = env(5, 6, 5, 6, 2, 4), partnerVolume = 5, filterOffset = 9,
        ), "Fixture")
        // Brick, Thor bottom and the Deck one step out (the widest, where the distortion steps are lettered).
        for ((w, h, zoom) in listOf(Triple(1024, 768, PaneZoom.NORMAL), Triple(1240, 1080, PaneZoom.NORMAL), Triple(1280, 800, PaneZoom.SMALL))) {
            // Slot 6 is a 16-bit sound asked to play on POKEY 1, where it cannot: Listen moves, and that costs nothing either.
            for (slot in listOf(custom, lead, bass16, saw16, digiKick, empty)) for (page in pagesOf(slot)) {
                val r = Rig(w, h, zoom, slot, listen = if (slot == bass16) 0 else 1)
                r.show(page)
                r.draw()
                r.now = 60_000
                r.draw()
                repeat(40) { r.painter.draw(r.pane.px, r.pane.px.h - Cart.FOOTER) }
                r.surface.rects = 0
                // The least of three rounds: the JVM now and then charges a one-off few kilobytes of its own to the thread.
                var perFrame = Long.MAX_VALUE
                repeat(3) {
                    val before = bean.getThreadAllocatedBytes(thread)
                    repeat(60) { r.painter.draw(r.pane.px, r.pane.px.h - Cart.FOOTER) }
                    perFrame = minOf(perFrame, (bean.getThreadAllocatedBytes(thread) - before) / 60)
                }
                val where = "${r.pane.px.w}x${r.pane.px.h} slot $slot ${page ?: "Sound"}"
                println("pokey-cart-alloc $where: $perFrame bytes a frame, ${r.surface.rects / 180} rectangles")
                assertTrue("$where allocates $perFrame bytes a frame", perFrame <= AllocationBudget.bytes)
            }
        }
    }

    @Test
    fun theControllersOwnFrameWorkAllocatesNothingEither() {
        // The view's normalise() runs before every frame: its row lists and the empty slot's envelope are made once, not each time.
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        for (slot in listOf(lead, saw16, digiKick, empty)) for (page in pagesOf(slot).filterNotNull()) {
            val r = Rig(1024, 768, PaneZoom.NORMAL, slot, 0)
            PokeySoundFace.panel(r.state).advanced = true
            r.state.envelope = PokeyInstrumentView.pages(session.song, r.state).indexOf(page).coerceAtLeast(0)
            r.state.instField = PokeyInstrumentView.rows(session.song, r.state).indexOf(Row.KIND)
            repeat(100) { PokeyInstrumentView.normalise(r.pane.controller) }
            var perCall = Long.MAX_VALUE
            repeat(3) {
                val before = bean.getThreadAllocatedBytes(thread)
                repeat(200) { PokeyInstrumentView.normalise(r.pane.controller) }
                perCall = minOf(perCall, (bean.getThreadAllocatedBytes(thread) - before) / 200)
            }
            assertTrue("slot $slot $page: normalise allocates $perCall bytes", perCall <= AllocationBudget.bytes)
        }
        // The row lists are the ones the original built, in its order.
        val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = saw16)
        assertEquals(
            listOf(Row.SLOT, Row.NAME, Row.LISTEN, Row.KIND, Row.PAGE, Row.PRESET, Row.CLOCK, Row.FILTER, Row.DIFFERENCE, Row.PARTNER_DIST, Row.PARTNER_VOL, Row.MODE),
            PokeyInstrumentView.rows(session.song, state),
        )
        state.instrument = bass16
        assertEquals(listOf(Row.PRESET, Row.CLOCK, Row.PARTNER_DIST, Row.PARTNER_VOL, Row.MODE), PokeyInstrumentView.rows(session.song, state).drop(5))
        state.instrument = lead
        assertEquals(listOf(Row.PRESET, Row.CLOCK, Row.MODE), PokeyInstrumentView.rows(session.song, state).drop(5))
        state.envelope = 3
        assertEquals(listOf(Row.LENGTH, Row.LOOP, Row.ENV_RELEASE, Row.MODE, Row.STEPS), PokeyInstrumentView.rows(session.song, state).drop(5))
        state.envelope = 1
        assertEquals(listOf(Row.LENGTH, Row.LOOP, Row.ENV_RELEASE, Row.STEPS), PokeyInstrumentView.rows(session.song, state).drop(5))
        state.instrument = digiKick
        assertEquals(listOf(Row.SAMPLE, Row.ROOT, Row.RATE, Row.SAMPLE_LOOP, Row.SAMPLES, Row.SAMPLE_NAME, Row.ADD), PokeyInstrumentView.rows(session.song, state).drop(5))
        assertEquals(NesEnvelope(listOf(15)), PokeyEnvelopeKind.VOLUME.default)
        assertEquals(NesEnvelope(), PokeyEnvelopeKind.PITCH.default)
    }
}
