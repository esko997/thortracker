package org.thortracker.system.gba

import org.thortracker.system.fm.FmCart
import org.thortracker.system.gba.GbaCartLcd.LENS_WIDTH
import org.thortracker.system.gba.GbaCartLcd.SHOULDER_ROWS
import org.thortracker.ui.cart.HitMap
import org.thortracker.ui.cart.Px

/**
 * The handheld on the GBA Sound screen ([GbaCartLcd]) and the three pictures its screen shows: the browsed sample
 * with its loop and the lens, the key map, and an envelope. It keeps what it says as strings, rebuilt only when
 * what they say changes, and the geometry of the last frame for touch.
 *
 * The sample picture is the screen's reason to be. Above, the whole recording from its stored frames, the loop
 * marked on it and the stretch under the lens underlined. Below, the lens: a few dozen frames as a held note plays
 * them (across the loop's seam, where clicks are made), each at its exact eight-bit level, with the 15,768 Hz
 * clock of Maxmod's mixer ticking under them. At a high key the clock is sparser than the frames and the frames it
 * steps over go dark: that is the aliasing the GBA is known for. At a low key it ticks several times a frame.
 * Where the frames under the lens are quiet the picture grows, a whole number of rows per level, so the eight-bit
 * steps show.
 */
internal class GbaCartScreen(private val pcm: GbaCartPcm) {
    companion object {
        /** The least room left beside the screen for the shell's wings on the Sound face. */
        const val WING = 64
        const val TITLE = 13

        /** The least room under the screen that makes a chin for the facts. */
        const val CHIN = 36
    }

    // ---- geometry of the last frame -------------------------------------------------------------------------

    /** The screen itself. */
    var x = 0; private set
    var y = 0; private set
    var w = 0; private set
    var h = 0; private set

    /** The whole-sample picture (0 wide: not shown) and the frames it spans. */
    var waveX = 0; private set
    var waveY = 0; private set
    var waveW = 0; private set
    var waveH = 0; private set
    var waveFrames = 0; private set

    /** The key map's grid: its first cell and a cell's size (0: not shown). */
    var gridX = 0; private set
    var gridY = 0; private set
    var cellW = 0; private set
    var cellH = 0; private set

    /** The envelope's plot (0 wide: not shown) and the ticks it spans. */
    var plotX = 0; private set
    var plotY = 0; private set
    var plotW = 0; private set
    var plotH = 0; private set
    var tickMax = 12; private set

    /** The shell's wings beside the screen (0 wide: none). */
    private var leftX = 0
    private var rightX = 0
    private var wingY = 0
    private var wingW = 0
    private var wingH = 0

    /** The chin under the screen on a tall shell (0 high: none). */
    private var chinX = 0
    private var chinY = 0
    private var chinW = 0
    private var chinH = 0

    fun hideAll() { waveW = 0; cellW = 0; plotW = 0 }

    // ---- the shell ------------------------------------------------------------------------------------------

    /** The Sound face's handheld at [px], [py], [pw] by [ph]: the shoulders on its corners, the screen in the middle, wings beside. */
    fun placeSound(p: Px, px: Int, py: Int, pw: Int, ph: Int) {
        GbaCartLcd.shell(p, px, py, pw, ph)
        chinH = 0
        val ix = px + 2
        val iy = py + 3
        val iw = pw - 4
        val ih = ph - 6
        val sw = GbaCartLcd.screenWidth(iw - 2 * LENS_WIDTH - 2 * WING, ih - 2 * LENS_WIDTH - 2)
        place(ix + (iw - sw) / 2, iy + (ih - sw * 2 / 3) / 2, sw)
        val shoulder = minOf(46, (iw - sw) / 2 - LENS_WIDTH - 6).coerceAtLeast(14)
        GbaCartLcd.shoulder(p, ix, iy - 1, iw, shoulder, false)
        GbaCartLcd.shoulder(p, ix, iy - 1, iw, shoulder, true)
        if (sw > 0) GbaCartLcd.lens(p, x, y, w, h)
        wings(ix, iy + SHOULDER_ROWS + 2, iw, ih - SHOULDER_ROWS - 4)
    }

