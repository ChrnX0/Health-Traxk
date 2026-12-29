package club.touchtech.openmemeband.protocol.overview

import club.touchtech.openmemeband.protocol.activity.ActiveWeek
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.activity.MetricQuality
import club.touchtech.openmemeband.protocol.activity.SleepNeed
import club.touchtech.openmemeband.protocol.cpap.CpapSummary
import club.touchtech.openmemeband.protocol.discovery.Estimate
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Where a number lies against what is published for adults. */
public enum class Place {
    /** There, whatever the days that nobody measured were like. */
    MET,

    /** Short of it by too little to matter. */
    CLOSE,

    /** Not there, whatever those days were like. */
    MISSED,

    /** Too few days are known to tell. */
    UNKNOWN,
}

/** A number held against what is published for every adult, which is no diagnosis. */
public sealed interface Standing {
    public val area: HealthArea
    public val place: Place

    /** Whether its area is as it should be, or isn't, going by it. */
    public val decides: Boolean get() = true

    /** Whether it is worth the person's attention. */
    public val asks: Boolean get() = decides && place == Place.MISSED

    /** Minutes asleep a night. */
    public data class Sleep(val average: Estimate, override val place: Place) : Standing {
        override val area: HealthArea get() = HealthArea.SLEEP
    }

    /** Active minutes a week, a vigorous one counting as two, on average of the last [weeks] weeks that are over. */
    public data class Activity(val points: Int, val weeks: Int, override val place: Place) : Standing {
        override val area: HealthArea get() = HealthArea.MOVEMENT
    }

    /** Days a week with a strength workout, on average of the last [weeks] weeks that are over. Those that nobody recorded aren't in it, so it decides nothing. */
    public data class Strength(val days: Double, val weeks: Int, override val place: Place) : Standing {
        override val area: HealthArea get() = HealthArea.MOVEMENT
        override val decides: Boolean get() = false
    }

    /** The pressure at home, by the newest seven days with enough readings to tell, or by the last ones where none have. */
    public data class Pressure(val period: HomePressure.Period, val source: String?, override val place: Place) : Standing {
        override val area: HealthArea get() = HealthArea.PRESSURE
    }

    /** On how many of so many [nights] the CPAP was on for long enough. Of [untold] ones nobody knows. */
    public data class Cpap(val long: Int, val nights: Int, val untold: Int, override val place: Place) : Standing {
        override val area: HealthArea get() = HealthArea.BREATHING
    }

    /** A resting pulse that is high for anybody. There only when it is. */
    public data class RestingHr(val average: Estimate) : Standing {
        override val area: HealthArea get() = HealthArea.HEART
        override val place: Place get() = Place.MISSED
    }

    /** An oxygen while asleep that is low for anybody. There only when it is. */
    public data class Oxygen(val average: Estimate) : Standing {
        override val area: HealthArea get() = HealthArea.BREATHING
        override val place: Place get() = Place.MISSED
    }
}

/**
 * What is published for every adult, and nothing else: a number without such a limit is only ever held against the person's own days. Each is told as reached
 * or as missed only when the days that nobody measured can't change that, and "nearly" where what lacks is too little to matter.
 */
public object HealthLimits {
    /** Seven hours or more a night (Watson et al. 2015, https://doi.org/10.5665/sleep.4716). */
    public const val SLEEP_MINUTES: Int = SleepNeed.FLOOR_MINUTES

    /** What of it, or of the activity of a week, is too little to matter. As the other ones of its kind here, a choice of this app. */
    private const val CLOSE_MINUTES = 15

    /** Days of a number without which nothing is held against a limit. */
    public const val MIN_DAYS: Int = 7

    /**
     * From here on a resting pulse is a fast one for anybody awake (the Brazilian guideline on the electrocardiogram, 2022,
     * https://pmc.ncbi.nlm.nih.gov/articles/PMC9563889/), and more so for somebody asleep.
     */
    public const val RESTING_HR: Int = 100

    /** The oxygen of a healthy person asleep is 96.5% in the middle, and 95% past the age of 60 (Gries and Brooks 1996, https://doi.org/10.1378/chest.110.6.1489): an average under this is far from both. */
    public const val OXYGEN: Int = 90

    /** The use of a CPAP that counts as regular: four hours or more on seven nights in ten, of thirty in a row (American Thoracic Society 2013, https://doi.org/10.1164/rccm.201307-1282ST). */
    public const val CPAP_MINUTES: Int = 4 * 60
    public const val CPAP_NIGHTS: Int = 30
    public const val CPAP_TENTHS: Int = 7

    /** Fewer nights since the first one say nothing of a month. */
    public const val MIN_CPAP_NIGHTS: Int = 14

