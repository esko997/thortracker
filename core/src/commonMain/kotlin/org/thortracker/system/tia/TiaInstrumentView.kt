package org.thortracker.system.tia

import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.Hint
import org.thortracker.editor.NameEdit
import org.thortracker.editor.Selection
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.input.Keymap
import org.thortracker.model.Song
import org.thortracker.system.SystemView
import org.thortracker.system.fm.FmControls
import org.thortracker.system.panel.FocusMap
import org.thortracker.system.panel.SoundFocus
import org.thortracker.ui.PaneView
import org.thortracker.ui.Painter
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * The Atari 2600 instrument editor, controller-only: the one bank of [TiaSystem.SLOTS] sounds. Head rows: slot, name,
 * the channel Listen plays on, the waveform (AUDC 0-F, with its span on the song's TV standard), the pitch mode (tonal
 * or raw), a preset, then the page. Pages: the volume, arpeggio, pitch and waveform-sequence envelopes, edited step by
 * step as on the NES, and the **pitch guide**: the waveform's 32 dividers (AUDF → frequency → nearest note and cents),
 * where Edit plays the divider under the cursor.
 * State: [ViewState.instrument], [ViewState.instField] (a [Row] of [rows]), [ViewState.envelope] (the page index),
 * [ViewState.envStep] (the envelope step, size = append; on the guide: the AUDF), [ViewState.listenChannel],
 * [ViewState.textPos] (names).
 * Holding Edit on a sound row sounds the instrument and every change restarts it, so edits are heard as made.
 *
 * The D-pad follows the Cartridge layout ([ADVANCED_MAPS]; the Sound face's is [TiaSoundFace]'s): the mode tab, the
 * slot strip, then the settings list down the left; the television beside it shows the page and has nothing of its
 * own to focus. Left and Right pick the slot on the strip, the page on the Page row (the tabs on the woodgrain follow
 * it), the step on the Steps row and the divider on the pitch guide's Dividers row; L1/R1 pick the previous or next
 * sound from anywhere; Edit+direction changes the focused value.
 */
object TiaInstrumentView : SystemView() {
    enum class Page(val label: String, val envelope: TiaEnvelopeKind?) {
        VOLUME("Volume", TiaEnvelopeKind.VOLUME),
        ARPEGGIO("Arpeggio", TiaEnvelopeKind.ARPEGGIO),
        PITCH("Pitch", TiaEnvelopeKind.PITCH),
        WAVEFORMS("Waveform seq", TiaEnvelopeKind.WAVEFORM),
        GUIDE("Pitch guide", null),
    }

    enum class Row(val label: String) {
        SLOT("Slot"), NAME("Name"), LISTEN("Listen on"), WAVEFORM("Waveform"), MODE("Pitch mode"), PRESET("Preset"), PAGE("Page"),
        LENGTH("Length"), LOOP("Loop"), RELEASE("Release"), RELATIVE("Mode"), STEPS("Steps"), LADDER("Dividers"),
    }

    val PAGES: List<Page> = Page.entries

    private val HEAD = listOf(Row.SLOT, Row.NAME, Row.LISTEN, Row.WAVEFORM, Row.MODE, Row.PRESET, Row.PAGE)

    /** Rows whose edits change how the sound plays: holding Edit on them sounds it. */
    private val SOUND_ROWS = setOf(Row.WAVEFORM, Row.MODE, Row.PRESET, Row.LENGTH, Row.LOOP, Row.RELEASE, Row.RELATIVE)

    private const val COARSE = FmControls.COARSE
    const val NAME_MAX = FmControls.NAME_MAX

    fun sound(song: Song, state: ViewState): TiaInstrument? = song.tiaInstrument(state.instrument)

    fun page(state: ViewState): Page = PAGES[state.envelope.coerceIn(0, PAGES.size - 1)]

    // The three row lists, made once: normalise() and the painters ask for them every frame.
    private val GUIDE_ROWS = HEAD + Row.LADDER
    private val PITCH_ROWS = HEAD + listOf(Row.LENGTH, Row.LOOP, Row.RELEASE, Row.RELATIVE, Row.STEPS)
    private val ENVELOPE_ROWS = HEAD + listOf(Row.LENGTH, Row.LOOP, Row.RELEASE, Row.STEPS)

    fun rows(state: ViewState): List<Row> {
        val kind = page(state).envelope ?: return GUIDE_ROWS
        return if (kind == TiaEnvelopeKind.PITCH) PITCH_ROWS else ENVELOPE_ROWS
    }

    fun row(state: ViewState): Row = rows(state).let { it[state.instField.coerceIn(0, it.size - 1)] }

