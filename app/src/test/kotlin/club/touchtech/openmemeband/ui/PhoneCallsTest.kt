package club.touchtech.openmemeband.ui

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Looper
import android.telecom.TelecomManager
import android.telephony.SmsManager
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.OtherApp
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

/** The phone's calls on the wrist: shown while they ring, and what is picked there happens to the call that rings, never to another. */
class PhoneCallsTest : RealUse() {
    private val phone = ShadowPhoneCalls
    private var listener: BandNotificationListener? = null

    @Before
    fun nobodyCalls() = phone.quiet()

    @After
    fun hangUp() {
        phone.quiet()
        listener?.onListenerDisconnected()
    }

    private fun ready(vararg more: String = arrayOf(Manifest.permission.SEND_SMS)) {
        shadowOf(app).grantPermissions(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.ANSWER_PHONE_CALLS, *more)
        use()
        app.features.update { it.copy(callsOn = true) }
        assertTrue("the band never got its answers", await { app.features.state.value.callsOn && band.replies.first() == ANSWER && app.features.calls.quickReplies.value?.replies == band.replies })
    }

    private fun ring(number: String) {
        phone.ring(number)
        shows(number)
    }

    private fun shows(number: String) {
        val shown = await { band.caller == number }
        assertTrue("the wrist shows ${band.caller}", shown)
    }

    private fun quiet() {
        val over = await { band.caller == null }
        assertTrue("the wrist still shows ${band.caller}", over)
    }

    private fun outOfReach() {
        band.carryAway()
        assertTrue("the phone never noticed", await { app.bandManager.link.value !is LinkState.Connected })
    }

    private fun inReachAgain() {
        band.turnOn()
        connected()
    }

    /** Android closes the app and starts it again. What the phone does [meanwhile] nobody hears. */
    private fun appRestarts(meanwhile: () -> Unit = {}) {
        closedByAndroid {
            meanwhile()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        }
        open()
    }

    /** Long enough for anything that is still on its way between the wrist and the phone. */
    private fun thingsSettle() = settle(1_500)

    private fun count(command: String) = band.commands.count { it == command }

    /** Each call screen that comes to the wrist makes it buzz. */
    private val buzzes get() = count("7/0")

    @Test
    fun `a call is on the wrist while it rings`() {
        ready()
        ring(ANA)
        phone.turnDown() // or she gave up
        quiet()
        ring(BIA)
        phone.answer()
        quiet()
        assertEquals(BIA, phone.onTheLine)
    }

    /** Android tells of each one twice, and only the second time with the number. */
    @Test
    fun `a call buzzes on the wrist once`() {
        ready()
        ring(ANA)
        thingsSettle()
        assertEquals("it buzzes once", 1, buzzes)
        phone.turnDown()
        quiet()
    }

    @Test
    fun `a call turned down on the wrist stops ringing`() {
        ready()
        ring(ANA)
        band.turnDownCall()
        assertTrue(await { phone.ringing == null })
        quiet()
        assertEquals(null, phone.onTheLine)
    }

    @Test
    fun `answered from the wrist, the call goes on`() {
        ready()
        ring(ANA)
        band.replyToCall(ANSWER)
        assertTrue(await { phone.onTheLine == ANA })
        thingsSettle()
        assertEquals("the band turns down what it has just answered", ANA, phone.onTheLine)
        quiet()
    }

    /** Whatever the reply, the band turns the call down right after it. */
    @Test
    fun `a call that can no longer be answered from the wrist isn't turned down instead`() {
        phoneAppShowsWhoCalls()
        ready()
        ring(ANA)
        shadowOf(app).denyPermissions(Manifest.permission.ANSWER_PHONE_CALLS)
        band.replyToCall(ANSWER)
        assertTrue("the wrist never hears that nobody answered", await { band.replyWent == false })
        thingsSettle()
        assertEquals("who rings", ANA, phone.ringing)
        phone.turnDown()
        quiet()
    }

    @Test
    fun `a quick reply turns the call down and sends the text`() {
        ready()
        ring(ANA)
        band.replyToCall("Já te ligo")
        assertTrue(await { phone.ringing == null })
        val text = shadowOf(app.getSystemService(SmsManager::class.java)).lastSentTextMessageParams
        assertEquals(ANA to "Já te ligo", text.destinationAddress to text.text)
        text.sentIntent.send(Activity.RESULT_OK)
        assertTrue("the wrist never hears that it went", await { "7/14" in band.commands })
        quiet()
    }

    @Test
    fun `a call is turned down also when its text can't go`() {
        ready(more = emptyArray())
        ring(ANA)
        band.replyToCall("Já te ligo")
        assertTrue(await { phone.ringing == null })
        quiet()
    }

