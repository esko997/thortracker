package org.thortracker.system.studio

import org.thortracker.editor.Action
import org.thortracker.editor.Clip
import org.thortracker.editor.Hint
import org.thortracker.editor.NameEdit
import org.thortracker.editor.Selection
import org.thortracker.editor.ViewController
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.model.Song
import org.thortracker.system.SystemView
import org.thortracker.system.panel.MusicalPanelMode
import org.thortracker.system.panel.SoundFocus
import org.thortracker.ui.PaneView
import org.thortracker.ui.Painter

/**
 * Sound and Advanced edit the very same integers in the stored patch. Fields: -1 the mode tabs, [STRIP] the sound
 * strip, 1 the name, 2+ the face's controls.
 *
 * The D-pad follows the screen ([SoundFocus], maps in [StudioSoundFocus]): Up and Down move between the header, the
 * strip, the display's band (page tabs and Presets) and the rows of controls; Left and Right move along a row, and
 * on the strip pick the sound and on the page tabs the page. L1/R1 pick the previous or next sound from anywhere.
 * Edit+direction changes the focused value (Up/Down in the coarser steps where a control has them); on the name,
 * Edit+Left/Right moves the letter cursor and Edit+Up/Down changes the letter.
 */
internal object StudioSoundView : SystemView() {
    const val MODE = -1
    const val NAME = 1
    const val STRIP = StudioSoundFocus.STRIP
    private const val FIRST_PARAM = 2
    private const val NAME_LIMIT = 22
    private val init = MonoPatch()
    private data class PatchClip(val patch: StudioPatch, val pcm: StudioPcm?) : Clip

    enum class Param(val label: String, val help: String, val min: Int = 0, val max: Int = 100, val coarse: Int = 10) {
        WAVE("Wave", "Saw is bright; square is hollow.", max = 1, coarse = 0),
        CUTOFF("Cutoff", "Open the filter for more brightness."),
        RESONANCE("Resonance", "Emphasize the cutoff frequency."),
        ENVELOPE("Envelope", "How far the filter opens on a note."),
        DECAY("Decay", "How slowly the filter closes."),
        ACCENT("Accent", "Boost on accented rows."),
        GLIDE("Glide", "Pitch glide time on tied notes."),
        TUNE("Tune", "Transpose this patch in semitones.", -24, 24, 12),
        LEVEL("Level", "Set this patch's output level.");

        val field: Int get() = ordinal + FIRST_PARAM
        val undoLabel = "Set ${label.lowercase()}"

        fun read(p: MonoPatch): Int = when (this) {
            WAVE -> p.waveform
            CUTOFF -> p.cutoff
            RESONANCE -> p.resonance
            ENVELOPE -> p.envelope
            DECAY -> p.decay
            ACCENT -> p.accent
            GLIDE -> p.glide
            TUNE -> p.tune
            LEVEL -> p.level
        }

        fun write(p: MonoPatch, value: Int): MonoPatch {
            val n = value.coerceIn(min, max)
            if (read(p) == n) return p
            return when (this) {
                WAVE -> p.copy(waveform = n)
                CUTOFF -> p.copy(cutoff = n)
                RESONANCE -> p.copy(resonance = n)
                ENVELOPE -> p.copy(envelope = n)
                DECAY -> p.copy(decay = n)
                ACCENT -> p.copy(accent = n)
                GLIDE -> p.copy(glide = n)
                TUNE -> p.copy(tune = n)
                LEVEL -> p.copy(level = n)
            }
        }
    }

    fun panel(st: ViewState) = st.soundPanel(StudioSystem.ID)
    fun patch(song: Song, st: ViewState): StudioPatch = song.studio.patches[st.instrument - 1]
    fun mono(song: Song, st: ViewState): MonoPatch = patch(song, st) as MonoPatch
    private fun lastField(v: ViewController): Int {
        val p = patch(v.song, v.state)
        return if (p is MonoPatch) Param.LEVEL.field else StudioModuleControls.fields(p, v.state).size + 1
    }
    fun param(st: ViewState): Param? = Param.entries.getOrNull(st.instField - FIRST_PARAM)
    fun waveName(value: Int) = if (value == 0) "Saw" else "Square"
    override val gestureLabel = "Edit instrument"

