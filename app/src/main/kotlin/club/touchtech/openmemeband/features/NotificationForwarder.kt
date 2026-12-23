package club.touchtech.openmemeband.features

import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.Alerts
import club.touchtech.openmemeband.protocol.features.BandNotification
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.NotificationRef
import club.touchtech.openmemeband.protocol.rules.AppRule
import club.touchtech.openmemeband.protocol.rules.Moment
import club.touchtech.openmemeband.protocol.rules.NotificationRules
import club.touchtech.openmemeband.protocol.rules.Verdict
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Sends the phone's notifications from apps the user picked to the band, and keeps dismissals in
 * sync both ways. Never logs titles or text: only package, id and length.
 */
class NotificationForwarder(
    private val context: Context,
    private val connection: BandLink,
    private val settings: () -> FeatureState,
    /** Whether the user's rules let a notification with this title through now. */
    private val lets: (String) -> Boolean = { true },
    /** Has [repeatDue] called at this moment, on [clock]; null: no longer needed. */
    private val wakeAt: (Long?) -> Unit = { RepeatAlarm.set(context, it) },
    /** In milliseconds, and going on while the phone sleeps. */
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    private data class Sent(
        val id: Int,
        val sbnKey: String,
        val packageName: String,
        /** What it says, to tell a repost from news. Null when it never got to the band. */
        val hash: Int?,
        val open: PendingIntent?,
        val note: BandNotification,
        /** For one of the app's own questions: what "Open on phone" means instead of opening something. */
        val answer: (() -> Unit)? = null,
    )

    private val byKey = LinkedHashMap<String, Sent>()
    private val byId = HashMap<Int, Sent>()

    /** Cleared on the phone with the band out of reach, which goes on showing them. */
    private val cleared = LinkedHashSet<NotificationRef>()

    /** Came, at a time of [clock], with the band out of reach. */
    private class Missed(val sbn: StatusBarNotification, val at: Long)

    /** By notification key, the oldest first; one that is cleared on the phone leaves. */
    private val missed = LinkedHashMap<String, Missed>()

    // Starts from the clock so ids from before an app restart don't collide with new ones on the band.
    private val nextId = AtomicInteger(((System.currentTimeMillis() / 1000) % 1_000_000).toInt() + 1)

    private val _recentApps = MutableStateFlow<List<String>>(emptyList())

    /** Packages that posted notifications since the app started, newest first, for the app picker. */
    val recentApps: StateFlow<List<String>> = _recentApps.asStateFlow()

    private var forwarded = 0
    private var ownSkipped = 0
    private var repeated = 0
    private var lastForwardAt: Instant? = null

    /** Why notifications were held back, for the log report. */
    private val held = java.util.EnumMap<Verdict, Int>(Verdict::class.java)

    /** When each app last buzzed the band, for its cooldown. */
    private val lastSentByApp = HashMap<String, Long>()

    /** Buzzes still to come for one notification. */
    private class Repeat(val every: Long, val times: Int, var next: Long, var round: Int = 1)

    /** By notification key. */
    private val repeats = HashMap<String, Repeat>()

    fun onPosted(sbn: StatusBarNotification) = forward(sbn, clock())

    /** [came] is when the phone got it, on [clock]. */
    @Synchronized
    private fun forward(sbn: StatusBarNotification, came: Long) {
        val pkg = sbn.packageName
        if (pkg == context.packageName) return
        val n = sbn.notification
        val isSummary = n.flags and Notification.FLAG_GROUP_SUMMARY != 0
        if (!sbn.isOngoing && !isSummary) _recentApps.update { (listOf(pkg) + (it - pkg)).take(MAX_RECENT_APPS) }

        val s = settings()
        if (!s.notificationsOn || pkg !in s.allowedApps) return
        if (sbn.isOngoing || isSummary || n.category == Notification.CATEGORY_CALL) return

        val content = extract(n) ?: return
        if (content.fromMe) {
            ownSkipped++ // your own reply added to the chat: nothing to tell you
            return
        }
        val hash = content.hashCode()
        val previous = byKey[sbn.key]
        if (previous != null && previous.hash == hash) return // same content re-posted (progress, "updating"…)

        val rule = s.ruleFor(pkg)
        val verdict = NotificationRules.decide(rule, s.globalRules, content.title, content.body, moment(pkg))
        if (verdict != Verdict.SEND) {
            held.merge(verdict, 1, Int::plus)
            return
        }
        if (!lets(content.title)) return

        // Reuse the id for an updated notification so the band replaces it rather than stacking.
        val id = previous?.id ?: nextId.getAndIncrement()
        val note = BandNotification(
            id = id,
            packageName = pkg,
            appName = appLabel(pkg),
            title = content.title,
            body = if (rule.titleOnly) "" else content.body,
            postedAt = LocalDateTime.ofInstant(Instant.ofEpochMilli(sbn.postTime), ZoneId.systemDefault()),
            key = sbn.key,
            openOnPhone = n.contentIntent != null,
        )
        val sent = Sent(id, sbn.key, pkg, hash, n.contentIntent, note)
        val label = "notification $id from $pkg (${note.body.length} chars)"
        if (!connection.send(Alerts.notify(note), label, onLost = { neverArrived(sent, Missed(sbn, came)) })) return miss(Missed(sbn, came))
        missed.remove(sbn.key)
        remember(sent)
        forwarded++
        lastForwardAt = Instant.now()
        lastSentByApp[pkg] = System.currentTimeMillis()
        scheduleRepeats(sbn.key, rule)
    }

    /** Keeps the newest ones for when the band is back. */
    private fun miss(one: Missed) {
        missed.remove(one.sbn.key)
        missed[one.sbn.key] = one
        while (missed.size > MISSED_AT_ONCE) missed.remove(missed.keys.first())
    }

    /** Sent to a band that was already gone, before the phone noticed. */
    @Synchronized
    private fun neverArrived(sent: Sent, one: Missed) {
        if (byKey[sent.sbnKey] !== sent) return // cleared or changed since
        // Stays under its id: the band may still show an older text of it.
        remember(sent.copy(hash = null))
        lastSentByApp -= sent.packageName // that buzz never happened
        miss(one)
    }

    /** Sends a question of the app's own to the band; [yes] runs when the user taps "Open on phone" there. */
    @Synchronized
    fun ask(id: String, title: String, body: String, yes: () -> Unit): Boolean {
        val key = "$QUESTION$id"
        val note = BandNotification(
            id = nextId.getAndIncrement(), packageName = context.packageName, appName = appLabel(context.packageName), title = title, body = body,
            postedAt = LocalDateTime.now(), key = key, openOnPhone = true,
        )
        if (!connection.isReady || !connection.send(Alerts.notify(note), "daily question")) return false
        remember(Sent(note.id, key, note.packageName, note.hashCode(), null, note, yes))
        return true
    }

    /** The question was answered: takes it off the band. */
    @Synchronized
    fun unask(id: String) {
        val sent = byKey.remove("$QUESTION$id") ?: return
        byId.remove(sent.id)
        clearOnBand(listOf(sent.ref), "dismiss daily question")
    }

    private fun moment(pkg: String): Moment {
        val now = System.currentTimeMillis()
        val local = LocalDateTime.now()
        val filter = context.getSystemService(NotificationManager::class.java)?.currentInterruptionFilter ?: NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        return Moment(
            minuteOfDay = local.hour * 60 + local.minute,
            screenOn = context.getSystemService(PowerManager::class.java)?.isInteractive == true,
            phoneDnd = filter > NotificationManager.INTERRUPTION_FILTER_ALL,
            nowMillis = now,
            lastSentMillis = lastSentByApp[pkg],
        )
    }

    /** Buzzes again every few minutes while the notification is still on the phone, if the app's rule says so. */
    private fun scheduleRepeats(key: String, rule: AppRule) {
        val every = rule.repeatEveryMinutes * 60_000L
        if (every <= 0 || rule.repeatTimes <= 0) return stopRepeats(key)
        repeats[key] = Repeat(every, rule.repeatTimes, clock() + every)
        wakeForNext()
    }

    private fun stopRepeats(key: String) {
        if (repeats.remove(key) != null) wakeForNext()
    }

    /** Buzzes again for every notification whose turn it is. */
    @Synchronized
    fun repeatDue() {
        val now = clock()
        repeats.filterValues { it.next <= now }.forEach { (key, r) ->
            if (realert(key, r.round) && r.round < r.times) {
                r.round++
                r.next = now + r.every
            } else {
                repeats -= key
            }
        }
        wakeForNext()
    }

    private fun wakeForNext() = wakeAt(repeats.values.minOfOrNull { it.next })

    /** Sends the notification again under a new id so the band buzzes. False once it's gone. */
    @Synchronized
    private fun realert(key: String, round: Int): Boolean {
        val sent = byKey[key] ?: return false
        val s = settings()
        if (!s.notificationsOn || sent.packageName !in s.allowedApps) return false
        val rule = s.ruleFor(sent.packageName)
        val verdict = NotificationRules.decide(rule, s.globalRules, sent.note.title, sent.note.body, moment(sent.packageName), checkCooldown = false)
        if (verdict != Verdict.SEND || !connection.isReady || !lets(sent.note.title)) return true // try again next round
        val id = nextId.getAndIncrement()
        val note = sent.note.copy(id = id)
        clearOnBand(listOf(sent.ref), "dismiss ${sent.id} before repeat", quiet = true)
        if (!connection.send(Alerts.notify(note), "repeat $round of notification from ${sent.packageName} as $id")) return true
        byId.remove(sent.id)
        remember(sent.copy(id = id, note = note))
        repeated++
        return true
    }

    @Synchronized
    fun onRemoved(sbn: StatusBarNotification) {
        stopRepeats(sbn.key)
        missed.remove(sbn.key)
        val sent = byKey.remove(sbn.key) ?: return
        byId.remove(sent.id)
        clearOnBand(listOf(sent.ref), "dismiss ${sent.id}")
    }

    private val Sent.ref get() = NotificationRef(id, packageName, sbnKey)

    /** Takes notifications off the band, now or once it is back in reach. */
    private fun clearOnBand(refs: List<NotificationRef>, label: String, quiet: Boolean = false) {
        if (!connection.send(Alerts.dismiss(refs), label, quiet, onLost = { stillThere(refs) })) stillThere(refs)
    }

    @Synchronized
    private fun stillThere(refs: List<NotificationRef>) {
        cleared += refs
        while (cleared.size > MAX_TRACKED) cleared.remove(cleared.first())
    }

    /**
     * The band is back in reach: takes off it what was read on the phone meanwhile, which it would go on showing for
     * good, and gives it what came meanwhile and wasn't read yet, if the user's rules still let it through.
     */
    @Synchronized
    fun onReady() {
        val gone = cleared.toList()
        cleared.clear()
        gone.chunked(REFS_AT_ONCE).forEach { clearOnBand(it, "dismiss ${it.size} cleared out of reach") }
        val late = missed.values.filter { clock() - it.at <= MISSED_FOR_MS }
        missed.clear()
        if (late.isNotEmpty()) LogBook.i("${late.size} notifications came out of reach")
        late.forEach { forward(it.sbn, it.at) }
    }

    @Synchronized
    fun onBand(event: Incoming) {
        when (event) {
            is Incoming.DismissedOnBand -> {
                // Seen on the band: stop buzzing again for these.
                event.refs.forEach { ref -> byId[ref.id]?.let { stopRepeats(it.sbnKey) } }
                // Swiped away on the band, a question still waits on the phone.
                val refs = event.refs.filter { byId[it.id]?.answer == null }
                if (!settings().dismissOnPhone || refs.isEmpty()) return
                val listener = BandNotificationListener.active ?: return LogBook.w("Band dismissed, but no listener access")
                refs.forEach { ref ->
                    val sent = byId.remove(ref.id) ?: return@forEach
                    byKey.remove(sent.sbnKey)
                    runCatching { listener.cancelNotification(sent.sbnKey) }
                        .onSuccess { LogBook.i("Cleared ${sent.id} on the phone") }
                        .onFailure { LogBook.w("Couldn't clear ${sent.id}", it) }
                }
            }
            is Incoming.OpenOnPhone -> {
                val sent = byId[event.ref.id]
                sent?.answer?.let { return it() }
                val intent = sent?.open ?: return LogBook.i("Open on phone: ${event.ref.id} not known any more")
                runCatching {
                    val options = ActivityOptions.makeBasic()
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
                        options.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS)
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        @Suppress("DEPRECATION") // replaced by ALLOW_ALWAYS in API 36
                        options.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                    }
                    intent.send(context, 0, null, null, null, null, options.toBundle())
                }.onSuccess { LogBook.i("Opened ${sent.id} on the phone") }
                    .onFailure { LogBook.w("Couldn't open ${sent.id}", it) }
            }
            else -> Unit
        }
    }

    fun report(): List<String> = listOf(
        "Notification access: ${hasAccess(context)} (listener bound: ${BandNotificationListener.active != null})",
        "Notifications on: ${settings().notificationsOn}, apps allowed: ${settings().allowedApps.size}, skip when screen on: ${settings().skipWhenScreenOn}",
        "Forwarded since start: $forwarded, repeats: $repeated, last: ${lastForwardAt ?: "-"}, live on band: ${byKey.size}",
        "Held back: ${if (held.isEmpty()) "none" else held.entries.joinToString { "${it.key.name.lowercase()} ${it.value}" }}; " +
            "quiet hours: ${settings().quietHours.enabled}, follow DND: ${settings().followPhoneDnd}, apps with rules: ${settings().appRules.size}; " +
            "own replies not forwarded: $ownSkipped",
    )

    private fun remember(sent: Sent) {
        byKey.remove(sent.sbnKey)
        byKey[sent.sbnKey] = sent
        byId[sent.id] = sent
        while (byKey.size > MAX_TRACKED) {
            val oldest = byKey.entries.first()
            byKey.remove(oldest.key)
            byId.remove(oldest.value.id)
        }
    }

    /** [fromMe]: the newest message in the chat is the user's own (a reply), not news. */
    private data class Content(val title: String, val body: String, val fromMe: Boolean = false)

    private fun extract(n: Notification): Content? {
        val extras = n.extras
        val messaging = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)
        val last = messaging?.messages?.lastOrNull()
        if (messaging != null && last != null) {
            // A message with no sender, or sent as the user, is the user's own.
            val me = messaging.user.name?.toString()
            val fromMe = last.person == null || (me != null && last.person?.name?.toString() == me && last.person?.key == messaging.user.key)
            val sender = last.person?.name?.toString()
            val conversation = messaging.conversationTitle?.toString()
            val text = last.text?.toString().orEmpty()
            // A group: the chat's name as the title and who wrote in front of the text. Some apps
            // name the chat without flagging it as a group, so a name that isn't the sender counts too.
            val group = conversation != null && sender != null && (messaging.isGroupConversation || conversation != sender)
            return if (group) {
                Content(conversation!!, "$sender: $text", fromMe)
            } else {
                Content(sender ?: conversation ?: extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty(), text, fromMe)
            }
        }
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val body = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            ?: extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.lastOrNull()?.toString()
            ?: ""
        if (title.isBlank() && body.isBlank()) return null
        return Content(title, body)
    }

    private fun appLabel(pkg: String): String = runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg)

    companion object {
        private const val MAX_TRACKED = 128
        private const val REFS_AT_ONCE = 10

        /** Each one buzzes: after hours apart, the newest are enough. The rest is on the phone. */
        private const val MISSED_AT_ONCE = 5
        private const val MISSED_FOR_MS = 3_600_000L
        private const val QUESTION = "question:"
        private const val MAX_RECENT_APPS = 30

        fun hasAccess(context: Context): Boolean {
            val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
            val mine = ComponentName(context, BandNotificationListener::class.java)
            return flat.split(':').any { ComponentName.unflattenFromString(it) == mine }
        }
    }
}
