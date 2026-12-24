package org.thortracker.ui.cart

import org.thortracker.AllocationBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.thortracker.editor.PaneZoom
import org.thortracker.input.Binding
import org.thortracker.input.Control
import org.thortracker.input.Keymap
import org.thortracker.input.Keys
import org.thortracker.ui.Palette
import org.thortracker.ui.RasterSurface
import org.thortracker.ui.Surface

class CartShellTest {
    /** The Android devices: the Pocket DMG, the Thor's two screens and a phone in landscape. */
    private class Device(val id: String, val width: Int, val height: Int, val density: Float)

    private val devices = listOf(
        Device("dmg", 1240, 1080, 2.625f),
        Device("thor-top", 1920, 1080, 2.30625f),
        Device("thor-bottom", 1240, 1080, 2.30625f),
        Device("phone", 2400, 1080, 2.625f),
        Device("brick-size", 1024, 768, 2f),
    )

    private fun rig(d: Device, palette: Palette = Palette.CARTRIDGE, touch: Boolean = false, dual: Boolean = true) =
        CartShellRig(d.width, d.height, d.density, palette, RasterSurface(d.width, d.height), touch = touch, dual = dual)

    // ---- the pixel size and the grid --------------------------------------------------------------------------------

    @Test fun theScaleIsThePanesRule() {
        for (w in listOf(200, 640, 1024, 1240, 1280, 1920, 2400, 2560)) for (h in listOf(150, 480, 768, 800, 1080, 1440))
            for (zoom in listOf(PaneZoom.NORMAL, PaneZoom.SMALL)) {
                val p = Px(RasterSurface(1, 1)).also { it.begin(w, h, zoom, full = false, nowMs = 0) }
                assertEquals("$w x $h $zoom", p.k, CartShell.scale(w, h, zoom))
            }
        assertEquals(3, CartShell.scale(1240, 1080))
        assertEquals(4, CartShell.scale(1920, 1080))
        assertEquals(4, CartShell.scale(2400, 1080))
    }

    @Test fun aStripsGridIsThePanesGrid() {
        // A pane over a 1280 by 800 window at 3x starts its canvas 1 px in; a strip 100 px in starts its own 2 px in.
        val pane = Px(RasterSurface(1, 1)).also { it.begin(1280, 800, PaneZoom.NORMAL, full = false, nowMs = 0) }
        for (offset in 0 until 40) {
            val o = CartShell.origin(1280, 3, offset)
            assertTrue(o in 0 until 3)
            assertEquals("offset $offset", 0, ((offset + o) - pane.px(0).toInt()).mod(3))
        }
        assertEquals(0, CartShell.origin(1920, 4, 0))
        assertEquals(0, CartShell.origin(1000, 1, 7))
    }

    @Test fun theChromeDrawsAtThePanesPixelSizeOnItsGrid() {
        // With a controller the tracker fills the window: the chrome keeps the scale it always had.
        val expected = mapOf("dmg" to 3, "thor-top" to 4, "thor-bottom" to 3, "phone" to 4, "brick-size" to 3)
        for (d in devices) for (touch in listOf(false, true)) {
            val r = rig(d, touch = touch)
            r.drawPane()
            val pane = r.pane.px
            val what = "${d.id}${if (touch) " touch" else ""}"
            assertEquals("$what: the chrome's scale is the pane's", pane.k, r.k)
            if (!touch) {
                assertEquals(what, expected[d.id], r.k)
                assertEquals("$what: the pane fills the window", r.windowK, r.k)
            }
            r.drawToolbar(); r.drawHandle(); r.drawStrip(r.height / 2, 60)
            if (touch) { r.drawTopBar(); r.drawDock(); r.drawDrawer() }
            // Every piece's canvas lines (its own origin, plus where it is in the window) fall on the pane's lines.
            val paneX = pane.px(0).toInt()
            val paneY = r.paneTop + pane.py(0).toInt()
            fun onGrid(piece: String, art: CartArt, left: Int, top: Int) {
                assertEquals("$what $piece scale", pane.k, art.scale)
                assertEquals("$what $piece columns", 0, (left + art.x(0) - paneX).mod(pane.k))
                assertEquals("$what $piece rows", 0, (top + art.y(0) - paneY).mod(pane.k))
            }
            onGrid("toolbar", r.toolbar, 0, r.toolbarTop)
            onGrid("handle", r.handle, r.handleLeft, 0)
            onGrid("strip", r.strip, 0, r.height / 2)
            if (touch) {
                onGrid("top bar", r.topBar, 0, 0)
                onGrid("dock", r.dock, 0, r.height - r.dockH)
                onGrid("drawer", r.drawer, 0, 0)
            }
        }
        // The phone's touch shell takes room enough from the tracker that its pane drops to 2x: so does the chrome.
        val phone = rig(devices[3], touch = true)
        assertEquals(4, phone.windowK)
        assertEquals(2, phone.k)
    }

