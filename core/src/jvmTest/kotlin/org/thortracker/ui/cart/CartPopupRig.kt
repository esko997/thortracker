package org.thortracker.ui.cart

import org.thortracker.audio.Transport
import org.thortracker.audio.WavOptions
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.editor.Workspace
import org.thortracker.input.Keymap
import org.thortracker.model.InstalledTuningPack
import org.thortracker.model.Song
import org.thortracker.model.Tuning
import org.thortracker.model.TuningPack
import org.thortracker.model.TuningPackEntry
import org.thortracker.system.ExportFormat
import org.thortracker.system.gb.GbSystem
import org.thortracker.ui.AppMenus
import org.thortracker.ui.DrawnPopup
import org.thortracker.ui.Ink
import org.thortracker.ui.MenuHost
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.Popups
import org.thortracker.ui.RasterSurface
import org.thortracker.ui.Surface

/**
 * A Deck or Brick in miniature for the popup's tests: one busy Pattern pane over the whole window, the drawn popup over
 * it, and the real menus on a host that does nothing. [frame] draws what the host's loop draws, in its order.
 */
internal class CartPopupRig(
    val width: Int,
    val height: Int,
    palette: Palette,
    density: Float = 1f,
    paneZoom: PaneZoom = PaneZoom.NORMAL,
    song: Song = GbSystem.demo(),
    val surface: Surface = RasterSurface(width, height),
) {
    var now = 0L

    /** Frames the popup asked for through its hook, when [hooked]. */
    var requested = 0
    val session = EditorSession(song)
    val state = ViewState(kind = ViewKind.PATTERN).also { it.zoom = paneZoom }
    val panes = Workspace(listOf(state)).also { it.palette = palette }
    val pane = PaneView(session, state, density, surface, { now }, {}).also {
        it.palette = palette
        it.controllerFocused = true
    }
    val popup = DrawnPopup(Ink(density, surface)).also { it.palette = palette }
    val popups = Popups({ if (it == 0) popup else null }, { listOf(0) })
    val host = Host(pane)
    val menus = AppMenus(session, panes, Transport(session), popups, host)

    /** The Cartridge popup behind [popup]; only while a Cartridge palette is chosen. */
    val cart: CartPopup get() = requireNotNull(popup.cart()) { "not a Cartridge palette" }

    init {
        session.onMenuRequest = { build -> menus.open(build) }
        popup.cart()?.clock = CartClock { now }
    }

    /** The host has a way to be asked for frames, as one that draws on demand would. */
    fun hooked(): CartPopupRig {
        popup.requestFrame = { requested++ }
        return this
    }

    fun frame() {
        pane.draw(width, height)
        popup.draw(surface, width.toFloat(), height.toFloat())
    }

    /** The popup alone, as the host draws it after the pane. */
    fun popupFrame() = popup.draw(surface, width.toFloat(), height.toFloat())

    /** [count] frames a sixtieth of a second apart: enough of them and the popup knows it is drawn every frame. */
    fun run(count: Int = 4) = repeat(count) { now += 16; frame() }

    /** A minute later, long after every effect: the still picture. */
    fun settle() {
        now += 60_000L
        frame()
    }

    fun item(label: String): Int {
        val spec = requireNotNull(popups.top) { "no popup" }
        val index = spec.items.indexOfFirst { it.label == label }
        require(index >= 0) { "no row $label in ${spec.title}: ${spec.items.map { it.label }}" }
        return index + if (spec.text != null) 1 else 0
    }

    fun choose(label: String) = popups.choose(item(label))

    class Host(private val measured: PaneView? = null) : MenuHost {
        override fun zoomPane(index: Int) = measured
        override val modalDisplay = 0
        override var displayCount = 1
        override var keymap = Keymap.DEFAULT
        val messages = ArrayList<String>()
        var packs = listOf(InstalledTuningPack(TuningPack(id = "bundled-scales", name = "Scala archive selection",
            attribution = "Scales from the Scala scale archive, collected by Manuel Op de Coul and contributors. " +
                "Distributed with permission for use in music software; see huygens-fokker.org/scala for the full archive and its terms.",
            entries = listOf(
                TuningPackEntry("archive/carlos_alpha.scl", "Carlos Alpha", "Equal steps of a fifth",
                    "! carlos_alpha.scl\n!\nWendy Carlos' Alpha scale with perfect fifth divided in nine\n 18\n!\n 78.00000\n 156.00000\n 234.00000\n" +
                        " 312.00000\n 390.00000\n 468.00000\n 546.00000\n 624.00000\n 702.00000\n 780.00000\n 858.00000\n 936.00000\n" +
                        " 1014.00000\n 1092.00000\n 1170.00000\n 1248.00000\n 1326.00000\n 1404.00000\n",
                    "Wendy Carlos, described in Computer Music Journal 11(1), 1987."),
                TuningPackEntry("archive/pelog_slendro.scl", "Pelog and slendro, observed", "Gamelan", "Pelog\n 5\n!\n 120.0\n 270.0\n 540.0\n 670.0\n 2/1\n"),
            )), bundled = true))

        override fun refresh() {}
        override fun status(message: String) { messages += message }
        override fun error(message: String) { messages += message }
        override fun applyKeymap(next: Keymap, message: String?) { keymap = next }
        override fun resetInput() {}
        override fun editAction(action: Action) {}
        override fun switchFocus() {}
        override fun swap() {}
        override fun showSongDetails() {}
        override fun replace(song: Song) {}
        override fun openProject() {}
        override fun saveProject() {}
        override fun saveProjectAs() {}
        override fun export(song: Song, format: ExportFormat) {}
        override fun exportWav(song: Song, options: WavOptions) {}
        override fun showWavExport(): Boolean = false
        override fun recoverPrevious() {}
        override fun exportKeymap() {}
        override fun importKeymap() {}
        override fun loadTuningPacks(loaded: (List<InstalledTuningPack>) -> Unit) = loaded(packs)
        override fun importTuningPack(done: () -> Unit) {}
        override fun removeTuningPack(id: String, done: () -> Unit) {}
        override fun loadTuningFile(loaded: (Tuning) -> Unit) {}
        override fun loadFile(title: String, extensions: List<String>, maxBytes: Int, loaded: (String, String, ByteArray) -> Unit) {}
        override fun installRhythmRom(bytes: ByteArray): String? = null
        override fun extraMenuItems(): List<Pair<String, () -> Unit>> = listOf("Quit" to {})
        override fun diagnostics(): List<Pair<String, String>> = listOf("Device" to "Steam Deck", "Display" to "1280x800 px at density 1.0")
        override fun shareDiagnostics(text: String) {}
    }
}
