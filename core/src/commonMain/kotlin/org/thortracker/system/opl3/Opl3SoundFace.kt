package org.thortracker.system.opl3

import org.thortracker.editor.ViewController
import org.thortracker.system.fm.FmControls
import org.thortracker.system.fm.FmFocus
import org.thortracker.system.panel.FocusMap
import org.thortracker.system.panel.SoundFaceBinding

internal object Opl3SoundFace : SoundFaceBinding<Opl3Instrument>("opl3", Opl3InstrumentView.NAME_MAX) {
    override fun current(v: ViewController) = Opl3InstrumentView.sound(v.session.song, v.state)
    override fun empty(v: ViewController) = defaultOpl3Instrument(v.state.instrument)
    override fun name(patch: Opl3Instrument) = patch.name
    override fun named(patch: Opl3Instrument, name: String) = patch.copy(name = name)
    override fun store(v: ViewController, patch: Opl3Instrument, label: String) = v.session.setOpl3Instrument(v.state.instrument, patch, label)
    override fun move(v: ViewController, delta: Int) = Opl3InstrumentView.moveSlot(v, delta)
    override fun publish(v: ViewController) = Opl3InstrumentView.publish(v)
    override fun audition(v: ViewController) = Opl3InstrumentView.audition(v)
    override fun count(patch: Opl3Instrument) = Opl3SoundMacros.labels.size
    override fun controlCount(v: ViewController) = Opl3SoundMacros.labels.size
    override fun label(patch: Opl3Instrument, control: Int) = Opl3SoundMacros.labels[control]
    override fun maximum(patch: Opl3Instrument, control: Int) = Opl3SoundMacros.maxima[control]
    override fun value(patch: Opl3Instrument, control: Int) = Opl3SoundMacros.value(patch, control)
    override fun text(patch: Opl3Instrument, control: Int) = if (enabled(patch, control)) Opl3SoundMacros.text(control, value(patch, control)) else "No modulators"
    override fun hint(patch: Opl3Instrument, control: Int) = Opl3SoundMacros.hints[control]
    override fun enabled(patch: Opl3Instrument, control: Int) = Opl3SoundMacros.enabled(patch, control)
    override fun set(patch: Opl3Instrument, control: Int, value: Int) = Opl3SoundMacros.set(patch, control, value)

    /** [Opl3CartSoundPainter] drew the six controls in one row (a wide canvas), not two rows of three. */
    const val ONE_ROW = 1

    /**
     * The Sound face as it stands: the name and the mode tab across the header, the strip, then the six controls in
     * two rows of three under the organ (the classic look, and the Cartridge on a narrow canvas), or in one row where
     * the Cartridge has the width, each at its drawn share.
     */
    private val TWO_ROWS = FmFocus.sound(FmFocus.edges(32, 36, 32), FmFocus.edges(26, 50, 24))
    private val ONE_ROW_MAP = FmFocus.sound(FmFocus.edges(120, 62, 126, 96, 62, 78))

    override fun soundMap(v: ViewController): FocusMap = if (panel(v).arrangement == ONE_ROW) ONE_ROW_MAP else TWO_ROWS
    override val followsScreen: Boolean get() = true
    override val coarseSlots: Int get() = FmControls.COARSE
    override fun stripTap(v: ViewController) { Opl3InstrumentView.slotTap(v) }
    override fun stripClear(v: ViewController) = Opl3InstrumentView.emptySlot(v)
}
