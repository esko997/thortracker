package org.thortracker.ui.cart

import org.thortracker.AllocationBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.input.Binding
import org.thortracker.input.Control
import org.thortracker.input.Keymap
import org.thortracker.input.Keys
import org.thortracker.model.Cell
import org.thortracker.model.Song
import org.thortracker.system.gb.GbSystem
import org.thortracker.system.opl3.Opl3System
import org.thortracker.ui.Align
import org.thortracker.ui.Face
import org.thortracker.ui.PaneView
import org.thortracker.ui.Palette
import org.thortracker.ui.Rect
import org.thortracker.ui.Surface
import org.thortracker.ui.cart.CartHelpPainter.Companion.CHECK_PAGE
import org.thortracker.ui.cart.CartHelpPainter.Companion.DRAG_PITCH
import org.thortracker.ui.cart.CartHelpPainter.Companion.HIT_NEXT
import org.thortracker.ui.cart.CartHelpPainter.Companion.HIT_PREVIOUS
import org.thortracker.ui.cart.CartHelpPainter.Companion.HIT_SECTION
import org.thortracker.ui.cart.CartHelpPainter.Companion.HIT_TAB
import org.thortracker.ui.cart.CartHelpPainter.Companion.PAGE_TOP
import org.thortracker.ui.cart.CartHelpPainter.Companion.VIEW_TOP
import org.thortracker.ui.cart.CartHelpPainter.Companion.VIEW_X

/**
 * The Cartridge Help view's layout, touch and motion. Touches go through the pane, in physical pixels, as a frontend
 * sends them: that covers the registry, the canvas mapping and the painter together. A second painter on the same
 * pane (the probe) lays out exactly as the pane's own and tells the test where things are.
 */
class CartHelpPainterTest {
    /** Counts what reaches the platform, and keeps where: the Cartridge look may only fill rectangles. */
    private class Canvas : Surface {
        var rects = 0
        var others = 0
        var left = Float.MAX_VALUE
        var top = Float.MAX_VALUE
        var right = -Float.MAX_VALUE
        var bottom = -Float.MAX_VALUE
        var errors = 0
        fun clear() { rects = 0; errors = 0; left = Float.MAX_VALUE; top = Float.MAX_VALUE; right = -Float.MAX_VALUE; bottom = -Float.MAX_VALUE }
        override fun fillRect(l: Float, t: Float, r: Float, b: Float, color: Int) {
            rects++
            left = minOf(left, l); top = minOf(top, t); right = maxOf(right, r); bottom = maxOf(bottom, b)
            if (color == Cart.ERROR) errors++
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

    private class Book(
        song: Song, val width: Int, val height: Int,
        val state: ViewState = ViewState(kind = ViewKind.HELP), palette: Palette = Palette.CARTRIDGE, keymap: Keymap = Keymap.DEFAULT,
    ) {
        var now = 0L
        var frames = 0
        val canvas = Canvas()
        val session = EditorSession(song)
        val pane = PaneView(session, state, 1f, canvas, { now }, { frames++ }).also { it.palette = palette; it.keymap = keymap; it.controllerFocused = true }
        val probe = CartHelpPainter(pane)
        val page get() = probe.page
        val px get() = pane.px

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

        fun down(x: Int, y: Int): Boolean = pane.touchDown(px.px(x) + 1f, px.py(y) + 1f)
        fun move(x: Int, y: Int) = pane.touchMove(px.px(x) + 1f, px.py(y) + 1f)
        fun up(x: Int, y: Int) { pane.touchUp(px.px(x) + 1f, px.py(y) + 1f); draw() }

        fun tap(at: Pair<Int, Int>?) {
            assertTrue(down(at!!.first, at.second))
            up(at.first, at.second)
        }

        /** A canvas pixel whose touch target is [id]: the middle one in reading order, or null when it is not drawn. */
        fun spot(id: Int): Pair<Int, Int>? {
            val found = ArrayList<Pair<Int, Int>>()
            for (y in 0 until px.h) for (x in 0 until px.w) if (probe.targetAt(x, y) == id) found += x to y
            return found.getOrNull(found.size / 2)
        }

        /** A pixel of the sheet's text area, where a drag scrolls. */
        val body: Pair<Int, Int> get() = VIEW_X + 40 to VIEW_TOP + 30
    }

    private fun troubled(): Song = EditorSession(GbSystem.demo()).also {
        it.setCell(0, 3, 2, Cell(46, 3, 1, 0x10))
        it.setCell(0, 0, 3, Cell(40, 1, 7, 0x20))
    }.song

    @Test fun helpHasACartridgePainterThatOnlyFillsRectangles() {
        for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) for (page in ViewController.HELP_PAGES.indices) {
            val b = Book(GbSystem.demo(), 1920, 1080, ViewState(kind = ViewKind.HELP, helpPage = page), palette)
            assertTrue(CartPainters.forKind(ViewKind.HELP, b.pane) is CartHelpPainter)
            assertTrue(b.canvas.rects > 500)
            assertEquals(0, b.canvas.others)
        }
        // The other themes keep the original painter: it draws text through the platform.
        val classic = Book(GbSystem.demo(), 1920, 1080, palette = Palette.SLATE)
        assertTrue(classic.canvas.others > 0)
    }

