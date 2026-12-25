package club.touchtech.openmemeband.ui

import android.os.SystemClock
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.BandSleep
import club.touchtech.openmemeband.data.DelayClock
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthHub
import club.touchtech.openmemeband.health.SleepSignalStore
import club.touchtech.openmemeband.health.bandKey
import club.touchtech.openmemeband.health.sleeps
import club.touchtech.openmemeband.lastSeen
import club.touchtech.openmemeband.protocol.activity.WearLog
import club.touchtech.openmemeband.ui.components.ScreenClock
import club.touchtech.openmemeband.ui.today.formatMinutes
import kotlinx.coroutines.async
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.shadows.ShadowSystemClock
import java.io.File
import java.time.Duration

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
        // A band with firmware 3.2.7 doesn't answer how it is (docs/protocol/spec-band-settings-extra.md §8).
        band.deafTo += "2/78"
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

    /** The night is there within a minute, which is before any other sync is due. */
    private fun assertWakingUpIsHeard() {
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

    @Test
    fun `the day goes up to now as soon as the app is opened`() {
        atHour(8)
        sleepWell()
        use()
        assertNightArrives()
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