    override fun normalise(v: ViewController) {
        val st = v.state
        st.instrument = st.instrument.coerceIn(1, StudioSound.SLOTS)
        // Bounds, not the list's indices: that range would be made again before every frame.
        val lane = st.listenChannel.coerceIn(0, v.song.studio.tracks.size - 1)
        if (st.listenChannel != lane) {
            panel(st).invalidate()
            st.listenChannel = lane
        }
        st.samplerPage = st.samplerPage.coerceIn(0, 2)
        st.samplerZoom = st.samplerZoom.coerceIn(1, 32)
        st.wavetablePage = st.wavetablePage.coerceIn(0, 1)
        st.waveSource = st.waveSource.coerceIn(0, 3)
        st.wavePoint = st.wavePoint.coerceIn(0, 63)
        val current = patch(v.song, st)
        if (current is ModularPatch) ModularControls.normalise(st, current.graph)
        val sampler = current as? SamplerPatch
        if (sampler != null && !hasSlice(sampler.slices, st.samplerSlice))
            st.samplerSlice = sampler.defaultSlice ?: sampler.slices.firstOrNull()?.id ?: 0
        st.instField = when {
            st.instField == STRIP -> STRIP
            st.instField < 0 -> MODE
            st.instField == 0 -> Param.WAVE.field
            else -> st.instField.coerceAtMost(lastField(v))
        }
        st.textPos = st.textPos.coerceIn(0, NAME_LIMIT - 1)
    }

    /** Whether [slices] holds the slice [id]: an index loop, as none {} would make an iterator before every frame. */
    private fun hasSlice(slices: List<StudioSlice>, id: Int): Boolean {
        for (i in slices.indices) if (slices[i].id == id) return true
        return false
    }

    override fun subject(state: ViewState) = state.instrument

    override fun applyLock(state: ViewState, subject: Int) {
        val slot = subject.coerceIn(1, StudioSound.SLOTS)
        if (state.instrument != slot) panel(state).invalidate()
        state.instrument = slot
    }

    override fun follow(state: ViewState, selection: Selection, song: Song) {
        val slot = selection.instrument.coerceIn(1, StudioSound.SLOTS)
        if (state.instrument != slot || state.listenChannel != selection.channel) panel(state).invalidate()
        state.instrument = slot
        state.listenChannel = selection.channel
    }

    fun selectMode(v: ViewController, advanced: Boolean, keepModeFocus: Boolean = false) {
        MusicalPanelMode.select(v, panel(v.state), advanced, keepModeFocus)
        normalise(v)
    }

    /** Whether the cursor is on the sound strip. */
    fun onStrip(st: ViewState): Boolean = st.instField == STRIP

    /** [keepEdit]: the strip's own step with Edit held, which is navigation and goes on stepping while Edit stays down. */
    fun selectSlot(v: ViewController, slot: Int, keepEdit: Boolean = false) {
        if (slot !in 1..StudioSound.SLOTS) return
        val st = v.state
        panel(st).invalidate()
        if (!keepEdit) blockHeldEdit(v)
        val before = st.instrument
        st.instrument = slot
        v.syncLock()
        v.session.select(v.session.selection.copy(bank = 0, instrument = st.instrument, context = ViewKind.KEYBOARD))
        if (st.instrument != before && v.auditionHeld) audition(v)
    }

    fun selectField(v: ViewController, field: Int) {
        val st = v.state
        if (st.instField == field) return
        val p = panel(st)
        p.invalidate()
        if (field == MODE && st.instField >= NAME) {
            if (p.advanced) p.advancedField = st.instField else p.soundField = st.instField
        }
        st.instField = field
        st.textPos = 0
    }

    fun blockHeldEdit(v: ViewController) {
        if (v.clearHeld) v.useClear()
        if (v.editHeld) {
            v.useEdit()
            panel(v.state).editBlocked = true
        }
    }

