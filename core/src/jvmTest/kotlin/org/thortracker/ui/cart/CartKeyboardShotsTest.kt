package org.thortracker.ui.cart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.Selection
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.model.Song
import org.thortracker.model.Tuning
import org.thortracker.system.gb.GbSystem
import org.thortracker.system.nes.NesSystem
import org.thortracker.system.opl3.Opl3System
import org.thortracker.ui.PaneView
import org.thortracker.ui.Palette
import org.thortracker.ui.RasterSurface
import java.io.File

/**
 * Draws the Cartridge Keyboard view into PNG files for every device canvas, to look at next to the classic view of
 * the same state. Opt-in like [org.thortracker.ui.UiShotsTest]: it runs only when the environment variable
 * `UI_SHOTS` is `1`.
 *
 * Files are named `cartkeys-<screen>-<display>-<palette>.png` in `build/ui-shots` (or `UI_SHOTS_DIR`). A resting
 * screen must be the same picture in Cartridge and Cartridge basic, which the test also checks.
 */
class CartKeyboardShotsTest {
    private class Display(val id: String, val width: Int, val height: Int, val density: Float, val zoom: PaneZoom = PaneZoom.NORMAL)

    /**
     * One screen: a song, the pane state that shows it, what happens to the pane once it has been drawn ([act]) and
     * how long after that the picture is taken ([afterMs]; a minute shows the settled screen).
     */
    private class Screen(
        val id: String,
        val song: () -> Song,
        val state: () -> ViewState = { ViewState(kind = ViewKind.KEYBOARD) },
        val afterMs: Long = 60_000L,
        val focused: Boolean = true,
        val act: (PaneView) -> Unit = {},
    )

