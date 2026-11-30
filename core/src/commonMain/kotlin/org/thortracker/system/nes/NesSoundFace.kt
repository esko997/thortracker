package org.thortracker.system.nes

import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.Hint
import org.thortracker.editor.NameEdit
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewState
import org.thortracker.model.Song
import org.thortracker.system.panel.FocusMap
import org.thortracker.system.panel.MusicalPanelMode
import org.thortracker.system.panel.SoundFaceBinding
import org.thortracker.system.panel.SoundFocus

/**
 * The NES Sound face's controller. Fields: -1 the mode tab, [STRIP] the slot strip, 1 the name, 2+ the voice's
 * controls. The D-pad follows the screen ([SoundFocus]): Up and Down move between the header, the strip and the
 * controls (in one row, or in rows of [MusicalPanelState.across] as the face last stood them), Left and Right along
 * a row and, on the strip, pick the sound. L1/R1 pick the previous or next sound from anywhere, on both faces.
 * Edit+direction changes the focused value; on the name Edit+Left/Right moves the letter cursor and Edit+Up/Down
 * changes the letter.
 */
internal object NesSoundFace {
    /** The slot strip's field on the Sound face (Advanced keeps field 0, its Slot row). */
    const val STRIP = SoundFaceBinding.STRIP

    /** Slots Edit+Up/Down steps on the strip. */
    const val COARSE_SLOTS = 8

    fun panel(st: ViewState) = st.soundPanel("nes")
    fun friendly(st: ViewState) = !panel(st).advanced

    /** Whether the cursor is on the slot strip, on either face. */
    fun onStrip(st: ViewState) = if (friendly(st)) st.instField == STRIP else st.instField == 0

    /**
     * The Sound face for [n] controls standing [across] to a row ([n] for one row): the name and the mode tab across
     * the header, the strip, then the controls in rows, as wide as each other.
     */
    private fun grid(n: Int, across: Int): FocusMap {
        val b = FocusMap.Builder()
            .at(SoundFocus.key(1), 0, 0, 70).at(SoundFocus.key(-1), 0, 70, FocusMap.WIDTH)
            .at(SoundFocus.key(STRIP), 1, 0, FocusMap.WIDTH, selector = true)
        for (i in 0 until n) {
            val c = i % across
            b.at(SoundFocus.key(2 + i), 2 + i / across, c * FocusMap.WIDTH / across, (c + 1) * FocusMap.WIDTH / across)
        }
        return b.build()
    }

    /** [MAPS] n across: every count of controls a voice has (1 to 6) by every row width. */
    private val MAPS = Array(NesCartSoundPainter.CONTROLS + 1) { n -> Array(NesCartSoundPainter.CONTROLS + 1) { a -> grid(maxOf(n, 1), maxOf(1, if (a == 0) n else a)) } }

    /** The Sound face as it last stood: its controls in one row, or wrapped [MusicalPanelState.across] to a row. */
    internal fun soundMap(song: Song, st: ViewState): FocusMap {
        val n = controls(song, st).size.coerceIn(1, NesCartSoundPainter.CONTROLS)
        val a = panel(st).across
        return MAPS[n][if (a in 1 until n) a else 0]
    }
    fun voice(song: Song, st: ViewState): NesVoice = NesVoice.of(song.nes.expansion, st.listenChannel, NesInstrumentView.chip(song, st))
    fun controls(song: Song, st: ViewState) = NesSoundMacros.controls(voice(song, st))
    fun control(song: Song, st: ViewState) = controls(song, st).getOrNull(st.instField - 2)

    fun settle(song: Song, st: ViewState) {
        if (!friendly(st)) return
        val chip = NesInstrumentView.chip(song, st)
        if (NesRules.chip(song.nes.expansion, st.listenChannel) != chip)
            st.listenChannel = song.system.channels.indices.firstOrNull { NesRules.chip(song.nes.expansion, it) == chip } ?: 0
        if (st.instField == 0) st.instField = 2
        st.instField = st.instField.coerceIn(STRIP, controls(song, st).size + 1)
        if (st.instField == -2) st.instField = -1
        st.dpcmKey = st.dpcmKey.coerceIn(NesSystem.noteRange)
        st.textPos = st.textPos.coerceIn(0, EditorSession.MAX_NAME - 1)
    }

