package org.thortracker.system.nes

import org.thortracker.system.fm.FmCartPalette
import org.thortracker.ui.cart.Cart
import org.thortracker.ui.cart.Px

/**
 * The Famicom's own display in the Cartridge look: the colours of the 2C02 picture chip and the frame they are shown
 * in. Everything inside the display of the NES sound editor is drawn only in these colours.
 *
 * The 2C02 makes 64 colour numbers, of which 54 look different: twelve hues at four brightnesses (number
 * `brightness × 16 + hue`, hues 1 to 12 running blue, violet, red, orange, green, cyan), two greys, white, and
 * black. A Famicom picture is built from 8 by 8 tiles, and every tile may use one background colour and three more.
 * The display follows the same habit: its background is black, and each thing it shows takes one hue at its
 * brightnesses (a deep shade, the body, a bright cap) or the greys for lettering, so a tile holds the background
 * and at most three colours. The Sound face's pictures are laid out on that tile grid ([tiles]).
 *
 * The frame is the Famicom: its dark red band runs across the top with the lettering in the console's gold, and on
 * it sits the label of the cartridge that makes the sound ([Cartridge]). Each chip is a cartridge of its own, so
 * each has a label colour, and that hue is the one its signal is drawn in: red for the 2A03 inside the console,
 * orange for Konami's VRC6, green for the VRC7, pink for Namco's 163, the Disk System's yellow, the Sunsoft 5B's
 * blue, the EPSM's violet and cyan for the MMC5. The label is where a Famicom cartridge says what it is, so it is
 * where a page says which chip it belongs to; every page keeps the same band, tabs and layout.
 */
internal object NesCartPpu {
    private val RGB = intArrayOf(
        0x545454, 0x001E74, 0x081090, 0x300088, 0x440064, 0x5C0030, 0x540400, 0x3C1800, 0x202A00, 0x083A00, 0x004000, 0x003C00, 0x00323C, 0x000000, 0x000000, 0x000000,
        0x989698, 0x084CC4, 0x3032EC, 0x5C1EE4, 0x8814B0, 0xA01464, 0x982220, 0x783C00, 0x545A00, 0x287200, 0x087C00, 0x007628, 0x006678, 0x000000, 0x000000, 0x000000,
        0xECEEEC, 0x4C9AEC, 0x787CEC, 0xB062EC, 0xE454EC, 0xEC58B4, 0xEC6A64, 0xD48820, 0xA0AA00, 0x74C400, 0x4CD020, 0x38CC6C, 0x38B4CC, 0x3C3C3C, 0x000000, 0x000000,
        0xECEEEC, 0xA8CCEC, 0xBCBCEC, 0xD4B2EC, 0xECAEEC, 0xECAED4, 0xECB4B0, 0xE4C490, 0xCCD278, 0xB4DE78, 0xA8E290, 0x98E2B4, 0xA0D6E4, 0xA0A2A0, 0x000000, 0x000000,
    )

    /** The 64 colour numbers as opaque colours. */
    val COLOURS = IntArray(64) { RGB[it] or (0xFF shl 24) }

    /** The colours that look different, each once: 54 of them. */
    val DISTINCT: IntArray = COLOURS.distinct().toIntArray()

    /** Colour number [index] (`$00`-`$3F`). */
    fun c(index: Int): Int = COLOURS[index and 63]

    /** Hue [hue] (1..12) at [level] 0 (deepest) to 3 (palest). */
    fun shade(hue: Int, level: Int): Int = COLOURS[(level.coerceIn(0, 3) shl 4) or (hue and 15)]

    fun has(colour: Int): Boolean {
        for (i in DISTINCT.indices) if (DISTINCT[i] == colour) return true
        return false
    }

    /** The colour of the 54 nearest to [colour]. */
    fun nearest(colour: Int): Int {
        var best = DISTINCT[0]
        var least = Int.MAX_VALUE
        for (i in DISTINCT.indices) {
            val d = DISTINCT[i]
            val r = ((d shr 16) and 255) - ((colour shr 16) and 255)
            val g = ((d shr 8) and 255) - ((colour shr 8) and 255)
            val b = (d and 255) - (colour and 255)
            val distance = r * r + g * g + b * b
            if (distance < least) { least = distance; best = d }
        }
        return best
    }

    val BLACK = c(0x0F)
    val RULE = c(0x2D)
    val DIM = c(0x00)
    val QUIET = c(0x10)
    val PALE = c(0x3D)
    val WHITE = c(0x30)

    /** The cursor on the display, and a value being held or just changed. */
    val GOLD = c(0x38)
    val WARN = c(0x26)

    /** Loop and release marks of a step plot. */
    val LOOP = c(0x2C)
    val LOOP_FILL = c(0x0C)
    val RELEASE = c(0x26)

    /** The Famicom's band: its dark red, the lighter red of its top edge and the gold of its lettering. */
    val BAND_RED = c(0x06)
    val BAND_EDGE = c(0x16)
    val BAND_TEXT = c(0x37)
    val BAND_OFF = c(0x17)

    /** Rows of the band across the top of the display. */
    const val BAND = 13

