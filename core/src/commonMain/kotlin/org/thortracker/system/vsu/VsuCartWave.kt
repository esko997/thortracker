package org.thortracker.system.vsu

import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartWaveLook
import org.thortracker.ui.cart.CartWavePainter
import org.thortracker.ui.cart.CartWaveTable
import org.thortracker.ui.cart.CartWaveTools
import org.thortracker.ui.cart.CartWaveWords
import org.thortracker.ui.cart.Px

/**
 * The Virtual Boy Wave view in the Cartridge look. It reads the same state as [VsuWavePainter] and makes the same
 * edits through [VsuWaveView] and the session; the screen itself is [CartWavePainter]'s, in this machine's colours
 * and at its resolutions: six pages, five waves of 32 samples of 6 bits and the modulation table of 32 signed bytes.
 *
 * The display is the Virtual Boy's: black, and the three reds its LEDs make, nothing else. Sixty-four levels are
 * finer than cells, so a wave is a dim red mass under a bright line of sample tops, over a grid of dark rules; on a
 * canvas with three pixel rows a level the cells appear. The table's bars stand on the row of 0.
 *
 * What this chip adds to the shared screen: every lane plays from the same five waves, so the caption shows which of
 * the five wave lanes are heard playing this one as five lamps (on the table's page, whether Wave 5 reads it); the
 * strip is the six pages, the last lettered M; and the first tool steps through the built-in waves or tables.
 */
internal class VsuCartWavePainter(v: PaneView) : CartWavePainter(v, LOOK, VsuWaveView.TOOLS.size) {
    internal companion object {
        /** Black and the Virtual Boy's three reds. */
        private const val DARK = 0xFF550000.toInt()
        private const val MID = 0xFFAA0000.toInt()
        private const val BRIGHT = 0xFFFF0000.toInt()
        val LOOK = CartWaveLook(
            paper = 0xFF000000.toInt(), cell = 0xFF000000.toInt(), line = DARK, fill = DARK, ink = BRIGHT, dim = MID, rule = MID,
            faint = DARK,
        )

        private val PRESET = VsuWaveView.Tool.PRESET.ordinal
        private val INVERT = VsuWaveView.Tool.INVERT.ordinal
        private val USE = VsuWaveView.Tool.USE.ordinal
        private val NEGATE_CHIP = arrayOf("NEGATE")
        private val PAGES = arrayOf("1", "2", "3", "4", "5", "M")
        private val LANES = arrayOf("1", "2", "3", "4", "5")

        /** Columns the five lamps take after the caption's words: a gap, then eight a lamp. */
        private const val LAMPS = 6 + 5 * 8

        private val LONGEST_PRESET = maxOf(VsuPresets.WAVES.maxOf { it.name.length }, VsuPresets.MODULATIONS.maxOf { it.name.length })
    }

    init {
        tools.stepper(PRESET, LONGEST_PRESET, endsGroup = true)
        tools.word(INVERT, CartWaveWords.INVERT_CHIP)
        tools.word(VsuWaveView.Tool.SHIFT_LEFT.ordinal, CartWaveWords.LEFT_CHIP)
        tools.word(VsuWaveView.Tool.SHIFT_RIGHT.ordinal, CartWaveWords.RIGHT_CHIP)
        tools.word(VsuWaveView.Tool.SMOOTH.ordinal, CartWaveWords.SMOOTH_CHIP, endsGroup = true)
        tools.word(USE, CartWaveWords.useChip(1))
        tools.grow(USE, USE, CartWaveTools.both(VsuWaveView.Tool.SHIFT_LEFT.ordinal, VsuWaveView.Tool.SHIFT_RIGHT.ordinal))
    }

    private val pageUsed = BooleanArray(VsuWaves.PAGES)

    /** The wave lanes heard playing the showing page, a bit each, and the lane whose colour the page takes. */
    internal var lanes = 0
        private set
    private var laneOf = 0

    private fun mod(index: Int) = index == VsuWaves.MOD_PAGE

    override fun tableCount(): Int = VsuWaves.PAGES
    override fun shownTable(): Int = st.wave
    override fun samples(index: Int): List<Int>? = if (mod(index)) song.vsu.modulation else song.vsu.waves.getOrNull(index)
    override fun table(index: Int): CartWaveTable = if (mod(index)) CartWaveTable.SIGNED8 else CartWaveTable.BITS6
    override fun laneColour(): Int = Cart.lane(laneOf)
    override fun used(index: Int): Boolean = pageUsed[index.coerceIn(0, VsuWaves.PAGES - 1)]
    override val slotDigits: Int get() = 1
    override val slotLabels: Array<String> get() = PAGES
    override val windowed: Boolean get() = false

