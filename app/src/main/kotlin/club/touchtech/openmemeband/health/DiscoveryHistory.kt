package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.protocol.discovery.NightHistory
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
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

    /**
     * The nights that say what is usual on each day from [first] to [date], with their own. Read once for all that a screen shows of them:
     * three parts of Today ask at the same time. Who looks for a night that the store hasn't told of yet ([HealthStore.changes]) goes by [read].
     */
    fun upTo(context: Context, store: HealthStore, date: LocalDate, zone: ZoneId, first: LocalDate = date): NightHistory {
        val files = listOf(UsualChanges.now, FirmwareAnswersStore.changes.value)
        // A mode that is on reaches as far as today.
        return store.kept(listOf("nights", first, date, zone, LocalDate.now(), files)) {
            read(context, store, first.minusDays(PersonalRange.WINDOW_DAYS + 1L), date, zone)
        }
    }

    /** Waking days from [first] to [last]. */
    fun read(context: Context, store: HealthStore, first: LocalDate, last: LocalDate, zone: ZoneId): NightHistory {
        val from = first.atStartOfDay(zone).toEpochSecond()
        val to = last.plusDays(1).atStartOfDay(zone).toEpochSecond()
        fun dayOf(ts: Long) = Instant.ofEpochSecond(ts).atZone(zone).toLocalDate().toEpochDay()
        fun source(imported: Boolean) = if (imported) IMPORT else BAND
        val awake = store.awakeStages(from, to)
        val sleeps = store.sleeps(from, to)
        return NightHistory.of(
            sleeps = sleeps.map { s ->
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
        ).copy(unusual = unusualDays(context), calendar = DaysOffStore.calendar(context), stages = sleeps.byDay(zone).stages())
    }
}

/** What is usual for the average of each number of the nights from [first] to [last]. Without those that can't tell it. */
internal fun NightHistory.usualAverages(first: LocalDate, last: LocalDate): Map<NightMetric, PersonalRange> =
    NightMetric.entries.mapNotNull { metric -> usualAverage(metric, first.toEpochDay(), last.toEpochDay())?.let { metric to it } }.toMap()
