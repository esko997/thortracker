package org.thortracker.system.pce

import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.system.pce.PceInstrumentView.Page
import org.thortracker.system.pce.PceInstrumentView.Row

/**
 * Every sentence the PC Engine Sound screen's description line can show, and the short capitals its lists, chips and
 * displays use, in one place. Where the editor already has the wording ([PceSoundMacros.hint], the row texts of
 * [PceInstrumentPainter], [PceInstrumentView.envelopeSummary]) it is reused, or shortened to two lines of the
 * smallest canvas; nothing here says more than the original does.
 */
internal object PceCartSoundWords {
    const val MODE = "Two faces of one sound: Sound for musical choices, Advanced for every step."
    const val NAME = "The sound's name, up to 16 letters."
    const val SAMPLE_NAME = "The sample's name, up to 16 letters."
    const val LISTEN = "The channel Listen plays this sound on."
    const val LISTEN_NOISE = "Noise plays on PSG 5 and PSG 6 only: they have the noise generators."
    const val LISTEN_LFO_SOURCE = "The song's LFO is on: this channel's wave also bends PSG 1."
    const val LISTEN_LFO_TARGET = "The song's LFO is on: PSG 2's wave bends this channel's pitch."
    const val NO_WAVES = "The song has no waves. The Wave view's New wave tool makes one."
    const val NO_SAMPLES = "The song has no samples yet. Add brings a starter kit or a .wav file."
    const val SAMPLE_PAGE = "The Sample page: what this sound plays, and the song's samples."

    /** The three kinds, as chips and values name them. */
    val KIND = arrayOf("TONE", "NOISE", "SAMPLE")

    /** The Sound face's six controls by kind ([PceSoundMacros.title]), and the shorter word where a control is narrow. */
    private val CONTROL = arrayOf("SOURCE", "WAVE", "CONTOUR", "MOTION", "REPEAT", "LISTEN")
    private val SECOND = arrayOf("WAVE", "NOISE COLOR", "RECORDING")
    private val SECOND_SHORT = arrayOf("WAVE", "COLOR", "RECORDING")

    fun control(i: Int, kind: Int, short: Boolean): String = when {
        i == 1 -> if (short) SECOND_SHORT[kind] else SECOND[kind]
        i == 3 && kind == 2 -> if (short) "ROOT" else "ROOT PITCH"
        else -> CONTROL[i]
    }

    val CONTOUR = Array(PceSoundMacros.contours.size) { PceSoundMacros.contours[it].uppercase() }
    val MOTION = Array(PceSoundMacros.motions.size) { PceSoundMacros.motions[it].uppercase() }
    val NOISE_MOTION = arrayOf("STILL", "RATTLE", "RISE", "FALL")
    val REPEAT = arrayOf("ONE SHOT", "LOOPS")
    val REPEAT_CHIP = arrayOf("ONCE", "LOOP")
    val CHANNEL = Array(PceRules.CHANNEL_NAMES.size) { PceRules.CHANNEL_NAMES[it].uppercase() }
    val CHANNEL_CHIP = Array(PceRules.CHANNEL_NAMES.size) { (it + 1).toString() }
    val NOISE_CHANNEL_CHIP = Array(PceRules.NOISE_CHANNELS.count()) { (PceRules.NOISE_CHANNELS.first + it + 1).toString() }

    /** The pages by [Page] ordinal: on a tab with room, on a narrow one, and in the list. */
    val PAGE = arrayOf("SAMPLE", "VOLUME", "ARPEGGIO", "PITCH", "WAVE SEQ")
    val PAGE_SHORT = arrayOf("SAMPLE", "VOL", "ARP", "PITCH", "WAVE")

    val PITCH_MODE = arrayOf("ABSOLUTE", "RELATIVE")
    val ON_OFF = arrayOf("OFF", "ON")

    /** The setting rows' labels in capitals, by [Row]. */
    val ROW = Array(Row.entries.size) { Row.entries[it].label.uppercase() }

    /** What a Sound control is doing: the editor's own hint, which is already a sentence. */
    fun control(i: Int, sound: PceSound, ins: PceInstrument): String =
        if (i == 1 && ins.kind == PceKind.TONE && sound.waves.isEmpty()) NO_WAVES else PceSoundMacros.hint(i, sound, ins)

    fun slot(edit: String): String = "The 64 sound slots. $edit makes a sound in an empty one, or picks this one to enter."

    fun emptySlot(edit: String): String = "An empty slot. $edit on Slot or on any setting makes a sound here."

