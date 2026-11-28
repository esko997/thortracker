package org.thortracker.system.opl3

import org.thortracker.system.opl3.Opl3InstrumentView.Row

/**
 * Every sentence the OPL3 Sound screen's description line can show, in one place: what the focused control is for,
 * in plain words and sentence case, short enough for two lines on the smallest canvas. The numbers a control stands
 * at are on the screen beside it; these say what turning it does.
 */
internal object Opl3CartWords {
    const val MODE = "Two faces of one sound: Sound for the organ stops, Advanced for every register."
    const val SLOT = "The 64 sound slots. Notes you enter play the chosen slot."
    const val SLOT_EMPTY = "This slot is empty: notes naming it are refused until it holds a sound."
    const val NAME = "The sound's name, up to 16 letters."
    const val LISTEN = "The channel Listen plays this sound on."
    const val LISTEN_FOUR = "Four-operator sounds play on FM 1 to 6 only, so Listen plays this one on FM 1."
    const val PAGE = "Pages: the curated Sound, every register on Expert, the Drum sweep, Kxx Chords."

    // ---- Sound face ------------------------------------------------------------------------------------------

    private val VOICING = arrayOf(
        "Serial: operator 1 bends operator 2, the classic two-operator FM voice.",
        "Blend: two operators heard side by side, like two pipes of an organ.",
        "Chain: four operators in a row, each bending the next. FM 1 to 6 only.",
        "Pairs: two FM pairs heard together. Four operators, FM 1 to 6 only.",
        "Reed and chain: operator 1 heard beside a chain of three. FM 1 to 6 only.",
        "Choir: operator 1, a pair and operator 4 heard together. FM 1 to 6 only.",
    )
    private const val DRAWBAR = "How far the brass stops are out: how hard the modulators bend. 0 is dull."
    private const val NO_DRAWBAR = "This voicing is additive: it has no brass stops to pull out."
    private val REED = arrayOf(
        "Round: a pure sine on the ivory stops, the softest tone.",
        "Hollow: the sine with its lower half silenced, an organ-like tone.",
        "Bright: both halves of the sine turned upward, rich in octaves.",
        "Reedy: only the rising quarters of the sine, a buzzy pulse.",
        "Double: twice the speed for half the cycle, then silence. OPL3 only.",
        "Thin: two upturned humps, then silence, a nasal tone. OPL3 only.",
        "Square: full on, then full off, hollow and loud. OPL3 only.",
        "Buzzy: a falling ramp, the brightest of the eight. OPL3 only.",
    )
    private const val REED_CUSTOM = "The ivory stops play different waveforms, set on the Expert page."
    private val CONTOUR = arrayOf(
        "Organ: full level at once, held until the key is let go.",
        "Pluck: starts at once and fades away while it is held.",
        "Bell: starts at once and rings down slowly.",
        "Swell: rises gently to full level and holds.",
    )
    private const val CONTOUR_CUSTOM = "The ivory stops have an envelope of their own, set on the Advanced pages."
    private const val RELEASE = "How long the sound rings on after the key is let go: short to long."
    private const val RELEASE_CUSTOM = "The ivory stops release at different rates, set on the Expert page."
    private val DROP = arrayOf(
        "No pitch drop: notes play at their pitch.",
        "Tap: each note starts an octave up and drops at once.",
        "Tom: each note starts two octaves up and drops.",
        "Kick: each note starts three octaves up and drops.",
    )
    private const val DROP_CUSTOM = "The pitch sweep has settings of its own, on the Drum page."

    /** What Sound control [control] of [ins] is doing now. */
    fun sound(ins: Opl3Instrument, control: Int): String {
        val value = Opl3SoundMacros.value(ins, control)
        return when (control) {
            0 -> VOICING[(value ?: 0).coerceIn(0, VOICING.size - 1)]
            1 -> if (Opl3SoundMacros.enabled(ins, 1)) DRAWBAR else NO_DRAWBAR
            2 -> if (value == null) REED_CUSTOM else REED[value.coerceIn(0, 7)]
            3 -> if (value == null) CONTOUR_CUSTOM else CONTOUR[value]
            4 -> if (value == null) RELEASE_CUSTOM else RELEASE
            else -> if (value == null) DROP_CUSTOM else DROP[value]
        }
    }

    /** Every sentence [sound] can return, for checking them against the typeface. */
    val SOUND: List<String> = listOf(DRAWBAR, NO_DRAWBAR, REED_CUSTOM, CONTOUR_CUSTOM, RELEASE, RELEASE_CUSTOM, DROP_CUSTOM) +
        VOICING + REED + CONTOUR + DROP

