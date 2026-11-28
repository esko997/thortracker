package org.thortracker.system.studio

import kotlin.math.abs
import kotlin.math.roundToInt
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.model.NumberText
import org.thortracker.model.Song
import org.thortracker.system.panel.PanelDrag
import org.thortracker.ui.Motion
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.Px

/**
 * The face of the Studio's sampler, FM, drum, wavetable and pluck patches, as [StudioModulePainter] shows them.
 *
 * Sound: the patch's display runs the full width. Its band carries the page tabs of a sampler (Play, Chop, Shape) or
 * a wavetable (Play, Draw), a caption, and the Presets button; under the band is the picture of the patch, which a
 * finger can play or drag as on the original. Under the display every control of the page stands as a tile, row by
 * row in the order Left and Right walk them: a dial for a continuous value, a row of chips for a choice, and a plain
 * value with a level line for a marker or a tool. The original shows these one at a time in a carousel when the pane
 * is small; here they are all on screen at every size, so the carousel's two arrows are gone.
 *
 * Advanced: the display moves to the left, with the focused setting's exact value, its automation byte and its bound
 * effect letter under the picture; every setting is a row on the right, a page at a time as on the original.
 *
 * Extra rows on a taller canvas go to the display first and then make the tiles and their dials larger.
 */
internal class StudioCartSoundModule(host: StudioCartSoundPainter) : StudioCartFace(host) {
    private companion object {
        val TABS = arrayOf("SOUND", "ADVANCED")
        val SHORT = arrayOf("SOUND", "ADV")
        const val MAX = 16
        const val T_NONE = 0
        const val T_DIAL = 1
        const val T_VALUE = 2
        const val T_SWITCH = 3
        val SOURCES = arrayOf("A", "B", "C", "D")
        val SAMPLER_PAGES = Array(3) { StudioModuleControls.pageNames[it].uppercase() }
        val WAVE_PAGES = Array(2) { StudioModuleControls.wavePages[it].uppercase() }
        val NO_WORDS = emptyArray<String>()

        /** A label too long for a narrow tile, and the shorter word that stands for it there. */
        fun shorter(s: String): String? = when (s) {
            "BRIGHTNESS" -> "BRIGHT"
            "HARMONIC RATIO" -> "RATIO"
            "FORWARD LOOP" -> "LOOP"
            "FORWARD" -> "FWD"
            "REVERSE" -> "REV"
            "DEFAULT REGION" -> "DEFAULT"
            else -> null
        }
    }

    /** A touch drag on one control of one sound, pinned at touch-down. */
    private class Pointer(
        val st: ViewState, val revision: Int, val slot: Int, val lane: Int, val page: Int, val key: Int,
        val x: Int, val y: Int, val initial: Int, val unitsPerPixel: Float, val dial: Boolean,
        val preview: Boolean, val tapEntry: Boolean, var moved: Boolean, var version: Long,
        val source: Int, val point: Int,
    )

    /** A finger painting on the wavetable's Draw grid: one stroke is one undo step. */
    private class Stroke(val state: ViewState, val slot: Int, val source: Int, val revision: Int, val x: Int, val y: Int, var point: Int, var value: Int, var version: Long) {
        var painting = false
    }

    private val scopes = StudioCartSoundScopes(host)
    private val drag = PanelDrag<Pointer>()
    private val stroke = PanelDrag<Stroke>()

    // ---- what the showing patch says, rebuilt only when something it depends on changes ------------------------

    private var mSong: Song? = null
    private var mSlot = -1
    private var mAdvanced = false
    private var mPages = -1
    private var mSlice = -1
    private var mZoom = -1
    private var mWave = -1
    private var mLane = -1
    private var mField = Int.MIN_VALUE
    private var mWidth = -1
    private var mHeight = -1
    private var mKind: StudioKind? = null

    private var fields = IntArray(0)
    private var count = 0
    private val key = IntArray(MAX) { -1 }
    private val tile = IntArray(MAX)
    private val span = IntArray(MAX)
    private val title = Array(MAX) { "" }
    private val label1 = Array(MAX) { "" }
    private val label2 = Array(MAX) { "" }
    private val valueText = Array(MAX) { "" }
    private val shown = Array(MAX) { "" }
    private val shown2 = Array(MAX) { "" }
    private val badgeOnLabel = BooleanArray(MAX)
    private val opens = BooleanArray(MAX)
    private val rowText = Array(MAX) { "" }
    private var detailLabel = ""
    private var detailValue = ""
    private val valueInt = IntArray(MAX)
    private val ranged = BooleanArray(MAX)
    private val centred = BooleanArray(MAX)
    private val position = IntArray(MAX)
    private val lit = IntArray(MAX)
    private val permille = IntArray(MAX)
    private val byteText = Array(MAX) { "" }
    private val letters = arrayOfNulls<String>(MAX)
    private val words = Array(MAX) { NO_WORDS }
    private val fitted = Array(MAX) { NO_WORDS }
    private val flash = LongArray(MAX) { Motion.OFF }
    private val values = IntArray(9)
    private var kindName = ""
    private val caption = Array(3) { "" }
    private var pcm: StudioPcm? = null
    private var hasSelection = false
    private var selectionStart = 0
    private var selectionEnd = 0
    private var spanText = ""
    private var horizon = 1000

