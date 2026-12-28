package club.touchtech.openmemeband.ui.weight

import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.protocol.activity.ScaleTrend
import club.touchtech.openmemeband.ui.settings.Reach
import club.touchtech.openmemeband.ui.settings.TOGETHER
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the page of the weight, or that of the body fat, has to tell of the records of a year. */
class ScaleReadingsTest {
    private val here = ZoneId.of("America/Sao_Paulo")
    private val today = LocalDate.of(2026, 12, 25)
    private val own = "omron:scale"
    private val other = "com.other"

    private fun seconds(back: Int, hour: Int = 7, minute: Int = 0, second: Int = 0) =
        today.minusDays(back.toLong()).atTime(hour, minute, second).atZone(here).toEpochSecond()

    private fun row(kind: String, start: Long, value: Double, app: String = own, tz: Int? = null) = ExternalRow("$kind-$app-$start-$value", kind, start, start, tz, value, app = app)

    private fun kg(back: Int, value: Double, hour: Int = 7, minute: Int = 0, second: Int = 0, app: String = own) = row(WEIGHT, seconds(back, hour, minute, second), value, app)

    private fun fat(back: Int, value: Double, hour: Int = 7, minute: Int = 0, second: Int = 0, app: String = own) = row(BODY_FAT, seconds(back, hour, minute, second), value, app)

    /** Newest first, as the database gives them. */
    private fun scale(kind: String, weights: List<ExternalRow>, fats: List<ExternalRow> = emptyList()) =
        ScaleReadings(kind, weights.sortedByDescending { it.start }, fats.sortedByDescending { it.start }, today, here)

    // ------------------------------------------------------------------ Who can be chosen

    @Test
    fun `whoever has a record since the first day can be chosen, and with an own scale among them all together`() {
        val weights = listOf(kg(0, 80.0), kg(3, 80.2, app = other), kg(500, 85.0, app = "com.old"))
        val fats = listOf(fat(0, 27.0), fat(1, 26.0, app = "com.fat"))
        fun sources(kind: String) = Scales(kind, weights, fats, today.minusDays(363), today, here).sources
        assertEquals(listOf(TOGETHER, own, other), sources(WEIGHT))
        assertEquals("each page has those of its own kind", listOf(TOGETHER, own, "com.fat"), sources(BODY_FAT))
        assertEquals(listOf(other), Scales(WEIGHT, weights.filter { it.app == other }, emptyList(), today.minusDays(363), today, here).sources)
    }

    @Test
    fun `together each weighing is there once, and the fat of whoever told it goes with it`() {
        val copy = listOf(kg(0, 80.0), kg(0, 80.0, app = other), kg(2, 80.4, app = other))
        val fats = listOf(fat(0, 27.0), fat(0, 27.0, app = other), fat(2, 27.4, app = other))
        val scales = Scales(WEIGHT, copy, fats, today.minusDays(363), today, here)
        val all = scales.of(TOGETHER)
        assertEquals(listOf(80.0 to own, 80.4 to other), all.rows.map { it.value to it.app })
        assertEquals(listOf(27.0, 27.4), all.rows.indices.map(all::fatWith))
        assertEquals(listOf(80.0), scales.of(own).rows.map { it.value })
        assertEquals(listOf(80.0, 80.4), scales.of(other).rows.map { it.value })
    }

    @Test
    fun `the fat that one scale tells has no say in what another one weighs`() {
        val fats = (0..3).flatMap { listOf(fat(it, 27.0), fat(it, 33.0, minute = 20, app = other)) }
        val scales = Scales(WEIGHT, (0..3).flatMap { listOf(kg(it, 80.0), kg(it, 80.4, minute = 20, app = other)) }, fats, today.minusDays(363), today, here)
        assertEquals(listOf(27.0, 33.0), listOf(own, other).map { scales.of(it).seen(Reach.MONTH).parts!!.percent })
    }

    // ------------------------------------------------------------------ Somebody else on the scale

    /** A person of about 80 kg and 27% each morning, and one of 62 kg and 33%: two days ago in the evening, and alone on the day before the first of those. */
    private val guest = listOf(kg(2, 62.0, hour = 20), kg(10, 62.2)) + (0..9).map { kg(it, 80.0) } to
        listOf(fat(2, 33.0, hour = 20), fat(10, 33.2)) + (0..9).map { fat(it, 27.0) }

