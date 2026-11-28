package org.thortracker.system.scc

import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.model.Song
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartSound
import org.thortracker.ui.cart.CartWaveLook
import org.thortracker.ui.cart.CartWavePainter
import org.thortracker.ui.cart.CartWaveTable
import org.thortracker.ui.cart.CartWaveTools
import org.thortracker.ui.cart.CartWaveWords
import org.thortracker.ui.cart.Px

/**
 * The Konami SCC Wave view in the Cartridge look. It reads the same state as [SccWavePainter] and makes the same
 * edits through [SccWaveView] and the session; the screen itself is [CartWavePainter]'s, in this machine's colours
 * and at its resolution: 32 signed bytes, so the bars stand on the row of level 0 and reach up and down from it.
 *
 * The display is an MSX screen: only the fifteen colours of its TMS9918 video chip, white lettering on the blue the
 * machine starts in (and a Konami title appears on), with the plot a black window in it. 256 levels do not fit the
 * rows of any canvas here, so a sample is drawn at the nearest pixel row and its exact byte stands under its column;
 * the plot's height is a whole number of pixels for every 8 levels, the pen's coarse step.
 *
 * What this chip adds to the shared screen: a wave has a name, edited in the header; the strip is a window on the 64
 * waves; the six shape tools are pictures, the pulse at its present width; and on the SCC a wave that SCC 4 or SCC 5
 * plays is captioned as shared RAM, in the caution colour.
 */
internal class SccCartWavePainter(v: PaneView) : CartWavePainter(v, LOOK, SccWaveView.Tool.entries.size) {
    internal companion object {
        /** The TMS9918's colours: black, dark blue, light blue, cyan, light yellow and white. */
        val LOOK = CartWaveLook(
            paper = 0xFF5955E0.toInt(), cell = 0xFF000000.toInt(), line = 0xFF5955E0.toInt(), fill = 0xFF65DBEF.toInt(),
            ink = 0xFFFFFFFF.toInt(), dim = 0xFF65DBEF.toInt(), rule = 0xFF8076F1.toInt(), warn = 0xFFDED087.toInt(),
            faint = 0xFF8076F1.toInt(),
        )

        private val TOOLS = SccWaveView.Tool.entries
        private val PULSE = SccWaveView.Tool.PULSE.ordinal
        private val USE = SccWaveView.Tool.USE.ordinal
        private val NORMALISE_CHIP = arrayOf("NORM", "NORMALISE")
        private val NO_TABS = arrayOf<String>()

        private val SHAPES = arrayOf(SccWaveShapes.sine(), SccWaveShapes.triangle(), SccWaveShapes.saw(), SccWaveShapes.square())
        private val PULSES = Array(SccWave.SAMPLES) { SccWaveShapes.pulse(it.coerceIn(1, SccWave.SAMPLES - 1)) }
        private val NOISE = SccWaveShapes.noise(7)
    }

    init {
        tools.range(SccWaveView.LOW, SccWaveView.HIGH)
        for (k in SHAPES.indices) tools.picture(k, SHAPES[k])
        tools.picture(PULSE, PULSES[SccWaveView.DEFAULT_PULSE])
        tools.picture(SccWaveView.Tool.NOISE.ordinal, NOISE, endsGroup = true)
        tools.word(SccWaveView.Tool.INVERT.ordinal, CartWaveWords.INVERT_CHIP)
        tools.word(SccWaveView.Tool.SHIFT_LEFT.ordinal, CartWaveWords.LEFT_CHIP)
        tools.word(SccWaveView.Tool.SHIFT_RIGHT.ordinal, CartWaveWords.RIGHT_CHIP)
        tools.word(SccWaveView.Tool.SMOOTH.ordinal, CartWaveWords.SMOOTH_CHIP)
        tools.word(SccWaveView.Tool.NORMALIZE.ordinal, NORMALISE_CHIP, endsGroup = true)
        tools.word(USE, CartWaveWords.useChip(1))
        tools.grow(
            CartWaveTools.PICTURES, SccWaveView.Tool.NORMALIZE.ordinal, USE, USE,
            CartWaveTools.both(SccWaveView.Tool.SHIFT_LEFT.ordinal, SccWaveView.Tool.SHIFT_RIGHT.ordinal),
        )
    }

    private var usedMask = 0L
    private var name = ""
    private var nameShown = ""

    /** The waves SCC 4 or SCC 5 play, read when the song changes; whether the showing wave is one; its pulse width or 0. */
    private var sharedSong: Song? = null
    private var sharedWaves: Set<Int> = emptySet()
    internal var shared = false
        private set
    private var pulse = 0

    override fun tableCount(): Int = minOf(song.scc.waves.size, SccSound.WAVES)
    override fun shownTable(): Int = st.wave
    override fun samples(index: Int): List<Int>? = song.scc.waves.getOrNull(index)?.samples
    override fun table(index: Int): CartWaveTable = CartWaveTable.SIGNED8
    override fun laneColour(): Int = Cart.lane(st.listenChannel.coerceIn(0, song.system.channels.size - 1))
    override fun used(index: Int): Boolean = index in 0..63 && (usedMask ushr index) and 1L != 0L
    override val firstNumber: Int get() = 1

