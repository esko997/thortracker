package org.thortracker.system.saa

import org.thortracker.system.nes.CartEnvelopePlot
import org.thortracker.system.nes.NesEnvelope
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.HitMap
import org.thortracker.ui.cart.Px

/**
 * The colours of one of the SAA1099's two home machines, by what they are used for. The display is laid out the
 * same for both; only this changes, so a song for the SAM Coupé is drawn in SAM colours and one for the Creative
 * Music System in the sixteen colours of a PC's EGA card.
 *
 * [band] is the strip across the top of the display ([bandInk] lettering to read on it, [bandQuiet] lettering to
 * pass over), [plate] and [plateInk] the showing page's tab and the machine's name plate on it. [paper] is the
 * ground the windows stand on, with [ink] and [dim] lettering; [border] rows of [band] surround the paper on the
 * other three sides. A window is filled with [window] and, where [frame] is not 0, boxed with a double line in that
 * colour. Inside a window: [text] and [quiet] lettering, [rule] for scales, [mute] for what does not sound; the
 * left output is [left] with its outer edge in [leftCap], the right output [right] and [rightCap]; [tone],
 * [noise] and [level] (top row [levelCap]) are the voice chart's three tracks. [warn] is the caution colour, with
 * [warnInk] lettering on it. [hues] holds a bar colour and a cap colour for each envelope page, [loop], [loopFill]
 * and [release] the marks of a step plot.
 */
internal class SaaCartLook(
    val machine: String, val machineShort: String,
    val band: Int, val bandInk: Int, val bandQuiet: Int, val plate: Int, val plateInk: Int,
    val paper: Int, val ink: Int, val dim: Int, val border: Int,
    val window: Int, val frame: Int,
    val text: Int, val quiet: Int, val rule: Int, val mute: Int,
    val left: Int, val leftCap: Int, val right: Int, val rightCap: Int,
    val tone: Int, val noise: Int, val level: Int, val levelCap: Int,
    val warn: Int, val warnInk: Int,
    val hues: IntArray, val loop: Int, val loopFill: Int, val release: Int,
) {
    /** The step plot of envelope page [kind] in these colours. It allocates: callers make each once. */
    fun plot(kind: Int): CartEnvelopePlot.Colours = CartEnvelopePlot.Colours(
        back = window, rule = rule, zero = quiet, bar = hues[kind * 2], cap = hues[kind * 2 + 1], muted = mute,
        loop = loop, loopFill = loopFill, release = release, text = text, quiet = quiet,
        cursor = Cart.GOLD, held = Cart.WHITE, idle = mute, flash = Cart.WHITE,
    )

    /** Every colour of the look, for the test that each is one its machine can show. */
    fun all(): IntArray = intArrayOf(
        band, bandInk, bandQuiet, plate, plateInk, paper, ink, dim, window, text, quiet, rule, mute, left, leftCap, right, rightCap,
        tone, noise, level, levelCap, warn, warnInk, loop, loopFill, release,
    ) + hues + (if (frame != 0) intArrayOf(frame) else IntArray(0))
}

/**
 * The two machines' palettes and looks.
 *
 * The SAM Coupé shows 128 colours: two bits each of green, red and blue and one half-bright bit they share, so a
 * component has eight strengths and all three move between the even and the odd ones together ([sam], after
 * SimCoupe's table). Its look is the Spectrum's it descends from: a light paper inside a coloured border, with
 * black windows for the pictures, in strengths the Spectrum did not have.
 *
 * The Creative Music System is a card in a late-1980s PC, whose programs ran on an EGA card's sixteen colours
 * ([EGA]): a black text screen, a grey menu bar, windows boxed with double lines.
 */
internal object SaaCartLooks {
    private val SAM_STRENGTH = intArrayOf(0x00, 0x24, 0x49, 0x6D, 0x92, 0xB6, 0xDB, 0xFF)

    /** The colour of the SAM Coupé's palette entry [code] (0..127): bits G1 R1 B1 HALF G0 R0 B0. */
    fun sam(code: Int): Int {
        val half = (code shr 3) and 1
        val r = (code and 0x02) or ((code and 0x20) shr 3) or half
        val g = ((code and 0x04) shr 1) or ((code and 0x40) shr 4) or half
        val b = ((code and 0x01) shl 1) or ((code and 0x10) shr 2) or half
        return (0xFF shl 24) or (SAM_STRENGTH[r] shl 16) or (SAM_STRENGTH[g] shl 8) or SAM_STRENGTH[b]
    }

    /** The SAM colour of red, green and blue strengths 0..7, which must be all even or all odd. */
    private fun s(r: Int, g: Int, b: Int): Int {
        require(r and 1 == g and 1 && g and 1 == b and 1) { "a SAM colour's components share the half-bright bit" }
        return sam(((g and 4) shl 4) or ((r and 4) shl 3) or ((b and 4) shl 2) or ((r and 1) shl 3) or ((g and 2) shl 1) or (r and 2) or ((b and 2) shr 1))
    }

