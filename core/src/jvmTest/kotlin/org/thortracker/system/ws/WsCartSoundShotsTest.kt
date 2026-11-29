package org.thortracker.system.ws

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.system.panel.SoundFaceBinding
import org.thortracker.system.ws.WsInstrumentView.Page
import org.thortracker.system.ws.WsInstrumentView.Row
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.RasterSurface
import java.io.File

/**
 * Draws the WonderSwan instrument editor in the Cartridge look into PNG files (`wscart-*`): both faces, every kind of
 * sound, every Advanced page and the states that change what is shown, at the canvas of every device. Opt-in like
 * [org.thortracker.ui.UiShotsTest]: it runs only when the environment variable `UI_SHOTS` is `1`. Files go to
 * `build/ui-shots` or to the folder named by `UI_SHOTS_DIR`; `WS_CART_SHOTS` (comma-separated parts of shot names)
 * limits which are drawn.
 */
class WsCartSoundShotsTest {
    private class Display(val id: String, val width: Int, val height: Int, val zoom: PaneZoom = PaneZoom.NORMAL)

    /**
     * One picture: the model, the slot, the face, where the cursor is ([row] on Advanced, [field] on Sound) and what
     * to do to the pane before drawing. [everywhere] shots are drawn in Basic on every display too.
     */
    private class Shot(
        val id: String, val advanced: Boolean, val slot: Int = 1, val field: Int = 2, val page: Page = Page.VOLUME, val row: Row? = null,
        val step: Int = 0, val color: Boolean = false, val lane: Int = -1, val settleMs: Long = 60_000L, val everywhere: Boolean = false,
        val prepare: (PaneView, EditorSession) -> Unit = { _, _ -> },
    )

