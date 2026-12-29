package club.touchtech.openmemeband.health

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Looks at every page of the history once a day, with the phone lying idle on its charger. A damaged page may be one that nobody reads for
 * months. Found early, what was on it is still in the last backup and in the files that the band sent.
 */
class HistoryCheck(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val store = HealthStore.get(applicationContext)
        store.check()
        store.damaged.forget(olderThan = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(KEPT_DAYS))
        Result.success()
    }

    companion object {
        /** How long a damaged file is kept after what could be read in it was saved. */
        const val KEPT_DAYS = 30L

        fun schedule(context: Context) {
            val idle = Constraints.Builder().setRequiresCharging(true).setRequiresDeviceIdle(true).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "history_check", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<HistoryCheck>(1, TimeUnit.DAYS).setConstraints(idle).build(),
            )
        }
    }
}