    fun selectMode(v: ViewController, advanced: Boolean, keepFocus: Boolean = false) {
        MusicalPanelMode.select(v, panel(v.state), advanced, keepFocus)
        settle(v.session.song, v.state)
    }

    /** Another slot, keeping the focused field; a held Edit is used up and blocked ([block]) unless the step is the strip's own navigation. */
    fun moveSlot(v: ViewController, delta: Int, block: Boolean = true) {
        val field = v.state.instField
        NesInstrumentView.moveSlot(v, delta)
        v.state.instField = field
        settle(v.session.song, v.state)
        if (block && v.editHeld) { v.useEdit(); panel(v.state).editBlocked = true }
    }

    fun chooseSlot(v: ViewController, slot: Int) {
        if (slot == v.state.instrument) NesInstrumentView.publish(v) else moveSlot(v, slot - v.state.instrument)
    }

    fun maximum(c: NesSoundControl, song: Song, st: ViewState): Int = when (c) {
        NesSoundControl.VOICE -> song.system.channels.lastIndex
        NesSoundControl.KEY -> NesSystem.noteRange.last - NesSystem.noteRange.first
        NesSoundControl.SAMPLE -> if (voice(song, st) == NesVoice.PCM) song.nes.pcmSamples.size else song.nes.samples.size
        else -> c.maximum
    }

    fun value(c: NesSoundControl, song: Song, st: ViewState, ins: NesInstrument): Int? = when (c) {
        NesSoundControl.VOICE -> st.listenChannel
        NesSoundControl.KEY -> st.dpcmKey - NesSystem.noteRange.first
        else -> NesSoundMacros.value(c, ins, voice(song, st), st.dpcmKey)
    }

    fun label(c: NesSoundControl, song: Song, st: ViewState, value: Int): String = when (c) {
        NesSoundControl.VOICE -> song.system.channels[value].name
        NesSoundControl.KEY -> NesSystem.noteName(value + NesSystem.noteRange.first)
        NesSoundControl.SAMPLE -> if (value == 0) "Unmapped" else if (voice(song, st) == NesVoice.PCM)
            song.nes.pcmSamples.getOrNull(value - 1)?.name ?: "Missing sample"
            else song.nes.samples.getOrNull(value - 1)?.name ?: "Missing sample"
        else -> NesSoundMacros.label(c, value)
    }

    /** Channel selection is also the explicit chip selector; never retypes a sound just by opening the face. */
    fun set(v: ViewController, c: NesSoundControl, value: Int) {
        val st = v.state
        val song = v.session.song
        if (value !in 0..maximum(c, song, st)) return
        when (c) {
            NesSoundControl.VOICE -> {
                if (st.listenChannel == value) return
                panel(st).invalidate()
                val chip = NesRules.chip(song.nes.expansion, value)
                if (chip != NesInstrumentView.chip(song, st) && !v.session.setNesChip(st.instrument, chip)) return
                st.listenChannel = value
                st.envelope = when (voice(v.session.song, st)) {
                    NesVoice.DPCM -> NesInstrumentView.DPCM_PAGE
                    NesVoice.PCM -> NesInstrumentView.PCM_PAGE
                    NesVoice.VRC7 -> NesInstrumentView.FM_PAGE
                    NesVoice.N163, NesVoice.FDS -> NesInstrumentView.WAVE_PAGE
                    NesVoice.EPSM_FM -> NesInstrumentView.EPSM_FM_PAGE
                    NesVoice.RHYTHM -> NesInstrumentView.EPSM_RHYTHM_PAGE
                    else -> 0
                }
                st.instField = 2
                if (v.editHeld) { v.useEdit(); panel(st).editBlocked = true }
                NesInstrumentView.publish(v)
            }
            NesSoundControl.KEY -> {
                panel(st).invalidate()
                st.dpcmKey = value + NesSystem.noteRange.first
            }
            else -> if (v.session.editNesInstrument(st.instrument, "Set ${c.label}") {
                NesSoundMacros.apply(c, it, voice(song, st), value, st.dpcmKey, maximum(NesSoundControl.SAMPLE, song, st))
            }) heard(v)
        }
    }

