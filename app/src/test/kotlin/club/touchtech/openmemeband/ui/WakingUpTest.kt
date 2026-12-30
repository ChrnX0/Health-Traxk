package club.touchtech.openmemeband.ui

import android.os.SystemClock
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.airsense.AirSenseReader
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.BandSleep
import club.touchtech.openmemeband.data.DelayClock
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthHub
import club.touchtech.openmemeband.health.SleepSignalStore
import club.touchtech.openmemeband.health.bandKey
import club.touchtech.openmemeband.health.cpapNights
import club.touchtech.openmemeband.health.sleeps
import club.touchtech.openmemeband.lastSeen
import club.touchtech.openmemeband.protocol.activity.WearLog
import club.touchtech.openmemeband.ui.components.ScreenClock
import club.touchtech.openmemeband.ui.today.formatMinutes
import kotlinx.coroutines.async
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.shadows.ShadowSystemClock
import java.io.File
import java.time.Duration
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

/**
 * A phone nobody touches sleeps, and delay() stands still with it. Whatever the app counts that way is as old as the night in the
 * morning, unless it looks at a clock that goes on or at the person who has just come back.
 */
class WakingUpTest : RealUse() {
    private val syncer get() = app.features.health.syncer
    private val link get() = app.bandManager.link.value

    /** 7 h 25 min asleep, up half an hour ago. */
    private fun sleepWell() {
        band.memory.sleep = listOf(BandSleep(System.currentTimeMillis() / 1000 - 8 * 3600, listOf(1 to 60, 2 to 90, 1 to 120, 3 to 60, 0 to 5, 1 to 115)))
    }

    private fun morning() {
        atHour(8)
        use()
        assertTrue("no sync after the login: ${syncer.status.value}", await { syncer.status.value.lastSyncMillis != null })
        leave()
        sleepWell()
        asleep(hours = 8)
    }

    private fun assertNightArrives() = assertTrue("${syncer.status.value}, asked ${band.commands.takeLast(8)}", await { app.features.health.store.sleeps(0, Long.MAX_VALUE).isNotEmpty() })

    @Test
    fun `last night is on the screen when the app is opened in the morning`() {
        morning()
        comeBack()
        assertNightArrives()
        assertSees(formatMinutes(7 * 60 + 25).replace('\u00a0', ' '))
    }

    /** The app wasn't running, and finds the band with someone already looking at the day. */
    @Test
    fun `last night doesn't wait for the settings of a band that is found with the app open`() {
        atHour(8)
        sleepWell()
        use()
        assertNightArrives()
        assertSees(formatMinutes(7 * 60 + 25).replace('\u00a0', ' '))
        // The last of the settings, which are read one by one.
        assertTrue("${band.commands}", await { "8/78" in band.commands })
        assertTrue("${band.commands}", band.commands.indexOf("8/1") < band.commands.indexOf("8/78"))
    }

    @Test
    fun `last night arrives without opening the app`() {
        morning()
        assertNightArrives()
    }

    /** The phone is woken up for it, and sleeps again as soon as the work says it is done. */
    @Test
    fun `the sync at waking time isn't done before the night is in`() {
        morning()
        band.answerMs = 400
        val sync = app.features.scope.async { app.features.health.syncNearWake() }
        assertTrue("${syncer.status.value}", await { sync.isCompleted })
        assertTrue("done, and still fetching: ${syncer.status.value}", app.features.health.store.sleeps(0, Long.MAX_VALUE).isNotEmpty())
    }

    /** Whether the sync that comes some seconds after a login is over. */
    private val loginSynced
        get() = HealthHub::class.java.getDeclaredField("loginSynced").apply { isAccessible = true }.getBoolean(app.features.health)

    /** The app is closed, the phone awake, and nothing is due: it synced a moment ago. */
    private fun lieDown() {
        atHour(7)
        use()
        assertTrue("no sync after the login: ${syncer.status.value}", await { syncer.status.value.lastSyncMillis != null })
        leave()
        band.sleep(true)
        assertTrue("the band wasn't heard: ${app.features.bandState.state.value}", await { app.features.bandState.state.value?.asleep == false })
    }

    /** All the band has said is that it wants to know about the phone. That can be someone who lies still, until it has gone on for a while. */
    private fun fallAsleep() {
        lieDown()
        ShadowSystemClock.advanceBy(Duration.ofMinutes(15))
    }