    @Test
    fun rendersTheWonderSwanSoundScreens() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        System.setProperty("java.awt.headless", "true")
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile
        val only = System.getenv("WS_CART_SHOTS")?.split(',')?.filter { it.isNotBlank() }
        for (shot in SHOTS) for (display in DISPLAYS) for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) {
            if (!shot.everywhere && display !== DISPLAYS[0] && palette.basic) continue
            if (!shot.everywhere && display === DISPLAYS.last()) continue
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, palette)
            val file = surface.writePng(File(dir, "wscart-${shot.id}-${display.id}-${palette.id}.png"))
            println("ui-shot ${file.path}")
            assertTrue("${file.name} is blank", distinctColours(surface) > 8)
        }
        // The classic look of the same states, to compare what each one shows.
        // The cursor's shots on every display, to see where the D-pad's cursor stands in both looks.
        for (shot in SHOTS) for (display in if (shot.id.startsWith("cursor-")) DISPLAYS else listOf(DISPLAYS[0])) {
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, Palette.SLATE)
            println("ui-shot ${surface.writePng(File(dir, "wscart-classic-${shot.id}-${display.id}.png")).path}")
        }
    }

    private fun render(shot: Shot, display: Display, palette: Palette): RasterSurface {
        val surface = RasterSurface(display.width, display.height)
        var now = 0L
        val session = EditorSession(if (shot.color) WscSystem.demo() else WsSystem.demo())
        val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = shot.slot, zoom = display.zoom)
        state.soundPanel("ws").advanced = shot.advanced
        if (shot.lane >= 0) state.listenChannel = shot.lane
        val pane = PaneView(session, state, 2f, surface, { now }, {})
        pane.palette = palette
        pane.controllerFocused = true
        shot.prepare(pane, session)
        // The pane settles its cursor on the song as prepared; then it is put where the shot wants it.
        fun place() {
            val pages = WsInstrumentView.pages(session.song, state)
            state.envelope = pages.indexOf(shot.page).coerceAtLeast(0)
            state.instField = if (shot.advanced) (if (shot.row == null) shot.field else WsInstrumentView.rows(session.song, state).indexOf(shot.row)) else shot.field
            state.envStep = shot.step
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

        private fun env(vararg values: Int, loop: Int = -1, release: Int = -1) = WsEnvelope(values.toList(), loop, release)

        /** A tone that uses everything: a looping volume with a release, an arpeggio, a relative pitch bend, a wave sequence. */
        fun custom(session: EditorSession, slot: Int = 9, kind: WsKind = WsKind.TONE) {
            session.setWsInstrument(slot, WsInstrument(
                name = "Long name here!!", kind = kind, wave = 3, tap = 5, sweep = 6, sweepTime = 3, pitchRelative = true,
                volume = env(15, 13, 11, 9, 8, 9, 10, 9, 8, 6, 4, 2, 0, loop = 4, release = 9),
                arpeggio = env(0, 0, 4, 4, 7, 7, 12, 12, -5, -5, loop = 2),
                pitch = env(0, 6, 12, 24, 40, 24, 12, 0, -12, -40, -90, -128, loop = 1),
                waves = env(3, 4, 5, 6, 5, 4, loop = 0), taps = env(5, 5, 7, 7, 2, 0),
            ), "Fixture")
        }

        /** The song's samples made many, so the strip of tiles has to run. */
        fun manySamples(session: EditorSession, count: Int = 20) {
            val kit = WsStarterKit.samples()
            val song = session.song
            val more = List(count) { i -> kit[i % kit.size].copy(name = "${kit[i % kit.size].name} $i") }
            session.apply("Fixture") { it.copy(sound = it.ws.copy(samples = more)) }
        }

        val SHOTS = listOf(
            // Sound face: a tone, noise, a CPU-fed recording, the Color's Sound DMA.
            Shot("sound-tone", false, slot = 1, field = 2, everywhere = true),
            Shot("sound-tone-wave", false, slot = 4, field = 3),
            Shot("sound-tone-contour", false, slot = 12, field = 4),
            Shot("sound-sweep-ch3", false, slot = 5, field = 5, lane = 2, everywhere = true),
            Shot("sound-sweep-not-ch3", false, slot = 5, field = 5, lane = 0),
            Shot("sound-sweep-rising", false, slot = 9, field = 6, lane = 2) { _, s -> s.setWsInstrument(9, WsInstrument(name = "Riser", wave = 2, sweep = 4, sweepTime = 7), "Fixture") },
            Shot("sound-sweep-wraps", false, slot = 9, field = 5, lane = 2) { _, s -> s.setWsInstrument(9, WsInstrument(name = "Wrap", wave = 2, sweep = 60, sweepTime = 2), "Fixture") },
            Shot("sound-noise", false, slot = 7, field = 3, everywhere = true),
            Shot("sound-noise-white", false, slot = 6, field = 5),
            Shot("sound-noise-lane", false, slot = 8, field = 6),
            Shot("sound-cpu-sample", false, slot = 3, field = 3, everywhere = true),
            Shot("sound-cpu-root-loop", false, slot = 2, field = 5) { _, s -> s.editWsInstrument(2, "Fixture") { it.copy(loop = true, loopStart = 700) } },
            Shot("sound-dma", false, slot = 3, field = 6, color = true, everywhere = true),
            Shot("sound-dma-stereo", false, slot = 9, field = 5, color = true),
            Shot("sound-dma-backwards", false, slot = 10, field = 2, color = true),
            Shot("sound-color-tone", false, slot = 1, field = 6, color = true, lane = 1),
            Shot("sound-speaker-hyper", false, slot = 8, field = 3, color = true, lane = 4) { _, s -> s.apply("Fixture") { it.copy(sound = it.ws.copy(output = WsOutput.SPEAKER)) } },
            Shot("sound-name", false, slot = 2, field = 1) { pane, _ -> pane.state.textPos = 3 },
            Shot("sound-mode", false, slot = 3, field = -1),
            Shot("sound-listening", false, slot = 1, field = 2, settleMs = 250L) { pane, _ -> pane.controller.press(Action.AUDITION) },
            Shot("sound-noise-listening", false, slot = 7, field = 2, settleMs = 250L) { pane, _ -> pane.controller.press(Action.AUDITION) },
            Shot("sound-sample-listening", false, slot = 3, field = 2, settleMs = 150L) { pane, _ -> pane.controller.press(Action.AUDITION) },
            Shot("sound-held", false, slot = 4, field = 4) { pane, _ -> pane.controller.press(Action.EDIT) },
            Shot("sound-sequence-locked", false, slot = 9, field = 3) { pane, s -> custom(s); pane.state.lockedSubject = 9 },
            Shot("sound-noise-sequence", false, slot = 9, field = 3) { _, s -> custom(s, kind = WsKind.NOISE) },
            Shot("sound-empty", false, slot = 40, field = 3),
            Shot("sound-no-samples", false, slot = 9, field = 3) { _, s ->
                s.setWsInstrument(9, WsInstrument(name = "Lost", kind = WsKind.SAMPLE, sample = 0), "Fixture")
                s.apply("Fixture") { it.copy(sound = s.song.ws.copy(samples = emptyList(), instruments = s.song.ws.instruments.mapIndexed { i, ins -> if (ins?.kind == WsKind.SAMPLE && i != 8) null else ins })) }
            },
            Shot("sound-last-slot", false, slot = 64, field = 4) { _, s -> custom(s, 64) },

            // Advanced face: the head rows.
            Shot("adv-slot", true, slot = 2, field = 0),
            Shot("adv-name", true, slot = 9, row = Row.NAME) { pane, s -> custom(s); pane.state.textPos = 15 },
            Shot("adv-listen", true, slot = 3, row = Row.LISTEN, lane = 0),
            Shot("adv-kind", true, slot = 1, row = Row.KIND, everywhere = true),
            Shot("adv-feed", true, slot = 3, row = Row.FEED, color = true, page = Page.SAMPLE),
            Shot("adv-preset", true, slot = 12, row = Row.PRESET),
            Shot("adv-wave", true, slot = 4, row = Row.WAVE),
            Shot("adv-sweep", true, slot = 5, row = Row.SWEEP, lane = 2, everywhere = true),
            Shot("adv-sweep-time", true, slot = 9, row = Row.SWEEP_TIME, lane = 2) { _, s -> custom(s) },
            Shot("adv-tap", true, slot = 7, row = Row.TAP, everywhere = true),
            Shot("adv-reset", true, slot = 6, row = Row.LFSR_RESET),
            Shot("adv-page", true, slot = 9, row = Row.PAGE, page = Page.WAVES) { _, s -> custom(s) },
            // The envelope pages.
            Shot("adv-volume-length", true, slot = 9, row = Row.LENGTH, step = 2) { _, s -> custom(s) },
            Shot("adv-volume-loop", true, slot = 9, row = Row.LOOP, step = 5) { _, s -> custom(s) },
            Shot("adv-volume-release", true, slot = 9, row = Row.RELEASE, step = 9) { _, s -> custom(s) },
            Shot("adv-volume-steps", true, slot = 9, row = Row.STEPS, step = 6, everywhere = true) { _, s -> custom(s) },
            Shot("adv-volume-steps-held", true, slot = 9, row = Row.STEPS, step = 3) { pane, s -> custom(s); pane.controller.press(Action.EDIT) },
            Shot("adv-volume-append", true, slot = 1, row = Row.STEPS, step = 99),
            Shot("adv-volume-listening", true, slot = 9, row = Row.LENGTH, settleMs = 150L) { pane, s -> custom(s); pane.controller.press(Action.AUDITION) },
            Shot("adv-arpeggio-steps", true, slot = 9, row = Row.STEPS, page = Page.ARPEGGIO, step = 8) { _, s -> custom(s) },
            Shot("adv-arpeggio-empty", true, slot = 1, row = Row.STEPS, page = Page.ARPEGGIO),
            Shot("adv-pitch-mode", true, slot = 9, row = Row.MODE, page = Page.PITCH, step = 4, everywhere = true) { _, s -> custom(s) },
            Shot("adv-waveseq-steps", true, slot = 9, row = Row.STEPS, page = Page.WAVES, step = 2) { _, s -> custom(s) },
            Shot("adv-tapseq-steps", true, slot = 9, row = Row.STEPS, page = Page.TAPS, step = 2) { _, s -> custom(s, kind = WsKind.NOISE) },
            Shot("adv-long-envelope", true, slot = 9, row = Row.STEPS, step = 70) { _, s ->
                s.setWsInstrument(9, WsInstrument(name = "Long", volume = WsEnvelope(List(96) { 15 - (it * 5) % 16 }, loop = 60, release = 90)), "Fixture")
            },
            // The Sample page.
            Shot("adv-sample", true, slot = 3, row = Row.SAMPLE, page = Page.SAMPLE, everywhere = true),
            Shot("adv-sample-root", true, slot = 2, row = Row.ROOT, page = Page.SAMPLE),
            Shot("adv-sample-loop-start", true, slot = 2, row = Row.LOOP_START, page = Page.SAMPLE) { _, s -> s.editWsInstrument(2, "Fixture") { it.copy(loop = true, loopStart = 700) } },
            Shot("adv-samples", true, slot = 3, row = Row.SAMPLES, page = Page.SAMPLE) { pane, _ -> pane.state.dpcmSample = 2 },
            Shot("adv-sample-name", true, slot = 3, row = Row.SAMPLE_NAME, page = Page.SAMPLE) { pane, _ -> pane.state.textPos = 2 },
            Shot("adv-add", true, slot = 3, row = Row.ADD, page = Page.SAMPLE),
            Shot("adv-samples-many", true, slot = 3, row = Row.SAMPLES, page = Page.SAMPLE, everywhere = true) { pane, s -> manySamples(s); pane.state.dpcmSample = 13 },
            Shot("adv-sample-volume", true, slot = 3, row = Row.STEPS, page = Page.VOLUME, step = 1),
            Shot("adv-dma-rate", true, slot = 3, row = Row.RATE, page = Page.SAMPLE, color = true, everywhere = true),
            Shot("adv-dma-backwards", true, slot = 10, row = Row.BACKWARDS, page = Page.SAMPLE, color = true),
            Shot("adv-dma-stereo-list", true, slot = 9, row = Row.SAMPLES, page = Page.SAMPLE, color = true) { pane, _ -> pane.state.dpcmSample = 4 },
            Shot("adv-samples-none", true, slot = 9, row = Row.ADD, page = Page.SAMPLE) { _, s ->
                s.setWsInstrument(9, WsInstrument(name = "Lost", kind = WsKind.SAMPLE, sample = 0), "Fixture")
                s.apply("Fixture") { it.copy(sound = s.song.ws.copy(samples = emptyList(), instruments = s.song.ws.instruments.mapIndexed { i, ins -> if (ins?.kind == WsKind.SAMPLE && i != 8) null else ins })) }
            },
            Shot("adv-samples-over-full", true, slot = 3, row = Row.SAMPLES, page = Page.SAMPLE) { _, s ->
                val big = List(6) { n -> WsSample("Big $n", List(60_000) { 128 + ((it * (37 + n)) % 100) - 50 }) }
                s.apply("Fixture") { it.copy(sound = s.song.ws.copy(samples = s.song.ws.samples + big)) }
            },
            Shot("adv-empty", true, slot = 40, row = Row.WAVE),
            Shot("adv-mode-row", true, slot = 2, field = -1),
            // Where the D-pad's cursor stands on the elements it can now reach: the strip on both faces, the page tabs,
            // the sample tiles.
            Shot("cursor-sound-strip", false, slot = 4, field = SoundFaceBinding.STRIP, everywhere = true),
            Shot("cursor-sound-strip-held", false, slot = 4, field = SoundFaceBinding.STRIP) { pane, _ -> pane.controller.press(Action.EDIT) },
            Shot("cursor-adv-strip", true, slot = 4, field = 0, everywhere = true),
            Shot("cursor-adv-page-tabs", true, slot = 9, row = Row.PAGE, page = Page.PITCH, everywhere = true) { _, s -> custom(s) },
            Shot("cursor-adv-samples", true, slot = 3, row = Row.SAMPLES, page = Page.SAMPLE, everywhere = true) { pane, _ -> pane.state.dpcmSample = 1 },
        )
    }
}
