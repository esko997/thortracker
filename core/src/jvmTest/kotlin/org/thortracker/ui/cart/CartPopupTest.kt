package org.thortracker.ui.cart

import org.thortracker.AllocationBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.editor.PaneZoom
import org.thortracker.input.Control
import org.thortracker.input.Keys
import org.thortracker.ui.Align
import org.thortracker.ui.DrawnPopup
import org.thortracker.ui.Face
import org.thortracker.ui.Ink
import org.thortracker.ui.Palette
import org.thortracker.ui.PopupItem
import org.thortracker.ui.PopupSpec
import org.thortracker.ui.PopupText
import org.thortracker.ui.Popups
import org.thortracker.ui.RasterSurface
import org.thortracker.ui.Surface

class CartPopupTest {
    /** Counts what reaches the surface and checks it: rectangles only, inside the window, on the canvas's pixels. */
    private class Counting(val width: Int, val height: Int) : Surface {
        var rects = 0
        var other = 0
        var outside = 0
        var ragged = 0
        var scale = 1
        var originX = 0f
        var originY = 0f
        var blits = 0
        override val blitsPixels: Boolean get() = true
        override fun blitPixels(argb: IntArray, width: Int, height: Int, left: Float, top: Float, scale: Int) { blits++ }
        override fun fillRect(l: Float, t: Float, r: Float, b: Float, color: Int) {
            rects++
            if (l < 0f || t < 0f || r > width || b > height) outside++
            if (l == 0f && t == 0f && r == width.toFloat() && b == height.toFloat()) return // the scrim, over the margins too
            if ((l - originX) % scale != 0f || (t - originY) % scale != 0f || (r - originX) % scale != 0f || (b - originY) % scale != 0f) ragged++
        }
        override fun fillRound(l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) { other++ }
        override fun strokeRect(l: Float, t: Float, r: Float, b: Float, color: Int, width: Float, radius: Float) { other++ }
        override fun line(x0: Float, y0: Float, x1: Float, y1: Float, color: Int, width: Float) { other++ }
        override fun fillCircle(cx: Float, cy: Float, radius: Float, color: Int) { other++ }
        override fun strokeCircle(cx: Float, cy: Float, radius: Float, color: Int, width: Float) { other++ }
        override fun polyline(xs: FloatArray, ys: FloatArray, count: Int, color: Int, width: Float) { other++ }
        override fun text(s: String, x: Float, top: Float, h: Float, color: Int, face: Face, bold: Boolean, size: Float, align: Align) { other++ }
        override fun textWidth(s: String, face: Face, bold: Boolean, size: Float) = s.length * size / 2
    }

    /** A surface that takes the canvas as one image and, like Android's, has only one image to its name. */
    private class BlitSurface(val inner: RasterSurface) : Surface by inner {
        var blits = 0
        override val blitsPixels: Boolean get() = true
        override fun blitPixels(argb: IntArray, width: Int, height: Int, left: Float, top: Float, scale: Int) {
            blits++
            for (y in 0 until height) for (x in 0 until width) {
                val colour = argb[y * width + x]
                if (colour ushr 24 != 0) inner.fillRect(left + x * scale, top + y * scale, left + (x + 1) * scale, top + (y + 1) * scale, colour)
            }
        }
    }

    private fun rig(width: Int = 1024, height: Int = 768, palette: Palette = Palette.CARTRIDGE, surface: Surface = RasterSurface(width, height),
                    zoom: PaneZoom = PaneZoom.NORMAL) =
        CartPopupRig(width, height, palette, surface = surface).also { if (palette.cartridge) it.cart.zoom = zoom }

    private fun rig(size: Size, surface: Surface = RasterSurface(size.width, size.height)) = rig(size.width, size.height, surface = surface, zoom = size.zoom)

    /** A window and the canvas the popup lays over it. 640 by 400 needs the smaller scale step, which no host passes yet. */
    private class Size(val width: Int, val height: Int, val canvas: String, val zoom: PaneZoom = PaneZoom.NORMAL) {
        fun px() = Px(RasterSurface(1, 1)).also { it.begin(width, height, zoom, full = false, nowMs = 0, compactHeight = true) }
    }

    /** The colour of canvas pixel ([x], [y]) in the picture the rig drew. */
    private fun CartPopupRig.pixel(x: Int, y: Int): Int {
        val p = Px(RasterSurface(1, 1)).also { it.begin(width, height, cart.zoom, full = false, nowMs = 0, compactHeight = true) }
        return (surface as RasterSurface).image.getRGB(p.px(x).toInt() + p.k / 2, p.py(y).toInt() + p.k / 2)
    }

    /** The colour of the pointer on canvas row [y]: it steps a pixel sideways with the blink. */
    private fun CartPopupRig.pointer(y: Int): Int {
        val l = cart.layout
        for (x in l.x + 6..l.x + 8) pixel(x, y).let { if (it != Cart.DEEP && it != Cart.DUSK) return it }
        return 0
    }

    private fun CartPopupRig.pixels(): IntArray = (surface as RasterSurface).image.let { it.getRGB(0, 0, width, height, null, 0, width) }

    /** How many canvas pixels of [colour] row [y] of the window has between its side borders. */
    private fun CartPopupRig.count(y: Int, colour: Int): Int {
        val l = cart.layout
        return (l.x + 2 until l.x + l.w - 2).count { pixel(it, y) == colour }
    }

    private val sizes = listOf(Size(1024, 768, "341x256"), Size(1280, 800, "426x266"), Size(1920, 1080, "480x270"),
        Size(1240, 1080, "413x360"), Size(1280, 800, "640x400", PaneZoom.SMALL))

    // ---- layout -----------------------------------------------------------------------------------------------

