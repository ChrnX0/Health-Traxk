package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.SleepParsers
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.ActivityFileId
import club.touchtech.openmemeband.protocol.activity.MinuteSleepReadings
import club.touchtech.openmemeband.protocol.activity.SleepReadingSeries
import club.touchtech.openmemeband.protocol.activity.SleepReadings
import club.touchtech.openmemeband.protocol.activity.SleepReadingSources
import club.touchtech.openmemeband.protocol.activity.SourcedSleepReadings

/** Readings can be stored in an all-day file even when the session uses a separate stages file. */
internal fun HealthStore.sleepReadingSources(sleep: HealthStore.Sleep, files: List<ActivityFile>? = null): SourcedSleepReadings {
    return sleepReadingSources(listOf(sleep), files).single()
}

internal fun HealthStore.sleepReadingSources(sleeps: List<HealthStore.Sleep>, files: List<ActivityFile>? = null): List<SourcedSleepReadings> {
    val indices = sleeps.indices.filter { !sleeps[it].imported }
    if (indices.isEmpty()) return sleeps.map { SourcedSleepReadings(null, null) }
    val windows = indices.map { sleeps[it].start to sleeps[it].end }
    val candidates = List(sleeps.size) { mutableListOf<Pair<ActivityFileId, SleepReadings>>() }
    for (file in files?.asSequence() ?: allDaySleepRawFiles(windows.minOf { it.first }, windows.maxOf { it.second })) {
        val readings = runCatching { SleepParsers.readingsForWindows(file, windows) }.getOrNull() ?: continue
        indices.forEachIndexed { index, sleepIndex ->
            readings[index]?.takeIf { it.heartRate != null || it.oxygen != null }?.let { candidates[sleepIndex] += file.id to it }
        }
    }
    return sleeps.mapIndexed { index, sleep -> SleepReadingSources.select(candidates[index], sleep.start, sleep.end) }
}

/** The heart rate and the oxygen of a night as they are [shown], the [sources] of those that came from a sleep file, and whether some are the day's, one a minute. */
internal class NightReadings(val shown: SleepReadings, val sources: SourcedSleepReadings, val byMinute: Boolean)

/**
 * What every page shows of [night]'s heart rate and oxygen, out of what was [found] in the sleep files and the day's minutes: a night brought in from another app has
 * no sleep file, and a file can hold only a few readings.
 */
internal fun HealthStore.nightReadings(night: HealthStore.Sleep, found: SourcedSleepReadings = sleepReadingSources(night)): NightReadings {
    val inFile = found.readings
    val minutes = minutes(night.start, night.end)
    fun fuller(file: SleepReadingSeries?, values: List<Pair<Long, Int?>>) =
        MinuteSleepReadings.fuller(file, MinuteSleepReadings.series(values, night.start, night.end), night.start, night.end)
    val shown = SleepReadings(fuller(inFile.heartRate, minutes.map { it.time to it.hr }), fuller(inFile.oxygen, minutes.map { it.time to it.spo2 }))
    // Only name a file as the source of the readings that came from it.
    val sources = SourcedSleepReadings(found.heartRate?.takeIf { it.series == shown.heartRate }, found.oxygen?.takeIf { it.series == shown.oxygen })
    return NightReadings(shown, sources, shown != inFile)
}
