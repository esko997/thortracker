package org.thortracker.system.studio

import org.thortracker.AllocationBudget
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.ui.Palette
import org.thortracker.ui.Rect
import org.thortracker.ui.cart.CartSound

/**
 * The modular patch's face in the Cartridge look: the eight ribbons of Performance and the patch bay of Build, on
 * every device's canvas, with the same edits as the same touches on [ModularPainter].
 */
class StudioCartModularTest {
    private val session = EditorSession(StudioCartSoundShotsTest.song())
    private val auditions = ArrayList<Int>()

    init { session.onAudition = { _, _, slot, _ -> auditions += slot } }

    private val displays = listOf(
        Triple(1024, 768, PaneZoom.NORMAL), Triple(1280, 800, PaneZoom.NORMAL), Triple(1920, 1080, PaneZoom.NORMAL),
        Triple(1240, 1080, PaneZoom.NORMAL), Triple(1280, 800, PaneZoom.SMALL),
    )

    private fun rig(build: Boolean, source: Int = 2, destination: Int = 5, width: Int = 1024, height: Int = 768, zoom: PaneZoom = PaneZoom.NORMAL, palette: Palette = Palette.CARTRIDGE_BASIC): StudioCartRig {
        val r = StudioCartRig(session, 7, width, height, zoom, palette)
        r.panel.advanced = build
        r.state.modularSource = source
        r.state.modularDestination = destination
        r.state.instField = 2
        return r.draw()
    }

    private val graph get() = (session.song.studio.patch(7) as ModularPatch).graph
    private fun overlap(a: Rect, b: Rect) = a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    private fun ribbon(i: Int) = StudioCartSoundPainter.CONTROL + i
    private val send = StudioCartSoundPainter.CONTROL + 8
    private val receive = StudioCartSoundPainter.CONTROL + 9
    private val control = StudioCartSoundPainter.CONTROL + 10
    private fun tool(i: Int) = StudioCartSoundPainter.CONTROL + 11 + i

    @Test
    fun everyControlHasItsOwnTargetInsideTheCanvasOnEveryDevice() {
        for ((w, h, zoom) in displays) for (build in listOf(false, true)) {
            // Note has five outputs: the most rows a bay ever holds.
            val r = rig(build, source = 1, destination = 6, width = w, height = h, zoom = zoom)
            val where = "${r.px.w}x${r.px.h} ${if (build) "Build" else "Performance"}"
            assertEquals("$where draws only rectangles", 0, r.surface.other)
            assertEquals("$where stays inside the pane", 0, r.surface.outside)
            assertEquals("$where draws whole canvas pixels", 0, r.surface.ragged)
            val own = if (!build) (0 until 8).map { ribbon(it) } + StudioCartSoundPainter.PRESETS
                else listOf(send, receive, control, tool(0), tool(1), tool(2), tool(3), StudioCartSoundPainter.PRESETS) +
                    (0 until 5).map { StudioCartSoundPainter.OUTPUT + it } + (0 until 3).map { StudioCartSoundPainter.INPUT + it }
            val all = listOf(CartSound.TAB, CartSound.TAB + 1, CartSound.NAME, CartSound.PREVIOUS, CartSound.NEXT, CartSound.LISTEN) + own
            for (id in all) {
                val b = r.box(id)
                assertTrue("$where target $id inside the canvas: $b", b.left >= 0 && b.top >= 0 && b.right <= r.px.w && b.bottom <= r.bottom)
                assertTrue("$where target $id is big enough to touch: $b", b.width() >= 12 && b.height() >= 12)
            }
            for (i in all.indices) for (j in i + 1 until all.size) {
                assertFalse("$where targets ${all[i]} and ${all[j]} overlap", overlap(r.box(all[i]), r.box(all[j])))
            }
            // The module index appears where there is room for it, and only there.
            assertEquals("$where module index", build && r.px.w >= 560, r.has(StudioCartSoundPainter.INDEX))
        }
    }

    @Test
    fun controlsStandInTheOrderLeftAndRightWalkThem() {
        val performance = rig(false)
        for (i in 1 until 8) {
            val a = performance.box(ribbon(i - 1))
            val b = performance.box(ribbon(i))
            assertTrue("macro ${i + 1} follows macro $i in reading order", b.top > a.top || (b.top == a.top && b.left > a.left))
        }
        val build = rig(true)
        val order = listOf(send, receive, control, tool(0), tool(1), tool(2), tool(3), StudioCartSoundPainter.PRESETS)
        for (i in 1 until order.size) {
            val a = build.box(order[i - 1])
            val b = build.box(order[i])
            assertTrue("Build control $i follows ${i - 1} in reading order", b.top > a.top || (b.top == a.top && b.left > a.left))
        }
        // The signal reads left to right: outputs stand left of inputs.
        assertTrue(build.box(StudioCartSoundPainter.OUTPUT).right <= build.box(StudioCartSoundPainter.INPUT).left)
    }

