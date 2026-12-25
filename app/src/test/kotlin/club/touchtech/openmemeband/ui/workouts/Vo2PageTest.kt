package club.touchtech.openmemeband.ui.workouts

import club.touchtech.openmemeband.health.HealthStore.Vo2
import club.touchtech.openmemeband.health.WeeklyExerciseStore.Answer
import club.touchtech.openmemeband.protocol.activity.RestingVo2
import club.touchtech.openmemeband.protocol.activity.RestingVo2.Exercise
import club.touchtech.openmemeband.protocol.activity.Training.Vo2Rating
import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.ui.workouts.Vo2Page.Missing
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Vo2PageTest {
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val today = LocalDate.of(2026, 12, 25)
    private val man = UserProfile(heightCm = 178, weightKg = 82f, birthday = LocalDate.of(1980, 12, 20), sex = 1)
    private val page = Vo2Page(emptyList(), man, resting = 58, Answer(Exercise.UP_TO_AN_HOUR, today), today, zone)

    private fun at(day: LocalDate) = day.atTime(18, 30).atZone(zone).toEpochSecond()

    private fun measured(vararg values: Pair<LocalDate, Int>) = page.copy(values = values.map { (day, value) -> Vo2(at(day), value) }.sortedByDescending { it.time })

    @Test
    fun `the estimate is that of the person's own numbers, on the day of today`() {
        assertEquals(RestingVo2.Range(34, 44), page.estimate)
        assertEquals("a year older", RestingVo2.of(47, 1, 178, 82.0, 58, Exercise.UP_TO_AN_HOUR), page.copy(today = LocalDate.of(2027, 12, 20)).estimate)
        assertNull(page.missing)
    }

    @Test
    fun `without an estimate it says the first thing that is missing`() {
        val nothing = page.copy(profile = null, resting = null, answer = null)
        assertEquals(Missing.PROFILE, nothing.missing)
        assertEquals("no answer would help a child", Missing.AGE, nothing.copy(profile = man.copy(birthday = today.minusYears(19))).missing)
        assertEquals(Missing.AGE, nothing.copy(profile = man.copy(birthday = today.minusYears(71))).missing)
        assertEquals("what the person can do now comes before what takes a night", Missing.EXERCISE, nothing.copy(profile = man).missing)
        assertEquals(Missing.RESTING, page.copy(resting = null).missing)
        assertEquals("nobody's numbers", Missing.NUMBERS, page.copy(profile = man.copy(heightCm = 100, weightKg = 200f)).missing)
        for (one in listOf(nothing, page.copy(resting = null), page.copy(answer = null))) assertNull(one.estimate)
    }

    @Test
    fun `a value is rated by the age on its day`() {
        // The 50th birthday was in June: the ratings of the fifties begin lower.
        val fifty = page.copy(profile = man.copy(birthday = LocalDate.of(1976, 6, 1)))
        assertEquals(Vo2Rating.GOOD, fifty.rating(Vo2(at(LocalDate.of(2026, 5, 31)), 45)))
        assertEquals(Vo2Rating.EXCELLENT, fifty.rating(Vo2(at(LocalDate.of(2026, 6, 1)), 45)))
        assertNull(page.copy(profile = null).rating(Vo2(at(today), 45)))
    }

    @Test
    fun `the ratings are told with the numbers of each, the best first`() {
        val classes = page.classes!!
        assertEquals(40..49, classes.ages)
        assertEquals(
            listOf(
                Vo2Class(Vo2Rating.SUPERIOR, 53, null), Vo2Class(Vo2Rating.EXCELLENT, 47, 52), Vo2Class(Vo2Rating.GOOD, 43, 46), Vo2Class(Vo2Rating.FAIR, 39, 42),
                Vo2Class(Vo2Rating.POOR, null, 38),
            ),
            classes.all,
        )
        assertNull(page.copy(profile = null).classes)
    }

    @Test
    fun `the person stands in the rating of the latest value, and in all that the estimate touches while there is none`() {
        // From 34 to 44.
        assertEquals(setOf(Vo2Rating.POOR, Vo2Rating.FAIR, Vo2Rating.GOOD), page.classes!!.here)
        val measured = measured(today.minusDays(1) to 47, today.minusDays(9) to 38)
        assertEquals(setOf(Vo2Rating.EXCELLENT), measured.classes!!.here)
        assertEquals(emptySet<Vo2Rating>(), page.copy(answer = null).classes!!.here)
    }

    /** Or the page would say "good for your age" over a table where the number is excellent. */
    @Test
    fun `the ratings are those of the age on the day of the latest value`() {
        val old = measured(LocalDate.of(2020, 12, 19) to 45)
        assertEquals("39 on that day", 30..39, old.classes!!.ages)
        assertEquals(setOf(old.rating(old.latest!!)), old.classes!!.here)
        assertEquals("whoever is out of the table gets the nearest", 20..29, page.copy(profile = man.copy(birthday = today.minusYears(16))).classes!!.ages)
        assertEquals(false, page.copy(profile = man.copy(birthday = today.minusYears(16))).classes!!.own)
        assertEquals(true, page.classes!!.own)
    }

    @Test
    fun `the last twelve months hold the values of each, the oldest first, and their mean`() {
        val months = measured(
            LocalDate.of(2026, 12, 25) to 46, LocalDate.of(2026, 12, 1) to 43, LocalDate.of(2026, 3, 31) to 44, LocalDate.of(2026, 1, 1) to 42, LocalDate.of(2025, 12, 31) to 60,
        ).months
        assertEquals(12, months.size)
        assertEquals(YearMonth.of(2026, 1), months.first().month)
        assertEquals(MonthDots(YearMonth.of(2026, 1), listOf(42), 42), months.first())
        assertEquals(MonthDots(YearMonth.of(2026, 2), emptyList(), null), months[1])
        assertEquals(MonthDots(YearMonth.of(2026, 3), listOf(44), 44), months[2])
        assertEquals("44.5 is told as 45", MonthDots(YearMonth.of(2026, 12), listOf(43, 46), 45), months.last())
    }
}
