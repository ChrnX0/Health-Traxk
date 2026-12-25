package club.touchtech.openmemeband.protocol.features

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PhotoFaceTest {
    /** Letters that are plain blocks, each [wide] hundredths of its height. */
    private class Blocks(private val wide: Int = 60) : FaceLetters {
        override fun width(text: String, size: Int) = text.sumOf { width(it, size) }

        private fun width(letter: Char, size: Int) = if (letter in " :%") size / 3 else size * wide / 100

        override fun draw(text: String, size: Int, width: Int, height: Int, base: Int, align: FaceAlign): FaceImage {
            val argb = IntArray(width * height)
            var x = when (align) {
                FaceAlign.LEFT -> 0
                FaceAlign.CENTRE -> (width - width(text, size)) / 2
                FaceAlign.RIGHT -> width - width(text, size)
            }
            for (letter in text) {
                val end = x + width(letter, size)
                if (letter != ' ') for (row in base - size until base) for (column in x until end - 1) argb[row * width + column] = -1
                x = end
            }
            return FaceImage(width, height, argb)
        }
    }

    private val words = FaceWords(
        weekdays = listOf("DOM", "SEG", "TER", "QUA", "QUI", "SEX", "SÁB"),
        months = listOf("JAN", "FEV", "MAR", "ABR", "MAI", "JUN", "JUL", "AGO", "SET", "OUT", "NOV", "DEZ"),
        steps = "passos", heartRate = "bpm", monthFirst = false,
    )

    private fun flat(colour: Long) = FaceImage(212, 520, IntArray(212 * 520) { colour.toInt() })

    private val black = flat(0xFF000000)
    private val white = flat(0xFFFFFFFF)

    private fun face(
        clock: FaceClock = FaceClock.BIG,
        place: FacePlace = FacePlace.BOTTOM,
        extras: Set<FaceExtra> = emptySet(),
        turns: PhotoTurns = PhotoTurns.BY_HAND,
        asleep: Boolean = true,
        colour: Int = -1,
    ) = PhotoFace(clock, place, colour, extras, turns, asleep)

    private fun PhotoFace.styles(vararg photos: FaceImage, letters: FaceLetters = Blocks(), words: FaceWords = this@PhotoFaceTest.words) =
        styles(photos.toList(), letters, words) { "Foto ${it + 1}" }

    /** The longest words that there can be. */
    private val longest: (FaceSource) -> Int? = {
        when (it) {
            FaceSource.HOUR, FaceSource.HOUR_OF_DAY -> 23
            FaceSource.MINUTE, FaceSource.MINUTE_DIGIT -> 58
            FaceSource.DAY, FaceSource.DAY_DIGIT -> 28
            FaceSource.WEEKDAY -> 3
            FaceSource.MONTH -> 12
            FaceSource.BATTERY -> 100
            FaceSource.STEPS -> 88_888
            FaceSource.HEART_RATE -> 188
        }
    }

    private fun FaceImage.lit(x: Int, y: Int) = argb[y * width + x] and 0xFFFFFF != 0

    private fun FaceImage.litRows() = (0 until height).filter { y -> (0 until width).any { lit(it, y) } }

    private fun List<FaceItem>.sources() = mapNotNull { (it.part as? FaceNumber)?.source ?: (it.part as? FaceChoice)?.source }

    private fun subsets() = (0 until 16).map { bits -> FaceExtra.entries.filterIndexed { i, _ -> bits shr i and 1 == 1 }.toSet() }

    @Test
    fun `every look keeps its words inside the round ends`() {
        for (wide in listOf(45, 60, 90)) for (clock in FaceClock.entries) for (place in FacePlace.entries) for (extras in subsets()) {
            val style = face(clock, place, extras).styles(black, letters = Blocks(wide)).single()
            for (items in listOf(style.shown, style.asleep)) {
                val drawn = FaceDesign.draw(items, longest)
                for (y in 0 until 520) for (x in 0 until 212) if (drawn.lit(x, y)) {
                    val far = hypot(x + 0.5 - 106, y + 0.5 - (y + 0.5).coerceIn(106.0, 414.0))
                    assertTrue(far <= 100, "$clock $place $extras $wide: $x, $y")
                }
            }
        }
    }

    /** A phone may speak a language that writes its days and months in long words. */
    @Test
    fun `long words get smaller instead of leaving the screen`() {
        val long = FaceWords(List(7) { "WEEKDAYNAME" }, List(12) { "MONTHNAME" }, steps = "STEPSOFTODAY", heartRate = "BEATSAMINUTE", monthFirst = false)
        for (clock in FaceClock.entries) for (place in FacePlace.entries) {
            val shown = face(clock, place, FaceExtra.entries.toSet()).styles(black, words = long).single().shown
            assertEquals(8, shown.sources().size)
            val drawn = FaceDesign.draw(shown, longest)
            for (y in 0 until 520) for (x in 0 until 212) if (drawn.lit(x, y)) {
                val far = hypot(x + 0.5 - 106, y + 0.5 - (y + 0.5).coerceIn(106.0, 414.0))
                assertTrue(far <= 100, "$clock $place: $x, $y")
            }
            // Nothing is under the edge either, where it can't be seen.
            for (item in shown.drop(1)) assertTrue(item.x >= 0, "$clock $place: ${item.x}")
        }
    }

    @Test
    fun `the clock goes where it's asked to`() {
        for (clock in FaceClock.entries) {
            val (top, middle, bottom) = FacePlace.entries.map { FaceDesign.draw(face(clock, it).styles(black).single().shown, longest).litRows() }
            assertTrue(top.first() in 6..75, "$clock ${top.first()}")
            assertTrue(abs(middle.first() + middle.last() - 519) <= 2, "$clock ${middle.first()} ${middle.last()}")
            assertTrue(bottom.last() in 445..513, "$clock ${bottom.last()}")
        }
        // Hours over minutes, tall, or everything in one line.
        val rows = FaceClock.entries.associateWith { FaceDesign.draw(face(it).styles(black).single().shown, longest).litRows().size }
        assertTrue(rows.getValue(FaceClock.BIG) > 180 && rows.getValue(FaceClock.LINE) in 50..80 && rows.getValue(FaceClock.SMALL) in 25..45, "$rows")
    }

    @Test
    fun `it tells what was asked for, the date over the clock and the rest under it`() {
        val hour = listOf(FaceSource.HOUR, FaceSource.MINUTE)
        val date = listOf(FaceSource.WEEKDAY, FaceSource.DAY, FaceSource.MONTH)
        for (clock in FaceClock.entries) {
            assertEquals(hour, face(clock).styles(black).single().shown.sources())
            val all = face(clock, extras = FaceExtra.entries.toSet()).styles(black).single().shown
            assertEquals(date + hour + listOf(FaceSource.BATTERY, FaceSource.STEPS, FaceSource.HEART_RATE), all.sources())
            assertEquals(all.map { it.y }.drop(1), all.map { it.y }.drop(1).sorted())
        }
        val english = FaceWords(listOf("SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT"), words.months, "steps", "bpm", monthFirst = true)
        val shown = face(extras = setOf(FaceExtra.DATE)).styles(black, words = english).single().shown
        assertEquals(listOf(FaceSource.WEEKDAY, FaceSource.MONTH, FaceSource.DAY), shown.sources().take(3))
        assertEquals(shown.subList(1, 4).map { it.x }, shown.subList(1, 4).map { it.x }.sorted())
    }

    private fun light(colour: Int): Double {
        fun part(shift: Int) = (((colour shr shift) and 0xFF) / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * part(16) + 0.7152 * part(8) + 0.0722 * part(0)
    }

    @Test
    fun `the words can be read over any photo`() {
        val random = Random(3)
        val photos = listOf(
            white,
            flat(0xFF87CEEB),
            FaceImage(212, 520, IntArray(212 * 520) { i -> if ((i / 212 / 8 + i % 212 / 8) % 2 == 0) -1 else 0xFF000000.toInt() }),
            FaceImage(212, 520, IntArray(212 * 520) { 0xFF000000.toInt() or random.nextInt(0x1000000) }),
        )
        for (photo in photos) for (clock in FaceClock.entries) for (place in FacePlace.entries) for (colour in listOf(-1, 0xFFFFB74D.toInt())) {
            val shown = face(clock, place, FaceExtra.entries.toSet(), colour = colour).styles(photo).single().shown
            val behind = (shown[0].part as FacePicture).image
            for (item in shown.drop(1)) {
                val text = FaceDesign.draw(listOf(item), longest)
                val points = text.argb.indices.filter { text.argb[it] == colour }
                val tall = when (val part = item.part) {
                    is FaceNumber -> part.digits[0].height
                    is FacePicture -> part.image.height
                    is FaceChoice -> part.pictures[0].height
                }
                val need = if (tall > 44) 3.0 else 4.5
                val good = points.count { (light(colour) + 0.05) / (light(behind.argb[it]) + 0.05) >= need - 0.1 }
                assertTrue(good >= points.size * 0.95, "$clock $place: $good of ${points.size} points of ${item.part}")
            }
        }
    }

    @Test
    fun `the photo is touched only where it must be`() {
        // Dark enough as it is.
        val night = flat(0xFF203040)
        val everything = face(extras = FaceExtra.entries.toSet())
        assertContentEquals(night.argb, (everything.styles(night).single().shown[0].part as FacePicture).image.argb)
        val snow = (face(FaceClock.SMALL, FacePlace.BOTTOM).styles(white).single().shown[0].part as FacePicture).image
        assertTrue((0 until 212 * 300).all { snow.argb[it] == -1 }, "the upper half has no words")
        // No line can be seen where the darker part begins, and it doesn't get lighter again behind the clock.
        val rows = (0 until 520).map { snow.argb[it * 212 + 106] and 0xFF }
        assertTrue(rows.zipWithNext().all { (a, b) -> b <= a && a - b <= 5 }, "$rows")
        assertTrue(rows.last() < 160, "${rows.last()}")
    }

    @Test
    fun `each photo has its turn`() {
        val photos = Array(9) { flat(0xFF101010 + 0x101010L * it) }
        /** Which photo is seen at each value of [source]. */
        fun seen(turns: PhotoTurns, count: Int, source: FaceSource, values: IntRange): List<Int> {
            val back = face(turns = turns).styles(*photos.take(count).toTypedArray()).single().shown[0]
            return values.map { value -> FaceDesign.draw(listOf(back)) { if (it == source) value else null }.argb[0].let { c -> photos.indexOfFirst { it.argb[0] == c } } }
        }
        // Another one with every minute, which is nearly every time that somebody looks.
        assertEquals(List(60) { it % 10 % 2 }, seen(PhotoTurns.MINUTE, 2, FaceSource.MINUTE, 0..59))
        assertEquals(List(60) { it % 10 % 7 }, seen(PhotoTurns.MINUTE, 7, FaceSource.MINUTE, 0..59))
        // The day begins at six, and the last photo stays for the night.
        assertEquals(List(6) { 2 } + List(18) { it / 6 }, seen(PhotoTurns.DAY, 3, FaceSource.HOUR_OF_DAY, 0..23))
        assertEquals(List(6) { 3 } + List(4) { 0 } + List(5) { 1 } + List(4) { 2 } + List(5) { 3 }, seen(PhotoTurns.DAY, 4, FaceSource.HOUR_OF_DAY, 0..23))
        // One a day. With more photos than days in a week it goes by the day of the month.
        assertEquals(listOf(0, 1, 2, 0, 1, 2, 0), seen(PhotoTurns.DAILY, 3, FaceSource.WEEKDAY, 0..6))
        assertEquals((0..6).toList(), seen(PhotoTurns.DAILY, 7, FaceSource.WEEKDAY, 0..6))
        assertEquals((1..31).map { it % 10 % 9 }, seen(PhotoTurns.DAILY, 9, FaceSource.DAY, 1..31))
    }

    @Test
    fun `chosen by hand, each photo is a style`() {
        val styles = face(turns = PhotoTurns.BY_HAND).styles(black, white, flat(0xFF102030))
        assertEquals(listOf("Foto 1", "Foto 2", "Foto 3"), styles.map { it.name })
        assertEquals(listOf(0xFF000000.toInt(), -1, 0xFF102030.toInt()), styles.map { (it.shown[0].part as FacePicture).image.argb[0] })
        // They have the same digits, which are in the file once.
        assertEquals(1, styles.flatMap { it.shown }.mapNotNull { (it.part as? FaceNumber)?.digits }.let { lists -> lists.count { it !== lists[0] } + 1 })
        // Alone, a photo has nobody to take turns with.
        for (turns in PhotoTurns.entries) assertTrue(face(turns = turns).styles(black).single().shown[0].part is FacePicture, "$turns")
    }

    @Test
    fun `asleep, only a faint clock is left`() {
        for (clock in FaceClock.entries) for (place in FacePlace.entries) {
            val style = face(clock, place, FaceExtra.entries.toSet(), colour = 0xFFFFB74D.toInt()).styles(white).single()
            val awake = FaceDesign.draw(style.shown.drop(1).filter { listOf(it).sources().any { s -> s == FaceSource.HOUR || s == FaceSource.MINUTE } }, longest)
            val asleep = FaceDesign.draw(style.asleep, longest)
            val lit = asleep.argb.indices.filter { asleep.argb[it] and 0xFFFFFF != 0 }
            assertTrue(lit.isNotEmpty() && lit.size < 212 * 520 * 8 / 100, "$clock: ${lit.size}")
            assertTrue(lit.all { light(asleep.argb[it]) < light(0xFFFFB74D.toInt()) * 0.6 }, "$clock is too bright")
            // Where it was, so that nothing jumps when the wrist goes up.
            assertTrue(lit.all { awake.argb[it] and 0xFFFFFF != 0 || clock != FaceClock.BIG && it % 212 in 90..122 }, "$clock $place moved")
            assertEquals(awake.litRows().first(), asleep.litRows().first(), "$clock $place")
        }
        assertEquals(emptyList(), face(asleep = false).styles(white).single().asleep)
    }

    @Test
    fun `it makes a file that shows what the app draws`() {
        val face = face(FaceClock.LINE, FacePlace.TOP, FaceExtra.entries.toSet(), PhotoTurns.DAY)
        val styles = face.styles(flat(0xFF224466), flat(0xFF664422))
        val scene = FaceScene(FaceDesign("123456789", "Minhas fotos", 1, styles).file(longest))
        assertContentEquals(FaceDesign.draw(styles[0].shown, longest).argb, scene.draw(scene.records[0]) { code -> longest(FaceSource.entries.first { it.code == code }) }.argb)
        assertContentEquals(FaceDesign.draw(styles[0].asleep, longest).argb, scene.draw(scene.records[1]) { code -> longest(FaceSource.entries.first { it.code == code }) }.argb)
    }

    @Test
    fun `photos that it can't take are refused`() {
        assertFailsWith<IllegalArgumentException> { face().styles() }
        assertFailsWith<IllegalArgumentException> { face().styles(FaceImage(100, 520, IntArray(52_000))) }
        assertFailsWith<IllegalArgumentException> { face().styles(*Array(PhotoFace.MOST + 1) { black }) }
    }
}
