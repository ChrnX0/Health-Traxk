package club.touchtech.openmemeband.ui

import android.provider.Settings
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.health.putSummary
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.ui.bandsettings.aqiName
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.today.ShortDate
import club.touchtech.openmemeband.ui.today.formatMinutes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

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

    @Test
    fun `one night is not one nights`() {
        nights(1)
        open()
        go(Route.Sleep())
        tap("Semana")
        assertEquals(emptyList<String>(), texts().filter { Regex("\\b1 (noites|dias|leituras|horas)\\b").containsMatchIn(it) })
        assertSees("1 noite")
    }

    @Test
    fun `the month comes first where the language says so`() {
        val day = LocalDate.of(2026, 12, 21)
        assertEquals("Dec 21", ShortDate.DAY.format(Locale.US).format(day))
        assertEquals("Mon, Dec 21", ShortDate.WEEKDAY.format(Locale.US).format(day))
        assertEquals("Dec 21, 2026", ShortDate.YEAR.format(Locale.US).format(day))
        assertTrue(ShortDate.DAY.format(Locale.forLanguageTag("pt-BR")).format(day).startsWith("21 dez"))
    }

    @Test
    fun `a length of time keeps two digits of minutes`() {
        assertEquals("7h\u00A005m", formatMinutes(425))
        assertEquals("38\u00A0min", formatMinutes(38))
    }

    @Test
    fun `air quality speaks the language of the app`() {
        open()
        assertEquals("moderada", activity.getString(aqiName(57)))
        assertEquals(R.string.aqi_hazardous, aqiName(301))
    }

    /** A night's normal comes from 60 days, the readiness score's from 30 and the usual sleep length from 14: "usual" alone hid that they differ. */
    @Test
    fun `a comparison says how many days it looks back`() {
        val sixty = listOf(R.string.low_within, R.string.low_above, R.string.low_below, R.string.ux_vital_reference, R.string.trends_hrv_range)
        val thirty = listOf(R.string.traxk_morning_hrv_low, R.string.traxk_pattern_hrv_reference, R.string.readiness_chip_hrv, R.string.readiness_chip_resting_hr)
        val fourteen = listOf(
            R.string.traxk_sleep_pattern_short, R.string.traxk_sleep_pattern_long, R.string.traxk_sleep_pattern_similar, R.string.traxk_pattern_sleep_short,
            R.string.traxk_morning_sleep_short, R.string.traxk_morning_sleep_long, R.string.traxk_morning_sleep_on_target,
        )
        for ((days, ids) in listOf("60" to sixty, "30" to thirty, "14" to fourteen)) {
            ids.forEach { assertTrue(app.getString(it), Regex("\\b$days (days|dias)|$days-day").containsMatchIn(app.resources.getText(it))) }
        }
    }

    private fun day(date: LocalDate, minuteSteps: Int, steps: Int, active: Int, total: Int) {
        val start = date.atStartOfDay(zone).toEpochSecond()
        app.features.health.store.putSummary(DailySummary(start, 0, steps = steps.toLong(), activeKcal = active, totalKcal = total), start)
        app.features.health.store.putMinutes(0, listOf(MinuteSample(start + 36_000, steps = minuteSteps, distanceM = 700)))
    }

    @Test
    fun `calories that only count activity are not shown as rest`() {
        day(today, 1_000, 9_000, 450, 451)
        day(today.minusDays(1), 1_000, 9_000, 450, 2_100)
        open()
        go(Route.MetricDetail(Metric.CALORIES, today.minusDays(1)))
        assertSees("Repouso estimado")
        go(Route.MetricDetail(Metric.CALORIES, today))
        assertGone("Repouso estimado")
    }

    @Test
    fun `the distance of some minutes is a minimum beside the steps of the whole day`() {
        day(today.minusDays(1), 1_000, 9_000, 450, 451)
        open()
        tap("Histórico")
        assertSees("pelo menos 0,7 km")
    }
}
