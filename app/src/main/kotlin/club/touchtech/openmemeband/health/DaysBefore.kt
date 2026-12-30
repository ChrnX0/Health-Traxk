package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.airsense.AirSenseReader
import club.touchtech.openmemeband.health.SleepDiaryStore.Factor
import club.touchtech.openmemeband.protocol.activity.Evenings
import club.touchtech.openmemeband.protocol.activity.SleepDays
import club.touchtech.openmemeband.protocol.activity.SleepTiming
import club.touchtech.openmemeband.protocol.activity.WorkCalendar
import club.touchtech.openmemeband.protocol.discovery.Habits
import club.touchtech.openmemeband.protocol.intake.Intake
import club.touchtech.openmemeband.protocol.intake.IntakeNights
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.TreeMap
import kotlin.math.abs

/**
 * What the app knows by itself of the day that ended with each night from [first] on: the workouts, the naps, the steps, the stress, the bedtime,
 * the CPAP, the alarms and the bedtime reminder. [sleeps] has every sleep of these days and of the two before them, and [diary] what was written down. Call off the main thread.
 */
internal class DaysBefore(
    private val context: Context, private val store: HealthStore, private val sleeps: List<SleepDays.Day<HealthStore.Sleep>>, first: LocalDate, private val zone: ZoneId,
    private val diary: Map<Long, SleepDiaryStore.Entry>, calendar: WorkCalendar,
) {
    /** What is known of one habit, by the day each night ended on. */
    class Known(
        /** Whether the day that ended with the night had it. Of what there is always some of, null says neither much nor little. A night that nobody knows of isn't there. */
        val had: Map<Long, Boolean?>,
        /** How much there was, of what there is always some of: steps, or the minute one went to bed. */
        val amounts: Map<Long, Double> = emptyMap(),
    )

    /** A [night] and the day that ended with it: from going to bed the night before, or from midnight if that one isn't known, until going to bed. */
    private class Day(val night: SleepDays.Day<HealthStore.Sleep>, before: SleepDays.Day<HealthStore.Sleep>?, val off: Boolean) {
        val id = night.date.toEpochDay()
        val bed = night.first.start
        val bedtime = SleepTiming.localMinute(bed, night.first.tz)

        /** Of the day, and not of the hours after midnight that came before the night. The CPAP tells its nights from noon to noon too. */
        val date: LocalDate = LocalDate.ofEpochDay(Math.floorDiv(bed + night.first.tz - DAY_S / 2, DAY_S))
        val from: Long = (date.toEpochDay() * DAY_S - night.first.tz).let { midnight -> if (before != null && before.last.end > midnight) before.first.start else midnight }

        fun had(amount: Double) = Habits.Amount(id, off, amount)
    }

    private val days = sleeps.filter { !it.main.nap }.let { nights -> nights.mapIndexed { i, night -> Day(night, nights.getOrNull(i - 1), !calendar.works(night.date)) } }
        .filter { it.night.date >= first }
    private val byStart = days.associateByTo(TreeMap()) { it.from }

    /** The day that the moment [at] is in, if anybody knows of it. */
    private fun dayOf(at: Long): Day? = byStart.floorEntry(at)?.value?.takeIf { at < it.bed }

    /** Until when somebody had slept, of all that fell asleep by then. */
    private val ends = TreeMap<Long, Long>().apply {
        var last = Long.MIN_VALUE
        sleeps.flatMap { it.extras + it.main }.sortedBy { it.start }.forEach { last = maxOf(last, it.end); put(it.start, last) }
    }

    private fun asleep(from: Long, to: Long): Boolean = ends.lowerEntry(to).let { it != null && it.value > from }

    private val unusual = unusualDays(context)

    /** By the habit. */
    fun known(): Map<String, Known> {
        if (days.isEmpty()) return emptyMap()
        val from = days.first().from
        val to = days.last().bed
        val workouts = store.workoutsIn(from, to).groupBy { dayOf(it.start) }
        fun walk(workout: HealthStore.Workout) = Sports.of(workout).gpxType == "walking"
        val awake = store.wornHalfHours(from, to).filter { !asleep(it, it + HALF_HOUR_S) }.groupingBy(::dayOf).eachCount()
        val worn = days.filter { (awake[it] ?: 0) >= WORN_HALF_HOURS }.toSet()
        val napped = sleeps.flatMap { it.naps }.mapTo(HashSet()) { dayOf(it.start) }
        return mapOf(
            NightHabits.TRAINED to Known(days.associate { it.id to (it in workouts) }),
            NightHabits.WALKED to Known(days.associate { it.id to workouts[it].orEmpty().any(::walk) }),
            Factor.LATE_WORKOUT.key to seenOrSaid(Factor.LATE_WORKOUT) { late(it, workouts[it].orEmpty().filterNot(::walk)) },
            Factor.NAP.key to seenOrSaid(Factor.NAP) { if (it in napped) true else if (it in worn) false else null },
            NightHabits.STEPS to thirds(steps(worn.toList())),
            NightHabits.STRESS to thirds(stress(from)),
            NightHabits.LATE_BED to thirds(bedtimes()),
            NightHabits.CPAP to Known(cpap()),
        ) + noted() + evenings()
    }

    /** Of the nights that somebody looked at before they ended. */
    private fun evenings(): Map<String, Known> {
        val alarms = EveningsStore.alarms(context)
        val reminders = EveningsStore.reminders(context)
        fun known(had: (Day) -> Boolean?) = Known(days.mapNotNull { day -> had(day)?.let { day.id to it } }.toMap())
        return mapOf(
            NightHabits.ALARM to known { Evenings.wokeWith(alarms, it.bed, it.night.last.end) },
            NightHabits.REMINDER to known { Evenings.remindedAt(reminders, it.bed) },
        )
    }

    /** What the person noted as they had it, beside what the diary of the morning says: any "yes" counts. */
    private fun noted(): Map<String, Known> {
        val all = IntakeStore.between(context, days.first().from, days.last().bed)
        if (all.isEmpty()) return emptyMap()
        val ofDay = all.groupBy { dayOf(it.at) }
        fun known(factor: Factor?, told: (Day, List<Intake>) -> Boolean?) = Known(days.mapNotNull { day ->
            val answers = listOfNotNull(ofDay[day]?.let { told(day, it) }, factor?.let { diary[day.id]?.told?.get(it.key) })
            if (answers.isEmpty()) null else day.id to answers.any { it }
        }.toMap())
        return mapOf(
            Factor.CAFFEINE.key to known(Factor.CAFFEINE) { day, had -> IntakeNights.lateCoffee(had, day.bed) },
            Factor.ALCOHOL.key to known(Factor.ALCOHOL) { day, had -> IntakeNights.drank(had, day.bed) },
            NightHabits.LATE_MEAL to known(null) { day, had -> IntakeNights.lateMeal(had, day.bed, day.night.first.tz) },
        )
    }

    /** The diary may have it, or forget it, and nobody may have [seen] whether there was any. */
    private fun seenOrSaid(factor: Factor, seen: (Day) -> Boolean?) = Known(days.mapNotNull { day ->
        val known = listOfNotNull(seen(day), diary[day.id]?.told?.get(factor.key))
        if (known.isEmpty()) null else day.id to known.any { it }
    }.toMap())

    private fun thirds(amounts: List<Habits.Amount>) = Known(Habits.thirds(amounts, unusual), amounts.associate { it.day to it.value })

    /** Whether one of the [workouts] ended close to when it usually is time for bed, whenever that night began. Null while too few nights tell. */
    private fun late(day: Day, workouts: List<HealthStore.Workout>): Boolean? {
        if (workouts.isEmpty()) return false
        val others = days.filter { it !== day && it.off == day.off && it.id !in unusual && abs(it.id - day.id) <= Habits.REACH_DAYS }
        val usual = others.takeIf { it.size >= MIN_BEDTIMES }?.let { near -> SleepTiming.from(near.map { it.bedtime }) } ?: return null
        val time = day.bed - usual.difference(day.bedtime) * 60L
        return workouts.any { it.end > time - LATE_S }
    }

    /** Settled as on the page of the steps. */
    private fun steps(days: List<Day>): List<Habits.Amount> =
        days.zip(store.dailySteps(days.map { it.date }, zone)).mapNotNull { (day, steps) -> steps?.let { day.had(it.toDouble()) } }

    /** By the hours that nobody slept in. */
    private fun stress(from: Long): List<Habits.Amount> {
        val hours = HashMap<Day, ArrayList<Pair<Int, Double>>>()
        store.quartersOfStress(Instant.ofEpochSecond(from).atZone(zone).toLocalDate(), days.last().night.date, zone).forEach { (date, read) ->
            read.forEach { (hour, quarters) ->
                val at = date.atTime(hour, 0).atZone(zone).toEpochSecond()
                if (!asleep(at, at + HOUR_S)) dayOf(at)?.let { day -> hours.getOrPut(day, ::ArrayList) += hour to quarters.average() }
            }
        }
        val byDay = Habits.besideTheHour(hours.mapKeys { it.key.id })
        return days.mapNotNull { day -> byDay[day.id]?.let(day::had) }
    }

    /** Told from the usual one, so that midnight doesn't part them. */
    private fun bedtimes(): List<Habits.Amount> =
        SleepTiming.from(days.map { it.bedtime })?.let { usual -> days.map { it.had((usual.typicalMinute + usual.difference(it.bedtime)).toDouble()) } }.orEmpty()

    /**
     * Whether it was on for [TREATED_MINUTES]. An evening without any is one without the CPAP only between two that have some, and only where all was
     * read: the whole account, or what the machine itself told of each day.
     */
    private fun cpap(): Map<Long, Boolean> {
        val nights = store.cpapSummaries().associate { it.evening to it.usageMinutes }
        if (nights.isEmpty()) return emptyMap()
        val oldest = nights.keys.min()
        val without = (if (MyAirSyncer.readWhole(context)) oldest else AirSenseReader.readFrom(context)?.let { maxOf(it, oldest) })?.let { it..nights.keys.max() }
        val deleted = store.deletedCpap()
        return days.mapNotNull { day ->
            val minutes = if (day.date in nights) nights[day.date] else if (without != null && day.date in without && day.date !in deleted) 0 else null
            minutes?.let { day.id to (it >= TREATED_MINUTES) }
        }.toMap()
    }

    private companion object {
        const val DAY_S = 86_400L
        const val HOUR_S = 3_600L
        const val HALF_HOUR_S = 1_800L

        /** Ten hours awake with the band on: with fewer nobody knows how much was walked that day, or whether it had a nap. */
        const val WORN_HALF_HOURS = 20

        /** Nothing in the night goes along with a workout that ended four hours or more before it (14,689 people, Leota 2025, doi 10.1038/s41467-025-58271-x). */
        const val LATE_S = 4 * HOUR_S
        const val MIN_BEDTIMES = 5

        /** Whether somebody keeps to the CPAP is usually told by the nights of four hours or more (Weaver 2008, doi 10.1513/pats.200708-119MG). */
        const val TREATED_MINUTES = 240
    }
}
