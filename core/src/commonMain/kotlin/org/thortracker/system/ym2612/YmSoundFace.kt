package org.thortracker.system.ym2612

import org.thortracker.editor.Action
import org.thortracker.editor.Hint
import org.thortracker.editor.NameEdit
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewState
import org.thortracker.model.Song
import org.thortracker.system.fm.FmControls
import org.thortracker.system.fm.FmFocus
import org.thortracker.system.panel.FocusMap
import org.thortracker.system.panel.MusicalPanelMode
import org.thortracker.system.panel.SoundFaceBinding
import org.thortracker.system.panel.SoundFocus

/**
 * Pane-only presentation of the same FM slot edited by Curated/Expert/Ch3/Drum. The D-pad follows the screen
 * ([SoundFocus]): Up and Down move between the header (name, Sound / Advanced), the slot strip ([STRIP]) and the
 * musical controls, Left and Right along a row and, on the strip, through the slots; L1/R1 pick the previous or next
 * sound from anywhere. Held Edit changes the focused field: the mode, the letter cursor (Left/Right) or the letter
 * (Up/Down) on the name, the slot (Up/Down by [FmControls.COARSE]) on the strip, or the control.
 */
internal object YmSoundFace {
    /** The slot strip's field on the Sound face. */
    const val STRIP = SoundFaceBinding.STRIP

    /** The Cartridge Sound face of each kind: header, strip, then the kind's controls at their drawn shares of the row. */
    private val FM_MAP = FmFocus.sound(FmFocus.edges(222, 274, 200, 117, 187))
    private val PSG_MAP = FmFocus.sound(FmFocus.edges(164, 136, 164, 133, 204, 199))
    private val PCM_MAP = FmFocus.sound(FmFocus.edges(185, 261, 169, 200, 185))

    private fun soundMap(song: Song, st: ViewState): FocusMap = when (YmInstrumentView.kind(song, st)) {
        YmInstrumentView.Kind.FM -> FM_MAP
        YmInstrumentView.Kind.PSG -> PSG_MAP
        YmInstrumentView.Kind.PCM -> PCM_MAP
    }

    fun friendly(song: Song, st: ViewState): Boolean = !st.ymPanel.advanced
    fun count(song: Song, st: ViewState): Int = if (YmInstrumentView.fmPages(song, st))
        YmSoundControl.entries.size else YmAuxSoundControls.count(song, st)
    fun control(st: ViewState): YmSoundControl? = YmSoundControl.entries.getOrNull(st.instField - 2)

    /**
     * Sound has no slot field — Up/Down choose the slot — so Advanced's Slot row (field 0), a fresh view's default, lands
     * on the first musical control and Edit+direction shapes the sound at once.
     */
    fun settle(song: Song, st: ViewState) {
        if (st.instField == 0 && friendly(song, st)) st.instField = 2
    }

    fun selectMode(v: ViewController, advanced: Boolean, keepModeFocus: Boolean = false) {
        v.state.ymPanel.cancelTouch?.invoke()
        MusicalPanelMode.select(v, v.state.ymPanel, advanced, keepModeFocus)
        settle(v.session.song, v.state)
    }

    /** Another slot from Sound, keeping the focused field where the destination supports it. */
    fun moveSlot(v: ViewController, delta: Int) {
        val field = v.state.instField
        YmInstrumentView.moveSlot(v, delta)
        // The mode tab stays focused on Advanced too: it is no row of the pages.
        if (friendly(v.session.song, v.state) || field == -1) { v.state.instField = field; settle(v.session.song, v.state) }
    }

    /** A touched bank slot: another slot keeps the focused field; the selected one is published for entry, as in Advanced. */
    fun chooseSlot(v: ViewController, slot: Int) {
        if (slot == v.state.instrument) YmInstrumentView.publish(v) else moveSlot(v, slot - v.state.instrument)
    }

    fun rename(v: ViewController) {
        val slot = v.state.instrument
        val actual = v.session.song.ymInstrument(slot)
        val original = actual ?: defaultYmInstrument(slot, v.state.listenChannel)
        v.state.instField = 1
        v.state.ymPanel.invalidate()
        if (v.editHeld) { v.useEdit(); v.state.ymPanel.editBlocked = true }
        v.session.requestText("Sound name", original.name, YmInstrumentView.NAME_MAX) { name ->
            if (v.session.song.ymInstrument(slot) === actual)
                v.session.setYmInstrument(slot, original.named(name), "Rename sound")
        }
    }

    /** Sound face directions; false on Advanced, which follows the screen in [YmInstrumentView.direction]. */
    fun direction(v: ViewController, dx: Int, dy: Int): Boolean {
        val st = v.state
        if (st.ymPanel.editBlocked && v.editHeld) { v.useEdit(); return true }
        if (st.ymPanel.advanced) return false
        val song = v.session.song
        if (v.editHeld) {
            v.useEdit()
            when (st.instField) {
                -1 -> if (dx != 0) selectMode(v, dx > 0, true)
                STRIP -> { val d = dx + dy * FmControls.COARSE; if (d != 0) moveSlot(v, d) }
                // Field 0 never stays in Sound ([settle]). Left/Right move the letter cursor, Up/Down change the letter.
                1 -> if (dx != 0) st.textPos = (st.textPos + dx).coerceIn(0, YmInstrumentView.NAME_MAX - 1)
                    else v.session.renameYm(st.instrument) { NameEdit.edit(it, st.textPos, dy, YmInstrumentView.NAME_MAX) }
                else -> if (!YmInstrumentView.fmPages(song, st)) {
                    YmAuxSoundControls.step(v, (st.instField - 2).coerceIn(0, count(song, st) - 1), dx + dy)
                } else control(st)?.let { control ->
                    val delta = dx + dy * if (control == YmSoundControl.BRIGHTNESS) 8 else 1
                    val before = song.ymInstrument(st.instrument) as? YmFmInstrument ?: defaultYmFm(st.instrument)
                    if (v.session.editYmFm(st.instrument, "Set ${control.label}") { YmSoundMacros.step(control, it, delta) }) heard(v, before)
                }
            }
            return true
        }
        if (dx != 0 && st.instField == STRIP) { moveSlot(v, dx); return true }
        val next = SoundFocus.move(soundMap(song, st), st.ymPanel, SoundFocus.key(st.instField), dx, dy)
        if (next != SoundFocus.NONE) {
            st.instField = SoundFocus.field(next)
            st.textPos = 0
        }
        return true
    }

    fun heard(v: ViewController, before: YmFmInstrument? = null) {
        if (v.auditionHeld || v.editHeld && v.state.instField >= 2) YmInstrumentView.audition(v)
        if (before != null) {
            val after = v.session.song.ymInstrument(v.state.instrument) as? YmFmInstrument ?: return
            YmSoundMacros.operatorChanges(before, after)?.let(v.session::note)
        }
    }

    /** The Sound face's footer, and the mode tab's on both faces: most important first (move, change, the sound, Listen). */
    fun hints(v: ViewController, h: MutableList<Hint>) {
        val st = v.state
        when (st.instField) {
            STRIP -> {
                h += Hint(v.lr(), "Sound")
                h += Hint(v.ud(), "Move")
                h += Hint(v.k(Action.EDIT), if (v.session.song.ymInstrument(st.instrument) == null) "Make a sound here" else "Use for entry")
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
    }
}
