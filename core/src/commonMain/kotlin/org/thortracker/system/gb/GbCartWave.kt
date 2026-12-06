package org.thortracker.system.gb

import kotlin.math.abs
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession.Companion.hex1
import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.editor.Selection
import org.thortracker.input.Keymap
import org.thortracker.model.Song
import org.thortracker.ui.Motion
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartPainter
import org.thortracker.ui.cart.CartSound
import org.thortracker.ui.cart.Px

/**
 * The Game Boy Wave view in the Cartridge look. It reads the same state as [WavePainter] and makes the same edits
 * through [GbWaveView] and the session; only the drawing and the hit boxes are its own.
 *
 * Top to bottom: the header (which wave, a padlock when the pane is locked, the wave sounds that play it); the slot
 * strip [CartSound] gives every numbered set, here the sixteen waves with a thumbnail each; the tools in one row;
 * the Game Boy's screen with the wave as the 32 by 16 cells of wave RAM, each sample's value under its column; and
 * the description line with Listen. The tools stand above the screen because that is where the D-pad finds them:
 * Up from the top level leaves the grid for the tools, and Down comes back.
 *
 * The screen keeps to the machine's four greens, so the pen is drawn in them too: rails along the pen's row and
 * column, a hollow box on its cell, and its level on the axis in inverse. Holding Edit (or drawing with a finger)
 * inks the box and the rails. On the top level the caption names the button that leads on up to the tools. Extra
 * room on a larger canvas all goes to the cells of the grid.
 *
 * What the screen says is read when the wave, the wave sounds or the focus change and kept as plain numbers and
 * strings; a frame that changes nothing draws from those and allocates nothing. Motion (changed samples and an
 * applied tool flashing, the read position sweeping the wave while it sounds) runs through the pane's [Motion] in
 * the Full tier only and ends by itself.
 */
internal class GbCartWavePainter(v: PaneView) : CartPainter(v), CartSound.SlotArt {
    internal companion object {
        const val WAVES = HugeRules.WAVE_COUNT
        const val TOOLS = 9

        /** Touch ids beside [CartSound]'s: tool i of [GbWaveView.TOOLS] is [TOOL] + i; [DRAW] is the grid. */
        const val TOOL = CartSound.CHIP
        const val DRAW = CartSound.CHIP + 0x40

        const val TOOLS_TOP = CartSound.STRIP_TOP + CartSound.STRIP_HEIGHT + 4
        const val SCREEN_TOP = TOOLS_TOP + 13 + 3

        private const val SAMPLES = WaveShapes.SAMPLES
        private const val LEVELS = WaveShapes.MAX + 1
        private const val FLASH_MS = 220
        private const val SCAN_PER_SECOND = 30

        /** Columns left of the grid for the level axis; rows above it for the caption and below it for the values. */
        private const val AXIS = 10
        private const val CAPTION = 11
        private const val VALUES = 12

        private const val USE = 8
        private const val GROUP_GAP = 4

        /** A shape chip's width before spare room is shared out, and the least any chip is: a finger must find it. */
        private const val PICTURE_CHIP = 24
        private const val LEAST_CHIP = 15

        private val TITLE = Array(WAVES) { "WAVE ${hex1(it)}" }
        private val SHAPES = arrayOf(WaveShapes.sine(), WaveShapes.triangle(), WaveShapes.saw(), WaveShapes.square())

        /** The lettering of the tools that are not pictures; a canvas of [CartSound.WIDE] or more spells the shifts out. */
        private val WORD = arrayOf("", "", "", "", "INVERT", "←", "→", "SMOOTH")
        private val WORD_WIDE = arrayOf("", "", "", "", "INVERT", "← SHIFT", "SHIFT →", "SMOOTH")
        private val USE_LONG = Array(HugeRules.INSTRUMENT_SLOTS + 1) { "USE IN SOUND ${hex2(it)}" }
        private val USE_SHORT = Array(HugeRules.INSTRUMENT_SLOTS + 1) { "USE IN ${hex2(it)}" }
        private val LABELLED = intArrayOf(15, 11, 7, 3, 0)
    }

