package org.thortracker.system.pokey

import kotlin.math.abs
import kotlin.math.roundToInt
import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.model.Song
import org.thortracker.system.nes.NesEnvelope
import org.thortracker.ui.cart.CartFont
import org.thortracker.ui.cart.Px

/**
 * The centre of the POKEY screen: what a note of the sound does to the chip's four channels, and the pitch it then
 * really plays.
 *
 * The four channels are four bands of the screen, top to bottom. The band a note sounds on is an orange bar, the
 * bands it takes besides (the low byte of a 16-bit counter, the clock of a high-pass filter) are purple bars, and a
 * channel it leaves alone stays the screen's blue. Each taken band says what the channel is for, which clock its
 * counter counts and the value the listening note loads into it (AUDF), and lines at the left edge tie the bands
 * together: a bracket for two counters joined into one, an arrow from a filter's clock to the tone it filters.
 * The bits this sets in the chip's control register stand beside them as AUDCTL.
 *
 * The tuning is a plot over the whole keyboard, C-0 on the left to B-8 on the right: one column a note, as far
 * above or below the middle line as the note comes out sharp or flat. Within ten cents is green, within twenty-five
 * gold, beyond that red, and a note the counter cannot reach at all is pinned to the edge in pink. So an 8-bit
 * counter shows its error growing up the keyboard, and joining two into sixteen bits flattens the plot to a line.
 * The listening note and A-4 are marked and written out.
 *
 * Beside the plot is what leaves the chip: the output after each fire of the counter, from the chip's own
 * generators ([PokeyCartChip]); a high-pass sound's pulse sweeping over two turns; a sample's stored levels. Under
 * it stands the level a held note has over its first half second.
 *
 * Everything is read from the sound once, when it, the listening channel or note, or the song's clocks change;
 * drawing allocates nothing.
 */
internal class PokeyCartChannels {
    companion object {
        const val NOTES = 108
        const val A4 = 57

        /** Cents within which a note counts as in tune, and beyond which it is off. */
        const val IN_TUNE = 10
        const val OFF = 25

        const val TUNED = 0
        const val NEAR = 1
        const val FAR = 2
        const val LIMIT = 3
        const val NO_PITCH = 4

        /** What a note does with a channel. */
        const val FREE = 0
        const val VOICE = 1
        const val PARTNER = 2

        /** Rows of one line of lettering on the screen, and of the menu line the page tabs stand on. */
        const val LINE = 9
        const val MENU = 11

        /** The narrowest a band can be and still say everything beside its tuning. */
        const val BAND_TEXT = 176

        const val TRACE = 96
        private const val LEVELS = 32

        /** Columns a second the output's trace runs past while the sound is heard. */
        private const val RUN_PER_SECOND = 24

        private const val T_FIRES = 0
        private const val T_SWEEP = 1
        private const val T_SAMPLE = 2
        private const val T_NONE = 3

        private val DIGIT = arrayOf("1", "2", "3", "4")
        private val OCTAVE = arrayOf("0", "1", "2", "3", "4", "5", "6", "7", "8")

        /** A distortion in a few capitals, by [PokeyDistortion] value. */
        val DISTORTION = arrayOf(
            "0 POLY NOISE", "2 GATED TONE", "4 POLY BUZZ", "6 GATED TONE", "8 NOISE", "A PURE TONE", "C BUZZ", "E PURE TONE", "VOLUME ONLY",
        )

        /** The kinds in a few capitals, by [PokeyKind] ordinal. */
        val KIND = arrayOf("8-BIT", "16-BIT", "HIGH-PASS", "16-BIT HP", "SAMPLES")
        private val PLAYS = arrayOf(
            "PLAYS ON ANY CHANNEL", "PLAYS ON POKEY 2, 4", "PLAYS ON POKEY 1, 2", "PLAYS ON POKEY 2", "PLAY ON POKEY 1, 2, 4",
        )
        private val AUDCTL_BIT = intArrayOf(0x80, 0x40, 0x20, 0x10, 0x08, 0x04, 0x02, 0x01)
        val AUDCTL_NAME = arrayOf("9-BIT NOISE", "1.79 ON 1", "1.79 ON 3", "JOIN 1+2", "JOIN 3+4", "HP 1 BY 3", "HP 2 BY 4", "15 KHZ")

        /** The level the volume envelope plays at tick [t] of a held note. */
        fun heldLevel(e: NesEnvelope, t: Int): Int {
            val step = heldStep(e, t)
            return if (step < 0) PokeyEnvelopeKind.VOLUME.fallback else e.values[step]
        }

        /** The step an envelope plays at tick [t] of a held note, or -1 when it has none. */
        fun heldStep(e: NesEnvelope, t: Int): Int {
            val n = e.values.size
            if (n == 0) return -1
            val end = if (e.release in 1 until n) e.release else n
            if (t < end) return t
            return if (e.loop in 0 until end) e.loop + (t - end) % (end - e.loop) else end - 1
        }
    }

