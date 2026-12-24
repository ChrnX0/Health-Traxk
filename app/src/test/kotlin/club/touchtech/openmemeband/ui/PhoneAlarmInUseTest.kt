package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.features.WristRing
import club.touchtech.openmemeband.ui.PhoneClockApp.Button
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** With Android's own clock: what the app knows of an alarm, and its two buttons, come from the notification. */
class PhoneAlarmInUseTest : PhoneAlarmUse(PhoneClockApp.Kind.ANDROID) {
    /** Someone allowed the access just then, or Android had taken it away for a while. */
    @Test
    fun `one that Android didn't show the app at first`() {
        ready()
        clock.hide()
        clock.ring(aloud = false)
        thingsSettle()
        assertEquals(0, page.rings)
        clock.letAppSee()
        assertTrue("the wrist doesn't ring", await { page.page != null })
    }

    /** The app has the time of the alarm and its sound, and no button to press. */
    @Test
    fun `without that access the wrist rings and can't stop the phone`() {
        ready(access = false)
        clock.setFor(System.currentTimeMillis())
        rings()
        page.turnOff()
        assertLast(WristRing.WENT_ON)
        assertTrue("the phone went quiet", clock.rings)
    }

    @Test
    fun `the diagnostic tells how the phone's clock showed its alarm`() {
        ready()
        rings()
        val told = runBlocking { app.bandManager.featureReport() }
        assertTrue("$told", told.any { "a notification: clock, alarm, comes up, buttons known 2 of 2" in it })
    }

    /** Android closed the app, or updated it, in the middle of an alarm. */
    @Test
    fun `the app starts again while it rings and the wrist's button still works`() {
        ready()
        rings()
        clock.hide()
        closedByAndroid()
        clock.letAppSee()
        open()
        connected()
        listens()
        assertTrue("the wrist was not told again", await { page.rings == 2 })
        page.turnOff()
        assertTrue("the phone still rings", await { !clock.rings })
        assertEquals(listOf(Button.OFF), clock.pressed)
    }
}