    // geometry of the last frame
    private val tileX = IntArray(MAX)
    private val tileY = IntArray(MAX)
    private val tileW = IntArray(MAX)
    private val chipX = IntArray(MAX)
    private val chipPitch = IntArray(MAX)
    private var tileH = 30
    private var firstRow = 0
    private var shownRows = 0
    private var interactive = false

    override val tabs get() = TABS
    override val shortTabs get() = SHORT
    override var description = ""
        private set
    override val dragging get() = drag.target != null || stroke.target != null

    private fun facePage(p: StudioPatch) = if (p is WavetablePatch) st.wavetablePage else st.samplerPage

    private fun refresh(p: Px, patch: StudioPatch): Boolean {
        val s = song
        val advanced = StudioSoundView.panel(st).advanced
        val pages = st.samplerPage * 4 + st.wavetablePage
        val wave = st.waveSource * 64 + st.wavePoint
        if (s === mSong && st.instrument == mSlot && advanced == mAdvanced && pages == mPages && st.samplerSlice == mSlice &&
            st.samplerZoom == mZoom && wave == mWave && st.listenChannel == mLane && st.instField == mField && p.w == mWidth && p.h == mHeight) return false
        // A value that changed where everything else stayed put is what flashes.
        val same = mSong != null && st.instrument == mSlot && advanced == mAdvanced && pages == mPages && patch.kind == mKind
        mSong = s; mSlot = st.instrument; mAdvanced = advanced; mPages = pages; mSlice = st.samplerSlice
        mZoom = st.samplerZoom; mWave = wave; mLane = st.listenChannel; mField = st.instField; mWidth = p.w; mHeight = p.h
        mKind = patch.kind
        val studio = s.studio
        fields = StudioModuleControls.fields(patch, st)
        count = minOf(fields.size, MAX)
        kindName = patch.kind.faceName.uppercase()
        for (id in values.indices) values[id] = if (patch.kind.parameters.any { it.id == id }) patch.value(id) else 0
        for (i in 0 until count) {
            val k = fields[i]
            val text = StudioCartSoundWords.caps(StudioModuleControls.display(patch, st, studio, k))
            val range = StudioModuleControls.range(patch, st, studio, k)
            val n = StudioModuleControls.value(patch, st, studio, k)
            val had = key[i] == k
            if (same && had && (if (n != null) n != valueInt[i] else text != valueText[i])) flash[i] = host.flashNow()
            key[i] = k
            title[i] = if (k == StudioModuleControls.LIBRARY) "PRESETS" else StudioCartSoundWords.caps(StudioModuleControls.title(patch, k, advanced))
            valueText[i] = text
            valueInt[i] = n ?: 0
            ranged[i] = range != null && n != null && range.last > range.first
            centred[i] = range != null && range.first < 0 && range.last > 0
            val spec = if (k < 100) patch.kind.parameters.firstOrNull { it.id == k } else null
            val byte = spec?.nearestByte(patch.value(spec.id)) ?: -1
            val fraction = when {
                byte >= 0 -> byte / 255f
                range != null && n != null && range.last > range.first -> ((n - range.first).toFloat() / (range.last - range.first)).coerceIn(0f, 1f)
                else -> 0f
            }
            position[i] = (fraction * 100f).roundToInt().coerceIn(0, 100)
            var ticks = 0
            for (t in 0..10) if (t * 0.1f <= fraction + 0.001f) ticks++
            lit[i] = ticks
            permille[i] = if (range != null && n != null && range.last > range.first) ((n - range.first).toLong() * 1000 / (range.last - range.first)).toInt() else (fraction * 1000).toInt()
            byteText[i] = if (byte >= 0) "BYTE ${StudioCartSoundWords.HEX[byte]}" else ""
            letters[i] = if (k < 100) StudioAssignments.boundLetters(s, st.listenChannel, 0, patch.kind, k) else null
            words[i] = when {
                k == StudioModuleControls.SOURCE -> SOURCES
                spec != null && spec.discrete && spec.labels.isNotEmpty() -> Array(spec.labels.size) { StudioCartSoundWords.caps(spec.labels[it]) }
                else -> NO_WORDS
            }
            tile[i] = when {
                k == StudioModuleControls.PAGE || k == StudioModuleControls.LIBRARY -> T_NONE
                words[i].isNotEmpty() -> T_SWITCH
                k < 100 -> T_DIAL
                else -> T_VALUE
            }
            span[i] = when {
                tile[i] == T_NONE -> 0
                k == StudioModuleControls.SAMPLE || (tile[i] == T_SWITCH && words[i].size >= 3) -> 2
                else -> 1
            }
        }
        for (i in count until MAX) key[i] = -1

        val sampler = patch as? SamplerPatch
        val asset = sampler?.let { StudioModuleControls.pcm(studio, it) }
        pcm = asset
        val selected = sampler?.let { StudioModuleControls.selected(it, st) }
        hasSelection = selected != null
        selectionStart = selected?.start ?: 0
        selectionEnd = selected?.end ?: 0
        caption[0] = ""; caption[1] = ""; caption[2] = ""
        when (patch) {
            is SamplerPatch -> if (asset != null) when (if (advanced) 0 else st.samplerPage) {
                1 -> { caption[0] = "${patch.slices.size} REGIONS / ${st.samplerZoom}×"; caption[1] = "${patch.slices.size} / ${st.samplerZoom}×" }
                2 -> { caption[0] = "AMPLITUDE & FILTER CONTOUR"; caption[1] = "CONTOUR" }
                else -> {
                    val seconds = "${NumberText.fixed(asset.frames.toDouble() / maxOf(1, asset.sampleRate), 2)} S"
                    caption[0] = "${asset.sampleRate} HZ · ${if (asset.channels == 2) "STEREO" else "MONO"} · $seconds"
                    caption[1] = "${asset.sampleRate} HZ · $seconds"
                    caption[2] = seconds
                }
            }
            is FmPatch -> {
                val ratio = (100 * values[1] + values[0] / 2) / values[0]
                val text = "${ratio / 100}.${(ratio % 100).toString().padStart(2, '0')} : 1"
                val fb = if (values[3] > 0) " · FB ${values[3]}%" else ""
                caption[0] = "MODULATOR ($text) → CARRIER$fb"; caption[1] = "$text → CARRIER$fb"; caption[2] = text
            }
            is PercussionPatch -> {
                val model = StudioCartSoundWords.caps(patch.kind.parameters[0].display(values[0]))
                caption[0] = "$model · STRIKE PAD"; caption[1] = model
            }
            is WavetablePatch -> if (!advanced && st.wavetablePage == 1) {
                caption[0] = "EDITING ${SOURCES[st.waveSource]}  ${st.wavePoint + 1}/64  ${patch.waves.point(st.waveSource, st.wavePoint)}"
                caption[1] = "${SOURCES[st.waveSource]}  ${st.wavePoint + 1}/64"
            } else {
                caption[0] = "PLAYS ${StudioCartSoundWords.caps(patch.kind.parameters[0].display(values[0]))}"
                caption[1] = StudioCartSoundWords.caps(patch.kind.parameters[0].display(values[0]))
            }
            is PluckPatch -> {
                caption[0] = "TAP TO STRIKE"
                val ring = values[3]
                horizon = when { ring <= 250 -> 250; ring <= 1000 -> 1000; ring <= 4000 -> 4000; else -> 8000 }
                spanText = if (horizon == 250) "250 MS" else "${horizon / 1000} S"
            }
            else -> Unit
        }
        val active = st.instField - 2
        description = when {
            st.instField == StudioSoundView.MODE -> StudioCartSoundWords.MODE
            st.instField == StudioSoundView.NAME -> StudioCartSoundWords.NAME
            active !in 0 until count -> StudioCartSoundWords.NO_FIELD
            else -> StudioModuleControls.help(patch, key[active])
        }
        return true
    }