    // ---- what was read, and from what ----------------------------------------------------------------------------

    private var seenIns: PokeyInstrument? = null
    private var seenSound: PokeySound? = null
    private var seenEmpty = false
    private var seenLane = -1
    private var seenAsked = -1
    private var seenHeard = -1

    /** No sound in the slot: the screen shows the prompt an Atari starts on. */
    var empty = true
        private set

    var kind = PokeyKind.TONE
        private set

    /** The channel the note plays on, and whether that is another than the Listen channel asked for. */
    var lane = 0
        private set
    var redirected = false
        private set

    /** Per POKEY channel: [FREE], [VOICE] or [PARTNER], and what its band says. */
    val state = IntArray(4)
    private val role = Array(4) { "" }
    private val clock = Array(4) { "" }
    private val audf = IntArray(4)
    private val audfShort = Array(4) { "" }
    private val audfLong = Array(4) { "" }
    private var partnerWord = ""

    /** The control register a note of the sound sets, with the song's own two bits. */
    var audctl = 0
        private set
    private var audctlWord = ""
    private var audctlNames = ""

    private var kindWord = ""
    private var playsOn = ""
    private var machineWord = ""

    /** Tenths of a cent each note is off, and how that grades: [TUNED], [NEAR], [FAR], [LIMIT], [NO_PITCH]. */
    private val cents = IntArray(NOTES)
    val grade = IntArray(NOTES)

    /** The listening note and what it plays. */
    var heard = 48
        private set
    private var heardName = ""
    private var heardReading = ""
    private var heardCents = ""
    private var heardNote = ""
    var heardGrade = NO_PITCH
        private set
    private var heardLine = ""
    private var heardLimit = false
    private var a4Reading = ""
    private var a4Cents = ""
    private var a4Grade = NO_PITCH
    private var a4Line = ""
    private var clockLine = ""
    private var playsLine = ""

    /** On the 15 kHz base the 4-bit patterns cannot play whole: the classic's warning. */
    var detuned = false
        private set

    // what leaves the chip
    private var traceKind = T_NONE
    private val bits = ByteArray(TRACE)
    private val sweep = ByteArray(TRACE)
    private val sampleLow = ByteArray(TRACE)
    private val sampleHigh = ByteArray(TRACE)
    private var sampleLoop = -1
    private var sampleFrom = -1
    private var sampleSize = 0
    private var sampleRate = 0.0
    private var traceLabel = ""
    private var traceHue = PokeyCartGtia.GOLD_HUE

    private val levels = IntArray(LEVELS)
    private var levelCount = 0

    /** How long a held note of the sound lasts, in milliseconds; [Long.MAX_VALUE] until it is released. */
    var soundEndsMs = Long.MAX_VALUE
        private set
    var tickHz = 60.0
        private set

    /** The counter value of POKEY [channel] for the listening note, as its band writes it; for tests. */
    fun audf(channel: Int): Int = audf[channel]
    fun cents(note: Int): Int = cents[note]

