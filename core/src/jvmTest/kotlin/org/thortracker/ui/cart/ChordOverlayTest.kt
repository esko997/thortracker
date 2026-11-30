package org.thortracker.ui.cart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.AllocationBudget
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.input.Binding
import org.thortracker.input.Control
import org.thortracker.input.Keymap
import org.thortracker.input.Keys
import org.thortracker.model.Song
import org.thortracker.system.gb.GbSystem
import org.thortracker.system.nes.NesSystem
import org.thortracker.ui.Align
import org.thortracker.ui.Face
import org.thortracker.ui.HostInput
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.RasterSurface
import org.thortracker.ui.Surface

/**
 * The chord overlay a held layer shows after a moment, and the footer's Views hint: what the overlay lists, that it
 * fits every canvas, that Basic waits for it with one wake and no frames, that a press puts it away, and that a
 * settled frame of it builds nothing.
 */
class ChordOverlayTest {
    private class Rig(
        val width: Int, val height: Int, palette: Palette = Palette.CARTRIDGE, zoom: PaneZoom = PaneZoom.NORMAL,
        view: ViewKind = ViewKind.PATTERN, song: Song = GbSystem.demo(), keymap: Keymap = Keymap.DEFAULT,
        val surface: Surface = RasterSurface(width, height),
    ) {
        var now = 5_000L
        var frames = 0
        val wakes = ArrayList<Long>()
        val pane = PaneView(EditorSession(song), ViewState(kind = view).also { it.zoom = zoom }, 1f, surface, { now }, { frames++ }).also {
            it.palette = palette
            it.keymap = keymap
            it.controllerFocused = true
            it.wake = { delay -> wakes += delay }
        }

        init { draw() }

        fun draw() = pane.draw(width, height)

        /** Frames one drawing asked for. */
        fun asked(): Int {
            val before = frames
            draw()
            return frames - before
        }

        /** Holds [layer] as the host would, then draws once the overlay is due. */
        fun hold(layer: Set<Int>): Rig {
            pane.heldModifiers = layer
            pane.layerUsed = false
            draw()
            now += HostInput.CHORD_OVERLAY_MS
            draw()
            return this
        }
    }

    private val sel = setOf(Keys.BUTTON_SELECT)
    private val l2 = setOf(Keys.BUTTON_L2)
    private val r2 = setOf(Keys.BUTTON_R2)
    private val both = setOf(Keys.BUTTON_L2, Keys.BUTTON_R2)
    private val l3 = setOf(Keys.BUTTON_THUMBL)
    private val layers = listOf(sel, l2, r2, both, l3)

    @Test fun itListsExactlyTheHeldLayersChordsForTheFocusedView() {
        for (song in listOf(GbSystem.demo(), NesSystem.demo())) for (view in listOf(ViewKind.PATTERN, ViewKind.INSTRUMENT, ViewKind.SONG, ViewKind.HELP)) {
            for (layer in layers) {
                val rig = Rig(1280, 800, view = view, song = song).hold(layer)
                val expected = Control.entries.filter { c ->
                    val b = Keymap.DEFAULT.binding(c)
                    b != null && b.modifiers == layer && c.appliesIn(view) && (c.shows == null || c.shows in song.system.views)
                }.sortedBy { if (it.host) 0 else 1 }
                val chords = rig.pane.layerChords()
                val what = "${song.system.name} $view ${Keymap.modifiersLabel(layer)}"
                assertEquals(what, expected.map { it.short }, chords.texts.toList())
                assertEquals(what, expected.map { Keymap.buttonName(Keymap.DEFAULT.binding(it)!!.button) }, chords.buttons.toList())
                // A layer with nothing here shows no overlay; the footer says so instead.
                assertEquals(what, expected.isNotEmpty(), rig.pane.chordOverlayShown)
                if (expected.isNotEmpty()) assertEquals(what, expected.size, rig.pane.cartOverlay.shown)
            }
        }
    }

    @Test fun theOverlayFollowsRebinding() {
        val keymap = Keymap.DEFAULT.with(Control.SHOW_SONG, Binding(Keys.BUTTON_C, r2)).with(Control.SHOW_HELP, null)
        val rig = Rig(1280, 800, keymap = keymap).hold(r2)
        val chords = rig.pane.layerChords()
        assertEquals("C", chords.buttons[chords.texts.indexOf("Song")])
        assertFalse(chords.texts.contains("Help"))
        // A new binding while the layer is held is shown at once.
        rig.pane.keymap = Keymap.DEFAULT
        rig.draw()
        assertEquals("A", rig.pane.layerChords().buttons[rig.pane.layerChords().texts.indexOf("Song")])
    }

