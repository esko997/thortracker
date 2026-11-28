package org.thortracker.system.nes

import org.thortracker.model.NumberText
import org.thortracker.system.nes.NesInstrumentView.Row
import org.thortracker.ui.PaneView
import org.thortracker.ui.cart.CartFont
import org.thortracker.ui.cart.Px

/**
 * The sample deck of the NES sound editor on the display: the DPCM page of a 2A03 sound and, in MMC5 songs, its PCM
 * page. Both show the same three things the classic pages do:
 *
 * - on the left the keys the sound maps, each with its sample, its pitch and a loop mark, the shown key lit;
 * - on the right the song's samples with their sizes, and over them how much of the sample memory is used;
 * - under both the selected sample itself: for DPCM the level the delta decoder holds bit by bit, for PCM the bytes
 *   with the loop start marked, and how long it lasts.
 *
 * A tap on a key shows it and a tap on a sample selects it, as on the classic pages. The pictures are made from
 * the stored samples once, for a sample and a width, and kept; the lists' lettering is kept the same way.
 */
internal class NesCartSamples(v: PaneView, host: NesCartSoundPainter) : NesCartPage(v, host) {
    companion object {
        const val LINE = 9
        private const val MAX_COLUMNS = 720
        private const val MAX_ROWS = 96
        private val NUMBER = Array(100) { if (it < 10) "0$it" else it.toString() }
    }

    private val red = NesCartPpu.cartridge(NesChip.APU)
    private val cyan = NesCartPpu.cartridge(NesExpansion.MMC5, NesRules.MMC5_PCM)

    // the lists' lettering, rebuilt when the sound, the samples or the room changes
    private var listIns: NesInstrument? = null
    private var listSound: NesSound? = null
    private var listWidth = -1
    private var listPcm = false
    private var keyCount = 0
    private val keys = IntArray(MAX_ROWS)
    private val keySample = IntArray(MAX_ROWS)
    private val keyName = Array(MAX_ROWS) { "" }
    private val keyWord = Array(MAX_ROWS) { "" }
    private val keyTail = Array(MAX_ROWS) { "" }
    private var sampleCount = 0
    private val sampleWord = Array(MAX_ROWS) { "" }
    private val sampleSize = Array(MAX_ROWS) { "" }
    private var memory = ""
    private var used = 0
    private var total = 1

    // the selected sample's picture
    private val low = IntArray(MAX_COLUMNS)
    private val high = IntArray(MAX_COLUMNS)
    private var columns = 0
    private var pictured: Any? = null
    private var decoded: IntArray? = null
    private var decodedFrom: DpcmSample? = null
    private var length = ""
    private var lengthFor: Any? = null
    private var lengthPitch = -1

    // scrolling and the boxes of the last frame
    private var keyScroll = 0
    private var sampleScroll = 0
    private var keysTop = 0
    private var samplesTop = 0
    private var keyRows = 0
    private var sampleRows = 0

