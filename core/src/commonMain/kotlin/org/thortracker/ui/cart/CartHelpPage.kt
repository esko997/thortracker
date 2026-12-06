package org.thortracker.ui.cart

import org.thortracker.input.Control
import org.thortracker.input.Keymap

/**
 * Splits the key of a Help row into what is a button and what is a word, so buttons can wear the footer's caps.
 * "A hold+✛" is the cap A, the word HOLD+ and the cap ✛; "Sel+X A B" and "L1 R1" are one cap each, as the footer
 * draws a hint's keys; "Lanes" is a word. A button is recognised by its name under the current bindings (and the
 * default ones, which fixed wording such as "L2+R2" uses), an unbound control's dash, the D-pad sign or a run of
 * arrows, alone or joined by + into a chord. Only keys are read this way: in a sentence "A" is too often a word.
 */
internal class CartHelpKeys(k: Keymap) {
    /** Button names, longest first so "Start" is not read as a word that begins with a button. */
    private val names: List<String>

    val text = ArrayList<String>()
    private var caps = BooleanArray(8)
    private var glued = BooleanArray(8)

    val size: Int get() = text.size
    fun cap(i: Int): Boolean = caps[i]

    /** Whether token [i] followed the one before it without a space ("hold+" and the "✛" after it). */
    fun glued(i: Int): Boolean = glued[i]

    init {
        val found = HashSet<String>()
        for (map in arrayOf(k, Keymap.DEFAULT)) for (c in Control.entries) {
            val b = map.binding(c) ?: continue
            found += Keymap.buttonName(b.button)
            for (m in b.modifiers) found += Keymap.buttonName(m)
        }
        for (m in Keymap.MODIFIERS) found += Keymap.buttonName(m)
        names = found.filter { it.isNotEmpty() }.sortedByDescending { it.length }
    }

    /** Reads [key] into the tokens [text], [cap] and [glued]; cap and word tokens are in capitals. */
    fun split(key: String) {
        text.clear()
        var i = 0
        val n = key.length
        var spaced = true
        while (i < n) {
            if (key[i] == ' ') { spaced = true; i++; continue }
            val end = binding(key, i)
            if (end > 0) {
                add(key.substring(i, end), cap = true, spaced)
                i = end
            } else {
                var j = i
                while (j < n && key[j] != ' ') {
                    if (key[j] == '+' && binding(key, j + 1) > 0) { j++; break }
                    j++
                }
                add(key.substring(i, j), cap = false, spaced)
                i = j
            }
            spaced = false
        }
    }

    private fun add(s: String, cap: Boolean, spaced: Boolean) {
        val last = text.size - 1
        // The footer draws a hint's whole keys as one cap, and a label of several words is one piece of text.
        if (last >= 0 && spaced && caps[last] == cap) {
            text[last] = text[last] + " " + s.uppercase()
            return
        }
        if (text.size == caps.size) {
            caps = caps.copyOf(caps.size * 2)
            glued = glued.copyOf(glued.size * 2)
        }
        caps[text.size] = cap
        glued[text.size] = !spaced
        text += s.uppercase()
    }

    /** The end of a binding that starts at [from] and ends with the word, or -1 when the word is not one. */
    private fun binding(s: String, from: Int): Int {
        var j = from
        while (true) {
            j = part(s, j)
            if (j < 0) return -1
            if (j < s.length && s[j] == '+') { j++; continue }
            break
        }
        return if (j == s.length || s[j] == ' ') j else -1
    }

    private fun part(s: String, from: Int): Int {
        if (from >= s.length) return -1
        if (s[from] == DPAD || s[from] == UNBOUND) return from + 1
        var j = from
        while (j < s.length && s[j] in ARROWS) j++
        if (j > from) return j
        j = name(s, from)
        if (j < 0) return -1
        // "Sel+X/A": two buttons of one chord layer.
        while (j < s.length && s[j] == '/') {
            val next = name(s, j + 1)
            if (next < 0) break
            j = next
        }
        return j
    }

