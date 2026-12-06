package org.thortracker.ui.cart

import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.editor.ViewController
import org.thortracker.editor.patternAt
import org.thortracker.input.Keymap
import org.thortracker.model.Scale
import org.thortracker.model.Song
import org.thortracker.model.Songs
import org.thortracker.ui.PaneView

/**
 * The pattern's panel, over the top right of the grid: its editor-only root and scale (a one-octave strip of keys
 * lights the scale's notes; tap a key for the root), its length, Fit, and on several-column systems the effect
 * columns shown on the cursor's channel. The pointer marks the row the controller is on
 * ([org.thortracker.editor.ViewState.scaleField]). It calls the same controller methods as the original panel.
 */
internal class CartPatternPanel(private val v: PaneView) {
    private val note = PatternTextBlock()
    private var title = ""
    private var scaleLabel = ""
    private var kindLabel = ""
    private var lengthLabel = ""
    private var fitLabel = ""
    private var columnsLabel = ""
    private var firstKeys = ""
    private var firstText = ""
    private var secondKeys = ""
    private var secondText = ""

    private var seenSong: Song? = null
    private var seenOrder = -1
    private var seenChannel = -1
    private var seenShown = -1
    private var seenFit = false
    private var seenWidth = -1
    private var seenRoom = -1
    private var seenKeymap: Keymap? = null

    fun draw(p: Px, bottom: Int, hits: HitMap, multi: Boolean) {
        val s = v.session.song
        val st = v.state
        val ctl = v.controller
        val scale = ctl.patternScale
        val tuned = s.tuning != null
        val w = minOf(WIDTH, p.w - 8)
        val x = p.w - w - 4
        val y = CartPatternLayout.HEADER + 2
        val rows = if (multi) 5 else 4
        val noteTop = y + 17 + rows * ROW + 1
        // The explanation takes the lines that fit above the footer, so the panel never leaves the view.
        val room = (bottom - 2 - (noteTop + 4 + 13 + 5)) / PatternTextBlock.LINE
        val onFit = st.scaleField == ViewController.SCALE_FIT_FIELD
        val shown = if (multi) ctl.shownColumns(st.channel) else 0
        if (s !== seenSong || st.order != seenOrder || st.channel != seenChannel || shown != seenShown || onFit != seenFit ||
            w != seenWidth || room != seenRoom || v.keymap !== seenKeymap) {
            seenSong = s; seenOrder = st.order; seenChannel = st.channel; seenShown = shown; seenFit = onFit
            seenWidth = w; seenRoom = room; seenKeymap = v.keymap
            build(p, s, w, room, multi, onFit)
        }
        val h = noteTop + note.y + 4 + 13 + 5 - y
        p.frame(x, y, w, h, Cart.DUSK, Cart.GOLD)
        hits.add(CartPatternPainter.HIT_PANEL, x, y, w, h)

        p.text(title, x + 7, y + 5, Cart.BONE)
        p.textRight(scaleLabel, x + w - 7, y + 5, Cart.GOLD)

        val cx = x + CONTROLS
        val right = x + w - 7
        var ry = y + 17

        // Root: a one-octave strip lighting the scale's pitch classes, the root in gold.
        rowLabel(p, hits, x, ry, w, "ROOT", 0, ROW_ROOT)
        val kw = (right - cx + 1) / 12
        for (k in 0 until 12) {
            val kx = cx + k * kw
            val black = BLACK_KEYS[k]
            val inScale = scale.kind.hasInterval(k - scale.root) && !scale.isChromatic
            val root = k == scale.root
            p.rect(kx, ry, kw - 1, 13, if (root && scale.isChromatic) Cart.FOG else Cart.INK)
            p.rect(kx + 1, ry + 1, kw - 3, 11, when {
                root && !scale.isChromatic -> Cart.GOLD
                inScale -> if (black) Cart.FOG else Cart.BONE
                else -> if (black) Cart.NIGHT else Cart.DEEP
            })
            val name = if (kw - 3 >= 2 * CartFont.ADVANCE - 1) Scale.ROOT_NAMES[k] else if (black) "#" else Scale.ROOT_NAMES[k]
            p.text(name, kx + (kw - 1 - p.textWidth(name) + 1) / 2, ry + 3, if (inScale || root && !scale.isChromatic) Cart.ON_ACCENT else if (black) Cart.SLATE else Cart.FOG)
            hits.add(KEY + k, kx, ry - 1, kw, ROW)
        }
        ry += ROW

        rowLabel(p, hits, x, ry, w, "SCALE", 1, ROW_SCALE)
        stepper(p, hits, cx, right, ry, kindLabel, Cart.BONE, SCALE_PREV, SCALE_NEXT)
        ry += ROW

        rowLabel(p, hits, x, ry, w, "LENGTH", 2, ROW_LENGTH)
        stepper(p, hits, cx, right, ry, lengthLabel, if (ctl.patternLength < Songs.ROWS) Cart.GOLD else Cart.BONE, LENGTH_PREV, LENGTH_NEXT)
        ry += ROW

        // Fit: nudge the played notes of tonal channels onto the scale (one undo step).
        rowLabel(p, hits, x, ry, w, "NOTES", ViewController.SCALE_FIT_FIELD, ROW_FIT)
        val canFit = !scale.isChromatic && !tuned
        p.chip(cx, ry, right - cx, canFit, Cart.SLATE)
        p.text(fitLabel, cx + (right - cx - p.textWidth(fitLabel)) / 2, ry + 3, if (canFit) (if (Cart.light) Cart.ON_ACCENT else Cart.BONE) else Cart.FOG)
        hits.add(FIT, cx, ry - 1, right - cx, ROW)
        ry += ROW

        // Columns (several-column systems): the effect columns shown on the cursor's channel, this display only.
        if (multi) {
            rowLabel(p, hits, x, ry, w, "COLUMNS", ViewController.SCALE_COLUMNS_FIELD, ROW_COLUMNS)
            stepper(p, hits, cx, right, ry, columnsLabel, Cart.lane(st.channel), COLUMNS_PREV, COLUMNS_NEXT)
            ry += ROW
        }

        note.draw(p, x + 7, noteTop, bottom)
        val by = noteTop + note.y + 4
        var hx = x + 7
        hx += p.cap(hx, by + 2, firstKeys, p.capColour(firstKeys)) + 3
        p.text(firstText, hx, by + 3, Cart.BONE)
        hx += p.textWidth(firstText) + 7
        hx += p.cap(hx, by + 2, secondKeys, p.capColour(secondKeys)) + 3
        p.text(secondText, hx, by + 3, Cart.BONE)
        val doneW = p.textWidth("DONE") + 10
        p.chip(right - doneW, by, doneW, true, Cart.SLATE)
        p.text("DONE", right - doneW + 5, by + 3, Cart.BONE)
        hits.add(DONE, right - doneW - 2, by - 2, doneW + 4, 17)
    }

