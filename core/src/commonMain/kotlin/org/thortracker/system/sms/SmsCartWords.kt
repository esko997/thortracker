package org.thortracker.system.sms

import org.thortracker.system.nes.NesEnvelope
import org.thortracker.system.nes.NesEnvelopeKind
import org.thortracker.system.sms.SmsInstrumentView.Page
import org.thortracker.system.sms.SmsInstrumentView.Row

/**
 * Every sentence the Master System Sound screen's description line can show, and the short capitals its lists, tabs
 * and display use, in one place. The wording is the editor's own ([SmsSoundControl.hint], the notes and summaries of
 * [SmsInstrumentPainter], [SmsInstrumentView.typeText] and its help), shortened to two lines of the smallest canvas;
 * nothing here says more than the original does.
 */
internal object SmsCartWords {
    const val MODE = "Two faces of one sound: Sound for musical choices, Advanced for everything."
    const val NAME = "The sound's name, up to ${SmsInstrumentView.NAME_MAX} letters."

    /** The setting rows' labels in capitals, by [Row]; the two shared drum pitches name both drums. */
    val ROW = Array(Row.entries.size) {
        when (Row.entries[it]) {
            Row.KIT_SNARE -> "SNARE + HAT"
            Row.KIT_TOM -> "TOM + CYMBAL"
            else -> Row.entries[it].label.uppercase()
        }
    }

    /** The Sound face's controls in capitals, by [SmsSoundControl]. */
    val CONTROL = Array(SmsSoundControl.entries.size) { SmsSoundControl.entries[it].label.uppercase() }

    /** Undo labels of the Sound face's controls, as the original screen words them. */
    val EDIT = Array(SmsSoundControl.entries.size) { "Set ${SmsSoundControl.entries[it].label}" }

    /** A control whose setting is none of its choices, and the controls a sound cannot use as it is. */
    const val CUSTOM = "CUSTOM"
    const val ROM_VOICE = "ROM VOICE"
    const val BY_NOTES = "BY THE NOTES"
    const val PITCH_IN_USE = "PITCH IN USE"

    /** The same, short enough for a narrow control. */
    const val ROM = "ROM"
    const val BY_NOTES_SHORT = "BY NOTES"
    const val NOTES = "NOTES"
    const val FIXED = "FIXED"
    const val IN_USE = "IN USE"
    val GRAIN_SHORT = arrayOf("TONE", "PERIODIC", "WHITE", "SQ3 PERI", "SQ3 WHITE")


    /** The steps title of the extra envelope a sound cannot have while the other one has steps. */
    const val EMPTY_NOISE_FIRST = "EMPTY THE NOISE ENVELOPE FIRST"
    const val EMPTY_PITCH_FIRST = "EMPTY THE PITCH ENVELOPE FIRST"

    /** The built-in voices in capitals (0 is the custom voice), and short enough for a narrow control. */
    val PATCH = Array(16) { OpllPatch.PATCH_NAMES[it].uppercase() }
    val PATCH_SHORT = arrayOf(
        "CUSTOM", "VIOLIN", "GUITAR", "PIANO", "FLUTE", "CLARINET", "OBOE", "TRUMPET", "ORGAN", "HORN", "SYNTH",
        "HARPSI", "VIBES", "SYN BASS", "AC BASS", "E GUITAR",
    )

    /** The pages in capitals, and cut down for a narrow row of tabs. */
    val PAGE = Array(Page.entries.size) { Page.entries[it].label.uppercase() }
    val PAGE_SHORT = arrayOf("VOL", "ARP", "PITCH", "NOISE", "VOICE", "KIT")

    /** What an envelope page's steps are, for the display's strip. */
    val ENVELOPE = arrayOf("VOLUME ENVELOPE", "ARPEGGIO ENVELOPE", "PITCH ENVELOPE", "NOISE MODE ENVELOPE")

    /** The noise mode of one step, as the scale and the steps name it. */
    val NOISE_MODE = arrayOf("PERI", "WHITE", "P·SQ3", "W·SQ3")
    val NOISE_LONG = arrayOf("PERIODIC", "WHITE", "PERIODIC, PITCHED BY SQUARE 3", "WHITE, PITCHED BY SQUARE 3")

