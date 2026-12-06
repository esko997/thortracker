package org.thortracker.ui

import org.junit.Assert.*
import org.junit.Test
import org.thortracker.audio.Transport
import org.thortracker.audio.WavOptions
import org.thortracker.editor.Action
import org.thortracker.editor.EditorSession
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.editor.Workspace
import org.thortracker.input.Keymap
import org.thortracker.input.Keys
import org.thortracker.model.InstalledTuningPack
import org.thortracker.model.ProjectCodec
import org.thortracker.model.Song
import org.thortracker.model.Tuning
import org.thortracker.system.ExportFormat
import org.thortracker.system.SoundSystems
import org.thortracker.system.gb.GbSystem

class ColourThemeTest {
    @Test fun storedIdsRoundTripAndUnknownOrMissingPreferencesUseTheDefault() {
        for (palette in Palette.all) assertSame(palette, Palette.fromId(palette.id))
        for (palette in Palette.all) assertSame(palette, Palette.fromId(palette.id, Palette.CARTRIDGE_BASIC))
        assertSame(Palette.CARTRIDGE, Palette.DEFAULT)
        assertTrue(Palette.CARTRIDGE_DARK.cartridge && !Palette.CARTRIDGE_DARK.basic && !Palette.CARTRIDGE_DARK.light)
        assertTrue(Palette.CARTRIDGE_LIGHT.cartridge && !Palette.CARTRIDGE_LIGHT.basic && Palette.CARTRIDGE_LIGHT.light)
        assertTrue(Palette.PAPER.light && !Palette.CARTRIDGE.light)
        assertSame(org.cartridgeui.CartTheme.DARK, Palette.CARTRIDGE_DARK.cartTheme)
        assertSame(org.cartridgeui.CartTheme.LIGHT, Palette.CARTRIDGE_LIGHT.cartTheme)
        assertSame(org.cartridgeui.CartTheme.CARTRIDGE, Palette.CARTRIDGE.cartTheme)
        assertSame(org.cartridgeui.CartTheme.CARTRIDGE, Palette.CARTRIDGE_BASIC.cartTheme)
        for (id in listOf(null, "", "unknown", "PAPER")) assertSame(Palette.CARTRIDGE, Palette.fromId(id))
        for (id in listOf(null, "unknown")) assertSame(Palette.CARTRIDGE_BASIC, Palette.fromId(id, Palette.CARTRIDGE_BASIC))
        assertSame(Palette.SLATE, Workspace(listOf(ViewState())).palette)
    }

    @Test fun sharedMenuWorksByControllerAndDirectChoiceWithoutChangingSongHistoryOrAnotherWorkspace() {
        val session = EditorSession(GbSystem.blank())
        session.setTitle("Keep this edit")
        val source = session.song
        val saved = ProjectCodec.encode(source)
        val version = session.documentVersion
        val undo = session.undoLabel
        val workspace = Workspace(listOf(ViewState(), ViewState(kind = ViewKind.HELP)))
        val other = Workspace(listOf(ViewState()))
        var refreshes = 0
        val host = Host { refreshes++ }
        val popups = Popups({ null }, { listOf(0, 1) })
        val menus = AppMenus(session, workspace, Transport(session), popups, host)
        menus.appMenu()
        val themeEntry = requireNotNull(popups.top).items.indexOfFirst { it.label == "Colour theme" }
        assertTrue(themeEntry >= 0)
        popups.choose(themeEntry)
        assertEquals("Slate", requireNotNull(popups.top).items[requireNotNull(popups.top).selected].label)
        popups.handleKey(Keys.DPAD_DOWN, true, 0)
        popups.handleKey(Keys.BUTTON_A, true, 0)
        assertSame(Palette.PAPER, workspace.palette)
        menus.colourTheme()
        popups.choose(requireNotNull(popups.top).items.indexOfFirst { it.label == "Contrast" })
        assertSame(Palette.CONTRAST, workspace.palette)
        assertEquals(2, refreshes)
        assertSame(Palette.SLATE, other.palette)
        assertSame(source, session.song)
        assertEquals(saved, ProjectCodec.encode(session.song))
        assertEquals(version, session.documentVersion)
        assertEquals(undo, session.undoLabel)
        session.undo()
        assertEquals(GbSystem.blank().title, session.song.title)
        session.redo()
        assertEquals("Keep this edit", session.song.title)
    }

