package org.thortracker.system.vsu

import org.thortracker.backend.VsuPlayerImage
import org.thortracker.system.vsu.VsuInstrumentView.Page
import org.thortracker.system.vsu.VsuInstrumentView.Row

/**
 * Every sentence the Virtual Boy Sound screen's description line can show, and the short capitals its lists, chips
 * and eyes use. Where the editor already has the wording ([VsuSoundMacros.hint], [VsuInstrumentView.ignored], the
 * help pages, the row texts of [VsuInstrumentPainter]) it is reused or shortened to two lines of the smallest canvas;
 * nothing here says more than the original does.
 */
internal object VsuCartSoundWords {
    /** The setting rows' labels in capitals, by [Row]. */
    val ROW = Array(Row.entries.size) { Row.entries[it].label.uppercase() }

    /** The pages by [Page], long, short and shortest, for the tabs on the headset's brow. */
    val PAGE = arrayOf("SOUND", "SWEEP/MOD", "PITCH SWEEP")
    val PAGE_SHORT = arrayOf("SOUND", "SWP/MOD", "PITCH")
    val PAGE_TINY = arrayOf("SND", "W5", "PITCH")

    val LANES = VsuCartVisor.LAMPS
    val LANE = arrayOf("WAVE 1", "WAVE 2", "WAVE 3", "WAVE 4", "WAVE 5", "NOISE")
    val OFF_ON = arrayOf("OFF", "ON")
    val DOWN_UP = arrayOf("DOWN", "UP")
    val FUNCTION = arrayOf("SWEEP", "MOD")
    val CLOCK = arrayOf("FAST", "SLOW")
    val WAVES = arrayOf("1", "2", "3", "4", "5")
    val TAPS = Array(VsuPlayerImage.TAP_MAX + 1) { it.toString() }

    /** A Sound control's title where it is narrow, and the short form of a value that is too long for it. */
    fun shortTitle(title: String): String = if (title == "LISTEN LANE") "LANE" else title

    fun shortValue(value: String): String = when {
        value == "TABLE ONCE" -> "ONCE"
        value == "TABLE LOOP" -> "LOOP"
        value.startsWith("TEXTURE ") -> "TEX " + value.substring(8)
        value.endsWith(" / 15") -> value.substring(0, value.length - 5)
        else -> ""
    }

    /** A sentence ends in a full stop; the editor's hints do not all bring one. */
    fun sentence(text: String): String = if (text.isEmpty() || text.last() == '.' || text.last() == '…') text else "$text."

    /** Why [row] does nothing on [lane], in a few capitals for an eye; [VsuInstrumentView.ignored] says it in full. */
    fun ignoredShort(row: Row, lane: Int): String = when {
        row == Row.WAVE -> "NOISE PLAYS NO WAVE"
        row == Row.NOISE_TAP -> "NOISE LANE ONLY"
        row in VsuInstrumentView.WAVE5_ROWS && lane != VsuRules.SWEEP_LANE -> WAVE5_ONLY
        row == Row.LENGTH -> "AUTO LENGTH IS OFF"
        row == Row.FM_REPEAT -> "MODULATION ONLY"
        row == Row.FM_DIRECTION || row == Row.FM_SHIFT -> "SWEEP ONLY"
        else -> "ENVELOPE IS OFF"
    }

    /** An eye's warnings and reasons, each with the two lines it is set on where one line is too wide. */
    const val SILENT = "SILENT: SWEEP OVERFLOW"
    const val WAVE5_ONLY = "WAVE 5 ONLY"
    private val LINES = arrayOf(
        arrayOf(SILENT, "SILENT:", "OVERFLOW"), arrayOf(WAVE5_ONLY, "WAVE 5", "ONLY"),
        arrayOf("NOISE PLAYS NO WAVE", "NOISE PLAYS", "NO WAVE"), arrayOf("NOISE LANE ONLY", "NOISE LANE", "ONLY"),
        arrayOf("AUTO LENGTH IS OFF", "AUTO LENGTH", "IS OFF"), arrayOf("MODULATION ONLY", "MODULATION", "ONLY"),
        arrayOf("SWEEP ONLY", "SWEEP", "ONLY"), arrayOf("ENVELOPE IS OFF", "ENVELOPE", "IS OFF"),
    )

    /** [text] (one of the warnings above) as [whole, first line, second line]; looked up without making anything. */
    fun lines(text: String): Array<String> {
        for (l in LINES) if (l[0] === text || l[0] == text) return l
        return LINES[0]
    }

