package org.thortracker.ui.cart

import org.thortracker.ui.Motion

/**
 * The Android host's shell toolbar in the Cartridge look: a strip laid over the top of the tracker like a second
 * header. On the left the song's title (gold, with the pip, on the display the controller is on) and the status
 * line under it; on the right the toolbar's buttons as raised keys; under the strip, while the controller is on the
 * toolbar, the keys that work there. A one-row shadow below lifts it off the pane.
 *
 * The keys are what the original's buttons are: the widget tells it each one's text, whether it is shown (the wide
 * ones go on a narrow display), enabled and pressed, and which one has the controller's cursor. A pressed key sinks
 * a row; a chosen one shows white for a moment in Full. Each key's touch target is its slice of the whole strip's
 * height, so a target is never shorter than the original's.
 */
class CartToolbarArt(motion: Motion? = null) : CartArt(motion) {
    private var barRows = MIN_BAR
    private var count = 0
    private var labels = Array(8) { CapsCache() }
    private var shown = BooleanArray(8)
    private var enabled = BooleanArray(8)
    private var pressed = BooleanArray(8)
    private var flashes = LongArray(8) { Motion.OFF }
    private var keyX = IntArray(8)
    private var keyW = IntArray(8)
    private var keyY = 0
    private var keyH = 0

    private val heading = CapsCache()
    private val status = CapsCache()
    private var focused = false
    private var titleFull = ""
    private var titleText = ""
    private var statusText = ""
    private var titleX = 0
    private var titleY = 0
    private var room = 0

    private var hintKeys = emptyArray<String>()
    private var hintTexts = emptyArray<String>()
    private var hintsFrom: List<Pair<String, String>>? = null

    /** The controller has the toolbar: its cursor is on visible key [cursor] and the hint strip shows. */
    var controllerFocused = false
        set(value) { if (field != value) { field = value; relayout() } }

    /** The key the controller's cursor is on, counting only the keys shown. */
    var cursor = 0

    /** Canvas rows the whole toolbar takes: the strip, the hints while the controller has it, and the shadow. */
    val rows: Int get() = barRows + (if (controllerFocused) CartShell.HINT_ROWS else 0) + SHADOW

    /** The strip's height in canvas rows; at least [MIN_BAR]. A host passes the rows that cover the original's 48 dp. */
    fun bar(rows: Int) {
        val next = maxOf(MIN_BAR, rows)
        if (next != barRows) { barRows = next; relayout() }
    }

    /** The original's heading (the song's title, "● " in front on the display the controller is on) and status line. */
    fun title(heading: CharSequence, status: CharSequence) {
        var changed = false
        if (this.heading.take(heading, caps = false)) {
            val raw = this.heading.text
            focused = raw.startsWith(FOCUS_MARK)
            titleFull = CartCaps.of(if (focused) raw.substring(FOCUS_MARK.length) else raw)
            changed = true
        }
        if (this.status.take(status, caps = false)) changed = true
        if (changed) relayout()
    }

    /** How many keys there are, in the order the host added them. */
    fun keys(count: Int) {
        if (count == this.count) return
        if (count > labels.size) {
            val size = maxOf(count, labels.size * 2)
            labels = Array(size) { if (it < labels.size) labels[it] else CapsCache() }
            shown = shown.copyOf(size); enabled = enabled.copyOf(size); pressed = pressed.copyOf(size)
            flashes = LongArray(size) { if (it < flashes.size) flashes[it] else Motion.OFF }
            keyX = IntArray(size); keyW = IntArray(size)
        }
        this.count = count
        relayout()
    }

    /** Key [i] says [label]; [visible] keys are laid out, [enabled] ones can be pressed, a [down] one is being pressed. */
    fun key(i: Int, label: CharSequence, visible: Boolean, enabled: Boolean, down: Boolean) {
        if (labels[i].take(label) || shown[i] != visible) relayout()
        shown[i] = visible
        this.enabled[i] = enabled
        pressed[i] = down
    }

    /** Key [i] was chosen (tapped, or A on it): it shows white for a moment in Full. */
    fun chosen(i: Int) {
        if (i in 0 until count) flashes[i] = flash()
    }

    /** The keys the controller works the toolbar with, as (buttons, meaning) pairs; set when the bindings change. */
    fun hints(pairs: List<Pair<String, String>>) {
        if (pairs == hintsFrom) return
        hintsFrom = pairs
        hintKeys = Array(pairs.size) { CartCaps.of(pairs[it].first) }
        hintTexts = Array(pairs.size) { CartCaps.of(pairs[it].second) }
    }