    @Test fun existingPaintersAndPopupsRecolourInPlaceWithoutLeakingToAnotherPane() {
        val surface = RecordingSurface()
        val otherSurface = RecordingSurface()
        val other = PaneView(EditorSession(GbSystem.blank()), ViewState(), 1f, otherSurface, { 0L }, {})
        for (system in SoundSystems.ALL) {
            val session = EditorSession(system.blank())
            val pane = PaneView(session, ViewState(), 1f, surface, { 0L }, {})
            for (kind in listOf(ViewKind.PATTERN, ViewKind.INSTRUMENT, ViewKind.HELP).filter { it in system.views }) {
                pane.state = ViewState(kind = kind)
                for (palette in Palette.all) {
                    pane.palette = palette
                    surface.clear()
                    pane.draw(1024, 768)
                    assertEquals("${system.id} $kind ${palette.id}", palette.BG, surface.fills.first())
                    // A view ported to the Cartridge look draws its lettering as filled rectangles, not platform text.
                    assertTrue("${system.id} $kind ${palette.id}", surface.textColours.contains(palette.TEXT) ||
                        (palette.cartridge && surface.fills.contains(palette.TEXT)))
                }
            }
            assertSame(Palette.SLATE, other.palette)
        }
        other.draw(1024, 768)
        assertEquals(Palette.SLATE.BG, otherSurface.fills.first())
        val popup = DrawnPopup(Ink(1f, surface))
        val popups = Popups({ popup }, { listOf(0) })
        val spec = PopupSpec("Theme dialog", message = "Still open", items = listOf(PopupItem.dismiss()))
        popups.show(spec, 0)
        try {
            for (palette in Palette.all) {
                popup.palette = palette
                surface.clear()
                popup.draw(surface, 640f, 480f)
                assertTrue(surface.fills.contains(palette.BG))
                // The Cartridge popup, like a ported view, draws its lettering as filled rectangles.
                assertTrue(palette.id, surface.textColours.contains(palette.TEXT) || (palette.cartridge && surface.fills.contains(palette.TEXT)))
                assertSame(spec, popups.top)
            }
        } finally {
            Palette.CARTRIDGE.applyCartTheme()
        }
    }

    @Test fun changingThemeRecoloursCachedEffectReferenceTextWithoutChangingThePage() {
        val surface = RecordingSurface()
        val pane = PaneView(EditorSession(GbSystem.blank()), ViewState(kind = ViewKind.HELP, helpPage = 1), 1f, surface, { 0L }, {})
        var previous: Palette? = null
        for (palette in listOf(Palette.SLATE, Palette.PAPER, Palette.CONTRAST, Palette.SLATE)) {
            pane.palette = palette
            surface.clear()
            pane.draw(1024, 768)
            assertTrue(surface.textColours.contains(palette.TEXT))
            assertTrue(surface.textColours.contains(palette.DIM))
            previous?.let {
                assertFalse("Cached help text retains ${it.id} text on ${palette.id}", surface.textColours.contains(it.TEXT))
                assertFalse("Cached help text retains ${it.id} secondary text on ${palette.id}", surface.textColours.contains(it.DIM))
            }
            previous = palette
        }
    }

