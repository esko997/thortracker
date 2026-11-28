package org.thortracker.system.opn

import org.thortracker.backend.OpnPlayerImage
import org.thortracker.model.Song
import org.thortracker.system.fm.FmCart
import org.thortracker.system.nes.NesEnvelope
import org.thortracker.system.nes.NesEnvelopeKind
import org.thortracker.system.nes.NesS5b
import org.thortracker.system.nes.S5bShape
import org.thortracker.system.panel.EnvelopeContour
import org.thortracker.ui.cart.Px

/**
 * The SSG player of the OPN family's Cartridge screen: what [OpnCartSoundPainter] shows of an SSG sound, read from
 * the sound once when it changes and drawn in the display's cyan.
 *
 * - [drawSound], the Sound face: the level a held note plays over its first ticks, read from the stored volume steps
 *   (or the hardware envelope's shape, when that sets the level); the two sources, the square and the noise, each
 *   lit when the mixer lets it through; and the chip's one envelope generator. A canvas with rows to spare shows the
 *   other four step programs in small.
 * - [displayHardware], the Hw env page: the generator's shape over five ramps and what its period comes to.
 *
 * What the three SSG channels share (the envelope generator, the noise generator) is lettered in the display's red.
 */
internal class OpnCartSsg {
    companion object {
        /** Ticks of a held note the level window shows at most. */
        const val TICKS = 48

        private val MINI = arrayOf(NesEnvelopeKind.ARPEGGIO, NesEnvelopeKind.PITCH, NesEnvelopeKind.MIXER, NesEnvelopeKind.NOISE)
        private val MINI_NAME = arrayOf("ARPEGGIO", "PITCH", "MIXER", "NOISE")
        private val MINI_BRIEF = arrayOf("ARP", "PITCH", "MIX", "NOISE")
        private val NUMBERS = Array(257) { it.toString() }
    }

    private val levels = IntArray(TICKS)
    var ticks = 30
        private set

    /** The step of the volume program a held note is on at each tick shown, for following the sound. */
    private val steps = IntArray(TICKS)

    /** Whether a held note comes to an end by itself, and after how many ticks. */
    var endsAfter = Int.MAX_VALUE
        private set

    var hardware = false
        private set
    private var register = 0
    private var tone = true
    private var noise = false
    private var noisePeriod = -1
    private var mixerProgram = false

    private val levelFact = Array(2) { "" }
    private var noiseFact = ""
    private val generator = Array(3) { "" }
    val hardwareTitle = Array(3) { "" }
    private var hardwareFact = ""
    val bandTitle = Array(3) { "" }
    private val miniCount = Array(MINI.size) { "" }
    private var sound: OpnSsgSound? = null

    /** The level the volume program plays at tick [t] of a held note: the steps to the release point, the loop repeating. */
    private fun heldStep(e: NesEnvelope, t: Int): Int {
        val n = e.values.size
        if (n == 0) return -1
        val end = if (e.release in 1 until n) e.release else n
        if (t < end) return t
        return if (e.loop in 0 until end) e.loop + (t - end) % (end - e.loop) else end - 1
    }

    /** The step of envelope [e] a held note is on [ms] after the key went down, at [tickHz] ticks a second. */
    fun stepAt(e: NesEnvelope, ms: Long, tickHz: Double): Int = heldStep(e, (ms * tickHz / 1000).toInt())

