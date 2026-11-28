package org.thortracker.system.nes

import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.editor.GestureToken
import org.thortracker.system.nes.NesInstrumentView.Row
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.CartFont
import org.thortracker.ui.cart.Px

/**
 * One wave of an N163 or FDS sound on the display, or the FDS modulation table: stored values as bars a touch can
 * draw on. It is the part of the NES pages that the shared wave display ([org.thortracker.ui.cart.CartWaveGrid])
 * would be, were that not fixed at 32 samples: an N163 wave has 4 to 240 samples and an FDS wave 64, so the columns
 * here are as wide as the room allows, down to several samples a pixel.
 *
 * The bars stand on [base] (the centre level of a wave, 0 of the modulation table) between [low] and [high]; the
 * axis names the two ends and the base. [draw] remembers where the plot is, so a touch can be turned back into a
 * sample and a level ([sampleAt], [levelAt]). Nothing here allocates.
 */
internal class NesCartWavePlot {
    companion object {
        private val NUMBERS = Array(256) { it.toString() }
        private val SIGNED = Array(130) { if (it <= 64) "-${64 - it}".let { s -> if (s == "-0") "0" else s } else "+${it - 64}" }

        /** A value of -64..63 with its sign, or a count 0..255. */
        fun name(value: Int, signed: Boolean): String = if (signed) SIGNED[(value + 64).coerceIn(0, 129)] else NUMBERS[value.coerceIn(0, 255)]
    }

    var graphX = 0
        private set
    var graphY = 0
        private set
    var graphWidth = 0
        private set
    var graphHeight = 0
        private set

    private var cell = 0
    private var size = 1
    private var low = 0
    private var high = 15

    /** Forgets the geometry: no touch lands on a plot that is not drawn. */
    fun hide() { graphWidth = 0 }

    val shown: Boolean get() = graphWidth > 0

    fun sampleAt(x: Int): Int = (if (cell > 0) (x - graphX) / cell else (x - graphX) * size / graphWidth.coerceAtLeast(1)).coerceIn(0, size - 1)

    /** The level at pixel row [y]: the nearest one, clamped to the plot's ends. */
    fun levelAt(y: Int): Int {
        val span = (graphHeight - 1).coerceAtLeast(1)
        val up = (graphY + graphHeight - 1 - y).coerceIn(0, span)
        return (low + (up * (high - low) * 2 + span) / (2 * span)).coerceIn(low, high)
    }

    private fun rowOf(value: Int): Int = graphY + graphHeight - 1 - (value - low) * (graphHeight - 1) / (high - low)

    /** The pixel row [value] is drawn on, for tests. */
    fun row(value: Int): Int = rowOf(value)

