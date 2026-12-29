package club.touchtech.openmemeband.service

import android.app.Application
import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import android.os.SystemClock
import club.touchtech.openmemeband.health.HomeWalk.End
import club.touchtech.openmemeband.protocol.hometest.WalkRun.Stage
import club.touchtech.openmemeband.service.WalkNotification.Shown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The notification of a walk of six minutes in each of its states. */
abstract class NoticeOfAWalk : NoticeInEveryState() {
    internal fun notice(stage: Stage, left: Int?, metres: Int? = null, pulse: Int? = null, end: End? = null): Notification {
        val swiped = PendingIntent.getService(context, 0, Intent(context, HomeWalkService::class.java), PendingIntent.FLAG_IMMUTABLE)
        return WalkNotification(context).build(Shown(stage, left?.let { SystemClock.elapsedRealtime() + it * 1000 }, metres, pulse, end), swiped)
    }

    /** The numbers are the widest ones that a walk can have. */
    override fun everyState() = mapOf(
        "vai-comecar" to notice(Stage.COUNTDOWN, 10, pulse = 100),
        "vai-comecar-sem-batimento" to notice(Stage.COUNTDOWN, 10),
        "andando" to notice(Stage.WALKING, 300, metres = 1_088, pulse = 188),
        "andando-sem-batimento" to notice(Stage.WALKING, 300, metres = 1_088),
        "andando-sem-metros" to notice(Stage.WALKING, 355, pulse = 100),
        "em-pe" to notice(Stage.RECOVERY, 60, metres = 1_088, pulse = 188),
        "guardando" to notice(Stage.RECOVERY, null, metres = 1_088, pulse = 188),
        "guardada" to notice(Stage.OVER, null, metres = 1_088, end = End.Kept(1_800_000_000)),
        "nao-medida" to notice(Stage.OVER, null, end = End.Unmeasured),
        "nao-guardada" to notice(Stage.OVER, null, metres = 1_088, end = End.NotKept),
    )
}

/** As Android 15 lays it out: a line of text, and all of it once it is opened. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "pt-rBR-w384dp-h800dp-xxhdpi")
class WalkNotificationTextsTest : NoticeOfAWalk()

/** As Android 17 lays it out: numbers side by side, and fit to be a live update. */
@RunWith(Android17Runner::class)
@Config(sdk = [37], application = Application::class, qualifiers = "pt-rBR-w384dp-h800dp-xxhdpi")
class WalkNotificationOnAndroid17Test : NoticeOfAWalk() {
    private fun metrics(of: Notification) = (Notification.Builder.recoverBuilder(context, of).style as Notification.MetricStyle).metrics.map { it.label.toString() }

    @Test
    fun `how long it still goes on comes first, and it can be promoted`() {
        val walking = notice(Stage.WALKING, 190, metres = 320, pulse = 118)
        assertEquals(listOf("faltam", "metros", "bpm"), metrics(walking))
        assertTrue(walking.hasPromotableCharacteristics())
        assertEquals("before it begins there are no metres", listOf("faltam", "bpm"), metrics(notice(Stage.COUNTDOWN, 10, pulse = 82)))
        assertTrue(notice(Stage.COUNTDOWN, 10).hasPromotableCharacteristics())
        assertEquals("over, and being written down", listOf("metros", "bpm"), metrics(notice(Stage.RECOVERY, null, metres = 586, pulse = 92)))
    }

    @Test
    fun `a result is no live update`() {
        val kept = everyState().getValue("guardada")
        assertFalse(kept.sideBySide)
        assertFalse(kept.hasPromotableCharacteristics())
    }

    @Test
    fun photos() = photograph()
}
