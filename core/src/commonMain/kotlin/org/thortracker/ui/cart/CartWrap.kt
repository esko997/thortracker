package org.thortracker.ui.cart

/**
 * Text broken into lines of a whole number of columns, kept until the text or the width changes, so a frame that
 * changes neither builds no strings. It knows nothing about what shows it: any Cartridge screen with a paragraph
 * to set can keep one.
 *
 * Every character is kept. A line breaks after the last space that fits, and that space stays at the end of its line
 * where it draws nothing; a word longer than a whole line (an id, a URL) is cut where the line ends; a line break in
 * the text starts a new line, and an empty paragraph is an empty line. Joined together, the lines of a paragraph are
 * the paragraph again, so source text keeps its indentation and nothing is lost to the wrapping.
 */
internal class CartWrap {
    private val lines = ArrayList<String>()
    private var source: String? = null
    private var columns = -1

    /** How many lines the text takes. */
    val size: Int get() = lines.size

    fun line(index: Int): String = lines[index]

    /**
     * Wraps [text] into lines of at most [columns] characters (a trailing space may hang past the last column).
     * [text] is compared by identity, so pass the string that is kept. Returns true when it wrapped anew.
     */
    fun of(text: String?, columns: Int): Boolean {
        if (text === source && columns == this.columns) return false
        source = text
        this.columns = columns
        lines.clear()
        if (text.isNullOrEmpty()) return true
        val cols = columns.coerceAtLeast(1)
        var start = 0
        while (start <= text.length) {
            val stop = text.indexOf('\n', start).let { if (it < 0) text.length else it }
            if (stop == start) lines += "" else paragraph(text, start, stop, cols)
            start = stop + 1
        }
        return true
    }

    fun clear() {
        lines.clear()
        source = null
        columns = -1
    }

    private fun paragraph(text: String, from: Int, to: Int, cols: Int) {
        var start = from
        while (start < to) {
            var end = minOf(to, start + cols)
            if (end < to) {
                if (text[end] != ' ') {
                    // The line is full in the middle of a word: go back to the space before it, if there is one.
                    var space = end - 1
                    while (space > start && text[space] != ' ') space--
                    if (space > start) end = space
                    // Never between the two halves of one character.
                    else if (text[end - 1].isHighSurrogate() && text[end].isLowSurrogate() && end - 1 > start) end--
                }
                // The spaces at a break hang off the end of the line, so the next line starts on a word.
                while (end < to && text[end] == ' ') end++
            }
            lines += text.substring(start, end)
            start = end
        }
    }

    companion object {
        /** The length of the longest paragraph of [text]: the columns it would need to be set without wrapping. */
        fun longest(text: String): Int {
            var best = 0
            var run = 0
            for (ch in text) {
                if (ch == '\n') run = 0 else if (++run > best) best = run
            }
            return best
        }
    }
}
