package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.protocol.discovery.NightHistory
import club.touchtech.openmemeband.protocol.discovery.Reading
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Reads what the discoveries need from the store and the diary. Changes nothing. Call off the main thread. */
internal object DiscoveryHistory {
    const val BAND = "band"
    const val IMPORT = "import"

    /** The band dates a summary at midnight in its own zone; this keeps it on the right day. */
    private const val SUMMARY_SLACK_S = 3 * 3600L

    /** Waking days from [first] to [last]. */
    fun read(context: Context, store: HealthStore, first: LocalDate, last: LocalDate, zone: ZoneId): NightHistory {
        val from = first.atStartOfDay(zone).toEpochSecond()
        val to = last.plusDays(1).atStartOfDay(zone).toEpochSecond()
        fun dayOf(ts: Long) = Instant.ofEpochSecond(ts).atZone(zone).toLocalDate().toEpochDay()
        fun source(imported: Boolean) = if (imported) IMPORT else BAND
        val awake = store.awakeStages(from, to)
        val importedDays = store.importedSummaries(from - SUMMARY_SLACK_S, to)
        return NightHistory.of(
            sleeps = store.sleeps(from, to).map { s ->
                NightHistory.RecordedSleep(
                    s.start, s.end, s.tz, s.nap, s.recordedSleepMinutes, s.avgSpo2, source(s.imported),
                    awake[s.start].orEmpty().map { Span(it.start, it.end) },
                )
            },
            // Both are only ever worked out from the band's own sleep files.
            hrv = store.hrv(from, to).map { NightHistory.Measured(it.start, it.end, it.rmssd, BAND) },
            breathing = store.breathing(from, to).map { NightHistory.Measured(it.start, it.end, it.average, BAND) },
            resting = store.restingHrs(from - SUMMARY_SLACK_S, to)
                .map { (ts, bpm) -> Reading(dayOf(ts + SUMMARY_SLACK_S), bpm.toDouble(), source(ts in importedDays)) }
                .filter { it.day in first.toEpochDay()..last.toEpochDay() }
                .distinctBy { it.day },
            tags = buildMap<Long, Set<String>> {
                SleepDiaryStore.all(context).forEach { (day, entry) -> put(day, entry.factors) }
                LifeModeStore.factors(context).forEach { (day, factors) -> put(day, get(day).orEmpty() + factors) }
            }.filterKeys { it in first.toEpochDay()..last.toEpochDay() },
            versionsLastSeen = FirmwareAnswersStore.list(context).mapNotNull { f -> f.answers.maxOfOrNull { it.at }?.let { dayOf(it / 1000) } },
            zone = zone,
        )
    }
}
