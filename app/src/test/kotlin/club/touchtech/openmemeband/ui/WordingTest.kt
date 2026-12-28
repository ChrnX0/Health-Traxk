package club.touchtech.openmemeband.ui

import android.content.res.Configuration
import android.provider.Settings
import android.text.format.DateUtils
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.AssistantWording
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.putExternal
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.health.putSummary
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.Guidance
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.ui.bandsettings.aqiName
import club.touchtech.openmemeband.ui.components.ScreenClock
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.today.ShortDate
import club.touchtech.openmemeband.ui.today.datePattern
import club.touchtech.openmemeband.ui.today.dateTimeText
import club.touchtech.openmemeband.ui.today.formatMinutes
import club.touchtech.openmemeband.ui.today.fullDate
import club.touchtech.openmemeband.ui.today.monthFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.Period
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** One way to write an hour, a date and a length of time, on every page. */
class WordingTest : RealApp() {
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now()

    private fun nights(count: Int) = repeat(count) { i ->
        val start = today.minusDays(i + 1L).atTime(23, 10).atZone(zone).toEpochSecond()
        val end = start + 425 * 60
        app.features.health.store.putSleep(
            HealthStore.Sleep(start, end, zone.rules.getOffset(Instant.ofEpochSecond(end)).totalSeconds, 60, 365, 0, 0, null, 55, 96, false),
            listOf(HealthStore.Stage(start, end, SleepStage.LIGHT)), "file$start",
        )
    }