    @Test fun everyCanvasShowsTheHeaderTheFourTabsAndAReadablePage() {
        for ((size, canvas) in SIZES) for (song in listOf(GbSystem.demo(), Opl3System.demo(), troubled())) for (page in ViewController.HELP_PAGES.indices) {
            val (width, height, zoom) = size
            val b = Book(song, width, height, ViewState(kind = ViewKind.HELP, helpPage = page).also { it.zoom = zoom })
            val where = "${canvas.first}x${canvas.second} page $page"
            assertEquals(where, canvas, b.px.w to b.px.h)
            // Everything is drawn inside the canvas, and nothing but the footer below the sheet.
            b.canvas.clear()
            b.probe.draw(b.canvas, Rect(0f, 0f, width.toFloat(), height.toFloat()))
            assertTrue(where, b.canvas.left >= b.px.px(0) && b.canvas.right <= b.px.px(b.px.w))
            assertTrue(where, b.canvas.top >= b.px.py(0) && b.canvas.bottom <= b.px.py(b.px.h - Cart.FOOTER))
            // The four tabs side by side in page order, each a target, with the page-turning buttons at their ends.
            var right = -1
            for (i in ViewController.HELP_PAGES.indices) {
                val spot = b.spot(HIT_TAB + i)
                assertNotNull("$where: tab $i", spot)
                assertTrue(where, spot!!.first > right && spot.second in Cart.HEADER until PAGE_TOP + 2)
                right = spot.first
            }
            assertTrue(where, b.spot(HIT_PREVIOUS)!!.first < b.spot(HIT_TAB)!!.first)
            assertTrue(where, b.spot(HIT_NEXT)!!.first in (right + 1) until b.px.w)
            // The sheet shows at least 18 rows of text, at least 30 letters wide beside the keys.
            assertTrue("$where: ${b.probe.viewRows}", b.probe.viewRows >= 160)
            assertTrue(where, b.page.width - b.page.textX >= 30 * CartFont.ADVANCE)
            for (i in 0 until b.page.lines) assertTrue("$where line $i", b.page.right(i) < b.page.width)
            // The section list is only where there is room for it and something to list.
            val sections = b.spot(HIT_SECTION) != null
            assertEquals(where, b.px.w >= CartHelpPainter.RAIL_FROM && b.page.sections.size >= 2, sections)
            if (sections) for (i in b.page.sections.indices) assertNotNull("$where: section $i", b.spot(HIT_SECTION + i))
            // A scroll past the end stops where the page's last line is at the bottom of the sheet.
            b.state.scroll = 9_999
            b.draw()
            assertEquals(where, b.page.maxScroll(b.probe.viewRows), b.state.scroll)
            assertEquals(where, b.page.lines - 1, b.page.lastVisible(b.state.scroll, b.probe.viewRows))
            b.state.scroll = -5
            b.draw()
            assertEquals(0, b.state.scroll)
        }
    }

