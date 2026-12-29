package club.touchtech.openmemeband.service

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.pm.ServiceInfo
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import club.touchtech.openmemeband.RouteRequest
import club.touchtech.openmemeband.health.HomeWalk
import club.touchtech.openmemeband.health.HomeWalk.End
import club.touchtech.openmemeband.protocol.hometest.WalkRun.Stage
import java.time.Duration
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config

/** The walk on the lock screen, and the service that keeps it going there. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "pt-rBR-w384dp-h800dp-xxhdpi")
class HomeWalkServiceTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val walk = MutableStateFlow<HomeWalk.State?>(null)
    private var running: ServiceController<HomeWalkService>? = null
    private val service get() = shadowOf(running!!.get())
    private val shade get() = shadowOf(context.getSystemService(NotificationManager::class.java))
    private val notice: Notification? get() = shade.getNotification(HomeWalkService.ID)

    @After
    fun end() {
        running?.destroy()
    }

    private val now get() = SystemClock.elapsedRealtime()

    private fun ready() = HomeWalk.State(null, Stage.COUNTDOWN, until = now + 10_000, accuracyM = 4, pulse = 82)

    private fun walking(metres: Int? = 320, pulse: Int? = 118, until: Long = now + 190_000) = HomeWalk.State(null, Stage.WALKING, until = until, metres = metres, pulse = pulse)

    private fun still(end: End? = End.Kept(1_800_000_000)) = HomeWalk.State(null, Stage.RECOVERY, until = now + 50_000, metres = 586, pulse = 110, end = end)

    private fun over(end: End? = End.Kept(1_800_000_000)) = HomeWalk.State(null, Stage.OVER, metres = 586, pulse = 92, end = end)

    /** The walk begins, or goes on when there is one, and Android starts its service. */
    private fun begins(state: HomeWalk.State? = ready()) {
        walk.value = state
        HomeWalkService.start(context, walk)
        val start = shadowOf(context).nextStartedService
        val running = running ?: Robolectric.buildService(HomeWalkService::class.java, start).create().also { running = it }
        running.withIntent(start).startCommand(0, 1)
        pass(0)
    }

    private fun becomes(state: HomeWalk.State?) {
        walk.value = state
        pass(50)
    }

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun Notification?.says(what: String) = this?.extras?.getCharSequence(what)?.toString()?.replace('\u00a0', ' ')

    private fun words() = "${notice.says(Notification.EXTRA_TITLE)} | ${notice.says(Notification.EXTRA_TEXT)}"

    /** What its clock counts down to, on the clock of the phone since it was switched on. */
    private fun countsTo(): Long? = notice!!.takeIf { it.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) && it.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN) }
        ?.let { it.`when` - System.currentTimeMillis() + now }

    private fun Notification.isLasting() = flags and Notification.FLAG_ONGOING_EVENT != 0

    private fun tapped(): String? {
        (notice!!.contentIntent as PendingIntent).send()
        return shadowOf(context).nextStartedActivity.action
    }

    @Test
    fun `before the walk it counts down to its beginning`() {
        begins()
        assertEquals("Prepare-se | Espere o aviso para começar a andar", words())
        assertEquals(now + 10_000.0, countsTo()!!.toDouble(), 100.0)
        assertTrue(notice!!.isLasting())
        assertEquals("the satellites are seen from the pocket", ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION, running!!.get().foregroundServiceType)
        assertEquals(RouteRequest.WALK_RUN, tapped())
    }

    @Test
    fun `on the way it says how much is left, how far it was, and the pulse`() {
        begins()
        becomes(walking())
        assertEquals("Caminhada de 6 minutos | 320 m · 118 bpm", words())
        assertEquals(now + 190_000.0, countsTo()!!.toDouble(), 100.0)
        assertEquals("the one of the band makes room for it", notice, HomeWalkService.current.value)
        becomes(walking(metres = null, pulse = null))
        assertEquals("Caminhada de 6 minutos | — m", words())
        becomes(walking(metres = 1_012))
        assertEquals("Caminhada de 6 minutos | 1.012 m · 118 bpm", words())
        becomes(still())
        assertEquals("Fique em pé, sem andar | 586 m · 110 bpm", words())
        assertEquals(RouteRequest.WALK_RUN, tapped())
    }

    @Test
    fun `its numbers are new every other second, and with a dark screen every five`() {
        val until = now + 190_000
        begins(walking(metres = 300, until = until))
        pass(1_000)
        becomes(walking(metres = 301, until = until))
        assertEquals("Caminhada de 6 minutos | 300 m · 118 bpm", words())
        pass(1_100)
        assertEquals("Caminhada de 6 minutos | 301 m · 118 bpm", words())
        shadowOf(context.getSystemService(PowerManager::class.java)).turnScreenOn(false)
        becomes(walking(metres = 302, until = until))
        pass(4_600)
        assertEquals("Caminhada de 6 minutos | 301 m · 118 bpm", words())
        pass(400)
        assertEquals("Caminhada de 6 minutos | 302 m · 118 bpm", words())
        becomes(still())
        assertEquals("what happens doesn't wait", "Fique em pé, sem andar | 586 m · 110 bpm", words())
    }

    @Test
    fun `the result is there at once, and the service stays until it was said aloud`() {
        begins(still())
        becomes(over())
        assertEquals("Você andou 586 metros | Toque para comparar com pessoas como você.", words())
        assertNull("the band's own notification comes back", HomeWalkService.current.value)
        assertFalse("nothing counts any more", notice!!.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        pass(6_000)
        assertFalse("silent without a service, once the screen is dark", service.isForegroundStopped)
        pass(3_000)
        assertTrue(service.isForegroundStopped)
        assertTrue(service.isStoppedBySelf)
        assertEquals("Você andou 586 metros | Toque para comparar com pessoas como você.", words())
        assertFalse("it can be swiped away", notice!!.isLasting())
        assertEquals(0, notice!!.flags and Notification.FLAG_FOREGROUND_SERVICE)
        assertTrue(notice!!.flags and Notification.FLAG_AUTO_CANCEL != 0)
        assertEquals(RouteRequest.WALK_TEST, tapped())
    }

    @Test
    fun `a result that was seen in the app needs no notification`() {
        begins(still())
        becomes(over())
        becomes(null)
        assertNull(notice)
        assertTrue(service.isForegroundStopped)
        assertTrue(service.isStoppedBySelf)
    }

    @Test
    fun `a walk given up leaves nothing`() {
        begins(walking())
        assertNotNull(notice)
        becomes(null)
        assertNull(notice)
        assertTrue(service.isStoppedBySelf)
        assertNull(HomeWalkService.current.value)
    }

    @Test
    fun `it is over only once the result is written down`() {
        begins(still(end = null))
        becomes(over(end = null))
        pass(20_000)
        assertEquals("Fique em pé, sem andar | 586 m · 92 bpm", words())
        assertFalse(service.isForegroundStopped)
        becomes(over())
        assertEquals("Você andou 586 metros | Toque para comparar com pessoas como você.", words())
    }

    @Test
    fun `a walk that the satellites didn't measure says so`() {
        begins(walking())
        becomes(over(End.Unmeasured))
        assertEquals("Distância não medida | Toque para tentar de novo. O sinal de satélite falhou na caminhada.", words())
        assertEquals(RouteRequest.WALK_RUN, tapped())
    }

    @Test
    fun `a walk that couldn't be kept says how far it was`() {
        begins(walking())
        becomes(over(End.NotKept))
        assertEquals("Caminhada não guardada | Libere espaço no celular. Você andou 586 metros.", words())
        assertEquals(RouteRequest.WALK_RUN, tapped())
    }

    @Test
    fun `swiped away it stays away, but the result comes`() {
        begins(walking())
        val swipe = notice!!.deleteIntent
        shade.cancelAllForTest()
        swipe.send()
        running!!.withIntent(shadowOf(context).nextStartedService).startCommand(0, 2)
        becomes(still())
        pass(10_000)
        assertNull(notice)
        assertNull(HomeWalkService.current.value)
        assertFalse("the walk goes on", service.isForegroundStopped)
        becomes(over())
        assertEquals("Você andou 586 metros | Toque para comparar com pessoas como você.", words())
    }

    @Test
    fun `another walk right after the last one keeps its service`() {
        begins(walking())
        becomes(over())
        becomes(null)
        begins()
        becomes(walking(metres = 12))
        pass(20_000)
        assertEquals("Caminhada de 6 minutos | 12 m · 118 bpm", words())
        assertFalse(service.isForegroundStopped)
    }

    @Test
    fun `where Android refuses it the walk goes on without it`() {
        walk.value = ready()
        HomeWalkService.start(context, walk)
        running = Robolectric.buildService(HomeWalkService::class.java, shadowOf(context).nextStartedService).create()
        service.setThrowInStartForeground(SecurityException("no location"))
        running!!.startCommand(0, 1)
        pass(0)
        assertTrue(service.isStoppedBySelf)
        assertNull(HomeWalkService.current.value)
    }

    @Test
    fun `with no walk under way it has nothing to do`() {
        begins(null)
        assertTrue(service.isStoppedBySelf)
        assertNull(notice)
        running!!.destroy()
        running = null
        begins(HomeWalk.State(null))
        assertTrue(service.isStoppedBySelf)
    }

    private fun org.robolectric.shadows.ShadowNotificationManager.cancelAllForTest() = context.getSystemService(NotificationManager::class.java).cancelAll()
}