    /** The night is there within a minute, which is before any other sync is due. What the band sends by itself is lost on the way. */
    private fun assertWakingUpIsHeard() {
        band.bedtime.handsOver = false
        sleepWell()
        band.sleep(false)
        var seconds = 0
        val arrived = await {
            if (seconds++ < 60) ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
            app.features.health.store.sleeps(0, Long.MAX_VALUE).isNotEmpty()
        }
        assertTrue("${syncer.status.value}, asked ${band.commands.takeLast(8)}", arrived)
    }

    @Test
    fun `last night arrives when the band says that its wearer woke up`() {
        fallAsleep()
        assertWakingUpIsHeard()
    }

    @Test
    fun `last night arrives like that although the band was out of reach for a while`() {
        fallAsleep()
        band.carryAway()
        assertTrue("$link", await { link !is LinkState.Connected })
        band.turnOn()
        connected()
        assertTrue("no sync after the login: ${syncer.status.value}", await { loginSynced })
        assertWakingUpIsHeard()
    }

    /** The band hands it over by itself. The app only asks some seconds later. */
    @Test
    fun `last night is here before the app asks for it`() {
        fallAsleep()
        sleepWell()
        band.deafTo += "8/3"
        val before = band.commands.size
        band.sleep(false)
        assertNightArrives()
        assertTrue("the band doesn't know that the app has it: ${band.commands.drop(before)}", await { "8/5" in band.commands.drop(before) })
    }

    /** They dozed off once more within that hour, with the wrist too restless for the band to say anything of it. */
    @Test
    fun `the night that the band closes an hour later is here without anyone asking for it`() {
        fallAsleep()
        assertWakingUpIsHeard()
        band.bedtime.handsOver = true
        assertTrue("the sync goes on: ${syncer.status.value}", await { !syncer.status.value.running })
        val night = band.memory.sleep.single()
        val whole = night.copy(stages = night.stages + (0 to 10) + (1 to 15))
        band.memory.sleep = listOf(whole)
        // Whatever sync comes in that hour gets no file, so only the band's own doing can bring this one.
        band.deafTo += "8/3"
        val before = band.commands.size
        val arrived = await { app.features.health.store.sleeps(0, Long.MAX_VALUE).any { it.lightMin == 60 + 120 + 115 + 15 } }
        assertTrue("${app.features.health.store.sleeps(0, Long.MAX_VALUE)}, asked ${band.commands.drop(before)}", arrived)
    }

    /** Reading all the files again keeps the store for itself, for a minute or more with years of data. */
    @Test
    fun `a sync waits for the store as long as that takes`() {
        useAtRest()
        assertTrue("no sync after the login: ${syncer.status.value}", await { syncer.status.value.lastSyncMillis != null && !syncer.status.value.running })
        sleepWell()
        val before = band.commands.size
        band.answerMs = 1_000
        syncer.sync(background = true)
        assertTrue("asked ${band.commands.drop(before)}", await { "8/2" in band.commands.drop(before) })
        val held = CountDownLatch(1)
        val free = CountDownLatch(1)
        thread { app.features.health.store.tx { held.countDown(); free.await() } }
        try {
            held.await()
            assertTrue("asked ${band.commands.drop(before)}", await { "8/3" in band.commands.drop(before) })
            // A file that doesn't come is waited for less than that.
            repeat(30) {
                DelayClock.giveTime(500)
                settle(180)
            }
            assertTrue("it didn't wait: ${syncer.status.value}", syncer.status.value.running)
        } finally {
            free.countDown()
        }
        assertTrue("${syncer.status.value}", await { !syncer.status.value.running })
        assertEquals("1 of 1 files", syncer.status.value.lastResult)
    }

    /** Kept to compare it with the night that the band wrote down. The phone slept too, so nothing on it noticed the time go by. */
    @Test
    fun `when they fell asleep is kept as it was, not as the phone found out`() {
        lieDown()
        val key = app.lastSeen.value.value.bandKey!!
        fun said() = SleepSignalStore.list(app, key)
        // The real clock can't be moved, so this night begins before what was noted until now. There is only that they were up, and
        // no more to come: the quarter of an hour that makes it sleep goes by with the phone asleep.
        assertTrue("nothing was noted", await { said().isNotEmpty() })
        File(app.filesDir, "sleep_signal_log.json").delete()
        asleep(hours = 3, minutes = 15)
        band.sleep(false)
        val told = await { said().map { it.event } == listOf(WearLog.Event.ON, WearLog.Event.OFF) }
        assertTrue("${said()}", told)
        assertEquals(3 * 3_600.0, said().let { (on, off) -> off.at - on.at }.toDouble(), 60.0)
    }