    // ---- Advanced face ---------------------------------------------------------------------------------------

    private const val TL_CARRIER = "Total level: how loud this carrier is. 00 is loudest."
    private const val TL_MODULATOR = "Total level: how hard this operator bends the one it feeds. 00 is strongest."
    const val SHAPE_ADD = "Add a shape: it starts as a major chord, four and seven semitones up."
    const val SHAPES_FULL = "The table is full: 64 shapes. Delete one to make room."

    /** What Advanced setting [row] does. [carrier]: whether the Expert grid's operator is heard. */
    fun row(row: Row, carrier: Boolean): String = if (row == Row.OP_TL) (if (carrier) TL_CARRIER else TL_MODULATOR) else ROWS.getValue(row)

    private val ROWS: Map<Row, String> = mapOf(
        Row.SLOT to SLOT,
        Row.NAME to NAME,
        Row.LISTEN to LISTEN,
        Row.PAGE to PAGE,
        Row.PRESET to "Starting sounds. Choosing one replaces this sound.",
        Row.ALGORITHM to "How the operators connect, two or four of them. Four play on FM 1 to 6.",
        Row.RATIO to "Each operator's pitch as a multiple of the note, operator 1 first.",
        Row.WAVES to "The operators' waveforms: the OPL3 has eight, from sine to saw.",
        Row.BRIGHTNESS to "How strongly the modulators act: 0 is dull, 63 is brightest.",
        Row.LEVEL to "How loud the carriers are: the sound's own volume.",
        Row.FEEDBACK to "Operator 1 modulating itself: 0 is pure, 7 is noisy.",
        Row.ATTACK to "How fast the level rises when a note starts. 15 is instant.",
        Row.DECAY to "How fast the level falls from full to the sustain level. 15 is fastest.",
        Row.SUSTAIN to "The level a held note settles at: 15 is full, 0 fades while held.",
        Row.RELEASE to "How fast the level falls after the note ends. 15 is fastest.",
        Row.TONE_DECAY to "How fast the brightness fades while a note sounds.",
        Row.KEY_SCALE to "Higher notes duller, or also quieter with faster envelopes.",
        Row.LFO to "The chip's vibrato and tremolo. How deep they go is a song setting.",
        Row.MODE to "Two operators on any channel, or four of them paired, on FM 1 to 6.",
        Row.CONNECTION to "The connection as stored: 0 or 1 for two operators, 0 to 3 for four.",
        Row.RAW_FEEDBACK to "Operator 1's feedback as the chip stores it, 0 to 7.",
        Row.OP_MULT to "This operator's pitch as a multiple of the note. 0 is half.",
        Row.OP_TL to TL_CARRIER,
        Row.OP_AR to "Attack rate: how fast the level rises. F is instant.",
        Row.OP_DR to "Decay rate: how fast the level falls to the sustain level.",
        Row.OP_SL to "Sustain level: where the decay stops, in 3 dB steps below full.",
        Row.OP_RR to "Release rate: how fast the level falls after the note ends.",
        Row.OP_WAVE to "The waveform: the AdLib's four shapes, and from 4 on the four the OPL3 added.",
        Row.OP_KSL to "Key scale level: higher notes quieter, by 1.5, 3 or 6 dB an octave.",
        Row.OP_AM to "Tremolo: the chip's 3.7 Hz wobble moves this operator's level.",
        Row.OP_VIB to "Vibrato: the chip's 6.1 Hz wobble bends this operator's pitch.",
        Row.OP_EGT to "Hold: stay at the sustain level until the note ends. Off fades while held.",
        Row.OP_KSR to "Key scale rate: higher notes get faster envelopes.",
        Row.DRUM_PRESET to "Drum starting sounds. Choosing one replaces this sound.",
        Row.SWEEP_START to "Where each note's pitch starts, in semitones from the note.",
        Row.SWEEP_END to "Where the pitch sweep ends, in semitones from the note.",
        Row.SWEEP_SPEED to "How fast the pitch moves, in sixteenths of a semitone a tick. 0 is off.",
        Row.SHAPES to "Kxx plays the note with shape xx's intervals. Hxy plays +x and +y.",
    )

    /** Every sentence [row] can return. */
    val ALL_ROWS: List<String> = ROWS.values + TL_MODULATOR + listOf(MODE, SLOT_EMPTY, LISTEN_FOUR, SHAPE_ADD, SHAPES_FULL)
}
