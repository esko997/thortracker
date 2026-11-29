package org.thortracker.system.saa

import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.Hint
import org.thortracker.editor.NameEdit
import org.thortracker.editor.ViewController
import org.thortracker.system.panel.FocusMap
import org.thortracker.system.panel.MusicalPanelMode
import org.thortracker.system.panel.SoundFaceBinding
import org.thortracker.system.panel.SoundFocus

/**
 * The SAA1099's Sound face. Fields: -1 the mode tab, [STRIP] the slot strip, 1 the name and 2+ the six musical
 * controls, the last of which ([SaaSoundControl.LANE], field 7) is the rack on the stage.
 *
 * The D-pad follows the screen ([SoundFocus], [SOUND_MAP]): Up and Down move between the header (name and mode tab),
 * the strip, the rack at the stage's right end and the five controls under the stage; Left and Right move along a
 * row and pick the sound on the strip. L1/R1 pick the previous or next sound from anywhere, on both faces.
 * Edit+direction changes what is focused: the mode, the Listen lane (on the rack), a letter (Edit+Left/Right moves
 * the letter cursor, Edit+Up/Down changes the letter), the slot ([SaaInstrumentView.COARSE] at a time with
 * Edit+Up/Down) or the control's value.
 */
internal object SaaSoundFace {
    /** The slot strip on the Sound face (Advanced keeps field 0 for it). */
    const val STRIP = SoundFaceBinding.STRIP

    /** The rack's field: the Listen lane, the last of the controls, drawn on the stage rather than under it. */
    const val RACK = 2 + 5

    /**
     * The Sound face in the Cartridge layout: the name and the mode tab across the header, the strip, the rack at the
     * right end of the stage, then the five controls in one row under the stage, as wide as they are drawn (those
     * with five choices a little wider than those with four).
     */
    private val SOUND_MAP = FocusMap.Builder()
        .at(SoundFocus.key(1), 0, 0, 70).at(SoundFocus.key(-1), 0, 70, FocusMap.WIDTH)
        .at(SoundFocus.key(STRIP), 1, 0, FocusMap.WIDTH, selector = true)
        .at(SoundFocus.key(RACK), 2, 70, FocusMap.WIDTH)
        .apply {
            val controls = SaaSoundControl.entries
            var total = 0
            for (i in 0 until RACK - 2) total += controls[i].maximum + 3
            var x = 0
            for (i in 0 until RACK - 2) {
                val end = if (i == RACK - 3) FocusMap.WIDTH else x + FocusMap.WIDTH * (controls[i].maximum + 3) / total
                at(SoundFocus.key(2 + i), 3, x, end)
                x = end
            }
        }
        .build()

    internal fun soundMap(): FocusMap = SOUND_MAP

    private val defaults = Array(SaaSound.SLOTS) { defaultSaaInstrument(it + 1) }
    fun panel(v: ViewController) = v.state.soundPanel("saa")
    fun friendly(v: ViewController) = !panel(v).advanced
    fun shown(v: ViewController) = SaaInstrumentView.sound(v.session.song, v.state) ?: defaults[v.state.instrument.coerceIn(1, SaaSound.SLOTS) - 1]
    fun controls(v: ViewController) = SaaSoundControl.entries
    fun settle(v: ViewController) {
        val st = v.state
        st.textPos = st.textPos.coerceIn(0, EditorSession.MAX_NAME - 1)
        if (friendly(v)) {
            st.instField = st.instField.coerceIn(STRIP, controls(v).size + 1)
            if (st.instField == 0) st.instField = 2
        } else if (st.instField < -1) st.instField = 0
    }
    fun selectMode(v: ViewController, advanced: Boolean, focus: Boolean = false) {
        MusicalPanelMode.select(v, panel(v), advanced, focus)
        settle(v)
    }
    fun moveSlot(v: ViewController, delta: Int) {
        val field = v.state.instField
        panel(v).invalidate()
        if (v.editHeld) { v.useEdit(); panel(v).editBlocked = true }
        SaaInstrumentView.moveSlot(v, delta)
        if (friendly(v) || field < 0) { v.state.instField = field; settle(v) }
    }

    /** The strip's own slot step: navigation, so a held Edit goes on stepping rather than being used up. */
    private fun stepSlot(v: ViewController, delta: Int) {
        val field = v.state.instField
        SaaInstrumentView.moveSlot(v, delta)
        v.state.instField = field
        settle(v)
    }

    /** Edit tapped on the strip: an empty slot gets a new sound to start from, a sound is selected for entry. */
    fun stripTap(v: ViewController) {
        val session = v.session
        val slot = v.state.instrument
        if (SaaInstrumentView.sound(session.song, v.state) == null) {
            session.setSaaInstrument(slot, defaultSaaInstrument(slot), "New sound")
            session.note("Sound ${EditorSession.hex2(slot)}: a new sound to start from (Preset picks another)")
            SaaInstrumentView.publish(v)
        } else {
            SaaInstrumentView.publish(v)
            session.note("Sound ${EditorSession.hex2(slot)} selected for entry")
        }
    }

