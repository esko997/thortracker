package org.thortracker.system.ym2612

import kotlin.math.roundToInt
import org.thortracker.backend.YmPcmLowering
import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.editor.ViewKind
import org.thortracker.system.fm.FmCart
import org.thortracker.system.panel.PanelDrag
import org.thortracker.system.ym2612.YmInstrumentView.Kind
import org.thortracker.system.ym2612.YmInstrumentView.Page
import org.thortracker.system.ym2612.YmInstrumentView.Row
import org.thortracker.ui.Motion
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.CartFont
import org.thortracker.ui.cart.CartRows
import org.thortracker.ui.cart.Px

/**
 * A PCM kit on the Mega Drive screen ([YmCartSoundPainter]): the recordings the XGM2 driver mixes into the YM2612's
 * DAC in place of FM 6, drawn on the same console as an FM voice and in the same way as the wave an FM voice makes.
 *
 * A recording's picture is its own stored bytes ([YmCartTrace.of]): each column the least and the greatest of the
 * samples under it. It is worked out when the recording, or the room it has, changes, and kept; a frame only draws
 * the columns. While the key is heard a line crosses it for as long as the recording lasts.
 *
 * Sound face: the recording the shown key plays, over the kit's eight octaves of keys as a row of bricks, the mapped
 * ones lit and the shown one raised; a touch on a brick shows that key, as the Key control does. Under them the five
 * controls of [YmAuxSoundControls]. Advanced face: on the console the recording chosen in the song's list, over the
 * kit's mapped keys and that list side by side, each scrolled to keep its choice in view and each row a touch
 * target as on the classic page; at the right the kit's settings as a [CartRows] list, with the memory the song's
 * recordings share and the compiled bank's use under it.
 */
internal class YmCartPcm(host: YmCartSoundPainter) : YmCartPart(host) {
    internal companion object {
        const val CONTROLS = 5
        const val KEYS = 96

        private val CONTROL_LABEL = arrayOf("KEY", "RECORDING", "TUNE", "LEVEL", "LISTEN")
        private val CONTROL_SHORT = arrayOf("KEY", "RECORD", "TUNE", "LEVEL", "LISTEN")
        private val CONTROL_EDIT = arrayOf("Set Key", "Set Recording", "Set Tune", "Set Level", "Set Listen")
        private val CONTROL_SHARE = intArrayOf(185, 261, 169, 200)
        private val LANE_WORD = arrayOf("1", "2", "3")
        private const val LISTEN = 4

        private val ROWS = Row.entries.toTypedArray()
        private val ROW_LABEL = Array(ROWS.size) { ROWS[it].label.uppercase() }
        private val TAB_SHORT = arrayOf("PCM")
        private val NO_SAMPLES = arrayOf("NO SAMPLES YET: ADD IMPORTS ONE", "NO SAMPLES YET", "NONE YET")
        private val NO_CURSOR = arrayOf("—")
        private val NUMBER = Array(100) { if (it < 10) "0$it" else it.toString() }
        private val KEY_NAME = Array(KEYS) { YmSystem.noteName(it) }
        private val OCTAVE = Array(8) { "C$it" }
        private val PITCH = Array(YmPcm.PITCH.last - YmPcm.PITCH.first + 1) { val v = it + YmPcm.PITCH.first; if (v > 0) "+$v" else "$v" }

        private fun number(i: Int): String = if (i in NUMBER.indices) NUMBER[i] else i.toString()
    }

    /** A touch drag on one control of one kit, pinned at touch-down with the geometry it started on. */
    private class Target(
        val control: Int, val row: Row?, val slot: Int, val key: Int, val revision: Int, val generation: Long,
        val x: Int, val width: Int, val count: Int, val keyboard: Boolean, val original: YmInstrument, val heldTouch: Boolean, var expected: YmInstrument?,
    )

    private val rows = CartRows(pane)
    private val drag = PanelDrag<Target>()
    private val keyTrace = YmCartTrace()
    private val listTrace = YmCartTrace()

    override val dragging: Boolean get() = drag.target != null

    /** The settings list, for tests. */
    internal val settings: CartRows get() = rows

    /** How many times a recording's picture has been worked out, for tests: a settled frame works none out. */
    internal var traced = 0
        private set

    /** Rows of the kit's keys and of the song's samples on the last Advanced frame, and the first row shown of each. */
    internal var keyRows = 0
        private set
    internal var keyScroll = 0
        private set
    internal var sampleRows = 0
        private set
    internal var sampleScroll = 0
        private set

    // ---- what the showing kit says, rebuilt only when it changes -------------------------------------------------

    private var kit = defaultYmPcm(1)
    private var empty = false
    private var emptyKit: YmPcmInstrument? = null
    private var emptySlot = -1
    private var mKit: YmPcmInstrument? = null
    private var mEmpty = false
    private var mSlot = -1
    private var mSamples: List<YmPcmSample>? = null
    private var mKey = -1
    private var mCursor = -1
    private var mLane = -1
    private var mKeys = -1
    private var mPal = false
    private var mDescribed = Int.MIN_VALUE
    private var row = Row.SLOT
    private var samples: List<YmPcmSample> = emptyList()

