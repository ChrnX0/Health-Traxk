package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.SleepTiming
import club.touchtech.openmemeband.protocol.discovery.Habits
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import java.time.LocalDate
import java.time.ZoneId

/** What goes along with each habit that the diary or the app itself knows of, and what the last weeks changed. Call off the main thread. */
internal object NightHabits {
    /** A workout on the day that ended with the night, and a walk among them. */
    const val TRAINED = "auto_workout"
    const val WALKED = "auto_walk"

    /** Of these there is always some: a day with more than most of the days around it, against one with less than most of them. */
    const val STEPS = "auto_steps"
    const val STRESS = "auto_stress"
    const val LATE_BED = "auto_late_bed"
    const val CPAP = "auto_cpap"

    /** What is known of a day with no diary ([DaysBefore]). The late workout and the nap can be written down as well. */
    val AUTOMATIC = listOf(TRAINED, WALKED, SleepDiaryStore.Factor.LATE_WORKOUT.key, SleepDiaryStore.Factor.NAP.key, STEPS, STRESS, LATE_BED, CPAP)

    private val KINDS = SleepDiaryStore.ATYPICAL_KEYS.associateWith { Habits.Kind(marks = true) } +
        AUTOMATIC.associateWith { Habits.Kind(automatic = true, same = if (it == LATE_BED) setOf(Habits.Measure.BEDTIME) else emptySet()) }

    /** By the habit, going by the nights up to the one that ended on [date]. */
    fun upTo(context: Context, store: HealthStore, date: LocalDate, zone: ZoneId): Map<String, Habits.Found> =
        store.kept(listOf("habits", date, saysMore(context, zone))) {
            Habits.of(read(context, store, date, Habits.WINDOW_DAYS, zone), unusualDays(context), KINDS)
        }

    /** The four weeks up to the night that ended on [date] against the four before them, without the nights marked as unusual unless [everyNight] counts. */
    fun lately(context: Context, store: HealthStore, date: LocalDate, zone: ZoneId, everyNight: Boolean): Habits.Found =
        store.kept(listOf("lately", date, everyNight, saysMore(context, zone))) {
            Habits.lately(read(context, store, date, 2 * Habits.PERIOD_DAYS, zone), date.toEpochDay(), if (everyNight) emptySet() else unusualDays(context))
        }

    /** What can change the answer with nothing new in the store. A mode that is on reaches as far as today. */
    private fun saysMore(context: Context, zone: ZoneId): List<Any> = listOf(zone, LocalDate.now(zone), UsualChanges.now, MyAirSyncer.readWhole(context))

    /** The nights that ended on [date] and the days before it, [days] in all. */
    private fun read(context: Context, store: HealthStore, date: LocalDate, days: Int, zone: ZoneId): List<Habits.Night> {
        val first = date.minusDays(days - 1L)
        val from = first.atStartOfDay(zone).toEpochSecond()
        val to = date.plusDays(1).atStartOfDay(zone).toEpochSecond()
        // A night that began on the evening of the last day is the next one's. The day that ended with the first one began with the night before it.
        val sleeps = store.sleeps(from - 2 * 86_400, to).byDay(zone).filter { it.date <= date }
        val history = DiscoveryHistory.read(context, store, first, date, zone)
        val readings = MEASURED.mapValues { (_, metric) -> history.readings[metric].orEmpty().associateBy { it.day } }
        val diary = SleepDiaryStore.all(context)
        val calendar = DaysOffStore.calendar(context)
        val before = DaysBefore(context, store, sleeps, first, zone, diary, calendar).known()
        return sleeps.filter { !it.main.nap && it.date >= first }.map { night ->
            val day = night.date.toEpochDay()
            val entry = diary[day]
            val said = history.tags[day].orEmpty()
            val known = before.filterValues { day in it.had }.mapValues { it.value.had[day] }
            val stages = night.stageMinutes
            val measured = readings.mapNotNull { (measure, byDay) -> byDay[day]?.let { measure to it } }.toMap()
            Habits.Night(
                day,
                off = !calendar.works(night.date),
                habits = buildMap {
                    // A morning without a diary doesn't say that there was no coffee. A mode that was on tells of itself alone.
                    SleepDiaryStore.Factor.entries.forEach { if (entry != null || it.key in said) put(it.key, it.key in said) }
                    // The day that ended with this night.
                    known.forEach { (habit, had) -> had?.let { put(habit, it) } }
                },
                values = buildMap {
                    fun put(measure: Habits.Measure, value: Int?) { value?.let { put(measure, it.toDouble()) } }
                    measured.forEach { (measure, reading) -> put(measure, reading.value) }
                    put(Habits.Measure.SLEEP_MINUTES, night.sleptMinutes)
                    put(Habits.Measure.DEEP, stages?.deep)
                    put(Habits.Measure.REM, stages?.rem)
                    put(Habits.Measure.AWAKE, stages?.awake)
                    put(Habits.Measure.BEDTIME, SleepTiming.localMinute(night.first.start, night.first.tz))
                    put(Habits.Measure.RATING, entry?.quality)
                    put(Habits.Measure.ENERGY, entry?.energy)
                },
                sources = measured.mapValues { (_, reading) -> reading.source },
                between = known.filterValues { it == null }.keys,
                amounts = before.mapNotNull { (habit, of) -> of.amounts[day]?.let { habit to it } }.toMap(),
            )
        }
    }

    private val MEASURED = mapOf(
        Habits.Measure.RESTING_HR to NightMetric.RESTING_HR, Habits.Measure.HRV to NightMetric.HRV, Habits.Measure.SPO2 to NightMetric.SPO2,
    )
}
