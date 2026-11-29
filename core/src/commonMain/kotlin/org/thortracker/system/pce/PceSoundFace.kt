package org.thortracker.system.pce

import org.thortracker.editor.Action
import org.thortracker.editor.NameEdit
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewKind
import org.thortracker.system.panel.FocusMap
import org.thortracker.system.panel.MusicalPanelMode
import org.thortracker.system.panel.SoundFaceBinding
import org.thortracker.system.panel.SoundScreen

/**
 * The PC Engine's Sound face. The D-pad follows the screen ([SoundScreen]): the name and the mode tab, the strip, then
 * the six controls, three to a row under the display (all six in one row on a canvas wide enough, as the Cartridge
 * painter last drew them).
 */
internal object PceSoundFace : SoundScreen("pce", PceInstrumentView.NAME_MAX) {
    private val THREE = rows(PceSoundMacros.COUNT, 3)
    private val SIX = rows(PceSoundMacros.COUNT, PceSoundMacros.COUNT)

    override fun map(v: ViewController): FocusMap = if (panel(v).rowControls == PceSoundMacros.COUNT) SIX else THREE
    override fun switchFace(v: ViewController, advanced: Boolean) = mode(v, advanced, true)
    override fun stepSlot(v: ViewController, delta: Int) {
        val field = v.state.instField
        panel(v).invalidate()
        PceInstrumentView.moveSlot(v, delta)
        v.state.instField = field
        settle(v)
    }
    override fun shoulderSlot(v: ViewController, delta: Int) {
        if (!panel(v).advanced) { moveSlot(v, delta); return }
        val field = v.state.instField
        invalidate(v)
        PceInstrumentView.moveSlot(v, delta)
        // The mode tab stays focused; a setting keeps its row (the slot's kind may give it another place).
        if (field < 0) v.state.instField = field
    }
    override fun changeLetter(v: ViewController, delta: Int) {
        v.session.editPceInstrument(v.state.instrument, "Rename sound") { it.copy(name = NameEdit.edit(it.name, v.state.textPos, delta, PceInstrumentView.NAME_MAX)) }
    }
    override fun shape(v: ViewController, control: Int, dx: Int, dy: Int) {
        val st = v.state
        val ins = v.session.song.pceInstrument(st.instrument) ?: defaultPceInstrument(st.instrument)
        val value = if (control == 5) PceSoundMacros.listenValue(ins, st.listenChannel) else PceSoundMacros.value(control, ins)
        set(v, control, if (value < 0) 0 else value + dx + dy)
    }
    override fun empty(v: ViewController): Boolean = v.session.song.pceInstrument(v.state.instrument) == null

    fun settle(v: ViewController) {
        val st = v.state
        val p = st.soundPanel("pce")
        if (!p.advanced && st.instField == 0) st.instField = 2
        if (!p.advanced && st.instField == -2) st.instField = SoundFaceBinding.STRIP
        if (p.advanced && st.instField < -1) st.instField = 0
        st.instField = st.instField.coerceIn(if (p.advanced) -1 else SoundFaceBinding.STRIP,
            if (p.advanced) PceInstrumentView.rows(v.session.song, st).lastIndex else PceSoundMacros.COUNT + 1)
    }
    fun mode(v: ViewController, advanced: Boolean, focus: Boolean = false) {
        MusicalPanelMode.select(v, v.state.soundPanel("pce"), advanced, focus)
        settle(v)
    }
    fun invalidate(v: ViewController) {
        v.state.soundPanel("pce").invalidate()
        if (v.editHeld) { v.useEdit(); v.state.soundPanel("pce").editBlocked = true }
    }
    fun moveSlot(v: ViewController, delta: Int) {
        val field = v.state.instField
        invalidate(v)
        PceInstrumentView.moveSlot(v, delta)
        v.state.instField = field
        settle(v)
    }
    fun set(v: ViewController, i: Int, n: Int) {
        val st = v.state
        if (i == 5) {
            val ins = v.session.song.pceInstrument(st.instrument) ?: defaultPceInstrument(st.instrument)
            st.listenChannel = PceSoundMacros.listenChannel(ins, n)
            if (v.auditionHeld) PceInstrumentView.audition(v)
            return
        }
        val original = v.session.song.pceInstrument(st.instrument) ?: defaultPceInstrument(st.instrument)
        val next = PceSoundMacros.apply(i, v.session.song.pce, original, n)
        if (next === original && v.session.song.pceInstrument(st.instrument) != null) return
        if (!PceSoundMacros.enabled(i, v.session.song.pce, original)) return
        if (i == 0 && next.kind != original.kind) invalidate(v)
        if (v.session.setPceInstrument(st.instrument, next, "Shape PCE sound")) {
            PceInstrumentView.publish(v)
            if (v.auditionHeld || v.editHeld) PceInstrumentView.audition(v)
        }
    }
    /** The Sound face's D-pad; false on Advanced, which [PceInstrumentView] moves itself. */
    fun direction(v: ViewController, dx: Int, dy: Int): Boolean {
        val p = v.state.soundPanel("pce")
        if (p.editBlocked && v.editHeld) { v.useEdit(); return true }
        if (p.advanced) return false
        screenDirection(v, dx, dy)
        return true
    }
    fun release(v: ViewController, tap: Boolean): Boolean {
        val p = v.state.soundPanel("pce")
        if (p.editBlocked) {
            p.editBlocked = false
            if (!v.auditionHeld) v.session.releaseAudition()
            return true
        }
        if (v.state.instField == -1) { if (tap) mode(v, !p.advanced, true); return true }
        if (p.advanced) return false
        if (v.state.instField == SoundFaceBinding.STRIP) { if (tap) PceInstrumentView.slotTap(v); return true }
        if (!v.auditionHeld) v.session.releaseAudition()
        if (tap && v.state.instField in 2..6 && v.session.song.pceInstrument(v.state.instrument) == null) {
            val i = v.state.instField - 2
            val ins = v.session.song.pceInstrument(v.state.instrument) ?: defaultPceInstrument(v.state.instrument)
            set(v, i, maxOf(0, PceSoundMacros.value(i, ins)))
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
        val original = before.pceInstrument(slot) ?: run { session.note("Shape this empty slot before naming it."); return }
        val panel = st.soundPanel("pce")
        val revision = panel.revision
        val generation = session.documentGeneration
        session.requestText("Sound name", original.name, PceInstrumentView.NAME_MAX) { name ->
            if (st.kind == ViewKind.INSTRUMENT && st.instrument == slot && !panel.advanced &&
                panel.revision == revision && session.documentGeneration == generation && session.song === before) {
                session.setPceInstrument(slot, original.copy(name = name.take(PceInstrumentView.NAME_MAX)), "Rename sound")
            }
        }
    }

    fun command(v: ViewController, a: Action): Boolean {
        if (v.state.soundPanel("pce").editBlocked && v.editHeld) { v.useEdit(); return true }
        // L1/R1 pick the previous or next sound from anywhere, on both faces.
        if (shoulder(v, a)) return true
        if (v.state.soundPanel("pce").advanced) return false
        when (a) {
            Action.COPY -> v.session.copyPceInstrument(v.state.instrument)
            Action.PASTE -> { invalidate(v); v.session.pastePce(v.state.instrument, null) }
            Action.CUT -> { invalidate(v); v.session.copyPceInstrument(v.state.instrument); v.session.setPceInstrument(v.state.instrument, null, "Cut sound") }
            // The native duplicate owns the copy and slot selection; terminate the Sound gesture first.
            Action.DUPLICATE -> { invalidate(v); return false }
            else -> return false
        }
        return true
    }
}
