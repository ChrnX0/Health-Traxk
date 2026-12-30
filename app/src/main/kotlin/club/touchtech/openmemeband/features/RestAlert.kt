package club.touchtech.openmemeband.features

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.RouteRequest
import club.touchtech.openmemeband.data.delayWithSleep
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.RestTimesStore
import club.touchtech.openmemeband.health.StrengthLogStore
import club.touchtech.openmemeband.protocol.activity.RestTimes
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.says
import club.touchtech.openmemeband.showsNotices
import club.touchtech.openmemeband.ui.workouts.setText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Tells that the rest after a set is over, and which set comes now, on the phone and on the wrist: whoever rests has put the phone away, and its screen
 * goes off. Only a set written down on the phone begins a rest here, for the wrist counts the rest after its own.
 */
internal class RestAlert(private val context: Context, private val scope: CoroutineScope, private val notifications: NotificationForwarder) {
    /** The rest after the set of [at], in the session that goes by [start]. It is over at [due], on the clock of [SystemClock.elapsedRealtime]. */
    data class Rest(val start: Long, val at: Long, val due: Long) {
        /** Nobody has to be told any more. */
        internal var done = false
    }

    /** One thing at a time, in the order they happen: each of them looks at what the log's file says by then. */
    private val turns = Dispatchers.IO.limitedParallelism(1)

    /** Written down with each change: Android may close the app in the middle of it, and what was told stays where it is. */
    private var rest: Rest? = null
        set(value) {
            field = value
            kept.edit {
                clear()
                if (value != null) putLong(START, value.start).putLong(AT, value.at).putLong(DUE, value.due).putBoolean(DONE, value.done)
            }
        }
    private val kept = context.getSharedPreferences("strength_rest", Context.MODE_PRIVATE)

    /** The session on the phone's screen, where the rest is seen to end. */
    private var inFront: Long? = null

    init {
        inTurn {
            if (!kept.contains(AT)) return@inTurn
            val left = Rest(kept.getLong(START, 0), kept.getLong(AT, 0), kept.getLong(DUE, 0)).apply { done = kept.getBoolean(DONE, false) }
            rest = left
            if (left.done) leaveInTime(left) else begin(left.start)
        }
    }

    /** The rest after the last set of the session that goes by [start] begins, or goes on with another time chosen for it. */
    fun follow(start: Long) = inTurn { begin(start) }

    /** The log changed. A set that came from the wrist ends the rest, as one taken out does, and one put right as a warm-up may have a rest of its own. */
    fun check() = inTurn {
        val now = rest ?: return@inTurn
        if (lastSet(now.start)?.set?.at != now.at) clear() else if (!now.done) begin(now.start)
    }

    /** The workout is over. An alarm that is ringing by now finds nobody to tell. */
    fun stop() = inTurn {
        val now = rest
        clear()
        rest = now?.apply { done = true }
    }

    /** The session that goes by [start] goes on after all, and the rest after its last set with it, unless somebody rests in another one by now. */
    fun goOn(start: Long) = inTurn { if (rest.let { it == null || areOne(it.start, start) }) begin(start) }

    /** The page of the session that goes by [start] is on the screen: who sees it knows. */
    fun onPage(start: Long) = inTurn {
        inFront = start
        if (rest.let { it == null || areOne(it.start, start) }) takeBack()
    }

    fun offPage(start: Long) = inTurn { if (inFront == start) inFront = null }

    /** The alarm of [rung] rings. Android may have closed the app since it was set, and then only the files tell whether somebody still rests. */
    suspend fun ring(rung: Rest) = withContext(turns) {
        // Another time was just chosen, or the workout is over.
        if (rest?.let { it != rung || it.done } == true) return@withContext
        val left = rung.at + StrengthLog.MAX_REST_S - System.currentTimeMillis() / 1000
        if (left <= 0 || !RestTimesStore.tells(context)) return@withContext
        val next = RestTimes.next(StrengthLogStore.sessions(context), rung.start, rung.at) ?: return@withContext
        rest = rung.apply { done = true }
        val since = lastSet(rung.start)?.set?.restFrom ?: rung.at
        val notice = notice(rung, since, next, left * 1000)
        if (inFront?.let { areOne(it, rung.start) } != true) show(notice)
        notifications.tell(NOTIFICATION_ID, notice, waits = false)
        leaveInTime(rung)
    }

