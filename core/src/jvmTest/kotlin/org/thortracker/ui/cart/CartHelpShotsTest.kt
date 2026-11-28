package org.thortracker.ui.cart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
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
import org.thortracker.ui.PaneView
import org.thortracker.ui.Palette
import org.thortracker.ui.RasterSurface
import java.io.File

/**
 * Draws the Cartridge Help view into PNG files for every device canvas, next to the classic view of the same state.
 * Opt-in like [org.thortracker.ui.UiShotsTest]: it runs only when the environment variable `UI_SHOTS` is `1`.
 *
 * Files are named `carthelp-<screen>-<display>-<palette>.png` in `build/ui-shots` (or `UI_SHOTS_DIR`). A resting
 * screen must be the same picture in Cartridge and Cartridge basic, which the test also checks.
 */
class CartHelpShotsTest {
    private class Display(val id: String, val width: Int, val height: Int, val density: Float, val zoom: PaneZoom = PaneZoom.NORMAL)

    private class Screen(
        val id: String,
        val song: () -> Song,
        val state: () -> ViewState,
        val afterMs: Long = 60_000L,
        val focused: Boolean = true,
        val keymap: Keymap = Keymap.DEFAULT,
        val act: (PaneView) -> Unit = {},
    )

    @Test
    fun rendersTheHelpView() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        System.setProperty("java.awt.headless", "true")
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile
        val only = System.getenv("UI_SHOTS_ONLY")
        for (display in DISPLAYS) for (screen in SCREENS) {
            if (only != null && !screen.id.contains(only)) continue
            val shots = PALETTES.map { palette ->
                render(screen, display, palette).also { shot ->
                    val file = shot.writePng(File(dir, "carthelp-${screen.id}-${display.id}-${palette.id}.png"))
                    println("ui-shot ${file.path}")
                    assertTrue("${file.name} is blank", distinctColours(shot) > 4)
                }
            }
            // Basic is the same pixels with no motion: a settled screen must not differ at all.
            if (screen.afterMs >= 60_000L) assertEquals("${screen.id} on ${display.id}: Basic differs from Full at rest", 0, differing(shots[0], shots[1]))
        }
        // The classic view of the same states, to check nothing went missing.
        for (display in listOf(DISPLAYS[0], DISPLAYS[1])) for (screen in SCREENS) {
            if (screen.afterMs < 60_000L || (only != null && !screen.id.contains(only))) continue
            val file = render(screen, display, Palette.SLATE).writePng(File(dir, "carthelp-${screen.id}-${display.id}-classic.png"))
            println("ui-shot ${file.path}")
        }
    }

    /** The letters Help added to the font, in the sentences that need them, as `carthelp-glyphs.png`. */
    @Test
    fun rendersTheGlyphsHelpNeeds() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        val surface = RasterSurface(1023, 720)
        val p = Px(surface).also { it.begin(1023, 720, PaneZoom.NORMAL, full = false, nowMs = 0) }
        p.frame(0, 0, p.w, p.h)
        val lines = listOf(
            "✛ Move the cursor    A hold+✛    $4011    a ≈ b, a ≠ b, a ≥ b, a − b",
            "Shapes: \\\\ saw, \\___ decay, \\/\\/ triangle, \\‾‾, ////, /‾‾",
            "/\\/\\, /___    one ramp = 128 µs × period at 8 MHz",
            "×½, ×1 … ×15    period ±1 (A+↑↓: × 2 / ÷ 2)",
            "Accent this row’s attacks    SAM Coupé (SAA1099)",
        )
        for ((i, line) in lines.withIndex()) p.text(line, 8, 8 + i * 11, Cart.BONE)
        var x = 8
        for (keys in listOf("✛", "A+✛", "SEL+✛", "—", "KEY F", "BTN 3")) x += p.cap(x, 70, keys, p.capColour(keys)) + 4
        p.text("$\\µ½é÷’‾−≈≠≥✛", 8, 90, Cart.GOLD, 2)
        val file = surface.writePng(File(File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile, "carthelp-glyphs.png"))
        println("ui-shot ${file.path}")
    }

    private fun render(screen: Screen, display: Display, palette: Palette): RasterSurface {
        val surface = RasterSurface(display.width, display.height)
        var now = 0L
        val state = screen.state().also { it.zoom = display.zoom }
        val pane = PaneView(EditorSession(screen.song()), state, display.density, surface, { now }, {})
        pane.palette = palette
        pane.keymap = screen.keymap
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

        fun help(page: Int, scroll: Int = 0) = { ViewState(kind = ViewKind.HELP, helpPage = page, scroll = scroll) }

        /** Chords moved onto longer buttons, the page-turning buttons made chords, and no view chord left bound. */
        val REBOUND: Keymap = Control.entries.filter { it.shows != null }.fold(
            Keymap.DEFAULT
                .with(Control.PREV_CHANNEL, Binding(Keys.BUTTON_L1, setOf(Keys.BUTTON_SELECT)))
                .with(Control.NEXT_CHANNEL, Binding(Keys.BUTTON_R1, setOf(Keys.BUTTON_SELECT)))
                .with(Control.OCTAVE_DOWN, null).with(Control.OCTAVE_UP, null)
                .with(Control.ZOOM_IN, Binding(Keys.DPAD_UP, setOf(Keys.BUTTON_L2, Keys.BUTTON_R2))),
        ) { map, control -> map.with(control, null) }

        val SCREENS = listOf(
            Screen("controls", { GbSystem.demo() }, help(0)),
            Screen("controls-pattern", { GbSystem.demo() }, help(0, 60)),
            Screen("controls-end", { GbSystem.demo() }, help(0, 9_999)),
            Screen("controls-opl3", { Opl3System.demo() }, help(0, 45)),
            Screen("controls-rebound", { GbSystem.demo() }, help(0, 12), keymap = REBOUND),
            Screen("effects", { GbSystem.demo() }, help(1)),
            Screen("effects-opl3", { Opl3System.demo() }, help(1, 8)),
            Screen("check", { GbSystem.demo() }, help(2)),
            // An effect hUGE cannot export on Noise, and a note delayed past the end of its row: a problem and a
            // thing worth checking.
            Screen("check-problems", { GbSystem.demo() }, help(2)) {
                it.session.setCell(0, 3, 2, Cell(46, 3, 1, 0x10))
                it.session.setCell(0, 0, 3, Cell(40, 1, 7, 0x20))
                it.session.note(null)
            },
            Screen("about", { GbSystem.demo() }, help(3)),
            Screen("about-end", { GbSystem.demo() }, help(3, 9_999)),
            Screen("unfocused", { GbSystem.demo() }, help(1, 4), focused = false),
            // Full-tier motion caught in flight: a page being turned, and a scrolled page still arriving.
            Screen("turning", { GbSystem.demo() }, help(0), afterMs = 60L) { it.press(Action.RIGHT) },
            Screen("sliding", { GbSystem.demo() }, help(0, 9), afterMs = 30L) { it.press(Action.DOWN) },
        )
    }
}
