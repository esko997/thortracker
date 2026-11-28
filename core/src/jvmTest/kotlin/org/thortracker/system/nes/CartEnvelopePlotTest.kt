package org.thortracker.system.nes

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
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.Px

/**
 * The step-envelope plot of the Cartridge look: its scale for any range, its scrolling, that a touch maps back to
 * the step and value it is on, what each state draws, and that a still plot costs nothing.
 */
class CartEnvelopePlotTest {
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
        fun has(colour: Int, x: Int, y: Int) = all.any { it.colour == colour && x >= it.x && x < it.x + it.w && y >= it.y && y < it.y + it.h }
        fun any(colour: Int) = all.any { it.colour == colour }
    }

    private val names = object : CartEnvelopePlot.Names {
        var asked = 0
        override fun valueName(key: Int, value: Int): String { asked++; return if (value > 0 && key == 1) "+$value" else value.toString() }
    }

    private val colours = CartEnvelopePlot.Colours(
        back = 0xFF000001.toInt(), rule = 0xFF000002.toInt(), zero = 0xFF000003.toInt(), bar = 0xFF000004.toInt(), cap = 0xFF000005.toInt(),
        muted = 0xFF000006.toInt(), loop = 0xFF000007.toInt(), loopFill = 0xFF000008.toInt(), release = 0xFF000009.toInt(),
        text = 0xFF00000A.toInt(), quiet = 0xFF00000B.toInt(), cursor = 0xFF00000C.toInt(), held = 0xFF00000D.toInt(),
        idle = 0xFF00000E.toInt(), flash = 0xFF00000F.toInt(),
    )

    private inner class Rig(full: Boolean = false, val surface: Surface = Rects()) {
        var now = 0L
        var frames = 0
        val pane = PaneView(EditorSession(GbSystem.demo()), ViewState(), 2f, surface, { now }, { frames++ })
        val p: Px = pane.px
        val plot = CartEnvelopePlot(pane)
        val isFull = full
        val rects get() = surface as Rects

        fun draw(
            values: List<Int>, first: Int = 0, last: Int = 15, step: Int = 0, loop: Int = -1, release: Int = -1, max: Int = 64,
            muted: Boolean = false, focused: Boolean = true, held: Boolean = false, key: Int = 0, w: Int = 160, h: Int = 120, title: String = "T", sounding: Int = -1,
        ) {
            (surface as? Rects)?.all?.clear()
            pane.motion.beginFrame()
            p.begin(1024, 768, PaneZoom.NORMAL, full = isFull, nowMs = now, blinking = false)
            (surface as? Rects)?.scale = p.k
            plot.draw(p, 10, 20, w, h, title, colours, values, loop, release, first, last, step, max, names, key, muted, focused, held, sounding)
            p.end()
        }

        /** The plot alone, again, inside the frame [draw] began: what a painter's frame costs. */
        fun again(values: List<Int>, first: Int, last: Int, step: Int, loop: Int, release: Int, max: Int, key: Int) =
            plot.draw(p, 10, 20, 160, 120, "T", colours, values, loop, release, first, last, step, max, names, key, false, true, false, -1)
    }

    private val pluck = listOf(15, 14, 13, 12, 9, 6, 3, 0)

    @Test fun anUnsignedRangeIsSpannedExactlyWithAWholeNumberOfRowsAValue() {
        val r = Rig()
        r.draw(pluck)
        assertEquals(0, r.plot.lo); assertEquals(15, r.plot.hi)
        val unit = r.plot.rowOf(0) - r.plot.rowOf(1)
        assertTrue(unit >= 2)
        for (v in 0..14) assertEquals(unit, r.plot.rowOf(v) - r.plot.rowOf(v + 1))
        assertEquals(r.plot.graphBottom, r.plot.rowOf(0))
        assertEquals(r.plot.graphTop, r.plot.rowOf(15))
        r.draw(listOf(1, 2, 3), first = 0, last = 7)
        assertEquals(7, r.plot.hi)
        assertEquals(0, r.rects.other)
    }

    @Test fun aSignedRangeIsDrawnAroundZeroSpanningTheLargestMagnitudeButAtLeastTwelve() {
        val r = Rig()
        r.draw(listOf(0, 3, -5), first = -64, last = 63, key = 1)
        assertEquals(-12, r.plot.lo); assertEquals(12, r.plot.hi)
        assertEquals((r.plot.graphTop + r.plot.graphBottom) / 2, r.plot.rowOf(0))
        r.draw(listOf(0, 40, -5), first = -64, last = 63, key = 1)
        assertEquals(-40, r.plot.lo); assertEquals(40, r.plot.hi)
        r.draw(listOf(-128, 5), first = -128, last = 127, key = 1)
        assertEquals(-128, r.plot.lo); assertEquals(128, r.plot.hi)
        // More values than rows: still monotonic, the ends on the limits.
        assertEquals(r.plot.graphBottom, r.plot.rowOf(-128))
        assertEquals(r.plot.graphTop, r.plot.rowOf(128))
        for (v in -128 until 128) assertTrue(r.plot.rowOf(v) >= r.plot.rowOf(v + 1))
        // A positive bar stands on the zero rule and a negative one hangs from it.
        r.draw(listOf(6, -6), first = -64, last = 63, key = 1, focused = false, step = 5)
        val zero = r.plot.rowOf(0)
        val x0 = r.plot.columnOf(0)
        val x1 = r.plot.columnOf(1)
        assertTrue(r.rects.has(colours.bar, x0, zero - 2)); assertFalse(r.rects.has(colours.bar, x0, zero + 2))
        assertTrue(r.rects.has(colours.bar, x1, zero + 2)); assertFalse(r.rects.has(colours.bar, x1, zero - 2))
        assertTrue(r.rects.has(colours.zero, x0 + 20, zero))
    }

    @Test fun aTouchMapsBackToTheStepAndTheValueItIsOn() {
        val r = Rig()
        r.draw(pluck, step = 3)
        val plot = r.plot
        for (i in 0..8) {
            val x = plot.columnOf(i)
            assertTrue(x >= 0)
            assertEquals(i, plot.stepAt(x, 8)); assertEquals(i, plot.stepAt(x + plot.cell - 1, 8))
        }
        assertEquals("clamped to the last step a cursor reaches", 8, plot.stepAt(plot.graphX + 500, 8))
        assertEquals(0, plot.stepAt(plot.graphX - 30, 8))
        for (v in 0..15) assertEquals(v, plot.valueAt(plot.rowOf(v)))
        assertEquals(15, plot.valueAt(plot.graphTop - 40)); assertEquals(0, plot.valueAt(plot.graphBottom + 40))
        assertTrue(plot.contains(plot.columnOf(2) + 1, plot.rowOf(7)))
        assertFalse(plot.contains(plot.graphX - 2, plot.rowOf(7)))
        assertFalse(plot.contains(plot.columnOf(2), plot.graphBottom + 12))
        // The same for a signed scale, and for one with more values than rows (every row gives a value in order).
        r.draw(listOf(5, -7, 12), first = -64, last = 63, key = 1)
        for (v in -12..12) assertEquals(v, plot.valueAt(plot.rowOf(v)))
        r.draw(listOf(100, -128), first = -128, last = 127, key = 1)
        var before = plot.valueAt(plot.graphBottom)
        assertEquals(-128, before)
        for (y in plot.graphBottom - 1 downTo plot.graphTop) { val v = plot.valueAt(y); assertTrue(v >= before); before = v }
        assertEquals(128, before)
        plot.hide()
        assertFalse(plot.contains(plot.graphX + 4, plot.graphTop + 4))
    }

    @Test fun theColumnsScrollToKeepTheCursorInViewAndNeverPastTheEnd() {
        val r = Rig()
        val long = List(200) { it % 16 }
        r.draw(long, step = 0, max = 255)
        assertEquals(0, r.plot.scroll)
        assertTrue(r.plot.fit >= CartEnvelopePlot.MIN_COLUMNS)
        for (step in listOf(5, 60, 199, 200, 120, 3, 0)) {
            r.draw(long, step = step, max = 255)
            assertTrue("step $step in view", r.plot.columnOf(step) >= 0)
            assertTrue(r.plot.scroll + r.plot.fit <= 201)
            assertEquals(step, r.plot.stepAt(r.plot.columnOf(step) + 1, 200))
        }
        // Moving back by one step from the right edge does not scroll: the cursor walks across the view first.
        r.draw(long, step = 199, max = 255); val at = r.plot.scroll
        r.draw(long, step = 198, max = 255); assertEquals(at, r.plot.scroll)
        // A short envelope is still divided into at least MIN_COLUMNS, so its bars stay bars.
        r.draw(pluck, w = 400)
        assertEquals((400 - (r.plot.graphX - 10)) / CartEnvelopePlot.MIN_COLUMNS, r.plot.cell)
        assertTrue(r.plot.cell >= CartEnvelopePlot.MIN_CELL)
    }

    @Test fun everyStateIsDrawnInItsOwnColour() {
        val r = Rig()
        val plot = r.plot
        fun mid(i: Int) = plot.columnOf(i) + 1
        // Bars with their caps; the cursor's bar in the cursor colour, in the held colour while Edit is held.
        r.draw(pluck, step = 2, loop = 1, release = 5)
        assertTrue(r.rects.has(colours.bar, mid(0), plot.graphBottom - 3))
        assertTrue(r.rects.has(colours.cap, mid(0), plot.rowOf(15)))
        assertTrue(r.rects.has(colours.cursor, mid(2), plot.rowOf(5)))
        assertFalse(r.rects.any(colours.held))
        // Loop: filled from the loop point to the release point, barred along the top, named above.
        assertTrue(r.rects.has(colours.loopFill, mid(1), plot.rowOf(15)))
        assertTrue(r.rects.has(colours.loopFill, mid(4), plot.rowOf(14)))
        assertFalse(r.rects.has(colours.loopFill, mid(5), plot.rowOf(14)))
        assertFalse(r.rects.has(colours.loopFill, mid(0), plot.rowOf(14)))
        assertTrue(r.rects.has(colours.loop, mid(3), plot.graphTop))
        assertTrue("the loop is named above the graph", r.rects.all.any { it.colour == colours.loop && it.y < plot.graphTop - 2 })
        // Release: a line in the gap before its step, named above the graph too.
        assertTrue(r.rects.has(colours.release, plot.columnOf(5) - 1, plot.rowOf(8)))
        assertTrue(r.rects.all.any { it.colour == colours.release && it.h == 1 && it.y < plot.graphTop - 2 })
        // Append position after the last step, only while there is room for another.
        assertTrue(r.rects.has(colours.quiet, plot.columnOf(8), plot.rowOf(8)))
        r.draw(pluck, step = 2, max = 8)
        assertFalse(r.rects.has(colours.quiet, plot.columnOf(8), plot.rowOf(8)))
        r.draw(pluck, step = 2, held = true)
        assertTrue(r.rects.has(colours.held, mid(2), plot.rowOf(5)))
        // Not focused: the bar keeps its colour and the brackets are quiet. Muted: every bar greyed.
        r.draw(pluck, step = 2, focused = false)
        assertTrue(r.rects.has(colours.bar, mid(2), plot.rowOf(5)))
        assertTrue(r.rects.any(colours.idle)); assertFalse(r.rects.any(colours.cursor))
        r.draw(pluck, step = 2, focused = false, muted = true)
        assertTrue(r.rects.has(colours.muted, mid(0), plot.rowOf(5))); assertFalse(r.rects.any(colours.bar))
        // A value of zero still shows, as one row on the bottom rule; the step being played is lit.
        r.draw(pluck, step = 0, sounding = 4)
        assertTrue(r.rects.has(colours.bar, mid(7), plot.graphBottom))
        assertTrue(r.rects.has(colours.flash, mid(4), plot.rowOf(3)))
        // The cursor on the append position of an empty envelope.
        r.draw(emptyList(), step = 0)
        assertTrue(plot.columnOf(0) >= 0)
        assertTrue(r.rects.any(colours.cursor))
        assertEquals(0, r.rects.other)
    }

    @Test fun theScaleIsNamedOnlyWhenItChanges() {
        val r = Rig()
        names.asked = 0
        r.draw(pluck)
        val first = names.asked
        assertTrue(first in 2..3)
        repeat(5) { r.draw(pluck, step = it) }
        assertEquals(first, names.asked)
        r.draw(pluck, key = 2)
        assertTrue(names.asked > first)
    }

    @Test fun theTitleSaysTheStepOrHowToAddOne() {
        assertEquals("VOLUME STEP 2 OF 8: 13", CartEnvelopePlot.title("Volume", 8, 2, "13", "A", "↑"))
        assertEquals("STEP 2 OF 8: 13", CartEnvelopePlot.title("", 8, 2, "13", "A", "↑"))
        assertEquals("NO STEPS · A+↑ ADDS ONE", CartEnvelopePlot.title("", 0, 0, "", "A", "↑"))
        assertEquals("PITCH 8 STEPS · A ADDS STEP 8", CartEnvelopePlot.title("Pitch", 8, 8, "", "A", "↑"))
    }

    @Test fun aChangedStepFlashesInFullOnlyAndTheScreenSettles() {
        val basic = Rig(full = false)
        basic.draw(pluck); basic.frames = 0
        basic.draw(pluck.toMutableList().also { it[3] = 2 })
        assertEquals("Basic never asks for a frame", 0, basic.frames)
        assertFalse(basic.rects.any(colours.flash))

        val full = Rig(full = true)
        full.now = 1000; full.draw(pluck, step = 6); full.frames = 0
        full.draw(pluck, step = 6)
        assertEquals("a still plot is still", 0, full.frames)
        val changed = pluck.toMutableList().also { it[3] = 2 }
        full.draw(changed, step = 6)
        assertTrue(full.frames > 0)
        assertTrue("the changed step is lit", full.rects.has(colours.flash, full.plot.columnOf(3) + 1, full.plot.graphBottom - 1))
        full.now += 400; full.frames = 0; full.draw(changed, step = 6)
        assertEquals(0, full.frames)
        assertFalse(full.rects.any(colours.flash))
        // Another envelope under another key is simply different: nothing flashes.
        full.draw(listOf(1, 2, 3), step = 0, key = 9)
        assertFalse(full.rects.any(colours.flash))
    }

    @Test fun aStillPlotAllocatesNothing() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        val long = List(200) { (it * 7) % 16 }
        for ((values, first, last) in listOf(Triple(pluck, 0, 15), Triple(long, 0, 15), Triple(listOf(0, 4, 7, 12, -5, -12), -64, 63))) {
            val r = Rig(full = true, surface = Sink())
            r.now = 60_000
            r.draw(values, first, last, step = values.size / 2, loop = 1, release = values.size - 1, max = 255, key = first)
            val step = values.size / 2
            val release = values.size - 1
            repeat(300) { r.again(values, first, last, step, 1, release, 255, first) }
            // The least of three rounds: the JVM now and then charges a one-off few kilobytes of its own to the thread.
            var perFrame = Long.MAX_VALUE
            repeat(3) {
                val before = bean.getThreadAllocatedBytes(thread)
                repeat(200) { r.again(values, first, last, step, 1, release, 255, first) }
                perFrame = minOf(perFrame, (bean.getThreadAllocatedBytes(thread) - before) / 200)
            }
            println("cart-plot-alloc ${values.size} steps: $perFrame bytes a frame")
            assertTrue("${values.size} steps allocate $perFrame bytes a frame", perFrame <= AllocationBudget.bytes)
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
        val direct = RasterSurface(1024, 768)
        val blit = BlitSurface(RasterSurface(1024, 768))
        for (surface in listOf<Surface>(direct, blit)) {
            val r = Rig(full = true, surface = surface)
            r.pane.px.begin(1024, 768, PaneZoom.NORMAL, full = true, nowMs = 0)
            r.draw(List(40) { (it * 5) % 16 }, step = 30, loop = 20, release = 36, w = 300, h = 200)
        }
        for (y in 0 until 768) for (x in 0 until 1024) {
            if (direct.image.getRGB(x, y) != blit.inner.image.getRGB(x, y)) throw AssertionError("differs at $x,$y")
        }
        var drawn = 0
        for (y in 0 until 768 step 3) for (x in 0 until 1024 step 3) if (direct.image.getRGB(x, y) != 0) drawn++
        assertTrue("the plot was drawn", drawn > 500)
    }
}