    private val chrome = CartSound(v)
    private val stroke = GbCartWaveStroke()

    /** Last frame's touch targets, for tests and for touch. */
    internal val targets get() = chrome.hits

    /** Last frame's grid: its top-left cell and the distance from one cell to the next. */
    internal var gridX = 0
        private set
    internal var gridY = 0
        private set
    internal var cellW = 1
        private set
    internal var cellH = 1
        private set

    // ---- what the showing wave says, rebuilt only when it changes -----------------------------------------------

    private var mWave: List<Int>? = null
    private var mIndex = -1
    private var mBank: List<GbInstrument>? = null
    private var mUsageIndex = -1
    private var mKeys: Keymap? = null
    private var mDescribed = Int.MIN_VALUE

    private val shown = IntArray(SAMPLES)
    private val sampleFlash = LongArray(SAMPLES) { Motion.OFF }
    private val toolFlash = LongArray(TOOLS) { Motion.OFF }

    /** The generated shape the wave is exactly, as a tool index, or -1: that tool's chip is lit. */
    private var shape = -1
    private var usedMask = 0
    private val detail = Array(4) { "" }
    private var description = ""
    private var lane = Cart.lane(0)

    private var listenKeys = "X"
    private var previousKeys = "L1"
    private var nextKeys = "R1"
    private var upKeys = "↑"

    private var wasListening = false
    private var listenIndex = -1
    private var listenStart = Motion.OFF
    private var soundEndsMs = Long.MAX_VALUE
    private var touchListening = false

    // ---- drawing -----------------------------------------------------------------------------------------------

    override fun draw(p: Px, bottom: Int) {
        val waves = song.gb.waves
        val index = st.wave.coerceIn(0, minOf(waves.size, WAVES) - 1)
        val wave = waves[index]
        lane = Cart.lane(maxOf(0, song.firstChannelOf(GbBank.WAVE)))
        chrome.begin(p, bottom)
        refresh(p, index, wave)
        chrome.title(p, TITLE[index], detail, st.lockedSubject >= 0)
        // The waves are not a field of this view: the channel buttons step through them from anywhere.
        chrome.slots(p, minOf(waves.size, WAVES), index, 0, this, previousKeys, nextKeys, keysLive = true, focused = false, held = false, digits = 1)

        val listening = ctl.auditionHeld
        if (listening && (!wasListening || index != listenIndex)) startListening(p, index)
        wasListening = listening
        var scan = -1
        if (listening && p.full && listenStart != Motion.OFF) {
            val playMs = motion.frameTime - listenStart
            // The read position keeps sweeping for as long as the sound does, then rests.
            if (playMs < soundEndsMs) {
                motion.progress(listenStart, Int.MAX_VALUE)
                scan = ((playMs * SCAN_PER_SECOND / 1000) % SAMPLES).toInt()
            }
        }

        drawTools(p)
        drawScreen(p, wave, scan)
        chrome.description(p, description, listenKeys, listening)
    }

    private fun refresh(p: Px, index: Int, wave: List<Int>) {
        if (ctl.keys !== mKeys) {
            mKeys = ctl.keys
            listenKeys = ctl.k(Action.AUDITION).uppercase()
            previousKeys = ctl.k(Action.PREV_CHANNEL).uppercase()
            nextKeys = ctl.k(Action.NEXT_CHANNEL).uppercase()
            upKeys = ctl.k(Action.UP).uppercase()
        }
        if (wave !== mWave || index != mIndex) {
            // A sample that changed under the same wave flashes; another wave simply shows.
            val same = index == mIndex && mWave != null && p.full
            var stamp = Motion.OFF
            for (i in 0 until SAMPLES) {
                val s = if (i < wave.size) wave[i].coerceIn(0, WaveShapes.MAX) else 0
                if (!same) sampleFlash[i] = Motion.OFF
                else if (s != shown[i]) {
                    if (stamp == Motion.OFF) stamp = motion.start()
                    sampleFlash[i] = stamp
                }
                shown[i] = s
            }
            shape = -1
            for (k in SHAPES.indices) if (wave == SHAPES[k]) shape = k
            mWave = wave
            mIndex = index
        }
        val bank = song.gb.wave
        if (bank !== mBank || index != mUsageIndex) {
            mBank = bank
            mUsageIndex = index
            readUsage(bank, index)
        }
        val described = when {
            st.waveRow == 1 -> -1
            st.waveCol == USE -> 100 + GbWaveView.targetSound(ctl)
            else -> st.waveCol
        }
        if (described != mDescribed) {
            mDescribed = described
            description = if (described < 0) GbCartWaveWords.GRID else GbCartWaveWords.tool(st.waveCol, GbWaveView.targetSound(ctl))
        }
    }