    /** Rows whose Left and Right step what they select: the page, the step, the divider. */
    private val SELECTORS = setOf(Row.PAGE, Row.STEPS, Row.LADDER)

    /**
     * The Advanced face as the Cartridge draws it, one map per page: the mode tab at the header's right, the strip,
     * then the list's rows top to bottom in the left column.
     */
    private val ADVANCED_MAPS = Array(PAGES.size) { pageIndex ->
        val rows = rows(ViewState(envelope = pageIndex))
        val map = FocusMap.Builder()
            .at(SoundFocus.key(-1), 0, 70, FocusMap.WIDTH)
            .at(SoundFocus.key(0), 1, 0, FocusMap.WIDTH, selector = true)
        for (f in 1 until rows.size) map.at(SoundFocus.key(f), f + 1, 0, 36, selector = rows[f] in SELECTORS)
        map.build()
    }

    internal fun advancedMap(state: ViewState): FocusMap = ADVANCED_MAPS[state.envelope.coerceIn(0, PAGES.size - 1)]

    /** The envelope the shown page edits, or null (the pitch guide). */
    fun envelopeKind(state: ViewState): TiaEnvelopeKind? = page(state).envelope

    /** The shown envelope (an empty slot's: the new sound's). */
    fun envelope(song: Song, state: ViewState): TiaEnvelope? =
        envelopeKind(state)?.of(sound(song, state) ?: TiaInstrument.DEFAULT) // an empty slot's envelopes are all empty

    /** What a new step of [kind] starts from on an empty envelope: the waveform sequence starts on the sound's waveform. */
    fun fallback(ins: TiaInstrument?, kind: TiaEnvelopeKind): Int = if (kind == TiaEnvelopeKind.WAVEFORM) ins?.waveform ?: kind.fallback else kind.fallback

    /** A step value as the editor writes it: offsets signed, waveforms as AUDC hex digits. */
    fun valueText(kind: TiaEnvelopeKind, value: Int): String = when (kind) {
        TiaEnvelopeKind.VOLUME -> value.toString()
        TiaEnvelopeKind.WAVEFORM -> TiaRules.audcText(value)
        else -> if (value > 0) "+$value" else value.toString()
    }

    /** One line per envelope: what the player does with it. */
    fun envelopeSummary(kind: TiaEnvelopeKind, raw: Boolean): String = when (kind) {
        TiaEnvelopeKind.VOLUME -> "AUDV 0-15 per frame (empty = 15). A release point makes OFF a release"
        TiaEnvelopeKind.ARPEGGIO -> if (raw) "Semitones added to the note per frame: divider steps on a raw sound" else "Semitones added to the note per frame"
        TiaEnvelopeKind.PITCH -> if (raw) "Raw sounds ignore the pitch envelope" else "Sixty-fourths of a semitone per frame, heard where they cross a divider"
        TiaEnvelopeKind.WAVEFORM -> "The AUDC played each frame (empty = the sound's Waveform). Wxx is ignored while it has steps"
    }

    /** The waveform the guide and Listen describe: the one a note keys on with. */
    fun guideWaveform(song: Song, state: ViewState): Int =
        (sound(song, state) ?: defaultTiaInstrument(state.instrument)).keyOnWaveform()

    /**
     * The note and upward fine pitch (0..63 sixty-fourths of a semitone, as auditions take it) that make [ins] key on
     * with divider [audf], near [near]: tonal: the divider's own frequency as a pitch, split into the note below it and
     * the rest (the edges lie halfway between dividers, so it plays exactly that one); raw: the note 31 − AUDF in the
     * 32-semitone cycle closest to [near]. Null for a constant waveform in tonal mode or a divider outside the notes.
     */
    fun ladderNote(region: TiaRegion, ins: TiaInstrument, audf: Int, near: Int): Pair<Int, Int>? {
        if (ins.raw) {
            val base = TiaRules.AUDF_MAX - audf
            val cycle = TiaRules.AUDF_MAX + 1
            val k = ((near - base).toDouble() / cycle).roundToInt()
            val note = (base + k * cycle).let { if (it > TiaRules.NOTES.last) it - cycle else if (it < 0) it + cycle else it }
            return note to 0
        }
        val hz = TiaRules.frequency(region, ins.keyOnWaveform(), audf) ?: return null
        val units = (TiaRules.UNITS * 12 * ln(hz / TiaRules.noteHz(0)) / ln(2.0)).roundToInt()
        val note = units.floorDiv(TiaRules.UNITS)
        if (note !in TiaRules.NOTES) return null
        return note to units.mod(TiaRules.UNITS)
    }

