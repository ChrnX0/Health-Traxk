package club.touchtech.openmemeband.ui

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import android.widget.TextView
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.MorningNotification
import club.touchtech.openmemeband.widget.HomeWidgets
import club.touchtech.openmemeband.widget.SleepWidget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/**
 * The notice of the night and the widget are made in the background, two at once when one thing changes right after another. What stays is
 * what holds in the end, whichever of the two took longer.
 */
class TwoAtOnceTest : InTheMorning() {
    /** Runs [work] twice at once. The first has read all it needs and looks for the words when [change] comes, and goes on once the second is through or waits for it. */
    private fun twice(change: () -> Unit, work: (Context) -> Unit) {
        val second = Thread { work(app) }
        val held = object : ContextWrapper(app) {
            override fun getResources(): Resources {
                if (second.state == Thread.State.NEW) {
                    change()
                    second.start()
                    repeat(5_000) { if (second.isAlive && second.state != Thread.State.BLOCKED) Thread.sleep(1) }
                }
                return super.getResources()
            }
        }
        Thread { work(held) }.apply { start() }.join()
        second.join()
    }

    @Test
    fun `the notice of the morning ends with the whole night`() {
        MorningNotification.setEnabled(app, true)
        for (back in 1L..7) night(back, "23:00" to "06:30")
        night(0, "23:00" to "03:00")
        twice({ night(0, "04:00" to "06:30") }) { MorningNotification.maybeNotifyLatestNight(it, store) }
        assertTrue(told(41081), "You slept 6h 30m" in told(41081))
    }

    @Test
    fun `a widget whose values are hidden as it is drawn hides them`() {
        // Not by the app's own switch: it has every widget drawn once more.
        val shows = app.getSharedPreferences("home_widgets", Context.MODE_PRIVATE)
        night(0, "23:00" to "06:10")
        shows.edit().putBoolean("show_sleep", true).commit()
        val widgets = shadowOf(AppWidgetManager.getInstance(app))
        val id = widgets.createWidget(SleepWidget::class.java, R.layout.home_widget)
        twice({ shows.edit().putBoolean("show_sleep", false).commit() }) { HomeWidgets.draw(it, SleepWidget::class.java, intArrayOf(id)) }
        settle(300)
        assertEquals(app.getString(R.string.traxk_widget_hidden), widgets.getViewFor(id).findViewById<TextView>(R.id.widget_value).text.toString())
    }
}
