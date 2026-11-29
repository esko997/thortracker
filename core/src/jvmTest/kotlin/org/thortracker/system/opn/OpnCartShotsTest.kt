package org.thortracker.system.opn

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.model.Song
import org.thortracker.system.fm.Ym2608RhythmRom
import org.thortracker.system.nes.NesEnvelope
import org.thortracker.system.nes.S5bShape
import org.thortracker.system.opn.OpnInstrumentView.Page
import org.thortracker.system.opn.OpnInstrumentView.Row
import org.thortracker.system.ym2612.YmSweep
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.RasterSurface
import java.io.File

/**
 * Draws the OPN family's instrument editor (YM2203 and YM2608) in the Cartridge look into PNG files (`opncart-*`):
 * both faces, every page of the four kinds of sound, both chips and the states that change what is shown, at the
 * canvas of every device. Opt-in like [org.thortracker.ui.UiShotsTest]: it runs only when the environment variable
 * `UI_SHOTS` is `1`. Files go to `build/ui-shots` or to the folder named by `UI_SHOTS_DIR`. `OPN_CART_SHOTS`
 * (comma-separated parts of shot names), or a file `opncart-only.txt` in that folder holding the same, limits which
 * are drawn. Every shot is drawn in the classic look as well, on the smallest display.
 */
class OpnCartShotsTest {
    private class Display(val id: String, val width: Int, val height: Int, val zoom: PaneZoom = PaneZoom.NORMAL, val few: Boolean = false)

    /**
     * One picture: the chip ([opna]), the sound (by [sound] name, else [slot]), the face, the page, where the cursor
     * is ([row] on Advanced, [field] on Sound), the step or operator, the Listen channel (-1: the one the slot plays on)
     * and what to do to the pane before drawing. [everywhere] shots are drawn on every display and in Basic too.
     */
    private class Shot(
        val id: String, val advanced: Boolean, val opna: Boolean = true, val sound: String? = null, val slot: Int = 1,
        val field: Int = 2, val page: Page = Page.SOUND, val row: Row? = null, val step: Int = 0, val listen: Int = -1,
        val settleMs: Long = 60_000L, val everywhere: Boolean = false, val rom: Boolean = false,
        val prepare: (PaneView, EditorSession, Int) -> Unit = { _, _, _ -> },
    )

