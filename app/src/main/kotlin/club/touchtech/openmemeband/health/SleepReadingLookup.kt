package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.SleepParsers
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.SleepReadingSources
import club.touchtech.openmemeband.protocol.activity.SourcedSleepReadings

/** Readings can be stored in an all-day file even when the session uses a separate stages file. */
internal fun HealthStore.sleepReadingSources(sleep: HealthStore.Sleep, files: List<ActivityFile>? = null): SourcedSleepReadings {
    if (sleep.imported) return SourcedSleepReadings(null, null)
    val candidates = (files ?: allDaySleepRawFiles()).mapNotNull { file ->
        runCatching { SleepParsers.readings(file, sleep.start, sleep.end) }.getOrNull()?.let { file.id to it }
    }
    return SleepReadingSources.select(candidates, sleep.start, sleep.end)
}
