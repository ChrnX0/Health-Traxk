package club.touchtech.openmemeband.health

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import club.touchtech.openmemeband.features
import java.util.concurrent.TimeUnit

class HealthConnectWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result =
        if (applicationContext.features.health.exportPending()) Result.success() else Result.retry()

    internal companion object {
        private const val PERIODIC = "health-connect-periodic"
        private const val ON_CHANGE = "health-connect-on-change"

        fun schedulePeriodic(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC,
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<HealthConnectWorker>(15, TimeUnit.MINUTES)
                    .setInitialDelay(15, TimeUnit.MINUTES)
                    .build(),
            )
        }

        fun enqueue(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                ON_CHANGE,
                ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<HealthConnectWorker>().build(),
            )
        }

        fun cancel(context: Context) {
            val work = WorkManager.getInstance(context)
            work.cancelUniqueWork(ON_CHANGE)
            work.cancelUniqueWork(PERIODIC)
        }
    }
}