    /**
     * The Advanced face's handheld: [words] are the page tabs on its top edge between the shoulders, [page] the one
     * showing, [used] the pages that hold something (underlined), [cursor] puts the cursor on the showing tab.
     * The tabs are recorded in [hits] as [tabId] + page. The screen takes the room under them.
     */
    fun placeAdvanced(
        p: Px, px: Int, py: Int, pw: Int, ph: Int, words: Array<String>, page: Int, used: BooleanArray,
        cursor: Boolean, held: Boolean, hits: HitMap, tabId: Int,
    ) {
        GbaCartLcd.shell(p, px, py, pw, ph)
        val ix = px + 2
        val iy = py + 3
        val iw = pw - 4
        val ih = ph - 6
        GbaCartLcd.shoulder(p, ix, iy - 1, iw, 15, false)
        GbaCartLcd.shoulder(p, ix, iy - 1, iw, 15, true)
        var tx = ix + 19
        for (i in words.indices) {
            val tw = p.textWidth(words[i]) + 6
            val on = i == page
            if (on) p.rect(tx, iy - 1, tw, SHOULDER_ROWS, GbaCartLcd.SHELL_DARK)
            p.text(words[i], tx + 3, iy, if (on) GbaCartLcd.LETTER else GbaCartLcd.LETTER_QUIET)
            if (used[i]) p.rect(tx + 3, iy + 8, tw - 6, 1, if (on) GbaCartLcd.LETTER else GbaCartLcd.LETTER_QUIET)
            if (on && cursor) p.cursor(tx - 1, iy - 2, tw + 2, SHOULDER_ROWS + 2, held)
            hits.add(tabId + i, tx - 1, py, tw + 1, SHOULDER_ROWS + 4)
            tx += tw + 1
        }
        val top = iy + SHOULDER_ROWS + 1
        val room = ih - SHOULDER_ROWS - 1
        val sw = GbaCartLcd.screenWidth(iw - 2 * LENS_WIDTH - 4, room - 2 * LENS_WIDTH - 2)
        val spare = room - 2 * LENS_WIDTH - 2 - sw * 2 / 3
        chinH = 0
        if (spare >= CHIN) {
            // A tall shell: the screen at the top and the facts on the chin under it, where the console has its name.
            place(ix + (iw - sw) / 2, top + LENS_WIDTH + 1, sw)
            chinX = ix + 6
            chinY = y + h + LENS_WIDTH + 5
            chinW = iw - 12
            chinH = top + room - chinY - 2
        } else place(ix + (iw - sw) / 2, top + LENS_WIDTH + 1 + spare / 2, sw)
        if (sw > 0) GbaCartLcd.lens(p, x, y, w, h)
        // Wings only where the screen has stopped growing and left the shell real room beside it.
        if (chinH == 0 && (iw - sw) / 2 - LENS_WIDTH >= WING) wings(ix, top + 2, iw, room - 4) else wingW = 0
    }

    private fun place(sx: Int, sy: Int, sw: Int) {
        x = sx; y = sy; w = sw; h = sw * 2 / 3
    }

    private fun wings(ix: Int, iy: Int, iw: Int, ih: Int) {
        wingW = (iw - w) / 2 - LENS_WIDTH - 8
        if (wingW < 40 || w == 0) { wingW = 0; return }
        leftX = ix + 4
        rightX = x + w + LENS_WIDTH + 4
        wingY = iy
        wingH = ih
    }

    // ---- the sample ---------------------------------------------------------------------------------------------

    private var sSample: GbaSample? = null
    private var sIndex = -1
    private var sKey = -1
    private var sUsers = -1
    private var title = ""
    private var titleRight = ""
    private var lensWord = ""
    private var stepText = ""
    private var lengthText = ""
    private var lengthShort = ""
    private val facts = Array(5) { "" }
    private val factsShort = Array(5) { "" }
    private var factCount = 0
    private var outText = "MIX ${GbaCartPcm.MIX_RATE} HZ"
    private var outShort = "${GbaCartPcm.MIX_RATE} HZ"

