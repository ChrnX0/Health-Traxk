package club.touchtech.openmemeband

import android.app.Application
import android.content.Intent
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate

/** What an intent may open, and any app can send one. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35], application = Application::class)
class RouteRequestTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val today = LocalDate.now()

    @After
    fun forget() = RouteRequest.consume()

    private fun opened(intent: Intent): Route? {
        RouteRequest.take(intent)
        return RouteRequest.pending.value
    }

    private fun heart(day: Any?): Route? {
        val key = RouteRequest.intent(app, RouteRequest.HEART, today).extras!!.keySet().single()
        return opened(RouteRequest.intent(app, RouteRequest.HEART).apply { if (day is Long) putExtra(key, day) else if (day is String) putExtra(key, day) })
    }

    @Test
    fun `the heart opens on the day asked for`() {
        assertEquals(Route.MetricDetail(Metric.HEART_RATE, today.minusDays(3)), opened(RouteRequest.intent(app, RouteRequest.HEART, today.minusDays(3))))
        assertEquals(Route.MetricDetail(Metric.HEART_RATE, today), opened(RouteRequest.intent(app, RouteRequest.HEART, today)))
        assertEquals(Route.MetricDetail(Metric.HEART_RATE), heart(null))
    }

    @Test
    fun `the strength log opens on the session asked for, and whole when that one can't be`() {
        val now = System.currentTimeMillis() / 1000
        assertEquals(Route.StrengthSession(now - 60), opened(RouteRequest.session(app, now - 60)))
        val key = RouteRequest.session(app, now).extras!!.keySet().single()
        for (start in listOf(Long.MIN_VALUE, Long.MAX_VALUE, -1L, 0L, now + 3_600)) {
            assertEquals("$start", Route.StrengthLog, opened(RouteRequest.session(app, now).putExtra(key, start)))
        }
        assertEquals("a text", Route.StrengthLog, opened(RouteRequest.session(app, now).putExtra(key, "$now")))
    }

    @Test
    fun `the notification of a walk opens the walk under way or what came of it`() {
        assertEquals(Route.WalkRun, opened(RouteRequest.intent(app, RouteRequest.WALK_RUN)))
        assertEquals(Route.WalkTest, opened(RouteRequest.intent(app, RouteRequest.WALK_TEST)))
    }

    @Test
    fun `a day that can't be opens the page of today`() {
        for (day in listOf(Long.MIN_VALUE, Long.MAX_VALUE, today.plusDays(1).toEpochDay(), -1L, -2L, "2026-12-24")) {
            assertEquals("$day", Route.MetricDetail(Metric.HEART_RATE), heart(day))
        }
    }
}