    private class RecordingSurface : Surface {
        val fills = mutableListOf<Int>()
        val textColours = mutableListOf<Int>()
        fun clear() { fills.clear(); textColours.clear() }
        override fun text(s: String, x: Float, top: Float, h: Float, color: Int, face: Face, bold: Boolean, size: Float, align: Align) { textColours += color }
        override fun textWidth(s: String, face: Face, bold: Boolean, size: Float) = s.length * size / 2
        override fun fillRect(l: Float, t: Float, r: Float, b: Float, color: Int) { fills += color }
        override fun fillRound(l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) { fills += color }
        override fun strokeRect(l: Float, t: Float, r: Float, b: Float, color: Int, width: Float, radius: Float) {}
        override fun line(x0: Float, y0: Float, x1: Float, y1: Float, color: Int, width: Float) {}
        override fun fillCircle(cx: Float, cy: Float, radius: Float, color: Int) {}
        override fun strokeCircle(cx: Float, cy: Float, radius: Float, color: Int, width: Float) {}
        override fun polyline(xs: FloatArray, ys: FloatArray, count: Int, color: Int, width: Float) {}
    }

    @Test fun cartridgeDarkAndLightUseSharedThemesWithoutLeakingIndigo() {
        val surface = RecordingSurface()
        val session = EditorSession(GbSystem.demo())
        val pane = PaneView(session, ViewState(kind = ViewKind.PATTERN), 1f, surface, { 0L }, {})
        pane.controllerFocused = true
        for (kind in listOf(ViewKind.PATTERN, ViewKind.SONG, ViewKind.KEYBOARD, ViewKind.SKETCH, ViewKind.INSTRUMENT, ViewKind.HELP)) {
            pane.state = ViewState(kind = kind)
            for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_DARK, Palette.CARTRIDGE_LIGHT)) {
                pane.palette = palette
                surface.clear()
                pane.draw(1024, 768)
                assertEquals("$kind ${palette.id} bg", palette.BG, surface.fills.first())
                assertTrue("$kind ${palette.id} bone text", surface.fills.contains(palette.TEXT))
                if (palette !== Palette.CARTRIDGE) {
                    assertFalse("$kind ${palette.id} leaked Cartridge indigo night", surface.fills.contains(Palette.CARTRIDGE.BG))
                }
            }
        }
        // Reset global theme to default Cartridge so subsequent tests start cleanly.
        Palette.CARTRIDGE.applyCartTheme()
    }

    @Test fun dualScreenToggleAppearsOnlyWhenAvailableAndFlipsState() {
        val session = EditorSession(GbSystem.blank())
        val workspace = Workspace(listOf(ViewState(), ViewState(kind = ViewKind.KEYBOARD)))
        var available = false
        var enabled = true
        var toggles = 0
        val host = Host(
            refreshed = {},
            dualAvailable = { available },
            dualEnabled = { enabled },
            onToggleDual = { toggles++; enabled = !enabled },
        )
        val popups = Popups({ null }, { listOf(0, 1) })
        val menus = AppMenus(session, workspace, Transport(session), popups, host)

        menus.appMenu()
        assertFalse("Hidden on single-screen hosts", requireNotNull(popups.top).items.any { it.label == "Dual screen" })
        popups.closeAll()

        available = true
        menus.appMenu()
        val idxOn = requireNotNull(popups.top).items.indexOfFirst { it.label == "Dual screen" }
        assertTrue(idxOn >= 0)
        assertEquals("On", requireNotNull(popups.top).items[idxOn].value)
        popups.choose(idxOn)
        assertEquals(1, toggles)
        assertFalse(enabled)

        menus.appMenu()
        val idxOff = requireNotNull(popups.top).items.indexOfFirst { it.label == "Dual screen" }
        assertTrue(idxOff >= 0)
        assertEquals("Off", requireNotNull(popups.top).items[idxOff].value)
        popups.choose(idxOff)
        assertEquals(2, toggles)
        assertTrue(enabled)
    }

    @Test fun rendersCartridgeThemeShots() {
        org.junit.Assume.assumeTrue("Set UI_SHOTS=1 to render theme shots", System.getenv("UI_SHOTS") == "1")
        val dir = java.io.File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots/themes").absoluteFile
        val session = EditorSession(GbSystem.demo())
        for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_DARK, Palette.CARTRIDGE_LIGHT)) {
            for ((name, kind) in listOf(
                "pattern" to ViewKind.PATTERN,
                "song" to ViewKind.SONG,
                "keyboard" to ViewKind.KEYBOARD,
                "sketch" to ViewKind.SKETCH,
                "instrument" to ViewKind.INSTRUMENT,
                "help" to ViewKind.HELP,
            )) {
                val surface = RasterSurface(1280, 800)
                val pane = PaneView(session, ViewState(kind = kind), 2f, surface, { 0L }, {})
                pane.palette = palette
                pane.controllerFocused = true
                pane.draw(1280, 800)
                println("theme-shot ${surface.writePng(java.io.File(dir, "${palette.id}-$name.png")).path}")
            }
            val surface = RasterSurface(1280, 800)
            val pane = PaneView(session, ViewState(kind = ViewKind.PATTERN), 2f, surface, { 0L }, {})
            pane.palette = palette
            pane.controllerFocused = true
            pane.draw(1280, 800)
            val popup = DrawnPopup(Ink(2f, surface)).also { it.palette = palette }
            val popups = Popups({ popup }, { listOf(0) })
            val host = Host(refreshed = {}, dualAvailable = { true }, dualEnabled = { true })
            AppMenus(session, Workspace(listOf(ViewState(), ViewState(kind = ViewKind.KEYBOARD))).also { it.palette = palette }, Transport(session), popups, host).appMenu()
            popup.draw(surface, 1280f, 800f)
            println("theme-shot ${surface.writePng(java.io.File(dir, "${palette.id}-menu.png")).path}")
        }
        Palette.CARTRIDGE.applyCartTheme()
    }

    private class Host(
        private val dualAvailable: () -> Boolean = { false },
        private val dualEnabled: () -> Boolean = { true },
        private val onToggleDual: () -> Unit = {},
        private val refreshed: () -> Unit = {},
    ) : MenuHost {
        override val modalDisplay = 0
        override val displayCount = 2
        override val dualScreenAvailable: Boolean get() = dualAvailable()
        override val dualScreenEnabled: Boolean get() = dualEnabled()
        override fun toggleDualScreen() = onToggleDual()
        override val keymap = Keymap.DEFAULT
        override fun refresh() = refreshed()
        private fun unexpected(): Nothing = throw AssertionError("Theme selection must not perform document or platform operations")
        override fun replace(song: Song) = unexpected()
        override fun export(song: Song, format: ExportFormat) = unexpected()
        override fun error(message: String) = unexpected()
        override fun status(message: String) = unexpected()
        override fun applyKeymap(next: Keymap, message: String?) = unexpected()
        override fun resetInput() = unexpected()
        override fun editAction(action: Action) = unexpected()
        override fun switchFocus() = unexpected()
        override fun swap() = unexpected()
        override fun showSongDetails() = unexpected()
        override fun openProject() = unexpected()
        override fun saveProject() = unexpected()
        override fun saveProjectAs() = unexpected()
        override fun exportWav(song: Song, options: WavOptions) = unexpected()
        override fun showWavExport(): Boolean = unexpected()
        override fun recoverPrevious() = unexpected()
        override fun exportKeymap() = unexpected()
        override fun importKeymap() = unexpected()
        override fun loadTuningPacks(loaded: (List<InstalledTuningPack>) -> Unit) = unexpected()
        override fun importTuningPack(done: () -> Unit) = unexpected()
        override fun removeTuningPack(id: String, done: () -> Unit) = unexpected()
        override fun loadTuningFile(loaded: (Tuning) -> Unit) = unexpected()
        override fun loadFile(title: String, extensions: List<String>, maxBytes: Int, loaded: (String, String, ByteArray) -> Unit) = unexpected()
        override fun installRhythmRom(bytes: ByteArray): String? = unexpected()
        override fun diagnostics(): List<Pair<String, String>> = unexpected()
        override fun shareDiagnostics(text: String) = unexpected()
    }
}
