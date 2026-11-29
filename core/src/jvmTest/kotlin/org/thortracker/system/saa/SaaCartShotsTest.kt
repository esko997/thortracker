package org.thortracker.system.saa

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.system.nes.NesEnvelope
import org.thortracker.system.saa.SaaInstrumentView.Row
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.RasterSurface
import java.io.File

/**
 * Draws the SAA1099 instrument editor in the Cartridge look into PNG files: both faces on both machines, every
 * Advanced page and the states that change what is shown, at the canvas of every device. Opt-in like
 * [org.thortracker.ui.UiShotsTest]: it runs only when the environment variable `UI_SHOTS` is `1`. Files go to
 * `build/ui-shots` or to the folder named by `UI_SHOTS_DIR`; `SAA_CART_SHOTS` (comma-separated parts of shot
 * names) limits which are drawn.
 */
class SaaCartShotsTest {
    private class Display(val id: String, val width: Int, val height: Int, val zoom: PaneZoom = PaneZoom.NORMAL)

    /**
     * One picture: the machine, the slot, the face, where the cursor is ([row] on Advanced, [field] on Sound), the
     * lane Listen plays on and what to do to the pane before drawing. [everywhere] shots are drawn in Basic on
     * every display too, and in the classic look.
     */
    private class Shot(
        val id: String, val advanced: Boolean, val slot: Int = 1, val field: Int = 2, val page: SaaEnvelopeKind = SaaEnvelopeKind.VOLUME,
        val row: Row? = null, val step: Int = 0, val lane: Int = 0, val variant: SaaVariant = SaaVariant.SAM, val settleMs: Long = 60_000L,
        val everywhere: Boolean = false, val prepare: (PaneView, EditorSession) -> Unit = { _, _ -> },
    )

