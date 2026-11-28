package org.thortracker.ui.cart

import org.thortracker.AllocationBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.audio.PlaybackPosition
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.model.Song
import org.thortracker.system.SoundSystems
import org.thortracker.system.gb.GbSystem
import org.thortracker.system.opm.OpmSystem
import org.thortracker.ui.Align
import org.thortracker.ui.Face
import org.thortracker.ui.PaneView
import org.thortracker.ui.Palette
import org.thortracker.ui.Rect
import org.thortracker.ui.Surface
import org.thortracker.ui.cart.CartSongPainter.Companion.FIELDS
import org.thortracker.ui.cart.CartSongPainter.Companion.HIT_CHIP
import org.thortracker.ui.cart.CartSongPainter.Companion.HIT_LIST
import org.thortracker.ui.cart.CartSongPainter.Companion.HIT_SETTING

/**
 * The Cartridge Song view's touch and motion. Touches go through the pane, in physical pixels, as a frontend sends
 * them: that covers the registry, the canvas mapping and the painter together. A second painter on the same pane
 * (the probe) lays out exactly as the pane's own and tells the test where things are. What a touch does is compared
 * with what the original view does for the same touch: the cursor moves there and the Edit button is pressed.
 */
class CartSongPainterTest {
    /** Counts what reaches the platform: the Cartridge look may only fill rectangles, inside the pane. */
    private class Canvas(val width: Int, val height: Int) : Surface {
        var rects = 0
        var others = 0
        var outside = 0
        override fun fillRect(l: Float, t: Float, r: Float, b: Float, color: Int) {
            rects++
            if (l < 0f || t < 0f || r > width || b > height) outside++
        }
        override fun fillRound(l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) { others++ }
        override fun strokeRect(l: Float, t: Float, r: Float, b: Float, color: Int, width: Float, radius: Float) { others++ }
        override fun line(x0: Float, y0: Float, x1: Float, y1: Float, color: Int, width: Float) { others++ }
        override fun fillCircle(cx: Float, cy: Float, radius: Float, color: Int) { others++ }
        override fun strokeCircle(cx: Float, cy: Float, radius: Float, color: Int, width: Float) { others++ }
        override fun polyline(xs: FloatArray, ys: FloatArray, count: Int, color: Int, width: Float) { others++ }
        override fun text(s: String, x: Float, top: Float, h: Float, color: Int, face: Face, bold: Boolean, size: Float, align: Align) { others++ }
        override fun textWidth(s: String, face: Face, bold: Boolean, size: Float) = s.length * size / 2
    }

    private class Grid(
        song: Song, val width: Int = 1024, val height: Int = 768,
        val state: ViewState = ViewState(kind = ViewKind.SONG), palette: Palette = Palette.CARTRIDGE,
    ) {
        var now = 0L
        var frames = 0
        val canvas = Canvas(width, height)
        val session = EditorSession(song)
        val pane = PaneView(session, state, 1f, canvas, { now }, { frames++ }).also { it.palette = palette; it.controllerFocused = true }
        val probe = CartSongPainter(pane)
        val lay get() = probe.lay
        val header get() = ViewState.songHeaderItems(session.song)

        init { draw() }

        fun draw() {
            pane.draw(width, height)
            probe.draw(canvas, Rect(0f, 0f, width.toFloat(), height.toFloat()))
        }

        /** How many frames drawing the pane once asked for. */
        fun asked(): Int {
            val before = frames
            pane.draw(width, height)
            return frames - before
        }

        fun down(x: Int, y: Int): Boolean = pane.touchDown(pane.px.px(x) + 1f, pane.px.py(y) + 1f)
        fun move(x: Int, y: Int) = pane.touchMove(pane.px.px(x) + 1f, pane.px.py(y) + 1f)
        fun up(x: Int, y: Int) { pane.touchUp(pane.px.px(x) + 1f, pane.px.py(y) + 1f); draw() }

        /** A tap at a canvas pixel; false when nothing took it. */
        fun tap(x: Int, y: Int): Boolean {
            val took = down(x, y)
            if (took) up(x, y) else draw()
            return took
        }

        fun tap(at: Pair<Int, Int>?): Boolean = tap(at!!.first, at.second)

        /** Per touch target on the canvas: its left, top, right and bottom pixel and how many pixels reach it. */
        fun boxes(): Map<Int, IntArray> {
            val found = HashMap<Int, IntArray>()
            for (y in 0 until pane.px.h) for (x in 0 until pane.px.w) {
                val id = probe.targetAt(x, y)
                if (id < 0) continue
                val b = found.getOrPut(id) { intArrayOf(x, y, x, y, 0) }
                b[0] = minOf(b[0], x); b[1] = minOf(b[1], y); b[2] = maxOf(b[2], x); b[3] = maxOf(b[3], y); b[4]++
            }
            return found
        }

        /** The middle pixel of touch target [id], or null when it is not drawn. */
        fun spot(id: Int): Pair<Int, Int>? = boxes()[id]?.let { (it[0] + it[2]) / 2 to (it[1] + it[3]) / 2 }

        /** A pixel in list row [row], on the name. */
        fun row(row: Int): Pair<Int, Int> = CartSongLayout.NAME_X + 4 to lay.rowTop(row) + lay.pitch / 2
    }

