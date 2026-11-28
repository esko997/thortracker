package org.thortracker.ui.cart

/**
 * The Cartridge look's one typeface: 5 pixels wide and 7 tall, with one extra row below for the tails of g j p q y.
 * Capitals, digits and signs are the lettering of [org.thortracker.system.panel.PixelLabels]; lowercase is added so
 * sentences (status, descriptions, help) can be set in sentence case. Each glyph is kept as horizontal runs, so a
 * letter costs a handful of rectangles and not one per pixel.
 */
internal object CartFont {
    /** Horizontal step from one character to the next, in canvas pixels at scale 1. */
    const val ADVANCE = 6
    const val HEIGHT = 7

    /** The runs of [char]: each packs row (bits 8 and up), column (bits 4..7) and length (bits 0..3). */
    fun runs(char: Char): IntArray = find(char) ?: unknown

    fun has(char: Char): Boolean = char == ' ' || find(char) != null

    /** Plain array lookups, so drawing text never boxes a character: this runs for every glyph of every frame. */
    private fun find(char: Char): IntArray? {
        val code = char.code
        if (code < ascii.size) return ascii[code]
        for (i in extraChars.indices) if (extraChars[i] == char) return extraRuns[i]
        return null
    }

    /** Width of [text] at [scale]: characters are a fixed step apart and the last one has no trailing gap. */
    fun width(text: String, scale: Int = 1): Int = if (text.isEmpty()) 0 else (text.length * ADVANCE - 1) * scale

    private val table = HashMap<Char, IntArray>()
    private val ascii = arrayOfNulls<IntArray>(128)
    private val extraChars: CharArray
    private val extraRuns: Array<IntArray>
    private val unknown: IntArray

    private fun put(char: Char, rows: List<String>) {
        val runs = ArrayList<Int>()
        for ((row, line) in rows.withIndex()) {
            var x = 0
            while (x < line.length) {
                if (line[x] != '#') { x++; continue }
                var end = x
                while (end < line.length && line[end] == '#') end++
                runs += (row shl 8) or (x shl 4) or (end - x)
                x = end
            }
        }
        table[char] = runs.toIntArray()
    }

    /** One glyph from 35 bits, top-left first: the form [org.thortracker.system.panel.PixelLabels] uses. */
    private fun put(char: Char, bits: Long) = put(char, List(7) { row ->
        CharArray(5) { column -> if (bits and (1L shl (34 - row * 5 - column)) != 0L) '#' else '.' }.concatToString()
    })

    private fun put(char: Char, rows: String) = put(char, rows.split('/'))

