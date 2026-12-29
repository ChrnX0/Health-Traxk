package club.touchtech.openmemeband.health

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.core.content.edit
import club.touchtech.openmemeband.data.BandFiles
import club.touchtech.openmemeband.data.BandSleep
import club.touchtech.openmemeband.protocol.activity.BrazilHoliday
import club.touchtech.openmemeband.protocol.activity.DailySummary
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
import java.time.DayOfWeek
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

    private fun night(start: Long, end: Long, hrv: Double = 50.0, breaths: Double = 14.0, spo2: Int = 96) {
        val tz = zone.rules.getOffset(Instant.now()).totalSeconds
        store.putSleep(
            HealthStore.Sleep(start, end, tz, 0, ((end - start) / 60).toInt(), 0, 0, null, 55, spo2, false),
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

    @Test
    fun `the morning warning doesn't wait for an answer about an older one`() {
        clockReads(10)
        SentinelMorning.setEnabled(app, true)
        ordinaryNights(from = 85, to = 31)
        night(at(31, 23), at(30, 6, 30), hrv = 20.0, breaths = 19.0)
        ordinaryNights(from = 29)
        night(at(1, 23), at(0, 6, 30), hrv = 20.0, breaths = 19.0)
        syncedUntil(now)
        sentinel()
        assertEquals(1, told())
    }

    @Test
    fun `the morning warning has nothing to tell somebody who said to be ill`() {
        clockReads(10)
        SentinelMorning.setEnabled(app, true)
        ordinaryNights(from = 85)
        night(at(1, 23), at(0, 6, 30), hrv = 20.0, breaths = 19.0)
        syncedUntil(now)
        val today = LocalDate.now().toEpochDay()
        for (days in listOf(today - 3..today, today - 1..today - 1, today..today)) {
            LifeModeStore.save(app, LifeModes.Period("away", LifeMode.SICK, days.first, days.last))
            sentinel()
            assertEquals("ill from ${days.first - today} to ${days.last - today}", 0, told())
        }
        // A trip explains it as little as an illness that was over days ago.
        for ((mode, last) in listOf(LifeMode.SICK to today - 2, LifeMode.TRAVEL to today)) {
            LifeModeStore.save(app, LifeModes.Period("away", mode, today - 3, last))
            app.getSharedPreferences("sentinel_morning", Context.MODE_PRIVATE).edit().remove("last_day").commit()
            app.getSystemService(NotificationManager::class.java).cancelAll()
            sentinel()
            assertEquals("$mode until ${last - today}", 1, told())
        }
        // Nor does a diary where the illness was asked about and not marked.
        SleepDiaryStore.save(app, today - 1, SleepDiaryStore.Entry(4, 4, setOf(SleepDiaryStore.Factor.CAFFEINE.key)))
        app.getSharedPreferences("sentinel_morning", Context.MODE_PRIVATE).edit().remove("last_day").commit()
        app.getSystemService(NotificationManager::class.java).cancelAll()
        sentinel()
        assertEquals("a diary with coffee", 1, told())
    }

    @Test
    fun `the morning warning holds a night against those that weren't marked`() {
        RuntimeEnvironment.setQualifiers("+pt-rBR")
        clockReads(10)
        SentinelMorning.setEnabled(app, true)
        ordinaryNights(from = 85)
        // Twenty nights away, and like them the last one, at home again for five.
        for (back in 25 downTo 6) night(at(back + 1, 23), at(back, 6, 30), hrv = 30.0, breaths = 16.0)
        val today = LocalDate.now().toEpochDay()
        LifeModeStore.save(app, LifeModes.Period("away", LifeMode.TRAVEL, today - 25, today - 6))
        night(at(1, 23), at(0, 6, 30), hrv = 30.0, breaths = 16.0)
        syncedUntil(now)
        sentinel()
        assertEquals("Noite fora do normal" to "VFC noturna: 30 ms (normal 50)\nRespiração no sono: 16,0 por minuto (normal 14,1)\nVá no seu ritmo hoje.", says())
    }

    private fun says(): Pair<String, String> = app.getSystemService(NotificationManager::class.java).activeNotifications.single().notification.extras
        .let { listOf(Notification.EXTRA_TITLE, Notification.EXTRA_BIG_TEXT).map { text -> it.getCharSequence(text).toString().replace('\u00a0', ' ') } }
        .let { (title, text) -> title to text }

    @Test
    fun `the morning warning says what changed, and by how much`() {
        clockReads(10)
        SentinelMorning.setEnabled(app, true)
        ordinaryNights(from = 85)
        night(at(1, 23), at(0, 6, 30), hrv = 20.0, breaths = 19.0)
        syncedUntil(now)
        val told = mapOf(
            "pt-rBR" to ("Noite fora do normal" to "VFC noturna: 20 ms (normal 50)\nRespiração no sono: 19,0 por minuto (normal 14,1)\nVá no seu ritmo hoje."),
            "en-rUS" to ("An unusual night" to "Overnight HRV: 20 ms (usual 50)\nBreathing during sleep: 19.0 a minute (usual 14.1)\nGo at your pace today."),
        )
        for ((language, words) in told) {
            RuntimeEnvironment.setQualifiers("+$language")
            app.getSharedPreferences("sentinel_morning", Context.MODE_PRIVATE).edit(commit = true) { remove("last_day") }
            sentinel()
            assertEquals(words, says())
        }
    }

    /** At rest the heart was at 55, and at 70 today. */
    private fun fastAtRest() {
        for (back in 85 downTo 0) {
            store.putSummary(DailySummary(at(back, 0), zone.rules.getOffset(Instant.now()).totalSeconds, restingHr = if (back == 0) 70 else 54 + back % 3), now)
        }
    }

    /** With no holiday, and with [off] the only weekday off, a night is held against the same others whatever day this runs. */
    private fun daysOff(vararg off: DayOfWeek) {
        WorkWeekStore.change(app) { off.toSet() }
        BrazilHoliday.entries.forEach { DaysOffStore.setHoliday(app, it, false) }
    }

    /** A short night puts the heart under strain by itself. */
    @Test
    fun `the morning warning reminds of a short night`() {
        RuntimeEnvironment.setQualifiers("+pt-rBR")
        clockReads(10)
        SentinelMorning.setEnabled(app, true)
        daysOff()
        ordinaryNights(from = 85)
        night(at(0, 2), at(0, 6, 30), hrv = 20.0)
        syncedUntil(now)
        fastAtRest()
        sentinel()
        assertEquals("Noite fora do normal" to "VFC noturna: 20 ms (normal 50)\nFrequência em repouso: 70 bpm (normal 55)\nSono: 4h 30m (normal 7h 30m)\nVá no seu ritmo hoje.", says())
    }

    /** Somebody ill may sleep far longer than ever. */
    @Test
    fun `the morning warning reminds of a long night too`() {
        RuntimeEnvironment.setQualifiers("+pt-rBR")
        clockReads(10)
        SentinelMorning.setEnabled(app, true)
        daysOff()
        ordinaryNights(from = 85)
        night(at(1, 21), at(0, 8), hrv = 20.0, breaths = 19.0)
        syncedUntil(now)
        sentinel()
        assertEquals("Noite fora do normal" to "VFC noturna: 20 ms (normal 50)\nRespiração no sono: 19,0 por minuto (normal 14,1)\nSono: 11h 00m (normal 7h 30m)\nVá no seu ritmo hoje.", says())
    }

    /** Of a notice Android shows ten lines, which with the largest letters are four of these. */
    @Test
    fun `the longest morning warning leaves out the signal that is the least far off`() {
        RuntimeEnvironment.setQualifiers("+pt-rBR")
        clockReads(10)
        SentinelMorning.setEnabled(app, true)
        daysOff(LocalDate.now().minusDays(3).dayOfWeek)
        ordinaryNights(from = 85)
        night(at(0, 2), at(0, 6, 30), hrv = 20.0, breaths = 19.0, spo2 = 90)
        syncedUntil(now)
        fastAtRest()
        sentinel()
        val told = "VFC noturna: 20 ms (normal 50)\nRespiração no sono: 19,0 por minuto (normal 14,1)\nFrequência em repouso: 70 bpm (normal 55)\nSono: 4h 30m (normal 7h 30m em dias de trabalho)"
        assertEquals("Noite fora do normal" to told, says())
    }

    @Test
    fun `two nights in a row that are a little off are told on the second morning, with its numbers`() {
        RuntimeEnvironment.setQualifiers("+pt-rBR")
        clockReads(10)
        SentinelMorning.setEnabled(app, true)
        ordinaryNights(from = 85)
        night(at(1, 23), at(0, 6, 30), hrv = 43.0, breaths = 14.8)
        syncedUntil(now)
        sentinel()
        assertEquals(0, told())
        night(at(2, 23), at(1, 6, 30), hrv = 42.0, breaths = 14.7)
        sentinel()
        assertEquals("2 noites incomuns" to "VFC noturna: 43 ms (normal 50)\nRespiração no sono: 14,8 por minuto (normal 14,1)\nVá no seu ritmo hoje.", says())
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
