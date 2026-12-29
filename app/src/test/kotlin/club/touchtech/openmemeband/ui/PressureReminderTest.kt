package club.touchtech.openmemeband.ui

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Pressure
import club.touchtech.openmemeband.RouteRequest
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.PressureReminder
import club.touchtech.openmemeband.features.PressureReminder.Week
import club.touchtech.openmemeband.health.FakeHealthConnect
import club.touchtech.openmemeband.health.HealthConnectAccess
import club.touchtech.openmemeband.health.HealthConnectExport
import club.touchtech.openmemeband.health.OmronOwner
import club.touchtech.openmemeband.health.putOmron
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.activity.PressureWeek
import club.touchtech.openmemeband.protocol.activity.PressureWeek.Plan
import club.touchtech.openmemeband.protocol.omron.OmronRecord
import club.touchtech.openmemeband.protocol.omron.PressureReading
import club.touchtech.openmemeband.ui.components.ScreenClock
import club.touchtech.openmemeband.ui.nav.Route
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.ExecutorService
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.util.ReflectionHelpers

/**
 * A week of measuring the blood pressure under way: at the hours that were chosen the phone and the wrist ask for what is still to be measured then, once,
 * and for no longer than it is of use.
 */
class PressureReminderTest : RealUse() {
    private val notices get() = app.getSystemService(NotificationManager::class.java)
    private val alarms get() = shadowOf(app.getSystemService(AlarmManager::class.java))
    private val reminder get() = app.features.pressureWeek
    private val today get() = HomePressure.day(LocalDateTime.now())

    @Before
    fun getReady() {
        TourHealthConnect.turnOn(app)
        ShadowAlarmManager.setCanScheduleExactAlarms(true) // as from Android 13 on
    }

    @After
    fun forgetHealthConnect() {
        connect = null
        ScreenClock.millis = System::currentTimeMillis
    }

    private fun plan(morning: String = "07:00", evening: String = "20:00", from: LocalDate = today, days: Int = 5) =
        Plan(from, days, LocalTime.parse(morning), LocalTime.parse(evening))

    /** The person makes a plan at that hour, which is worked out by then, and puts the phone away. */
    private fun begins(hour: Int = 6, minute: Int = 50, reminds: Boolean = true, chosen: () -> Plan = { plan() }) {
        atHour(hour, minute)
        use()
        reminder.keep(Week(chosen(), reminds))
        leave()
    }

    /** The person's own monitor measured at these hours of today, and is read now. */
    private fun measures(vararg times: String, moved: Boolean = false, day: LocalDate = LocalDate.now()) {
        val readings = times.map { PressureReading(day.atTime(LocalTime.parse(it)), 121, 78, 62, moved, irregular = false, cuffWell = true, wristWell = true) }
        app.features.health.store.putOmron(readings.mapIndexed { i, it -> OmronRecord(i, byteArrayOf(i.toByte()), it) }, OmronOwner("5f1c09aa", 0))
    }

    /** The app of a monitor writes to Health Connect what it measured at these hours of today. */
    private fun theirs(vararg times: String) = runBlocking<Unit> {
        connect!!.from("jp.co.omron.healthcare.omron_connect") {
            insertRecords(
                times.map {
                    val at = LocalDate.now().atTime(LocalTime.parse(it)).atZone(ZoneId.systemDefault()).toInstant()
                    BloodPressureRecord(at, null, Metadata.manualEntry(it, 1), Pressure.millimetersOfMercury(121.0), Pressure.millimetersOfMercury(78.0))
                },
            )
        }
    }

    private fun alarm(): ShadowAlarmManager.ScheduledAlarm? =
        alarms.scheduledAlarms.singleOrNull { shadowOf(it.operation).savedIntent.component?.className == PressureReminder.Receiver::class.java.name }

