package club.touchtech.openmemeband.ui

import android.media.AudioAttributes
import android.os.PowerManager
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.PhoneSettings
import club.touchtech.openmemeband.features.WristRing
import club.touchtech.openmemeband.health.WristRingStore
import club.touchtech.openmemeband.ui.PhoneClockApp.Button
import java.io.File
import java.time.Duration
import java.time.LocalTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemClock

/**
 * The phone's alarm on the wrist, from the phone's sound to the band's buttons and back. What is here holds whichever clock the phone
 * has; each one has a class with what only it does.
 */
abstract class PhoneAlarmUse(private val kind: PhoneClockApp.Kind) : RealUse() {
    protected val clock by lazy { PhoneClockApp(app, kind) }
    protected val page get() = band.alarmPage

    /** The clock on the wall says for how long the phone has been quiet. */
    override val inRealTime = true

    /** A new simulated band has an alarm at 06:30, and about that time the app leaves the wrist to it. These tests run at any hour. */
    @Before
    fun noAlarmsOfItsOwn() = band.alarms.clear()

    @After
    fun over() {
        clock.stop()
        clock.hide()
    }

    /** Somebody who turned it on long ago. */
    protected fun ready(on: Boolean = true, access: Boolean = true) {
        use()
        if (access) clock.letAppSee() else clock.hide()
        if (on) app.features.update { it.copy(phoneAlarm = true) }
        if (on) listens(access)
    }

    protected fun listens(access: Boolean = true) =
        assertTrue("${app.features.phoneAlarm.report()}", await { app.features.phoneAlarm.report().first().startsWith("Phone's alarm: listening, notifications shown to the app: $access") })

    protected fun rings(aloud: Boolean = true) {
        clock.ring(aloud)
        val there = await { page.page != null }
        assertTrue("the wrist doesn't ring: ${app.features.phoneAlarm.report()}", there)
    }

    protected fun quiet() = assertTrue("the wrist still rings", await { page.page == null })

    /** Long enough for anything that is still on its way between the wrist and the phone. */
    protected fun thingsSettle() = settle(1_500)

    protected fun assertLast(end: WristRing) {
        assertTrue("the last one: ${WristRingStore.last(app)}", await { WristRingStore.last(app)?.end == end })
        assertTrue("it began just now", System.currentTimeMillis() / 1_000 - WristRingStore.last(app)!!.at in 0..60)
    }

    protected val proven get() = PhoneSettings.PHONE_ALARM in app.features.settingMemory.records.value.proven

    /** From 06:29 on, the app would leave the wrist to an alarm of 06:30 for longer than [await] waits. A run at that hour stopped a version. */
    @Test
    fun `at any hour of the day the wrist is free to ring`() {
        atHour(6, 29)
        ready()
        assertTrue("the app doesn't know the band's own alarms", await { app.features.alarms.last.value != null })
        rings()
    }

    @Test
    fun `it rings on the wrist until it is stopped on the phone`() {
        ready()
        rings()
        clock.stop()
        quiet()
        assertLast(WristRing.TOLD)
        assertFalse("nobody saw it ring there", proven)
    }

    @Test
    fun `turned off on the wrist it stops on the phone`() {
        ready()
        rings()
        page.turnOff()
        assertTrue("the phone still rings", await { !clock.rings })
        assertEquals(listOf(Button.OFF), clock.pressed)
        assertLast(WristRing.OFF)
        assertTrue("the band did it", await { proven })
    }

    @Test
    fun `put off on the wrist it is put off on the phone`() {
        ready()
        rings()
        page.putOff()
        assertTrue("the phone still rings", await { !clock.rings })
        assertEquals(listOf(Button.SNOOZE), clock.pressed)
        assertLast(WristRing.SNOOZED)
        assertTrue("the band did it", await { proven })
    }

    /** Samsung's clock lets an alarm be put off three times. On the last ring what puts it off would turn it off, and nothing would wake anyone. */
    @Test
    fun `put off with no snooze left, the phone and the wrist ring on until it is turned off`() {
        ready()
        clock.snoozesLeft = 0
        rings()
        page.putOff()
        assertTrue("the wrist gave up", await { page.rings == 2 })
        assertTrue("the phone went quiet", clock.rings)
        assertEquals("the phone was asked", emptyList<Button>(), clock.pressed)
        page.turnOff()
        assertTrue("the phone still rings", await { !clock.rings })
        assertEquals(listOf(Button.OFF), clock.pressed)
        assertLast(WristRing.OFF)
    }

    @Test
    fun `put off with no snooze left and stopped on the phone, the app says why it rang on`() {
        ready()
        clock.snoozesLeft = 0
        rings()
        page.putOff()
        assertTrue("the wrist gave up", await { page.rings == 2 })
        clock.stop()
        quiet()
        assertLast(WristRing.NO_SNOOZE)
        assertTrue("the band did its part", await { proven })
    }

