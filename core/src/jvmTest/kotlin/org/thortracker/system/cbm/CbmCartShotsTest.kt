package org.thortracker.system.cbm

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.model.Song
import org.thortracker.system.cbm.CbmInstrumentView.Page
import org.thortracker.system.cbm.CbmInstrumentView.Row
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.RasterSurface
import java.io.File

/**
 * Draws the VIC-20 / C16-Plus/4 instrument editor in the Cartridge look into PNG files: both machines, both faces,
 * every kind of sound, every Advanced page and the states that change what is shown, at the canvas of every device.
 * Opt-in like [org.thortracker.ui.UiShotsTest]: it runs only when the environment variable `UI_SHOTS` is `1`. Files
 * go to `build/ui-shots` or to the folder named by `UI_SHOTS_DIR`; `CBM_CART_SHOTS` (comma-separated parts of shot
 * names) limits which are drawn.
 */
class CbmCartShotsTest {
    private class Display(val id: String, val width: Int, val height: Int, val zoom: PaneZoom = PaneZoom.NORMAL)

    /**
     * One picture: the machine ([ted] or the VIC-20), the slot, the face, where the cursor is ([row] on Advanced,
     * [field] on Sound) and what to do to the pane before drawing. [everywhere] shots are drawn in Basic on every
     * display too.
     */
    private class Shot(
        val id: String, val ted: Boolean, val advanced: Boolean, val slot: Int = 1, val field: Int = 2, val page: Page = Page.VOLUME, val row: Row? = null,
        val step: Int = 0, val settleMs: Long = 60_000L, val everywhere: Boolean = false, val song: (() -> Song)? = null,
        val prepare: (PaneView, EditorSession) -> Unit = { _, _ -> },
    )