    @Test fun theTouchShellsStripsAreSizedWithoutThePanesScale() {
        // The bar is tall enough for its keys at any scale up to the window's, wherever its grid starts, so the pane
        // can take the scale its leftover room gives it in one layout pass.
        for (d in devices) {
            val r = rig(d, touch = true)
            val bar = r.dpRound(42) + r.dpRound(1)
            assertTrue(r.headerH >= bar)
            for (k in 1..r.windowK) for (origin in 0 until k) {
                assertTrue("${d.id} at ${k}x from $origin", (r.headerH - origin) / k >= CartTopBarArt.rows(bar, r.dpRound(34), k))
            }
            assertEquals(r.dpRound(144), r.dockH)
            assertEquals(r.height, r.headerH + r.paneH + r.dockH)
        }
        assertEquals(119, CartTopBarArt.height(113, 89, 4))
    }

    @Test fun beginAtLaysTheCanvasFromTheOrigin() {
        val p = Px(RasterSurface(1, 1))
        p.beginAt(100, 50, 4, 2, 3, full = true)
        assertEquals(4, p.k); assertEquals(24, p.w); assertEquals(11, p.h)
        assertEquals(2f + 4 * 5, p.px(5), 0f); assertEquals(3f + 4 * 2, p.py(2), 0f)
        assertEquals(0, p.blink)
        assertTrue(p.full)
    }

    @Test fun coverNeverShrinksALength() {
        for (k in 1..5) for (len in 0..400) assertTrue(CartShell.cover(len, k) * k >= len)
        assertEquals(28, CartShell.cover((48 * 2.30625f).toInt(), 4))
    }

    // ---- the toolbar ------------------------------------------------------------------------------------------------

    @Test fun theToolbarsKeysFitTouchAndNeverOverlap() {
        // With the touch shell the pane, and so the toolbar, is at a smaller scale (2x on the phone): still 48 dp.
        for (d in devices) for (focused in listOf(false, true)) for (touch in listOf(false, true)) {
            val r = rig(d, touch = touch)
            r.toolbar.controllerFocused = focused
            r.drawToolbar()
            val t = r.toolbar
            val bounds = IntArray(4)
            var lastRight = -1
            var shown = 0
            for (i in CartShellRig.TOOLBAR.indices) {
                val visible = !(CartShellRig.WIDE_ONLY[i] && !r.wideEnough())
                assertEquals("${d.id} key $i", visible, t.bounds(i, bounds))
                if (!visible) continue
                shown++
                // Targets meet, cover the strip's height (at least the original's 48 dp) and stay inside the window.
                assertTrue("${d.id} key $i overlaps", bounds[0] >= lastRight)
                assertTrue("${d.id} key $i outside", bounds[2] <= r.width)
                assertTrue("${d.id} key $i is ${bounds[3] - bounds[1]} px tall", bounds[3] - bounds[1] >= r.dp(48))
                lastRight = bounds[2]
                val cx = (bounds[0] + bounds[2]) / 2f
                assertEquals("${d.id} key $i hit", i, t.hit(cx, (bounds[1] + bounds[3]) / 2f))
            }
            assertTrue(shown >= 5)
            assertTrue(t.bounds(CartToolbarArt.TITLE, bounds))
            assertTrue("${d.id}: the title has no room", bounds[2] - bounds[0] > 0)
            assertEquals(-1, t.hit(bounds[0] + 1f, bounds[1] + 1f))
            assertEquals(focused, t.bounds(CartToolbarArt.HINTS, bounds))
            assertEquals(CartShell.cover(r.dp(48), r.k) + (if (focused) CartShell.HINT_ROWS else 0) + 1, t.rows)
        }
    }