    fun read(ins: OpnSsgSound, song: Song) {
        sound = ins
        val tickHz = OpnPlayerImage.tickHz(song.opn.timerB)
        ticks = (tickHz / 2).toInt().coerceIn(8, TICKS)
        val volume = ins.volume
        for (t in 0 until TICKS) {
            val s = heldStep(volume, t)
            steps[t] = s
            levels[t] = if (s < 0) 15 else volume.values[s].coerceIn(0, 15)
        }
        val n = volume.values.size
        val end = if (volume.release in 1 until n) volume.release else n
        endsAfter = if (end > 0 && volume.loop !in 0 until end && volume.values[end - 1] == 0) end else Int.MAX_VALUE

        val e = ins.envelope
        hardware = e.shape != S5bShape.OFF
        register = e.shape.register
        val first = ins.mixer.values.firstOrNull() ?: 2
        tone = first == 0 || first == 2
        noise = first == 0 || first == 1
        mixerProgram = ins.mixer.values.size > 1
        noisePeriod = ins.noise.values.firstOrNull() ?: -1
        noiseFact = when {
            noisePeriod < 0 -> "FREE"
            ins.noise.values.size > 1 -> "${noisePeriod}…"
            else -> NUMBERS[noisePeriod.coerceIn(0, 31)]
        }

        val contour = EnvelopeContour.read(volume)
        val shape = OpnCartWords.SHAPE[e.shape.ordinal]
        when {
            hardware -> { levelFact[0] = "HARDWARE ENVELOPE"; levelFact[1] = "HW ENV" }
            contour == null -> { levelFact[0] = if (n == 1) "1 STEP" else "$n STEPS"; levelFact[1] = NUMBERS[n.coerceIn(0, 256)] }
            contour.shape == EnvelopeContour.Shape.HELD -> { levelFact[0] = "HELD"; levelFact[1] = "HELD" }
            else -> { levelFact[0] = "${contour.shape.label.uppercase()} ${contour.ticks} TICKS"; levelFact[1] = "${contour.shape.label.uppercase()} ${contour.ticks}" }
        }
        val period = if (e.autoPitch) "AUTO · OCTAVE ${e.octave}" else "PERIOD ${e.period}"
        if (hardware) {
            generator[0] = "$shape · $period"; generator[1] = shape; generator[2] = OpnCartWords.SHAPE[e.shape.ordinal].take(8)
            val what = (if (e.autoPitch) NesS5b.octaveText(e.shape, e.octave) else periodText(e.shape, e.period)).uppercase()
            hardwareTitle[0] = "${e.shape.label.uppercase()}: $what"; hardwareTitle[1] = what; hardwareTitle[2] = shape
            hardwareFact = period
        } else {
            generator[0] = "OFF · THE STEPS SET THE LEVEL"; generator[1] = "OFF"; generator[2] = "OFF"
            hardwareTitle[0] = "NO HARDWARE ENVELOPE: THE VOLUME STEPS SET THE LEVEL"; hardwareTitle[1] = "NO HARDWARE ENVELOPE"; hardwareTitle[2] = "OFF"
            hardwareFact = ""
        }
        val source = if (mixerProgram) "MIXER PROGRAM" else OpnCartWords.SOURCES[first.coerceIn(0, 3)]
        bandTitle[0] = "$source · ${if (hardware) "HW ENVELOPE $shape" else "LEVEL ${levelFact[0]}"}"
        bandTitle[1] = "$source · ${if (hardware) shape else levelFact[0]}"
        bandTitle[2] = source
        for (i in MINI.indices) {
            val size = OpnEdits.envelope(ins, MINI[i]).values.size
            miniCount[i] = if (size == 0) "EMPTY" else NUMBERS[size.coerceIn(0, 256)]
        }
    }

    /** What a manual [period] does with [shape] at the SSG's clock: a repeating shape's rate, a one-shot's ramp time. */
    private fun periodText(shape: S5bShape, period: Int): String {
        val ramp = 256.0 * maxOf(1, period) / OpnPlayerImage.SSG_CLOCK
        return when {
            shape == S5bShape.OFF -> "${NesS5b.duration(ramp)} per ramp"
            shape.repeats -> "${NesS5b.frequency(1.0 / (ramp * if (shape.triangle) 2 else 1))} (${NesS5b.duration(ramp)} per ramp)"
            else -> "${NesS5b.duration(ramp)} ramp"
        }
    }

    // ---- Sound face --------------------------------------------------------------------------------------------

