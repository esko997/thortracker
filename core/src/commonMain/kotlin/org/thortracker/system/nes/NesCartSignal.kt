package org.thortracker.system.nes

import org.thortracker.editor.ViewState
import org.thortracker.model.NumberText
import org.thortracker.model.Song
import org.thortracker.system.fm.FmCart
import org.thortracker.system.fm.FmCartEnvelope
import org.thortracker.system.fm.FmCartPalette
import org.thortracker.system.fm.FmCartVoice
import org.thortracker.system.fm.FmRouting
import org.thortracker.system.fm.Ym2608RhythmRom
import org.thortracker.system.ym2612.YmCurated
import org.thortracker.ui.cart.CartFont
import org.thortracker.ui.cart.Px

/**
 * The Sound face's display: the signal memory of whichever voice the sound is heard on, drawn from what the chip
 * really holds or puts out. It is the picture [NesSoundPainter] calls "native signal memory", one for each
 * [NesVoice]:
 *
 * - a 2A03 pulse: the duty sequencer's eight steps, as the chip reads them, repeated across the screen;
 * - the triangle: its 32-step staircase, 15 down to 0 and back;
 * - the noise: the 15-bit shift register with the two bits it feeds back, and the stream of bits that leaves it;
 * - DPCM: the level the one-bit delta decoder wanders through for the shown key's sample, over the bits themselves;
 * - a VRC6 pulse: its sixteen-step duty; the VRC6 saw: its accumulator climbing seven times and resetting,
 *   wrapping where the rate overflows it;
 * - N163 and FDS: the first stored wave, and beside an FDS wave the modulation counter its table reaches;
 * - a 5B or EPSM square: the hardware envelope over five ramps, the mixer's two switches and the noise clock;
 * - MMC5 PCM: the stored sample; VRC7 and EPSM FM: the operators' routing; EPSM rhythm: the six ROM drums.
 *
 * Under a picture stand the sound's stored volume steps, where the voice has a volume. Everything is read from the
 * sound once, when it changes ([read]), and laid out on the display's 8-pixel tile grid: each band of the picture
 * uses the background and one hue's three shades, as a Famicom tile would. A frame that changes nothing allocates
 * nothing.
 */
internal class NesCartSignal {
    companion object {
        /** The 2A03 pulse sequencer's output for each duty, step by step as the chip reads it. */
        val PULSE = arrayOf("01000000", "01100000", "01111000", "10011111")

        private const val MAX_COLUMNS = 720
        private const val MAX_STEPS = 256
        private const val STREAM = 400

        private val BIT = Array(15) { it.toString() }
        private val DRUMS = arrayOf("BD", "SD", "TOP", "HH", "TOM", "RIM")
        private val TWO_OPERATORS = FmRouting.chains(listOf(listOf(0, 1)))

        /** The levels (0..31) a 5B envelope of [shape] passes through over five ramps from a restart; off: full level. */
        fun shapeLevels(shape: S5bShape, out: IntArray) {
            if (shape == S5bShape.OFF) { out.fill(31); return }
            val r = shape.register
            val cont = r and 8 != 0
            val attack = r and 4 != 0
            val alternate = r and 2 != 0
            val hold = r and 1 != 0
            var up = attack
            var level = if (attack) 0 else 31
            var held = false
            for (i in out.indices) {
                if (i > 0 && !held) {
                    val next = level + if (up) 1 else -1
                    if (next in 0..31) level = next
                    else when {
                        !cont -> { level = 0; held = true }
                        hold -> { level = if (attack != alternate) 31 else 0; held = true }
                        alternate -> up = !up
                        else -> level = if (up) 0 else 31
                    }
                }
                out[i] = level
            }
        }
    }

    var voice = NesVoice.PULSE
        private set

    /** What the picture is, for the band, and what to know about the voice (the classic face's status line). */
    var caption = ""
        private set
    var status = ""
        private set
    var title = ""
        private set

    /** Whether the voice shows its volume steps under the picture. */
    var hasLevels = true
        private set

    private var cart = NesCartPpu.cartridge(NesChip.APU)

    /** The tile grid the last picture was laid out on: its first pixel and how many 8-pixel tiles it has each way. */
    var tileX = 0
        private set
    var tileY = 0
        private set
    var tileColumns = 0
        private set
    var tileRows = 0
        private set

    // stored volume steps
    private val volume = IntArray(MAX_STEPS)
    private var volumeCount = 0
    private var volumeLoop = -1

    // pulse, VRC6 pulse, saw, noise
    private val sequence = BooleanArray(16)
    private var sequenceSteps = 8
    private var bits = ""
    private val saw = IntArray(7)
    private var noiseShort = false
    private val stream = BooleanArray(STREAM)