    /** The five rhythm drums in channel order, and the three pitch registers they play from. */
    val DRUM = Array(SmsLayout.DRUM_NAMES.size) { SmsLayout.DRUM_NAMES[it].uppercase() }

    /** Which kind of sound a slot holds, long and short. */
    val KIND = arrayOf("PSG SOUND", "FM VOICE", "DRUM KIT")
    val KIND_SHORT = arrayOf("PSG", "FM", "KIT")

    // ---- cautions: what the amber plates say, longest wording first ------------------------------------------------

    val LENT = arrayOf("LENT: ITS PITCH CLOCKS THE NOISE", "LENT TO THE NOISE", "LENT")
    val USES_SQUARE_3 = arrayOf("USES UP SQUARE 3: ITS PITCH CLOCKS THE NOISE", "USES UP SQUARE 3", "SQUARE 3")
    val EXTRA_TAKEN_BY_NOISE = arrayOf("ONE EXTRA ENVELOPE: THE NOISE ENVELOPE HAS IT", "NOISE HAS THE EXTRA ENVELOPE", "TAKEN BY NOISE")
    val EXTRA_TAKEN_BY_PITCH = arrayOf("ONE EXTRA ENVELOPE: THE PITCH ENVELOPE HAS IT", "PITCH HAS THE EXTRA ENVELOPE", "TAKEN BY PITCH")
    val SHARED_PITCH = arrayOf("TWO DRUMS, ONE PITCH", "ONE PITCH", "")

    // ---- the Sound face --------------------------------------------------------------------------------------------

    private const val ROM_CONTROL = "A ROM voice cannot be shaped: choose Custom under Voice first."
    private const val KIT_CONTROL = "Stored, but the drum notes set the pitch now: choose Fixed under Tuning."

    /** What a Sound control is doing to [ins]. */
    fun control(c: SmsSoundControl, ins: SmsInstrument): String = when (c) {
        SmsSoundControl.TOUCH -> "The volume's shape: held, pluck or swell. A custom envelope stays until replaced."
        SmsSoundControl.CHORD -> "A looping arpeggio above the played note, which is its root."
        SmsSoundControl.GRAIN -> when {
            !SmsSoundMacros.enabled(c, ins) -> "Unavailable: the pitch envelope has this sound's one extra envelope."
            usesSquare3(ins) -> "Pitched noise borrows Square 3's pitch: Square 3 cannot play notes meanwhile."
            else -> "The noise recipe. Pitched noise borrows Square 3, which then plays no notes."
        }
        SmsSoundControl.VOICE -> if (ins is SmsFmInstrument && ins.isCustom) "The chip's one custom voice: every FM channel plays the last one loaded."
            else "Voices 1 to 15 are in the chip's ROM and cannot be changed. 0 is Custom."
        SmsSoundControl.BRIGHTNESS -> if (!SmsSoundMacros.enabled(c, ins)) ROM_CONTROL else "How hard the modulator drives the carrier: dull to bright. Not loudness."
        SmsSoundControl.HARMONICS -> if (!SmsSoundMacros.enabled(c, ins)) ROM_CONTROL else "The modulator's pitch as a multiple of the note: round to glassy."
        SmsSoundControl.EDGE -> if (!SmsSoundMacros.enabled(c, ins)) ROM_CONTROL else "The modulator fed back into itself: 0 is pure, 7 is harsh."
        SmsSoundControl.CONTOUR -> if (!SmsSoundMacros.enabled(c, ins)) ROM_CONTROL else "The carrier's envelope alone: the modulator keeps its own."
        SmsSoundControl.TRACKING -> "One mode for all five drums: pitched by their notes, or the kit's fixed pitches."
        SmsSoundControl.KICK -> if (!SmsSoundMacros.enabled(c, ins)) KIT_CONTROL else "The bass drum's fixed pitch. It has a pitch register of its own."
        SmsSoundControl.SNARE -> if (!SmsSoundMacros.enabled(c, ins)) KIT_CONTROL else "The snare and the hi-hat share this one pitch register."
        SmsSoundControl.TOM -> if (!SmsSoundMacros.enabled(c, ins)) KIT_CONTROL else "The tom and the cymbal share this one pitch register."
    }

