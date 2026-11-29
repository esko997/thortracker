package org.thortracker.system.gb

/**
 * Every sentence the Game Boy Sound screen's description line can show, in one place. Wording the editor already has
 * is reused: [GbPulseMacros.describe] says what a musical choice sounds like and [SoundParam.help] what a register
 * does. The sentences written here cover what had none short enough for two lines.
 */
internal object GbCartWords {
    const val MODE = "Two faces of one patch: Sound for musical choices, Advanced for every register."
    const val SLOT = "The bank's 15 sound slots. Notes you enter play the chosen slot."
    const val BANK = "Pulse, wave or noise: each bank has 15 sounds for its own channels."
    const val NAME = "The sound's name, up to 24 letters."

    private val PULSE_LEAD = arrayOf(
        "The tone colour of the pulse.",
        "How the loudness moves.",
        "How long the shape lasts.",
        "Whether the pitch slides.",
    )
    private val WAVE = arrayOf(
        "The shared wave this sound plays. Draw on the display to reshape it.",
        "How loud the wave plays: mute, 25%, 50% or 100%.",
        "When the note is cut: after 125, 250 or 500 ms, or held until note/OFF.",
    )
    private val NOISE_LEAD = arrayOf("The grain of the noise.", PULSE_LEAD[1], PULSE_LEAD[2])
    private val GRAIN = arrayOf(
        "Air: a long hiss that never seems to repeat.",
        "Metal: a short loop with a buzzing, pitched ring.",
    )

    /** What Sound control [control] is for; empty when [state] says it all. */
    fun lead(kind: GbBank, control: Int): String = when (kind) {
        GbBank.PULSE -> PULSE_LEAD[control]
        GbBank.WAVE -> ""
        GbBank.NOISE -> NOISE_LEAD[control]
    }

    /** What Sound control [control] of [ins] is doing now. */
    fun state(ins: GbInstrument, control: Int): String = when (ins.kind) {
        GbBank.PULSE -> sentence(GbPulseMacros.describe(GbPulseControl.entries[control], ins))
        GbBank.WAVE -> WAVE[control]
        GbBank.NOISE -> when (control) {
            0 -> GRAIN[ins.noiseWidth and 1]
            // Noise shares the pulse envelope vocabulary, whose sentences are written for pulse sounds.
            else -> sentence(GbPulseMacros.describe(GbPulseControl.entries[control], ins.copy(kind = GbBank.PULSE)))
        }
    }

    /** What register setting [p] does. */
    fun register(p: SoundParam): String = when {
        // The typeface has no caret sign.
        p === SoundParams.sweepShift -> "Size of each sweep step: the period moves by period / 2 to the power of shift."
        else -> sentence(p.help)
    }

    /** [text] in the look's typeface: signs it lacks are spelt out. */
    fun plain(text: String): String = if (text.indexOf('±') < 0) text else text.replace("±", "+/-")

    private fun sentence(text: String): String = if (text.endsWith('.')) text else "$text."
}
