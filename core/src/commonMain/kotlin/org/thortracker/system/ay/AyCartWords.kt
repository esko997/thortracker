package org.thortracker.system.ay

import org.thortracker.model.NumberText
import org.thortracker.system.ay.AyInstrumentView.Page
import org.thortracker.system.ay.AyInstrumentView.Row
import org.thortracker.system.nes.NesEnvelope

/**
 * Every sentence the AY Sound screen's description line can show, and the short capitals its lists, chips and
 * display use, in one place. Where the editor already has the wording ([AySoundControl.hint], the row texts and
 * the envelope summaries of [AyInstrumentPainter], [AyInstrumentView.helpSections]) it is reused or shortened to
 * two lines of the smallest canvas; nothing here says more than the original does.
 */
internal object AyCartWords {
    const val MODE = "Two faces of one sound: Sound for musical choices, Advanced for every step."
    const val NAME = "The sound's name, up to 16 letters."
    const val LISTEN = "The channel Listen plays this sound on: Channel A, B or C."
    const val LISTEN_STEREO = "Listen's channel. The CPC's socket puts A left, B on both sides and C right."

    /** The Sound face's five controls, and the shorter word where a control is narrow. */
    val CONTROL = arrayOf("SOURCE", "CONTOUR", "NOISE COLOUR", "BUZZER", "BUZZER REGISTER")
    val CONTROL_SHORT = arrayOf("SOURCE", "CONTOUR", "NOISE", "BUZZER", "REGISTER")

    /** What each choice of a control is called, read from the controls themselves. */
    val CHOICE = Array(AySoundControl.entries.size) { c ->
        val control = AySoundControl.entries[c]
        Array(control.maximum + 1) { AySoundMacros.label(control, it).uppercase() }
    }

    /** A control that does not apply, as the original says it, and one whose program is none of the choices. */
    val OFF_VALUE = arrayOf("", "BUZZER OWNS LEVEL", "", "", "BUZZER IS OFF")
    val OFF_SHORT = arrayOf("", "BUZZER", "", "", "OFF")
    val CUSTOM = arrayOf("CUSTOM", "CUSTOM", "CUSTOM", "CUSTOM", "MANUAL / CUSTOM")
    val CUSTOM_SHORT = arrayOf("CUSTOM", "CUSTOM", "CUSTOM", "CUSTOM", "MANUAL")

    val PAGE = Array(AyInstrumentView.PAGES.size) { AyInstrumentView.PAGES[it].label.uppercase() }
    val PAGE_SHORT = arrayOf("SND", "VOL", "ARP", "PIT", "MIX", "NOI", "ENV")

    val CHANNEL = arrayOf("A", "B", "C")
    val SIDE = arrayOf("LEFT", "BOTH", "RIGHT")
    val ON_OFF = arrayOf("OFF", "ON")
    val AUTO = arrayOf("AUTO", "MANUAL")
    val RELATIVE = arrayOf("ABSOLUTE", "RELATIVE")

    /** The gates in stepping order ([AyInstrumentView.GATE_ORDER]): tone, noise, both, neither. */
    val GATES = arrayOf("TONE", "NOISE", "TONE + NOISE", "NEITHER")

    /** The setting rows' labels in capitals, by [Row]. */
    val ROW = Array(Row.entries.size) { Row.entries[it].label.uppercase() }

    /** "8 \\\\ SAW DOWN" for a shape, "OFF" for none; [brief] leaves the name out. */
    fun shape(shape: Int, brief: Boolean = false): String = when {
        shape == 0 -> "OFF"
        brief -> "${NumberText.hex(shape)} ${AyInstrumentView.shapeOutline(shape)}"
        else -> "${NumberText.hex(shape)} ${AyInstrumentView.shapeName(shape).uppercase()}"
    }