    override fun describe(index: Int) {
        val s = song
        val number = index + 1
        val wave = s.scc.wave(number) ?: SccWave()
        usedMask = 0L
        for (ins in s.scc.instruments) {
            if (ins == null) continue
            for (w in ins.waves) if (w in 1..64) usedMask = usedMask or (1L shl (w - 1))
        }
        if (s !== sharedSong) {
            sharedSong = s
            sharedWaves = SccWaveView.sharedWaves(s)
        }
        shared = number in sharedWaves
        title = "WAVE ${hex2(number)}"
        name = wave.name
        // A name reads in capitals like every label; while its letters are edited it shows them as they are.
        nameShown = wave.name.uppercase()
        CartWaveWords.usage(detail, SccWaveView.users(s, number), before = s.scc.variant.label)
        for (k in SHAPES.indices) tools.lit[k] = wave.samples == SHAPES[k]
        pulse = SccWaveView.pulseWidth(wave.samples) ?: 0
        tools.lit[PULSE] = pulse > 0
        tools.picture(PULSE, PULSES[if (pulse > 0) pulse else SccWaveView.DEFAULT_PULSE])
    }

    override fun frame(index: Int) = tools.letter(USE, CartWaveWords.useChip(SccWaveView.targetSound(ctl)))

    override fun header(p: Px) {
        val naming = st.waveRow == SccWaveView.NAME_ROW
        chrome.header(
            p, title, if (naming) name else nameShown, detail, st.lockedSubject >= 0, NO_TABS, NO_TABS, 0,
            if (naming) CartSound.FOCUS_NAME else CartSound.FOCUS_NONE, st.textPos, ctl.editHeld,
        )
    }

    override fun caption(index: Int): String = if (shared) "SHARED RAM" else "WAVE RAM"
    override fun captionColour(index: Int): Int = if (shared) look.warn else look.label

    override fun readout(parts: Array<String>, index: Int, col: Int, value: Int, level: Int) {
        val t = CartWaveTable.SIGNED8
        parts[0] = "SAMPLE"
        parts[1] = "$col:"
        parts[3] = "${t.text(value)} (${hex2(value and 0xFF)})"
        parts[4] = "PEN"
        parts[5] = "${t.text(level)} (${hex2(level and 0xFF)})"
    }

    override fun sentence(): String = when (st.waveRow) {
        SccWaveView.NAME_ROW -> SccCartWaveWords.NAME
        SccWaveView.GRID_ROW -> if (shared) SccCartWaveWords.SHARED else if (song.scc.variant.sharedWave) SccCartWaveWords.GRID_SCC else SccCartWaveWords.GRID_PLUS
        else -> SccCartWaveWords.tool(SccWaveView.tool(st), SccWaveView.targetSound(ctl), pulse)
    }

    override fun listens(): Boolean = SccWaveView.soundUsingWave(ctl, SccWaveView.number(st)) > 0

    override fun choose(index: Int) {
        st.wave = index
        SccWaveView.publish(ctl)
    }

    override fun step(action: Action) { SccWaveView.command(ctl, action) }

    override fun apply(tool: Int) = SccWaveView.applyTool(ctl, TOOLS[tool])

    override fun write(index: Int, samples: List<Int>) { session.setSccWaveSamples(index + 1, samples, "Draw wave") }

    /** The name in the header is a field of this view: a touch on it puts the cursor there, as on the original's name row. */
    override fun touched(id: Int): Boolean {
        if (id != CartSound.NAME) return false
        st.waveRow = SccWaveView.NAME_ROW
        return true
    }
}

/** Every sentence the SCC Wave screen's description line can show. */
internal object SccCartWaveWords {
    const val NAME = "The wave's name, up to 24 letters."
    const val GRID_SCC = "Samples run from -128 to +127. On the SCC, SCC 4 and 5 share one wave RAM."
    const val GRID_PLUS = "Samples run from -128 to +127. On the SCC+ every channel has its own RAM."
    const val SHARED = "SCC 4 and SCC 5 share one wave RAM: when both sound, the last claim wins."

    private const val PULSE = "Pulse: replaces the wave with a pulse, 8 of its 32 samples high."
    private val PULSE_AT = Array(SccWave.SAMPLES) { "Pulse: $it of the 32 samples are high. Held, left and right change the width." }
    private const val NOISE = "Noise: random levels for drums. Held, left and right roll another one."
    private const val NORMALISE = "Normalise: scales the wave so its loudest sample is at full level."

    /**
     * The two shifts as [SccWaveView] makes them: its Shift left is [SccWaveShapes.rotate] by -1, which starts the
     * wave one sample earlier in its cycle, so the picture moves one column to the right; the other chips' Shift left
     * moves the picture left. The sentences say what this chip does.
     */
    private const val SHIFT_LEFT = "Shift left: starts the wave a sample earlier. The last sample comes first."
    private const val SHIFT_RIGHT = "Shift right: starts the wave a sample later. The first sample goes last."

    /** What [tool] does; [target] is the sound Use in sound assigns to, [pulse] the wave's pulse width or 0. */
    fun tool(tool: SccWaveView.Tool, target: Int, pulse: Int): String = when (tool) {
        SccWaveView.Tool.SINE -> CartWaveWords.SINE
        SccWaveView.Tool.TRIANGLE -> CartWaveWords.TRIANGLE
        SccWaveView.Tool.SAW -> CartWaveWords.SAW
        SccWaveView.Tool.SQUARE -> CartWaveWords.SQUARE
        SccWaveView.Tool.PULSE -> if (pulse in 1 until SccWave.SAMPLES) PULSE_AT[pulse] else PULSE
        SccWaveView.Tool.NOISE -> NOISE
        SccWaveView.Tool.INVERT -> CartWaveWords.INVERT
        SccWaveView.Tool.SHIFT_LEFT -> SHIFT_LEFT
        SccWaveView.Tool.SHIFT_RIGHT -> SHIFT_RIGHT
        SccWaveView.Tool.SMOOTH -> CartWaveWords.SMOOTH
        SccWaveView.Tool.NORMALIZE -> NORMALISE
        SccWaveView.Tool.USE -> CartWaveWords.use(target)
    }
}
