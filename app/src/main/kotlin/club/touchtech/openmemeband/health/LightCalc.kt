package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.DailyAverage
import club.touchtech.openmemeband.protocol.activity.LightMovement
import club.touchtech.openmemeband.protocol.activity.RestActivity
import club.touchtech.openmemeband.protocol.data.Span
import java.time.LocalDate
import java.time.ZoneId

/** The light and the movement of one day. */
internal data class LightDay(
    val date: LocalDate,
    /** Null when nothing was measured. */
    val light: LightMovement.Day?,
    /** Each minute measured: its second of the day and its light in lux, oldest first. */
    val lux: List<Pair<Int, Int>>,
    /** The average movement a minute in each hour of the clock, null in one with too little measured. */
    val movement: List<Int?>,
    /** Each stretch slept in the night that ended on [date], in order; none without a night. */
    val slept: List<Span>,
    /** Every sleep with a part in this day, naps too, in no order: it can begin the day before and end the day after. */
    val asleep: List<Span>,
    /** The light of that night and of the hours before it. */
    val night: LightMovement.Night?,
)

/** Two weeks, oldest day first, and what their movement says together; null with too few whole days. */
internal data class LightRhythm(val days: List<Day>, val measures: RestActivity?) {
    /** Those with enough hours known for [measures] to count them. */
    val wholeDays: Int get() = days.count { day -> day.movement.count { it != null } >= RestActivity.WHOLE_DAY_HOURS }

    /** [light] and [movement] as in [LightDay], without its minutes: two weeks of those are a lot to hold. */
    data class Day(val date: LocalDate, val light: LightMovement.Day?, val movement: List<Int?>)
}

/** Reads what [LightMovement] and [RestActivity] need from the store. Call off the main thread. */
internal object LightCalc {
    /** Among [club.touchtech.openmemeband.features.SettingRecords.proven]: the band measured light or movement, which it does only when told to. */
    const val PROOF = "light_measured"

    /** A minute of zeros is judged by what came before and after it, never further away than this. */
    private const val AROUND_S = 3 * 3_600L

    /** So many days are read at a time: Android hands over some 26,000 minutes in one go, and for more it asks the database again from the start. */
    private const val AT_ONCE = 14

    /** [date], as known at [now]. */
    fun day(store: HealthStore, date: LocalDate, zone: ZoneId, now: Long): LightDay = days(store, listOf(date), zone, now).single()

    /** What [value] takes from each day from [first] to [last], as known at [now]; null leaves the day out. */
    fun <T : Any> byDay(store: HealthStore, first: LocalDate, last: LocalDate, zone: ZoneId, now: Long, value: (LightDay) -> T?): Map<LocalDate, T> =
        generateSequence(first) { it.plusDays(1) }.takeWhile { it <= last }.chunked(AT_ONCE).flatMap { dates ->
            days(store, dates, zone, now).mapNotNull { day -> value(day)?.let { day.date to it } }
        }.toMap()

    /** The two weeks that end with [last], as known at [now]. */
    fun rhythm(store: HealthStore, last: LocalDate, zone: ZoneId, now: Long): LightRhythm {
        val dates = List(RestActivity.LOOK_BACK_DAYS) { last.minusDays(RestActivity.LOOK_BACK_DAYS - 1L - it) }
        val sleeps = sleeps(store, dates, zone)
        val measured = measured(store, start(dates.first(), zone), start(last.plusDays(1), zone), sleeps)
        val asleep = sleeps.map { Span(it.start, it.end) }
        return LightRhythm(
            dates.map { date ->
                val minutes = measured.of(date, zone)
                LightRhythm.Day(date, light(minutes, date, zone, now, asleep), LightMovement.byHour(minutes, zone))
            },
            RestActivity.of(measured, dates.first(), last, zone),
        )
    }

    /**
     * The minutes of bright light in an average one of [days], each with its light. One measured only in part isn't counted, because a
     * band on the charger sees no sun, nor is [today], which isn't over. Null when none is left.
     */
    fun averageBright(days: Map<LocalDate, LightMovement.Day?>, today: LocalDate): Int? =
        DailyAverage.of(days.map { (date, light) -> light?.takeIf { date < today && it.whole }?.brightMinutes }, open = null)

    private fun days(store: HealthStore, dates: List<LocalDate>, zone: ZoneId, now: Long): List<LightDay> {
        val sleeps = sleeps(store, dates, zone)
        val nights = sleeps.byDay(zone).associate { night -> night.date to night.stretches.map { Span(it.start, it.end) } }
        // The first night began the day before, and so did the evening before it.
        val from = minOf(start(dates.first(), zone), (nights[dates.first()]?.firstOrNull()?.start ?: Long.MAX_VALUE) - LightMovement.EVENING_SECONDS)
        val measured = measured(store, from, start(dates.last().plusDays(1), zone), sleeps)
        val asleep = sleeps.map { Span(it.start, it.end) }
        return dates.map { date ->
            val begins = start(date, zone)
            val ends = start(date.plusDays(1), zone)
            val minutes = measured.of(date, zone)
            val slept = nights[date].orEmpty()
            LightDay(
                date,
                light(minutes, date, zone, now, asleep),
                minutes.map { (it.time - begins).toInt() to it.light },
                LightMovement.byHour(minutes, zone),
                slept,
                asleep.filter { it.end > begins && it.start < ends },
                if (slept.isEmpty()) null else LightMovement.night(measured, slept),
            )
        }
    }

    /** The light of [date], of [minutes] measured in it. */
    private fun light(minutes: List<LightMovement.Minute>, date: LocalDate, zone: ZoneId, now: Long, asleep: List<Span>) =
        LightMovement.day(minutes, start(date, zone), start(date.plusDays(1), zone), now, asleep)

    /** The sleeps that touch [dates] or the day before them. */
    private fun sleeps(store: HealthStore, dates: List<LocalDate>, zone: ZoneId) =
        store.sleeps(start(dates.first().minusDays(1), zone), start(dates.last().plusDays(1), zone))

    private fun measured(store: HealthStore, from: Long, to: Long, sleeps: List<HealthStore.Sleep>): List<LightMovement.Minute> {
        val first = from - AROUND_S
        val last = to + AROUND_S
        // Most days have none: the band measures it only for whoever asked.
        if (!store.hasLightOrMovement(first, last)) return emptyList()
        return LightMovement.measured(store.lightMinutes(first, last), sleeps.map { Span(it.start, it.end) })
    }

    private fun List<LightMovement.Minute>.of(date: LocalDate, zone: ZoneId): List<LightMovement.Minute> {
        val day = start(date, zone) until start(date.plusDays(1), zone)
        return filter { it.time in day }
    }

    private fun start(date: LocalDate, zone: ZoneId) = date.atStartOfDay(zone).toEpochSecond()
}
