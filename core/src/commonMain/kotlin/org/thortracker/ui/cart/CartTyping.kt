package org.thortracker.ui.cart

import org.thortracker.ui.Motion

/**
 * A sentence writing itself out, as the Full tier shows a description that just changed: ninety letters a second in
 * whole letters, never taking more than a third of a second. Basic shows it whole, and so does a settled screen, so
 * the motion ends by itself. Nothing here allocates.
 */
internal class CartTyping(private val motion: Motion) {
    private var start = Motion.OFF

    /** A new text: it starts writing itself out (Full only). */
    fun restart(p: Px) {
        if (p.full) start = motion.start()
    }

    /** How many of a text's [total] letters show now. */
    fun shown(p: Px, total: Int): Int {
        if (!p.full) return total
        val ms = minOf(LONGEST_MS, total * 1000 / PER_SECOND).coerceAtLeast(1)
        return (motion.progress(start, ms) * total).toInt()
    }

    private companion object {
        const val PER_SECOND = 90
        const val LONGEST_MS = 330
    }
}