    /**
     * Draws [values] ([count] of them, each in [low]..[high]) in the box [x], [y], [w], [h] in the cartridge's hue.
     * [cursor] is the value under the cursor, framed when [focused] and inked while [held]; [overlay], when given,
     * is a second reading of the same entries drawn as a line over the bars (what the chip plays of a table).
     */
    fun draw(
        p: Px, x: Int, y: Int, w: Int, h: Int, values: List<Int>, count: Int, low: Int, high: Int, base: Int,
        cursor: Int, focused: Boolean, held: Boolean, cart: NesCartPpu.Cartridge, signed: Boolean = false, overlay: List<Int>? = null, lit: Boolean = true,
    ) {
        this.low = low
        this.high = high
        size = count.coerceAtLeast(1)
        val axis = (if (signed) 3 else if (high > 99) 3 else 2) * CartFont.ADVANCE + 3
        val gx = x + axis
        val gw = w - axis
        val gh = h - 10
        if (gw < 16 || gh < 12 || count <= 0) { hide(); return }
        cell = gw / count
        val width = if (cell > 0) cell * count else gw
        graphX = gx; graphY = y; graphWidth = width; graphHeight = gh
        val floor = y + gh - 1
        val baseY = rowOf(base)
        p.rect(gx, y, width, 1, NesCartPpu.RULE)
        p.rect(gx, floor, width, 1, NesCartPpu.RULE)
        p.rect(gx, baseY, width, 1, NesCartPpu.DIM)
        p.textRight(name(high, signed), gx - 3, y, NesCartPpu.QUIET)
        p.textRight(name(low, signed), gx - 3, floor - 6, NesCartPpu.QUIET)
        if (baseY - y >= 12 && floor - baseY >= 12) p.textRight(name(base, signed), gx - 3, baseY - 3, NesCartPpu.QUIET)

        val body = if (lit) cart.body else cart.deep
        val at = cursor.coerceIn(0, count - 1)
        if (cell > 0) {
            val gap = if (cell >= 3) 1 else 0
            for (i in 0 until count) {
                val vy = rowOf(values[i].coerceIn(low, high))
                val on = i == at && focused
                val bx = gx + i * cell
                val top = minOf(vy, baseY)
                p.rect(bx, top, cell - gap, maxOf(vy, baseY) - top + 1, if (on) (if (held) NesCartPpu.WHITE else NesCartPpu.GOLD) else body)
                if (!on) p.rect(bx, vy, cell - gap, 1, cart.cap)
            }
        } else for (cx in 0 until gw) {
            val i = cx * count / gw
            val vy = rowOf(values[i].coerceIn(low, high))
            val on = i == at && focused
            val top = minOf(vy, baseY)
            p.rect(gx + cx, top, 1, maxOf(vy, baseY) - top + 1, if (on) (if (held) NesCartPpu.WHITE else NesCartPpu.GOLD) else body)
            if (!on) p.rect(gx + cx, vy, 1, 1, cart.cap)
        }
        if (overlay != null && cell > 0) {
            // What the chip plays: a mark in each column, joined to the next.
            var before = Int.MIN_VALUE
            for (i in 0 until minOf(count, overlay.size)) {
                val oy = rowOf(overlay[i].coerceIn(low, high))
                val ox = gx + i * cell
                if (before != Int.MIN_VALUE && before != oy) p.rect(ox - 1, minOf(before, oy), 1, maxOf(before, oy) - minOf(before, oy) + 1, NesCartPpu.LOOP)
                p.rect(ox, oy, maxOf(1, cell - 1), 1, NesCartPpu.WHITE)
                before = oy
            }
        }

        // The cursor, and the numbers under the columns: as many as stay apart, and always the cursor's.
        val cw = maxOf(cell, 1)
        val cx = if (cell > 0) gx + at * cell else gx + at * gw / count
        val grow = if (focused) p.blink else 0
        p.corners(cx - 2 - grow, y - 2 - grow, maxOf(cw, 3) + 3 + 2 * grow, gh + 4 + 2 * grow, if (!focused) NesCartPpu.DIM else if (held) NesCartPpu.WHITE else NesCartPpu.GOLD)
        val ny = floor + 4
        val word = NUMBERS[at.coerceIn(0, 255)]
        val tw = p.textWidth(word)
        val nx = (cx + (cw - 1 - tw) / 2).coerceIn(gx, maxOf(gx, gx + width - tw))
        p.text(word, nx, ny, if (focused) NesCartPpu.WHITE else NesCartPpu.QUIET)
        var every = 1
        while ((if (cell > 0) every * cell else every * gw / count) < 19 && every < count) every *= 2
        var i = 0
        while (i < count) {
            if (i != at) {
                val s = NUMBERS[i.coerceIn(0, 255)]
                val sw = p.textWidth(s)
                val sx = (if (cell > 0) gx + i * cell + (cell - 1 - sw) / 2 else gx + i * gw / count).coerceAtLeast(gx)
                if (sx + sw <= gx + width && (sx + sw + 5 <= nx || sx >= nx + tw + 5)) p.text(s, sx, ny, NesCartPpu.DIM)
            }
            i += every
        }
    }
}

/**
 * The Waves page of an N163 or FDS sound on the display. For an N163 sound the chip's wave RAM comes first: its 256
 * samples as a strip, this sound's range on top, every other N163 sound's range in lanes below (in the warning
 * colour where it overlaps this one's), the channel registers hatched off at the end, and a line on the overlaps.
 * Then, for both chips, the sequence of waves (each a small picture with its number and repeat, the loop marked
 * above and the release as a line) and the shown wave's samples ([NesCartWavePlot]), which a finger can draw on.
 */