    override fun draw(p: Px, patch: StudioPatch, top: Int, bottom: Int) {
        if (patch is MonoPatch || patch is ModularPatch) return
        val refit = refresh(p, patch)
        interactive = !StudioSoundView.panel(st).advanced
        if (interactive) drawSound(p, patch, top, bottom, refit) else drawAdvanced(p, patch, top, bottom, refit)
    }

    private fun activeKey(): Int {
        val i = st.instField - 2
        return if (i in 0 until count) key[i] else -1
    }

    // ---- the display -------------------------------------------------------------------------------------------

    /** The display's frame and band; returns the first row under the band. */
    private fun display(p: Px, patch: StudioPatch, x: Int, y: Int, w: Int, h: Int, paged: Boolean): Int {
        val under = StudioCartSoundArt.display(p, x, y, w, h)
        val active = activeKey()
        val bw = p.textWidth("PRESETS") + 8
        val bx = x + w - 3 - bw
        StudioCartSoundArt.button(p, bx, y + 2, bw, "PRESETS", false, active == StudioModuleControls.LIBRARY, host.held, 12)
        targets.add(StudioCartSoundPainter.PRESETS, bx - 2, y, bw + 5, StudioCartSoundArt.BAND)
        var tx = x + 4
        val pages = when {
            !paged -> null
            patch is WavetablePatch -> WAVE_PAGES
            patch is SamplerPatch -> SAMPLER_PAGES
            else -> null
        }
        if (pages != null) {
            val current = facePage(patch)
            for (i in pages.indices) {
                val tw = StudioCartSoundArt.bandTab(p, tx, y, pages[i], i == current, i == current && active == StudioModuleControls.PAGE, host.held)
                targets.add(StudioCartSoundPainter.PAGE + i, tx - 1, y, tw + 2, StudioCartSoundArt.BAND + 1)
                tx += tw + 2
            }
        } else {
            p.text(kindName, tx + 2, y + 5, Cart.BONE)
            tx += p.textWidth(kindName) + 4
        }
        // The caption: the longest wording that fits between the tabs and the button.
        for (text in caption) {
            if (text.isEmpty()) continue
            if (tx + 8 + p.textWidth(text) <= bx - 6) { p.text(text, tx + 8, y + 5, Cart.FOG); break }
        }
        return under
    }