    /** The sound in the box [x], [y], [w], [h] of the display. [tick] is the tick a heard note is on, or -1. */
    fun drawSound(p: Px, x: Int, y: Int, w: Int, h: Int, tick: Int) {
        val ins = sound ?: return
        val pal = OpnCartScreen.GLASS
        // A canvas with rows to spare shows the other four programs under the three windows.
        val mini = if (h >= 150) (h * 30 / 100).coerceAtMost(70) else 0
        val wh = h - mini - if (mini > 0) 5 else 0
        val lw = w * 45 / 100
        val sw = (w - lw - 18) / 2
        val sx = x + lw + 9
        val gx = sx + sw + 9
        val gw = x + w - gx
        p.rect(sx - 5, y, 1, wh, pal.dim)
        p.rect(gx - 5, y, 1, wh, pal.dim)

        // The level over the first ticks of a held note.
        p.text("LEVEL", x, y, pal.text)
        val fact = if (p.textWidth(levelFact[0]) + 36 <= lw) levelFact[0] else levelFact[1]
        if (p.textWidth(fact) + 36 <= lw) p.textRight(fact, x + lw, y, if (hardware) OpnCartScreen.RED else pal.quiet)
        val top = y + 11
        val rows = wh - 11
        if (hardware) {
            // The generator's level takes the place of the steps: five ramps from the note's start.
            p.rect(x, top + rows - 1, lw, 1, pal.dim)
            OpnCartScreen.shape(p, x, top, lw, rows - 1, register, 5, OpnCartScreen.CYAN, if (rows >= 60) 2 else 1)
        } else {
            val pitch = (lw / ticks).coerceIn(2, 9)
            val unit = (rows / 15).coerceAtLeast(1)
            val base = top + rows - 1
            p.rect(x, base, ticks * pitch - 1, 1, pal.dim)
            FmCart.dots(p, x, base - 15 * unit, ticks * pitch - 1, 1, pal.dim)
            for (t in 0 until ticks) {
                val level = levels[t]
                if (level == 0) continue
                val bx = x + t * pitch
                val lit = t == tick
                p.rect(bx, base - level * unit, pitch - 1, level * unit, if (lit) OpnCartScreen.WHITE else OpnCartScreen.DIM_CYAN)
                p.rect(bx, base - level * unit, pitch - 1, 1, if (lit) OpnCartScreen.WHITE else OpnCartScreen.CYAN)
            }
        }

        // The two sources, each lit when the mixer lets it through.
        p.text(if (mixerProgram && p.textWidth("SOURCE · STEPS") <= sw) "SOURCE · STEPS" else "SOURCE", sx, y, pal.text)
        val half = (wh - 11 - 4) / 2
        val scope = half - 10
        val ty = y + 11
        p.text("TONE", sx, ty, if (tone) pal.text else pal.quiet)
        if (scope >= 5) p.pulse(sx, ty + 9, sw, scope, 0.5f, if (tone) OpnCartScreen.CYAN else OpnCartScreen.DIM_BLUE, 12)
        val ny = ty + half + 4
        p.text("NOISE", sx, ny, if (noise) pal.text else pal.quiet)
        // The noise generator is one for all three channels: its pitch is lettered in red when this sound sets it.
        if (p.textWidth("NOISE") + 8 + p.textWidth(noiseFact) <= sw) p.textRight(noiseFact, sx + sw, ny, if (noisePeriod >= 0) OpnCartScreen.RED else pal.quiet)
        if (scope >= 5) OpnCartScreen.noise(p, sx, ny + 9, sw, scope, 1 + maxOf(0, noisePeriod) / 6, if (noise) OpnCartScreen.CYAN else OpnCartScreen.DIM_BLUE)

        // The envelope generator: one for SSG 1 to 3.
        p.text(if (p.textWidth("ENVELOPE GEN") <= gw) "ENVELOPE GEN" else "ENV GEN", gx, y, pal.text)
        val shapeH = wh - 11 - 20
        if (shapeH >= 6) {
            if (hardware) OpnCartScreen.shape(p, gx, y + 11, gw, shapeH, register, 3, OpnCartScreen.CYAN)
            else FmCart.dots(p, gx, y + 11, gw, 1, OpnCartScreen.DIM_BLUE, 2)
        }
        FmCart.options(p, generator, gx, y + wh - 17, gw, if (hardware) pal.text else pal.quiet)
        if (hardware) p.text(if (p.textWidth("SSG 1-3 SHARE IT") <= gw) "SSG 1-3 SHARE IT" else "SHARED", gx, y + wh - 8, OpnCartScreen.RED)
        else p.text(if (p.textWidth("NOT IN USE") <= gw) "NOT IN USE" else "", gx, y + wh - 8, pal.quiet)

        if (mini > 0) {
            val my = y + wh + 5
            p.rect(x, my - 3, w, 1, pal.dim)
            val pw = (w - 3 * 13) / 4
            for (i in MINI.indices) {
                val px0 = x + i * (pw + 13)
                if (i > 0) FmCart.dots(p, px0 - 7, my, 1, mini - 3, pal.dim, 2)
                val e = OpnEdits.envelope(ins, MINI[i])
                val live = e.values.isNotEmpty()
                p.text(if (p.textWidth(MINI_NAME[i]) + 8 + p.textWidth(miniCount[i]) <= pw) MINI_NAME[i] else MINI_BRIEF[i], px0, my, if (live) pal.text else pal.quiet)
                p.textRight(miniCount[i], px0 + pw, my, pal.quiet)
                program(p, px0, my + 10, pw, mini - 10, e, MINI[i])
            }
        }
    }

