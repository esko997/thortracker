package org.thortracker.system.ay

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.system.ay.AyInstrumentView.Page
import org.thortracker.system.ay.AyInstrumentView.Row
import org.thortracker.system.nes.NesEnvelope
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.RasterSurface
import java.io.File

/**
 * Draws the AY-3-8910 / YM2149 instrument editor in the Cartridge look into PNG files (`aycart-*`): both faces,
 * every Advanced page, the four machines and the states that change what is shown, at the canvas of every device.
 * Opt-in like [org.thortracker.ui.UiShotsTest]: it runs only when the environment variable `UI_SHOTS` is `1`. Files
 * go to `build/ui-shots` or to the folder named by `UI_SHOTS_DIR`. `AY_CART_SHOTS` (comma-separated parts of shot
 * names), or a file `aycart-only.txt` in that folder holding the same, limits which are drawn.
 */
class AyCartShotsTest {
    /** A device's pane. [few] displays draw only the shots that are drawn [Shot.everywhere]. */
    private class Display(val id: String, val width: Int, val height: Int, val zoom: PaneZoom = PaneZoom.NORMAL, val few: Boolean = false)

    /**
     * One picture: the machine, the slot, the face, where the cursor is ([row] on Advanced, [field] on Sound), the
     * channel Listen plays on and what to do to the pane before drawing. [everywhere] shots are drawn on every
     * display, and in Basic too; the others only on the smallest. Every shot is drawn in the classic look as well.
     */
    private class Shot(
        val id: String, val advanced: Boolean, val slot: Int = 1, val field: Int = 2, val page: Page = Page.SOUND, val row: Row? = null,
        val step: Int = 0, val listen: Int = 0, val variant: AyVariant = AyVariant.ZX128, val settleMs: Long = 60_000L, val everywhere: Boolean = false,
        val prepare: (PaneView, EditorSession) -> Unit = { _, _ -> },
    )

