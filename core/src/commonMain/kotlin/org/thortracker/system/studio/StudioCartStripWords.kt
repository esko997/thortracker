package org.thortracker.system.studio

/**
 * The plain words of the Cartridge Track strip's description line: one or two sentences about whatever the cursor is
 * on. Where a thing is said two ways, the longer is used when it fits the box's two lines and the shorter otherwise.
 */
internal object StudioCartStripWords {
    const val ROUTE = "Switch to another track or a return, add a track or a return, or clone this track."
    const val ROUTE_SHORT = "Switch track or return, add one, or clone this track."

    const val USB = "This track sends MIDI over USB, so its strip is inactive. Change that under Files, Studio tracks."
    const val USB_SHORT = "A USB MIDI track: its strip is inactive. See Files, Studio tracks."

    const val INPUTS = "Tracks reach this return through their sends, after their faders. Open to list them."
    const val INPUTS_SHORT = "Tracks reach this return through their sends. Open to list them."

    const val EMPTY = "An empty socket. Add a delay, drive, bitcrusher, reverb or chorus to the chain."
    const val EMPTY_SHORT = "An empty socket. Add a pedal to the chain."

    const val GAIN = "How loud the track leaves its strip. 100% changes nothing; 200% doubles it."
    const val GAIN_SHORT = "How loud the track leaves its strip. 100% changes nothing."
    const val RETURN_GAIN = "How loud this return comes back into the mix. 100% changes nothing."
    const val PAN = "Where the track sits between the left and right speakers."

    const val WRITE = "Write a control of this track into the pattern, or bind one to a letter from E to Z."
    const val WRITE_SHORT = "Write a control into the pattern, or bind one to a letter E to Z."

    const val BACK = "Back to the whole strip."
    const val ENGAGED = "The pedal is in the signal. Open to bypass it; its settings are kept."
    const val BYPASSED = "The pedal is bypassed and the signal passes it by. Open to engage it."
    const val OPTIONS = "Move the pedal earlier or later, copy or paste its settings, load a preset, reset or remove it."
    const val OPTIONS_SHORT = "Move, copy, paste, load a preset, reset or remove this pedal."

    fun source(slot: String, name: String) = "Instrument $slot, $name, plays into this strip. Open it in the sound editor."
    fun sourceShort(slot: String) = "Instrument $slot plays into this strip. Open it in the sound editor."

    fun send(bus: Char) = "How much of this track, after its fader, is sent to Return $bus."
    fun sendMissing(bus: Char) = "Return $bus does not exist yet. Open to create it, then send this track to it."

    fun insert(number: Int, kind: String, bypassed: Boolean, summary: String) =
        "Insert $number: $kind, ${if (bypassed) "bypassed" else "on"}. $summary. Open its controls."
    fun insertShort(number: Int, kind: String, bypassed: Boolean) =
        "Insert $number: $kind, ${if (bypassed) "bypassed" else "on"}. Open its controls."

    /** [letters] are the bound effect letters in order, such as "E" or "E, F and G". */
    fun bound(letters: String, one: Boolean) =
        if (one) "Letter $letters writes one of this track's controls from the pattern. Open to add or manage them."
        else "Letters $letters write this track's controls from the pattern. Open to add or manage them."
    const val BOUND_SHORT = "Write a control into the pattern, or manage the letters that do."

    /** What one control of a pedal does. Every pedal control has a sentence; an unknown one says nothing. */
    fun parameter(kind: StudioKind, id: Int): String = when (kind) {
        StudioKind.DELAY -> when (id) {
            0 -> "What sets the echo time: a note length at the song's tempo, or milliseconds."
            1 -> "The gap between echoes, used when Clock is Milliseconds."
            2 -> "How much of each echo feeds the next. More gives a longer trail."
            3 -> "Echoes above this frequency are dulled a little more each time round."
            4 -> "How loud the echoes are beside the dry signal."
            else -> ""
        }
        StudioKind.DRIVE -> when (id) {
            0 -> "How hard the signal is pushed into saturation."
            1 -> "The driven signal above this frequency is softened."
            2 -> "The level after the drive, to make up for what it added."
            else -> ""
        }
        StudioKind.CRUSHER -> when (id) {
            0 -> "How many bits each sample keeps. Fewer bits sound grittier."
            1 -> "How often the signal is sampled and held. Lower rates ring and alias."
            2 -> "How much of the crushed signal replaces the clean one."
            3 -> "The level after the crusher."
            else -> ""
        }
        StudioKind.REVERB -> when (id) {
            0 -> "The size of the room. A larger one spreads its reflections out."
            1 -> "How long the room rings before it has died away."
            2 -> "Reflections above this frequency die away sooner."
            3 -> "The pause before the room answers."
            4 -> "How loud the room is beside the dry signal."
            else -> ""
        }
        StudioKind.CHORUS -> when (id) {
            0 -> "How fast the two copies sweep, left against right."
            1 -> "How far the copies sweep away from the dry signal."
            2 -> "How loud the copies are beside the dry signal."
            else -> ""
        }
        else -> ""
    }

    fun writes(letters: String) = if (letters.contains(',')) " Letters $letters write it from the pattern." else " Letter $letters writes it from the pattern."

    /** Every fixed sentence, for the test that sets them in the typeface. */
    val ALL = listOf(ROUTE, ROUTE_SHORT, USB, USB_SHORT, INPUTS, INPUTS_SHORT, EMPTY, EMPTY_SHORT, GAIN, GAIN_SHORT, RETURN_GAIN, PAN,
        WRITE, WRITE_SHORT, BACK, ENGAGED, BYPASSED, OPTIONS, OPTIONS_SHORT, BOUND_SHORT)
}