    @Test fun aPaneSmallerThanAnyCanvasStillDrawsAndTakesTouches() {
        // Half a small display: narrower than any canvas the view is designed for. Nothing may fail or leave the pane.
        for ((width, height) in listOf(300 to 240, 200 to 160, 96 to 64)) for (page in ViewController.HELP_PAGES.indices) {
            val b = Book(troubled(), width, height, ViewState(kind = ViewKind.HELP, helpPage = page, scroll = 7), keymap = REBOUND)
            b.canvas.clear()
            b.probe.draw(b.canvas, Rect(0f, 0f, width.toFloat(), height.toFloat()))
            assertTrue(b.canvas.rects > 0)
            assertTrue(b.down(width / 2, height / 2))
            b.move(width / 2, 0)
            b.up(width / 2, 0)
        }
    }

    @Test fun aTapOnATabShowsThatPageFromItsTop() {
        for ((size, _) in SIZES) {
            val b = Book(GbSystem.demo(), size.first, size.second, ViewState(kind = ViewKind.HELP).also { it.zoom = size.third })
            for (i in listOf(2, 0, 3, 1, 1)) {
                b.state.scroll = 6
                b.draw()
                b.tap(b.spot(HIT_TAB + i))
                assertEquals(i, b.state.helpPage)
                assertEquals(0, b.state.scroll)
            }
        }
    }

    @Test fun aPressThatLeavesItsTabDoesNothingAndNeverScrolls() {
        val b = Book(GbSystem.demo(), 1024, 768, ViewState(kind = ViewKind.HELP, scroll = 9))
        val from = b.spot(HIT_TAB + 2)!!
        val other = b.spot(HIT_TAB + 3)!!
        assertTrue(b.down(from.first, from.second))
        b.move(from.first, from.second + 120)
        assertEquals(9, b.state.scroll)
        b.up(other.first, other.second)
        assertEquals(0, b.state.helpPage)
        assertEquals(9, b.state.scroll)
        // Released on the sheet: still nothing.
        assertTrue(b.down(from.first, from.second))
        b.up(b.body.first, b.body.second)
        assertEquals(0, b.state.helpPage)
        // A cancelled press is forgotten.
        assertTrue(b.down(from.first, from.second))
        b.pane.touchCancel()
        b.draw()
        assertEquals(0, b.state.helpPage)
    }

    @Test fun theCapsAtTheEndsOfTheTabsTurnThePageAsTheirButtonsDo() {
        val b = Book(GbSystem.demo(), 1280, 800, ViewState(kind = ViewKind.HELP, scroll = 4))
        val twin = Book(GbSystem.demo(), 1280, 800, ViewState(kind = ViewKind.HELP, scroll = 4))
        for (id in listOf(HIT_NEXT, HIT_NEXT, HIT_NEXT, HIT_NEXT, HIT_PREVIOUS, HIT_PREVIOUS, HIT_NEXT)) {
            b.tap(b.spot(id))
            twin.pane.press(if (id == HIT_NEXT) Action.NEXT_CHANNEL else Action.PREV_CHANNEL)
            twin.draw()
            assertEquals(twin.state.helpPage, b.state.helpPage)
            assertEquals(twin.state.scroll, b.state.scroll)
        }
        assertEquals(3, b.state.helpPage)
        assertEquals(0, b.state.scroll)
    }

    @Test fun aDragScrollsByWholeLinesAndATouchThatStaysPutDoesNot() {
        val b = Book(GbSystem.demo(), 1024, 768)
        val (x, y) = b.body
        // The sheet takes the touch wherever it lands, as the original does.
        assertTrue(b.down(x, y))
        b.move(x, y - DRAG_PITCH / 2)
        assertEquals(0, b.state.scroll)
        b.move(x, y - 3 * DRAG_PITCH)
        assertEquals(3, b.state.scroll)
        b.move(x + 30, y - 7 * DRAG_PITCH - 4)
        assertEquals(7, b.state.scroll)
        // Once it is a drag it stays one, back to where it began and beyond: never above the top.
        b.move(x, y)
        assertEquals(0, b.state.scroll)
        b.move(x, y + 60)
        assertEquals(0, b.state.scroll)
        b.move(x, y - 5 * DRAG_PITCH)
        b.up(x, y - 5 * DRAG_PITCH)
        assertEquals(5, b.state.scroll)
        assertEquals(0, b.state.helpPage)
        // A drag far past the end is held at the end by the next frame.
        assertTrue(b.down(x, y))
        b.move(x, y - 190)
        b.up(x, y - 190)
        assertTrue(b.down(x, y))
        repeat(40) { b.move(x, y - 190); b.draw() }
        b.up(x, y - 190)
        assertTrue(b.state.scroll <= b.page.maxScroll(b.probe.viewRows))
        // A tap on the sheet changes nothing.
        b.state.scroll = 12
        b.draw()
        b.tap(b.body)
        assertEquals(12, b.state.scroll)
        assertEquals(0, b.state.helpPage)
    }

