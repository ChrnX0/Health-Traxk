package club.touchtech.openmemeband

import android.app.Application
import android.app.job.JobParameters.STOP_REASON_CONSTRAINT_CONNECTIVITY
import android.app.job.JobScheduler
import android.content.Context
import android.content.ContextWrapper
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteFullException
import android.os.Looper
import androidx.lifecycle.MutableLiveData
import androidx.work.Configuration
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.Operation
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.impl.ExecutionListener
import androidx.work.impl.StartStopToken
import androidx.work.impl.WorkManagerImpl
import androidx.work.impl.model.WorkGenerationalId
import androidx.work.impl.utils.ForceStopRunnable
import androidx.work.impl.utils.futures.SettableFuture
import club.touchtech.openmemeband.data.FullPlans
import club.touchtech.openmemeband.data.PlannedWork
import club.touchtech.openmemeband.data.Unsaved
import club.touchtech.openmemeband.health.BedtimeReminder
import club.touchtech.openmemeband.health.HistoryCheck
import java.io.File
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlannedWorkTest {
    private val app = RuntimeEnvironment.getApplication()
    private val planned = WorkManagerImpl.getInstance(app)

    /** What nobody caught, and closes the app on a phone. */
    private val closings = CopyOnWriteArrayList<Throwable>()
    private val before = Thread.getDefaultUncaughtExceptionHandler()

    @Before
    fun listen() = Thread.setDefaultUncaughtExceptionHandler { _, error -> closings += error }

    @After
    fun putBack() = Thread.setDefaultUncaughtExceptionHandler(before)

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
        runBlocking { Unsaved.tryAgain() }
        assertEquals(WorkInfo.State.ENQUEUED, state())
        planned.cancelWorkById(work.id).result.get()
        database.close()
    }

    /** With files of its own, as all tests of a run share the other. It really runs what is planned. */
    private val plans: PlannedWork = PlannedWork { own }
    private val own: WorkManagerImpl by lazy {
        // It runs nothing in a process that isn't the app's.
        app.applicationInfo.processName = Application.getProcessName()
        val apart = object : ContextWrapper(app) {
            override fun getApplicationContext() = this
            override fun getNoBackupFilesDir() = File(app.filesDir, "apart").apply { mkdirs() }
        }
        Class.forName("androidx.work.impl.WorkManagerImplExtKt").getMethod("createWorkManager", Context::class.java, Configuration::class.java)
            .invoke(null, apart, plans.configuration) as WorkManagerImpl
    }

    @After
    fun forget() = Unsaved.written(plans)

    class Round(context: Context, parameters: WorkerParameters) : Worker(context, parameters) {
        override fun doWork(): Result {
            during(tags)
            return if ("again" in tags) Result.retry() else Result.success()
        }

        companion object {
            var during: (Set<String>) -> Unit = {}
        }
    }

    /** WorkManager can't make one: it knows of no third thing. */
    class Unmade(context: Context, parameters: WorkerParameters, @Suppress("unused") third: Int) : Worker(context, parameters) {
        override fun doWork() = Result.success()
    }

    private fun await(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000
        while (!done()) {
            assertTrue("$what: ${closings.map { "$it" }}", System.nanoTime() < end)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    private fun states(name: String) = own.getWorkInfosForUniqueWork(name).get().map { it.state }

    /** WorkManager has done all that follows the end of a work, down to what it does on its own thread. */
    private fun awaitTheEnd() {
        await("the end") { !own.processor.hasWork() }
        states("round")
    }

    /** How many works Android was asked to call later. WorkManager asks by a name of its own, and the pretended Android keeps what is asked by each apart. */
    private fun calls(): Int {
        val scheduler = own.schedulers.first { it.javaClass.simpleName == "SystemJobScheduler" }
        val android = scheduler.javaClass.getDeclaredField("mJobScheduler").apply { isAccessible = true }.get(scheduler) as JobScheduler
        return android.allPendingJobs.size
    }

    /** After the half minute that WorkManager gives a work that didn't go well. */
    private fun assertComesAgain(name: String) {
        val work = own.getWorkInfosForUniqueWork(name).get().single()
        assertEquals(WorkInfo.State.ENQUEUED to 1, work.state to calls())
        assertTrue(work.nextScheduleTimeMillis <= System.currentTimeMillis() + 30_000)
        assertFalse(owes())
    }

    private fun inADay() = OneTimeWorkRequestBuilder<Round>().setInitialDelay(1, TimeUnit.DAYS).build()

    private fun tryAgain() = runBlocking { Unsaved.tryAgain() }

    /** Whether it still has something to put in order. */
    private fun owes(): Boolean {
        val waiting = Unsaved::class.java.getDeclaredField("waiting").apply { isAccessible = true }.get(Unsaved) as StateFlow<*>
        return plans in waiting.value as Map<*, *>
    }

    /** WorkManager says that the work of this id ended and has to come again. */
    private fun ended(id: UUID) {
        val listeners = own.processor.javaClass.getDeclaredField("mOuterListeners").apply { isAccessible = true }.get(own.processor) as List<*>
        val ours = listeners.filterIsInstance<ExecutionListener>().single { "PlannedWork" in it.javaClass.name }
        ours.onExecuted(WorkGenerationalId("$id", 0), true)
    }

    /** Each quarter of an hour, and the first time at once. */
    private fun askForRounds() = plans.ask("round") {
        enqueueUniquePeriodicWork(it, ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<Round>(15, TimeUnit.MINUTES).build())
    }.result.get()

    @Test
    fun `a work that ends on a full phone doesn't close the app, and comes again once there is room`() {
        val rounds = AtomicInteger()
        Round.during = { if (rounds.incrementAndGet() == 1) FullPlans(own).fill() }
        askForRounds()
        assertEquals(1, calls())
        await("the first round") { rounds.get() == 1 }
        awaitTheEnd()
        assertEquals("what closes the app", emptyList<Throwable>(), closings.toList())
        assertEquals(listOf(WorkInfo.State.RUNNING) to 0, states("round") to calls())
        tryAgain()
        assertEquals("there is no room yet", listOf(WorkInfo.State.RUNNING) to true, states("round") to owes())
        assertNull("nobody is told: nothing of theirs is lost", runBlocking { Unsaved.state.first() })
        FullPlans(own).makeRoom()
        tryAgain()
        assertComesAgain("round")
        assertEquals("what closes the app", emptyList<Throwable>(), closings.toList())
    }

    @Test
    fun `an end that is lost without a word is made good too`() {
        val rounds = AtomicInteger()
        Round.during = { if (rounds.incrementAndGet() == 1) FullPlans(own).fill("WorkSpec" to "UPDATE") }
        askForRounds()
        await("the first round") { rounds.get() == 1 }
        awaitTheEnd()
        assertEquals(listOf(WorkInfo.State.RUNNING) to 0, states("round") to calls())
        FullPlans(own).makeRoom()
        tryAgain()
        assertComesAgain("round")
    }

    @Test
    fun `a work that wants to come again later does`() {
        val rounds = AtomicInteger()
        Round.during = {
            FullPlans(own).fill("SystemIdInfo" to "DELETE")
            rounds.incrementAndGet()
        }
        plans.ask("again") { enqueueUniqueWork(it, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<Round>().addTag("again").build()) }
        await("the first round") { rounds.get() == 1 }
        awaitTheEnd()
        assertEquals(listOf(WorkInfo.State.ENQUEUED) to 0, states("again") to calls())
        FullPlans(own).makeRoom()
        tryAgain()
        assertComesAgain("again")
    }

    @Test
    fun `a work that comes again by itself leaves nothing to tidy up`() {
        val rounds = AtomicInteger()
        Round.during = { rounds.incrementAndGet() }
        plans.ask("again") { enqueueUniqueWork(it, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<Round>().addTag("again").build()) }
        askForRounds()
        await("a round of each") { rounds.get() == 2 }
        awaitTheEnd()
        assertEquals(listOf(WorkInfo.State.ENQUEUED) to listOf(WorkInfo.State.ENQUEUED), states("again") to states("round"))
        assertEquals(2 to false, calls() to owes())
    }

    /** WorkManager plans the next round of both after the end of the first, and then calls off the job of the second. */
    @Test
    fun `a work that Android stops half-way isn't taken for left behind`() {
        val rounds = AtomicInteger()
        val goOn = CountDownLatch(1)
        Round.during = { rounds.incrementAndGet(); goOn.await() }
        plans.ask("round") { enqueueUniqueWork(it, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<Round>().build()) }.result.get()
        await("a round") { rounds.get() == 1 }
        // It has waited an hour for its network, which goes away in the middle of it.
        FullPlans(own).sql("UPDATE WorkSpec SET last_enqueue_time = last_enqueue_time - 3600000")
        val work = own.getWorkInfosForUniqueWork("round").get().single()
        own.processor.stopForegroundWork(StartStopToken(WorkGenerationalId("${work.id}", work.generation)), STOP_REASON_CONSTRAINT_CONNECTIVITY)
        await("the next round") { rounds.get() == 2 }
        val owed = owes()
        goOn.countDown()
        awaitTheEnd()
        assertEquals(listOf(WorkInfo.State.SUCCEEDED) to false, states("round") to owed)
    }

    @Test
    fun `two works that end at the same moment both come again`() {
        val rounds = AtomicInteger()
        val end = CountDownLatch(1)
        Round.during = {
            rounds.incrementAndGet()
            end.await()
        }
        for (name in listOf("one", "other")) plans.ask(name) {
            enqueueUniquePeriodicWork(it, ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<Round>(15, TimeUnit.MINUTES).build())
        }
        await("both") { rounds.get() == 2 }
        val steps = own.workTaskExecutor.serialTaskExecutor
        val waiting = steps.javaClass.getDeclaredField("mTasks").apply { isAccessible = true }.get(steps) as Collection<*>
        val hold = CountDownLatch(1)
        steps.execute { hold.await() }
        end.countDown()
        await("the end of both waits to be written down") { waiting.size == 2 }
        hold.countDown()
        awaitTheEnd()
        assertEquals(2, calls())
    }

    @Test
    fun `a work of every quarter of an hour that fails with an error comes again the next time`() {
        val rounds = AtomicInteger()
        Round.during = {
            rounds.incrementAndGet()
            throw SQLiteFullException("database or disk is full")
        }
        askForRounds()
        await("a round") { rounds.get() == 1 }
        awaitTheEnd()
        assertEquals(listOf(WorkInfo.State.ENQUEUED), states("round"))
        await("planned again") { calls() == 1 }
        assertFalse(owes())
    }

    /** What was missing as it began is there a moment later, as WorkManager writes down that it failed. */
    @Test
    fun `a work whose beginning alone found no room isn't given up`() {
        val rounds = AtomicInteger()
        Round.during = { rounds.incrementAndGet() }
        FullPlans(own).fill("WorkSpec" to "UPDATE OF run_attempt_count")
        plans.ask("now") { enqueueUniqueWork(it, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<Round>().build()) }.result.get()
        await("an end") { ShadowLog.getLogs().any { it.tag == "WM-WorkerWrapper" } }
        awaitTheEnd()
        assertEquals(0, rounds.get())
        FullPlans(own).makeRoom()
        tryAgain()
        await("the work: ${states("now")}") { rounds.get() == 1 && states("now") == listOf(WorkInfo.State.SUCCEEDED) }
    }

    @Test
    fun `a work that can't be made at all gets one more chance and no more`() {
        fun tries() = ShadowLog.getLogs().count { "Could not create Worker" in it.msg }
        plans.ask("unmade") { enqueueUniqueWork(it, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<Unmade>().build()) }.result.get()
        await("a try") { tries() == 1 && owes() }
        tryAgain()
        await("one more") { tries() == 2 }
        awaitTheEnd()
        assertEquals(listOf(WorkInfo.State.FAILED) to false, states("unmade") to owes())
    }

    @Test
    fun `a work that began and failed isn't given another chance`() {
        val rounds = AtomicInteger()
        Round.during = {
            rounds.incrementAndGet()
            error("It went wrong")
        }
        plans.ask("failing") { enqueueUniqueWork(it, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<Round>().build()) }.result.get()
        await("its end") { states("failing") == listOf(WorkInfo.State.FAILED) }
        awaitTheEnd()
        tryAgain()
        awaitTheEnd()
        assertEquals(Triple(1, listOf(WorkInfo.State.FAILED), false), Triple(rounds.get(), states("failing"), owes()))
    }

    @Test
    fun `a work that can't be looked at counts as left behind`() {
        plans.ask("later") { enqueueUniqueWork(it, ExistingWorkPolicy.KEEP, inADay()) }.result.get()
        val later = own.getWorkInfosForUniqueWork("later").get().single().id
        FullPlans(own).sql("ALTER TABLE WorkSpec RENAME TO Elsewhere")
        ended(later)
        await("it is noted") { owes() }
        FullPlans(own).sql("ALTER TABLE Elsewhere RENAME TO WorkSpec")
        tryAgain()
        assertEquals(Triple(listOf(WorkInfo.State.ENQUEUED), 1, false), Triple(states("later"), calls(), owes()))
    }

    @Test
    fun `a work that can't even begin comes once there is room`() {
        val rounds = AtomicInteger()
        Round.during = { rounds.incrementAndGet() }
        plans.ask("soon") { enqueueUniqueWork(it, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<Round>().setInitialDelay(1, TimeUnit.SECONDS).build()) }.result.get()
        assertEquals(1, calls())
        FullPlans(own).fill("WorkSpec" to "UPDATE")
        // WorkManager goes by the time of day, and Android's handler by the time since the phone was turned on.
        Thread.sleep(1_100)
        shadowOf(Looper.getMainLooper()).idleFor(1_100, TimeUnit.MILLISECONDS)
        // A try writes another line before this one, its last.
        fun tries() = ShadowLog.getLogs().count { it.tag == "WM-WorkerWrapper" && it.msg.startsWith("Worker result") }
        await("a try") { tries() > 0 }
        val before = tries()
        val end = System.nanoTime() + 1_000_000_000
        await("a second") { System.nanoTime() > end }
        assertEquals("tries in the next second", 0, tries() - before)
        assertEquals(listOf(WorkInfo.State.ENQUEUED) to 0, states("soon") to rounds.get())
        FullPlans(own).makeRoom()
        tryAgain()
        await("the work") { rounds.get() == 1 && states("soon") == listOf(WorkInfo.State.SUCCEEDED) }
    }

    @Test
    fun `what is asked of a full phone is planned once there is room, and the last word counts`() {
        plans.ask("called off") { enqueueUniqueWork(it, ExistingWorkPolicy.KEEP, inADay()) }.result.get()
        FullPlans(own).fill()
        listOf(
            plans.ask("asked") { enqueueUniqueWork(it, ExistingWorkPolicy.KEEP, inADay()) },
            plans.ask("called off") { cancelUniqueWork(it) },
            plans.ask("taken back") { enqueueUniqueWork(it, ExistingWorkPolicy.KEEP, inADay()) },
        ).forEach { assertTrue(runCatching { it.result.get() }.exceptionOrNull()?.cause is SQLiteFullException) }
        // There is nothing to call off, so nothing has to be written either.
        plans.ask("taken back") { cancelUniqueWork(it) }.result.get()
        tryAgain()
        assertEquals(emptyList<WorkInfo.State>() to listOf(WorkInfo.State.ENQUEUED), states("asked") to states("called off"))
        FullPlans(own).makeRoom()
        tryAgain()
        assertEquals(listOf(WorkInfo.State.ENQUEUED), states("asked"))
        assertEquals(listOf(WorkInfo.State.CANCELLED), states("called off"))
        assertEquals(emptyList<WorkInfo.State>(), states("taken back"))
        assertEquals(1 to false, calls() to owes())
    }

    @Test
    fun `an earlier word that is written down late doesn't make the last one forgotten`() {
        val late = SettableFuture.create<Operation.State.SUCCESS>()
        plans.ask("bedtime") {
            object : Operation {
                override fun getState() = MutableLiveData<Operation.State>()

                override fun getResult() = late
            }
        }
        FullPlans(own).fill()
        assertThrows(ExecutionException::class.java) {
            plans.ask("bedtime") { enqueueUniqueWork(it, ExistingWorkPolicy.REPLACE, inADay()) }.result.get()
        }
        late.set(Operation.SUCCESS)
        FullPlans(own).makeRoom()
        tryAgain()
        assertEquals(listOf(WorkInfo.State.ENQUEUED) to 1, states("bedtime") to calls())
    }

    @Test
    fun `what was called off on a full phone doesn't come when there is room, though its time has come`() {
        Round.during = { throw AssertionError("it was called off") }
        plans.ask("soon") { enqueueUniqueWork(it, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<Round>().setInitialDelay(1, TimeUnit.SECONDS).build()) }.result.get()
        // It ended badly, so all is put in order, and what is due begins.
        FullPlans(own).fill()
        assertTrue(runCatching { plans.ask("soon") { cancelUniqueWork(it) }.result.get() }.isFailure)
        Thread.sleep(1_100)
        FullPlans(own).makeRoom()
        tryAgain()
        awaitTheEnd()
        assertEquals(listOf(WorkInfo.State.CANCELLED) to false, states("soon") to owes())
    }

    @Test
    fun `a work that was written down and that nobody calls is called once there is room`() {
        FullPlans(own).fill("SystemIdInfo" to "INSERT")
        val asked = plans.ask("asked") { enqueueUniqueWork(it, ExistingWorkPolicy.KEEP, inADay()) }
        assertTrue(runCatching { asked.result.get() }.exceptionOrNull()?.cause is SQLiteFullException)
        assertEquals(listOf(WorkInfo.State.ENQUEUED) to 0, states("asked") to calls())
        FullPlans(own).makeRoom()
        tryAgain()
        assertEquals(1 to false, calls() to owes())
    }

    @Test
    fun `what runs isn't taken for left behind`() {
        val long = AtomicInteger()
        val rounds = AtomicInteger()
        val end = CountDownLatch(1)
        Round.during = { tags ->
            if ("long" in tags) {
                long.incrementAndGet()
                end.await()
            } else if (rounds.incrementAndGet() == 1) {
                FullPlans(own).fill("WorkSpec" to "UPDATE")
            }
        }
        plans.ask("long") { enqueueUniqueWork(it, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<Round>().addTag("long").build()) }
        await("the long one") { long.get() == 1 }
        // As if it had begun again right after its last end.
        ended(own.getWorkInfosForUniqueWork("long").get().single().id)
        assertEquals(listOf(WorkInfo.State.RUNNING) to false, states("long") to owes())
        askForRounds()
        await("the first round") { rounds.get() == 1 }
        val round = own.getWorkInfosForUniqueWork("round").get().single().id
        await("its end") { !own.processor.isEnqueued("$round") }
        states("round")
        FullPlans(own).makeRoom()
        tryAgain()
        assertEquals(listOf(WorkInfo.State.RUNNING) to listOf(WorkInfo.State.RUNNING), states("long") to states("round"))
        end.countDown()
        awaitTheEnd()
        tryAgain()
        assertComesAgain("round")
        assertEquals(listOf(WorkInfo.State.SUCCEEDED) to 1, states("long") to long.get())
    }

    @Test
    fun `of what WorkManager can't write only a damaged file closes the app`() {
        val done = CountDownLatch(1)
        with(plans.configuration.taskExecutor) {
            execute { throw SQLiteFullException("full") }
            execute { throw SQLiteDatabaseCorruptException("damaged") }
            execute { done.countDown() }
        }
        assertTrue(done.await(20, TimeUnit.SECONDS))
        await("the closing") { closings.isNotEmpty() }
        assertEquals(listOf("damaged"), closings.map { it.message })
    }

    @Test
    fun `WorkManager is asked directly only for what is planned already`() {
        val sources = File("src/main/kotlin").walk().filter { it.extension == "kt" && it.name != "PlannedWork.kt" }.toList()
        assertTrue(sources.size > 100)
        val directly = Regex("WorkManager\\.getInstance\\([^)]*\\)(?!\\.getWork)")
        assertEquals(emptyList<String>(), sources.filter { directly in it.readText() }.map { it.name })
    }

    @Test
    fun `a reminder turned on with a full phone is planned once there is room`() {
        fun reminders() = planned.getWorkInfosForUniqueWork("bedtime_reminder_check").get().count { !it.state.isFinished }
        assertEquals(0, reminders())
        FullPlans(planned).fill()
        try {
            BedtimeReminder.set(app, enabled = true, minute = 22 * 60)
            assertEquals(0, reminders())
        } finally {
            FullPlans(planned).makeRoom()
        }
        tryAgain()
        assertEquals(1, reminders())
        BedtimeReminder.set(app, enabled = false, minute = 22 * 60)
        assertEquals(0, reminders())
    }
}
