package club.touchtech.openmemeband.ui

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.today.Period
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The highest and the lowest of a day, which the band knows also for the minutes that never reached the app. */
class DayExtremesScreenTest : RealApp() {
    private val zone = ZoneId.systemDefault()
    private val day = LocalDate.now().minusDays(1)

    private fun put(table: String, vararg values: Pair<String, Number>) {
        val row = ContentValues()
        values.forEach { (k, v) -> row.put(k, v.toLong()) }
        app.features.health.store.writableDatabase.insertWithOnConflict(table, null, row, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun at(hour: Int, minute: Int = 0, date: LocalDate = day) = date.atTime(hour, minute).atZone(zone).toEpochSecond()
    private fun offset(at: Long) = zone.rules.getOffset(Instant.ofEpochSecond(at)).totalSeconds
    private fun minute(at: Long, vararg values: Pair<String, Number>) = put("minutes", "ts" to at, "tz" to offset(at), *values)
    private fun summary(vararg values: Pair<String, Number>, date: LocalDate = day) = put("summaries", "ts" to at(0, date = date), "tz" to offset(at(0, date = date)), *values)

    /** The night into [day], from 23:30 to 6:40. */
    private fun slept() {
        val from = at(23, 30, day.minusDays(1))
        put("sleep", "start" to from, "end_ts" to at(6, 40), "tz" to offset(from), "light_min" to 430, "is_nap" to 0)
    }

    /** A reading every 20 minutes of [hours], from 60 to 90. */
    private fun heart(hours: Iterable<Int> = 0..23) = hours.forEach { h -> listOf(0, 20, 40).forEach { m -> minute(at(h, m), "hr" to 60 + h + m / 10) } }

    private fun strength() = put(
        "workouts", "start" to at(18), "end_ts" to at(18, 50), "tz" to offset(at(18)), "sport" to 308, "file_subtype" to 8, "duration_s" to 3_000, "avg_hr" to 118,
    )

    private fun show(metric: Metric = Metric.HEART_RATE, period: Period = Period.DAY, fontScale: Float = 1f, language: String = "pt-rBR") {
        // As wide as a Galaxy S25+, which is narrower than most.
        open(language, height = 5200, fontScale = fontScale, width = 384)
        go(Route.MetricDetail(metric, day, period))
    }

    private fun says(text: String) = assertTrue("no text is '$text': ${texts().distinct().take(80)}", await { texts().any { it == text } })

    /** The hour of the workout never came, and the band still knows how high the heart went in it. */
    private fun aDay() {
        slept()
        heart((0..23) - 18)
        strength()
        summary("avg_hr" to 71, "resting_hr" to 55, "max_hr" to 152, "max_hr_ts" to at(18, 31), "min_hr" to 47, "min_hr_ts" to at(4, 10))
    }

    @Test
    fun `the highest and the lowest say when, and what was going on`() {
        aDay()
        show()
        says("Mais alto 152 bpm 18:31 · Treino de força")
        says("Mais baixo 47 bpm 04:10 · dormindo")
        assertSees("47–152")
        assertFalse("said once, below the chart", sees("Máximo de"))
        tap("Como é calculado")
        assertSees("resumo do dia que a pulseira envia")
    }

    @Test
    fun `a waking spell of the night is not sleep`() {
        aDay()
        put("sleep_stages", "session" to at(23, 30, day.minusDays(1)), "start" to at(4), "end_ts" to at(4, 20), "stage" to SleepStage.AWAKE.ordinal)
        show()
        says("Mais baixo 47 bpm 04:10")
    }

    @Test
    fun `newer readings go further than an older summary`() {
        heart()
        minute(at(20, 10), "hr" to 140)
        summary("max_hr" to 95, "max_hr_ts" to at(10, 5), "min_hr" to 60, "min_hr_ts" to at(0))
        show()
        says("Mais alto 140 bpm 20:10")
        says("Mais baixo 60 bpm 00:00")
        assertSees("60–140")
    }

    @Test
    fun `a time nobody gave is not made up`() {
        heart()
        summary("max_hr" to 160)
        show()
        says("Mais alto 160 bpm Hora não informada")
        says("Mais baixo 60 bpm 00:00")
    }

    @Test
    fun `a day whose readings never came has what its summary says`() {
        summary("avg_hr" to 71, "resting_hr" to 55, "max_hr" to 128, "max_hr_ts" to at(18, 31), "min_hr" to 47, "min_hr_ts" to at(4, 10))
        show()
        assertSees("71 média de bpm")
        says("Mais alto 128 bpm 18:31")
        assertSees("Só o resumo deste dia chegou")
        assertFalse(sees("Sem registros neste dia"))
        assertFalse("there is nothing to draw", sees("Ao longo do dia"))
    }

    @Test
    fun `the lowest oxygen comes from the summary too`() {
        slept()
        (0..23).forEach { minute(at(it, 30), "spo2" to 97) }
        summary("avg_spo2" to 97, "min_spo2" to 88, "min_spo2_ts" to at(3, 12))
        show(Metric.SPO2)
        assertSees("88%")
        assertSees("03:12 · dormindo")
    }

    @Test
    fun `oxygen known only by its summary is not an empty day`() {
        summary("avg_spo2" to 96, "min_spo2" to 91, "min_spo2_ts" to at(3, 12))
        show(Metric.SPO2)
        assertSees("96%")
        assertSees("91%")
        assertSees("Só o resumo deste dia chegou")
        assertFalse(sees("Sem registros neste dia"))
    }

    @Test
    fun `stress goes as far as the summary, without a time for it`() {
        (0..23).forEach { minute(at(it, 30), "stress" to 20 + it) }
        summary("avg_stress" to 31, "max_stress" to 88, "min_stress" to 5)
        show(Metric.STRESS)
        says("Máximo de 88")
        assertSees("Mínimo")
        says("5")
        says("88")
    }

    @Test
    fun `stress known only by its summary is not an empty day`() {
        summary("avg_stress" to 31, "max_stress" to 88, "min_stress" to 5)
        show(Metric.STRESS)
        assertSees("Só o resumo deste dia chegou")
        listOf("5", "88").forEach(::says)
        assertFalse(sees("Sem registros neste dia"))
        assertFalse("there is nothing to draw", sees("Ao longo do dia"))
        assertFalse("nobody knows the latest", sees("Último"))
    }

    @Test
    fun `stress with a time of its own keeps it`() {
        (0..23).forEach { minute(at(it, 30), "stress" to 20 + it) }
        summary("avg_stress" to 31, "max_stress" to 43, "min_stress" to 20)
        show(Metric.STRESS)
        says("Máximo de 43 às 23:30")
    }

    @Test
    fun `the range of a week goes as far as its days`() {
        aDay()
        minute(at(20, 10), "hr" to 171, "spo2" to 94)
        summary(
            "avg_hr" to 71, "max_hr" to 152, "max_hr_ts" to at(18, 31), "min_hr" to 47, "min_hr_ts" to at(4, 10),
            "avg_spo2" to 97, "min_spo2" to 88, "min_spo2_ts" to at(3, 12),
        )
        show(period = Period.WEEK)
        assertSees("47–171")
        back()
        go(Route.MetricDetail(Metric.SPO2, day, Period.WEEK))
        assertSees("88%")
    }

    /** Hoje on the day before, whose cards open the pages above. */
    private fun hoje() {
        open("pt-rBR", height = 5200, width = 384)
        tap("Dia anterior")
    }

    @Test
    fun `the oxygen card has the lowest of its page`() {
        (0..23).forEach { minute(at(it, 30), "spo2" to 97) }
        summary("avg_spo2" to 97, "min_spo2" to 88, "min_spo2_ts" to at(3, 12))
        hoje()
        assertSees("Mínima de 88% às 03:12")
    }

    @Test
    fun `the oxygen card makes up no time either`() {
        summary("avg_spo2" to 96, "min_spo2" to 91)
        hoje()
        assertSees("Mínima de 91%")
        assertFalse("${texts()}", sees("Mínima de 91% às"))
    }

    @Test
    fun `the stress card has the range of its page`() {
        (0..23).forEach { minute(at(it, 30), "stress" to 20 + it) }
        summary("avg_stress" to 31, "max_stress" to 88, "min_stress" to 5)
        hoje()
        assertSees("Relaxado · 5 – 88")
    }

    private fun look(fontScale: Float = 1f, language: String = "pt-rBR") {
        aDay()
        show(fontScale = fontScale, language = language)
        assertSees("152")
        assertEquals(emptyList<String>(), cutTexts())
        assertEquals(emptyList<String>(), brokenWords())
        assertEquals(emptyList<String>(), unnamed())
    }

    @Test
    fun `nothing is cut at the usual size`() = look()

    @Test
    fun `nothing is cut with the largest text of Android`() = look(2f)

    @Test
    fun `nothing is cut in English`() = look(1.3f, "en-rUS")
}
