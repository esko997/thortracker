package org.thortracker.system.gb

import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.Hint
import org.thortracker.editor.NameEdit
import org.thortracker.editor.Selection
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.model.Song
import org.thortracker.model.Songs
import org.thortracker.system.SystemView
import org.thortracker.system.panel.FocusMap
import org.thortracker.system.panel.MusicalPanelMode
import org.thortracker.system.panel.SoundFocus
import org.thortracker.ui.PaneView
import org.thortracker.ui.Painter

/**
 * The Game Boy's three typed banks share musical Sound and precise Advanced faces beside one bank and slot strip.
 * The mode and its cursors live only in the pane. Fields: -1 the mode tab, -2 the bank tabs, -3 the slot strip on
 * Sound and 0 on Advanced, 1 the name, and 2+ the current face's controls. Holding Edit on a control listens and
 * groups changes into one Undo.
 *
 * The D-pad follows the screen ([SoundFocus], maps in [SOUND_MAPS] and [ADVANCED_MAPS]): Up and Down move between
 * the header, the strip, the bank tabs and the controls (on Advanced, the list beside the screen), Left and Right
 * move along a band; on the strip they pick the sound and on the bank tabs the bank. L1/R1 pick the previous or
 * next sound from anywhere. Edit+direction changes the focused value; on the name, Edit+Left/Right moves the letter
 * cursor and Edit+Up/Down changes the letter.
 */
object GbSoundView : SystemView() {
    /** The bank tabs at the top of the Game Boy's screen. */
    const val BANK_FIELD = -2

    /** The slot strip on Sound (Advanced keeps field 0, so a fresh pane still opens Sound on its first control). */
    const val STRIP_FIELD = -3

    fun kind(state: ViewState): GbBank = GbSystem.kindOf(state.bank)

    fun friendly(state: ViewState): Boolean = !state.gbPanel.advanced

    private fun lastField(state: ViewState) = if (friendly(state)) 1 + GbMusicalMacros.count(kind(state)) else 1 + params(state).size

    /** Whether the cursor is on the slot strip, on either face. */
    fun onStrip(state: ViewState): Boolean = state.instField == STRIP_FIELD || (state.instField == 0 && !friendly(state))

    /**
     * The Sound face in the Cartridge layout: the name and the mode tab across the header, the strip, the bank tabs
     * across the top of the Game Boy's screen, then the musical controls in one row under it (the wave choice wider).
     */
    private val SOUND_MAPS = Array(GbBank.entries.size) { b ->
        val kind = GbBank.entries[b]
        val map = FocusMap.Builder()
            .at(SoundFocus.key(1), 0, 0, 70).at(SoundFocus.key(-1), 0, 70, FocusMap.WIDTH)
            .at(SoundFocus.key(STRIP_FIELD), 1, 0, FocusMap.WIDTH, selector = true)
            .at(SoundFocus.key(BANK_FIELD), 2, 0, FocusMap.WIDTH, selector = true)
        if (kind == GbBank.WAVE) map.at(SoundFocus.key(2), 3, 0, 48).at(SoundFocus.key(3), 3, 48, 74).at(SoundFocus.key(4), 3, 74, FocusMap.WIDTH)
        else map.across(SoundFocus.key(2), SoundFocus.key(1), GbMusicalMacros.count(kind), 3)
        map.build()
    }

    /**
     * The Advanced face: the mode tab, the strip, then the screen on the left (its bank tabs the one thing to focus
     * there, beside the whole list) and the name and every register setting top to bottom on the right.
     */
    private val ADVANCED_MAPS = Array(GbBank.entries.size) { b ->
        val n = SoundParams.forKind(GbBank.entries[b]).size
        val map = FocusMap.Builder()
            .at(SoundFocus.key(-1), 0, 58, FocusMap.WIDTH)
            .at(SoundFocus.key(0), 1, 0, FocusMap.WIDTH, selector = true)
            .at(SoundFocus.key(BANK_FIELD), 2, 0, 58, rows = 1 + n, selector = true)
            .at(SoundFocus.key(1), 2, 58, FocusMap.WIDTH)
        for (i in 0 until n) map.at(SoundFocus.key(2 + i), 3 + i, 58, FocusMap.WIDTH)
        map.build()
    }