    /** The full reason [why] (from [VsuInstrumentView.ignored]) as the description says it. */
    fun ignored(row: Row, lane: Int, why: String): String {
        val onLane = row == Row.WAVE || row == Row.NOISE_TAP || (row in VsuInstrumentView.WAVE5_ROWS && lane != VsuRules.SWEEP_LANE)
        return if (onLane) "Ignored on ${VsuRules.CHANNEL_NAMES[lane]}: $why." else "Ignored: $why."
    }

    const val EMPTY_SOUND = "An empty slot. Any control makes the sound the eyes show here."
    const val LISTEN = "The lane Listen plays this sound on: Wave 1-5 from D#2 up, or Noise."
    val LANE_NAME = VsuRules.CHANNEL_NAMES.toTypedArray()

    /**
     * What Listen's [note] really sounds at on [lane], [hz] and [cents] from 12-TET, and A-4 there ([a4], [a4Cents]);
     * on Noise the rate its shift register steps at.
     */
    fun listen(note: String, lane: String, hz: String, a4: String, cents: String, a4Cents: String, noise: Boolean): String =
        if (noise) "$note on Noise steps its shift register at $hz; A-4 at $a4."
        else "$note on $lane is $hz ($cents); A-4 there is $a4 ($a4Cents)."
    const val PAGE_SOUND = "The wave, the hardware envelope and length, and the Noise lane's tap."
    const val PAGE_WAVE5 = "Wave 5's hardware sweep or modulation table. Only Wave 5 has them."
    const val PAGE_PITCH = "The player's pitch sweep: from a start toward an end, on any lane."
    const val WAVE = "Which of the song's five shared waves it plays; the Wave view draws them."
    const val LEVEL = "The level the note starts at, 0 to 15; the envelope steps from here."
    const val ENVELOPE = "On: the level steps once every step time. Off: the level holds."
    const val DIRECTION = "Decays steps down toward 0; grows steps up toward 15."
    const val REPEAT = "On: at the end the envelope starts again from the start level."
    const val AUTO_LENGTH = "On: the hardware stops the note after its length. Off: until OFF."
    const val NOISE_TAP = "The shift register's tap: 0 is white noise, 7 the most tonal (28 steps)."
    const val FM_ON = "Wave 5's hardware frequency unit, sweep or modulation, on or off."
    const val FM_SWEEP = "Sweep: every interval F moves by F>>shift, up or down."
    const val FM_MODULATION = "Modulation: the song's 32-step table is added to F, a step an interval."
    const val FM_REPEAT = "On: the modulation table loops. Off: it holds its last value."
    const val FM_CLOCK = "The unit's clock: 0.96 ms or 7.68 ms an interval step."
    const val FM_INTERVAL = "Clock steps between changes, 1 to 7; at 0 the unit never steps."
    const val FM_DIRECTION = "Up raises the pitch; past F 2047 the hardware stops Wave 5."
    const val FM_SHIFT = "Each step moves F by F>>shift: the bigger the shift, the gentler."
    const val SWEEP_START = "Each note starts this many semitones from its own pitch."
    const val SWEEP_END = "Then moves toward this many semitones from its pitch, and holds."
    const val SWEEP_SPEED = "Sixteenths of a semitone a tick, 50 ticks a second; 0 is no sweep."
    const val SWEEP_OFF = "No speed, so no sweep: setting a start or an end gives it one."

    fun preset(editLr: String): String = "A starting sound: $editLr steps through them. Some move Listen to their lane."

    /** "Laser: Wave 5, voiced at C-7." for a sound that is a preset as it stands. */
    fun presetIs(name: String, category: String, note: String?): String = "$name: $category" + (if (note == null) "." else ", voiced at $note.")

    fun presetSteps(editLr: String): String = "$editLr steps through them."

    fun wave5Preset(editLr: String): String = "A Wave 5 starting sound: $editLr steps through the sweeps and the vibrato."

    fun interval(ms: String): String = "One level step every $ms: (step time + 1) × 15.36 ms."

    fun length(ms: String): String = "The hardware stops the note after $ms: (length + 1) × 3.84 ms."

    /** Sweeping up, Wave 5 notes from [note] up stop at once; [off] when the unit is not running. */
    fun overflow(note: String, off: Boolean): String =
        "Sweeping up, Wave 5 notes from $note up stop at once" + if (off) ", even with the sweep off." else "."
}

