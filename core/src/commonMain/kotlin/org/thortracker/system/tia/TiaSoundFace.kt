package org.thortracker.system.tia

import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.Hint
import org.thortracker.editor.NameEdit
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewState
import org.thortracker.system.fm.FmControls
import org.thortracker.system.panel.FocusMap
import org.thortracker.system.panel.MusicalPanelMode
import org.thortracker.system.panel.SoundFaceBinding
import org.thortracker.system.panel.SoundFocus

/**
 * The Atari 2600's Sound face. Fields: -1 the mode tab, [STRIP] the slot strip, 1 the name and 2+ the four musical
 * controls.
 *
 * The D-pad follows the screen ([SoundFocus], [SOUND_MAP]): Up and Down move between the header (name and mode tab),
 * the strip and the controls under the television; Left and Right move along a row and pick the sound on the strip.
 * L1/R1 pick the previous or next sound from anywhere, on both faces. Edit+direction changes what is focused: the
 * mode, a letter (Edit+Left/Right moves the letter cursor, Edit+Up/Down changes the letter), the slot
 * ([FmControls.COARSE] at a time with Edit+Up/Down) or the control's value.
 */
internal object TiaSoundFace {
    const val COUNT = 4

    /** The slot strip on the Sound face (Advanced keeps field 0 for it). */
    const val STRIP = SoundFaceBinding.STRIP

    /**
     * The Sound face in the Cartridge layout: the name and the mode tab across the header, the strip, then the four
     * controls in one row under the television, as wide as they are drawn (Character, with all eleven choices in two
     * rows, the widest).
     */
    private val SOUND_MAP = FocusMap.Builder()
        .at(SoundFocus.key(1), 0, 0, 70).at(SoundFocus.key(-1), 0, 70, FocusMap.WIDTH)
        .at(SoundFocus.key(STRIP), 1, 0, FocusMap.WIDTH, selector = true)
        .at(SoundFocus.key(2), 2, 0, 36).at(SoundFocus.key(3), 2, 36, 55).at(SoundFocus.key(4), 2, 55, 75)
        .at(SoundFocus.key(5), 2, 75, FocusMap.WIDTH)
        .build()

    internal fun soundMap(): FocusMap = SOUND_MAP

    fun panel(st: ViewState) = st.soundPanel("tia")
    fun friendly(st: ViewState) = !panel(st).advanced
    fun settle(st: ViewState) {
        if (friendly(st)) { if (st.instField == 0) st.instField = 2 }
        else if (st.instField < -1) st.instField = 0
    }
    fun selectMode(v: ViewController, advanced: Boolean, focus: Boolean = false) {
        MusicalPanelMode.select(v, panel(v.state), advanced, focus)
        settle(v.state)
    }
    fun invalidate(v: ViewController) {
        panel(v.state).invalidate()
        if (v.editHeld) { v.useEdit(); panel(v.state).editBlocked = true }
    }

    /** L1/R1 from anywhere: the previous or next sound, the cursor staying where it is. */
    fun moveSlot(v: ViewController, delta: Int) {
        val field = v.state.instField
        invalidate(v)
        TiaInstrumentView.moveSlot(v, delta)
        if (friendly(v.state) || field < 0) { v.state.instField = field; settle(v.state) }
    }

    /** The strip's own slot step: navigation, so a held Edit goes on stepping rather than being used up. */
    private fun stepSlot(v: ViewController, delta: Int) {
        val field = v.state.instField
        TiaInstrumentView.moveSlot(v, delta)
        v.state.instField = field
        settle(v.state)
    }

    /** Edit tapped on the strip: an empty slot gets a new sound to start from, a sound is selected for entry. */
    fun stripTap(v: ViewController) {
        val session = v.session
        val slot = v.state.instrument
        if (TiaInstrumentView.sound(session.song, v.state) == null) {
            session.setTiaInstrument(slot, defaultTiaInstrument(slot), "New sound")
            session.note("Sound ${EditorSession.hex2(slot)}: a new div 6 square to start from")
        } else {
            TiaInstrumentView.publish(v)
            session.note("Sound ${EditorSession.hex2(slot)} selected for entry")
        }
    }

    /** Clear tapped on the strip: the slot is emptied, and notes naming it are refused. */
    fun stripClear(v: ViewController) {
        val slot = v.state.instrument
        v.session.setTiaInstrument(slot, null, "Empty sound")
        v.session.note("Sound ${EditorSession.hex2(slot)} is empty: notes naming it are refused")
    }

