package org.thortracker.system.nes

import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.input.Keymap
import org.thortracker.system.ChannelKind
import org.thortracker.system.fm.Ym2608RhythmRom
import org.thortracker.system.nes.NesInstrumentView.Row
import org.thortracker.system.panel.PanelDrag
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartRows
import org.thortracker.ui.cart.CartSound
import org.thortracker.ui.cart.Px

/**
 * One page of the Advanced face: the picture it puts on the display and the touches that land there. A page reads
 * the pane's state as [NesInstrumentPainter] does and edits through the same session calls.
 */
internal abstract class NesCartPage(protected val v: PaneView, protected val host: NesCartSoundPainter) {
    protected val st get() = v.state
    protected val session get() = v.session
    protected val song get() = v.session.song
    protected val ctl get() = v.controller
    protected val hits get() = host.chrome.hits

    /** Whether a finger is drawing on the page. */
    open val drawing: Boolean get() = false

    /**
     * Draws the page in the display box [x], [y], [w], [h] for [ins]. [row] is the row the cursor is on and [focused]
     * whether the cursor is in the rows at all; [tick] the engine frame being played while the sound is heard, or -1.
     */
    abstract fun draw(p: Px, x: Int, y: Int, w: Int, h: Int, ins: NesInstrument, row: Row, focused: Boolean, tick: Int)

    /** A touch on target [id] at ([x], [y]); false when it is not this page's. */
    open fun down(id: Int, x: Int, y: Int): Boolean = false
    open fun move(x: Int, y: Int) {}
    open fun release() {}

    /** Puts the cursor on [row], when the showing page has it. */
    protected fun focus(row: Row) {
        val i = NesInstrumentView.rows(st, song).indexOf(row)
        if (i >= 0) st.instField = i
    }
}

/**
 * The Advanced face of the NES sound editor in the Cartridge look. Under the slot strip runs the Famicom's band
 * with the label of the cartridge the sound belongs to and the sound's pages as tabs; a tab is underlined when its
 * page holds something and dimmed when the channel Listen plays on ignores it. Under the band the settings list
 * stands on the left, top to bottom in the order Up and Down walk it ([CartRows]), and the display on the right
 * shows the page: an envelope's steps ([NesCartEnvelope]), the sample deck ([NesCartSamples]), the waves and the
 * N163's RAM ([NesCartWaves]), the FDS modulation table ([NesCartFdsMod]), the SSG envelope ([NesCartSsg]), the
 * rhythm drums. The FM pages (a VRC7 patch, the EPSM's FM and FM Expert) are laid out as the FM kit's editors are:
 * the sound's own rows and the algorithm on the left, the registers on the right ([NesCartVrc7], [NesCartEpsmFm]).
 *
 * A row holds its value in a few capitals; the classic editor's sentence about it stands in the description line
 * while the cursor is on the row. Rows with a simple range take a slider or chips and can be dragged, each drag one
 * undo step; the rest are changed with the buttons, as all of them are on the classic screen.
 */
internal class NesCartAdvanced(private val v: PaneView, private val host: NesCartSoundPainter) {
    internal companion object {
        /** Touch ids beside [CartSound]'s and the Sound face's. */
        const val PAGE = CartSound.CHIP + 0x20
        const val PLOT = CartSound.CHIP + 0x40
        const val KEYS = CartSound.CHIP + 0x41
        const val SAMPLES = CartSound.CHIP + 0x42
        const val WAVE = CartSound.CHIP + 0x43
        const val MOD = CartSound.CHIP + 0x44
        const val THUMB = CartSound.CHIP + 0x80
        const val CELL = CartSound.CHIP + 0x100
        const val ROW = CartSound.CHIP + 0x200

        const val MAX_PAGES = 9

        private val ROWS = Row.entries
        private const val PLAIN = 0
        private const val QUIET = 1
        private const val TEXT = 2
        private const val CHIPS = 3
        private const val SLIDER = 4

        private val NO_WORDS = emptyArray<String>()
        private val SAW_WORDS = arrayOf("FULL", "HALF", "QTR")
        private val MODE_WORDS = arrayOf("ABSOLUTE", "RELATIVE")
        private val LOOP_WORDS = arrayOf("ONCE", "LOOP")
        private val OFF_ON = arrayOf("OFF", "ON")
        private val MASTER_WORDS = Array(FdsMasterVolume.entries.size) { FdsMasterVolume.entries[it].label }
        private val PERIOD_WORDS = arrayOf("AUTO", "MANUAL")

        private val FM_PARAM = BooleanArray(ROWS.size) { ROWS[it] in NesInstrumentView.FM_PARAMS }
        private val EPSM_GRID = BooleanArray(ROWS.size) { ROWS[it] in NesEpsmPage.GRID }
        private val EPSM_ROW = BooleanArray(ROWS.size) { ROWS[it] in NesEpsmPage.ALL_ROWS }

        fun isFmParam(row: Row) = FM_PARAM[row.ordinal]
        fun isEpsmGrid(row: Row) = EPSM_GRID[row.ordinal]
        fun isEpsmRow(row: Row) = EPSM_ROW[row.ordinal]

        /** What an operator register of the EPSM's Expert grid does. */
        private fun operatorText(row: Row): String = when (row) {
            Row.OPN_OP_DT -> "Detune: a slight pitch shift, for beating"
            Row.OPN_OP_MUL -> "Multiplier: the frequency ratio; 0 is a half"
            Row.OPN_OP_TL -> "Total level, 0 loudest: volume or brightness"
            Row.OPN_OP_KS -> "Key scaling: high notes get faster envelopes"
            Row.OPN_OP_AR -> "Attack rate: how fast the level rises; 1F at once"
            Row.OPN_OP_AM -> "Lets the song's LFO tremolo this operator"
            Row.OPN_OP_D1R -> "Decay rate: the fall to the sustain level"
            Row.OPN_OP_D2R -> "Sustain rate: the fade while held; 0 holds"
            Row.OPN_OP_SL -> "Sustain level, 0 full: where the decay ends"
            Row.OPN_OP_RR -> "Release rate: the fade after OFF"
            else -> "SSG-EG: an envelope shape for this operator"
        }

        /** What a curated control of the EPSM's FM page does, where its value says no more than a number. */
        private fun curatedText(row: Row): String? = when (row) {
            Row.OPN_PRESET -> "Start from a Mega Drive FM preset: the same operators"
            Row.OPN_BRIGHTNESS -> "How hard the modulators drive the carriers: more is brighter"
            Row.OPN_LEVEL -> "The carriers' output level: the patch's own loudness"
            Row.OPN_FEEDBACK -> "Operator 1 fed back into itself: 0 is pure, 7 is noise"
            Row.OPN_KEY_SCALE -> "Key scaling: higher notes get shorter envelopes"
            Row.OPN_VIBRATO -> "How far the song's LFO bends the pitch"
            Row.OPN_TREMOLO -> "How far the song's LFO moves the level"
            Row.OPN_AMS -> "Tremolo depth for the operators with AM on; needs the song's LFO"
            Row.OPN_FMS -> "Vibrato depth; needs the song's LFO"
            Row.OPN_RAW_FEEDBACK -> "Operator 1 fed back into itself: 0 is pure, 7 is noise"
            else -> null
        }

        /**
         * True when [channel] plays nothing of envelope [kind] of [ins], as the classic editor greys it: the
         * triangle's volume and duty, the saw's duty, every envelope on a sample channel, a square's volume under a
         * hardware envelope; on the EPSM everything but volume on the drums and the mixer and noise on FM.
         */
        fun ignores(kind: NesEnvelopeKind, channel: ChannelKind, ins: NesInstrument): Boolean = if (ins.chip == NesChip.EPSM) when (channel) {
            ChannelKind.SAMPLE -> kind != NesEnvelopeKind.VOLUME
            ChannelKind.VOICE -> kind == NesEnvelopeKind.MIXER || kind == NesEnvelopeKind.NOISE
            else -> kind == NesEnvelopeKind.VOLUME && ins.s5b.shape != S5bShape.OFF
        } else {
            channel == ChannelKind.SAMPLE ||
                channel == ChannelKind.TRIANGLE && (kind == NesEnvelopeKind.DUTY || kind == NesEnvelopeKind.VOLUME) ||
                channel == ChannelKind.SAW && kind == NesEnvelopeKind.DUTY ||
                ins.chip == NesChip.S5B && kind == NesEnvelopeKind.VOLUME && ins.s5b.shape != S5bShape.OFF
        }
    }