    /**
     * Bare directions move the cursor as the screen is laid out; on the strip Left and Right pick the sound, and on
     * the page tabs the page (past the last page they go on to Presets beside the tabs). Edit+direction changes what
     * is focused: the face, a letter or the letter cursor, the sound on the strip, or the control's value.
     */
    override fun direction(v: ViewController, dx: Int, dy: Int) {
        val st = v.state
        val p = panel(st)
        if (!v.editHeld) {
            if (dx != 0 && onStrip(st)) { selectSlot(v, st.instrument + dx); return }
            val patch = patch(v.song, st)
            if (dx != 0 && StudioModuleControls.field(patch, st) == StudioModuleControls.PAGE) {
                val page = (if (patch is WavetablePatch) st.wavetablePage else st.samplerPage) + dx
                if (page in 0 until (if (patch is WavetablePatch) StudioModuleControls.wavePages.size else StudioModuleControls.pageNames.size)) {
                    StudioModuleControls.selectPage(v, page)
                    return
                }
            }
            val next = SoundFocus.move(StudioSoundFocus.map(patch, st), p, SoundFocus.key(st.instField), dx, dy)
            if (next != SoundFocus.NONE) selectField(v, SoundFocus.field(next))
            return
        }
        v.useEdit()
        if (onStrip(st)) {
            if (dx != 0) selectSlot(v, st.instrument + dx, keepEdit = true)
            return
        }
        if (p.editBlocked) return
        if (!holdValid(v)) { p.editBlocked = true; return }
        when (st.instField) {
            MODE -> if (dx != 0) selectMode(v, dx > 0, keepModeFocus = true)
            NAME -> if (dy == 0) st.textPos = (st.textPos + dx).coerceIn(0, NAME_LIMIT - 1)
                else rename(v, NameEdit.edit(patch(v.song, st).name, st.textPos, dy, NAME_LIMIT))
            else -> {
                val patch = patch(v.song, st)
                if (patch is MonoPatch) param(st)?.let { adjust(v, it, dx + dy * it.coarse, preview = true) }
                else StudioModuleControls.field(patch, st)?.let { StudioModuleControls.adjust(v, it, dx, dy) }
            }
        }
        if (st.studioHoldVersion >= 0) st.studioHoldVersion = v.session.documentVersion
    }

    fun set(v: ViewController, param: Param, value: Int, preview: Boolean = false) {
        val current = mono(v.song, v.state)
        val next = param.write(current, value)
        if (next !== current && store(v, next, param.undoLabel) &&
            (v.auditionHeld || (preview && v.editHeld))) playPatch(v, reportMissingTrack = v.auditionHeld)
    }

    fun adjust(v: ViewController, param: Param, delta: Int, preview: Boolean = false) =
        set(v, param, param.read(mono(v.song, v.state)) + delta, preview)

    private fun rename(v: ViewController, name: String) {
        val current = patch(v.song, v.state)
        val next = name.take(NAME_LIMIT)
        if (next != current.name) store(v, StudioInstruments.rename(current, next), "Rename sound")
    }

    private fun store(v: ViewController, value: StudioPatch?, label: String): Boolean =
        StudioInstruments.store(v.session, v.state.instrument, value, label)

    private fun holdValid(v: ViewController): Boolean {
        val st = v.state
        return st.studioHoldVersion < 0 || (st.studioHoldVersion == v.session.documentVersion &&
            st.studioHoldSlot == st.instrument && st.studioHoldRevision == panel(st).revision)
    }

    override fun editPress(v: ViewController) {
        val p = panel(v.state)
        if (p.cancelTouch != null) p.invalidate()
        p.editBlocked = false
        val st = v.state
        val patch = patch(v.song, st)
        val guarded = patch is WavetablePatch || patch is PluckPatch || patch is ModularPatch
        st.studioHoldVersion = if (guarded) v.session.documentVersion else -1
        st.studioHoldSlot = st.instrument
        st.studioHoldRevision = p.revision
        val field = if (guarded) StudioModuleControls.field(patch, st) else null
        if (st.instField >= FIRST_PARAM && !v.auditionHeld &&
            (!guarded || (field != null && (field < 100 || field == StudioModuleControls.HEIGHT)))) playPatch(v, reportMissingTrack = false)
    }