    /**
     * Reads [ins] (an empty slot's would-be sound when [actual] is null) playing [note] on [lane], when Listen was
     * asked for channel [asked]. Returns whether anything was read anew.
     */
    fun read(song: Song, actual: PokeyInstrument?, ins: PokeyInstrument, lane: Int, asked: Int, note: Int): Boolean {
        val sound = song.pokey
        if (ins === seenIns && sound === seenSound && (actual == null) == seenEmpty && lane == seenLane && asked == seenAsked && note == seenHeard) return false
        seenIns = ins; seenSound = sound; seenEmpty = actual == null; seenLane = lane; seenAsked = asked; seenHeard = note
        empty = actual == null
        kind = ins.kind
        this.lane = lane
        heard = note.coerceIn(0, NOTES - 1)
        redirected = !empty && asked !in ins.kind.lanes
        val machine = sound.machine
        val base15 = sound.base15
        machineWord = machine.label
        tickHz = PokeySystem.ticksPerSecond(song)

        val counter = PokeyPitch.counterOf(ins, lane)
        val sample = ins.kind == PokeyKind.SAMPLE
        val distortion = if (sample) PokeyDistortion.VOLUME_ONLY else ins.distortion.values.firstOrNull() ?: PokeyDistortion.PURE
        val fast = PokeyInstrumentView.fastOn(ins, lane)
        val base = if (base15) "15 KHZ" else "64 KHZ"
        val own = if (fast) "1.79 MHZ" else base

        // The channels: who takes which, on what clock, with which counter value for the listening note.
        for (ch in 0..3) { state[ch] = FREE; role[ch] = ""; clock[ch] = ""; audf[ch] = -1 }
        var control = sound.audctlByte
        val n = if (counter == null) -1 else PokeyPitch.chosen(machine, base15, ins, lane, heard * 64, distortion)
        val offset = if (ins.difference) ins.filterOffset.coerceIn(PokeyInstrument.DIFFERENCE_OFFSET) else ins.filterOffset
        var second = -1
        if (counter != null) when (ins.kind) {
            PokeyKind.TONE, PokeyKind.SAMPLE -> {
                take(lane, VOICE, if (sample) "♪ SAMPLES" else "♪ 8-BIT", own, n)
                if (fast) control = control or if (lane == 0) 0x40 else 0x20
            }
            PokeyKind.JOINED -> {
                take(lane, VOICE, "♪ HIGH BYTE", "COUNTS $lane", n shr 8)
                take(lane - 1, PARTNER, "LOW BYTE", own, n and 255)
                control = control or (if (lane == 1) 0x10 else 0x08)
                if (fast) control = control or if (lane == 1) 0x40 else 0x20
            }
            PokeyKind.FILTERED -> {
                second = (n + offset).coerceIn(0, counter.max)
                take(lane, VOICE, "♪ TONE", own, n)
                take(lane + 2, PARTNER, "HP CLOCK", own, second)
                control = control or (if (lane == 0) 0x04 else 0x02)
                if (fast) control = control or 0x60
            }
            PokeyKind.JOINED_FILTERED -> {
                second = (n + offset).coerceIn(0, counter.max)
                take(1, VOICE, "♪ HIGH BYTE", "COUNTS 1", n shr 8)
                take(0, PARTNER, "LOW BYTE", own, n and 255)
                take(3, PARTNER, "CLOCK HIGH", "COUNTS 3", second shr 8)
                take(2, PARTNER, "CLOCK LOW", own, second and 255)
                control = control or 0x1A
                if (fast) control = control or 0x60
            }
        }
        audctl = control
        audctlWord = "AUDCTL $" + hex2(control)
        audctlNames = AUDCTL_BIT.indices.filter { control and AUDCTL_BIT[it] != 0 }.joinToString(" · ") { AUDCTL_NAME[it] }
        partnerWord = if (ins.partnerVolume == 0) "SILENT" else "VOL ${ins.partnerVolume} · ${PokeyCartWords.DISTORTION[ins.partnerDistortion.coerceIn(0, 8)]}"
        kindWord = KIND[ins.kind.ordinal]
        playsOn = PLAYS[ins.kind.ordinal]
        playsLine = "$kindWord $playsOn"
        clockLine = "POKEY ${lane + 1} CLOCK $own"

        // The tuning of every note, and of the two that are written out.
        val silent = distortion == PokeyDistortion.VOLUME_ONLY && !sample
        for (k in 0 until NOTES) {
            if (silent || counter == null) { cents[k] = 0; grade[k] = NO_PITCH; continue }
            val c = PokeyPitch.cents(machine, base15, ins, lane, k * 64, distortion)
            cents[k] = (c * 10).coerceIn(-99999.0, 99999.0).roundToInt()
            val clamped = PokeyPitch.atLimit(ins, lane, PokeyPitch.chosen(machine, base15, ins, lane, k * 64, distortion))
            grade[k] = if (abs(c) <= IN_TUNE) TUNED else if (abs(c) <= OFF) NEAR else if (clamped) LIMIT else FAR
        }
        heardName = PokeySystem.noteName(heard)
        heardNote = "♪$heardName"
        heardGrade = grade[heard]
        heardLimit = false
        val noise = !sample && !PokeyDistortion.pitched(distortion)
        if (silent || counter == null) {
            heardReading = "$heardName NO PITCH"
            heardCents = ""
            heardLine = "$heardName: VOLUME ONLY, NO PITCH"
            a4Reading = "A-4 NO PITCH"
            a4Cents = ""
            a4Grade = NO_PITCH
            a4Line = "A-4: VOLUME ONLY, NO PITCH"
        } else {
            val hz = PokeyPitch.hz(machine, base15, ins, lane, heard * 64, distortion)
            heardLimit = PokeyPitch.atLimit(ins, lane, n)
            val rate = if (sample) "${hz.roundToInt()}/S" else PokeyPitch.hzText(hz).uppercase()
            heardCents = PokeyPitch.centsText(cents[heard] / 10.0)
            heardReading = "$heardName $rate"
            heardLine = heardName + (if (noise) " NOISE RATE " else " ") + (if (sample) "${hz.roundToInt()} LEVELS/S" else rate) + " $heardCents" +
                if (heardLimit) " · LIMIT" else ""
            val a4 = PokeyPitch.hz(machine, base15, ins, lane, A4 * 64, distortion)
            val a4Rate = if (sample) "${a4.roundToInt()}/S" else PokeyPitch.hzText(a4).uppercase()
            a4Cents = PokeyPitch.centsText(cents[A4] / 10.0)
            a4Grade = grade[A4]
            a4Reading = "A-4 $a4Rate"
            a4Line = "A-4" + (if (noise) " NOISE RATE " else " ") + (if (sample) "${a4.roundToInt()} LEVELS/S" else a4Rate) + " $a4Cents" +
                if (PokeyPitch.atLimit(ins, lane, PokeyPitch.chosen(machine, base15, ins, lane, A4 * 64, distortion))) " · LIMIT" else ""
        }
        val distortions = if (sample) emptyList() else ins.distortion.values
        detuned = !empty && base15 && !fast && !sample && (distortions.any { it == 2 || it == 6 })

        // What leaves the chip.
        traceHue = PokeyCartGtia.GOLD_HUE
        sampleLoop = -1
        sampleFrom = -1
        sampleSize = 0
        if (sample) {
            val stored = sound.samples.getOrNull(ins.sample)
            if (stored == null || stored.levels.isEmpty()) {
                traceKind = T_NONE
                traceLabel = if (sound.samples.isEmpty()) "NO SAMPLES YET" else "NO SAMPLE ${ins.sample + 1}"
            } else {
                traceKind = T_SAMPLE
                traceLabel = stored.name.uppercase().ifEmpty { "(UNNAMED)" }
                columns(stored.levels, sampleLow, sampleHigh)
                sampleSize = stored.levels.size
                sampleRate = PokeyPitch.hz(machine, base15, ins, lane, heard * 64, distortion).let { if (it.isNaN()) 0.0 else it }
                if (ins.loop in stored.levels.indices) { sampleFrom = ins.loop; sampleLoop = ins.loop * TRACE / stored.levels.size }
            }
        } else if (counter == null) {
            traceKind = T_NONE
            traceLabel = ""
        } else if (ins.kind.filtered) {
            traceKind = T_SWEEP
            traceLabel = if (ins.difference) "SAW +$offset" else "HP OFFSET ${PokeyRules.signed(offset)}"
            PokeyCartChip.highPass(distortion, PokeyPitch.period(counter, base15, n), PokeyPitch.period(counter, base15, second), lane, sound.poly9, sweep)
        } else {
            traceKind = T_FIRES
            // A distortion program is pictured by its first step, and says how many follow.
            val steps = ins.distortion.values.size
            traceLabel = if (steps > 1) "${PokeyDistortion.NAMES[distortion.coerceIn(0, 8)]} FIRST OF $steps" else DISTORTION[distortion.coerceIn(0, 8)]
            PokeyCartChip.fires(distortion, PokeyPitch.period(counter, base15, n), lane, sound.poly9, bits)
        }

        // The level of a held note over its first half second, and when it has died away.
        soundEndsMs = Long.MAX_VALUE
        if (sample) {
            levelCount = 0
            val stored = sound.samples.getOrNull(ins.sample)
            val hz = PokeyPitch.hz(machine, base15, ins, lane, heard * 64, distortion)
            if (stored != null && ins.loop < 0 && hz > 0) soundEndsMs = (stored.levels.size * 1000.0 / hz).toLong()
        } else {
            levelCount = (tickHz / 2).roundToInt().coerceIn(1, LEVELS)
            val e = ins.volume
            for (t in 0 until levelCount) levels[t] = heldLevel(e, t)
            val end = if (e.release in 1 until e.values.size) e.release else e.values.size
            if (end > 0 && e.loop !in 0 until end && e.values[end - 1] == 0) soundEndsMs = (end * 1000 / tickHz).toLong()
        }
        return true
    }

