package club.touchtech.openmemeband.health

import android.content.Context
import androidx.work.Configuration
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.Operation
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkInfo
import androidx.work.WorkManager
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.activity.DayAhead
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/**
 * How WorkManager is set up. It tidies up its own database as the app starts, and closes the app if it can't: on a full phone, each time it is
 * opened. Told who hears of it, it leaves that for the next start, and what is planned stays planned.
 */
internal fun plannedWork(): Configuration =
    Configuration.Builder().setInitializationExceptionHandler { LogBook.w("The planned work couldn't be tidied up", it) }.build()

/**
 * Work that belongs to an hour of the day. "Every 24 hours" alone isn't that: each late run (the phone sleeps) pushes all
 * the next ones, and after a trip or a clock change it keeps the old place's hour.
 */
internal object DailyWork {
    enum class Change {
        /** Leave it if it's already waiting. */
        KEEP,

        /** The hour changed, or it has just run: say again when the next one is. */
        MOVE,

        /**
         * The clock or the time zone changed: like [MOVE], unless a run is already due. Android also sets the clock by a
         * second now and then, and that must not skip a morning the phone slept through. Not for the main thread.
         */
        CLOCK,
    }

    fun schedule(context: Context, name: String, worker: Class<out CoroutineWorker>, time: LocalTime, change: Change, now: ZonedDateTime = ZonedDateTime.now()): Operation? {
        val works = WorkManager.getInstance(context)
        if (change == Change.CLOCK && works.getWorkInfosForUniqueWork(name).get().any {
                it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED && it.nextScheduleTimeMillis <= now.toInstant().toEpochMilli()
            }
        ) return null
        val next = DayAhead.nextAt(time.hour * 60 + time.minute, now) * 1000
        val delay = next - now.toInstant().toEpochMilli()
        val request = PeriodicWorkRequest.Builder(worker, 1, TimeUnit.DAYS)
        // UPDATE keeps the old count of 24 hours, so the time itself is given; it also doesn't stop a worker that calls this.
        if (change != Change.KEEP) request.setNextScheduleTimeOverride(next) else request.setInitialDelay(delay, TimeUnit.MILLISECONDS)
        return works.enqueueUniquePeriodicWork(
            name,
            if (change == Change.KEEP) ExistingPeriodicWorkPolicy.KEEP else ExistingPeriodicWorkPolicy.UPDATE,
            request.build(),
        )
    }
}
