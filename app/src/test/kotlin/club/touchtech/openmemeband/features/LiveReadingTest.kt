package club.touchtech.openmemeband.features

import android.app.Application
import android.app.Notification
import android.app.Notification.Metric
import android.app.Notification.Metric.TimeDifference
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.media.session.MediaSession
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService.Ranking
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import club.touchtech.openmemeband.data.HiddenNotices
import club.touchtech.openmemeband.data.ranking
import club.touchtech.openmemeband.protocol.features.LiveWords
import club.touchtech.openmemeband.service.Android17Runner
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Notices as Android and Samsung document them. What an app really writes can only be seen on a phone. */
abstract class PhoneNotices {
    protected val context: Application get() = RuntimeEnvironment.getApplication()
    internal val reader by lazy { LiveReader(context) }

    /** Wednesday, 16 December 2026, at ten in the morning. */
    protected val now = at(10, 0)

    protected fun at(hour: Int, minute: Int, day: Int = 16): Long =
        LocalDateTime.of(2026, 12, day, hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Before
    fun thePhone() {
        Settings.System.putString(context.contentResolver, Settings.System.TIME_12_24, "24")
        shadowOf(context.packageManager).installPackage(
            PackageInfo().apply { packageName = FOOD; applicationInfo = ApplicationInfo().apply { packageName = FOOD; nonLocalizedLabel = "Comida" } },
        )
    }

    protected fun notice(title: String? = "Pedido a caminho", text: String? = "Chega em 12 min", change: Notification.Builder.() -> Unit = {}): Notification =
        Notification.Builder(context, "c").setSmallIcon(1).setContentTitle(title).setContentText(text).apply(change).build()

    @Suppress("DEPRECATION") // the only public constructor
    protected fun posted(n: Notification, app: String = FOOD, id: Int = 1, at: Long = now) =
        StatusBarNotification(app, app, id, null, 1000, 0, 0, n, Process.myUserHandle(), at)

    protected val loud: Ranking get() = ranking(NotificationManager.IMPORTANCE_DEFAULT)

    internal fun read(n: Notification, app: String = FOOD, known: Boolean = false, sounds: Boolean = false) = reader.read(posted(n, app), known, sounds, now)

    internal fun wordsOf(n: Notification, known: Boolean = false) = read(n, known = known)?.words

    protected companion object {
        const val FOOD = "com.food"
    }
}

/** Which notices of the phone change in place, and what they say. */
@RunWith(Android17Runner::class)
@Config(sdk = [37], application = Application::class, qualifiers = "pt-rBR")
class LiveReadingTest : PhoneNotices() {
    private fun Notification.Builder.samsung(vararg said: Pair<String, Any>) = addExtras(
        Bundle().apply {
            putInt("android.ongoingActivityNoti.style", 1)
            said.forEach { (name, value) ->
                if (value is Int) putInt("android.ongoingActivityNoti.$name", value) else putCharSequence("android.ongoingActivityNoti.$name", value as String)
            }
        },
    )

    @Test
    fun `an ordinary notice is none of these`() {
        assertNull(read(notice()))
        assertNull(read(notice { setOngoing(true) }))
        assertNull("nobody knows how far it is", read(notice { setOngoing(true).setCategory(Notification.CATEGORY_PROGRESS) }))
        assertNull(read(notice { setOngoing(true).setCategory(Notification.CATEGORY_LOCATION_SHARING) }))
        assertNull(read(notice { setOngoing(true).setCategory(Notification.CATEGORY_SERVICE) }))
        assertNull(read(notice { setProgress(0, 0, true) }))
        assertNull("an app that begins with a bar of nothing", read(notice { setProgress(100, 0, true) }))
    }

    @Test
    fun `one that says how far it is`() {
        assertEquals(LiveWords("Pedido a caminho", "Chega em 12 min", percent = 45), wordsOf(notice { setProgress(100, 45, false) }))
        assertEquals(45, wordsOf(notice { setOngoing(true).setProgress(100, 45, false) })?.percent)
        assertEquals(0, wordsOf(notice { setProgress(100, 0, false) })?.percent)
        assertEquals("not yet there", 99, wordsOf(notice { setProgress(1000, 999, false) })?.percent)
        assertEquals(100, wordsOf(notice { setProgress(1000, 1000, false) })?.percent)
        assertEquals(100, wordsOf(notice { setProgress(100, 130, false) })?.percent)
        assertEquals("a file of 1.5 GB", 50, wordsOf(notice { setProgress(1_500_000_000, 750_000_000, false) })?.percent)
    }

