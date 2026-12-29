package club.touchtech.openmemeband.protocol.hometest

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * How long somebody stands on one leg, and where that is among other people of their age.
 *
 * The test is that of Springer and others (2007, https://doi.org/10.1519/00139143-200704000-00003), done with the phone held against the chest: barefoot,
 * arms crossed, the free foot near the other ankle and not touching it, eyes on a spot straight ahead or closed. It ends when the free foot or the other one
 * moves, when the arms open, or when closed eyes open. The best of three tries counts. Which leg it is makes no difference to healthy people (Schorderet and
 * others, 2021, https://doi.org/10.1016/j.gaitpost.2020.11.008).
 */
public object OneLegStand {
    public enum class Eyes { OPEN, CLOSED }

    public enum class Leg { LEFT, RIGHT }

    /** A try ends here, for the people whom [place] compares with were stopped by then. */
    public const val LONGEST_S: Int = 60

    /** The ages, in whole years, that [place] knows. */
    public val COMPARED_AGES: IntRange = 45..85

    /**
     * How many in 100 people hold for less time: from [least] to [most], by fives. They are the same number unless the study tells no more: fewer than five do
     * worse than the lowest time it gives, and nobody knows how long those would have held whom it stopped after a minute.
     */
    public data class Place(public val least: Int, public val most: Int)

    /** What healthy people of these [ages] held, on average, in the best of three tries that were stopped after [STOPPED_S] seconds. */
    public data class Average(public val ages: IntRange, public val seconds: Double)

    /** When the tries behind an [Average] were stopped. */
    public const val STOPPED_S: Int = 45

    /**
     * Where a try of so many [seconds] with open eyes stands among people of the same sex (1 for men and 2 for women, as in UserProfile) and age. From 25,470
     * people in Canada who had no difficulty in moving: Mayhew and others, 2023, https://doi.org/10.1093/ageing/afad054, tables 5 and 6 of the appendix. They
     * stood without shoes, hands on the hips or at the sides, and their better leg counted. Null for anybody whom the study doesn't tell of.
     */
    public fun place(seconds: Double, sex: Int, ageYears: Int): Place? {
        if (ageYears !in COMPARED_AGES) return null
        val marks = when (sex) { 1 -> MEN; 2 -> WOMEN; else -> null }?.get(ageYears - COMPARED_AGES.first) ?: return null
        val at = marks.indexOfLast { it <= seconds }
        return when (at) {
            -1 -> Place(0, SHARES.first())
            marks.lastIndex -> Place(SHARES[at], SHARES[at + 1])
            else -> {
                val share = SHARES[at] + (SHARES[at + 1] - SHARES[at]) * (seconds - marks[at]) / (marks[at + 1] - marks[at])
                (share / STEP).roundToInt().let { Place(STEP * it, STEP * it) }
            }
        }
    }

    /**
     * By Springer and others (2007), who measured 549 people. Men and women did alike. With closed eyes the times differ as much as they are long (15.2 seconds
     * from 18 to 39 years, with a standard deviation of 13.3): a few people hold for very long, and to be under the average is nothing odd.
     */
    public fun average(eyes: Eyes, ageYears: Int): Average? = AVERAGES.getValue(eyes).firstOrNull { ageYears in it.ages }

    /**
     * How many in 100 people of this age couldn't stand on one leg for ten seconds, in three tries: Araújo and others, 2022,
     * https://doi.org/10.1136/bjsports-2021-105360, 1,702 people from 51 to 75 years. Null at any other age.
     */
    public fun unableToHoldTen(ageYears: Int): Int? = UNABLE.firstOrNull { ageYears in it.first }?.second

    /**
     * Whether two times of the same person are further apart than chance alone puts them: 24.1 seconds, as measured in 25 people from 60 to 89 years (Goldberg
     * and others, 2011, https://doi.org/10.1016/j.gaitpost.2011.02.020). Nobody measured it in younger people. In tenths, as the times are kept.
     */
    public fun differ(before: Double, now: Double): Boolean = (abs(now - before) * 10).roundToInt() >= (BY_CHANCE_S * 10).roundToInt()

    public const val BY_CHANCE_S: Double = 24.1

    private const val STEP = 5
    private val SHARES = listOf(5, 10, 20, 25, 50, 75, 80, 90, 95)

    private val AVERAGES = mapOf(
        Eyes.OPEN to listOf(44.7, 41.9, 41.2, 32.1, 21.5, 9.4),
        Eyes.CLOSED to listOf(15.2, 12.7, 8.3, 4.4, 3.1, 1.9),
    ).mapValues { (_, seconds) -> listOf(18..39, 40..49, 50..59, 60..69, 70..79, 80..99).zip(seconds, ::Average) }

    private val UNABLE = listOf(51..55 to 5, 56..60 to 8, 61..65 to 18, 66..70 to 37, 71..75 to 54)

    /**
     * For each year of [COMPARED_AGES], the seconds that so many in 100 as [SHARES] tells don't reach. Those who were stopped are left out, so a year has as
     * many of the times as were under a minute. The study fitted each share by itself, and at the oldest ages the lines cross: put in order, as here, they
     * say how the times are spread all the same.
     */
    private fun table(years: String): List<List<Double>> =
        years.split(',').map { year -> year.trim().split(' ').map(String::toDouble).sorted() }.also { check(it.size == COMPARED_AGES.count()) }

    private val MEN = table(
        """
        15.7 45.5, 14.9 42.2 59.7, 14.1 38.8 59.4, 13.3 35.5 59.0, 12.5 32.2 58.7,
        11.7 28.8 58.4, 10.9 25.5 55.0, 10.2 22.2 51.5, 9.4 20.2 48.0 59.9, 8.6 18.2 44.6 56.2,
        7.8 16.2 41.1 52.5, 7.0 14.9 37.6 48.8, 6.2 13.7 34.2 45.1, 5.4 12.5 30.7 41.4, 4.6 11.5 27.2 37.7,
        4.4 10.4 23.8 34.1, 4.2 9.3 21.5 30.4, 4.0 8.3 19.2 26.7, 3.8 7.2 16.9 23.0 59.3, 3.6 6.2 14.7 19.3 55.8,
        3.5 5.7 13.5 17.7 52.4, 3.4 5.2 12.4 16.1 48.9, 3.3 4.8 11.3 14.4 45.5, 3.1 4.5 10.2 12.8 42.0, 3.0 4.3 9.4 11.9 38.6,
        2.9 4.1 8.7 11.0 35.1, 2.8 3.9 8.0 10.1 31.7, 2.6 3.8 7.2 9.2 28.2 56.4, 2.5 3.6 6.5 8.3 24.8 52.8, 2.4 3.4 5.8 7.5 21.4 49.2,
        2.3 3.2 5.4 6.6 18.3 45.6 55.4, 2.1 3.1 5.0 6.1 16.1 42.1 50.7, 2.0 2.9 4.6 5.6 14.5 38.5 46.1, 1.9 2.7 4.2 5.1 12.9 34.9 41.5 57.7, 1.8 2.5 3.8 4.6 11.4 31.3 36.9 55.3,
        1.6 2.4 3.4 4.1 9.8 27.7 32.3 53.0, 1.5 2.2 3.0 3.6 8.2 24.1 27.7 50.7, 1.4 2.0 2.6 3.1 6.6 20.5 23.1 48.3, 1.2 1.9 2.2 2.7 5.0 16.9 18.5 46.0, 1.1 1.7 1.8 2.2 3.5 13.4 13.9 43.7,
        1.0 1.5 1.4 1.7 1.9 9.8 9.3 41.3
        """,
    )

    private val WOMEN = table(
        """
        11.8 27.9, 11.4 27.0 57.6, 11.0 26.1 55.2, 10.6 25.1 52.8, 10.2 24.2 50.4,
        9.8 23.3 48.1, 9.4 22.4 45.7, 9.0 21.4 43.3 59.5, 8.6 20.1 40.9 55.8, 8.2 18.9 38.5 52.1,
        7.8 17.6 36.1 48.4, 7.3 16.3 33.7 44.7, 6.9 15.0 31.3 41.0, 6.5 13.7 28.9 37.3, 6.1 12.4 26.6 33.6,
        5.7 11.1 24.2 29.9, 5.3 9.8 21.8 26.2 59.0, 4.9 9.0 19.4 23.3 55.5, 4.5 8.2 17.0 20.3 52.0, 4.1 7.3 14.6 17.4 48.4,
        3.8 6.5 12.4 15.3 44.9, 3.7 5.7 10.2 13.1 41.4, 3.5 4.9 8.8 12.1 37.8, 3.3 4.6 8.4 11.1 34.3, 3.2 4.4 7.9 10.1 30.8 59.6,
        3.0 4.1 7.5 9.1 27.2 56.2, 2.8 3.8 7.0 8.3 23.7 52.8 59.8, 2.7 3.6 6.6 7.7 20.2 49.4 56.4, 2.5 3.3 6.2 7.2 17.3 46.1 52.9, 2.3 3.1 5.7 6.7 14.8 42.7 49.4,
        2.2 2.9 5.3 6.1 13.7 39.3 45.9, 2.0 2.7 4.8 5.6 12.7 35.9 42.4 59.1, 1.8 2.6 4.4 5.1 11.6 32.5 38.9 57.4, 1.7 2.4 4.0 4.5 10.5 29.1 35.4 55.6, 1.5 2.2 3.5 4.1 9.4 25.7 32.0 53.9,
        1.4 2.0 3.1 3.7 8.4 22.3 28.5 52.1, 1.2 1.9 2.6 3.3 7.3 18.9 25.0 50.4, 1.0 1.7 2.2 2.9 6.2 15.5 21.5 48.6, 0.9 1.5 1.8 2.5 5.1 12.2 18.0 46.9, 0.7 1.4 1.3 2.1 4.1 8.8 14.5 45.1,
        0.5 1.2 0.9 1.7 3.0 5.4 11.0 43.4
        """,
    )
}
