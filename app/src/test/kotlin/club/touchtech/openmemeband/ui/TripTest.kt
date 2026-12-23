package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.After
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.TimeZone

/** The phone changes time zone with the app open. */
class TripTest : RealApp() {
    private val usual = TimeZone.getDefault()

    @After
    fun home() {
        TimeZone.setDefault(usual)
        app.features.onClockChanged()
    }

    @Test
    fun `the usual bedtime stays at its hour in another time zone`() {
        TimeZone.setDefault(TimeZone.getTimeZone("America/Sao_Paulo"))
        app.features.onClockChanged()
        val zone = ZoneId.systemDefault()
        // Two hours from now, whatever the hour of the test: the screen shows what is still ahead.
        val bed = LocalTime.now(zone).plusHours(3).withSecond(0).withNano(0)
        for (i in 1L..9L) {
            val start = ZonedDateTime.of(LocalDate.now(zone).minusDays(i), bed, zone).toEpochSecond()
            app.features.health.store.putSleep(HealthStore.Sleep(start, start + 25_200, -10_800, 60, 360, 0, 0, null, 55, 96, false), emptyList(), "f$i")
        }
        val shown = "%02d:%02d".format(bed.hour, bed.minute)
        open()
        assertSees("Hora de dormir $shown")
        TimeZone.setDefault(TimeZone.getTimeZone("America/Manaus"))
        app.features.onClockChanged()
        settle(1500)
        assertSees("Hora de dormir $shown")
    }

    @Test
    fun `a night recorded at home says where the phone is now`() {
        TimeZone.setDefault(TimeZone.getTimeZone("America/Sao_Paulo"))
        app.features.onClockChanged()
        val start = LocalDate.now().minusDays(1).atTime(12, 0).atZone(ZoneId.systemDefault()).toEpochSecond()
        app.features.health.store.putSleep(HealthStore.Sleep(start, start + 25_200, -10_800, 60, 360, 0, 0, null, 55, 96, false), emptyList(), "f")
        open()
        go(Route.Sleep(LocalDate.now().minusDays(1)))
        assertSees("Na cama das 12:00")
        TimeZone.setDefault(TimeZone.getTimeZone("America/Manaus"))
        app.features.onClockChanged()
        assertSees("atualmente em UTC-4")
    }
}