    /** Clear tapped on the strip: the slot is emptied, and notes naming it are refused. */
    fun stripClear(v: ViewController) {
        val slot = v.state.instrument
        if (v.session.setSaaInstrument(slot, null, "Empty sound")) v.session.note("Sound ${EditorSession.hex2(slot)} is empty: notes naming it are refused")
    }
    fun maximum(v: ViewController, c: SaaSoundControl): Int {
        return if (c == SaaSoundControl.LANE) v.session.song.system.channels.lastIndex else c.maximum
    }
    /** Sets control [c] to [n]; for the Listen lane, [pinned] ends a held Edit's gesture (a touch on the rack, not Edit+direction). */
    fun set(v: ViewController, c: SaaSoundControl, n: Int, pinned: Boolean = true): Boolean {
        if (!SaaSoundMacros.enabled(c, shown(v), v.state.listenChannel)) return false
        if (c == SaaSoundControl.LANE) {
            panel(v).invalidate()
            v.state.listenChannel = n.coerceIn(0, maximum(v, c))
            if (pinned && v.editHeld) { v.useEdit(); panel(v).editBlocked = true }
            if (v.auditionHeld) SaaInstrumentView.audition(v)
            return false
        }
        val changed = v.session.editSaaInstrument(v.state.instrument, "Set ${c.label}") { SaaSoundMacros.set(c, it, n, v.state.listenChannel) }
        if (changed) {
            heard(v)
        }
        return changed
    }
    fun direction(v: ViewController, dx: Int, dy: Int): Boolean {
        val p = panel(v)
        val st = v.state
        if (p.editBlocked && v.editHeld) { v.useEdit(); return true }
        if (p.advanced) return false
        if (v.editHeld) {
            v.useEdit()
            when (st.instField) {
                -1 -> if (dx != 0) selectMode(v, dx > 0, true)
                STRIP -> { val d = dx + dy * SaaInstrumentView.COARSE; if (d != 0) stepSlot(v, d) }
                1 -> if (dx != 0) st.textPos = (st.textPos + dx).coerceIn(0, EditorSession.MAX_NAME - 1)
                    else v.session.editSaaInstrument(st.instrument, "Rename sound") {
                        it.copy(name = NameEdit.edit(it.name, st.textPos, dy, EditorSession.MAX_NAME))
                    }
                else -> controls(v).getOrNull(st.instField - 2)?.let { c ->
                    if (dx == 0 && c == SaaSoundControl.LANE) return@let
                    val ins = shown(v)
                    val current = SaaSoundMacros.value(c, ins, v.state.listenChannel)
                    set(v, c, ((current ?: if (dx + dy < 0) maximum(v, c) + 1 else -1) + dx + dy).coerceIn(0, maximum(v, c)), pinned = false)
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
        if (v.auditionHeld || v.editHeld) SaaInstrumentView.audition(v)
    }
    fun command(v: ViewController, a: Action): Boolean {
        if (panel(v).editBlocked && v.editHeld && (friendly(v) || a == Action.PREV_CHANNEL || a == Action.NEXT_CHANNEL)) { v.useEdit(); return true }
        // L1/R1 pick the previous or next sound from anywhere, both faces, as they pick the channel in the Pattern view.
        if (a == Action.PREV_CHANNEL || a == Action.NEXT_CHANNEL) {
            moveSlot(v, if (a == Action.NEXT_CHANNEL) 1 else -1)
            return true
        }
        if (!friendly(v)) return false
        val slot = v.state.instrument
        when (a) {
            Action.COPY -> v.session.copySaaInstrument(slot)
            Action.PASTE -> {
                panel(v).invalidate()
                val clip = v.session.clipboard
                if (clip is SaaClip.Sound) v.session.setSaaInstrument(slot, clip.instrument, "Paste sound")
                else v.session.note("Paste an envelope on its Advanced page")
                settle(v)
            }
            Action.CUT -> { panel(v).invalidate(); v.session.copySaaInstrument(slot); v.session.setSaaInstrument(slot, null, "Cut sound") }
            Action.DUPLICATE -> {
                val ins = SaaInstrumentView.sound(v.session.song, v.state) ?: return true
                if (slot < SaaSound.SLOTS) { v.session.setSaaInstrument(slot + 1, ins.copy(name = (ins.name + "+").take(EditorSession.MAX_NAME)), "Duplicate sound"); moveSlot(v, 1) }
            }
            else -> return false
        }
        return true
    }
    /** Most important first, for a footer with room for three or four: move, change, the sound, Listen. */
    fun hints(v: ViewController, h: MutableList<Hint>) {
        val st = v.state
        when (st.instField) {
            STRIP -> {
                h += Hint(v.lr(), "Sound"); h += Hint(v.ud(), "Move")
                h += Hint(v.k(Action.EDIT), if (SaaInstrumentView.sound(v.session.song, st) == null) "Make a sound here" else "Use for entry")
                h += Hint(v.k(Action.CLEAR), "Empty the slot")
            }
            -1 -> { h += Hint(v.keys.dpad(), "Move"); h += Hint(v.editLr(), "Sound / Advanced"); h += Hint(v.channels(), "Sound") }
            1 -> {
                h += Hint(v.keys.dpad(), "Move"); h += Hint(v.editUd(), "Change letter"); h += Hint(v.editLr(), "Letter cursor")
                h += Hint(v.k(Action.CLEAR), "Delete letter")
            }
            RACK -> { h += Hint(v.keys.dpad(), "Move"); h += Hint(v.editLr(), "Listen lane"); h += Hint(v.channels(), "Sound") }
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