    @Test fun theControllerScrollsAndTurnsPagesAsBefore() {
        val b = Book(GbSystem.demo(), 1024, 768)
        b.pane.press(Action.DOWN)
        b.draw()
        assertEquals(3, b.state.scroll)
        b.pane.press(Action.UP)
        b.pane.press(Action.UP)
        b.draw()
        assertEquals(0, b.state.scroll)
        b.pane.press(Action.DOWN)
        b.pane.press(Action.RIGHT)
        b.draw()
        assertEquals(1, b.state.helpPage)
        assertEquals(0, b.state.scroll)
        b.pane.press(Action.LEFT)
        b.pane.press(Action.LEFT)
        b.draw()
        assertEquals(3, b.state.helpPage)
        // The footer still names the buttons: the pane draws the controller's hints for this view.
        assertEquals(listOf("↑↓", "←→", "A"), b.pane.currentHints().map { it.keys })
    }

    @Test fun theHeaderNamesTheChordsThatLeaveHelpOnThisDisplay() {
        // The Brick has room for two, the Deck for three, and the Deck at the smaller text size for all six.
        val brick = Book(GbSystem.demo(), 1024, 768)
        assertEquals("[R2+↑] PATTERN [R2+A] SONG", brick.probe.wayOut)
        assertEquals("[R2+↑] PATTERN [R2+A] SONG [R2+B] INSTRUMENT", Book(GbSystem.demo(), 1280, 800).probe.wayOut)
        val small = Book(GbSystem.demo(), 1280, 800, ViewState(kind = ViewKind.HELP).also { it.zoom = PaneZoom.SMALL })
        assertEquals("[R2+↑] PATTERN [R2+A] SONG [R2+B] INSTRUMENT [R2+X] SKETCH [R2+Y] KEYBOARD [R2+→] WAVE", small.probe.wayOut)
        // Only views the song's system has are offered: the OPL3 has no Wave view.
        val opl = Book(Opl3System.demo(), 1280, 800, ViewState(kind = ViewKind.HELP).also { it.zoom = PaneZoom.SMALL })
        assertFalse(opl.probe.wayOut, "WAVE" in opl.probe.wayOut)
        // A Help page on the display without the controller is replaced by the other-display chords.
        brick.pane.controllerFocused = false
        brick.draw()
        assertEquals("[L2+R2+↑] PATTERN [L2+R2+A] SONG", brick.probe.wayOut)
        brick.pane.controllerFocused = true
        brick.draw()
        assertEquals("[R2+↑] PATTERN [R2+A] SONG", brick.probe.wayOut)
        // A rebound chord is named as it is bound now; with none bound there is nothing to name.
        brick.pane.keymap = Keymap.DEFAULT.with(Control.SHOW_PATTERN, Binding(Keys.BUTTON_START, setOf(Keys.BUTTON_SELECT))).with(Control.TOOLBAR, null)
        brick.draw()
        assertEquals("[SEL+START] PATTERN [R2+A] SONG", brick.probe.wayOut)
        brick.pane.keymap = REBOUND
        brick.draw()
        assertEquals("", brick.probe.wayOut)
    }

    @Test fun aSectionInTheListJumpsToItsHeading() {
        val b = Book(GbSystem.demo(), 1280, 800, ViewState(kind = ViewKind.HELP).also { it.zoom = PaneZoom.SMALL })
        assertEquals(640, b.px.w)
        for (section in listOf(3, 1, 0, 2)) {
            b.tap(b.spot(HIT_SECTION + section))
            assertEquals(b.page.sectionLine(section), b.state.scroll)
            assertEquals(section, b.page.sectionOf(b.state.scroll))
        }
        // A section too near the end to reach the top of the sheet: the jump stops at the end of the page.
        val last = b.page.sections.size - 1
        b.tap(b.spot(HIT_SECTION + last))
        assertEquals(minOf(b.page.sectionLine(last), b.page.maxScroll(b.probe.viewRows)), b.state.scroll)
        // The Effects page has no sections, so it has no list and its lines may use the room.
        b.tap(b.spot(HIT_TAB + 1))
        assertNull(b.spot(HIT_SECTION))
    }

