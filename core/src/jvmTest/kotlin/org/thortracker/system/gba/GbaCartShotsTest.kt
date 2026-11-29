package org.thortracker.system.gba

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.system.gba.GbaSoundView.Row
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.RasterSurface
import java.io.File

/**
 * Draws the Game Boy Advance sound editor in the Cartridge look into PNG files: both faces, every Advanced page and
 * the states that change what is shown, at the canvas of every device. Opt-in like [org.thortracker.ui.UiShotsTest]:
 * it runs only when the environment variable `UI_SHOTS` is `1`. Files go to `build/ui-shots` or to the folder named
 * by `UI_SHOTS_DIR`; `GBA_CART_SHOTS` (comma-separated parts of shot names) limits which are drawn.
 */
class GbaCartShotsTest {
    private class Display(val id: String, val width: Int, val height: Int, val zoom: PaneZoom = PaneZoom.NORMAL)

    /**
     * One picture: the slot, the face, the Advanced page, the row the cursor is on, the listening key and what to do
     * to the pane before drawing. [everywhere] shots are drawn in Basic on every display too.
     */
    private class Shot(
        val id: String, val advanced: Boolean, val row: Row, val slot: Int = 1, val page: Int = 0, val key: Int = 48,
        val step: Int = 0, val settleMs: Long = 60_000L, val everywhere: Boolean = false,
        val song: () -> org.thortracker.model.Song = { GbaSystem.demo() },
        val prepare: (PaneView, EditorSession) -> Unit = { _, _ -> },
    )