    /** The picture of [patch] in the given box; on the Sound face a finger can play and drag it. */
    private fun picture(p: Px, patch: StudioPatch, x: Int, y: Int, w: Int, h: Int) {
        if (w < 24 || h < 12) return
        scopes.box(x, y, w, h)
        val active = if (interactive) activeKey() else -1
        var whole = interactive
        when (patch) {
            is SamplerPatch -> {
                val asset = pcm
                val page = if (interactive) st.samplerPage else 0
                when {
                    asset == null -> scopes.message(p, if (w >= 150) "CHOOSE A RECORDING" else "NO RECORDING")
                    page == 2 -> scopes.contour(p, values[4], values[5], values[7], active == 4, active == 5)
                    page == 1 && hasSelection -> scopes.waveform(
                        p, asset, patch, st.samplerZoom,
                        when (active) { StudioModuleControls.MARK_OUT -> selectionEnd; StudioModuleControls.MARK_IN -> selectionStart; else -> (selectionStart + selectionEnd) / 2 },
                        selectionStart, selectionEnd, true, st.samplerSlice, true, active == StudioModuleControls.MARK_IN, active == StudioModuleControls.MARK_OUT,
                    )
                    else -> scopes.waveform(
                        p, asset, patch, if (page == 1) st.samplerZoom else 1, patch.start, patch.start, StudioModuleControls.end(patch, asset.frames),
                        page == 1, 0, false, active == StudioModuleControls.TRIM_IN, active == StudioModuleControls.TRIM_OUT,
                    )
                }
            }
            is FmPatch -> scopes.operators(p, values[0], values[1], values[2], values[3], active == 1, active == 2)
            is PercussionPatch -> scopes.drum(p, values[0], values[1], values[2], values[3], values[4], host.listening, active == 4)
            is PluckPatch -> scopes.tines(p, values[0], values[1], values[2], values[3], horizon, spanText, host.listening)
            is WavetablePatch -> if (interactive && st.wavetablePage == 1) {
                scopes.grid(p, patch, st.waveSource, st.wavePoint, active == StudioModuleControls.POINT || active == StudioModuleControls.HEIGHT)
                whole = false
                targets.add(StudioCartSoundPainter.SCOPE + 1, scopes.gridLeft, scopes.gridTop, (StudioWaves.POINTS - 1) * scopes.gridPitch + 1, scopes.gridHeight)
            } else {
                val lettersTop = scopes.blend(p, patch, values[0], values[1], values[2], active == 0)
                if (interactive) {
                    targets.add(StudioCartSoundPainter.SCOPE, x, y, w, h)
                    whole = false
                    targets.add(StudioCartSoundPainter.SCOPE + 2, x, lettersTop - 14, w, 14)
                    targets.add(StudioCartSoundPainter.SCOPE + 3, x, lettersTop, w, y + h - lettersTop)
                }
            }
            else -> Unit
        }
        if (whole) targets.add(StudioCartSoundPainter.SCOPE, x, y, w, h)
    }

    // ---- Sound face --------------------------------------------------------------------------------------------

    private fun rowsNeeded(cols: Int): Int {
        var row = 0
        var col = 0
        for (i in 0 until count) {
            if (span[i] == 0) continue
            if (col + span[i] > cols) { row++; col = 0 }
            col += span[i]
        }
        return row + 1
    }

    private fun drawSound(p: Px, patch: StudioPatch, top: Int, bottom: Int, refit: Boolean) {
        val x = 8
        val w = p.w - 16
        val h = bottom - top
        var cells = 0
        for (i in 0 until count) cells += span[i]
        val rows = if (cells <= 4) 1 else 2
        var cols = maxOf((cells + rows - 1) / rows, 3)
        while (rowsNeeded(cols) > rows && cols < 8) cols++
        tileH = (30 + (h - 153) / 5).coerceIn(30, 46)
        val bankY = bottom - rows * tileH
        val tw = w / cols
        var row = 0
        var col = 0
        for (i in 0 until count) {
            if (span[i] == 0) { tileW[i] = 0; continue }
            if (col + span[i] > cols) { row++; col = 0 }
            tileX[i] = x + col * tw
            tileY[i] = bankY + row * tileH
            tileW[i] = span[i] * tw
            col += span[i]
        }
        val dh = bankY - 3 - top
        val under = display(p, patch, x, top, w, dh, true)
        picture(p, patch, x + StudioCartSoundArt.INSET, under + 4, w - 2 * StudioCartSoundArt.INSET, top + dh - 5 - (under + 4))
        for (i in 0 until count) if (span[i] != 0) {
            if (refit) fit(p, i)
            drawTile(p, i)
        }
    }

    private fun knob(): Int = ((tileH - 12) / 2).coerceIn(7, 16)

    /** Where a dial tile's words begin, counted from the tile's left edge. */
    private fun dialText(): Int = 2 * StudioCartSoundArt.reach(knob()) + 5