    @Test fun everyMenuFitsEveryCanvasWithItsPlateBodyAndHints() {
        val menus = listOf<Pair<String, (CartPopupRig) -> Unit>>(
            "app" to { it.menus.appMenu() },
            "controls" to { it.menus.showControls() },
            "capture" to { it.menus.captureBinding(Control.UNDO) },
            "files" to { it.menus.appMenu(); it.choose("Files") },
            "rename" to { it.menus.appMenu(); it.choose("Files"); it.choose("Rename song") },
            "confirm" to { it.menus.confirmReplace { } },
            "about" to { it.menus.about() },
        )
        for (size in sizes + Size(640, 456, "320x228")) for ((name, open) in menus) {
            val canvas = size.canvas
            val r = rig(size)
            open(r)
            r.settle()
            val what = "$name on $canvas"
            val l = r.cart.layout
            val p = size.px()
            assertEquals(what, canvas, "${p.w}x${p.h}")
            assertTrue("$what: sides", l.x >= CartPopupLayout.MARGIN && l.x + l.w <= p.w - CartPopupLayout.MARGIN)
            assertTrue("$what: top and bottom", l.plateY >= CartPopupLayout.MARGIN - 1 && l.y + l.h <= p.h - CartPopupLayout.MARGIN + 1)
            assertTrue("$what: centred", kotlin.math.abs((l.x * 2 + l.w) - p.w) <= 1)
            assertEquals("$what: plate stands on the top edge", l.y - CartPopupLayout.PLATE_RISE, l.plateY)
            assertTrue("$what: plate inside the window's width", l.plateX > l.x && l.plateX + l.plateW < l.x + l.w)
            assertTrue("$what: a title", l.title.isNotEmpty())
            assertEquals("$what: body under the plate", l.plateY + CartPopupLayout.PLATE_H + 3, l.bodyTop)
            assertEquals("$what: hints under the body", l.bodyTop + l.bodyH, l.hintsTop)
            assertEquals("$what: frame closes under the hints", l.hintsTop + 3 + l.hintRows * CartPopupLayout.HINT_ROW + 2, l.y + l.h)
            assertTrue("$what: at least five rows of body", l.bodyH >= minOf(l.contentH, 5 * CartPopupLayout.ROW))
            // No hint is lost, and none runs past the window or into "more".
            for (i in 0 until l.hints) {
                assertTrue("$what: hint ${l.hintText(i)} placed", l.hintY(i) >= 0)
                val end = l.hintX(i) + p.capWidth(l.hintKeys(i)) + CartPopupLayout.HINT_SPACE + p.textWidth(l.hintText(i))
                val limit = l.x + l.w - CartPopupLayout.HINT_X - if (l.hintY(i) == 0 && l.scrollMax > 0) CartPopupLayout.MORE_W else 0
                assertTrue("$what: hint ${l.hintText(i)} ends at $end, limit $limit", end <= limit)
            }
            // Rows keep their order and never overlap.
            for (e in 1 until l.count) assertEquals("$what: entry $e follows", l.top(e - 1) + l.height(e - 1), l.top(e))
            if (name == "app") assertEquals("$what: the app menu scrolls only where it must", canvas != "640x400" && canvas != "413x360", l.scrollMax > 0)
        }
    }

    @Test fun theBrickShowsSixteenRowsOfALongMenuAndTallerCanvasesMore() {
        val rows = sizes.map { size ->
            val r = rig(size)
            r.menus.showControls(); r.settle()
            r.cart.layout.bodyH / CartPopupLayout.ROW
        }
        assertEquals(listOf(16, 16, 17, 24, 27), rows)
    }

    @Test fun extraWidthGoesToLongLabelsAndToAMessagesMeasure() {
        fun labelOf(size: Size): String {
            val r = rig(size)
            r.menus.showControls(); r.settle()
            val spec = requireNotNull(r.popups.top)
            return r.cart.layout.label(spec.items.indexOfFirst { it.label?.startsWith("Octave down") == true })
        }
        assertTrue(labelOf(sizes[0]).endsWith("…"))
        assertFalse(labelOf(sizes[4]).endsWith("…"))
        // Text set in lines (a report, a Scala file) gets up to 72 columns; a few sentences are balanced to 44.
        val report = (0 until 30).joinToString("\n") { "lane $it: " + "mapped as ".repeat(7).take(62).trimEnd() }
        fun lines(size: Size, message: String): Int {
            val r = rig(size)
            r.popups.show(PopupSpec("Report", message = message, items = listOf(PopupItem.dismiss())), 0)
            r.settle()
            return r.cart.layout.message.size
        }
        assertEquals(60, lines(sizes[0], report))
        assertEquals(30, lines(sizes[4], report))
        val sentence = "The current song will replace the single previous-project recovery backup. Save it to a project file if you want to keep it permanently."
        val r = rig(sizes[4])
        r.popups.show(PopupSpec("Replace?", message = sentence, items = listOf(PopupItem.dismiss())), 0)
        r.settle()
        assertEquals(4, r.cart.layout.message.size)
        assertTrue(r.cart.layout.w < 300)
    }

    @Test fun aCanvasTooSmallToDesignForStillDrawsWithoutFailing() {
        for ((width, height) in listOf(200 to 150, 64 to 48, 320 to 20, 20 to 240, 1 to 1)) {
            val r = rig(width, height)
            r.menus.showControls(); r.settle()
            r.popups.handleKey(Keys.DPAD_DOWN, true, 0); r.popups.handleKey(Keys.BUTTON_R1, true, 0); r.frame()
            r.menus.captureBinding(Control.UNDO); r.frame()
            r.popups.closeAll()
            r.menus.appMenu(); r.choose("Files"); r.choose("Rename song"); r.popups.choose(0); r.popup.type("x"); r.frame()
            r.popup.hit(1f, 1f)
        }
    }

    @Test fun onlyRectanglesReachTheSurfaceInsideTheWindowAndOnWholeCanvasPixels() {
        for (size in sizes) {
            val canvas = size.canvas
            val surface = Counting(size.width, size.height)
            val r = rig(size, surface)
            val p = size.px()
            surface.scale = p.k; surface.originX = p.px(0); surface.originY = p.py(0)
            for (open in listOf<(CartPopupRig) -> Unit>({ it.menus.appMenu() }, { it.menus.showControls() },
                { it.menus.appMenu(); it.choose("Files"); it.choose("Rename song"); it.popups.choose(0) })) {
                r.popups.closeAll()
                open(r)
                surface.rects = 0; surface.other = 0; surface.outside = 0; surface.ragged = 0
                repeat(12) { r.now += 16; r.popupFrame() }
                assertTrue("$canvas draws", surface.rects > 100)
                assertEquals("$canvas: only rectangles", 0, surface.other)
                assertEquals("$canvas: nothing outside the window", 0, surface.outside)
                assertEquals("$canvas: whole canvas pixels", 0, surface.ragged)
                assertEquals("$canvas: never an image of its own", 0, surface.blits)
            }
        }
    }

    // ---- what the original popup's tests pin ------------------------------------------------------------------