    /** The sixteen colours of an EGA card's default palette. */
    val EGA = IntArray(16) { i ->
        val rgb = intArrayOf(
            0x000000, 0x0000AA, 0x00AA00, 0x00AAAA, 0xAA0000, 0xAA00AA, 0xAA5500, 0xAAAAAA,
            0x555555, 0x5555FF, 0x55FF55, 0x55FFFF, 0xFF5555, 0xFF55FF, 0xFFFF55, 0xFFFFFF,
        )
        rgb[i] or (0xFF shl 24)
    }

    val SAM = SaaCartLook(
        machine = "SAM COUPÉ", machineShort = "SAM COUPÉ",
        band = s(0, 0, 6), bandInk = s(7, 7, 7), bandQuiet = s(3, 5, 7), plate = s(6, 6, 6), plateInk = s(0, 0, 0),
        paper = s(6, 6, 6), ink = s(0, 0, 0), dim = s(3, 3, 3), border = 2,
        window = s(0, 0, 0), frame = 0,
        text = s(7, 7, 7), quiet = s(4, 4, 4), rule = s(2, 2, 2), mute = s(3, 3, 3),
        left = s(0, 4, 6), leftCap = s(1, 7, 7), right = s(6, 0, 0), rightCap = s(7, 3, 3),
        tone = s(1, 7, 1), noise = s(7, 1, 7), level = s(4, 4, 4), levelCap = s(7, 7, 7),
        warn = s(7, 7, 1), warnInk = s(0, 0, 0),
        hues = intArrayOf(s(0, 4, 6), s(1, 7, 7), s(0, 4, 0), s(1, 7, 1), s(4, 0, 6), s(7, 3, 7), s(6, 4, 0), s(7, 7, 1)),
        loop = s(5, 5, 7), loopFill = s(0, 0, 2), release = s(7, 1, 1),
    )

    val CMS = SaaCartLook(
        machine = "CREATIVE MUSIC SYSTEM", machineShort = "CMS",
        band = EGA[7], bandInk = EGA[0], bandQuiet = EGA[8], plate = EGA[0], plateInk = EGA[15],
        paper = EGA[0], ink = EGA[7], dim = EGA[8], border = 0,
        window = EGA[0], frame = EGA[9],
        text = EGA[15], quiet = EGA[7], rule = EGA[8], mute = EGA[8],
        left = EGA[3], leftCap = EGA[11], right = EGA[4], rightCap = EGA[12],
        tone = EGA[10], noise = EGA[13], level = EGA[7], levelCap = EGA[15],
        warn = EGA[14], warnInk = EGA[0],
        hues = intArrayOf(EGA[3], EGA[11], EGA[2], EGA[10], EGA[5], EGA[13], EGA[6], EGA[14]),
        loop = EGA[9], loopFill = EGA[1], release = EGA[12],
    )

    fun of(variant: SaaVariant): SaaCartLook = if (variant == SaaVariant.CMS) CMS else SAM
}

/**
 * The SAA1099's own display in the Cartridge look: a stereo stage. The chip is truly stereo, with a level for the
 * left and one for the right on every channel, and its two envelope generators can run the right side as the
 * inverse of the left. So the centre of the display is a ribbon seen from above the stage: the middle line is the
 * middle of the room, the left output reaches out to the left and the right output to the right, and time runs
 * down. Each side is as wide as the amplitude the chip is given for it: without a hardware envelope, a held note's
 * volume envelope tick by tick times that side's pan level, so a lean to one side and a fade read at once; with one,
 * the envelope's own steps ([SaaHardwareEnvelope.levels], scaled by the pan), and an inverted right side makes it
 * sway from speaker to speaker, which is what it sounds like.
 *
 * Beside it stand the two things a lane shares with others. On the right the rack: the chip's six lanes (twelve on
 * the Creative Music System), bracketed in threes by the noise generator each three share, with the envelope
 * generator of lanes 3 and 6 and the line from lane 2 or 5 whose tone clocks it. The lane Listen plays on is the
 * lit one; touching a lane listens there. What the shown sound claims or cannot have on that lane is drawn in the
 * caution colour and in no other. On the left, where there is room, the voice chart: what the player writes tick
 * by tick while a note is held, the level as bars and the mixer as a tone track and a noise track.
 *
 * [read] takes everything from the sound once, when it changes; [draw] only fills rectangles from what was read.
 */