    /** A drag on one row's slider, pinned at touch-down. */
    private class Target(val row: Row, val slot: Int, val revision: Int, val page: Int, val list: CartRows)

    private val st get() = v.state
    private val session get() = v.session
    private val song get() = v.session.song
    private val ctl get() = v.controller
    private val hits get() = host.chrome.hits

    private val rows = CartRows(v)
    private val more = CartRows(v)
    private val drag = PanelDrag<Target>()

    internal val envelope = NesCartEnvelope(v, host)
    internal val samples = NesCartSamples(v, host)
    internal val waves = NesCartWaves(v, host)
    internal val modulation = NesCartFdsMod(v, host)
    internal val ssg = NesCartSsg(v, host)
    internal val vrc7 = NesCartVrc7(v, host)
    internal val epsm = NesCartEpsmFm(v, host)
    internal val rhythm = NesCartRhythm(v, host)

    /** The two lists as last drawn, for tests and for touch. */
    internal val settings get() = rows
    internal val registers get() = more

    private var page: NesCartPage = envelope

    val drawing: Boolean get() = page.drawing || drag.target != null

    // ---- what the rows say, rebuilt only when it changes -------------------------------------------------------

    private val value = Array(ROWS.size) { "" }
    private val kindOf = IntArray(ROWS.size)
    private val low = IntArray(ROWS.size)
    private val high = IntArray(ROWS.size)
    private val at = IntArray(ROWS.size)
    private val on = BooleanArray(ROWS.size) { true }
    private val letters = IntArray(ROWS.size) { 3 }
    private val words = Array(ROWS.size) { NO_WORDS }
    private val line = Array(ROWS.size) { "" }

    private val tabLong = Array(MAX_PAGES) { "" }
    private val tabName = Array(MAX_PAGES) { "" }
    private val tabShort = Array(MAX_PAGES) { "" }
    private val tabUsed = BooleanArray(MAX_PAGES)
    private val tabIgnored = BooleanArray(MAX_PAGES)
    private var pages = 1

    private var description = ""
    private var cart = NesCartPpu.cartridge(NesChip.APU)

    private var mIns: NesInstrument? = null
    private var mSound: NesSound? = null
    private var mKeys: Keymap? = null
    private var mStamp = Long.MIN_VALUE
    private var mStamp2 = Long.MIN_VALUE
    private var mRom = false
    private var mDescribed = Int.MIN_VALUE
    private var mWidth = -1

    /** Row [row]'s value as its list says it, and whether the row applies as the sound stands. */
    internal fun text(row: Row): String = value[row.ordinal]
    internal fun live(row: Row): Boolean = on[row.ordinal]

    /** Whether Left and Right step through the slots from the row the cursor is on. */
    fun slotKeysLive(): Boolean {
        if (st.instField < 0) return false
        return when (val row = NesInstrumentView.row(st, song)) {
            Row.NAME, Row.LISTEN, Row.ENVELOPE, Row.STEPS, Row.WAVE_INDEX, Row.WAVE_SAMPLES, Row.MOD_TABLE,
            Row.KEY, Row.SAMPLES, Row.SAMPLE_NAME, Row.PCM_KEY, Row.PCM_SAMPLES, Row.PCM_NAME -> false
            else -> !FM_PARAM[row.ordinal] && !EPSM_GRID[row.ordinal]
        }
    }

    /** What the description line says for [ins] with the cursor where it is; reads the rows afresh when they changed. */
    fun describe(p: Px, ins: NesInstrument): String {
        val s = song
        val stamp = st.envelope.toLong() or (st.envStep.toLong() shl 8) or (st.listenChannel.toLong() shl 20) or (st.dpcmKey.toLong() shl 28) or (st.dpcmSample.toLong() shl 36)
        val stamp2 = st.wave.toLong() or (st.waveCol.toLong() shl 12) or (st.programField.toLong() shl 24) or (st.instrument.toLong() shl 36)
        val rom = Ym2608RhythmRom.installed
        var changed = false
        if (ins !== mIns || s.nes !== mSound || ctl.keys !== mKeys || stamp != mStamp || stamp2 != mStamp2 || rom != mRom) {
            mIns = ins; mSound = s.nes; mKeys = ctl.keys; mStamp = stamp; mStamp2 = stamp2; mRom = rom
            readRows(ins)
            changed = true
        }
        val field = st.instField
        if (changed || field != mDescribed || p.w != mWidth) {
            mDescribed = field
            mWidth = p.w
            description = if (field < 0) NesCartWords.MODE else {
                val list = NesInstrumentView.rows(st, s)
                describeRow(p, list[field.coerceIn(0, list.size - 1)], ins)
            }
        }
        return description
    }

    private fun put(row: Row, text: String, kind: Int = PLAIN, enabled: Boolean = true) {
        val i = row.ordinal
        value[i] = text; kindOf[i] = kind; on[i] = enabled
    }

    private fun slider(row: Row, text: String, min: Int, max: Int, value: Int, enabled: Boolean = true, room: Int = 3) {
        val i = row.ordinal
        this.value[i] = text; kindOf[i] = SLIDER; on[i] = enabled; low[i] = min; high[i] = max; at[i] = value; letters[i] = room
    }

    private fun chips(row: Row, text: String, choices: Array<String>, chosen: Int, enabled: Boolean = true) {
        val i = row.ordinal
        value[i] = text; kindOf[i] = CHIPS; on[i] = enabled; words[i] = choices; at[i] = chosen
    }

    private fun text(row: Row, text: String) {
        val i = row.ordinal
        line[i] = text; kindOf[i] = TEXT; on[i] = true; value[i] = text
    }

    private fun two(n: Int): String = if (n < 10) "0$n" else n.toString()