    public fun sleep(average: Estimate): Standing.Sleep = Standing.Sleep(average, atLeast(average, SLEEP_MINUTES.toDouble(), CLOSE_MINUTES.toDouble()))

    /** Null where the average isn't surely so high, or low: nobody is told that such a number is good. */
    public fun restingHr(average: Estimate): Standing.RestingHr? = if (average.nights >= MIN_DAYS && average.low >= RESTING_HR) Standing.RestingHr(average) else null
    public fun oxygen(average: Estimate): Standing.Oxygen? = if (average.nights >= MIN_DAYS && average.high < OXYGEN) Standing.Oxygen(average) else null

    private fun atLeast(average: Estimate, limit: Double, close: Double): Place = when {
        average.nights < MIN_DAYS -> Place.UNKNOWN
        average.low >= limit -> Place.MET
        average.high < limit - close -> Place.MISSED
        average.low >= limit - close -> Place.CLOSE
        else -> Place.UNKNOWN
    }

    /** The last weeks of [weeks] (oldest first) that are over, against the 150 minutes a week of the World Health Organization. Null with too few of them measured well enough. */
    public fun activity(weeks: List<ActiveWeek>): Standing.Activity? {
        val over = weeks.over()
        val usual = ActiveWeek.usual(over) ?: return null
        // What the band wasn't there to see may have been activity. Only where even twice as much of it as in the hours it saw wouldn't do is the minimum surely missed.
        val days = over.filter { it.quality.grade <= MetricQuality.Grade.FAIR }.flatMap { it.past }
        val seen = days.sumOf { it.coveragePercent ?: 0 } / 100.0
        val most = usual.points * (1 + 2 * (days.size - seen) / seen)
        val place = when {
            usual.points >= ActiveWeek.MINIMUM -> Place.MET
            most < ActiveWeek.MINIMUM - CLOSE_MINUTES -> Place.MISSED
            usual.points >= ActiveWeek.MINIMUM - CLOSE_MINUTES -> Place.CLOSE
            else -> Place.UNKNOWN
        }
        return Standing.Activity(usual.points, usual.weeks, place)
    }

    /** The same weeks against the two days of strength. Null for whoever recorded none. */
    public fun strength(weeks: List<ActiveWeek>): Standing.Strength? {
        val days = weeks.over().map { it.strengthDays }
        if (days.sum() == 0) return null
        return Standing.Strength(days.average(), days.size, if (days.average() >= ActiveWeek.STRENGTH_DAYS) Place.MET else Place.MISSED)
    }

    private fun List<ActiveWeek>.over() = filter { it.days.last().date < it.today }.takeLast(ActiveWeek.USUAL_WEEKS)

    /**
     * What [source] measured, by the newest seven days ending in the four weeks up to [today] that have enough readings to be held against the limit: a single
     * reading taken since then doesn't take back what they say. Where none have, the seven that end with the last reading, as the page of the pressure has it.
     * Null without a reading in the four weeks.
     */
    public fun pressure(readings: List<HomePressure.Reading>, source: String?, today: LocalDate): Standing.Pressure? {
        val first = today.minusDays(FourWeeks.DAYS - 1L)
        val ends = readings.map { HomePressure.day(it.at) }.filter { it >= first }.distinct().sortedDescending()
        val last = HomePressure.period(readings, ends.firstOrNull() ?: return null)
        val told = if (last.enough) last else ends.drop(1).asSequence().map { HomePressure.period(readings, it) }.firstOrNull { it.enough }
        val average = told?.all ?: return Standing.Pressure(last, source, Place.UNKNOWN)
        return Standing.Pressure(told, source, if (average.high) Place.MISSED else Place.MET)
    }

    /** The CPAP up to the night that began on the evening before [today], going by the [nights] that myAir told of. Null without any of the last [CPAP_NIGHTS]. */
    public fun cpap(nights: List<CpapSummary>, today: LocalDate): Standing.Cpap? {
        val told = nights.filter { it.usageMinutes != null && it.evening < today }.associateBy { it.evening }
        // Before the first night that anybody told of there may have been no CPAP at all.
        val first = maxOf(told.keys.minOrNull() ?: return null, today.minusDays(CPAP_NIGHTS.toLong()))
        val wanted = ChronoUnit.DAYS.between(first, today).toInt()
        val inside = told.filterKeys { it >= first }.values
        if (inside.isEmpty()) return null
        val long = inside.count { it.usageMinutes!! >= CPAP_MINUTES }
        val untold = wanted - inside.size
        val place = when {
            wanted < MIN_CPAP_NIGHTS -> Place.UNKNOWN
            10 * long >= CPAP_TENTHS * wanted -> Place.MET
            10 * (long + untold) < CPAP_TENTHS * wanted -> Place.MISSED
            else -> Place.UNKNOWN
        }
        return Standing.Cpap(long, wanted, untold, place)
    }
}
