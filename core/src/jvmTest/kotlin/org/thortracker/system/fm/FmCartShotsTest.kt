package org.thortracker.system.fm

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.thortracker.editor.PaneZoom
import org.thortracker.system.opm.OpmCartScreen
import org.thortracker.system.opm.OpmCurated
import org.thortracker.system.opm.OpmInstrument
import org.thortracker.ui.RasterSurface
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.Px
import java.io.File

/**
 * Draws every part of the FM kit ([FmCart]) in every state into PNG sheets, without any chip's editor around them:
 * the algorithm diagram at its three box sizes with every OPN algorithm and the OPL3's chains, the register grid,
 * the envelope sketch with every SSG-EG shape, the sweep graph, the waveforms and the small parts, in the YM2151's
 * home colours and in a second palette that colours by operator. Opt-in like the other shots tests: it runs only
 * when the environment variable `UI_SHOTS` is `1`. Files go to `build/ui-shots` or to the folder `UI_SHOTS_DIR`.
 */
class FmCartShotsTest {
    private val x68k = OpmCartScreen.PALETTE

    /** A second palette, one signal colour for each operator whatever its role: the rulebook mockup's PC-98 screen. */
    private val signal = intArrayOf(0xFF3FE9E9.toInt(), 0xFFF2E94A.toInt(), 0xFFF25AD6.toInt(), 0xFF59E36A.toInt()).let {
        FmCartPalette(0xFF05050C.toInt(), 0xFF3A3A55.toInt(), 0xFF7C7CA6.toInt(), 0xFFF4F4F4.toInt(), it, it)
    }

    private fun sheet(name: String, w: Int, h: Int, draw: (Px) -> Unit) {
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile
        val surface = RasterSurface(w * 3, h * 3)
        val p = Px(surface).also { it.begin(w * 3, h * 3, PaneZoom.NORMAL, full = true, nowMs = 0) }
        assertTrue("sheet canvas is ${p.w}x${p.h}", p.w == w && p.h == h)
        p.rect(0, 0, p.w, p.h, Cart.NIGHT)
        draw(p)
        p.end()
        println("ui-shot ${surface.writePng(File(dir, "opmcart-kit-$name.png")).path}")
    }

    private fun opn(algorithm: Int): FmRouting =
        FmRouting.opn(algorithm, OpmCurated.ALGORITHMS[algorithm].edges) { OpmInstrument.carriers(algorithm) shr it and 1 != 0 }

    private fun voice(routing: FmRouting, feedback: Int = 3): FmCartVoice = FmCartVoice().also { v ->
        for (i in 0 until 4) { v.off[i] = true; v.tag[i] = "OFF" }
        for (n in routing.nodes) {
            v.off[n.op] = false
            v.carrier[n.op] = n.carrier
            v.tag[n.op] = if (n.carrier) "CAR" else "MOD"
            v.level[n.op] = intArrayOf(86, 122, 60, 110)[n.op]
            v.label[n.op] = arrayOf("×2(+1)", "×1", "×3·1.41", "×15")[n.op]
            v.brief[n.op] = arrayOf("×2", "×1", "×3", "×15")[n.op]
        }
        v.feedback = feedback
    }

    private fun head(p: Px, text: String, x: Int, y: Int) = p.text(text, x, y, Cart.FOG)

    /** Every diagram on the sheet must have fitted the box the sheet gave it. */
    private fun drawn(tier: Int) = assertTrue("a diagram on the sheet did not fit its box", tier >= 0)

    private fun glass(p: Px, x: Int, y: Int, w: Int, h: Int, pal: FmCartPalette) = p.frame(x, y, w, h, pal.glass, Cart.FOG)

    @Test
    fun rendersTheKit() {
        assumeTrue("Set UI_SHOTS=1 to render UI screenshots", System.getenv("UI_SHOTS") == "1")
        System.setProperty("java.awt.headless", "true")
        diagrams()
        grid()
        envelopes()
        sweeps()
    }

