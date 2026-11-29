package org.thortracker.system.vsu

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.system.panel.SoundFaceBinding
import org.thortracker.system.vsu.VsuInstrumentView.Page
import org.thortracker.system.vsu.VsuInstrumentView.Row
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.RasterSurface
import java.io.File

/**
 * Draws the Virtual Boy instrument editor in the Cartridge look into PNG files (`vsucart-*`): both faces, every page,
 * every lane's kind of picture and the states that change what is shown, at the canvas of every device. Opt-in like
 * [org.thortracker.ui.UiShotsTest]: it runs only when the environment variable `UI_SHOTS` is `1`. Files go to
 * `build/ui-shots` or to the folder named by `UI_SHOTS_DIR`; `VSU_CART_SHOTS` (comma-separated parts of shot names)
 * limits which are drawn.
 */
class VsuCartSoundShotsTest {
    private class Display(val id: String, val width: Int, val height: Int, val zoom: PaneZoom = PaneZoom.NORMAL)

    /**
     * One picture: the slot, the face, where the cursor is ([row] on Advanced, [field] on Sound), the Listen lane and
     * what to do to the pane before drawing. [everywhere] shots are drawn in Basic on every display too.
     */
    private class Shot(
        val id: String, val advanced: Boolean, val slot: Int = 1, val field: Int = 2, val page: Page = Page.SOUND, val row: Row? = null,
        val lane: Int = 0, val settleMs: Long = 60_000L, val everywhere: Boolean = false,
        val prepare: (PaneView, EditorSession) -> Unit = { _, _ -> },
    )

