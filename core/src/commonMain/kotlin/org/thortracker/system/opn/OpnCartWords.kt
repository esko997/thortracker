package org.thortracker.system.opn

import org.thortracker.system.nes.NesEnvelopeKind
import org.thortracker.system.nes.S5bShape
import org.thortracker.system.opn.OpnInstrumentView.Row

/**
 * Every sentence the OPN family's Sound screen can put on its description line, in one place: what the focused control
 * is for, in plain words and sentence case, short enough for two lines on the smallest canvas. The numbers a control
 * stands at are on the screen beside it; these say what turning it does, and what the chip shares or lacks.
 */
internal object OpnCartWords {
    const val MODE = "Two faces of one sound: Sound for musical choices, Advanced for every setting."
    const val NAME = "The sound's name, up to 16 letters."
    const val SLOT = "The 64 sound slots hold FM, SSG, rhythm and ADPCM sounds alike."
    const val SLOT_OPN = "The 64 sound slots hold FM voices and SSG sounds alike."
    const val SLOT_EMPTY = "This slot is empty: notes naming it are refused until it holds a sound."

    // ---- Sound face ------------------------------------------------------------------------------------------

    private const val COLOUR = "Modulator strength: 0 is dull, 127 is bright. The carriers stay as loud."
    private const val NO_COLOUR = "This algorithm is additive: it has no modulators to colour."
    private const val OVERTONE = "The modulators' pitch as a multiple of the note. The carriers keep theirs."
    private const val OVERTONE_CUSTOM = "The modulators have multiples of their own, set on the Expert page."
    private const val NO_OVERTONE = "This algorithm is additive: it has no modulators to retune."
    private val FM_CONTOUR = arrayOf(
        "Held: starts at once and stays at full level until the note ends.",
        "Pluck: starts at once, falls quickly and keeps fading.",
        "Chime: starts at once and rings down slowly, like a bell.",
        "Bloom: swells in slowly and stays at full level.",
    )
    private const val FM_CONTOUR_CUSTOM = "The carriers have an envelope of their own, set on the Advanced pages."
    private const val FM_CONTOUR_SSG = "A carrier's SSG-EG shapes its level itself. Change that in Advanced first."
    private const val BITE = "Operator 1 feeding itself: 0 is pure, 7 is harsh. It can change loudness."
    private val FALL = arrayOf(
        "No pitch drop: notes play at their pitch.",
        "Tap: each note starts an octave up and drops at once.",
        "Tom: each note starts two octaves up and drops.",
        "Kick: each note starts three octaves up and drops.",
    )
    private const val FALL_CUSTOM = "The pitch sweep has settings of its own, on the Drum page."

    private val SOURCE = arrayOf(
        "Tone and noise together: the square, broken up by the noise.",
        "Noise alone: the square is silent.",
        "Tone alone: a plain square wave.",
        "Neither: the channel is silent but keeps its level.",
    )
    private const val SOURCE_CUSTOM = "The mixer has a step program of its own, on the Mixer page."
    private val SSG_CONTOUR = arrayOf(
        "Held: full level until the note ends, then silence.",
        "Pluck: starts at full level and fades away.",
        "Swell: rises to full level and holds until the note ends.",
    )
    private const val SSG_CONTOUR_CUSTOM = "The level has a step program of its own, on the Volume page."
    private const val HARDWARE_LEVEL = "The hardware envelope sets the level now, so the volume steps only gate it."
    private const val TIME = "How long the pluck or the swell takes, in ticks."
    private const val NO_TIME = "Time belongs to a pluck or a swell: choose one under Contour."
    private const val GRAIN = "The pitch of the noise: 0 is highest, 31 lowest. SSG 1 to 3 share it."
    private const val GRAIN_NONE = "This sound leaves the noise pitch alone. Setting one takes the shared generator."
    private const val GRAIN_CUSTOM = "The noise pitch has a step program of its own, on the Noise page."
    private const val BUZZ_OFF = "No hardware envelope: the volume steps set the level."
    private const val BUZZ = "The chip's one envelope generator shapes the level. SSG 1 to 3 share it."

