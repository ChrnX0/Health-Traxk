package club.touchtech.openmemeband.ui.ribbon

import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.dailySteps
import club.touchtech.openmemeband.health.minutes
import club.touchtech.openmemeband.health.sleeps
import club.touchtech.openmemeband.health.stages
import club.touchtech.openmemeband.health.workoutsIn
import club.touchtech.openmemeband.protocol.activity.DayPace
import club.touchtech.openmemeband.protocol.activity.DayRibbon
import club.touchtech.openmemeband.protocol.activity.LocalDayWindow
import club.touchtech.openmemeband.protocol.activity.SleepSegment
import java.time.LocalDate
import java.time.ZoneId

/** Reads what a ribbon is drawn from. Call off the main thread. */
internal object RibbonSource {
    /** Weeks the normal is taken from. */
    const val HISTORY_DAYS = 42L

    class History(val normal: DayRibbon.Normal, val pace: DayPace)

    fun readings(store: HealthStore, from: Long, to: Long): List<DayRibbon.Reading> =
        store.minutes(from, to).map { DayRibbon.Reading(it.time, it.hr, it.steps, it.activeKcal) }

    fun nights(store: HealthStore, from: Long, to: Long): List<DayRibbon.Night> = store.sleeps(from, to).map { s ->
        val asleep = listOfNotNull(s.deepMin, s.lightMin, s.remMin).takeIf { it.isNotEmpty() }?.sum()
        DayRibbon.Night(s.start, s.end, s.nap, store.stages(s).map { SleepSegment(it.start, it.end, it.stage) }, asleep)
    }

    fun workouts(store: HealthStore, from: Long, to: Long): List<DayRibbon.Span> = store.workoutsIn(from, to).map { DayRibbon.Span(it.start, it.end) }

    /**
     * The weeks before the one [date] is in: moving a day over keeps the same normal, so days next to each
     * other are coloured by the same measure.
     */
    fun anchor(date: LocalDate): LocalDate = date.minusDays(Math.floorMod(date.toEpochDay(), 7L))

    fun history(store: HealthStore, anchor: LocalDate, zone: ZoneId): History {
        val from = LocalDayWindow.bounds(anchor.minusDays(HISTORY_DAYS), zone).first
        val to = LocalDayWindow.bounds(anchor, zone).first
        val readings = readings(store, from, to)
        val days = (1..HISTORY_DAYS).map { anchor.minusDays(it) }
        val steps = days.zip(store.dailySteps(days, zone)).mapNotNull { (day, steps) -> steps?.let { day to it } }.toMap()
        return History(DayRibbon.normal(readings, nights(store, from, to), workouts(store, from, to), zone), DayPace.of(readings, zone, steps))
    }

    fun day(store: HealthStore, date: LocalDate, zone: ZoneId, normal: DayRibbon.Normal): DayRibbon.Day {
        val (start, end) = LocalDayWindow.bounds(date, zone)
        val from = start - 86_400
        return DayRibbon.build(date, zone, readings(store, from, end), nights(store, from, end), workouts(store, from, end), normal)
    }
}