    override fun describe(index: Int) {
        val s = song
        val sound = s.vsu
        for (page in 0 until VsuWaves.PAGES) {
            pageUsed[page] = if (mod(page)) VsuWaves.soundsModulating(sound).isNotEmpty() else VsuWaves.soundsUsing(sound, page).isNotEmpty()
        }
        lanes = 0
        if (mod(index)) {
            val users = VsuWaves.soundsModulating(sound)
            val name = VsuWaves.modulationName(sound)
            title = "MODULATION TABLE"
            if (users.isNotEmpty()) lanes = 1 shl VsuRules.SWEEP_LANE
            laneOf = VsuRules.SWEEP_LANE
            val list = users.joinToString(", ") { hex2(it) }
            val sounds = if (users.size == 1) "SOUND" else "SOUNDS"
            if (users.isEmpty()) {
                detail[0] = "NO SOUND MODULATES WAVE 5 WITH IT"; detail[1] = "NO SOUND READS IT"; detail[2] = "NOT READ"; detail[3] = "×0"; detail[4] = ""
            } else {
                detail[0] = "READ BY WAVE 5 MODULATION OF $sounds $list"; detail[1] = "READ BY $sounds $list"
                detail[2] = "READ BY ${users.size} $sounds"; detail[3] = "${users.size} $sounds"; detail[4] = "×${users.size}"
            }
            tools.lit[PRESET] = name != null
            tools.show(PRESET, name?.uppercase() ?: "PRESET")
            tools.letter(INVERT, NEGATE_CHIP)
            return
        }
        val name = VsuWaves.name(sound, index)
        title = "WAVE ${index + 1}" + if (name == null) "" else " · ${name.uppercase()}"
        val heard = VsuWaves.lanesPlaying(s, index)
        for (lane in heard) lanes = lanes or (1 shl lane)
        laneOf = heard.firstOrNull() ?: 0
        CartWaveWords.usage(
            detail, VsuWaves.soundsUsing(sound, index),
            after = if (heard.isEmpty()) "" else "HEARD ON ${heard.joinToString(", ") { VsuRules.CHANNEL_NAMES[it].uppercase() }}",
        )
        tools.lit[PRESET] = name != null
        tools.show(PRESET, name?.uppercase() ?: "PRESET")
        tools.letter(INVERT, CartWaveWords.INVERT_CHIP)
    }

    override fun frame(index: Int) = tools.letter(USE, CartWaveWords.useChip(VsuWaveView.targetSound(ctl)))

    override fun caption(index: Int): String = if (mod(index)) "READ BY" else "HEARD ON"
    override fun captionRoom(index: Int): Int = LAMPS

    /** The five wave lanes as lamps: lit for a lane heard playing this wave; on the table's page, Wave 5 when a sound reads it. */
    override fun extras(p: Px, x: Int, y: Int) {
        if (x < 0) return
        for (lane in LANES.indices) {
            val lx = x + 6 + lane * 8
            if (lanes shr lane and 1 != 0) {
                p.rect(lx, y - 1, 7, 9, look.ink)
                p.text(LANES[lane], lx + 1, y, look.paper)
            } else p.text(LANES[lane], lx + 1, y, look.faint)
        }
    }

    override fun readout(parts: Array<String>, index: Int, col: Int, value: Int, level: Int) {
        val t = table(index)
        parts[0] = "SAMPLE"
        parts[1] = "$col:"
        parts[3] = "${t.text(value)} → ${t.text(level)}"
    }

    override fun sentence(): String = when {
        st.waveRow == PLOT_ROW -> if (mod(st.wave)) VsuCartWaveWords.GRID_TABLE else VsuCartWaveWords.GRID_WAVE
        else -> VsuCartWaveWords.tool(VsuWaveView.TOOLS[st.waveCol.coerceIn(0, toolCount - 1)], mod(st.wave), VsuWaveView.targetSound(ctl))
    }

    override fun listens(): Boolean = VsuWaveView.soundUsing(ctl) != 0

    override fun choose(index: Int) {
        st.wave = index
        st.waveLevel = st.waveLevel.coerceIn(VsuWaveView.levels(st))
        VsuWaveView.publish(ctl)
    }

    override fun step(action: Action) { VsuWaveView.command(ctl, action) }

    override fun apply(tool: Int) = VsuWaveView.applyTool(ctl, VsuWaveView.TOOLS[tool])

    override fun strokeLabel(index: Int): String = if (mod(index)) "Draw modulation" else "Draw wave"

    override fun write(index: Int, samples: List<Int>) {
        if (mod(index)) session.setVsuModulation(samples, "Draw modulation") else session.setVsuWave(index, samples, "Draw wave")
    }
}

/** Every sentence the Virtual Boy Wave screen's description line can show. */
internal object VsuCartWaveWords {
    const val GRID_WAVE = "One cycle: 32 samples from 0 to 63, shared by every lane that plays it."
    const val GRID_TABLE = "The table: 32 steps from -128 to +127, added to Wave 5's pitch in turn."

    private const val PRESET_WAVE = "Preset: replaces the wave with the next built-in shape."
    private const val PRESET_TABLE = "Preset: replaces the table with the next built-in one."
    private const val NEGATE = "Negate: turns the table upside down, so every rise becomes a fall."
    private const val SHIFT_LEFT_TABLE = "Shift left: every step moves one place earlier. The first wraps round."
    private const val SHIFT_RIGHT_TABLE = "Shift right: every step moves one place later. The last wraps round."
    private const val SMOOTH_TABLE = "Smooth: softens the table by averaging each step with its neighbours."
    private val USE_TABLE = Array(256) {
        val n = hex2(it)
        "Use in sound $n: sound $n will bend Wave 5's pitch with this table."
    }

    /** What [tool] does on a wave's page or, with [table], on the modulation table's; [target] is the sound Use in sound changes. */
    fun tool(tool: VsuWaveView.Tool, table: Boolean, target: Int): String = when (tool) {
        VsuWaveView.Tool.PRESET -> if (table) PRESET_TABLE else PRESET_WAVE
        VsuWaveView.Tool.INVERT -> if (table) NEGATE else CartWaveWords.INVERT
        VsuWaveView.Tool.SHIFT_LEFT -> if (table) SHIFT_LEFT_TABLE else CartWaveWords.SHIFT_LEFT
        VsuWaveView.Tool.SHIFT_RIGHT -> if (table) SHIFT_RIGHT_TABLE else CartWaveWords.SHIFT_RIGHT
        VsuWaveView.Tool.SMOOTH -> if (table) SMOOTH_TABLE else CartWaveWords.SMOOTH
        VsuWaveView.Tool.USE -> if (table) USE_TABLE[target.coerceIn(0, 255)] else CartWaveWords.use(target)
    }
}
