package org.thortracker.system.ym2612

import org.thortracker.system.nes.NesEnvelopeKind
import org.thortracker.system.panel.EnvelopeContour
import org.thortracker.system.ym2612.YmInstrumentView.Kind
import org.thortracker.system.ym2612.YmInstrumentView.Row

/**
 * Every sentence the Mega Drive Sound screen's description line can show, in one place: what the focused control is
 * for, in plain words and sentence case, short enough for two lines on the smallest canvas. The numbers a control
 * stands at are on the screen beside it; these say what turning it does. A sentence that names a button takes the
 * button's label from the caller, so it follows the key map.
 */
internal object YmCartWords {
    const val MODE = "Two faces of one sound: Sound for musical choices, Advanced for every setting."
    const val NAME = "The sound's name, up to 16 letters."
    const val SLOT = "The 64 sound slots. FM voices, PSG sounds and PCM kits share them."
    const val SLOT_EMPTY = "This slot is empty: notes naming it are refused until it holds a sound."
    const val LANE = "The channel Listen plays on. It changes nothing in the sound or the song."

    // ---- Sound face: an FM voice -----------------------------------------------------------------------------

    private const val BRIGHTNESS = "How hard the modulators drive the carriers: dull to bright. Not loudness."
    private const val NO_BRIGHTNESS = "Four sines have no modulators, so there is nothing to brighten."
    private const val STRUCTURE = "How the four operators connect: all eight routings, the levels kept in balance."
    private val HARMONICS = arrayOf(
        "Round: every modulator at the note's own pitch.",
        "Hollow: the modulators an octave up, twice the note's pitch.",
        "Reedy: the modulators at three times the note's pitch.",
        "Metal: the modulators at five times the note's pitch.",
        "Glass: the modulators at seven times the note's pitch.",
    )
    private const val HARMONICS_CUSTOM = "The modulators have multipliers of their own, set on the Advanced pages."
    private const val NO_HARMONICS = "Four sines have no modulators, so there are no harmonics to choose."
    private const val EDGE = "Operator 1 feeding itself: 0 is pure, 7 bites. It works on four sines too."
    private val CONTOUR = arrayOf(
        "Pluck: the carriers start at once, fall quickly and keep fading.",
        "Held: the carriers start at once and stay at full level until the note ends.",
        "Bloom: the carriers swell in and stay at full level.",
        "Short: the carriers start at once and die away fast, even while held.",
    )
    private const val CONTOUR_CUSTOM = "The carriers have an envelope of their own, set on the Advanced pages."
    private const val CONTOUR_SSG = "The carriers use SSG-EG shapes, which no contour describes: see Advanced."

    /** What Sound control [control] of the FM voice [ins] is doing now. */
    fun fm(ins: YmFmInstrument, control: YmSoundControl): String {
        val on = YmSoundMacros.enabled(control, ins)
        val value = YmSoundMacros.value(control, ins)
        return when (control) {
            YmSoundControl.BRIGHTNESS -> if (on) BRIGHTNESS else NO_BRIGHTNESS
            YmSoundControl.STRUCTURE -> STRUCTURE
            YmSoundControl.HARMONICS -> if (!on) NO_HARMONICS else if (value == null) HARMONICS_CUSTOM else HARMONICS[value]
            YmSoundControl.EDGE -> EDGE
            YmSoundControl.CONTOUR -> if (!on) CONTOUR_SSG else if (value == null) CONTOUR_CUSTOM else CONTOUR[value]
        }
    }

    val FM: List<String> = listOf(BRIGHTNESS, NO_BRIGHTNESS, STRUCTURE, HARMONICS_CUSTOM, NO_HARMONICS, EDGE, CONTOUR_CUSTOM, CONTOUR_SSG) + HARMONICS + CONTOUR

    // ---- Sound face: a PSG sound -----------------------------------------------------------------------------