    fun set(v: ViewController, n: Int, value: Int) {
        val ins = TiaInstrumentView.sound(v.session.song, v.state) ?: defaultTiaInstrument(v.state.instrument)
        if (!TiaSoundMacros.enabled(ins, n)) return
        val next = TiaSoundMacros.apply(ins, n, value)
        if (next === ins && TiaInstrumentView.sound(v.session.song, v.state) != null) return
        if (v.session.setTiaInstrument(v.state.instrument, next, "Shape sound")) heard(v)
    }
    fun direction(v: ViewController, dx: Int, dy: Int): Boolean {
        val st = v.state
        val p = panel(st)
        if (p.editBlocked && v.editHeld) { v.useEdit(); return true }
        if (p.advanced) return false
        if (v.editHeld) {
            v.useEdit()
            when (st.instField) {
                -1 -> if (dx != 0) selectMode(v, dx > 0, true)
                STRIP -> { val d = dx + dy * FmControls.COARSE; if (d != 0) stepSlot(v, d) }
                1 -> if (dx != 0) st.textPos = (st.textPos + dx).coerceIn(0, TiaInstrumentView.NAME_MAX - 1)
                    else v.session.editTiaInstrument(st.instrument, "Rename sound") {
                        it.copy(name = NameEdit.edit(it.name, st.textPos, dy, TiaInstrumentView.NAME_MAX))
                    }
                else -> {
                    val n = (st.instField - 2).coerceIn(0, COUNT - 1)
                    val ins = TiaInstrumentView.sound(v.session.song, st) ?: defaultTiaInstrument(st.instrument)
                    val old = TiaSoundMacros.value(ins, n)
                    val delta = dx + dy
                    if (delta != 0) set(v, n, if (old == null) 0 else old + delta)
                }
            }
            return true
        }
        if (dx != 0 && st.instField == STRIP) { stepSlot(v, dx); return true }
        val next = SoundFocus.move(SOUND_MAP, p, SoundFocus.key(st.instField), dx, dy)
        if (next != SoundFocus.NONE) {
            st.instField = SoundFocus.field(next)
            st.textPos = 0
        }
        return true
    }
    fun heard(v: ViewController) {
        if (v.auditionHeld || v.editHeld && v.state.instField >= 2) TiaInstrumentView.audition(v)
    }
    fun command(v: ViewController, a: Action): Boolean {
        if (panel(v.state).editBlocked && v.editHeld) { v.useEdit(); return true }
        // L1/R1 pick the previous or next sound from anywhere, both faces, as they pick the channel in the Pattern view.
        if (a == Action.PREV_CHANNEL || a == Action.NEXT_CHANNEL) {
            moveSlot(v, if (a == Action.NEXT_CHANNEL) 1 else -1)
            return true
        }
        if (!friendly(v.state)) return false
        when (a) {
            Action.COPY -> { v.session.copyTiaInstrument(v.state.instrument); return true }
            Action.PASTE -> { invalidate(v); v.session.pasteTia(v.state.instrument, null); return true }
            Action.CUT -> { invalidate(v); v.session.copyTiaInstrument(v.state.instrument); v.session.setTiaInstrument(v.state.instrument, null, "Cut sound"); return true }
            else -> return false
        }
    }

    /** Most important first, for a footer with room for three or four: move, change, the sound, Listen. */
    fun hints(v: ViewController, h: MutableList<Hint>) {
        val st = v.state
        when (st.instField) {
            STRIP -> {
                h += Hint(v.lr(), "Sound"); h += Hint(v.ud(), "Move")
                h += Hint(v.k(Action.EDIT), if (TiaInstrumentView.sound(v.session.song, st) == null) "Make a sound here" else "Use for entry")
                h += Hint(v.k(Action.CLEAR), "Empty the slot")
            }
            -1 -> { h += Hint(v.keys.dpad(), "Move"); h += Hint(v.editLr(), "Sound / Advanced"); h += Hint(v.channels(), "Sound") }
            1 -> {
                h += Hint(v.keys.dpad(), "Move"); h += Hint(v.editUd(), "Change letter"); h += Hint(v.editLr(), "Letter cursor")
                h += Hint(v.k(Action.CLEAR), "Delete letter")
            }
            else -> {
                h += Hint(v.keys.dpad(), "Move"); h += Hint(v.keys.held(Action.EDIT, v.keys.dpad()), "Shape sound")
                h += Hint(v.channels(), "Sound")
            }
        }
        h += Hint(v.k(Action.AUDITION), "Listen")
        h += Hint(v.octaves(), "Listen pitch")
        h += Hint(v.copyPaste(), "Copy/paste sound")
    }
}
