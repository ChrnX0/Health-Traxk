package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.SleepBaseline
import club.touchtech.openmemeband.protocol.activity.SleepDays
import java.time.LocalDate
import java.time.ZoneId

data class DailyPatterns(
    val sleepMinutes: Int?,
    val sleepBaseline: SleepBaseline?,
) {
    companion object {
        fun read(store: HealthStore, date: LocalDate, zone: ZoneId): DailyPatterns {
            val previous = date.minusDays(14)
            val from = previous.minusDays(1).atStartOfDay(zone).toEpochSecond()
            val to = date.plusDays(1).atStartOfDay(zone).toEpochSecond()
            val entries = store.sleeps(from, to).map { session ->
                SleepDays.Entry(session, session.start, session.end, session.recordedSleepMinutes ?: 0, session.nap)
            }
            val nights = SleepDays.group(entries, zone).filter { !it.main.nap }
            val earlier = nights.filter { !it.date.isBefore(previous) && it.date.isBefore(date) }
            return DailyPatterns(
                sleepMinutes = nights.firstOrNull { it.date == date }?.main?.recordedSleepMinutes,
                sleepBaseline = SleepBaseline.from(earlier.map { it.main.recordedSleepMinutes }),
            )
        }
    }
}

/** Stage totals must be complete to compare duration across nights. Zero is valid for a stage. */
internal val HealthStore.Sleep.recordedSleepMinutes: Int?
    get() {
        val deep = deepMin ?: return null
        val light = lightMin ?: return null
        val rem = remMin ?: return null
        if (deep < 0 || light < 0 || rem < 0) return null
        return (deep + light + rem).takeIf { it > 0 }
    }