    // waves
    private val wave = IntArray(240)
    private var waveSize = 0
    private var waveTop = 15
    private val modTarget = IntArray(FdsSound.MOD_SIZE)
    private val modCurve = IntArray(FdsSound.MOD_SIZE)
    private var modOn = false

    // SSG
    private val shape = IntArray(160)
    private var shapeOn = false
    private var mixTone = true
    private var mixNoise = false
    private val noiseClock = IntArray(MAX_STEPS)
    private var noiseCount = 0

    // samples: the range each screen column covers, rebuilt for a sample and a width
    private val low = IntArray(MAX_COLUMNS)
    private val high = IntArray(MAX_COLUMNS)
    private var columns = 0
    private var columnsFor: Any? = null
    private var dpcmLevels: IntArray? = null
    private var dpcmFrom: DpcmSample? = null
    private var dpcmInitial = -1
    private var dpcmData: List<Int>? = null
    private var pcmData: PcmData? = null
    private var pcmLoop = 0
    private var sampleNote = ""

    // FM and rhythm
    val fmVoice = FmCartVoice(4)
    private var routing = TWO_OPERATORS
    private var fmPalette: FmCartPalette? = null
    private var fmCart: NesCartPpu.Cartridge? = null
    private val envelope = FmCartEnvelope()
    private var hasEnvelope = false
    private var drum = 0
    private var drumLevel = 15
    private var drumLeft = true
    private var drumRight = true
    private var romInstalled = false