    /** Which waves a wave sound plays, and the header's words for the sounds that play wave [index]. */
    private fun readUsage(bank: List<GbInstrument>, index: Int) {
        usedMask = 0
        var count = 0
        val list = StringBuilder()
        for (i in bank.indices) {
            val w = bank[i].wave
            if (w in 0 until WAVES) usedMask = usedMask or (1 shl w)
            if (w == index) {
                if (count++ > 0) list.append(", ")
                list.append(hex2(i + 1))
            }
        }
        if (count == 0) {
            detail[0] = "NO WAVE SOUND PLAYS THIS WAVE"; detail[1] = "NO SOUND PLAYS IT"; detail[2] = "NOT PLAYED"; detail[3] = "×0"
        } else {
            val sounds = if (count == 1) "SOUND" else "SOUNDS"
            detail[0] = "PLAYED BY $sounds $list"; detail[1] = "PLAYED BY $count $sounds"; detail[2] = "$count $sounds"; detail[3] = "×$count"
        }
    }

    /** Listen went down: when a wave sound plays this wave and is not muted, the screen follows it. */
    private fun startListening(p: Px, index: Int) {
        listenIndex = index
        listenStart = Motion.OFF
        if (!p.full) return
        val slot = GbWaveView.soundUsingWave(ctl, index)
        val ins = (if (slot > 0) song.instrument(GbBank.WAVE, slot) else null) ?: return
        if (song.firstChannelOf(GbBank.WAVE) < 0 || SoundTimeline.level(ins, 0.0) <= 0) return
        val cut = SoundTimeline.cutSeconds(ins)
        soundEndsMs = if (cut == null) Long.MAX_VALUE else (cut * 1000).toLong()
        listenStart = motion.start()
    }

    /** Whether the flash stamped at [stamps]`[i]` is still showing; a finished one is forgotten. */
    private fun flashing(p: Px, stamps: LongArray, i: Int): Boolean {
        val start = stamps[i]
        if (start == Motion.OFF) return false
        if (p.full && motion.progress(start, FLASH_MS) < 1f) return true
        stamps[i] = Motion.OFF
        return false
    }

    // ---- tools -------------------------------------------------------------------------------------------------