    @Test fun longSourcesOpenAtBeginningAndControllerPagesWithoutSnappingBackToActions() {
        val r = rig(640, 480)
        r.popups.show(PopupSpec("Source", message = (0 until 100).joinToString("\n") { "Line $it" },
            items = listOf(PopupItem("First action") {}, PopupItem("End action") {})), 0)
        fun lines(): List<String> {
            r.now += 16; r.frame()
            return (r.cart.firstLine until r.cart.lastLine).map { r.cart.layout.message.line(it) }
        }
        fun rowShown(entry: Int): Boolean {
            val l = r.cart.layout
            return l.top(entry) >= r.cart.scrolled && l.top(entry) + l.height(entry) <= r.cart.scrolled + l.bodyH
        }
        val opened = lines()
        assertTrue(opened.contains("Line 0"))
        assertFalse(rowShown(0))
        r.popups.handleKey(Keys.BUTTON_R1, true, 0)
        val paged = lines()
        assertTrue(paged.isNotEmpty())
        assertFalse(paged.contains("Line 0"))
        assertEquals(paged, lines())
        assertEquals("a page keeps the last two lines of the one before in view", opened.takeLast(2), paged.take(2))
        r.popups.handleKey(Keys.BUTTON_L1, true, 0)
        assertTrue(lines().contains("Line 0"))
        r.popups.handleKey(Keys.DPAD_DOWN, true, 0)
        lines()
        assertTrue(rowShown(1))
        r.popups.handleKey(Keys.BUTTON_L1, true, 0)
        val beforeActions = lines()
        assertTrue(beforeActions.isNotEmpty())
        assertEquals(beforeActions, lines())
        assertFalse(rowShown(1))
    }

    @Test fun unbrokenSourceTokensWrapWithoutLosingCharacters() {
        val r = rig(250, 1000)
        val token = "Q".repeat(180)
        r.popups.show(PopupSpec("Source", message = token, items = listOf(PopupItem.dismiss())), 0)
        r.frame()
        val wrap = r.cart.layout.message
        assertTrue(wrap.size > 1)
        assertEquals(token, (0 until wrap.size).joinToString("") { wrap.line(it) })
        assertEquals("all of it is on screen", wrap.size, r.cart.lastLine - r.cart.firstLine)
    }

    @Test fun popupsDoNotFollowAPanesZoomAndASpecStaysOpenThroughEveryTheme() {
        val a = rig(1280, 800)
        val b = CartPopupRig(1280, 800, Palette.CARTRIDGE, paneZoom = PaneZoom.SMALL)
        for (r in listOf(a, b)) { r.menus.showControls(); r.settle() }
        assertEquals(a.cart.layout.w, b.cart.layout.w)
        assertEquals(a.cart.layout.h, b.cart.layout.h)
        // The picture differs only where the pane behind shows through.
        val l = a.cart.layout
        for (y in l.y until l.y + l.h step 3) for (x in l.x until l.x + l.w step 3) assertEquals(a.pixel(x, y), b.pixel(x, y))

        val r = rig()
        val spec = PopupSpec("Theme dialog", message = "Still open", items = listOf(PopupItem.dismiss()))
        r.popups.show(spec, 0)
        for (palette in Palette.all + Palette.all) {
            r.popup.palette = palette
            r.pane.palette = palette
            (r.surface as RasterSurface).clear()
            r.frame()
            assertSame(spec, r.popups.top)
            assertTrue(palette.id, r.popup.visible)
            val seen = r.pixels().toSet()
            assertTrue("${palette.id} background", seen.contains(palette.BG))
            if (palette.cartridge) assertTrue(seen.contains(Cart.BONE))
        }
    }

    // ---- state ------------------------------------------------------------------------------------------------

    @Test fun theOriginalLookNeverMakesACartridgePopupAndChangingLookCarriesTheSamePopupOn() {
        val r = rig(palette = Palette.SLATE)
        r.menus.appMenu(); r.choose("Files"); r.choose("Rename song")
        r.popups.choose(0)
        r.popup.type("!")
        r.frame()
        assertNull(r.popup.cart())
        assertTrue(r.popup.fieldFocused)
        val title = requireNotNull(r.popups.top?.text).value

        r.popup.palette = Palette.CARTRIDGE
        r.frame()
        val cart = r.cart
        assertTrue(cart.visible)
        assertTrue("typing carries over", cart.fieldFocused && r.popup.fieldFocused)
        assertEquals("SONG TITLE", cart.layout.title)
        r.popup.type("?")
        assertEquals("typed once, not twice", "$title?", requireNotNull(r.popups.top?.text).value)
        r.popup.erase()
        assertEquals(title, requireNotNull(r.popups.top?.text).value)
        r.popups.handleKey(Keys.DPAD_DOWN, true, 0)
        assertFalse(cart.fieldFocused || r.popup.fieldFocused)

        // Back in the original look the same popup and cursor are there, and the Cartridge one keeps in step unseen.
        r.popup.palette = Palette.SLATE
        r.frame()
        assertNull(r.popup.cart())
        r.popups.handleKey(Keys.BUTTON_B, true, 0)
        r.popup.palette = Palette.CARTRIDGE
        r.frame()
        assertEquals("FILES · PROJECT", r.cart.layout.title)
        r.popups.closeAll()
        assertFalse(r.cart.visible || r.popup.visible)
    }

    @Test fun typingErasingAndLeavingTheFieldWorkAsInTheOriginal() {
        val r = rig()
        var accepted: String? = null
        val text = PopupText("ab", 6)
        r.popups.show(PopupSpec("Name", text = text, items = listOf(PopupItem("Apply", PopupItem.Tone.PRIMARY) { accepted = text.value }, PopupItem.dismiss())), 0)
        r.run()
        assertFalse(r.popup.fieldFocused)
        r.popup.type("zz")
        assertEquals("not typing yet", "ab", text.value)
        r.popups.handleKey(Keys.BUTTON_A, true, 0)
        assertTrue(r.popup.fieldFocused && r.popups.typing)
        assertEquals("DONE", r.also { it.run(1) }.cart.layout.hintText(1))
        r.popup.type("cdefgh")
        assertEquals("the field's limit holds", "abcdef", text.value)
        r.popup.erase(); r.popup.erase()
        assertEquals("abcd", text.value)
        r.popup.stopTyping()
        assertFalse(r.popup.fieldFocused)
        assertEquals("TYPE", r.also { it.run(1) }.cart.layout.hintText(1))
        r.popups.handleKey(Keys.BUTTON_A, true, 0)
        r.popup.stopTyping(); r.popups.handleKey(Keys.ENTER, true, 0) // the host's Enter: leave the field, submit
        assertEquals("abcd", accepted)
        assertFalse(r.popups.isOpen)
    }

