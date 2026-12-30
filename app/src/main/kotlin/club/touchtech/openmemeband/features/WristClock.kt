package club.touchtech.openmemeband.features

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.RouteRequest
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.LifeModeStore
import club.touchtech.openmemeband.health.WristQuestionStore
import club.touchtech.openmemeband.protocol.activity.LifeModes
import club.touchtech.openmemeband.protocol.activity.WristQuestions
import club.touchtech.openmemeband.says
import java.time.ZonedDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * The few things the app says at an hour the user chose: the daily questions, and that a life mode ends today with the
 * band still changed. One inexact alarm at a time, for whatever comes first, so nothing wakes the phone in between.
 */
internal object WristClock {
    private const val TICK = "club.touchtech.openmemeband.WRIST_TICK"
    private const val ANSWER = "club.touchtech.openmemeband.WRIST_ANSWER"
    private const val CHANNEL_QUESTIONS = "wrist_questions"
    private const val CHANNEL_MODES = "life_modes"
    private const val ID_QUESTION = 41370
    private const val ID_MODE = 41371

    /** Sets the alarm for the next moment; called after every change and [check]. */
    fun schedule(context: Context) {
        val now = ZonedDateTime.now()
        val mode = LifeModeStore.periods(context).mapNotNull { LifeModes.remindAt(it, now.zone) }.minOrNull()?.coerceAtLeast(now.toEpochSecond() + 5)
        val next = listOfNotNull(WristQuestions.next(WristQuestionStore.questions(context), now), mode).minOrNull()
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = PendingIntent.getBroadcast(context, 0, Intent(context, Receiver::class.java).setAction(TICK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (next == null) alarms.cancel(intent) else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next * 1000, intent)
    }

    /**
     * Says what is due and sets the next alarm. Also at every start and clock change: a phone that was restarting, or an
     * app that was updating, at the hour of a question lost its alarm, and the question is still in time.
     */
    @Synchronized
    fun check(context: Context) {
        val now = ZonedDateTime.now()
        WristQuestions.due(WristQuestionStore.questions(context), WristQuestionStore.asked(context), now, WristQuestionStore.answers(context)).forEach { ask ->
            WristQuestionStore.setAsked(context, ask.question.id, ask.day)
            askNow(context, ask)
        }
        modesDue(context, now).forEach { p ->
            LifeModeStore.update(context, p.id) { it.copy(reminded = true) }
            // Put back by hand, there is nothing to say.
            if (p.owed) remindMode(context, p)
        }
        schedule(context)
    }

    /** The modes whose last evening has come. */
    private fun modesDue(context: Context, now: ZonedDateTime = ZonedDateTime.now()) =
        LifeModeStore.periods(context).filter { p -> LifeModes.remindAt(p, now.zone)?.let { it <= now.toEpochSecond() } == true }

    fun allowed(context: Context): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled() &&
        (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    /** On the phone with Yes and No; on the band, where "Open on phone" is the one button a notification has, as a yes. */
    private fun askNow(context: Context, ask: WristQuestions.Ask) {
        val q = ask.question
        val medicine = q.medicine.isNotEmpty()
        context.features.notifications.ask(q.id, ask.day, q.text, context.getString(if (medicine) R.string.medicine_ask_body else R.string.wrist_ask_body))
        channel(context, CHANNEL_QUESTIONS, R.string.wrist_title, NotificationManager.IMPORTANCE_DEFAULT)
        fun action(yes: Boolean) = PendingIntent.getBroadcast(
            context, 0,
            // The address keeps one question's buttons from replacing another's.
            Intent(context, Receiver::class.java).setAction(ANSWER).setData("wrist:${q.id}/${ask.day}/$yes".toUri())
                .putExtra("id", q.id).putExtra("day", ask.day).putExtra("yes", yes),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        post(
            context, q.id, ID_QUESTION,
            NotificationCompat.Builder(context, CHANNEL_QUESTIONS)
                .setContentTitle(context.getString(if (medicine) R.string.medicine_ask_phone else R.string.wrist_ask_phone))
                .says(q.text)
                .setContentIntent(RouteRequest.onTap(context, ID_QUESTION, if (medicine) RouteRequest.INTAKE else RouteRequest.QUESTIONS))
                .addAction(0, context.getString(if (medicine) R.string.medicine_yes else R.string.wrist_yes), action(true))
                .addAction(0, context.getString(if (medicine) R.string.medicine_no else R.string.wrist_no), action(false)),
        )
    }

    fun record(context: Context, id: String, day: Long, yes: Boolean) {
        context.features.scope.launch(Dispatchers.IO) { runCatching { WristQuestionStore.answer(context, id, day, yes) } }
        withdraw(context, id)
        LogBook.i("A daily question was answered")
    }

    /** Answered in the app, or with null the answer taken back. A question about another day still waits for its own. */
    fun answer(context: Context, id: String, day: Long, yes: Boolean?) {
        WristQuestionStore.answer(context, id, day, yes)
        if (yes != null && WristQuestionStore.asked(context)[id] == day) withdraw(context, id)
    }

    /** Nobody has to answer it any more, neither on the phone nor on the band. */
    fun withdraw(context: Context, id: String) {
        NotificationManagerCompat.from(context).cancel(id, ID_QUESTION)
        context.features.notifications.unask(id)
    }

    private fun remindMode(context: Context, p: LifeModes.Period) {
        channel(context, CHANNEL_MODES, R.string.mode_title, NotificationManager.IMPORTANCE_DEFAULT)
        post(
            context, p.id, ID_MODE,
            NotificationCompat.Builder(context, CHANNEL_MODES)
                .setContentTitle(context.getString(R.string.mode_ends_title, context.getString(LifeModeSwitch.name(p.mode))))
                .says(context.getString(if (p.alarms.any { !it.settled }) R.string.mode_ends_alarms else R.string.mode_ends_sensors))
                .setContentIntent(RouteRequest.onTap(context, ID_MODE, RouteRequest.LIFE_MODE)),
        )
    }

    private fun channel(context: Context, id: String, name: Int, importance: Int) {
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(NotificationChannel(id, context.getString(name), importance))
    }

    private fun post(context: Context, tag: String, id: Int, builder: NotificationCompat.Builder) {
        if (!allowed(context)) return
        val notification = builder.setSmallIcon(R.drawable.ic_stat_band).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setAutoCancel(true).build()
        try {
            NotificationManagerCompat.from(context).notify(tag, id, notification)
        } catch (_: SecurityException) {
            // The permission was taken back since the check.
        }
    }

    class Receiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val app = context.applicationContext
            stayAwakeFor(app) {
                when (intent.action) {
                    TICK -> {
                        if (modesDue(app).any { it.owed }) app.features.lifeModes.look()
                        check(app)
                    }
                    ANSWER -> intent.getStringExtra("id")?.let { record(app, it, intent.getLongExtra("day", 0), intent.getBooleanExtra("yes", false)) }
                }
            }
        }
    }
}
