package club.touchtech.openmemeband.ui.overview

import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.ReadinessCalc
import club.touchtech.openmemeband.health.byDay
import club.touchtech.openmemeband.health.first
import club.touchtech.openmemeband.health.last
import club.touchtech.openmemeband.health.sleeps
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.discovery.NightHistory
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.protocol.discovery.Reading
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

/** Four weeks: as many columns as the calendar of the tab has. */
internal const val MONTH_DAYS = 28

/**
 * One column of the calendar: everything known of one day. The night is the one that ended on it. A number that
 * wasn't measured is null, never zero, so that a gap is drawn as a gap.
 */
internal data class MonthDay(
    val date: LocalDate,
    /** Lying down and getting up, in minutes from midnight at the start of [date]: 23:00 of the evening before is -60. */
    val bed: Int? = null,
    val wake: Int? = null,
    val slept: Int? = null,
    val sleepUsual: IntRange? = null,
    /** Outside what was usual for this person on that morning. */
    val sleepOff: Boolean = false,
    val heart: Int? = null,
    val heartUsual: IntRange? = null,
    val heartOff: Boolean = false,
    val recovery: Int? = null,
    val recoveryUsual: IntRange? = null,
    val recoveryOff: Boolean = false,
    val active: Int? = null,
    val strength: Boolean = false,
    val systolic: Int? = null,
    val diastolic: Int? = null,
    /** A reading of the day high enough to be told at once. An average of one day says nothing of the limit at home. */
    val pressureAlarm: Boolean = false,
    val weight: Double? = null,
) {
    val off: Boolean get() = sleepOff || heartOff || recoveryOff
}

/**
 * The last four weeks day by day, oldest first. The nights and the score come from the same calculation as the
 * card of Today, so that the calendar can't disagree with it about what is usual. Call off the main thread.
 */
internal fun monthOf(
    store: HealthStore, today: LocalDate, zone: ZoneId, history: NightHistory,
    /** Active minutes and whether there was a strength workout, by day. */
    moved: Map<LocalDate, Pair<Int?, Boolean>>,
    pressures: List<HomePressure.Reading>,
    weights: List<Reading>,
): List<MonthDay> {
    val dates = (MONTH_DAYS - 1 downTo 0).map { today.minusDays(it.toLong()) }
    fun start(day: LocalDate) = day.atStartOfDay(zone).toEpochSecond()
    val nights = store.sleeps(start(dates.first().minusDays(1)), start(today.plusDays(1))).byDay(zone).filter { !it.main.nap }.associateBy { it.date }
    // Six weeks more of scores than are drawn: what is usual on the first day needs the ones before it.
    val earlier = (PersonalRange.WINDOW_DAYS downTo 1).map { dates.first().minusDays(it.toLong()) }
    val readiness = ReadinessCalc.days(store, earlier + dates, zone, history = history).associateBy { it.date }
    val scores = readiness.values.mapNotNull { day -> day.score?.let { Reading(day.date.toEpochDay(), it.value.toDouble()) } }
    // Without those that the page of the pressure leaves out of its averages too.
    val pressure = pressures.zip(HomePressure.leftOut(pressures)).filter { it.second == null }.map { it.first }.groupBy { HomePressure.day(it.at) }
    val weight = weights.associate { it.day to it.value }

    return dates.map { date ->
        val day = readiness[date]
        val night = nights[date]
        fun minutes(at: Long) = ((at - start(date)) / 60).toInt()
        val score = day?.score?.value
        val usual = PersonalRange.rangeBefore(scores, date.toEpochDay(), history.unusual, step = 1.0)
        val slept = day?.sleepMinutes
        val heart = day?.restingHr
        MonthDay(
            date,
            bed = night?.first?.let { minutes(it.inBed ?: it.start) },
            wake = night?.last?.let { minutes(it.end) },
            slept = slept,
            sleepUsual = day?.sleepUsual?.let { it.low.roundToInt()..it.high.roundToInt() },
            sleepOff = slept != null && day.sleepUsual?.position(slept.toDouble()).isOff,
            heart = heart,
            heartUsual = day?.restingUsual?.let { it.low.roundToInt()..it.high.roundToInt() },
            heartOff = heart != null && day.restingUsual?.position(heart.toDouble()).isOff,
            recovery = score,
            recoveryUsual = usual?.let { it.start.roundToInt().coerceAtLeast(0)..it.endInclusive.roundToInt().coerceAtMost(100) },
            recoveryOff = score != null && usual != null && score.toDouble() !in usual,
            active = moved[date]?.first,
            strength = moved[date]?.second == true,
            systolic = pressure[date]?.map { it.systolic }?.average()?.roundToInt(),
            diastolic = pressure[date]?.map { it.diastolic }?.average()?.roundToInt(),
            pressureAlarm = pressure[date].orEmpty().any { HomePressure.alarming(it.systolic, it.diastolic) },
            weight = weight[date.toEpochDay()],
        )
    }
}

private val PersonalRange.Position?.isOff: Boolean get() = this != null && this != PersonalRange.Position.WITHIN
