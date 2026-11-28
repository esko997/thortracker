package org.thortracker.system.nes

import org.thortracker.ui.Motion
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartFont
import org.thortracker.ui.cart.Px

/**
 * The step editor of a software envelope in the Cartridge look: the counterpart of [EnvelopePlot], drawn on the
 * whole-pixel canvas. It shows the same things for any caller: the steps as bars on a value scale (from a limit, or
 * around zero for a signed range such as an arpeggio or a pitch offset), the loop region and the release point, the
 * append position, the cursor and the step numbers, scrolled to keep the cursor in view. It remembers where it drew
 * so a touch can be turned back into a step and a value ([contains], [stepAt], [valueAt], all in canvas pixels).
 *
 * A chip's display uses its home machine's colours, so every colour is the caller's ([Colours]). Values on the scale
 * are named by the caller too ([Names]), asked only when the scale changes. One value step is a whole number of
 * canvas rows whenever the scale fits that way, so equal steps look equal; a scale with more values than rows is
 * spread over the rows it has.
 *
 * In the Full tier a step whose value just changed flashes for a fifth of a second through the pane's [Motion]. A
 * frame that changes nothing allocates nothing.
 */
internal class CartEnvelopePlot(private val v: PaneView) {
    /**
     * The colours of one plot. [bar] is a step and [cap] its top row (the value itself; the same colour for a flat
     * bar); [muted] replaces both where the listening channel ignores the envelope. [rule] draws the scale's limits
     * and [zero] the middle of a signed scale. [loop] marks and names the loop region, filled with [loopFill];
     * [release] the release point. [back] lies behind the graph. [text] is the title and the cursor's step number, [quiet] the other lettering and the append
     * position. The cursor is [cursor] where the controller is, [held] while Edit is held and [idle] when the
     * cursor is elsewhere on the screen; a bar that just changed is [flash]. [bands], for a machine whose display is a
     * level meter, paints a plain bar of a scale that starts at zero or above by height instead of in [bar]: the
     * scale's values in equal bands from the floor up, one colour each.
     */
    class Colours(
        val back: Int, val rule: Int, val zero: Int, val bar: Int, val cap: Int, val muted: Int,
        val loop: Int, val loopFill: Int, val release: Int, val text: Int, val quiet: Int,
        val cursor: Int = Cart.GOLD, val held: Int = Cart.WHITE, val idle: Int = quiet, val flash: Int = Cart.WHITE,
        val bands: IntArray? = null,
    )

    /** Names a value on the scale ("15", "+12", "C"). [key] is the caller's, as given to [draw]. */
    interface Names {
        fun valueName(key: Int, value: Int): String
    }

    companion object {
        /** The narrowest step column: a four-pixel bar and its gap. */
        const val MIN_CELL = 5

        /** Columns the graph is divided into at least, so a short envelope does not become a few huge bars. */
        const val MIN_COLUMNS = 24

        /** Rows the title and the step numbers take above and below the graph. */
        const val TITLE_ROWS = 10
        const val NUMBER_ROWS = 10

        /** Rows above the graph where the loop and the release point are named, clear of every bar. */
        const val MARK_ROWS = 10

        private const val FLASH_MS = 220
        private val NUMBERS = Array(256) { it.toString() }

        /**
         * A plot in the Cartridge palette itself, its bars in channel colour [lane]: for an editor whose chip has no
         * display of its own yet. It allocates: callers make it once.
         */
        fun plain(lane: Int): Colours = Colours(
            back = Cart.INK, rule = Cart.DEEP, zero = Cart.SLATE, bar = Cart.mix(lane, Cart.INK, 0.4f), cap = lane, muted = Cart.SLATE,
            loop = Cart.FOG, loopFill = Cart.BAND, release = Cart.ERROR, text = Cart.BONE, quiet = Cart.FOG, idle = Cart.SLATE,
        )

        private fun number(i: Int): String = if (i in NUMBERS.indices) NUMBERS[i] else i.toString()

        /**
         * The plot's title in capitals, as [EnvelopePlot.title] words it: the cursor's step and its value
         * ([valueName]), or how to add steps ([edit] and [up] are the buttons). [kindLabel] may be empty when the
         * screen already says which envelope this is. It builds a string: callers keep the result.
         */
        fun title(kindLabel: String, size: Int, step: Int, valueName: String, edit: String, up: String): String {
            val lead = if (kindLabel.isEmpty()) "" else kindLabel.uppercase() + " "
            return when {
                step < size -> "${lead}STEP $step OF $size: $valueName"
                size == 0 -> "${lead}NO STEPS · $edit+$up ADDS ONE".trimStart()
                else -> "$lead$size STEPS · $edit ADDS STEP $size"
            }
        }
    }

