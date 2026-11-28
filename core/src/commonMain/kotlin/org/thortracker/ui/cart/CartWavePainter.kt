package org.thortracker.ui.cart

import org.thortracker.editor.Action
import org.thortracker.editor.Selection
import org.thortracker.input.Keymap
import org.thortracker.model.Song
import org.thortracker.ui.Motion
import org.thortracker.ui.PaneView

/**
 * A chip's Wave view in the Cartridge look: the screen every machine with drawn wave tables gets, with the machine as
 * the parameter. A chip's painter extends this, says what its tables are and which edits its tools make, and gives
 * the colours of its home machine ([CartWaveLook]) and the resolution of its tables ([CartWaveTable]). Everything
 * else is here, so the same things are in the same places on every chip.
 *
 * Top to bottom: the header (which table, a padlock when the pane is locked, the sounds that play it); the slot
 * strip [CartSound] gives every numbered set, here the song's tables with a thumbnail each, a window of them when
 * there are more than fit; the tools in one row ([CartWaveTools]); the machine's display ([CartWaveGrid]) with the
 * table as 32 columns, each sample's value under its column; and the description line with Listen. The tools stand
 * above the display because that is where the D-pad finds them: Up from the top level leaves the plot for the tools,
 * and Down comes back. Extra room on a larger canvas all goes to the plot.
 *
 * What the screen says is read when the song, the showing table or the focus change and kept as plain numbers and
 * strings; a frame that changes nothing draws from those and allocates nothing. Motion (changed samples and an
 * applied tool flashing, the read position sweeping the wave while it sounds) runs through the pane's [Motion] in the
 * Full tier only and ends by itself.
 *
 * The view state is the one every chip's Wave view keeps: `wave` is the table showing, `waveRow` 0 the tools and 1
 * the plot, `waveCol` the tool or the sample, `waveLevel` the pen's level.
 */