internal class NesCartWaves(v: PaneView, host: NesCartSoundPainter) : NesCartPage(v, host) {
    companion object {
        private const val THUMB = 28
        private const val THUMB_HEIGHT = 20
        private val NUMBER = Array(65) { it.toString() }
        private val REPEAT = Array(16) { "×$it" }
        private const val OTHERS = NesSystem.SLOTS
    }

    internal val plot = NesCartWavePlot()
    private val n163 = NesCartPpu.cartridge(NesChip.N163)
    private val fds = NesCartPpu.cartridge(NesChip.FDS)

    private var rIns: NesInstrument? = null
    private var rSound: NesSound? = null
    private var rWave = -1
    private var rCol = -1
    private var title = ""
    private var titleShort = ""
    private var overlap = ""
    private var overlapFrom: String? = null
    private var overlapRoom = -1
    private var overlapShown = ""
    private var conflict = false
    private var otherCount = 0
    private val otherAt = IntArray(OTHERS)
    private val otherSize = IntArray(OTHERS)
    private val otherLane = IntArray(OTHERS)
    private val otherClash = BooleanArray(OTHERS)

    private var thumbScroll = 0
    private var thumbs = 0

    private var gesture: GestureToken? = null
    private var drawSlot = 0
    private var drawWave = 0

    override val drawing: Boolean get() = gesture != null

    private fun read(ins: NesInstrument, shown: Int, col: Int) {
        val isFds = ins.chip == NesChip.FDS
        val waves = if (isFds) ins.fds.waves else ins.wave.waves
        val size = if (isFds) FdsSound.WAVE_SIZE else ins.wave.size
        title = "WAVE ${shown + 1} OF ${waves.size} · SAMPLE $col OF $size: ${waves[shown].getOrElse(col) { 0 }}"
        titleShort = "WAVE ${shown + 1} · SAMPLE $col: ${waves[shown].getOrElse(col) { 0 }}"
        otherCount = 0
        conflict = false
        if (isFds) { overlap = ""; return }
        val w = ins.wave
        val bank = song.nes.instruments
        val order = bank.indices.filter { it + 1 != st.instrument && bank[it].chip == NesChip.N163 }.sortedBy { bank[it].wave.position }
        val laneEnds = IntArray(3) { -1 }
        val clashing = ArrayList<Int>()
        for (index in order) {
            if (otherCount == OTHERS) break
            val o = bank[index].wave
            var lane = -1
            for (l in laneEnds.indices) if (lane < 0 && laneEnds[l] < o.position) lane = l
            if (lane < 0) { lane = 0; for (l in laneEnds.indices) if (laneEnds[l] < laneEnds[lane]) lane = l }
            laneEnds[lane] = maxOf(laneEnds[lane], o.position + o.size - 1)
            val clash = o.position < w.position + w.size && w.position < o.position + o.size && !(o.position == w.position && o.size == w.size && o.waves == w.waves)
            otherAt[otherCount] = o.position
            otherSize[otherCount] = o.size
            otherLane[otherCount] = lane
            otherClash[otherCount] = clash
            if (clash) clashing += index + 1
            otherCount++
        }
        conflict = clashing.isNotEmpty()
        overlap = when {
            conflict -> "OVERLAPS SOUND ${clashing.sorted().joinToString(", ") { hex2(it) }}"
            otherCount == 0 -> "NO OTHER N163 SOUND USES THE RAM"
            else -> "NO OVERLAP WITH THE OTHER $otherCount"
        }
    }

