package org.thortracker.system.nes

import org.thortracker.editor.ViewState
import org.thortracker.model.Song
import org.thortracker.system.nes.NesInstrumentView.Row

/**
 * What the NES sound editor says in the Cartridge look: the capitals of its labels and values, and the sentences of
 * its description line. The sentences are the classic editor's own wording ([NesInstrumentView], [NesSoundControl]),
 * which that editor writes beside each setting; here a setting's row holds its value in a few capitals and the
 * sentence stands in the description line while the cursor is on it. Everything here builds strings, so painters
 * ask only when what they show changes.
 */
internal object NesCartWords {
    val DUTY = arrayOf("12.5%", "25%", "50%", "75%")

    private val CONTROLS = NesSoundControl.entries

    /** A musical control's name in capitals, and a shorter one for a narrow cell. */
    val CONTROL = Array(CONTROLS.size) { CONTROLS[it].label.uppercase() }
    val CONTROL_SHORT = Array(CONTROLS.size) {
        when (CONTROLS[it]) {
            NesSoundControl.TRANSPOSE -> "REGISTER"
            NesSoundControl.SPEED -> "SPEED"
            NesSoundControl.NOISE_COLOR -> "NOISE"
            NesSoundControl.ENVELOPE -> "ENV"
            NesSoundControl.BRIGHTNESS, NesSoundControl.FM_BRIGHTNESS -> "BRIGHT"
            NesSoundControl.HARMONICS, NesSoundControl.FM_HARMONICS -> "HARMON"
            NesSoundControl.FM_STRUCTURE -> "STRUCT"
            NesSoundControl.START -> "START"
            NesSoundControl.HIT -> "LEVEL"
            else -> CONTROLS[it].label.uppercase()
        }
    }

    /** What a control does, as a sentence. */
    val HINT = Array(CONTROLS.size) { sentence(CONTROLS[it].hint) }

    const val MODE = "Sound: musical controls for the channel you hear. Advanced: every value."

    /** The slot strip on the Sound face, as Advanced's Slot row says it; [edit] selects the sound. It builds a string. */
    fun slot(slot: Int, edit: String): String =
        "Sound ${org.thortracker.editor.EditorSession.hex2(slot)} of the bank every channel shares. $edit selects it for entry."

    /** Two letters for each 2A03 channel, for the Voice control's chips. */
    val APU_CHANNEL = arrayOf("P1", "P2", "TR", "NO", "DM")

    /** A control's choice in capitals, as short as it can be said. */
    fun value(c: NesSoundControl, song: Song, st: ViewState, value: Int): String = when (c) {
        NesSoundControl.CHARACTER -> DUTY[value.coerceIn(0, 3)]
        NesSoundControl.TRANSPOSE -> signed(value - 24) + " ST"
        NesSoundControl.TUNE -> signed(value - 48) + " ST"
        NesSoundControl.GATE -> if (value == 0) "HELD" else "${4 shl value} FRAMES"
        NesSoundControl.MIX -> when (value) { 0 -> "TONE"; 1 -> "NOISE"; 2 -> "BOTH"; else -> "LEVEL" }
        NesSoundControl.WAVE, NesSoundControl.MOTION -> when (value) { 0 -> "SINE"; 1 -> "TRIANGLE"; 2 -> "SAW"; else -> "SQUARE" }
        NesSoundControl.PRESET -> if (value == 0) "CUSTOM" else Vrc7Presets.NAMES[value].uppercase()
        NesSoundControl.RATE -> "${value.toString(16).uppercase()} ${NesSampleMenu.rateText(value).removeSuffix(" kHz")}K"
        NesSoundControl.START -> if (value == 0) "SAMPLE'S" else "${(value - 1) * 2}"
        NesSoundControl.LOOP -> if (value == 0) "ONCE" else "LOOPS"
        else -> NesSoundFace.label(c, song, st, value).uppercase()
    }