    /** Reads every row of the showing page, the tabs and the cartridge from [ins]. */
    private fun readRows(ins: NesInstrument) {
        val s = song
        val nes = s.nes
        val chip = ins.chip
        val expansion = nes.expansion
        val channels = s.system.channels
        val listen = channels.getOrNull(st.listenChannel)
        val kind = NesInstrumentView.kind(s, st)
        val env = kind.of(ins)
        val n = env.values.size
        val pcmPage = NesInstrumentView.pcmPage(s, st)
        cart = if (pcmPage) NesCartPpu.cartridge(expansion, NesRules.MMC5_PCM) else NesCartPpu.cartridge(chip)

        // tabs
        pages = NesInstrumentView.pages(s, st).coerceAtMost(MAX_PAGES)
        for (i in 0 until pages) {
            val k = NesInstrumentView.pageKind(chip, i)
            val modTab = i == NesInstrumentView.MOD_PAGE && chip == NesChip.FDS
            val pcmTab = i == NesInstrumentView.PCM_PAGE && chip == NesChip.APU
            val size = k?.of(ins)?.values?.size ?: when (chip) {
                NesChip.APU -> if (pcmTab) ins.pcm.size else ins.dpcm.size
                NesChip.N163 -> ins.wave.waves.size
                NesChip.FDS -> if (modTab) 0 else ins.fds.waves.size
                else -> 0
            }
            tabName[i] = NesCartWords.page(chip, i, false)
            tabShort[i] = NesCartWords.page(chip, i, true)
            tabLong[i] = if (size == 0) tabName[i] else "${tabName[i]} $size"
            tabUsed[i] = size > 0 || (k == null && chip.hasSsg && i == NesInstrumentView.S5B_ENV_PAGE && ins.s5b.shape != S5bShape.OFF)
            tabIgnored[i] = listen != null && k != null && ignores(k, listen.kind, ins)
        }

        // the sound's own rows
        text(Row.NAME, ins.name)
        put(Row.CHIP, chip.label)
        chips(Row.SAW, "${SAW_WORDS[ins.sawVolume.ordinal]} ×${1 shl ins.sawVolume.shift}", SAW_WORDS, ins.sawVolume.ordinal)
        // A long channel name is shortened to stand beside the row's label on the smallest canvas.
        val listenName = listen?.name?.uppercase() ?: ""
        slider(Row.LISTEN, if (listenName.length > 9) NesCartWords.channelShort(listenName) else listenName, 0, channels.size - 1, st.listenChannel, true, 12)
        put(Row.ENVELOPE, tabLong[st.envelope.coerceIn(0, pages - 1)], QUIET)

        // an envelope page
        slider(Row.LENGTH, if (n == 0) "EMPTY" else if (n == 1) "1 STEP" else "$n STEPS", 0, NesEnvelope.MAX_LENGTH, n, true, 9)
        slider(Row.LOOP, if (env.loop < 0) "OFF" else "FROM ${env.loop}", -1, if (env.release >= 0) env.release - 1 else n - 1, env.loop, true, 8)
        val releaseFirst = maxOf(env.loop + 1, 1)
        slider(Row.RELEASE, if (env.release < 0) "NONE" else "AT ${env.release}", releaseFirst - 1, n - 1, if (env.release < 0) releaseFirst - 1 else env.release, true, 6)
        chips(Row.MODE, MODE_WORDS[if (ins.pitchRelative) 1 else 0], MODE_WORDS, if (ins.pitchRelative) 1 else 0)
        val step = st.envStep
        put(Row.STEPS, if (step < n) "$step: ${NesInstrumentView.valueText(kind, env.values[step], listen?.kind, chip).uppercase()}" else "ADD AT $n", QUIET)
        envelope.read(ins, kind, env, listen?.kind, host)

        // the sample pages
        val key = NesSystem.noteName(st.dpcmKey)
        val mapping = ins.dpcm[st.dpcmKey]
        put(Row.KEY, key + when {
            ins.dpcm.isEmpty() -> " · NONE YET"
            mapping == null -> " · NOT MAPPED"
            else -> " · ${ins.dpcm.keys.count { it <= st.dpcmKey }} OF ${ins.dpcm.size}"
        }, QUIET)
        put(Row.SAMPLE, when {
            mapping == null -> "NONE"
            else -> nes.samples.getOrNull(mapping.sample)?.name?.uppercase() ?: "MISSING ${mapping.sample + 1}"
        }, PLAIN, mapping != null)
        slider(Row.PITCH, if (mapping == null) "—" else "${mapping.pitch.toString(16).uppercase()} · ${NesSampleMenu.rateText(mapping.pitch).uppercase()}", 0, 15, mapping?.pitch ?: 15, mapping != null, 11)
        chips(Row.SAMPLE_LOOP, if (mapping == null) "—" else if (mapping.loop) "REPEATS" else "ONCE", LOOP_WORDS, if (mapping?.loop == true) 1 else 0, mapping != null)
        slider(Row.LEVEL, when {
            mapping == null -> "—"
            mapping.dmcInitial < 0 -> "OWN"
            else -> "${mapping.dmcInitial * 2}"
        }, -1, DpcmSample.DMC_INITIAL.last, mapping?.dmcInitial ?: -1, mapping != null, 3)
        val sample = nes.samples.getOrNull(st.dpcmSample)
        put(Row.SAMPLES, if (sample == null) "NONE YET" else "${two(st.dpcmSample + 1)} ${sample.name.uppercase()}", QUIET)
        if (sample != null) text(Row.SAMPLE_NAME, sample.name) else put(Row.SAMPLE_NAME, "—", PLAIN, false)
        slider(Row.SAMPLE_LEVEL, if (sample == null) "—" else "${sample.dmcInitial * 2}", 0, DpcmSample.DMC_INITIAL.last, sample?.dmcInitial ?: DpcmSample.DEFAULT_DMC_INITIAL, sample != null, 3)
        put(Row.ADD, "KIT OR FILE…")
        if (pcmPage) {
            val pm = ins.pcm[st.dpcmKey]
            put(Row.PCM_KEY, key + when {
                ins.pcm.isEmpty() -> " · NONE YET"
                pm == null -> " · NOT MAPPED"
                else -> " · ${ins.pcm.keys.count { it <= st.dpcmKey }} OF ${ins.pcm.size}"
            }, QUIET)
            put(Row.PCM_SAMPLE, when {
                pm == null -> "NONE"
                else -> nes.pcmSamples.getOrNull(pm.sample)?.name?.uppercase() ?: "MISSING ${pm.sample + 1}"
            }, PLAIN, pm != null)
            slider(Row.PCM_PITCH, if (pm == null) "—" else "${NesCartWords.signed(pm.pitch)} ST", Pcm.PITCH.first, Pcm.PITCH.last, pm?.pitch ?: 0, pm != null, 6)
            chips(Row.PCM_LOOP, if (pm == null) "—" else if (pm.loop) "REPEATS" else "ONCE", LOOP_WORDS, if (pm?.loop == true) 1 else 0, pm != null)
            put(Row.PCM_SPREAD, if (pm == null) "—" else "±${NesPcmPage.SPREAD} KEYS", PLAIN, pm != null)
            val ps = nes.pcmSamples.getOrNull(st.dpcmSample)
            put(Row.PCM_SAMPLES, if (ps == null) "NONE YET" else "${two(st.dpcmSample + 1)} ${ps.name.uppercase()}", QUIET)
            if (ps != null) text(Row.PCM_NAME, ps.name) else put(Row.PCM_NAME, "—", PLAIN, false)
            put(Row.PCM_LOOP_START, if (ps == null) "—" else if (ps.loopStart == 0) "START" else "BYTE ${ps.loopStart}", PLAIN, ps != null)
            put(Row.PCM_ADD, "WAV FILE…")
        }

        // a VRC7 patch
        val fm = ins.fm
        slider(Row.PATCH, if (fm.preset == Vrc7Presets.CUSTOM) "CUSTOM" else "${fm.preset} ${Vrc7Presets.NAMES.getOrElse(fm.preset) { "?" }.uppercase()}", 0, Vrc7Presets.PRESETS.last, fm.preset, true, 13)
        chips(Row.SUSTAIN_RELEASE, OFF_ON[if (nes.vrc7Sustain.release) 1 else 0], OFF_ON, if (nes.vrc7Sustain.release) 1 else 0)
        chips(Row.SUSTAIN_STOP, OFF_ON[if (nes.vrc7Sustain.stop) 1 else 0], OFF_ON, if (nes.vrc7Sustain.stop) 1 else 0)

        // waves (N163 and FDS)
        if (chip == NesChip.N163 || chip == NesChip.FDS) {
            val w = ins.wave
            val f = ins.fds
            val fds = chip == NesChip.FDS
            val count = if (fds) f.waves.size else w.waves.size
            val shown = st.wave.coerceIn(0, count - 1)
            val preset = if (fds) FdsPresets.presetOf(f.waves) else N163Presets.presetOf(w.waves, w.size)
            put(Row.WAVE_PRESET, preset?.label?.uppercase() ?: "CUSTOM")
            val ram = N163Waves.ram(s)
            slider(Row.WAVE_SIZE, "${w.size} SAMPLES", 1, N163Waves.maxSize(ram, w.position) / 4, w.size / 4, true, 11)
            slider(Row.WAVE_POSITION, "RAM ${w.position}-${w.position + w.size - 1}", 0, N163Waves.maxPosition(ram, w.size) / 2, w.position / 2, true, 11)
            chips(Row.FDS_MASTER, f.masterVolume.label, MASTER_WORDS, f.masterVolume.ordinal)
            put(Row.WAVE_INDEX, "${shown + 1} OF $count", QUIET)
            val repeat = (if (fds) f.repeat else w.repeat).getOrElse(shown) { 1 }
            slider(Row.WAVE_REPEAT, if (repeat == 1) "1 FRAME" else "$repeat FRAMES", 1, 15, repeat, true, 9)
            val loop = if (fds) f.loop else w.loop
            val release = if (fds) f.release else w.release
            slider(Row.WAVE_LOOP, if (loop < 0) "OFF" else "TO WAVE ${loop + 1}", -1, if (release >= 0) release - 1 else count - 1, loop, true, 10)
            val first = maxOf(loop + 1, 1)
            slider(Row.WAVE_RELEASE, if (release < 0) "NONE" else "AT WAVE ${release + 1}", first - 1, count - 1, if (release < 0) first - 1 else release, true, 10)
            val size = if (fds) FdsSound.WAVE_SIZE else w.size
            val col = st.waveCol.coerceIn(0, size - 1)
            put(Row.WAVE_SAMPLES, "$col: ${(if (fds) f.waves else w.waves)[shown].getOrElse(col) { 0 }}", QUIET)
            // modulation
            put(Row.MOD_PRESET, FdsPresets.modPresetOf(f.modulation)?.label?.uppercase() ?: "CUSTOM")
            slider(Row.MOD_SPEED, when {
                f.autoMod -> "AUTO ×${NesInstrumentView.ratioText(f)}"
                f.modSpeed == 0 -> "0 STILL"
                else -> "${f.modSpeed} · ${NesInstrumentView.hzText(NesInstrumentView.modRateHz(f.modSpeed)).uppercase()}"
            }, FdsSound.MOD_SPEED.first, FdsSound.MOD_SPEED.last, f.modSpeed, !f.autoMod, 13)
            slider(Row.MOD_DEPTH, if (f.modDepth == 0) "0 OFF" else "${f.modDepth}", 0, FdsSound.MOD_DEPTH.last, f.modDepth, true, 5)
            slider(Row.MOD_DELAY, if (f.modDelay == 1) "1 FRAME" else "${f.modDelay} FRAMES", 0, FdsSound.MOD_DELAY.last, f.modDelay, true, 10)
            chips(Row.MOD_AUTO, OFF_ON[if (f.autoMod) 1 else 0], OFF_ON, if (f.autoMod) 1 else 0)
            slider(Row.MOD_NUMER, "× ${f.autoModNumer}", 1, 32, f.autoModNumer, f.autoMod, 4)
            slider(Row.MOD_DENOM, "÷ ${f.autoModDenom}", 1, 32, f.autoModDenom, f.autoMod, 4)
            val entry = NesInstrumentView.modIndex(st)
            put(Row.MOD_TABLE, "$entry: ${NesCartWords.signed(f.modulation[entry])}", QUIET)
        }

        // the SSG envelope
        val e = ins.s5b
        slider(Row.ENV_SHAPE, e.shape.label.uppercase(), 0, S5bShape.entries.size - 1, e.shape.ordinal, true, 16)
        chips(Row.ENV_AUTO, PERIOD_WORDS[if (e.autoPitch) 0 else 1], PERIOD_WORDS, if (e.autoPitch) 0 else 1)
        slider(Row.ENV_OCTAVE, NesCartWords.signed(e.octave), S5bEnvelope.OCTAVES.first, S5bEnvelope.OCTAVES.last, e.octave, e.autoPitch, 3)
        put(Row.ENV_PERIOD, e.period.toString(), PLAIN, !e.autoPitch)

        // the EPSM pages
        if (chip == NesChip.EPSM) for (i in ROWS.indices) if (EPSM_ROW[i] && !EPSM_GRID[i]) {
            put(ROWS[i], NesEpsmPage.value(s, ins, ROWS[i]).substringBefore("   ").uppercase(), PLAIN, !NesEpsmPage.dim(s, ins, ROWS[i]))
        }
        if (chip == NesChip.EPSM) put(Row.RHYTHM_ROM, if (Ym2608RhythmRom.installed) "INSTALLED" else "MISSING", PLAIN, Ym2608RhythmRom.installed)
        if (chip == NesChip.VRC7) vrc7.read(ins.fm, host)
        if (chip == NesChip.EPSM) { epsm.read(ins, host); rhythm.read(ins) }
    }

