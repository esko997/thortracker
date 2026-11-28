package org.thortracker.system.pokey

import org.thortracker.model.Song
import org.thortracker.system.nes.NesEnvelope
import org.thortracker.system.pokey.PokeyInstrumentView.Row

/**
 * Every sentence the POKEY Sound screen's description line can show, and the short capitals its lists and chips use,
 * in one place. Where the editor already has the wording ([PokeySoundMacros.hint], the row texts and the envelope
 * summaries of [PokeyInstrumentPainter], [PokeyInstrumentView.kindNote]) it is reused or shortened to two lines of
 * the smallest canvas; nothing here says more than the original does.
 */
internal object PokeyCartWords {
    const val MODE = "Two faces of one sound: Sound for musical choices, Advanced for every setting."
    const val NAME = "The sound's name, up to 16 letters."
    const val SAMPLE_NAME = "The sample's name, up to 16 letters."
    const val SOUND_PAGE = "The sound's settings, the channels a note of it takes and its real tuning."
    /** What the empty slot's screen says above READY, on each face. */
    const val SHAPE_TO_MAKE = "EMPTY SLOT: ANY CONTROL MAKES A SOUND"
    fun editToMake(edit: String): String = "EMPTY SLOT: ${edit.uppercase()} MAKES A SOUND"
    const val SAMPLE_PAGE = "The sample this sound plays and how, over the song's samples."

    /** The Sound face's six controls for a tone and for a sample sound, as [PokeySoundMacros] names them. */
    val TONE = Array(PokeySoundMacros.toneLabels.size) { PokeySoundMacros.toneLabels[it].uppercase() }
    val SAMPLE = Array(PokeySoundMacros.sampleLabels.size) { PokeySoundMacros.sampleLabels[it].uppercase() }

    /** The kinds as the Voice control and a narrow list have room to say them. */
    val VOICE = arrayOf("8-BIT", "16-BIT", "HI-PASS", "16+HP", "SAMPLES")

    /** The kinds in four letters, by [PokeyKind] ordinal: the Kind row's value where its chips take the room. */
    val KIND_BRIEF = arrayOf("8BIT", "16B", "HP", "16HP", "SMPL")
    val GRAIN = arrayOf("CLEAR", "BUZZ", "GATED", "RATTLE", "AIR", "STORM", "DC LEVEL")
    val CLOCK = arrayOf("SONG", "FAST")
    val CONTOUR = arrayOf("HELD", "PLUCK", "SWELL")
    val MOTION = arrayOf("SLOW PHASE", "PHASE", "HOLLOW", "THIN", "SAW")
    val IMPORT = "KIT / WAV…"

    val CHANNEL = arrayOf("1", "2", "3", "4")
    val ON_OFF = arrayOf("OFF", "ON")
    val PITCH_MODES = arrayOf("ABSOLUTE", "RELATIVE")

    /** A distortion on a chip, and in a narrow list. */
    val DISTORTION_LETTER = Array(PokeyDistortion.NAMES.size) { PokeyDistortion.NAMES[it] }
    val DISTORTION = arrayOf("0 NOISE", "2 GATED", "4 BUZZ", "6 GATED", "8 NOISE", "A PURE", "C BUZZ", "E PURE", "V LEVEL")

    /** A distortion step as the plot's title names it. */
    val STEP = Array(PokeyDistortion.RANGE.last + 1) { PokeyDistortion.label(it).uppercase().let { s -> if (it == PokeyDistortion.VOLUME_ONLY) "V VOLUME ONLY" else s } }

    val PAGE = arrayOf("SOUND", "VOLUME", "ARPEGGIO", "PITCH", "DISTORTION", "SAMPLE")
    val PAGE_SHORT = arrayOf("SND", "VOL", "ARP", "PITCH", "DIST", "SAMPLE")

    /** The setting rows' labels in capitals, by [Row]; a few are shortened so their values keep their room. */
    val ROW = Array(Row.entries.size) {
        when (Row.entries[it]) {
            Row.PARTNER_DIST -> "PART DIST"
            Row.PARTNER_VOL -> "PART VOL"
            Row.SAMPLE_NAME -> "ITS NAME"
            else -> Row.entries[it].label.uppercase()
        }
    }

    fun slot(edit: String): String = "The 64 sound slots. $edit makes a sound in an empty one, or picks this one to enter."

    fun emptySlot(edit: String): String = "An empty slot. $edit on Slot or on any setting makes a sound here."

    /** What a Sound control is doing: the editor's own hint. */
    fun control(song: Song, ins: PokeyInstrument, n: Int, lane: Int): String = PokeySoundMacros.hint(song, ins, n, lane)

    /** What Listen does with the sound: where it plays, and which channels it takes besides. */
    fun listen(ins: PokeyInstrument?, asked: Int): String {
        ins ?: return "The channel Listen plays this sound on."
        val kind = ins.kind
        if (asked !in kind.lanes) {
            val lane = kind.lanes.min()
            return "${kind.label} cannot play on POKEY ${asked + 1}: Listen plays it on POKEY ${lane + 1}."
        }
        val taken = kind.taken(asked).drop(1)
        return if (taken.isEmpty()) "The channel Listen plays this sound on." else "Listen plays on POKEY ${asked + 1} and also takes ${PokeyInstrumentView.channelsText(taken)}."
    }

