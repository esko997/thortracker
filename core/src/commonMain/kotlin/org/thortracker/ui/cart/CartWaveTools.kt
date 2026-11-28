package org.thortracker.ui.cart

import kotlin.math.abs
import kotlin.math.roundToInt
import org.thortracker.editor.EditorSession
import org.thortracker.editor.GestureToken
import org.thortracker.ui.Motion
import org.thortracker.ui.PaneView

/** Small pictures of a wave table in any colour: slot thumbnails and the faces of shape chips. */
internal object CartWaveArt {
    /** One cycle of [samples], whose levels run from [low] to [high], as a line [h] rows tall. */
    fun line(p: Px, x: Int, y: Int, w: Int, h: Int, samples: List<Int>?, low: Int, high: Int, color: Int) {
        if (samples == null || samples.isEmpty() || w <= 0) return
        val span = (high - low).coerceAtLeast(1)
        var previous = -1
        for (c in 0 until w) {
            val s = samples[(c * samples.size / w).coerceAtMost(samples.size - 1)].coerceIn(low, high)
            val yy = y + (h - 1) - (s - low) * (h - 1) / span
            if (previous < 0 || previous == yy) p.rect(x + c, yy, 1, 1, color)
            else p.rect(x + c, minOf(previous, yy), 1, abs(previous - yy) + 1, color)
            previous = yy
        }
    }
}

/**
 * The tools of a Wave screen in one row as wide as the display under it: chips in groups, each a picture of the
 * shape it makes or a word. It is the Game Boy Wave screen's row with the tools as parameters.
 *
 * A chip is one of three kinds. A [picture] shows a wave. A [word] has its lettering in several lengths, shortest
 * first, and takes the longest the canvas has room for. A [stepper] steps through a list (the built-in shapes): it
 * shows the name of the one in use, in a chip that keeps the width of the longest name, so the row never moves
 * while the list is stepped through. [grow] says in which order chips get more room. What is left after that is
 * shared out between all the chips, and the last one ends on the display's right edge.
 *
 * [lit] chips fill with the lane colour: the wave is exactly what that tool makes. [applied] flashes a chip in the
 * Full tier. Nothing here allocates while drawing.
 */
internal class CartWaveTools(val count: Int) {
    companion object {
        /** In [grow]: every picture chip widens, up to [PICTURE_CHIP]. */
        const val PICTURES = -1

        /** In [grow]: chips [a] and [b] take their next lettering together or not at all, as a pair of arrows must. */
        fun both(a: Int, b: Int): Int = a or ((b + 1) shl 8)

        const val HEIGHT = 13
        private const val PICTURE_CHIP = 24

        /** The least any chip is wide: a finger must find it. */
        private const val LEAST_CHIP = 15
        private const val GROUP_GAP = 4
        private const val FLASH_MS = 220
        private val NONE = arrayOf("")
    }

    private val words = Array(count) { NONE }
    private val shown = arrayOfNulls<String>(count)
    private val reserve = IntArray(count)
    private val pictures = arrayOfNulls<List<Int>>(count)
    private val ends = BooleanArray(count)
    private var order = IntArray(0)
    private var low = 0
    private var high = 15

    private val variant = IntArray(count)
    private val width = IntArray(count)
    private val flash = LongArray(count) { Motion.OFF }

    /** Whether the wave is exactly what tool i makes. */
    val lit = BooleanArray(count)

    /** Chip [i] is lettered with the longest of [variants] (shortest first) that fits; [endsGroup] puts a gap after it. */
    fun word(i: Int, variants: Array<String>, endsGroup: Boolean = false) {
        words[i] = variants
        ends[i] = endsGroup
    }

    /** New lettering for word chip [i], for a word that names something that changes (the sound a tool assigns to). */
    fun letter(i: Int, variants: Array<String>) { words[i] = variants }

    /** Chip [i] is a picture of [samples], whose levels run over the range given to [range]. */
    fun picture(i: Int, samples: List<Int>, endsGroup: Boolean = false) {
        pictures[i] = samples
        ends[i] = endsGroup
    }

    fun range(low: Int, high: Int) { this.low = low; this.high = high }

    /** Chip [i] shows whatever [show] gives it, in a chip that keeps room for [longest] characters. */
    fun stepper(i: Int, longest: Int, endsGroup: Boolean = false) {
        reserve[i] = CartFont.ADVANCE * longest - 1
        ends[i] = endsGroup
    }

    fun show(i: Int, text: String) { shown[i] = text }

    /**
     * The order in which chips take more room: a chip's index moves it to its next lettering, [both] moves two, and
     * [PICTURES] widens the pictures.
     */
    fun grow(vararg steps: Int) { order = steps }

    /** Tool [i] changed something: its chip flashes. */
    fun applied(i: Int, motion: Motion) {
        if (i in 0 until count) flash[i] = motion.start()
    }

    private fun natural(p: Px, i: Int, variant: Int): Int = when {
        pictures[i] != null -> LEAST_CHIP
        reserve[i] > 0 -> reserve[i] + 6
        else -> maxOf(p.textWidth(words[i][variant]) + 6, LEAST_CHIP)
    }

    private fun flashing(p: Px, motion: Motion, i: Int): Boolean {
        val start = flash[i]
        if (start == Motion.OFF) return false
        if (p.full && motion.progress(start, FLASH_MS) < 1f) return true
        flash[i] = Motion.OFF
        return false
    }

