package club.touchtech.openmemeband.ui

import android.Manifest
import android.content.ComponentName
import android.media.AudioManager
import android.os.Looper
import android.provider.Settings
import android.telephony.SmsManager
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.CallingApp
import club.touchtech.openmemeband.data.CallingApp.Button
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.ShadowPhoneCalls
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.BandNotificationListener
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

/** The calls of WhatsApp and the like on the wrist, where Android tells the app no more than what is in their notices. */
class AppCallsInUseTest : RealUse() {
    private val phone = ShadowPhoneCalls
    private val whatsApp by lazy { CallingApp(app) }
    private var listener: BandNotificationListener? = null

    @Before
    fun nobodyCalls() {
        phone.quiet()
        access(true)
    }

    @After
    fun hangUp() {
        phone.quiet()
        listener?.onListenerDisconnected()
        access(false)
    }

    private fun access(may: Boolean) = Settings.Secure.putString(
        app.contentResolver, "enabled_notification_listeners", if (may) ComponentName(app, BandNotificationListener::class.java).flattenToString() else "",
    )

    /** Android lets the app see the notices there are, as it does each time the app starts. */
    private fun listen() {
        listener = Robolectric.setupService(BandNotificationListener::class.java).also { l ->
            whatsApp.notice?.let { shadowOf(l).addActiveNotification(it) }
            l.onListenerConnected()
        }
    }

    private fun ready() {
        shadowOf(app).grantPermissions(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.ANSWER_PHONE_CALLS, Manifest.permission.SEND_SMS)
        use()
        app.features.update { it.copy(callsOn = true) }
        assertTrue("the band never got its answers", await { app.features.state.value.callsOn && band.replies.first() == ANSWER && app.features.calls.quickReplies.value?.replies == band.replies })
        whatsApp.tells = { sbn, there ->
            listener?.let {
                it.cancelNotification(sbn.key)
                if (there) shadowOf(it).addActiveNotification(sbn)
                if (there) it.onNotificationPosted(sbn) else it.onNotificationRemoved(sbn)
            }
        }
        listen()
    }

    /** The call screen on the wrist: who calls, and under it the number or the app. */
    private val screen get() = band.notices.values.firstOrNull { it.call }?.let { it.title to it.body }

    private fun shows(who: String, by: String) {
        val shown = await { screen == who to by }
        assertTrue("the wrist shows $screen", shown)
    }

    private fun rings(who: String) {
        whatsApp.ring(who)
        shows(who, "WhatsApp")
    }

    private fun quiet() {
        val over = await { screen == null }
        assertTrue("the wrist still shows $screen", over)
    }

    private fun outOfReach() {
        band.carryAway()
        assertTrue("the phone never noticed", await { app.bandManager.link.value !is LinkState.Connected })
    }

    private fun inReachAgain() {
        band.turnOn()
        connected()
    }

    private fun appRestarts(meanwhile: () -> Unit = {}) {
        listener?.onListenerDisconnected()
        listener = null
        closedByAndroid {
            meanwhile()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        }
        listen()
        open()
        connected()
    }

    /** Long enough for anything that is still on its way between the wrist and the phone. */
    private fun thingsSettle() = settle(1_500)

    private val buzzes get() = band.commands.count { it == "7/0" }

    private val texts get() = shadowOf(app.getSystemService(SmsManager::class.java)).lastSentTextMessageParams

    private val aloud get() = !app.getSystemService(AudioManager::class.java).isStreamMute(AudioManager.STREAM_RING)

    private fun muteOnTheWrist() {
        band.send(7, 5)
        assertTrue("it still rings aloud", await { !aloud })
    }

    @Test
    fun `a call of another app is on the wrist while it rings`() {
        ready()
        rings("Ana")
        whatsApp.giveUp()
        quiet()
        rings("Bia")
        whatsApp.answer()
        quiet()
        assertEquals("Bia", whatsApp.onTheLine)
        assertEquals("nothing was pressed from the wrist", emptyList<Button>(), whatsApp.pressed)
    }

    @Test
    fun `turned down on the wrist, it stops ringing in the app`() {
        ready()
        rings("Ana")
        band.turnDownCall()
        assertTrue("it still rings", await { whatsApp.ringing == null })
        assertNull(whatsApp.onTheLine)
        quiet()
    }

    @Test
    fun `answered from the wrist, it goes on, and the wrist hears that it was`() {
        ready()
        rings("Ana")
        band.replyToCall(ANSWER)
        assertTrue("it still rings", await { whatsApp.onTheLine == "Ana" })
        quiet()
        thingsSettle()
        assertEquals("the band turns down what it has just answered", listOf(Button.ANSWER), whatsApp.pressed)
        assertEquals("what the wrist was told", true, band.replyWent)
    }