    /** A row's label, with the pointer and gold when the controller is on it. The whole row is its touch target. */
    private fun rowLabel(p: Px, hits: HitMap, x: Int, y: Int, w: Int, label: String, field: Int, id: Int) {
        val focused = v.state.scaleField == field
        if (focused) p.text("►", x + 6 + p.blink, y + 3, if (v.controllerFocused) Cart.GOLD else Cart.FOG)
        p.text(label, x + 14, y + 3, if (focused) Cart.GOLD else Cart.BONE)
        hits.add(id, x + 2, y - 1, w - 4, ROW)
    }

    /** Previous / value / next: two arrow buttons with the value between them. */
    private fun stepper(p: Px, hits: HitMap, left: Int, right: Int, y: Int, value: String, color: Int, prev: Int, next: Int) {
        p.chip(left, y, ARROW, false)
        p.text("◀", left + 5, y + 3, Cart.BONE)
        p.chip(right - ARROW, y, ARROW, false)
        p.text("▶", right - ARROW + 5, y + 3, Cart.BONE)
        p.text(value, left + (right - left - p.textWidth(value)) / 2, y + 3, color)
        hits.add(prev, left - 2, y - 1, ARROW + 6, ROW)
        hits.add(next, right - ARROW - 4, y - 1, ARROW + 6, ROW)
    }

