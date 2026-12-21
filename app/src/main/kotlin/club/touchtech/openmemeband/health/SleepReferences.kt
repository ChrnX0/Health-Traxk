package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.SleepBaseline
import club.touchtech.openmemeband.protocol.activity.SleepDays
import club.touchtech.openmemeband.protocol.activity.SleepTiming
import java.time.LocalDate
import java.time.ZoneId

/** What the last 14 nights before [night] say is usual for the user. */
internal data class SleepReferences(
    val night: HealthStore.Sleep,
    val date: LocalDate,
    val baseline: SleepBaseline?,
    val timing: SleepTiming?,
) {
    companion object {
        /** The references for the latest main night, or null without one in the last two weeks. */
        fun latest(store: HealthStore, now: Long = System.currentTimeMillis() / 1000L): SleepReferences? {
            val entries = store.sleeps(now - 16 * 86_400L, now + 86_400L).map { session ->
                SleepDays.Entry(session, session.start, session.end, session.recordedSleepMinutes ?: 0, session.nap)
            }
            val nights = SleepDays.group(entries, ZoneId.systemDefault()).filter { !it.main.nap }
            val latest = nights.maxByOrNull { it.main.start } ?: return null
            val start = latest.date.minusDays(14)
            val previous = nights.filter { !it.date.isBefore(start) && it.date.isBefore(latest.date) }.map { it.main }
            return SleepReferences(
                night = latest.main,
                date = latest.date,
                baseline = SleepBaseline.from(previous.map { it.recordedSleepMinutes }),
                timing = SleepTiming.from(previous.map { SleepTiming.localMinute(it.start, it.tz) }),
            )
        }
    }
}