    private val mapped = BooleanArray(KEYS)
    private var keyList = IntArray(0)
    private var keyCount = 0
    private var keySample = IntArray(0)
    private var keyPitch = IntArray(0)

    private val bandTitle = arrayOf("XGM2 PCM · MIXED INTO THE DAC IN PLACE OF FM 6", "XGM2 PCM · FM 6'S DAC", "XGM2 PCM")
    private val bandAside = Array(3) { "" }
    private val listenNote = Array(3) { "" }
    private var keyTitle = ""
    private val keyFacts = Array(3) { "" }
    private var keyData: YmPcmSample? = null
    private var shownMapped = false
    private var shownPitch = 0
    private var keyMs = 0L
    private var cursorTitle = ""
    private val cursorFacts = Array(3) { "" }
    private var cursorData: YmPcmSample? = null
    private var keysTitle = arrayOf("", "", "")
    private val samplesTitle = arrayOf("THE SONG'S SAMPLES", "SAMPLES", "")
    private var memoryText = arrayOf("", "", "")
    private var bankText = arrayOf("", "", "")
    private var memoryUsed = 0
    private var over = false
    private var sampleFacts = arrayOf<String>()
    private var sampleNames = arrayOf<String>()

    private val macroIndex = IntArray(CONTROLS)
    private val macroOn = BooleanArray(CONTROLS)
    private val macroValue = Array(CONTROLS) { "" }
    private val macroFitted = Array(CONTROLS) { "" }
    private val macroFittedFrom = arrayOfNulls<String>(CONTROLS)
    private val macroFittedRoom = IntArray(CONTROLS) { -1 }
    private val macroMax = IntArray(CONTROLS)
    private val macroFlash = LongArray(CONTROLS) { Motion.OFF }
    private val ctrlX = IntArray(CONTROLS)
    private val ctrlW = IntArray(CONTROLS)
    private var boardX = 0
    private var boardCell = 0

    private val value = Array(ROWS.size) { "" }
    private val full = Array(ROWS.size) { "" }
    private val tabLong = arrayOf("PCM KIT")
    private val tabs = arrayOf(tabLong, TAB_SHORT)
    private val tabUsed = BooleanArray(1)
    private var detailLabel = ""
    private var detailText = ""

    private var keyTraceOf: Any? = null
    private var keyTraceWidth = -1
    private var listTraceOf: Any? = null
    private var listTraceWidth = -1

    // ---- reading -----------------------------------------------------------------------------------------------

    override fun refresh(p: Px, actual: YmInstrument?, friendly: Boolean, page: Page, row: Row) {
        val pcm = actual as? YmPcmInstrument
        if (pcm == null && (emptyKit == null || emptySlot != st.instrument)) {
            emptyKit = defaultYmPcm(st.instrument)
            emptySlot = st.instrument
        }
        kit = pcm ?: emptyKit!!
        empty = pcm == null
        this.row = row
        samples = song.ym.pcmSamples
        val region = song.ym.pal
        var changed = false
        if (kit !== mKit || empty != mEmpty || st.instrument != mSlot || samples !== mSamples || st.dpcmKey != mKey || st.dpcmSample != mCursor ||
            host.listenChannel != mLane || host.keysVersion != mKeys || region != mPal) {
            val same = st.instrument == mSlot && mKit != null && empty == mEmpty && p.full
            read(same)
            mKit = kit; mEmpty = empty; mSlot = st.instrument; mSamples = samples; mKey = st.dpcmKey; mCursor = st.dpcmSample
            mLane = host.listenChannel; mKeys = host.keysVersion; mPal = region
            changed = true
        }
        val field = (if (friendly) 0 else 1000) + st.instField
        if (changed || field != mDescribed) {
            mDescribed = field
            describe(friendly)
        }
    }