    @Test fun theFieldShowsTheEndOfALongTextACaretWhileTypingAndTheCount() {
        val r = rig()
        val text = PopupText("", 40)
        r.popups.show(PopupSpec("Name", text = text, items = listOf(PopupItem("Apply") {}, PopupItem.dismiss())), 0)
        r.settle()
        val l = r.cart.layout
        val fieldRow = l.bodyTop + l.top(0) + 3 + 7
        assertEquals("no caret before typing", 0, r.count(fieldRow, Cart.WHITE))
        r.popups.choose(0)
        r.settle()
        assertEquals("a caret one pixel wide", 1, r.count(fieldRow, Cart.WHITE))
        assertTrue("and the cursor's brackets turn white", r.count(l.bodyTop + l.top(0) + 2, Cart.WHITE) >= 8)
        val caretAt = (l.x + 2 until l.x + l.w - 2).first { r.pixel(it, fieldRow) == Cart.WHITE }
        r.popup.type("abc")
        r.settle()
        val moved = (l.x + 2 until l.x + l.w - 2).first { r.pixel(it, fieldRow) == Cart.WHITE }
        assertEquals("the caret follows the text", caretAt + 3 * CartFont.ADVANCE, moved)
        r.popup.type("x".repeat(40))
        r.settle()
        assertEquals(40, text.value.length)
        val after = (l.x + 2 until l.x + l.w - 2).first { r.pixel(it, fieldRow) == Cart.WHITE }
        assertTrue("the caret stays inside the slot", after < l.x + l.w - CartPopupLayout.RIGHT - 40)
        assertTrue("a full field counts in the error colour", r.count(fieldRow, Cart.ERROR) > 0)
    }

    @Test fun aRefreshedPopupStaysWhereItWasScrolledAndBackReturnsToTheViewThatWasLeft() {
        val r = rig()
        r.menus.showControls()
        r.run()
        repeat(20) { r.popups.handleKey(Keys.DPAD_DOWN, true, 0) }
        r.run(2)
        val scrolled = r.cart.scrolled
        assertTrue(scrolled > 0)
        // Rebinding replaces the Controls popup with a fresh one: the list must not jump back to its top.
        r.host.keymap = r.host.keymap.with(Control.UNDO, null)
        r.popups.keys = r.host.keymap
        r.popups.replaceTop(r.menus.controlsSpec())
        r.run(2)
        assertEquals(scrolled, r.cart.scrolled)
        // A confirm dialog over it, then Back: the same view again, not the top of the message.
        r.menus.confirmReplace { }
        r.run(2)
        assertEquals(0, r.cart.scrolled)
        r.popups.handleKey(Keys.BUTTON_B, true, 0)
        r.run(2)
        assertEquals(scrolled, r.cart.scrolled)
    }

    @Test fun aMenuThatOpensOnAChoiceFarDownShowsItAndMovingTheCursorKeepsItInView() {
        val r = rig()
        r.menus.menu("Notes", (0 until 96).map { "Note $it" to { } }, selected = 60)
        r.run()
        val l = r.cart.layout
        fun shown(entry: Int) = l.top(entry) >= r.cart.scrolled && l.top(entry) + l.height(entry) <= r.cart.scrolled + l.bodyH
        assertTrue(shown(60))
        assertTrue("near the middle", shown(55) && shown(65))
        assertEquals("the top edge starts on a whole row", 0, r.cart.scrolled % CartPopupLayout.ROW)
        for (step in 0 until 40) {
            r.popups.handleKey(Keys.DPAD_DOWN, true, 0); r.run(1)
            assertTrue("row ${61 + step}", shown(requireNotNull(r.popups.top).selected))
        }
        for (step in 0 until 110) {
            r.popups.handleKey(Keys.DPAD_UP, true, 0); r.run(1)
            assertTrue(shown(requireNotNull(r.popups.top).selected))
        }
        assertEquals(0, r.cart.scrolled)
        // Headings above the first choice come back into view with it.
        r.popups.closeAll()
        r.menus.appMenu(); r.run()
        repeat(30) { r.popups.handleKey(Keys.DPAD_DOWN, true, 0) }
        r.run(1)
        assertTrue(r.cart.scrolled > 0)
        repeat(30) { r.popups.handleKey(Keys.DPAD_UP, true, 0) }
        r.run(1)
        assertEquals(0, r.cart.scrolled)
    }

    // ---- touch ------------------------------------------------------------------------------------------------

    @Test fun aTapFindsTheEntryUnderItAndNothingOutsideTheWindow() {
        for (size in sizes) {
            val canvas = size.canvas
            val width = size.width
            val height = size.height
            val r = rig(size)
            var saved = 0
            r.popups.show(PopupSpec("Files", message = "Where to?", text = PopupText("song", 20), items = listOf(
                PopupItem.heading("Save"), PopupItem("Save here", PopupItem.Tone.PRIMARY) { saved++ }, PopupItem("Key", value = "L2+A") {}, PopupItem.dismiss())), 0)
            assertEquals("$canvas: nothing to hit before it is drawn", -2, r.popup.hit(width / 2f, height / 2f))
            r.settle()
            val l = r.cart.layout
            val p = size.px()
            fun tap(x: Int, y: Int) = r.popup.hit(p.px(x) + 1f, p.py(y) + 1f)
            assertEquals("$canvas: the scrim", -2, tap(l.x - 4, l.y + 20))
            assertEquals(-2, tap(l.x + l.w + 2, l.y + 20))
            assertEquals(-2, tap(l.x + l.w / 2, l.y + l.h + 2))
            assertEquals(-2, r.popup.hit(0f, 0f))
            assertEquals("$canvas: the plate is part of the window", -1, tap(l.plateX + 3, l.plateY + 2))
            assertEquals("$canvas: the message", -1, tap(l.x + 20, l.bodyTop + 4))
            assertEquals("$canvas: the hints", -1, tap(l.x + 20, l.hintsTop + 5))
            for (e in 0 until l.count) {
                val y = l.bodyTop + l.top(e)
                assertEquals("$canvas: entry $e top", e, tap(l.x + 30, y))
                assertEquals("$canvas: entry $e bottom", e, tap(l.x + l.w - 20, y + l.height(e) - 1))
            }
            // The same calls a tap makes on Android: a heading does nothing, a row runs, the field takes the keyboard.
            r.popups.choose(tap(l.x + 30, l.bodyTop + l.top(1) + 3))
            assertTrue(r.popups.isOpen)
            r.popups.choose(tap(l.x + 30, l.bodyTop + l.top(0) + 8))
            assertTrue(r.popup.fieldFocused)
            r.popups.choose(tap(l.x + 30, l.bodyTop + l.top(2) + 3))
            assertEquals(1, saved)
            assertFalse(r.popups.isOpen)
            assertEquals("$canvas: closed", -2, tap(l.x + 30, l.bodyTop + l.top(2) + 3))
        }
    }

