package org.thortracker.system.sid

import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.Hint
import org.thortracker.editor.NameEdit
import org.thortracker.editor.ViewController
import org.thortracker.system.panel.FocusMap
import org.thortracker.system.panel.MusicalPanelMode
import org.thortracker.system.panel.SoundFocus

/**
 * Controller and touch share the same musical controls and document edit path.
 *
 * Sound's fields: -1 the mode tab, [STRIP_FIELD] the slot strip, [VOICE_FIELD] the voice Listen plays on (the
 * numbers at the top of the screen), 1 the name, 2.. the five controls. The D-pad follows the screen ([SOUND_MAP]):
 * Up and Down move between the header, the strip, the voice and the controls, Left and Right along a row; on the
 * strip they pick the sound and on the voice the voice. L1/R1 pick the previous or next sound from anywhere, on both
 * faces. Edit+direction changes what is focused; on the name Edit+Left/Right moves the letter cursor and
 * Edit+Up/Down changes the letter.
 */
internal object SidSoundFace {
    /** The slot strip's field on the Sound face (Advanced keeps its Slot row 0, which the strip draws). */
    const val STRIP_FIELD = -3

    /** The voice Listen plays on, at the top of the Sound face's screen. */
    const val VOICE_FIELD = -2

    private const val COARSE = 8

    private val editLabels = Array(SidSoundControl.entries.size) { "Set SID ${SidSoundControl.entries[it].label.lowercase()}" }

    /**
     * The Sound face as the Cartridge draws it: the name and the mode tab across the header, the strip, the voice at
     * the top left of the screen (over the oscillator), then the five controls in one row under the screen, as wide
     * as they are drawn (Tail's slider the widest).
     */
    private val SOUND_MAP = FocusMap.Builder()
        .at(SoundFocus.key(1), 0, 0, 70).at(SoundFocus.key(-1), 0, 70, FocusMap.WIDTH)
        .at(SoundFocus.key(STRIP_FIELD), 1, 0, FocusMap.WIDTH, selector = true)
        .at(SoundFocus.key(VOICE_FIELD), 2, 0, 37, selector = true)
        .at(SoundFocus.key(2), 3, 0, 17).at(SoundFocus.key(3), 3, 17, 38).at(SoundFocus.key(4), 3, 38, 55)
        .at(SoundFocus.key(5), 3, 55, 79).at(SoundFocus.key(6), 3, 79, FocusMap.WIDTH)
        .build()

    internal fun soundMap(): FocusMap = SOUND_MAP

    fun selectMode(v: ViewController, advanced: Boolean, keepModeFocus: Boolean = false) =
        MusicalPanelMode.select(v, v.state.sidPanel, advanced, keepModeFocus)

    fun enabled(control: SidSoundControl, ins: SidInstrument): Boolean =
        !SidSoundMacros.overridden(control, ins) &&
            (control != SidSoundControl.PULSE || SidSoundMacros.value(SidSoundControl.VOICE, ins) == 2)

    /**
     * Sound's field for [field]: Advanced's Slot row 0, including a fresh view, lands on the first control, so
     * Edit+direction always shapes sound; the strip and the voice have fields of their own.
     */
    fun soundField(field: Int): Int = if (field == 0) 2 else field.coerceIn(STRIP_FIELD, SidSoundControl.entries.size + 1)

    /** Whether the cursor is on the slot strip, on either face. */
    fun onStrip(v: ViewController): Boolean =
        if (v.state.sidPanel.advanced) v.state.instField == 0 else v.state.instField == STRIP_FIELD

    fun set(v: ViewController, slot: Int, control: SidSoundControl, index: Int): Boolean {
        val ins = v.session.song.sidInstrument(slot) ?: return false
        if (!enabled(control, ins)) return false
        val changed = v.session.editSidInstrument(slot, editLabels[control.ordinal]) { SidSoundMacros.apply(control, it, index) }
        if (changed) heard(v)
        return changed
    }

    fun heard(v: ViewController) {
        if (v.auditionHeld || v.editHeld) SidInstrumentView.audition(v)
    }

    private fun step(v: ViewController, delta: Int) {
        val control = SidSoundControl.entries.getOrNull(v.state.instField - 2) ?: return
        val ins = SidInstrumentView.sound(v.session.song, v.state) ?: return
        val value = SidSoundMacros.value(control, ins)
        val next = if (value == null) (if (delta < 0) SidSoundMacros.steps(control) - 1 else 0)
            else (value + delta).coerceIn(0, SidSoundMacros.steps(control) - 1)
        set(v, v.state.instrument, control, next)
    }

    /** The voice Listen plays on, [voice] (wrapping when [wrap]); a held Listen hears it there at once. */
    internal fun listenOn(v: ViewController, voice: Int, wrap: Boolean): Boolean {
        val st = v.state
        val voices = v.session.song.system.channels.size
        if (!wrap && voice !in 0 until voices) return false
        st.listenChannel = if (wrap) voice.mod(voices) else voice
        if (v.auditionHeld) SidInstrumentView.audition(v)
        return true
    }