    private fun read(flash: Boolean) {
        val key = st.dpcmKey.coerceIn(0, KEYS - 1)
        val keyName = KEY_NAME[key]
        val mapping = kit.pcm[key]
        val sample = mapping?.let { samples.getOrNull(it.sample) }

        // the kit's keys, in order
        val n = kit.pcm.size
        if (keyList.size < n) { keyList = IntArray(n); keySample = IntArray(n); keyPitch = IntArray(n) }
        mapped.fill(false)
        keyCount = 0
        for (k in kit.pcm.keys.sorted()) {
            val m = kit.pcm.getValue(k)
            keyList[keyCount] = k; keySample[keyCount] = m.sample; keyPitch[keyCount] = m.pitch
            keyCount++
            if (k in 0 until KEYS) mapped[k] = true
        }

        // What Listen plays, as the classic page says it beside the channel.
        listenNote[0] = "KEY $keyName; FM 6 IS SILENT WHILE PCM PLAYS"; listenNote[1] = "KEY $keyName"; listenNote[2] = ""

        // the recording the shown key plays
        keyData = sample
        shownMapped = mapping != null
        shownPitch = mapping?.pitch ?: 0
        when {
            mapping == null -> { keyTitle = "$keyName PLAYS NOTHING YET"; keyFacts[0] = ""; keyFacts[1] = ""; keyFacts[2] = ""; keyMs = 0 }
            sample == null -> { keyTitle = "$keyName · MISSING RECORDING ${mapping.sample + 1}"; keyFacts[0] = ""; keyFacts[1] = ""; keyFacts[2] = ""; keyMs = 0 }
            else -> {
                keyTitle = "$keyName · ${sample.name.uppercase()}"
                val seconds = YmPcm.seconds(sample, mapping.pitch).uppercase()
                val rate = YmPcm.rateText(YmPcm.playRate(sample.rate, mapping.pitch)).uppercase()
                keyFacts[0] = "${sample.data.size} BYTES · $seconds · $rate"; keyFacts[1] = "$seconds · $rate"; keyFacts[2] = seconds
                keyMs = (sample.data.size * 1000.0 / YmPcm.playRate(sample.rate, mapping.pitch)).toLong()
            }
        }
        when {
            empty -> { bandAside[0] = "EMPTY SLOT: SHAPING IT MAKES A KIT"; bandAside[1] = "EMPTY SLOT"; bandAside[2] = "EMPTY" }
            n == 0 -> { bandAside[0] = "NO KEYS MAPPED YET"; bandAside[1] = "NO KEYS YET"; bandAside[2] = "" }
            else -> { bandAside[0] = "$n KEY${if (n == 1) "" else "S"} MAPPED"; bandAside[1] = "$n KEY${if (n == 1) "" else "S"}"; bandAside[2] = "" }
        }

        // the song's samples and the one the list's cursor is on
        if (sampleNames.size != samples.size || changedSamples !== samples) {
            changedSamples = samples
            sampleNames = Array(samples.size) { samples[it].name.ifEmpty { "(UNNAMED)" }.uppercase() }
            sampleFacts = Array(samples.size) { YmPcm.seconds(samples[it]).uppercase().replace(" ", "") }
            fitted = Array(samples.size) { "" }; fittedFrom = arrayOfNulls(samples.size); fittedRoom = IntArray(samples.size) { -1 }
            keyFitted = Array(samples.size) { "" }; keyFittedFrom = arrayOfNulls(samples.size); keyFittedRoom = IntArray(samples.size) { -1 }
        }
        val cursor = samples.getOrNull(st.dpcmSample)
        cursorData = cursor
        if (cursor == null) {
            cursorTitle = ""
            cursorFacts[0] = ""; cursorFacts[1] = ""; cursorFacts[2] = ""
        } else {
            cursorTitle = "${number(st.dpcmSample + 1)} ${sampleNames[st.dpcmSample]}"
            val rate = YmPcm.rateText(cursor.rate.toDouble()).uppercase()
            cursorFacts[0] = "${cursor.data.size} B · ${YmPcm.seconds(cursor).uppercase()} · $rate"; cursorFacts[1] = "${cursor.data.size} B · $rate"; cursorFacts[2] = "${cursor.data.size} B"
        }
        keysTitle[0] = "KEYS OF KIT ${hex2(st.instrument)}"; keysTitle[1] = "KEYS"; keysTitle[2] = ""
        memoryUsed = YmPcm.stored(song.ym)
        val problem = YmPcmLowering.problem(song.ym)
        over = memoryUsed > YmPcm.MEMORY || problem != null
        val used = YmPcm.kb(memoryUsed).uppercase()
        memoryText[0] = "MEMORY $used OF ${YmPcm.kb(YmPcm.MEMORY).uppercase()}"; memoryText[1] = "$used OF ${YmPcm.MEMORY / 1024} KB"; memoryText[2] = used
        if (problem == null) {
            val bank = YmPcmLowering.compile(song.ym)
            bankText[0] = "BANK " + YmPcmLowering.usage(bank).uppercase(); bankText[1] = "BANK ${bank.variants.size} SOUNDS, ${YmPcm.kb(bank.bytes).uppercase()}"; bankText[2] = "BANK ${bank.variants.size} SOUNDS"
        } else {
            bankText[0] = "THE BANK IS OVER ITS LIMITS"; bankText[1] = "BANK OVER ITS LIMITS"; bankText[2] = "BANK FULL"
        }
        tabLong[0] = if (n == 0) "PCM KIT" else "PCM KIT · $n KEY${if (n == 1) "" else "S"}"
        tabUsed[0] = n > 0

        // the five controls, read as the classic face reads them
        for (i in 0 until CONTROLS) {
            val index = YmAuxSoundControls.value(song, st, i, kit)
            val on = YmAuxSoundControls.enabled(song, st, i)
            if (flash && (index != macroIndex[i] || on != macroOn[i])) macroFlash[i] = host.startFlash()
            macroIndex[i] = index
            macroOn[i] = on
            macroMax[i] = YmAuxSoundControls.maximum(song, st, i)
            macroValue[i] = when {
                i == 1 && !on -> "NONE YET"
                i == 2 && !on -> "—"
                i == 3 && index in 1..14 -> "−${(15 - index) * 2} DB"
                else -> YmAuxSoundControls.label(song, st, i).uppercase()
            }
        }

        // the Advanced rows
        val dash = "—"
        put(Row.PCM_LEVEL, if (empty) dash else kit.level.toString(), when {
            empty -> dash
            kit.level == 0 -> "0 · SILENT"
            kit.level == YmPcm.LEVEL_MAX -> "${kit.level} · AS RECORDED"
            else -> "${kit.level} · −${2 * (YmPcm.LEVEL_MAX - kit.level)} DB"
        })
        var place = 0
        for (i in 0 until keyCount) if (keyList[i] <= key) place++
        put(Row.PCM_KEY, keyName, keyName + when {
            n == 0 -> " · NO KEYS MAPPED YET"
            mapping == null -> " · NOT MAPPED ($n KEY${if (n == 1) " IS" else "S ARE"})"
            else -> " · KEY $place OF $n MAPPED"
        })
        put(Row.PCM_SAMPLE, when {
            mapping == null -> "NONE"
            sample == null -> "MISSING ${mapping.sample + 1}"
            else -> sample.name.uppercase()
        }, when {
            mapping == null -> "NONE"
            sample == null -> "MISSING PCM SAMPLE ${mapping.sample + 1}"
            else -> "${sample.name.uppercase()} (${sample.data.size} BYTES, ${YmPcm.seconds(sample).uppercase()})"
        })
        put(Row.PCM_PITCH, if (mapping == null) dash else "${PITCH[(mapping.pitch - YmPcm.PITCH.first).coerceIn(0, PITCH.size - 1)]} ST", when {
            mapping == null -> dash
            sample == null -> "${mapping.pitch} ST"
            else -> "${if (mapping.pitch > 0) "+" else ""}${mapping.pitch} ST · PLAYS ${YmPcm.seconds(sample, mapping.pitch).uppercase()} " +
                "(${YmPcm.rateText(YmPcm.playRate(sample.rate, mapping.pitch)).uppercase()} → ${YmPcm.rateText(YmPcm.fullRate(song.ym.pal)).uppercase()})"
        })
        put(Row.PCM_SPREAD, if (mapping == null) dash else "±1 OCTAVE", if (mapping == null) dash else "AN OCTAVE EITHER WAY, A SEMITONE A KEY")
        put(Row.PCM_SAMPLES, if (cursor == null) dash else "${number(st.dpcmSample + 1)} OF ${number(samples.size)}",
            if (cursor == null) "NONE YET" else "${cursorTitle} · ${cursorFacts[0]}")
        put(Row.PCM_NAME, if (cursor == null) dash else cursor.name, if (cursor == null) dash else cursor.name.ifEmpty { "(UNNAMED)" })
        put(Row.PCM_ADD, "A .WAV FILE", "IMPORT A .WAV FILE")
    }