    private fun take(channel: Int, what: Int, name: String, clockWord: String, value: Int) {
        state[channel] = what
        role[channel] = name
        clock[channel] = clockWord
        audf[channel] = value
        audfShort[channel] = "$" + hex2(value and 255)
        audfLong[channel] = "AUDF${channel + 1} $" + hex2(value and 255)
    }

    /** The lowest and highest of [levels] in each of the columns of [low] and [high]. */
    private fun columns(levels: List<Int>, low: ByteArray, high: ByteArray) {
        val size = levels.size
        for (k in low.indices) {
            val a = (k.toLong() * size / low.size).toInt().coerceIn(0, size - 1)
            val b = ((k + 1).toLong() * size / low.size).toInt().coerceIn(a + 1, size)
            var lo = 15
            var hi = 0
            for (i in a until b) { val l = levels[i]; if (l < lo) lo = l; if (l > hi) hi = l }
            low[k] = lo.toByte(); high[k] = hi.toByte()
        }
    }

    // ---- drawing ---------------------------------------------------------------------------------------------------

    /**
     * The prompt an Atari starts on, for a slot that holds no sound; its cursor blinks with the app's. With a
     * [message] the screen first says it, as BASIC prints a message and then READY, cut to [w] columns.
     */
    fun ready(p: Px, x: Int, y: Int, message: String = "", w: Int = Int.MAX_VALUE) {
        var at = y
        if (message.isNotEmpty()) { p.text(p.fitted(message, w), x, at + 1, PokeyCartGtia.QUIET); at += LINE }
        p.text("READY", x, at + 1, PokeyCartGtia.TEXT)
        if (p.blink == 0) p.rect(x, at + LINE + 1, 6, 8, PokeyCartGtia.TEXT)
    }

