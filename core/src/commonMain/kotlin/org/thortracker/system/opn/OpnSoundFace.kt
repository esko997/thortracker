package org.thortracker.system.opn

import org.thortracker.editor.ViewController
import org.thortracker.system.fm.FmControls
import org.thortracker.system.fm.FmFocus
import org.thortracker.system.panel.FocusMap
import org.thortracker.system.panel.SoundFaceBinding

internal object OpnSoundFace : SoundFaceBinding<OpnInstrument>("opn", OpnInstrumentView.NAME_MAX) {
    override fun current(v: ViewController) = OpnInstrumentView.sound(v.session.song, v.state)
    override fun empty(v: ViewController) = OpnEdits.newSound(v.session.song.opn.chip, OpnInstrumentView.part(v.session.song, v.state), v.state.instrument)
    override fun name(patch: OpnInstrument) = patch.name
    override fun named(patch: OpnInstrument, name: String) = patch.named(name)
    override fun store(v: ViewController, patch: OpnInstrument, label: String) = OpnEdits.set(v.session, v.state.instrument, patch, label)
    override fun move(v: ViewController, delta: Int) = OpnInstrumentView.moveSlot(v, delta)
    override fun publish(v: ViewController) = OpnInstrumentView.publish(v)
    override fun audition(v: ViewController) = OpnInstrumentView.audition(v)
    override fun count(patch: OpnInstrument) = OpnSoundMacros.labels(patch).size
    override fun controlCount(v: ViewController) = if (OpnInstrumentView.part(v.session.song, v.state) == OpnPart.RHYTHM) 2 else 5
    override fun label(patch: OpnInstrument, control: Int) = OpnSoundMacros.labels(patch)[control]
    override fun maximum(patch: OpnInstrument, control: Int) = OpnSoundMacros.maximum(patch, control)
    override fun value(patch: OpnInstrument, control: Int) = OpnSoundMacros.value(patch, control)
    override fun text(patch: OpnInstrument, control: Int) = OpnSoundMacros.text(patch, control)
    override fun hint(patch: OpnInstrument, control: Int) = OpnSoundMacros.hint(patch, control)
    override fun enabled(patch: OpnInstrument, control: Int) = OpnSoundMacros.enabled(patch, control)
    override fun set(patch: OpnInstrument, control: Int, value: Int) = OpnSoundMacros.set(patch, control, value)

    /**
     * The Cartridge Sound face of each part, as [OpnCartSoundPainter] draws it: the name and the mode tab across the
     * header, the strip, then the part's controls in one row under the display at their drawn shares of it.
     */
    private val SOUND_MAPS: Array<FocusMap> = arrayOf(
        FmFocus.sound(FmFocus.edges(24, 19, 21, 15, 21)),
        FmFocus.sound(FmFocus.edges(18, 18, 15, 15, 34)),
        FmFocus.sound(FmFocus.edges(58, 42)),
        FmFocus.sound(FmFocus.edges(20, 22, 17, 19, 22)),
    )

    override fun soundMap(v: ViewController): FocusMap = SOUND_MAPS[OpnInstrumentView.part(v.session.song, v.state).ordinal]
    override val followsScreen: Boolean get() = true
    override val coarseSlots: Int get() = FmControls.COARSE
    override fun stripTap(v: ViewController) { OpnInstrumentView.slotTap(v) }
    override fun stripClear(v: ViewController) = OpnInstrumentView.emptySlot(v)
}
