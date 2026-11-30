package org.thortracker.system.opm

import org.thortracker.editor.ViewController
import org.thortracker.system.fm.FmControls
import org.thortracker.system.panel.FocusMap
import org.thortracker.system.panel.SoundFaceBinding
import org.thortracker.system.panel.SoundFocus

internal object OpmSoundFace : SoundFaceBinding<OpmInstrument>("opm", OpmInstrumentView.NAME_MAX) {
    override fun current(v: ViewController) = OpmInstrumentView.sound(v.session.song, v.state)
    override fun empty(v: ViewController) = defaultOpmInstrument(v.state.instrument)
    override fun name(patch: OpmInstrument) = patch.name
    override fun named(patch: OpmInstrument, name: String) = patch.copy(name = name)
    override fun store(v: ViewController, patch: OpmInstrument, label: String) = v.session.setOpmInstrument(v.state.instrument, patch, label)
    override fun move(v: ViewController, delta: Int) = OpmInstrumentView.moveSlot(v, delta)
    override fun publish(v: ViewController) = OpmInstrumentView.publish(v)
    override fun audition(v: ViewController) = OpmInstrumentView.audition(v)
    override fun count(patch: OpmInstrument) = OpmSoundMacros.labels.size
    override fun controlCount(v: ViewController) = OpmSoundMacros.labels.size
    override fun label(patch: OpmInstrument, control: Int) = OpmSoundMacros.labels[control]
    override fun maximum(patch: OpmInstrument, control: Int) = OpmSoundMacros.maxima[control]
    override fun value(patch: OpmInstrument, control: Int) = OpmSoundMacros.value(patch, control)
    override fun text(patch: OpmInstrument, control: Int) = if (enabled(patch, control)) OpmSoundMacros.text(control, value(patch, control)) else "No modulators"
    override fun hint(patch: OpmInstrument, control: Int) = OpmSoundMacros.hints[control]
    override fun enabled(patch: OpmInstrument, control: Int) = OpmSoundMacros.enabled(patch, control)
    override fun set(patch: OpmInstrument, control: Int, value: Int) = OpmSoundMacros.set(patch, control, value)

    /**
     * The Cartridge Sound face: the name and the mode tab across the header, the strip, then the six controls in one
     * row under the display, as wide as they are drawn (the chips wider than the sliders, Bite the narrowest).
     */
    private val SOUND_MAP = FocusMap.Builder()
        .at(SoundFocus.key(1), 0, 0, 70).at(SoundFocus.key(-1), 0, 70, FocusMap.WIDTH)
        .at(SoundFocus.key(STRIP), 1, 0, FocusMap.WIDTH, selector = true)
        .at(SoundFocus.key(2), 2, 0, 17).at(SoundFocus.key(3), 2, 17, 36).at(SoundFocus.key(4), 2, 36, 55)
        .at(SoundFocus.key(5), 2, 55, 66).at(SoundFocus.key(6), 2, 66, 81).at(SoundFocus.key(7), 2, 81, FocusMap.WIDTH)
        .build()

    override fun soundMap(v: ViewController): FocusMap = SOUND_MAP
    override val followsScreen: Boolean get() = true
    override val coarseSlots: Int get() = FmControls.COARSE
    override fun stripTap(v: ViewController) { OpmInstrumentView.slotTap(v) }
    override fun stripClear(v: ViewController) = OpmInstrumentView.emptySlot(v)
}
