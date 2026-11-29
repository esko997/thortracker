package org.thortracker.system.sms

import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.Hint
import org.thortracker.editor.NameEdit
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewState
import org.thortracker.model.Song
import org.thortracker.system.fm.FmControls
import org.thortracker.system.panel.FocusMap
import org.thortracker.system.panel.MusicalPanelMode
import org.thortracker.system.panel.SoundFaceBinding
import org.thortracker.system.panel.SoundFocus

/**
 * The Master System's Sound face. Fields: -1 the mode tab, [STRIP] the slot strip, [LISTEN] the Listen plate on the
 * display, 1 the name and 2+ the kind's musical controls.
 *
 * The D-pad follows the screen ([SoundFocus], maps in [SOUND_MAPS]): Up and Down move between the header (name and
 * mode tab), the strip, the Listen plate at the top right of the display and the controls under it; Left and Right
 * move along a row and pick the sound on the strip. L1/R1 pick the previous or next sound from anywhere, on both
 * faces. Edit+direction changes what is focused: the mode, the Listen channel, a letter (Edit+Left/Right moves the
 * letter cursor, Edit+Up/Down changes the letter), the slot ([FmControls.COARSE] at a time with Edit+Up/Down) or the
 * control's value.
 */
internal object SmsSoundFace {
    /** The slot strip on the Sound face (Advanced keeps field 0 for it). */
    const val STRIP = SoundFaceBinding.STRIP

    /** The Listen plate at the right end of the display's strip: Edit+Left/Right changes the channel Listen plays on. */
    const val LISTEN = -4

    /**
     * The Sound face in the Cartridge layout, one map per kind of sound: the name and the mode tab across the header,
     * the strip, the Listen plate at the right of the display's strip, then the kind's controls in one row under the
     * display, as wide as they are drawn ([SmsCartSoundPainter]'s weights).
     */
    private val SOUND_MAPS = Array(SmsInstrumentKind.entries.size) { k ->
        val weights = SmsCartSoundPainter.WEIGHTS[k]
        val map = FocusMap.Builder()
            .at(SoundFocus.key(1), 0, 0, 70).at(SoundFocus.key(-1), 0, 70, FocusMap.WIDTH)
            .at(SoundFocus.key(STRIP), 1, 0, FocusMap.WIDTH, selector = true)
            .at(SoundFocus.key(LISTEN), 2, 70, FocusMap.WIDTH)
        var x = 0
        for (i in weights.indices) {
            val end = if (i == weights.size - 1) FocusMap.WIDTH else x + weights[i]
            map.at(SoundFocus.key(2 + i), 3, x, end)
            x = end
        }
        map.build()
    }

    internal fun soundMap(song: Song, st: ViewState): FocusMap = SOUND_MAPS[SmsInstrumentView.kind(song, st).ordinal]

    fun friendly(st: ViewState) = !st.soundPanel("sms").advanced
    fun controls(song: Song, st: ViewState) = SmsSoundMacros.controls(SmsInstrumentView.kind(song, st))
    fun settle(song: Song, st: ViewState) {
        if (!friendly(st)) {
            // The strip is field 0 on Advanced, and Advanced has no Listen plate of its own: its Listen row is a row.
            if (st.instField < -1) st.instField = 0
            return
        }
        if (st.instField == 0) st.instField = 2
        st.instField = st.instField.coerceIn(LISTEN, controls(song, st).size + 1)
    }
    fun selectMode(v: ViewController, advanced: Boolean, keep: Boolean = false) {
        MusicalPanelMode.select(v, v.state.soundPanel("sms"), advanced, keep)
        settle(v.session.song, v.state)
    }

    /** L1/R1 from anywhere: the previous or next sound, the cursor staying where it is (on Advanced, on its kind of row). */
    fun moveSlot(v: ViewController, delta: Int) {
        val field = v.state.instField
        if (v.editHeld) { v.useEdit(); v.state.soundPanel("sms").editBlocked = true }
        SmsInstrumentView.moveSlot(v, delta)
        if (friendly(v.state) || field < 0) v.state.instField = field
        settle(v.session.song, v.state)
    }

    /** The strip's own slot step: navigation, so a held Edit goes on stepping rather than being used up. */
    private fun stepSlot(v: ViewController, delta: Int) {
        val field = v.state.instField
        SmsInstrumentView.moveSlot(v, delta)
        v.state.instField = field
        settle(v.session.song, v.state)
    }

