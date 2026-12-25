package club.touchtech.openmemeband.health

import android.content.Context
import android.content.ContextWrapper
import androidx.health.connect.client.records.ActivityIntensityRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.MindfulnessSessionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Metadata
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.protocol.activity.Wellbeing
import java.time.Instant
import java.time.ZoneOffset
import kotlin.random.Random
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The whole history on its way to a made-up Health Connect, which takes minutes: cut, refused, stopped and asked for again. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class HealthConnectHistoryTest {
    private val app: Context = RuntimeEnvironment.getApplication()
    private val prefs = app.getSharedPreferences("health_connect", Context.MODE_PRIVATE)
    private lateinit var store: HealthStore
    private lateinit var connect: FakeHealthConnect
    private lateinit var export: HealthConnectExport

    /** On the hour, a few hours ago. */
    private val hour = (System.currentTimeMillis() / 1000 - 12 * 3600).let { it - it % 3600 }

    @Before
    fun open() {
        app.deleteDatabase("health.db")
        prefs.edit().clear().commit()
        StrengthLogStore.sessions(app).forEach { StrengthLogStore.delete(app, it.id) }
        TrainingPlanStore.sessions(app).forEach { TrainingPlanStore.delete(app, it.id) }
        WellbeingStore.breathing(app).forEach { WellbeingStore.deleteBreathing(app, it.start) }
        store = HealthStore(app)
        connect = FakeHealthConnect()
        export = opened().apply { enabled = true }
    }

    @After
    fun close() = store.close()

    /** As after the app was opened: all it knows is what it wrote down. */
    private fun opened() = HealthConnectExport(app, store, connect) { 180 }

    private fun ago(days: Int) = hour - days * 86_400L

    private fun ran(start: Long, sport: Int = 1) = store.putWorkout(
        HealthStore.Workout(
            start = start, end = start + 1_800, tz = -10_800, sport = sport, fileSubtype = 22, durationS = 1_800, distanceM = 5_010, kcal = 301,
            avgHr = 141, maxHr = 172, minHr = 91, steps = null, avgPaceS = null, avgCadence = null, ascentM = 40, descentM = null, load = null, effect = null,
        ),
        "band",
    )

    /** With a breathing of its own, from 13 to 17 a minute. */
    private fun slept(start: Long) {
        store.putSleep(HealthStore.Sleep(start, start + 7 * 3600, -10_800, 61, 302, 93, 14, 77, 55, 96, false, 8), emptyList(), "band")
        store.putBreaths(start, start + 7 * 3600, -10_800, breaths(start), "band")
    }

    private fun breaths(start: Long) = 13 + start / 86_400 % 41 / 10.0

    /** What versions before the breathing was worked out from the beats sent as that of the night that began at [start]. */
    private fun breathingBefore(start: Long) =
        RespiratoryRateRecord(Instant.ofEpochSecond(start + 7 * 3600), ZoneOffset.ofHours(-3), 19.0, Metadata.manualEntry("health-traxk-breathing-$start", 1))

    private fun walked(start: Long, steps: Int = 90) = store.putMinutes(-10_800, List(10) { MinuteSample(start + it * 60L, steps = steps, heartRate = 100) })

    private fun lifted(start: Long) = StrengthLogStore.change(app, start) {
        it.copy(exercises = listOf(StrengthLog.Exercise("Supino reto", listOf(StrengthLog.Entry(10, 60.0, start + 600), StrengthLog.Entry(8, 65.0, start + 1_700)))))
    }

    /** Another app has the run or the night that began at [start]. */
    private suspend fun anotherAppHas(start: Long, night: Boolean = false, connect: FakeHealthConnect = this.connect) = connect.from("com.other") {
        val from = Instant.ofEpochSecond(start + 20)
        val to = Instant.ofEpochSecond(start + if (night) 7 * 3600 else 1_790)
        val name = Metadata.manualEntry("theirs-$start", 1)
        insertRecords(
            listOf(
                if (night) SleepSessionRecord(from, ZoneOffset.UTC, to, ZoneOffset.UTC, name)
                else ExerciseSessionRecord(from, ZoneOffset.UTC, to, ZoneOffset.UTC, name, ExerciseSessionRecord.EXERCISE_TYPE_RUNNING),
            ),
        )
    }

    private fun names(records: List<Record>) = records.mapNotNull { it.metadata.clientRecordId?.removePrefix("health-traxk-") }.toSet()
    private suspend fun workoutsThere() = names(connect.there<ExerciseSessionRecord>())
    private suspend fun nightsThere() = names(connect.there<SleepSessionRecord>())
    private suspend fun breathingThere() = connect.there<RespiratoryRateRecord>().associate { it.metadata.clientRecordId!!.substringAfterLast('-').toLong() to it.rate }
    private fun workouts(starts: Collection<Long>) = starts.map { "workout-$it" }.toSet()
    private fun nights(starts: Collection<Long>) = starts.map { "sleep-$it" }.toSet()

    /** All that this app has there, but for when it was sent. */
    private suspend fun FakeHealthConnect.told(): String {
        val all = listOf<List<Record>>(
            there<ExerciseSessionRecord>(), there<SleepSessionRecord>(), there<StepsRecord>(), there<HeartRateRecord>(), there<ActivityIntensityRecord>(), there<MindfulnessSessionRecord>(),
            there<RespiratoryRateRecord>(),
        )
        return all.flatten().map { "${it.metadata.clientRecordId} ${it.toString().replace(it.metadata.toString(), "")}" }.sorted().joinToString("\n")
    }

    /** Sends what is left, piece by piece, until [there]. */
    private suspend fun goOnUntil(there: suspend () -> Boolean) {
        var pieces = 0
        while (!there()) {
            assertTrue("it ended before, or goes on for ever", export.history.value != null && pieces++ < 100)
            assertTrue(export.sendHistory())
        }
    }

    private suspend fun goOn() = goOnUntil { export.history.value == null }

    private fun counted(kind: String) = export.typeStatuses().single { it.key == kind }.lastCount

    /** Cut, refused and with the app closed, at any call of any piece, for as long as it takes. */
    @Test
    fun `wherever it stops, all of it is there in the end, and only the piece it was in goes again`() = runBlocking {
        for (seed in 1..LIVES) {
            close()
            open()
            val random = Random(seed)
            fun some(every: Int, hours: Int) = (0..200 step every).filter { random.nextInt(4) > 0 }.map { ago(it) + hours * 3_600 }
            val runs = some(every = 4, hours = 0).onEach(::ran)
            val nights = some(every = 3, hours = -11).onEach(::slept)
            val steps = some(every = 5, hours = 4).sumOf { at -> random.nextInt(1, 180).also { walked(at, it) } * 10L }
            val lifts = some(every = 40, hours = 6).onEach(::lifted)
            WellbeingStore.save(app, Wellbeing.Breathing(ago(70), 180, "box", null, null, null, null))
            val theirRuns = runs.filter { random.nextInt(5) == 0 }.onEach { anotherAppHas(it) }
            val theirNights = nights.filter { random.nextInt(5) == 0 }.onEach { anotherAppHas(it, night = true) }

            val told = StringBuilder("life $seed:")
            val pieces = HashMap<String, MutableSet<Long?>>()
            export.askForHistory()
            while (export.history.value != null) {
                var left = random.nextInt(1, 60)
                val how = random.nextInt(3)
                val sending = launch(start = CoroutineStart.LAZY) { while (export.history.value != null && export.sendHistory()) Unit }
                connect.onCall = { call ->
                    call.sends.forEach { pieces.getOrPut(it, ::HashSet) += export.history.value!!.next }
                    if (left-- == 0) when (how) {
                        0 -> sending.cancel()
                        1 -> throw IllegalStateException("busy")
                        else -> connect.closed = true
                    }
                }
                sending.join()
                connect.onCall = {}
                connect.closed = false
                if (left < 0) told.append(listOf(" cut", " refused", " closed")[how])
                if (random.nextBoolean()) export = opened()
            }
            assertEquals("$told", workouts(runs - theirRuns.toSet()) + lifts.map { "strength-$it" }, workoutsThere())
            assertEquals("$told", nights(nights - theirNights.toSet()), nightsThere())
            assertEquals("$told", steps, connect.there<StepsRecord>().sumOf { it.count })
            assertEquals("$told", 1, connect.there<MindfulnessSessionRecord>().size)
            assertEquals("$told: in more than one piece", emptyMap<String, Any>(), pieces.filterValues { it.size > 1 })
            assertEquals("$told", workoutsThere().size to nightsThere().size, counted("workout") to counted("sleep"))

            // An empty Health Connect, given it all without a stop, has the same.
            app.getSharedPreferences("new_health_connect", Context.MODE_PRIVATE).edit().clear().commit()
            val elsewhere = object : ContextWrapper(app) {
                override fun getSharedPreferences(name: String, mode: Int) = super.getSharedPreferences("new_$name", mode)
            }
            val empty = FakeHealthConnect(installation = "new")
            theirRuns.forEach { anotherAppHas(it, connect = empty) }
            theirNights.forEach { anotherAppHas(it, night = true, connect = empty) }
            HealthConnectExport(elsewhere, store, empty) { 180 }.exportAll()
            assertEquals("$told", empty.told(), connect.told())
        }
    }

    @Test
    fun `what another app has isn't sent for want of an answer, and goes on once there is one`() = runBlocking {
        val starts = listOf(90, 60, 30).map(::ago).onEach(::ran)
        val nights = listOf(91, 61, 31).map { ago(it) + 13 * 3_600 }.onEach(::slept)
        anotherAppHas(starts[1])
        anotherAppHas(nights[1], night = true)
        export.askForHistory()
        goOnUntil { workoutsThere().isNotEmpty() }
        connect.closed = true
        val before = export.history.value!!
        assertTrue(!export.sendHistory())
        assertEquals(before.copy(failed = true), export.history.value)
        assertEquals("the app opened again still knows it", before.copy(failed = true), opened().history.value)
        assertEquals(workouts(listOf(starts[0])) to nights(listOf(nights[0])), workoutsThere() to nightsThere())

        connect.closed = false
        goOn()
        assertEquals(workouts(starts - starts[1]) to nights(nights - nights[1]), workoutsThere() to nightsThere())
        assertEquals("no later export comes back to that night", emptySet<String>(), prefs.getStringSet("skipped_nights", emptySet()))
    }

    @Test
    fun `where nobody else is asked about, the app can be closed`() = runBlocking {
        ran(ago(60))
        slept(ago(61) + 13 * 3_600)
        connect.closed = true
        export.skipShared = false
        export.askForHistory()
        goOn()
        assertEquals(workouts(listOf(ago(60))), workoutsThere())
        // Nor may it ask: then it goes too, as with every other sending.
        open()
        ran(ago(60))
        connect.closed = true
        connect.permissions.replaceGrantedPermissions(HealthConnectExport.WRITE_PERMISSIONS)
        export.askForHistory()
        goOn()
        assertEquals(workouts(listOf(ago(60))), workoutsThere())
    }

    @Test
    fun `stopped on its way, even in its last piece, what went stays and nobody is told that all of it did`() = runBlocking {
        val starts = listOf(90, 60, 3).map(::ago).onEach(::ran)
        val ends = ArrayList<Boolean>()
        val listening = launch(start = CoroutineStart.UNDISPATCHED) { export.historySent.collect { ends += it } }
        for (last in 1..2) {
            export.askForHistory()
            connect.onCall = { call -> if ("health-traxk-workout-${starts[last]}" in call.sends) export.dropHistory() }
            goOn()
            assertNull(opened().history.value)
            assertTrue(export.sendHistory())
            assertEquals("the piece that was going still arrives", workouts(starts.take(last + 1)), workoutsThere())
        }
        yield()
        assertEquals(emptyList<Boolean>(), ends)
        assertNull(export.status.value.lastResult)
        listening.cancel()
    }

    @Test
    fun `the breathing that earlier versions sent is put right on its way, and none that went is lost to that`() = runBlocking {
        val nights = listOf(120, 90, 60, 1).map(::ago).onEach(::slept)
        connect.fake.insertRecords(nights.take(2).map(::breathingBefore))
        export.askForHistory()
        // Nothing can be taken back by its time yet.
        connect.onCall = { if (it.writes && it.takesBack.isEmpty() && it.sends.isEmpty()) throw IllegalStateException("busy") }
        goOnUntil { nightsThere().size == 2 }
        connect.onCall = {}
        // What goes every hour, in between.
        export.export()
        assertEquals((nights - nights[2]).associateWith(::breaths), breathingThere())
        goOn()
        assertEquals(nights.associateWith(::breaths), breathingThere())
    }

    @Test
    fun `stopped on its way, the breathing of the nights that went stays too`() = runBlocking {
        val nights = listOf(120, 60).map(::ago).onEach(::slept)
        export.askForHistory()
        goOnUntil { nightsThere().isNotEmpty() }
        export.dropHistory()
        export.export()
        assertEquals(nights(nights.take(1)), nightsThere())
        assertEquals(nights.take(1).associateWith(::breaths), breathingThere())
    }

    /** What only everything sent again puts right. */
    @Test
    fun `what the person deleted there goes again, each workout with its sets, and so does what another app no longer has`() = runBlocking {
        val (lift, alone, theirs) = listOf(60, 80, 90).map(::ago)
        ran(lift, sport = STRENGTH_TRAINING)
        listOf(lift, alone, theirs).forEach(::lifted)
        anotherAppHas(theirs)
        walked(ago(50), steps = 110)
        WellbeingStore.save(app, Wellbeing.Breathing(ago(70), 180, "box", null, null, null, null))
        // The usual one takes these along, however old they are, and remembers what it was told of the others.
        export.export()
        assertEquals(setOf("workout-$lift", "strength-$alone"), workoutsThere())
        connect.takenBackBy<ExerciseSessionRecord>("com.other")

        export.askForHistory()
        goOn()
        val all = connect.told()
        assertEquals(setOf("workout-$lift", "strength-$alone", "strength-$theirs"), workoutsThere())
        assertEquals(listOf(listOf(10, 8)), connect.there<ExerciseSessionRecord>().map { r -> r.segments.map { it.repetitions } }.distinct())
        assertEquals(listOf(1, 1), listOf(connect.there<ActivityIntensityRecord>().size, connect.there<MindfulnessSessionRecord>().size))

        connect.takenBackBy<ExerciseSessionRecord>(app.packageName)
        connect.takenBackBy<StepsRecord>(app.packageName)
        connect.takenBackBy<HeartRateRecord>(app.packageName)
        connect.takenBackBy<ActivityIntensityRecord>(app.packageName)
        connect.takenBackBy<MindfulnessSessionRecord>(app.packageName)
        assertEquals("", connect.told())
        export.askForHistory()
        goOn()
        assertEquals(all, connect.told())
    }

    @Test
    fun `asked for again on its way, it begins again and takes what came before its place`() = runBlocking {
        ran(ago(60))
        ran(ago(30))
        export.askForHistory()
        var asked = false
        connect.onCall = { call ->
            if (!asked && "health-traxk-workout-${ago(30)}" in call.sends) {
                asked = true
                // As an import does.
                ran(ago(90))
                export.askForHistory()
            }
        }
        goOn()
        assertEquals(workouts(listOf(90, 60, 30).map(::ago)), workoutsThere())
    }

    @Test
    fun `a refusal says where it stopped, and the next try doesn't`() = runBlocking {
        val starts = listOf(90, 60, 30).map(::ago).onEach(::ran)
        export.askForHistory()
        connect.onCall = { if ("health-traxk-workout-${starts[2]}" in it.sends) throw IllegalStateException("busy") }
        while (export.history.value != null && export.sendHistory()) Unit
        val stopped = export.history.value!!
        assertTrue("$stopped", stopped.failed && stopped.next!! in starts[1]..starts[2])
        assertEquals(workouts(starts.take(2)), workoutsThere())
        assertTrue("the usual exports are another matter", !export.status.value.failed)
        connect.onCall = {}
        assertTrue(export.sendHistory())
        assertEquals(workouts(starts), workoutsThere())
        assertTrue(!export.history.value!!.failed && export.history.value!!.done > stopped.done)
        connect.permissions.replaceGrantedPermissions(emptySet())
        assertTrue(!export.sendHistory())
        assertTrue("nothing may be written", export.history.value!!.failed)
    }

    @Test
    fun `it is told once that all of it went, or that there was nothing`() = runBlocking {
        val ends = ArrayList<Boolean>()
        val listening = launch(start = CoroutineStart.UNDISPATCHED) { export.historySent.collect { ends += it } }
        export.askForHistory()
        goOn()
        assertEquals("Nothing to export", export.status.value.lastResult)
        yield()
        ran(ago(60))
        export.askForHistory()
        goOn()
        yield()
        assertEquals(listOf(false, true), ends)
        assertEquals("Exported 2 distance, 1 workout, 1 climb", export.status.value.lastResult)
        assertEquals(export.status.value, opened().status.value)
        listening.cancel()
    }

    @Test
    fun `it doesn't go on in the Health Connect of another phone, nor from a note that makes no sense`() = runBlocking {
        ran(ago(60))
        ran(ago(30))
        export.askForHistory()
        goOnUntil { workoutsThere().isNotEmpty() }
        assertNotNull(opened().history.value)
        assertNull(HealthConnectExport(app, store, FakeHealthConnect(installation = "new phone")) { 180 }.history.value)
        listOf("", "{", "{}", "[]", "{\"from\":1,\"to\":2,\"sent\":[],\"failed\":false}").forEach {
            prefs.edit().putString("last_install", connect.installation).putString("history", it).commit()
            assertNull(it, opened().history.value)
        }
    }

    @Test
    fun `a day still to come is no reason to go on for ever`() = runBlocking {
        // The clock was set back since.
        ran(hour + 40 * 86_400)
        export.askForHistory()
        goOn()
        assertEquals(emptySet<String>(), workoutsThere())
    }

    private companion object {
        const val LIVES = 20
        const val STRENGTH_TRAINING = 308
    }
}