    @Test
    fun `the style of Android 16 for a way in parts`() {
        val way = Notification.ProgressStyle().setProgressSegments(listOf(Notification.ProgressStyle.Segment(300), Notification.ProgressStyle.Segment(100))).setProgress(200)
        assertEquals(LiveWords("Pedido a caminho", "Chega em 12 min", percent = 50), wordsOf(notice { setOngoing(true).setStyle(way) }))
    }

    @Test
    fun `one that Android puts in the status bar`() {
        assertEquals(LiveWords("Pedido a caminho", "Chega em 12 min"), wordsOf(notice { setOngoing(true).setRequestPromotedOngoing(true) }))
        assertNotNull(read(notice { setOngoing(true).setFlag(Notification.FLAG_PROMOTED_ONGOING, true) }))
        assertNull("Android wouldn't put it there", read(notice { setRequestPromotedOngoing(true) }))
    }

    @Test
    fun `what the status bar says of it goes with the words`() {
        val n = notice { setOngoing(true).setRequestPromotedOngoing(true).setShortCriticalText("3 paradas") }
        assertEquals(LiveWords("Pedido a caminho", "Chega em 12 min", listOf("3 paradas")), wordsOf(n))
    }

    @Test
    fun `the words that an app gives only to Samsung's bar`() {
        assertEquals(
            LiveWords("Timer", "Macarrão • 10:12"),
            wordsOf(notice("Timer", null) { setOngoing(true).samsung("secondaryInfo" to "Macarrão • 10:12", "nowbarPrimaryInfo" to "Timer") }),
        )
        assertEquals(
            LiveWords("Entregador a caminho", "Moto preta", percent = 25),
            wordsOf(notice { setOngoing(true).samsung("primaryInfo" to "Entregador a caminho", "secondaryInfo" to "Moto preta", "progress" to 1, "progressMax" to 4) }),
        )
        assertEquals(
            LiveWords("Corrida", "5,2 km"),
            wordsOf(notice(null, null) { setOngoing(true).samsung("nowbarPrimaryInfo" to "Corrida", "nowbarSecondaryInfo" to "5,2 km") }),
        )
        assertEquals("Android's own bar first", 45, wordsOf(notice { setProgress(100, 45, false).samsung("progress" to 1, "progressMax" to 4) })?.percent)
        assertNull(read(notice { setOngoing(true).samsung("style" to 0, "primaryInfo" to "Entregador a caminho") }))
        val notShown = notice { setProgress(100, 45, false).samsung("style" to 0, "primaryInfo" to "Entregador a caminho", "progress" to 1, "progressMax" to 4) }
        assertEquals("words that Samsung wouldn't show", LiveWords("Pedido a caminho", "Chega em 12 min", percent = 45), wordsOf(notShown))
    }

    @Test
    fun `a clock that runs is told by where it began or ends`() {
        fun clock(at: Long, down: Boolean, text: String? = "Corrida") =
            wordsOf(notice("Treino", text) { setOngoing(true).setUsesChronometer(true).setChronometerCountDown(down).setWhen(at) })
        assertEquals(LiveWords("Treino", "Corrida", listOf("desde 09:40")), clock(at(9, 40), down = false))
        assertEquals(LiveWords("Treino", "Corrida", listOf("até 10:12")), clock(at(10, 12), down = true))
        assertEquals("the night before is no other day", listOf("desde 23:05"), clock(at(23, 5, day = 15), down = false)?.extras)
        assertEquals("a clock that ended", emptyList<String>(), clock(at(9, 59), down = true)?.extras)
        assertEquals("one that didn't begin", emptyList<String>(), clock(at(10, 1), down = false)?.extras)
        assertEquals("nobody says when", emptyList<String>(), clock(0, down = false)?.extras)
        assertNull("it doesn't stay on the phone", read(notice { setUsesChronometer(true).setWhen(at(9, 40)) }))
    }