    private const val DRUM_LEVEL = "How loud the drum plays, 0 to 31. Which drum sounds is the channel's choice."
    private const val DRUM_SILENT = "The rhythm ROM is missing, so the drums are silent. Advanced imports it."
    private const val STAGE = "Which outputs it plays from: left, right, both or neither."

    private const val SAMPLE_LEVEL = "How loud the sample plays, 0 to 255. The recording is not changed."
    private const val SAMPLE_ROOT = "The note that plays the sample at the rate it was recorded."
    private const val ONCE = "The sample plays once."
    private const val REPEAT = "The sample repeats from its start while the note holds."
    private const val NO_SAMPLE = "This sound has no sample to play yet. Advanced adds or chooses one."

    /** What Sound control [control] of [ins] is doing now. */
    fun sound(ins: OpnInstrument, control: Int, romInstalled: Boolean, hasSample: Boolean): String {
        val on = OpnSoundMacros.enabled(ins, control)
        val value = OpnSoundMacros.value(ins, control)
        return when (ins) {
            is OpnFmSound -> when (control) {
                0 -> if (on) COLOUR else NO_COLOUR
                1 -> if (!on) NO_OVERTONE else if (value == null) OVERTONE_CUSTOM else OVERTONE
                2 -> if (!on) FM_CONTOUR_SSG else if (value == null) FM_CONTOUR_CUSTOM else FM_CONTOUR[value.coerceIn(0, 3)]
                3 -> BITE
                else -> if (value == null) FALL_CUSTOM else FALL[value.coerceIn(0, 3)]
            }
            is OpnSsgSound -> when (control) {
                0 -> if (value == null) SOURCE_CUSTOM else SOURCE[value.coerceIn(0, 3)]
                1 -> if (!on) HARDWARE_LEVEL else if (value == null) SSG_CONTOUR_CUSTOM else SSG_CONTOUR[value.coerceIn(0, 2)]
                2 -> if (ins.envelope.shape != S5bShape.OFF) HARDWARE_LEVEL else if (!on || value == null) NO_TIME else TIME
                3 -> if (value != null) GRAIN else if (ins.noise.values.isEmpty()) GRAIN_NONE else GRAIN_CUSTOM
                else -> if (ins.envelope.shape == S5bShape.OFF) BUZZ_OFF else BUZZ
            }
            is OpnRhythmSound -> if (control == 0) (if (romInstalled) DRUM_LEVEL else DRUM_SILENT) else STAGE
            is OpnAdpcmSound -> when (control) {
                0 -> if (hasSample) SAMPLE_LEVEL else NO_SAMPLE
                1 -> SAMPLE_ROOT
                2 -> if (ins.loop) REPEAT else ONCE
                3 -> STAGE
                else -> if (value == null) FALL_CUSTOM else FALL[value.coerceIn(0, 3)]
            }
        }
    }

    /** Every sentence [sound] can return, for checking them against the typeface and the line. */
    val SOUND: List<String> = listOf(
        COLOUR, NO_COLOUR, OVERTONE, OVERTONE_CUSTOM, NO_OVERTONE, FM_CONTOUR_CUSTOM, FM_CONTOUR_SSG, BITE, FALL_CUSTOM, SOURCE_CUSTOM,
        SSG_CONTOUR_CUSTOM, HARDWARE_LEVEL, TIME, NO_TIME, GRAIN, GRAIN_NONE, GRAIN_CUSTOM, BUZZ_OFF, BUZZ, DRUM_LEVEL, DRUM_SILENT, STAGE,
        SAMPLE_LEVEL, SAMPLE_ROOT, ONCE, REPEAT, NO_SAMPLE,
    ) + FM_CONTOUR + FALL + SOURCE + SSG_CONTOUR

    // ---- Advanced face: the head rows --------------------------------------------------------------------------

    const val LISTEN = "The channel Listen plays this sound on: one of its own kind."
    const val LISTEN_EMPTY = "The channel Listen plays on. An empty slot becomes a sound of its kind."
    const val LISTEN_CH3 = "This page is heard on FM 3, the one channel that plays operator offsets."
    const val LISTEN_DRUM = "Each rhythm channel is one fixed drum of the ROM: a note only triggers it."
    const val LISTEN_SAMPLE = "The sample plays at its recorded rate on the root note, at octave 4."
    const val LISTEN_SHARED = "This sound uses the hardware envelope, which SSG 1 to 3 share."

