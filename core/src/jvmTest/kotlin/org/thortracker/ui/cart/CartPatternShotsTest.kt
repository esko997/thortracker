package org.thortracker.ui.cart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.audio.PlaybackPosition
import org.thortracker.editor.Action
import org.thortracker.editor.Clip
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.model.Cell
import org.thortracker.model.Scale
import org.thortracker.model.ScaleKind
import org.thortracker.model.Song
import org.thortracker.model.Tuning
import org.thortracker.system.gb.GbSystem
import org.thortracker.system.nes.NesEpsmSystem
import org.thortracker.system.opl3.Opl3System
import org.thortracker.system.sid.SidSystem
import org.thortracker.system.studio.StudioSound
import org.thortracker.ui.PaneView
import org.thortracker.ui.Palette
import org.thortracker.ui.RasterSurface
import java.io.File

/**
 * Draws the Cartridge Pattern view into PNG files for every device canvas, to look at next to the mockup
 * (docs/prototypes/ui-directions/cartridge.html) and next to the classic view of the same state. Opt-in like
 * [org.thortracker.ui.UiShotsTest]: it runs only when the environment variable `UI_SHOTS` is `1`.
 *
 * Files are named `cartpat-<screen>-<display>-<palette>.png` in `build/ui-shots` (or `UI_SHOTS_DIR`). A resting
 * screen must be the same picture in Cartridge and Cartridge basic, which the test also checks.
 */
class CartPatternShotsTest {
    private class Display(val id: String, val width: Int, val height: Int, val density: Float, val zoom: PaneZoom = PaneZoom.NORMAL)

    /**
     * One screen: a song, the pane state that shows it, what happens to the pane once it has been drawn ([act], for
     * playback and edits) and how long after that the picture is taken ([afterMs]; a minute shows the settled screen).
     */
    private class Screen(
        val id: String,
        val song: () -> Song,
        val state: () -> ViewState = { ViewState(kind = ViewKind.PATTERN) },
        val afterMs: Long = 60_000L,
        val focused: Boolean = true,
        val act: (PaneView) -> Unit = {},
    )

