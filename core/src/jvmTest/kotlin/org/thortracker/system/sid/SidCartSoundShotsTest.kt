package org.thortracker.system.sid

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.audio.PlaybackPosition
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.system.sid.SidInstrumentView.Page
import org.thortracker.system.sid.SidInstrumentView.Row
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.RasterSurface
import java.io.File

/**
 * Draws the Commodore 64 SID instrument editor in the Cartridge look into PNG files: both faces, every Advanced page
 * and the states that change what is shown, at the canvas of every device. Opt-in like [org.thortracker.ui.UiShotsTest]:
 * it runs only when the environment variable `UI_SHOTS` is `1`. Files go to `build/ui-shots` or to the folder named
 * by `UI_SHOTS_DIR`; `SID_CART_SHOTS` (comma-separated parts of shot names) limits which are drawn.
 */
class SidCartSoundShotsTest {
    private class Display(val id: String, val width: Int, val height: Int, val zoom: PaneZoom = PaneZoom.NORMAL)

    /**
     * One picture: the slot, the face, where the cursor is ([row] on Advanced, [field] on Sound) and what to do to
     * the pane before drawing. [everywhere] shots are drawn in Basic on every display too.
     */
    private class Shot(
        val id: String, val advanced: Boolean, val slot: Int = 1, val field: Int = 2, val page: Page = Page.ENVELOPE, val row: Row? = null,
        val step: Int = 0, val column: Int = 0, val table: Int = 0, val settleMs: Long = 60_000L, val everywhere: Boolean = false,
        val prepare: (PaneView, EditorSession) -> Unit = { _, _ -> },
    )