    private val TYPES = arrayOf(
        "An FM voice: four operators, played on the FM channels.",
        "An SSG sound: a square and noise shaped step by step, on SSG 1 to 3.",
        "A rhythm sound: level and pan for the six drums of the rhythm ROM.",
        "An ADPCM sound: one of the song's samples, on the ADPCM channel.",
    )
    const val TYPE_EMPTY = "An empty slot. Changing the type makes a sound of that kind here."
    const val TYPE_MISSING = "This chip has no channel for this kind of sound: change its type."

    fun type(part: OpnPart): String = TYPES[part.ordinal]

    private val PAGES = arrayOf(
        "Pages: musical controls, every register, FM 3's offsets, drum sweep.",
        "Five step programs, the hardware envelope and the drum sweep.",
        "A rhythm sound has one page: its level, its pan and the ROM.",
        "Sample has the recording and how it plays, Drum the pitch sweep.",
    )

    fun page(part: OpnPart): String = PAGES[part.ordinal]

    // ---- Advanced face: the settings ---------------------------------------------------------------------------

    private const val TL_CARRIER = "Total level: how loud this carrier is. 00 is loudest."
    private const val TL_MODULATOR = "Total level: how hard this operator bends the one it feeds. 00 is strongest."

    private val ROWS: Map<Row, String> = mapOf(
        Row.SLOT to SLOT,
        Row.NAME to NAME,
        Row.LISTEN to LISTEN,
        Row.TYPE to TYPES[0],
        Row.PAGE to PAGES[0],
        Row.PRESET to "Starting sounds. Choosing one replaces this sound.",
        Row.ALGORITHM to "How the four operators connect. Modulators colour the carriers you hear.",
        Row.RATIO to "Each operator's pitch as a multiple of the note, with its detunes.",
        Row.BRIGHTNESS to "How strongly the modulators act: 0 is dull, 127 is brightest.",
        Row.LEVEL to "How loud the carriers are: the sound's own volume.",
        Row.FEEDBACK to "Operator 1 modulating itself: 0 is pure, 7 is noisy.",
        Row.ATTACK to "How fast the level rises when a note starts. 31 is instant.",
        Row.DECAY to "How fast the level falls from full to the sustain level.",
        Row.SUSTAIN to "The level a held note settles at: 15 is full, 0 fades to silence.",
        Row.SUSTAIN_RATE to "How fast a held note keeps fading below the sustain level. 0 holds.",
        Row.RELEASE to "How fast the level falls after the note ends. 15 is fastest.",
        Row.TONE_DECAY to "How fast the brightness fades while a note sounds.",
        Row.KEY_SCALE to "Faster envelopes on higher notes, as on real instruments.",
        Row.VIBRATO to "How far the song's LFO bends this sound's pitch.",
        Row.TREMOLO to "How far the song's LFO moves the carriers' level.",
        Row.SSG to "SSG-EG: a repeating or one-shot shape in place of an operator's decay.",
        Row.RAW_ALGORITHM to "The algorithm as the chip stores it, 0 to 7.",
        Row.RAW_FEEDBACK to "Operator 1's feedback as the chip stores it, 0 to 7.",
        Row.AMS to "Level sensitivity: how far the song's LFO moves operators with AM on.",
        Row.FMS to "Pitch sensitivity: how far the song's LFO bends the pitch.",
        Row.OP_DT to "Detune: nudges this operator off pitch for a thicker sound.",
        Row.OP_MUL to "This operator's pitch as a multiple of the note. 0 is half.",
        Row.OP_TL to TL_CARRIER,
        Row.OP_KS to "Key scaling: higher notes get faster envelopes.",
        Row.OP_AR to "Attack rate: how fast the level rises. 1F is instant.",
        Row.OP_AM to "Lets the song's LFO move this operator's level, by the sound's AMS.",
        Row.OP_D1R to "First decay rate: how fast the level falls to the sustain level.",
        Row.OP_D2R to "Second decay rate: how fast a held note keeps fading. 00 holds.",
        Row.OP_SL to "Sustain level: where the first decay hands over to the second.",
        Row.OP_RR to "Release rate: how fast the level falls after the note ends.",
        Row.OP_SSG to "SSG-EG: 8 to F give this operator's level a repeating or one-shot shape.",
        Row.FM3_MODE to "FM 3's mode belongs to the song: it is the same for every sound.",
        Row.CH3_SEMI to "This operator's pitch on FM 3, in semitones from the note.",
        Row.CH3_FINE to "This operator's pitch on FM 3, in 64ths of a semitone.",
        Row.DRUM_PRESET to "FM drums to start from. Choosing one replaces this sound.",
        Row.SWEEP_START to "Where each note's pitch starts, in semitones from the note.",
        Row.SWEEP_END to "Where the pitch sweep ends, in semitones from the note.",
        Row.SWEEP_SPEED to "How fast the pitch moves, in sixteenths of a semitone a tick. 0 is off.",
        Row.LENGTH to "How many steps the program has. One step lasts one tick.",
        Row.LOOP to "The step a held note goes back to when it reaches the end.",
        Row.ENV_RELEASE to "After the note ends, the steps from here play out. It needs a loop.",
        Row.MODE to "Absolute offsets are from the note. Relative offsets add up every tick.",
        Row.STEPS to "",
        Row.ENV_SHAPE to "",
        Row.ENV_AUTO to "Auto follows the note's pitch. Manual keeps one fixed period.",
        Row.ENV_OCTAVE to "With Auto: how far the envelope's pitch stands from the note's.",
        Row.ENV_PERIOD to "With Manual: how long one ramp takes. Larger is slower.",
        Row.RHYTHM_LEVEL to "How loud the drum plays, 0 to 31. The song's rhythm level scales it.",
        Row.PAN to STAGE,
        Row.RHYTHM_ROM to "",
        Row.SAMPLE to "Which of the song's samples this sound plays.",
        Row.ROOT to SAMPLE_ROOT,
        Row.ADPCM_LEVEL to SAMPLE_LEVEL,
        Row.LOOP_SAMPLE to "On repeats the sample from its start while the note holds.",
        Row.SAMPLE_NAME to "The sample's name, up to 16 letters. Every sound that plays it shows it.",
        Row.TRIM_START to "Cuts audio off the start of the sample. Undo brings it back.",
        Row.TRIM_END to "Cuts audio off the end of the sample. Undo brings it back.",
        Row.SAMPLE_TOOLS to "Normalize, gain, reverse, fade, resample, replace or delete the sample.",
        Row.SAMPLE_ADD to "Imports a .wav file or generates a starter sample into the song.",
    )