    @Test
    fun `a weighing of somebody else is in the list and out of all that is worked out`() {
        val scale = guest.let { (weights, fats) -> scale(WEIGHT, weights, fats) }
        val seen = scale.seen(Reach.MONTH)
        assertEquals(listOf(62.0, 62.2), seen.places.filter { it in scale.leftOut }.map { scale.rows[it].value })
        assertEquals(2, seen.leftOut)
        assertEquals(12, seen.places.size)
        assertEquals(80.0, seen.now!!.trend, 1e-9)
        assertEquals(80.0, seen.lowest!!.value, 0.0)
        assertEquals("one of the days has another weighing, which counts", 10, seen.days)
        assertEquals("and so is its fat", 27.0, seen.parts!!.percent, 0.0)
    }

    @Test
    fun `on the page of the fat, one that came with a weighing of somebody else is left out too`() {
        val scale = guest.let { (weights, fats) -> scale(BODY_FAT, weights, fats) }
        assertEquals(listOf(33.0, 33.2), scale.leftOut.map { scale.rows[it].value })
        assertEquals(27.0, scale.seen(Reach.MONTH).now!!.trend, 1e-9)
        assertEquals(10, scale.seen(Reach.MONTH).days)
        assertEquals(2, scale.seen(Reach.MONTH).leftOut)
    }

    @Test
    fun `a period tells how many of its own were left out`() {
        val scale = scale(WEIGHT, listOf(kg(40, 62.0)) + (0..49).map { kg(it, 80.0, minute = 30) })
        assertEquals(listOf(0, 1, 1), Reach.entries.map { scale.seen(it).leftOut })
    }

    @Test
    fun `a fat without a weight beside it is believed`() {
        val scale = scale(BODY_FAT, listOf(kg(2, 62.0, hour = 20)) + (0..9).map { kg(it, 80.0) }, listOf(fat(2, 33.0, hour = 20, minute = 2), fat(0, 27.0)))
        assertEquals(emptySet<Int>(), scale.leftOut)
    }

    // ------------------------------------------------------------------ The fat of each weighing

    @Test
    fun `the fat of a weighing is the one of the same minute`() {
        val scale = scale(WEIGHT, listOf(kg(0, 80.0), kg(1, 80.1), kg(2, 80.2)), listOf(fat(0, 27.0, second = 59), fat(1, 27.1, minute = 1), fat(2, 27.2, minute = 2)))
        assertEquals(listOf(27.0, 27.1, null), scale.rows.indices.map(scale::fatWith))
    }

    @Test
    fun `of two in the same minute it is the nearer one, and when both are as near nobody knows`() {
        val near = scale(WEIGHT, listOf(kg(0, 80.0), kg(0, 62.0, second = 40)), listOf(fat(0, 27.0, second = 5), fat(0, 33.0, second = 41)))
        assertEquals(listOf(62.0 to 33.0, 80.0 to 27.0), near.rows.indices.map { near.rows[it].value to near.fatWith(it) })
        val same = scale(WEIGHT, listOf(kg(0, 80.0), kg(0, 62.0)), listOf(fat(0, 27.0), fat(0, 33.0)))
        assertEquals(listOf(null, null), same.rows.indices.map(same::fatWith))
        val twice = scale(WEIGHT, listOf(kg(0, 80.0)), listOf(fat(0, 27.0), fat(0, 27.0)))
        assertEquals("the same one written twice is known", 27.0, twice.fatWith(0)!!, 0.0)
    }

    @Test
    fun `two on the own scale within the same minute each keep their fat`() {
        // The scale tells no seconds, but both numbers of a weighing come from the same line of the database.
        fun both(id: String, kg: Double, percent: Double) = ExternalRow(id, WEIGHT, seconds(0), seconds(0), null, kg, app = own) to ExternalRow(id, BODY_FAT, seconds(0), seconds(0), null, percent, app = own)
        val (one, two) = both("1", 80.0, 27.0) to both("2", 62.0, 33.0)
        val scale = scale(WEIGHT, listOf(one.first, two.first), listOf(two.second, one.second))
        assertEquals(listOf(80.0 to 27.0, 62.0 to 33.0), scale.rows.indices.map { scale.rows[it].value to scale.fatWith(it) })
    }

