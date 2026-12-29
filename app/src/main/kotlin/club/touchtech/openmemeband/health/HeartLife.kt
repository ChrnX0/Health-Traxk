package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.features.MomentSource
import club.touchtech.openmemeband.protocol.activity.LocalDayWindow
import club.touchtech.openmemeband.protocol.activity.WorkCalendar
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.protocol.discovery.HeartMovers
import club.touchtech.openmemeband.protocol.discovery.LifeMoments
import club.touchtech.openmemeband.protocol.discovery.LifeThing
import club.touchtech.openmemeband.protocol.discovery.PulseQuarters
import club.touchtech.openmemeband.protocol.discovery.PulseWithoutSteps
import club.touchtech.openmemeband.protocol.discovery.StayPoints
import java.time.LocalDate
import java.time.ZoneId

/** What goes on around this person, and how their pulse goes along with each thing of it. Call off the main thread. */
internal class HeartLife private constructor(
    private val pulse: PulseWithoutSteps,
    private val life: LifeMoments,
    private val unusual: Set<Long>,
    private val calendar: WorkCalendar,
    val found: Map<LifeThing, HeartMovers.Found>,
) {
    /** What each was last called, where it is its name that tells it apart. */
    val names: Map<LifeThing, String> get() = life.names

    /** How many minutes apart the pulse is read, 0 while it never was. */
    val every: Int get() = pulse.every

    /** How the pulse goes from an hour before one of them to an hour after. */
    fun course(thing: LifeThing): HeartMovers.Course = HeartMovers.course(pulse, life.things.getValue(thing), unusual, calendar)

    /**
     * What else was usually there with it and may be what makes its difference, and how often. That a meeting comes with meetings, or a place with being out,
     * says nothing.
     */
    fun along(thing: LifeThing): List<Pair<LifeThing, Double>> {
        val own = found.getValue(thing)
        if (!own.told) return emptyList()
        val all = HeartMovers.along(pulse, life.things, thing, unusual, calendar).filter { (one, _) -> own.mayBeDueTo(found.getValue(one)) }
        return all.filter { (one, share) -> one.kind != thing.kind.whole && all.none { (other, often) -> other.kind.whole == one.kind && often >= share } }
    }

    /** The pulse that was read, and until when. */
    private class Read(val pulse: PulseWithoutSteps, val until: Long)

    companion object {
        /** By what these [sources] tell of the last year. */
        fun of(context: Context, store: HealthStore, log: MomentLog, sources: Set<MomentSource>, zone: ZoneId): HeartLife {
            val today = LocalDate.now(zone)
            val first = today.minusDays(HeartMovers.WINDOW_DAYS.toLong())
            val read = store.kept(listOf("movers' pulse", first, today, zone)) { read(store, first, today, zone) }
            val from = LocalDayWindow.bounds(first, zone).first
            val life = life(PhonePast(context), log, sources, from, read.until, zone)
            // The days of a mode that is on reach as far as today.
            val unusual = unusualDays(context)
            val calendar = DaysOffStore.calendar(context)
            val found = store.kept(listOf("movers", first, today, zone, UsualChanges.now, life.things)) { HeartMovers.of(read.pulse, life.things, unusual, calendar) { it.kind.group } }
            return HeartLife(read.pulse, life, unusual, calendar, found)
        }

        private fun read(store: HealthStore, first: LocalDate, today: LocalDate, zone: ZoneId): Read {
            val from = LocalDayWindow.bounds(first, zone).first
            val to = LocalDayWindow.bounds(today, zone).second
            val rates = store.minuteHeartRates(from, to)
            val workouts = store.workoutsIn(from - PulseQuarters.RESTED_MIN * 60, to).map { Span(it.start, it.end) }
            val pulse = PulseWithoutSteps.of(rates, store.minuteSteps(from, to), store.maybeAsleep(first, today, today, zone), workouts, zone)
            return Read(pulse, if (rates.size == 0) from else rates.times.last() + 60)
        }

        private fun life(phone: PhonePast, log: MomentLog, sources: Set<MomentSource>, from: Long, until: Long, zone: ZoneId): LifeMoments {
            fun <T> of(source: MomentSource, read: () -> List<T>) = if (source in sources) read() else emptyList()
            val stays = of(MomentSource.PLACES, log::stays)
            return LifeMoments.of(
                meetings = of(MomentSource.CALENDAR) { phone.meetings(from, until) },
                calls = of(MomentSource.CALLS) { phone.calls(from, until) + log.calls() },
                messages = of(MomentSource.MESSAGES, log::messages),
                played = of(MomentSource.MUSIC, log::played),
                used = of(MomentSource.APPS, log::used),
                stays = stays,
                home = StayPoints.home(stays, zone),
                until = until,
                leftOut = log.leftOut().mapTo(HashSet()) { it.group to it.key },
            )
        }
    }
}