    /** Reads the picture of [ins] as [voice] plays it on the shown channel and key of [st]. */
    fun read(song: Song, st: ViewState, ins: NesInstrument, voice: NesVoice) {
        this.voice = voice
        val expansion = song.nes.expansion
        cart = NesCartPpu.cartridge(expansion, st.listenChannel)
        title = voice.title.uppercase()
        hasLevels = voice != NesVoice.DPCM && voice != NesVoice.PCM && voice != NesVoice.RHYTHM
        val e = ins.volume
        volumeCount = minOf(e.values.size, MAX_STEPS)
        for (i in 0 until volumeCount) volume[i] = e.values[i].coerceIn(0, 15)
        volumeLoop = e.loop
        columnsFor = null
        dpcmData = null
        pcmData = null
        sampleNote = ""
        status = when (voice) {
            NesVoice.SSG -> "Noise and envelope are shared by all three squares."
            NesVoice.VRC7 -> "One custom FM patch is shared by all six voices."
            NesVoice.N163 -> "${expansion.n163Channels} voices share the wave RAM; this wave has ${ins.wave.size} samples."
            NesVoice.FDS -> if (ins.fds.autoMod) "Auto modulation: its speed follows the note. Set it in Advanced." else "Wave memory and the modulation counter."
            NesVoice.RHYTHM -> if (Ym2608RhythmRom.installed) "A fixed ROM drum: notes trigger it, they do not tune it." else "Import the rhythm ROM in Advanced to hear the drums."
            NesVoice.DPCM, NesVoice.PCM -> "Existing samples only: import and mapping tools are in Advanced."
            NesVoice.TRIANGLE -> "The triangle's level is fixed: its contour is an on/off gate."
            NesVoice.SAW -> "Full drive overflows the accumulator above volume 10."
            else -> "The stored shape, not simulated audio."
        }
        when (voice) {
            NesVoice.PULSE -> {
                val duty = (ins.duty.values.firstOrNull() ?: 0).coerceIn(0, 3)
                sequenceSteps = 8
                bits = PULSE[duty]
                for (i in 0 until 8) sequence[i] = bits[i] == '1'
                caption = if (ins.duty.values.size > 1) "FIRST DUTY STEP OF ${ins.duty.values.size}" else "DUTY SEQUENCER · ${NesCartWords.DUTY[duty]}"
            }
            NesVoice.VRC6_PULSE -> {
                val duty = (ins.duty.values.firstOrNull() ?: 0).coerceIn(0, 7)
                sequenceSteps = 16
                for (i in 0 until 16) sequence[i] = i <= duty
                bits = ""
                caption = if (ins.duty.values.size > 1) "FIRST DUTY STEP OF ${ins.duty.values.size}" else "${duty + 1} OF 16 STEPS HIGH · ${(duty + 1) * 100 / 16}%"
            }
            NesVoice.TRIANGLE -> caption = "32 STEPS · 15 DOWN TO 0 AND BACK"
            NesVoice.SAW -> {
                val level = ins.volume.values.firstOrNull() ?: 15
                val rate = level shl ins.sawVolume.shift
                for (i in 0 until 7) saw[i] = ((i * rate) and 255) shr 3
                caption = "ACCUMULATOR · RATE $rate" + if (rate > 42) " OVERFLOWS" else ""
            }
            NesVoice.NOISE -> {
                noiseShort = (ins.duty.values.firstOrNull() ?: 0) and 1 == 1
                var register = 1
                val tap = if (noiseShort) 6 else 1
                for (i in 0 until STREAM) {
                    stream[i] = register and 1 == 0
                    val feedback = (register xor (register shr tap)) and 1
                    register = (register shr 1) or (feedback shl 14)
                }
                caption = if (noiseShort) "BIT 0 XOR BIT 6 · REPEATS EVERY 93" else "BIT 0 XOR BIT 1 · 32767 STEPS"
            }
            NesVoice.N163 -> {
                val w = ins.wave
                val first = w.waves.first()
                waveSize = minOf(first.size, wave.size)
                waveTop = 15
                for (i in 0 until waveSize) wave[i] = first[i]
                caption = "WAVE 1 OF ${w.waves.size} · RAM ${w.position}-${w.position + w.size - 1}"
            }
            NesVoice.FDS -> {
                val f = ins.fds
                val first = f.waves.first()
                waveSize = minOf(first.size, wave.size)
                waveTop = 63
                for (i in 0 until waveSize) wave[i] = first[i]
                val curve = f.modCurve
                for (i in 0 until FdsSound.MOD_SIZE) { modTarget[i] = f.modulation.getOrElse(i) { 0 }; modCurve[i] = curve.getOrElse(i) { 0 } }
                modOn = f.modDepth > 0 && (f.autoMod || f.modSpeed > 0)
                caption = "WAVE 1 OF ${f.waves.size} · MOD COUNTER"
            }
            NesVoice.SSG -> {
                shapeOn = ins.s5b.shape != S5bShape.OFF
                shapeLevels(ins.s5b.shape, shape)
                val mix = ins.mixer.values.firstOrNull() ?: 2
                mixTone = mix == 0 || mix == 2
                mixNoise = mix == 0 || mix == 1
                noiseCount = minOf(ins.noise.values.size, MAX_STEPS)
                for (i in 0 until noiseCount) noiseClock[i] = ins.noise.values[i].coerceIn(0, 31)
                caption = if (shapeOn) "ENVELOPE ${ins.s5b.shape.label.uppercase()}" else "MIXER · NO HARDWARE ENVELOPE"
            }
            NesVoice.DPCM -> {
                val mapping = ins.dpcm[st.dpcmKey]
                val sample = mapping?.let { song.nes.samples.getOrNull(it.sample) }
                val key = NesSystem.noteName(st.dpcmKey)
                if (mapping == null || sample == null || sample.data.isEmpty()) {
                    caption = "DELTA DECODER"
                    sampleNote = if (mapping == null) "$key PLAYS NO SAMPLE" else "$key: MISSING SAMPLE"
                } else {
                    val initial = if (mapping.dmcInitial < 0) sample.dmcInitial else mapping.dmcInitial
                    if (sample !== dpcmFrom || initial != dpcmInitial) {
                        dpcmFrom = sample
                        dpcmInitial = initial
                        dpcmLevels = Dpcm.decode(sample.data, initial)
                    }
                    dpcmData = sample.data
                    val seconds = NumberText.fixed(sample.data.size * 8.0 / Dpcm.RATES_HZ[mapping.pitch.coerceIn(0, 15)], 2)
                    caption = "$key · ${sample.name.uppercase()} · $seconds S"
                }
            }
            NesVoice.PCM -> {
                val mapping = ins.pcm[st.dpcmKey]
                val sample = mapping?.let { song.nes.pcmSamples.getOrNull(it.sample) }
                val key = NesSystem.noteName(st.dpcmKey)
                if (mapping == null || sample == null || sample.data.size == 0) {
                    caption = "8-BIT SAMPLE"
                    sampleNote = if (mapping == null) "$key PLAYS NO SAMPLE" else "$key: MISSING SAMPLE"
                } else {
                    pcmData = sample.data
                    pcmLoop = if (mapping.loop) sample.loopStart else -1
                    caption = "$key · ${sample.name.uppercase()} · ${Pcm.rateText(Pcm.playRate(sample.rate, mapping.pitch)).uppercase()}"
                }
            }
            NesVoice.VRC7 -> {
                routing = TWO_OPERATORS
                readVrc7(ins.fm, fmVoice)
                hasEnvelope = false
                caption = if (ins.fm.preset == Vrc7Presets.CUSTOM) "CUSTOM PATCH" else "ROM PATCH ${ins.fm.preset} · ${Vrc7Presets.NAMES[ins.fm.preset].uppercase()}"
            }
            NesVoice.EPSM_FM -> {
                val patch = ins.epsm
                routing = NesCartEpsm.ROUTING[patch.algorithm.coerceIn(0, 7)]
                readEpsm(patch, fmVoice)
                envelope.set(NesCartEpsm.sketch(patch))
                hasEnvelope = true
                caption = "ALGORITHM ${patch.algorithm} · ${YmCurated.ALGORITHMS[patch.algorithm.coerceIn(0, 7)].name.uppercase()}"
            }
            NesVoice.RHYTHM -> {
                drum = (st.listenChannel - NesRules.EPSM_RHYTHM1).coerceIn(0, 5)
                drumLevel = NesEpsmPage.rhythmLevel(ins)
                drumLeft = ins.epsm.left
                drumRight = ins.epsm.right
                romInstalled = Ym2608RhythmRom.installed
                caption = if (romInstalled) "RHYTHM ROM INSTALLED" else "RHYTHM ROM MISSING"
            }
        }
        if (voice == NesVoice.VRC7 || voice == NesVoice.EPSM_FM) {
            if (fmCart !== cart) { fmCart = cart; fmPalette = NesCartPpu.fm(cart) }
        }
    }