    private var changedSamples: List<YmPcmSample>? = null

    private fun put(row: Row, short: String, long: String) {
        value[row.ordinal] = short
        full[row.ordinal] = long
    }

    private fun describe(friendly: Boolean) {
        val field = st.instField
        detailLabel = "PCM"
        detailText = if (empty) "EMPTY SLOT" else YmCurated.summary(kit).uppercase()
        if (field < 0) { description = YmCartWords.MODE; return }
        if (friendly) {
            description = if (field == 1) YmCartWords.NAME else YmCartWords.pcm((field - 2).coerceIn(0, CONTROLS - 1), samples.isNotEmpty(), kit.pcm.containsKey(st.dpcmKey))
            return
        }
        description = when (row) {
            Row.SLOT -> if (empty) YmCartWords.SLOT_EMPTY else YmCartWords.SLOT
            Row.NAME -> YmCartWords.NAME
            Row.LISTEN -> YmCartWords.LISTEN_PCM
            Row.TYPE -> YmCartWords.type(Kind.PCM, empty, host.editKeys)
            Row.PAGE -> YmCartWords.page(Kind.PCM)
            else -> YmCartWords.row(row, false, false, host.editKeys, host.editLr, host.clearKeys)
        }
        if (field >= 5) {
            detailLabel = ROW_LABEL[row.ordinal]
            detailText = full[row.ordinal]
        }
    }

    // ---- a recording's picture ---------------------------------------------------------------------------------

    /** The trace of [sample] in the box, the line a heard note has reached across it; flat where there is no recording. */
    private fun recording(p: Px, trace: YmCartTrace, sample: YmPcmSample?, x: Int, y: Int, w: Int, h: Int, sound: Boolean, playMs: Long) {
        if (w < 8 || h < 7) return
        p.rect(x, y, 1, h, YmCartConsole.RULE)
        p.rect(x + w - 1, y, 1, h, YmCartConsole.RULE)
        if (sample == null) {
            FmCart.dots(p, x, y + (h - 2) / 2, w, 1, YmCartConsole.RULE)
            return
        }
        // Worked out from the stored bytes when the recording or its room changes, never while a frame only draws.
        if (sound) {
            if (keyTraceOf !== sample.data || keyTraceWidth != w) { keyTraceOf = sample.data; keyTraceWidth = w; trace.of(sample.data, w); traced++ }
        } else if (listTraceOf !== sample.data || listTraceWidth != w) { listTraceOf = sample.data; listTraceWidth = w; trace.of(sample.data, w); traced++ }
        trace.draw(p, x, y, w, h, YmCartConsole.STEEL, YmCartConsole.SIGNAL, YmCartConsole.RULE)
        if (sound && playMs in 0 until keyMs) p.rect(x + (playMs * (w - 1) / keyMs).toInt(), y, 1, h, YmCartConsole.WHITE)
    }

