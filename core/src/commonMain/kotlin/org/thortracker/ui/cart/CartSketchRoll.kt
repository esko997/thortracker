package org.thortracker.ui.cart

import org.thortracker.editor.EditorSession.Companion.hex1
import org.thortracker.model.Phrase
import org.thortracker.model.PhraseSettings
import org.thortracker.model.Scale
import org.thortracker.system.SoundSystem

/**
 * The phrase as a piano roll: a column for each row, pitch upwards, a little keyboard down the left edge. A note is
 * a block that starts bright where it is struck and runs on dimmer until the next one, because a row without a note
 * lets the last one sound on. The lanes of the Sketch key's own notes are lighter, its root's lightest, so a note off
 * the key (a phrase taken from copied cells may have some) sits on a dark lane and has its name in fog. Under the
 * picture stand the note names and, where there is room, the row numbers.
 *
 * As many pixel rows go to a semitone as the phrase's range allows, and the range is centred, so a narrow phrase is
 * drawn large and a wide one whole. A phrase wider than the picture has rows (possible only from copied cells) is
 * squeezed to fit and loses its lanes.
 *
 * The picture is prepared when the phrase, the key or the room changes ([prepare]); drawing it builds nothing.
 */
internal class CartSketchRoll {
    private var phrase: Phrase? = null
    private var scale: Scale? = null
    private var system: SoundSystem? = null
    private var rows = -1
    private var colW = -1

    /** Per row: the note struck there (-1 for none), its name, and whether it belongs to the key. */
    private val note = IntArray(PhraseSettings.MAX_LENGTH)
    private val name = Array(PhraseSettings.MAX_LENGTH) { "" }
    private val inKey = BooleanArray(PhraseSettings.MAX_LENGTH)

    /** Per row: the note sounding there, struck on it or before it; -1 before the first note. */
    private val sounds = IntArray(PhraseSettings.MAX_LENGTH)
    private var length = 0

    /** Pixel rows a semitone; 0 when the phrase is squeezed. [low] is the note of the bottom lane, of [lanes]. */
    private var semi = 1
    private var low = 0
    private var lanes = 0
    private var lowest = 0
    private var span = 1

    /** The note sounding on [row] of the phrase, or -1. */
    fun sounding(row: Int): Int = if (row in 0 until length) sounds[row] else -1

    /** True where a note is struck on [row]. */
    fun struck(row: Int): Boolean = row in 0 until length && note[row] >= 0

    fun prepare(phrase: Phrase, scale: Scale, system: SoundSystem, lay: CartSketchLayout) {
        if (phrase === this.phrase && scale == this.scale && system === this.system && lay.pitchRows == rows && lay.colW == colW) return
        this.phrase = phrase
        this.scale = scale
        this.system = system
        rows = lay.pitchRows
        colW = lay.colW
        length = minOf(phrase.length, PhraseSettings.MAX_LENGTH)
        var lo = Int.MAX_VALUE
        var hi = Int.MIN_VALUE
        var last = -1
        for (i in 0 until length) {
            val n = phrase.steps[i] ?: -1
            note[i] = n
            if (n >= 0) {
                last = n
                if (n < lo) lo = n
                if (n > hi) hi = n
                inKey[i] = scale.contains(n)
                name[i] = fitted(system.noteName(n), colW - 2)
            } else name[i] = ""
            sounds[i] = last
        }
        if (lo > hi) { lo = 0; hi = 0 }
        lowest = lo
        span = hi - lo + 1
        // A lane of margin above and below when that costs no pixel rows a semitone.
        semi = minOf(rows / span, if (rows >= TALL) SEMI_MOST else SEMI_SMALL)
        if (semi > 0) {
            lanes = rows / semi
            low = (lo - (lanes - span) / 2).coerceAtLeast(0)
        } else {
            lanes = 0
            low = lo
        }
    }

    /** A note's name as it fits a column: whole, without its dash, or its letter and sharp. */
    private fun fitted(full: String, room: Int): String {
        if (CartFont.width(full) <= room) return full
        val tight = full.replace("-", "")
        if (CartFont.width(tight) <= room) return tight
        val letters = tight.trimEnd { it.isDigit() }
        return if (CartFont.width(letters) <= room) letters else ""
    }

    /** The top pixel row of [n]'s lane or block. */
    private fun rowOf(lay: CartSketchLayout, n: Int): Int =
        if (semi > 0) lay.pitchTop + rows - (n - low + 1) * semi
        else lay.pitchTop + (rows - BLOCK_LEAST) - (n - lowest) * (rows - BLOCK_LEAST) / (span - 1).coerceAtLeast(1)

