package org.thortracker.system.tia

import org.thortracker.system.tia.TiaInstrumentView.Row

/**
 * Every sentence the Atari 2600 Sound screen's description line can show, and the short capitals its lists and
 * chips use, in one place. Where the editor already has the wording ([TiaSoundMacros.hint],
 * [TiaInstrumentView.envelopeSummary], the row texts of [TiaInstrumentPainter]) it is reused or shortened to two
 * lines of the smallest canvas; nothing here says more than the original does.
 */
internal object TiaCartWords {
    const val MODE = "Two faces of one sound: Sound for musical choices, Advanced for every step."
    const val NAME = "The sound's name, up to 16 letters."
    const val LISTEN = "The channel Listen plays this sound on."
    const val TONAL = "Tonal: the note picks the nearest divider, so most notes land a little off."
    const val RAW = "Raw: the note is the divider. C-0 is AUDF 31, one step up per semitone."

    /** The sixteen AUDC values in a few capitals, for a list row. */
    val WAVE = arrayOf(
        "DC", "POLY 4", "15→POLY4", "P5→POLY4", "DIV 2", "DIV 2", "DIV 31", "POLY 5→2",
        "NOISE", "POLY 5", "DIV 31", "DC", "DIV 6", "DIV 6", "DIV 93", "POLY 5÷6",
    )

    /** The Sound face's four controls, and the shorter word where a control is narrow. */
    val CONTROL = arrayOf("CHARACTER", "TRACKING", "CONTOUR", "STEP MOTION")
    val CONTROL_SHORT = arrayOf("CHARACTER", "TRACKING", "CONTOUR", "MOTION")

    /** Tracking's two choices: on the chips, and as the value in full and in short. */
    val TRACKING_CHIP = arrayOf("NOTE", "STEP")
    val TRACKING = arrayOf("NEAREST NOTE", "DIVIDER STEPS")
    val TRACKING_SHORT = arrayOf("NEAREST", "DIVIDER")

    val PAGE = arrayOf("VOLUME", "ARPEGGIO", "PITCH", "WAVEFORM SEQ", "PITCH GUIDE")
    val PAGE_SHORT = arrayOf("VOL", "ARP", "PITCH", "WAVE", "GUIDE")

    val PITCH_MODES = arrayOf("TONAL", "RAW")
    val RELATIVE = arrayOf("ABSOLUTE", "RELATIVE")

    fun slot(edit: String): String = "The 64 sound slots. $edit makes a sound in an empty one, or picks this one to enter."

    fun emptySlot(edit: String): String = "An empty slot. $edit on Slot or on any setting makes a sound here."

    /** What a Sound control is doing: the editor's own hint, in a sentence. */
    fun control(ins: TiaInstrument, n: Int): String = TiaSoundMacros.hint(ins, n)

    /** The waveform in words, with the notes it reaches on the song's TV standard. */
    fun waveform(ins: TiaInstrument, region: TiaRegion): String {
        val w = TiaRules.WAVEFORMS[ins.waveform and 15]
        val audc = TiaRules.audcText(ins.waveform)
        val span = TiaRules.reach(region, ins.waveform)?.let { "${TiaSystem.noteText(it.first)}..${TiaSystem.noteText(it.last)} on ${region.label}" } ?: "no pitch"
        return if (ins.waveforms.values.isNotEmpty()) "AUDC $audc, $span. The waveform sequence picks the AUDC per frame."
        else "AUDC $audc, ${w.long.substringBefore(" (as")}. Reaches $span.".replace("Reaches no pitch", "No pitch")
    }

    fun preset(editLr: String, edit: String): String = "A starting sound. $editLr steps through them, $edit lists them all."

    /** One line per envelope: what the player does with it ([TiaInstrumentView.envelopeSummary], cut to fit). */
    fun envelope(kind: TiaEnvelopeKind, raw: Boolean): String = when (kind) {
        TiaEnvelopeKind.VOLUME -> "AUDV 0-15 per frame; empty is 15. A release point makes OFF a release."
        TiaEnvelopeKind.ARPEGGIO -> if (raw) "Semitones added to the note per frame: divider steps on a raw sound." else "Semitones added to the note per frame."
        TiaEnvelopeKind.PITCH -> if (raw) "Raw sounds ignore the pitch envelope." else "Sixty-fourths of a semitone per frame, heard where they cross a divider."
        TiaEnvelopeKind.WAVEFORM -> "The AUDC played each frame; empty plays the sound's Waveform. Steps mute Wxx."
    }

    fun length(kind: TiaEnvelopeKind, size: Int, ms: Int): String = when {
        size > 0 -> "The envelope has $size step${if (size == 1) "" else "s"}, one a frame: $ms ms."
        kind == TiaEnvelopeKind.VOLUME -> "Empty: the sound plays at full volume."
        kind == TiaEnvelopeKind.WAVEFORM -> "Empty: the sound's own waveform plays."
        else -> "Empty: this envelope is not used."
    }

    fun loop(env: TiaEnvelope): String =
        if (env.loop < 0) "No loop: the last value holds while the note is held." else "The steps from ${env.loop} on repeat while the note is held."

    fun release(ins: TiaInstrument, kind: TiaEnvelopeKind, env: TiaEnvelope): String = when {
        env.release < 0 && kind == TiaEnvelopeKind.VOLUME -> "No release point: OFF stops the note."
        env.release < 0 -> "No release point: the envelope holds through OFF."
        kind == TiaEnvelopeKind.VOLUME -> "OFF releases the note: the steps from ${env.release} on play out."
        ins.volume.release < 0 -> "At step ${env.release}, but used only when the volume envelope has a release."
        else -> "After OFF the steps from ${env.release} on play out."
    }

    fun relative(ins: TiaInstrument): String = when {
        ins.raw -> "Raw sounds ignore the pitch envelope."
        ins.relativePitch -> "Relative: the offsets add up, frame after frame."
        else -> "Absolute: every step is an offset from the note."
    }

    fun dividers(edit: String, region: TiaRegion, raw: Boolean): String =
        if (raw) "Raw: C-0 plays AUDF 31 and each semitone up plays the next. $edit plays one."
        else "The waveform's 32 dividers on ${region.label}, each beside its nearest note. $edit plays one."

    /** The setting rows' labels in capitals, by [Row]. */
    val ROW = Array(Row.entries.size) { Row.entries[it].label.uppercase() }
}
