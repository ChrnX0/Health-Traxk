package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.TimeZone

/** The phone changes time zone with the app open. */
class TripTest : InTheMorning() {
    @Test
    fun `the usual bedtime stays at its hour in another time zone`() {
        // The day on the screen ends at midnight, and only what is still ahead is on it: in the morning the whole evening is.
        for (back in 1L..9L) night(back, "23:00" to "06:00")
        open()
        assertSees("Hora de dormir 23:00")
        TimeZone.setDefault(TimeZone.getTimeZone(ZoneOffset.ofTotalSeconds(TimeZone.getDefault().rawOffset / 1000 - 3_600)))
        app.features.onClockChanged()
        settle(1500)
        assertSees("Hora de dormir 23:00")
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
        assertSees("Seu celular agora está no fuso UTC−4")
    }

    @Test
    fun `a workout recorded elsewhere says so as a workout, not as a night`() {
        TimeZone.setDefault(TimeZone.getTimeZone("America/Manaus"))
        val at = LocalDate.now().minusDays(1).atTime(9, 0).atZone(ZoneId.systemDefault()).toEpochSecond()
        app.features.health.store.putDone(at, sport = 1, seconds = 2_400, metres = 8_000)
        open()
        go(Route.Workout(at))
        assertUnder("Fuso horário deste treino", "O registro foi feito no fuso UTC−3. Seu celular agora está no fuso UTC−4.")
        assertSees("Fuso daquele treino (UTC−3)")
        assertGone("noite")
    }
}