internal class SaaCartStage {
    companion object {
        /** Rows of the lettering above and below the windows. */
        const val LABEL_ROWS = 9
        const val CAPTION_ROWS = 10

        /** Columns a window keeps clear inside its edge (the double line of a boxed window fits in them). */
        const val INSET = 3

        /** Ticks of a held note the voice chart can show. */
        const val TICKS = 64

        /** Columns of one chip's lanes in the rack: with words beside them, and without. */
        private const val RACK_WIDE = 58
        private const val RACK_COMPACT = 34

        /** The noise generator's 18-bit Galois LFSR (x^18 + x^11 + x^1), as the player's chip core shifts it. */
        private const val LFSR_SEED = 0x3FFFF
        private const val LFSR_TAPS = 0x20400

        /** The first bits the noise generator makes after a reset: the noise pictures are cut from these. */
        val NOISE_BITS = BooleanArray(256).also { bits ->
            var lfsr = LFSR_SEED
            // The generator is let run before the picture starts: straight after a reset its output is all ones.
            repeat(64 + bits.size) { i ->
                lfsr = if (lfsr and 1 != 0) (lfsr shr 1) xor LFSR_TAPS else lfsr shr 1
                if (i >= 64) bits[i - 64] = lfsr and 1 != 0
            }
        }

        /** The eight shapes' left levels over a cycle at 16 levels, for the small pictures of them. */
        private val SHAPE_LEVELS = Array(8) { SaaHardwareEnvelope.levels(it, false) }

        /**
         * A shape as a line [w] columns wide and [h] rows tall: two cycles of a repeating one, a cycle and its
         * silence afterwards of a single one.
         */
        fun shapeArt(p: Px, shape: Int, x: Int, y: Int, w: Int, h: Int, ink: Int) {
            val levels = SHAPE_LEVELS[shape and 7]
            val n = levels.size
            val looping = SaaHardwareEnvelope.looping(shape)
            val total = if (looping) 2 * n else n + n / 2
            var before = -1
            for (c in 0 until w) {
                val k = c * total / w
                val level = if (k < n) levels[k] else if (looping) levels[k % n] else 0
                val yy = y + h - 1 - level * (h - 1) / 15
                p.rect(x + c, yy, 1, 1, ink)
                if (before >= 0 && before != yy) p.rect(x + c, minOf(before, yy), 1, (if (before > yy) before - yy else yy - before) + 1, ink)
                before = yy
            }
        }

        /** The level a held note's envelope [e] plays at tick [t], or [fallback] when it has no steps. */
        fun heldValue(e: NesEnvelope, t: Int, fallback: Int): Int {
            val step = heldStep(e, t)
            return if (step < 0) fallback else e.values[step]
        }

        /** The step a held note's envelope [e] plays at tick [t]: looping before its release point, else holding. */
        fun heldStep(e: NesEnvelope, t: Int): Int {
            val n = e.values.size
            if (n == 0) return -1
            val end = if (e.release in 1 until n) e.release else n
            if (t < end) return t
            return if (e.loop in 0 until end) e.loop + (t - end) % (end - e.loop) else end - 1
        }

        /** Ticks of [e] before a held note only repeats or holds. */
        fun heldLength(e: NesEnvelope): Int = if (e.release in 1 until e.values.size) e.release else e.values.size
    }

    // ---- what was read ------------------------------------------------------------------------------------------

    var look = SaaCartLooks.SAM
        private set
    private var lanes = 6
    private var chips = 1
    private var lane = 0
    private var laneShort = arrayOf("")
    private var empty = false

    var panLeft = 15
        private set
    var panRight = 15
        private set

    /** The sound's hardware envelope: whether it has one, and whether the listening lane plays it. */
    var hasEnvelope = false
        private set
    var plays = false
        private set
    private var internal = false
    private var looping = false
    var cycle = 16
        private set
    private val envLeft = IntArray(32)
    private val envRight = IntArray(32)
    private var holdLeft = 0
    private var holdRight = 0

    /** Milliseconds one envelope step lasts while the sound is heard alone. */
    var stepMs = 20.0
        private set

    private var usesNoise = false
    private var follows = false
    private var followsOther = false
    private var mixerOff = false

    private val levels = IntArray(TICKS)
    private val mixes = IntArray(TICKS)
    var ticks = 16
        private set

    /** Milliseconds a held note lasts before it has faded to silence for good; [Long.MAX_VALUE] when it holds. */
    var endsMs = Long.MAX_VALUE
        private set
    var tickHz = 50.0
        private set

    private var leftLabel = ""
    private var rightLabel = ""
    private val voiceCaption = Array(3) { "" }
    private val stageCaption = Array(5) { "" }
    private val rackCaption = Array(3) { "" }
    private var stageWarns = false
    private var rackWarns = false
    private var listenWord = ""

    /** The left level of envelope step [k] of the cycle, for tests. */
    fun leftAt(k: Int): Int = envLeft[k]
    fun rightAt(k: Int): Int = envRight[k]
    fun levelAt(tick: Int): Int = levels[tick]
    fun mixAt(tick: Int): Int = mixes[tick]