    /** [long] where the description line of this canvas has room for it, else [brief]. */
    private fun roomFor(p: Px, long: String, brief: String?): String =
        if (brief == null || host.chrome.descriptionLines(p, NesCartWords.sentence(long)) <= 2) long else brief

    /** The classic editor's sentence about [row]: what its value means as it stands. */
    private fun describeRow(p: Px, row: Row, ins: NesInstrument): String {
        val s = song
        val nes = s.nes
        val chip = ins.chip
        val kind = NesInstrumentView.kind(s, st)
        val env = kind.of(ins)
        val name = kind.label
        val listen = s.system.channels.getOrNull(st.listenChannel)
        val n163 = maxOf(1, nes.expansion.n163Channels)
        val envelopePage = NesInstrumentView.envelope(s, st) != null && !NesInstrumentView.samplePage(s, st)
        val mapping = ins.dpcm[st.dpcmKey]
        val pm = ins.pcm[st.dpcmKey]
        val key = NesSystem.noteName(st.dpcmKey)
        val f = ins.fds
        val text = when (row) {
            Row.SLOT -> "Sound ${hex2(st.instrument)} of the bank every channel shares. ${host.editKeys} selects it for entry."
            Row.NAME -> "The sound's name. ${host.editLr} changes the letter under the cursor."
            Row.CHIP -> roomFor(p, NesCartWords.chip(chip, n163) + " ${host.editLr} moves the sound to the song's other chip.", NesCartWords.chip(chip, n163) + " ${host.editLr} changes it.")
            Row.SAW -> "${ins.sawVolume.label} saw volume: ${NesInstrumentView.sawText(ins.sawVolume)}."
            Row.LISTEN -> listenNote(ins, kind, envelopePage) ?: "The channel Listen plays the sound on. Dimmed pages are ones it ignores."
            Row.ENVELOPE, Row.STEPS -> when {
                envelopePage -> roomFor(p, NesInstrumentView.envelopeSummary(kind, chip), NesCartWords.summary(kind, chip))
                else -> roomFor(p, pageText(ins), pageBrief(ins))
            }
            Row.LENGTH -> when {
                env.values.isNotEmpty() -> "$name envelope: ${env.values.size} step${if (env.values.size == 1) "" else "s"}, one a frame (${NesCartWords.frames(env.values.size)})."
                kind == NesEnvelopeKind.VOLUME -> "The volume envelope is empty: the sound plays at full volume."
                kind == NesEnvelopeKind.MIXER && chip == NesChip.EPSM -> "The mixer envelope is empty: the square plays its tone."
                else -> "The ${name.lowercase()} envelope is empty: it is not used."
            }
            Row.LOOP -> if (env.loop < 0) "No loop: the last value holds while the note does." else "The steps from ${env.loop} to the end repeat while the note holds."
            Row.RELEASE -> when {
                env.release >= 0 -> "After OFF the steps from ${env.release} play out; the loop runs before it."
                env.loop < 0 -> "No release: OFF stops the note. A release needs a loop."
                else -> "No release: OFF stops the note."
            }
            Row.MODE -> if (ins.pitchRelative) "Relative: the offsets add up every frame." else "Absolute: each step is an offset from the note."
            Row.KEY -> "The key whose sample the rows below set. " + when {
                ins.dpcm.isEmpty() -> "No keys are mapped yet."
                mapping == null -> "$key plays no sample; ${ins.dpcm.size} key${if (ins.dpcm.size == 1) " does" else "s do"}."
                else -> "${host.editLr} jumps between mapped keys."
            }
            Row.SAMPLE -> if (mapping == null) "$key plays no sample yet. ${host.editLr} chooses one of the song's." else
                nes.samples.getOrNull(mapping.sample)?.let { "$key plays ${it.name}, ${it.data.size} bytes." } ?: "$key points at sample ${mapping.sample + 1}, which is missing."
            Row.PITCH -> if (mapping == null) "Map a sample to $key first." else "DMC rate ${mapping.pitch.toString(16).uppercase()}: ${NesSampleMenu.rateText(mapping.pitch)}. A sample plays true at the rate it was made for."
            Row.SAMPLE_LOOP -> when {
                mapping == null -> "Map a sample to $key first."
                mapping.loop -> "On: the sample repeats until the next note or OFF."
                else -> "Off: the sample plays once."
            }
            Row.LEVEL -> when {
                mapping == null -> "Map a sample to $key first."
                mapping.dmcInitial < 0 -> "The note starts at the sample's own level, ${(nes.samples.getOrNull(mapping.sample)?.dmcInitial ?: DpcmSample.DEFAULT_DMC_INITIAL) * 2}."
                else -> "The note starts with the output level at ${mapping.dmcInitial * 2}."
            }
            Row.SAMPLES -> "The song's samples: ${NesSampleMenu.kb(NesSampleMenu.stored(s))} of ${NesSampleMenu.kb(Dpcm.MEMORY)} used. ${host.editKeys} maps this one to $key."
            Row.SAMPLE_NAME -> "The selected sample's name."
            Row.SAMPLE_LEVEL -> "The level this sample starts from (\$4011), unless a key sets its own."
            Row.ADD -> "${host.editKeys} adds the starter kit, or a .wav or .dmc file."
            Row.PCM_KEY -> "The key whose PCM sample the rows below set. " + when {
                ins.pcm.isEmpty() -> "No keys are mapped yet."
                pm == null -> "$key plays no PCM sample; ${ins.pcm.size} key${if (ins.pcm.size == 1) " does" else "s do"}."
                else -> "${host.editLr} jumps between mapped keys."
            }
            Row.PCM_SAMPLE -> if (pm == null) "$key plays no PCM sample yet. ${host.editLr} chooses one of the song's." else
                nes.pcmSamples.getOrNull(pm.sample)?.let { "$key plays ${it.name}: ${it.data.size} bytes, ${pcmSeconds(it)}." } ?: "$key points at PCM sample ${pm.sample + 1}, which is missing."
            Row.PCM_PITCH -> if (pm == null) "Map a PCM sample to $key first." else
                nes.pcmSamples.getOrNull(pm.sample)?.let { "${NesCartWords.signed(pm.pitch)} semitones: it plays at ${Pcm.rateText(Pcm.playRate(it.rate, pm.pitch))}." } ?: "${pm.pitch} semitones."
            Row.PCM_LOOP -> when {
                pm == null -> "Map a PCM sample to $key first."
                pm.loop -> "On: it repeats from the loop start until the next note, OFF or a cut."
                else -> "Off: the sample plays once."
            }
            Row.PCM_SPREAD -> if (pm == null) "Map a PCM sample to $key first." else "${host.editKeys} maps this sample an octave either way, a semitone per key."
            Row.PCM_SAMPLES -> "The song's PCM samples: ${Pcm.kb(Pcm.stored(nes))} of ${Pcm.kb(Pcm.MEMORY)} used. ${host.editKeys} maps this one to $key."
            Row.PCM_NAME -> "The selected PCM sample's name."
            Row.PCM_LOOP_START -> nes.pcmSamples.getOrNull(st.dpcmSample)?.let {
                if (it.loopStart == 0) "A looping key repeats the whole sample." else "A looping key repeats from byte ${it.loopStart} of ${it.data.size}."
            } ?: "The song has no PCM samples yet."
            Row.PCM_ADD -> "${host.editKeys} imports a .wav file as a PCM sample."
            Row.PATCH -> if (ins.fm.preset == Vrc7Presets.CUSTOM) "The custom patch, shared by all six FM channels." else
                "${Vrc7Presets.NAMES.getOrElse(ins.fm.preset) { "?" }}, ROM patch ${ins.fm.preset} of 15. Editing a field makes it Custom."
            Row.SUSTAIN_RELEASE -> if (nes.vrc7Sustain.release) "Song setting: OFF fades slowly, at the chip's sustain rate 5." else "Song setting: OFF uses the patch's release."
            Row.SUSTAIN_STOP -> if (nes.vrc7Sustain.stop) "Song setting: a stop or cut fades slowly, at sustain rate 5." else "Song setting: a stop or cut uses the patch's release."
            Row.WAVE_PRESET -> {
                val count = if (chip == NesChip.FDS) f.waves.size else ins.wave.waves.size
                val preset = if (chip == NesChip.FDS) FdsPresets.presetOf(f.waves) else N163Presets.presetOf(ins.wave.waves, ins.wave.size)
                preset?.let { "${it.label}: FamiStudio's preset on ${if (count == 1) "the wave" else "all $count waves"}." } ?: "Custom: the waves are drawn."
            }
            Row.WAVE_SIZE -> NesInstrumentView.sizeText(ins.wave.size)
            Row.WAVE_POSITION -> NesInstrumentView.n163Overlaps(s, st.instrument).let { clash ->
                if (clash.isEmpty()) NesInstrumentView.ramText(ins.wave, n163)
                else roomFor(p, "Overlaps sound ${clash.sorted().joinToString(", ") { hex2(it) }}: played at once, they overwrite each other's waves.",
                    "Overlaps ${clash.size} other sound${if (clash.size == 1) "" else "s"}: played at once, they overwrite each other's waves.")
            }
            Row.FDS_MASTER -> "${f.masterVolume.label} of the channel's output."
            Row.WAVE_INDEX -> NesInstrumentView.waveSequence(s, st)?.let { seq ->
                val most = when {
                    !seq.full -> ""
                    chip == NesChip.FDS -> " That is the most FamiStudio keeps."
                    else -> " That is the most of ${seq.size} samples."
                }
                "Wave ${NesInstrumentView.waveIndex(st, seq) + 1} of ${seq.waves.size}.$most ${host.editKeys} duplicates it."
            } ?: ""
            Row.WAVE_REPEAT -> NesInstrumentView.waveSequence(s, st)?.let { seq ->
                val shown = NesInstrumentView.waveIndex(st, seq)
                val n = seq.repeat.getOrElse(shown) { 1 }
                "Wave ${shown + 1} plays $n frame${if (n == 1) "" else "s"} (${NesCartWords.frames(n)}) before the next."
            } ?: ""
            Row.WAVE_LOOP -> (if (chip == NesChip.FDS) f.loop else ins.wave.loop).let { loop ->
                if (loop < 0) "No loop: the last wave holds." else "After the last wave the sequence goes back to wave ${loop + 1}."
            }
            Row.WAVE_RELEASE -> {
                val loop = if (chip == NesChip.FDS) f.loop else ins.wave.loop
                val release = if (chip == NesChip.FDS) f.release else ins.wave.release
                when {
                    release >= 0 -> "After OFF the waves from ${release + 1} play out."
                    loop < 0 -> "No release. A release needs a loop."
                    else -> "No release: after OFF the waves go on as before."
                }
            }
            Row.WAVE_SAMPLES -> if (chip == NesChip.FDS) "One cycle a wave sounds as named; 2 cycles an octave up, 4 two octaves up." else "The shown wave's samples, 0 to 15; 8 is the centre. ${host.editKeys} with up and down draws."
            Row.MOD_PRESET -> FdsPresets.modPresetOf(f.modulation)?.let { "${it.label}: FamiStudio's table preset." } ?: "Custom: the table is drawn."
            Row.MOD_SPEED -> NesInstrumentView.modSpeedText(f)
            Row.MOD_DEPTH -> NesInstrumentView.modDepthText(f.modDepth)
            Row.MOD_DELAY -> NesInstrumentView.modDelayText(f.modDelay)
            Row.MOD_AUTO -> if (f.autoMod) "On: the speed follows each note × ${NesInstrumentView.ratioText(f)}." else "Off: the table runs at the speed above."
            Row.MOD_NUMER -> if (f.autoMod) NesInstrumentView.autoModText(f) else "× ${f.autoModNumer}. Auto-mod is off."
            Row.MOD_DENOM -> "÷ ${f.autoModDenom}" + if (f.autoMod) "." else ". Auto-mod is off."
            Row.MOD_TABLE -> NesInstrumentView.modEntryText(f, NesInstrumentView.modIndex(st))
            Row.ENV_SHAPE, Row.ENV_AUTO, Row.ENV_OCTAVE, Row.ENV_PERIOD -> NesInstrumentView.s5bRowText(row, ins.s5b, chip)
            Row.RHYTHM_LEVEL -> NesEpsmPage.rhythmLevel(ins).let { roomFor(p, epsmText(row, ins), "Level $it, written as drum level ${it * 2} of 31; Cxx scales it.") }
            Row.RHYTHM_ROM -> if (Ym2608RhythmRom.installed) "The rhythm ROM is installed and verified. ${host.editKeys} replaces it."
                else "The rhythm ROM is missing: ${host.editKeys} imports your own copy. FM and SSG play without it."
            else -> NesInstrumentView.FM_PARAMS[row]?.let { NesCartWords.vrc7Help(it) }
                ?: if (EPSM_ROW[row.ordinal]) epsmText(row, ins) else ""
        }
        return NesCartWords.sentence(text)
    }

