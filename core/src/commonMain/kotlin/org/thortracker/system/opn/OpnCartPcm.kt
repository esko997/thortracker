package org.thortracker.system.opn

import org.thortracker.backend.OpnPlayerImage
import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.model.NumberText
import org.thortracker.model.Song
import org.thortracker.system.fm.FmCart
import org.thortracker.system.fm.Ym2608RhythmRom
import org.thortracker.ui.cart.CartFont
import org.thortracker.ui.cart.HitMap
import org.thortracker.ui.cart.Px

/**
 * The YM2608's two sampled players on the OPN family's Cartridge screen: the rhythm unit's six ROM drums (magenta)
 * and the ADPCM-B channel (yellow), as [OpnCartSoundPainter] shows them.
 *
 * - [drawDrums]: the six drums as pads, the one the Listen channel plays lit; this sound's level on a meter and its
 *   two outputs as lamps; the song's rhythm level; whether the ROM is there. A rhythm sound holds no drum of its own
 *   (the channel chooses), so all six stand on every rhythm sound's screen.
 * - [drawSample], the Sound face of an ADPCM sound: the recording it plays, a keyboard with its root note, its level,
 *   its outputs and the sample memory.
 * - [displaySample], the Sample page: the memory with every sample's share, the recording large, and the song's
 *   samples as a list with the sound's own marked.
 *
 * A recording's picture is its decoded samples, lowest and highest in each of [BINS] stretches, read once for each
 * sample and kept ([outline]); samples are immutable, so one is known by identity. The rhythm ROM is firmware the
 * host installs into the player and the app never holds, so the drums are drawn as what they are and not from data.
 */
internal class OpnCartPcm {
    companion object {
        const val BINS = 256

        /** Rows of one line of the Sample page's list. */
        const val LINE = 9

        private val NUMBERS = Array(256) { it.toString() }
        private val DRUM = Array(6) { OpnChip.RHYTHM_NAMES[it].uppercase() }
        private val DRUM_SHORT = arrayOf("KICK", "SNR", "CYM", "HAT", "TOM", "RIM")
    }

    // ---- recordings ------------------------------------------------------------------------------------------

    private val keys = arrayOfNulls<OpnaSample>(OpnSound.MAX_SAMPLES + 8)
    private val outlines = arrayOfNulls<ShortArray>(OpnSound.MAX_SAMPLES + 8)
    private var next = 0

    /** How many recordings have been decoded, for tests. */
    var decoded = 0
        private set

    /** [sample]'s decoded samples as [BINS] (lowest, highest) pairs; decoded the first time it is asked for. */
    fun outline(sample: OpnaSample): ShortArray {
        for (i in keys.indices) if (keys[i] === sample) return outlines[i]!!
        val pcm = OpnAdpcm.decode(sample.data)
        val bins = minOf(BINS, maxOf(1, pcm.size))
        val out = ShortArray(2 * BINS)
        for (b in 0 until bins) {
            val a = (b.toLong() * pcm.size / bins).toInt()
            val e = maxOf(a + 1, ((b + 1).toLong() * pcm.size / bins).toInt()).coerceAtMost(pcm.size)
            var lo = 0
            var hi = 0
            for (i in a until e) { val s = pcm[i].toInt(); if (s < lo) lo = s; if (s > hi) hi = s }
            // A recording shorter than the picture is stretched over it.
            for (k in b * BINS / bins until (b + 1) * BINS / bins) { out[2 * k] = lo.toShort(); out[2 * k + 1] = hi.toShort() }
        }
        keys[next] = sample
        outlines[next] = out
        next = (next + 1) % keys.size
        decoded++
        return out
    }

    /** The recording [bins] in the box [x], [y], [w], [h] around its middle row, a column a pixel; [head] (a column, or -1) is lit. */
    fun wave(p: Px, x: Int, y: Int, w: Int, h: Int, bins: ShortArray, colour: Int, head: Int = -1) {
        val half = (h - 1) / 2
        val mid = y + half
        for (c in 0 until w) {
            val a = c * BINS / w
            val b = maxOf(a + 1, (c + 1) * BINS / w)
            var lo = 0
            var hi = 0
            for (i in a until b) { val l = bins[2 * i].toInt(); val u = bins[2 * i + 1].toInt(); if (l < lo) lo = l; if (u > hi) hi = u }
            val top = mid - hi * half / 32768
            val bottom = mid - lo * half / 32768
            p.rect(x + c, top, 1, bottom - top + 1, if (c == head) OpnCartScreen.WHITE else colour)
        }
    }

