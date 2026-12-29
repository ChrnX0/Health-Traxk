package club.touchtech.openmemeband.ui

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.bluetooth.BluetoothManager
import android.content.Context
import android.media.AudioManager
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.backup.DriveBackup
import club.touchtech.openmemeband.backup.DriveBackupNotice
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.AutomationNotifier
import club.touchtech.openmemeband.features.PressureReminder
import club.touchtech.openmemeband.features.RestAlert
import club.touchtech.openmemeband.features.WristClock
import club.touchtech.openmemeband.health.BedtimeReminder
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.IrregularRhythmNotice
import club.touchtech.openmemeband.health.LifeModeStore
import club.touchtech.openmemeband.health.MorningNotification
import club.touchtech.openmemeband.health.OmronOwner
import club.touchtech.openmemeband.health.PersonalAlertNotifier
import club.touchtech.openmemeband.health.SentinelMorning
import club.touchtech.openmemeband.health.SleepBriefing
import club.touchtech.openmemeband.health.WorkoutGps
import club.touchtech.openmemeband.health.WristQuestionStore
import club.touchtech.openmemeband.health.putAlerts
import club.touchtech.openmemeband.health.putBreaths
import club.touchtech.openmemeband.health.putHrv
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.health.putOmron
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.health.putSummary
import club.touchtech.openmemeband.omron.OmronNotice
import club.touchtech.openmemeband.omron.OmronTrouble
import club.touchtech.openmemeband.protocol.activity.BandAlert
import club.touchtech.openmemeband.protocol.activity.BandAlertKind
import club.touchtech.openmemeband.protocol.activity.DailySummary
import club.touchtech.openmemeband.protocol.activity.LifeMode
import club.touchtech.openmemeband.protocol.activity.LifeModes
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.PersonalAlerts
import club.touchtech.openmemeband.protocol.activity.PressureWeek
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.WristQuestions.Question
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.messages.BatteryStatus
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.protocol.omron.OmronRecord
import club.touchtech.openmemeband.protocol.omron.PressureReading
import club.touchtech.openmemeband.protocol.rules.Action
import club.touchtech.openmemeband.protocol.rules.AutomationRule
import club.touchtech.openmemeband.protocol.rules.Screen
import club.touchtech.openmemeband.protocol.rules.Trigger
import club.touchtech.openmemeband.says
import club.touchtech.openmemeband.update.AfterUpdate
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * Every notification of the app, made by the app and laid out by Android. Of a text Android shows one line, even once the notification
 * is opened, unless the app says that there is more to it.
 */
class NotificationTextsTest : InTheMorning() {
    private val today get() = LocalDate.now().toEpochDay()
    private val tz get() = ZonedDateTime.now().offset.totalSeconds
    private val made = linkedMapOf<String, Notification>()

    /** Keeps the one notification that [post] makes. */
    private fun keep(name: String, post: () -> Unit) {
        val notifications = app.getSystemService(NotificationManager::class.java)
        notifications.cancelAll()
        post()
        assertTrue("nothing came: $name", await { shadowOf(notifications).size() > 0 })
        made[name] = shadowOf(notifications).allNotifications.single()
    }

    /**
     * Three months of nights that are much the same, then two short ones with the heart and the breath a little off, and the last one in pieces:
     * what is said of it is as long as it gets.
     */
    private fun nights() {
        for (back in 85L downTo 0) {
            val start = if (back < 2) "02:30" else "23:00"
            night(back, start to "06:30")
            if (back < 2) breath(back, start, 43.0, 14.8) else breath(back, start)
        }
        pieces(spo2 = 96)
        // Awake for a while already, or the night might not be over.
        val now = Instant.now().epochSecond / 60 * 60
        store.putMinutes(0, (now - 7_200..now step 60).map { MinuteSample(it, heartRate = 52) })
    }

    private fun pieces(spo2: Int) {
        val pieces = listOf("02:30" to "03:00", "03:20" to "04:00", "04:40" to "06:30").map { (from, to) -> HealthStore.Stage(at(from), at(to), SleepStage.LIGHT) }
        store.putSleep(HealthStore.Sleep(at("02:30"), at("06:30"), tz, 0, 180, 0, 0, null, 55, spo2, false), pieces, "pieces")
    }

    private fun breath(back: Long, start: String, hrv: Double = 48.0 + back % 5, breaths: Double = 13.8 + back % 4 * 0.2) {
        store.putHrv(HealthStore.Hrv(at(start, back), at("06:30", back), tz, hrv, 90, 90), "night$back")
        store.putBreaths(at(start, back), at("06:30", back), tz, breaths, "night$back")
    }

    /** At rest the heart was fast on the last [days]. */
    private fun restless(days: Int) {
        for (back in 40L downTo 0) store.putSummary(DailySummary(at("00:00", back), tz, restingHr = if (back < days) 70 else 54 + (back % 3).toInt()), at("08:00", back))
    }

