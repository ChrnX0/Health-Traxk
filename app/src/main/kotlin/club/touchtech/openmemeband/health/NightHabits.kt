package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.airsense.AirSenseReader
import club.touchtech.openmemeband.health.SleepDiaryStore.Waking
import club.touchtech.openmemeband.protocol.activity.SleepTiming
import club.touchtech.openmemeband.protocol.discovery.Habits
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import java.time.LocalDate
import java.time.YearMonth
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

    /** A night that an alarm ended, and one that had the bedtime reminder on: told from what [EveningsStore] saw. */
    const val ALARM = "auto_alarm"
    const val REMINDER = "auto_reminder"

    /** A meal noted close to bed, against a dinner noted earlier. It is written down, so it is judged with the diary's. */
    const val LATE_MEAL = "intake_late_meal"

    /** The nights one woke up rested from, against those one woke up tired from. No habit: it comes after the night. */
    const val RESTED = "rested"

    /** What is known of a day with no diary ([DaysBefore]). The late workout and the nap can be written down as well. */
    val AUTOMATIC = listOf(TRAINED, WALKED, SleepDiaryStore.Factor.LATE_WORKOUT.key, SleepDiaryStore.Factor.NAP.key, STEPS, STRESS, LATE_BED, CPAP, ALARM, REMINDER)

    private val KINDS = SleepDiaryStore.ATYPICAL_KEYS.associateWith { Habits.Kind(marks = true) } +
        AUTOMATIC.associateWith { Habits.Kind(automatic = true, same = if (it == LATE_BED) setOf(Habits.Measure.BEDTIME) else emptySet()) }

    /** By the habit, going by the nights up to the one that ended on [date], and [RESTED] beside them once there was such a morning. */
    fun upTo(context: Context, store: HealthStore, date: LocalDate, zone: ZoneId): Map<String, Habits.Found> =
        store.kept(listOf("habits", date, saysMore(context, zone))) {
            val nights = read(context, store, date, Habits.WINDOW_DAYS, zone)
            val unusual = unusualDays(context)
            val rested = Habits.byOutcome(nights, unusual, same = setOf(Habits.Measure.ENERGY, Habits.Measure.RATING)) { night ->
                when (Waking.of(night.values[Habits.Measure.ENERGY]?.toInt())) {
                    Waking.RESTED -> true
                    Waking.TIRED -> false
                    Waking.OKAY, null -> null
                }
            }
            Habits.of(nights, unusual, KINDS) + if (rested.with.isEmpty()) emptyMap() else mapOf(RESTED to rested)
        }

    /** The four weeks up to the night that ended on [date] against the four before them, without the nights marked as unusual unless [everyNight] counts. */
    fun lately(context: Context, store: HealthStore, date: LocalDate, zone: ZoneId, everyNight: Boolean): Habits.Found =
        store.kept(listOf("lately", date, everyNight, saysMore(context, zone))) {
            Habits.lately(weeks(context, store, date, zone), date.toEpochDay(), if (everyNight) emptySet() else unusualDays(context))
        }

    /** The nights that [lately] goes by: those of the eight weeks up to the one that ended on [date]. */
    fun weeks(context: Context, store: HealthStore, date: LocalDate, zone: ZoneId): List<Habits.Night> =
        store.kept(listOf("eight weeks", date, saysMore(context, zone))) { read(context, store, date, 2 * Habits.PERIOD_DAYS, zone) }

    /** The nights of any stretch of time: the [days] up to [date], for who asks about months and years. */
    fun nights(context: Context, store: HealthStore, date: LocalDate, days: Int, zone: ZoneId): List<Habits.Night> =
        store.kept(listOf("nights", date, days, saysMore(context, zone))) { read(context, store, date, days, zone) }

    /** The month [now], as far as it went, against [before], one of those before it, both without the nights marked as unusual. */
    fun months(context: Context, store: HealthStore, now: YearMonth, before: YearMonth, zone: ZoneId): Habits.Found =
        store.kept(listOf("months", now, before, saysMore(context, zone))) {
            fun days(month: YearMonth) = month.atDay(1).toEpochDay()..month.atEndOfMonth().toEpochDay()
            val nights = read(context, store, now.atEndOfMonth(), (days(now).last - days(before).first + 1).toInt(), zone)
            Habits.between(nights, days(now), days(before), unusualDays(context))
        }

    /** What can change the answer with nothing new in the store. A mode that is on reaches as far as today. */
    private fun saysMore(context: Context, zone: ZoneId): List<Any?> =
        listOf(zone, LocalDate.now(zone), UsualChanges.now, IntakeStore.changes.value, EveningsStore.changes.value, MyAirSyncer.readWhole(context), AirSenseReader.readFrom(context))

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
            val known = before.filterValues { day in it.had }.mapValues { it.value.had[day] }
            val stages = night.stageMinutes
            val measured = readings.mapNotNull { (measure, byDay) -> byDay[day]?.let { measure to it } }.toMap()
            Habits.Night(
                day,
                off = !calendar.works(night.date),
                // What was told of the morning, and what is known of the day that ended with the night.
                habits = history.tags[day].orEmpty() + known.mapNotNull { (habit, had) -> had?.let { habit to it } },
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
