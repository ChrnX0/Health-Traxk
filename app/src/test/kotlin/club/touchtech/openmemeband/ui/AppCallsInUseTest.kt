package club.touchtech.openmemeband.ui

import android.Manifest
import android.companion.CompanionDeviceManager
import android.media.AudioManager
import android.os.Looper
import android.os.SystemClock
import android.telecom.TelecomManager
import android.telephony.SmsManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.CallingApp
import club.touchtech.openmemeband.data.CallingApp.Button
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.ShadowPhoneCalls
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.BandNotificationListener
import club.touchtech.openmemeband.protocol.rules.Action
import club.touchtech.openmemeband.protocol.rules.Audience
import club.touchtech.openmemeband.protocol.rules.AutomationRule
import club.touchtech.openmemeband.protocol.rules.Trigger
import club.touchtech.openmemeband.ui.nav.Route
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.AssociationInfoBuilder

/** The calls of WhatsApp and the like on the wrist, where Android tells the app no more than what is in their notices. */
class AppCallsInUseTest : WholeTexts() {
    private val phone = ShadowPhoneCalls
    private val whatsApp by lazy { CallingApp(app) }
    private var listener: BandNotificationListener? = null

    @Before
    fun nobodyCalls() {
        phone.quiet()
        app.letReadNotifications()
    }