    @Test
    fun `a clock of days has the date`() {
        fun clock(at: Long, down: Boolean) = wordsOf(notice { setOngoing(true).setUsesChronometer(true).setChronometerCountDown(down).setWhen(at) })?.extras?.single()
        assertTrue(clock(at(9, 40, day = 13), down = false)!!, clock(at(9, 40, day = 13), down = false)!!.matches(Regex("desde dom\\..13.dez.*09:40")))
        assertTrue(clock(at(8, 0, day = 25), down = true)!!, clock(at(8, 0, day = 25), down = true)!!.matches(Regex("até sex\\..25.dez.*08:00")))
    }

    @Test
    fun `the hours are written as the phone writes them`() {
        Settings.System.putString(context.contentResolver, Settings.System.TIME_12_24, "12")
        assertEquals(listOf("até 4:30\u00A0PM"), wordsOf(notice { setOngoing(true).setUsesChronometer(true).setChronometerCountDown(true).setWhen(at(16, 30)) })?.extras)
    }

    @Test
    fun `a way, a stopwatch and a workout are such by their kind`() {
        assertEquals(true, read(notice { setOngoing(true).setCategory(Notification.CATEGORY_NAVIGATION) })?.navigation)
        assertEquals(false, read(notice { setOngoing(true).setCategory(Notification.CATEGORY_STOPWATCH) })?.navigation)
        assertEquals(false, read(notice { setOngoing(true).setCategory(Notification.CATEGORY_WORKOUT) })?.navigation)
        assertNull(read(notice { setCategory(Notification.CATEGORY_NAVIGATION) }))
    }

    private fun figures(vararg each: Metric, stays: Boolean = true, change: Notification.Builder.() -> Unit = {}) =
        notice("Corrida", null) { setOngoing(stays).setStyle(Notification.MetricStyle().setMetrics(each.toList())).change() }

    @Test
    fun `the figures of Android 17`() {
        val distance = Metric(Metric.FixedFloat(3.25f, "km", 1, 2), "Distância")
        val run = figures(distance, Metric(Metric.FixedInt(1979), "Passos"), Metric(Metric.FixedText("5:12", "/km"), "Ritmo"), Metric(Metric.FixedInt(142), "bpm"))
        assertEquals("three, as many as Android shows", LiveWords("Corrida", "", listOf("Distância: 3,25\u00A0km", "Passos: 1.979", "Ritmo: 5:12\u00A0/km")), wordsOf(run))
        val round = figures(Metric(Metric.FixedFloat(3f, "km", 1, 2), "Distância"), Metric(Metric.FixedFloat(5.678f, "km", 1, 2), "Falta"), Metric(Metric.FixedInt(1979, "kcal"), "Gasto"))
        assertEquals(listOf("Distância: 3,0\u00A0km", "Falta: 5,68\u00A0km", "Gasto: 1.979\u00A0kcal"), wordsOf(round)?.extras)
        assertNull("a report, which doesn't stay", read(figures(distance, stays = false)))
        val chip = figures(Metric(Metric.FixedInt(142), "bpm")) { setShortCriticalText("142") }
        assertEquals("the figure says more than the status bar", "Bpm: 142", wordsOf(chip)?.lines?.text)
    }

    @Test
    fun `figures that are a time`() {
        fun told(value: Metric.MetricValue) = read(figures(Metric(value, "Tempo")))!!.words.extras.singleOrNull()
        assertEquals("Tempo: até 10:12", told(TimeDifference.forTimer(Instant.ofEpochMilli(at(10, 12)), TimeDifference.FORMAT_CHRONOMETER)))
        assertEquals("Tempo: desde 09:40", told(TimeDifference.forStopwatch(Instant.ofEpochMilli(at(9, 40)), TimeDifference.FORMAT_ADAPTIVE)))
        val sinceStart = SystemClock.elapsedRealtime()
        assertEquals("Tempo: até 10:12", told(TimeDifference.forTimer(sinceStart + 12 * 60_000, TimeDifference.FORMAT_CHRONOMETER)))
        assertEquals("Tempo: desde 09:40", told(TimeDifference.forStopwatch(sinceStart - 20 * 60_000, TimeDifference.FORMAT_CHRONOMETER)))
        assertEquals("it stands still", "Tempo: 12:05", told(TimeDifference.forPausedTimer(Duration.ofSeconds(725), TimeDifference.FORMAT_CHRONOMETER)))
        assertEquals("Tempo: 1:12:05", told(TimeDifference.forPausedStopwatch(Duration.ofSeconds(4325), TimeDifference.FORMAT_ADAPTIVE)))
        assertEquals("Tempo: 16:30", told(Metric.FixedTime(LocalTime.of(16, 30))))
        assertEquals("Tempo: 25\u00A0dez.", told(Metric.FixedDate(LocalDate.of(2026, 12, 25))))
        assertEquals("Tempo: 2\u00A0jan. 2027", told(Metric.FixedDate(LocalDate.of(2027, 1, 2))))
        assertNull("a timer that ended", told(TimeDifference.forTimer(Instant.ofEpochMilli(at(9, 59)), TimeDifference.FORMAT_CHRONOMETER)))
    }