    override fun editRelease(v: ViewController, tap: Boolean) {
        val st = v.state
        val p = panel(st)
        val blocked = p.editBlocked || !holdValid(v)
        st.studioHoldVersion = -1
        p.editBlocked = false
        if (blocked || !tap) return
        when {
            st.instField == STRIP -> v.session.note("Sound ${fxHex(st.instrument)} selected for entry")
            st.instField == MODE -> selectMode(v, !p.advanced, keepModeFocus = true)
            st.instField == NAME -> requestEntry(v)
            patch(v.song, st) !is MonoPatch -> StudioModuleControls.field(patch(v.song, st), st)?.let { StudioModuleControls.activate(v, it) }
            p.advanced -> requestEntry(v)
        }
    }

    override fun clear(v: ViewController) {
        if (v.editHeld && panel(v.state).editBlocked) return
        panel(v.state).invalidate()
        if (v.state.instField == NAME) rename(v, ViewController.deleteChar(patch(v.song, v.state).name, v.state.textPos))
        else when (val patch = patch(v.song, v.state)) {
            is MonoPatch -> param(v.state)?.let { set(v, it, it.read(init)) }
            is ModularPatch -> ModularControls.clear(v, patch)
            else -> StudioModuleControls.field(patch, v.state)?.let { key ->
                patch.kind.parameters.firstOrNull { it.id == key }?.let { StudioModuleControls.set(v, key, it.default, false) }
            }
        }
    }

    /** Menus may outlive their drawer. Reject delivery after an edit, focus/slot/mode change, swap or project load. */
    fun requestEntry(v: ViewController) {
        val st = v.state
        val p = panel(st)
        p.invalidate()
        val revision = p.revision
        val version = v.session.documentVersion
        val slot = st.instrument
        val field = st.instField
        val current = patch(v.song, st)
        var consumed = false
        fun accept(): Boolean {
            if (consumed) return false
            consumed = true
            return v.state === st && st.kind == ViewKind.INSTRUMENT && st.instField == field && st.instrument == slot &&
                p.revision == revision && v.session.documentVersion == version
        }
        if (field == NAME) {
            v.session.requestText("Sound name", current.name, NAME_LIMIT) { if (accept()) rename(v, it) }
            return
        }
        if (current !is MonoPatch) {
            StudioModuleControls.field(current, st)?.let { StudioModuleControls.activate(v, it) }
            return
        }
        when (val param = param(st)) {
            null -> Unit
            Param.WAVE -> v.session.requestMenu { menu ->
                menu.menu("Wave", List(2) { wave -> waveName(wave) to { if (accept()) set(v, param, wave) } }, current.waveform)
            }
            else -> v.session.requestMenu { menu ->
                menu.text("${param.label} (${param.min}–${param.max})", param.read(current).toString(), 4) { text ->
                    if (accept()) {
                        val n = text.trim().toIntOrNull()
                        if (n == null || n < param.min || n > param.max) {
                            menu.error("Enter a whole number from ${param.min} to ${param.max}")
                        } else set(v, param, n)
                    }
                }
            }
        }
    }

    override fun audition(v: ViewController) = playPatch(v, reportMissingTrack = true)

    private fun playPatch(v: ViewController, reportMissingTrack: Boolean) {
        val st = v.state
        val tracks = v.song.studio.tracks
        // Sound slots never address USB ports. Pattern/Keyboard audition still respects the track destination.
        val lane = if (tracks.getOrNull(st.listenChannel)?.target == StudioTarget.MONO) st.listenChannel
            else tracks.indexOfFirst { it.target == StudioTarget.MONO }
        val sampler = patch(v.song, st) as? SamplerPatch
        val slice = if (sampler != null && st.samplerPage == 1 && !panel(st).advanced)
            StudioModuleControls.selected(sampler, st)?.id else null
        if (lane >= 0) v.startAudition(lane, v.defaultNote(), st.instrument, slice?.plus(1) ?: 0)
        else if (reportMissingTrack) v.session.note("Assign an internal track to audition instruments")
    }

