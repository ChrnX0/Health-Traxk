package club.touchtech.openmemeband.ui

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.media.AudioManager
import android.os.SystemClock
import android.provider.Settings
import android.telephony.SmsManager
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.CallingApp
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.ShadowPhoneCalls
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.BandNotificationListener
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

/**
 * Calls in no order at all, the phone's own and those of two other apps, while the band comes and goes and Android closes the app. After
 * each thing the wrist shows the call that rings, the ringer is as the user has it, and nothing was done to any other call. A failure
 * tells everything that was done, in order; the same number does it all again.
 */
class RandomCallsTest : RealUse() {
    private class Act(val name: String, val weight: Int, val can: () -> Boolean, val run: () -> Unit)

    /** A call that rings, as the wrist has to show it: who calls, and the number or the app. */
    private class Ring(val who: String, val by: String) {
        override fun toString() = "$who, $by"
    }

    private lateinit var random: Random
    private val done = mutableListOf<String>()
    private val phone = ShadowPhoneCalls
    private val whatsApp by lazy { CallingApp(app) }
    private val telegram by lazy { CallingApp(app, "org.telegram.messenger", "Telegram") }
    private val names by lazy { mapOf(whatsApp to "WhatsApp", telegram to "Telegram") }
    private var listener: BandNotificationListener? = null

    // What whoever looks on knows.
    private var near = true
    private var registered = false
    private var appsOn = true

    /** Who calls on the phone's own line, and whom the user talks to there. */
    private var own: Ring? = null
    private var ownNumber: String? = null
    private var line: String? = null

    /** Without a number the phone's own can't be told from an app's call that Android tells of too. */
    private var takenForAnApps = false

    /** The same of the other apps: the one that began last at the end. */
    private val ringing = linkedMapOf<CallingApp, Ring>()
    private val began = mutableMapOf<CallingApp, Long>()
    private val talking = mutableMapOf<CallingApp, String>()

    /** "Mute" was pressed on the wrist for the call that is there, and the sound was taken with it. */
    private var muted = false
    private var hushed = false
    private var mode = AudioManager.RINGER_MODE_NORMAL

    /** Nobody knows for sure while this call rings. */
    private var soundUnsure: Ring? = null

    private var text: String? = null
    private var answer: Boolean? = null
    private var buzzesNow = 0..0

    private val sound get() = app.getSystemService(AudioManager::class.java)
    private val linked get() = app.bandManager.link.value is LinkState.Connected
    private val hidden get() = own != null && ownNumber == ""
    private val telling get() = whatsApp.tellsAndroid && (whatsApp in ringing || whatsApp in talking)
    private val buzzes get() = band.commands.count { it == "7/0" }

    /** The app asks for the quick replies once after each login, right after it has told the wrist who rings. */
    private val asked get() = band.commands.count { it == "7/9" }
    private var askedBefore = -1

    /** An app that has just started learns only after its first login what can be answered from the wrist, and then shows the call once more. */
    private var learns = false
    private val wrist get() = band.notices.values.filter { it.call }.map { "${it.title}, ${it.body}" }
    private val pressable get() = near && linked && wrist.isNotEmpty()

    /** The call whose turn it is on the wrist. */
    private fun front(): Ring? = own?.takeIf { ownNumber != "" } ?: (if (appsOn) ringing.values.lastOrNull() else null) ?: own?.takeIf { !takenForAnApps }

    private fun offers(call: Ring): Boolean {
        val by = ringing.entries.firstOrNull { it.value === call }?.key ?: return true
        return by.styled && (!by.answersOnItsPage || registered)
    }

    private fun someone() = listOf("Ana", "Bia", "Caio").random(random)

    private fun theApps(caller: CallingApp): List<Act> {
        val name = names.getValue(caller)
        return listOf(
            Act("$name rings", 4, { caller !in ringing && caller !in talking }) {
                if (caller === whatsApp) {
                    caller.tellsAndroid = own == null && line == null && random.nextBoolean()
                    caller.answersOnItsPage = random.nextInt(3) == 0
                } else {
                    caller.styled = random.nextBoolean()
                }
                val who = someone()
                done += "  $who, styled ${caller.styled}, tells Android ${caller.tellsAndroid}, answers on its page ${caller.answersOnItsPage}"
                ringing[caller] = Ring(who, name)
                began[caller] = SystemClock.elapsedRealtime()
                if (hidden) takenForAnApps = true
                caller.ring(who)
            },
            Act("taken in $name", 2, { caller in ringing }) {
                talking[caller] = ringing.remove(caller)!!.who
                caller.answer()
            },
            Act("$name's caller gives up", 3, { caller in ringing }) {
                ringing -= caller
                caller.giveUp()
            },
            Act("$name hangs up", 4, { caller in talking }) {
                talking -= caller
                caller.hangUp()
            },
            Act("$name says it again", 3, { caller in ringing || caller in talking }) { caller.show() },
        )
    }