    /** Reads [ins] as the sound of slot shown on [channel] of [sound]'s machine; [isEmpty] when the slot holds none. */
    fun read(sound: SaaSound, ins: SaaInstrument, channel: Int, isEmpty: Boolean, laneWords: Array<String>, laneShortWords: Array<String>) {
        val variant = sound.variant
        look = SaaCartLooks.of(variant)
        lanes = variant.channels
        chips = variant.chips
        lane = channel.coerceIn(0, lanes - 1)
        laneShort = laneShortWords
        empty = isEmpty
        panLeft = ins.panLeft
        panRight = ins.panRight
        val here = laneWords[lane]
        listenWord = here
        leftLabel = if (panLeft == 0) "L SILENT" else "L ${ins.panLeft}"
        rightLabel = if (panRight == 0) "SILENT R" else "${ins.panRight} R"
        tickHz = variant.rate.toDouble() * sound.multispeed

        val e = ins.envelope
        hasEnvelope = e != null
        plays = e != null && SaaSound.hasEnvelope(lane)
        internal = e != null && !e.external
        if (e != null) {
            val steps = SaaHardwareEnvelope.levels(e.shape, e.threeBit)
            cycle = steps.size
            looping = SaaHardwareEnvelope.looping(e.shape)
            for (k in 0 until cycle) {
                envLeft[k] = steps[k]
                envRight[k] = SaaHardwareEnvelope.right(steps[k], e.threeBit, e.invertRight)
            }
            // After a single shape's cycle the level is 0 on the internal clock; the external clock holds the last step.
            holdLeft = if (e.external) steps[cycle - 1] else 0
            holdRight = SaaHardwareEnvelope.right(holdLeft, e.threeBit, e.invertRight)
            // Heard alone, an internal clock steps with the chip's lowest tone: twice per period.
            stepMs = if (e.external) e.rate * 1000.0 / tickHz else 1000.0 / (2.0 * variant.clock / (512.0 * 511.0))
        } else {
            cycle = 16
            looping = true
        }

        usesNoise = ins.usesNoise
        follows = usesNoise && ins.noise == 3
        followsOther = follows && SaaSound.noiseClockLane(lane) != lane
        val mixer = ins.mixer.values
        val constant = mixer.isEmpty() || mixer.all { it == mixer[0] }
        val mix = if (mixer.isEmpty()) SaaInstrument.MIXER_TONE else mixer[0]
        mixerOff = constant && mix == SaaInstrument.MIXER_OFF

        ticks = maxOf(heldLength(ins.volume), heldLength(ins.mixer), 12).coerceAtMost(TICKS)
        for (t in 0 until TICKS) {
            levels[t] = heldValue(ins.volume, t, SaaEnvelopeKind.VOLUME.fallback)
            mixes[t] = heldValue(ins.mixer, t, SaaEnvelopeKind.MIXER.fallback)
        }
        val v = ins.volume
        val end = heldLength(v)
        endsMs = if (end > 0 && v.loop !in 0 until end && v.values[end - 1] == 0) (end * 1000 / tickHz).toLong() else Long.MAX_VALUE

        val clock = SaaCartWords.noiseShort(ins.noise, variant, lane, laneWords)
        when {
            !constant -> {
                voiceCaption[0] = if (usesNoise) "MIXER STEPS · NOISE $clock" else "MIXER STEPS: TONE ONLY"
                voiceCaption[1] = if (usesNoise) "MIX STEPS · $clock" else "MIXER STEPS"
                voiceCaption[2] = "MIXER STEPS"
            }
            mix == SaaInstrument.MIXER_OFF -> {
                voiceCaption[0] = if (plays) "THE ENVELOPE IS THE WAVE" else "MIXER OFF: SILENT"
                voiceCaption[1] = if (plays) "ENV IS THE WAVE" else "MIXER OFF"
                voiceCaption[2] = if (plays) "ENV = WAVE" else "MIXER OFF"
            }
            mix == SaaInstrument.MIXER_TONE -> { voiceCaption[0] = "TONE: A SQUARE WAVE"; voiceCaption[1] = "SQUARE TONE"; voiceCaption[2] = "TONE" }
            mix == SaaInstrument.MIXER_NOISE -> { voiceCaption[0] = "NOISE AT $clock"; voiceCaption[1] = "NOISE $clock"; voiceCaption[2] = "NOISE" }
            else -> { voiceCaption[0] = "TONE + NOISE AT $clock"; voiceCaption[1] = "T+N $clock"; voiceCaption[2] = "T+N" }
        }

        stageWarns = e != null && !plays
        when {
            e == null -> {
                stageCaption[0] = "LEVEL A TICK · NO HARDWARE ENVELOPE"; stageCaption[1] = "NO HARDWARE ENVELOPE"; stageCaption[2] = "NO ENVELOPE"
                stageCaption[3] = "NO ENV"; stageCaption[4] = ""
            }
            !plays -> {
                stageCaption[0] = "$here HAS NO ENVELOPE: LANES 3 AND 6 DO"; stageCaption[1] = "$here HAS NO ENVELOPE"
                stageCaption[2] = "NOT ON $here"; stageCaption[3] = "NOT HERE"; stageCaption[4] = ""
            }
            else -> {
                val name = SaaHardwareEnvelope.SHAPE_NAMES[e.shape].uppercase()
                val short = SaaCartWords.SHAPE[e.shape]
                val bits = if (e.threeBit) "3-BIT" else "4-BIT"
                stageCaption[0] = if (e.invertRight) "$name · $bits · RIGHT INVERTED" else "$name · $bits"
                stageCaption[1] = if (e.invertRight) "$name · $bits · INV" else name
                stageCaption[2] = if (e.invertRight) "$short · $bits · INV" else name
                stageCaption[3] = if (e.invertRight) "$short · INV" else short
                stageCaption[4] = short
            }
        }

        val triple = SaaSound.generatorLanes(SaaSound.chipOf(lane), SaaSound.generatorOf(lane))
        val group = "${laneShortWords[triple.first]}-${laneShortWords[triple.last]}"
        rackWarns = (plays && internal) || followsOther
        when {
            plays && internal -> {
                val from = laneWords[SaaSound.envelopeClockLane(lane)]
                rackCaption[0] = "CLOCK: $from'S TONE"; rackCaption[1] = "CLOCK $from"; rackCaption[2] = "CLK $from"
            }
            followsOther -> {
                val from = laneWords[SaaSound.noiseClockLane(lane)]
                rackCaption[0] = "NOISE: $from'S TONE"; rackCaption[1] = "NOISE ×2 $from"; rackCaption[2] = "×2 $from"
            }
            plays -> {
                val rate = e?.rate ?: 1
                val ticks = if (rate == 1) "TICK" else "TICKS"
                rackCaption[0] = "CLOCK: $rate $ticks A STEP"; rackCaption[1] = "$rate $ticks/STEP"; rackCaption[2] = "EXT $rate"
            }
            usesNoise -> { rackCaption[0] = "$group SHARE THE NOISE"; rackCaption[1] = "NOISE $group"; rackCaption[2] = group }
            SaaSound.hasEnvelope(lane) -> { rackCaption[0] = "AN ENVELOPE LANE"; rackCaption[1] = "ENVELOPE LANE"; rackCaption[2] = "ENV" }
            else -> { rackCaption[0] = "NO ENVELOPE HERE"; rackCaption[1] = "NO ENVELOPE"; rackCaption[2] = "" }
        }
    }