    /** Fits tile [i]'s words to its width; done only when the words or the canvas changed. */
    private fun fit(p: Px, i: Int) {
        val w = tileW[i]
        label2[i] = ""
        when (tile[i]) {
            T_DIAL -> {
                val room = w - 2 - dialText()
                val name = title[i]
                val cut = name.lastIndexOf(' ')
                val brief = shorter(name)?.takeIf { p.textWidth(it) <= room }
                val splits = cut > 0 && p.textWidth(name.substring(0, cut)) <= room && p.textWidth(name.substring(cut + 1)) <= room
                // A long name takes two lines where the tile is tall enough for three; a short tile uses its short form.
                label1[i] = when {
                    p.textWidth(name) <= room -> name
                    brief != null && (tileH < 36 || !splits) -> brief
                    splits -> {
                        label2[i] = name.substring(cut + 1)
                        name.substring(0, cut)
                    }
                    else -> p.fit(name, room)
                }
                // The bound effect letter stands after the name when there is room, else after the value.
                val bound = letters[i]
                val cap = if (bound != null) p.capWidth(bound) + 3 else 0
                badgeOnLabel[i] = bound != null && p.textWidth(if (label2[i].isEmpty()) label1[i] else label2[i]) + cap <= room
                shown[i] = p.fit(valueText[i], room - if (badgeOnLabel[i]) 0 else cap)
            }
            T_VALUE -> {
                label1[i] = if (p.textWidth(title[i]) <= w - 8) title[i] else shorter(title[i])?.takeIf { p.textWidth(it) <= w - 8 } ?: p.fit(title[i], w - 8)
                // A value with its frame count goes on two lines when one cannot hold both.
                val room = w - 6
                val text = valueText[i]
                val last = text.lastIndexOf(" · ")
                if (p.textWidth(text) <= room || last < 0) { shown[i] = p.fit(text, room); shown2[i] = "" }
                else { shown[i] = p.fit(text.substring(0, last), room); shown2[i] = p.fit(text.substring(last + 3), room) }
                // A tile that only opens something says so with a pointer, where its words leave room for one.
                opens[i] = !ranged[i] && shown2[i].isEmpty() && p.textWidth(shown[i]) <= room - 14
            }
            T_SWITCH -> {
                label1[i] = p.fit(title[i], w - 8)
                val n = words[i].size
                val pitch = (w - 7) / n
                fitted[i] = Array(n) { c ->
                    val word = words[i][c]
                    if (p.textWidth(word) <= pitch - 5) word else shorter(word)?.takeIf { p.textWidth(it) <= pitch - 5 } ?: p.fit(word, pitch - 5)
                }
            }
        }
    }

    private fun drawTile(p: Px, i: Int) {
        val x = tileX[i]
        val y = tileY[i]
        val w = tileW[i]
        val h = tileH
        val focused = st.instField == i + 2
        val held = focused && host.held
        val flashing = host.flashing(flash[i])
        if (focused) p.rect(x, y, w - 1, h - 1, Cart.DUSK)
        val labelColour = if (focused) (if (held) Cart.WHITE else Cart.GOLD) else Cart.BONE
        val valueColour = if (flashing) Cart.WHITE else if (focused) Cart.BONE else Cart.FOG
        when (tile[i]) {
            T_DIAL -> {
                val r = knob()
                val cx = x + 1 + r + 5
                val cy = y + (h - 1 - (2 * r + 7)) / 2 + r + 5
                val pointer = if (flashing || held) Cart.WHITE else if (focused) Cart.GOLD else Cart.BONE
                StudioCartSoundArt.dial(p, cx, cy, r, position[i], lit[i], host.lane, pointer, focused, host.flashing(flash[i], 100))
                val tx = x + dialText()
                val two = label2[i].isNotEmpty()
                var ty = y + (h - 1 - (if (two) 27 else 18)) / 2 + 1
                p.text(label1[i], tx, ty, labelColour)
                if (two) { ty += 9; p.text(label2[i], tx, ty, labelColour) }
                val vy = ty + if (two) 9 else 11
                p.text(shown[i], tx, vy, valueColour)
                val bound = letters[i]
                if (bound != null) {
                    if (badgeOnLabel[i]) StudioCartSoundArt.badge(p, tx + p.textWidth(if (two) label2[i] else label1[i]) + 3 + p.capWidth(bound), ty - 1, bound, host.lane)
                    else StudioCartSoundArt.badge(p, tx + p.textWidth(shown[i]) + 3 + p.capWidth(bound), vy - 1, bound, host.lane)
                }
            }
            T_VALUE -> {
                val two = shown2[i].isNotEmpty()
                val gap = (h - 30) / 4
                val ly = y + gap + if (two && ranged[i]) 2 else 3
                val vy = ly + gap + if (two) 9 else 10
                p.text(label1[i], x + 4, ly, labelColour)
                p.text(shown[i], x + 4, vy, valueColour)
                if (two) p.text(shown2[i], x + 4, vy + 8 + gap, valueColour)
                if (ranged[i]) StudioCartSoundArt.bar(p, x + 4, y + h - (if (two) 3 else 6), w - 9, permille[i], centred[i], if (flashing) Cart.WHITE else host.lane)
                else if (opens[i]) p.text("►", x + w - 10, vy, if (focused) Cart.GOLD else Cart.SLATE)
            }
            T_SWITCH -> {
                p.text(label1[i], x + 4, y + 3, labelColour)
                val n = fitted[i].size
                val pitch = (w - 7) / n.coerceAtLeast(1)
                val cy = y + 13 + (h - 30) / 2
                chipX[i] = x + 3
                chipPitch[i] = pitch
                for (c in 0 until n) {
                    val on = c == valueInt[i]
                    p.chip(x + 3 + c * pitch, cy, pitch - 1, on, host.lane, flashing)
                    val word = fitted[i][c]
                    p.text(word, x + 3 + c * pitch + (pitch - 1 - p.textWidth(word)) / 2, cy + 3, if (on) Cart.INK else Cart.FOG)
                }
            }
        }
        if (focused) p.cursor(x, y, w - 1, h - 1, held)
        targets.add(StudioCartSoundPainter.CONTROL + i, x, y, w, h)
    }