    /**
     * The tools in one row as wide as the screen under it, in three groups: the four generated shapes as pictures of
     * themselves, the four changes to the wave as it is, and the assignment to a wave sound. A shape's chip is lit
     * while the wave is exactly that shape. Spare width is shared out between the chips.
     */
    private fun drawTools(p: Px) {
        val y = TOOLS_TOP
        val w = p.w - 16
        val words = if (p.w >= CartSound.WIDE) WORD_WIDE else WORD
        // The row before spare room is shared out: eight chips, a pixel between neighbours, two group gaps.
        var fixed = 6 + 2 * GROUP_GAP
        for (i in 0 until USE) fixed += natural(p, words, i)
        val target = GbWaveView.targetSound(ctl).coerceIn(0, USE_LONG.size - 1)
        var use = USE_LONG[target]
        if (fixed + p.textWidth(use) + 6 > w) use = USE_SHORT[target]
        val spare = (w - fixed - p.textWidth(use) - 6).coerceAtLeast(0)
        val extra = spare / TOOLS
        val gap = GROUP_GAP + (spare - extra * TOOLS) / 2
        val focused = if (st.waveRow == 0) st.waveCol else -1
        var x = 8
        var fx = 0
        var fw = 0
        for (i in 0 until TOOLS) {
            // The last chip ends on the screen's right edge whatever the division left over.
            val cw = if (i == USE) maxOf(p.textWidth(use) + 6, 8 + w - x) else natural(p, words, i) + extra
            val focus = i == focused
            val flash = flashing(p, toolFlash, i)
            val lit = i == shape
            p.chip(x, y, cw, lit || flash, lane, flash)
            val ink = when {
                flash -> Cart.INK
                lit -> Cart.ON_ACCENT
                focus && v.controllerFocused -> if (ctl.editHeld) Cart.WHITE else Cart.GOLD
                else -> Cart.BONE
            }
            if (i < SHAPES.size) {
                val pw = minOf(cw - 6, SAMPLES)
                GbCartLcd.waveLine(p, x + (cw - pw) / 2, y + 3, pw, 7, SHAPES[i], ink)
            } else {
                val text = if (i == USE) use else words[i]
                p.text(text, x + (cw - p.textWidth(text)) / 2, y + 3, ink)
            }
            targets.add(TOOL + i, x, y - 2, cw + 1, 17)
            if (focus) { fx = x; fw = cw }
            x += cw + if (i == 3 || i == 7) gap else 1
        }
        // The cursor goes on last, so the chip after it cannot cut its corners off.
        if (fw > 0) {
            if (v.controllerFocused) p.cursor(fx - 1, y - 1, fw + 2, 15, ctl.editHeld)
            else p.corners(fx - 1, y - 1, fw + 2, 15, Cart.FOG)
        }
    }

    /** The width of tool chip [i] before spare room is shared out: a picture, or its word with three pixels each side. */
    private fun natural(p: Px, words: Array<String>, i: Int): Int =
        if (i < SHAPES.size) PICTURE_CHIP else maxOf(p.textWidth(words[i]) + 6, LEAST_CHIP)

    // ---- the Game Boy's screen ---------------------------------------------------------------------------------

