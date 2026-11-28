package org.thortracker.ui.cart

import org.thortracker.AllocationBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewState
import org.thortracker.system.gb.GbSystem
import org.thortracker.ui.Align
import org.thortracker.ui.Face
import org.thortracker.ui.PaneView
import org.thortracker.ui.RasterSurface
import org.thortracker.ui.Surface

/**
 * The settings list of the Cartridge look: where its rows and controls land, how a touch maps back to a value, how
 * it scrolls, what each state draws, and that a still list costs nothing.
 */
class CartRowsTest {
    /** Every rectangle that reaches the platform, in canvas pixels. */
    private class Rects : Surface {
        class R(val x: Int, val y: Int, val w: Int, val h: Int, val colour: Int)
        val all = ArrayList<R>()
        var other = 0
        var scale = 1
        override fun fillRect(l: Float, t: Float, r: Float, b: Float, color: Int) {
            all += R((l / scale).toInt(), (t / scale).toInt(), ((r - l) / scale).toInt(), ((b - t) / scale).toInt(), color)
        }
        override fun fillRound(l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) { other++ }
        override fun strokeRect(l: Float, t: Float, r: Float, b: Float, color: Int, width: Float, radius: Float) { other++ }
        override fun line(x0: Float, y0: Float, x1: Float, y1: Float, color: Int, width: Float) { other++ }
        override fun fillCircle(cx: Float, cy: Float, radius: Float, color: Int) { other++ }
        override fun strokeCircle(cx: Float, cy: Float, radius: Float, color: Int, width: Float) { other++ }
        override fun polyline(xs: FloatArray, ys: FloatArray, count: Int, color: Int, width: Float) { other++ }
        override fun text(s: String, x: Float, top: Float, h: Float, color: Int, face: Face, bold: Boolean, size: Float, align: Align) { other++ }
        override fun textWidth(s: String, face: Face, bold: Boolean, size: Float) = s.length * size / 2

        /** Whether anything of [colour] was drawn in rows [y] until [y] + [h]. */
        fun inRows(colour: Int, y: Int, h: Int) = all.any { it.colour == colour && it.y < y + h && it.y + it.h > y }
    }

    private companion object {
        const val BASE = 0x400
        const val X = 20
        const val Y = 30
        val WORDS = arrayOf("TIA 1", "TIA 2")
        val FOUR = arrayOf("12%", "25%", "50%", "75%")
        val LONG = arrayOf("ABSOLUTE", "RELATIVE", "SOMETHING")
    }

    private inner class Rig(full: Boolean = false, val surface: Surface = Rects()) {
        var now = 0L
        var frames = 0
        val pane = PaneView(EditorSession(GbSystem.demo()), ViewState(), 2f, surface, { now }, { frames++ })
        val p: Px = pane.px
        val rows = CartRows(pane)
        val hits = HitMap()
        val isFull = full
        val rects get() = surface as Rects
        var volume = 9
        var channel = 0
        var name = "Square lead"
        var caret = 3
        var subject = 1
        var extra = 0
        var listened = "TIA 1"

        /** A list like a chip's Advanced face: ids 0..8, then [extra] plain rows. */
        fun build() {
            rows.begin(subject)
            rows.text(0, "NAME", name, caret)
            rows.chips(1, "LISTEN ON", listened, WORDS, channel)
            rows.slider(2, "WAVEFORM", "C DIV 6", 0, 15, 12, letters = 8)
            rows.chips(3, "DUTY", "50%", FOUR, 2)
            rows.slider(4, "VOLUME", VALUES[volume], 0, 15, volume)
            rows.plain(5, "PRESET", "SQUARE DIV 6")
            rows.slider(6, "DETUNE", "-3", -8, 8, -3)
            rows.chips(7, "MODE", "ABSOLUTE", WORDS, 0, enabled = false)
            rows.slider(8, "ONE", "ONLY", 4, 4, 4)
            for (i in 0 until extra) rows.plain(9 + i, "EXTRA", NUMBER[i], flashes = i != 0)
        }

        fun draw(focus: Int, w: Int = 130, h: Int = 200, held: Boolean = false, line: Int = 13) {
            (surface as? Rects)?.all?.clear()
            hits.clear()
            pane.motion.beginFrame()
            p.begin(1024, 768, PaneZoom.NORMAL, full = isFull, nowMs = now, blinking = false)
            (surface as? Rects)?.scale = p.k
            build()
            rows.draw(p, hits, BASE, X, Y, w, h, focus, held, Cart.lane(1), line)
            p.end()
        }

        fun top(id: Int) = hits.top(BASE + id)
        fun height(id: Int) = hits.height(BASE + id)
    }

