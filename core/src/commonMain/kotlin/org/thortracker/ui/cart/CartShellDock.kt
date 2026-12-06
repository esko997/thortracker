package org.thortracker.ui.cart

import org.thortracker.input.Keys
import org.thortracker.ui.Motion

/**
 * The virtual controller dock in the Cartridge look: the face of a handheld drawn in pixels. The left hand's group
 * keeps its keys where the original has them (L2 ↑ L1 / ← START → / SELECT ↓) and draws the arrows as one d-pad
 * with START on its hub; the right hand's (R1 Y R2 / X R3 A / B L3) draws Y X A B as round buttons in their own
 * colours (the hint caps' colours) around the R3 stick. Shoulders are wide keys, SELECT a pill, the sticks small
 * discs. A key being held goes down a row and lights; one that latches a layer (SELECT, L2, R2, L3) turns gold while
 * it is on; in Full a key that was just pressed shows white for a moment first.
 *
 * Each key's place is the original's cell: three rows of the dock's height, each group three cells across, at most
 * the original's 216 dp wide, the gap between them in the middle. The host lays its buttons on those cells, so its
 * own pointer tracking (one finger per key, latches, bounded travel) is unchanged.
 */
class CartDockArt(motion: Motion? = null) : CartArt(motion) {
    private var pad = 2
    private var group = 0

    /** A key cell's width and a row's height, in canvas pixels; the left and right groups' first columns. */
    var cellW = 0
        private set
    var rowH = 0
        private set
    var leftX = 0
        private set
    var rightX = 0
        private set

    private val down = BooleanArray(KEYS)
    private val latched = BooleanArray(KEYS)
    private val flashes = LongArray(KEYS) { Motion.OFF }

    /** The side margin and one group's width in canvas columns (the original's 8 dp and up to 216 dp, covered). */
    fun groups(pad: Int, group: Int) {
        if (pad == this.pad && group == this.group) return
        this.pad = pad; this.group = group
        relayout()
    }

    /** The key for controller [code] is held ([down]) and, for a layer key, latched on. Returns true when that changed. */
    fun key(code: Int, down: Boolean, latched: Boolean): Boolean {
        val i = index(code)
        if (i < 0) return false
        if (down == this.down[i] && latched == this.latched[i]) return false
        if (down && !this.down[i]) flashes[i] = flash()
        this.down[i] = down
        this.latched[i] = latched
        return true
    }

    override fun layout() {
        cellW = maxOf(0, group / 3)
        rowH = maxOf(0, h / 3)
        leftX = pad
        rightX = w - pad - 3 * cellW
        places.add(GROUP_LEFT, leftX, 0, 3 * cellW, 3 * rowH, target = false)
        places.add(GROUP_RIGHT, rightX, 0, 3 * cellW, 3 * rowH, target = false)
        for (i in 0 until KEYS) places.add(i, cellX(i), cellY(i), cellW, rowH)
    }

    /** Where key [i]'s cell is, in canvas pixels. */
    fun cellX(i: Int): Int = (if (i < 8) leftX else rightX) + COLUMN[i] * cellW
    fun cellY(i: Int): Int = ROW[i] * rowH

    override fun paint(p: Px) {
        p.rect(0, 0, w, h, Cart.NIGHT)
        p.rect(0, 0, w, 1, Cart.INK)
        p.rect(0, 1, w, 1, Cart.BAR)
        if (cellW < 8 || rowH < 8) return
        dpad(p)
        for (i in 0 until KEYS) when (KIND[i]) {
            SHOULDER -> key(p, i, cellX(i) + 2, cellY(i) + 3, cellW - 4, rowH - 6)
            PILL -> {
                val pw = minOf(cellW - 6, CartFont.width(LABEL[i]) + 8)
                key(p, i, cellX(i) + (cellW - pw) / 2, cellY(i) + (rowH - PILL_H) / 2, pw, PILL_H)
            }
            FACE -> face(p, i)
            STICK -> stick(p, i)
            else -> {} // the arrows and START's hub are the d-pad's
        }
    }