    @Test
    fun rendersTheAySoundScreens() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        System.setProperty("java.awt.headless", "true")
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile
        val named = System.getenv("AY_CART_SHOTS") ?: File(dir, "aycart-only.txt").takeIf { it.isFile }?.readText()
        val only = named?.split(',', '\n')?.map { it.trim() }?.filter { it.isNotEmpty() }?.takeIf { it.isNotEmpty() }
        for (shot in SHOTS) for (display in DISPLAYS) for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) {
            if (!shot.everywhere && (display !== DISPLAYS[0] || palette.basic)) continue
            if (display.few && palette.basic) continue
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, palette)
            val file = surface.writePng(File(dir, "aycart-${shot.id}-${display.id}-${palette.id}.png"))
            println("ui-shot ${file.path}")
            assertTrue("${file.name} is blank", distinctColours(surface) > 8)
        }
        // The classic look of the same states, to compare what each one shows.
        for (shot in SHOTS) for (display in if (shot.id.startsWith("cursor-")) DISPLAYS else listOf(DISPLAYS[0])) {
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, Palette.SLATE)
            println("ui-shot ${surface.writePng(File(dir, "aycart-classic-${shot.id}-${display.id}.png")).path}")
        }
    }

    private fun render(shot: Shot, display: Display, palette: Palette): RasterSurface {
        val surface = RasterSurface(display.width, display.height)
        var now = 0L
        val session = EditorSession(shot.variant.system.demo())
        val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = shot.slot, zoom = display.zoom)
        state.soundPanel("ay").advanced = shot.advanced
        state.envelope = shot.page.ordinal
        state.envStep = shot.step
        state.listenChannel = shot.listen
        state.instField = if (shot.advanced) (if (shot.row == null) shot.field else AyInstrumentView.rows(state).indexOf(shot.row)) else shot.field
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
            // The least a canvas is ever divided down to, 320 x 240.
            Display("smallest", 960, 720, few = true),
        )

        private fun slot(name: String) = AyPresets.ALL.indexOfFirst { it.name == name } + 1
        private fun env(vararg values: Int, loop: Int = -1, release: Int = -1) = NesEnvelope(values.toList(), loop, release)

        /** A sound that uses everything: every software envelope, a manual hardware envelope and a sweep. */
        private fun custom(session: EditorSession, slot: Int = 20, envelope: AyEnvelopeSettings = AyEnvelopeSettings.OFF) {
            session.setAyInstrument(slot, AyInstrument(
                name = "Long name here!!", pitchRelative = true,
                volume = env(15, 13, 11, 9, 8, 9, 10, 9, 8, 6, 4, 2, 0, loop = 4, release = 9),
                arpeggio = env(0, 0, 4, 4, 7, 7, 12, 12, -5, -5, loop = 2),
                pitch = env(0, 6, 12, 24, 40, 24, 12, 0, -12, -40, -60, -64, loop = 1),
                mixer = env(3, 3, 1, 1, 2, 0, loop = 2),
                noise = env(1, 4, 9, 16, 25, 31, 12, loop = 3),
                envelope = envelope, sweep = AySweep(24, -3, 40),
            ), "Fixture")
        }

        val SHOTS = listOf(
            // Sound face: each control focused, on sounds that show what it decides.
            Shot("sound-source", false, field = 2, everywhere = true),
            Shot("sound-contour", false, slot = slot("Soft pad"), field = 3, listen = 1),
            Shot("sound-colour", false, slot = slot("Snare"), field = 4, listen = 2),
            Shot("sound-buzzer", false, slot = slot("Buzzer bass"), field = 5, listen = 1, everywhere = true),
            Shot("sound-register", false, slot = slot("Sync buzzer"), field = 6),
            Shot("sound-bell-manual", false, slot = slot("Bell"), field = 6),
            Shot("sound-tremolo", false, slot = slot("Envelope tremolo"), field = 5, listen = 2),
            Shot("sound-kick", false, slot = slot("Kick"), field = 2, listen = 2),
            Shot("sound-hat-inherit", false, slot = slot("Closed hat"), field = 4, listen = 2) { _, s ->
                s.editAyEnvelope(slot("Closed hat"), AyEnvelopeKind.NOISE, "Fixture") { NesEnvelope() }
            },
            Shot("sound-riser", false, slot = slot("Noise sweep"), field = 4, listen = 2),
            Shot("sound-custom-both", false, slot = 20, field = 3) { _, s -> custom(s, envelope = AyEnvelopeSettings(shape = 14, auto = true, octave = -1)) },
            Shot("sound-name", false, slot = 2, field = 1) { pane, _ -> pane.state.textPos = 3 },
            Shot("sound-mode", false, slot = 3, field = -1),
            Shot("sound-held", false, slot = slot("Buzzer bass"), field = 5) { pane, _ -> pane.controller.press(Action.EDIT) },
            Shot("sound-listening", false, slot = 1, field = 2, settleMs = 250L) { pane, _ -> pane.controller.press(Action.AUDITION) },
            Shot("sound-listening-bell", false, slot = slot("Bell"), field = 5, settleMs = 400L) { pane, _ -> pane.controller.press(Action.AUDITION) },
            Shot("sound-locked", false, slot = 4, field = 2) { pane, _ -> pane.state.lockedSubject = 4 },
            Shot("sound-empty", false, slot = 40, field = 3),
            Shot("sound-last-slot", false, slot = 64, field = 5) { _, s -> custom(s, 64, AyEnvelopeSettings(shape = 11, auto = false, period = 0x0123)) },
            // The four machines.
            Shot("sound-cpc", false, slot = slot("Buzzer bass"), field = 5, listen = 1, variant = AyVariant.CPC, everywhere = true),
            Shot("sound-cpc-lead", false, slot = 1, field = 2, listen = 2, variant = AyVariant.CPC),
            Shot("sound-msx", false, slot = slot("Sync buzzer"), field = 5, variant = AyVariant.MSX, everywhere = true),
            Shot("sound-msx-snare", false, slot = slot("Snare"), field = 4, listen = 2, variant = AyVariant.MSX),
            Shot("sound-st", false, slot = slot("Buzzer bass"), field = 5, listen = 1, variant = AyVariant.ATARI_ST, everywhere = true),
            Shot("sound-st-kick", false, slot = slot("Kick"), field = 2, listen = 2, variant = AyVariant.ATARI_ST),
            // Advanced: the curated page.
            Shot("adv-slot", true, slot = 2, field = 0),
            Shot("adv-name", true, slot = 20, row = Row.NAME) { pane, s -> custom(s); pane.state.textPos = 15 },
            Shot("adv-listen", true, slot = 3, row = Row.LISTEN, listen = 1),
            Shot("adv-page", true, slot = 4, row = Row.PAGE),
            Shot("adv-preset", true, slot = 8, row = Row.PRESET),
            Shot("adv-gates", true, slot = slot("Buzzer bass"), row = Row.GATES, listen = 1, everywhere = true),
            Shot("adv-noise-period", true, slot = slot("Snare"), row = Row.NOISE_PERIOD, listen = 2),
            Shot("adv-shape", true, slot = slot("Sync buzzer"), row = Row.SHAPE),
            Shot("adv-shape-off", true, slot = 1, row = Row.SHAPE),
            Shot("adv-period-manual", true, slot = slot("Bell"), row = Row.PERIOD),
            Shot("adv-sync", true, slot = slot("Sync buzzer"), row = Row.SYNC),
            Shot("adv-sweep", true, slot = slot("Kick"), row = Row.SWEEP_START, listen = 2, everywhere = true),
            Shot("adv-sweep-speed", true, slot = slot("Tom"), row = Row.SWEEP_SPEED, listen = 2),
            Shot("adv-empty", true, slot = 40, row = Row.GATES),
            Shot("adv-mode-row", true, slot = 2, field = -1),
            Shot("adv-listening", true, slot = slot("Bell"), row = Row.SHAPE, settleMs = 300L) { pane, _ -> pane.controller.press(Action.AUDITION) },
            // Advanced: the software envelopes.
            Shot("adv-volume-steps", true, slot = 20, page = Page.VOLUME, row = Row.STEPS, step = 6, everywhere = true) { _, s -> custom(s) },
            Shot("adv-volume-length", true, slot = 20, page = Page.VOLUME, row = Row.LENGTH, step = 2) { _, s -> custom(s) },
            Shot("adv-volume-loop", true, slot = 20, page = Page.VOLUME, row = Row.LOOP, step = 5) { _, s -> custom(s) },
            Shot("adv-volume-release", true, slot = 20, page = Page.VOLUME, row = Row.ENV_RELEASE, step = 9) { _, s -> custom(s) },
            Shot("adv-volume-held", true, slot = 20, page = Page.VOLUME, row = Row.STEPS, step = 3) { pane, s -> custom(s); pane.controller.press(Action.EDIT) },
            Shot("adv-volume-append", true, slot = 2, page = Page.VOLUME, row = Row.STEPS, step = 99),
            Shot("adv-volume-buzzer", true, slot = 20, page = Page.VOLUME, row = Row.STEPS, step = 4) { _, s -> custom(s, envelope = AyEnvelopeSettings(shape = 10)) },
            Shot("adv-volume-listening", true, slot = 20, page = Page.VOLUME, row = Row.LENGTH, settleMs = 150L) { pane, s -> custom(s); pane.controller.press(Action.AUDITION) },
            Shot("adv-arpeggio-steps", true, slot = 20, page = Page.ARPEGGIO, row = Row.STEPS, step = 8) { _, s -> custom(s) },
            Shot("adv-arpeggio-empty", true, slot = 1, page = Page.ARPEGGIO, row = Row.STEPS),
            Shot("adv-pitch-mode", true, slot = 20, page = Page.PITCH, row = Row.MODE, step = 4) { _, s -> custom(s) },
            Shot("adv-mixer-steps", true, slot = 20, page = Page.MIXER, row = Row.STEPS, step = 4) { _, s -> custom(s) },
            Shot("adv-noise-steps", true, slot = 20, page = Page.NOISE, row = Row.STEPS, step = 3, everywhere = true) { _, s -> custom(s) },
            Shot("adv-noise-riser", true, slot = slot("Noise sweep"), page = Page.NOISE, row = Row.STEPS, step = 40, listen = 2),
            Shot("adv-steps-empty-slot", true, slot = 40, page = Page.VOLUME, row = Row.STEPS),
            // Advanced: the expert page.
            Shot("adv-expert-shape", true, slot = slot("Sync buzzer"), page = Page.ENVELOPE, row = Row.RAW_SHAPE, everywhere = true),
            Shot("adv-expert-off", true, slot = 1, page = Page.ENVELOPE, row = Row.AUTO),
            Shot("adv-expert-octave", true, slot = slot("Buzzer bass"), page = Page.ENVELOPE, row = Row.OCTAVE, listen = 1),
            Shot("adv-expert-period", true, slot = slot("Bell"), page = Page.ENVELOPE, row = Row.RAW_PERIOD),
            Shot("adv-expert-empty", true, slot = 40, page = Page.ENVELOPE, row = Row.RAW_SHAPE),
            // The four machines on Advanced.
            Shot("adv-cpc", true, slot = slot("Kick"), row = Row.LISTEN, listen = 2, variant = AyVariant.CPC, everywhere = true),
            Shot("adv-cpc-expert", true, slot = slot("Bell"), page = Page.ENVELOPE, row = Row.RAW_SHAPE, variant = AyVariant.CPC),
            Shot("adv-cpc-noise", true, slot = slot("Snare"), page = Page.NOISE, row = Row.STEPS, step = 2, listen = 2, variant = AyVariant.CPC),
            Shot("adv-msx", true, slot = slot("Sync buzzer"), row = Row.SHAPE, variant = AyVariant.MSX, everywhere = true),
            Shot("adv-msx-expert", true, slot = slot("Envelope tremolo"), page = Page.ENVELOPE, row = Row.RAW_SHAPE, variant = AyVariant.MSX),
            Shot("adv-msx-volume", true, slot = 3, page = Page.VOLUME, row = Row.STEPS, step = 5, variant = AyVariant.MSX),
            Shot("adv-st", true, slot = slot("Buzzer bass"), row = Row.PERIOD, listen = 1, variant = AyVariant.ATARI_ST, everywhere = true),
            Shot("adv-st-expert", true, slot = slot("Sync buzzer"), page = Page.ENVELOPE, row = Row.RAW_SHAPE, variant = AyVariant.ATARI_ST, everywhere = true),
            Shot("adv-st-pitch", true, slot = 1, page = Page.PITCH, row = Row.STEPS, step = 12, variant = AyVariant.ATARI_ST),
            Shot("adv-st-page-row", true, slot = 3, page = Page.VOLUME, row = Row.PAGE, variant = AyVariant.ATARI_ST),
            // Where the D-pad's cursor stands on the elements it can now reach: the strip and the channel pads.
            Shot("cursor-sound-strip", false, slot = slot("Buzzer bass"), field = AySoundFace.STRIP, everywhere = true),
            Shot("cursor-sound-pads", false, slot = slot("Snare"), field = AySoundFace.LISTEN, listen = 1, everywhere = true),
            Shot("cursor-sound-pads-held", false, slot = slot("Snare"), field = AySoundFace.LISTEN, listen = 2) { pane, _ -> pane.controller.press(Action.EDIT) },
            Shot("cursor-adv-strip", true, slot = 3, page = Page.VOLUME, field = 0, everywhere = true),
        )
    }
}
