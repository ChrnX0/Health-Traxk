package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.SleepBaseline
import club.touchtech.openmemeband.protocol.activity.SleepDays
import club.touchtech.openmemeband.protocol.activity.SleepTiming
import java.time.LocalDate
import java.time.ZoneId

/** What the last 14 nights before [night] say is usual for the user. */
internal data class SleepReferences(
    val night: SleepDays.Day<HealthStore.Sleep>,
    val baseline: SleepBaseline?,
    val timing: SleepTiming?,
) {
    val date: LocalDate get() = night.date

    /** Slept in all the night's stretches; null when that isn't known. */
    val sleptMinutes: Int? get() = night.sleptMinutes

    companion object {
        /** The references for the latest night, or null without one in the last two weeks. */
        fun latest(store: HealthStore, now: Long = System.currentTimeMillis() / 1000L): SleepReferences? {
            val nights = store.sleeps(now - 16 * 86_400L, now + 86_400L).byDay(ZoneId.systemDefault()).filter { !it.main.nap }
            val latest = nights.maxByOrNull { it.main.start } ?: return null
            val start = latest.date.minusDays(14)
            val previous = nights.filter { !it.date.isBefore(start) && it.date.isBefore(latest.date) }
            return SleepReferences(
                night = latest,
                baseline = SleepBaseline.from(previous.map { it.sleptMinutes }),
                timing = SleepTiming.from(previous.map { SleepTiming.localMinute(it.first.start, it.first.tz) }),
            )
        }
    }
}