    @Test fun thePageFollowsTheSongAndTheBindings() {
        val b = Book(GbSystem.demo(), 1024, 768, ViewState(kind = ViewKind.HELP, helpPage = CHECK_PAGE))
        val clean = b.page.lines
        b.session.setCell(0, 3, 2, Cell(46, 3, 1, 0x10))
        b.draw()
        assertTrue("a problem adds lines to the Song check", b.page.lines > clean)
        assertTrue(b.page.words(0).startsWith("FIX THESE"))
        b.canvas.clear()
        b.pane.draw(1024, 768)
        assertTrue("the problem and its count are drawn in the error colour", b.canvas.errors > 20)
        b.session.undo()
        b.draw()
        assertEquals(clean, b.page.lines)
        b.canvas.clear()
        b.pane.draw(1024, 768)
        assertEquals(0, b.canvas.errors)

        // New bindings: the keys in the page change with them.
        b.state.helpPage = 0
        b.draw()
        assertTrue(b.page.words(2), b.page.words(2).startsWith("[A] HOLD+ [✛] Change the value"))
        b.pane.keymap = Keymap.DEFAULT.with(Control.EDIT, Binding(Keys.BUTTON_Y)).with(Control.MARK, Binding(Keys.BUTTON_A))
        b.draw()
        assertTrue(b.page.words(2), b.page.words(2).startsWith("[Y] HOLD+ [✛] Change the value"))
        // With no view chord bound the header has no way out to draw, and the tabs keep their four targets.
        b.pane.keymap = REBOUND
        b.draw()
        for (i in ViewController.HELP_PAGES.indices) assertNotNull(b.spot(HIT_TAB + i))
        assertTrue(b.page.words(b.page.lines - 1).isNotEmpty())
    }

    @Test fun fullAnimatesAScrollAndATurnedPageAndSettlesAndBasicNeverAsksForAFrame() {
        for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) {
            val b = Book(GbSystem.demo(), 1024, 768, palette = palette)
            b.now = 5_000L
            b.asked()
            assertEquals("${palette.id}: a resting page asks for nothing", 0, b.asked())

            // A scroll: the page slides to its place for a tenth of a second in Full.
            b.pane.press(Action.DOWN)
            val first = b.asked()
            b.now += 40L
            val during = b.asked()
            if (palette.basic) assertEquals(0, first + during) else assertTrue(first > 0 && during > 0)
            b.now += 400L
            b.asked()
            assertEquals("${palette.id}: settled after the scroll", 0, b.asked())

            // A turned page: its tab steps up and the page draws itself in.
            b.pane.press(Action.RIGHT)
            val turned = b.asked()
            b.now += 60L
            val turning = b.asked()
            if (palette.basic) assertEquals(0, turned + turning) else assertTrue(turned > 0 && turning > 0)
            b.now += 400L
            b.asked()
            assertEquals("${palette.id}: settled after the turn", 0, b.asked())

            // A drag is the finger's own motion: the page keeps up without a slide of its own.
            val (x, y) = b.body
            assertTrue(b.down(x, y))
            b.move(x, y - 60)
            b.asked()
            assertEquals("${palette.id}: a dragged page is where the finger put it", 0, b.asked())
            b.up(x, y - 60)
            b.asked()
            assertEquals(0, b.asked())
        }
    }

