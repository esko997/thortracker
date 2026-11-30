package org.thortracker.system.pokey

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
import org.thortracker.system.pokey.PokeyInstrumentView.Page
import org.thortracker.system.pokey.PokeyInstrumentView.Row
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.RasterSurface
import java.io.File

/**
 * Draws the POKEY instrument editor in the Cartridge look into PNG files: both faces, every kind of sound, every
 * Advanced page and the states that change what is shown, at the canvas of every device. Opt-in like
 * [org.thortracker.ui.UiShotsTest]: it runs only when the environment variable `UI_SHOTS` is `1`. Files go to
 * `build/ui-shots` or to the folder named by `UI_SHOTS_DIR`; `POKEY_CART_SHOTS` (comma-separated parts of shot
 * names) limits which are drawn.
 */
class PokeyCartShotsTest {
    private class Display(val id: String, val width: Int, val height: Int, val zoom: PaneZoom = PaneZoom.NORMAL)

    /**
     * One picture: the slot, the face, where the cursor is ([row] on Advanced, [field] on Sound) and what to do to
     * the song and the pane before drawing. [everywhere] shots are drawn in Basic on every display too, and in the
     * classic look.
     */
    private class Shot(
        val id: String, val advanced: Boolean, val slot: Int = 1, val field: Int = 2, val page: Page = Page.SOUND, val row: Row? = null,
        val step: Int = 0, val listen: Int = 0, val settleMs: Long = 60_000L, val everywhere: Boolean = false,
        val song: (Song) -> Song = { it }, val prepare: (PaneView, EditorSession) -> Unit = { _, _ -> },
    )