    private fun diagrams() = sheet("diagram", 426, 650) { p ->
        head(p, "ALGORITHM DIAGRAM, SMALL BOXES: THE EIGHT OPN ALGORITHMS, FEEDBACK 0 TO 7", 6, 5)
        for (a in 0..7) {
            val x = 6 + (a % 3) * 139
            val y = 16 + (a / 3) * 78
            glass(p, x, y, 137, 76, x68k)
            val r = opn(a)
            p.text("ALG $a", x + 4, y + 4, x68k.text)
            drawn(FmCart.diagram(p, x + 1, y + 11, 135, 64, x68k, r, voice(r, a), columns = 4, rows = 4))
        }
        head(p, "FOCUSED, HELD, GLOWING 1 TO 4, GLOWING AND LIFTED", 6, 252)
        for (k in 0..3) {
            val x = 6 + k * 104
            glass(p, x, 263, 102, 52, x68k)
            val r = opn(4)
            val v = voice(r)
            if (k >= 2) for (i in 0..3) v.glow[i] = if (k == 2) i + 1 else 4 - i
            if (k == 3) v.hop = 1
            drawn(FmCart.diagram(p, x + 3, 266, 96, 46, x68k, r, v, focus = if (k < 2) 2 else -1, held = k == 1))
        }
        head(p, "MEDIUM BOXES ADD THE WAVEFORM AND THE FEEDBACK AMOUNT; LARGE BOXES THE RATIO", 6, 320)
        for (k in 0..1) {
            val a = if (k == 0) 2 else 5
            val x = 6 + k * 208
            glass(p, x, 331, 206, 102, x68k)
            val r = opn(a)
            val v = voice(r, 6)
            if (k == 1) { v.wave[3] = FmCart.NOISE; v.tag[3] = "NOISE" }
            drawn(FmCart.diagram(p, x + 3, 334, 200, 96, x68k, r, v, focus = if (k == 1) 3 else -1, columns = 4, rows = 4))
        }
        glass(p, 6, 437, 270, 140, x68k)
        opn(3).let { r -> drawn(FmCart.diagram(p, 9, 440, 264, 134, x68k, r, voice(r, 5), focus = 1)) }
        glass(p, 280, 437, 140, 140, signal)
        opn(7).let { r -> drawn(FmCart.diagram(p, 283, 440, 134, 134, signal, r, voice(r, 2))) }
        head(p, "CHAINS (OPL3) WITH ITS WAVEFORMS, IN A PALETTE BY OPERATOR", 6, 582)
        val chains = listOf(listOf(listOf(0, 1)), listOf(listOf(0, 1, 2, 3)), listOf(listOf(0, 1), listOf(2, 3)), listOf(listOf(0), listOf(1, 2, 3)))
        for ((k, c) in chains.withIndex()) {
            val x = intArrayOf(6, 86, 220, 304)[k]
            val w = intArrayOf(76, 130, 80, 116)[k]
            glass(p, x, 593, w, 50, signal)
            val r = FmRouting.chains(c)
            val v = voice(r, 4)
            for (i in 0..3) v.wave[i] = i * 2 + 1
            drawn(FmCart.diagram(p, x + 2, 595, w - 4, 46, signal, r, v, focus = if (k == 2) 3 else -1, columns = r.columns, rows = 2))
        }
    }

