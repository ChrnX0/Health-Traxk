package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.health.SleepDiaryStore.isAtypicalContext
import club.touchtech.openmemeband.protocol.activity.SleepBaseline
import club.touchtech.openmemeband.protocol.activity.SleepDays
import club.touchtech.openmemeband.protocol.activity.SleepTiming
import java.time.LocalDate
import java.time.ZoneId

/** How long the user usually sleeps and from when, as every page, notice and the band tell it: by [usualBefore] a night. */
internal data class SleepReferences(
    val night: SleepDays.Day<HealthStore.Sleep>,
    val baseline: SleepBaseline?,
    val timing: SleepTiming?,
) {
    val date: LocalDate get() = night.date

    /** Slept in all the night's stretches; null when that isn't known. */
    val sleptMinutes: Int? get() = night.sleptMinutes

    companion object {
        const val DAYS = 14L

        /** The references for the latest night, or null without one in the last two weeks. */
        fun latest(context: Context, store: HealthStore, now: Long = System.currentTimeMillis() / 1000L): SleepReferences? {
            // The latest night can be some days old, and its references are the ones before it, not before today.
            val nights = store.sleeps(now - (2 * DAYS + 3) * 86_400L, now + 86_400L).byDay(ZoneId.systemDefault())
            val latest = nights.filter { !it.main.nap && it.main.end > now - (DAYS + 2) * 86_400L }.maxByOrNull { it.main.start } ?: return null
            val previous = nights.usualBefore(latest.date, unusualDays(context))
            return SleepReferences(latest, SleepBaseline.from(previous.map { it.sleptMinutes }), previous.timing())
        }
    }
}

/** The nights that say what is usual on [date]: the two weeks before it, but for naps and the [unusual] days. */
internal fun List<SleepDays.Day<HealthStore.Sleep>>.usualBefore(date: LocalDate, unusual: Set<Long>): List<SleepDays.Day<HealthStore.Sleep>> {
    val from = date.minusDays(SleepReferences.DAYS)
    return filter { !it.main.nap && it.date >= from && it.date < date && it.date.toEpochDay() !in unusual }
}

internal fun List<SleepDays.Day<HealthStore.Sleep>>.timing(): SleepTiming? =
    SleepTiming.from(map { SleepTiming.localMinute(it.first.start, it.first.tz) })

/** The mornings, in epoch days, the user said weren't ordinary: in the sleep diary, or by a life mode such as a trip. */
internal fun unusualDays(context: Context): Set<Long> =
    SleepDiaryStore.all(context).filterValues { it.isAtypicalContext() }.keys + LifeModeStore.factors(context).keys