    private fun name(s: String, from: Int): Int {
        for (name in names) if (s.startsWith(name, from)) return from + name.length
        return -1
    }

    companion object {
        const val DPAD = '✛'
        const val UNBOUND = '—'
        const val ARROWS = "↑↓←→"
    }
}

/**
 * One Help page laid out for one width: every line broken at word boundaries and given its place, colour and caps
 * once, when the page, the song, the bindings or the canvas change. Drawing only walks the lines that are in view,
 * so a settled page builds nothing.
 *
 * A page is a column of entries. A row's key sits in the key column on the left with its meaning beside it; a key
 * too wide for the column takes a line of its own and the meaning starts on the next. The column is as wide as the
 * page's widest key that still leaves the text most of the width. Lines within an entry are [LINE] apart, entries a
 * little further, and a heading opens a section with a rule.
 *
 * [org.thortracker.editor.ViewState.scroll] counts these lines, as it counts the original's: line [scroll] is the
 * first one shown.
 */
internal class CartHelpPage {
    var lines = 0
        private set

    /** Rows from the top of the first line to the bottom of the last. */
    var height = 0
        private set

    /** Width of the key column and where the text column starts; 0 when the page has no keys. */
    var keyWidth = 0
        private set
    var textX = 0
        private set
    var width = 0
        private set

    val sections = ArrayList<String>()
    private var sectionLine = IntArray(8)

    private val lineText = ArrayList<String>()
    private var lineY = IntArray(64)
    private var lineX = IntArray(64)
    private var lineColor = IntArray(64)
    private var lineToken = IntArray(65)
    private var lineHeading = BooleanArray(64)
    private var lineSection = IntArray(64)

    private val tokenText = ArrayList<String>()
    private var tokenX = IntArray(64)
    private var tokenColor = IntArray(64)
    private var tokenCap = BooleanArray(64)

    private var y = 0
    private var section = -1
    private var scrollFor = -1
    private var scrollMax = 0

    /** Lays [content] out in [width] canvas pixels. [keys] reads the rows' keys under the current bindings. */
    fun build(content: List<CartHelpLine>, width: Int, keys: CartHelpKeys) {
        this.width = width
        lines = 0
        y = 0
        section = -1
        scrollFor = -1
        lineText.clear()
        tokenText.clear()
        sections.clear()
        lineToken[0] = 0
        val limit = keyLimit(width)
        keyWidth = 0
        for (line in content) if (line.kind == CartHelpLine.ROW && line.key.isNotBlank()) {
            val w = keyWidth(line, keys)
            if (w in (keyWidth + 1)..limit) keyWidth = w
        }
        textX = if (keyWidth == 0) 0 else keyWidth + KEY_GAP
        val columns = columns(width)
        val textColumns = columns(minOf(width - textX, MEASURE * CartFont.ADVANCE))
        var previous = -1
        for (line in content) {
            val color = colour(line.role)
            when (line.kind) {
                CartHelpLine.HEADING -> {
                    gap(if (previous == CartHelpLine.HEADING) ENTRY_GAP else SECTION_GAP)
                    section = sections.size
                    if (section == sectionLine.size) sectionLine = sectionLine.copyOf(section * 2)
                    sectionLine[section] = lines
                    sections += line.text.uppercase()
                    wrap(line.text.uppercase(), columns) { text(it, 0, Cart.BONE, heading = true) }
                }
                CartHelpLine.ROW -> {
                    // A row without a key continues the row above it (an effect's description under its name).
                    gap(if (line.key.isBlank() && previous == CartHelpLine.ROW) CONTINUED_GAP else ENTRY_GAP)
                    var keyed = false
                    if (line.key.isNotBlank()) {
                        val w = keyWidth(line, keys)
                        tokens(line, keys, width)
                        if (w > keyWidth) endLine(TOKEN_LINE) else keyed = true
                    }
                    var first = true
                    wrap(line.text, textColumns) {
                        if (first && keyed) { addText(it, textX, color); endLine(LINE) } else text(it, textX, color)
                        first = false
                    }
                    if (first && keyed) endLine(LINE)
                }
                CartHelpLine.CHORDS -> {
                    gap(ENTRY_GAP)
                    if (line.pairs.isEmpty()) wrap(line.text, columns) { text(it, 0, color) }
                    else chords(line.pairs, width)
                }
                else -> {
                    gap(ENTRY_GAP)
                    wrap(line.text, columns(minOf(width, (MEASURE + KEY_MEASURE) * CartFont.ADVANCE))) { text(it, 0, color) }
                }
            }
            previous = line.kind
        }
        height = if (lines == 0) 0 else y - (LINE - GLYPH)
    }