    // ---- drawing ------------------------------------------------------------------------------------------------

    /**
     * Draws the display in the box [x], [y], [w], [h]: the frame and its band (the cartridge's label, the voice's
     * name, what the picture is), then the picture. [tick] is the engine frame being played while the sound is heard
     * (-1: at rest).
     */
    fun draw(p: Px, x: Int, y: Int, w: Int, h: Int, tick: Int, playMs: Long) {
        NesCartPpu.frame(p, x, y, w, h)
        val bx = x + 2
        val by = y + 2
        val plate = NesCartPpu.plate(p, bx + 3, by, cart)
        val right = x + w - 6
        val titleX = bx + 3 + plate + 6
        if (titleX + p.textWidth(title) <= right) p.text(title, titleX, by + 3, NesCartPpu.BAND_TEXT)
        if (titleX + p.textWidth(title) + 12 + p.textWidth(caption) <= right) p.textRight(caption, right, by + 3, NesCartPpu.BAND_TEXT)

        val ix = x + 2
        val iy = y + 2 + NesCartPpu.BAND
        val iw = w - 4
        val ih = h - 4 - NesCartPpu.BAND
        val cols = NesCartPpu.tiles(iw - 4)
        val rows = NesCartPpu.tiles(ih - 2)
        tileColumns = 0
        tileRows = 0
        if (cols < 14 || rows < 5) return
        val ox = NesCartPpu.origin(ix, iw, cols)
        val oy = NesCartPpu.origin(iy, ih, rows)
        tileX = ox; tileY = oy; tileColumns = cols; tileRows = rows
        val pw = cols * 8
        // The band has no room for the caption on a narrow display: it takes the picture's first line there.
        val captioned = titleX + p.textWidth(title) + 12 + p.textWidth(caption) > right
        var top = oy
        if (captioned && p.textWidth(caption) <= pw) { p.text(caption, ox, oy, NesCartPpu.QUIET); top += 8 }
        var bottom = oy + rows * 8
        var ph = bottom - top
        if (hasLevels && rows >= 8) {
            bottom -= 24
            levels(p, ox, bottom + 8, pw, tick)
            // Two rows of background between the picture's floor and the line that names the volume steps.
            ph = bottom - top - 2
        }
        when (voice) {
            NesVoice.PULSE -> pulse(p, ox, top, pw, ph, 8)
            NesVoice.VRC6_PULSE -> pulse(p, ox, top, pw, ph, 4)
            NesVoice.TRIANGLE -> triangle(p, ox, top, pw, ph)
            NesVoice.SAW -> saw(p, ox, top, pw, ph)
            NesVoice.NOISE -> noise(p, ox, top, pw, ph)
            NesVoice.N163 -> bars(p, ox, top, pw, ph, wave, waveSize, waveTop)
            NesVoice.FDS -> fds(p, ox, top, pw, ph)
            NesVoice.SSG -> ssg(p, ox, top, pw, ph)
            NesVoice.DPCM -> dpcm(p, ox, top, pw, ph)
            NesVoice.PCM -> pcm(p, ox, top, pw, ph)
            // The envelope's times stand on its last rows: kept clear of the line that names the volume steps.
            NesVoice.VRC7, NesVoice.EPSM_FM -> fm(p, ox, top, pw, ph - 2, playMs)
            NesVoice.RHYTHM -> rhythm(p, ox, top, pw, ph)
        }
    }

