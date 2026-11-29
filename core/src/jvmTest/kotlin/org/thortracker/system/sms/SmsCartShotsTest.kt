package org.thortracker.system.sms

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.system.nes.NesEnvelope
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.RasterSurface
import java.io.File

/**
 * Draws the Master System instrument view in the Cartridge look into PNG files: both faces, every kind of sound and
 * every page, several focused controls and every special state (a noise that borrows Square 3, the custom FM voice,
 * a built-in one, both drum kit modes, a taken extra envelope, an empty slot, a sound playing), at the canvas of
 * every device. Opt-in like [org.thortracker.ui.UiShotsTest]: it runs only when the environment variable `UI_SHOTS`
 * is `1`. Files go to `build/ui-shots` or to the folder named by `UI_SHOTS_DIR`; `SMS_CART_SHOTS` (comma-separated
 * parts of shot names) limits which are drawn.
 */
class SmsCartShotsTest {
    private class Display(val id: String, val width: Int, val height: Int, val zoom: PaneZoom = PaneZoom.NORMAL)

    /** One picture: the pane state, what to do to the pane before drawing, and when the settled frame is drawn. */
    private class Shot(
        val id: String, val advanced: Boolean, val page: Int, val field: Int, val slot: Int = 1, val operator: Int = 0,
        val system: SmsSystem = SmsSystem.FM_DRUMS, val settleMs: Long = 60_000L, val everywhere: Boolean = false,
        val prepare: (PaneView, EditorSession) -> Unit = { _, _ -> },
    )

