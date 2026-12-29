package club.touchtech.openmemeband.ui.overview

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.protocol.overview.HealthArea
import club.touchtech.openmemeband.protocol.overview.Overview
import club.touchtech.openmemeband.ui.RealUse
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before

/** The health as a whole in the real app: its tab and the page of each area, over days made up by [life]. */
abstract class RealOverview : RealUse() {
    protected val store get() = app.features.health.store
    internal val life get() = MadeLife(store)

    /** The page over the tabs, if there is one. */
    protected val top: Route? get() = ViewModelProvider(activity)[Navigator::class.java].top
    internal val overview: Overview? get() = ViewModelProvider(activity)[OverviewViewModel::class.java].state.value?.overview

    /** An afternoon among days that are all alike, on whatever date this runs: what is usual is told by kind of day. */
    @Before
    fun anAfternoon() {
        atHour(14)
        daysOff()
    }

    /** The tab in a window that has all of it. */
    protected fun openTab(language: String = "pt-rBR") {
        open(language, height = 9_000, width = 384)
        go(Tab.HEALTH)
        assertSees(if (language == "pt-rBR") "Como é calculado" else "How this is worked out")
    }

    protected fun openArea(area: HealthArea) {
        go(Route.HealthArea(area))
        assertSees("Como é calculado")
    }

    /** What a screen reader says at each stop, as it would be typed. */
    protected fun said(): List<String> = heard().map(::plain)

    protected fun plain(text: String) = text.replace('\u00a0', ' ').replace("\uFEFF", "").replace("\u200B", "")

    /** The names at the start of what is said [from] one stop on and before [until]. */
    protected fun names(from: String, until: String) = said().let { all -> all.subList(all.indexOf(from), all.indexOf(until)) }.map { it.substringBefore(", ") }

    protected fun px(dp: Int) = dp * activity.resources.displayMetrics.density

    /** Whether something called so, or that begins so, does anything when it is pressed. */
    protected fun pressable(name: String) = nodes().any { words(it).startsWith(name) && it.config.getOrNull(SemanticsActions.OnClick) != null }

    /** What the chart called [name] reads under a finger that is held on it, [part] of the way across. */
    protected fun held(name: String, part: Float): String? {
        fun said() = chart(name).config.getOrNull(SemanticsProperties.StateDescription)?.let(::plain)
        // The card of a chart that is held comes forward, and is larger until it has gone back.
        assertTrue("$name still reads ${said()}", await { said() == null })
        val at = chart(name).boundsInRoot
        val down = SystemClock.uptimeMillis()
        fun send(action: Int) = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, at.left + at.width * part, at.center.y, 0).let {
            (chart(name).root as View).dispatchTouchEvent(it)
            it.recycle()
        }
        send(MotionEvent.ACTION_DOWN)
        assertTrue("$name says nothing under a finger", await { said() != null })
        settle(300)
        return said().also { send(MotionEvent.ACTION_UP) }
    }

    /** That [opens] leads to [page], and back from there. */
    protected fun assertOpens(page: Route?, what: String, opens: () -> Unit) {
        opens()
        assertEquals(what, page, top)
        back()
    }
}
