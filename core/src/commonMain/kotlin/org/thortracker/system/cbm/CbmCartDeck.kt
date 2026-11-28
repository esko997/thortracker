package org.thortracker.system.cbm

import org.thortracker.backend.CbmImage
import org.thortracker.system.pce.PceCartRecording
import org.thortracker.ui.cart.Px

/**
 * The gate timing deck: the picture at the centre of the VIC-20 / C16 Sound screen. These chips have no volume per
 * voice, so a sound is made of two things only, and the deck shows both against the same row of player ticks:
 *
 * - **The lanes**, one track for every voice the chip has. The lane Listen plays on shows the sound's gate: a block
 *   for each tick the voice sounds (pinstriped where it is noise), nothing where the gate is off. A block is as
 *   tall as the master volume lets it be at that tick.
 * - **The one master volume**, under them on its own scale. A sound that leaves it alone shows the song's level,
 *   quietly. A sound whose volume envelope takes it shows its contour in the machine's caution colour, and the
 *   same contour is traced over every other voice's track, because whatever sounds there follows it too.
 *
 * A sample sound (TED only) is played by the volume register itself, so its recording stands on the volume's scale
 * and both voices' tracks are taped off for as long as it plays.
 *
 * A sound with a release point shows what OFF does: the last ticks of the deck play the release, after an OFF mark.
 *
 * The deck reads the sound once, when it or the room changes ([read]), into two arrays; drawing reads those and
 * allocates nothing. Its lettering is the painter's: the lines it shows are handed over as variants, longest first,
 * and the first that fits is drawn.
 */
internal class CbmCartDeck {
    companion object {
        const val MAX_TICKS = 128

        /** The lanes as the deck letters them, and in the one or two letters a narrow deck has room for. */
        val VIC_LANES = arrayOf("BASS", "ALTO", "SOPR", "NOISE")
        val TED_LANES = arrayOf("VOICE 1", "VOICE 2", "D/A")
        val VIC_BRIEF = arrayOf("B", "A", "S", "N")
        val TED_BRIEF = arrayOf("V1", "V2", "DA")

        /**
         * Lines of lettering a full deck has. Where there are not rows for all four they go in this order: the title
         * first, then the lane's note, then what the sound does to the volume; the volume's heading always stays.
         */
        const val FULL = 4
        const val VARIANTS = 4

        /** The step a held note's envelope [e] is on at tick [t]; -1 for an empty one. */
        fun heldStep(e: CbmEnvelope, t: Int): Int {
            val n = e.values.size
            if (n == 0) return -1
            val end = if (e.release in 1 until n) e.release else n
            if (t < end) return t
            return if (e.loop in 0 until end) e.loop + (t - end) % (end - e.loop) else end - 1
        }

        /** The step [e] is on at tick [t] of a note released at tick [off] (-1: never). */
        private fun stepAt(e: CbmEnvelope, t: Int, off: Int): Int {
            val n = e.values.size
            if (off < 0 || t < off || e.release !in 1 until n) return heldStep(e, t)
            return minOf(e.release + (t - off), n - 1)
        }

        private fun tail(e: CbmEnvelope): Int = if (e.release in 1 until e.values.size) e.values.size - e.release else 0

        /** The tick a held note of [e] falls silent for good, when its held part ends on [silent] without a loop. */
        private fun silentFrom(e: CbmEnvelope, silent: Int): Int {
            val n = e.values.size
            val end = if (e.release in 1 until n) e.release else n
            return if (end > 0 && e.loop !in 0 until end && e.values[end - 1] == silent) end - 1 else Int.MAX_VALUE
        }

        /** The tick after which a held note of [ins] makes no more sound by itself, or [Int.MAX_VALUE]. */
        fun endTick(ins: CbmInstrument): Int = minOf(silentFrom(ins.waves, CbmImage.WAVE_OFF), silentFrom(ins.volume, 0))
    }

    // ---- what it shows ---------------------------------------------------------------------------------------------