    /**
     * A reading ending at [right]: [words] in [ink] and, in a black cell after it, how far off the note is in the
     * colour of its grade. Returns its left edge; draws nothing and returns [right] when it would start before [least].
     */
    private fun reading(p: Px, right: Int, y: Int, words: String, off: String, grade: Int, ink: Int, least: Int): Int {
        val cell = if (off.isEmpty()) 0 else p.textWidth(off) + 4
        val left = right - cell - (if (cell > 0) 3 else 0) - p.textWidth(words)
        if (left < least) return right
        if (cell > 0) {
            p.rect(right - cell, y - 1, cell, 9, PokeyCartGtia.BLACK)
            p.text(off, right - cell + 2, y, PokeyCartGtia.tuning(grade))
        }
        p.text(words, left, y, ink)
        return left
    }

    /**
     * The top line of the Sound face: the kind in inverse video, where it plays (in the caution colour when Listen
     * had to move to a channel it can use), the control register and A-4's tuning.
     */
    fun status(p: Px, x: Int, y: Int, w: Int) {
        if (empty) { ready(p, x, y); return }
        val kw = p.textWidth(kindWord) + 6
        p.rect(x, y, kw, LINE, PokeyCartGtia.TEXT)
        p.text(kindWord, x + 3, y + 1, PokeyCartGtia.FIELD)
        var left = x + kw + 6
        val right = reading(p, x + w - 1, y + 1, a4Reading, a4Cents, a4Grade, PokeyCartGtia.QUIET, left + 6)
        if (left + p.textWidth(playsOn) + 8 <= right) {
            p.text(playsOn, left, y + 1, if (redirected) PokeyCartGtia.CAUTION else PokeyCartGtia.QUIET)
            left += p.textWidth(playsOn) + 2 * CartFont.ADVANCE
        }
        if (left + p.textWidth(audctlWord) + 8 <= right) p.text(audctlWord, left, y + 1, PokeyCartGtia.DIM)
    }

    /**
     * The four channels as four bands of [bh] rows from [y] down. A band at least [BAND_TEXT] wide says its clock
     * and counter value; a wider one adds, on the sounding channel, what the listening note really plays.
     */
    fun bands(p: Px, x: Int, y: Int, w: Int, bh: Int) {
        val g = PokeyCartGtia
        val wide = w >= 300
        for (ch in 0..3) {
            val by = y + ch * bh
            val s = if (empty) FREE else state[ch]
            val ty = by + (bh - CartFont.HEIGHT) / 2
            if (s == FREE) {
                p.text(DIGIT[ch], x + 15, ty, g.DIM)
                p.text("FREE", x + 27, ty, g.DIM)
                continue
            }
            val voice = s == VOICE
            val hue = if (voice) g.VOICE_HUE else g.PARTNER_HUE
            // A bar of scan lines, darker at its edges: the colour changes from line to line, as the machine does it.
            val edge = if (voice) 6 else 3
            p.rect(x + 12, by, w - 12, bh, g.c(hue, edge))
            p.rect(x + 12, by + 1, w - 12, bh - 2, g.c(hue, edge + 2))
            p.rect(x + 12, by + 2, w - 12, bh - 4, g.c(hue, edge + 4))
            val ink = if (voice) g.c(hue, 0) else g.c(hue, 14)
            p.rect(x + 13, ty - 1, 9, 9, if (voice) g.c(hue, 0) else g.c(hue, 13))
            p.text(DIGIT[ch], x + 15, ty, if (voice) g.c(hue, 14) else g.c(hue, 0))
            p.text(role[ch], x + 27, ty, ink)
            if (w < BAND_TEXT) continue
            p.text(clock[ch], x + 100, ty, ink)
            val at = x + 155
            var right = x + w - 3
            if (wide && voice) right = reading(p, right, ty, heardReading, heardCents, heardGrade, ink, at + 24) - 6
            else if (wide && p.textWidth(partnerWord) + at + 60 <= right) { p.textRight(partnerWord, right, ty, ink); right -= p.textWidth(partnerWord) + 6 }
            if (at + p.textWidth(audfLong[ch]) <= right && wide) p.text(audfLong[ch], at, ty, ink)
            else if (at + p.textWidth(audfShort[ch]) <= right) p.text(audfShort[ch], at, ty, ink)
        }
        if (!empty) links(p, x, y, bh)
    }

    /** The lines that tie taken channels together, in the gutter left of the bands. */
    private fun links(p: Px, x: Int, y: Int, bh: Int) {
        val ink = PokeyCartGtia.TEXT
        val half = bh / 2
        when (kind) {
            PokeyKind.JOINED -> bracket(p, x + 7, y + (lane - 1) * bh + half, y + lane * bh + half, ink)
            PokeyKind.FILTERED -> {
                val top = y + lane * bh + half
                val bottom = y + (lane + 2) * bh + half
                p.rect(x + 2, top, 1, bottom - top + 1, ink)
                p.rect(x + 2, bottom, 10, 1, ink)
                arrow(p, x + 2, top, 10, ink)
            }
            PokeyKind.JOINED_FILTERED -> {
                bracket(p, x + 7, y + half, y + bh + half, ink)
                bracket(p, x + 7, y + 2 * bh + half, y + 3 * bh + half, ink)
                p.rect(x + 2, y + bh, 1, 2 * bh + 1, ink)
                p.rect(x + 2, y + 3 * bh, 5, 1, ink)
                arrow(p, x + 2, y + bh, 5, ink)
            }
            else -> Unit
        }
    }

