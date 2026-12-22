package club.touchtech.openmemeband.health

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.Operation
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import club.touchtech.openmemeband.protocol.activity.DayAhead
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/**
 * Work that belongs to an hour of the day. "Every 24 hours" alone isn't that: each late run (the phone sleeps) pushes all
 * the next ones, and after a trip or a clock change it keeps the old place's hour.
 */
internal object DailyWork {
    enum class Change {
        /** Leave it if it's already waiting. */
        KEEP,

        /** The hour, the clock or the time zone changed, or it has just run: say again when the next one is. */
        MOVE,
    }

    fun schedule(context: Context, name: String, worker: Class<out CoroutineWorker>, time: LocalTime, change: Change, now: ZonedDateTime = ZonedDateTime.now()): Operation {
        val next = DayAhead.nextAt(time.hour * 60 + time.minute, now) * 1000
        val delay = next - now.toInstant().toEpochMilli()
        val request = PeriodicWorkRequest.Builder(worker, 1, TimeUnit.DAYS)
        // UPDATE keeps the old count of 24 hours, so the time itself is given; it also doesn't stop a worker that calls this.
        if (change == Change.MOVE) request.setNextScheduleTimeOverride(next) else request.setInitialDelay(delay, TimeUnit.MILLISECONDS)
        return WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            name,
            if (change == Change.MOVE) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP,
            request.build(),
        )
    }
}