    /** What the channel Listen plays on does with the showing page, when it has something to say. */
    private fun listenNote(ins: NesInstrument, kind: NesEnvelopeKind, envelopePage: Boolean): String? {
        val s = song
        val expansion = s.nes.expansion
        val listen = s.system.channels.getOrNull(st.listenChannel) ?: return null
        val channelChip = NesRules.chip(expansion, st.listenChannel)
        if (NesInstrumentView.epsmPage(s, st) == NesInstrumentView.EPSM_RHYTHM_PAGE && NesRules.isEpsmRhythm(expansion, st.listenChannel)) {
            return "A fixed-pitch ROM drum: a note only triggers it."
        }
        if (!envelopePage) return if (channelChip != ins.chip && !NesInstrumentView.samplePage(s, st)) {
            NesInstrumentView.channelNote(kind, listen.kind, ins.chip, ins.sawVolume, channelChip)
        } else null
        return NesInstrumentView.channelNote(kind, listen.kind, ins.chip, ins.sawVolume, channelChip, shape = ins.s5b.shape, n163Channels = maxOf(1, expansion.n163Channels))
    }

    /** What a page that is not an envelope holds, for its Page row. */
    private fun pageText(ins: NesInstrument): String {
        val s = song
        return when {
            NesInstrumentView.dpcmPage(s, st) -> "Which sample each key plays on the DPCM channel, and the song's samples."
            NesInstrumentView.pcmPage(s, st) -> "Which PCM sample each key plays on the MMC5's PCM lane, and the song's PCM samples."
            NesInstrumentView.fmPage(s, st) -> "The FM patch: one of the chip's 15 ROM sounds, or the one custom patch all six channels share."
            NesInstrumentView.wavePage(s, st) -> "The sound's waves in the N163's RAM: 4-bit samples the channel plays over and over."
            NesInstrumentView.fdsWavePage(s, st) -> "The sound's waves: 64 samples of 0 to 63 the channel plays over and over. " + NesInstrumentView.FDS_TUNING
            NesInstrumentView.modPage(s, st) -> "The table the modulation unit steps through, bending the wave's pitch: vibrato at low speeds, FM at audio rates."
            NesInstrumentView.s5bEnvPage(s, st) -> if (ins.chip == NesChip.EPSM) "The SSG's one envelope generator, shared by SSG 1-3. Its level replaces the volume envelope."
                else "The 5B's one envelope generator, shared by the three squares. Its level replaces the volume envelope."
            else -> when (NesInstrumentView.epsmPage(s, st)) {
                NesInstrumentView.EPSM_FM_PAGE -> "The FM patch through the Mega Drive editor's curated controls: the same OPN operators."
                NesInstrumentView.EPSM_EXPERT_PAGE -> "Every register of the FM patch, one column an operator."
                else -> "Six fixed-pitch drums from the YMF288's rhythm ROM: this sound gives them a level and a pan."
            }
        }
    }