    internal fun focusMap(state: ViewState): FocusMap = (if (friendly(state)) SOUND_MAPS else ADVANCED_MAPS)[kind(state).ordinal]

    /** Switching presentation never writes a patch or creates an undo step. Keep physical holds owned by input. */
    internal fun setAdvanced(v: ViewController, advanced: Boolean, keepModeFocus: Boolean = false) {
        MusicalPanelMode.select(v, v.state.gbPanel, advanced, keepModeFocus)
        normalise(v)
    }

    fun params(state: ViewState): List<SoundParam> = SoundParams.forKind(kind(state))

    fun sound(song: Song, state: ViewState): GbInstrument? = song.instrument(kind(state), state.instrument)

    override val gestureLabel = "Edit sound"

    /** A fresh or slot-focused Sound starts on its first control; the strip has a field of its own on each face. */
    override fun normalise(v: ViewController) {
        val st = v.state
        st.bank = st.bank.coerceIn(0, GbBank.entries.size - 1)
        st.instField = st.instField.coerceIn(STRIP_FIELD, lastField(st))
        if (st.instField == 0 && friendly(st)) st.instField = 2
        if (st.instField == STRIP_FIELD && !friendly(st)) st.instField = 0
    }

    override fun subject(state: ViewState): Int = state.bank * 16 + state.instrument

    override fun applyLock(state: ViewState, subject: Int) {
        if (this.subject(state) != subject) {
            state.gbPanel.invalidate()
        }
        state.bank = (subject / 16).coerceIn(0, GbBank.entries.size - 1)
        state.instrument = (subject % 16).coerceIn(1, HugeRules.INSTRUMENT_SLOTS)
    }

    override fun follow(state: ViewState, selection: Selection, song: Song) {
        if (state.bank != selection.bank || state.instrument != selection.instrument) {
            state.gbPanel.invalidate()
        }
        state.bank = selection.bank
        state.instrument = selection.instrument
    }

    fun publish(v: ViewController) {
        val st = v.state
        st.gbPanel.cancelTouch?.invoke()
        val kind = kind(st)
        v.syncLock()
        val session = v.session
        val wave = if (kind == GbBank.WAVE) sound(v.session.song, st)?.wave ?: session.selection.wave else session.selection.wave
        // Sound view suggests where the sound is heard: its waveform for wave sounds, else the keyboard.
        val context = if (kind == GbBank.WAVE) ViewKind.WAVE else ViewKind.KEYBOARD
        session.select(session.selection.copy(bank = GbSystem.bankOf(kind), instrument = st.instrument, wave = wave, context = context))
    }

    /**
     * Bare directions move the cursor as the screen is laid out; on the strip and the bank tabs Left and Right pick
     * the sound or the bank, and past the last bank go on to what stands beside the tabs. Edit+direction changes
     * what is focused: the mode, a letter, the slot or bank, or the control's value.
     */
    override fun direction(v: ViewController, dx: Int, dy: Int) {
        val st = v.state
        if (v.editHeld) {
            v.useEdit()
            when {
                st.instField == -1 -> if (dx != 0) setAdvanced(v, dx > 0, keepModeFocus = true)
                st.gbPanel.editBlocked -> Unit
                st.instField == 1 -> {
                    if (dx != 0) st.textPos = (st.textPos + dx).coerceIn(0, EditorSession.MAX_NAME - 1)
                    else v.session.editInstrument(kind(st), st.instrument, "Rename sound") {
                        it.copy(name = NameEdit.edit(it.name, st.textPos, dy, EditorSession.MAX_NAME))
                    }
                }
                onStrip(st) -> if (dx != 0) moveSlot(v, dx)
                st.instField == BANK_FIELD -> if (dx != 0) stepBank(v, dx)
                else -> adjust(v, dx, dy)
            }
            return
        }
        if (dx != 0 && onStrip(st)) { moveSlot(v, dx); return }
        if (dx != 0 && st.instField == BANK_FIELD && st.bank + dx in GbBank.entries.indices) { stepBank(v, dx); return }
        val next = SoundFocus.move(focusMap(st), st.gbPanel, SoundFocus.key(st.instField), dx, dy)
        if (next != SoundFocus.NONE) {
            st.instField = SoundFocus.field(next)
            st.textPos = 0
        }
    }