    // ---- building ---------------------------------------------------------------------------------------------

    private fun gap(rows: Int) { if (lines > 0) y += rows }

    private fun text(s: String, x: Int, color: Int, heading: Boolean = false) {
        addText(s, x, color, heading)
        endLine(LINE)
    }

    private var pendingText = ""
    private var pendingX = 0
    private var pendingColor = 0
    private var pendingHeading = false

    private fun addText(s: String, x: Int, color: Int, heading: Boolean = false) {
        pendingText = s
        pendingX = x
        pendingColor = color
        pendingHeading = heading
    }

    /** Closes the line being built (its tokens and its text) and moves down [pitch] rows. */
    private fun endLine(pitch: Int) {
        if (lines == lineY.size) {
            val n = lines * 2
            lineY = lineY.copyOf(n)
            lineX = lineX.copyOf(n)
            lineColor = lineColor.copyOf(n)
            lineToken = lineToken.copyOf(n + 1)
            lineHeading = lineHeading.copyOf(n)
            lineSection = lineSection.copyOf(n)
        }
        lineText += pendingText
        lineY[lines] = y
        lineX[lines] = pendingX
        lineColor[lines] = pendingColor
        lineHeading[lines] = pendingHeading
        lineSection[lines] = section
        lines++
        lineToken[lines] = tokenText.size
        pendingText = ""
        pendingHeading = false
        y += pitch
    }

    private fun token(s: String, x: Int, color: Int, cap: Boolean) {
        val i = tokenText.size
        if (i == tokenX.size) {
            tokenX = tokenX.copyOf(i * 2)
            tokenColor = tokenColor.copyOf(i * 2)
            tokenCap = tokenCap.copyOf(i * 2)
        }
        tokenText += s
        tokenX[i] = x
        tokenColor[i] = color
        tokenCap[i] = cap
    }

    private fun keyWidth(line: CartHelpLine, keys: CartHelpKeys): Int {
        if (line.rawKey) return CartFont.width(line.key)
        keys.split(line.key)
        var w = 0
        for (i in 0 until keys.size) {
            if (i > 0) w += if (keys.glued(i)) GLUE else TOKEN_GAP
            w += CartFont.width(keys.text[i]) + if (keys.cap(i)) CAP_PAD else 0
        }
        return w
    }

    /** Places a row's key on the line being built, moving on to further lines when it is wider than the page. */
    private fun tokens(line: CartHelpLine, keys: CartHelpKeys, width: Int) {
        if (line.rawKey) {
            token(line.key, 0, if (line.role == CartHelpLine.FAINT) FAINT else Cart.GOLD, cap = false)
            return
        }
        keys.split(line.key)
        var x = 0
        for (i in 0 until keys.size) {
            val cap = keys.cap(i)
            val s = keys.text[i]
            val w = CartFont.width(s) + if (cap) CAP_PAD else 0
            if (i > 0) x += if (keys.glued(i)) GLUE else TOKEN_GAP
            if (x > 0 && x + w > width) { endLine(TOKEN_LINE); x = 0 }
            token(s, x, if (cap) capColour(s) else if (punctuation(s)) Cart.FOG else Cart.BONE, cap)
            x += w
        }
    }