    /** By the clock on the wall, give or take what the two clocks went apart since it was set. */
    private fun assertWakesAt(time: LocalDateTime) {
        fun rings() = alarm()?.let { LocalDateTime.now().plus(Duration.ofMillis(it.triggerAtMs - SystemClock.elapsedRealtime())) }
        assertTrue("wakes the phone up at ${rings()} and not at $time", await { rings()?.let { Duration.between(time, it).abs() < Duration.ofMinutes(2) } == true })
        val exact = alarm()!!.run { type == AlarmManager.ELAPSED_REALTIME_WAKEUP && isAllowWhileIdle && windowLengthMs == ShadowAlarmManager.WINDOW_EXACT }
        assertTrue("waits for the phone to be picked up", exact)
    }

    private fun assertNothingRings() = assertTrue("something would still wake the phone up", await { alarm() == null })

    /** The phone lies there until its alarm rings, at the hour of the plan. */
    private fun rings() {
        val alarm = alarm()
        assertNotNull("nothing wakes the phone up", alarm)
        val now = LocalDateTime.now()
        later(Duration.between(now, PressureWeek.next(reminder.week.value!!.plan, now)!!.at).toMinutes().toInt() + 1)
        rings(alarm!!)
    }

    private fun rings(alarm: ShadowAlarmManager.ScheduledAlarm) {
        ShadowSystemClock.simulateDeepSleep(Duration.ofMillis(alarm.triggerAtMs - SystemClock.elapsedRealtime()))
        alarms.fireAlarm(alarm)
    }

    /** That much time goes by with the phone asleep, and then it wakes up for something else. */
    private fun sleeps(minutes: Int) {
        ShadowSystemClock.simulateDeepSleep(Duration.ofMinutes(minutes.toLong()))
        later(minutes)
        pass(Duration.ofSeconds(61))
    }

    private fun onPhone() = shade().filter { it.startsWith(NAME) }

    private fun onWrist() = band.notices.values.filter { it.app == app.packageName }.map { "${it.title} | ${it.body}".replace('\u00a0', ' ') }

    private fun buzzes() = band.commands.count { it == "7/0" }

    private fun notice(): Notification = shadowOf(notices).allNotifications.single { it.extras.getCharSequence(Notification.EXTRA_TITLE).toString() == NAME }

    /** The wrist is told after the phone. */
    private fun assertTold(says: String, phone: Boolean = true, wrist: Boolean = true) {
        val said = listOf("$NAME | $says $HOW")
        await { (if (wrist) onWrist() else onPhone()) == said }
        assertEquals("on the wrist", if (wrist) said else emptyList<String>(), onWrist())
        assertEquals("on the phone", if (phone) said else emptyList<String>(), onPhone())
    }

    private fun assertNothingTold() {
        settle(1_500)
        assertEquals(emptyList<String>(), onPhone() + onWrist())
        assertEquals("told and taken back", 0, buzzes())
    }

    private fun assertTakenBack() = assertTrue("still there: ${onPhone()}, ${onWrist()}", await { (onPhone() + onWrist()).isEmpty() })

    private fun carriedAway() {
        band.carryAway()
        assertTrue("the phone never noticed", await { app.bandManager.link.value !is LinkState.Connected })
    }

    private fun broughtBack() {
        band.turnOn()
        connected()
    }

    @Test
    fun `at its hour the phone and the wrist ask for the three of the morning, once`() {
        begins()
        assertWakesAt(today.atTime(7, 0))
        assertNothingTold()
        rings()
        assertTold(MORNING)
        assertWakesAt(today.atTime(20, 0))
        app.features.onClockChanged()
        settle(1_500)
        assertTold(MORNING)
        assertEquals("buzzes on the wrist", 1, buzzes())
    }

    /** Closed, a notification has one line under its title, and large letters cut it. */
    @Test
    fun `what is to be done is read with any size of letters, also while it is closed`() {
        RuntimeEnvironment.setQualifiers("+w384dp-h832dp-xhdpi")
        begins()
        rings()
        assertTold(MORNING)
        val seen = listOf(1f, 1.3f, 1.5f, 2f).associateWith { letters ->
            RuntimeEnvironment.setFontScale(letters)
            notice().cutTexts(app, opened = false).filter { "Dia" in it }.map { it.substringAfter("ends at ") }
        }
        assertEquals("not even the largest letters cut it: nothing was tried", 1, seen.getValue(2f).size)
        assertEquals(emptyMap<Float, List<String>>(), seen.filterValues { all -> all.any { !it.startsWith("\"Meça três vezes.") } })
    }

