package club.touchtech.openmemeband.update

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import club.touchtech.openmemeband.updater
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Asks GitHub once a day which version of the app is the newest. Nothing is downloaded, and Today tells of it when it is next opened. */
class UpdateCheck(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = when {
        withContext(Dispatchers.Main.immediate) { applicationContext.updater.look().await() } -> Result.success()
        runAttemptCount < TRIES - 1 -> Result.retry()
        else -> Result.failure()
    }

    companion object {
        private const val NAME = "update_check"
        private const val TRIES = 3

        fun schedule(context: Context, on: Boolean) {
            val works = WorkManager.getInstance(context)
            if (!on) {
                works.cancelUniqueWork(NAME)
                return
            }
            val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            works.enqueueUniquePeriodicWork(
                NAME, ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<UpdateCheck>(1, TimeUnit.DAYS).setConstraints(online).build(),
            )
        }
    }
}
