package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.SleepParsers
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.ActivityFileId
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
