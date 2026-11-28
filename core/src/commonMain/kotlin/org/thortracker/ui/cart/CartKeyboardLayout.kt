package org.thortracker.ui.cart

import kotlin.math.roundToInt
import org.thortracker.editor.ViewController

/**
 * Where everything in the Cartridge Keyboard view sits, in canvas pixels. From the top: the header, the strip of
 * five settings, the roll (only where the keys would otherwise grow needlessly long) and the keyboard.
 *
 * The keys always take the whole width, because a key's width is what a finger needs: fifteen white keys of one
 * whole-pixel width, each with its ink line on the left, and the few pixels that do not divide become the cheek
 * blocks at the two ends. A key is as long as the pane allows up to [LONGEST] times its width; any rows beyond that
 * go to the roll, which shows the rows above the write position with each note over the key that plays it.
 */
internal class CartKeyboardLayout {
    var width = 0
        private set
    var bottom = 0
        private set

    /** The five settings: left edge and width of each cell. */
    val cellX = IntArray(CELLS)
    val cellW = IntArray(CELLS)

    /** The roll's frame; [rollRows] is 0 when there is no roll. The last row is the write position. */
    var rollTop = 0
        private set
    var rollRows = 0
        private set
    val rollHeight: Int get() = if (rollRows == 0) 0 else rollRows * ROLL_ROW + 4

    /** The keyboard's frame. */
    var frameTop = 0
        private set
    val frameHeight: Int get() = bottom - GAP - frameTop

    /** The ink line of the first white key; every white key is [white] wide including its line. */
    var keysLeft = 0
        private set
    var white = 0
        private set
    val keysRight: Int get() = keysLeft + WHITE_KEYS * white + 1

    /** A black key reaches [blackHalf] pixels either side of the line between two white keys. */
    var blackHalf = 0
        private set
    var keysTop = 0
        private set
    var keysBottom = 0
        private set
    var blackBottom = 0
        private set

    fun layout(width: Int, bottom: Int) {
        if (width == this.width && bottom == this.bottom) return
        this.width = width
        this.bottom = bottom

        val room = width - 2 * EDGE - (CELLS - 1) * CELL_GAP
        var x = EDGE
        var used = 0
        for (i in 0 until CELLS) { cellW[i] = (room * WEIGHTS[i] / WEIGHT_TOTAL).coerceAtLeast(1); used += cellW[i] }
        cellW[SOUND] += (room - used).coerceAtLeast(0) // the pixels that do not divide go to the longest value
        for (i in 0 until CELLS) { cellX[i] = x; x += cellW[i] + CELL_GAP }

        white = ((width - 2 * EDGE - 4 - 1) / WHITE_KEYS).coerceAtLeast(2)
        keysLeft = (width - (WHITE_KEYS * white + 1)) / 2
        blackHalf = (white * 0.32f).roundToInt()
        keysBottom = bottom - GAP - 2

        val top = STRIP_TOP + STRIP_HEIGHT + GAP
        val longest = keysBottom - (top + 2 + FELT)
        val spare = longest - LONGEST * white
        rollRows = ((spare - GAP - 4) / ROLL_ROW).coerceIn(0, ROLL_MOST)
        if (rollRows < ROLL_LEAST) rollRows = 0
        rollTop = top
        frameTop = if (rollRows == 0) top else top + rollHeight + GAP
        keysTop = frameTop + 2 + FELT
        blackBottom = keysTop + ((keysBottom - keysTop) * 0.6f).roundToInt()
    }

    /** Left edge and width of [key]'s face: a white key without its ink line, a black key whole. */
    fun keyX(key: Int): Int = if (BLACK[key]) keysLeft + WHITE_INDEX[key] * white - blackHalf else keysLeft + WHITE_INDEX[key] * white + 1
    fun keyW(key: Int): Int = if (BLACK[key]) 2 * blackHalf + 1 else white - 1
    fun keyBottom(key: Int): Int = if (BLACK[key]) blackBottom else keysBottom

    /** The key under a canvas pixel, black keys first as they lie on top; -1 outside the keys. */
    fun keyAt(x: Int, y: Int): Int {
        if (y < keysTop || y >= keysBottom || x < keysLeft || x >= keysRight) return -1
        if (y < blackBottom) {
            for (k in 0 until ViewController.KEYS) if (BLACK[k]) {
                val bx = keyX(k)
                if (x >= bx && x < bx + keyW(k)) return k
            }
        }
        val index = ((x - keysLeft) / white).coerceIn(0, WHITE_KEYS - 1)
        return WHITE_KEY[index]
    }

    companion object {
        const val CELLS = 5
        const val MODE = 0
        const val CHANNEL = 1
        const val SOUND = 2
        const val OCTAVE = 3
        const val STEP = 4

        const val EDGE = 3
        const val GAP = 3
        const val CELL_GAP = 2
        const val STRIP_TOP = 21
        const val STRIP_HEIGHT = 26

        /** Rows of felt between the frame and the keys: two in the mode's colour and a line of shadow. */
        const val FELT = 3

        /** A white key is at most this many times as long as it is wide before rows go to the roll. */
        const val LONGEST = 7
        const val ROLL_ROW = 9
        const val ROLL_LEAST = 3
        const val ROLL_MOST = 12

        const val WHITE_KEYS = 15

        /** The original view's cell widths: mode, channel, sound, octave, step. */
        private val WEIGHTS = intArrayOf(13, 12, 19, 7, 7)
        private const val WEIGHT_TOTAL = 58

        val BLACK = BooleanArray(ViewController.KEYS) { when (it % 12) { 1, 3, 6, 8, 10 -> true; else -> false } }

        /** For a white key its place among the white keys; for a black key the white key whose ink line it sits on. */
        val WHITE_INDEX = IntArray(ViewController.KEYS).also { index ->
            var n = 0
            for (k in index.indices) { index[k] = n; if (!BLACK[k]) n++ }
        }
        val WHITE_KEY = IntArray(WHITE_KEYS).also { keys ->
            var n = 0
            for (k in 0 until ViewController.KEYS) if (!BLACK[k]) keys[n++] = k
        }
    }
}
