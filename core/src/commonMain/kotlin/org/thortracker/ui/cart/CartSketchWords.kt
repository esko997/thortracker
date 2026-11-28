package org.thortracker.ui.cart

import org.thortracker.model.ScaleKind

/**
 * Every sentence the Cartridge Sketch view shows, in one place: the line of words under the phrase's commands, which
 * says what the cursor is on, and the words that stand where a key has few chords or none. The original view's section
 * notes ("Hold to hear it arpeggiated", "marked: tones of the selected chord", where Insert writes) are here, with a
 * line for each setting and command, which the original left to the footer's hints. No sentence is longer than the
 * smallest canvas is wide (55 letters) unless a shorter one stands behind it.
 */
internal object CartSketchWords {
    /** The six settings, by [org.thortracker.editor.ViewController.SKETCH_FIELDS] index. */
    val SETTING = arrayOf(
        "The root of Sketch's key. The pattern keeps its own.",
        "The scale of Sketch's key. The pattern keeps its own.",
        "The tonal channel the pads sound on and Insert writes.",
        "The sound the pads play and Insert writes with.",
        "The octave the notes and new phrases start from.",
        "Shows the key's triads or the circle of fifths.",
    )

    const val CHORDS = "Hold to hear the arpeggio. Its tones are marked below."
    const val CHORDS_NONE = "Choose a scale to explore its chords."

    /** The circle, from the most it has to say to the least: the first that fits the line is shown. */
    val CIRCLE = arrayOf(
        "Outer ring major keys, inner ring relative minors. The Sketch key's IV and V are raised.",
        "Outer ring major keys, inner ring relative minors; IV and V raised.",
        "Outer ring major keys, inner ring relative minors.",
    )

    const val NOTES = "Hold to hear. Marked: the tones of the selected chord."
    const val NOTES_PLAIN = "Hold a note to hear it."

    const val ROLL = "Hold to loop the phrase at song tempo."
    const val LENGTH = "How many rows the phrase has, from 4 to 16."

    /** By [org.thortracker.model.PhraseRhythm] and [org.thortracker.model.PhraseMotion]. */
    val RHYTHM = arrayOf(
        "Sparse: at most one note every four rows.",
        "Even: every other row, with an extra note now and then.",
        "Syncopated: three, three and two, with pickups.",
    )
    val MOTION = arrayOf(
        "Steps: mostly neighbouring scale tones.",
        "Leaps: thirds and wider, often turning back.",
        "Rising: the line never steps down.",
        "Falling: the line never steps up.",
    )

    const val ANOTHER = "A new phrase with these settings."
    const val KEEP_RHYTHM = "Turn on to have Vary keep the rhythm."
    const val KEEPS_RHYTHM = "On: Vary keeps the rhythm and finds new pitches."
    const val KEEP_PITCHES = "Turn on to have Vary keep the notes."
    const val KEEPS_PITCHES = "On: Vary keeps the notes and finds a new rhythm."
    const val FROM_COPIED = "Makes the phrase from the first copied channel."

    /** Chord tones: off, on with no chord in the key to follow, or on. */
    fun chordTones(on: Boolean, chord: Boolean): String = when {
        !on -> "Off: strong rows may land on any scale tone."
        !chord -> "This key has no chord for strong rows to land on."
        else -> "Strong rows land on tones of the selected chord."
    }

    /** Vary, by what it is set to keep. */
    fun vary(keepsRhythm: Boolean, keepsPitches: Boolean): String = when {
        keepsRhythm -> "New pitches on the same rhythm."
        keepsPitches -> "The same notes on a new rhythm."
        else -> "Moves a few notes of this phrase."
    }

    /** Insert: where it writes. Built when the place changes, not per frame. */
    fun insert(pattern: String, row: String, channel: String): String = "Writes at pattern $pattern row $row on $channel. One undo step."

    /** In place of the chord plates when the key has no chords: a heading, and why, each from longest to shortest. */
    val NO_CHORDS = arrayOf("Choose a scale to explore chords", "Choose a scale for chords")
    val NO_CHORDS_WHY = arrayOf(
        "Chromatic keeps all 12 notes available. Tap here to choose a key.",
        "All 12 notes stay playable. Tap here to choose a key.",
        "All 12 notes stay playable. Tap to choose a key.",
        "Tap here to choose a key.",
    )

    /** Beside the plates of a scale that has fewer than seven chords: two lines, each from longest to shortest. */
    val FEW_CHORDS = arrayOf("Only triads made of this scale's own tones", "Only this scale's own triads", "Its own triads only")
    val FEW_CHORDS_WHY = arrayOf("No notes are added from outside the key", "No notes from outside the key", "")

    /** A scale's name in ten letters or fewer, for the setting's cell on the narrowest canvas; null when its own name is that short. */
    fun shortScale(kind: ScaleKind): String? = when (kind) {
        ScaleKind.NATURAL_MINOR -> "NAT MINOR"
        ScaleKind.HARMONIC_MINOR -> "HARM MINOR"
        ScaleKind.MELODIC_MINOR -> "MEL MINOR"
        ScaleKind.MAJOR_PENTATONIC -> "MAJOR PENT"
        ScaleKind.MINOR_PENTATONIC -> "MINOR PENT"
        ScaleKind.PHRYGIAN_DOMINANT -> "PHRYG DOM"
        ScaleKind.DOUBLE_HARMONIC -> "DBL HARM"
        ScaleKind.HUNGARIAN_MINOR -> "HUNG MINOR"
        ScaleKind.MIYAKO_BUSHI -> "MIYAKO"
        else -> null
    }
}
