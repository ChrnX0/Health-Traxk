package club.touchtech.openmemeband.ui.trends

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import club.touchtech.openmemeband.health.NightInBed
import club.touchtech.openmemeband.health.NightLow
import club.touchtech.openmemeband.health.NightMoves
import club.touchtech.openmemeband.health.byDay
import club.touchtech.openmemeband.health.inBedMinutes
import club.touchtech.openmemeband.health.nightInBed
import club.touchtech.openmemeband.health.nightLow
import club.touchtech.openmemeband.health.nightMoves
import club.touchtech.openmemeband.health.nightQuality
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.DiscoveryHistory
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.asOne
import club.touchtech.openmemeband.health.sleeps
import club.touchtech.openmemeband.health.workoutsIn
import club.touchtech.openmemeband.health.recordedSleepMinutes
import club.touchtech.openmemeband.protocol.activity.DayRibbon
import club.touchtech.openmemeband.protocol.activity.SleepDays
import club.touchtech.openmemeband.protocol.activity.TodayStory
import club.touchtech.openmemeband.protocol.discovery.NightHistory
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.NightSignature
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.ui.ribbon.RibbonSource
import club.touchtech.openmemeband.ui.today.Vital
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What opens the Sleep screen: how the night went against the user's own, what it resembles, and its ribbon. */
internal data class NightStory(
    val length: TodayStory.Headline,
    val vitals: List<Vital>,
    /** The diary factor the most similar nights share more than chance explains, with how many of them have it. */
    val resembles: Resemblance?,
    val ribbon: DayRibbon.Day,
    /** Null when the all-day readings hold too little of the night. */
    val low: NightLow? = null,
    /** Null when nobody knows when they lay down. */
    val inBed: NightInBed? = null,
    /** Null when the band kept too little of the night's movement. */
    val moves: NightMoves? = null,
) {
    data class Resemblance(val factor: SleepDiaryStore.Factor, val hits: Int, val nights: Int)

    val hasRibbon: Boolean get() = ribbon.slots.count { it.read } >= MIN_SLOTS

    private companion object {
        const val MIN_SLOTS = 6
    }
}

internal class NightStoryViewModel(application: Application) : AndroidViewModel(application) {
    private val store = application.features.health.store
    private val cache = object : LinkedHashMap<Pair<LocalDate, Long>, NightStory>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<LocalDate, Long>, NightStory>?) = size > 12
    }

    suspend fun load(night: SleepDays.Day<HealthStore.Sleep>, version: Long): NightStory = withContext(Dispatchers.IO) {
        val key = night.date to version * 31 + night.asOne.start
        synchronized(cache) { cache[key] } ?: read(night).also { synchronized(cache) { cache[key] = it } }
    }

    private fun read(night: SleepDays.Day<HealthStore.Sleep>): NightStory {
        val date = night.date
        val sleep = night.asOne
        val zone = ZoneId.systemDefault()
        val day = date.toEpochDay()
        val history = DiscoveryHistory.read(getApplication(), store, date.minusDays(HISTORY_DAYS), date, zone)
        val tonight = NightMetric.entries.mapNotNull { metric -> history.readings[metric]?.lastOrNull { it.day == day }?.let { metric to it } }.toMap()
        val vitals = tonight.map { (metric, r) -> Vital(metric, r.value, PersonalRange.before(metric, history.readings.getValue(metric), day, r.source), store.nightQuality(metric, date, zone)) }
        val slept = vitals.firstOrNull { it.metric == NightMetric.SLEEP_MINUTES }
        val length = TodayStory.past(
            TodayStory.Facts(
                sleptMinutes = slept?.value?.toInt() ?: sleep.recordedSleepMinutes,
                inBedMinutes = sleep.inBedMinutes,
                sleepNormal = slept?.range?.let { TodayStory.Normal(it.low, it.typical.value, it.high) },
            ),
        )
        val normal = RibbonSource.history(store, RibbonSource.anchor(date), zone).normal
        val nights = store.sleeps(date.minusDays(PersonalRange.WINDOW_DAYS + 1L).atStartOfDay(zone).toEpochSecond(), sleep.start).byDay(zone)
        val earlier = nights.map { it.date to it.asOne }
        return NightStory(
            length, vitals, resemblance(date, history, zone), RibbonSource.day(store, date, zone, normal).between(sleep.start, sleep.end),
            store.nightLow(date, sleep, earlier), store.nightInBed(date, sleep, earlier), store.nightMoves(night, nights),
        )
    }

    /** Late workouts are recorded, so they count even on nights without a diary; the other factors need one. */
    private fun resemblance(date: LocalDate, history: NightHistory, zone: ZoneId): NightStory.Resemblance? {
        val sources = history.readings.mapValues { (_, nights) -> nights.lastOrNull { it.day <= date.toEpochDay() }?.source }
        val days = history.readings.values.flatten().filter { it.day <= date.toEpochDay() }.map { it.day }.distinct()
        val from = date.minusDays(HISTORY_DAYS + 1).atStartOfDay(zone).toEpochSecond()
        val ends = store.workoutsIn(from, date.plusDays(1).atStartOfDay(zone).toEpochSecond()).map { it.end }
        val late = history.sleeps.filter { s -> !s.nap && ends.any { it in s.start - LATE_S..s.start } }.map { Math.floorDiv(it.end + it.tzOffsetSeconds, 86_400L) }.toSet()
        val values = days.associateWith { d ->
            history.readings.mapNotNull { (metric, nights) -> nights.firstOrNull { it.day == d && it.source == sources[metric] }?.let { metric to it.value } }.toMap()
        }
        fun ask(tags: (Long) -> Set<String>?): NightStory.Resemblance? {
            val nights = values.map { (d, v) -> NightSignature.Night(d, v, tags(d)) }
            val night = nights.firstOrNull { it.day == date.toEpochDay() } ?: return null
            val tag = NightSignature.of(night, nights)?.tags?.firstOrNull { it.standsOut && it.percent.value > it.usualPercent } ?: return null
            val factor = SleepDiaryStore.Factor.entries.firstOrNull { it.key == tag.tag } ?: return null
            return NightStory.Resemblance(factor, Math.round(tag.percent.value * tag.percent.nights / 100).toInt(), tag.percent.nights)
        }
        val workout = SleepDiaryStore.Factor.LATE_WORKOUT.key
        return ask { d -> if (d in late) setOf(workout) else emptySet() } ?: ask { d -> history.tags[d]?.minus(workout) }
    }

    private companion object {
        /** Enough nights to look alike, few enough that the body is still the same one. */
        const val HISTORY_DAYS = 180L

        /** A workout ending this close to bedtime is a late one. */
        const val LATE_S = 4 * 3600L
    }
}
