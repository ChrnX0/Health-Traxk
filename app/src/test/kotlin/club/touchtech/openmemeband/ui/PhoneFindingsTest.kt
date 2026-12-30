package club.touchtech.openmemeband.ui

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.AlarmClock
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.ShortDate
import club.touchtech.openmemeband.ui.trends.stretches
import club.touchtech.openmemeband.ui.workouts.ribbonLength
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** What a real phone with two days of history showed: numbers that said too little, and buttons that looked like text. */
class PhoneFindingsTest : RealApp() {
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now()

    private fun midnight(day: LocalDate) = day.atStartOfDay(zone).toEpochSecond()
    private fun offset(at: Long) = zone.rules.getOffset(Instant.ofEpochSecond(at)).totalSeconds

    private fun put(table: String, vararg values: Pair<String, Any>) {
        val row = ContentValues()
        values.forEach { (k, v) -> row.put(k, (v as Number).toLong()) }
        app.features.health.store.writableDatabase.insertOrThrow(table, null, row)
    }

    private fun summary(day: LocalDate, vararg values: Pair<String, Any>) = put("summaries", "ts" to midnight(day), "tz" to offset(midnight(day)), *values)

    /** The night that ended [back] days ago. */
    private fun night(back: Long) {
        val start = today.minusDays(back + 1).atTime(23, 0).atZone(zone).toEpochSecond()
        val end = start + 420 * 60
        app.features.health.store.putSleep(
            HealthStore.Sleep(start, end, offset(end), 60, 360, 0, 0, null, 55, 96, false),
            listOf(HealthStore.Stage(start, end, SleepStage.LIGHT)), "file$start",
        )
    }

    private fun picked(label: String): Boolean = nodes().any { words(it) == label && it.config.getOrNull(SemanticsProperties.Selected) == true }

    private fun choice(n: SemanticsNode) = n.config.getOrNull(SemanticsProperties.Selected) != null

    @Test
    fun `text without a colour of its own follows the theme`() {
        for (dark in listOf(false, true)) {
            var said = Color.Unspecified
            var wanted = Color.Unspecified
            render("ink", dark) {
                said = LocalContentColor.current
                wanted = Omb.colors.text
            }
            assertEquals(wanted, said)
        }
    }

    @Test
    fun `an alarm set on the phone is said to be the phone's, and opens there`() {
        val ring = System.currentTimeMillis() + 60 * 60_000L
        val show = PendingIntent.getActivity(app, 0, Intent(), PendingIntent.FLAG_IMMUTABLE)
        (app.getSystemService(Context.ALARM_SERVICE) as AlarmManager).setAlarmClock(AlarmManager.AlarmClockInfo(ring, show), show)
        open()
        tap("Despertador do celular")
        assertEquals(AlarmClock.ACTION_SHOW_ALARMS, shadowOf(activity).nextStartedActivity?.action)
    }

    /** Clocks keep their list behind this permission, which Android gives to any app that asks. On Samsung's a touch did nothing without it. */
    @Test
    fun `the app may open the alarms of the phone's clock`() {
        val asked = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        assertTrue(asked.sorted().toString(), Manifest.permission.SET_ALARM in asked)
    }

    /** Samsung's clock gives Android the hour to go to bed too. Of what comes after it Android says nothing. */
    @Test
    fun `what comes first on the phone without being an alarm isn't said to be one`() {
        PhoneClockApp(app, PhoneClockApp.Kind.SAMSUNG).remindsAt(inMinutes(30))
        open()
        tap(app.getString(R.string.line_open_day))
        assertSees("Agora")
        assertGone("Despertador do celular")
    }

    /** A touch on it opens the clock, and whoever comes back from there may have changed it. */
    @Test
    fun `an alarm moved on the phone is seen on the way back`() {
        val clock = PhoneClockApp(app)
        val (first, second) = inMinutes(90) to inMinutes(45)
        clock.setFor(first)
        open()
        assertSees(hour(first))
        leave()
        clock.setFor(second)
        comeBack()
        assertSees(hour(second))
        assertGone(hour(first))
    }

