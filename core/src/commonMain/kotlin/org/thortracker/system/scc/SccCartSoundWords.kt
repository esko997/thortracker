package org.thortracker.system.scc

import org.thortracker.editor.EditorSession
import org.thortracker.system.nes.NesEnvelope
import org.thortracker.system.scc.SccInstrumentView.Row

/**
 * Every sentence the Konami SCC Sound screen's description line can show, and the short capitals its lists, chips
 * and display use, in one place. Where the editor already has the wording ([SccSoundMacros.hint],
 * [SccInstrumentView.envelopeSummary], the row texts of [SccInstrumentPainter], [SccCartWaveWords]) it is reused or
 * shortened to two lines of the smallest canvas; nothing here says more than the original does.
 */
internal object SccCartSoundWords {
    const val MODE = "Two faces of one sound: Sound for musical choices, Advanced for every step."
    const val NAME = "The sound's name, up to ${EditorSession.MAX_NAME} letters."

    /** The Sound face's five controls. */
    val CONTROL = arrayOf("WAVE", "CONTOUR", "GESTURE", "ATTACK", "LISTEN")
    val CONTOUR = Array(SccSoundMacros.contours.size) { SccSoundMacros.contours[it].uppercase() }
    val GESTURE = Array(SccSoundMacros.motions.size) { SccSoundMacros.motions[it].uppercase() }
    val ATTACK = arrayOf("FREE PHASE", "SAME PHASE")
    val ATTACK_SHORT = arrayOf("FREE", "SAME")

    /** A control whose setting is not one of its choices, and the Wave control of a sound that plays a sequence. */
    const val CUSTOM = "CUSTOM"
    const val SEQUENCE = "ADVANCED"

    val PAGE = Array(SccEnvelopeKind.entries.size) { SccEnvelopeKind.entries[it].label.uppercase() }
    val PAGE_SHORT = arrayOf("VOL", "ARP", "PITCH", "WAVE")

    val SWITCH = arrayOf("OFF", "ON")
    val PITCH_MODES = arrayOf("ABSOLUTE", "RELATIVE")

    /** The setting rows' labels in capitals, by [Row]. */
    val ROW = Array(Row.entries.size) { Row.entries[it].label.uppercase() }

    /** How the cartridge's wave RAMs are shared out, longest wording first: the display takes the first that fits. */
    val SHARED_RAM = arrayOf("SCC 4+5 SHARE ONE RAM", "4+5 SHARE ONE RAM", "4+5 SHARE A RAM", "4+5: ONE RAM", "4+5")
    val OWN_RAM = arrayOf("A WAVE RAM PER CHANNEL", "A RAM PER CHANNEL", "ONE RAM EACH", "")

    /** What the Sound face's Listen control says: on the SCC the two channels that share a RAM say so. */
    const val LISTEN_SCC = "The channel Listen plays on. SCC 4 and SCC 5 share one wave RAM."
    const val LISTEN_PLUS = "The channel Listen plays on. Every SCC+ channel has its own wave RAM."

    /** What a Sound control is doing: the editor's own hint, except where Listen stands on the shared RAM. */
    fun control(ins: SccInstrument, n: Int, variant: SccVariant, shared: Boolean): String = when {
        n != 4 -> SccSoundMacros.hint(n, ins)
        shared -> SccCartWaveWords.SHARED
        variant.sharedWave -> SccSoundMacros.hint(n, ins)
        else -> LISTEN_PLUS
    }

    fun slot(edit: String): String = "The 64 sound slots. $edit makes a sound in an empty one, or picks this one to enter."

    fun emptySlot(edit: String, editLr: String): String = "An empty slot. $edit on Slot makes a sound here; $editLr on Preset picks one."

    fun listen(variant: SccVariant, shared: Boolean): String = when {
        shared -> SccCartWaveWords.SHARED
        variant.sharedWave -> LISTEN_SCC
        else -> LISTEN_PLUS
    }

    fun preset(index: Int, editLr: String): String =
        if (index >= 0) "Starting sound ${index + 1} of ${SccPresets.ALL.size}. $editLr picks another; it plays the song's waves."
        else "A sound of your own. $editLr replaces it with a starting sound."

    fun restart(on: Boolean): String =
        if (on) "On: every note starts its wave at sample 0, so attacks sound the same."
        else "Off: the wave runs on from wherever the channel's counter is."

    /** One line per envelope: what the player does with it ([SccInstrumentView.envelopeSummary], cut to fit). */
    fun envelope(kind: SccEnvelopeKind, relative: Boolean, sharedFrames: Boolean): String = when (kind) {
        SccEnvelopeKind.VOLUME -> "Level 0-15 per tick, scaled by the channel volume (Cxx). Empty plays 15."
        SccEnvelopeKind.ARPEGGIO -> "Semitones added to the note per tick, -64 to +63. Empty adds none."
        SccEnvelopeKind.PITCH -> if (relative) "Sixteenths of a semitone per tick, added up tick after tick: a sweep."
            else "Sixteenths of a semitone per tick: every step is an offset from the note."
        SccEnvelopeKind.WAVE -> if (sharedFrames) "The wave each tick plays. Yellow frames are waves SCC 4 and 5 play in this song."
            else "The wave each tick plays: one step is a fixed wave, several a moving timbre."
    }

    fun length(kind: SccEnvelopeKind, size: Int, ms: Int): String = when {
        size > 0 -> "The envelope has $size step${if (size == 1) "" else "s"}, one a tick: $ms ms."
        kind == SccEnvelopeKind.VOLUME -> "Empty: the sound plays at volume 15 throughout."
        else -> "Empty: this envelope is not used."
    }

    fun loop(env: NesEnvelope): String =
        if (env.loop < 0) "No loop: the last value holds while the note is held." else "The steps from ${env.loop} on repeat while the note is held."

    fun release(env: NesEnvelope): String = when {
        env.release < 0 -> "No release point: OFF stops the note."
        env.loop < 0 -> "At step ${env.release}: holds step ${env.release - 1} until OFF, then plays on from here."
        else -> "At step ${env.release}: after OFF the steps from here play out."
    }

    fun mode(relative: Boolean): String =
        if (relative) "Relative: the offsets add up every tick, for sweeps." else "Absolute: every step is an offset from the note."
}
