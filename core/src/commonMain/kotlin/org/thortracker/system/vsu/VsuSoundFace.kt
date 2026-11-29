package org.thortracker.system.vsu

import org.thortracker.editor.NameEdit
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.system.panel.FocusMap
import org.thortracker.system.panel.MusicalPanelMode
import org.thortracker.system.panel.SoundFaceBinding
import org.thortracker.system.panel.SoundScreen

/**
 * The Virtual Boy's Sound face. The D-pad follows the screen ([SoundScreen]): the name and the mode tab, the strip,
 * then the six controls in one row under the visor, about as wide as the Cartridge draws them. The lane Listen plays
 * on is the first control's, not the shoulders': L1/R1 pick the sound, as everywhere.
 */
internal object VsuSoundFace : SoundScreen("vsu", VsuInstrumentView.NAME_MAX) {
    private val MAP = oneRow(15, 35, 52, 69, 86, FocusMap.WIDTH)

    override fun map(v: ViewController): FocusMap = MAP
    override fun switchFace(v: ViewController, advanced: Boolean) = selectMode(v, advanced, true)
    override fun stepSlot(v: ViewController, delta: Int) {
        val st = v.state
        val field = st.instField
        VsuInstrumentView.moveSlot(v, delta, block = false)
        st.instField = field
        settle(st)
    }
    override fun shoulderSlot(v: ViewController, delta: Int) = moveSlot(v, delta)
    override fun changeLetter(v: ViewController, delta: Int) {
        v.session.editVsuInstrument(v.state.instrument, "Rename sound") { it.copy(name = NameEdit.edit(it.name, v.state.textPos, delta, VsuInstrumentView.NAME_MAX)) }
    }
    override fun shape(v: ViewController, control: Int, dx: Int, dy: Int) {
        val st = v.state
        val i = control.coerceIn(0, VsuSoundMacros.COUNT - 1)
        val ins = VsuInstrumentView.sound(v.session.song, st) ?: defaultVsuInstrument(st.instrument)
        val old = VsuSoundMacros.value(i, ins, st.listenChannel)
        val delta = dx + dy
        if (delta != 0) set(v, i, if (old == null) (if (delta > 0) 0 else VsuSoundMacros.maximum(i, st.listenChannel)) else old + delta)
    }
    override fun empty(v: ViewController): Boolean = VsuInstrumentView.sound(v.session.song, v.state) == null

    fun friendly(st: ViewState) = !st.soundPanel("vsu").advanced
    fun settle(st: ViewState) {
        if (friendly(st) && st.instField == 0) st.instField = 2
        if (friendly(st) && st.instField == -2) st.instField = SoundFaceBinding.STRIP
        if (!friendly(st) && st.instField < -1) st.instField = 0
    }
    fun selectMode(v: ViewController, advanced: Boolean, focus: Boolean = false) {
        MusicalPanelMode.select(v, v.state.soundPanel("vsu"), advanced, focus)
        settle(v.state)
    }
    fun rename(v: ViewController) {
        val st = v.state
        val panel = st.soundPanel("vsu")
        panel.invalidate()
        st.instField = 1
        val slot = st.instrument
        val revision = panel.revision
        val document = v.session.documentVersion
        val initial = v.session.song.vsuInstrument(slot)?.name.orEmpty()
        v.session.requestText("Sound name", initial, VsuInstrumentView.NAME_MAX) { name ->
            if (v.state !== st || st.kind != ViewKind.INSTRUMENT || st.instrument != slot || st.instField != 1 ||
                panel.advanced || panel.revision != revision || v.session.documentVersion != document) return@requestText
            v.session.editVsuInstrument(slot, "Rename sound") { it.copy(name = name.take(VsuInstrumentView.NAME_MAX)) }
        }
    }
    fun moveSlot(v: ViewController, delta: Int) {
        val st = v.state
        val field = st.instField
        if (v.editHeld) { v.useEdit(); st.soundPanel("vsu").editBlocked = true }
        VsuInstrumentView.moveSlot(v, delta)
        st.instField = field
        settle(st)
    }
    fun lane(v: ViewController, next: Int) {
        val st = v.state
        val n = next.coerceIn(0, 5)
        if (st.listenChannel == n) return
        st.soundPanel("vsu").invalidate()
        if (v.editHeld) { v.useEdit(); st.soundPanel("vsu").editBlocked = true }
        st.listenChannel = n
        VsuInstrumentView.publish(v)
        if (v.auditionHeld) VsuInstrumentView.audition(v)
    }
    fun set(v: ViewController, i: Int, value: Int) {
        if (i == 0) { lane(v, value); return }
        val st = v.state
        val actual = VsuInstrumentView.sound(v.session.song, st)
        val ins = actual ?: defaultVsuInstrument(st.instrument)
        if (VsuSoundMacros.reason(i, ins, st.listenChannel) != null) return
        val next = VsuSoundMacros.apply(i, ins, value, st.listenChannel)
        if (actual != null && next == actual) return
        if (v.session.setVsuInstrument(st.instrument, next, "Set ${VsuSoundMacros.title(i, st.listenChannel)}")) heard(v)
    }
    /** The Sound face's D-pad; false on Advanced, which [VsuInstrumentView] moves itself. */
    fun direction(v: ViewController, dx: Int, dy: Int): Boolean {
        val panel = v.state.soundPanel("vsu")
        if (panel.editBlocked && v.editHeld) { v.useEdit(); return true }
        if (panel.advanced) return false
        screenDirection(v, dx, dy)
        return true
    }
    fun press(v: ViewController): Boolean {
        v.state.soundPanel("vsu").editBlocked = false
        if (v.state.instField == -1) return true
        if (!friendly(v.state)) return false
        if (v.state.instField >= 2 && VsuInstrumentView.sound(v.session.song, v.state) != null) VsuInstrumentView.audition(v)
        return true
    }
    fun release(v: ViewController, tap: Boolean): Boolean {
        val panel = v.state.soundPanel("vsu")
        if (panel.editBlocked) { panel.editBlocked = false; if (!v.auditionHeld) v.session.releaseAudition(); return true }
        if (v.state.instField == -1) { if (tap) selectMode(v, !panel.advanced, true); return true }
        if (!friendly(v.state)) return false
        if (v.state.instField == SoundFaceBinding.STRIP) { if (tap) VsuInstrumentView.slotTap(v); return true }
        if (!v.auditionHeld) v.session.releaseAudition()
        if (tap && v.state.instField > 2 && VsuInstrumentView.sound(v.session.song, v.state) == null)
            v.session.setVsuInstrument(v.state.instrument, defaultVsuInstrument(v.state.instrument), "New sound")
        return true
    }
    fun clear(v: ViewController): Boolean {
        if (v.state.instField == -1 || v.state.soundPanel("vsu").editBlocked) return true
        if (!friendly(v.state)) return false
        if (v.state.instField == SoundFaceBinding.STRIP) VsuInstrumentView.emptySlot(v)
        if (v.state.instField == 1) v.session.editVsuInstrument(v.state.instrument, "Rename sound") {
            it.copy(name = ViewController.deleteChar(it.name, v.state.textPos))
        }
        return true
    }
    fun heard(v: ViewController) { if (v.auditionHeld || v.editHeld) VsuInstrumentView.audition(v) }
}