    @Test
    fun `in the evening it says so, and which of the days it is`() {
        begins(19, 50) { plan(from = today.minusDays(1), days = 4) }
        rings()
        assertTold("Meça três vezes. Dia 2 de 4, à noite.")
        assertWakesAt(today.plusDays(1).atTime(7, 0))
    }

    /** Whoever works at night measures before going to bed as well. */
    @Test
    fun `an evening that ends after midnight is still of the day before`() {
        begins(0, 20) { plan(evening = "00:30") }
        assertWakesAt(today.plusDays(1).atTime(0, 30))
        rings()
        assertTold("Meça três vezes. Dia 1 de 5, à noite.")
    }

    @Test
    fun `it tells like any reminder, and only to whoever unlocked the phone`() {
        begins()
        rings()
        assertTold(MORNING)
        val notice = notice()
        assertEquals(MORNING, notice.extras.getCharSequence(Notification.EXTRA_TEXT).toString().replace('\u00a0', ' '))
        assertEquals(Notification.VISIBILITY_PRIVATE, notice.visibility)
        assertEquals(Notification.CATEGORY_REMINDER, notice.category)
        assertTrue("stays after a tap", notice.flags and Notification.FLAG_AUTO_CANCEL != 0)
        val channel = notices.getNotificationChannel(notice.channelId)
        assertEquals(listOf(NotificationManager.IMPORTANCE_DEFAULT, "Semana de medidas da pressão"), listOf(channel.importance, channel.name))
    }

    /** The app looks again whenever something was measured or the clock changed. */
    @Test
    fun `whoever put it away isn't told again that morning`() {
        begins()
        rings()
        assertTold(MORNING)
        notices.activeNotifications.filter { it.notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString() == NAME }.forEach { notices.cancel(it.tag, it.id) }
        assertEquals("still in the shade", emptyList<String>(), onPhone())
        app.features.onClockChanged()
        settle(1_500)
        assertEquals(emptyList<String>(), onPhone())
        assertEquals("buzzes on the wrist", 1, buzzes())
    }

    @Test
    fun `whoever has measured by then is left alone`() {
        begins()
        measures("06:40", "06:42", "06:44")
        rings()
        assertNothingTold()
        assertWakesAt(today.atTime(20, 0))
    }

    @Test
    fun `whoever has begun by then is told how many are left, also at another hour chosen for later`() {
        begins()
        measures("06:40")
        rings()
        assertTold("Faltam 2 medidas. Dia 1 de 5, de manhã.")
        app.features.onClockChanged()
        settle(1_500)
        assertTold("Faltam 2 medidas. Dia 1 de 5, de manhã.")
        reminder.keep(Week(plan(morning = "07:30"), true))
        assertTakenBack()
        measures("07:00")
        assertWakesAt(today.atTime(7, 30))
        rings()
        assertTold("Falta 1 medida. Dia 1 de 5, de manhã.")
        assertEquals("buzzes on the wrist", 2, buzzes())
    }

    @Test
    fun `the first measurement takes it back for good`() {
        begins()
        rings()
        assertTold(MORNING)
        measures("07:00")
        assertTakenBack()
        app.features.onClockChanged()
        settle(1_500)
        closedByAndroid()
        connected()
        settle(1_500)
        assertEquals(emptyList<String>(), onPhone() + onWrist())
        assertEquals("buzzes on the wrist", 1, buzzes())
    }

    @Test
    fun `one from a monitor whose clock is fast takes it back as well`() {
        begins()
        rings()
        assertTold(MORNING)
        measures("07:20")
        assertTakenBack()
    }

