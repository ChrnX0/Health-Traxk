package club.touchtech.openmemeband.protocol.features

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class FaceDesignTest {
    private fun flat(width: Int, height: Int, colour: Long) = FaceImage(width, height, IntArray(width * height) { colour.toInt() })

    /** Digits that are plain blocks, each with a colour of its own, and a minus sign. */
    private fun digits(width: Int, height: Int) = List(11) { flat(width, height, 0xFF000000 or (0x141414L * (it + 1))) }

    private fun colourOf(digit: Int) = (0xFF000000 or (0x141414L * (digit + 1))).toInt()

    private fun FaceImage.at(x: Int, y: Int) = argb[y * width + x]

    private val photo = flat(212, 520, 0xFF336699)

    private fun clock(name: String = "Um", back: FaceImage = photo) = digits(40, 60).let { list ->
        FaceLayout(
            name,
            shown = listOf(
                FaceItem(FacePicture(back), 0, 0),
                FaceItem(FaceNumber(FaceSource.HOUR, list, 2, FaceAlign.LEFT, zeros = true, gap = 4), 60, 100),
                FaceItem(FaceNumber(FaceSource.MINUTE, list, 2, FaceAlign.LEFT, zeros = true, gap = 4), 60, 170),
            ),
            asleep = listOf(FaceItem(FaceNumber(FaceSource.HOUR, list, 2, FaceAlign.CENTRE, zeros = true), 106, 230)),
        )
    }

    private fun at(hour: Int, minute: Int): (FaceSource) -> Int? = { mapOf(FaceSource.HOUR to hour, FaceSource.MINUTE to minute)[it] }

    /** What the band would show: the file drawn by its rules. */
    private fun FaceScene.show(record: Int, now: (FaceSource) -> Int?) = draw(records[record]) { code -> now(FaceSource.entries.first { it.code == code }) }

    @Test
    fun `the file says whose it is and has its styles by name`() {
        val file = FaceDesign("123456789", "Minhas fotos", 3, listOf(clock("Praia"), clock("Serra"))).file(at(10, 9))
        assertEquals(FaceFile("5AA5", "123456789", "Minhas fotos", 3), BandFilesFormat.face(file))
        assertEquals(listOf("Praia", "Serra"), FaceStyles.read(file).map { it.name })
        // The picture for the list of faces, on the band and in the app, and one for each style.
        assertEquals(134 to 328, assertNotNull(FacePreview.decode(file)).let { it.width to it.height })
        for (style in FaceStyles.read(file)) assertEquals(134 to 328, assertNotNull(FacePreview.decodeBlock(file, style.preview)).let { it.width to it.height })
    }

    @Test
    fun `the clock stands on the photo, and alone when the band is asleep`() {
        val file = FaceDesign("123456789", "Um", 1, listOf(clock())).file(at(10, 9))
        val scene = FaceScene(file)
        assertEquals(listOf("Um" to 0, "Um" to 1), scene.records.map { it.name to it.kind })
        val shown = scene.show(0, at(7, 45))
        assertEquals(0xFF336699.toInt(), shown.at(10, 10))
        assertEquals(listOf(0, 7), listOf(60, 104).map { x -> (0..9).first { colourOf(it) == shown.at(x, 100) } })
        assertEquals(listOf(4, 5), listOf(60, 104).map { x -> (0..9).first { colourOf(it) == shown.at(x, 229) } })
        val asleep = scene.show(1, at(7, 45))
        assertEquals(0xFF000000.toInt(), asleep.at(10, 10))
        assertEquals(listOf(0, 7), listOf(66, 106).map { x -> (0..9).first { colourOf(it) == asleep.at(x, 230) } })
        assertEquals(emptyList(), scene.leftOut)
    }

    @Test
    fun `a number grows to the side it's told to`() {
        val list = digits(10, 20)
        val unit = flat(30, 20, 0xFFAA0000)
        fun number(align: FaceAlign, unit: FaceImage? = null) = FaceNumber(FaceSource.STEPS, list, 5, align, gap = 2, unit = unit)
        val layout = FaceLayout(
            "Passos",
            listOf(
                FaceItem(number(FaceAlign.LEFT), 50, 0),
                FaceItem(number(FaceAlign.RIGHT), 150, 30),
                FaceItem(number(FaceAlign.CENTRE), 106, 60),
                FaceItem(number(FaceAlign.CENTRE, unit), 106, 90),
            ),
        )
        val scene = FaceScene(FaceDesign("123456789", "Passos", 1, listOf(layout)).file { 0 })

        /** From where to where something is drawn at this height. */
        fun FaceImage.span(y: Int) = (0 until 212).filter { at(it, y) != 0xFF000000.toInt() }.let { it.first()..it.last() }
        val three = scene.show(0) { 987 }
        assertEquals(listOf(50..83, 116..149, 89..122), listOf(0, 30, 60).map(three::span))
        assertEquals(73..138, three.span(90))
        val five = scene.show(0) { 12_345 }
        assertEquals(listOf(50..107, 92..149, 77..134), listOf(0, 30, 60).map(five::span))
        // More than fits, and nothing known.
        val many = scene.show(0) { 123_456 }
        assertEquals(List(5) { colourOf(8) }, List(5) { many.at(50 + 12 * it, 0) })
        val none = scene.show(0) { null }
        assertEquals(listOf(colourOf(10), colourOf(10), 0xFF000000.toInt()), List(3) { none.at(50 + 12 * it, 0) })
        assertEquals(1, scene.records.size, "no always-on picture was asked for")
    }

    @Test
    fun `the small pictures have the shape of the screen`() {
        // White above and blue under a line that falls inside a point of the small picture.
        val halves = FaceImage(212, 520, IntArray(212 * 520) { i -> if (i / 212 < 261) 0xFFFFFFFF.toInt() else 0xFF0000FF.toInt() })
        val small = assertNotNull(FacePreview.decode(FaceDesign("123456789", "Um", 1, listOf(FaceLayout("Um", listOf(FaceItem(FacePicture(halves), 0, 0))))).file { 0 }))
        for ((x, y) in listOf(0 to 0, 133 to 0, 0 to 327, 133 to 327, 10 to 15)) assertEquals(0, small.at(x, y) ushr 24, "$x, $y")
        for ((x, y) in listOf(67 to 1, 1 to 164, 132 to 164, 67 to 326)) assertEquals(255, small.at(x, y) ushr 24, "$x, $y")
        assertEquals(0xFFFFFFFF.toInt(), small.at(67, 163))
        assertEquals(0xFF0000FF.toInt(), small.at(67, 165))
        // Row 164 stands for rows 260 to 261.6: the first of them is white.
        val mixed = (small.at(67, 164) shr 16) and 0xFF
        assertTrue(mixed in 150..170, "$mixed")
        // The band has the same picture twice: for its list of faces and for the style.
        assertEquals(1, FaceStyles.read(FaceDesign("123456789", "Um", 1, listOf(clock())).file { 0 }).size)
    }

    @Test
    fun `photos take turns`() {
        val photos = List(4) { flat(212, 520, 0xFF000000 or (0x303030L * (it + 1))) }
        val back = FaceChoice(FaceSource.HOUR_OF_DAY, photos, from = listOf(0, 6, 12, 18))
        val scene = FaceScene(FaceDesign("123456789", "Vez", 1, listOf(FaceLayout("Vez", listOf(FaceItem(back, 0, 0))))).file { 0 })
        val seen = (0..23).map { hour -> photos.indexOfFirst { it.argb[0] == scene.show(0) { hour }.at(0, 0) } }
        assertEquals((0..23).map { it / 6 }, seen)
        // By the day of the week, one for each, there is nothing to look up.
        val week = FaceChoice(FaceSource.WEEKDAY, List(7) { flat(20, 20, 0xFF000000 or (0x202020L * (it + 1))) }, from = List(7) { it })
        val days = FaceScene(FaceDesign("123456789", "Dia", 1, listOf(FaceLayout("Dia", listOf(FaceItem(week, 5, 5))))).file { 0 })
        assertEquals((1..7).map { (0xFF000000 or (0x202020L * it)).toInt() }, (0..6).map { day -> days.show(0) { day }.at(5, 5) })
    }

    @Test
    fun `what the app draws is what the file shows`() {
        val random = Random(20_261_224)
        repeat(25) { n ->
            val lists = List(3) { digits(random.nextInt(6, 40), random.nextInt(10, 60)) }
            fun source() = FaceSource.entries[random.nextInt(FaceSource.entries.size)]
            fun part(): FacePart = when (random.nextInt(4)) {
                0 -> FacePicture(flat(random.nextInt(1, 212), random.nextInt(1, 200), 0x80112233 + random.nextInt(0x100000)))
                1 -> List(random.nextInt(2, 6)) { flat(30, 20, 0xFF000000 or random.nextLong(0x1000000)) }.let { list ->
                    FaceChoice(source(), list, from = list.indices.map { it * (1 + n % 3) })
                }
                else -> FaceNumber(
                    source(), lists[random.nextInt(3)], random.nextInt(1, 6), FaceAlign.entries[random.nextInt(3)],
                    zeros = random.nextBoolean(), gap = random.nextInt(-3, 8), unit = if (random.nextBoolean()) flat(12, 9, 0xFF00FF00) else null,
                )
            }
            fun items(most: Int) = List(random.nextInt(1, most)) { FaceItem(part(), random.nextInt(-20, 212), random.nextInt(-20, 520)) }
            val design = FaceDesign("9${10_000_000 + n}", "Sorte $n", n, List(random.nextInt(1, 4)) { FaceLayout("Estilo $it", items(9), if (random.nextBoolean()) items(4) else emptyList()) })
            val scene = FaceScene(design.file { 5 })
            var record = 0
            for (style in design.styles) for (items in listOf(style.shown, style.asleep)) {
                if (items.isEmpty()) continue
                repeat(4) {
                    val values = FaceSource.entries.associateWith { if (random.nextInt(8) == 0) null else random.nextInt(1 shl random.nextInt(1, 18)) }
                    assertContentEquals(FaceDesign.draw(items, values::get).argb, scene.show(record, values::get).argb, "design $n, ${style.name}")
                }
                record++
            }
            assertEquals(record, scene.records.size)
        }
    }

    @Test
    fun `a picture that many use is in the file once`() {
        val one = FaceDesign("123456789", "Um", 1, listOf(clock())).file { 0 }.size
        val list = digits(40, 60)
        val busy = FaceImage(212, 520, IntArray(212 * 520) { (0xFF000000 or ((it * 2654435761L) and 0xFFFFFF)).toInt() })
        fun many(count: Int) = FaceDesign(
            "123456789", "Muitos", 1,
            List(count) { FaceLayout("$it", listOf(FaceItem(FacePicture(busy), 0, 0), FaceItem(FaceNumber(FaceSource.DAY, list, 2, FaceAlign.LEFT), it, 0))) },
        ).file { 0 }.size
        assertTrue(one < 60_000, "$one")
        // Another style costs its own small picture and little more.
        assertTrue(many(3) - many(2) < 134 * 328 + 1024 + 1000, "${many(3) - many(2)}")
    }

    @Test
    fun `a design that the band can't take is refused`() {
        fun refused(make: () -> Unit) = assertFailsWith<IllegalArgumentException> { make() }
        refused { FaceDesign("12a", "Um", 1, listOf(clock())) }
        refused { FaceDesign("", "Um", 1, listOf(clock())) }
        refused { FaceDesign("1".repeat(25), "Um", 1, listOf(clock())) }
        refused { FaceDesign("123456789", "", 1, listOf(clock())) }
        refused { FaceDesign("123456789", "ç".repeat(30), 1, listOf(clock())) }
        refused { FaceDesign("123456789", "Um", 1, emptyList()) }
        // The band finds a style by its name.
        refused { FaceDesign("123456789", "Um", 1, listOf(clock("A"), clock("A"))) }
        refused { clock("") }
        refused { clock("ç".repeat(32)) }
        refused { FaceLayout("Nada", emptyList()) }
        refused { FaceNumber(FaceSource.DAY, digits(4, 4).take(9), 2, FaceAlign.LEFT) }
        refused { FaceNumber(FaceSource.DAY, digits(4, 4), 0, FaceAlign.LEFT) }
        refused { FaceChoice(FaceSource.DAY, digits(4, 4).take(3), from = listOf(1, 2)) }
        refused { FaceChoice(FaceSource.DAY, digits(4, 4).take(3), from = listOf(1, 3, 2)) }
        refused { FaceChoice(FaceSource.DAY, digits(4, 4).take(1), from = listOf(1)) }
    }
}