    @Test
    fun rendersTheCommodoreSoundScreens() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        System.setProperty("java.awt.headless", "true")
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile
        val only = System.getenv("CBM_CART_SHOTS")?.split(',')?.filter { it.isNotBlank() }
        for (shot in SHOTS) for (display in DISPLAYS) for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) {
            if (!shot.everywhere && display !== DISPLAYS[0] && palette.basic) continue
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, palette)
            val file = surface.writePng(File(dir, "cbmcart-${shot.id}-${display.id}-${palette.id}.png"))
            println("ui-shot ${file.path}")
            assertTrue("${file.name} is blank", distinctColours(surface) > 8)
        }
        // The classic look of the same states, to compare what each one shows.
        for (shot in SHOTS) for (display in if (shot.id.contains("-cursor-")) DISPLAYS else listOf(DISPLAYS[0])) {
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, Palette.SLATE)
            println("ui-shot ${surface.writePng(File(dir, "cbmclassic-${shot.id}-${display.id}.png")).path}")
        }
    }

    private fun render(shot: Shot, display: Display, palette: Palette): RasterSurface {
        val surface = RasterSurface(display.width, display.height)
        var now = 0L
        val session = EditorSession(shot.song?.invoke() ?: if (shot.ted) TedSystem.demo() else VicSystem.demo())
        val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = shot.slot, zoom = display.zoom)
        state.soundPanel("cbm").advanced = shot.advanced
        val pane = PaneView(session, state, 2f, surface, { now }, {})
        pane.palette = palette
        pane.controllerFocused = true
        shot.prepare(pane, session)
        // The page is counted among the pages of the sound's kind, and the cursor among that page's rows.
        val pages = CbmInstrumentView.pages(session.song, state)
        state.envelope = maxOf(0, pages.indexOf(shot.page))
        state.envStep = shot.step
        state.instField = if (shot.advanced) (if (shot.row == null) shot.field else CbmInstrumentView.rows(session.song, state).indexOf(shot.row)) else shot.field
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

        private fun env(vararg values: Int, loop: Int = -1, release: Int = -1) = CbmEnvelope(values.toList(), loop, release)

        /** A tone that uses everything: a looping master volume with a release, an arpeggio, a relative pitch bend, a gate. */
        fun custom(session: EditorSession, slot: Int = 2) {
            val top = session.song.cbm.chip.maxVolume
            val noise = if (session.song.cbm.chip == CbmChip.TED) 2 else 1
            session.setCbmInstrument(slot, CbmInstrument(
                name = "Long name here!!", pitchRelative = true,
                volume = CbmEnvelope(listOf(15, 13, 11, 9, 8, 9, 10, 9, 8, 6, 4, 2, 0).map { it * top / 15 }, loop = 4, release = 9),
                arpeggio = env(0, 0, 4, 4, 7, 7, 12, 12, -5, -5, loop = 2),
                pitch = env(0, 6, 12, 24, 40, 24, 12, 0, -12, -40, -90, -128, loop = 1),
                waves = env(1, 1, 1, 0, 1, 1, 0, noise, noise, 0, loop = 4, release = 7),
            ), "Fixture")
        }

        /** The TED demo with [count] more samples than its kit: long and short ones, for a list that scrolls. */
        fun manySamples(count: Int): Song {
            val s = TedSystem.demo()
            val more = List(count) { i ->
                CbmSample("Take ${i + 1}", List(300 + i * 900) { t -> (4 + 4 * kotlin.math.sin(t / (3.0 + i)) * (1.0 - t / (300.0 + i * 900))).toInt().coerceIn(0, 8) })
            }
            return s.copy(sound = s.cbm.copy(samples = s.cbm.samples + more))
        }

        /** The TED demo with samples as long as a sample gets: more than the player's data space holds. */
        fun tooMuch(): Song {
            val s = TedSystem.demo()
            val huge = List(4) { i -> CbmSample("Huge ${i + 1}", List(CbmSample.MAX_FRAMES) { t -> (4 + 3 * kotlin.math.sin(t / (40.0 + 9 * i))).toInt().coerceIn(0, 8) }) }
            return s.copy(sound = s.cbm.copy(samples = s.cbm.samples + huge))
        }

        /** The TED demo without samples: its sample sounds have nothing to play. */
        fun noSamples(): Song = TedSystem.demo().let { it.copy(sound = it.cbm.copy(samples = emptyList())) }

        /** A song whose master volume starts low, and on an NTSC machine. */
        fun quiet(ted: Boolean): Song = (if (ted) TedSystem.demo() else VicSystem.demo()).let { it.copy(sound = it.cbm.copy(volume = if (ted) 3 else 6, video = CbmVideo.NTSC)) }

        private fun both(id: String, advanced: Boolean, vicSlot: Int, tedSlot: Int, field: Int = 2, page: Page = Page.VOLUME, row: Row? = null, step: Int = 0,
                         settleMs: Long = 60_000L, everywhere: Boolean = false, prepare: (PaneView, EditorSession) -> Unit = { _, _ -> }) = listOf(
            Shot("vic-$id", false, advanced, vicSlot, field, page, row, step, settleMs, everywhere, null, prepare),
            Shot("ted-$id", true, advanced, tedSlot, field, page, row, step, settleMs, everywhere, null, prepare),
        )

        val SHOTS: List<Shot> =
            // Where the D-pad's cursor stands on the band it can now reach: the strip, on both faces.
            both("cursor-sound-strip", false, 2, 2, field = CbmSoundFace.STRIP_FIELD, everywhere = true) +
            both("cursor-sound-strip-empty", false, 40, 40, field = CbmSoundFace.STRIP_FIELD) +
            both("cursor-adv-strip", true, 2, 2, field = 0, page = Page.ARPEGGIO, everywhere = true) { _, s -> custom(s) } +
            // Sound face: a plain gated tone, a sound that takes the master volume, noise, and every control.
            both("sound-gate", false, 2, 2, field = 2, everywhere = true) +
            both("sound-master", false, 4, 6, field = 3, everywhere = true) +
            both("sound-release", false, 5, 0x15, field = 3) +
            both("sound-lead", false, 1, 1, field = 4) +
            both("sound-custom", false, 2, 2, field = 2) { _, s -> custom(s) } +
            both("sound-name", false, 2, 2, field = 1) { pane, _ -> pane.state.textPos = 3 } +
            both("sound-mode", false, 3, 3, field = -1) +
            both("sound-empty", false, 40, 40, field = 2) +
            both("sound-last-slot", false, 64, 64, field = 3) { _, s -> custom(s, 64) } +
            both("sound-listening", false, 2, 2, field = 2, settleMs = 100L) { pane, _ -> pane.controller.press(Action.AUDITION) } +
            both("sound-master-listening", false, 4, 6, field = 3, settleMs = 260L) { pane, _ -> pane.controller.press(Action.AUDITION) } +
            both("sound-locked-held", false, 4, 6, field = 3) { pane, _ -> pane.state.lockedSubject = pane.state.instrument; pane.controller.press(Action.EDIT) } +
            listOf(
                Shot("vic-sound-noise-lane", false, false, slot = 7, field = 4, everywhere = true) { pane, _ -> pane.state.listenChannel = 3 },
                Shot("vic-sound-soprano", false, false, slot = 1, field = 4) { pane, _ -> pane.state.listenChannel = 2 },
                Shot("vic-sound-quiet-ntsc", false, false, slot = 3, field = 3, song = { quiet(false) }),
                Shot("ted-sound-voice", true, false, slot = 1, field = 2),
                Shot("ted-sound-noise", true, false, slot = 5, field = 3, everywhere = true),
                Shot("ted-sound-noise-lane", true, false, slot = 0x17, field = 5),
                Shot("ted-sound-voice-2", true, false, slot = 3, field = 5) { pane, _ -> pane.state.listenChannel = 1 },
                Shot("ted-sound-quiet-ntsc", true, false, slot = 3, field = 4, song = { quiet(true) }),
                Shot("ted-sound-sample", true, false, slot = 8, field = 3, everywhere = true),
                Shot("ted-sound-sample-root", true, false, slot = 7, field = 4),
                Shot("ted-sound-sample-loop", true, false, slot = 10, field = 6) { _, s -> s.editCbmInstrument(10, "Fixture") { it.copy(loop = true, loopStart = 900, root = 55) } },
                Shot("ted-sound-sample-none", true, false, slot = 7, field = 3, song = ::noSamples),
                Shot("ted-sound-sample-listening", true, false, slot = 8, field = 3, settleMs = 70L) { pane, _ -> pane.controller.press(Action.AUDITION) },
            ) +
            // Advanced face: the head rows, every page, and the Sample page's states.
            both("adv-slot", true, 2, 2, field = 0) +
            both("adv-name", true, 2, 2, row = Row.NAME) { pane, s -> custom(s); pane.state.textPos = 15 } +
            both("adv-listen", true, 4, 6, row = Row.LISTEN, everywhere = true) +
            both("adv-preset", true, 0x0C, 0x0C, row = Row.PRESET) +
            both("adv-page", true, 2, 2, row = Row.PAGE, page = Page.WAVE) { _, s -> custom(s) } +
            both("adv-volume-length", true, 2, 2, row = Row.LENGTH, step = 2) { _, s -> custom(s) } +
            both("adv-volume-loop", true, 2, 2, row = Row.LOOP, step = 5) { _, s -> custom(s) } +
            both("adv-volume-release", true, 2, 2, row = Row.RELEASE, step = 9) { _, s -> custom(s) } +
            both("adv-volume-steps", true, 2, 2, row = Row.STEPS, step = 6, everywhere = true) { _, s -> custom(s) } +
            both("adv-volume-steps-held", true, 2, 2, row = Row.STEPS, step = 3) { pane, s -> custom(s); pane.controller.press(Action.EDIT) } +
            both("adv-volume-empty", true, 3, 3, row = Row.STEPS) +
            both("adv-volume-append", true, 4, 6, row = Row.STEPS, step = 99) +
            both("adv-volume-listening", true, 2, 2, row = Row.LENGTH, settleMs = 150L) { pane, s -> custom(s); pane.controller.press(Action.AUDITION) } +
            both("adv-arpeggio-steps", true, 2, 2, row = Row.STEPS, page = Page.ARPEGGIO, step = 8) { _, s -> custom(s) } +
            both("adv-arpeggio-empty", true, 3, 3, row = Row.STEPS, page = Page.ARPEGGIO) +
            both("adv-pitch-mode", true, 2, 2, row = Row.MODE, page = Page.PITCH, step = 4, everywhere = true) { _, s -> custom(s) } +
            both("adv-wave-steps", true, 2, 2, row = Row.STEPS, page = Page.WAVE, step = 4, everywhere = true) { _, s -> custom(s) } +
            both("adv-long-envelope", true, 2, 2, row = Row.STEPS, step = 70) { _, s ->
                val top = s.song.cbm.chip.maxVolume
                s.setCbmInstrument(2, CbmInstrument(name = "Long", volume = CbmEnvelope(List(96) { top - (it * 5) % (top + 1) }, loop = 60, release = 90)), "Fixture")
            } +
            both("adv-empty", true, 40, 40, row = Row.PRESET) +
            both("adv-mode-row", true, 2, 2, field = -1) +
            listOf(
                Shot("vic-adv-pitch-noise-lane", false, true, slot = 2, row = Row.STEPS, page = Page.PITCH, step = 3) { pane, s -> custom(s); pane.state.listenChannel = 3 },
                Shot("ted-adv-kind", true, true, slot = 3, row = Row.KIND, everywhere = true),
                Shot("ted-adv-wave-row", true, true, slot = 4, row = Row.WAVE),
                Shot("ted-adv-wave-row-per-tick", true, true, slot = 5, row = Row.WAVE),
                Shot("ted-adv-sample-sample", true, true, slot = 7, row = Row.SAMPLE, page = Page.SAMPLE, everywhere = true),
                Shot("ted-adv-sample-root", true, true, slot = 7, row = Row.ROOT, page = Page.SAMPLE),
                Shot("ted-adv-sample-loop-start", true, true, slot = 10, row = Row.LOOP_START, page = Page.SAMPLE) { pane, s ->
                    s.editCbmInstrument(10, "Fixture") { it.copy(loop = true, loopStart = 700) }
                    pane.state.dpcmSample = 3
                },
                Shot("ted-adv-sample-list", true, true, slot = 8, row = Row.SAMPLES, page = Page.SAMPLE) { pane, _ -> pane.state.dpcmSample = 2 },
                Shot("ted-adv-sample-list-long", true, true, slot = 8, row = Row.SAMPLES, page = Page.SAMPLE, song = { manySamples(14) }) { pane, _ -> pane.state.dpcmSample = 11 },
                Shot("ted-adv-sample-name", true, true, slot = 8, row = Row.SAMPLE_NAME, page = Page.SAMPLE) { pane, _ -> pane.state.dpcmSample = 1; pane.state.textPos = 2 },
                Shot("ted-adv-sample-add", true, true, slot = 8, row = Row.ADD, page = Page.SAMPLE),
                Shot("ted-adv-sample-none", true, true, slot = 8, row = Row.SAMPLE, page = Page.SAMPLE, song = ::noSamples),
                Shot("ted-adv-sample-over", true, true, slot = 8, row = Row.SAMPLES, page = Page.SAMPLE, song = ::tooMuch) { pane, _ -> pane.state.dpcmSample = 5 },
                Shot("ted-adv-sample-listening", true, true, slot = 8, row = Row.SAMPLE, page = Page.SAMPLE, settleMs = 70L) { pane, _ -> pane.controller.press(Action.AUDITION) },
                Shot("ted-adv-sample-arpeggio", true, true, slot = 7, row = Row.STEPS, page = Page.ARPEGGIO),
            )
    }
}
