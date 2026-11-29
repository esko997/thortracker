package org.thortracker.system.tia

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.system.tia.TiaInstrumentView.Page
import org.thortracker.system.tia.TiaInstrumentView.Row
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.RasterSurface
import java.io.File

/**
 * Draws the Atari 2600 instrument editor in the Cartridge look into PNG files: both faces, every Advanced page and
 * the states that change what is shown, at the canvas of every device. Opt-in like [org.thortracker.ui.UiShotsTest]:
 * it runs only when the environment variable `UI_SHOTS` is `1`. Files go to `build/ui-shots` or to the folder named
 * by `UI_SHOTS_DIR`; `TIA_CART_SHOTS` (comma-separated parts of shot names) limits which are drawn.
 */
class TiaCartShotsTest {
    private class Display(val id: String, val width: Int, val height: Int, val zoom: PaneZoom = PaneZoom.NORMAL)

    /**
     * One picture: the slot, the face, where the cursor is ([row] on Advanced, [field] on Sound) and what to do to
     * the pane before drawing. [everywhere] shots are drawn in Basic on every display too, and in the classic look.
     */
    private class Shot(
        val id: String, val advanced: Boolean, val slot: Int = 1, val field: Int = 2, val page: Page = Page.VOLUME, val row: Row? = null,
        val step: Int = 0, val region: TiaRegion = TiaRegion.NTSC, val settleMs: Long = 60_000L, val everywhere: Boolean = false,
        val prepare: (PaneView, EditorSession) -> Unit = { _, _ -> },
    )

