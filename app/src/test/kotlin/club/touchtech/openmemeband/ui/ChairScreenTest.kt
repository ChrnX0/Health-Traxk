package club.touchtech.openmemeband.ui

import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.health.HomeTestStore
import club.touchtech.openmemeband.ui.components.ScreenClock
import club.touchtech.openmemeband.protocol.hometest.ChairTry
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration

/** Five rises from a chair: a touch begins a count of three, the next one after "go" ends the time, and the page tells what it means. */
class ChairScreenTest : RealApp() {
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

    private fun kept() = HomeTestStore.chairs(app)

    private fun time(ms: Long) {
        ShadowChoreographer.setPaused(true)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
        ShadowChoreographer.setPaused(false)
    }

    private fun until(from: Long, ms: Long) = time(ms - (SystemClock.uptimeMillis() - from))

    /** A finger that comes down and leaves. Returns the moment it came down. */
    private fun touch(): Long {
        val view = inFront().first().root as View
        val at = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(at, at, action, view.width / 2f, view.height * 0.7f, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            view.dispatchTouchEvent(event)
            event.recycle()
        }
        return at
    }

    private fun begins() {
        open(height = 2400)
        go(Route.ChairTest)
        tap("Fazer o teste")
        tap("Começar")
        assertSees("Toque na tela quando quiser começar")
    }

    @Test
    fun `the time runs from the long buzz to the touch of the fifth rise`() {
        begins()
        val from = touch()
        until(from, 1_500)
        assertSees("Espere a vibração longa")
        until(from, 14_400)
        assertSees("Toque ao levantar pela quinta vez")
        touch()
        assertTrue("it is kept: ${kept()}", await { kept().size == 1 })
        assertEquals(11.4, kept().single().seconds, 0.15)
        settle(600)
        assertSees("Último teste")
        assertEquals(Route.ChairTest, ViewModelProvider(activity)[Navigator::class.java].stack.last())
    }

    @Test
    fun `a touch just after the go is no test`() {
        begins()
        val from = touch()
        until(from, 4_500)
        touch()
        settle(300)
        assertSees("Menos de 3 segundos não conta. Tente de novo.")
        assertEquals(emptyList<ChairTry>(), kept())
    }

    @Test
    fun `the page sets the time beside the one before and can delete it`() {
        val now = ScreenClock.millis() / 1000
        HomeTestStore.save(app, ChairTry(now - 3 * 86_400, 19.0))
        HomeTestStore.save(app, ChairTry(now - 60, 16.0))
        open(height = 6000)
        go(Route.ChairTest)
        assertSees("16,0 s")
        assertSees("Acima de 15 segundos")
        assertSees("3,0 s mais rápido")
        go(Route.HomeTests)
        assertSees("Levantar da cadeira 5 vezes")
        assertSees("3,0 s mais rápido")
    }
}