    private fun readSample(s: GbaSample?, index: Int, key: Int, names: Array<String>, users: Int) {
        if (s === sSample && index == sIndex && key == sKey && users == sUsers) return
        sSample = s; sIndex = index; sKey = key; sUsers = users
        if (s == null) { factCount = 0; return }
        title = "${GbaCartWords.two(index)} ${s.name.uppercase()}"
        val loop = s.loopEnd > s.loopStart
        titleRight = if (users > 1) "SHARED ×$users" else if (loop) "LOOP" else "ONE-SHOT"
        lensWord = if (loop) "SEAM" else "START"
        facts[0] = "${s.sampleRate} HZ"; factsShort[0] = facts[0]
        facts[1] = "ROOT ${names.getOrElse(s.rootNote) { "?" }}"; factsShort[1] = facts[1]
        facts[2] = "${s.pcm.size} FRAMES"; factsShort[2] = "${s.pcm.size} FR"
        facts[3] = GbaCartWords.seconds(s.pcm.size, s.sampleRate); factsShort[3] = facts[3]
        facts[4] = if (loop) "LOOP ${s.loopStart}-${s.loopEnd}" else "ONE-SHOT"; factsShort[4] = if (loop) "LOOP" else "ONCE"
        factCount = 5
        lengthText = "${s.pcm.size} FR · ${facts[3]}"
        lengthShort = "${s.pcm.size} FR"
        stepText = ""
    }

    /**
     * The browsed sample [s] (number [index]) at [key], shared by [users] sounds. [cursorEdge] is the loop edge the cursor
     * is on (1 its first frame, 2 its end, 0 none); [held] whitens it. [play] is the frame a held note is at, or -1.
     */
    fun sample(p: Px, s: GbaSample?, index: Int, key: Int, names: Array<String>, users: Int, cursorEdge: Int, held: Boolean, play: Int) {
        cellW = 0; plotW = 0; waveW = 0
        if (w == 0) return
        readSample(s, index, key, names, users)
        if (s == null || s.pcm.isEmpty()) {
            val mid = y + h / 2
            centred(p, "NO SAMPLE", mid - 10, GbaCartLcd.TEXT)
            centred(p, "TOOLS ADDS ONE", mid + 2, GbaCartLcd.QUIET)
            return
        }
        val pad = if (w >= 200) 5 else 3
        val left = x + pad
        val inner = w - 2 * pad
        p.text(fitted(p, 0, title, inner), left, y + 3, GbaCartLcd.TEXT)
        // Without wings the facts would be lost: the title then says how long the sample is.
        val right = if (users > 1 || wingW > 0 || chinH > 0) titleRight else if (p.textWidth(title) + 8 + p.textWidth(lengthText) <= inner) lengthText else lengthShort
        if (p.textWidth(title) + 8 + p.textWidth(right) <= inner) {
            p.textRight(right, left + inner, y + 3, if (users > 1) GbaCartLcd.CAUTION else GbaCartLcd.QUIET)
        }
        val body = h - 2 * TITLE
        val oh = body * 55 / 100
        val oy = y + TITLE
        val n = s.pcm.size
        waveX = left; waveY = oy; waveW = inner; waveH = oh; waveFrames = n
        pcm.overview(s.pcm, inner)
        val loop = s.loopEnd > s.loopStart
        if (loop) {
            val a = left + frameX(s.loopStart)
            val b = left + frameX(s.loopEnd)
            p.rect(a, oy, maxOf(1, b - a), oh, GbaCartLcd.LOOP_FILL)
        }
        pcm.trace.draw(p, left, oy, inner, oh, GbaCartLcd.WAVE, GbaCartLcd.WAVE_CAP, GbaCartLcd.RULE, ladder = false)
        if (loop) {
            edge(p, left + frameX(s.loopStart), oy, oh, false, if (cursorEdge == 1) (if (held) GbaCartLcd.WHITE else GbaCartLcd.GOLD) else GbaCartLcd.LOOP)
            edge(p, minOf(left + frameX(s.loopEnd), left + inner - 1), oy, oh, true, if (cursorEdge == 2) (if (held) GbaCartLcd.WHITE else GbaCartLcd.GOLD) else GbaCartLcd.LOOP)
        }
        if (play in 0 until n) p.rect(left + frameX(play), oy, 1, oh, GbaCartLcd.WHITE)

        // The lens, under a rule; the stretch it shows is underlined in the whole sample above it.
        val ly = oy + oh + 4
        val lh = y + h - TITLE - ly
        val cell = (inner / 32).coerceIn(3, 8)
        pcm.lens(s, key, inner / cell, cell)
        val count = pcm.lensCount
        if (count > 0) {
            val seam = pcm.lensSeam
            val first = pcm.lensFirst
            if (seam < 0) under(p, left, oy + oh + 1, first, first + count)
            else {
                under(p, left, oy + oh + 1, first, s.loopEnd)
                under(p, left, oy + oh + 1, s.loopStart, s.loopStart + count - seam)
            }
        }
        lens(p, left + (inner - count * cell) / 2, ly, count, cell, lh)

        if (stepText.isEmpty()) stepText = GbaCartWords.step(names.getOrElse(key) { "?" }, pcm.step)
        p.text(lensWord, left, y + h - 10, GbaCartLcd.QUIET)
        if (p.textWidth(lensWord) + 8 + p.textWidth(stepText) <= inner) {
            p.textRight(stepText, left + inner, y + h - 10, if (pcm.step > 0.0) GbaCartLcd.TEXT else GbaCartLcd.ALERT)
        }
    }

