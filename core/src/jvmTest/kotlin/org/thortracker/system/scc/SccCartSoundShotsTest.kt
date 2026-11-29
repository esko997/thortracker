package org.thortracker.system.scc

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.model.Song
import org.thortracker.system.nes.NesEnvelope
import org.thortracker.system.panel.SoundFaceBinding
import org.thortracker.system.scc.SccInstrumentView.Row
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.RasterSurface
import java.io.File

/**
 * Draws the Konami SCC instrument editor in the Cartridge look into PNG files (`scccart-*`): both faces, every
 * Advanced page and the states that change what is shown, at the canvas of every device. Opt-in like
 * [org.thortracker.ui.UiShotsTest]: it runs only when the environment variable `UI_SHOTS` is `1`. Files go to
 * `build/ui-shots` or to the folder named by `UI_SHOTS_DIR`; `SCC_CART_SHOTS` (comma-separated parts of shot names)
 * limits which are drawn.
 */
class SccCartSoundShotsTest {
    /** A device's pane. [few] displays draw only the shots that are drawn [Shot.everywhere]. */
    private class Display(val id: String, val width: Int, val height: Int, val zoom: PaneZoom = PaneZoom.NORMAL, val few: Boolean = false)

    /**
     * One picture: the slot, the face, where the cursor is ([row] on Advanced, [field] on Sound), the channel Listen
     * plays on and what to do to the pane before drawing. [everywhere] shots are drawn in Basic on every display
     * too; every shot is drawn in the classic look on the smallest.
     */
    private class Shot(
        val id: String, val advanced: Boolean, val slot: Int = 1, val field: Int = 2, val page: SccEnvelopeKind = SccEnvelopeKind.VOLUME, val row: Row? = null,
        val step: Int = 0, val listen: Int = 0, val song: () -> Song = { SccSystem.demo() }, val settleMs: Long = 60_000L, val everywhere: Boolean = false,
        val prepare: (PaneView, EditorSession) -> Unit = { _, _ -> },
    )