    /**
     * The Sound face's directions (Advanced handles its own, so this returns false there unless a blocked Edit is to
     * be used up): bare directions move the cursor as the face stands, and pick the slot on the strip; Edit+direction
     * switches the mode on the mode tab, steps the slot on the strip (Up/Down by [COARSE_SLOTS]), moves the letter
     * cursor (Left/Right) or changes the letter (Up/Down) on the name, or shapes the control.
     */
    fun direction(v: ViewController, dx: Int, dy: Int): Boolean {
        val st = v.state
        val p = panel(st)
        if (p.editBlocked && v.editHeld) { v.useEdit(); return true }
        if (p.advanced) return false
        val song = v.session.song
        settle(song, st)
        if (!v.editHeld) {
            if (dx != 0 && st.instField == STRIP) { moveSlot(v, dx, block = false); return true }
            val next = SoundFocus.move(soundMap(song, st), p, SoundFocus.key(st.instField), dx, dy)
            if (next != SoundFocus.NONE) {
                st.instField = SoundFocus.field(next)
                st.textPos = 0
            }
            return true
        }
        v.useEdit()
        when (st.instField) {
            -1 -> if (dx != 0) selectMode(v, dx > 0, true)
            STRIP -> { val d = dx + dy * COARSE_SLOTS; if (d != 0) moveSlot(v, d, block = false) }
            1 -> if (dx != 0) st.textPos = (st.textPos + dx).coerceIn(0, EditorSession.MAX_NAME - 1)
                else v.session.editNesInstrument(st.instrument, "Rename sound") {
                    it.copy(name = NameEdit.edit(it.name, st.textPos, dy, EditorSession.MAX_NAME))
                }
            else -> control(song, st)?.let { c ->
                val ins = NesInstrumentView.sound(song, st) ?: return true
                val delta = dx + dy * if (c == NesSoundControl.SPEED) 64 else if (maximum(c, song, st) > 31) 8 else 1
                if (delta != 0) {
                    val old = value(c, song, st, ins)
                    set(v, c, if (old == null) (if (delta > 0) 0 else maximum(c, song, st)) else (old + delta).coerceIn(0, maximum(c, song, st)))
                }
            }
        }
        return true
    }

    fun heard(v: ViewController) {
        if (v.auditionHeld || v.editHeld) NesInstrumentView.audition(v)
    }

    fun command(v: ViewController, a: Action): Boolean {
        if (!friendly(v.state)) return false
        if (panel(v.state).editBlocked && v.editHeld) { v.useEdit(); return true }
        val st = v.state
        val s = v.session
        when (a) {
            // L1/R1 pick the previous or next sound from anywhere, as they pick the channel in the Pattern view.
            Action.PREV_CHANNEL, Action.NEXT_CHANNEL -> moveSlot(v, if (a == Action.NEXT_CHANNEL) 1 else -1)
            Action.COPY -> s.copyNesInstrument(st.instrument)
            Action.PASTE -> {
                panel(st).invalidate()
                if (s.clipboard is NesClip.Sound) s.pasteNes(st.instrument, NesEnvelopeKind.VOLUME)
                else s.note("Copy a whole sound first; envelope and wave pastes belong in Advanced")
                settle(s.song, st)
                if (v.editHeld) { v.useEdit(); panel(st).editBlocked = true }
            }
            Action.CUT -> {
                panel(st).invalidate()
                s.copyNesInstrument(st.instrument)
                s.setNesInstrument(st.instrument, defaultNesInstrument(st.instrument), "Cut sound")
                settle(s.song, st)
                if (v.editHeld) { v.useEdit(); panel(st).editBlocked = true }
            }
            Action.DUPLICATE -> {
                if (st.instrument >= NesSystem.SLOTS) return true
                val ins = NesInstrumentView.sound(s.song, st) ?: return true
                panel(st).invalidate()
                s.setNesInstrument(st.instrument + 1, ins.copy(name = (ins.name + "+").take(EditorSession.MAX_NAME)), "Duplicate sound")
                moveSlot(v, 1)
            }
            else -> return false
        }
        return true
    }

    /** Most important first, for a footer with room for three or four: move, change, the sound, Listen. */
    fun hints(v: ViewController, h: MutableList<Hint>) {
        when (v.state.instField) {
            STRIP -> {
                h += Hint(v.lr(), "Sound")
                h += Hint(v.ud(), "Move")
                h += Hint(v.k(Action.EDIT), "Use for entry")
                h += Hint(v.k(Action.CLEAR), "Reset sound")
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