    /** Per tick: the wave the listening voice plays (0 off, 1 square, 2 noise) and the master volume. */
    val gate = IntArray(MAX_TICKS)
    val level = IntArray(MAX_TICKS)

    /** Ticks on the deck, and the one OFF falls on (-1: the sound has no release to show). */
    var ticks = 0
        private set
    var offAt = -1
        private set

    /** Whether the sound's volume envelope takes the master volume, and whether it is a sample sound. */
    var owned = false
        private set
    var recording = false
        private set

    /** How often the sound was read, for tests. */
    var reads = 0
        private set

    private var from: CbmInstrument? = null
    private var fromVolume = -1
    private var fromTicks = -1
    private var fromChip: CbmChip? = null

    /** The lines, longest wording first; an empty one ends the variants. */
    var title = Array(VARIANTS) { "" }
    var heading = Array(VARIANTS) { "" }
    var status = Array(VARIANTS) { "" }
    var note = Array(VARIANTS) { "" }

    /** Two lines for a sample sound that has no recording to show. */
    var missingFirst = ""
    var missingSecond = ""

    // ---- geometry --------------------------------------------------------------------------------------------------

    /** The paper the deck needs, from [measure]. */
    var paperWidth = 0
        private set
    var paperHeight = 0
        private set

    private var lanes = 4
    private var texts = FULL
    private var laneLines = 1
    private var scale = 1
    private var gapTitle = 0
    private var gapVolume = 0
    private var gapStatus = 0
    private var labelWidth = 0
    private var pad = 2

    /** Where the last frame put things: the tracks' left edge, each lane's track, and the volume's scale. */
    var tracksX = 0
        private set
    var tracksWidth = 0
        private set
    var lanesTop = 0
        private set
    var laneHeight = 0
        private set
    var lanePitch = 0
        private set
    var scaleTop = 0
        private set
    var scaleBottom = 0
        private set
    var unit = 1
        private set

    /** The first row of each line of lettering in the last frame, or -1 where the deck has no such line. */
    var titleY = -1
        private set
    var headingY = -1
        private set
    var statusY = -1
        private set
    var noteY = -1
        private set
    var left = 0
        private set
    var right = 0
        private set

    /**
     * Lays the deck out for a room of [width] by [height] canvas pixels inside the border: how many ticks, how tall
     * the tracks and the volume's scale are, and so how much paper it needs. [texts] is [FULL], or 1 for a small
     * deck that keeps only the volume's heading; [brief] letters the lanes in one or two letters.
     */
    fun measure(look: CbmCartLook, width: Int, height: Int, texts: Int, brief: Boolean) {
        lanes = look.chip.channels
        val line = look.line
        pad = if (look.wide > 1) 2 else 4
        val labelChars = if (look.chip == CbmChip.VIC) (if (brief) 1 else 5) else (if (brief) 2 else 7)
        labelWidth = (labelChars + 1) * look.column
        val most = if (look.chip == CbmChip.VIC) MAX_TICKS / 2 else MAX_TICKS
        ticks = ((width - 2 * pad - labelWidth + 1) / look.tick).coerceIn(1, most)
        // The paper ends where the last tick does: on the VIC that is a whole number of its wide columns.
        paperWidth = pad + labelWidth + ticks * look.tick - 1 + pad

        // Rows: every line and track at its least, then the room that is left, in the order it helps most.
        val rows = (height - 3) / line
        var t = texts
        while (t > 1 && rows < t + lanes + 2) t--
        this.texts = t
        val texts = t
        var spare = rows - (texts + lanes + 2)
        laneLines = 1; scale = 1; gapTitle = 0; gapVolume = 0; gapStatus = 0
        if (spare >= 1) { gapVolume = 1; spare-- }
        if (spare >= lanes) { laneLines = 2; spare -= lanes }
        if (spare >= 2) { scale = 2; spare -= 2 }
        if (texts >= 3 && spare >= 1) { gapTitle = 1; spare-- }
        if (texts >= 2 && spare >= 1) { gapStatus = 1; spare-- }
        if (spare >= lanes) { laneLines = 3; spare -= lanes }
        if (spare >= 2) { scale = 3; spare -= 2 }
        if (spare >= lanes) { laneLines = 4; spare -= lanes }
        if (spare >= 2) { scale = 4; spare -= 2 }
        val used = texts + gapTitle + gapVolume + gapStatus + lanes * laneLines + 2 * scale
        paperHeight = used * line + 3
    }