    @Test fun itFitsAtEveryCanvasSize() {
        // Long names in every layer, and a layer of many chords: still inside the view, above the footer, whole.
        val crowded = Keymap.DEFAULT
            .with(Control.ZOOM_IN, Binding(Keys.BUTTON_START, both))
            .with(Control.ZOOM_OUT, Binding(Keys.BUTTON_L1, both))
            .with(Control.ZOOM_RESET, Binding(Keys.BUTTON_R1, both))
            .with(Control.TOOLBAR, Binding(Keys.BUTTON_THUMBR, both))
        for ((size, zoom) in SIZES) for (keymap in listOf(Keymap.DEFAULT, crowded)) for (layer in layers) for (view in listOf(ViewKind.PATTERN, ViewKind.INSTRUMENT)) {
            val rig = Rig(size.first, size.second, zoom = zoom, view = view, keymap = keymap).hold(layer)
            if (!rig.pane.chordOverlayShown) continue
            val p = rig.pane.px
            val o = rig.pane.cartOverlay
            val what = "${p.w}x${p.h} ${Keymap.modifiersLabel(layer)} $view"
            assertTrue(what, o.x >= 0 && o.x + o.w <= p.w)
            assertTrue(what, o.y - 7 >= 0 && o.y + o.h <= p.h - Cart.FOOTER)
            assertEquals("$what: every chord shows", rig.pane.layerChords().count, o.shown)
        }
    }

    @Test fun basicWaitsWithOneWakeAndNeverAsksForAFrame() {
        val rig = Rig(1024, 768, Palette.CARTRIDGE_BASIC)
        rig.now += 20_000L
        rig.draw()
        assertEquals("at rest", 0, rig.asked())
        rig.wakes.clear()
        rig.pane.heldModifiers = l2
        val start = rig.now
        assertEquals(0, rig.asked())
        assertEquals("one wake, for the moment the overlay is due", listOf(HostInput.CHORD_OVERLAY_MS), rig.wakes)
        assertFalse(rig.pane.chordOverlayShown)
        rig.now = start + 200
        assertEquals(0, rig.asked())
        rig.now = start + HostInput.CHORD_OVERLAY_MS
        assertEquals(0, rig.asked())
        assertTrue(rig.pane.chordOverlayShown)
        rig.now += 3_000L
        assertEquals(0, rig.asked())
        assertEquals(1, rig.wakes.size)
        // A wake that arrives a little early asks once more for what is left, and only once.
        rig.pane.heldModifiers = both
        val again = rig.now
        rig.draw()
        rig.now = again + HostInput.CHORD_OVERLAY_MS - 4
        rig.draw()
        rig.draw()
        assertEquals(listOf(HostInput.CHORD_OVERLAY_MS, HostInput.CHORD_OVERLAY_MS, 4L), rig.wakes)
        assertFalse(rig.pane.chordOverlayShown)
        rig.now += 4
        rig.draw()
        assertTrue(rig.pane.chordOverlayShown)
    }

    @Test fun fullOpensTheWindowInAFewStepsThenSettles() {
        val rig = Rig(1024, 768, Palette.CARTRIDGE)
        rig.pane.heldModifiers = r2
        rig.draw()
        rig.now += HostInput.CHORD_OVERLAY_MS
        assertTrue("opening asks for frames", rig.asked() > 0)
        rig.now += 40
        assertTrue(rig.asked() > 0)
        rig.now += 400
        rig.draw()
        rig.now += 12_000L   // past the cursor's blinking too
        rig.draw()
        assertEquals("settled", 0, rig.asked())
        assertTrue(rig.pane.chordOverlayShown)
    }

    @Test fun fullAndBasicAreTheSamePixelsOnceOpen() {
        fun still(palette: Palette): IntArray {
            val rig = Rig(1024, 768, palette).hold(both)
            rig.now += 12_000L
            rig.draw()
            val image = (rig.surface as RasterSurface).image
            return image.getRGB(0, 0, rig.width, rig.height, null, 0, rig.width)
        }
        assertTrue(still(Palette.CARTRIDGE).contentEquals(still(Palette.CARTRIDGE_BASIC)))
    }

    @Test fun aPressPutsItAwayUntilTheNextHold() {
        val rig = Rig(1280, 800).hold(r2)
        assertTrue(rig.pane.chordOverlayShown)
        // The host says a button was pressed in the layer (a chord ran): the overlay goes.
        rig.pane.layerUsed = true
        rig.draw()
        assertFalse(rig.pane.chordOverlayShown)
        rig.now += 2_000L
        rig.draw()
        assertFalse(rig.pane.chordOverlayShown)
        // A new hold starts again.
        rig.hold(both)
        assertTrue(rig.pane.chordOverlayShown)
        rig.pane.heldModifiers = emptySet()
        rig.draw()
        assertFalse(rig.pane.chordOverlayShown)
    }

    @Test fun aPaneWithoutTheControllerNeverShowsIt() {
        val rig = Rig(1280, 800)
        rig.pane.controllerFocused = false
        rig.hold(l2)
        assertFalse(rig.pane.chordOverlayShown)
    }