    /**
     * Draws the roll inside its frame. [colour] is the preview channel's. [playing] is the row the loop is on (-1 when
     * it is not looping or the tier shows no motion), [hop] lifts the note struck there a pixel, [fresh] whitens every
     * note for the moment after the phrase changed.
     */
    fun draw(p: Px, lay: CartSketchLayout, colour: Int, playing: Int, hop: Boolean, fresh: Boolean) {
        val scale = scale ?: return
        val left = lay.colsLeft
        val top = lay.pitchTop
        val right = p.w - CartSketchLayout.EDGE - 2
        val keysLeft = CartSketchLayout.EDGE + 2

        // the lanes, and the keyboard that names them: ivory all the way down, the black keys lying short across it
        p.rect(keysLeft, top, right - keysLeft, rows, Cart.NIGHT)
        if (semi > 0) {
            p.rect(keysLeft, top + rows - lanes * semi, KEYS, lanes * semi, CartKeyboardPainter.IVORY_SHADE)
            for (i in 0 until lanes) {
                val n = low + i
                val y = top + rows - (i + 1) * semi
                val degree = (n - scale.root).mod(12)
                val kind = if (!scale.kind.hasInterval(degree)) 0 else if (degree == 0 && !scale.isChromatic) 2 else 1
                if (kind > 0) p.rect(left, y, right - left, semi, LANES[kind])
                // The column the loop is on is a shade lighter, lane by lane.
                if (playing in 0 until length) p.rect(left + playing * lay.colW, y, lay.colW, semi, HERE[kind])
                if (BLACK[n % 12]) p.rect(keysLeft, y, BLACK_KEY, semi, Cart.INK)
                // Where two white keys meet with no black one between (E and F, B and C) a line parts them.
                else if (semi >= 2 && !BLACK[(n + 11) % 12]) p.rect(keysLeft, y + semi - 1, KEYS, 1, CartKeyboardPainter.IVORY_LIP)
            }
        } else {
            p.rect(keysLeft, top, KEYS, rows, Cart.DEEP)
        }
        p.rect(left - 1, top, 1, rows, Cart.INK)

        // every fourth row begins a beat
        var beat = 4
        while (beat < length) {
            p.rect(left + beat * lay.colW, top, 1, rows, BEAT)
            beat += 4
        }
        if (semi == 0 && playing in 0 until length) p.rect(left + playing * lay.colW, top, lay.colW, rows, HERE[0])

        // the notes: bright where struck, dimmer while they sound on
        val block = maxOf(semi, BLOCK_LEAST)
        val tail = Cart.mix(colour, Cart.NIGHT, 0.55f)
        val shine = Cart.mix(colour, Cart.WHITE, 0.45f)
        var i = 0
        while (i < length) {
            val n = note[i]
            if (n < 0) { i++; continue }
            var end = i + 1
            while (end < length && note[end] < 0) end++
            val x = left + i * lay.colW
            val lifted = hop && playing == i
            val y = rowOf(lay, n) - (if (semi == 1) 1 else 0) - (if (lifted) 1 else 0)
            val head = minOf(lay.colW - 1, HEAD)
            val lit = playing in i until end
            p.rect(x + head, y, (end - i) * lay.colW - head - 1, block, if (fresh) Cart.WHITE else if (lit) colour else tail)
            p.rect(x, y, head, block, if (fresh || playing == i) Cart.WHITE else colour)
            if (!fresh && playing != i && block >= 2) p.rect(x, y, head, 1, shine)
            i = end
        }
        if (playing in 0 until length) p.rect(left + playing * lay.colW, top, 1, rows, Cart.GOLD)

        // the note names, and under them the row numbers
        for (r in 0 until length) {
            val cx = left + r * lay.colW
            val here = r == playing
            if (note[r] >= 0) {
                val text = name[r]
                p.text(text, cx + (lay.colW - p.textWidth(text)) / 2, lay.namesY, if (fresh || here) Cart.WHITE else if (inKey[r]) Cart.BONE else Cart.FOG)
            }
            if (lay.ruler) {
                p.text(hex1(r), cx + (lay.colW - 5) / 2, lay.rulerY, if (here) Cart.GOLD else if (r % 4 == 0) Cart.FOG else Cart.SLATE)
            } else if (note[r] < 0) {
                // Without a ruler line the rows that strike no note carry their numbers where a name would stand.
                p.text(hex1(r), cx + (lay.colW - 5) / 2, lay.namesY, if (here) Cart.GOLD else Cart.SLATE)
            }
        }
    }

    companion object {
        /**
         * The most pixel rows a semitone is given, in a picture of at least [TALL] rows and in a shorter one, and the
         * least a note's block is tall. Rows beyond that show more of the register above and below the phrase.
         */
        const val SEMI_MOST = 4
        const val SEMI_SMALL = 3
        const val TALL = 60
        const val BLOCK_LEAST = 2

        /** The bright start of a note, in pixels. */
        const val HEAD = 5

        /** A lane's colour: a note off the key, one of the key's own, its root; and the same under the playhead. */
        private val LANES_BY_THEME = Cart.themeTable { intArrayOf(Cart.NIGHT, Cart.BAND, Cart.BAR) }
        private val HERE_BY_THEME = Cart.themeTable {
            val l = intArrayOf(Cart.NIGHT, Cart.BAND, Cart.BAR)
            IntArray(3) { Cart.mix(l[it], Cart.FOG, 0.18f) }
        }
        val LANES: IntArray get() = LANES_BY_THEME[Cart.themeIndex]
        val HERE: IntArray get() = HERE_BY_THEME[Cart.themeIndex]
        val BEAT: Int get() = Cart.DUSK

        /** The little keyboard is this wide, a black key on it this long. */
        const val KEYS = CartSketchLayout.GUTTER - 1
        const val BLACK_KEY = 4

        /** Pitch classes on black piano keys, C = 0. */
        val BLACK = booleanArrayOf(false, true, false, true, false, false, true, false, true, false, true, false)
    }
}
