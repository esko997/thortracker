package org.thortracker.system.pokey

import org.thortracker.editor.EditorSession.Companion.hex2
import org.thortracker.model.Song
import org.thortracker.ui.cart.CartFont
import org.thortracker.ui.cart.Px

/**
 * The Sample page of the POKEY screen: the song's samples and the memory they share.
 *
 * At the top the sample memory is one bar from its first level to its last, each sample a block as wide as it is
 * long, in the order the samples are numbered: Left and Right move the cursor along it as they move along the
 * blocks. The part past the end of the memory is in the caution colour. Under it the samples are listed by number,
 * name and length, with the sounds that play each; the list follows the cursor. At the bottom are the cursor
 * sample's stored levels, with the loop point where the showing sound loops it and how long it lasts at the sound's
 * rate. The sample the showing sound plays is orange in all three, as its channel is on the Sound page.
 *
 * Everything is read from the song when its POKEY data changes; drawing allocates nothing.
 */
internal class PokeyCartSamples {
    private companion object {
        const val MAP_ROWS = 8
        const val ROW = 9
        const val WAVE = 160
    }

    private var seen: PokeySound? = null
    private var count = 0
    private var used = 0
    private var head = ""
    private var memory = ""
    private val number = Array(PokeySystem.MAX_SAMPLES) { "" }
    private val name = Array(PokeySystem.MAX_SAMPLES) { "" }
    private val size = Array(PokeySystem.MAX_SAMPLES) { "" }
    private val users = Array(PokeySystem.MAX_SAMPLES) { "" }
    private val start = IntArray(PokeySystem.MAX_SAMPLES)
    private val length = IntArray(PokeySystem.MAX_SAMPLES)

    private var waveOf: List<Int>? = null
    private val low = ByteArray(WAVE)
    private val high = ByteArray(WAVE)
    private var seconds = ""
    private var secondsOf: List<Int>? = null
    private var secondsRate = -1

    // geometry of the last frame
    var mapX = 0
        private set
    var mapY = 0
        private set
    var mapWidth = 0
        private set
    var listX = 0
        private set
    var listY = 0
        private set
    var listWidth = 0
        private set
    var listRows = 0
        private set
    var scroll = 0
        private set
    private val blockX = IntArray(PokeySystem.MAX_SAMPLES)
    private val blockWidth = IntArray(PokeySystem.MAX_SAMPLES)

    val mapHeight: Int get() = MAP_ROWS + 2
    val listHeight: Int get() = listRows * ROW

    fun hide() { mapWidth = 0; listRows = 0 }

    private fun read(song: Song) {
        val sound = song.pokey
        if (sound === seen) return
        seen = sound
        val samples = sound.samples
        count = minOf(samples.size, PokeySystem.MAX_SAMPLES)
        used = PokeySamples.used(samples)
        head = "SAMPLES $count/${PokeySystem.MAX_SAMPLES}"
        memory = "$used/${PokeySample.MEMORY}"
        var at = 0
        for (i in 0 until count) {
            val s = samples[i]
            number[i] = (i + 1).toString().padStart(2, '0')
            name[i] = s.name.uppercase().ifEmpty { "(UNNAMED)" }
            size[i] = s.levels.size.toString()
            users[i] = song.pokeySampleUsers(i).joinToString(" ") { hex2(it) }
            start[i] = at
            length[i] = s.levels.size + (s.levels.size and 1)
            at += length[i]
        }
    }