    /** The left hand's arrows as one cross, each arm its key, START's pill on the hub. */
    private fun dpad(p: Px) {
        val t = (minOf(cellW, rowH) - 6).coerceAtLeast(9)
        val vx = leftX + cellW + (cellW - t) / 2
        val hy = rowH + (rowH - t) / 2
        val top = 3
        val bottom = 3 * rowH - 3
        val left = leftX + 3
        val right = leftX + 3 * cellW - 3
        p.rect(vx - 1, top - 1, t + 2, bottom - top + 2, Cart.INK)
        p.rect(left - 1, hy - 1, right - left + 2, t + 2, Cart.INK)
        p.rect(vx, top, t, bottom - top, Cart.DEEP)
        p.rect(left, hy, right - left, t, Cart.DEEP)
        p.rect(vx + 1, top, t - 2, 1, Cart.SLATE)
        p.rect(left, hy, vx - left, 1, Cart.SLATE)
        p.rect(vx + t, hy, right - vx - t, 1, Cart.SLATE)
        arm(p, UP, vx, top, t, rowH - top - 1)
        arm(p, DOWN, vx, 2 * rowH + 1, t, bottom - 2 * rowH - 1)
        arm(p, LEFT, left, hy, leftX + cellW - 1 - left, t)
        arm(p, RIGHT, leftX + 2 * cellW + 1, hy, right - leftX - 2 * cellW - 1, t)
        // START: a pill on the hub.
        val pw = minOf(cellW - 4, CartFont.width(LABEL[START]) + 8)
        key(p, START, leftX + cellW + (cellW - pw) / 2, rowH + (rowH - PILL_H) / 2, pw, PILL_H)
    }

    private fun arm(p: Px, i: Int, x: Int, y: Int, w: Int, h: Int) {
        val white = flashing(flashes[i])
        val held = down[i]
        if (white || held) p.rect(x, y, w, h, if (white) Cart.WHITE else Cart.BONE)
        val scale = if (w >= 14 && h >= 18) 2 else 1
        val gw = 5 * scale
        val gh = 7 * scale
        p.text(LABEL[i], x + (w - gw) / 2, y + (h - gh) / 2 + if (held) 1 else 0, if (white) Cart.INK else if (held) Cart.ON_ACCENT else Cart.FOG, scale)
    }

    /** A raised key in key [i]'s state, its label as large as fits. */
    private fun key(p: Px, i: Int, x: Int, y: Int, w: Int, h: Int) {
        val white = flashing(flashes[i])
        val face = when {
            white -> Cart.WHITE
            latched[i] -> Cart.GOLD
            down[i] -> Cart.BONE
            else -> Cart.DEEP
        }
        val sunk = down[i] && !white
        val ty = CartShell.key(p, x, y, w, h, face, sunk)
        val label = LABEL[i]
        val ink = if (white) Cart.INK else if (latched[i] || down[i]) Cart.ON_ACCENT else Cart.BONE
        val scale = if (CartFont.width(label, 2) <= w - 8 && 14 <= h - 6) 2 else 1
        val text = if (CartFont.width(label) <= w - 4) label else SHORT[i]
        p.text(text, x + (w - CartFont.width(text, scale)) / 2, if (scale == 2) y + (h - 1 - 14) / 2 + (if (sunk) 1 else 0) else ty, ink, scale)
    }

    /** Y X A B: round buttons with a ring and letter in their colour, filled with it while held. */
    private fun face(p: Px, i: Int) {
        val cx = cellX(i) + cellW / 2
        val cy = cellY(i) + rowH / 2 - 1
        val r = (minOf(cellW, rowH) / 2 - 3).coerceAtLeast(4)
        val colour = Cart.lane(LANE[i])
        val white = flashing(flashes[i])
        val held = down[i] && !white
        val y = cy + if (held) 1 else 0
        CartShell.disc(p, cx, cy + 1, r + 1, Cart.INK)
        if (!held) CartShell.disc(p, cx, cy + 1, r, Cart.mix(colour, Cart.INK, 0.6f))
        CartShell.disc(p, cx, y, r, if (white) Cart.WHITE else colour)
        if (!white && !held) CartShell.disc(p, cx, y, r - 2, Cart.DEEP)
        val scale = if (r >= 9) 2 else 1
        p.text(LABEL[i], cx - (5 * scale) / 2, y - (7 * scale) / 2, if (white) Cart.INK else if (held) Cart.ON_ACCENT else colour, scale)
    }