    init {
        put('A', 0x3A31FC631L); put('B', 0x7A31F463EL); put('C', 0x3E108420FL); put('D', 0x7A318C63EL)
        put('E', 0x7E10F421FL); put('F', 0x7E10F4210L); put('G', 0x3E10BC62EL); put('H', 0x4631FC631L)
        put('I', 0x7C842109FL); put('J', 0x1C4214A4CL); put('K', 0x4654C5251L); put('L', 0x42108421FL)
        put('M', 0x4775AC631L); put('N', 0x47359C631L); put('O', 0x3A318C62EL); put('P', 0x7A31F4210L)
        put('Q', 0x3A318D64DL); put('R', 0x7A31F5251L); put('S', 0x3E107043EL); put('T', 0x7C8421084L)
        put('U', 0x46318C62EL); put('V', 0x46318C544L); put('W', 0x4631AD771L); put('X', 0x462A22A31L)
        put('Y', 0x462A21084L); put('Z', 0x7C222221FL)
        put('0', 0x3A33AE62EL); put('1', 0x11842108EL); put('2', 0x3A211111FL); put('3', 0x78217043EL)
        put('4', 0x08CA97C42L); put('5', 0x7E10F043EL); put('6', 0x3A10F462EL); put('7', 0x7C2222108L)
        put('8', 0x3A317462EL); put('9', 0x3A317842EL)
        put('-', 0x0000F8000L); put('+', 0x0084F9080L); put('.', 0x0000000C6L); put('/', 0x042222210L)
        put(':', 0x008401080L); put('?', 0x3A2111004L); put('%', 0x6744458C0L); put('<', 0x088882082L)
        put('>', 0x208208888L)

        put('a', "...../...../.###./....#/.####/#...#/.####")
        put('b', "#..../#..../#.##./##..#/#...#/#...#/####.")
        put('c', "...../...../.###./#..../#..../#...#/.###.")
        put('d', "....#/....#/.##.#/#..##/#...#/#...#/.####")
        put('e', "...../...../.###./#...#/#####/#..../.###.")
        put('f', "..##./.#..#/.#.../###../.#.../.#.../.#...")
        put('g', "...../...../.####/#...#/#...#/.####/....#/.###.")
        put('h', "#..../#..../#.##./##..#/#...#/#...#/#...#")
        put('i', "..#../...../.##../..#../..#../..#../.###.")
        put('j', "...#./...../..##./...#./...#./...#./#..#./.##..")
        put('k', "#..../#..../#..#./#.#../##.../#.#../#..#.")
        put('l', ".##../..#../..#../..#../..#../..#../.###.")
        put('m', "...../...../##.#./#.#.#/#.#.#/#...#/#...#")
        put('n', "...../...../#.##./##..#/#...#/#...#/#...#")
        put('o', "...../...../.###./#...#/#...#/#...#/.###.")
        put('p', "...../...../#.##./##..#/#...#/####./#..../#....")
        put('q', "...../...../.##.#/#..##/#...#/.####/....#/....#")
        put('r', "...../...../#.##./##..#/#..../#..../#....")
        put('s', "...../...../.###./#..../.###./....#/####.")
        put('t', ".#.../.#.../###../.#.../.#.../.#..#/..##.")
        put('u', "...../...../#...#/#...#/#...#/#..##/.##.#")
        put('v', "...../...../#...#/#...#/#...#/.#.#./..#..")
        put('w', "...../...../#...#/#...#/#.#.#/#.#.#/.#.#.")
        put('x', "...../...../#...#/.#.#./..#../.#.#./#...#")
        put('y', "...../...../#...#/#...#/#...#/.####/....#/.###.")
        put('z', "...../...../#####/...#./..#../.#.../#####")

        put('#', ".#.#./.#.#./#####/.#.#./#####/.#.#./.#.#.")
        put('!', "..#../..#../..#../..#../..#../...../..#..")
        put(',', "...../...../...../...../..#../..#../.#...")
        put(';', "...../..#../...../...../..#../..#../.#...")
        put('\'', "..#../..#../...../...../...../...../.....")
        put('"', ".#.#./.#.#./...../...../...../...../.....")
        put('(', "...#./..#../..#../..#../..#../..#../...#.")
        put(')', ".#.../..#../..#../..#../..#../..#../.#...")
        put('[', ".###./.#.../.#.../.#.../.#.../.#.../.###.")
        put(']', ".###./...#./...#./...#./...#./...#./.###.")
        put('=', "...../...../#####/...../#####/...../.....")
        put('*', "...../#.#.#/.###./#####/.###./#.#.#/.....")
        put('_', "...../...../...../...../...../...../#####")
        put('&', ".#.../#.#../#.#../.#.../#.#.#/#..#./.##.#")
        put('|', "..#../..#../..#../..#../..#../..#../..#..")
        put('~', "...../...../.#.../#.#.#/...#./...../.....")
        put('@', ".###./#...#/#.###/#.#.#/#.###/#..../.###.")
        put('·', "...../...../...../..#../...../...../.....")
        put('—', "...../...../...../#####/...../...../.....")
        put('–', "...../...../...../.###./...../...../.....")
        put('…', "...../...../...../...../...../...../#.#.#")
        put('×', "...../#...#/.#.#./..#../.#.#./#...#/.....")
        put('↑', "..#../.###./#.#.#/..#../..#../..#../..#..")
        put('↓', "..#../..#../..#../..#../#.#.#/.###./..#..")
        put('←', "...../..#../.#.../#####/.#.../..#../.....")
        put('→', "...../..#../...#./#####/...#./..#../.....")
        put('►', "#..../##.../###../####./###../##.../#....")
        put('▶', "#..../##.../###../####./###../##.../#....")
        put('◀', "....#/...##/..###/.####/..###/...##/....#")
        put('▲', "...../..#../..#../.###./.###./#####/.....")
        put('▼', "...../#####/.###./.###./..#../..#../.....")
        put('■', "...../#####/#####/#####/#####/#####/.....")
        put('♪', "..##./..#.#/..#../..#../.##../###../.#...")
        put('♯', ".#.#./.#.#./#####/.#.#./#####/.#.#./.#.#.")
        put('♭', "#..../#..../#.##./##..#/#..#./#.#../##...")
        put('±', "...../..#../.###./..#../...../.###./.....")
        put('^', "..#../.#.#./#...#/...../...../...../.....")
        put('↻', ".##.#/#..##/#.###/#..../#..../#...#/.###.")
        put('‖', ".#.#./.#.#./.#.#./.#.#./.#.#./.#.#./.#.#.")
        put('¢', "..#../.####/#.#../#.#../#.#../.####/..#..")
        put('▴', "...../...../..#../.###./#####/...../.....")
        put('▾', "...../...../#####/.###./..#../...../.....")
        put('✛', ".###./.#.#./##.##/#...#/##.##/.#.#./.###.")
        put('$', "..#../.####/#.#../.###./..#.#/####./..#..")
        put('\\', "#..../#..../.#.../..#../...#./....#/....#")
        put('µ', "...../...../#...#/#...#/#...#/#..##/###.#/#....")
        put('½', "#...#/#..#./#.#../.###./#...#/...#./..###")
        put('é', "...#./..#../.###./#...#/#####/#..../.###.")
        put('÷', "...../..#../...../#####/...../..#../.....")
        put('’', "..#../..#../.#.../...../...../...../.....")
        put('‾', "#####/...../...../...../...../...../.....")
        put('−', "...../...../...../#####/...../...../.....")
        put('≈', "...../.#..#/#.##./...../.#..#/#.##./.....")
        put('≠', "...../...#./#####/..#../#####/.#.../.....")
        put('≥', "##.../..##./....#/..##./##.../...../#####")
        put('É', "..##./#####/#..../####./#..../#..../#####") // a capital one row short under its accent, so it does not read as é
        put('‰', "#..#./..#../.#.../#..../.#.#./#.#.#/.#.#.")
        put('°', ".##../#..#./#..#./.##../...../...../.....")
        put('‹', "...../...#./..#../.#.../..#../...#./.....")
        put('›', "...../.#.../..#../...#./..#../.#.../.....")
        // A sixteenth as the POKEY sample loop's hint writes it: a raised 1, the fraction stroke, a lowered 1 and 6.
        put('¹', ".#.../##.../.#.../.#.../...../...../.....")
        put('⁄', "....#/...#./...#./..#../.#.../.#.../#....")
        put('₁', "...../...../..#../.##../..#../..#../.###.")
        put('₆', "...../...../..##./.#.../.##../.#.#./..#..")
        unknown = table.getValue('?')
        val extras = table.keys.filter { it.code >= ascii.size }.sorted()
        for ((char, runs) in table) if (char.code < ascii.size) ascii[char.code] = runs
        extraChars = extras.toCharArray()
        extraRuns = Array(extras.size) { table.getValue(extras[it]) }
    }
}