    private fun grid() = sheet("grid", 426, 300) { p ->
        head(p, "REGISTER GRID: STRIPES, VALUE BARS, THE CURSOR, A HELD EDIT, A CHANGED VALUE", 6, 5)
        val labels = arrayOf("DT1", "MUL", "TL", "KS", "AR", "AM")
        val cells = arrayOf(arrayOf("3", "0", "7", "3"), arrayOf("1", "1", "2", "F"), arrayOf("1C", "06", "24", "7F"), arrayOf("0", "1", "2", "3"),
            arrayOf("1F", "1F", "1C", "0A"), arrayOf("·", "ON", "·", "ON"))
        val fills = arrayOf(intArrayOf(43, 0, 100, 43), intArrayOf(7, 7, 13, 100), intArrayOf(78, 95, 72, 0), intArrayOf(0, 33, 66, 100),
            intArrayOf(100, 100, 90, 32), intArrayOf(0, 100, 0, 100))
        for (k in 0..2) {
            val r = if (k == 2) FmRouting.chains(listOf(listOf(0, 1))) else opn(if (k == 0) 4 else 5)
            val v = voice(r)
            val cw = intArrayOf(36, 44, 30)[k]
            val x = intArrayOf(6, 184, 6)[k]
            val y = if (k == 2) 92 else 16
            val pal = if (k == 1) signal else x68k
            FmCart.gridHeader(p, x, y, 26, cw, pal, v, 4, if (k == 1) "REG" else "")
            for (row in labels.indices) {
                val focus = if (k == 0 && row == 2) 0 else if (k == 1 && row == 4) 3 else -1
                FmCart.gridRow(p, x, y + 9 + row * 9, 26, cw, 9, pal, v, 4, labels[row], cells[row], fills[row], row % 2 == 0, focus, k == 1, if (k == 0 && row == 3) 4 else 0)
            }
            if (k == 0) FmCart.gridCursor(p, x, y + 9 + 2 * 9, 26, cw, 9, 0, false)
            if (k == 1) FmCart.gridCursor(p, x, y + 9 + 4 * 9, 26, cw, 9, 3, true)
        }
        head(p, "BY ROLE; BY OPERATOR, HELD; TWO OPERATORS; TALLER AND WIDER, WITH NOTES", 6, 80)
        val r = opn(4)
        val v = voice(r)
        val notes = arrayOf(arrayOf("+3", "", "−3", "+3"), arrayOf("×1", "×1", "×2", "×15"), arrayOf("21.0DB", "4.5DB", "27.0DB", "95.3DB"))
        FmCart.gridHeader(p, 162, 92, 26, 58, x68k, v, 4)
        for (row in 0..2) FmCart.gridRow(p, 162, 101 + row * 13, 26, 58, 13, x68k, v, 4, labels[row], cells[row], fills[row], row % 2 == 0, if (row == 1) 2 else -1, notes = notes[row])
        FmCart.gridCursor(p, 162, 101 + 13, 26, 58, 13, 2, false)

        head(p, "PAGE TABS: AT REST, FOCUSED, HELD", 6, 170)
        val tabs = arrayOf("SOUND", "EXPERT", "DRUM")
        FmCart.tabs(p, 6, 181, 130, tabs, 0, false, false)
        FmCart.tabs(p, 146, 181, 130, tabs, 1, true, false)
        FmCart.tabs(p, 286, 181, 130, tabs, 2, true, true)
        head(p, "METERS: A LEVEL, FULL, ZERO, TWO-SIDED, CHANGED, NOT LIVE; PIPS", 6, 200)
        FmCart.meter(p, 6, 211, 50, 0, 127, 99, Cart.lane(0))
        FmCart.meter(p, 64, 211, 50, 0, 31, 31, Cart.lane(0))
        FmCart.meter(p, 122, 211, 50, 0, 15, 0, Cart.lane(0))
        FmCart.meter(p, 180, 211, 50, -96, 96, -24, Cart.lane(1))
        FmCart.meter(p, 238, 211, 50, -96, 96, 36, Cart.lane(1), flash = true)
        FmCart.meter(p, 296, 211, 50, 0, 127, 64, Cart.lane(0), live = false)
        FmCart.pips(p, 354, 211, 8, 4)
        FmCart.pips(p, 354, 221, 8, 6, flash = true)
        head(p, "OPERATOR HEADS AND RATIOS, WIDE AND NARROW; THE LONGEST WORDING THAT FITS", 6, 232)
        for (op in 0..3) {
            FmCart.opHead(p, 6 + op * 60, 243, 56, x68k, v, op, op == 1)
            FmCart.opLabel(p, 6 + op * 60, 252, 56, v, op, x68k.text)
            FmCart.opHead(p, 250 + op * 30, 243, 26, x68k, v, op)
            FmCart.opLabel(p, 250 + op * 30, 252, 26, v, op, x68k.text)
        }
        val options = arrayOf("ALG 4 TWO PAIRS (1→2)+(3→4)", "ALG 4 TWO PAIRS", "ALG 4")
        p.rect(6, 266, 170, 9, Cart.DUSK); FmCart.options(p, options, 6, 267, 170, Cart.BONE)
        p.rect(184, 266, 100, 9, Cart.DUSK); FmCart.options(p, options, 184, 267, 100, Cart.BONE)
        p.rect(292, 266, 40, 9, Cart.DUSK); FmCart.options(p, options, 292, 267, 40, Cart.BONE)
        head(p, "WAVEFORMS 0 TO 7 AND NOISE", 6, 280)
        for (wv in 0..8) {
            p.rect(170 + wv * 28, 278, 24, 13, x68k.glass)
            FmCart.wave(p, 172 + wv * 28, 280, 20, 9, if (wv == 8) FmCart.NOISE else wv, if (wv % 2 == 0) x68k.op(0, false) else x68k.op(0, true))
        }
    }