    // ---- Sound face --------------------------------------------------------------------------------------------

    override fun drawSound(p: Px, playMs: Long) {
        host.follow(playMs, keyMs)
        val top = chrome.top
        val controlsY = chrome.bottom - YmCartSoundPainter.CONTROL_HEIGHT
        val x = 8
        val w = p.w - 16
        val h = controlsY - 3 - top
        val under = host.console(p, x, top, w, h)
        host.bandWords(p, x, top, w, bandTitle, bandAside)

        val x0 = x + 6
        val iw = w - 12
        val y0 = under + 3
        val ih = top + h - 4 - y0
        // what the shown key plays, in words
        p.text(keyTitle, x0, y0, if (keyData == null) YmCartConsole.QUIET else YmCartConsole.TEXT)
        val keyFactsWidth = factsWidth(p, keyFacts, iw - p.textWidth(keyTitle) - 10)
        if (keyFactsWidth > 0) FmCart.options(p, keyFacts, x0 + iw - keyFactsWidth, y0, keyFactsWidth, YmCartConsole.QUIET)

        // the kit's keys: eight octaves of bricks, mapped ones lit, the shown one raised
        val cell = (iw / KEYS).coerceAtLeast(1)
        val bw = KEYS * cell
        val bx = x0 + (iw - bw) / 2
        val by = y0 + ih - 17
        boardX = bx
        boardCell = cell
        val key = st.dpcmKey.coerceIn(0, KEYS - 1)
        val focus = st.instField == 2
        for (k in 0 until KEYS) {
            val kx = bx + k * cell
            val width = if (cell >= 3) cell - 1 else cell
            if (k == key) {
                p.rect(kx, by - 3, width, 11, if (focus) (if (host.held) YmCartConsole.WHITE else YmCartConsole.GOLD) else YmCartConsole.TEXT)
            } else if (mapped[k]) {
                p.rect(kx, by, width, 8, YmCartConsole.STEEL)
                p.rect(kx, by, width, 1, YmCartConsole.SIGNAL)
            } else p.rect(kx, by + 5, width, 3, YmCartConsole.RULE)
            // Each octave is lettered under its C.
            if (k % 12 == 0 && cell * 12 >= 14) p.text(OCTAVE[k / 12], kx, by + 10, YmCartConsole.QUIET)
        }
        targets.add(YmCartSoundPainter.KEYBOARD, bx, by - 5, bw, 22)

        recording(p, keyTrace, keyData, x0, y0 + 11, iw, by - 7 - (y0 + 11), true, playMs)

        var cx = x
        for (i in 0 until CONTROLS) {
            val cw = if (i < CONTROLS - 1) w * CONTROL_SHARE[i] / 1000 else x + w - cx
            drawControl(p, i, cx, controlsY, cw)
            cx += cw
        }
    }

    private fun drawControl(p: Px, i: Int, x: Int, y: Int, w: Int) {
        val focus = st.instField == i + 2
        val flash = host.flashing(p, macroFlash[i])
        val on = macroOn[i]
        val room = w - 13
        if (macroValue[i] != macroFittedFrom[i] || room != macroFittedRoom[i]) {
            macroFittedFrom[i] = macroValue[i]; macroFittedRoom[i] = room; macroFitted[i] = p.fit(macroValue[i], room)
        }
        controlHead(p, x, y, w, CONTROL_LABEL[i], CONTROL_SHORT[i], macroFitted[i], focus, on, flash)
        ctrlX[i] = x + 10
        ctrlW[i] = w - 14
        targets.add(YmCartSoundPainter.CONTROL + i, x, y, w, YmCartSoundPainter.CONTROL_HEIGHT)
        if (i == LISTEN) {
            val pitch = (w - 14) / 3
            ctrlW[i] = pitch
            for (k in 0..2) {
                val bx = x + 10 + k * pitch
                val chosen = macroIndex[i] == k
                p.chip(bx, y + 26, pitch - 1, chosen, host.lane, flash)
                p.text(LANE_WORD[k], bx + (pitch - 1 - 5) / 2, y + 29, if (chosen) Cart.INK else Cart.FOG)
            }
            return
        }
        if (on && macroIndex[i] >= 0 && macroMax[i] > 0) {
            p.slider(x + 10, y + 26, w - 14, 0, macroMax[i], macroIndex[i], if (flash) 1f - pane.motion.progress(macroFlash[i], YmCartSoundPainter.FLASH_MS) else 0f, host.lane)
        } else p.rect(x + 10, y + 31, w - 14, 2, Cart.DEEP)
    }

    // ---- Advanced face -----------------------------------------------------------------------------------------

