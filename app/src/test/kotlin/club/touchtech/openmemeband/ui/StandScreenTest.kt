package club.touchtech.openmemeband.ui

import android.os.Looper
import android.os.SystemClock
import club.touchtech.openmemeband.health.HomeTestStore
import club.touchtech.openmemeband.protocol.hometest.StandTest
import club.touchtech.openmemeband.protocol.hometest.StandTry
import club.touchtech.openmemeband.ui.components.ScreenClock
import club.touchtech.openmemeband.ui.nav.Route
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowChoreographer

/** Lying and then standing: the phone leads through the minutes, and the page tells what the pulse and the pressure did. */
class StandScreenTest : RealApp() {
    @Before
    fun clockGoesAlong() {
        val began = System.currentTimeMillis()
        val since = SystemClock.uptimeMillis()
        ScreenClock.millis = { began + SystemClock.uptimeMillis() - since }
    }

    @After
    fun clockOnTheWall() {
        ScreenClock.millis = System::currentTimeMillis
    }

    private fun time(ms: Long) {
        ShadowChoreographer.setPaused(true)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
        ShadowChoreographer.setPaused(false)
    }

    @Test
    fun `it leads from lying to standing and keeps the test`() {
        open(height = 2400)
        go(Route.StandTest)
        tap("Fazer o teste")
        tap("Começar")
        assertSees("Fique deitado e quieto")
        time(StandTest.REST_MS + 500)
        settle(300)
        assertSees("Meça a pressão, ainda deitado")
        tap("Vou levantar")
        time(StandTest.ONE_MS + 500)
        settle(300)
        assertSees("Meça a pressão de pé")
        time(StandTest.THREE_MS)
        settle(300)
        assertSees("Pronto, pode sentar")
        tap("Ver o resultado")
        assertTrue("it is kept", await { HomeTestStore.stands(app).size == 1 })
        settle(600)
        assertSees("Último teste")
    }

    @Test
    fun `typed pressures tell whether it fell`() {
        val now = ScreenClock.millis() / 1000
        val lying = StandTest.Pressure(130, 80)
        HomeTestStore.save(app, StandTry(now - 600, StandTest.Pulses(60, 92, 95), lying = lying, one = StandTest.Pressure(108, 76)))
        open(height = 6000)
        go(Route.StandTest)
        assertSees("Pulso +35 bpm")
        assertSees("A pressão caiu ao ficar de pé")
        assertEquals(1, HomeTestStore.stands(app).size)
    }
}