    @Test fun fullAndBasicAreTheSamePixelsAtRest() {
        // What is filled, in order, must match exactly once Full has settled.
        class Trace : Surface {
            val out = ArrayList<Float>()
            override fun fillRect(l: Float, t: Float, r: Float, b: Float, color: Int) { out += l; out += t; out += r; out += b; out += color.toFloat() }
            override fun fillRound(l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) {}
            override fun strokeRect(l: Float, t: Float, r: Float, b: Float, color: Int, width: Float, radius: Float) {}
            override fun line(x0: Float, y0: Float, x1: Float, y1: Float, color: Int, width: Float) {}
            override fun fillCircle(cx: Float, cy: Float, radius: Float, color: Int) {}
            override fun strokeCircle(cx: Float, cy: Float, radius: Float, color: Int, width: Float) {}
            override fun polyline(xs: FloatArray, ys: FloatArray, count: Int, color: Int, width: Float) {}
            override fun text(s: String, x: Float, top: Float, h: Float, color: Int, face: Face, bold: Boolean, size: Float, align: Align) {}
            override fun textWidth(s: String, face: Face, bold: Boolean, size: Float) = 0f
        }
        fun settled(palette: Palette): List<Float> {
            val trace = Trace()
            var now = 0L
            val pane = PaneView(EditorSession(GbSystem.demo()), ViewState(kind = ViewKind.HELP), 1f, trace, { now }, {}).also { it.palette = palette }
            pane.draw(1024, 768)
            pane.press(Action.DOWN)
            pane.press(Action.RIGHT)
            pane.press(Action.DOWN)
            pane.draw(1024, 768)
            // An even number of blink periods later, so a blinking part would show its resting frame.
            now += 8_000L
            trace.out.clear()
            pane.draw(1024, 768)
            return trace.out.toList()
        }
        assertEquals(settled(Palette.CARTRIDGE_BASIC), settled(Palette.CARTRIDGE))
    }

    @Test fun aRestingPageBuildsNothingPerFrame() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean
        assumeTrue("needs per-thread allocation counts", bean != null && bean.isThreadAllocatedMemorySupported)
        val heavy = ArrayList<String>()
        for ((width, height, zoom) in listOf(Triple(1024, 768, PaneZoom.NORMAL), Triple(1920, 1080, PaneZoom.NORMAL), Triple(1280, 800, PaneZoom.SMALL))) {
            for (page in ViewController.HELP_PAGES.indices) {
                val b = Book(troubled(), width, height, ViewState(kind = ViewKind.HELP, helpPage = page, scroll = 5).also { it.zoom = zoom })
                val area = Rect(0f, 0f, width.toFloat(), height.toFloat())
                b.now = 5_000L
                b.draw()
                repeat(300) { b.probe.draw(b.canvas, area) }
                val thread = Thread.currentThread().id
                // The least of three rounds: the JVM now and then charges a one-off few kilobytes of its own to the thread.
                var perFrame = Long.MAX_VALUE
                repeat(3) {
                    val before = bean!!.getThreadAllocatedBytes(thread)
                    repeat(200) { b.probe.draw(b.canvas, area) }
                    perFrame = minOf(perFrame, (bean.getThreadAllocatedBytes(thread) - before) / 200)
                }
                if (perFrame > AllocationBudget.bytes) heavy += "$width x $height page $page: $perFrame bytes allocated per frame"
            }
        }
        assertTrue(heavy.joinToString("; "), heavy.isEmpty())
    }

    private companion object {
        /** Each device's pane in physical pixels with its zoom, and the canvas it must become. */
        val SIZES = listOf(
            Triple(1024, 768, PaneZoom.NORMAL) to (341 to 256),
            Triple(1280, 800, PaneZoom.NORMAL) to (426 to 266),
            Triple(1920, 1080, PaneZoom.NORMAL) to (480 to 270),
            Triple(1240, 1080, PaneZoom.NORMAL) to (413 to 360),
            Triple(1280, 800, PaneZoom.SMALL) to (640 to 400),
            Triple(640, 480, PaneZoom.NORMAL) to (320 to 240),
        )

        /** Page-turning buttons made chords with long names, and no view chord bound. */
        val REBOUND: Keymap = Control.entries.filter { it.shows != null }.fold(
            Keymap.DEFAULT
                .with(Control.PREV_CHANNEL, Binding(Keys.BUTTON_L1, setOf(Keys.BUTTON_SELECT)))
                .with(Control.NEXT_CHANNEL, Binding(Keys.BUTTON_R1, setOf(Keys.BUTTON_SELECT))),
        ) { map, control -> map.with(control, null) }
    }
}
