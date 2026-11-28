package org.thortracker.editor

import org.thortracker.AllocationBudget
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.system.SoundSystem
import org.thortracker.system.SoundSystems
import org.thortracker.ui.Align
import org.thortracker.ui.Face
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.Surface

/**
 * That [ViewController.normalise], which every pane runs before every frame, allocates nothing once the view has
 * settled: on every system and every view it has. A class of its own so it can be run alone on the interpreter,
 * where no allocation is optimised away (the just-in-time compiler hides ones that Kotlin/Native, which redraws every
 * frame on the Deck and the Brick, will really make). And that a whole settled Cartridge frame of a pane, its clock
 * reading, chrome and footer included, allocates nothing either.
 */
class NormaliseAllocationTest {
    private val views = listOf(ViewKind.PATTERN, ViewKind.SONG, ViewKind.INSTRUMENT, ViewKind.WAVE, ViewKind.KEYBOARD, ViewKind.SKETCH, ViewKind.HELP)

    private fun systems(): List<SoundSystem> = SoundSystems.ALL + org.thortracker.system.studio.StudioSound().system

    @Test
    fun aSettledNormaliseAllocatesNothing() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        val failures = ArrayList<String>()
        for (system in systems()) {
            val session = EditorSession(system.demo())
            for (kind in views) {
                if (kind !in system.views) continue
                val controller = ViewController(session, ViewState(kind = kind, instrument = 1, channel = 1, row = 3, field = 2))
                repeat(40) { controller.normalise() }
                var least = Long.MAX_VALUE
                repeat(3) {
                    val before = bean.getThreadAllocatedBytes(thread)
                    repeat(200) { controller.normalise() }
                    least = minOf(least, (bean.getThreadAllocatedBytes(thread) - before) / 200)
                }
                println("normalise-alloc ${system.id} $kind: $least bytes a call")
                if (least > AllocationBudget.bytes) failures += "${system.id} $kind allocates $least bytes a call"
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    /** A surface that takes the canvas as one image, as the Android and SDL hosts do, and keeps nothing. */
    private class Sink : Surface {
        override val blitsPixels: Boolean get() = true
        override fun blitPixels(argb: IntArray, width: Int, height: Int, left: Float, top: Float, scale: Int) {}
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

    /**
     * A whole settled Cartridge frame of a pane: the clock reading, [ViewController.normalise], the painter, the footer
     * (with a battery and a status message) and the focus frame allocate nothing beyond the hint list, which
     * [ViewController.hints] still builds afresh every frame (an open item: it is hundreds to thousands of bytes, and
     * making it settle needs to know when each view's hints can change). The frame is measured whole and the hint
     * list alone, and the frame may cost no more than the list. That comparison holds only on the interpreter: the
     * just-in-time compiler optimises the list's building differently inside the frame and alone (by a few hundred
     * bytes either way), so there the numbers are only printed.
     */
    private var kept: List<Hint> = emptyList()

    @Test
    fun aSettledCartridgePaneFrameAllocatesNothingButItsHints() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        val failures = ArrayList<String>()
        val interpreted = System.getProperty("java.vm.info").orEmpty().contains("interpreted")
        fun least(work: () -> Unit): Long {
            repeat(200) { work() }
            var least = Long.MAX_VALUE
            repeat(3) {
                val before = bean.getThreadAllocatedBytes(thread)
                repeat(100) { work() }
                least = minOf(least, (bean.getThreadAllocatedBytes(thread) - before) / 100)
            }
            return least
        }
        for (system in listOf(org.thortracker.system.gb.GbSystem, org.thortracker.system.opn.OpnSystem, org.thortracker.system.tia.TiaNtscSystem)) {
            val session = EditorSession(system.demo())
            for (kind in listOf(ViewKind.PATTERN, ViewKind.SONG, ViewKind.INSTRUMENT, ViewKind.KEYBOARD, ViewKind.HELP)) {
                if (kind !in system.views) continue
                for (extras in listOf(false, true)) {
                    var now = 0L
                    val pane = PaneView(session, ViewState(kind = kind, instrument = 1), 2f, Sink(), { now }, {})
                    pane.palette = Palette.CARTRIDGE
                    pane.controllerFocused = true
                    if (extras) { pane.battery = PaneView.Battery(64, false); session.note("A status message long enough that the footer has to shorten it to fit, even on the widest of the screens") }
                    pane.draw(1024, 768)
                    // A clock reading far past every transition, and past what a boxed number is kept for.
                    now = 60_000
                    val frame = least { pane.draw(1024, 768) }
                    // Kept, as the footer keeps them, so that the just-in-time compiler cannot drop the list unbuilt.
                    val hints = least { kept = pane.currentHints() }
                    val where = "${system.id} $kind${if (extras) " with a battery and a message" else ""}"
                    println("pane-frame-alloc $where: $frame bytes a frame, of which the hint list $hints")
                    if (interpreted && frame > hints) failures += "$where: a pane frame allocates $frame bytes, ${frame - hints} beyond its hint list"
                    session.note(null)
                }
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