    /** Where the bars were drawn: the graph's left edge, its rows (from the scale's top to its bottom) and width. */
    var graphX = 0
        private set
    var graphTop = 0
        private set
    var graphBottom = 0
        private set
    var graphWidth = 0
        private set

    /** Canvas columns per step; 0 while the plot is not on screen. */
    var cell = 0
        private set

    /** The first step shown and how many fit. */
    var scroll = 0
        private set
    var fit = 0
        private set

    /** The value scale last drawn. */
    var lo = 0
        private set
    var hi = 15
        private set

    private var areaTop = 0
    private var areaBottom = 0

    private var namesFrom: Names? = null
    private var namesKey = Int.MIN_VALUE
    private var namesLo = 0
    private var namesHi = 0
    private var hiName = ""
    private var loName = ""
    private var zeroName = ""

    private var seen: List<Int>? = null
    private var seenKey = Int.MIN_VALUE
    private var flashStep = -1
    private var flashStart = Motion.OFF

    /** Forgets the geometry: no touch lands on a plot that is not drawn. */
    fun hide() {
        cell = 0
        graphWidth = 0
    }

    /** [env] on the value scale [range]; otherwise as the form that takes the values themselves. */
    fun draw(
        p: Px, x: Int, y: Int, w: Int, h: Int, title: String, colours: Colours, env: NesEnvelope, range: IntRange,
        step: Int, maxLength: Int, names: Names, key: Int, muted: Boolean, focused: Boolean, held: Boolean, sounding: Int = -1,
    ) = draw(p, x, y, w, h, title, colours, env.values, env.loop, env.release, range.first, range.last, step, maxLength, names, key, muted, focused, held, sounding)