    override val gestureLabel = "Edit sound"

    override fun normalise(v: ViewController) {
        val st = v.state
        val song = v.session.song
        st.instrument = st.instrument.coerceIn(1, TiaSystem.SLOTS)
        st.listenChannel = st.listenChannel.coerceIn(0, song.system.channels.size - 1)
        st.envelope = st.envelope.coerceIn(0, PAGES.size - 1)
        st.instField = if (TiaSoundFace.friendly(st)) st.instField.coerceIn(TiaSoundFace.STRIP, TiaSoundFace.COUNT + 1)
            else if (st.instField < -1) 0 else st.instField.coerceIn(-1, rows(st).size - 1)
        TiaSoundFace.settle(st)
        val e = envelope(song, st)
        st.envStep = if (e != null) st.envStep.coerceIn(0, TiaEnvelopes.lastStep(e)) else st.envStep.coerceIn(0, TiaRules.AUDF_MAX)
    }

    override fun subject(state: ViewState): Int = state.instrument

    override fun applyLock(state: ViewState, subject: Int) {
        if (state.instrument != subject) {
            TiaSoundFace.panel(state).invalidate()
            TiaSoundFace.panel(state).editBlocked = true
        }
        state.instrument = subject.coerceIn(1, TiaSystem.SLOTS)
    }

    override fun follow(state: ViewState, selection: Selection, song: Song) {
        if (state.instrument != selection.instrument) {
            TiaSoundFace.panel(state).invalidate()
            TiaSoundFace.panel(state).editBlocked = true
        }
        state.instrument = selection.instrument
        state.listenChannel = selection.channel
    }

    /** Selects the slot for entry. */
    fun publish(v: ViewController) {
        v.syncLock()
        val session = v.session
        session.select(session.selection.copy(bank = 0, instrument = v.state.instrument, context = ViewKind.KEYBOARD))
    }

    /** Shows page [index] (wrapping), keeping the cursor on the same kind of row where the new page has it. */
    fun showPage(v: ViewController, index: Int) {
        val st = v.state
        val row = row(st)
        st.envelope = index.mod(PAGES.size)
        val rows = rows(st)
        st.instField = rows.indexOf(row).takeIf { it >= 0 } ?: rows.indexOf(Row.PAGE)
        st.envStep = if (page(st) == Page.GUIDE) guideStart(v) else 0
    }

    /** The guide opens on the divider the default Listen note plays. */
    private fun guideStart(v: ViewController): Int {
        val song = v.session.song
        val ins = sound(song, v.state) ?: return 0
        return if (ins.raw) TiaRules.rawAudf(v.defaultNote())
            else TiaRules.audf(song.tia.region, ins.keyOnWaveform(), v.defaultNote() * TiaRules.UNITS) ?: 0
    }

    /** Moves to another slot; Listen moves to the channel that slot plays on most. */
    internal fun moveSlot(v: ViewController, delta: Int) {
        val st = v.state
        val slot = (st.instrument + delta).coerceIn(1, TiaSystem.SLOTS)
        if (slot == st.instrument) return
        // Stepping the slot is navigation: a held Edit goes on stepping (L1/R1 end its gesture themselves).
        TiaSoundFace.panel(st).invalidate()
        st.instrument = slot
        FmControls.mostUsedChannel(v.session.song, slot)?.let { st.listenChannel = it }
        normalise(v)
        publish(v)
    }

    /**
     * Advanced: bare directions move the cursor as the screen is laid out; on the strip Left and Right pick the slot,
     * on the Page row the page, on the Steps row the step and on the Dividers row the divider. Edit+direction switches
     * the mode on the mode tab and otherwise changes the focused value.
     */
    override fun direction(v: ViewController, dx: Int, dy: Int) {
        if (TiaSoundFace.direction(v, dx, dy)) return
        val st = v.state
        val song = v.session.song
        val on = st.instField >= 0
        val row = row(st)
        val e = envelope(song, st)
        if (v.editHeld) {
            v.useEdit()
            if (st.instField == -1) { if (dx != 0) TiaSoundFace.selectMode(v, dx > 0, true) } else adjust(v, dx, dy)
            return
        }
        if (on && row == Row.STEPS && v.clearHeld) { v.useClear(); if (e != null) st.envStep = (st.envStep + COARSE * dx).coerceIn(0, TiaEnvelopes.lastStep(e)); return }
        if (dx != 0 && st.instField == 0) { moveSlot(v, dx); return }
        if (dx != 0 && on && row == Row.PAGE && st.envelope + dx in PAGES.indices) { showPage(v, st.envelope + dx); return }
        if (dx != 0 && on && row == Row.STEPS && e != null && st.envStep + dx in 0..TiaEnvelopes.lastStep(e)) { st.envStep += dx; return }
        if (dx != 0 && on && row == Row.LADDER && st.envStep + dx in 0..TiaRules.AUDF_MAX) { st.envStep += dx; return }
        val next = SoundFocus.move(advancedMap(st), TiaSoundFace.panel(st), SoundFocus.key(st.instField), dx, dy)
        if (next == SoundFocus.NONE) return
        st.instField = SoundFocus.field(next)
        st.textPos = 0
    }