    @Test
    fun rendersTheAtariSoundScreens() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        System.setProperty("java.awt.headless", "true")
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile
        val only = System.getenv("TIA_CART_SHOTS")?.split(',')?.filter { it.isNotBlank() }
        for (shot in SHOTS) for (display in DISPLAYS) for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) {
            if (!shot.everywhere && display !== DISPLAYS[0] && palette.basic) continue
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, palette)
            val file = surface.writePng(File(dir, "tiacart-${shot.id}-${display.id}-${palette.id}.png"))
            println("ui-shot ${file.path}")
            assertTrue("${file.name} is blank", distinctColours(surface) > 8)
        }
        // The classic look of the same states, to compare what each one shows.
        for (shot in SHOTS) for (display in if (shot.id.startsWith("cursor-")) DISPLAYS else listOf(DISPLAYS[0])) {
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, Palette.SLATE)
            println("ui-shot ${surface.writePng(File(dir, "tiaclassic-${shot.id}-${display.id}.png")).path}")
        }
    }

    private fun render(shot: Shot, display: Display, palette: Palette): RasterSurface {
        val surface = RasterSurface(display.width, display.height)
        var now = 0L
        val session = EditorSession(shot.region.system.demo())
        val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = shot.slot, zoom = display.zoom)
        TiaSoundFace.panel(state).advanced = shot.advanced
        state.envelope = shot.page.ordinal
        state.envStep = shot.step
        state.instField = if (shot.advanced) (if (shot.row == null) shot.field else TiaInstrumentView.rows(state).indexOf(shot.row)) else shot.field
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
        )

        private fun env(vararg values: Int, loop: Int = -1, release: Int = -1) = TiaEnvelope(values.toList(), loop, release)

        /** A sound that uses everything: a looping volume with a release, an arpeggio, a relative pitch bend. */
        private fun custom(session: EditorSession, slot: Int = 9) {
            session.setTiaInstrument(slot, TiaInstrument(
                name = "Long name here!!", waveform = 7, relativePitch = true,
                volume = env(15, 13, 11, 9, 8, 9, 10, 9, 8, 6, 4, 2, 0, loop = 4, release = 9),
                arpeggio = env(0, 0, 4, 4, 7, 7, 12, 12, -5, -5, loop = 2),
                pitch = env(0, 6, 12, 24, 40, 24, 12, 0, -12, -40, -90, -128, loop = 1),
            ), "Fixture")
        }

        val SHOTS = listOf(
            Shot("sound-character", false, field = 2, everywhere = true),
            Shot("sound-tracking-raw", false, slot = 5, field = 3),
            Shot("sound-contour", false, slot = 3, field = 4),
            Shot("sound-motion", false, slot = 2, field = 5),
            Shot("sound-name", false, slot = 2, field = 1) { pane, _ -> pane.state.textPos = 3 },
            Shot("sound-mode", false, slot = 3, field = -1),
            Shot("sound-listening", false, slot = 1, field = 2, settleMs = 250L) { pane, _ -> pane.controller.press(Action.AUDITION) },
            Shot("sound-sequence-locked", false, slot = 4, field = 2) { pane, _ -> pane.state.lockedSubject = 4 },
            Shot("sound-empty", false, slot = 40, field = 3),
            Shot("sound-dc", false, slot = 22, field = 2),
            Shot("sound-pal-last-slot", false, slot = 64, field = 4, region = TiaRegion.PAL) { _, s -> custom(s, 64) },
            Shot("adv-slot", true, slot = 2, field = 0),
            Shot("adv-name", true, slot = 9, row = Row.NAME) { pane, s -> custom(s); pane.state.textPos = 15 },
            Shot("adv-listen", true, slot = 3, row = Row.LISTEN) { pane, _ -> pane.state.listenChannel = 1 },
            Shot("adv-waveform", true, slot = 1, row = Row.WAVEFORM, everywhere = true),
            Shot("adv-mode-raw", true, slot = 5, row = Row.MODE),
            Shot("adv-preset", true, slot = 8, row = Row.PRESET),
            Shot("adv-page", true, slot = 4, row = Row.PAGE, page = Page.WAVEFORMS),
            Shot("adv-volume-length", true, slot = 9, row = Row.LENGTH, step = 2) { _, s -> custom(s) },
            Shot("adv-volume-loop", true, slot = 9, row = Row.LOOP, step = 5) { _, s -> custom(s) },
            Shot("adv-volume-release", true, slot = 9, row = Row.RELEASE, step = 9) { _, s -> custom(s) },
            Shot("adv-volume-steps", true, slot = 9, row = Row.STEPS, step = 6, everywhere = true) { _, s -> custom(s) },
            Shot("adv-volume-steps-held", true, slot = 9, row = Row.STEPS, step = 3) { pane, s -> custom(s); pane.controller.press(Action.EDIT) },
            Shot("adv-volume-append", true, slot = 1, row = Row.STEPS, step = 99),
            Shot("adv-volume-listening", true, slot = 9, row = Row.LENGTH, settleMs = 150L) { pane, s -> custom(s); pane.controller.press(Action.AUDITION) },
            Shot("adv-arpeggio-steps", true, slot = 9, row = Row.STEPS, page = Page.ARPEGGIO, step = 8) { _, s -> custom(s) },
            Shot("adv-arpeggio-empty", true, slot = 1, row = Row.STEPS, page = Page.ARPEGGIO),
            Shot("adv-pitch-relative", true, slot = 9, row = Row.RELATIVE, page = Page.PITCH, step = 4) { _, s -> custom(s) },
            Shot("adv-pitch-raw-muted", true, slot = 9, row = Row.STEPS, page = Page.PITCH, step = 10) { _, s -> custom(s); s.toggleTiaRaw(9) },
            Shot("adv-waveseq-steps", true, slot = 4, row = Row.STEPS, page = Page.WAVEFORMS, step = 1),
            Shot("adv-long-envelope", true, slot = 9, row = Row.STEPS, step = 70) { _, s ->
                s.setTiaInstrument(9, TiaInstrument(name = "Long", volume = TiaEnvelope(List(96) { 15 - (it * 5) % 16 }, loop = 60, release = 90)), "Fixture")
            },
            Shot("adv-guide", true, slot = 1, row = Row.LADDER, page = Page.GUIDE, step = 19, everywhere = true),
            Shot("adv-guide-bass", true, slot = 3, row = Row.LADDER, page = Page.GUIDE, step = 4),
            Shot("adv-guide-page-row", true, slot = 2, row = Row.PAGE, page = Page.GUIDE, step = 0),
            Shot("adv-guide-raw", true, slot = 5, row = Row.LADDER, page = Page.GUIDE, step = 6),
            Shot("adv-guide-dc", true, slot = 22, row = Row.LADDER, page = Page.GUIDE),
            Shot("adv-guide-pal", true, slot = 1, row = Row.LADDER, page = Page.GUIDE, step = 9, region = TiaRegion.PAL),
            Shot("adv-empty", true, slot = 40, row = Row.WAVEFORM),
            Shot("adv-mode-row", true, slot = 2, field = -1),
            // Where the D-pad's cursor stands on the elements it can now reach: the strip.
            Shot("cursor-sound-strip", false, slot = 3, field = TiaSoundFace.STRIP, everywhere = true),
            Shot("cursor-sound-strip-held", false, slot = 3, field = TiaSoundFace.STRIP) { pane, _ -> pane.controller.press(Action.EDIT) },
            Shot("cursor-adv-strip", true, slot = 2, page = Page.GUIDE, field = 0, everywhere = true),
        )
    }
}