    /** Canvas column of frame [frame] (0..size) across the whole-sample picture, from its left edge. */
    fun frameX(frame: Int): Int = if (waveFrames <= 0) 0 else (frame.toLong() * waveW / waveFrames).toInt().coerceIn(0, waveW)

    /** The frame under canvas column [cx] of the whole-sample picture. */
    fun frameAt(cx: Int): Int = if (waveW <= 0) 0 else (((cx - waveX).toLong() * waveFrames + waveW / 2) / waveW).toInt().coerceIn(0, waveFrames)

    private fun edge(p: Px, ex: Int, ey: Int, eh: Int, end: Boolean, colour: Int) {
        p.rect(ex, ey, 1, eh, colour)
        p.rect(if (end) ex - 2 else ex, ey, 3, 3, colour)
        p.rect(if (end) ex - 2 else ex, ey + eh - 3, 3, 3, colour)
    }

    private fun under(p: Px, left: Int, uy: Int, from: Int, to: Int) {
        val a = frameX(from)
        val b = frameX(to.coerceAtMost(waveFrames))
        p.rect(left + a, uy, maxOf(1, b - a), 1, GbaCartLcd.READ)
    }

    private fun lens(p: Px, lx: Int, ly: Int, count: Int, cell: Int, lh: Int) {
        if (count == 0 || lh < 8) return
        val bars = lh - 4
        val half = (bars - 1) / 2
        val centre = ly + half
        val peak = pcm.lensPeak
        val zoom = half / peak
        p.rect(lx, centre, count * cell, 1, GbaCartLcd.RULE)
        val bw = if (cell >= 4) cell - 1 else cell
        for (k in 0 until count) {
            val v = pcm.lensValue[k]
            val size = if (v < 0) -v else v
            val rows = if (zoom >= 1) size * zoom else (size * half + peak / 2) / peak
            val colour = if (pcm.lensReads[k] > 0) GbaCartLcd.READ else GbaCartLcd.SKIP
            val bx = lx + k * cell
            when {
                v > 0 -> p.rect(bx, centre - rows, bw, rows, colour)
                v < 0 -> p.rect(bx, centre + 1, bw, rows, colour)
                else -> p.rect(bx, centre, bw, 1, colour)
            }
        }
        val seam = pcm.lensSeam
        if (seam > 0) {
            var dy = 0
            while (dy < bars) { p.rect(lx + seam * cell - 1, ly + dy, 1, 2, GbaCartLcd.LOOP); dy += 4 }
        }
        val cy = ly + lh - 2
        for (i in 0 until pcm.clockCount) p.rect(lx + pcm.clockX[i], cy, 1, 2, GbaCartLcd.CLOCK)
    }