    private fun adjust(v: ViewController, dx: Int, dy: Int) {
        val st = v.state
        val session = v.session
        val slot = st.instrument
        val d = dx + dy
        val row = row(st)
        val changed = when (row) {
            Row.SLOT -> { moveSlot(v, dx + COARSE * dy); false }
            Row.NAME -> if (dx != 0) { st.textPos = (st.textPos + dx).coerceIn(0, NAME_MAX - 1); false } else session.editTiaInstrument(slot, "Rename sound") {
                it.copy(name = NameEdit.edit(it.name, st.textPos, dy, NAME_MAX))
            }
            Row.LISTEN -> { st.listenChannel = (st.listenChannel + d).mod(session.song.system.channels.size); false }
            Row.PAGE -> { showPage(v, (st.envelope + d).coerceIn(0, PAGES.size - 1)); false }
            Row.WAVEFORM -> session.setTiaWaveform(slot, (sound(session.song, st)?.waveform ?: TiaInstrument.DEFAULT_WAVEFORM) + dx + 4 * dy)
            Row.MODE -> if (d != 0) session.toggleTiaRaw(slot) else false
            Row.PRESET -> stepPreset(v, d)
            Row.LENGTH, Row.LOOP, Row.RELEASE -> {
                val kind = envelopeKind(st) ?: return
                val fallback = fallback(sound(session.song, st), kind)
                session.editTiaEnvelope(slot, kind, "Set ${kind.label.lowercase()} ${row.label.lowercase()}") {
                    when (row) {
                        Row.LENGTH -> TiaEnvelopes.withLength(kind, it, it.values.size + dx + COARSE * dy, fallback)
                        Row.LOOP -> TiaEnvelopes.withLoop(kind, it, it.loop + dx + COARSE * dy)
                        else -> TiaEnvelopes.withRelease(kind, it, it.release + dx + COARSE * dy)
                    }
                }
            }
            Row.RELATIVE -> session.editTiaInstrument(slot, "Set pitch envelope mode") { it.copy(relativePitch = !it.relativePitch) }
            Row.STEPS -> adjustSteps(v, dx, dy)
            Row.LADDER -> { st.envStep = (st.envStep + dx + COARSE * dy).coerceIn(0, TiaRules.AUDF_MAX); false }
        }
        if (changed) heard(v)
    }

    /** Envelope steps: Edit+↑↓ changes the step's value (adding one at the end), Edit+←→ carries it along. */
    private fun adjustSteps(v: ViewController, dx: Int, dy: Int): Boolean {
        val st = v.state
        val session = v.session
        val kind = envelopeKind(st) ?: return false
        val slot = st.instrument
        val name = kind.label.lowercase()
        val fallback = fallback(sound(session.song, st), kind)
        val e = envelope(session.song, st) ?: return false
        var changed = false
        if (dy != 0) {
            changed = session.editTiaEnvelope(slot, kind, "Set $name") {
                TiaEnvelopes.withValue(kind, it, st.envStep, TiaEnvelopes.valueAt(it, st.envStep, fallback) + dy)
            }
        }
        if (dx != 0) {
            // Drawing sideways carries the value under the cursor to the next step, appending past the end.
            val value = TiaEnvelopes.valueAt(e, st.envStep, fallback)
            val next = (st.envStep + dx).coerceIn(0, TiaEnvelope.MAX_LENGTH - 1)
            if (next == st.envStep) return changed
            st.envStep = next
            changed = session.editTiaEnvelope(slot, kind, "Draw $name") { TiaEnvelopes.withValue(kind, it, next, value) } || changed
            envelope(session.song, st)?.let { st.envStep = st.envStep.coerceAtMost(TiaEnvelopes.lastStep(it)) }
        }
        return changed
    }

