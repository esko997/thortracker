package org.thortracker.ui.cart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.audio.PlaybackPosition
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.model.Cell
import org.thortracker.model.Scale
import org.thortracker.model.ScaleKind
import org.thortracker.model.Song
import org.thortracker.system.gb.GbSystem
import org.thortracker.system.nes.NesEpsmSystem
import org.thortracker.system.opl3.Opl3System
import org.thortracker.system.opm.OpmSystem
import org.thortracker.system.opn.OpnaSystem
import org.thortracker.system.sid.SidSystem
import org.thortracker.ui.PaneView
import org.thortracker.ui.Palette
import org.thortracker.ui.RasterSurface
import java.io.File

/**
 * Draws the Cartridge Song view into PNG files for every device canvas, to look at next to the classic view of the
 * same state. Opt-in like [org.thortracker.ui.UiShotsTest]: it runs only when the environment variable `UI_SHOTS`
 * is `1`.
 *
 * Files are named `cartsong-<screen>-<display>-<palette>.png` in `build/ui-shots` (or `UI_SHOTS_DIR`). A resting
 * screen must be the same picture in Cartridge and Cartridge basic, which the test also checks.
 */
class CartSongShotsTest {
    /** A display, or a pane of one; [only] limits it to the screens whose ids are listed. */
    private class Display(
        val id: String, val width: Int, val height: Int, val density: Float, val zoom: PaneZoom = PaneZoom.NORMAL,
        val only: Set<String>? = null,
    )

    /**
     * One screen: a song, the pane state that shows it, what happens to the pane once it has been drawn ([act], for
     * playback and edits) and how long after that the picture is taken ([afterMs]; a minute shows the settled screen).
     */
    private class Screen(
        val id: String,
        val song: () -> Song,
        val state: (Song) -> ViewState = { order(it, 0) },
        val afterMs: Long = 60_000L,
        val focused: Boolean = true,
        val act: (PaneView) -> Unit = {},
    )