    override fun draw(p: Px, x: Int, y: Int, w: Int, h: Int, ins: NesInstrument, row: Row, focused: Boolean, tick: Int) {
        val isFds = ins.chip == NesChip.FDS
        val cart = if (isFds) fds else n163
        val waves = if (isFds) ins.fds.waves else ins.wave.waves
        val repeat = if (isFds) ins.fds.repeat else ins.wave.repeat
        val loop = if (isFds) ins.fds.loop else ins.wave.loop
        val release = if (isFds) ins.fds.release else ins.wave.release
        val size = if (isFds) FdsSound.WAVE_SIZE else ins.wave.size
        val top = if (isFds) FdsSound.SAMPLE.last else N163Wave.SAMPLE.last
        val centre = if (isFds) FdsEdits.CENTRE else N163Waves.CENTRE
        val count = waves.size
        if (count == 0) { plot.hide(); return }
        val shown = st.wave.coerceIn(0, count - 1)
        val col = st.waveCol.coerceIn(0, size - 1)
        if (ins !== rIns || song.nes !== rSound || shown != rWave || col != rCol) {
            rIns = ins; rSound = song.nes; rWave = shown; rCol = col
            read(ins, shown, col)
        }
        var cy = y
        if (!isFds) {
            // The RAM map: this sound's range over the other sounds' and the registers.
            val wave = ins.wave
            val channels = maxOf(1, song.nes.expansion.n163Channels)
            val ram = NesRules.n163WaveRam(channels)
            val mx = x + 24
            val mw = w - 24
            p.text("RAM", x, cy + 2, NesCartPpu.QUIET)
            p.rect(mx, cy, mw, 11, NesCartPpu.RULE)
            p.rect(mx + 1, cy + 1, mw - 2, 9, NesCartPpu.BLACK)
            val rx = mx + mw * ram / NesRules.N163_RAM_SAMPLES
            var k = rx
            while (k < mx + mw - 1) { p.rect(k, cy + 1, 1, 9, NesCartPpu.RULE); k += 2 }
            for (i in 0 until otherCount) {
                val ox = mx + mw * otherAt[i] / NesRules.N163_RAM_SAMPLES
                val ow = maxOf(2, mw * otherSize[i] / NesRules.N163_RAM_SAMPLES)
                p.rect(ox, cy + 6 + otherLane[i].coerceIn(0, 2), ow, 1, if (otherClash[i]) NesCartPpu.WARN else NesCartPpu.QUIET)
            }
            val wx = mx + mw * wave.position / NesRules.N163_RAM_SAMPLES
            val ww = maxOf(2, mw * wave.size / NesRules.N163_RAM_SAMPLES)
            p.rect(wx, cy + 1, ww, 4, cart.cap)
            if ((row == Row.WAVE_POSITION || row == Row.WAVE_SIZE) && focused) {
                p.corners(wx - 2 - p.blink, cy - 2 - p.blink, ww + 4 + 2 * p.blink, 15 + 2 * p.blink, if (host.held) NesCartPpu.WHITE else NesCartPpu.GOLD)
            }
            cy += 14
            if (overlap !== overlapFrom || w != overlapRoom) { overlapFrom = overlap; overlapRoom = w; overlapShown = p.fit(overlap, w) }
            p.text(overlapShown, x, cy, if (conflict) NesCartPpu.WARN else NesCartPpu.DIM)
            cy += 10
        }

        // The sequence of waves.
        val fit = maxOf(1, w / THUMB)
        thumbScroll = thumbScroll.coerceIn(maxOf(0, shown - fit + 1), shown)
        thumbScroll = thumbScroll.coerceIn(0, maxOf(0, count - fit))
        thumbs = minOf(fit, count - thumbScroll)
        val loopEnd = if (release >= 0) release else count
        val seqFocus = (row == Row.WAVE_INDEX || row == Row.WAVE_REPEAT) && focused
        for (k in 0 until thumbs) {
            val i = thumbScroll + k
            val bx = x + k * THUMB
            val on = i == shown
            if (loop in 0..i && i < loopEnd) p.rect(bx, cy, THUMB - 1, 2, NesCartPpu.LOOP)
            p.rect(bx, cy + 3, THUMB - 1, THUMB_HEIGHT, if (on) cart.body else NesCartPpu.RULE)
            p.rect(bx + 1, cy + 4, THUMB - 3, THUMB_HEIGHT - 2, NesCartPpu.BLACK)
            val wave = waves[i]
            val pw = THUMB - 5
            val ph = THUMB_HEIGHT - 6
            for (c in 0 until pw) {
                val value = wave[c * wave.size / pw].coerceIn(0, top)
                p.rect(bx + 2 + c, cy + 6 + ph - 1 - value * (ph - 1) / top, 1, 1, if (on) cart.cap else cart.body)
            }
            if (i == release) p.rect(bx - 1, cy, 1, THUMB_HEIGHT + 3, NesCartPpu.RELEASE)
            hits.add(NesCartAdvanced.THUMB + k, bx, cy, THUMB, THUMB_HEIGHT + 3)
        }
        if (shown >= thumbScroll && shown < thumbScroll + thumbs && seqFocus) {
            val bx = x + (shown - thumbScroll) * THUMB
            p.corners(bx - 2 - p.blink, cy + 1 - p.blink, THUMB + 3 + 2 * p.blink, THUMB_HEIGHT + 4 + 2 * p.blink, if (host.held) NesCartPpu.WHITE else NesCartPpu.GOLD)
        }
        cy += THUMB_HEIGHT + 5
        // Under the sequence: which wave each box is, and how many frames it plays.
        for (k in 0 until thumbs) {
            val i = thumbScroll + k
            val bx = x + k * THUMB
            p.text(NUMBER[(i + 1).coerceAtMost(64)], bx + 1, cy, if (i == shown) NesCartPpu.WHITE else NesCartPpu.DIM)
            // A wave that plays more than one frame says for how many.
            val frames = repeat.getOrElse(i) { 1 }.coerceIn(0, 15)
            if (frames > 1) p.textRight(REPEAT[frames], bx + THUMB - 3, cy, NesCartPpu.QUIET)
        }
        cy += 10

        // The shown wave's samples.
        val ph = y + h - cy
        if (ph < 34) { plot.hide(); return }
        val onSamples = row == Row.WAVE_SAMPLES && focused
        p.text(if (p.textWidth(title) <= w) title else titleShort, x, cy, if (onSamples) NesCartPpu.WHITE else NesCartPpu.QUIET)
        plot.draw(p, x, cy + 12, w, ph - 12, waves[shown], size, 0, top, centre, col, onSamples, host.held, cart)
        if (plot.shown) hits.add(NesCartAdvanced.WAVE, plot.graphX, plot.graphY, plot.graphWidth, plot.graphHeight)
    }