    /** Of the last night everything is far off, and of the one before it nothing. */
    private fun fallingIll() {
        breath(1, "02:30")
        breath(0, "02:30", 20.0, 19.0)
        pieces(spo2 = 90)
        restless(1)
    }

    /** The night before was no better: there is every reason for an alert. */
    private fun twoBadDays() {
        breath(1, "02:30", 20.0, 19.0)
        restless(2)
    }

    private fun everyNotice() {
        // As long as the app lets one write it. Its hour has to come, one that is past waits for the next day.
        clockReads(8)
        WristQuestionStore.save(app, Question("q", "Tomou a creatina e os 2 litros de água antes do almoço hoje?", 9 * 60))
        keep("question") {
            clockReads(9)
            WristClock.check(app)
        }
        for (mode in LifeMode.entries) for (alarms in listOf(emptyList(), listOf(1))) keep("last day of $mode, alarms off: $alarms") {
            LifeModeStore.save(app, LifeModes.Period("$mode$alarms", mode, today - 3, today - 1, alarms = alarms.map { LifeModes.Off(it) }, sensors = true))
            WristClock.check(app)
        }
        for (ringer in listOf(AudioManager.RINGER_MODE_NORMAL, AudioManager.RINGER_MODE_SILENT)) {
            app.getSystemService(AudioManager::class.java).ringerMode = ringer
            keep("the band looks for the phone, ringer $ringer") { app.features.find.onBand(Incoming.FindPhone(start = true)) }
            app.features.find.onBand(Incoming.FindPhone(start = false))
        }
        for (screen in Screen.entries) keep("fast heart, $screen") {
            AutomationNotifier.offer(app, AutomationRule("r", Trigger.HeartHigh(150, 30), Action.Open(screen)), screen)
        }
        for (why in DriveBackup.Issue.entries) keep("no copy goes to Drive, $why") { DriveBackupNotice.tell(app, why) }
        for (model in OmronModel.entries) for (why in OmronTrouble.entries.filter { it.waitsForPerson }) keep("$model isn't read by itself, $why") {
            OmronNotice.tell(app, model, null)
            OmronNotice.tell(app, model, why)
        }
        keep("the app was updated") { AfterUpdate.tell(app) }
        // A warm-up of the longest exercise that is offered, and one more like it to come.
        val since = Instant.now().epochSecond - 60
        app.putSession(since, app.resources.getStringArray(R.array.exercise_names).maxBy { it.length } to "w12x102.5")
        keep("rest") { runBlocking { app.features.rests.ring(RestAlert.Rest(since, since, 0)) } }
        val week = app.features.pressureWeek
        for (taken in 0..1) {
            clockReads(9)
            if (taken > 0) {
                val reading = PressureReading(LocalDate.now().atTime(8, 10), 121, 78, 62, moved = false, irregular = false, cuffWell = true, wristWell = true)
                store.putOmron(listOf(OmronRecord(0, byteArrayOf(0), reading)), OmronOwner("5f1c09aa", 0))
            }
            week.keep(PressureReminder.Week(PressureWeek.Plan(LocalDate.now().minusDays(5), 6, LocalTime.of(10, 0), LocalTime.of(20, 0)), reminds = true))
            runBlocking { week.check().join() }
            keep("blood pressure, $taken of three measured") { clockReads(10) }
        }
        week.keep(null)
        clockReads(9)
        val evening = ZonedDateTime.now().withHour(21).withMinute(5)
        BedtimeReminder.set(app, true, 21 * 60, evening.minusHours(1))
        keep("bedtime") { BedtimeReminder.deliver(app, evening) }

        // Somebody who said to be ill is told nothing of such a night.
        LifeModeStore.periods(app).forEach { LifeModeStore.delete(app, it.id) }
        nights()
        MorningNotification.setEnabled(app, true)
        keep("morning") { MorningNotification.maybeNotifyLatestNight(app, store) }
        SleepBriefing.setEnabled(app, true)
        keep("sleep") { SleepBriefing.deliver(app) }
        SentinelMorning.setEnabled(app, true)
        keep("two nights a little off") { SentinelMorning.check(app, store) }
        fallingIll()
        for ((name, hrv) in listOf("everything but the HRV far off" to 50.0, "everything far off" to 20.0)) {
            breath(0, "02:30", hrv, 19.0)
            app.getSharedPreferences("sentinel_morning", Context.MODE_PRIVATE).edit(commit = true) { remove("last_day") }
            keep(name) { SentinelMorning.check(app, store) }
        }
        PersonalAlertNotifier.change(app) { PersonalAlertNotifier.Choices(PersonalAlerts.Kind.entries.toSet(), days = 2) }
        twoBadDays()
        keep("alert") { PersonalAlertNotifier.check(app, store) }
        // Many of them, the last one at the widest hours.
        val yesterday = LocalDate.now().minusDays(1).atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
        store.putAlerts((0L..11).map { BandAlert(BandAlertKind.IRREGULAR_RHYTHM, yesterday + it * 7_200 + 600, yesterday + it * 7_200 + 2_400, null, emptyList()) }, tz, band = 1)
        keep("irregular rhythm") { IrregularRhythmNotice.check(app, store) { _, _ -> } }
        assertEquals(PersonalAlerts.Kind.entries.size, made.getValue("alert").extras.getCharSequence(Notification.EXTRA_TEXT)!!.lines().size)
        assertEquals(app.getString(R.string.sentinel_morning_heading_two), made.getValue("two nights a little off").extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        for (name in listOf("everything far off", "everything but the HRV far off")) {
            assertEquals("three signals and the sleep: $name", 4, made.getValue(name).extras.getCharSequence(Notification.EXTRA_BIG_TEXT)!!.lines().size)
        }
    }

    private fun assertWhole(language: String) {
        RuntimeEnvironment.setQualifiers("+$language-w384dp-h832dp-notnight-xhdpi")
        everyNotice()
        val cut = made.cutTexts(app)
        assertEquals(cut.joinToString("\n"), 0, cut.size)
        val texts = made.mapValues { it.value.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString() }
        assertEquals("a dot after a full stop, which ends up alone at the start of a line", emptyMap<String, String>(), texts.filterValues { ". ·" in it })
    }

    @Test
    fun `an opened notification says all of it in Portuguese`() = assertWhole("pt-rBR")

    @Test
    fun `an opened notification says all of it in English`() = assertWhole("en-rUS")

    /** The measure itself: a text with no style ends with its line, and one with it after the ten that Android has room for. */
    @Test
    fun `what Android leaves out of a notification is found`() {
        RuntimeEnvironment.setQualifiers("+pt-rBR-w384dp-h832dp-notnight-xhdpi")
        fun words(n: Int) = List(n) { "palavra" }.joinToString(" ")
        fun cut(n: Int, tell: NotificationCompat.Builder.(String) -> NotificationCompat.Builder) =
            mapOf("$n words" to NotificationCompat.Builder(app, "any").setSmallIcon(R.drawable.ic_stat_band).setContentTitle("Um título").tell(words(n)).build()).cutTexts(app)
        assertEquals(emptyList<String>(), cut(2) { setContentText(it) })
        assertEquals(12, cut(12) { setContentText(it) }.size)
        assertEquals(emptyList<String>(), cut(30) { says(it) })
        assertEquals(12, cut(60) { says(it) }.size)
    }

    /** So that the next one that the app learns to make is whole as well. */
    @Test
    fun `only one place writes the text of a notification`() {
        val writers = File("src/main/kotlin").walk().filter { it.extension == "kt" && "setContentText(" in it.readText() }
        assertEquals(listOf("Notices.kt"), writers.map { it.name }.toList())
    }
}

/** The notification that stays while the app keeps the band connected, made by the real service. */
class LastingNotificationTextsTest : RealUse() {
    private val made = linkedMapOf<String, Notification>()

