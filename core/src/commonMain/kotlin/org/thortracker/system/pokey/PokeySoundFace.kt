package org.thortracker.system.pokey

import org.thortracker.editor.Action
import org.thortracker.editor.Hint
import org.thortracker.editor.NameEdit
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewState
import org.thortracker.system.panel.FocusMap
import org.thortracker.system.panel.MusicalPanelMode
import org.thortracker.system.panel.SoundFaceBinding
import org.thortracker.system.panel.SoundFocus

/**
 * The POKEY Sound face's controller. Fields: -1 the mode tab, [STRIP] the slot strip, 1 the name, 2..7 the six
 * controls. The D-pad follows the screen ([SoundFocus]): Up and Down move between the header, the strip and the
 * controls (one row of six, or two rows of three, as the face last stood them: [MusicalPanelState.across]), Left
 * and Right along a row and, on the strip, pick the sound. L1/R1 pick the previous or next sound from anywhere.
 * Edit+direction changes the focused value; on the name Edit+Left/Right moves the letter cursor and Edit+Up/Down
 * changes the letter.
 */
internal object PokeySoundFace {
    const val COUNT = 6

    /** The slot strip's field on the Sound face (Advanced keeps field 0, its Slot row). */
    const val STRIP = SoundFaceBinding.STRIP

    fun panel(st: ViewState) = st.soundPanel("pokey")
    fun friendly(st: ViewState) = !panel(st).advanced

    /** Whether the cursor is on the slot strip, on either face. */
    fun onStrip(st: ViewState) = if (friendly(st)) st.instField == STRIP else st.instField == 0

    fun settle(st: ViewState) {
        if (st.instField == -2) st.instField = -1
        if (friendly(st) && st.instField == 0) st.instField = 2
        if (!friendly(st) && st.instField == STRIP) st.instField = 0
    }

    /** The share of the row each control takes, as [PokeyCartSoundPainter] draws them, in columns of the face. */
    private val TONE_EDGES = intArrayOf(0, 15, 36, 48, 64, 82, FocusMap.WIDTH)
    private val SAMPLE_EDGES = intArrayOf(0, 15, 32, 49, 65, 82, FocusMap.WIDTH)
    private val TONE_THREE = intArrayOf(0, 30, 74, FocusMap.WIDTH, 0, 31, 65, FocusMap.WIDTH)
    private val SAMPLE_THREE = intArrayOf(0, 30, 65, FocusMap.WIDTH, 0, 31, 65, FocusMap.WIDTH)

    private fun head() = FocusMap.Builder()
        .at(SoundFocus.key(1), 0, 0, 70).at(SoundFocus.key(-1), 0, 70, FocusMap.WIDTH)
        .at(SoundFocus.key(STRIP), 1, 0, FocusMap.WIDTH, selector = true)

    private fun oneRow(edges: IntArray): FocusMap {
        val b = head()
        for (i in 0 until COUNT) b.at(SoundFocus.key(2 + i), 2, edges[i], edges[i + 1])
        return b.build()
    }

    private fun threeByTwo(edges: IntArray): FocusMap {
        val b = head()
        for (i in 0 until COUNT) {
            val row = i / 3
            val c = i % 3
            b.at(SoundFocus.key(2 + i), 2 + row, edges[row * 4 + c], edges[row * 4 + c + 1])
        }
        return b.build()
    }

    private val ONE_ROW = arrayOf(oneRow(TONE_EDGES), oneRow(SAMPLE_EDGES))
    private val THREE = arrayOf(threeByTwo(TONE_THREE), threeByTwo(SAMPLE_THREE))
    private val TWO = head().also { b -> for (i in 0 until COUNT) b.at(SoundFocus.key(2 + i), 2 + i / 2, (i % 2) * 50, (i % 2 + 1) * 50) }.build()

    /** The Sound face as it last stood: one row of six, three by two (Cartridge, classic), or two by three (classic). */
    internal fun soundMap(v: ViewController): FocusMap {
        val sample = if (PokeyInstrumentView.kind(v.session.song, v.state) == PokeyKind.SAMPLE) 1 else 0
        return when (panel(v.state).across) {
            3 -> THREE[sample]
            2 -> TWO
            else -> ONE_ROW[sample]
        }
    }