    // ---- what the showing sound says ---------------------------------------------------------------------------

    private var level = 0
    private var levelMax = 31
    private var left = true
    private var right = true
    private val levelFact = Array(2) { "" }
    private var songLevel = ""
    private var romInstalled = false
    val bandTitle = Array(3) { "" }

    private var sample: OpnaSample? = null
    private var sampleIndex = -1
    private var sampleCount = 0
    private val sampleTitle = Array(3) { "" }
    private var sampleFacts = ""
    private var shared = ""
    private var missing = ""
    private var loops = false
    private var root = 48
    private var rootName = ""
    private var memory = arrayOf("", "", "")
    private var memoryUsed = 0
    var overFull = false
        private set
    private var rowNames = arrayOf<String>()
    private var rowFacts = arrayOf<String>()
    private var rowsFrom: List<OpnaSample>? = null
    private val keyLit = IntArray(1)
    private val keyColour = IntArray(1)

    /** Whether the showing ADPCM sound has a recording to play. */
    val hasSample: Boolean get() = sample != null

    /** Seconds the showing recording lasts at its own rate. */
    var seconds = 0.0
        private set

    fun readDrums(ins: OpnRhythmSound, song: Song, listenDrum: Int) {
        level = ins.level.coerceIn(0, 31)
        levelMax = 31
        left = ins.left
        right = ins.right
        romInstalled = Ym2608RhythmRom.installed
        levelFact[0] = if (level == 31) "FULL LEVEL" else "−${NumberText.fixed((31 - level) * 1.5, 1)} DB"
        levelFact[1] = levelFact[0]
        songLevel = "SONG ${song.opn.rhythmLevel}/63"
        val drum = DRUM[listenDrum.coerceIn(0, 5)]
        val rom = if (romInstalled) "ROM INSTALLED" else "ROM MISSING"
        bandTitle[0] = "LISTEN: $drum · $rom"; bandTitle[1] = "$drum · $rom"; bandTitle[2] = rom
    }

    fun readSample(ins: OpnAdpcmSound, song: Song, slot: Int) {
        val samples = song.opn.samples
        level = ins.level.coerceIn(0, 255)
        levelMax = 255
        left = ins.left
        right = ins.right
        loops = ins.loop
        root = ins.root
        rootName = song.system.noteName(ins.root)
        sampleCount = samples.size
        sampleIndex = if (ins.sample in samples.indices) ins.sample else -1
        val s = samples.getOrNull(ins.sample)
        sample = s
        if (s == null) {
            missing = if (samples.isEmpty()) "NO SAMPLES YET: ADVANCED ADDS ONE" else "NO SAMPLE CHOSEN"
            sampleTitle[0] = missing; sampleTitle[1] = "NO SAMPLE"; sampleTitle[2] = "NONE"
            sampleFacts = ""
            seconds = 0.0
            bandTitle[0] = missing; bandTitle[1] = "NO SAMPLE"; bandTitle[2] = "NO SAMPLE"
        } else {
            val number = hex2(ins.sample + 1)
            val name = s.name.ifEmpty { "(unnamed)" }.uppercase()
            sampleTitle[0] = "SAMPLE $number · $name"; sampleTitle[1] = "$number $name"; sampleTitle[2] = number
            seconds = s.seconds
            val time = OpnSampleMenu.seconds(s.seconds).uppercase()
            sampleFacts = "${s.rate} HZ · $time" + if (ins.loop) " · LOOPS" else ""
            bandTitle[0] = "$name · ${s.rate} HZ · $time"; bandTitle[1] = "$name · $time"; bandTitle[2] = name
        }
        levelFact[0] = "LEVEL ${NUMBERS[level]}"; levelFact[1] = NUMBERS[level]
        // Other sounds playing the same sample hear every change made to it, as the classic Sample row says.
        shared = ""
        if (s != null) for (other in OpnEdits.soundsUsing(song, ins.sample)) if (other != slot) shared += (if (shared.isEmpty()) "ALSO SOUND " else " ") + hex2(other)
        readMemory(song)
    }