    @Test
    fun rendersTheSmsSoundScreens() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        System.setProperty("java.awt.headless", "true")
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile
        val only = System.getenv("SMS_CART_SHOTS")?.split(',')?.filter { it.isNotBlank() }
        for (shot in SHOTS) for (display in DISPLAYS) for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) {
            if (!shot.everywhere && display !== DISPLAYS[0] && palette.basic) continue
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, palette)
            val file = surface.writePng(File(dir, "smscart-${shot.id}-${display.id}-${palette.id}.png"))
            println("ui-shot ${file.path}")
            assertTrue("${file.name} is blank", distinctColours(surface) > 8)
        }
        // The classic look of the same states, to compare what each one shows.
        for (shot in SHOTS) for (display in if (shot.id.startsWith("cursor-")) DISPLAYS else listOf(DISPLAYS[0], DISPLAYS[4])) {
            if (display !== DISPLAYS[0] && !shot.everywhere) continue
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, Palette.SLATE)
            println("ui-shot ${surface.writePng(File(dir, "smsclassic-${shot.id}-${display.id}.png")).path}")
        }
    }

    private fun render(shot: Shot, display: Display, palette: Palette): RasterSurface {
        val surface = RasterSurface(display.width, display.height)
        var now = 0L
        val session = EditorSession(shot.system.demo())
        val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = shot.slot, instField = shot.field, zoom = display.zoom)
        state.soundPanel("sms").advanced = shot.advanced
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

        const val LEAD = 1
        const val ARP = 5
        const val SNARE = 7
        const val BUZZ = 12
        const val PIANO = 15
        const val GUITAR = 27
        const val CUSTOM = 28
        const val BELL = 30
        const val KIT_NOTES = 33
        const val KIT_FIXED = 34
        const val EMPTY = 64
        const val FM_1 = SmsLayout.FIRST_FM

        private fun listen(channel: Int): (PaneView, EditorSession) -> Unit = { pane, _ -> pane.state.listenChannel = channel }

        val SHOTS = listOf(
            // a PSG sound
            Shot("sound-psg-contour", false, 0, 2, LEAD, system = SmsSystem.PSG, everywhere = true),
            Shot("sound-psg-chord", false, 0, 3, ARP, system = SmsSystem.PSG) { pane, _ -> pane.state.listenChannel = 1 },
            Shot("sound-psg-noise", false, 0, 4, SNARE, system = SmsSystem.PSG),
            Shot("sound-psg-lent", false, 0, 4, BUZZ, system = SmsSystem.PSG, everywhere = true),
            Shot("sound-psg-on-noise", false, 0, 4, LEAD, system = SmsSystem.PSG, prepare = listen(SmsLayout.NOISE)),
            Shot("sound-psg-grain-taken", false, 0, 4, LEAD, system = SmsSystem.PSG) { pane, _ -> pane.state.listenChannel = 2 },
            Shot("sound-psg-name", false, 0, 1, 2, system = SmsSystem.PSG) { pane, _ -> pane.state.textPos = 3 },
            Shot("sound-psg-mode", false, 0, -1, 3, system = SmsSystem.PSG),
            Shot("sound-psg-listening", false, 0, 2, LEAD, system = SmsSystem.PSG, settleMs = 150L) { pane, _ -> pane.controller.press(Action.AUDITION) },
            Shot("sound-psg-empty", false, 0, 2, EMPTY, system = SmsSystem.PSG),
            Shot("sound-gg", false, 0, 3, 4, system = SmsSystem.GG),
            Shot("sound-psg-locked", false, 0, 2, 0x20, system = SmsSystem.PSG) { pane, session ->
                session.setSmsInstrument(0x20, SmsPresets.instrument("Soft pad").named("Sixteen letters!"), "t")
                pane.state.lockedSubject = 0x20
            },
            // an FM voice
            Shot("sound-fm-rom", false, 0, 2, PIANO, everywhere = true, prepare = listen(FM_1 + 2)),
            Shot("sound-fm-rom-brightness", false, 0, 3, GUITAR, prepare = listen(FM_1)),
            Shot("sound-fm-custom", false, 0, 3, CUSTOM, everywhere = true, prepare = listen(FM_1)),
            Shot("sound-fm-custom-contour", false, 0, 6, BELL, prepare = listen(FM_1 + 5)),
            Shot("sound-fm-listening", false, 0, 3, CUSTOM, settleMs = 120L) { pane, _ -> pane.state.listenChannel = FM_1; pane.controller.press(Action.AUDITION) },
            Shot("sound-fm-empty", false, 0, 2, EMPTY, prepare = listen(FM_1 + 1)),
            // a drum kit
            Shot("sound-kit-fixed", false, 0, 4, KIT_FIXED, everywhere = true, prepare = listen(FM_1 + 6 + 1)),
            Shot("sound-kit-notes", false, 0, 2, KIT_NOTES, prepare = listen(FM_1 + 6)),
            // Advanced: a PSG sound's envelopes
            Shot("adv-volume-steps", true, 0, 9, LEAD, operator = 6, system = SmsSystem.PSG, everywhere = true),
            Shot("adv-volume-release", true, 0, 8, LEAD, system = SmsSystem.PSG),
            Shot("adv-arpeggio", true, 1, 8, ARP, operator = 2, system = SmsSystem.PSG),
            Shot("adv-pitch", true, 2, 6, LEAD, system = SmsSystem.PSG),
            Shot("adv-noise-lent", true, 3, 8, BUZZ, system = SmsSystem.PSG, everywhere = true),
            Shot("adv-pitch-taken", true, 2, 8, BUZZ, system = SmsSystem.PSG),
            Shot("adv-noise-taken", true, 3, 6, LEAD, system = SmsSystem.PSG),
            Shot("adv-noise-sequence", true, 3, 8, SNARE, operator = 2, system = SmsSystem.PSG) { _, session ->
                session.editSmsEnvelope(SNARE, org.thortracker.system.nes.NesEnvelopeKind.DUTY, "t") { NesEnvelope(listOf(1, 1, 3, 2, 0, 1), loop = 2) }
            },
            Shot("adv-volume-listening", true, 0, 6, LEAD, system = SmsSystem.PSG, settleMs = 150L) { pane, _ -> pane.controller.press(Action.AUDITION) },
            Shot("adv-slot", true, 0, 0, 2, system = SmsSystem.PSG),
            Shot("adv-name", true, 0, 1, 2, system = SmsSystem.PSG) { pane, _ -> pane.state.textPos = 2 },
            Shot("adv-listen", true, 0, 2, SNARE, system = SmsSystem.PSG),
            Shot("adv-type", true, 0, 3, 3),
            Shot("adv-page", true, 1, 4, ARP, system = SmsSystem.PSG),
            Shot("adv-mode", true, 0, -1, 4, system = SmsSystem.PSG),
            Shot("adv-preset", true, 0, 5, SNARE, system = SmsSystem.PSG),
            Shot("adv-empty", true, 0, 6, EMPTY, system = SmsSystem.PSG),
            Shot("adv-gg-volume", true, 0, 7, 4, system = SmsSystem.GG),
            // Advanced: an FM voice
            Shot("adv-voice-rom", true, 0, 16, PIANO, operator = 1, everywhere = true, prepare = listen(FM_1)),
            Shot("adv-voice-rom-patch", true, 0, 6, GUITAR, prepare = listen(FM_1)),
            Shot("adv-voice-custom", true, 0, 9, CUSTOM, everywhere = true, prepare = listen(FM_1)),
            Shot("adv-voice-custom-level", true, 0, 7, BELL, prepare = listen(FM_1 + 3)),
            Shot("adv-voice-custom-held", true, 0, 18, CUSTOM, operator = 1) { pane, _ -> pane.state.listenChannel = FM_1; pane.controller.press(Action.EDIT) },
            Shot("adv-voice-listening", true, 0, 12, CUSTOM, settleMs = 120L) { pane, _ -> pane.state.listenChannel = FM_1; pane.controller.press(Action.AUDITION) },
            Shot("adv-fm-volume", true, 1, 8, CUSTOM, prepare = listen(FM_1)),
            Shot("adv-fm-arpeggio-empty", true, 2, 6, PIANO, prepare = listen(FM_1)),
            Shot("adv-voice-empty", true, 0, 6, EMPTY, prepare = listen(FM_1)),
            // Advanced: a drum kit
            Shot("adv-kit-fixed", true, 0, 8, KIT_FIXED, everywhere = true, prepare = listen(FM_1 + 6 + 4)),
            Shot("adv-kit-notes", true, 0, 6, KIT_NOTES, prepare = listen(FM_1 + 6)),
            // Where the D-pad's cursor stands on the elements it can now reach: the strip, the Listen plate, the grid.
            Shot("cursor-sound-strip", false, 0, SmsSoundFace.STRIP, LEAD, system = SmsSystem.PSG, everywhere = true),
            Shot("cursor-sound-listen", false, 0, SmsSoundFace.LISTEN, CUSTOM, everywhere = true, prepare = listen(FM_1)),
            Shot("cursor-sound-strip-held", false, 0, SmsSoundFace.STRIP, PIANO) { pane, _ -> pane.state.listenChannel = FM_1; pane.controller.press(Action.EDIT) },
            Shot("cursor-adv-strip", true, 0, 0, KIT_FIXED, everywhere = true, prepare = listen(FM_1 + 6)),
            Shot("cursor-adv-page-tabs", true, 1, 4, ARP, system = SmsSystem.PSG, everywhere = true),
            Shot("cursor-adv-voice-carrier", true, 0, 9, CUSTOM, operator = 1, everywhere = true, prepare = listen(FM_1)),
        )
    }
}