    @Test
    fun rendersTheSccSoundScreens() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        System.setProperty("java.awt.headless", "true")
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile
        val only = System.getenv("SCC_CART_SHOTS")?.split(',')?.filter { it.isNotBlank() }
        for (shot in SHOTS) for (display in DISPLAYS) for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) {
            if (!shot.everywhere && (display.few || (display !== DISPLAYS[0] && palette.basic))) continue
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, palette)
            val file = surface.writePng(File(dir, "scccart-${shot.id}-${display.id}-${palette.id}.png"))
            println("ui-shot ${file.path}")
            assertTrue("${file.name} is blank", distinctColours(surface) > 8)
        }
        // The classic look of the same states, to compare what each one shows.
        // The cursor's shots on every display, to see where the D-pad's cursor stands in both looks.
        for (shot in SHOTS) for (display in if (shot.id.startsWith("cursor-")) DISPLAYS else listOf(DISPLAYS[0])) {
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, Palette.SLATE)
            println("ui-shot ${surface.writePng(File(dir, "scccart-classic-${shot.id}-${display.id}.png")).path}")
        }
    }

    private fun render(shot: Shot, display: Display, palette: Palette): RasterSurface {
        val surface = RasterSurface(display.width, display.height)
        var now = 0L
        val session = EditorSession(shot.song())
        val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = shot.slot, zoom = display.zoom)
        state.soundPanel("scc").advanced = shot.advanced
        state.envelope = shot.page.ordinal
        state.envStep = shot.step
        state.listenChannel = shot.listen
        state.instField = if (shot.advanced) (if (shot.row == null) shot.field else SccInstrumentView.rows(state).indexOf(shot.row)) else shot.field
        val pane = PaneView(session, state, 2f, surface, { now }, {})
        pane.palette = palette
        pane.controllerFocused = true
        shot.prepare(pane, session)
        // The pane settled its cursor on the song as it was; put it where the shot wants it on the song as prepared.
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

    private companion object {
        val DISPLAYS = listOf(
            Display("brick", 1024, 768),
            Display("deck", 1280, 800),
            Display("thor-top", 1920, 1080),
            Display("thor-bottom", 1240, 1080),
            Display("deck-small", 1280, 800, PaneZoom.SMALL),
            // The least a canvas is ever divided down to, 320 x 240.
            Display("smallest", 960, 720, few = true),
        )

        private fun slot(name: String) = SccPresets.ALL.indexOfFirst { it.name == name } + 1
        private fun env(vararg values: Int, loop: Int = -1, release: Int = -1) = NesEnvelope(values.toList(), loop, release)

        /** A sound that uses everything: a looping volume with a release, an arpeggio, a pitch bend, a long wave sequence. */
        private fun custom(session: EditorSession, slot: Int = 14) {
            session.setSccInstrument(slot, SccInstrument(
                name = "A long name for a sound", restart = true,
                volume = env(15, 13, 11, 9, 8, 9, 10, 9, 8, 6, 4, 2, 0, loop = 4, release = 9),
                arpeggio = env(0, 0, 4, 4, 7, 7, 12, 12, -5, -5, loop = 2),
                pitch = env(0, 6, 12, 24, 40, 24, 12, 0, -12, -40, -60, -64, loop = 1),
                wave = env(1, 1, 2, 3, 3, 3, 4, 5, 5, 6, 7, 7, 8, 9, 10, 10, 10, 10, 10, 10, 10, 10, 10, 10, 10, 10, 3, loop = 2),
            ), "Fixture")
        }

        val SHOTS = listOf(
            // Sound face: each control focused, on sounds that show what it decides.
            Shot("sound-wave", false, field = 2, everywhere = true),
            Shot("sound-contour", false, slot = slot("Bell"), field = 3),
            Shot("sound-gesture", false, slot = slot("Pad"), field = 4, listen = 1),
            Shot("sound-attack", false, slot = slot("Bass"), field = 5, listen = 2),
            Shot("sound-listen", false, slot = slot("Pluck"), field = 6, listen = 1),
            // Listen on SCC 4 of the plain SCC: the wave RAM is the pair's.
            Shot("sound-listen-shared", false, slot = slot("Organ"), field = 6, listen = 3, everywhere = true),
            Shot("sound-listen-shared-5", false, slot = slot("Echo"), field = 2, listen = 4),
            // The SCC+, where every channel has a RAM of its own.
            Shot("sound-plus", false, slot = 1, field = 6, listen = 4, song = { SccPlusSystem.demo() }),
            // A sound that steps through waves: the Wave control has nothing to choose.
            Shot("sound-sequence", false, slot = slot("Morph"), field = 2, listen = 1),
            Shot("sound-kick", false, slot = slot("Kick"), field = 4, listen = 2),
            Shot("sound-custom", false, slot = 14, field = 3) { _, s -> custom(s) },
            Shot("sound-name", false, slot = 2, field = 1) { pane, _ -> pane.state.textPos = 2 },
            Shot("sound-mode", false, slot = 3, field = -1),
            Shot("sound-held", false, slot = 3, field = 3) { pane, _ -> pane.controller.press(Action.EDIT) },
            Shot("sound-changed", false, slot = 5, field = 3, settleMs = 100L) { pane, _ ->
                pane.controller.press(Action.EDIT); pane.controller.press(Action.RIGHT); pane.controller.release(Action.RIGHT)
            },
            Shot("sound-listening", false, slot = 1, field = 2, settleMs = 250L) { pane, _ -> pane.controller.press(Action.AUDITION) },
            Shot("sound-sequence-listening", false, slot = slot("Morph"), field = 2, listen = 1, settleMs = 190L) { pane, _ -> pane.controller.press(Action.AUDITION) },
            Shot("sound-locked", false, slot = 4, field = 2) { pane, _ -> pane.state.lockedSubject = 4 },
            Shot("sound-empty", false, slot = 40, field = 3),
            Shot("sound-last-slot", false, slot = 64, field = 4, listen = 3) { _, s -> custom(s, 64) },
            Shot("sound-unfocused", false, slot = 2, field = 2) { pane, _ -> pane.controllerFocused = false },
            // Advanced face: the slot and each row of the list.
            Shot("adv-slot", true, slot = 2, field = 0),
            Shot("adv-name", true, slot = 14, row = Row.NAME) { pane, s -> custom(s); pane.state.textPos = 20 },
            Shot("adv-preset", true, slot = 8, row = Row.PRESET, listen = 2),
            Shot("adv-listen", true, slot = 3, row = Row.LISTEN, listen = 1),
            Shot("adv-listen-shared", true, slot = slot("Organ"), row = Row.LISTEN, listen = 4, everywhere = true),
            Shot("adv-restart", true, slot = 2, row = Row.RESTART, listen = 2),
            Shot("adv-page", true, slot = slot("Pad"), row = Row.PAGE, page = SccEnvelopeKind.PITCH),
            Shot("adv-volume-length", true, slot = 14, row = Row.LENGTH, step = 2) { _, s -> custom(s) },
            Shot("adv-volume-loop", true, slot = 14, row = Row.LOOP, step = 5) { _, s -> custom(s) },
            Shot("adv-volume-release", true, slot = 14, row = Row.RELEASE, step = 9) { _, s -> custom(s) },
            Shot("adv-volume-steps", true, slot = 14, row = Row.STEPS, step = 6, everywhere = true) { _, s -> custom(s) },
            Shot("adv-volume-steps-held", true, slot = 14, row = Row.STEPS, step = 3) { pane, s -> custom(s); pane.controller.press(Action.EDIT) },
            Shot("adv-volume-append", true, slot = 1, row = Row.STEPS, step = 99),
            Shot("adv-volume-listening", true, slot = 14, row = Row.LENGTH, settleMs = 120L) { pane, s -> custom(s); pane.controller.press(Action.AUDITION) },
            Shot("adv-arpeggio-steps", true, slot = 14, row = Row.STEPS, page = SccEnvelopeKind.ARPEGGIO, step = 8) { _, s -> custom(s) },
            Shot("adv-arpeggio-empty", true, slot = 1, row = Row.STEPS, page = SccEnvelopeKind.ARPEGGIO),
            Shot("adv-pitch-mode", true, slot = slot("Kick"), row = Row.MODE, page = SccEnvelopeKind.PITCH, step = 2, listen = 2),
            Shot("adv-pitch-steps", true, slot = 14, row = Row.STEPS, page = SccEnvelopeKind.PITCH, step = 10) { _, s -> custom(s) },
            // The Wave page: the waves the envelope plays as a strip of film over its steps.
            Shot("adv-wave-steps", true, slot = slot("Morph"), row = Row.STEPS, page = SccEnvelopeKind.WAVE, step = 7, listen = 1, everywhere = true),
            Shot("adv-wave-single", true, slot = 1, row = Row.STEPS, page = SccEnvelopeKind.WAVE),
            Shot("adv-wave-snare", true, slot = slot("Snare"), row = Row.LENGTH, page = SccEnvelopeKind.WAVE, step = 1, listen = 2),
            // A sound SCC 4 and SCC 5 play: its frames are waves the shared RAM holds.
            Shot("adv-wave-shared", true, slot = slot("Organ"), row = Row.STEPS, page = SccEnvelopeKind.WAVE, listen = 3) { _, s ->
                s.editSccInstrument(slot("Organ"), "Fixture") { it.copy(wave = env(7, 7, 4, 4, 1, loop = 0)) }
            },
            Shot("adv-wave-long", true, slot = 14, row = Row.STEPS, page = SccEnvelopeKind.WAVE, step = 13) { _, s -> custom(s) },
            Shot("adv-wave-listening", true, slot = slot("Morph"), row = Row.PAGE, page = SccEnvelopeKind.WAVE, listen = 1, settleMs = 130L) { pane, _ ->
                pane.controller.press(Action.AUDITION)
            },
            Shot("adv-long-envelope", true, slot = 14, row = Row.STEPS, step = 70) { _, s ->
                s.setSccInstrument(14, SccInstrument(name = "Long", volume = NesEnvelope(List(96) { 15 - (it * 5) % 16 }, loop = 60, release = 90)), "Fixture")
            },
            Shot("adv-empty", true, slot = 40, row = Row.LENGTH),
            Shot("adv-mode-row", true, slot = 2, field = -1),
            // Where the D-pad's cursor stands on the elements it can now reach: the strip on both faces, the page tabs.
            Shot("cursor-sound-strip", false, slot = 3, field = SoundFaceBinding.STRIP, everywhere = true),
            Shot("cursor-sound-strip-held", false, slot = 3, field = SoundFaceBinding.STRIP) { pane, _ -> pane.controller.press(Action.EDIT) },
            Shot("cursor-adv-strip", true, slot = 3, field = 0, everywhere = true),
            Shot("cursor-adv-page-tabs", true, slot = slot("Kick"), row = Row.PAGE, page = SccEnvelopeKind.PITCH, listen = 2, everywhere = true),
            Shot("adv-plus", true, slot = 1, row = Row.LISTEN, listen = 4, song = { SccPlusSystem.demo() }),
        )
    }
}