    private val fitFrom = arrayOfNulls<String>(2)
    private val fitRoom = IntArray(2)
    private val fitShown = Array(2) { "" }

    /** [s] cut to [room], kept so a cut title is made once and not every frame. */
    private fun fitted(p: Px, slot: Int, s: String, room: Int): String {
        if (p.textWidth(s) <= room) return s
        if (fitFrom[slot] !== s || fitRoom[slot] != room) { fitFrom[slot] = s; fitRoom[slot] = room; fitShown[slot] = p.fit(s, room) }
        return fitShown[slot]
    }

    private fun centred(p: Px, s: String, ty: Int, colour: Int) {
        p.text(s, x + (w - p.textWidth(s)) / 2, ty, colour)
    }

    // ---- the wings ------------------------------------------------------------------------------------------

    /**
     * The shell beside the screen, where there is room: the sample's facts printed on the left, and on the right the
     * share of the sample's volume each of the two outputs gets at its pan, with the rate Maxmod mixes at.
     */
    fun drawWings(p: Px, s: GbaSample?, index: Int, key: Int, names: Array<String>, users: Int) {
        if (chinH == 0 && wingW == 0) return
        readSample(s, index, key, names, users)
        if (chinH > 0) { chin(p, s); return }
        if (wingW == 0) return
        val lines = if (s == null) 1 else factCount
        val step = if (wingH >= lines * 14) 13 else 10
        var ty = wingY + (wingH - lines * step) / 2
        if (s == null) p.text(p.fit("NO SAMPLE", wingW), leftX, ty, GbaCartLcd.LETTER_QUIET)
        else for (i in 0 until factCount) {
            val text = if (p.textWidth(facts[i]) <= wingW) facts[i] else factsShort[i]
            if (p.textWidth(text) <= wingW) p.text(text, leftX, ty, GbaCartLcd.LETTER)
            ty += step
        }

        // OUT, the two meters with their letters under them, and the mixing rate: 10 + meters + 22 rows.
        val out = if (p.textWidth(outText) <= wingW) outText else outShort
        val mh = minOf(wingH - 34, 64)
        if (mh < 12) return
        val my = wingY + (wingH - mh - 32) / 2 + 10
        val cx = rightX + wingW / 2
        p.text("OUT", cx - p.textWidth("OUT") / 2, my - 10, GbaCartLcd.LETTER_QUIET)
        val volume = s?.volume ?: 0
        val pan = s?.pan ?: 128
        meter(p, cx - 9, my, mh, volume * (255 - pan), 64 * 255)
        meter(p, cx + 3, my, mh, volume * pan, 64 * 255)
        p.text("L", cx - 8, my + mh + 3, GbaCartLcd.LETTER_QUIET)
        p.text("R", cx + 4, my + mh + 3, GbaCartLcd.LETTER_QUIET)
        if (p.textWidth(out) <= wingW) p.text(out, cx - p.textWidth(out) / 2, my + mh + 14, GbaCartLcd.LETTER_QUIET)
    }

