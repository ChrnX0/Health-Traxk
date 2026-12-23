package club.touchtech.openmemeband.ui

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.telecom.TelecomManager
import android.telephony.SmsManager
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.ShadowPhoneCalls
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.BandNotificationListener
import org.junit.After
import org.junit.Assert.assertEquals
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
        assertTrue("the wrist shows ${band.caller}", await { band.caller == number })
    }

    private fun quiet() = assertTrue("the wrist still shows ${band.caller}", await { band.caller == null })

    /** Long enough for anything that is still on its way between the wrist and the phone. */
    private fun thingsSettle() = settle(1_500)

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

    /** The phone app's own notice of a call that rings, with its "Decline", for an app with notification access. */
    private fun phoneAppShowsWhoCalls() {
        shadowOf(app.getSystemService(TelecomManager::class.java)).setDefaultDialerPackage(PHONE_APP)
        ContextCompat.registerReceiver(
            app,
            object : BroadcastReceiver() {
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