    // ---- geometry of the last frame ----------------------------------------------------------------------------

    /** The ribbon's window, and how the ribbon was drawn in it: a level's columns and a step's rows. */
    var ribbonX = 0
        private set
    var ribbonY = 0
        private set
    var ribbonWidth = 0
        private set
    var ribbonHeight = 0
        private set
    var unit = 0
        private set
    var stepRows = 0
        private set

    /** Whether the voice chart had room, and whether the rack showed its words. */
    var voiceShown = false
        private set
    var rackWide = false
        private set

    // ---- drawing ------------------------------------------------------------------------------------------------

    /** The display's frame, its band and its border; returns the first row under the band. */
    fun screen(p: Px, x: Int, y: Int, w: Int, h: Int): Int {
        p.frame(x, y, w, h, look.paper, Cart.FOG)
        p.rect(x + 2, y + 2, w - 4, SaaCartSoundPainter.BAND, look.band)
        if (look.border > 0) {
            p.rect(x + 2, y + 2, look.border, h - 4, look.band)
            p.rect(x + w - 2 - look.border, y + 2, look.border, h - 4, look.band)
            p.rect(x + 2, y + h - 2 - look.border, w - 4, look.border, look.band)
        }
        return y + 2 + SaaCartSoundPainter.BAND
    }

    /** A window on the paper: filled, and boxed with a double line on the machine that draws its windows so. */
    fun window(p: Px, x: Int, y: Int, w: Int, h: Int) {
        p.rect(x, y, w, h, look.window)
        if (look.frame == 0) return
        line(p, x, y, w, h, look.frame)
        line(p, x + 2, y + 2, w - 4, h - 4, look.frame)
    }

    private fun line(p: Px, x: Int, y: Int, w: Int, h: Int, colour: Int) {
        p.rect(x, y, w, 1, colour); p.rect(x, y + h - 1, w, 1, colour)
        p.rect(x, y, 1, h, colour); p.rect(x + w - 1, y, 1, h, colour)
    }

    /** The first of [tiers] that fits [room] columns, or nothing. */
    private fun fitting(p: Px, tiers: Array<String>, room: Int): String {
        for (i in tiers.indices) if (p.textWidth(tiers[i]) <= room) return tiers[i]
        return ""
    }

    /** A caption under a window: plain lettering, or a caution on a plate of the caution colour. */
    private fun caption(p: Px, tiers: Array<String>, x: Int, y: Int, w: Int, warns: Boolean) {
        val words = fitting(p, tiers, if (warns) w - 4 else w)
        if (words.isEmpty()) return
        if (warns) {
            p.rect(x, y, p.textWidth(words) + 4, 9, look.warn)
            p.text(words, x + 2, y + 1, look.warnInk)
        } else p.text(words, x, y + 1, look.ink)
    }

