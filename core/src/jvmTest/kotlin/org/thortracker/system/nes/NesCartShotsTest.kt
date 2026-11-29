package org.thortracker.system.nes

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.model.Song
import org.thortracker.system.nes.NesInstrumentView.Row
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.RasterSurface
import java.io.File

/**
 * Draws the NES sound editor in the Cartridge look into PNG files: both faces, every voice of the Sound face and
 * every page of every chip, at the canvas of every device. Opt-in like [org.thortracker.ui.UiShotsTest]: it runs
 * only when the environment variable `UI_SHOTS` is `1`. Files go to `build/ui-shots` or to the folder named by
 * `UI_SHOTS_DIR`; `NES_CART_SHOTS` (comma-separated parts of shot names) limits which are drawn.
 */
class NesCartShotsTest {
    private class Display(val id: String, val width: Int, val height: Int, val zoom: PaneZoom = PaneZoom.NORMAL)

    /**
     * One picture: the song ([expansion]'s demo), the sound ([chip], and [nth] of that chip's sounds), the face, the
     * channel Listen plays on ([listen], or the one the sound plays on most), the page, and where the cursor is
     * ([row] on Advanced, [field] on Sound). [everywhere] shots are drawn in Basic on every display too.
     */
    private class Shot(
        val id: String, val expansion: NesExpansion, val chip: NesChip, val advanced: Boolean, val nth: Int = 0, val listen: Int = -1,
        val field: Int = 2, val page: Int = 0, val row: Row? = null, val step: Int = 0, val settleMs: Long = 60_000L, val everywhere: Boolean = false,
        val song: (() -> Song)? = null, val prepare: (PaneView, EditorSession) -> Unit = { _, _ -> },
    )

