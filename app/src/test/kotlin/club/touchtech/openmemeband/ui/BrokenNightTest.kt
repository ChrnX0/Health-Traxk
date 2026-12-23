package club.touchtech.openmemeband.ui

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.appwidget.AppWidgetManager
import android.content.Context
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.MorningNotification
import club.touchtech.openmemeband.health.SleepBandWriter
import club.touchtech.openmemeband.health.SleepBriefing
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.wire.ProtoDump
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.today.NewTodayViewModel
import club.touchtech.openmemeband.widget.HomeWidgets
import club.touchtech.openmemeband.widget.SleepWidget
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.TimeZone

/** A night slept in two stretches begins with the first and ends with the last, on every screen and outside the app. */
class BrokenNightTest : RealApp() {
    private val usual = TimeZone.getDefault()
    private val zone get() = ZoneId.systemDefault()
    private val store get() = app.features.health.store
    private val notices get() = app.getSystemService(NotificationManager::class.java)

    /** Nine in the morning, wherever and whenever the tests run: what is told in the morning keeps its hours. */
    @Before
    fun morning() {
        val ahead = 9 - Instant.now().atOffset(ZoneOffset.UTC).hour
        TimeZone.setDefault(TimeZone.getTimeZone(ZoneOffset.ofHours(if (ahead < -12) ahead + 24 else ahead)))
        app.features.onClockChanged()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        notices.cancelAll()
        for (name in listOf("morning_notification", "sleep_briefing")) app.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun home() {
        TimeZone.setDefault(usual)
        app.features.onClockChanged()
    }

    /** The night that ended [back] days ago; hours from noon on are the evening before. */
    private fun night(back: Long, vararg stretches: Pair<String, String>) = stretches.forEach { (from, to) ->
        fun at(hour: String): Long {
            val time = LocalTime.parse(hour)
            return LocalDate.now().minusDays(if (time.hour >= 12) back + 1 else back).atTime(time).atZone(zone).toEpochSecond()
        }
        val start = at(from)
        val end = at(to)
        store.putSleep(
            HealthStore.Sleep(start, end, zone.rules.getOffset(Instant.now()).totalSeconds, 0, ((end - start) / 60).toInt(), 0, 0, null, 55, 96, false),
            listOf(HealthStore.Stage(start, end, SleepStage.LIGHT)), "night$start",
        )
    }

    private fun told(id: Int): String = notices.activeNotifications.firstOrNull { it.id == id }?.notification?.extras
        ?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty().replace('\u00a0', ' ')

    @Test
    fun `the widget says when the night was over`() {
        night(0, "23:00" to "03:00", "04:00" to "06:30")
        HomeWidgets.setShowsSleep(app, true)
        val widgets = AppWidgetManager.getInstance(app)
        val id = shadowOf(widgets).createWidget(SleepWidget::class.java, R.layout.home_widget)
        HomeWidgets.draw(app, SleepWidget::class.java, intArrayOf(id))
        val view = shadowOf(widgets).getViewFor(id)
        val woke = view.findViewById<TextView>(R.id.widget_detail).text.toString()
        assertTrue(woke, "6:30" in woke)
    }

    @Test
    fun `the band app gets the night from its first minute to its last`() {
        night(0, "23:00" to "03:00", "04:00" to "06:30")
        val message = app.features.traxk.night(Instant.now().epochSecond).second
        assertEquals(390, message.getInt("m"))
        assertTrue("$message", message.getString("a").endsWith(":00") && message.getString("b").endsWith("6:30"))
        val strip = message.getString("s")
        assertTrue(strip, strip.startsWith("lll") && strip.endsWith("lll") && 'a' in strip && '-' !in strip)
    }

    @Test
    fun `the band is sent the whole night`() = runBlocking {
        night(0, "23:00" to "03:00", "04:00" to "06:30")
        val band = FakeBandLink()
        SleepBandWriter(band, store).send()
        val sent = ProtoDump.describe(band.sent.single())
        assertTrue(sent, "${390 * 60}" in sent && "${450 * 60}" in sent)
    }

    @Test
    fun `the morning notice follows the night while it is on screen`() {
        MorningNotification.setEnabled(app, true)
        for (back in 1L..5) night(back, "23:00" to "06:30")
        night(0, "23:00" to "03:00")
        MorningNotification.maybeNotifyLatestNight(app, store)
        assertTrue(told(41081), "3h 30m shorter" in told(41081))
        night(0, "04:00" to "06:30")
        MorningNotification.maybeNotifyLatestNight(app, store)
        assertTrue(told(41081), "1h 00m shorter" in told(41081))
    }

    @Test
    fun `the morning notice measures the bedtime from the first stretch`() {
        MorningNotification.setEnabled(app, true)
        for (back in 1L..5) night(back, "23:00" to "06:30")
        night(0, "23:00" to "01:00", "02:00" to "07:00")
        MorningNotification.maybeNotifyLatestNight(app, store)
        assertTrue(told(41081), "near your usual bedtime" in told(41081))
    }

    @Test
    fun `the briefing counts the stretch that ended before midnight and follows the night`() {
        app.getSharedPreferences("sleep_briefing", Context.MODE_PRIVATE).edit().putBoolean("enabled", true).commit()
        night(0, "21:30" to "23:00", "23:45" to "05:15")
        SleepBriefing.deliver(app)
        assertTrue(told(17), "7h 00m" in told(17))
        night(0, "05:45" to "07:15")
        SleepBriefing.deliver(app)
        assertTrue(told(17), "8h 30m" in told(17))
    }

    @Test
    fun `the day and the week agree on the bedtime`() {
        for (back in 0L..6) night(back, "21:30" to "23:00", "23:45" to "06:15")
        open()
        val page = ViewModelProvider(activity)[NewTodayViewModel::class.java]
        assertTrue(await { page.cached(LocalDate.now()) != null })
        assertEquals("Hoje", 21 * 60 + 30, page.cached(LocalDate.now())?.facts?.bedtimeMinute)
        go(Route.Sleep())
        tap("Comparar")
        assertSees("Início habitual do sono às 21:30")
        tap("Semana")
        assertSees("21:30 → 06:15")
    }

    @Test
    fun `the page of the night says when it began and when it was over`() {
        night(0, "23:00" to "03:00", "04:00" to "06:30")
        open()
        assertSees("6h 30m")
        go(Route.Sleep())
        assertSees("Na cama das 23:00 às 06:30")
        assertSees("1h 00m")
    }
}
