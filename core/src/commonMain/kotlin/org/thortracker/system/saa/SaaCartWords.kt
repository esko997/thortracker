package org.thortracker.system.saa

import org.thortracker.editor.EditorSession
import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.model.NumberText
import org.thortracker.system.nes.NesEnvelope
import org.thortracker.system.saa.SaaInstrumentView.Row

/**
 * Every sentence the SAA1099 Sound screen's description line can show, and the short capitals its lists, chips and
 * captions use, in one place. The sentences are the original editor's own ([SaaSoundMacros.hint],
 * [SaaInstrumentView.channelNote], [SaaInstrumentView.envelopeSummary], the row texts of [SaaInstrumentPainter]),
 * cut to two lines of the smallest canvas; nothing here says more than the original does.
 */
internal object SaaCartWords {
    const val MODE = "Two faces of one sound: Sound for musical choices, Advanced for every step."
    const val NAME = "The sound's name, up to ${EditorSession.MAX_NAME} letters."
    const val LISTEN = "The lane Listen plays this sound on."

    /** The Sound face's controls, in the order Left and Right walk them. The last one is the rack on the stage. */
    val CONTROL = arrayOf("SOURCE", "CONTOUR", "POSITION", "GRAIN", "MOTION")

    /** What each choice of a control is called, as [SaaSoundMacros.label] names it, and a shorter word for a narrow control. */
    val CHOICE = arrayOf(
        arrayOf("MIXER OFF", "TONE", "NOISE", "TONE + NOISE"),
        arrayOf("HELD", "PLUCK", "FADE", "SWELL"),
        arrayOf("LEFT", "LEFT CENTRE", "CENTRE", "RIGHT CENTRE", "RIGHT"),
        arrayOf("FINE", "MEDIUM", "COARSE", "FOLLOW GROUP TONE"),
        arrayOf("OFF", "STRIKE", "RIPPLE", "SLOW TIDE", "STEREO TIDE"),
    )
    val CHOICE_SHORT = arrayOf(
        arrayOf("MIX OFF", "TONE", "NOISE", "T+NOISE"),
        arrayOf("HELD", "PLUCK", "FADE", "SWELL"),
        arrayOf("LEFT", "L CENTRE", "CENTRE", "R CENTRE", "RIGHT"),
        arrayOf("FINE", "MEDIUM", "COARSE", "FOLLOW"),
        arrayOf("OFF", "STRIKE", "RIPPLE", "SLOW TIDE", "ST. TIDE"),
    )

    /** What a control that does not apply says where its value would be: the original's words, and a shorter form. */
    val UNAVAILABLE = arrayOf("", "", "", "CHOOSE NOISE FIRST", "USE LANE 3 OR 6")
    val UNAVAILABLE_SHORT = arrayOf("", "", "", "NO NOISE", "LANE 3/6")

    /** The lettering above the stage's three windows. */
    val VOICE_LABEL = arrayOf("LEVEL AND MIXER A TICK", "LEVEL · MIXER", "VOICE")
    const val LISTEN_LABEL = "LISTEN"

    /** The eight envelope shapes in a word: a repeating one wears the loop sign. */
    val SHAPE = arrayOf("ZERO", "MAXIMUM", "DECAY", "DECAY ↻", "TRIANGLE", "TRIANGLE ↻", "ATTACK", "ATTACK ↻")

    val PAGE = arrayOf("VOLUME", "ARPEGGIO", "PITCH", "MIXER")
    val PAGE_SHORT = arrayOf("VOL", "ARP", "PITCH", "MIX")

    val OFF_ON = arrayOf("OFF", "ON")
    val RESOLUTION = arrayOf("4-BIT", "3-BIT")
    val CLOCK = arrayOf("INTERNAL", "EXTERNAL")
    val PITCH_MODE = arrayOf("ABSOLUTE", "RELATIVE")
    val NOISE_CLOCK = arrayOf("0", "1", "2", "3")