    /** A channel's name where the whole of it has no room: "5B SQ 1", "VRC6 PL 2". */
    fun channelShort(name: String): String = name.uppercase().replace("SQUARE", "SQ").replace("PULSE", "PL").replace("TRIANGLE", "TRI")

    /** Why a control does nothing as the sound stands. */
    fun unavailable(c: NesSoundControl): String = when (c) {
        NesSoundControl.SPEED -> "AUTO"
        NesSoundControl.CONTOUR -> "HW ENV"
        NesSoundControl.FM_CONTOUR -> "SSG-EG"
        NesSoundControl.FM_BRIGHTNESS, NesSoundControl.FM_HARMONICS -> "NO MODULATORS"
        else -> "NO SAMPLE"
    }

    fun signed(v: Int): String = if (v > 0) "+$v" else v.toString()

    /** [text] as a sentence: a capital first, a full stop last. */
    fun sentence(text: String): String {
        // The classic wording draws an envelope shape with a macron; the Cartridge typeface has the overline.
        val t = text.trim().replace('¯', '‾')
        if (t.isEmpty()) return t
        val head = t.replaceFirstChar { it.uppercase() }
        return if (head.last() == '.' || head.last() == '…' || head.last() == '!' || head.last() == '?') head else "$head."
    }

    // ---- the Advanced face --------------------------------------------------------------------------------------

    private val ROWS = Row.entries

    /** A row's label in capitals. */
    val ROW = Array(ROWS.size) { label(ROWS[it]) }

    private fun label(row: Row): String = when (row) {
        Row.SLOT -> "SLOT"
        Row.NAME -> "NAME"
        Row.CHIP -> "CHIP"
        Row.SAW -> "SAW VOLUME"
        Row.LISTEN -> "LISTEN ON"
        Row.ENVELOPE -> "PAGE"
        Row.LENGTH -> "LENGTH"
        Row.LOOP, Row.SAMPLE_LOOP, Row.PCM_LOOP, Row.WAVE_LOOP -> "LOOP"
        Row.RELEASE, Row.WAVE_RELEASE, Row.SUSTAIN_RELEASE -> "RELEASE"
        Row.MODE -> "MODE"
        Row.STEPS -> "STEPS"
        Row.KEY, Row.PCM_KEY -> "KEY"
        Row.SAMPLE, Row.PCM_SAMPLE -> "SAMPLE"
        Row.PITCH, Row.PCM_PITCH -> "PITCH"
        Row.LEVEL -> "LEVEL"
        Row.SAMPLES, Row.PCM_SAMPLES -> "SAMPLES"
        Row.SAMPLE_NAME, Row.PCM_NAME -> "ITS NAME"
        Row.SAMPLE_LEVEL -> "ITS LEVEL"
        Row.PCM_LOOP_START -> "ITS LOOP"
        Row.ADD, Row.PCM_ADD -> "ADD"
        Row.PCM_SPREAD -> "SPREAD"
        Row.PATCH -> "PATCH"
        Row.SUSTAIN_STOP -> "STOP"
        Row.WAVE_PRESET, Row.MOD_PRESET -> "PRESET"
        Row.WAVE_SIZE -> "SIZE"
        Row.WAVE_POSITION -> "POSITION"
        Row.FDS_MASTER -> "MASTER"
        Row.WAVE_INDEX -> "WAVE"
        Row.WAVE_REPEAT -> "REPEAT"
        Row.WAVE_SAMPLES -> "SAMPLES"
        Row.MOD_SPEED -> "SPEED"
        Row.MOD_DEPTH -> "DEPTH"
        Row.MOD_DELAY -> "DELAY"
        Row.MOD_AUTO -> "AUTO-MOD"
        Row.MOD_NUMER -> "MULTIPLY"
        Row.MOD_DENOM -> "DIVIDE"
        Row.MOD_TABLE -> "TABLE"
        Row.ENV_SHAPE -> "SHAPE"
        Row.ENV_AUTO -> "PERIOD"
        Row.ENV_OCTAVE -> "OCTAVE"
        Row.ENV_PERIOD -> "MANUAL"
        else -> NesInstrumentView.FM_PARAMS[row]?.let { vrc7(it) } ?: NesEpsmPage.label(row).uppercase()
    }

