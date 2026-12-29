package club.touchtech.openmemeband

import android.database.sqlite.SQLiteDatabase
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.impl.WorkManagerImpl
import androidx.work.impl.utils.ForceStopRunnable
import club.touchtech.openmemeband.health.HistoryCheck
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlannedWorkTest {
    private val app = RuntimeEnvironment.getApplication()
    private val planned = WorkManagerImpl.getInstance(app)

    /** What WorkManager does by itself as the app starts, on a thread of its own. An error there closes the app. */
    private fun tidyUp() = CompletableFuture.runAsync(ForceStopRunnable(app, planned)).get()

    @Test
    fun `work that can't be tidied up as the app starts doesn't close it, and stays planned`() {
        val work = OneTimeWorkRequestBuilder<HistoryCheck>().setInitialDelay(1, TimeUnit.DAYS).build()
        planned.enqueue(work).result.get()
        // All tests of a run share it, and it stays among the files of the first of these.
        val file = File(planned.applicationContext.noBackupFilesDir, "androidx.work.workdb")
        val database = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE)
        // As an app that was closed in the middle of it leaves it.
        database.execSQL("UPDATE WorkSpec SET state = 1 WHERE id = '${work.id}'")
        fun state() = planned.getWorkInfoById(work.id).get()!!.state
        assertEquals(WorkInfo.State.RUNNING, state())
        database.execSQL("CREATE TRIGGER no_room BEFORE UPDATE ON WorkSpec BEGIN SELECT RAISE(ABORT, 'no room'); END")
        try {
            tidyUp()
        } finally {
            database.execSQL("DROP TRIGGER no_room")
        }
        assertEquals(WorkInfo.State.RUNNING, state())
        tidyUp()
        assertEquals(WorkInfo.State.ENQUEUED, state())
        planned.cancelWorkById(work.id).result.get()
        database.close()
    }
}
