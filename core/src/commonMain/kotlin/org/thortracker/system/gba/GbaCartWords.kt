package org.thortracker.system.gba

import org.thortracker.system.gba.GbaSoundView.Row

/**
 * What the GBA Sound screen says, in the Cartridge look's wording: labels in capitals, the description line in
 * sentence case. Every description fits the two lines of the smallest canvas (the tests set each one).
 */
internal object GbaCartWords {
    /** The Advanced rows' labels, by [Row] ordinal. */
    val ROW = Array(Row.entries.size) {
        when (Row.entries[it]) {
            Row.MODE -> "EDITOR"
            Row.NAME -> "NAME"
            Row.PAGE -> "PAGE"
            Row.LISTEN -> "LISTEN ON"
            Row.KEY -> "KEY"
            Row.SAMPLE -> "SAMPLE"
            Row.MAP -> "KEY PLAYS"
            Row.VOLUME -> "VOLUME"
            Row.PAN -> "PAN"
            Row.ROOT -> "ROOT NOTE"
            Row.RATE -> "SOURCE RATE"
            Row.TUNE -> "FINE TUNE"
            Row.LOOP -> "LOOP"
            Row.LOOP_START -> "LOOP FROM"
            Row.LOOP_END -> "LOOP TO"
            Row.TOOLS -> "TOOLS"
            Row.ENABLED -> "ENVELOPE"
            Row.POINT -> "POINT"
            Row.TICK -> "TICK"
            Row.VALUE -> "LEVEL"
            Row.SUSTAIN -> "SUSTAIN"
            Row.ENV_LOOP_START -> "LOOP FROM"
            Row.ENV_LOOP_END -> "LOOP TO"
            Row.ADD_POINT -> "ADD POINT"
            Row.REMOVE_POINT -> "DELETE POINT"
            Row.FADEOUT -> "FADE AFTER OFF"
        }
    }

    /** The Sound face's controls, left to right, as the D-pad walks them; a short label where the long one does not fit. */
    val CONTROL = arrayOf("KEY", "SAMPLE", "PLAYS", "VOLUME", "PAN", "LOOP", "TOOLS")
    val CONTROL_SHORT = arrayOf("KEY", "SMPL", "PLAYS", "VOL", "PAN", "LOOP", "TOOLS")

    /** Page tabs on the shell, long and short, and how the Page row names them. */
    val PAGE = arrayOf("SAMPLE", "KEY MAP", "VOLUME", "PAN")
    val PAGE_SHORT = arrayOf("SMP", "KEYS", "VOL", "PAN")
    val PAGE_ROW = arrayOf("SAMPLE", "KEY MAP", "VOLUME ENV", "PAN ENV")

    val OFF_ON = arrayOf("OFF", "ON")

    /** The Sound face's loop chips: the note plays on once, or turns back. */
    val LOOP_PICTURES = arrayOf("→", "↻")
    val LANES = arrayOf("1", "2", "3", "4", "5", "6", "7", "8")

    const val MODE = "Sound shows the sampler at a glance. Advanced shows every setting."
    const val NAME = "The sound's name. Tap A to type it, or hold A and use the D-pad to spell it."
    const val EMPTY = "This slot plays nothing yet. Tools adds a WAV or an original sample."
    const val NO_SAMPLES = "The song has no samples yet. Tools imports a WAV or makes an original one."

    fun key(key: String, plays: String?): String =
        if (plays == null) "Listen and Plays use key $key. It is silent." else "Listen and Plays use key $key. It plays $plays."

    fun sample(index: Int, count: Int): String = "Sample $index of $count in the library: the one on screen, which Plays maps."

    fun map(key: String): String = "What key $key plays: a library sample, or silence. 16 at most per sound."

    fun shared(users: Int): String = if (users > 1) " Shared by $users sounds." else ""

