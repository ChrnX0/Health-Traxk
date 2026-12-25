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
    override suspend fun doWork(): Result {
        val health = applicationContext.features.health
        val sent = health.exportPending()
        // A failed read isn't worth a retry: the next one goes on from the same place.
        health.readOthers(background = true, minGapSeconds = READ_GAP_S)
        return if (sent) Result.success() else Result.retry()
    }

    internal companion object {
        private const val PERIODIC = "health-connect-periodic"
        private const val HISTORY = "health-connect-history"
        private const val READ_GAP_S = 55 * 60L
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
                // A change can arrive after the running worker takes its snapshot.
                // Queue a successor so that change is not left for the periodic job.
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                OneTimeWorkRequestBuilder<HealthConnectWorker>().build(),
            )
        }

        /** Apart from the others: should Health Connect refuse something of years ago again and again, what is new doesn't wait behind it. */
        fun sendHistory(context: Context, policy: ExistingWorkPolicy) {
            WorkManager.getInstance(context).enqueueUniqueWork(HISTORY, policy, OneTimeWorkRequestBuilder<HealthConnectHistoryWorker>().build())
        }

        fun cancelHistory(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(HISTORY)
        }

        fun cancel(context: Context) {
            val work = WorkManager.getInstance(context)
            work.cancelUniqueWork(ON_CHANGE)
            work.cancelUniqueWork(PERIODIC)
            work.cancelUniqueWork(HISTORY)
        }
    }
}

/** Sends the history that was asked for. Android ends a work that takes more than ten minutes and runs it again later: it goes on from where it got. */
class HealthConnectHistoryWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = if (applicationContext.features.health.sendHistory()) Result.success() else Result.retry()
}