    private val STEPS = arrayOf(
        "Level 0 to 15 for each tick. A release point makes the note's end play out.",
        "Semitones added to the note on each tick.",
        "Sixteenths of a semitone added to the pitch on each tick.",
        "",
        "Each tick: tone and noise, noise, tone, or off. An empty program is tone.",
        "The noise pitch for each tick, 0 to 31. SSG 1 to 3 share the one generator.",
    )

    private const val STEPS_GATED = "The hardware envelope sets the level: these steps only gate it, 0 or not."

    /** The step program of [kind], on the row that walks its steps or the page tab that shows it. */
    fun steps(kind: NesEnvelopeKind, hardware: Boolean): String =
        if (kind == NesEnvelopeKind.VOLUME && hardware) STEPS_GATED else STEPS[kind.ordinal]

    private const val SHAPE_OFF = "No hardware envelope: the volume steps set the level."
    private const val SHAPE_REPEATS = "The generator repeats this shape as a wave of its own. Notes restart it."
    private const val SHAPE_ONCE = "The generator plays this shape once for each note."

    fun shape(shape: S5bShape): String = if (shape == S5bShape.OFF) SHAPE_OFF else if (shape.repeats) SHAPE_REPEATS else SHAPE_ONCE

    private const val ROM_INSTALLED = "The rhythm ROM is installed and checked. This replaces it with another copy."
    private const val ROM_MISSING = "The drums need your copy of the YM2608 rhythm ROM. This imports it."

    fun rom(installed: Boolean): String = if (installed) ROM_INSTALLED else ROM_MISSING