    /** The preset the sound is (by name and settings), or -1. */
    fun presetIndex(ins: TiaInstrument?): Int {
        if (ins == null) return -1
        return TiaPresets.ALL.indexOfFirst { p ->
            (ins.name == p.instrument.name || ins.name == p.name.take(NAME_MAX)) && p.instrument.copy(name = ins.name) == ins
        }
    }

    /** Presets [delta] steps from the one the sound is (or the first), replacing the sound. */
    private fun stepPreset(v: ViewController, delta: Int): Boolean {
        val presets = TiaPresets.ALL
        if (presets.isEmpty() || delta == 0) return false
        val i = FmControls.presetStep(presetIndex(sound(v.session.song, v.state)), delta, presets.size)
        return usePreset(v, presets[i])
    }

    /** Replaces the sound by [preset] and says what its waveform reaches. */
    private fun usePreset(v: ViewController, preset: TiaPresets.Preset): Boolean {
        val ok = v.session.applyTiaPreset(v.state.instrument, preset)
        val ins = preset.instrument
        val region = v.session.song.tia.region
        v.session.note("${preset.name}: AUDC ${TiaRules.audcText(ins.waveform)} ${TiaRules.WAVEFORMS[ins.waveform].short}, " + when {
            ins.raw -> "raw (the note is the divider)"
            else -> TiaRules.reach(region, ins.waveform)?.let { "tonal ${TiaSystem.noteText(it.first)}..${TiaSystem.noteText(it.last)}" } ?: "a DC level"
        })
        return ok
    }

    /** The presets popup: every preset, the cursor on the sound's own. */
    private fun openPresets(v: ViewController) {
        val presets = TiaPresets.ALL
        val current = presetIndex(sound(v.session.song, v.state))
        v.session.requestMenu { menu ->
            menu.menu("Preset for sound ${EditorSession.hex2(v.state.instrument)}", presets.map { p ->
                "${p.name} · AUDC ${TiaRules.audcText(p.instrument.waveform)}${if (p.category == TiaPresets.Category.RAW) " raw" else ""}" to { usePreset(v, p); Unit }
            }, selected = maxOf(0, current))
        }
    }

    /** After an edit: a held Listen or Edit sounds the changed instrument again. */
    private fun heard(v: ViewController) {
        if (v.auditionHeld || (v.editHeld && row(v.state) in SOUND_ROWS)) audition(v)
    }

    override fun editPress(v: ViewController) {
        TiaSoundFace.panel(v.state).editBlocked = false
        if (v.state.instField < 0) return
        if (TiaSoundFace.friendly(v.state)) {
            if (v.state.instField >= 2 && sound(v.session.song, v.state) != null) audition(v)
            return
        }
        if (row(v.state) in SOUND_ROWS && sound(v.session.song, v.state) != null) audition(v)
    }

    override fun editRelease(v: ViewController, tap: Boolean) {
        val panel = TiaSoundFace.panel(v.state)
        if (panel.editBlocked) {
            panel.editBlocked = false
            if (!v.auditionHeld) v.session.releaseAudition()
            return
        }
        if (v.state.instField == TiaSoundFace.STRIP) { if (tap) TiaSoundFace.stripTap(v); return }
        if (v.state.instField < 0) {
            if (tap) TiaSoundFace.selectMode(v, !panel.advanced, true)
            return
        }
        if (TiaSoundFace.friendly(v.state)) {
            if (!v.auditionHeld) v.session.releaseAudition()
            return
        }
        val st = v.state
        val session = v.session
        val row = row(st)
        if (row in SOUND_ROWS && !v.auditionHeld) session.releaseAudition()
        if (!tap) return
        val slot = st.instrument
        val ins = sound(session.song, st)
        val changed = when (row) {
            Row.SLOT -> { TiaSoundFace.stripTap(v); ins == null }
            Row.PRESET -> { openPresets(v); false }
            Row.MODE -> session.toggleTiaRaw(slot)
            Row.RELATIVE -> session.editTiaInstrument(slot, "Set pitch envelope mode") { it.copy(relativePitch = !it.relativePitch) }
            Row.STEPS -> {
                val kind = envelopeKind(st) ?: return
                val e = envelope(session.song, st) ?: return
                if (st.envStep == e.values.size) {
                    val fallback = fallback(ins, kind)
                    session.editTiaEnvelope(slot, kind, "Add ${kind.label.lowercase()} step") {
                        TiaEnvelopes.withValue(kind, it, st.envStep, TiaEnvelopes.valueAt(it, st.envStep, fallback))
                    }.also { envelope(session.song, st)?.let { st.envStep = TiaEnvelopes.lastStep(it) } }
                } else false
            }
            Row.LADDER -> { playDivider(v); false }
            else -> if (ins == null && row in SOUND_ROWS) session.setTiaInstrument(slot, defaultTiaInstrument(slot), "New sound") else false
        }
        if (changed && v.auditionHeld) audition(v)
    }