    private fun readLists(ins: NesInstrument, pcm: Boolean, keyWidth: Int, sampleWidth: Int) {
        val nes = song.nes
        keyCount = 0
        // A key's sample is named in the room its note and its tail (pitch, loop mark) leave.
        fun room(tail: String) = maxOf(0, (keyWidth - 4 - 4 * CartFont.ADVANCE - (tail.length + 1) * CartFont.ADVANCE) / CartFont.ADVANCE)
        if (pcm) for (k in ins.pcm.keys.sorted()) {
            if (keyCount == MAX_ROWS) break
            val m = ins.pcm.getValue(k)
            keys[keyCount] = k
            keySample[keyCount] = m.sample
            keyName[keyCount] = NesSystem.noteName(k)
            keyTail[keyCount] = NesCartWords.signed(m.pitch) + if (m.loop) "↻" else ""
            keyWord[keyCount] = (nes.pcmSamples.getOrNull(m.sample)?.name ?: "MISSING").uppercase().take(room(keyTail[keyCount]))
            keyCount++
        } else for (k in ins.dpcm.keys.sorted()) {
            if (keyCount == MAX_ROWS) break
            val m = ins.dpcm.getValue(k)
            keys[keyCount] = k
            keySample[keyCount] = m.sample
            keyName[keyCount] = NesSystem.noteName(k)
            keyTail[keyCount] = m.pitch.toString(16).uppercase() + if (m.loop) "↻" else ""
            keyWord[keyCount] = (nes.samples.getOrNull(m.sample)?.name ?: "MISSING").uppercase().take(room(keyTail[keyCount]))
            keyCount++
        }
        if (pcm) {
            sampleCount = minOf(nes.pcmSamples.size, MAX_ROWS)
            for (i in 0 until sampleCount) {
                val s = nes.pcmSamples[i]
                sampleSize[i] = pcmSeconds(s).uppercase().replace(" ", "")
                val room = maxOf(0, (sampleWidth - 3 * CartFont.ADVANCE - (sampleSize[i].length + 1) * CartFont.ADVANCE - 2) / CartFont.ADVANCE)
                sampleWord[i] = s.name.ifEmpty { "(unnamed)" }.uppercase().take(room)
            }
            used = Pcm.stored(nes)
            total = Pcm.MEMORY
            memory = "${Pcm.kb(used).removeSuffix(" KB")} OF ${Pcm.kb(total)}".uppercase()
        } else {
            sampleCount = minOf(nes.samples.size, MAX_ROWS)
            for (i in 0 until sampleCount) {
                val s = nes.samples[i]
                sampleSize[i] = "${s.data.size}B"
                val room = maxOf(0, (sampleWidth - 3 * CartFont.ADVANCE - (sampleSize[i].length + 1) * CartFont.ADVANCE - 2) / CartFont.ADVANCE)
                sampleWord[i] = s.name.ifEmpty { "(unnamed)" }.uppercase().take(room)
            }
            used = NesSampleMenu.stored(song)
            total = Dpcm.MEMORY
            memory = "${NesSampleMenu.kb(used).removeSuffix(" KB")} OF ${NesSampleMenu.kb(total)}".uppercase()
        }
    }