    private val VALUES = Array(16) { it.toString() }
    private val NUMBER = Array(32) { "N$it" }

    @Test fun rowsStandTopToBottomInTheirBoxAndTheFocusedOneMakesRoomForItsControl() {
        val r = Rig()
        r.draw(focus = 4)
        var y = Y
        for (id in 0..8) {
            assertEquals("row $id top", y, r.top(id))
            assertEquals(X, r.hits.left(BASE + id)); assertEquals(130, r.hits.width(BASE + id))
            assertEquals(if (id == 4) 13 + CartRows.PART else 13, r.height(id))
            y += r.height(id)
        }
        assertFalse(r.rows.inline); assertFalse(r.rows.scrolling)
        // Only the focused row shows a control; one that does not apply, or has a single value, never does.
        for (id in 0..8) assertEquals(id == 4, r.rows.hasControl(id))
        r.draw(focus = 7); assertFalse(r.rows.hasControl(7)); assertEquals(13, r.height(7))
        r.draw(focus = 8); assertFalse(r.rows.hasControl(8))
        r.draw(focus = 5); for (id in 0..8) assertEquals(13, r.height(id))
        r.draw(focus = 99); for (id in 0..8) assertTrue(r.rows.shown(id))
        assertEquals(0, r.rects.other)
    }

    @Test fun aTouchOnAControlGivesItsValueAndATouchOnTheLabelOnlyFocuses() {
        val r = Rig()
        r.draw(focus = 4) // slider 0..15 under the heading
        val heading = r.top(4) + 5
        val control = r.top(4) + 13 + 6
        assertFalse("the heading line is not the control", r.rows.controlAt(4, X + 60, heading))
        assertTrue(r.rows.controlAt(4, X + 60, control))
        assertFalse("another row's control", r.rows.controlAt(2, X + 60, control))
        assertEquals(0, r.rows.valueAt(4, X)); assertEquals(0, r.rows.valueAt(4, X - 50))
        assertEquals(15, r.rows.valueAt(4, X + 130)); assertEquals(15, r.rows.valueAt(4, X + 900))
        var before = 0
        for (x in X..X + 130) { val v = r.rows.valueAt(4, x); assertTrue(v >= before); assertTrue(v - before <= 1); before = v }
        assertEquals(CartRows.NONE, r.rows.valueAt(2, X + 60))
        // A two-sided slider: its ends are its limits.
        r.draw(focus = 6)
        assertEquals(-8, r.rows.valueAt(6, X)); assertEquals(8, r.rows.valueAt(6, X + 200))
        // Chips: each chip gives its choice; a drag past the ends stays on the end chips.
        r.draw(focus = 3)
        val chipY = r.top(3) + 13 + 6
        val seen = HashSet<Int>()
        for (x in X..X + 130) if (r.rows.controlAt(3, x, chipY)) seen += r.rows.valueAt(3, x)
        assertEquals(setOf(0, 1, 2, 3), seen)
        assertEquals(0, r.rows.valueAt(3, X - 40)); assertEquals(3, r.rows.valueAt(3, X + 400))
        assertFalse(r.rows.controlAt(3, X + 40, r.top(3) + 5))
    }

    @Test fun aWideListShowsEveryControlBesideItsLabelAndItsSlidersLineUp() {
        val r = Rig()
        r.draw(focus = 4, w = 204, line = 16)
        assertTrue(r.rows.inline)
        for (id in 0..8) assertEquals("row $id", 16, r.height(id))
        for (id in listOf(1, 2, 3, 4, 6)) assertTrue("row $id has its control", r.rows.hasControl(id))
        for (id in listOf(0, 5, 7, 8)) assertFalse(r.rows.hasControl(id))
        // Sliders share their left end and their width (the widest value any of them words: 8 letters here).
        fun leftEnd(id: Int): Int { var x = X; while (r.rows.valueAt(id, x) == r.rows.valueAt(id, X)) x++; return x }
        fun rightEnd(id: Int): Int { var x = X + 204; while (r.rows.valueAt(id, x) == r.rows.valueAt(id, X + 204)) x--; return x }
        val spans = listOf(2, 4, 6).map { rightEnd(it) - leftEnd(it) }
        assertTrue("slider spans $spans", spans.max() - spans.min() <= 6)
        assertTrue(r.rows.controlAt(4, X + 120, r.top(4) + 8))
        assertFalse("the label", r.rows.controlAt(4, X + 30, r.top(4) + 8))
        // Words too long for chips beside the label: the row only says its value.
        r.rows.begin(1)
        r.rows.chips(0, "MODE", "ABSOLUTE", LONG, 0)
        r.hits.clear()
        r.rows.draw(r.p, r.hits, BASE, X, Y, 204, 100, 0, false, Cart.lane(0), 16)
        assertFalse(r.rows.hasControl(0))
        // A wide list with rows too low for a chip falls back to the narrow form.
        r.draw(focus = 4, w = 204, line = 12)
        assertFalse(r.rows.inline)
    }