    private fun bracket(p: Px, x: Int, top: Int, bottom: Int, ink: Int) {
        p.rect(x, top, 1, bottom - top + 1, ink)
        p.rect(x, top, 5, 1, ink)
        p.rect(x, bottom, 5, 1, ink)
    }

    /** A line from [x] running [length] to the right at row [y], ending in an arrowhead. */
    private fun arrow(p: Px, x: Int, y: Int, length: Int, ink: Int) {
        p.rect(x, y, length, 1, ink)
        p.rect(x + length - 3, y - 2, 1, 5, ink)
        p.rect(x + length - 2, y - 1, 1, 3, ink)
    }

    /** The control register as eight bits, the set ones lit, with what machine the song plays on at the right. */
    fun register(p: Px, x: Int, y: Int, w: Int) {
        if (empty) return
        p.text("AUDCTL", x, y + 1, PokeyCartGtia.QUIET)
        var bx = x + 7 * CartFont.ADVANCE + 1
        for (i in 0..7) {
            val on = audctl and AUDCTL_BIT[i] != 0
            if (on) p.rect(bx - 1, y, 7, 9, PokeyCartGtia.TEXT)
            p.text(if (on) "1" else "0", bx, y + 1, if (on) PokeyCartGtia.FIELD else PokeyCartGtia.DIM)
            bx += 7
        }
        var right = x + w
        if (bx + 6 + p.textWidth(machineWord) <= right) {
            p.textRight(machineWord, right - 1, y + 1, PokeyCartGtia.QUIET)
            right -= p.textWidth(machineWord) + 2 * CartFont.ADVANCE
        }
        // With room, the set bits by name.
        if (bx + 4 + p.textWidth(audctlNames) <= right) p.text(audctlNames, bx + 4, y + 1, PokeyCartGtia.QUIET)
    }

    /** Columns the tuning plot is wide for notes of [noteWidth] canvas columns, with its lettered axis. */
    fun plotWidth(noteWidth: Int): Int = AXIS + NOTES * noteWidth

    private val AXIS = 8

    /**
     * The tuning plot in the box at [x], [y] of [h] rows: 108 notes of [noteWidth] columns each, C-0 first, the
     * octaves numbered under it, the listening note and A-4 pointed at.
     */
    fun plot(p: Px, x: Int, y: Int, h: Int, noteWidth: Int) {
        val g = PokeyCartGtia
        val half = ((h - LINE - 2) / 2).coerceIn(3, 100)
        val rows = 2 * half + 1
        val px0 = x + AXIS
        val across = NOTES * noteWidth
        val mid = y + half
        p.rect(px0, y, across, rows, g.WELL)
        if (grade[heard] == NO_PITCH && grade[A4] == NO_PITCH) {
            // Volume only: a level with no pitch has no tuning to plot.
            p.rect(px0, mid, across, 1, g.WELL_RULE)
            val words = "NO PITCH"
            if (p.textWidth(words) + 4 <= across && rows >= 9) p.text(words, px0 + (across - p.textWidth(words)) / 2, mid - 3, g.DIM)
        } else {
            val tuned = IN_TUNE * half / 50
            val near = OFF * half / 50
            p.rect(px0, mid - tuned, across, 2 * tuned + 1, g.IN_TUNE_BAND)
            p.rect(px0, mid - near, across, 1, g.WELL_RULE)
            p.rect(px0, mid + near, across, 1, g.WELL_RULE)
            p.rect(px0, mid, across, 1, g.c(g.GREEN, 5))
            // The listening note's column is lit from top to bottom.
            p.rect(px0 + heard * noteWidth, y, noteWidth, rows, g.c(g.SKY, 5))
            val bar = if (noteWidth >= 3) noteWidth - 1 else noteWidth
            val head = if (half >= 20) 3 else if (half >= 9) 2 else 1
            for (n in 0 until NOTES) {
                val q = grade[n]
                if (q == NO_PITCH) continue
                val c = cents[n]
                val off = ((c * half + (if (c >= 0) 250 else -250)) / 500).coerceIn(-half, half)
                val nx = px0 + n * noteWidth
                val at = mid - off
                if (at != mid) p.rect(nx, minOf(at, mid), bar, abs(at - mid) + 1, g.tuningDim(q))
                val top = (at - head / 2).coerceIn(y, y + rows - head)
                p.rect(nx, top, bar, head, if (n == heard) g.WHITE else g.tuning(q))
            }
        }
        p.text("♯", x, y, g.DIM)
        p.text("♭", x, y + rows - CartFont.HEIGHT, g.DIM)
        // Octaves: a tick at every C, the octave's number under its middle.
        val ly = y + rows + 2
        for (o in 0..9) p.rect(minOf(px0 + o * 12 * noteWidth, px0 + across - 1), y + rows, 1, 2, g.DIM)
        // Notes one column wide leave room for every other octave's number, and always the listening note's.
        for (o in 0..8) if (noteWidth > 1 || o == heard / 12 || (o % 2 == 0 && abs(o - heard / 12) != 1)) {
            p.text(OCTAVE[o], px0 + o * 12 * noteWidth + (12 * noteWidth - 5) / 2 + 1, ly, if (o == heard / 12) g.TEXT else g.DIM)
        }
        marker(p, px0 + A4 * noteWidth + noteWidth / 2, y + rows + 1, g.QUIET, false)
        marker(p, px0 + heard * noteWidth + noteWidth / 2, y + rows + 1, g.WHITE, true)
    }