    /** The same as the wings, laid across the chin: the facts in columns on the left, the outputs as bars on the right. */
    private fun chin(p: Px, s: GbaSample?) {
        val half = chinW / 2
        val lines = maxOf(1, (chinH + 3) / 11)
        if (s == null) p.text("NO SAMPLE", chinX, chinY, GbaCartLcd.LETTER_QUIET)
        else {
            val columns = maxOf(1, (factCount + lines - 1) / lines)
            val cw = half / columns
            for (i in 0 until factCount) {
                val text = if (p.textWidth(facts[i]) <= cw - 6) facts[i] else factsShort[i]
                if (p.textWidth(text) <= cw - 6) p.text(text, chinX + (i / lines) * cw, chinY + (i % lines) * 11, GbaCartLcd.LETTER)
            }
        }
        val ox = chinX + half + 6
        val ow = chinW - half - 6
        val out = if (p.textWidth(outText) <= ow - 30) outText else outShort
        p.text("OUT", ox, chinY, GbaCartLcd.LETTER_QUIET)
        p.textRight(out, ox + ow, chinY, GbaCartLcd.LETTER_QUIET)
        val volume = s?.volume ?: 0
        val pan = s?.pan ?: 128
        val bw = ow - 10
        for (side in 0..1) {
            val by = chinY + 12 + side * 10
            p.text(if (side == 0) "L" else "R", ox, by - 1, GbaCartLcd.LETTER_QUIET)
            p.rect(ox + 10, by, bw - 10, 6, GbaCartLcd.SHELL_DARK)
            val part = volume * (if (side == 0) 255 - pan else pan)
            val cols = ((part.toLong() * (bw - 12) + 64 * 255 / 2) / (64 * 255)).toInt()
            if (cols > 0) p.rect(ox + 11, by + 1, cols, 4, GbaCartLcd.LETTER)
        }
    }

    private fun meter(p: Px, mx: Int, my: Int, mh: Int, part: Int, whole: Int) {
        p.rect(mx, my, 6, mh, GbaCartLcd.SHELL_DARK)
        val rows = ((part.toLong() * (mh - 2) + whole / 2) / whole).toInt()
        if (rows > 0) p.rect(mx + 1, my + mh - 1 - rows, 4, rows, GbaCartLcd.LETTER)
    }

    // ---- the key map ----------------------------------------------------------------------------------------

    private var kIns: GbaInstrument? = null
    private var kSamples: List<GbaSample>? = null
    private var kKey = -1
    private var keyTitle = ""
    private var keyRight = ""
    private var keyShort = ""
    private var keyNumbers = Array(GbaSound.MAX_SAMPLES) { GbaCartWords.two(it) }
    private val octaves = Array(8) { "C$it" }

