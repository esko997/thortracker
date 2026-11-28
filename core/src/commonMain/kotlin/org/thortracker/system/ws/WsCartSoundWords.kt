package org.thortracker.system.ws

import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.system.ws.WsInstrumentView.Page
import org.thortracker.system.ws.WsInstrumentView.Row

/**
 * Every sentence the WonderSwan Sound screen's description line can show, and the short capitals its lists, tabs and
 * chips use, in one place. Where the editor already has the wording ([WsSoundMacros.hint],
 * [WsInstrumentView.envelopeSummary], the row texts of [WsInstrumentPainter]) it is reused or shortened to two lines
 * of the smallest canvas; nothing here says more than the original does. The sentences every chip's Sound screen
 * says in the same words (the two faces, the name, the slots, an empty slot, the presets) are the Atari screen's
 * ([org.thortracker.system.tia.TiaCartWords]), called from there and not written again.
 */
internal object WsCartSoundWords {
    /** The setting rows' labels in capitals, by [Row]. */
    val ROW = Array(Row.entries.size) { Row.entries[it].label.uppercase() }

    /** The pages by [Page], in three lengths. */
    val PAGE = arrayOf("SAMPLE", "VOLUME", "ARPEGGIO", "PITCH", "WAVE SEQ", "TAP SEQ")
    val PAGE_SHORT = arrayOf("SMP", "VOL", "ARP", "PITCH", "WAVE", "TAPS")

    val KIND = arrayOf("TONE", "NOISE", "SAMPLE")
    val FEED = arrayOf("CPU", "DMA")
    val OFF_ON = arrayOf("OFF", "ON")
    val PITCH_MODE = arrayOf("ABSOLUTE", "RELATIVE")
    val TAPS = Array(WsRules.TAP_LENGTHS.size) { it.toString() }
    val RATES = arrayOf("4K", "6K", "12K", "24K")

    /** A Sound control's title where it is narrow, and the short form of a value that is too long for it. */
    fun shortTitle(title: String): String = if (title == "LISTEN LANE") "LANE" else title

    fun shortValue(value: String): String = when (value) {
        "CPU SAMPLE" -> "CPU"
        "COLOR DMA" -> "DMA"
        "SOFT PLUCK" -> "SOFT"
        "FREE-RUNNING" -> "FREE"
        "REPEATABLE" -> "REPEAT"
        "REVERSE LOOP" -> "REV LOOP"
        "NO RECORDING" -> "NONE"
        else -> ""
    }

    /** A sentence ends in a full stop; the editor's hints do not all bring one. */
    fun sentence(text: String): String = if (text.isEmpty() || text.last() == '.' || text.last() == '…') text else "$text."

    /** Why Listen plays the sound where it does: where it fits, CH3's sweep, the speaker and Hyper Voice. */
    fun listen(sound: WsSound, ins: WsInstrument?, asked: String, lane: Int, askedLane: Int, plays: String): String = when {
        ins == null -> "The lane Listen plays this sound on."
        lane != askedLane -> "It cannot play on $asked: Listen plays it on $plays."
        ins.kind == WsKind.TONE && ins.sweep != 0 && lane != WsRules.SWEEP_LANE -> "The lane Listen plays it on. Its sweep sounds on CH3 only."
        lane == WsRules.HYPER_VOICE && sound.output == WsOutput.SPEAKER -> "The song's output is the speaker: Hyper Voice is silent there."
        else -> "The lane Listen plays it on. A sound plays only where it fits."
    }

    fun kind(ins: WsInstrument?, color: Boolean, edit: String): String = when (ins?.kind) {
        WsKind.TONE -> "Tone: its wave at the note's pitch, on CH1 to CH4."
        WsKind.NOISE -> "Noise: channel 4's shift register, on CH4 only."
        WsKind.SAMPLE -> "Sample: 8-bit frames on CH2's voice" + (if (color) " or on Hyper Voice." else ".")
        null -> "An empty slot. $edit makes a tone sound."
    }

    fun feed(ins: WsInstrument, timerHz: Int): String =
        if (ins.isDma) "Sound DMA: a fixed rate, the note only triggers. One DMA sample at a time."
        else "CPU: one frame per voice-timer interrupt ($timerHz Hz) on the root note."

    fun wave(sound: WsSound, ins: WsInstrument, edit: String): String = when {
        ins.wave !in sound.waves.indices -> "The song has no wave ${hex2(ins.wave)}."
        ins.waves.values.isNotEmpty() -> "Wave ${hex2(ins.wave)}, but the wave sequence picks the wave per tick."
        else -> "The wave this tone plays. $edit shows it in a following Wave view."
    }

    fun sweep(ins: WsInstrument): String = when {
        ins.sweep == 0 -> "No sweep. On CH3 a sweep is added to the frequency register every step."
        ins.sweep > 0 -> "Adds ${ins.sweep} to the frequency register per step: the pitch rises. CH3 only."
        else -> "Takes ${-ins.sweep} off the frequency register per step: the pitch falls. CH3 only."
    }