    fun octave(j: Int): String = when {
        j == 0 -> "the note's own pitch"
        j > 0 -> "$j octave${if (j == 1) "" else "s"} up"
        else -> "${-j} octave${if (j == -1) "" else "s"} down"
    }

    fun slot(edit: String): String = "The 64 sound slots. $edit makes a sound in an empty one, or picks this one to enter."

    fun emptySlot(edit: String): String = "An empty slot. $edit on Slot or on any setting makes a sound here."

    /** What a Sound control is doing: the editor's own hint as a sentence, or why it does not apply. */
    fun control(c: AySoundControl, ins: AyInstrument): String = when {
        AySoundMacros.enabled(c, ins) -> c.hint + "."
        c == AySoundControl.CONTOUR -> "The buzzer owns the level: Contour waits until Buzzer is Off."
        else -> "The buzzer is off: choose a Buzzer shape first."
    }

    fun page(page: Page, ins: AyInstrument): String = when (page) {
        Page.SOUND -> "Sound: the curated settings, with what the Listen note writes to the chip."
        Page.ENVELOPE -> "Expert: the R13 shape, auto or manual, octave, the 16-bit period and sync."
        else -> envelope(page.envelope!!, ins)
    }

    /** The Preset row: the preset the sound is, with its kind as the original list names it, and how to step through them. */
    fun preset(ins: AyInstrument, editLr: String, clear: String): String {
        val preset = AyPresets.ALL.firstOrNull { it.instrument == ins }
        return if (preset == null) "A starting sound: $editLr steps through them. $clear resets to the default."
        else "${preset.name}, of the ${preset.category.lowercase()} presets. $editLr steps through them all."
    }

    fun gates(ins: AyInstrument): String {
        val m = AyEnvelopes.first(AyEnvelopeKind.MIXER, ins.mixer) ?: 1
        return when {
            AyEnvelopes.varies(ins.mixer) -> "The Mixer envelope changes the gates tick by tick."
            m == 0 && ins.envelope.on -> "Neither gate: the bare hardware envelope, the classic buzzer."
            m == 0 -> "Neither gate: a constant level."
            else -> "What the channel lets through: tone, noise, both or neither."
        }
    }

    fun noisePeriod(variant: AyVariant, ins: AyInstrument): String {
        val np = AyEnvelopes.first(AyEnvelopeKind.NOISE, ins.noise)
        return when {
            !noiseHeard(ins) -> "Not heard: no step of the gates opens the noise."
            AyEnvelopes.varies(ins.noise) -> "The Noise envelope changes the period tick by tick."
            np == null -> "None: the note plays whatever noise period the chip has."
            else -> "A ${AyInstrumentView.hz(AyRules.toneHz(variant, maxOf(1, np)))} noise clock. One period for A, B and C: latest note wins."
        }
    }

    /** Whether any step of the gates opens the noise, as the original dims the Noise period row. */
    fun noiseHeard(ins: AyInstrument): Boolean {
        val v = ins.mixer.values
        if (v.isEmpty()) return false
        for (i in v.indices) if (v[i] and 2 != 0) return true
        return false
    }

    fun shapeRow(ins: AyInstrument): String =
        if (!ins.envelope.on) "Off: the Volume envelope sets the level."
        else "The chip's one envelope, shared by A, B and C: the latest note takes it."

    fun rawShape(ins: AyInstrument): String = when (ins.envelope.shape) {
        0 -> "Off: no R13 write, and the Volume envelope sets the level."
        9 -> "One envelope for A, B and C: latest note wins. R13 0-3 play the same as 9."
        15 -> "One envelope for A, B and C: latest note wins. R13 4-7 play the same as F."
        else -> "The chip's one envelope, shared by A, B and C: the latest note takes it."
    }

    fun period(ins: AyInstrument, edit: String): String {
        val env = ins.envelope
        return when {
            !env.on -> "Kept for when the hardware envelope is on. $edit switches auto and manual."
            env.auto -> "Auto: the envelope follows the note, ${octave(env.octave)}. $edit makes it manual."
            else -> "Manual: a fixed period of ${env.period} for every note. $edit makes it auto."
        }
    }

