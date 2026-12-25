package club.touchtech.openmemeband.ui

import android.content.Context
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.MorningNotification
import club.touchtech.openmemeband.health.SleepBriefing
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.health.sleeps
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** A night slept in two stretches begins with the first and ends with the last, on every screen and outside the app. */
class BrokenNightTest : InTheMorning() {
    @Test
    fun `the widget says when the night was over`() {
        night(0, "23:00" to "03:00", "04:00" to "06:30")
        assertTrue(widget(), "6:30" in widget())
    }

    @Test
    fun `the band app gets the night from its first minute to its last`() {
        night(0, "23:00" to "03:00", "04:00" to "06:30")
        val message = app.features.traxk.night(Instant.now().epochSecond).second
        assertEquals(390, message.getInt("m"))
        assertTrue("$message", message.getString("a").endsWith(":00") && message.getString("b").endsWith("6:30"))
        val strip = message.getString("s")
        assertTrue(strip, strip.startsWith("lll") && strip.endsWith("lll") && 'a' in strip && '-' !in strip)
    }

    @Test
    fun `the band is sent the whole night`() {
        night(0, "23:00" to "03:00", "04:00" to "06:30")
        val sent = sentToBand()
        assertTrue(sent, "${390 * 60}" in sent && "${450 * 60}" in sent)
    }

    @Test
    fun `the morning notice follows the night while it is on screen`() {
        MorningNotification.setEnabled(app, true)
        for (back in 1L..7) night(back, "23:00" to "06:30")
        night(0, "23:00" to "03:00")
        MorningNotification.maybeNotifyLatestNight(app, store)
        assertTrue(told(41081), told(41081).startsWith("You slept 4h 00m, 3h 30m less than usual (7h 30m)."))
        night(0, "04:00" to "06:30")
        MorningNotification.maybeNotifyLatestNight(app, store)
        assertTrue(told(41081), told(41081).startsWith("You slept 6h 30m, 1h 00m less than usual (7h 30m)."))
    }

    @Test
    fun `the morning notice says how long the night was while there is no usual one yet`() {
        MorningNotification.setEnabled(app, true)
        night(0, "23:00" to "06:00")
        MorningNotification.maybeNotifyLatestNight(app, store)
        assertEquals("You slept 7h 00m. The band recorded 100% of the night.", told(41081))
    }

    @Test
    fun `the morning notice counts the stretches the band did not record`() {
        MorningNotification.setEnabled(app, true)
        night(0, "23:00" to "07:00")
        val sent = store.sleeps(at("20:00"), at("09:00")).single()
        val stages = listOf(sent.start to at("03:00"), at("04:00") to sent.end).map { (from, to) -> HealthStore.Stage(from, to, SleepStage.LIGHT) }
        store.putSleep(sent.copy(lightMin = 420), stages, "night${sent.start}")
        MorningNotification.maybeNotifyLatestNight(app, store)
        assertEquals("You slept 7h 00m. The band recorded 87% of the night, with 1 stretch without data.", told(41081))
    }

    @Test
    fun `the morning notice measures the bedtime from the first stretch`() {
        MorningNotification.setEnabled(app, true)
        for (back in 1L..5) night(back, "23:00" to "06:30")
        night(0, "23:00" to "01:00", "02:00" to "07:00")
        MorningNotification.maybeNotifyLatestNight(app, store)
        assertTrue(told(41081), "near your usual bedtime" in told(41081))
    }

    @Test
    fun `the briefing counts the stretch that ended before midnight and follows the night`() {
        app.getSharedPreferences("sleep_briefing", Context.MODE_PRIVATE).edit().putBoolean("enabled", true).commit()
        night(0, "21:30" to "23:00", "23:45" to "05:15")
        SleepBriefing.deliver(app)
        assertTrue(told(17), "7h 00m" in told(17))
        night(0, "05:45" to "07:15")
        SleepBriefing.deliver(app)
        assertTrue(told(17), "8h 30m" in told(17))
    }

    @Test
    fun `the day and the week agree on the bedtime`() {
        for (back in 0L..6) night(back, "21:30" to "23:00", "23:45" to "06:15")
        open()
        assertSees("Hora de dormir 21:30")
        go(Route.Sleep())
        tap("Comparar")
        assertSees("Seu sono costuma começar às 21:30")
        tap("Semana")
        assertSees("21:30 → 06:15")
    }

    @Test
    fun `the page of the night says when it began and when it was over`() {
        night(0, "23:00" to "03:00", "04:00" to "06:30")
        open()
        assertSees("6h 30m")
        go(Route.Sleep())
        assertSees("Na cama das 23:00 às 06:30")
        assertSees("1h 00m")
    }
}