    /** The setting rows' labels in capitals, by [Row]: the original's, shortened where a list is narrow. */
    val ROW = Array(Row.entries.size) {
        when (Row.entries[it]) {
            Row.HARDWARE -> "HW ENVELOPE"
            Row.NOISE -> "NOISE"
            Row.INVERT -> "INVERT RIGHT"
            else -> Row.entries[it].label.uppercase()
        }
    }

    /** A noise clock in a few capitals: its frequency on the machine, or the lane whose tone drives clock 3. */
    fun noiseShort(clock: Int, variant: SaaVariant, lane: Int, laneWords: Array<String>): String =
        if (clock in 0..2) "${NumberText.fixed(SaaRules.noiseHz(clock, variant) / 1000.0, 1)} KHZ"
        else "×2 ${laneWords[SaaSound.noiseClockLane(lane.coerceIn(0, variant.channels - 1))]}"

    fun slot(edit: String): String = "The 64 sound slots. $edit makes a sound in an empty one, or picks this one to enter."

    fun emptySlot(edit: String, editLr: String): String = "Empty slot: $edit on Slot makes a sound, $editLr on Preset picks one."

    /** The preset row: which of the starting sounds this is ([index], or less than 0 for none of them), and how to pick one. */
    fun preset(editLr: String, index: Int): String =
        if (index >= 0) "Preset ${index + 1} of ${SaaPresets.ALL.size}. $editLr picks another: it replaces this sound."
        else "Not a preset. $editLr picks a starting sound: it replaces this one."

    /** What a Sound control does: the original's hint, or why it does not apply. */
    fun control(control: SaaSoundControl, ins: SaaInstrument, variant: SaaVariant, lane: Int): String = when {
        control == SaaSoundControl.GRAIN && !ins.usesNoise -> "Choose Noise first: Grain is the noise clock, and this sound plays none."
        control == SaaSoundControl.MOTION && !SaaSound.hasEnvelope(lane) -> "${variant.laneNames[lane]} has no hardware envelope. Use lane 3 or 6 to hear Motion."
        control == SaaSoundControl.LANE -> laneNote(ins, variant, lane) ?: SaaSoundMacros.hint(control)
        else -> SaaSoundMacros.hint(control)
    }

    /**
     * What the Listen lane does differently with [ins], or null: [SaaInstrumentView.channelNote]'s three cases in
     * its own order, each cut to two lines.
     */
    fun laneNote(ins: SaaInstrument, variant: SaaVariant, lane: Int): String? {
        if (lane !in 0 until variant.channels) return null
        val names = variant.laneNames
        val e = ins.envelope
        return when {
            e != null && !SaaSound.hasEnvelope(lane) -> "${names[lane]} has no hardware envelope: the sound plays without it here."
            e != null && !e.external -> "Steps with ${names[SaaSound.envelopeClockLane(lane)]}'s tone: Listen alone leaves it at the lowest tone."
            ins.usesNoise && ins.noise == 3 && SaaSound.noiseClockLane(lane) != lane -> "Noise clock 3 follows ${names[SaaSound.noiseClockLane(lane)]}'s tone, not this lane's."
            else -> null
        }
    }

    fun pan(left: Boolean, level: Int): String = when {
        level == 0 && left -> "Silent left: this sound plays on the right only."
        level == 0 -> "Silent right: this sound plays on the left only."
        left -> "Left level 0-15, the chip's left amplitude. 8xy replaces it for one note."
        else -> "Right level 0-15, the chip's right amplitude. 8xy replaces it for one note."
    }

    fun noise(ins: SaaInstrument, variant: SaaVariant, lane: Int): String = when {
        !ins.usesNoise -> "Unused: the mixer envelope never plays noise."
        ins.noise == 3 -> "Noise at ${SaaRules.noiseText(3, variant, lane)}, whatever that lane plays."
        else -> "Noise at ${SaaRules.noiseText(ins.noise, variant, lane)}. The three lanes of a triple share it."
    }