    @Test
    fun `one that stays on the phone and makes it sound`() {
        assertNotNull(read(notice { setOngoing(true) }, sounds = true))
        assertNull(read(notice(), sounds = true))
    }

    @Test
    fun `what was one stays one while it is there to stay`() {
        assertNotNull(read(notice { setOngoing(true) }, known = true))
        assertEquals("nobody knows how far it is any more", LiveWords("Pedido a caminho", "Chega em 12 min"), wordsOf(notice { setProgress(0, 0, true) }, known = true))
        assertNull("the last word is a notice like any other", read(notice(), known = true))
    }

    @Test
    fun `calls, music, alarms, chats and groups are told in other ways`() {
        fun live(change: Notification.Builder.() -> Unit) = read(notice { setOngoing(true).setRequestPromotedOngoing(true).change() }, known = true, sounds = true)
        assertNotNull(live { })
        assertNull(live { setCategory(Notification.CATEGORY_CALL) })
        assertNull(live { setCategory(Notification.CATEGORY_TRANSPORT) })
        assertNull(live { setCategory(Notification.CATEGORY_ALARM) })
        assertNull(live { setGroup("g").setGroupSummary(true) })
        assertNull(live { setStyle(Notification.MediaStyle()) })
        assertNull(live { setStyle(Notification.DecoratedMediaCustomViewStyle()) })
        assertNull(live { setStyle(Notification.MessagingStyle(ANA).addMessage("Oi", now, ANA)) })
        val hangUp = PendingIntent.getActivity(context, 1, Intent("a"), PendingIntent.FLAG_IMMUTABLE)
        assertNull(live { setStyle(Notification.CallStyle.forOngoingCall(ANA, hangUp)) })
        assertNull(live { addExtras(Bundle().apply { putParcelable(Notification.EXTRA_MEDIA_SESSION, MediaSession(context, "s").sessionToken) }) })
        assertNull("our own", read(notice { setProgress(100, 45, false) }, app = context.packageName))
    }

    @Test
    @Config(qualifiers = "en-rUS")
    fun `a text that Android hides is not told`() {
        val sbn = posted(notice { setProgress(100, 45, false).setOngoing(true) })
        assertNull(reader.read(HiddenNotices.withCode(context, sbn), known = true, sounds = true, now))
        assertNull(reader.read(HiddenNotices.ofLockedApp(context, sbn), known = true, sounds = true, now))
        val long = posted(notice { setStyle(Notification.BigTextStyle().bigText("Chega em 12 min pela Rua das Flores")).setProgress(100, 45, false) })
        val short = long.apply { notification.extras.putCharSequence(Notification.EXTRA_TEXT, HiddenNotices.CODE) }
        assertNull("Android 15 leaves the long text behind", reader.read(short, known = true, sounds = true, now))
    }

    @Test
    fun `the longest text goes, and the one beside the app's name only when there is no other`() {
        val long = Notification.BigTextStyle().bigText("Chega em 12 min pela Rua das Flores")
        assertEquals("Chega em 12 min pela Rua das Flores", wordsOf(notice { setStyle(long).setProgress(100, 45, false) })?.text)
        val leftBehind = notice { setProgress(100, 45, false).addExtras(Bundle().apply { putCharSequence(Notification.EXTRA_BIG_TEXT, "Rua das Flores, 12") }) }
        assertEquals("nothing on the phone shows it", "Chega em 12 min", wordsOf(leftBehind)?.text)
        val lines = Notification.InboxStyle().addLine("Saiu do restaurante").addLine("Chega em 12 min")
        assertEquals("Chega em 12 min", wordsOf(notice(text = null) { setStyle(lines).setProgress(100, 45, false) })?.text)
        assertEquals("Chega em 12 min", wordsOf(notice { setSubText("Rua das Flores").setProgress(100, 45, false) })?.text)
        assertEquals("Rua das Flores", wordsOf(notice(text = " ") { setSubText("Rua das Flores").setProgress(100, 45, false) })?.text)
    }