    /**
     * Reads [ins] as [sound]'s chip plays it over the deck's ticks. Returns true when what the deck shows changed.
     * It does nothing while the sound, the song's master volume and the number of ticks are the same.
     */
    fun read(sound: CbmSound, ins: CbmInstrument): Boolean {
        if (ins === from && sound.volume == fromVolume && ticks == fromTicks && sound.chip == fromChip) return false
        from = ins; fromVolume = sound.volume; fromTicks = ticks; fromChip = sound.chip
        reads++
        recording = ins.kind == CbmKind.SAMPLE
        owned = !recording && !ins.volume.isEmpty
        offAt = -1
        if (recording) return true
        // A sound that releases keeps the deck's last ticks for what OFF does.
        val longest = maxOf(tail(ins.volume), tail(ins.waves))
        if (longest > 0) offAt = ticks - (longest + 1).coerceIn(3, maxOf(3, ticks / 2))
        val top = sound.chip.maxVolume
        for (t in 0 until ticks) {
            val w = stepAt(ins.waves, t, offAt)
            gate[t] = (if (w < 0) ins.wave else ins.waves.values[w]).coerceIn(0, CbmImage.WAVE_NOISE)
            val v = stepAt(ins.volume, t, offAt)
            level[t] = (if (v < 0) sound.volume else ins.volume.values[v]).coerceIn(0, top)
        }
        return true
    }

    private fun pick(p: Px, lines: Array<String>, room: Int): String {
        for (i in lines.indices) if (lines[i].isNotEmpty() && p.textWidth(lines[i]) <= room) return lines[i]
        return ""
    }