    private fun moveSlot(v: ViewController, delta: Int) {
        val st = v.state
        st.instrument = (st.instrument + delta).coerceIn(1, HugeRules.INSTRUMENT_SLOTS)
        st.gbPanel.invalidate()
        publish(v)
    }

    private fun stepBank(v: ViewController, delta: Int) {
        val st = v.state
        st.bank = (st.bank + delta).coerceIn(0, GbBank.entries.size - 1)
        st.gbPanel.invalidate()
        normalise(v)
        publish(v)
    }

    /** Shared touch field order (the classic Advanced list's scroll buttons); navigation never edits the sound. */
    internal fun navigateSetting(st: ViewState, delta: Int) {
        st.instField = (st.instField + delta).coerceIn(-1, lastField(st))
        st.textPos = 0
    }

    private fun adjust(v: ViewController, dx: Int, dy: Int) {
        val st = v.state
        val session = v.session
        val kind = kind(st)
        if (st.instField < 2) return
        if (friendly(st)) {
            val control = st.instField - 2
            if (control !in 0 until GbMusicalMacros.count(kind)) return
            val delta = dx + dy
            if (delta == 0) return
            val changed = session.editInstrument(kind, st.instrument, "Set ${GbMusicalMacros.label(kind, control).lowercase()}") {
                val current = GbMusicalMacros.value(control, it)
                val next = if (current == null) { if (delta > 0) 0 else GbMusicalMacros.steps(kind, control) - 1 }
                    else (current + delta).coerceIn(0, GbMusicalMacros.steps(kind, control) - 1)
                GbMusicalMacros.apply(control, it, next)
            }
            if (kind == GbBank.WAVE && control == 0) publish(v)
            if (changed) heard(v)
            return
        }
        val p = params(st).getOrNull(st.instField - 2) ?: return
        val changed = session.editInstrument(kind, st.instrument, "Set ${p.label.lowercase()}") { p.adjust(it, dx + p.coarse * dy) }
        if (p === SoundParams.wave) publish(v)
        if (changed) heard(v)
    }

    /** After a change: a held Listen, or Edit held on a setting, sounds the changed sound again. */
    internal fun heard(v: ViewController) {
        if (v.auditionHeld || (v.editHeld && v.state.instField >= 2)) audition(v)
    }

    override fun editPress(v: ViewController) {
        v.state.gbPanel.editBlocked = false
        if (v.state.instField >= 2) audition(v)
    }

    // Releasing Edit ends the audition its press started (ViewController stops it after this).
    override fun editRelease(v: ViewController, tap: Boolean) {
        val st = v.state
        if (st.gbPanel.editBlocked) { st.gbPanel.editBlocked = false; return }
        if (!tap) return
        when (st.instField) {
            -1 -> setAdvanced(v, !st.gbPanel.advanced, keepModeFocus = true)
            0, STRIP_FIELD -> { publish(v); v.session.note("Sound ${EditorSession.hex2(st.instrument)} selected for entry") }
            1, BANK_FIELD -> Unit
            else -> {
                if (friendly(st)) return
                val p = params(st).getOrNull(st.instField - 2) ?: return
                if (p.max - p.min == 1) {
                    v.session.editInstrument(kind(st), st.instrument, "Toggle ${p.label.lowercase()}") {
                        p.set(it, if (p.get(it) == p.min) p.max else p.min)
                    }
                }
            }
        }
    }

    override fun clear(v: ViewController) {
        val st = v.state
        if (st.instField == -1 || st.instField == BANK_FIELD || st.gbPanel.editBlocked) return
        val session = v.session
        val kind = kind(st)
        val changed = when (st.instField) {
            0, STRIP_FIELD -> session.setInstrument(kind, st.instrument, defaultSound(kind, st.instrument))
            1 -> session.editInstrument(kind, st.instrument, "Rename sound") { it.copy(name = ViewController.deleteChar(it.name, st.textPos)) }
            else -> {
                if (friendly(st)) {
                    val control = st.instField - 2
                    if (control !in 0 until GbMusicalMacros.count(kind)) return
                    val changed = session.editInstrument(kind, st.instrument, "Reset ${GbMusicalMacros.label(kind, control).lowercase()}") {
                        GbMusicalMacros.reset(control, it)
                    }
                    if (kind == GbBank.WAVE && control == 0) publish(v)
                    if (changed) heard(v)
                    return
                }
                val p = params(st).getOrNull(st.instField - 2) ?: return
                val def = p.get(defaultSound(kind, st.instrument))
                session.editInstrument(kind, st.instrument, "Reset ${p.label.lowercase()}") { p.set(it, def) }
            }
        }
        if (changed && st.instField != 1) heard(v)
    }