    @Test
    fun rendersTheSaaSoundScreens() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        System.setProperty("java.awt.headless", "true")
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile
        val only = System.getenv("SAA_CART_SHOTS")?.split(',')?.filter { it.isNotBlank() }
        val ids = HashSet<String>()
        for (shot in SHOTS) assertTrue("shot ${shot.id} is named once", ids.add(shot.id))
        for (shot in SHOTS) for (display in DISPLAYS) for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) {
            if (!shot.everywhere && display !== DISPLAYS[0] && palette.basic) continue
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, palette)
            val file = surface.writePng(File(dir, "saacart-${shot.id}-${display.id}-${palette.id}.png"))
            println("ui-shot ${file.path}")
            assertTrue("${file.name} is blank", distinctColours(surface) > 8)
        }
        // The classic look of the same states, to compare what each one shows.
        for (shot in SHOTS) for (display in if (shot.id.startsWith("cursor-")) DISPLAYS else listOf(DISPLAYS[0])) {
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, Palette.SLATE)
            println("ui-shot ${surface.writePng(File(dir, "saaclassic-${shot.id}-${display.id}.png")).path}")
        }
    }

    private fun render(shot: Shot, display: Display, palette: Palette): RasterSurface {
        val surface = RasterSurface(display.width, display.height)
        var now = 0L
        val session = EditorSession(shot.variant.system.demo())
        val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = shot.slot, zoom = display.zoom, listenChannel = shot.lane)
        state.soundPanel("saa").advanced = shot.advanced
        state.envelope = shot.page.ordinal
        state.envStep = shot.step
        val pane = PaneView(session, state, 2f, surface, { now }, {})
        pane.palette = palette
        pane.controllerFocused = true
        shot.prepare(pane, session)
        state.instField = if (shot.advanced) (if (shot.row == null) shot.field else SaaInstrumentView.rows(session.song, state).indexOf(shot.row)) else shot.field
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

        private fun env(vararg values: Int, loop: Int = -1, release: Int = -1) = NesEnvelope(values.toList(), loop, release)

        /** A sound that uses everything: every envelope, a mixer that changes, an inverted three-bit hardware envelope. */
        private fun custom(session: EditorSession, slot: Int = 20, envelope: SaaHardwareEnvelope? = SaaHardwareEnvelope(
            shape = SaaHardwareEnvelope.REPETITIVE_ATTACK, threeBit = true, invertRight = true, external = true, rate = 9, retrigger = false,
        )) {
            session.setSaaInstrument(slot, SaaInstrument(
                name = "A long name of 24 letters", pitchRelative = true, noise = 2, panLeft = 9, panRight = 13,
                volume = env(15, 13, 11, 9, 8, 9, 10, 9, 8, 6, 4, 2, 0, loop = 4, release = 9),
                arpeggio = env(0, 0, 4, 4, 7, 7, 12, 12, -5, -5, loop = 2),
                pitch = env(0, 6, 12, 24, 40, 24, 12, 0, -12, -40, -64, loop = 1),
                mixer = env(3, 3, 2, 1, 1, 0, loop = 3), envelope = envelope,
            ), "Fixture")
        }

        private val CMS = SaaVariant.CMS

        /** Every state on the SAM Coupé, then the same state on the Creative Music System ("cms-"), then states only the CMS's second chip has. */
        val SHOTS: List<Shot> by lazy {
            SAM_SHOTS + SAM_SHOTS.map { s ->
                Shot("cms-${s.id}", s.advanced, s.slot, s.field, s.page, s.row, s.step, s.lane, CMS, s.settleMs, s.everywhere, s.prepare)
            } + CMS_SHOTS
        }

        private val SAM_SHOTS = listOf(
            Shot("sound-source", false, field = 2, everywhere = true),
            Shot("sound-contour", false, slot = 3, field = 3),
            Shot("sound-position-pad", false, slot = 4, field = 4, lane = 1),
            Shot("sound-grain-off", false, slot = 2, field = 5),
            Shot("sound-grain-snare", false, slot = 7, field = 5, lane = 3),
            Shot("sound-grain-follows", false, slot = 9, field = 5, lane = 2),
            Shot("sound-motion-no-lane", false, slot = 12, field = 6, lane = 0),
            Shot("sound-motion-mirror", false, slot = 12, field = 6, lane = 2, everywhere = true),
            Shot("sound-motion-buzz", false, slot = 10, field = 6, lane = 5),
            Shot("sound-motion-swell", false, slot = 11, field = 6, lane = 2),
            Shot("sound-lane", false, slot = 10, field = 7, lane = 2),
            Shot("sound-lane-held", false, slot = 12, field = 7, lane = 5) { pane, _ -> pane.controller.press(Action.EDIT) },
            Shot("sound-name", false, slot = 2, field = 1) { pane, _ -> pane.state.textPos = 3 },
            Shot("sound-mode", false, slot = 3, field = -1),
            Shot("sound-listening", false, slot = 12, field = 2, lane = 2, settleMs = 250L) { pane, _ -> pane.controller.press(Action.AUDITION) },
            Shot("sound-custom-locked", false, slot = 20, field = 2, lane = 5) { pane, s -> custom(s); pane.state.lockedSubject = 20 },
            Shot("sound-single-shape", false, slot = 20, field = 6, lane = 2) { _, s -> custom(s, envelope = SaaHardwareEnvelope(shape = SaaHardwareEnvelope.SINGLE_TRIANGLE, invertRight = true)) },
            Shot("sound-hard-left", false, slot = 20, field = 4, lane = 2) { _, s -> custom(s); s.editSaaInstrument(20, "t") { it.copy(panLeft = 15, panRight = 0) } },
            Shot("sound-empty", false, slot = 40, field = 3),
            Shot("sound-last-slot", false, slot = 64, field = 4) { _, s -> custom(s, 64) },
            Shot("adv-slot", true, slot = 2, field = 0),
            Shot("adv-name", true, slot = 20, row = Row.NAME) { pane, s -> custom(s); pane.state.textPos = 23 },
            Shot("adv-preset", true, slot = 8, row = Row.PRESET),
            Shot("adv-listen", true, slot = 3, row = Row.LISTEN, lane = 1),
            Shot("adv-listen-no-envelope", true, slot = 10, row = Row.LISTEN, lane = 0),
            Shot("adv-listen-internal", true, slot = 10, row = Row.LISTEN, lane = 2),
            Shot("adv-pan-left", true, slot = 4, row = Row.PAN_LEFT, everywhere = true),
            Shot("adv-pan-silent", true, slot = 20, row = Row.PAN_RIGHT) { _, s -> custom(s); s.editSaaInstrument(20, "t") { it.copy(panRight = 0) } },
            Shot("adv-noise-unused", true, slot = 1, row = Row.NOISE),
            Shot("adv-noise-follows", true, slot = 9, row = Row.NOISE, lane = 4),
            Shot("adv-hardware-off", true, slot = 1, row = Row.HARDWARE, lane = 2),
            Shot("adv-hardware-not-here", true, slot = 10, row = Row.HARDWARE, lane = 3),
            Shot("adv-shape", true, slot = 12, row = Row.SHAPE, lane = 2, everywhere = true),
            Shot("adv-resolution", true, slot = 20, row = Row.RESOLUTION, lane = 5) { _, s -> custom(s) },
            Shot("adv-invert", true, slot = 12, row = Row.INVERT, lane = 2),
            Shot("adv-clock-internal", true, slot = 10, row = Row.CLOCK, lane = 2),
            Shot("adv-rate", true, slot = 11, row = Row.RATE, lane = 2),
            Shot("adv-rate-unused", true, slot = 10, row = Row.RATE, lane = 2),
            Shot("adv-retrigger", true, slot = 20, row = Row.RETRIGGER, lane = 2) { _, s -> custom(s) },
            Shot("adv-page", true, slot = 6, row = Row.PAGE, page = SaaEnvelopeKind.MIXER),
            Shot("adv-volume-length", true, slot = 20, row = Row.LENGTH, step = 2) { _, s -> custom(s, envelope = null) },
            Shot("adv-volume-loop", true, slot = 20, row = Row.LOOP, step = 5) { _, s -> custom(s, envelope = null) },
            Shot("adv-volume-release", true, slot = 20, row = Row.RELEASE, step = 9) { _, s -> custom(s, envelope = null) },
            Shot("adv-volume-steps", true, slot = 20, row = Row.STEPS, step = 6, everywhere = true) { _, s -> custom(s, envelope = null) },
            Shot("adv-volume-steps-env", true, slot = 20, row = Row.STEPS, step = 6, lane = 2) { _, s -> custom(s) },
            Shot("adv-volume-steps-held", true, slot = 20, row = Row.STEPS, step = 3) { pane, s -> custom(s, envelope = null); pane.controller.press(Action.EDIT) },
            Shot("adv-volume-append", true, slot = 2, row = Row.STEPS, step = 99),
            Shot("adv-volume-listening", true, slot = 20, row = Row.LENGTH, settleMs = 150L) { pane, s -> custom(s, envelope = null); pane.controller.press(Action.AUDITION) },
            Shot("adv-arpeggio-steps", true, slot = 20, row = Row.STEPS, page = SaaEnvelopeKind.ARPEGGIO, step = 8) { _, s -> custom(s, envelope = null) },
            Shot("adv-arpeggio-empty", true, slot = 1, row = Row.STEPS, page = SaaEnvelopeKind.ARPEGGIO),
            Shot("adv-pitch-mode", true, slot = 20, row = Row.MODE, page = SaaEnvelopeKind.PITCH, step = 4) { _, s -> custom(s, envelope = null) },
            Shot("adv-mixer-steps", true, slot = 20, row = Row.STEPS, page = SaaEnvelopeKind.MIXER, step = 2) { _, s -> custom(s, envelope = null) },
            Shot("adv-long-envelope", true, slot = 20, row = Row.STEPS, step = 70) { _, s ->
                s.setSaaInstrument(20, SaaInstrument(name = "Long", volume = NesEnvelope(List(96) { 15 - (it * 5) % 16 }, loop = 60, release = 90)), "Fixture")
            },
            Shot("adv-empty", true, slot = 40, row = Row.PAN_LEFT),
            Shot("adv-empty-steps", true, slot = 40, row = Row.STEPS),
            Shot("adv-mode-row", true, slot = 2, field = -1),
            Shot("adv-mixer-drum", true, slot = 7, row = Row.STEPS, page = SaaEnvelopeKind.MIXER, step = 1),
            Shot("adv-empty-hardware", true, slot = 40, row = Row.HARDWARE),
        )

        /** Lanes of the Creative Music System's second chip (B1-B6), which the SAM Coupé does not have. */
        private val CMS_SHOTS = listOf(
            Shot("cms-chip2-sound-mirror", false, slot = 12, field = 6, lane = 8, variant = CMS),
            Shot("cms-chip2-sound-lane", false, slot = 10, field = 7, lane = 11, variant = CMS),
            Shot("cms-chip2-sound-no-lane", false, slot = 10, field = 6, lane = 6, variant = CMS),
            Shot("cms-chip2-sound-follows", false, slot = 9, field = 5, lane = 7, variant = CMS),
            Shot("cms-chip2-adv-listen", true, slot = 12, row = Row.LISTEN, lane = 8, variant = CMS, everywhere = true),
            Shot("cms-chip2-adv-shape", true, slot = 12, row = Row.SHAPE, lane = 11, variant = CMS),
            // Where the D-pad's cursor stands on the elements it can now reach: the strip and the rack.
            Shot("cursor-sound-strip", false, slot = 3, field = SaaSoundFace.STRIP, everywhere = true),
            Shot("cursor-sound-rack", false, slot = 3, field = SaaSoundFace.RACK, lane = 2, everywhere = true),
            Shot("cursor-adv-strip", true, slot = 3, field = 0, everywhere = true),
        )
    }
}