    /**
     * Draws the deck on paper whose top-left pixel is ([x], [y]), sized as [measure] said. [listen] is the lane
     * Listen plays on; [vacant] draws a sound that is not there yet quietly. [lit] whitens what just changed;
     * [playTick] is the tick being heard (-1: none). For a sample sound [rec] holds [data] cut to the tracks' width,
     * [loopStart] is the frame it repeats from (-1: it plays once) and [playFrame] the frame being heard.
     */
    fun draw(
        p: Px, look: CbmCartLook, x: Int, y: Int, listen: Int, vacant: Boolean, lit: Boolean, playTick: Int,
        rec: PceCartRecording?, data: List<Int>?, loopStart: Int, playFrame: Int,
    ) {
        val line = look.line
        val top = look.chip.maxVolume
        val labels = if (look.chip == CbmChip.VIC) (if (labelWidth <= 2 * look.column) VIC_BRIEF else VIC_LANES) else (if (labelWidth <= 3 * look.column) TED_BRIEF else TED_LANES)
        val cx = x + pad
        var cy = y + 2
        left = cx
        tracksX = cx + labelWidth
        tracksWidth = ticks * look.tick - 1
        right = tracksX + tracksWidth
        val caution = owned || recording
        p.wide = look.wide

        titleY = -1; statusY = -1; noteY = -1
        // Over the lanes: the deck's title, and what the listening lane plays.
        if (texts >= 4) {
            titleY = cy
            p.text(pick(p, title, right - cx), cx, cy, look.ink)
            cy += line
        }
        if (texts >= 3) {
            noteY = cy
            // Under the title it is a quieter line; where the title has given way it leads the deck.
            p.text(pick(p, note, right - cx), cx, cy, if (texts >= 4 && !vacant) look.quiet else look.ink)
            cy += line
        }
        cy += gapTitle * line

        // The lanes.
        lanesTop = cy
        lanePitch = laneLines * line
        laneHeight = lanePitch - 1
        val th = laneHeight
        val dac = if (look.chip == CbmChip.TED) CbmImage.TED_DAC_CHANNEL else -1
        val allNoise = look.chip == CbmChip.VIC && listen == CbmImage.VIC_NOISE_CHANNEL
        for (lane in 0 until lanes) {
            val ty = cy + lane * lanePitch
            val on = lane == listen
            val label = labels[lane]
            val ly = ty + (th - 7) / 2
            if (on) {
                // The listening lane is lettered in reverse, as a selected line is on these machines.
                p.rect(cx - 2, ty - 1, p.textWidth(label) + 4, th + 1, if (vacant) look.quiet else look.ink)
                p.text(label, cx, ly, look.paper)
            } else p.text(label, cx, ly, look.quiet)
            if (look.track != look.paper) p.rect(tracksX, ty, tracksWidth, th, look.track) else p.rect(tracksX, ty + th, tracksWidth, 1, look.faint)
            if (recording) {
                if (lane == dac) {
                    if (data != null) p.rect(tracksX, ty, tracksWidth, th, look.gate[top])
                } else if (data != null) {
                    // Both voices are silent while the D/A plays: their tracks are taped off.
                    var t = 0
                    while (t < ticks) { p.rect(tracksX + t * look.tick, ty, minOf(look.tick, tracksWidth - t * look.tick), th, look.tape); t += 2 }
                }
                continue
            }
            if (on) {
                for (t in 0 until ticks) {
                    val g = gate[t]
                    if (g == 0) continue
                    val lv = level[t]
                    val bh = 1 + lv * (th - 1) / top
                    val bx = tracksX + t * look.tick
                    val colour = if (t == playTick || lit) look.lit else if (vacant) look.calm[lv] else look.gate[lv]
                    if (g == CbmImage.WAVE_NOISE || allNoise) {
                        var s = 0
                        while (s < look.tick - 1) { p.rect(bx + s, ty + th - bh, 1, bh, colour); s += 2 }
                    } else p.rect(bx, ty + th - bh, look.tick - 1, bh, colour)
                }
            } else if (owned && lane != dac) {
                // Whatever sounds on another voice follows the same contour: it is traced there, run by run.
                val cap = if (th >= 14) 2 else 1
                var t = 0
                while (t < ticks) {
                    val lv = level[t]
                    var end = t + 1
                    while (end < ticks && level[end] == lv) end++
                    val bh = 1 + lv * (th - 1) / top
                    p.rect(tracksX + t * look.tick, ty + th - bh, (end - t) * look.tick - 1, cap, if (lit) look.lit else look.hazard[maxOf(lv, 1)])
                    t = end
                }
            }
        }
        cy += lanes * lanePitch + gapVolume * line

        // The one master volume: its heading, then its scale under the same ticks. Where OFF falls, a mark runs down
        // the deck and is named on the heading's line, which it crosses.
        headingY = cy
        val offX = if (offAt >= 0 && !recording) tracksX + offAt * look.tick - 1 else -1
        var headingRoom = right - cx
        if (offX >= 0) {
            val word = "OFF"
            val wx = minOf(offX + 2, right - p.textWidth(word))
            p.text(word, wx, cy, look.off)
            headingRoom = wx - look.column - cx
        }
        p.text(pick(p, heading, headingRoom), cx, cy, if (caution) look.warn else look.ink)
        cy += line
        unit = look.step * scale
        val gh = 2 * scale * line - 1
        scaleBottom = cy + gh
        scaleTop = scaleBottom - top * unit
        if (look.track != look.paper) p.rect(tracksX, scaleTop, tracksWidth, top * unit, look.track)
        else {
            p.rect(tracksX, scaleTop, tracksWidth, 1, look.faint)
            p.rect(tracksX, scaleBottom, tracksWidth, 1, look.faint)
        }
        val axis = if (caution) look.warn else look.quiet
        val most = if (top == 15) "15" else "8"
        val axisRight = if (look.wide > 1) maxOf(cx + p.textWidth(most), tracksX - look.column - 2) else tracksX - 4
        p.textRight(most, axisRight, scaleTop, axis)
        // A scale two lines tall has room for its top only: a 0 under it would touch it.
        if (gh >= 20) p.textRight("0", axisRight, scaleBottom - 7, axis)
        if (recording) {
            if (data == null || rec == null) {
                val mid = tracksX + tracksWidth / 2
                val my = (scaleTop + scaleBottom) / 2
                if (p.textWidth(missingFirst) <= tracksWidth) p.text(missingFirst, mid - p.textWidth(missingFirst) / 2, my - (if (gh >= 20) 9 else 3), look.ink)
                if (gh >= 20 && p.textWidth(missingSecond) <= tracksWidth) p.text(missingSecond, mid - p.textWidth(missingSecond) / 2, my + 2, look.quiet)
            } else {
                // The recording, frame for frame on the volume's own nine steps: the D/A is the volume register.
                p.rect(tracksX, scaleBottom - (CbmImage.DAC_MAX / 2) * unit, tracksWidth, 1, look.faint)
                for (k in 0 until rec.width) {
                    val hi = rec.high(k).coerceAtMost(top)
                    val lo = rec.low(k).coerceAtMost(hi)
                    p.rect(tracksX + k, scaleBottom - hi * unit, 1, (hi - lo) * unit + 1, look.hazard[maxOf(hi, 1)])
                }
                if (loopStart >= 0) {
                    val lx = tracksX + rec.offsetOf(loopStart, data.size)
                    // A line down the lanes and the scale, stopping short of the heading between them.
                    p.rect(lx, lanesTop, 1, lanes * lanePitch, look.cursor)
                    p.rect(lx, scaleTop - 2, 1, scaleBottom - scaleTop + 2, look.cursor)
                    p.rect(lx, scaleTop - 2, right - lx, 1, look.cursor)
                    // The loop is named on the D/A's own track, over the frames that repeat.
                    val word = if (right - lx >= p.textWidth("LOOP") + 4) "LOOP" else "↻"
                    val wx = if (lx + 3 + p.textWidth(word) <= right) lx + 3 else lx - 2 - p.textWidth(word)
                    if (wx >= tracksX && dac >= 0) p.text(word, wx, lanesTop + dac * lanePitch + (th - 7) / 2, look.paper)
                }
                if (playFrame in 0 until data.size) {
                    val fx = tracksX + rec.offsetOf(playFrame, data.size)
                    p.rect(fx, lanesTop, 1, lanes * lanePitch, look.lit)
                    p.rect(fx, scaleTop, 1, scaleBottom - scaleTop, look.lit)
                }
            }
        } else for (t in 0 until ticks) {
            val lv = level[t]
            if (lv == 0) continue
            val colour = if (t == playTick || (lit && owned)) look.lit else if (owned) look.hazard[lv] else look.calm[lv]
            p.rect(tracksX + t * look.tick, scaleBottom - lv * unit, look.tick - 1, lv * unit, colour)
        }
        if (offX >= 0) p.rect(offX, lanesTop - 1, 1, scaleBottom - lanesTop + 2, look.off)
        cy += 2 * scale * line + gapStatus * line

        if (texts >= 2) {
            statusY = cy
            p.text(pick(p, status, right - cx), cx, cy, if (caution) look.warn else look.ink)
        }
        p.wide = 1
    }

    /** The lane whose track holds canvas row [y], or -1. */
    fun laneAt(y: Int): Int = if (lanePitch > 0 && y >= lanesTop && y < lanesTop + lanes * lanePitch) (y - lanesTop) / lanePitch else -1
}