    // ---- Advanced face -----------------------------------------------------------------------------------------

    private fun drawAdvanced(p: Px, patch: StudioPatch, top: Int, bottom: Int, refit: Boolean) {
        val h = bottom - top
        val rw = (p.w * 52 / 100).coerceIn(176, 300)
        val rx = p.w - 8 - rw
        val dw = rx - 5 - 8
        val under = display(p, patch, 8, top, dw, h, false)
        val ix = 8 + StudioCartSoundArt.INSET
        val iw = dw - 2 * StudioCartSoundArt.INSET
        // Under the picture: the focused setting in full.
        val detail = 42
        val active = st.instField - 2
        picture(p, patch, ix, under + 4, iw, bottom - 5 - detail - (under + 4))
        val dy = bottom - 3 - detail
        p.rect(ix - 3, dy, iw + 6, 1, Cart.SLATE)
        if (active in 0 until count) {
            val flashing = host.flashing(flash[active])
            if (refit) { detailLabel = p.fit(title[active], iw); detailValue = p.fit(valueText[active], iw) }
            p.text(detailLabel, ix, dy + 5, Cart.GOLD)
            p.text(detailValue, ix, dy + 15, if (flashing) Cart.WHITE else Cart.BONE)
            p.text(byteText[active], ix, dy + 25, Cart.FOG)
            val bound = letters[active]
            if (bound != null) StudioCartSoundArt.badge(p, ix + iw, dy + 24, bound, host.lane)
            if (ranged[active] || byteText[active].isNotEmpty()) StudioCartSoundArt.bar(p, ix, dy + 36, iw, permille[active], centred[active], if (flashing) Cart.WHITE else host.lane)
        } else {
            p.text(kindName, ix, dy + 5, Cart.FOG)
        }

        val rowH = (h / count.coerceAtLeast(1)).coerceIn(13, 18)
        val rows = minOf(count, maxOf(1, h / rowH))
        firstRow = (active.coerceAtLeast(0) / rows) * rows
        shownRows = minOf(rows, count - firstRow)
        val more = count > rows
        val lw = if (more) rw - 6 else rw
        // A value too long for its row is cut there and stands in full under the picture.
        if (refit) for (i in 0 until count) rowText[i] = p.fit(valueText[i], lw - 10 - p.textWidth(title[i]) - 12)
        for (n in 0 until shownRows) {
            val i = firstRow + n
            val y = top + n * rowH
            val focused = st.instField == i + 2
            val held = focused && host.held
            val ty = y + (rowH - 7) / 2
            if (focused) {
                p.rect(rx, y, lw, rowH, Cart.DUSK)
                p.text("►", rx + 2 + p.blink, ty, if (held) Cart.WHITE else Cart.GOLD)
            }
            p.text(title[i], rx + 10, ty, if (focused) (if (held) Cart.WHITE else Cart.GOLD) else Cart.BONE)
            p.textRight(rowText[i], rx + lw - 3, ty, if (host.flashing(flash[i])) Cart.WHITE else if (focused) Cart.BONE else Cart.FOG)
            targets.add(StudioCartSoundPainter.ROW + i, rx, y, lw, rowH)
        }
        if (more) {
            // Which page of the list is showing.
            val track = rows * rowH
            p.rect(rx + rw - 3, top, 2, track, Cart.DEEP)
            p.rect(rx + rw - 3, top + track * firstRow / count, 2, (track * shownRows / count).coerceAtLeast(4), Cart.FOG)
        }
    }

    // ---- touch: the same edits as StudioModulePainter ----------------------------------------------------------