    /**
     * Draws [values] in the box at [x], [y] of [w] by [h] canvas pixels, under [title] (empty: no title row).
     * [loop] and [release] are step indices or -1. [first]..[last] is the range a value may take: one that starts
     * below zero is drawn around zero, spanning the largest written magnitude (at least 12), as [EnvelopePlot]
     * does; any other is spanned exactly. [step] is the cursor (a step, or the size: the append position);
     * [maxLength] the most steps the envelope holds (no append position once it has them). [muted] greys bars the
     * listening channel ignores. [focused] when the controller's cursor is on the steps, [held] while Edit is held.
     * [key] names what is shown (which sound, which envelope): the scale is named afresh and nothing flashes when
     * it changes. [sounding] is the step being played while the sound is heard (-1: none); it is lit like a change.
     */
    fun draw(
        p: Px, x: Int, y: Int, w: Int, h: Int, title: String, colours: Colours,
        values: List<Int>, loop: Int, release: Int, first: Int, last: Int,
        step: Int, maxLength: Int, names: Names, key: Int, muted: Boolean, focused: Boolean, held: Boolean, sounding: Int = -1,
    ) {
        val size = values.size
        if (first < 0) {
            var most = 0
            for (i in 0 until size) { val a = values[i]; if (a > most) most = a else if (-a > most) most = -a }
            val span = minOf(last + 1, maxOf(12, most))
            lo = -span; hi = span
        } else {
            lo = first; hi = maxOf(last, first + 1)
        }
        if (names !== namesFrom || key != namesKey || lo != namesLo || hi != namesHi) {
            namesFrom = names; namesKey = key; namesLo = lo; namesHi = hi
            hiName = names.valueName(key, hi).take(5)
            loName = names.valueName(key, lo).take(5)
            zeroName = if (lo < 0) names.valueName(key, 0).take(5) else ""
        }
        // A value changed under the same envelope: the first step that differs flashes.
        if (values !== seen) {
            val before = seen
            if (key == seenKey && before != null && p.full) {
                var d = 0
                val shared = minOf(before.size, size)
                while (d < shared && before[d] == values[d]) d++
                if (d < size) { flashStep = d; flashStart = v.motion.start() }
            }
            seen = values
            seenKey = key
        }
        val flashing = p.full && flashStart != Motion.OFF && v.motion.progress(flashStart, FLASH_MS) < 1f

        val titleRows = if (title.isEmpty()) 0 else TITLE_ROWS
        if (titleRows > 0) {
            p.text(p.fit(title, w), x, y, if (focused) colours.text else colours.quiet)
        }
        val labelWidth = maxOf(p.textWidth(hiName), p.textWidth(loName), p.textWidth(zeroName)) + 5
        val gx = x + labelWidth
        val gw = w - labelWidth
        areaTop = y + titleRows
        areaBottom = y + h - NUMBER_ROWS - 1
        val rows = areaBottom - areaTop - MARK_ROWS
        if (gw < MIN_CELL || rows < 8) { hide(); return }

        // The scale: a whole number of rows a value where that fits, else the rows there are.
        val n = hi - lo
        val unit = rows / n
        val span = if (unit >= 1) unit * n else rows
        val bottom = areaBottom
        val top = bottom - span
        val base = bottom - ((0.coerceIn(lo, hi) - lo) * span + n / 2) / n

        // Columns: at least MIN_COLUMNS, each wide enough to read; scrolled to keep the cursor in view.
        val columns = maxOf(MIN_COLUMNS, size + 1)
        val cw = maxOf(MIN_CELL, gw / columns)
        val shown = maxOf(1, gw / cw)
        scroll = scroll.coerceIn(maxOf(0, step - shown + 1), maxOf(0, step))
        scroll = scroll.coerceAtMost(maxOf(0, columns - shown))
        graphX = gx; graphTop = top; graphBottom = bottom; graphWidth = shown * cw; cell = cw; fit = shown
        val right = gx + shown * cw

        p.rect(gx, top, shown * cw, span + 1, colours.back)

        // Loop region: what repeats while the note is held. It ends at the release point, or at the last step.
        val loopEnd = if (release >= 0) release else size
        var loopLeft = -1
        var loopWidth = 0
        if (loop in 0 until loopEnd) {
            val x0 = maxOf(gx, gx + (loop - scroll) * cw)
            val x1 = minOf(right, gx + (loopEnd - scroll) * cw)
            if (x1 > x0) {
                loopLeft = x0; loopWidth = x1 - x0
                p.rect(x0, top, loopWidth, span + 1, colours.loopFill)
            }
        }

        // Limit rules, and the zero rule of a signed scale.
        p.rect(gx, top, shown * cw, 1, colours.rule)
        p.rect(gx, bottom, shown * cw, 1, colours.rule)
        if (lo < 0) p.rect(gx, base, shown * cw, 1, colours.zero)
        if (loopLeft >= 0) p.rect(loopLeft, top, loopWidth, 2, colours.loop)
        p.textRight(hiName, gx - 5, top - 3, colours.quiet)
        p.textRight(loName, gx - 5, bottom - 4, colours.quiet)
        if (lo < 0 && base - top >= 12 && bottom - base >= 12) p.textRight(zeroName, gx - 5, base - 3, colours.quiet)

        // Bars.
        val end = minOf(size, scroll + shown)
        for (i in scroll until end) {
            val bx = gx + (i - scroll) * cw
            val value = values[i].coerceIn(lo, hi)
            val vy = bottom - ((value - lo) * span + n / 2) / n
            val t = minOf(base, vy)
            val b = maxOf(base, vy)
            val on = i == step && focused
            val lit = (flashing && i == flashStep) || i == sounding
            val body = when {
                lit -> colours.flash
                on -> if (held) colours.held else colours.cursor
                muted -> colours.muted
                else -> colours.bar
            }
            val bands = colours.bands
            if (bands == null || lo < 0 || lit || on || muted) p.rect(bx, t, cw - 1, b - t + 1, body)
            else {
                // By height: band k holds the k-th share of the scale's values, and ends on the row of its top value.
                var under = b + 1
                for (k in bands.indices) {
                    val a = maxOf(t, if (k == bands.size - 1) t else bottom - (((k + 1) * (n + 1) / bands.size - 1) * span + n / 2) / n)
                    if (under > a) p.rect(bx, a, cw - 1, under - a, bands[k])
                    under = minOf(under, a)
                }
            }
            if (!lit && !on && !muted && colours.cap != colours.bar) p.rect(bx, vy, cw - 1, 1, colours.cap)
        }

        // The release line runs up into the row of marks, where it and the loop are named clear of every bar.
        var offLeft = Int.MAX_VALUE
        var offRight = Int.MIN_VALUE
        var releaseLine = Int.MIN_VALUE
        if (release >= 0) {
            val rx = gx + (release - scroll) * cw
            if (rx in gx until right) {
                releaseLine = rx - 1
                p.rect(rx - 1, areaTop, 1, bottom - areaTop + 1, colours.release)
                val tw = p.textWidth("OFF")
                offLeft = if (rx + 1 + tw <= right) rx + 1 else rx - tw - 2
                offRight = offLeft + tw
                p.text("OFF", offLeft, areaTop, colours.release)
            }
        }
        if (loopLeft >= 0) {
            val word = if (loopWidth >= p.textWidth("LOOP") + 2) "LOOP" else "↻"
            // The word stands at the loop's start; where the release line follows too closely to leave a pixel
            // between them, it moves left to end two pixels before the line.
            val ww = p.textWidth(word)
            val lx = if (releaseLine != Int.MIN_VALUE && releaseLine in loopLeft..loopLeft + ww) maxOf(x, releaseLine - 2 - ww) else loopLeft
            val lr = lx + ww
            if (lr + 2 <= offLeft || lx >= offRight + 2) p.text(word, lx, areaTop, colours.loop)
        }

        // The append position: where the next step would go. A plot the listening channel ignores offers none.
        if (!muted && size < maxLength && size in scroll until scroll + shown) {
            val ax = gx + (size - scroll) * cw
            val aw = cw - 1
            p.rect(ax, top + 2, aw, 1, colours.quiet)
            p.rect(ax, bottom - 2, aw, 1, colours.quiet)
            p.rect(ax, top + 2, 1, span - 3, colours.quiet)
            p.rect(ax + aw - 1, top + 2, 1, span - 3, colours.quiet)
            val mid = (top + bottom) / 2
            if (aw >= 7) {
                p.rect(ax + aw / 2 - 2, mid, 5, 1, colours.quiet)
                p.rect(ax + aw / 2, mid - 2, 1, 5, colours.quiet)
            }
        }

        // The cursor: brackets around its column.
        if (step in scroll until scroll + shown) {
            val cx = gx + (step - scroll) * cw
            val grow = if (focused) p.blink else 0
            val colour = if (!focused) colours.idle else if (held) colours.held else colours.cursor
            p.corners(cx - 2 - grow, top - 2 - grow, cw + 3 + 2 * grow, span + 5 + 2 * grow, colour)
        }

        // Step numbers: as many as stay apart, and always the cursor's.
        val every = if (cw >= 19) 1 else if (cw >= 13) 2 else if (cw >= 7) 4 else 8
        val ny = bottom + 4
        var cursorLeft = Int.MAX_VALUE
        var cursorRight = Int.MIN_VALUE
        if (step in scroll until scroll + shown) {
            val s = number(step)
            val tw = p.textWidth(s)
            cursorLeft = (gx + (step - scroll) * cw + (cw - 1 - tw) / 2).coerceIn(gx - labelWidth + 1, maxOf(gx - labelWidth + 1, x + w - tw))
            cursorRight = cursorLeft + tw
            p.text(s, cursorLeft, ny, if (focused) colours.text else colours.quiet)
        }
        val numbered = minOf(scroll + shown, size + 1)
        var i = scroll + (every - scroll % every) % every
        while (i < numbered) {
            if (i != step) {
                val s = number(i)
                val tw = p.textWidth(s)
                val nx = gx + (i - scroll) * cw + (cw - 1 - tw) / 2
                if (nx >= gx - 1 && nx + tw <= x + w && (nx + tw + CartFont.ADVANCE - 1 <= cursorLeft || nx >= cursorRight + CartFont.ADVANCE - 1)) p.text(s, nx, ny, colours.quiet)
            }
            i += every
        }
    }