    /** Nobody rests for so long. The one on the phone leaves by itself, even if the app is closed. */
    private fun leaveInTime(told: Rest) {
        scope.launch {
            delayWithSleep((told.at + StrengthLog.MAX_REST_S) * 1000 - System.currentTimeMillis())
            withContext(turns) { if (rest === told) clear() }
        }
    }

    private fun inTurn(work: () -> Unit) {
        scope.launch(turns) { work() }
    }

    private fun lastSet(start: Long): RestTimes.ExerciseSet? = StrengthLogStore.sessions(context).firstOrNull { it.isOf(start) }?.let(RestTimes::last)

    /** Whether both are of one session. Its page goes by when it begins now, and that changes once it is joined with another, or a set of the wrist comes late. */
    private fun areOne(start: Long, other: Long): Boolean = start == other || StrengthLogStore.sessions(context).any { it.isOf(start) && it.isOf(other) }

    private fun begin(start: Long) {
        clear()
        if (!RestTimesStore.tells(context)) return
        val last = lastSet(start) ?: return
        val over = last.set.restFrom + RestTimes.after(RestTimesStore.choices(context), last.exercise, last.set.warmUp)
        val left = over * 1000 - System.currentTimeMillis()
        if (left <= 0) return
        val now = Rest(start, last.set.at, SystemClock.elapsedRealtime() + left)
        rest = now
        context.getSystemService(AlarmManager::class.java)?.wakeAt(now.due, alarm(now))
    }

    /** Nothing rings any more, and nothing is left of what was told. */
    private fun clear() {
        context.getSystemService(AlarmManager::class.java)?.cancel(alarm(null))
        takeBack()
        rest = null
    }

    private fun takeBack() {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        notifications.untell(NOTIFICATION_ID)
    }

    /** There is only one: to Android what it carries doesn't make it another. */
    private fun alarm(rest: Rest?): PendingIntent {
        val ring = Intent(context, Receiver::class.java)
        if (rest != null) ring.putExtra(START, rest.start).putExtra(AT, rest.at).putExtra(DUE, rest.due)
        return PendingIntent.getBroadcast(context, 0, ring, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /** What is told: [next] is the set that comes now. It says for how long the rest has been going on, and leaves within [left] ms. */
    private fun notice(rest: Rest, since: Long, next: RestTimes.ExerciseSet, left: Long): Notification {
        val set = context.resources.setText(next.set)
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_band)
            .setContentTitle(context.getString(R.string.rest_over))
            .says(context.getString(if (next.set.warmUp) R.string.rest_next_warm_up else R.string.rest_next, next.exercise, set))
            .setWhen(since * 1000)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setTimeoutAfter(left)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(RouteRequest.onTap(context, NOTIFICATION_ID, RouteRequest.session(context, rest.start)))
            .setAutoCancel(true)
            .build()
    }

    private fun show(notice: Notification) {
        if (!allowed(context)) return
        val channel = NotificationChannel(CHANNEL, context.getString(R.string.rest_over), NotificationManager.IMPORTANCE_HIGH).apply {
            // It shakes the phone and makes no sound: who trains may be hearing music, and others are around.
            setSound(null, null)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 250, 150, 250)
        }
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notice)
        } catch (_: SecurityException) {
            // The permission was taken back since [allowed].
        }
    }

    class Receiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = stayAwakeFor(context) {
            context.features.rests.ring(Rest(intent.getLongExtra(START, 0), intent.getLongExtra(AT, 0), intent.getLongExtra(DUE, 0)))
        }
    }

    companion object {
        private const val CHANNEL = "strength_rest"
        private const val NOTIFICATION_ID = 41410
        private const val START = "start"
        private const val AT = "at"
        private const val DUE = "due"
        private const val DONE = "done"

        /** Whether the phone shows it. The band is told all the same. */
        fun allowed(context: Context): Boolean = context.showsNotices(CHANNEL)
    }
}