    /** The sample memory and the song's samples, for the Sample page of any slot. */
    fun readMemory(song: Song) {
        val samples = song.opn.samples
        memoryUsed = song.opn.adpcmUsed
        val free = OpnEdits.free(song)
        overFull = free < 0
        val of = OpnPlayerImage.ADPCM_MEMORY / 1024
        val used = NumberText.fixed(memoryUsed / 1024.0, 1)
        memory[0] = if (overFull) "ADPCM-B MEMORY ${NumberText.fixed(-free / 1024.0, 1)} KIB OVER" else "ADPCM-B MEMORY $used OF $of KIB"
        memory[1] = if (overFull) "${NumberText.fixed(-free / 1024.0, 1)} KIB OVER" else "$used OF $of KIB"
        memory[2] = if (overFull) "OVER FULL" else "${used}K"
        if (samples !== rowsFrom) {
            rowsFrom = samples
            rowNames = Array(samples.size) { samples[it].name.ifEmpty { "(unnamed)" }.uppercase() }
            rowFacts = Array(samples.size) { "${samples[it].rate} HZ · ${NumberText.fixed(samples[it].stored / 1024.0, 1)}K" }
        }
    }

    // ---- the rhythm unit ---------------------------------------------------------------------------------------

    /**
     * The six drums in the box [x], [y], [w], [h]: three by two pads recorded in [hits] as `base + drum`, and beside
     * them this sound's level and outputs. [listen] is the drum the Listen channel plays (-1: none); [struck] lights
     * its pad white, for the moment a note is heard.
     */
    fun drawDrums(p: Px, hits: HitMap, base: Int, x: Int, y: Int, w: Int, h: Int, listen: Int, struck: Boolean) {
        val pal = OpnCartScreen.GLASS
        val side = (w * 28 / 100).coerceIn(84, 150)
        val gw = w - side - 8
        val pw = gw / 3
        val ph = h / 2
        // Each drum as large as its pad holds it in whole pixels, clear of the pad's edge and of its name.
        val scale = minOf((pw - 9) / OpnCartScreen.DRUM_WIDTH, (ph - 19) / OpnCartScreen.DRUM_HEIGHT).coerceIn(1, 5)
        for (i in 0..5) {
            val px0 = x + (i % 3) * pw
            val py = y + (i / 3) * ph
            val on = i == listen
            // The drum Listen plays stays marked without the ROM; only its picture goes dark, as every drum's does.
            val colour = if (on) (if (struck && romInstalled) OpnCartScreen.WHITE else OpnCartScreen.MAGENTA) else OpnCartScreen.DIM_MAGENTA
            val bw = pw - 3
            val bh = ph - 3
            // A pad: an outline, doubled and filled in the picture's lines for the drum Listen plays.
            p.rect(px0, py, bw, 1, colour); p.rect(px0, py + bh - 1, bw, 1, colour)
            p.rect(px0, py, 1, bh, colour); p.rect(px0 + bw - 1, py, 1, bh, colour)
            if (on) OpnCartScreen.hatch(p, px0 + 2, py + 2, bw - 4, bh - 4, OpnCartScreen.DIM_MAGENTA)
            val dw = OpnCartScreen.DRUM_WIDTH * scale
            val dh = OpnCartScreen.DRUM_HEIGHT * scale
            val name = if (p.textWidth(DRUM[i]) + 6 <= bw) DRUM[i] else DRUM_SHORT[i]
            val dy = py + (bh - dh - 10) / 2
            if (on) p.rect(px0 + (bw - dw) / 2 - 2, dy - 1, dw + 4, dh + 2, OpnCartScreen.BLACK)
            OpnCartScreen.drum(p, i, px0 + (bw - dw) / 2, dy, if (!romInstalled) OpnCartScreen.DIM_MAGENTA else if (on) OpnCartScreen.WHITE else colour, scale)
            val tw = p.textWidth(name)
            if (on) {
                p.rect(px0 + (bw - tw) / 2 - 2, py + bh - 11, tw + 4, 9, colour)
                p.text(name, px0 + (bw - tw) / 2, py + bh - 10, OpnCartScreen.BLACK)
            } else p.text(name, px0 + (bw - tw) / 2, py + bh - 10, if (romInstalled) pal.quiet else OpnCartScreen.DIM_MAGENTA)
            hits.add(base + i, px0, py, pw, ph)
        }
        val sx = x + gw + 8
        p.rect(sx - 5, y, 1, h, pal.dim)
        mixer(p, sx, y, side, h, OpnCartScreen.MAGENTA, "LEVEL", 31)
        var ly = y + h - 17
        if (h >= 70) { p.text(songLevel, sx, ly - 11, pal.quiet) }
        if (romInstalled) {
            p.text("RHYTHM ROM", sx, ly, pal.quiet)
            p.text("INSTALLED", sx, ly + 9, pal.text)
        } else {
            p.text("ROM MISSING", sx, ly, OpnCartScreen.RED)
            p.text(if (p.textWidth("DRUMS ARE SILENT") <= side) "DRUMS ARE SILENT" else "SILENT", sx, ly + 9, OpnCartScreen.RED)
        }
    }

