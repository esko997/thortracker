package org.thortracker.system.gb

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.RasterSurface
import java.io.File

/**
 * Draws the Game Boy Wave view in the Cartridge look into PNG files: every distinct state, at the canvas of every
 * device, in both tiers, and the classic look of the same states beside them. Opt-in like
 * [org.thortracker.ui.UiShotsTest]: it runs only when the environment variable `UI_SHOTS` is `1`. Files go to
 * `build/ui-shots` or to the folder named by `UI_SHOTS_DIR`; `GB_WAVE_SHOTS` (comma-separated parts of shot names)
 * limits which are drawn.
 */
class GbCartWaveShotsTest {
    private class Display(val id: String, val width: Int, val height: Int, val zoom: PaneZoom = PaneZoom.NORMAL)

    /**
     * One picture: the pane state, what to do to the pane [ago] milliseconds before the picture (long enough ago by
     * default for every effect to have ended), and the clock reading [at] which it is drawn.
     */
    private class Shot(
        val id: String, val wave: Int, val row: Int, val col: Int, val level: Int = 0, val ago: Long = 30_000L, val at: Long = 60_000L,
        val everywhere: Boolean = false, val focused: Boolean = true, val prepare: (PaneView, EditorSession) -> Unit = { _, _ -> },
    )

    @Test
    fun rendersTheGameBoyWaveScreen() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        System.setProperty("java.awt.headless", "true")
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile
        val only = System.getenv("GB_WAVE_SHOTS")?.split(',')?.filter { it.isNotBlank() }
        for (shot in SHOTS) for (display in DISPLAYS) for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) {
            if (!shot.everywhere && display !== DISPLAYS[0] && palette.basic) continue
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, palette)
            val file = surface.writePng(File(dir, "gbwave-${shot.id}-${display.id}-${palette.id}.png"))
            println("ui-shot ${file.path}")
            assertTrue("${file.name} is blank", distinctColours(surface) > 8)
        }
        // The classic look of the same states, to compare what each one shows.
        for (shot in SHOTS) {
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, DISPLAYS[0], Palette.SLATE)
            println("ui-shot ${surface.writePng(File(dir, "gbwave-classic-${shot.id}-${DISPLAYS[0].id}.png")).path}")
        }
    }

    private fun render(shot: Shot, display: Display, palette: Palette): RasterSurface {
        val surface = RasterSurface(display.width, display.height)
        var now = 0L
        val session = EditorSession(GbSystem.demo())
        val state = ViewState(kind = ViewKind.WAVE, wave = shot.wave, waveRow = shot.row, waveCol = shot.col, waveLevel = shot.level, zoom = display.zoom)
        val pane = PaneView(session, state, 2f, surface, { now }, {})
        pane.palette = palette
        pane.controllerFocused = shot.focused
        pane.draw(display.width, display.height)
        now = shot.at - shot.ago
        shot.prepare(pane, session)
        pane.draw(display.width, display.height)
        now = shot.at
        surface.clear()
        pane.draw(display.width, display.height)
        return surface
    }

    private fun distinctColours(s: RasterSurface): Int {
        val seen = HashSet<Int>()
        for (y in 0 until s.height step 4) for (x in 0 until s.width step 4) seen += s.image.getRGB(x, y)
        return seen.size
    }

    private companion object {
        val DISPLAYS = listOf(
            Display("brick", 1024, 768),
            Display("deck", 1280, 800),
            Display("thor-top", 1920, 1080),
            Display("thor-bottom", 1240, 1080),
            Display("deck-small", 1280, 800, PaneZoom.SMALL),
            // The smallest canvas the look allows, 320 by 240: no device has it, but nothing may break on it.
            Display("smallest", 960, 720),
        )

        /** A wave no wave sound of the demo plays. */
        private fun unusedWave(session: EditorSession): Int =
            (0 until HugeRules.WAVE_COUNT).first { w -> session.song.gb.wave.none { it.wave == w } }

        val SHOTS = listOf(
            // The pen on the grid, at rest.
            Shot("pen", 5, 1, 12, 9, everywhere = true),
            // The pen in a corner, where its rails and plates meet the edges of the grid.
            Shot("pen-corner", 0, 1, 0, 15),
            Shot("pen-floor", 8, 1, 31, 0),
            // The pen on the sample's own cell: the sample shows inside the box.
            Shot("pen-on-sample", 5, 1, 9, 6),
            // Edit held on the grid: the pen is inked and has just drawn two samples.
            Shot("pen-held", 5, 1, 12, 9, ago = 100L) { pane, _ ->
                pane.press(Action.EDIT); pane.press(Action.RIGHT); pane.press(Action.UP)
            },
            // A tool focused: a shape, a change, and the assignment.
            Shot("tool-shape", 5, 0, 2, everywhere = true),
            Shot("tool-change", 6, 0, 5),
            Shot("tool-use", 3, 0, 8),
            // Edit held on a tool: the cursor turns white.
            Shot("tool-held", 5, 0, 7) { pane, _ -> pane.press(Action.EDIT) },
            // A tool just applied: its chip flashes, the changed samples are inked, and the wave now matches a shape.
            Shot("tool-applied", 5, 0, 0, ago = 100L) { pane, _ -> pane.press(Action.EDIT); pane.release(Action.EDIT) },
            Shot("tool-applied-settled", 5, 0, 0) { pane, _ -> pane.press(Action.EDIT); pane.release(Action.EDIT) },
            // A locked pane on a wave no sound plays.
            Shot("locked-unused", 0, 1, 20, 4) { pane, session ->
                val wave = unusedWave(session)
                pane.state.wave = wave
                pane.state.lockedSubject = wave
            },
            // A wave many sounds play: the header falls back to shorter words.
            Shot("many-users", 2, 1, 3, 3) { _, session ->
                for (slot in 1..HugeRules.INSTRUMENT_SLOTS) session.editInstrument(GbBank.WAVE, slot, "t") { it.copy(wave = 2) }
            },
            // Listening: the read position sweeps the wave.
            Shot("listening", 5, 1, 12, 9, ago = 350L) { pane, _ -> pane.press(Action.AUDITION) },
            // The other frame of the blink: the pen's box and a tool's cursor one pixel out.
            Shot("pen-blink", 5, 1, 12, 9, at = 60_400L),
            Shot("tool-blink", 5, 0, 2, at = 60_400L),
            // The pane without the controller.
            Shot("unfocused", 5, 1, 12, 9, focused = false),
            Shot("unfocused-tool", 5, 0, 4, focused = false),
        )
    }
}