    /** A VRC7 patch field's name, short enough for the register grid's label column. */
    fun vrc7(param: Vrc7Param): String = when (param) {
        Vrc7Param.MULT -> "MULTIPLY"
        Vrc7Param.WAVE -> "HALF SINE"
        Vrc7Param.LEVEL -> "MOD LEVEL"
        Vrc7Param.FEEDBACK -> "FEEDBACK"
        Vrc7Param.AR -> "ATTACK"
        Vrc7Param.DR -> "DECAY"
        Vrc7Param.SL -> "SUSTAIN"
        Vrc7Param.RR -> "RELEASE"
        Vrc7Param.EG -> "SUSTAINED"
        Vrc7Param.KSL -> "KEY LEVEL"
        Vrc7Param.KSR -> "KEY RATE"
        Vrc7Param.AM -> "TREMOLO"
        Vrc7Param.VIB -> "VIBRATO"
    }

    /** What a VRC7 patch field does (the classic Help's wording). */
    fun vrc7Help(param: Vrc7Param): String = when (param) {
        Vrc7Param.MULT -> "Frequency multiple of the operator: ×½, ×1 to ×15."
        Vrc7Param.WAVE -> "Half-sine: only the positive half of the sine, brighter and buzzier."
        Vrc7Param.LEVEL -> "Modulator only: how strongly it modulates the carrier, 0 strongest to 63."
        Vrc7Param.FEEDBACK -> "Modulator only: feeds its output back into itself, 0 none to 7 noisy."
        Vrc7Param.AR -> "Attack rate 0-15: 0 never rises, 15 at once."
        Vrc7Param.DR -> "Decay rate 0-15, from full level down to the sustain level."
        Vrc7Param.SL -> "Sustain level 0 (full) to 15 (-45 dB), where the decay stops."
        Vrc7Param.RR -> "Release rate 0-15 after OFF on sustained patches; percussive ones release at 7."
        Vrc7Param.EG -> "Sustained: the level holds while the note is held. Off: it keeps falling."
        Vrc7Param.KSL -> "Key scale level: higher notes get quieter by 0, 1.5, 3 or 6 dB per octave."
        Vrc7Param.KSR -> "Key scale rate: higher notes get faster envelopes."
        Vrc7Param.AM -> "Tremolo from the chip's LFO: 3.7 Hz, 4.8 dB."
        Vrc7Param.VIB -> "Vibrato from the chip's LFO: 6.4 Hz, 14 cents."
    }

    /** The name of a page of a [chip] sound: in full, for a tab with room, and in a few letters. */
    fun page(chip: NesChip, page: Int, short: Boolean): String {
        val kind = NesInstrumentView.pageKind(chip, page)
        if (kind != null) return if (!short) kind.label.uppercase() else when (kind) {
            NesEnvelopeKind.VOLUME -> "VOL"
            NesEnvelopeKind.ARPEGGIO -> "ARP"
            NesEnvelopeKind.PITCH -> "PIT"
            NesEnvelopeKind.DUTY -> "DUTY"
            NesEnvelopeKind.MIXER -> "MIX"
            NesEnvelopeKind.NOISE -> "NSE"
        }
        return when (chip) {
            NesChip.VRC7 -> if (short) "FM" else "FM PATCH"
            NesChip.N163 -> if (short) "WAVE" else "WAVES"
            NesChip.FDS -> if (page == NesInstrumentView.MOD_PAGE) (if (short) "MOD" else "MODULATION") else if (short) "WAVE" else "WAVES"
            NesChip.S5B -> if (short) "ENV" else "5B ENV"
            NesChip.EPSM -> when (page) {
                NesInstrumentView.EPSM_FM_PAGE -> "FM"
                NesInstrumentView.EPSM_EXPERT_PAGE -> if (short) "EXP" else "EXPERT"
                NesInstrumentView.EPSM_RHYTHM_PAGE -> if (short) "RHY" else "RHYTHM"
                else -> if (short) "ENV" else "SSG ENV"
            }
            else -> if (page == NesInstrumentView.PCM_PAGE) "PCM" else "DPCM"
        }
    }