    @Test
    fun `one that the monitor says went wrong takes nothing back`() {
        begins()
        rings()
        assertTold(MORNING)
        measures("07:00", moved = true)
        settle(1_500)
        assertTold(MORNING)
    }

    @Test
    fun `what another app wrote to Health Connect by then counts, and what it writes later takes it back`() {
        begins()
        theirs("06:40")
        rings()
        assertTold("Faltam 2 medidas. Dia 1 de 5, de manhã.")
        theirs("07:00")
        waitFor { app.features.health.readOthers(minGapSeconds = 0) }
        assertTakenBack()
    }

    /** An app that isn't open needs a permission of its own to read there. Without it every kind of record would be told as one that couldn't be read. */
    @Test
    fun `without leave to read while closed it goes by what the app knows, and asks for nothing more`() {
        begins()
        theirs("06:40")
        connect!!.permissions.replaceGrantedPermissions(HealthConnectExport.PERMISSIONS - HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND)
        connect!!.closed = true
        rings()
        assertTold(MORNING)
        assertEquals(emptySet<String>(), app.features.health.others.state.value.failed)
    }

    @Test
    fun `what another app writes while the page is open counts there too`() {
        begins()
        System.currentTimeMillis().let { ScreenClock.millis = { it } } // so that no minute that goes by has the page look again
        comeBack()
        go(Route.OtherAppMetric("pressure"))
        assertSees("Hoje, 07:00")
        theirs("06:40")
        waitFor { app.features.health.readOthers(minGapSeconds = 0) }
        assertSees("Agora: faltam 2 medidas.")
    }

    @Test
    fun `a Health Connect that doesn't answer doesn't keep it from being told`() {
        begins()
        connect!!.silent = true
        rings()
        assertTold(MORNING)
    }

    @Test
    fun `whoever chooses the hours after the first of them isn't told of that one`() {
        begins(8, 0)
        assertWakesAt(today.atTime(20, 0))
        assertNothingTold()
        app.features.onClockChanged()
        closedByAndroid()
        connected()
        assertNothingTold()
    }

    @Test
    fun `another hour for the evening changes nothing of what was told for the morning`() {
        begins()
        rings()
        assertTold(MORNING)
        reminder.keep(Week(plan(evening = "21:00"), true))
        assertWakesAt(today.atTime(21, 0))
        assertTold(MORNING)
        assertEquals("buzzes on the wrist", 1, buzzes())
        measures("07:00")
        assertTakenBack()
    }

    @Test
    fun `a week that begins tomorrow asks for nothing today`() {
        begins(6, 50) { plan(from = today.plusDays(1)) }
        assertWakesAt(today.plusDays(1).atTime(7, 0))
        later(11)
        app.features.onClockChanged()
        assertNothingTold()
        assertWakesAt(today.plusDays(1).atTime(7, 0))
    }

    @Test
    fun `after the last evening nothing rings any more`() {
        begins(19, 50) { plan(from = today.minusDays(3), days = 4) }
        rings()
        assertTold("Meça três vezes. Dia 4 de 4, à noite.")
        assertNothingRings()
        app.features.onClockChanged()
        settle(1_500)
        assertNothingRings()
    }

    @Test
    fun `ended, what was told leaves and nothing rings`() {
        begins()
        rings()
        assertTold(MORNING)
        reminder.keep(null)
        assertTakenBack()
        assertNothingRings()
        closedByAndroid()
        connected()
        assertNull(reminder.week.value)
        assertNothingRings()
    }

    @Test
    fun `without reminders the week goes on and nobody is asked`() {
        begins(reminds = false)
        settle(1_500)
        assertNothingRings()
        later(11)
        app.features.onClockChanged()
        assertNothingTold()
        reminder.keep(reminder.week.value!!.copy(reminds = true))
        assertWakesAt(today.atTime(20, 0))
        assertNothingTold()
        reminder.keep(reminder.week.value!!.copy(reminds = false))
        assertNothingRings()
        closedByAndroid()
        connected()
        assertEquals("it reminds since Android closed the app", false, reminder.week.value?.reminds)
        assertNothingRings()
    }

