package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.SleepTiming
import club.touchtech.openmemeband.protocol.discovery.Habits
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/** What goes along with each habit that the diary or the workouts tell of, and what the last weeks changed. Call off the main thread. */
internal object NightHabits {
    /** A workout on the day that ended with the night, and a walk among them. The records tell of these, with no diary. */
    const val TRAINED = "auto_workout"
    const val WALKED = "auto_walk"
    val AUTOMATIC = listOf(TRAINED, WALKED)

    /** By the habit, going by the nights up to the one that ended on [date]. */
    fun upTo(context: Context, store: HealthStore, date: LocalDate, zone: ZoneId): Map<String, Habits.Found> =
        // A mode that is on reaches as far as today.
        store.kept(listOf("habits", date, zone, LocalDate.now(zone), UsualChanges.now)) {
            Habits.of(read(context, store, date, Habits.WINDOW_DAYS, zone), unusualDays(context), SleepDiaryStore.ATYPICAL_KEYS)
        }

    /** The four weeks up to the night that ended on [date] against the four before them, without the nights marked as unusual unless [everyNight] counts. */
    fun lately(context: Context, store: HealthStore, date: LocalDate, zone: ZoneId, everyNight: Boolean): Habits.Found =
        store.kept(listOf("lately", date, zone, everyNight, LocalDate.now(zone), UsualChanges.now)) {
            Habits.lately(read(context, store, date, 2 * Habits.PERIOD_DAYS, zone), date.toEpochDay(), if (everyNight) emptySet() else unusualDays(context))
        }

    /** The nights that ended on [date] and the days before it, [days] in all. */
    private fun read(context: Context, store: HealthStore, date: LocalDate, days: Int, zone: ZoneId): List<Habits.Night> {
        val first = date.minusDays(days - 1L)
        val from = first.atStartOfDay(zone).toEpochSecond()
        val to = date.plusDays(1).atStartOfDay(zone).toEpochSecond()
        val history = DiscoveryHistory.read(context, store, first, date, zone)
        val readings = MEASURED.mapValues { (_, metric) -> history.readings[metric].orEmpty().associateBy { it.day } }
        val diary = SleepDiaryStore.all(context)
        val calendar = DaysOffStore.calendar(context)
        fun dates(workouts: List<HealthStore.Workout>) = workouts.mapTo(HashSet()) { Instant.ofEpochSecond(it.start).atOffset(ZoneOffset.ofTotalSeconds(it.tz)).toLocalDate() }
        val workouts = store.workoutsIn(from - 2 * 86_400, to)
        val trained = dates(workouts)
        val walked = dates(workouts.filter { Sports.of(it).gpxType == "walking" })
        // A night that began on the evening of the last day is the next one's.
        return store.sleeps(from, to).byDay(zone).filter { !it.main.nap && it.date <= date }.map { night ->
            val day = night.date.toEpochDay()
            val entry = diary[day]
            val said = history.tags[day].orEmpty()
            val stages = night.stageMinutes
            val measured = readings.mapNotNull { (measure, byDay) -> byDay[day]?.let { measure to it } }.toMap()
            Habits.Night(
                day,
                off = !calendar.works(night.date),
                habits = buildMap {
                    // A morning without a diary doesn't say that there was no coffee. A mode that was on tells of itself alone.
                    SleepDiaryStore.Factor.entries.forEach { if (entry != null || it.key in said) put(it.key, it.key in said) }
                    // The day that ended with this night.
                    put(TRAINED, night.date.minusDays(1) in trained)
                    put(WALKED, night.date.minusDays(1) in walked)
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
            )
        }
    }

    private val MEASURED = mapOf(
        Habits.Measure.RESTING_HR to NightMetric.RESTING_HR, Habits.Measure.HRV to NightMetric.HRV, Habits.Measure.SPO2 to NightMetric.SPO2,
    )
}