    @Test
    fun rendersTheSongView() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        System.setProperty("java.awt.headless", "true")
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile
        val only = System.getenv("UI_SHOTS_ONLY")
        for (display in DISPLAYS) for (screen in SCREENS) {
            if (only != null && !screen.id.contains(only)) continue
            if (display.only != null && screen.id !in display.only) continue
            val shots = PALETTES.map { palette ->
                render(screen, display, palette).also { shot ->
                    val file = shot.writePng(File(dir, "cartsong-${screen.id}-${display.id}-${palette.id}.png"))
                    println("ui-shot ${file.path}")
                    assertTrue("${file.name} is blank", distinctColours(shot) > 8)
                }
            }
            // Basic is the same pixels with no motion: a settled screen must not differ at all.
            if (screen.afterMs >= 60_000L) assertEquals("${screen.id} on ${display.id}: Basic differs from Full at rest", 0, differing(shots[0], shots[1]))
        }
        // The classic view of the same states on two displays, to check nothing went missing.
        for (screen in SCREENS) for (display in listOf(DISPLAYS[0], DISPLAYS[1])) {
            if (screen.afterMs < 60_000L || (only != null && !screen.id.contains(only))) continue
            val file = render(screen, display, Palette.SLATE).writePng(File(dir, "cartsong-${screen.id}-${display.id}-classic.png"))
            println("ui-shot ${file.path}")
        }
    }

    private fun render(screen: Screen, display: Display, palette: Palette): RasterSurface {
        val surface = RasterSurface(display.width, display.height)
        var now = 0L
        val song = screen.song()
        val state = screen.state(song).also { it.zoom = display.zoom }
        val pane = PaneView(EditorSession(song), state, display.density, surface, { now }, {})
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
            // Half of the Thor's top display: the narrowest canvas there is, 320 wide.
            Display("thor-half", 960, 1080, 2f, only = setOf("gb-rest", "gb-parked", "gb-scale", "opm-setting")),
        )
        val PALETTES = listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)

        /** The Song view with the cursor on setting line [item]. */
        fun setting(item: Int, block: ViewState.() -> Unit = {}) = { _: Song -> ViewState(kind = ViewKind.SONG, songItem = item).apply(block) }

        /** The Song view with the cursor on order [o], on order field [field] (0 is the pattern number). */
        fun order(song: Song, o: Int, field: Int = 0) = ViewState(kind = ViewKind.SONG, songItem = ViewState.songHeaderItems(song) + o, songField = field)

        /** The Game Boy demo arranged at length: forty orders over its patterns, some parked, looping to the fifth. */
        fun long(): Song = GbSystem.demo().let { s ->
            s.copy(orders = List(40) { it * 7 % s.patterns.size }, parkedOrders = listOf(9, 10, 22), loopOrder = 4)
        }

        val SCREENS = listOf(
            Screen("gb-rest", { GbSystem.demo() }),
            Screen("gb-title", { GbSystem.demo() }, setting(0) { textPos = 4 }),
            Screen("gb-ticks", { GbSystem.demo() }, setting(2)),
            Screen("gb-scale", { GbSystem.demo().copy(newPatternScale = Scale(3, ScaleKind.PHRYGIAN_DOMINANT)) }, setting(4)),
            // No title, no artist: the header and the two lines say so.
            Screen("gb-untitled", { GbSystem.demo().copy(title = "", artist = "") }, setting(1)),
            // The cursor on a command button, here the one that warns.
            Screen("gb-delete", { GbSystem.demo() }, { order(it, 2, 4) }),
            Screen("gb-later", { GbSystem.demo() }, { order(it, 1, 6) }),
            // Everything an order can be marked with: parked orders, the loop on a parked one, a pattern cut short and
            // one with a long name, the cursor on Unpark.
            Screen("gb-parked", { GbSystem.demo() }, { order(it, 2, 8) }) {
                it.session.apply("Marks") { s ->
                    s.copy(parkedOrders = listOf(0, 2), patterns = s.patterns.mapIndexed { i, p ->
                        if (i == 0) p.copy(length = 40) else if (i == 1) p.copy(name = "A long pattern name here", length = 24) else p
                    })
                }
                it.session.note(null)
            },
            // The song loops to a parked order, so it really loops to the one after: the line and the box say so.
            Screen("gb-loop-parked", { GbSystem.demo().copy(parkedOrders = listOf(1, 2), loopOrder = 1) }, setting(3)),
            Screen("gb-play", { GbSystem.demo() }, { order(it, 1) }) { it.playback = PlaybackPosition(playing = true, order = 3, row = 22) },
            Screen("gb-play-here", { GbSystem.demo() }, { order(it, 2) }) { it.playback = PlaybackPosition(playing = true, order = 2, row = 40) },
            // A is held on the pattern number: the cursor is white.
            Screen("gb-held", { GbSystem.demo() }, { order(it, 1) }) { it.press(Action.EDIT) },
            // Another display has the controller.
            Screen("gb-unfocused", { GbSystem.demo() }, { order(it, 3, 2) }, focused = false),
            Screen("gb-unfocused-setting", { GbSystem.demo() }, setting(3), focused = false),
            // A song that cannot be exported yet.
            Screen("gb-problems", { GbSystem.demo() }) {
                it.session.setCell(0, 3, 2, Cell(46, 3, 1, 0x10))
                it.session.setCell(1, 0, 2, Cell(46, 30, 1, 0x10))
                it.session.note(null)
            },
            Screen("gb-long", { long() }, { order(it, 21) }) { it.playback = PlaybackPosition(playing = true, order = 19, row = 9) },
            Screen("gb-long-end", { long() }, { order(it, 39, 1) }),
            Screen("opm", { OpmSystem.demo() }),
            Screen("opm-setting", { OpmSystem.demo() }, setting(10)),
            Screen("opna", { OpnaSystem.demo() }, setting(5)),
            Screen("opl3", { Opl3System.demo() }, { order(it, 1) }),
            Screen("epsm", { NesEpsmSystem.demo() }, { order(it, 1, 3) }),
            Screen("sid", { SidSystem.demo() }, setting(5)),
            // Full-tier motion caught in flight: a changed order, a deleted one, and a description writing itself.
            Screen("gb-flash", { GbSystem.demo() }, { order(it, 1) }, afterMs = 60L) { it.session.setOrderPattern(1, 2) },
            Screen("gb-tempo-flash", { GbSystem.demo() }, setting(2), afterMs = 60L) { it.session.setTicksPerRow(5) },
            Screen("gb-puff", { GbSystem.demo() }, { order(it, 2, 4) }, afterMs = 80L) { it.press(Action.EDIT); it.release(Action.EDIT) },
            Screen("gb-type", { GbSystem.demo() }, { order(it, 2, 4) }, afterMs = 120L) { it.press(Action.RIGHT) },
        )
    }
}