    override fun down(id: Int, x: Int, y: Int, preview: Boolean): Boolean {
        val p = StudioSoundView.patch(song, st)
        if (p is MonoPatch || p is ModularPatch) return false
        val panel = StudioSoundView.panel(st)
        if (id == StudioCartSoundPainter.PRESETS) {
            val library = StudioModuleControls.fields(p, st).indexOf(StudioModuleControls.LIBRARY)
            if (library >= 0) StudioSoundView.selectField(ctl, library + 2)
            StudioModuleControls.activate(ctl, StudioModuleControls.LIBRARY)
            return true
        }
        if (id >= StudioCartSoundPainter.PAGE && id < StudioCartSoundPainter.PAGE + 3) {
            StudioModuleControls.selectPage(ctl, id - StudioCartSoundPainter.PAGE)
            return true
        }
        if (panel.advanced) {
            if (id < StudioCartSoundPainter.ROW || id >= StudioCartSoundPainter.ROW + count) return false
            StudioSoundView.selectField(ctl, id - StudioCartSoundPainter.ROW + 2)
            StudioSoundView.requestEntry(ctl)
            return true
        }
        if (id >= StudioCartSoundPainter.CONTROL && id < StudioCartSoundPainter.CONTROL + count) {
            val i = id - StudioCartSoundPainter.CONTROL
            val k = key[i]
            if (tile[i] == T_SWITCH) {
                StudioSoundView.selectField(ctl, i + 2)
                val choice = if (x < chipX[i]) -1 else (x - chipX[i]) / chipPitch[i].coerceAtLeast(1)
                if (choice in words[i].indices) StudioModuleControls.set(ctl, k, choice, preview)
                return true
            }
            // The first touch focuses a tile and can turn it; a tap on the focused tile opens its exact entry.
            val wasFocused = st.instField == i + 2
            StudioSoundView.selectField(ctl, i + 2)
            if (!begin(p, k, x, y, host.canvas(116f), preview, tapEntry = wasFocused, dial = true)) StudioModuleControls.activate(ctl, k)
            return true
        }
        return when (id) {
            StudioCartSoundPainter.SCOPE -> scopeDown(p, x, y, preview)
            StudioCartSoundPainter.SCOPE + 1 -> beginStroke(p, x, y)
            StudioCartSoundPainter.SCOPE + 2, StudioCartSoundPainter.SCOPE + 3 -> {
                if (p !is WavetablePatch) return false
                val ratio = ((x - scopes.railLeft).toFloat() / scopes.railWidth).coerceIn(0f, 1f)
                // On the rail the blend follows the finger; on the letters under it, it lands on a drawn wave.
                val n = if (id == StudioCartSoundPainter.SCOPE + 3) 100 * (ratio * 3).roundToInt() else (ratio * 300).roundToInt()
                StudioSoundView.selectField(ctl, StudioModuleControls.fields(p, st).indexOf(0) + 2)
                begin(p, 0, x, y, scopes.w.toFloat(), false, tapEntry = false, dial = false, units = 300f / scopes.railWidth, initial = n)
                StudioModuleControls.set(ctl, 0, n, false)
                drag.target?.version = session.documentVersion
                true
            }
            else -> false
        }
    }

    /** A touch on the display's picture: play it, or drag the part of it under the finger. */
    private fun scopeDown(p: StudioPatch, x: Int, y: Int, preview: Boolean): Boolean {
        val panel = StudioSoundView.panel(st)
        val centre = scopes.x + scopes.w / 2
        fun dragArtwork(k: Int, units: Float? = null): Boolean {
            val index = StudioModuleControls.fields(p, st).indexOf(k)
            if (index < 0) return false
            StudioSoundView.selectField(ctl, index + 2)
            return begin(p, k, x, y, scopes.w * 0.5f, preview, tapEntry = false, dial = false, units = units)
        }
        when (p) {
            is WavetablePatch -> { host.listenDown(); return true }
            is PluckPatch -> { host.listenDown(); return true }
            is FmPatch -> return dragArtwork(if (x < centre) 1 else 2)
            is PercussionPatch -> {
                if (x < scopes.x + scopes.w * 42 / 100) { host.listenDown(); return true }
                return dragArtwork(4)
            }
            is SamplerPatch -> {
                val a = StudioModuleControls.pcm(song.studio, p)
                if (a == null) { StudioModuleControls.activate(ctl, StudioModuleControls.SAMPLE); return true }
                if (st.samplerPage == 2) return dragArtwork(if (x < centre) 4 else 5)
                val region = if (st.samplerPage == 1) StudioModuleControls.selected(p, st) else null
                if (st.samplerPage == 0 || region != null) {
                    val x0 = scopes.frameX(region?.start ?: p.start)
                    val x1 = scopes.frameX(region?.end ?: StudioModuleControls.end(p, a.frames))
                    val nearStart = abs(x - x0) <= abs(x - x1)
                    if (minOf(abs(x - x0), abs(x - x1)) <= host.canvas(12f) && scopes.w > 0) {
                        val k = if (region != null) { if (nearStart) StudioModuleControls.MARK_IN else StudioModuleControls.MARK_OUT }
                            else if (nearStart) StudioModuleControls.TRIM_IN else StudioModuleControls.TRIM_OUT
                        return dragArtwork(k, (scopes.windowEnd - scopes.windowStart).coerceAtLeast(1).toFloat() / scopes.w)
                    }
                    if (st.samplerPage == 0) { host.listenDown(); return true }
                }
                // Chop: a touch inside a slice selects and plays it.
                val frame = scopes.windowStart + ((x - scopes.x).toFloat() / scopes.w).coerceIn(0f, 1f) * (scopes.windowEnd - scopes.windowStart)
                val s = p.slices.firstOrNull { frame >= it.start && frame < it.end }
                if (s != null) { panel.invalidate(); st.samplerSlice = s.id; host.listenDown() }
                else if (p.slices.isEmpty()) StudioModuleControls.activate(ctl, StudioModuleControls.CHOP)
                return true
            }
            else -> return false
        }
    }