    /** The view chords: each binding's cap and the view it shows, as many to a line as fit. */
    private fun chords(pairs: Array<String>, width: Int) {
        var x = 0
        var i = 0
        while (i + 1 < pairs.size) {
            val keys = pairs[i].uppercase()
            val name = pairs[i + 1].uppercase()
            val capWidth = CartFont.width(keys) + CAP_PAD
            val w = capWidth + TOKEN_GAP + CartFont.width(name)
            if (x > 0 && x + w > width) { endLine(TOKEN_LINE); x = 0 }
            token(keys, x, capColour(keys), cap = true)
            token(name, x + capWidth + TOKEN_GAP, Cart.BONE, cap = false)
            x += w + CHORD_GAP
            i += 2
        }
        endLine(LINE)
    }

    private fun punctuation(s: String): Boolean {
        for (ch in s) if (ch.isLetterOrDigit()) return false
        return true
    }

    // ---- reading ----------------------------------------------------------------------------------------------

    /** Row of line [line] from the top of the page; the page's [height] past the last line. */
    fun top(line: Int): Int = if (line >= lines) height else lineY[maxOf(0, line)]

    /** The largest scroll worth having in a view [viewHeight] rows tall: the first that shows the page's end. */
    fun maxScroll(viewHeight: Int): Int {
        if (viewHeight != scrollFor) {
            scrollFor = viewHeight
            var s = 0
            while (s < lines - 1 && height - lineY[s] > viewHeight) s++
            scrollMax = s
        }
        return scrollMax
    }

    /** The rightmost column line [line] draws on, counted from the page's left edge; -1 for an empty line. */
    fun right(line: Int): Int {
        var right = if (lineText[line].isEmpty()) -1 else lineX[line] + CartFont.width(lineText[line]) - 1
        for (t in lineToken[line] until lineToken[line + 1]) {
            right = maxOf(right, tokenX[t] + CartFont.width(tokenText[t]) + (if (tokenCap[t]) CAP_PAD else 0) - 1)
        }
        return right
    }

    /** Everything line [line] says, caps first, for tests. */
    fun words(line: Int): String = buildString {
        for (t in lineToken[line] until lineToken[line + 1]) append(if (tokenCap[t]) "[${tokenText[t]}]" else tokenText[t]).append(' ')
        append(lineText[line])
    }.trim()

    /** The section line [line] belongs to, or -1 above the first heading. */
    fun sectionOf(line: Int): Int = if (lines == 0) -1 else lineSection[line.coerceIn(0, lines - 1)]

    fun sectionLine(section: Int): Int = sectionLine[section]

    /** The last line that is wholly in a view [viewHeight] rows tall whose first line is [scroll]. */
    fun lastVisible(scroll: Int, viewHeight: Int): Int {
        var i = scroll
        while (i + 1 < lines && lineY[i + 1] - lineY[scroll] + GLYPH <= viewHeight) i++
        return i
    }

    /**
     * Draws the lines that are wholly inside the view: [x], [y] is the view's top left (the text's top row; caps
     * reach one row above it), [viewHeight] its rows. Line [scroll] is at the top, moved down by [slide] rows while
     * a scroll is still arriving. Only the first [reveal] lines in view are drawn.
     */
    fun draw(p: Px, x: Int, y: Int, viewHeight: Int, scroll: Int, slide: Int, reveal: Int) {
        if (lines == 0) return
        val origin = lineY[scroll.coerceIn(0, lines - 1)] - slide
        var i = scroll.coerceIn(0, lines - 1)
        while (i > 0 && lineY[i - 1] >= origin) i--
        var shown = 0
        while (i < lines) {
            val ly = lineY[i] - origin
            if (ly + GLYPH > viewHeight) break
            if (ly >= 0) {
                if (shown++ >= reveal) break
                val yy = y + ly
                for (t in lineToken[i] until lineToken[i + 1]) {
                    if (tokenCap[t]) p.cap(x + tokenX[t], yy - 1, tokenText[t], tokenColor[t])
                    else p.text(tokenText[t], x + tokenX[t], yy, tokenColor[t])
                }
                val s = lineText[i]
                if (s.isNotEmpty()) {
                    p.text(s, x + lineX[i], yy, lineColor[i])
                    if (lineHeading[i]) {
                        val from = lineX[i] + p.textWidth(s) + RULE_GAP
                        p.rect(x + from, yy + 3, width - from, 1, Cart.SLATE)
                    }
                }
            }
            i++
        }
    }

