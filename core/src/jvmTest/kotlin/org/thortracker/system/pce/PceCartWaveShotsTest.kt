package org.thortracker.system.pce

import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.model.Song
import org.thortracker.ui.cart.CartWaveShots
import org.thortracker.ui.cart.CartWaveShots.Shot

/**
 * Draws the PC Engine Wave view in the Cartridge look into PNG files (`pcewave-*`), through [CartWaveShots]. Opt-in:
 * it runs only when the environment variable `UI_SHOTS` is `1`.
 */
class PceCartWaveShotsTest {
    @Test
    fun rendersThePcEngineWaveScreen() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", CartWaveShots.enabled())
        CartWaveShots.run("pcewave", SHOTS) { PceSystem.demo() }
    }

    private companion object {
        private fun col(tool: PceWaveView.Tool) = tool.ordinal

        /** A wave no sound of the demo plays. */
        private fun unusedWave(session: EditorSession): Int =
            session.song.pce.waves.indices.firstOrNull { PceWaveView.users(session.song, it).isEmpty() }
                ?: session.addPceWave(PcePresets.WAVES[5].second, "t")

        /**
         * The demo with [count] waves: the first ones, or the built-in shapes over and over. A song has no waves
         * only when it has no tone sound either, so that one is made without them.
         */
        private fun withWaves(count: Int): Song {
            if (count == 0) return PceSystem.demo().let { s ->
                s.copy(sound = s.pce.copy(waves = emptyList(), instruments = s.pce.instruments.map { if (it?.kind == PceKind.TONE) null else it }))
            }
            val session = EditorSession(PceSystem.demo())
            while (session.song.pce.waves.size > count) session.deletePceWave(session.song.pce.waves.size - 1)
            var k = 0
            while (session.song.pce.waves.size < count) if (session.addPceWave(PcePresets.WAVES[k++ % PcePresets.WAVES.size].second, "t") < 0) break
            return session.song
        }

        val SHOTS = listOf(
            // The pen on the grid, at rest.
            Shot("pen", 6, 1, 12, 20, everywhere = true),
            // The pen in a corner, where its rails and plates meet the edges of the grid.
            Shot("pen-corner", 0, 1, 0, 31),
            Shot("pen-floor", 2, 1, 31, 0),
            // The pen on the sample's own cell: the sample shows inside the box.
            Shot("pen-on-sample", 0, 1, 4, 27),
            // Edit held on the grid: the pen is inked and has just drawn two samples.
            Shot("pen-held", 6, 1, 12, 20, ago = 100L) { pane, _ ->
                pane.press(Action.EDIT); pane.press(Action.RIGHT); pane.press(Action.UP)
            },
            // A tool focused: the shape stepper, a change, the assignment, add and delete.
            Shot("tool-shape", 6, 0, col(PceWaveView.Tool.SHAPE), everywhere = true),
            Shot("tool-change", 9, 0, col(PceWaveView.Tool.SHIFT_LEFT)),
            Shot("tool-use", 3, 0, col(PceWaveView.Tool.USE)),
            Shot("tool-delete", 3, 0, col(PceWaveView.Tool.DELETE)),
            // Edit held on a tool: the cursor turns white.
            Shot("tool-held", 6, 0, col(PceWaveView.Tool.SMOOTH)) { pane, _ -> pane.press(Action.EDIT) },
            // A tool just applied: its chip flashes, the changed samples are inked.
            Shot("tool-applied", 6, 0, col(PceWaveView.Tool.INVERT), ago = 100L) { pane, _ -> pane.press(Action.EDIT); pane.release(Action.EDIT) },
            Shot("tool-applied-settled", 6, 0, col(PceWaveView.Tool.INVERT)) { pane, _ -> pane.press(Action.EDIT); pane.release(Action.EDIT) },
            // A wave drawn by hand: the stepper names no shape.
            Shot("drawn", 1, 1, 9, 12) { _, session -> session.setPceWaveSample(1, 9, 3) },
            // A locked pane on a wave no sound plays.
            Shot("locked-unused", 0, 1, 20, 4) { pane, session ->
                val wave = unusedWave(session)
                pane.state.wave = wave
                pane.state.lockedSubject = wave
            },
            // A wave many sounds play: the header falls back to shorter words.
            Shot("many-users", 2, 1, 3, 3) { _, session ->
                for (slot in 1..PceSystem.SLOTS) if (session.song.pceInstrument(slot)?.kind == PceKind.TONE) session.usePceWave(slot, 2)
            },
            // Listening: the read position sweeps the wave.
            Shot("listening", 0, 1, 12, 20, ago = 350L) { pane, _ -> pane.press(Action.AUDITION) },
            // The other frame of the blink: the pen's box and a tool's cursor one pixel out.
            Shot("pen-blink", 6, 1, 12, 20, at = 60_400L),
            Shot("tool-blink", 6, 0, col(PceWaveView.Tool.SHAPE), at = 60_400L),
            // The pane without the controller.
            Shot("unfocused", 6, 1, 12, 20, focused = false),
            Shot("unfocused-tool", 6, 0, col(PceWaveView.Tool.INVERT), focused = false),
            // A song with no waves, with three, and with all 64: the strip is short, or a window.
            Shot("none", 0, 0, col(PceWaveView.Tool.NEW), everywhere = true, song = { withWaves(0) }),
            Shot("three", 1, 1, 5, 9, song = { withWaves(3) }),
            Shot("full-first", 0, 1, 5, 9, everywhere = true, song = { withWaves(64) }),
            Shot("full-middle", 30, 1, 5, 9, song = { withWaves(64) }) { pane, _ -> pane.state.wave = 40 },
            Shot("full-last", 63, 1, 5, 9, song = { withWaves(64) }),
        )
    }
}