    /** Plays the divider under the guide's cursor on the Listen channel. */
    private fun playDivider(v: ViewController) {
        val st = v.state
        val song = v.session.song
        val ins = sound(song, st) ?: run { v.session.note("Sound ${EditorSession.hex2(st.instrument)} is empty: ${v.k(Action.EDIT)} on Slot makes one"); return }
        val (note, fine) = ladderNote(song.tia.region, ins, st.envStep, v.defaultNote())
            ?: run { v.session.note("AUDF ${st.envStep} lies outside the notes C-0..B-9, or the waveform has no pitch"); return }
        v.startAudition(st.listenChannel, note, st.instrument, fine)
        v.session.note("AUDF ${st.envStep}: ${TiaSystem.noteText(note)}" + if (fine != 0) " ${if (fine > 0) "+" else ""}$fine/64" else "")
    }

    override fun clear(v: ViewController) {
        if (TiaSoundFace.panel(v.state).editBlocked && v.editHeld) return
        if (v.state.instField == TiaSoundFace.STRIP) { TiaSoundFace.stripClear(v); return }
        if (v.state.instField < 0) return
        if (TiaSoundFace.friendly(v.state) && v.state.instField >= 2) return
        val st = v.state
        val session = v.session
        val slot = st.instrument
        val ins = sound(session.song, st)
        val blank = defaultTiaInstrument(slot)
        when (row(st)) {
            Row.SLOT -> TiaSoundFace.stripClear(v)
            Row.NAME -> if (ins != null) session.setTiaInstrument(slot, ins.copy(name = ViewController.deleteChar(ins.name, st.textPos)), "Rename sound")
            Row.WAVEFORM -> session.setTiaWaveform(slot, TiaInstrument.DEFAULT_WAVEFORM)
            Row.MODE -> session.editTiaInstrument(slot, "Set pitch mode") { it.copy(raw = false) }
            Row.PRESET -> session.setTiaInstrument(slot, if (ins != null) blank.copy(name = ins.name) else blank, "Reset sound")
            Row.LENGTH -> envelopeKind(st)?.let { k -> session.editTiaEnvelope(slot, k, "Reset ${k.label.lowercase()} envelope") { TiaEnvelope.NONE } }
            Row.LOOP -> envelopeKind(st)?.let { k -> session.editTiaEnvelope(slot, k, "Clear ${k.label.lowercase()} loop") { it.copy(loop = -1) } }
            Row.RELEASE -> envelopeKind(st)?.let { k -> session.editTiaEnvelope(slot, k, "Clear ${k.label.lowercase()} release") { it.copy(release = -1) } }
            Row.RELATIVE -> session.editTiaInstrument(slot, "Set pitch envelope mode") { it.copy(relativePitch = false) }
            Row.STEPS -> envelopeKind(st)?.let { k ->
                session.editTiaEnvelope(slot, k, "Delete ${k.label.lowercase()} step") { TiaEnvelopes.removed(k, it, st.envStep) }
                envelope(session.song, st)?.let { st.envStep = st.envStep.coerceAtMost(TiaEnvelopes.lastStep(it)) }
            }
            Row.LISTEN, Row.PAGE, Row.LADDER -> Unit
        }
    }

    override fun audition(v: ViewController) {
        val st = v.state
        val ins = sound(v.session.song, st)
        if (ins == null) { v.session.note("Sound ${EditorSession.hex2(st.instrument)} is empty: ${v.k(Action.EDIT)} on Slot makes one"); return }
        v.startAudition(st.listenChannel, v.defaultNote(), st.instrument)
    }

    override fun command(v: ViewController, a: Action): Boolean {
        if (TiaSoundFace.command(v, a)) return true
        if (a == Action.PASTE || a == Action.CUT || a == Action.DUPLICATE) TiaSoundFace.invalidate(v)
        val st = v.state
        val session = v.session
        val slot = st.instrument
        val row = row(st)
        val kind = envelopeKind(st)
        val onEnvelope = kind != null && row !in HEAD
        when (a) {
            Action.COPY -> if (onEnvelope) session.copyTiaEnvelope(slot, kind!!) else session.copyTiaInstrument(slot)
            Action.PASTE -> session.pasteTia(slot, kind)
            Action.CUT -> if (onEnvelope) {
                session.copyTiaEnvelope(slot, kind!!)
                session.editTiaEnvelope(slot, kind, "Cut ${kind.label.lowercase()} envelope") { TiaEnvelope.NONE }
            } else {
                session.copyTiaInstrument(slot)
                session.setTiaInstrument(slot, null, "Cut sound")
            }
            Action.DUPLICATE -> {
                if (slot >= TiaSystem.SLOTS) { session.note("Sound ${EditorSession.hex2(slot)} is the last slot"); return true }
                val src = sound(session.song, st) ?: return true
                session.setTiaInstrument(slot + 1, src.copy(name = (src.name + "+").take(NAME_MAX)), "Duplicate sound")
                st.instrument++
                publish(v)
            }
            else -> return false
        }
        return true
    }