    private fun drawScreen(p: Px, wave: List<Int>, scan: Int) {
        val x = 8
        val y = SCREEN_TOP
        val w = p.w - 16
        val h = chrome.bottom - y
        p.frame(x, y, w, h, GbCartLcd.L3, Cart.FOG)
        val iw = w - 4
        val ih = h - 4
        // Extra room is all the grid's: a cell grows a whole pixel at a time in each direction.
        cellW = ((iw - AXIS - 8) / SAMPLES).coerceAtLeast(2)
        cellH = ((ih - CAPTION - VALUES - 8) / LEVELS).coerceAtLeast(2)
        val gw = SAMPLES * cellW - 1
        val gh = LEVELS * cellH - 1
        val ax = x + 2 + (iw - AXIS - gw) / 2
        val gx = ax + AXIS
        val cy = y + 2 + (ih - CAPTION - gh - VALUES) / 2
        val gy = cy + CAPTION
        gridX = gx
        gridY = gy

        val pen = st.waveRow == 1
        val col = st.waveCol.coerceIn(0, SAMPLES - 1)
        val level = st.waveLevel.coerceIn(0, WaveShapes.MAX)
        val held = pen && (ctl.editHeld || stroke.drawing)

        // The caption: what the picture is, and where the pen stands in it. On the top level it also says where one
        // more step up leads, because the footer of a small canvas has no room for that hint.
        p.text("WAVE RAM", gx, cy, GbCartLcd.L0)
        if (pen && level == WaveShapes.MAX && v.controllerFocused && gw >= 166 + 53 + p.capWidth(upKeys)) {
            val capW = GbCartLcd.cap(p, gx + 59, cy - 1, upKeys)
            p.text("TOOLS", gx + 59 + capW + 3, cy, GbCartLcd.L1)
        }
        if (pen && gw >= 166) {
            val right = gx + gw
            p.textRight(hex1(level), right, cy, GbCartLcd.L0)
            p.textRight("LEVEL", right - 11, cy, GbCartLcd.L1)
            p.textRight(hex2(col), right - 49, cy, GbCartLcd.L0)
            p.textRight("SAMPLE", right - 66, cy, GbCartLcd.L1)
        }

        GbCartLcd.wave(p, gx, gy, cellW, cellH, wave, scan)
        targets.add(DRAW, gx, gy, SAMPLES * cellW, LEVELS * cellH)

        // A graticule on the lines between the cells: a cross where every eighth sample meets every fourth level,
        // the middle level dashed between the crosses, and a tick under the grid for each of those samples. A mark
        // shows only over empty cells, so it never joins two columns of the wave.
        var i = 4
        while (i < SAMPLES) {
            val vx = gx + i * cellW - 1
            val tallest = maxOf(shown[i - 1], shown[i])
            if (i % 8 == 0) p.rect(vx, gy + gh + 1, 1, 2, GbCartLcd.L1)
            var j = if (i % 8 == 0) 4 else 8
            while (j < LEVELS) {
                // The line between levels j - 1 and j, counted from the floor.
                val hy = gy + (LEVELS - j) * cellH - 1
                if (tallest < j - 1) {
                    p.rect(vx - 2, hy, 5, 1, GbCartLcd.L1)
                    if (i % 8 == 0) p.rect(vx, hy - 2, 1, 5, GbCartLcd.L1)
                }
                j += if (i % 8 == 0) 4 else 8
            }
            i += 4
        }

        // Samples that just changed are inked whole for a moment.
        for (k in 0 until SAMPLES) {
            if (sampleFlash[k] == Motion.OFF || !flashing(p, sampleFlash, k)) continue
            val s = shown[k]
            if (s > 0) p.rect(gx + k * cellW, gy + (LEVELS - s) * cellH, cellW - 1, s * cellH - 1, GbCartLcd.L0)
        }

        if (pen) drawPen(p, gx, gy, gw, gh, col, level, held)

        // The level axis: every fourth level named, and the pen's level in inverse over whatever it covers.
        val tx = ax + 1
        val ty = gy + (cellH - 8) / 2
        for (lv in LABELLED) {
            // A label the pen's plate would touch stands aside for it.
            if (pen && abs(lv - level) * cellH < 10) continue
            p.text(hex1(lv), tx, ty + (WaveShapes.MAX - lv) * cellH, GbCartLcd.L1)
        }
        if (pen) GbCartLcd.plate(p, hex1(level), tx, ty + (WaveShapes.MAX - level) * cellH, inverse = true)

        // Each sample's value under its column; the pen's column in inverse.
        if (cellW >= 6) {
            val vy = gy + gh + 5
            val inset = (cellW - 5) / 2
            val pad = minOf(inset, 3)
            for (k in 0 until SAMPLES) {
                val dx = gx + k * cellW + inset
                if (pen && k == col) {
                    p.rect(dx - pad, vy - 1, 5 + 2 * pad, 9, GbCartLcd.L0)
                    p.text(hex1(shown[k]), dx, vy, GbCartLcd.L3)
                } else p.text(hex1(shown[k]), dx, vy, if (sampleFlash[k] != Motion.OFF) GbCartLcd.L0 else GbCartLcd.L1)
            }
        }
    }