    @Test
    fun rendersTheVirtualBoySoundScreens() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        System.setProperty("java.awt.headless", "true")
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile
        val only = System.getenv("VSU_CART_SHOTS")?.split(',')?.filter { it.isNotBlank() }
        for (shot in SHOTS) for (display in DISPLAYS) for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) {
            if (!shot.everywhere && display !== DISPLAYS[0] && palette.basic) continue
            if (!shot.everywhere && display === DISPLAYS.last()) continue
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, palette)
            val file = surface.writePng(File(dir, "vsucart-${shot.id}-${display.id}-${palette.id}.png"))
            println("ui-shot ${file.path}")
            assertTrue("${file.name} is blank", distinctColours(surface) > 8)
        }
        // The classic look of the same states, to compare what each one shows.
        // The cursor's shots on every display, to see where the D-pad's cursor stands in both looks.
        for (shot in SHOTS) for (display in if (shot.id.startsWith("cursor-")) DISPLAYS else listOf(DISPLAYS[0])) {
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, Palette.SLATE)
            println("ui-shot ${surface.writePng(File(dir, "vsucart-classic-${shot.id}-${display.id}.png")).path}")
        }
    }

    private fun render(shot: Shot, display: Display, palette: Palette): RasterSurface {
        val surface = RasterSurface(display.width, display.height)
        var now = 0L
        val session = EditorSession(VsuSystem.demo())
        val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = shot.slot, zoom = display.zoom)
        state.soundPanel("vsu").advanced = shot.advanced
        state.listenChannel = shot.lane
        val pane = PaneView(session, state, 2f, surface, { now }, {})
        pane.palette = palette
        pane.controllerFocused = true
        shot.prepare(pane, session)
        // The pane settles its cursor on the song as prepared; then it is put where the shot wants it.
        fun place() {
            state.envelope = shot.page.ordinal
            state.instField = if (shot.advanced) (if (shot.row == null) shot.field else VsuInstrumentView.rows(state).indexOf(shot.row)) else shot.field
            state.listenChannel = shot.lane
        }
        place()
        pane.draw(display.width, display.height)
        place()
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

        const val W5 = VsuRules.SWEEP_LANE
        const val NOISE = VsuRules.NOISE_LANE

        /** A Wave 5 sweep up with shift 0 from a high note: the key-on F already passes 2047. */
        fun overflow(session: EditorSession, slot: Int = 20) {
            session.setVsuInstrument(slot, VsuInstrument("Overflow", wave = 2, level = 15, envelope = true, interval = 4,
                freqMod = VsuFreqMod(on = true, slowClock = true, interval = 3, up = true, shift = 0)), "Fixture")
        }

        /** Wave 5 running its modulation and the player's sweep at once: two motion engines. */
        fun both(session: EditorSession, slot: Int = 21) {
            session.setVsuInstrument(slot, VsuInstrument("Both", wave = 1, level = 13,
                freqMod = VsuFreqMod(on = true, modulation = true, repeat = true, interval = 6), sweep = VsuSweep(12, 0, 16)), "Fixture")
        }

        val SHOTS = listOf(
            // Sound face: the lead, the controls in turn, Wave 5's hardware, the noise.
            Shot("sound-lead", false, slot = 1, field = 2, everywhere = true),
            Shot("sound-timbre", false, slot = 2, field = 3),
            Shot("sound-contour-swell", false, slot = 6, field = 4),
            Shot("sound-gate-kick", false, slot = 10, field = 5, lane = W5),
            Shot("sound-motion-tom", false, slot = 12, field = 6, everywhere = true),
            Shot("sound-motion-vibrato", false, slot = 8, field = 6, lane = W5),
            Shot("sound-motion-laser", false, slot = 9, field = 6, lane = W5),
            Shot("sound-motion-vibrato-not-wave5", false, slot = 8, field = 6, lane = 0, everywhere = true),
            Shot("sound-motion-riser-stop", false, slot = 11, field = 6, lane = W5, everywhere = true),
            Shot("sound-overflow-silent", false, slot = 20, field = 4, lane = W5) { pane, s -> overflow(s); pane.state.octave = 6 },
            Shot("sound-two-engines", false, slot = 21, field = 6, lane = W5) { _, s -> both(s) },
            Shot("sound-level-tremolo", false, slot = 7, field = 7),
            Shot("sound-noise", false, slot = 14, field = 3, lane = NOISE, everywhere = true),
            Shot("sound-noise-tonal", false, slot = 16, field = 3, lane = NOISE) { _, s -> s.editVsuInstrument(16, "Fixture") { it.copy(noiseTap = 7) } },
            Shot("sound-name", false, slot = 2, field = 1) { pane, _ -> pane.state.textPos = 3 },
            Shot("sound-mode", false, slot = 3, field = -1),
            Shot("sound-listening", false, slot = 4, field = 4, settleMs = 250L) { pane, _ -> pane.controller.press(Action.AUDITION) },
            Shot("sound-held", false, slot = 5, field = 4) { pane, _ -> pane.controller.press(Action.EDIT) },
            Shot("sound-empty", false, slot = 40, field = 3),
            Shot("sound-locked-last", false, slot = 64, field = 5) { pane, s -> s.setVsuInstrument(64, VsuPresets.ALL[3].instrument, "Fixture"); pane.state.lockedSubject = 64 },

            // Advanced face: the head rows, then each page.
            Shot("adv-slot", true, slot = 2, field = 0),
            Shot("adv-name", true, slot = 3, row = Row.NAME) { pane, _ -> pane.state.textPos = 4 },
            Shot("adv-listen", true, slot = 1, row = Row.LISTEN, everywhere = true),
            Shot("adv-page", true, slot = 1, row = Row.PAGE),
            Shot("adv-preset", true, slot = 7, row = Row.PRESET),
            Shot("adv-wave", true, slot = 4, row = Row.WAVE),
            Shot("adv-level", true, slot = 6, row = Row.LEVEL),
            Shot("adv-interval", true, slot = 1, row = Row.INTERVAL, everywhere = true),
            Shot("adv-direction-ignored", true, slot = 3, row = Row.DIRECTION),
            Shot("adv-length-ignored", true, slot = 1, row = Row.LENGTH),
            Shot("adv-length", true, slot = 10, row = Row.LENGTH, lane = W5),
            Shot("adv-noise-tap", true, slot = 13, row = Row.NOISE_TAP, lane = NOISE, everywhere = true),
            Shot("adv-noise-tap-ignored", true, slot = 13, row = Row.NOISE_TAP, lane = 0),
            Shot("adv-w5-modulation", true, slot = 8, page = Page.WAVE5, row = Row.FM_FUNCTION, lane = W5, everywhere = true),
            Shot("adv-w5-laser", true, slot = 9, page = Page.WAVE5, row = Row.FM_SHIFT, lane = W5),
            Shot("adv-w5-riser-stop", true, slot = 11, page = Page.WAVE5, row = Row.FM_DIRECTION, lane = W5, everywhere = true),
            Shot("adv-w5-not-wave5", true, slot = 9, page = Page.WAVE5, row = Row.FM_INTERVAL, lane = 1, everywhere = true),
            Shot("adv-w5-overflow-now", true, slot = 20, page = Page.WAVE5, row = Row.FM_SHIFT, lane = W5) { pane, s -> overflow(s); pane.state.octave = 6 },
            Shot("adv-w5-off", true, slot = 1, page = Page.WAVE5, row = Row.FM_ON, lane = W5),
            Shot("adv-w5-table-loop-ignored", true, slot = 9, page = Page.WAVE5, row = Row.FM_REPEAT, lane = W5),
            Shot("adv-pitch-tom", true, slot = 12, page = Page.PITCH, row = Row.SWEEP_SPEED, everywhere = true),
            Shot("adv-pitch-none", true, slot = 1, page = Page.PITCH, row = Row.SWEEP_START),
            Shot("adv-pitch-noise", true, slot = 14, page = Page.PITCH, row = Row.SWEEP_END, lane = NOISE) { _, s ->
                s.editVsuInstrument(14, "Fixture") { it.copy(sweep = VsuSweep(-24, 0, 40)) }
            },
            Shot("adv-listening", true, slot = 11, page = Page.SOUND, row = Row.LEVEL, lane = W5, settleMs = 150L) { pane, _ -> pane.controller.press(Action.AUDITION) },
            Shot("adv-empty", true, slot = 40, row = Row.WAVE),
            Shot("adv-mode-row", true, slot = 2, field = -1),
            // Where the D-pad's cursor stands on the elements it can now reach: the strip on both faces, the page tabs.
            Shot("cursor-sound-strip", false, slot = 2, field = SoundFaceBinding.STRIP, everywhere = true),
            Shot("cursor-sound-strip-held", false, slot = 2, field = SoundFaceBinding.STRIP) { pane, _ -> pane.controller.press(Action.EDIT) },
            Shot("cursor-adv-strip", true, slot = 2, field = 0, everywhere = true),
            Shot("cursor-adv-page-tabs", true, slot = 9, page = Page.WAVE5, row = Row.PAGE, lane = W5, everywhere = true),
        )
    }
}