    fun volume(users: Int) = "Sample volume, 0 to 64.${shared(users)}"
    fun pan(users: Int) = "Sample pan: 0 left, 128 centre, 255 right. Maxmod rounds odd values.${if (users > 1) " Shared." else ""}"
    fun loop(users: Int) = "Forward loop: a held note repeats the marked frames. Off plays once.${if (users > 1) " Shared." else ""}"
    fun loopStart(users: Int) = "The loop's first frame; drag its edge on the screen.${shared(users)}"
    fun loopEnd(users: Int) = "The frame after the loop's last. Drag the edge on screen.${shared(users)}"
    fun root(users: Int) = "The key that plays the sample at its source rate.${shared(users)}"
    fun rate(users: Int) = "Source frames a second: sets the pitch. Tools resamples and keeps it.${if (users > 1) " Shared." else ""}"
    fun tune(users: Int) = "Fine tuning, in 128ths of a semitone.${shared(users)}"

    fun tools(kib: Int) = "Import a WAV, make an original sample, trim, fade, resample: $kib of 512 KiB."

    const val PAGE_TEXT = "What the screen shows: the sample, the key map, or an envelope."
    const val LISTEN = "The lane Listen plays on: one of the eight voices Maxmod mixes."

    /** The strip of the 64 slots; [edit] is the button that picks one to enter. It builds a string. */
    fun slot(edit: String): String = "The 64 sound slots. $edit picks this one to enter."
    const val KEYMAP_KEY = "The key the map's cursor is on, and the note Listen plays. Tap a key."

    fun enabled(pan: Boolean) = if (pan) "Whether the pan envelope moves notes across. Off: the sample's pan." else
        "Whether the volume envelope shapes notes. Off: the sample's volume, cut at OFF."

    const val POINT = "The point the rows below edit. Drag a point on the screen."
    const val TICK = "When the point falls, in ticks from the note's start. Point 0 stays at 0."
    fun value(pan: Boolean) = if (pan) "The point's pan: 0 left, 32 centre, 64 right." else "The point's level, 0 to 64."
    const val SUSTAIN = "A held note waits at this point until OFF. B turns it off."
    const val ENV_LOOP = "The envelope repeats from the first loop point to the last until OFF."
    const val ADD_POINT = "Adds a point 12 ticks after the last. An envelope has 12 at most."
    const val REMOVE_POINT = "Deletes the selected point. The first point stays, and two at least."
    const val FADEOUT = "How fast a note fades after OFF, in steps of 32. 0 never fades."

    /** The mixer's step at a key, as the lens shows it. */
    fun step(key: String, step: Double): String {
        if (step <= 0.0) return "$key: OUT OF RANGE"
        val hundredths = (step * 100 + 0.5).toInt()
        return "$key STEP ${hundredths / 100}.${(hundredths % 100).toString().padStart(2, '0')}"
    }

    /** What the lens shows, in a sentence for the Key's description. */
    fun stepSentence(step: Double): String = when {
        step <= 0.0 -> " Maxmod cannot play this pitch."
        step > 1.05 -> " The mixer skips frames there."
        step < 0.95 -> " The mixer holds each frame there."
        else -> ""
    }

    /** A count of frames as a time: milliseconds below a tenth of a second, then seconds to two places. */
    fun seconds(frames: Int, rate: Int): String {
        if (rate <= 0) return "—"
        if (frames.toLong() * 10 < rate) return "${(frames.toLong() * 1000 + rate / 2) / rate} MS"
        val hundredths = (frames.toLong() * 100 + rate / 2) / rate
        return "${hundredths / 100}.${(hundredths % 100).toString().padStart(2, '0')} S"
    }

    /** Bytes as the shortest honest size: bytes below 1 KB, then KB to one place. */
    fun bytes(n: Int): String = if (n < 1024) "$n B" else {
        val tenths = (n.toLong() * 10 + 512) / 1024
        if (tenths >= 1000) "${tenths / 10} KB" else "${tenths / 10}.${tenths % 10} KB"
    }

    fun two(n: Int): String = if (n in 0..9) "0$n" else n.toString()
}