    /** Every sentence [control] can return, for checking that each one can be set and fits. */
    val ALL_CONTROLS: List<String> = run {
        val custom = SmsFmInstrument(patch = 0)
        val rom = SmsFmInstrument(patch = 3)
        val sounds = listOf(
            SmsPsgInstrument(), SmsPsgInstrument(pitch = NesEnvelope(listOf(1))), SmsPsgInstrument(noise = NesEnvelope(listOf(3))),
            custom, rom, SmsDrumKit(fixed = true), SmsDrumKit(fixed = false),
        )
        sounds.flatMap { s -> SmsSoundMacros.controls(s.kind).map { control(it, s) } }.distinct()
    }

    /** True when [ins] is a noise sound whose mode takes Square 3's pitch on any step. */
    fun usesSquare3(ins: SmsInstrument?): Boolean {
        if (ins !is SmsPsgInstrument) return false
        val values = ins.noise.values
        for (i in values.indices) if (values[i] >= 2) return true
        return false
    }

    // ---- the Advanced face -----------------------------------------------------------------------------------------

    fun emptySlot(edit: String): String = "An empty slot. $edit on the slot or on any setting makes a sound here."

    fun slot(edit: String): String = "One of 64 slots. $edit picks it for note entry; emptying it refuses its notes."

    const val LISTEN_NOISE = "Noise: the note picks a fixed rate (C, C#, D to B) or sets Square 3's pitch."
    const val LISTEN_TONE = "A tone channel. A noise envelope would make this a sound for Noise."
    const val LISTEN_KIT = "Each drum has its channel. The kit's pitches apply to all five drums."
    const val LISTEN_CUSTOM = "One custom voice for all the FM channels: they play the last one loaded."
    const val LISTEN_FM = "The channel Listen plays on. Every FM channel can play any built-in voice."
    const val LISTEN_EMPTY = "The channel Listen plays on. Its kind is the kind of sound made here."

    const val TYPE_ONLY = "A PSG sound plays on Square 1-3 and Noise. This system has no other kind."
    val TYPE = arrayOf(
        "A PSG sound for Square 1-3 and Noise. Switching kind starts a new sound.",
        "An FM voice for the FM channels. Switching kind starts a new sound.",
        "A drum kit for the rhythm channels. Switching kind starts a new sound.",
    )

    val PAGES = arrayOf(
        "Volume, arpeggio, and the one extra envelope: pitch or noise, not both.",
        "The voice and its registers, then its volume and arpeggio envelopes.",
        "A drum kit is one page: its pitch mode and its three pitches.",
    )

    const val PRESET = "A starting sound of this kind. It replaces everything the slot holds."

    const val PATCH_ROM = "Voices 1 to 15 are in the chip's ROM: fixed registers. 0 is the custom voice."
    const val PATCH_CUSTOM = "The chip's one custom voice. Every FM channel plays the last one loaded."

    /** What a register is, short enough to be followed by [ROM_SUFFIX]. */
    private val REGISTER = mapOf(
        Row.LEVEL to "Modulator level: 0 is brightest.",
        Row.FEEDBACK to "Modulator feedback: 0 pure, 7 harsh.",
        Row.OP_MULT to "Frequency multiple, from a half to 15.",
        Row.OP_AM to "Tremolo from the chip's 3.7 Hz wobble.",
        Row.OP_VIB to "Vibrato from the chip's 6.4 Hz wobble.",
        Row.OP_EG to "Sustained holds; percussive keeps fading.",
        Row.OP_KSR to "Faster envelopes on higher notes.",
        Row.OP_KSL to "Quieter higher notes, per octave.",
        Row.OP_WAVE to "Sine, or half sine: no lower half.",
        Row.OP_AR to "Attack rate: 0 never, F instant.",
        Row.OP_DR to "Decay rate, from full down to SL.",
        Row.OP_SL to "Sustain level, in 3 dB steps down.",
        Row.OP_RR to "Release rate after OFF.",
    )
    private const val ROM_SUFFIX = " ROM voice: an edit copies it to Custom."
    private val REGISTER_CUSTOM = Array(Row.entries.size) { REGISTER[Row.entries[it]] ?: "" }
    private val REGISTER_ROM = Array(Row.entries.size) { REGISTER[Row.entries[it]]?.let { text -> text + ROM_SUFFIX } ?: "" }