    private fun sketchOf(title: String, a: Float, d: Float, sus: Float, hold: Float, r: Float, tone: Float? = null, end: Float = sus, ssg: Int = -1, floor: Float = 96f) =
        FmEnvelopeSketch(title, a, d, sus, hold, r, tone, floor, end, ssg)

    private fun envelopes() = sheet("envelope", 426, 526) { p ->
        head(p, "ENVELOPE SKETCH: HELD, KEEPS FADING WITH TONE DECAY, PERCUSSIVE, SLOW ATTACK", 6, 5)
        val four = listOf(
            sketchOf("held", 0f, 400f, 6f, 500f, 524f),
            sketchOf("fading", 3f, 1600f, 18f, 500f, 900f, tone = 2500f, end = 40f),
            sketchOf("percussive", 0f, 300f, 96f, 0f, 60f),
            sketchOf("slow", 900f, 2000f, 3f, 500f, 3000f, tone = 9000f),
        )
        val titles = arrayOf(arrayOf("HELD AT −6 DB UNTIL OFF", "HELD −6 DB"), arrayOf("TO −18 DB, KEEPS FADING", "FADING"), arrayOf("PERCUSSIVE: NO HOLD", "PERCUSSIVE"), arrayOf("SLOW ATTACK"))
        for ((k, s) in four.withIndex()) {
            val x = 6 + k * 104
            glass(p, x, 16, 102, 74, x68k)
            FmCartEnvelope().also { it.set(s) }.sketch(p, x + 5, 20, 92, 66, x68k, x68k.op(0, true), x68k.fill(0, true), x68k.op(0, false), titles[k])
        }
        head(p, "SHORT, AND WIDE ENOUGH FOR ALL THREE TIMES (THE SMALLEST CANVAS'S COLUMN)", 6, 470)
        for ((k, s) in listOf(four[1], four[2]).withIndex()) {
            val x = 6 + k * 152
            glass(p, x, 481, 150, 40, x68k)
            FmCartEnvelope().also { it.set(s) }.sketch(p, x + 5, 485, 140, 32, x68k, x68k.op(0, true), x68k.fill(0, true), x68k.op(0, false), titles[k + 1])
        }
        head(p, "WIDE, WITH THE SOUND PLAYING 300 MS IN; TINY, WITHOUT ITS LETTERING", 6, 95)
        glass(p, 6, 106, 250, 110, x68k)
        FmCartEnvelope().also { it.set(four[1]) }.sketch(p, 12, 111, 238, 100, x68k, x68k.op(0, true), x68k.fill(0, true), x68k.op(0, false),
            arrayOf("ENVELOPE · DECAYS TO −18 DB, KEEPS FADING WHILE HELD", "DECAYS TO −18 DB, KEEPS FADING"), playMs = 300)
        glass(p, 262, 106, 76, 38, x68k)
        FmCartEnvelope().also { it.set(four[0]) }.sketch(p, 267, 110, 66, 30, x68k, x68k.op(0, true), x68k.fill(0, true))
        glass(p, 344, 106, 76, 38, signal)
        FmCartEnvelope().also { it.set(four[3]) }.sketch(p, 349, 110, 66, 30, signal, signal.op(2, true), signal.fill(2, true))
        head(p, "OPERATOR TILES: THE BARE PLOT, LOWERED BY EACH OPERATOR'S OWN LEVEL", 6, 221)
        glass(p, 6, 232, 198, 80, x68k)
        val r = opn(4)
        val v = voice(r)
        for (op in 0..3) {
            val x = 12 + op * 48
            FmCart.opHead(p, x, 237, 44, x68k, v, op, op == 2)
            FmCart.opLabel(p, x, 246, 44, v, op, x68k.text)
            FmCartEnvelope().also { it.set(four[op]) }.plot(p, x, 256, 44, 51, x68k, x68k.op(op, v.carrier[op]), x68k.fill(op, v.carrier[op]),
                offsetDb = (127 - v.level[op]) * 0.75f, guides = false, playMs = if (op == 1) 200 else -1)
        }
        glass(p, 222, 232, 198, 80, signal)
        for (op in 0..3) {
            val x = 228 + op * 48
            FmCart.opHead(p, x, 237, 44, signal, v, op)
            FmCart.opLabel(p, x, 246, 44, v, op, signal.text)
            FmCartEnvelope().also { it.set(four[3 - op]) }.plot(p, x, 256, 44, 51, signal, signal.op(op, v.carrier[op]), signal.fill(op, v.carrier[op]),
                offsetDb = (127 - v.level[op]) * 0.75f, guides = false)
        }
        head(p, "SSG-EG SHAPES 8 TO 15 (YM2612, YM2203, YM2608): FROM THE ATTACK'S END TO OFF", 6, 317)
        for (mode in 8..15) {
            val x = 6 + ((mode - 8) % 4) * 104
            val y = 328 + ((mode - 8) / 4) * 70
            glass(p, x, y, 102, 66, x68k)
            FmCartEnvelope().also { it.set(sketchOf("ssg", 4f, 600f, 12f, 500f, 300f, ssg = mode, floor = 48f)) }
                .sketch(p, x + 5, y + 4, 92, 58, x68k, x68k.op(0, true), x68k.fill(0, true), 0, arrayOf("SSG-EG ${mode.toString(16).uppercase()}"))
        }
    }