    @Test fun rowsScrolledOutOfTheBodyCannotBeTapped() {
        val r = rig()
        r.menus.showControls()
        r.settle()
        val l = r.cart.layout
        val p = Px(RasterSurface(1, 1)).also { it.begin(r.width, r.height, PaneZoom.NORMAL, full = false, nowMs = 0, compactHeight = true) }
        r.popups.handleKey(Keys.BUTTON_R1, true, 0)
        r.settle()
        val scroll = r.cart.scrolled
        assertTrue(scroll > 0)
        for (y in l.bodyTop until l.bodyTop + l.bodyH) {
            val e = r.popup.hit(p.px(l.x + 30) + 1f, p.py(y) + 1f)
            if (e < 0) continue
            assertTrue("row $e at $y", l.bodyTop + l.top(e) - scroll <= y && y < l.bodyTop + l.top(e) + l.height(e) - scroll)
            assertTrue("row $e is whole", l.top(e) >= scroll && l.top(e) + l.height(e) <= scroll + l.bodyH)
        }
        // The plate and the hints never answer for a row scrolled under them.
        assertEquals(-1, r.popup.hit(p.px(l.x + 30) + 1f, p.py(l.bodyTop - 2) + 1f))
        assertEquals(-1, r.popup.hit(p.px(l.x + 30) + 1f, p.py(l.hintsTop + 4) + 1f))
    }

    // ---- what is drawn ----------------------------------------------------------------------------------------

    @Test fun thePointerMarksTheRowInGoldAValueSitsInItsBoxAndDangerKeepsItsColour() {
        val r = rig()
        r.popups.show(PopupSpec("Menu", items = listOf(PopupItem.heading("Group"), PopupItem("Plain") {},
            PopupItem("Key", value = "L2+A") {}, PopupItem("Delete", PopupItem.Tone.DANGER) {}, PopupItem("Apply", PopupItem.Tone.PRIMARY) {},
            PopupItem.dismiss()), selected = 1), 0)
        r.settle()
        val l = r.cart.layout
        fun textRow(e: Int) = l.bodyTop + l.top(e) + 6
        assertEquals("GROUP", l.label(0))
        assertEquals("CANCEL", l.label(5))
        assertTrue("heading in fog", r.count(textRow(0), Cart.FOG) > 5 && r.count(textRow(0), Cart.GOLD) == 0)
        assertTrue("selected row in gold on its band", r.count(textRow(1), Cart.GOLD) > 8 && r.count(textRow(1), Cart.DEEP) > l.w / 2)
        assertEquals("pointer at the row's start", Cart.GOLD, r.pixel(l.x + 6, textRow(1)))
        assertTrue("other rows in bone", r.count(textRow(2), Cart.BONE) > 5 && r.count(textRow(2), Cart.GOLD) == 0)
        assertTrue("value box", r.count(textRow(2), Cart.NIGHT) >= l.chipW - 2 - 20)
        assertEquals("value box ends at the right margin", Cart.INK, r.pixel(l.x + l.w - CartPopupLayout.RIGHT - 1, textRow(2)))
        assertTrue("danger", r.count(textRow(3), Cart.ERROR) > 8)
        r.popups.handleKey(Keys.DPAD_DOWN, true, 0); r.popups.handleKey(Keys.DPAD_DOWN, true, 0)
        r.settle()
        assertTrue("danger keeps its colour under the pointer", r.count(textRow(3), Cart.ERROR) > 8)
        assertEquals(Cart.GOLD, r.pixel(l.x + 6, textRow(3)))
        assertTrue("the dialog's action is a boxed button", r.count(l.bodyTop + l.top(4) + 1, Cart.FOG) > 20)
        // A parent underneath: Back for Cancel, the sign on the plate, the window beneath showing at the corner.
        assertEquals(Cart.NIGHT, r.pixel(l.plateX + 5, l.plateY + 7))
        r.menus.confirmReplace { }
        r.settle()
        val n = r.cart.layout
        assertEquals("BACK", n.label(1))
        assertEquals("◀", Cart.FOG, r.pixel(n.plateX + CartPopupLayout.PLATE_PAD + 2, n.plateY + 7))
        assertEquals(Cart.BAND, r.pixel(n.x - 1, n.y + n.h / 2))
        assertEquals(Cart.BAND, r.pixel(n.x + n.w - 20, n.y - 1))
    }

    @Test fun aBodyThatScrollsSaysMoreBelowUntilItsEndAndShowsWhereItIs() {
        val r = rig()
        r.menus.showControls()
        r.settle()
        val l = r.cart.layout
        assertTrue(l.scrollMax > 0)
        val hintRow = l.moreY + 4
        fun more() = (l.moreRight - 4 * CartFont.ADVANCE until l.moreRight).count { r.pixel(it, hintRow) == Cart.BONE }
        fun thumbTop() = (l.bodyTop until l.bodyTop + l.bodyH).first { r.pixel(l.x + l.w - 7, it) == Cart.FOG }
        assertTrue(more() > 0)
        assertEquals("PAGE", l.hintText(2))
        val first = thumbTop()
        r.popups.handleKey(Keys.BUTTON_R1, true, 0)
        r.settle()
        assertTrue(more() > 0)
        assertTrue(thumbTop() > first)
        repeat(40) { r.popups.handleKey(Keys.BUTTON_R1, true, 0) }
        r.settle()
        assertEquals(l.scrollMax, r.cart.scrolled)
        assertEquals("nothing more at the end", 0, more())
        // A menu without a message says how to page once it scrolls, and not when it does not.
        r.popups.closeAll(); r.menus.appMenu(); r.settle()
        assertEquals("PAGE", r.cart.layout.hintText(2))
        r.popups.closeAll(); r.menus.colourTheme(); r.settle()
        assertEquals(3, r.cart.layout.hints)
        assertEquals(0, r.cart.layout.scrollMax)
        // Nor does a dialog whose message fits: there is nothing to page.
        r.popups.closeAll(); r.menus.confirmReplace { }; r.settle()
        assertEquals(listOf("MOVE", "CHOOSE", "BACK"), (0 until r.cart.layout.hints).map { r.cart.layout.hintText(it) })
        // Close for a popup with no row that leaves it, as in the original.
        r.popups.closeAll()
        r.popups.show(PopupSpec("Thor Tracker", message = "Saved.", items = listOf(PopupItem("OK", PopupItem.Tone.PRIMARY) {})), 0); r.settle()
        assertEquals("CLOSE", r.cart.layout.hintText(2))
    }

