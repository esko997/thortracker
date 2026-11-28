package org.thortracker.ui.cart

/**
 * One fitted string, remembered until its source or its room changes, so a draw that changes nothing builds no
 * strings. The source is compared by identity: callers pass strings they keep.
 */
internal class PatternFitted {
    private var source: String? = null
    private var room = -1
    private var out = ""

    fun of(p: Px, s: String, width: Int): String {
        if (s !== source || width != room) {
            source = s
            room = width
            out = p.fit(s, width)
        }
        return out
    }
}

/**
 * Lines of text prepared once and drawn every frame, each with its place and colour. The Pattern view's inspector
 * and pattern panel fill one when what they describe changes, and wrap sentences into it.
 */
internal class PatternTextBlock {
    private val text = ArrayList<String>()
    private var xs = IntArray(32)
    private var ys = IntArray(32)
    private var colors = IntArray(32)

    /** Where the next line goes, relative to the block's top. */
    var y = 0

    val size: Int get() = text.size

    fun clear() {
        text.clear()
        y = 0
    }

    /** Adds one line at the current [y] and moves down a line. */
    fun line(s: String, color: Int, x: Int = 0) {
        put(s, color, x, y)
        y += LINE
    }

    /** Adds a line at an exact place without moving [y]. */
    fun put(s: String, color: Int, x: Int, y: Int) {
        val i = text.size
        if (i == xs.size) {
            xs = xs.copyOf(i * 2)
            ys = ys.copyOf(i * 2)
            colors = colors.copyOf(i * 2)
        }
        text += s
        xs[i] = x
        ys[i] = y
        colors[i] = color
    }

    /**
     * Adds [s] broken at spaces into lines of [cols] characters, at most [max] lines; the last ends in an ellipsis
     * when text was left over. The first line starts [indent] pixels in (beside a thumbnail) and is that much shorter.
     */
    fun wrapped(s: String, color: Int, cols: Int, max: Int, indent: Int = 0) {
        var count = 0
        var line = StringBuilder()
        var room = cols - (indent + CartFont.ADVANCE - 1) / CartFont.ADVANCE
        var cut = false
        fun flush() {
            put(line.toString(), color, if (count == 0) indent else 0, y)
            y += LINE
            count++
            line = StringBuilder()
            room = cols
        }
        for (word in s.split(' ')) {
            if (word.isEmpty()) continue
            var rest = word
            while (true) {
                val need = if (line.isEmpty()) rest.length else line.length + 1 + rest.length
                if (need <= room) {
                    if (line.isNotEmpty()) line.append(' ')
                    line.append(rest)
                    break
                }
                if (line.isNotEmpty()) {
                    if (count == max - 1) { cut = true; break }
                    flush()
                    continue
                }
                // A word longer than a whole line is cut where the line ends.
                if (room < 2 || count == max - 1) { cut = true; break }
                line.append(rest, 0, room)
                rest = rest.substring(room)
                flush()
            }
            if (cut) break
        }
        if (cut) {
            // Room for the ellipsis: drop the last character when the line is full.
            if (line.length >= room && line.isNotEmpty()) line.setLength(maxOf(0, room - 1))
            line.append('…')
        }
        if (line.isNotEmpty()) flush()
    }

    /** Draws the lines whose whole height is above [limit], with the block's top-left at ([x], [top]). */
    fun draw(p: Px, x: Int, top: Int, limit: Int) {
        for (i in text.indices) {
            val ly = top + ys[i]
            if (ly + CartFont.HEIGHT > limit) continue
            p.text(text[i], x + xs[i], ly, colors[i])
        }
    }

    companion object {
        /** The pitch of running text: the 7-pixel letters and two pixels of leading. */
        const val LINE = 9
    }
}