    /**
     * The whole stage in the box at [x], [y] of [w] by [h] canvas pixels of paper: the voice chart where there is
     * room, the ribbon, and the rack, each a window with a line of lettering above and a caption below. Each lane
     * of the rack is recorded in [hits] as [laneId] plus its channel. [focused] puts the cursor on the listening
     * lane, [held] turns it white. [step] is the envelope step and [tick] the player tick being heard (-1: none).
     */
    fun draw(p: Px, hits: HitMap, laneId: Int, x: Int, y: Int, w: Int, h: Int, focused: Boolean, held: Boolean, step: Int, tick: Int) {
        val winY = y + LABEL_ROWS
        val winH = h - LABEL_ROWS - CAPTION_ROWS
        val capY = y + h - CAPTION_ROWS + 1
        rackWide = w >= (if (chips == 1) 290 else 420)
        val per = if (rackWide) RACK_WIDE else RACK_COMPACT
        val rackW = chips * per + (chips - 1) * 4 + 2 * INSET + 2
        val rest = w - rackW - 4
        voiceShown = rest >= 190
        val voiceW = if (voiceShown) (rest * 36 / 100).coerceIn(76, 190) else 0
        val ribbonW = rest - (if (voiceShown) voiceW + 4 else 0)
        val rx = x + (if (voiceShown) voiceW + 4 else 0)
        val kx = x + w - rackW

        if (voiceShown) {
            p.text(fitting(p, SaaCartWords.VOICE_LABEL, voiceW - 6), x, y, look.ink)
            window(p, x, winY, voiceW, winH)
            voice(p, x + INSET, winY + INSET, voiceW - 2 * INSET, winH - 2 * INSET, tick)
            caption(p, voiceCaption, x, capY, voiceW - 6, false)
        }

        // Each side's level stands over its own half of the ribbon.
        p.text(leftLabel, rx + ribbonW / 4 - p.textWidth(leftLabel) / 2, y, look.ink)
        p.text(rightLabel, rx + ribbonW - ribbonW / 4 - p.textWidth(rightLabel) / 2, y, look.ink)
        window(p, rx, winY, ribbonW, winH)
        ribbon(p, rx + INSET, winY + INSET, ribbonW - 2 * INSET, winH - 2 * INSET, step, tick)
        // A clear gap before the rack's caption, which starts just past the ribbon's window.
        caption(p, stageCaption, rx, capY, ribbonW - 8, stageWarns)

        // The rack's heading is the Listen control's: it wears the pointer while the cursor is on it.
        val heading = SaaCartWords.LISTEN_LABEL
        if (focused) {
            // A rack too narrow for the pointer beside the word shows the word alone, on the same plate.
            val pointer = if (p.textWidth(heading) + 9 <= rackW) 8 else 0
            p.rect(kx - 1, y - 1, rackW + 1, LABEL_ROWS, Cart.INK)
            if (pointer > 0) p.text("►", kx + p.blink, y, if (held) Cart.WHITE else Cart.GOLD)
            p.text(heading, kx + pointer, y, if (held) Cart.WHITE else Cart.GOLD)
            if (p.textWidth(heading) + pointer + 6 + p.textWidth(listenWord) <= rackW) p.textRight(listenWord, kx + rackW - 1, y, Cart.BONE)
        } else {
            p.text(heading, kx, y, look.ink)
            if (p.textWidth(heading) + 6 + p.textWidth(listenWord) <= rackW) p.textRight(listenWord, kx + rackW, y, look.ink)
        }
        window(p, kx, winY, rackW, winH)
        rack(p, hits, laneId, kx + INSET + 1, winY + INSET, per, winH - 2 * INSET, focused, held)
        caption(p, rackCaption, kx, capY, rackW, rackWarns)
    }

