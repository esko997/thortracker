package org.thortracker.system.cbm

import org.thortracker.editor.Action
import org.thortracker.editor.Hint
import org.thortracker.editor.NameEdit
import org.thortracker.editor.ViewController
import org.thortracker.system.fm.FmControls
import org.thortracker.system.panel.FocusMap
import org.thortracker.system.panel.MusicalPanelMode
import org.thortracker.system.panel.SoundFocus

/**
 * The VIC-20 / TED Sound face's controller. Fields: -1 the mode tab, [STRIP_FIELD] the slot strip, 1 the name, 2..
 * the chip's musical controls (the Listen lane among them). The D-pad follows the screen ([SOUND_MAPS]): Up and Down
 * move between the header, the strip and the controls, Left and Right along a row, picking the sound on the strip.
 * L1/R1 pick the previous or next sound from anywhere, on both faces. Edit+direction changes what is focused; on the
 * name Edit+Left/Right moves the letter cursor and Edit+Up/Down changes the letter.
 */
internal object CbmSoundFace {
    /** The slot strip's field on the Sound face (Advanced keeps its Slot row 0, which the strip draws). */
    const val STRIP_FIELD = -3

    private const val COARSE = FmControls.COARSE

    /**
     * The Sound face as the Cartridge draws it, by how many controls the sound has (3 on the VIC, 4 for a TED tone,
     * 5 for a TED sample): the name and the mode tab across the header, the strip, then the controls in one row of
     * equal widths under the machine's screen.
     */
    private val SOUND_MAPS = Array(6) { n ->
        val map = FocusMap.Builder()
            .at(SoundFocus.key(1), 0, 0, 70).at(SoundFocus.key(-1), 0, 70, FocusMap.WIDTH)
            .at(SoundFocus.key(STRIP_FIELD), 1, 0, FocusMap.WIDTH, selector = true)
        if (n > 0) map.across(SoundFocus.key(2), SoundFocus.key(1), n, 2)
        map.build()
    }

    internal fun soundMap(v: ViewController): FocusMap = SOUND_MAPS[controls(v).size.coerceIn(0, SOUND_MAPS.size - 1)]

    /** Whether the cursor is on the slot strip, on either face. */
    fun onStrip(v: ViewController): Boolean = if (friendly(v)) v.state.instField == STRIP_FIELD else v.state.instField == 0

    private val defaults = Array(CbmSystem.SLOTS) { defaultCbmInstrument(it + 1) }
    fun panel(v: ViewController) = v.state.soundPanel("cbm")
    fun friendly(v: ViewController) = !panel(v).advanced
    fun shown(v: ViewController) = CbmInstrumentView.sound(v.session.song, v.state) ?: defaults[v.state.instrument.coerceIn(1, CbmSystem.SLOTS) - 1]
    fun controls(v: ViewController) = CbmSoundMacros.controls(v.session.song.cbm.chip, shown(v))
    fun settle(v: ViewController) {
        val st = v.state
        st.textPos = st.textPos.coerceIn(0, CbmInstrumentView.NAME_MAX - 1)
        if (friendly(v)) {
            st.instField = st.instField.coerceIn(STRIP_FIELD, controls(v).size + 1)
            if (st.instField == -2) st.instField = STRIP_FIELD
            if (st.instField == 0) st.instField = 2
        }
    }
    fun selectMode(v: ViewController, advanced: Boolean, focus: Boolean = false) {
        MusicalPanelMode.select(v, panel(v), advanced, focus)
        settle(v)
    }
    fun moveSlot(v: ViewController, delta: Int) {
        val field = v.state.instField
        panel(v).invalidate()
        if (v.editHeld) { v.useEdit(); panel(v).editBlocked = true }
        CbmInstrumentView.moveSlot(v, delta)
        // The cursor stays where it is: on Sound the same field, on Advanced's mode tab the tab (the rows keep theirs).
        if (friendly(v) || field < 0) { v.state.instField = field; settle(v) }
    }
    fun maximum(v: ViewController, c: CbmSoundControl): Int {
        val ins = shown(v)
        return CbmSoundMacros.maximum(c, v.session.song.cbm, ins)
    }
    fun value(v: ViewController, c: CbmSoundControl): Int? {
        val ins = shown(v)
        return CbmSoundMacros.value(c, v.session.song.cbm, ins,
            CbmInstrumentView.listenChannel(v.session.song, v.state, ins))
    }
    private fun blockEdit(v: ViewController) {
        if (v.editHeld) { v.useEdit(); panel(v).editBlocked = true }
    }
    fun set(v: ViewController, c: CbmSoundControl, n: Int, original: CbmInstrument? = null): Boolean {
        if (!CbmSoundMacros.enabled(c, v.session.song.cbm, shown(v))) return false
        if (c == CbmSoundControl.LANE) {
            panel(v).invalidate()
            v.state.listenChannel = n.coerceIn(0, maximum(v, c))
            if (v.editHeld) { v.useEdit(); panel(v).editBlocked = true }
            if (v.auditionHeld) CbmInstrumentView.audition(v)
            return false
        }
        val changed = v.session.editCbmInstrument(v.state.instrument, "Set ${c.label}") {
            CbmSoundMacros.set(c, v.session.song.cbm, original ?: it, n)
        }
        if (changed) {
            heard(v)
            if (c == CbmSoundControl.VOICE) { panel(v).invalidate(); blockEdit(v); settle(v) }
        }
        return changed
    }
    /**
     * The edit gesture's guard in either face, and all of Sound: bare directions move the cursor as [SOUND_MAPS] lay
     * the face out (picking the sound on the strip); Edit+direction switches the mode, moves the letter cursor
     * (Left/Right) or changes the letter (Up/Down), steps the slot (Up/Down by eight), or shapes the control.
     */
    fun direction(v: ViewController, dx: Int, dy: Int): Boolean {
        val p = panel(v)
        val st = v.state
        if (p.editBlocked && v.editHeld) { v.useEdit(); return true }
        if (p.advanced) return false
        if (v.editHeld) {
            v.useEdit()
            when (st.instField) {
                -1 -> if (dx != 0) selectMode(v, dx > 0, true)
                STRIP_FIELD -> { val d = dx - COARSE * dy; if (d != 0) stepSlot(v, d) }
                1 -> if (dx != 0) st.textPos = (st.textPos + dx).coerceIn(0, CbmInstrumentView.NAME_MAX - 1)
                    else v.session.editCbmInstrument(st.instrument, "Rename sound") {
                        it.copy(name = NameEdit.edit(it.name, st.textPos, dy, CbmInstrumentView.NAME_MAX))
                    }
                else -> controls(v).getOrNull(st.instField - 2)?.let { c ->
                    if (dx == 0 && c == CbmSoundControl.LANE) return@let
                    val current = value(v, c)
                    set(v, c, ((current ?: if (dx + dy < 0) maximum(v, c) + 1 else -1) + dx + dy).coerceIn(0, maximum(v, c)))
                }
            }
            return true
        }
        if (dx != 0 && st.instField == STRIP_FIELD) { stepSlot(v, dx); return true }
        val next = SoundFocus.move(soundMap(v), p, SoundFocus.key(st.instField), dx, dy)
        if (next != SoundFocus.NONE) {
            st.instField = SoundFocus.field(next)
            st.textPos = 0
        }
        return true
    }

