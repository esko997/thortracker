package org.thortracker.ui

import org.thortracker.editor.Hint
import org.thortracker.editor.ViewKind
import org.thortracker.input.Keymap
import org.thortracker.input.Keys
import org.thortracker.system.SoundSystem

/**
 * The chords of one held layer of modifiers in one view, as the footer and the chord overlay show them: worked out
 * once when the layer, the view, the bindings or the song's system change, and then only read, so a frame that
 * draws them builds nothing. Host controls come first, as in the footer; view chords for views the system lacks
 * are left out.
 */
internal class LayerChords(modifiers: Set<Int>, val view: ViewKind, keymap: Keymap, val system: SoundSystem) {
    /** The footer's hints: whole chords ("L2+R2+A", "Song on other"). */
    val hints: List<Hint>

    /** Each chord's button alone ("A", "↑") and what it does, for the overlay, whose title names the held layer. */
    val buttons: Array<String>
    val texts: Array<String>
    val count: Int get() = buttons.size

    /** "With L2+R2 held". */
    val title: String = "With ${Keymap.modifiersLabel(modifiers)} held"

    /** A line under the chords of the two-trigger layer: letting go early is the tap that opens the Views menu. */
    val note: String? = if (modifiers.size == 2 && Keys.BUTTON_L2 in modifiers && Keys.BUTTON_R2 in modifiers)
        "Tap L2+R2 alone for the Views menu" else null

    init {
        val chords = keymap.chords(modifiers, view)
            .filter { (c, _) -> c.shows == null || c.shows in system.views }
            .sortedBy { (c, _) -> if (c.host) 0 else 1 }
        hints = if (chords.isEmpty() && modifiers.size > 1) listOf(Hint(Keymap.modifiersLabel(modifiers), "No chord: release one"))
        else chords.map { (c, b) -> Hint(Keymap.label(b), c.short) }
        buttons = Array(chords.size) { Keymap.buttonName(chords[it].second.button) }
        texts = Array(chords.size) { chords[it].first.short }
    }
}

/**
 * The chord overlay in the original looks: a panel over the view listing every chord of the held layer as key
 * badges and what they do, in columns when one is not enough. Their hint bar fits only some of a layer's chords.
 * Everything it measures is kept until the chords or the pane's size change.
 */
internal class ClassicChordOverlay {
    private var laid: LayerChords? = null
    private var laidW = -1f
    private var laidH = -1f
    private var laidUnit = -1f
    private var columns = 1
    private var rows = 0
    private var columnW = 0f
    private var shown = emptyArray<String>()
    private val panel = Rect()

    fun draw(c: Surface, ink: Ink, chords: LayerChords, width: Float, height: Float) {
        val size = ink.unit * 0.95f
        val rowH = ink.unit * 2.1f
        val pad = ink.unit * 1.2f
        val titleH = ink.unit * 2.4f
        if (chords !== laid || width != laidW || height != laidH || ink.unit != laidUnit) {
            laid = chords; laidW = width; laidH = height; laidUnit = ink.unit
            var widest = 0f
            for (i in 0 until chords.count) widest = maxOf(widest, ink.hintWidth(chords.buttons[i], chords.texts[i], size))
            val noteH = if (chords.note != null) rowH else 0f
            val fitRows = maxOf(1, ((height - 2 * pad - titleH - noteH - 2 * pad) / rowH).toInt())
            columns = maxOf(1, (chords.count + fitRows - 1) / fitRows)
            if (columns == 1 && chords.count > 5 && 2 * widest + 3 * pad <= width - 2 * pad) columns = 2
            rows = (chords.count + columns - 1) / columns
            columnW = minOf(widest, (width - 4 * pad - (columns - 1) * pad) / columns)
            // A badge is never cut; what it does gives way.
            shown = Array(chords.count) { i ->
                val room = columnW - (ink.hintWidth(chords.buttons[i], "", size))
                ink.fit(chords.texts[i], maxOf(0f, room), size)
            }
            val w = maxOf(columns * columnW + (columns - 1) * pad, ink.labelWidth(chords.title, size * 1.1f, true),
                chords.note?.let { ink.labelWidth(it, size) } ?: 0f) + 2 * pad
            val h = titleH + rows * rowH + noteH + pad
            panel.set((width - w) / 2f, (height - h) / 2f, (width + w) / 2f, (height + h) / 2f)
        }
        c.fillRect(0f, 0f, width, height, Palette.alpha(ink.palette.BG, 0x90))
        ink.round(c, panel, ink.dp(6f), ink.palette.BG)
        ink.outline(c, panel, ink.palette.FOCUS_ACCENT, ink.dp(1.5f), ink.dp(6f))
        ink.label(c, chords.title, panel.left + pad, panel.top, titleH, ink.palette.TEXT, true, size * 1.1f)
        val top = panel.top + titleH
        for (i in 0 until chords.count) {
            val col = i / rows
            val row = i % rows
            ink.hint(c, chords.buttons[i], shown[i], panel.left + pad + col * (columnW + pad), top + row * rowH, rowH, size)
        }
        chords.note?.let { ink.label(c, it, panel.left + pad, top + rows * rowH, rowH, ink.palette.DIM, size = size) }
    }
}