    fun sync(ins: AyInstrument): String {
        val env = ins.envelope
        return when {
            !env.on || !env.auto -> "Sync needs the hardware envelope with an auto period."
            env.sync -> "On: the tone period is locked to the envelope's, so they never beat."
            else -> "Off: tone and envelope run free and may beat against each other."
        }
    }

    fun auto(ins: AyInstrument): String =
        if (ins.envelope.auto) "Auto: the envelope's period follows the note." else "Manual: one fixed period for every note."

    fun octaveRow(ins: AyInstrument): String {
        val env = ins.envelope
        val what = "J${AyRules.signed(env.octave)}: ${octave(env.octave)}."
        return if (env.auto) "$what J+0 sounds the note itself." else "$what Kept for auto."
    }

    fun rawPeriod(ins: AyInstrument): String {
        val env = ins.envelope
        val what = "R12 ${NumberText.hex(env.period shr 8, 2)}, R11 ${NumberText.hex(env.period and 255, 2)}: a period of ${env.period}."
        return if (env.auto) "$what Kept for manual." else what
    }

    fun sweep(row: Row, ins: AyInstrument, time: String): String {
        val sw = ins.sweep
        return when (row) {
            Row.SWEEP_START -> if (sw.active) "Where each note's pitch starts, in semitones from the note." else "Sweep off: set a speed. The start is in semitones from the note."
            Row.SWEEP_END -> if (sw.active) "Where the pitch sweep ends, in semitones from the note." else "Sweep off: set a speed. The end is in semitones from the note."
            else -> if (sw.active) "Speed ${sw.speed}: ${NumberText.fixed(sw.speed / 16.0, 2)} semitones per tick. The sweep takes $time." else "No sweep. A speed makes a drum drop, in sixteenths of a semitone per tick."
        }
    }

    /** One line per envelope: what the player does with it (the original's summaries, cut to fit). */
    fun envelope(kind: AyEnvelopeKind, ins: AyInstrument): String = when (kind) {
        AyEnvelopeKind.VOLUME -> if (ins.envelope.on) "The buzzer sets the level: of these steps only a 0 is heard, as silence."
            else "Level 0-15 per tick; empty is 15. After OFF the release steps play out."
        AyEnvelopeKind.ARPEGGIO -> "Semitones added to the note per tick."
        AyEnvelopeKind.PITCH -> if (ins.pitchRelative) "Sixteenths of a semitone per tick, added up each tick." else "Sixteenths of a semitone per tick, from the note."
        AyEnvelopeKind.MIXER -> "Gates per tick: 0 neither, 1 tone, 2 noise, 3 both. Empty is tone only."
        AyEnvelopeKind.NOISE -> "Noise period per tick, 0-31; empty asks for none. Shared: latest note wins."
    }

    fun length(kind: AyEnvelopeKind, size: Int, ms: Int): String = when {
        size > 0 -> "The envelope has $size step${if (size == 1) "" else "s"}, one a tick: $ms ms."
        kind == AyEnvelopeKind.VOLUME -> "Empty: the sound plays at full volume."
        kind == AyEnvelopeKind.MIXER -> "Empty: tone only."
        kind == AyEnvelopeKind.NOISE -> "Empty: no noise period asked for."
        else -> "Empty: this envelope is not used."
    }

    fun loop(e: NesEnvelope): String =
        if (e.loop < 0) "No loop: the last value holds while the note is held." else "The steps from ${e.loop} on repeat while the note is held."

    fun release(e: NesEnvelope): String = when {
        e.release >= 0 -> "After OFF the steps from ${e.release} on play out."
        e.loop < 0 -> "None: OFF stops the note. A release point needs a loop."
        else -> "None: OFF stops the note."
    }

