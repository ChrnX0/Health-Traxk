package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.health.SleepDiaryStore.isAtypicalContext
import club.touchtech.openmemeband.protocol.activity.SleepDays
import club.touchtech.openmemeband.protocol.activity.SleepTiming
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.protocol.discovery.Reading
import java.time.LocalDate
import java.time.ZoneId

/** How long the user usually sleeps and from when, as every page, notice and the band tell it: by [usualSleep] and [usualBefore] a night. */
internal data class SleepReferences(
    val night: SleepDays.Day<HealthStore.Sleep>,
    val usual: PersonalRange?,
    val timing: SleepTiming?,
) {
    val date: LocalDate get() = night.date

    /** Slept in all the night's stretches; null when that isn't known. */
    val sleptMinutes: Int? get() = night.sleptMinutes

    companion object {
        /** Days before a night that say when the user usually goes to bed. */
        const val DAYS = 14L

        /** The references for the latest night, or null without one in the last two weeks. */
        fun latest(context: Context, store: HealthStore, now: Long = System.currentTimeMillis() / 1000L): SleepReferences? {
            // The latest night can be some days old, and its references are the ones before it, not before today.
            val nights = store.sleeps(now - (DAYS + PersonalRange.WINDOW_DAYS + 3) * 86_400L, now + 86_400L).byDay(ZoneId.systemDefault())
            val latest = nights.filter { !it.main.nap && it.main.end > now - (DAYS + 2) * 86_400L }.maxByOrNull { it.main.start } ?: return null
            val unusual = unusualDays(context)
            return SleepReferences(latest, nights.usualSleep(latest.date, unusual), nights.usualBefore(latest.date, unusual).timing())
        }
    }
}

/** How long the user usually slept as of the morning of [date], by the same account as every other number of the night. These have to reach [PersonalRange.WINDOW_DAYS] back. */
internal fun List<SleepDays.Day<HealthStore.Sleep>>.usualSleep(date: LocalDate, unusual: Set<Long>): PersonalRange? = PersonalRange.before(
    NightMetric.SLEEP_MINUTES,
    mapNotNull { day -> day.sleptMinutes?.let { Reading(day.date.toEpochDay(), it.toDouble()) } },
    date.toEpochDay(),
    unusual = unusual,
)

/** The nights that say when the user usually goes to bed: the two weeks before [date], but for naps and the [unusual] days. */
internal fun List<SleepDays.Day<HealthStore.Sleep>>.usualBefore(date: LocalDate, unusual: Set<Long>): List<SleepDays.Day<HealthStore.Sleep>> {
    val from = date.minusDays(SleepReferences.DAYS)
    return filter { !it.main.nap && it.date >= from && it.date < date && it.date.toEpochDay() !in unusual }
}

internal fun List<SleepDays.Day<HealthStore.Sleep>>.timing(): SleepTiming? =
    SleepTiming.from(map { SleepTiming.localMinute(it.first.start, it.first.tz) })

/** The mornings, in epoch days, the user said weren't ordinary: in the sleep diary, or by a life mode such as a trip. */
internal fun unusualDays(context: Context): Set<Long> =
    SleepDiaryStore.all(context).filterValues { it.isAtypicalContext() }.keys + LifeModeStore.factors(context).keys
