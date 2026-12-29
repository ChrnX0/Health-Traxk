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
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthHub
import club.touchtech.openmemeband.health.measured
import club.touchtech.openmemeband.health.measuredUntil
import club.touchtech.openmemeband.health.pressure
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.activity.HomePressure.Part
import club.touchtech.openmemeband.protocol.activity.PressureWeek
import club.touchtech.openmemeband.protocol.activity.PressureWeek.Plan
import club.touchtech.openmemeband.protocol.activity.PressureWeek.Turn
import club.touchtech.openmemeband.says
import club.touchtech.openmemeband.showsNotices
import club.touchtech.openmemeband.ui.components.counted
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Keeps the week in which the blood pressure is measured, and asks for what a morning or an evening of it still takes once its hour has come: on the phone and
 * on the wrist, one time, and for no longer than it is of use. The first measurement takes it back, for whoever takes one goes on with the others.
 */
internal class PressureReminder(
    private val context: Context,
    private val scope: CoroutineScope,
    private val health: HealthHub,
    private val notifications: NotificationForwarder,
) {
    /** The [plan] that was made, and whether it [reminds] when its hours come. */
    data class Week(val plan: Plan, val reminds: Boolean)

    /** For which morning or evening it was told last, and how many measurements that still took. None once that was taken back. */
    private data class Told(val turn: String?, val left: Int)

    private val kept = context.getSharedPreferences("pressure_week", Context.MODE_PRIVATE)
    private val chosen by lazy { MutableStateFlow(read()) }

    /** The one that was begun last, also once it is over. */
    val week: StateFlow<Week?> get() = chosen

    /** Written down, for Android may close the app and what was told stays where it is. */
    private var told: Told
        get() = Told(kept.getString(TOLD, null), kept.getInt(LEFT, 0))
        set(value) = kept.edit { putString(TOLD, value.turn).putInt(LEFT, value.left) }

    /** One look at a time: each goes by what the one before it told. */
    private val turns = Mutex()

    /** Waits for the end of what was told. */
    private var leaves: Job? = null

    fun start() {
        check()
        scope.launch(Dispatchers.IO) {
            merge(health.store.changes, health.others.state.map { it.version }.distinctUntilChanged()).conflate().collect {
                runCatching { turns.withLock { if (told.left > 0) look() } }.onFailure { LogBook.w("What was measured went unseen by the reminder", it) }
            }
        }
    }

    /** The person begins a [week], changes the one under way or, with null, ends it. */
    fun keep(week: Week?) {
        chosen.value = week
        kept.edit {
            if (week == null) {
                for (key in listOf(FROM, DAYS, MORNING, EVENING, REMINDS)) remove(key)
            } else {
                putLong(FROM, week.plan.from.toEpochDay()).putInt(DAYS, week.plan.days).putBoolean(REMINDS, week.reminds)
                putInt(MORNING, week.plan.morning.toSecondOfDay() / 60).putInt(EVENING, week.plan.evening.toSecondOfDay() / 60)
            }
        }
        val come = called(week, LocalDateTime.now())
        scope.launch(Dispatchers.IO) {
            turns.withLock {
                // Of an hour that has come by now nobody is told: who chooses it is here and sees what to do.
                if (come != null && told.turn != name(come)) told = Told(name(come), 0)
                look()
            }
        }
    }

    /** An hour may have come, or it is another one by now. */
    fun check(): Job = scope.launch(Dispatchers.IO) {
        turns.withLock {
            val turn = called(week.value, LocalDateTime.now())
            // What the monitor's own app has written by now counts as well. Whether Health Connect answers or not, the hour has come.
            if (turn != null && told.turn != name(turn)) withTimeoutOrNull(ANSWERS_IN_MS) { health.readOthers(background = true, minGapSeconds = 0) }
            look()
        }
    }

    /** How far [plan] has come by [now], with what every app measured. */
    fun progress(plan: Plan, now: LocalDateTime): PressureWeek.Progress {
        val zone = ZoneId.systemDefault()
        // The average looks at seven days, and those before the plan count in it too.
        val since = plan.from.minusDays(HomePressure.WEEK.toLong()).atStartOfDay(zone).toEpochSecond()
        return PressureWeek.progress(plan, health.store.measured("pressure", since, measuredUntil()).map { it.pressure(zone) }, now)
    }

    /** Goes by the week, the measurements and the clock as they are now. */
    private fun look() {
        val now = LocalDateTime.now()
        val week = week.value
        wake(week?.takeIf { it.reminds }?.let { PressureWeek.next(it.plan, now) })
        val turn = called(week, now)
        val before = told
        when {
            week == null || turn == null -> {
                if (before.left > 0) takeBack()
                told = Told(null, 0) // an hour that comes once more, as on a flight to the west, is told once more
            }
            before.turn == name(turn) -> if (missing(week.plan, turn, now) < before.left) {
                takeBack()
                told = Told(name(turn), 0)
            }
            else -> {
                val left = missing(week.plan, turn, now)
                if (left > 0) tell(week.plan, turn, left) else if (before.left > 0) takeBack()
                told = Told(name(turn), left)
            }
        }
        leaves?.cancel()
        leaves = turn?.takeIf { told.left > 0 }?.let(::leaveInTime)
    }

    private fun called(week: Week?, now: LocalDateTime): Turn? = week?.takeIf { it.reminds }?.let { PressureWeek.called(it.plan, now) }

    private fun name(turn: Turn) = "${turn.day}/${turn.part}"

    private fun missing(plan: Plan, turn: Turn, now: LocalDateTime): Int = progress(plan, now).due?.takeIf { it.turn == turn }?.left ?: 0

    /** The one on the phone leaves by itself, even if the app is closed. The wrist's has nobody else to see to it. */
    private fun leaveInTime(turn: Turn): Job = scope.launch(Dispatchers.IO) {
        delayWithSleep(until(turn.ends), lookMillis = 60_000)
        check()
    }

    private fun takeBack() {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        notifications.untell(NOTIFICATION_ID)
    }

    /** Rings at the hour of [next] and at no other, by the clock on the wall here. */
    private fun wake(next: Turn?) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val ring = PendingIntent.getBroadcast(context, 0, Intent(context, Receiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (next == null) alarms.cancel(ring) else alarms.wakeAt(SystemClock.elapsedRealtime() + until(next.at), ring)
    }

    /** How many milliseconds are left until [time] here. */
    private fun until(time: LocalDateTime): Long = time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() - System.currentTimeMillis()

    private fun tell(plan: Plan, turn: Turn, left: Int) {
        val day = (turn.day.toEpochDay() - plan.from.toEpochDay()).toInt() + 1
        val morning = turn.part == Part.MORNING
        val text = if (left == PressureWeek.EACH) {
            context.getString(if (morning) R.string.bp_week_remind_morning else R.string.bp_week_remind_evening, day, plan.days)
        } else {
            context.resources.counted(if (morning) R.plurals.bp_week_remind_morning_left else R.plurals.bp_week_remind_evening_left, left, day, plan.days)
        }
        val notice = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_band)
            .setContentTitle(context.getString(R.string.bp_week_remind_title))
            .says(text, "$text ${context.getString(R.string.bp_week_remind_how)}")
            .setTimeoutAfter(until(turn.ends))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(RouteRequest.onTap(context, NOTIFICATION_ID, RouteRequest.PRESSURE))
            .setAutoCancel(true)
            .build()
        if (allowed(context)) show(notice)
        notifications.tell(NOTIFICATION_ID, notice)
    }

    private fun show(notice: Notification) {
        val channel = NotificationChannel(CHANNEL, context.getString(R.string.bp_week_remind_channel), NotificationManager.IMPORTANCE_DEFAULT)
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notice)
        } catch (_: SecurityException) {
            // The permission was taken back since [allowed].
        }
    }

    /** None where what is written there makes no sense. */
    private fun read(): Week? {
        if (FROM !in kept) return null
        return runCatching {
            fun hour(key: String) = LocalTime.ofSecondOfDay(kept.getInt(key, -1) * 60L)
            val plan = Plan(LocalDate.ofEpochDay(kept.getLong(FROM, 0)), kept.getInt(DAYS, 0), hour(MORNING), hour(EVENING))
            val whole = plan.days in HomePressure.DAYS..HomePressure.WEEK && PressureWeek.fits(Part.MORNING, plan.morning) && PressureWeek.fits(Part.EVENING, plan.evening)
            Week(plan, kept.getBoolean(REMINDS, false)).takeIf { whole }
        }.getOrNull()
    }

    class Receiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = stayAwakeFor(context) { context.features.pressureWeek.check().join() }
    }

    companion object {
        private const val CHANNEL = "pressure_week"
        private const val NOTIFICATION_ID = 41420

        /** Health Connect answers in much less, if it does. */
        private const val ANSWERS_IN_MS = 5_000L
        private const val FROM = "from"
        private const val DAYS = "days"
        private const val MORNING = "morning"
        private const val EVENING = "evening"
        private const val REMINDS = "reminds"
        private const val TOLD = "told"
        private const val LEFT = "left"

        /** Whether the phone shows it. The band is told all the same. */
        fun allowed(context: Context): Boolean = context.showsNotices(CHANNEL)
    }
}
