package club.touchtech.openmemeband.ui

import android.app.Notification
import android.os.Process
import android.service.notification.StatusBarNotification
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.SleepSignalStore
import club.touchtech.openmemeband.health.bandKey
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.lastSeen
import club.touchtech.openmemeband.protocol.activity.WearLog
import club.touchtech.openmemeband.protocol.rules.Action
import club.touchtech.openmemeband.protocol.rules.Audience
import club.touchtech.openmemeband.protocol.rules.AutomationLog.Event
import club.touchtech.openmemeband.protocol.rules.AutomationRule
import club.touchtech.openmemeband.protocol.rules.Trigger
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.shadows.ShadowSystemClock

/**
 * "When I fall asleep, let nothing reach the band", with a band that only asks about the phone while its wearer sleeps
 * (docs/protocol/spec-phone-use.md) and a phone that sleeps as well.
 */
class RulesAtNightTest : RealUse() {
    private val rules get() = app.features.automations
    private val asleep get() = app.features.bandState.state.value?.asleep
    private val wrist get() = band.notices.values.map { it.body }
    private val done get() = rules.view.value?.log.orEmpty().map { it.event }

    private fun comes(text: String) = app.features.notifications.onPosted(message(text))

    @Suppress("DEPRECATION") // the only public constructor
    private fun message(text: String) = StatusBarNotification(
        CHAT, CHAT, text.hashCode(), null, 1000, 0, 0,
        Notification.Builder(app, "c").setContentTitle("Ana").setContentText(text).build(), Process.myUserHandle(), System.currentTimeMillis(),
    )

    private fun assertArrives(text: String) = assertTrue("'$text' isn't on the wrist: $wrist, rules did $done", await { text in wrist })

    private fun assertHeld(text: String) {
        comes(text)
        settle(1_500)
        assertTrue("'$text' is on the wrist, rules did $done", text !in wrist)
    }

    /** The band told of the last three nights in time, so the rule is on. */
    private fun useTheRule() {
        band.deafTo += "2/78"
        use()
        app.features.update { it.copy(notificationsOn = true, allowedApps = setOf(CHAT)) }
        assertTrue("the band didn't say who it is", await { app.lastSeen.value.value.bandKey != null })
        val key = app.lastSeen.value.value.bandKey!!
        val now = System.currentTimeMillis() / 1000
        for (days in 3L downTo 1L) {
            val from = now - days * 86_400 - 6 * 3_600
            val to = from + 8 * 3_600
            app.features.health.store.putSleep(HealthStore.Sleep(from, to, 0, 90, 390, 0, 0, null, null, null, false), emptyList(), "night$days")
            SleepSignalStore.record(app, key, WearLog.Event.ON, from + 3_000)
            SleepSignalStore.record(app, key, WearLog.Event.OFF, to + 60)
        }
        rules.edit { listOf(AutomationRule("night", Trigger.FellAsleep, Action.LetThrough(Audience.NOBODY))) }
        rules.checkTrials()
        assertTrue("${rules.view.value?.trials}", await { rules.view.value?.trials?.asleep?.trusted == true })
    }

    private fun fallAsleep() {
        useTheRule()
        band.sleep(true)
        assertTrue("the band wasn't heard: $asleep", await { asleep == false })
        comes("boa noite")
        assertArrives("boa noite")
        asleep(hours = 3)
        assertHeld("de madrugada")
    }

    private fun loseTheBand() {
        band.carryAway()
        assertTrue("the phone never noticed", await { app.bandManager.link.value !is LinkState.Connected })
    }

    /** The app has told the band all that it tells one that has just come. */
    private fun bandBack(how: () -> Unit = { band.turnOn() }) {
        val before = band.commands.count { it == "2/78" }
        how()
        connected()
        assertTrue("the band wasn't asked how it is", await { band.commands.count { it == "2/78" } > before })
    }

    @Test
    fun `a message in the night stays off the wrist although the phone slept too`() {
        fallAsleep()
        band.sleep(false)
        assertTrue("the rule goes on: $done", await { done == listOf(Event.ACTED, Event.ENDED) })
        comes("bom dia")
        assertArrives("bom dia")
    }

    @Test
    fun `out of reach for a while the rule goes on`() {
        fallAsleep()
        loseTheBand()
        bandBack()
        assertTrue("the band wasn't heard: $asleep", await { asleep == true })
        ShadowSystemClock.advanceBy(Duration.ofMinutes(10))
        assertHeld("ainda de madrugada")
        assertEquals(listOf(Event.ACTED), done)
    }

    /** Nobody heard the band say that the night was over, and it says no more of it. Its silence does. */
    @Test
    fun `whoever got up out of reach gets their messages again`() {
        fallAsleep()
        loseTheBand()
        band.sleep(false)
        bandBack()
        ShadowSystemClock.advanceBy(Duration.ofMinutes(3))
        comes("bom dia")
        assertArrives("bom dia")
        assertEquals(listOf(Event.ACTED, Event.ENDED), done)
    }

    /** As it does to install an update in the night, or to have its memory back. */
    @Test
    fun `closed by Android in the night the rule goes on`() {
        fallAsleep()
        closedByAndroid()
        connected()
        assertTrue("the band didn't ask about the phone again", await { "23/19" in band.commands })
        assertHeld("ainda de madrugada")
        assertTrue("the band wasn't heard: $asleep", await { asleep == true })
        assertHeld("mais tarde")
        assertEquals(listOf(Event.ACTED), done)
        val key = app.lastSeen.value.value.bandKey!!
        val tonight = SleepSignalStore.list(app, key).filter { it.at > System.currentTimeMillis() / 1000 - 12 * 3_600 }
        assertTrue("it was noted as getting up: $tonight", tonight.none { it.event == WearLog.Event.OFF && it.at > tonight.first { e -> e.event == WearLog.Event.ON }.at })
    }

    /** Android starts the app again with what is in the phone's shade, and the band comes back a while later. */
    @Test
    fun `what came while the app was closed is held back too`() {
        fallAsleep()
        lateinit var late: StatusBarNotification
        closedByAndroid { late = message("com o app fechado") }
        app.features.onShade { listOf(late) }
        connected()
        assertTrue("the band wasn't heard: $asleep", await { asleep == true })
        settle(1_500)
        assertTrue("it is on the wrist: $wrist, rules did $done", "com o app fechado" !in wrist)
        band.sleep(false)
        assertTrue("the rule goes on: $done", await { done == listOf(Event.ACTED, Event.ENDED) })
        comes("bom dia")
        assertArrives("bom dia")
    }

    @Test
    fun `whoever got up while the app was closed gets their messages again`() {
        fallAsleep()
        bandBack { closedByAndroid { band.sleep(false) } }
        ShadowSystemClock.advanceBy(Duration.ofMinutes(3))
        comes("bom dia")
        assertArrives("bom dia")
        assertEquals(listOf(Event.ACTED, Event.ENDED), done)
    }

    private companion object {
        const val CHAT = "chat.app"
    }
}