    override fun draw(p: Px, x: Int, y: Int, w: Int, h: Int, ins: NesInstrument, row: Row, focused: Boolean, tick: Int) {
        val pcm = NesInstrumentView.pcmPage(song, st)
        val cart = if (pcm) cyan else red
        val kw = (w * 46 / 100)
        val sx = x + kw + 4
        val sw = w - kw - 4
        if (ins !== listIns || song.nes !== listSound || w != listWidth || pcm != listPcm) {
            listIns = ins; listSound = song.nes; listWidth = w; listPcm = pcm
            readLists(ins, pcm, kw, sw)
        }
        val waveH = (h * 32 / 100).coerceIn(22, 96)
        val listTop = y + 14
        val listH = h - 14 - waveH - 4
        val visible = maxOf(1, listH / LINE)

        // the mapped keys
        p.text(if (pcm) "PCM KEYS" else "KEYS", x, y, NesCartPpu.QUIET)
        p.rect(x, y + 9, kw, 1, NesCartPpu.RULE)
        var shown = -1
        for (i in 0 until keyCount) if (keys[i] == st.dpcmKey) shown = i
        if (shown >= 0) keyScroll = keyScroll.coerceIn(maxOf(0, shown - visible + 1), shown)
        keyScroll = keyScroll.coerceIn(0, maxOf(0, keyCount - visible))
        val keyFocus = if (pcm) row == Row.PCM_KEY || row == Row.PCM_SAMPLE || row == Row.PCM_PITCH || row == Row.PCM_LOOP || row == Row.PCM_SPREAD
            else row == Row.KEY || row == Row.SAMPLE || row == Row.PITCH || row == Row.SAMPLE_LOOP || row == Row.LEVEL
        keysTop = listTop
        keyRows = minOf(visible, keyCount - keyScroll)
        if (keyCount == 0) {
            p.text("NO KEYS YET", x, listTop + 1, NesCartPpu.DIM)
            if (listH >= 2 * LINE) p.text("ADD, THEN MAP", x, listTop + 1 + LINE, NesCartPpu.DIM)
        }
        for (k in 0 until keyRows) {
            val i = keyScroll + k
            val ry = listTop + k * LINE
            val on = i == shown
            if (on) {
                p.rect(x, ry, kw, LINE, cart.deep)
                p.rect(x, ry, 2, LINE, cart.cap)
            }
            p.text(keyName[i], x + 4, ry + 1, if (on) NesCartPpu.WHITE else NesCartPpu.QUIET)
            p.text(keyWord[i], x + 4 + 4 * CartFont.ADVANCE, ry + 1, if (on) NesCartPpu.WHITE else NesCartPpu.DIM)
            p.textRight(keyTail[i], x + kw - 1, ry + 1, if (on) cart.glow else NesCartPpu.DIM)
        }
        if (shown >= keyScroll && shown < keyScroll + keyRows && keyFocus && focused) {
            val ry = listTop + (shown - keyScroll) * LINE
            p.corners(x - 1 - p.blink, ry - 1 - p.blink, kw + 2 + 2 * p.blink, LINE + 2 + 2 * p.blink, if (host.held) NesCartPpu.WHITE else NesCartPpu.GOLD)
        }
        if (keyRows > 0) hits.add(NesCartAdvanced.KEYS, x, listTop, kw, keyRows * LINE)

        // the song's samples, and the memory they share
        val over = used > total
        p.text(memory, sx, y, if (over) NesCartPpu.WARN else NesCartPpu.QUIET)
        p.rect(sx, y + 9, sw, 2, NesCartPpu.RULE)
        p.rect(sx, y + 9, (sw.toLong() * minOf(used, total) / total).toInt(), 2, if (over) NesCartPpu.WARN else cart.cap)
        val selected = st.dpcmSample
        sampleScroll = sampleScroll.coerceIn(maxOf(0, selected - visible + 1), selected.coerceAtLeast(0))
        sampleScroll = sampleScroll.coerceIn(0, maxOf(0, sampleCount - visible))
        samplesTop = listTop
        sampleRows = minOf(visible, sampleCount - sampleScroll)
        val keyed = if (shown >= 0) keySample[shown] else -1
        if (sampleCount == 0) {
            p.text("NONE YET", sx, listTop + 1, NesCartPpu.DIM)
            if (listH >= 2 * LINE) p.text("USE ADD", sx, listTop + 1 + LINE, NesCartPpu.DIM)
        }
        for (k in 0 until sampleRows) {
            val i = sampleScroll + k
            val ry = listTop + k * LINE
            val on = i == selected
            if (on) p.rect(sx, ry, sw, LINE, NesCartPpu.RULE)
            p.text(NUMBER[(i + 1) % 100], sx + 1, ry + 1, if (i == keyed) cart.cap else NesCartPpu.DIM)
            p.text(sampleWord[i], sx + 1 + 3 * CartFont.ADVANCE, ry + 1, if (on) NesCartPpu.WHITE else NesCartPpu.QUIET)
            p.textRight(sampleSize[i], sx + sw - 1, ry + 1, if (on) NesCartPpu.QUIET else NesCartPpu.DIM)
        }
        val sampleFocus = row == Row.SAMPLES || row == Row.PCM_SAMPLES || row == Row.SAMPLE_NAME || row == Row.PCM_NAME ||
            row == Row.SAMPLE_LEVEL || row == Row.PCM_LOOP_START
        if (selected >= sampleScroll && selected < sampleScroll + sampleRows && sampleFocus && focused) {
            val ry = listTop + (selected - sampleScroll) * LINE
            p.corners(sx - 1 - p.blink, ry - 1 - p.blink, sw + 2 + 2 * p.blink, LINE + 2 + 2 * p.blink, if (host.held) NesCartPpu.WHITE else NesCartPpu.GOLD)
        }
        if (sampleRows > 0) hits.add(NesCartAdvanced.SAMPLES, sx, listTop, sw, sampleRows * LINE)

        // the selected sample
        val wy = y + h - waveH
        p.rect(x, wy - 2, w, 1, NesCartPpu.RULE)
        if (pcm) pcmPicture(p, x, wy, w, waveH, cart) else dpcmPicture(p, x, wy, w, waveH, ins, cart)
    }