    /** What others do, and the user on the phone. */
    private val world by lazy {
        listOf(
            Act("the phone rings", 5, { own == null && !telling }) {
                val number = listOf(ANA, BIA, "").random(random)
                done += "  ${number.ifEmpty { "a hidden number" }}"
                ownNumber = number
                own = if (number == "") Ring("?", "?") else Ring(number, number)
                takenForAnApps = ringing.isNotEmpty()
                phone.ring(number)
            },
            Act("taken on the phone", 2, { own != null }) {
                line = ownNumber
                own = null
                phone.answer()
            },
            Act("whoever called gives up", 3, { own != null }) {
                own = null
                phone.turnDown()
            },
            Act("hangs up", 4, { line != null }) {
                line = null
                phone.hangUp()
            },
            Act("calls someone", 1, { own == null && line == null && !telling }) {
                line = CAIO
                phone.dial(CAIO)
            },
        ) + theApps(whatsApp) + theApps(telegram)
    }

    private fun worldGoesOn() = pick(world).let {
        done += "  meanwhile: ${it.name}"
        it.run()
    }

    private fun pick(among: List<Act>): Act {
        val can = among.filter { it.can() }
        var at = random.nextInt(can.sumOf { it.weight })
        return can.first { a -> (at < a.weight).also { at -= a.weight } }
    }

    /** Whichever call the wrist shows stops ringing, unless it can't be turned down from there: then it is only muted. */
    private fun turnedDown() {
        val call = front()!!
        val by = ringing.entries.firstOrNull { it.value === call }?.key
        when {
            by != null && by.styled -> ringing -= by
            by != null -> mutes()
            line != null -> mutes() // a second one, and the phone app has no notice here
            else -> own = null
        }
    }

    private fun mutes() {
        muted = true
        if (mode == AudioManager.RINGER_MODE_NORMAL) hushed = true
    }