    /** [pageText] in fewer words, for a narrow canvas; null where it is short already. */
    private fun pageBrief(ins: NesInstrument): String? {
        val s = song
        return when {
            NesInstrumentView.dpcmPage(s, st) -> null
            NesInstrumentView.pcmPage(s, st) -> "Which PCM sample each key plays on the MMC5's PCM lane."
            NesInstrumentView.fmPage(s, st) -> "The FM patch: a ROM sound, or the one custom patch all six channels share."
            NesInstrumentView.wavePage(s, st) -> "The sound's waves in the N163's RAM: 4-bit samples, played over and over."
            NesInstrumentView.fdsWavePage(s, st) -> "64 samples of 0 to 63, played over and over. One cycle a wave sounds as named."
            NesInstrumentView.modPage(s, st) -> "The table the modulation unit steps through to bend the pitch."
            NesInstrumentView.s5bEnvPage(s, st) -> "The shared envelope generator. Its level replaces the volume envelope."
            else -> when (NesInstrumentView.epsmPage(s, st)) {
                NesInstrumentView.EPSM_FM_PAGE -> "The FM patch through curated controls, as in the Mega Drive editor."
                NesInstrumentView.EPSM_EXPERT_PAGE -> null
                else -> "Six fixed-pitch ROM drums: this sound gives them a level and a pan."
            }
        }
    }

    /** An EPSM row's value in full, as the classic editor writes it beside the row. */
    private fun epsmText(row: Row, ins: NesInstrument): String {
        val label = NesEpsmPage.label(row)
        if (EPSM_GRID[row.ordinal]) {
            val op = NesEpsmPage.operator(st)
            return "Op ${op + 1} $label ${NesEpsmPage.gridText(ins.epsm.operators[op], row).replace("·", "off").replace("■ ", "")}. ${operatorText(row)}"
        }
        val full = NesEpsmPage.value(song, ins, row)
        val tail = full.substringAfter("   ", "").trim()
        val head = full.substringBefore("   ").trim()
        val plain = tail.isEmpty() || tail.any { it == '▮' || it == '▯' }
        val meaning = curatedText(row)
        return when {
            meaning != null && plain -> "$label $head. $meaning"
            plain -> "$label: $head"
            else -> "$label $head: $tail"
        }
    }

    // ---- drawing -----------------------------------------------------------------------------------------------

    /** Names row [r] to [to] with the control it has; [plain] leaves the control out, for a list that must not grow under the cursor. */
    private fun addRow(to: CartRows, r: Row, plain: Boolean = false) {
        val i = r.ordinal
        val label = NesCartWords.ROW[i]
        when (if (plain && kindOf[i] >= CHIPS) PLAIN else kindOf[i]) {
            TEXT -> to.text(i, label, line[i], st.textPos)
            CHIPS -> to.chips(i, label, value[i], words[i], at[i], on[i])
            SLIDER -> to.slider(i, label, value[i], low[i], high[i], at[i], on[i], letters[i])
            QUIET -> to.plain(i, label, value[i], on[i], flashes = false)
            else -> to.plain(i, label, value[i], on[i])
        }
    }