    companion object {
        /** The pitch of running text, as everywhere in the look: 7-pixel letters, a row for tails, a row of air. */
        const val LINE = 9

        /** Rows a line needs to be wholly in view: the letters and their tails. */
        const val GLYPH = 8

        /** The pitch of a line of caps when another line of caps follows: caps are 9 rows and must not touch. */
        const val TOKEN_LINE = 11
        const val ENTRY_GAP = 4
        const val CONTINUED_GAP = 1
        const val SECTION_GAP = 9
        const val KEY_GAP = 9
        const val TOKEN_GAP = 3
        const val GLUE = 1
        const val CHORD_GAP = 9
        const val CAP_PAD = 4
        const val RULE_GAP = 5

        /** The longest line of text, in characters: beyond it the eye loses the next line's start. */
        const val MEASURE = 68
        const val KEY_MEASURE = 14

        /** Unavailable: quieter than fog, still readable on the page. */
        val FAINT: Int get() = Cart.mix(Cart.SLATE, Cart.FOG, 0.45f)

        /**
         * The widest a key may be and still sit beside its text: about a quarter of the page, and never more than
         * 14 letters, so on a wide canvas a short key is not left far from what it does.
         */
        fun keyLimit(width: Int): Int = minOf(14 * CartFont.ADVANCE + 1, width * 26 / 100)

        fun columns(width: Int): Int = maxOf(8, (width + 1) / CartFont.ADVANCE)

        fun colour(role: Int): Int = when (role) {
            CartHelpLine.QUIET -> Cart.FOG
            CartHelpLine.FAINT -> FAINT
            CartHelpLine.MARK -> Cart.GOLD
            CartHelpLine.ERROR -> Cart.ERROR
            else -> Cart.BONE
        }

        /** [Px.capColour] without a canvas: face buttons keep one colour each. */
        fun capColour(keys: String): Int = when (keys.substringAfterLast('+').trim()) {
            "A" -> Cart.lane(0)
            "B" -> Cart.lane(2)
            "X" -> Cart.lane(1)
            "Y" -> Cart.lane(3)
            else -> Cart.FOG
        }

        /**
         * Breaks [s] at spaces into lines of at most [columns] characters and hands each to [line]. A word longer
         * than a line is cut after a slash or hyphen when it has one in reach, otherwise where the line ends.
         */
        inline fun wrap(s: String, columns: Int, line: (String) -> Unit) {
            val n = s.length
            var i = 0
            var any = false
            while (i < n) {
                while (i < n && s[i] == ' ') i++
                if (i >= n) break
                var end = minOf(n, i + columns)
                if (end < n && s[end] != ' ') {
                    val space = s.lastIndexOf(' ', end - 1)
                    if (space > i) end = space
                    else {
                        var cut = end - 1
                        while (cut > i + columns / 2 && s[cut - 1] != '/' && s[cut - 1] != '-') cut--
                        if (cut > i + columns / 2) end = cut
                    }
                }
                var stop = end
                while (stop > i && s[stop - 1] == ' ') stop--
                line(s.substring(i, stop))
                any = true
                i = end
            }
            if (!any) line("")
        }
    }
}