    /** True when a touch at ([x], [y]) is on the graph: its columns, between the title and the step numbers. */
    fun contains(x: Int, y: Int): Boolean = cell > 0 && x >= graphX && x < graphX + graphWidth && y >= areaTop && y <= areaBottom + 2

    /** The step under [x], at most [last]. */
    fun stepAt(x: Int, last: Int): Int =
        if (cell <= 0) 0 else (scroll + (if (x < graphX) 0 else (x - graphX) / cell)).coerceIn(0, maxOf(0, last))

    /** The value at row [y] on the scale last drawn: the nearest one, clamped to the scale's ends. */
    fun valueAt(y: Int): Int {
        val span = graphBottom - graphTop
        if (span <= 0) return lo
        val n = hi - lo
        val up = (graphBottom - y).coerceIn(0, span)
        return lo + (up * n * 2 + span) / (2 * span)
    }

    /** The row a value sits on, for tests and for callers that mark the scale themselves. */
    fun rowOf(value: Int): Int {
        val n = hi - lo
        val span = graphBottom - graphTop
        return graphBottom - ((value.coerceIn(lo, hi) - lo) * span + n / 2) / n
    }

    /** The left edge of step [i]'s column, or -1 when it is scrolled out of view. */
    fun columnOf(i: Int): Int = if (cell > 0 && i in scroll until scroll + fit) graphX + (i - scroll) * cell else -1
}
