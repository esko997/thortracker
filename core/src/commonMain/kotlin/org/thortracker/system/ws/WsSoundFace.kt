package org.thortracker.system.ws

import org.thortracker.editor.NameEdit
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.system.panel.FocusMap
import org.thortracker.system.panel.MusicalPanelMode
import org.thortracker.system.panel.SoundFaceBinding
import org.thortracker.system.panel.SoundScreen

/**
 * The WonderSwan's Sound face. The D-pad follows the screen ([SoundScreen]): the name and the mode tab, the strip,
 * then the five controls in one row under the display, as wide as the Cartridge draws them (Bend the widest). The
 * lane Listen plays on is the last control's, not the shoulders': L1/R1 pick the sound, as everywhere.
 */
internal object WsSoundFace : SoundScreen("ws", WsInstrumentView.NAME_MAX) {
    private val MAP = oneRow(19, 39, 58, 81, FocusMap.WIDTH)

    override fun map(v: ViewController): FocusMap = MAP
    override fun switchFace(v: ViewController, advanced: Boolean) = selectMode(v, advanced, true)
    override fun stepSlot(v: ViewController, delta: Int) {
        val st = v.state
        val field = st.instField
        WsInstrumentView.moveSlot(v, delta, block = false)
        st.instField = field
        settle(st)
    }
    override fun shoulderSlot(v: ViewController, delta: Int) {
        if (friendly(v.state)) { moveSlot(v, delta); return }
        val field = v.state.instField
        WsInstrumentView.moveSlot(v, delta)
        // The mode tab stays focused; a setting keeps its row (the slot's kind may give it another place).
        if (field < 0) v.state.instField = field
    }
    override fun changeLetter(v: ViewController, delta: Int) {
        v.session.editWsInstrument(v.state.instrument, "Rename sound") { it.copy(name = NameEdit.edit(it.name, v.state.textPos, delta, WsInstrumentView.NAME_MAX)) }
    }
    override fun shape(v: ViewController, control: Int, dx: Int, dy: Int) {
        val st = v.state
        val i = control.coerceIn(0, WsSoundMacros.COUNT - 1)
        val ins = WsInstrumentView.sound(v.session.song, st) ?: defaultWsInstrument(st.instrument)
        val old = WsSoundMacros.value(i, ins, st.listenChannel)
        val delta = dx + dy
        if (delta != 0) set(v, i, if (old == null) (if (delta > 0) 0 else WsSoundMacros.maximum(i, ins, v.session.song.ws)) else old + delta)
    }
    override fun empty(v: ViewController): Boolean = WsInstrumentView.sound(v.session.song, v.state) == null