    /** Steps the Listen channel to the next one that plays this kind of sound; [pinned] ends a held Edit's gesture. */
    fun listen(v: ViewController, delta: Int, pinned: Boolean = true) {
        val st = v.state
        val layout = v.session.song.sms.layout
        val ins = SmsInstrumentView.sound(v.session.song, st)
        st.soundPanel("sms").invalidate()
        if (pinned && v.editHeld) { v.useEdit(); st.soundPanel("sms").editBlocked = true }
        var channel = st.listenChannel
        repeat(layout.channelCount) {
            channel = (channel + delta).mod(layout.channelCount)
            if (ins == null || layout.instrumentKind(channel) == ins.kind) {
                st.listenChannel = channel
                settle(v.session.song, st)
                if (v.auditionHeld) SmsInstrumentView.audition(v)
                return
            }
        }
    }
    fun direction(v: ViewController, dx: Int, dy: Int): Boolean {
        val st = v.state
        val panel = st.soundPanel("sms")
        if (panel.editBlocked && v.editHeld) { v.useEdit(); return true }
        if (panel.advanced) return false
        if (v.editHeld) {
            v.useEdit()
            when (st.instField) {
                -1 -> if (dx != 0) selectMode(v, dx > 0, true)
                STRIP -> { val d = dx + dy * FmControls.COARSE; if (d != 0) stepSlot(v, d) }
                LISTEN -> if (dx != 0) listen(v, dx, pinned = false)
                1 -> if (dx != 0) st.textPos = (st.textPos + dx).coerceIn(0, SmsInstrumentView.NAME_MAX - 1) else {
                    val ins = SmsInstrumentView.sound(v.session.song, st) ?: defaultSmsInstrument(st.instrument, SmsInstrumentView.kind(v.session.song, st))
                    v.session.setSmsInstrument(st.instrument, ins.named(NameEdit.edit(ins.name, st.textPos, dy, SmsInstrumentView.NAME_MAX)), "Rename sound")
                }
                else -> controls(v.session.song, st).getOrNull(st.instField - 2)?.let { c ->
                    val actual = SmsInstrumentView.sound(v.session.song, st)
                    val ins = actual ?: defaultSmsInstrument(st.instrument, SmsInstrumentView.kind(v.session.song, st))
                    val next = SmsSoundMacros.step(c, ins, dx + dy * if (c.maximum > 15) 4 else 1)
                    if (next !== ins && v.session.setSmsInstrument(st.instrument, next, "Set ${c.label}")) heard(v)
                }
            }
            return true
        }
        if (dx != 0 && st.instField == STRIP) { stepSlot(v, dx); return true }
        val next = SoundFocus.move(soundMap(v.session.song, st), panel, SoundFocus.key(st.instField), dx, dy)
        if (next != SoundFocus.NONE) {
            st.instField = SoundFocus.field(next)
            st.textPos = 0
        }
        return true
    }

    /** Edit tapped on the strip: an empty slot gets its kind's starting sound, a sound is selected for entry. */
    fun stripTap(v: ViewController) {
        val st = v.state
        val session = v.session
        val slot = st.instrument
        val kind = SmsInstrumentView.kind(session.song, st)
        if (SmsInstrumentView.sound(session.song, st) == null) {
            session.setSmsInstrument(slot, defaultSmsInstrument(slot, kind), "New sound")
            session.note("Sound ${EditorSession.hex2(slot)}: ${SmsInstrumentView.typeText(kind)} to start from")
        } else {
            SmsInstrumentView.publish(v)
            session.note("Sound ${EditorSession.hex2(slot)} selected for entry")
        }
    }

    /** Clear tapped on the strip: the slot is emptied, and notes naming it are refused. */
    fun stripClear(v: ViewController) {
        val slot = v.state.instrument
        v.session.setSmsInstrument(slot, null, "Empty sound")
        v.session.note("Sound ${EditorSession.hex2(slot)} is empty: notes naming it are refused")
    }

    fun heard(v: ViewController) {
        if (v.auditionHeld || v.editHeld) SmsInstrumentView.audition(v)
    }
    fun command(v: ViewController, action: Action): Boolean {
        val panel = v.state.soundPanel("sms")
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
            Action.COPY -> v.session.copySmsInstrument(v.state.instrument)
            Action.PASTE -> { v.session.pasteSms(v.state.instrument, null); settle(v.session.song, v.state) }
            Action.CUT -> { v.session.copySmsInstrument(v.state.instrument); v.session.setSmsInstrument(v.state.instrument, null, "Cut sound"); settle(v.session.song, v.state) }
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
                h += Hint(v.k(Action.EDIT), if (SmsInstrumentView.sound(v.session.song, st) == null) "Make a sound here" else "Use for entry")
                h += Hint(v.k(Action.CLEAR), "Empty the slot")
            }
            -1 -> { h += Hint(v.keys.dpad(), "Move"); h += Hint(v.editLr(), "Sound / Advanced"); h += Hint(v.channels(), "Sound") }
            1 -> {
                h += Hint(v.keys.dpad(), "Move"); h += Hint(v.editUd(), "Change letter"); h += Hint(v.editLr(), "Letter cursor")
                h += Hint(v.k(Action.CLEAR), "Delete letter")
            }
            LISTEN -> { h += Hint(v.keys.dpad(), "Move"); h += Hint(v.editLr(), "Listen channel"); h += Hint(v.channels(), "Sound") }
            else -> {
                h += Hint(v.keys.dpad(), "Move"); h += Hint(v.keys.held(Action.EDIT, v.keys.dpad()), "Shape sound")
                h += Hint(v.channels(), "Sound")
            }
        }
        h += Hint(v.k(Action.AUDITION), "Listen")
        h += Hint(v.octaves(), "Listen pitch")
        h += Hint(v.copyPaste(), "Copy/paste sound")
    }
}