    @Test
    fun `a phone on twelve hours never reads twenty-four`() {
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "12")
        try {
            nights(10)
            open()
            go(Route.Sleep())
            assertSees("11:10 PM")
            val twentyFour = texts().filter { Regex("\\b\\d{1,2}:\\d{2}\\b(?!\\s?(AM|PM))").containsMatchIn(it) }
            assertEquals(emptyList<String>(), twentyFour)
        } finally {
            Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
        }
    }

    /** In a language that mostly goes with twelve hours: what another app had measured was told by the language, and not by the phone. */
    @Test
    fun `a phone on twenty-four hours never reads AM or PM`() {
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
        val at = today.minusDays(1).atTime(19, 10).atZone(zone).toEpochSecond()
        app.features.health.store.putExternal(listOf(ExternalRow("p", "pressure", at, at, null, 121.0, 78.0, app = "com.cuff")), 1)
        open("en-rUS")
        go(Route.OtherAppMetric("pressure"))
        assertSees("121/78")
        assertEquals(emptyList<String>(), texts().filter { Regex("\\d\\s(AM|PM)\\b").containsMatchIn(it) })
        assertSees("19:10")
    }

    @Test
    fun `one night is not one nights`() {
        nights(1)
        open()
        go(Route.Sleep())
        tap("Semana")
        assertEquals(emptyList<String>(), texts().filter { Regex("\\b1 (noites|dias|leituras|horas)\\b").containsMatchIn(it) })
        assertSees("1 noite")
    }

    /** Years of days, a month of minutes, the files of a year: "1234 noites" is read twice. */
    @Test
    fun `a count over a thousand has its separator`() {
        open()
        val counts = listOf(
            R.plurals.count_days, R.plurals.count_nights, R.plurals.count_nights_checked, R.plurals.count_readings, R.plurals.count_minutes,
            R.plurals.count_workouts, R.plurals.count_workouts_recorded, R.plurals.traxk_workouts_count, R.plurals.traxk_share_rows, R.plurals.traxk_delete_question,
            R.plurals.backup_saved, R.plurals.h_import_progress, R.plurals.settings_inspector_count, R.plurals.settings_developer_hub_sub_count,
            R.plurals.traxk_route_preview_count, R.plurals.traxk_hc_pending_files, R.plurals.traxk_band_saved_files, R.plurals.traxk_shared_left_out, R.plurals.truth_conn_erase_body,
            R.plurals.hcx_state_held,
            R.plurals.traxk_import_minutes, R.plurals.traxk_import_days, R.plurals.traxk_import_workouts, R.plurals.traxk_import_measurements, R.plurals.traxk_import_vo2,
        ).map { activity.resources.getQuantityString(it, 1_234, 1_234) } +
            activity.resources.getQuantityString(R.plurals.traxk_hc_type_last, 1_234, 1_234, "ontem") + activity.resources.getQuantityString(R.plurals.traxk_import_nights, 1_234, 1_234, 1_234) +
            activity.getString(R.string.traxk_delete_done_count, 1_234)
        assertEquals(emptyList<String>(), counts.filter { "1.234" !in it || "1234" in it })
    }

    @Test
    fun `the month comes first where the language says so`() {
        val day = LocalDate.of(2026, 12, 21)
        assertEquals("Dec\u00A021", ShortDate.DAY.format(Locale.US).format(day))
        assertEquals("Mon, Dec\u00A021", ShortDate.WEEKDAY.format(Locale.US).format(day))
        assertEquals("Mon, Dec\u00A021, 2026", ShortDate.WEEKDAY_YEAR.format(Locale.US).format(day))
        assertEquals("Dec\u00A021, 2026", ShortDate.YEAR.format(Locale.US).format(day))
        assertTrue(ShortDate.DAY.format(Locale.forLanguageTag("pt-BR")).format(day).startsWith("21\u00A0dez"))
    }

    /** "21" at the end of a line and "de dez." on the next read as two things. The year may go down, with the word that leads to it. */
    @Test
    fun `a date keeps its day and its month on one line`() {
        val day = LocalDate.of(2026, 12, 21)
        assertEquals("21\u00A0de\u00A0dez. de\u00A02026", fullDate(Locale.forLanguageTag("pt-BR")).format(day))
        assertEquals("Dec\u00A021, 2026", fullDate(Locale.US).format(day))
        assertEquals("21\u00A0Dec 2026", fullDate(Locale.UK).format(day))
        assertEquals("21.12.2026", fullDate(Locale.GERMANY).format(day))
        assertEquals("2026/12/21", fullDate(Locale.JAPAN).format(day))
        fun said(locale: Locale, fields: String) = DateTimeFormatter.ofPattern(datePattern(locale, fields), locale).format(day)
        assertEquals("seg., 21\u00A0de\u00A0dez.", said(Locale.forLanguageTag("pt-BR"), "EEEdMMM"))
        assertEquals("Mon, Dec\u00A021", said(Locale.US, "EEEdMMM"))
    }

    /** "Melhor dia · qua." and then "24" alone on the next line. */
    @Test
    fun `a day of the week keeps its number`() {
        val day = LocalDate.of(2026, 12, 21)
        assertEquals("seg.\u00A021", ShortDate.IN_PERIOD.format(Locale.forLanguageTag("pt-BR")).format(day))
        assertEquals("Mon\u00A021", ShortDate.IN_PERIOD.format(Locale.US).format(day))
    }

    @Test
    fun `a month has its year as the language writes it`() {
        val day = LocalDate.of(2026, 12, 1)
        assertEquals("dezembro de\u00A02026", monthFormat(Locale.forLanguageTag("pt-BR")).format(day))
        assertEquals("dez. de\u00A02026", monthFormat(Locale.forLanguageTag("pt-BR"), short = true).format(day))
        assertEquals("December 2026", monthFormat(Locale.US).format(day))
        assertEquals("Dec 2026", monthFormat(Locale.US, short = true).format(day))
        // And none where the year is told by the others beside it.
        assertEquals("dezembro" to "December", monthFormat(Locale.forLanguageTag("pt-BR"), year = false).format(day) to monthFormat(Locale.US, year = false).format(day))
    }

    @Test
    fun `a date that Android writes keeps them too`() {
        val at = LocalDate.of(2025, 12, 21).atTime(14, 15).atZone(zone).toInstant().toEpochMilli()
        fun said(vararg flags: Int) = dateTimeText(app, at, flags.fold(DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME) { all, flag -> all or flag })
        open()
        assertEquals("21\u00A0de\u00A0dezembro de\u00A02025 às 14:15", said())
        assertEquals("21\u00A0de\u00A0dez. de\u00A02025, 14:15", said(DateUtils.FORMAT_ABBREV_MONTH))
        assertEquals("21\u00A0de\u00A0dez., 14:15", said(DateUtils.FORMAT_ABBREV_MONTH, DateUtils.FORMAT_NO_YEAR))
        // Where the day is another one, on the other side of the world.
        val short = DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_NO_YEAR
        assertEquals("22\u00A0de\u00A0dez., 02:15", dateTimeText(app, at, short, "Asia/Tokyo"))
    }

    @Test
    fun `a length of time keeps two digits of minutes`() {
        assertEquals("7h\u00A005m", formatMinutes(425))
        assertEquals("38\u00A0min", formatMinutes(38))
    }

    /** "7:05 de 8 h" among lengths written "7h 05m" reads as an hour of the day. */
    @Test
    fun `the goal of sleep tells the night as the rest of the page does`() {
        nights(1)
        open()
        assertSees("7h 05m de 8 h")
        assertGone("7:05")
    }

    @Test
    fun `air quality speaks the language of the app`() {
        open()
        assertEquals("moderada", activity.getString(aqiName(57)))
        assertEquals(R.string.aqi_hazardous, aqiName(301))
    }

    private fun day(date: LocalDate, minuteSteps: Int, steps: Int, active: Int, total: Int) {
        val midnight = date.atStartOfDay(zone)
        val start = midnight.toEpochSecond()
        val offset = midnight.offset.totalSeconds
        app.features.health.store.putSummary(DailySummary(start, offset, steps = steps.toLong(), activeKcal = active, totalKcal = total), start)
        app.features.health.store.putMinutes(offset, listOf(MinuteSample(start + 36_000, steps = minuteSteps, distanceM = 700)))
    }

    /** By the profile [RealApp] fills in. */
    private fun atRest(date: LocalDate) = 10 * 78 + 6.25 * 178 - 5 * Period.between(LocalDate.of(1985, 5, 20), date).years + 5

    private fun kcal(n: Number) = String.format(Locale.forLanguageTag("pt-BR"), "%,d kcal", n.toDouble().roundToInt())

    /** What the band calls a total leaves out the minutes asleep and follows no resting rate. */
    @Test
    fun `a day's total burn holds the body at rest, whatever the band calls a total`() {
        val yesterday = today.minusDays(1)
        day(yesterday, 1_000, 9_000, 450, 1_500)
        open()
        go(Route.MetricDetail(Metric.CALORIES, yesterday))
        assertSees("Repouso estimado")
        assertSees(kcal(atRest(yesterday)))
        assertSees("Gasto total estimado")
        assertSees(kcal(450 + atRest(yesterday).roundToInt()))
        assertGone("1.500 kcal")
    }

    @Test
    fun `today's rest is that of the hours gone by, and without a profile there is none`() {
        ScreenClock.millis = { today.atTime(6, 0).atZone(zone).toInstant().toEpochMilli() }
        try {
            day(today, 1_000, 3_000, 120, 130)
            open()
            go(Route.MetricDetail(Metric.CALORIES, today))
            assertSees(kcal(atRest(today) / 4))
            assertSees(kcal(120 + (atRest(today) / 4).roundToInt()))
            app.features.update { it.copy(profile = null) }
            assertTrue("${texts()}", await { !sees("Repouso estimado") && !sees("Gasto total") })
        } finally {
            ScreenClock.millis = System::currentTimeMillis
        }
    }

    @Test
    fun `the distance of some minutes is a minimum beside the steps of the whole day`() {
        day(today.minusDays(1), 1_000, 9_000, 450, 451)
        open()
        tap("Histórico")
        assertSees("pelo menos 0,7 km")
    }

    /** Told in Portuguese, it answered in Portuguese on a phone in English. */
    @Test
    fun `the assistant is told everything in the language of the app`() {
        for ((language, answer, sources) in listOf(Triple("en", "Answer in English", "Sources:"), Triple("pt-BR", "Responda em português do Brasil", "Fontes:"))) {
            val there = Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) }
            val resources = app.createConfigurationContext(there).resources
            val told = Guidance.Tone.entries.map { AssistantWording.of(resources, it) }
            told.forEach {
                assertTrue(it.instructions, it.instructions.startsWith(answer))
                assertTrue(it.searchInstructions, it.searchInstructions.startsWith(answer))
                assertEquals(sources, it.sources)
            }
            assertEquals("each manner is told in its own words, in $language", told.size, told.map { it.instructions }.toSet().size)
            val other = if (language == "en") Regex("[ãçõéí]| de | não ") else Regex(" the | don't | or ")
            assertEquals("in $language", emptyList<String>(), told.flatMap { listOf(it.instructions, it.searchInstructions, it.question, it.data) }.filter(other::containsMatchIn))
        }
    }
}