    @Test
    fun rendersTheKeyboardView() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        System.setProperty("java.awt.headless", "true")
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile
        val only = System.getenv("UI_SHOTS_ONLY")
        for (display in DISPLAYS) for (screen in SCREENS) {
            if (only != null && !screen.id.contains(only)) continue
            val shots = PALETTES.map { palette ->
                render(screen, display, palette).also { shot ->
                    val file = shot.writePng(File(dir, "cartkeys-${screen.id}-${display.id}-${palette.id}.png"))
                    println("ui-shot ${file.path}")
                    assertTrue("${file.name} is blank", distinctColours(shot) > 8)
                }
            }
            // Basic is the same pixels with no motion: a settled screen must not differ at all.
            if (screen.afterMs >= 60_000L) assertEquals("${screen.id} on ${display.id}: Basic differs from Full at rest", 0, differing(shots[0], shots[1]))
        }
        // The classic view of the same states on one display, to check nothing went missing.
        for (screen in SCREENS) {
            if (screen.afterMs < 60_000L || (only != null && !screen.id.contains(only))) continue
            for (display in listOf(DISPLAYS[0], DISPLAYS[3])) {
                val file = render(screen, display, Palette.SLATE).writePng(File(dir, "cartkeys-${screen.id}-${display.id}-classic.png"))
                println("ui-shot ${file.path}")
            }
        }
    }

    private fun render(screen: Screen, display: Display, palette: Palette): RasterSurface {
        val surface = RasterSurface(display.width, display.height)
        var now = 0L
        val state = screen.state().also { it.zoom = display.zoom }
        val pane = PaneView(EditorSession(screen.song()), state, display.density, surface, { now }, {})
        pane.palette = palette
        drawn = display
        pane.controllerFocused = screen.focused
        pane.draw(display.width, display.height)
        now = 1_000L
        pane.draw(display.width, display.height)
        // The frame after the act notices it and starts whatever shows it; the picture is taken afterMs later.
        screen.act(pane)
        pane.draw(display.width, display.height)
        now += screen.afterMs
        surface.clear()
        pane.draw(display.width, display.height)
        return surface
    }

    private fun distinctColours(s: RasterSurface): Int {
        val seen = HashSet<Int>()
        for (y in 0 until s.height step 4) for (x in 0 until s.width step 4) seen += s.image.getRGB(x, y)
        return seen.size
    }

    private fun differing(a: RasterSurface, b: RasterSurface): Int {
        var n = 0
        for (y in 0 until a.height) for (x in 0 until a.width) if (a.image.getRGB(x, y) != b.image.getRGB(x, y)) n++
        return n
    }

    private companion object {
        val DISPLAYS = listOf(
            Display("brick", 1024, 768, 2f),
            Display("deck", 1280, 800, 1f),
            Display("thor-top", 1920, 1080, 2f),
            Display("thor-bottom", 1240, 1080, 2f),
            Display("deck-small", 1280, 800, 1f, PaneZoom.SMALL),
        )
        val PALETTES = listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)

        fun keys(block: ViewState.() -> Unit = {}) = { ViewState(kind = ViewKind.KEYBOARD).apply(block) }

        /** The write position: far enough into the demo's first pattern that the roll has notes to show. */
        fun PaneView.writeAt(row: Int, channel: Int = state.channel, order: Int = 0) {
            session.select(Selection(order = order, row = row, channel = channel, instrument = state.instrument))
        }

        /** The display being drawn, for acts that draw a frame of their own between two inputs. */
        var drawn: Display? = null

        fun PaneView.redraw() = drawn!!.let { draw(it.width, it.height) }

        /** A finger at hundredths of the canvas: 85 down is on the white keys only, 50 is among the black. */
        fun PaneView.finger(x: Int, y: Int) = touchDown(px.px(px.w * x / 100) + 1f, px.py(px.h * y / 100) + 1f)

        val SCREENS = listOf(
            Screen("listen", { GbSystem.demo() }, keys { kbKey = 4 }),
            Screen("write", { GbSystem.demo() }, keys { entryMode = true; kbKey = 7 }) { it.writeAt(13) },
            // The roll at the song's first rows, and where an order follows another.
            Screen("roll-start", { GbSystem.demo() }, keys { entryMode = true; kbKey = 7 }) { it.writeAt(2) },
            Screen("roll-order", { GbSystem.demo() }, keys { entryMode = true; kbKey = 7; channel = 2 }) { it.writeAt(3, 2, order = 1) },
            // The settings strip has the cursor: on the sound, and on the mode with A held.
            Screen("strip-sound", { GbSystem.demo() }, keys { kbRow = 0; kbField = 2; entryMode = true }) { it.writeAt(4) },
            Screen("strip-mode-held", { GbSystem.demo() }, keys { kbRow = 0; kbField = 0 }) { it.press(Action.EDIT) },
            // A held on a white key in Listen, X on a black key in Write (X only ever listens).
            Screen("held-white", { GbSystem.demo() }, keys { kbKey = 4 }) { it.press(Action.EDIT) },
            Screen("held-black", { GbSystem.demo() }, keys { kbKey = 6; entryMode = true }) { it.writeAt(13); it.press(Action.AUDITION) },
            // The highest and lowest octaves: keys past the chip's range are gaps.
            Screen("top-octave", { GbSystem.demo() }, keys { kbKey = 23 }) { it.state.octave = it.controller.keyboardOctaves().last },
            Screen("low-octave", { Opl3System.demo() }, keys { kbKey = 2; entryMode = true }) { it.state.octave = it.controller.keyboardOctaves().first; it.writeAt(9) },
            // A sample channel: every mapped key names its recording.
            Screen("samples", { NesSystem.demo() }, keys { channel = 4; instrument = 10; octave = 3; kbKey = 9 }),
            Screen("samples-write", { NesSystem.demo() }, keys { channel = 4; instrument = 10; octave = 3; kbKey = 8; entryMode = true }) { it.writeAt(14, 4) },
            Screen("tuned", { GbSystem.demo() }, keys { entryMode = true; kbKey = 12 }) {
                it.session.setTuning(Tuning("Quarter-comma meantone", listOf(76.0, 193.2, 310.3, 386.3, 503.4, 579.5, 696.6, 772.6, 889.7, 1006.8, 1082.9, 1200.0)))
                it.session.note(null)
                it.writeAt(20)
            },
            // Another display has the controller.
            Screen("unfocused", { GbSystem.demo() }, keys { kbKey = 14; channel = 2 }, focused = false),
            // Fingers: on a white key, and on the right half of the octave cell.
            Screen("touch-key", { GbSystem.demo() }, keys { entryMode = true }, act = { it.writeAt(13); it.finger(50, 85) }),
            Screen("touch-octave", { GbSystem.demo() }, keys(), act = { it.finger(81, 14) }),
            // Full-tier motion caught in flight.
            Screen("strike-flash", { GbSystem.demo() }, keys { kbKey = 9 }, afterMs = 30L) { it.press(Action.EDIT) },
            Screen("strike-sparks", { GbSystem.demo() }, keys { kbKey = 9 }, afterMs = 110L) { it.press(Action.EDIT) },
            Screen("strike-black", { GbSystem.demo() }, keys { kbKey = 10 }, afterMs = 30L) { it.press(Action.EDIT) },
            Screen("afterglow", { GbSystem.demo() }, keys { kbKey = 9 }, afterMs = 60L) { it.press(Action.EDIT); it.redraw(); it.release(Action.EDIT) },
            Screen("written", { GbSystem.demo() }, keys { kbKey = 9; entryMode = true }, afterMs = 60L) { it.writeAt(13); it.press(Action.EDIT); it.redraw(); it.release(Action.EDIT) },
            Screen("mode-flip", { GbSystem.demo() }, keys { kbRow = 0; kbField = 0 }, afterMs = 40L) { it.press(Action.EDIT); it.release(Action.EDIT) },
        )
    }
}
