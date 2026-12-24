package club.touchtech.openmemeband.health

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.PersonalAlerts
import club.touchtech.openmemeband.protocol.activity.PersonalAlerts.Kind
import club.touchtech.openmemeband.protocol.activity.SleepBaseline
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Personal alerts (034): choices and what was already told, in `files/personal_alerts.json` (in backups).
 * All off by default. The rules are in [PersonalAlerts]; nothing leaves the phone.
 */
internal object PersonalAlertNotifier {
    data class Choices(val kinds: Set<Kind> = emptySet(), val days: Int = 3, val quietFrom: Int = 22 * 60, val quietUntil: Int = 8 * 60)

    private const val CHANNEL = "personal_alerts"
    private const val NOTIFICATION_ID = 41340
    private const val WORK = "personal_alerts_after_quiet"

    private val file = JsonFile("personal_alerts.json")
    val changes: StateFlow<Long> = file.changes

    fun choices(context: Context): Choices {
        val o = file.read(context)
        val default = Choices()
        val names = o.optJSONArray("kinds")?.let { a -> (0 until a.length()).map(a::optString) }.orEmpty()
        return Choices(
            kinds = Kind.entries.filter { it.name in names }.toSet(),
            days = o.optInt("days", default.days).takeIf { it in PersonalAlerts.DAY_CHOICES } ?: default.days,
            quietFrom = o.optInt("quietFrom", default.quietFrom).coerceIn(0, 1439),
            quietUntil = o.optInt("quietUntil", default.quietUntil).coerceIn(0, 1439),
        )
    }

    fun set(context: Context, value: Choices) = file.edit(context) {
        it.put("kinds", JSONArray(value.kinds.map(Kind::name)))
            .put("days", value.days)
            .put("quietFrom", value.quietFrom)
            .put("quietUntil", value.quietUntil)
    }

    /** Works out today's patterns and tells the new ones, or waits for the quiet hours to end. Call off the main thread. */
    @Synchronized
    fun check(context: Context, store: HealthStore) {
        val choices = choices(context)
        if (choices.kinds.isEmpty() || !allowed(context)) return
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val told = file.read(context).optJSONObject("told")
        val history = history(context, store, today, zone, choices.kinds, choices.days + 4)
        val due = history.filter { (kind, days) ->
            PersonalAlerts.due(days, choices.days, told?.longOrNull(kind.name), today.toEpochDay())
        }.mapValues { PersonalAlerts.run(it.value) }
        if (due.isEmpty()) return
        quietFor(context, LocalTime.now(zone))?.let { minutes ->
            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK,
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<PersonalAlertWorker>().setInitialDelay(minutes + 1L, TimeUnit.MINUTES).build(),
            )
            return
        }
        if (!post(context, due)) return
        file.edit(context) { root ->
            val seen = root.optJSONObject("told") ?: JSONObject().also { root.put("told", it) }
            due.keys.forEach { seen.put(it.name, today.toEpochDay()) }
        }
    }

    /** Minutes from [now] until the quiet hours the user chose end, or null outside them. */
    fun quietFor(context: Context, now: LocalTime): Int? = choices(context).let { PersonalAlerts.quietFor(now.hour * 60 + now.minute, it.quietFrom, it.quietUntil) }

    /** For each kind, whether each of the last [count] days was unusual, oldest first. Today's night isn't known until it is over. */
    private fun history(context: Context, store: HealthStore, today: LocalDate, zone: ZoneId, kinds: Set<Kind>, count: Int): Map<Kind, List<Boolean?>> {
        val days = (count - 1 downTo 0).map { today.minusDays(it.toLong()) }
        val result = LinkedHashMap<Kind, List<Boolean?>>()
        val over by lazy { store.nightIsOver(today, zone) }
        if (Kind.RESTING_HR_UP in kinds || Kind.HRV_DOWN in kinds) {
            // The scores aren't needed here, only the values and their baselines.
            val readiness = ReadinessCalc.days(store, days, zone, sleepScores = emptyMap())
            if (Kind.RESTING_HR_UP in kinds) result[Kind.RESTING_HR_UP] = readiness.map { PersonalAlerts.restingUp(it.restingHr, it.restingBaseline) }
            if (Kind.HRV_DOWN in kinds) result[Kind.HRV_DOWN] = readiness.map { if (it.date == today && !over) null else PersonalAlerts.hrvDown(it.hrvMs, it.hrvBaseline) }
        }
        if (Kind.SHORT_SLEEP in kinds) {
            val from = days.first().minusDays(SleepReferences.DAYS + 1).atStartOfDay(zone).toEpochSecond()
            val to = today.plusDays(1).atStartOfDay(zone).toEpochSecond()
            val nights = store.sleeps(from, to).byDay(zone)
            val slept = nights.filter { !it.main.nap }.associate { it.date to it.sleptMinutes }
            val unusual = unusualDays(context)
            result[Kind.SHORT_SLEEP] = days.map { day ->
                val usual = SleepBaseline.from(nights.usualBefore(day, unusual).map { it.sleptMinutes })
                if (day == today && !over) null else PersonalAlerts.shortSleep(slept[day], usual?.medianMinutes)
            }
        }
        return result
    }

    fun allowed(context: Context): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        val channel = context.getSystemService(NotificationManager::class.java)?.getNotificationChannel(CHANNEL)
        return channel == null || channel.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun post(context: Context, due: Map<Kind, Int>): Boolean {
        val system = context.getSystemService(NotificationManager::class.java) ?: return false
        system.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.traxk_alert_channel), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val body = due.entries.joinToString("\n") { (kind, days) ->
            context.getString(
                when (kind) {
                    Kind.RESTING_HR_UP -> R.string.traxk_alert_resting_body
                    Kind.HRV_DOWN -> R.string.traxk_alert_hrv_body
                    Kind.SHORT_SLEEP -> R.string.traxk_alert_sleep_body
                },
                days,
            )
        }
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            android.app.PendingIntent.getActivity(context, NOTIFICATION_ID, it, android.app.PendingIntent.FLAG_IMMUTABLE)
        }
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_band)
            .setContentTitle(context.getString(R.string.traxk_alert_notification))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body + "\n" + context.getString(R.string.traxk_alert_note)))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        return try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
            true
        } catch (_: SecurityException) {
            // The permission was taken back since [allowed].
            false
        }
    }
}

/** Runs the check again when the quiet hours end. */
public class PersonalAlertWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        runCatching { PersonalAlertNotifier.check(applicationContext, HealthStore.get(applicationContext)) }
        Result.success()
    }
}
