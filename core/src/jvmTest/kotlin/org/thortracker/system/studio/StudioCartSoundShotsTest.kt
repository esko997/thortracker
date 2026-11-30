package org.thortracker.system.studio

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
 * Draws the Studio's instrument editor in the Cartridge look into PNG files: every kind of patch, both faces, every
 * page, at the canvas of every device. Opt-in like [org.thortracker.ui.UiShotsTest]: it runs only when the
 * environment variable `UI_SHOTS` is `1`. Files go to `build/ui-shots` or to the folder named by `UI_SHOTS_DIR`;
 * `STUDIO_CART_SHOTS` (comma-separated parts of shot names) limits which are drawn.
 */
class StudioCartSoundShotsTest {
    private class Display(val id: String, val width: Int, val height: Int, val zoom: PaneZoom = PaneZoom.NORMAL)

    /** One picture: the slot and face, what to do to the pane before drawing, and when the settled frame is drawn. */
    private class Shot(
        val id: String, val slot: Int, val advanced: Boolean = false, val key: Int = Int.MIN_VALUE, val field: Int = 2,
        val settleMs: Long = 60_000L, val everywhere: Boolean = false, val prepare: (PaneView, EditorSession) -> Unit = { _, _ -> },
    )

    @Test
    fun rendersTheStudioInstrumentEditor() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        System.setProperty("java.awt.headless", "true")
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile
        val only = System.getenv("STUDIO_CART_SHOTS")?.split(',')?.filter { it.isNotBlank() }
        for (shot in SHOTS) for (display in DISPLAYS) for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) {
            if (!shot.everywhere && display !== DISPLAYS[0] && palette.basic) continue
            if (!shot.everywhere && display !== DISPLAYS[0] && display !== DISPLAYS[3]) continue
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, palette)
            val file = surface.writePng(File(dir, "studiocart-${shot.id}-${display.id}-${palette.id}.png"))
            println("ui-shot ${file.path}")
            assertTrue("${file.name} is blank", distinctColours(surface) > 8)
        }
        // The classic look of the same states, to compare what each one shows.
        for (shot in SHOTS.filter { it.everywhere }) {
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, DISPLAYS[1], Palette.SLATE)
            println("ui-shot ${surface.writePng(File(dir, "studioclassic-${shot.id}-${DISPLAYS[1].id}.png")).path}")
        }
    }

    private fun render(shot: Shot, display: Display, palette: Palette): RasterSurface {
        val surface = RasterSurface(display.width, display.height)
        var now = 0L
        val session = EditorSession(song())
        val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = shot.slot, instField = shot.field, zoom = display.zoom, listenChannel = (shot.slot - 1).coerceIn(0, 5))
        StudioSoundView.panel(state).advanced = shot.advanced
        val pane = PaneView(session, state, 2f, surface, { now }, {})
        pane.palette = palette
        pane.controllerFocused = true
        shot.prepare(pane, session)
        if (shot.key != Int.MIN_VALUE) {
            val patch = StudioSoundView.patch(session.song, state)
            state.instField = StudioModuleControls.fields(patch, state).indexOf(shot.key) + 2
        }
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

        /** The demo song with a modular patch in slot 7, an empty sampler in slot 8 and a long name in slot 9. */
        internal fun song(): Song {
            val demo = studioModuleDemo()
            val sound = demo.studio
                .withPatch(7, studioInstrumentPresets(StudioKind.MODULAR)[0])
                .withPatch(8, SamplerPatch())
                .withPatch(9, MonoPatch(name = "My precise patch name!", waveform = 1, cutoff = 100, resonance = 0, tune = -7))
            val track = sound.tracks[1].copy(bindings = sound.tracks[1].bindings + (15 to StudioBinding(0, StudioKind.MONO, 2)) + (16 to StudioBinding(0, StudioKind.MONO, 8)))
            return demo.copy(sound = sound.copy(tracks = sound.tracks.toMutableList().also { it[1] = track }))
        }

        private val SHOTS = listOf(
            Shot("mono-sound-cutoff", 2, field = StudioSoundView.Param.CUTOFF.field, everywhere = true),
            Shot("mono-sound-wave", 2, field = StudioSoundView.Param.WAVE.field),
            Shot("mono-sound-tune", 9, field = StudioSoundView.Param.TUNE.field) { pane, _ -> pane.state.lockedSubject = 9 },
            Shot("mono-sound-name", 2, field = StudioSoundView.NAME) { pane, _ -> pane.state.textPos = 3 },
            Shot("mono-sound-mode", 2, field = StudioSoundView.MODE),
            Shot("mono-sound-held", 2, field = StudioSoundView.Param.GLIDE.field) { pane, _ -> pane.controller.press(Action.EDIT) },
            Shot("mono-advanced-resonance", 2, advanced = true, field = StudioSoundView.Param.RESONANCE.field, everywhere = true),
            Shot("sampler-play-root", 1, key = 0, everywhere = true),
            Shot("sampler-play-region", 1, key = StudioModuleControls.TRIM_OUT),
            Shot("sampler-chop-marker", 1, key = StudioModuleControls.MARK_IN, everywhere = true) { pane, _ -> pane.state.samplerPage = 1; pane.state.samplerSlice = 2; pane.state.samplerZoom = 2 },
            Shot("sampler-shape-loop", 1, key = 3, everywhere = true) { pane, _ -> pane.state.samplerPage = 2 },
            Shot("sampler-page", 1, key = StudioModuleControls.PAGE) { pane, _ -> pane.state.samplerPage = 1 },
            Shot("sampler-empty", 8, key = StudioModuleControls.SAMPLE),
            Shot("sampler-advanced-fine", 1, advanced = true, key = 1, everywhere = true),
            Shot("sampler-advanced-loop-end", 1, advanced = true, key = StudioModuleControls.LOOP_OUT),
            Shot("fm-sound-ratio", 3, key = 1, everywhere = true),
            Shot("fm-sound-presets", 3, key = StudioModuleControls.LIBRARY),
            Shot("fm-advanced-decay", 3, advanced = true, key = 5, everywhere = true),
            Shot("drums-sound-model", 4, key = 0, everywhere = true),
            Shot("drums-sound-listening", 4, key = 4) { pane, _ -> pane.controller.press(Action.AUDITION) },
            Shot("wavetable-play-morph", 5, key = 0, everywhere = true),
            Shot("wavetable-draw-height", 5, key = StudioModuleControls.HEIGHT, everywhere = true) { pane, _ -> pane.state.wavetablePage = 1; pane.state.waveSource = 1; pane.state.wavePoint = 20 },
            Shot("wavetable-advanced-scan", 5, advanced = true, key = 1),
            Shot("pluck-sound-strike", 6, key = 1, everywhere = true),
            Shot("pluck-advanced-ring", 6, advanced = true, key = 3),
            Shot("modular-performance-macro", 7, field = 2, everywhere = true),
            Shot("modular-performance-presets", 7, key = ModularControls.LIBRARY),
            Shot("modular-build-source", 7, advanced = true, key = ModularControls.SOURCE, everywhere = true) { pane, _ -> pane.state.modularSource = 1; pane.state.modularDestination = 6 },
            Shot("modular-build-control", 7, advanced = true, key = ModularControls.PARAMETER, everywhere = true) { pane, _ -> pane.state.modularSource = 6; pane.state.modularDestination = 7 },
            Shot("modular-build-cables", 7, advanced = true, key = ModularControls.CABLES) { pane, _ -> pane.state.modularSource = 4; pane.state.modularDestination = 5; pane.state.modularParameter = 2 },
            // The D-pad follows the screen: the strip as a field (its caps Left and Right), and L1/R1 on its caps elsewhere.
            Shot("cursor-mono-strip", 2, field = StudioSoundView.STRIP, everywhere = true),
            Shot("cursor-mono-advanced-strip", 2, advanced = true, field = StudioSoundView.STRIP, everywhere = true),
            Shot("cursor-sampler-strip", 1, field = StudioSoundView.STRIP, everywhere = true),
            Shot("cursor-fm-presets", 3, key = StudioModuleControls.LIBRARY, everywhere = true),
            Shot("cursor-modular-build-strip", 7, advanced = true, field = StudioSoundView.STRIP, everywhere = true) { pane, _ -> pane.state.modularSource = 1; pane.state.modularDestination = 6 },
        )
    }
}