    @Test
    fun `without its reminders what was told leaves`() {
        begins()
        rings()
        assertTold(MORNING)
        reminder.keep(reminder.week.value!!.copy(reminds = false))
        assertTakenBack()
    }

    @Test
    fun `an hour that came while the app was closed is told once it is back, as long as the morning lasts`() {
        begins()
        closedByAndroid { later(90) }
        connected()
        assertTold(MORNING)
        assertWakesAt(today.atTime(20, 0))
    }

    @Test
    fun `a morning that is over by then is told no more`() {
        begins(11, 20) { plan(morning = "11:30") }
        closedByAndroid { later(50) }
        connected()
        assertNothingTold()
        assertWakesAt(today.atTime(20, 0))
    }

    @Test
    fun `it is told once, also if Android closes the app, and still leaves with the first measurement`() {
        begins()
        rings()
        assertTold(MORNING)
        closedByAndroid()
        connected()
        settle(1_500)
        assertTold(MORNING)
        assertEquals("buzzes on the wrist", 1, buzzes())
        measures("07:00")
        assertTakenBack()
    }

    /** The phone was off since then. */
    @Test
    fun `that yesterday's morning was told says nothing of today's`() {
        begins { plan(from = today.minusDays(1)) }
        closedByAndroid {
            app.getSharedPreferences("pressure_week", Context.MODE_PRIVATE).edit().putString("told", "${today.minusDays(1)}/MORNING").putInt("left", 3).commit()
            later(11)
        }
        connected()
        assertTold("Meça três vezes. Dia 2 de 5, de manhã.")
    }

    @Test
    fun `out of reach, the wrist is told once it is back`() {
        begins()
        carriedAway()
        rings()
        assertTold(MORNING, wrist = false)
        broughtBack()
        assertTold(MORNING)
    }

    @Test
    fun `out of reach, the wrist isn't told of what was measured meanwhile`() {
        begins()
        carriedAway()
        rings()
        assertTold(MORNING, wrist = false)
        measures("07:00")
        assertTakenBack()
        broughtBack()
        assertNothingTold()
    }

    @Test
    fun `once the morning is over it leaves by itself`() {
        begins(11, 20) { plan(morning = "11:30") }
        rings()
        assertTold(MORNING)
        val left = Duration.ofMillis(notice().timeoutAfter).toMinutes()
        assertTrue("the phone's stays for $left minutes", left in 27..30)
        sleeps(15)
        assertTold(MORNING)
        sleeps(15)
        assertTakenBack()
    }

    @Test
    fun `it does so also after Android closed the app`() {
        begins(11, 20) { plan(morning = "11:30") }
        rings()
        assertTold(MORNING)
        closedByAndroid()
        connected()
        assertTold(MORNING)
        sleeps(30)
        assertTakenBack()
    }

    @Test
    fun `the evening's takes the place of the morning's`() {
        begins { plan(from = today.minusDays(1)) }
        rings()
        assertTold("Meça três vezes. Dia 2 de 5, de manhã.")
        atHour(20, 5) // of the same day or of the one before
        await { onWrist().any { "à noite" in it } }
        assertTold("Meça três vezes. Dia ${LocalDate.now().toEpochDay() - reminder.week.value!!.plan.from.toEpochDay() + 1} de 5, à noite.")
    }

    @Test
    fun `the morning's leaves also with an evening that has all it takes`() {
        begins { plan(from = today.minusDays(1)) }
        rings()
        assertTold("Meça três vezes. Dia 2 de 5, de manhã.")
        for (back in 0L..1L) measures("19:40", "19:42", "19:44", day = today.minusDays(back))
        atHour(20, 5)
        assertTakenBack()
        assertEquals("buzzes on the wrist", 1, buzzes())
    }

