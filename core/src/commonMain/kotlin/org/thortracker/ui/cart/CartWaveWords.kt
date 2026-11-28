package org.thortracker.ui.cart

import org.thortracker.editor.EditorSession.Companion.hex2

/**
 * The wording every chip's Wave screen shares: the sentences for the tools all of them have, the lettering of the
 * tool that gives the wave to a sound, and the header's words for who plays a table. A chip's own sentences (its
 * resolution, its own tools) are beside its painter.
 */
internal object CartWaveWords {
    /** The four shapes a chip without a list of built-in ones makes with a tool each. */
    const val SINE = "Sine: replaces the wave with one smooth cycle."
    const val TRIANGLE = "Triangle: replaces the wave with a straight rise and fall."
    const val SAW = "Saw: replaces the wave with a ramp that rises, then drops."
    const val SQUARE = "Square: replaces the wave with half high, then half low."

    const val INVERT = "Invert: turns the wave upside down."
    const val SHIFT_LEFT = "Shift left: every sample moves one step earlier. The first wraps round."
    const val SHIFT_RIGHT = "Shift right: every sample moves one step later. The last wraps round."
    const val SMOOTH = "Smooth: softens the wave by averaging each sample with its neighbours."

    /** The tools of a chip whose song keeps its own list of waves: a stepper through the built-in shapes, add and delete. */
    const val SHAPE = "Shape: replaces the wave with the next built-in shape."
    const val NEW = "New wave: adds a wave to the song, a sine to start from."
    const val DELETE = "Delete wave: removes this wave. Sounds that play it move to the one before."
    const val NO_WAVES = "New wave adds one: tone sounds play the song's waves."
    val NEW_CHIP = arrayOf("NEW", "NEW WAVE")
    val DELETE_CHIP = arrayOf("DEL", "DELETE", "DELETE WAVE")

    /** The lettering of the tools that are the same word on every chip, shortest first. */
    val INVERT_CHIP = arrayOf("INVERT")
    val LEFT_CHIP = arrayOf("←", "← SHIFT")
    val RIGHT_CHIP = arrayOf("→", "SHIFT →")
    val SMOOTH_CHIP = arrayOf("SMOOTH")

    private const val SOUNDS = 256

    /** The lettering of "Use in sound nn" for every sound number, shortest first. */
    private val USE_CHIP = Array(SOUNDS) { arrayOf("USE ${hex2(it)}", "USE IN ${hex2(it)}", "USE IN SOUND ${hex2(it)}") }
    private val USE = Array(SOUNDS) { "Use in sound ${hex2(it)}: sound ${hex2(it)} will play this wave." }

    fun useChip(sound: Int): Array<String> = USE_CHIP[sound.coerceIn(0, SOUNDS - 1)]

    fun use(sound: Int): String = USE[sound.coerceIn(0, SOUNDS - 1)]

    /** What tool [tool] of a [CartSongWavePainter] does; [target] is the sound Use in sound assigns to. */
    fun songTool(tool: Int, target: Int): String = when (tool) {
        CartSongWavePainter.SHAPE -> SHAPE
        CartSongWavePainter.INVERT -> INVERT
        CartSongWavePainter.SHIFT_LEFT -> SHIFT_LEFT
        CartSongWavePainter.SHIFT_RIGHT -> SHIFT_RIGHT
        CartSongWavePainter.SMOOTH -> SMOOTH
        CartSongWavePainter.USE -> use(target)
        CartSongWavePainter.NEW -> NEW
        else -> DELETE
    }

    /**
     * Fills [detail] with who plays a table, from longest to shortest wording: [users] are the numbers of the sounds
     * that do, [before] is put in front of every wording that has room for it (the chip's name, a shape's name) and
     * [after] behind the longer ones (how many tables the song has); either may be empty.
     */
    fun usage(detail: Array<String>, users: List<Int>, before: String = "", after: String = "") {
        val lead = if (before.isEmpty()) "" else "$before · "
        val tail = if (after.isEmpty()) "" else " · $after"
        val count = users.size
        if (count == 0) {
            detail[0] = "${lead}NO SOUND PLAYS THIS WAVE$tail"
            detail[1] = "${lead}NO SOUND PLAYS IT$tail"
            detail[2] = "${lead}NOT PLAYED$tail"
            detail[3] = "NOT PLAYED"
            detail[4] = "×0"
        } else {
            val sounds = if (count == 1) "SOUND" else "SOUNDS"
            val list = users.joinToString(", ") { hex2(it) }
            detail[0] = "${lead}PLAYED BY $sounds $list$tail"
            detail[1] = "${lead}PLAYED BY $count $sounds$tail"
            detail[2] = "${lead}$count $sounds$tail"
            detail[3] = "$count $sounds"
            detail[4] = "×$count"
        }
    }
}