    private val PSG_CONTOUR = arrayOf(
        "Held: full level until the note ends.",
        "Pluck: starts at full level and falls to silence over the Time beside it.",
        "Swell: rises to full level over the Time beside it and holds.",
    )
    private const val PSG_CONTOUR_CUSTOM = "A volume program of its own, drawn on the Advanced Volume page."
    private const val PSG_TIME = "How long the pluck or swell takes, in ticks: 60 a second, 50 on PAL."
    private const val PSG_NO_TIME = "Time needs a Pluck or a Swell: a held or custom contour has none."
    private val PSG_BEND = arrayOf(
        "Still: notes start at their pitch.",
        "Drop: each note starts an octave up and falls to its pitch.",
        "Rise: each note starts an octave down and climbs to its pitch.",
    )
    private const val PSG_BEND_CUSTOM = "A pitch sweep of its own, set on the Advanced Noise page."
    private const val PSG_GRAIN = "The noise's colour: Metal is a periodic buzz, Air a white hiss."
    private const val PSG_CLOCK = "How fast the noise runs: three fixed rates, or Pitched, following the note."
    private const val PSG_PITCHED = "Pitched noise takes its rate from PSG 3, which is silent while it sounds."
    private const val PSG_NOT_NOISE = "This shapes the Noise channel: choose Noise under Listen to hear it."

    /** What Sound control [control] of the PSG sound [ins] is doing now; [noise] when Listen is on the Noise channel. */
    fun psg(ins: YmPsgInstrument, control: Int, noise: Boolean): String {
        val contour = EnvelopeContour.read(ins.volume)
        return when (control) {
            0 -> if (contour == null) PSG_CONTOUR_CUSTOM else PSG_CONTOUR[contour.shape.ordinal]
            1 -> if (contour == null || contour.shape == EnvelopeContour.Shape.HELD) PSG_NO_TIME else PSG_TIME
            2 -> when {
                !ins.sweep.active -> PSG_BEND[0]
                ins.sweep == YmSweep(12, 0, 24) -> PSG_BEND[1]
                ins.sweep == YmSweep(-12, 0, 24) -> PSG_BEND[2]
                else -> PSG_BEND_CUSTOM
            }
            3 -> if (noise) PSG_GRAIN else PSG_NOT_NOISE
            4 -> if (!noise) PSG_NOT_NOISE else if (ins.noise and 3 == YmPsgInstrument.PITCHED) PSG_PITCHED else PSG_CLOCK
            else -> LANE
        }
    }

    val PSG: List<String> = listOf(PSG_CONTOUR_CUSTOM, PSG_TIME, PSG_NO_TIME, PSG_BEND_CUSTOM, PSG_GRAIN, PSG_CLOCK, PSG_PITCHED, PSG_NOT_NOISE, LANE) + PSG_CONTOUR + PSG_BEND

    // ---- Sound face: a PCM kit -------------------------------------------------------------------------------

    private const val PCM_KEY = "The key to map and to listen to. Each key of a kit plays one recording."
    private const val PCM_RECORDING = "The recording this key plays. Only this key changes."
    private const val PCM_NO_RECORDINGS = "The song has no recordings yet: import one on the Advanced page."
    private const val PCM_TUNE = "Semitones up or down from the recording's own pitch. Its length changes too."
    private const val PCM_NO_TUNE = "This key plays nothing yet: choose a recording first."
    private const val PCM_LEVEL = "The whole kit's loudness, 2 dB a step. The recordings stay untouched."

    /** What Sound control [control] of a PCM kit is doing now: [recordings] the song has any, [mapped] the shown key plays one. */
    fun pcm(control: Int, recordings: Boolean, mapped: Boolean): String = when (control) {
        0 -> PCM_KEY
        1 -> if (recordings) PCM_RECORDING else PCM_NO_RECORDINGS
        2 -> if (mapped) PCM_TUNE else PCM_NO_TUNE
        3 -> PCM_LEVEL
        else -> LANE
    }

    val PCM: List<String> = listOf(PCM_KEY, PCM_RECORDING, PCM_NO_RECORDINGS, PCM_TUNE, PCM_NO_TUNE, PCM_LEVEL)

    // ---- Advanced face: the head rows ------------------------------------------------------------------------