    fun friendly(st: ViewState) = !st.soundPanel("ws").advanced
    fun settle(st: ViewState) {
        if (friendly(st) && st.instField == 0) st.instField = 2
        if (friendly(st) && st.instField == -2) st.instField = SoundFaceBinding.STRIP
        if (!friendly(st) && st.instField < -1) st.instField = 0
    }
    fun selectMode(v: ViewController, advanced: Boolean, focus: Boolean = false) {
        MusicalPanelMode.select(v, v.state.soundPanel("ws"), advanced, focus)
        settle(v.state)
    }
    fun rename(v: ViewController) {
        val st = v.state
        val panel = st.soundPanel("ws")
        panel.invalidate()
        st.instField = 1
        val slot = st.instrument
        val revision = panel.revision
        val document = v.session.documentVersion
        val initial = v.session.song.wsInstrument(slot)?.name.orEmpty()
        v.session.requestText("Sound name", initial, WsInstrumentView.NAME_MAX) { name ->
            if (v.state !== st || st.kind != ViewKind.INSTRUMENT || st.instrument != slot || st.instField != 1 ||
                panel.advanced || panel.revision != revision || v.session.documentVersion != document) return@requestText
            v.session.editWsInstrument(slot, "Rename sound") { it.copy(name = name.take(WsInstrumentView.NAME_MAX)) }
        }
    }
    fun moveSlot(v: ViewController, delta: Int) {
        val st = v.state
        val field = st.instField
        if (v.editHeld) { v.useEdit(); st.soundPanel("ws").editBlocked = true }
        WsInstrumentView.moveSlot(v, delta)
        st.instField = field
        settle(st)
    }
    fun lane(v: ViewController, next: Int) {
        val st = v.state
        val sound = v.session.song.ws
        val ins = WsInstrumentView.sound(v.session.song, st) ?: defaultWsInstrument(st.instrument)
        val n = next.coerceIn(0, WsRules.laneCount(sound.color) - 1)
        if (!WsValidator.fits(sound, ins, n) || st.listenChannel == n) return
        st.soundPanel("ws").invalidate()
        if (v.editHeld) { v.useEdit(); st.soundPanel("ws").editBlocked = true }
        st.listenChannel = n
        WsInstrumentView.publish(v)
        if (v.auditionHeld) WsInstrumentView.audition(v)
    }
    fun cycleLane(v: ViewController, delta: Int) {
        val ins = WsInstrumentView.sound(v.session.song, v.state) ?: defaultWsInstrument(v.state.instrument)
        val count = v.session.song.system.channels.size
        val current = WsInstrumentView.listenChannel(v.session.song, v.state, ins)
        for (step in 1..count) {
            val next = (current + step * delta).mod(count)
            if (WsValidator.fits(v.session.song.ws, ins, next)) { lane(v, next); return }
        }
    }
    fun set(v: ViewController, i: Int, value: Int) {
        val st = v.state
        val actual = WsInstrumentView.sound(v.session.song, st)
        val ins = actual ?: defaultWsInstrument(st.instrument)
        if (i == 4 && ins.kind != WsKind.SAMPLE) { lane(v, if (ins.kind == WsKind.NOISE) WsRules.NOISE_LANE else value.coerceIn(0, 3)); return }
        val next = WsSoundMacros.apply(i, ins, value, v.session.song.ws, st.listenChannel)
        if (next == ins && actual != null) return
        if (next === ins && WsSoundMacros.reason(i, ins, v.session.song.ws, st.listenChannel) != null) return
        if (i == 0 && value >= 2 && v.session.song.ws.samples.isEmpty()) {
            v.session.note("Add a recording in Advanced / Sample first")
            return
        }
        val restart = v.auditionHeld || (v.editHeld && !st.soundPanel("ws").editBlocked)
        if (v.session.setWsInstrument(st.instrument, next, "Set ${WsSoundMacros.title(i, ins)}")) {
            if (next.kind != ins.kind || next.feed != ins.feed) {
                st.soundPanel("ws").invalidate()
                if (v.editHeld) st.soundPanel("ws").editBlocked = true
            }
            st.listenChannel = WsInstrumentView.listenChannel(v.session.song, st, next)
            if (restart) WsInstrumentView.audition(v)
        }
    }
    /** The Sound face's D-pad; false on Advanced, which [WsInstrumentView] moves itself. */
    fun direction(v: ViewController, dx: Int, dy: Int): Boolean {
        val panel = v.state.soundPanel("ws")
        if (panel.editBlocked && v.editHeld) { v.useEdit(); return true }
        if (panel.advanced) return false
        screenDirection(v, dx, dy)
        return true
    }
    fun press(v: ViewController): Boolean {
        v.state.soundPanel("ws").editBlocked = false
        if (v.state.instField == -1) return true
        if (!friendly(v.state)) return false
        if (v.state.instField >= 2 && WsInstrumentView.sound(v.session.song, v.state) != null) WsInstrumentView.audition(v)
        return true
    }
    fun release(v: ViewController, tap: Boolean): Boolean {
        val panel = v.state.soundPanel("ws")
        if (panel.editBlocked) { panel.editBlocked = false; if (!v.auditionHeld) v.session.releaseAudition(); return true }
        if (v.state.instField == -1) { if (tap) selectMode(v, !panel.advanced, true); return true }
        if (!friendly(v.state)) return false
        if (v.state.instField == SoundFaceBinding.STRIP) { if (tap) WsInstrumentView.slotTap(v); return true }
        if (!v.auditionHeld) v.session.releaseAudition()
        if (tap && v.state.instField in 2..5 && WsInstrumentView.sound(v.session.song, v.state) == null)
            v.session.setWsInstrument(v.state.instrument, defaultWsInstrument(v.state.instrument), "New sound")
        return true
    }
    fun clear(v: ViewController): Boolean {
        if (v.state.instField == -1 || v.state.soundPanel("ws").editBlocked) return true
        if (!friendly(v.state)) return false
        if (v.state.instField == SoundFaceBinding.STRIP) WsInstrumentView.emptySlot(v)
        if (v.state.instField == 1) v.session.editWsInstrument(v.state.instrument, "Rename sound") {
            it.copy(name = ViewController.deleteChar(it.name, v.state.textPos))
        }
        return true
    }
    fun heard(v: ViewController) { if (v.auditionHeld || v.editHeld) WsInstrumentView.audition(v) }
}
