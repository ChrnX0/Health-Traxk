package club.touchtech.openmemeband.ui

import android.content.ContentValues
import android.graphics.Bitmap
import androidx.core.graphics.ColorUtils
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.ThemeMode
import club.touchtech.openmemeband.health.WellbeingStore
import club.touchtech.openmemeband.health.putWorkoutFields
import club.touchtech.openmemeband.protocol.activity.NightlyHrv
import club.touchtech.openmemeband.protocol.activity.Wellbeing
import club.touchtech.openmemeband.protocol.activity.WorkoutField
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.today.Period
import club.touchtech.openmemeband.ui.today.dateRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale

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

    /** The day counts active calories. A workout is told with what the body burns anyway on top of them. */
    @Test
    fun `a workout takes from the day only its active calories`() {
        val start = midnight(today.minusDays(1)) + 36_000
        day(today.minusDays(1), "active_kcal" to 600)
        put("workouts", "start" to start, "end_ts" to start + 3600, "tz" to offset(start), "sport" to 308, "file_subtype" to 8, "duration_s" to 3600, "kcal" to 610)
        app.features.health.store.putWorkoutFields(start, mapOf(WorkoutField.ACTIVE_KCAL.id to 520, WorkoutField.TOTAL_KCAL.id to 610))
        open()
        go(Route.MetricDetail(Metric.CALORIES, today.minusDays(1)))
        assertTrue("${texts()}", await { texts().any { it.startsWith("Treino de força") && it.endsWith(" 520") } })
        assertExactly("80")
    }

    /** Opens the calories of [on], when a strength workout went from ten to eleven at [kcal] a minute, and from two to three ten a minute were spent without one. */
    private fun openWorkoutDay(kcal: Int = 5, on: LocalDate = today.minusDays(1)) {
        val start = midnight(on) + 36_000
        day(on, "active_kcal" to 900)
        repeat(60) { minute(start + it * 60, "active_kcal" to kcal) }
        repeat(60) { minute(start + 14_400 + it * 60, "active_kcal" to 10) }
        put("workouts", "start" to start, "end_ts" to start + 3600, "tz" to offset(start), "sport" to 308, "file_subtype" to 8, "duration_s" to 3600, "kcal" to 300)
        open()
        go(Route.MetricDetail(Metric.CALORIES, on))
        assertSees("Treino de força")
    }

    /** They were painted with the ground of an icon, which on a white card is all but white. */
    @Test
    fun `the hours of a workout and its share of the calories can be seen`() {
        openWorkoutDay()
        val pale = listOf(ThemeMode.LIGHT, ThemeMode.DARK).flatMap { theme ->
            app.features.update { it.copy(themeMode = theme) }
            settle(600)
            val hours = picture("Calorias por hora")
            val title = parts().first { words(it) == "Fontes" && inWindow(it) }
            val dp = title.layoutInfo.density.density
            val under = title.boundsInRoot.bottom.toInt()
            listOf(
                "ten o'clock" to hours.contrast(hours.width * 21 / 48, 0 until hours.height),
                "the share" to screen().contrast((title.boundsInRoot.left + 6 * dp).toInt(), under until (under + 30 * dp).toInt()),
            ).filter { it.second < 3 }.map { "$theme: ${it.first} is ${it.second} from its card" }
        }
        assertEquals("", pale.joinToString("\n"))
    }

    /** Some of the hours had another colour, and only a finger on them told why. */
    @Test
    fun `the hours of a workout say what they are`() {
        openWorkoutDay()
        assertExactly("Horas com treino")
    }

    /** "Pico de 14:00" was a peak as large as its hour, and an hour with a workout stood there without a word. */
    @Test
    fun `the strongest hour is told as an hour, with its workout and without one`() {
        openWorkoutDay()
        assertExactly("Pico às 14:00")
        dropScreen()
        openWorkoutDay(kcal = 12, on = today.minusDays(2))
        assertExactly("Pico às 10:00 · Treino de força")
    }

    /** How far the strongest dot of a column is from the one it begins with, as the eye tells colours apart: 1 is the same, and 3 is what a drawing needs. */
    private fun Bitmap.contrast(x: Int, rows: IntRange): Double = rows.maxOf { ColorUtils.calculateContrast(getPixel(x, it), getPixel(x, rows.first)) }

    /** A bar with nothing to share out was an empty line between the title and the first row. */
    @Test
    fun `a day that has spent nothing yet has no gap where its shares would be`() {
        day(today.minusDays(1), "active_kcal" to 0, "steps" to 20)
        minute(midnight(today.minusDays(1)) + 3600, "steps" to 20)
        open()
        go(Route.MetricDetail(Metric.CALORIES, today.minusDays(1)))
        assertSees("Movimento diário")
        assertGone("Horas com treino")
        val (title, row) = listOf("Fontes", "Movimento diário").map { text -> parts().first { words(it) == text && inWindow(it) } }
        val gap = (row.boundsInRoot.top - title.boundsInRoot.bottom) / title.layoutInfo.density.density
        assertTrue("$gap dp between the title and the first row", gap in 8f..20f)
    }

    @Test
    fun `a goal without readings is unknown and not at zero`() {
        open()
        assertSees("Calorias")
        assertFalse(sees("0 de 600"))
        assertFalse(sees("0:00 de 8"))
    }

    @Test
    fun `coverage of today leaves out the hours still to come`() {
        minute(midnight(today), "hr" to 60)
        open()
        go(Route.MetricDetail(Metric.HEART_RATE))
        // The hour under way counts from its first reading on: midnight's has the only one.
        assertSees("1 de ${maxOf(LocalTime.now().hour, 1)} hora")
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

    /** "Dom. 20 dez. a amanhã", where every other page says "20 – 26 dez.". */
    @Test
    fun `days in a row are written in the same way on every page`() {
        fun range(first: LocalDate, last: LocalDate) = app.resources.dateRange(first, last, today, Locale.forLanguageTag("pt-BR")).replace('\u00a0', ' ')
        WellbeingStore.save(app, Wellbeing.Pause("a", today.toEpochDay() - 3, today.toEpochDay(), ""))
        open()
        go(Route.GoalPauses)
        assertExactly(range(today.minusDays(3), today))
        go(Route.TrainingCalendar)
        val first = Period.WEEK.startOf(today)
        assertExactly("Esta semana · ${range(first, first.plusDays(6))}")
        tap("Próxima semana")
        assertExactly(range(first.plusDays(7), first.plusDays(13)))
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
        tap("Mais análises")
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
        put("hrv", "start" to end - 25_200, "end_ts" to end, "tz" to offset(end), "rmssd" to 40.0, "windows" to 60, "used" to 60, "account" to NightlyHrv.ACCOUNT)
        open()
        tap("Histórico")
        assertSees("1 noite até agora")
    }

    /** Every page holds a night against the same nights before it. The history once had an account of its own, and read one night in five otherwise. */
    @Test
    fun `a night's variability is as usual in the history as everywhere else`() {
        for (i in 1L..40L) {
            val end = midnight(today.minusDays(i)) + 6 * 3600
            put("sleep", "start" to end - 25_200, "end_ts" to end, "tz" to offset(end), "light_min" to 420, "is_nap" to 0)
            val ms = if (i == 1L) 34.0 else 34.0 + i % 5 * 3
            put("hrv", "start" to end - 25_200, "end_ts" to end, "tz" to offset(end), "rmssd" to ms, "windows" to 60, "used" to 60, "account" to NightlyHrv.ACCOUNT)
        }
        open()
        go(Route.Discoveries)
        val said = Regex("VFC noturna: 34 ms\\. No seu normal: (\\d+) a (\\d+) ms")
        assertTrue("${texts()}", await { texts().any { said in it } })
        val (low, high) = texts().firstNotNullOf(said::find).destructured
        back()
        tap("Histórico")
        assertSees("VFC noturna")
        assertExactly("No seu normal")
        assertSees("de $low a $high ms")
    }

    @Test
    fun `the week of another year says which year`() {
        open()
        go(Route.MetricDetail(Metric.STEPS, LocalDate.of(today.year - 1, 6, 15), Period.WEEK))
        val year = await { texts().any(Regex("\\d{1,2} – \\d{1,2} jun\\. ${today.year - 1}")::matches) }
        assertTrue("${texts()}", year)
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
        assertFalse(sees("1.000 de "))
    }
}
