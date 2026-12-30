package club.touchtech.openmemeband.ui.overview

import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** "Semanas lado a lado": each number week by week beside what was usual. */
@RunWith(RobolectricTestRunner::class)
class WeeksScreenTest : RealOverview() {
    @Test
    fun `tells which numbers left the usual and what each is, week by week`() {
        for (back in 100L downTo 0) life.night(back, asleep = 450 + (back % 4).toInt() * 5, resting = (if (back < 7) 66 else 55) + (back % 3).toInt())
        store.notifyChanged()
        openTab()
        tap("Semanas lado a lado")
        assertSees("Fora do seu normal")
        assertSees("Acima do seu normal")
        tap("O que é esse número")
        assertSees("Frequência em repouso: os batimentos por minuto parado")
        tap("Semana anterior")
        assertSees("Tudo dentro do seu normal")
    }

    @Test
    fun `says what it takes while there is nothing`() {
        openTab()
        go(Route.HealthWeeks)
        assertSees("Ainda não há dias suficientes")
    }
}