    @Test fun aNarrowToolbarTightensItsKeysAndCutsTheTitle() {
        val surface = RasterSurface(1024, 120)
        val t = CartToolbarArt()
        t.keys(CartShellRig.TOOLBAR.size)
        t.title("● A very long song title indeed, far too long", "")
        for (i in CartShellRig.TOOLBAR.indices) t.key(i, CartShellRig.TOOLBAR[i], visible = true, enabled = true, down = false)
        t.bar(24)
        t.place(1024, 120, 3)
        t.draw(surface)
        val b = IntArray(4)
        var last = 0
        for (i in CartShellRig.TOOLBAR.indices) {
            assertTrue(t.bounds(i, b))
            assertTrue(b[0] >= last); last = b[2]
            assertTrue(b[2] <= 1024)
        }
        assertTrue(t.bounds(CartToolbarArt.TITLE, b))
        assertTrue(b[2] <= t.x(0) + (1024 / 3) * 3)
    }

    @Test fun relabellingAKeyMovesTheKeysButAPressOnlyRedraws() {
        val t = CartToolbarArt()
        t.keys(2)
        t.key(0, "Menu", true, true, false); t.key(1, "Play", true, true, false)
        t.bar(24); t.place(1920, 120, 4)
        val b = IntArray(4)
        t.bounds(0, b); val before = b[0]
        t.key(1, "Play", true, true, true)
        t.bounds(0, b); assertEquals(before, b[0])
        t.key(1, "Stop!!", true, true, false)
        t.bounds(0, b); assertTrue(b[0] < before)
    }

    // ---- the touch shell ------------------------------------------------------------------------------------------

    @Test fun theTopBarsKeysAreTheOriginalsSizeAndHitTested() {
        for (d in devices) {
            val r = rig(d, touch = true)
            r.drawTopBar()
            val b = IntArray(4)
            var last = 0
            for (id in listOf(CartTopBarArt.MENU, CartTopBarArt.VIEW, CartTopBarArt.TRANSPORT)) {
                assertTrue(r.topBar.bounds(id, b))
                assertTrue("${d.id} key $id overlaps", b[0] >= last); last = b[2]
                assertTrue("${d.id} key $id is short", b[3] - b[1] >= r.dpRound(34))
                assertTrue("${d.id} key $id is narrow", b[2] - b[0] >= r.dpRound(52))
                assertTrue(b[3] <= r.headerH)
                assertEquals(id, r.topBar.hit((b[0] + b[2]) / 2f, (b[1] + b[3]) / 2f))
            }
            assertTrue(last <= r.width)
            assertTrue(r.headerH >= r.dpRound(43))
        }
    }

    @Test fun theDrawerScrollsAndHitsOnlyWhatShows() {
        val d = devices[3]
        val r = rig(d, touch = true)
        r.drawDrawer()
        val dr = r.drawer
        val b = IntArray(4)
        assertTrue(dr.bounds(CartDrawerArt.CARD, b))
        assertTrue(b[2] - b[0] >= r.dpRound(300))
        assertTrue("rows of ${dr.rowHeight * r.k} px", dr.rowHeight * r.k >= r.dpRound(46))
        assertTrue(dr.scrollMax > 0)
        // The first row is under the title's bottom edge.
        assertTrue(dr.bounds(0, b))
        assertEquals(0, dr.hit(b[0] + 10f, b[1] + 2f))
        assertEquals(-1, dr.hit(b[0] + 10f, r.k * 3f)) // the title
        dr.scroll = dr.rowHeight + 2
        r.drawDrawer()
        assertTrue(dr.bounds(1, b))
        assertEquals(dr.y(dr.bodyTop), b[1]) // cut by the body's top edge
        assertEquals(1, dr.hit(b[0] + 10f, b[1].toFloat()))
        assertFalse(dr.bounds(0, b))
    }

