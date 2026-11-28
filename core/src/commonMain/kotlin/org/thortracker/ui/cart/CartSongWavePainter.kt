package org.thortracker.ui.cart

import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.ui.PaneView

/**
 * The Wave view of a chip whose song keeps its own list of waves, all of one resolution, with the same eight tools
 * in the same order: the PC Engine and the WonderSwan. The tools are a stepper through the built-in shapes
 * ([shapes], named as the chip names them), the four changes every chip has, the assignment to the selected sound,
 * and adding and deleting a wave. A song may have no wave at all: the screen then says so and the plot is left out.
 *
 * A chip's painter gives the colours, the resolution ([bits]) and the sentence for its plot ([plot]), and says where
 * the waves are and which edits its view makes.
 */
internal abstract class CartSongWavePainter(
    v: PaneView, look: CartWaveLook, private val bits: CartWaveTable, shapes: List<String>, private val plot: String,
) : CartWavePainter(v, look, TOOLS) {
    internal companion object {
        /** The tools, in the order both chips' views list them. */
        const val SHAPE = 0
        const val INVERT = 1
        const val SHIFT_LEFT = 2
        const val SHIFT_RIGHT = 3
        const val SMOOTH = 4
        const val USE = 5
        const val NEW = 6
        const val DELETE = 7
        const val TOOLS = 8

        /** The most waves a song of either chip holds: one bit each of [usedWaves]. */
        const val MOST = 64
    }

    private val names = Array(shapes.size) { shapes[it].uppercase() }
    private var usedMask = 0L

    init {
        tools.stepper(SHAPE, names.maxOf { it.length }, endsGroup = true)
        tools.word(INVERT, CartWaveWords.INVERT_CHIP)
        tools.word(SHIFT_LEFT, CartWaveWords.LEFT_CHIP)
        tools.word(SHIFT_RIGHT, CartWaveWords.RIGHT_CHIP)
        tools.word(SMOOTH, CartWaveWords.SMOOTH_CHIP, endsGroup = true)
        tools.word(USE, CartWaveWords.useChip(0), endsGroup = true)
        tools.word(NEW, CartWaveWords.NEW_CHIP)
        tools.word(DELETE, CartWaveWords.DELETE_CHIP)
        tools.grow(DELETE, USE, USE, CartWaveTools.both(SHIFT_LEFT, SHIFT_RIGHT), NEW, DELETE)
    }

    /** The song's waves. */
    protected abstract fun waves(): List<List<Int>>

    /** The index in the list of built-in shapes of the one [wave] is exactly, or -1. */
    protected abstract fun shapeOf(wave: List<Int>): Int

    /** The numbers of the sounds that play wave [index]. */
    protected abstract fun users(index: Int): List<Int>

    /** The waves any sound plays, a bit each. */
    protected abstract fun usedWaves(): Long

    /** The sound Use in sound assigns to. */
    protected abstract fun target(): Int

    override fun tableCount(): Int = minOf(waves().size, MOST)
    override fun shownTable(): Int = st.wave
    override fun samples(index: Int): List<Int>? = waves().getOrNull(index)
    override fun table(index: Int): CartWaveTable = bits
    override fun laneColour(): Int = Cart.lane(session.selection.channel.coerceIn(0, song.system.channels.size - 1))
    override fun used(index: Int): Boolean = index in 0 until MOST && (usedMask ushr index) and 1L != 0L

    override fun describe(index: Int) {
        val all = waves()
        val wave = all.getOrNull(index)
        usedMask = usedWaves()
        val shape = if (wave == null) -1 else shapeOf(wave)
        tools.lit[SHAPE] = shape in names.indices
        tools.show(SHAPE, if (shape in names.indices) names[shape] else "SHAPE")
        if (wave == null) {
            title = "WAVES"
            detail.fill("")
            detail[0] = "THE SONG HAS NO WAVES YET"
            detail[1] = "NO WAVES YET"
            return
        }
        title = "WAVE ${hex2(index)}"
        CartWaveWords.usage(detail, users(index), after = if (all.size == 1) "1 WAVE" else "${all.size} WAVES")
    }

    override fun frame(index: Int) = tools.letter(USE, CartWaveWords.useChip(target()))

    override fun readout(parts: Array<String>, index: Int, col: Int, value: Int, level: Int) {
        parts[0] = "SAMPLE"; parts[1] = hex2(col); parts[2] = "LEVEL"; parts[3] = bits.text(level)
    }

    override fun sentence(): String = when {
        waves().isEmpty() -> CartWaveWords.NO_WAVES
        st.waveRow == PLOT_ROW -> plot
        else -> CartWaveWords.songTool(st.waveCol, target())
    }
}