    @Test
    fun `with nobody touching it for a minute, the phone rings on and so does the wrist`() {
        ready()
        rings()
        ShadowSystemClock.advanceBy(Duration.ofSeconds(60))
        page.putOff() // the band does it by itself
        assertTrue("the wrist gave up", await { page.rings == 2 })
        assertTrue("the phone went quiet", clock.rings)
        clock.stop()
        quiet()
        assertLast(WristRing.UNTOUCHED)
        assertTrue("the band did it", await { proven })
    }

    @Test
    fun `one that only vibrates rings there too, for as long as it does`() {
        ready()
        rings(aloud = false)
        clock.stop()
        quiet()
    }

    @Test
    fun `a band that doesn't know it says so, once`() {
        page.known = false
        ready()
        clock.ring()
        assertLast(WristRing.REFUSED)
        thingsSettle()
        assertEquals(1, band.commands.count { it == "17/16" })
        assertFalse(proven)
    }

    /** Soon after an alarm, a sound of its kind with nobody at the phone is taken for the alarm again. The one that finds the phone is of that kind. */
    @Test
    fun `the phone rung to be found is no alarm`() {
        ready()
        rings()
        clock.stop()
        quiet()
        shadowOf(app.getSystemService(PowerManager::class.java)).setIsInteractive(false)
        band.findPhone()
        assertTrue("the phone doesn't ring", await { app.features.find.phoneRinging.value })
        clock.plays(AudioAttributes.USAGE_ALARM)
        thingsSettle()
        assertEquals(1, page.rings)
        app.features.find.stopRinging(tellBand = true)
    }

    @Test
    fun `with no room to write down how one ended, the next still rings`() {
        ready()
        File(app.filesDir, "phone_alarm.json.new").mkdirs()
        repeat(2) {
            rings()
            page.turnOff()
            assertTrue("the phone still rings", await { !clock.rings && app.features.phoneAlarm.ringing.value == null })
        }
    }

    @Test
    fun `it stays off the wrist until it is turned on`() {
        ready(on = false)
        clock.ring()
        thingsSettle()
        assertEquals(0, page.rings)
        clock.stop()
        app.features.update { it.copy(phoneAlarm = true) }
        listens()
        rings()
    }

    @Test
    fun `turned off in the app while it rings, the wrist goes quiet and the phone goes on`() {
        ready()
        rings()
        app.features.update { it.copy(phoneAlarm = false) }
        quiet()
        thingsSettle()
        assertTrue("the phone went quiet", clock.rings)
        assertEquals(1, page.rings)
    }

    @Test
    fun `out of reach when it begins, the wrist rings once it is back`() {
        ready()
        band.carryAway()
        assertTrue(await { app.features.phoneAlarm.ringing.value == null && !band.onLine })
        clock.ring()
        thingsSettle()
        band.turnOn()
        connected()
        assertTrue("the wrist doesn't ring", await { page.page != null })
        page.turnOff()
        assertTrue("the phone still rings", await { !clock.rings })
    }

    /** The band's own alarm would lose its page to the phone's, and with "over" it would go quiet. */
    private fun atTheTimeOfItsOwn() {
        val now = LocalTime.now()
        band.alarms += 3 to SimulatedBand.alarm(now.hour, now.minute, on = true)
        ready()
        assertTrue("the app doesn't know the alarm", await { app.features.alarms.last.value?.alarms?.any { it.id == 3 } == true })
        page.ringOwn()
    }

    @Test
    fun `at the time of an alarm of the band's own, the wrist is left to that one`() {
        atTheTimeOfItsOwn()
        clock.ring()
        thingsSettle()
        clock.stop()
        assertLast(WristRing.OWN_ALARM)
        assertEquals(0, page.rings)
        assertTrue("its own alarm went quiet", page.page != null)
    }

    /** It takes a while to give its list of alarms again. */
    @Test
    fun `and also right after it is back in reach`() {
        atTheTimeOfItsOwn()
        band.carryAway()
        assertTrue(await { !band.onLine && app.features.alarms.book.value == null })
        clock.ring()
        band.turnOn()
        connected()
        thingsSettle()
        assertEquals(0, page.rings)
    }

    @Test
    fun `the phone goes on ringing whatever is pressed, and the app says so`() {
        ready()
        clock.obeys = false
        rings()
        page.turnOff()
        assertTrue("the button was not pressed", await { clock.pressed.distinct() == listOf(Button.OFF) })
        assertLast(WristRing.WENT_ON)
        assertTrue("the band did its part", await { proven })
    }
}
