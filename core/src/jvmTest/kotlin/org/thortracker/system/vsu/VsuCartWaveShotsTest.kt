package org.thortracker.system.vsu

import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.ui.cart.CartWaveShots
import org.thortracker.ui.cart.CartWaveShots.Shot

/**
 * Draws the Virtual Boy Wave view in the Cartridge look into PNG files (`vsuwave-*`), through [CartWaveShots].
 * Opt-in: it runs only when the environment variable `UI_SHOTS` is `1`.
 */
class VsuCartWaveShotsTest {
    @Test
    fun rendersTheVirtualBoyWaveScreen() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", CartWaveShots.enabled())
        CartWaveShots.run("vsuwave", SHOTS) { VsuSystem.demo() }
    }

    private companion object {
        private fun col(tool: VsuWaveView.Tool) = tool.ordinal
        private const val TABLE = VsuWaves.MOD_PAGE

        val SHOTS = listOf(
            // The pen on a wave, at rest.
            Shot("pen", 0, 1, 12, 40, everywhere = true),
            // The pen in a corner, where its rails and plates meet the edges of the grid.
            Shot("pen-corner", 1, 1, 0, 63),
            Shot("pen-floor", 2, 1, 31, 0),
            // The pen on the sample's own level: the sample shows inside the box.
            Shot("pen-on-sample", 3, 1, 4, 63),
            // Edit held on the grid: the pen is inked and has just drawn two samples.
            Shot("pen-held", 0, 1, 12, 40, ago = 100L) { pane, _ ->
                pane.press(Action.EDIT); pane.press(Action.RIGHT); pane.press(Action.UP)
            },
            // The modulation table: the pen at rest, at its ends, and drawing.
            Shot("table", TABLE, 1, 12, 24, everywhere = true),
            Shot("table-corner", TABLE, 1, 0, 127),
            Shot("table-floor", TABLE, 1, 31, -128),
            Shot("table-wide", TABLE, 1, 20, -60) { pane, _ ->
                pane.state.waveRow = 0; pane.state.waveCol = col(VsuWaveView.Tool.PRESET)
                repeat(6) { pane.press(Action.EDIT); pane.release(Action.EDIT) }
                pane.state.waveRow = 1; pane.state.waveCol = 20
            },
            Shot("table-held", TABLE, 1, 12, 24, ago = 100L) { pane, _ ->
                pane.press(Action.EDIT); pane.press(Action.RIGHT); pane.press(Action.UP)
            },
            // A tool focused: the preset stepper on a wave and on the table, a change, negate, and the assignment.
            Shot("tool-preset", 0, 0, col(VsuWaveView.Tool.PRESET), everywhere = true),
            Shot("tool-preset-table", TABLE, 0, col(VsuWaveView.Tool.PRESET)),
            Shot("tool-change", 2, 0, col(VsuWaveView.Tool.SHIFT_LEFT)),
            Shot("tool-negate", TABLE, 0, col(VsuWaveView.Tool.INVERT)),
            Shot("tool-use", 3, 0, col(VsuWaveView.Tool.USE)),
            Shot("tool-use-table", TABLE, 0, col(VsuWaveView.Tool.USE)) { pane, _ -> pane.press(Action.EDIT); pane.release(Action.EDIT) },
            // Edit held on a tool: the cursor turns white.
            Shot("tool-held", 0, 0, col(VsuWaveView.Tool.SMOOTH)) { pane, _ -> pane.press(Action.EDIT) },
            // A tool just applied: its chip flashes, the changed samples are inked.
            Shot("tool-applied", 0, 0, col(VsuWaveView.Tool.INVERT), ago = 100L) { pane, _ -> pane.press(Action.EDIT); pane.release(Action.EDIT) },
            Shot("tool-applied-settled", 0, 0, col(VsuWaveView.Tool.INVERT)) { pane, _ -> pane.press(Action.EDIT); pane.release(Action.EDIT) },
            // A wave drawn by hand: the stepper names no preset.
            Shot("drawn", 1, 1, 9, 20) { _, session -> session.setVsuWaveSample(1, 9, 3) },
            // A locked pane.
            Shot("locked", 4, 1, 20, 4) { pane, _ -> pane.state.lockedSubject = 4 },
            // A wave many sounds play: the header falls back to shorter words.
            Shot("many-users", 2, 1, 3, 16) { _, session ->
                for (slot in 1..24) if (session.song.vsu.instrument(slot) != null) session.editVsuInstrument(slot, "t") { it.copy(wave = 2) }
            },
            // Listening: the read position sweeps the wave.
            Shot("listening", 0, 1, 12, 40, ago = 350L) { pane, _ -> pane.press(Action.AUDITION) },
            // The other frame of the blink: the pen's box and a tool's cursor one pixel out.
            Shot("pen-blink", 0, 1, 12, 40, at = 60_400L),
            Shot("tool-blink", 0, 0, col(VsuWaveView.Tool.PRESET), at = 60_400L),
            // The pane without the controller.
            Shot("unfocused", 0, 1, 12, 40, focused = false),
            Shot("unfocused-tool", 0, 0, col(VsuWaveView.Tool.INVERT), focused = false),
        )
    }
}