    /** This sound's level on a meter and its two outputs as lamps, in a column [w] wide. */
    private fun mixer(p: Px, x: Int, y: Int, w: Int, h: Int, colour: Int, word: String, segments: Int) {
        val pal = OpnCartScreen.GLASS
        p.text(word, x, y, pal.text)
        p.textRight(NUMBERS[level], x + w, y, pal.text)
        val count = minOf(segments, w / OpnCartScreen.SEGMENT)
        OpnCartScreen.meter(p, x, y + 10, count, (level * count + levelMax / 2) / levelMax, colour)
        if (levelMax == 31) p.text(levelFact[0], x, y + 18, pal.quiet)
        val oy = y + if (levelMax == 31) 30 else 20
        if (oy + 9 > y + h) return
        p.text("OUT", x, oy + 1, pal.quiet)
        lamp(p, x + 24, oy, "L", left, colour)
        lamp(p, x + 38, oy, "R", right, colour)
        if (!left && !right && x + 54 + p.textWidth("SILENT") <= x + w) p.text("SILENT", x + 54, oy + 1, OpnCartScreen.RED)
    }

    private fun lamp(p: Px, x: Int, y: Int, letter: String, lit: Boolean, colour: Int) {
        if (lit) {
            p.rect(x, y, 11, 9, colour)
            p.text(letter, x + 3, y + 1, OpnCartScreen.BLACK)
        } else {
            p.rect(x, y, 11, 1, OpnCartScreen.DIM_BLUE); p.rect(x, y + 8, 11, 1, OpnCartScreen.DIM_BLUE)
            p.rect(x, y, 1, 9, OpnCartScreen.DIM_BLUE); p.rect(x + 10, y, 1, 9, OpnCartScreen.DIM_BLUE)
            p.text(letter, x + 3, y + 1, OpnCartScreen.DIM_BLUE)
        }
    }