    private fun sweeps() = sheet("sweep", 426, 284) { p ->
        head(p, "SWEEP GRAPH: NONE, A DROP TO THE NOTE, A RISE PAST IT, TOO SLOW TO ARRIVE", 6, 5)
        val cases = listOf(listOf(0, 0, 0, 0), listOf(24, 0, 64, 1), listOf(-12, 7, 48, 1), listOf(36, -12, 20, 1))
        val titles = arrayOf(arrayOf("NO PITCH SWEEP"), arrayOf("C-6 TO C-4 IN 100 MS", "C-6 TO C-4"), arrayOf("C-3 TO G-4 IN 106 MS", "C-3 TO G-4"), arrayOf("C-7 TOWARD C-3", "TOWARD C-3"))
        for ((k, c) in cases.withIndex()) {
            val x = 6 + k * 104
            glass(p, x, 16, 102, 80, x68k)
            FmCartSweep().also { it.set(c[0], c[1], c[2], c[3] == 1, 30) }.graph(p, x + 5, 20, 92, 72, x68k, x68k.op(0, true), titles[k])
        }
        head(p, "LARGE (A THICKER LINE), AND THE BARE PLOT FOR A SMALL STRIP", 6, 101)
        glass(p, 6, 112, 250, 120, signal)
        FmCartSweep().also { it.set(24, -5, 40, true, 30) }.graph(p, 12, 117, 238, 110, signal, signal.op(1, true),
            arrayOf("PITCH FROM C-6 TO G-3 IN 242 MS (NOTE C-4)"))
        for ((k, c) in cases.withIndex()) {
            glass(p, 262, 112 + k * 30, 158, 28, x68k)
            p.text("PITCH", 267, 122 + k * 30, x68k.quiet)
            FmCartSweep().also { it.set(c[0], c[1], c[2], c[3] == 1, 30) }.plot(p, 302, 117 + k * 30, 112, 18, x68k, x68k.text)
        }
        head(p, "USAGE WORDING FOR THE HEADER, LONGEST FIRST", 6, 238)
        val song = org.thortracker.system.opm.OpmSystem.demo()
        val usage = FmCartUsage(64)
        var y = 249
        for ((slot, lead) in listOf(1 to "FM · ", 8 to "FM + NOISE (FM 8) · ", 64 to "")) {
            var x = 6
            for (text in usage.detail(song, slot, lead)) { p.text(text, x, y, Cart.BONE); x += p.textWidth(text) + 12 }
            y += 10
        }
    }
}