    @Test
    fun `where nobody knows whose of two weighings a fat is, and one is somebody else's, it is left out`() {
        val usual = (1..9).map { kg(it, 80.0) } to (1..9).map { fat(it, 27.0) }
        val scale = scale(BODY_FAT, usual.first + kg(0, 80.0) + kg(0, 62.0), usual.second + fat(0, 27.0) + fat(0, 33.0))
        assertEquals(listOf(27.0, 33.0), scale.leftOut.map { scale.rows[it].value }.sorted())
    }

    // ------------------------------------------------------------------ The days

    @Test
    fun `a period has its records, also those of a clock ahead of the phone's`() {
        val scale = scale(WEIGHT, listOf(kg(-1, 80.0, hour = 0, minute = 5), kg(-1, 80.1, hour = 6), kg(0, 80.2), kg(28, 80.3), kg(29, 80.4), kg(400, 80.5)))
        val month = scale.seen(Reach.MONTH)
        // Tomorrow at six is already another day, so the month ends there; five past midnight still belongs to today.
        assertEquals(listOf(80.1, 80.0, 80.2, 80.3), month.places.map { scale.rows[it].value })
        assertEquals(3, month.days)
        assertEquals(today.plusDays(1).toEpochDay(), month.points.last()!!.to)
        assertEquals(5, scale.seen(Reach.YEAR).places.size)
    }

    @Test
    fun `the day is that of the place where it was taken`() {
        // Half past one in the morning in Lisbon, when it is half past ten in the evening of the day before here.
        val away = ExternalRow("a", WEIGHT, seconds(1, 22, 30), seconds(1, 22, 30), 0, 80.0, app = own)
        val scale = scale(WEIGHT, listOf(away))
        assertEquals("before four it is still the day before there", today.minusDays(1), scale.seen(Reach.MONTH).now!!.day)
        val later = scale(WEIGHT, listOf(away.copy(start = seconds(0, 1, 30))))
        assertEquals("four and a half there", today, later.seen(Reach.MONTH).now!!.day)
    }

    @Test
    fun `a period without any has nothing to tell, and the page still has the last one`() {
        val scale = scale(WEIGHT, listOf(kg(40, 80.0), kg(60, 81.0)))
        val month = scale.seen(Reach.MONTH)
        assertEquals(emptyList<Int>(), month.places)
        assertNull(month.now)
        assertNull(month.change)
        assertNull(month.lowest)
        assertNull(month.parts)
        assertTrue(month.points.all { it == null })
        assertEquals(2, scale.seen(Reach.QUARTER).places.size)
        assertEquals(80.0, scale.rows.first().value, 0.0)
    }

    /** Another app may keep more than the tenth that the page tells. */
    @Test
    fun `the lowest and the highest are of a day's figure, the latest of those that are told the same`() {
        val scale = scale(WEIGHT, listOf(kg(40, 79.0), kg(9, 80.0), kg(9, 82.5, hour = 21), kg(7, 81.04), kg(5, 80.04), kg(3, 81.0), kg(1, 80.6)))
        val seen = scale.seen(Reach.MONTH)
        assertEquals(80.04 to today.minusDays(5), seen.lowest!!.let { it.value to it.day })
        assertEquals("not the evening's 82.5", 81.0 to today.minusDays(3), seen.highest!!.let { it.value to it.day })
        assertEquals("the first of the period", today.minusDays(9), seen.first!!.day)
    }

    @Test
    fun `without a weight in the period there are no kilos of fat, also where an app wrote the fat alone`() {
        val scale = scale(WEIGHT, listOf(kg(31, 80.0), kg(45, 81.0)), listOf(10, 20, 31, 45).map { fat(it, 27.0) })
        assertNull(scale.seen(Reach.MONTH).parts)
        assertNull(scale.seen(Reach.MONTH).partsChange)
        assertNotNull("with one in it there are", scale.seen(Reach.QUARTER).parts)
    }

    // ------------------------------------------------------------------ What changed

    /** Every day of a third of a year, up to today. */
    private val falling = (0..130).map { kg(it, 80 + it * 0.05) } to (0..130).map { fat(it, 27 + it * 0.04) }