    /** The stored volume steps: a line naming them, then one bar a step on sixteen rows. */
    private fun levels(p: Px, x: Int, y: Int, w: Int, tick: Int) {
        val green = NesCartPpu.GREEN
        val n = volumeCount
        // The strip is named at the right end of the line over it, clear of what the picture letters at its left.
        if (n == 0) {
            p.rect(x, y, w, 1, NesCartPpu.shade(green, 1))
            p.textRight(if (w >= 200) "NO VOLUME STEPS: FULL VOLUME" else "NO VOLUME STEPS", x + w, y - 8, NesCartPpu.DIM)
            return
        }
        p.textRight("VOLUME STEPS", x + w, y - 8, NesCartPpu.DIM)
        val pitch = if (n * 8 <= w) 8 else 4
        val shown = minOf(n, w / pitch)
        val playing = if (tick < 0) -1 else if (tick < n) tick else if (volumeLoop in 0 until n) volumeLoop + (tick - n) % (n - volumeLoop) else n - 1
        for (i in 0 until shown) {
            val v = volume[i]
            val bx = x + i * pitch
            if (i == playing) { p.rect(bx, y + 15 - v, pitch - 1, v + 1, NesCartPpu.WHITE); continue }
            p.rect(bx, y + 15 - v, pitch - 1, v + 1, NesCartPpu.shade(green, 1))
            p.rect(bx, y + 15 - v, pitch - 1, 1, NesCartPpu.shade(green, 2))
        }
        if (volumeLoop in 0 until shown) p.rect(x + volumeLoop * pitch, y + 17, (shown - volumeLoop) * pitch - 1, 1, NesCartPpu.shade(green, 0))
    }

    /** A pulse: [sequenceSteps] steps of [step] pixels each, high where the chip's sequencer reads a 1. */
    private fun pulse(p: Px, x: Int, y: Int, w: Int, h: Int, step: Int) {
        val lettered = bits.isNotEmpty() && h >= 32
        val ph = if (lettered) h - 8 else h
        val n = w / step
        val floor = y + ph
        var k = 0
        while (k < n) {
            val on = sequence[k % sequenceSteps]
            var end = k + 1
            while (end < n && sequence[end % sequenceSteps] == on && end % sequenceSteps != 0) end++
            val bx = x + k * step
            val bw = (end - k) * step
            if (on) {
                p.rect(bx, y + 4, bw, ph - 4, cart.body)
                p.rect(bx, y + 4, bw, 2, cart.cap)
            } else p.rect(bx, floor - 2, bw, 2, cart.deep)
            k = end
        }
        // The first cycle is lettered with the bits the sequencer holds.
        if (lettered) for (i in 0 until minOf(n, sequenceSteps)) {
            p.text(if (sequence[i]) "1" else "0", x + i * step + (step - 5) / 2, floor + 1, NesCartPpu.WHITE)
        }
    }

    /** The triangle's 32 steps: 15 down to 0, then 0 up to 15, as the chip's sequencer runs. */
    private fun triangle(p: Px, x: Int, y: Int, w: Int, h: Int) {
        val unit = maxOf(1, h / 16)
        val floor = y + h
        for (k in 0 until w / 8) {
            val s = k % 32
            val level = if (s < 16) 15 - s else s - 16
            val bh = (level + 1) * unit
            p.rect(x + k * 8, floor - bh, 8, bh, cart.body)
            p.rect(x + k * 8, floor - bh, 8, minOf(2, unit), cart.cap)
        }
    }

    /** The VRC6 saw: the top five bits of the accumulator at each of its seven additions, then the reset. */
    private fun saw(p: Px, x: Int, y: Int, w: Int, h: Int) {
        val floor = y + h
        for (k in 0 until w / 8) {
            val level = saw[k % 7]
            val bh = 2 + level * (h - 2) / 31
            p.rect(x + k * 8, floor - bh, 8, bh, cart.body)
            p.rect(x + k * 8, floor - bh, 8, 2, cart.cap)
            if (k % 7 == 0 && k > 0) p.rect(x + k * 8, y, 1, h, cart.deep)
        }
    }