    /** Most important first, for a footer with room for three or four: move, change, the sound, Listen. */
    override fun hints(v: ViewController, h: MutableList<Hint>) {
        if (TiaSoundFace.friendly(v.state)) { TiaSoundFace.hints(v, h); return }
        val st = v.state
        val song = v.session.song
        val row = row(st)
        val ins = sound(song, st)
        val move = Hint(v.keys.dpad(), "Move")
        when {
            st.instField == -1 -> { h += move; h += Hint(v.editLr(), "Sound / Advanced"); h += Hint(v.channels(), "Sound") }
            row == Row.SLOT -> {
                h += Hint(v.lr(), "Sound"); h += Hint(v.ud(), "Move")
                h += Hint(v.k(Action.EDIT), if (ins == null) "Make a sound here" else "Use for entry")
                h += Hint(v.editUd(), "$COARSE slots")
                h += Hint(v.k(Action.CLEAR), "Empty the slot")
            }
            row == Row.PAGE -> { h += Hint(v.lr(), "Page"); h += Hint(v.ud(), "Move"); h += Hint(v.channels(), "Sound") }
            row == Row.STEPS -> {
                h += Hint(v.lr(), "Step"); h += Hint(v.editUd(), "Value"); h += Hint(v.channels(), "Sound")
                h += Hint(v.editLr(), "Draw value along"); h += Hint(v.k(Action.CLEAR), "Delete step")
            }
            row == Row.LADDER -> { h += Hint(v.lr(), "Divider (AUDF)"); h += Hint(v.k(Action.EDIT), "Play this divider"); h += Hint(v.channels(), "Sound") }
            row == Row.NAME -> {
                h += move; h += Hint(v.editUd(), "Change letter"); h += Hint(v.editLr(), "Letter cursor")
                h += Hint(v.k(Action.CLEAR), "Delete letter")
            }
            row == Row.LISTEN -> { h += move; h += Hint(v.editLr(), "Channel Listen plays on"); h += Hint(v.channels(), "Sound") }
            else -> {
                h += move
                h += when (row) {
                    Row.WAVEFORM -> Hint(v.editLr(), "AUDC 0-F (${v.ud()} ±4)")
                    Row.MODE -> Hint(v.k(Action.EDIT), "Tonal / raw")
                    Row.PRESET -> Hint(v.editLr(), "Start from a preset")
                    Row.LENGTH -> Hint(v.editLr(), "Steps ±1 (${v.ud()} ±$COARSE)")
                    Row.LOOP -> Hint(v.editLr(), "Loop start")
                    Row.RELEASE -> Hint(v.editLr(), "Release step")
                    else -> Hint(v.k(Action.EDIT), "Relative / absolute")
                }
                h += Hint(v.channels(), "Sound")
            }
        }
        h += Hint(v.k(Action.AUDITION), "Listen on ${song.system.channels.getOrNull(st.listenChannel)?.name ?: ""}")
        if (row == Row.PRESET && st.instField >= 0) h += Hint(v.k(Action.EDIT), "Presets list")
        val reset = when (row) {
            Row.WAVEFORM -> "C, div 6 square"
            Row.MODE -> "Tonal"
            Row.PRESET -> "Default sound"
            Row.LENGTH -> "Empty envelope"
            Row.LOOP -> "No loop"
            Row.RELEASE -> "No release"
            Row.RELATIVE -> "Absolute"
            else -> null
        }
        if (reset != null && st.instField >= 0) h += Hint(v.k(Action.CLEAR), reset)
        h += Hint(v.octaves(), "Listen at ${TiaSystem.noteText(v.defaultNote())}")
        h += Hint(v.copyPaste(), if (envelopeKind(st) != null && row !in HEAD) "Copy/paste envelope" else "Copy/paste sound")
    }