    /** A pointer under the plot at column [x]; the listening note's is the larger. */
    private fun marker(p: Px, x: Int, y: Int, ink: Int, large: Boolean) {
        p.rect(x, y, 1, 1, ink)
        p.rect(x - 1, y + 1, 3, 1, ink)
        if (large) p.rect(x - 2, y + 2, 5, 1, ink)
    }

    /**
     * What leaves the chip, in the box at [x], [y] of [w] by [h]: its name, the output's trace and, under it, the
     * level of a held note's first half second. [playMs] is how long the sound has been heard (-1: it is not): the
     * trace then runs and the level being played is lit.
     */
    fun output(p: Px, x: Int, y: Int, w: Int, h: Int, playMs: Long) {
        if (empty || w < 24 || h < 16) return
        val g = PokeyCartGtia
        p.text(p.fitted(traceLabel, w), x, y, g.QUIET)
        val top = y + LINE
        val room = h - LINE
        // With rows to spare the level is lettered; with fewer its bars stand right under the trace.
        val lettered = levelCount > 0 && room >= 60
        val gap = if (lettered) LINE + 3 else 2
        val levelRows = if (levelCount > 0 && room >= 22) ((room - gap) * 3 / 5).coerceIn(8, 60) else 0
        // A sample has no level envelope: its stored levels take the rows.
        val traceRows = (room - levelRows - (if (levelRows > 0) gap else 0)).coerceIn(4, if (levelRows > 0) 64 else 128)
        val playing = playMs in 0 until soundEndsMs
        trace(p, x, top, w, traceRows, playMs)
        if (levelRows <= 0) return
        if (lettered) p.text(p.fitted("LEVEL, HALF A SECOND", w), x, top + traceRows + 3, g.QUIET)
        val bottom = top + traceRows + gap + levelRows - 1
        val pitch = (w / levelCount).coerceIn(2, 8)
        val tick = if (playing) (playMs * tickHz / 1000).toInt() else -1
        for (i in 0 until minOf(levelCount, w / pitch)) {
            val v = levels[i]
            val bx = x + i * pitch
            if (v <= 0) { p.rect(bx, bottom, pitch - 1, 1, g.c(g.VOICE_HUE, 4)); continue }
            val bar = (v * levelRows + 7) / 15
            val lit = i == tick
            p.rect(bx, bottom - bar + 1, pitch - 1, bar, if (lit) g.WHITE else g.c(g.VOICE_HUE, 7))
            if (!lit) p.rect(bx, bottom - bar + 1, pitch - 1, 1, g.c(g.VOICE_HUE, 12))
        }
    }