    override fun audition(v: ViewController) {
        val ch = v.session.song.firstChannelOf(kind(v.state))
        if (ch >= 0) v.startAudition(ch, v.defaultNote(), v.state.instrument)
    }

    override fun command(v: ViewController, a: Action): Boolean {
        val st = v.state
        val session = v.session
        val kind = kind(st)
        when (a) {
            // L1/R1 pick the previous or next sound from anywhere, as they pick the channel in the Pattern view.
            Action.PREV_CHANNEL, Action.NEXT_CHANNEL -> {
                if (v.editHeld) { v.useEdit(); st.gbPanel.editBlocked = true }
                moveSlot(v, if (a == Action.NEXT_CHANNEL) 1 else -1)
            }
            Action.COPY -> session.copyInstrument(kind, st.instrument)
            Action.PASTE -> session.pasteInstrument(kind, st.instrument)
            Action.CUT -> {
                session.copyInstrument(kind, st.instrument)
                session.setInstrument(kind, st.instrument, defaultSound(kind, st.instrument))
            }
            Action.DUPLICATE -> {
                if (st.instrument >= HugeRules.INSTRUMENT_SLOTS) { session.note("Sound ${EditorSession.hex2(st.instrument)} is the last slot"); return true }
                val src = sound(session.song, st) ?: return true
                session.setInstrument(kind, st.instrument + 1, src.copy(name = (src.name + "+").take(EditorSession.MAX_NAME)))
                st.instrument++
                st.gbPanel.invalidate()
                publish(v)
            }
            else -> return false
        }
        return true
    }

    /** Most important first, for a footer with room for three or four: move, change, the sound, Listen. */
    override fun hints(v: ViewController, h: MutableList<Hint>) {
        val st = v.state
        val friendly = friendly(st)
        when {
            onStrip(st) -> {
                h += Hint(v.lr(), "Sound")
                h += Hint(v.ud(), "Move")
                h += Hint(v.k(Action.EDIT), "Use for entry")
                h += Hint(v.k(Action.CLEAR), "Reset sound")
            }
            st.instField == BANK_FIELD -> {
                h += Hint(v.lr(), "Bank")
                h += Hint(v.ud(), "Move")
                h += Hint(v.channels(), "Sound")
            }
            st.instField == -1 -> {
                h += Hint(v.keys.dpad(), "Move")
                h += Hint(v.editLr(), "Sound / Advanced (same patch)")
                h += Hint(v.channels(), "Sound")
            }
            st.instField == 1 -> {
                h += Hint(v.keys.dpad(), "Move")
                h += Hint(v.editUd(), "Change letter")
                h += Hint(v.editLr(), "Letter cursor")
                h += Hint(v.k(Action.CLEAR), "Delete letter")
            }
            else -> {
                h += Hint(v.keys.dpad(), "Move")
                val control = st.instField - 2
                if (friendly) {
                    if (control in 0 until GbMusicalMacros.count(kind(st))) h += Hint(v.editLr(), GbMusicalMacros.help(kind(st), control))
                } else params(st).getOrNull(control)?.let { h += Hint(v.editLr(), it.help) }
                h += Hint(v.channels(), "Sound")
            }
        }
        h += Hint(v.k(Action.AUDITION), "Listen")
        if (st.instField >= 2) h += Hint(v.k(Action.CLEAR), "Default value")
        h += Hint(v.octaves(), "Listen at ${GbSystem.noteName(v.defaultNote())}")
        h += Hint(v.copyPaste(), "Copy/paste sound")
    }

    override fun painter(pane: PaneView): Painter = SoundPainter(pane)

    override fun cartPainter(pane: PaneView): Painter = GbCartSoundPainter(pane)

    private fun defaultSound(kind: GbBank, slot: Int) = GbInstrument(name = "Sound ${EditorSession.hex2(slot)}", kind = kind)
}