    /**
     * The 96 keys as eight octaves of twelve, each in the colour of the sample it plays (dark: silent) with that
     * sample's number; the cursor on [key], gold while the Key or Plays row has it ([focused]).
     */
    fun keymap(p: Px, ins: GbaInstrument, samples: List<GbaSample>, key: Int, names: Array<String>, focused: Boolean, held: Boolean) {
        waveW = 0; plotW = 0; cellW = 0
        if (w == 0) return
        if (ins !== kIns || samples !== kSamples || key != kKey) {
            kIns = ins; kSamples = samples; kKey = key
            val index = ins.keymap.getOrElse(key) { -1 }
            val name = names.getOrElse(key) { "?" }
            keyTitle = if (index < 0) "$name SILENT" else "$name PLAYS ${GbaCartWords.two(index)} ${samples.getOrNull(index)?.name?.uppercase().orEmpty()}"
            val distinct = ins.keymap.filter { it >= 0 }.distinct().size
            val mapped = ins.keymap.count { it >= 0 }
            keyRight = if (distinct == 0) "NOTHING MAPPED" else "$distinct SAMPLE${if (distinct == 1) "" else "S"} · $mapped KEYS"
            keyShort = if (distinct == 0) "SILENT" else "$mapped KEYS"
        }
        val pad = if (w >= 200) 5 else 3
        val inner = w - 2 * pad
        val left = x + pad
        p.text(fitted(p, 1, keyTitle, inner), left, y + 3, GbaCartLcd.TEXT)
        val right = if (p.textWidth(keyTitle) + 8 + p.textWidth(keyRight) <= inner) keyRight else keyShort
        if (p.textWidth(keyTitle) + 8 + p.textWidth(right) <= inner) p.textRight(right, left + inner, y + 3, GbaCartLcd.QUIET)
        val label = 13
        cellW = (inner - label) / 12
        cellH = ((h - TITLE - 3) / 8).coerceAtLeast(3)
        gridX = left + label + (inner - label - cellW * 12) / 2
        gridY = y + TITLE
        val numbers = cellW >= 13 && cellH >= 9
        for (o in 0 until 8) {
            val ry = gridY + o * cellH
            if (cellH >= 8) p.text(octaves[o], left, ry + (cellH - 8) / 2, GbaCartLcd.QUIET)
            for (s in 0 until 12) {
                val k = o * 12 + s
                val index = ins.keymap.getOrElse(k) { -1 }
                val cx = gridX + s * cellW
                val sharp = s == 1 || s == 3 || s == 6 || s == 8 || s == 10
                if (index < 0) {
                    p.rect(cx, ry, cellW - 1, cellH - 1, GbaCartLcd.GRID)
                } else {
                    p.rect(cx, ry, cellW - 1, cellH - 1, if (sharp) GbaCartLcd.HUES_SHARP[index % 16] else GbaCartLcd.HUES[index % 16])
                    if (numbers && index < keyNumbers.size) p.text(keyNumbers[index], cx + (cellW - 1 - p.textWidth(keyNumbers[index])) / 2, ry + (cellH - 8) / 2, GbaCartLcd.GROUND)
                }
            }
        }
        if (key in 0..95) {
            val cx = gridX + (key % 12) * cellW
            val cy = gridY + (key / 12) * cellH
            if (focused) p.corners(cx - 2 - p.blink, cy - 2 - p.blink, cellW + 3 + 2 * p.blink, cellH + 3 + 2 * p.blink, if (held) GbaCartLcd.WHITE else GbaCartLcd.GOLD)
            else p.corners(cx - 2, cy - 2, cellW + 3, cellH + 3, GbaCartLcd.TEXT)
        }
    }

    /** The key under a canvas point of the grid, or -1. */
    fun keyAt(px: Int, py: Int): Int {
        if (cellW <= 0 || px < gridX || py < gridY) return -1
        val s = (px - gridX) / cellW
        val o = (py - gridY) / cellH
        return if (s in 0..11 && o in 0..7) o * 12 + s else -1
    }

    // ---- an envelope ----------------------------------------------------------------------------------------

    private var eEnv: GbaEnvelope? = null
    private var ePan = false
    private var eStep = -1
    private var eBpm = -1
    private var envTitle = ""
    private var envRight = ""
    private var axisRight = ""