    @Test
    fun `the band isn't asked again for each thing it says while its wearer is up`() {
        fallAsleep()
        assertWakingUpIsHeard()
        val before = band.commands.size
        band.charge(true)
        assertTrue("not heard", await { app.features.bandState.state.value?.charging == true })
        repeat(20) {
            ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
            DelayClock.giveTime(100)
        }
        assertFalse("asked ${band.commands.drop(before)}", "8/1" in band.commands.drop(before))
    }

    private var bedside: Bedside? = null

    /** They sleep with a CPAP that this phone reads, and nothing was on it yet when it was paired. */
    private fun withCpap(): Bedside = Bedside(app).also {
        bedside = it
        val paired = it.pairing()
        assertTrue("never paired", await { paired.isCompleted && it.reader.state.value.step == null })
        assertNull(paired.getCompleted())
        assertEquals(emptyList<LocalDate>(), cpapNights())
    }

    private fun cpapNights() = app.features.health.store.cpapNights(LocalDate.MIN, LocalDate.MAX).map { it.evening }

    @After
    fun putAway() {
        bedside?.takeAway()
    }

    /** The machine may still be on when the band says it, and the phone looks again some minutes later. */
    @Test
    fun `last night of the CPAP arrives when the band says that its wearer woke up`() {
        fallAsleep()
        val bedside = withCpap()
        bedside.slept(ago = 0)
        bedside.machine.treating = true
        bedside.goBy(minutes = 400)
        val visits = bedside.machine.visits
        band.sleep(false)
        assertTrue("nobody looked for it", await { bedside.machine.visits > visits && bedside.reader.state.value.step == null })
        assertEquals("it is still in use", emptyList<LocalDate>(), cpapNights())
        bedside.machine.treating = false
        bedside.goBy(minutes = 16)
        repeat(17) { ShadowSystemClock.advanceBy(Duration.ofMinutes(1)) }
        assertTrue("${bedside.reader.report()}", await { cpapNights() == listOf(bedside.evening(0)) })
        assertTrue("a night that adds up shows that it works", await { AirSenseReader.PROOF in app.features.settingMemory.records.value.proven })
        assertEquals("the diagnostic tells of it", bedside.reader.report(), app.features.health.report().filter { it.startsWith("AirSense") })
    }

    /** The search that began the first time would call the machine at minutes of its own. */
    @Test
    fun `whoever gets up twice has the end of the night too, and is looked after from the second time on`() {
        fallAsleep()
        val bedside = withCpap()
        fun used() = app.features.health.store.cpapNights(LocalDate.MIN, LocalDate.MAX).sumOf { it.usageMinutes ?: 0 }
        bedside.slept(ago = 0, "23:00" to 440)
        bedside.goBy(minutes = 400)
        band.sleep(false)
        assertTrue("${bedside.reader.report()}", await { used() == 440 && bedside.reader.state.value.step == null })
        val visits = bedside.machine.visits
        bedside.later(minutes = 4)
        bedside.getUp()
        bedside.slept(ago = 0, "23:00" to 440, "06:32" to 20)
        bedside.later(minutes = 2)
        // Whoever waits looks at the clock every 15 seconds.
        pass(Duration.ofSeconds(16))
        assertEquals("the first search goes on", visits, bedside.machine.visits)
        bedside.later(minutes = 4)
        assertTrue("${bedside.reader.report()}", await { used() == 460 })
        assertEquals(visits + 1, bedside.machine.visits)
    }

    @Test
    fun `last night of the CPAP arrives when the app is opened in the morning`() {
        morning()
        val bedside = withCpap()
        bedside.slept(ago = 0)
        bedside.goBy(minutes = 31)
        comeBack()
        assertTrue("${bedside.reader.report()}", await { cpapNights() == listOf(bedside.evening(0)) })
    }

    @Test
    fun `last night of the CPAP arrives within the hour, for whoever leaves the band in a drawer`() {
        morning()
        val bedside = withCpap()
        bedside.slept(ago = 0)
        bedside.goBy(minutes = 181)
        ShadowSystemClock.advanceBy(Duration.ofHours(1))
        assertTrue("${bedside.reader.report()}", await { cpapNights() == listOf(bedside.evening(0)) })
    }