    @Test
    fun aRibbonDragsItsMacroAndATapOpensIt() {
        val r = rig(false)
        val before = session.song
        val box = r.box(ribbon(2))
        val start = r.patch.value(2)
        val x = box.left.toInt() + 30
        val y = box.centerY().toInt()
        assertTrue(r.down(x, y))
        assertEquals(4, r.state.instField)
        r.painter.move(x + 40, y)
        val width = r.box(ribbon(2)).width() - 3
        assertEquals((start + (40 * 127f / (width * 0.85f)).roundToInt()).coerceIn(0, 127), r.patch.value(2))
        r.painter.move(x + 2000, y)
        assertEquals(127, r.patch.value(2))
        r.painter.up(x + 2000, y)
        assertEquals("Set Length", session.undoLabel)
        assertNull(r.panel.cancelTouch)
        session.undo()
        assertSame("one drag is one undo step", before, session.song)
        r.draw()
        val opened = r.menus.opened
        r.tap(ribbon(2))
        assertEquals(opened + 1, r.menus.opened)
        assertEquals("Length", r.menus.title)
        assertSame(before, session.song)
    }

    @Test
    fun presetsAndTheBuildToolsOpenTheirMenus() {
        val performance = rig(false)
        performance.tap(StudioCartSoundPainter.PRESETS)
        assertTrue(performance.menus.title!!.startsWith("Instrument 07"))
        assertEquals(ModularControls.fields(performance.state).indexOf(ModularControls.LIBRARY) + 2, performance.state.instField)

        val titles = listOf(send to "Send from", receive to "Receive at", tool(0) to "Patch map", tool(1) to "Patch cables", tool(2) to "Macro bindings", tool(3) to "Random seed", StudioCartSoundPainter.PRESETS to "Instrument 07")
        val keys = listOf(ModularControls.SOURCE, ModularControls.DESTINATION, ModularControls.OVERVIEW, ModularControls.CABLES, ModularControls.MACROS, ModularControls.SEED, ModularControls.LIBRARY)
        for ((n, entry) in titles.withIndex()) {
            val r = rig(true)
            val before = session.song
            r.tap(entry.first)
            assertTrue("${entry.second}: ${r.menus.title}", r.menus.title!!.startsWith(entry.second))
            assertEquals(ModularControls.fields(r.state).indexOf(keys[n]) + 2, r.state.instField)
            assertSame(before, session.song)
        }
    }

    @Test
    fun theSendersControlDragsWhenNoMacroOwnsItAndOpensOtherwise() {
        // The VCA's gain is free: a drag sets it.
        val r = rig(true, source = 7, destination = 8)
        r.state.modularParameter = 0
        r.draw()
        val before = session.song
        val box = r.box(control)
        val start = graph.nodes.first { it.id == 7 }.value(0)
        assertTrue(r.down(box.left.toInt() + 40, box.centerY().toInt()))
        r.painter.move(box.left.toInt() + 70, box.centerY().toInt())
        val expected = start + (30 * 2000f / (box.width() * 0.85f)).roundToInt()
        assertEquals(expected, graph.nodes.first { it.id == 7 }.value(0))
        r.painter.up(box.left.toInt() + 70, box.centerY().toInt())
        assertEquals("Set Gain", session.undoLabel)
        session.undo()
        assertSame(before, session.song)
        // The filter's cutoff belongs to a macro: the touch opens the controls instead.
        val bound = rig(true, source = 5, destination = 7)
        bound.state.modularParameter = 0
        bound.draw()
        val opened = bound.menus.opened
        bound.tap(control)
        assertEquals(opened + 1, bound.menus.opened)
        assertSame(before, session.song)
    }

    @Test
    fun aCableIsDraggedFromAnOutputToAnInputAndATapListsWhereItCanGo() {
        // Oscillator 02 to Filter 05: its audio is not patched there yet.
        val r = rig(true, source = 2, destination = 5)
        val before = session.song
        val cables = graph.connections.size
        val out = StudioCartSoundPainter.OUTPUT
        val input = StudioCartSoundPainter.INPUT
        assertTrue(r.down(out))
        assertSame("touching a socket patches nothing", before, session.song)
        r.painter.move(r.cx(input), r.cy(input))
        r.draw()
        r.painter.up(r.cx(input), r.cy(input))
        assertEquals(cables + 1, graph.connections.size)
        val added = graph.connections.last()
        assertEquals(listOf(2, 0, 5, 0), listOf(added.source, added.output, added.destination, added.input))
        assertEquals("Connect Oscillator to Filter", session.undoLabel)
        assertNull(r.panel.cancelTouch)
        session.undo()
        assertSame(before, session.song)
        r.draw()
        // A tap on the output lists the modules it can feed; a tap on an input, the modules that can feed it.
        var opened = r.menus.opened
        r.tap(out)
        assertEquals(opened + 1, r.menus.opened)
        assertTrue(r.menus.title!!.startsWith("02 Oscillator:Audio"))
        r.draw()
        opened = r.menus.opened
        r.tap(input + 1)
        assertEquals(opened + 1, r.menus.opened)
        assertTrue(r.menus.title!!.contains("05 Filter:Cutoff"))
        assertSame(before, session.song)
    }