    @Test fun theDocksCellsAreTheOriginalsCells() {
        for (d in devices) {
            val r = rig(d, touch = true)
            r.drawDock()
            val dock = r.dock
            val b = IntArray(4)
            val l = IntArray(4)
            val rr = IntArray(4)
            assertTrue(dock.bounds(CartDockArt.GROUP_LEFT, l))
            assertTrue(dock.bounds(CartDockArt.GROUP_RIGHT, rr))
            assertTrue("${d.id} groups overlap", l[2] <= rr[0])
            assertTrue(rr[2] <= r.width)
            for (i in 0 until CartDockArt.KEYS) {
                assertTrue(dock.bounds(i, b))
                val group = if (i < 8) l else rr
                assertTrue("${d.id} key $i outside its group", b[0] >= group[0] && b[2] <= group[2] && b[3] <= r.dockH)
                // A 48 dp target loses at most the part of a canvas pixel the grid cannot place.
                assertTrue("${d.id} key $i is ${b[3] - b[1]} px", b[3] - b[1] >= r.dpRound(48) - 2 * r.k)
                assertEquals("${d.id} key $i", i, dock.hit((b[0] + b[2]) / 2f, (b[1] + b[3]) / 2f))
                assertEquals(i, CartDockArt.index(CartDockArt.CODES[i]))
            }
            assertEquals(-1, dock.hit((l[2] + rr[0]) / 2f, r.dockH / 2f))
        }
    }

    @Test fun aDockKeyReportsOnlyAChange() {
        val dock = CartDockArt()
        assertTrue(dock.key(Keys.BUTTON_A, true, false))
        assertFalse(dock.key(Keys.BUTTON_A, true, false))
        assertTrue(dock.key(Keys.BUTTON_A, true, true))
        assertFalse(dock.key(12345, true, false))
    }

    // ---- motion ------------------------------------------------------------------------------------------------------

    @Test fun basicNeverAsksForAFrameAndFullStopsWhenSettled() {
        for (palette in listOf(Palette.CARTRIDGE_BASIC, Palette.CARTRIDGE)) {
            val r = rig(devices[0], palette, touch = true)
            r.drawTopBar(); r.drawDock()
            r.frames = 0
            r.dock.key(Keys.BUTTON_B, true, false)
            r.topBar.chosen(CartTopBarArt.MENU)
            r.toolbar.chosen(0)
            r.drawTopBar(); r.drawDock(); r.drawToolbar()
            if (palette.basic) {
                assertEquals("Basic asked for frames", 0, r.frames)
                continue
            }
            assertTrue("Full never asked for a frame", r.frames > 0)
            r.now += 1000
            r.drawTopBar(); r.drawDock(); r.drawToolbar()
            val settled = r.frames
            r.now += 16
            r.drawTopBar(); r.drawDock(); r.drawToolbar()
            assertEquals("a settled chrome keeps asking for frames", settled, r.frames)
        }
    }

    @Test fun theSlideMovesInWholeRowsEvenly() {
        var last = 0
        for (step in 0..100) {
            val rows = CartShell.slid(step / 100f, 31)
            assertTrue(rows >= last); assertTrue(rows - last <= 1)
            last = rows
        }
        assertEquals(31, last)
        assertEquals(0, CartShell.slid(-1f, 31))
    }

    // ---- what reaches the surface --------------------------------------------------------------------------------

    /** A surface that takes the canvas as one image, as Android does, and paints it into a [RasterSurface]. */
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

