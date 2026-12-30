package club.touchtech.openmemeband.features

import android.app.Notification
import android.content.Context
import android.media.session.MediaController
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.health.MomentLog
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.protocol.discovery.AppsInFront
import club.touchtech.openmemeband.protocol.discovery.LifeMoments
import club.touchtech.openmemeband.protocol.discovery.LifeThing
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Notes in the [MomentLog] what goes on around the person, as it happens: who writes, who talks with them in another app, what plays, which apps are in
 * front and, if they want it, where the phone stops. The calendar and the calls of the phone need no note, for they can be read back.
 *
 * What was noted is never told to the app's own log, only how much of it there is.
 */
class MomentNotes internal constructor(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settings: suspend () -> FeatureState,
    /** Whether the phone called the person's attention to a notification. One in silence is for later. */
    private val alerts: (StatusBarNotification) -> Boolean = { BandNotificationListener.active?.alerts(it) != false },
    private val log: MomentLog = MomentLog.get(context),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** What there is to do, one after the other in the order it came. */
    private val queue = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    private val places = PlaceWatch(context) { fix -> note(MomentSource.PLACES) { log.found(fix) } }

    /** What may be noted, for the [report]. */
    @Volatile private var sources = emptySet<MomentSource>()

    /** On which day what is too old was last thrown away. */
    private var prunedOn = 0L

    fun start(moments: Flow<Set<MomentSource>>) {
        scope.launch(Dispatchers.IO) {
            for (work in queue) runCatching { work() }.onFailure { unnoted(it) }
        }
        scope.launch {
            var before: Set<MomentSource>? = null
            moments.distinctUntilChanged().collect {
                // What went on while a source was turned off is no part of what is noted once it is on again.
                before?.let { was -> startAfresh(it - was) }
                before = it
                sources = it
                check()
            }
        }
    }

    /** Looks at what Android has to tell. Nothing that goes wrong here may keep the rest of the app from being told. */
    fun look(at: MomentNotes.() -> Unit) {
        runCatching { at() }.onFailure { unnoted(it) }
    }

    /** Without its message, which could hold a name. */
    private fun unnoted(error: Throwable) = LogBook.w("What goes on around the person wasn't noted: ${error.javaClass.simpleName}")

    private fun now() = clock() / 1000

    private fun later(work: suspend () -> Unit) {
        queue.trySend(work)
    }

    private fun note(source: MomentSource, work: suspend () -> Unit) = later { if (source in settings().moments) work() }

    // ------------------------------------------------------------------ Messages and calls of other apps

    /** What a chat last said, by the key of its notification: as a number, to know it again, and when it was written. */
    private class Said(val what: Int, val at: Long)

    private val said = object : LinkedHashMap<String, Said>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, Said>) = size > MAX_CHATS
    }

    /** Something that goes on, since [ago] seconds before now. What is done to the clock on the wall meanwhile doesn't make it longer or shorter. */
    private inner class Going(ago: Long = 0) {
        val since = now() - ago
        private val began = SystemClock.elapsedRealtime() - ago * 1000
        val span get() = Span(since, since + (SystemClock.elapsedRealtime() - began) / 1000)
    }

    private class Talk(val app: String, val who: String?, var going: Going)

    /** Calls in other apps with somebody on the line, by the key of the notification that says so. */
    private val talks = HashMap<String, Talk>()

    /** A notification of another app came up or changed. */
    @Synchronized
    fun onPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == context.packageName) return
        if (AppCall.goesOn(sbn.notification)) onTheLine(sbn) else hungUp(sbn.key)
        if (!sbn.isOngoing && sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0) message(sbn)
    }

    /** That notification is gone. */
    @Synchronized
    fun onRemoved(sbn: StatusBarNotification) = hungUp(sbn.key)

    /** Android lets the app see the notifications only now, and these are the ones there are. When a call ended meanwhile nobody knows. */
    @Synchronized
    fun onShade(shade: List<StatusBarNotification>) {
        talks.keys.retainAll(shade.mapTo(HashSet()) { it.key })
        shade.forEach(::onPosted)
    }

    private fun message(sbn: StatusBarNotification) {
        val chat = ChatMessage.of(sbn.notification) ?: return
        val who = (chat.group?.replace(COUNTED, "") ?: chat.sender ?: chat.chat)?.takeIf { it.isNotBlank() } ?: return
        val written = chat.times.last().takeIf { it > 0 } ?: sbn.postTime
        val mark = 31 * who.hashCode() + chat.text.hashCode()
        val before = said.put(sbn.key, Said(mark, written))
        if (before?.what == mark && !ChatMessage.isNews(chat.times, before.at)) return
        // One of long before was put up again, and was noted when it came.
        if (chat.fromMe || sbn.postTime - written > LATE_MS || !alerts(sbn)) return
        val one = LifeMoments.Message(minOf(written, sbn.postTime) / 1000, who, crowd = chat.group != null)
        note(MomentSource.MESSAGES) { if (!log.isLeftOut(LifeThing.Group.PERSON, LifeMoments.keyOf(who))) log.message(sbn.packageName, one) }
    }

    private fun onTheLine(sbn: StatusBarNotification) {
        if (sbn.packageName in AppCall.phoneApps(context)) return
        val notice = sbn.notification
        val who = AppCall.withWhom(notice)
        talks[sbn.key]?.let { if (it.who == who) return else hungUp(sbn.key) }
        // Where it shows how long the call has been going on, that is also when it began.
        val began = notice.`when`.takeIf { notice.extras.getBoolean(NotificationCompat.EXTRA_SHOW_CHRONOMETER) && it > 0 } ?: sbn.postTime
        talks[sbn.key] = Talk(sbn.packageName, who, Going((now() - began / 1000).takeIf { it in 0..LONGEST_CALL_S } ?: 0))
    }

    private fun hungUp(key: String) {
        val talk = talks.remove(key) ?: return
        val span = talk.going.span
        if (span.seconds < LEAST_CALL_S) return
        note(MomentSource.CALLS) {
            if (talk.who == null || !log.isLeftOut(LifeThing.Group.PERSON, LifeMoments.keyOf(talk.who))) log.call(talk.app, LifeMoments.Call(span, talk.who))
        }
    }

    // ------------------------------------------------------------------ What plays

    private inner class Playing(val app: String, val artist: String?) {
        var going = Going()
    }

    private var playing: Playing? = null
    private var ticks: Job? = null

    /** The [player] of the phone changed, or what it plays. */
    @Synchronized
    fun onPlayer(player: MediaController?) {
        val now = player?.takeIf { it.playbackState.plays() }?.let { Playing(it.packageName, it.metadata.artist.trim().ifEmpty { null }) }
        val before = playing
        if (before != null && before.app == now?.app && before.artist == now.artist) return
        before?.let { tell(it) }
        playing = now
        ticks?.cancel()
        // The app may be closed before the song is over, and a long one says nothing meanwhile.
        ticks = if (now == null) null else scope.launch {
            while (true) {
                delay(TELL_MS)
                tell(now)
            }
        }
    }

    @Synchronized
    private fun tell(what: Playing) {
        val span = what.going.span
        // To skip to the next one and the next takes some seconds each, and is no listening.
        if (span.seconds < LEAST_PLAYED_S) return
        note(MomentSource.MUSIC) {
            if (what.artist == null || !log.isLeftOut(LifeThing.Group.ARTIST, LifeMoments.keyOf(what.artist))) log.played(what.app, LifeMoments.Played(span, what.artist))
        }
    }

    // ------------------------------------------------------------------ Apps in front, and places

    /** Reads which apps were in front since the last time, if that was at least [gap] seconds ago. */
    private fun readApps(gap: Long) {
        // Android writes down what happens some moments after.
        val until = now() - UNWRITTEN_S
        val from = log.appsReadUntil() ?: (until - FIRST_READ_S)
        // The clock was ahead, and was put right: without this nothing would be read for as long.
        if (from > now()) return log.used(emptyList(), until)
        if (until - from < gap || !AppUse.allowed(context)) return
        val changes = AppUse.changes(context, from, until) ?: return
        val read = AppsInFront.of(changes, until)
        val aside = AppUse.leftAside(context)
        log.used(read.used.filter { it.app !in aside && !log.isLeftOut(LifeThing.Group.APP, it.app) }, read.again)
    }

    /** The band brought its readings, and the phone is awake: a good moment for what isn't told by itself. */
    fun onSynced() {
        note(MomentSource.APPS) { readApps(APPS_EVERY_S) }
        later {
            val day = now() / DAY_S
            if (day == prunedOn) return@later
            log.prune(now() - KEPT_S)
            prunedOn = day
        }
    }

    /** The person may have changed what is noted, or what Android lets the app see. */
    fun check() = later {
        val wanted = MomentSource.PLACES in settings().moments
        places.look(wanted)
        if (!wanted) log.forgetWay()
    }

    /** All that there is to note up to now, for whoever is about to look at it. */
    suspend fun upToNow() = inTurn { if (MomentSource.APPS in settings().moments) readApps(0) }

    /** What the person decides about what was noted, after all that came before it. */
    suspend fun change(what: MomentLog.() -> Unit) = inTurn { log.what() }

    /** Forgets all that was noted, also the beginning of what goes on right now. */
    suspend fun erase() {
        val at = synchronized(this) { now().also { startAfresh(MomentSource.entries.toSet()) } }
        inTurn { log.erase(at) }
    }

    /** What goes on right now begins anew for these: otherwise what was before would be noted with it. */
    @Synchronized
    private fun startAfresh(of: Set<MomentSource>) {
        if (MomentSource.MUSIC in of) playing?.going = Going()
        if (MomentSource.CALLS in of) talks.values.forEach { talk -> talk.going = Going() }
    }

    /** For a deletion that takes what was noted by a way of its own: after this, nothing of before is noted again. */
    suspend fun forgetBeginnings() {
        startAfresh(MomentSource.entries.toSet())
        inTurn { }
    }

    private suspend fun inTurn(work: suspend () -> Unit) {
        val done = CompletableDeferred<Unit>()
        later { try { work() } finally { done.complete(Unit) } }
        done.await()
    }

    fun report(): List<String> {
        val noted = runCatching { log.noted() }.getOrNull()
        return listOf(
            "Around the person: ${if (sources.isEmpty()) "nothing noted" else sources.joinToString { it.name.lowercase() }}; use of apps allowed: ${AppUse.allowed(context)}, looking for places: ${places.on}",
            "Noted: ${noted?.run { "$messages messages, $calls calls of apps, $played played, $apps in apps, $visits at places" } ?: "can't be read"}; left out: ${runCatching { log.leftOut().size }.getOrNull()}",
        )
    }

    internal companion object {
        private const val MAX_CHATS = 128

        /** What a chat says that it wrote longer before than this is no news, only shown again. */
        private const val LATE_MS = 10 * 60_000L

        /** Less than this is a call that nobody took, or that fell. */
        private const val LEAST_CALL_S = 60L
        private const val LONGEST_CALL_S = 12 * 3600L
        private const val LEAST_PLAYED_S = 10L

        /** How often it is noted that the same still plays. */
        private const val TELL_MS = 5 * 60_000L

        private const val UNWRITTEN_S = 60L
        private const val APPS_EVERY_S = 6 * 3600L

        /** "Events are only kept by the system for a few days", says Android, and not how many. */
        private const val FIRST_READ_S = 14 * 86_400L
        private const val DAY_S = 86_400L

        /** Longer ago than the pulse is looked at for this. */
        private const val KEPT_S = 370 * DAY_S

        /** WhatsApp puts after the name of a group how many messages of it wait to be read. */
        private val COUNTED = Regex("\\s*\\(\\d+ [^()]*(?:me[ns]?s?s?a[gj]|nachricht)[^()]*\\)\\s*$", RegexOption.IGNORE_CASE)
    }
}
