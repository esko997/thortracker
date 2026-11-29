package org.thortracker.system.ay

import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.Hint
import org.thortracker.editor.NameEdit
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewState
import org.thortracker.system.fm.FmControls
import org.thortracker.system.panel.FocusMap
import org.thortracker.system.panel.MusicalPanelMode
import org.thortracker.system.panel.SoundFaceBinding
import org.thortracker.system.panel.SoundFocus

/**
 * The AY's Sound face. Fields: -1 the mode tab, [STRIP] the slot strip, [LISTEN] the three channel pads on the
 * display, 1 the name and 2+ the five musical controls.
 *
 * The D-pad follows the screen ([SoundFocus], [SOUND_MAP]): Up and Down move between the header (name and mode tab),
 * the strip, the channel pads at the foot of the display and the controls under it; Left and Right move along a
 * row and pick the sound on the strip. L1/R1 pick the previous or next sound from anywhere, on both faces.
 * Edit+direction changes what is focused: the mode, the Listen channel, a letter (Edit+Left/Right moves the letter
 * cursor, Edit+Up/Down changes the letter), the slot ([FmControls.COARSE] at a time with Edit+Up/Down) or the
 * control's value.
 */
internal object AySoundFace {
    /** The slot strip on the Sound face (Advanced keeps field 0 for it). */
    const val STRIP = SoundFaceBinding.STRIP

    /** The channel pads at the foot of the display: Edit+Left/Right changes the channel Listen plays on. */
    const val LISTEN = -4

    /**
     * The Sound face in the Cartridge layout: the name and the mode tab across the header, the strip, the three
     * channel pads across the foot of the display, then the five controls in one row under it, as wide as they are
     * drawn ([AyCartSoundPainter]'s shares).
     */
    private val SOUND_MAP = FocusMap.Builder()
        .at(SoundFocus.key(1), 0, 0, 70).at(SoundFocus.key(-1), 0, 70, FocusMap.WIDTH)
        .at(SoundFocus.key(STRIP), 1, 0, FocusMap.WIDTH, selector = true)
        .at(SoundFocus.key(LISTEN), 2, 0, FocusMap.WIDTH)
        .apply {
            val share = AyCartSoundPainter.SHARE
            var total = 0
            for (s in share) total += s
            var sum = 0
            var x = 0
            for (i in share.indices) {
                sum += share[i]
                val end = if (i == share.size - 1) FocusMap.WIDTH else FocusMap.WIDTH * sum / total
                at(SoundFocus.key(2 + i), 3, x, end)
                x = end
            }
        }
        .build()

    internal fun soundMap(): FocusMap = SOUND_MAP

    fun friendly(st: ViewState) = !st.soundPanel("ay").advanced
    fun settle(st: ViewState) {
        if (friendly(st)) { if (st.instField == 0) st.instField = 2 }
        // The strip is field 0 on Advanced, and Advanced has no pads of its own to focus: its Listen row is a row.
        else if (st.instField < -1) st.instField = 0
    }
    fun selectMode(v: ViewController, advanced: Boolean, keep: Boolean = false) {
        MusicalPanelMode.select(v, v.state.soundPanel("ay"), advanced, keep)
        settle(v.state)
    }

    /** L1/R1 from anywhere: the previous or next sound, the cursor staying where it is. */
    fun moveSlot(v: ViewController, delta: Int) {
        val field = v.state.instField
        val panel = v.state.soundPanel("ay")
        if (v.editHeld) { v.useEdit(); panel.editBlocked = true }
        AyInstrumentView.moveSlot(v, delta)
        v.state.instField = field
        settle(v.state)
    }

    /** The strip's own slot step: navigation, so a held Edit goes on stepping rather than being used up. */
    private fun stepSlot(v: ViewController, delta: Int) {
        val field = v.state.instField
        AyInstrumentView.moveSlot(v, delta)
        v.state.instField = field
        settle(v.state)
    }