    @Test fun theImagePathDrawsTheSamePixelsAsTheRectangles() {
        val d = devices[0]
        for (piece in 0 until 5) {
            val plain = RasterSurface(d.width, d.height)
            val image = RasterSurface(d.width, d.height)
            val blit = BlitSurface(image)
            for ((surface, s) in listOf(plain to plain as Surface, image to blit as Surface)) {
                val r = CartShellRig(d.width, d.height, d.density, Palette.CARTRIDGE, s, touch = piece >= 2)
                r.now = 60_000
                r.dock.key(Keys.BUTTON_A, true, false); r.dock.key(Keys.BUTTON_L2, true, true)
                when (piece) {
                    0 -> { r.toolbar.controllerFocused = true; r.drawToolbar() }
                    1 -> r.drawHandle(pressed = true)
                    2 -> r.drawTopBar()
                    3 -> r.drawDock()
                    4 -> r.drawDrawer()
                }
                assertTrue(surface.width > 0)
            }
            assertTrue("piece $piece drew no image", blit.blits > 0)
            var differ = 0
            for (y in 0 until d.height step 2) for (x in 0 until d.width step 2) if (plain.image.getRGB(x, y) != image.image.getRGB(x, y)) differ++
            assertEquals("piece $piece differs between the image and the rectangles", 0, differ)
        }
    }