    @Test
    fun rendersThePatternView() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        System.setProperty("java.awt.headless", "true")
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile
        val only = System.getenv("UI_SHOTS_ONLY")
        for (display in DISPLAYS) for (screen in SCREENS) {
            if (only != null && !screen.id.contains(only)) continue
            val shots = PALETTES.map { palette ->
                render(screen, display, palette).also { shot ->
                    val file = shot.writePng(File(dir, "cartpat-${screen.id}-${display.id}-${palette.id}.png"))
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
            val file = render(screen, DISPLAYS[1], Palette.SLATE).writePng(File(dir, "cartpat-${screen.id}-${DISPLAYS[1].id}-classic.png"))
            println("ui-shot ${file.path}")
        }
    }

    private fun render(screen: Screen, display: Display, palette: Palette): RasterSurface {
        val surface = RasterSurface(display.width, display.height)
        var now = 0L
        val state = screen.state().also { it.zoom = display.zoom }
        val pane = PaneView(EditorSession(screen.song()), state, display.density, surface, { now }, {})
        pane.palette = palette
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

        fun pattern(block: ViewState.() -> Unit = {}) = { ViewState(kind = ViewKind.PATTERN).apply(block) }

        val SCREENS = listOf(
            Screen("gb-rest", { GbSystem.demo() }),
            Screen("gb-play", { GbSystem.demo() }) { it.playback = PlaybackPosition(playing = true, order = 0, row = 12) },
            Screen("gb-select", { GbSystem.demo() }, pattern { mark = true; markRow = 4; markChannel = 0; row = 10; channel = 2 }),
            Screen("gb-collapsed", { GbSystem.demo() }, pattern { collapsedChannels = setOf(1); channel = 2; row = 6 }),
            Screen("gb-effect", { GbSystem.demo() }, pattern { field = 3; row = 2 }),
            Screen("gb-panel", { GbSystem.demo() }, pattern { scalePanel = true; scaleField = 1 }) {
                it.session.apply("Scale") { s -> s.copy(patterns = s.patterns.mapIndexed { i, p -> if (i == 0) p.copy(scale = Scale(2, ScaleKind.NATURAL_MINOR), length = 48) else p }) }
            },
            // Everything a pattern can be marked with at once: a parked, looping order, notes moved by Fit, a cell
            // with a problem under the cursor, and a pattern cut short.
            Screen("gb-marks", { GbSystem.demo() }, pattern { channel = 3; row = 2; field = 3 }) {
                it.session.apply("Marks") { s ->
                    s.copy(parkedOrders = listOf(0, 2), patterns = s.patterns.mapIndexed { i, p -> if (i == 0) p.copy(scale = Scale(2, ScaleKind.MAJOR), length = 40) else p })
                }
                it.controller.fitPatternToScale()
                it.session.setCell(0, 3, 2, Cell(46, 3, 1, 0x10))
                it.session.note(null)
                it.playback = PlaybackPosition(playing = true, order = 0, row = 5, looping = true)
            },
            // Another display has the controller; the cursor is on an empty effect, and cells are on the clipboard.
            Screen("gb-fxlist", { GbSystem.demo() }, pattern { field = 2; row = 1; channel = 1 }, focused = false) {
                it.session.hold(Clip.Cells(List(2) { List(8) { Cell.BLANK } }))
            },
            // This pattern is playing, but from another order.
            Screen("gb-elsewhere", { GbSystem.demo() }, pattern { order = 1; followPlayback = false }) { it.playback = PlaybackPosition(playing = true, order = 3, row = 6) },
            // A pattern cut to 16 rows: the grid ends with a line and the rest of the view stays empty.
            Screen("gb-short", { GbSystem.demo() }, pattern { row = 14 }) { it.session.setPatternLength(0, 16); it.session.note(null) },
            // A is held on a note: the cursor is white and the lane sounds.
            Screen("gb-held", { GbSystem.demo() }, pattern { row = 6 }) { it.press(Action.EDIT) },
            Screen("gb-tuned", { GbSystem.demo() }, pattern { row = 6 }) {
                it.session.setTuning(Tuning("Quarter-comma meantone", listOf(76.0, 193.2, 310.3, 386.3, 503.4, 579.5, 696.6, 772.6, 889.7, 1006.8, 1082.9, 1200.0)))
                it.session.note(null)
            },
            Screen("opl3", { Opl3System.demo() }, pattern { channel = 3; row = 5 }),
            Screen("opl3-collapsed", { Opl3System.demo() }, pattern { collapsedChannels = setOf(0, 1, 2, 5, 6, 7, 8, 9); channel = 4; row = 5 }),
            Screen("opl3-panel", { Opl3System.demo() }, pattern { scalePanel = true; scaleField = 4; channel = 1 }),
            Screen("epsm", { NesEpsmSystem.demo() }, pattern { channel = 9; row = 3 }),
            // One column shown where three are used: the lane says how many are hidden and each row marks them.
            Screen("opl3-hidden", { Opl3System.demo() }, pattern { channel = 4; row = 0; field = 2; effectColumns = List(9) { 1 } }),
            Screen("sid-keyon", { SidSystem.demo() }, pattern { row = 1 }) { it.session.setCell(0, 0, 1, Cell(SidSystem.keyOn)) },
            Screen("sid-play", { SidSystem.demo() }) { it.playback = PlaybackPosition(playing = true, order = 1, row = 20) },
            Screen("studio", { StudioSound().system.demo() }),
            // Full-tier motion caught in flight: the strike a third of the way in, and the dust of a cleared cell.
            Screen("gb-strike-raised", { GbSystem.demo() }, pattern { row = 7; channel = 1 }, afterMs = 50L) { it.session.setCell(0, 1, 7, Cell(52, 2)) },
            Screen("gb-strike-landed", { GbSystem.demo() }, pattern { row = 7; channel = 1 }, afterMs = 130L) { it.session.setCell(0, 1, 7, Cell(52, 2)) },
            Screen("gb-hop", { GbSystem.demo() }, afterMs = 60L) { it.playback = PlaybackPosition(playing = true, order = 0, row = 12) },
            Screen("gb-puff", { GbSystem.demo() }, pattern { row = 6; channel = 0 }, afterMs = 60L) { it.session.setCell(0, 0, 6, Cell.BLANK) },
        )
    }
}
