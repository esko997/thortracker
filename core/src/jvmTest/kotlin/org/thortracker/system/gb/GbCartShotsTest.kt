package org.thortracker.system.gb

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.RasterSurface
import java.io.File

/**
 * Draws the Game Boy instrument view in the Cartridge look into PNG files: each bank, both faces, several focused
 * controls, at the canvas of every device. Opt-in like [org.thortracker.ui.UiShotsTest]: it runs only when the
 * environment variable `UI_SHOTS` is `1`. Files go to `build/ui-shots` or to the folder named by `UI_SHOTS_DIR`;
 * `GB_CART_SHOTS` (comma-separated parts of shot names) limits which are drawn.
 */
class GbCartShotsTest {
    private class Display(val id: String, val width: Int, val height: Int, val zoom: PaneZoom = PaneZoom.NORMAL)

    /** One picture: the pane state, what to do to the pane before drawing, and when the settled frame is drawn. */
    private class Shot(
        val id: String, val bank: Int, val advanced: Boolean, val field: Int, val slot: Int = 1,
        val settleMs: Long = 60_000L, val everywhere: Boolean = false, val prepare: (PaneView, EditorSession) -> Unit = { _, _ -> },
    )

    @Test
    fun rendersTheGameBoySoundScreens() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        System.setProperty("java.awt.headless", "true")
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile
        val only = System.getenv("GB_CART_SHOTS")?.split(',')?.filter { it.isNotBlank() }
        for (shot in SHOTS) for (display in DISPLAYS) for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) {
            if (!shot.everywhere && display !== DISPLAYS[0] && palette.basic) continue
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, palette)
            val file = surface.writePng(File(dir, "gbcart-${shot.id}-${display.id}-${palette.id}.png"))
            println("ui-shot ${file.path}")
            assertTrue("${file.name} is blank", distinctColours(surface) > 8)
        }
        // The classic look of the same states, to compare what each one shows.
        for (shot in SHOTS.filter { it.everywhere }) for (display in if (shot.id.startsWith("cursor-")) DISPLAYS else listOf(DISPLAYS[0])) {
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, Palette.SLATE)
            println("ui-shot ${surface.writePng(File(dir, "gbclassic-${shot.id}-${display.id}.png")).path}")
        }
    }

    private fun render(shot: Shot, display: Display, palette: Palette): RasterSurface {
        val surface = RasterSurface(display.width, display.height)
        var now = 0L
        val session = EditorSession(GbSystem.demo())
        val state = ViewState(kind = ViewKind.INSTRUMENT, bank = shot.bank, instrument = shot.slot, instField = shot.field, zoom = display.zoom)
        state.gbPanel.advanced = shot.advanced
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

        private fun custom(session: EditorSession) {
            session.setInstrument(GbBank.PULSE, 4, GbInstrument(name = "My precise patch name!!!", kind = GbBank.PULSE, duty = 3, volume = 9,
                envelopeDirection = 0, envelopePace = 3, lengthEnabled = true, length = 20, sweepTime = 4, sweepShift = 3, sweepDirection = 1))
        }

        val SHOTS = listOf(
            Shot("pulse-sound-character", 0, false, 2, everywhere = true),
            Shot("pulse-sound-length", 0, false, 4, slot = 3),
            Shot("pulse-sound-name", 0, false, 1, slot = 2) { pane, _ -> pane.state.textPos = 3 },
            Shot("pulse-sound-mode", 0, false, -1, slot = 4),
            Shot("pulse-sound-listening", 0, false, 3, slot = 3, settleMs = 250L) { pane, _ -> pane.controller.press(Action.AUDITION) },
            Shot("pulse-sound-custom-locked", 0, false, 5, slot = 4) { pane, session -> custom(session); pane.state.lockedSubject = 4 },
            Shot("wave-sound-wave", 1, false, 2, everywhere = true),
            Shot("wave-sound-level", 1, false, 3, slot = 2),
            Shot("noise-sound-grain", 2, false, 2, everywhere = true),
            Shot("noise-sound-metal", 2, false, 3, slot = 2) { _, session -> session.editInstrument(GbBank.NOISE, 2, "t") { it.copy(noiseWidth = 1) } },
            Shot("pulse-advanced-duty", 0, true, 2, everywhere = true),
            Shot("pulse-advanced-sweep", 0, true, 9, slot = 4, everywhere = true) { _, session -> custom(session) },
            Shot("pulse-advanced-slot", 0, true, 0, slot = 2),
            Shot("pulse-advanced-name", 0, true, 1, slot = 2) { pane, _ -> pane.state.textPos = 2 },
            Shot("pulse-advanced-silent", 0, true, 3, slot = 5) { _, session -> session.editInstrument(GbBank.PULSE, 5, "t") { it.copy(volume = 0, envelopeDirection = 0) } },
            Shot("wave-advanced-wave", 1, true, 2, everywhere = true),
            Shot("wave-advanced-length", 1, true, 5, slot = 2) { _, session -> session.editInstrument(GbBank.WAVE, 2, "t") { it.copy(lengthEnabled = true, length = 128, waveVolume = 2) } },
            Shot("noise-advanced-noise", 2, true, 2, everywhere = true),
            Shot("noise-advanced-pace", 2, true, 5, slot = 3),
            // Where the D-pad's cursor stands on the bands it can now reach: the strip and the bank tabs.
            Shot("cursor-pulse-sound-strip", 0, false, GbSoundView.STRIP_FIELD, slot = 3, everywhere = true),
            Shot("cursor-wave-sound-bank", 1, false, GbSoundView.BANK_FIELD, slot = 2, everywhere = true),
            Shot("cursor-noise-advanced-bank", 2, true, GbSoundView.BANK_FIELD, slot = 2, everywhere = true),
            Shot("cursor-pulse-sound-bank-held", 0, false, GbSoundView.BANK_FIELD, slot = 2) { pane, _ -> pane.controller.press(Action.EDIT) },
        )
    }
}