    @After
    fun hangUp() {
        phone.quiet()
        listener?.onListenerDisconnected()
        app.letReadNotifications(false)
    }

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
        heard(whatsApp)
        listen()
    }

    /** Android tells who listens of each notice that [caller] puts up or takes away. */
    private fun heard(caller: CallingApp) {
        caller.tells = { sbn, there ->
            listener?.let {
                it.cancelNotification(sbn.key)
                if (there) shadowOf(it).addActiveNotification(sbn)
                if (there) it.onNotificationPosted(sbn) else it.onNotificationRemoved(sbn)
            }
        }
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

    /** Not because the app gives up any call after two minutes, which go by while a test waits. */
    private fun soon(done: () -> Boolean): Boolean {
        val since = SystemClock.elapsedRealtime()
        return await(done) && SystemClock.elapsedRealtime() - since < 60_000
    }

    private fun quiet() {
        val over = soon { screen == null }
        assertTrue("the wrist shows $screen, or did for long", over)
    }

    private fun heardAgain() = assertTrue("the next call won't be heard", soon { aloud })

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

    /** How many times the app has asked the band for its quick replies: once after each login. */
    private val asked get() = band.commands.count { it == "7/9" }

    private val texts get() = shadowOf(app.getSystemService(SmsManager::class.java)).lastSentTextMessageParams

    private val aloud get() = !app.getSystemService(AudioManager::class.java).isStreamMute(AudioManager.STREAM_RING)

    private val switch get() = find(SWITCH) { SemanticsProperties.ToggleableState in it.config }

    private fun muteOnTheWrist() {
        band.muteCall()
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
        heardAgain()
        quiet()
    }

    /** As many apps do, to count the time. */
    @Test
    fun `a notice that comes up again each second buzzes once, and once taken it stays off the wrist`() {
        ready()
        rings("Ana")
        repeat(4) { settle(1_000); whatsApp.show() }
        thingsSettle()
        assertEquals("it buzzes once", 1, buzzes)
        whatsApp.answer()
        quiet()
        repeat(4) { settle(1_000); whatsApp.show() }
        thingsSettle()
        assertNull("the wrist shows $screen", screen)
        assertEquals("it buzzes for a call that was taken", 1, buzzes)
    }

    /** Of the calls of other apps the messages know nothing, unless the user wants no more than those. */
    @Test
    fun `a call isn't told as a message besides`() {
        ready()
        app.features.update { it.copy(notificationsOn = true, allowedApps = setOf("com.whatsapp")) }
        assertTrue(await { app.features.state.value.notificationsOn })
        whatsApp.plain = true
        rings("Ana")
        thingsSettle()
        assertEquals("told as ${band.notices.values}", 1, band.notices.size)
        whatsApp.giveUp()
        quiet()
        app.features.update { it.copy(appCallsOn = false) }
        assertTrue(await { !app.features.state.value.appCallsOn })
        whatsApp.ring("Bia")
        assertTrue("nothing tells of it", await { band.notices.values.singleOrNull()?.let { !it.call && it.title == "Bia" } == true })
    }

    /** With no page of the app on the phone's screen, Android opens none for the wrist until a band is registered, and says nothing. */
    @Test
    fun `an answer that opens a page is offered only with the band registered`() {
        ready()
        whatsApp.answersOnItsPage = true
        rings("Ana")
        thingsSettle()
        assertFalse("the wrist offers an answer that would do nothing", band.offersReplies)
        whatsApp.giveUp()
        quiet()
        registered()
        rings("Bia")
        assertTrue("the wrist offers no answer", band.offersReplies)
        while (shadowOf(app).nextStartedActivity != null) Unit
        band.replyToCall(ANSWER)
        assertTrue("its page never opened", await { shadowOf(app).nextStartedActivity?.action == whatsApp.page })
        whatsApp.answer() // that page does
        quiet()
        assertTrue("the wrist never hears that it was", await { band.replyWent == true })
    }

    /** Its buttons don't tell which of them does what, and the wrong one would take the call. */
    @Test
    fun `the call of an app that says less is there too, and turned down it is only muted`() {
        ready()
        whatsApp.styled = false
        rings("Ana")
        thingsSettle()
        assertFalse("the wrist offers an answer that nobody can give", band.offersReplies)
        band.turnDownCall()
        assertTrue("it still rings aloud", await { !aloud })
        assertEquals("Ana", whatsApp.ringing)
        whatsApp.answer()
        quiet()
        heardAgain()
    }

    /** The wrist sends back what stands under the name, as the number to text. */
    @Test
    fun `no text goes to an app that has a number for a name`() {
        ready()
        val ride = CallingApp(app, "com.taxis99", "99").also(::heard)
        ride.ring("Motorista")
        shows("Motorista", "99")
        band.replyToCall("Já te ligo")
        assertTrue("it still rings", await { ride.ringing == null })
        thingsSettle()
        assertNull("sent to ${texts?.destinationAddress}", texts)
        assertEquals("what the wrist was told", false, band.replyWent)
    }

    @Test
    fun `a rule that lets one person through holds back the others who call`() {
        ready()
        val rules = app.features.automations
        await { rules.view.value != null }
        rules.edit { listOf(AutomationRule("quiet", Trigger.WorkoutStarted, Action.LetThrough(Audience.PEOPLE), listOf("Ana"))) }
        band.startWorkout(STRENGTH)
        assertTrue("the rule never began", await { !rules.lets(call = false, name = "Bia") })
        whatsApp.ring("Bia")
        thingsSettle()
        assertNull("the wrist shows $screen", screen)
        whatsApp.giveUp()
        rings("Ana")
    }

    // --- its switch, and what the page says ---

    @Test
    fun `switched off on the page, only the phone's own calls are on the wrist`() {
        ready()
        go(Route.Alerts)
        tap(SWITCH)
        assertTrue("it is still on", await { !app.features.state.value.appCallsOn })
        whatsApp.tellsAndroid = true
        whatsApp.ring("Ana")
        thingsSettle()
        assertNull("the wrist shows $screen", screen)
        whatsApp.giveUp()
        thingsSettle()
        phone.ring(NUMBER)
        shows(NUMBER, NUMBER)
    }

    /** As the page says: without it the switch is off. */
    @Test
    fun `without the permission for the phone's calls they aren't told either`() {
        ready()
        shadowOf(app).denyPermissions(Manifest.permission.READ_PHONE_STATE)
        whatsApp.ring("Ana")
        thingsSettle()
        assertNull("the wrist shows $screen", screen)
    }

    @Test
    fun `the page says what an answer waits for, and has it done`() {
        ready()
        go(Route.Alerts)
        assertSees(MISSING)
        tap("Mostrar chamadas recebidas")
        assertGone(MISSING)
        assertTrue("there is no call to switch off", SemanticsProperties.Disabled in switch.config)
        tap("Mostrar chamadas recebidas")
        assertSees(MISSING)
        tap(SWITCH)
        assertGone(MISSING)
        tap(SWITCH)
        assertSees(MISSING)
        tap("Atender pela pulseira")
        assertGone(MISSING)
        tap("Atender pela pulseira")
        assertSees(MISSING)
        tap("Permitir")
        assertSees("“Atender” aparece também nas chamadas de outros apps")
        tap("Permitir")
        val companions = shadowOf(app.getSystemService(CompanionDeviceManager::class.java))
        val band = AssociationInfoBuilder.newBuilder().setId(1).setPackageName(app.packageName).setDeviceMacAddress(SimulatedBand.ADDRESS).build()
        companions.addAssociation(band)
        companions.lastAssociationCallback.onAssociationCreated(band)
        assertGone(MISSING)
    }

    /** They come with the notifications, which the user allows on a page of Android's. */
    @Test
    fun `without the notifications its switch is off, and asks for them`() {
        ready()
        leave()
        app.letReadNotifications(false)
        comeBack()
        go(Route.Alerts)
        fun on() = switch.config[SemanticsProperties.ToggleableState] == ToggleableState.On
        assertTrue("it says that they come", await { !on() })
        assertFalse(sees(MISSING))
        tap(SWITCH)
        assertSees("Permitir acesso às notificações")
        assertSees("Mostra quem está ligando pelo WhatsApp e por outros apps")
        leave()
        app.letReadNotifications()
        comeBack()
        assertTrue("it says that they don't come", await { on() })
    }

    @Test
    fun `what the page says is whole at every size`() {
        shadowOf(app).grantPermissions(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG)
        app.features.update { it.copy(callsOn = true) }
        assertTrue(await { app.features.state.value.callsOn })
        atEverySize {
            go(Route.Alerts)
            listOf(R.string.alerts_app_calls, R.string.alerts_app_calls_sub, R.string.alerts_app_calls_answer).forEach { assertSees(told(it)) }
            val alerts = still()
            tap(told(R.string.alerts_allow))
            assertSees(told(R.string.alerts_register_why_answer))
            alerts + still()
        }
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

    /** The phone rings without a number, and only a moment later there is a notice that says whose call it is. */
    @Test
    fun `muted on the wrist before its app says who calls, it stays muted`() {
        ready()
        phone.ringForAnApp()
        shows("?", "?")
        muteOnTheWrist()
        whatsApp.ring("Ana")
        thingsSettle()
        assertFalse("it rings aloud again", aloud)
        assertEquals("it buzzes once", 1, buzzes)
        phone.turnDown()
        whatsApp.giveUp()
        heardAgain()
        quiet()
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

    /** What the phone app itself shows of a call that rings. */
    @Test
    fun `the notice of the phone's own app isn't another call`() {
        ready()
        val phoneApp = CallingApp(app, "com.android.dialer", "Telefone").also(::heard)
        shadowOf(app.getSystemService(TelecomManager::class.java)).setDefaultDialerPackage("com.android.dialer")
        phoneApp.ring("Ana")
        phone.ring(NUMBER)
        shows(NUMBER, NUMBER)
        thingsSettle()
        assertEquals("it buzzes once", 1, buzzes)
        phone.turnDown()
        quiet()
        thingsSettle()
        assertNull("the wrist shows $screen", screen)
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

    /** Android takes the notices from the app's sight at times, and the app asks for that itself once a band is registered. */
    @Test
    fun `ended while the app saw no notices, it leaves the wrist once it sees them`() {
        ready()
        rings("Ana")
        listener?.onListenerDisconnected()
        listener = null
        whatsApp.giveUp()
        thingsSettle()
        assertEquals("Ana" to "WhatsApp", screen)
        listen()
        quiet()
    }

    /** An app that died in the middle of a call leaves its notice there. */
    @Test
    fun `a notice that has been there for long is no call`() {
        ready()
        whatsApp.age = 5 * 60_000
        val logins = asked
        appRestarts { whatsApp.ring("Ana") }
        // What rings goes to the wrist right before the app asks for the quick replies.
        assertTrue("the app never went through all that comes after a login", await { asked > logins })
        thingsSettle()
        assertNull("the wrist shows $screen", screen)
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
        const val SWITCH = "Chamadas de outros apps"
        const val MISSING = "Sem registrar a pulseira no Android, “Atender” pode não aparecer nas chamadas de outros apps."
    }
}
