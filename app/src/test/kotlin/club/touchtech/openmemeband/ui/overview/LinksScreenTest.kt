package club.touchtech.openmemeband.ui.overview

import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** "O que anda junto": what went along with what between the parts of the health. */
@RunWith(RobolectricTestRunner::class)
class LinksScreenTest : RealOverview() {
    /** Ten weeks in which the pulse of the day, and with it the stress, was higher after the shorter nights, and nothing else went with the sleep. */
    private fun nights() {
        for (back in 70L downTo 0) {
            val short = back % 3 == 0L
            life.night(back, asleep = (if (short) 330 else 450) + (back % 4).toInt() * 5, resting = 55, hrv = 45.0, breaths = 14.4)
            if (back > 0) life.worn(back, if (short) 66 else 56, walk = 900 + (back % 5).toInt() * 100)
        }
        store.notifyChanged()
    }

    @Test
    fun `tells a link with both sides and what its numbers are`() {
        nights()
        openTab()
        tap("O que anda junto")
        assertSees("Depois das suas noites mais longas: Estresse: 5 pontos a menos")
        assertSees("Depois das mais curtas")
        tap("O que são esses números")
        assertSees("Estresse: a pulseira calcula pela variação")
    }

    @Test
    fun `says what it takes while there is too little`() {
        openTab()
        go(Route.HealthLinks)
        assertSees("Ainda não há dias suficientes")
        assertTrue(said().none { it.startsWith("Depois das") })
    }
}