    @Test fun theOriginalLooksShowItWhenTheirHintBarIsShortAndTheirBarNamesTheViewsMenu() {
        val texts = ArrayList<String>()
        val surface = object : Surface {
            override fun fillRect(l: Float, t: Float, r: Float, b: Float, color: Int) {}
            override fun fillRound(l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) {}
            override fun strokeRect(l: Float, t: Float, r: Float, b: Float, color: Int, width: Float, radius: Float) {}
            override fun line(x0: Float, y0: Float, x1: Float, y1: Float, color: Int, width: Float) {}
            override fun fillCircle(cx: Float, cy: Float, radius: Float, color: Int) {}
            override fun strokeCircle(cx: Float, cy: Float, radius: Float, color: Int, width: Float) {}
            override fun polyline(xs: FloatArray, ys: FloatArray, count: Int, color: Int, width: Float) {}
            override fun text(s: String, x: Float, top: Float, h: Float, color: Int, face: Face, bold: Boolean, size: Float, align: Align) { texts += s }
            override fun textWidth(s: String, face: Face, bold: Boolean, size: Float) = s.length * size / 2
        }
        val rig = Rig(640, 480, Palette.SLATE, surface = surface)
        texts.clear()
        rig.draw()
        assertEquals("the Views hint leads the hint bar", listOf("L2+R2", "Views"), texts.dropWhile { it != "L2+R2" }.take(2))
        rig.hold(both)
        assertTrue("a narrow bar cannot show the layer whole", rig.pane.chordOverlayShown)
        texts.clear()
        rig.draw()
        assertTrue(texts.toString(), "With L2+R2 held" in texts && "Tap L2+R2 alone for the Views menu" in texts)
        for (text in rig.pane.layerChords().texts) assertTrue(text, texts.any { it.startsWith(text.take(4)) })
        assertFalse("while a layer is held the bar shows its chords", texts.contains("Views"))
        // Where the bar shows every chord of the layer, the original look keeps to it.
        val wide = Rig(1920, 1080, Palette.SLATE, surface = surface).hold(r2)
        assertFalse(wide.pane.chordOverlayShown)
    }

    @Test fun theCartridgeFooterLeadsWithTheViewsHintAtTheNarrowestCanvas() {
        for ((size, zoom) in SIZES) {
            val rig = Rig(size.first, size.second, zoom = zoom)
            rig.pane.battery = PaneView.Battery(64, false)
            rig.pane.session.note("A long status message that takes the footer's right half for itself")
            rig.draw()
            val p = rig.pane.px
            val image = (rig.surface as RasterSurface).image
            // The cap of "L2+R2" starts the footer: its top row is the cap's colour.
            val y = p.h - Cart.FOOTER + 2
            fun at(x: Int) = image.getRGB(p.px(x).toInt() + p.k / 2, p.py(y).toInt() + p.k / 2)
            assertEquals("${p.w}x${p.h}", Cart.FOG, at(6))
            assertEquals("${p.w}x${p.h}", Cart.FOG, at(5 + p.capWidth("L2+R2") - 2))
            // Holding a layer swaps it for that layer's chords.
            rig.pane.heldModifiers = r2
            rig.draw()
            assertTrue(rig.pane.currentHints().none { it.text == "Views" })
        }
    }

    @Test fun aSettledFrameOfTheOverlayBuildsNothing() {
        val bean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean
        assumeTrue("needs per-thread allocation counts", bean != null && bean.isThreadAllocatedMemorySupported)
        val heavy = ArrayList<String>()
        // Only rectangles reach a surface, and a raster's own drawing allocates: count them instead.
        val canvas = object : Surface {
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
        for ((size, zoom) in SIZES) for (layer in listOf(sel, l2, r2, both)) {
            val rig = Rig(size.first, size.second, zoom = zoom, surface = canvas).hold(layer)
            val p = rig.pane.px
            val bottom = p.h - Cart.FOOTER
            fun frame() { if (rig.pane.chordOverlayDue()) rig.pane.cartOverlay.draw(p, bottom, rig.pane.layerChords()) }
            repeat(300) { frame() }
            val thread = Thread.currentThread().id
            var perFrame = Long.MAX_VALUE
            repeat(3) {
                val before = bean!!.getThreadAllocatedBytes(thread)
                repeat(200) { frame() }
                perFrame = minOf(perFrame, (bean.getThreadAllocatedBytes(thread) - before) / 200)
            }
            if (perFrame > AllocationBudget.bytes) heavy += "${p.w}x${p.h} ${Keymap.modifiersLabel(layer)}: $perFrame bytes a frame"
        }
        assertTrue(heavy.joinToString("; "), heavy.isEmpty())
    }

    private companion object {
        val SIZES = listOf(
            (1024 to 768) to PaneZoom.NORMAL,
            (1280 to 800) to PaneZoom.NORMAL,
            (1920 to 1080) to PaneZoom.NORMAL,
            (1240 to 1080) to PaneZoom.NORMAL,
            (1280 to 800) to PaneZoom.SMALL,
            (640 to 480) to PaneZoom.NORMAL,
        )
    }
}