/**
 * The Game Boy's wave tables: 16 waveforms of 32 4-bit samples, drawn with a pen and shaped by tools. State:
 * [ViewState.wave], [ViewState.waveRow] (0 tools, 1 drawing grid), [ViewState.waveCol] (tool or sample) and
 * [ViewState.waveLevel] (pen height).
 */
object GbWaveView : SystemView() {
    val TOOLS = listOf("Sine", "Triangle", "Saw", "Square", "Invert", "Shift left", "Shift right", "Smooth", "Use in sound")

    override val gestureLabel = "Draw wave"

    override fun normalise(v: ViewController) {
        val st = v.state
        st.wave = st.wave.coerceIn(0, v.session.song.gb.waves.size - 1)
        st.waveRow = st.waveRow.coerceIn(0, 1)
        st.waveCol = st.waveCol.coerceIn(0, if (st.waveRow == 0) TOOLS.size - 1 else WaveShapes.SAMPLES - 1)
        st.waveLevel = st.waveLevel.coerceIn(0, WaveShapes.MAX)
    }

    override fun subject(state: ViewState): Int = state.wave

    override fun applyLock(state: ViewState, subject: Int) {
        state.wave = subject.coerceIn(0, HugeRules.WAVE_COUNT - 1)
    }

    override fun follow(state: ViewState, selection: Selection, song: Song) {
        state.wave = selection.wave
    }

    /** Wave view suggests the sound view showing the wave sound that plays this wave. */
    fun publish(v: ViewController) {
        v.syncLock()
        val st = v.state
        val slot = soundUsingWave(v, st.wave)
        val sel = v.session.selection
        v.session.select(
            if (slot > 0) sel.copy(wave = st.wave, bank = GbSystem.bankOf(GbBank.WAVE), instrument = slot, context = ViewKind.INSTRUMENT)
            else sel.copy(wave = st.wave, context = ViewKind.INSTRUMENT),
        )
    }

    /** Wave sound slot that plays [wave]: the selected wave sound if it does, else the first, else 0. */
    fun soundUsingWave(v: ViewController, wave: Int): Int {
        val sel = v.session.selection
        val song = v.session.song
        val waveBank = GbSystem.bankOf(GbBank.WAVE)
        if (sel.bank == waveBank && song.instrument(GbBank.WAVE, sel.instrument)?.wave == wave) return sel.instrument
        val idx = song.gb.wave.indexOfFirst { it.wave == wave }
        return if (idx < 0) 0 else idx + 1
    }

    /** Wave sound the "Use in sound" tool assigns to. */
    fun targetSound(v: ViewController): Int {
        val sel = v.session.selection
        val waveBank = GbSystem.bankOf(GbBank.WAVE)
        return if (sel.bank == waveBank) sel.instrument else v.pen(waveBank)
    }

    private fun paintSample(v: ViewController) {
        v.session.setWaveSample(v.state.wave, v.state.waveCol, v.state.waveLevel)
    }

    override fun direction(v: ViewController, dx: Int, dy: Int) {
        val st = v.state
        if (st.waveRow == 0) {
            when {
                dy < 0 -> st.waveRow = 1
                dx != 0 -> st.waveCol = (st.waveCol + dx).coerceIn(0, TOOLS.size - 1)
            }
            return
        }
        when {
            v.clearHeld -> { v.useClear(); st.waveCol = (st.waveCol + 8 * dx).coerceIn(0, WaveShapes.SAMPLES - 1) }
            v.editHeld -> {
                v.useEdit()
                st.waveCol = (st.waveCol + dx).coerceIn(0, WaveShapes.SAMPLES - 1)
                st.waveLevel = (st.waveLevel + dy).coerceIn(0, WaveShapes.MAX)
                paintSample(v)
            }
            dy > 0 && st.waveLevel == WaveShapes.MAX -> { st.waveRow = 0; st.waveCol = st.waveCol.coerceIn(0, TOOLS.size - 1) }
            else -> {
                st.waveCol = (st.waveCol + dx).coerceIn(0, WaveShapes.SAMPLES - 1)
                st.waveLevel = (st.waveLevel + dy).coerceIn(0, WaveShapes.MAX)
            }
        }
    }

