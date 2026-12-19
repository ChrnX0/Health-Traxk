package club.touchtech.openmemeband.health

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.protocol.activity.WakeSchedule
import java.time.Duration
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

internal object BandSyncPlan {
    private const val MORNING_WORK = "band-morning-sync"
    private const val DEFAULT_WAKE = 7 * 60

    fun wakeAt(context: Context): LocalTime? {
        val minute = prefs(context).getInt("wake_minute", -1)
        return if (minute in 0..1439) LocalTime.ofSecondOfDay(minute * 60L) else null
    }

    fun defaultWake(): LocalTime = LocalTime.ofSecondOfDay(DEFAULT_WAKE * 60L)

    fun reduceOnLowBattery(context: Context): Boolean = prefs(context).getBoolean("reduce_low_battery", false)

    fun wakeDays(context: Context): Int = prefs(context).getInt("wake_days", WakeSchedule.ALL_DAYS) and WakeSchedule.ALL_DAYS

    fun setWakeDays(context: Context, days: Int) {
        prefs(context).edit().putInt("wake_days", days and WakeSchedule.ALL_DAYS).apply()
    }

    fun setLowBatteryReduction(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("reduce_low_battery", enabled).apply()
    }

    fun setWakeAt(context: Context, time: LocalTime?) {
        prefs(context).edit().putInt("wake_minute", time?.toSecondOfDay()?.div(60) ?: -1).apply()
        if (time == null) WorkManager.getInstance(context).cancelUniqueWork(MORNING_WORK)
        else schedule(context, ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE)
    }

    fun schedule(context: Context, policy: ExistingPeriodicWorkPolicy = ExistingPeriodicWorkPolicy.KEEP) {
        val time = wakeAt(context) ?: return
        val now = ZonedDateTime.now()
        val today = now.toLocalDate().atTime(time).atZone(now.zone)
        val next = if (today.isAfter(now)) today else now.toLocalDate().plusDays(1).atTime(time).atZone(now.zone)
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            MORNING_WORK, policy,
            PeriodicWorkRequestBuilder<MorningBandSyncWorker>(1, TimeUnit.DAYS)
                .setInitialDelay(Duration.between(now, next).toMillis(), TimeUnit.MILLISECONDS)
                .build(),
        )
    }

    fun withinWakeWindow(context: Context): Boolean {
        val time = wakeAt(context) ?: return false
        return WakeSchedule.isInWindow(ZonedDateTime.now(), time, wakeDays(context))
    }

    private fun prefs(context: Context) = context.getSharedPreferences("band_sync_plan", Context.MODE_PRIVATE)
}

class MorningBandSyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        if (BandSyncPlan.withinWakeWindow(applicationContext)) applicationContext.features.health.syncNearWake()
        return Result.success()
    }
}
