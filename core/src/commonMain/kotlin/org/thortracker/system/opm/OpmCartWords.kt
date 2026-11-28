package org.thortracker.system.opm

import org.thortracker.system.opm.OpmInstrumentView.Row

/**
 * Every sentence the YM2151 Sound screen's description line can show, in one place: what the focused control is for,
 * in plain words and sentence case, short enough for two lines on the smallest canvas. The numbers a control stands
 * at are on the screen beside it; these say what turning it does.
 */
internal object OpmCartWords {
    const val MODE = "Two faces of one sound: Sound for musical choices, Advanced for every register."
    const val SLOT = "The 64 sound slots. Notes you enter play the chosen slot."
    const val SLOT_EMPTY = "This slot is empty: notes naming it are refused until it holds a sound."
    const val NAME = "The sound's name, up to 16 letters."
    const val LISTEN = "The channel Listen plays this sound on."
    const val LISTEN_NOISE = "This sound uses noise, so Listen plays it on FM 8, the one channel that has it."
    const val PAGE = "Sound has the curated controls, Expert every register, Drum the noise and sweep."

    // ---- Sound face ------------------------------------------------------------------------------------------

    private const val COLOUR = "Modulator strength: 0 is dull, 127 is bright. It is not loudness."
    private const val NO_COLOUR = "This algorithm is additive: it has no modulators to colour."
    private const val NO_ALLOY = "This algorithm is additive: it has no modulators to detune."
    private val ALLOY = arrayOf(
        "Harmonic: the modulators are in tune with the note, for a clear tone.",
        "Glass: the modulators sit at 1.41 times their pitch, a glassy ring.",
        "Metal: the modulators sit at 1.57 times their pitch, a hard clang.",
        "Ceramic: the modulators sit at 1.73 times their pitch, a dry knock.",
    )
    private const val ALLOY_CUSTOM = "The modulators have detunes of their own, set on the Expert page."
    private val CONTOUR = arrayOf(
        "Held: starts at once and stays at full level until the note ends.",
        "Pluck: starts at once, falls quickly and keeps fading.",
        "Chime: starts at once and rings down slowly, like a bell.",
        "Bloom: swells in slowly and stays at full level.",
    )
    private const val CONTOUR_CUSTOM = "The carriers have an envelope of their own, set on the Advanced pages."
    private const val BITE = "Operator 1 feeding itself: 0 is pure, 7 is harsh. It can change loudness."
    private const val NOISE_OFF = "Operator 4 plays a sine, on any channel. Raise this to play noise instead."
    private val FALL = arrayOf(
        "No pitch drop: notes play at their pitch.",
        "Tap: each note starts an octave up and drops at once.",
        "Tom: each note starts two octaves up and drops.",
        "Kick: each note starts three octaves up and drops.",
    )
    private const val FALL_CUSTOM = "The pitch sweep has settings of its own, on the Drum page."

    /** What Sound control [control] of [ins] is doing now. */
    fun sound(ins: OpmInstrument, control: Int): String {
        val value = OpmSoundMacros.value(ins, control)
        return when (control) {
            0 -> if (OpmSoundMacros.enabled(ins, 0)) COLOUR else NO_COLOUR
            1 -> if (!OpmSoundMacros.enabled(ins, 1)) NO_ALLOY else if (value == null) ALLOY_CUSTOM else ALLOY[value]
            2 -> if (value == null) CONTOUR_CUSTOM else CONTOUR[value]
            3 -> BITE
            4 -> if (!ins.noise) NOISE_OFF else "Operator 4 plays noise at ${OpmCurated.noiseText(ins.noiseFrequency)}, on FM 8 only."
            else -> if (value == null) FALL_CUSTOM else FALL[value]
        }
    }

    /** Every sentence [sound] can return that does not depend on a number, for checking them against the typeface. */
    val SOUND: List<String> = listOf(COLOUR, NO_COLOUR, NO_ALLOY, ALLOY_CUSTOM, CONTOUR_CUSTOM, BITE, NOISE_OFF, FALL_CUSTOM) + ALLOY + CONTOUR + FALL

    // ---- Advanced face ---------------------------------------------------------------------------------------

    private const val TL_CARRIER = "Total level: how loud this carrier is. 00 is loudest."
    private const val TL_MODULATOR = "Total level: how hard this operator bends the one it feeds. 00 is strongest."

    /** What Advanced setting [row] does. [carrier]: whether the Expert grid's operator is heard. */
    fun row(row: Row, carrier: Boolean): String = if (row == Row.OP_TL) (if (carrier) TL_CARRIER else TL_MODULATOR) else ROWS.getValue(row)

    private val ROWS: Map<Row, String> = mapOf(
        Row.SLOT to SLOT,
        Row.NAME to NAME,
        Row.LISTEN to LISTEN,
        Row.PAGE to PAGE,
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
        Row.RAW_ALGORITHM to "The algorithm as the chip stores it, 0 to 7.",
        Row.RAW_FEEDBACK to "Operator 1's feedback as the chip stores it, 0 to 7.",
        Row.PMS to "Pitch sensitivity: how far the song's LFO bends the pitch.",
        Row.AMS to "Level sensitivity: how far the song's LFO moves operators with AM on.",
        Row.OP_DT1 to "Fine detune: nudges this operator off pitch for a thicker sound.",
        Row.OP_MUL to "This operator's pitch as a multiple of the note. 0 is half.",
        Row.OP_TL to TL_CARRIER,
        Row.OP_KS to "Key scaling: higher notes get faster envelopes.",
        Row.OP_AR to "Attack rate: how fast the level rises. 1F is instant.",
        Row.OP_AM to "Lets the song's LFO move this operator's level, by the sound's AMS.",
        Row.OP_D1R to "First decay rate: how fast the level falls to D1L.",
        Row.OP_DT2 to "Coarse detune: 1.41, 1.57 or 1.73 times the pitch, for bells and metal.",
        Row.OP_D2R to "Second decay rate: how fast a held note keeps fading. 00 holds.",
        Row.OP_D1L to "First decay level: where the first decay hands over to the second.",
        Row.OP_RR to "Release rate: how fast the level falls after the note ends.",
        Row.DRUM_PRESET to "Drum and noise starting sounds. Choosing one replaces this sound.",
        Row.NOISE to "Operator 4 plays the chip's one noise source instead of a sine. FM 8 only.",
        Row.NOISE_FREQ to "The pitch of the noise: 0 is lowest, 31 highest.",
        Row.SWEEP_START to "Where each note's pitch starts, in semitones from the note.",
        Row.SWEEP_END to "Where the pitch sweep ends, in semitones from the note.",
        Row.SWEEP_SPEED to "How fast the pitch moves, in sixteenths of a semitone a tick. 0 is off.",
    )

    /** Every sentence [row] can return. */
    val ALL_ROWS: List<String> = ROWS.values + TL_MODULATOR + listOf(MODE, SLOT_EMPTY, LISTEN_NOISE)
}