    @After
    fun noGps() {
        WorkoutGps.users.value = emptySet()
    }

    private fun title() = shadowOf(app.getSystemService(NotificationManager::class.java)).getNotification(1)?.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()

    /** Waits until the notification has [title], and keeps it. */
    private fun keep(language: String, title: Int) {
        assertTrue("${title()} instead of ${app.getString(title)}", await { title() == app.getString(title) })
        made["$language, ${title()}"] = shadowOf(app.getSystemService(NotificationManager::class.java)).getNotification(1)
    }

    @Test
    fun `the lasting notification says all of it once opened`() {
        val bluetooth = shadowOf(app.getSystemService(BluetoothManager::class.java).adapter)
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        band.battery = BatteryStatus(100, true)
        use()
        for (language in listOf("pt-rBR", "en-rUS")) {
            RuntimeEnvironment.setQualifiers("+$language-w384dp-h832dp-notnight-xhdpi")
            band.carryAway()
            keep(language, R.string.notif_waiting)
            bluetooth.setEnabled(false)
            app.bandManager.nudge()
            keep(language, R.string.notif_bluetooth_off)
            bluetooth.setEnabled(true)
            band.turnOn()
            app.bandManager.nudge()
            connected()
            keep(language, R.string.notif_connected)
            WorkoutGps.users.value = setOf(WorkoutGps(app, app.features.scope) {})
            keep(language, R.string.notif_workout_gps)
            WorkoutGps.users.value = emptySet()
            keep(language, R.string.notif_connected)
        }
        val cut = made.cutTexts(app)
        assertEquals(cut.joinToString("\n"), 0, cut.size)
    }
}