    @Test
    fun rendersTheSidSoundScreens() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        System.setProperty("java.awt.headless", "true")
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile
        val only = System.getenv("SID_CART_SHOTS")?.split(',')?.filter { it.isNotBlank() }
        for (shot in SHOTS) for (display in DISPLAYS) for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) {
            if (!shot.everywhere && display !== DISPLAYS[0] && palette.basic) continue
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, palette)
            val file = surface.writePng(File(dir, "sidcart-${shot.id}-${display.id}-${palette.id}.png"))
            println("ui-shot ${file.path}")
            assertTrue("${file.name} is blank", distinctColours(surface) > 8)
        }
        // The classic look of the same states, to compare what each one shows.
        for (shot in SHOTS) for (display in if (shot.id.startsWith("cursor-")) DISPLAYS else listOf(DISPLAYS[0])) {
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, Palette.SLATE)
            println("ui-shot ${surface.writePng(File(dir, "sidcart-classic-${shot.id}-${display.id}.png")).path}")
        }
    }

    private fun render(shot: Shot, display: Display, palette: Palette): RasterSurface {
        val surface = RasterSurface(display.width, display.height)
        var now = 0L
        val session = EditorSession(SidSystem.demo())
        val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = shot.slot, zoom = display.zoom)
        state.sidPanel.advanced = shot.advanced
        state.envelope = shot.page.ordinal
        state.rawTable = shot.table
        state.instField = if (shot.advanced) (if (shot.row == null) shot.field else SidInstrumentView.rows(state).indexOf(shot.row)) else shot.field
        val pane = PaneView(session, state, 2f, surface, { now }, {})
        pane.palette = palette
        pane.controllerFocused = true
        shot.prepare(pane, session)
        // The pane settled its cursor on the song as it was; put it where the shot wants it on the song as prepared.
        state.envStep = shot.step
        state.programField = shot.column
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

        /** A sound made of the Sound face's own choices: a pulse that drifts, held, through the round filter. */
        internal fun musical(session: EditorSession, slot: Int = 10, voice: Int = 2, pulse: Int = 3, contour: Int = 1, color: Int = 2) {
            session.setSidInstrument(slot, SidInstrument(name = "Musical"), "Fixture")
            session.editSidInstrument(slot, "Fixture") { SidSoundMacros.apply(SidSoundControl.VOICE, it, voice) }
            session.editSidInstrument(slot, "Fixture") { SidSoundMacros.apply(SidSoundControl.PULSE, it, pulse) }
            session.editSidInstrument(slot, "Fixture") { SidSoundMacros.apply(SidSoundControl.CONTOUR, it, contour) }
            session.editSidInstrument(slot, "Fixture") { SidSoundMacros.apply(SidSoundControl.COLOR, it, color) }
        }

        /** A sound whose wave program takes over the envelope, the pulse program and the filter. */
        internal fun overridden(session: EditorSession, slot: Int = 11) {
            session.setSidInstrument(slot, SidInstrument(
                name = "Commanded", wave = SidProgram(listOf(
                    SidRow.wave(SidTables.PULSE_WAVE or SidTables.GATE), SidRow.command(SidRules.FX_ATTACK_DECAY, 0x29),
                    SidRow.command(SidRules.FX_SUSTAIN_RELEASE, 0xA8), SidRow.command(SidRules.FX_PULSE_PROGRAM, 3),
                    SidRow.command(SidRules.FX_CUTOFF, 0x60), SidRow.delay(4), SidRow.wave(SidTables.TRIANGLE or SidTables.SAW or SidTables.GATE or SidTables.RING, -12),
                    SidRow(0xE1, SidTables.KEEP_FREQUENCY), SidRow.jump(6),
                )),
            ), "Fixture")
        }

        /** A wave program with every kind of mistake the editor names. */
        internal fun broken(session: EditorSession, slot: Int = 12) {
            session.setSidInstrument(slot, SidInstrument(
                name = "Broken", wave = SidProgram(listOf(
                    SidRow.delay(2), SidRow.wave(SidTables.SAW or SidTables.GATE), SidRow.command(SidRules.FX_TEMPO, 6),
                    SidRow.jump(5), SidRow.jump(2),
                )),
                pulse = SidProgram(listOf(SidRow.pulseWidth(0x123), SidRow.modulate(0x7F, -128), SidRow.jump(3))),
                filter = SidProgram(listOf(SidRow(0x95, 0xF7), SidRow.cutoff(0xFF), SidRow.modulate(1, 127), SidRow.jump(0))),
            ), "Fixture")
        }

        /** A program as long as one may be, looping near its end. */
        internal fun long(session: EditorSession, slot: Int = 13) {
            val rows = List(SidPrograms.MAX_ROWS - 1) { SidRow.wave(if (it % 3 == 0) 0x41 else 0x21, (it * 5) % 24 - 6) } + SidRow.jump(40)
            session.setSidInstrument(slot, SidInstrument(name = "Sixty-four rows", wave = SidProgram(rows), vibrato = SidVibrato(40, 6, 0x30, false), restart = SidRestart.LEGATO, gateTimer = 40, firstWave = 0xFE), "Fixture")
        }

        private val SHOTS = listOf(
            Shot("sound-voice", false, slot = 1, field = 2, everywhere = true),
            Shot("sound-pulse", false, slot = 3, field = 3),
            Shot("sound-contour", false, slot = 2, field = 4),
            Shot("sound-tail", false, slot = 10, field = 5, everywhere = true) { _, s -> musical(s) },
            Shot("sound-color", false, slot = 10, field = 6) { _, s -> musical(s, color = 3) },
            Shot("sound-color-held", false, slot = 10, field = 6) { pane, s -> musical(s, color = 4); pane.controller.press(Action.EDIT) },
            Shot("sound-narrow-air", false, slot = 10, field = 3) { _, s -> musical(s, pulse = 2, contour = 0, color = 4) },
            Shot("sound-inherit", false, slot = 10, field = 3) { _, s -> musical(s, pulse = 0, contour = 2, color = 1) },
            Shot("sound-triangle", false, slot = 10, field = 2) { pane, s -> musical(s, voice = 0, contour = 3, color = 0); pane.state.listenChannel = 1 },
            Shot("sound-noise", false, slot = 10, field = 2) { pane, s -> musical(s, voice = 3, contour = 0, color = 0); pane.state.listenChannel = 2 },
            Shot("sound-arpeggio", false, slot = 8, field = 2),
            Shot("sound-kick", false, slot = 4, field = 4),
            Shot("sound-overridden", false, slot = 11, field = 4) { _, s -> overridden(s) },
            Shot("sound-name", false, slot = 3, field = 1) { pane, _ -> pane.state.textPos = 3 },
            Shot("sound-mode", false, slot = 3, field = -1),
            Shot("sound-listening", false, slot = 3, field = 3, settleMs = 730L) { pane, _ -> pane.controller.press(Action.AUDITION) },
            Shot("sound-listening-filter", false, slot = 1, field = 6, settleMs = 1210L) { pane, _ -> pane.controller.press(Action.AUDITION) },
            Shot("sound-locked-6581", false, slot = 5, field = 2) { pane, s -> pane.state.lockedSubject = 5; s.editSidSound("Fixture") { it.copy(chip = SidChip.MOS6581) } },
            Shot("sound-last-slot", false, slot = 63, field = 5),
            Shot("adv-slot", true, slot = 2, field = 0),
            Shot("adv-mode-row", true, slot = 2, field = -1),
            Shot("adv-name", true, slot = 13, row = Row.NAME) { pane, s -> long(s); pane.state.textPos = 14 },
            Shot("adv-listen", true, slot = 3, row = Row.LISTEN) { pane, _ -> pane.state.listenChannel = 1 },
            Shot("adv-page", true, slot = 3, row = Row.PAGE, page = Page.PULSE),
            Shot("adv-preset", true, slot = 9, row = Row.PRESET) { pane, s -> s.setSidInstrument(9, SidPresets.ALL[2].build(0), "Fixture"); pane.state.listenChannel = 0 },
            Shot("adv-attack", true, slot = 3, row = Row.ATTACK, everywhere = true),
            Shot("adv-sustain-held", true, slot = 1, row = Row.SUSTAIN) { pane, _ -> pane.controller.press(Action.EDIT) },
            Shot("adv-release-slow", true, slot = 9, row = Row.RELEASE) { _, s -> s.setSidInstrument(9, SidInstrument(name = "Slow", attack = 12, decay = 11, sustain = 4, release = 14), "Fixture") },
            Shot("adv-envelope-listening", true, slot = 9, row = Row.DECAY, settleMs = 400L) { pane, s ->
                s.setSidInstrument(9, SidInstrument(name = "Swell", attack = 9, decay = 10, sustain = 9, release = 10), "Fixture"); pane.controller.press(Action.AUDITION)
            },
            Shot("adv-wave-steps", true, slot = 8, row = Row.STEPS, page = Page.WAVE, step = 1, column = 2, everywhere = true),
            Shot("adv-wave-kick", true, slot = 4, row = Row.STEPS, page = Page.WAVE, step = 3, column = 1),
            Shot("adv-wave-held", true, slot = 4, row = Row.STEPS, page = Page.WAVE, step = 2, column = 3) { pane, _ -> pane.controller.press(Action.EDIT) },
            Shot("adv-wave-append", true, slot = 5, row = Row.STEPS, page = Page.WAVE, step = 99),
            Shot("adv-wave-length", true, slot = 8, row = Row.LENGTH, page = Page.WAVE, step = 2),
            Shot("adv-wave-empty", true, slot = 9, row = Row.STEPS, page = Page.WAVE) { _, s -> s.setSidInstrument(9, SidInstrument(name = "Empty", wave = SidProgram()), "Fixture") },
            Shot("adv-wave-commands", true, slot = 11, row = Row.STEPS, page = Page.WAVE, step = 3, column = 1) { _, s -> overridden(s) },
            Shot("adv-wave-broken", true, slot = 12, row = Row.STEPS, page = Page.WAVE, step = 0) { _, s -> broken(s) },
            Shot("adv-wave-broken-elsewhere", true, slot = 12, row = Row.PAGE, page = Page.WAVE, step = 1) { _, s -> broken(s) },
            Shot("adv-wave-long", true, slot = 13, row = Row.STEPS, page = Page.WAVE, step = 45, column = 6) { _, s -> long(s) },
            Shot("adv-wave-listening", true, slot = 8, row = Row.STEPS, page = Page.WAVE, step = 0, settleMs = 150L) { pane, _ -> pane.controller.press(Action.AUDITION) },
            Shot("adv-pulse-steps", true, slot = 3, row = Row.STEPS, page = Page.PULSE, step = 1, column = 2, everywhere = true),
            Shot("adv-pulse-width", true, slot = 3, row = Row.STEPS, page = Page.PULSE, step = 0, column = 1),
            Shot("adv-pulse-empty", true, slot = 2, row = Row.LENGTH, page = Page.PULSE),
            Shot("adv-pulse-broken", true, slot = 12, row = Row.STEPS, page = Page.PULSE, step = 2, column = 1) { _, s -> broken(s) },
            Shot("adv-filter-steps", true, slot = 1, row = Row.STEPS, page = Page.FILTER, step = 0, column = 4, everywhere = true),
            Shot("adv-filter-sweep", true, slot = 1, row = Row.STEPS, page = Page.FILTER, step = 3, column = 1),
            Shot("adv-filter-playing", true, slot = 1, row = Row.LENGTH, page = Page.FILTER) { pane, _ -> pane.playback = PlaybackPosition(playing = true, order = 1, row = 8) },
            Shot("adv-filter-broken", true, slot = 12, row = Row.STEPS, page = Page.FILTER, step = 0, column = 4) { _, s -> broken(s) },
            Shot("adv-start-restart", true, slot = 3, row = Row.RESTART, page = Page.START, everywhere = true),
            Shot("adv-start-gate-off", true, slot = 9, row = Row.GATE_TIMER, page = Page.START) { _, s ->
                s.setSidInstrument(9, SidInstrument(name = "No restart", restart = SidRestart.GATE_OFF, gateTimer = 4, firstWave = 0x41), "Fixture")
            },
            Shot("adv-start-first-wave", true, slot = 3, row = Row.FIRST_WAVE, page = Page.START),
            Shot("adv-start-vibrato", true, slot = 3, row = Row.VIB_DELAY, page = Page.START),
            Shot("adv-start-speed", true, slot = 3, row = Row.VIB_SPEED, page = Page.START),
            Shot("adv-start-depth", true, slot = 3, row = Row.VIB_DEPTH, page = Page.START),
            Shot("adv-start-mode-off", true, slot = 2, row = Row.VIB_MODE, page = Page.START),
            Shot("adv-start-legato", true, slot = 13, row = Row.VIB_DEPTH, page = Page.START) { _, s -> long(s) },
            Shot("adv-start-listening", true, slot = 3, row = Row.VIB_SPEED, page = Page.START, settleMs = 560L) { pane, _ -> pane.controller.press(Action.AUDITION) },
            Shot("adv-tables-wave", true, slot = 4, row = Row.RAW, page = Page.TABLES, step = 6, everywhere = true),
            Shot("adv-tables-table-row", true, slot = 4, row = Row.TABLE, page = Page.TABLES, table = 1),
            Shot("adv-tables-filter", true, slot = 1, row = Row.RAW, page = Page.TABLES, table = 2, step = 4),
            Shot("adv-tables-speed", true, slot = 3, row = Row.RAW, page = Page.TABLES, table = 3, step = 1),
            Shot("adv-tables-far", true, slot = 3, row = Row.RAW, page = Page.TABLES, table = 0, step = 254),
            Shot("adv-tables-name", true, slot = 3, row = Row.NAME, page = Page.TABLES, table = 0, step = 30) { pane, _ -> pane.state.textPos = 2 },
            // Where the D-pad's cursor stands on the bands it can now reach: the strip, the voice Listen plays on.
            Shot("cursor-sound-strip", false, slot = 3, field = SidSoundFace.STRIP_FIELD, everywhere = true),
            Shot("cursor-sound-voice", false, slot = 3, field = SidSoundFace.VOICE_FIELD, everywhere = true) { pane, _ -> pane.state.listenChannel = 1 },
            Shot("cursor-sound-voice-held", false, slot = 10, field = SidSoundFace.VOICE_FIELD) { pane, s -> musical(s); pane.controller.press(Action.EDIT) },
            Shot("cursor-adv-strip", true, slot = 3, field = 0, page = Page.PULSE, everywhere = true),
        )
    }
}
