package club.touchtech.openmemeband.ui

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.appwidget.AppWidgetManager
import android.content.Context
import android.widget.TextView
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.health.DaysOffStore
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.SleepBandWriter
import club.touchtech.openmemeband.health.WorkWeekStore
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.protocol.activity.BrazilHoliday
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.wire.ProtoDump
import club.touchtech.openmemeband.widget.HomeWidgets
import club.touchtech.openmemeband.widget.SleepWidget
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.robolectric.Shadows.shadowOf
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.TimeZone

/** The app at nine in the morning, wherever and whenever the tests run: what is told in the morning keeps its hours. */
abstract class InTheMorning : RealApp() {
    private val usual = TimeZone.getDefault()
    private val zone get() = ZoneId.systemDefault()
    protected val store: HealthStore get() = app.features.health.store
    private val notices get() = app.getSystemService(NotificationManager::class.java)

    @Before
    fun morning() {
        clockReads(9)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        notices.cancelAll()
        for (name in listOf("morning_notification", "sleep_briefing")) app.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun home() {
        TimeZone.setDefault(usual)
        app.features.onClockChanged()
    }

    /** Puts the phone where the clock reads [hour] and some minutes. */
    protected fun clockReads(hour: Int) {
        val ahead = hour - Instant.now().atOffset(ZoneOffset.UTC).hour
        TimeZone.setDefault(TimeZone.getTimeZone(ZoneOffset.ofHours(if (ahead < -12) ahead + 24 else if (ahead > 12) ahead - 24 else ahead)))
        app.features.onClockChanged()
    }

    /** [hour] of the night that ended [back] days ago; from noon on it is the evening before. */
    protected fun at(hour: String, back: Long = 0): Long {
        val time = LocalTime.parse(hour)
        return LocalDate.now().minusDays(if (time.hour >= 12) back + 1 else back).atTime(time).atZone(zone).toEpochSecond()
    }

    /** The night that ended [back] days ago, as the band has it. */
    protected fun night(back: Long, vararg stretches: Pair<String, String>) = stretches.forEach { (from, to) ->
        val start = at(from, back)
        val end = at(to, back)
        store.putSleep(
            HealthStore.Sleep(start, end, zone.rules.getOffset(Instant.now()).totalSeconds, 0, ((end - start) / 60).toInt(), 0, 0, null, 55, 96, false),
            listOf(HealthStore.Stage(start, end, SleepStage.LIGHT)), "night$start",
        )
    }

    /** The whole text of the notice [id], or nothing when it isn't there. */
    protected fun told(id: Int): String = notices.activeNotifications.firstOrNull { it.id == id }?.notification?.extras
        ?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty().replace('\u00a0', ' ')

    /** What the widget on the home screen says of the last night: how long it was and when it was over. */
    protected fun widget(): String {
        HomeWidgets.setShowsSleep(app, true)
        val widgets = AppWidgetManager.getInstance(app)
        val id = shadowOf(widgets).createWidget(SleepWidget::class.java, R.layout.home_widget)
        HomeWidgets.draw(app, SleepWidget::class.java, intArrayOf(id))
        val view = shadowOf(widgets).getViewFor(id)
        return listOf(R.id.widget_value, R.id.widget_detail).joinToString(" ") { view.findViewById<TextView>(it).text }.replace('\u00a0', ' ')
    }

    /** The first text on screen with all of [words] in it, or the row that has them in more than one. */
    protected fun said(vararg words: String): String {
        fun found() = (written() + texts()).firstOrNull { text -> words.all { it in text } }
        await { found() != null }
        return found() ?: "nothing with ${words.toList()} in ${texts().distinct().take(80)}"
    }

    /** The days off are those on the weekday of the ones [back], and no holiday: the same on whatever date this runs. */
    protected fun daysOff(vararg back: Long) {
        WorkWeekStore.change(app) { back.map { LocalDate.now().minusDays(it).dayOfWeek }.toSet() }
        noHolidays()
    }

    private var holidays = true

    /** Any of the days told can be one. Once in each test, so that choosing the days off again changes nothing but the week. */
    protected fun noHolidays() {
        if (holidays) BrazilHoliday.entries.forEach { DaysOffStore.setHoliday(app, it, false) }
        holidays = false
    }

    /** What the band is sent of the last night, field by field. */
    protected fun sentToBand(): String {
        val band = FakeBandLink()
        runBlocking { SleepBandWriter(band, store).send() }
        return ProtoDump.describe(band.sent.single())
    }
}
