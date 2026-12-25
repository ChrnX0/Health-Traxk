package club.touchtech.openmemeband.ui.pressure

import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.measuredUntil
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.data.ExternalDays
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.settings.Reach
import club.touchtech.openmemeband.ui.settings.choices
import club.touchtech.openmemeband.ui.settings.of
import club.touchtech.openmemeband.ui.settings.reading
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** This row as the averages take it, by the clock of the place where it was measured. */
internal fun ExternalRow.pressure(phone: ZoneId): HomePressure.Reading =
    HomePressure.Reading(Instant.ofEpochSecond(start).atZone(clock(phone)).toLocalDateTime(), value, value2 ?: 0.0, value3?.roundToInt(), badlyTaken)

/** The blood pressures of a year up to [today] or, where nothing was measured in it, those of the last ones, however long ago. */
internal suspend fun HealthViewModel.pressures(today: LocalDate, phone: ZoneId): Pressures = withContext(Dispatchers.Default) {
    val last = lastMeasured(PRESSURE)?.let { HomePressure.day(it.pressure(phone).at) } ?: today
    val since = minOf(today.minusDays(Reach.YEAR.days - 1L), last.minusDays(HomePressure.WEEK - 1L))
    Pressures(recorded(PRESSURE, since.minusDays(HomePressure.WEEK.toLong()).atStartOfDay(phone).toEpochSecond(), measuredUntil()), since, today, phone)
}

/**
 * What [source] measured in the [days] days up to [until], newest first, for a report. Without a source it is of whoever the page would open on if there were no other
 * days: what was measured in them is there, whoever measured more before.
 */
internal suspend fun HealthViewModel.pressures(source: String?, until: LocalDate, days: Int, phone: ZoneId): List<ExternalRow> = withContext(Dispatchers.Default) {
    val first = until.minusDays(days - 1L)
    // More at each end: a day lasts until four in the morning, and the clock of the place may have been a day away from this phone's.
    val around = recorded(PRESSURE, first.minusDays(1).atStartOfDay(phone).toEpochSecond(), until.plusDays(3).atStartOfDay(phone).toEpochSecond())
    val inside = around.filter { HomePressure.day(it.pressure(phone).at) in first..until }
    inside.of(source ?: choices(inside.map { it.reading(PRESSURE, phone) }).firstOrNull(), PRESSURE)
}

/**
 * What everybody measured, newest first: [all] from [since] on and, before it, a week for the average of whoever measured last at its start. There may be
 * thousands of them, so all that the page can ask for is worked out here at once, away from what draws it.
 */
internal class Pressures(all: List<ExternalRow>, since: LocalDate, today: LocalDate, phone: ZoneId) {
    private val each = choices(all.filter { HomePressure.day(it.pressure(phone).at) >= since }.map { it.reading(PRESSURE, phone) })
        .associateWith { PressureReadings(all.of(it, PRESSURE), today, phone) }

    /** Who can be chosen. */
    val sources: List<String> = each.keys.toList()

    fun of(source: String): PressureReadings = each.getValue(source)
}

/** The [rows] of whoever is chosen, at least one, newest first, and what can be said of them. */
internal class PressureReadings(val rows: List<ExternalRow>, today: LocalDate, phone: ZoneId) {
    private val readings = rows.map { it.pressure(phone) }
    private val days = readings.map { HomePressure.day(it.at) }

    /** For each of the [rows], why the averages go without it. */
    val leftOut: List<HomePressure.LeftOut?> = HomePressure.leftOut(readings)

    /** The seven days that end with the last reading. */
    val week: HomePressure.Period = HomePressure.period(readings, days.max())

    /** Whether the last reading is very high. Whoever measured again and found less has done what there was to do. */
    val alarming: Boolean = readings.first().let { HomePressure.alarming(it.systolic, it.diastolic) }

    /** What the chart and the list show of a [Reach]. */
    class Seen(
        /** The places in the [rows], also of those that the averages go without. */
        val places: List<Int>,
        /** On how many days there are any. */
        val days: Int,
        val points: List<ExternalDays.Point?>,
        /** Of all that count, each the same. Null without any. */
        val average: HomePressure.Average?,
        val systolic: ClosedRange<Double>,
        val diastolic: ClosedRange<Double>,
    )

    private val reaches = Reach.entries.associateWith { look(it, today) }

    fun seen(reach: Reach): Seen = reaches.getValue(reach)

    private fun look(reach: Reach, today: LocalDate): Seen {
        // The clock of the monitor may be past midnight already, and so may be the place of a trip.
        val until = maxOf(today, days.max())
        val places = days.indices.filter { days[it] > until.minusDays(reach.days.toLong()) }
        val counted = places.filter { leftOut[it] == null }.map(readings::get)
        fun range(of: (HomePressure.Reading) -> Double) = (counted.minOfOrNull(of) ?: 0.0)..(counted.maxOfOrNull(of) ?: 0.0)
        return Seen(
            places, places.distinctBy { days[it] }.size, HomePressure.points(counted, until, reach.count, reach.step), HomePressure.average(counted),
            range { it.systolic }, range { it.diastolic },
        )
    }
}