    @Test fun aListLongerThanItsRoomScrollsByWholeRowsKeepingTheCursorInView() {
        val r = Rig()
        r.extra = 12 // 21 rows of 13 in 120 rows of room
        r.draw(focus = 0, h = 120)
        assertTrue(r.rows.scrolling)
        assertEquals(0, r.rows.first)
        for (focus in listOf(0, 3, 9, 20, 14, 4, 1, 0, 20)) {
            r.draw(focus = focus, h = 120)
            assertTrue("row $focus in view", r.rows.shown(focus))
            assertTrue(r.top(focus) >= Y)
            assertTrue("row $focus whole", r.top(focus) + r.height(focus) <= Y + 120)
            for (id in 0..20) if (r.rows.shown(id)) assertTrue(r.top(id) >= Y && r.top(id) + r.height(id) <= Y + 120)
            // No row is drawn in part, and no room is left empty while rows wait above.
            assertEquals(r.rows.end - r.rows.first, (0..20).count { r.rows.shown(it) })
        }
        r.draw(focus = 20, h = 120)
        assertEquals(21, r.rows.end)
        assertTrue("as many rows as fit", (r.rows.end - r.rows.first + 1) * 13 > 120)
        // Walking up one row from the end does not scroll: the cursor crosses the view first.
        val first = r.rows.first
        r.draw(focus = 19, h = 120); assertEquals(first, r.rows.first)
        r.draw(focus = first, h = 120); assertEquals(first, r.rows.first)
        r.draw(focus = first - 1, h = 120); assertEquals(first - 1, r.rows.first)
        // The focused row's control is counted: it is never cut off at the bottom.
        r.draw(focus = 4, h = 5 * 13 + CartRows.PART)
        assertTrue(r.rows.hasControl(4))
        assertTrue(r.top(4) + r.height(4) <= Y + 5 * 13 + CartRows.PART)
        // The bar at the right edge shows where the list stands.
        assertTrue(r.rects.all.any { it.x == X + 130 - 3 && it.w == 2 && it.colour == Cart.FOG })
    }

    @Test fun everyStateIsDrawnInItsOwnColours() {
        val r = Rig()
        r.draw(focus = 4)
        fun rowHas(id: Int, colour: Int) = r.rects.inRows(colour, r.top(id), 13)
        assertTrue("focused: gold pointer and label", rowHas(4, Cart.GOLD))
        assertTrue("focused: bone value", rowHas(4, Cart.BONE))
        assertTrue("focused: its band", r.rects.all.any { it.colour == Cart.DUSK && it.y == r.top(4) && it.h == r.height(4) })
        assertTrue("at rest: bone label, fog value", rowHas(5, Cart.BONE) && rowHas(5, Cart.FOG))
        assertFalse(rowHas(5, Cart.GOLD))
        assertFalse("a row that does not apply has no bone", rowHas(7, Cart.BONE))
        assertTrue(rowHas(7, Cart.FOG))
        r.draw(focus = 4, held = true)
        assertTrue("held: white", rowHas(4, Cart.WHITE)); assertFalse(rowHas(4, Cart.GOLD))
        // The text row: its placeholder when empty and not focused; the caret's letter marked when focused.
        r.name = ""
        r.draw(focus = 4); assertTrue(rowHas(0, Cart.FOG))
        r.name = "Square lead"; r.caret = 5
        r.draw(focus = 0)
        val caretX = X + 10 + CartFont.width("NAME") + 6 + 5 * CartFont.ADVANCE
        assertTrue(r.rects.all.any { it.colour == Cart.SLATE && it.x == caretX - 1 && it.w == 7 })
        // A long text scrolls so the caret stays inside the row.
        r.name = "A name much longer than the row"; r.caret = 28
        r.draw(focus = 0)
        val marks = r.rects.all.filter { it.colour == Cart.SLATE && it.w == 7 && it.h == 11 }
        assertEquals(1, marks.size)
        assertTrue(marks[0].x + 7 <= X + 130)
    }