    @Test fun captureShowsHowToBindAndLosesNoHintOnTheNarrowestCanvas() {
        val r = rig()
        r.menus.captureBinding(Control.UNDO)
        r.settle()
        val l = r.cart.layout
        assertEquals(listOf("BIND IT", "CANCEL", "CHORD", "BOTH"), (0 until l.hints).map { l.hintText(it) })
        assertEquals(listOf("BUTTON", "BACK", "SEL L2 R2 L3 +", "L2+R2 +"), (0 until l.hints).map { l.hintKeys(it) })
        assertEquals(2, l.hintRows)
        assertTrue((0 until l.hints).all { l.hintY(it) >= 0 })
        // Every button goes to the capture, so no row wears the pointer.
        for (e in 0 until l.count) assertEquals(0, r.count(l.bodyTop + l.top(e) + 6, Cart.GOLD))
    }

    @Test fun theScrimCoversTheWholeWindowAndBasicIsTheSamePictureAsFullAtRest() {
        val full = rig(1280, 800, Palette.CARTRIDGE)
        val basic = rig(1280, 800, Palette.CARTRIDGE_BASIC)
        for (r in listOf(full, basic)) {
            r.panes.palette = Palette.CARTRIDGE
            r.frame()
            val before = r.pixels()
            r.menus.appMenu(); r.run(3); r.settle()
            val after = r.pixels()
            // 1280 by 800 leaves a physical pixel either side of the canvas: the darkening reaches those too.
            for (y in 0 until 800 step 7) for (x in listOf(0, 1279)) assertTrue("$x,$y", after[y * 1280 + x] != before[y * 1280 + x] || before[y * 1280 + x] == Cart.INK)
            for (x in 0 until 1280 step 7) for (y in listOf(0, 799)) assertTrue("$x,$y", after[y * 1280 + x] != before[y * 1280 + x] || before[y * 1280 + x] == Cart.INK)
        }
        assertTrue(full.pixels().contentEquals(basic.pixels()))
    }

    // ---- motion -----------------------------------------------------------------------------------------------

    @Test fun fullOpensInStepsAndIsWholeWithinAThirdOfASecond() {
        val r = rig()
        r.run(6)
        r.menus.appMenu()
        val heights = ArrayList<Int>()
        var whole = -1L
        val start = r.now
        for (frame in 0 until 30) {
            r.now += 16; r.frame()
            val l = r.cart.layout
            // The window's edge colour down its left side: how tall the frame is in this frame.
            val tall = (0 until 256).count { r.pixel(l.x + 1, it) == Cart.SLATE }
            if (heights.lastOrNull() != tall) heights += tall
            if (whole < 0 && r.pointer(l.bodyTop + l.top(1) + 6) == Cart.GOLD) whole = r.now - start
        }
        assertEquals("three partial steps, then the window: $heights", 4, heights.size)
        assertEquals(heights.sorted(), heights)
        assertTrue("whole after $whole ms", whole in 60..334)
        // Basic, and a host that has not been drawing frame after frame, show the whole window at once.
        for (other in listOf(rig(palette = Palette.CARTRIDGE_BASIC).also { it.run(6) }, rig())) {
            other.menus.appMenu()
            other.now += 16; other.frame()
            val l = other.cart.layout
            assertEquals(Cart.GOLD, other.pointer(l.bodyTop + l.top(1) + 6))
        }
    }

    @Test fun aChosenRowFlashesWhiteThenTheWindowGoesAndAChoiceThatOpensAMenuHandsTheFlashOn() {
        val r = rig()
        r.run(6)
        r.menus.appMenu(); r.choose("Files")
        r.run(30)
        val l = r.cart.layout
        val save = r.item("Save")
        val row = l.bodyTop + l.top(save) + 6
        r.popups.choose(save)
        assertFalse("the popup is closed as far as anything else can tell", r.popups.isOpen || r.popup.visible || r.cart.visible)
        assertEquals(-2, r.popup.hit(r.width / 2f, r.height / 2f))
        r.now += 16; r.frame()
        assertEquals("pointer", Cart.WHITE, r.pointer(row))
        assertTrue("label", r.count(row, Cart.WHITE) > 10 && r.count(row, Cart.GOLD) == 0)
        r.now += CartPopup.FLASH_MS; r.frame()
        val gone = r.pixels()
        r.pane.draw(r.width, r.height)
        assertTrue("nothing of the popup is left", gone.contentEquals(r.pixels()))

        // A choice that opens another menu: that menu is there at once, its pointer white for the same moment.
        r.menus.appMenu(); r.run(30)
        r.choose("Files")
        r.now += 16; r.frame()
        val n = r.cart.layout
        assertEquals("FILES · PROJECT", n.title)
        assertEquals(Cart.WHITE, r.pointer(n.bodyTop + n.top(1) + 6))
        r.now += CartPopup.FLASH_MS; r.frame()
        assertEquals(Cart.GOLD, r.pointer(n.bodyTop + n.top(1) + 6))

        // B and Menu choose nothing: no flash, the window goes at once.
        r.popups.handleKey(Keys.BUTTON_MODE, true, 0)
        r.now += 16; r.frame()
        val closed = r.pixels()
        r.pane.draw(r.width, r.height)
        assertTrue(closed.contentEquals(r.pixels()))
    }

    @Test fun aHostThatDrawsOnlyOnDemandIsNeverLeftWithAHalfOpenWindowOrAGhost() {
        val r = rig()
        r.frame() // one frame, long ago
        r.now += 5_000
        r.menus.appMenu()
        r.frame()
        val l = r.cart.layout
        assertEquals("whole at the first frame", Cart.GOLD, r.pixel(l.x + 6, l.bodyTop + l.top(1) + 6))
        r.now += 700
        r.popups.handleKey(Keys.DPAD_DOWN, true, 0); r.frame()
        r.now += 60
        r.popups.handleKey(Keys.DPAD_DOWN, true, 0); r.frame() // key repeat is not "every frame"
        r.now += 60
        r.choose("Views / layout")
        r.popups.choose(0)
        assertFalse(r.popups.isOpen)
        r.now += 5; r.frame()
        val closed = r.pixels()
        r.pane.draw(r.width, r.height)
        assertTrue("no ghost of the menu is drawn", closed.contentEquals(r.pixels()))
    }

