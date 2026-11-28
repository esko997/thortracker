package org.thortracker.system.gb

import org.thortracker.editor.EditorSession.Companion.hex2

/** Every sentence the Game Boy Wave screen's description line can show: the drawing grid, and one for each tool. */
internal object GbCartWaveWords {
    const val GRID = "One cycle of the wave: 32 samples from 0 to F. Draw with the pen or a finger."

    private val TOOL = arrayOf(
        "Sine: replaces the wave with one smooth cycle.",
        "Triangle: replaces the wave with a straight rise and fall.",
        "Saw: replaces the wave with a ramp that rises, then drops.",
        "Square: replaces the wave with half high, then half low.",
        "Invert: turns the wave upside down.",
        "Shift left: every sample moves one step earlier. The first wraps round.",
        "Shift right: every sample moves one step later. The last wraps round.",
        "Smooth: softens the wave by averaging each sample with its neighbours.",
    )

    private val USE = Array(HugeRules.INSTRUMENT_SLOTS + 1) { "Use in sound ${hex2(it)}: wave sound ${hex2(it)} will play this wave." }

    /** What tool [tool] of [GbWaveView.TOOLS] does; [target] is the wave sound the last one assigns to. */
    fun tool(tool: Int, target: Int): String =
        if (tool in TOOL.indices) TOOL[tool] else USE[target.coerceIn(0, USE.size - 1)]
}