    /** The Rhythm page's display: the six drums as a monitor of six lines, with the level and outputs this sound gives each. */
    fun displayDrums(p: Px, hits: HitMap, base: Int, x: Int, y: Int, w: Int, h: Int, listen: Int, struck: Boolean) {
        val pal = OpnCartScreen.GLASS
        val foot = 21
        val line = ((h - foot - 2) / 6).coerceIn(10, 30)
        val scale = if (line >= 26) 2 else 1
        for (i in 0..5) {
            val ly = y + i * line
            val on = i == listen
            val colour = if (on) (if (struck && romInstalled) OpnCartScreen.WHITE else OpnCartScreen.MAGENTA) else OpnCartScreen.DIM_MAGENTA
            if (i > 0) FmCart.dots(p, x, ly - 1, w, 1, pal.dim, 2)
            val icon = line >= OpnCartScreen.DRUM_HEIGHT * scale + 2
            val tx = if (icon) x + OpnCartScreen.DRUM_WIDTH * scale + 5 else x
            if (icon) OpnCartScreen.drum(p, i, x, ly + (line - 1 - OpnCartScreen.DRUM_HEIGHT * scale) / 2, colour, scale)
            val ty = ly + (line - 8) / 2
            if (on) OpnCartScreen.plate(p, tx - 2, ty - 1, DRUM[i], colour)
            else p.text(DRUM[i], tx, ty, if (romInstalled) pal.quiet else OpnCartScreen.DIM_MAGENTA)
            // The level this sound gives the drum, and its outputs.
            val mx = tx + 7 * CartFont.ADVANCE + 2
            val count = ((x + w - 16 - mx) / OpnCartScreen.SEGMENT).coerceIn(0, 31)
            if (count >= 8) OpnCartScreen.meter(p, mx, ty + 1, count, (level * count + 15) / 31, colour)
            p.text("L", x + w - 12, ty, if (left) colour else OpnCartScreen.DIM_BLUE)
            p.text("R", x + w - 5, ty, if (right) colour else OpnCartScreen.DIM_BLUE)
            hits.add(base + i, x, ly, w, line)
        }
        val fy = y + h - foot + 4
        p.rect(x, fy - 3, w, 1, pal.dim)
        if (romInstalled) p.text(if (p.textWidth("RHYTHM ROM INSTALLED") <= w) "RHYTHM ROM INSTALLED" else "ROM INSTALLED", x, fy, pal.text)
        else p.text(if (p.textWidth("ROM MISSING: DRUMS SILENT") <= w) "ROM MISSING: DRUMS SILENT" else "ROM MISSING", x, fy, OpnCartScreen.RED)
        val fact = levelFact[0]
        p.text(songLevel, x, fy + 9, pal.quiet)
        if (p.textWidth(songLevel) + 8 + p.textWidth(fact) <= w) p.textRight(fact, x + w, fy + 9, pal.quiet)
    }

    // ---- the ADPCM channel -------------------------------------------------------------------------------------

    /**
     * An ADPCM sound in the box [x], [y], [w], [h]: the recording, the keyboard with its root, and beside them its
     * level, its outputs, the pitch a note takes ([pitch] draws it into the box it is given) and the memory.
     * [headAt] is how far through the recording a heard note is (0..1, below 0: not heard).
     */
    fun drawSample(p: Px, x: Int, y: Int, w: Int, h: Int, headAt: Float, fm: OpnCartFm) {
        val pal = OpnCartScreen.GLASS
        val side = (w * 28 / 100).coerceIn(84, 150)
        val gw = w - side - 8
        val s = sample
        // The recording.
        val facts = p.textWidth(sampleFacts)
        val titleRoom = if (facts + 8 + p.textWidth(sampleTitle[2]) <= gw) gw - facts - 8 else gw
        FmCart.options(p, sampleTitle, x, y, titleRoom, if (s == null) OpnCartScreen.RED else pal.text)
        if (titleRoom < gw) p.textRight(sampleFacts, x + gw, y, pal.quiet)
        val keys = if (h >= 60) (if (h >= 130) 22 else 14) else 0
        val wy = y + 10
        val wh = y + h - (if (keys > 0) keys + 12 else 0) - wy
        if (wh >= 8) {
            val mid = wy + (wh - 1) / 2
            FmCart.dots(p, x, mid, gw, 1, pal.dim, 2)
            if (s != null) {
                wave(p, x, wy, gw, wh, outline(s), OpnCartScreen.YELLOW, if (headAt >= 0f) (headAt * (gw - 1)).toInt() else -1)
                if (loops) {
                    // A looping sample goes back to its start: the mark stands at both ends.
                    p.rect(x, wy, 1, wh, OpnCartScreen.BLUE); p.rect(x + gw - 1, wy, 1, wh, OpnCartScreen.BLUE)
                    p.text("↻", x + gw - 8, wy + 1, OpnCartScreen.BLUE)
                }
            }
        }
        // The keyboard: as many octaves as have keys wide enough to tell apart, around the root, which is lit.
        if (keys > 0) {
            val octaves = (gw / (7 * 5)).coerceIn(2, 8)
            val key = (gw / (7 * octaves)).coerceIn(5, 9)
            val first = (root / 12 - (octaves - 1) / 2).coerceIn(0, maxOf(0, 8 - octaves))
            val kw = 7 * octaves * key - 1
            val kx = x + (gw - kw) / 2
            val ky = y + h - keys
            keyLit[0] = root - first * 12
            keyColour[0] = OpnCartScreen.YELLOW
            OpnCartScreen.keyboard(p, kx, ky, key, keys, octaves, keyLit, keyColour, 1)
            p.text("ROOT", x, ky - 10, pal.quiet)
            p.text(rootName, x + 30, ky - 10, pal.text)
            val mark = OpnCartScreen.keyX(kx, key, root - first * 12)
            if (mark - 2 > x + 30 + p.textWidth(rootName) + 4) p.text("▼", mark - 2, ky - 9, OpnCartScreen.YELLOW)
        }
        // Beside it: level, outputs, pitch, memory.
        val sx = x + gw + 8
        p.rect(sx - 5, y, 1, h, pal.dim)
        mixer(p, sx, y, side, h, OpnCartScreen.YELLOW, "LEVEL", 32)
        val my = y + h - 17
        if (my - (y + 34) >= 16) fm.pitchStrip(p, sx, y + 34, side, minOf(17, my - (y + 34) - 2), OpnCartScreen.YELLOW)
        memoryBar(p, sx, my, side)
    }