    @Test
    fun aCableThatCannotFeedAnInputSaysSoAndPatchesNothing() {
        // Note 01's pitch into the Filter's audio input.
        val r = rig(true, source = 1, destination = 5)
        val before = session.song
        assertTrue(r.down(StudioCartSoundPainter.OUTPUT))
        r.painter.move(r.cx(StudioCartSoundPainter.INPUT), r.cy(StudioCartSoundPainter.INPUT))
        r.painter.up(r.cx(StudioCartSoundPainter.INPUT), r.cy(StudioCartSoundPainter.INPUT))
        assertSame(before, session.song)
        assertEquals("pitch cannot feed audio.", session.message)
        // Dropped on nothing, a dragged cable is simply let go.
        r.draw()
        val opened = r.menus.opened
        assertTrue(r.down(StudioCartSoundPainter.OUTPUT))
        r.painter.move(r.cx(send), r.cy(send))
        r.painter.up(r.cx(send), r.cy(send))
        assertSame(before, session.song)
        assertEquals(opened, r.menus.opened)
    }

    @Test
    fun theModuleIndexChoosesTheSenderOnAWideCanvas() {
        val r = rig(true, source = 2, destination = 5, width = 1280, height = 800, zoom = PaneZoom.SMALL)
        val row = r.box(StudioCartSoundPainter.INDEX + 1)
        r.tap(StudioCartSoundPainter.INDEX + 1)
        assertEquals("the first row is the first module", graph.nodes.first().id, r.state.modularSource)
        assertTrue(row.height() >= 12)
        r.tap(StudioCartSoundPainter.INDEX)
        assertTrue(r.menus.title!!.startsWith("Patch map"))
    }

    @Test
    fun aTouchLetsGoWhenThePatchChangesUnderIt() {
        val r = rig(false)
        val box = r.box(ribbon(0))
        assertTrue(r.down(box.left.toInt() + 30, box.centerY().toInt()))
        val start = r.patch.value(0)
        StudioSoundView.selectSlot(r.pane.controller, 2)
        r.painter.move(box.left.toInt() + 90, box.centerY().toInt())
        r.painter.up(box.left.toInt() + 90, box.centerY().toInt())
        assertEquals(start, session.song.studio.patch(7)!!.value(0))
        assertNull(r.panel.cancelTouch)
    }

    @Test
    fun basicNeverAsksForAFrameAndFullSettles() {
        for (build in listOf(false, true)) {
            val basic = rig(build)
            basic.frames = 0
            basic.state.instField = 4; basic.draw()
            ModularControls.set(basic.pane.controller, 0, 99); basic.draw()
            basic.pane.controller.press(Action.AUDITION); basic.draw(); basic.now += 100; basic.draw()
            basic.pane.controller.release(Action.AUDITION)
            assertEquals("Basic draws only when something changes", 0, basic.frames)
            session.undo()

            val full = rig(build, palette = Palette.CARTRIDGE)
            full.now = 10_000; full.draw()
            full.frames = 0
            full.draw()
            assertEquals("a settled Full screen is still", 0, full.frames)
            full.state.instField = StudioSoundView.MODE; full.draw()
            assertTrue(full.frames > 0)
            full.now += 1_000; full.frames = 0; full.draw()
            assertEquals("every effect is over within a second", 0, full.frames)
        }
    }

    @Test
    fun aSettledFrameAllocatesNothingToSpeakOf() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        for (build in listOf(false, true)) for (wide in listOf(false, true)) {
            val r = if (wide) rig(build, 1, 6, 1280, 800, PaneZoom.SMALL, Palette.CARTRIDGE) else rig(build, 1, 6, palette = Palette.CARTRIDGE)
            r.now = 60_000
            r.draw()
            repeat(300) { r.painter.draw(r.px, r.bottom) }
            // The least of three rounds: the JVM now and then charges a one-off few kilobytes of its own to the thread.
            var perFrame = Long.MAX_VALUE
            repeat(3) {
                val before = bean.getThreadAllocatedBytes(thread)
                repeat(200) { r.painter.draw(r.px, r.bottom) }
                perFrame = minOf(perFrame, (bean.getThreadAllocatedBytes(thread) - before) / 200)
            }
            println("studio-cart-alloc modular ${if (build) "Build" else "Performance"}${if (wide) " wide" else ""}: $perFrame bytes a frame")
            assertTrue("modular allocates $perFrame bytes a frame", perFrame <= AllocationBudget.bytes)
        }
    }
}