    /** Help rows for this view (heading, then key → meaning), named with the current [keys]. */
    fun helpSections(keys: Keymap): List<Pair<String, List<Pair<String, String>>>> {
        val edit = keys.label(Action.EDIT)
        val clear = keys.label(Action.CLEAR)
        val listen = keys.label(Action.AUDITION)
        val lr = keys.pair(Action.LEFT, Action.RIGHT)
        val ud = keys.pair(Action.UP, Action.DOWN)
        val channels = keys.pair(Action.PREV_CHANNEL, Action.NEXT_CHANNEL)
        val editLr = keys.held(Action.EDIT, lr)
        val editUd = keys.held(Action.EDIT, ud)
        return listOf(
            "Sound face" to listOf(
                keys.dpad() to "Move the cursor the way you press, as the page is laid out: $ud between the header (name and Sound / Advanced), " +
                    "the sound strip and the controls, $lr along a row",
                lr to "On the sound strip: choose the sound",
                channels to "Previous / next sound, from anywhere on the page, on both faces",
                keys.held(Action.EDIT, keys.dpad()) to "Shape the focused control; on the name $lr moves the letter cursor and $ud changes the letter; " +
                    "$edit on the mode tab switches Sound / Advanced without changing the patch",
                "Sound / Advanced" to "Switch faces without changing the patch. Advanced retains sequences and the pitch guide",
                "Tracking" to "Nearest note uses only 32 real dividers; Divider steps treats notes as a repeating 32-step cycle",
                "Custom" to "Waveform sequences own Character. Choosing Contour or Step motion replaces only that sequence",
            ),
            "Instruments" to listOf(
                keys.dpad() to "Advanced moves the same way: the strip, then the list top to bottom (name, Listen channel, waveform, pitch mode, " +
                    "preset, page, then the page's settings); the television beside it shows the page",
                lr to "On Page: Volume, Arpeggio, Pitch, Waveform seq, Pitch guide; on envelope steps: the step; on the pitch guide: the divider",
                "Listen on" to "The channel $listen plays the sound on (TIA 1 or 2, $editLr changes it). Holding $edit on a setting sounds the sound and " +
                    "every change restarts it",
                "Waveform" to "The TIA's AUDC 0-F: div 2 and div 6 squares, the div 31 and div 93 tones, polynomial buzzes, white " +
                    "noise (8) and a constant level (0, B). Shown with the notes it reaches on the song's TV standard",
                "Pitch mode" to "Tonal: the note's pitch picks the nearest divider (AUDF) and sounds at its true frequency; " +
                    "notes outside the waveform's span play its nearest end. Raw: the note is the divider (C-0 = AUDF 31, " +
                    "one step brighter per semitone, every 32 semitones), for noise and drums",
                "Preset" to "$editLr steps through the starting sounds; $edit opens the list",
                editLr to "Change the value ($editUd in bigger steps, $COARSE slots on the strip)",
                "$clear tap" to "The setting's default; on the sound strip: empty the slot (notes naming it are refused)",
                "$edit on the strip" to "An empty slot gets a new div 6 square to start from; a sound is chosen for note entry",
            ),
            "Envelopes" to listOf(
                editUd to "On a step: raise / lower its value; past the last step it adds one",
                editLr to "On a step: carry its value to the next step (draws flat runs, adds steps at the end)",
                "$clear hold+$lr" to "Move along the steps by $COARSE",
                "Volume" to envelopeSummary(TiaEnvelopeKind.VOLUME, false),
                "Arpeggio" to "Semitones added to the note per frame; on raw sounds they step the divider",
                "Pitch" to envelopeSummary(TiaEnvelopeKind.PITCH, false) + "; raw sounds ignore it",
                "Waveform seq" to envelopeSummary(TiaEnvelopeKind.WAVEFORM, false),
                "Loop" to "The steps from the loop point to the end (or to the release point) repeat while the note holds; without one the last value holds",
                "Release" to "With a release point on the volume envelope OFF releases the note: every envelope with a release point " +
                    "jumps to it and plays out. Without one OFF stops the note",
            ),
            "Pitch guide" to listOf(
                lr to "The waveform's dividers, AUDF 0 (highest) to 31: each one's frequency on the song's TV standard and the " +
                    "nearest note with its error in cents",
                edit to "Play the divider under the cursor on the Listen channel",
                "NTSC / PAL" to "The PAL TIA runs about 1 % slower, so every divider sounds about 16 cents lower than on NTSC",
            ),
        )
    }

    override fun painter(pane: PaneView): Painter = TiaInstrumentPainter(pane)

    override fun cartPainter(pane: PaneView): Painter = TiaCartSoundPainter(pane)
}
