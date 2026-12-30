package club.touchtech.openmemeband.protocol.hometest

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * How long somebody takes to stand up from a chair five times, and where that is among other people of their age.
 *
 * As Mayhew and others measured it (2023, https://doi.org/10.1093/ageing/afad054): arms across the chest, a chair 47 cm high, as quickly as one can, from
 * "go" until one stands fully the fifth time. It tells of the strength and power of the legs.
 */
public object ChairStand {
    public const val RISES: Int = 5

    /** The ages, in whole years, that [place] knows. */
    public val COMPARED_AGES: IntRange = 45..85

    /** How many in 100 people take longer: from [least] to [most], the same number unless the study tells no more. */
    public data class Place(public val least: Int, public val most: Int)

    /**
     * Among 25,046 people in Canada of the same sex (1 for men and 2 for women, as in UserProfile) and age who had no difficulty in moving: tables 7 and 8
     * of the appendix. Null for anybody whom the study doesn't tell of.
     */
    public fun place(seconds: Double, sex: Int, ageYears: Int): Place? {
        if (ageYears !in COMPARED_AGES) return null
        val marks = when (sex) { 1 -> MEN; 2 -> WOMEN; else -> null }?.get(ageYears - COMPARED_AGES.first) ?: return null
        val at = marks.indexOfLast { it <= seconds }
        return when (at) {
            -1 -> Place(100 - SHARES.first(), 100)
            marks.lastIndex -> if (seconds > marks[at]) Place(0, 100 - SHARES.last()) else Place(100 - SHARES.last(), 100 - SHARES.last())
            else -> {
                val quicker = SHARES[at] + (SHARES[at + 1] - SHARES[at]) * (seconds - marks[at]) / (marks[at + 1] - marks[at])
                (100 - STEP * (quicker / STEP).roundToInt()).let { Place(it, it) }
            }
        }
    }

    /**
     * Whether it took longer than what the European consensus on sarcopenia calls low muscle strength: more than 15 seconds for the five
     * (Cruz-Jentoft and others, 2019, https://doi.org/10.1093/ageing/afy169).
     */
    public fun weak(seconds: Double): Boolean = seconds > WEAK_S

    public const val WEAK_S: Int = 15

    /**
     * Whether two times of the same person are further apart than chance alone puts them: 2.5 seconds, as measured in 29 women of about 74 years
     * (Goldberg and others, 2012, https://doi.org/10.1007/BF03325265). In tenths, as the times are kept.
     */
    public fun differ(before: Double, now: Double): Boolean = (abs(now - before) * 10).roundToInt() >= (BY_CHANCE_S * 10).roundToInt()

    public const val BY_CHANCE_S: Double = 2.5

    private const val STEP = 5

    /** So many in 100 take less time than each of the marks of a year. */
    private val SHARES = listOf(5, 10, 20, 25, 50, 75, 80, 90, 95)

    private fun table(years: String): List<List<Double>> =
        years.split(',').map { year -> year.trim().split(' ').map(String::toDouble) }.also { check(it.size == COMPARED_AGES.count()) }

    private val MEN = table(
        """
        7.3 8.2 9.3 9.7 11.5 13.8 14.2 15.8 17.5, 7.4 8.2 9.3 9.8 11.6 13.8 14.3 15.8 17.6, 7.4 8.3 9.4 9.8 11.6 13.9 14.3 15.9 17.6, 7.5 8.3 9.5 9.9 11.7 13.9 14.4 16.0 17.7,
        7.5 8.4 9.5 10.0 11.8 14.0 14.5 16.1 17.7, 7.6 8.4 9.6 10.0 11.8 14.1 14.6 16.2 17.8, 7.6 8.5 9.6 10.1 11.9 14.1 14.6 16.2 17.8, 7.7 8.6 9.7 10.1 12.0 14.2 14.7 16.3 17.8,
        7.7 8.6 9.7 10.2 12.0 14.2 14.8 16.4 17.9, 7.7 8.7 9.8 10.3 12.1 14.3 14.8 16.5 17.9, 7.8 8.7 9.9 10.3 12.2 14.3 14.9 16.6 18.0, 7.8 8.8 9.9 10.4 12.2 14.4 15.0 16.7 18.0,
        7.9 8.8 10.0 10.4 12.3 14.5 15.1 16.7 18.1, 7.9 8.9 10.0 10.5 12.4 14.5 15.1 16.8 18.1, 8.0 8.9 10.1 10.6 12.4 14.6 15.2 16.9 18.2, 8.0 9.0 10.2 10.6 12.5 14.6 15.3 17.0 18.2,
        8.1 9.1 10.2 10.7 12.6 14.7 15.3 17.1 18.3, 8.1 9.1 10.3 10.7 12.6 14.8 15.4 17.2 18.5, 8.2 9.2 10.3 10.8 12.7 14.9 15.5 17.3 18.6, 8.2 9.2 10.4 10.8 12.8 15.0 15.6 17.4 18.7,
        8.3 9.3 10.4 10.9 12.9 15.1 15.7 17.5 18.9, 8.3 9.3 10.5 11.0 12.9 15.2 15.8 17.6 19.0, 8.4 9.4 10.6 11.0 13.0 15.2 15.9 17.7 19.1, 8.4 9.4 10.6 11.1 13.1 15.3 16.0 17.8 19.3,
        8.5 9.5 10.7 11.1 13.2 15.4 16.1 17.9 19.4, 8.5 9.5 10.7 11.2 13.2 15.5 16.2 18.0 19.5, 8.6 9.6 10.8 11.3 13.3 15.6 16.3 18.1 19.6, 8.6 9.7 10.8 11.3 13.4 15.7 16.3 18.2 19.8,
        8.7 9.7 10.9 11.4 13.5 15.8 16.4 18.3 19.9, 8.7 9.8 11.0 11.4 13.5 15.9 16.5 18.4 20.0, 8.8 9.8 11.0 11.5 13.6 16.0 16.6 18.5 20.2, 8.8 9.9 11.1 11.6 13.7 16.1 16.7 18.6 20.3,
        8.9 9.9 11.1 11.6 13.8 16.2 16.8 18.7 20.4, 8.9 10.0 11.2 11.7 13.8 16.2 16.9 18.8 20.5, 9.0 10.0 11.2 11.7 13.9 16.3 17.0 18.9 20.7, 9.0 10.1 11.3 11.8 14.0 16.4 17.1 19.0 20.8,
        9.1 10.1 11.4 11.9 14.1 16.5 17.2 19.1 20.9, 9.1 10.2 11.4 11.9 14.1 16.6 17.3 19.2 21.1, 9.2 10.3 11.5 12.0 14.2 16.7 17.4 19.3 21.2, 9.2 10.3 11.5 12.0 14.3 16.8 17.5 19.4 21.3,
        9.3 10.4 11.6 12.1 14.4 16.9 17.5 19.5 21.5
        """,
    )

    private val WOMEN = table(
        """
        7.2 8.1 9.2 9.6 11.4 13.5 14.0 15.5 17.3, 7.3 8.2 9.3 9.7 11.4 13.6 14.1 15.6 17.4, 7.3 8.3 9.3 9.7 11.5 13.7 14.2 15.7 17.5, 7.4 8.3 9.4 9.8 11.6 13.8 14.3 15.8 17.6,
        7.5 8.4 9.5 9.9 11.7 13.9 14.4 15.9 17.6, 7.5 8.5 9.6 10.0 11.8 14.0 14.5 16.0 17.7, 7.6 8.6 9.6 10.1 11.9 14.1 14.6 16.2 17.8, 7.7 8.6 9.7 10.1 12.0 14.2 14.7 16.3 17.9,
        7.8 8.7 9.8 10.2 12.1 14.2 14.8 16.4 18.0, 7.8 8.8 9.9 10.3 12.2 14.3 14.9 16.5 18.0, 7.9 8.8 9.9 10.4 12.2 14.4 15.0 16.6 18.1, 8.0 8.9 10.0 10.5 12.3 14.5 15.1 16.7 18.2,
        8.0 9.0 10.1 10.5 12.4 14.6 15.2 16.8 18.3, 8.1 9.0 10.2 10.6 12.5 14.7 15.3 16.9 18.3, 8.2 9.1 10.3 10.7 12.6 14.8 15.4 17.0 18.4, 8.3 9.2 10.3 10.8 12.7 14.9 15.5 17.2 18.6,
        8.3 9.3 10.4 10.9 12.8 15.0 15.6 17.3 18.8, 8.4 9.3 10.5 10.9 12.9 15.1 15.8 17.4 18.9, 8.5 9.4 10.6 11.0 13.0 15.2 15.9 17.6 19.1, 8.5 9.5 10.6 11.1 13.1 15.3 16.0 17.7 19.3,
        8.6 9.5 10.7 11.2 13.1 15.4 16.1 17.9 19.5, 8.7 9.6 10.8 11.3 13.2 15.5 16.2 18.0 19.7, 8.8 9.7 10.9 11.3 13.3 15.6 16.3 18.2 19.9, 8.8 9.8 11.0 11.4 13.4 15.8 16.5 18.3 20.0,
        8.9 9.8 11.0 11.5 13.5 15.9 16.6 18.4 20.2, 9.0 9.9 11.1 11.6 13.6 16.0 16.7 18.6 20.4, 9.0 10.0 11.2 11.7 13.7 16.1 16.8 18.7 20.6, 9.1 10.0 11.3 11.7 13.8 16.2 17.0 18.9 20.8,
        9.2 10.1 11.3 11.8 13.9 16.3 17.1 19.0 21.0, 9.3 10.2 11.4 11.9 14.0 16.4 17.2 19.2 21.2, 9.3 10.2 11.5 12.0 14.0 16.5 17.3 19.3 21.4, 9.4 10.3 11.6 12.1 14.1 16.6 17.4 19.5 21.6,
        9.5 10.4 11.7 12.1 14.2 16.7 17.6 19.6 21.7, 9.5 10.5 11.7 12.2 14.3 16.8 17.7 19.8 21.9, 9.6 10.5 11.8 12.3 14.4 17.0 17.8 19.9 22.1, 9.7 10.6 11.9 12.4 14.5 17.1 17.9 20.1 22.3,
        9.7 10.7 12.0 12.5 14.6 17.2 18.1 20.2 22.5, 9.8 10.7 12.0 12.5 14.7 17.3 18.2 20.4 22.7, 9.9 10.8 12.1 12.6 14.8 17.4 18.3 20.5 22.9, 10.0 10.9 12.2 12.7 14.8 17.5 18.4 20.7 23.1,
        10.0 11.0 12.3 12.8 14.9 17.6 18.5 20.8 23.3
        """,
    )
}

/** One test of [ChairStand], made at a Unix second. */
public data class ChairTry(public val at: Long, public val seconds: Double)
