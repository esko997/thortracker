package org.thortracker.system.scc

import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.NameEdit
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewKind
import org.thortracker.system.panel.FocusMap
import org.thortracker.system.panel.MusicalPanelMode
import org.thortracker.system.panel.SoundFaceBinding
import org.thortracker.system.panel.SoundScreen

/**
 * The SCC's Sound face. The D-pad follows the screen ([SoundScreen]): the name and the mode tab, the strip, then the
 * five controls in one row under the display, as wide as the Cartridge draws them (the wave's slider the widest).
 */
internal object SccSoundFace : SoundScreen("scc", EditorSession.MAX_NAME) {
    private val MAP = oneRow(23, 43, 63, 79, FocusMap.WIDTH)

    override fun map(v: ViewController): FocusMap = MAP
    override fun switchFace(v: ViewController, advanced: Boolean) = mode(v, advanced, true)
    override val coarseSlots: Int get() = SccInstrumentView.COARSE
    override fun stepSlot(v: ViewController, delta: Int) {
        val field = v.state.instField
        panel(v).invalidate()
        SccInstrumentView.moveSlot(v, delta)
        v.state.instField = field
        settle(v)
    }
    override fun shoulderSlot(v: ViewController, delta: Int) = moveSlot(v, delta)
    override fun changeLetter(v: ViewController, delta: Int) {
        v.session.editSccInstrument(v.state.instrument, "Rename sound") { it.copy(name = NameEdit.edit(it.name, v.state.textPos, delta, EditorSession.MAX_NAME)) }
    }
    override fun shape(v: ViewController, control: Int, dx: Int, dy: Int) {
        val st = v.state
        val ins = v.session.song.sccInstrument(st.instrument) ?: defaultSccInstrument(st.instrument)
        val value = if (control == 4) st.listenChannel else SccSoundMacros.value(control, ins)
        set(v, control, if (value < 0) 0 else value + dx + dy)
    }
    override fun empty(v: ViewController): Boolean = v.session.song.sccInstrument(v.state.instrument) == null

    fun settle(v: ViewController) {
        val st = v.state
        val p = st.soundPanel("scc")
        if (!p.advanced && st.instField == 0) st.instField = 2
        if (!p.advanced && st.instField == -2) st.instField = SoundFaceBinding.STRIP
        if (p.advanced && st.instField < -1) st.instField = 0
        st.instField = st.instField.coerceIn(if (p.advanced) -1 else SoundFaceBinding.STRIP,
            if (p.advanced) SccInstrumentView.rows(st).lastIndex else SccSoundMacros.COUNT + 1)
    }
    fun mode(v: ViewController, advanced: Boolean, focus: Boolean = false) {
        MusicalPanelMode.select(v, v.state.soundPanel("scc"), advanced, focus)
        settle(v)
    }
    fun invalidate(v: ViewController) {
        v.state.soundPanel("scc").invalidate()
        if (v.editHeld) { v.useEdit(); v.state.soundPanel("scc").editBlocked = true }
    }
    fun moveSlot(v: ViewController, delta: Int) {
        val field = v.state.instField
        invalidate(v)
        SccInstrumentView.moveSlot(v, delta)
        v.state.instField = field
        settle(v)
    }
    fun set(v: ViewController, i: Int, n: Int) {
        val st = v.state
        if (i == 4) {
            st.listenChannel = n.coerceIn(0, 4)
            if (v.auditionHeld) SccInstrumentView.audition(v)
            return
        }
        val original = v.session.song.sccInstrument(st.instrument) ?: defaultSccInstrument(st.instrument)
        if (!SccSoundMacros.enabled(i, original)) return
        val next = SccSoundMacros.apply(i, original, n)
        if (next === original && v.session.song.sccInstrument(st.instrument) != null) return
        if (v.session.setSccInstrument(st.instrument, next, "Shape SCC sound")) {
            SccInstrumentView.publish(v)
            if (v.auditionHeld || v.editHeld) SccInstrumentView.audition(v)
        }
    }
    /** The Sound face's D-pad; false on Advanced, which [SccInstrumentView] moves itself. */
    fun direction(v: ViewController, dx: Int, dy: Int): Boolean {
        val p = v.state.soundPanel("scc")
        if (p.editBlocked && v.editHeld) { v.useEdit(); return true }
        if (p.advanced) return false
        screenDirection(v, dx, dy)
        return true
    }
    fun release(v: ViewController, tap: Boolean): Boolean {
        val p = v.state.soundPanel("scc")
        if (p.editBlocked) {
            p.editBlocked = false
            if (!v.auditionHeld) v.session.releaseAudition()
            return true
        }
        if (v.state.instField == -1) { if (tap) mode(v, !p.advanced, true); return true }
        if (p.advanced) return false
        if (v.state.instField == SoundFaceBinding.STRIP) { if (tap) SccInstrumentView.slotTap(v); return true }
        if (!v.auditionHeld) v.session.releaseAudition()
        if (tap && v.state.instField in 2..5 && v.session.song.sccInstrument(v.state.instrument) == null) {
            val i = v.state.instField - 2
            val ins = v.session.song.sccInstrument(v.state.instrument) ?: defaultSccInstrument(v.state.instrument)
            set(v, i, maxOf(0, SccSoundMacros.value(i, ins)))
        }
        return true
    }
    fun rename(v: ViewController) {
        invalidate(v)
        val st = v.state
        st.instField = 1
        val session = v.session
        val slot = st.instrument
        val before = session.song
        val original = before.sccInstrument(slot) ?: run { session.note("Shape this empty slot before naming it."); return }
        val panel = st.soundPanel("scc")
        val revision = panel.revision
        val generation = session.documentGeneration
        session.requestText("Sound name", original.name, EditorSession.MAX_NAME) { name ->
            if (st.kind == ViewKind.INSTRUMENT && st.instrument == slot && !panel.advanced &&
                panel.revision == revision && session.documentGeneration == generation && session.song === before) {
                session.setSccInstrument(slot, original.copy(name = name.take(EditorSession.MAX_NAME)), "Rename sound")
            }
        }
    }

    fun command(v: ViewController, a: Action): Boolean {
        if (v.state.soundPanel("scc").editBlocked && v.editHeld) { v.useEdit(); return true }
        // L1/R1 pick the previous or next sound from anywhere, on both faces.
        if (shoulder(v, a)) return true
        if (v.state.soundPanel("scc").advanced) return false
        when (a) {
            Action.COPY -> v.session.copySccInstrument(v.state.instrument)
            Action.PASTE -> {
                invalidate(v)
                v.session.pasteSccSound(v.state.instrument, null)
            }
            Action.CUT -> { invalidate(v); v.session.copySccInstrument(v.state.instrument); v.session.setSccInstrument(v.state.instrument, null, "Cut sound") }
            // The native duplicate owns the copy and slot selection; terminate the Sound gesture first.
            Action.DUPLICATE -> { invalidate(v); return false }
            else -> return false
        }
        return true
    }
}
