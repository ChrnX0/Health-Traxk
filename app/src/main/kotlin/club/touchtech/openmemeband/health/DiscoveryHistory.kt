package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.protocol.discovery.NightHistory
import club.touchtech.openmemeband.protocol.discovery.Reading
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Reads the signals of each night from the store and what the diary says of it, for the discoveries and for whatever tells what is usual. Changes nothing. Call off the main thread. */
internal object DiscoveryHistory {
    const val BAND = "band"

    /** The band's readings as versions before schema 12 averaged them. Too different from [BAND] to be one baseline with it. */
    const val BAND_BEFORE = "band-before"
    const val IMPORT = "import"

    /** Waking days from [first] to [last]. */
    fun read(context: Context, store: HealthStore, first: LocalDate, last: LocalDate, zone: ZoneId): NightHistory {
        val from = first.atStartOfDay(zone).toEpochSecond()
        val to = last.plusDays(1).atStartOfDay(zone).toEpochSecond()
        fun dayOf(ts: Long) = Instant.ofEpochSecond(ts).atZone(zone).toLocalDate().toEpochDay()
        fun source(imported: Boolean) = if (imported) IMPORT else BAND
        val awake = store.awakeStages(from, to)
        return NightHistory.of(
            sleeps = store.sleeps(from, to).map { s ->
                NightHistory.RecordedSleep(
                    s.start, s.end, s.tz, s.nap, s.recordedSleepMinutes, s.avgSpo2, source(s.imported),
                    (if (s.recorded == null) awake[s.start].orEmpty() else store.stages(s).filter { it.stage == SleepStage.AWAKE || it.stage == SleepStage.OUT_OF_BED })
                        .map { Span(it.start, it.end) },
                )
            },
            // Both are only ever worked out from the band's own sleep files.
            hrv = store.hrv(from, to).map { NightHistory.Measured(it.start, it.end, it.rmssd, BAND) },
            breathing = (store.breathing(from, to) - store.hiddenBreathing(from, to).toSet())
                .map { NightHistory.Measured(it.start, it.end, it.average, if (it.seconds == null) BAND_BEFORE else BAND) },
            resting = store.restingHrs(first, last)
                .map { Reading(it.day.toEpochDay(), it.bpm.toDouble(), source(it.imported)) }
                .distinctBy { it.day },
            tags = buildMap<Long, Set<String>> {
                SleepDiaryStore.all(context).forEach { (day, entry) -> put(day, entry.factors) }
                LifeModeStore.factors(context).forEach { (day, factors) -> put(day, get(day).orEmpty() + factors) }
            }.filterKeys { it in first.toEpochDay()..last.toEpochDay() },
            versionsLastSeen = FirmwareAnswersStore.list(context).mapNotNull { f -> f.answers.maxOfOrNull { it.at }?.let { dayOf(it / 1000) } },
            zone = zone,
        ).copy(unusual = unusualDays(context))
    }
}