    private val acts by lazy {
        world + listOf(
            Act("turned down on the wrist", 5, { pressable }) {
                turnedDown()
                band.turnDownCall()
            },
            Act("muted on the wrist", 5, { pressable }) {
                mutes()
                band.muteCall()
            },
            Act("answered from the wrist", 4, { pressable && band.offersReplies }) {
                val call = front()!!
                val by = ringing.entries.firstOrNull { it.value === call }?.key
                answer = true
                if (by != null) {
                    talking[by] = call.who
                    ringing -= by
                    while (shadowOf(app).nextStartedActivity != null) Unit
                } else {
                    line = ownNumber
                    own = null
                }
                band.replyToCall("Atender")
                if (by?.answersOnItsPage == true) {
                    assertTrue("its page never opened", await { shadowOf(app).nextStartedActivity?.action == by.page })
                    by.answer()
                }
            },
            Act("a text from the wrist", 4, { pressable && band.offersReplies }) {
                val call = front()!!
                val mine = call === own && ownNumber != ""
                text = ownNumber.takeIf { mine }
                answer = mine
                turnedDown()
                band.replyToCall("Já te ligo")
                if (mine) {
                    val out = await { shadowOf(app.getSystemService(SmsManager::class.java)).lastSentTextMessageParams != null }
                    assertTrue("no text went", out)
                    shadowOf(app.getSystemService(SmsManager::class.java)).lastSentTextMessageParams.sentIntent.send(Activity.RESULT_OK)
                }
            },
            Act("walks away", 3, { near }) {
                near = false
                askedBefore = asked
                band.carryAway(noticedAfterMs = random.nextLong(100, 3_000))
            },
            Act("walks away as something happens", 2, { near }) {
                near = false
                askedBefore = asked
                band.carryAway(noticedAfterMs = random.nextLong(100, 3_000))
                worldGoesOn()
            },
            Act("comes near", 7, { !near }) {
                near = true
                band.turnOn()
            },
            Act("comes near as something happens", 3, { !near }) {
                near = true
                band.turnOn()
                settle(random.nextLong(60, 3_000))
                worldGoesOn()
            },
            Act("two things at once", 4, { true }) {
                val before = front()
                val unnamed = hidden
                worldGoesOn()
                val between = front()
                // The phone tells of its own a moment later than an app: where only their order says whose call it is, both ways would be right.
                if (!unnamed && !hidden) worldGoesOn()
                // One that came and went in between may have been noticed or not. If it was, the one before rings aloud again.
                if (between !== before && front() === before) soundUnsure = before
            },
            Act("the user changes the ringer", 2, { true }) {
                mode = listOf(AudioManager.RINGER_MODE_NORMAL, AudioManager.RINGER_MODE_VIBRATE, AudioManager.RINGER_MODE_SILENT).random(random)
                done += "  $mode"
                hushed = false // Android gives the sound back
                sound.ringerMode = mode
            },
            Act("Do Not Disturb", 1, { true }) {
                val notices = app.getSystemService(NotificationManager::class.java)
                val on = notices.currentInterruptionFilter <= NotificationManager.INTERRUPTION_FILTER_ALL
                done += "  $on"
                notices.setInterruptionFilter(if (on) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL)
            },
            // One that rings goes by the switch from the next thing told of it on.
            Act("switches the calls of apps", 1, { own == null && ringing.isEmpty() }) {
                appsOn = !appsOn
                done += "  $appsOn"
                app.features.update { it.copy(appCallsOn = appsOn) }
                assertTrue(await { app.features.state.value.appCallsOn == appsOn })
            },
            Act("time goes by", 2, { true }) { settle(random.nextLong(1_000, 12_000)) },
            Act("Android closes the app", 2, { true }) {
                val before = front()
                askedBefore = asked
                learns = true
                listener?.onListenerDisconnected()
                listener = null
                closedByAndroid(away = random.nextLong(2, 15)) { repeat(random.nextInt(3)) { worldGoesOn() } }
                takenForAnApps = ringing.isNotEmpty()
                // It has only the notices to go by: of two that ring, the one that said so last.
                names.keys.filter { it in ringing }.sortedBy { it.notice!!.postTime }.forEach { ringing[it] = ringing.remove(it)!! }
                // Only for the phone's own does it know that the user had muted one.
                val after = front()
                val kept = hushed && own != null
                soundUnsure = after.takeIf { hushed && own == null }
                muted = kept
                hushed = kept
                if (before !== after) done += "  $before is over, $after rings"
                listen()
                open()
            },
        )
    }

    private fun listen() {
        listener = Robolectric.setupService(BandNotificationListener::class.java).also { l ->
            names.keys.mapNotNull { it.notice }.forEach { shadowOf(l).addActiveNotification(it) }
            l.onListenerConnected()
        }
    }

    private fun problems(): List<String> = buildList {
        runServices()
        if (linked != near) add("the link is ${app.bandManager.link.value}")
        if (near && asked == askedBefore) add(NO_LOGIN)
        if (near && isNotEmpty()) return@buildList
        val rings = own?.let { ownNumber } ?: if (telling && whatsApp in ringing) "" else null
        val talks = line ?: if (telling && whatsApp in talking) "" else null
        if (phone.ringing != rings) add("${phone.ringing} rings on the phone, not $rings")
        if (phone.onTheLine != talks) add("${phone.onTheLine} is on the line, not $talks")
        names.forEach { (caller, name) ->
            if (caller.ringing != ringing[caller]?.who) add("${caller.ringing} rings in $name, not ${ringing[caller]?.who}")
            if (caller.onTheLine != talking[caller]) add("${caller.onTheLine} talks in $name, not ${talking[caller]}")
        }
        val call = front()
        if (near) {
            val shown = wrist
            // Muted there before the app said who calls, it stays as it is.
            val still = muted && (shown.isEmpty() || shown == listOf("?, ?"))
            if (shown != listOfNotNull(call?.toString()) && !still) add("the wrist shows $shown, not $call")
            if (call != null && !muted && shown.isNotEmpty() && band.offersReplies != offers(call)) add("the wrist offers ${band.offersReplies}")
        }
        val aloud = !sound.isStreamMute(AudioManager.STREAM_RING)
        if (aloud != (mode == AudioManager.RINGER_MODE_NORMAL && !hushed) && (soundUnsure == null || soundUnsure !== call)) add("the ringer is aloud: $aloud")
        val on = Settings.Global.getInt(app.contentResolver, Settings.Global.MODE_RINGER, AudioManager.RINGER_MODE_NORMAL)
        if (on != mode) add("the phone is on $on, not $mode")
        val sent = shadowOf(app.getSystemService(SmsManager::class.java)).lastSentTextMessageParams?.destinationAddress
        if (sent != text) add("a text went to $sent, not $text")
        if (answer != null && band.replyWent != answer) add("the wrist heard ${band.replyWent}, not $answer")
    }