    /**
     * The ribbon in a box of [w] by [h]: from the middle line the left output to the left and the right output to
     * the right, a row or more for every hardware envelope step (or, without one, for every tick of a held note),
     * the first at the top. [step] is the envelope step and [tick] the player tick being heard (-1: none).
     */
    private fun ribbon(p: Px, x: Int, y: Int, w: Int, h: Int, step: Int, tick: Int) {
        ribbonX = x; ribbonY = y; ribbonWidth = w; ribbonHeight = h
        val u = ((w - 3) / 30).coerceIn(1, 12)
        unit = u
        val half = 15 * u
        val cx = x + w / 2
        // The scale: a rule every five levels out to full, on both sides.
        for (m in 1..3) {
            p.rect(cx - m * 5 * u, y, 1, h, look.rule)
            p.rect(cx + m * 5 * u, y, 1, h, look.rule)
        }
        val quiet = empty || (hasEnvelope && !plays)
        val leftBody = if (quiet) look.mute else look.left
        val leftEdge = if (quiet) look.quiet else look.leftCap
        val rightBody = if (quiet) look.mute else look.right
        val rightEdge = if (quiet) look.quiet else look.rightCap
        if (!hasEnvelope) {
            // The held note tick by tick: the volume envelope's level times each side's pan.
            val r = (h / ticks).coerceAtLeast(1)
            stepRows = r
            val count = minOf(h / r, TICKS)
            val heard = if (tick in 0 until count) tick else -1
            var k = 0
            while (k < count) {
                val yy = y + k * r
                val rows = if (k == count - 1) y + h - yy else r
                val lit = k == heard
                val level = levels[k]
                side(p, cx, yy, rows, -1, (level * panLeft * u + 7) / 15, if (lit) Cart.WHITE else leftBody, if (lit) Cart.WHITE else leftEdge)
                side(p, cx, yy, rows, 1, (level * panRight * u + 7) / 15, if (lit) Cart.WHITE else rightBody, if (lit) Cart.WHITE else rightEdge)
                k++
            }
        } else {
            val n = cycle
            val shown = if (looping) 2 * n else n + n / 2
            val r = (h / shown).coerceAtLeast(1)
            stepRows = r
            val count = h / r
            // The step being heard: a repeating shape comes round again, a single one rests after its cycle.
            val heard = if (step < 0) -1 else if (looping) step % count else minOf(step, n, count - 1)
            var k = 0
            while (k < count) {
                val l = if (k < n) envLeft[k] else if (looping) envLeft[k % n] else holdLeft
                val rr = if (k < n) envRight[k] else if (looping) envRight[k % n] else holdRight
                val yy = y + k * r
                val rows = if (k == count - 1) y + h - yy else r
                val lit = k == heard
                side(p, cx, yy, rows, -1, (l * panLeft * u + 7) / 15, if (lit) Cart.WHITE else leftBody, if (lit) Cart.WHITE else leftEdge)
                side(p, cx, yy, rows, 1, (rr * panRight * u + 7) / 15, if (lit) Cart.WHITE else rightBody, if (lit) Cart.WHITE else rightEdge)
                k++
            }
            // Where a cycle ends: a notch at both edges for a repeating shape, a rule across for a single one.
            if (looping) {
                var c = n
                while (c * r < h) {
                    p.rect(cx - half - 1, y + c * r, 3, 1, look.quiet)
                    p.rect(cx + half - 1, y + c * r, 3, 1, look.quiet)
                    c += n
                }
            } else if (n * r < h) p.rect(cx - half, y + n * r, 2 * half + 1, 1, look.quiet)
        }
        p.rect(cx, y, 1, h, look.text)
    }

    /** One side of the ribbon: [width] columns out from the middle towards [direction], the outermost in [edge]. */
    private fun side(p: Px, cx: Int, y: Int, rows: Int, direction: Int, width: Int, body: Int, edge: Int) {
        if (width <= 0) return
        if (direction < 0) {
            p.rect(cx - width, y, width, rows, body)
            p.rect(cx - width, y, 1, rows, edge)
        } else {
            p.rect(cx + 1, y, width, rows, body)
            p.rect(cx + width, y, 1, rows, edge)
        }
    }

    /** Whether envelope step [k] is one the ribbon of the last frame drew, and the row it starts on. */
    fun stepRow(k: Int): Int = ribbonY + k * stepRows

    /**
     * The voice chart in a box of [w] by [h]: a column a tick, the level as a bar on top, and under it the mixer's
     * two tracks, tone above noise, lit on the ticks that play them.
     */
    private fun voice(p: Px, x: Int, y: Int, w: Int, h: Int, tick: Int) {
        val letters = w >= 60
        val gx = if (letters) x + 8 else x
        val gw = x + w - gx
        val pitch = (gw / ticks).coerceIn(2, 7)
        val shown = minOf(TICKS, gw / pitch)
        // Tracks tall enough to letter where there is room; thin ones without letters where there is not.
        val track = if (h >= 58) 7 else 3
        val noiseY = y + h - track
        val toneY = noiseY - track - 1
        val floor = toneY - 3
        val unitRows = ((floor - y - 2) / 15).coerceIn(1, 16)
        if (letters && track == 7) {
            p.text("T", x, toneY, look.tone)
            p.text("N", x, noiseY, look.noise)
        }
        p.rect(gx, floor, shown * pitch - 1, 1, look.rule)
        p.rect(gx, floor - 15 * unitRows, shown * pitch - 1, 1, look.rule)
        val bar = if (empty) look.mute else look.level
        val cap = if (empty) look.quiet else look.levelCap
        for (t in 0 until shown) {
            val bx = gx + t * pitch
            val lit = t == tick
            val level = levels[t]
            if (level > 0) {
                p.rect(bx, floor - level * unitRows, pitch - 1, level * unitRows, if (lit) Cart.WHITE else bar)
                p.rect(bx, floor - level * unitRows, pitch - 1, 1, if (lit) Cart.WHITE else cap)
            }
            val mix = mixes[t]
            p.rect(bx, toneY, pitch - 1, track, if (mix and SaaInstrument.MIXER_TONE == 0) look.rule else if (empty) look.mute else look.tone)
            if (mix and SaaInstrument.MIXER_NOISE == 0) p.rect(bx, noiseY, pitch - 1, track, look.rule)
            else {
                // The noise track is cut from the generator's own bit stream, so it looks like what it is.
                val ink = if (empty) look.mute else look.noise
                for (r in 0 until track) if (track == 3 || NOISE_BITS[(t * 11 + r) and 255]) p.rect(bx, noiseY + r, pitch - 1, 1, ink)
            }
        }
    }