    fun hardware(e: SaaHardwareEnvelope?, variant: SaaVariant, lane: Int): String = when {
        e == null -> "Off. The chip's own envelope plays on lanes 3 and 6 only."
        !SaaSound.hasEnvelope(lane) -> "On, but ${variant.laneNames[lane]} has none: lanes 3 and 6 play it."
        else -> "On: envelope control ${hex2(e.control)}, played on lanes 3 and 6."
    }

    fun shape(e: SaaHardwareEnvelope): String = "Shape ${e.shape} of 0-7: ${SaaHardwareEnvelope.SHAPE_NAMES[e.shape]}, as the ribbon draws it."

    fun resolution(e: SaaHardwareEnvelope): String = if (e.threeBit) "3-bit: 8 levels a ramp, so a cycle is half as long." else "4-bit: 16 levels a ramp."

    fun invert(e: SaaHardwareEnvelope): String =
        if (!e.invertRight) "Off: both sides play the same shape."
        else "On: the right side plays ${if (e.threeBit) 14 else 15} minus the left, an automatic pan."

    fun clock(e: SaaHardwareEnvelope, variant: SaaVariant, lane: Int): String = when {
        e.external -> "External: the player steps it, one step every Rate ticks."
        SaaSound.hasEnvelope(lane) -> "Internal: two steps per period of ${variant.laneNames[SaaSound.envelopeClockLane(lane)]}'s tone. Its note sets the speed."
        else -> "Internal: two steps per period of lane 2's or 5's tone."
    }

    fun rate(e: SaaHardwareEnvelope, ms: Int): String =
        if (!e.external) "Unused: the internal clock follows a lane's tone."
        else "${e.rate} tick${if (e.rate == 1) "" else "s"} per step: a cycle of ${SaaHardwareEnvelope.steps(e.shape, e.threeBit)} steps lasts $ms ms."

    fun retrigger(e: SaaHardwareEnvelope): String = if (e.retrigger) "On: each note restarts the envelope." else "Off: the envelope runs on across notes."

    /** One line per envelope: what the player does with it ([SaaInstrumentView.envelopeSummary], cut to fit). */
    fun envelope(kind: SaaEnvelopeKind): String = when (kind) {
        SaaEnvelopeKind.VOLUME -> "Level 0-15 per tick, scaled by Cxx and the pan. Empty is 15."
        SaaEnvelopeKind.ARPEGGIO -> "Semitones added to the note per tick, -64 to +63. Empty is none."
        SaaEnvelopeKind.PITCH -> "Sixteenths of a semitone per tick. Relative adds them up, for sweeps."
        SaaEnvelopeKind.MIXER -> "Per tick: 0 off, 1 tone, 2 noise, 3 both. Empty is tone; Mxx overrides it."
    }

    fun length(kind: SaaEnvelopeKind, size: Int, ms: Int): String = when {
        size > 0 -> "$size step${if (size == 1) "" else "s"}, one a tick: $ms ms."
        kind == SaaEnvelopeKind.VOLUME -> "Empty: volume 15 throughout."
        kind == SaaEnvelopeKind.MIXER -> "Empty: tone throughout."
        else -> "Empty: not used."
    }

    fun loop(env: NesEnvelope): String =
        if (env.loop < 0) "No loop: the last value holds." else "The steps from ${env.loop} on repeat while the note is held."

    fun release(env: NesEnvelope): String = when {
        env.release < 0 -> "No release point: OFF stops the note."
        env.loop < 0 -> "At step ${env.release}: holds step ${env.release - 1} until OFF, then plays on from here."
        else -> "At step ${env.release}: after OFF the steps from here play out."
    }

    fun mode(ins: SaaInstrument): String =
        if (ins.pitchRelative) "Relative: the offsets add up every tick." else "Absolute: each step is an offset from the note."
}