    override fun layout() {
        keyH = minOf(barRows - 8, KEY_MAX)
        keyY = (barRows - keyH) / 2
        // The keys sit at the right at the most generous padding that fits, the title takes what is left.
        var visible = 0
        var text = 0
        for (i in 0 until count) if (shown[i]) { visible++; text += CartFont.width(labels[i].text) }
        var pad = KEY_PAD
        while (pad > 2 && EDGE + TITLE_LEAST + text + visible * (2 * pad + GAP) > w) pad--
        var x = w - EDGE
        for (i in count - 1 downTo 0) {
            if (!shown[i]) continue
            keyW[i] = maxOf(KEY_LEAST, CartFont.width(labels[i].text) + 2 * pad)
            x -= keyW[i]
            keyX[i] = x
            x -= GAP
        }
        // The targets meet halfway between keys and take the strip's whole height.
        for (i in 0 until count) if (shown[i]) places.add(i, keyX[i] - GAP / 2, 0, keyW[i] + GAP, barRows)
        room = maxOf(0, x + GAP - TITLE_GAP - EDGE)
        val statusLine = status.text.isNotEmpty()
        titleY = (barRows - (if (statusLine) 18 else 7)) / 2
        titleX = EDGE + if (focused) PIP else 0
        titleText = fitText(titleFull, room - (titleX - EDGE))
        statusText = if (statusLine) fitText(status.text, room) else ""
        places.add(TITLE, EDGE, titleY, room, 8, target = false)
        if (statusLine) places.add(STATUS, EDGE, titleY + 10, room, 8, target = false)
        places.add(BAR, 0, 0, w, barRows, target = false)
        if (controllerFocused) places.add(HINTS, 0, barRows, w, CartShell.HINT_ROWS, target = false)
    }

    /** [s] cut to [room] with an ellipsis, as [Px.fit]; made only when the places are worked out. */
    private fun fitText(s: String, room: Int): String {
        val chars = (room + 1) / CartFont.ADVANCE
        return if (s.length <= chars) s else if (chars < 2) "" else s.substring(0, chars - 1).trimEnd() + "…"
    }

    override fun paint(p: Px) {
        p.frame(0, 0, w, barRows)
        if (focused) CartShell.pip(p, EDGE, titleY, Cart.GOLD)
        p.text(titleText, titleX, titleY, if (focused) Cart.GOLD else Cart.FOG)
        if (statusText.isNotEmpty()) p.text(statusText, EDGE, titleY + 10, Cart.FOG)
        var n = 0
        for (i in 0 until count) {
            if (!shown[i]) continue
            val on = controllerFocused && n == cursor
            n++
            val white = enabled[i] && flashing(flashes[i])
            val down = enabled[i] && pressed[i]
            val face = when {
                white -> Cart.WHITE
                !enabled[i] -> Cart.BAND
                down -> Cart.SLATE
                else -> Cart.DEEP
            }
            val ty = CartShell.key(p, keyX[i], keyY, keyW[i], keyH, face, down)
            val ink = when {
                white -> Cart.INK
                !enabled[i] -> Cart.SLATE
                on -> Cart.GOLD
                else -> Cart.BONE
            }
            val label = labels[i].text
            p.text(label, keyX[i] + (keyW[i] - CartFont.width(label)) / 2, ty, ink)
            if (on) p.corners(keyX[i] - 2, keyY - 2, keyW[i] + 4, keyH + 4, Cart.GOLD)
        }
        var bottom = barRows
        if (controllerFocused) {
            p.rect(0, bottom, w, CartShell.HINT_ROWS - 1, Cart.BAND)
            p.rect(0, bottom + CartShell.HINT_ROWS - 1, w, 1, Cart.INK)
            CartShell.hints(p, hintKeys, hintTexts, hintKeys.size, EDGE, bottom + 2, w - EDGE)
            bottom += CartShell.HINT_ROWS
        }
        p.rect(0, bottom, w, SHADOW, SHADOW_COLOUR)
    }

    companion object {
        /** Ids of the parts a host lays its views on; keys are 0 until their count. */
        const val TITLE = 100
        const val STATUS = 101
        const val BAR = 102
        const val HINTS = 103

        /** What the host puts before the title on the display the controller is on. */
        const val FOCUS_MARK = "● "

        const val MIN_BAR = 22
        const val KEY_MAX = 19
        const val KEY_PAD = 6
        const val KEY_LEAST = 22
        const val GAP = 4
        const val EDGE = 6
        const val PIP = 8
        const val TITLE_GAP = 8
        const val TITLE_LEAST = 80
        const val SHADOW = 1
        val SHADOW_COLOUR: Int get() = Cart.withAlpha(Cart.INK, if (Cart.light) 0x40 else 0x80)
    }
}