    /** Steps the Listen channel through A, B and C; [pinned] ends a held Edit's gesture (a touch, not a direction). */
    fun listen(v: ViewController, delta: Int, pinned: Boolean = true) {
        val panel = v.state.soundPanel("ay")
        panel.invalidate()
        if (pinned && v.editHeld) { v.useEdit(); panel.editBlocked = true }
        v.state.listenChannel = (v.state.listenChannel + delta).mod(3)
        if (v.auditionHeld) AyInstrumentView.audition(v)
    }
    fun direction(v: ViewController, dx: Int, dy: Int): Boolean {
        val st = v.state
        val panel = st.soundPanel("ay")
        if (panel.editBlocked && v.editHeld) { v.useEdit(); return true }
        if (panel.advanced) return false
        if (v.editHeld) {
            v.useEdit()
            when (st.instField) {
                -1 -> if (dx != 0) selectMode(v, dx > 0, true)
                STRIP -> { val d = dx + dy * FmControls.COARSE; if (d != 0) stepSlot(v, d) }
                LISTEN -> if (dx != 0) listen(v, dx, pinned = false)
                1 -> if (dx != 0) st.textPos = (st.textPos + dx).coerceIn(0, AyInstrumentView.NAME_MAX - 1) else {
                    val ins = AyInstrumentView.sound(v.session.song, st) ?: defaultAyInstrument(st.instrument)
                    v.session.setAyInstrument(st.instrument, ins.copy(name = NameEdit.edit(ins.name, st.textPos, dy, AyInstrumentView.NAME_MAX)), "Rename sound")
                }
                else -> AySoundControl.entries.getOrNull(st.instField - 2)?.let { c ->
                    val ins = AyInstrumentView.sound(v.session.song, st) ?: defaultAyInstrument(st.instrument)
                    val next = AySoundMacros.step(c, ins, dx + dy)
                    if (next !== ins && v.session.setAyInstrument(st.instrument, next, "Set ${c.label}")) heard(v)
                }
            }
            return true
        }
        if (dx != 0 && st.instField == STRIP) { stepSlot(v, dx); return true }
        val next = SoundFocus.move(SOUND_MAP, panel, SoundFocus.key(st.instField), dx, dy)
        if (next != SoundFocus.NONE) {
            st.instField = SoundFocus.field(next)
            st.textPos = 0
        }
        return true
    }

    /** Edit tapped on the strip: an empty slot gets a new sound to start from, a sound is selected for entry. */
    fun stripTap(v: ViewController) {
        val session = v.session
        val slot = v.state.instrument
        if (AyInstrumentView.sound(session.song, v.state) == null) {
            session.setAyInstrument(slot, defaultAyInstrument(slot), "New sound")
            session.note("Sound ${EditorSession.hex2(slot)}: a new sound ($AY_STARTING_PRESET) to start from")
        } else {
            AyInstrumentView.publish(v)
            session.note("Sound ${EditorSession.hex2(slot)} selected for entry")
        }
    }

    /** Clear tapped on the strip: the slot is emptied, and notes naming it are refused. */
    fun stripClear(v: ViewController) {
        val slot = v.state.instrument
        v.session.setAyInstrument(slot, null, "Empty sound")
        v.session.note("Sound ${EditorSession.hex2(slot)} is empty: notes naming it are refused")
    }

    fun heard(v: ViewController) {
        if (v.auditionHeld || v.editHeld) AyInstrumentView.audition(v)
    }
    fun command(v: ViewController, action: Action): Boolean {
        val panel = v.state.soundPanel("ay")
        if (panel.editBlocked && v.editHeld) { v.useEdit(); return true }
        if (action == Action.PASTE || action == Action.CUT || action == Action.DUPLICATE) {
            panel.invalidate()
            if (v.editHeld) { v.useEdit(); panel.editBlocked = true }
        }
        // L1/R1 pick the previous or next sound from anywhere, both faces, as they pick the channel in the Pattern view.
        if (action == Action.PREV_CHANNEL || action == Action.NEXT_CHANNEL) {
            moveSlot(v, if (action == Action.NEXT_CHANNEL) 1 else -1)
            return true
        }
        if (!friendly(v.state)) return false
        when (action) {
            Action.COPY -> v.session.copyAyInstrument(v.state.instrument)
            Action.PASTE -> v.session.pasteAy(v.state.instrument, null)
            Action.CUT -> { v.session.copyAyInstrument(v.state.instrument); v.session.setAyInstrument(v.state.instrument, null, "Cut sound") }
            else -> return false
        }
        return true
    }

    /** Most important first, for a footer with room for three or four: move, change, the sound, Listen. */
    fun hints(v: ViewController, h: MutableList<Hint>) {
        val st = v.state
        when (st.instField) {
            STRIP -> {
                h += Hint(v.lr(), "Sound"); h += Hint(v.ud(), "Move")
                h += Hint(v.k(Action.EDIT), if (AyInstrumentView.sound(v.session.song, st) == null) "Make a sound here" else "Use for entry")
                h += Hint(v.k(Action.CLEAR), "Empty the slot")
            }
            -1 -> { h += Hint(v.keys.dpad(), "Move"); h += Hint(v.editLr(), "Sound / Advanced"); h += Hint(v.channels(), "Sound") }
            1 -> {
                h += Hint(v.keys.dpad(), "Move"); h += Hint(v.editUd(), "Change letter"); h += Hint(v.editLr(), "Letter cursor")
                h += Hint(v.k(Action.CLEAR), "Delete letter")
            }
            LISTEN -> { h += Hint(v.keys.dpad(), "Move"); h += Hint(v.editLr(), "Listen channel A/B/C"); h += Hint(v.channels(), "Sound") }
            else -> {
                h += Hint(v.keys.dpad(), "Move"); h += Hint(v.keys.held(Action.EDIT, v.keys.dpad()), "Shape sound")
                h += Hint(v.channels(), "Sound")
            }
        }
        h += Hint(v.k(Action.AUDITION), "Listen"); h += Hint(v.octaves(), "Listen pitch")
        h += Hint(v.copyPaste(), "Copy/paste sound")
    }
}
