package club.touchtech.openmemeband.ui

import android.content.Context
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.health.MorningNotification
import club.touchtech.openmemeband.health.SleepAdjustmentsStore
import club.touchtech.openmemeband.health.SleepBriefing
import club.touchtech.openmemeband.health.SleepReportExport
import club.touchtech.openmemeband.health.byDay
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.health.sleeps
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.today.Period
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/**
 * The band takes lying awake for sleep, and the user says when the night really was. From then on that is the night: every screen,
 * the widget, the notices and the band have the same one as if it had been recorded so.
 */
class CorrectedNightTest : InTheMorning() {
    private val band by lazy { SimulatedBand(app) }

    /** The band stops talking first: a message that comes between two tests leaves the next one's screen blank. */
    @After
    fun quiet() {
        band.disconnect()
        runBlocking { app.features.update { it.copy(sendSleepToBand = false) } }
    }

    /** Three weeks of nights that aren't all alike, and the pulse since the last one. */
    private fun before() {
        for (back in 1L..21) night(back, if (back % 3 == 0L) "22:40" to "06:20" else "23:20" to "06:50")
        val from = at("22:00")
        store.putMinutes(0, List(((Instant.now().epochSecond - from) / 60).toInt()) { MinuteSample(from + it * 60L, heartRate = 70 - (it % 97) / 4, spo2 = if (it % 10 == 0) 95 + it % 3 else null) })
    }

    /** The user moves the last night to 23:30 to 06:00. */
    private fun correct() {
        val recorded = store.sleeps(at("22:00"), at("08:00")).single()
        assertTrue(SleepAdjustmentsStore.save(store.context, recorded.start, recorded.end, at("23:30"), at("06:00")))
        store.notifyChanged()
    }

    /** Everything on the screens that have to do with sleep, each line with where it was read. */
    private fun screens(): List<String> = buildList {
        fun note(where: String) {
            var last = texts()
            // The readers run on their own: a page is ready when it has stopped changing.
            for (i in 1..30) {
                settle(600)
                val now = texts()
                if (now == last) break
                last = now
            }
            // How much of the day has a pulse goes down by itself: these rounds take minutes, and the last pulse is from before the first.
            last.filter { "Ajustado manualmente" !in it && "% coberto" !in it }.forEach { add("$where: $it") }
        }
        note("Hoje")
        tap("Histórico")
        note("Histórico")
        for (period in Period.entries) {
            go(Route.Sleep(period = period))
            note("Sono $period")
            back()
        }
        go(Route.Sleep())
        tap("Comparar")
        note("Sono, comparar")
        back()
        for (route in listOf(Route.Discoveries, Route.Explorer, Route.MetricDetail(Metric.HEART_RATE), Route.MetricDetail(Metric.STRESS))) {
            go(route)
            note("$route")
            back()
        }
        tap("Hoje")
    }

    /** Everything that leaves the app about the last night. */
    private fun outside(): List<String> {
        val day = store.sleeps(at("22:00"), at("08:00")).byDay(ZoneId.systemDefault()).single()
        app.getSharedPreferences("sleep_briefing", Context.MODE_PRIVATE).edit().clear().putBoolean("enabled", true).commit()
        app.getSharedPreferences("morning_notification", Context.MODE_PRIVATE).edit().clear().putBoolean("enabled", true).commit()
        MorningNotification.maybeNotifyLatestNight(app, store)
        SleepBriefing.deliver(app)
        return listOf(
            "widget: ${widget()}",
            "band app: ${app.features.traxk.night(Instant.now().epochSecond).second}",
            "band: ${sentToBand()}",
            "morning notice: ${told(41081)}",
            "briefing: ${told(17)}",
            "report: ${runBlocking { SleepReportExport.report(store, day) }}",
        )
    }

    private fun assertSame(wanted: List<String>, found: List<String>) =
        assertEquals("only in one of them:\n${((wanted - found.toSet()).map { "recorded  $it" } + (found - wanted.toSet()).map { "corrected $it" }).joinToString("\n")}\n", wanted, found)

    @Test
    fun `every screen has the corrected night as if it had been recorded so`() {
        before()
        night(0, "23:30" to "06:00")
        open()
        val wanted = screens()
        store.writableDatabase.delete("sleep", "start = ?", arrayOf("${at("23:30")}"))
        store.writableDatabase.delete("sleep_stages", "session = ?", arrayOf("${at("23:30")}"))
        night(0, "23:00" to "06:30")
        correct()
        assertSame(wanted, screens())
    }

    @Test
    fun `the widget, the notices, the band and the report have the corrected night`() {
        before()
        night(0, "23:30" to "06:00")
        val wanted = outside()
        store.writableDatabase.delete("sleep", "start = ?", arrayOf("${at("23:30")}"))
        store.writableDatabase.delete("sleep_stages", "session = ?", arrayOf("${at("23:30")}"))
        night(0, "23:00" to "06:30")
        correct()
        assertSame(wanted, outside())
    }

    @Test
    fun `a correction reaches the open app and the band at once, and so does taking it back`() {
        night(0, "23:00" to "06:30")
        open()
        // One of which nothing says that it ignores the night.
        band.connect(model = SimulatedBand.ANOTHER)
        runBlocking { app.features.update { it.copy(sendSleepToBand = true) } }
        assertTrue(await { "8/41" in band.commands })
        assertSees("7h 30m")
        go(Route.Sleep())
        tap("Ajustar horários")
        repeat(6) { tap("+5 min") }
        tap("Salvar ajuste")
        assertSees("Na cama das 23:30 às 06:30")
        assertGone("7h 30m")
        assertTrue("the band keeps the old night: ${band.commands}", await { band.commands.count { it == "8/41" } == 2 })
        back()
        assertSees("7h 00m")
        assertGone("7h 30m")
        go(Route.Sleep())
        tap("Ajustar horários")
        tap("Restaurar original")
        assertSees("Na cama das 23:00 às 06:30")
        assertTrue("the band keeps the corrected night: ${band.commands}", await { band.commands.count { it == "8/41" } == 3 })
        back()
        assertSees("7h 30m")
        assertGone("7h 00m")
    }

    /** By its program it takes nothing of the night that it would show (docs/protocol/spec-activity-sync.md §9). */
    @Test
    fun `a Band 10 has no use for the night, so the app neither sends nor offers it`() {
        night(0, "23:00" to "06:30")
        // On since before the app knew.
        runBlocking { app.features.update { it.copy(sendSleepToBand = true) } }
        open()
        band.connect()
        assertSees("7h 30m")
        correct()
        assertSees("6h 30m")
        settle(1_500)
        assertFalse("${band.commands}", "8/41" in band.commands)
        go(Route.SettingsSub(SettingsPage.SLEEP_TRACKING))
        assertSees("Resumo matinal do sono")
        assertFalse("${texts()}", sees("Enviar a última noite à pulseira"))
        back()
        tap("Controle")
        type("Buscar qualquer ajuste", "última noite")
        assertSees("A Band 10 não mostra a noite enviada pelo celular")
    }
}