    @Test
    fun rendersTheNesSoundScreens() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        System.setProperty("java.awt.headless", "true")
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile
        val only = System.getenv("NES_CART_SHOTS")?.split(',')?.filter { it.isNotBlank() }
        for (shot in SHOTS) for (display in DISPLAYS) for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) {
            // Every state on every display in Full; the [Shot.everywhere] ones in Basic too.
            if (!shot.everywhere && palette.basic) continue
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, palette)
            val file = surface.writePng(File(dir, "nescart-${shot.id}-${display.id}-${palette.id}.png"))
            println("ui-shot ${file.path}")
            assertTrue("${file.name} is blank", distinctColours(surface) > 8)
        }
        // The classic look of the same states, to compare what each one shows.
        for (shot in SHOTS) for (display in if (shot.id.startsWith("cursor-")) DISPLAYS else listOf(DISPLAYS[0])) {
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, Palette.SLATE)
            println("ui-shot ${surface.writePng(File(dir, "nesclassic-${shot.id}-${display.id}.png")).path}")
        }
    }

    private fun render(shot: Shot, display: Display, palette: Palette): RasterSurface {
        val surface = RasterSurface(display.width, display.height)
        var now = 0L
        val session = EditorSession(shot.song?.invoke() ?: shot.expansion.system.demo())
        val slot = slotOf(session.song, shot.chip, shot.nth)
        val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = slot, zoom = display.zoom)
        NesSoundFace.panel(state).advanced = shot.advanced
        state.listenChannel = if (shot.listen >= 0) shot.listen else listenFor(session.song, slot)
        state.envelope = shot.page
        state.envStep = shot.step
        val pane = PaneView(session, state, 2f, surface, { now }, {})
        pane.palette = palette
        pane.controllerFocused = true
        shot.prepare(pane, session)
        state.instField = if (shot.advanced) (if (shot.row == null) shot.field else NesInstrumentView.rows(state, session.song).indexOf(shot.row)) else shot.field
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

    companion object {
        private val DISPLAYS = listOf(
            Display("brick", 1024, 768),
            Display("deck", 1280, 800),
            Display("thor-top", 1920, 1080),
            Display("thor-bottom", 1240, 1080),
            Display("deck-small", 1280, 800, PaneZoom.SMALL),
        )

        /** The [nth] slot of [song] that holds a named sound of [chip]. */
        fun slotOf(song: Song, chip: NesChip, nth: Int): Int {
            val slots = song.nes.instruments.indices.filter { song.nes.instruments[it].chip == chip && !song.nes.instruments[it].name.startsWith("Sound ") }
            return (slots.getOrNull(nth) ?: slots.lastOrNull() ?: 0) + 1
        }

        /** The channel [slot] plays on most, or the first of its chip. */
        fun listenFor(song: Song, slot: Int): Int {
            val chip = song.nesInstrument(slot)?.chip ?: NesChip.APU
            return NesInstrumentView.mostUsedChannel(song, slot)
                ?: song.system.channels.indices.firstOrNull { NesRules.chip(song.nes.expansion, it) == chip } ?: 0
        }

        private val NONE = NesExpansion.NONE
        private val VRC6 = NesExpansion.VRC6
        private val VRC7 = NesExpansion.VRC7
        private val MMC5 = NesExpansion.MMC5
        private val S5B = NesExpansion.S5B
        private val FDS = NesExpansion.FDS
        private val EPSM = NesExpansion.EPSM
        private val N163 = NesExpansion.n163(4)

        private val SHOTS = listOf(
            // The 2A03: the Sound face of each voice.
            Shot("apu-sound-pulse", NONE, NesChip.APU, false, listen = 0, field = 3, everywhere = true),
            Shot("apu-sound-triangle", NONE, NesChip.APU, false, nth = 3, listen = 2, field = 3),
            Shot("apu-sound-noise", NONE, NesChip.APU, false, nth = 6, listen = 3, field = 3),
            Shot("apu-sound-noise-short", NONE, NesChip.APU, false, nth = 7, listen = 3, field = 3) { pane, s ->
                s.editNesInstrument(pane.state.instrument, "Fixture") { it.copy(duty = NesEnvelope(listOf(1))) }
            },
            Shot("apu-sound-dpcm", NONE, NesChip.APU, false, nth = 9, listen = 4, field = 4) { pane, _ -> pane.state.dpcmKey = 36 },
            Shot("apu-sound-dpcm-unmapped", NONE, NesChip.APU, false, nth = 0, listen = 4, field = 3),
            Shot("apu-sound-name", NONE, NesChip.APU, false, nth = 1, listen = 1, field = 1) { pane, _ -> pane.state.textPos = 3 },
            Shot("apu-sound-mode", NONE, NesChip.APU, false, nth = 2, listen = 0, field = -1),
            Shot("apu-sound-listening", NONE, NesChip.APU, false, nth = 3, listen = 0, field = 4, settleMs = 250L) { pane, _ -> pane.controller.press(Action.AUDITION) },
            // The 2A03: Advanced.
            Shot("apu-adv-slot", NONE, NesChip.APU, true, field = 0),
            Shot("apu-adv-volume-steps", NONE, NesChip.APU, true, nth = 2, page = 0, row = Row.STEPS, step = 3, everywhere = true),
            Shot("apu-adv-volume-loop", NONE, NesChip.APU, true, nth = 3, page = 0, row = Row.LOOP) { pane, s ->
                s.editNesInstrument(pane.state.instrument, "Fixture") { it.copy(volume = NesEnvelope(listOf(15, 13, 11, 9, 8, 9, 10, 9, 8, 6, 4, 2, 0), loop = 4, release = 9)) }
            },
            Shot("apu-adv-arpeggio", NONE, NesChip.APU, true, nth = 5, page = 1, row = Row.STEPS, step = 1),
            Shot("apu-adv-pitch-mode", NONE, NesChip.APU, true, nth = 4, page = 2, row = Row.MODE),
            Shot("apu-adv-duty-triangle", NONE, NesChip.APU, true, nth = 3, page = 3, listen = 2, row = Row.LISTEN),
            Shot("apu-adv-name", NONE, NesChip.APU, true, nth = 1, row = Row.NAME) { pane, _ -> pane.state.textPos = 4 },
            Shot("apu-adv-page", NONE, NesChip.APU, true, nth = 1, page = 3, row = Row.ENVELOPE),
            Shot("apu-adv-dpcm-key", NONE, NesChip.APU, true, nth = 9, page = 4, row = Row.KEY, everywhere = true) { pane, _ -> pane.state.dpcmKey = 36 },
            Shot("apu-adv-dpcm-samples", NONE, NesChip.APU, true, nth = 9, page = 4, row = Row.SAMPLES) { pane, _ -> pane.state.dpcmKey = 38; pane.state.dpcmSample = 2 },
            Shot("apu-adv-dpcm-empty", NONE, NesChip.APU, true, nth = 0, page = 4, row = Row.ADD) { _, s ->
                s.replaceSong(s.song.copy(sound = s.song.nes.copy(samples = emptyList(), instruments = s.song.nes.instruments.map { it.copy(dpcm = emptyMap()) })))
            },
            // VRC6: its pulses and its saw.
            Shot("vrc6-sound-pulse", VRC6, NesChip.VRC6, false, nth = 2, listen = 5, field = 3, everywhere = true),
            Shot("vrc6-sound-saw", VRC6, NesChip.VRC6, false, nth = 0, listen = 7, field = 3),
            Shot("vrc6-adv-saw", VRC6, NesChip.VRC6, true, nth = 0, listen = 7, row = Row.SAW),
            Shot("vrc6-adv-duty", VRC6, NesChip.VRC6, true, nth = 2, listen = 5, page = 3, row = Row.STEPS, step = 2),
            Shot("vrc6-adv-chip", VRC6, NesChip.VRC6, true, nth = 1, row = Row.CHIP),
            // MMC5: its pulses play 2A03 sounds; its PCM lane has a page.
            Shot("mmc5-sound-pulse", MMC5, NesChip.APU, false, nth = 5, listen = 5, field = 3),
            Shot("mmc5-sound-pcm", MMC5, NesChip.APU, false, listen = 7, field = 4, everywhere = true, song = { NesMmc5DemoSong.pcmDemo() }) { pane, s -> pcmKey(pane, s) },
            Shot("mmc5-adv-pcm-key", MMC5, NesChip.APU, true, listen = 7, page = NesInstrumentView.PCM_PAGE, row = Row.PCM_PITCH, everywhere = true, song = { NesMmc5DemoSong.pcmDemo() }) { pane, s -> pcmKey(pane, s) },
            Shot("mmc5-adv-pcm-samples", MMC5, NesChip.APU, true, listen = 7, page = NesInstrumentView.PCM_PAGE, row = Row.PCM_SAMPLES, song = { NesMmc5DemoSong.pcmDemo() }) { pane, s -> pcmKey(pane, s); pane.state.dpcmSample = 1 },
            Shot("mmc5-adv-pcm-empty", MMC5, NesChip.APU, true, nth = 5, listen = 7, page = NesInstrumentView.PCM_PAGE, row = Row.PCM_ADD),
            // The Sunsoft 5B.
            Shot("s5b-sound", S5B, NesChip.S5B, false, nth = 1, listen = 5, field = 5, everywhere = true),
            Shot("s5b-sound-no-envelope", S5B, NesChip.S5B, false, nth = 0, listen = 6, field = 3),
            Shot("s5b-adv-mixer", S5B, NesChip.S5B, true, nth = 4, listen = 5, page = 3, row = Row.STEPS, step = 1),
            Shot("s5b-adv-noise", S5B, NesChip.S5B, true, nth = 4, listen = 5, page = 4, row = Row.LENGTH),
            Shot("s5b-adv-envelope", S5B, NesChip.S5B, true, nth = 1, listen = 5, page = NesInstrumentView.S5B_ENV_PAGE, row = Row.ENV_SHAPE, everywhere = true),
            Shot("s5b-adv-envelope-manual", S5B, NesChip.S5B, true, nth = 2, listen = 5, page = NesInstrumentView.S5B_ENV_PAGE, row = Row.ENV_PERIOD) { pane, s ->
                s.editNesS5b(pane.state.instrument, "Fixture") { it.copy(autoPitch = false, period = 600) }
            },
            Shot("s5b-adv-envelope-off", S5B, NesChip.S5B, true, nth = 0, listen = 5, page = NesInstrumentView.S5B_ENV_PAGE, row = Row.ENV_AUTO),
            Shot("s5b-adv-volume-muted", S5B, NesChip.S5B, true, nth = 1, listen = 5, page = 0, row = Row.LISTEN),
            // The Namco 163.
            Shot("n163-sound", N163, NesChip.N163, false, nth = 0, listen = 5, field = 3, everywhere = true),
            Shot("n163-adv-waves", N163, NesChip.N163, true, nth = 0, listen = 5, page = NesInstrumentView.WAVE_PAGE, row = Row.WAVE_SAMPLES, everywhere = true) { pane, _ -> pane.state.waveCol = 5 },
            Shot("n163-adv-position", N163, NesChip.N163, true, nth = 1, listen = 5, page = NesInstrumentView.WAVE_PAGE, row = Row.WAVE_POSITION),
            Shot("n163-adv-sequence", N163, NesChip.N163, true, nth = 2, listen = 5, page = NesInstrumentView.WAVE_PAGE, row = Row.WAVE_INDEX) { pane, s ->
                s.editNesWave(pane.state.instrument, "Fixture") { w ->
                    val ram = N163Waves.ram(s.song)
                    N163Waves.withRelease(N163Waves.withLoop(N163Waves.withPreset(N163Waves.withCount(w, 6, ram), WavePreset.PWM, ram), 1, ram), 4, ram).copy(position = 8)
                }
                pane.state.wave = 2
            },
            Shot("n163-adv-big-wave", N163, NesChip.N163, true, nth = 0, listen = 5, page = NesInstrumentView.WAVE_PAGE, row = Row.WAVE_SIZE) { pane, s ->
                s.editNesWave(pane.state.instrument, "Fixture") { N163Waves.withSize(it, 128, N163Waves.ram(s.song)) }
            },
            Shot("n163-adv-volume", N163, NesChip.N163, true, nth = 0, listen = 5, page = 0, row = Row.STEPS),
            // The Famicom Disk System.
            Shot("fds-sound", FDS, NesChip.FDS, false, nth = 0, listen = 5, field = 4, everywhere = true),
            Shot("fds-adv-waves", FDS, NesChip.FDS, true, nth = 0, listen = 5, page = NesInstrumentView.WAVE_PAGE, row = Row.WAVE_SAMPLES, everywhere = true) { pane, _ -> pane.state.waveCol = 20 },
            Shot("fds-adv-sequence", FDS, NesChip.FDS, true, nth = 1, listen = 5, page = NesInstrumentView.WAVE_PAGE, row = Row.WAVE_REPEAT) { pane, s ->
                s.editNesFds(pane.state.instrument, "Fixture") { FdsEdits.withLoop(FdsEdits.withPreset(FdsEdits.withCount(it, 5), WavePreset.PWM2), 2) }
                pane.state.wave = 3
            },
            Shot("fds-adv-modulation", FDS, NesChip.FDS, true, nth = 0, listen = 5, page = NesInstrumentView.MOD_PAGE, row = Row.MOD_TABLE, everywhere = true) { pane, _ -> pane.state.programField = 9 },
            Shot("fds-adv-modulation-auto", FDS, NesChip.FDS, true, nth = 1, listen = 5, page = NesInstrumentView.MOD_PAGE, row = Row.MOD_NUMER) { pane, s ->
                s.editNesFds(pane.state.instrument, "Fixture") { FdsEdits.withModPreset(it, WavePreset.TRIANGLE).copy(autoMod = true, autoModNumer = 3, autoModDenom = 2, modDepth = 20) }
            },
            // The VRC7.
            Shot("vrc7-sound", VRC7, NesChip.VRC7, false, nth = 0, listen = 5, field = 4, everywhere = true),
            Shot("vrc7-sound-rom", VRC7, NesChip.VRC7, false, nth = 1, listen = 6, field = 3),
            Shot("vrc7-adv-patch", VRC7, NesChip.VRC7, true, nth = 1, listen = 5, page = NesInstrumentView.FM_PAGE, row = Row.PATCH),
            Shot("vrc7-adv-custom-cell", VRC7, NesChip.VRC7, true, nth = 0, listen = 5, page = NesInstrumentView.FM_PAGE, row = Row.FM_AR, everywhere = true) { pane, _ -> pane.state.programField = 1 },
            Shot("vrc7-adv-volume", VRC7, NesChip.VRC7, true, nth = 0, listen = 5, page = 0, row = Row.STEPS),
            // The EPSM.
            Shot("epsm-sound-ssg", EPSM, NesChip.EPSM, false, nth = 1, listen = 5, field = 4),
            Shot("epsm-sound-fm", EPSM, NesChip.EPSM, false, nth = 4, listen = 8, field = 3, everywhere = true),
            Shot("epsm-sound-rhythm", EPSM, NesChip.EPSM, false, nth = 4, listen = 15, field = 3),
            Shot("epsm-adv-fm", EPSM, NesChip.EPSM, true, nth = 4, listen = 8, page = NesInstrumentView.EPSM_FM_PAGE, row = Row.OPN_BRIGHTNESS, everywhere = true),
            Shot("epsm-adv-fm-last", EPSM, NesChip.EPSM, true, nth = 5, listen = 8, page = NesInstrumentView.EPSM_FM_PAGE, row = Row.EPSM_PAN),
            Shot("epsm-adv-expert", EPSM, NesChip.EPSM, true, nth = 4, listen = 8, page = NesInstrumentView.EPSM_EXPERT_PAGE, row = Row.OPN_OP_TL, everywhere = true) { pane, _ -> pane.state.programField = 2 },
            Shot("epsm-adv-expert-head", EPSM, NesChip.EPSM, true, nth = 6, listen = 9, page = NesInstrumentView.EPSM_EXPERT_PAGE, row = Row.OPN_AMS),
            Shot("epsm-adv-rhythm", EPSM, NesChip.EPSM, true, nth = 4, listen = 15, page = NesInstrumentView.EPSM_RHYTHM_PAGE, row = Row.RHYTHM_LEVEL, everywhere = true),
            Shot("epsm-adv-ssg-env", EPSM, NesChip.EPSM, true, nth = 1, listen = 5, page = NesInstrumentView.S5B_ENV_PAGE, row = Row.ENV_OCTAVE),
            Shot("epsm-adv-listening", EPSM, NesChip.EPSM, true, nth = 4, listen = 8, page = NesInstrumentView.EPSM_FM_PAGE, row = Row.OPN_ATTACK, settleMs = 120L) { pane, _ -> pane.controller.press(Action.AUDITION) },
            // Where the D-pad's cursor stands on the places it can now reach: the strip, the page tabs on the band,
            // the steps beside the list, the grids.
            Shot("cursor-apu-sound-strip", NONE, NesChip.APU, false, listen = 0, field = NesSoundFace.STRIP, everywhere = true),
            Shot("cursor-dpcm-sound-strip-held", NONE, NesChip.APU, false, nth = 9, listen = 4, field = NesSoundFace.STRIP) { pane, _ -> pane.controller.press(Action.EDIT) },
            Shot("cursor-apu-adv-tabs", NONE, NesChip.APU, true, nth = 2, page = 1, row = Row.ENVELOPE, everywhere = true),
            Shot("cursor-apu-adv-steps", NONE, NesChip.APU, true, nth = 2, page = 0, row = Row.STEPS, step = 2, everywhere = true),
            Shot("cursor-apu-adv-dpcm-tabs", NONE, NesChip.APU, true, nth = 9, page = 4, row = Row.ENVELOPE, everywhere = true) { pane, _ -> pane.state.dpcmKey = 36 },
            Shot("cursor-vrc7-adv-tabs", VRC7, NesChip.VRC7, true, nth = 0, listen = 5, page = NesInstrumentView.FM_PAGE, row = Row.ENVELOPE, everywhere = true),
            Shot("cursor-n163-adv-samples", N163, NesChip.N163, true, nth = 0, listen = 5, page = NesInstrumentView.WAVE_PAGE, row = Row.WAVE_SAMPLES, everywhere = true) { pane, _ -> pane.state.waveCol = 9 },
            Shot("cursor-epsm-adv-grid-op4", EPSM, NesChip.EPSM, true, nth = 4, listen = 8, page = NesInstrumentView.EPSM_EXPERT_PAGE, row = Row.OPN_OP_AR, everywhere = true) { pane, _ -> pane.state.programField = 3 },
        )

        /** Shows a key the sound maps to a PCM sample. */
        private fun pcmKey(pane: PaneView, session: EditorSession) {
            pane.state.instrument = session.song.nes.instruments.indexOfLast { it.pcm.isNotEmpty() } + 1
            val ins = session.song.nesInstrument(pane.state.instrument) ?: return
            ins.pcm.keys.minOrNull()?.let { pane.state.dpcmKey = it; pane.state.dpcmSample = ins.pcm.getValue(it).sample }
        }
    }
}