    /** The sample memory in a column [w] wide: how much is used in words, and the same as a bar. */
    private fun memoryBar(p: Px, x: Int, y: Int, w: Int) {
        val pal = OpnCartScreen.GLASS
        p.text(if (p.textWidth(memory[1]) <= w) memory[1] else memory[2], x, y, if (overFull) OpnCartScreen.RED else pal.quiet)
        val count = w / OpnCartScreen.SEGMENT
        val lit = (memoryUsed.toLong() * count / OpnPlayerImage.ADPCM_MEMORY).toInt().coerceIn(if (memoryUsed > 0) 1 else 0, count)
        OpnCartScreen.meter(p, x, y + 10, count, lit, if (overFull) OpnCartScreen.RED else OpnCartScreen.YELLOW)
    }

    /**
     * The Sample page's display: the memory, the sound's recording large, and the song's samples as a list recorded
     * in [hits] as `base + index`, the sound's own on a plate. Returns nothing; [first] is where the list starts.
     */
    fun displaySample(p: Px, hits: HitMap, base: Int, x: Int, y: Int, w: Int, h: Int, headAt: Float) {
        val pal = OpnCartScreen.GLASS
        // The memory: words, and a bar with every sample's share; at the right, the other sounds that play this sample.
        val used = FmCart.options(p, memory, x, y, w, if (overFull) OpnCartScreen.RED else pal.text)
        if (shared.isNotEmpty() && used + 8 + p.textWidth(shared) <= w) p.textRight(shared, x + w, y, pal.quiet)
        val samples = rowsFrom ?: return
        val by = y + 10
        p.rect(x, by, w, 5, OpnCartScreen.DIM_BLUE)
        var stored = 0
        for (i in samples.indices) {
            val from = (stored.toLong() * w / OpnPlayerImage.ADPCM_MEMORY).toInt()
            stored += samples[i].stored
            val to = (stored.toLong() * w / OpnPlayerImage.ADPCM_MEMORY).toInt().coerceAtMost(w)
            if (to > from) p.rect(x + from, by, maxOf(1, to - from - 1), 5, if (overFull) OpnCartScreen.RED else if (i == sampleIndex) OpnCartScreen.YELLOW else OpnCartScreen.DIM_YELLOW)
        }
        // The recording.
        val n = samples.size
        val listRows = (minOf(n, maxOf(3, (h - 70) / LINE))).coerceAtLeast(0)
        val listH = if (n == 0) 0 else listRows * LINE + 3
        val ty = by + 9
        val s = sample
        val facts = p.textWidth(sampleFacts)
        val titleRoom = if (facts + 8 + p.textWidth(sampleTitle[2]) <= w) w - facts - 8 else w
        FmCart.options(p, sampleTitle, x, ty, titleRoom, if (s == null) OpnCartScreen.RED else pal.text)
        if (titleRoom < w) p.textRight(sampleFacts, x + w, ty, pal.quiet)
        val wy = ty + 10
        val wh = y + h - listH - wy
        if (wh >= 8) {
            FmCart.dots(p, x, wy + (wh - 1) / 2, w, 1, pal.dim, 2)
            if (s != null) {
                wave(p, x, wy, w, wh, outline(s), OpnCartScreen.YELLOW, if (headAt >= 0f) (headAt * (w - 1)).toInt() else -1)
                if (loops) {
                    p.rect(x, wy, 1, wh, OpnCartScreen.BLUE); p.rect(x + w - 1, wy, 1, wh, OpnCartScreen.BLUE)
                    p.text("↻", x + w - 8, wy + 1, OpnCartScreen.BLUE)
                }
            }
        }
        if (n == 0) return
        // The song's samples, a run of them around the sound's own.
        val ly = y + h - listH + 3
        p.rect(x, ly - 2, w, 1, pal.dim)
        val first = (sampleIndex - listRows / 2).coerceIn(0, maxOf(0, n - listRows))
        for (k in 0 until listRows) {
            val i = first + k
            if (i >= n) break
            val ry = ly + k * LINE
            val on = i == sampleIndex
            val number = hex2(i + 1)
            if (on) OpnCartScreen.plate(p, x, ry - 1, number, OpnCartScreen.YELLOW) else p.text(number, x + 2, ry, pal.quiet)
            val fw = p.textWidth(rowFacts[i])
            val room = w - 19 - fw - 6
            val name = rowNames[i]
            if (p.textWidth(name) <= room) {
                p.text(name, x + 19, ry, if (on) pal.text else pal.quiet)
                p.textRight(rowFacts[i], x + w, ry, pal.quiet)
            } else if (p.textWidth(name) <= w - 19) p.text(name, x + 19, ry, if (on) pal.text else pal.quiet)
            hits.add(base + i, x, ry - 1, w, LINE)
        }
        if (n > listRows) {
            val track = listRows * LINE - 2
            p.rect(x + w - 1, ly, 1, track, OpnCartScreen.DIM_BLUE)
            p.rect(x + w - 1, ly + track * first / n, 1, maxOf(3, track * listRows / n), pal.quiet)
        }
    }