    override fun drawAdvanced(p: Px, playMs: Long) {
        host.follow(playMs, keyMs)
        val w = p.w - 16
        val rw = (w * 44 / 100).coerceIn(140, 230)
        host.skeleton(p, if (empty) null else kit, Kind.PCM, rw, tabs, tabUsed, listenNote)
        val held = host.held
        val list = YmInstrumentView.rows(song, st)
        val x = host.pictureX
        val y = host.pictureY
        val pw = host.pictureWidth
        val ph = host.pictureHeight

        // the sample the list's cursor is on: its name, its size and its picture
        val nameColour = if (cursorData == null) YmCartConsole.QUIET else YmCartConsole.TEXT
        val factsRoom = pw - p.textWidth(cursorTitle) - 8
        if (factsRoom > 0) {
            val fw = factsWidth(p, cursorFacts, factsRoom)
            if (fw > 0) FmCart.options(p, cursorFacts, x + pw - fw, y, fw, YmCartConsole.QUIET)
        }
        if (cursorData == null) FmCart.options(p, if (samples.isEmpty()) NO_SAMPLES else NO_CURSOR, x, y, pw, nameColour) else p.text(cursorTitle, x, y, nameColour)
        val waveH = (ph * 30 / 100).coerceIn(15, 64)
        recording(p, listTrace, cursorData, x, y + 10, pw, waveH, false, -1L)

        // under it, side by side: the kit's mapped keys and the song's samples
        val ly = y + 10 + waveH + 4
        val lh = y + ph - ly
        val kw = (pw * 42 / 100).coerceAtLeast(62)
        val sx = x + kw + 4
        val sw = x + pw - sx
        p.rect(x + kw + 1, ly, 1, lh, YmCartConsole.RULE)
        FmCart.options(p, keysTitle, x, ly, kw, YmCartConsole.QUIET)
        FmCart.options(p, samplesTitle, sx, ly, sw, YmCartConsole.QUIET)
        val listTop = ly + 10
        val fit = ((y + ph - listTop) / 9).coerceAtLeast(1)
        keyRows = fit
        sampleRows = fit

        // keys
        var shown = -1
        for (i in 0 until keyCount) if (keyList[i] == st.dpcmKey) shown = i
        if (shown >= 0) keyScroll = keyScroll.coerceIn(maxOf(0, shown - fit + 1), shown)
        keyScroll = keyScroll.coerceIn(0, maxOf(0, keyCount - fit))
        val keyFocus = st.instField >= 5 && row in YmPcmPage.KEY_ROWS
        if (keyCount == 0) p.text(if (p.textWidth("NONE YET") <= kw) "NONE YET" else "NONE", x, listTop, YmCartConsole.QUIET)
        for (i in keyScroll until minOf(keyCount, keyScroll + fit)) {
            val ry = listTop + (i - keyScroll) * 9
            val on = i == shown
            if (on) p.rect(x - 1, ry - 1, kw + 1, 9, YmCartConsole.RULE)
            val k = keyList[i]
            p.text(if (k in 0 until KEYS) KEY_NAME[k] else "?", x, ry, if (on) YmCartConsole.TEXT else YmCartConsole.QUIET)
            val known = keySample[i] in samples.indices
            p.text(if (known) number(keySample[i] + 1) else "??", x + 22, ry, if (!known) YmCartConsole.ALERT else if (on) YmCartConsole.SIGNAL else YmCartConsole.QUIET)
            val pitch = PITCH[(keyPitch[i] - YmPcm.PITCH.first).coerceIn(0, PITCH.size - 1)]
            if (38 + p.textWidth(pitch) <= kw) p.textRight(pitch, x + kw - 1, ry, YmCartConsole.QUIET)
            // A wide list names the sample too, as the classic list does.
            val nameRoom = kw - 38 - 24
            if (known && nameRoom >= 8 * CartFont.ADVANCE) p.text(nameFit(p, keySample[i], nameRoom, keyFitted, keyFittedFrom, keyFittedRoom), x + 38, ry, YmCartConsole.QUIET)
            if (on && keyFocus) p.corners(x - 2 - p.blink, ry - 2 - p.blink, kw + 3 + 2 * p.blink, 11 + 2 * p.blink, if (held) YmCartConsole.WHITE else YmCartConsole.GOLD)
            targets.add(YmCartSoundPainter.KEY + i - keyScroll, x - 1, ry - 1, kw + 1, 9)
        }

        // samples
        val cursor = st.dpcmSample
        sampleScroll = sampleScroll.coerceIn(maxOf(0, cursor - fit + 1), cursor.coerceAtLeast(0))
        sampleScroll = sampleScroll.coerceIn(0, maxOf(0, samples.size - fit))
        val keyed = if (shown >= 0) keySample[shown] else -1
        val sampleFocus = st.instField >= 5 && row == Row.PCM_SAMPLES
        if (samples.isEmpty()) p.text(if (p.textWidth("NONE YET: USE ADD") <= sw) "NONE YET: USE ADD" else "NONE YET", sx, listTop, YmCartConsole.QUIET)
        for (i in sampleScroll until minOf(samples.size, sampleScroll + fit)) {
            val ry = listTop + (i - sampleScroll) * 9
            val on = i == cursor
            if (on) p.rect(sx - 1, ry - 1, sw + 1, 9, YmCartConsole.RULE)
            // The sample the shown key plays wears the key list's colour, so the two lists read across.
            p.text(number(i + 1), sx, ry, if (i == keyed) YmCartConsole.SIGNAL else YmCartConsole.QUIET)
            val facts = sampleFacts[i]
            // A sample's length stands beside its name only where a name of twelve letters still fits whole.
            val factsFit = 16 + 12 * CartFont.ADVANCE + p.textWidth(facts) + 6 <= sw
            val room = sw - 16 - if (factsFit) p.textWidth(facts) + 6 else 0
            p.text(nameFit(p, i, room, fitted, fittedFrom, fittedRoom), sx + 16, ry, if (on) YmCartConsole.TEXT else YmCartConsole.QUIET)
            if (factsFit) p.textRight(facts, sx + sw - 1, ry, YmCartConsole.QUIET)
            if (on && sampleFocus) p.corners(sx - 2 - p.blink, ry - 2 - p.blink, sw + 3 + 2 * p.blink, 11 + 2 * p.blink, if (held) YmCartConsole.WHITE else YmCartConsole.GOLD)
            targets.add(YmCartSoundPainter.SAMPLE + i - sampleScroll, sx - 1, ry - 1, sw + 1, 9)
        }

        // right column: the kit's settings, and under them the memory the samples share and the compiled bank
        val top = host.bodyTop
        val body = host.bodyBottom - top
        val memory = 21
        val line = ((body - memory - CartRows.PART) / 8).coerceIn(11, 16)
        rows.begin(st.instrument)
        for (i in 5 until list.size) addRow(list[i])
        rows.draw(p, targets, YmCartSoundPainter.ROW, host.columnX, top, rw, body - memory, if (st.instField >= 5) row.ordinal else -1, held, host.lane, line)
        val mx = host.columnX + 10
        val mw = rw - 13
        val my = host.bodyBottom - 19
        val alarm = if (over) Cart.ERROR else Cart.FOG
        val textWidth = FmCart.options(p, memoryText, mx, my, mw - 20, alarm)
        val barX = mx + textWidth + 6
        val barW = mx + mw - barX
        if (barW >= 12) {
            p.rect(barX, my + 2, barW, 3, Cart.DEEP)
            p.rect(barX, my + 2, (barW.toLong() * minOf(memoryUsed, YmPcm.MEMORY) / YmPcm.MEMORY).toInt().coerceAtLeast(if (memoryUsed > 0) 1 else 0), 3, if (over) Cart.ERROR else host.lane)
        }
        FmCart.options(p, bankText, mx, my + 10, mw, alarm)
        host.detail(p, detailLabel, detailText, false)
    }