    /** The noise: the shift register with its bits numbered and the two that are fed back lit, over the stream it puts out. */
    private fun noise(p: Px, x: Int, y: Int, w: Int, h: Int) {
        val cell = if (w >= 15 * 24) 24 else 16
        val rx = x + ((w - 15 * cell) / 16) * 8
        val tap = if (noiseShort) 6 else 1
        val ry = y + 4
        // A display too narrow for the register's fifteen cells shows the stream alone.
        val register = w >= 15 * cell
        if (register) for (i in 0 until 15) {
            val bit = 14 - i
            val cx = rx + i * cell
            val lit = bit == 0 || bit == tap
            if (lit) p.rect(cx, ry, cell - 1, 15, cart.cap) else {
                p.rect(cx, ry, cell - 1, 15, cart.deep)
                p.rect(cx + 1, ry + 1, cell - 3, 13, NesCartPpu.BLACK)
            }
            val word = BIT[bit]
            p.text(word, cx + (cell - 1 - p.textWidth(word)) / 2, ry + 4, if (lit) NesCartPpu.BLACK else if (bit == 14) cart.cap else cart.body)
        }
        val sy = if (register) y + 24 else y
        val sh = y + h - sy
        if (sh < 8) return
        val floor = sy + sh
        val n = minOf(STREAM, w / 4)
        var k = 0
        while (k < n) {
            val on = stream[k]
            var end = k + 1
            while (end < n && stream[end] == on) end++
            val bx = x + k * 4
            val bw = (end - k) * 4
            if (on) {
                p.rect(bx, sy, bw, sh, cart.body)
                p.rect(bx, sy, bw, 2, cart.cap)
            } else p.rect(bx, floor - 2, bw, 2, cart.deep)
            k = end
        }
    }

    /** [count] stored samples of 0..[top] as bars standing on the floor, filling the width in whole pixels. */
    private fun bars(p: Px, x: Int, y: Int, w: Int, h: Int, values: IntArray, count: Int, top: Int, hue: NesCartPpu.Cartridge = cart) {
        if (count <= 0) return
        val floor = y + h
        val cell = w / count
        if (cell >= 1) {
            val gap = if (cell >= 4) 1 else 0
            val x0 = x + ((w - cell * count) / 16) * 8
            for (i in 0 until count) {
                val bh = 1 + values[i].coerceIn(0, top) * (h - 1) / top
                p.rect(x0 + i * cell, floor - bh, cell - gap, bh, hue.body)
                p.rect(x0 + i * cell, floor - bh, cell - gap, minOf(2, bh), hue.cap)
            }
        } else for (cx in 0 until w) {
            val bh = 1 + values[cx * count / w].coerceIn(0, top) * (h - 1) / top
            p.rect(x + cx, floor - bh, 1, bh, hue.body)
            p.rect(x + cx, floor - bh, 1, 1, hue.cap)
        }
    }

    /** An FDS sound: its first wave, and beside it the modulation table's targets with the counter the chip reaches. */
    private fun fds(p: Px, x: Int, y: Int, w: Int, h: Int) {
        val waveW = (w * 3 / 5) / 8 * 8
        bars(p, x, y, waveW - 8, h, wave, waveSize, waveTop)
        val mx = x + waveW
        val mw = w - waveW
        val cell = mw / FdsSound.MOD_SIZE
        if (cell < 2) return
        val cyan = NesCartPpu.CYAN
        val lit = if (modOn) 1 else 0
        val zero = y + h / 2
        p.rect(mx, zero, cell * FdsSound.MOD_SIZE, 1, NesCartPpu.shade(cyan, 0))
        for (i in 0 until FdsSound.MOD_SIZE) {
            val t = modTarget[i] * (h / 2 - 1) / 64
            if (t > 0) p.rect(mx + i * cell, zero - t, cell - 1, t, NesCartPpu.shade(cyan, lit))
            else if (t < 0) p.rect(mx + i * cell, zero + 1, cell - 1, -t, NesCartPpu.shade(cyan, lit))
            val c = modCurve[i] * (h / 2 - 1) / 64
            p.rect(mx + i * cell, zero - c, cell - 1, 2, NesCartPpu.shade(cyan, 2))
        }
    }

    /** A 5B or EPSM square: the hardware envelope's five ramps, then the mixer's two switches and the noise clock. */
    private fun ssg(p: Px, x: Int, y: Int, w: Int, h: Int) {
        // Without noise clock steps the lower part holds only the two switches, and the envelope takes the rest.
        val upper = if (noiseCount == 0) (h - 16) / 8 * 8 else (h * 3 / 5) / 8 * 8
        val floor = y + upper - 2
        val body = if (shapeOn) cart.body else cart.deep
        // The 160 steps of five ramps across the whole width, in runs of equal level.
        var cx = 0
        while (cx < w) {
            val level = shape[cx * shape.size / w]
            var end = cx + 1
            while (end < w && shape[end * shape.size / w] == level) end++
            val bh = 1 + level * (upper - 4) / 31
            // With no shape chosen the level is flat and the generator idle: a line, not a body.
            if (shapeOn) {
                p.rect(x + cx, floor - bh, end - cx, bh, body)
                p.rect(x + cx, floor - bh, end - cx, 1, cart.cap)
            } else p.rect(x + cx, floor - bh, end - cx, 1, body)
            cx = end
        }
        val ly = y + upper
        val lh = h - upper
        if (lh < 16) return
        lamp(p, x, ly, "TONE", mixTone)
        lamp(p, x + 56, ly, "NOISE", mixNoise)
        val nx = x + 120
        val pink = NesCartPpu.PINK
        if (x + w - nx < 64) return
        if (noiseCount == 0) { if (x + w - nx >= 124) p.text("NO NOISE CLOCK STEPS", nx, ly + 4, NesCartPpu.DIM); return }
        val shown = minOf(noiseCount, (x + w - nx) / 4)
        for (i in 0 until shown) {
            val bh = 1 + noiseClock[i] * (lh - 2) / 31
            p.rect(nx + i * 4, ly + lh - bh, 3, bh, NesCartPpu.shade(pink, if (mixNoise) 1 else 0))
            p.rect(nx + i * 4, ly + lh - bh, 3, 1, NesCartPpu.shade(pink, 2))
        }
    }

