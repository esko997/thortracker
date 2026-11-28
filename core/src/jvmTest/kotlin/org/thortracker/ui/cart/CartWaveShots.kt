package org.thortracker.ui.cart

import org.junit.Assert.assertTrue
import org.thortracker.editor.EditorSession
import org.thortracker.editor.PaneZoom
import org.thortracker.editor.ViewKind
import org.thortracker.editor.ViewState
import org.thortracker.model.Song
import org.thortracker.ui.Palette
import org.thortracker.ui.PaneView
import org.thortracker.ui.RasterSurface
import java.io.File

/**
 * Draws a chip's Wave view in the Cartridge look into PNG files for its `*ShotsTest`: every state it is given, at the
 * canvas of every device, in both tiers, and the classic look of the same states beside them. Files go to
 * `build/ui-shots` or to the folder named by `UI_SHOTS_DIR`; `WAVE_SHOTS` (comma-separated parts of shot names)
 * limits which are drawn.
 */
internal object CartWaveShots {
    class Display(val id: String, val width: Int, val height: Int, val zoom: PaneZoom = PaneZoom.NORMAL)

    /**
     * One picture: the pane state, what to do to the pane [ago] milliseconds before the picture (long enough ago by
     * default for every effect to have ended), and the clock reading [at] which it is drawn. [everywhere] draws it
     * on every device in both tiers; the others are drawn in Basic on the first device only.
     */
    class Shot(
        val id: String, val wave: Int, val row: Int, val col: Int, val level: Int = 0, val ago: Long = 30_000L, val at: Long = 60_000L,
        val everywhere: Boolean = false, val focused: Boolean = true, val song: (() -> Song)? = null,
        val prepare: (PaneView, EditorSession) -> Unit = { _, _ -> },
    )

    val DISPLAYS = listOf(
        Display("brick", 1024, 768),
        Display("deck", 1280, 800),
        Display("thor-top", 1920, 1080),
        Display("thor-bottom", 1240, 1080),
        Display("deck-small", 1280, 800, PaneZoom.SMALL),
        // The smallest canvas the look allows, 320 by 240: no device has it, but nothing may break on it.
        Display("smallest", 960, 720),
    )

    fun enabled(): Boolean = System.getenv("UI_SHOTS") == "1"

    fun run(prefix: String, shots: List<Shot>, song: () -> Song) {
        System.setProperty("java.awt.headless", "true")
        val dir = File(System.getenv("UI_SHOTS_DIR") ?: "build/ui-shots").absoluteFile
        val only = System.getenv("WAVE_SHOTS")?.split(',')?.filter { it.isNotBlank() }
        for (shot in shots) for (display in DISPLAYS) for (palette in listOf(Palette.CARTRIDGE, Palette.CARTRIDGE_BASIC)) {
            if (!shot.everywhere && display !== DISPLAYS[0] && palette.basic) continue
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, display, palette, song)
            val file = surface.writePng(File(dir, "$prefix-${shot.id}-${display.id}-${palette.id}.png"))
            println("ui-shot ${file.path}")
            assertTrue("${file.name} is blank", distinctColours(surface) > 8)
        }
        // The classic look of the same states, to compare what each one shows.
        for (shot in shots) {
            if (only != null && only.none { shot.id.contains(it) }) continue
            val surface = render(shot, DISPLAYS[0], Palette.SLATE, song)
            println("ui-shot ${surface.writePng(File(dir, "$prefix-classic-${shot.id}-${DISPLAYS[0].id}.png")).path}")
        }
    }

    private fun render(shot: Shot, display: Display, palette: Palette, song: () -> Song): RasterSurface {
        val surface = RasterSurface(display.width, display.height)
        var now = 0L
        val session = EditorSession((shot.song ?: song)())
        val state = ViewState(kind = ViewKind.WAVE, wave = shot.wave, waveRow = shot.row, waveCol = shot.col, waveLevel = shot.level, zoom = display.zoom)
        val pane = PaneView(session, state, 2f, surface, { now }, {})
        pane.palette = palette
        pane.controllerFocused = shot.focused
        pane.draw(display.width, display.height)
        now = shot.at - shot.ago
        shot.prepare(pane, session)
        pane.draw(display.width, display.height)
        now = shot.at
        surface.clear()
        pane.draw(display.width, display.height)
        return surface
    }

    private fun distinctColours(s: RasterSurface): Int {
        val seen = HashSet<Int>()
        for (y in 0 until s.height step 4) for (x in 0 until s.width step 4) seen += s.image.getRGB(x, y)
        return seen.size
    }
}