    /**
     * Draws the page for [ins] in the box at [x], [y] of [w] by [h]. [cursor] is the sample under the cursor;
     * [focused] when the controller is on the samples, [held] while Edit is held.
     */
    fun draw(p: Px, x: Int, y: Int, w: Int, h: Int, song: Song, ins: PokeyInstrument, cursor: Int, focused: Boolean, held: Boolean) {
        read(song)
        val g = PokeyCartGtia
        val over = used > PokeySample.MEMORY
        p.text(head, x, y + 1, g.QUIET)
        if (p.textWidth(head) + 8 + p.textWidth(memory) <= w) p.textRight(memory, x + w - 1, y + 1, if (over) g.CAUTION else g.QUIET)

        // The memory, every sample a block in it.
        val my = y + PokeyCartChannels.LINE + 1
        mapX = x; mapY = my; mapWidth = w
        p.rect(x, my, w, MAP_ROWS, g.WELL)
        val whole = maxOf(PokeySample.MEMORY, used)
        val end = (PokeySample.MEMORY.toLong() * w / whole).toInt()
        if (over) p.rect(x + end, my, w - end, MAP_ROWS, g.CAUTION_DIM)
        var next = 0
        for (i in 0 until count) {
            val x0 = maxOf(next, (start[i].toLong() * w / whole).toInt())
            val x1 = maxOf(x0 + 2, ((start[i] + length[i]).toLong() * w / whole).toInt()).coerceAtMost(w)
            blockX[i] = x0
            blockWidth[i] = (x1 - x0).coerceAtLeast(1)
            next = x1 + 1
            if (x0 >= w) { blockX[i] = w - 1; blockWidth[i] = 1; continue }
            val plays = i == ins.sample
            val past = start[i] + length[i] > PokeySample.MEMORY
            val colour = if (past) g.CAUTION else if (plays) g.c(g.VOICE_HUE, 11) else if (i == cursor) g.TEXT else g.QUIET
            p.rect(x + x0, my + 1, x1 - x0, MAP_ROWS - 2, colour)
        }
        if (cursor in 0 until count) {
            val grow = if (focused) p.blink else 0
            val colour = if (!focused) g.DIM else if (held) g.WHITE else g.GOLD
            p.corners(x + blockX[cursor] - 2 - grow, my - 2 - grow, blockWidth[cursor] + 4 + 2 * grow, MAP_ROWS + 4 + 2 * grow, colour)
        }

        // The cursor sample's levels take the bottom of the page; the list has the rows between.
        val listTop = my + MAP_ROWS + 4
        val waveRows = ((y + h - listTop) * 2 / 5).coerceIn(20, 64)
        val waveTop = y + h - waveRows
        val room = waveTop - PokeyCartChannels.LINE - 2 - listTop
        listRows = (room / ROW).coerceAtLeast(0)
        listX = x; listY = listTop; listWidth = w
        if (count == 0) {
            if (listRows > 0) p.text("NONE YET: USE ADD", x, listTop + 1, g.DIM)
            listRows = 0
        } else {
            scroll = scroll.coerceIn(maxOf(0, cursor - listRows + 1), cursor.coerceAtLeast(0))
            scroll = scroll.coerceIn(0, maxOf(0, count - listRows))
            for (i in scroll until minOf(count, scroll + listRows)) {
                val ry = listTop + (i - scroll) * ROW
                val on = i == cursor
                val plays = i == ins.sample
                // The sample the sound plays is an orange band, as its channel is; the cursor's row is in inverse video.
                if (plays) p.rect(x, ry, w, ROW, g.c(g.VOICE_HUE, if (on) 13 else 9)) else if (on) p.rect(x, ry, w, ROW, g.TEXT)
                val ink = if (plays) g.c(g.VOICE_HUE, 1) else if (on) g.FIELD else g.QUIET
                p.text(number[i], x + 2, ry + 1, ink)
                val right = x + w - 2
                val sizeLeft = right - p.textWidth(size[i])
                p.text(size[i], sizeLeft, ry + 1, ink)
                var nameRoom = sizeLeft - 6 - (x + 2 + 3 * CartFont.ADVANCE)
                if (users[i].isNotEmpty() && nameRoom - p.textWidth(users[i]) - 6 >= p.textWidth(name[i])) {
                    p.textRight(users[i], sizeLeft - 7, ry + 1, if (on || plays) ink else g.DIM)
                    nameRoom -= p.textWidth(users[i]) + 6
                }
                p.textPart(name[i], (nameRoom + 1) / CartFont.ADVANCE, x + 2 + 3 * CartFont.ADVANCE, ry + 1, ink)
            }
            if (focused && cursor in scroll until scroll + listRows) {
                val ry = listTop + (cursor - scroll) * ROW
                p.corners(x - 2 - p.blink, ry - 2 - p.blink, w + 4 + 2 * p.blink, ROW + 4 + 2 * p.blink, if (held) g.WHITE else g.GOLD)
            }
        }

        // The levels of the sample under the cursor.
        val sample = song.pokey.samples.getOrNull(cursor)
        val wy = waveTop
        p.rect(x, wy, w, waveRows, g.WELL)
        if (sample == null || sample.levels.isEmpty()) return
        val levels = sample.levels
        if (levels !== waveOf) {
            waveOf = levels
            val n = levels.size
            for (k in 0 until WAVE) {
                val a = (k.toLong() * n / WAVE).toInt().coerceIn(0, n - 1)
                val b = ((k + 1).toLong() * n / WAVE).toInt().coerceIn(a + 1, n)
                var lo = 15
                var hi = 0
                for (i in a until b) { val l = levels[i]; if (l < lo) lo = l; if (l > hi) hi = l }
                low[k] = lo.toByte(); high[k] = hi.toByte()
            }
        }
        if (levels !== secondsOf || ins.rate != secondsRate) {
            secondsOf = levels; secondsRate = ins.rate
            seconds = PokeySampleMenu.seconds(levels.size, ins.rate).uppercase()
        }
        val plays = cursor == ins.sample
        val line = if (plays) g.c(g.VOICE_HUE, 12) else g.QUIET
        val span = waveRows - 3
        for (i in 0 until w) {
            val k = (i.toLong() * WAVE / w).toInt()
            val top = wy + 1 + span - high[k] * span / 15
            val bottom = wy + 1 + span - low[k] * span / 15
            p.rect(x + i, top, 1, bottom - top + 1, line)
        }
        if (plays && ins.loop in levels.indices) {
            val lx = x + (ins.loop.toLong() * w / levels.size).toInt()
            p.rect(lx, wy, 1, waveRows, g.WHITE)
            val word = "LOOP"
            p.text(word, if (lx + 3 + p.textWidth(word) <= x + w) lx + 3 else lx - 2 - p.textWidth(word), wy + 2, g.WHITE)
        }
        p.textRight(seconds, x + w - 1, wy - PokeyCartChannels.LINE + 1, g.QUIET)
        p.textPart(name[cursor.coerceIn(0, count - 1)], (w - p.textWidth(seconds) - 8) / CartFont.ADVANCE, x, wy - PokeyCartChannels.LINE + 1, g.TEXT)
    }

    /** The sample whose block is under canvas column [x] of the memory bar, or the nearest. */
    fun sampleAtMap(x: Int): Int {
        var best = 0
        for (i in 0 until count) if (x - mapX >= blockX[i]) best = i
        return best
    }

    /** The sample listed on canvas row [y], or -1 below the last. */
    fun sampleAtList(y: Int): Int {
        if (listRows <= 0 || y < listY) return -1
        val i = scroll + (y - listY) / ROW
        return if (i < count && i < scroll + listRows) i else -1
    }
}