    /** A kind in a sentence: where it plays and what a note of it takes ([PokeyInstrumentView.kindNote], shortened). */
    fun kind(kind: PokeyKind): String = when (kind) {
        PokeyKind.TONE -> "8-bit: one channel, any of POKEY 1-4. Coarse in the high notes."
        PokeyKind.JOINED -> "16-bit plays on POKEY 2, 4 and takes POKEY 1 or 3 as its low byte: fine pitch."
        PokeyKind.FILTERED -> "High-pass plays on POKEY 1, 2; POKEY 3 or 4 clocks its high-pass filter."
        PokeyKind.JOINED_FILTERED -> "16-bit high-pass plays on POKEY 2 and takes all four channels."
        PokeyKind.SAMPLE -> "Samples: 4-bit levels through volume only, on POKEY 1, 2 or 4."
    }

    fun preset(editLr: String): String = "A starting sound. $editLr steps through them."

    fun clock(song: Song, ins: PokeyInstrument, lane: Int): String {
        val base = PokeyInstrumentView.baseText(song)
        return when {
            !ins.fast -> "The song's base clock, $base (Song view, Kxx)."
            lane in ins.kind.fastLanes -> "1.79 MHz, the machine clock: exact high notes."
            else -> "1.79 MHz only on ${PokeyInstrumentView.channelsText(ins.kind.fastLanes)}: $base base on POKEY ${lane + 1}."
        }
    }

    fun filter(ins: PokeyInstrument): String = when {
        ins.difference -> "The clock counter is the tone's + ${ins.filterOffset}."
        ins.filterOffset in -2..2 -> "Offset ${PokeyRules.signed(ins.filterOffset)}: a slow phasing pulse."
        else -> "The clock counter is the tone's ${PokeyRules.signed(ins.filterOffset)}."
    }

    fun difference(ins: PokeyInstrument): String =
        if (ins.difference) "On: the note is the two rates' difference, the POKEY saw." else "Off: a high-pass pulse."

    fun partnerDistortion(ins: PokeyInstrument): String =
        "What the taken channels play: ${PokeyDistortion.label(ins.partnerDistortion)}." + if (ins.partnerVolume == 0) " Silent at volume 0." else ""

    fun partnerVolume(ins: PokeyInstrument): String =
        if (ins.partnerVolume == 0) "Volume 0: the taken channels are silent, the usual." else "The taken channels sound too, at ${ins.partnerVolume} of 15."

    fun pitchMode(ins: PokeyInstrument): String =
        if (ins.pitchRelative) "Relative: the pitch offsets add up every tick." else "Absolute: every pitch step is an offset from the note."

    /** One line per envelope: what the player does with it (the original's summary, cut to fit). */
    fun envelope(kind: PokeyEnvelopeKind): String = when (kind) {
        PokeyEnvelopeKind.VOLUME -> "Level 0-15 per tick; empty is 15. After OFF the release steps play out."
        PokeyEnvelopeKind.ARPEGGIO -> "Semitones added to the note per tick."
        PokeyEnvelopeKind.PITCH -> "Sixteenths of a semitone per tick; relative adds them up each tick."
        PokeyEnvelopeKind.DISTORTION -> "A E pure, C buzz, 2 6 gated, 8 noise, 0 4 poly noise, V level. Empty is A."
    }

    fun length(kind: PokeyEnvelopeKind, size: Int, ms: Int): String = when {
        size > 0 -> "The envelope has $size step${if (size == 1) "" else "s"}, one a tick: $ms ms."
        kind == PokeyEnvelopeKind.VOLUME -> "Empty: the sound plays at full volume."
        kind == PokeyEnvelopeKind.DISTORTION -> "Empty: A, a pure tone."
        else -> "Empty: this envelope is not used."
    }

    fun loop(env: NesEnvelope): String =
        if (env.loop < 0) "No loop: the last value holds while the note is held." else "The steps from ${env.loop} on repeat while the note is held."

    fun release(env: NesEnvelope): String = when {
        env.release < 0 -> "No release point: OFF releases nothing here."
        env.loop < 0 -> "Step ${env.release - 1} holds until OFF, then the steps from ${env.release} on play out."
        else -> "After OFF the steps from ${env.release} on play out."
    }

    fun sample(song: Song, ins: PokeyInstrument): String {
        val samples = song.pokey.samples
        val sample = samples.getOrNull(ins.sample)
        return when {
            samples.isEmpty() -> "The song has no samples yet: the Add row brings some."
            sample == null -> "Sample ${ins.sample + 1} is missing: choose another."
            else -> "The song sample this sound plays: ${sample.name.ifEmpty { "(unnamed)" }}, ${PokeySampleMenu.levels(sample.levels.size)}."
        }
    }

    fun root(ins: PokeyInstrument): String = "On ${PokeySystem.noteName(ins.root)} the sample plays at its rate; other notes bend it."

    fun rate(song: Song, ins: PokeyInstrument): String {
        val sample = song.pokey.samples.getOrNull(ins.sample)
        return "${ins.rate} levels a second on the root note" + (sample?.let { ": ${PokeySampleMenu.seconds(it.levels.size, ins.rate)}." } ?: ".")
    }

    fun sampleLoop(song: Song, ins: PokeyInstrument): String {
        val sample = song.pokey.samples.getOrNull(ins.sample)
        return when {
            ins.loop < 0 -> "Off: the sample plays once."
            sample == null -> "A held note loops back to level ${ins.loop}."
            else -> "A held note loops back to level ${ins.loop} of ${sample.levels.size}."
        }
    }

    fun samples(edit: String, clear: String): String = "The song's samples. $edit: this sound plays it. $clear deletes one no sound plays."

    fun add(song: Song): String = "Adds the starter kit or a .wav file. ${PokeySampleMenu.levels(maxOf(0, PokeySamples.free(song)))} free."
}
