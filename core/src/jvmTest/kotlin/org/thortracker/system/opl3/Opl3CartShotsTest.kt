package org.thortracker.system.opl3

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
 * Draws the OPL3 instrument view in the Cartridge look into PNG files: both faces, every Advanced page, several
 * focused controls and every special state (an additive sound, a 4-op one heard on FM 1, an empty slot, a sound
 * playing, a drum, the chord table), at the canvas of every device. Opt-in like [org.thortracker.ui.UiShotsTest]:
 * it runs only when the environment variable `UI_SHOTS` is `1`. Files go to `build/ui-shots` or to the folder named by
 * `UI_SHOTS_DIR`; `OPL3_CART_SHOTS` (comma-separated parts of shot names) limits which are drawn.
 */
class Opl3CartShotsTest {
    private class Display(val id: String, val width: Int, val height: Int, val zoom: PaneZoom = PaneZoom.NORMAL)

    /** One picture: the pane state, what to do to the pane before drawing, and when the settled frame is drawn. */
    private class Shot(
        val id: String, val advanced: Boolean, val page: Int, val field: Int, val slot: Int = 1, val step: Int = 0, val column: Int = 0,
        val settleMs: Long = 60_000L, val everywhere: Boolean = false, val prepare: (PaneView, EditorSession) -> Unit = { _, _ -> },
    )

    @Test
    fun rendersTheOpl3SoundScreens() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        System.setProperty("java.awt.headless", "true")
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile
        val only = System.getenv("OPL3_CART_SHOTS")?.split(',')?.filter { it.isNotBlank() }
        for (shot in SHOTS) for (display in DISPLAYS) for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) {
            if (!shot.everywhere && display !== DISPLAYS[0] && palette.basic) continue
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, palette)
            val file = surface.writePng(File(dir, "opl3cart-${shot.id}-${display.id}-${palette.id}.png"))
            println("ui-shot ${file.path}")
            assertTrue("${file.name} is blank", distinctColours(surface) > 8)
        }
        // The classic look of the same states, to compare what each one shows.
        for (shot in SHOTS.filter { it.everywhere }) for (display in if (shot.id.startsWith("cursor-")) DISPLAYS else listOf(DISPLAYS[0], DISPLAYS[3])) {
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, Palette.SLATE)
            println("ui-shot ${surface.writePng(File(dir, "opl3classic-${shot.id}-${display.id}.png")).path}")
        }
    }

    private fun render(shot: Shot, display: Display, palette: Palette): RasterSurface {
        val surface = RasterSurface(display.width, display.height)
        var now = 0L
        val session = EditorSession(Opl3System.demo())
        val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = shot.slot, instField = shot.field, zoom = display.zoom)
        state.soundPanel("opl3").advanced = shot.advanced
        state.envelope = shot.page
        state.envStep = shot.step
        state.programField = shot.column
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

        const val LEAD = 1
        const val ORGAN_2 = 9
        const val EPIANO = 10
        const val BELL = 11
        const val ORGAN = 12
        const val KICK = 13
        const val EMPTY = 64

        val SHOTS = listOf(
            Shot("sound-voicing", false, 0, 2, everywhere = true),
            Shot("sound-drawbar", false, 0, 3, slot = ORGAN),
            Shot("sound-reed", false, 0, 4, slot = BELL, everywhere = true),
            Shot("sound-contour", false, 0, 5, slot = EPIANO),
            Shot("sound-release", false, 0, 6, slot = 4),
            Shot("sound-drop", false, 0, 7, slot = KICK, everywhere = true),
            Shot("sound-additive", false, 0, 3, slot = ORGAN_2),
            Shot("sound-name", false, 0, 1, slot = 2) { pane, _ -> pane.state.textPos = 3 },
            Shot("sound-mode", false, 0, -1, slot = 4),
            Shot("sound-chain-held", false, 0, 2, slot = 2) { pane, session ->
                session.editOpl3Instrument(2, "t") { Opl3Curated.withAlgorithm(it, 2) }
                pane.controller.press(Action.EDIT)
            },
            Shot("sound-listening", false, 0, 5, slot = BELL, settleMs = 250L) { pane, _ -> pane.controller.press(Action.AUDITION) },
            Shot("sound-empty", false, 0, 2, slot = EMPTY),
            Shot("sound-locked-slot-20", false, 0, 2, slot = 0x20) { pane, session ->
                session.setOpl3Instrument(0x20, Opl3Presets.ALL[11].instrument.copy(name = "Sixteen letters!"), "t")
                pane.state.lockedSubject = 0x20
            },
            Shot("adv-sound-algorithm", true, 0, 5, everywhere = true),
            Shot("adv-sound-sustain", true, 0, 13, slot = BELL),
            Shot("adv-sound-additive", true, 0, 8, slot = ORGAN_2),
            Shot("adv-slot", true, 0, 0, slot = 2),
            Shot("adv-name", true, 0, 1, slot = 2) { pane, _ -> pane.state.textPos = 2 },
            Shot("adv-listen-four", true, 0, 2, slot = EPIANO) { pane, _ -> pane.state.listenChannel = 7 },
            Shot("adv-page", true, 1, 3, slot = 4),
            Shot("adv-mode", true, 0, -1, slot = 4),
            Shot("adv-expert-tl", true, 1, 8, slot = EPIANO, step = 1, everywhere = true),
            Shot("adv-expert-wave", true, 1, 13, slot = BELL, step = 3, everywhere = true),
            Shot("adv-expert-two", true, 1, 4, slot = LEAD),
            Shot("adv-expert-held", true, 1, 9, slot = 3, step = 1) { pane, _ -> pane.controller.press(Action.EDIT) },
            Shot("adv-expert-listening", true, 1, 10, slot = BELL, step = 1, settleMs = 250L) { pane, _ -> pane.controller.press(Action.AUDITION) },
            Shot("adv-drum-sweep", true, 2, 5, slot = KICK, everywhere = true),
            Shot("adv-drum-none", true, 2, 4, slot = LEAD),
            Shot("adv-chords", true, 3, 2, step = 2, column = 1, everywhere = true),
            Shot("adv-chords-add", true, 3, 2, step = 16),
            Shot("adv-chords-page", true, 3, 1, step = 12),
            Shot("adv-empty", true, 0, 6, slot = EMPTY),
            // Where the D-pad's cursor stands on the bands it can now reach: the strip, the page tabs, the grid, the table.
            Shot("cursor-sound-strip", false, 0, -3, slot = EPIANO, everywhere = true),
            Shot("cursor-sound-reed", false, 0, 4, slot = EPIANO, everywhere = true),
            Shot("cursor-adv-strip", true, 0, 0, slot = EPIANO, everywhere = true),
            Shot("cursor-adv-page-tabs", true, 1, 3, slot = EPIANO, everywhere = true),
            Shot("cursor-adv-grid-op3", true, 1, 8, slot = EPIANO, step = 2, everywhere = true),
            Shot("cursor-adv-chords", true, 3, 2, step = 4, column = 2, everywhere = true),
        )
    }
}