    /** The width the first of [facts] that fits [room] takes, so it can be set against the right edge. */
    private fun factsWidth(p: Px, facts: Array<String>, room: Int): Int {
        for (i in facts.indices) {
            val text = facts[i]
            if (text.isNotEmpty() && p.textWidth(text) <= room) return p.textWidth(text)
        }
        return 0
    }

    // Names cut to their room, one set for each of the two lists: kept until a name or its room changes.
    private var fitted = arrayOf<String>()
    private var fittedFrom = arrayOf<String?>()
    private var fittedRoom = IntArray(0)
    private var keyFitted = arrayOf<String>()
    private var keyFittedFrom = arrayOf<String?>()
    private var keyFittedRoom = IntArray(0)

    /** Sample [i]'s name cut to [room], from the cache [shown], [from], [rooms]. */
    private fun nameFit(p: Px, i: Int, room: Int, shown: Array<String>, from: Array<String?>, rooms: IntArray): String {
        if (from[i] !== sampleNames[i] || rooms[i] != room) {
            from[i] = sampleNames[i]
            rooms[i] = room
            shown[i] = p.fit(sampleNames[i], room)
        }
        return shown[i]
    }

    /** Names one row of the list to [rows], with the control it has (if the slot holds a kit). */
    private fun addRow(r: Row) {
        val id = r.ordinal
        val label = ROW_LABEL[id]
        val text = value[id]
        val on = !empty
        when (r) {
            Row.PCM_LEVEL -> rows.slider(id, label, text, 0, YmPcm.LEVEL_MAX, kit.level, on, 3)
            Row.PCM_KEY -> rows.plain(id, label, text, flashes = false)
            Row.PCM_SAMPLE -> rows.plain(id, label, text, on && shownMapped)
            Row.PCM_PITCH -> rows.slider(id, label, text, YmPcm.PITCH.first, YmPcm.PITCH.last, shownPitch, on && shownMapped, 6)
            Row.PCM_SPREAD -> rows.plain(id, label, text, on && shownMapped)
            Row.PCM_SAMPLES -> rows.plain(id, label, text, cursorData != null, flashes = false)
            Row.PCM_NAME -> if (cursorData != null) rows.text(id, label, text, st.textPos) else rows.plain(id, label, text, enabled = false)
            else -> rows.plain(id, label, text)
        }
    }

    // ---- touch: the same targets and the same edits as YmAuxSoundPainter and YmInstrumentPainter -----------------

