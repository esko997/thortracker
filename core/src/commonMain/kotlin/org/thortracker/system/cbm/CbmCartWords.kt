package org.thortracker.system.cbm

import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.system.cbm.CbmInstrumentView.Page
import org.thortracker.system.cbm.CbmInstrumentView.Row

/**
 * Every sentence the VIC-20 / C16 Sound screen's description line can show, and the short capitals its lists, chips
 * and displays use, in one place. Where the editor already has the wording ([CbmSoundMacros.hint], the row texts of
 * [CbmInstrumentPainter], [CbmInstrumentView.envelopeSummary]) it is reused, or shortened to two lines of the
 * smallest canvas; nothing here says more than the original does.
 */
internal object CbmCartWords {
    const val MODE = "Two faces of one sound: Sound for musical choices, Advanced for every step."
    const val NAME = "The sound's name, up to 16 letters."
    const val SAMPLE_NAME = "The sample's name, up to 16 letters."
    const val NO_SAMPLES = "The song has no samples yet. Add brings a starter kit or a .wav file."
    const val SAMPLE_PAGE = "The Sample page: what this sound plays, and the song's samples."

    /** The Sound face's controls by [CbmSoundControl], and the shorter word where a control is narrow. */
    val CONTROL = arrayOf("VOICE", "GATE", "ALL VOICES", "LISTEN LANE", "RECORDING", "ORIGINAL PITCH", "REPEAT", "REPEAT FROM")
    val CONTROL_SHORT = arrayOf("VOICE", "GATE", "ALL", "LISTEN", "REC", "PITCH", "REPEAT", "FROM")

    /** Why a control does not apply, as the original says it, and in a word or two. */
    val WHY = arrayOf("UNAVAILABLE", "MIXED: USE ADVANCED", "UNAVAILABLE", "VOICE 2 ONLY", "ADD IN ADVANCED", "UNAVAILABLE", "UNAVAILABLE", "TURN REPEAT ON")
    val WHY_SHORT = arrayOf("N/A", "MIXED", "N/A", "V2 ONLY", "NONE YET", "N/A", "N/A", "REPEAT OFF")

    /** The lanes: in full, on a chip, and in the list's Listen row. */
    val VIC_LANE = arrayOf("BASS", "ALTO", "SOPRANO", "NOISE")
    val TED_LANE = arrayOf("VOICE 1", "VOICE 2", "DAC")
    val VIC_LANE_CHIP = arrayOf("B", "A", "S", "N")
    val TED_LANE_CHIP = arrayOf("1", "2", "D")
    val TED_VOICE_CHIP = arrayOf("1", "2")

    fun lanes(chip: CbmChip): Array<String> = if (chip == CbmChip.VIC) VIC_LANE else TED_LANE
    fun laneChips(chip: CbmChip): Array<String> = if (chip == CbmChip.VIC) VIC_LANE_CHIP else TED_LANE_CHIP

    val REPEAT_CHIP = arrayOf("ONCE", "LOOP")
    val REPEAT_SIGN = arrayOf("1×", "↻")
    val KIND = arrayOf("TONE", "SAMPLE")
    val WAVE = arrayOf("SQUARE", "NOISE")
    val PITCH_MODE = arrayOf("ABSOLUTE", "RELATIVE")
    val PITCH_MODE_CHIP = arrayOf("ABS", "REL")
    val ON_OFF = arrayOf("OFF", "ON")

    /** The pages by [Page] ordinal: on a tab with room, on a narrow one, and the shortest. */
    val PAGE = arrayOf("SAMPLE", "MASTER VOL", "ARPEGGIO", "PITCH", "WAVE")
    val PAGE_MEDIUM = arrayOf("SAMPLE", "VOLUME", "ARPEGGIO", "PITCH", "WAVE")
    val PAGE_SHORT = arrayOf("SMP", "VOL", "ARP", "PITCH", "WAVE")

    /** The setting rows' labels in capitals, by [Row]. */
    val ROW = Array(Row.entries.size) { Row.entries[it].label.uppercase() }

