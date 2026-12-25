package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.discovery.DayLevel
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import java.time.LocalDate
import java.time.ZoneId

/** The stress of a day against what is usual in the hours it was read in. Call off the main thread. */
internal object StressLevels {
    /** Of each day from [first] to [last] with enough of it read. */
    fun of(context: Context, store: HealthStore, first: LocalDate, last: LocalDate, zone: ZoneId): Map<LocalDate, DayLevel> =
        // A mode that is on reaches as far as today.
        store.kept(listOf("stress", first, last, zone, LocalDate.now(), UsualChanges.now)) {
            val read = store.hourlyStress(first.minusDays(PersonalRange.WINDOW_DAYS.toLong()), last, zone)
            val unusual = unusualDays(context)
            val calendar = DaysOffStore.calendar(context)
            read.keys.filter { it >= first }.mapNotNull { day -> DayLevel.of(read, day, unusual, calendar)?.let { day to it } }.toMap()
        }
}