    /**
     * The rack from ([x], [y]), [per] columns a chip and [h] rows: each chip's six lanes top to bottom, the noise
     * generator of each three as a bracket at their left, the envelope generator beside lanes 3 and 6 with the line
     * that brings lane 2's or 5's tone to it.
     */
    private fun rack(p: Px, hits: HitMap, laneId: Int, x: Int, y: Int, per: Int, h: Int, focused: Boolean, held: Boolean) {
        val wide = per == RACK_WIDE
        val rowH = (h / SaaSound.CHIP_CHANNELS).coerceIn(8, 24)
        val boxH = minOf(rowH - 1, 11)
        val top = y + (h - rowH * SaaSound.CHIP_CHANNELS) / 2
        val listenChip = SaaSound.chipOf(lane)
        val listenGenerator = SaaSound.generatorOf(lane)
        val twoLetters = chips > 1
        val boxW = if (twoLetters) 15 else 13
        for (chip in 0 until chips) {
            val x0 = x + chip * (per + 4)
            val noiseX = if (wide) x0 + 12 else x0
            val boxX = noiseX + 5
            val envX = boxX + boxW + 4
            for (g in 0..1) {
                val first = chip * SaaSound.CHIP_CHANNELS + 3 * g
                val gy = top + 3 * g * rowH
                val mine = chip == listenChip && g == listenGenerator
                // The noise generator: one for the three lanes it brackets.
                val noiseInk = if (mine && usesNoise && !empty) look.noise else look.rule
                p.rect(noiseX, gy + boxH / 2, 1, 2 * rowH + 1, noiseInk)
                for (i in 0..2) p.rect(noiseX, gy + i * rowH + boxH / 2, 3, 1, noiseInk)
                if (wide) p.text("N", x0 + 2, gy + rowH + (boxH - 7) / 2, noiseInk)
                // Clock 3 runs the generator from the first lane's tone: a block on that lane's tick says so.
                if (mine && follows && !empty) p.rect(noiseX - 1, gy + boxH / 2 - 1, 4, 3, if (followsOther) look.warn else look.noise)

                // The envelope generator: on the third lane, clocked by the second lane's tone.
                val envLane = first + 2
                val envOn = plays && lane == envLane && !empty
                val ey = gy + 2 * rowH
                val tagW = if (wide) 21 else 9
                val linkInk = if (envOn && internal) look.warn else look.rule
                val my = gy + rowH + boxH / 2
                p.rect(boxX + boxW, my, envX + tagW / 2 - boxX - boxW + 1, 1, linkInk)
                p.rect(envX + tagW / 2, my, 1, ey - my, linkInk)
                p.rect(boxX + boxW, ey + boxH / 2, 4, 1, if (envOn) look.text else look.rule)
                if (envOn) {
                    p.rect(envX, ey, tagW, boxH, look.text)
                    p.text(if (wide) "ENV" else "E", envX + 2, ey + (boxH - 7) / 2, look.window)
                } else {
                    line(p, envX, ey, tagW, boxH, look.rule)
                    p.text(if (wide) "ENV" else "E", envX + 2, ey + (boxH - 7) / 2, look.rule)
                }

                for (i in 0..2) {
                    val ch = first + i
                    val by = gy + i * rowH
                    val on = ch == lane
                    // A sound whose envelope this lane cannot play lights the lane in the caution colour.
                    val fill = if (!on) look.rule else if (hasEnvelope && !plays && !empty) look.warn else look.text
                    p.rect(boxX, by, boxW, boxH, fill)
                    p.text(laneShort[ch], boxX + 2, by + (boxH - 7) / 2, if (on) look.window else look.quiet)
                    hits.add(laneId + ch, x0 - (if (chip == 0) 0 else 2), by, per + (if (chip == 0) 2 else 4), rowH)
                }
            }
        }
        if (focused) {
            val chip = listenChip
            val x0 = x + chip * (per + 4)
            val boxX = (if (wide) x0 + 12 else x0) + 5
            val by = top + SaaSound.laneOf(lane) * rowH
            p.cursor(boxX - 2, by - 2, boxW + 4, boxH + 4, held)
        }
    }
}
