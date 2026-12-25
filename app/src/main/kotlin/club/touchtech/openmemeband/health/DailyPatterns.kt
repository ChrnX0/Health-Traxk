package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import java.time.LocalDate
import java.time.ZoneId

/** The minutes slept in a day's night, beside what was usual for the user until then. */
data class DailyPatterns(
    val sleepMinutes: Int?,
    val usualSleep: PersonalRange?,
) {
    companion object {
        fun read(context: Context, store: HealthStore, date: LocalDate, zone: ZoneId): DailyPatterns {
            val from = date.minusDays(PersonalRange.WINDOW_DAYS + 1L).atStartOfDay(zone).toEpochSecond()
            val to = date.plusDays(1).atStartOfDay(zone).toEpochSecond()
            val nights = store.sleeps(from, to).byDay(zone)
            return DailyPatterns(
                sleepMinutes = nights.firstOrNull { it.date == date && !it.main.nap }?.sleptMinutes,
                usualSleep = nights.usualSleep(date, unusualDays(context), DaysOffStore.calendar(context)),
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