    /** Someone else calls in the middle of a conversation. */
    private fun duringAnotherCall() {
        ready()
        ring(ANA)
        phone.answer()
        quiet()
        ring(BIA)
    }

    @Test
    fun `turning down a second call on the wrist doesn't hang up the first`() {
        duringAnotherCall()
        band.turnDownCall()
        thingsSettle()
        assertEquals("who is on the line", ANA, phone.onTheLine)
    }

    @Test
    fun `a quick reply to a second call doesn't hang up the first`() {
        duringAnotherCall()
        band.replyToCall("Já te ligo")
        thingsSettle()
        assertEquals("who is on the line", ANA, phone.onTheLine)
        assertEquals(BIA, shadowOf(app.getSystemService(SmsManager::class.java)).lastSentTextMessageParams.destinationAddress)
    }

    @Test
    fun `a second call is turned down where the phone app offers it`() {
        phoneAppShowsWhoCalls()
        duringAnotherCall()
        band.turnDownCall()
        assertTrue("it still rings", await { phone.ringing == null })
        quiet()
        assertEquals("who is on the line", ANA, phone.onTheLine)
    }

    @Test
    fun `a second call is turned down once the first is over`() {
        duringAnotherCall()
        phone.hangUp()
        band.turnDownCall()
        assertTrue("it still rings", await { phone.ringing == null })
        quiet()
    }

    @Test
    fun `a call just taken on the phone isn't hung up from the wrist`() {
        ready()
        ring(ANA)
        phone.answer()
        band.turnDownCall() // before the phone tells anyone that it was taken
        thingsSettle()
        assertEquals("who is on the line", ANA, phone.onTheLine)
    }

    /** The end of the ringing got lost on the way, so the wrist still offers to turn the call down. */
    @Test
    fun `a call taken on the phone isn't hung up by the screen the wrist still has`() {
        ready()
        ring(ANA)
        band.deafTo += "7/1"
        phone.answer()
        thingsSettle()
        band.turnDownCall()
        thingsSettle()
        assertEquals("who is on the line", ANA, phone.onTheLine)
    }

    @Test
    fun `turning down a second call after the app was closed doesn't hang up the first`() {
        duringAnotherCall()
        appRestarts()
        connected()
        band.turnDownCall()
        thingsSettle()
        assertEquals("who is on the line", ANA, phone.onTheLine)
    }

    // --- the band out of reach, or the app closed, while the phone rings ---

    @Test
    fun `a band that comes back while the phone rings shows who calls`() {
        ready()
        outOfReach()
        phone.ring(ANA)
        thingsSettle()
        val before = band.commands.size
        inReachAgain()
        shows(ANA)
        assertTrue("the band's answers never came", await { app.features.calls.quickReplies.value?.replies == band.replies && "17/0" in band.commands.drop(before) })
        thingsSettle()
        val since = band.commands.drop(before)
        assertEquals("it buzzes once", 1, since.count { it == "7/0" })
        assertTrue("a phone rings for half a minute, and this comes first: $since", since.indexOf("7/0") < since.indexOf("17/0"))
        band.turnDownCall()
        assertTrue("it still rings", await { phone.ringing == null })
        quiet()
    }

    /** Its owner may be back for minutes before the phone looks for the band again by itself, and it rings for half of one. */
    @Test
    fun `a call has the phone look for a band that was away for long`() {
        ready()
        leaveBehind()
        band.turnOn()
        connectedSoonAfter { phone.ring(ANA) }
        shows(ANA)
    }

    @Test
    fun `a call that begins as the band is carried away is there once it is back`() {
        ready()
        asItLeaves("incoming call (number known, contact false)") { phone.ring(ANA) }
        shows(ANA)
    }

    private fun overOutOfReach(end: () -> Unit) {
        ready()
        ring(ANA)
        outOfReach()
        end()
        thingsSettle()
        inReachAgain()
        quiet()
    }

    @Test
    fun `a call given up with the band out of reach leaves the wrist`() = overOutOfReach { phone.turnDown() }

    @Test
    fun `a call answered with the band out of reach leaves the wrist`() = overOutOfReach { phone.answer() }

    @Test
    fun `a call that ends as the band is carried away leaves the wrist`() {
        ready()
        ring(ANA)
        asItLeaves("call ended") { phone.turnDown() }
        quiet()
    }

    @Test
    fun `a call that ended with the app closed leaves the wrist`() {
        ready()
        ring(ANA)
        appRestarts { phone.turnDown() }
        connected()
        quiet()
    }

    @Test
    fun `a call that outlasts the app leaves the wrist when it ends`() {
        ready()
        ring(ANA)
        appRestarts()
        connected()
        thingsSettle()
        phone.turnDown()
        quiet()
    }