    private fun check() {
        var since = SystemClock.elapsedRealtime()
        val wrong = linkedSetOf<List<String>>()
        val fine = await {
            problems().also {
                if (it.isNotEmpty()) wrong += it
                // How long the app waits before it calls for a band again is a matter of its own.
                if (NO_LOGIN in it) since = SystemClock.elapsedRealtime()
            }.isEmpty()
        }
        val took = SystemClock.elapsedRealtime() - since
        done += "  $took ms, wrist $wrist, muted $muted"
        val log = "\nafter\n${done.joinToString("\n")}\nlog\n${app.bandManager.log.value.takeLast(25).joinToString("\n")}"
        assertTrue("${problems()}, before that $wrong$log", fine)
        assertTrue("only after $took ms: $wrong$log", took < 30_000)
    }

    private fun live(seed: Int, acts: Int) {
        random = Random(seed)
        names.keys.forEach(::heard)
        ready()
        if (random.nextBoolean()) {
            registered = true
            registered()
        }
        done += "registered $registered"
        check()
        repeat(acts) {
            // No call rings for as long as the app waits before it gives one up.
            val late = ringing.keys.firstOrNull { SystemClock.elapsedRealtime() - began.getValue(it) > 50_000 }
            val act = if (late != null) this.acts.single { it.name == "${names[late]}'s caller gives up" } else pick(this.acts)
            val before = front()
            val ownBefore = own
            val wasNear = near
            val learnt = learns
            val buzzed = buzzes
            shadowOf(app.getSystemService(SmsManager::class.java)).clearLastSentTextMessageParams()
            band.replyWent = null
            text = null
            answer = null
            done += "${act.name}, near $near, own ${own?.let { ownNumber }}, line $line, apps ${ringing.values}, muted $muted, ringer $mode"
            runCatching(act.run).onFailure { throw AssertionError("${it.message}\nafter\n${done.joinToString("\n")}", it) }
            val after = front()
            val closed = act.name == "Android closes the app"
            // The phone that rang without a number, and by now an app that rings: for the app it is the same call.
            val same = before != null && before === own && takenForAnApps
            if (!closed && (after !== before && !same || own !== ownBefore && after == null)) {
                muted = false
                hushed = false
            }
            check()
            settle(1_500)
            check()
            if (near) learns = false
            val rang = buzzes - buzzed
            val may = when {
                !near -> 0..(if (wasNear) 1 else 0)
                after == null -> if ("things" in act.name || "something" in act.name || closed) 0..2 else 0..0
                "two things" in act.name || "something" in act.name || closed -> 0..3
                wasNear -> if (after !== before && !muted) 1..1 else 0..0
                else -> if (muted) 0..0 else if (learnt) 1..2 else 1..1
            }
            assertTrue("the wrist buzzed $rang times, not $may\nafter\n${done.joinToString("\n")}\nlog\n${app.bandManager.log.value.takeLast(25).joinToString("\n")}", rang in may)
        }
    }

    private fun ready() {
        shadowOf(app).grantPermissions(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.ANSWER_PHONE_CALLS, Manifest.permission.SEND_SMS)
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationPolicyAccessGranted(true)
        use()
        app.features.update { it.copy(callsOn = true) }
        assertTrue("the band never got its answers", await { app.features.state.value.callsOn && band.replies.first() == "Atender" && app.features.calls.quickReplies.value?.replies == band.replies })
        listen()
    }

    private fun heard(caller: CallingApp) {
        caller.tells = { sbn, there ->
            listener?.let {
                it.cancelNotification(sbn.key)
                if (there) shadowOf(it).addActiveNotification(sbn)
                if (there) it.onNotificationPosted(sbn) else it.onNotificationRemoved(sbn)
            }
        }
    }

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

    @Test
    fun `the wrist shows whoever rings, and nothing is done to another call`() = live(seed = 126, acts = 60)

    /** Android closes the app in this one while calls ring, and while the wrist has muted one. */
    @Test
    fun `nor when Android closes the app in the middle of a call`() = live(seed = 221, acts = 60)

    private companion object {
        const val NO_LOGIN = "the login isn't over"
        const val ANA = "11 91111-1111"
        const val BIA = "11 92222-2222"
        const val CAIO = "11 93333-3333"
    }
}