    /** A touch that ended on target [id] of the panel. */
    fun tap(id: Int) {
        val ctl = v.controller
        val st = v.state
        when (id) {
            in KEY until KEY + 12 -> ctl.stepScale(0, (id - KEY) - ctl.patternScale.root)
            SCALE_PREV -> ctl.stepScale(1, -1)
            SCALE_NEXT -> ctl.stepScale(1, 1)
            LENGTH_PREV -> ctl.stepLength(-1)
            LENGTH_NEXT -> ctl.stepLength(1)
            DONE -> ctl.closeScalePanel()
            FIT -> ctl.fitPatternToScale()
            COLUMNS_PREV -> ctl.stepShownColumns(-1)
            COLUMNS_NEXT -> ctl.stepShownColumns(1)
            ROW_ROOT -> st.scaleField = 0
            ROW_SCALE -> st.scaleField = 1
            ROW_LENGTH -> st.scaleField = 2
            ROW_FIT -> st.scaleField = ViewController.SCALE_FIT_FIELD
            ROW_COLUMNS -> st.scaleField = ViewController.SCALE_COLUMNS_FIELD
        }
    }

    private fun build(p: Px, s: Song, w: Int, room: Int, multi: Boolean, onFit: Boolean) {
        val st = v.state
        val ctl = v.controller
        val scale = ctl.patternScale
        val tuned = s.tuning != null
        val inner = w - 14
        val between = w - CONTROLS - 7 - 2 * ARROW - 8
        title = "PATTERN ${hex2(s.patternAt(st.order))}"
        scaleLabel = p.fit(scale.label.uppercase(), inner - p.textWidth(title) - 2 * CartFont.ADVANCE)
        kindLabel = p.fit(scale.kind.label.uppercase(), between)
        val length = ctl.patternLength
        lengthLabel = if (length < Songs.ROWS) "$length ROWS" else "$length ROWS (FULL)"
        fitLabel = p.fit(if (!scale.isChromatic && !tuned) "FIT NOTES TO ${scale.label.uppercase()}"
            else if (tuned) "FIT VIA MENU → TUNING" else "FIT NOTES: CHOOSE A SCALE", w - CONTROLS - 7 - 8)
        columnsLabel = ""
        if (multi) {
            val ch = st.channel
            val auto = st.effectColumns.getOrElse(ch) { 0 } == 0
            columnsLabel = p.fit("${s.system.channels[ch].name.uppercase()}: ${ctl.shownColumns(ch)} OF ${s.system.effectColumns(ch)}${if (auto) " (AUTO)" else ""}", between)
        }
        val help = s.system.help
        note.clear()
        if (room > 0) {
            note.wrapped((if (tuned) "The song tuning replaces this scale for ${help.tonalChannels} note edits (Menu → Tuning). "
                else "${help.tonalChannels.replaceFirstChar { it.uppercase() }} note edits land only on scale notes; ${help.untonalNote} ") +
                "Written notes stay until you edit them; the scale is not exported or heard. Length sets how many rows " +
                "every order using this pattern plays; later rows are hidden, not deleted.", Cart.FOG, (inner + 1) / CartFont.ADVANCE, room)
        }
        firstKeys = v.keymap.label(Action.EDIT).uppercase()
        firstText = if (onFit) "FIT" else "DONE"
        secondKeys = (if (onFit) v.keymap.label(Action.SCALE, st.kind) else v.keymap.label(Action.CLEAR)).uppercase()
        secondText = if (onFit) "CLOSE" else "RESET"
    }

    internal companion object {
        const val WIDTH = 280
        const val ROW = 16
        const val ARROW = 15

        /** From the panel's left edge to its controls: the pointer, the longest label and a gap. */
        const val CONTROLS = 14 + 7 * CartFont.ADVANCE + 4

        // Touch targets, all at or above CartPatternPainter.HIT_PANEL. Rows first: the buttons drawn on them win.
        const val ROW_ROOT = 30
        const val ROW_SCALE = 31
        const val ROW_LENGTH = 32
        const val ROW_FIT = 33
        const val ROW_COLUMNS = 34
        const val KEY = 40
        const val SCALE_PREV = 60
        const val SCALE_NEXT = 61
        const val LENGTH_PREV = 62
        const val LENGTH_NEXT = 63
        const val DONE = 64
        const val FIT = 65
        const val COLUMNS_PREV = 66
        const val COLUMNS_NEXT = 67

        /** Pitch classes on black piano keys, C = 0. */
        val BLACK_KEYS = booleanArrayOf(false, true, false, true, false, false, true, false, true, false, true, false)
    }
}
