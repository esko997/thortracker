package org.thortracker.conversion

import org.thortracker.model.Song

/**
 * Musical cost of allocation. Count pitched cells once per stored pattern, including unused
 * patterns and hidden rows. OFF, inherited key-on and effect-only cells are reported separately.
 * Prefer a reachable, playing occurrence when offering a jump to the first lost note.
 */
internal class ConversionNotes(private val source: Song, lanes: List<ConversionLane>) {
    data class Loss(val pattern: Int, val channel: Int, val row: Int, val order: Int?)

    val counts = IntArray(source.system.channels.size)
    val occupied = BooleanArray(counts.size)
    private val kept = lanes.mapTo(mutableSetOf()) { it.source }
    val total: Int get() = counts.sum()
    val dropped: Int get() = counts.indices.sumOf { if (it in kept) 0 else counts[it] }
    val first: Loss?
    private val orderFor = mutableMapOf<Int, Int>()
    private val rank: Map<Int, Int>

    /** Use the first audible occurrence for each pattern, then parked orders, then hidden content. */
    fun firstAffected(issues: List<ConversionIssue>): Loss? {
        val cell = issues.asSequence().mapNotNull { it.cell }.minWithOrNull(compareBy(
            { if (it.row < source.patterns[it.pattern].length) rank[it.pattern] ?: Int.MAX_VALUE else Int.MAX_VALUE },
            { it.pattern }, { it.row }, { it.channel })) ?: return null
        return Loss(cell.pattern, cell.channel, cell.row,
            orderFor[cell.pattern]?.takeIf { cell.row < source.patterns[cell.pattern].length })
    }

    init {
        val live = source.orders.indices.filterNot { it in source.parkedOrders }
        for (order in live + source.orders.indices) orderFor.getOrPut(source.orders[order]) { order }
        rank = orderFor.keys.withIndex().associate { it.value to it.index }
        var reachable: Loss? = null
        var hidden: Loss? = null
        for (index in orderFor.keys + source.patterns.indices) {
            val pattern = source.patterns[index]
            val order = orderFor[index]
            for (row in pattern.tracks.first().indices) for (channel in counts.indices) {
                val cell = pattern.tracks[channel][row]
                if (!cell.isBlank) occupied[channel] = true
                if (cell.note < 0) continue
                counts[channel]++
                if (channel in kept) continue
                if (row < pattern.length && order != null) {
                    if (reachable == null) reachable = Loss(index, channel, row, order)
                } else if (hidden == null) hidden = Loss(index, channel, row, null)
            }
        }
        first = reachable ?: hidden
    }
}