    private fun begin(
        p: StudioPatch, k: Int, x: Int, y: Int, travel: Float, preview: Boolean,
        tapEntry: Boolean, dial: Boolean, units: Float? = null, initial: Int? = null,
    ): Boolean {
        val r = StudioModuleControls.range(p, st, song.studio, k) ?: return false
        val n = StudioModuleControls.value(p, st, song.studio, k) ?: return false
        val panel = StudioSoundView.panel(st)
        drag.begin(session, "Set ${StudioModuleControls.title(p, k, false)}", Pointer(
            st, panel.revision, st.instrument, st.listenChannel, facePage(p), k, x, y, initial ?: n,
            units ?: ((r.last - r.first) / maxOf(travel, 1f)), dial, preview, tapEntry, moved = false,
            version = session.documentVersion, source = st.waveSource, point = st.wavePoint,
        ))
        panel.cancelTouch = host.cancelPointer
        return true
    }

    private fun beginStroke(p: StudioPatch, x: Int, y: Int): Boolean {
        if (p !is WavetablePatch) return false
        val field = StudioModuleControls.fields(p, st).indexOf(StudioModuleControls.HEIGHT)
        if (field < 0) return false
        StudioSoundView.selectField(ctl, field + 2)
        st.wavePoint = scopes.pointAt(x)
        stroke.begin(session, "Draw wave ${SOURCES[st.waveSource]}", Stroke(
            st, st.instrument, st.waveSource, StudioSoundView.panel(st).revision, x, y, st.wavePoint, scopes.heightAt(y), session.documentVersion,
        ))
        StudioSoundView.panel(st).cancelTouch = host.cancelPointer
        return true
    }

    private fun paint(x: Int, y: Int) {
        val d = stroke.live(session) ?: return
        val panel = StudioSoundView.panel(st)
        if (st !== d.state || st.kind != ViewKind.INSTRUMENT || st.instrument != d.slot || st.waveSource != d.source ||
            st.wavePoint != d.point || st.wavetablePage != 1 || panel.advanced || panel.revision != d.revision ||
            session.documentVersion != d.version) { stroke.finish(session); return }
        val p = StudioSoundView.patch(song, st) as? WavetablePatch ?: run { stroke.finish(session); return }
        if (!d.painting) {
            val dx = x - d.x
            val dy = y - d.y
            val slop = host.canvas(4f)
            if (dx * dx + dy * dy < slop * slop) return
            d.painting = true
        }
        val point = scopes.pointAt(x)
        val height = scopes.heightAt(y)
        val waves = p.waves.withStroke(d.source, d.point, d.value, point, height)
        st.wavePoint = point
        d.point = point
        d.value = height
        if (waves !== p.waves && StudioInstruments.store(session, d.slot, p.copy(waves = waves), "Draw wave ${SOURCES[d.source]}")) d.version = session.documentVersion
    }

    override fun move(x: Int, y: Int) {
        if (stroke.target != null) { paint(x, y); return }
        val d = drag.live(session) ?: return
        val panel = StudioSoundView.panel(st)
        if (st !== d.st || st.kind != ViewKind.INSTRUMENT || st.instrument != d.slot || st.listenChannel != d.lane ||
            panel.revision != d.revision || d.version != session.documentVersion) { host.cancel(); return }
        val p = StudioSoundView.patch(song, st)
        if (p is MonoPatch || facePage(p) != d.page || StudioModuleControls.field(p, st) != d.key ||
            (d.key == StudioModuleControls.HEIGHT && (st.waveSource != d.source || st.wavePoint != d.point))) { host.cancel(); return }
        if (!d.moved) {
            val distance = if (d.dial) abs(x - d.x) + abs(y - d.y) else abs(x - d.x)
            if (distance < host.canvas(4f)) return
            d.moved = true
        }
        // A dial turns up with a finger moving right or up; everything else follows it sideways.
        val delta = if (d.dial) x - d.x + d.y - y else x - d.x
        StudioModuleControls.set(ctl, d.key, d.initial + (delta * d.unitsPerPixel).roundToInt(), d.preview)
        d.version = session.documentVersion
    }

    override fun up(x: Int, y: Int) {
        if (stroke.target != null) { paint(x, y); cancel(); host.release(); return }
        move(x, y)
        val d = drag.live(session)
        val tap = d != null && d.tapEntry && !d.moved && session.documentVersion == d.version &&
            d.st === st && d.slot == st.instrument && d.revision == StudioSoundView.panel(st).revision &&
            d.initial == StudioModuleControls.value(StudioSoundView.patch(song, st), st, song.studio, d.key)
        cancel()
        host.release()
        if (tap) StudioModuleControls.activate(ctl, d!!.key)
    }

    override fun cancel() {
        stroke.finish(session)
        drag.finish(session)
    }
}