    @Test
    fun `an app that starts while the phone rings shows who calls, and the wrist can answer`() {
        ready()
        appRestarts { phone.ring(ANA) }
        connected()
        shows(ANA)
        assertTrue("the wrist offers no answer", await { band.offersReplies })
        band.replyToCall(ANSWER)
        assertTrue("it still rings", await { phone.onTheLine == ANA })
        quiet()
    }

    /** Android tells who begins to listen of the main SIM card only. */
    @Test
    fun `an app that starts while the other SIM card rings shows the call`() {
        ready()
        appRestarts { phone.ring(ANA, otherCard = true) }
        connected()
        shows("?")
        band.turnDownCall()
        assertTrue("it still rings", await { phone.ringing == null })
        quiet()
    }

    @Test
    fun `a band that shows no call isn't told that one ended`() {
        ready()
        phone.dial(ANA)
        thingsSettle()
        phone.hangUp()
        thingsSettle()
        outOfReach()
        inReachAgain()
        thingsSettle()
        assertEquals(0, count("7/1"))
    }

    // --- "mute" on the wrist ---

    private val sound get() = app.getSystemService(AudioManager::class.java)

    private val rings get() = !sound.isStreamMute(AudioManager.STREAM_RING)

    private fun muteOnTheWrist() {
        band.muteCall()
        assertTrue("it still rings aloud", await { !rings })
    }

    private fun doNotDisturb(on: Boolean) {
        val notices = app.getSystemService(NotificationManager::class.java)
        shadowOf(notices).setNotificationPolicyAccessGranted(true)
        notices.setInterruptionFilter(if (on) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL)
    }

    @Test
    fun `a ringer muted on the wrist sounds again after the call`() {
        ready()
        ring(ANA)
        muteOnTheWrist()
        assertEquals("muted, not turned down", ANA, phone.ringing)
        phone.turnDown()
        assertTrue("the next call won't be heard", await { rings })
        quiet()
    }

    private fun stays(mode: Int, dnd: Boolean = false) {
        ready()
        sound.ringerMode = mode
        doNotDisturb(dnd)
        ring(ANA)
        band.muteCall()
        thingsSettle()
        phone.turnDown()
        quiet()
        thingsSettle()
        doNotDisturb(false)
        assertEquals("what the phone is on", mode, sound.ringerMode)
    }

    @Test
    fun `a phone on vibrate stays so after a call muted on the wrist`() = stays(AudioManager.RINGER_MODE_VIBRATE)

    @Test
    fun `a phone on silent stays so after a call muted on the wrist`() = stays(AudioManager.RINGER_MODE_SILENT)

    @Test
    fun `a phone on vibrate stays so with Do Not Disturb on too`() = stays(AudioManager.RINGER_MODE_VIBRATE, dnd = true)

    @Test
    fun `with Do Not Disturb on the ringer sounds again too`() {
        ready()
        doNotDisturb(true)
        ring(ANA)
        muteOnTheWrist()
        phone.turnDown()
        assertTrue("the next call won't be heard", await { rings })
    }

    @Test
    fun `a phone put on vibrate while the wrist keeps it quiet stays on vibrate`() {
        ready()
        ring(ANA)
        muteOnTheWrist()
        sound.ringerMode = AudioManager.RINGER_MODE_VIBRATE
        phone.turnDown()
        quiet()
        thingsSettle()
        assertEquals("what the phone is on", AudioManager.RINGER_MODE_VIBRATE, sound.ringerMode)
        // It is nobody's business any more what happens to it at the next call.
        sound.ringerMode = AudioManager.RINGER_MODE_NORMAL
        sound.adjustStreamVolume(AudioManager.STREAM_RING, AudioManager.ADJUST_MUTE, 0)
        ring(BIA)
        phone.turnDown()
        quiet()
        thingsSettle()
        assertTrue("someone else had muted it", !rings)
    }

    @Test
    fun `a ringer muted on the wrist sounds again also when the call ended with the app closed`() {
        ready()
        ring(ANA)
        muteOnTheWrist()
        appRestarts { phone.turnDown() }
        assertTrue("the next call won't be heard", await { rings })
    }

    @Test
    fun `a ringer muted on the wrist sounds again after a call that outlasts the app`() {
        ready()
        ring(ANA)
        muteOnTheWrist()
        val before = buzzes
        val logins = count("7/9")
        appRestarts()
        connected()
        assertTrue("the app never went through all that comes after a login", await { count("7/9") > logins })
        thingsSettle()
        assertTrue("it rings aloud again before the call is over", !rings)
        assertEquals("the wrist buzzes again", before, buzzes)
        phone.turnDown()
        assertTrue("the next call won't be heard", await { rings })
        quiet()
    }