    override fun downSound(id: Int, x: Int, y: Int, blocked: Boolean): Boolean {
        val keyboard = id == YmCartSoundPainter.KEYBOARD
        if (!keyboard && (id < YmCartSoundPainter.CONTROL || id >= YmCartSoundPainter.CONTROL + CONTROLS)) return false
        // A held Edit that was already blocked takes the touch and changes nothing, as on the classic face.
        if (blocked) return true
        val i = if (keyboard) 0 else id - YmCartSoundPainter.CONTROL
        st.instField = i + 2
        if (!YmAuxSoundControls.enabled(song, st, i)) return true
        val max = YmAuxSoundControls.maximum(song, st, i)
        drag.begin(session, CONTROL_EDIT[i], Target(i, null, st.instrument, st.dpcmKey, st.ymPanel.revision, session.documentGeneration,
            if (keyboard) boardX else ctrlX[i], if (keyboard) boardCell else ctrlW[i], max, keyboard, YmAuxSoundControls.source(song, st), ctl.editHeld, song.ymInstrument(st.instrument)))
        host.ownTouch()
        setFrom(x)
        return true
    }

    private fun setFrom(x: Int) {
        val t = drag.live(session) ?: return
        val row = t.row
        if (row == null) {
            if (st.kind != ViewKind.INSTRUMENT || st.ymPanel.advanced || YmInstrumentView.kind(song, st) != Kind.PCM || st.instrument != t.slot ||
                st.ymPanel.revision != t.revision || session.documentGeneration != t.generation || song.ymInstrument(t.slot) !== t.expected ||
                (t.control != 0 && st.dpcmKey != t.key)) { host.cancel(); return }
            val choice = when {
                // A brick of the key map, a chip of the Listen channel, or the place along a slider.
                t.keyboard -> (if (x < t.x) 0 else (x - t.x) / t.width.coerceAtLeast(1)).coerceIn(0, t.count)
                t.control == LISTEN -> (if (x < t.x) 0 else (x - t.x) / t.width.coerceAtLeast(1)).coerceIn(0, t.count)
                else -> ((x - t.x - 2).toFloat() / (t.width - 5).coerceAtLeast(1) * t.count).roundToInt().coerceIn(0, t.count)
            }
            YmAuxSoundControls.set(ctl, t.control, choice, t.original, t.heldTouch)
            t.expected = song.ymInstrument(t.slot)
            return
        }
        if (!st.ymPanel.advanced || st.instrument != t.slot || st.ymPanel.revision != t.revision || st.dpcmKey != t.key) { host.cancel(); return }
        val at = rows.valueAt(row.ordinal, x)
        if (at == CartRows.NONE) return
        when (row) {
            Row.PCM_LEVEL -> heard(session.editYmPcm(t.slot, "Set PCM kit level") { it.copy(level = at.coerceIn(0, YmPcm.LEVEL_MAX)) })
            Row.PCM_PITCH -> heard(session.editYmPcmMapping(t.slot, t.key, "Set PCM ${YmSystem.noteName(t.key)} pitch") { it.copy(pitch = at.coerceIn(YmPcm.PITCH)) })
            else -> Unit
        }
    }

    /** After a touch changed the kit: a held Listen hears it, as after the controller's own edits. */
    private fun heard(changed: Boolean) {
        if (changed && ctl.auditionHeld) YmInstrumentView.audition(ctl)
    }

    override fun downAdvanced(id: Int, x: Int, y: Int): Boolean {
        when {
            // A mapped key shows it, and the sample list follows to the sample it plays.
            id >= YmCartSoundPainter.KEY && id < YmCartSoundPainter.KEY + 0x80 -> {
                val i = keyScroll + id - YmCartSoundPainter.KEY
                if (i !in 0 until keyCount) return true
                st.dpcmKey = keyList[i]
                host.focus(Row.PCM_KEY)
                song.ymPcmMapping(st.instrument, keyList[i])?.let { st.dpcmSample = it.sample }
            }
            id >= YmCartSoundPainter.SAMPLE && id < YmCartSoundPainter.SAMPLE + 0x80 -> {
                val i = sampleScroll + id - YmCartSoundPainter.SAMPLE
                if (i !in song.ym.pcmSamples.indices) return true
                st.dpcmSample = i
                host.focus(Row.PCM_SAMPLES)
            }
            id >= YmCartSoundPainter.ROW && id < YmCartSoundPainter.ROW + ROWS.size -> {
                val row = ROWS[id - YmCartSoundPainter.ROW]
                host.focus(row)
                if (row == Row.PCM_ADD) { YmPcmSampleMenu.open(session, st.instrument, st.dpcmKey); return true }
                if ((row != Row.PCM_LEVEL && row != Row.PCM_PITCH) || !rows.controlAt(row.ordinal, x, y)) return true
                val ins = song.ymInstrument(st.instrument) as? YmPcmInstrument ?: return true
                drag.begin(session, if (row == Row.PCM_LEVEL) "Set PCM kit level" else "Set PCM ${YmSystem.noteName(st.dpcmKey)} pitch",
                    Target(-1, row, st.instrument, st.dpcmKey, st.ymPanel.revision, session.documentGeneration, 0, 0, 0, false, ins, false, ins))
                setFrom(x)
            }
            else -> return false
        }
        return true
    }

    override fun move(x: Int, y: Int) = setFrom(x)

    override fun finish() {
        drag.finish(session)
    }
}