    override fun command(v: ViewController, a: Action): Boolean {
        val st = v.state
        fun clip(): PatchClip {
            val p = patch(v.song, st)
            return PatchClip(p, (p as? SamplerPatch)?.assetId?.let { v.song.studio.assets[it] })
        }
        when (a) {
            // L1/R1 pick the previous or next sound from anywhere, as they pick the channel in the Pattern view. With
            // Edit held this is a change of target, so the held Edit is used up.
            Action.PREV_CHANNEL, Action.NEXT_CHANNEL -> selectSlot(v, st.instrument + if (a == Action.NEXT_CHANNEL) 1 else -1)
            Action.COPY -> v.session.hold(clip())
            Action.CUT, Action.PASTE, Action.DUPLICATE -> {
                panel(st).invalidate()
                blockHeldEdit(v)
                when (a) {
                    Action.CUT -> {
                        v.session.hold(clip())
                        store(v, null, "Cut sound")
                    }
                    Action.PASTE -> (v.session.clipboard as? PatchClip)?.let { copied ->
                        val sampler = copied.patch as? SamplerPatch
                        val pcm = copied.pcm
                        if (pcm == null || sampler == null) store(v, copied.patch, "Paste sound")
                        else {
                            val sound = v.song.studio
                            val before = patch(v.song, st)
                            val problem = v.song.removedSliceProblem(st.instrument, before, sampler)
                            if (problem != null) v.session.note(problem) else try {
                                val withRoom = sound.withPatch(st.instrument, null)
                                val added = withRoom.assets.add(pcm)
                                val next = withRoom.copy(assets = added.assets).withPatch(st.instrument, sampler.copy(assetId = added.id))
                                v.session.apply("Paste sampler") { it.copy(sound = next) }
                            } catch (e: IllegalArgumentException) { v.session.note(e.message) }
                              catch (e: IllegalStateException) { v.session.note(e.message) }
                        }
                    }
                    else -> if (st.instrument == StudioSound.SLOTS) v.session.note("Already at the last sound slot") else {
                        val source = patch(v.song, st)
                        val slot = st.instrument + 1
                        if (StudioInstruments.store(v.session, slot, source, "Duplicate sound")) selectSlot(v, slot)
                        else if (v.song.studio.patch(slot) == source) selectSlot(v, slot)
                    }
                }
                if (v.auditionHeld && a != Action.DUPLICATE) audition(v)
            }
            else -> return false
        }
        return true
    }

    /** Most important first, for a footer with room for three or four: move, change, the sound, Listen. */
    override fun hints(v: ViewController, h: MutableList<Hint>) {
        val st = v.state
        val patch = patch(v.song, st)
        when {
            onStrip(st) -> {
                h += Hint(v.lr(), "Sound")
                h += Hint(v.ud(), "Move")
            }
            st.instField == MODE -> {
                h += Hint(v.keys.dpad(), "Move")
                h += Hint(v.editLr(), if (patch is ModularPatch) "Performance / Build" else "Sound / Advanced")
                h += Hint(v.channels(), "Sound")
            }
            st.instField == NAME -> {
                h += Hint(v.keys.dpad(), "Move")
                h += Hint(v.editUd(), "Change letter")
                h += Hint(v.editLr(), "Letter cursor")
                h += Hint(v.k(Action.CLEAR), "Delete letter")
            }
            StudioModuleControls.field(patch, st) == StudioModuleControls.PAGE -> {
                h += Hint(v.lr(), "Page")
                h += Hint(v.ud(), "Move")
                h += Hint(v.channels(), "Sound")
            }
            else -> {
                h += Hint(v.keys.dpad(), "Move")
                if (patch is ModularPatch) h += Hint(v.k(Action.EDIT), "Open")
                h += Hint(v.keys.held(Action.EDIT, v.keys.dpad()), "Adjust")
                h += Hint(v.channels(), "Sound")
            }
        }
        h += Hint(v.k(Action.AUDITION), "Listen")
        h += Hint(v.octaves(), "Listen pitch")
        h += Hint(v.copyPaste(), "Copy/paste sound")
    }

    override fun painter(pane: PaneView): Painter = StudioInstrumentPainter(pane)

    override fun cartPainter(pane: PaneView): Painter = StudioCartSoundPainter(pane)
}
