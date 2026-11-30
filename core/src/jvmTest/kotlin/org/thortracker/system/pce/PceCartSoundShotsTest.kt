package org.thortracker.system.pce

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.model.Song
import org.thortracker.system.panel.SoundFaceBinding
import org.thortracker.system.pce.PceInstrumentView.Page
import org.thortracker.system.pce.PceInstrumentView.Row
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.RasterSurface
import java.io.File

/**
 * Draws the PC Engine instrument editor in the Cartridge look into PNG files: both faces, every kind of sound, every
 * Advanced page and the states that change what is shown, at the canvas of every device. Opt-in like
 * [org.thortracker.ui.UiShotsTest]: it runs only when the environment variable `UI_SHOTS` is `1`. Files go to
 * `build/ui-shots` or to the folder named by `UI_SHOTS_DIR`; `PCE_CART_SHOTS` (comma-separated parts of shot names)
 * limits which are drawn.
 */
class PceCartSoundShotsTest {
    private class Display(val id: String, val width: Int, val height: Int, val zoom: PaneZoom = PaneZoom.NORMAL)

    /**
     * One picture: the slot, the face, where the cursor is ([row] on Advanced, [field] on Sound) and what to do to
     * the pane before drawing. [everywhere] shots are drawn in Basic on every display too, and in the classic look.
     */
    private class Shot(
        val id: String, val advanced: Boolean, val slot: Int = 1, val field: Int = 2, val page: Page = Page.VOLUME, val row: Row? = null,
        val step: Int = 0, val settleMs: Long = 60_000L, val everywhere: Boolean = false, val song: () -> Song = { PceSystem.demo() },
        val prepare: (PaneView, EditorSession) -> Unit = { _, _ -> },
    )

