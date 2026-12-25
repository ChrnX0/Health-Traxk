package club.touchtech.openmemeband.health

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import club.touchtech.openmemeband.data.BandFiles
import club.touchtech.openmemeband.data.BandSleep
import club.touchtech.openmemeband.protocol.activity.LifeMode
import club.touchtech.openmemeband.protocol.activity.LifeModes
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.PersonalAlerts.Kind
import club.touchtech.openmemeband.protocol.activity.SleepStage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.TimeZone

/** The notices with sound about a night: never in the small hours, nor about a night still being slept. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class NightNoticesTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val usual = TimeZone.getDefault()
    private val zone get() = ZoneId.systemDefault()
    private val now = Instant.now().epochSecond
    private lateinit var store: HealthStore

    @Before
    fun open() {
        app.deleteDatabase("health.db")
        app.filesDir.listFiles { f -> f.name.endsWith(".json") }?.forEach { it.delete() }
        store = HealthStore(app)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @After
    fun close() {
        store.close()
        TimeZone.setDefault(usual)
    }

    /** Puts the phone where the clock reads [hour] and some minutes. */
    private fun clockReads(hour: Int) {
        val ahead = hour - Instant.ofEpochSecond(now).atOffset(ZoneOffset.UTC).hour
        TimeZone.setDefault(TimeZone.getTimeZone(ZoneOffset.ofHours(if (ahead < -12) ahead + 24 else ahead)))
    }

    private fun at(back: Int, hour: Int, minute: Int = 0) = LocalDate.now().minusDays(back.toLong()).atTime(LocalTime.of(hour, minute)).atZone(zone).toEpochSecond()

    private fun night(start: Long, end: Long, hrv: Double = 50.0, breaths: Double = 14.0) {
        val tz = zone.rules.getOffset(Instant.now()).totalSeconds
        store.putSleep(
            HealthStore.Sleep(start, end, tz, 0, ((end - start) / 60).toInt(), 0, 0, null, 55, 96, false),
            listOf(HealthStore.Stage(start, end, SleepStage.LIGHT)), "night$start",
        )
        val windows = ((end - start) / 300).toInt()
        store.putHrv(HealthStore.Hrv(start, end, tz, hrv, windows, windows), "night$start")
        store.putBreaths(start, end, tz, breaths, "night$start")
    }

    /** Every one a little different, as nights are. */
    private fun ordinaryNights(from: Int, to: Int = 1) {
        for (back in from downTo to) night(at(back + 1, 23), at(back, 6, 30), 48.0 + back % 5, 13.8 + back % 4 * 0.2)
    }

    /** The band's minutes up to [until], as the last sync left them. */
    private fun syncedUntil(until: Long) = store.putMinutes(0, (until - 7_200 until until step 60).map { MinuteSample(it - it % 60, heartRate = 52) })

    /** The night as it was in the band's file when that came, [hoursAgo] hours ago. */
    private fun sent(night: BandSleep, hoursAgo: Int) {
        val file = BandFiles.sleep(listOf(night))
        store.putRaw(file)
        store.writableDatabase.execSQL("UPDATE raw_files SET received_at = received_at - ? WHERE key = ?", arrayOf<Any>(hoursAgo * 3_600_000L, file.id.key()))
        HealthIngest(store).ingest(file)
    }

    private fun told(): Int = app.getSystemService(NotificationManager::class.java).activeNotifications.size

    private fun sentinel() = SentinelMorning.check(app, store)

    @Test
    fun `the morning warning doesn't come at three`() {
        clockReads(3)
        SentinelMorning.setEnabled(app, true)
        ordinaryNights(from = 85)
        night(at(1, 21), at(0, 0, 30), hrv = 20.0, breaths = 19.0)
        syncedUntil(now)
        sentinel()
        assertEquals(0, told())
    }

    @Test
    fun `the morning warning waits for the night to end`() {
        clockReads(10)
        SentinelMorning.setEnabled(app, true)
        ordinaryNights(from = 85)
        night(at(0, 1), now - 6_000, hrv = 20.0, breaths = 19.0)
        syncedUntil(now - 5_700)
        sentinel()
        assertEquals(0, told())
        syncedUntil(now)
        sentinel()
        assertEquals(1, told())
    }

    /** Each past alert has to be answered first, and marking its days as those of an illness is an answer. */
    @Test
    fun `the morning warning doesn't wait for an answer about days that the user marked`() {
        clockReads(10)
        SentinelMorning.setEnabled(app, true)
        ordinaryNights(from = 85, to = 31)
        night(at(31, 23), at(30, 6, 30), hrv = 20.0, breaths = 19.0)
        ordinaryNights(from = 29)
        night(at(1, 23), at(0, 6, 30), hrv = 20.0, breaths = 19.0)
        syncedUntil(now)
        sentinel()
        assertEquals(0, told())
        val day = LocalDate.now().toEpochDay() - 30
        LifeModeStore.save(app, LifeModes.Period("flu", LifeMode.SICK, day, day))
        sentinel()
        assertEquals(1, told())
    }

    @Test
    fun `a night still being slept isn't a short one`() {
        clockReads(9)
        PersonalAlertNotifier.change(app) { PersonalAlertNotifier.Choices(setOf(Kind.SHORT_SLEEP, Kind.HRV_DOWN), days = 2) }
        ordinaryNights(from = 24, to = 2)
        night(at(1, 1), at(1, 5), hrv = 20.0)
        night(at(0, 4), now - 6_000, hrv = 20.0)
        syncedUntil(now - 5_700)
        PersonalAlertNotifier.check(app, store)
        assertEquals(0, told())
        syncedUntil(now)
        PersonalAlertNotifier.check(app, store)
        assertEquals(1, told())
    }

    @Test
    fun `a sync cut short after the morning's minutes says nothing about the night`() {
        clockReads(9)
        PersonalAlertNotifier.change(app) { PersonalAlertNotifier.Choices(setOf(Kind.SHORT_SLEEP), days = 2) }
        ordinaryNights(from = 24, to = 2)
        night(at(1, 1), at(1, 5))
        // The band files a night under the hour it began, and that of someone who fell asleep after midnight comes last.
        sent(BandSleep(at(0, 1), listOf(1 to 120)), hoursAgo = 6)
        syncedUntil(now)
        PersonalAlertNotifier.check(app, store)
        assertEquals(0, told())
        sent(BandSleep(at(0, 1), listOf(1 to 230)), hoursAgo = 0)
        PersonalAlertNotifier.check(app, store)
        assertEquals(1, told())
    }
}
