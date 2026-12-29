package club.touchtech.openmemeband.data

import android.annotation.SuppressLint
import android.content.Context
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteException
import androidx.work.Configuration
import androidx.work.Operation
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.await
import androidx.work.impl.WorkManagerImpl
import androidx.work.impl.utils.ForceStopRunnable
import club.touchtech.openmemeband.diagnostics.LogBook
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import kotlinx.coroutines.withContext

/**
 * What the app leaves for later: reminders, the copy of the day, what goes to Health Connect. WorkManager writes each step of it in a database of its
 * own, and on a full phone it can't. By itself it closes the app then, and a work whose end it couldn't write never comes again until the app starts
 * anew, which with a band connected may take weeks. Here the app stays open, and once there is room all is planned as it should be.
 */
// It tidies up after itself only as the app starts, and has no public way to be asked for that.
@SuppressLint("RestrictedApi", "VisibleForTests")
internal class PlannedWork(works: () -> WorkManager) : Unsaved.Keeper {
    private val works by lazy { (works() as WorkManagerImpl).also(::watch) }

    /** Something isn't written down as it is: a work that ended still counts as running, or one that waits has nobody to call it. */
    @Volatile
    private var untidy = false

    /** Each time one of its own, as the same words can be said twice. */
    private class Asked(val what: WorkManager.(String) -> Operation)

    /** The last word on each name, until it is written down. */
    private val asks = ConcurrentHashMap<String, Asked>()

    /** Works that failed without having begun, and whether they still wait to be put back in line. */
    private val unbegun = ConcurrentHashMap<String, Boolean>()

    /** WorkManager gives it one thing after the other. */
    private val bookkeeper = Executors.newSingleThreadExecutor { Thread(it, "planned work") }

    val configuration: Configuration = Configuration.Builder()
        .setInitializationExceptionHandler(::leftUntidy)
        .setTaskExecutor { task ->
            bookkeeper.execute {
                try {
                    task.run()
                } catch (e: SQLiteException) {
                    // Android has just deleted it. An app that starts again plans everything anew.
                    if (e is SQLiteDatabaseCorruptException) throw e
                    leftUntidy(e)
                }
            }
        }
        .build()

    private fun leftUntidy(error: Throwable?) {
        if (!untidy) LogBook.w("What is planned couldn't be written down", error)
        untidy = true
        Unsaved.owes(this)
    }

    /** A beginning or an end that can't be written often gives no error: WorkManager only says that the work has to come again, or that it failed. */
    @SuppressLint("NewApi") // Older ones than Android 12 don't tell the reason why, only that there was one.
    private fun watch(works: WorkManagerImpl) = works.processor.addExecutionListener { work, again ->
        val found = works.getWorkInfoById(UUID.fromString(work.workSpecId))
        found.addListener({
            val info = try {
                found.get()
            } catch (e: ExecutionException) {
                return@addListener leftUntidy(e.cause)
            }
            val left = when (info?.state) {
                WorkInfo.State.RUNNING -> true
                // One that Android stopped half-way, as its network went away, is overdue too, but all of that is written down.
                WorkInfo.State.ENQUEUED ->
                    again && info.stopReason == WorkInfo.STOP_REASON_NOT_STOPPED && info.nextScheduleTimeMillis <= System.currentTimeMillis()
                // There was no room for its beginning, but a moment later for this. One more chance: a work that can't be made at all fails so too.
                WorkInfo.State.FAILED -> info.runAttemptCount == 0 && unbegun.putIfAbsent(work.workSpecId, true) == null
                else -> false
            }
            if (left && !works.processor.isEnqueued(work.workSpecId)) leftUntidy(null)
        }, Runnable::run)
    }

    /** See [plan]. */
    @Synchronized
    fun ask(name: String, what: WorkManager.(String) -> Operation): Operation {
        val asked = Asked(what)
        asks[name] = asked
        val operation = works.what(name)
        operation.result.addListener({
            val error = try {
                operation.result.get()
                null
            } catch (e: ExecutionException) {
                e.cause
            }
            // It may be there already and only not be called, and then it takes more than asking again.
            if (error is SQLiteException) return@addListener leftUntidy(error)
            asks.remove(name, asked)
            if (error != null) LogBook.w("Couldn't plan $name", error)
        }, Runnable::run)
        return operation
    }

    /** What was said last of [name], unless it is written down by now. */
    @Synchronized
    private fun askAgain(name: String): Operation? = asks[name]?.let { ask(name, it.what) }

    private fun done() = !untidy && asks.isEmpty()

    override suspend fun write() {
        try {
            // First what was asked for: the tidying up starts what is due, and one of these may call it off.
            for (name in asks.keys) askAgain(name)?.await()
            if (untidy) withContext(works.workTaskExecutor.taskCoroutineDispatcher) {
                // It takes all that counts as running for left behind, so not while something runs.
                if (works.processor.hasWork()) return@withContext
                // Said first: should the app end in the middle of it, its next start goes on with it. And without room nothing is called off.
                works.preferenceUtils.setNeedsReschedule(true)
                // One that was called off since then runs once more too, and does nothing: each looks at its own setting.
                for ((id, waits) in unbegun) if (waits) {
                    works.workDatabase.workSpecDao().setState(WorkInfo.State.ENQUEUED, id)
                    unbegun[id] = false
                }
                ForceStopRunnable(works.applicationContext, works).forceStopRunnable()
                untidy = false
            }
        } catch (_: SQLiteException) {
            // There is no room yet.
        }
        Unsaved.written(this)
        // Also when something failed just now.
        if (!done()) Unsaved.owes(this)
    }

    companion object {
        @Volatile
        private var one: PlannedWork? = null

        fun get(context: Context): PlannedWork = one ?: synchronized(this) {
            val app = context.applicationContext
            one ?: PlannedWork { WorkManager.getInstance(app) }.also { one = it }
        }
    }
}

/** Leaves for later what goes by [name], or calls it off. The last word on a name counts, also when the phone has no room to write it down yet. */
internal fun Context.plan(name: String, what: WorkManager.(String) -> Operation): Operation = PlannedWork.get(this).ask(name, what)