    /** A switch of the mixer: a lit or dark lamp and its word, in a box 48 pixels wide. */
    private fun lamp(p: Px, x: Int, y: Int, word: String, on: Boolean) {
        p.rect(x, y + 2, 7, 7, if (on) cart.cap else cart.deep)
        if (!on) p.rect(x + 1, y + 3, 5, 5, NesCartPpu.BLACK)
        p.text(word, x + 10, y + 2, if (on) NesCartPpu.WHITE else NesCartPpu.DIM)
    }

    /** DPCM: the level the delta decoder holds, column by column, over the first of the bits that move it. */
    private fun dpcm(p: Px, x: Int, y: Int, w: Int, h: Int) {
        val levels = dpcmLevels
        val data = dpcmData
        if (data == null || levels == null) { note(p, x, y, w, h); return }
        val width = minOf(w, MAX_COLUMNS)
        if (columnsFor !== levels || columns != width) {
            columnsFor = levels
            columns = width
            for (k in 0 until width) {
                val a = (k.toLong() * levels.size / width).toInt()
                val b = maxOf(a + 1, ((k + 1).toLong() * levels.size / width).toInt())
                var lo = 127
                var hi = 0
                for (i in a until minOf(b, levels.size)) { val l = levels[i]; if (l < lo) lo = l; if (l > hi) hi = l }
                low[k] = lo; high[k] = hi
            }
        }
        val gh = h - 16
        val floor = y + gh - 1
        p.rect(x, y + gh / 2, width, 1, cart.deep)
        for (k in 0 until width) {
            val t = floor - high[k] * (gh - 1) / 127
            val b = floor - low[k] * (gh - 1) / 127
            p.rect(x + k, t, 1, b - t + 1, cart.cap)
        }
        // The bits themselves, least significant first: up for a 1, down for a 0.
        val by = y + h - 8
        val n = minOf(data.size * 8, width / 2)
        for (i in 0 until n) {
            val up = (data[i shr 3] shr (i and 7)) and 1 != 0
            if (up) p.rect(x + i * 2, by, 1, 3, cart.cap) else p.rect(x + i * 2, by + 4, 1, 3, cart.body)
        }
    }

    /** MMC5 PCM: the stored bytes, the range each column covers, with the loop start where the key repeats. */
    private fun pcm(p: Px, x: Int, y: Int, w: Int, h: Int) {
        val data = pcmData
        if (data == null) { note(p, x, y, w, h); return }
        val width = minOf(w, MAX_COLUMNS)
        if (columnsFor !== data || columns != width) {
            columnsFor = data
            columns = width
            for (k in 0 until width) {
                val a = (k.toLong() * data.size / width).toInt()
                val b = maxOf(a + 1, ((k + 1).toLong() * data.size / width).toInt())
                val stride = maxOf(1, (b - a) / 64)
                var lo = 255
                var hi = 0
                var i = a
                while (i < minOf(b, data.size)) { val l = data[i]; if (l < lo) lo = l; if (l > hi) hi = l; i += stride }
                low[k] = lo; high[k] = hi
            }
        }
        val floor = y + h - 1
        p.rect(x, y + h / 2, width, 1, cart.deep)
        for (k in 0 until width) {
            val t = floor - high[k] * (h - 1) / 255
            val b = floor - low[k] * (h - 1) / 255
            p.rect(x + k, t, 1, b - t + 1, cart.cap)
        }
        if (pcmLoop >= 0 && data.size > 0) p.rect(x + (pcmLoop.toLong() * width / data.size).toInt(), y, 1, h, NesCartPpu.WHITE)
    }

    private fun note(p: Px, x: Int, y: Int, w: Int, h: Int) {
        p.text(sampleNote, x + (w - p.textWidth(sampleNote)) / 2, y + h / 2 - 8, NesCartPpu.WHITE)
        val hint = "CHOOSE ONE WITH SAMPLE"
        if (p.textWidth(hint) <= w) p.text(hint, x + (w - p.textWidth(hint)) / 2, y + h / 2 + 4, NesCartPpu.DIM)
    }