    // ---- touch: a wave box shows that wave; on the samples a touch draws, one undo step per stroke --------------

    override fun down(id: Int, x: Int, y: Int): Boolean {
        if (id >= NesCartAdvanced.THUMB && id < NesCartAdvanced.THUMB + thumbs) {
            st.wave = thumbScroll + id - NesCartAdvanced.THUMB
            focus(Row.WAVE_INDEX)
            return true
        }
        if (id != NesCartAdvanced.WAVE) return false
        val w = NesInstrumentView.waveSequence(song, st) ?: return false
        focus(Row.WAVE_SAMPLES)
        drawSlot = st.instrument
        drawWave = NesInstrumentView.waveIndex(st, w)
        gesture = session.beginGesture("Draw wave")
        strokeTo(x, y)
        return true
    }

    /** Sets the sample under [x] to the level at [y]. */
    private fun strokeTo(x: Int, y: Int) {
        val ins = song.nesInstrument(drawSlot) ?: return
        if (ins.chip != NesChip.N163 && ins.chip != NesChip.FDS) return
        val j = plot.sampleAt(x)
        val level = plot.levelAt(y)
        val wave = drawWave
        st.waveCol = j
        if (ins.chip == NesChip.FDS) session.editNesFds(drawSlot, "Draw wave") { FdsEdits.withSample(it, wave, j, level) }
        else {
            val ram = N163Waves.ram(song)
            session.editNesWave(drawSlot, "Draw wave") { N163Waves.withSample(it, wave, j, level, ram) }
        }
    }

    override fun move(x: Int, y: Int) {
        val g = gesture ?: return
        if (!session.isGestureOpen(g)) { gesture = null; return }
        strokeTo(x, y)
    }

    override fun release() {
        gesture?.let { session.endGesture(it) }
        gesture = null
    }
}
