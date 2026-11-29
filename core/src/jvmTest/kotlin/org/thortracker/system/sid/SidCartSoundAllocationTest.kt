package org.thortracker.system.sid

import org.thortracker.AllocationBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.system.sid.SidInstrumentView.Page
import org.thortracker.ui.Align
import org.thortracker.ui.Face
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.Surface
import org.thortracker.ui.cart.Cart

/**
 * What a frame of the SID editor costs once nothing changes: nothing. The handhelds redraw at every vsync on
 * Kotlin/Native, where there is no optimiser to remove an allocation, so this class is also run on the interpreter
 * (it is kept apart from [SidCartSoundTest] so that run stays short).
 */
class SidCartSoundAllocationTest {
    private val session = EditorSession(SidSystem.demo())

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

    private inner class Rig(val width: Int, val height: Int, zoom: PaneZoom, slot: Int) {
        val state = ViewState(kind = ViewKind.INSTRUMENT, zoom = zoom, instrument = slot)
        val surface = Counting()
        var now = 0L
        val pane = PaneView(session, state, 2f, surface, { now }, {}).also { it.palette = Palette.CARTRIDGE; it.controllerFocused = true }
        val painter = SidInstrumentView.cartPainter(pane) as SidCartSoundPainter

        fun draw() {
            pane.motion.beginFrame()
            pane.px.begin(width, height, state.zoom, full = true, nowMs = now)
            pane.controller.normalise()
            painter.draw(pane.px, pane.px.h - Cart.FOOTER)
        }
    }

    @Test
    fun aSettledFrameAllocatesNothing() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        SidCartSoundShotsTest.musical(session, 10)
        SidCartSoundShotsTest.overridden(session, 11)
        SidCartSoundShotsTest.broken(session, 12)
        SidCartSoundShotsTest.long(session, 13)
        val faces = listOf<Page?>(null) + Page.entries
        for ((w, h, zoom) in listOf(Triple(1024, 768, PaneZoom.NORMAL), Triple(1280, 800, PaneZoom.SMALL))) for (slot in listOf(3, 13, 1, 11, 12)) for (page in faces)
            // On the Sound face with the cursor on a control, on the strip (whose caps then say Left and Right) and on the voice.
            for (field in if (page == null) listOf(3, SidSoundFace.STRIP_FIELD, SidSoundFace.VOICE_FIELD) else listOf(0)) {
            val r = Rig(w, h, zoom, slot)
            if (page == null) r.state.instField = field else {
                r.state.sidPanel.advanced = true
                r.state.envelope = page.ordinal
                r.state.instField = SidInstrumentView.rows(r.state).size - 1
            }
            r.draw()
            r.state.envStep = 1
            r.state.programField = 1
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
            val where = "${r.pane.px.w}x${r.pane.px.h} slot $slot ${page ?: "Sound field $field"}"
            println("sid-cart-alloc $where: $perFrame bytes a frame, ${r.surface.rects / 180} rectangles")
            assertTrue("$where allocates $perFrame bytes a frame", perFrame <= AllocationBudget.bytes)
        }
    }

    @Test
    fun theControllersOwnFrameWorkAllocatesNothingEither() {
        // The view's normalise() runs before every frame: it counts a program row's columns without building them.
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        for (slot in listOf(1, 3, 8)) for (page in Page.entries) {
            val r = Rig(1024, 768, PaneZoom.NORMAL, slot)
            r.state.sidPanel.advanced = true
            r.state.envelope = page.ordinal
            r.state.instField = SidInstrumentView.rows(r.state).size - 1
            r.state.envStep = 1
            r.state.programField = 9
            SidInstrumentView.normalise(r.pane.controller)
            if (page.table >= 0) assertEquals(maxOf(0, SidInstrumentView.fields(session.song, r.state).size - 1), r.state.programField)
            repeat(100) { SidInstrumentView.normalise(r.pane.controller) }
            var perCall = Long.MAX_VALUE
            repeat(3) {
                val before = bean.getThreadAllocatedBytes(thread)
                repeat(200) { SidInstrumentView.normalise(r.pane.controller) }
                perCall = minOf(perCall, (bean.getThreadAllocatedBytes(thread) - before) / 200)
            }
            assertTrue("slot $slot $page: normalise allocates $perCall bytes", perCall <= AllocationBudget.bytes)
        }
    }
}