    @Test
    fun rendersTheGbaSoundScreens() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        System.setProperty("java.awt.headless", "true")
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile
        val only = System.getenv("GBA_CART_SHOTS")?.split(',')?.filter { it.isNotBlank() }
        for (shot in SHOTS) for (display in DISPLAYS) for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) {
            if (!shot.everywhere && display !== DISPLAYS[0] && palette.basic) continue
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, palette)
            val file = surface.writePng(File(dir, "gbacart-${shot.id}-${display.id}-${palette.id}.png"))
            println("ui-shot ${file.path}")
            assertTrue("${file.name} is blank", distinctColours(surface) > 8)
        }
        // The classic look of the same states, to compare what each one shows.
        for (shot in SHOTS) for (display in if (shot.id.startsWith("cursor-")) DISPLAYS else listOf(DISPLAYS[0])) {
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, Palette.SLATE)
            println("ui-shot ${surface.writePng(File(dir, "gbaclassic-${shot.id}-${display.id}.png")).path}")
        }
    }

    private fun render(shot: Shot, display: Display, palette: Palette): RasterSurface {
        val surface = RasterSurface(display.width, display.height)
        var now = 0L
        val session = EditorSession(shot.song())
        val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = shot.slot, zoom = display.zoom)
        state.soundPanel("gba-maxmod").advanced = shot.advanced
        state.envelope = shot.page
        state.octave = shot.key / 12
        state.dpcmKey = shot.key
        state.dpcmSample = -1
        state.instField = GbaSoundView.rows(state).indexOf(shot.row)
        val pane = PaneView(session, state, 2f, surface, { now }, {})
        pane.palette = palette
        pane.controllerFocused = true
        shot.prepare(pane, session)
        state.envStep = shot.step
        pane.draw(display.width, display.height)
        now = shot.settleMs
        surface.clear()
        pane.draw(display.width, display.height)
        return surface
    }

    private fun distinctColours(s: RasterSurface): Int {
        val seen = HashSet<Int>()
        for (y in 0 until s.height step 4) for (x in 0 until s.width step 4) seen += s.image.getRGB(x, y)
        return seen.size
    }

    internal companion object {
        private val DISPLAYS = listOf(
            Display("brick", 1024, 768),
            Display("deck", 1280, 800),
            Display("thor-top", 1920, 1080),
            Display("thor-bottom", 1240, 1080),
            Display("deck-small", 1280, 800, PaneZoom.SMALL),
        )

        /** The demo song with an original drum kit added to slot 7 from C-4, and slot 2's bass shared by slot 8. */
        fun kitSong(): org.thortracker.model.Song {
            val demo = GbaSystem.demo()
            val sound = demo.gba
            val kit = sound.instruments[6].copy(name = "Drum kit", keymap = List(96) { k -> when (k) { 48 -> 3; 50 -> 4; 54 -> 5; 55 -> 4; else -> if (k in 60..64) 0 else -1 } })
            val shared = sound.instruments[7].copy(name = "Bass again", keymap = List(96) { 1 })
            return demo.copy(sound = sound.copy(instruments = sound.instruments.toMutableList().also { it[6] = kit; it[7] = shared }))
        }

        /** A song without any samples. */
        fun bareSong() = GbaSystem.blank().copy(sound = GbaSound())

        private val SHOTS = listOf(
            Shot("sound-key", false, Row.KEY, everywhere = true),
            Shot("sound-key-high", false, Row.KEY, slot = 1, key = 84),
            Shot("sound-sample-bell", false, Row.SAMPLE, slot = 3),
            Shot("sound-plays", false, Row.MAP, slot = 4),
            Shot("sound-volume-shared", false, Row.VOLUME, slot = 2, song = ::kitSong),
            Shot("sound-pan", false, Row.PAN, slot = 5) { _, s -> s.editGbaSample(4, "t") { it.copy(pan = 40) } },
            Shot("sound-loop", false, Row.LOOP, slot = 1),
            Shot("sound-tools", false, Row.TOOLS, slot = 6),
            Shot("sound-name", false, Row.NAME, slot = 2) { pane, _ -> pane.state.textPos = 2 },
            Shot("sound-mode", false, Row.MODE, slot = 3),
            Shot("sound-listening", false, Row.KEY, slot = 3, settleMs = 120L) { pane, _ -> pane.controller.press(Action.AUDITION) },
            Shot("sound-kit", false, Row.KEY, slot = 7, key = 50, song = ::kitSong),
            Shot("sound-empty", false, Row.KEY, slot = 40),
            Shot("sound-no-samples", false, Row.SAMPLE, slot = 1, song = ::bareSong),
            Shot("sound-locked-held", false, Row.VOLUME, slot = 4) { pane, _ -> pane.state.lockedSubject = 4; pane.controller.press(Action.EDIT) },
            Shot("adv-rate", true, Row.RATE, slot = 2, everywhere = true),
            Shot("adv-loop-start", true, Row.LOOP_START, slot = 1),
            Shot("adv-loop-end-held", true, Row.LOOP_END, slot = 1) { pane, _ -> pane.controller.press(Action.EDIT) },
            Shot("adv-tune", true, Row.TUNE, slot = 3),
            Shot("adv-name", true, Row.NAME, slot = 2) { pane, _ -> pane.state.textPos = 3 },
            Shot("adv-listen", true, Row.LISTEN, slot = 2) { pane, _ -> pane.state.listenChannel = 5 },
            Shot("adv-page", true, Row.PAGE, slot = 1, page = 1),
            Shot("adv-keymap-key", true, Row.KEY, slot = 7, page = 1, key = 50, song = ::kitSong, everywhere = true),
            Shot("adv-keymap-plays", true, Row.MAP, slot = 1, page = 1, key = 30),
            Shot("adv-volume-point", true, Row.POINT, slot = 1, page = 2, step = 1, everywhere = true),
            Shot("adv-volume-off", true, Row.ENABLED, slot = 2, page = 2),
            Shot("adv-volume-fadeout", true, Row.FADEOUT, slot = 1, page = 2),
            Shot("adv-pan-value", true, Row.VALUE, slot = 1, page = 3, step = 2) { _, s ->
                s.editGbaInstrument(1, "t") { it.copy(panEnvelope = GbaEnvelope(listOf(GbaEnvelopePoint(0, 32), GbaEnvelopePoint(10, 8), GbaEnvelopePoint(20, 56), GbaEnvelopePoint(30, 32)), true, sustain = -1, loopStart = 1, loopEnd = 2)) }
            },
            Shot("adv-empty", true, Row.SAMPLE, slot = 40),
            Shot("adv-no-samples", true, Row.RATE, slot = 1, song = ::bareSong),
            Shot("adv-mode-row", true, Row.MODE, slot = 2),
            // Where the D-pad's cursor stands on the places it can now reach: the strip on both faces and the page tabs.
            Shot("cursor-sound-strip", false, Row.KEY, slot = 3, everywhere = true) { pane, _ -> pane.state.instField = GbaSoundView.STRIP },
            Shot("cursor-adv-strip", true, Row.RATE, slot = 3, everywhere = true) { pane, _ -> pane.state.instField = GbaSoundView.STRIP },
            Shot("cursor-adv-page-tabs", true, Row.PAGE, slot = 1, page = 2, everywhere = true),
            Shot("cursor-adv-page-tabs-held", true, Row.PAGE, slot = 1, page = 0) { pane, _ -> pane.controller.press(Action.EDIT) },
        )
    }
}
