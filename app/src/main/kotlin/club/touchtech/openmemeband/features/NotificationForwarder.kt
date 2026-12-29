package club.touchtech.openmemeband.features

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.data.CompanionLink
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.activity.WristQuestions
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
 *
 * What the band shows outlives the app, so it is written down: see [KeptNotifications].
 */
class NotificationForwarder(
    private val context: Context,
    private val connection: BandLink,
    private val settings: () -> FeatureState,
    /** Whether the user's rules let a notification with this title through now. */
    private val lets: (String) -> Boolean = { true },
    /** Has [repeatDue] called at this moment, on [clock]; null: no longer needed. */
    private val wakeAt: (Long?) -> Unit = { RepeatAlarm.set(context, it) },
    /** The app's own question with this id, about this day, got a yes on the wrist: "Open on phone" there. */
    private val yes: (String, Long) -> Unit = { _, _ -> },
    /** Whether a band is registered with Android, which then gives the app the texts with verification codes and lets it open other apps' pages. */
    private val registered: () -> Boolean = { CompanionLink.any(context) },
    /** Has Android look again at whether one is. */
    private val bindAgain: () -> Unit = { BandNotificationListener.bindAgain(context) },
    /** Has the phone look for a band that is out of reach and that something waits for: it may be back by now. */
    private val seek: () -> Unit = {},
    /** In milliseconds, and going on while the phone sleeps. */
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    private data class Sent(
        val id: Int,
        val sbnKey: String,
        val packageName: String,
        /** What it says, to tell a repost from news. Null when it never got to the band. */
        val hash: Int?,
        /** Android doesn't let it be written down: after a restart, null until [catchUp]. */
        var open: PendingIntent? = null,
        /** To say it again, as the band can show it. Null after a restart, which ends the repeats. */
        val note: BandNotification? = null,
        /** The same as it came, for the rules. */
        val said: Content? = null,
        /** For one of the app's own questions: the day it is about. */
        val day: Long? = null,
        /** When the message it shows was written, in a chat. Null after a restart. */
        val written: Long? = null,
        /** When the phone got what it says. 0 after a restart: before all that comes then. */
        val posted: Long = 0,
        /** Swiped away on the band, while it stays on the phone. After a restart nobody knows. */
        var swiped: Boolean = false,
    ) {
        /** Who tells it since [handOver], and has to know if the band never got it, and when it came. */
        var heir: ((Long) -> Unit)? = null
    }

    private val byKey = LinkedHashMap<String, Sent>()
    private val byId = HashMap<Int, Sent>()

    /** Cleared on the phone with the band out of reach, which goes on showing them. */
    private val cleared = LinkedHashSet<NotificationRef>()

    /** Came, at a time of [clock], with the band out of reach. */
    private class Missed(val sbn: StatusBarNotification, val at: Long)

    /** By notification key, the oldest first; one that is cleared on the phone leaves. */
    private val missed = LinkedHashMap<String, Missed>()

    /** One of the app's own, asked at a time of [clock] with the band out of reach. */
    private class Question(val sent: Sent, val note: BandNotification, val at: Long)

    /** By the key it has on the band. */
    private val unasked = LinkedHashMap<String, Question>()

    /** Keys of the ones that were waiting for the band when the app was closed, until [catchUp] finds them again. */
    private var waiting = emptySet<String>()

    private val hiddenTexts = HiddenTexts(context)

    /** The ones on the phone whose text Android keeps from the app: when each came, by its key. */
    private val hidden = HashMap<String, Long>()

    /** Once is enough: if Android still hides the codes after that, there is nothing more to do. */
    private var boundAgain = false

    /** When the newest one that went through the user's rules came, on the phone's clock. What came later was never seen. */
    private var judged: Long? = null

    /** Android tells the app what comes, and the app didn't look yet at what came before that. */
    private var behind = false

    init {
        val kept = KeptNotifications.read(context)
        kept.shown.forEach { remember(Sent(it.ref.id, it.ref.key.orEmpty(), it.ref.packageName, it.content, day = it.day)) }
        cleared += kept.leaving
        waiting = kept.waiting
        judged = kept.judged
    }

    private fun keep() = KeptNotifications(
        shown = byKey.values.map { KeptNotifications.Shown(it.ref, it.hash, it.day) },
        leaving = cleared.toList(),
        waiting = waiting + missed.keys,
        judged = judged,
    ).write(context)

    // Past the clock, and past the ones the band still has from before an app restart: under the same id, a new one would take an older one's place.
    private val nextId = AtomicInteger(
        maxOf(((System.currentTimeMillis() / 1000) % 1_000_000).toInt(), byId.keys.maxOrNull() ?: 0, cleared.maxOfOrNull { it.id } ?: 0) + 1,
    )

    private val _recentApps = MutableStateFlow<List<String>>(emptyList())

    /** Packages that posted notifications since the app started, or whose are on the phone, newest first, for the app picker. */
    val recentApps: StateFlow<List<String>> = _recentApps.asStateFlow()

    private var forwarded = 0
    private var ownSkipped = 0
    private var repeated = 0
    private var lastForwardAt: Instant? = null

    /** How many came without their text, for the log report. */
    private val withoutText = java.util.EnumMap<Hidden, Int>(Hidden::class.java)

    /** Why notifications were held back, for the log report. */
    private val held = java.util.EnumMap<Verdict, Int>(Verdict::class.java)

    /** When each app last buzzed the band, for its cooldown. */
    private val lastSentByApp = HashMap<String, Long>()

    /** Buzzes still to come for one notification. */
    private class Repeat(val of: StatusBarNotification, val every: Long, val times: Int, var next: Long, var round: Int = 1)

    /** By notification key. */
    private val repeats = HashMap<String, Repeat>()

    @Synchronized
    fun onPosted(sbn: StatusBarNotification) {
        seen(sbn)
        if (!isWanted(sbn)) return
        // Closed before it looked, the app would take the ones that came without it for seen.
        if (!behind) judged = maxOf(judged ?: 0, sbn.postTime)
        forward(sbn, clock())
        keep()
    }

    /**
     * Shows on the band one of the app's own that was just put in the phone's shade, under the [id] it has there. The user's rules
     * hold it back like any other, and from then on it is like any other: it waits for the band, opens on the phone and leaves with
     * the phone's. One that is news for a moment only doesn't [wait][waits], and one that isn't in the shade leaves with [untell].
     */
    @Synchronized
    fun tell(id: Int, notice: Notification, waits: Boolean = true) {
        forward(own(id, notice), clock(), waits)
        keep()
    }

    /** Takes back what [tell] showed under this [id]: the next one buzzes even if it says the same. */
    fun untell(id: Int) = onRemoved(own(id, Notification()))

    /** Android takes a moment to list a new one among the active, so it is put together here, with the same key. */
    @Suppress("DEPRECATION") // the only public constructor
    private fun own(id: Int, notice: Notification) = StatusBarNotification(
        context.packageName, context.packageName, id, null, Process.myUid(), Process.myPid(), 0, notice, Process.myUserHandle(), System.currentTimeMillis(),
    )

    /** For the app picker: who says something on this phone. */
    private fun seen(sbn: StatusBarNotification) {
        if (sbn.isOwn || sbn.isOngoing || sbn.isSummary) return
        _recentApps.update { (listOf(sbn.packageName) + (it - sbn.packageName)).take(MAX_RECENT_APPS) }
    }

    private val StatusBarNotification.isSummary get() = notification.flags and Notification.FLAG_GROUP_SUMMARY != 0

    private val StatusBarNotification.isOwn get() = packageName == context.packageName

    /** When what it tells happened, as the app that posted it says. */
    private val StatusBarNotification.cameAt get() = notification.`when`.takeIf { it > 0 } ?: postTime

    /** Whether it is a message of an app the user picked. The rules come after, in [forward]. */
    private fun isWanted(sbn: StatusBarNotification): Boolean {
        val s = settings()
        return s.notificationsOn && sbn.packageName in s.allowedApps && !sbn.isOwn &&
            !sbn.isOngoing && !sbn.isSummary && sbn.notification.category != Notification.CATEGORY_CALL
    }

    /** [came] is when the phone got it, on [clock]. Out of reach it is kept for when the band is back, if it [waits]. */
    private fun forward(sbn: StatusBarNotification, came: Long, waits: Boolean = true) {
        val pkg = sbn.packageName
        val n = sbn.notification
        val s = settings()
        val content = extract(sbn) ?: return
        if (content.fromMe) {
            ownSkipped++ // your own reply added to the chat: nothing to tell you, neither late nor again
            stopWaiting(sbn.key)
            stopRepeats(sbn.key)
            return
        }
        // The text of one that came without it takes its place: it isn't one more to space out.
        if (content.hidden == null && hidden.remove(sbn.key) == sbn.cameAt) lastSentByApp -= pkg
        val hash = content.mark
        val previous = byKey[sbn.key]
        if (previous != null && previous.hash == hash && !content.isAfter(previous.written)) {
            stopWaiting(sbn.key) // it said something else for a while, out of reach
            return // same content re-posted (progress, "updating"…)
        }
        content.hidden?.let { cameWithoutText(sbn, it) }

        val rule = s.ruleFor(pkg)
        val verdict = NotificationRules.decide(rule, s.globalRules, content.title, content.body, moment(pkg))
        if (verdict != Verdict.SEND) {
            held.merge(verdict, 1, Int::plus)
            return
        }
        if (!lets(content.title)) return

        // Under the same id the band puts it in the card of the one before, and under another in a card of its own.
        val id = previous?.id ?: nextId.getAndIncrement()
        val wrist = context.wristText
        // Why there is no code, and where to have the next ones: "sensitive content hidden" would help nobody.
        val body = if (content.hidden == Hidden.CODE && !registered()) context.getString(R.string.alerts_codes_on_band, context.getString(R.string.alerts_title)) else content.body
        val note = BandNotification(
            id = id,
            packageName = pkg,
            appName = wrist.name(context.appLabel(pkg)),
            title = if (n.category in NAMED_BY_EMOJIS) wrist.message(content.title, names = s.emojiNames) else wrist.title(content.title),
            body = if (rule.titleOnly) "" else wrist.message(body, content.from, s.emojiNames),
            postedAt = LocalDateTime.ofInstant(Instant.ofEpochMilli(sbn.postTime), ZoneId.systemDefault()),
            key = sbn.key,
            openOnPhone = n.contentIntent?.let(::wouldOpen) == true,
        )
        val sent = Sent(id, sbn.key, pkg, hash, n.contentIntent, note, content, written = content.times.lastOrNull(), posted = sbn.postTime)
        val label = "notification $id from $pkg (${note.body.length} chars)"
        val late = if (waits) Missed(sbn, came) else null
        if (!connection.send(Alerts.notify(note), label, onLost = { neverArrived(sent, late) })) {
            if (late != null) {
                miss(late)
                seek()
            }
            return
        }
        stopWaiting(sbn.key)
        remember(sent)
        forwarded++
        lastForwardAt = Instant.now()
        lastSentByApp[pkg] = System.currentTimeMillis()
        scheduleRepeats(sbn, rule)
    }

    /** Whether "Open on phone" on the wrist would do it. An app that isn't on the screen opens another one's page only with a band registered. */
    private fun wouldOpen(tap: PendingIntent) = !tap.opensPage || registered()

    /** Android kept from the app what this one says. */
    private fun cameWithoutText(sbn: StatusBarNotification, why: Hidden) {
        if (hidden.put(sbn.key, sbn.cameAt) == sbn.cameAt) return // it was waiting for the band
        withoutText.merge(why, 1, Int::plus)
        // Android looks at whether a band is registered only when it begins to give the app the notifications.
        if (why != Hidden.LOCKED && !boundAgain && registered()) {
            boundAgain = true
            bindAgain()
        }
    }

    /** Nothing of the notice with this [key] is still to go to the band. False when nothing was. */
    private fun stopWaiting(key: String): Boolean {
        val waited = missed.remove(key) != null || key in waiting
        waiting -= key
        return waited
    }

    /** Keeps the newest ones for when the band is back. */
    private fun miss(one: Missed) {
        missed.remove(one.sbn.key)
        missed[one.sbn.key] = one
        while (missed.size > MISSED_AT_ONCE) missed.remove(missed.keys.first())
    }

    /** Sent to a band that was already gone, before the phone noticed. */
    private fun neverArrived(sent: Sent, one: Missed?) {
        val heir = synchronized(this) {
            lastSentByApp -= sent.packageName // that buzz never happened
            if (byKey[sent.sbnKey] === sent) {
                // Stays under its id: the band may still show an older text of it.
                remember(sent.copy(hash = null))
                one?.let(::miss)
                keep()
            }
            sent.heir
        }
        // The heir has a lock of its own, under which it asks this class.
        if (one != null) heir?.invoke(one.at)
    }

    /**
     * Asks a question of the app's own, about [day], on the band, at once or when it is back in reach. The one from the day
     * before leaves it, answered or not.
     */
    @Synchronized
    fun ask(id: String, day: Long, title: String, body: String) {
        unask(id)
        val key = "$QUESTION$id"
        val wrist = context.wristText
        val note = BandNotification(
            id = nextId.getAndIncrement(), packageName = context.packageName, appName = context.appLabel(context.packageName), title = wrist.title(title), body = wrist.message(body),
            postedAt = LocalDateTime.now(), key = key, openOnPhone = true,
        )
        put(Question(Sent(note.id, key, note.packageName, note.hashCode(), note = note, day = day), note, clock()))
        keep()
    }

    private fun put(question: Question) {
        val sent = question.sent
        if (!connection.send(Alerts.notify(question.note), "daily question", onLost = { unheard(question) })) return waitWith(question)
        remember(sent)
    }

    private fun waitWith(question: Question) {
        unasked[question.sent.sbnKey] = question
    }

    /** The band was already gone when it was asked. */
    @Synchronized
    private fun unheard(question: Question) {
        if (byKey[question.sent.sbnKey] !== question.sent) return // answered since
        byKey.remove(question.sent.sbnKey)
        byId.remove(question.sent.id)
        waitWith(question)
        keep()
    }

    /** The question was answered, or isn't asked any more: takes it off the band. */
    @Synchronized
    fun unask(id: String) {
        unasked.remove("$QUESTION$id")
        val sent = byKey.remove("$QUESTION$id") ?: return
        byId.remove(sent.id)
        clearOnBand(listOf(sent.ref), "dismiss daily question")
        keep()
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
    private fun scheduleRepeats(sbn: StatusBarNotification, rule: AppRule) {
        val every = rule.repeatEveryMinutes * 60_000L
        if (every <= 0 || rule.repeatTimes <= 0) return stopRepeats(sbn.key)
        repeats[sbn.key] = Repeat(sbn, every, rule.repeatTimes, clock() + every)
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
            if (realert(key, r) && r.round < r.times) {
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
    private fun realert(key: String, repeat: Repeat): Boolean {
        val sent = byKey[key] ?: return false
        val said = sent.said ?: return false
        val s = settings()
        if (!s.notificationsOn || sent.packageName !in s.allowedApps) return false
        val rule = s.ruleFor(sent.packageName)
        val verdict = NotificationRules.decide(rule, s.globalRules, said.title, said.body, moment(sent.packageName), checkCooldown = false)
        if (verdict != Verdict.SEND || !connection.isReady || !lets(said.title)) return true // try again next round
        val id = nextId.getAndIncrement()
        val note = (sent.note ?: return false).copy(id = id)
        clearOnBand(listOf(sent.ref), "dismiss ${sent.id} before repeat", quiet = true)
        byId.remove(sent.id)
        val again = sent.copy(id = id, note = note)
        remember(again)
        val late = Missed(repeat.of, clock())
        if (!connection.send(Alerts.notify(note), "repeat ${repeat.round} of notification from ${sent.packageName} as $id", onLost = { neverArrived(again, late) })) {
            neverArrived(again, late)
            return false
        }
        repeated++
        keep()
        return true
    }

    @Synchronized
    fun onRemoved(sbn: StatusBarNotification) {
        stopRepeats(sbn.key)
        hidden -= sbn.key
        val waited = stopWaiting(sbn.key)
        val sent = byKey.remove(sbn.key)
        if (sent != null) {
            byId.remove(sent.id)
            clearOnBand(listOf(sent.ref), "dismiss ${sent.id}")
        }
        if (waited || sent != null) keep()
    }

    /** Whether the band shows a text of the notice with this [key], or gets one as soon as it is back. */
    @Synchronized
    internal fun has(key: String): Boolean = key in missed || key in waiting || byKey[key]?.let { it.hash != null && !it.swiped } == true

    /**
     * What a notice was until [handOver]: when the phone [posted] the text that the band shows, null when it shows none, and since when, on
     * [clock], one waited for the band.
     */
    internal class Before(val posted: Long?, val missedAt: Long?)

    /**
     * From now on [LiveNotices] tells this one: it leaves the band here, and doesn't wait for it any more. If it turns out that the band was
     * already gone when it was sent there, [neverArrived] is told when it came.
     */
    @Synchronized
    internal fun handOver(sbn: StatusBarNotification, neverArrived: (Long) -> Unit): Before {
        val sent = byKey[sbn.key]
        sent?.heir = neverArrived
        // Of one that waited when the app was closed nobody knows any more when it came.
        val missedAt = missed[sbn.key]?.at ?: if (sbn.key in waiting) clock() - (System.currentTimeMillis() - sbn.postTime) else null
        onRemoved(sbn)
        return Before(posted = sent?.takeIf { it.hash != null }?.posted, missedAt)
    }

    /** What the user's rules for this app say now of a notice with this title and text. */
    @Synchronized
    internal fun verdict(packageName: String, title: String, text: String): Verdict {
        val s = settings()
        return NotificationRules.decide(s.ruleFor(packageName), s.globalRules, title, text, moment(packageName))
    }

    /** This app made the band vibrate in another way: that counts for its cooldown. */
    @Synchronized
    internal fun buzzed(packageName: String) {
        lastSentByApp[packageName] = System.currentTimeMillis()
    }

    /** That vibration never happened. */
    @Synchronized
    internal fun neverBuzzed(packageName: String) {
        lastSentByApp -= packageName
    }

    /** An id that nothing on the band has. */
    internal fun newId(): Int = nextId.getAndIncrement()

    /** Up to this one they are taken. */
    internal fun idsGoPast(id: Int) {
        nextId.updateAndGet { maxOf(it, id + 1) }
    }

    /** Takes off the band what has an id from [newId], now or once the band is back in reach. */
    @Synchronized
    internal fun takeOff(ref: NotificationRef, label: String, quiet: Boolean = false) = clearOnBand(listOf(ref), label, quiet)

    /**
     * Until when the app saw what came, for the [catchUp] that has to follow. Before the first time, what is on the phone is none of the
     * band's business.
     */
    @Synchronized
    fun sawUntil(): Long {
        behind = true
        return judged ?: System.currentTimeMillis().also {
            judged = it
            keep()
        }
    }

    /**
     * The app sees the phone's notifications again, after Android closed it or only stopped telling it. [shade] says which ones
     * are there now: what was read meanwhile leaves the band, and what came after [since] goes to it as [onReady] does it. So
     * does what came before without its text, if Android gives it now.
     */
    @Synchronized
    fun catchUp(since: Long, shade: () -> List<StatusBarNotification>?) {
        behind = false
        val there = shade()?.associateBy { it.key } ?: return
        there.values.sortedBy { it.postTime }.forEach(::seen)
        val read = byKey.values.filter { it.day == null && it.sbnKey !in there }
        read.forEach { sent ->
            stopRepeats(sent.sbnKey)
            byKey.remove(sent.sbnKey)
            byId.remove(sent.id)
        }
        read.map { it.ref }.chunked(REFS_AT_ONCE).forEach { clearOnBand(it, "dismiss ${it.size} cleared unseen") }
        byKey.values.forEach { sent -> there[sent.sbnKey]?.let { sent.open = it.notification.contentIntent } }
        missed.keys.retainAll(there.keys)
        hidden.keys.retainAll(there.keys)
        val now = System.currentTimeMillis()
        val late = there.values.filter { if (it.isOwn) it.key in waiting else (it.key in waiting || it.key in hidden || it.postTime > since) && isWanted(it) }
            .sortedBy { it.postTime }
        late.forEach { miss(Missed(it, clock() - (now - it.postTime))) }
        waiting = emptySet()
        judged = maxOf(judged ?: since, late.lastOrNull()?.postTime ?: since)
        if (read.isNotEmpty() || late.isNotEmpty()) LogBook.i("While nobody told the app: ${read.size} notifications cleared, ${late.size} came")
        if (connection.isReady) sendMissed()
        keep()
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
        keep()
    }

    /**
     * The band is back in reach: takes off it what was read on the phone meanwhile, which it would go on showing for
     * good, and gives it what came meanwhile and wasn't read yet, if the user's rules still let it through. The app's own
     * questions go too, for as long as there is time to answer them.
     */
    @Synchronized
    fun onReady() {
        val gone = cleared.toList()
        cleared.clear()
        gone.chunked(REFS_AT_ONCE).forEach { clearOnBand(it, "dismiss ${it.size} cleared out of reach") }
        sendMissed()
        val questions = unasked.values.filter { clock() - it.at <= WristQuestions.LATE_MINUTES * 60_000 }
        unasked.clear()
        questions.forEach(::put)
        keep()
    }

    private fun sendMissed() {
        val late = missed.values.filter { clock() - it.at <= MISSED_FOR_MS }
        missed.clear()
        if (late.isNotEmpty()) LogBook.i("${late.size} notifications came out of reach")
        // Of an app that buzzes only now and then just one gets through: from the newest back, the first that its rules let by.
        val (spaced, free) = late.partition { settings().ruleFor(it.sbn.packageName).cooldownSeconds > 0 }
        val tries = free.map(::listOf) + spaced.groupBy { it.sbn.packageName }.values.map { it.asReversed() }
        // One of the app's own waits only when it was told to, see [tell].
        tries.sortedBy { it.first().at }.flatten().forEach { if (it.sbn.isOwn || isWanted(it.sbn)) forward(it.sbn, it.at) }
    }

    @Synchronized
    fun onBand(event: Incoming) {
        when (event) {
            is Incoming.DismissedOnBand -> {
                // Seen on the band: stop buzzing again for these.
                event.refs.mapNotNull { byId[it.id] }.forEach {
                    it.swiped = true
                    stopRepeats(it.sbnKey)
                }
                // Swiped away on the band, a question still waits on the phone.
                val refs = event.refs.filter { byId[it.id]?.day == null }
                if (!settings().dismissOnPhone || refs.isEmpty()) return
                val listener = BandNotificationListener.active ?: return LogBook.w("Band dismissed, but no listener access")
                refs.forEach { ref ->
                    val sent = byId.remove(ref.id) ?: return@forEach
                    byKey.remove(sent.sbnKey)
                    runCatching { listener.cancelNotification(sent.sbnKey) }
                        .onSuccess { LogBook.i("Cleared ${sent.id} on the phone") }
                        .onFailure { LogBook.w("Couldn't clear ${sent.id}", it) }
                }
                keep()
            }
            is Incoming.OpenOnPhone -> {
                val sent = byId[event.ref.id]
                sent?.day?.let { return yes(sent.sbnKey.removePrefix(QUESTION), it) }
                val intent = sent?.open ?: return LogBook.i("Open on phone: ${event.ref.id} not known any more")
                // The band may have been taken off Android's list since.
                val refused = if (wouldOpen(intent)) "" else ", if Android let it: no band is registered"
                runCatching { intent.touch(context) }.onSuccess { LogBook.i("Opened ${sent.id} on the phone$refused") }
                    .onFailure { LogBook.w("Couldn't open ${sent.id}", it) }
            }
            else -> Unit
        }
    }

    fun report(): List<String> = listOf(
        "Notification access: ${hasAccess(context)} (listener bound: ${BandNotificationListener.active != null})",
        "Notifications on: ${settings().notificationsOn}, apps allowed: ${settings().allowedApps.size}, skip when screen on: ${settings().skipWhenScreenOn}",
        "Forwarded since start: $forwarded, repeats: $repeated, last: ${lastForwardAt ?: "-"}, live on band: ${byKey.size}, " +
            "still to go to it: ${missed.size + waiting.size}, to leave it: ${cleared.size}",
        "Held back: ${if (held.isEmpty()) "none" else held.entries.joinToString { "${it.key.name.lowercase()} ${it.value}" }}; " +
            "quiet hours: ${settings().quietHours.enabled}, follow DND: ${settings().followPhoneDnd}, apps with rules: ${settings().appRules.size}; " +
            "own replies not forwarded: $ownSkipped",
        "Texts kept back by Android: ${if (withoutText.isEmpty()) "none" else withoutText.entries.joinToString { "${it.key.name.lowercase()} ${it.value}" }}; " +
            "band registered with Android: ${registered()}, notification access begun anew: $boundAgain",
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
    private data class Content(val title: String, val body: String, val fromMe: Boolean = false) {
        /** Who wrote it in a group, with whom [body] begins. */
        var from: String? = null

        /** When each message of the chat was written, the newest one last. */
        var times: List<Long> = emptyList()

        /** Why Android keeps from the app what it says, and when it came: apart from that, all of them are equal. */
        var hidden: Hidden? = null
        var cameAt: Long = 0

        /** Tells a repost from news. It is written down: of the ones that say something it must stay what it was in older versions. */
        val mark: Int get() = if (hidden == null) hashCode() else 31 * hashCode() + cameAt.hashCode()

        /**
         * Whether its message is a new one although it may say the same as the one written at [time], which has to be still in the chat:
         * some apps give all of them another time whenever they post the chat again.
         */
        fun isAfter(time: Long?): Boolean = time != null && times.isNotEmpty() && times.last() > time && time in times.dropLast(1)
    }

    private fun extract(sbn: StatusBarNotification): Content? {
        val extras = sbn.notification.extras
        fun says(name: String) = extras.getCharSequence(name)?.toString()
        // Android writes over the text of a locked app but leaves behind what it said at length, without the style that would show it.
        val long = says(Notification.EXTRA_BIG_TEXT)?.takeIf { extras.containsKey(Notification.EXTRA_TEMPLATE) }
        val short = says(Notification.EXTRA_TEXT)
        fun without(text: String, why: Hidden) = Content(says(Notification.EXTRA_TITLE)?.ifBlank { null } ?: context.appLabel(sbn.packageName), text).apply {
            hidden = why
            cameAt = sbn.cameAt
        }
        // Android 15 began by hiding only the short text.
        if (short != null && (long == null || long == short)) hiddenTexts.why(short)?.let { return without(short, it) }

        val messaging = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(sbn.notification)
        val last = messaging?.messages?.lastOrNull()
        if (messaging != null && last != null) {
            // A message with no sender, or sent as the user, is the user's own.
            val me = messaging.user.name?.toString()
            val sender = last.person?.name?.toString()
            val text = last.text?.toString().orEmpty()
            // One alone, from nobody to nobody: that is how Android hides a message.
            if (hiddenTexts.any && me == "" && sender == "" && messaging.messages.size == 1) return without(text, Hidden.UNTOLD)
            val fromMe = last.person == null || (me != null && sender == me && last.person?.key == messaging.user.key)
            val conversation = messaging.conversationTitle?.toString()
            // A group: the chat's name as the title and who wrote in front of the text. Some apps
            // name the chat without flagging it as a group, so a name that isn't the sender counts too.
            val group = conversation != null && sender != null && (messaging.isGroupConversation || conversation != sender)
            val content = if (group) {
                Content(conversation, "$sender: $text", fromMe).apply { from = sender }
            } else {
                Content(sender ?: conversation ?: says(Notification.EXTRA_TITLE).orEmpty(), text, fromMe)
            }
            return content.apply { times = messaging.messages.map { it.timestamp } }
        }
        val title = says(Notification.EXTRA_TITLE).orEmpty()
        val body = long ?: short ?: extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.lastOrNull()?.toString().orEmpty()
        if (title.isBlank() && body.isBlank()) return null
        return Content(title, body)
    }

    companion object {
        private const val MAX_TRACKED = 128
        private const val REFS_AT_ONCE = 10

        /** Each one buzzes: after hours apart, the newest are enough. The rest is on the phone. */
        private const val MISSED_AT_ONCE = 5
        private const val MISSED_FOR_MS = 3_600_000L
        private const val QUESTION = "question:"
        private const val MAX_RECENT_APPS = 30

        /** What an event or a reminder is about can be all in the emoji of its title. */
        private val NAMED_BY_EMOJIS = setOf(Notification.CATEGORY_EVENT, Notification.CATEGORY_REMINDER, Notification.CATEGORY_ALARM)

        fun hasAccess(context: Context): Boolean {
            val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
            val mine = ComponentName(context, BandNotificationListener::class.java)
            return flat.split(':').any { ComponentName.unflattenFromString(it) == mine }
        }
    }
}