    override fun editPress(v: ViewController) {
        if (v.state.waveRow == 1) paintSample(v)
    }

    override fun editRelease(v: ViewController, tap: Boolean) {
        if (tap && v.state.waveRow == 0) applyTool(v, v.state.waveCol)
    }

    override fun clear(v: ViewController) {
        if (v.state.waveRow == 1) v.session.setWaveSample(v.state.wave, v.state.waveCol, 0)
    }

    fun applyTool(v: ViewController, tool: Int) {
        val st = v.state
        val session = v.session
        val w = session.song.gb.waves[st.wave]
        when (tool) {
            0 -> session.setWave(st.wave, WaveShapes.sine(), "Sine wave")
            1 -> session.setWave(st.wave, WaveShapes.triangle(), "Triangle wave")
            2 -> session.setWave(st.wave, WaveShapes.saw(), "Saw wave")
            3 -> session.setWave(st.wave, WaveShapes.square(), "Square wave")
            4 -> session.setWave(st.wave, WaveShapes.invert(w), "Invert wave")
            5 -> session.setWave(st.wave, WaveShapes.rotate(w, -1), "Shift wave")
            6 -> session.setWave(st.wave, WaveShapes.rotate(w, 1), "Shift wave")
            7 -> session.setWave(st.wave, WaveShapes.smooth(w), "Smooth wave")
            8 -> {
                val slot = targetSound(v)
                session.editInstrument(GbBank.WAVE, slot, "Assign wave") { it.copy(wave = st.wave) }
                session.note("Sound ${EditorSession.hex2(slot)} now plays wave ${EditorSession.hex1(st.wave)}")
            }
        }
    }

    override fun audition(v: ViewController) {
        val st = v.state
        val slot = soundUsingWave(v, st.wave)
        val ch = v.session.song.firstChannelOf(GbBank.WAVE)
        if (slot > 0 && ch >= 0) v.startAudition(ch, v.defaultNote(), slot)
        else v.session.note("No wave sound plays wave ${EditorSession.hex1(st.wave)}: choose Use in sound first")
    }

    override fun command(v: ViewController, a: Action): Boolean {
        val st = v.state
        val session = v.session
        val song = session.song
        when (a) {
            Action.PREV_CHANNEL, Action.NEXT_CHANNEL -> {
                st.wave = (st.wave + if (a == Action.NEXT_CHANNEL) 1 else -1).mod(song.gb.waves.size)
                publish(v)
            }
            Action.COPY -> session.copyWave(st.wave)
            Action.PASTE -> session.pasteWave(st.wave)
            Action.CUT -> { session.copyWave(st.wave); session.setWave(st.wave, List(WaveShapes.SAMPLES) { 0 }, "Cut wave") }
            Action.DUPLICATE -> {
                if (st.wave >= song.gb.waves.size - 1) { session.note("Wave ${EditorSession.hex1(st.wave)} is the last wave"); return true }
                session.setWave(st.wave + 1, song.gb.waves[st.wave], "Duplicate wave")
                st.wave++
                publish(v)
            }
            else -> return false
        }
        return true
    }

    override fun hints(v: ViewController, h: MutableList<Hint>) {
        val st = v.state
        if (st.waveRow == 0) {
            h += Hint(v.lr(), "Tool")
            h += Hint(v.k(Action.EDIT), if (st.waveCol == 8) "Wave sound ${EditorSession.hex2(targetSound(v))} plays this wave" else TOOLS[st.waveCol])
            h += Hint(v.k(Action.DOWN), "Back to drawing")
        } else {
            h += Hint(v.keys.dpad(), "Move pen")
            h += Hint(v.k(Action.EDIT), "Hold: draw at pen height")
            h += Hint(v.k(Action.CLEAR), "Sample to 0")
            h += Hint("${v.k(Action.UP)} at top", "Tools")
        }
        h += Hint(v.channels(), "Wave")
        h += Hint(v.k(Action.AUDITION), "Listen")
        h += Hint(v.octaves(), "Listen at ${GbSystem.noteName(v.defaultNote())}")
    }

    override fun painter(pane: PaneView): Painter = WavePainter(pane)

    override fun cartPainter(pane: PaneView): Painter = GbCartWavePainter(pane)
}