    /** The strip's own slot step: navigation, so a held Edit goes on stepping rather than being used up. */
    private fun stepSlot(v: ViewController, delta: Int) {
        panel(v).invalidate()
        CbmInstrumentView.moveSlot(v, delta)
        v.state.instField = STRIP_FIELD
        settle(v)
    }

    fun heard(v: ViewController) {
        if (v.auditionHeld || v.editHeld) CbmInstrumentView.audition(v)
    }
    fun command(v: ViewController, a: Action): Boolean {
        // L1/R1 pick the previous or next sound from anywhere, on both faces, as they pick the channel in the Pattern view.
        if (a == Action.PREV_CHANNEL || a == Action.NEXT_CHANNEL) {
            moveSlot(v, if (a == Action.NEXT_CHANNEL) 1 else -1)
            return true
        }
        if (!friendly(v)) return false
        if (panel(v).editBlocked && v.editHeld) { v.useEdit(); return true }
        val slot = v.state.instrument
        when (a) {
            Action.COPY -> v.session.copyCbmInstrument(slot)
            Action.PASTE -> {
                panel(v).invalidate()
                v.session.pasteCbm(slot, null)
                blockEdit(v)
                settle(v)
            }
            Action.CUT -> {
                panel(v).invalidate()
                v.session.copyCbmInstrument(slot)
                v.session.setCbmInstrument(slot, null, "Cut sound")
                blockEdit(v)
                settle(v)
            }
            Action.DUPLICATE -> {
                val ins = CbmInstrumentView.sound(v.session.song, v.state) ?: return true
                if (slot < CbmSystem.SLOTS) { v.session.setCbmInstrument(slot + 1, ins.copy(name = (ins.name + "+").take(CbmInstrumentView.NAME_MAX)), "Duplicate sound"); moveSlot(v, 1) }
            }
            else -> return false
        }
        return true
    }
    /** Most important first, for a footer with room for three or four: move, change, the sound, Listen. */
    fun hints(v: ViewController, h: MutableList<Hint>) {
        val st = v.state
        val friendly = friendly(v)
        when {
            st.instField == STRIP_FIELD && friendly -> {
                h += Hint(v.lr(), "Sound")
                h += Hint(v.ud(), "Move")
                h += Hint(v.k(Action.EDIT), if (CbmInstrumentView.sound(v.session.song, st) == null) "Make a sound here" else "Use for entry")
                h += Hint(v.k(Action.CLEAR), "Empty the slot")
            }
            st.instField == -1 -> {
                h += Hint(v.keys.dpad(), "Move")
                h += Hint(v.editLr(), "Sound / Advanced")
                h += Hint(v.channels(), "Sound")
            }
            st.instField == 1 -> {
                h += Hint(v.keys.dpad(), "Move")
                h += Hint(v.editUd(), "Change letter")
                h += Hint(v.editLr(), "Letter cursor")
                h += Hint(v.k(Action.CLEAR), "Delete letter")
            }
            else -> {
                h += Hint(v.keys.dpad(), "Move")
                h += Hint(if (controls(v).getOrNull(st.instField - 2) == CbmSoundControl.LANE) v.editLr() else v.keys.held(Action.EDIT, v.keys.dpad()), "Shape sound")
                h += Hint(v.channels(), "Sound")
            }
        }
        h += Hint(v.k(Action.AUDITION), "Listen")
        h += Hint(v.octaves(), "Listen pitch")
        h += Hint(v.copyPaste(), "Copy/paste sound")
    }
}