    /** R3 and L3: a small stick, gold while L3 is latched. */
    private fun stick(p: Px, i: Int) {
        val cx = cellX(i) + cellW / 2
        val cy = cellY(i) + rowH / 2 - 1
        val r = (minOf(cellW, rowH) / 2 - 5).coerceAtLeast(4)
        val white = flashing(flashes[i])
        val held = down[i] && !white
        val y = cy + if (held) 1 else 0
        val face = when {
            white -> Cart.WHITE
            latched[i] -> Cart.GOLD
            held -> Cart.BONE
            else -> Cart.SLATE
        }
        CartShell.disc(p, cx, cy + 1, r + 1, Cart.INK)
        if (!held) CartShell.disc(p, cx, cy + 1, r, Cart.BAR)
        CartShell.disc(p, cx, y, r, face)
        if (!white && !held && !latched[i]) CartShell.disc(p, cx, y, r - 2, Cart.DEEP)
        val label = LABEL[i]
        p.text(label, cx - CartFont.width(label) / 2, y - 3, if (white) Cart.INK else if (held || latched[i]) Cart.ON_ACCENT else Cart.FOG)
    }

    companion object {
        /** The keys, in this order: the left group row by row, then the right group row by row. */
        const val L2 = 0; const val UP = 1; const val L1 = 2
        const val LEFT = 3; const val START = 4; const val RIGHT = 5
        const val SELECT = 6; const val DOWN = 7
        const val R1 = 8; const val Y = 9; const val R2 = 10
        const val X = 11; const val R3 = 12; const val A = 13
        const val B = 14; const val L3 = 15
        const val KEYS = 16

        const val GROUP_LEFT = 100
        const val GROUP_RIGHT = 101

        /** The controller code each key sends, as the original's dock. */
        val CODES = intArrayOf(
            Keys.BUTTON_L2, Keys.DPAD_UP, Keys.BUTTON_L1, Keys.DPAD_LEFT, Keys.BUTTON_START, Keys.DPAD_RIGHT,
            Keys.BUTTON_SELECT, Keys.DPAD_DOWN,
            Keys.BUTTON_R1, Keys.BUTTON_Y, Keys.BUTTON_R2, Keys.BUTTON_X, Keys.BUTTON_THUMBR, Keys.BUTTON_A,
            Keys.BUTTON_B, Keys.BUTTON_THUMBL,
        )
        private val COLUMN = intArrayOf(0, 1, 2, 0, 1, 2, 0, 1, 0, 1, 2, 0, 1, 2, 1, 2)
        private val ROW = intArrayOf(0, 0, 0, 1, 1, 1, 2, 2, 0, 0, 0, 1, 1, 1, 2, 2)
        private val LABEL = arrayOf("L2", "↑", "L1", "←", "START", "→", "SELECT", "↓", "R1", "Y", "R2", "X", "R3", "A", "B", "L3")
        private val SHORT = arrayOf("L2", "↑", "L1", "←", "STA", "→", "SEL", "↓", "R1", "Y", "R2", "X", "R3", "A", "B", "L3")

        private const val SHOULDER = 0
        private const val ARROW = 1
        private const val PILL = 2
        private const val FACE = 3
        private const val STICK = 4
        private const val HUB = 5
        private val KIND = intArrayOf(SHOULDER, ARROW, SHOULDER, ARROW, HUB, ARROW, PILL, ARROW,
            SHOULDER, FACE, SHOULDER, FACE, STICK, FACE, FACE, STICK)

        /** The face buttons' colours: the hint caps' (A, B, X, Y). */
        private val LANE = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 3, 0, 1, 0, 0, 2, 0)

        const val PILL_H = 13

        /** Key index for a controller [code], or -1. */
        fun index(code: Int): Int {
            for (i in 0 until KEYS) if (CODES[i] == code) return i
            return -1
        }
    }
}
