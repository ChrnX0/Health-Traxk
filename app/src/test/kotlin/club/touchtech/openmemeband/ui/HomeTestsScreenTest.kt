package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HomeTestStore
import club.touchtech.openmemeband.protocol.activity.MetricQuality
import club.touchtech.openmemeband.protocol.activity.MetricQuality.Grade
import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Eyes
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Eyes.CLOSED
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Eyes.OPEN
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Leg
import club.touchtech.openmemeband.protocol.hometest.OneLegTry
import club.touchtech.openmemeband.protocol.hometest.WalkBody
import club.touchtech.openmemeband.protocol.hometest.WalkDone
import club.touchtech.openmemeband.protocol.hometest.Walked
import club.touchtech.openmemeband.ui.nav.Route
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Test

/** The page of all the tests done at home: what each one last said, and the way to it. */
class HomeTestsScreenTest : RealApp() {
    private val today = LocalDate.now()
    private val zone = ZoneId.systemDefault()

    private fun at(daysAgo: Long): Long = today.minusDays(daysAgo).atTime(12, 0).atZone(zone).toEpochSecond()

    private fun person() = app.features.update { it.copy(profile = UserProfile(178, 78f, today.minusYears(56).minusDays(100), 1, 8_000, 400)) }

    private fun show() {
        open(height = 4000)
        go(Route.HomeTests)
    }

    @Test
    fun `before any test the page says what each one is and leads to it`() {
        show()
        assertSees("Equilíbrio num pé só")
        assertSees("Caminhada de 6 minutos")
        assertSees("Nenhum teste ainda")
        tap("Caminhada de 6 minutos")
        assertSees("Fazer o teste")
    }

    @Test
    fun `the tools of Hoje lead to the page`() {
        open(height = 4000)
        tap("Todas")
        tap("Testes em casa")
        assertSees("Equilíbrio num pé só")
    }

    @Test
    fun `the workouts lead to the page too`() {
        open(height = 4000)
        tap("Treinos")
        tap("Testes em casa")
        assertSees("Equilíbrio num pé só")
    }

    @Test
    fun `each test shows its last result, how it stands and what it was before`() {
        person()
        HomeTestStore.save(app, OneLegTry(at(8), Eyes.OPEN, Leg.RIGHT, 30.0, null))
        HomeTestStore.save(app, OneLegTry(at(1), Eyes.OPEN, Leg.RIGHT, 45.0, null))
        HomeTestStore.save(app, WalkDone(at(2), Walked(560.0, List(6) { 560.0 / 6 }, null, null, null, MetricQuality(Grade.GOOD, 300, 98)), WalkBody.Told(before = null, end = null, highest = null, drop = null, steps = null), null, null))
        show()
        assertSees("Olhos abertos 45,0 s")
        assertSees("Mais tempo que")
        assertSees("15,0 s a mais")
        assertSees("560 m")
        assertSees("% da média")
        tap("Equilíbrio num pé só")
        assertSees("Último teste")
    }
}
