package org.thortracker.ui.cart

/**
 * Delegates directly to the shared [org.cartridgeui.CartFont] (single 5x7 bitmap font source of truth
 * shared between Thor Tracker and PatchCart; zero per-frame allocations).
 */
internal object CartFont {
    const val ADVANCE = org.cartridgeui.CartFont.ADVANCE
    const val HEIGHT = org.cartridgeui.CartFont.HEIGHT

    fun runs(char: Char): IntArray = org.cartridgeui.CartFont.runs(char)
    fun has(char: Char): Boolean = org.cartridgeui.CartFont.has(char)
    fun width(text: String, scale: Int = 1): Int = org.cartridgeui.CartFont.width(text, scale)
}