    fun sweepTime(ins: WsInstrument): String =
        "A sweep step every ${ins.sweepTime + 1}/375 s." + if (ins.sweep == 0) " The sweep is 0: nothing moves." else ""

    fun tap(ins: WsInstrument): String {
        val length = WsRules.TAP_LENGTHS[ins.tap.coerceIn(0, 7)]
        return if (ins.tap == 0) "A $length-step sequence: white noise." else "A $length-step sequence: it buzzes at a pitch."
    }

    fun reset(ins: WsInstrument): String =
        if (ins.lfsrReset) "On: each note restarts the sequence, so every hit sounds the same." else "Off: the sequence runs on from note to note."

    /** One line per envelope: what the player does with it ([WsInstrumentView.envelopeSummary], cut to fit). */
    fun envelope(kind: WsEnvelopeKind, sound: WsKind): String = when (kind) {
        WsEnvelopeKind.VOLUME -> if (sound == WsKind.SAMPLE) "Volume per tick: CH2's voice is off, 50 % or 100 %, Hyper Voice has 4 levels."
            else "Lane volume 0-15 per tick; empty is 15. A release point makes OFF a release."
        WsEnvelopeKind.ARPEGGIO -> "Semitones added to the note per tick."
        WsEnvelopeKind.PITCH -> if (sound == WsKind.NOISE) "Sixty-fourths of a semitone per tick: they move the shift register's clock."
            else "Sixty-fourths of a semitone per tick."
        WsEnvelopeKind.WAVE -> "The wave played each tick; empty plays the sound's Wave. Steps mute Wxx."
        WsEnvelopeKind.TAP -> "The tap mode each tick; empty plays the sound's Tap mode. Steps mute Nxx."
    }

    const val SAMPLE_PAGE = "The Sample page: what this sound plays, and the song's samples."

    fun length(kind: WsEnvelopeKind, size: Int, ms: Int): String = when {
        size > 0 -> "The envelope has $size step${if (size == 1) "" else "s"}, one a tick: $ms ms."
        kind == WsEnvelopeKind.VOLUME -> "Empty: the sound plays at full volume."
        kind == WsEnvelopeKind.WAVE -> "Empty: the sound's own wave plays."
        kind == WsEnvelopeKind.TAP -> "Empty: the sound's own tap mode plays."
        else -> "Empty: this envelope is not used."
    }

    fun loop(env: WsEnvelope): String =
        if (env.loop < 0) "No loop: the last value holds while the note is held." else "The steps from ${env.loop} on repeat while the note is held."

    fun release(ins: WsInstrument, kind: WsEnvelopeKind, env: WsEnvelope): String = when {
        env.release < 0 && kind == WsEnvelopeKind.VOLUME -> "No release point: OFF stops the note."
        env.release < 0 -> "No release point: the envelope holds through OFF."
        kind == WsEnvelopeKind.VOLUME -> "OFF releases the note: the steps from ${env.release} on play out."
        ins.volume.release < 0 -> "At step ${env.release}, but used only when the volume envelope has a release."
        else -> "After OFF the steps from ${env.release} on play out."
    }

    fun mode(ins: WsInstrument): String =
        if (ins.pitchRelative) "Relative: the offsets add up, tick after tick." else "Absolute: every step is an offset from the note."

    fun sample(sound: WsSound, ins: WsInstrument, seconds: String): String {
        val sample = sound.samples.getOrNull(ins.sample)
        return when {
            sound.samples.isEmpty() -> "The song has no samples yet: Add brings some."
            sample == null -> "Sample ${hex2(ins.sample)} is missing."
            else -> "${sample.name.ifEmpty { "Unnamed" }}: ${sample.frames} frames, $seconds as this sound plays it." +
                if (sample.stereo) " Stereo: Hyper Voice." else ""
        }
    }

    fun root(note: String, timerHz: Int): String = "$note plays one frame per interrupt ($timerHz Hz); other notes faster or slower."

    fun rate(hz: Int): String = "Sound DMA streams $hz bytes per second, whatever the note."

    fun sampleLoop(ins: WsInstrument): String = when {
        !ins.loop -> "Off: the sample plays once."
        ins.isDma -> "On: the whole sample repeats until the next note or OFF."
        else -> "On: it repeats from the loop start until the next note or OFF."
    }

    fun loopStart(ins: WsInstrument, frames: Int): String =
        (if (frames > 0) "The loop starts at frame ${ins.loopStart} of $frames." else "The loop starts at frame ${ins.loopStart}.") +
            if (ins.loop) "" else " Loop is off."

    fun backwards(ins: WsInstrument): String = if (ins.backwards) "On: from the last byte to the first." else "Off: from the first byte to the last."

    fun samples(edit: String, clear: String): String = "The song's samples. $edit makes this sound play the chosen one; $clear deletes it."

    const val SAMPLE_NAME = "The sample's name, up to 16 letters."

    fun add(edit: String): String = "$edit adds the starter kit or a .wav file, converted on the device."
}