    fun listen(ins: PceInstrument?, channel: Int, lfo: Boolean): String = when {
        ins?.kind == PceKind.NOISE -> LISTEN_NOISE
        lfo && channel == PceRules.LFO_SOURCE -> LISTEN_LFO_SOURCE
        lfo && channel == PceRules.LFO_TARGET -> LISTEN_LFO_TARGET
        else -> LISTEN
    }

    fun kind(kind: PceKind, rate: Int): String = when (kind) {
        PceKind.TONE -> "Tone: the channel's 32-step wave at the note's pitch, on any channel."
        PceKind.NOISE -> "Noise: the noise generator of PSG 5 and PSG 6. The note picks its rate."
        PceKind.SAMPLE -> "Sample: the D/A streams a recording, at $rate Hz on the root note."
    }

    fun preset(editLr: String, edit: String): String = "A starting sound. $editLr steps through them, $edit lists them all."

    fun wave(sound: PceSound, ins: PceInstrument, edit: String): String = when {
        sound.waves.isEmpty() -> NO_WAVES
        ins.wave !in sound.waves.indices -> "The song has no wave ${hex2(ins.wave)}. Pick another, or add one in the Wave view."
        ins.waves.values.isNotEmpty() -> "The Wave seq page picks the wave per tick while it has steps."
        else -> "The wave this tone plays. $edit shows it in a following Wave view."
    }

    /** One line per envelope: what the player does with it ([PceInstrumentView.envelopeSummary], cut to fit). */
    fun envelope(kind: PceEnvelopeKind, sound: PceKind): String = when (kind) {
        PceEnvelopeKind.VOLUME -> "Channel volume 0-31 per tick, 1.5 dB a step. Empty plays 31."
        PceEnvelopeKind.ARPEGGIO -> if (sound == PceKind.NOISE) "Semitones added to the note per tick: they step the noise rate." else "Semitones added to the note per tick."
        PceEnvelopeKind.PITCH -> "Sixty-fourths of a semitone per tick; relative mode adds them up."
        PceEnvelopeKind.WAVE -> "The wave played each tick; empty plays the sound's Wave. Steps mute Wxx."
    }

    fun length(kind: PceEnvelopeKind, size: Int, ms: Int): String = when {
        size > 0 -> "The envelope has $size step${if (size == 1) "" else "s"}, one a tick: $ms ms."
        kind == PceEnvelopeKind.VOLUME -> "Empty: the sound plays at full volume."
        kind == PceEnvelopeKind.WAVE -> "Empty: the sound's own wave plays."
        else -> "Empty: this envelope is not used."
    }

    fun loop(env: PceEnvelope): String =
        if (env.loop < 0) "No loop: the last value holds while the note is held." else "The steps from ${env.loop} on repeat while the note is held."

    fun release(ins: PceInstrument, kind: PceEnvelopeKind, env: PceEnvelope): String = when {
        env.release < 0 && kind == PceEnvelopeKind.VOLUME -> "No release point: OFF stops the note."
        env.release < 0 -> "No release point: the envelope holds through OFF."
        kind == PceEnvelopeKind.VOLUME -> "OFF releases the note: the steps from ${env.release} on play out."
        ins.volume.release < 0 -> "At step ${env.release}, but used only when the volume envelope has a release."
        else -> "After OFF the steps from ${env.release} on play out."
    }

    fun relative(ins: PceInstrument): String =
        if (ins.pitchRelative) "Relative: the offsets add up, tick after tick." else "Absolute: every step is an offset from the note."

    fun sample(sound: PceSound, ins: PceInstrument, seconds: String): String {
        val sample = sound.samples.getOrNull(ins.sample)
        return when {
            sound.samples.isEmpty() -> NO_SAMPLES
            sample == null -> "Sample ${hex2(ins.sample)} is missing. Pick another one."
            else -> "${sample.name.ifEmpty { "This sample" }}: ${sample.data.size} frames, $seconds on the root note."
        }
    }

    fun root(rate: Int): String = "The note that plays the sample at its own rate, $rate Hz."

    fun sampleLoop(ins: PceInstrument): String =
        if (ins.loop) "Loop on: repeats from the loop start until the next note or OFF." else "Loop off: the sample plays once."

    fun loopStart(ins: PceInstrument, frames: Int): String =
        "Frame ${ins.loopStart}${if (frames > 0) " of $frames" else ""}. " + if (ins.loop) "The loop repeats from here." else "Used when Loop is on."

    fun samples(sound: PceSound, edit: String, clear: String): String =
        if (sound.samples.isEmpty()) NO_SAMPLES else "The song's samples. $edit plays this one in the sound, $clear deletes it."

    fun add(edit: String, rate: Int): String = "$edit adds the starter kit or a .wav file, converted at the song's $rate Hz."
}