    /** Hues by name, for the things every chip's page shows in the same colour. */
    const val BLUE = 1
    const val VIOLET = 3
    const val PINK = 5
    const val RED = 6
    const val ORANGE = 7
    const val YELLOW = 8
    const val LIME = 10
    const val GREEN = 11
    const val CYAN = 12

    /**
     * One cartridge's identity: the [word] on its label, the label's [plate] colour and the [ink] it is lettered in,
     * and its [hue], in which the chip's own signal is drawn ([deep], [body], [cap], [glow]).
     */
    class Cartridge(val word: String, val hue: Int, val plate: Int, val ink: Int) {
        val deep = shade(hue, 0)
        val body = shade(hue, 1)
        val cap = shade(hue, 2)
        val glow = shade(hue, 3)
    }

    private val CARTRIDGES = arrayOf(
        Cartridge("2A03", RED, WHITE, c(0x16)),
        Cartridge("VRC6", ORANGE, c(0x27), BLACK),
        Cartridge("VRC7", LIME, c(0x2A), BLACK),
        Cartridge("N163", PINK, c(0x25), BLACK),
        Cartridge("FDS", YELLOW, c(0x28), BLACK),
        Cartridge("5B", BLUE, c(0x21), BLACK),
        Cartridge("EPSM", VIOLET, c(0x23), BLACK),
        Cartridge("MMC5", CYAN, c(0x2C), BLACK),
    )

    /** The cartridge of [chip]'s sounds. */
    fun cartridge(chip: NesChip): Cartridge = CARTRIDGES[chip.ordinal]

    /** The cartridge that plays [channel] of a song with [expansion]: the MMC5 has a label though its sounds are the 2A03's. */
    fun cartridge(expansion: NesExpansion, channel: Int): Cartridge =
        if (expansion == NesExpansion.MMC5 && channel >= NesRules.APU_CHANNELS) CARTRIDGES[7] else CARTRIDGES[NesRules.chip(expansion, channel).ordinal]

    // ---- the frame ----------------------------------------------------------------------------------------------

    /** The display's frame with the band across its top; the picture goes in [x]+2, [y]+2+[BAND], [w]-4 by [h]-4-[BAND]. */
    fun frame(p: Px, x: Int, y: Int, w: Int, h: Int) {
        p.frame(x, y, w, h, BLACK, Cart.FOG)
        band(p, x + 2, y + 2, w - 4)
    }

    /** The Famicom's red band, [BAND] rows tall. */
    fun band(p: Px, x: Int, y: Int, w: Int) {
        p.rect(x, y, w, BAND - 1, BAND_RED)
        p.rect(x, y, w, 1, BAND_EDGE)
        p.rect(x, y + BAND - 1, w, 1, BLACK)
    }

    fun plateWidth(p: Px, word: String): Int = p.textWidth(word) + 8

    /** A cartridge's label on the band at [x], [y] (the band's own corner): its plate with the corners cut, and its word. Returns the width. */
    fun plate(p: Px, x: Int, y: Int, cart: Cartridge): Int {
        val w = plateWidth(p, cart.word)
        p.rect(x, y + 2, w, BAND - 4, cart.plate)
        p.rect(x + 1, y + 1, w - 2, BAND - 2, cart.plate)
        p.text(cart.word, x + 4, y + 3, cart.ink)
        return w
    }

    /** A page tab on the band: the showing page is a black plate that runs into the picture, lettered in [colour]. Returns the width. */
    fun tab(p: Px, x: Int, y: Int, word: String, on: Boolean, colour: Int): Int {
        val w = p.textWidth(word) + 6
        if (on) p.rect(x, y + 1, w, BAND - 1, BLACK)
        p.text(word, x + 3, y + 3, colour)
        return w
    }

    // ---- the tile grid ------------------------------------------------------------------------------------------

    /** Tiles that fit [pixels]. */
    fun tiles(pixels: Int): Int = pixels / 8

    /** The first pixel of a run of [count] tiles centred in [pixels] starting at [from]. */
    fun origin(from: Int, pixels: Int, count: Int): Int = from + (pixels - count * 8) / 2

    // ---- colours for the shared parts ---------------------------------------------------------------------------

    /** A step plot in hue [hue] on the display. It allocates: callers make it once. */
    fun plot(hue: Int): CartEnvelopePlot.Colours = CartEnvelopePlot.Colours(
        back = BLACK, rule = RULE, zero = DIM, bar = shade(hue, 1), cap = shade(hue, 2), muted = RULE,
        loop = LOOP, loopFill = LOOP_FILL, release = RELEASE, text = WHITE, quiet = QUIET,
        cursor = GOLD, held = WHITE, idle = DIM, flash = WHITE,
    )

    /** An FM voice on the display: every modulator cyan, every carrier in the cartridge's hue; the shades between are snapped to the 54. */
    fun fm(cart: Cartridge): FmCartPalette = FmCartPalette(
        glass = BLACK, dim = RULE, quiet = QUIET, text = WHITE,
        modulators = IntArray(4) { c(0x2C) }, carriers = IntArray(4) { cart.cap }, snap = ::nearest,
        cursor = GOLD, held = WHITE,
    )
}
