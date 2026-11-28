package org.thortracker.system.scc

import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.system.nes.NesEnvelope
import org.thortracker.ui.cart.CartWaveShots
import org.thortracker.ui.cart.CartWaveShots.Shot

/**
 * Draws the Konami SCC Wave view in the Cartridge look into PNG files (`sccwave-*`), through [CartWaveShots]. Opt-in:
 * it runs only when the environment variable `UI_SHOTS` is `1`.
 */
class SccCartWaveShotsTest {
    @Test
    fun rendersTheSccWaveScreen() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", CartWaveShots.enabled())
        CartWaveShots.run("sccwave", SHOTS) { SccSystem.demo() }
    }

    private companion object {
        private fun col(tool: SccWaveView.Tool) = tool.ordinal
        private const val NAME = SccWaveView.NAME_ROW

        /** The index of a wave no sound of the demo plays. */
        private fun unusedWave(session: EditorSession): Int =
            (0 until SccSound.WAVES).first { SccWaveView.users(session.song, it + 1).isEmpty() }

        val SHOTS = listOf(
            // The pen on the grid, at rest.
            Shot("pen", 2, 1, 12, 48, everywhere = true),
            // The pen in the corners and on the middle row, where its rails and plates meet the edges and the axis.
            Shot("pen-corner", 0, 1, 0, 127),
            Shot("pen-floor", 3, 1, 31, -128),
            Shot("pen-zero", 1, 1, 16, 0),
            // The pen on the sample's own level: the sample shows inside the box.
            Shot("pen-on-sample", 0, 1, 8, 127),
            // Edit held on the grid: the pen is inked and has just drawn two samples.
            Shot("pen-held", 2, 1, 12, 48, ago = 100L) { pane, _ ->
                pane.press(Action.EDIT); pane.press(Action.RIGHT); pane.press(Action.UP)
            },
            // The name, and a letter of it being changed.
            Shot("name", 2, NAME, 0, everywhere = true) { pane, _ -> pane.state.textPos = 3 },
            Shot("name-held", 2, NAME, 0) { pane, _ -> pane.state.textPos = 3; pane.press(Action.EDIT) },
            Shot("name-empty", 0, NAME, 0) { pane, session ->
                val wave = unusedWave(session)
                session.editSccWave(wave + 1, "t") { it.copy(name = "") }
                pane.state.wave = wave
            },
            // A tool focused: a shape, the pulse on a pulse, noise, a change, normalise and the assignment.
            Shot("tool-shape", 0, 0, col(SccWaveView.Tool.TRIANGLE), everywhere = true),
            Shot("tool-pulse", 5, 0, col(SccWaveView.Tool.PULSE)) { pane, session ->
                session.setSccWaveSamples(pane.state.wave + 1, SccWaveShapes.pulse(5), "t")
            },
            Shot("tool-noise", 5, 0, col(SccWaveView.Tool.NOISE)) { pane, _ -> pane.press(Action.EDIT); pane.release(Action.EDIT) },
            Shot("tool-change", 2, 0, col(SccWaveView.Tool.SHIFT_LEFT)),
            Shot("tool-normalise", 2, 0, col(SccWaveView.Tool.NORMALIZE)),
            Shot("tool-use", 3, 0, col(SccWaveView.Tool.USE)),
            // Edit held on a tool: the cursor turns white.
            Shot("tool-held", 2, 0, col(SccWaveView.Tool.SMOOTH)) { pane, _ -> pane.press(Action.EDIT) },
            // A tool just applied: its chip flashes, the changed samples are inked.
            Shot("tool-applied", 2, 0, col(SccWaveView.Tool.SQUARE), ago = 100L) { pane, _ -> pane.press(Action.EDIT); pane.release(Action.EDIT) },
            Shot("tool-applied-settled", 2, 0, col(SccWaveView.Tool.SQUARE)) { pane, _ -> pane.press(Action.EDIT); pane.release(Action.EDIT) },
            // A wave SCC 4 or SCC 5 plays on the SCC: the caption cautions that their RAM is shared.
            Shot("shared", 0, 1, 12, 48, everywhere = true) { pane, session ->
                pane.state.wave = (SccWaveView.sharedWaves(session.song).minOrNull() ?: 1) - 1
            },
            // The SCC+, where no RAM is shared.
            Shot("plus", 2, 1, 12, 48, song = { SccPlusSystem.demo() }),
            // A locked pane on a wave no sound plays.
            Shot("locked-unused", 0, 1, 20, -40) { pane, session ->
                val wave = unusedWave(session)
                pane.state.wave = wave
                pane.state.lockedSubject = wave
            },
            // A wave many sounds play: the header falls back to shorter words.
            Shot("many-users", 2, 1, 3, 16) { _, session ->
                for (slot in 1..24) if (session.song.sccInstrument(slot) != null) session.editSccInstrument(slot, "t") { it.copy(wave = NesEnvelope(listOf(3))) }
            },
            // Listening: the read position sweeps the wave.
            Shot("listening", 0, 1, 12, 48, ago = 350L) { pane, _ -> pane.press(Action.AUDITION) },
            // The other frame of the blink: the pen's box and a tool's cursor one pixel out.
            Shot("pen-blink", 2, 1, 12, 48, at = 60_400L),
            Shot("tool-blink", 0, 0, col(SccWaveView.Tool.TRIANGLE), at = 60_400L),
            // The pane without the controller.
            Shot("unfocused", 2, 1, 12, 48, focused = false),
            Shot("unfocused-tool", 2, 0, col(SccWaveView.Tool.INVERT), focused = false),
            // The strip's window in the middle of the 64 waves and at their end.
            Shot("strip-middle", 30, 1, 5, 8) { pane, _ -> pane.state.wave = 40 },
            Shot("strip-last", 63, 1, 5, 8),
        )
    }
}