    private fun voices(chip: CbmChip) = if (chip == CbmChip.VIC) "all four voices" else "both voices"

    /** What a Sound control is doing: the editor's own hint, said in a sentence that names the hazard where there is one. */
    fun control(c: CbmSoundControl, sound: CbmSound, ins: CbmInstrument, index: Int): String {
        val chip = sound.chip
        val on = CbmSoundMacros.enabled(c, sound, ins)
        return when (c) {
            CbmSoundControl.VOICE -> "A square on either voice, noise on Voice 2 only, or a recording through the D/A."
            CbmSoundControl.GATE -> when {
                !on -> "Square and noise are mixed in this gate program. Advanced edits its steps."
                index < 0 -> "A custom gate program. Choosing a recipe here replaces it."
                chip == CbmChip.VIC -> "When this lane's voice sounds, tick by tick. No other lane changes."
                else -> "When this voice sounds, tick by tick. The other voice does not change."
            }
            CbmSoundControl.MASTER -> when {
                index == 0 -> "The chip has one volume for ${voices(chip)}. Leave keeps this sound off it."
                index < 0 -> "A custom volume program: it moves ${voices(chip)} while this note sounds."
                else -> "The chip has one volume: this shape moves ${voices(chip)} while the note sounds."
            }
            CbmSoundControl.LANE -> when {
                !on -> "Noise is Voice 2's, so this sound plays there only."
                chip == CbmChip.VIC -> "Listen's lane: each voice has its own octaves. The sound is not changed."
                else -> "The voice Listen plays on. The sound is not changed."
            }
            CbmSoundControl.SAMPLE -> if (on) "Which of the song's recordings this sound plays. Advanced adds more." else NO_SAMPLES_SOUND
            CbmSoundControl.ROOT -> "The note that plays the recording at its own rate."
            CbmSoundControl.LOOP -> "Play the recording once, or repeat it until the next note or OFF."
            CbmSoundControl.LOOP_START -> if (on) "The first frame of the part that repeats." else "Turn Repeat on to choose where the loop starts."
        }
    }

    private const val NO_SAMPLES_SOUND = "The song has no recordings yet. Advanced, Sample page, Add brings some."

    fun slot(edit: String): String = "The 64 sound slots. $edit makes a sound in an empty one, or picks this one to enter."

    fun emptySlot(edit: String): String = "An empty slot. $edit on Slot or on any setting makes a sound here."

    /** Why the Listen lane plays the sound in a particular way: the original's note beside the lane's name. */
    fun listen(chip: CbmChip, ins: CbmInstrument?, lane: Int, low: String, high: String): String = when {
        ins == null -> "The lane Listen plays this sound on."
        CbmRules.isVicNoise(chip, lane) -> "The Noise lane plays every sound as noise: the note picks the rate."
        ins.kind == CbmKind.SAMPLE -> "Samples play on the DAC lane, taking both voices while they sound."
        chip == CbmChip.TED && ins.playsNoise -> "Noise plays on Voice 2 only: the TED has its noise there."
        !ins.volume.isEmpty -> "Its volume envelope shapes ${voices(chip)}, whichever lane plays it."
        else -> "The lane Listen plays it on. This one plays $low to $high."
    }

    fun kind(kind: CbmKind?, rate: Int, edit: String): String = when (kind) {
        CbmKind.TONE -> "Tone: a square, or Voice 2's noise, on the voices."
        CbmKind.SAMPLE -> "Sample: a recording through the D/A at $rate Hz on the root note, DAC lane only."
        null -> "An empty slot. $edit makes a tone sound here."
    }

    fun wave(ins: CbmInstrument): String = when {
        !ins.waves.isEmpty -> "The Wave page picks the wave per tick while it has steps."
        ins.wave == 2 -> "Noise: the TED has it on Voice 2 only, so this sound plays there."
        else -> "Square, or noise: a noise sound plays on Voice 2 only."
    }