    /** VRC7 and EPSM FM: the operators' routing, and for the EPSM the first carrier's envelope beside it. */
    private fun fm(p: Px, x: Int, y: Int, w: Int, h: Int, playMs: Long) {
        val pal = fmPalette ?: return
        if (!hasEnvelope) {
            FmCart.diagram(p, x, y, w, h, pal, routing, fmVoice)
            return
        }
        val dw = w * 55 / 100
        for (i in 0 until 4) fmVoice.glow[i] = if (playMs >= 0) envelope.glow(playMs) else 0
        FmCart.diagram(p, x, y, dw, h, pal, routing, fmVoice)
        envelope.sketch(p, x + dw + 4, y, w - dw - 4, h, pal, pal.op(3, true), cart.deep, pal.op(0, false), null, playMs)
    }

    /** The EPSM's rhythm unit: its six drums, the one the shown channel plays lit with this sound's level and pan. */
    private fun rhythm(p: Px, x: Int, y: Int, w: Int, h: Int) {
        val pad = (w / 6) / 8 * 8
        val ph = minOf(h - 16, 40) / 8 * 8
        val x0 = x + ((w - 6 * pad) / 16) * 8
        for (i in 0 until 6) {
            val on = i == drum
            val bx = x0 + i * pad
            p.rect(bx, y, pad - 2, ph, if (on) cart.cap else cart.deep)
            if (!on) p.rect(bx + 1, y + 1, pad - 4, ph - 2, NesCartPpu.BLACK)
            val word = DRUMS[i]
            p.text(word, bx + (pad - 2 - p.textWidth(word)) / 2, y + (ph - CartFont.HEIGHT) / 2, if (on) NesCartPpu.BLACK else cart.body)
        }
        val ly = y + ph + 8
        if (ly + 8 > y + h) return
        p.text("LEVEL", x, ly, NesCartPpu.QUIET)
        val mx = x + 40
        for (i in 0 until 16) p.rect(mx + i * 4, ly, 3, 7, if (i <= drumLevel && drumLevel > 0 || i == 0 && drumLevel == 0) cart.body else NesCartPpu.RULE)
        if (w >= 160) {
            lamp(p, mx + 72, ly - 2, "L", drumLeft)
            lamp(p, mx + 96, ly - 2, "R", drumRight)
        }
        if (!romInstalled && ly + 24 <= y + h && w >= 200) p.text("IMPORT THE RHYTHM ROM TO HEAR IT", x, ly + 16, NesCartPpu.WARN)
    }

    // ---- reading FM voices --------------------------------------------------------------------------------------

    private val vrc7Mult = Array(16) { "×" + NesInstrumentView.fmValueText(Vrc7Param.MULT, it).removePrefix("×") }
    private val opnMult = Array(16) { "×" + YmCurated.multText(it) }

    /** A VRC7 patch for the kit's pictures: the modulator into the carrier, half-sines where the patch has them. */
    fun readVrc7(patch: Vrc7Patch, out: FmCartVoice) {
        val regs = patch.sounding
        for (op in 0..1) {
            out.carrier[op] = op == 1
            out.off[op] = false
            out.level[op] = if (op == 0) (63 - Vrc7Param.LEVEL.get(regs, 0)) * 2 else 127
            out.wave[op] = Vrc7Param.WAVE.get(regs, op)
            val mult = vrc7Mult[Vrc7Param.MULT.get(regs, op)]
            out.label[op] = mult
            out.brief[op] = mult
            out.tag[op] = if (op == 1) "CAR" else "MOD"
            out.glow[op] = 0
        }
        for (op in 2..3) { out.off[op] = true; out.carrier[op] = false; out.level[op] = 0; out.label[op] = ""; out.brief[op] = ""; out.tag[op] = "OFF" }
        out.feedback = Vrc7Param.FEEDBACK.get(regs, 0)
        out.feedbackOp = 0
    }

    /** An EPSM FM patch for the kit's pictures. */
    fun readEpsm(patch: EpsmPatch, out: FmCartVoice) {
        for (op in 0..3) {
            val o = patch.operators[op]
            out.carrier[op] = patch.isCarrier(op)
            out.off[op] = false
            out.level[op] = 127 - o.tl.coerceIn(0, 127)
            out.wave[op] = 0
            out.label[op] = opnMult[o.mul and 15]
            out.brief[op] = opnMult[o.mul and 15]
            out.tag[op] = if (out.carrier[op]) "CAR" else "MOD"
            out.glow[op] = 0
        }
        out.feedback = patch.feedback
        out.feedbackOp = 0
    }
}
