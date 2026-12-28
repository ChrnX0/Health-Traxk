package club.touchtech.openmemeband.features

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.ContactsContract
import android.service.notification.StatusBarNotification
import android.telecom.TelecomManager
import android.telephony.PhoneStateListener
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.data.CompanionLink
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.Alerts
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.rules.RingingCalls
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/** The band's quick SMS replies for calls, and how many it takes. */
data class QuickReplies(val replies: List<String>, val min: Int, val max: Int) {
    val supported: Boolean get() = max > 0
}

/**
 * Incoming calls on the band: caller on ring, close the call screen when it stops ringing,
 * reject/mute from the band, and quick SMS replies. Both hold for a band that was out of reach, and for an
 * app that was closed, when the phone began to ring or stopped. With "Answer from the band", one quick reply
 * is the "Answer call" entry: picking it answers the call (Android puts it on a connected headset, otherwise
 * the earpiece; switching to the speaker needs the watch companion role, deferred). The calls of other apps, such as
 * WhatsApp, are there too, by what their notices say ([AppCall]). Numbers, names and reply text are never logged.
 */
class CallAlerts(
    private val context: Context,
    private val connection: BandLink,
    private val settings: () -> FeatureState,
    /** Whether the user's rules let a call through: the contact's name, and whether the app may know it. */
    private val lets: (String?, Boolean) -> Boolean = { _, _ -> true },
    /** Whether a band is registered with Android, which otherwise opens no page of another app for this one. */
    private val registered: () -> Boolean = { CompanionLink.any(context) },
    /** Has the phone look for a band that is out of reach: it may be back by now. */
    private val seek: () -> Unit = {},
) {
    /** All that ring now, on the phone's own line and in other apps. */
    private val ringing = RingingCalls<AppCall>()

    /** The one among them that is the wrist's. Null too while none may be there, by the switch or by the user's rules. */
    private var front: RingingCalls.Call<AppCall>? = null

    /** The call screen of the band in reach: who calls, [under] it the number or the app, and whether it leads to the quick replies. */
    private class Screen(val call: RingingCalls.Call<AppCall>, val name: String?, val under: String?, val replies: Boolean)

    private var shown: Screen? = null

    /** The last call screen was that of an app's call: what stands under the name is no number to send a text to. */
    private var lastWasOfAnApp = false

    /** "Mute" was pressed on the wrist for the one in [front]. */
    private var muted = false

    /** The one that "Answer call" was picked for on the wrist, until it is known how that went. */
    private var answering: RingingCalls.Call<AppCall>? = null

    /** The bands with a call screen of ours: one out of reach keeps it when the call ends. */
    private val screens = ShownOnBands(context, "calls")
    private val ringer = Ringer(context)

    /** The user was in a call when the phone last told of anything but ringing: one that rings now is a second one. */
    @Volatile private var inCall = false
    private var calls = 0
    private var smsSent = 0
    private var smsFailed = 0
    private var answers = 0

    /**
     * The band follows every quick reply with a reject (7/2) about 60 ms later, since for it a reply
     * means "text them and hang up". Where the app has seen to the call, that one is ignored if it comes until this time.
     */
    @Volatile private var ignoreRejectUntil = 0L

    /** The "Answer call" entry is written at most once per connection, so a band that changes it can't loop. */
    @Volatile private var answerEntryWritten = false

    private val _quickReplies = MutableStateFlow<QuickReplies?>(null)

    /** What the band last reported; null until read after a connect. */
    val quickReplies: StateFlow<QuickReplies?> = _quickReplies.asStateFlow()

    private val _repliesRefused = MutableStateFlow(false)

    /** The band refused to send its quick replies. */
    val repliesRefused: StateFlow<Boolean> = _repliesRefused.asStateFlow()

    /** Quick replies on their way to the band; [told] is how it ends that the user is told. */
    private class Saving(val replies: List<String>, val told: (SettingOutcome) -> Boolean)

    @Volatile private var saving: Saving? = null
    private val _saves = MutableSharedFlow<SettingOutcome>(extraBufferCapacity = 4)

    /** How a save ended, when the user asked for it. */
    val saves: SharedFlow<SettingOutcome> = _saves.asSharedFlow()

    private val main = Handler(Looper.getMainLooper())
    private val replySeq = AtomicInteger()

    /** The quick reply waiting for the SMS sent-result, so the band gets exactly one answer. */
    @Volatile private var pendingReply: Int? = null

    private val smsSentReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            finishReply(intent.getIntExtra(EXTRA_REPLY_ID, -1), resultCode == Activity.RESULT_OK, "result code $resultCode")
        }
    }

    private val receiver = object : BroadcastReceiver() {
        @Suppress("DEPRECATION") // EXTRA_INCOMING_NUMBER is still the only way short of becoming a dialer.
        override fun onReceive(context: Context, intent: Intent) {
            val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE)
            val number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
            onPhoneState(state, number)
        }
    }

    /** Listens for call state; needs READ_PHONE_STATE (and READ_CALL_LOG for the number). */
    fun start() {
        val filter = IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED)
        runCatching { ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED) }
            .onFailure { LogBook.w("Couldn't listen for calls", it) }
        runCatching {
            ContextCompat.registerReceiver(context, smsSentReceiver, IntentFilter(ACTION_SMS_SENT), ContextCompat.RECEIVER_NOT_EXPORTED)
        }.onFailure { LogBook.w("Couldn't listen for SMS results", it) }
    }

    /**
     * Asks the phone what it is doing, once the settings are read. Android starts the app at any moment: the phone may ring by now, or
     * the call that the app had on the wrist, or had muted, may be over, and none of that is told again. Only who begins to listen
     * this way is told at once, with the number.
     */
    @Suppress("DEPRECATION") // what replaces it never tells the number
    @SuppressLint("MissingPermission") // refused without it
    fun askPhone() {
        val telephony = context.getSystemService(TelephonyManager::class.java)
        val once = object : PhoneStateListener(context.mainExecutor) {
            override fun onCallStateChanged(state: Int, number: String?) {
                main.post { runCatching { telephony.listen(this, LISTEN_NONE) } }
                // Of two SIM cards, who begins to listen is told of the main one only.
                when (callState() ?: state) {
                    TelephonyManager.CALL_STATE_RINGING -> {
                        // Started in the middle of a call, with another one ringing: it is the second that rings.
                        inCall = onTheLine()
                        muted = ringer.hushed
                        onPhoneState(TelephonyManager.EXTRA_STATE_RINGING, number)
                    }
                    TelephonyManager.CALL_STATE_OFFHOOK -> onPhoneState(TelephonyManager.EXTRA_STATE_OFFHOOK, number)
                    else -> onPhoneState(TelephonyManager.EXTRA_STATE_IDLE, number)
                }
            }
        }
        runCatching { telephony.listen(once, PhoneStateListener.LISTEN_CALL_STATE) }.onFailure {
            LogBook.i("The phone doesn't tell of its calls: ${it.javaClass.simpleName}")
            synchronized(this) { if (front == null) soundAgain() }
        }
    }

    /** After every login: tells the band what the phone does by now, and reads the band's quick replies. */
    fun onReady() {
        answerEntryWritten = false
        catchUp()
        readQuickReplies()
    }

    /** The phone may have begun to ring, or stopped, with the band out of reach. */
    @Synchronized
    private fun catchUp() {
        shown = null
        look()
    }

    fun readQuickReplies() {
        _repliesRefused.value = false
        connection.send(Alerts.cannedRepliesRequest(), "read quick replies")
    }

    /**
     * Replaces the band's quick SMS replies, padded or trimmed to what it accepts. "Answer call"
     * stays first when it's on, and isn't one of [replies].
     */
    fun setQuickReplies(replies: List<String>): Boolean {
        val current = _quickReplies.value ?: return false
        if (!current.supported) return false
        val cleaned = replies.map { it.trim() }.filter { it.isNotEmpty() && !isAnswer(it) }
        return write(current, if (wantAnswerEntry()) listOf(answerReply()) + cleaned else cleaned) { true }
    }

    /**
     * Adds or removes "Answer call" on the band to match the switch ([on]: its new value). On its
     * own after reading the band's list, at most once per connection; [force] when the user flips it.
     */
    fun syncAnswerEntry(on: Boolean = settings().answerFromBand, force: Boolean = false) {
        val current = _quickReplies.value ?: return
        if (!current.supported || (answerEntryWritten && !force)) return
        val want = on && granted(Manifest.permission.ANSWER_PHONE_CALLS)
        // Also when it's there in the other language: the phone's may have changed since.
        if (current.replies.filter(::isAnswer) == (if (want) listOf(answerReply()) else emptyList())) return
        answerEntryWritten = true
        val others = smsReplies(current.replies)
        write(current, if (want) listOf(answerReply()) + others else others) { force && it != SettingOutcome.CONFIRMED }
    }

    /** What was read stays as it is until the band sends its list again. */
    private fun write(current: QuickReplies, list: List<String>, told: (SettingOutcome) -> Boolean): Boolean {
        val cut = list.take(current.max)
        val padded = cut + List((current.min - cut.size).coerceAtLeast(0)) { FILLER }
        val ok = connection.send(Alerts.setCannedReplies(padded, current.min, current.max), "write ${padded.size} quick replies")
        if (ok) {
            val now = Saving(padded, told)
            saving = now
            main.postDelayed({ settle(now, SettingOutcome.NO_REPLY) }, SAVE_ANSWER_MS)
            connection.send(Alerts.cannedRepliesRequest(), "read quick replies back")
        }
        return ok
    }

    private fun settle(save: Saving?, outcome: SettingOutcome) {
        if (save == null || saving !== save) return
        saving = null
        LogBook.i("Quick replies save: ${outcome.name.lowercase()}")
        if (save.told(outcome)) _saves.tryEmit(outcome)
    }

    private fun answerReply() = context.getString(R.string.alerts_answer_reply)

    private fun wantAnswerEntry() = settings().answerFromBand && granted(Manifest.permission.ANSWER_PHONE_CALLS)

    private fun smsRepliesAllowed(): Boolean =
        granted(Manifest.permission.SEND_SMS) && _quickReplies.value?.let { it.supported && smsReplies(it.replies).isNotEmpty() } == true

    private fun answerAllowed(): Boolean =
        wantAnswerEntry() && _quickReplies.value?.replies?.any(::isAnswer) == true

    /** The broadcast comes twice when we may read the number: once without, once with it. */
    @Synchronized
    private fun onPhoneState(state: String?, told: String?) {
        val now = SystemClock.elapsedRealtime()
        when (state) {
            TelephonyManager.EXTRA_STATE_RINGING -> {
                val number = told?.takeIf { it.isNotBlank() } // it is told as "" when the caller hides it
                ringing.phoneRings(number, number?.takeIf { settings().callsOn }?.let(::contactName), now)
                look()
            }
            TelephonyManager.EXTRA_STATE_OFFHOOK, TelephonyManager.EXTRA_STATE_IDLE -> {
                inCall = state == TelephonyManager.EXTRA_STATE_OFFHOOK
                if (answering?.let { it.app == null } == true) answered(inCall)
                ringing.phoneStops(now)
                look()
                // Muted by an app that was closed since then, it has its sound back only now.
                if (front == null) soundAgain()
            }
        }
    }

    /** A notice of another app came up or changed. True when it says that a call rings there: it is told as a call, not as a message. */
    @Synchronized
    fun onPosted(sbn: StatusBarNotification): Boolean {
        val call = AppCall.of(context, sbn)
        if (call == null) {
            stops(sbn.key)
            return false
        }
        rings(sbn, call)
        look()
        return settings().let { it.callsOn && appsToo(it) }
    }

    /** That notice is gone. */
    @Synchronized
    fun onRemoved(sbn: StatusBarNotification) = stops(sbn.key)

    /** Android lets the app see the phone's notices only now, and these are the ones there are: a call may ring, or be over, since it last did. */
    @Synchronized
    fun onShade(shade: List<StatusBarNotification>) {
        val there = shade.mapNotNull { sbn -> AppCall.of(context, sbn)?.let { sbn to it } }.sortedBy { (sbn, _) -> sbn.postTime }
        (ringing.keys - there.map { (sbn, _) -> sbn.key }.toSet()).forEach(ringing::appStops)
        there.forEach { (sbn, call) -> rings(sbn, call) }
        look()
    }

    private fun rings(sbn: StatusBarNotification, call: AppCall) {
        // By the clock on the wall, which may have been set back since.
        val ago = (System.currentTimeMillis() - sbn.postTime).coerceAtLeast(0)
        ringing.appRings(sbn.key, call, call.name, SystemClock.elapsedRealtime() - ago)
    }

    /** It doesn't ring any more. Whether it was taken or is over, its notice doesn't say. */
    private fun stops(key: String) {
        if (key !in ringing.keys) return
        if (answering?.key == key) answered(true)
        ringing.appStops(key)
        look()
    }

    private val lookAgain = Runnable { look() }

    /** Brings to the wrist the call whose turn it is by now, and takes away the one whose turn is over. */
    @Synchronized
    private fun look() {
        val now = SystemClock.elapsedRealtime()
        val on = settings()
        val next = if (on.callsOn) ringing.front(now, appsToo(on)) { lets(it.name, if (it.app == null) mayName() else it.name != null) } else null
        val before = front
        front = next
        if (before !== next) {
            // The sound was taken for the one before. The phone that rings without a number may turn out to be an app's call: the same one.
            val same = before?.ofAnApp == true
            if (before != null && !same) soundAgain()
            if (next != null && !same) {
                calls++
                seek()
            }
        }
        if (next == null) closeScreen() else if (!muted) show(next)
        main.removeCallbacks(lookAgain)
        ringing.changesAt(now)?.let { main.postDelayed(lookAgain, it - now) }
    }

    /** As the page of these settings has it: where Android keeps the phone's calls from the app, those of other apps aren't told either. */
    private fun appsToo(on: FeatureState) = on.appCallsOn && granted(Manifest.permission.READ_PHONE_STATE)

    /** The app may know whose a number is. */
    private fun mayName() = granted(Manifest.permission.READ_CALL_LOG) && granted(Manifest.permission.READ_CONTACTS)

    /** Puts the call screen on the band, in the place of the one it may have. Each time it buzzes: not again for what is there already. */
    private fun show(call: RingingCalls.Call<AppCall>) {
        val wrist = context.wristText
        val screen = Screen(call, call.name?.let(wrist::name), call.app?.app?.let(wrist::name) ?: call.number, offersReplies(call))
        shown?.let { if (it.call === call && it.name == screen.name && it.under == screen.under && (it.replies || !screen.replies)) return }
        lastWasOfAnApp = call.app != null
        screens.shownOn(connection.readyAddress)
        val what = if (call.app != null) "incoming call of an app (caller ${call.name != null})" else "incoming call (number ${if (call.number != null) "known" else "hidden"}, contact ${call.name != null})"
        shown = screen.takeIf { connection.send(Alerts.incomingCall(it.name, it.under, LocalDateTime.now(), it.replies), what) }
    }

    /** Sent only to a band that has one of ours. */
    private fun closeScreen() {
        shown = null
        screens.takeBack(connection, Alerts.callEnded(), "call ended")
    }

    private fun offersReplies(call: RingingCalls.Call<AppCall>): Boolean {
        val app = call.app
        // Without a number there is nobody to text, and an app's call has none.
        return if (app != null) answerAllowed() && app.canAnswer(registered) else (call.number != null && smsRepliesAllowed()) || answerAllowed()
    }

    /** Takes the sound from the ringer and leaves the call ringing. */
    @Synchronized
    private fun mute() {
        if (front == null) return
        muted = true
        ringer.hush()
    }

    private fun soundAgain() {
        muted = false
        ringer.letSound()
    }

    @SuppressLint("MissingPermission") // checked just before use
    fun onBand(event: Incoming) {
        when (event) {
            Incoming.RejectCall -> if (SystemClock.elapsedRealtime() < ignoreRejectUntil) {
                ignoreRejectUntil = 0L
                LogBook.i("Band's own reject after a quick reply ignored")
            } else {
                turnDown("rejected from the band")
            }
            Incoming.MuteCall -> mute()
            is Incoming.SmsReply -> sendQuickReply(event)
            is Incoming.CannedReplies -> {
                _repliesRefused.value = false
                _quickReplies.value = QuickReplies(event.replies, event.min, event.max)
                saving?.let { settle(it, if (event.replies.filter { r -> r != FILLER } == it.replies.filter { r -> r != FILLER }) SettingOutcome.CONFIRMED else SettingOutcome.KEPT_OTHER) }
                LogBook.i("Band quick replies: ${event.replies.size} (min ${event.min}, max ${event.max}), answer entry ${event.replies.any(::isAnswer)}")
                syncAnswerEntry()
                look() // the call that rings gets them too, where the app had just started
            }
            is Incoming.Ack -> if (event.type == TYPE_NOTIFICATION && (event.status ?: 0) != 0) when (event.subtype) {
                SUB_CANNED_GET -> _repliesRefused.value = true
                SUB_CANNED_SET -> settle(saving, SettingOutcome.REFUSED)
            }
            else -> Unit
        }
    }

    /**
     * Turns down the call that rings, never another one. The band may still show the call screen of one that was
     * answered on the phone, and a call can ring in the middle of another. One that can't be turned down from here is muted.
     */
    @Synchronized
    private fun turnDown(why: String) {
        front?.app?.let { app ->
            val how = if (app.decline(context, registered)) "declined in the app" else "left ringing, muted".also { mute() }
            return LogBook.i("Call of an app $why: $how")
        }
        val rings = callState()?.let { it == TelephonyManager.CALL_STATE_RINGING } ?: (front != null)
        if (!rings) return LogBook.i("Call $why: none is ringing")
        val second = inCall && onTheLine()
        val how = when {
            !second && endCall() -> "ended"
            declineOnPhone() -> "declined in the phone app"
            else -> "left ringing, muted".also { mute() }
        }
        LogBook.i("Call $why${if (second) ", in the middle of another" else ""}: $how")
    }

    /** With a second call ringing, Android ends the one the user is in. */
    @SuppressLint("MissingPermission") // checked on the first line
    private fun endCall(): Boolean {
        if (!granted(Manifest.permission.ANSWER_PHONE_CALLS)) return false.also { LogBook.w("No permission to end calls") }
        return runCatching {
            @Suppress("DEPRECATION") // still works for companion apps; the replacement needs a full InCallService
            context.getSystemService(TelecomManager::class.java).endCall()
        }.onFailure { LogBook.w("Couldn't end the call", it) }.getOrDefault(false)
    }

    /**
     * Presses "Decline" on the phone app's own notice of the call that rings, which leaves any other call alone.
     * Needs notification access, and a phone app that builds that notice the way Android documents.
     */
    private fun declineOnPhone(): Boolean {
        val phoneApps = AppCall.phoneApps(context)
        val notices = runCatching { BandNotificationListener.active?.activeNotifications }.getOrNull().orEmpty().filter { it.packageName in phoneApps }
        val decline = notices.map { it.notification }.filter(AppCall::rings).firstNotNullOfOrNull(AppCall::declineOf)
            ?: return false.also { LogBook.i("The phone app offers no way to decline (${notices.size} notices)") }
        return runCatching { decline.touch(context) }.onFailure { LogBook.w("Couldn't decline in the phone app", it) }.isSuccess
    }

    /** What the phone's calls are doing now; its broadcasts come a moment later. */
    @SuppressLint("MissingPermission") // null without it
    private fun callState(): Int? = runCatching {
        @Suppress("DEPRECATION") // the replacement tells of one SIM card only
        context.getSystemService(TelephonyManager::class.java).callState
    }.getOrNull()

    /** Someone is on the line now: the first call may have ended while the second still rings, and no broadcast tells that. */
    private fun onTheLine(): Boolean =
        context.getSystemService(AudioManager::class.java).mode.let { it != AudioManager.MODE_NORMAL && it != AudioManager.MODE_RINGTONE }

    /** 7/13: text the caller the chosen reply, turn the call down, and answer 7/14 once the SMS is out. */
    @SuppressLint("MissingPermission") // checked just before use
    private fun sendQuickReply(reply: Incoming.SmsReply) {
        // Set first: the band's own reject may arrive while we're still in here.
        ignoreRejectUntil = SystemClock.elapsedRealtime() + IGNORE_REJECT_MS
        if (reply.message?.trim()?.let(::isAnswer) == true) return answerCall()
        val number = reply.number?.takeIf { !lastWasOfAnApp && it.any(Char::isDigit) } // "?" stands for one that isn't known
        val text = reply.message?.takeIf { it.isNotBlank() && it.trim() != FILLER }
        if (number == null || text == null || !granted(Manifest.permission.SEND_SMS)) {
            LogBook.w("Quick reply refused (number ${number != null}, text ${text != null}, SMS permission ${granted(Manifest.permission.SEND_SMS)})")
            smsFailed++
            ignoreRejectUntil = 0L // the band's own reject still turns the call down
            connection.send(Alerts.smsReplyResult(sent = false), "quick reply refused")
            return
        }
        val id = replySeq.incrementAndGet()
        pendingReply = id
        val sent = PendingIntent.getBroadcast(
            context,
            id,
            Intent(ACTION_SMS_SENT).setPackage(context.packageName).putExtra(EXTRA_REPLY_ID, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT,
        )
        runCatching {
            val sms = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            }
            val parts = sms.divideMessage(text)
            if (parts.size <= 1) {
                sms.sendTextMessage(number, null, text, sent, null)
            } else {
                // Only the last part reports back; the reply counts as sent when that one is.
                val intents = ArrayList<PendingIntent?>(List(parts.size) { i -> if (i == parts.lastIndex) sent else null })
                sms.sendMultipartTextMessage(number, null, parts, intents, null)
            }
        }.onSuccess {
            LogBook.i("Quick reply SMS queued")
            main.postDelayed({ finishReply(id, false, "no result in ${SMS_TIMEOUT_MS / 1000} s") }, SMS_TIMEOUT_MS)
        }.onFailure {
            LogBook.w("Couldn't send the quick reply", it)
            finishReply(id, false, "send failed")
        }
        turnDown("answered with a text")
    }

    /**
     * "Answer call" was picked on the band: pick up. Nobody says whether that will do, so the wrist hears how it went once the call
     * no longer rings. One that can't be answered goes on ringing: the band's own reject is ignored for it too.
     */
    @SuppressLint("MissingPermission") // checked just before use
    @Synchronized
    private fun answerCall() {
        val call = front
        val app = call?.app
        val asked = when {
            call == null -> false
            app != null -> app.answer(context, registered)
            else -> granted(Manifest.permission.ANSWER_PHONE_CALLS) && runCatching {
                @Suppress("DEPRECATION") // still works with ANSWER_PHONE_CALLS; the replacement needs a full InCallService
                context.getSystemService(TelecomManager::class.java).acceptRingingCall()
            }.onFailure { LogBook.w("Couldn't answer the call", it) }.isSuccess
        }
        if (!asked) return answered(false)
        answering = call
        main.postDelayed({ synchronized(this) { if (answering === call) answered(false) } }, ANSWER_MS)
    }

    private fun answered(ok: Boolean) {
        answering = null
        if (ok) answers++
        LogBook.i(if (ok) "Call answered from the band" else "Not answered from the band (ringing ${front != null}, of an app ${front?.app != null}, permission ${granted(Manifest.permission.ANSWER_PHONE_CALLS)})")
        connection.send(Alerts.smsReplyResult(sent = ok), "answer result")
    }

    private fun finishReply(id: Int, ok: Boolean, detail: String) {
        synchronized(this) {
            if (pendingReply != id) return
            pendingReply = null
        }
        if (ok) smsSent++ else smsFailed++
        LogBook.i("Quick reply ${if (ok) "sent" else "failed ($detail)"}")
        connection.send(Alerts.smsReplyResult(sent = ok), "quick reply result")
    }

    private fun contactName(number: String): String? {
        if (!granted(Manifest.permission.READ_CONTACTS)) return null
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        return runCatching {
            context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull()
    }

    private fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    fun report(): List<String> = listOf(
        "Calls on: ${settings().callsOn}, of other apps too: ${settings().appCallsOn}; phone state: ${granted(Manifest.permission.READ_PHONE_STATE)}, " +
            "call log (number): ${granted(Manifest.permission.READ_CALL_LOG)}, contacts: ${granted(Manifest.permission.READ_CONTACTS)}, " +
            "end calls: ${granted(Manifest.permission.ANSWER_PHONE_CALLS)}; calls shown since start: $calls; ringer kept mute: ${ringer.hushed}",
        "Quick replies: ${_quickReplies.value?.let { "${it.replies.size} on band (min ${it.min}, max ${it.max}), answer entry ${it.replies.any(::isAnswer)}" } ?: "not read"}; " +
            "SMS permission: ${granted(Manifest.permission.SEND_SMS)}; replies sent $smsSent, failed $smsFailed; answered from the band $answers",
    )

    companion object {
        private const val ACTION_SMS_SENT = "club.touchtech.openmemeband.QUICK_REPLY_SENT"
        private const val EXTRA_REPLY_ID = "reply"
        private const val SMS_TIMEOUT_MS = 20_000L
        private const val SAVE_ANSWER_MS = 8_000L
        private const val TYPE_NOTIFICATION = 7
        private const val SUB_CANNED_GET = 9
        private const val SUB_CANNED_SET = 12

        private const val IGNORE_REJECT_MS = 5_000L

        /** A call that still rings by then wasn't answered. */
        private const val ANSWER_MS = 5_000L

        /** The entry in every language the app has: one written in another language must never go out as a text. */
        private val ANSWER_REPLIES = setOf("Answer call", "Atender")

        /** Fills the list up to the fewest entries the band takes; never a message to anyone. */
        const val FILLER = "-"

        /** Is [reply] the entry that answers the call, rather than a text to send? */
        fun isAnswer(reply: String): Boolean = reply in ANSWER_REPLIES

        /** The SMS replies among what the band has: not padding, not "Answer call". */
        fun smsReplies(replies: List<String>): List<String> = replies.filter { it != FILLER && !isAnswer(it) }
    }
}