internal abstract class CartWavePainter(v: PaneView, protected val look: CartWaveLook, internal val toolCount: Int) :
    CartPainter(v), CartSound.SlotArt, CartWaveStroke.Sheet {

    internal companion object {
        /** Touch ids beside [CartSound]'s: tool i is [TOOL] + i; [DRAW] is the plot. */
        const val TOOL = CartSound.CHIP
        const val DRAW = CartSound.CHIP + 0x40

        const val TOOLS_TOP = CartSound.STRIP_TOP + CartSound.STRIP_HEIGHT + 4
        const val SCREEN_TOP = TOOLS_TOP + CartWaveTools.HEIGHT + 3

        const val SAMPLES = CartWaveTable.SAMPLES
        const val TOOLS_ROW = 0
        const val PLOT_ROW = 1

        private const val FLASH_MS = 220
        private const val SCAN_PER_SECOND = 30

        /** The least a slot is wide in a strip that shows a window of the tables, and the most in one that shows them all. */
        private const val WINDOW_SLOT = 19
        private const val WIDEST_SLOT = 36
    }

    protected val chrome = CartSound(v)
    protected val tools = CartWaveTools(toolCount)
    internal val grid = CartWaveGrid(look)
    private val stroke = CartWaveStroke()

    /** Last frame's touch targets, for tests and for touch. */
    internal val targets get() = chrome.hits

    // ---- what a chip says about its tables ----------------------------------------------------------------------

    /** How many tables the song has (0: the screen says so and shows no plot), and which one shows, counted from 0. */
    protected abstract fun tableCount(): Int
    protected abstract fun shownTable(): Int

    /** The samples of table [index], or null when there is none. */
    protected abstract fun samples(index: Int): List<Int>?

    /** The resolution of table [index]. */
    protected abstract fun table(index: Int): CartWaveTable

    /** The lane colour of the channel that plays the showing table: the selected slot's picture and lit chips take it. */
    protected abstract fun laneColour(): Int

    /** Whether the song plays table [index]; an unused one numbers itself more quietly in the strip. */
    protected open fun used(index: Int): Boolean = true

    /**
     * The song or the showing table changed: read what the screen says about table [index] into [title], [detail],
     * the tools' lettering and whatever else the chip keeps. This is the one place a chip may build strings.
     */
    protected abstract fun describe(index: Int)

    /** Called every frame before anything is drawn, for what follows the selection and not the song. Must not allocate. */
    protected open fun frame(index: Int) {}

    /** The header's title, and the same fact about the table from longest to shortest wording. */
    protected var title = ""
    protected val detail = Array(5) { "" }

    /** The header. A chip whose tables have names draws [CartSound.header] instead. */
    protected open fun header(p: Px) = chrome.title(p, title, detail, st.lockedSubject >= 0)

    /** The strip: the number of the first table, the digits of a number, names in place of numbers, and whether it scrolls. */
    protected open val firstNumber: Int get() = 0
    protected open val slotDigits: Int get() = 2
    protected open val slotLabels: Array<String>? get() = null
    protected open val windowed: Boolean get() = true

    /** The name of the picture in the display's caption, its colour, and columns to keep free after it for [extras]. */
    protected open fun caption(index: Int): String = "WAVE RAM"
    protected open fun captionColour(index: Int): Int = look.label
    protected open fun captionRoom(index: Int): Int = 0

    /** Draws what the chip adds to the caption, at [x] (the first free column after the name; -1 when it was left out). */
    protected open fun extras(p: Px, x: Int, y: Int) {}

    /**
     * Where the pen is, for the caption: fills [parts] (see [CartWaveGrid.draw]) for the pen on sample [col], which
     * holds [value], at [level]. Called only when one of them changed.
     */
    protected abstract fun readout(parts: Array<String>, index: Int, col: Int, value: Int, level: Int)

    /** The sentence under the display for what is focused now. Called every frame: must not allocate. */
    protected abstract fun sentence(): String

    /** What the display says when the song has no table: two short lines. */
    protected open val emptyFirst: String get() = "NO WAVES YET"
    protected open val emptySecond: String get() = "NEW WAVE ADDS ONE"

    /** Whether Listen plays a sound that plays the showing table, so the display has something to follow. */
    protected abstract fun listens(): Boolean

    /** Milliseconds after which that sound has ended by itself and the display rests; by default it lasts while held. */
    protected open fun soundEndsMs(): Long = Long.MAX_VALUE

    /** A touch chose table [index]: show and publish it as the original's thumbnails do. */
    protected abstract fun choose(index: Int)

    /** One of the buttons that step through the tables, tapped on its cap at an end of the strip. */
    protected abstract fun step(action: Action)

    /** Tool [tool] was tapped; the focus is already on it. */
    protected abstract fun apply(tool: Int)

    /** The undo label of a stroke on table [index]. */
    protected open fun strokeLabel(index: Int): String = "Draw wave"

    /** A touch on a target that is not the base's: return whether the chip took it. */
    protected open fun touched(id: Int): Boolean = false

    // ---- what the showing table says, rebuilt only when it changes ----------------------------------------------

    private var mSong: Song? = null
    private var mWave: List<Int>? = null
    private var mIndex = -1
    private var mKeys: Keymap? = null

    private val shown = IntArray(SAMPLES)
    private val sampleFlash = LongArray(SAMPLES) { Motion.OFF }
    private val hot = BooleanArray(SAMPLES)

    private val parts = Array(CartWaveGrid.PARTS) { "" }
    private var rIndex = -1
    private var rCol = -1
    private var rValue = 0
    private var rLevel = 0

    protected var lane = Cart.lane(0)
        private set

    private var listenKeys = "X"
    private var previousKeys = "L1"
    private var nextKeys = "R1"
    private var upKeys = "↑"

    private var wasListening = false
    private var listenIndex = -1
    private var listenStart = Motion.OFF
    private var listenEnds = 0L
    private var touchListening = false

    /** The first table of the strip's window, and how many it shows. */
    internal var stripFirst = 0
        private set
    internal var stripCount = 0
        private set

    // ---- drawing -----------------------------------------------------------------------------------------------

    override fun draw(p: Px, bottom: Int) {
        val count = tableCount()
        val index = shownTable().coerceIn(0, maxOf(0, count - 1))
        val wave = if (count > 0) samples(index) else null
        chrome.begin(p, bottom)
        refresh(p, index, wave)
        frame(index)
        lane = laneColour()
        header(p)
        strip(p, count, index)

        val listening = ctl.auditionHeld
        if (listening && (!wasListening || index != listenIndex)) {
            listenIndex = index
            listenStart = if (p.full && wave != null && listens()) motion.start() else Motion.OFF
            listenEnds = if (listenStart == Motion.OFF) 0L else soundEndsMs()
        }
        wasListening = listening
        var scan = -1
        if (listening && p.full && listenStart != Motion.OFF) {
            val playMs = motion.frameTime - listenStart
            // The read position keeps sweeping for as long as the sound does, then rests.
            if (playMs < listenEnds) {
                motion.progress(listenStart, Int.MAX_VALUE)
                scan = ((playMs * SCAN_PER_SECOND / 1000) % SAMPLES).toInt()
            }
        }

        tools.draw(p, v, targets, TOOL, TOOLS_TOP, if (st.waveRow == TOOLS_ROW) st.waveCol else -1, ctl.editHeld, lane)
        screen(p, index, wave, scan)
        chrome.description(p, sentence(), listenKeys, listening)
    }

    private fun refresh(p: Px, index: Int, wave: List<Int>?) {
        if (ctl.keys !== mKeys) {
            mKeys = ctl.keys
            listenKeys = ctl.k(Action.AUDITION).uppercase()
            previousKeys = ctl.k(Action.PREV_CHANNEL).uppercase()
            nextKeys = ctl.k(Action.NEXT_CHANNEL).uppercase()
            upKeys = ctl.k(Action.UP).uppercase()
        }
        if (wave !== mWave || index != mIndex) {
            // A sample that changed under the same table flashes; another table simply shows.
            val same = index == mIndex && mWave != null && wave != null && p.full
            var stamp = Motion.OFF
            for (i in 0 until SAMPLES) {
                val s = if (wave != null && i < wave.size) wave[i] else 0
                if (!same) sampleFlash[i] = Motion.OFF
                else if (s != shown[i]) {
                    if (stamp == Motion.OFF) stamp = motion.start()
                    sampleFlash[i] = stamp
                }
                shown[i] = s
            }
            mWave = wave
        }
        val s = song
        if (s !== mSong || index != mIndex) {
            mSong = s
            describe(index)
        }
        mIndex = index
    }

    /**
     * The strip of tables. One that shows them all gives each an equal share of the row; one that cannot shows a
     * window that keeps the showing table in view, with an arrow over the cap at each end that has more beyond it.
     */
    private fun strip(p: Px, count: Int, index: Int) {
        stripCount = 0
        if (count <= 0) {
            // No table, no slot: the strip's place is an empty tray, and the header and the display say why.
            p.frame(8, CartSound.STRIP_TOP, p.w - 16, CartSound.STRIP_HEIGHT, Cart.BAND, Cart.DEEP)
            return
        }
        val room = p.w - 2 * (8 + maxOf(p.capWidth(previousKeys), p.capWidth(nextKeys)) + 3)
        val fit = if (windowed) minOf(count, (room / WINDOW_SLOT).coerceAtLeast(1)) else count
        stripFirst = stripFirst.coerceIn(maxOf(0, index - fit + 1), index).coerceIn(0, count - fit)
        stripCount = fit
        chrome.slots(
            p, fit, index - stripFirst, firstNumber + stripFirst, this, previousKeys, nextKeys, keysLive = true, focused = false, held = false,
            digits = slotDigits, labels = slotLabels, widest = if (windowed) WIDEST_SLOT else Int.MAX_VALUE,
        )
        val y = CartSound.STRIP_TOP
        if (stripFirst > 0) {
            val capW = p.capWidth(previousKeys)
            p.text("◀", targets.width(CartSound.PREVIOUS) - 3 - capW + (capW - 5) / 2, y, Cart.FOG)
        }
        if (stripFirst + fit < count) {
            val capW = p.capWidth(nextKeys)
            p.text("▶", targets.left(CartSound.NEXT) + 2 + (capW - 5) / 2, y, Cart.FOG)
        }
    }

    /** Whether the flash stamped at `sampleFlash[i]` is still showing; a finished one is forgotten. */
    private fun flashing(p: Px, i: Int): Boolean {
        val start = sampleFlash[i]
        if (start == Motion.OFF) return false
        if (p.full && motion.progress(start, FLASH_MS) < 1f) return true
        sampleFlash[i] = Motion.OFF
        return false
    }

    private fun screen(p: Px, index: Int, wave: List<Int>?, scan: Int) {
        val x = 8
        val y = SCREEN_TOP
        val w = p.w - 16
        val h = chrome.bottom - y
        if (wave == null) {
            grid.empty(p, x, y, w, h, emptyFirst, emptySecond)
            return
        }
        val t = table(index)
        val pen = st.waveRow == PLOT_ROW
        val col = st.waveCol.coerceIn(0, SAMPLES - 1)
        val level = st.waveLevel.coerceIn(t.low, t.high)
        val held = pen && (ctl.editHeld || stroke.drawing)
        for (k in 0 until SAMPLES) hot[k] = flashing(p, k)
        if (pen && (index != rIndex || col != rCol || level != rLevel || shown[col] != rValue)) {
            rIndex = index; rCol = col; rLevel = level; rValue = shown[col]
            parts.fill("")
            readout(parts, index, col, rValue, level)
        }
        val up = if (pen && level == t.high && v.controllerFocused) upKeys else null
        grid.draw(
            p, targets, DRAW, x, y, w, h, t, shown, hot, scan, pen, col, level, held, v.controllerFocused || held,
            caption(index), captionColour(index), captionRoom(index), parts, up,
        )
        extras(p, grid.labelEnd, grid.captionY)
    }

    // ---- slots -------------------------------------------------------------------------------------------------

    override fun slotArt(p: Px, slot: Int, x: Int, y: Int, w: Int, h: Int, selected: Boolean) {
        val index = slot - firstNumber
        val t = table(index)
        CartWaveArt.line(p, x, y + 1, w, h - 2, samples(index), t.low, t.high, if (selected) lane else Cart.FOG)
    }

    override fun slotUsed(slot: Int): Boolean = used(slot - firstNumber)

    // ---- touch: the same targets and the same edits as the original painter -------------------------------------

    override fun down(x: Int, y: Int): Boolean {
        val id = targets.at(x, y)
        when {
            id >= CartSound.SLOT && id < CartSound.SLOT + stripCount -> choose(stripFirst + id - CartSound.SLOT)
            // The caps at the ends of the strip do what the buttons they name do.
            id == CartSound.PREVIOUS -> step(Action.PREV_CHANNEL)
            id == CartSound.NEXT -> step(Action.NEXT_CHANNEL)
            id >= TOOL && id < TOOL + toolCount -> {
                st.waveRow = TOOLS_ROW
                st.waveCol = id - TOOL
                apply(id - TOOL)
            }
            id == DRAW -> {
                val index = shownTable()
                stroke.begin(session, index, strokeLabel(index))
                paint(x, y)
            }
            id == CartSound.LISTEN -> if (!ctl.auditionHeld) { touchListening = true; ctl.press(Action.AUDITION) }
            else -> return id >= 0 && touched(id)
        }
        return true
    }

    override fun move(x: Int, y: Int) {
        if (stroke.drawing) paint(x, y)
    }

    override fun up(x: Int, y: Int) = release()

    override fun cancel() = release()

    private fun release() {
        stroke.end(session)
        if (touchListening) {
            touchListening = false
            ctl.release(Action.AUDITION)
        }
    }

    /** Draws on to the cell under the finger; the pen follows it while the view still shows the stroke's table. */
    private fun paint(x: Int, y: Int) {
        if (grid.rows <= 0) return
        val t = table(stroke.index)
        if (!stroke.to(session, this, grid.sampleAt(x), grid.levelAt(y).coerceIn(t.low, t.high))) return
        if (shownTable() == stroke.index) {
            st.waveRow = PLOT_ROW
            st.waveCol = stroke.sample
            st.waveLevel = stroke.level
        }
    }

    override fun read(index: Int): List<Int>? = samples(index)

    /** A tool that changed something flashes its chip, whether a tap or the Edit button applied it. */
    override fun edited(before: Song, selection: Selection) {
        if (!px.full || st.waveRow != TOOLS_ROW) return
        if (before.sound !== song.sound) tools.applied(st.waveCol, motion)
    }
}