    private fun inMinutes(n: Int) = System.currentTimeMillis() + n * 60_000L
    private fun hour(at: Long) = DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(at).atZone(zone))

    @Test
    fun `two numbers with one reading are not drawn as a range`() {
        summary(today.minusDays(1), "steps" to 4_200)
        night(0)
        open()
        go(Route.Explorer)
        assertSees("Passos: 4.200")
        assertEquals(emptyList<String>(), texts().filter { Regex(": (.+) – \\1$").containsMatchIn(it) })
        assertFalse("a chart of one point", sees("dia a dia"))
        assertSees("a partir de dois dias")
    }

    @Test
    fun `days side by side open on the shortest stretch that holds the history`() {
        night(0)
        night(1)
        open()
        go(Route.RibbonField)
        assertTrue("${texts()}", await { picked("7 dias") })
        tap("1 ano")
        rotate()
        assertTrue(await { picked("1 ano") })
    }

    @Test
    fun `days side by side open on the year when there is one`() {
        night(0)
        night(90)
        open()
        go(Route.RibbonField)
        assertTrue("${texts()}", await { picked("1 ano") })
    }

    @Test
    fun `nights drawn as dots say which nights they are`() {
        (0L..3L).forEach(::night)
        open()
        go(Route.Discoveries)
        // Two weeks at least, however short the history.
        val first = today.minusDays(13)
        val format = (if (first.year == today.year) ShortDate.DAY else ShortDate.YEAR).format(Locale.forLanguageTag("pt-BR"))
        assertExactly(first.format(format).replace('\u00A0', ' '))
        assertExactly(today.format(ShortDate.DAY.format(Locale.forLanguageTag("pt-BR"))).replace('\u00A0', ' '))
    }

    @Test
    fun `moving a night's hours is done with buttons that say minutes`() {
        night(0)
        open()
        go(Route.Sleep())
        tap("Ajustar horários")
        assertSees("−5 min")
        assertSees("+5 min")
    }

    @Test
    fun `a workout has one length`() {
        val start = System.currentTimeMillis() / 1000 - 86_400
        put("workouts", "start" to start, "end_ts" to start + 1_803, "tz" to offset(start), "sport" to 1, "duration_s" to 1_800, "avg_hr" to 130)
        (0..30).forEach { put("workout_samples", "workout" to start, "ts" to start + it * 60L, "hr" to 120 + it) }
        open()
        go(Route.Workout(start))
        assertSees("30:00")
        assertSees("O treino em fita")
        assertFalse("${texts()}", sees("30:03"))
    }

    @Test
    fun `vitality says it is the week's`() {
        summary(today.minusDays(1), "steps" to 900, "vitality_total" to 42)
        open()
        go(Route.MetricDetail(Metric.STEPS, today.minusDays(1)))
        assertSees("Vitalidade em 7 dias")
    }

    @Test
    fun `days that met the goal are counted in words, as on the other pages`() {
        summary(today.minusDays(1), "steps" to 900)
        open()
        tap("Histórico")
        tap("Trimestre")
        assertSees("Meta atingida em 0 de 1 dia")
        assertFalse(texts().any { "0 noite" in it })
    }

    @Test
    fun `days without a night are told as stretches`() {
        val middle = today.minusMonths(1).withDayOfMonth(15)
        night(0)
        night(ChronoUnit.DAYS.between(middle, today))
        open()
        go(Route.Sleep())
        tap("Mês")
        tap("Mês anterior")
        assertSees("Dias sem registro de sono")
        assertTrue("${texts()}", texts().any { Regex("^1 – 14 \\S+( \\d+)? · 16 – \\d+ \\S+( \\d+)?$").matches(it) })
    }

    @Test
    fun `the report and the resting minute choose as the rest of the app does`() {
        open()
        tap("Todas")
        tap("Medir em repouso")
        assertTrue("${texts()}", nodes().any { words(it) == "Deitado(a)" && choice(it) && it.config.getOrNull(SemanticsProperties.Role) != null })
        back()
        open()
        tap("Todas")
        tap("Relatório de saúde em PDF")
        tap("30 dias")
        assertTrue("${texts()}", picked("30 dias"))
    }

    @Test
    fun `a ribbon with pauses keeps its own length`() {
        assertEquals(1_800, ribbonLength(1_803, 1_800))
        assertEquals(1_800, ribbonLength(1_790, 1_800))
        assertEquals(2_400, ribbonLength(2_400, 1_800))
    }

    @Test
    fun `none of something is in the plural`() {
        open()
        assertEquals("0\u00A0noites", app.counted(R.plurals.count_nights, 0))
        assertEquals("1\u00A0noite", app.counted(R.plurals.count_nights, 1))
    }

    @Test
    fun `days in a row are one stretch`() {
        val first = LocalDate.of(2026, 12, 1)
        val days = listOf(0L, 1L, 2L, 5L, 7L, 8L).map(first::plusDays)
        assertEquals(
            listOf(first..first.plusDays(2), first.plusDays(5)..first.plusDays(5), first.plusDays(7)..first.plusDays(8)),
            days.stretches(),
        )
        assertEquals(emptyList<ClosedRange<LocalDate>>(), emptyList<LocalDate>().stretches())
    }
}
