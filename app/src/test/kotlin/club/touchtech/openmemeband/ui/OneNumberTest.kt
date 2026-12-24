package club.touchtech.openmemeband.ui

import android.content.ContentValues
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.data.SimulatedBand.Counters
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.TimeZone

/** The band counts on between one sync and the next. Whatever it said last is today's number on every screen. */
class OneNumberTest : RealApp() {
    private val usual = TimeZone.getDefault()
    private val band by lazy { SimulatedBand(app) }

    /** The band stops talking first: a count that comes between two tests leaves the next one's screen blank. */
    @After
    fun home() {
        band.disconnect()
        TimeZone.setDefault(usual)
        app.features.onClockChanged()
    }

    /** What the last sync brought: 7,900 of the 8,000 steps of the goal. */
    private fun synced(steps: Int = 7_900, bpm: Int? = null) {
        val zone = ZoneId.systemDefault()
        val at = LocalDate.now().atStartOfDay(zone).toEpochSecond()
        val row = ContentValues().apply {
            put("ts", at)
            put("tz", zone.rules.getOffset(Instant.now()).totalSeconds)
            put("steps", steps)
            bpm?.let { put("hr", it) }
        }
        app.features.health.store.writableDatabase.insertOrThrow("minutes", null, row)
    }

    private fun live(counters: Counters = Counters(steps = 8_100, kcal = 300, heartRate = 88, standingHours = 5)) {
        open()
        band.counters = counters
        band.connect()
        assertSees("8.100")
    }

    @Test
    fun `history has the steps that Hoje has`() {
        synced()
        live()
        tap("Histórico")
        assertSees("8.100")
        assertFalse("${texts().filter { "7.900" in it }}", sees("7.900"))
        assertSees("Meta atingida em 1 de 1 dia")
    }

    @Test
    fun `the week below today's steps counts the same day`() {
        synced()
        live()
        go(Route.MetricDetail(Metric.STEPS))
        assertSees("8.100")
        assertSees("Meta atingida em 1 de 1 dia")
        tap("Semana")
        tap("Ver em texto")
        assertSees("Hoje 8.100")
        assertFalse("${texts().filter { "7.900" in it }}", sees("7.900"))
    }

    @Test
    fun `the report for the doctor has the steps that Hoje has`() {
        synced()
        live()
        tap("Todas")
        tap("Relatório de saúde em PDF")
        tap("Leituras diárias")
        tap("Revisar relatório")
        assertSees("Revise antes de compartilhar")
        val report = texts().single { it.startsWith("Relatório de saúde em PDF\n") }
        assertTrue(report, "Passos 8100" in report)
        assertFalse(report, "7900" in report)
    }

    @Test
    fun `a lost connection doesn't take steps back`() {
        synced()
        live()
        band.disconnect()
        settle(1500)
        assertSees("8.100")
        // The minutes on the ribbon stay those of the last sync: "7.900 passos 00:00 · 10 min".
        assertFalse("${texts().filter { "7.900" in it }}", "7.900" in texts())
    }

    @Test
    fun `the pulse heard last stays, with its time`() {
        synced(bpm = 74)
        val from = minute()
        live()
        assertSees("Ao vivo 88 bpm")
        band.disconnect()
        assertGone("Ao vivo")
        assertTrue("${texts()}", listOf(from, minute()).any { sees("88 bpm Última leitura às $it") })
        go(Route.MetricDetail(Metric.HEART_RATE))
        assertTrue("${texts()}", await { listOf(from, minute()).any { sees("88") && sees("bpm às $it") } })
    }

    @Test
    fun `a day with no pulse stored has the one heard`() {
        synced()
        val from = minute()
        live()
        band.disconnect()
        assertGone("Ao vivo")
        assertTrue("${texts()}", listOf(from, minute()).any { sees("88 bpm Última leitura às $it") })
        go(Route.MetricDetail(Metric.HEART_RATE))
        assertTrue("${texts()}", await { listOf(from, minute()).any { sees("88") && sees("bpm às $it") } })
    }

    @Test
    fun `a band off the wrist isn't live`() {
        synced(bpm = 74)
        val from = minute()
        live()
        go(Route.MetricDetail(Metric.HEART_RATE))
        assertSees("ao vivo da pulseira")
        band.counters = band.counters.copy(heartRate = 0)
        assertTrue("${texts()}", await { listOf(from, minute()).any { sees("bpm às $it") } })
        assertFalse("${texts()}", sees("ao vivo da pulseira"))
    }

    /** Taken before the band says its first pulse: the minute may turn between the last one it says and the look at the screen. */
    private fun minute() = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))

    @Test
    fun `the day's range takes in the pulse on the screen`() {
        synced(bpm = 74)
        live(Counters(steps = 8_100, kcal = 300, heartRate = 131, standingHours = 5))
        assertSees("Ao vivo 131 bpm 74 – 131 bpm")
        band.counters = band.counters.copy(heartRate = 90)
        assertSees("Ao vivo 90 bpm 74 – 131 bpm")
        go(Route.MetricDetail(Metric.HEART_RATE))
        assertSees("74–131")
        assertSees("Mais alto 131 bpm ")
        band.disconnect()
        settle(1500)
        assertSees("74–131")
        tap("Semana")
        tap("Ver em texto")
        assertSees("mínima 74 bpm · máxima 131 bpm")
    }

    @Test
    fun `the lowest of the day can be the pulse just heard`() {
        synced(bpm = 74)
        live(Counters(steps = 8_100, kcal = 300, heartRate = 58, standingHours = 5))
        assertSees("Ao vivo 58 bpm 58 – 74 bpm")
        go(Route.MetricDetail(Metric.HEART_RATE))
        assertSees("58–74")
        assertSees("Mais baixo 58 bpm ")
    }

    @Test
    fun `a day that ended leaves its count behind`() {
        TimeZone.setDefault(TimeZone.getTimeZone("Etc/GMT+11"))
        app.features.onClockChanged()
        synced()
        live()
        band.disconnect()
        settle(1500)
        assertSees("8.100")
        TimeZone.setDefault(TimeZone.getTimeZone("Etc/GMT-13"))
        app.features.onClockChanged()
        ViewModelProvider(activity)[HealthViewModel::class.java].followDate()
        assertGone("8.100")
    }
}