    fun draw(p: Px, ins: NesInstrument, playMs: Long) {
        val s = song
        val top = host.chrome.top
        val bottom = host.chrome.bottom
        val x = 8
        val w = p.w - 16
        val list = NesInstrumentView.rows(st, s)
        val field = st.instField
        val row = list[field.coerceIn(0, list.size - 1)]
        val focused = field >= 0
        val held = host.held
        val tick = if (playMs >= 0) (playMs * 60 / 1000).toInt() else -1

        // The band: the cartridge's label, then the pages.
        p.frame(x, top, w, NesCartPpu.BAND + 4, NesCartPpu.BAND_RED, Cart.FOG)
        NesCartPpu.band(p, x + 2, top + 2, w - 4)
        val plate = NesCartPpu.plate(p, x + 5, top + 2, cart)
        val tabsX = x + 5 + plate + 5
        val room = x + w - 4 - tabsX
        val tier = if (tabsWidth(p, tabLong) <= room) 0 else if (tabsWidth(p, tabName) <= room) 1 else 2
        var bx = tabsX
        val showing = st.envelope.coerceIn(0, pages - 1)
        for (i in 0 until pages) {
            val word = when (tier) { 0 -> tabLong[i]; 1 -> tabName[i]; else -> tabShort[i] }
            val current = i == showing
            val colour = if (current) NesCartPpu.WHITE else if (tabIgnored[i]) NesCartPpu.BAND_OFF else NesCartPpu.BAND_TEXT
            val width = NesCartPpu.tab(p, bx, top + 2, word, current, colour)
            // A page that holds something is underlined, so the pages in use can be told without visiting them.
            if (tabUsed[i]) p.rect(bx + 3, top + 13, width - 6, 1, if (current) cart.cap else colour)
            if (current && row == Row.ENVELOPE && focused) {
                p.corners(bx - 1 - p.blink, top + 2 - p.blink, width + 2 + 2 * p.blink, NesCartPpu.BAND - 1 + 2 * p.blink, if (held) NesCartPpu.WHITE else NesCartPpu.GOLD)
            }
            hits.add(PAGE + i, bx - 1, top, width + 1, NesCartPpu.BAND + 4)
            bx += width + 1
        }

        val bodyTop = top + NesCartPpu.BAND + 6
        val bodyH = bottom - bodyTop
        val focusId = if (field >= 1) row.ordinal else -1
        val ep = if (ins.chip == NesChip.EPSM && st.envelope >= NesInstrumentView.EPSM_FM_PAGE) st.envelope else -1
        val fmLayout = NesInstrumentView.fmPage(s, st) || ep == NesInstrumentView.EPSM_FM_PAGE || ep == NesInstrumentView.EPSM_EXPERT_PAGE
        rows.begin(st.instrument * 16 + st.envelope)
        more.begin(st.instrument * 16 + st.envelope)

        if (fmLayout) {
            // The FM pages: the sound's own rows and the algorithm on the left, the registers on the right.
            val vrc = ep < 0
            page = if (vrc) vrc7 else epsm
            val rw = if (vrc) vrc7.width(p, w) else epsm.width(p, w, ep)
            val lw = w - rw - 5
            var own = 0
            for (i in 1 until list.size) {
                val r = list[i]
                if (FM_PARAM[r.ordinal] || (EPSM_ROW[r.ordinal])) continue
                addRow(rows, r, plain = true)
                own++
            }
            // The sound's own rows say their values here and are changed with the buttons, so the display under
            // them keeps its place whichever row the cursor is on. A wide canvas stands the display beside them.
            val rowH = if (bodyH >= 200) 12 else 10
            val listH = own * rowH
            val beside = lw >= 330
            val listW = if (beside) 176 else lw
            rows.draw(p, hits, ROW, x, bodyTop, listW, listH, focusId, held, host.lane, rowH)
            val sx = if (beside) x + listW + 4 else x
            val sy = if (beside) bodyTop else bodyTop + listH + 2
            val sw = x + lw - sx
            val sh = bottom - sy
            host.display[0] = sx; host.display[1] = sy; host.display[2] = if (sh >= 30) sw else 0; host.display[3] = sh
            if (sh >= 30) {
                p.frame(sx, sy, sw, sh, NesCartPpu.BLACK, Cart.FOG)
                page.draw(p, sx + 5, sy + 4, sw - 10, sh - 8, ins, row, focused, tick)
            }
            val rx = x + w - rw
            if (vrc) { vrc7.registers(p, rx, bodyTop, rw, bodyH, row, focused, held); return }
            // The EPSM's own rows: the curated controls, or the whole-patch registers over the operator grid.
            var patch = 0
            if (ep != NesInstrumentView.EPSM_EXPERT_PAGE) for (i in 1 until list.size) {
                val r = list[i]
                if (EPSM_ROW[r.ordinal] && !EPSM_GRID[r.ordinal]) { addRow(more, r); patch++ }
            }
            if (ep == NesInstrumentView.EPSM_EXPERT_PAGE) {
                val headH = epsm.head(p, rx, bodyTop, rw, if (bodyH >= 180) 12 else 10, list, row, focused, held, this)
                epsm.grid(p, rx, bodyTop + headH + 1, bodyH - headH - 1, row, focused, held)
            } else more.draw(p, hits, ROW, rx, bodyTop, rw, bodyH, focusId, held, host.lane, ((bodyH - CartRows.PART) / maxOf(patch, 1)).coerceIn(9, 13))
            return
        }

        var count = 0
        for (i in 1 until list.size) { addRow(rows, list[i]); count++ }
        val lw = (w * 38 / 100).coerceIn(124, 204)
        val lineH = ((bodyH - CartRows.PART) / maxOf(count, 9)).coerceIn(9, 14)
        // Where a tall canvas leaves room under the rows, the voice the sound is heard on is pictured there: the
        // Sound face's display of the channel Listen plays on.
        val spare = bodyH - count * lineH - CartRows.PART
        val voiceH = if (spare >= 64) minOf(spare - 4, 132) else 0
        rows.draw(p, hits, ROW, x, bodyTop, lw, bodyH - if (voiceH > 0) voiceH + 4 else 0, focusId, held, host.lane, lineH)
        if (voiceH > 0) host.signal.draw(p, x, bottom - voiceH, lw, voiceH, tick, playMs)

        val sx = x + lw + 4
        val sw = x + w - sx
        p.frame(sx, bodyTop, sw, bodyH, NesCartPpu.BLACK, Cart.FOG)
        host.display[0] = sx; host.display[1] = bodyTop; host.display[2] = sw; host.display[3] = bodyH
        page = when {
            NesInstrumentView.samplePage(s, st) -> samples
            NesInstrumentView.wavePage(s, st) || NesInstrumentView.fdsWavePage(s, st) -> waves
            NesInstrumentView.modPage(s, st) -> modulation
            NesInstrumentView.s5bEnvPage(s, st) -> ssg
            ep == NesInstrumentView.EPSM_RHYTHM_PAGE -> rhythm
            else -> envelope
        }
        page.draw(p, sx + 5, bodyTop + 4, sw - 10, bodyH - 8, ins, row, focused, tick)
    }

    private fun tabsWidth(p: Px, words: Array<String>): Int {
        var width = 0
        for (i in 0 until pages) width += p.textWidth(words[i]) + 7
        return width
    }

    // ---- touch -------------------------------------------------------------------------------------------------

    fun down(id: Int, x: Int, y: Int, slotScroll: Int, slotCount: Int): Boolean {
        when {
            id < 0 -> return false
            id == CartSound.PREVIOUS || id == CartSound.NEXT -> NesInstrumentView.moveSlot(ctl, if (id == CartSound.NEXT) 1 else -1)
            id >= CartSound.SLOT && id < CartSound.SLOT + slotCount -> {
                // As the original Advanced face does it: the slot, the cursor on it, and the selection for entry.
                st.instrument = (slotScroll + id - CartSound.SLOT + 1).coerceIn(1, NesSystem.SLOTS)
                st.instField = 0
                NesInstrumentView.publish(ctl)
            }
            id == CartSound.NAME -> focus(Row.NAME)
            id >= PAGE && id < PAGE + MAX_PAGES -> NesInstrumentView.showEnvelope(ctl, id - PAGE)
            id >= ROW && id < ROW + ROWS.size -> beginRow(ROWS[id - ROW], x, y)
            else -> return page.down(id, x, y)
        }
        return true
    }

    private fun focus(row: Row) {
        val i = NesInstrumentView.rows(st, song).indexOf(row)
        if (i >= 0) st.instField = i
    }

    private fun beginRow(row: Row, x: Int, y: Int) {
        focus(row)
        // As on the classic pages, a touch on Add opens what it adds from.
        if (row == Row.ADD) { NesSampleMenu.open(session, st.instrument, st.dpcmKey); return }
        if (row == Row.PCM_ADD) { PcmSampleMenu.open(session, st.instrument, st.dpcmKey); return }
        val id = row.ordinal
        val list = if (more.shown(id)) more else rows
        if (!list.controlAt(id, x, y)) return
        val choice = list.valueAt(id, x)
        if (choice == CartRows.NONE) return
        if (kindOf[id] == CHIPS) { heard(apply(row, choice)); return }
        drag.begin(session, label(row), Target(row, st.instrument, NesSoundFace.panel(st).revision, st.envelope, list))
        heard(apply(row, choice))
    }

