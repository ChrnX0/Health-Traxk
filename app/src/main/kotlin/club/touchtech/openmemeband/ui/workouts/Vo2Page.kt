package club.touchtech.openmemeband.ui.workouts

import club.touchtech.openmemeband.health.HealthStore.Vo2
import club.touchtech.openmemeband.health.WeeklyExerciseStore.Answer
import club.touchtech.openmemeband.protocol.activity.RestingVo2
import club.touchtech.openmemeband.protocol.activity.Training
import club.touchtech.openmemeband.protocol.activity.Training.Vo2Rating
import club.touchtech.openmemeband.protocol.features.UserProfile
import java.time.Instant
import java.time.LocalDate
import java.time.Period
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.roundToInt

/** What was measured in a [month], the oldest first, and the [mean] that is told of it; null while there is none to tell. */
internal data class MonthDots(val month: YearMonth, val values: List<Int>, val mean: Int?)

/** The whole numbers that get a [rating]: from [least] to [most], and with no end below the first of them or above the last. */
internal data class Vo2Class(val rating: Vo2Rating, val least: Int?, val most: Int?)

/** The ratings of people of these [ages]: the person's [own], or the nearest where nobody of their age was measured. They stand [here]. */
internal data class Vo2Classes(val ages: IntRange, val own: Boolean, val all: List<Vo2Class>, val here: Set<Vo2Rating>)

/** Everything that the page of the VO₂ max is told by. */
internal data class Vo2Page(
    /** Every one there is, the newest first. */
    val values: List<Vo2>,
    val profile: UserProfile?,
    /** The heart rate at rest that is usual now, or the last one measured while there is no usual. */
    val resting: Int?,
    val answer: Answer?,
    val today: LocalDate,
    val zone: ZoneId,
) {
    /** What there is no estimate without, in the order it is asked for. */
    enum class Missing { PROFILE, AGE, EXERCISE, RESTING, NUMBERS }

    val latest: Vo2? = values.firstOrNull()

    private fun age(on: LocalDate): Int? = profile?.let { Period.between(it.birthday, on).years }

    val estimate: RestingVo2.Range? = profile?.let { p ->
        if (resting == null || answer == null) null else RestingVo2.of(Period.between(p.birthday, today).years, p.sex, p.heightCm, p.weightKg.toDouble(), resting, answer.exercise)
    }

    val missing: Missing? = when {
        estimate != null -> null
        profile == null -> Missing.PROFILE
        age(today) !in RestingVo2.AGES -> Missing.AGE
        answer == null -> Missing.EXERCISE
        resting == null -> Missing.RESTING
        else -> Missing.NUMBERS
    }

    fun day(value: Vo2): LocalDate = Instant.ofEpochSecond(value.time).atZone(zone).toLocalDate()

    /** How [value] stands among people of the same sex and of the age that the person had then. */
    fun rating(value: Vo2): Vo2Rating? = profile?.let { Training.vo2Rating(value.value, Period.between(it.birthday, day(value)).years, it.sex) }

    /** By the age on the day of the latest value, so that its rating is the one marked; without one, by the age of today. */
    val classes: Vo2Classes? = profile?.let { p ->
        val age = Period.between(p.birthday, latest?.let(::day) ?: today).years
        val starts = Training.vo2Starts(age, p.sex)
        val here = latest?.let { it.value..it.value } ?: estimate?.let { it.least..it.most }
        Vo2Classes(
            ages = Training.vo2Ages(age),
            own = age in Training.vo2Ages(age),
            all = Vo2Rating.entries.mapIndexed { i, rating -> Vo2Class(rating, starts.getOrNull(i - 1), starts.getOrNull(i)?.minus(1)) }.asReversed(),
            here = here?.mapTo(LinkedHashSet()) { Training.vo2Rating(it, age, p.sex) }.orEmpty(),
        )
    }

    /** The last twelve, today's the last of them. */
    val months: List<MonthDots> = values.groupBy { YearMonth.from(day(it)) }.let { found ->
        (MONTHS - 1L downTo 0L).map { back ->
            val month = YearMonth.from(today).minusMonths(back)
            val those = found[month].orEmpty().map { it.value }.asReversed()
            MonthDots(month, those, those.takeIf { it.isNotEmpty() }?.average()?.roundToInt())
        }
    }
}