    fun selectMode(v: ViewController, advanced: Boolean, focus: Boolean = false) {
        MusicalPanelMode.select(v, panel(v.state), advanced, focus)
        settle(v.state)
    }
    fun invalidate(v: ViewController) {
        panel(v.state).invalidate()
        if (v.editHeld) { v.useEdit(); panel(v.state).editBlocked = true }
    }
    /** Another slot; a held Edit is used up and blocked ([block]) unless the step is the strip's own navigation. */
    fun moveSlot(v: ViewController, delta: Int, block: Boolean = true) {
        val field = v.state.instField
        if (block) invalidate(v) else panel(v.state).invalidate()
        PokeyInstrumentView.moveSlot(v, delta, block)
        if (friendly(v.state)) { v.state.instField = field; settle(v.state) }
    }
    fun set(v: ViewController, n: Int, value: Int) {
        val ins = PokeyInstrumentView.sound(v.session.song, v.state) ?: defaultPokeyInstrument(v.state.instrument)

        if ((n == 5 && ins.kind == PokeyKind.SAMPLE) || (n == 0 && value == 4 && v.session.song.pokey.samples.isEmpty())) {
            invalidate(v)
            PokeySampleMenu.open(v.session, v.state.instrument)
            return
        }
        if (!PokeySoundMacros.enabled(v.session.song, ins, n, PokeyInstrumentView.listenChannel(v.state, ins))) return
        val next = PokeySoundMacros.apply(v.session.song, ins, n, value, PokeyInstrumentView.listenChannel(v.state, ins))
        if (next === ins && PokeyInstrumentView.sound(v.session.song, v.state) != null) return
        // A kind change blocks the next held edit, not the audition of this accepted change.
        val restart = v.auditionHeld || (v.editHeld && !panel(v.state).editBlocked && v.state.instField >= 2)
        if (n == 0 && next != ins) invalidate(v)
        if (v.session.setPokeyInstrument(v.state.instrument, next, "Shape sound") && restart) PokeyInstrumentView.audition(v)
    }

    /**
     * The Sound face's directions (Advanced handles its own, so this returns false there unless a blocked Edit is to
     * be used up): bare directions move the cursor as the face stands, and pick the slot on the strip; Edit+direction
     * switches the mode on the mode tab, steps the slot on the strip (Up/Down by [PokeyInstrumentView.COARSE]), moves
     * the letter cursor (Left/Right) or changes the letter (Up/Down) on the name, or shapes the control.
     */
    fun direction(v: ViewController, dx: Int, dy: Int): Boolean {
        val st = v.state
        val p = panel(st)
        if (p.editBlocked && v.editHeld) { v.useEdit(); return true }
        if (p.advanced) return false
        if (v.editHeld) {
            v.useEdit()
            when (st.instField) {
                -1 -> if (dx != 0) selectMode(v, dx > 0, true)
                STRIP -> { val d = dx + dy * PokeyInstrumentView.COARSE; if (d != 0) moveSlot(v, d, block = false) }
                1 -> if (dx != 0) st.textPos = (st.textPos + dx).coerceIn(0, PokeyInstrumentView.NAME_MAX - 1)
                    else v.session.editPokeyInstrument(st.instrument, "Rename sound") {
                        it.copy(name = NameEdit.edit(it.name, st.textPos, dy, PokeyInstrumentView.NAME_MAX))
                    }
                else -> {
                    val n = (st.instField - 2).coerceIn(0, COUNT - 1)
                    val ins = PokeyInstrumentView.sound(v.session.song, st) ?: defaultPokeyInstrument(st.instrument)
                    val old = PokeySoundMacros.value(v.session.song, ins, n)
                    val delta = dx + dy * (if (ins.kind == PokeyKind.SAMPLE && n == 2) 100 else if (ins.kind == PokeyKind.SAMPLE && n == 3) 12 else 1)
                    if (delta != 0) set(v, n, if (old == null) 0 else old + delta)
                }
            }
            return true
        }
        if (dx != 0 && st.instField == STRIP) { moveSlot(v, dx, block = false); return true }
        val next = SoundFocus.move(soundMap(v), p, SoundFocus.key(st.instField), dx, dy)
        if (next != SoundFocus.NONE) {
            st.instField = SoundFocus.field(next)
            st.textPos = 0
        }
        return true
    }
    fun heard(v: ViewController) {
        if (v.auditionHeld || v.editHeld && v.state.instField >= 2) PokeyInstrumentView.audition(v)
    }
    fun command(v: ViewController, a: Action): Boolean {
        if (panel(v.state).editBlocked && v.editHeld) { v.useEdit(); return true }
        // L1/R1 pick the previous or next sound from anywhere, on both faces, as they pick the channel in the Pattern view.
        if (a == Action.PREV_CHANNEL || a == Action.NEXT_CHANNEL) {
            moveSlot(v, if (a == Action.NEXT_CHANNEL) 1 else -1)
            return true
        }
        if (!friendly(v.state)) return false
        when (a) {
            Action.COPY -> { v.session.copyPokeyInstrument(v.state.instrument); return true }
            Action.PASTE -> { invalidate(v); v.session.pastePokey(v.state.instrument, null); return true }
            Action.CUT -> { invalidate(v); v.session.copyPokeyInstrument(v.state.instrument); v.session.setPokeyInstrument(v.state.instrument, null, "Cut sound"); return true }
            else -> return false
        }
    }

    /** Most important first, for a footer with room for three or four: move, change, the sound, Listen. */
    fun hints(v: ViewController, h: MutableList<Hint>) {
        val st = v.state
        when (st.instField) {
            STRIP -> {
                h += Hint(v.lr(), "Sound")
                h += Hint(v.ud(), "Move")
                h += Hint(v.k(Action.EDIT), if (PokeyInstrumentView.sound(v.session.song, st) == null) "Make a sound here" else "Use for entry")
                h += Hint(v.k(Action.CLEAR), "Empty the slot")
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
