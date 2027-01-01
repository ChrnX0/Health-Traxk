package club.touchtech.openmemeband.ui.overview

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import club.touchtech.openmemeband.health.NoteNotice
import club.touchtech.openmemeband.protocol.overview.HealthNumbers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** The note that comes to the user: once, at its own hour, and not at all on a day with nothing new. */
@RunWith(RobolectricTestRunner::class)
class NoteNoticeTest : RealOverview() {
    private fun check(slot: NoteNotice.Slot) = runBlocking { NoteNotice.check(app, slot) }

    private fun told() = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications

    private fun titles() = told().map { it.extras.getCharSequence(Notification.EXTRA_TITLE).toString() }

    private fun shortNights() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        for (back in 27L downTo 0) life.night(back, asleep = 300, resting = 55, hrv = 45.0, breaths = 14.4)
        store.notifyChanged()
    }

    @Test
    fun `a short sleep is told in the evening, once, and only when turned on`() {
        shortNights()
        check(NoteNotice.Slot.EVENING)
        assertTrue(told().isEmpty())
        NoteNotice.setEnabled(app, true)
        check(NoteNotice.Slot.MORNING)
        // This made life has no walking either: that one is told in the morning, and the sleep waits for the evening.
        assertEquals(listOf("Movement: worth a look today"), titles())
        check(NoteNotice.Slot.EVENING)
        check(NoteNotice.Slot.EVENING)
        assertEquals(listOf("Movement: worth a look today", "Sleep: worth a look today"), titles().sorted())
        // The page they open is the day's: they don't outlive it.
        assertTrue(told().all { it.timeoutAfter in 1..86_400_000L })
    }

    @Test
    fun `what only other apps tell is named for itself, not for its part of the health`() {
        assertEquals("Blood glucose", HealthNumbers["glucose"]!!.nameIn(app.resources))
        assertEquals("Weight", HealthNumbers.WEIGHT.nameIn(app.resources))
    }

    @Test
    fun `a day with nothing to say is silent`() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        NoteNotice.setEnabled(app, true)
        NoteNotice.Slot.entries.forEach { check(it) }
        assertTrue(told().isEmpty())
    }
}
