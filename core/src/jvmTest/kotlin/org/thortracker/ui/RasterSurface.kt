package org.thortracker.ui

import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.font.FontRenderContext
import java.awt.font.TextAttribute
import java.awt.geom.Ellipse2D
import java.awt.geom.Line2D
import java.awt.geom.Path2D
import java.awt.geom.Rectangle2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * The shared [Surface] over a [BufferedImage], for looking at real painters as PNG files without a device.
 * Test support only: it follows the Steam Deck frontend (deck/native/deck_draw.c) where platforms differ, so it
 * uses the same bundled Noto faces, the same em-to-pixel text size, the same ascent/descent centring and the same
 * glyph fallback order (the face, then mono, symbols, math). Shapes use butt caps and mitre joins like Android's
 * default paint. When the Noto files are not found it falls back to Java's logical fonts and says so in [fontSource].
 */
class RasterSurface(val width: Int, val height: Int, fontDir: File? = findFontDir()) : Surface {
    val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
    private val g: Graphics2D = image.createGraphics().apply {
        setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON)
        // Pure: no half-pixel nudging of strokes, so outlines sit where the painters put them.
        setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
    }
    private val frc = FontRenderContext(null, true, true)

    /** Base fonts at size 1: mono, mono bold, sans, sans bold, then the two fallbacks (symbols, math). */
    private val bases: Array<Font>

    /** "Noto (<dir>)" or "Java logical fonts": which faces the picture was drawn with. */
    val fontSource: String

    init {
        val loaded = fontDir?.let { dir -> runCatching { NOTO.map { Font.createFont(Font.TRUETYPE_FONT, File(dir, it)) } }.getOrNull() }
        if (loaded != null) {
            bases = loaded.toTypedArray()
            fontSource = "Noto ($fontDir)"
        } else {
            val mono = Font(Font.MONOSPACED, Font.PLAIN, 1)
            val sans = Font(Font.SANS_SERIF, Font.PLAIN, 1)
            bases = arrayOf(mono, mono.deriveFont(Font.BOLD), sans, sans.deriveFont(Font.BOLD), sans, sans)
            fontSource = "Java logical fonts"
        }
    }

    private val sized = HashMap<Long, Font>()

    private fun font(index: Int, size: Float): Font = sized.getOrPut(index.toLong() shl 32 or size.toRawBits().toLong().and(0xFFFFFFFFL)) {
        bases[index].deriveFont(mapOf(TextAttribute.SIZE to size, TextAttribute.KERNING to TextAttribute.KERNING_ON))
    }

    private fun primary(face: Face, bold: Boolean) = when (face) { Face.MONO -> if (bold) MONO_BOLD else MONO; Face.SANS -> if (bold) SANS_BOLD else SANS }

    /** The font index that draws [cp]: the face, then mono, symbols and math; the face itself when none has it. */
    private fun fontFor(primary: Int, cp: Int): Int {
        for (i in intArrayOf(primary, MONO, SYMBOLS, MATH)) if (bases[i].canDisplay(cp)) return i
        return primary
    }

    /** Calls [run] for each stretch of [s] drawn by one font; returns the total advance in pixels. */
    private inline fun runs(s: String, face: Face, bold: Boolean, size: Float, run: (text: String, font: Font, x: Float) -> Unit): Float {
        val p = primary(face, bold)
        var pen = 0f
        var start = 0
        var current = -1
        var i = 0
        while (i <= s.length) {
            val cp = if (i < s.length) s.codePointAt(i) else -1
            val index = if (cp < 0) -2 else fontFor(p, cp)
            if (index != current) {
                if (current >= 0 && i > start) {
                    val f = font(current, size)
                    val text = s.substring(start, i)
                    run(text, f, pen)
                    pen += f.getStringBounds(text, frc).width.toFloat()
                }
                start = i
                current = index
            }
            if (cp < 0) break
            i += Character.charCount(cp)
        }
        return pen
    }

    private fun ink(color: Int) { g.color = Color(color, true) }

    private fun pen(width: Float) { g.stroke = BasicStroke(width, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 4f) }

    override fun fillRect(l: Float, t: Float, r: Float, b: Float, color: Int) {
        if (r <= l || b <= t) return
        ink(color)
        g.fill(Rectangle2D.Float(l, t, r - l, b - t))
    }

    override fun fillRound(l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) {
        if (r <= l || b <= t) return
        ink(color)
        g.fill(RoundRectangle2D.Float(l, t, r - l, b - t, radius * 2f, radius * 2f))
    }

    override fun strokeRect(l: Float, t: Float, r: Float, b: Float, color: Int, width: Float, radius: Float) {
        ink(color)
        pen(width)
        if (radius > 0f) g.draw(RoundRectangle2D.Float(l, t, r - l, b - t, radius * 2f, radius * 2f))
        else g.draw(Rectangle2D.Float(l, t, r - l, b - t))
    }

    override fun line(x0: Float, y0: Float, x1: Float, y1: Float, color: Int, width: Float) {
        ink(color)
        pen(width)
        g.draw(Line2D.Float(x0, y0, x1, y1))
    }

    override fun fillCircle(cx: Float, cy: Float, radius: Float, color: Int) {
        if (radius <= 0f) return
        ink(color)
        g.fill(Ellipse2D.Float(cx - radius, cy - radius, radius * 2f, radius * 2f))
    }

    override fun strokeCircle(cx: Float, cy: Float, radius: Float, color: Int, width: Float) {
        if (radius <= 0f) return
        ink(color)
        pen(width)
        g.draw(Ellipse2D.Float(cx - radius, cy - radius, radius * 2f, radius * 2f))
    }

    override fun polyline(xs: FloatArray, ys: FloatArray, count: Int, color: Int, width: Float) {
        if (count < 2) return
        val path = Path2D.Float()
        path.moveTo(xs[0], ys[0])
        for (i in 1 until count) path.lineTo(xs[i], ys[i])
        ink(color)
        pen(width)
        g.draw(path)
    }

    override fun text(s: String, x: Float, top: Float, h: Float, color: Int, face: Face, bold: Boolean, size: Float, align: Align) {
        if (s.isEmpty() || size <= 0f) return
        val left = when (align) {
            Align.LEFT -> x
            Align.CENTER -> x - textWidth(s, face, bold, size) / 2f
            Align.RIGHT -> x - textWidth(s, face, bold, size)
        }
        // The primary face's ascent/descent box is centred in the row, whatever fallback fonts the string uses.
        val m = font(primary(face, bold), size).getLineMetrics("", frc)
        val baseline = top + h / 2f + (m.ascent - m.descent) / 2f
        ink(color)
        runs(s, face, bold, size) { text, font, dx ->
            g.font = font
            g.drawString(text, left + dx, baseline)
        }
    }

    override fun textWidth(s: String, face: Face, bold: Boolean, size: Float): Float {
        if (s.isEmpty() || size <= 0f) return 0f
        return runs(s, face, bold, size) { _, _, _ -> }
    }

    /** Clears to transparent, for drawing another screen into the same image. */
    fun clear() {
        val old = g.composite
        g.composite = java.awt.AlphaComposite.Clear
        g.fillRect(0, 0, width, height)
        g.composite = old
    }

    /** Writes the picture as a PNG, creating the folder; returns [file]. */
    fun writePng(file: File): File {
        file.absoluteFile.parentFile?.mkdirs()
        check(ImageIO.write(image, "png", file)) { "No PNG writer for $file" }
        return file
    }

    companion object {
        private const val MONO = 0
        private const val MONO_BOLD = 1
        private const val SANS = 2
        private const val SANS_BOLD = 3
        private const val SYMBOLS = 4
        private const val MATH = 5

        /** In index order; the files the Deck and Brick frontends bundle (deck/fonts). */
        private val NOTO = listOf(
            "NotoSansMono-Regular.ttf", "NotoSansMono-Bold.ttf", "NotoSans-Condensed.ttf", "NotoSans-CondensedBold.ttf",
            "NotoSansSymbols2-Regular.ttf", "NotoSansMath-Regular.ttf",
        )

        /**
         * The repository's deck/fonts folder: the `uishots.fonts` system property or `UI_SHOTS_FONTS` environment
         * variable when set, else found by walking up from the working directory. Null when it is not there.
         */
        fun findFontDir(): File? {
            (System.getProperty("uishots.fonts") ?: System.getenv("UI_SHOTS_FONTS"))?.let { return File(it).takeIf(::hasFonts) }
            var dir: File? = File("").absoluteFile
            while (dir != null) {
                File(dir, "deck/fonts").takeIf(::hasFonts)?.let { return it }
                dir = dir.parentFile
            }
            return null
        }

        private fun hasFonts(dir: File) = NOTO.all { File(dir, it).isFile }
    }
}
