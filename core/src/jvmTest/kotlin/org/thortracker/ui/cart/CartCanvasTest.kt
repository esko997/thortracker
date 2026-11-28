package org.thortracker.ui.cart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.system.gb.GbSystem
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.Surface
import org.thortracker.input.Keymap
import org.thortracker.ui.RasterSurface
import java.io.File

class CartCanvasTest {
    private fun canvas(width: Int, height: Int, zoom: PaneZoom = PaneZoom.NORMAL): Px =
        Px(RasterSurface(width, height)).also { it.begin(width, height, zoom, full = false, nowMs = 0) }

    @Test fun eachDeviceGetsTheLargestScaleThatKeepsTheMinimumCanvas() {
        fun size(p: Px) = "${p.k}x ${p.w}x${p.h}"
        assertEquals("3x 341x256", size(canvas(1024, 768)))   // Brick
        assertEquals("3x 426x266", size(canvas(1280, 800)))   // Deck
        assertEquals("4x 480x270", size(canvas(1920, 1080)))  // Thor top
        assertEquals("3x 413x360", size(canvas(1240, 1080)))  // Thor bottom
        assertEquals("2x 640x400", size(canvas(1280, 800, PaneZoom.SMALL)))
        assertEquals("3x 426x266", size(canvas(1280, 800, PaneZoom.LARGEST)))
        assertEquals("1x 200x150", size(canvas(200, 150, PaneZoom.SMALL)))
    }

    @Test fun touchesMapBackToTheCanvasPixelTheyLandOn() {
        val p = canvas(1280, 800) // 426 x 266 at 3x leaves 2 px over each way: 1 px margins
        assertEquals(0, p.lx(1f)); assertEquals(0, p.lx(3.9f)); assertEquals(1, p.lx(4f))
        assertEquals(265, p.ly(798.9f))
        assertEquals(1f + 10 * 3, p.px(10), 0f)
    }

    @Test fun everyGlyphFitsItsCellAndTextHasNoTrailingGap() {
        for (ch in ' '..'~') {
            if (!CartFont.has(ch)) continue
            for (run in CartFont.runs(ch)) {
                val row = run shr 8; val x = (run shr 4) and 15; val len = run and 15
                assertTrue("$ch row $row", row in 0..7)
                assertTrue("$ch run $x+$len", len >= 1 && x + len <= 5)
            }
        }
        assertEquals(0, CartFont.width(""))
        assertEquals(5, CartFont.width("A"))
        assertEquals(34, CartFont.width("C-4", 2))
    }

    @Test fun everyDefaultControllerLabelAndPlainSentenceCanBeDrawn() {
        val missing = HashSet<Char>()
        val labels = Keymap.DEFAULT.let { map -> org.thortracker.input.Control.entries.map { map.label(it) } }
        for (s in labels + "The quick brown fox jumps over the lazy dog, 0123456789: A-4 C#5 100% (ok) [x] a/b + c = d!?")
            for (ch in s) if (!CartFont.has(ch)) missing += ch
        assertTrue("no glyph for: $missing", missing.isEmpty())
    }

    @Test fun fitCutsWithAnEllipsis() {
        val p = canvas(1024, 768)
        assertEquals("Hello", p.fit("Hello", 29))
        assertEquals("Hel…", p.fit("Hello", 28))
        assertEquals("", p.fit("Hello", 5))
        assertEquals("Circuit…", p.fit("Circuit bend", 53))
    }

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

    @Test fun aSurfaceThatTakesOneImageShowsExactlyWhatTheRectanglesWould() {
        for (kind in listOf(ViewKind.PATTERN, ViewKind.SONG, ViewKind.INSTRUMENT, ViewKind.WAVE, ViewKind.KEYBOARD, ViewKind.HELP, ViewKind.SKETCH)) {
            for ((width, height) in listOf(1024 to 768, 1280 to 800)) {
                fun draw(surface: Surface) {
                    var now = 0L
                    val pane = PaneView(EditorSession(GbSystem.demo()), ViewState(kind = kind), 1f, surface, { now }, {})
                    pane.palette = Palette.CARTRIDGE
                    pane.controllerFocused = true
                    pane.draw(width, height)
                    now = 60_000L
                    pane.draw(width, height)
                }
                val direct = RasterSurface(width, height).also { draw(it) }
                val blit = BlitSurface(RasterSurface(width, height)).also { draw(it) }
                assertEquals("$kind: one image a frame", 2, blit.blits)
                for (y in 0 until height) for (x in 0 until width) {
                    if (direct.image.getRGB(x, y) != blit.inner.image.getRGB(x, y)) throw AssertionError("$kind ${width}x$height differs at $x,$y")
                }
            }
        }
    }

