package org.thortracker.system.ym2612

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.model.Song
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.RasterSurface
import java.io.File

/**
 * Draws the Mega Drive instrument view in the Cartridge look into PNG files: both faces of all three kinds of
 * sound, every Advanced page, several focused controls and every special state, at the canvas of every device.
 * Opt-in like [org.thortracker.ui.UiShotsTest]: it runs only when the environment variable `UI_SHOTS` is `1`. Files
 * go to `build/ui-shots` or to the folder named by `UI_SHOTS_DIR`; `YM_CART_SHOTS` (comma-separated parts of shot
 * names) limits which are drawn.
 */
class YmCartShotsTest {
    private class Display(val id: String, val width: Int, val height: Int, val zoom: PaneZoom = PaneZoom.NORMAL)

    /** One picture: the pane state, what to do to the pane before drawing, and when the settled frame is drawn. */
    private class Shot(
        val id: String, val advanced: Boolean, val page: Int, val field: Int, val slot: Int = LEAD, val operator: Int = 0,
        val channel: Int = 0, val settleMs: Long = 60_000L, val everywhere: Boolean = false, val song: () -> Song = { YmDemoSong.xgm2Demo() },
        val prepare: (PaneView, EditorSession) -> Unit = { _, _ -> },
    )

    @Test
    fun rendersTheMegaDriveSoundScreens() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        System.setProperty("java.awt.headless", "true")
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile
        val only = System.getenv("YM_CART_SHOTS")?.split(',')?.filter { it.isNotBlank() }
        for (shot in SHOTS) for (display in DISPLAYS) for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) {
            if (!shot.everywhere && display !== DISPLAYS[0] && palette.basic) continue
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, palette)
            val file = surface.writePng(File(dir, "ymcart-${shot.id}-${display.id}-${palette.id}.png"))
            println("ui-shot ${file.path}")
            assertTrue("${file.name} is blank", distinctColours(surface) > 8)
        }
        // The classic look of the same states, to compare what each one shows.
        for (shot in SHOTS.filter { it.everywhere }) for (display in if (shot.id.startsWith("cursor-")) DISPLAYS else listOf(DISPLAYS[0], DISPLAYS[4])) {
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, Palette.SLATE)
            println("ui-shot ${surface.writePng(File(dir, "ymclassic-${shot.id}-${display.id}.png")).path}")
        }
    }

    private fun render(shot: Shot, display: Display, palette: Palette): RasterSurface {
        val surface = RasterSurface(display.width, display.height)
        var now = 0L
        val session = EditorSession(shot.song())
        val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = shot.slot, instField = shot.field, zoom = display.zoom, listenChannel = shot.channel)
        state.ymPanel.advanced = shot.advanced
        state.envelope = shot.page
        state.envStep = shot.operator
        val pane = PaneView(session, state, 2f, surface, { now }, {})
        pane.palette = palette
        pane.controllerFocused = true
        shot.prepare(pane, session)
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

        // Slots of the XGM2 demo: the presets in order, then the FM 3 chord voices and the PCM kits.
        const val BASS = 1
        const val BELL = 5
        const val LEAD = 7
        const val ORGAN = 8
        const val KICK = 11
        const val PSG_LEAD = 16
        const val NOISE_HAT = 21
        const val CH3_MINOR = 40
        const val KIT = 48
        const val BASS_KIT = 50
        const val EMPTY = 64

        const val PSG_1 = YmRules.PSG_FIRST
        const val NOISE = YmRules.NOISE
        const val PCM_1 = YmRules.PCM_FIRST

        val SHOTS = listOf(
            Shot("fm-sound-brightness", false, 0, 2, everywhere = true),
            Shot("fm-sound-structure", false, 0, 3, slot = BASS),
            Shot("fm-sound-harmonics", false, 0, 4, slot = BELL),
            Shot("fm-sound-contour-held", false, 0, 6, slot = ORGAN) { pane, _ -> pane.controller.press(Action.EDIT) },
            Shot("fm-sound-name", false, 0, 1, slot = BASS) { pane, _ -> pane.state.textPos = 3 },
            Shot("fm-sound-mode", false, 0, -1, slot = KICK),
            Shot("fm-sound-ssg-ch3", false, 0, 6, slot = CH3_MINOR) { _, session ->
                session.editYmFm(CH3_MINOR, "t") { YmCurated.withSsg(it, 8) }
            },
            Shot("fm-sound-listening", false, 0, 5, slot = BELL, settleMs = 250L) { pane, _ -> pane.controller.press(Action.AUDITION) },
            Shot("fm-sound-empty", false, 0, 2, slot = EMPTY),
            Shot("fm-sound-locked", false, 0, 2, slot = 0x20) { pane, session ->
                session.setYmInstrument(0x20, (YmPresets.ALL[2].instrument as YmFmInstrument).copy(name = "Sixteen letters!"), "t")
                pane.state.lockedSubject = 0x20
            },
            Shot("fm-adv-curated-algorithm", true, 0, 6, everywhere = true),
            Shot("fm-adv-curated-ssg", true, 0, 20, slot = BELL) { _, session -> session.editYmFm(BELL, "t") { YmCurated.withSsg(it, 6) } },
            Shot("fm-adv-curated-additive", true, 0, 8, slot = ORGAN),
            Shot("fm-adv-slot", true, 0, 0, slot = BASS),
            Shot("fm-adv-name", true, 0, 1, slot = BASS) { pane, _ -> pane.state.textPos = 2 },
            Shot("fm-adv-listen", true, 0, 2, slot = BASS),
            Shot("fm-adv-type", true, 0, 3, slot = BASS),
            Shot("fm-adv-page", true, 1, 4, slot = BELL),
            Shot("fm-adv-mode", true, 0, -1, slot = BELL),
            Shot("fm-adv-expert-tl", true, 1, 11, everywhere = true),
            Shot("fm-adv-expert-ssg", true, 1, 19, slot = BELL, operator = 3) { pane, session ->
                session.editYmFm(BELL, "t") { YmCurated.withSsg(it, 6) }
                pane.controller.press(Action.EDIT)
            },
            Shot("fm-adv-expert-listening", true, 1, 13, slot = BELL, operator = 1, settleMs = 250L) { pane, _ -> pane.controller.press(Action.AUDITION) },
            Shot("fm-adv-ch3-semitones", true, 2, 6, slot = CH3_MINOR, operator = 2, channel = YmRules.FM3, everywhere = true),
            Shot("fm-adv-ch3-normal", true, 2, 5, slot = CH3_MINOR) { _, session ->
                session.apply("t") { s -> s.copy(sound = s.ym.copy(fm3Mode = YmFm3Mode.NORMAL)) }
            },
            Shot("fm-adv-drum-sweep", true, 3, 7, slot = KICK, everywhere = true),
            Shot("fm-adv-drum-none", true, 3, 5, slot = LEAD),
            Shot("fm-adv-empty", true, 0, 7, slot = EMPTY),
            Shot("psg-sound-contour", false, 0, 2, slot = PSG_LEAD, channel = PSG_1, everywhere = true),
            Shot("psg-sound-time-pluck", false, 0, 3, slot = PSG_LEAD + 1, channel = PSG_1) { pane, _ -> pane.controller.press(Action.EDIT) },
            Shot("psg-sound-bend", false, 0, 4, slot = PSG_LEAD + 2, channel = PSG_1),
            Shot("psg-sound-noise-grain", false, 0, 5, slot = NOISE_HAT, channel = NOISE, everywhere = true),
            Shot("psg-sound-clock-on-tone", false, 0, 6, slot = NOISE_HAT, channel = PSG_1),
            Shot("psg-sound-listen", false, 0, 7, slot = PSG_LEAD, channel = PSG_1 + 2),
            Shot("psg-sound-name", false, 0, 1, slot = PSG_LEAD, channel = PSG_1) { pane, _ -> pane.state.textPos = 4 },
            Shot("psg-sound-listening", false, 0, 2, slot = PSG_LEAD, channel = PSG_1, settleMs = 250L) { pane, _ -> pane.controller.press(Action.AUDITION) },
            Shot("psg-sound-empty", false, 0, 2, slot = EMPTY, channel = PSG_1),
            Shot("psg-adv-volume-steps", true, 0, 9, slot = PSG_LEAD, operator = 6, channel = PSG_1, everywhere = true),
            Shot("psg-adv-volume-loop", true, 0, 7, slot = PSG_LEAD, channel = PSG_1),
            Shot("psg-adv-arpeggio", true, 1, 8, slot = PSG_LEAD + 2, operator = 1, channel = PSG_1, everywhere = true),
            Shot("psg-adv-pitch-mode", true, 2, 8, slot = PSG_LEAD, channel = PSG_1) { _, session ->
                session.editYmPsg(PSG_LEAD, "t") { it.copy(pitch = org.thortracker.system.nes.NesEnvelope(listOf(0, 3, 6, 3, 0, -3, -6, -3), loop = 0), pitchRelative = true) }
            },
            Shot("psg-adv-noise-rate", true, 3, 7, slot = NOISE_HAT, channel = NOISE, everywhere = true),
            Shot("psg-adv-noise-on-tone", true, 3, 9, slot = NOISE_HAT + 2, channel = PSG_1),
            Shot("psg-adv-type", true, 0, 3, slot = PSG_LEAD, channel = PSG_1),
            Shot("psg-adv-empty", true, 0, 6, slot = EMPTY, channel = PSG_1),
            Shot("pcm-sound-key", false, 0, 2, slot = KIT, channel = PCM_1, everywhere = true) { pane, _ -> pane.state.dpcmKey = YmPcmKit.SNARE_KEY },
            Shot("pcm-sound-recording", false, 0, 3, slot = KIT, channel = PCM_1) { pane, _ -> pane.state.dpcmKey = YmPcmKit.KICK_KEY },
            Shot("pcm-sound-tune-bass", false, 0, 4, slot = BASS_KIT, channel = PCM_1 + 2) { pane, _ -> pane.state.dpcmKey = YmPcmKit.BASS_ROOT + 5 },
            Shot("pcm-sound-unmapped", false, 0, 5, slot = KIT, channel = PCM_1) { pane, _ -> pane.state.dpcmKey = 60 },
            Shot("pcm-sound-listening", false, 0, 6, slot = KIT, channel = PCM_1, settleMs = 90L) { pane, _ ->
                pane.state.dpcmKey = YmPcmKit.KICK_KEY
                pane.controller.press(Action.AUDITION)
            },
            Shot("pcm-sound-empty", false, 0, 2, slot = EMPTY, channel = PCM_1),
            Shot("pcm-adv-level", true, 0, 5, slot = KIT, channel = PCM_1, everywhere = true) { pane, _ -> pane.state.dpcmKey = YmPcmKit.SNARE_KEY; pane.state.dpcmSample = 1 },
            Shot("pcm-adv-key-bass", true, 0, 6, slot = BASS_KIT, channel = PCM_1) { pane, _ -> pane.state.dpcmKey = YmPcmKit.BASS_ROOT + 5; pane.state.dpcmSample = 3 },
            Shot("pcm-adv-pitch", true, 0, 8, slot = BASS_KIT, channel = PCM_1) { pane, _ -> pane.state.dpcmKey = YmPcmKit.BASS_ROOT + 5; pane.state.dpcmSample = 3 },
            Shot("pcm-adv-samples", true, 0, 10, slot = KIT, channel = PCM_1, everywhere = true) { pane, _ -> pane.state.dpcmKey = YmPcmKit.HAT_KEY; pane.state.dpcmSample = 2 },
            Shot("pcm-adv-name", true, 0, 11, slot = KIT, channel = PCM_1) { pane, _ -> pane.state.dpcmSample = 0; pane.state.textPos = 4 },
            Shot("pcm-adv-add", true, 0, 12, slot = KIT, channel = PCM_1),
            Shot("pcm-adv-empty-song", true, 0, 5, slot = EMPTY, channel = PCM_1, song = { YmSystem.demo() }),
            // Where the D-pad's cursor stands on the bands it can now reach: the strip, the page tabs, the grids, the steps.
            Shot("cursor-fm-sound-strip", false, 0, -3, slot = BELL, everywhere = true),
            Shot("cursor-psg-sound-strip", false, 0, -3, slot = PSG_LEAD, channel = PSG_1, everywhere = true),
            Shot("cursor-fm-adv-strip", true, 0, 0, slot = BELL, everywhere = true),
            Shot("cursor-fm-adv-page-tabs", true, 1, 4, slot = BELL, everywhere = true),
            Shot("cursor-fm-adv-grid-op3", true, 1, 11, slot = BELL, operator = 2, everywhere = true),
            Shot("cursor-psg-adv-steps", true, 0, 9, slot = PSG_LEAD, operator = 3, channel = PSG_1, everywhere = true),
            Shot("cursor-pcm-adv-key", true, 0, 6, slot = KIT, channel = PCM_1, everywhere = true) { pane, _ -> pane.state.dpcmKey = YmPcmKit.SNARE_KEY },
        )
    }
}