    /**
     * Envelope [env] as XM plays it: its points joined by lines, held after the last; the loop between its two
     * points tinted, the sustain point marked; [step] is the selected point, framed while [focused]. A pan envelope
     * ([pan]) has its centre marked; an envelope that is off is drawn quietly. [play] is the tick a held note is at.
     */
    fun envelope(p: Px, env: GbaEnvelope, pan: Boolean, step: Int, bpm: Int, focused: Boolean, held: Boolean, play: Int = -1) {
        waveW = 0; cellW = 0; plotW = 0
        if (w == 0) return
        val last = env.points.lastOrNull()?.tick ?: 0
        if (env !== eEnv || pan != ePan || step != eStep || bpm != eBpm) {
            eEnv = env; ePan = pan; eStep = step; eBpm = bpm
            envTitle = "${if (pan) "PAN" else "VOLUME"} ${if (env.enabled) "ON" else "OFF"}"
            val point = env.points.getOrNull(step)
            envRight = if (point == null) "" else "PT $step · T${point.tick} · ${point.value}"
            tickMax = maxOf(12, last)
            val hundredths = if (bpm <= 0) 0 else (tickMax * 250L + bpm / 2) / bpm
            axisRight = "$tickMax TICKS · ${hundredths / 100}.${(hundredths % 100).toString().padStart(2, '0')} S"
        }
        val pad = if (w >= 200) 5 else 3
        val inner = w - 2 * pad
        val left = x + pad
        val on = env.enabled
        p.text(envTitle, left, y + 3, if (on) GbaCartLcd.TEXT else GbaCartLcd.QUIET)
        if (p.textWidth(envTitle) + 8 + p.textWidth(envRight) <= inner) p.textRight(envRight, left + inner, y + 3, GbaCartLcd.QUIET)
        val label = 13
        plotX = left + label
        plotY = y + TITLE + 1
        plotW = inner - label
        plotH = h - 2 * TITLE - 2
        p.text(if (pan) "R" else "64", left, plotY, GbaCartLcd.QUIET)
        p.text(if (pan) "L" else "0", left, plotY + plotH - 7, GbaCartLcd.QUIET)
        if (pan) p.text("C", left, valueY(32) - 3, GbaCartLcd.QUIET)
        p.text("0", plotX, y + h - 10, GbaCartLcd.QUIET)
        if (p.textWidth(axisRight) + 12 <= plotW) p.textRight(axisRight, plotX + plotW, y + h - 10, GbaCartLcd.QUIET)
        p.rect(plotX, plotY + plotH - 1, plotW, 1, GbaCartLcd.RULE)
        FmCart.dots(p, plotX, valueY(32), plotW, 1, GbaCartLcd.GRID, 2)
        val n = env.points.size
        if (env.loopStart in 0 until n && env.loopEnd in 0 until n) {
            val a = tickX(env.points[env.loopStart].tick)
            val b = tickX(env.points[env.loopEnd].tick)
            p.rect(a, plotY, maxOf(1, b - a + 1), plotH - 1, GbaCartLcd.LOOP_FILL)
            p.rect(a, plotY, 1, plotH - 1, GbaCartLcd.LOOP)
            p.rect(b, plotY, 1, plotH - 1, GbaCartLcd.LOOP)
        }
        if (env.sustain in 0 until n) FmCart.dots(p, tickX(env.points[env.sustain].tick), plotY, 1, plotH - 1, GbaCartLcd.SUSTAIN, 2)
        val line = if (on) GbaCartLcd.ENVELOPE else GbaCartLcd.QUIET
        for (i in 1 until n) {
            val a = env.points[i - 1]
            val b = env.points[i]
            FmCart.line(p, tickX(a.tick), valueY(a.value), tickX(b.tick), valueY(b.value), line)
        }
        if (n > 0) {
            val end = env.points[n - 1]
            val ex = tickX(end.tick)
            if (ex < plotX + plotW - 1) FmCart.dots(p, ex + 2, valueY(end.value), plotX + plotW - ex - 2, 1, line, 2)
        }
        if (play in 0..tickMax) p.rect(tickX(play), plotY, 1, plotH - 1, GbaCartLcd.WHITE)
        for (i in 0 until n) {
            val pt = env.points[i]
            val px = tickX(pt.tick)
            val py = valueY(pt.value)
            val selected = i == step
            val size = if (selected) 5 else 3
            p.rect(px - size / 2, py - size / 2, size, size, if (selected) GbaCartLcd.TEXT else if (on) GbaCartLcd.POINT else GbaCartLcd.QUIET)
            if (selected && focused) p.corners(px - 4 - p.blink, py - 4 - p.blink, 9 + 2 * p.blink, 9 + 2 * p.blink, if (held) GbaCartLcd.WHITE else GbaCartLcd.GOLD)
        }
    }

    fun tickX(tick: Int): Int = plotX + (tick.toLong() * (plotW - 1) / tickMax.coerceAtLeast(1)).toInt()
    fun valueY(value: Int): Int = plotY + plotH - 2 - (value.coerceIn(0, 64) * (plotH - 2) + 32) / 64
    fun tickAt(px: Int): Float = (px - plotX).toFloat() * tickMax / (plotW - 1).coerceAtLeast(1)
    fun valueAt(py: Int): Int = (((plotY + plotH - 2 - py) * 64f) / (plotH - 2).coerceAtLeast(1) + 0.5f).toInt().coerceIn(0, 64)
}
