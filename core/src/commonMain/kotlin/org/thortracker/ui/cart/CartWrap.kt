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
        clipMax = -1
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
        clipMax = -1
    }

    /** What the line at [index] says, or nothing past the last line. */
    fun lineOr(index: Int): String = if (index < lines.size) lines[index] else ""

    private var clipMax = -1
    private var clipFirst = -1

    /**
     * Sets [text] on at most [max] lines for a box that shows only so much: [firstColumns] characters on the first
     * line, [columns] on the others. A line breaks at the last space that fits, or where it ends in a word longer
     * than a line; the space is dropped and the next line starts on a word. Text left over after the last line ends
     * it at a space with room for an ellipsis, the [trim] characters before the ellipsis dropped. Unlike [of], the
     * text is compared by equality, so a caller may pass a string it rebuilt. Returns true when it set the text anew.
     */
    fun clip(text: String, columns: Int, max: Int, firstColumns: Int = columns, trim: String = CLIP_TRIM): Boolean {
        if (clipMax == max && columns == this.columns && firstColumns == clipFirst && text == source) return false
        source = text
        this.columns = columns
        clipMax = max
        clipFirst = firstColumns
        lines.clear()
        var rest = text
        var room = firstColumns.coerceAtLeast(2)
        while (rest.isNotEmpty() && lines.size < max) {
            if (rest.length <= room) { lines += rest; break }
            if (lines.size == max - 1) {
                var end = rest.lastIndexOf(' ', room - 1)
                if (end <= 0) end = room - 1
                lines += rest.substring(0, end).trimEnd { it in trim } + "…"
                break
            }
            var cut = rest.lastIndexOf(' ', room)
            if (cut <= 0) cut = room
            lines += rest.substring(0, cut)
            rest = rest.substring(cut).trimStart()
            room = columns.coerceAtLeast(2)
        }
        return true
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
        /** What [clip] drops before an ellipsis: a sentence cut short ends on a word, not on a comma. */
        const val CLIP_TRIM = " ,;:."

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
