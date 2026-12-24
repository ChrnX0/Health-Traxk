package club.touchtech.openmemeband.health

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.provider.Settings
import club.touchtech.openmemeband.RouteRequest
import club.touchtech.openmemeband.protocol.activity.AlertReading
import club.touchtech.openmemeband.protocol.activity.BandAlert
import club.touchtech.openmemeband.protocol.activity.BandAlertKind
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** What the phone says of an irregular rhythm that the band noticed: once for each, and never loud at night. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "pt-rBR")
class IrregularRhythmNoticeTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val system = app.getSystemService(NotificationManager::class.java)

    /** A Tuesday. */
    private val day = LocalDate.of(2026, 3, 10)
    private lateinit var store: HealthStore

    @Before
    fun open() {
        app.deleteDatabase("health.db")
        app.filesDir.listFiles { f -> f.name.endsWith(".json") }?.forEach { it.delete() }
        store = HealthStore(app)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
    }

    @After
    fun close() = store.close()

    private fun at(hour: Int, minute: Int = 0, on: LocalDate = day): ZonedDateTime = on.atTime(hour, minute).atZone(ZoneId.systemDefault())

    /** The band noticed it at [from], for [minutes]. */
    private fun rhythm(from: ZonedDateTime, minutes: Long = 10, kind: BandAlertKind = BandAlertKind.IRREGULAR_RHYTHM, band: Int = 1) =
        store.putAlerts(listOf(BandAlert(kind, from.toEpochSecond(), from.plusMinutes(minutes).toEpochSecond(), null, emptyList())), from.offset.totalSeconds, band)

    /** What the band was given to show, under the id it has on the phone. */
    private val onWrist = mutableListOf<Pair<Int, Notification>>()

    private fun check(now: ZonedDateTime) = IrregularRhythmNotice.check(app, store, now) { id, notice -> onWrist += id to notice }

    private fun notice(): Notification? = system.activeNotifications.singleOrNull()?.notification
    private fun Notification?.says(what: String) = this?.extras?.getCharSequence(what)?.toString()?.replace('\u00a0', ' ')

    /** What is said under the title, or null when nothing was told since the last time. */
    private fun told(): String? = notice().says(Notification.EXTRA_TEXT).also { system.cancelAll() }

    private fun assertSound(expected: Boolean) {
        val n = notice() ?: throw AssertionError("nothing was told")
        assertEquals(if (expected) "came without sound" else "came with sound", expected, n.groupAlertBehavior != Notification.GROUP_ALERT_SUMMARY)
        assertTrue("the channel has no sound", system.getNotificationChannel(n.channelId).importance >= NotificationManager.IMPORTANCE_DEFAULT)
    }

    @Test
    fun `it says when, that it is no diagnosis, and only once`() {
        rhythm(at(14, 2), minutes = 18)
        check(at(15))
        assertEquals("Ritmo irregular", notice().says(Notification.EXTRA_TITLE))
        assertEquals(
            "ter. 10 mar., 14:02 – 14:20. A pulseira notou isto em repouso. Não é um diagnóstico: converse com um profissional de saúde e, " +
                "se não se sentir bem, procure ajuda logo.",
            notice().says(Notification.EXTRA_BIG_TEXT),
        )
        // Hidden on a locked screen, and gone once tapped.
        assertEquals(Notification.VISIBILITY_PRIVATE, notice()!!.visibility)
        assertNotEquals(0, notice()!!.flags and Notification.FLAG_AUTO_CANCEL)
        assertSound(true)
        assertEquals("ter. 10 mar., 14:02 – 14:20", told())
        check(at(15, 1))
        assertEquals(null, told())
    }

    @Test
    fun `nothing is said without one, nor of what the wrist tells by itself`() {
        check(at(15))
        assertEquals(null, told())
        for (kind in BandAlertKind.entries - BandAlertKind.IRREGULAR_RHYTHM) rhythm(at(9 + kind.ordinal), kind = kind)
        store.putAlerts(listOf(BandAlert(BandAlertKind.HIGH_HEART_RATE, at(14).toEpochSecond(), at(14, 10).toEpochSecond(), 100, listOf(AlertReading(at(14).toEpochSecond(), 120)))), 0, 1)
        check(at(15))
        assertEquals(null, told())
    }

    @Test
    fun `more of the same episode isn't told again, whichever piece came first`() {
        rhythm(at(14))
        check(at(15))
        assertEquals("ter. 10 mar., 14:00 – 14:10", told())
        rhythm(at(14, 20))
        check(at(15, 30))
        assertEquals(null, told())
        // From another band's file, read later.
        rhythm(at(13, 48), band = 2)
        check(at(16))
        assertEquals(null, told())
        rhythm(at(16, 10))
        check(at(16, 30))
        assertEquals("ter. 10 mar., 16:10 – 16:20", told())
    }

    @Test
    fun `several at once make one notice of the last, with how many there were`() {
        rhythm(at(14))
        rhythm(at(9))
        rhythm(at(20, on = day.minusDays(1)))
        check(at(15))
        assertTrue(notice().says(Notification.EXTRA_BIG_TEXT)!!, "ter. 10 mar., 14:00 – 14:10. Foram 3 vezes nos últimos 7 dias. A pulseira notou" in notice().says(Notification.EXTRA_BIG_TEXT)!!)
        assertEquals("ter. 10 mar., 14:00 – 14:10", told())
        check(at(15, 1))
        assertEquals(null, told())
    }

    @Test
    fun `one of the last seven days is told, an older one is not`() {
        rhythm(at(23, 40, day.minusDays(7)), minutes = 0)
        check(at(15))
        assertEquals(null, told())
        rhythm(at(0, 0, day.minusDays(6)), minutes = 0)
        check(at(15))
        assertFalse(notice().says(Notification.EXTRA_BIG_TEXT)!!, "vezes" in notice().says(Notification.EXTRA_BIG_TEXT)!!)
        // The band didn't say when it ended.
        assertEquals("qua. 4 mar., 00:00", told())
        check(at(15, 1))
        assertEquals(null, told())
    }

    /** Someone whose rhythm is always irregular has many a day, and the marks are read at each change of the store. */
    @Test
    fun `what was told is forgotten after those days`() {
        fun marks() = JSONObject(File(app.filesDir, "irregular_rhythm.json").readText()).getJSONArray("told").length()
        rhythm(at(9))
        rhythm(at(12))
        check(at(15))
        assertEquals(2, marks())
        rhythm(at(9, on = day.plusDays(6)))
        check(at(15, on = day.plusDays(6)))
        assertEquals(3, marks())
        rhythm(at(9, on = day.plusDays(7)))
        check(at(15, on = day.plusDays(7)))
        assertEquals(2, marks())
    }

    @Test
    fun `one that the band dates in the future waits for its hour`() {
        rhythm(at(18))
        check(at(17, 59))
        assertEquals(null, told())
        check(at(18))
        assertEquals("ter. 10 mar., 18:00 – 18:10", told())
    }

    @Test
    fun `at night it comes without sound, and the next one of the day has one`() {
        rhythm(at(3))
        check(at(3, 30))
        assertSound(false)
        rhythm(at(9))
        check(at(9, 30))
        assertSound(true)
        assertTrue(notice().says(Notification.EXTRA_BIG_TEXT)!!, "Foram 2 vezes nos últimos 7 dias." in notice().says(Notification.EXTRA_BIG_TEXT)!!)
    }

    @Test
    fun `the quiet hours are those chosen for the personal alerts`() {
        PersonalAlertNotifier.change(app) { PersonalAlertNotifier.Choices(quietFrom = 14 * 60, quietUntil = 16 * 60) }
        rhythm(at(14))
        check(at(15))
        assertSound(false)
        rhythm(at(23))
        check(at(23, 30))
        assertSound(true)
    }

    @Test
    fun `a day with many of them sounds once`() {
        rhythm(at(9))
        check(at(9, 30))
        assertSound(true)
        rhythm(at(12))
        check(at(12, 30))
        assertSound(false)
        assertEquals("ter. 10 mar., 12:00 – 12:10", notice().says(Notification.EXTRA_TEXT))
        rhythm(at(9, on = day.plusDays(1)))
        check(at(9, 30, day.plusDays(1)))
        assertSound(true)
    }

    /** On the wrist each one buzzes: the band is told of no more than the phone makes a sound for. */
    @Test
    fun `the wrist gets the one with a sound, the same as the phone`() {
        rhythm(at(3))
        check(at(3, 30))
        assertEquals(0, onWrist.size)
        rhythm(at(9))
        check(at(9, 30))
        val (id, given) = onWrist.single()
        assertEquals(system.activeNotifications.single().id, id)
        assertEquals("ter. 10 mar., 09:00 – 09:10", given.says(Notification.EXTRA_TEXT))
        rhythm(at(12))
        check(at(12, 30))
        assertEquals(1, onWrist.size)
        rhythm(at(9, on = day.plusDays(1)))
        check(at(9, 30, day.plusDays(1)))
        assertEquals("qua. 11 mar., 09:00 – 09:10", onWrist.last().second.says(Notification.EXTRA_TEXT))
    }

    @Test
    fun `what couldn't be shown is told once it can`() {
        rhythm(at(14))
        shadowOf(system).setNotificationsEnabled(false)
        check(at(15))
        assertEquals(null, told())
        assertEquals(0, onWrist.size)
        shadowOf(system).setNotificationsEnabled(true)
        check(at(16))
        assertEquals("ter. 10 mar., 14:00 – 14:10", told())
        // The channel alone, switched off in Android's settings.
        val channel = system.notificationChannels.single().id
        system.deleteNotificationChannel(channel)
        system.createNotificationChannel(NotificationChannel(channel, "x", NotificationManager.IMPORTANCE_NONE))
        rhythm(at(17))
        check(at(18))
        assertEquals(null, told())
        system.deleteNotificationChannel(channel)
        check(at(19))
        assertEquals("ter. 10 mar., 17:00 – 17:10", told())
    }

    @Test
    fun `a tap opens the heart on the day of the last one`() {
        fun opened(): Route? {
            RouteRequest.take(shadowOf(notice()!!.contentIntent).savedIntent)
            return RouteRequest.pending.value.also { RouteRequest.consume() }
        }
        rhythm(at(22, on = day.minusDays(1)))
        check(at(9))
        assertEquals(Route.MetricDetail(Metric.HEART_RATE, day.minusDays(1)), opened())
        rhythm(at(14))
        check(at(15))
        assertEquals(Route.MetricDetail(Metric.HEART_RATE, day), opened())
    }
}