    /** The hours are those of the clock on the wall, wherever it is. */
    @Test
    fun `where it is earlier again, it is told at its hour there`() {
        begins()
        rings()
        assertTold(MORNING)
        later(-120)
        app.features.onClockChanged()
        assertTakenBack()
        assertWakesAt(today.atTime(7, 0))
        rings()
        assertTold(MORNING)
        assertEquals("buzzes on the wrist", 2, buzzes())
    }

    @Test
    fun `an alarm that rings a moment early waits for the hour`() {
        begins()
        assertWakesAt(today.atTime(7, 0))
        rings(alarm()!!)
        assertNothingTold()
        rings()
        assertTold(MORNING)
    }

    @Test
    fun `where the phone shows no notices the wrist is told all the same`() {
        shadowOf(notices).setNotificationsEnabled(false)
        begins()
        rings()
        assertTold(MORNING, phone = false)
        measures("07:00")
        assertTakenBack()
    }

    @Test
    fun `a tap on it opens the page of the blood pressure, on the phone and on the wrist`() {
        begins()
        registered() // only then does Android let the wrist open a page
        rings()
        assertTold(MORNING)
        shadowOf(app).clearNextStartedActivities()
        band.openOnPhone(band.notices.keys.single())
        assertTrue("the wrist opens nothing", await { shadowOf(app).nextStartedActivity?.action == RouteRequest.PRESSURE })
        comeBack()
        openFrom(Intent(shadowOf(notice().contentIntent).savedIntent))
        assertSees("Como medir em casa")
    }

    /** Android lets the phone go back to sleep as soon as the alarm's receiver is done. */
    @Test
    fun `the phone stays awake until the buzz is on its way`() {
        begins()
        val alarm = alarm()!!
        ShadowSystemClock.simulateDeepSleep(Duration.ofMillis(alarm.triggerAtMs - SystemClock.elapsedRealtime()))
        later(11)
        val writer = ReflectionHelpers.getField<ExecutorService>(app.bandManager.connection, "writer")
        var asked = false
        connect!!.onCall = {
            if (!asked) {
                asked = true
                Thread.sleep(1_000) // Health Connect takes a while to answer
                writer.execute { Thread.sleep(300) } // and by then the link is still busy with something else
            }
        }
        assertEquals("buzzes on the wrist when the receiver was done", 1, buzzesOnceDone(shadowOf(alarm.operation).savedIntent))
    }

    @Test
    fun `the week outlives the app, and one that makes no sense is none`() {
        begins()
        val week = Week(plan(), true)
        assertEquals(week, reminder.week.value)
        closedByAndroid()
        assertEquals(week, reminder.week.value)
        connected()
        val file = app.getSharedPreferences("pressure_week", Context.MODE_PRIVATE)
        val whole = file.all
        assertEquals("the plan isn't where this test spoils it", setOf("from", "days", "morning", "evening", "reminds"), whole.keys - setOf("told", "left"))
        for ((name, value) in listOf("days" to 0, "days" to 8, "morning" to 20 * 60, "evening" to 7 * 60, "morning" to 5_000, "from" to "yesterday")) {
            open()
            closedByAndroid {
                file.edit().run { if (value is Int) putInt(name, value) else putString(name, "$value") }.commit()
            }
            assertNull("$name is $value", reminder.week.value)
            connected()
            assertNothingRings()
            file.edit().run { (whole[name] as? Int)?.let { putInt(name, it) } ?: putLong(name, whole[name] as Long) }.commit()
        }
    }

    private companion object {
        const val NAME = "Medir a pressão"
        const val MORNING = "Meça três vezes. Dia 1 de 5, de manhã."
        const val HOW = "Antes, sente-se e descanse 5 minutos. Espere 2 minutos entre uma medida e outra."

        /** The Health Connect of the app under test, there from the moment the app starts. */
        private var connect: FakeHealthConnect? = null

        @BeforeClass
        @JvmStatic
        fun ownHealthConnect() {
            HealthConnectAccess.replacement = { connect ?: FakeHealthConnect().also { connect = it } }
        }
    }
}