    private val displays = listOf(
        Triple(1024, 768, PaneZoom.NORMAL),  // Brick, 341 x 256
        Triple(1280, 800, PaneZoom.NORMAL),  // Deck, 426 x 266
        Triple(1920, 1080, PaneZoom.NORMAL), // Thor top, 480 x 270
        Triple(1240, 1080, PaneZoom.NORMAL), // Thor bottom, 413 x 360
        Triple(1280, 800, PaneZoom.SMALL),   // Deck one step out, 640 x 400
        Triple(960, 1080, PaneZoom.NORMAL),  // half a Thor top, 320 x 360
    )

    private fun order(song: Song, o: Int, field: Int = 0) =
        ViewState(kind = ViewKind.SONG, songItem = ViewState.songHeaderItems(song) + o, songField = field)

    /** Forty orders over the demo's patterns. */
    private fun long(): Song = GbSystem.demo().let { s -> s.copy(orders = List(40) { it * 7 % s.patterns.size }) }

    /** What the original view does for a touch on order field [field] of [order]: the cursor goes there and Edit is pressed. */
    private fun original(song: Song, order: Int, field: Int): Triple<EditorSession, ViewState, ViewController> {
        val session = EditorSession(song)
        val state = order(song, order, field)
        val ctl = ViewController(session, state)
        ctl.normalise()
        ctl.press(Action.EDIT)
        ctl.release(Action.EDIT)
        return Triple(session, state, ctl)
    }