    /** The level the delta decoder holds through the selected DPCM sample, and how long it lasts at the shown key's rate. */
    private fun dpcmPicture(p: Px, x: Int, y: Int, w: Int, h: Int, ins: NesInstrument, cart: NesCartPpu.Cartridge) {
        val sample = song.nes.samples.getOrNull(st.dpcmSample) ?: return
        if (sample.data.isEmpty()) return
        if (sample !== decodedFrom) { decodedFrom = sample; decoded = Dpcm.decode(sample.data, sample.dmcInitial) }
        val levels = decoded ?: return
        val width = minOf(w, MAX_COLUMNS)
        if (pictured !== levels || columns != width) {
            pictured = levels
            columns = width
            for (k in 0 until width) {
                val a = (k.toLong() * levels.size / width).toInt()
                val b = maxOf(a + 1, ((k + 1).toLong() * levels.size / width).toInt())
                var lo = 127
                var hi = 0
                for (i in a until minOf(b, levels.size)) { val l = levels[i]; if (l < lo) lo = l; if (l > hi) hi = l }
                low[k] = lo; high[k] = hi
            }
        }
        val pitch = ins.dpcm[st.dpcmKey]?.pitch ?: DpcmMapping.PITCH.last
        if (lengthFor !== sample || lengthPitch != pitch) {
            lengthFor = sample
            lengthPitch = pitch
            length = "${NumberText.fixed(sample.data.size * 8.0 / Dpcm.RATES_HZ[pitch.coerceIn(0, 15)], 2)} S"
        }
        picture(p, x, y, w, h, width, 127, cart)
        label(p, x + w, y)
    }

    /** The selected PCM sample's bytes, its loop start, and its size. */
    private fun pcmPicture(p: Px, x: Int, y: Int, w: Int, h: Int, cart: NesCartPpu.Cartridge) {
        val sample = song.nes.pcmSamples.getOrNull(st.dpcmSample) ?: return
        val data = sample.data
        if (data.size == 0) return
        val width = minOf(w, MAX_COLUMNS)
        if (pictured !== data || columns != width) {
            pictured = data
            columns = width
            for (k in 0 until width) {
                val a = (k.toLong() * data.size / width).toInt()
                val b = maxOf(a + 1, ((k + 1).toLong() * data.size / width).toInt())
                // At most 64 reads a column: long samples are drawn from a stride of their bytes.
                val stride = maxOf(1, (b - a) / 64)
                var lo = 255
                var hi = 0
                var i = a
                while (i < minOf(b, data.size)) { val l = data[i]; if (l < lo) lo = l; if (l > hi) hi = l; i += stride }
                low[k] = lo; high[k] = hi
            }
        }
        if (lengthFor !== sample) {
            lengthFor = sample
            length = "${data.size} B · ${Pcm.rateText(sample.rate.toDouble()).uppercase()}"
        }
        picture(p, x, y, w, h, width, 255, cart)
        if (sample.loopStart > 0) p.rect(x + (sample.loopStart.toLong() * width / data.size).toInt(), y, 1, h, NesCartPpu.WHITE)
        label(p, x + w, y)
    }

    /** How long the sample is, on a patch of background at the picture's top right so the wave does not run through it. */
    private fun label(p: Px, right: Int, y: Int) {
        val tw = p.textWidth(length)
        p.rect(right - tw - 3, y, tw + 3, 9, NesCartPpu.BLACK)
        p.textRight(length, right, y, NesCartPpu.QUIET)
    }

    private fun picture(p: Px, x: Int, y: Int, w: Int, h: Int, width: Int, top: Int, cart: NesCartPpu.Cartridge) {
        val floor = y + h - 1
        p.rect(x, y + h / 2, w, 1, cart.deep)
        for (k in 0 until width) {
            val t = floor - high[k] * (h - 1) / top
            val b = floor - low[k] * (h - 1) / top
            p.rect(x + k, t, 1, b - t + 1, cart.cap)
        }
    }

    // ---- touch: a mapped key shows it, a sample selects it, as on the classic pages ----------------------------

    override fun down(id: Int, x: Int, y: Int): Boolean {
        val pcm = NesInstrumentView.pcmPage(song, st)
        when (id) {
            NesCartAdvanced.KEYS -> {
                val i = keyScroll + (y - keysTop) / LINE
                if (i !in 0 until keyCount) return true
                st.dpcmKey = keys[i]
                focus(if (pcm) Row.PCM_KEY else Row.KEY)
                val sample = if (pcm) song.pcmMapping(st.instrument, keys[i])?.sample else song.dpcmMapping(st.instrument, keys[i])?.sample
                if (sample != null) st.dpcmSample = sample
            }
            NesCartAdvanced.SAMPLES -> {
                val i = sampleScroll + (y - samplesTop) / LINE
                val count = if (pcm) song.nes.pcmSamples.size else song.nes.samples.size
                if (i !in 0 until count) return true
                st.dpcmSample = i
                focus(if (pcm) Row.PCM_SAMPLES else Row.SAMPLES)
            }
            else -> return false
        }
        return true
    }
}
