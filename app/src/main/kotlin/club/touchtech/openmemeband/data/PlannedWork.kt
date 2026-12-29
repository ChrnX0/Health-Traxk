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
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.withContext

/**
 * What the app leaves for later: reminders, the copy of the day, what goes to Health Connect. WorkManager writes each step of it in a database of its
 * own, and on a full phone it can't. By itself it closes the app then, and a work whose end it couldn't write never comes again until the app starts
 * anew, which with a band connected may take weeks. Here the app stays open, and once there is room all is planned as it should be.
 */
// It tidies up after itself only as the app starts, and has no public way to be asked for that.
@SuppressLint("RestrictedApi", "VisibleForTests")
internal class PlannedWork(private val pause: Duration = 500.milliseconds, works: () -> WorkManager) : Unsaved.Keeper {
    private val works by lazy { (works() as WorkManagerImpl).also(::watch) }

    /** Something isn't written down as it is: a work that ended still counts as running, or one that waits has nobody to call it. */
    @Volatile
    private var untidy = false

    /** Each time one of its own, as the same words can be said twice. */
    private class Asked(val what: WorkManager.(String) -> Operation)

    /** The last word on each name, until it is written down. */
    private val asks = ConcurrentHashMap<String, Asked>()

    /** WorkManager gives it one thing after the other. */
    private val bookkeeper = Executors.newSingleThreadExecutor { Thread(it, "planned work") }

    val configuration: Configuration = Configuration.Builder()
        .setInitializationExceptionHandler(::leftUntidy)
        .setTaskExecutor { task ->
            bookkeeper.execute {
                // A work whose beginning can't be written is begun again at once, without end.
                if (untidy) Thread.sleep(pause.inWholeMilliseconds)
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

    /** A beginning or an end that can't be written often gives no error: WorkManager only says that the work has to come again. */
    private fun watch(works: WorkManagerImpl) = works.processor.addExecutionListener { work, again ->
        if (!again) return@addExecutionListener
        val found = works.getWorkInfoById(UUID.fromString(work.workSpecId))
        found.addListener({
            val info = try {
                found.get()
            } catch (e: ExecutionException) {
                return@addListener leftUntidy(e.cause)
            }
            val overdue = when (info?.state) {
                WorkInfo.State.RUNNING -> true
                WorkInfo.State.ENQUEUED -> info.nextScheduleTimeMillis <= System.currentTimeMillis()
                else -> false
            }
            if (overdue && !works.processor.isEnqueued(work.workSpecId)) leftUntidy(null)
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
                ForceStopRunnable(works.applicationContext, works).forceStopRunnable()
                untidy = false
            }
        } catch (_: SQLiteException) {
            // There is no room yet.
        }
        if (!done()) return
        Unsaved.written(this)
        // Something may have failed just now.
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
