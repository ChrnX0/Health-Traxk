package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.features.WristRing
import club.touchtech.openmemeband.ui.PhoneClockApp.Button
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** With Samsung's clock, which says itself when an alarm rings and whose notification has no buttons. */
class SamsungAlarmInUseTest : PhoneAlarmUse(PhoneClockApp.Kind.SAMSUNG) {
    @Test
    fun `without access to the notifications all of it works`() {
        ready(access = false)
        rings(aloud = false)
        page.turnOff()
        assertTrue("the phone still rings", await { !clock.rings })
        assertEquals(listOf(Button.OFF), clock.pressed)
        assertLast(WristRing.OFF)
    }

    /** A phone that slept takes a moment to show it, and until then nobody hears what is asked. */
    @Test
    fun `answered on the wrist before the alarm is on the phone's screen`() {
        ready()
        clock.setFor(System.currentTimeMillis())
        clock.pageOpens = false
        rings()
        page.turnOff()
        thingsSettle()
        assertTrue("nobody could have heard it yet", clock.rings)
        clock.openPage()
        assertTrue("the phone still rings", await { !clock.rings })
        assertEquals(listOf(Button.OFF), clock.pressed)
        assertLast(WristRing.OFF)
    }

    /** With the palm on the screen, or by turning the phone over. */
    @Test
    fun `quieted by hand it isn't over, on the phone or on the wrist`() {
        ready()
        rings()
        clock.plays()
        thingsSettle()
        settle(3_000)
        assertTrue("the wrist gave up", page.page != null)
        clock.stop()
        quiet()
    }

    @Test
    fun `put off, both ring again when its time comes`() {
        ready()
        rings()
        page.putOff()
        assertTrue("the phone still rings", await { !clock.rings && app.features.phoneAlarm.ringing.value == null })
        thingsSettle()
        assertEquals("what is left there rings by itself", 1, page.rings)
        rings()
        page.turnOff()
        assertTrue("the phone still rings", await { !clock.rings })
        assertEquals(listOf(Button.SNOOZE, Button.OFF), clock.pressed)
    }

    @Test
    fun `back on the phone's screen it is the same alarm`() {
        ready()
        rings()
        clock.openPage()
        thingsSettle()
        assertEquals(1, page.rings)
    }

    @Test
    fun `the diagnostic tells that the clock speaks for itself`() {
        ready()
        rings()
        page.turnOff()
        assertTrue("the phone still rings", await { !clock.rings })
        val told = runBlocking { app.bandManager.featureReport() }.joinToString("\n")
        for (line in listOf("Samsung's clock: true", "the clock says an alarm rings", "asked the clock: off", "the clock says it stopped")) assertTrue("$line: $told", line in told)
    }
}