    @Test fun aValueThatChangedFlashesWhiteForAFifthOfASecond() {
        val r = rig()
        r.run(6)
        r.menus.showControls()
        r.run(30)
        val before = requireNotNull(r.popups.top)
        val undo = r.item(Control.UNDO.label)
        repeat(undo - before.selected) { r.popups.handleKey(Keys.DPAD_DOWN, true, 0) }
        r.run(2)
        r.host.keymap = r.host.keymap.with(Control.UNDO, null)
        r.popups.replaceTop(r.menus.controlsSpec())
        r.now += 16; r.frame()
        val l = r.cart.layout
        val row = l.bodyTop + l.top(undo) - r.cart.scrolled + 6
        val chip = l.x + l.w - CartPopupLayout.RIGHT - l.chipW
        fun inChip(colour: Int) = (chip until chip + l.chipW).count { r.pixel(it, row) == colour }
        assertTrue("the new value is white", inChip(Cart.WHITE) > 0)
        assertEquals("only that row's", 0, (chip until chip + l.chipW).count { r.pixel(it, row - CartPopupLayout.ROW) == Cart.WHITE })
        r.now += CartPopup.VALUE_FLASH_MS; r.frame()
        assertEquals(0, inChip(Cart.WHITE))
        assertTrue("unbound: the dash in the error colour", inChip(Cart.ERROR) > 0)
    }

    @Test fun basicNeverAsksForAFrameAndFullOnlyWhileSomethingMoves() {
        fun exercise(r: CartPopupRig) {
            r.menus.appMenu(); r.run(3)
            r.popups.handleKey(Keys.DPAD_DOWN, true, 0); r.run(2)
            r.choose("Files"); r.run(3)
            r.choose("Rename song"); r.run(2)
            r.popups.choose(0); r.popup.type("abc"); r.run(3)
            r.popup.stopTyping(); r.popups.handleKey(Keys.ENTER, true, 0); r.run(3)
            r.menus.showControls(); r.run(2)
            r.popups.replaceTop(r.menus.controlsSpec()); r.run(2)
            r.popups.handleKey(Keys.BUTTON_R1, true, 0); r.run(2)
            r.popups.closeAll(); r.run(2)
        }
        val basic = rig(palette = Palette.CARTRIDGE_BASIC).hooked()
        exercise(basic)
        assertEquals("Basic asks for nothing", 0, basic.requested)

        val full = rig().hooked()
        full.menus.appMenu()
        full.frame()
        assertTrue("opening asks for the next frame", full.requested > 0)
        full.now += 334; full.requested = 0
        full.frame(); full.frame()
        assertEquals("an open, still popup asks for nothing", 0, full.requested)
        full.popups.handleKey(Keys.DPAD_DOWN, true, 0); full.frame()
        full.popups.handleKey(Keys.BUTTON_R1, true, 0); full.frame()
        assertEquals("moving the cursor and paging are not motion", 0, full.requested)
        full.choose("Files"); full.frame()
        assertTrue("the flash asks", full.requested > 0)
        full.now += 334; full.requested = 0
        full.frame()
        assertEquals(0, full.requested)
        full.choose("Save"); full.frame()
        assertTrue("the chosen row flashes out", full.requested > 0)
        full.now += 334; full.requested = 0
        full.frame(); full.frame()
        assertEquals("a closed popup asks for nothing", 0, full.requested)
        full.menus.showControls(); full.now += 334; full.frame()
        full.host.keymap = full.host.keymap.with(Control.UNDO, null)
        full.requested = 0
        full.popups.replaceTop(full.menus.controlsSpec()); full.frame()
        assertTrue("a changed value flashes", full.requested > 0)
        full.now += 334; full.requested = 0
        full.frame()
        assertEquals(0, full.requested)

        // The hook is the host's to set at any time, before the Cartridge look is ever chosen too.
        val late = rig(palette = Palette.SLATE)
        var asked = 0
        late.popup.requestFrame = { asked++ }
        late.menus.appMenu(); late.frame()
        assertEquals("the original popup has no motion to ask for", 0, asked)
        late.popups.closeAll()
        late.popup.palette = Palette.CARTRIDGE
        late.cart.clock = CartClock { late.now }
        late.menus.appMenu(); late.frame()
        assertTrue(asked > 0)
    }