    @Test
    fun `without a word of its own it has the name of the app`() {
        assertEquals(LiveWords("Comida", "", percent = 45), wordsOf(notice(null, null) { setProgress(100, 45, false) }))
        assertEquals(LiveWords("Comida", "", listOf("até 10:12")), wordsOf(notice(" ", "") { setOngoing(true).setUsesChronometer(true).setChronometerCountDown(true).setWhen(at(10, 12)) }))
        assertEquals("the text is enough", LiveWords("", "Chega em 12 min", percent = 45), wordsOf(notice(title = null) { setProgress(100, 45, false) }))
        assertNull("a picture and not a word", read(notice(null, null) { setOngoing(true).setRequestPromotedOngoing(true) }))
    }

    @Test
    fun `whether the phone sounds for it`() {
        assertTrue(reader.sounds(notice(), loud, again = false))
        assertTrue(reader.sounds(notice(), ranking(NotificationManager.IMPORTANCE_HIGH), again = false))
        assertFalse(reader.sounds(notice(), ranking(NotificationManager.IMPORTANCE_LOW), again = false))
        assertFalse("a channel that the person silenced", reader.sounds(notice(), ranking(NotificationManager.IMPORTANCE_DEFAULT) { setSound(null, null) }, again = false))
        val vibrates = ranking(NotificationManager.IMPORTANCE_DEFAULT) { setSound(null, null); enableVibration(true) }
        assertTrue(reader.sounds(notice(), vibrates, again = false))
        assertTrue("nobody says", reader.sounds(notice(), null, again = false))
    }

    @Test
    fun `an app that asks for one sound only`() {
        val once = notice { setOnlyAlertOnce(true) }
        assertTrue(reader.sounds(once, loud, again = false))
        assertFalse(reader.sounds(once, loud, again = true))
        assertFalse(reader.sounds(once, null, again = true))
        assertTrue(reader.sounds(notice(), loud, again = true))
    }

    @Test
    fun `one that leaves the sound to its group, or asks for none`() {
        assertFalse(reader.sounds(notice { setGroup("g").setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY) }, loud, again = false))
        assertTrue(reader.sounds(notice { setGroup("g").setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN) }, loud, again = false))
        assertTrue(reader.sounds(notice { setGroup("g") }, loud, again = false))
        assertTrue("it is in no group", reader.sounds(notice { setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY) }, loud, again = false))
        assertFalse(reader.sounds(notice { setFlag(FLAG_SILENT, true) }, loud, again = false))
    }

    private companion object {
        val ANA: Person = Person.Builder().setName("Ana").build()
        const val FLAG_SILENT = 0x00020000
    }
}

/** The same on the oldest Android that the app runs on, which has none of the newer ways. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, qualifiers = "pt-rBR")
class LiveReadingOnOlderAndroidTest : PhoneNotices() {
    @Test
    fun `a bar and a clock are read all the same`() {
        assertEquals(LiveWords("Pedido a caminho", "Chega em 12 min", percent = 45), wordsOf(notice { setProgress(100, 45, false) }))
        val clock = notice { setOngoing(true).setUsesChronometer(true).setChronometerCountDown(true).setWhen(at(10, 12)) }
        assertEquals(LiveWords("Pedido a caminho", "Chega em 12 min", listOf("até 10:12")), wordsOf(clock))
        assertNull(read(notice()))
    }

    @Test
    fun `the figures of Android 17 come from newer apps`() {
        val style = NotificationCompat.MetricStyle().addMetric(NotificationCompat.Metric(NotificationCompat.Metric.FixedInt(142), "bpm"))
        val run = NotificationCompat.Builder(context, "c").setSmallIcon(1).setContentTitle("Corrida").setOngoing(true).setStyle(style).build()
        assertEquals(LiveWords("Corrida", "", listOf("bpm: 142")), wordsOf(run))
    }
}