    /** Draws the parts sheet to `build/ui-shots/cart-parts.png` when `UI_SHOTS=1`, to look at next to the rulebook page. */
    @Test fun rendersThePartsSheet() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        val surface = RasterSurface(1023, 750)
        val p = Px(surface).also { it.begin(1023, 750, PaneZoom.NORMAL, full = true, nowMs = 0) }
        p.rect(0, 0, p.w, p.h, Cart.NIGHT)
        var y = 5
        fun head(t: String) { p.text(t, 6, y, Cart.FOG); y += 11 }
        head("FRAMES: PANEL, SELECTED")
        p.frame(6, y, 78, 22); p.text("PANEL", 12, y + 8, Cart.BONE)
        p.frame(89, y, 78, 22, Cart.SLATE, Cart.GOLD); p.text("SELECTED", 95, y + 8, Cart.BONE)
        y += 28
        head("BUTTON CAPS")
        var x = 6
        for ((keys, label) in listOf("A" to "WRITE", "B" to "CLEAR", "X" to "LISTEN", "L1 R1" to "SOUND", "L2+A" to "UNDO", "←→" to "MOVE")) {
            x += p.cap(x, y, keys, p.capColour(keys)) + 3
            p.text(label, x, y + 1, Cart.BONE); x += p.textWidth(label) + 9
        }
        y += 15
        head("SLIDER: AT REST, FOCUSED, JUST CHANGED")
        for (i in 0..2) {
            val left = 6 + i * 111
            p.rowHead(left, y, 105, "VOLUME", (5 + i * 4).toString(), i > 0, i == 2)
            p.slider(left + 12, y + 15, 87, 0, 15, 5 + i * 4, if (i == 2) 0.6f else 0f)
        }
        y += 35
        head("CHOICE CHIPS, TWO-SIDED AND LONG SLIDERS")
        for (d in 0..3) { p.chip(6 + d * 30, y, 27, d == 2); p.pulse(10 + d * 30, y + 4, 19, 6, floatArrayOf(.125f, .25f, .5f, .75f)[d], if (d == 2) Cart.INK else Cart.FOG, 9) }
        p.slider(140, y, 87, -4, 4, -2); p.slider(240, y, 90, 0, 127, 42)
        y += 20
        head("METER, CURSOR, POINTER")
        p.meter(6, y + 1, 0, 6, Cart.lane(0)); p.meter(42, y + 1, 3, 6, Cart.lane(0)); p.meter(78, y + 1, 6, 6, Cart.lane(0))
        p.text("C-4", 128, y + 1, Cart.lane(1)); p.cursor(126, y - 1, 22, 11, false)
        p.text("C-4", 164, y + 1, Cart.lane(1)); p.cursor(162, y - 1, 22, 11, true)
        p.text("►", 204, y + 1, Cart.GOLD); p.text("CONTROL", 212, y + 1, Cart.GOLD)
        y += 16
        head("TYPE")
        p.text("ABCDEFGHIJKLMNOPQRSTUVWXYZ 0123456789", 6, y, Cart.BONE); y += 10
        p.text("abcdefghijklmnopqrstuvwxyz -+./:?%<>#!,;'", 6, y, Cart.BONE); y += 10
        p.text("\"()[]=*_&|~@·…×↑↓←→►◀▲▼■♪♯♭", 6, y, Cart.BONE); y += 10
        p.text("Hollow and reedy; fades out in 0.33 s.", 6, y, Cart.BONE); y += 11
        p.text("C-4 150", 6, y, Cart.GOLD, 2); y += 20
        head("COLOUR ROLES AND LANES")
        val roles = listOf(Cart.NIGHT, Cart.DUSK, Cart.DEEP, Cart.SLATE, Cart.FOG, Cart.BONE, Cart.GOLD, Cart.WHITE)
        for ((i, colour) in roles.withIndex()) { p.rect(6 + i * 41, y, 37, 10, Cart.INK); p.rect(7 + i * 41, y + 1, 35, 8, colour) }
        y += 13
        for (i in 0..7) { p.rect(6 + i * 41, y, 37, 10, Cart.INK); p.rect(7 + i * 41, y + 1, 35, 8, Cart.lane(i)) }
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile
        println("ui-shot ${surface.writePng(File(dir, "cart-parts.png")).path}")
    }
}