    /**
     * The output's trace alone, [h] rows tall. While the sound is heard ([playMs] 0 and up, until it has died away)
     * the trace runs past, a few columns a tick, and a sample shows the level being played.
     */
    fun trace(p: Px, x: Int, y: Int, w: Int, h: Int, playMs: Long) {
        val g = PokeyCartGtia
        val line = g.c(traceHue, 13)
        val body = g.c(traceHue, 5)
        val playing = playMs in 0 until soundEndsMs
        val shift = if (playing) (playMs * RUN_PER_SECOND / 1000).toInt() else 0
        p.rect(x, y, w, h, g.WELL)
        when (traceKind) {
            T_FIRES -> {
                val step = (w / 28).coerceIn(2, 6)
                val lead = shift / step
                val part = shift % step
                val count = (w + part + step - 1) / step
                var before = -1
                var run = 0
                for (k in 0..count) {
                    val bit = if (k < count) bits[(k + lead).mod(TRACE)].toInt() else -1
                    if (bit == before) continue
                    if (before >= 0) {
                        val x0 = maxOf(x, x + run * step - part)
                        val x1 = minOf(x + w, x + k * step - part)
                        if (x1 > x0) {
                            if (before != 0) { p.rect(x0, y, x1 - x0, 1, line); p.rect(x0, y + 1, x1 - x0, h - 1, body) } else p.rect(x0, y + h - 1, x1 - x0, 1, line)
                        }
                        if (k < count && x1 > x && x1 < x + w) p.rect(x1, y, 1, h, line)
                    }
                    before = bit
                    run = k
                }
            }
            T_SWEEP -> {
                var before = -1
                for (i in 0 until w) {
                    val v = sweep[((i + shift).toLong() * TRACE / w).mod(TRACE)].toInt()
                    val at = y + h - 1 - v * (h - 1) / PokeyCartChip.FULL
                    p.rect(x + i, at, 1, y + h - at, body)
                    if (before >= 0 && before != at) p.rect(x + i, minOf(before, at), 1, abs(before - at) + 1, line) else p.rect(x + i, at, 1, 1, line)
                    before = at
                }
            }
            T_SAMPLE -> {
                for (i in 0 until w) {
                    val k = (i.toLong() * TRACE / w).toInt()
                    val top = y + h - 1 - sampleHigh[k] * (h - 1) / 15
                    val bottom = y + h - 1 - sampleLow[k] * (h - 1) / 15
                    p.rect(x + i, top, 1, bottom - top + 1, line)
                }
                if (sampleLoop >= 0) p.rect(x + sampleLoop * w / TRACE, y, 1, h, g.QUIET)
                if (playing && sampleSize > 0) {
                    // The level being played: through once, then round the loop for as long as the note is held.
                    var at = (playMs * sampleRate / 1000.0).toLong()
                    if (at >= sampleSize && sampleFrom in 0 until sampleSize) at = sampleFrom + (at - sampleSize) % (sampleSize - sampleFrom)
                    if (at < sampleSize) p.rect(x + (at * w / sampleSize).toInt().coerceAtMost(w - 1), y, 1, h, g.WHITE)
                }
            }
            else -> p.rect(x, y + h - 1, w, 1, g.WELL_RULE)
        }
    }

    /** The listening note beside the plot, for a screen too narrow to write it on its band: its name, and how far off, large. */
    fun aside(p: Px, x: Int, y: Int, w: Int, h: Int) {
        if (empty || w < 24) return
        val g = PokeyCartGtia
        p.text(heardNote, x, y, g.TEXT)
        if (heardCents.isEmpty() || h < LINE + 9) return
        val scale = if (p.textWidth(heardCents, 2) <= w && h >= LINE + 16) 2 else 1
        if (p.textWidth(heardCents, scale) > w) return
        val cw = p.textWidth(heardCents, scale) + 4
        p.rect(x, y + LINE, cw, 7 * scale + 2, g.BLACK)
        p.text(heardCents, x + 2, y + LINE + 1, g.tuning(heardGrade), scale)
    }

    /**
     * The lines under the plot of a narrow screen, most telling first where the rows run short: a warning, the
     * listening note, A-4, the clock, where the kind plays. Returns the rows used.
     */
    fun lines(p: Px, x: Int, y: Int, w: Int, h: Int): Int {
        if (empty) return 0
        val g = PokeyCartGtia
        val most = h / LINE
        var want = 3 + (if (detuned) 1 else 0) + (if (heard != A4) 1 else 0)
        // With rows short the plays-on line goes first, then the clock: the bands say both already.
        val plays = want <= most
        if (!plays) want--
        val clocks = want <= most
        var cy = y
        if (plays) { p.text(p.fitted(playsLine, w), x, cy, if (redirected) g.CAUTION else g.QUIET); cy += LINE }
        if (clocks) {
            p.text(clockLine, x, cy, g.QUIET)
            cy += LINE
        }
        if (cy + 7 <= y + h) { p.text(p.fitted(a4Line, w), x, cy, if (heard == A4) g.TEXT else g.QUIET); cy += LINE }
        if (heard != A4 && cy + 7 <= y + h) { p.text(p.fitted(heardLine, w), x, cy, g.TEXT); cy += LINE }
        if (detuned && cy + 7 <= y + h) { p.text(p.fitted(WARNING, w), x, cy, g.CAUTION); cy += LINE }
        return cy - y
    }

    private val WARNING = "15 KHZ BASE: C, 4 OFF PITCH"

    // A few texts are cut to their room; each keeps its last cut so a settled frame makes no string.
    private var cutFrom = arrayOfNulls<String>(8)
    private var cutRoom = IntArray(8) { -1 }
    private var cutShown = Array(8) { "" }
    private var cutNext = 0

    private fun Px.fitted(text: String, room: Int): String {
        if (textWidth(text) <= room) return text
        for (i in cutFrom.indices) if (cutFrom[i] === text && cutRoom[i] == room) return cutShown[i]
        val i = cutNext
        cutNext = (cutNext + 1) % cutFrom.size
        cutFrom[i] = text; cutRoom[i] = room; cutShown[i] = fit(text, room)
        return cutShown[i]
    }
}
