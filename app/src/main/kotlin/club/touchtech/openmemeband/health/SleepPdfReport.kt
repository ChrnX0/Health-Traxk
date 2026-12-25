package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.SleepDays
import club.touchtech.openmemeband.protocol.activity.SleepEvidence
import club.touchtech.openmemeband.protocol.activity.SleepSegment
import club.touchtech.openmemeband.protocol.activity.SourcedSleepReadings
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.health.SleepNight
import club.touchtech.openmemeband.ui.today.formatMinutes
import club.touchtech.openmemeband.ui.today.fullDate
import club.touchtech.openmemeband.ui.today.timeFormat
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** User-selected nights, rendered locally for manual review and sharing. */
internal object SleepPdfReport {
    suspend fun share(context: Context, store: HealthStore, nights: List<Pair<LocalDate, SleepDays.Day<HealthStore.Sleep>?>>) {
        val file = withContext(Dispatchers.IO) { report(context, store, nights).pdf(context, File(context.cacheDir, "shared"), "Health-Traxk-sono-") }
        RouteExport.shareFile(context, file, "application/pdf")
    }

    /** A part for each of the [nights], the first one first. Reads the store. */
    fun report(context: Context, store: HealthStore, nights: List<Pair<LocalDate, SleepDays.Day<HealthStore.Sleep>?>>): Report {
        require(nights.isNotEmpty())
        val locale = context.resources.configuration.locales[0]
        val dates = fullDate(locale)
        val clocks = timeFormat(context, locale)
        val rows = nights.sortedBy { it.first }.map { (date, night) -> date to night?.whole { store.stages(it) } }
        val sleeps = rows.mapNotNull { it.second?.session }
        val readingSources = sleeps.zip(store.sleepReadingSources(sleeps)).associate { it.first.start to it.second }
        return Report(
            title = context.getString(R.string.traxk_sleep_pdf_title),
            period = if (rows.size == 1) dates.format(rows.single().first)
            else context.getString(R.string.traxk_sleep_pdf_range, dates.format(rows.first().first), dates.format(rows.last().first)),
            about = listOf(
                context.getString(R.string.traxk_sleep_pdf_summary, rows.count { it.second != null }, context.counted(R.plurals.count_days, rows.size)),
                context.getString(R.string.traxk_sleep_pdf_limits),
            ),
            parts = rows.map { (date, night) ->
                val lines = night?.let { lines(context, store, it, clocks, readingSources[it.session.start]) } ?: listOf(context.getString(R.string.traxk_sleep_pdf_missing))
                Report.Part(dates.format(date), lines.map { Report.Line(it) }, whole = true)
            },
        )
    }

    private fun lines(context: Context, store: HealthStore, night: SleepNight, clocks: DateTimeFormatter, sources: SourcedSleepReadings?): List<String> {
        val (sleep, stages) = night
        val phone = ZoneId.systemDefault()
        val (start, end) = Instant.ofEpochSecond(sleep.start) to Instant.ofEpochSecond(sleep.end)
        val own = if (sleep.tz in -64_800..64_800) ZoneOffset.ofTotalSeconds(sleep.tz) else null
        val away = own != null && own != phone.rules.getOffset(start) && own != phone.rules.getOffset(end)
        val hours = clocks.withZone(own ?: phone)
        val readings = sources?.readings
        val evidence = SleepEvidence.of(sleep.start, sleep.end, stages.map { SleepSegment(it.start, it.end, it.stage) }, readings)
        val asleep = sleep.recordedSleepMinutes
        return buildList {
            add(context.getString(if (sleep.imported) R.string.traxk_sleep_source_import else R.string.traxk_sleep_source_band))
            add(context.getString(if (away) R.string.traxk_sleep_pdf_window_away else R.string.traxk_sleep_pdf_window, hours.format(start), hours.format(end)))
            if (asleep == null) add(context.getString(R.string.traxk_sleep_pdf_missing_duration))
            else add(context.getString(R.string.traxk_sleep_briefing_duration, formatMinutes(asleep)))
            add(context.getString(R.string.traxk_sleep_evidence_stages, evidence.stagedPercent))
            fun times(n: Int) = context.counted(R.plurals.alerts_rules_times, n)
            add(context.getString(R.string.traxk_sleep_evidence_interruptions, times(evidence.awakenings), times(evidence.outOfBed)))
            listOf(Triple(R.string.traxk_sleep_hr_series, evidence.heartRate, sources?.heartRate),
                Triple(R.string.traxk_sleep_oxygen_series, evidence.oxygen, sources?.oxygen))
                .forEach { (label, samples, source) ->
                    if (samples != null) {
                        add(context.getString(R.string.traxk_sleep_evidence_samples, context.getString(label), context.counted(R.plurals.count_readings, samples.count), samples.percent))
                        if (source != null) add(context.getString(R.string.traxk_sleep_reading_source, source.series.intervalSeconds))
                    } else {
                        add(context.getString(R.string.traxk_sleep_evidence_missing, context.getString(label)))
                    }
                }
            sleep.avgHr?.let { add(context.getString(R.string.traxk_sleep_pdf_heart_rate, it)) }
            sleep.avgSpo2?.let { add(context.getString(R.string.traxk_sleep_pdf_oxygen, it)) }
            store.hrvFor(sleep.start, sleep.end)?.let { add(context.getString(R.string.traxk_sleep_pdf_hrv, it)) }
        }
    }
}