    /**
     * The pen in the screen's own shades: rails along its row and column on the lines between cells, and a box on
     * its cell that steps out and back with the blink. At rest the box is hollow, and shows the sample inside it
     * when the pen stands on the sample's own cell; while Edit is held or a finger draws it is inked, and the rails
     * with it. A pane without the controller shows only a quiet box.
     */
    private fun drawPen(p: Px, gx: Int, gy: Int, gw: Int, gh: Int, col: Int, level: Int, held: Boolean) {
        val x0 = gx + col * cellW - 1
        val y0 = gy + (WaveShapes.MAX - level) * cellH - 1
        val live = v.controllerFocused || held
        if (live) {
            val rail = if (held) GbCartLcd.L0 else GbCartLcd.L1
            p.rect(gx, y0, gw, 1, rail)
            p.rect(gx, y0 + cellH, gw, 1, rail)
            p.rect(x0, gy, 1, gh, rail)
            p.rect(x0 + cellW, gy, 1, gh, rail)
        }
        val b = if (held || !live) 0 else p.blink
        p.rect(x0 - b, y0 - b, cellW + 1 + 2 * b, cellH + 1 + 2 * b, if (live) GbCartLcd.L0 else GbCartLcd.L1)
        if (held) return
        p.rect(x0 + 1 - b, y0 + 1 - b, cellW - 1 + 2 * b, cellH - 1 + 2 * b, GbCartLcd.L3)
        if (shown[col] == level) p.rect(x0 + 2 - b, y0 + 2 - b, cellW - 3 + 2 * b, cellH - 3 + 2 * b, GbCartLcd.L0)
    }

    // ---- slots -------------------------------------------------------------------------------------------------

    override fun slotArt(p: Px, slot: Int, x: Int, y: Int, w: Int, h: Int, selected: Boolean) {
        GbCartLcd.waveLine(p, x, y + 1, w, h - 2, song.gb.waves.getOrNull(slot), if (selected) lane else Cart.FOG)
    }

    override fun slotUsed(slot: Int): Boolean = usedMask shr slot and 1 != 0

    // ---- touch: the same targets and the same edits as WavePainter ---------------------------------------------

    override fun down(x: Int, y: Int): Boolean {
        val id = targets.at(x, y)
        when {
            id >= CartSound.SLOT && id < CartSound.SLOT + WAVES -> {
                st.wave = id - CartSound.SLOT
                GbWaveView.publish(ctl)
            }
            // The caps at the ends of the strip do what the buttons they name do.
            id == CartSound.PREVIOUS -> GbWaveView.command(ctl, Action.PREV_CHANNEL)
            id == CartSound.NEXT -> GbWaveView.command(ctl, Action.NEXT_CHANNEL)
            id >= TOOL && id < TOOL + TOOLS -> {
                st.waveRow = 0
                st.waveCol = id - TOOL
                GbWaveView.applyTool(ctl, id - TOOL)
            }
            id == DRAW -> {
                stroke.begin(session, st.wave)
                paint(x, y)
            }
            id == CartSound.LISTEN -> if (!ctl.auditionHeld) { touchListening = true; ctl.press(Action.AUDITION) }
            else -> return false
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

    /** Draws on to the cell under the finger; the pen follows it while the view still shows the stroke's wave. */
    private fun paint(x: Int, y: Int) {
        if (!stroke.to(session, x, y, gridX, gridY, cellW, cellH)) return
        if (st.wave == stroke.wave) {
            st.waveRow = 1
            st.waveCol = stroke.sample
            st.waveLevel = stroke.level
        }
    }

    /** A tool that changed something flashes its chip, whether a tap or the Edit button applied it. */
    override fun edited(before: Song, selection: Selection) {
        if (!px.full || st.waveRow != 0) return
        val tool = st.waveCol
        val was = before.gb.waves.getOrNull(st.wave) ?: return
        val now = song.gb.waves.getOrNull(st.wave) ?: return
        val applied = when (tool) {
            0, 1, 2, 3 -> now !== was && now == SHAPES[tool]
            4 -> now !== was && now == WaveShapes.invert(was)
            5 -> now !== was && now == WaveShapes.rotate(was, -1)
            6 -> now !== was && now == WaveShapes.rotate(was, 1)
            7 -> now !== was && now == WaveShapes.smooth(was)
            USE -> before.gb.wave !== song.gb.wave && song.instrument(GbBank.WAVE, GbWaveView.targetSound(ctl))?.wave == st.wave
            else -> false
        }
        if (applied) toolFlash[tool] = motion.start()
    }
}