    const val LISTEN = "The channel Listen plays this sound on."
    const val LISTEN_TONE = "A PSG tone. The noise settings are heard when Listen is on Noise."
    const val LISTEN_FIXED = "Noise at a fixed rate: the notes you play do not change its pitch."
    const val LISTEN_PITCHED = "Pitched noise takes PSG 3's period: PSG 3 is silent while it sounds."
    const val LISTEN_CH3_NORMAL = "FM 3 is in normal mode, so the operator pitches below are silent."
    const val LISTEN_CH3_SPECIAL = "On this page Listen plays FM 3, each operator at its own pitch."
    const val LISTEN_PCM = "Listen plays the shown key. FM 6 is silent while PCM plays."

    /** What Edit does on the Type row of a slot holding [kind] ([empty]: holding nothing); [edit] is the button. */
    fun type(kind: Kind, empty: Boolean, edit: String): String = if (empty) when (kind) {
        Kind.FM -> "Empty. $edit makes an FM voice here: the kind Listen's channel plays."
        Kind.PSG -> "Empty. $edit makes a PSG sound here: the kind Listen's channel plays."
        Kind.PCM -> "Empty. $edit makes a PCM kit here: the kind Listen's channel plays."
    } else when (kind) {
        Kind.FM -> "An FM voice, for FM 1-6. $edit makes the slot a PSG sound instead."
        Kind.PSG -> "A PSG sound, for PSG 1-3 and Noise. $edit makes the slot a PCM kit instead."
        Kind.PCM -> "A PCM kit, for PCM 1-3. $edit makes the slot an FM voice instead."
    }

    fun page(kind: Kind): String = when (kind) {
        Kind.FM -> "Curated controls, Expert registers, FM 3's operator pitches, the drum sweep."
        Kind.PSG -> "Volume, arpeggio and pitch programs, a value a tick; noise and the sweep."
        Kind.PCM -> "A kit has one page: its level, its keys and the song's samples."
    }

    // ---- Advanced face: the settings -------------------------------------------------------------------------

    private const val TL_CARRIER = "Total level: how loud this carrier is. 00 is loudest."
    private const val TL_MODULATOR = "Total level: how hard this operator bends the one it feeds. 00 is strongest."
    private const val LFO_OFF = "The song's LFO is off, so this is silent: see the Song view, or Lxx."
    private const val EMPTY = "This slot is empty. Changing any setting makes a sound here."

    private val ENVELOPE = arrayOf(
        "Level 0 to 15, one step a tick, 2 dB a step. Empty plays at 15.",
        "Semitones added to the note, one step a tick. On Noise only when pitched.",
        "Sixteenths of a semitone, one step a tick: from the note, or adding up.",
    )

    /** What the steps of envelope [kind] are. */
    fun envelope(kind: NesEnvelopeKind): String = ENVELOPE[if (kind == NesEnvelopeKind.ARPEGGIO) 1 else if (kind == NesEnvelopeKind.PITCH) 2 else 0]

