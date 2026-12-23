package club.touchtech.openmemeband.health

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.SleepDays
import club.touchtech.openmemeband.protocol.activity.SleepEvidence
import club.touchtech.openmemeband.protocol.activity.SleepSegment
import club.touchtech.openmemeband.protocol.activity.SourcedSleepReadings
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.health.SleepNight
import club.touchtech.openmemeband.ui.today.formatMinutes
import club.touchtech.openmemeband.ui.today.timeFormat
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** User-selected nights, rendered locally for manual review and sharing. */
internal object SleepPdfReport {
    suspend fun share(context: Context, store: HealthStore, nights: List<Pair<LocalDate, SleepDays.Day<HealthStore.Sleep>?>>) {
        require(nights.isNotEmpty())
        val file = withContext(Dispatchers.IO) {
            val locale = context.resources.configuration.locales[0]
            val dates = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
            val clocks = timeFormat(context, locale)
            val rows = nights.sortedBy { it.first }.map { (date, night) -> date to night?.whole { store.stages(it.start) } }
            val sleeps = rows.mapNotNull { it.second?.session }
            val readingSources = sleeps.zip(store.sleepReadingSources(sleeps)).associate { it.first.start to it.second }
            val range = if (rows.size == 1) dates.format(rows.single().first)
            else context.getString(R.string.traxk_sleep_pdf_range, dates.format(rows.first().first), dates.format(rows.last().first))
            val summary = context.getString(R.string.traxk_sleep_pdf_summary, rows.count { it.second != null }, context.counted(R.plurals.count_days, rows.size))
            val dir = File(context.cacheDir, "shared").apply { mkdirs() }
            val target = File.createTempFile("Health-Traxk-sono-", ".pdf", dir)
            try {
                val document = PdfDocument()
                try {
                    val layout = ReportLayout(document, context.getString(R.string.traxk_sleep_pdf_title), range)
                    try {
                        layout.add(summary, context.getString(R.string.traxk_sleep_pdf_limits))
                        for ((date, night) in rows) {
                            layout.add(dates.format(date), body(context, store, night, clocks, night?.let { readingSources[it.session.start] }))
                        }
                    } finally {
                        layout.finish()
                    }
                    target.outputStream().buffered().use(document::writeTo)
                } finally {
                    document.close()
                }
                target
            } catch (failure: Exception) {
                target.delete()
                throw failure
            }
        }
        RouteExport.shareFile(context, file, "application/pdf")
    }

    private fun body(context: Context, store: HealthStore, night: SleepNight?, clocks: DateTimeFormatter, sources: SourcedSleepReadings?): String {
        val (sleep, stages) = night ?: return context.getString(R.string.traxk_sleep_pdf_missing)
        val zone = if (sleep.tz in -64_800..64_800) ZoneOffset.ofTotalSeconds(sleep.tz) else ZoneId.systemDefault()
        val readings = sources?.readings
        val evidence = SleepEvidence.of(sleep.start, sleep.end, stages.map { SleepSegment(it.start, it.end, it.stage) }, readings)
        val asleep = sleep.recordedSleepMinutes
        return buildList {
            add(context.getString(if (sleep.imported) R.string.traxk_sleep_source_import else R.string.traxk_sleep_source_band))
            add(context.getString(R.string.traxk_sleep_pdf_window,
                clocks.withZone(zone).format(Instant.ofEpochSecond(sleep.start)),
                clocks.withZone(zone).format(Instant.ofEpochSecond(sleep.end))))
            if (asleep == null) add(context.getString(R.string.traxk_sleep_pdf_missing_duration))
            else add(context.getString(R.string.traxk_sleep_briefing_duration, formatMinutes(asleep)))
            add(context.getString(R.string.traxk_sleep_evidence_stages, evidence.stagedPercent))
            add(context.getString(R.string.traxk_sleep_evidence_interruptions, evidence.awakenings, evidence.outOfBed))
            listOf(Triple(R.string.traxk_sleep_hr_series, evidence.heartRate, sources?.heartRate),
                Triple(R.string.traxk_sleep_oxygen_series, evidence.oxygen, sources?.oxygen))
                .forEach { (label, samples, source) ->
                    if (samples != null) {
                        add(context.getString(R.string.traxk_sleep_evidence_samples, context.getString(label), context.counted(R.plurals.count_readings, samples.count), samples.percent))
                        if (source != null) add(context.getString(R.string.traxk_sleep_reading_source, source.file.subtype, source.file.version, source.series.intervalSeconds))
                    } else {
                        add(context.getString(R.string.traxk_sleep_evidence_missing, context.getString(label)))
                    }
                }
            sleep.avgHr?.let { add(context.getString(R.string.traxk_sleep_pdf_heart_rate, it)) }
            sleep.avgSpo2?.let { add(context.getString(R.string.traxk_sleep_pdf_oxygen, it)) }
            store.hrvFor(sleep.start, sleep.end)?.let { add(context.getString(R.string.traxk_sleep_pdf_hrv, it)) }
        }.joinToString("\n")
    }

    private class ReportLayout(private val pdf: PdfDocument, private val title: String, private val range: String) {
        private val heading = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(25, 66, 62)
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
        }
        private val body = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.DKGRAY; textSize = 11f }
        private val header = TextPaint(heading).apply { textSize = 23f }
        private var number = 0
        private var page: PdfDocument.Page = newPage()
        private var y = CONTENT_START

        fun add(title: String, text: String) {
            val label = block(title, heading)
            val content = block(text, body)
            if (y > CONTENT_START && y + label.height + content.height + 22 > BOTTOM) {
                pdf.finishPage(page)
                page = newPage()
                y = CONTENT_START
            }
            draw(label)
            y += 4
            draw(content)
            y += 16
        }

        fun finish() = pdf.finishPage(page)

        private fun block(text: String, paint: TextPaint) = StaticLayout.Builder
            .obtain(text, 0, text.length, paint, WIDTH - 2 * MARGIN)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(false)
            .build()

        private fun draw(text: StaticLayout) {
            val canvas = page.canvas
            canvas.save()
            canvas.translate(MARGIN.toFloat(), y.toFloat())
            text.draw(canvas)
            canvas.restore()
            y += text.height
        }

        private fun newPage(): PdfDocument.Page {
            val next = pdf.startPage(PdfDocument.PageInfo.Builder(WIDTH, HEIGHT, ++number).create())
            next.canvas.drawText(title, MARGIN.toFloat(), 57f, header)
            next.canvas.drawText(range, MARGIN.toFloat(), 80f, body)
            next.canvas.drawText(number.toString(), (WIDTH - MARGIN - 20).toFloat(), (HEIGHT - 34).toFloat(), body)
            return next
        }

        private companion object {
            const val WIDTH = 595
            const val HEIGHT = 842
            const val MARGIN = 44
            const val CONTENT_START = 103
            const val BOTTOM = 785
        }
    }
}
