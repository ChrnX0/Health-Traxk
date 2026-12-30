package club.touchtech.openmemeband.features

import android.content.Context
import android.os.SystemClock
import android.service.notification.NotificationListenerService.Ranking
import android.service.notification.StatusBarNotification
import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.data.delayWithSleep
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.Alerts
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.LiveNotice
import club.touchtech.openmemeband.protocol.features.LivePace
import club.touchtech.openmemeband.protocol.features.LiveWords
import club.touchtech.openmemeband.protocol.features.NotificationRef
import club.touchtech.openmemeband.protocol.rules.Verdict
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The phone's notices that change in place, as an order on its way, on the wrist. Each has a card there that is renewed without vibrating,
 * no more often than [LivePace] says, and that leaves with the phone's. The wrist vibrates when the phone sounds for news, if the rules that
 * hold for the other notices let it. All of them pass here before [NotificationForwarder], which takes those that are none of these.
 *
 * What the band shows outlives the app, so it is written down: see [KeptLiveNotices]. Never logs titles or text.
 *
 * Who asks this one and then the [NotificationForwarder], or hands over a shade that was just read, holds the lock of this one meanwhile
 * (`synchronized(live)`): what comes in between would have two places on the wrist, or none.
 */
internal class LiveNotices(
    private val context: Context,
    private val scope: CoroutineScope,
    private val connection: BandLink,
    private val settings: () -> FeatureState,
    private val notifications: NotificationForwarder,
    /** Whether the user's rules let a notification with this title through now. */
    private val lets: (String) -> Boolean = { true },
    /** Whether the band has such cards. On one that doesn't, each renewal would be one more notice. */
    private val offered: () -> Boolean = { true },
    /** One of them was seen on the wrist, for it was dismissed there. */
    private val proved: () -> Unit = {},
    /** Has the phone look for a band that is out of reach and that something waits for. */
    private val seek: () -> Unit = {},
    /** In milliseconds, and going on while the phone sleeps. */
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    private val wait: suspend (Long) -> Unit = { delayWithSleep(it) },
) {
    /** One of them, for as long as it is on the phone. The moments are those of [clock]. */
    private class Live(val key: String, val packageName: String, var since: Long) {
        /** What the band knows its card by, or 0 without one. A card put anew gets a new one: what is still on its way to take the old one off is not for it. */
        var id = 0

        /** Dismissed on the wrist: it stays away until the phone sounds for news. */
        var over = false

        /** Null after a restart, until the phone's shade is read. */
        var reading: LiveReading? = null
        var postedAt = 0L
        var clearable = false

        /** What its card says, and since when. After a restart nobody knows, and it counts as nothing. */
        var shown = NOTHING
        var shownAt = 0L

        /** To be told again even if nothing changed. */
        var renew = false

        /** When a rule last held it back, or there was no room for it. */
        var held: Long? = null

        /** When the phone last sounded for it, as far as the app knows, or 0. */
        var soundedAt = 0L

        /** When the phone sounded for news that didn't have its turn on the wrist yet. */
        var alert: Long? = null

        /** When a sound last had its turn there, whether it vibrated or a rule held that. */
        var heardAt: Long? = null

        /** All that it said when the wrist was last told, or a rule kept a sound from it. Null when it never got there. */
        var said: LiveWords? = null
    }

    private val reader = LiveReader(context)

    /** By notification key, in the order in which they came. */
    private val lives = LinkedHashMap<String, Live>()

    /** The keys of all that is in the phone's shade and that the app heard of, to tell a notice that is posted again from a new one. */
    private val there = HashSet<String>()

    /** Since when nobody tells the app what is in the shade, or null while somebody does. */
    private var blind: Long? = clock()

    /** The ones that the phone sounded for just before the shade was read: when each came then, by its key. */
    private val unread = HashMap<String, Long>()

    /** The ones that are told here and nowhere else. Read without waiting for what is under way. */
    @Volatile
    var keys: Set<String> = emptySet()
        private set

    private var timer: Job? = null
    private var timerAt = 0L
    private var kept = KeptLiveNotices.read(context)

    private var cards = 0
    private var renewals = 0
    private var buzzes = 0
    private var dismissed = 0

    init {
        kept.forEach { card ->
            // How long it has been in the shade nobody knows any more, so it goes at once.
            lives[card.key] = Live(card.key, card.packageName, since = clock() - SETTLED_MS).apply {
                id = card.id
                over = card.over
                if (card.sounded > 0) alert = minOf(clock(), card.sounded * 1_000 - clockIsBehind()).also { soundedAt = it }
            }
        }
        keys = lives.keys.toSet()
        // The band still has them: under the same id a new notice would take the place of one of them.
        kept.maxOfOrNull { it.id }?.let(notifications::idsGoPast)
    }

    /** False: a notice like any other. [ranking] tells whether the phone sounds for it, null when nobody knows. */
    @Synchronized
    fun onPosted(sbn: StatusBarNotification, ranking: Ranking?): Boolean {
        blind?.let { since ->
            // The settings may not be read yet, and the shade will be, but nothing says that it ever is.
            if (clock() - since >= BLIND_MS) return false
            // It may have been there long before: only one that sounds each time did so now.
            val sounds = reader.sounds(sbn.notification, ranking, again = true)
            if (sounds) unread[sbn.key] = sbn.postTime
            // One that has a card, or gets it then, needs no other place on the wrist before.
            return sbn.key in lives || isWanted(sbn.packageName) && read(sbn, sounds) != null
        }
        val again = !there.add(sbn.key)
        val now = clock()
        val sounds = reader.sounds(sbn.notification, ranking, again)
        val one = if (isWanted(sbn.packageName)) follow(sbn, sounds, now) else null
        if (one == null) {
            end(sbn.key)
            return false
        }
        if (sounds) sounded(one, now)
        due(one)?.let { if (it <= now) look() else wakeAt(it) }
        return true
    }

    /**
     * What is in the phone's shade when the app begins to see it, and when something changed in what the person wants on the wrist. Whether
     * the phone sounded for what came before that nobody knows. Null when the app can't see it.
     */
    @Synchronized
    fun onShade(shade: List<StatusBarNotification>?) {
        val inShade = shade?.mapTo(HashSet()) { it.key }
        if (inShade != null) {
            // While Android tells of each as it comes, the word of one that nobody heard of yet is on its way, and whether the phone sounds for it.
            if (blind != null) there += inShade
            there.retainAll(inShade)
            blind = null
        }
        lives.values.filter { !isWanted(it.packageName) || inShade != null && it.key !in inShade }.forEach(::leave)
        val now = clock()
        shade?.filter { isWanted(it.packageName) }?.sortedBy { it.postTime }?.forEach { sbn ->
            // So does what was there before the app could see it.
            val one = follow(sbn, sounds = sbn.key in unread, since = if (sbn.key in there) now - SETTLED_MS else now)
            if (one == null) {
                lives[sbn.key]?.let(::leave)
                return@forEach
            }
            if (sbn.key in unread) sounded(one, now)
            // The person may have just said that the wrist is to show less of it.
            if (one.shown != forWrist(one)) one.renew = true
        }
        if (shade != null) unread.clear()
        look()
    }

    /** Android stopped telling the app what is in the shade: for a moment, or because the person took the access away. */
    @Synchronized
    fun onBlind() {
        if (blind == null) blind = clock()
    }

    @Synchronized
    fun onRemoved(sbn: StatusBarNotification) {
        there -= sbn.key
        unread -= sbn.key // what comes under this key again has its own sound
        end(sbn.key)
    }

    /** The band is in reach again. It may have lost what it had. */
    @Synchronized
    fun onReady() {
        lives.values.forEach { it.renew = true }
        look()
    }

    @Synchronized
    fun onBand(event: Incoming) {
        if (event !is Incoming.DismissedOnBand) return
        val seen = event.refs.mapNotNull { ref -> lives.values.find { it.id == ref.id } }.ifEmpty { return }
        proved()
        dismissed += seen.size
        val onPhone = if (settings().dismissOnPhone) BandNotificationListener.active else null
        for (one in seen) {
            // Renewed at the very moment, it would be there again with nobody to take it off.
            takeOff(one, quiet = true)
            one.over = true
            // What an app keeps in the shade can't be cleared, and it would only come back.
            if (one.clearable) runCatching { onPhone?.cancelNotification(one.key) }.onFailure { LogBook.w("Couldn't clear a live notification", it) }
        }
        look()
    }

    fun report(): List<String> = synchronized(this) {
        listOf(
            "Live notifications: ${settings().liveNotices}, the band has them: ${offered()}, the shade is read: ${blind == null}, " +
                "on the phone: ${lives.size}, on the band: ${lives.values.count { it.id != 0 }}, held back: ${lives.values.count { it.held != null }}; " +
                "since start, cards: $cards, renewed: $renewals, buzzed: $buzzes, dismissed on the band: $dismissed",
        )
    }

    private val Live.words get() = reading?.words ?: NOTHING

    private fun isWanted(packageName: String): Boolean {
        val s = settings()
        return s.liveNotices && s.notificationsOn && packageName in s.allowedApps && offered()
    }

    private fun read(sbn: StatusBarNotification, sounds: Boolean): LiveReading? =
        // The phone sounded for what the wrist has of it already, and nobody else would renew that once it only stays in the shade.
        reader.read(sbn, known = sbn.key in lives, sounds || notifications.has(sbn.key), System.currentTimeMillis())

    /** Takes note of what it says now. Null when it is a notice like any other, which it may have become. */
    private fun follow(sbn: StatusBarNotification, sounds: Boolean, since: Long): Live? {
        val reading = read(sbn, sounds) ?: return null
        return (lives[sbn.key] ?: begin(sbn, since)).also {
            it.reading = reading
            it.postedAt = sbn.postTime
            it.clearable = sbn.isClearable
        }
    }

    private fun begin(sbn: StatusBarNotification, since: Long): Live {
        val one = Live(sbn.key, sbn.packageName, since)
        // Until now it was one like any other: on the wrist, where this card takes its place at once, or still waiting for the band.
        val before = notifications.handOver(sbn) { came -> neverArrived(one, told = came, alert = came) }
        if (before.posted != null) {
            one.since -= SETTLED_MS
            // The wrist vibrated for what it shows, but not for a sound that came later and that only this class heard.
            if (unread[sbn.key].let { it != null && it <= before.posted }) unread -= sbn.key
        }
        one.alert = before.missedAt?.also { one.soundedAt = it }
        lives[sbn.key] = one
        keys = lives.keys.toSet()
        keep()
        return one
    }

    /** The phone sounded for it at [at]. */
    private fun sounded(one: Live, at: Long) {
        one.soundedAt = at
        if (!LivePace.buzzes(one.said, one.words, one.heardAt?.let { at - it })) return
        one.alert = at
        if (!connection.isReady) seek()
    }

    /** What had this [key] is over, or a notice like any other now. */
    private fun end(key: String) {
        leave(lives[key] ?: return)
        look() // there may be room for another one now
    }

    private fun leave(one: Live) {
        takeOff(one)
        lives -= one.key
        keys = lives.keys.toSet()
    }

    /** Takes its card off the wrist, now or when the band is back. */
    private fun takeOff(one: Live, quiet: Boolean = false) {
        if (one.id != 0) notifications.takeOff(NotificationRef(one.id, one.packageName, one.key), "dismiss live ${one.id}", quiet)
        one.id = 0
    }

    /** When there is something to tell of this one, or null when there is nothing. */
    private fun due(one: Live): Long? = when {
        one.reading == null -> null
        one.alert != null -> one.alert
        one.over -> null
        one.id == 0 -> one.held?.let { it + LOOK_MS } ?: (one.since + SETTLED_MS)
        one.renew -> one.shownAt
        else -> LivePace.after(one.shown, forWrist(one), one.reading?.navigation == true)?.let { one.shownAt + it }
    }

    /** Gives the wrist what is due, and takes off it what may not be there any more. */
    private fun look() {
        timer?.cancel()
        timer = null
        if (connection.isReady && tellAll()) {
            val next = lives.values.mapNotNull(::due).minOrNull()
            // A rule may begin at any time, and it tells nobody.
            val look = (clock() + LOOK_MS).takeIf { lives.values.any { it.id != 0 } }
            listOfNotNull(next, look).minOrNull()?.let(::wakeAt)
        }
        keep()
    }

    /** False when the band went out of reach. */
    private fun tellAll(): Boolean {
        val now = clock()
        // What it says may be long over, and nobody would tell.
        blind?.let { since -> if (now - since >= BLIND_MS) lives.values.filter { !it.over }.forEach(::leave) }
        val wanted = lives.values.filter { it.reading != null && (it.alert != null || !it.over) }
        val passed = wanted.mapNotNull { one -> judge(one)?.let { one to it } }.sortedByDescending { (one, _) -> one.soundedAt }.take(AT_ONCE).toMap()
        for (one in wanted) if (one !in passed) {
            takeOff(one)
            one.over = false
            one.held = now
            if (one.alert != null) one.hadItsTurn(now)
        }
        return passed.all { (one, verdict) ->
            one.over = false
            one.held = null
            due(one).let { it == null || it > now } || tell(one, verdict, now)
        }
    }

    /** What the person's rules say of it now, or null when they let nothing of it through. The others hold only the vibration. */
    private fun judge(one: Live): Verdict? {
        val verdict = heardNow(one)
        return verdict.takeIf { it != Verdict.FILTERED && lets(one.words.title) }
    }

    /** The verdict without the person's rules, which are asked once a turn. */
    private fun heardNow(one: Live): Verdict {
        val words = one.words
        return notifications.verdict(one.packageName, words.title, (listOf(words.text) + words.extras).joinToString("\n"))
    }

    /** False when the band went out of reach: then nothing was told. */
    private fun tell(one: Live, verdict: Verdict, now: Long): Boolean {
        val alert = one.alert
        // Asked again: one told a moment ago, in this same turn, may have begun the pause of its app.
        val loud = verdict == Verdict.SEND && alert != null && now - alert <= LATE_MS && heardNow(one) == Verdict.SEND
        val anew = one.id == 0
        val id = if (anew) notifications.newId() else one.id
        val notice = LiveNotice(
            id = id,
            packageName = one.packageName,
            appName = context.wristText.name(context.appLabel(one.packageName)),
            words = forWrist(one),
            postedAt = LocalDateTime.ofInstant(Instant.ofEpochMilli(one.postedAt), ZoneId.systemDefault()),
            quiet = !loud,
        )
        val label = "live notification $id from ${one.packageName}"
        if (!connection.send(Alerts.live(notice), label, quiet = !anew && !loud, onLost = { neverArrived(one, now, alert.takeIf { loud }) })) return false
        one.id = id
        one.shown = notice.words
        one.shownAt = now
        one.renew = false
        if (alert != null) one.hadItsTurn(now) else one.said = one.words
        if (anew) cards++ else renewals++
        if (loud) {
            buzzes++
            notifications.buzzed(one.packageName)
        }
        return true
    }

    private fun Live.hadItsTurn(now: Long) {
        alert = null
        heardAt = now
        said = words
    }

    /**
     * The band was already gone when it was told this at [told], for the sound at [alert] or, if that is null, quietly. The sound has its turn
     * when the band is back, and so has a later one that counted as no news, because the wrist seemed to say the same already.
     */
    @Synchronized
    private fun neverArrived(one: Live, told: Long, alert: Long?) {
        if (alert != null) notifications.neverBuzzed(one.packageName)
        val since = one.soundedAt.takeIf { it > maxOf(told, one.heardAt ?: 0) }
        one.alert = listOfNotNull(one.alert, alert, since).maxOrNull()
        one.alert?.let { one.soundedAt = maxOf(one.soundedAt, it) }
        one.said = null
        keep()
    }

    /** What it says, as the wrist may show it: without the words of an app that shows only titles, and with emojis that the band can draw. */
    private fun forWrist(one: Live): LiveWords {
        val s = settings()
        val wrist = context.wristText
        val words = one.words
        if (s.ruleFor(one.packageName).titleOnly) {
            return LiveWords(wrist.title(words.title.ifBlank { context.appLabel(one.packageName) }), "", percent = words.percent)
        }
        fun said(text: String) = wrist.message(text, names = s.emojiNames)
        return LiveWords(wrist.title(words.title), said(words.text), words.extras.map(::said), words.percent)
    }

    private fun wakeAt(at: Long) {
        if (timer != null && timerAt <= at) return
        timer?.cancel()
        timerAt = at
        timer = scope.launch {
            wait(at - clock())
            timeIsUp()
        }
    }

    @Synchronized
    private fun timeIsUp() = look()

    /** What has to be added to a moment of [clock] for the time of the day. */
    private fun clockIsBehind() = System.currentTimeMillis() - clock()

    private fun keep() {
        val now = lives.values.map { one ->
            KeptLiveNotices.Card(one.key, one.packageName, one.id, one.over, sounded = one.alert?.let { (it + clockIsBehind()) / 1_000 } ?: 0)
        }
        if (now == kept) return
        kept = now
        KeptLiveNotices.write(context, now)
    }

    private companion object {
        val NOTHING = LiveWords("", "")

        /** How long one that the phone doesn't sound for has to be there before it gets a card: most downloads are over sooner. */
        const val SETTLED_MS = 20_000L

        /** How often the rules are asked again about what is on the wrist, and about what they keep from it. */
        const val LOOK_MS = 60_000L

        /** After longer than this the wrist doesn't vibrate any more for what the phone sounded for. */
        const val LATE_MS = 600_000L
        const val BLIND_MS = 120_000L

        /** On the wrist they stand above all others. */
        const val AT_ONCE = 5
    }
}