    @Test
    fun rendersThePcEngineSoundScreens() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        System.setProperty("java.awt.headless", "true")
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile
        val only = System.getenv("PCE_CART_SHOTS")?.split(',')?.filter { it.isNotBlank() }
        for (shot in SHOTS) for (display in DISPLAYS) for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) {
            if (!shot.everywhere && display !== DISPLAYS[0] && palette.basic) continue
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, palette)
            val file = surface.writePng(File(dir, "pcecart-${shot.id}-${display.id}-${palette.id}.png"))
            println("ui-shot ${file.path}")
            assertTrue("${file.name} is blank", distinctColours(surface) > 8)
        }
        // The classic look of the same states, to compare what each one shows.
        // The cursor's shots on every display, to see where the D-pad's cursor stands in both looks.
        for (shot in SHOTS) for (display in if (shot.id.startsWith("cursor-")) DISPLAYS else listOf(DISPLAYS[0])) {
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, Palette.SLATE)
            println("ui-shot ${surface.writePng(File(dir, "pceclassic-${shot.id}-${display.id}.png")).path}")
        }
    }

    private fun render(shot: Shot, display: Display, palette: Palette): RasterSurface {
        val surface = RasterSurface(display.width, display.height)
        var now = 0L
        val session = EditorSession(shot.song())
        val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = shot.slot, zoom = display.zoom)
        state.soundPanel("pce").advanced = shot.advanced
        val pane = PaneView(session, state, 2f, surface, { now }, {})
        pane.palette = palette
        pane.controllerFocused = true
        shot.prepare(pane, session)
        // The page is counted among the pages of the sound's kind, and the cursor among that page's rows.
        val pages = PceInstrumentView.pages(session.song, state)
        state.envelope = maxOf(0, pages.indexOf(shot.page))
        state.envStep = shot.step
        state.instField = if (shot.advanced) (if (shot.row == null) shot.field else PceInstrumentView.rows(session.song, state).indexOf(shot.row)) else shot.field
        pane.draw(display.width, display.height)
        state.envStep = shot.step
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
        )

        private fun env(vararg values: Int, loop: Int = -1, release: Int = -1) = PceEnvelope(values.toList(), loop, release)

        /** A tone that uses everything: a looping volume with a release, an arpeggio, a relative pitch bend, a wave sequence. */
        fun custom(session: EditorSession, slot: Int = 2) {
            session.setPceInstrument(slot, PceInstrument(
                name = "Long name here!!", kind = PceKind.TONE, wave = 6, pitchRelative = true,
                volume = env(31, 27, 23, 19, 16, 18, 21, 18, 16, 12, 8, 4, 0, loop = 4, release = 9),
                arpeggio = env(0, 0, 4, 4, 7, 7, 12, 12, -5, -5, loop = 2),
                pitch = env(0, 6, 12, 24, 40, 24, 12, 0, -12, -40, -90, -128, loop = 1),
                waves = env(6, 6, 8, 8, 10, 11, loop = 2),
            ), "Fixture")
        }

        /** The demo with [count] more samples than its kit: long and short ones, for a list that scrolls. */
        fun manySamples(count: Int): Song {
            val s = PceSystem.demo()
            val more = List(count) { i ->
                PceSample("Take ${i + 1}", List(300 + i * 900) { t -> (16 + 15 * kotlin.math.sin(t / (3.0 + i)) * (1.0 - t / (300.0 + i * 900))).toInt().coerceIn(0, 31) })
            }
            return s.copy(sound = s.pce.copy(samples = s.pce.samples + more))
        }

        /** The demo with four samples as long as a sample gets: more than the player's data space holds. */
        fun tooMuch(): Song {
            val s = PceSystem.demo()
            val huge = List(4) { i -> PceSample("Huge ${i + 1}", List(PceSample.MAX_FRAMES) { t -> (16 + 12 * kotlin.math.sin(t / (40.0 + 9 * i))).toInt().coerceIn(0, 31) }) }
            return s.copy(sound = s.pce.copy(samples = s.pce.samples + huge))
        }

        /** The demo without waves, and so without tone sounds: an empty slot's new sound would have no wave to play. */
        fun noWaves(): Song = PceSystem.demo().let { s ->
            s.copy(sound = s.pce.copy(waves = emptyList(), instruments = s.pce.instruments.map { if (it?.kind == PceKind.TONE) null else it }))
        }

        /** The demo without samples: its sample sounds have nothing to play. */
        fun noSamples(): Song = PceSystem.demo().let { it.copy(sound = it.pce.copy(samples = emptyList())) }

        val SHOTS = listOf(
            // Sound face: a tone, a noise sound, a sample sound, each control, and the states that change the display.
            Shot("sound-tone-source", false, slot = 3, field = 2, everywhere = true),
            Shot("sound-tone-wave", false, slot = 2, field = 3),
            Shot("sound-tone-contour", false, slot = 5, field = 4),
            Shot("sound-tone-motion", false, slot = 0x1A, field = 5),
            Shot("sound-tone-repeat-off", false, slot = 3, field = 6),
            Shot("sound-tone-listen", false, slot = 3, field = 7) { pane, _ -> pane.state.listenChannel = 2 },
            Shot("sound-tone-sequence", false, slot = 1, field = 3),
            Shot("sound-tone-lfo", false, slot = 4, field = 3) { _, s -> s.apply("Fixture") { it.copy(sound = it.pce.copy(lfoControl = 2)) } },
            Shot("sound-noise-color", false, slot = 0x0B, field = 3, everywhere = true),
            Shot("sound-noise-motion", false, slot = 9, field = 5),
            Shot("sound-sample-recording", false, slot = 7, field = 3, everywhere = true),
            Shot("sound-sample-root-loop", false, slot = 8, field = 5) { _, s ->
                s.editPceInstrument(8, "Fixture") { it.copy(loop = true, loopStart = 900, root = 55) }
            },
            Shot("sound-sample-none", false, slot = 6, field = 3, song = ::noSamples),
            Shot("sound-name", false, slot = 2, field = 1) { pane, _ -> pane.state.textPos = 3 },
            Shot("sound-mode", false, slot = 3, field = -1),
            Shot("sound-listening", false, slot = 5, field = 4, settleMs = 250L) { pane, _ -> pane.controller.press(Action.AUDITION) },
            Shot("sound-sample-listening", false, slot = 8, field = 3, settleMs = 120L) { pane, _ -> pane.controller.press(Action.AUDITION) },
            Shot("sound-sequence-listening", false, slot = 1, field = 3, settleMs = 160L) { pane, _ -> pane.controller.press(Action.AUDITION) },
            Shot("sound-noise-listening", false, slot = 9, field = 3, settleMs = 60L) { pane, _ -> pane.controller.press(Action.AUDITION) },
            Shot("sound-no-waves", false, slot = 1, field = 3, song = ::noWaves),
            Shot("sound-locked-held", false, slot = 2, field = 4) { pane, _ -> pane.state.lockedSubject = 2; pane.controller.press(Action.EDIT) },
            Shot("sound-empty", false, slot = 40, field = 3),
            Shot("sound-last-slot", false, slot = 64, field = 4) { _, s -> custom(s, 64) },
            // Advanced face: the head rows, every page of every kind, and the Sample page's states.
            Shot("adv-slot", true, slot = 2, field = 0),
            Shot("adv-name", true, slot = 2, row = Row.NAME) { pane, s -> custom(s); pane.state.textPos = 15 },
            Shot("adv-listen", true, slot = 3, row = Row.LISTEN) { pane, _ -> pane.state.listenChannel = 1 },
            Shot("adv-kind", true, slot = 3, row = Row.KIND, everywhere = true),
            Shot("adv-preset", true, slot = 0x10, row = Row.PRESET),
            Shot("adv-wave", true, slot = 2, row = Row.WAVE),
            Shot("adv-page", true, slot = 2, row = Row.PAGE, page = Page.WAVES) { _, s -> custom(s) },
            Shot("adv-volume-length", true, slot = 2, row = Row.LENGTH, step = 2) { _, s -> custom(s) },
            Shot("adv-volume-loop", true, slot = 2, row = Row.LOOP, step = 5) { _, s -> custom(s) },
            Shot("adv-volume-release", true, slot = 2, row = Row.RELEASE, step = 9) { _, s -> custom(s) },
            Shot("adv-volume-steps", true, slot = 2, row = Row.STEPS, step = 6, everywhere = true) { _, s -> custom(s) },
            Shot("adv-volume-steps-held", true, slot = 2, row = Row.STEPS, step = 3) { pane, s -> custom(s); pane.controller.press(Action.EDIT) },
            Shot("adv-volume-append", true, slot = 4, row = Row.STEPS, step = 99),
            Shot("adv-volume-listening", true, slot = 2, row = Row.LENGTH, settleMs = 150L) { pane, s -> custom(s); pane.controller.press(Action.AUDITION) },
            Shot("adv-arpeggio-steps", true, slot = 2, row = Row.STEPS, page = Page.ARPEGGIO, step = 8) { _, s -> custom(s) },
            Shot("adv-arpeggio-empty", true, slot = 3, row = Row.STEPS, page = Page.ARPEGGIO),
            Shot("adv-pitch-mode", true, slot = 2, row = Row.MODE, page = Page.PITCH, step = 4) { _, s -> custom(s) },
            Shot("adv-waveseq-steps", true, slot = 1, row = Row.STEPS, page = Page.WAVES, step = 4),
            Shot("adv-long-envelope", true, slot = 2, row = Row.STEPS, step = 70) { _, s ->
                s.setPceInstrument(2, PceInstrument(name = "Long", volume = PceEnvelope(List(96) { 31 - (it * 5) % 32 }, loop = 60, release = 90)), "Fixture")
            },
            Shot("adv-noise-volume", true, slot = 0x0B, row = Row.STEPS, step = 3),
            Shot("adv-noise-arpeggio", true, slot = 0x0B, row = Row.LISTEN, page = Page.ARPEGGIO, step = 2),
            Shot("adv-sample-sample", true, slot = 7, row = Row.SAMPLE, page = Page.SAMPLE, everywhere = true),
            Shot("adv-sample-root", true, slot = 7, row = Row.ROOT, page = Page.SAMPLE),
            Shot("adv-sample-loop-start", true, slot = 8, row = Row.LOOP_START, page = Page.SAMPLE) { pane, s ->
                s.editPceInstrument(8, "Fixture") { it.copy(loop = true, loopStart = 700) }
                pane.state.dpcmSample = 3
            },
            Shot("adv-sample-list", true, slot = 6, row = Row.SAMPLES, page = Page.SAMPLE) { pane, _ -> pane.state.dpcmSample = 2 },
            Shot("adv-sample-list-long", true, slot = 6, row = Row.SAMPLES, page = Page.SAMPLE, song = { manySamples(14) }) { pane, _ -> pane.state.dpcmSample = 11 },
            Shot("adv-sample-name", true, slot = 6, row = Row.SAMPLE_NAME, page = Page.SAMPLE) { pane, _ -> pane.state.dpcmSample = 1; pane.state.textPos = 2 },
            Shot("adv-sample-add", true, slot = 6, row = Row.ADD, page = Page.SAMPLE),
            Shot("adv-sample-none", true, slot = 6, row = Row.SAMPLE, page = Page.SAMPLE, song = ::noSamples),
            Shot("adv-sample-over", true, slot = 6, row = Row.SAMPLES, page = Page.SAMPLE, song = ::tooMuch) { pane, _ -> pane.state.dpcmSample = 5 },
            Shot("adv-sample-volume", true, slot = 7, row = Row.STEPS, page = Page.VOLUME),
            Shot("adv-empty", true, slot = 40, row = Row.KIND),
            Shot("adv-mode-row", true, slot = 2, field = -1),
            // Where the D-pad's cursor stands on the elements it can now reach: the strip on both faces, the page tabs,
            // the steps and the samples on the display, and the strip while Edit is held.
            Shot("cursor-sound-strip", false, slot = 3, field = SoundFaceBinding.STRIP, everywhere = true),
            Shot("cursor-sound-strip-held", false, slot = 3, field = SoundFaceBinding.STRIP) { pane, _ -> pane.controller.press(Action.EDIT) },
            Shot("cursor-adv-strip", true, slot = 3, field = 0, everywhere = true),
            Shot("cursor-adv-page-tabs", true, slot = 2, row = Row.PAGE, page = Page.PITCH, everywhere = true) { _, s -> custom(s) },
            Shot("cursor-adv-samples", true, slot = 6, row = Row.SAMPLES, page = Page.SAMPLE, everywhere = true) { pane, _ -> pane.state.dpcmSample = 1 },
        )
    }
}