    private val ROWS: Map<Row, String> = mapOf(
        Row.SLOT to SLOT,
        Row.NAME to NAME,
        Row.LISTEN to LISTEN,
        Row.PRESET to "Starting sounds. Choosing one replaces this sound.",
        Row.ALGORITHM to "How the four operators connect. Modulators colour the carriers you hear.",
        Row.RATIO to "Each operator's pitch as a multiple of the note, with its detune.",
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
        Row.SSG to "The YM2612's repeating envelope shapes, on the tone or on the volume.",
        Row.RAW_ALGORITHM to "The algorithm as the chip stores it, 0 to 7.",
        Row.RAW_FEEDBACK to "Operator 1's feedback as the chip stores it, 0 to 7.",
        Row.AMS to "Level sensitivity: how far the song's LFO moves operators with AM on.",
        Row.FMS to "Pitch sensitivity: how far the song's LFO bends the pitch.",
        Row.OP_DT to "Detune: nudges this operator off pitch for a thicker sound. 5 to 7 go down.",
        Row.OP_MUL to "This operator's pitch as a multiple of the note. 0 is half.",
        Row.OP_TL to TL_CARRIER,
        Row.OP_KS to "Key scaling: higher notes get faster envelopes.",
        Row.OP_AR to "Attack rate: how fast the level rises. 1F is instant.",
        Row.OP_AM to "Lets the song's LFO move this operator's level, by the sound's AMS.",
        Row.OP_D1R to "First decay rate: how fast the level falls to SL.",
        Row.OP_D2R to "Second decay rate: how fast a held note keeps fading. 00 holds.",
        Row.OP_SL to "Sustain level: where the first decay hands over to the second.",
        Row.OP_RR to "Release rate: how fast the level falls after the note ends.",
        Row.OP_SSG to "SSG-EG: the envelope repeats, bounces or holds. 8 to F pick the shape.",
        Row.FM3_MODE to "The song's FM 3 mode. Special plays each operator of FM 3 at its own pitch.",
        Row.CH3_SEMI to "This operator's pitch on FM 3 in special mode, in semitones from the note.",
        Row.CH3_FINE to "Its fine pitch on FM 3 in special mode, in sixty-fourths of a semitone.",
        Row.DRUM_PRESET to "Drum starting sounds. Choosing one replaces this sound.",
        Row.SWEEP_START to "Where each note's pitch starts, in semitones from the note.",
        Row.SWEEP_END to "Where the pitch sweep ends, in semitones from the note.",
        Row.SWEEP_SPEED to "How fast the pitch moves, in sixteenths of a semitone a tick. 0 is off.",
        Row.LENGTH to "The number of steps. One step plays each tick.",
        Row.LOOP to "Where a held note goes back to. Off holds the last step.",
        Row.ENV_RELEASE to "Where a released note carries on. Without one, OFF stops the note.",
        Row.MODE to "Absolute: an offset from the note. Relative: each step adds to the last.",
        Row.NOISE_TYPE to "White is a hiss for snares and hats; periodic is a tonal buzz.",
        Row.NOISE_RATE to "A fixed rate ignores the note. Pitched follows it and silences PSG 3.",
        Row.PCM_LEVEL to "The kit's loudness, 0 to 15, 2 dB a step. It is baked into the kit's sounds.",
        Row.PCM_PITCH to "Semitones up or down from the sample's own rate. Its length changes too.",
        Row.PCM_NAME to "The sample's name, up to 16 letters.",
    )

    /**
     * What Advanced setting [row] does. [carrier]: whether the grid's operator is heard. [lfoOff]: the song's LFO is
     * off. [edit], [editLr] and [clear] are the buttons the sentence names.
     */
    fun row(row: Row, carrier: Boolean, lfoOff: Boolean, edit: String, editLr: String, clear: String): String = when (row) {
        Row.OP_TL -> if (carrier) TL_CARRIER else TL_MODULATOR
        Row.VIBRATO, Row.TREMOLO, Row.AMS, Row.FMS -> if (lfoOff) LFO_OFF else ROWS.getValue(row)
        Row.PCM_KEY -> "The key these rows map and Listen plays. $editLr jumps between mapped keys."
        Row.PCM_SAMPLE -> "The sample this key plays, or none. $edit maps the one chosen in the list."
        Row.PCM_SPREAD -> "$edit maps this sample an octave either way, a semitone a key."
        Row.PCM_SAMPLES -> "The song's samples. $edit maps one to the key; $clear deletes it and its keys."
        Row.PCM_ADD -> "$edit imports a .wav file as a new sample and maps it to the shown key."
        else -> ROWS[row] ?: ""
    }

    /** The sentence for a setting of an empty slot. */
    const val EMPTY_SETTING = EMPTY

    /** Every sentence that does not depend on a button's name, for checking them against the typeface. */
    val FIXED: List<String> = ROWS.values + ENVELOPE + listOf(
        MODE, SLOT_EMPTY, LANE, TL_MODULATOR, LFO_OFF, EMPTY, LISTEN_TONE, LISTEN_FIXED, LISTEN_PITCHED, LISTEN_CH3_NORMAL,
        LISTEN_CH3_SPECIAL, LISTEN_PCM,
    ) + FM + PSG + PCM
}