    @Test
    fun rendersTheOpnSoundScreens() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        System.setProperty("java.awt.headless", "true")
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile
        val named = System.getenv("OPN_CART_SHOTS") ?: File(dir, "opncart-only.txt").takeIf { it.isFile }?.readText()
        val only = named?.split(',', '\n')?.map { it.trim() }?.filter { it.isNotEmpty() }?.takeIf { it.isNotEmpty() }
        for (shot in SHOTS) for (display in DISPLAYS) for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) {
            if (!shot.everywhere && (display !== DISPLAYS[0] || palette.basic)) continue
            if (display.few && palette.basic) continue
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, palette)
            val file = surface.writePng(File(dir, "opncart-${shot.id}-${display.id}-${palette.id}.png"))
            println("ui-shot ${file.path}")
            assertTrue("${file.name} is blank", distinctColours(surface) > 8)
        }
        for (shot in SHOTS) for (display in if (shot.id.startsWith("cursor-")) DISPLAYS else listOf(DISPLAYS[0])) {
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, Palette.SLATE)
            println("ui-shot ${surface.writePng(File(dir, "opncart-classic-${shot.id}-${display.id}.png")).path}")
        }
    }

    private fun render(shot: Shot, display: Display, palette: Palette): RasterSurface {
        // The rhythm ROM is a one-way switch for the process: the shots that show it installed set it and put it back.
        val rom = Ym2608RhythmRom::class.java.getDeclaredField("present").also { it.isAccessible = true }
        val was = rom.getBoolean(Ym2608RhythmRom)
        if (shot.rom) rom.setBoolean(Ym2608RhythmRom, true)
        try {
            val surface = RasterSurface(display.width, display.height)
            var now = 0L
            val session = EditorSession(if (shot.opna) OpnaSystem.demo() else OpnSystem.demo())
            val slot = shot.sound?.let { slotOf(session.song, it) } ?: shot.slot
            val state = ViewState(kind = ViewKind.INSTRUMENT, instrument = slot, zoom = display.zoom)
            state.soundPanel("opn").advanced = shot.advanced
            val pane = PaneView(session, state, 2f, surface, { now }, {})
            pane.palette = palette
            pane.controllerFocused = true
            shot.prepare(pane, session, slot)
            place(shot, session.song, state)
            pane.draw(display.width, display.height)
            place(shot, session.song, state)
            pane.draw(display.width, display.height)
            now = shot.settleMs
            surface.clear()
            pane.draw(display.width, display.height)
            return surface
        } finally {
            rom.setBoolean(Ym2608RhythmRom, was)
        }
    }

    /** Puts the cursor where the shot wants it, on the song as prepared (the pane settles it on its first frame). */
    private fun place(shot: Shot, song: Song, state: ViewState) {
        val chip = song.opn.chip
        val sound = song.opn.instrument(state.instrument)
        if (shot.listen >= 0) state.listenChannel = shot.listen
        else if (sound != null && chip.part(state.listenChannel.coerceIn(0, chip.channelCount - 1)) != sound.part) {
            state.listenChannel = OpnEdits.firstChannel(chip, sound.part).coerceAtLeast(0)
        }
        state.envelope = OpnInstrumentView.pages(song, state).indexOf(shot.page).coerceAtLeast(0)
        state.instField = if (shot.advanced) (shot.row?.let { OpnInstrumentView.rows(song, state).indexOf(it) } ?: shot.field) else shot.field
        state.envStep = shot.step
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

        const val EMPTY = 64

        /** The slot of the sound named [name]; "R:" before the name looks among the rhythm sounds only (FM drums share their names). */
        fun slotOf(song: Song, name: String): Int {
            val rhythm = name.startsWith("R:")
            val n = name.removePrefix("R:")
            val i = song.opn.instruments.indexOfFirst { it != null && it.name == n && (!rhythm || it is OpnRhythmSound) }
            check(i >= 0) { "no sound named $name" }
            return i + 1
        }

        /** The first FM voice with a pitch sweep: an FM drum. */
        fun drum(song: Song): String = song.opn.instruments.first { it is OpnFmSound && it.sweep.active }!!.name

        private fun env(vararg values: Int, loop: Int = -1, release: Int = -1) = NesEnvelope(values.toList(), loop, release)

        /** An SSG sound that uses every program, a manual hardware envelope and a sweep. */
        fun custom(session: EditorSession, slot: Int, shape: S5bShape = S5bShape.OFF) {
            OpnEdits.set(session, slot, OpnSsgSound(
                name = "Long name here!!", pitchRelative = true,
                volume = env(15, 13, 11, 9, 8, 9, 10, 9, 8, 6, 4, 2, 0, loop = 4, release = 9),
                arpeggio = env(0, 0, 4, 4, 7, 7, 12, 12, -5, -5, loop = 2),
                pitch = env(0, 6, 12, 24, 40, 24, 12, 0, -12, -40, -60, -64, loop = 1),
                mixer = env(0, 0, 1, 1, 2, 3, loop = 2),
                noise = env(1, 4, 9, 16, 25, 31, 12, loop = 3),
                envelope = OpnSsgSound().envelope.copy(shape = shape, autoPitch = false, period = 600),
                sweep = YmSweep(24, -3, 40),
            ), "Fixture")
        }

        val SHOTS = listOf(
            // ---- Sound face: FM voices -------------------------------------------------------------------------------
            Shot("sound-fm-colour", false, sound = "E-piano", field = 2, everywhere = true),
            Shot("sound-fm-colour-opn", false, opna = false, sound = "Lead", field = 2, everywhere = true),
            Shot("sound-fm-overtone", false, sound = "Bell", field = 3),
            Shot("sound-fm-contour", false, sound = "Strings", field = 4),
            Shot("sound-fm-bite", false, sound = "Finger bass", field = 5),
            Shot("sound-fm-fall", false, field = 6, prepare = { pane, s, _ -> pane.state.instrument = slotOf(s.song, drum(s.song)) }),
            Shot("sound-fm-additive", false, sound = "Pad", field = 2) { _, s, slot -> OpnEdits.editFm(s, slot, "t") { it.copy(algorithm = 7) } },
            Shot("sound-fm-stack", false, opna = false, sound = "Major stack", field = 4),
            Shot("sound-fm-name", false, sound = "Lead", field = 1) { pane, _, _ -> pane.state.textPos = 3 },
            Shot("sound-fm-mode", false, sound = "Lead", field = -1),
            Shot("sound-fm-held", false, sound = "Bell", field = 4) { pane, _, _ -> pane.controller.press(Action.EDIT) },
            Shot("sound-fm-listening", false, sound = "Bell", field = 4, settleMs = 250L) { pane, _, _ -> pane.controller.press(Action.AUDITION) },
            Shot("sound-fm-locked", false, sound = "Lead", field = 2) { pane, _, slot -> pane.state.lockedSubject = slot },
            // ---- Sound face: SSG sounds ------------------------------------------------------------------------------
            Shot("sound-ssg-source", false, sound = "SSG lead", field = 2, everywhere = true),
            Shot("sound-ssg-contour", false, sound = "SSG pluck", field = 3),
            Shot("sound-ssg-time", false, sound = "SSG pluck", field = 4),
            Shot("sound-ssg-grain", false, sound = "SSG hat", field = 5),
            Shot("sound-ssg-buzz", false, sound = "SSG buzz bass", field = 6, everywhere = true),
            Shot("sound-ssg-buzz-opn", false, opna = false, sound = "SSG swell pad", field = 6),
            Shot("sound-ssg-snare", false, sound = "SSG snare", field = 2),
            Shot("sound-ssg-custom", false, slot = 40, field = 3) { _, s, slot -> custom(s, slot) },
            Shot("sound-ssg-listening", false, sound = "SSG pluck", field = 3, settleMs = 120L) { pane, _, _ -> pane.controller.press(Action.AUDITION) },
            // ---- Sound face: rhythm and ADPCM sounds (YM2608) --------------------------------------------------------
            Shot("sound-rhythm-level", false, sound = "R:Snare", field = 2, everywhere = true),
            Shot("sound-rhythm-stage", false, sound = "R:Hi-hat", field = 3) { _, s, slot -> OpnEdits.editRhythm(s, slot, "t") { it.copy(right = false) } },
            Shot("sound-rhythm-rom", false, sound = "R:Kick", field = 2, rom = true, everywhere = true),
            Shot("sound-rhythm-listening", false, sound = "R:Kick", field = 2, rom = true, settleMs = 60L) { pane, _, _ -> pane.controller.press(Action.AUDITION) },
            Shot("sound-adpcm-level", false, field = 2, everywhere = true, prepare = { pane, s, _ -> pane.state.instrument = s.song.opn.instruments.indexOfFirst { it is OpnAdpcmSound } + 1 }),
            Shot("sound-adpcm-root", false, field = 3, prepare = { pane, s, _ -> pane.state.instrument = s.song.opn.instruments.indexOfFirst { it is OpnAdpcmSound } + 1 }),
            Shot("sound-adpcm-voice", false, sound = "Voice", field = 4),
            Shot("sound-adpcm-stage", false, sound = "Voice", field = 5),
            Shot("sound-adpcm-fall", false, sound = "Voice", field = 6),
            Shot("sound-adpcm-none", false, slot = 40, field = 2) { _, s, slot -> OpnEdits.set(s, slot, OpnAdpcmSound("No sample", sample = 30), "t") },
            Shot("sound-adpcm-listening", false, sound = "Voice", field = 2, settleMs = 300L) { pane, _, _ -> pane.controller.press(Action.AUDITION) },
            // ---- Sound face: empty slots and a sound the chip cannot play ----------------------------------------------
            Shot("sound-empty", false, slot = EMPTY, field = 2, listen = 0, everywhere = true),
            Shot("sound-empty-ssg", false, slot = EMPTY, field = 3, listen = 7),
            Shot("sound-not-here", false, opna = false, slot = EMPTY, field = 2) { _, s, slot -> OpnEdits.set(s, slot, OpnPresets.RHYTHM[0], "t") },

            // ---- Advanced: the head rows ------------------------------------------------------------------------------
            Shot("adv-slot", true, sound = "Lead", field = 0),
            Shot("adv-name", true, sound = "Lead", row = Row.NAME) { pane, _, _ -> pane.state.textPos = 2 },
            Shot("adv-listen", true, sound = "Bell", row = Row.LISTEN, listen = 3),
            Shot("adv-type", true, sound = "Bell", row = Row.TYPE),
            Shot("adv-page", true, sound = "Bell", row = Row.PAGE),
            Shot("adv-mode-row", true, sound = "Lead", field = -1),
            // ---- Advanced: FM voices -----------------------------------------------------------------------------------
            Shot("adv-fm-algorithm", true, sound = "E-piano", row = Row.ALGORITHM, everywhere = true),
            Shot("adv-fm-algorithm-opn", true, opna = false, sound = "Lead", row = Row.ALGORITHM, everywhere = true),
            Shot("adv-fm-sustain", true, sound = "Strings", row = Row.SUSTAIN_RATE),
            Shot("adv-fm-ssg-eg", true, sound = "Bell", row = Row.SSG) { _, s, slot ->
                OpnEdits.editFm(s, slot, "t") { f -> f.copy(operators = f.operators.mapIndexed { i, o -> if (f.isCarrier(i)) o.copy(ssgEg = 10) else o }) }
            },
            Shot("adv-fm-vibrato", true, sound = "Strings", row = Row.VIBRATO),
            Shot("adv-fm-additive", true, sound = "Pad", row = Row.BRIGHTNESS) { _, s, slot -> OpnEdits.editFm(s, slot, "t") { it.copy(algorithm = 7) } },
            Shot("adv-fm-listening", true, sound = "Bell", row = Row.ATTACK, settleMs = 250L) { pane, _, _ -> pane.controller.press(Action.AUDITION) },
            Shot("adv-expert-tl", true, sound = "E-piano", page = Page.EXPERT, row = Row.OP_TL, step = 1, everywhere = true),
            Shot("adv-expert-opn", true, opna = false, sound = "Lead", page = Page.EXPERT, row = Row.OP_AR, step = 3, everywhere = true),
            Shot("adv-expert-ams", true, sound = "Strings", page = Page.EXPERT, row = Row.AMS),
            Shot("adv-expert-ssg", true, sound = "Bell", page = Page.EXPERT, row = Row.OP_SSG, step = 2) { pane, s, slot ->
                OpnEdits.editFm(s, slot, "t") { f -> f.copy(operators = f.operators.map { it.copy(ssgEg = 13) }) }
                pane.controller.press(Action.EDIT)
            },
            Shot("adv-ch3-special", true, opna = false, sound = "Major stack", page = Page.CH3, row = Row.CH3_SEMI, step = 2, everywhere = true),
            Shot("adv-ch3-normal", true, sound = "Lead", page = Page.CH3, row = Row.FM3_MODE) { _, s, _ -> s.apply("t") { OpnEdits.withFm3Mode(it, OpnFm3Mode.NORMAL) } },
            Shot("adv-ch3-csm", true, sound = "Lead", page = Page.CH3, row = Row.CH3_FINE, step = 1) { _, s, slot ->
                s.apply("t") { OpnEdits.withFm3Mode(it, OpnFm3Mode.CSM) }
                OpnEdits.editFm(s, slot, "t") { it.copy(ch3 = listOf(0, 5 * 64 + 12, -7 * 64, 24 * 64 + 40)) }
            },
            Shot("adv-fm-drum", true, page = Page.FM_DRUM, row = Row.SWEEP_START, everywhere = true, prepare = { pane, s, _ -> pane.state.instrument = slotOf(s.song, drum(s.song)) }),
            Shot("adv-fm-drum-none", true, sound = "Lead", page = Page.FM_DRUM, row = Row.DRUM_PRESET),
            // ---- Advanced: SSG sounds ----------------------------------------------------------------------------------
            Shot("adv-ssg-volume", true, slot = 40, page = Page.VOLUME, row = Row.STEPS, step = 6, everywhere = true) { _, s, slot -> custom(s, slot) },
            Shot("adv-ssg-volume-opn", true, opna = false, sound = "SSG lead", page = Page.VOLUME, row = Row.LOOP, everywhere = true),
            Shot("adv-ssg-volume-release", true, slot = 40, page = Page.VOLUME, row = Row.ENV_RELEASE) { _, s, slot -> custom(s, slot) },
            Shot("adv-ssg-volume-held", true, slot = 40, page = Page.VOLUME, row = Row.STEPS, step = 3) { pane, s, slot -> custom(s, slot); pane.controller.press(Action.EDIT) },
            Shot("adv-ssg-volume-append", true, sound = "SSG pluck", page = Page.VOLUME, row = Row.STEPS, step = 15),
            Shot("adv-ssg-volume-gated", true, sound = "SSG buzz bass", page = Page.VOLUME, row = Row.STEPS),
            Shot("adv-ssg-volume-listening", true, sound = "SSG pluck", page = Page.VOLUME, row = Row.LENGTH, settleMs = 120L) { pane, _, _ -> pane.controller.press(Action.AUDITION) },
            Shot("adv-ssg-arpeggio", true, sound = "SSG arp major", page = Page.ARPEGGIO, row = Row.STEPS, step = 2),
            Shot("adv-ssg-pitch", true, slot = 40, page = Page.PITCH, row = Row.MODE) { _, s, slot -> custom(s, slot) },
            Shot("adv-ssg-mixer", true, sound = "SSG snare", page = Page.MIXER, row = Row.STEPS, step = 2),
            Shot("adv-ssg-noise", true, slot = 40, page = Page.NOISE, row = Row.STEPS, step = 3, everywhere = true) { _, s, slot -> custom(s, slot) },
            Shot("adv-ssg-noise-empty", true, sound = "SSG lead", page = Page.NOISE, row = Row.LENGTH),
            Shot("adv-ssg-hw", true, sound = "SSG buzz bass", page = Page.HARDWARE, row = Row.ENV_SHAPE, everywhere = true),
            Shot("adv-ssg-hw-manual", true, sound = "SSG swell pad", page = Page.HARDWARE, row = Row.ENV_PERIOD),
            Shot("adv-ssg-hw-off", true, sound = "SSG lead", page = Page.HARDWARE, row = Row.ENV_AUTO),
            Shot("adv-ssg-drum", true, sound = "SSG kick", page = Page.DRUM, row = Row.SWEEP_SPEED),
            Shot("adv-ssg-empty", true, slot = EMPTY, page = Page.VOLUME, row = Row.STEPS, listen = 7),
            // ---- Advanced: rhythm and ADPCM sounds ---------------------------------------------------------------------
            Shot("adv-rhythm", true, sound = "R:Snare", page = Page.RHYTHM, row = Row.RHYTHM_LEVEL, everywhere = true),
            Shot("adv-rhythm-rom", true, sound = "R:Kick", page = Page.RHYTHM, row = Row.RHYTHM_ROM, rom = true),
            Shot("adv-rhythm-pan", true, sound = "R:Tom", page = Page.RHYTHM, row = Row.PAN) { _, s, slot -> OpnEdits.editRhythm(s, slot, "t") { it.copy(left = false) } },
            Shot("adv-sample", true, sound = "Voice", page = Page.SAMPLE, row = Row.SAMPLE, everywhere = true),
            Shot("adv-sample-name", true, sound = "Voice", page = Page.SAMPLE, row = Row.SAMPLE_NAME) { pane, _, _ -> pane.state.textPos = 2 },
            Shot("adv-sample-trim", true, page = Page.SAMPLE, row = Row.TRIM_END, prepare = { pane, s, _ -> pane.state.instrument = s.song.opn.instruments.indexOfFirst { it is OpnAdpcmSound } + 1 }),
            Shot("adv-sample-add", true, sound = "Voice", page = Page.SAMPLE, row = Row.SAMPLE_ADD),
            Shot("adv-sample-none", true, slot = 40, page = Page.SAMPLE, row = Row.SAMPLE) { _, s, slot -> OpnEdits.set(s, slot, OpnAdpcmSound("No sample", sample = 30), "t") },
            Shot("adv-sample-listening", true, sound = "Voice", page = Page.SAMPLE, row = Row.ROOT, settleMs = 300L) { pane, _, _ -> pane.controller.press(Action.AUDITION) },
            Shot("adv-adpcm-drum", true, sound = "Voice", page = Page.DRUM, row = Row.SWEEP_START),
            // ---- Advanced: empty slots and a sound the chip cannot play ------------------------------------------------
            Shot("adv-empty", true, slot = EMPTY, row = Row.ALGORITHM, listen = 0, everywhere = true),
            Shot("adv-empty-type", true, slot = EMPTY, row = Row.TYPE, listen = 0),
            Shot("adv-not-here", true, opna = false, slot = EMPTY, row = Row.TYPE) { _, s, slot -> OpnEdits.set(s, slot, OpnPresets.RHYTHM[0], "t") },
            // ---- Where the D-pad's cursor stands on the bands it can now reach: the strip, the tabs, the grids, the steps
            Shot("cursor-sound-strip", false, sound = "E-piano", field = -3, everywhere = true),
            Shot("cursor-adv-strip", true, sound = "E-piano", row = Row.SLOT, everywhere = true),
            Shot("cursor-adv-page-tabs", true, sound = "E-piano", page = Page.EXPERT, row = Row.PAGE, everywhere = true),
            Shot("cursor-adv-grid-op3", true, sound = "E-piano", page = Page.EXPERT, row = Row.OP_TL, step = 2, everywhere = true),
            Shot("cursor-adv-ch3-op2", true, sound = "E-piano", page = Page.CH3, row = Row.CH3_SEMI, step = 1, everywhere = true),
            Shot("cursor-adv-ssg-steps", true, sound = "SSG pluck", page = Page.VOLUME, row = Row.STEPS, step = 3, everywhere = true),
        )
    }
}