    @Test fun aSettledFrameAllocatesNothing() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        val d = devices[1]
        val surface = BlitSurface(RasterSurface(1, 1))
        val counting = object : Surface by surface {
            override val blitsPixels: Boolean get() = true
            override fun blitPixels(argb: IntArray, width: Int, height: Int, left: Float, top: Float, scale: Int) {}
        }
        val r = CartShellRig(d.width, d.height, d.density, Palette.CARTRIDGE, counting, touch = true, dual = true)
        r.now = 60_000
        r.toolbar.controllerFocused = true
        r.dock.key(Keys.BUTTON_A, true, false)
        fun frame() {
            r.setToolbar()
            r.drawToolbar(); r.drawHandle(); r.drawTopBar(); r.drawDock(); r.drawDrawer(); r.drawStrip(0, 60)
        }
        repeat(200) { frame() }
        // The least of three rounds: the JVM now and then charges a one-off few kilobytes of its own to the thread.
        var perFrame = Long.MAX_VALUE
        repeat(3) {
            val before = bean.getThreadAllocatedBytes(thread)
            repeat(200) { frame() }
            perFrame = minOf(perFrame, (bean.getThreadAllocatedBytes(thread) - before) / 200)
        }
        println("cartshell-alloc: $perFrame bytes a frame for every piece of chrome")
        // Nothing may: each piece reads its Motion's clock once a frame, which is a MotionClock so that the reading is
        // not boxed (as a `() -> Long` it cost 24 bytes a piece, 96 a frame here).
        assertTrue("the chrome allocates $perFrame bytes a frame", perFrame <= AllocationBudget.bytes)
    }

    // ---- the popup --------------------------------------------------------------------------------------------------

    @Test fun thePopupsPlacesAddUpToWhatItDraws() {
        for (d in devices) {
            val r = rig(d)
            r.menus.appMenu()
            val host = r.popup
            assertTrue(host.prepare(r.surface, r.width, r.height, false))
            assertFalse("a second layout with nothing changed moved something", host.prepare(r.surface, r.width, r.height, false))
            val w = IntArray(4)
            host.window(w)
            assertTrue(w[0] >= 0 && w[1] >= 0 && w[2] <= r.width && w[3] <= r.height)
            assertEquals(w[3] - w[1], host.titleHeight + host.bodyHeight + host.hintsHeight)
            val spec = r.popups.top!!
            var content = host.messageHeight + host.endHeight
            for (e in 0 until spec.entries) content += host.entryHeight(e)
            // The rows' views fill the list exactly as the drawn rows fill the body, so the scroll ranges agree.
            assertTrue(content >= host.bodyHeight)
            assertEquals(0, host.scroll)
            host.scroll = 10_000
            assertEquals((content - host.bodyHeight) / host.scale, host.scroll)
            host.scroll = -5
            assertEquals(0, host.scroll)
        }
    }

    @Test fun popupRowsAreFingerSizedOnlyWhileTheTouchChromeShows() {
        for (d in devices) for (touch in listOf(false, true)) {
            val r = rig(d, touch = touch)
            val what = "${d.id}${if (touch) " touch" else ""}"
            r.menus.showControls() // has headings as well as rows with values
            val host = r.popup
            host.prepare(r.surface, r.width, r.height, false)
            val l = popupOf(host).layout
            val spec = r.popups.top!!
            var rows = 0
            for (e in 0 until spec.entries) {
                val dp = host.entryHeight(e) / d.density
                if (spec.items[e].heading) {
                    assertEquals("$what: a heading stays compact", CartPopupLayout.ROW * host.scale, host.entryHeight(e))
                    continue
                }
                rows++
                if (touch) {
                    assertTrue("$what row $e is $dp dp", host.entryHeight(e) >= (46 * d.density).toInt())
                    // Whole canvas rows: no more than one canvas row over what covers 46 dp.
                    assertEquals(what, CartShell.cover((46 * d.density).toInt(), host.scale), l.height(e))
                    assertEquals("$what: centred", (l.height(e) - CartPopupLayout.ROW) / 2, l.lift(e))
                } else {
                    assertEquals("$what: the Deck's compact row", CartPopupLayout.ROW * host.scale, host.entryHeight(e))
                    assertEquals(0, l.lift(e))
                }
            }
            assertTrue(rows > 5)
        }
        // The phone with its touch chrome: 30 canvas rows at 4x, 120 px, the classic row's own 46 dp in pixels; with a
        // controller 13 rows, 52 px, about 20 dp.
        val phone = rig(devices[3], touch = true)
        phone.menus.appMenu()
        phone.popup.prepare(phone.surface, phone.width, phone.height, false)
        assertEquals(4, phone.popup.scale)
        val first = phone.popups.top!!.items.indexOfFirst { !it.heading }
        assertEquals(120, phone.popup.entryHeight(first))
    }

    @Test fun aFingerSizedFieldTakesItsWholeRowAndItsTextStaysCentred() {
        for (touch in listOf(false, true)) {
            val r = rig(devices[3], touch = touch)
            r.menus.appMenu()
            r.popups.choose(r.popups.top!!.items.indexOfFirst { it.label == "Files" })
            r.popups.choose(r.popups.top!!.items.indexOfFirst { it.label == "Rename song" })
            r.drawPopup()
            val host = r.popup
            val insets = IntArray(4)
            host.fieldInsets(insets)
            val k = host.scale
            if (touch) {
                assertTrue(host.entryHeight(0) >= (46 * r.density).toInt())
                assertEquals("the field's view takes the whole row", 0, insets[1] + insets[3])
            } else {
                assertEquals(CartPopupLayout.FIELD_H * k, host.entryHeight(0))
                assertEquals(3 * k, insets[1])
                assertEquals((CartPopupLayout.FIELD_H - 3 - CartPopup.FIELD_BOX) * k, insets[3])
            }
            // The drawn slot sits in the middle of its row either way.
            val l = popupOf(host).layout
            val slotTop = l.lift(0) + 3
            val below = l.height(0) - slotTop - CartPopup.FIELD_BOX
            assertTrue("slot $slotTop above, $below below", kotlin.math.abs(slotTop - below) <= 4)
        }
    }

    @Test fun aSettledFingerSizedPopupAllocatesNothing() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        val thread = Thread.currentThread().id
        val d = devices[3]
        val surface = BlitSurface(RasterSurface(1, 1))
        val counting = object : Surface by surface {
            override val blitsPixels: Boolean get() = true
            override fun blitPixels(argb: IntArray, width: Int, height: Int, left: Float, top: Float, scale: Int) {}
            // The scrim is the one rectangle drawn straight on the surface: Java2D's own cost is not the popup's.
            override fun fillRect(l: Float, t: Float, r: Float, b: Float, color: Int) {}
        }
        val r = CartShellRig(d.width, d.height, d.density, Palette.CARTRIDGE, counting, touch = true)
        r.menus.showControls()
        down(r, 4)
        fun frame() {
            r.popup.prepare(counting, d.width, d.height, false)
            r.popup.draw(counting, d.width, d.height, false)
            r.now += 16
        }
        repeat(200) { frame() }
        var perFrame = Long.MAX_VALUE
        repeat(3) {
            val before = bean.getThreadAllocatedBytes(thread)
            repeat(200) { frame() }
            perFrame = minOf(perFrame, (bean.getThreadAllocatedBytes(thread) - before) / 200)
        }
        println("cartshell-alloc: $perFrame bytes a frame for a finger-sized popup")
        assertTrue("the popup allocates $perFrame bytes a frame", perFrame <= AllocationBudget.bytes)
    }

    @Test fun roomyTouchRowsExplainMenuDestinationsAndRespectRemappedChords() {
        for (touch in listOf(false, true)) {
            val r = rig(devices[3], touch = touch)
            r.drawPane()
            r.host.keymap = Keymap.DEFAULT.with(Control.UNDO, Binding(Keys.BUTTON_C, setOf(Keys.BUTTON_R2)))
                .with(Control.REDO, null)
            r.menus.appMenu()
            r.drawPopup()
            val layout = r.popup.inner.layout
            fun line(label: String) = layout.touchHint(r.popups.top!!.items.indexOfFirst { it.label == label })
            assertEquals(if (touch) "NEW, OPEN, SAVE OR EXPORT" else null, line("Files"))
            assertEquals(if (touch) "SHOWING PATTERN" else null, line("Views / layout"))
            assertEquals(if (touch) "R2+C" else null, line("Undo"))
            assertEquals(null, line("Redo"))
            val zoom = r.popups.top!!.items.indexOfFirst { it.label?.startsWith("Focused view zoom: ") == true }
            assertTrue(layout.label(zoom).endsWith("×"))
            r.popups.choose(zoom)
            r.drawPopup()
            val current = r.popups.top!!.selected
            assertTrue(layout.label(current).contains("CURRENT"))
        }
    }

    private fun down(r: CartShellRig, times: Int) = repeat(times) { r.popups.handleKey(Keys.DPAD_DOWN, true, 0) }

    @Test fun thePopupsHintsSayWhatTheSystemKeyboardDoes() {
        val r = rig(devices[1])
        r.menus.appMenu()
        val files = r.popups.top!!.items.indexOfFirst { it.label == "Files" }
        r.popups.choose(files)
        val rename = r.popups.top!!.items.indexOfFirst { it.label == "Rename song" }
        r.popups.choose(rename)
        r.popups.choose(0) // the field: the layer gives it focus
        r.drawPopup()
        val cart = popupOf(r.popup)
        val texts = (0 until cart.layout.hints).map { cart.layout.hintText(it) }
        assertTrue(texts.toString(), "KEYBOARD" in texts && "CURSOR" in texts)
        assertFalse("DONE" in texts)
    }

    @Test fun theCaretAndSelectionAreWhereTheHostSays() {
        val r = rig(devices[1])
        r.menus.appMenu()
        r.popups.choose(r.popups.top!!.items.indexOfFirst { it.label == "Files" })
        r.popups.choose(r.popups.top!!.items.indexOfFirst { it.label == "Rename song" })
        r.popups.choose(0)
        val value = r.popups.top!!.text!!.value
        r.popup.caret(0, value.length)
        r.drawPopup()
        val all = slateIn(r)
        r.popup.caret(2, 2)
        r.drawPopup()
        assertTrue("the selection shows", all > 0)
        assertEquals("a caret selects nothing", 0, slateIn(r))
    }

    private fun popupOf(host: CartPopupHost): CartPopup {
        val f = CartPopupHost::class.java.getDeclaredField("popup")
        f.isAccessible = true
        return f.get(host) as CartPopup
    }

    /** Slate pixels inside the text field's slot: the selection block. */
    private fun slateIn(r: CartShellRig): Int {
        val s = r.surface as RasterSurface
        val cart = popupOf(r.popup)
        val l = cart.layout
        val p = cart.canvas!!
        val top = l.bodyTop + l.top(0) - cart.scrolled + 3
        var n = 0
        for (y in top + 1 until top + CartPopup.FIELD_BOX - 1) for (x in l.x + CartPopup.FIELD_X + 1 until l.x + l.w / 2) {
            if (s.image.getRGB(p.px(x).toInt(), p.py(y).toInt()) == Cart.SLATE) n++
        }
        return n
    }

}