    @Test fun aSettledFrameAllocatesNothing() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        val screens = listOf<Pair<String, (CartPopupRig) -> Unit>>(
            "app menu" to { it.menus.appMenu() },
            "controls" to { it.menus.showControls(); repeat(9) { _ -> it.popups.handleKey(Keys.DPAD_DOWN, true, 0) } },
            "typing" to { it.menus.appMenu(); it.choose("Files"); it.choose("Rename song"); it.popups.choose(0); it.popup.type("abc") },
            "source" to { it.menus.about() },
            "closed" to { },
            // The clock the app runs on, not the test's: reading it must cost nothing either.
            "real clock" to { it.cart.clock = CartPopup.Steady; it.menus.showControls() },
        )
        for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) for ((name, open) in screens) {
            val surface = Counting(1024, 768)
            val r = rig(surface = surface, palette = palette)
            r.popupFrame()
            open(r)
            // Frame after frame, as the Deck draws: Full blinks its pointer and caret, and still builds nothing.
            repeat(300) { r.now += 16; r.popupFrame() }
            surface.rects = 0
            // The least of three rounds: the JVM now and then charges a one-off few kilobytes of its own to the thread.
            var perFrame = Long.MAX_VALUE
            repeat(3) {
                val before = bean.getThreadAllocatedBytes(thread)
                repeat(200) { r.now += 16; r.popupFrame() }
                perFrame = minOf(perFrame, (bean.getThreadAllocatedBytes(thread) - before) / 200)
            }
            println("cart-popup-alloc ${palette.id} $name: $perFrame bytes a frame, ${surface.rects / 200} rectangles")
            assertTrue("${palette.id} $name allocates $perFrame bytes a frame", perFrame <= AllocationBudget.bytes)
        }
    }

    // ---- the two ways a surface takes a canvas ------------------------------------------------------------------

    @Test fun aSurfaceThatTakesOneImageShowsExactlyWhatTheRectanglesWould() {
        val screens = listOf<(CartPopupRig) -> Unit>(
            { it.menus.appMenu() },
            { it.menus.showControls(); it.popups.handleKey(Keys.BUTTON_R1, true, 0) },
            { it.menus.appMenu(); it.choose("Files"); it.choose("Rename song"); it.popups.choose(0); it.popup.type("abc") },
            { it.menus.about() },
        )
        for ((width, height) in listOf(1024 to 768, 1280 to 800)) for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) for (open in screens) {
            fun draw(surface: Surface): CartPopupRig = rig(width, height, palette, surface).also {
                it.run(4)
                open(it)
                it.run(3)   // the window opening, in Full
                it.now += 800; it.frame()
            }
            val direct = RasterSurface(width, height).also { draw(it) }
            val blit = BlitSurface(RasterSurface(width, height))
            val r = draw(blit)
            // The pane has the surface's one image of each frame; the popup draws over it and never takes it.
            assertEquals("one image a frame, the pane's", 8, blit.blits)
            assertTrue(r.popup.visible)
            for (y in 0 until height) for (x in 0 until width) {
                if (direct.image.getRGB(x, y) != blit.inner.image.getRGB(x, y)) throw AssertionError("${palette.id} ${width}x$height differs at $x,$y")
            }
        }
    }

    // ---- words --------------------------------------------------------------------------------------------------

    @Test fun everyRealMenuCanBeDrawnInTheTypeface() {
        val r = rig()
        val missing = HashSet<Char>()
        fun read() {
            val spec = requireNotNull(r.popups.top)
            val l = r.also { it.settle() }.cart.layout
            val strings = listOf(l.title) + (0 until l.count).flatMap { listOf(l.label(it), l.value(it) ?: "") } +
                (0 until l.message.size).map { l.message.line(it) } + (0 until l.hints).flatMap { listOf(l.hintKeys(it), l.hintText(it)) }
            for (s in strings) for (ch in s) if (!CartFont.has(ch)) missing += ch
            assertTrue(spec.title, l.title.isNotEmpty())
        }
        val opens = listOf<(CartPopupRig) -> Unit>(
            { it.menus.appMenu() }, { it.menus.fileMenu() }, { it.menus.showControls() }, { it.menus.captureBinding(Control.UNDO) },
            { it.menus.tuningMenu() }, { it.menus.tuningLibrary() }, { it.menus.about() }, { it.menus.colourTheme() },
            { it.menus.viewOptions(0) }, { it.menus.chooseView(0) }, { it.menus.confirmReplace { } },
            { it.menus.fileMenu(); it.choose("Export .wav…") }, { it.menus.fileMenu(); it.choose("New blank song") },
            { it.menus.tuningLibrary(); it.popups.choose(0); it.choose("All (2)"); it.popups.choose(0) },
        )
        for (open in opens) { r.popups.closeAll(); open(r); read() }
        assertTrue("no glyph for: $missing", missing.isEmpty())
        // The Deck's file browser leads its "up" row with this sign.
        assertTrue(CartFont.has('‹') && CartFont.has('›'))
    }

    @Test fun labelsAreCapitalsExceptWhereTheTypefaceHasNone() {
        assertEquals("SONG DETAILS / TEMPO", CartCaps.of("Song details / tempo"))
        assertEquals("ÉTUDE 5¢…", CartCaps.of("étude 5¢…"))
        assertEquals("a letter with no capital in the face stays", "10 µS", CartCaps.of("10 µs"))
        val same = "ALREADY 100%"
        assertSame(same, CartCaps.of(same))
    }

    @Test fun wrappingKeepsEveryCharacterBreaksAtSpacesAndCutsOnlyWhatCannotFit() {
        val wrap = CartWrap()
        assertTrue(wrap.of("The quick brown fox jumps over the lazy dog", 10))
        assertEquals(listOf("The quick ", "brown fox ", "jumps over ", "the lazy ", "dog"), (0 until wrap.size).map { wrap.line(it) })
        val same = "one two"
        wrap.of(same, 20)
        assertFalse("nothing to do for the same text and width", wrap.of(same, 20))
        assertTrue(wrap.of(same, 3))
        assertEquals(listOf("one ", "two"), (0 until wrap.size).map { wrap.line(it) })
        // Paragraphs, empty lines, indentation and a trailing line break are all kept.
        val source = "! scale.scl\n!\n  78.0\n 156.0\n\nend\n"
        wrap.of(source, 40)
        assertEquals(source.split('\n'), (0 until wrap.size).map { wrap.line(it) })
        for (text in listOf("a".repeat(25), "ab cd ".repeat(9), "x  y   z" + " ".repeat(30) + "end", "word " + "W".repeat(31) + " word", "\n\nq")) {
            for (columns in 1..12) {
                wrap.of(text, columns)
                val lines = (0 until wrap.size).map { wrap.line(it) }
                assertEquals("$columns: $text", text.split('\n').joinToString("\n"), rejoin(lines, text))
                for (line in lines) assertTrue("'$line' in $columns columns", line.trimEnd(' ').length <= columns)
            }
        }
        wrap.of(null, 10); assertEquals(0, wrap.size)
        wrap.of("", 10); assertEquals(0, wrap.size)
        assertEquals(11, CartWrap.longest("short\nthe longest\n\nmid"))
    }

    /** The lines put back together: lines of one paragraph join with nothing between them. */
    private fun rejoin(lines: List<String>, text: String): String {
        val out = StringBuilder()
        var i = 0
        for ((n, paragraph) in text.split('\n').withIndex()) {
            if (n > 0) out.append('\n')
            if (paragraph.isEmpty()) { i++; continue }
            var taken = 0
            while (taken < paragraph.length) { out.append(lines[i]); taken += lines[i].length; i++ }
        }
        return out.toString()
    }

    @Test fun aClosedPopupLetsGoOfItsText() {
        val r = rig()
        r.popups.show(PopupSpec("Source", message = "m".repeat(5000), items = listOf(PopupItem.dismiss())), 0)
        r.settle()
        assertTrue(r.cart.layout.message.size > 50)
        r.popups.closeAll()
        r.settle()
        assertEquals(0, r.cart.layout.message.size)
        assertEquals(0, r.cart.layout.count)
        // The plain DrawnPopup API a host uses is unchanged: construct, show through Popups, draw, hit.
        val surface = RasterSurface(320, 240)
        val view = DrawnPopup(Ink(1f, surface))
        val popups = Popups({ view }, { listOf(0) })
        popups.show(PopupSpec("Menu", items = listOf(PopupItem.dismiss())), 0)
        view.draw(surface, 320f, 240f)
        assertTrue(view.visible)
    }
}
