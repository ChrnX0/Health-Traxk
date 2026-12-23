package club.touchtech.openmemeband.ui

import android.content.ContentValues
import club.touchtech.openmemeband.health.WellbeingStore
import club.touchtech.openmemeband.protocol.activity.Wellbeing
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.today.Period
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** What the metric, workout and trend pages say of days that are old, empty or only begun. */
class DetailPagesTest : RealApp() {
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now()

    private fun put(table: String, vararg values: Pair<String, Any>) {
        val row = ContentValues()
        values.forEach { (k, v) -> if (v is Double) row.put(k, v) else row.put(k, (v as Number).toLong()) }
        app.features.health.store.writableDatabase.insertOrThrow(table, null, row)
    }

    private fun midnight(day: LocalDate) = day.atStartOfDay(zone).toEpochSecond()
    private fun offset(at: Long) = zone.rules.getOffset(Instant.ofEpochSecond(at)).totalSeconds
    private fun day(day: LocalDate, vararg values: Pair<String, Any>) = put("summaries", "ts" to midnight(day), "tz" to offset(midnight(day)), *values)
    private fun minute(at: Long, vararg values: Pair<String, Any>) = put("minutes", "ts" to at, "tz" to offset(at), *values)

    @Test
    fun `the week of an old day has its dates`() {
        val old = today.minusDays(21)
        minute(midnight(old) + 3600, "steps" to 900)
        day(old, "steps" to 900)
        open()
        go(Route.MetricDetail(Metric.STEPS, old))
        assertSees("900")
        assertFalse(sees("Esta semana"))
    }

    @Test
    fun `standing past the goal is not a part of it`() {
        day(today.minusDays(1), "steps" to 900, "standing_mask" to (1 shl 18) - 1)
        minute(midnight(today.minusDays(1)) + 3600, "steps" to 900)
        open()
        go(Route.MetricDetail(Metric.STEPS, today.minusDays(1)))
        assertSees("18 h")
        assertFalse(sees("18 de 12"))
    }

    @Test
    fun `a goal without readings is unknown and not at zero`() {
        open()
        assertSees("Calorias")
        assertFalse(sees("0 de 600"))
        assertFalse(sees("0:00 de 8"))
    }

    @Test
    fun `coverage of today counts the hours that have begun`() {
        minute(midnight(today), "hr" to 60)
        open()
        go(Route.MetricDetail(Metric.HEART_RATE))
        assertSees("1 de ${LocalTime.now().hour + 1} hora")
    }

    @Test
    fun `a workout without a route has nothing about route privacy`() {
        val start = midnight(today.minusDays(1)) + 36_000
        put("workouts", "start" to start, "end_ts" to start + 1800, "tz" to offset(start), "sport" to 3, "file_subtype" to 0, "duration_s" to 1800, "avg_hr" to 120)
        open()
        go(Route.Workout(start))
        assertSees("Exportar")
        assertFalse(sees("privacidade da rota"))
        assertFalse(sees("escondendo o início"))
    }

    @Test
    fun `the same pause is not added twice`() {
        open()
        go(Route.GoalPauses)
        tap("Adicionar pausa")
        assertEquals(1, WellbeingStore.pauses(activity).size)
        assertSees("já estão pausados")
    }

    @Test
    fun `a symptom can't start later than now`() {
        WellbeingStore.save(app, Wellbeing.Symptom("a", "Enxaqueca", System.currentTimeMillis() / 1000 + 3600, 3, null))
        open()
        go(Route.Symptoms)
        tap("ntensidade 3")
        assertSees("ainda não chegou")
    }

    @Test
    fun `a week without data still leads to the whole history`() {
        open()
        tap("Histórico")
        assertSees("Descobertas")
        assertSees("Explorador")
    }

    @Test
    fun `an old quarter says when it ended and nothing about the band`() {
        minute(midnight(today) + 60, "steps" to 40)
        open()
        tap("Histórico")
        tap("Trimestre")
        assertSees("Terminou há")
        assertFalse(sees("Há 90 dias ·"))
    }

    @Test
    fun `oxygen that never changed is one number`() {
        day(today, "avg_spo2" to 96)
        open()
        tap("Histórico")
        assertSees("96% em todos os dias")
        assertFalse(sees("Entre 96% e 96%"))
    }

    @Test
    fun `the first night of variability counts as one`() {
        val end = midnight(today.minusDays(1)) + 6 * 3600
        put("sleep", "start" to end - 25_200, "end_ts" to end, "tz" to offset(end), "light_min" to 420, "is_nap" to 0)
        put("hrv", "start" to end - 25_200, "end_ts" to end, "tz" to offset(end), "rmssd" to 40.0, "windows" to 60, "used" to 60)
        open()
        tap("Histórico")
        assertSees("1 noite até agora")
    }

    @Test
    fun `leaving an old week opens a day of it`() {
        for (i in 0L..20L) minute(midnight(today.minusDays(i)) + 60, "steps" to 1000 + i)
        open()
        go(Route.MetricDetail(Metric.STEPS, today, Period.WEEK))
        tap("Semana anterior")
        tap("Dia")
        val last = generateSequence(today) { it.minusDays(1) }.first { it.dayOfWeek == Period.firstDayOfWeek() }.minusDays(1)
        assertSees("%,d".format(1000 + (today.toEpochDay() - last.toEpochDay())).replace(',', '.'))
        assertTrue(texts().none { it == "1.000" })
    }
}