    /** A step program in small: its values as columns on their scale, the loop a rule under them. */
    private fun program(p: Px, x: Int, y: Int, w: Int, h: Int, e: NesEnvelope, kind: NesEnvelopeKind) {
        val n = e.values.size
        val signed = kind.range.first < 0
        var span = if (signed) 12 else kind.range.last
        if (signed) for (i in 0 until n) { val a = e.values[i]; if (a > span) span = a else if (-a > span) span = -a }
        val rows = h - 3
        val base = if (signed) y + rows / 2 else y + rows - 1
        p.rect(x, base, w, 1, OpnCartScreen.DIM_BLUE)
        if (n == 0) return
        val pitch = (w / n).coerceIn(1, 6)
        val shown = minOf(n, w / pitch)
        val reach = if (signed) rows / 2 else rows - 1
        for (i in 0 until shown) {
            val value = e.values[i]
            val at = base - value * reach / span.coerceAtLeast(1)
            val bx = x + i * pitch
            if (at != base) p.rect(bx, minOf(at, base), maxOf(1, pitch - 1), kotlin.math.abs(at - base), OpnCartScreen.DIM_CYAN)
            p.rect(bx, at, maxOf(1, pitch - 1), 1, OpnCartScreen.CYAN)
        }
        if (e.loop in 0 until shown) p.rect(x + e.loop * pitch, y + h - 1, (shown - e.loop) * pitch - 1, 1, OpnCartScreen.BLUE)
    }

    // ---- Advanced face -----------------------------------------------------------------------------------------

    /** The Hw env page's display: what the generator does, its level over five ramps, and that it is shared. */
    fun displayHardware(p: Px, x: Int, y: Int, w: Int, h: Int) {
        val pal = OpnCartScreen.GLASS
        // What the picture covers stands at the right of the title, where the title leaves room for it.
        val ramps = p.textWidth(RAMPS) + 8
        val drawn = FmCart.options(p, hardwareTitle, x, y, w - ramps, if (hardware) pal.text else pal.quiet)
        if (drawn == 0) FmCart.options(p, hardwareTitle, x, y, w, if (hardware) pal.text else pal.quiet)
        else p.textRight(RAMPS, x + w, y, pal.quiet)
        val foot = if (h >= 70) 29 else 11
        val top = y + 12
        val ph = y + h - foot - top
        if (ph >= 12) {
            p.rect(x, top + ph, w, 1, pal.dim)
            FmCart.dots(p, x, top, w, 1, pal.dim)
            for (k in 1..4) FmCart.dots(p, x + w * k / 5, top, 1, ph, pal.dim)
            if (hardware) {
                // What stands under the level is filled as the picture's own lines are.
                OpnCartScreen.shape(p, x, top + 1, w, ph - 1, register, 5, OpnCartScreen.CYAN, if (ph >= 60) 2 else 1)
            } else p.rect(x, top + 1, w, 1, OpnCartScreen.DIM_CYAN)
        }
        var ly = y + h - foot + 4
        if (foot > 11) {
            FmCart.options(p, SHARED, x, ly, w, OpnCartScreen.RED)
            ly += 9
            FmCart.options(p, RESTART, x, ly, w, pal.quiet)
            ly += 9
            FmCart.options(p, OVERRIDE, x, ly, w, pal.quiet)
        } else FmCart.options(p, SHARED, x, ly, w, OpnCartScreen.RED)
    }

    private val RAMPS = "5 RAMPS"
    private val SHARED = arrayOf("ONE GENERATOR FOR SSG 1-3: THE HIGHEST CHANNEL SETS IT", "ONE GENERATOR FOR SSG 1-3", "SHARED BY SSG 1-3")
    private val RESTART = arrayOf("EACH NOTE RESTARTS IT. THE VOLUME STEPS ONLY GATE IT", "EACH NOTE RESTARTS IT", "")
    private val OVERRIDE = arrayOf("HXX AND JXX OVERRIDE SHAPE AND PERIOD FOR A ROW", "HXX JXX OVERRIDE A ROW", "")

    // ---- slots -------------------------------------------------------------------------------------------------

    /** An SSG sound's thumbnail: a square wave, over a broken line when it lets the noise through. */
    fun slotArt(p: Px, ins: OpnSsgSound, x: Int, y: Int, w: Int, h: Int, colour: Int) {
        val first = ins.mixer.values.firstOrNull() ?: 2
        val tone = first == 0 || first == 2
        var noise = false
        val mixer = ins.mixer.values
        for (i in mixer.indices) { val m = mixer[i]; if (m == 0 || m == 1) noise = true }
        if (tone) p.pulse(x, y + 1, w, if (noise) h - 4 else h - 2, 0.5f, colour, 4)
        if (noise) OpnCartScreen.noise(p, x, if (tone) y + h - 2 else y + 2, w, if (tone) 2 else h - 4, 1, colour)
    }
}