    /** The classic Chip row's wording. */
    fun chip(chip: NesChip, n163: Int): String = when (chip) {
        NesChip.APU -> "2A03: Pulse 1/2, Triangle, Noise and DPCM."
        NesChip.VRC6 -> "VRC6: VRC6 Pulse 1/2 and the Saw."
        NesChip.VRC7 -> "VRC7: the six FM channels."
        NesChip.N163 -> "N163: " + (if (n163 <= 1) "N163 1" else "N163 1-$n163") + ", playing stored waves."
        NesChip.FDS -> "FDS: the Disk System's one wave channel."
        NesChip.S5B -> "5B: 5B Square 1-3."
        NesChip.EPSM -> "EPSM: SSG 1-3, FM 1-6 and six rhythm drums."
    }

    fun frames(n: Int): String = "${(n * 1000.0 / 60.0).toInt()} ms"

    /**
     * What each channel does with envelope [kind] of a [chip] sound, in the fewest words: for the description line
     * of a canvas too narrow for the classic editor's sentence ([NesInstrumentView.envelopeSummary]). Null where
     * that sentence is short already.
     */
    fun summary(kind: NesEnvelopeKind, chip: NesChip): String? = when (chip) {
        NesChip.APU -> if (kind == NesEnvelopeKind.PITCH) "Period offset per frame; relative adds up. Noise: moves the rate." else null
        NesChip.VRC6 -> if (kind == NesEnvelopeKind.VOLUME) "Pulses: level 0-15 per frame. Saw: 0-15 times the saw volume." else null
        NesChip.VRC7 -> when (kind) {
            NesEnvelopeKind.VOLUME -> "Carrier level 0-15 per frame, 3 dB a step; 0 is not silent."
            NesEnvelopeKind.PITCH -> "Frequency offset per frame, × 8 steps: + raises the pitch."
            else -> null
        }
        NesChip.S5B -> when (kind) {
            NesEnvelopeKind.VOLUME -> "Level 0-15 per frame, 3 dB a step; ignored under a hardware envelope."
            NesEnvelopeKind.MIXER -> "Per frame: tone+noise, noise, tone, or off (a constant level)."
            NesEnvelopeKind.NOISE -> "Noise period 0-31 per frame, higher is lower; the squares share it."
            else -> null
        }
        NesChip.N163 -> if (kind == NesEnvelopeKind.PITCH) "Frequency offset per frame in N163 steps: + raises the pitch." else null
        NesChip.FDS -> if (kind == NesEnvelopeKind.VOLUME) "Level 0-15 per frame, written × 2 as the gain, times master volume." else null
        NesChip.EPSM -> when (kind) {
            NesEnvelopeKind.VOLUME -> "SSG: level 0-15. FM: lowers the carriers. Rhythm: its first step."
            NesEnvelopeKind.ARPEGGIO -> "SSG and FM: semitones added per frame. Rhythm ignores it."
            NesEnvelopeKind.PITCH -> "SSG: period offset; FM: frequency steps × 8. Rhythm ignores it."
            NesEnvelopeKind.MIXER -> "SSG per frame: tone+noise, noise, tone, or off. Empty: tone."
            NesEnvelopeKind.NOISE -> "SSG noise period 0-31 per frame, higher is lower; SSG 1-3 share it."
            else -> null
        }
    }
}