    fun mode(ins: AyInstrument): String =
        if (ins.pitchRelative) "Relative: the offsets add up, tick after tick." else "Absolute: every step is an offset from the note."

    // ---- what the display says about the two shared generators ----------------------------------------------------

    /**
     * The banner, longest first: both generators taken, the envelope, the noise period, a noise the sound opens
     * without setting its period, neither. Each list steps down to what a narrow panel holds.
     */
    val SHARED_BOTH = arrayOf(
        "ONE ENVELOPE AND ONE NOISE PERIOD FOR A, B AND C: THE LATEST NOTE TAKES THEM",
        "ENVELOPE AND NOISE ARE SHARED: THE LATEST NOTE WINS", "ENVELOPE + NOISE: LATEST NOTE WINS", "ENV + NOISE: LATEST WINS",
        "LATEST NOTE WINS", "SHARED",
    )
    val SHARED_ENVELOPE = arrayOf(
        "ONE ENVELOPE FOR A, B AND C: THE LATEST NOTE ASKING FOR IT TAKES IT",
        "ONE ENVELOPE FOR A, B AND C: THE LATEST NOTE WINS", "ONE ENVELOPE FOR A B C: LATEST WINS", "ONE ENVELOPE: LATEST WINS",
        "LATEST NOTE WINS", "SHARED",
    )
    val SHARED_NOISE = arrayOf(
        "ONE NOISE PERIOD FOR A, B AND C: THE LATEST NOTE ASKING FOR IT SETS IT",
        "ONE NOISE PERIOD FOR A, B AND C: LATEST NOTE WINS", "ONE NOISE PERIOD: LATEST NOTE WINS", "ONE NOISE: LATEST WINS",
        "LATEST NOTE WINS", "SHARED",
    )
    val SHARED_INHERIT = arrayOf(
        "THE NOISE PLAYS AT WHATEVER PERIOD ANOTHER NOTE LAST SET FOR A, B AND C",
        "NOISE PLAYS AT WHATEVER PERIOD THE CHIP HOLDS", "NOISE: THE PERIOD THE CHIP HOLDS", "NOISE: R6 AS IT IS",
        "R6 AS IT IS", "R6 ?",
    )
    val SHARED_NONE = arrayOf(
        "THIS SOUND ASKS FOR NEITHER THE SHARED ENVELOPE NOR THE SHARED NOISE PERIOD",
        "ASKS FOR NEITHER THE SHARED ENVELOPE NOR NOISE", "TAKES NOTHING THAT IS SHARED", "NOTHING SHARED", "",
    )

    /** The caution over an envelope page whose steps meet a shared generator. */
    val BUZZER_LEVEL = arrayOf("THE BUZZER'S SHAPE SETS THE LEVEL: OF THESE STEPS ONLY A 0 IS HEARD", "BUZZER SETS THE LEVEL: ONLY A 0 IS HEARD", "BUZZER SETS THE LEVEL", "BUZZER ON")
    val NOISE_SHARED = arrayOf("ONE NOISE PERIOD FOR A, B AND C: THE LATEST NOTE ASKING FOR IT SETS IT", "ONE NOISE PERIOD FOR A, B AND C: LATEST NOTE WINS", "ONE NOISE PERIOD: LATEST NOTE WINS", "ONE NOISE: LATEST WINS", "SHARED")

    val VOLUME_CAPTION = arrayOf("THIS SOUND'S VOLUME STEPS SET THE LEVEL", "VOLUME STEPS SET THE LEVEL", "VOLUME STEPS", "VOLUME")
    val HALF_SECOND = arrayOf("LEVEL / 0.5 S", "0.5 S")
    val EMPTY = arrayOf("EMPTY SLOT: CHANGING A CONTROL MAKES A SOUND HERE", "EMPTY SLOT: A CHANGE MAKES A SOUND", "EMPTY SLOT")
}