    /**
     * Draws the row at canvas row [y] and records chip i as touch target [firstId] + i of [hits]. [focused] is the
     * chip the cursor is on (-1 for none), [held] whether Edit is held on it, and [lane] the colour lit chips take.
     */
    fun draw(p: Px, v: PaneView, hits: HitMap, firstId: Int, y: Int, focused: Int, held: Boolean, lane: Int) {
        val w = p.w - 16
        // The row at its narrowest: every chip in its shortest form, a pixel between neighbours, a gap between groups.
        var total = 0
        var groups = 1
        var pictured = 0
        for (i in 0 until count) {
            variant[i] = 0
            width[i] = natural(p, i, 0)
            total += width[i]
            if (i < count - 1) {
                total += if (ends[i]) GROUP_GAP else 1
                if (ends[i]) groups++
            }
            if (pictures[i] != null) pictured++
        }
        for (step in order) {
            if (step == PICTURES) {
                val more = if (pictured == 0) 0 else minOf(PICTURE_CHIP - LEAST_CHIP, (w - total) / pictured)
                if (more > 0) {
                    for (i in 0 until count) if (pictures[i] != null) width[i] += more
                    total += more * pictured
                }
            } else {
                val a = step and 0xFF
                val b = (step shr 8) - 1
                if (a >= count || b >= count || variant[a] + 1 >= words[a].size || (b >= 0 && variant[b] + 1 >= words[b].size)) continue
                val more = natural(p, a, variant[a] + 1) - width[a] + if (b < 0) 0 else natural(p, b, variant[b] + 1) - width[b]
                if (total + more > w) continue
                total += more
                variant[a]++
                width[a] = natural(p, a, variant[a])
                if (b >= 0) {
                    variant[b]++
                    width[b] = natural(p, b, variant[b])
                }
            }
        }
        val spare = (w - total).coerceAtLeast(0)
        val extra = spare / count
        val gap = GROUP_GAP + if (groups > 1) (spare - extra * count) / (groups - 1) else 0
        var x = 8
        var fx = 0
        var fw = 0
        for (i in 0 until count) {
            // The last chip ends on the display's right edge whatever the division left over.
            val cw = if (i == count - 1) maxOf(width[i], 8 + w - x) else width[i] + extra
            val focus = i == focused
            val flashes = flashing(p, v.motion, i)
            val on = lit[i]
            p.chip(x, y, cw, on || flashes, lane, flashes)
            val ink = when {
                on || flashes -> Cart.INK
                focus && v.controllerFocused -> if (held) Cart.WHITE else Cart.GOLD
                else -> Cart.BONE
            }
            val picture = pictures[i]
            if (picture != null) {
                val pw = minOf(cw - 6, CartWaveTable.SAMPLES)
                CartWaveArt.line(p, x + (cw - pw) / 2, y + 3, pw, 7, picture, low, high, ink)
            } else {
                val text = shown[i] ?: words[i][variant[i]]
                p.text(text, x + (cw - p.textWidth(text)) / 2, y + 3, ink)
            }
            hits.add(firstId + i, x, y - 2, cw + 1, HEIGHT + 4)
            if (focus) { fx = x; fw = cw }
            x += cw + if (ends[i]) gap else 1
        }
        // The cursor goes on last, so the chip after it cannot cut its corners off.
        if (fw > 0) {
            if (v.controllerFocused) p.cursor(fx - 1, y - 1, fw + 2, HEIGHT + 2, held)
            else p.corners(fx - 1, y - 1, fw + 2, HEIGHT + 2, Cart.FOG)
        }
    }
}

/**
 * A finger drawing on a wave table: the table is pinned when the finger goes down, a fast stroke is joined up sample
 * by sample so it leaves no gaps, and the whole stroke is one undo step. It is the stroke of the original painters
 * with the table behind a [Sheet], so every chip's Wave screen draws the same way.
 */
internal class CartWaveStroke {
    /** The tables a stroke can draw on. */
    interface Sheet {
        /** The samples of table [index], or null when it is gone. */
        fun read(index: Int): List<Int>?

        /** Replaces the samples of table [index], as one step of the stroke's undo group. */
        fun write(index: Int, samples: List<Int>)
    }

    /** Whether a finger is drawing. */
    var drawing = false
        private set

    /** The table being drawn, pinned at touch-down so nothing can redirect the stroke. */
    var index = 0
        private set

    /** The sample and level drawn last; [sample] is -1 until the stroke has drawn one. */
    var sample = -1
        private set
    var level = 0
        private set

    private var gesture: GestureToken? = null

    /** Starts a stroke on table [index] under the undo label [label]; follow it with [to] for the point touched. */
    fun begin(session: EditorSession, index: Int, label: String) {
        end(session)
        drawing = true
        this.index = index
        gesture = session.beginGesture(label)
        sample = -1
    }

    /**
     * Draws on to sample [s] at level [l]. Returns false when no stroke is in progress, which includes a stroke whose
     * undo group an Undo or Redo closed: it ends and writes nothing more.
     */
    fun to(session: EditorSession, sheet: Sheet, s: Int, l: Int): Boolean {
        if (!drawing) return false
        val open = gesture
        if (open == null || !session.isGestureOpen(open)) {
            drawing = false
            gesture = null
            return false
        }
        val w = (sheet.read(index) ?: return false).toMutableList()
        if (s !in w.indices) return false
        if (sample < 0 || sample == s) {
            w[s] = l
        } else {
            val step = if (s > sample) 1 else -1
            var i = sample
            while (true) {
                val t = (i - sample).toFloat() / (s - sample)
                w[i] = (level + (l - level) * t).roundToInt()
                if (i == s) break
                i += step
            }
        }
        sample = s
        level = l
        sheet.write(index, w)
        return true
    }

    /** Ends the stroke and closes its undo step; does nothing when none is in progress. */
    fun end(session: EditorSession) {
        if (!drawing) return
        drawing = false
        gesture?.let { session.endGesture(it) }
        gesture = null
    }
}