    /** A register of the voice: what it is, and for a built-in voice what editing it does. */
    fun register(row: Row, custom: Boolean): String = (if (custom) REGISTER_CUSTOM else REGISTER_ROM)[row.ordinal]

    const val LENGTH_VOLUME = "One step a tick. An empty volume envelope plays at full level."
    const val LENGTH_OTHER = "One step a tick. An empty envelope is not used."
    const val LOOP = "The step the envelope repeats from while held. Off holds the last value."
    const val RELEASE_SET = "After OFF the loop runs out, then the steps from here play."
    const val RELEASE_NONE = "None: OFF stops the note."
    const val RELEASE_NEEDS_LOOP = "None: OFF stops the note. A release needs a loop first."

    const val EXTRA_NOISE_FIRST = "A sound has one extra envelope: empty the noise envelope first."
    const val EXTRA_PITCH_FIRST = "A sound has one extra envelope: empty the pitch envelope first."

    /** What the steps of envelope [kind] are; [blocked] when the sound's one extra envelope is the other one. */
    fun steps(kind: NesEnvelopeKind, blocked: Boolean): String = when (kind) {
        NesEnvelopeKind.VOLUME -> "Level 0 to 15 per tick. After OFF the loop runs out into the release part."
        NesEnvelopeKind.ARPEGGIO -> "Semitones added to the note, tick by tick."
        NesEnvelopeKind.PITCH -> if (blocked) EXTRA_NOISE_FIRST else "Pitch per tick in 1/128 semitones, up to half a semitone either way."
        else -> if (blocked) EXTRA_PITCH_FIRST else "Per tick: 0 periodic, 1 white; 2 and 3 the same, pitched by Square 3."
    }

    const val KIT_FIXED = "Fixed: the kit sets the three pitches when a drum channel loads it."
    const val KIT_NOTES = "Pitched by the notes: each drum note sets its channel's pitch."
    const val KIT_UNUSED = "Stored, but unused while the drum notes set the pitches."
    const val KIT_KICK = "The bass drum's pitch. It has a pitch register of its own."
    const val KIT_SNARE = "The snare and the hi-hat share this one pitch register."
    const val KIT_TOM = "The tom and the cymbal share this one pitch register."

    /** Every fixed sentence of the Advanced face, for checking that each one can be set and fits. */
    val ALL_ROWS: List<String> = listOf(
        MODE, NAME, LISTEN_NOISE, LISTEN_TONE, LISTEN_KIT, LISTEN_CUSTOM, LISTEN_FM, LISTEN_EMPTY, TYPE_ONLY, PRESET, PATCH_ROM, PATCH_CUSTOM,
        LENGTH_VOLUME, LENGTH_OTHER, LOOP, RELEASE_SET, RELEASE_NONE, RELEASE_NEEDS_LOOP, EXTRA_NOISE_FIRST, EXTRA_PITCH_FIRST,
        KIT_FIXED, KIT_NOTES, KIT_UNUSED, KIT_KICK, KIT_SNARE, KIT_TOM,
    ) + TYPE + PAGES + REGISTER_CUSTOM.filter { it.isNotEmpty() } + REGISTER_ROM.filter { it.isNotEmpty() } +
        listOf(NesEnvelopeKind.VOLUME, NesEnvelopeKind.ARPEGGIO, NesEnvelopeKind.PITCH, NesEnvelopeKind.DUTY).flatMap { listOf(steps(it, false), steps(it, true)) }
}