    const val FM3_NORMAL = "FM 3 is in normal mode: these offsets are silent until the song changes it."
    const val SAMPLE_NONE = "The song has no samples yet. Add sample imports or generates one."
    const val EMPTY_ROW = "This slot is empty. Changing any setting makes a sound here."

    /** What Advanced setting [row] does. [carrier]: whether the Expert grid's operator is heard. */
    fun row(row: Row, carrier: Boolean): String = if (row == Row.OP_TL && !carrier) TL_MODULATOR else ROWS.getValue(row)

    /** Every sentence the Advanced face can show. */
    val ADVANCED: List<String> = ROWS.values.filter { it.isNotEmpty() } + STEPS.filter { it.isNotEmpty() } + TYPES + PAGES + listOf(
        MODE, SLOT_OPN, SLOT_EMPTY, TL_MODULATOR, LISTEN_EMPTY, LISTEN_CH3, LISTEN_DRUM, LISTEN_SAMPLE, LISTEN_SHARED, TYPE_EMPTY, TYPE_MISSING,
        STEPS_GATED, SHAPE_OFF, SHAPE_REPEATS, SHAPE_ONCE, ROM_INSTALLED, ROM_MISSING, FM3_NORMAL, SAMPLE_NONE, EMPTY_ROW,
    )

    // ---- labels ------------------------------------------------------------------------------------------------

    /** The row labels in capitals, by [Row] ordinal; the grid's stay as the chip's own abbreviations. */
    val LABEL: Array<String> = Array(Row.entries.size) {
        when (val r = Row.entries[it]) {
            Row.ENV_RELEASE -> "RELEASE"
            Row.ENV_PERIOD -> "PERIOD"
            Row.ENV_AUTO -> "FOLLOW"
            Row.CH3_SEMI -> "SEMI"
            Row.CH3_FINE -> "/64"
            Row.SUSTAIN_RATE -> "SUS RATE"
            Row.KEY_SCALE -> "KEY SCALE"
            Row.SAMPLE_NAME -> "SMP NAME"
            Row.SAMPLE_ADD -> "ADD"
            Row.RHYTHM_ROM -> "ROM"
            else -> r.label.uppercase()
        }
    }

    /** The page tabs, by [OpnInstrumentView.Page] ordinal: the word, and three letters for a narrow row of seven. */
    val PAGE = arrayOf("SOUND", "EXPERT", "CH3", "DRUM", "VOLUME", "ARP", "PITCH", "MIXER", "NOISE", "HW ENV", "RHYTHM", "SAMPLE", "DRUM")
    val PAGE_SHORT = arrayOf("SND", "EXP", "CH3", "DRM", "VOL", "ARP", "PIT", "MIX", "NSE", "HW", "RHY", "SMP", "DRM")

    /** The hardware envelope's shapes by [S5bShape] ordinal, short enough for a list's value. */
    val SHAPE = arrayOf("OFF", "SAW DOWN", "DECAY", "TRIANGLE", "DECAY, HIGH", "SAW UP", "ATTACK", "TRI UP", "ATTACK, OFF")

    val KIND = arrayOf("FM", "SSG", "RHYTHM", "ADPCM")
    val TYPE = arrayOf("FM VOICE", "SSG SOUND", "RHYTHM", "ADPCM")
    val PAN = arrayOf("BOTH", "LEFT", "RIGHT", "OFF")
    val PAN_CHIPS = arrayOf("LR", "L", "R", "—")
    val STAGE_CHIPS = arrayOf("—", "L", "R", "LR")
    val STAGE_WORDS = arrayOf("SILENT", "LEFT", "RIGHT", "BOTH")
    val OFF_ON = arrayOf("OFF", "ON")
    val FOLLOW = arrayOf("MANUAL", "AUTO")
    val PITCH_MODE = arrayOf("ABSOLUTE", "RELATIVE")
    val PITCH_CHIPS = arrayOf("ABS", "REL")
    val TIMES = arrayOf("4", "8", "16", "32", "64")
    val SOURCES = arrayOf("TONE+NOISE", "NOISE", "TONE", "SILENT")
    val FM3 = arrayOf("NORMAL", "SPECIAL", "CSM")
}