    /** Whoever takes the permission back closes the app too. */
    @Test
    fun `a ringer muted on the wrist sounds again also when the app may no longer know of calls`() {
        ready()
        ring(ANA)
        muteOnTheWrist()
        appRestarts { shadowOf(app).denyPermissions(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG) }
        assertTrue("the next call won't be heard", await { rings })
    }

    @Test
    fun `a call that the user made ring aloud again is muted again`() {
        ready()
        ring(ANA)
        muteOnTheWrist()
        sound.adjustStreamVolume(AudioManager.STREAM_RING, AudioManager.ADJUST_UNMUTE, 0) // the volume keys
        muteOnTheWrist()
        phone.turnDown()
        assertTrue("the next call won't be heard", await { rings })
    }

    @Test
    fun `a ringer that someone else keeps mute stays mute after a call muted on the wrist`() {
        ready()
        sound.adjustStreamVolume(AudioManager.STREAM_RING, AudioManager.ADJUST_MUTE, 0)
        ring(ANA)
        band.muteCall()
        thingsSettle()
        phone.turnDown()
        quiet()
        thingsSettle()
        assertTrue(!rings)
    }

    /** The end of the ringing got lost on the way. */
    @Test
    fun `mute on a call screen that the wrist still has leaves the ringer alone`() {
        ready()
        ring(ANA)
        band.deafTo += "7/1"
        phone.turnDown()
        thingsSettle()
        band.muteCall()
        thingsSettle()
        assertTrue("the next call won't be heard", rings)
    }

    @Test
    fun `a call muted on the wrist doesn't buzz there again`() {
        ready()
        ring(ANA)
        muteOnTheWrist()
        val before = buzzes
        val logins = count("7/9")
        outOfReach()
        inReachAgain()
        assertTrue("the app never went through all that comes after a login", await { count("7/9") > logins })
        thingsSettle()
        assertEquals(before, buzzes)
        phone.turnDown()
        quiet()
    }

    // --- a caller who hides the number ---

    @Test
    fun `a caller without a number is sent no text`() {
        ready()
        phone.ring("")
        shows("?")
        band.replyToCall("Já te ligo")
        assertTrue("it still rings", await { phone.ringing == null })
        assertNull("sent to nobody", shadowOf(app.getSystemService(SmsManager::class.java)).lastSentTextMessageParams)
        assertTrue("the wrist never hears that it didn't go", await { "7/14" in band.commands })
        quiet()
    }

    @Test
    fun `without a number there is nobody to text, and the wrist doesn't offer it`() {
        ready()
        app.features.update { it.copy(answerFromBand = false) }
        app.features.calls.syncAnswerEntry(on = false, force = true)
        assertTrue("${band.replies}", await { ANSWER !in band.replies && app.features.calls.quickReplies.value?.replies == band.replies })
        phone.ring("")
        shows("?")
        thingsSettle()
        assertTrue("it offers a text", !band.offersReplies)
        assertEquals("it buzzes once", 1, buzzes)
        phone.turnDown()
        quiet()
        ring(ANA)
        assertTrue("it offers none", band.offersReplies)
    }

    /** The phone app's own notice of a call that rings, with its "Decline", for an app with notification access. */
    private fun phoneAppShowsWhoCalls() {
        shadowOf(app.getSystemService(TelecomManager::class.java)).setDefaultDialerPackage(PHONE_APP)
        ContextCompat.registerReceiver(
            app,
            object : OtherApp() {
                override fun onReceive(context: Context, intent: Intent) {
                    phone.turnDown()
                }
            },
            IntentFilter(DECLINE),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        val decline = PendingIntent.getBroadcast(app, 1, Intent(DECLINE).setPackage(app.packageName), PendingIntent.FLAG_IMMUTABLE)
        val answer = PendingIntent.getBroadcast(app, 2, Intent("answer").setPackage(app.packageName), PendingIntent.FLAG_IMMUTABLE)
        val notice = NotificationCompat.Builder(app, "calls").setSmallIcon(R.mipmap.ic_launcher)
            .setStyle(NotificationCompat.CallStyle.forIncomingCall(Person.Builder().setName("Bia").build(), decline, answer))
            .build()
        listener = Robolectric.setupService(BandNotificationListener::class.java).also {
            shadowOf(it).addActiveNotification(PHONE_APP, 1, notice)
            it.onListenerConnected()
        }
    }

    private companion object {
        const val ANA = "11 91111-1111"
        const val BIA = "11 92222-2222"
        const val ANSWER = "Atender"
        const val PHONE_APP = "com.android.dialer"
        const val DECLINE = "decline"
    }
}