    fun preset(editLr: String, edit: String): String = "A starting sound. $editLr steps through them, $edit lists them all."

    /** One line per envelope: what the player does with it ([CbmInstrumentView.envelopeSummary], cut to fit). */
    fun envelope(kind: CbmEnvelopeKind, chip: CbmChip, noiseLane: Boolean): String = when (kind) {
        CbmEnvelopeKind.VOLUME -> "The chip's ONE volume, 0-${chip.maxVolume} a tick: ${voices(chip)} follow. Empty leaves it be."
        CbmEnvelopeKind.ARPEGGIO -> if (chip == CbmChip.VIC) "Semitones added to the note per tick; on the Noise lane, rate steps." else "Semitones added to the note per tick."
        CbmEnvelopeKind.PITCH -> if (noiseLane) "The Noise lane plays rates, not pitches: it ignores the pitch envelope."
            else "Sixty-fourths of a semitone per tick; relative mode adds them up."
        CbmEnvelopeKind.WAVE -> if (chip == CbmChip.VIC) "Per tick 0 gates this voice off, 1 on: short notes. Empty: always on."
            else "Per tick 0 off, 1 square, 2 noise (Voice 2). Empty plays Wave, steps ignore Wxx."
    }

    fun length(kind: CbmEnvelopeKind, size: Int, ms: Int): String = when {
        size > 0 -> "The envelope has $size step${if (size == 1) "" else "s"}, one a tick: $ms ms."
        kind == CbmEnvelopeKind.VOLUME -> "Empty: the song's master volume stays, and no voice is touched."
        kind == CbmEnvelopeKind.WAVE -> "Empty: the sound's own wave plays."
        else -> "Empty: this envelope is not used."
    }

    fun loop(env: CbmEnvelope): String =
        if (env.loop < 0) "No loop: the last value holds while the note is held." else "The steps from ${env.loop} on repeat while the note is held."

    fun release(ins: CbmInstrument, kind: CbmEnvelopeKind, env: CbmEnvelope): String {
        val own = kind == CbmEnvelopeKind.VOLUME || kind == CbmEnvelopeKind.WAVE
        return when {
            env.release >= 0 && own -> "OFF releases the note: the steps from ${env.release} on play out."
            env.release >= 0 && !ins.releases -> "At step ${env.release}, but used only when the volume or wave envelope has a release."
            env.release >= 0 -> "After OFF the steps from ${env.release} on play out."
            ins.releases -> "No release point: the envelope holds through OFF."
            else -> "No release point: OFF stops the note."
        }
    }

    fun relative(ins: CbmInstrument): String =
        if (ins.pitchRelative) "Relative: the offsets add up, tick after tick." else "Absolute: every step is an offset from the note."

    fun sample(sound: CbmSound, ins: CbmInstrument, seconds: String): String {
        val sample = sound.samples.getOrNull(ins.sample)
        return when {
            sound.samples.isEmpty() -> NO_SAMPLES
            sample == null -> "Sample ${hex2(ins.sample)} is missing. Pick another one."
            else -> "${sample.name.ifEmpty { "This sample" }}: ${sample.data.size} frames, $seconds on the root note."
        }
    }

    fun root(rate: Int): String = "The note that plays the sample at its own rate, $rate Hz."

    fun sampleLoop(ins: CbmInstrument): String =
        if (ins.loop) "Loop on: repeats from the loop start until the next note or OFF." else "Loop off: the sample plays once."

    fun loopStart(ins: CbmInstrument, frames: Int): String =
        "Frame ${ins.loopStart}${if (frames > 0) " of $frames" else ""}. " + if (ins.loop) "The loop repeats from here." else "Used when Loop is on."

    fun samples(sound: CbmSound, edit: String, clear: String): String =
        if (sound.samples.isEmpty()) NO_SAMPLES else "The song's samples. $edit plays this one in the sound, $clear deletes it."

    fun add(edit: String, rate: Int): String = "$edit adds the starter kit or a .wav file, converted at the song's $rate Hz."
}