    @Test
    fun rendersThePokeySoundScreens() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        System.setProperty("java.awt.headless", "true")
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile
        val only = System.getenv("POKEY_CART_SHOTS")?.split(',')?.filter { it.isNotBlank() }
        for (shot in SHOTS) for (display in DISPLAYS) for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) {
            if (!shot.everywhere && display !== DISPLAYS[0] && palette.basic) continue
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, palette)
            val file = surface.writePng(File(dir, "pokeycart-${shot.id}-${display.id}-${palette.id}.png"))
            println("ui-shot ${file.path}")
            assertTrue("${file.name} is blank", distinctColours(surface) > 8)
        }
        // The classic look of the same states, to compare what each one shows.
        for (shot in SHOTS) for (display in if (shot.id.startsWith("cursor-")) DISPLAYS else listOf(DISPLAYS[0])) {
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, Palette.SLATE)
            println("ui-shot ${surface.writePng(File(dir, "pokeyclassic-${shot.id}-${display.id}.png")).path}")
        }
    }

    private fun render(shot: Shot, display: Display, palette: Palette): RasterSurface {
        val surface = RasterSurface(display.width, display.height)
        var now = 0L
        val session = EditorSession(shot.song(PokeySystem.demo()))
        val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = shot.slot, zoom = display.zoom, listenChannel = shot.listen)
        PokeySoundFace.panel(state).advanced = shot.advanced
        val pane = PaneView(session, state, 2f, surface, { now }, {})
        pane.palette = palette
        pane.controllerFocused = true
        fun place() {
            state.envelope = PokeyInstrumentView.pages(session.song, state).indexOf(shot.page).coerceAtLeast(0)
            state.envStep = shot.step
            state.instField = if (shot.advanced && shot.row != null) PokeyInstrumentView.rows(session.song, state).indexOf(shot.row) else shot.field
        }
        place()
        shot.prepare(pane, session)
        // The pane settled its cursor on the song as it was; put it where the shot wants it on the song as prepared.
        place()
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
        )

        // The demo's slots: the presets in order, then the digi kit.
        const val LEAD = 1
        const val MAJOR = 3
        const val BUZZ = 5
        const val BASS16 = 6
        const val PHASING = 7
        const val SAW = 8
        const val SAW16 = 9
        const val SNARE = 10
        const val KICK = 12
        const val THUMP = 13
        const val SYNC = 14
        const val DIGI_KICK = 16
        const val DIGI_SNARE = 17
        const val EMPTY = 40

        private fun env(vararg values: Int, loop: Int = -1, release: Int = -1) = NesEnvelope(values.toList(), loop, release)

        /** A sound that uses everything: a looping volume with a release, an arpeggio, a relative pitch bend, a distortion program. */
        private fun custom(session: EditorSession, slot: Int = 20, kind: PokeyKind = PokeyKind.TONE) {
            session.setPokeyInstrument(slot, PokeyInstrument(
                name = "Long name here!!", kind = kind, pitchRelative = true,
                volume = env(15, 13, 11, 9, 8, 9, 10, 9, 8, 6, 4, 2, 0, loop = 4, release = 9),
                arpeggio = env(0, 0, 4, 4, 7, 7, 12, 12, -5, -5, loop = 2),
                pitch = env(0, 6, 12, 24, 40, 24, 12, 0, -12, -40, -60, -64, loop = 1),
                distortion = env(5, 5, 6, 6, 2, 4, 8, 0, 1, 3, 7, loop = 2, release = 8),
                partnerVolume = 6, partnerDistortion = 6, filterOffset = -12,
            ), "Fixture")
        }

        private fun pal15(song: Song): Song = song.copy(sound = song.pokey.copy(machine = PokeyMachine.PAL, base15 = true, poly9 = true))

        /** Samples enough to fill the list and overrun the memory. */
        private fun crowded(song: Song): Song = song.copy(sound = song.pokey.copy(samples = song.pokey.samples +
            List(9) { k -> PokeySample(listOf("Clap", "Crash cymbal", "Ride", "Cowbell", "Vox ah", "", "Rim", "Shaker long", "Bass hit")[k], List(900 + k * 3500) { (it * (k + 3) / 7) % 16 }) }))

        val SHOTS = listOf(
            Shot("sound-voice", false, slot = LEAD, field = 2, everywhere = true),
            Shot("sound-grain-buzz", false, slot = BUZZ, field = 3),
            Shot("sound-clock-16bit", false, slot = BASS16, field = 4, listen = 1),
            Shot("sound-16bit-pokey4", false, slot = BASS16, field = 5, listen = 3),
            Shot("sound-motion-highpass", false, slot = PHASING, field = 6),
            Shot("sound-saw", false, slot = SAW, field = 6, everywhere = true),
            Shot("sound-partner-16bit-saw", false, slot = SAW16, field = 7, listen = 1) { _, s -> s.setPokeyPartnerVolume(SAW16, 5) },
            Shot("sound-noise-custom", false, slot = SNARE, field = 3),
            Shot("sound-volume-only", false, slot = THUMP, field = 5),
            Shot("sound-sample", false, slot = DIGI_KICK, field = 3, everywhere = true),
            Shot("sound-sample-loop", false, slot = DIGI_SNARE, field = 6, listen = 1) { _, s -> s.setPokeyLoop(DIGI_SNARE, 600) },
            Shot("sound-sample-import", false, slot = DIGI_SNARE, field = 7),
            Shot("sound-name", false, slot = MAJOR, field = 1) { pane, _ -> pane.state.textPos = 3 },
            Shot("sound-mode", false, slot = MAJOR, field = -1),
            Shot("sound-listening", false, slot = LEAD, field = 2, settleMs = 250L) { pane, _ -> pane.controller.press(Action.AUDITION) },
            Shot("sound-redirected", false, slot = BASS16, field = 2, listen = 0),
            Shot("sound-fast-unavailable", false, slot = SYNC, field = 4, listen = 1),
            Shot("sound-locked", false, slot = KICK, field = 5) { pane, _ -> pane.state.lockedSubject = KICK },
            Shot("sound-empty", false, slot = EMPTY, field = 3),
            Shot("sound-pal-15k-last-slot", false, slot = 64, field = 3, song = ::pal15) { _, s -> custom(s, 64) },
            Shot("adv-slot", true, slot = 2, field = 0),
            Shot("adv-name", true, slot = 20, row = Row.NAME) { pane, s -> custom(s); pane.state.textPos = 15 },
            Shot("adv-listen-redirected", true, slot = BASS16, row = Row.LISTEN, listen = 2),
            Shot("adv-kind", true, slot = BASS16, row = Row.KIND, listen = 1, everywhere = true),
            Shot("adv-kind-highpass", true, slot = PHASING, row = Row.KIND),
            Shot("adv-preset", true, slot = BUZZ, row = Row.PRESET),
            Shot("adv-clock-unavailable", true, slot = SYNC, row = Row.CLOCK, listen = 1),
            Shot("adv-filter", true, slot = PHASING, row = Row.FILTER),
            Shot("adv-difference", true, slot = SAW, row = Row.DIFFERENCE),
            Shot("adv-partner-dist", true, slot = SAW16, row = Row.PARTNER_DIST, listen = 1) { _, s -> s.setPokeyPartnerVolume(SAW16, 9) },
            Shot("adv-partner-vol", true, slot = SAW16, row = Row.PARTNER_VOL, listen = 1),
            Shot("adv-pitch-mode", true, slot = KICK, row = Row.MODE),
            Shot("adv-volume-only", true, slot = THUMP, row = Row.PRESET),
            Shot("adv-15k-warning", true, slot = BUZZ, row = Row.CLOCK, song = ::pal15),
            Shot("adv-page", true, slot = 20, row = Row.PAGE, page = Page.DISTORTION) { _, s -> custom(s) },
            Shot("adv-volume-length", true, slot = 20, row = Row.LENGTH, page = Page.VOLUME, step = 2) { _, s -> custom(s) },
            Shot("adv-volume-loop", true, slot = 20, row = Row.LOOP, page = Page.VOLUME, step = 5) { _, s -> custom(s) },
            Shot("adv-volume-release", true, slot = 20, row = Row.ENV_RELEASE, page = Page.VOLUME, step = 9) { _, s -> custom(s) },
            Shot("adv-volume-steps", true, slot = 20, row = Row.STEPS, page = Page.VOLUME, step = 6, everywhere = true) { _, s -> custom(s) },
            Shot("adv-volume-steps-held", true, slot = 20, row = Row.STEPS, page = Page.VOLUME, step = 3) { pane, s -> custom(s); pane.controller.press(Action.EDIT) },
            Shot("adv-volume-append", true, slot = LEAD, row = Row.STEPS, page = Page.VOLUME, step = 99),
            Shot("adv-volume-listening", true, slot = 20, row = Row.LENGTH, page = Page.VOLUME, settleMs = 150L) { pane, s -> custom(s); pane.controller.press(Action.AUDITION) },
            Shot("adv-arpeggio-steps", true, slot = 20, row = Row.STEPS, page = Page.ARPEGGIO, step = 8) { _, s -> custom(s) },
            Shot("adv-arpeggio-empty", true, slot = LEAD, row = Row.STEPS, page = Page.ARPEGGIO),
            Shot("adv-pitch-steps", true, slot = 20, row = Row.MODE, page = Page.PITCH, step = 4) { _, s -> custom(s) },
            Shot("adv-distortion-steps", true, slot = 20, row = Row.STEPS, page = Page.DISTORTION, step = 6, everywhere = true) { _, s -> custom(s) },
            Shot("adv-long-envelope", true, slot = 20, row = Row.STEPS, page = Page.VOLUME, step = 70) { _, s ->
                s.setPokeyInstrument(20, PokeyInstrument(name = "Long", volume = NesEnvelope(List(96) { 15 - (it * 5) % 16 }, loop = 60, release = 90)), "Fixture")
            },
            Shot("adv-sample", true, slot = DIGI_KICK, row = Row.SAMPLE, page = Page.SAMPLE),
            Shot("adv-sample-root", true, slot = DIGI_KICK, row = Row.ROOT, page = Page.SAMPLE),
            Shot("adv-sample-rate", true, slot = DIGI_SNARE, row = Row.RATE, page = Page.SAMPLE, listen = 1),
            Shot("adv-sample-loop", true, slot = DIGI_SNARE, row = Row.SAMPLE_LOOP, page = Page.SAMPLE) { pane, s -> s.setPokeyLoop(DIGI_SNARE, 600); pane.state.dpcmSample = 1 },
            Shot("adv-samples", true, slot = DIGI_SNARE, row = Row.SAMPLES, page = Page.SAMPLE, everywhere = true) { pane, _ -> pane.state.dpcmSample = 2 },
            Shot("adv-sample-name", true, slot = DIGI_SNARE, row = Row.SAMPLE_NAME, page = Page.SAMPLE) { pane, _ -> pane.state.dpcmSample = 3; pane.state.textPos = 2 },
            Shot("adv-sample-add", true, slot = DIGI_SNARE, row = Row.ADD, page = Page.SAMPLE),
            Shot("adv-samples-crowded", true, slot = DIGI_KICK, row = Row.SAMPLES, page = Page.SAMPLE, song = ::crowded) { pane, _ -> pane.state.dpcmSample = 9 },
            Shot("adv-samples-none", true, slot = 20, row = Row.SAMPLE, page = Page.SAMPLE, song = { it.copy(sound = it.pokey.copy(samples = emptyList())) }) { _, s -> custom(s, 20, PokeyKind.SAMPLE) },
            Shot("adv-sample-sound-page", true, slot = DIGI_KICK, row = Row.KIND, page = Page.SOUND),
            Shot("adv-empty", true, slot = EMPTY, row = Row.KIND),
            Shot("adv-empty-volume", true, slot = EMPTY, row = Row.STEPS, page = Page.VOLUME),
            Shot("adv-mode-row", true, slot = 2, field = -1),
            // Where the D-pad's cursor stands on the places it can now reach: the strip, the page tabs, the steps.
            Shot("cursor-sound-strip", false, slot = LEAD, field = PokeySoundFace.STRIP, everywhere = true),
            Shot("cursor-sound-strip-held", false, slot = LEAD, field = PokeySoundFace.STRIP) { pane, _ -> pane.controller.press(Action.EDIT) },
            Shot("cursor-adv-strip", true, slot = BASS16, field = 0, everywhere = true),
            Shot("cursor-adv-page-tabs", true, slot = 20, row = Row.PAGE, page = Page.VOLUME, everywhere = true) { _, s -> custom(s) },
            Shot("cursor-adv-steps", true, slot = 20, row = Row.STEPS, page = Page.ARPEGGIO, step = 3, everywhere = true) { _, s -> custom(s) },
            Shot("cursor-adv-sound-page-tabs", true, slot = PHASING, row = Row.PAGE, everywhere = true),
        )
    }
}