    /**
     * The edit gesture's guard in either face, and all of Sound: bare directions move the cursor as [SOUND_MAP] lays
     * the face out (picking the sound on the strip and the voice on the voice numbers); Edit+direction switches the
     * mode, moves the letter cursor (Left/Right) or changes the letter (Up/Down), steps the slot (Up/Down by eight),
     * steps the voice, or shapes the control.
     */
    fun direction(v: ViewController, dx: Int, dy: Int): Boolean {
        val st = v.state
        val panel = st.sidPanel
        panel.invalidate()
        if (panel.editBlocked && v.editHeld) { v.useEdit(); return true }
        if (panel.advanced) return false
        if (v.editHeld) {
            v.useEdit()
            when (st.instField) {
                -1 -> if (dx != 0) selectMode(v, dx > 0, true)
                STRIP_FIELD -> { val d = dx - COARSE * dy; if (d != 0) SidInstrumentView.moveSlot(v, d) }
                VOICE_FIELD -> listenOn(v, st.listenChannel + dx + dy, wrap = true)
                1 -> if (dx != 0) st.textPos = (st.textPos + dx).coerceIn(0, SidInstrument.NAME_MAX - 1) else {
                    v.session.editSidInstrument(st.instrument, "Rename sound") {
                        it.copy(name = NameEdit.edit(it.name, st.textPos, dy, SidInstrument.NAME_MAX))
                    }
                }
                else -> step(v, dx + dy)
            }
            return true
        }
        if (dx != 0 && st.instField == STRIP_FIELD) { SidInstrumentView.moveSlot(v, dx); return true }
        if (dx != 0 && st.instField == VOICE_FIELD && listenOn(v, st.listenChannel + dx, wrap = false)) return true
        val next = SoundFocus.move(SOUND_MAP, panel, SoundFocus.key(st.instField), dx, dy)
        if (next != SoundFocus.NONE) {
            st.instField = SoundFocus.field(next)
            st.textPos = 0
        }
        return true
    }

    fun editPress(v: ViewController): Boolean {
        val st = v.state
        if (st.sidPanel.editBlocked || st.instField == -1) return true
        if (st.sidPanel.advanced) return false
        if (st.instField >= 2) SidInstrumentView.audition(v)
        return true
    }

    fun editRelease(v: ViewController, tap: Boolean): Boolean {
        val st = v.state
        if (st.sidPanel.editBlocked) {
            st.sidPanel.editBlocked = false
            if (!v.auditionHeld) v.session.releaseAudition()
            return true
        }
        if (st.instField == -1) {
            if (tap) selectMode(v, !st.sidPanel.advanced, true)
            return true
        }
        if (st.sidPanel.advanced) return false
        if (!v.auditionHeld) v.session.releaseAudition()
        if (tap && st.instField == STRIP_FIELD) {
            SidInstrumentView.publish(v)
            v.session.note("Sound ${EditorSession.hex2(st.instrument)} selected for entry")
        }
        return true
    }

    fun clear(v: ViewController): Boolean {
        if (v.state.instField == -1) return true
        if (v.state.sidPanel.advanced) return false
        v.state.sidPanel.invalidate()
        val st = v.state
        // A musical control never resets unrelated programs; the strip resets the whole sound, as Slot does in Advanced.
        when (st.instField) {
            1 -> v.session.editSidInstrument(st.instrument, "Rename sound") {
                it.copy(name = ViewController.deleteChar(it.name, st.textPos))
            }
            STRIP_FIELD -> v.session.setSidInstrument(st.instrument, defaultSidInstrument(st.instrument), "Reset sound")
        }
        return true
    }

    /** Sound's footer, most important first for one with room for three or four: move, change, the sound, Listen. */
    fun hints(v: ViewController, h: MutableList<Hint>): Boolean {
        val st = v.state
        if (st.sidPanel.advanced) return false
        when (st.instField) {
            STRIP_FIELD -> {
                h += Hint(v.lr(), "Sound")
                h += Hint(v.ud(), "Move")
                h += Hint(v.k(Action.EDIT), "Use for entry")
                h += Hint(v.k(Action.CLEAR), "Reset sound")
            }
            VOICE_FIELD -> {
                h += Hint(v.lr(), "Voice Listen plays on")
                h += Hint(v.ud(), "Move")
                h += Hint(v.channels(), "Sound")
            }
            -1 -> {
                h += Hint(v.keys.dpad(), "Move")
                h += Hint(v.editLr(), "Sound / Advanced")
                h += Hint(v.channels(), "Sound")
            }
            1 -> {
                h += Hint(v.keys.dpad(), "Move")
                h += Hint(v.editUd(), "Change letter")
                h += Hint(v.editLr(), "Letter cursor")
                h += Hint(v.k(Action.CLEAR), "Delete letter")
            }
            else -> {
                h += Hint(v.keys.dpad(), "Move")
                h += Hint(v.keys.held(Action.EDIT, v.keys.dpad()), "Shape sound")
                h += Hint(v.channels(), "Sound")
            }
        }
        h += Hint(v.k(Action.AUDITION), "Listen")
        h += Hint(v.octaves(), "Listen pitch")
        h += Hint(v.copyPaste(), "Copy/paste sound")
        return true
    }
}