    @Test fun theSongViewHasACartridgePainterThatOnlyFillsRectanglesInsideThePane() {
        for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) for ((w, h, zoom) in displays) {
            val g = Grid(long().copy(parkedOrders = listOf(1, 3), loopOrder = 3), w, h, ViewState(kind = ViewKind.SONG, zoom = zoom), palette)
            assertTrue(CartPainters.forKind(ViewKind.SONG, g.pane) is CartSongPainter)
            g.pane.playback = PlaybackPosition(playing = true, order = 2, row = 3)
            for (item in listOf(0, 3, g.header + 2)) {
                g.state.songItem = item
                g.state.songField = 5
                g.draw()
            }
            assertTrue(g.canvas.rects > 500)
            assertEquals("$w x $h ${palette.id}", 0, g.canvas.others)
            assertEquals("$w x $h ${palette.id}", 0, g.canvas.outside)
        }
        // The other themes keep the original painter: it draws text through the platform.
        val classic = Grid(GbSystem.demo(), palette = Palette.SLATE)
        assertTrue(classic.canvas.others > 0)
    }

    @Test fun everySettingEveryCommandAndTheListCanBeTouchedOnEveryCanvasForEveryChip() {
        for (system in SoundSystems.ALL) for ((w, h, zoom) in displays) {
            val song = system.demo()
            val g = Grid(song, w, h, order(song, 0).also { it.zoom = zoom })
            val where = "${system.id} at ${g.pane.px.w} x ${g.pane.px.h}"
            val targets = (0 until g.header).map { HIT_SETTING + it } + (1 until FIELDS).map { HIT_CHIP + it } + HIT_LIST
            val boxes = g.boxes()
            assertEquals("$where: nothing else takes a touch", targets.toSet(), boxes.keys)
            for (id in targets) {
                val box = boxes.getValue(id)
                val wide = box[2] - box[0] + 1
                val tall = box[3] - box[1] + 1
                assertEquals("$where: target $id is whole (nothing covers part of it)", wide * tall, box[4])
                assertTrue("$where: target $id is big enough to touch ($wide x $tall)", wide >= 14 && tall >= 9)
                assertTrue("$where: target $id is above the footer", box[3] < g.pane.px.h - Cart.FOOTER)
            }
            assertTrue("$where: the list shows the song or at least four orders", g.lay.rows >= minOf(4, song.orders.size))
        }
    }

    @Test fun everyLetterTheSettingsCanShowHasAGlyph() {
        for (system in SoundSystems.ALL) for (song in listOf(system.demo(), system.blank())) {
            val texts = system.songSettings.flatMap { listOf(it.label, it.hint, it.value(song)) } + song.patterns.map { it.name } + song.title + song.artist
            for (text in texts) for (ch in text + text.uppercase()) assertTrue("${system.id}: '$ch' in \"$text\"", CartFont.has(ch))
        }
        val own = CartSongPainter.FIELD_ABOUT.toList() + CartSongPainter.LONG + CartSongPainter.SHARED + CartSongPainter.MOVE_DOWN +
            CartSongPainter.PARK_ABOUT + CartSongPainter.UNPARK_ABOUT + CartSongPainter.UNPARK_SHORT
        for (text in own) for (ch in text) assertTrue("'$ch' in \"$text\"", CartFont.has(ch))
    }

    @Test fun aTapOnASettingMovesThePointerThereAndChangesNothing() {
        val song = OpmSystem.demo()
        val g = Grid(song, state = order(song, 1))
        for (item in listOf(0, 2, 4, g.header - 1)) {
            assertTrue(g.tap(g.spot(HIT_SETTING + item)))
            assertEquals(item, g.state.songItem)
        }
        assertSame(song, g.session.song)
        assertNull(g.session.message)
        // On a setting the commands are put away: nothing where they were takes a touch.
        assertNull(g.spot(HIT_CHIP + 1))
        assertFalse(g.tap(20, g.lay.boxTop + 10))
        // The header takes no touch either.
        assertFalse(g.tap(20, 8))
    }

    @Test fun aTapOnAnOrderSelectsItAsTheOriginalDoes() {
        val song = GbSystem.demo()
        val g = Grid(song, state = ViewState(kind = ViewKind.SONG, songItem = 2, songField = 6))
        assertTrue(g.tap(g.row(3)))
        val (session, state, _) = original(song, 3, 0)
        assertEquals(state.songItem, g.state.songItem)
        assertEquals(0, g.state.songField)
        assertEquals(3, g.state.order)
        assertEquals(session.selection.order, g.session.selection.order)
        assertEquals(session.selection.context, g.session.selection.context)
        assertEquals(session.message, g.session.message)
        assertNotNull(g.session.message)
        // Below the last order the list takes the touch and selects nothing.
        assertTrue(g.tap(g.row(song.orders.size + 1)))
        assertEquals(state.songItem, g.state.songItem)
        // The heading bar is not part of the list.
        assertFalse(g.tap(CartSongLayout.NAME_X, g.lay.headTop + 4))
    }

    @Test fun everyCommandButtonDoesWhatTheOriginalChipDoes() {
        val song = GbSystem.demo().copy(parkedOrders = listOf(3))
        for ((w, h, zoom) in listOf(displays[0], displays[4])) for (order in listOf(1, 3)) for (field in 1 until FIELDS) {
            val g = Grid(song, w, h, order(song, order).also { it.zoom = zoom })
            assertTrue(g.tap(g.spot(HIT_CHIP + field)))
            val (session, state, _) = original(song, order, field)
            val what = "${ViewController.ORDER_FIELDS[field]} on order $order"
            assertEquals(what, session.song, g.session.song)
            assertEquals(what, state.songItem, g.state.songItem)
            assertEquals(what, field, g.state.songField)
            assertEquals(what, session.message, g.session.message)
            assertEquals(what, session.selection.order, g.session.selection.order)
            // Loop here on the order the song already loops to changes nothing, in either view.
            assertTrue("$what changed the song", field == 7 && order == song.loopOrder || g.session.song != song)
        }
    }

    @Test fun aDragScrollsTheListByWholeRowsAndLeavesTheCursorAlone() {
        val song = long()
        val g = Grid(song, state = order(song, 0))
        val pitch = g.lay.pitch
        val (x, y) = g.row(6)
        assertTrue(g.down(x, y))
        g.move(x, y - 4 * pitch)
        g.up(x, y - 4 * pitch)
        assertEquals("the cursor stays", g.header, g.state.songItem)
        assertTrue(g.pane.touchScrolled)
        // The list moved four orders: the first row now holds order 4.
        g.tap(g.row(0))
        assertEquals(g.header + 4, g.state.songItem)
        assertFalse(g.pane.touchScrolled)

        // A touch that barely moves is a tap.
        assertTrue(g.down(x, y))
        g.move(x, y + pitch / 2)
        g.up(x, y + pitch / 2)
        assertTrue(g.state.songItem > g.header + 4)

        // After a drag that leaves the cursor out of view, the next controller move brings it back: on the second row.
        val cursor = g.state.songItem - g.header
        g.down(x, y); g.move(x, y - 15 * pitch); g.up(x, y - 15 * pitch)
        g.pane.press(Action.DOWN)
        g.draw()
        assertEquals(cursor + 1, g.state.songItem - g.header)
        g.tap(g.row(1))
        assertEquals("the cursor's order is on the second row", cursor + 1, g.state.songItem - g.header)
        g.tap(g.row(0))
        assertEquals(cursor, g.state.songItem - g.header)
    }

    @Test fun fullShowsAnEditAndSettlesAndBasicNeverAsksForAFrame() {
        for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) {
            val song = GbSystem.demo()
            val g = Grid(song, state = order(song, 2, 4), palette = palette)
            g.now = 5_000L
            g.asked()
            assertEquals("${palette.id}: a resting screen asks for nothing", 0, g.asked())

            fun moves(what: String, act: () -> Unit) {
                act()
                val first = g.asked()
                g.now += 100L
                val during = g.asked()
                if (palette.basic) assertEquals("${palette.id}: $what", 0, first + during) else assertTrue("${palette.id}: $what", first > 0 && during > 0)
                g.now += 400L
                g.asked()
                assertEquals("${palette.id}: settled after $what", 0, g.asked())
            }
            moves("a changed tempo flashes") { g.session.setTicksPerRow(4) }
            moves("a changed order flashes") { g.session.setOrderPattern(0, 2) }
            moves("a deleted order leaves dust and its button flashes") { g.pane.press(Action.EDIT); g.pane.release(Action.EDIT) }
            moves("a new description writes itself out") { g.pane.press(Action.RIGHT) }
            moves("the playing order's number hops") { g.pane.playback = PlaybackPosition(playing = true, order = 1, row = 0) }
            // The playhead moving along a strip is not motion: each row is one frame.
            g.pane.playback = PlaybackPosition(playing = true, order = 1, row = 1)
            g.asked()
            assertEquals(0, g.asked())
        }
    }

    @Test fun aRestingScreenBuildsNothingPerFrame() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean
        assumeTrue("needs per-thread allocation counts", bean != null && bean.isThreadAllocatedMemorySupported)
        val song = long().copy(parkedOrders = listOf(1, 2))
        for ((width, height) in listOf(1024 to 768, 1920 to 1080)) for (item in listOf(0, 3, ViewState.songHeaderItems(song) + 2)) {
            val g = Grid(song, width, height, ViewState(kind = ViewKind.SONG, songItem = item, songField = 3))
            val area = Rect(0f, 0f, width.toFloat(), height.toFloat())
            g.pane.playback = PlaybackPosition(playing = true, order = 2, row = 7)
            g.now = 5_000L
            g.draw()
            repeat(300) { g.probe.draw(g.canvas, area) }
            val thread = Thread.currentThread().id
            // The least of three rounds: the JVM now and then charges a one-off few kilobytes of its own to the thread.
            var perFrame = Long.MAX_VALUE
            repeat(3) {
                val before = bean!!.getThreadAllocatedBytes(thread)
                repeat(200) { g.probe.draw(g.canvas, area) }
                perFrame = minOf(perFrame, (bean.getThreadAllocatedBytes(thread) - before) / 200)
            }
            assertTrue("$width x $height, item $item: $perFrame bytes allocated per frame", perFrame <= AllocationBudget.bytes)
        }
    }
}
