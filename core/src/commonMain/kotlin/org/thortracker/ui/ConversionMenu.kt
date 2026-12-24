package org.thortracker.ui

import org.thortracker.audio.Transport
import org.thortracker.conversion.ConversionImpact
import org.thortracker.conversion.ConversionNotes
import org.thortracker.conversion.ConversionResult
import org.thortracker.conversion.SongConversion
import org.thortracker.editor.EditorSession
import org.thortracker.editor.ViewKind
import org.thortracker.editor.Workspace
import org.thortracker.model.Song
import org.thortracker.system.ExportFormat
import org.thortracker.system.SoundSystem

/** A preview owns one immutable source revision, including its A/B loops and report export. */
internal class ConversionMenu(
    private val session: EditorSession,
    private val panes: Workspace,
    private val transport: Transport,
    private val popups: Popups,
    private val host: MenuHost,
    private val confirmReplace: (() -> Unit) -> Unit,
) {
    private val source = session.song
    private val version = session.documentVersion

    private fun current(): Boolean {
        if (session.documentVersion == version && session.song === source) return true
        host.error("This conversion preview is stale. The working song changed. Preview it again.")
        return false
    }

    fun open(target: SoundSystem) {
        if (source.system.id == target.id) return host.status("Already using ${target.name}. Song unchanged.")
        popups.show(preview(target, emptySet()), host.modalDisplay)
    }

    private fun preview(target: SoundSystem, preferred: Set<Int>): PopupSpec {
        val result = SongConversion.preview(source, target, preferred)
        val notes = if (result.lanes.isEmpty()) null else ConversionNotes(source, result.lanes)
        val report by lazy { SongConversion.report(source, target, result) }
        val first = notes?.first
        val message = buildString {
            if (notes != null) {
                appendLine("${notes.dropped} of ${notes.total} stored notes dropped")
                if (first != null) {
                    val name = source.system.channels[first.channel].name
                    appendLine("$name · pattern ${first.pattern + 1}, row ${EditorSession.hex2(first.row)}")
                }
            }
            val counts = result.issues.groupingBy { it.impact }.eachCount()
            append("${counts[ConversionImpact.CHANGE] ?: 0} changes, ${counts[ConversionImpact.LOSS] ?: 0} losses")
            if (!result.canApply) append("\nApply blocked (${counts[ConversionImpact.BLOCKER] ?: 0})")
        }
        val items = buildList {
            if (notes != null && notes.occupied.count { it } > result.lanes.size) {
                add(PopupItem("Choose lanes to keep…") { if (current()) chooseLanes(target, notes, preferred, result) })
            }
            if (first?.order != null) add(PopupItem("Go to first dropped note") { if (current()) jump(first) })
            if (result.canApply && notes != null && notes.total > 0 && transport.audio != null) {
                add(PopupItem("Compare pattern A/B…") { if (current()) compare(requireNotNull(result.song)) })
            }
            if (result.issues.isNotEmpty()) add(PopupItem("Changes by cause…") { byCause(result, notes) })
            add(PopupItem("Read complete report") { conversionReport(report) })
            add(PopupItem("Save report as .txt…") {
                val carrier = target.blank().copy(title = "${source.title} conversion report".take(255))
                host.export(carrier, ExportFormat("txt", "conversion report") { report.encodeToByteArray() })
            })
            if (result.canApply) add(PopupItem("Apply conversion…", PopupItem.Tone.DANGER) {
                confirmReplace {
                    if (current()) {
                        val converted = requireNotNull(result.song)
                        val errors = target.errors(converted)
                        if (errors.isNotEmpty()) host.error(errors.joinToString("\n"))
                        else host.replace(converted)
                    }
                }
            })
            add(PopupItem("Cancel") { popups.closeAll() })
        }
        return PopupSpec("Convert to ${target.name}", message, items, selected = items.lastIndex)
    }

    private fun chooseLanes(target: SoundSystem, notes: ConversionNotes, preferred: Set<Int>, result: ConversionResult) {
        val chosen = preferred.toMutableSet()
        val limit = result.lanes.size
        val mapped = result.lanes.associate { it.source to it.target }
        fun page(): PopupSpec {
            val items = buildList {
                add(PopupItem("Update preview", PopupItem.Tone.PRIMARY) {
                    if (current()) {
                        val updated = preview(target, chosen.toSet())
                        popups.back()
                        // Keep Cancel selected even when a different set of actions is now available.
                        popups.replaceTop(updated, keepSelection = false)
                    }
                })
                add(PopupItem("Automatic assignment") {
                    chosen.clear()
                    popups.replaceTop(page())
                })
                for (ch in notes.occupied.indices) if (notes.occupied[ch]) {
                    val name = source.system.channels[ch].name
                    val value = when {
                        ch in chosen -> "Keep"
                        chosen.isNotEmpty() -> "Auto"
                        else -> mapped[ch]?.let { target.channels[it].name } ?: "Drop"
                    }
                    add(PopupItem("${ch + 1} · $name · ${notes.counts[ch]} notes", value = value) {
                        if (!chosen.remove(ch)) {
                            if (chosen.size == limit) {
                                host.error("Unselect a lane before choosing another.")
                                return@PopupItem
                            }
                            chosen.add(ch)
                        }
                        popups.replaceTop(page())
                    })
                }
                add(PopupItem.dismiss())
            }
            return PopupSpec("Keep ${chosen.size} of $limit lanes", "Choose priorities. Remaining lanes fill automatically.", items)
        }
        popups.show(page(), host.modalDisplay)
    }

    private fun jump(cell: ConversionNotes.Loss) {
        val order = cell.order ?: return
        val state = panes.focused
        state.switchKind(ViewKind.PATTERN)
        state.order = order
        state.channel = cell.channel
        state.row = cell.row
        state.field = 0
        state.mark = false
        state.scalePanel = false
        state.lockedSubject = -1
        state.collapsedChannels = state.collapsedChannels - cell.channel
        session.select(session.selection.copy(order = order, row = cell.row, channel = cell.channel,
            bank = source.system.channels[cell.channel].bank, context = ViewKind.PATTERN))
        host.refresh()
    }

    private fun byCause(result: ConversionResult, notes: ConversionNotes?) {
        val groups = result.issues.groupBy { it.cause to it.impact }
        val items = groups.entries.sortedByDescending { it.key.second.ordinal }.map { (key, issues) ->
            val (cause, impact) = key
            val first = notes?.firstAffected(issues)
            val at = first?.let { " · P${it.pattern + 1} R${EditorSession.hex2(it.row)}" }.orEmpty()
            PopupItem("${cause.label} · ${impact.name.lowercase()}", value = "${issues.size}$at") {
                conversionReport(issues.joinToString("\n") { "${it.location} · ${it.detail}" }, first)
            }
        }
        popups.show(PopupSpec("Changes by cause", items = items + PopupItem.dismiss()), host.modalDisplay)
    }

    private fun compare(converted: Song) {
        val (order, row) = panes.activePlace(session.selection)
        if (order !in source.orders.indices) return
        fun page(label: String): PopupSpec {
            fun play(song: Song, name: String) {
                if (current() && transport.comparePattern(song, order, row)) popups.replaceTop(page(name))
            }
            return PopupSpec("Pattern ${source.orders[order] + 1} · $label",
                "Switch at the current row. Back stops the loop and restores the original sound.",
                items = listOf(
                    PopupItem("A · Original") { play(source, "Original") },
                    PopupItem("B · Converted") { play(converted, "Converted") },
                    PopupItem("Stop") { transport.endComparison(); popups.replaceTop(page("Stopped")) },
                    PopupItem.dismiss(),
                ), onDismiss = transport::endComparison)
        }
        popups.show(page("Compare"), host.modalDisplay)
    }

    /** Small message pages work on both frontends; long individual lines are paginated too. */
    private fun conversionReport(report: String, first: ConversionNotes.Loss? = null) {
        val lines = report.lines().flatMap { line -> if (line.isEmpty()) listOf("") else line.chunked(72) }
        val pages = lines.chunked(12)
        fun show(page: Int, replace: Boolean) {
            val items = buildList {
                if (first?.order != null) add(PopupItem("Go to first affected cell") { if (current()) jump(first) })
                if (page > 0) add(PopupItem("Previous page") { show(page - 1, true) })
                if (page < pages.lastIndex) add(PopupItem("Next page") { show(page + 1, true) })
                add(PopupItem.dismiss())
            }
            val spec = PopupSpec("Conversion report ${page + 1}/${pages.size}",
                message = pages[page].joinToString("\n"), items = items)
            if (replace) popups.replaceTop(spec) else popups.show(spec, host.modalDisplay)
        }
        show(0, false)
    }
}