    @Test
    fun `each period has its own change, by the account of the trend`() {
        val scale = falling.let { (weights, fats) -> scale(WEIGHT, weights, fats) }
        val days = ScaleTrend.days(falling.first.map { ScaleTrend.Reading(java.time.Instant.ofEpochSecond(it.start).atZone(here).toLocalDateTime(), it.value) })
        for (reach in Reach.entries) assertEquals(reach.name, ScaleTrend.change(days, today, reach.days), scale.seen(reach).change)
        assertEquals(today.minusDays(29), scale.seen(Reach.MONTH).change!!.from.day)
        assertFalse("1.4 kg may be water", scale.seen(Reach.MONTH).changed)
        assertTrue("4.4 kg are not", scale.seen(Reach.QUARTER).changed)
        assertEquals(1.6, scale.seen(Reach.MONTH).margin!!, 0.0)
        assertEquals(1.7, scale.seen(Reach.QUARTER).margin!!, 0.0)
        assertNotNull(scale.seen(Reach.QUARTER).partsChange)
        assertEquals(scale.seen(Reach.QUARTER).parts!!.fat, scale.seen(Reach.QUARTER).partsChange!!.to.fat, 0.0)
    }

    @Test
    fun `on the page of the fat the change is in points, with the margin of the scale`() {
        val scale = falling.let { (weights, fats) -> scale(BODY_FAT, weights, fats) }
        assertEquals(27.0, scale.rows.first().value, 0.0)
        assertEquals(2.6, scale.seen(Reach.QUARTER).margin!!, 0.0)
        assertFalse(scale.seen(Reach.MONTH).changed)
        assertTrue(scale.seen(Reach.QUARTER).changed)
        assertNull("the kilos are on the page of the weight", scale.seen(Reach.QUARTER).parts)
        assertNull(scale.seen(Reach.QUARTER).partsChange)
    }

    @Test
    fun `without a second end there is no change and no margin`() {
        val seen = scale(WEIGHT, listOf(kg(0, 80.0), kg(3, 80.2))).seen(Reach.YEAR)
        assertNull(seen.change)
        assertNull(seen.margin)
        assertFalse(seen.changed)
    }

    /** How fast, from a change of [kilos] in that many [days]. */
    private fun pace(kilos: Double, days: Int): Pair<Double, Boolean>? {
        fun day(back: Int, trend: Double) = ScaleTrend.Day(today.minusDays(back.toLong()), trend, trend, firm = true)
        return ScaleTrend.Change(day(days, 80.0), day(0, 80.0 + kilos)).pace?.let { it.kilos to it.monthly }
    }

    @Test
    fun `the pace is told by the week and, over more than four months, by the month`() {
        assertEquals(0.6 to false, pace(-2.6, 29))
        assertEquals("up or down, the sign is with the change", 0.6 to false, pace(2.6, 29))
        assertEquals(0.2 to false, pace(-3.0, 120))
        assertEquals(0.8 to true, pace(-3.0, 121))
        assertEquals(0.6 to true, pace(-7.3, 364))
        assertNull("less than fifty grams a week", pace(-0.8, 120))
    }

    @Test
    fun `there is a trend from the second day on, whatever the period`() {
        assertFalse(scale(WEIGHT, listOf(kg(0, 80.0))).hasTrend)
        assertFalse("twice on the same day", scale(WEIGHT, listOf(kg(0, 80.0), kg(0, 80.6, hour = 19))).hasTrend)
        assertTrue(scale(WEIGHT, listOf(kg(0, 80.0), kg(1, 80.2))).hasTrend)
        assertTrue("of long before the period", scale(WEIGHT, listOf(kg(0, 80.0), kg(80, 83.0))).hasTrend)
    }

    @Test
    fun `the chart of a year has weeks and that of a month days`() {
        val scale = falling.let { (weights, fats) -> scale(WEIGHT, weights, fats) }
        assertEquals(listOf(30, 90, 52), Reach.entries.map { scale.seen(it).points.size })
        assertEquals(80.0, scale.seen(Reach.MONTH).points.last()!!.value, 1e-9)
        assertEquals("the average of seven days", 80.15, scale.seen(Reach.YEAR).points.last()!!.value, 1e-9)
        assertEquals(scale.seen(Reach.MONTH).now!!.trend, scale.seen(Reach.MONTH).points.last()!!.second!!, 1e-12)
    }
}