    @Test fun aChangedValueFlashesInFullOnlyAndNotWhenTheSubjectChanges() {
        val basic = Rig(full = false)
        basic.draw(focus = 5); basic.frames = 0
        basic.volume = 12; basic.draw(focus = 5)
        assertEquals("Basic never asks for a frame", 0, basic.frames)
        assertFalse(basic.rects.inRows(Cart.WHITE, basic.top(4), 13))

        val full = Rig(full = true)
        full.extra = 2
        full.now = 1000; full.draw(focus = 5); full.frames = 0
        full.draw(focus = 5)
        assertEquals("a still list is still", 0, full.frames)
        full.volume = 12; full.draw(focus = 5)
        assertTrue(full.frames > 0)
        assertTrue("the changed value is white", full.rects.inRows(Cart.WHITE, full.top(4), 13))
        assertFalse(full.rects.inRows(Cart.WHITE, full.top(2), 13))
        full.now += 400; full.frames = 0; full.draw(focus = 5)
        assertEquals(0, full.frames)
        assertFalse(full.rects.inRows(Cart.WHITE, full.top(4), 13))
        // Another sound: every value differs and none flashes. A readout that follows the cursor never does.
        full.subject = 2; full.volume = 3; full.draw(focus = 5)
        assertFalse(full.rects.inRows(Cart.WHITE, full.top(4), 13))
        NUMBER[0] = "MOVED"; full.frames = 0; full.draw(focus = 5); NUMBER[0] = "N0"
        assertFalse(full.rects.inRows(Cart.WHITE, full.top(9), 13))
        // Typing a name is not a flash either.
        full.name = "Square leaf"; full.draw(focus = 5)
        assertFalse(full.rects.inRows(Cart.WHITE, full.top(0), 13))
    }

    @Test fun aStillListAllocatesNothing() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        for ((w, line, h) in listOf(Triple(130, 12, 200), Triple(204, 16, 200), Triple(130, 13, 80))) {
            val r = Rig(full = true, surface = Sink())
            r.extra = 6
            r.now = 60_000
            r.draw(focus = 4, w = w, h = h, line = line)
            // The list alone, named and drawn again inside that frame: what a painter's frame costs.
            fun frame() { r.hits.clear(); r.build(); r.rows.draw(r.p, r.hits, BASE, X, Y, w, h, 4, false, Cart.lane(1), line) }
            repeat(300) { frame() }
            // The least of three rounds: the JVM now and then charges a one-off few kilobytes of its own to the thread.
            var perFrame = Long.MAX_VALUE
            repeat(3) {
                val before = bean.getThreadAllocatedBytes(thread)
                repeat(200) { frame() }
                perFrame = minOf(perFrame, (bean.getThreadAllocatedBytes(thread) - before) / 200)
            }
            println("cart-rows-alloc ${w}x$h: $perFrame bytes a frame")
            assertTrue("${w}x$h allocates $perFrame bytes a frame", perFrame <= AllocationBudget.bytes)
        }
    }

    /** A surface that takes everything and keeps nothing, so that only the drawing code's own allocations are counted. */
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

    /** A surface that takes the canvas as one image, as Android does, and paints it into a [RasterSurface]. */
    private class BlitSurface(val inner: RasterSurface) : Surface by inner {
        override val blitsPixels: Boolean get() = true
        override fun blitPixels(argb: IntArray, width: Int, height: Int, left: Float, top: Float, scale: Int) {
            for (y in 0 until height) for (x in 0 until width) {
                val colour = argb[y * width + x]
                if (colour ushr 24 != 0) inner.fillRect(left + x * scale, top + y * scale, left + (x + 1) * scale, top + (y + 1) * scale, colour)
            }
        }
    }

    @Test fun theImagePathDrawsTheSamePixelsAsTheRectanglePath() {
        for ((w, line) in listOf(130 to 13, 204 to 16)) {
            val direct = RasterSurface(1024, 768)
            val blit = BlitSurface(RasterSurface(1024, 768))
            for (surface in listOf<Surface>(direct, blit)) {
                val r = Rig(full = true, surface = surface)
                r.extra = 8
                r.draw(focus = 4, w = w, h = 150, line = line)
            }
            for (y in 0 until 768) for (x in 0 until 1024) {
                if (direct.image.getRGB(x, y) != blit.inner.image.getRGB(x, y)) throw AssertionError("width $w differs at $x,$y")
            }
            var drawn = 0
            for (y in 0 until 768 step 3) for (x in 0 until 1024 step 3) if (direct.image.getRGB(x, y) != 0) drawn++
            assertTrue("the list was drawn", drawn > 500)
        }
    }
}