    fun move(x: Int, y: Int) {
        page.move(x, y)
        val t = drag.live(session) ?: return
        if (st.instrument != t.slot || st.envelope != t.page || NesSoundFace.panel(st).revision != t.revision) { drag.finish(session); return }
        val value = t.list.valueAt(t.row.ordinal, x)
        if (value != CartRows.NONE) heard(apply(t.row, value))
    }

    fun release() {
        page.release()
        drag.finish(session)
    }

    /** After a touch changed the sound: a held Listen hears it, as after the controller's own edits. */
    private fun heard(changed: Boolean) {
        if (changed && ctl.auditionHeld) NesInstrumentView.audition(ctl)
    }

    /** The undo label of a change to [row], worded as the controller's own edits are. */
    private fun label(row: Row): String {
        val name = NesInstrumentView.kind(song, st).label.lowercase()
        val key = NesSystem.noteName(st.dpcmKey)
        val env = if (NesInstrumentView.chip(song, st) == NesChip.EPSM) "SSG" else "5B"
        return when (row) {
            Row.LENGTH -> "Set $name length"
            Row.LOOP -> "Set $name loop"
            Row.RELEASE -> "Set $name release"
            Row.PITCH -> "Set $key pitch"
            Row.LEVEL -> "Set $key level"
            Row.SAMPLE_LEVEL -> "Set sample level"
            Row.PCM_PITCH -> "Set PCM $key pitch"
            Row.PATCH -> "Set VRC7 patch"
            Row.WAVE_SIZE -> "Set wave size"
            Row.WAVE_POSITION -> "Set wave position"
            Row.WAVE_REPEAT -> "Set wave repeat"
            Row.WAVE_LOOP -> "Set wave loop"
            Row.WAVE_RELEASE -> "Set wave release"
            Row.MOD_SPEED -> "Set mod speed"
            Row.MOD_DEPTH -> "Set mod depth"
            Row.MOD_DELAY -> "Set mod delay"
            Row.MOD_NUMER -> "Set auto-mod numerator"
            Row.MOD_DENOM -> "Set auto-mod denominator"
            Row.ENV_SHAPE -> "Set $env envelope shape"
            Row.ENV_OCTAVE -> "Set $env envelope octave"
            else -> "Edit sound"
        }
    }

    /** Sets [row] to [value] (a slider's value or a chip's choice), with the edit the buttons make; true when the song changed. */
    private fun apply(row: Row, value: Int): Boolean {
        val s = song
        val slot = st.instrument
        val kind = NesInstrumentView.kind(s, st)
        val chip = NesInstrumentView.chip(s, st)
        val key = st.dpcmKey
        val keyName = NesSystem.noteName(key)
        val fds = chip == NesChip.FDS
        val wave = st.wave
        val env = if (chip == NesChip.EPSM) "SSG" else "5B"
        return when (row) {
            Row.LISTEN -> { st.listenChannel = value.coerceIn(0, s.system.channels.size - 1); false }
            Row.SAW -> session.editNesInstrument(slot, "Set saw volume") { it.copy(sawVolume = Vrc6SawVolume.entries[value.coerceIn(0, 2)]) }
            Row.LENGTH -> session.editNesEnvelope(slot, kind, label(row)) { NesEnvelopes.withLength(kind, it, value, chip) }
            Row.LOOP -> session.editNesEnvelope(slot, kind, label(row)) { NesEnvelopes.withLoop(kind, it, value, chip) }
            // The slider's left end is "none"; anything above it is the step itself.
            Row.RELEASE -> session.editNesEnvelope(slot, kind, label(row)) { NesEnvelopes.withRelease(kind, it, if (value < maxOf(it.loop + 1, 1)) -1 else value) }
            Row.MODE -> session.editNesInstrument(slot, "Set pitch mode") { it.copy(pitchRelative = value == 1) }
            Row.PITCH -> session.editDpcmMapping(slot, key, label(row)) { it.copy(pitch = value.coerceIn(DpcmMapping.PITCH)) }
            Row.SAMPLE_LOOP -> session.editDpcmMapping(slot, key, "Set $keyName loop") { it.copy(loop = value == 1) }
            Row.LEVEL -> session.editDpcmMapping(slot, key, label(row)) { it.copy(dmcInitial = value.coerceIn(-1, DpcmSample.DMC_INITIAL.last)) }
            Row.SAMPLE_LEVEL -> session.editDpcmSample(st.dpcmSample, label(row)) { it.copy(dmcInitial = value.coerceIn(DpcmSample.DMC_INITIAL)) }
            Row.PCM_PITCH -> session.editPcmMapping(slot, key, label(row)) { it.copy(pitch = value.coerceIn(Pcm.PITCH)) }
            Row.PCM_LOOP -> session.editPcmMapping(slot, key, "Set PCM $keyName loop") { it.copy(loop = value == 1) }
            Row.PATCH -> session.editNesFm(slot, label(row)) { it.withPreset(value.coerceIn(0, Vrc7Presets.PRESETS.last)) }
            Row.SUSTAIN_RELEASE -> session.editVrc7Sustain("Set release sustain") { it.copy(release = value == 1) }
            Row.SUSTAIN_STOP -> session.editVrc7Sustain("Set stop sustain") { it.copy(stop = value == 1) }
            Row.WAVE_SIZE -> { val ram = N163Waves.ram(s); session.editNesWave(slot, label(row)) { N163Waves.withSize(it, value * 4, ram) } }
            Row.WAVE_POSITION -> { val ram = N163Waves.ram(s); session.editNesWave(slot, label(row)) { N163Waves.withPosition(it, value * 2, ram) } }
            Row.FDS_MASTER -> session.editNesFds(slot, "Set master volume") { it.copy(masterVolume = FdsMasterVolume.entries[value.coerceIn(0, 3)]) }
            Row.WAVE_REPEAT -> if (fds) session.editNesFds(slot, label(row)) { FdsEdits.withRepeat(it, wave.coerceIn(0, it.waves.size - 1), value) }
                else { val ram = N163Waves.ram(s); session.editNesWave(slot, label(row)) { N163Waves.withRepeat(it, wave.coerceIn(0, it.waves.size - 1), value, ram) } }
            Row.WAVE_LOOP -> if (fds) session.editNesFds(slot, label(row)) { FdsEdits.withLoop(it, value) }
                else { val ram = N163Waves.ram(s); session.editNesWave(slot, label(row)) { N163Waves.withLoop(it, value, ram) } }
            Row.WAVE_RELEASE -> if (fds) session.editNesFds(slot, label(row)) { FdsEdits.withRelease(it, if (value < maxOf(it.loop + 1, 1)) -1 else value) }
                else { val ram = N163Waves.ram(s); session.editNesWave(slot, label(row)) { N163Waves.withRelease(it, if (value < maxOf(it.loop + 1, 1)) -1 else value, ram) } }
            Row.MOD_SPEED -> session.editNesFds(slot, label(row)) { if (it.autoMod) it else it.copy(modSpeed = value) }
            Row.MOD_DEPTH -> session.editNesFds(slot, label(row)) { it.copy(modDepth = value) }
            Row.MOD_DELAY -> session.editNesFds(slot, label(row)) { it.copy(modDelay = value) }
            Row.MOD_AUTO -> session.editNesFds(slot, "Set auto-mod") { it.copy(autoMod = value == 1) }
            Row.MOD_NUMER -> session.editNesFds(slot, label(row)) { if (!it.autoMod) it else it.copy(autoModNumer = value) }
            Row.MOD_DENOM -> session.editNesFds(slot, label(row)) { if (!it.autoMod) it else it.copy(autoModDenom = value) }
            Row.ENV_SHAPE -> session.editNesS5b(slot, label(row)) { it.copy(shape = S5bShape.entries[value.coerceIn(0, S5bShape.entries.size - 1)]) }
            Row.ENV_AUTO -> session.editNesS5b(slot, "Set $env envelope period mode") { it.copy(autoPitch = value == 0) }
            Row.ENV_OCTAVE -> session.editNesS5b(slot, label(row)) { it.copy(octave = value) }
            else -> false
        }
    }
}