    @Test
    fun `an answer that the app takes no notice of is told as it is, and doesn't turn the call down`() {
        ready()
        whatsApp.obeys = false
        rings("Ana")
        band.replyToCall(ANSWER)
        assertTrue("the wrist never hears that it didn't", await { band.replyWent != null })
        assertEquals("what the wrist was told", false, band.replyWent)
        assertEquals(listOf(Button.ANSWER), whatsApp.pressed)
        assertEquals("Ana", whatsApp.ringing)
        shows("Ana", "WhatsApp")
    }

    @Test
    fun `there is no number to send a text to, and the call is turned down all the same`() {
        ready()
        rings("Ana")
        band.replyToCall("Já te ligo")
        assertTrue("it still rings", await { whatsApp.ringing == null })
        assertEquals(listOf(Button.DECLINE), whatsApp.pressed)
        assertNull("sent to nobody", texts)
        assertTrue("the wrist never hears that it didn't go", await { band.replyWent == false })
        quiet()
    }

    @Test
    fun `muted on the wrist, the next one is heard again`() {
        ready()
        rings("Ana")
        muteOnTheWrist()
        assertEquals("muted, not turned down", "Ana", whatsApp.ringing)
        whatsApp.giveUp()
        assertTrue("the next call won't be heard", await { aloud })
        quiet()
    }

    // --- an app that has Android know of its calls ---

    @Test
    fun `a call that Android knows of too is on the wrist once, with who calls`() {
        ready()
        whatsApp.tellsAndroid = true
        rings("Ana")
        thingsSettle()
        assertEquals("Ana" to "WhatsApp", screen)
        assertEquals("it buzzes once", 1, buzzes)
        band.turnDownCall()
        assertTrue("it still rings", await { whatsApp.ringing == null })
        quiet()
        thingsSettle()
        assertEquals("it buzzes for a call that is over", 1, buzzes)
    }

    @Test
    fun `a call that Android knows of too is answered from the wrist in the app`() {
        ready()
        whatsApp.tellsAndroid = true
        rings("Ana")
        band.replyToCall(ANSWER)
        assertTrue("it still rings", await { whatsApp.onTheLine == "Ana" })
        quiet()
        thingsSettle()
        assertEquals("Ana", whatsApp.onTheLine)
        assertEquals("what the wrist was told", true, band.replyWent)
    }

    // --- along with a call of the phone's own ---

    @Test
    fun `turned down in the middle of a call of the phone's, it leaves that one alone`() {
        ready()
        phone.dial(NUMBER)
        thingsSettle()
        rings("Ana")
        band.turnDownCall()
        assertTrue("it still rings", await { whatsApp.ringing == null })
        quiet()
        assertEquals("who is on the line", NUMBER, phone.onTheLine)
    }

    @Test
    fun `the phone's own call comes first, and the other is there again after it`() {
        ready()
        rings("Ana")
        phone.ring(NUMBER)
        shows(NUMBER, NUMBER)
        band.turnDownCall()
        assertTrue("it still rings", await { phone.ringing == null })
        shows("Ana", "WhatsApp")
        assertEquals("the wrong one was turned down", emptyList<Button>(), whatsApp.pressed)
        band.turnDownCall()
        assertTrue("it still rings", await { whatsApp.ringing == null })
        quiet()
    }

    // --- the band out of reach, or the app closed, while it rings ---

    @Test
    fun `it is there for a band that comes back while it rings`() {
        ready()
        outOfReach()
        whatsApp.ring("Ana")
        thingsSettle()
        val before = buzzes
        inReachAgain()
        shows("Ana", "WhatsApp")
        thingsSettle()
        assertEquals("it buzzes once", before + 1, buzzes)
    }

    @Test
    fun `given up with the band out of reach, it leaves the wrist`() {
        ready()
        rings("Ana")
        outOfReach()
        whatsApp.giveUp()
        thingsSettle()
        inReachAgain()
        quiet()
    }

    @Test
    fun `an app that starts while it rings shows it, and the wrist can answer`() {
        ready()
        appRestarts { whatsApp.ring("Ana") }
        shows("Ana", "WhatsApp")
        assertTrue("the wrist offers no answer", await { band.offersReplies })
        band.replyToCall(ANSWER)
        assertTrue("it still rings", await { whatsApp.onTheLine == "Ana" })
        quiet()
    }

    @Test
    fun `ended with the app closed, it leaves the wrist`() {
        ready()
        rings("Ana")
        appRestarts { whatsApp.giveUp() }
        quiet()
    }

    @Test
    fun `it outlasts the app, and leaves the wrist when it ends`() {
        ready()
        rings("Ana")
        appRestarts()
        shows("Ana", "WhatsApp")
        thingsSettle()
        whatsApp.giveUp()
        quiet()
    }

    private companion object {
        const val NUMBER = "11 91111-1111"
        const val ANSWER = "Atender"
    }
}