    // ---- slots -------------------------------------------------------------------------------------------------

    /** A rhythm sound's thumbnail: a drum head and two sticks, as loud as the sound's level. */
    fun slotDrum(p: Px, ins: OpnRhythmSound, x: Int, y: Int, w: Int, h: Int, colour: Int) {
        val bw = minOf(w, 9)
        val bx = x + (w - bw) / 2
        p.rect(bx, y + 4, bw, 1, colour)
        p.rect(bx, y + 5, 1, h - 5, colour); p.rect(bx + bw - 1, y + 5, 1, h - 5, colour)
        p.rect(bx, y + h - 1, bw, 1, colour)
        val fill = (ins.level * (h - 6) / 31).coerceIn(0, h - 6)
        if (fill > 0) p.rect(bx + 2, y + h - 1 - fill, bw - 4, fill, colour)
        p.rect(bx + 1, y + 1, 1, 2, colour); p.rect(bx + 2, y + 2, 1, 2, colour)
        p.rect(bx + bw - 2, y + 1, 1, 2, colour); p.rect(bx + bw - 3, y + 2, 1, 2, colour)
    }

    /** An ADPCM sound's thumbnail: its recording, or a broken line when it has none. */
    fun slotSample(p: Px, s: OpnaSample?, x: Int, y: Int, w: Int, h: Int, colour: Int) {
        if (s == null) {
            var k = 0
            while (k < w) { p.rect(x + k, y + h / 2, 1, 1, colour); k += 2 }
            return
        }
        wave(p, x, y, w, h, outline(s), colour)
    }
}
