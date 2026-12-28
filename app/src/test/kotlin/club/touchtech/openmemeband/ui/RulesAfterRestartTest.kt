package club.touchtech.openmemeband.ui

import android.app.Notification
import android.os.Process
import android.service.notification.StatusBarNotification
import club.touchtech.openmemeband.data.SimulatedBand.Telling
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.protocol.rules.Action
import club.touchtech.openmemeband.protocol.rules.Audience
import club.touchtech.openmemeband.protocol.rules.AutomationLog.Event
import club.touchtech.openmemeband.protocol.rules.AutomationRule
import club.touchtech.openmemeband.protocol.rules.Trigger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** "When a workout starts, only calls reach the band", with Android closing the app in the middle of one. */
class RulesAfterRestartTest : RealUse() {
    private val rules get() = app.features.automations
    private val wrist get() = band.notices.values.map { it.body }
    private val done get() = rules.view.value?.log.orEmpty().map { it.event }

    @Suppress("DEPRECATION") // the only public constructor
    private fun comes(text: String) = app.features.notifications.onPosted(
        StatusBarNotification(
            CHAT, CHAT, text.hashCode(), null, 1000, 0, 0,
            Notification.Builder(app, "c").setContentTitle("Ana").setContentText(text).build(), Process.myUserHandle(), System.currentTimeMillis(),
        ),
    )

    private fun assertArrives(text: String) {
        comes(text)
        assertTrue("'$text' isn't on the wrist: $wrist, rules did $done", await { text in wrist })
    }

    private fun assertHeld(text: String) {
        comes(text)
        settle(1_500)
        assertTrue("'$text' is on the wrist, rules did $done", text !in wrist)
    }

    private fun useTheRule() {
        use()
        app.features.update { it.copy(notificationsOn = true, allowedApps = setOf(CHAT)) }
        assertTrue("the rules weren't read", await { rules.view.value != null && app.features.state.value.notificationsOn })
        rules.edit { listOf(AutomationRule("workout", Trigger.WorkoutStarted, Action.LetThrough(Audience.CALLS))) }
        assertArrives("antes do treino")
    }

    /** From the middle of a workout to its end, with the app closed in between. */
    private fun goesOnThroughARestart(finish: () -> Unit) {
        assertTrue("the rule didn't begin: $done", await { done == listOf(Event.ACTED) })
        assertHeld("no treino")
        closedByAndroid()
        connected()
        assertHeld("ainda no treino")
        assertTrue("the workout wasn't found again", await { app.features.health.workout.value.run { running && lostAt == null } })
        assertHeld("mais tarde no treino")
        assertEquals(listOf(Event.ACTED), done)
        finish()
        assertTrue("the rule goes on: $done", await { done == listOf(Event.ACTED, Event.ENDED) })
        assertArrives("depois do treino")
    }

    @Test
    fun `closed by Android in a workout begun on the wrist the rule goes on`() {
        useTheRule()
        band.startWorkout(STRENGTH, Telling.NUMBERS)
        goesOnThroughARestart { band.finishWorkout() }
    }

    @Test
    fun `closed by Android in a workout begun on the phone the rule goes on`() {
        useTheRule()
        app.features.health.phone.begin(STRENGTH)
        goesOnThroughARestart { app.features.health.phone.finish() }
    }

    private companion object {
        const val CHAT = "chat.app"
        const val STRENGTH = 308
    }
}