    /** Android closes an app that nobody looks at, and starts it again for an alarm or a notification. */
    @Test
    fun `last night of the CPAP arrives as soon as the app runs again, although nobody opens it`() {
        morning()
        val bedside = withCpap()
        bedside.goBy(minutes = 181)
        closedByAndroid { bedside.slept(ago = 0) }
        assertTrue("${bedside.reader.report()}", await { cpapNights() == listOf(bedside.evening(0)) })
    }

    @Test
    fun `the nights of the CPAP that a damaged history lost are read again`() {
        morning()
        val bedside = withCpap()
        bedside.slept(ago = 0)
        syncer.onLost()
        assertTrue("${bedside.reader.report()}", await { cpapNights() == listOf(bedside.evening(0)) })
    }

    /** The band sees someone sleep who opens the app at [hour]. */
    private fun awakeAt(hour: Int) {
        atHour(hour)
        use()
        assertTrue("no sync after the login: ${syncer.status.value}", await { syncer.status.value.lastSyncMillis != null })
        leave()
        band.sleep(true)
        asleep(hours = 1)
        val before = band.commands.size
        comeBack()
        assertSyncedAgain(before)
    }

    private fun assertSyncedAgain(before: Int) =
        assertTrue("asked ${band.commands.drop(before)}", await { "8/1" in band.commands.drop(before) && !syncer.status.value.running })

    @Test
    fun `the night goes on for the band when the app is opened in the middle of it`() {
        awakeAt(hour = 3)
        assertTrue("the band takes the night for over", band.asleep)
    }

    @Test
    fun `the night goes on for the band when a sync is asked for in the middle of it`() {
        awakeAt(hour = 3)
        val before = band.commands.size
        tap("Sincronizar")
        assertSyncedAgain(before)
        assertTrue("the band takes the night for over", band.asleep)
    }

    /** That is how the whole night is there at once. */
    @Test
    fun `the night is over for the band when the app is opened in the morning`() {
        awakeAt(hour = 7)
        assertFalse("the band goes on recording the night", band.asleep)
    }

    /** Someone looks at the day at [hour], and the band that takes them for asleep is only found then. */
    private fun foundAt(hour: Int) {
        atHour(hour)
        band.sleep(true)
        use()
        assertSyncedAgain(before = 0)
    }

    @Test
    fun `the night is over for a band that is found in the morning, with the app open`() {
        foundAt(hour = 7)
        assertFalse("the band goes on recording the night", band.asleep)
    }

    @Test
    fun `the night goes on for a band that is found in the middle of it, with the app open`() {
        foundAt(hour = 3)
        assertTrue("the band takes the night for over", band.asleep)
    }

    @Test
    fun `the day goes up to now as soon as the app is opened`() {
        atHour(8)
        sleepWell()
        use()
        assertNightArrives()
        tap(app.getString(R.string.line_open_day))
        assertTrue("the night isn't on the ribbon: ${texts()}", await(::nightOnRibbon))
        ScreenClock.millis = { System.currentTimeMillis() - 9 * 3600_000 }
        rotate()
        assertTrue("the clock of the evening changes nothing: ${texts()}", await { !nightOnRibbon() })
        leave()
        ScreenClock.millis = System::currentTimeMillis
        comeBack()
        val since = SystemClock.uptimeMillis()
        await { nightOnRibbon() || SystemClock.uptimeMillis() - since > 5_000 }
        assertTrue("the ribbon still ends in the evening: ${texts()}", nightOnRibbon())
    }

    /** The ribbon of the day goes up to the hour on the screen, so in the evening the night to come isn't on it. */
    private fun nightOnRibbon(): Boolean = texts().any { "Acordou" in it }

    @After
    fun rightTime() {
        ScreenClock.millis = System::currentTimeMillis
    }

    /** Out of reach until the app only tries every half minute. */
    private fun lose() {
        use()
        band.carryAway()
        assertTrue("$link", await { (link as? LinkState.Waiting)?.retryAtMillis?.let { it - System.currentTimeMillis() > 20_000 } == true })
        band.turnOn()
    }

    /** In seconds that the phone is awake. */
    private fun assertBackWithin(seconds: Int) {
        val since = SystemClock.uptimeMillis()
        connected()
        val took = (SystemClock.uptimeMillis() - since) / 1000
        assertTrue("connected again only after $took s", took <= seconds)
    }

    @Test
    fun `the wait before the next try goes on while the phone sleeps`() {
        lose()
        leave()
        asleep(hours = 1)
        assertBackWithin(seconds = 8)
    }

    @Test
    fun `opening the app doesn't wait for the next try`() {
        lose()
        leave()
        comeBack()
        assertBackWithin(seconds = 5)
    }
}
